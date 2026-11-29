/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser.movies

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.video.player.R
import app.video.player.domain.media.model.Video
import app.video.player.domain.movies.MovieClassifier
import app.video.player.domain.movies.MovieMetadata
import app.video.player.domain.movies.MovieMetadataRepository
import app.video.player.domain.thumbnail.ThumbnailRepository
import app.video.player.presentation.components.pullrefresh.PullRefreshBox
import app.video.player.preferences.BrowserPreferences
import app.video.player.preferences.MediaLayoutMode
import app.video.player.preferences.preference.collectAsState
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.browser.LocalNavigationBarHeight
import app.video.player.ui.browser.NavigationBarState
import app.video.player.ui.browser.cards.SelectionIndicator
import app.video.player.ui.browser.cards.animatedSelectionColor
import app.video.player.ui.browser.components.mediaItemMotion
import app.video.player.ui.browser.selection.SelectionManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.browser.states.EmptyState
import app.video.player.ui.browser.videolist.VideoWithPlaybackInfo
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.utils.media.MediaInfoParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * Dedicated Movies Library View
 * Displays filter chips (All, Unwatched, Started), total titles count,
 * and a poster grid showcasing movie art, duration tags, titles, and release years.
 */
@Composable
fun MoviesTabContent(
  videosWithInfo: List<VideoWithPlaybackInfo>,
  onOpenMovieDetails: (Video) -> Unit,
  modifier: Modifier = Modifier,
  onPlayMedia: ((Video) -> Unit)? = null,
  selectionManager: SelectionManager<Video, Long>? = null,
  mediaLayoutMode: MediaLayoutMode? = null,
  isRefreshing: MutableState<Boolean>? = null,
  onRefresh: (() -> Unit)? = null,
) {
  val browserPreferences = koinInject<BrowserPreferences>()
  val layoutMode = mediaLayoutMode ?: browserPreferences.mediaLayoutMode.collectAsState().value
  val moviePosterSize by browserPreferences.moviePosterSize.collectAsState()
  val openMovieDetailsOnTap by browserPreferences.openMovieDetailsOnTap.collectAsState()
  var selectedFilterIndex by rememberSaveable { mutableIntStateOf(0) }
  val movieMetadataRepo = koinInject<MovieMetadataRepository>()
  val metadataRevision by movieMetadataRepo.metadataRevision.collectAsState()

  val movieExcludedFolders by browserPreferences.movieExcludedFolders.collectAsState()

  val movieCandidates = remember(videosWithInfo, metadataRevision, movieExcludedFolders) {
    videosWithInfo.filter {
      val parentPath = java.io.File(it.video.path).parent.orEmpty()
      parentPath !in movieExcludedFolders &&
        MovieClassifier.isActualMovie(it.video, movieMetadataRepo.getMemoryCachedMetadata(it.video))
    }
  }

  val (groupedMovies, seriesEpisodesByRepPath) = remember(movieCandidates) {
    val episodesByRep = mutableMapOf<String, List<VideoWithPlaybackInfo>>()
    val grouped = MovieClassifier.groupSeriesForDisplay(
      items = movieCandidates,
      videoSelector = { it.video },
      mergeGroup = { rep, eps ->
        if (eps.size > 1) {
          episodesByRep[rep.video.path] = eps
        }
        val allWatched = eps.isNotEmpty() && eps.all { it.isWatched }
        val anyStarted = eps.any { (it.progressPercentage ?: 0f) > 0f || it.isWatched }
        val combinedProgress = if (allWatched) {
          1f
        } else if (anyStarted) {
          eps.count { it.isWatched }.toFloat() / eps.size.toFloat()
        } else {
          0f
        }
        rep.copy(
          isWatched = allWatched,
          progressPercentage = if (anyStarted) combinedProgress.coerceAtLeast(0.01f) else null,
        )
      },
    )
    grouped to episodesByRep.toMap()
  }

  var activeSeriesRepPath by rememberSaveable { mutableStateOf<String?>(null) }
  val activeSeriesEpisodes = activeSeriesRepPath?.let { seriesEpisodesByRepPath[it] }

  val handleMovieTap: (VideoWithPlaybackInfo) -> Unit = { item ->
    val mergedEpisodes = seriesEpisodesByRepPath[item.video.path]
    when {
      selectionManager?.isInSelectionMode == true -> selectionManager.toggleFromUser(item.video)
      openMovieDetailsOnTap || onPlayMedia == null -> onOpenMovieDetails(item.video)
      !mergedEpisodes.isNullOrEmpty() -> activeSeriesRepPath = item.video.path
      else -> onPlayMedia(item.video)
    }
  }

  val filteredMovies = remember(groupedMovies, selectedFilterIndex) {
    when (selectedFilterIndex) {
      1 -> groupedMovies.filter {
        (it.progressPercentage == null || it.progressPercentage == 0f) && !it.isWatched
      }
      2 -> groupedMovies.filter {
        (it.progressPercentage ?: 0f) > 0f && !it.isWatched
      }
      else -> groupedMovies
    }
  }

  val topBarPadding = app.video.player.ui.browser.components.LocalBrowserTopBarContentPadding.current

  Column(
    modifier = modifier.fillMaxSize(),
  ) {
    val refreshState = isRefreshing ?: remember { mutableStateOf(false) }
    val reduceMotion = AppMotion.shouldReduceMotion()
    val navBarClearance = maxOf(
      LocalNavigationBarHeight.current,
      NavigationBarState.bottomOverlayClearance,
    )
    val systemBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomContentPadding = navBarClearance + systemBottomInset + 16.dp
    PullRefreshBox(
      isRefreshing = refreshState,
      onRefresh = { onRefresh?.invoke() },
      modifier = Modifier.fillMaxSize(),
    ) {
      AnimatedContent(
        targetState = Triple(filteredMovies.isEmpty(), layoutMode, selectedFilterIndex),
        transitionSpec = {
          if (reduceMotion) {
            androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
          } else {
            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
          }
        },
        label = "movies_tab_mode",
        modifier = Modifier.fillMaxSize(),
      ) { (isEmpty, mode, filterIdx) ->
        if (isEmpty) {
          val (emptyTitleRes, emptyMessageRes) = when (filterIdx) {
            1 -> R.string.movies_unwatched_empty_title to R.string.movies_unwatched_empty_message
            2 -> R.string.movies_started_empty_title to R.string.movies_started_empty_message
            else -> R.string.movies_empty_title to R.string.movies_empty_message
          }
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(top = topBarPadding, bottom = bottomContentPadding),
            contentAlignment = Alignment.Center,
          ) {
            EmptyState(
              icon = Icons.RoundedFilled.Movie,
              title = stringResource(emptyTitleRes),
              message = stringResource(emptyMessageRes),
            )
          }
        } else if (mode == MediaLayoutMode.LIST) {
          LazyColumn(
            contentPadding = PaddingValues(
              start = 12.dp,
              end = 12.dp,
              top = topBarPadding + 8.dp,
              bottom = bottomContentPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
          ) {
            item(key = "movies_title_count") {
              Text(
                text = "${filteredMovies.size} titles",
                style = MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                  fontSize = 12.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
            items(
              items = filteredMovies,
              key = { it.video.path },
            ) { item ->
              val isSelected = selectionManager?.isSelected(item.video) == true
              val mergedEpisodes = seriesEpisodesByRepPath[item.video.path]
              MovieListItemCard(
                item = item,
                mergedSeriesEpisodes = mergedEpisodes,
                movieMetadataRepo = movieMetadataRepo,
                isSelected = isSelected,
                onClick = { handleMovieTap(item) },
                onPlayClick = { handleMovieTap(item) },
                onLongClick = { selectionManager?.handleLongClick(item.video) },
                modifier = mediaItemMotion(),
              )
            }
          }
        } else {
          LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = moviePosterSize.dp),
            contentPadding = PaddingValues(
              start = 14.dp,
              end = 14.dp,
              top = topBarPadding + 8.dp,
              bottom = bottomContentPadding,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
          ) {
            item(
              key = "movies_title_count",
              span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) },
            ) {
              Text(
                text = "${filteredMovies.size} titles",
                style = MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                  fontSize = 12.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
              )
            }
            items(
              items = filteredMovies,
              key = { it.video.path },
            ) { item ->
              val isSelected = selectionManager?.isSelected(item.video) == true
              val mergedEpisodes = seriesEpisodesByRepPath[item.video.path]
              MoviePosterCard(
                item = item,
                mergedSeriesEpisodes = mergedEpisodes,
                movieMetadataRepo = movieMetadataRepo,
                isSelected = isSelected,
                onClick = { handleMovieTap(item) },
                onLongClick = { selectionManager?.handleLongClick(item.video) },
                modifier = mediaItemMotion(),
              )
            }
          }
        }
      }
    }
  }

  if (!activeSeriesEpisodes.isNullOrEmpty() && onPlayMedia != null) {
    SeriesEpisodesBottomSheet(
      episodes = activeSeriesEpisodes,
      movieMetadataRepo = movieMetadataRepo,
      onDismiss = { activeSeriesRepPath = null },
      onPlayEpisode = { episodeVideo ->
        activeSeriesRepPath = null
        onPlayMedia(episodeVideo)
      },
      onOpenSeriesDetails = { repVideo ->
        activeSeriesRepPath = null
        onOpenMovieDetails(repVideo)
      },
    )
  }
}

private fun buildMovieEpisodeBadge(
  video: Video,
  mergedSeriesEpisodes: List<VideoWithPlaybackInfo>?,
): String? {
  if (!mergedSeriesEpisodes.isNullOrEmpty()) {
    val seasons = mergedSeriesEpisodes
      .mapNotNull { MovieClassifier.extractSeriesEpisodeInfo(it.video)?.season }
      .distinct()
    val count = mergedSeriesEpisodes.size
    return when {
      seasons.size > 1 -> "${seasons.size}S · $count EP"
      seasons.size == 1 -> "S${seasons.first().toString().padStart(2, '0')} · $count EP"
      else -> "$count EP"
    }
  }
  val parsedInfo = MediaInfoParser.parse(video.displayName.ifBlank { video.title })
  return when {
    parsedInfo.season != null -> "S${parsedInfo.season.toString().padStart(2, '0')}"
    parsedInfo.episode != null -> "EP ${parsedInfo.episode.toString().padStart(2, '0')}"
    else -> null
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoviePosterCard(
  item: VideoWithPlaybackInfo,
  mergedSeriesEpisodes: List<VideoWithPlaybackInfo>?,
  movieMetadataRepo: MovieMetadataRepository,
  isSelected: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val video = item.video
  var metadata by remember(video.path) {
    mutableStateOf(movieMetadataRepo.getMemoryCachedMetadata(video))
  }

  LaunchedEffect(video.path) {
    if (metadata == null) {
      metadata = movieMetadataRepo.getOrFetchMetadata(video)
    }
  }

  val episodeBadge = remember(video.path, video.displayName, video.title, mergedSeriesEpisodes) {
    buildMovieEpisodeBadge(video, mergedSeriesEpisodes)
  }

  val displayTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: video.displayName
  val displayYear = metadata?.releaseYear ?: ""
  val displayDuration = metadata?.durationFormatted?.takeIf { it.isNotBlank() } ?: video.durationFormatted
  val selectionColor = animatedSelectionColor(isSelected)

  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val density = LocalDensity.current
  val fallbackWidthPx = remember(density) { with(density) { 360.dp.roundToPx() } }
  val fallbackHeightPx = remember(fallbackWidthPx) { (fallbackWidthPx * 1.5f).toInt() }
  var fallbackThumbnail by remember(video.path) {
    mutableStateOf<Bitmap?>(thumbnailRepository.peekThumbnailFromMemory(video, fallbackWidthPx, fallbackHeightPx))
  }
  LaunchedEffect(video.path, metadata?.posterUrl, metadata?.backdropUrl) {
    val hasOnlineArt = !metadata?.posterUrl.isNullOrBlank() || !metadata?.backdropUrl.isNullOrBlank()
    if (!hasOnlineArt && fallbackThumbnail == null) {
      val loaded = withContext(Dispatchers.IO) {
        thumbnailRepository.getThumbnail(video, fallbackWidthPx, fallbackHeightPx)
      }
      if (loaded != null) {
        fallbackThumbnail = loaded
      }
    }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
      ),
    shape = RoundedCornerShape(12.dp),
    color = selectionColor,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(if (isSelected) 4.dp else 0.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      // Poster Artwork Box with 2:3 Aspect Ratio
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(2f / 3f)
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
      ) {
        val posterUrl = metadata?.posterUrl ?: metadata?.backdropUrl
        if (!posterUrl.isNullOrBlank()) {
          RemoteImage(
            url = posterUrl,
            contentDescription = displayTitle,
            contentScale = ContentScale.Crop,
            maxDimensionPx = 2048,
            modifier = Modifier.fillMaxSize(),
          )
        } else if (fallbackThumbnail != null) {
          Image(
            bitmap = fallbackThumbnail!!.asImageBitmap(),
            contentDescription = displayTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Movie,
              contentDescription = null,
              modifier = Modifier.size(36.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
          }
        }

        // Episode / Series badge (top-start)
        if (episodeBadge != null) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
            modifier = Modifier
              .align(Alignment.TopStart)
              .padding(6.dp),
          ) {
            Text(
              text = episodeBadge,
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
              ),
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            )
          }
        }

        // Selection check indicator (top-end)
        if (isSelected) {
          SelectionIndicator(
            selected = true,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(6.dp),
          )
        } else if (item.isWatched) {
          Surface(
            shape = androidx.compose.foundation.shape.CircleShape,
            color = Color(0xFF2E7D32),
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(6.dp)
              .size(22.dp),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = Icons.RoundedFilled.Check,
                contentDescription = "Watched",
                tint = Color.White,
                modifier = Modifier.size(14.dp),
              )
            }
          }
        }

        // Duration Tag at the bottom of the poster
        if (displayDuration.isNotBlank()) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = Color.Black.copy(alpha = 0.75f),
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(6.dp),
          ) {
            Text(
              text = displayDuration,
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
              ),
              color = Color.White,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            )
          }
        }

      }

      // Title below poster
      Text(
        text = displayTitle,
        style = MaterialTheme.typography.bodySmall.copy(
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 2.dp),
      )

      // Year below title
      if (displayYear.isNotBlank()) {
        Text(
          text = displayYear,
          style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
          ),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 2.dp),
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MovieListItemCard(
  item: VideoWithPlaybackInfo,
  mergedSeriesEpisodes: List<VideoWithPlaybackInfo>?,
  movieMetadataRepo: MovieMetadataRepository,
  isSelected: Boolean,
  onClick: () -> Unit,
  onPlayClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val video = item.video
  var metadata by remember(video.path) {
    mutableStateOf(movieMetadataRepo.getMemoryCachedMetadata(video))
  }

  LaunchedEffect(video.path) {
    if (metadata == null) {
      metadata = movieMetadataRepo.getOrFetchMetadata(video)
    }
  }

  val episodeBadge = remember(video.path, video.displayName, video.title, mergedSeriesEpisodes) {
    buildMovieEpisodeBadge(video, mergedSeriesEpisodes)
  }

  val displayTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: video.displayName
  val displayYear = metadata?.releaseYear ?: ""
  val displayDuration = metadata?.durationFormatted?.takeIf { it.isNotBlank() } ?: video.durationFormatted
  val synopsis = metadata?.synopsis
  val rating = metadata?.voteAverage
  val selectionColor = animatedSelectionColor(isSelected)

  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val density = LocalDensity.current
  val fallbackWidthPx = remember(density) { with(density) { 160.dp.roundToPx() } }
  val fallbackHeightPx = remember(fallbackWidthPx) { (fallbackWidthPx * 1.5f).toInt() }
  var fallbackThumbnail by remember(video.path) {
    mutableStateOf<Bitmap?>(thumbnailRepository.peekThumbnailFromMemory(video, fallbackWidthPx, fallbackHeightPx))
  }
  LaunchedEffect(video.path, metadata?.posterUrl, metadata?.backdropUrl) {
    val hasOnlineArt = !metadata?.posterUrl.isNullOrBlank() || !metadata?.backdropUrl.isNullOrBlank()
    if (!hasOnlineArt && fallbackThumbnail == null) {
      val loaded = withContext(Dispatchers.IO) {
        thumbnailRepository.getThumbnail(video, fallbackWidthPx, fallbackHeightPx)
      }
      if (loaded != null) {
        fallbackThumbnail = loaded
      }
    }
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
      ),
    shape = RoundedCornerShape(12.dp),
    color = selectionColor,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Poster image on left with 2:3 aspect ratio
      Box(
        modifier = Modifier
          .width(64.dp)
          .aspectRatio(2f / 3f)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
      ) {
        val posterUrl = metadata?.posterUrl ?: metadata?.backdropUrl
        if (!posterUrl.isNullOrBlank()) {
          RemoteImage(
            url = posterUrl,
            contentDescription = displayTitle,
            contentScale = ContentScale.Crop,
            maxDimensionPx = 1024,
            modifier = Modifier.fillMaxSize(),
          )
        } else if (fallbackThumbnail != null) {
          Image(
            bitmap = fallbackThumbnail!!.asImageBitmap(),
            contentDescription = displayTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Movie,
              contentDescription = null,
              modifier = Modifier.size(24.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
          }
        }

        // Selection check indicator
        if (isSelected) {
          SelectionIndicator(
            selected = true,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(4.dp),
          )
        }

        // Episode badge
        if (episodeBadge != null) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
            modifier = Modifier
              .align(Alignment.TopStart)
              .padding(4.dp),
          ) {
            Text(
              text = episodeBadge,
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
              ),
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.width(12.dp))

      // Movie Information Column
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = displayTitle,
          style = MaterialTheme.typography.titleSmall.copy(
            fontWeight = FontWeight.Bold,
          ),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.onSurface,
        )

        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (displayYear.isNotBlank()) {
            Text(
              text = displayYear,
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
              ),
              color = MaterialTheme.colorScheme.primary,
            )
          }
          if (displayDuration.isNotBlank()) {
            Text(
              text = displayDuration,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (rating != null && rating > 0.0) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(2.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Star,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = Color(0xFFFFB800),
              )
              Text(
                text = String.format(java.util.Locale.US, "%.1f", rating),
                style = MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        if (!synopsis.isNullOrBlank()) {
          Text(
            text = synopsis,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeriesEpisodesBottomSheet(
  episodes: List<VideoWithPlaybackInfo>,
  movieMetadataRepo: MovieMetadataRepository,
  onDismiss: () -> Unit,
  onPlayEpisode: (Video) -> Unit,
  onOpenSeriesDetails: (Video) -> Unit,
) {
  val repItem = episodes.firstOrNull() ?: return
  val repVideo = repItem.video
  val thumbnailRepository = koinInject<ThumbnailRepository>()

  val indexedEpisodes = remember(episodes) {
    episodes.mapIndexed { idx, epItem ->
      val info = MovieClassifier.extractSeriesEpisodeInfo(epItem.video)
      Triple(epItem, info?.season ?: 1, info?.episode ?: (idx + 1))
    }
  }
  val episodesBySeason = remember(indexedEpisodes) {
    indexedEpisodes.groupBy { it.second }.toSortedMap()
  }
  val seasons = remember(episodesBySeason) { episodesBySeason.keys.toList() }

  val nextEpisodeItem = remember(episodes) {
    episodes.firstOrNull { !it.isWatched && (it.progressPercentage ?: 0f) > 0f }
      ?: episodes.firstOrNull { !it.isWatched }
      ?: repItem
  }
  val initialSeason = remember(nextEpisodeItem, indexedEpisodes, seasons) {
    indexedEpisodes.firstOrNull { it.first.video.path == nextEpisodeItem.video.path }?.second
      ?: seasons.firstOrNull()
      ?: 1
  }
  var selectedSeason by rememberSaveable(repVideo.path) { mutableIntStateOf(initialSeason) }
  if (selectedSeason !in episodesBySeason && seasons.isNotEmpty()) {
    selectedSeason = seasons.first()
  }

  var metadata by remember(repVideo.path) {
    mutableStateOf(movieMetadataRepo.getCachedMetadata(repVideo))
  }
  LaunchedEffect(repVideo.path, seasons) {
    val fetched = movieMetadataRepo.getOrFetchMetadata(
      video = repVideo,
      forceRefresh = false,
      seasonsToEnrich = seasons,
    )
    metadata = fetched
  }

  val fallbackTitle = remember(repVideo.displayName, repVideo.title) {
    MediaInfoParser.parse(repVideo.displayName.ifBlank { repVideo.title })
      .title
      .trim()
      .ifBlank { repVideo.displayName.substringBeforeLast('.') }
  }
  val seriesTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
  val watchedCount = remember(episodes) { episodes.count { it.isWatched } }
  val subtitleParts = buildList {
    if (seasons.size > 1) {
      add("${seasons.size} Seasons")
    } else if (seasons.size == 1) {
      add("Season ${seasons.first()}")
    }
    add("${episodes.size} Episodes")
    if (watchedCount > 0) {
      add("$watchedCount watched")
    }
  }

  val density = LocalDensity.current
  val posterWidthPx = remember(density) { with(density) { 120.dp.roundToPx() } }
  val posterHeightPx = remember(posterWidthPx) { (posterWidthPx * 1.5f).toInt() }
  var fallbackPoster by remember(repVideo.path) {
    mutableStateOf<Bitmap?>(thumbnailRepository.peekThumbnailFromMemory(repVideo, posterWidthPx, posterHeightPx))
  }
  LaunchedEffect(repVideo.path, metadata?.posterUrl, metadata?.backdropUrl) {
    val hasOnlineArt = !metadata?.posterUrl.isNullOrBlank() || !metadata?.backdropUrl.isNullOrBlank()
    if (!hasOnlineArt && fallbackPoster == null) {
      val loaded = withContext(Dispatchers.IO) {
        thumbnailRepository.getThumbnail(repVideo, posterWidthPx, posterHeightPx)
      }
      if (loaded != null) {
        fallbackPoster = loaded
      }
    }
  }

  @Suppress("DEPRECATION")
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val seasonEpisodes = episodesBySeason[selectedSeason].orEmpty()

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 580.dp)
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier = Modifier
            .width(48.dp)
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
          contentAlignment = Alignment.Center,
        ) {
          val posterUrl = metadata?.posterUrl ?: metadata?.backdropUrl
          if (!posterUrl.isNullOrBlank()) {
            RemoteImage(
              url = posterUrl,
              contentDescription = seriesTitle,
              contentScale = ContentScale.Crop,
              maxDimensionPx = 400,
              modifier = Modifier.fillMaxSize(),
            )
          } else if (fallbackPoster != null) {
            Image(
              bitmap = fallbackPoster!!.asImageBitmap(),
              contentDescription = seriesTitle,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            Icon(
              imageVector = Icons.RoundedFilled.Movie,
              contentDescription = null,
              modifier = Modifier.size(22.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
          }
        }

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = seriesTitle,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = subtitleParts.joinToString(" • "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        OutlinedButton(
          onClick = { onOpenSeriesDetails(repVideo) },
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
          shape = RoundedCornerShape(12.dp),
        ) {
          Text(
            text = "Details",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          )
        }
      }

      val nextInfo = remember(nextEpisodeItem, indexedEpisodes) {
        indexedEpisodes.firstOrNull { it.first.video.path == nextEpisodeItem.video.path }
      }
      val nextLabel = if (nextInfo != null) {
        val tag = "S%02dE%02d".format(nextInfo.second, nextInfo.third)
        if ((nextEpisodeItem.progressPercentage ?: 0f) > 0f && !nextEpisodeItem.isWatched) {
          "Resume $tag"
        } else {
          "Play $tag"
        }
      } else {
        "Play"
      }
      Button(
        onClick = { onPlayEpisode(nextEpisodeItem.video) },
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = nextLabel,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      }

      if (seasons.size > 1) {
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(seasons) { seasonNum ->
            FilterChip(
              selected = seasonNum == selectedSeason,
              onClick = { selectedSeason = seasonNum },
              label = { Text("Season $seasonNum") },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primary,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
              ),
              shape = RoundedCornerShape(12.dp),
            )
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

      LazyColumn(
        modifier = Modifier.weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(
          items = seasonEpisodes,
          key = { it.first.video.path },
        ) { (epItem, seasonNum, epNum) ->
          val epVideo = epItem.video
          val epProgress = epItem.progressPercentage ?: 0f
          val epIsWatched = epItem.isWatched
          val epKey = MovieMetadataRepository.episodeKey(seasonNum, epNum)
          val epTitle = metadata?.episodeTitles?.get(epKey)?.takeIf { it.isNotBlank() }
            ?: epVideo.displayName.substringBeforeLast('.')
          val epOverview = metadata?.episodeOverviews?.get(epKey)?.takeIf { it.isNotBlank() }
          val epStillUrl = metadata?.episodeStills?.get(epKey)

          Card(
            onClick = { onPlayEpisode(epVideo) },
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              EpisodeThumbnail(
                epVideo = epVideo,
                epStillUrl = epStillUrl,
                epProgress = epProgress,
                epIsWatched = epIsWatched,
                thumbnailRepository = thumbnailRepository,
              )

              Spacer(modifier = Modifier.width(12.dp))

              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = "S%02dE%02d".format(seasonNum, epNum),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                  )
                  Text(
                    text = epTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }

                val metaLine = buildList {
                  epVideo.durationFormatted.takeIf { it.isNotBlank() && it != "0s" }?.let { add(it) }
                  epVideo.sizeFormatted.takeIf { it.isNotBlank() }?.let { add(it) }
                }.joinToString(" • ")
                if (metaLine.isNotEmpty()) {
                  Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                  )
                }

                if (epOverview != null) {
                  Text(
                    text = epOverview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}


