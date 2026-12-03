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
import app.video.player.data.network.proxy.HttpByteRange
import fi.iki.elonen.NanoHTTPD
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response as OkHttpResponse
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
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
    private const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
    private const val PROBE_END_BYTE = 65_535L
    private const val MAX_CHUNK_RETRIES = 2
    private const val STREAM_TTL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_REGISTERED_STREAMS = 64
  }

  private data class RegisteredStream(
    val url: String,
    @Volatile var contentLength: Long,
    val userAgent: String?,
    val mimeType: String,
    val createdAtMs: Long = System.currentTimeMillis(),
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

  private val streams = ConcurrentHashMap<String, RegisteredStream>()

  @Volatile
  private var started = false

  fun registerStream(
    url: String,
    contentLength: Long = -1L,
    userAgent: String? = null,
    mimeType: String? = null,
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
      if (!quality.isHls && quality.videoUrl.startsWith("http", ignoreCase = true) && !quality.videoUrl.startsWith("http://127.0.0.1")) {
        registerStream(
          url = quality.videoUrl,
          contentLength = quality.videoContentLength,
          userAgent = quality.userAgent,
          mimeType = quality.mimeType ?: if (quality.isAudioOnly) "audio/mp4" else "video/mp4",
        )
      } else {
        quality.videoUrl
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
            )
          } else {
            audioUrl
          }
        }
    val headers =
      if (quality.isHls) {
        quality.userAgent
          ?.takeIf { it.isNotBlank() }
          ?.let { mapOf("User-Agent" to it) }
          .orEmpty()
      } else {
        emptyMap()
      }
    return ResolvedYouTubePlaybackUrls(
      playableUri = proxiedVideoUrl,
      externalAudioUrl = proxiedAudioUrl,
      headers = headers,
    )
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
        return serveUnboundedFallback(entry, null, headOnly).apply {
          addHeader("Connection", "close")
        }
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
        client.newCall(req).execute().use { resp ->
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
    val upstream = client.newCall(builder.build()).execute()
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
          val call = client.newCall(req)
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
