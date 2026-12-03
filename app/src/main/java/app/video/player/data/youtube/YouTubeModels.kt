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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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
  val channelAvatarUrl: String = "",
  val isLive: Boolean = false,
  val isShort: Boolean = false,
  val publishedEpochMs: Long = 0L,
)

@Serializable
data class YouTubeChannelSubscription(
  val channelId: String,
  val name: String,
  val url: String = "https://www.youtube.com/channel/$channelId",
  val avatarUrl: String = "",
)

@Serializable
data class NewPipeSubscriptionEntry(
  val service_id: Int = 0,
  val url: String,
  val name: String,
)

@Serializable
data class NewPipeSubscriptionsExport(
  val app_version: String = "HorizonPlayer",
  val app_version_int: Int = 1,
  val subscriptions: List<NewPipeSubscriptionEntry>,
)

@Serializable
data class YouTubeQualityOption(
  val label: String,
  val height: Int,
  val videoUrl: String,
  val audioUrl: String? = null,
  val mimeType: String? = null,
  val audioMimeType: String? = null,
  val userAgent: String? = null,
  val isAudioOnly: Boolean = false,
  val isHls: Boolean = false,
  val videoContentLength: Long = -1L,
  val audioContentLength: Long = -1L,
)

data class YouTubeStreamResult(
  val video: YouTubeVideoItem,
  val qualities: List<YouTubeQualityOption>,
  val relatedVideos: List<YouTubeVideoItem> = emptyList(),
  val description: String = "",
)

data class YouTubeNextMetadata(
  val description: String = "",
  val relatedVideos: List<YouTubeVideoItem> = emptyList(),
)

data class YouTubeChannelVideosPage(
  val videos: List<YouTubeVideoItem>,
  val continuationToken: String? = null,
)

@Serializable
data class SponsorBlockSegmentDto(
  val category: String = "",
  val segment: List<Double> = emptyList(),
  val UUID: String = "",
  val actionType: String = "skip",
)

enum class YouTubeViewMode(
  val title: String,
) {
  CARD("Card"),
  GRID("Grid"),
  LIST("List"),
}

data class YouTubeTabConfig(
  val sponsorBlockEnabled: Boolean = true,
  val sponsorBlockAutoSkip: Boolean = true,
  val skipSponsor: Boolean = true,
  val skipSelfPromo: Boolean = true,
  val skipInteraction: Boolean = true,
  val skipIntroOutro: Boolean = true,
  val skipNonMusic: Boolean = true,
  /** -1 = Auto (network-aware), 0 = Audio Only, 360..2160 = fixed target height */
  val preferredQualityHeight: Int = -1,
  val askQualityOnPlay: Boolean = true,
  val showShorts: Boolean = true,
  val viewMode: YouTubeViewMode = YouTubeViewMode.CARD,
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

  fun qualityLabel(): String =
    when (preferredQualityHeight) {
      -1 -> "Auto"
      0 -> "Audio Only"
      2160 -> "4K"
      else -> "${preferredQualityHeight}p"
    }
}

/**
 * Isolated state store for the YouTube tab (watch history, saved videos, subscriptions,
 * and SponsorBlock options). Stored in its own SharedPreferences file so existing settings stay untouched.
 */
class YouTubeTabStore(
  context: Context,
) {
  private val prefs = context.getSharedPreferences("horizon_youtube_tab_prefs", Context.MODE_PRIVATE)
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

  private val _config = MutableStateFlow(loadConfig())
  val config: StateFlow<YouTubeTabConfig> = _config.asStateFlow()

  private val _history = MutableStateFlow(loadList<YouTubeVideoItem>(KEY_HISTORY))
  val history: StateFlow<List<YouTubeVideoItem>> = _history.asStateFlow()

  private val _saved = MutableStateFlow(loadList<YouTubeVideoItem>(KEY_SAVED))
  val saved: StateFlow<List<YouTubeVideoItem>> = _saved.asStateFlow()

  private val _subscriptions = MutableStateFlow(loadList<YouTubeChannelSubscription>(KEY_SUBSCRIPTIONS))
  val subscriptions: StateFlow<List<YouTubeChannelSubscription>> = _subscriptions.asStateFlow()

  fun loadCachedSubscriptionsFeed(): List<YouTubeVideoItem> = loadList(KEY_CACHED_SUB_FEED)

  fun saveCachedSubscriptionsFeed(items: List<YouTubeVideoItem>) {
    saveList(KEY_CACHED_SUB_FEED, items.take(150))
  }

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
      .putBoolean(KEY_OPEN_DETAILS_ON_TAP, updated.askQualityOnPlay)
      .putBoolean(KEY_SHOW_SHORTS, updated.showShorts)
      .putString(KEY_VIEW_MODE, updated.viewMode.name)
      .apply()
  }

  fun recordWatch(video: YouTubeVideoItem) {
    _history.update { current ->
      val next = (listOf(video) + current.filterNot { it.videoId == video.videoId }).take(60)
      saveList(KEY_HISTORY, next)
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
      saveList(KEY_SAVED, next)
      next
    }
    return added
  }

  fun toggleSubscription(
    channelId: String,
    channelName: String,
    avatarUrl: String = "",
  ): Boolean {
    val cleanId = channelId.trim()
    if (cleanId.isBlank()) return false
    var subscribed = false
    _subscriptions.update { current ->
      val exists = current.any { it.channelId == cleanId }
      val next =
        if (exists) {
          subscribed = false
          current.filterNot { it.channelId == cleanId }
        } else {
          subscribed = true
          (listOf(YouTubeChannelSubscription(cleanId, channelName.ifBlank { cleanId }, avatarUrl = avatarUrl)) + current)
            .sortedBy { it.name.lowercase() }
        }
      saveList(KEY_SUBSCRIPTIONS, next)
      next
    }
    return subscribed
  }

  fun updateSubscriptionAvatars(avatars: Map<String, String>) {
    if (avatars.isEmpty()) return
    _subscriptions.update { current ->
      var changed = false
      val next =
        current.map { sub ->
          val resolved = avatars[sub.channelId]
          if (!resolved.isNullOrBlank() && resolved != sub.avatarUrl) {
            changed = true
            sub.copy(avatarUrl = resolved)
          } else {
            sub
          }
        }
      if (changed) saveList(KEY_SUBSCRIPTIONS, next)
      if (changed) next else current
    }
  }

  fun mergeImportedSubscriptions(imported: List<YouTubeChannelSubscription>): Int {
    if (imported.isEmpty()) return 0
    var addedCount = 0
    _subscriptions.update { current ->
      val byId = current.associateBy { it.channelId }.toMutableMap()
      imported.forEach { entry ->
        val cid = entry.channelId.trim()
        if (cid.isNotBlank() && !byId.containsKey(cid)) {
          byId[cid] = entry.copy(channelId = cid, name = entry.name.ifBlank { cid })
          addedCount++
        }
      }
      val next = byId.values.sortedBy { it.name.lowercase() }
      saveList(KEY_SUBSCRIPTIONS, next)
      next
    }
    return addedCount
  }

  fun removeSubscription(channelId: String) {
    _subscriptions.update { current ->
      val next = current.filterNot { it.channelId == channelId }
      saveList(KEY_SUBSCRIPTIONS, next)
      next
    }
  }

  fun exportSubscriptionsJson(): String {
    val entries =
      _subscriptions.value.map { sub ->
        NewPipeSubscriptionEntry(
          service_id = 0,
          url = sub.url.ifBlank { "https://www.youtube.com/channel/${sub.channelId}" },
          name = sub.name,
        )
      }
    return json.encodeToString(NewPipeSubscriptionsExport(subscriptions = entries))
  }

  /**
   * Parse NewPipe JSON, LibreTube/Piped JSON, Google Takeout CSV, OPML/XML, or plain channel URLs.
   */
  fun parseSubscriptionsText(rawText: String): List<YouTubeChannelSubscription> {
    val trimmed = rawText.trim()
    if (trimmed.isBlank()) return emptyList()

    val parsed = mutableListOf<YouTubeChannelSubscription>()
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
      runCatching {
        val elem = json.parseToJsonElement(trimmed)
        val arr: JsonArray? =
          when (elem) {
            is JsonArray -> elem
            is JsonObject -> elem["subscriptions"] as? JsonArray ?: elem["channels"] as? JsonArray
            else -> null
          }
        arr?.forEach { item ->
          val obj = item as? JsonObject ?: return@forEach
          val rawUrl =
            obj["url"]?.jsonPrimitive?.contentOrNull
              ?: obj["id"]?.jsonPrimitive?.contentOrNull
              ?: obj["channelId"]?.jsonPrimitive?.contentOrNull
              ?: return@forEach
          val name =
            obj["name"]?.jsonPrimitive?.contentOrNull
              ?: obj["title"]?.jsonPrimitive?.contentOrNull
              ?: rawUrl
          extractChannelId(rawUrl)?.let { cid ->
            parsed.add(YouTubeChannelSubscription(channelId = cid, name = name))
          }
        }
      }
      if (parsed.isNotEmpty()) return parsed.distinctBy { it.channelId }
    }

    // OPML / XML outline format (xmlUrl="...channel_id=UC...")
    val opmlRegex = Regex("""title="([^"]*)"[^>]*xmlUrl="([^"]*channel_id=([A-Za-z0-9_-]+)[^"]*)"""", RegexOption.IGNORE_CASE)
    opmlRegex.findAll(trimmed).forEach { m ->
      val title = m.groupValues[1].ifBlank { m.groupValues[3] }
      val cid = m.groupValues[3]
      parsed.add(YouTubeChannelSubscription(channelId = cid, name = title))
    }
    if (parsed.isNotEmpty()) return parsed.distinctBy { it.channelId }

    // Google Takeout CSV (`Channel Id,Channel Url,Channel Title`) or plain URL lines
    trimmed.lineSequence().forEach { line ->
      val row = line.trim()
      if (row.isBlank() || row.startsWith("Channel Id", ignoreCase = true)) return@forEach
      val cols = parseCsvRow(row)
      if (cols.size >= 3) {
        val cid = extractChannelId(cols[0]) ?: extractChannelId(cols[1])
        val title = cols[2].ifBlank { cid.orEmpty() }
        if (cid != null) {
          parsed.add(YouTubeChannelSubscription(channelId = cid, name = title))
          return@forEach
        }
      }
      extractChannelId(row)?.let { cid ->
        parsed.add(YouTubeChannelSubscription(channelId = cid, name = cid))
      }
    }
    return parsed.distinctBy { it.channelId }
  }

  private fun extractChannelId(raw: String): String? {
    val clean = raw.trim()
    if (clean.startsWith("UC") && clean.length in 20..30 && !clean.contains("/")) return clean
    val channelMatch = Regex("""(?:channel/|channel_id=)(UC[A-Za-z0-9_-]{18,28})""").find(clean)
    return channelMatch?.groupValues?.getOrNull(1)
  }

  private fun parseCsvRow(line: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    for (ch in line) {
      when {
        ch == '"' -> inQuotes = !inQuotes
        ch == ',' && !inQuotes -> {
          out.add(cur.toString().trim())
          cur.clear()
        }
        else -> cur.append(ch)
      }
    }
    out.add(cur.toString().trim())
    return out
  }

  private fun loadConfig(): YouTubeTabConfig =
    YouTubeTabConfig(
      sponsorBlockEnabled = prefs.getBoolean(KEY_SB_ENABLED, true),
      sponsorBlockAutoSkip = prefs.getBoolean(KEY_SB_AUTO_SKIP, true),
      skipSponsor = prefs.getBoolean(KEY_SB_SPONSOR, true),
      skipSelfPromo = prefs.getBoolean(KEY_SB_SELFPROMO, true),
      skipInteraction = prefs.getBoolean(KEY_SB_INTERACTION, true),
      skipIntroOutro = prefs.getBoolean(KEY_SB_INTRO_OUTRO, true),
      skipNonMusic = prefs.getBoolean(KEY_SB_NON_MUSIC, true),
      preferredQualityHeight = prefs.getInt(KEY_PREFERRED_QUALITY, -1),
      askQualityOnPlay = prefs.getBoolean(KEY_OPEN_DETAILS_ON_TAP, true),
      showShorts = prefs.getBoolean(KEY_SHOW_SHORTS, true),
      viewMode =
        runCatching { YouTubeViewMode.valueOf(prefs.getString(KEY_VIEW_MODE, YouTubeViewMode.CARD.name).orEmpty()) }
          .getOrDefault(YouTubeViewMode.CARD),
    )

  private inline fun <reified T> loadList(key: String): List<T> {
    val raw = prefs.getString(key, null).orEmpty()
    if (raw.isBlank()) return emptyList()
    return runCatching { json.decodeFromString<List<T>>(raw) }.getOrDefault(emptyList())
  }

  private inline fun <reified T> saveList(
    key: String,
    items: List<T>,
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
    private const val KEY_OPEN_DETAILS_ON_TAP = "open_details_on_tap"
    private const val KEY_SHOW_SHORTS = "show_shorts"
    private const val KEY_VIEW_MODE = "view_mode"
    private const val KEY_HISTORY = "watch_history_json"
    private const val KEY_SAVED = "saved_videos_json"
    private const val KEY_SUBSCRIPTIONS = "subscriptions_json"
    private const val KEY_CACHED_SUB_FEED = "cached_sub_feed_json"
  }
}
