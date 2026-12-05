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
import android.net.Uri
import app.video.player.data.youtube.YouTubeStreamProxy
import org.koin.core.context.GlobalContext

internal data class PendingVideoReload(
  val item: PlaybackItem,
  val restoreOverride: PlaybackPositionRestoreOverride,
)

/**
 * Coordinates switching the active playback session between Video UI / video decoding and
 * Audio Player UI / audio-only playback across `PlayerActivity`, `InAppMusicPlayerSheet`, and
 * `MiniPlayer`.
 */
internal object PlaybackModeSwitcher {
  @Volatile private var pendingVideoReload: PendingVideoReload? = null

  fun consumePendingVideoReload(): PendingVideoReload? {
    val current = pendingVideoReload ?: return null
    pendingVideoReload = null
    return current
  }

  fun switchToAudioMode(host: PlayerHost?): Boolean {
    pendingVideoReload = null
    PlaybackSession.setQueueAudioModePreference(true)
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (item.audiobook != null) return false

    val audioQuality = item.youtubeQualities.firstOrNull { it.isAudioOnly }
    if (audioQuality != null && item.mimeType?.startsWith("audio/", ignoreCase = true) != true) {
      val preferredHeight = GlobalContext.get().get<app.video.player.data.youtube.YouTubeTabStore>().config.value.preferredQualityHeight
      val fallbackContext = (host as? Context) ?: GlobalContext.get().get<android.app.Application>()
      val videoQualityLabel =
        item.selectedYoutubeQualityLabel?.takeUnless { it == audioQuality.label }
          ?: item.preferredYoutubeVideoQualityLabel
          ?: YouTubePlaybackResolver.pickPreferredVideoQualityLabel(
            fallbackContext,
            item.youtubeQualities,
            preferredHeight,
          )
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

    if (item.mimeType?.startsWith("audio/", ignoreCase = true) != true && YouTubePlaybackResolver.isYouTubeItem(item)) {
      PlaybackSession.updateCurrentPlaybackItem { it.copy(mimeType = "audio/*", preferAudioMode = true) }
    }
    return PlaybackSession.setPreferAudioMode(true) != null
  }

  fun switchToVideoMode(
    context: Context,
    host: PlayerHost? = null,
    tracks: List<TrackNode> = emptyList(),
    inAppSheet: InAppMusicSheetState? = null,
  ): Boolean {
    PlaybackSession.setQueueAudioModePreference(false)
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (!item.hasAvailableVideoSource(tracks)) return false

    val preferredHeight =
      GlobalContext.get().get<app.video.player.data.youtube.YouTubeTabStore>().config.value.preferredQualityHeight
    val targetVideoQuality =
      item.youtubeQualities.firstOrNull { !it.isAudioOnly && it.label == item.preferredYoutubeVideoQualityLabel }
        ?: YouTubePlaybackResolver.pickPreferredVideoQuality(context, item.youtubeQualities, preferredHeight)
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
      if (host is PlayerActivity) {
        PlaybackSession.updateCurrentPlaybackItem { updatedItem }
        if (!host.reloadPlaybackItemAtCurrentPosition(updatedItem)) {
          reloadFromDetachedSession(updatedItem)
        }
        return true
      }
      val restoreOverride = captureRestoreOverride(updatedItem, session)
      // Mark handoff BEFORE changing currentItem to VIDEO so MediaPlaybackService does not
      // treat this transition as background video playback and stop PlaybackSession prematurely.
      MediaPlaybackService.prepareForActivityHandoff()
      PlaybackSession.updateCurrentPlaybackItem { updatedItem }
      pendingVideoReload =
        if (session.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
          PendingVideoReload(updatedItem, restoreOverride)
        } else {
          null
        }
      openVideoPlayerActivity(context, inAppSheet, updatedItem)
      return true
    }

    val isLiveYouTubeStream =
      item.stableId.startsWith("youtube:") &&
        ((item.durationSeconds ?: 0) <= 0 || (PlaybackSession.getPropertyDouble("duration") ?: 0.0) <= 0.0)
    if (isLiveYouTubeStream) {
      val updatedItem = item.copy(preferAudioMode = false)
      if (host is PlayerActivity) {
        PlaybackSession.updateCurrentPlaybackItem { updatedItem }
        if (!host.reloadPlaybackItemAtCurrentPosition(updatedItem)) {
          reloadFromDetachedSession(updatedItem)
        }
        return true
      }
      val restoreOverride = captureRestoreOverride(updatedItem, session)
      MediaPlaybackService.prepareForActivityHandoff()
      PlaybackSession.updateCurrentPlaybackItem { updatedItem }
      pendingVideoReload =
        if (session.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
          PendingVideoReload(updatedItem, restoreOverride)
        } else {
          null
        }
      openVideoPlayerActivity(context, inAppSheet, updatedItem)
      return true
    }

    pendingVideoReload = null
    if (host !is PlayerActivity) {
      MediaPlaybackService.prepareForActivityHandoff()
    }
    val updatedItem = PlaybackSession.setPreferAudioMode(false) ?: item.copy(preferAudioMode = false)
    if (host !is PlayerActivity) {
      openVideoPlayerActivity(context, inAppSheet, updatedItem)
    }
    return true
  }

  private fun captureRestoreOverride(
    item: PlaybackItem,
    session: PlaybackSessionState,
  ): PlaybackPositionRestoreOverride {
    val duration = PlaybackSession.getPropertyDouble("duration")
    val isLiveItem = item.stableId.startsWith("youtube:") && (item.durationSeconds ?: 0) <= 0
    val position =
      if (!isLiveItem && duration != null && duration > 0.0) {
        PlaybackSession.getPropertyDouble("time-pos")
      } else {
        null
      }
    val paused = PlaybackSession.getPropertyBoolean("pause") ?: session.paused
    return PlaybackPositionRestoreOverride(positionSeconds = position, paused = paused)
  }

  private fun reloadFromDetachedSession(item: PlaybackItem) {
    val session = PlaybackSession.state.value
    PlaybackSession.load(
      item = item,
      restoreSavedPosition = false,
      positionRestoreOverride = captureRestoreOverride(item, session),
    )
  }

  private fun openVideoPlayerActivity(
    context: Context,
    inAppSheet: InAppMusicSheetState?,
    item: PlaybackItem? = null,
  ) {
    inAppSheet?.dismiss()
    val fallbackUri = item?.let { it.originalUri.ifBlank { it.playableUri } }?.takeIf { it.isNotBlank() }
    val intent =
      Intent(context, PlayerActivity::class.java).apply {
        action = MediaPlaybackService.ACTION_OPEN_PLAYER
        if (fallbackUri != null) {
          data = Uri.parse(fallbackUri)
          putExtra("uri", fallbackUri)
        }
        item?.title?.takeIf { it.isNotBlank() }?.let { putExtra("title", it) }
        item?.mimeType?.takeIf { it.isNotBlank() }?.let { putExtra("mimeType", it) }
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
