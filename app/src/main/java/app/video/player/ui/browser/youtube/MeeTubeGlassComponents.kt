/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser.youtube

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import app.video.player.ui.theme.AppMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.video.player.R
import app.video.player.data.youtube.SponsorBlockSegmentDto
import app.video.player.data.youtube.YouTubeChannelSubscription
import app.video.player.data.youtube.YouTubeComment
import app.video.player.data.youtube.YouTubeFeedCategory
import app.video.player.data.youtube.YouTubePlaylist
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeStreamResult
import app.video.player.data.youtube.YouTubeTabConfig
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.data.youtube.YouTubeViewMode
import app.video.player.data.youtube.YouTubeWatchProgress
import app.video.player.domain.download.AppDownload
import app.video.player.domain.download.AppDownloadStatus
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.icons.AppIcon
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.liquidglass.playerGlassSurface
import com.kyant.backdrop.Backdrop
import com.kyant.shapes.Capsule
import kotlin.math.absoluteValue

private val AvatarGradients =
  listOf(
    listOf(Color(0xFF4F8BFF), Color(0xFF1A46A0)),
    listOf(Color(0xFF3F8CFF), Color(0xFF1A46A0)),
    listOf(Color(0xFF9C42F4), Color(0xFF512DA8)),
    listOf(Color(0xFF00BFA5), Color(0xFF00695C)),
    listOf(Color(0xFFFF8F00), Color(0xFFE65100)),
    listOf(Color(0xFFE91E63), Color(0xFF880E4F)),
  )

@Composable
internal fun MeeTubeSubscriptionsStrip(
  subscriptions: List<YouTubeChannelSubscription>,
  channelAvatars: Map<String, String>,
  selectedChannelId: String?,
  onSelectChannel: (String?) -> Unit,
  onRemoveChannel: (String) -> Unit,
) {
  if (subscriptions.isEmpty()) return
  val isCompactPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
  val avatarSize = if (isCompactPhone) 44.dp else 48.dp
  val itemWidth = if (isCompactPhone) 56.dp else 64.dp
  LazyRow(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    contentPadding = PaddingValues(horizontal = if (isCompactPhone) 12.dp else 16.dp, vertical = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(if (isCompactPhone) 10.dp else 14.dp),
  ) {
        item(key = "all_subs") {
          val selected = selectedChannelId == null
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
              Modifier
                .width(itemWidth)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectChannel(null) }
                .padding(vertical = 2.dp),
          ) {
            Box(
              modifier =
                Modifier
                  .size(avatarSize)
                  .clip(CircleShape)
                  .background(
                    if (selected) {
                      MaterialTheme.colorScheme.primaryContainer
                    } else {
                      MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                  ).border(
                    width = if (selected) 2.dp else 1.dp,
                    color =
                      if (selected) {
                        MaterialTheme.colorScheme.primary
                      } else {
                        MaterialTheme.colorScheme.outlineVariant
                      },
                    shape = CircleShape,
                  ),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Subscriptions,
                contentDescription = "All",
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp),
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = "All (${subscriptions.size})",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        items(subscriptions, key = { it.channelId }) { sub ->
          val selected = selectedChannelId == sub.channelId
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
              Modifier
                .width(itemWidth)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectChannel(sub.channelId) }
                .padding(vertical = 2.dp),
          ) {
            Box {
              MeeTubeChannelAvatar(
                name = sub.name,
                channelId = sub.channelId,
                avatarUrl = channelAvatars[sub.channelId] ?: sub.avatarUrl,
                size = avatarSize,
                highlighted = selected,
              )
              if (selected) {
                Box(
                  modifier =
                    Modifier
                      .align(Alignment.TopEnd)
                      .size(18.dp)
                      .clip(CircleShape)
                      .background(MaterialTheme.colorScheme.surface)
                      .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f), CircleShape)
                      .clickable { onRemoveChannel(sub.channelId) },
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Close,
                    contentDescription = "Unsubscribe",
                    modifier = Modifier.size(11.dp),
                  )
                }
              }
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = sub.name,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
              color =
                if (selected) {
                  MaterialTheme.colorScheme.onSurface
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
}

@Composable
internal fun MeeTubeChannelAvatar(
  name: String,
  channelId: String,
  avatarUrl: String? = null,
  size: Dp = 38.dp,
  highlighted: Boolean = false,
) {
  val palette =
    remember(channelId, name) {
      val seed = (channelId.ifBlank { name }).hashCode().absoluteValue
      AvatarGradients[seed % AvatarGradients.size]
    }
  val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
  Box(
    modifier =
      Modifier
        .size(size)
        .clip(CircleShape)
        .background(Brush.linearGradient(palette))
        .then(
          if (highlighted) {
            Modifier.border(2.dp, Color.White, CircleShape)
          } else {
            Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
          },
        ),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = initial,
      color = Color.White,
      fontWeight = FontWeight.Bold,
      fontSize = (size.value * 0.42f).sp,
    )
    if (!avatarUrl.isNullOrBlank()) {
      RemoteImage(
        url = avatarUrl,
        contentDescription = name,
        contentScale = ContentScale.Crop,
        maxDimensionPx = 256,
        modifier = Modifier.fillMaxSize().clip(CircleShape),
      )
    }
  }
}

private val CompactVideoCardShape = RoundedCornerShape(16.dp)
private val RegularVideoCardShape = RoundedCornerShape(18.dp)

@Composable
internal fun MeeTubeVideoCard(
  video: YouTubeVideoItem,
  isSaved: Boolean,
  compact: Boolean,
  channelAvatarUrl: String? = null,
  watchProgress: YouTubeWatchProgress? = null,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  onToggleSave: () -> Unit,
) {
  val cardShape = if (compact) CompactVideoCardShape else RegularVideoCardShape
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(cardShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f))
        .border(
          width = 0.75.dp,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
          shape = cardShape,
        ).clickable(onClick = onClick),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .aspectRatio(16f / 9f),
    ) {
      RemoteImage(
        url = video.thumbnailUrl,
        contentDescription = video.title,
        contentScale = ContentScale.Crop,
        maxDimensionPx = 512,
        modifier = Modifier.fillMaxSize(),
      )

      // Top-right frosted quick-save icon (MeeTube card style)
      Box(
        modifier =
          Modifier
            .align(Alignment.TopEnd)
            .padding(8.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.56f))
            .border(0.75.dp, Color.White.copy(alpha = 0.2f), CircleShape)
            .clickable(onClick = onToggleSave),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Bookmark,
          contentDescription = "Save",
          tint = if (isSaved) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.9f),
          modifier = Modifier.size(16.dp),
        )
      }

      if (video.badgeLabel().isNotBlank()) {
        MeeTubeDurationBadge(
          durationText = video.badgeLabel(),
          isLive = video.isLive,
          isUpcoming = video.isUpcoming,
          modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        )
      }

      MeeTubeThumbnailProgressBar(
        watchProgress = watchProgress,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
      )
    }

    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(start = if (compact) 10.dp else 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (!compact) {
        MeeTubeChannelAvatar(
          name = video.channelName,
          channelId = video.channelId,
          avatarUrl = channelAvatarUrl ?: video.channelAvatarUrl,
          size = 38.dp,
        )
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = video.title,
          style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        val timeOrStatus = if (video.isUpcoming && video.upcomingText.isNotBlank()) video.upcomingText else video.uploadedText
        val meta =
          listOf(video.channelName, video.viewCountText, timeOrStatus)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" • ")
        Text(
          text = meta,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(
        onClick = onMoreClick,
        modifier = Modifier.size(34.dp),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.MoreVert,
          contentDescription = "Watch details & quality",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

@Composable
internal fun MeeTubePlaylistGridCard(
  playlist: YouTubePlaylist,
  onClick: () -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(CompactVideoCardShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f))
        .border(
          width = 0.75.dp,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
          shape = CompactVideoCardShape,
        ).clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
    ) {
      val cover = playlist.thumbnailUrl.ifBlank { playlist.videos.firstOrNull()?.thumbnailUrl.orEmpty() }
      if (cover.isNotBlank()) {
        RemoteImage(
          url = cover,
          contentDescription = playlist.title,
          contentScale = ContentScale.Crop,
          maxDimensionPx = 512,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
          modifier = Modifier.fillMaxSize(),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.RoundedFilled.PlaylistPlay,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(34.dp),
            )
          }
        }
      }
      Box(
        modifier =
          Modifier
            .align(Alignment.BottomEnd)
            .padding(8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.PlaylistPlay,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(14.dp),
          )
          Text(
            text = playlist.videoCountText.ifBlank { "Playlist" },
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
          )
        }
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = playlist.title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val meta =
        listOf(
          playlist.channelName,
          playlist.videoCountText.takeIf { it.isNotBlank() } ?: "View full playlist",
        ).filter { it.isNotBlank() }.joinToString(" • ")
      Text(
        text = meta,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun MeeTubeVideoListRow(
  video: YouTubeVideoItem,
  isSaved: Boolean,
  channelAvatarUrl: String? = null,
  watchProgress: YouTubeWatchProgress? = null,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  onToggleSave: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  val isNarrowPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 400
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f))
        .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
        .clickable(onClick = onClick)
        .padding(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(if (isNarrowPhone) 8.dp else 10.dp),
  ) {
    Box(
      modifier =
        Modifier
          .width(if (isNarrowPhone) 124.dp else 146.dp)
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(12.dp)),
    ) {
      RemoteImage(
        url = video.thumbnailUrl,
        contentDescription = video.title,
        contentScale = ContentScale.Crop,
        maxDimensionPx = 512,
        modifier = Modifier.fillMaxSize(),
      )
      if (video.badgeLabel().isNotBlank()) {
        MeeTubeDurationBadge(
          durationText = video.badgeLabel(),
          isLive = video.isLive,
          isUpcoming = video.isUpcoming,
          modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
        )
      }
      MeeTubeThumbnailProgressBar(
        watchProgress = watchProgress,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
      )
    }

    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        text = video.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        MeeTubeChannelAvatar(
          name = video.channelName,
          channelId = video.channelId,
          avatarUrl = channelAvatarUrl ?: video.channelAvatarUrl,
          size = 20.dp,
        )
        Text(
          text = video.channelName,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      val timeOrStatus = if (video.isUpcoming && video.upcomingText.isNotBlank()) video.upcomingText else video.uploadedText
      val meta =
        listOf(video.viewCountText, timeOrStatus)
          .filter { it.isNotBlank() }
          .distinct()
          .joinToString(" • ")
      if (meta.isNotBlank()) {
        Text(
          text = meta,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      IconButton(onClick = onToggleSave, modifier = Modifier.size(34.dp)) {
        Icon(
          imageVector = Icons.RoundedFilled.Bookmark,
          contentDescription = "Save",
          tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
      IconButton(onClick = onMoreClick, modifier = Modifier.size(34.dp)) {
        Icon(
          imageVector = Icons.RoundedFilled.MoreVert,
          contentDescription = "Watch details & quality",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
private fun MeeTubeThumbnailProgressBar(
  watchProgress: YouTubeWatchProgress?,
  modifier: Modifier = Modifier,
) {
  val fraction =
    when {
      watchProgress == null -> 0f
      watchProgress.isWatched -> 1f
      watchProgress.durationSeconds > 0 && watchProgress.positionSeconds > 3 ->
        (watchProgress.positionSeconds.toFloat() / watchProgress.durationSeconds.toFloat()).coerceIn(0.04f, 1f)
      watchProgress.positionSeconds > 5 -> 0.12f
      else -> 0f
    }
  if (fraction <= 0f) return
  Box(
    modifier =
      modifier
        .height(3.dp)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxWidth(fraction)
          .height(3.dp)
          .background(MaterialTheme.colorScheme.primary),
    )
  }
}

private fun formatWatchTimestamp(seconds: Int): String {
  val safe = seconds.coerceAtLeast(0)
  val hrs = safe / 3600
  val mins = (safe % 3600) / 60
  val secs = safe % 60
  return if (hrs > 0) {
    String.format(java.util.Locale.US, "%d:%02d:%02d", hrs, mins, secs)
  } else {
    String.format(java.util.Locale.US, "%d:%02d", mins, secs)
  }
}

private fun YouTubeVideoItem.badgeLabel(): String =
  when {
    isUpcoming -> "UPCOMING"
    isLive -> "LIVE"
    else -> durationText
  }

@Composable
internal fun MeeTubeDurationBadge(
  durationText: String,
  isLive: Boolean,
  modifier: Modifier = Modifier,
  isUpcoming: Boolean = false,
) {
  val backgroundColor =
    when {
      isLive -> MaterialTheme.colorScheme.error
      isUpcoming -> Color(0xFF6D28D9)
      else -> Color.Black.copy(alpha = 0.72f)
    }
  Row(
    modifier =
      modifier
        .clip(RoundedCornerShape(8.dp))
        .background(backgroundColor)
        .border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
        .padding(horizontal = 7.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (isLive) {
      Box(
        modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.White),
      )
    } else if (isUpcoming) {
      Icon(
        imageVector = Icons.RoundedFilled.AccessTime,
        contentDescription = null,
        tint = Color.White,
        modifier = Modifier.size(11.dp),
      )
    }
    Text(
      text = durationText,
      color = Color.White,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
internal fun MeeTubeGlassPillButton(
  text: String,
  icon: AppIcon? = null,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  highlighted: Boolean = false,
  accentColor: Color? = null,
) {
  val bg =
    when {
      highlighted && accentColor != null -> accentColor
      highlighted -> MaterialTheme.colorScheme.primaryContainer
      else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
  val fg =
    when {
      highlighted && accentColor != null -> MaterialTheme.colorScheme.onPrimary
      highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
      else -> MaterialTheme.colorScheme.onSurface
    }
  Row(
    modifier =
      modifier
        .height(38.dp)
        .clip(Capsule())
        .background(bg)
        .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), Capsule())
        .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = fg,
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
    }
    Text(
      text = text,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      color = fg,
      maxLines = 1,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MeeTubeWatchSheet(
  selected: YouTubeVideoItem,
  channelAvatarUrl: String? = null,
  description: String = "",
  isLoadingDescription: Boolean = false,
  watchProgress: YouTubeWatchProgress? = null,
  comments: List<YouTubeComment> = emptyList(),
  commentsContinuationToken: String? = null,
  isLoadingComments: Boolean = false,
  commentsError: String? = null,
  isSaved: Boolean,
  isSubscribed: Boolean,
  isResolvingStream: Boolean,
  resolveError: String?,
  requiresBotVerification: Boolean,
  resolvedStream: YouTubeStreamResult?,
  sponsorSegments: List<SponsorBlockSegmentDto>,
  config: YouTubeTabConfig,
  resolveAutoQualityOption: (List<YouTubeQualityOption>) -> YouTubeQualityOption?,
  onDismiss: () -> Unit,
  onRetry: () -> Unit,
  onVerifyClick: () -> Unit,
  onPlayQuality: (YouTubeVideoItem, YouTubeQualityOption) -> Unit,
  onDownloadQuality: (YouTubeVideoItem, YouTubeQualityOption) -> Unit,
  onLoadComments: () -> Unit,
  onToggleSave: () -> Unit,
  onToggleSubscribe: () -> Unit,
  onAddToPlaylist: (() -> Unit)? = null,
  onOpenRelated: (YouTubeVideoItem) -> Unit,
) {
  var showDownloadPicker by remember(selected.videoId) { mutableStateOf(false) }
  val reduceMotion = AppMotion.shouldReduceMotion()

  val isCompactPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = if (isCompactPhone) 14.dp else 18.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Video Header Preview (MeeTube watch card look)
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
      ) {
        Crossfade(
          targetState = selected.thumbnailUrl,
          animationSpec = tween(if (reduceMotion) 0 else 240),
          label = "watchSheetHeroThumbnail",
        ) { thumbUrl ->
          RemoteImage(
            url = thumbUrl,
            contentDescription = selected.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        }
        if (watchProgress?.isWatched == true) {
          MeeTubeDurationBadge(
            durationText = "Watched",
            isLive = false,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
          )
        }
        if (selected.badgeLabel().isNotBlank()) {
          MeeTubeDurationBadge(
            durationText = selected.badgeLabel(),
            isLive = selected.isLive,
            isUpcoming = selected.isUpcoming,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
          )
        }
        MeeTubeThumbnailProgressBar(
          watchProgress = watchProgress,
          modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        )
      }

      Text(
        text = selected.title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )

      val selectedTimeOrStatus = if (selected.isUpcoming && selected.upcomingText.isNotBlank()) selected.upcomingText else selected.uploadedText
      val statsText = listOf(selected.viewCountText, selectedTimeOrStatus).filter { it.isNotBlank() }.distinct().joinToString(" • ")
      if (statsText.isNotBlank()) {
        Text(
          text = statsText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // Channel & High-Contrast Subscribe Pill Row (MeeTube watch.jpg)
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        MeeTubeChannelAvatar(
          name = selected.channelName,
          channelId = selected.channelId,
          avatarUrl = channelAvatarUrl ?: selected.channelAvatarUrl,
          size = 38.dp,
        )
        Text(
          text = selected.channelName,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (selected.channelId.isNotBlank()) {
          MeeTubeGlassPillButton(
            text = if (isSubscribed) "Subscribed" else "Subscribe",
            icon = if (isSubscribed) Icons.RoundedFilled.Check else null,
            highlighted = !isSubscribed,
            onClick = onToggleSubscribe,
          )
        }
      }

      // Liquid Glass Action Pills Row
      val downloadableQualities =
        remember(resolvedStream) {
          resolvedStream
            ?.qualities
            .orEmpty()
            .filterNot { it.isHls }
            .map { opt ->
              val totalBytes =
                listOf(opt.videoContentLength, opt.audioContentLength)
                  .filter { it > 0L }
                  .sum()
              val sizeSuffix =
                if (totalBytes > 0L) {
                  val mb = totalBytes / (1024.0 * 1024.0)
                  if (mb >= 1.0) " (${mb.toInt()} MB)" else " (<1 MB)"
                } else {
                  ""
                }
              "${opt.label}$sizeSuffix" to opt
            }
        }
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MeeTubeGlassPillButton(
          text = if (isSaved) "Saved" else "Save",
          icon = Icons.RoundedFilled.Bookmark,
          highlighted = isSaved,
          onClick = onToggleSave,
        )
        if (onAddToPlaylist != null) {
          MeeTubeGlassPillButton(
            text = "Playlist",
            icon = Icons.RoundedFilled.PlaylistAdd,
            highlighted = false,
            onClick = onAddToPlaylist,
          )
        }
        AnimatedVisibility(
          visible = downloadableQualities.isNotEmpty(),
          enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(180)) + expandHorizontally(),
          exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(140)) + shrinkHorizontally(),
        ) {
          MeeTubeGlassPillButton(
            text = "Download",
            icon = Icons.RoundedFilled.Download,
            highlighted = showDownloadPicker,
            onClick = { showDownloadPicker = !showDownloadPicker },
          )
        }
        val sbActive = sponsorSegments.isNotEmpty()
        val sbContainerColor by animateColorAsState(
          targetValue = if (sbActive) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          animationSpec = AppMotion.spatial(AppMotion.Effect.Color, AppMotion.Effect.Color),
          label = "sponsorBadgeBg",
        )
        val sbBorderColor by animateColorAsState(
          targetValue = if (sbActive) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
          animationSpec = AppMotion.spatial(AppMotion.Effect.Color, AppMotion.Effect.Color),
          label = "sponsorBadgeBorder",
        )
        val sbContentColor by animateColorAsState(
          targetValue = if (sbActive) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
          animationSpec = AppMotion.spatial(AppMotion.Effect.Color, AppMotion.Effect.Color),
          label = "sponsorBadgeContent",
        )
        Surface(
          shape = Capsule(),
          color = sbContainerColor,
          modifier =
            Modifier
              .height(38.dp)
              .animateContentSize()
              .border(0.75.dp, sbBorderColor, Capsule()),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Bolt,
              contentDescription = null,
              tint = sbContentColor,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text =
                when {
                  !config.sponsorBlockEnabled -> "SponsorBlock OFF"
                  sponsorSegments.isNotEmpty() -> "SponsorBlock: ${sponsorSegments.size} skipped"
                  else -> "Ad-Free Stream"
                },
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = if (sbActive) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }

      AnimatedVisibility(
        visible = showDownloadPicker && downloadableQualities.isNotEmpty() && resolvedStream != null,
        enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(180)),
        exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(140)),
      ) {
        val activeResolved = resolvedStream
        if (activeResolved != null) {
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Save offline to Downloads",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              downloadableQualities.forEach { (presetLabel, option) ->
                MeeTubeGlassPillButton(
                  text = presetLabel,
                  icon = Icons.RoundedFilled.Download,
                  onClick = {
                    onDownloadQuality(activeResolved.video, option)
                    showDownloadPicker = false
                  },
                )
              }
            }
          }
        }
      }

      val cleanDesc = description.trim()
      if (cleanDesc.isNotEmpty() || isLoadingDescription) {
        MeeTubeDescriptionCard(
          videoId = selected.videoId,
          description = cleanDesc,
          isLoading = isLoadingDescription,
        )
      }

      if (commentsContinuationToken != null || comments.isNotEmpty() || isLoadingComments || commentsError != null) {
        MeeTubeCommentsCard(
          videoId = selected.videoId,
          comments = comments,
          hasMore = commentsContinuationToken != null,
          isLoading = isLoadingComments,
          error = commentsError,
          onLoadComments = onLoadComments,
        )
      }

      AnimatedContent(
        targetState = Triple(isResolvingStream, resolveError, resolvedStream),
        contentKey = { (loading, err, res) ->
          when {
            loading -> "loading:${selected.videoId}"
            err != null -> "error:${selected.videoId}:$err"
            res != null -> "ready:${res.video.videoId}"
            else -> "idle"
          }
        },
        transitionSpec = {
          if (reduceMotion) {
            EnterTransition.None togetherWith ExitTransition.None
          } else {
            (fadeIn(tween(220)) + expandVertically(tween(220)))
              .togetherWith(fadeOut(tween(140)) + shrinkVertically(tween(140)))
              .using(SizeTransform(clip = false))
          }
        },
        label = "watchSheetStreamStage",
      ) { (stageLoading, stageError, stageResolved) ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          when {
            stageLoading -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text(stringResource(R.string.youtube_resolving_stream))
          }
        }
        stageError != null -> {
          Text(
            text = stageError,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
          )
          if (requiresBotVerification) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Button(
                onClick = onVerifyClick,
                shape = Capsule(),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                  ),
                modifier = Modifier.weight(1f).height(44.dp),
              ) {
                Icon(imageVector = Icons.RoundedFilled.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Verify / Sign in", fontWeight = FontWeight.Bold)
              }
              OutlinedButton(
                onClick = onRetry,
                shape = Capsule(),
                modifier = Modifier.height(44.dp),
              ) {
                Text(stringResource(R.string.youtube_retry))
              }
            }
          } else {
            Button(
              onClick = onRetry,
              shape = Capsule(),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(stringResource(R.string.youtube_retry))
            }
          }
        }
        stageResolved != null -> {
          val activeStream = resolvedStream?.takeIf { it.video.videoId == stageResolved.video.videoId } ?: stageResolved
          val autoOption =
            remember(activeStream, config.preferredQualityHeight) {
              resolveAutoQualityOption(activeStream.qualities)
            }
          if (autoOption != null) {
            Button(
              onClick = { onPlayQuality(activeStream.video, autoOption) },
              shape = Capsule(),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
              modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
              Icon(imageVector = Icons.RoundedFilled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
              Spacer(Modifier.width(6.dp))
              val primaryPlayText =
                if (watchProgress != null && !watchProgress.isWatched && watchProgress.positionSeconds > 5) {
                  "Resume ${formatWatchTimestamp(watchProgress.positionSeconds)} (${autoOption.label})"
                } else if (config.qualityLabel().equals(autoOption.label, ignoreCase = true)) {
                  "Play ${autoOption.label}"
                } else {
                  "Play ${config.qualityLabel()} (${autoOption.label})"
                }
              Text(
                text = primaryPlayText,
                fontWeight = FontWeight.Bold,
              )
            }
          }

          Text(
            text = stringResource(R.string.youtube_choose_quality),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            activeStream.qualities.forEach { option ->
              MeeTubeGlassPillButton(
                text = option.label,
                highlighted = option == autoOption,
                accentColor = MaterialTheme.colorScheme.primary,
                onClick = { onPlayQuality(activeStream.video, option) },
              )
            }
          }

          AnimatedVisibility(
            visible = activeStream.relatedVideos.isNotEmpty(),
            enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(200)),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(160)) + fadeOut(tween(140)),
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = "Up next",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              activeStream.relatedVideos.take(10).forEach { nextVideo ->
                Row(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(12.dp))
                      .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
                      .border(0.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                      .clickable { onOpenRelated(nextVideo) }
                      .padding(6.dp),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Box(
                    modifier = Modifier.width(124.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
                  ) {
                    RemoteImage(
                      url = nextVideo.thumbnailUrl,
                      contentDescription = nextVideo.title,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier.fillMaxSize(),
                    )
                    if (nextVideo.badgeLabel().isNotBlank()) {
                      MeeTubeDurationBadge(
                        durationText = nextVideo.badgeLabel(),
                        isLive = nextVideo.isLive,
                        isUpcoming = nextVideo.isUpcoming,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                      )
                    }
                  }
                  Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                      text = nextVideo.title,
                      style = MaterialTheme.typography.bodyMedium,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = listOf(nextVideo.channelName, nextVideo.viewCountText).filter { it.isNotBlank() }.joinToString(" • "),
                      style = MaterialTheme.typography.labelSmall,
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
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun MeeTubeDescriptionCard(
  videoId: String,
  description: String,
  isLoading: Boolean,
) {
  var expanded by remember(videoId) { mutableStateOf(false) }
  val shape = RoundedCornerShape(14.dp)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f))
        .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
        .animateContentSize()
        .then(if (description.isNotEmpty()) Modifier.clickable { expanded = !expanded } else Modifier)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Description",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      if (description.isNotEmpty()) {
        Text(
          text = if (expanded) "Show less" else "Show more",
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }

    if (description.isEmpty() && isLoading) {
      Text(
        text = "Loading description...",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else if (expanded) {
      SelectionContainer {
        Text(
          text = description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else if (description.isNotEmpty()) {
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun MeeTubeCommentsCard(
  videoId: String,
  comments: List<YouTubeComment>,
  hasMore: Boolean,
  isLoading: Boolean,
  error: String?,
  onLoadComments: () -> Unit,
) {
  var expanded by remember(videoId) { mutableStateOf(false) }
  val shape = RoundedCornerShape(14.dp)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f))
        .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
        .animateContentSize()
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable {
            val nextExpanded = !expanded
            expanded = nextExpanded
            if (nextExpanded && comments.isEmpty() && !isLoading) {
              onLoadComments()
            }
          },
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = if (comments.isNotEmpty()) "Comments (${comments.size})" else "Comments",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = if (expanded) "Hide" else "Show",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
      )
    }

    if (expanded) {
      if (comments.isEmpty() && isLoading) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
          Text(
            text = "Loading comments...",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else if (error != null && comments.isEmpty()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
          )
          OutlinedButton(onClick = onLoadComments) {
            Text("Retry")
          }
        }
      } else if (comments.isEmpty()) {
        Text(
          text = "No comments loaded for this video.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          comments.forEach { comment ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.Top,
            ) {
              MeeTubeChannelAvatar(
                name = comment.author,
                channelId = comment.author,
                avatarUrl = comment.avatarUrl.takeIf { it.isNotBlank() },
                size = 28.dp,
              )
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                val headerMeta =
                  listOf(comment.author, comment.publishedText)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")
                Text(
                  text = headerMeta,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = comment.text,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                val footerMeta =
                  listOfNotNull(
                    comment.likeCount.takeIf { it.isNotBlank() }?.let { "$it likes" },
                    comment.replyCount.takeIf { it.isNotBlank() },
                  ).joinToString(" • ")
                if (footerMeta.isNotBlank()) {
                  Text(
                    text = footerMeta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
          if (isLoading) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
              horizontalArrangement = Arrangement.Center,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
          } else if (hasMore) {
            OutlinedButton(
              onClick = onLoadComments,
              shape = Capsule(),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Load more comments")
            }
          }
        }
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MeeTubeVerifyWebViewDialog(
  url: String,
  onDoneAndRetry: () -> Unit,
  onDismiss: () -> Unit,
) {
  val webViewRef = remember { arrayOfNulls<WebView>(1) }

  DisposableEffect(Unit) {
    onDispose {
      webViewRef[0]?.let { wv ->
        runCatching {
          wv.stopLoading()
          wv.destroy()
        }
        webViewRef[0] = null
      }
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().padding(12.dp),
      shape = RoundedCornerShape(22.dp),
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 6.dp,
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          IconButton(onClick = onDismiss) {
            Icon(imageVector = Icons.RoundedFilled.Close, contentDescription = stringResource(R.string.generic_cancel))
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "YouTube Verification",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
            Text(
              text = "Sign in or pass check, then tap Done & Retry",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Button(
            onClick = {
              runCatching { CookieManager.getInstance().flush() }
              onDoneAndRetry()
            },
            shape = Capsule(),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
          ) {
            Icon(imageVector = Icons.RoundedFilled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Done & Retry", fontWeight = FontWeight.SemiBold)
          }
        }

        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { context ->
            WebView(context).apply {
              val cm = runCatching { CookieManager.getInstance() }.getOrNull()
              cm?.setAcceptCookie(true)
              cm?.setAcceptThirdPartyCookies(this, true)
              settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
              }
              webChromeClient = WebChromeClient()
              webViewClient = WebViewClient()
              loadUrl(url)
              webViewRef[0] = this
            }
          },
        )
      }
    }
  }
}

@Composable
internal fun MeeTubeDownloadRow(
  download: AppDownload,
  onPlay: () -> Unit,
  onDelete: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  val canPlay =
    download.isPlayable ||
      download.entity.stagingPath?.startsWith("content://") == true
  val sizeText =
    download.entity.totalBytes.takeIf { it > 0L }?.let { bytes ->
      val mb = bytes / (1024.0 * 1024.0)
      if (mb >= 1024.0) {
        String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
      } else {
        String.format(java.util.Locale.US, "%.1f MB", mb)
      }
    }
  val statusLabel =
    when (download.status) {
      AppDownloadStatus.QUEUED -> "Queued"
      AppDownloadStatus.RUNNING -> "Downloading ${download.entity.progress.coerceIn(0, 100)}%"
      AppDownloadStatus.SUCCESS -> if (canPlay) "Offline ready" else "File removed"
      AppDownloadStatus.FAILED -> download.entity.failureReason ?: "Download failed"
      AppDownloadStatus.CANCELLED -> "Cancelled"
    }

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f))
        .border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
        .then(if (canPlay) Modifier.clickable(onClick = onPlay) else Modifier)
        .padding(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier =
        Modifier
          .width(136.dp)
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
      val poster = download.entity.posterUrl
      if (!poster.isNullOrBlank()) {
        RemoteImage(
          url = poster,
          contentDescription = download.displayTitle,
          contentScale = ContentScale.Crop,
          maxDimensionPx = 512,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Icon(
          imageVector = Icons.RoundedFilled.Download,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.align(Alignment.Center).size(28.dp),
        )
      }
      val badgeText =
        when {
          download.isActive -> "${download.entity.progress.coerceIn(0, 100)}%"
          download.entity.isAudio -> "Audio"
          else -> "Offline"
        }
      MeeTubeDurationBadge(
        durationText = badgeText,
        isLive = false,
        modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
      )
    }

    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        text = download.displayTitle,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = listOfNotNull(statusLabel, sizeText).joinToString(" • "),
        style = MaterialTheme.typography.labelSmall,
        color =
          if (download.status == AppDownloadStatus.FAILED) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = download.entity.fileName,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (download.isActive) {
        LinearProgressIndicator(
          progress = { (download.entity.progress.coerceIn(0, 100) / 100f) },
          modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
        )
      }
    }

    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
      Icon(
        imageVector = if (download.isActive) Icons.RoundedFilled.Close else Icons.RoundedFilled.Delete,
        contentDescription = if (download.isActive) "Cancel download" else "Delete download",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}
