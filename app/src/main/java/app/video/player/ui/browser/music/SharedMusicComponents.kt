/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.ui.browser.music

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.video.player.R
import app.video.player.preferences.AudioPreferences
import app.video.player.preferences.MusicPlayingIndicatorStyle
import app.video.player.preferences.BrowserPreferences
import app.video.player.preferences.VideoSwipeAction
import app.video.player.preferences.preference.collectAsState
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.browser.cards.SelectionIndicator
import app.video.player.ui.browser.cards.VideoSwipeSurface
import app.video.player.ui.browser.cards.animatedSelectionColor
import app.video.player.ui.browser.cards.MediaSelectionNeighbors
import app.video.player.ui.browser.cards.rememberMediaSelectionShape
import app.video.player.ui.icons.AppIcon
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.AnimatedIcon
import app.video.player.ui.browser.cards.mediaCardClickable
import app.video.player.ui.icons.Icons
import app.video.player.ui.player.controls.components.tvFocusHighlight
import app.video.player.ui.player.controls.components.tvContextMenu
import app.video.player.ui.player.controls.components.tvFocusGroup
import app.video.player.ui.tv.tvFocusMemory
import app.video.player.ui.player.PlaybackSession
import app.video.player.ui.player.controls.components.MiniAudioVisualizer
import app.video.player.ui.player.controls.components.MusicPlayingArtworkIndicator
import app.video.player.ui.player.controls.components.MusicPlayingStatusRow
import app.video.player.domain.media.model.Video
import app.video.player.domain.thumbnail.ThumbnailRepository
import app.video.player.domain.thumbnail.getArtwork
import app.video.player.ui.theme.AppShapeScale
import org.koin.compose.koinInject

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SharedMusicTrackListItem(
  title: String,
  subtitle: String? = null,
  artworkUrl: String? = null,
  albumArtUri: Uri? = null,
  durationSeconds: Long? = null,
  trailingText: String? = null,
  isPlaying: Boolean = false,
  isSelected: Boolean = false,
  selectionNeighbors: MediaSelectionNeighbors = MediaSelectionNeighbors(),
  fallbackIcon: AppIcon = Icons.RoundedFilled.Audiotrack,
  isCircular: Boolean = false,
  coverArtSizeDp: Int = 48,
  isFavorite: Boolean = false,
  onFavoriteClick: (() -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  swipeIdentity: String = title,
  isWatched: Boolean? = null,
  onSwipeAction: ((VideoSwipeAction) -> Unit)? = null,
  audioSong: MusicSong? = null,
  shape: Shape? = null,
  containerColor: Color? = null,
) {
  val selectionShape = rememberMediaSelectionShape(isSelected, false, selectionNeighbors)
  val cardShape = if (!isSelected && shape != null) shape else selectionShape
  val preferences = koinInject<BrowserPreferences>()
  val leftAction by preferences.videoSwipeLeft.collectAsState()
  val rightAction by preferences.videoSwipeRight.collectAsState()
  VideoSwipeSurface(
    identity = swipeIdentity,
    leftAction = leftAction,
    rightAction = rightAction,
    isWatched = isWatched,
    enabled = !isSelected && onSwipeAction != null,
    onAction = onSwipeAction,
    modifier = modifier
      .fillMaxWidth()
      .tvFocusHighlight(cardShape, focusedScale = 1.03f)
      .clip(cardShape)
      .then(
        if (isPlaying && !isSelected) {
          Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), cardShape)
        } else Modifier
      )
      .tvContextMenu(onLongClick)
      .semantics { selected = isSelected }
      .mediaCardClickable(onClick = onClick, onLongClick = onLongClick),
    shape = cardShape,
    colors = CardDefaults.cardColors(
      containerColor = animatedSelectionColor(
        selected = isSelected,
        unselectedColor =
          if (isPlaying) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
          else containerColor ?: MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0f),
      ),
      contentColor = MaterialTheme.colorScheme.onSurface,
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .padding(horizontal = 12.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val itemArtSize = if (isCircular) (coverArtSizeDp * 1.3f).toInt().coerceAtLeast(48).dp else coverArtSizeDp.dp
      Box(
        modifier = Modifier
          .size(itemArtSize)
          .clip(if (isCircular) CircleShape else AppShapeScale.medium)
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        when {
          !artworkUrl.isNullOrBlank() -> {
            RemoteImage(
              maxDimensionPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                itemArtSize.roundToPx() * if (isCircular) 2 else 1
              },
              url = artworkUrl,
              contentDescription = title,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          }
          albumArtUri != null || audioSong != null -> {
            LocalAlbumArtImage(
              uri = albumArtUri,
              audioSong = audioSong,
              contentDescription = title,
              modifier = Modifier.fillMaxSize(),
            )
          }
          else -> {
            Icon(
              imageVector = fallbackIcon,
              contentDescription = null,
              tint = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(if (isCircular) 28.dp else 20.dp),
            )
          }
        }

        if (isPlaying && !isSelected) {
          val audioPreferences = koinInject<AudioPreferences>()
          val indicatorStyle by audioPreferences.musicPlayingIndicatorStyle.collectAsState()
          val paused by PlaybackSession.propBoolean["pause"].collectAsState()
          val isPlaybackActive = paused != true
          MusicPlayingArtworkIndicator(
            style = indicatorStyle,
            isPlaybackActive = isPlaybackActive,
            compact = true,
          )
        }
        SelectionIndicator(
          selected = isSelected,
          modifier = Modifier.align(if (isCircular) Alignment.Center else Alignment.TopEnd).padding(4.dp),
        )
      }

      Spacer(modifier = Modifier.width(14.dp))

      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = title,
            style = if (isPlaying) MaterialTheme.typography.bodyLargeEmphasized else MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (isPlaying) {
            Surface(
              shape = RoundedCornerShape(4.dp),
              color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
            ) {
              Text(
                text = "PLAYING",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
              )
            }
          }
        }
        val audioFormatBadge = remember(audioSong?.path) {
          val ext = audioSong?.path?.substringAfterLast('.', "")?.uppercase().orEmpty()
          when (ext) {
            "FLAC", "WAV", "ALAC" -> "FLAC"
            "OPUS", "OGG" -> "OPUS"
            "M4A", "AAC" -> "AAC"
            "MP3" -> "320K"
            else -> ext.takeIf { it.length in 2..4 }
          }
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (!subtitle.isNullOrBlank()) {
            Text(
              text = subtitle,
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              color = if (isPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.weight(1f, fill = false),
            )
          }
          if (audioFormatBadge != null) {
            Surface(
              shape = RoundedCornerShape(4.dp),
              color = if (audioFormatBadge == "FLAC" || audioFormatBadge == "WAV" || audioFormatBadge == "ALAC") {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
              } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
              },
            ) {
              Text(
                text = audioFormatBadge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (audioFormatBadge == "FLAC" || audioFormatBadge == "WAV" || audioFormatBadge == "ALAC") {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
              )
            }
          }
        }
      }

      if (durationSeconds != null && durationSeconds > 0) {
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = DateUtils.formatElapsedTime(durationSeconds),
          style = MaterialTheme.typography.labelMedium,
          color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else if (!trailingText.isNullOrBlank()) {
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = trailingText,
          style = MaterialTheme.typography.labelMedium,
          color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (onFavoriteClick != null) {
        Spacer(modifier = Modifier.width(4.dp))
        IconButton(
          onClick = onFavoriteClick,
          modifier = Modifier.size(48.dp).tvFocusHighlight(CircleShape, clipToShape = false),
        ) {
          AnimatedIcon(
            imageVector = if (isFavorite) Icons.RoundedFilled.Favorite else Icons.RoundedFilled.FavoriteBorder,
            contentDescription = stringResource(
              if (isFavorite) R.string.generic_remove_from_favorites else R.string.notification_add_to_favorites,
            ),
            tint = if (isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
          )
        }
      }

      if (trailingContent != null) {
        Spacer(modifier = Modifier.width(4.dp))
        trailingContent()
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SharedMusicGridCard(
  title: String,
  subtitle: String? = null,
  thirdLine: String? = null,
  artworkUrl: String? = null,
  albumArtUri: Uri? = null,
  fallbackIcon: AppIcon = Icons.RoundedFilled.Audiotrack,
  isCircular: Boolean = false,
  cardWidth: Dp? = null,
  isSelected: Boolean = false,
  selectionNeighbors: MediaSelectionNeighbors = MediaSelectionNeighbors(),
  isPlaying: Boolean = false,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val cardShape = rememberMediaSelectionShape(isSelected, true, selectionNeighbors)
  Card(
    modifier = modifier
      .then(if (cardWidth != null) Modifier.width(cardWidth) else Modifier.fillMaxWidth())
      .tvFocusHighlight(cardShape, focusedScale = 1.03f)
      .clip(cardShape)
      .semantics { selected = isSelected }
      .tvContextMenu(onLongClick)
      .mediaCardClickable(onClick = onClick, onLongClick = onLongClick),
    shape = cardShape,
    colors = CardDefaults.cardColors(
      containerColor = animatedSelectionColor(
        selected = isSelected,
        unselectedColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isPlaying) 0.35f else 0f),
      ),
    )
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(if (isCircular) 8.dp else 5.dp),
      horizontalAlignment = if (isCircular) Alignment.CenterHorizontally else Alignment.Start,
    ) {
      val audioPreferences = koinInject<AudioPreferences>()
      val indicatorStyle by audioPreferences.musicPlayingIndicatorStyle.collectAsState()
      val paused by PlaybackSession.propBoolean["pause"].collectAsState()
      val isPlaybackActive = paused != true

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(1f)
          .clip(if (isCircular) CircleShape else AppShapeScale.medium)
          .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
      ) {
        when {
          !artworkUrl.isNullOrBlank() -> {
            RemoteImage(
              url = artworkUrl,
              contentDescription = title,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          }
          albumArtUri != null -> {
            LocalAlbumArtImage(
              uri = albumArtUri,
              contentDescription = title,
              modifier = Modifier.fillMaxSize(),
            )
          }
          else -> {
            Icon(
              imageVector = fallbackIcon,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(if (isCircular) 48.dp else 36.dp),
            )
          }
        }

        SelectionIndicator(isSelected, Modifier.align(Alignment.TopEnd).padding(6.dp))
        if (isPlaying && !isSelected) {
          MusicPlayingArtworkIndicator(
            style = indicatorStyle,
            isPlaybackActive = isPlaybackActive,
          )
        }
      }

      Spacer(modifier = Modifier.height(if (isCircular) 8.dp else 6.dp))

      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isCircular) Alignment.CenterHorizontally else Alignment.Start,
      ) {
        Text(
          text = title,
          style = if (isCircular) MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
          else MaterialTheme.typography.bodyLarge.copy(
            fontWeight = if (isPlaying) FontWeight.ExtraBold else FontWeight.Bold
          ),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
          textAlign = if (isCircular) TextAlign.Center else TextAlign.Start,
          modifier = Modifier.fillMaxWidth(),
        )

        if (!subtitle.isNullOrBlank()) {
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (isPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = if (isCircular) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
          )
        }

        if (isPlaying && indicatorStyle == MusicPlayingIndicatorStyle.CornerEqChip) {
          MusicPlayingStatusRow(
            isPlaybackActive = isPlaybackActive,
            modifier = Modifier.padding(top = 2.dp),
          )
        }

        if (!thirdLine.isNullOrBlank()) {
          Text(
            text = thirdLine,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            textAlign = if (isCircular) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SharedMusicSectionHeader(
  title: String,
  modifier: Modifier = Modifier,
  onSeeAllClick: (() -> Unit)? = null,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = title,
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.titleLargeEmphasized,
      color = MaterialTheme.colorScheme.onSurface,
    )
    if (onSeeAllClick != null) {
      TextButton(modifier = Modifier.tvFocusHighlight(CircleShape, clipToShape = false), onClick = onSeeAllClick) {
        Text(stringResource(R.string.profile_view_all))
      }
    }
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> SharedCompactTrackGridSection(
  title: String,
  tracks: List<T>,
  getId: (T) -> String,
  getTitle: (T) -> String,
  getSubtitle: (T) -> String,
  getArtworkUrl: (T) -> String?,
  onTrackClick: (T) -> Unit,
  modifier: Modifier = Modifier,
  onSeeAllClick: (() -> Unit)? = null,
) {
  val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
  val rowsCount = when {
    tracks.size >= 6 -> 3
    tracks.size >= 3 -> 2
    else -> 1
  }
  val textHeight = with(LocalDensity.current) {
    MaterialTheme.typography.bodyMedium.lineHeight.toDp() + MaterialTheme.typography.bodySmall.lineHeight.toDp()
  }
  val rowHeight = maxOf(if (isLandscape) 70.dp else 64.dp, textHeight + 16.dp)
  val itemWidth = if (isLandscape) 320.dp else 280.dp
  val gridHeight = rowHeight * rowsCount + 12.dp * (rowsCount - 1)

  Column(modifier = modifier) {
    SharedMusicSectionHeader(
      title = title,
      onSeeAllClick = onSeeAllClick,
    )
    LazyHorizontalGrid(
      rows = GridCells.Fixed(rowsCount),
      modifier = Modifier
        .tvFocusGroup()
        .height(gridHeight)
        .padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      items(tracks, key = { getId(it) }) { track ->
        val artworkUrl = getArtworkUrl(track)
        Row(
          modifier = Modifier
            .width(itemWidth)
            .tvFocusMemory(listOf(title, getId(track)))
            .tvFocusHighlight(MaterialTheme.shapes.medium, clipToShape = false)
            .clip(MaterialTheme.shapes.medium)
            .mediaCardClickable(onClick = { onTrackClick(track) }),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .size(56.dp)
              .clip(MaterialTheme.shapes.small)
              .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
          ) {
            if (!artworkUrl.isNullOrBlank()) {
              RemoteImage(
                maxDimensionPx = 256,
                url = artworkUrl,
                contentDescription = getTitle(track),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Icon(
                imageVector = Icons.RoundedFilled.Audiotrack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
              )
            }
          }
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = getTitle(track),
              style = MaterialTheme.typography.bodyMediumEmphasized,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val subtitle = getSubtitle(track)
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
      }
    }
  }
}

@Composable
fun <T> SharedMusicCarouselSection(
  title: String,
  items: List<T>,
  getId: (T) -> String,
  getTitle: (T) -> String,
  getSubtitle: (T) -> String,
  getArtworkUrl: (T) -> String?,
  onClick: (T) -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: ((T) -> Unit)? = null,
  onSeeAllClick: (() -> Unit)? = null,
  isCircular: Boolean = false,
  cardWidth: Dp = if (isCircular) 130.dp else 140.dp,
  fallbackIcon: AppIcon = if (isCircular) Icons.RoundedFilled.Person else Icons.RoundedFilled.Audiotrack,
  getFallbackIcon: ((T) -> AppIcon)? = null,
) {
  Column(modifier = modifier) {
    SharedMusicSectionHeader(
      title = title,
      onSeeAllClick = onSeeAllClick,
    )
    LazyRow(
      modifier = Modifier.tvFocusGroup(),
      horizontalArrangement = Arrangement.spacedBy(if (isCircular) 16.dp else 12.dp),
      contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
      items(items, key = { getId(it) }) { item ->
        SharedMusicGridCard(
          modifier = Modifier.tvFocusMemory(listOf(title, getId(item))),
          title = getTitle(item),
          subtitle = getSubtitle(item),
          artworkUrl = getArtworkUrl(item),
          fallbackIcon = getFallbackIcon?.invoke(item) ?: fallbackIcon,
          isCircular = isCircular,
          cardWidth = cardWidth,
          onClick = { onClick(item) },
          onLongClick = onLongClick?.let { { it(item) } },
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SharedMusicDetailHeader(
  title: String,
  subtitle: String? = null,
  itemCountText: String? = null,
  artworkUrl: String? = null,
  fallbackIcon: AppIcon = Icons.RoundedFilled.Audiotrack,
  isCircular: Boolean = false,
  onPlayAll: (() -> Unit)? = null,
  onShuffle: (() -> Unit)? = null,
  trailingAction: (@Composable () -> Unit)? = null,
  playButtonText: String = stringResource(R.string.ui_play),
  modifier: Modifier = Modifier,
  playbackEnabled: Boolean = true,
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(88.dp)
          .clip(if (isCircular) CircleShape else MaterialTheme.shapes.large)
          .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        if (!artworkUrl.isNullOrBlank()) {
          RemoteImage(
            maxDimensionPx = 512,
            url = artworkUrl,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Icon(
            imageVector = fallbackIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(32.dp),
          )
        }
      }

      Spacer(modifier = Modifier.width(14.dp))

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.headlineSmallEmphasized,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (!itemCountText.isNullOrBlank()) {
          Text(
            text = itemCountText,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      if (trailingAction != null) {
        trailingAction()
      }
    }

    if (onPlayAll != null || onShuffle != null) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (onPlayAll != null) {
          Button(
            onClick = onPlayAll,
            enabled = playbackEnabled,
            modifier = (if (onShuffle != null) Modifier.weight(1f) else Modifier.fillMaxWidth()).tvFocusHighlight(CircleShape, clipToShape = false),
            shapes = ButtonDefaults.shapes(),
          ) {
            Icon(Icons.RoundedFilled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(playButtonText, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }

        if (onShuffle != null) {
          FilledTonalButton(
            onClick = onShuffle,
            enabled = playbackEnabled,
            modifier = (if (onPlayAll != null) Modifier.weight(1f) else Modifier.fillMaxWidth()).tvFocusHighlight(CircleShape, clipToShape = false),
            shapes = ButtonDefaults.shapes(),
          ) {
            Icon(Icons.RoundedFilled.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.btn_label_shuffle), maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
  }
}

@Composable
fun LocalAlbumArtImage(
  uri: Uri?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  audioSong: MusicSong? = null,
) {
  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val revision by thumbnailRepository.cacheRevision.collectAsState()
  val generator by koinInject<BrowserPreferences>().thumbnailGenerator.collectAsState()
  val video = remember(audioSong) { audioSong?.toVideo() }
  val density = LocalDensity.current
  BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
    val widthPx = with(density) { if (maxWidth.value.isFinite()) maxWidth.roundToPx().coerceAtLeast(1) else 256 }
    val heightPx = with(density) { if (maxHeight.value.isFinite()) maxHeight.roundToPx().coerceAtLeast(1) else 256 }
    var retainedBitmap by remember(video, uri, generator, revision) {
      mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    var bitmap by remember(video, uri, widthPx, heightPx, generator, revision) {
      mutableStateOf(video?.let { thumbnailRepository.peekThumbnailFromMemory(it, widthPx, heightPx) }?.asImageBitmap() ?: retainedBitmap)
    }
    LaunchedEffect(video, uri, widthPx, heightPx, generator, revision) {
      val loaded = if (video != null) {
        thumbnailRepository.getThumbnail(video, widthPx, heightPx)
      } else {
        thumbnailRepository.getArtwork(uri?.toString(), widthPx = widthPx, heightPx = heightPx)
      }
      bitmap = loaded?.asImageBitmap()
      retainedBitmap = bitmap
    }

    val loaded = bitmap
    if (loaded != null) {
      val bmpAspect = loaded.width.toFloat() / loaded.height.toFloat()
      val aspectMismatch = kotlin.math.abs(bmpAspect - 1f) > 0.18f
      if (aspectMismatch) {
        Image(
          bitmap = loaded,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize().blur(14.dp).alpha(0.55f),
        )
        Image(
          bitmap = loaded,
          contentDescription = contentDescription,
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Image(
          bitmap = loaded,
          contentDescription = contentDescription,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
    } else {
      Icon(
        imageVector = Icons.RoundedFilled.Audiotrack,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp),
      )
    }
  }
}

private fun MusicSong.toVideo(): Video {
  return Video(
    id = id,
    title = title,
    displayName = title,
    path = path,
    uri = uri,
    duration = durationMs,
    durationFormatted = DateUtils.formatElapsedTime(durationMs / 1000),
    size = size,
    sizeFormatted = "",
    dateModified = dateModified,
    dateAdded = dateAdded,
    mimeType = "audio/*",
    bucketId = "",
    bucketDisplayName = "",
    width = 0,
    height = 0,
    fps = 0f,
    resolution = "",
    isAudio = true,
    artist = artist,
  )
}
