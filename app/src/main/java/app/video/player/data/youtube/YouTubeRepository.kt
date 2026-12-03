/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.net.Uri
import android.util.Log
import android.util.Xml
import app.video.player.network.awaitResponse
import app.video.player.utils.media.HttpUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class YouTubeFeedCategory(
  val title: String,
  val searchFallbackQuery: String,
  val browseParams: String? = null,
) {
  TRENDING("Trending", "trending today", null),
  SUBSCRIPTIONS("Subscriptions", "", null),
  MUSIC("Music", "new music videos official", "4gINGgttdXNpY19jaGFydA%3D%3D"),
  GAMING("Gaming", "gaming highlights walkthrough", "4gIcGhpnYW1pbmdfY29ycHVzX21vc3RfcG9wdWxhcg%3D%3D"),
  TECH("Tech", "tech review smartphones", null),
  MOVIES("Trailers", "official movie trailers", "4gIKGgh0cmFpbGVycw%3D%3D"),
  HISTORY("History", "", null),
  SAVED("Saved", "", null),
}

/**
 * Pure-Kotlin ad-free YouTube repository using YouTube InnerTube APIs, RSS channel feeds,
 * and public Piped fallbacks. Filters all ad renderers and extracts direct playable streams.
 */
class YouTubeRepository(
  okHttpClient: OkHttpClient,
) {
  companion object {
    private const val TAG = "YouTubeRepository"
    private const val INNERTUBE_BASE = "https://www.youtube.com/youtubei/v1"
    private const val WEB_UA =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val VISIONOS_UA =
      "com.google.ios.youtube/1.02 (RealityDevice14,1; U; CPU OS 25_6_0 like Mac OS X;)"
    private const val ANDROID_UA =
      "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    private const val ANDROID_VR_UA =
      "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val IOS_UA =
      "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    private val VISITOR_DATA_REGEX = Regex(""""visitorData":"([^"]+)"""")
    private val CHANNEL_ID_REGEX = Regex(""""(?:externalId|channelId)":"(UC[A-Za-z0-9_-]{18,28})"""")

    private val AD_RENDERER_KEYS =
      setOf(
        "adSlotRenderer",
        "promotedSparklesWebRenderer",
        "promotedVideoRenderer",
        "searchPyvRenderer",
        "displayAdRenderer",
        "compactPromotedVideoRenderer",
        "bannerPromoRenderer",
      )

    private val PIPED_MIRRORS =
      listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.tokhmi.xyz",
        "https://pipedapi.moomoo.me",
      )
  }

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val client =
    okHttpClient
      .newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .build()

  @Volatile private var cachedVisitorData: String? = null
  @Volatile private var cachedVisitorFetchedAtMs: Long = 0L

  suspend fun fetchFeed(category: YouTubeFeedCategory): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      try {
        val items =
          if (category == YouTubeFeedCategory.TECH) {
            searchInnerTube(category.searchFallbackQuery)
          } else {
            browseTrendingInnerTube(category.browseParams)
              .ifEmpty { searchInnerTube(category.searchFallbackQuery) }
          }
        if (items.isNotEmpty()) {
          Result.success(items)
        } else {
          val piped = fetchPipedTrending()
          if (piped.isNotEmpty()) Result.success(piped) else Result.failure(IllegalStateException("No videos returned"))
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "Feed load failed: ${e.message}")
        val piped = runCatching { fetchPipedTrending() }.getOrDefault(emptyList())
        if (piped.isNotEmpty()) Result.success(piped) else Result.failure(e)
      }
    }

  suspend fun fetchSubscriptionsFeed(channels: List<YouTubeChannelSubscription>): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      if (channels.isEmpty()) return@withContext Result.success(emptyList())
      try {
        val sem = Semaphore(6)
        val combined =
          coroutineScope {
            channels
              .map { sub ->
                async {
                  sem.withPermit {
                    runCatching { fetchChannelRss(sub) }.getOrDefault(emptyList())
                  }
                }
              }.awaitAll()
              .flatten()
          }
        val sorted =
          combined
            .distinctBy { it.videoId }
            .sortedByDescending { it.publishedEpochMs }
        Result.success(sorted)
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun resolveHandlesFromText(rawText: String): List<YouTubeChannelSubscription> =
    withContext(Dispatchers.IO) {
      val handleRegex = Regex("""https?://(?:www\.)?youtube\.com/(@[A-Za-z0-9_.-]+)""", RegexOption.IGNORE_CASE)
      val handles = handleRegex.findAll(rawText).map { it.groupValues[1] }.distinct().take(40).toList()
      if (handles.isEmpty()) return@withContext emptyList()
      val sem = Semaphore(4)
      coroutineScope {
        handles
          .map { handle ->
            async {
              sem.withPermit {
                runCatching {
                  val req =
                    Request
                      .Builder()
                      .url("https://www.youtube.com/$handle")
                      .header("User-Agent", WEB_UA)
                      .get()
                      .build()
                  client.newCall(req).awaitResponse().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val html = resp.body.string()
                    val cid = CHANNEL_ID_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return@use null
                    YouTubeChannelSubscription(channelId = cid, name = handle)
                  }
                }.getOrNull()
              }
            }
          }.awaitAll()
          .filterNotNull()
      }
    }

  private suspend fun fetchChannelRss(sub: YouTubeChannelSubscription): List<YouTubeVideoItem> {
    val req =
      Request
        .Builder()
        .url("https://www.youtube.com/feeds/videos.xml?channel_id=${sub.channelId}")
        .header("User-Agent", WEB_UA)
        .get()
        .build()
    return client.newCall(req).awaitResponse().use { resp ->
      if (!resp.isSuccessful) return@use emptyList()
      val xmlText = resp.body.string()
      parseChannelRssXml(xmlText, fallbackChannelId = sub.channelId, fallbackChannelName = sub.name)
    }
  }

  private fun parseChannelRssXml(
    xmlText: String,
    fallbackChannelId: String,
    fallbackChannelName: String,
  ): List<YouTubeVideoItem> {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(StringReader(xmlText))

    val items = mutableListOf<YouTubeVideoItem>()
    var inEntry = false
    var currentTag = ""
    var videoId = ""
    var title = ""
    var author = fallbackChannelName
    var channelId = fallbackChannelId
    var published = ""
    var views = ""
    var thumb = ""

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
      when (eventType) {
        XmlPullParser.START_TAG -> {
          currentTag = parser.name.orEmpty()
          if (currentTag == "entry") {
            inEntry = true
            videoId = ""
            title = ""
            author = fallbackChannelName
            channelId = fallbackChannelId
            published = ""
            views = ""
            thumb = ""
          } else if (inEntry) {
            when (currentTag) {
              "media:thumbnail" -> {
                thumb = parser.getAttributeValue(null, "url").orEmpty()
              }
              "media:statistics" -> {
                parser.getAttributeValue(null, "views")?.toLongOrNull()?.let { v ->
                  views = formatViews(v)
                }
              }
            }
          }
        }
        XmlPullParser.TEXT -> {
          if (inEntry) {
            val text = parser.text.orEmpty()
            when (currentTag) {
              "yt:videoId" -> videoId += text
              "yt:channelId" -> channelId = text.ifBlank { channelId }
              "title" -> title += text
              "name" -> author = text.ifBlank { author }
              "published" -> published += text
            }
          }
        }
        XmlPullParser.END_TAG -> {
          if (parser.name == "entry" && inEntry) {
            inEntry = false
            val vid = videoId.trim()
            val cleanTitle = title.trim()
            if (vid.isNotBlank() && cleanTitle.isNotBlank()) {
              val epochMs = parseIsoEpochMs(published.trim())
              items.add(
                YouTubeVideoItem(
                  videoId = vid,
                  title = cleanTitle,
                  channelName = author.trim().ifBlank { fallbackChannelName },
                  channelId = channelId.trim().ifBlank { fallbackChannelId },
                  viewCountText = views,
                  uploadedText = formatRelativeDate(epochMs),
                  thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
                  publishedEpochMs = epochMs,
                ),
              )
            }
          }
          currentTag = ""
        }
      }
      eventType = parser.next()
    }
    return items
  }

  suspend fun search(query: String): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      try {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext fetchFeed(YouTubeFeedCategory.TRENDING)

        val directId =
          runCatching { HttpUtils.extractYouTubeVideoId(Uri.parse(trimmed)) }.getOrNull()
        if (directId != null) {
          val resolved = resolveStream(directId).getOrNull()
          if (resolved != null) {
            return@withContext Result.success(listOf(resolved.video) + resolved.relatedVideos)
          }
        }

        val items = searchInnerTube(trimmed)
        if (items.isNotEmpty()) {
          Result.success(items)
        } else {
          val piped = searchPiped(trimmed)
          Result.success(piped)
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "Search failed: ${e.message}")
        val piped = runCatching { searchPiped(query) }.getOrDefault(emptyList())
        if (piped.isNotEmpty()) Result.success(piped) else Result.failure(e)
      }
    }

  suspend fun resolveStream(videoId: String): Result<YouTubeStreamResult> =
    withContext(Dispatchers.IO) {
      try {
        val visitorData = fetchVisitorData(videoId)

        // 1. VISIONOS 1.02 + visitorData (un-gated adaptive streams up to 4K 2160p60 + HLS + Audio)
        val fromVisionOs =
          runCatching {
            fetchInnerTubePlayer(
              videoId = videoId,
              clientName = "VISIONOS",
              clientVersion = "1.02",
              userAgent = VISIONOS_UA,
              visitorData = visitorData,
              clientId = "101",
            )
          }.getOrNull()

        // 2. Fallback: ANDROID 20.10.38 + visitorData (returns muxed 360p full-length stream)
        val fromAndroid =
          if (fromVisionOs == null || fromVisionOs.qualities.isEmpty()) {
            runCatching {
              fetchInnerTubePlayer(
                videoId = videoId,
                clientName = "ANDROID",
                clientVersion = "20.10.38",
                userAgent = ANDROID_UA,
                visitorData = visitorData,
                clientId = "3",
              )
            }.getOrNull()
          } else {
            null
          }

        // 3. Fallback: iOS 20.10.4 + visitorData
        val fromIos =
          if ((fromVisionOs == null || fromVisionOs.qualities.isEmpty()) &&
            (fromAndroid == null || fromAndroid.qualities.isEmpty())
          ) {
            runCatching {
              fetchInnerTubePlayer(
                videoId = videoId,
                clientName = "IOS",
                clientVersion = "20.10.4",
                userAgent = IOS_UA,
                visitorData = visitorData,
                clientId = "5",
              )
            }.getOrNull()
          } else {
            null
          }

        // 4. Fallback: ANDROID_VR + visitorData
        val fromVr =
          if ((fromVisionOs == null || fromVisionOs.qualities.isEmpty()) &&
            (fromAndroid == null || fromAndroid.qualities.isEmpty()) &&
            (fromIos == null || fromIos.qualities.isEmpty())
          ) {
            runCatching {
              fetchInnerTubePlayer(
                videoId = videoId,
                clientName = "ANDROID_VR",
                clientVersion = "1.60.19",
                userAgent = ANDROID_VR_UA,
                visitorData = visitorData,
                clientId = "28",
              )
            }.getOrNull()
          } else {
            null
          }

        val playerResult =
          listOfNotNull(fromVisionOs, fromAndroid, fromIos, fromVr).firstOrNull { it.qualities.isNotEmpty() }
            ?: fetchPipedStream(videoId)
            ?: error("Could not resolve playable streams for video $videoId")

        val related = runCatching { fetchRelatedInnerTube(videoId) }.getOrDefault(emptyList())
        Result.success(playerResult.copy(relatedVideos = related))
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.e(TAG, "Stream resolution failed for $videoId", e)
        Result.failure(e)
      }
    }

  private suspend fun fetchVisitorData(videoId: String): String? {
    val now = System.currentTimeMillis()
    val existing = cachedVisitorData
    if (!existing.isNullOrBlank() && (now - cachedVisitorFetchedAtMs) < 25 * 60_000L) {
      return existing
    }

    val fetched =
      runCatching {
        val req =
          Request
            .Builder()
            .url("https://www.youtube.com/watch?v=$videoId")
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        client.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) return@use null
          val html = resp.body.string()
          VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)
        }
      }.getOrNull()

    if (!fetched.isNullOrBlank()) {
      cachedVisitorData = fetched
      cachedVisitorFetchedAtMs = now
    }
    return fetched ?: existing
  }

  private suspend fun browseTrendingInnerTube(params: String?): List<YouTubeVideoItem> {
    val paramsField = if (!params.isNullOrBlank()) ""","params":"$params"""" else ""
    val body =
      """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"US"}},"browseId":"FEtrending"$paramsField}"""
    val root = postInnerTube("browse", body, WEB_UA) ?: return emptyList()
    return extractVideoRenderers(root)
  }

  private suspend fun searchInnerTube(query: String): List<YouTubeVideoItem> {
    val escaped = jsonEscape(query)
    val body =
      """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"US"}},"query":"$escaped"}"""
    val root = postInnerTube("search", body, WEB_UA) ?: return emptyList()
    return extractVideoRenderers(root)
  }

  private suspend fun fetchRelatedInnerTube(videoId: String): List<YouTubeVideoItem> {
    val body =
      """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"US"}},"videoId":"$videoId"}"""
    val root = postInnerTube("next", body, WEB_UA) ?: return emptyList()
    return extractVideoRenderers(root).filterNot { it.videoId == videoId }.take(20)
  }

  private suspend fun fetchInnerTubePlayer(
    videoId: String,
    clientName: String,
    clientVersion: String,
    userAgent: String,
    visitorData: String?,
    clientId: String? = null,
  ): YouTubeStreamResult? {
    val extraClientFields =
      when (clientName) {
        "VISIONOS" -> ""","deviceMake":"Apple","deviceModel":"RealityDevice14,1","osName":"visionOS","osVersion":"25.6.0.23O471""""
        "ANDROID" -> ""","androidSdkVersion":34,"osName":"Android","osVersion":"14""""
        "ANDROID_VR" -> ""","androidSdkVersion":32,"osName":"Android","osVersion":"12L""""
        "IOS" -> ""","deviceMake":"Apple","deviceModel":"iPhone16,2","osName":"iPhone","osVersion":"18.3.2.22D82""""
        else -> ""
      }
    val visitorField =
      if (!visitorData.isNullOrBlank()) ""","visitorData":"${jsonEscape(visitorData)}"""" else ""
    val body =
      """{"context":{"client":{"clientName":"$clientName","clientVersion":"$clientVersion","hl":"en","gl":"IN"$visitorField$extraClientFields}},"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}"""
    val root =
      postInnerTube(
        endpoint = "player",
        jsonBody = body,
        userAgent = userAgent,
        visitorData = visitorData,
        clientId = clientId,
        clientVersion = clientVersion,
      ) ?: return null

    val playability = root["playabilityStatus"]?.jsonObject
    val status = playability?.get("status")?.jsonPrimitive?.contentOrNull
    if (status != null && status != "OK") {
      Log.w(TAG, "$clientName playability $status for $videoId")
      return null
    }

    val details = root["videoDetails"]?.jsonObject
    val title = details?.get("title")?.jsonPrimitive?.contentOrNull ?: "YouTube Video"
    val author = details?.get("author")?.jsonPrimitive?.contentOrNull ?: "YouTube"
    val channelId = details?.get("channelId")?.jsonPrimitive?.contentOrNull.orEmpty()
    val durationSec = details?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
    val isLive = details?.get("isLiveContent")?.jsonPrimitive?.booleanOrNull ?: false
    val thumb =
      details
        ?.get("thumbnail")
        ?.jsonObject
        ?.get("thumbnails")
        ?.jsonArray
        ?.lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    val streamingData = root["streamingData"]?.jsonObject ?: return null
    val adaptive = streamingData["adaptiveFormats"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
    val muxed = streamingData["formats"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
    val hlsUrl = streamingData["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull

    val audioFormats =
      adaptive
        .filter { fmt ->
          val mime = fmt["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
          mime.startsWith("audio/") && !fmt["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        }.sortedWith(
          compareByDescending<JsonObject> {
            val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (mime.contains("mp4a")) 1 else 0
          }.thenByDescending { it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0 },
        )
    val bestAudioFmt = audioFormats.firstOrNull()
    val bestAudioUrl = bestAudioFmt?.get("url")?.jsonPrimitive?.contentOrNull
    val bestAudioMime = bestAudioFmt?.get("mimeType")?.jsonPrimitive?.contentOrNull ?: "audio/mp4"
    val bestAudioLength = bestAudioFmt?.get("contentLength")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L

    val adaptiveVideoFormats =
      adaptive
        .filter { fmt ->
          val mime = fmt["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
          mime.startsWith("video/") && !fmt["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        }.sortedWith(
          compareByDescending<JsonObject> { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            .thenByDescending {
              val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
              when {
                mime.contains("avc1") -> 2
                mime.contains("vp9") -> 1
                else -> 0
              }
            }.thenByDescending { it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0 },
        )

    val muxedFormats =
      muxed
        .filter { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
        .sortedByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }

    // Probe tail byte ranges in parallel: YouTube PoToken-gates adaptive streams past ~10s (HTTP 403)
    // while ANDROID progressive muxed formats (itag=18) allow full-file seeking to the last byte.
    val (adaptiveAudioOk, adaptiveVideoOk, muxedOk) =
      coroutineScope {
        val topAdaptiveVideo = adaptiveVideoFormats.firstOrNull()
        val topMuxed = muxedFormats.firstOrNull()
        val audioCheck =
          async {
            if (bestAudioUrl != null) {
              isStreamPlayableEndToEnd(bestAudioUrl, bestAudioLength, userAgent)
            } else {
              false
            }
          }
        val videoCheck =
          async {
            val vUrl = topAdaptiveVideo?.get("url")?.jsonPrimitive?.contentOrNull
            if (vUrl != null) {
              val vLen = topAdaptiveVideo["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
              isStreamPlayableEndToEnd(vUrl, vLen, userAgent)
            } else {
              false
            }
          }
        val muxCheck =
          async {
            val mUrl = topMuxed?.get("url")?.jsonPrimitive?.contentOrNull
            if (mUrl != null) {
              val mLen = topMuxed["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
              isStreamPlayableEndToEnd(mUrl, mLen, userAgent)
            } else {
              false
            }
          }
        Triple(audioCheck.await(), videoCheck.await(), muxCheck.await())
      }

    val options = mutableListOf<YouTubeQualityOption>()
    val seenHeights = mutableSetOf<Int>()

    if (muxedOk) {
      muxedFormats.forEach { fmt ->
        val h = fmt["height"]?.jsonPrimitive?.intOrNull ?: 360
        if (seenHeights.add(h)) {
          val videoLen = fmt["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
          options.add(
            YouTubeQualityOption(
              label = "${h}p",
              height = h,
              videoUrl = fmt["url"]!!.jsonPrimitive.content,
              audioUrl = null,
              mimeType = fmt["mimeType"]?.jsonPrimitive?.contentOrNull,
              userAgent = userAgent,
              videoContentLength = videoLen,
            ),
          )
        }
      }
    }

    if (adaptiveAudioOk && adaptiveVideoOk && bestAudioUrl != null) {
      adaptiveVideoFormats.forEach { fmt ->
        val h = fmt["height"]?.jsonPrimitive?.intOrNull ?: return@forEach
        if (h < 144 || !seenHeights.add(h)) return@forEach
        val fps = fmt["fps"]?.jsonPrimitive?.intOrNull ?: 30
        val label = if (fps > 30) "${h}p$fps" else "${h}p"
        val videoLen = fmt["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
        options.add(
          YouTubeQualityOption(
            label = label,
            height = h,
            videoUrl = fmt["url"]!!.jsonPrimitive.content,
            audioUrl = bestAudioUrl,
            mimeType = fmt["mimeType"]?.jsonPrimitive?.contentOrNull,
            audioMimeType = bestAudioMime,
            userAgent = userAgent,
            videoContentLength = videoLen,
            audioContentLength = bestAudioLength,
          ),
        )
      }
    }

    if (!hlsUrl.isNullOrBlank()) {
      options.add(
        YouTubeQualityOption(
          label = if (isLive) "Live HLS" else "Auto (HLS)",
          height = if (isLive) 2160 else 1,
          videoUrl = hlsUrl,
          audioUrl = null,
          userAgent = userAgent,
          isHls = true,
        ),
      )
    }

    val fallbackMuxedForAudio = if (!adaptiveAudioOk && muxedOk) muxedFormats.firstOrNull() else null
    if (adaptiveAudioOk && bestAudioUrl != null) {
      options.add(
        YouTubeQualityOption(
          label = "Audio Only",
          height = 0,
          videoUrl = bestAudioUrl,
          audioUrl = null,
          mimeType = bestAudioMime,
          userAgent = userAgent,
          isAudioOnly = true,
          videoContentLength = bestAudioLength,
        ),
      )
    } else if (fallbackMuxedForAudio != null) {
      val mUrl = fallbackMuxedForAudio["url"]?.jsonPrimitive?.contentOrNull
      val mLen = fallbackMuxedForAudio["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
      if (!mUrl.isNullOrBlank()) {
        options.add(
          YouTubeQualityOption(
            label = "Audio Only",
            height = 0,
            videoUrl = mUrl,
            audioUrl = null,
            mimeType = "audio/mp4",
            userAgent = userAgent,
            isAudioOnly = true,
            videoContentLength = mLen,
          ),
        )
      }
    }

    if (options.isEmpty()) return null

    return YouTubeStreamResult(
      video =
        YouTubeVideoItem(
          videoId = videoId,
          title = title,
          channelName = author,
          channelId = channelId,
          durationSeconds = durationSec,
          durationText = formatDuration(durationSec),
          thumbnailUrl = thumb,
          isLive = isLive,
        ),
      qualities = options.sortedByDescending { it.height },
    )
  }

  private suspend fun isStreamPlayableEndToEnd(
    url: String,
    knownLength: Long,
    userAgent: String,
  ): Boolean {
    return try {
      var totalLen = knownLength
      if (totalLen <= 0L) {
        val probeReq =
          Request
            .Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Range", "bytes=0-65535")
            .get()
            .build()
        totalLen =
          client.newCall(probeReq).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use -1L
            val cr = resp.header("Content-Range")
            val fromCr =
              cr
                ?.substringAfterLast('/', missingDelimiterValue = "")
                ?.trim()
                ?.toLongOrNull()
                ?: -1L
            if (fromCr > 0L) {
              fromCr
            } else if (resp.code == 200) {
              resp.header("Content-Length")?.toLongOrNull() ?: -1L
            } else {
              -1L
            }
          }
      }
      if (totalLen <= 0L) return false

      val tailStart = (totalLen - 2048L).coerceAtLeast(0L)
      val tailReq =
        Request
          .Builder()
          .url(url)
          .header("User-Agent", userAgent)
          .header("Range", "bytes=$tailStart-${totalLen - 1L}")
          .get()
          .build()
      client.newCall(tailReq).awaitResponse().use { resp ->
        resp.isSuccessful
      }
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (e: Exception) {
      Log.w(TAG, "Tail probe failed: ${e.message}")
      false
    }
  }

  private suspend fun postInnerTube(
    endpoint: String,
    jsonBody: String,
    userAgent: String,
    visitorData: String? = null,
    clientId: String? = null,
    clientVersion: String? = null,
  ): JsonObject? {
    val builder =
      Request
        .Builder()
        .url("$INNERTUBE_BASE/$endpoint?prettyPrint=false")
        .header("User-Agent", userAgent)
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
    if (!visitorData.isNullOrBlank()) {
      builder.header("X-Goog-Visitor-Id", visitorData)
    }
    if (!clientId.isNullOrBlank()) {
      builder.header("X-YouTube-Client-Name", clientId)
    }
    if (!clientVersion.isNullOrBlank()) {
      builder.header("X-YouTube-Client-Version", clientVersion)
    }

    return client.newCall(builder.post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType())).build()).awaitResponse().use { resp ->
      if (!resp.isSuccessful) {
        Log.w(TAG, "InnerTube /$endpoint HTTP ${resp.code}")
        return@use null
      }
      val text = resp.body.string()
      runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
    }
  }

  private fun extractVideoRenderers(root: JsonElement): List<YouTubeVideoItem> {
    val out = mutableListOf<YouTubeVideoItem>()
    val seenIds = mutableSetOf<String>()

    fun walk(node: JsonElement) {
      when (node) {
        is JsonObject -> {
          for ((key, value) in node) {
            if (key in AD_RENDERER_KEYS) continue
            if (
              (key == "videoRenderer" || key == "compactVideoRenderer" || key == "gridVideoRenderer") &&
              value is JsonObject
            ) {
              parseVideoRenderer(value)?.let { item ->
                if (seenIds.add(item.videoId)) out.add(item)
              }
            } else {
              walk(value)
            }
          }
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }

    walk(root)
    return out
  }

  private fun parseVideoRenderer(obj: JsonObject): YouTubeVideoItem? {
    val videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull ?: return null
    val title = extractRunText(obj["title"]) ?: return null
    val channel =
      extractRunText(obj["longBylineText"])
        ?: extractRunText(obj["ownerText"])
        ?: extractRunText(obj["shortBylineText"])
        ?: "YouTube"
    val channelId =
      extractBrowseId(obj["ownerText"])
        ?: extractBrowseId(obj["longBylineText"])
        ?: extractBrowseId(obj["shortBylineText"])
        ?: ""

    val lengthText = extractRunText(obj["lengthText"]).orEmpty()
    val durationSec = parseDurationText(lengthText)
    val viewText =
      extractRunText(obj["shortViewCountText"])
        ?: extractRunText(obj["viewCountText"])
        ?: ""
    val publishedText = extractRunText(obj["publishedTimeText"]).orEmpty()
    val thumb =
      obj["thumbnail"]
        ?.jsonObject
        ?.get("thumbnails")
        ?.jsonArray
        ?.lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    val isLive =
      lengthText.isBlank() &&
        (
          extractRunText(obj["badges"])?.contains("LIVE", ignoreCase = true) == true ||
            viewText.contains("watching", ignoreCase = true)
        )

    return YouTubeVideoItem(
      videoId = videoId,
      title = title,
      channelName = channel,
      channelId = channelId,
      durationSeconds = durationSec,
      durationText = if (isLive) "LIVE" else lengthText,
      viewCountText = viewText,
      uploadedText = publishedText,
      thumbnailUrl = if (thumb.startsWith("//")) "https:$thumb" else thumb,
      isLive = isLive,
    )
  }

  private fun extractBrowseId(element: JsonElement?): String? {
    val runs = (element as? JsonObject)?.get("runs") as? JsonArray ?: return null
    for (run in runs) {
      val browseId =
        (run as? JsonObject)
          ?.get("navigationEndpoint")
          ?.jsonObject
          ?.get("browseEndpoint")
          ?.jsonObject
          ?.get("browseId")
          ?.jsonPrimitive
          ?.contentOrNull
      if (!browseId.isNullOrBlank()) return browseId
    }
    return null
  }

  private fun extractRunText(element: JsonElement?): String? {
    val obj = element as? JsonObject ?: return null
    obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
    val runs = obj["runs"] as? JsonArray ?: return null
    return runs
      .mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
      .joinToString("")
      .takeIf { it.isNotBlank() }
  }

  private suspend fun fetchPipedTrending(): List<YouTubeVideoItem> {
    for (base in PIPED_MIRRORS) {
      val list =
        runCatching {
          val req = Request.Builder().url("$base/trending?region=IN").get().build()
          client.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val arr = json.parseToJsonElement(resp.body.string()).jsonArray
            arr.mapNotNull { parsePipedItem(it.jsonObject) }
          }
        }.getOrDefault(emptyList())
      if (list.isNotEmpty()) return list
    }
    return emptyList()
  }

  private suspend fun searchPiped(query: String): List<YouTubeVideoItem> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    for (base in PIPED_MIRRORS) {
      val list =
        runCatching {
          val req = Request.Builder().url("$base/search?q=$encoded&filter=videos").get().build()
          client.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val obj = json.parseToJsonElement(resp.body.string()).jsonObject
            obj["items"]?.jsonArray.orEmpty().mapNotNull { parsePipedItem(it.jsonObject) }
          }
        }.getOrDefault(emptyList())
      if (list.isNotEmpty()) return list
    }
    return emptyList()
  }

  private suspend fun fetchPipedStream(videoId: String): YouTubeStreamResult? {
    for (base in PIPED_MIRRORS) {
      val res =
        runCatching {
          val req = Request.Builder().url("$base/streams/$videoId").get().build()
          client.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = json.parseToJsonElement(resp.body.string()).jsonObject
            val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "YouTube Video"
            val uploader = obj["uploader"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
            val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
            val thumb = obj["thumbnailUrl"]?.jsonPrimitive?.contentOrNull ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val hls = obj["hls"]?.jsonPrimitive?.contentOrNull

            val bestAudio =
              obj["audioStreams"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { it as? JsonObject }
                .sortedByDescending { it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0 }
                .firstOrNull()
                ?.get("url")
                ?.jsonPrimitive
                ?.contentOrNull

            val options = mutableListOf<YouTubeQualityOption>()
            val seen = mutableSetOf<Int>()
            obj["videoStreams"]
              ?.jsonArray
              .orEmpty()
              .mapNotNull { it as? JsonObject }
              .filter { !(it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) }
              .sortedByDescending { parseQualityHeight(it["quality"]?.jsonPrimitive?.contentOrNull) }
              .forEach { vs ->
                val videoOnly = vs["videoOnly"]?.jsonPrimitive?.booleanOrNull ?: true
                if (videoOnly && bestAudio == null) return@forEach
                val h = parseQualityHeight(vs["quality"]?.jsonPrimitive?.contentOrNull)
                if (h <= 0 || !seen.add(h)) return@forEach
                options.add(
                  YouTubeQualityOption(
                    label = vs["quality"]?.jsonPrimitive?.contentOrNull ?: "${h}p",
                    height = h,
                    videoUrl = vs["url"]!!.jsonPrimitive.content,
                    audioUrl = if (videoOnly) bestAudio else null,
                    mimeType = vs["mimeType"]?.jsonPrimitive?.contentOrNull,
                  ),
                )
              }
            if (!hls.isNullOrBlank()) {
              options.add(YouTubeQualityOption("Auto (HLS)", 1, hls, isHls = true))
            }
            if (bestAudio != null) {
              options.add(YouTubeQualityOption("Audio Only", 0, bestAudio, mimeType = "audio/mp4", isAudioOnly = true))
            }
            if (options.isEmpty()) return@use null
            YouTubeStreamResult(
              video = YouTubeVideoItem(videoId, title, uploader, durationSeconds = duration, durationText = formatDuration(duration), thumbnailUrl = thumb),
              qualities = options.sortedByDescending { it.height },
            )
          }
        }.getOrNull()
      if (res != null) return res
    }
    return null
  }

  private fun parsePipedItem(obj: JsonObject): YouTubeVideoItem? {
    val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return null
    val videoId = url.substringAfter("v=").substringBefore("&").takeIf { it.isNotBlank() } ?: return null
    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return null
    val channel = obj["uploaderName"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
    val channelId = obj["uploaderUrl"]?.jsonPrimitive?.contentOrNull?.substringAfterLast("/")?.takeIf { it.startsWith("UC") }.orEmpty()
    val dur = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
    val thumb = obj["thumbnail"]?.jsonPrimitive?.contentOrNull ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    val views = obj["views"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let(::formatViews).orEmpty()
    val uploaded = obj["uploadedDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
    return YouTubeVideoItem(
      videoId = videoId,
      title = title,
      channelName = channel,
      channelId = channelId,
      durationSeconds = dur,
      durationText = if (dur > 0) formatDuration(dur) else "LIVE",
      viewCountText = views,
      uploadedText = uploaded,
      thumbnailUrl = thumb,
      isLive = dur <= 0,
    )
  }

  private fun parseIsoEpochMs(iso: String): Long =
    runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)

  private fun formatRelativeDate(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
    return when {
      diffSec < 3600L -> "${(diffSec / 60L).coerceAtLeast(1L)}m ago"
      diffSec < 86_400L -> "${diffSec / 3600L}h ago"
      diffSec < 86_400L * 30L -> "${diffSec / 86_400L}d ago"
      else ->
        runCatching {
          DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ROOT)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMs))
        }.getOrDefault("")
    }
  }

  private fun parseDurationText(text: String): Int {
    val parts = text.trim().split(":").mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
      2 -> parts[0] * 60 + parts[1]
      3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
      else -> 0
    }
  }

  private fun parseQualityHeight(quality: String?): Int =
    Regex("""(\d{3,4})p""").find(quality.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

  private fun formatDuration(sec: Int): String {
    if (sec <= 0) return ""
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
  }

  private fun formatViews(views: Long): String =
    when {
      views >= 1_000_000L -> "%.1fM views".format(Locale.ROOT, views / 1_000_000.0)
      views >= 1_000L -> "%.1fK views".format(Locale.ROOT, views / 1_000.0)
      views > 0L -> "$views views"
      else -> ""
    }

  private fun jsonEscape(value: String): String =
    buildString {
      value.forEach { ch ->
        when (ch) {
          '"' -> append("\\\"")
          '\\' -> append("\\\\")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          '\t' -> append("\\t")
          else -> append(ch)
        }
      }
    }
}
