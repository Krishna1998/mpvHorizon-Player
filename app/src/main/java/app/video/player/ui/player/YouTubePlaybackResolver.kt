/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.ui.player

import android.content.Context
import android.net.Uri
import android.util.Log
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeQualityPicker
import app.video.player.data.youtube.YouTubeRepository
import app.video.player.data.youtube.YouTubeStreamProxy
import app.video.player.data.youtube.YouTubeTabStore
import app.video.player.utils.media.HttpUtils
import kotlinx.coroutines.delay
import org.koin.core.context.GlobalContext

internal sealed interface YouTubePlaybackResolveResult {
  data class Resolved(val item: PlaybackItem) : YouTubePlaybackResolveResult

  data class Unavailable(val reason: String) : YouTubePlaybackResolveResult
}

/**
 * Shared YouTube queue-item resolver for both foreground [PlayerActivity] and detached
 * [MediaPlaybackService] / MiniPlayer playback.
 */
internal object YouTubePlaybackResolver {
  private const val TAG = "YouTubePlaybackResolver"
  private const val STREAM_RESOLVE_RETRY_DELAY_MS = 350L

  fun isYouTubeItem(item: PlaybackItem): Boolean =
    item.stableId.startsWith("youtube:") || HttpUtils.isYouTubeUrl(item.originalUri)

  fun needsResolution(item: PlaybackItem): Boolean {
    if (!isYouTubeItem(item)) return false
    if (item.playableUri == item.originalUri || HttpUtils.isYouTubeUrl(item.playableUri)) return true
    return isCachedQualityMismatched(item)
  }

  private fun isCachedQualityMismatched(item: PlaybackItem): Boolean {
    if (item.youtubeQualities.isEmpty()) return false
    val audioQuality = item.youtubeQualities.firstOrNull { it.isAudioOnly }
    val hasVideoQuality = item.youtubeQualities.any { !it.isAudioOnly }
    val usingAudioStream =
      item.mimeType?.startsWith("audio/", ignoreCase = true) == true ||
        (audioQuality != null && item.selectedYoutubeQualityLabel == audioQuality.label)
    return if (item.preferAudioMode) {
      audioQuality != null && !usingAudioStream
    } else {
      hasVideoQuality && usingAudioStream
    }
  }

  fun pickPreferredVideoQuality(
    context: Context,
    qualities: List<YouTubeQualityOption>,
    preferredHeight: Int,
  ): YouTubeQualityOption? {
    val videoHeight = if (preferredHeight == 0) 720 else preferredHeight
    return YouTubeQualityPicker
      .pickPreferredQuality(context, qualities, videoHeight)
      ?.takeUnless { it.isAudioOnly }
      ?: qualities.firstOrNull { !it.isAudioOnly }
  }

  fun pickPreferredVideoQualityLabel(
    context: Context,
    qualities: List<YouTubeQualityOption>,
    preferredHeight: Int,
  ): String? = pickPreferredVideoQuality(context, qualities, preferredHeight)?.label

  suspend fun resolveQueueItemIfNeeded(
    context: Context,
    item: PlaybackItem,
    forceRefresh: Boolean = false,
  ): YouTubePlaybackResolveResult {
    if (!isYouTubeItem(item)) return YouTubePlaybackResolveResult.Resolved(item)

    val koin = GlobalContext.get()
    val repository = koin.get<YouTubeRepository>()
    val streamProxy = koin.get<YouTubeStreamProxy>()
    val tabStore = koin.get<YouTubeTabStore>()
    val preferredHeight = if (item.preferAudioMode) 0 else tabStore.config.value.preferredQualityHeight

    // Re-use already fetched qualities when only switching Audio <-> Video mode on a cached item.
    if (!forceRefresh && item.youtubeQualities.isNotEmpty() &&
      item.playableUri != item.originalUri && !HttpUtils.isYouTubeUrl(item.playableUri)
    ) {
      if (!isCachedQualityMismatched(item)) {
        return YouTubePlaybackResolveResult.Resolved(enrichMetadataIfMissing(item))
      }
      val targetQuality =
        if (item.preferAudioMode) {
          item.youtubeQualities.firstOrNull { it.isAudioOnly } ?: item.youtubeQualities.firstOrNull()
        } else {
          item.youtubeQualities.firstOrNull { !it.isAudioOnly && it.label == item.preferredYoutubeVideoQualityLabel }
            ?: pickPreferredVideoQuality(context, item.youtubeQualities, tabStore.config.value.preferredQualityHeight)
        }
      if (targetQuality != null) {
        val proxyUrls = streamProxy.registerQualityUrls(targetQuality)
        val isAudio = item.preferAudioMode || targetQuality.isAudioOnly
        val updated =
          item.copy(
            playableUri = proxyUrls.playableUri,
            externalAudioUrl = proxyUrls.externalAudioUrl,
            headers = item.headers + proxyUrls.headers,
            mimeType = if (isAudio) "audio/*" else "video/*",
            selectedYoutubeQualityLabel = targetQuality.label,
            preferredYoutubeVideoQualityLabel =
              if (targetQuality.isAudioOnly) {
                item.preferredYoutubeVideoQualityLabel
                  ?: pickPreferredVideoQualityLabel(
                    context,
                    item.youtubeQualities,
                    tabStore.config.value.preferredQualityHeight,
                  )
              } else {
                targetQuality.label
              },
            preferAudioMode = item.preferAudioMode || targetQuality.isAudioOnly,
          )
        return YouTubePlaybackResolveResult.Resolved(enrichMetadataIfMissing(updated))
      }
    }

    if (!forceRefresh && item.playableUri != item.originalUri && !HttpUtils.isYouTubeUrl(item.playableUri)) {
      return YouTubePlaybackResolveResult.Resolved(enrichMetadataIfMissing(item))
    }

    val videoId =
      item.stableId.removePrefix("youtube:").takeIf { item.stableId.startsWith("youtube:") && it.isNotBlank() }
        ?: HttpUtils.extractYouTubeVideoId(Uri.parse(item.originalUri))
    if (videoId.isNullOrBlank()) {
      return YouTubePlaybackResolveResult.Unavailable("Invalid YouTube video ID")
    }

    var resolvedStream = repository.resolveStream(videoId, forceRefresh = forceRefresh).getOrNull()
    if (resolvedStream == null) {
      delay(STREAM_RESOLVE_RETRY_DELAY_MS)
      resolvedStream = repository.resolveStream(videoId, forceRefresh = forceRefresh).getOrNull()
    }
    if (resolvedStream == null) {
      Log.w(TAG, "Failed to resolve YouTube stream for $videoId")
      return YouTubePlaybackResolveResult.Unavailable("Could not resolve YouTube stream for $videoId")
    }

    val chosenQuality =
      YouTubeQualityPicker.pickPreferredQuality(context, resolvedStream.qualities, preferredHeight)
        ?: return YouTubePlaybackResolveResult.Unavailable("No playable streams for $videoId")

    val proxyUrls = streamProxy.registerQualityUrls(chosenQuality)
    tabStore.recordWatch(resolvedStream.video)

    val isAudio = item.preferAudioMode || chosenQuality.isAudioOnly
    val videoQualityLabel =
      if (chosenQuality.isAudioOnly) {
        item.preferredYoutubeVideoQualityLabel
          ?: pickPreferredVideoQualityLabel(
            context,
            resolvedStream.qualities,
            tabStore.config.value.preferredQualityHeight,
          )
      } else {
        chosenQuality.label
      }

        val resolvedDuration = resolvedStream.video.durationSeconds.takeIf { it > 0 } ?: item.durationSeconds
        val mergedDescription = resolvedStream.description.ifBlank { item.youtubeDescription }
        val mergedChapters =
          resolvedStream.chapters
            .ifEmpty { item.youtubeChapters }
            .ifEmpty {
              app.video.player.data.youtube.YouTubeChapterParser.parse(
                description = mergedDescription,
                durationSeconds = resolvedDuration ?: 0,
              )
            }
    val resolvedItem =
      item.copy(
        playableUri = proxyUrls.playableUri,
        externalAudioUrl = proxyUrls.externalAudioUrl,
        headers = item.headers + proxyUrls.headers,
        title = resolvedStream.video.title.ifBlank { item.title.orEmpty() },
        artist = resolvedStream.video.channelName.ifBlank { item.artist.orEmpty() },
        mimeType = if (isAudio) "audio/*" else "video/*",
        artworkUri = resolvedStream.video.thumbnailUrl.ifBlank { item.artworkUri.orEmpty() },
        durationSeconds = resolvedDuration,
        youtubeQualities = resolvedStream.qualities,
        selectedYoutubeQualityLabel = chosenQuality.label,
        youtubeCaptions = resolvedStream.captions,
        youtubeDescription = mergedDescription,
        youtubeChapters = mergedChapters,
        preferAudioMode = item.preferAudioMode || chosenQuality.isAudioOnly,
        preferredYoutubeVideoQualityLabel = videoQualityLabel,
      )
    return YouTubePlaybackResolveResult.Resolved(enrichMetadataIfMissing(resolvedItem))
  }

  suspend fun prefetchUpcomingQueueItems(maxAhead: Int = 2) {
    val queueState = PlaybackSession.queue.value
    if (queueState.items.size <= 1 || maxAhead <= 0) return
    val repository = runCatching { GlobalContext.get().get<YouTubeRepository>() }.getOrNull() ?: return
    val expectedCurrentId = queueState.currentItem?.queueEntryId

    var cursor = queueState
    val candidateIds = mutableListOf<String>()
    repeat(maxAhead) {
      cursor = PlaybackQueueReducer.next(cursor) ?: return@repeat
      val item = cursor.currentItem ?: return@repeat
      if (isYouTubeItem(item)) {
        val vid =
          item.stableId.takeIf { it.startsWith("youtube:") }?.removePrefix("youtube:")
            ?: HttpUtils.extractYouTubeVideoId(Uri.parse(item.originalUri))
        if (!vid.isNullOrBlank() && vid !in candidateIds) {
          candidateIds.add(vid)
        }
      }
    }

    candidateIds.forEach { videoId ->
      if (PlaybackSession.queue.value.currentItem?.queueEntryId != expectedCurrentId) return
      runCatching { repository.resolveStream(videoId, forceRefresh = false) }
    }
  }

  private suspend fun enrichMetadataIfMissing(item: PlaybackItem): PlaybackItem {
    if (!HttpUtils.isYouTubeUrl(item.originalUri)) return item
    val needsMetadata =
      HttpUtils.isLikelyJunkTitle(item.title) ||
        item.artist.isNullOrBlank() ||
        item.artworkUri.isNullOrBlank()
    if (!needsMetadata) return item
    val metadata = HttpUtils.fetchYouTubeMetadata(item.originalUri) ?: return item
    return item.copy(
      title = if (HttpUtils.isLikelyJunkTitle(item.title)) metadata.title else item.title,
      artist = item.artist?.takeIf { it.isNotBlank() } ?: metadata.author,
      artworkUri = item.artworkUri?.takeIf { it.isNotBlank() } ?: metadata.thumbnailUrl,
    )
  }
}
