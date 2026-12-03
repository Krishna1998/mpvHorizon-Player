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
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.video.player.database.dao.DownloadItemDao
import app.video.player.database.entities.DownloadItemEntity
import app.video.player.domain.download.AppDownloadManager
import app.video.player.domain.download.AppDownloadStatus
import app.video.player.domain.download.DownloadLocations
import app.video.player.domain.download.DownloadMetadata
import app.video.player.domain.download.DownloadSources
import app.video.player.network.awaitResponse
import app.video.player.ui.components.AppToast as Toast
import app.video.player.utils.media.PlaybackSubtitleTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads YouTube streams into HorizonPlayer's Downloads library:
 * - Single-stream formats (Audio Only / muxed 360p) delegate directly to [AppDownloadManager].
 * - Separate adaptive video + audio formats download both tracks in 2 MiB chunks and remux them
 *   natively with Android's [MediaMuxer], updating [DownloadItemDao] progress live.
 */
class YouTubeDownloadHelper(
  private val context: Context,
  private val appDownloadManager: AppDownloadManager,
  private val downloadLocations: DownloadLocations,
  private val downloadDao: DownloadItemDao,
  okHttpClient: OkHttpClient,
) {
  companion object {
    private const val TAG = "YouTubeDownloadHelper"
    private const val CHUNK_BYTES = 2L * 1024L * 1024L
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val httpClient = okHttpClient.newBuilder().build()

  fun enqueueDownload(
    video: YouTubeVideoItem,
    quality: YouTubeQualityOption,
    captions: List<YouTubeCaptionTrack>,
  ) {
    if (quality.isHls) {
      showToast("HLS streams cannot be downloaded directly; pick MP4 or Audio quality")
      return
    }
    val dir = downloadLocations.linksDir()
    if (!dir.exists()) dir.mkdirs()
    val safeBaseName = sanitizeFileName("${video.title}_${quality.label}").ifBlank { "youtube_${video.videoId}" }
    val headers =
      quality.userAgent
        ?.takeIf { it.isNotBlank() }
        ?.let { mapOf("User-Agent" to it) }
        .orEmpty()
    val subtitles =
      captions.take(3).map { cap ->
        PlaybackSubtitleTrack(
          url = cap.url,
          label = cap.label,
          languageCode = cap.languageCode,
        )
      }
    val canonicalUrl = "https://www.youtube.com/watch?v=${video.videoId}"

    if (quality.audioUrl.isNullOrBlank()) {
      val ext =
        when {
          quality.isAudioOnly && quality.mimeType?.contains("webm") == true -> "webm"
          quality.isAudioOnly -> "m4a"
          quality.mimeType?.contains("webm") == true -> "webm"
          else -> "mp4"
        }
      appDownloadManager.enqueueVideo(
        url = quality.videoUrl,
        directory = dir,
        fileName = "$safeBaseName.$ext",
        meta =
          DownloadMetadata(
            source = DownloadSources.LINK,
            title = video.title,
            posterUrl = video.thumbnailUrl,
            sourceUrl = canonicalUrl,
            isAudio = quality.isAudioOnly,
          ),
        headers = headers,
        subtitles = if (quality.isAudioOnly) emptyList() else subtitles,
      )
      showToast("Queued download (${quality.label})")
      return
    }

    val isWebmPair =
      quality.mimeType?.contains("webm", ignoreCase = true) == true &&
        quality.audioMimeType?.contains("webm", ignoreCase = true) == true
    val ext = if (isWebmPair) "webm" else "mp4"
    val targetFile = uniqueTargetFile(dir, safeBaseName, ext)

    scope.launch {
      val rowId =
        downloadDao.insert(
          DownloadItemEntity(
            url = canonicalUrl,
            dirPath = dir.absolutePath,
            fileName = targetFile.name,
            status = AppDownloadStatus.RUNNING.name,
            source = DownloadSources.LINK,
            title = video.title,
            posterUrl = video.thumbnailUrl,
            sourceUrl = canonicalUrl,
            timeQueued = System.currentTimeMillis(),
          ),
        )
      showToast("Downloading ${quality.label}...")
      val tmpVideo = File(context.cacheDir, "yt_dl_v_${video.videoId}_${System.nanoTime()}.part")
      val tmpAudio = File(context.cacheDir, "yt_dl_a_${video.videoId}_${System.nanoTime()}.part")
      try {
        val videoLen = AtomicLong(quality.videoContentLength.coerceAtLeast(0L))
        val audioLen = AtomicLong(quality.audioContentLength.coerceAtLeast(0L))
        val downloadedBytes = AtomicLong(0L)
        var lastReportedPct = -1

        fun reportProgress() {
          val total = videoLen.get() + audioLen.get()
          val done = downloadedBytes.get()
          val pct = if (total > 0L) ((done * 95L) / total).toInt().coerceIn(0, 95) else 0
          if (pct != lastReportedPct) {
            lastReportedPct = pct
            scope.launch {
              downloadDao.findById(rowId)?.let { cur ->
                downloadDao.update(
                  cur.copy(
                    totalBytes = total,
                    progress = pct,
                  ),
                )
              }
            }
          }
        }

        coroutineScope {
          val vJob =
            async {
              downloadChunkedToFile(
                url = quality.videoUrl,
                dest = tmpVideo,
                userAgent = quality.userAgent,
                knownLength = quality.videoContentLength,
                onTotalResolved = { videoLen.set(it) },
                onBytesWritten = { delta ->
                  downloadedBytes.addAndGet(delta)
                  reportProgress()
                },
              )
            }
          val aJob =
            async {
              downloadChunkedToFile(
                url = quality.audioUrl!!,
                dest = tmpAudio,
                userAgent = quality.userAgent,
                knownLength = quality.audioContentLength,
                onTotalResolved = { audioLen.set(it) },
                onBytesWritten = { delta ->
                  downloadedBytes.addAndGet(delta)
                  reportProgress()
                },
              )
            }
          vJob.await()
          aJob.await()
        }

        val outputFormat =
          if (isWebmPair) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        muxVideoAndAudio(tmpVideo, tmpAudio, targetFile, outputFormat)
        captions.firstOrNull()?.let { firstSub ->
          writeSidecarSubtitle(firstSub, targetFile, quality.userAgent)
        }

        val finalSize = targetFile.length()
        downloadDao.findById(rowId)?.let { cur ->
          downloadDao.update(
            cur.copy(
              status = AppDownloadStatus.SUCCESS.name,
              progress = 100,
              totalBytes = finalSize,
            ),
          )
        }
        showToast("Saved ${targetFile.name} to Downloads")
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.e(TAG, "Muxed YouTube download failed", e)
        runCatching { targetFile.delete() }
        downloadDao.findById(rowId)?.let { cur ->
          downloadDao.update(
            cur.copy(
              status = AppDownloadStatus.FAILED.name,
              failureReason = e.message ?: "Download failed",
            ),
          )
        }
        showToast("Download failed: ${e.message ?: "Error"}")
      } finally {
        runCatching { tmpVideo.delete() }
        runCatching { tmpAudio.delete() }
      }
    }
  }

  private suspend fun downloadChunkedToFile(
    url: String,
    dest: File,
    userAgent: String?,
    knownLength: Long,
    onTotalResolved: (Long) -> Unit,
    onBytesWritten: (Long) -> Unit,
  ) {
    var totalLen = knownLength
    val buf = ByteArray(16 * 1024)
    FileOutputStream(dest).use { out ->
      var offset = 0L
      while (true) {
        val reqBuilder = Request.Builder().url(url).get()
        if (!userAgent.isNullOrBlank()) reqBuilder.header("User-Agent", userAgent)
        val end = if (totalLen > 0L) minOf(offset + CHUNK_BYTES - 1L, totalLen - 1L) else offset + CHUNK_BYTES - 1L
        reqBuilder.header("Range", "bytes=$offset-$end")
        var receivedThisChunk = 0L
        httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
          if (!resp.isSuccessful) {
            error("HTTP ${resp.code} while downloading stream")
          }
          if (totalLen <= 0L) {
            val crTotal =
              resp.header("Content-Range")
                ?.substringAfterLast('/', "")
                ?.trim()
                ?.toLongOrNull()
                ?: resp.header("Content-Length")?.toLongOrNull()
                ?: -1L
            if (crTotal > 0L) {
              totalLen = crTotal
              onTotalResolved(crTotal)
            }
          }
          val input = resp.body.byteStream()
          while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
            receivedThisChunk += n
            onBytesWritten(n.toLong())
          }
        }
        offset += receivedThisChunk
        if (receivedThisChunk == 0L || (totalLen > 0L && offset >= totalLen) || receivedThisChunk < CHUNK_BYTES) {
          break
        }
      }
    }
  }

  private fun muxVideoAndAudio(
    videoFile: File,
    audioFile: File,
    outFile: File,
    outputFormat: Int,
  ) {
    val vExtractor = MediaExtractor()
    val aExtractor = MediaExtractor()
    val muxer = MediaMuxer(outFile.absolutePath, outputFormat)
    try {
      vExtractor.setDataSource(videoFile.absolutePath)
      aExtractor.setDataSource(audioFile.absolutePath)

      val vTrackSrc = selectTrackByPrefix(vExtractor, "video/") ?: error("No video track in download")
      val aTrackSrc = selectTrackByPrefix(aExtractor, "audio/") ?: error("No audio track in download")
      vExtractor.selectTrack(vTrackSrc)
      aExtractor.selectTrack(aTrackSrc)

      val vFormat = vExtractor.getTrackFormat(vTrackSrc)
      val aFormat = aExtractor.getTrackFormat(aTrackSrc)
      val vTrackOut = muxer.addTrack(vFormat)
      val aTrackOut = muxer.addTrack(aFormat)

      muxer.start()
      copyExtractorTrack(vExtractor, muxer, vTrackOut, vFormat)
      copyExtractorTrack(aExtractor, muxer, aTrackOut, aFormat)
      muxer.stop()
    } finally {
      runCatching { muxer.release() }
      runCatching { vExtractor.release() }
      runCatching { aExtractor.release() }
    }
  }

  private fun selectTrackByPrefix(
    extractor: MediaExtractor,
    mimePrefix: String,
  ): Int? {
    for (i in 0 until extractor.trackCount) {
      val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
      if (mime.startsWith(mimePrefix, ignoreCase = true)) return i
    }
    return null
  }

  private fun copyExtractorTrack(
    extractor: MediaExtractor,
    muxer: MediaMuxer,
    muxerTrackIndex: Int,
    format: MediaFormat,
  ) {
    val maxInput =
      if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
        format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(256 * 1024)
      } else {
        1024 * 1024
      }
    val buffer = ByteBuffer.allocateDirect(maxInput)
    val bufferInfo = MediaCodec.BufferInfo()
    while (true) {
      buffer.clear()
      val sampleSize = extractor.readSampleData(buffer, 0)
      if (sampleSize < 0) break
      bufferInfo.offset = 0
      bufferInfo.size = sampleSize
      bufferInfo.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
      bufferInfo.flags = extractor.sampleFlags
      muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
      extractor.advance()
    }
  }

  private suspend fun writeSidecarSubtitle(
    track: YouTubeCaptionTrack,
    videoFile: File,
    userAgent: String?,
  ) {
    runCatching {
      val reqBuilder = Request.Builder().url(track.url).get()
      if (!userAgent.isNullOrBlank()) reqBuilder.header("User-Agent", userAgent)
      httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
        if (!resp.isSuccessful) return@use
        val vttText = resp.body.string()
        if (vttText.isBlank()) return@use
        val base = videoFile.nameWithoutExtension
        val lang = track.languageCode.ifBlank { "en" }
        File(videoFile.parentFile, "$base.$lang.vtt").writeText(vttText)
      }
    }
  }

  private fun uniqueTargetFile(
    dir: File,
    baseName: String,
    ext: String,
  ): File {
    var candidate = File(dir, "$baseName.$ext")
    var idx = 1
    while (candidate.exists()) {
      candidate = File(dir, "${baseName}_$idx.$ext")
      idx++
    }
    return candidate
  }

  private fun sanitizeFileName(raw: String): String =
    raw
      .replace(Regex("""[\\/:*?"<>|\r\n]"""), "_")
      .trim()
      .take(80)

  private fun showToast(message: String) {
    mainHandler.post {
      Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
  }
}
