/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import app.video.player.database.dao.DownloadItemDao
import app.video.player.database.entities.DownloadItemEntity
import app.video.player.domain.download.AppDownloadManager
import app.video.player.domain.download.AppDownloadStatus
import app.video.player.domain.download.DownloadLocations
import app.video.player.domain.download.DownloadSources
import app.video.player.network.awaitResponse
import app.video.player.ui.components.AppToast as Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads YouTube streams directly into public shared device storage (`Download/HorizonPlayer/YouTube`
 * or the user's configured custom Downloads location), using bounded 2 MiB CDN range chunks for every
 * format so YouTube's googlevideo CDN never rejects requests with HTTP 403.
 */
class YouTubeDownloadHelper(
  private val context: Context,
  @Suppress("UNUSED_PARAMETER") private val appDownloadManager: AppDownloadManager,
  private val downloadLocations: DownloadLocations,
  private val downloadDao: DownloadItemDao,
  okHttpClient: OkHttpClient,
) {
  companion object {
    private const val TAG = "YouTubeDownloadHelper"
    private const val CHUNK_BYTES = 2L * 1024L * 1024L
    private const val PUBLIC_SUBDIR = "HorizonPlayer/YouTube"
    private const val CHANNEL_ID = "direct_downloads"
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
    val publicDir = resolvePublicOutputDir()
    val safeBaseName = sanitizeFileName("${video.title}_${quality.label}").ifBlank { "youtube_${video.videoId}" }
    val isSingleStream = quality.audioUrl.isNullOrBlank()
    val isWebmPair =
      !isSingleStream &&
        quality.mimeType?.contains("webm", ignoreCase = true) == true &&
        quality.audioMimeType?.contains("webm", ignoreCase = true) == true
    val ext =
      when {
        quality.isAudioOnly && quality.mimeType?.contains("webm", ignoreCase = true) == true -> "webm"
        quality.isAudioOnly -> "m4a"
        !isSingleStream -> if (isWebmPair) "webm" else "mp4"
        quality.mimeType?.contains("webm", ignoreCase = true) == true -> "webm"
        else -> "mp4"
      }
    val targetFile = uniqueTargetFile(publicDir, safeBaseName, ext)
    val canonicalUrl = "https://www.youtube.com/watch?v=${video.videoId}"

    scope.launch {
      val dbMutex = Mutex()
      val rowId =
        downloadDao.insert(
          DownloadItemEntity(
            url = canonicalUrl,
            dirPath = publicDir.absolutePath,
            fileName = targetFile.name,
            status = AppDownloadStatus.RUNNING.name,
            source = DownloadSources.LINK,
            title = video.title,
            posterUrl = video.thumbnailUrl,
            sourceUrl = canonicalUrl,
            isAudio = quality.isAudioOnly,
            timeQueued = System.currentTimeMillis(),
          ),
        )
      showToast("Downloading ${quality.label} to Download/$PUBLIC_SUBDIR...")

      val stamp = System.nanoTime()
      val tmpVideo = File(context.cacheDir, "yt_dl_v_${video.videoId}_$stamp.part")
      val tmpAudio = File(context.cacheDir, "yt_dl_a_${video.videoId}_$stamp.part")
      val tmpMuxed = File(context.cacheDir, "yt_dl_m_${video.videoId}_$stamp.$ext")
      try {
        val videoLen = AtomicLong(quality.videoContentLength.coerceAtLeast(0L))
        val audioLen = AtomicLong(if (isSingleStream) 0L else quality.audioContentLength.coerceAtLeast(0L))
        val downloadedBytes = AtomicLong(0L)
        var lastReportedPct = -1

        suspend fun updateRow(transform: (DownloadItemEntity) -> DownloadItemEntity) {
          dbMutex.withLock {
            downloadDao.findById(rowId)?.let { cur ->
              downloadDao.update(transform(cur))
            }
          }
        }

        val notifId = 0x6200 + (rowId and 0x0FFF).toInt()
        updateProgressNotification(notifId, video.title, 0, ongoing = true)

        fun reportProgress() {
          val total = videoLen.get() + audioLen.get()
          val done = downloadedBytes.get()
          val cap = if (isSingleStream) 99 else 95
          val pct = if (total > 0L) ((done * cap.toLong()) / total).toInt().coerceIn(0, cap) else 0
          if (pct != lastReportedPct) {
            lastReportedPct = pct
            updateProgressNotification(notifId, video.title, pct, ongoing = true)
            scope.launch {
              updateRow { cur ->
                if (cur.status == AppDownloadStatus.SUCCESS.name || cur.status == AppDownloadStatus.FAILED.name) {
                  cur
                } else {
                  cur.copy(totalBytes = total, progress = pct)
                }
              }
            }
          }
        }

        if (isSingleStream) {
          downloadChunkedToFile(
            url = quality.videoUrl,
            dest = tmpMuxed,
            userAgent = quality.userAgent,
            knownLength = quality.videoContentLength,
            onTotalResolved = { videoLen.set(it) },
            onBytesWritten = { delta ->
              downloadedBytes.addAndGet(delta)
              reportProgress()
            },
          )
        } else {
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
          muxVideoAndAudio(tmpVideo, tmpAudio, tmpMuxed, outputFormat)
        }

        val mimeType =
          when (ext) {
            "webm" -> if (quality.isAudioOnly) "audio/webm" else "video/webm"
            "m4a" -> "audio/mp4"
            else -> "video/mp4"
          }
        val finalSize = tmpMuxed.length()
        val savedLocation = publishToPublicStorage(tmpMuxed, targetFile, mimeType)

        if (!quality.isAudioOnly) {
          captions.firstOrNull()?.let { firstSub ->
            if (savedLocation.startsWith("/")) {
              writeSidecarSubtitle(firstSub, File(savedLocation), quality.userAgent)
            }
          }
        }

        updateRow { cur ->
          cur.copy(
            status = AppDownloadStatus.SUCCESS.name,
            progress = 100,
            totalBytes = finalSize,
            dirPath = if (savedLocation.startsWith("/")) File(savedLocation).parent ?: publicDir.absolutePath else publicDir.absolutePath,
            fileName = targetFile.name,
            stagingPath = savedLocation.takeIf { it.startsWith("content://") },
            failureReason = null,
          )
        }
        updateProgressNotification(notifId, video.title, 100, ongoing = false, summary = "Saved to Download/$PUBLIC_SUBDIR")
        showToast("Saved ${targetFile.name} to Download/$PUBLIC_SUBDIR")
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (e: Exception) {
        Log.e(TAG, "YouTube download failed", e)
        runCatching { targetFile.delete() }
        dbMutex.withLock {
          downloadDao.findById(rowId)?.let { cur ->
            downloadDao.update(
              cur.copy(
                status = AppDownloadStatus.FAILED.name,
                failureReason = e.message ?: "Download failed",
              ),
            )
          }
        }
        val notifId = 0x6200 + (rowId and 0x0FFF).toInt()
        updateProgressNotification(notifId, video.title, 0, ongoing = false, summary = e.message ?: "Download failed")
        showToast("Download failed: ${e.message ?: "Error"}")
      } finally {
        runCatching { tmpVideo.delete() }
        runCatching { tmpAudio.delete() }
        runCatching { tmpMuxed.delete() }
      }
    }
  }

  private fun resolvePublicOutputDir(): File {
    val configured =
      if (downloadLocations.isUsingCustomLocation()) {
        File(downloadLocations.root(), "YouTube")
      } else {
        null
      }
    val publicDownloads =
      File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        PUBLIC_SUBDIR,
      )
    val dir = configured ?: publicDownloads
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  private fun publishToPublicStorage(
    stagedFile: File,
    targetFile: File,
    mimeType: String,
  ): String {
    val parent = targetFile.parentFile
    if (parent != null && (parent.exists() || parent.mkdirs()) && parent.canWrite()) {
      FileInputStream(stagedFile).use { input ->
        FileOutputStream(targetFile).use { out ->
          input.copyTo(out)
        }
      }
      MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
      return targetFile.absolutePath
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Downloads.DISPLAY_NAME, targetFile.name)
          put(MediaStore.Downloads.MIME_TYPE, mimeType)
          put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_SUBDIR")
          put(MediaStore.Downloads.IS_PENDING, 1)
        }
      val resolver = context.contentResolver
      val uri =
        resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
          ?: error("Could not create file in Download/$PUBLIC_SUBDIR")
      try {
        resolver.openOutputStream(uri)?.use { out ->
          FileInputStream(stagedFile).use { input ->
            input.copyTo(out)
          }
        } ?: error("Failed to open MediaStore output stream")
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri.toString()
      } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw e
      }
    }

    error("Storage permission needed to save to Download/$PUBLIC_SUBDIR")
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
              (resp.header("Content-Range")
                ?.substringAfterLast('/', "")
                ?.trim()
                ?.toLongOrNull()
                ?: if (resp.code == 200) resp.header("Content-Length")?.toLongOrNull() else null)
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

  private fun updateProgressNotification(
    notifId: Int,
    title: String,
    progress: Int,
    ongoing: Boolean,
    summary: String? = null,
  ) {
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
        manager.createNotificationChannel(
          NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
      }
      val builder =
        NotificationCompat
          .Builder(context, CHANNEL_ID)
          .setSmallIcon(if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
          .setContentTitle(title)
          .setContentText(summary ?: if (progress > 0) "Downloading $progress%" else "Preparing download...")
          .setOnlyAlertOnce(true)
          .setOngoing(ongoing)
          .setAutoCancel(!ongoing)
      if (ongoing) {
        builder.setProgress(100, progress, progress <= 0)
      }
      manager.notify(notifId, builder.build())
    }
  }
}
