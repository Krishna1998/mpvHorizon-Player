/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.ui.player.controls

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.video.player.data.youtube.YouTubeCaptionTrack
import app.video.player.data.youtube.YouTubeDownloadHelper
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeRepository
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.player.DeclaredPlaybackMediaKind
import app.video.player.ui.player.PlaybackItem
import app.video.player.ui.player.YouTubePlaybackResolver
import app.video.player.ui.player.effectiveMediaKind
import app.video.player.utils.media.HttpUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal val LocalYouTubePlayerDownloadController =
  staticCompositionLocalOf<YouTubePlayerDownloadController?> { null }

internal fun sharePlaybackItem(
  context: Context,
  item: PlaybackItem?,
  fallbackUri: String? = null,
  fallbackTitle: String? = null,
) {
  val rawSource =
    item?.originalUri?.takeIf { it.isNotBlank() }
      ?: fallbackUri?.takeIf { it.isNotBlank() }
      ?: item?.playableUri?.takeIf { it.isNotBlank() }
      ?: return
  val title =
    item?.title?.takeIf { it.isNotBlank() }
      ?: fallbackTitle?.takeIf { it.isNotBlank() }
      ?: "HorizonPlayer Media"
  val artist = item?.artist?.takeIf { it.isNotBlank() }

  val isYt =
    (item != null && YouTubePlaybackResolver.isYouTubeItem(item)) || HttpUtils.isYouTubeUrl(rawSource)

  val sendIntent =
    if (isYt) {
      val videoId =
        item?.stableId?.removePrefix("youtube:")?.takeIf { item.stableId.startsWith("youtube:") && it.isNotBlank() }
          ?: HttpUtils.extractYouTubeVideoId(Uri.parse(rawSource))
      val ytUrl = if (!videoId.isNullOrBlank()) "https://www.youtube.com/watch?v=$videoId" else rawSource
      val shareText =
        buildString {
          append(title)
          if (!artist.isNullOrBlank()) append(" - ").append(artist)
          append('\n').append(ytUrl)
        }
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, shareText)
      }
    } else if (rawSource.startsWith("http://", ignoreCase = true) || rawSource.startsWith("https://", ignoreCase = true)) {
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, "$title\n$rawSource")
      }
    } else {
      val parsed = runCatching { Uri.parse(rawSource) }.getOrNull()
      val streamUri =
        when {
          parsed?.scheme.equals("content", ignoreCase = true) -> parsed
          parsed?.scheme.equals("file", ignoreCase = true) -> {
            val f = parsed?.path?.let(::File)
            if (f != null && f.exists()) {
              runCatching { FileProvider.getUriForFile(context, "${context.packageName}.provider", f) }.getOrNull()
            } else {
              null
            }
          }
          else -> {
            val f = File(rawSource)
            if (f.exists()) {
              runCatching { FileProvider.getUriForFile(context, "${context.packageName}.provider", f) }.getOrNull()
            } else {
              null
            }
          }
        }
      val mime =
        item?.mimeType?.takeIf { it.isNotBlank() }
          ?: if (item?.effectiveMediaKind() == DeclaredPlaybackMediaKind.AUDIO) "audio/*" else "video/*"
      if (streamUri != null) {
        Intent(Intent.ACTION_SEND).apply {
          type = mime
          putExtra(Intent.EXTRA_STREAM, streamUri)
          putExtra(Intent.EXTRA_SUBJECT, title)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      } else {
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_SUBJECT, title)
          putExtra(Intent.EXTRA_TEXT, title)
        }
      }
    }

  val chooser =
    Intent.createChooser(sendIntent, "Share $title").apply {
      if (context !is android.app.Activity) {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    }
  runCatching { context.startActivity(chooser) }
    .onFailure { Toast.makeText(context, "Unable to share media", Toast.LENGTH_SHORT).show() }
}

@Stable
internal class YouTubePlayerDownloadController(
  private val scope: CoroutineScope,
  private val repository: YouTubeRepository,
  private val downloadHelper: YouTubeDownloadHelper,
  private val appContext: android.content.Context,
) {
  var isDialogOpen by mutableStateOf(false)
    private set
  var isResolving by mutableStateOf(false)
    private set
  var errorMessage by mutableStateOf<String?>(null)
    private set
  var targetVideo by mutableStateOf<YouTubeVideoItem?>(null)
    private set
  var options by mutableStateOf<List<YouTubeQualityOption>>(emptyList())
    private set
  var captions by mutableStateOf<List<YouTubeCaptionTrack>>(emptyList())
    private set

  private var resolveJob: Job? = null

  fun triggerDownload(item: PlaybackItem?) {
    if (item == null || !YouTubePlaybackResolver.isYouTubeItem(item)) return
    val videoId =
      item.stableId.removePrefix("youtube:").takeIf { item.stableId.startsWith("youtube:") && it.isNotBlank() }
        ?: HttpUtils.extractYouTubeVideoId(Uri.parse(item.originalUri))
        ?: return

    val initialVideo =
      YouTubeVideoItem(
        videoId = videoId,
        title = item.title?.takeIf { it.isNotBlank() } ?: "YouTube $videoId",
        channelName = item.artist?.takeIf { it.isNotBlank() } ?: "YouTube",
        durationSeconds = item.durationSeconds ?: 0,
        thumbnailUrl = item.artworkUri ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
      )
    val preferAudioFirst = item.effectiveMediaKind() == DeclaredPlaybackMediaKind.AUDIO
    val cachedDownloadable = orderDownloadQualities(item.youtubeQualities, preferAudioFirst)

    targetVideo = initialVideo
    captions = item.youtubeCaptions
    errorMessage = null
    isDialogOpen = true

    if (cachedDownloadable.isNotEmpty()) {
      options = cachedDownloadable
      isResolving = false
      return
    }

    options = emptyList()
    isResolving = true
    resolveJob?.cancel()
    resolveJob =
      scope.launch {
        val result =
          withContext(Dispatchers.IO) {
            repository.resolveStream(videoId)
          }
        result
          .onSuccess { resolved ->
            targetVideo = resolved.video.copy(
              title = resolved.video.title.ifBlank { initialVideo.title },
              thumbnailUrl = resolved.video.thumbnailUrl.ifBlank { initialVideo.thumbnailUrl },
            )
            captions = resolved.captions
            val resolvedOptions = orderDownloadQualities(resolved.qualities, preferAudioFirst)
            options = resolvedOptions
            errorMessage =
              if (resolvedOptions.isEmpty()) {
                "No downloadable MP4 or Audio streams found for this video"
              } else {
                null
              }
            isResolving = false
          }.onFailure { err ->
            errorMessage = err.message ?: "Failed to load download options"
            isResolving = false
          }
      }
  }

  fun startDownload(quality: YouTubeQualityOption) {
    val video = targetVideo ?: return
    downloadHelper.enqueueDownload(video, quality, captions)
    Toast.makeText(appContext, "Downloading ${video.title} (${quality.label})", Toast.LENGTH_SHORT).show()
    dismiss()
  }

  fun dismiss() {
    resolveJob?.cancel()
    isDialogOpen = false
    isResolving = false
    errorMessage = null
  }

  private fun orderDownloadQualities(
    raw: List<YouTubeQualityOption>,
    preferAudioFirst: Boolean,
  ): List<YouTubeQualityOption> {
    val downloadable = raw.filter { !it.isHls }
    val audio = downloadable.filter { it.isAudioOnly }
    val video = downloadable.filter { !it.isAudioOnly }
    return if (preferAudioFirst) audio + video else video + audio
  }
}

@Composable
internal fun rememberYouTubePlayerDownloadController(): YouTubePlayerDownloadController {
  val context = LocalContext.current.applicationContext
  val scope = rememberCoroutineScope()
  val repository = koinInject<YouTubeRepository>()
  val downloadHelper = koinInject<YouTubeDownloadHelper>()
  val controller =
    remember(repository, downloadHelper) {
      YouTubePlayerDownloadController(
        scope = scope,
        repository = repository,
        downloadHelper = downloadHelper,
        appContext = context,
      )
    }

  if (controller.isDialogOpen) {
    val video = controller.targetVideo
    AlertDialog(
      onDismissRequest = controller::dismiss,
      title = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(text = "Download", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          if (video != null) {
            Text(
              text = video.title,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      },
      text = {
        when {
          controller.isResolving -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
              Spacer(Modifier.width(10.dp))
              Text("Loading download formats...", style = MaterialTheme.typography.bodyMedium)
            }
          }
          controller.errorMessage != null -> {
            Text(
              text = controller.errorMessage.orEmpty(),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
            )
          }
          else -> {
            LazyColumn(
              modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              items(controller.options) { quality ->
                val totalBytes =
                  quality.videoContentLength.coerceAtLeast(0L) +
                    if (quality.audioUrl != null) quality.audioContentLength.coerceAtLeast(0L) else 0L
                val sizeLabel =
                  if (totalBytes > 0L) Formatter.formatShortFileSize(context, totalBytes) else null
                Surface(
                  shape = RoundedCornerShape(10.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerHigh,
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(10.dp))
                      .clickable { controller.startDownload(quality) },
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Icon(
                      imageVector = if (quality.isAudioOnly) Icons.RoundedFilled.Audiotrack else Icons.RoundedFilled.Download,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = quality.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                      )
                      val fmt =
                        buildList {
                          add(if (quality.isAudioOnly) "Audio" else "Video")
                          if (sizeLabel != null) add(sizeLabel)
                        }.joinToString(" • ")
                      Text(
                        text = fmt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
              }
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = controller::dismiss) {
          Text("Cancel")
        }
      },
    )
  }

  return controller
}
