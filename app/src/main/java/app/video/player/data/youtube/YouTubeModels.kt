/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class YouTubeVideoItem(
  val videoId: String,
  val title: String,
  val channelName: String,
  val channelId: String = "",
  val durationSeconds: Int = 0,
  val durationText: String = "",
  val viewCountText: String = "",
  val uploadedText: String = "",
  val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
  val isLive: Boolean = false,
)

@Serializable
data class YouTubeQualityOption(
  val label: String,
  val height: Int,
  val videoUrl: String,
  val audioUrl: String? = null,
  val mimeType: String? = null,
  val userAgent: String? = null,
  val isAudioOnly: Boolean = false,
  val isHls: Boolean = false,
)

data class YouTubeStreamResult(
  val video: YouTubeVideoItem,
  val qualities: List<YouTubeQualityOption>,
  val relatedVideos: List<YouTubeVideoItem> = emptyList(),
)

@Serializable
data class SponsorBlockSegmentDto(
  val category: String = "",
  val segment: List<Double> = emptyList(),
  val UUID: String = "",
  val actionType: String = "skip",
)

data class YouTubeTabConfig(
  val sponsorBlockEnabled: Boolean = true,
  val sponsorBlockAutoSkip: Boolean = true,
  val skipSponsor: Boolean = true,
  val skipSelfPromo: Boolean = true,
  val skipInteraction: Boolean = true,
  val skipIntroOutro: Boolean = true,
  val skipNonMusic: Boolean = true,
  val preferredQualityHeight: Int = 1080,
) {
  fun enabledCategories(): List<String> =
    buildList {
      if (skipSponsor) add("sponsor")
      if (skipSelfPromo) add("selfpromo")
      if (skipInteraction) add("interaction")
      if (skipIntroOutro) {
        add("intro")
        add("outro")
        add("preview")
      }
      if (skipNonMusic) add("music_offtopic")
    }
}

/**
 * Isolated state store for the YouTube tab (watch history, saved videos, and SponsorBlock options).
 * Stored in its own SharedPreferences file so existing Horizon Player settings stay untouched.
 */
class YouTubeTabStore(
  context: Context,
) {
  private val prefs = context.getSharedPreferences("horizon_youtube_tab_prefs", Context.MODE_PRIVATE)
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

  private val _config = MutableStateFlow(loadConfig())
  val config: StateFlow<YouTubeTabConfig> = _config.asStateFlow()

  private val _history = MutableStateFlow(loadVideoList(KEY_HISTORY))
  val history: StateFlow<List<YouTubeVideoItem>> = _history.asStateFlow()

  private val _saved = MutableStateFlow(loadVideoList(KEY_SAVED))
  val saved: StateFlow<List<YouTubeVideoItem>> = _saved.asStateFlow()

  fun updateConfig(transform: (YouTubeTabConfig) -> YouTubeTabConfig) {
    val updated = transform(_config.value)
    _config.value = updated
    prefs
      .edit()
      .putBoolean(KEY_SB_ENABLED, updated.sponsorBlockEnabled)
      .putBoolean(KEY_SB_AUTO_SKIP, updated.sponsorBlockAutoSkip)
      .putBoolean(KEY_SB_SPONSOR, updated.skipSponsor)
      .putBoolean(KEY_SB_SELFPROMO, updated.skipSelfPromo)
      .putBoolean(KEY_SB_INTERACTION, updated.skipInteraction)
      .putBoolean(KEY_SB_INTRO_OUTRO, updated.skipIntroOutro)
      .putBoolean(KEY_SB_NON_MUSIC, updated.skipNonMusic)
      .putInt(KEY_PREFERRED_QUALITY, updated.preferredQualityHeight)
      .apply()
  }

  fun recordWatch(video: YouTubeVideoItem) {
    _history.update { current ->
      val next = (listOf(video) + current.filterNot { it.videoId == video.videoId }).take(60)
      saveVideoList(KEY_HISTORY, next)
      next
    }
  }

  fun clearHistory() {
    _history.value = emptyList()
    prefs.edit().remove(KEY_HISTORY).apply()
  }

  fun toggleSaved(video: YouTubeVideoItem): Boolean {
    var added = false
    _saved.update { current ->
      val exists = current.any { it.videoId == video.videoId }
      val next =
        if (exists) {
          added = false
          current.filterNot { it.videoId == video.videoId }
        } else {
          added = true
          (listOf(video) + current).take(100)
        }
      saveVideoList(KEY_SAVED, next)
      next
    }
    return added
  }

  fun isSaved(videoId: String): Boolean = _saved.value.any { it.videoId == videoId }

  private fun loadConfig(): YouTubeTabConfig =
    YouTubeTabConfig(
      sponsorBlockEnabled = prefs.getBoolean(KEY_SB_ENABLED, true),
      sponsorBlockAutoSkip = prefs.getBoolean(KEY_SB_AUTO_SKIP, true),
      skipSponsor = prefs.getBoolean(KEY_SB_SPONSOR, true),
      skipSelfPromo = prefs.getBoolean(KEY_SB_SELFPROMO, true),
      skipInteraction = prefs.getBoolean(KEY_SB_INTERACTION, true),
      skipIntroOutro = prefs.getBoolean(KEY_SB_INTRO_OUTRO, true),
      skipNonMusic = prefs.getBoolean(KEY_SB_NON_MUSIC, true),
      preferredQualityHeight = prefs.getInt(KEY_PREFERRED_QUALITY, 1080),
    )

  private fun loadVideoList(key: String): List<YouTubeVideoItem> {
    val raw = prefs.getString(key, null).orEmpty()
    if (raw.isBlank()) return emptyList()
    return runCatching { json.decodeFromString<List<YouTubeVideoItem>>(raw) }.getOrDefault(emptyList())
  }

  private fun saveVideoList(
    key: String,
    items: List<YouTubeVideoItem>,
  ) {
    runCatching {
      prefs.edit().putString(key, json.encodeToString(items)).apply()
    }
  }

  companion object {
    private const val KEY_SB_ENABLED = "sb_enabled"
    private const val KEY_SB_AUTO_SKIP = "sb_auto_skip"
    private const val KEY_SB_SPONSOR = "sb_sponsor"
    private const val KEY_SB_SELFPROMO = "sb_selfpromo"
    private const val KEY_SB_INTERACTION = "sb_interaction"
    private const val KEY_SB_INTRO_OUTRO = "sb_intro_outro"
    private const val KEY_SB_NON_MUSIC = "sb_non_music"
    private const val KEY_PREFERRED_QUALITY = "preferred_quality_height"
    private const val KEY_HISTORY = "watch_history_json"
    private const val KEY_SAVED = "saved_videos_json"
  }
}
