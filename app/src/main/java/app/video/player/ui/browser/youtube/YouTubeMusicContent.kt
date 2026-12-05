/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.ui.browser.youtube

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.video.player.data.youtube.YouTubeMusicChip
import app.video.player.data.youtube.YouTubeMusicCollection
import app.video.player.data.youtube.YouTubeMusicCollectionDetail
import app.video.player.data.youtube.YouTubeMusicSearchFilter
import app.video.player.data.youtube.YouTubeMusicShelf
import app.video.player.data.youtube.YouTubeMusicShelfItem
import app.video.player.data.youtube.YouTubeMusicShelfStyle
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.utils.NavigationBackHandler as BackHandler

private enum class MusicHubStage { COLLECTION, SEARCH, LOADING, ERROR, HOME }

private data class MusicHubSnapshot(
  val stage: MusicHubStage,
  val collection: YouTubeMusicCollection? = null,
  val searchKey: String = "",
)

@Composable
internal fun YouTubeMusicHubContent(
  uiState: YouTubeUiState,
  listState: LazyListState,
  contentTopClearance: Dp,
  bottomClearance: Dp,
  onDismissBanner: () -> Unit,
  onSelectChip: (YouTubeMusicChip?) -> Unit,
  onSelectSearchFilter: (YouTubeMusicSearchFilter) -> Unit,
  onPlayTracks: (tracks: List<YouTubeVideoItem>, startIndex: Int, shuffle: Boolean) -> Unit,
  onOpenCollection: (YouTubeMusicCollection) -> Unit,
  onOpenLikedMusic: () -> Unit,
  onCloseCollection: () -> Unit,
  onLoadMoreHome: () -> Unit,
  onLoadMoreSearch: () -> Unit,
  onLoadMoreCollectionTracks: () -> Unit,
  onOpenTrackMenu: (YouTubeVideoItem) -> Unit,
  onRefresh: () -> Unit,
) {
  val reduceMotion = AppMotion.shouldReduceMotion()
  val activeCollection = uiState.activeMusicCollection
  if (activeCollection != null) {
    BackHandler(enabled = true) { onCloseCollection() }
  }

  val home = uiState.musicHome
  val targetSnapshot =
    when {
      activeCollection != null -> MusicHubSnapshot(MusicHubStage.COLLECTION, collection = activeCollection)
      uiState.activeSearchLabel.isNotBlank() -> MusicHubSnapshot(MusicHubStage.SEARCH, searchKey = uiState.activeSearchLabel)
      uiState.isLoading && home == null -> MusicHubSnapshot(MusicHubStage.LOADING)
      uiState.errorMessage != null && home == null -> MusicHubSnapshot(MusicHubStage.ERROR)
      else -> MusicHubSnapshot(MusicHubStage.HOME)
    }

  AnimatedContent(
    targetState = targetSnapshot,
    contentKey = { snap ->
      when (snap.stage) {
        MusicHubStage.COLLECTION -> "col:${snap.collection?.browseId}"
        MusicHubStage.SEARCH -> "search:${snap.searchKey}"
        MusicHubStage.LOADING -> "loading"
        MusicHubStage.ERROR -> "error"
        MusicHubStage.HOME -> "home"
      }
    },
    transitionSpec = {
      when {
        reduceMotion -> EnterTransition.None togetherWith ExitTransition.None
        targetState.stage == MusicHubStage.COLLECTION && initialState.stage != MusicHubStage.COLLECTION ->
          youtubeDetailSlideTransition(isForward = true, reduceMotion = false)
        initialState.stage == MusicHubStage.COLLECTION && targetState.stage != MusicHubStage.COLLECTION ->
          youtubeDetailSlideTransition(isForward = false, reduceMotion = false)
        else ->
          fadeIn(animationSpec = tween(200)) togetherWith fadeOut(animationSpec = tween(150))
      }
    },
    label = "youtubeMusicHubStage",
  ) { snap ->
    when (snap.stage) {
      MusicHubStage.COLLECTION -> {
        val snapCollection = snap.collection ?: return@AnimatedContent
        MusicCollectionDetailView(
          collection = snapCollection,
          detail = uiState.musicCollectionDetail,
          isLoading = uiState.isLoadingMusicCollection,
          isLoadingMore = uiState.isLoadingMore,
          resolvingVideoId = uiState.musicResolvingVideoId,
          listState = listState,
          contentTopClearance = contentTopClearance,
          bottomClearance = bottomClearance,
          onBack = onCloseCollection,
          onPlayTracks = onPlayTracks,
          onOpenCollection = onOpenCollection,
          onLoadMore = onLoadMoreCollectionTracks,
          onOpenTrackMenu = onOpenTrackMenu,
        )
      }
      MusicHubStage.SEARCH -> {
        MusicSearchResultsView(
          uiState = uiState,
          listState = listState,
          contentTopClearance = contentTopClearance,
          bottomClearance = bottomClearance,
          onDismissBanner = onDismissBanner,
          onSelectSearchFilter = onSelectSearchFilter,
          onPlayTracks = onPlayTracks,
          onOpenCollection = onOpenCollection,
          onLoadMore = onLoadMoreSearch,
          onOpenTrackMenu = onOpenTrackMenu,
          onRetry = onRefresh,
        )
      }
      MusicHubStage.LOADING -> {
        Box(
          modifier = Modifier.fillMaxSize().padding(top = contentTopClearance, bottom = bottomClearance),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator()
        }
      }
      MusicHubStage.ERROR -> {
        Box(
          modifier = Modifier.fillMaxSize().padding(top = contentTopClearance, start = 24.dp, end = 24.dp, bottom = bottomClearance),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = uiState.errorMessage.orEmpty(),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onRefresh) {
              Text("Retry")
            }
          }
        }
      }
      MusicHubStage.HOME -> {
        LaunchedEffect(listState, home?.continuationToken, uiState.isLoading, uiState.isLoadingMore) {
          if (home?.continuationToken.isNullOrBlank()) return@LaunchedEffect
          snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 2
          }.collect { nearEnd ->
            if (nearEnd && !uiState.isLoading && !uiState.isLoadingMore && home.continuationToken != null) {
              onLoadMoreHome()
            }
          }
        }

        val isCompactPhone = LocalConfiguration.current.screenWidthDp < 600
        val horizontalPad = if (isCompactPhone) 12.dp else 16.dp
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          contentPadding =
            PaddingValues(
              start = horizontalPad,
              end = horizontalPad,
              top = contentTopClearance + 8.dp,
              bottom = bottomClearance,
            ),
          verticalArrangement = Arrangement.spacedBy(if (isCompactPhone) 14.dp else 18.dp),
        ) {
          uiState.statusBanner?.let { banner ->
            item(key = "music_status_banner") {
              YouTubeStatusBanner(banner = banner, onDismiss = onDismissBanner)
            }
          }

          val chips = home?.chips.orEmpty()
          if (chips.isNotEmpty()) {
            item(key = "music_mood_chips") {
              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
              ) {
                items(chips, key = { it.params }) { chip ->
                  val selected = chip.params == uiState.selectedMusicChipParams
                  FilterChip(
                    selected = selected,
                    onClick = { onSelectChip(if (selected) null else chip) },
                    label = { Text(chip.title, maxLines = 1) },
                  )
                }
              }
            }
          }

          item(key = "music_inline_loading") {
            AnimatedVisibility(
              visible = uiState.isLoading && home != null,
              enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(200)) + fadeIn(tween(180)),
              exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(160)) + fadeOut(tween(140)),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                  text = "Updating YouTube Music...",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

    // Account Quick Access: Liked Music
    val likedSongs = home?.likedSongs.orEmpty()
    if (likedSongs.isNotEmpty() && uiState.selectedMusicChipParams == null) {
      item(key = "music_liked_songs_shelf") {
        val previewTracks = remember(likedSongs) { likedSongs.take(12) }
        MusicQuickPicksShelfBlock(
          title = "Liked music",
          strapline = "FROM YOUR YOUTUBE ACCOUNT",
          tracks = previewTracks,
          resolvingVideoId = uiState.musicResolvingVideoId,
          actionLabel = "See all",
          onHeaderAction = onOpenLikedMusic,
          onPlayAll = { onPlayTracks(likedSongs, 0, false) },
          onTrackClick = { idx -> onPlayTracks(likedSongs, idx, false) },
          onTrackMoreClick = onOpenTrackMenu,
        )
      }
    }

    val shelves = home?.shelves.orEmpty()
    items(shelves, key = { it.id }) { shelf ->
      when (shelf.style) {
        YouTubeMusicShelfStyle.QUICK_PICKS -> {
          val tracks =
            remember(shelf.items) {
              shelf.items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video }
            }
          if (tracks.isNotEmpty()) {
            MusicQuickPicksShelfBlock(
              title = shelf.title.ifBlank { "Quick picks" },
              strapline = shelf.strapline,
              tracks = tracks,
              resolvingVideoId = uiState.musicResolvingVideoId,
              onPlayAll = { onPlayTracks(tracks, 0, false) },
              onTrackClick = { idx -> onPlayTracks(tracks, idx, false) },
              onTrackMoreClick = onOpenTrackMenu,
            )
          }
        }
        YouTubeMusicShelfStyle.CAROUSEL_CARDS,
        YouTubeMusicShelfStyle.SEARCH_LIST,
        -> {
          MusicCarouselShelfBlock(
            title = shelf.title.ifBlank { "Recommended" },
            strapline = shelf.strapline,
            items = shelf.items,
            onPlayTrack = { track, shelfTracks ->
              val idx = shelfTracks.indexOfFirst { it.videoId == track.videoId }.coerceAtLeast(0)
              onPlayTracks(shelfTracks, idx, false)
            },
            onOpenCollection = onOpenCollection,
          )
        }
      }
    }

    if (uiState.isLoadingMore || home?.continuationToken != null) {
      item(key = "music_home_load_more") {
        ChannelLoadMoreFooter(
          isLoadingMore = uiState.isLoadingMore,
          label = "Load more music",
          onLoadMore = onLoadMoreHome,
        )
      }
    }
        }
      }
    }
  }
}

@Composable
private fun MusicQuickPicksShelfBlock(
  title: String,
  strapline: String,
  tracks: List<YouTubeVideoItem>,
  resolvingVideoId: String?,
  actionLabel: String = "Play all",
  onHeaderAction: (() -> Unit)? = null,
  onPlayAll: () -> Unit,
  onTrackClick: (Int) -> Unit,
  onTrackMoreClick: (YouTubeVideoItem) -> Unit,
) {
  val configuration = LocalConfiguration.current
  val screenWidthDp = configuration.screenWidthDp
  val isWide = screenWidthDp >= 600
  val columnWidth =
    remember(screenWidthDp) {
      if (screenWidthDp < 600) {
        (screenWidthDp - 44).dp.coerceIn(248.dp, 340.dp)
      } else {
        (screenWidthDp * 0.44f).dp.coerceIn(300.dp, 380.dp)
      }
    }
  val chunkedColumns = remember(tracks) { tracks.chunked(4) }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        if (strapline.isNotBlank()) {
          Text(
            text = strapline,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      OutlinedButton(
        onClick = onHeaderAction ?: onPlayAll,
        modifier = Modifier.heightIn(min = 32.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
      ) {
        if (onHeaderAction == null) {
          Icon(
            imageVector = Icons.RoundedFilled.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(4.dp))
        }
        Text(actionLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1)
      }
    }

    if (tracks.size <= 4) {
      if (isWide && tracks.size > 1) {
        val rows = remember(tracks) { tracks.chunked(2) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          rows.forEachIndexed { rIdx, pair ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              pair.forEachIndexed { cIdx, track ->
                val idx = rIdx * 2 + cIdx
                Box(modifier = Modifier.weight(1f)) {
                  MusicTrackRow(
                    track = track,
                    isResolving = resolvingVideoId == track.videoId,
                    compact = true,
                    onClick = { onTrackClick(idx) },
                    onMoreClick = { onTrackMoreClick(track) },
                  )
                }
              }
              if (pair.size == 1) {
                Spacer(modifier = Modifier.weight(1f))
              }
            }
          }
        }
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          tracks.forEachIndexed { idx, track ->
            MusicTrackRow(
              track = track,
              isResolving = resolvingVideoId == track.videoId,
              compact = true,
              onClick = { onTrackClick(idx) },
              onMoreClick = { onTrackMoreClick(track) },
            )
          }
        }
      }
    } else {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(chunkedColumns, key = { colIdx, col -> "qp_${title}_${colIdx}_${col.firstOrNull()?.videoId}" }) { colIdx, colTracks ->
          Column(
            modifier = Modifier.width(columnWidth),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            colTracks.forEachIndexed { rowIdx, track ->
              val absoluteIndex = colIdx * 4 + rowIdx
              MusicTrackRow(
                track = track,
                isResolving = resolvingVideoId == track.videoId,
                compact = true,
                onClick = { onTrackClick(absoluteIndex) },
                onMoreClick = { onTrackMoreClick(track) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MusicCarouselShelfBlock(
  title: String,
  strapline: String,
  items: List<YouTubeMusicShelfItem>,
  onPlayTrack: (YouTubeVideoItem, List<YouTubeVideoItem>) -> Unit,
  onOpenCollection: (YouTubeMusicCollection) -> Unit,
) {
  val shelfTracks =
    remember(items) {
      items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video }
    }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Column {
      if (strapline.isNotBlank()) {
        Text(
          text = strapline,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      itemsIndexed(items, key = { idx, item ->
        when (item) {
          is YouTubeMusicShelfItem.Track -> "mc_t_${idx}_${item.video.videoId}"
          is YouTubeMusicShelfItem.Collection -> "mc_c_${idx}_${item.collection.browseId}"
        }
      }) { _, item ->
        when (item) {
          is YouTubeMusicShelfItem.Track -> {
            MusicCollectionSquareCard(
              title = item.video.title,
              subtitle = item.video.channelName,
              thumbnailUrl = item.video.thumbnailUrl,
              isArtist = false,
              showPlayBadge = true,
              onClick = { onPlayTrack(item.video, shelfTracks) },
            )
          }
          is YouTubeMusicShelfItem.Collection -> {
            MusicCollectionSquareCard(
              title = item.collection.title,
              subtitle = item.collection.subtitle,
              thumbnailUrl = item.collection.thumbnailUrl,
              isArtist = item.collection.isArtist,
              showPlayBadge = false,
              onClick = { onOpenCollection(item.collection) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MusicCollectionSquareCard(
  title: String,
  subtitle: String,
  thumbnailUrl: String,
  isArtist: Boolean,
  showPlayBadge: Boolean,
  onClick: () -> Unit,
) {
  val isCompactPhone = LocalConfiguration.current.screenWidthDp < 600
  val cardSize = if (isCompactPhone) 126.dp else 146.dp
  Column(
    modifier =
      Modifier
        .width(cardSize)
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(
      modifier =
        Modifier
          .size(cardSize)
          .clip(if (isArtist) CircleShape else RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
      if (thumbnailUrl.isNotBlank()) {
        RemoteImage(
          url = thumbnailUrl,
          contentDescription = title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.RoundedFilled.Audiotrack,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
          )
        }
      }
      if (showPlayBadge) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
          modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(30.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.RoundedFilled.PlayArrow,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }
    Text(
      text = title,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.SemiBold,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (subtitle.isNotBlank()) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun MusicTrackRow(
  track: YouTubeVideoItem,
  isResolving: Boolean,
  compact: Boolean = false,
  indexNumber: Int? = null,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f),
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(
            start = if (indexNumber != null) 10.dp else 8.dp,
            end = 4.dp,
            top = if (compact) 6.dp else 8.dp,
            bottom = if (compact) 6.dp else 8.dp,
          ),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (indexNumber != null) {
        Text(
          text = indexNumber.toString(),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.width(20.dp),
        )
      }
      Box(
        modifier =
          Modifier
            .size(if (compact) 48.dp else 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        if (track.thumbnailUrl.isNotBlank()) {
          RemoteImage(
            url = track.thumbnailUrl,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Icon(
            imageVector = Icons.RoundedFilled.Audiotrack,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
          )
        }
        if (isResolving) {
          Box(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          }
        }
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = track.title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val meta =
          buildList {
            if (track.channelName.isNotBlank()) add(track.channelName)
            if (track.durationText.isNotBlank()) add(track.durationText)
            if (!compact && track.viewCountText.isNotBlank()) add(track.viewCountText)
          }.joinToString(" • ")
        if (meta.isNotBlank()) {
          Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      IconButton(onClick = onMoreClick, modifier = Modifier.size(36.dp)) {
        Icon(
          imageVector = Icons.RoundedFilled.MoreVert,
          contentDescription = "Track options",
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
private fun MusicCollectionRow(
  collection: YouTubeMusicCollection,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f),
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier =
          Modifier
            .size(52.dp)
            .clip(if (collection.isArtist) CircleShape else RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        if (collection.thumbnailUrl.isNotBlank()) {
          RemoteImage(
            url = collection.thumbnailUrl,
            contentDescription = collection.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Icon(imageVector = Icons.RoundedFilled.PlaylistPlay, contentDescription = null)
        }
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = collection.title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (collection.subtitle.isNotBlank()) {
          Text(
            text = collection.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun MusicSearchResultsView(
  uiState: YouTubeUiState,
  listState: LazyListState,
  contentTopClearance: Dp,
  bottomClearance: Dp,
  onDismissBanner: () -> Unit,
  onSelectSearchFilter: (YouTubeMusicSearchFilter) -> Unit,
  onPlayTracks: (List<YouTubeVideoItem>, Int, Boolean) -> Unit,
  onOpenCollection: (YouTubeMusicCollection) -> Unit,
  onLoadMore: () -> Unit,
  onOpenTrackMenu: (YouTubeVideoItem) -> Unit,
  onRetry: () -> Unit,
) {
  val searchData = uiState.musicSearchData
  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize(),
    contentPadding =
      PaddingValues(
        start = 14.dp,
        end = 14.dp,
        top = contentTopClearance + 8.dp,
        bottom = bottomClearance,
      ),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    uiState.statusBanner?.let { banner ->
      item(key = "ms_banner") {
        YouTubeStatusBanner(banner = banner, onDismiss = onDismissBanner)
      }
    }

    item(key = "ms_filters") {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(YouTubeMusicSearchFilter.entries, key = { it.name }) { filter ->
          FilterChip(
            selected = uiState.musicSearchFilter == filter,
            onClick = { onSelectSearchFilter(filter) },
            label = { Text(filter.label) },
          )
        }
      }
    }

    if (uiState.isLoading) {
      item(key = "ms_loading") {
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      }
      return@LazyColumn
    }

    if (uiState.errorMessage != null && (searchData == null || (searchData.topResult == null && searchData.shelves.isEmpty()))) {
      item(key = "ms_error") {
        Column(
          modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = uiState.errorMessage,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Button(onClick = onRetry) { Text("Retry") }
        }
      }
      return@LazyColumn
    }

    searchData?.topResult?.let { top ->
      item(key = "ms_top_result_hdr") {
        Text(
          text = "Top result",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
      }
      item(key = "ms_top_result") {
        when (top) {
          is YouTubeMusicShelfItem.Track -> {
            MusicTrackRow(
              track = top.video,
              isResolving = uiState.musicResolvingVideoId == top.video.videoId,
              onClick = { onPlayTracks(listOf(top.video), 0, false) },
              onMoreClick = { onOpenTrackMenu(top.video) },
            )
          }
          is YouTubeMusicShelfItem.Collection -> {
            MusicCollectionRow(
              collection = top.collection,
              onClick = { onOpenCollection(top.collection) },
            )
          }
        }
      }
    }

    searchData?.shelves?.forEach { shelf ->
      item(key = "ms_hdr_${shelf.id}") {
        val shelfTracks =
          remember(shelf.items) {
            shelf.items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video }
          }
        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = shelf.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          if (shelfTracks.size > 1) {
            TextButton(onClick = { onPlayTracks(shelfTracks, 0, false) }) {
              Text("Play all")
            }
          }
        }
      }
      val shelfTracks = shelf.items.mapNotNull { (it as? YouTubeMusicShelfItem.Track)?.video }
      itemsIndexed(shelf.items, key = { idx, item -> "ms_${shelf.id}_$idx" }) { _, item ->
        when (item) {
          is YouTubeMusicShelfItem.Track -> {
            val tIdx = shelfTracks.indexOfFirst { it.videoId == item.video.videoId }.coerceAtLeast(0)
            MusicTrackRow(
              track = item.video,
              isResolving = uiState.musicResolvingVideoId == item.video.videoId,
              onClick = { onPlayTracks(shelfTracks, tIdx, false) },
              onMoreClick = { onOpenTrackMenu(item.video) },
            )
          }
          is YouTubeMusicShelfItem.Collection -> {
            MusicCollectionRow(
              collection = item.collection,
              onClick = { onOpenCollection(item.collection) },
            )
          }
        }
      }
    }

    if (uiState.isLoadingMore || searchData?.continuationToken != null) {
      item(key = "ms_load_more") {
        ChannelLoadMoreFooter(
          isLoadingMore = uiState.isLoadingMore,
          label = "Load more results",
          onLoadMore = onLoadMore,
        )
      }
    }
  }
}

@Composable
private fun MusicCollectionDetailView(
  collection: YouTubeMusicCollection,
  detail: YouTubeMusicCollectionDetail?,
  isLoading: Boolean,
  isLoadingMore: Boolean,
  resolvingVideoId: String?,
  listState: LazyListState,
  contentTopClearance: Dp,
  bottomClearance: Dp,
  onBack: () -> Unit,
  onPlayTracks: (List<YouTubeVideoItem>, Int, Boolean) -> Unit,
  onOpenCollection: (YouTubeMusicCollection) -> Unit,
  onLoadMore: () -> Unit,
  onOpenTrackMenu: (YouTubeVideoItem) -> Unit,
) {
  val tracks = detail?.tracks.orEmpty()
  val related = detail?.relatedCollections.orEmpty()
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val isCompactPhone = screenWidthDp < 600
  val isNarrowPhone = screenWidthDp < 420
  val horizontalPad = if (isCompactPhone) 12.dp else 16.dp
  val artSize = if (isNarrowPhone) 88.dp else 108.dp

  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize(),
    contentPadding =
      PaddingValues(
        start = horizontalPad,
        end = horizontalPad,
        top = contentTopClearance + 8.dp,
        bottom = bottomClearance,
      ),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item(key = "mcd_header") {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          IconButton(onClick = onBack) {
            Icon(imageVector = Icons.RoundedFilled.ArrowBack, contentDescription = "Back")
          }
          Text(
            text = if (collection.isArtist) "Artist" else if (collection.isAlbum) "Album" else "Playlist",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(if (isNarrowPhone) 12.dp else 14.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier =
              Modifier
                .size(artSize)
                .clip(if (collection.isArtist) CircleShape else RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
          ) {
            val cover = collection.thumbnailUrl.ifBlank { tracks.firstOrNull()?.thumbnailUrl.orEmpty() }
            if (cover.isNotBlank()) {
              RemoteImage(
                url = cover,
                contentDescription = collection.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Icon(
                imageVector = Icons.RoundedFilled.Audiotrack,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
              )
            }
          }
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = collection.title,
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            if (collection.subtitle.isNotBlank()) {
              Text(
                text = collection.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (tracks.isNotEmpty()) {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = { onPlayTracks(tracks, 0, false) },
                  modifier = Modifier.heightIn(min = 36.dp),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                  Icon(imageVector = Icons.RoundedFilled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Play", maxLines = 1)
                }
                OutlinedButton(
                  onClick = { onPlayTracks(tracks, 0, true) },
                  modifier = Modifier.heightIn(min = 36.dp),
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                  Icon(imageVector = Icons.RoundedFilled.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Shuffle", maxLines = 1)
                }
              }
            }
          }
        }
      }
    }

    if (isLoading && tracks.isEmpty()) {
      item(key = "mcd_loading") {
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 42.dp), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      }
    }

    if (tracks.isNotEmpty()) {
      itemsIndexed(tracks, key = { idx, t -> "mcd_t_${idx}_${t.videoId}" }) { idx, track ->
        MusicTrackRow(
          track = track,
          isResolving = resolvingVideoId == track.videoId,
          indexNumber = idx + 1,
          onClick = { onPlayTracks(tracks, idx, false) },
          onMoreClick = { onOpenTrackMenu(track) },
        )
      }
    }

    if (related.isNotEmpty()) {
      item(key = "mcd_related_hdr") {
        Text(
          text = "Albums & Releases",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
      item(key = "mcd_related_row") {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          items(related, key = { it.browseId }) { rel ->
            MusicCollectionSquareCard(
              title = rel.title,
              subtitle = rel.subtitle,
              thumbnailUrl = rel.thumbnailUrl,
              isArtist = rel.isArtist,
              showPlayBadge = false,
              onClick = { onOpenCollection(rel) },
            )
          }
        }
      }
    }

    if (isLoadingMore || detail?.continuationToken != null) {
      item(key = "mcd_load_more") {
        ChannelLoadMoreFooter(
          isLoadingMore = isLoadingMore,
          label = "Load more songs",
          onLoadMore = onLoadMore,
        )
      }
    }
  }
}
