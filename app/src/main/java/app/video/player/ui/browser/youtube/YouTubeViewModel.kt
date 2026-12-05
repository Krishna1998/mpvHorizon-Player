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
import app.video.player.data.youtube.YouTubeChapterParser
import app.video.player.data.youtube.YouTubeComment
import app.video.player.data.youtube.YouTubeDownloadHelper
import app.video.player.data.youtube.YouTubeFeedCategory
import app.video.player.data.youtube.YouTubeMusicChip
import app.video.player.data.youtube.YouTubeMusicCollection
import app.video.player.data.youtube.YouTubeMusicCollectionDetail
import app.video.player.data.youtube.YouTubeMusicHomeData
import app.video.player.data.youtube.YouTubeMusicSearchData
import app.video.player.data.youtube.YouTubeMusicSearchFilter
import app.video.player.data.youtube.YouTubeMusicShelfItem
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
import app.video.player.ui.player.effectiveMediaKind
import app.video.player.ui.player.PlayerActivity
import app.video.player.ui.player.PreparedPlaybackLaunchStore
import app.video.player.ui.player.YouTubePlaybackResolveResult
import app.video.player.ui.player.YouTubePlaybackResolver
import app.video.player.utils.media.MediaUtils
import app.video.player.utils.media.PlaybackStateEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
  val musicHome: YouTubeMusicHomeData? = null,
  val selectedMusicChipParams: String? = null,
  val musicSearchFilter: YouTubeMusicSearchFilter = YouTubeMusicSearchFilter.ALL,
  val musicSearchData: YouTubeMusicSearchData? = null,
  val activeMusicCollection: YouTubeMusicCollection? = null,
  val musicCollectionDetail: YouTubeMusicCollectionDetail? = null,
  val isLoadingMusicCollection: Boolean = false,
  val musicResolvingVideoId: String? = null,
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
  private val androidCookieJar: app.video.player.network.AndroidCookieJar by inject()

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
  private var musicCollectionJob: Job? = null
  private var musicPlayJob: Job? = null
  private var rawFeedVideos: List<YouTubeVideoItem> = emptyList()
  private var cachedSubscriptionVideos: List<YouTubeVideoItem> = emptyList()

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
    val activeSession = app.video.player.ui.player.PlaybackSession.state.value
    val activeItem = activeSession.currentItem
    val hasActiveYouTubeAudio =
      activeItem != null &&
        YouTubePlaybackResolver.isYouTubeItem(activeItem) &&
        (activeItem.effectiveMediaKind() == app.video.player.ui.player.DeclaredPlaybackMediaKind.AUDIO || activeItem.preferAudioMode) &&
        (app.video.player.ui.player.MediaPlaybackService.isNotificationOwnerReady() ||
          app.video.player.ui.player.MediaPlaybackService.isRunning() ||
          activeSession.phase == app.video.player.ui.player.PlaybackPhase.LOADING ||
          activeSession.phase == app.video.player.ui.player.PlaybackPhase.READY ||
          activeSession.phase == app.video.player.ui.player.PlaybackPhase.BACKGROUND)
    if (hasActiveYouTubeAudio) {
      selectCategory(YouTubeFeedCategory.MUSIC)
    } else {
      loadSubscriptionsFeed()
    }
    resolveMissingAvatars(store.subscriptions.value.map { it.channelId })
    viewModelScope.launch { runCatching { repository.warmVisitorData() } }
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
    musicCollectionJob?.cancel()
    val categoryChanged = _uiState.value.selectedCategory != category || _uiState.value.activeSearchLabel.isNotBlank()
    if (categoryChanged) {
      rawFeedVideos = emptyList()
    }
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
        videos = if (categoryChanged) emptyList() else it.videos,
        errorMessage = null,
        channelContinuationToken = null,
        isLoadingMore = false,
        musicSearchData = null,
        activeMusicCollection = null,
        musicCollectionDetail = null,
        isLoadingMusicCollection = false,
      )
    }
    when (category) {
      YouTubeFeedCategory.SUBSCRIPTIONS -> loadSubscriptionsFeed()
      YouTubeFeedCategory.MUSIC -> loadMusicFeed(forceRefresh = _uiState.value.musicHome == null)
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
        videos = emptyList(),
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
    } else if (state.selectedCategory == YouTubeFeedCategory.MUSIC) {
      val activeCol = state.activeMusicCollection
      if (activeCol != null) {
        openMusicCollection(activeCol)
      } else {
        loadMusicFeed(chipParams = state.selectedMusicChipParams, forceRefresh = true)
      }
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
    val inMusicCategory = _uiState.value.selectedCategory == YouTubeFeedCategory.MUSIC
    if (q.isBlank()) {
      selectCategory(if (inMusicCategory) YouTubeFeedCategory.MUSIC else YouTubeFeedCategory.SUBSCRIPTIONS)
      return
    }
    feedJob?.cancel()
    loadMoreJob?.cancel()
    musicCollectionJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        errorMessage = null,
        activeSearchLabel = q,
        videos = emptyList(),
        musicSearchData = null,
        activeChannelPlaylist = null,
        activeMusicCollection = null,
        musicCollectionDetail = null,
        isLoadingMusicCollection = false,
        channelContinuationToken = null,
        channelPlaylistsContinuationToken = null,
        isLoadingMore = false,
      )
    }
    if (inMusicCategory) {
      val filter = _uiState.value.musicSearchFilter
      feedJob =
        viewModelScope.launch {
          repository.regionCode = store.config.value.countryCode
          repository
            .searchYouTubeMusic(query = q, filter = filter)
            .onSuccess { data ->
              val allTracks =
                buildList {
                  (data.topResult as? YouTubeMusicShelfItem.Track)?.video?.let(::add)
                  data.shelves.forEach { shelf ->
                    shelf.items.mapNotNullTo(this) { (it as? YouTubeMusicShelfItem.Track)?.video }
                  }
                }
              rawFeedVideos = allTracks
              _uiState.update {
                it.copy(
                  isLoading = false,
                  musicSearchData = data,
                  videos = allTracks,
                  errorMessage =
                    if (data.topResult == null && data.shelves.isEmpty()) {
                      "No music results found for \"$q\""
                    } else {
                      null
                    },
                )
              }
            }.onFailure { err ->
              _uiState.update {
                it.copy(
                  isLoading = false,
                  errorMessage = err.message ?: "Failed to search YouTube Music",
                )
              }
            }
        }
      return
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

  fun selectMusicSearchFilter(filter: YouTubeMusicSearchFilter) {
    if (_uiState.value.musicSearchFilter == filter) return
    _uiState.update { it.copy(musicSearchFilter = filter) }
    val activeQ = _uiState.value.activeSearchLabel.ifBlank { _uiState.value.searchQuery }.trim()
    if (activeQ.isNotBlank()) {
      search(activeQ)
    }
  }

  fun selectMusicChip(chip: YouTubeMusicChip?) {
    val nextParams =
      if (chip == null || chip.params == _uiState.value.selectedMusicChipParams) {
        null
      } else {
        chip.params
      }
    _uiState.update { it.copy(selectedMusicChipParams = nextParams) }
    loadMusicFeed(chipParams = nextParams, forceRefresh = true)
  }

  private fun loadMusicFeed(
    chipParams: String? = _uiState.value.selectedMusicChipParams,
    forceRefresh: Boolean = false,
  ) {
    val existing = _uiState.value.musicHome
    val hasSession = YouTubeAuthHelper.hasAuthenticatedSession()
    if (!forceRefresh && existing != null && chipParams == null && existing.isAuthenticated == hasSession) {
      val cachedTracks =
        existing.shelves.flatMap { shelf ->
          shelf.items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video }
        }
      rawFeedVideos = cachedTracks
      _uiState.update {
        it.copy(
          isLoading = false,
          videos = cachedTracks,
          errorMessage = null,
          hasYouTubeSession = hasSession,
        )
      }
      return
    }

    feedJob?.cancel()
    loadMoreJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        errorMessage = null,
        channelContinuationToken = null,
        isLoadingMore = false,
        hasYouTubeSession = hasSession,
      )
    }
    feedJob =
      viewModelScope.launch {
        repository.regionCode = store.config.value.countryCode
        repository
          .fetchYouTubeMusicHome(
            chipParams = chipParams,
            accountPlaylistsFallback = store.accountPlaylists.value,
          ).onSuccess { data ->
            val allTracks =
              buildList {
                addAll(data.likedSongs)
                data.shelves.forEach { shelf ->
                  shelf.items.mapNotNullTo(this) { (it as? YouTubeMusicShelfItem.Track)?.video }
                }
              }.distinctBy { it.videoId }
            rawFeedVideos = allTracks
            val chipsToKeep =
              if (chipParams != null && data.chips.isEmpty()) {
                existing?.chips.orEmpty()
              } else {
                data.chips
              }
            val mergedData =
              data.copy(
                chips = chipsToKeep,
                likedSongs = data.likedSongs.ifEmpty { if (chipParams != null) existing?.likedSongs.orEmpty() else emptyList() },
                accountCollections =
                  data.accountCollections.ifEmpty {
                    if (chipParams != null) existing?.accountCollections.orEmpty() else emptyList()
                  },
              )
            _uiState.update {
              it.copy(
                musicHome = mergedData,
                videos = allTracks,
                isLoading = false,
                errorMessage = null,
                hasYouTubeSession = data.isAuthenticated,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = if (it.musicHome == null) err.message ?: "Failed to load YouTube Music" else null,
                statusBanner = if (it.musicHome != null) err.message ?: "Refresh failed" else it.statusBanner,
              )
            }
          }
      }
  }

  fun openLikedMusicCollection() {
    val liked = _uiState.value.musicHome?.likedSongs.orEmpty()
    val collection =
      YouTubeMusicCollection(
        browseId = "FEmusic_liked_videos",
        playlistId = "LM",
        title = "Liked Music",
        subtitle = "Your YouTube Account Likes",
        thumbnailUrl = liked.firstOrNull()?.thumbnailUrl.orEmpty(),
        isFromAccount = true,
      )
    openMusicCollection(collection, preloadedTracks = liked)
  }

  fun openMusicCollection(
    collection: YouTubeMusicCollection,
    preloadedTracks: List<YouTubeVideoItem> = emptyList(),
  ) {
    musicCollectionJob?.cancel()
    _uiState.update {
      it.copy(
        activeMusicCollection = collection,
        musicCollectionDetail =
          YouTubeMusicCollectionDetail(
            collection = collection,
            tracks = preloadedTracks,
          ),
        isLoadingMusicCollection = true,
      )
    }
    musicCollectionJob =
      viewModelScope.launch {
        repository.regionCode = store.config.value.countryCode
        repository
          .fetchYouTubeMusicCollectionDetail(collection)
          .onSuccess { detail ->
            _uiState.update { state ->
              if (state.activeMusicCollection?.browseId != collection.browseId) return@update state
              state.copy(
                musicCollectionDetail =
                  if (detail.tracks.isEmpty() && preloadedTracks.isNotEmpty()) {
                    detail.copy(tracks = preloadedTracks)
                  } else {
                    detail
                  },
                isLoadingMusicCollection = false,
              )
            }
          }.onFailure { err ->
            _uiState.update {
              it.copy(
                isLoadingMusicCollection = false,
                statusBanner = "Unable to load ${collection.title}: ${err.message ?: "Unknown error"}",
              )
            }
          }
      }
  }

  fun loadMoreMusicCollectionTracks() {
    val detail = _uiState.value.musicCollectionDetail ?: return
    val token = detail.continuationToken ?: return
    if (_uiState.value.isLoadingMore || _uiState.value.isLoadingMusicCollection) return
    _uiState.update { it.copy(isLoadingMore = true) }
    loadMoreJob =
      viewModelScope.launch {
        repository
          .fetchYouTubeMusicCollectionDetail(detail.collection, continuationToken = token)
          .onSuccess { next ->
            _uiState.update { state ->
              val current = state.musicCollectionDetail ?: return@update state.copy(isLoadingMore = false)
              state.copy(
                musicCollectionDetail =
                  current.copy(
                    tracks = (current.tracks + next.tracks).distinctBy { it.videoId },
                    continuationToken = next.continuationToken,
                  ),
                isLoadingMore = false,
              )
            }
          }.onFailure {
            _uiState.update { it.copy(isLoadingMore = false) }
          }
      }
  }

  fun loadMoreMusicHome() {
    val home = _uiState.value.musicHome ?: return
    val token = home.continuationToken ?: return
    if (_uiState.value.isLoading || _uiState.value.isLoadingMore) return
    _uiState.update { it.copy(isLoadingMore = true) }
    loadMoreJob =
      viewModelScope.launch {
        repository
          .fetchYouTubeMusicHomeContinuation(token)
          .onSuccess { (extraShelves, nextTok) ->
            _uiState.update { state ->
              val cur = state.musicHome ?: return@update state.copy(isLoadingMore = false)
              val combinedShelves =
                (cur.shelves + extraShelves)
                  .filter { it.items.isNotEmpty() }
                  .distinctBy { it.title.ifBlank { it.id } }
              state.copy(
                musicHome = cur.copy(shelves = combinedShelves, continuationToken = nextTok),
                isLoadingMore = false,
              )
            }
          }.onFailure {
            _uiState.update { it.copy(isLoadingMore = false) }
          }
      }
  }

  fun loadMoreMusicSearch() {
    val searchData = _uiState.value.musicSearchData ?: return
    val token = searchData.continuationToken ?: return
    val activeQ = _uiState.value.activeSearchLabel.trim()
    if (activeQ.isBlank() || _uiState.value.isLoading || _uiState.value.isLoadingMore) return
    _uiState.update { it.copy(isLoadingMore = true) }
    loadMoreJob =
      viewModelScope.launch {
        repository
          .searchYouTubeMusic(query = activeQ, filter = _uiState.value.musicSearchFilter, continuationToken = token)
          .onSuccess { next ->
            _uiState.update { state ->
              val cur = state.musicSearchData ?: return@update state.copy(isLoadingMore = false)
              state.copy(
                musicSearchData =
                  cur.copy(
                    shelves = cur.shelves + next.shelves,
                    continuationToken = next.continuationToken,
                  ),
                isLoadingMore = false,
              )
            }
          }.onFailure {
            _uiState.update { it.copy(isLoadingMore = false) }
          }
      }
  }

  fun closeMusicCollection() {
    musicCollectionJob?.cancel()
    _uiState.update {
      it.copy(
        activeMusicCollection = null,
        musicCollectionDetail = null,
        isLoadingMusicCollection = false,
      )
    }
  }

  fun playMusicTracks(
    tracks: List<YouTubeVideoItem>,
    startIndex: Int = 0,
    shuffle: Boolean = false,
    expandWithRadio: Boolean = true,
  ) {
    val cleanTracks = tracks.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }
    if (cleanTracks.isEmpty()) return
    val ordered =
      if (shuffle) {
        cleanTracks.shuffled()
      } else {
        cleanTracks
      }
    val selectedIdx = if (shuffle) 0 else startIndex.coerceIn(ordered.indices)
    val selectedTrack = ordered[selectedIdx]

    musicPlayJob?.cancel()
    _uiState.update { it.copy(musicResolvingVideoId = selectedTrack.videoId) }
    musicPlayJob =
      viewModelScope.launch {
        val app = getApplication<Application>()
        val seedItem =
          PlaybackItem(
            stableId = "youtube:${selectedTrack.videoId}",
            originalUri = "https://www.youtube.com/watch?v=${selectedTrack.videoId}",
            playableUri = "https://www.youtube.com/watch?v=${selectedTrack.videoId}",
            title = selectedTrack.title,
            artist = selectedTrack.channelName,
            mimeType = "audio/*",
            artworkUri = selectedTrack.thumbnailUrl,
            durationSeconds = selectedTrack.durationSeconds.takeIf { it > 0 },
            preferAudioMode = true,
          )
        val (resolvedResult, radioTracks) =
          withContext(Dispatchers.IO) {
            coroutineScope {
              val streamJob =
                async {
                  YouTubePlaybackResolver.resolveQueueItemIfNeeded(
                    context = app,
                    item = seedItem,
                    forceRefresh = false,
                  )
                }
              val radioJob =
                if (expandWithRadio && ordered.size < 60) {
                  async {
                    repository.fetchYouTubeMusicRadioNext(selectedTrack.videoId).getOrDefault(emptyList())
                  }
                } else {
                  null
                }
              streamJob.await() to radioJob?.await().orEmpty()
            }
          }
        when (resolvedResult) {
          is YouTubePlaybackResolveResult.Resolved -> {
            store.recordWatch(selectedTrack)
            val seenIds = ordered.mapTo(mutableSetOf()) { it.videoId }
            val extraRadio = radioTracks.filter { it.videoId.isNotBlank() && seenIds.add(it.videoId) }
            val fullTrackQueue = ordered + extraRadio
            val updatedQueue =
              fullTrackQueue
                .mapIndexed { idx, vid ->
                  if (idx == selectedIdx) {
                    resolvedResult.item.copy(
                      mimeType = "audio/*",
                      preferAudioMode = true,
                      artworkUri = resolvedResult.item.artworkUri ?: selectedTrack.thumbnailUrl,
                    )
                  } else {
                    val url = "https://www.youtube.com/watch?v=${vid.videoId}"
                    PlaybackItem(
                      stableId = "youtube:${vid.videoId}",
                      originalUri = url,
                      playableUri = url,
                      title = vid.title,
                      artist = vid.channelName,
                      mimeType = "audio/*",
                      artworkUri = vid.thumbnailUrl,
                      durationSeconds = vid.durationSeconds.takeIf { it > 0 },
                      preferAudioMode = true,
                    )
                  }
                }
            _uiState.update { it.copy(musicResolvingVideoId = null) }
            MediaUtils.playAudioQueue(
              context = app,
              queueItems = updatedQueue,
              startIndex = selectedIdx,
              launchSource = "youtube_music",
            )
          }
          is YouTubePlaybackResolveResult.Unavailable -> {
            _uiState.update {
              it.copy(
                musicResolvingVideoId = null,
                statusBanner = "Unable to play \"${selectedTrack.title}\": ${resolvedResult.reason}",
              )
            }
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
        cachedSubscriptionVideos.ifEmpty { store.loadCachedSubscriptionsFeed() }
      } else {
        emptyList()
      }

    if (singleSub == null && cachedAllSubsFeed.isNotEmpty()) {
      cachedSubscriptionVideos = cachedAllSubsFeed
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
      rawFeedVideos = emptyList()
      _uiState.update {
        it.copy(
          videos = emptyList(),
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
              cachedSubscriptionVideos = items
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
      if (_uiState.value.selectedCategory == YouTubeFeedCategory.MUSIC) {
        loadMusicFeed(chipParams = _uiState.value.selectedMusicChipParams, forceRefresh = true)
      } else {
        _uiState.update { it.copy(musicHome = null) }
      }
    }
    if (retryCurrentVideo && selected != null) {
      openVideoSheet(selected)
    }
  }

  fun signOutYouTubeSession() {
    feedJob?.cancel()
    loadMoreJob?.cancel()
    accountSyncJob?.cancel()
    musicCollectionJob?.cancel()
    _uiState.update {
      it.copy(
        hasYouTubeSession = false,
        musicHome = null,
        activeMusicCollection = null,
        musicCollectionDetail = null,
        statusBanner = "Signing out of YouTube...",
      )
    }
    viewModelScope.launch {
      YouTubeAuthHelper.clearYouTubeCookiesAsync()
      withContext(Dispatchers.IO) {
        androidCookieJar.clearYouTubeCookies()
        runCatching {
          val cookieFile = app.video.player.network.AndroidCookieJar.playbackCookieFile(getApplication())
          if (cookieFile.exists()) cookieFile.delete()
        }
      }
      repository.invalidateSessionCaches()
      store.clearAccountPlaylists()
      val remainingSession = YouTubeAuthHelper.hasAuthenticatedSession()
      _uiState.update {
        it.copy(
          hasYouTubeSession = remainingSession,
          musicHome = null,
          activeMusicCollection = null,
          musicCollectionDetail = null,
          statusBanner =
            if (!remainingSession) {
              "Signed out of YouTube session"
            } else {
              "Could not completely clear YouTube session"
            },
        )
      }
      if (_uiState.value.selectedCategory == YouTubeFeedCategory.MUSIC) {
        loadMusicFeed(chipParams = _uiState.value.selectedMusicChipParams, forceRefresh = true)
      }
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
          if (meta != null) {
            repository.mergeCachedStreamMetadata(
              videoId = video.videoId,
              relatedVideos = meta.relatedVideos,
              description = meta.description,
              chapters = meta.chapters,
            )
          }
          _uiState.update { state ->
            if (state.selectedVideo?.videoId != video.videoId) return@update state
            val desc = meta?.description?.takeIf { it.isNotBlank() } ?: state.selectedDescription
            val rel = meta?.relatedVideos?.takeIf { it.isNotEmpty() } ?: state.relatedVideos
            val updatedStream =
              state.resolvedStream
                ?.takeIf { it.video.videoId == video.videoId }
                ?.let { cur ->
                  val mergedDesc = desc.ifBlank { cur.description }
                  val mergedChapters =
                    meta?.chapters
                      .orEmpty()
                      .ifEmpty { cur.chapters }
                      .ifEmpty {
                        YouTubeChapterParser.parse(
                          description = mergedDesc,
                          durationSeconds = cur.video.durationSeconds,
                        )
                      }
                  cur.copy(
                    relatedVideos = rel.ifEmpty { cur.relatedVideos },
                    description = mergedDesc,
                    chapters = mergedChapters,
                  )
                }
            state.copy(
              resolvedStream = updatedStream ?: state.resolvedStream,
              selectedDescription = desc,
              isLoadingDescription = false,
              commentsContinuationToken = meta?.commentsContinuationToken ?: state.commentsContinuationToken,
              relatedVideos = rel,
            )
          }
        }
        launch {
          val sbResult = runCatching { sponsorBlockRepository.fetchSegments(video.videoId) }.getOrDefault(emptyList())
          _uiState.update { state ->
            if (state.selectedVideo?.videoId != video.videoId) return@update state
            state.copy(sponsorSegments = sbResult)
          }
        }
        val streamResult = repository.resolveStream(video.videoId, includeMetadata = false)
        streamResult
          .onSuccess { resolved ->
            val mergedVideo =
              if (video.channelId.isBlank() && resolved.video.channelId.isNotBlank()) {
                resolved.video
              } else {
                video
              }
            _uiState.update { state ->
              if (state.selectedVideo?.videoId != video.videoId) return@update state
              val mergedDesc = state.selectedDescription.ifBlank { resolved.description }
              val mergedRelated = state.relatedVideos.ifEmpty { resolved.relatedVideos }
              val mergedChapters =
                resolved.chapters.ifEmpty {
                  YouTubeChapterParser.parse(
                    description = mergedDesc,
                    durationSeconds = mergedVideo.durationSeconds,
                  )
                }
              state.copy(
                selectedVideo = mergedVideo,
                resolvedStream =
                  resolved.copy(
                    description = mergedDesc,
                    relatedVideos = mergedRelated,
                    chapters = mergedChapters,
                  ),
                isResolvingStream = false,
                resolveError = null,
                requiresBotVerification = false,
                selectedDescription = mergedDesc,
                isLoadingDescription = false,
                relatedVideos = mergedRelated,
              )
            }
            if (resolved.captions.isEmpty()) {
              launch {
                val fallbackCaptions =
                  runCatching { repository.fetchCaptionsFallback(video.videoId) }.getOrDefault(emptyList())
                if (fallbackCaptions.isNotEmpty()) {
                  repository.mergeCachedStreamMetadata(videoId = video.videoId, captions = fallbackCaptions)
                  _uiState.update { state ->
                    if (state.selectedVideo?.videoId != video.videoId) return@update state
                    val cur = state.resolvedStream?.takeIf { it.video.videoId == video.videoId } ?: return@update state
                    state.copy(resolvedStream = cur.copy(captions = cur.captions.ifEmpty { fallbackCaptions }))
                  }
                }
              }
            }
          }.onFailure { err ->
            val (botRequired, message) = formatStreamFailure(err, "Failed to extract ad-free stream")
            _uiState.update { state ->
              if (state.selectedVideo?.videoId != video.videoId) return@update state
              state.copy(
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
    rememberSelection: Boolean = false,
  ) {
    if (rememberSelection && store.config.value.rememberQuality && !quality.isAudioOnly && quality.height > 0) {
      store.updateConfig { it.copy(preferredQualityHeight = quality.height) }
    }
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
        YouTubePlaybackResolver.pickPreferredVideoQualityLabel(
          app,
          availableQualities,
          store.config.value.preferredQualityHeight,
        )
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
        youtubeChapters =
          activeStream?.chapters
            .orEmpty()
            .ifEmpty {
              YouTubeChapterParser.parse(
                description = description,
                durationSeconds = video.durationSeconds,
              )
            },
        preferAudioMode = quality.isAudioOnly,
        preferredYoutubeVideoQualityLabel = initialVideoQualityLabel,
      )

    if (quality.isAudioOnly) {
      MediaUtils.playAudioQueue(
        context = app,
        queueItems = listOf(primaryItem),
        startIndex = 0,
        launchSource = "youtube_tab",
      )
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
    pickPreferredQuality(options, store.config.value.preferredQualityHeight)

  private fun pickPreferredQuality(
    options: List<YouTubeQualityOption>,
    targetHeight: Int,
  ): YouTubeQualityOption? =
    YouTubeQualityPicker.pickPreferredQuality(getApplication(), options, targetHeight)

  private fun pickAutoQuality(options: List<YouTubeQualityOption>): YouTubeQualityOption? =
    YouTubeQualityPicker.pickAutoQuality(getApplication(), options)
}
