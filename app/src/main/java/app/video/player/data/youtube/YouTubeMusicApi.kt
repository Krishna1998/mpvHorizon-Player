/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.data.youtube

import android.util.Log
import app.video.player.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure-Kotlin ad-free YouTube Music (`WEB_REMIX` InnerTube) client.
 * Skips all promotion/ad renderers and supports optional authenticated session sync
 * via [YouTubeAuthHelper] cookies + `SAPISIDHASH` against `https://music.youtube.com`.
 */
internal class YouTubeMusicApi(
  private val client: OkHttpClient,
  private val cookieFreeClient: OkHttpClient,
  private val json: Json,
  private val glProvider: () -> String,
) {
  companion object {
    private const val TAG = "YouTubeMusicApi"
    private const val MUSIC_INNERTUBE_BASE = "https://music.youtube.com/youtubei/v1"
    private const val WEB_REMIX_CLIENT_ID = "67"
    private const val WEB_REMIX_CLIENT_VERSION = "1.20250312.01.00"
    private const val MUSIC_UA =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val AD_RENDERER_KEYS =
      setOf(
        "adSlotRenderer",
        "promotedSparklesWebRenderer",
        "promotedVideoRenderer",
        "searchPyvRenderer",
        "displayAdRenderer",
        "compactPromotedVideoRenderer",
        "bannerPromoRenderer",
        "musicTastebuilderShelfRenderer",
        "mealbarPromoRenderer",
      )

    private val DURATION_REGEX = Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""")
    private val PLAY_COUNT_REGEX = Regex("""^\d+(?:[.,]\d+)?\s*[KMB]?\s*(?:plays?|views?|listeners?|audience|monthly).*$""", RegexOption.IGNORE_CASE)
    private val SMALL_THUMB_SIZE_REGEX = Regex("""=w\d+-h\d+""")
    private val GENERIC_TYPE_LABELS = setOf("Song", "Video", "EP", "Album", "Single", "Playlist", "Artist")
  }

  @Volatile private var musicVisitorData: String? = null

  fun resetSessionState() {
    musicVisitorData = null
  }

  private fun clientContextJson(): String {
    val gl = glProvider().ifBlank { "US" }
    val vdPart =
      musicVisitorData
        ?.takeIf { it.isNotBlank() }
        ?.let { ""","visitorData":${jsonEscape(it)}""" }
        .orEmpty()
    return """{"client":{"clientName":"WEB_REMIX","clientVersion":"$WEB_REMIX_CLIENT_VERSION","hl":"en","gl":"$gl"$vdPart}}"""
  }

  private fun jsonEscape(value: String): String =
    buildString(value.length + 8) {
      append('"')
      value.forEach { ch ->
        when (ch) {
          '\\' -> append("\\\\")
          '"' -> append("\\\"")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          '\t' -> append("\\t")
          else -> append(ch)
        }
      }
      append('"')
    }

  private suspend fun postMusicInnerTube(
    endpoint: String,
    bodyFieldsJson: String,
    useAuthCookies: Boolean,
  ): JsonObject? {
    val bodyStr = """{"context":${clientContextJson()},$bodyFieldsJson}"""
    val builder =
      Request
        .Builder()
        .url("$MUSIC_INNERTUBE_BASE/$endpoint?prettyPrint=false")
        .header("User-Agent", MUSIC_UA)
        .header("Content-Type", "application/json")
        .header("Origin", YouTubeAuthHelper.YT_MUSIC_ORIGIN)
        .header("Referer", "${YouTubeAuthHelper.YT_MUSIC_ORIGIN}/")
        .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
        .header("X-YouTube-Client-Version", WEB_REMIX_CLIENT_VERSION)
    musicVisitorData?.takeIf { it.isNotBlank() }?.let { vd ->
      builder.header("X-Goog-Visitor-Id", vd)
    }

    if (useAuthCookies) {
      YouTubeAuthHelper.buildSapIsidAuthHeader(YouTubeAuthHelper.YT_MUSIC_ORIGIN)?.let { auth ->
        builder.header("Authorization", auth)
        builder.header("X-Origin", YouTubeAuthHelper.YT_MUSIC_ORIGIN)
        builder.header("X-Goog-AuthUser", "0")
      }
      YouTubeAuthHelper.cookieHeaderString()?.let { cookieHeader ->
        builder.header("Cookie", cookieHeader)
      }
    }

    val httpClient = if (useAuthCookies) client else cookieFreeClient
    return httpClient
      .newCall(builder.post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType())).build())
      .awaitResponse()
      .use { resp ->
        if (!resp.isSuccessful) {
          Log.w(TAG, "Music InnerTube /$endpoint HTTP ${resp.code}")
          return@use null
        }
        val text = resp.body.string()
        val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val vd = parsed?.get("responseContext")?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
        if (!vd.isNullOrBlank()) {
          musicVisitorData = vd
        }
        parsed
      }
  }

  suspend fun fetchHome(
    chipParams: String? = null,
    accountPlaylistsFallback: List<YouTubePlaylist> = emptyList(),
  ): YouTubeMusicHomeData =
    coroutineScope {
      val hasAuth = YouTubeAuthHelper.hasAuthenticatedSession()
      val homeRoot =
        postMusicInnerTube(
          endpoint = "browse",
          bodyFieldsJson =
            """"browseId":"FEmusic_home"""" +
              (chipParams?.takeIf { it.isNotBlank() }?.let { ""","params":${jsonEscape(it)}""" }.orEmpty()),
          useAuthCookies = hasAuth,
        )

      val chartsJob =
        if (chipParams.isNullOrBlank()) {
          async {
            postMusicInnerTube(
              endpoint = "browse",
              bodyFieldsJson = """"browseId":"FEmusic_charts"""",
              useAuthCookies = false,
            )
          }
        } else {
          null
        }
      val exploreJob =
        if (chipParams.isNullOrBlank()) {
          async {
            postMusicInnerTube(
              endpoint = "browse",
              bodyFieldsJson = """"browseId":"FEmusic_explore"""",
              useAuthCookies = hasAuth,
            )
          }
        } else {
          null
        }
      val likedSongsJob =
        if (hasAuth && chipParams.isNullOrBlank()) {
          async { fetchLikedSongsInternal() }
        } else {
          null
        }
      val accountPlaylistsJob =
        if (hasAuth && chipParams.isNullOrBlank()) {
          async { fetchAccountMusicPlaylistsInternal() }
        } else {
          null
        }

      // Auto-load 2 home continuation pages using captured visitorData so Home displays rich shelves immediately.
      val homeExtraShelves = mutableListOf<YouTubeMusicShelf>()
      var homeContToken = homeRoot?.let(::extractPrimarySectionList)?.let(::extractNextContinuation)
      for (pageIdx in 1..2) {
        val tok = homeContToken ?: break
        val (pageShelves, nextTok) = fetchHomeContinuationInternal(tok, hasAuth, idPrefix = "home_p$pageIdx")
        homeExtraShelves.addAll(pageShelves)
        homeContToken = nextTok
      }

      val chartsRoot = chartsJob?.await()
      val exploreRoot = exploreJob?.await()
      val likedSongs = likedSongsJob?.await().orEmpty()
      val musicPlaylists = accountPlaylistsJob?.await().orEmpty()

      val chips = homeRoot?.let(::parseChips).orEmpty()
      val homeShelves = homeRoot?.let { parseBrowseShelves(it, idPrefix = "home") }.orEmpty()
      val exploreShelves =
        exploreRoot
          ?.let { parseBrowseShelves(it, idPrefix = "explore") }
          ?.filterNot { shelf -> shelf.title.equals("Moods & genres", ignoreCase = true) }
          .orEmpty()
      val chartShelves =
        chartsRoot
          ?.let { parseBrowseShelves(it, idPrefix = "charts") }
          ?.filterNot { shelf -> shelf.title.equals("Languages", ignoreCase = true) }
          .orEmpty()

      val mergedShelves =
        (homeShelves + homeExtraShelves + exploreShelves + chartShelves)
          .filter { it.items.isNotEmpty() }
          .filterNot { shelf -> isFilteredOutHomeShelf(shelf, allowPodcasts = !chipParams.isNullOrBlank()) }
          .distinctBy { it.title.ifBlank { it.id } }

      val mergedCollections =
        buildList {
          addAll(musicPlaylists)
          accountPlaylistsFallback.forEach { pl ->
            val browseId = if (pl.playlistId.startsWith("VL")) pl.playlistId else "VL${pl.playlistId}"
            if (none { it.playlistId == pl.playlistId || it.browseId == browseId }) {
              add(
                YouTubeMusicCollection(
                  browseId = browseId,
                  playlistId = pl.playlistId,
                  title = pl.title,
                  subtitle = pl.videoCountText.ifBlank { pl.channelName }.ifBlank { "Playlist" },
                  thumbnailUrl = pl.thumbnailUrl,
                  isFromAccount = true,
                ),
              )
            }
          }
        }

      YouTubeMusicHomeData(
        chips = chips,
        shelves = mergedShelves,
        likedSongs = likedSongs,
        accountCollections = mergedCollections,
        isAuthenticated = hasAuth,
        continuationToken = homeContToken,
      )
    }

  suspend fun fetchHomeContinuation(continuationToken: String): Pair<List<YouTubeMusicShelf>, String?> {
    val hasAuth = YouTubeAuthHelper.hasAuthenticatedSession()
    return fetchHomeContinuationInternal(
      continuationToken = continuationToken,
      hasAuth = hasAuth,
      idPrefix = "home_more_${System.currentTimeMillis() and 0xFFFF}",
    )
  }

  private suspend fun fetchHomeContinuationInternal(
    continuationToken: String,
    hasAuth: Boolean,
    idPrefix: String,
  ): Pair<List<YouTubeMusicShelf>, String?> {
    val root =
      runCatching {
        postMusicInnerTube(
          endpoint = "browse",
          bodyFieldsJson = """"continuation":${jsonEscape(continuationToken)}""",
          useAuthCookies = hasAuth,
        )
      }.getOrNull() ?: return emptyList<YouTubeMusicShelf>() to null
    val slc =
      root["continuationContents"]
        ?.jsonObject
        ?.get("sectionListContinuation")
        ?.jsonObject
        ?: return emptyList<YouTubeMusicShelf>() to null
    val shelves =
      parseSectionListShelves(slc, idPrefix = idPrefix, startIndex = 0)
        .filterNot { shelf -> isFilteredOutHomeShelf(shelf, allowPodcasts = false) }
    val nextToken = extractNextContinuation(slc)
    return shelves to nextToken
  }

  private fun isFilteredOutHomeShelf(
    shelf: YouTubeMusicShelf,
    allowPodcasts: Boolean,
  ): Boolean {
    val t = shelf.title.trim().lowercase()
    if (t == "listen together" || t == "forgotten favorites") return true
    if (!allowPodcasts && (t == "shows for you" || t == "your shows" || t == "popular episodes" || t == "episodes for you" || t == "podcasts")) {
      return true
    }
    return false
  }

  suspend fun fetchRadioNext(
    videoId: String,
    playlistId: String? = null,
  ): List<YouTubeVideoItem> {
    val cleanId = videoId.trim()
    if (cleanId.isBlank()) return emptyList()
    val effectivePlaylistId = playlistId?.takeIf { it.isNotBlank() } ?: "RDAMVM$cleanId"
    val hasAuth = YouTubeAuthHelper.hasAuthenticatedSession()
    val root =
      runCatching {
        postMusicInnerTube(
          endpoint = "next",
          bodyFieldsJson = """"videoId":${jsonEscape(cleanId)},"playlistId":${jsonEscape(effectivePlaylistId)},"isAudioOnly":true""",
          useAuthCookies = hasAuth,
        )
      }.getOrNull() ?: return emptyList()

    val tabs =
      root["contents"]
        ?.jsonObject
        ?.get("singleColumnMusicWatchNextResultsRenderer")
        ?.jsonObject
        ?.get("tabbedRenderer")
        ?.jsonObject
        ?.get("watchNextTabbedResultsRenderer")
        ?.jsonObject
        ?.get("tabs")
        ?.jsonArray
        ?: return emptyList()

    val panel =
      tabs
        .firstOrNull()
        ?.jsonObject
        ?.get("tabRenderer")
        ?.jsonObject
        ?.get("content")
        ?.jsonObject
        ?.get("musicQueueRenderer")
        ?.jsonObject
        ?.get("content")
        ?.jsonObject
        ?.get("playlistPanelRenderer")
        ?.jsonObject
        ?: return emptyList()

    val out = mutableListOf<YouTubeVideoItem>()
    val seen = mutableSetOf<String>()
    panel["contents"]?.jsonArray?.forEach { el ->
      val pv = (el as? JsonObject)?.get("playlistPanelVideoRenderer")?.jsonObject ?: return@forEach
      parsePlaylistPanelVideo(pv)?.let { item ->
        if (seen.add(item.videoId)) out.add(item)
      }
    }
    return out
  }

  private fun parsePlaylistPanelVideo(pv: JsonObject): YouTubeVideoItem? {
    val videoId =
      pv["videoId"]?.jsonPrimitive?.contentOrNull
        ?: pv["navigationEndpoint"]?.jsonObject?.get("watchEndpoint")?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull
        ?: return null
    val title = extractRunsText(pv["title"]).trim()
    if (videoId.isBlank() || title.isBlank()) return null

    val bylineText = extractRunsText(pv["longBylineText"]).ifBlank { extractRunsText(pv["shortBylineText"]) }
    val artistTokens =
      bylineText
        .split("•")
        .map { it.trim() }
        .filter { it.isNotBlank() && it !in GENERIC_TYPE_LABELS && !DURATION_REGEX.matches(it) }
    val artist = artistTokens.firstOrNull().orEmpty().ifBlank { "YouTube Music" }
    val durationText = extractRunsText(pv["lengthText"]).trim()
    val thumb = extractBestThumbnail(pv)
    return YouTubeVideoItem(
      videoId = videoId,
      title = title,
      channelName = artist,
      channelId = findArtistChannelIdFromRuns(pv["longBylineText"]?.jsonObject?.get("runs")?.jsonArray),
      durationSeconds = parseDurationToSeconds(durationText),
      durationText = durationText,
      thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
    )
  }

  private fun findArtistChannelIdFromRuns(runs: JsonArray?): String {
    runs?.forEach { r ->
      val browseId =
        (r as? JsonObject)
          ?.get("navigationEndpoint")
          ?.jsonObject
          ?.get("browseEndpoint")
          ?.jsonObject
          ?.get("browseId")
          ?.jsonPrimitive
          ?.contentOrNull
          .orEmpty()
      if (browseId.startsWith("UC")) return browseId
    }
    return ""
  }

  private suspend fun fetchLikedSongsInternal(): List<YouTubeVideoItem> {
    for (browseId in listOf("FEmusic_liked_videos", "VLLM")) {
      val root =
        runCatching {
          postMusicInnerTube(
            endpoint = "browse",
            bodyFieldsJson = """"browseId":"$browseId"""",
            useAuthCookies = true,
          )
        }.getOrNull() ?: continue
      val tracks = parseBrowseShelves(root, idPrefix = "liked")
        .flatMap { shelf -> shelf.items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video } }
        .ifEmpty { extractTracksAnywhere(root) }
      if (tracks.isNotEmpty()) return tracks.distinctBy { it.videoId }
    }
    return emptyList()
  }

  private suspend fun fetchAccountMusicPlaylistsInternal(): List<YouTubeMusicCollection> {
    for (browseId in listOf("FEmusic_liked_playlists", "FEmusic_library_landing")) {
      val root =
        runCatching {
          postMusicInnerTube(
            endpoint = "browse",
            bodyFieldsJson = """"browseId":"$browseId"""",
            useAuthCookies = true,
          )
        }.getOrNull() ?: continue
      val parsed =
        parseBrowseShelves(root, idPrefix = "lib")
          .flatMap { it.items }
          .mapNotNull { (it as? YouTubeMusicShelfItem.Collection)?.collection }
          .map { it.copy(isFromAccount = true) }
          .filterNot { it.browseId.equals("FEmusic_liked_videos", ignoreCase = true) || it.playlistId == "LM" }
      if (parsed.isNotEmpty()) return parsed.distinctBy { it.browseId }
    }
    return emptyList()
  }

  suspend fun search(
    query: String,
    filter: YouTubeMusicSearchFilter = YouTubeMusicSearchFilter.ALL,
    continuationToken: String? = null,
  ): YouTubeMusicSearchData {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank() && continuationToken.isNullOrBlank()) return YouTubeMusicSearchData()
    val hasAuth = YouTubeAuthHelper.hasAuthenticatedSession()
    if (!continuationToken.isNullOrBlank()) {
      val root =
        postMusicInnerTube(
          endpoint = "search",
          bodyFieldsJson = """"continuation":${jsonEscape(continuationToken)}""",
          useAuthCookies = hasAuth,
        ) ?: return YouTubeMusicSearchData()
      val cont = root["continuationContents"]?.jsonObject
      val musicShelfCont = cont?.get("musicShelfContinuation")?.jsonObject
      if (musicShelfCont != null) {
        val items = parseShelfItems(musicShelfCont["contents"]?.jsonArray)
        val nextTok = extractNextContinuation(musicShelfCont) ?: extractItemContinuation(musicShelfCont["contents"]?.jsonArray)
        return YouTubeMusicSearchData(
          shelves =
            if (items.isNotEmpty()) {
              listOf(
                YouTubeMusicShelf(
                  id = "search_cont_${System.currentTimeMillis() and 0xFFFF}",
                  title = filter.label,
                  style = YouTubeMusicShelfStyle.SEARCH_LIST,
                  items = items,
                ),
              )
            } else {
              emptyList()
            },
          continuationToken = nextTok,
        )
      }
      val slc = cont?.get("sectionListContinuation")?.jsonObject
      if (slc != null) {
        val shelves = parseSectionListShelves(slc, idPrefix = "search_cont", startIndex = 0)
        return YouTubeMusicSearchData(
          shelves = shelves,
          continuationToken = extractNextContinuation(slc),
        )
      }
      return YouTubeMusicSearchData()
    }

    val paramsPart =
      filter.params?.let { ""","params":${jsonEscape(it)}""" }.orEmpty()
    val root =
      postMusicInnerTube(
        endpoint = "search",
        bodyFieldsJson = """"query":${jsonEscape(cleanQuery)}$paramsPart""",
        useAuthCookies = hasAuth,
      ) ?: return YouTubeMusicSearchData()

    val sectionList =
      root["contents"]
        ?.jsonObject
        ?.get("tabbedSearchResultsRenderer")
        ?.jsonObject
        ?.get("tabs")
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("tabRenderer")
        ?.jsonObject
        ?.get("content")
        ?.jsonObject
        ?.get("sectionListRenderer")
        ?.jsonObject
        ?: return YouTubeMusicSearchData()

    var topResult: YouTubeMusicShelfItem? = null
    val shelves = mutableListOf<YouTubeMusicShelf>()
    var nextSearchCont: String? = extractNextContinuation(sectionList)
    val contents = sectionList["contents"]?.jsonArray ?: JsonArray(emptyList())
    contents.forEachIndexed { index, element ->
      val obj = element as? JsonObject ?: return@forEachIndexed
      if (obj.keys.any { it in AD_RENDERER_KEYS }) return@forEachIndexed

      obj["musicCardShelfRenderer"]?.jsonObject?.let { card ->
        if (topResult == null) {
          topResult = parseCardShelfTopResult(card)
        }
        val nestedItems =
          card["contents"]
            ?.jsonArray
            ?.mapNotNull { nested ->
              val nestedObj = nested as? JsonObject ?: return@mapNotNull null
              nestedObj["musicResponsiveListItemRenderer"]?.jsonObject?.let(::parseResponsiveListItem)
            }.orEmpty()
        if (nestedItems.isNotEmpty()) {
          shelves.add(
            YouTubeMusicShelf(
              id = "search_top_$index",
              title = "Top result tracks",
              style = YouTubeMusicShelfStyle.SEARCH_LIST,
              items = nestedItems,
            ),
          )
        }
      }

      obj["musicShelfRenderer"]?.jsonObject?.let { ms ->
        val shelfTitle = extractRunsText(ms["title"]).ifBlank { filter.label }
        val items = parseShelfItems(ms["contents"]?.jsonArray)
        if (nextSearchCont == null) {
          nextSearchCont = extractNextContinuation(ms) ?: extractItemContinuation(ms["contents"]?.jsonArray)
        }
        if (items.isNotEmpty()) {
          shelves.add(
            YouTubeMusicShelf(
              id = "search_shelf_$index",
              title = shelfTitle,
              style = YouTubeMusicShelfStyle.SEARCH_LIST,
              items = items,
            ),
          )
        }
      }
    }

    return YouTubeMusicSearchData(
      topResult = topResult,
      shelves = shelves,
      continuationToken = nextSearchCont,
    )
  }

  suspend fun fetchCollectionDetail(
    collection: YouTubeMusicCollection,
    continuationToken: String? = null,
  ): YouTubeMusicCollectionDetail {
    val hasAuth = YouTubeAuthHelper.hasAuthenticatedSession()
    if (!continuationToken.isNullOrBlank()) {
      return fetchCollectionContinuationPage(collection, continuationToken, hasAuth)
    }

    val root =
      postMusicInnerTube(
        endpoint = "browse",
        bodyFieldsJson = """"browseId":${jsonEscape(collection.browseId)}""",
        useAuthCookies = hasAuth,
      ) ?: return YouTubeMusicCollectionDetail(collection = collection)

    val tracks = mutableListOf<YouTubeVideoItem>()
    val relatedCollections = mutableListOf<YouTubeMusicCollection>()
    val seenVideoIds = mutableSetOf<String>()
    val seenBrowseIds = mutableSetOf<String>()

    val shelves = parseBrowseShelves(root, idPrefix = "detail")
    shelves.forEach { shelf ->
      shelf.items.forEach { item ->
        when (item) {
          is YouTubeMusicShelfItem.Track -> {
            if (seenVideoIds.add(item.video.videoId)) tracks.add(item.video)
          }
          is YouTubeMusicShelfItem.Collection -> {
            if (seenBrowseIds.add(item.collection.browseId)) relatedCollections.add(item.collection)
          }
        }
      }
    }

    if (tracks.isEmpty()) {
      extractTracksAnywhere(root).forEach { v ->
        if (seenVideoIds.add(v.videoId)) tracks.add(v)
      }
    }

    var nextToken = findFirstContinuation(root)
    // Auto-fetch 1 continuation page when a playlist has >100 items so larger playlists open rich immediately.
    if (nextToken != null && tracks.size < 160) {
      val extra = fetchCollectionContinuationPage(collection, nextToken, hasAuth)
      extra.tracks.forEach { t -> if (seenVideoIds.add(t.videoId)) tracks.add(t) }
      extra.relatedCollections.forEach { c -> if (seenBrowseIds.add(c.browseId)) relatedCollections.add(c) }
      nextToken = extra.continuationToken
    }

    return YouTubeMusicCollectionDetail(
      collection = collection,
      tracks = tracks,
      relatedCollections = relatedCollections,
      continuationToken = nextToken,
    )
  }

  private suspend fun fetchCollectionContinuationPage(
    collection: YouTubeMusicCollection,
    continuationToken: String,
    hasAuth: Boolean,
  ): YouTubeMusicCollectionDetail {
    val root =
      postMusicInnerTube(
        endpoint = "browse",
        bodyFieldsJson = """"continuation":${jsonEscape(continuationToken)}""",
        useAuthCookies = hasAuth,
      ) ?: return YouTubeMusicCollectionDetail(collection = collection)

    val tracks = mutableListOf<YouTubeVideoItem>()
    val relatedCollections = mutableListOf<YouTubeMusicCollection>()
    val seenVideoIds = mutableSetOf<String>()
    val seenBrowseIds = mutableSetOf<String>()
    var nextToken: String? = null

    fun collectFromShelfArray(arr: JsonArray?) {
      parseShelfItems(arr).forEach { item ->
        when (item) {
          is YouTubeMusicShelfItem.Track -> {
            if (seenVideoIds.add(item.video.videoId)) tracks.add(item.video)
          }
          is YouTubeMusicShelfItem.Collection -> {
            if (seenBrowseIds.add(item.collection.browseId)) relatedCollections.add(item.collection)
          }
        }
      }
      if (nextToken == null) nextToken = extractItemContinuation(arr)
    }

    val cont = root["continuationContents"]?.jsonObject
    val listCont =
      cont?.get("musicPlaylistShelfContinuation")?.jsonObject
        ?: cont?.get("musicShelfContinuation")?.jsonObject
    if (listCont != null) {
      collectFromShelfArray(listCont["contents"]?.jsonArray)
      nextToken = extractNextContinuation(listCont) ?: nextToken
    } else {
      val slc = cont?.get("sectionListContinuation")?.jsonObject
      if (slc != null) {
        parseSectionListShelves(slc, idPrefix = "detail_cont", startIndex = 0).forEach { shelf ->
          shelf.items.forEach { item ->
            when (item) {
              is YouTubeMusicShelfItem.Track -> if (seenVideoIds.add(item.video.videoId)) tracks.add(item.video)
              is YouTubeMusicShelfItem.Collection -> if (seenBrowseIds.add(item.collection.browseId)) relatedCollections.add(item.collection)
            }
          }
        }
        nextToken = extractNextContinuation(slc)
      }
    }

    root["onResponseReceivedActions"]?.jsonArray?.forEach { action ->
      val contItems =
        (action as? JsonObject)
          ?.get("appendContinuationItemsAction")
          ?.jsonObject
          ?.get("continuationItems")
          ?.jsonArray
      collectFromShelfArray(contItems)
    }

    return YouTubeMusicCollectionDetail(
      collection = collection,
      tracks = tracks,
      relatedCollections = relatedCollections,
      continuationToken = nextToken,
    )
  }

  private fun parseChips(root: JsonObject): List<YouTubeMusicChip> {
    val sectionList = extractPrimarySectionList(root) ?: return emptyList()
    val chipsArray =
      sectionList["header"]
        ?.jsonObject
        ?.get("chipCloudRenderer")
        ?.jsonObject
        ?.get("chips")
        ?.jsonArray
        ?: return emptyList()
    return chipsArray.mapNotNull { chipEl ->
      val r = (chipEl as? JsonObject)?.get("chipCloudChipRenderer")?.jsonObject ?: return@mapNotNull null
      val title = extractRunsText(r["text"]).trim()
      val ep = r["navigationEndpoint"]?.jsonObject?.get("browseEndpoint")?.jsonObject ?: return@mapNotNull null
      val browseId = ep["browseId"]?.jsonPrimitive?.contentOrNull ?: "FEmusic_home"
      val params = ep["params"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val selected = r["isSelected"]?.jsonPrimitive?.booleanOrNull == true
      if (title.isBlank()) return@mapNotNull null
      YouTubeMusicChip(title = title, browseId = browseId, params = params, isSelected = selected)
    }
  }

  private fun parseBrowseShelves(
    root: JsonObject,
    idPrefix: String,
  ): List<YouTubeMusicShelf> {
    val shelves = mutableListOf<YouTubeMusicShelf>()

    val sectionLists = mutableListOf<JsonObject>()
    extractPrimarySectionList(root)?.let(sectionLists::add)

    val twoCol = root["contents"]?.jsonObject?.get("twoColumnBrowseResultsRenderer")?.jsonObject
    if (twoCol != null) {
      twoCol["secondaryContents"]?.jsonObject?.get("sectionListRenderer")?.jsonObject?.let(sectionLists::add)
      twoCol["tabs"]
        ?.jsonArray
        ?.forEach { tabEl ->
          (tabEl as? JsonObject)
            ?.get("tabRenderer")
            ?.jsonObject
            ?.get("content")
            ?.jsonObject
            ?.get("sectionListRenderer")
            ?.jsonObject
            ?.let(sectionLists::add)
        }
    }

    var shelfIndex = 0
    sectionLists.forEach { sl ->
      val parsed = parseSectionListShelves(sl, idPrefix = idPrefix, startIndex = shelfIndex)
      shelves.addAll(parsed)
      shelfIndex += parsed.size
    }
    return shelves
  }

  private fun parseSectionListShelves(
    sl: JsonObject,
    idPrefix: String,
    startIndex: Int,
  ): List<YouTubeMusicShelf> {
    val shelves = mutableListOf<YouTubeMusicShelf>()
    var shelfIndex = startIndex
    val contents = sl["contents"]?.jsonArray ?: return shelves
    contents.forEach { secEl ->
      val secObj = secEl as? JsonObject ?: return@forEach
      if (secObj.keys.any { it in AD_RENDERER_KEYS }) return@forEach

      val carousel = secObj["musicCarouselShelfRenderer"]?.jsonObject
      val musicShelf = secObj["musicShelfRenderer"]?.jsonObject
      val playlistShelf = secObj["musicPlaylistShelfRenderer"]?.jsonObject
      val grid = secObj["gridRenderer"]?.jsonObject

      val target = carousel ?: musicShelf ?: playlistShelf ?: grid ?: return@forEach
      val headerObj =
        target["header"]
          ?.jsonObject
          ?.get("musicCarouselShelfBasicHeaderRenderer")
          ?.jsonObject
          ?: target["header"]?.jsonObject?.get("musicShelfDividerRenderer")?.jsonObject
          ?: target["header"]?.jsonObject?.get("gridHeaderRenderer")?.jsonObject
          ?: target
      val title = extractRunsText(headerObj["title"]).ifBlank { extractRunsText(target["title"]) }
      val strapline = extractRunsText(headerObj["strapline"])

      val itemsArray = target["contents"]?.jsonArray ?: target["items"]?.jsonArray
      val items = parseShelfItems(itemsArray)
      if (items.isNotEmpty()) {
        val trackCount = items.count { it is YouTubeMusicShelfItem.Track }
        val collectionCount = items.count { it is YouTubeMusicShelfItem.Collection }
        val style =
          if (playlistShelf != null || (musicShelf != null && carousel == null)) {
            YouTubeMusicShelfStyle.SEARCH_LIST
          } else if (trackCount >= collectionCount) {
            YouTubeMusicShelfStyle.QUICK_PICKS
          } else {
            YouTubeMusicShelfStyle.CAROUSEL_CARDS
          }
        shelves.add(
          YouTubeMusicShelf(
            id = "${idPrefix}_shelf_${shelfIndex++}",
            title = title,
            strapline = strapline,
            style = style,
            items = items,
          ),
        )
      }
    }
    return shelves
  }

  private fun parseShelfItems(itemsArray: JsonArray?): List<YouTubeMusicShelfItem> {
    if (itemsArray == null) return emptyList()
    return itemsArray.mapNotNull { el ->
      val obj = el as? JsonObject ?: return@mapNotNull null
      if (obj.keys.any { it in AD_RENDERER_KEYS }) return@mapNotNull null
      obj["musicResponsiveListItemRenderer"]?.jsonObject?.let(::parseResponsiveListItem)
        ?: obj["musicTwoRowItemRenderer"]?.jsonObject?.let(::parseTwoRowItem)
    }
  }

  private fun parseCardShelfTopResult(card: JsonObject): YouTubeMusicShelfItem? {
    val titleRuns = card["title"]?.jsonObject?.get("runs")?.jsonArray
    val title = extractRunsText(card["title"]).trim()
    if (title.isBlank()) return null
    val subtitle = extractRunsText(card["subtitle"]).trim()
    val thumb = extractBestThumbnail(card["thumbnail"])

    val titleNav = titleRuns?.firstOrNull()?.jsonObject?.get("navigationEndpoint")?.jsonObject
    val onTapNav = card["onTap"]?.jsonObject
    val buttonNav =
      card["buttons"]
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("buttonRenderer")
        ?.jsonObject
        ?.get("command")
        ?.jsonObject

    val watchEp =
      titleNav?.get("watchEndpoint")?.jsonObject
        ?: onTapNav?.get("watchEndpoint")?.jsonObject
        ?: buttonNav?.get("watchEndpoint")?.jsonObject
    val videoId = watchEp?.get("videoId")?.jsonPrimitive?.contentOrNull.orEmpty()
    if (videoId.isNotBlank()) {
      val radioId = watchEp?.get("playlistId")?.jsonPrimitive?.contentOrNull
      val parts = subtitle.split("•").map { it.trim() }.filter { it.isNotBlank() && it !in GENERIC_TYPE_LABELS }
      val artist = parts.firstOrNull { !DURATION_REGEX.matches(it) && !PLAY_COUNT_REGEX.matches(it) } ?: "YouTube Music"
      val durationText = parts.firstOrNull { DURATION_REGEX.matches(it) }.orEmpty()
      return YouTubeMusicShelfItem.Track(
        video =
          YouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = artist,
            durationSeconds = parseDurationToSeconds(durationText),
            durationText = durationText,
            thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
          ),
        radioPlaylistId = radioId,
      )
    }

    val browseEp =
      titleNav?.get("browseEndpoint")?.jsonObject
        ?: onTapNav?.get("browseEndpoint")?.jsonObject
        ?: return null
    val browseId = browseEp["browseId"]?.jsonPrimitive?.contentOrNull.orEmpty()
    if (browseId.isBlank()) return null
    val pageType =
      browseEp["browseEndpointContextSupportedConfigs"]
        ?.jsonObject
        ?.get("browseEndpointContextMusicConfig")
        ?.jsonObject
        ?.get("pageType")
        ?.jsonPrimitive
        ?.contentOrNull
        .orEmpty()

    return YouTubeMusicShelfItem.Collection(
      YouTubeMusicCollection(
        browseId = browseId,
        playlistId = browseId.removePrefix("VL"),
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumb,
        isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPREb_"),
        isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST",
      ),
    )
  }

  private fun parseResponsiveListItem(obj: JsonObject): YouTubeMusicShelfItem? {
    val flexCols = obj["flexColumns"]?.jsonArray ?: return null
    val col0 =
      flexCols
        .getOrNull(0)
        ?.jsonObject
        ?.get("musicResponsiveListItemFlexColumnRenderer")
        ?.jsonObject
        ?.get("text")
        ?.jsonObject
    val title = extractRunsText(col0).trim()
    if (title.isBlank()) return null

    val thumb = extractBestThumbnail(obj["thumbnail"])

    val titleNav =
      col0
        ?.get("runs")
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("navigationEndpoint")
        ?.jsonObject
    val overlayNav =
      obj["overlay"]
        ?.jsonObject
        ?.get("musicItemThumbnailOverlayRenderer")
        ?.jsonObject
        ?.get("content")
        ?.jsonObject
        ?.get("musicPlayButtonRenderer")
        ?.jsonObject
        ?.get("playNavigationEndpoint")
        ?.jsonObject
    val itemNav = obj["navigationEndpoint"]?.jsonObject

    val watchEp =
      titleNav?.get("watchEndpoint")?.jsonObject
        ?: overlayNav?.get("watchEndpoint")?.jsonObject
        ?: itemNav?.get("watchEndpoint")?.jsonObject

    val videoId =
      watchEp?.get("videoId")?.jsonPrimitive?.contentOrNull
        ?: obj["playlistItemData"]?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull
        ?: ""

    val metadataTokens =
      (1 until flexCols.size)
        .flatMap { idx ->
          val colText =
            flexCols[idx]
              .jsonObject["musicResponsiveListItemFlexColumnRenderer"]
              ?.jsonObject
              ?.get("text")
          extractRunsText(colText)
            .split("•")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        }
    val fixedDuration =
      obj["fixedColumns"]
        ?.jsonArray
        ?.firstOrNull()
        ?.jsonObject
        ?.get("musicResponsiveListItemFixedColumnRenderer")
        ?.jsonObject
        ?.get("text")
        ?.let(::extractRunsText)
        ?.trim()
        .orEmpty()

    if (videoId.isNotBlank()) {
      val durationText =
        fixedDuration.takeIf { DURATION_REGEX.matches(it) }
          ?: metadataTokens.firstOrNull { DURATION_REGEX.matches(it) }.orEmpty()
      val viewOrPlays = metadataTokens.firstOrNull { PLAY_COUNT_REGEX.matches(it) }.orEmpty()
      val artist =
        metadataTokens
          .firstOrNull { token ->
            token !in GENERIC_TYPE_LABELS &&
              !DURATION_REGEX.matches(token) &&
              !PLAY_COUNT_REGEX.matches(token)
          }.orEmpty()
          .ifBlank { "YouTube Music" }
      val artistId =
        findArtistChannelId(flexCols)
      return YouTubeMusicShelfItem.Track(
        video =
          YouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = artist,
            channelId = artistId,
            durationSeconds = parseDurationToSeconds(durationText),
            durationText = durationText,
            viewCountText = viewOrPlays,
            thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
          ),
        radioPlaylistId = watchEp?.get("playlistId")?.jsonPrimitive?.contentOrNull,
      )
    }

    val browseEp =
      itemNav?.get("browseEndpoint")?.jsonObject
        ?: titleNav?.get("browseEndpoint")?.jsonObject
        ?: overlayNav?.get("browseEndpoint")?.jsonObject
        ?: return null
    val browseId = browseEp["browseId"]?.jsonPrimitive?.contentOrNull.orEmpty()
    if (browseId.isBlank()) return null
    val pageType =
      browseEp["browseEndpointContextSupportedConfigs"]
        ?.jsonObject
        ?.get("browseEndpointContextMusicConfig")
        ?.jsonObject
        ?.get("pageType")
        ?.jsonPrimitive
        ?.contentOrNull
        .orEmpty()

    return YouTubeMusicShelfItem.Collection(
      YouTubeMusicCollection(
        browseId = browseId,
        playlistId = browseId.removePrefix("VL"),
        title = title,
        subtitle = metadataTokens.joinToString(" • "),
        thumbnailUrl = thumb,
        isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPREb_"),
        isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC"),
      ),
    )
  }

  private fun parseTwoRowItem(obj: JsonObject): YouTubeMusicShelfItem? {
    val titleObj = obj["title"]?.jsonObject ?: return null
    val title = extractRunsText(titleObj).trim()
    if (title.isBlank()) return null
    val subtitle = extractRunsText(obj["subtitle"]).trim()
    val thumb = extractBestThumbnail(obj["thumbnailRenderer"])

    val navEp =
      obj["navigationEndpoint"]?.jsonObject
        ?: titleObj["runs"]
          ?.jsonArray
          ?.firstOrNull()
          ?.jsonObject
          ?.get("navigationEndpoint")
          ?.jsonObject
        ?: return null

    val watchEp = navEp["watchEndpoint"]?.jsonObject
    val videoId = watchEp?.get("videoId")?.jsonPrimitive?.contentOrNull.orEmpty()
    if (videoId.isNotBlank()) {
      val tokens = subtitle.split("•").map { it.trim() }.filter { it.isNotBlank() && it !in GENERIC_TYPE_LABELS }
      val duration = tokens.firstOrNull { DURATION_REGEX.matches(it) }.orEmpty()
      val artist = tokens.firstOrNull { !DURATION_REGEX.matches(it) && !PLAY_COUNT_REGEX.matches(it) } ?: "YouTube Music"
      return YouTubeMusicShelfItem.Track(
        video =
          YouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = artist,
            durationSeconds = parseDurationToSeconds(duration),
            durationText = duration,
            thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
          ),
        radioPlaylistId = watchEp?.get("playlistId")?.jsonPrimitive?.contentOrNull,
      )
    }

    val browseEp = navEp["browseEndpoint"]?.jsonObject ?: return null
    val browseId = browseEp["browseId"]?.jsonPrimitive?.contentOrNull.orEmpty()
    if (browseId.isBlank()) return null
    val pageType =
      browseEp["browseEndpointContextSupportedConfigs"]
        ?.jsonObject
        ?.get("browseEndpointContextMusicConfig")
        ?.jsonObject
        ?.get("pageType")
        ?.jsonPrimitive
        ?.contentOrNull
        .orEmpty()

    return YouTubeMusicShelfItem.Collection(
      YouTubeMusicCollection(
        browseId = browseId,
        playlistId = browseId.removePrefix("VL"),
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumb,
        isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPREb_"),
        isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC"),
      ),
    )
  }

  private fun extractTracksAnywhere(root: JsonElement): List<YouTubeVideoItem> {
    val out = mutableListOf<YouTubeVideoItem>()
    val seen = mutableSetOf<String>()
    fun walk(node: JsonElement) {
      when (node) {
        is JsonObject -> {
          for ((k, v) in node) {
            if (k in AD_RENDERER_KEYS) continue
            if (k == "musicResponsiveListItemRenderer" && v is JsonObject) {
              (parseResponsiveListItem(v) as? YouTubeMusicShelfItem.Track)?.video?.let { item ->
                if (seen.add(item.videoId)) out.add(item)
              }
            } else if (k == "musicTwoRowItemRenderer" && v is JsonObject) {
              (parseTwoRowItem(v) as? YouTubeMusicShelfItem.Track)?.video?.let { item ->
                if (seen.add(item.videoId)) out.add(item)
              }
            } else {
              walk(v)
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

  private fun extractPrimarySectionList(root: JsonObject): JsonObject? =
    root["contents"]
      ?.jsonObject
      ?.get("singleColumnBrowseResultsRenderer")
      ?.jsonObject
      ?.get("tabs")
      ?.jsonArray
      ?.firstOrNull()
      ?.jsonObject
      ?.get("tabRenderer")
      ?.jsonObject
      ?.get("content")
      ?.jsonObject
      ?.get("sectionListRenderer")
      ?.jsonObject

  private fun findFirstContinuation(node: JsonElement): String? {
    when (node) {
      is JsonObject -> {
        node["continuations"]
          ?.jsonArray
          ?.firstOrNull()
          ?.jsonObject
          ?.get("nextContinuationData")
          ?.jsonObject
          ?.get("continuation")
          ?.jsonPrimitive
          ?.contentOrNull
          ?.takeIf { it.isNotBlank() }
          ?.let { return it }
        node["continuationItemRenderer"]
          ?.jsonObject
          ?.get("continuationEndpoint")
          ?.jsonObject
          ?.get("continuationCommand")
          ?.jsonObject
          ?.get("token")
          ?.jsonPrimitive
          ?.contentOrNull
          ?.takeIf { it.isNotBlank() }
          ?.let { return it }
        for ((k, v) in node) {
          if (k in AD_RENDERER_KEYS) continue
          findFirstContinuation(v)?.let { return it }
        }
      }
      is JsonArray -> node.forEach { findFirstContinuation(it)?.let { c -> return c } }
      else -> Unit
    }
    return null
  }

  private fun extractItemContinuation(arr: JsonArray?): String? {
    val last = arr?.lastOrNull() as? JsonObject ?: return null
    return last["continuationItemRenderer"]
      ?.jsonObject
      ?.get("continuationEndpoint")
      ?.jsonObject
      ?.get("continuationCommand")
      ?.jsonObject
      ?.get("token")
      ?.jsonPrimitive
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }
  }

  private fun extractNextContinuation(obj: JsonObject?): String? =
    obj
      ?.get("continuations")
      ?.jsonArray
      ?.firstOrNull()
      ?.jsonObject
      ?.get("nextContinuationData")
      ?.jsonObject
      ?.get("continuation")
      ?.jsonPrimitive
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }

  private fun extractBestThumbnail(node: JsonElement?): String {
    val obj = node as? JsonObject ?: return ""
    val arr =
      obj["musicThumbnailRenderer"]
        ?.jsonObject
        ?.get("thumbnail")
        ?.jsonObject
        ?.get("thumbnails")
        ?.jsonArray
        ?: obj["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray
        ?: return ""
    val rawUrl =
      arr
        .lastOrNull()
        ?.jsonObject
        ?.get("url")
        ?.jsonPrimitive
        ?.contentOrNull
        ?.trim()
        ?: return ""
    val fixed = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
    return if (fixed.contains("yt3.googleusercontent.com") && SMALL_THUMB_SIZE_REGEX.containsMatchIn(fixed)) {
      val w = arr.lastOrNull()?.jsonObject?.get("width")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
      if (w in 1..160) SMALL_THUMB_SIZE_REGEX.replaceFirst(fixed, "=w360-h360") else fixed
    } else {
      fixed
    }
  }

  private fun findArtistChannelId(flexCols: JsonArray): String {
    for (col in flexCols) {
      val runs =
        (col as? JsonObject)
          ?.get("musicResponsiveListItemFlexColumnRenderer")
          ?.jsonObject
          ?.get("text")
          ?.jsonObject
          ?.get("runs")
          ?.jsonArray
          ?: continue
      for (r in runs) {
        val browseId =
          (r as? JsonObject)
            ?.get("navigationEndpoint")
            ?.jsonObject
            ?.get("browseEndpoint")
            ?.jsonObject
            ?.get("browseId")
            ?.jsonPrimitive
            ?.contentOrNull
            .orEmpty()
        if (browseId.startsWith("UC")) return browseId
      }
    }
    return ""
  }

  private fun extractRunsText(node: JsonElement?): String {
    val obj = node as? JsonObject ?: return ""
    obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
    val runs = obj["runs"]?.jsonArray ?: return ""
    return buildString {
      runs.forEach { el ->
        (el as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.let(::append)
      }
    }
  }

  private fun parseDurationToSeconds(text: String): Int {
    val parts = text.trim().split(":").mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
      2 -> parts[0] * 60 + parts[1]
      3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
      else -> 0
    }
  }
}
