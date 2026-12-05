/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.player.controls

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import app.video.player.ui.liquidglass.liquidGlassActive
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.video.player.R
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.liquidglass.LiquidPillButton
import app.video.player.ui.player.PlayerViewModel
import app.video.player.ui.player.Sheets
import app.video.player.ui.player.controls.components.ControlsButton
import app.video.player.ui.player.controls.components.LocalPlayerButtonScale
import app.video.player.ui.player.controls.components.LocalBorderlessPlayerControls
import app.video.player.ui.player.controls.components.playerButtonBorderColor
import app.video.player.ui.player.controls.components.playerButtonContainerColor
import app.video.player.ui.player.controls.components.playerButtonContentColor
import app.video.player.preferences.preference.collectAsState
import app.video.player.ui.theme.spacing

@Composable
fun TopLeftPlayerControlsLandscape(
  mediaTitle: String?,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  viewModel: PlayerViewModel,
  hideTitle: Boolean = false,
) {
  PlayerButtonTheme {
    val playlistModeEnabled = viewModel.hasPlaylistSupport()
    val clickEvent = LocalPlayerButtonsClickEvent.current
    val enableLiquidGlass = liquidGlassActive()
    val titleHeight = playerTitleHeight(45.dp, MaterialTheme.typography.titleMedium.lineHeight)
    val playerPreferences = org.koin.compose.koinInject<app.video.player.preferences.PlayerPreferences>()
    val showFormatBadges by playerPreferences.showFormatBadges.collectAsState()

    Column(
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
      ) {
        ControlsButton(
          icon = Icons.RoundedFilled.ArrowBack,
          onClick = onBackPress,
          color = playerButtonContentColor(),
          modifier = Modifier.size(48.dp * LocalPlayerButtonScale.current.coerceIn(0.7f, 1.4f)),
        )

        if (!hideTitle) {
          Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.layout { measurable, constraints ->
              if (mediaTitle.isNullOrBlank() || constraints.maxWidth < 80.dp.roundToPx()) {
                layout(0, 0) {}
              } else {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
              }
            },
          ) {
            if (enableLiquidGlass) {
                LiquidPillButton(
                  onClick = {
                    if (playlistModeEnabled) {
                      clickEvent()
                      onOpenSheet(Sheets.Playlist)
                    }
                  },
                  isInteractive = playlistModeEnabled,
                  height = titleHeight,
                  horizontalPadding = MaterialTheme.spacing.medium,
                ) {
                  AnimatedVideoTitleRow(
                    mediaTitle = mediaTitle,
                    playlistInfo = viewModel.getPlaylistInfo(),
                    playlistColor = MaterialTheme.colorScheme.onSurface,
                  )
                }
              } else {
              val titleInteractionSource = remember { MutableInteractionSource() }

              Box(
                modifier =
                  Modifier
                    .heightIn(min = titleHeight)
                    .clip(CircleShape)
                    .clickable(
                      interactionSource = titleInteractionSource,
                      indication = ripple(bounded = true),
                      enabled = playlistModeEnabled,
                      onClick = {
                        clickEvent()
                        onOpenSheet(Sheets.Playlist)
                      },
                    ),
              ) {
                Surface(
                  shape = CircleShape,
                  color = if (LocalBorderlessPlayerControls.current) Color.Transparent else playerButtonContainerColor(),
                  contentColor = playerButtonContentColor(),
                  tonalElevation = 0.dp,
                  shadowElevation = 0.dp,
                  border = if (LocalBorderlessPlayerControls.current) null else BorderStroke(1.dp, playerButtonBorderColor()),
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                      Modifier
                        .heightIn(min = titleHeight)
                        .padding(
                          horizontal = MaterialTheme.spacing.medium,
                          vertical = 4.dp,
                        ),
                  ) {
                    AnimatedVideoTitleRow(
                      mediaTitle = mediaTitle,
                      playlistInfo = viewModel.getPlaylistInfo(),
                      playlistColor = playerButtonContentColor(),
                    )
                  }
                }
              }
            }
            if (showFormatBadges) {
              app.video.player.ui.player.controls.components.PlaybackFormatBadgeRow(logoHeight = 16.dp)
            }
          }
        } else if (showFormatBadges) {
          app.video.player.ui.player.controls.components.PlaybackFormatBadgeRow(logoHeight = 16.dp)
        }
      }

      val syncplayManager = org.koin.compose.koinInject<app.video.player.domain.syncplay.SyncplayManager>()
      val syncplayState by syncplayManager.state.collectAsState()

      androidx.compose.animation.AnimatedVisibility(
        visible = syncplayState.isConnected,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it },
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(start = MaterialTheme.spacing.medium, top = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.CloudDownload,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.tertiary,
          )
          Text(
            text =
              stringResource(
                R.string.syncplay_player_status,
                syncplayState.room.orEmpty(),
                syncplayState.users.size,
              ),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.tertiary,
          )
        }
      }

    }
  }
}

@Composable
internal fun RowScope.AnimatedVideoTitleRow(
  mediaTitle: String?,
  playlistInfo: String?,
  playlistColor: Color,
) {
  val reduceMotion = app.video.player.ui.theme.AppMotion.playerReducedMotion()
  AnimatedContent(
    targetState = (mediaTitle ?: "") to playlistInfo,
    contentKey = { it.first },
    transitionSpec = {
      if (reduceMotion) {
        EnterTransition.None togetherWith ExitTransition.None
      } else {
        (fadeIn(animationSpec = tween(240, easing = FastOutSlowInEasing)) +
          slideInVertically(animationSpec = tween(260, easing = FastOutSlowInEasing)) { h -> (h * 0.3f).toInt() })
          .togetherWith(
            fadeOut(animationSpec = tween(160, easing = FastOutSlowInEasing)) +
              slideOutVertically(animationSpec = tween(180, easing = FastOutSlowInEasing)) { h -> -(h * 0.3f).toInt() },
          )
      }
    },
    label = "videoTitleTransition",
    modifier = Modifier.weight(1f, fill = false),
  ) { (titleText, infoText) ->
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        titleText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.weight(1f, fill = false).playerTitleMarquee(),
      )
      infoText?.let { info ->
        Text(
          " • $info",
          maxLines = 1,
          overflow = TextOverflow.Visible,
          style = MaterialTheme.typography.bodySmall,
          color = playlistColor,
        )
      }
    }
  }
}
