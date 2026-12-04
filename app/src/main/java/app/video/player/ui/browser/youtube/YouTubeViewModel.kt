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
import app.video.player.data.youtube.YouTubeAuthHelper
import app.video.player.data.youtube.YouTubeBotCheckRequiredException
import app.video.player.data.youtube.YouTubeChannelContentMode
import app.video.player.data.youtube.YouTubeChannelSubscription
import app.video.player.data.youtube.YouTubeComment
import app.video.player.data.youtube.YouTubeDownloadHelper
import app.video.player.data.youtube.YouTubeFeedCategory
import app.video.player.data.youtube.YouTubePlaylist
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeQualityPicker
import app.video.player.data.youtube.YouTubeRepository
import app.video.player.data.youtube.YouTubeStreamProxy
import app.video.player.data.youtube.YouTubeStreamResult
import app.video.player.data.youtube.YouTubeTabConfig
import app.video.player.data.youtube.YouTubeTabStore
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.data.youtube.YouTubeWatchProgress
import app.video.player.domain.download.AppDownload
import app.video.player.domain.download.AppDownloadManager
import app.video.player.domain.playbackstate.repository.PlaybackStateRepository
import app.video.player.ui.player.PlaybackItem
import app.video.player.ui.player.PlayerActivity
import app.video.player.ui.player.PreparedPlaybackLaunchStore
import app.video.player.utils.media.MediaUtils
import app.video.player.utils.media.PlaybackStateEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

data class YouTubeUiState(
  val selectedCategory: YouTubeFeedCategory = YouTubeFeedCategory.SUBSCRIPTIONS,
  val searchQuery: String = "",
  val activeSearchLabel: String = "",
  val selectedSubscriptionChannelId: String? = null,
  val videos: List<YouTubeVideoItem> = emptyList(),
  val isLoading: Boolean = false,
  val errorMessage: String? = null,
  val selectedVideo: YouTubeVideoItem? = null,
  val resolvedStream: YouTubeStreamResult? = null,
  val sponsorSegments: List<SponsorBlockSegmentDto> = emptyList(),
  val isResolvingStream: Boolean = false,
  val resolveError: String? = null,
  val requiresBotVerification: Boolean = false,
  val hasYouTubeSession: Boolean = false,
  val verifyDialogUrl: String? = null,
  val showSettingsSheet: Boolean = false,
  val statusBanner: String? = null,
  val channelAvatars: Map<String, String> = emptyMap(),
  val channelContinuationToken: String? = null,
  val isLoadingMore: Boolean = false,
  val selectedDescription: String = "",
  val isLoadingDescription: Boolean = false,
  val watchProgress: Map<String, YouTubeWatchProgress> = emptyMap(),
  val comments: List<YouTubeComment> = emptyList(),
  val commentsContinuationToken: String? = null,
  val isLoadingComments: Boolean = false,
  val commentsError: String? = null,
  val relatedVideos: List<YouTubeVideoItem> = emptyList(),
  val selectedPlaylistId: String? = null,
  val isLoadingPlaylist: Boolean = false,
  val channelContentMode: YouTubeChannelContentMode = YouTubeChannelContentMode.VIDEOS,
  val channelPlaylists: List<YouTubePlaylist> = emptyList(),
  val channelPlaylistsContinuationToken: String? = null,
  val activeChannelPlaylist: YouTubePlaylist? = null,
)

class YouTubeViewModel(
  application: Application,
) : AndroidViewModel(application), KoinComponent {
  private val repository: YouTubeRepository by inject()
  private val sponsorBlockRepository: SponsorBlockRepository by inject()
  private val store: YouTubeTabStore by inject()
  private val streamProxy: YouTubeStreamProxy by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val downloadHelper: YouTubeDownloadHelper by inject()
  private val downloadManager: AppDownloadManager by inject()

  val config: StateFlow<YouTubeTabConfig> = store.config
  val history: StateFlow<List<YouTubeVideoItem>> = store.history
  val saved: StateFlow<List<YouTubeVideoItem>> = store.saved
  val subscriptions: StateFlow<List<YouTubeChannelSubscription>> = store.subscriptions
  val customPlaylists: StateFlow<List<YouTubePlaylist>> = store.customPlaylists
  val accountPlaylists: StateFlow<List<YouTubePlaylist>> = store.accountPlaylists
  val playlists: StateFlow<List<YouTubePlaylist>> =
    combine(store.customPlaylists, store.accountPlaylists) { custom, account ->
      custom + account
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
  val youtubeDownloads: StateFlow<List<AppDownload>> =
    downloadManager.downloads
      .map { list ->
        list.filter { item ->
          val url = item.entity.sourceUrl.orEmpty().ifBlank { item.entity.url }
          url.contains("youtube.com", ignoreCase = true) ||
            url.contains("youtu.be", ignoreCase = true) ||
            item.entity.dirPath.endsWith("/HorizonPlayer/YouTube")
        }
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  private val _uiState = MutableStateFlow(YouTubeUiState())
  val uiState: StateFlow<YouTubeUiState> = _uiState.asStateFlow()

  private var feedJob: Job? = null
  private var loadMoreJob: Job? = null
  private var streamJob: Job? = null
  private var commentsJob: Job? = null
  private var avatarJob: Job? = null
  private var accountSyncJob: Job? = null
  private var rawFeedVideos: List<YouTubeVideoItem> = emptyList()

  init {
    repository.regionCode = store.config.value.countryCode
    val persistedAvatars =
      store.subscriptions.value
        .filter { it.avatarUrl.isNotBlank() }
        .associate { it.channelId to it.avatarUrl }
    _uiState.update {
      it.copy(
        hasYouTubeSession = YouTubeAuthHelper.hasAuthenticatedSession(),
        channelAvatars = persistedAvatars,
      )
    }
    viewModelScope.launch {
      var lastShowShorts = store.config.value.showShorts
      var lastCountry = store.config.value.countryCode
      store.config.collect { cfg ->
        if (cfg.countryCode != lastCountry) {
          lastCountry = cfg.countryCode
          repository.regionCode = cfg.countryCode
          val active = _uiState.value
          if (active.activeSearchLabel.isNotBlank() || active.selectedCategory == YouTubeFeedCategory.MUSIC) {
            refreshCurrent()
          }
        }
        if (cfg.showShorts != lastShowShorts) {
          lastShowShorts = cfg.showShorts
          val filtered = filterShorts(rawFeedVideos, cfg.showShorts)
          _uiState.update { state ->
            state.copy(
              videos = filtered,
              errorMessage =
                if (rawFeedVideos.isNotEmpty() && filtered.isEmpty() && !cfg.showShorts) {
                  "No full-length videos found (Shorts are hidden in YouTube Options)"
                } else if (filtered.isNotEmpty()) {
                  null
                } else {
                  state.errorMessage
                },
            )
          }
        }
      }
    }
    loadSubscriptionsFeed()
    resolveMissingAvatars(store.subscriptions.value.map { it.channelId })
    if (YouTubeAuthHelper.hasAuthenticatedSession()) {
      syncAccountSubscriptions(silent = true)
      syncAccountPlaylists(silent = true)
    }
    refreshWatchProgress()
    viewModelScope.launch {
      PlaybackStateEvents.changes.collect { changedId ->
        if (changedId.startsWith("youtube:")) {
          val videoId = changedId.removePrefix("youtube:")
          val entity =
            withContext(Dispatchers.IO) {
              runCatching { playbackStateRepository.getVideoDataByTitle(changedId) }.getOrNull()
            }
          _uiState.update { state ->
            val updated = state.watchProgress.toMutableMap()
            if (entity != null && (entity.lastPosition > 0 || entity.hasBeenWatched)) {
              updated[videoId] =
                YouTubeWatchProgress(
                  positionSeconds = entity.lastPosition.coerceAtLeast(0),
                  durationSeconds = (entity.lastPosition + entity.timeRemaining).coerceAtLeast(entity.lastPosition),
                  isWatched = entity.hasBeenWatched,
                )
            } else {
              updated.remove(videoId)
            }
            state.copy(watchProgress = updated)
          }
        }
      }
    }
  }

  private fun refreshWatchProgress() {
    viewModelScope.launch(Dispatchers.IO) {
      val entities = runCatching { playbackStateRepository.getAllPlaybackStates() }.getOrDefault(emptyList())
      val mapped =
        entities
          .asSequence()
          .filter { it.mediaTitle.startsWith("youtube:") && (it.lastPosition > 0 || it.hasBeenWatched) }
          .associate { entity ->
            val videoId = entity.mediaTitle.removePrefix("youtube:")
            videoId to
              YouTubeWatchProgress(
                positionSeconds = entity.lastPosition.coerceAtLeast(0),
                durationSeconds = (entity.lastPosition + entity.timeRemaining).coerceAtLeast(entity.lastPosition),
                isWatched = entity.hasBeenWatched,
              )
          }
      _uiState.update { it.copy(watchProgress = mapped) }
    }
  }

  private fun resolveMissingAvatars(channelIds: List<String>) {
    val current = _uiState.value.channelAvatars
    val distinct =
      channelIds
        .asSequence()
        .map { it.trim() }
        .filter { it.startsWith("UC") && current[it].isNullOrBlank() }
        .distinct()
        .toList()
    if (distinct.isEmpty()) return
    avatarJob?.cancel()
    avatarJob =
      viewModelScope.launch {
        repository.fetchChannelAvatars(
          channelIds = distinct,
          existingAvatars = _uiState.value.channelAvatars,
          onBatchResolved = { batch ->
            store.updateSubscriptionAvatars(batch)
            _uiState.update { state ->
              state.copy(channelAvatars = state.channelAvatars + batch)
            }
          },
        )
      }
  }

  private fun isVideoShort(video: YouTubeVideoItem): Boolean =
    video.isShort || video.title.contains("#short", ignoreCase = true)

  private fun filterShorts(
    items: List<YouTubeVideoItem>,
    showShorts: Boolean = store.config.value.showShorts,
  ): List<YouTubeVideoItem> = if (showShorts) items else items.filterNot(::isVideoShort)

  fun selectCategory(category: YouTubeFeedCategory) {
    loadMoreJob?.cancel()
    _uiState.update {
      it.copy(
        selectedCategory = category,
        activeSearchLabel = "",
        selectedSubscriptionChannelId = null,
        channelContentMode = YouTubeChannelContentMode.VIDEOS,
        channelPlaylists = emptyList(),
        channelPlaylistsContinuationToken = null,
        activeChannelPlaylist = null,
        selectedPlaylistId = if (category == YouTubeFeedCategory.PLAYLIST) it.selectedPlaylistId else null,
        isLoadingPlaylist = false,
        errorMessage = null,
        channelContinuationToken = null,
        isLoadingMore = false,
      )
    }
    when (category) {
      YouTubeFeedCategory.SUBSCRIPTIONS -> loadSubscriptionsFeed()
      YouTubeFeedCategory.MUSIC -> loadMusicFeed()
      YouTubeFeedCategory.PLAYLIST -> {
        feedJob?.cancel()
        rawFeedVideos = emptyList()
        _uiState.update { it.copy(videos = emptyList(), isLoading = false, errorMessage = null) }
        if (YouTubeAuthHelper.hasAuthenticatedSession() && store.accountPlaylists.value.isEmpty()) {
          syncAccountPlaylists(silent = true)
        }
      }
      YouTubeFeedCategory.SAVED -> {
        feedJob?.cancel()
        rawFeedVideos = store.saved.value
        val filtered = filterShorts(rawFeedVideos)
        _uiState.update {
          it.copy(
            videos = filtered,
            isLoading = false,
            errorMessage =
              if (rawFeedVideos.isNotEmpty() && filtered.isEmpty()) {
                "Only Shorts are saved (Shorts are hidden in YouTube Options)"
              } else {
                null
              },
          )
        }
      }
      YouTubeFeedCategory.HISTORY -> {
        feedJob?.cancel()
        rawFeedVideos = store.history.value
        val filtered = filterShorts(rawFeedVideos)
        _uiState.update {
          it.copy(
            videos = filtered,
            isLoading = false,
            errorMessage =
              if (rawFeedVideos.isNotEmpty() && filtered.isEmpty()) {
                "Only Shorts are in History (Shorts are hidden in YouTube Options)"
              } else {
                null
              },
          )
        }
      }
      YouTubeFeedCategory.DOWNLOAD -> {
        feedJob?.cancel()
        rawFeedVideos = emptyList()
        _uiState.update {
          it.copy(
            videos = emptyList(),
            isLoading = false,
            errorMessage = null,
          )
        }
      }
    }
  }

  fun selectSubscriptionChannelFilter(channelId: String?) {
    if (channelId.isNullOrBlank()) {
      _uiState.update {
        it.copy(
          selectedSubscriptionChannelId = null,
          channelContentMode = YouTubeChannelContentMode.VIDEOS,
          channelPlaylists = emptyList(),
          channelPlaylistsContinuationToken = null,
          activeChannelPlaylist = null,
          errorMessage = null,
        )
      }
      loadSubscriptionsFeed(channelIdOverride = null)
      return
    }
    val mode = _uiState.value.channelContentMode
    _uiState.update {
      it.copy(
        selectedSubscriptionChannelId = channelId,
        channelPlaylists = emptyList(),
        channelPlaylistsContinuationToken = null,
        activeChannelPlaylist = null,
        errorMessage = null,
      )
    }
    if (mode == YouTubeChannelContentMode.PLAYLISTS) {
      loadChannelPlaylists(channelId)
    } else {
      loadSubscriptionsFeed(channelIdOverride = channelId)
    }
  }

  fun setChannelContentMode(mode: YouTubeChannelContentMode) {
    val state = _uiState.value
    val channelId = state.selectedSubscriptionChannelId ?: return
    if (state.channelContentMode == mode && state.activeChannelPlaylist == null) return
    _uiState.update {
      it.copy(
        channelContentMode = mode,
        activeChannelPlaylist = null,
        errorMessage = null,
      )
    }
    if (mode == YouTubeChannelContentMode.PLAYLISTS) {
      if (state.channelPlaylists.isEmpty()) {
        loadChannelPlaylists(channelId)
      }
    } else {
      loadSubscriptionsFeed(channelIdOverride = channelId)
    }
  }

  private fun loadChannelPlaylists(channelId: String) {
    feedJob?.cancel()
    loadMoreJob?.cancel()
    val sub = store.subscriptions.value.firstOrNull { it.channelId == channelId } ?: return
    _uiState.update {
      it.copy(
        isLoading = true,
        errorMessage = null,
        channelPlaylistsContinuationToken = null,
        isLoadingMore = false,
      )
    }
    feedJob =
      viewModelScope.launch {
        repository
          .fetchChannelPlaylistsPage(sub)
          .onSuccess { page ->
            _uiState.update {
              it.copy(
                channelPlaylists = page.playlists,
                channelPlaylistsContinuationToken = page.continuationToken,
                isLoading = false,
                errorMessage = if (page.playlists.isEmpty()) "No public playlists found for ${sub.name}" else null,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = err.message ?: "Unable to load channel playlists",
              )
            }
          }
      }
  }

  fun loadMoreChannelPlaylists() {
    val state = _uiState.value
    val token = state.channelPlaylistsContinuationToken ?: return
    val channelId = state.selectedSubscriptionChannelId ?: return
    if (state.isLoading || state.isLoadingMore || state.activeSearchLabel.isNotBlank()) return
    val sub = store.subscriptions.value.firstOrNull { it.channelId == channelId } ?: return
    _uiState.update { it.copy(isLoadingMore = true) }
    loadMoreJob =
      viewModelScope.launch {
        repository
          .fetchChannelPlaylistsPage(sub, continuationToken = token)
          .onSuccess { page ->
            _uiState.update {
              it.copy(
                channelPlaylists = (it.channelPlaylists + page.playlists).distinctBy { pl -> pl.playlistId },
                channelPlaylistsContinuationToken = page.continuationToken,
                isLoadingMore = false,
              )
            }
          }.onFailure {
            _uiState.update { it.copy(isLoadingMore = false) }
          }
      }
  }

  fun openChannelPlaylist(playlist: YouTubePlaylist) {
    _uiState.update {
      it.copy(
        activeChannelPlaylist = playlist,
        isLoadingPlaylist = playlist.videos.isEmpty(),
      )
    }
    viewModelScope.launch {
      repository
        .fetchPlaylistVideos(playlist.playlistId)
        .onSuccess { videos ->
          _uiState.update { state ->
            val current = state.activeChannelPlaylist
            if (current?.playlistId == playlist.playlistId) {
              state.copy(
                activeChannelPlaylist = current.copy(videos = videos),
                isLoadingPlaylist = false,
              )
            } else {
              state.copy(isLoadingPlaylist = false)
            }
          }
        }.onFailure { err ->
          _uiState.update {
            it.copy(
              isLoadingPlaylist = false,
              statusBanner = "Unable to load playlist: ${err.message ?: "Unknown error"}",
            )
          }
        }
    }
  }

  fun closeChannelPlaylist() {
    _uiState.update { it.copy(activeChannelPlaylist = null, isLoadingPlaylist = false) }
  }

  fun refreshCurrent() {
    val state = _uiState.value
    if (state.activeSearchLabel.isNotBlank()) {
      search(state.activeSearchLabel)
    } else if (state.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
      val selectedCh = state.selectedSubscriptionChannelId
      when {
        selectedCh != null && state.channelContentMode == YouTubeChannelContentMode.PLAYLISTS -> {
          val activePl = state.activeChannelPlaylist
          if (activePl != null) {
            openChannelPlaylist(activePl)
          } else {
            loadChannelPlaylists(selectedCh)
          }
        }
        selectedCh == null && YouTubeAuthHelper.hasAuthenticatedSession() -> {
          syncAccountSubscriptions(silent = true, forceFeedReload = true)
        }
        else -> loadSubscriptionsFeed(selectedCh)
      }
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
      selectCategory(YouTubeFeedCategory.SUBSCRIPTIONS)
      return
    }
    feedJob?.cancel()
    loadMoreJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        errorMessage = null,
        activeSearchLabel = q,
        activeChannelPlaylist = null,
        channelContinuationToken = null,
        channelPlaylistsContinuationToken = null,
        isLoadingMore = false,
      )
    }
    feedJob =
      viewModelScope.launch {
        repository
          .search(q)
          .onSuccess { items ->
            applyResolvedFeed(
              items = items,
              emptyMessage = "No results found for \"$q\"",
              shortsHiddenMessage = "No full-length results for \"$q\" (Shorts are hidden in YouTube Options)",
            )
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

  private fun loadMusicFeed() {
    feedJob?.cancel()
    loadMoreJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        errorMessage = null,
        channelContinuationToken = null,
        isLoadingMore = false,
      )
    }
    feedJob =
      viewModelScope.launch {
        repository.regionCode = store.config.value.countryCode
        repository
          .fetchMusicFeedPage()
          .onSuccess { page ->
            applyResolvedFeed(
              items = page.videos,
              emptyMessage = "No music tracks found for ${store.config.value.countryCode}",
              shortsHiddenMessage = "No full-length music videos found (Shorts are hidden in YouTube Options)",
            )
            _uiState.update { it.copy(channelContinuationToken = page.continuationToken) }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = err.message ?: "Failed to load Music feed",
              )
            }
          }
      }
  }

  private fun applyResolvedFeed(
    items: List<YouTubeVideoItem>,
    emptyMessage: String,
    shortsHiddenMessage: String,
  ) {
    rawFeedVideos = items
    val filtered = filterShorts(items)
    val discoveredAvatars =
      items
        .filter { it.channelId.isNotBlank() && it.channelAvatarUrl.isNotBlank() }
        .associate { it.channelId to it.channelAvatarUrl }
    _uiState.update {
      it.copy(
        videos = filtered,
        isLoading = false,
        channelAvatars = it.channelAvatars + discoveredAvatars,
        errorMessage =
          when {
            items.isEmpty() -> emptyMessage
            filtered.isEmpty() -> shortsHiddenMessage
            else -> null
          },
      )
    }
    resolveMissingAvatars(items.map { it.channelId })
  }

  private fun loadSubscriptionsFeed(channelIdOverride: String? = _uiState.value.selectedSubscriptionChannelId) {
    feedJob?.cancel()
    loadMoreJob?.cancel()
    val allSubs = store.subscriptions.value
    if (allSubs.isEmpty()) {
      rawFeedVideos = emptyList()
      _uiState.update {
        it.copy(
          videos = emptyList(),
          isLoading = false,
          errorMessage = null,
          channelContinuationToken = null,
          isLoadingMore = false,
        )
      }
      return
    }
    val singleSub =
      if (!channelIdOverride.isNullOrBlank()) {
        allSubs.firstOrNull { it.channelId == channelIdOverride }
      } else {
        null
      }

    val cachedAllSubsFeed =
      if (singleSub == null) {
        if (rawFeedVideos.isNotEmpty() && _uiState.value.selectedSubscriptionChannelId == null && _uiState.value.activeSearchLabel.isBlank()) {
          rawFeedVideos
        } else {
          store.loadCachedSubscriptionsFeed()
        }
      } else {
        emptyList()
      }

    if (singleSub == null && cachedAllSubsFeed.isNotEmpty()) {
      rawFeedVideos = cachedAllSubsFeed
      _uiState.update {
        it.copy(
          videos = filterShorts(cachedAllSubsFeed),
          isLoading = false,
          errorMessage = null,
          channelContinuationToken = null,
          isLoadingMore = false,
        )
      }
    } else {
      _uiState.update {
        it.copy(
          isLoading = true,
          errorMessage = null,
          channelContinuationToken = null,
          isLoadingMore = false,
        )
      }
    }

    feedJob =
      viewModelScope.launch {
        if (singleSub != null) {
          repository
            .fetchChannelVideosPage(singleSub)
            .onSuccess { page ->
              rawFeedVideos = page.videos
              val filtered = filterShorts(page.videos)
              _uiState.update {
                it.copy(
                  videos = filtered,
                  isLoading = false,
                  channelContinuationToken = page.continuationToken,
                  errorMessage =
                    when {
                      page.videos.isEmpty() -> "No uploads found for ${singleSub.name}"
                      filtered.isEmpty() -> "No full-length videos found (Shorts are hidden in YouTube Options)"
                      else -> null
                    },
                )
              }
            }.onFailure { err ->
              _uiState.update {
                it.copy(
                  isLoading = false,
                  errorMessage = err.message ?: "Unable to load channel videos",
                )
              }
            }
        } else {
          repository
            .fetchSubscriptionsFeed(allSubs)
            .onSuccess { items ->
              rawFeedVideos = items
              store.saveCachedSubscriptionsFeed(items)
              val filtered = filterShorts(items)
              _uiState.update {
                it.copy(
                  videos = filtered,
                  isLoading = false,
                  channelContinuationToken = null,
                  errorMessage =
                    when {
                      items.isEmpty() -> "No recent uploads found for subscribed channels"
                      filtered.isEmpty() -> "No full-length videos found (Shorts are hidden in YouTube Options)"
                      else -> null
                    },
                )
              }
            }.onFailure { err ->
              if (rawFeedVideos.isEmpty()) {
                _uiState.update {
                  it.copy(
                    isLoading = false,
                    errorMessage = err.message ?: "Unable to load subscriptions feed",
                  )
                }
              }
            }
        }
      }
  }

  fun loadMoreChannelVideos() {
    val state = _uiState.value
    val token = state.channelContinuationToken ?: return
    if (state.isLoading || state.isLoadingMore || state.activeSearchLabel.isNotBlank()) return

    if (state.selectedCategory == YouTubeFeedCategory.MUSIC) {
      _uiState.update { it.copy(isLoadingMore = true) }
      loadMoreJob =
        viewModelScope.launch {
          repository
            .fetchMusicFeedPage(continuationToken = token)
            .onSuccess { page ->
              rawFeedVideos = (rawFeedVideos + page.videos).distinctBy { it.videoId }
              val filtered = filterShorts(rawFeedVideos)
              _uiState.update {
                it.copy(
                  videos = filtered,
                  channelContinuationToken = page.continuationToken,
                  isLoadingMore = false,
                )
              }
            }.onFailure {
              _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
      return
    }

    val channelId = state.selectedSubscriptionChannelId ?: return
    val sub = store.subscriptions.value.firstOrNull { it.channelId == channelId } ?: return

    _uiState.update { it.copy(isLoadingMore = true) }
    loadMoreJob =
      viewModelScope.launch {
        repository
          .fetchChannelVideosPage(sub, continuationToken = token)
          .onSuccess { page ->
            rawFeedVideos = (rawFeedVideos + page.videos).distinctBy { it.videoId }
            val filtered = filterShorts(rawFeedVideos)
            _uiState.update {
              it.copy(
                videos = filtered,
                channelContinuationToken = page.continuationToken,
                isLoadingMore = false,
              )
            }
          }.onFailure {
            _uiState.update { it.copy(isLoadingMore = false) }
          }
      }
  }

  fun toggleSubscription(
    channelId: String,
    channelName: String,
  ) {
    if (channelId.isBlank()) {
      _uiState.update { it.copy(statusBanner = "Channel ID not available for this video") }
      return
    }
    val avatar = _uiState.value.channelAvatars[channelId].orEmpty()
    val subscribed = store.toggleSubscription(channelId, channelName, avatarUrl = avatar)
    _uiState.update {
      it.copy(
        statusBanner = if (subscribed) "Subscribed to $channelName" else "Unsubscribed from $channelName",
      )
    }
    if (subscribed) resolveMissingAvatars(listOf(channelId))
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
      loadSubscriptionsFeed()
    }
  }

  fun removeSubscription(channelId: String) {
    store.removeSubscription(channelId)
    if (_uiState.value.selectedSubscriptionChannelId == channelId) {
      _uiState.update { it.copy(selectedSubscriptionChannelId = null) }
    }
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
      loadSubscriptionsFeed()
    }
  }

  fun importSubscriptionsFromUri(uri: Uri) {
    viewModelScope.launch {
      _uiState.update { it.copy(statusBanner = "Importing subscriptions...") }
      val result =
        withContext(Dispatchers.IO) {
          runCatching {
            val app = getApplication<Application>()
            val rawText =
              app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Could not read selected file")
            val direct = store.parseSubscriptionsText(rawText)
            val resolvedHandles =
              if (direct.isEmpty()) repository.resolveHandlesFromText(rawText) else emptyList()
            val allParsed = (direct + resolvedHandles).distinctBy { it.channelId }
            val added = store.mergeImportedSubscriptions(allParsed)
            Pair(allParsed.size, added)
          }
        }
      result
        .onSuccess { (found, added) ->
          _uiState.update {
            it.copy(
              statusBanner =
                if (found == 0) {
                  "No valid YouTube channels found in file (supports NewPipe JSON, LibreTube JSON, Takeout CSV, OPML)"
                } else {
                  "Imported $added new channel(s) ($found found in file)"
                },
            )
          }
          if (_uiState.value.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
            loadSubscriptionsFeed()
          }
          resolveMissingAvatars(store.subscriptions.value.map { it.channelId })
        }.onFailure { err ->
          _uiState.update { it.copy(statusBanner = "Import failed: ${err.message}") }
        }
    }
  }

  fun exportSubscriptionsToUri(uri: Uri) {
    viewModelScope.launch {
      val result =
        withContext(Dispatchers.IO) {
          runCatching {
            val app = getApplication<Application>()
            val payload = store.exportSubscriptionsJson()
            app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
              ?: error("Could not write to selected location")
            store.subscriptions.value.size
          }
        }
      result
        .onSuccess { count ->
          _uiState.update { it.copy(statusBanner = "Exported $count subscription(s) as NewPipe JSON") }
        }.onFailure { err ->
          _uiState.update { it.copy(statusBanner = "Export failed: ${err.message}") }
        }
    }
  }

  fun dismissStatusBanner() {
    _uiState.update { it.copy(statusBanner = null) }
  }

  fun openVerificationDialog(videoId: String? = null) {
    val targetUrl =
      if (!videoId.isNullOrBlank()) {
        "https://m.youtube.com/watch?v=$videoId"
      } else {
        "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
      }
    _uiState.update { it.copy(verifyDialogUrl = targetUrl) }
  }

  fun syncAccountSubscriptions(
    silent: Boolean = false,
    forceFeedReload: Boolean = false,
  ) {
    if (!YouTubeAuthHelper.hasAuthenticatedSession()) {
      if (!silent) {
        _uiState.update { it.copy(statusBanner = "Sign in to your YouTube Account first to sync subscriptions") }
      }
      return
    }
    accountSyncJob?.cancel()
    accountSyncJob =
      viewModelScope.launch {
        if (!silent) {
          _uiState.update { it.copy(statusBanner = "Syncing subscriptions from YouTube Account...") }
        }
        repository
          .fetchAccountSubscriptions()
          .onSuccess { synced ->
            val added = store.mergeImportedSubscriptions(synced)
            val syncedAvatars =
              synced
                .filter { it.avatarUrl.isNotBlank() }
                .associate { it.channelId to it.avatarUrl }
            _uiState.update { state ->
              state.copy(
                hasYouTubeSession = true,
                channelAvatars = state.channelAvatars + syncedAvatars,
                statusBanner =
                  if (silent) {
                    state.statusBanner
                  } else if (added > 0) {
                    "Synced $added new channel(s) (${synced.size} total in YouTube Account)"
                  } else {
                    "Subscriptions up to date (${synced.size} channels in YouTube Account)"
                  },
              )
            }
            if ((added > 0 || forceFeedReload) && _uiState.value.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
              loadSubscriptionsFeed()
            } else if (forceFeedReload) {
              refreshCurrent()
            }
            resolveMissingAvatars(store.subscriptions.value.map { it.channelId })
          }.onFailure { err ->
            if (!silent) {
              _uiState.update {
                it.copy(statusBanner = "Subscription sync failed: ${err.message ?: "Unable to fetch channels"}")
              }
            } else if (forceFeedReload && _uiState.value.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
              loadSubscriptionsFeed(_uiState.value.selectedSubscriptionChannelId)
            }
          }
      }
  }

  fun finishVerificationDialog(retryCurrentVideo: Boolean) {
    YouTubeAuthHelper.flushCookies()
    repository.invalidateSessionCaches()
    val hasSession = YouTubeAuthHelper.hasAuthenticatedSession()
    val selected = _uiState.value.selectedVideo
    _uiState.update {
      it.copy(
        verifyDialogUrl = null,
        hasYouTubeSession = hasSession,
      )
    }
    if (hasSession) {
      syncAccountSubscriptions(silent = retryCurrentVideo && selected != null)
      syncAccountPlaylists(silent = true)
    }
    if (retryCurrentVideo && selected != null) {
      openVideoSheet(selected)
    }
  }

  fun signOutYouTubeSession() {
    YouTubeAuthHelper.clearYouTubeCookies()
    repository.invalidateSessionCaches()
    store.clearAccountPlaylists()
    _uiState.update {
      it.copy(
        hasYouTubeSession = false,
        statusBanner = "Signed out of YouTube WebView session",
      )
    }
  }

  fun syncAccountPlaylists(silent: Boolean = false) {
    if (!YouTubeAuthHelper.hasAuthenticatedSession()) {
      if (!silent) {
        _uiState.update { it.copy(statusBanner = "Sign into YouTube in settings to sync account playlists") }
      }
      return
    }
    viewModelScope.launch {
      if (!silent) {
        _uiState.update { it.copy(isLoadingPlaylist = true, statusBanner = "Syncing playlists from YouTube Account...") }
      }
      repository
        .fetchAccountPlaylists()
        .onSuccess { fetched ->
          store.setAccountPlaylists(fetched)
          _uiState.update {
            it.copy(
              isLoadingPlaylist = false,
              statusBanner =
                if (silent) it.statusBanner
                else "Synced ${fetched.size} playlist(s) from YouTube Account",
            )
          }
        }.onFailure { err ->
          _uiState.update {
            it.copy(
              isLoadingPlaylist = false,
              statusBanner = if (silent) it.statusBanner else "Playlist sync failed: ${err.message ?: "Unable to load playlists"}",
            )
          }
        }
    }
  }

  fun openPlaylist(playlist: YouTubePlaylist) {
    _uiState.update { it.copy(selectedPlaylistId = playlist.playlistId, isLoadingPlaylist = playlist.isFromAccount && playlist.videos.isEmpty()) }
    if (playlist.isFromAccount) {
      viewModelScope.launch {
        repository
          .fetchPlaylistVideos(playlist.playlistId)
          .onSuccess { videos ->
            store.updateAccountPlaylistVideos(playlist.playlistId, videos)
            _uiState.update { it.copy(isLoadingPlaylist = false) }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoadingPlaylist = false,
                statusBanner = "Unable to load playlist: ${err.message ?: "Unknown error"}",
              )
            }
          }
      }
    }
  }

  fun closePlaylist() {
    _uiState.update { it.copy(selectedPlaylistId = null, isLoadingPlaylist = false) }
  }

  fun createCustomPlaylist(
    title: String,
    initialVideo: YouTubeVideoItem? = null,
  ) {
    val created = store.createCustomPlaylist(title, initialVideo) ?: return
    _uiState.update {
      it.copy(
        statusBanner =
          if (initialVideo != null) {
            "Created \"${created.title}\" and added video"
          } else {
            "Created playlist \"${created.title}\""
          },
      )
    }
  }

  fun deleteCustomPlaylist(playlistId: String) {
    store.deleteCustomPlaylist(playlistId)
    if (_uiState.value.selectedPlaylistId == playlistId) {
      closePlaylist()
    }
  }

  fun toggleVideoInCustomPlaylist(
    playlistId: String,
    video: YouTubeVideoItem,
  ) {
    val added = store.toggleVideoInCustomPlaylist(playlistId, video)
    val playlistTitle = store.customPlaylists.value.firstOrNull { it.playlistId == playlistId }?.title ?: "Playlist"
    _uiState.update {
      it.copy(
        statusBanner = if (added) "Added to \"$playlistTitle\"" else "Removed from \"$playlistTitle\"",
      )
    }
  }

  fun playPlaylist(
    playlist: YouTubePlaylist,
    startIndex: Int = 0,
  ) {
    val videos = playlist.videos
    if (videos.isEmpty()) return
    val idx = startIndex.coerceIn(videos.indices)
    val app = getApplication<Application>()
    val items =
      videos.map { vid ->
        val url = "https://www.youtube.com/watch?v=${vid.videoId}"
        PlaybackItem(
          stableId = "youtube:${vid.videoId}",
          originalUri = url,
          playableUri = url,
          title = vid.title,
          artist = vid.channelName,
          mimeType = "video/*",
          artworkUri = vid.thumbnailUrl,
          durationSeconds = vid.durationSeconds.takeIf { it > 0 },
        )
      }
    val token = PreparedPlaybackLaunchStore.stage(items = items, currentIndex = idx, isExplicitQueue = true)
    val target = videos[idx]
    val canonicalUrl = "https://www.youtube.com/watch?v=${target.videoId}"
    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(canonicalUrl)).apply {
        setClass(app, PlayerActivity::class.java)
        putExtra("internal_launch", true)
        putExtra("launch_source", "youtube_tab")
        putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_QUEUE, true)
        putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, token)
        putExtra("title", target.title)
        putExtra("filename", "${target.title}.mp4")
        putExtra("playlist_index", idx)
        setDataAndType(Uri.parse(canonicalUrl), "video/*")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    app.startActivity(intent)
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
        requiresBotVerification = false,
        selectedDescription = "",
        isLoadingDescription = true,
        comments = emptyList(),
        commentsContinuationToken = null,
        isLoadingComments = false,
        commentsError = null,
        relatedVideos = emptyList(),
      )
    }
    commentsJob?.cancel()
    streamJob =
      viewModelScope.launch {
        launch {
          val meta = runCatching { repository.fetchVideoDetailsAndRelated(video.videoId) }.getOrNull()
          _uiState.update { state ->
            if (state.selectedVideo?.videoId != video.videoId) return@update state
            val desc = meta?.description?.takeIf { it.isNotBlank() } ?: state.selectedDescription
            state.copy(
              selectedDescription = desc,
              isLoadingDescription = false,
              commentsContinuationToken = meta?.commentsContinuationToken ?: state.commentsContinuationToken,
              relatedVideos = meta?.relatedVideos?.takeIf { it.isNotEmpty() } ?: state.relatedVideos,
            )
          }
        }
        val streamResult = repository.resolveStream(video.videoId)
        val sbResult = sponsorBlockRepository.fetchSegments(video.videoId)
        streamResult
          .onSuccess { resolved ->
            val mergedVideo =
              if (video.channelId.isBlank() && resolved.video.channelId.isNotBlank()) {
                resolved.video
              } else {
                video
              }
            _uiState.update { state ->
              state.copy(
                selectedVideo = mergedVideo,
                resolvedStream = resolved,
                sponsorSegments = sbResult,
                isResolvingStream = false,
                resolveError = null,
                requiresBotVerification = false,
                selectedDescription = state.selectedDescription.ifBlank { resolved.description },
                isLoadingDescription = false,
                relatedVideos = state.relatedVideos.ifEmpty { resolved.relatedVideos },
              )
            }
          }.onFailure { err ->
            val (botRequired, message) = formatStreamFailure(err, "Failed to extract ad-free stream")
            _uiState.update { state ->
              state.copy(
                sponsorSegments = sbResult,
                isResolvingStream = false,
                requiresBotVerification = botRequired,
                resolveError = message,
              )
            }
          }
      }
  }

  fun closeVideoSheet() {
    streamJob?.cancel()
    commentsJob?.cancel()
    _uiState.update {
      it.copy(
        selectedVideo = null,
        resolvedStream = null,
        sponsorSegments = emptyList(),
        isResolvingStream = false,
        resolveError = null,
        requiresBotVerification = false,
        selectedDescription = "",
        isLoadingDescription = false,
        comments = emptyList(),
        commentsContinuationToken = null,
        isLoadingComments = false,
        commentsError = null,
      )
    }
  }

  fun loadComments(reset: Boolean = false) {
    val activeState = _uiState.value
    val activeVideoId = activeState.selectedVideo?.videoId ?: return
    val token = activeState.commentsContinuationToken ?: return
    if (!reset && activeState.isLoadingComments) return
    if (reset) commentsJob?.cancel()

    commentsJob =
      viewModelScope.launch {
        _uiState.update { state ->
          if (state.selectedVideo?.videoId != activeVideoId) return@update state
          state.copy(
            isLoadingComments = true,
            commentsError = null,
            comments = if (reset) emptyList() else state.comments,
          )
        }
        repository.fetchVideoComments(token)
          .onSuccess { page ->
            _uiState.update { state ->
              if (state.selectedVideo?.videoId != activeVideoId) return@update state
              val existingIds = state.comments.mapTo(HashSet()) { it.id }
              val merged =
                if (reset) {
                  page.comments
                } else {
                  state.comments + page.comments.filter { it.id !in existingIds }
                }
              state.copy(
                comments = merged,
                commentsContinuationToken = page.continuationToken,
                isLoadingComments = false,
                commentsError = null,
              )
            }
          }.onFailure { err ->
            _uiState.update { state ->
              if (state.selectedVideo?.videoId != activeVideoId) return@update state
              state.copy(
                isLoadingComments = false,
                commentsError = err.message ?: "Failed to load comments",
              )
            }
          }
      }
  }

  fun onVideoCardClick(video: YouTubeVideoItem) {
    if (store.config.value.askQualityOnPlay) {
      openVideoSheet(video)
    } else {
      playQuickBest(video)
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
        requiresBotVerification = false,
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
              launchPlayback(resolved.video, preferred, resolved.qualities, resolvedStreamOverride = resolved)
            } else {
              _uiState.update {
                it.copy(resolvedStream = resolved, isResolvingStream = false, resolveError = "No playable stream found")
              }
            }
          }.onFailure { err ->
            val (botRequired, message) = formatStreamFailure(err, "Failed to load video stream")
            _uiState.update {
              it.copy(
                isResolvingStream = false,
                requiresBotVerification = botRequired,
                resolveError = message,
              )
            }
          }
      }
  }

  private fun formatStreamFailure(
    err: Throwable,
    fallbackMessage: String,
  ): Pair<Boolean, String> {
    val botRequired = err is YouTubeBotCheckRequiredException
    val msg =
      if (botRequired) {
        "YouTube requested verification on this network (${err.reason}). Verify or sign in once below, then tap Done & Retry."
      } else {
        err.message ?: fallbackMessage
      }
    return botRequired to msg
  }

  fun launchPlayback(
    video: YouTubeVideoItem,
    quality: YouTubeQualityOption,
    availableQualities: List<YouTubeQualityOption> =
      _uiState.value.resolvedStream
        ?.takeIf { it.video.videoId == video.videoId }
        ?.qualities
        .orEmpty(),
    resolvedStreamOverride: YouTubeStreamResult? = null,
  ) {
    store.recordWatch(video)
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.HISTORY) {
      rawFeedVideos = store.history.value
      _uiState.update { it.copy(videos = filterShorts(rawFeedVideos)) }
    }

    val app = getApplication<Application>()
    val activeState = _uiState.value
    val activeStream =
      resolvedStreamOverride?.takeIf { it.video.videoId == video.videoId }
        ?: activeState.resolvedStream?.takeIf { it.video.videoId == video.videoId }
    val description = activeState.selectedDescription.ifBlank { activeStream?.description.orEmpty() }
    val canonicalYoutubeUrl = "https://www.youtube.com/watch?v=${video.videoId}"
    val resolvedUrls = streamProxy.registerQualityUrls(quality)
    val initialVideoQualityLabel =
      if (quality.isAudioOnly) {
        availableQualities.firstOrNull { !it.isAudioOnly }?.label
      } else {
        quality.label
      }

    val primaryItem =
      PlaybackItem(
        stableId = "youtube:${video.videoId}",
        originalUri = canonicalYoutubeUrl,
        playableUri = resolvedUrls.playableUri,
        title = video.title,
        artist = video.channelName,
        mimeType = if (quality.isAudioOnly) "audio/*" else "video/*",
        headers = resolvedUrls.headers,
        artworkUri = video.thumbnailUrl,
        durationSeconds = video.durationSeconds.takeIf { it > 0 },
        externalAudioUrl = resolvedUrls.externalAudioUrl,
        youtubeQualities = availableQualities,
        selectedYoutubeQualityLabel = quality.label,
        youtubeCaptions = activeStream?.captions.orEmpty(),
        youtubeDescription = description,
        preferAudioMode = quality.isAudioOnly,
        preferredYoutubeVideoQualityLabel = initialVideoQualityLabel,
      )

    if (quality.isAudioOnly) {
      MediaUtils.playInMiniPlayer(app, listOf(primaryItem), startIndex = 0)
      return
    }

    val relatedQueue =
      if (store.config.value.autoPlayNext) {
        activeState.relatedVideos
          .ifEmpty { activeStream?.relatedVideos.orEmpty() }
          .asSequence()
          .filter { it.videoId.isNotBlank() && it.videoId != video.videoId }
          .distinctBy { it.videoId }
          .take(10)
          .map { rel ->
            val relUrl = "https://www.youtube.com/watch?v=${rel.videoId}"
            PlaybackItem(
              stableId = "youtube:${rel.videoId}",
              originalUri = relUrl,
              playableUri = relUrl,
              title = rel.title,
              artist = rel.channelName,
              mimeType = "video/*",
              artworkUri = rel.thumbnailUrl,
              durationSeconds = rel.durationSeconds.takeIf { it > 0 },
            )
          }.toList()
      } else {
        emptyList()
      }

    val queueItems = listOf(primaryItem) + relatedQueue
    val token = PreparedPlaybackLaunchStore.stage(items = queueItems, currentIndex = 0, isExplicitQueue = true)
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

  fun downloadVideoQuality(
    video: YouTubeVideoItem,
    quality: YouTubeQualityOption,
  ) {
    val captions =
      _uiState.value.resolvedStream
        ?.takeIf { it.video.videoId == video.videoId }
        ?.captions
        .orEmpty()
    downloadHelper.enqueueDownload(video, quality, captions)
    _uiState.update { it.copy(statusBanner = "Downloading ${video.title} (${quality.label})") }
  }

  fun playDownloadedVideo(download: AppDownload) {
    val app = getApplication<Application>()
    val contentUri = download.entity.stagingPath?.takeIf { it.startsWith("content://") }
    val source =
      when {
        download.isPlayable -> download.file.absolutePath
        contentUri != null -> contentUri
        else -> {
          _uiState.update { it.copy(statusBanner = "Downloaded file not found on device") }
          return
        }
      }
    MediaUtils.playFile(
      source = source,
      context = app,
      launchSource = "youtube_downloads",
      title = download.displayTitle,
      subtitles = if (download.isPlayable) downloadManager.sidecarSubtitles(download).map { Uri.fromFile(it) } else emptyList(),
      posterUrl = download.entity.posterUrl,
      isAudio = download.entity.isAudio,
    )
  }

  fun deleteDownloadedVideo(download: AppDownload) {
    downloadManager.remove(download, deleteFile = true)
  }

  fun toggleSaved(video: YouTubeVideoItem) {
    store.toggleSaved(video)
    if (_uiState.value.selectedCategory == YouTubeFeedCategory.SAVED) {
      rawFeedVideos = store.saved.value
      _uiState.update { it.copy(videos = filterShorts(rawFeedVideos)) }
    }
  }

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
      rawFeedVideos = emptyList()
      _uiState.update { it.copy(videos = emptyList(), errorMessage = null) }
    }
  }

  fun resolveAutoQualityOption(options: List<YouTubeQualityOption>): YouTubeQualityOption? =
    pickAutoQuality(options)

  private fun pickPreferredQuality(
    options: List<YouTubeQualityOption>,
    targetHeight: Int,
  ): YouTubeQualityOption? =
    YouTubeQualityPicker.pickPreferredQuality(getApplication(), options, targetHeight)

  private fun pickAutoQuality(options: List<YouTubeQualityOption>): YouTubeQualityOption? =
    YouTubeQualityPicker.pickAutoQuality(getApplication(), options)
}
