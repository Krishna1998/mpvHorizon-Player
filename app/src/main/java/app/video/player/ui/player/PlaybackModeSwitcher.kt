/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.player

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import app.video.player.data.youtube.YouTubeStreamProxy
import org.koin.core.context.GlobalContext

/**
 * Coordinates switching the active playback session between Video UI / video decoding and
 * Audio Player UI / audio-only playback across `PlayerActivity`, `InAppMusicPlayerSheet`, and
 * `MiniPlayer`.
 */
internal object PlaybackModeSwitcher {
  fun switchToAudioMode(host: PlayerHost?): Boolean {
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (item.audiobook != null) return false

    val audioQuality = item.youtubeQualities.firstOrNull { it.isAudioOnly }
    if (audioQuality != null && item.mimeType?.startsWith("audio/", ignoreCase = true) != true) {
      val videoQualityLabel =
        item.selectedYoutubeQualityLabel?.takeUnless { it == audioQuality.label }
          ?: item.preferredYoutubeVideoQualityLabel
          ?: item.youtubeQualities.firstOrNull { !it.isAudioOnly }?.label
      val resolvedUrls = GlobalContext.get().get<YouTubeStreamProxy>().registerQualityUrls(audioQuality)
      val updatedItem =
        item.copy(
          playableUri = resolvedUrls.playableUri,
          externalAudioUrl = resolvedUrls.externalAudioUrl,
          headers = resolvedUrls.headers,
          mimeType = "audio/*",
          selectedYoutubeQualityLabel = audioQuality.label,
          preferredYoutubeVideoQualityLabel = videoQualityLabel,
          preferAudioMode = true,
        )
      PlaybackSession.updateCurrentPlaybackItem { updatedItem }
      if (host?.reloadPlaybackItemAtCurrentPosition(updatedItem) == true) return true
      reloadFromDetachedSession(updatedItem)
      return true
    }

    return PlaybackSession.setPreferAudioMode(true) != null
  }

  fun switchToVideoMode(
    context: Context,
    host: PlayerHost? = null,
    tracks: List<TrackNode> = emptyList(),
    inAppSheet: InAppMusicSheetState? = null,
  ): Boolean {
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (!item.hasAvailableVideoSource(tracks)) return false

    val targetVideoQuality =
      item.youtubeQualities.firstOrNull { !it.isAudioOnly && it.label == item.preferredYoutubeVideoQualityLabel }
        ?: item.youtubeQualities.firstOrNull { !it.isAudioOnly }
    val audioOnlyLabel = item.youtubeQualities.firstOrNull { it.isAudioOnly }?.label
    val isCurrentlyUsingAudioStream =
      item.mimeType?.startsWith("audio/", ignoreCase = true) == true ||
        (audioOnlyLabel != null && item.selectedYoutubeQualityLabel == audioOnlyLabel)

    if (targetVideoQuality != null && isCurrentlyUsingAudioStream) {
      val resolvedUrls = GlobalContext.get().get<YouTubeStreamProxy>().registerQualityUrls(targetVideoQuality)
      val updatedItem =
        item.copy(
          playableUri = resolvedUrls.playableUri,
          externalAudioUrl = resolvedUrls.externalAudioUrl,
          headers = resolvedUrls.headers,
          mimeType = "video/*",
          selectedYoutubeQualityLabel = targetVideoQuality.label,
          preferredYoutubeVideoQualityLabel = targetVideoQuality.label,
          preferAudioMode = false,
        )
      PlaybackSession.updateCurrentPlaybackItem { updatedItem }
      if (host is PlayerActivity && host.reloadPlaybackItemAtCurrentPosition(updatedItem)) {
        return true
      }
      reloadFromDetachedSession(updatedItem)
      if (host !is PlayerActivity) {
        openVideoPlayerActivity(context, inAppSheet)
      }
      return true
    }

    val isLiveYouTubeStream =
      item.stableId.startsWith("youtube:") &&
        ((item.durationSeconds ?: 0) <= 0 || (PlaybackSession.getPropertyDouble("duration") ?: 0.0) <= 0.0)
    if (isLiveYouTubeStream) {
      val updatedItem = item.copy(preferAudioMode = false)
      PlaybackSession.updateCurrentPlaybackItem { updatedItem }
      if (host is PlayerActivity && host.reloadPlaybackItemAtCurrentPosition(updatedItem)) {
        return true
      }
      reloadFromDetachedSession(updatedItem)
      if (host !is PlayerActivity) {
        openVideoPlayerActivity(context, inAppSheet)
      }
      return true
    }

    PlaybackSession.setPreferAudioMode(false)
    if (host !is PlayerActivity) {
      openVideoPlayerActivity(context, inAppSheet)
    }
    return true
  }

  private fun reloadFromDetachedSession(item: PlaybackItem) {
    val session = PlaybackSession.state.value
    val duration = PlaybackSession.getPropertyDouble("duration")
    val isLiveItem = item.stableId.startsWith("youtube:") && (item.durationSeconds ?: 0) <= 0
    val position =
      if (!isLiveItem && duration != null && duration > 0.0) {
        PlaybackSession.getPropertyDouble("time-pos")
      } else {
        null
      }
    val paused = PlaybackSession.getPropertyBoolean("pause") ?: session.paused
    PlaybackSession.load(
      item = item,
      restoreSavedPosition = false,
      positionRestoreOverride = PlaybackPositionRestoreOverride(positionSeconds = position, paused = paused),
    )
  }

  private fun openVideoPlayerActivity(
    context: Context,
    inAppSheet: InAppMusicSheetState?,
  ) {
    inAppSheet?.dismiss()
    val intent =
      Intent(context, PlayerActivity::class.java).apply {
        action = MediaPlaybackService.ACTION_OPEN_PLAYER
        putExtra("is_audio", false)
        putExtra("internal_launch", true)
        putExtra("launch_source", "mini_player")
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    val options =
      ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
    runCatching {
      context.startActivity(intent, options)
    }
  }
}
