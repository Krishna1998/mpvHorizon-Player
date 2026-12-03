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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import app.video.player.data.youtube.YouTubeQualityOption
import app.video.player.data.youtube.YouTubeStreamResult
import app.video.player.data.youtube.YouTubeTabConfig
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.data.youtube.YouTubeViewMode
import app.video.player.data.youtube.YouTubeWatchProgress
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.icons.AppIcon
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.liquidglass.playerGlassSurface
import com.kyant.backdrop.Backdrop
import com.kyant.shapes.Capsule
import kotlin.math.absoluteValue

private val YouTubeCrimson = Color(0xFFFF2D2D)
private val SponsorGreen = Color(0xFF00E676)

private val AvatarGradients =
  listOf(
    listOf(Color(0xFFFF4B4B), Color(0xFFB71C1C)),
    listOf(Color(0xFF3F8CFF), Color(0xFF1A46A0)),
    listOf(Color(0xFF9C42F4), Color(0xFF512DA8)),
    listOf(Color(0xFF00BFA5), Color(0xFF00695C)),
    listOf(Color(0xFFFF8F00), Color(0xFFE65100)),
    listOf(Color(0xFFE91E63), Color(0xFF880E4F)),
  )

@Composable
internal fun MeeTubeFloatingHeader(
  isSearching: Boolean,
  searchQuery: String,
  searchFocusRequester: FocusRequester,
  selectedCategory: YouTubeFeedCategory,
  activeSearchLabel: String,
  subscriptionCount: Int,
  viewMode: YouTubeViewMode,
  backdrop: Backdrop?,
  onQueryChange: (String) -> Unit,
  onSearchSubmit: (String) -> Unit,
  onEnterSearch: () -> Unit,
  onExitSearch: () -> Unit,
  onSelectCategory: (YouTubeFeedCategory) -> Unit,
  onCycleViewMode: () -> Unit,
  onRefresh: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = isSystemInDarkTheme()
  val glassBaseColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val viewModeIcon =
    when (viewMode) {
      YouTubeViewMode.CARD -> Icons.RoundedFilled.ViewAgenda
      YouTubeViewMode.GRID -> Icons.RoundedFilled.ViewModule
      YouTubeViewMode.LIST -> Icons.RoundedFilled.ViewList
    }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(top = 8.dp, bottom = 4.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (isSearching) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MeeTubeGlassCircleButton(
          icon = Icons.RoundedFilled.ArrowBack,
          contentDescription = stringResource(R.string.generic_cancel),
          backdrop = backdrop,
          containerColor = glassBaseColor,
          onClick = onExitSearch,
        )

        val capsuleShape = Capsule()
        Row(
          modifier =
            Modifier
              .weight(1f)
              .height(44.dp)
              .clip(capsuleShape)
              .playerGlassSurface(
                backdrop = backdrop,
                shape = capsuleShape,
                containerColor = glassBaseColor,
                enabled = true,
              ).padding(horizontal = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
          Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (searchQuery.isEmpty()) {
              Text(
                text = stringResource(R.string.youtube_search_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            BasicTextField(
              value = searchQuery,
              onValueChange = onQueryChange,
              singleLine = true,
              textStyle =
                MaterialTheme.typography.bodyMedium.copy(
                  color = MaterialTheme.colorScheme.onSurface,
                ),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(searchQuery) }),
              modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
            )
          }
          if (searchQuery.isNotEmpty()) {
            Icon(
              imageVector = Icons.RoundedFilled.Close,
              contentDescription = "Clear",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp).clickable { onQueryChange("") },
            )
          }
        }

        MeeTubeGlassCircleButton(
          icon = viewModeIcon,
          contentDescription = "Layout: ${viewMode.title}",
          backdrop = backdrop,
          containerColor = glassBaseColor,
          onClick = onCycleViewMode,
        )
      }
    } else {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        val brandCapsule = Capsule()
        Row(
          modifier =
            Modifier
              .height(44.dp)
              .clip(brandCapsule)
              .playerGlassSurface(
                backdrop = backdrop,
                shape = brandCapsule,
                containerColor = glassBaseColor,
                enabled = true,
              ).padding(start = 6.dp, end = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(
            modifier =
              Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(YouTubeCrimson),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.PlayArrow,
              contentDescription = null,
              tint = Color.White,
              modifier = Modifier.size(20.dp),
            )
          }
          Text(
            text = stringResource(R.string.ui_youtube),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          MeeTubeGlassCircleButton(
            icon = Icons.RoundedFilled.Search,
            contentDescription = stringResource(R.string.youtube_search_hint),
            backdrop = backdrop,
            containerColor = glassBaseColor,
            onClick = onEnterSearch,
          )
          MeeTubeGlassCircleButton(
            icon = viewModeIcon,
            contentDescription = "Layout: ${viewMode.title}",
            backdrop = backdrop,
            containerColor = glassBaseColor,
            onClick = onCycleViewMode,
          )
          MeeTubeGlassCircleButton(
            icon = Icons.RoundedFilled.Refresh,
            contentDescription = stringResource(R.string.youtube_refresh),
            backdrop = backdrop,
            containerColor = glassBaseColor,
            onClick = onRefresh,
          )
          MeeTubeGlassCircleButton(
            icon = Icons.RoundedFilled.Tune,
            contentDescription = stringResource(R.string.youtube_options_title),
            backdrop = backdrop,
            containerColor = glassBaseColor,
            onClick = onOpenSettings,
          )
        }
      }
    }

    // Floating Liquid Glass Category Strip (MeeTube pill style)
    val categoryCapsule = Capsule()
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp)
          .clip(categoryCapsule)
          .playerGlassSurface(
            backdrop = backdrop,
            shape = categoryCapsule,
            containerColor = glassBaseColor,
            enabled = true,
          ),
    ) {
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        items(YouTubeFeedCategory.entries) { category ->
          val selected = activeSearchLabel.isBlank() && selectedCategory == category
          val label =
            if (category == YouTubeFeedCategory.SUBSCRIPTIONS && subscriptionCount > 0) {
              "${category.title} ($subscriptionCount)"
            } else {
              category.title
            }
          val pillBg by animateColorAsState(
            targetValue =
              when {
                selected && isDark -> Color.White
                selected -> MaterialTheme.colorScheme.primary
                else -> Color.Transparent
              },
            label = "categoryPillBg",
          )
          val pillFg by animateColorAsState(
            targetValue =
              when {
                selected && isDark -> Color(0xFF0F0F12)
                selected -> MaterialTheme.colorScheme.onPrimary
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
              },
            label = "categoryPillFg",
          )
          Box(
            modifier =
              Modifier
                .clip(Capsule())
                .background(pillBg)
                .clickable { onSelectCategory(category) }
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = pillFg,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun MeeTubeGlassCircleButton(
  icon: AppIcon,
  contentDescription: String?,
  backdrop: Backdrop?,
  containerColor: Color,
  onClick: () -> Unit,
  size: Dp = 42.dp,
  tint: Color = MaterialTheme.colorScheme.onSurface,
) {
  Box(
    modifier =
      Modifier
        .size(size)
        .clip(CircleShape)
        .playerGlassSurface(
          backdrop = backdrop,
          shape = CircleShape,
          containerColor = containerColor,
          enabled = true,
        ).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier.size(20.dp),
    )
  }
}

@Composable
internal fun MeeTubeSubscriptionsStrip(
  subscriptions: List<YouTubeChannelSubscription>,
  channelAvatars: Map<String, String>,
  selectedChannelId: String?,
  onSelectChannel: (String?) -> Unit,
  onRemoveChannel: (String) -> Unit,
) {
  if (subscriptions.isEmpty()) return
  LazyRow(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
        item(key = "all_subs") {
          val selected = selectedChannelId == null
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
              Modifier
                .width(60.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectChannel(null) }
                .padding(vertical = 2.dp),
          ) {
            Box(
              modifier =
                Modifier
                  .size(48.dp)
                  .clip(CircleShape)
                  .background(
                    if (selected) {
                      YouTubeCrimson.copy(alpha = 0.22f)
                    } else {
                      MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                  ).border(
                    width = if (selected) 2.dp else 1.dp,
                    color =
                      if (selected) {
                        YouTubeCrimson
                      } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
                      },
                    shape = CircleShape,
                  ),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Subscriptions,
                contentDescription = "All",
                tint = if (selected) YouTubeCrimson else MaterialTheme.colorScheme.onSurface,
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
                .width(64.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectChannel(sub.channelId) }
                .padding(vertical = 2.dp),
          ) {
            Box {
              MeeTubeChannelAvatar(
                name = sub.name,
                channelId = sub.channelId,
                avatarUrl = channelAvatars[sub.channelId] ?: sub.avatarUrl,
                size = 48.dp,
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
  val cardShape = RoundedCornerShape(if (compact) 16.dp else 18.dp)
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
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(topStart = if (compact) 16.dp else 18.dp, topEnd = if (compact) 16.dp else 18.dp)),
    ) {
      RemoteImage(
        url = video.thumbnailUrl,
        contentDescription = video.title,
        contentScale = ContentScale.Crop,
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
          tint = if (isSaved) YouTubeCrimson else Color.White.copy(alpha = 0.9f),
          modifier = Modifier.size(16.dp),
        )
      }

      if (video.durationText.isNotBlank() || video.isLive) {
        MeeTubeDurationBadge(
          durationText = if (video.isLive) "LIVE" else video.durationText,
          isLive = video.isLive,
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
        val meta =
          listOf(video.channelName, video.viewCountText, video.uploadedText)
            .filter { it.isNotBlank() }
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
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier.width(146.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)),
    ) {
      RemoteImage(
        url = video.thumbnailUrl,
        contentDescription = video.title,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      if (video.durationText.isNotBlank() || video.isLive) {
        MeeTubeDurationBadge(
          durationText = if (video.isLive) "LIVE" else video.durationText,
          isLive = video.isLive,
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
      val meta = listOf(video.viewCountText, video.uploadedText).filter { it.isNotBlank() }.joinToString(" • ")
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
          tint = if (isSaved) YouTubeCrimson else MaterialTheme.colorScheme.onSurfaceVariant,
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
        .background(Color.White.copy(alpha = 0.25f)),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxWidth(fraction)
          .height(3.dp)
          .background(YouTubeCrimson),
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

@Composable
internal fun MeeTubeDurationBadge(
  durationText: String,
  isLive: Boolean,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .clip(RoundedCornerShape(8.dp))
        .background(if (isLive) YouTubeCrimson else Color.Black.copy(alpha = 0.72f))
        .border(0.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
        .padding(horizontal = 7.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (isLive) {
      Box(
        modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.White),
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
  accentColor: Color = Color.White,
) {
  val bg =
    when {
      highlighted -> accentColor.copy(alpha = 0.92f)
      else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    }
  val fg =
    when {
      highlighted && accentColor == Color.White -> Color(0xFF0F0F12)
      highlighted -> Color.White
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
  onOpenRelated: (YouTubeVideoItem) -> Unit,
) {
  var showDownloadPicker by remember(selected.videoId) { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 18.dp, vertical = 6.dp),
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
        RemoteImage(
          url = selected.thumbnailUrl,
          contentDescription = selected.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        if (watchProgress?.isWatched == true) {
          MeeTubeDurationBadge(
            durationText = "Watched",
            isLive = false,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
          )
        }
        if (selected.durationText.isNotBlank() || selected.isLive) {
          MeeTubeDurationBadge(
            durationText = if (selected.isLive) "LIVE" else selected.durationText,
            isLive = selected.isLive,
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

      val statsText = listOf(selected.viewCountText, selected.uploadedText).filter { it.isNotBlank() }.joinToString(" • ")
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
          val all = resolvedStream?.qualities.orEmpty().filterNot { it.isHls }
          val bestHd = all.filterNot { it.isAudioOnly }.maxByOrNull { it.height }
          val p360 = all.firstOrNull { !it.isAudioOnly && it.height == 360 }
          val audioOnly = all.firstOrNull { it.isAudioOnly }
          listOfNotNull(
            bestHd?.let { "Best HD (${it.label})" to it },
            p360?.takeIf { it != bestHd }?.let { "360p MP4" to it },
            audioOnly?.let { "Audio Only" to it },
          )
        }
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MeeTubeGlassPillButton(
          text = if (isSaved) "Saved" else "Save",
          icon = Icons.RoundedFilled.Bookmark,
          highlighted = isSaved,
          accentColor = YouTubeCrimson,
          onClick = onToggleSave,
        )
        if (downloadableQualities.isNotEmpty()) {
          MeeTubeGlassPillButton(
            text = "Download",
            icon = Icons.RoundedFilled.Download,
            highlighted = showDownloadPicker,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = { showDownloadPicker = !showDownloadPicker },
          )
        }
        Surface(
          shape = Capsule(),
          color =
            if (sponsorSegments.isNotEmpty()) {
              SponsorGreen.copy(alpha = 0.16f)
            } else {
              MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
            },
          modifier =
            Modifier
              .height(38.dp)
              .border(
                0.75.dp,
                if (sponsorSegments.isNotEmpty()) SponsorGreen.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                Capsule(),
              ),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Bolt,
              contentDescription = null,
              tint = if (sponsorSegments.isNotEmpty()) SponsorGreen else MaterialTheme.colorScheme.onSurfaceVariant,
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
              color = if (sponsorSegments.isNotEmpty()) SponsorGreen else MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }

      if (showDownloadPicker && downloadableQualities.isNotEmpty() && resolvedStream != null) {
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
                  onDownloadQuality(resolvedStream.video, option)
                  showDownloadPicker = false
                },
              )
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

      when {
        isResolvingStream -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text(stringResource(R.string.youtube_resolving_stream))
          }
        }
        resolveError != null -> {
          Text(
            text = resolveError,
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
                    containerColor = YouTubeCrimson,
                    contentColor = Color.White,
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
        resolvedStream != null -> {
          val autoOption = remember(resolvedStream) { resolveAutoQualityOption(resolvedStream.qualities) }
          if (autoOption != null) {
            Button(
              onClick = { onPlayQuality(resolvedStream.video, autoOption) },
              shape = Capsule(),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = YouTubeCrimson,
                  contentColor = Color.White,
                ),
              modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
              Icon(imageVector = Icons.RoundedFilled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
              Spacer(Modifier.width(6.dp))
              val primaryPlayText =
                if (watchProgress != null && !watchProgress.isWatched && watchProgress.positionSeconds > 5) {
                  "Resume ${formatWatchTimestamp(watchProgress.positionSeconds)} (${autoOption.label})"
                } else {
                  "Play Auto (${autoOption.label})"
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
            resolvedStream.qualities.forEach { option ->
              MeeTubeGlassPillButton(
                text = option.label,
                highlighted = option == autoOption,
                accentColor = MaterialTheme.colorScheme.primary,
                onClick = { onPlayQuality(resolvedStream.video, option) },
              )
            }
          }

          if (resolvedStream.relatedVideos.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = "Up next",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              resolvedStream.relatedVideos.take(10).forEach { nextVideo ->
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
                    if (nextVideo.durationText.isNotBlank() || nextVideo.isLive) {
                      MeeTubeDurationBadge(
                        durationText = if (nextVideo.isLive) "LIVE" else nextVideo.durationText,
                        isLive = nextVideo.isLive,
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
                containerColor = YouTubeCrimson,
                contentColor = Color.White,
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
