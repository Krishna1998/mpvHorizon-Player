/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.text.Html
import android.util.Log
import android.util.Xml
import app.video.player.data.network.proxy.HttpByteRange
import fi.iki.elonen.NanoHTTPD
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response as OkHttpResponse
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Localhost loopback HTTP proxy for YouTube googlevideo CDN streams.
 *
 * YouTube's googlevideo CDN returns HTTP 403 to open-ended (`Range: bytes=0-`) or un-ranged GET
 * requests from ffmpeg/libmpv, while accepting bounded chunked range requests
 * (`Range: bytes=start-end`) with HTTP 206. This proxy exposes a local seekable HTTP URL to mpv and
 * transparently translates any full or open-ended range request into bounded 2 MiB upstream chunks.
 */
class YouTubeStreamProxy(
  okHttpClient: OkHttpClient,
) : NanoHTTPD("127.0.0.1", 0) {
  companion object {
    private const val TAG = "YouTubeStreamProxy"
    private const val CHUNK_SIZE_BYTES = 6L * 1024L * 1024L
    private const val PROBE_END_BYTE = 65_535L
    private const val MAX_CHUNK_RETRIES = 2
    private const val STREAM_TTL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_REGISTERED_STREAMS = 64
    private const val MAX_HLS_ENTRIES = 8192
    private val HLS_URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")
  }

  private data class HlsEntry(
    val url: String,
    val userAgent: String?,
    val useAuthCookies: Boolean = false,
    val inlinePlaylist: String? = null,
  )

  private data class RegisteredStream(
    val url: String,
    @Volatile var contentLength: Long,
    val userAgent: String?,
    val mimeType: String,
    val useAuthCookies: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    @Volatile var cachedTextBytes: ByteArray? = null,
  )

  private class HeadResponse(
    status: Response.IStatus,
    mimeType: String,
    contentLength: Long,
  ) : Response(status, mimeType, ByteArrayInputStream(ByteArray(0)), contentLength)

  private val client =
    okHttpClient
      .newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()

  private val cookieFreeClient =
    client
      .newBuilder()
      .cookieJar(CookieJar.NO_COOKIES)
      .build()

  private fun httpClientFor(useAuthCookies: Boolean): OkHttpClient =
    if (useAuthCookies) client else cookieFreeClient

  private fun hlsCacheKey(
    url: String,
    userAgent: String?,
    useAuthCookies: Boolean,
    inlinePlaylist: String? = null,
  ): String {
    val inlineSuffix = inlinePlaylist?.let { "|inline:${it.hashCode()}" }.orEmpty()
    return "${if (useAuthCookies) '1' else '0'}|${userAgent.orEmpty()}|$url$inlineSuffix"
  }

  private val streams = ConcurrentHashMap<String, RegisteredStream>()
  private val hlsLock = Any()
  private val hlsTokenByKey = HashMap<String, String>(256)
  private val hlsByToken =
    object : LinkedHashMap<String, HlsEntry>(256, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HlsEntry>?): Boolean {
        if (size > MAX_HLS_ENTRIES && eldest != null) {
          hlsTokenByKey.remove(
            hlsCacheKey(
              eldest.value.url,
              eldest.value.userAgent,
              eldest.value.useAuthCookies,
              eldest.value.inlinePlaylist,
            ),
          )
          return true
        }
        return false
      }
    }

  @Volatile
  private var started = false

  fun registerStream(
    url: String,
    contentLength: Long = -1L,
    userAgent: String? = null,
    mimeType: String? = null,
    useAuthCookies: Boolean = false,
  ): String {
    if (streams.size >= MAX_REGISTERED_STREAMS) {
      val cutoff = System.currentTimeMillis() - STREAM_TTL_MS
      streams.entries.removeIf { it.value.createdAtMs < cutoff }
    }
    val cleanMime =
      mimeType
        ?.substringBefore(';')
        ?.trim()
        ?.takeIf { it.contains('/') }
        ?: "video/mp4"
    val ext =
      when {
        cleanMime.contains("vtt") -> "vtt"
        cleanMime.contains("webm") -> "webm"
        cleanMime.startsWith("audio/") -> "m4a"
        else -> "mp4"
      }
    val token = UUID.randomUUID().toString().replace("-", "")
    streams[token] =
      RegisteredStream(
        url = url,
        contentLength = contentLength,
        userAgent = userAgent?.takeIf { it.isNotBlank() },
        mimeType = cleanMime,
        useAuthCookies = useAuthCookies,
      )
    val port = ensureStarted()
    return "http://127.0.0.1:$port/yt/$token.$ext"
  }

  data class ResolvedYouTubePlaybackUrls(
    val playableUri: String,
    val externalAudioUrl: String?,
    val headers: Map<String, String>,
  )

  fun registerQualityUrls(quality: YouTubeQualityOption): ResolvedYouTubePlaybackUrls {
    val proxiedVideoUrl =
      when {
        quality.isHls && quality.videoUrl.startsWith("http", ignoreCase = true) && !quality.videoUrl.startsWith("http://127.0.0.1") ->
          registerHlsUrl(
            url = quality.videoUrl,
            userAgent = quality.userAgent,
            isPlaylistHint = true,
            useAuthCookies = quality.useAuthCookies,
            inlinePlaylist = quality.inlineHlsManifest,
          )
        !quality.isHls && quality.videoUrl.startsWith("http", ignoreCase = true) && !quality.videoUrl.startsWith("http://127.0.0.1") ->
          registerStream(
            url = quality.videoUrl,
            contentLength = quality.videoContentLength,
            userAgent = quality.userAgent,
            mimeType = quality.mimeType ?: if (quality.isAudioOnly) "audio/mp4" else "video/mp4",
            useAuthCookies = quality.useAuthCookies,
          )
        else -> quality.videoUrl
      }
    val proxiedAudioUrl =
      quality.audioUrl
        ?.takeIf { it.isNotBlank() }
        ?.let { audioUrl ->
          if (audioUrl.startsWith("http", ignoreCase = true) && !audioUrl.startsWith("http://127.0.0.1")) {
            registerStream(
              url = audioUrl,
              contentLength = quality.audioContentLength,
              userAgent = quality.userAgent,
              mimeType = quality.audioMimeType ?: "audio/mp4",
              useAuthCookies = quality.useAuthCookies,
            )
          } else {
            audioUrl
          }
        }
    return ResolvedYouTubePlaybackUrls(
      playableUri = proxiedVideoUrl,
      externalAudioUrl = proxiedAudioUrl,
      headers = emptyMap(),
    )
  }

  private fun isLikelyHlsSegmentUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".ts") ||
      path.endsWith(".m4s") ||
      path.endsWith(".mp4") ||
      path.endsWith(".m4a") ||
      path.endsWith(".aac") ||
      path.endsWith(".webm") ||
      path.endsWith(".cmfv") ||
      path.endsWith(".cmfa") ||
      path.endsWith(".cmft") ||
      path.contains("/file/seg") ||
      path.contains("/sq/")
  }

  private fun isLikelyHlsPlaylistUrl(url: String): Boolean {
    if (isLikelyHlsSegmentUrl(url)) return false
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".m3u8") ||
      path.endsWith(".m3u") ||
      path.contains("/api/manifest/hls_variant") ||
      path.contains("/api/manifest/hls_playlist")
  }

  private fun registerHlsUrl(
    url: String,
    userAgent: String?,
    isPlaylistHint: Boolean = false,
    useAuthCookies: Boolean = false,
    inlinePlaylist: String? = null,
  ): String {
    val cleanUa = userAgent?.takeIf { it.isNotBlank() }
    val key = hlsCacheKey(url, cleanUa, useAuthCookies, inlinePlaylist)
    val token =
      synchronized(hlsLock) {
        hlsTokenByKey[key]?.takeIf { hlsByToken.containsKey(it) }
          ?: UUID.randomUUID().toString().replace("-", "").also { generated ->
            hlsTokenByKey[key] = generated
            hlsByToken[generated] =
              HlsEntry(
                url = url,
                userAgent = cleanUa,
                useAuthCookies = useAuthCookies,
                inlinePlaylist = inlinePlaylist,
              )
          }
      }
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    val ext =
      when {
        isPlaylistHint -> "m3u8"
        isLikelyHlsSegmentUrl(url) ->
          when {
            path.endsWith(".m4s") || path.endsWith(".mp4") || path.contains(".cmf") -> "mp4"
            path.endsWith(".aac") || path.endsWith(".m4a") -> "aac"
            else -> "ts"
          }
        isLikelyHlsPlaylistUrl(url) -> "m3u8"
        else -> "ts"
      }
    val port = ensureStarted()
    return "http://127.0.0.1:$port/ythls/$token.$ext"
  }

  @Synchronized
  private fun ensureStarted(): Int {
    if (!started) {
      start(SOCKET_READ_TIMEOUT, false)
      started = true
    }
    return listeningPort
  }

  override fun serve(session: IHTTPSession): Response {
    val headOnly = session.method == Method.HEAD
    if (session.method != Method.GET && session.method != Method.HEAD) {
      return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed").apply {
        addHeader("Allow", "GET, HEAD")
        addHeader("Connection", "close")
      }
    }

    if (session.uri.startsWith("/ythls/")) {
      return serveHls(session, headOnly)
    }

    val token =
      session.uri
        .removePrefix("/yt/")
        .substringBefore('/')
        .substringBefore('.')
        .takeIf { it.isNotBlank() }
        ?: return textResponse(Response.Status.NOT_FOUND, "Not found", headOnly)

    val entry =
      streams[token]
        ?: return textResponse(Response.Status.NOT_FOUND, "Stream expired", headOnly)

    return try {
      if (entry.mimeType.startsWith("text/")) {
        return serveTextSubtitle(entry, headOnly)
      }
      val totalLength = resolveContentLength(entry)
      val rangeHeader =
        session.headers["range"]
          ?: session.headers.entries.firstOrNull { it.key.equals("range", ignoreCase = true) }?.value

      val response =
        when {
          totalLength <= 0L -> {
            // Fallback direct pass-through only when upstream exposes neither Content-Range nor Content-Length.
            serveUnboundedFallback(entry, rangeHeader, headOnly)
          }

          rangeHeader != null -> {
            val range =
              HttpByteRange.parse(rangeHeader, totalLength)
                ?: return rangeNotSatisfiable(totalLength)
            if (headOnly) {
              HeadResponse(Response.Status.PARTIAL_CONTENT, entry.mimeType, range.length)
            } else {
              newFixedLengthResponse(
                Response.Status.PARTIAL_CONTENT,
                entry.mimeType,
                BoundedChunkInputStream(entry, range.start, range.endInclusive),
                range.length,
              )
            }.apply {
              addHeader("Accept-Ranges", "bytes")
              addHeader("Content-Range", "bytes ${range.start}-${range.endInclusive}/$totalLength")
            }
          }

          else -> {
            if (headOnly) {
              HeadResponse(Response.Status.OK, entry.mimeType, totalLength)
            } else {
              newFixedLengthResponse(
                Response.Status.OK,
                entry.mimeType,
                BoundedChunkInputStream(entry, 0L, totalLength - 1L),
                totalLength,
              )
            }.apply {
              addHeader("Accept-Ranges", "bytes")
            }
          }
        }

      response.addHeader("Connection", "close")
      response
    } catch (e: Exception) {
      Log.e(TAG, "Proxy request failed (${e::class.java.simpleName}: ${e.message})")
      textResponse(Response.Status.SERVICE_UNAVAILABLE, "Upstream stream failed", headOnly).apply {
        addHeader("Connection", "close")
      }
    }
  }

  private fun serveHls(
    session: IHTTPSession,
    headOnly: Boolean,
  ): Response {
    val token =
      session.uri
        .removePrefix("/ythls/")
        .substringBefore('/')
        .substringBefore('.')
        .takeIf { it.isNotBlank() }
        ?: return textResponse(Response.Status.NOT_FOUND, "Not found", headOnly).apply { addHeader("Connection", "close") }

    val entry =
      synchronized(hlsLock) { hlsByToken[token] }
        ?: return textResponse(Response.Status.NOT_FOUND, "HLS entry expired", headOnly).apply { addHeader("Connection", "close") }

    return try {
      val inlineManifest = entry.inlinePlaylist
      if (inlineManifest != null) {
        val baseUrl = entry.url.toHttpUrlOrNull()
        val rewritten =
          if (baseUrl != null) {
            rewriteHlsPlaylist(inlineManifest, baseUrl, entry.userAgent, entry.useAuthCookies)
          } else {
            inlineManifest
          }
        if (headOnly) {
          val byteLen = rewritten.toByteArray(Charsets.UTF_8).size.toLong()
          return HeadResponse(Response.Status.OK, "application/vnd.apple.mpegurl", byteLen).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("Connection", "close")
          }
        }
        return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", rewritten).apply {
          addHeader("Cache-Control", "no-store")
          addHeader("Connection", "close")
        }
      }

      val uriLooksPlaylist = session.uri.endsWith(".m3u8", ignoreCase = true)
      val builder = Request.Builder().url(entry.url)
      entry.userAgent?.let { builder.header("User-Agent", it) }
      val rangeHeader =
        if (uriLooksPlaylist) {
          null
        } else {
          session.headers["range"]
            ?: session.headers.entries.firstOrNull { it.key.equals("range", ignoreCase = true) }?.value
        }
      if (!rangeHeader.isNullOrBlank()) builder.header("Range", rangeHeader)
      if (headOnly && !uriLooksPlaylist) builder.head() else builder.get()

      val upstream = httpClientFor(entry.useAuthCookies).newCall(builder.build()).execute()
      if (!upstream.isSuccessful) {
        val code = upstream.code
        val host = upstream.request.url.host
        upstream.close()
        Log.w(TAG, "Upstream HLS HTTP $code from $host (uri=${session.uri})")
        return textResponse(Response.Status.SERVICE_UNAVAILABLE, "Upstream HLS HTTP $code", headOnly).apply {
          addHeader("Connection", "close")
        }
      }

      val contentType = upstream.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
      val isPlaylist =
        uriLooksPlaylist ||
          contentType.contains("mpegurl", ignoreCase = true) ||
          contentType.contains("m3u8", ignoreCase = true) ||
          upstream.request.url.encodedPath.endsWith(".m3u8", ignoreCase = true)

      if (isPlaylist) {
        val baseUrl = upstream.request.url
        val bodyText = upstream.use { it.body.string() }
        val rewritten = rewriteHlsPlaylist(bodyText, baseUrl, entry.userAgent, entry.useAuthCookies)
        if (headOnly) {
          val byteLen = rewritten.toByteArray(Charsets.UTF_8).size.toLong()
          return HeadResponse(Response.Status.OK, "application/vnd.apple.mpegurl", byteLen).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("Connection", "close")
          }
        }
        return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", rewritten).apply {
          addHeader("Cache-Control", "no-store")
          addHeader("Connection", "close")
        }
      }

      val status = if (upstream.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK
      val mimeType = contentType.takeIf { it.contains('/') } ?: "video/mp2t"
      val len = upstream.header("Content-Length")?.toLongOrNull() ?: upstream.body.contentLength()
      val response =
        if (headOnly) {
          upstream.close()
          HeadResponse(status, mimeType, len.coerceAtLeast(0L))
        } else {
          val stream =
            object : InputStream() {
              private val inner = upstream.body.byteStream()
              override fun read(): Int = inner.read()
              override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
              override fun close() {
                runCatching { inner.close() }
                runCatching { upstream.close() }
              }
            }
          if (len >= 0L) {
            newFixedLengthResponse(status, mimeType, stream, len)
          } else {
            newChunkedResponse(status, mimeType, stream)
          }
        }
      upstream.header("Content-Range")?.let { response.addHeader("Content-Range", it) }
      upstream.header("Accept-Ranges")?.let { response.addHeader("Accept-Ranges", it) }
      response.addHeader("Connection", "close")
      response
    } catch (e: Exception) {
      Log.e(TAG, "HLS proxy request failed (${e::class.java.simpleName}: ${e.message})")
      textResponse(Response.Status.SERVICE_UNAVAILABLE, "Upstream HLS failed", headOnly).apply {
        addHeader("Connection", "close")
      }
    }
  }

  private fun rewriteHlsPlaylist(
    playlistText: String,
    baseUrl: HttpUrl,
    userAgent: String?,
    useAuthCookies: Boolean,
  ): String {
    val out = StringBuilder(playlistText.length + 256)
    var expectingVariantPlaylistUrl = false
    playlistText.lineSequence().forEach { rawLine ->
      val trimmed = rawLine.trim()
      when {
        trimmed.isEmpty() -> out.append('\n')
        trimmed.startsWith("#") -> {
          if (trimmed.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
            expectingVariantPlaylistUrl = true
          } else if (trimmed.startsWith("#EXTINF", ignoreCase = true)) {
            expectingVariantPlaylistUrl = false
          }
          val isAttrPlaylist =
            trimmed.startsWith("#EXT-X-MEDIA", ignoreCase = true) ||
              trimmed.startsWith("#EXT-X-I-FRAME-STREAM-INF", ignoreCase = true)
          val replaced =
            HLS_URI_ATTR_REGEX.replace(rawLine) { match ->
              val resolved = baseUrl.resolve(match.groupValues[1])?.toString()
              if (resolved != null) {
                val proxied =
                  registerHlsUrl(
                    url = resolved,
                    userAgent = userAgent,
                    isPlaylistHint = isAttrPlaylist || isLikelyHlsPlaylistUrl(resolved),
                    useAuthCookies = useAuthCookies,
                  )
                """URI="$proxied""""
              } else {
                match.value
              }
            }
          out.append(replaced).append('\n')
        }
        else -> {
          val isVariantPlaylist = expectingVariantPlaylistUrl
          expectingVariantPlaylistUrl = false
          val resolved = baseUrl.resolve(trimmed)?.toString()
          if (resolved != null) {
            out.append(
              registerHlsUrl(
                url = resolved,
                userAgent = userAgent,
                isPlaylistHint = isVariantPlaylist || isLikelyHlsPlaylistUrl(resolved),
                useAuthCookies = useAuthCookies,
              ),
            ).append('\n')
          } else {
            out.append(rawLine).append('\n')
          }
        }
      }
    }
    return out.toString()
  }

  private fun resolveContentLength(entry: RegisteredStream): Long {
    val cached = entry.contentLength
    if (cached > 0L) return cached

    val req =
      newUpstreamRequestBuilder(entry)
        .header("Range", "bytes=0-$PROBE_END_BYTE")
        .get()
        .build()
    val discovered =
      runCatching {
        httpClientFor(entry.useAuthCookies).newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) {
            Log.w(TAG, "Probe request returned HTTP ${resp.code}")
            return@use -1L
          }
          val fromContentRange = parseTotalFromContentRange(resp.header("Content-Range"))
          if (fromContentRange > 0L) {
            fromContentRange
          } else if (resp.code == 200) {
            resp.header("Content-Length")?.toLongOrNull() ?: -1L
          } else {
            -1L
          }
        }
      }.getOrDefault(-1L)

    if (discovered > 0L) {
      entry.contentLength = discovered
    }
    return discovered
  }

  private fun parseTotalFromContentRange(header: String?): Long {
    if (header.isNullOrBlank()) return -1L
    val slashIdx = header.lastIndexOf('/')
    if (slashIdx < 0 || slashIdx >= header.lastIndex) return -1L
    return header.substring(slashIdx + 1).trim().toLongOrNull() ?: -1L
  }

  private fun serveUnboundedFallback(
    entry: RegisteredStream,
    rangeHeader: String?,
    headOnly: Boolean,
  ): Response {
    if (headOnly) {
      return textResponse(Response.Status.SERVICE_UNAVAILABLE, "Unknown length", headOnly = true)
    }
    val builder = newUpstreamRequestBuilder(entry).get()
    if (!rangeHeader.isNullOrBlank()) {
      builder.header("Range", rangeHeader)
    }
    val upstream = httpClientFor(entry.useAuthCookies).newCall(builder.build()).execute()
    if (!upstream.isSuccessful) {
      val code = upstream.code
      upstream.close()
      throw IOException("Upstream HTTP $code")
    }
    val status =
      if (upstream.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK
    val len = upstream.header("Content-Length")?.toLongOrNull() ?: -1L
    val stream =
      object : InputStream() {
        private val inner = upstream.body.byteStream()

        override fun read(): Int = inner.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)

        override fun close() {
          runCatching { inner.close() }
          runCatching { upstream.close() }
        }
      }
    val response =
      if (len >= 0L) {
        newFixedLengthResponse(status, entry.mimeType, stream, len)
      } else {
        newChunkedResponse(status, entry.mimeType, stream)
      }
    upstream.header("Content-Range")?.let { response.addHeader("Content-Range", it) }
    response.addHeader("Accept-Ranges", "bytes")
    return response
  }

  private fun serveTextSubtitle(
    entry: RegisteredStream,
    headOnly: Boolean,
  ): Response {
    val bytes =
      entry.cachedTextBytes ?: run {
        val req = newUpstreamRequestBuilder(entry).get().build()
        val rawText =
          httpClientFor(entry.useAuthCookies).newCall(req).execute().use { upstream ->
            if (!upstream.isSuccessful) {
              val code = upstream.code
              Log.w(TAG, "Subtitle upstream HTTP $code for ${upstream.request.url.host}")
              throw IOException("Subtitle HTTP $code")
            }
            upstream.body.string()
          }
        val normalized =
          if (rawText.trimStart().startsWith("<")) {
            convertTimedTextXmlToVtt(rawText) ?: rawText
          } else {
            rawText
          }
        normalized.toByteArray(Charsets.UTF_8).also {
          entry.cachedTextBytes = it
          entry.contentLength = it.size.toLong()
        }
      }
    val mime = if (entry.mimeType.contains("vtt")) "text/vtt; charset=utf-8" else entry.mimeType
    val response =
      if (headOnly) {
        HeadResponse(Response.Status.OK, mime, bytes.size.toLong())
      } else {
        newFixedLengthResponse(Response.Status.OK, mime, ByteArrayInputStream(bytes), bytes.size.toLong())
      }
    response.addHeader("Cache-Control", "no-store")
    response.addHeader("Connection", "close")
    return response
  }

  private fun convertTimedTextXmlToVtt(xmlText: String): String? =
    runCatching {
      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(StringReader(xmlText))
      val out = StringBuilder("WEBVTT\n\n")
      var event = parser.eventType
      var inCue = false
      var startMs = -1L
      var endMs = -1L
      val cueText = StringBuilder()
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            val tag = parser.name
            if (tag == "p" || tag == "text") {
              inCue = true
              cueText.setLength(0)
              val tAttr = parser.getAttributeValue(null, "t")?.toLongOrNull()
              val dAttr = parser.getAttributeValue(null, "d")?.toLongOrNull()
              val startAttr = parser.getAttributeValue(null, "start")?.toDoubleOrNull()
              val durAttr = parser.getAttributeValue(null, "dur")?.toDoubleOrNull()
              if (tAttr != null) {
                startMs = tAttr
                endMs = tAttr + (dAttr ?: 2500L)
              } else if (startAttr != null) {
                startMs = (startAttr * 1000.0).toLong()
                endMs = startMs + ((durAttr ?: 2.5) * 1000.0).toLong()
              } else {
                startMs = -1L
                endMs = -1L
              }
            }
          }
          XmlPullParser.TEXT -> {
            if (inCue) cueText.append(parser.text.orEmpty())
          }
          XmlPullParser.END_TAG -> {
            val tag = parser.name
            if ((tag == "p" || tag == "text") && inCue) {
              inCue = false
              val plain =
                Html
                  .fromHtml(cueText.toString(), Html.FROM_HTML_MODE_LEGACY)
                  .toString()
                  .trim()
              if (startMs >= 0L && endMs > startMs && plain.isNotEmpty()) {
                out
                  .append(formatVttTimestamp(startMs))
                  .append(" --> ")
                  .append(formatVttTimestamp(endMs))
                  .append('\n')
                  .append(plain)
                  .append("\n\n")
              }
            }
          }
        }
        event = parser.next()
      }
      out.toString().takeIf { it.length > 10 }
    }.getOrNull()

  private fun formatVttTimestamp(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val hours = safe / 3_600_000L
    val mins = (safe % 3_600_000L) / 60_000L
    val secs = (safe % 60_000L) / 1000L
    val millis = safe % 1000L
    return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, mins, secs, millis)
  }

  private fun newUpstreamRequestBuilder(entry: RegisteredStream): Request.Builder {
    val builder = Request.Builder().url(entry.url)
    entry.userAgent?.let { builder.header("User-Agent", it) }
    return builder
  }

  private fun rangeNotSatisfiable(fileSize: Long): Response =
    HeadResponse(Response.Status.RANGE_NOT_SATISFIABLE, "application/octet-stream", 0L).apply {
      addHeader("Content-Range", "bytes */$fileSize")
      addHeader("Accept-Ranges", "bytes")
      addHeader("Connection", "close")
    }

  private fun textResponse(
    status: Response.IStatus,
    message: String,
    headOnly: Boolean,
  ): Response =
    if (headOnly) {
      HeadResponse(status, MIME_PLAINTEXT, message.toByteArray(Charsets.UTF_8).size.toLong())
    } else {
      newFixedLengthResponse(status, MIME_PLAINTEXT, message)
    }

  /**
   * Streams `[startOffset, endInclusive]` from upstream by issuing bounded `2 MiB`
   * (`Range: bytes=s-e`) requests sequentially. Closing aborts only the active chunk immediately.
   */
  private inner class BoundedChunkInputStream(
    private val entry: RegisteredStream,
    startOffset: Long,
    private val endInclusive: Long,
  ) : InputStream() {
    private var cursor: Long = startOffset
    @Volatile private var currentCall: okhttp3.Call? = null
    private var currentResponse: OkHttpResponse? = null
    private var currentStream: InputStream? = null
    private var currentChunkEnd: Long = -1L
    @Volatile private var closed = false
    private val singleByte = ByteArray(1)

    override fun read(): Int {
      val n = read(singleByte, 0, 1)
      return if (n == -1) -1 else singleByte[0].toInt() and 0xFF
    }

    override fun read(
      b: ByteArray,
      off: Int,
      len: Int,
    ): Int {
      if (off < 0 || len < 0 || off + len > b.size) {
        throw IndexOutOfBoundsException("Invalid buffer bounds: off=$off len=$len size=${b.size}")
      }
      if (len == 0) return 0
      if (closed || cursor > endInclusive) return -1

      var attempts = 0
      while (cursor <= endInclusive && !closed) {
        val stream =
          currentStream ?: openChunkWithRetry().also {
            currentStream = it
          }

        val remainingInRequest = endInclusive - cursor + 1L
        val remainingInChunk = (currentChunkEnd - cursor + 1L).coerceAtLeast(1L)
        val maxRead = minOf(len.toLong(), remainingInRequest, remainingInChunk).toInt()

        val n =
          try {
            stream.read(b, off, maxRead)
          } catch (ioe: IOException) {
            closeCurrentChunk()
            if (closed || attempts >= MAX_CHUNK_RETRIES) throw ioe
            attempts++
            continue
          }

        if (n > 0) {
          cursor += n
          if (cursor > currentChunkEnd) {
            closeCurrentChunk()
          }
          return n
        }

        // Upstream reached EOF before currentChunkEnd or finished cleanly for this chunk.
        val finishedChunk = cursor > currentChunkEnd
        closeCurrentChunk()
        if (!finishedChunk) {
          if (attempts >= MAX_CHUNK_RETRIES) {
            throw IOException("Upstream ended early at offset $cursor (expected up to $currentChunkEnd)")
          }
          attempts++
        } else {
          attempts = 0
        }
      }
      return -1
    }

    private fun openChunkWithRetry(): InputStream {
      var lastError: IOException? = null
      for (attempt in 0..MAX_CHUNK_RETRIES) {
        if (closed) throw IOException("Stream closed")
        val chunkStart = cursor
        val chunkEnd = minOf(chunkStart + CHUNK_SIZE_BYTES - 1L, endInclusive)
        val req =
          newUpstreamRequestBuilder(entry)
            .header("Range", "bytes=$chunkStart-$chunkEnd")
            .get()
            .build()
        try {
          val call = httpClientFor(entry.useAuthCookies).newCall(req)
          currentCall = call
          val resp = call.execute()
          if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            currentCall = null
            val err = IOException("Upstream chunk HTTP $code for bytes=$chunkStart-$chunkEnd")
            // Do not spin retries on terminal 403/404/410 auth/expiry failures beyond one retry.
            if (code == 403 || code == 404 || code == 410 || attempt >= MAX_CHUNK_RETRIES) {
              throw err
            }
            lastError = err
            continue
          }
          currentResponse = resp
          currentChunkEnd = chunkEnd
          return resp.body.byteStream()
        } catch (ioe: IOException) {
          closeCurrentChunk()
          lastError = ioe
          if (attempt >= MAX_CHUNK_RETRIES) throw ioe
        }
      }
      throw lastError ?: IOException("Failed to open upstream chunk at $cursor")
    }

    private fun closeCurrentChunk() {
      currentCall?.let { runCatching { it.cancel() } }
      currentCall = null
      currentStream?.let { runCatching { it.close() } }
      currentStream = null
      currentResponse?.let { runCatching { it.close() } }
      currentResponse = null
    }

    override fun close() {
      closed = true
      closeCurrentChunk()
    }
  }
}
