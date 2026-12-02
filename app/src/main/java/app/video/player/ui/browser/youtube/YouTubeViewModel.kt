/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser.youtube

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.video.player.data.youtube.SponsorBlockRepository
import app.video.player.data.youtube.SponsorBlockSegmentDto
import app.video.player.data.youtube.YouTubeFeedCategory
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeRepository
import app.video.player.data.youtube.YouTubeStreamResult
import app.video.player.data.youtube.YouTubeTabConfig
import app.video.player.data.youtube.YouTubeTabStore
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.ui.player.PlaybackItem
import app.video.player.ui.player.PlayerActivity
import app.video.player.ui.player.PreparedPlaybackLaunchStore
import app.video.player.utils.media.MediaUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

data class YouTubeUiState(
  val selectedCategory: YouTubeFeedCategory = YouTubeFeedCategory.TRENDING,
  val searchQuery: String = "",
  val activeSearchLabel: String = "",
  val videos: List<YouTubeVideoItem> = emptyList(),
  val isLoading: Boolean = false,
  val errorMessage: String? = null,
  val selectedVideo: YouTubeVideoItem? = null,
  val resolvedStream: YouTubeStreamResult? = null,
  val sponsorSegments: List<SponsorBlockSegmentDto> = emptyList(),
  val isResolvingStream: Boolean = false,
  val resolveError: String? = null,
  val showSettingsSheet: Boolean = false,
)

class YouTubeViewModel(
  application: Application,
) : AndroidViewModel(application), KoinComponent {
  private val repository: YouTubeRepository by inject()
  private val sponsorBlockRepository: SponsorBlockRepository by inject()
  private val store: YouTubeTabStore by inject()

  val config: StateFlow<YouTubeTabConfig> = store.config
  val history: StateFlow<List<YouTubeVideoItem>> = store.history
  val saved: StateFlow<List<YouTubeVideoItem>> = store.saved

  private val _uiState = MutableStateFlow(YouTubeUiState())
  val uiState: StateFlow<YouTubeUiState> = _uiState.asStateFlow()

  private var feedJob: Job? = null
  private var streamJob: Job? = null

  init {
    loadCategory(YouTubeFeedCategory.TRENDING)
  }

  fun selectCategory(category: YouTubeFeedCategory) {
    _uiState.update { it.copy(selectedCategory = category, activeSearchLabel = "", errorMessage = null) }
    when (category) {
      YouTubeFeedCategory.HISTORY -> {
        feedJob?.cancel()
        _uiState.update { it.copy(videos = store.history.value, isLoading = false, errorMessage = null) }
      }
      YouTubeFeedCategory.SAVED -> {
        feedJob?.cancel()
        _uiState.update { it.copy(videos = store.saved.value, isLoading = false, errorMessage = null) }
      }
      else -> loadCategory(category)
    }
  }

  fun refreshCurrent() {
    val state = _uiState.value
    if (state.activeSearchLabel.isNotBlank()) {
      search(state.activeSearchLabel)
    } else {
      selectCategory(state.selectedCategory)
    }
  }

  fun updateSearchQuery(query: String) {
    _uiState.update { it.copy(searchQuery = query) }
  }

  fun search(queryOverride: String? = null) {
    val q = (queryOverride ?: _uiState.value.searchQuery).trim()
    if (q.isBlank()) {
      selectCategory(YouTubeFeedCategory.TRENDING)
      return
    }
    feedJob?.cancel()
    _uiState.update { it.copy(isLoading = true, errorMessage = null, activeSearchLabel = q) }
    feedJob =
      viewModelScope.launch {
        repository
          .search(q)
          .onSuccess { items ->
            _uiState.update {
              it.copy(
                videos = items,
                isLoading = false,
                errorMessage = if (items.isEmpty()) "No results found for \"$q\"" else null,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = err.message ?: "Failed to search YouTube",
              )
            }
          }
      }
  }

  private fun loadCategory(category: YouTubeFeedCategory) {
    feedJob?.cancel()
    _uiState.update { it.copy(isLoading = true, errorMessage = null) }
    feedJob =
      viewModelScope.launch {
        repository
          .fetchFeed(category)
          .onSuccess { items ->
            _uiState.update {
              it.copy(
                videos = items,
                isLoading = false,
                errorMessage = if (items.isEmpty()) "No videos available right now" else null,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = err.message ?: "Unable to load YouTube feed",
              )
            }
          }
      }
  }

  fun openVideoSheet(video: YouTubeVideoItem) {
    streamJob?.cancel()
    _uiState.update {
      it.copy(
        selectedVideo = video,
        resolvedStream = null,
        sponsorSegments = emptyList(),
        isResolvingStream = true,
        resolveError = null,
      )
    }
    streamJob =
      viewModelScope.launch {
        val streamResult = repository.resolveStream(video.videoId)
        val sbResult = sponsorBlockRepository.fetchSegments(video.videoId)
        streamResult
          .onSuccess { resolved ->
            _uiState.update {
              it.copy(
                resolvedStream = resolved,
                sponsorSegments = sbResult,
                isResolvingStream = false,
                resolveError = null,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                sponsorSegments = sbResult,
                isResolvingStream = false,
                resolveError = err.message ?: "Failed to extract ad-free stream",
              )
            }
          }
      }
  }

  fun closeVideoSheet() {
    streamJob?.cancel()
    _uiState.update {
      it.copy(
        selectedVideo = null,
        resolvedStream = null,
        sponsorSegments = emptyList(),
        isResolvingStream = false,
        resolveError = null,
      )
    }
  }

  fun playQuickBest(video: YouTubeVideoItem) {
    streamJob?.cancel()
    _uiState.update {
      it.copy(
        selectedVideo = video,
        resolvedStream = null,
        isResolvingStream = true,
        resolveError = null,
      )
    }
    streamJob =
      viewModelScope.launch {
        repository
          .resolveStream(video.videoId)
          .onSuccess { resolved ->
            val preferred = pickPreferredQuality(resolved.qualities, store.config.value.preferredQualityHeight)
            if (preferred != null) {
              closeVideoSheet()
              launchPlayback(resolved.video, preferred)
            } else {
              _uiState.update {
                it.copy(resolvedStream = resolved, isResolvingStream = false, resolveError = "No playable stream found")
              }
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(isResolvingStream = false, resolveError = err.message ?: "Failed to load video stream")
            }
          }
      }
  }

  fun launchPlayback(
    video: YouTubeVideoItem,
    quality: YouTubeQualityOption,
  ) {
    store.recordWatch(video)
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.HISTORY) {
      _uiState.update { it.copy(videos = store.history.value) }
    }

    val app = getApplication<Application>()
    val canonicalYoutubeUrl = "https://www.youtube.com/watch?v=${video.videoId}"
    val headers =
      quality.userAgent
        ?.takeIf { it.isNotBlank() }
        ?.let { mapOf("User-Agent" to it) }
        .orEmpty()

    val item =
      PlaybackItem(
        stableId = "youtube:${video.videoId}",
        originalUri = canonicalYoutubeUrl,
        playableUri = quality.videoUrl,
        title = video.title,
        artist = video.channelName,
        mimeType = if (quality.isAudioOnly) "audio/*" else "video/*",
        headers = headers,
        artworkUri = video.thumbnailUrl,
        durationSeconds = video.durationSeconds.takeIf { it > 0 },
        externalAudioUrl = quality.audioUrl,
      )

    if (quality.isAudioOnly) {
      MediaUtils.playInMiniPlayer(app, listOf(item), startIndex = 0)
      return
    }

    val token = PreparedPlaybackLaunchStore.stage(items = listOf(item), currentIndex = 0, isExplicitQueue = true)
    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(canonicalYoutubeUrl)).apply {
        setClass(app, PlayerActivity::class.java)
        putExtra("internal_launch", true)
        putExtra("launch_source", "youtube_tab")
        putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_QUEUE, true)
        putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, token)
        putExtra("title", video.title)
        putExtra("filename", "${video.title}.mp4")
        putExtra("playlist_index", 0)
        setDataAndType(Uri.parse(canonicalYoutubeUrl), "video/*")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    app.startActivity(intent)
  }

  fun toggleSaved(video: YouTubeVideoItem) {
    store.toggleSaved(video)
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.SAVED) {
      _uiState.update { it.copy(videos = store.saved.value) }
    }
  }

  fun isSaved(videoId: String): Boolean = store.isSaved(videoId)

  fun openSettingsSheet() {
    _uiState.update { it.copy(showSettingsSheet = true) }
  }

  fun closeSettingsSheet() {
    _uiState.update { it.copy(showSettingsSheet = false) }
  }

  fun updateConfig(transform: (YouTubeTabConfig) -> YouTubeTabConfig) {
    store.updateConfig(transform)
  }

  fun clearHistory() {
    store.clearHistory()
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.HISTORY) {
      _uiState.update { it.copy(videos = emptyList()) }
    }
  }

  private fun pickPreferredQuality(
    options: List<YouTubeQualityOption>,
    targetHeight: Int,
  ): YouTubeQualityOption? {
    val videoOptions = options.filterNot { it.isAudioOnly }
    if (videoOptions.isEmpty()) return options.firstOrNull()
    return videoOptions
      .filter { it.height in 1..targetHeight }
      .maxByOrNull { it.height }
      ?: videoOptions.minByOrNull { it.height }
  }
}
