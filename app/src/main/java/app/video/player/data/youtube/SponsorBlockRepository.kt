/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.util.Log
import android.util.LruCache
import app.video.player.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Queries the public SponsorBlock API (`sponsor.ajay.app`) for crowd-sourced skip segments
 * (sponsors, self-promotions, interaction reminders, intros, outros, and off-topic music).
 */
class SponsorBlockRepository(
  okHttpClient: OkHttpClient,
  private val tabStore: YouTubeTabStore,
) {
  companion object {
    private const val TAG = "SponsorBlockRepository"
    private const val BASE_URL = "https://sponsor.ajay.app/api/skipSegments"
  }

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val client =
    okHttpClient
      .newBuilder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(8, TimeUnit.SECONDS)
      .build()

  private val cache = LruCache<String, List<SponsorBlockSegmentDto>>(64)

  suspend fun fetchSegments(videoId: String): List<SponsorBlockSegmentDto> =
    withContext(Dispatchers.IO) {
      val cfg = tabStore.config.value
      if (!cfg.sponsorBlockEnabled) return@withContext emptyList()
      val categories = cfg.enabledCategories()
      if (categories.isEmpty()) return@withContext emptyList()

      val cacheKey = "${videoId}_${categories.joinToString(",")}"
      cache.get(cacheKey)?.let { return@withContext it }

      try {
        val categoriesJson = categories.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        val url =
          BASE_URL
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("videoID", videoId)
            .addQueryParameter("categories", categoriesJson)
            .build()
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).awaitResponse().use { resp ->
          if (resp.code == 404) {
            cache.put(cacheKey, emptyList())
            return@withContext emptyList()
          }
          if (!resp.isSuccessful) {
            Log.w(TAG, "SponsorBlock HTTP ${resp.code} for $videoId")
            return@withContext emptyList()
          }
          val body = resp.body.string()
          val parsed =
            json
              .decodeFromString<List<SponsorBlockSegmentDto>>(body)
              .filter { it.actionType == "skip" && it.segment.size >= 2 && it.segment[1] > it.segment[0] }
          cache.put(cacheKey, parsed)
          parsed
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "SponsorBlock lookup failed for $videoId: ${e.message}")
        emptyList()
      }
    }
}
