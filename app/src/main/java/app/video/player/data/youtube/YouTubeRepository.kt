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
import android.net.Uri
import android.util.Log
import android.util.Xml
import app.video.player.network.awaitResponse
import app.video.player.utils.media.HttpUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import kotlinx.serialization.json.longOrNull
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

class YouTubeBotCheckRequiredException(
  val videoId: String,
  val reason: String,
) : IllegalStateException("YouTube verification required for $videoId: $reason")

enum class YouTubeFeedCategory(
  val title: String,
  val searchFallbackQuery: String = "",
  val browseParams: String? = null,
) {
  SUBSCRIPTIONS("Subscriptions"),
  MUSIC("Music", searchFallbackQuery = "top music hits official video", browseParams = "4gINGgt5dG1hX2NoYXJ0cw%3D%3D"),
  PLAYLIST("Playlist"),
  SAVED("Saved"),
  HISTORY("History"),
  DOWNLOAD("Download"),
}

/**
 * Pure-Kotlin ad-free YouTube repository using YouTube InnerTube APIs, WebView BotGuard PoTokens,
 * Chromium session auth (`SAPISIDHASH`), RSS channel feeds, Invidious, and Piped fallbacks.
 */
class YouTubeRepository(
  okHttpClient: OkHttpClient,
  context: Context? = null,
) {
  companion object {
    private const val TAG = "YouTubeRepository"
    private const val INNERTUBE_BASE = "https://www.youtube.com/youtubei/v1"
    private const val WEB_UA =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MWEB_UA =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val TV_UA =
      "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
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
    private val OG_IMAGE_REGEX = Regex("""<meta\s+(?:property|name)="og:image"\s+content="([^"]+)"""")
    private val CHANNEL_AVATAR_REGEX = Regex(""""avatar":\{"thumbnails":\[\{"url":"([^"]+)"""")
    private val YT_AVATAR_SIZE_REGEX = Regex("""=s\d+-""")
    private val HLS_RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val HLS_FPS_REGEX = Regex("""FRAME-RATE=([0-9.]+)""")
    private val HLS_BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""")
    private val HLS_CODECS_REGEX = Regex("""CODECS="([^"]+)"""")
    private val HLS_AUDIO_GROUP_REGEX = Regex("""AUDIO="([^"]+)"""")
    private val HLS_MEDIA_GROUP_REGEX = Regex("""GROUP-ID="([^"]+)"""")
    private val HLS_MEDIA_URI_REGEX = Regex("""URI="([^"]+)"""")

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
        "https://api.piped.private.coffee",
        "https://pipedapi.r4fo.com",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.kavin.rocks",
      )

    private val STATIC_INVIDIOUS_MIRRORS =
      listOf(
        "https://yt.chocolatemoo53.com",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
      )
  }

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val client =
    okHttpClient
      .newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .build()
  private val cookieFreeClient =
    client
      .newBuilder()
      .cookieJar(CookieJar.NO_COOKIES)
      .build()
  private val fastClient =
    cookieFreeClient
      .newBuilder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .build()
  private val botGuardHelper = YouTubeBotGuardHelper(context, client)
  private val musicApi =
    YouTubeMusicApi(
      client = client,
      cookieFreeClient = cookieFreeClient,
      json = json,
      glProvider = ::activeGl,
    )

  @Volatile var regionCode: String = "IN"
  @Volatile private var cachedVisitorData: String? = null
  @Volatile private var cachedVisitorFetchedAtMs: Long = 0L
  @Volatile private var cachedInvidiousMirrors: List<String> = emptyList()
  @Volatile private var cachedInvidiousFetchedAtMs: Long = 0L
  private data class CachedStreamEntry(
    val result: YouTubeStreamResult,
    val fetchedAtMs: Long,
    val hasMetadata: Boolean = true,
  )

  private val channelAvatarCache = ConcurrentHashMap<String, String>()
  private val streamCache = ConcurrentHashMap<String, CachedStreamEntry>()
  private val inFlightStreamResolutions = ConcurrentHashMap<String, Deferred<Result<YouTubeStreamResult>>>()
  private val streamResolveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private fun normalizeAvatarUrl(rawUrl: String): String {
    val clean = rawUrl.trim().replace("\\u002F", "/").replace("\\/", "/")
    val fixedScheme = if (clean.startsWith("//")) "https:$clean" else clean
    return if (fixedScheme.contains("yt3.googleusercontent.com")) {
      YT_AVATAR_SIZE_REGEX.replaceFirst(fixedScheme, "=s240-")
    } else {
      fixedScheme
    }
  }

  private fun extractChannelAvatarFromHtml(html: String): String? {
    val raw =
      OG_IMAGE_REGEX.find(html)?.groupValues?.getOrNull(1)
        ?: CHANNEL_AVATAR_REGEX.find(html)?.groupValues?.getOrNull(1)
        ?: return null
    val normalized = normalizeAvatarUrl(raw)
    return normalized.takeIf { it.startsWith("http") && !it.contains("youtube_social_icon") }
  }

  /**
   * Streams mobile channel HTML in chunks and closes the response as soon as the avatar URL
   * is discovered (~280 KB vs ~2.3 MB desktop HTML), cutting download overhead by ~88%.
   */
  private suspend fun fetchSingleChannelAvatar(cid: String): String? {
    val req =
      Request
        .Builder()
        .url("https://m.youtube.com/channel/$cid")
        .header("User-Agent", MWEB_UA)
        .header("Accept-Language", "en-US,en;q=0.9")
        .get()
        .build()
    return fastClient.newCall(req).awaitResponse().use { resp ->
      if (!resp.isSuccessful) return@use null
      val reader = resp.body.charStream()
      val buf = CharArray(8192)
      val acc = StringBuilder(65536)
      var totalRead = 0
      while (totalRead < 650_000) {
        val count = reader.read(buf)
        if (count <= 0) break
        acc.append(buf, 0, count)
        totalRead += count
        // Check once we have enough buffered or see og:image / yt3 marker
        if (acc.indexOf("og:image", startIndex = maxOf(0, acc.length - count - 64)) >= 0 ||
          acc.indexOf("\"avatar\"", startIndex = maxOf(0, acc.length - count - 64)) >= 0
        ) {
          extractChannelAvatarFromHtml(acc.toString())?.let { return@use it }
        }
      }
      extractChannelAvatarFromHtml(acc.toString())
    }
  }

  suspend fun fetchChannelAvatars(
    channelIds: List<String>,
    existingAvatars: Map<String, String> = emptyMap(),
    onBatchResolved: (Map<String, String>) -> Unit = {},
  ): Map<String, String> =
    withContext(Dispatchers.IO) {
      val needed =
        channelIds
          .asSequence()
          .map { it.trim() }
          .filter { it.startsWith("UC") }
          .distinct()
          .filter { cid ->
            existingAvatars[cid].isNullOrBlank() && channelAvatarCache[cid].isNullOrBlank()
          }.toList()

      val resolvedMap =
        channelIds
          .asSequence()
          .mapNotNull { cid ->
            val cached = existingAvatars[cid]?.takeIf { it.isNotBlank() } ?: channelAvatarCache[cid]
            if (cached != null) cid to cached else null
          }.toMap(mutableMapOf())

      if (needed.isEmpty()) return@withContext resolvedMap

      val sem = Semaphore(8)
      needed.chunked(8).forEach { chunk ->
        val chunkResolved =
          coroutineScope {
            chunk
              .map { cid ->
                async {
                  sem.withPermit {
                    runCatching {
                      val avatar = fetchSingleChannelAvatar(cid) ?: return@runCatching null
                      channelAvatarCache[cid] = avatar
                      cid to avatar
                    }.getOrNull()
                  }
                }
              }.awaitAll()
              .filterNotNull()
              .toMap()
          }
        if (chunkResolved.isNotEmpty()) {
          resolvedMap.putAll(chunkResolved)
          onBatchResolved(chunkResolved)
        }
      }
      resolvedMap
    }

  fun invalidateSessionCaches() {
    cachedVisitorData = null
    cachedVisitorFetchedAtMs = 0L
    musicApi.resetSessionState()
    botGuardHelper.invalidate()
  }

  suspend fun fetchYouTubeMusicHome(
    chipParams: String? = null,
    accountPlaylistsFallback: List<YouTubePlaylist> = emptyList(),
  ): Result<YouTubeMusicHomeData> =
    withContext(Dispatchers.IO) {
      try {
        val data =
          musicApi.fetchHome(
            chipParams = chipParams,
            accountPlaylistsFallback = accountPlaylistsFallback,
          )
        if (data.shelves.isNotEmpty() || data.likedSongs.isNotEmpty() || data.accountCollections.isNotEmpty()) {
          Result.success(data)
        } else {
          // Fallback to existing trending/music search if WEB_REMIX returned nothing
          val fallback = fetchMusicFeedPage().getOrNull()
          if (fallback != null && fallback.videos.isNotEmpty()) {
            Result.success(
              YouTubeMusicHomeData(
                chips = data.chips,
                shelves =
                  listOf(
                    YouTubeMusicShelf(
                      id = "music_fallback",
                      title = "Trending Music",
                      style = YouTubeMusicShelfStyle.QUICK_PICKS,
                      items = fallback.videos.map { YouTubeMusicShelfItem.Track(it) },
                    ),
                  ),
                isAuthenticated = data.isAuthenticated,
              ),
            )
          } else {
            Result.failure(IllegalStateException("No YouTube Music content returned"))
          }
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "YouTube Music home load failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun fetchYouTubeMusicHomeContinuation(
    continuationToken: String,
  ): Result<Pair<List<YouTubeMusicShelf>, String?>> =
    withContext(Dispatchers.IO) {
      try {
        Result.success(musicApi.fetchHomeContinuation(continuationToken))
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "YouTube Music home continuation failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun fetchYouTubeMusicRadioNext(
    videoId: String,
    playlistId: String? = null,
  ): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      try {
        Result.success(musicApi.fetchRadioNext(videoId = videoId, playlistId = playlistId))
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "YouTube Music radio next failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun searchYouTubeMusic(
    query: String,
    filter: YouTubeMusicSearchFilter = YouTubeMusicSearchFilter.ALL,
    continuationToken: String? = null,
  ): Result<YouTubeMusicSearchData> =
    withContext(Dispatchers.IO) {
      try {
        val result = musicApi.search(query = query, filter = filter, continuationToken = continuationToken)
        if (result.topResult != null || result.shelves.isNotEmpty() || continuationToken != null) {
          Result.success(result)
        } else {
          // Fallback to regular search if WEB_REMIX search is empty
          val regular = searchPageInnerTube(query = query, continuationToken = null)
          if (regular.videos.isNotEmpty()) {
            Result.success(
              YouTubeMusicSearchData(
                shelves =
                  listOf(
                    YouTubeMusicShelf(
                      id = "music_search_fallback",
                      title = "Results",
                      style = YouTubeMusicShelfStyle.SEARCH_LIST,
                      items = regular.videos.map { YouTubeMusicShelfItem.Track(it) },
                    ),
                  ),
              ),
            )
          } else {
            Result.success(result)
          }
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "YouTube Music search failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun fetchYouTubeMusicCollectionDetail(
    collection: YouTubeMusicCollection,
    continuationToken: String? = null,
  ): Result<YouTubeMusicCollectionDetail> =
    withContext(Dispatchers.IO) {
      try {
        val detail = musicApi.fetchCollectionDetail(collection = collection, continuationToken = continuationToken)
        if (detail.tracks.isNotEmpty() || detail.relatedCollections.isNotEmpty() || continuationToken != null) {
          Result.success(detail)
        } else if (collection.playlistId.isNotBlank()) {
          val fallbackVideos = fetchPlaylistVideos(collection.playlistId).getOrDefault(emptyList())
          Result.success(detail.copy(tracks = fallbackVideos))
        } else {
          Result.success(detail)
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "YouTube Music collection fetch failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun fetchMusicFeedPage(continuationToken: String? = null): Result<YouTubeChannelVideosPage> =
    withContext(Dispatchers.IO) {
      try {
        if (!continuationToken.isNullOrBlank()) {
          val page = searchPageInnerTube(query = null, continuationToken = continuationToken)
          return@withContext if (page.videos.isNotEmpty() || page.continuationToken != null) {
            Result.success(page)
          } else {
            Result.failure(IllegalStateException("No more music videos available"))
          }
        }

        val gl = activeGl()
        val countryLabel = YouTubeCountries.OPTIONS.firstOrNull { it.code.equals(gl, ignoreCase = true) }?.label.orEmpty()
        val primaryQuery =
          if (gl.equals("IN", ignoreCase = true)) {
            "latest bollywood hindi punjabi songs official music video"
          } else if (countryLabel.isNotBlank()) {
            "latest official music video new songs $countryLabel"
          } else {
            "latest official music video trending songs"
          }

        val (chartItems, searchPage, extraSongsPage) =
          coroutineScope {
            val chartJob = async { runCatching { browseTrendingInnerTube(YouTubeFeedCategory.MUSIC.browseParams) }.getOrDefault(emptyList()) }
            val primaryJob = async { runCatching { searchPageInnerTube(query = primaryQuery, continuationToken = null) }.getOrDefault(YouTubeChannelVideosPage(emptyList(), null)) }
            val extraJob = async { runCatching { searchPageInnerTube(query = "top trending music hits official video", continuationToken = null) }.getOrDefault(YouTubeChannelVideosPage(emptyList(), null)) }
            Triple(chartJob.await(), primaryJob.await(), extraJob.await())
          }

        val combined =
          (chartItems + searchPage.videos + extraSongsPage.videos)
            .distinctBy { it.videoId }
        val nextToken = searchPage.continuationToken ?: extraSongsPage.continuationToken

        if (combined.isNotEmpty()) {
          Result.success(YouTubeChannelVideosPage(videos = combined, continuationToken = nextToken))
        } else {
          val piped = fetchPipedTrending()
          if (piped.isNotEmpty()) {
            Result.success(YouTubeChannelVideosPage(videos = piped, continuationToken = null))
          } else {
            Result.failure(IllegalStateException("No music videos returned"))
          }
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "Music feed load failed: ${e.message}")
        Result.failure(e)
      }
    }

  suspend fun fetchAccountPlaylists(): Result<List<YouTubePlaylist>> =
    withContext(Dispatchers.IO) {
      if (!YouTubeAuthHelper.hasAuthenticatedSession()) {
        return@withContext Result.failure(IllegalStateException("Not signed into YouTube"))
      }
      try {
        val gl = activeGl()
        val clientJson = """{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"$gl"}"""
        val collected = linkedMapOf<String, YouTubePlaylist>()
        for (browseId in listOf("FEplaylist_aggregation", "FElibrary")) {
          val root =
            postInnerTube(
              endpoint = "browse",
              jsonBody = """{"context":{"client":$clientJson},"browseId":"$browseId"}""",
              userAgent = WEB_UA,
              useAuthCookies = true,
            )
          if (root != null) {
            extractAccountPlaylists(root).forEach { playlist ->
              collected.putIfAbsent(playlist.playlistId, playlist)
            }
          }
          if (collected.isNotEmpty()) break
        }
        Result.success(collected.values.toList())
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun fetchPlaylistVideos(playlistId: String): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      try {
        val cleanId = playlistId.trim()
        if (cleanId.isBlank()) return@withContext Result.success(emptyList())
        val gl = activeGl()
        val browseId = if (cleanId.startsWith("VL")) cleanId else "VL$cleanId"
        val useAuth = YouTubeAuthHelper.hasAuthenticatedSession()
        val clientJson = """{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"$gl"}"""
        val root =
          postInnerTube(
            endpoint = "browse",
            jsonBody = """{"context":{"client":$clientJson},"browseId":"${jsonEscape(browseId)}"}""",
            userAgent = WEB_UA,
            useAuthCookies = useAuth,
          ) ?: return@withContext Result.failure(IllegalStateException("Unable to load playlist videos"))
        Result.success(extractVideoRenderers(root))
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun fetchFeed(category: YouTubeFeedCategory): Result<List<YouTubeVideoItem>> =
    withContext(Dispatchers.IO) {
      try {
        val items =
          if (category.searchFallbackQuery.isNotBlank()) {
            browseTrendingInnerTube(category.browseParams)
              .ifEmpty { searchInnerTube(category.searchFallbackQuery) }
          } else {
            emptyList()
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
        if (YouTubeAuthHelper.hasAuthenticatedSession()) {
          val innerTubeFeed = runCatching { fetchAccountSubscriptionsFeed() }.getOrDefault(emptyList())
          if (innerTubeFeed.isNotEmpty()) {
            return@withContext Result.success(innerTubeFeed)
          }
        }
        val sem = Semaphore(12)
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
        val sorted = sortSubscriptionVideos(combined.distinctBy { it.videoId })
        Result.success(sorted)
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private suspend fun fetchAccountSubscriptionsFeed(): List<YouTubeVideoItem> {
    val gl = activeGl()
    val clientJson = """{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"$gl"}"""
    val collected = linkedMapOf<String, YouTubeVideoItem>()
    var continuation: String? = null
    var page = 0
    do {
      val body =
        if (continuation == null) {
          """{"context":{"client":$clientJson},"browseId":"FEsubscriptions"}"""
        } else {
          """{"context":{"client":$clientJson},"continuation":"${jsonEscape(continuation)}"}"""
        }
      val root =
        postInnerTube(
          endpoint = "browse",
          jsonBody = body,
          userAgent = WEB_UA,
          useAuthCookies = true,
        ) ?: break
      extractVideoRenderers(root).forEach { item ->
        collected.putIfAbsent(item.videoId, item)
      }
      continuation = extractContinuationToken(root)
      page++
    } while (!continuation.isNullOrBlank() && page < 2 && collected.size < 80)
    return sortSubscriptionVideos(collected.values.toList())
  }

  private fun sortSubscriptionVideos(videos: List<YouTubeVideoItem>): List<YouTubeVideoItem> =
    videos.sortedWith(
      compareByDescending<YouTubeVideoItem> { it.isUpcoming }
        .thenBy { item ->
          when {
            !item.isUpcoming -> 0L
            item.publishedEpochMs > 0L -> item.publishedEpochMs
            else -> Long.MAX_VALUE
          }
        }.thenByDescending { item ->
          if (item.isUpcoming) 0L else item.publishedEpochMs
        },
    )

  /**
   * Fetches subscribed channels from the user's signed-in YouTube WebView session via InnerTube
   * (`FEchannels` with continuation pages, falling back to `guide` when needed).
   */
  suspend fun fetchAccountSubscriptions(): Result<List<YouTubeChannelSubscription>> =
    withContext(Dispatchers.IO) {
      if (!YouTubeAuthHelper.hasAuthenticatedSession()) {
        return@withContext Result.failure(IllegalStateException("Not signed into YouTube"))
      }
      try {
        val collected = linkedMapOf<String, YouTubeChannelSubscription>()
        val clientJson = """{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"IN"}"""
        var continuation: String? = null
        var page = 0
        do {
          val body =
            if (continuation == null) {
              """{"context":{"client":$clientJson},"browseId":"FEchannels"}"""
            } else {
              """{"context":{"client":$clientJson},"continuation":"${jsonEscape(continuation)}"}"""
            }
          val root =
            postInnerTube(
              endpoint = "browse",
              jsonBody = body,
              userAgent = WEB_UA,
              useAuthCookies = true,
            ) ?: break
          extractChannelSubscriptions(root).forEach { sub ->
            collected.putIfAbsent(sub.channelId, sub)
          }
          val nextToken = extractContinuationToken(root)
          continuation = if (nextToken != null && nextToken != continuation) nextToken else null
          page++
        } while (continuation != null && page < 20)

        if (collected.isEmpty()) {
          val guideRoot =
            postInnerTube(
              endpoint = "guide",
              jsonBody = """{"context":{"client":$clientJson}}""",
              userAgent = WEB_UA,
              useAuthCookies = true,
            )
          if (guideRoot != null) {
            extractChannelSubscriptions(guideRoot).forEach { sub ->
              collected.putIfAbsent(sub.channelId, sub)
            }
          }
        }

        val list = collected.values.sortedBy { it.name.lowercase() }
        if (list.isEmpty()) {
          Result.failure(IllegalStateException("Could not load subscriptions from YouTube Account"))
        } else {
          Result.success(list)
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun fetchChannelVideosPage(
    channel: YouTubeChannelSubscription,
    continuationToken: String? = null,
  ): Result<YouTubeChannelVideosPage> =
    withContext(Dispatchers.IO) {
      try {
        val body =
          if (continuationToken.isNullOrBlank()) {
            """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"IN"}},"browseId":"${jsonEscape(channel.channelId)}","params":"EgZ2aWRlb3PyBgQKAjoA"}"""
          } else {
            """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"IN"}},"continuation":"${jsonEscape(continuationToken)}"}"""
          }

        val (browseRoot, rssItems) =
          coroutineScope {
            val browseJob = async { postInnerTube("browse", body, WEB_UA) }
            val rssJob =
              async {
                if (continuationToken.isNullOrBlank()) {
                  runCatching { fetchChannelRss(channel) }.getOrDefault(emptyList())
                } else {
                  emptyList()
                }
              }
            browseJob.await() to rssJob.await()
          }

        val fallbackAvatar = channel.avatarUrl.ifBlank { channelAvatarCache[channel.channelId].orEmpty() }
        val browseVideos =
          browseRoot
            ?.let { root ->
              extractVideoRenderers(
                root = root,
                fallbackChannelId = channel.channelId,
                fallbackChannelName = channel.name,
                fallbackChannelAvatarUrl = fallbackAvatar,
              )
            }.orEmpty()
        val nextToken = browseRoot?.let(::extractContinuationToken)

        // Prepend RSS items only on page 1 so recent Shorts/live items remain visible when showShorts is enabled,
        // while full-length channel uploads backfill cleanly across pages.
        val merged =
          if (continuationToken.isNullOrBlank() && rssItems.isNotEmpty()) {
            val browseById = browseVideos.associateBy { it.videoId }
            val enrichedRss =
              rssItems.map { item ->
                val rich = browseById[item.videoId]
                if (rich != null) {
                  rich.copy(publishedEpochMs = item.publishedEpochMs)
                } else {
                  item.copy(channelAvatarUrl = item.channelAvatarUrl.ifBlank { fallbackAvatar })
                }
              }
            sortSubscriptionVideos((enrichedRss + browseVideos).distinctBy { it.videoId })
          } else {
            browseVideos
          }

        if (merged.isEmpty() && nextToken == null && browseRoot == null) {
          Result.failure(IllegalStateException("Unable to load channel videos"))
        } else {
          Result.success(YouTubeChannelVideosPage(videos = merged, continuationToken = nextToken))
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "Channel videos fetch failed for ${channel.channelId}: ${e.message}")
        if (continuationToken.isNullOrBlank()) {
          val fallbackRss = runCatching { fetchChannelRss(channel) }.getOrDefault(emptyList())
          if (fallbackRss.isNotEmpty()) {
            return@withContext Result.success(YouTubeChannelVideosPage(videos = fallbackRss, continuationToken = null))
          }
        }
        Result.failure(e)
      }
    }

  suspend fun fetchChannelPlaylistsPage(
    channel: YouTubeChannelSubscription,
    continuationToken: String? = null,
  ): Result<YouTubeChannelPlaylistsPage> =
    withContext(Dispatchers.IO) {
      try {
        val gl = activeGl()
        val useAuth = YouTubeAuthHelper.hasAuthenticatedSession()
        val clientJson = """{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"$gl"}"""
        val body =
          if (continuationToken.isNullOrBlank()) {
            """{"context":{"client":$clientJson},"browseId":"${jsonEscape(channel.channelId)}","params":"EglwbGF5bGlzdHPyBgQKAkIA"}"""
          } else {
            """{"context":{"client":$clientJson},"continuation":"${jsonEscape(continuationToken)}"}"""
          }
        var browseRoot = postInnerTube("browse", body, WEB_UA, useAuthCookies = useAuth)
        var playlists =
          browseRoot
            ?.let { extractPlaylists(it, fallbackChannelName = channel.name, markAsAccount = true) }
            .orEmpty()
        var nextToken = browseRoot?.let(::extractContinuationToken)

        // Some channel layouts expose custom tab params for "Playlists"; probe if initial params yielded none.
        if (continuationToken.isNullOrBlank() && playlists.isEmpty() && browseRoot != null) {
          val tabParams = extractChannelTabParams(browseRoot, "Playlists")
          if (!tabParams.isNullOrBlank() && tabParams != "EglwbGF5bGlzdHPyBgQKAkIA") {
            val fallbackBody =
              """{"context":{"client":$clientJson},"browseId":"${jsonEscape(channel.channelId)}","params":"${jsonEscape(tabParams)}"}"""
            val fallbackRoot = postInnerTube("browse", fallbackBody, WEB_UA, useAuthCookies = useAuth)
            if (fallbackRoot != null) {
              browseRoot = fallbackRoot
              playlists = extractPlaylists(fallbackRoot, fallbackChannelName = channel.name, markAsAccount = true)
              nextToken = extractContinuationToken(fallbackRoot)
            }
          }
        }

        if (browseRoot == null) {
          Result.failure(IllegalStateException("Unable to load channel playlists"))
        } else {
          Result.success(YouTubeChannelPlaylistsPage(playlists = playlists, continuationToken = nextToken))
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.w(TAG, "Channel playlists fetch failed for ${channel.channelId}: ${e.message}")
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
                    val avatar = extractChannelAvatarFromHtml(html).orEmpty()
                    if (avatar.isNotBlank()) channelAvatarCache[cid] = avatar
                    YouTubeChannelSubscription(channelId = cid, name = handle, avatarUrl = avatar)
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
    return fastClient.newCall(req).awaitResponse().use { resp ->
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
    var linkHref = ""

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
            linkHref = ""
          } else if (inEntry) {
            when (currentTag) {
              "link" -> {
                val rel = parser.getAttributeValue(null, "rel").orEmpty()
                if (rel.isBlank() || rel == "alternate") {
                  linkHref = parser.getAttributeValue(null, "href").orEmpty()
                }
              }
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
              val isShort =
                linkHref.contains("/shorts/", ignoreCase = true) ||
                  cleanTitle.contains("#short", ignoreCase = true)
              items.add(
                YouTubeVideoItem(
                  videoId = vid,
                  title = cleanTitle,
                  channelName = author.trim().ifBlank { fallbackChannelName },
                  channelId = channelId.trim().ifBlank { fallbackChannelId },
                  viewCountText = views,
                  uploadedText = formatRelativeDate(epochMs),
                  thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
                  isShort = isShort,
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
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())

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

  suspend fun resolveStream(
    videoId: String,
    forceRefresh: Boolean = false,
    includeMetadata: Boolean = true,
  ): Result<YouTubeStreamResult> {
    if (forceRefresh) {
      streamCache.remove(videoId)
      inFlightStreamResolutions.remove(videoId)
    } else {
      val now = System.currentTimeMillis()
      streamCache[videoId]?.let { cached ->
        if (now - cached.fetchedAtMs < 20 * 60_000L) {
          if (!includeMetadata || cached.hasMetadata) {
            return Result.success(cached.result)
          }
          val enriched = enrichStreamMetadata(cached.result)
          streamCache[videoId] = CachedStreamEntry(enriched, cached.fetchedAtMs, hasMetadata = true)
          return Result.success(enriched)
        }
        streamCache.remove(videoId, cached)
      }
      inFlightStreamResolutions[videoId]?.let { existing ->
        if (existing.isActive) {
          val joined = existing.await()
          if (!includeMetadata) return joined
          return joined.map { stream ->
            if (streamCache[videoId]?.hasMetadata == true) {
              stream
            } else {
              val enriched = enrichStreamMetadata(stream)
              streamCache[videoId] = CachedStreamEntry(enriched, System.currentTimeMillis(), hasMetadata = true)
              enriched
            }
          }
        }
      }
    }

    val deferred =
      streamResolveScope.async {
        resolveStreamUncached(videoId, includeMetadata = includeMetadata)
      }
    inFlightStreamResolutions[videoId] = deferred
    return try {
      val result = deferred.await()
      result.onSuccess { stream ->
        if (streamCache.size >= 40) {
          val cutoff = System.currentTimeMillis() - 20 * 60_000L
          streamCache.entries.removeIf { it.value.fetchedAtMs < cutoff }
          if (streamCache.size >= 40) {
            streamCache.clear()
          }
        }
        streamCache[videoId] = CachedStreamEntry(stream, System.currentTimeMillis(), hasMetadata = includeMetadata)
      }
      result
    } finally {
      inFlightStreamResolutions.remove(videoId, deferred)
    }
  }

  private suspend fun resolveStreamUncached(
    videoId: String,
    includeMetadata: Boolean = true,
  ): Result<YouTubeStreamResult> =
    coroutineScope {
      var metaDeferred: Deferred<YouTubeNextMetadata>? = null
      try {
        val botCheckReason = AtomicReference<String?>(null)
        val hasAuthSession = YouTubeAuthHelper.hasAuthenticatedSession()
        if (includeMetadata) {
          // Fetch /next (chapters/description/related) in parallel with /player to cut switch latency.
          metaDeferred =
            async {
              runCatching { fetchVideoDetailsAndRelated(videoId) }.getOrDefault(YouTubeNextMetadata())
            }
        }
        val visitorData = fetchVisitorData(videoId)

        suspend fun tryClient(
          clientName: String,
          clientVersion: String,
          userAgent: String,
          clientId: String?,
          poToken: String? = null,
          sendSessionAuth: Boolean = false,
        ): YouTubeStreamResult? =
          runCatching {
            fetchInnerTubePlayer(
              videoId = videoId,
              clientName = clientName,
              clientVersion = clientVersion,
              userAgent = userAgent,
              visitorData = visitorData,
              clientId = clientId,
              poToken = poToken,
              sendSessionAuth = sendSessionAuth,
              botCheckReasonOut = botCheckReason,
            )
          }.getOrNull()?.takeIf { it.qualities.isNotEmpty() }

        // 1. Fast tokenless VISIONOS 1.02 (un-gated adaptive streams up to 4K 2160p60 + HLS + Audio)
        var playerResult =
          tryClient("VISIONOS", "1.02", VISIONOS_UA, "101")

        // 2. If signed in / verified via Chromium WebView, try authenticated cookie-backed clients
        if (playerResult == null && hasAuthSession) {
          val authPoToken = botGuardHelper.getOrMintPoToken(visitorData ?: videoId)
          playerResult =
            tryClient("TVHTML5", "7.20250312.16.00", TV_UA, "7", poToken = authPoToken, sendSessionAuth = true)
              ?: tryClient("MWEB", "2.20250312.04.00", MWEB_UA, "2", poToken = authPoToken, sendSessionAuth = true)
              ?: tryClient("WEB", "2.20250312.04.00", WEB_UA, "1", poToken = authPoToken, sendSessionAuth = true)
        }

        // 3. Mint an anonymous WebView BotGuard PoToken and try PoToken-compatible InnerTube clients
        if (playerResult == null) {
          val poToken = botGuardHelper.getOrMintPoToken(visitorData ?: videoId)
          if (!poToken.isNullOrBlank()) {
            playerResult =
              tryClient("VISIONOS", "1.02", VISIONOS_UA, "101", poToken = poToken)
                ?: tryClient("MWEB", "2.20250312.04.00", MWEB_UA, "2", poToken = poToken)
          }
          if (playerResult == null) {
            playerResult =
              tryClient("ANDROID", "20.10.38", ANDROID_UA, "3", poToken = poToken)
                ?: tryClient("IOS", "20.10.4", IOS_UA, "5", poToken = poToken)
                ?: tryClient("ANDROID_VR", "1.60.19", ANDROID_VR_UA, "28", poToken = poToken)
          }
        }

        // 4. Remote Invidious API mirrors (returns direct + proxied adaptive streams up to 4K even on bot-walled IPs)
        if (playerResult == null) {
          playerResult = fetchInvidiousStream(videoId)
        }

        // 5. Piped fallback
        if (playerResult == null) {
          playerResult = fetchPipedStream(videoId)
        }

        val resolved =
          playerResult
            ?: run {
              metaDeferred?.cancel()
              val botReason = botCheckReason.get()
              if (!botReason.isNullOrBlank()) {
                throw YouTubeBotCheckRequiredException(videoId, botReason)
              }
              error("Could not resolve playable streams for video $videoId")
            }

        if (!includeMetadata) {
          return@coroutineScope Result.success(
            mergeStreamMetadata(resolved = resolved, meta = YouTubeNextMetadata()),
          )
        }

        val meta = metaDeferred?.await() ?: YouTubeNextMetadata()
        val fallbackCaptions =
          if (resolved.captions.isEmpty()) {
            runCatching { fetchCaptionsFallback(videoId, visitorData) }.getOrDefault(emptyList())
          } else {
            emptyList()
          }
        Result.success(mergeStreamMetadata(resolved = resolved, meta = meta, fallbackCaptions = fallbackCaptions))
      } catch (cancel: CancellationException) {
        metaDeferred?.cancel()
        throw cancel
      } catch (e: Exception) {
        metaDeferred?.cancel()
        Log.e(TAG, "Stream resolution failed for $videoId", e)
        Result.failure(e)
      }
    }

  private fun mergeStreamMetadata(
    resolved: YouTubeStreamResult,
    meta: YouTubeNextMetadata,
    fallbackCaptions: List<YouTubeCaptionTrack> = emptyList(),
  ): YouTubeStreamResult {
    val mergedDescription = meta.description.ifBlank { resolved.description }
    val mergedChapters =
      meta.chapters
        .ifEmpty { resolved.chapters }
        .ifEmpty {
          YouTubeChapterParser.parse(
            description = mergedDescription,
            durationSeconds = resolved.video.durationSeconds,
          )
        }
    return resolved.copy(
      relatedVideos = meta.relatedVideos.ifEmpty { resolved.relatedVideos },
      description = mergedDescription,
      captions = resolved.captions.ifEmpty { fallbackCaptions },
      chapters = mergedChapters,
    )
  }

  private suspend fun enrichStreamMetadata(resolved: YouTubeStreamResult): YouTubeStreamResult =
    coroutineScope {
      val videoId = resolved.video.videoId
      val metaDeferred = async { runCatching { fetchVideoDetailsAndRelated(videoId) }.getOrDefault(YouTubeNextMetadata()) }
      val captionsDeferred =
        async {
          if (resolved.captions.isEmpty()) {
            runCatching { fetchCaptionsFallback(videoId) }.getOrDefault(emptyList())
          } else {
            emptyList()
          }
        }
      mergeStreamMetadata(
        resolved = resolved,
        meta = metaDeferred.await(),
        fallbackCaptions = captionsDeferred.await(),
      )
    }

  /** Merges asynchronously fetched metadata/captions into cached streams so repeat opens stay complete. */
  fun mergeCachedStreamMetadata(
    videoId: String,
    relatedVideos: List<YouTubeVideoItem> = emptyList(),
    description: String = "",
    chapters: List<YouTubeChapter> = emptyList(),
    captions: List<YouTubeCaptionTrack> = emptyList(),
  ) {
    streamCache.computeIfPresent(videoId) { _, existing ->
      val merged =
        mergeStreamMetadata(
          resolved = existing.result,
          meta =
            YouTubeNextMetadata(
              description = description,
              relatedVideos = relatedVideos,
              chapters = chapters,
            ),
          fallbackCaptions = captions,
        )
      existing.copy(result = merged, hasMetadata = existing.hasMetadata || captions.isNotEmpty() || relatedVideos.isNotEmpty())
    }
  }

  /** Pre-warms YouTube visitorData before the user opens a video sheet. */
  suspend fun warmVisitorData() {
    fetchVisitorData("dQw4w9WgXcQ")
  }

  /** Fetches captions via secondary mobile InnerTube clients when primary streams lacked tracks. */
  suspend fun fetchCaptionsFallback(videoId: String): List<YouTubeCaptionTrack> =
    fetchCaptionsFallback(videoId = videoId, visitorData = fetchVisitorData(videoId))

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
            .url("https://www.youtube.com/embed/$videoId")
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        cookieFreeClient.newCall(req).awaitResponse().use { resp ->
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

  private fun activeGl(): String = regionCode.trim().uppercase(Locale.ROOT).ifBlank { "IN" }

  private suspend fun browseTrendingInnerTube(params: String?): List<YouTubeVideoItem> {
    val gl = activeGl()
    val paramsField = if (!params.isNullOrBlank()) ""","params":"$params"""" else ""
    val body =
      """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"$gl"}},"browseId":"FEtrending"$paramsField}"""
    val root = postInnerTube("browse", body, WEB_UA) ?: return emptyList()
    return extractVideoRenderers(root)
  }

  private suspend fun searchInnerTube(query: String): List<YouTubeVideoItem> =
    searchPageInnerTube(query = query, continuationToken = null).videos

  private suspend fun searchPageInnerTube(
    query: String?,
    continuationToken: String?,
  ): YouTubeChannelVideosPage {
    val gl = activeGl()
    val body =
      if (!continuationToken.isNullOrBlank()) {
        """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"$gl"}},"continuation":"${jsonEscape(continuationToken)}"}"""
      } else {
        val escaped = jsonEscape(query.orEmpty())
        """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"$gl"}},"query":"$escaped"}"""
      }
    val root = postInnerTube("search", body, WEB_UA) ?: return YouTubeChannelVideosPage(emptyList(), null)
    return YouTubeChannelVideosPage(
      videos = extractVideoRenderers(root),
      continuationToken = extractContinuationToken(root),
    )
  }

  suspend fun fetchVideoDetailsAndRelated(videoId: String): YouTubeNextMetadata =
    withContext(Dispatchers.IO) {
      val gl = activeGl()
      val body =
        """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"$gl"}},"videoId":"$videoId"}"""
      val root = postInnerTube("next", body, WEB_UA) ?: return@withContext YouTubeNextMetadata()
      val description = extractDescriptionFromNext(root)
      val related = extractVideoRenderers(root).filterNot { it.videoId == videoId }.take(20)
      val commentsToken = extractCommentsTokenFromNext(root)
      val chapters = extractChaptersFromNext(root).ifEmpty { YouTubeChapterParser.parse(description) }
      YouTubeNextMetadata(
        description = description,
        relatedVideos = related,
        commentsContinuationToken = commentsToken,
        chapters = chapters,
      )
    }

  suspend fun fetchVideoComments(continuationToken: String): Result<YouTubeCommentsPage> =
    withContext(Dispatchers.IO) {
      try {
        val gl = activeGl()
        val body =
          """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"en","gl":"$gl"}},"continuation":"${jsonEscape(continuationToken)}"}"""
        val root =
          postInnerTube("next", body, WEB_UA)
            ?: return@withContext Result.failure(IllegalStateException("Unable to load comments"))

        val out = mutableListOf<YouTubeComment>()
        val seenIds = mutableSetOf<String>()
        val mutations =
          root["frameworkUpdates"]
            ?.jsonObject
            ?.get("entityBatchUpdate")
            ?.jsonObject
            ?.get("mutations")
            ?.jsonArray
            .orEmpty()

        mutations.forEach { entry ->
          val payload = (entry as? JsonObject)?.get("payload")?.jsonObject ?: return@forEach
          val cep = payload["commentEntityPayload"]?.jsonObject ?: return@forEach
          val props = cep["properties"]?.jsonObject ?: return@forEach
          val id = props["commentId"]?.jsonPrimitive?.contentOrNull ?: cep["key"]?.jsonPrimitive?.contentOrNull ?: return@forEach
          val text = props["content"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          if (text.isBlank()) return@forEach
          val authorObj = cep["author"]?.jsonObject
          val authorName =
            authorObj?.get("displayName")?.jsonPrimitive?.contentOrNull
              ?.ifBlank { "Viewer" }
              ?: "Viewer"
          val avatarUrl =
            authorObj?.get("avatarThumbnailUrl")?.jsonPrimitive?.contentOrNull
              ?.let(::normalizeAvatarUrl)
              .orEmpty()
          val published = props["publishedTime"]?.jsonPrimitive?.contentOrNull.orEmpty()
          val toolbar = cep["toolbar"]?.jsonObject
          val likes =
            toolbar?.get("likeCountNotliked")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "0" }
              ?: toolbar?.get("likeCountLiked")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "0" }
              ?: ""
          val replies =
            toolbar?.get("replyCount")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "0" }
              ?: ""
          if (seenIds.add(id)) {
            out.add(
              YouTubeComment(
                id = id,
                author = authorName,
                avatarUrl = avatarUrl,
                text = text,
                publishedText = published,
                likeCount = likes,
                replyCount = replies,
              ),
            )
          }
        }

        val nextToken = extractContinuationToken(root)
        Result.success(YouTubeCommentsPage(comments = out, continuationToken = nextToken))
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private fun extractCommentsTokenFromNext(root: JsonElement): String? {
    fun walk(node: JsonElement): String? =
      when (node) {
        is JsonObject -> {
          val sec = node["itemSectionRenderer"]?.jsonObject
          val secId = sec?.get("sectionIdentifier")?.jsonPrimitive?.contentOrNull.orEmpty()
          if (sec != null && secId.contains("comment", ignoreCase = true)) {
            extractContinuationToken(sec)
          } else {
            var found: String? = null
            for (v in node.values) {
              found = walk(v)
              if (found != null) break
            }
            found
          }
        }
        is JsonArray -> {
          var found: String? = null
          for (x in node) {
            found = walk(x)
            if (found != null) break
          }
          found
        }
        else -> null
      }
    return walk(root)
  }

  private fun extractDescriptionFromNext(root: JsonElement): String {
    fun walk(node: JsonElement): String? =
      when (node) {
        is JsonObject -> {
          val direct =
            node["attributedDescription"]
              ?.jsonObject
              ?.get("content")
              ?.jsonPrimitive
              ?.contentOrNull
              ?.trim()
          if (!direct.isNullOrBlank()) {
            direct
          } else {
            val secondary =
              node["videoSecondaryInfoRenderer"]
                ?.jsonObject
                ?.get("attributedDescription")
                ?.jsonObject
                ?.get("content")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                ?: extractRunText(node["videoSecondaryInfoRenderer"]?.jsonObject?.get("description"))
            if (!secondary.isNullOrBlank()) {
              secondary
            } else {
              var found: String? = null
              for (value in node.values) {
                found = walk(value)
                if (found != null) break
              }
              found
            }
          }
        }
        is JsonArray -> {
          var found: String? = null
          for (item in node) {
            found = walk(item)
            if (found != null) break
          }
          found
        }
        else -> null
      }
    return walk(root).orEmpty()
  }

  private fun extractChaptersFromNext(root: JsonElement): List<YouTubeChapter> {
    val rawPoints = mutableListOf<Pair<Long, String>>()
    fun walk(node: JsonElement) {
      when (node) {
        is JsonObject -> {
          val ch = node["chapterRenderer"]?.jsonObject
          if (ch != null) {
            val startMs =
              ch["timeRangeStartMillis"]?.jsonPrimitive?.longOrNull
                ?: ch["timeRangeStartMillis"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            val title = extractRunText(ch["title"])?.trim()
            if (startMs != null && startMs >= 0L && !title.isNullOrBlank()) {
              rawPoints.add(startMs to title)
            }
          }
          node.values.forEach(::walk)
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }
    walk(root)
    val sorted = rawPoints.distinctBy { it.first }.sortedBy { it.first }
    return if (sorted.size >= 2) YouTubeChapterParser.withComputedEnds(sorted) else emptyList()
  }

  private suspend fun fetchInnerTubePlayer(
    videoId: String,
    clientName: String,
    clientVersion: String,
    userAgent: String,
    visitorData: String?,
    clientId: String? = null,
    poToken: String? = null,
    sendSessionAuth: Boolean = false,
    botCheckReasonOut: AtomicReference<String?>? = null,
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
    val poTokenField =
      if (!poToken.isNullOrBlank()) ""","serviceIntegrityDimensions":{"poToken":"${jsonEscape(poToken)}"}""" else ""
    val body =
      """{"context":{"client":{"clientName":"$clientName","clientVersion":"$clientVersion","hl":"en","gl":"${activeGl()}"$visitorField$extraClientFields}},"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true$poTokenField}"""
    val root =
      postInnerTube(
        endpoint = "player",
        jsonBody = body,
        userAgent = userAgent,
        visitorData = visitorData,
        clientId = clientId,
        clientVersion = clientVersion,
        useAuthCookies = sendSessionAuth,
      ) ?: return null

    val playability = root["playabilityStatus"]?.jsonObject
    val status = playability?.get("status")?.jsonPrimitive?.contentOrNull
    if (status != null && status != "OK") {
      val reason = playability["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
      Log.w(TAG, "$clientName playability $status ($reason) for $videoId")
      if (status == "LOGIN_REQUIRED" || reason.contains("bot", ignoreCase = true) || reason.contains("Sign in", ignoreCase = true)) {
        cachedVisitorData = null
        cachedVisitorFetchedAtMs = 0L
        botCheckReasonOut?.compareAndSet(null, reason.ifBlank { "Sign in to confirm you're not a bot" })
      }
      return null
    }

    val details = root["videoDetails"]?.jsonObject
    val title = details?.get("title")?.jsonPrimitive?.contentOrNull ?: "YouTube Video"
    val author = details?.get("author")?.jsonPrimitive?.contentOrNull ?: "YouTube"
    val channelId = details?.get("channelId")?.jsonPrimitive?.contentOrNull.orEmpty()
    val description = details?.get("shortDescription")?.jsonPrimitive?.contentOrNull.orEmpty()
    val durationSec = details?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
    val isLive =
      (details?.get("isLive")?.jsonPrimitive?.booleanOrNull == true) ||
        (details?.get("isLiveContent")?.jsonPrimitive?.booleanOrNull == true && durationSec == 0)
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
    val bestMp4AudioFmt =
      audioFormats.firstOrNull {
        it["mimeType"]?.jsonPrimitive?.contentOrNull?.contains("mp4", ignoreCase = true) == true
      } ?: audioFormats.firstOrNull()
    val bestWebmAudioFmt =
      audioFormats.firstOrNull {
        it["mimeType"]?.jsonPrimitive?.contentOrNull?.contains("webm", ignoreCase = true) == true
      } ?: audioFormats.firstOrNull()
    val bestAudioFmt = bestMp4AudioFmt ?: audioFormats.firstOrNull()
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
    // For live streams or HLS-only responses, verify the HLS manifest/variant is actually reachable.
    val (adaptiveAudioOk, adaptiveVideoOk, muxedOk, hlsProbe) =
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
        val hlsCheck =
          async {
            if (!hlsUrl.isNullOrBlank()) {
              probeHlsManifest(hlsUrl, userAgent, useAuthCookies = sendSessionAuth)
            } else {
              HlsProbeResult.UNPLAYABLE
            }
          }
        HlsCheckedTuple(audioCheck.await(), videoCheck.await(), muxCheck.await(), hlsCheck.await())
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
              useAuthCookies = sendSessionAuth,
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
        val videoMime = fmt["mimeType"]?.jsonPrimitive?.contentOrNull
        val matchedAudioFmt =
          if (videoMime?.contains("webm", ignoreCase = true) == true) {
            bestWebmAudioFmt ?: bestAudioFmt
          } else {
            bestMp4AudioFmt ?: bestAudioFmt
          }
        val matchedAudioUrl = matchedAudioFmt?.get("url")?.jsonPrimitive?.contentOrNull ?: bestAudioUrl
        val matchedAudioMime = matchedAudioFmt?.get("mimeType")?.jsonPrimitive?.contentOrNull ?: bestAudioMime
        val matchedAudioLen = matchedAudioFmt?.get("contentLength")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: bestAudioLength
        options.add(
          YouTubeQualityOption(
            label = label,
            height = h,
            videoUrl = fmt["url"]!!.jsonPrimitive.content,
            audioUrl = matchedAudioUrl,
            mimeType = videoMime,
            audioMimeType = matchedAudioMime,
            userAgent = userAgent,
            useAuthCookies = sendSessionAuth,
            videoContentLength = videoLen,
            audioContentLength = matchedAudioLen,
          ),
        )
      }
    }

    if (hlsProbe.playable && !hlsUrl.isNullOrBlank()) {
      appendHlsQualityOptions(
        options = options,
        hlsProbe = hlsProbe,
        masterHlsUrl = hlsUrl,
        isLive = isLive,
        userAgent = userAgent,
        useAuthCookies = sendSessionAuth,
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
          useAuthCookies = sendSessionAuth,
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
            useAuthCookies = sendSessionAuth,
            videoContentLength = mLen,
          ),
        )
      }
    }

    if (options.isEmpty()) return null

    val captions = extractCaptionsFromPlayer(root, userAgent = userAgent, useAuthCookies = sendSessionAuth)
    return YouTubeStreamResult(
      video =
        YouTubeVideoItem(
          videoId = videoId,
          title = title,
          channelName = author,
          channelId = channelId,
          durationSeconds = durationSec,
          durationText = if (isLive) "LIVE" else formatDuration(durationSec),
          thumbnailUrl = thumb,
          isLive = isLive,
        ),
      qualities = options.sortedByDescending { it.height },
      description = description,
      captions = captions,
    )
  }

  private fun normalizeCaptionVttUrl(rawUrl: String): String =
    if (rawUrl.contains("fmt=")) {
      rawUrl.replace(Regex("""([?&])fmt=[^&]*"""), "$1fmt=vtt")
    } else {
      "$rawUrl${if (rawUrl.contains('?')) '&' else '?'}fmt=vtt"
    }

  private suspend fun fetchCaptionsFallback(
    videoId: String,
    visitorData: String?,
  ): List<YouTubeCaptionTrack> {
    val visitorField = if (!visitorData.isNullOrBlank()) ""","visitorData":"${jsonEscape(visitorData)}"""" else ""
    val clients =
      listOf(
        Triple("IOS", "20.10.4", IOS_UA to "5"),
        Triple("ANDROID", "20.10.38", ANDROID_UA to "3"),
      )
    for ((clientName, clientVersion, uaAndId) in clients) {
      val (ua, cid) = uaAndId
      val extra =
        when (clientName) {
          "IOS" -> ""","deviceMake":"Apple","deviceModel":"iPhone16,2","osName":"iPhone","osVersion":"18.3.2.22D82""""
          else -> ""","androidSdkVersion":34,"osName":"Android","osVersion":"14""""
        }
      val body =
        """{"context":{"client":{"clientName":"$clientName","clientVersion":"$clientVersion","hl":"en","gl":"${activeGl()}"$visitorField$extra}},"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}"""
      val root =
        runCatching {
          postInnerTube(
            endpoint = "player",
            jsonBody = body,
            userAgent = ua,
            visitorData = visitorData,
            clientId = cid,
            clientVersion = clientVersion,
            useAuthCookies = false,
          )
        }.getOrNull() ?: continue
      val tracks = extractCaptionsFromPlayer(root, userAgent = ua, useAuthCookies = false)
      if (tracks.isNotEmpty()) return tracks
    }
    return emptyList()
  }

  private fun extractCaptionsFromPlayer(
    root: JsonObject,
    userAgent: String? = null,
    useAuthCookies: Boolean = false,
  ): List<YouTubeCaptionTrack> {
    val tracks =
      root["captions"]
        ?.jsonObject
        ?.get("playerCaptionsTracklistRenderer")
        ?.jsonObject
        ?.get("captionTracks")
        ?.jsonArray
        .orEmpty()
    return tracks.mapNotNull { item ->
      val obj = item as? JsonObject ?: return@mapNotNull null
      val rawUrl = obj["baseUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val vttUrl = normalizeCaptionVttUrl(rawUrl)
      val lang = obj["languageCode"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val label = extractRunText(obj["name"]) ?: lang.ifBlank { "Captions" }
      val vssId = obj["vssId"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val kind = obj["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val isAuto = vssId.startsWith("a.") || kind.equals("asr", ignoreCase = true)
      YouTubeCaptionTrack(
        languageCode = lang,
        label = label,
        url = vttUrl,
        isAutoGenerated = isAuto,
        userAgent = userAgent,
        useAuthCookies = useAuthCookies,
      )
    }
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

  private data class HlsVariant(
    val height: Int,
    val fps: Int,
    val bandwidth: Long,
    val url: String,
    val codecs: String?,
    val inlineManifest: String?,
  )

  private data class HlsProbeResult(
    val playable: Boolean,
    val variants: List<HlsVariant> = emptyList(),
  ) {
    companion object {
      val UNPLAYABLE = HlsProbeResult(playable = false)
    }
  }

  private data class HlsCheckedTuple(
    val audioOk: Boolean,
    val videoOk: Boolean,
    val muxOk: Boolean,
    val hls: HlsProbeResult,
  )

  private fun appendHlsQualityOptions(
    options: MutableList<YouTubeQualityOption>,
    hlsProbe: HlsProbeResult,
    masterHlsUrl: String,
    isLive: Boolean,
    userAgent: String?,
    useAuthCookies: Boolean,
  ) {
    val expandVariants =
      (isLive || options.none { !it.isAudioOnly && !it.isHls }) && hlsProbe.variants.isNotEmpty()
    if (expandVariants) {
      hlsProbe.variants.forEach { variant ->
        val label = if (variant.fps > 30) "${variant.height}p${variant.fps}" else "${variant.height}p"
        options.add(
          YouTubeQualityOption(
            label = label,
            height = variant.height,
            videoUrl = variant.url,
            audioUrl = null,
            mimeType = variant.codecs?.let { "video/mp4; codecs=\"$it\"" },
            userAgent = userAgent,
            isHls = true,
            useAuthCookies = useAuthCookies,
            inlineHlsManifest = variant.inlineManifest,
          ),
        )
      }
      options.add(
        YouTubeQualityOption(
          label = if (isLive) "Auto (Live HLS)" else "Auto (HLS)",
          height = 1,
          videoUrl = masterHlsUrl,
          audioUrl = null,
          userAgent = userAgent,
          isHls = true,
          useAuthCookies = useAuthCookies,
        ),
      )
    } else {
      options.add(
        YouTubeQualityOption(
          label = if (isLive) "Live HLS" else "Auto (HLS)",
          height = if (isLive) 2160 else 1,
          videoUrl = masterHlsUrl,
          audioUrl = null,
          userAgent = userAgent,
          isHls = true,
          useAuthCookies = useAuthCookies,
        ),
      )
    }
  }

  private fun parseHlsMasterQualities(
    masterBody: String,
    masterBaseUrl: HttpUrl,
  ): List<HlsVariant> {
    val audioMediaByGroup = linkedMapOf<String, MutableList<String>>()
    val lines = masterBody.lineSequence().map { it.trim() }.toList()

    for (line in lines) {
      if (!line.startsWith("#EXT-X-MEDIA:", ignoreCase = true)) continue
      if (!line.contains("TYPE=AUDIO", ignoreCase = true)) continue
      val groupId = HLS_MEDIA_GROUP_REGEX.find(line)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
      val resolvedLine =
        HLS_MEDIA_URI_REGEX.replace(line) { match ->
          val resolved = masterBaseUrl.resolve(match.groupValues[1])?.toString() ?: match.groupValues[1]
          """URI="$resolved""""
        }
      audioMediaByGroup.getOrPut(groupId) { mutableListOf() }.add(resolvedLine)
    }

    val bestByResolution = linkedMapOf<Pair<Int, Boolean>, HlsVariant>()
    var pendingStreamInf: String? = null
    for (line in lines) {
      if (line.isEmpty()) continue
      if (line.startsWith("#")) {
        if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
          pendingStreamInf = line
        }
        continue
      }
      val streamInf = pendingStreamInf ?: continue
      pendingStreamInf = null
      val resolvedUrl = masterBaseUrl.resolve(line)?.toString() ?: continue
      val resMatch = HLS_RESOLUTION_REGEX.find(streamInf) ?: continue
      val w = resMatch.groupValues[1].toIntOrNull() ?: 0
      val h = resMatch.groupValues[2].toIntOrNull() ?: 0
      val height = if (w > 0 && h > 0) minOf(w, h) else h
      if (height < 144) continue
      val fps = HLS_FPS_REGEX.find(streamInf)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.roundToInt() ?: 30
      val bandwidth = HLS_BANDWIDTH_REGEX.find(streamInf)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
      val codecs = HLS_CODECS_REGEX.find(streamInf)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
      val audioGroup = HLS_AUDIO_GROUP_REGEX.find(streamInf)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
      val mediaLines = audioGroup?.let { audioMediaByGroup[it] }.orEmpty()
      val inlineManifest =
        if (mediaLines.isNotEmpty()) {
          buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-INDEPENDENT-SEGMENTS")
            mediaLines.forEach(::appendLine)
            appendLine(streamInf)
            appendLine(resolvedUrl)
          }
        } else {
          null
        }
      val key = height to (fps > 30)
      val existing = bestByResolution[key]
      if (existing == null || bandwidth > existing.bandwidth) {
        bestByResolution[key] =
          HlsVariant(
            height = height,
            fps = fps,
            bandwidth = bandwidth,
            url = resolvedUrl,
            codecs = codecs,
            inlineManifest = inlineManifest,
          )
      }
    }

    return bestByResolution.values.sortedWith(
      compareByDescending<HlsVariant> { it.height }
        .thenByDescending { it.fps }
        .thenByDescending { it.bandwidth },
    )
  }

  private suspend fun probeHlsManifest(
    url: String,
    userAgent: String,
    useAuthCookies: Boolean = false,
  ): HlsProbeResult {
    return try {
      val httpClient = if (useAuthCookies) client else cookieFreeClient
      val req =
        Request
          .Builder()
          .url(url)
          .header("User-Agent", userAgent)
          .get()
          .build()
      val (masterFinalUrl, masterBody) =
        httpClient.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) {
            Log.w(TAG, "HLS master manifest probe returned HTTP ${resp.code}")
            return@use null
          }
          val text = resp.body.string().takeIf { it.contains("#EXTM3U") } ?: return@use null
          resp.request.url to text
        } ?: return HlsProbeResult.UNPLAYABLE

      val parsedVariants = parseHlsMasterQualities(masterBody, masterFinalUrl)

      val firstVariantUrl =
        parsedVariants.firstOrNull()?.url
          ?: masterBody
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?.let { line -> masterFinalUrl.resolve(line)?.toString() }
          ?: return HlsProbeResult(playable = true, variants = parsedVariants)

      val variantReq =
        Request
          .Builder()
          .url(firstVariantUrl)
          .header("User-Agent", userAgent)
          .get()
          .build()
      val (variantFinalUrl, variantBody) =
        httpClient.newCall(variantReq).awaitResponse().use { resp ->
          if (!resp.isSuccessful) {
            Log.w(TAG, "HLS variant probe returned HTTP ${resp.code}")
            return@use null
          }
          val text = resp.body.string().takeIf { it.contains("#EXTM3U") } ?: return@use null
          resp.request.url to text
        } ?: return HlsProbeResult.UNPLAYABLE

      val firstSegmentUrl =
        variantBody
          .lineSequence()
          .map { it.trim() }
          .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
          ?.let { line -> variantFinalUrl.resolve(line)?.toString() }
          ?: return HlsProbeResult(playable = true, variants = parsedVariants)

      val segmentReq =
        Request
          .Builder()
          .url(firstSegmentUrl)
          .header("User-Agent", userAgent)
          .header("Range", "bytes=0-1023")
          .get()
          .build()
      httpClient.newCall(segmentReq).awaitResponse().use { resp ->
        if (!resp.isSuccessful) {
          Log.w(TAG, "HLS segment probe returned HTTP ${resp.code}")
          return@use HlsProbeResult.UNPLAYABLE
        }
        HlsProbeResult(playable = true, variants = parsedVariants)
      }
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (e: Exception) {
      Log.w(TAG, "HLS probe failed: ${e.message}")
      HlsProbeResult.UNPLAYABLE
    }
  }

  private suspend fun postInnerTube(
    endpoint: String,
    jsonBody: String,
    userAgent: String,
    visitorData: String? = null,
    clientId: String? = null,
    clientVersion: String? = null,
    useAuthCookies: Boolean = false,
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
    if (useAuthCookies) {
      YouTubeAuthHelper.buildSapIsidAuthHeader()?.let { auth ->
        builder.header("Authorization", auth)
        builder.header("X-Origin", "https://www.youtube.com")
        builder.header("X-Goog-AuthUser", "0")
      }
      YouTubeAuthHelper.cookieHeaderString()?.let { cookieHeader ->
        builder.header("Cookie", cookieHeader)
      }
    }

    val httpClient = if (useAuthCookies) client else cookieFreeClient
    return httpClient.newCall(builder.post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType())).build()).awaitResponse().use { resp ->
      if (!resp.isSuccessful) {
        Log.w(TAG, "InnerTube /$endpoint HTTP ${resp.code}")
        return@use null
      }
      val text = resp.body.string()
      val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
      if (!useAuthCookies && cachedVisitorData.isNullOrBlank()) {
        val responseVisitor =
          parsed
            ?.get("responseContext")
            ?.jsonObject
            ?.get("visitorData")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        if (responseVisitor != null) {
          cachedVisitorData = responseVisitor
          cachedVisitorFetchedAtMs = System.currentTimeMillis()
        }
      }
      parsed
    }
  }

  private fun extractVideoRenderers(
    root: JsonElement,
    fallbackChannelId: String = "",
    fallbackChannelName: String = "YouTube",
    fallbackChannelAvatarUrl: String = "",
  ): List<YouTubeVideoItem> {
    val out = mutableListOf<YouTubeVideoItem>()
    val seenIds = mutableSetOf<String>()

    fun walk(
      node: JsonElement,
      insideShortsContainer: Boolean,
    ) {
      when (node) {
        is JsonObject -> {
          for ((key, value) in node) {
            if (key in AD_RENDERER_KEYS) continue
            val isShortsKey = insideShortsKey(key) || insideShortsContainer
            when {
              (key == "videoRenderer" ||
                key == "compactVideoRenderer" ||
                key == "gridVideoRenderer" ||
                key == "playlistVideoRenderer") &&
                value is JsonObject -> {
                parseVideoRenderer(
                  obj = value,
                  forceShort = isShortsKey,
                  fallbackChannelId = fallbackChannelId,
                  fallbackChannelName = fallbackChannelName,
                  fallbackChannelAvatarUrl = fallbackChannelAvatarUrl,
                )?.let { item ->
                  if (seenIds.add(item.videoId)) out.add(item)
                }
              }
              key == "lockupViewModel" && value is JsonObject -> {
                parseLockupViewModel(
                  obj = value,
                  forceShort = isShortsKey,
                  fallbackChannelId = fallbackChannelId,
                  fallbackChannelName = fallbackChannelName,
                  fallbackChannelAvatarUrl = fallbackChannelAvatarUrl,
                )?.let { item ->
                  if (seenIds.add(item.videoId)) out.add(item)
                }
              }
              else -> walk(value, isShortsKey)
            }
          }
        }
        is JsonArray -> node.forEach { walk(it, insideShortsContainer) }
        else -> Unit
      }
    }

    walk(root, insideShortsContainer = false)
    return out
  }

  private fun extractAccountPlaylists(root: JsonElement): List<YouTubePlaylist> =
    extractPlaylists(root, fallbackChannelName = "YouTube", markAsAccount = true)

  private fun extractChannelTabParams(
    root: JsonElement,
    tabTitle: String,
  ): String? {
    fun walk(node: JsonElement): String? =
      when (node) {
        is JsonObject -> {
          val tab = node["tabRenderer"]?.jsonObject
          val title = tab?.get("title")?.jsonPrimitive?.contentOrNull?.trim()
          if (title.equals(tabTitle, ignoreCase = true)) {
            val params =
              tab?.get("endpoint")
                ?.jsonObject
                ?.get("browseEndpoint")
                ?.jsonObject
                ?.get("params")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
            if (!params.isNullOrBlank()) return params
          }
          for ((_, value) in node) {
            walk(value)?.let { return it }
          }
          null
        }
        is JsonArray -> {
          for (item in node) {
            walk(item)?.let { return it }
          }
          null
        }
        else -> null
      }
    return walk(root)
  }

  private fun extractPlaylists(
    root: JsonElement,
    fallbackChannelName: String = "YouTube",
    markAsAccount: Boolean = true,
  ): List<YouTubePlaylist> {
    val out = linkedMapOf<String, YouTubePlaylist>()

    fun parseLegacyPlaylist(obj: JsonObject): YouTubePlaylist? {
      val pid = obj["playlistId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
      val title = extractRunText(obj["title"])?.takeIf { it.isNotBlank() } ?: return null
      val thumb =
        obj["thumbnails"]
          ?.jsonArray
          ?.firstOrNull()
          ?.jsonObject
          ?.get("thumbnails")
          ?.jsonArray
          ?.lastOrNull()
          ?.jsonObject
          ?.get("url")
          ?.jsonPrimitive
          ?.contentOrNull
          ?: obj["thumbnail"]
            ?.jsonObject
            ?.get("thumbnails")
            ?.jsonArray
            ?.lastOrNull()
            ?.jsonObject
            ?.get("url")
            ?.jsonPrimitive
            ?.contentOrNull
          ?: ""
      val count =
        extractRunText(obj["videoCountText"])
          ?: extractRunText(obj["videoCountShortText"])
          ?: ""
      val channelName =
        extractRunText(obj["shortBylineText"])
          ?: extractRunText(obj["longBylineText"])
          ?: fallbackChannelName
      return YouTubePlaylist(
        playlistId = pid,
        title = title,
        thumbnailUrl = if (thumb.startsWith("//")) "https:$thumb" else thumb,
        channelName = channelName,
        videoCountText = count,
        isFromAccount = markAsAccount,
      )
    }

    fun parsePlaylistLockup(obj: JsonObject): YouTubePlaylist? {
      val contentType = obj["contentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
      if (contentType != "LOCKUP_CONTENT_TYPE_PLAYLIST" && contentType != "LOCKUP_CONTENT_TYPE_PODCAST") return null
      val pid = obj["contentId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
      val lockupMeta = obj["metadata"]?.jsonObject?.get("lockupMetadataViewModel")?.jsonObject ?: return null
      val title = lockupMeta["title"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
      val collectionThumb =
        obj["contentImage"]
          ?.jsonObject
          ?.get("collectionThumbnailViewModel")
          ?.jsonObject
      val primaryThumb =
        collectionThumb
          ?.get("primaryThumbnail")
          ?.jsonObject
          ?.get("thumbnailViewModel")
          ?.jsonObject
      val thumb =
        primaryThumb
          ?.get("image")
          ?.jsonObject
          ?.get("sources")
          ?.jsonArray
          ?.lastOrNull()
          ?.jsonObject
          ?.get("url")
          ?.jsonPrimitive
          ?.contentOrNull
          .orEmpty()
      val badgeText =
        primaryThumb
          ?.get("overlays")
          ?.jsonArray
          ?.firstNotNullOfOrNull { overlay ->
            overlay.jsonObject["thumbnailOverlayBadgeViewModel"]
              ?.jsonObject
              ?.get("thumbnailBadges")
              ?.jsonArray
              ?.firstNotNullOfOrNull { badge ->
                badge.jsonObject["thumbnailBadgeViewModel"]
                  ?.jsonObject
                  ?.get("text")
                  ?.jsonPrimitive
                  ?.contentOrNull
                  ?.trim()
                  ?.takeIf { it.isNotBlank() }
              }
          }
          .orEmpty()
      return YouTubePlaylist(
        playlistId = pid,
        title = title,
        thumbnailUrl = if (thumb.startsWith("//")) "https:$thumb" else thumb,
        channelName = fallbackChannelName,
        videoCountText = badgeText,
        isFromAccount = markAsAccount,
      )
    }

    fun walk(node: JsonElement) {
      when (node) {
        is JsonObject -> {
          for ((key, value) in node) {
            when {
              (key == "playlistRenderer" || key == "gridPlaylistRenderer" || key == "compactPlaylistRenderer") &&
                value is JsonObject -> parseLegacyPlaylist(value)?.let { out.putIfAbsent(it.playlistId, it) }
              key == "lockupViewModel" && value is JsonObject -> parsePlaylistLockup(value)?.let { out.putIfAbsent(it.playlistId, it) }
              else -> walk(value)
            }
          }
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }

    walk(root)
    return out.values.toList()
  }

  private fun extractChannelSubscriptions(root: JsonElement): List<YouTubeChannelSubscription> {
    val out = linkedMapOf<String, YouTubeChannelSubscription>()
    val channelKeys =
      setOf(
        "channelRenderer",
        "gridChannelRenderer",
        "compactChannelRenderer",
        "channelListItemRenderer",
        "guideEntryRenderer",
      )

    fun parseChannelObject(obj: JsonObject): YouTubeChannelSubscription? {
      val cid =
        (
          obj["channelId"]?.jsonPrimitive?.contentOrNull
            ?: obj["navigationEndpoint"]
              ?.jsonObject
              ?.get("browseEndpoint")
              ?.jsonObject
              ?.get("browseId")
              ?.jsonPrimitive
              ?.contentOrNull
        )?.trim().orEmpty()
      if (!cid.startsWith("UC") || cid.length < 20) return null

      val name =
        extractRunText(obj["title"])
          ?: extractRunText(obj["formattedTitle"])
          ?: extractRunText(obj["displayName"])
          ?: cid
      val avatar =
        (
          obj["thumbnail"]?.jsonObject?.get("thumbnails")
            ?: obj["avatar"]?.jsonObject?.get("thumbnails")
        )
          ?.jsonArray
          ?.lastOrNull()
          ?.jsonObject
          ?.get("url")
          ?.jsonPrimitive
          ?.contentOrNull
          ?.let(::normalizeAvatarUrl)
          .orEmpty()
      if (avatar.isNotBlank()) {
        channelAvatarCache[cid] = avatar
      }
      return YouTubeChannelSubscription(
        channelId = cid,
        name = name,
        url = "https://www.youtube.com/channel/$cid",
        avatarUrl = avatar,
      )
    }

    fun walk(node: JsonElement) {
      when (node) {
        is JsonObject -> {
          for ((key, value) in node) {
            if (key in channelKeys && value is JsonObject) {
              parseChannelObject(value)?.let { sub ->
                out.putIfAbsent(sub.channelId, sub)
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
    return out.values.toList()
  }

  private fun extractContinuationToken(root: JsonElement): String? {
    fun walk(node: JsonElement): String? =
      when (node) {
        is JsonObject -> {
          val direct =
            node["continuationItemRenderer"]
              ?.jsonObject
              ?.get("continuationEndpoint")
              ?.jsonObject
              ?.get("continuationCommand")
              ?.jsonObject
              ?.get("token")
              ?.jsonPrimitive
              ?.contentOrNull
          if (!direct.isNullOrBlank()) {
            direct
          } else {
            var found: String? = null
            for (value in node.values) {
              found = walk(value)
              if (found != null) break
            }
            found
          }
        }
        is JsonArray -> {
          var found: String? = null
          for (elem in node) {
            found = walk(elem)
            if (found != null) break
          }
          found
        }
        else -> null
      }
    return walk(root)
  }

  private fun parseLockupViewModel(
    obj: JsonObject,
    forceShort: Boolean,
    fallbackChannelId: String,
    fallbackChannelName: String,
    fallbackChannelAvatarUrl: String,
  ): YouTubeVideoItem? {
    val contentType = obj["contentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
    if (contentType.isNotBlank() && contentType != "LOCKUP_CONTENT_TYPE_VIDEO") return null
    val videoId = obj["contentId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null

    val lockupMeta = obj["metadata"]?.jsonObject?.get("lockupMetadataViewModel")?.jsonObject
    val title = lockupMeta?.get("title")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull ?: return null

    val rows =
      lockupMeta["metadata"]
        ?.jsonObject
        ?.get("contentMetadataViewModel")
        ?.jsonObject
        ?.get("metadataRows")
        ?.jsonArray
        .orEmpty()
    val metaParts =
      rows
        .flatMap { row ->
          (row as? JsonObject)?.get("metadataParts")?.jsonArray.orEmpty()
        }.mapNotNull { part ->
          (part as? JsonObject)?.get("text")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim()
        }.filter { it.isNotBlank() }

    val channelPart =
      rows
        .firstOrNull()
        ?.let { it as? JsonObject }
        ?.get("metadataParts")
        ?.jsonArray
        ?.firstOrNull()
        ?.let { it as? JsonObject }
        ?.get("text")
        ?.jsonObject
        ?.get("content")
        ?.jsonPrimitive
        ?.contentOrNull
        ?.trim()
        ?.takeIf {
          it.isNotBlank() &&
            !it.contains("view", ignoreCase = true) &&
            !it.contains("watching", ignoreCase = true) &&
            !it.contains("waiting", ignoreCase = true) &&
            !it.contains("ago", ignoreCase = true) &&
            !it.startsWith("Premieres", ignoreCase = true) &&
            !it.startsWith("Scheduled", ignoreCase = true)
        }
    val channelName =
      fallbackChannelName.takeIf { it.isNotBlank() && it != "YouTube" }
        ?: channelPart
        ?: fallbackChannelName.ifBlank { "YouTube" }
    val lockupAvatar =
      lockupMeta["image"]
        ?.jsonObject
        ?.get("decoratedAvatarViewModel")
        ?.jsonObject
        ?.get("avatar")
        ?.jsonObject
        ?.get("avatarViewModel")
        ?.jsonObject
        ?.get("image")
        ?.jsonObject
        ?.get("sources")
        ?.jsonArray
        ?.lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?.let(::normalizeAvatarUrl)
        .orEmpty()

    val viewText = metaParts.firstOrNull { it.contains("view", ignoreCase = true) || it.contains("watching", ignoreCase = true) }.orEmpty()
    val upcomingMetaText =
      metaParts.firstOrNull {
        it.startsWith("Premieres", ignoreCase = true) ||
          it.startsWith("Scheduled", ignoreCase = true) ||
          it.contains("waiting", ignoreCase = true)
      }.orEmpty()
    val uploadedText =
      metaParts.firstOrNull {
        it.contains("ago", ignoreCase = true) || it.contains("Streamed", ignoreCase = true)
      } ?: upcomingMetaText

    val thumbObj = obj["contentImage"]?.jsonObject?.get("thumbnailViewModel")?.jsonObject
    val thumb =
      thumbObj
        ?.get("image")
        ?.jsonObject
        ?.get("sources")
        ?.jsonArray
        ?.lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    var lengthText = ""
    var badgeStyle = ""
    thumbObj
      ?.get("overlays")
      ?.jsonArray
      .orEmpty()
      .forEach { overlay ->
        val badges =
          (overlay as? JsonObject)
            ?.get("thumbnailBottomOverlayViewModel")
            ?.jsonObject
            ?.get("badges")
            ?.jsonArray
            .orEmpty()
        badges.forEach { b ->
          val bvm = (b as? JsonObject)?.get("thumbnailBadgeViewModel")?.jsonObject
          val t = bvm?.get("text")?.jsonPrimitive?.contentOrNull
          if (!t.isNullOrBlank() && lengthText.isBlank()) {
            lengthText = t.trim()
            badgeStyle = bvm["badgeStyle"]?.jsonPrimitive?.contentOrNull.orEmpty()
          }
        }
      }

    val isUpcoming =
      badgeStyle.contains("UPCOMING", ignoreCase = true) ||
        badgeStyle.contains("PREMIERE", ignoreCase = true) ||
        lengthText.equals("UPCOMING", ignoreCase = true) ||
        lengthText.equals("PREMIERE", ignoreCase = true) ||
        upcomingMetaText.isNotBlank()
    val isLive =
      !isUpcoming &&
        (
          badgeStyle.contains("LIVE", ignoreCase = true) ||
            lengthText.equals("LIVE", ignoreCase = true) ||
            viewText.contains("watching", ignoreCase = true)
        )
    val durationSec = if (isLive || isUpcoming) 0 else parseDurationText(lengthText)
    val isShort = forceShort || title.contains("#short", ignoreCase = true)
    val upcomingEpochMs = if (isUpcoming) parseUpcomingEpochMs(upcomingMetaText) else 0L
    val normalizedUpcomingText =
      if (isUpcoming) formatUpcomingLabel(upcomingMetaText, upcomingEpochMs) else ""
    val normalizedUploadedText =
      if (isUpcoming) {
        normalizedUpcomingText.ifBlank { uploadedText }
      } else {
        uploadedText
      }
    val publishedEpochMs =
      when {
        isUpcoming -> upcomingEpochMs
        isLive -> System.currentTimeMillis()
        else -> parseRelativeUploadEpochMs(uploadedText)
      }

    return YouTubeVideoItem(
      videoId = videoId,
      title = title,
      channelName = channelName,
      channelId = fallbackChannelId,
      durationSeconds = durationSec,
      durationText = when {
        isUpcoming -> "UPCOMING"
        isLive -> "LIVE"
        else -> lengthText
      },
      viewCountText = viewText,
      uploadedText = normalizedUploadedText,
      thumbnailUrl = if (thumb.startsWith("//")) "https:$thumb" else thumb,
      channelAvatarUrl = lockupAvatar.ifBlank { fallbackChannelAvatarUrl }.ifBlank { channelAvatarCache[fallbackChannelId].orEmpty() },
      isLive = isLive,
      isUpcoming = isUpcoming,
      upcomingText = normalizedUpcomingText,
      isShort = isShort,
      publishedEpochMs = publishedEpochMs,
    )
  }

  private fun insideShortsKey(key: String): Boolean =
    key == "reelShelfRenderer" || key == "reelItemRenderer" || key == "shortsLockupViewModel"

  private fun parseVideoRenderer(
    obj: JsonObject,
    forceShort: Boolean = false,
    fallbackChannelId: String = "",
    fallbackChannelName: String = "YouTube",
    fallbackChannelAvatarUrl: String = "",
  ): YouTubeVideoItem? {
    val videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull ?: return null
    val title = extractRunText(obj["title"]) ?: return null
    val channel =
      extractRunText(obj["longBylineText"])
        ?: extractRunText(obj["ownerText"])
        ?: extractRunText(obj["shortBylineText"])
        ?: fallbackChannelName.ifBlank { "YouTube" }
    val channelId =
      extractBrowseId(obj["ownerText"])
        ?: extractBrowseId(obj["longBylineText"])
        ?: extractBrowseId(obj["shortBylineText"])
        ?: fallbackChannelId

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
    val upcomingObj = obj["upcomingEventData"]?.jsonObject
    val upcomingStartSec = upcomingObj?.get("startTime")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
    val overlayStyles =
      obj["thumbnailOverlays"]
        ?.jsonArray
        .orEmpty()
        .mapNotNull { overlay ->
          (overlay as? JsonObject)
            ?.get("thumbnailOverlayTimeStatusRenderer")
            ?.jsonObject
        }
    val overlayIsUpcoming =
      overlayStyles.any {
        it["style"]?.jsonPrimitive?.contentOrNull?.equals("UPCOMING", ignoreCase = true) == true ||
          extractRunText(it["text"])?.equals("UPCOMING", ignoreCase = true) == true
      }
    val badgesText = extractRunText(obj["badges"]).orEmpty()
    val isUpcoming =
      upcomingObj != null ||
        overlayIsUpcoming ||
        badgesText.contains("UPCOMING", ignoreCase = true) ||
        badgesText.contains("PREMIERE", ignoreCase = true) ||
        viewText.contains("waiting", ignoreCase = true)
    val rawUpcomingText =
      if (isUpcoming) {
        extractRunText(upcomingObj?.get("upcomingEventText"))?.trim()
          ?: upcomingStartSec?.let { formatUpcomingTime(it) }.orEmpty()
      } else {
        ""
      }
    val upcomingEpochMs =
      if (isUpcoming) {
        upcomingStartSec?.takeIf { it > 0L }?.times(1000L)
          ?: parseUpcomingEpochMs(rawUpcomingText)
      } else {
        0L
      }
    val upcomingText = if (isUpcoming) formatUpcomingLabel(rawUpcomingText, upcomingEpochMs) else ""
    val isLive =
      !isUpcoming &&
        lengthText.isBlank() &&
        (
          badgesText.contains("LIVE", ignoreCase = true) ||
            viewText.contains("watching", ignoreCase = true)
        )
    val hasReelEndpoint =
      obj["navigationEndpoint"]?.jsonObject?.containsKey("reelWatchEndpoint") == true
    val hasShortsOverlay =
      overlayStyles.any {
        it["style"]?.jsonPrimitive?.contentOrNull?.equals("SHORTS", ignoreCase = true) == true
      }
    val isShort =
      forceShort ||
        hasReelEndpoint ||
        hasShortsOverlay ||
        title.contains("#short", ignoreCase = true)
    val channelAvatar =
      obj["channelThumbnailSupportedRenderers"]
        ?.jsonObject
        ?.get("channelThumbnailWithLinkRenderer")
        ?.jsonObject
        ?.get("thumbnail")
        ?.jsonObject
        ?.get("thumbnails")
        ?.jsonArray
        ?.lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?.let(::normalizeAvatarUrl)
        .orEmpty()
    if (channelId.isNotBlank() && channelAvatar.isNotBlank()) {
      channelAvatarCache[channelId] = channelAvatar
    }
    val publishedEpochMs =
      when {
        isUpcoming -> upcomingEpochMs
        isLive -> System.currentTimeMillis()
        else -> parseRelativeUploadEpochMs(publishedText)
      }

    return YouTubeVideoItem(
      videoId = videoId,
      title = title,
      channelName = channel,
      channelId = channelId,
      durationSeconds = if (isLive || isUpcoming) 0 else durationSec,
      durationText = when {
        isUpcoming -> "UPCOMING"
        isLive -> "LIVE"
        else -> lengthText
      },
      viewCountText = viewText,
      uploadedText = publishedText.ifBlank { upcomingText },
      thumbnailUrl = if (thumb.startsWith("//")) "https:$thumb" else thumb,
      channelAvatarUrl = channelAvatar.ifBlank { fallbackChannelAvatarUrl }.ifBlank { channelAvatarCache[channelId].orEmpty() },
      isLive = isLive,
      isUpcoming = isUpcoming,
      upcomingText = upcomingText,
      isShort = isShort,
      publishedEpochMs = publishedEpochMs,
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
    val gl = activeGl()
    for (base in PIPED_MIRRORS) {
      val list =
        runCatching {
          val req = Request.Builder().url("$base/trending?region=$gl").get().build()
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

  private suspend fun getHealthyInvidiousMirrors(): List<String> {
    val now = System.currentTimeMillis()
    val cached = cachedInvidiousMirrors
    if (cached.isNotEmpty() && (now - cachedInvidiousFetchedAtMs) < 30 * 60_000L) {
      return cached
    }

    val discovered =
      runCatching {
        val req =
          Request
            .Builder()
            .url("https://api.invidious.io/instances.json?sort_by=health")
            .header("User-Agent", WEB_UA)
            .get()
            .build()
        fastClient.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) return@use emptyList()
          val root = json.parseToJsonElement(resp.body.string()).jsonArray
          root.mapNotNull { entry ->
            val pair = entry as? JsonArray ?: return@mapNotNull null
            val meta = pair.getOrNull(1) as? JsonObject ?: return@mapNotNull null
            val type = meta["type"]?.jsonPrimitive?.contentOrNull
            val api = meta["api"]?.jsonPrimitive?.booleanOrNull == true
            val uri = meta["uri"]?.jsonPrimitive?.contentOrNull?.trimEnd('/')
            if (type == "https" && api && !uri.isNullOrBlank()) uri else null
          }
        }
      }.getOrDefault(emptyList())

    val merged = (discovered + STATIC_INVIDIOUS_MIRRORS).distinct().take(4)
    cachedInvidiousMirrors = merged
    cachedInvidiousFetchedAtMs = now
    return merged
  }

  private suspend fun fetchInvidiousStream(videoId: String): YouTubeStreamResult? {
    for (base in getHealthyInvidiousMirrors()) {
      val result =
        runCatching {
          val req =
            Request
              .Builder()
              .url("$base/api/v1/videos/$videoId")
              .header("User-Agent", WEB_UA)
              .get()
              .build()
          fastClient.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = json.parseToJsonElement(resp.body.string()).jsonObject
            if (!obj["error"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) return@use null

            val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "YouTube Video"
            val author = obj["author"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
            val channelId = obj["authorId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val duration = obj["lengthSeconds"]?.jsonPrimitive?.intOrNull ?: 0
            val isLive = obj["liveNow"]?.jsonPrimitive?.booleanOrNull ?: false
            val thumb =
              obj["videoThumbnails"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject
                ?.get("url")
                ?.jsonPrimitive
                ?.contentOrNull
                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val hlsUrl = obj["hlsUrl"]?.jsonPrimitive?.contentOrNull

            val adaptive = obj["adaptiveFormats"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
            val muxed = obj["formatStreams"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }

            val bestAudioFmt =
              adaptive
                .filter { fmt ->
                  val type = fmt["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                  type.startsWith("audio/") && !fmt["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                }.sortedWith(
                  compareByDescending<JsonObject> {
                    if (it["type"]?.jsonPrimitive?.contentOrNull.orEmpty().contains("mp4a")) 1 else 0
                  }.thenByDescending { it["bitrate"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0 },
                ).firstOrNull()

            val bestAudioUrl = bestAudioFmt?.get("url")?.jsonPrimitive?.contentOrNull
            val bestAudioMime = bestAudioFmt?.get("type")?.jsonPrimitive?.contentOrNull ?: "audio/mp4"
            val bestAudioLength = bestAudioFmt?.get("clen")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L

            val adaptiveVideos =
              adaptive
                .filter { fmt ->
                  val type = fmt["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                  type.startsWith("video/") && !fmt["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                }.sortedWith(
                  compareByDescending<JsonObject> { parseQualityHeight(it["qualityLabel"]?.jsonPrimitive?.contentOrNull) }
                    .thenByDescending {
                      val type = it["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                      when {
                        type.contains("avc1") -> 2
                        type.contains("vp9") -> 1
                        else -> 0
                      }
                    }.thenByDescending { it["bitrate"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0 },
                )

            val muxedStreams =
              muxed
                .filter { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
                .sortedByDescending { parseQualityHeight(it["qualityLabel"]?.jsonPrimitive?.contentOrNull) }

            val (adaptiveAudioOk, adaptiveVideoOk, muxedOk, hlsProbe) =
              coroutineScope {
                val topVideo = adaptiveVideos.firstOrNull()
                val topMuxed = muxedStreams.firstOrNull()
                val aOk =
                  async {
                    if (bestAudioUrl != null) isStreamPlayableEndToEnd(bestAudioUrl, bestAudioLength, WEB_UA) else false
                  }
                val vOk =
                  async {
                    val vUrl = topVideo?.get("url")?.jsonPrimitive?.contentOrNull
                    val vLen = topVideo?.get("clen")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
                    if (vUrl != null) isStreamPlayableEndToEnd(vUrl, vLen, WEB_UA) else false
                  }
                val mOk =
                  async {
                    val mUrl = topMuxed?.get("url")?.jsonPrimitive?.contentOrNull
                    if (mUrl != null) isStreamPlayableEndToEnd(mUrl, -1L, WEB_UA) else false
                  }
                val hOk =
                  async {
                    if (!hlsUrl.isNullOrBlank()) {
                      probeHlsManifest(hlsUrl, WEB_UA, useAuthCookies = false)
                    } else {
                      HlsProbeResult.UNPLAYABLE
                    }
                  }
                HlsCheckedTuple(aOk.await(), vOk.await(), mOk.await(), hOk.await())
              }

            val options = mutableListOf<YouTubeQualityOption>()
            val seenHeights = mutableSetOf<Int>()

            if (muxedOk) {
              muxedStreams.forEach { fmt ->
                val qLabel = fmt["qualityLabel"]?.jsonPrimitive?.contentOrNull
                val h = parseQualityHeight(qLabel).takeIf { it > 0 } ?: 360
                if (seenHeights.add(h)) {
                  options.add(
                    YouTubeQualityOption(
                      label = qLabel ?: "${h}p",
                      height = h,
                      videoUrl = fmt["url"]!!.jsonPrimitive.content,
                      audioUrl = null,
                      mimeType = fmt["type"]?.jsonPrimitive?.contentOrNull,
                      userAgent = WEB_UA,
                    ),
                  )
                }
              }
            }

            if (adaptiveAudioOk && adaptiveVideoOk && bestAudioUrl != null) {
              adaptiveVideos.forEach { fmt ->
                val qLabel = fmt["qualityLabel"]?.jsonPrimitive?.contentOrNull
                val h = parseQualityHeight(qLabel)
                if (h < 144 || !seenHeights.add(h)) return@forEach
                val fps = fmt["fps"]?.jsonPrimitive?.intOrNull ?: 30
                val label = if (fps > 30 && !qLabel.orEmpty().contains("$fps")) "${h}p$fps" else (qLabel ?: "${h}p")
                val vLen = fmt["clen"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: -1L
                options.add(
                  YouTubeQualityOption(
                    label = label,
                    height = h,
                    videoUrl = fmt["url"]!!.jsonPrimitive.content,
                    audioUrl = bestAudioUrl,
                    mimeType = fmt["type"]?.jsonPrimitive?.contentOrNull,
                    audioMimeType = bestAudioMime,
                    userAgent = WEB_UA,
                    videoContentLength = vLen,
                    audioContentLength = bestAudioLength,
                  ),
                )
              }
            }

            if (hlsProbe.playable && !hlsUrl.isNullOrBlank()) {
              appendHlsQualityOptions(
                options = options,
                hlsProbe = hlsProbe,
                masterHlsUrl = hlsUrl,
                isLive = isLive,
                userAgent = WEB_UA,
                useAuthCookies = false,
              )
            }

            if (adaptiveAudioOk && bestAudioUrl != null) {
              options.add(
                YouTubeQualityOption(
                  label = "Audio Only",
                  height = 0,
                  videoUrl = bestAudioUrl,
                  audioUrl = null,
                  mimeType = bestAudioMime,
                  userAgent = WEB_UA,
                  isAudioOnly = true,
                  videoContentLength = bestAudioLength,
                ),
              )
            }

            if (options.isEmpty()) return@use null
            val invidiousCaptions =
              obj["captions"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { capElem ->
                  val capObj = capElem as? JsonObject ?: return@mapNotNull null
                  val rawCapUrl = capObj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                  val absUrl = if (rawCapUrl.startsWith("http")) rawCapUrl else "$base$rawCapUrl"
                  val label = capObj["label"]?.jsonPrimitive?.contentOrNull ?: "Captions"
                  val lang =
                    capObj["language_code"]?.jsonPrimitive?.contentOrNull
                      ?: capObj["languageCode"]?.jsonPrimitive?.contentOrNull
                      ?: "en"
                  YouTubeCaptionTrack(
                    languageCode = lang,
                    label = label,
                    url = absUrl,
                    isAutoGenerated = label.contains("auto", ignoreCase = true),
                    userAgent = WEB_UA,
                  )
                }

            YouTubeStreamResult(
              video =
                YouTubeVideoItem(
                  videoId = videoId,
                  title = title,
                  channelName = author,
                  channelId = channelId,
                  durationSeconds = duration,
                  durationText = if (isLive) "LIVE" else formatDuration(duration),
                  thumbnailUrl = thumb,
                  isLive = isLive,
                ),
              qualities = options.sortedByDescending { it.height },
              description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
              captions = invidiousCaptions,
            )
          }
        }.getOrNull()
      if (result != null) return result
    }
    return null
  }

  private suspend fun fetchPipedStream(videoId: String): YouTubeStreamResult? {
    for (base in PIPED_MIRRORS) {
      val res =
        runCatching {
          val req = Request.Builder().url("$base/streams/$videoId").get().build()
          fastClient.newCall(req).awaitResponse().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = json.parseToJsonElement(resp.body.string()).jsonObject
            val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "YouTube Video"
            val uploader = obj["uploader"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
            val duration = obj["duration"]?.jsonPrimitive?.intOrNull ?: 0
            val isLive = obj["livestream"]?.jsonPrimitive?.booleanOrNull == true || duration <= 0
            val thumb = obj["thumbnailUrl"]?.jsonPrimitive?.contentOrNull ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val hls = obj["hls"]?.jsonPrimitive?.contentOrNull
            val pipedDesc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()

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
              val hlsProbe = probeHlsManifest(hls, WEB_UA, useAuthCookies = false)
              if (hlsProbe.playable) {
                appendHlsQualityOptions(
                  options = options,
                  hlsProbe = hlsProbe,
                  masterHlsUrl = hls,
                  isLive = isLive,
                  userAgent = WEB_UA,
                  useAuthCookies = false,
                )
              }
            }
            if (bestAudio != null) {
              options.add(YouTubeQualityOption("Audio Only", 0, bestAudio, mimeType = "audio/mp4", isAudioOnly = true))
            }
            if (options.isEmpty()) return@use null
            val pipedCaptions =
              obj["subtitles"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { subElem ->
                  val subObj = subElem as? JsonObject ?: return@mapNotNull null
                  val subUrl = subObj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                  val lang = subObj["code"]?.jsonPrimitive?.contentOrNull ?: "en"
                  val label = subObj["name"]?.jsonPrimitive?.contentOrNull ?: lang
                  val isAuto = subObj["autoGenerated"]?.jsonPrimitive?.booleanOrNull == true
                  YouTubeCaptionTrack(languageCode = lang, label = label, url = subUrl, isAutoGenerated = isAuto)
                }
            YouTubeStreamResult(
              video =
                YouTubeVideoItem(
                  videoId = videoId,
                  title = title,
                  channelName = uploader,
                  durationSeconds = duration,
                  durationText = if (isLive) "LIVE" else formatDuration(duration),
                  thumbnailUrl = thumb,
                  isLive = isLive,
                ),
              qualities = options.sortedByDescending { it.height },
              description = pipedDesc,
              captions = pipedCaptions,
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

  private fun formatUpcomingTime(epochSec: Long): String {
    if (epochSec <= 0L) return "Scheduled"
    return runCatching {
      val zone = ZoneId.systemDefault()
      val dt = Instant.ofEpochSecond(epochSec).atZone(zone)
      val today = Instant.now().atZone(zone).toLocalDate()
      val timeStr = dt.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
      when (dt.toLocalDate()) {
        today -> "Today, $timeStr"
        today.plusDays(1) -> "Tomorrow, $timeStr"
        else -> dt.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault()))
      }
    }.getOrDefault("Scheduled")
  }

  private fun formatUpcomingLabel(rawText: String, epochMs: Long): String {
    val clean = rawText.replace('\u202F', ' ').replace('\u00A0', ' ').trim()
    if (epochMs <= 0L) return clean.ifBlank { "Scheduled" }
    val formatted = formatUpcomingTime(epochMs / 1000L)
    return when {
      clean.startsWith("Premieres", ignoreCase = true) -> "Premieres $formatted"
      clean.startsWith("Scheduled", ignoreCase = true) -> "Scheduled $formatted"
      else -> formatted
    }
  }

  private fun parseUpcomingEpochMs(rawText: String): Long {
    val clean =
      rawText
        .replace('\u202F', ' ')
        .replace('\u00A0', ' ')
        .replace(Regex("""^(?:Premieres|Scheduled\s+for|Scheduled)\s*""", RegexOption.IGNORE_CASE), "")
        .trim()
    if (clean.isBlank()) return 0L
    val zone = ZoneId.systemDefault()
    val patterns =
      listOf(
        "M/d/yy, h:mm a",
        "M/d/yyyy, h:mm a",
        "M/d/yy h:mm a",
        "M/d/yyyy h:mm a",
        "MMM d, yyyy, h:mm a",
        "d MMM yyyy, h:mm a",
        "MMM d, yyyy h:mm a",
      )
    for (pattern in patterns) {
      val parsed =
        runCatching {
          val fmt = DateTimeFormatter.ofPattern(pattern, Locale.US)
          LocalDateTime.parse(clean, fmt).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
      if (parsed != null) return parsed
    }
    val year = LocalDate.now(zone).year
    val withYear =
      if (clean.contains(",")) clean.replaceFirst(",", " $year,") else "$clean $year"
    for (pattern in listOf("MMM d yyyy, h:mm a", "d MMM yyyy, h:mm a", "MMM d, h:mm a yyyy", "d MMM, h:mm a yyyy")) {
      val candidate = if (pattern.endsWith("yyyy")) "$clean $year" else withYear
      val parsed =
        runCatching {
          val fmt = DateTimeFormatter.ofPattern(pattern, Locale.US)
          LocalDateTime.parse(candidate.replace("  ", " "), fmt).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
      if (parsed != null) return parsed
    }
    return 0L
  }

  private fun parseRelativeUploadEpochMs(
    uploadedText: String,
    nowMs: Long = System.currentTimeMillis(),
  ): Long {
    val clean =
      uploadedText
        .replace('\u202F', ' ')
        .replace('\u00A0', ' ')
        .trim()
    if (clean.isBlank()) return 0L
    if (clean.contains("just now", ignoreCase = true)) return nowMs
    val match =
      Regex("""(\d+)\s*(second|sec|minute|min|hour|hr|day|week|month|year)s?\s*ago""", RegexOption.IGNORE_CASE)
        .find(clean)
    if (match != null) {
      val amount = match.groupValues[1].toLongOrNull() ?: return 0L
      val unitMs =
        when (match.groupValues[2].lowercase(Locale.ROOT)) {
          "second", "sec" -> 1_000L
          "minute", "min" -> 60_000L
          "hour", "hr" -> 3_600_000L
          "day" -> 86_400_000L
          "week" -> 7L * 86_400_000L
          "month" -> 30L * 86_400_000L
          "year" -> 365L * 86_400_000L
          else -> 0L
        }
      if (unitMs > 0L) return (nowMs - amount * unitMs).coerceAtLeast(1L)
    }
    return 0L
  }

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
