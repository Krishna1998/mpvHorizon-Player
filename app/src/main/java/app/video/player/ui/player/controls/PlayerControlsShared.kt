/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.player.controls

import app.video.player.ui.player.PlaybackSession
import app.video.player.ui.liquidglass.liquidGlassActive
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Brush
import app.video.player.ui.liquidglass.outsideShadow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.video.player.R
import app.video.player.preferences.AdvancedPreferences
import app.video.player.preferences.AppearancePreferences
import app.video.player.preferences.MpvConfigControlledFeatures
import app.video.player.preferences.PlayerButton
import app.video.player.preferences.PlayerClockFormat
import app.video.player.preferences.PlayerPreferences
import app.video.player.preferences.preference.collectAsState
import app.video.player.ui.liquidglass.LiquidIconButton
import app.video.player.ui.liquidglass.LiquidPillButton
import app.video.player.ui.icons.Icons
import app.video.player.ui.player.AudiobookPlayback
import app.video.player.ui.player.Panels
import app.video.player.ui.player.PlayerActivity
import app.video.player.ui.player.PlayerUpdates
import app.video.player.ui.player.PlayerViewModel
import app.video.player.ui.player.Sheets
import app.video.player.ui.player.VideoAspect
import app.video.player.ui.player.controls.components.AbLoopIcon
import app.video.player.ui.player.controls.components.ControlsButton
import app.video.player.ui.player.controls.components.CurrentChapter
import app.video.player.ui.player.controls.components.LocalBorderlessPlayerControls
import app.video.player.ui.player.controls.components.LocalPlayerButtonScale
import app.video.player.ui.player.controls.components.formatSpeed
import app.video.player.ui.player.controls.components.playerButtonBorderColor
import app.video.player.ui.player.controls.components.playerButtonContainerColor
import app.video.player.ui.player.controls.components.stableNumericWidth
import app.video.player.ui.player.controls.components.withTabularDigits
import app.video.player.ui.theme.controlColor as defaultControlColor
import app.video.player.ui.theme.spacing
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.utils.isAnyMpvOptionOwnedByConfig
import app.video.player.ui.utils.isMpvOptionOwnedByConfig
import dev.vivvvek.seeker.Segment
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.math.abs
import kotlin.math.roundToInt
import app.video.player.ui.icons.Icon as AppSymbolIcon

@Composable
internal fun playerTitleHeight(minHeight: Dp, lineHeight: TextUnit): Dp =
  with(LocalDensity.current) { maxOf(minHeight, lineHeight.toDp() + 8.dp) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.playerTitleMarquee(): Modifier =
  if (AppMotion.playerReducedMotion()) this else basicMarquee(iterations = Int.MAX_VALUE)

@Composable
fun RenderPlayerButton(
  button: PlayerButton,
  chapters: List<Segment>,
  currentChapter: Int?,
  isPortrait: Boolean,
  isSpeedNonOne: Boolean,
  currentZoom: Float,
  aspect: VideoAspect,
  mediaTitle: String?,
  borderless: Boolean = LocalBorderlessPlayerControls.current,
  decoder: app.video.player.ui.player.Decoder,
  playbackSpeed: Float,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  viewModel: PlayerViewModel,
  activity: PlayerActivity,
  buttonSize: Dp = LandscapeActionSize * LocalPlayerButtonScale.current.coerceIn(0.7f, 1.4f),
  compact: Boolean = false,
) {
  PlayerButtonContentTheme {
    val controlColor =
      if (compact) androidx.compose.material3.LocalContentColor.current else defaultControlColor
    val clickEvent = LocalPlayerButtonsClickEvent.current
    val bookmarkHaptics = app.video.player.ui.utils.rememberAppHaptics()
    val addPlaybackBookmark = {
      if (viewModel.preparePlaybackBookmark()) {
        bookmarkHaptics.confirm()
        onOpenSheet(Sheets.BookmarkEditor)
      }
    }
    val advancedPreferences = koinInject<AdvancedPreferences>()
    val playerPreferences = koinInject<PlayerPreferences>()
    val statisticsPage by advancedPreferences.enabledStatisticsPage.collectAsState()
    val enableLiquidGlass = liquidGlassActive() && !borderless
    when (button) {
    PlayerButton.BACK_ARROW -> {
      ControlsButton(
        icon = Icons.RoundedFilled.ArrowBack,
        onClick = onBackPress,
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.VIDEO_TITLE -> {
      val appearancePreferences = koinInject<AppearancePreferences>()
      val playerPreferences = koinInject<app.video.player.preferences.PlayerPreferences>()
      val hideVideoTitle by appearancePreferences.hideVideoTitle.collectAsState()
      val showFormatBadges by playerPreferences.showFormatBadges.collectAsState()
      if (hideVideoTitle) {
        if (showFormatBadges) {
          app.video.player.ui.player.controls.components.PlaybackFormatBadgeRow(logoHeight = 16.dp)
        }
        return@PlayerButtonContentTheme
      }
      val playlistModeEnabled = viewModel.hasPlaylistSupport()
      val titleHeight = playerTitleHeight(buttonSize, MaterialTheme.typography.bodyMedium.lineHeight)

      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
          horizontalPadding = 12.dp,
        ) {
          Text(
            mediaTitle ?: "",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f, fill = false).playerTitleMarquee(),
          )
          viewModel.getPlaylistInfo()?.let { playlistInfo ->
            Text(
              " • $playlistInfo",
              maxLines = 1,
              overflow = TextOverflow.Visible,
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      } else {
        val titleInteractionSource = remember { MutableInteractionSource() }

        Surface(
          shape = CircleShape,
          color =
            if (borderless) {
              Color.Transparent
            } else {
              playerButtonContainerColor()
            },
          contentColor = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border =
            if (borderless) {
              null
            } else {
              BorderStroke(
                1.dp,
                playerButtonBorderColor(),
              )
            },
          modifier =
            Modifier
              .heightIn(min = titleHeight)
              .clip(CircleShape)
              .clickable(
                interactionSource = titleInteractionSource,
                indication =
                  ripple(
                    bounded = true,
                  ),
                enabled = playlistModeEnabled,
                onClick = {
                  clickEvent()
                  onOpenSheet(Sheets.Playlist)
                },
              ),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .heightIn(min = titleHeight)
                .padding(
                  horizontal = MaterialTheme.spacing.extraSmall,
                  vertical = 4.dp,
                ),
          ) {
            Text(
              mediaTitle ?: "",
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.weight(1f, fill = false).playerTitleMarquee(),
            )
            viewModel.getPlaylistInfo()?.let { playlistInfo ->
              Text(
                " • $playlistInfo",
                maxLines = 1,
                overflow = TextOverflow.Visible,
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }
      }
      if (showFormatBadges) {
        app.video.player.ui.player.controls.components.PlaybackFormatBadgeRow(logoHeight = 16.dp)
      }
      }
    }

    PlayerButton.PLAYLIST -> {
      ControlsButton(
        icon = Icons.RoundedFilled.PlaylistPlay,
        onClick = { onOpenSheet(Sheets.Playlist) },
        enabled = viewModel.hasPlaylistSupport(),
        title = stringResource(R.string.ui_playlist),
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.BOOKMARKS_CHAPTERS -> {
      ControlsButton(
        Icons.RoundedFilled.Bookmarks,
        onClick = { onOpenSheet(Sheets.Chapters) },
        onLongClick = addPlaybackBookmark,
        onLongClickLabel = stringResource(R.string.audiobook_add_bookmark),
        title = stringResource(R.string.btn_label_bookmarks),
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.PLAYBACK_SPEED -> {
      val configOwned = isMpvOptionOwnedByConfig("speed")
      val disabledColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
      val onCycleSpeed = {
        if (!configOwned) {
          clickEvent()
          val nextSpeed =
            when {
              playbackSpeed < 0.999f -> 1.00f
              playbackSpeed < 1.249f -> 1.25f
              playbackSpeed < 1.499f -> 1.50f
              playbackSpeed < 1.749f -> 1.75f
              playbackSpeed < 1.999f -> 2.00f
              else -> 1.00f
            }
          val isAudiobook = PlaybackSession.state.value.currentItem?.audiobook != null
          if (isAudiobook) {
            AudiobookPlayback.setSpeed(nextSpeed)
          } else {
            PlaybackSession.setPropertyFloat("speed", nextSpeed)
          }
          val speedLabel =
            if (nextSpeed % 1f == 0f) "${nextSpeed.toInt()}x"
            else "${nextSpeed}x"
          viewModel.playerUpdate.value = PlayerUpdates.ShowText(speedLabel)
        }
      }
      val onOpenSpeedSheet = {
        if (!configOwned) {
          clickEvent()
          onOpenSheet(Sheets.PlaybackSpeed)
        }
      }
      val speedAnimModifier =
        if (AppMotion.playerReducedMotion()) Modifier
        else Modifier.animateContentSize(AppMotion.IntSizeSpring)
      AnimatedContent(
        targetState = isSpeedNonOne,
        transitionSpec = {
          (fadeIn(animationSpec = tween(150)) + expandHorizontally(animationSpec = tween(200)))
            .togetherWith(fadeOut(animationSpec = tween(150)) + shrinkHorizontally(animationSpec = tween(200)))
            .using(SizeTransform(clip = false))
        },
        label = "SpeedButtonTransition",
      ) { speedNonOne ->
        if (speedNonOne) {
          if (enableLiquidGlass) {
            LiquidPillButton(
              onClick = onCycleSpeed,
              onLongClick = onOpenSpeedSheet,
              onLongClickLabel = stringResource(R.string.btn_label_speed),
              isInteractive = !configOwned,
              height = buttonSize,
              horizontalPadding = MaterialTheme.spacing.small,
              modifier = speedAnimModifier,
            ) {
              AppSymbolIcon(
                imageVector = Icons.RoundedFilled.Speed,
                contentDescription =
                  androidx.compose.ui.res
                    .stringResource(app.video.player.R.string.ui_playback_speed),
                tint = if (configOwned) disabledColor else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
              )
              val speedText = "${playbackSpeed.formatSpeed()}x"
              Text(
                text = speedText,
                maxLines = 1,
                style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
              )
            }
          } else {
            val speedSurface = playerButtonContainerColor()
            val speedGlassFill = remember(speedSurface) {
              Brush.verticalGradient(
                0f to speedSurface.copy(alpha = (speedSurface.alpha * 1.15f).coerceIn(0f, 1f)),
                0.4f to speedSurface.copy(alpha = (speedSurface.alpha * 0.85f).coerceIn(0f, 1f)),
                1f to speedSurface.copy(alpha = (speedSurface.alpha * 1.05f).coerceIn(0f, 1f)),
              )
            }
            val speedSpecularBorder = remember(speedSurface) {
              Brush.verticalGradient(
                listOf(
                  Color.White.copy(alpha = 0.32f),
                  Color.White.copy(alpha = 0.10f),
                  Color.White.copy(alpha = 0.02f),
                  speedSurface.copy(alpha = 0.20f),
                ),
              )
            }
            Box(
              modifier =
                speedAnimModifier
                  .height(buttonSize)
                  .outsideShadow(CircleShape, radius = 4.dp)
                  .clip(CircleShape)
                  .then(
                    if (borderless) Modifier
                    else Modifier.background(speedGlassFill, CircleShape).border(1.dp, speedSpecularBorder, CircleShape),
                  )
                  .combinedClickable(
                    enabled = !configOwned,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true),
                    onClick = onCycleSpeed,
                    onLongClick = onOpenSpeedSheet,
                    onLongClickLabel = stringResource(R.string.btn_label_speed),
                  ),
              contentAlignment = Alignment.Center,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
                modifier =
                  Modifier.padding(
                    horizontal = MaterialTheme.spacing.small,
                    vertical = MaterialTheme.spacing.small,
                  ),
              ) {
                AppSymbolIcon(
                  imageVector = Icons.RoundedFilled.Speed,
                  contentDescription =
                    androidx.compose.ui.res
                      .stringResource(app.video.player.R.string.ui_playback_speed),
                  tint = if (configOwned) disabledColor else MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
                )
                val speedText = "${playbackSpeed.formatSpeed()}x"
                Text(
                  text = speedText,
                  maxLines = 1,
                  style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                )
              }
            }
          }
        } else {
          if (enableLiquidGlass) {
            LiquidIconButton(
              icon = Icons.RoundedFilled.Speed,
              onClick = onCycleSpeed,
              onLongClick = onOpenSpeedSheet,
              title = stringResource(R.string.btn_label_speed),
              tint = if (configOwned) disabledColor else if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
              size = buttonSize,
            )
          } else {
            ControlsButton(
              icon = Icons.RoundedFilled.Speed,
              onClick = onCycleSpeed,
              onLongClick = onOpenSpeedSheet,
              onLongClickLabel = stringResource(R.string.btn_label_speed),
              title = stringResource(R.string.btn_label_speed),
              color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
              enabled = !configOwned,
              modifier = Modifier.size(buttonSize),
            )
          }
        }
      }
    }

    PlayerButton.DECODER -> {
      val configOwned = isAnyMpvOptionOwnedByConfig(MpvConfigControlledFeatures.HARDWARE_DECODER)
      if (compact) {
        if (enableLiquidGlass) {
          LiquidIconButton(
            icon = Icons.RoundedFilled.DeveloperBoard,
            onClick = { onOpenSheet(Sheets.Decoders) },
            tint = if (configOwned) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            size = buttonSize,
          )
        } else {
          ControlsButton(
            icon = Icons.RoundedFilled.DeveloperBoard,
            onClick = { onOpenSheet(Sheets.Decoders) },
            enabled = !configOwned,
            modifier = Modifier.size(buttonSize),
          )
        }
      } else {
        if (enableLiquidGlass) {
          LiquidPillButton(
            onClick = {
              if (!configOwned) {
                clickEvent()
                onOpenSheet(Sheets.Decoders)
              }
            },
            isInteractive = !configOwned,
            height = buttonSize,
            horizontalPadding = MaterialTheme.spacing.medium,
          ) {
            Text(
              text = decoder.title,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        } else {
          Surface(
            shape = CircleShape,
            color =
              if (borderless) {
                Color.Transparent
              } else {
                playerButtonContainerColor()
              },
            contentColor =
              if (configOwned) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
              } else if (borderless) {
                controlColor
              } else {
                MaterialTheme.colorScheme.onSurface
              },
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border =
              if (borderless) {
                null
              } else {
                BorderStroke(
                  1.dp,
                  playerButtonBorderColor(),
                )
              },
            modifier =
              Modifier
                .height(buttonSize)
                .clip(CircleShape)
                .clickable(
                  enabled = !configOwned,
                  interactionSource = remember { MutableInteractionSource() },
                  indication = ripple(bounded = true),
                  onClick = {
                    clickEvent()
                    onOpenSheet(Sheets.Decoders)
                  },
                ),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier =
                Modifier
                  .padding(
                    horizontal = MaterialTheme.spacing.medium,
                    vertical = MaterialTheme.spacing.small,
                  ),
            ) {
              Text(
                text = decoder.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }
        }
      }
    }

    PlayerButton.HDR_MODE -> {
      val isHdrEnabled by viewModel.isHdrScreenOutputEnabled.collectAsState()
      val configOwned = isAnyMpvOptionOwnedByConfig(MpvConfigControlledFeatures.HDR_OUTPUT)
      ControlsButton(
        icon = if (isHdrEnabled) Icons.RoundedFilled.HdrOn else Icons.RoundedFilled.HdrOff,
        onClick = viewModel::toggleHdrScreenOutput,
        onLongClick = { onOpenPanel(Panels.HdrScreenOutput) },
        color =
          if (borderless) {
            if (isHdrEnabled) MaterialTheme.colorScheme.primary else controlColor
          } else {
            if (isHdrEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
          },
          enabled = !configOwned,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.SCREEN_ROTATION -> {
      ControlsButton(
        icon = Icons.RoundedFilled.ScreenRotation,
        onClick = viewModel::cycleScreenRotations,
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.FRAME_NAVIGATION -> {
      val isExpanded by viewModel.isFrameNavigationExpanded.collectAsState()
      val isSnapshotLoading by viewModel.isSnapshotLoading.collectAsState()
      val context = LocalContext.current

      AnimatedContent(
        targetState = isExpanded && !compact,
        transitionSpec = {
          (fadeIn(animationSpec = tween(200)) + expandHorizontally(animationSpec = tween(250)))
            .togetherWith(fadeOut(animationSpec = tween(200)) + shrinkHorizontally(animationSpec = tween(250)))
            .using(SizeTransform(clip = false))
        },
        label = "FrameNavExpandCollapse",
      ) { expanded ->
        if (expanded) {
          if (enableLiquidGlass) {
            LiquidPillButton(
              onClick = {},
              isInteractive = false,
              height = buttonSize,
              horizontalPadding = 4.dp,
            ) {
              LiquidIconButton(
                icon = Icons.RoundedFilled.FastRewind,
                onClick = {
                  viewModel.frameStepBackward()
                  viewModel.resetFrameNavigationTimer()
                },
                tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                size = buttonSize - 4.dp,
              )
              LiquidIconButton(
                icon = Icons.RoundedFilled.FastForward,
                onClick = {
                  viewModel.frameStepForward()
                  viewModel.resetFrameNavigationTimer()
                },
                tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                size = buttonSize - 4.dp,
              )
            }
          } else {
            Surface(
              shape = MaterialTheme.shapes.extraLarge,
              color = playerButtonContainerColor(),
              border =
                if (borderless) {
                  null
                } else {
                  BorderStroke(
                    1.dp,
                    playerButtonBorderColor(),
                  )
                },
              modifier = Modifier.height(buttonSize),
            ) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
              ) {
                // Previous frame button
                Surface(
                  shape = CircleShape,
                  color = Color.Transparent,
                  modifier =
                    Modifier
                      .size(buttonSize - 4.dp)
                      .clip(CircleShape)
                      .clickable(onClick = {
                        viewModel.frameStepBackward()
                        viewModel.resetFrameNavigationTimer()
                      }),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    AppSymbolIcon(
                      imageVector = Icons.RoundedFilled.FastRewind,
                      contentDescription =
                        androidx.compose.ui.res.stringResource(
                          app.video.player.R.string.ui_previous_frame,
                        ),
                      tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }



                // Next frame button
                Surface(
                  shape = CircleShape,
                  color = Color.Transparent,
                  modifier =
                    Modifier
                      .size(buttonSize - 4.dp)
                      .clip(CircleShape)
                      .clickable(onClick = {
                        viewModel.frameStepForward()
                        viewModel.resetFrameNavigationTimer()
                      }),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    AppSymbolIcon(
                      imageVector = Icons.RoundedFilled.FastForward,
                      contentDescription =
                        androidx.compose.ui.res.stringResource(
                          app.video.player.R.string.ui_next_frame,
                        ),
                      tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }
              }
            }
          }
        } else {
          // Collapsed: Show camera icon button
          if (enableLiquidGlass) {
            LiquidIconButton(
              icon = Icons.RoundedFilled.CameraAlt,
              onClick = {
                if (compact) {
                  onOpenSheet(Sheets.FrameNavigation)
                } else {
                  viewModel.toggleFrameNavigationExpanded()
                }
              },
              onLongClick = { onOpenSheet(Sheets.FrameNavigation) },
              tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
              size = buttonSize,
            )
          } else {
            ControlsButton(
              icon = Icons.RoundedFilled.CameraAlt,
              onClick = {
                if (compact) {
                  onOpenSheet(Sheets.FrameNavigation)
                } else {
                  viewModel.toggleFrameNavigationExpanded()
                }
              },
              onLongClick = { onOpenSheet(Sheets.FrameNavigation) },
              color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(buttonSize),
            )
          }
        }
      }
    }

    PlayerButton.VIDEO_ZOOM -> {
      val zoomConfigOwned = isMpvOptionOwnedByConfig("video-zoom")
      val panXConfigOwned = isMpvOptionOwnedByConfig("video-pan-x")
      val panYConfigOwned = isMpvOptionOwnedByConfig("video-pan-y")
      val geometryControlsAvailable = !zoomConfigOwned || !panXConfigOwned || !panYConfigOwned
      if (kotlin.math.abs(currentZoom) >= 0.005f && !compact) {
        if (enableLiquidGlass) {
          LiquidPillButton(
            onClick = {
              if (geometryControlsAvailable) {
                clickEvent()
                onOpenSheet(Sheets.VideoZoom)
              }
            },
            onLongClick = {
              if (geometryControlsAvailable) {
                clickEvent()
                viewModel.resetVideoZoom()
              }
            },
            isInteractive = geometryControlsAvailable,
            height = buttonSize,
            horizontalPadding = MaterialTheme.spacing.small,
          ) {
            AppSymbolIcon(
              imageVector = Icons.RoundedFilled.ZoomIn,
              contentDescription =
                androidx.compose.ui.res.stringResource(
                  app.video.player.R.string.player_sheets_zoom_slider_label,
                ),
              tint =
                if (geometryControlsAvailable) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
              modifier = Modifier.size(20.dp),
            )
            val zoomText = String.format("%.0f%%", currentZoom * 100)
            Text(
              text = zoomText,
              maxLines = 1,
              style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
              modifier = Modifier.stableNumericWidth(zoomText),
            )
          }
        } else {
          @OptIn(ExperimentalFoundationApi::class)
          Surface(
            shape = CircleShape,
            color =
              if (borderless) {
                Color.Transparent
              } else {
                playerButtonContainerColor()
              },
            contentColor = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border =
              if (borderless) {
                null
              } else {
                BorderStroke(
                  1.dp,
                  playerButtonBorderColor(),
                )
              },
            modifier =
              Modifier
                .height(buttonSize)
                .clip(CircleShape)
                .combinedClickable(
                  enabled = geometryControlsAvailable,
                  interactionSource = remember { MutableInteractionSource() },
                  indication = ripple(bounded = true),
                  onClick = {
                    clickEvent()
                    onOpenSheet(Sheets.VideoZoom)
                  },
                  onLongClick = {
                    clickEvent()
                    viewModel.resetVideoZoom()
                  },
                ),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier =
                Modifier.padding(
                  horizontal = MaterialTheme.spacing.small,
                  vertical = MaterialTheme.spacing.small,
                ),
            ) {
              AppSymbolIcon(
                imageVector = Icons.RoundedFilled.ZoomIn,
                contentDescription =
                  androidx.compose.ui.res.stringResource(
                    app.video.player.R.string.player_sheets_zoom_slider_label,
                  ),
                tint =
                  if (geometryControlsAvailable) {
                    MaterialTheme.colorScheme.primary
                  } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                  },
                modifier = Modifier.size(20.dp),
              )
              val zoomText = String.format("%.0f%%", currentZoom * 100)
              Text(
                text = zoomText,
                maxLines = 1,
                style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                modifier = Modifier.stableNumericWidth(zoomText),
              )
            }
          }
        }
      } else {
        if (enableLiquidGlass) {
          LiquidIconButton(
            icon = Icons.RoundedFilled.ZoomIn,
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.VideoZoom)
            },
            onLongClick = { viewModel.resetVideoZoom() },
            tint = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            size = buttonSize,
          )
        } else {
          ControlsButton(
            Icons.RoundedFilled.ZoomIn,
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.VideoZoom)
            },
            onLongClick = { viewModel.resetVideoZoom() },
            color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            enabled = geometryControlsAvailable,
            modifier = Modifier.size(buttonSize),
          )
        }
      }
    }

    PlayerButton.PICTURE_IN_PICTURE -> {
      val isAudioOnly by viewModel.isAudioOnly.collectAsState()
      if (!isAudioOnly) {
        ControlsButton(
          Icons.RoundedFilled.PictureInPictureAlt,
          onClick = { activity.enterPipModeHidingOverlay() },
          color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.ASPECT_RATIO -> {
      val configOwned = isAnyMpvOptionOwnedByConfig(MpvConfigControlledFeatures.VIDEO_ASPECT)
      ControlsButton(
        icon =
          when (aspect) {
            VideoAspect.Fit -> Icons.RoundedFilled.AspectRatio
            VideoAspect.Stretch -> Icons.RoundedFilled.ZoomOutMap
            VideoAspect.Crop -> Icons.RoundedFilled.FitScreen
          },
        onClick = {
          when (aspect) {
            VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
            VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
            VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
          }
        },
        onLongClick = { onOpenSheet(Sheets.AspectRatios) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        enabled = !configOwned,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.LOCK_CONTROLS -> {
      ControlsButton(
        Icons.RoundedFilled.LockOpen,
        onClick = viewModel::lockControls,
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.VIDEO_QUALITY -> {
      val showVideoQualitySelector by viewModel.showVideoQualitySelector.collectAsState()
      if (showVideoQualitySelector) {
        ControlsButton(
          icon = button.icon,
          onClick = { onOpenSheet(Sheets.VideoQuality) },
          title = stringResource(R.string.player_video_quality_button),
          color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.AUDIO_TRACK -> {
      val outputConfigOwned = isMpvOptionOwnedByConfig("audio-delay")
      ControlsButton(
        Icons.RoundedFilled.Audiotrack,
        onClick = { onOpenSheet(Sheets.AudioTracks) },
        onLongClick = { if (!outputConfigOwned) onOpenPanel(Panels.AudioDelay) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.SUBTITLES -> {
      val timingConfigOwned =
        isMpvOptionOwnedByConfig("sub-delay") && isMpvOptionOwnedByConfig("sub-speed")
      ControlsButton(
        Icons.RoundedFilled.Subtitles,
        onClick = { onOpenSheet(Sheets.SubtitleTracks) },
        onLongClick = { if (!timingConfigOwned) onOpenPanel(Panels.SubtitleDelay) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.MORE_OPTIONS -> {
      ControlsButton(
        Icons.RoundedFilled.MoreVert,
        onClick = { onOpenSheet(Sheets.More) },
        onLongClick = { onOpenPanel(Panels.VideoFilters) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.EQUALIZER -> {
      val configOwned = isMpvOptionOwnedByConfig("af")
      ControlsButton(
        Icons.RoundedFilled.Equalizer,
        onClick = { onOpenSheet(Sheets.Equalizer) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        enabled = !configOwned,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.SCOPES -> {
      val scopeState by viewModel.mediaScopesUiState.collectAsState()
      ControlsButton(
        icon = button.icon,
        onClick = { onOpenSheet(Sheets.Scopes) },
        color =
          if (scopeState.overlayVisible) {
            MaterialTheme.colorScheme.primary
          } else if (borderless) {
            controlColor
          } else {
            MaterialTheme.colorScheme.onSurface
          },
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.CURRENT_CHAPTER -> {
      val chapter = currentChapter?.let(chapters::getOrNull)
      if (!isPortrait && !compact && chapter != null) {
        CurrentChapter(
          chapter = chapter,
          onClick = { onOpenSheet(Sheets.Chapters) },
          onLongClick = addPlaybackBookmark,
        )
      } else if (chapters.isNotEmpty() || isPortrait || compact) {
        // Small button: always show in portrait/compact, or when chapters exist in landscape
        ControlsButton(
          icon = Icons.RoundedFilled.Bookmarks,
          onClick = { onOpenSheet(Sheets.Chapters) },
          onLongClick = addPlaybackBookmark,
          onLongClickLabel = stringResource(R.string.audiobook_add_bookmark),
          title = stringResource(R.string.btn_label_bookmarks),
          modifier = Modifier.size(buttonSize),
        )
      }
      // If no chapters and landscape/non-compact: hide entirely (emit nothing)
    }

    PlayerButton.REPEAT_MODE -> {
      val repeatMode by viewModel.repeatMode.collectAsState()
      val icon =
        when (repeatMode) {
          app.video.player.ui.player.RepeatMode.OFF -> Icons.RoundedFilled.Repeat
          app.video.player.ui.player.RepeatMode.ONE -> Icons.RoundedFilled.RepeatOne
          app.video.player.ui.player.RepeatMode.ALL -> Icons.RoundedFilled.RepeatOn
        }
      ControlsButton(
        icon = icon,
        onClick = viewModel::cycleRepeatMode,
        color =
          if (borderless) {
            when (repeatMode) {
              app.video.player.ui.player.RepeatMode.OFF -> controlColor
              else -> MaterialTheme.colorScheme.primary
            }
          } else {
            when (repeatMode) {
              app.video.player.ui.player.RepeatMode.OFF -> MaterialTheme.colorScheme.onSurface
              else -> MaterialTheme.colorScheme.primary
            }
          },
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.CUSTOM_SKIP -> {
      val playerPreferences = org.koin.compose.koinInject<app.video.player.preferences.PlayerPreferences>()
      ControlsButton(
        icon = Icons.RoundedFilled.FastForward,
        onClick = { viewModel.seekBy(playerPreferences.customSkipDuration.get()) },
        color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.SHUFFLE -> {
      // Only show shuffle button if there's a playlist (more than one video)
      if (viewModel.hasPlaylistSupport()) {
        val shuffleEnabled by viewModel.shuffleEnabled.collectAsState()
        ControlsButton(
          icon = if (shuffleEnabled) Icons.RoundedFilled.ShuffleOn else Icons.RoundedFilled.Shuffle,
          onClick = viewModel::toggleShuffle,
          color =
            if (borderless) {
              if (shuffleEnabled) MaterialTheme.colorScheme.primary else controlColor
            } else {
              if (shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            },
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.MIRROR -> {
      val transform by viewModel.transformState.collectAsState()
      val configOwned = isMpvOptionOwnedByConfig("vf")
      ControlsButton(
        icon = Icons.RoundedFilled.Flip,
        onClick = viewModel::toggleMirroring,
        color =
          if (borderless) {
            if (transform.isMirrored) MaterialTheme.colorScheme.primary else controlColor
          } else {
            if (transform.isMirrored) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
          },
          enabled = !configOwned,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.VERTICAL_FLIP -> {
      val transform by viewModel.transformState.collectAsState()
      val configOwned = isMpvOptionOwnedByConfig("vf")
      val isVerticalFlipped = transform.isVerticalFlipped
      val vFlipColor =
        if (borderless) {
          if (isVerticalFlipped) MaterialTheme.colorScheme.primary else controlColor
        } else {
          if (isVerticalFlipped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        }
      if (enableLiquidGlass) {
        LiquidIconButton(
          icon = Icons.RoundedFilled.Flip,
          onClick = {
            if (!configOwned) {
              clickEvent()
              viewModel.toggleVerticalFlip()
            }
          },
          tint = if (configOwned) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else vFlipColor,
          size = buttonSize,
          modifier = Modifier.rotate(90f),
        )
      } else {
        Surface(
          shape = CircleShape,
          color =
            if (borderless) {
              Color.Transparent
            } else {
              playerButtonContainerColor()
            },
          contentColor = vFlipColor,
          border =
            if (borderless) {
              null
            } else {
              BorderStroke(
                1.dp,
                playerButtonBorderColor(),
              )
            },
          modifier =
            Modifier
              .size(buttonSize)
              .clip(CircleShape)
              .clickable(
                enabled = !configOwned,
                onClick = {
                  clickEvent()
                  viewModel.toggleVerticalFlip()
                },
              ),
        ) {
          Box(contentAlignment = Alignment.Center) {
            AppSymbolIcon(
              imageVector = Icons.RoundedFilled.Flip,
              contentDescription =
                androidx.compose.ui.res
                  .stringResource(app.video.player.R.string.ui_vertical_flip),
              tint = if (configOwned) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else vFlipColor,
              modifier =
                Modifier
                  .padding(MaterialTheme.spacing.small)
                  .size(20.dp)
                  .rotate(90f),
            )
          }
        }
      }
    }

    PlayerButton.AB_LOOP -> {
      val abLoop by viewModel.abLoopState.collectAsState()
      val isExpanded = abLoop.isExpanded
      val loopA = abLoop.a
      val loopB = abLoop.b
      val reducedMotion = AppMotion.playerReducedMotion()

      AnimatedContent(
        targetState = isExpanded && !compact,
        transitionSpec = {
          val duration = if (reducedMotion) 0 else 180
          (fadeIn(animationSpec = tween(duration)) + expandHorizontally(animationSpec = tween(duration)))
            .togetherWith(fadeOut(animationSpec = tween(duration)) + shrinkHorizontally(animationSpec = tween(duration)))
            .using(SizeTransform(clip = false))
        },
        label = "ABLoopExpandCollapse",
      ) { expanded ->
        if (expanded) {
          if (enableLiquidGlass) {
            LiquidPillButton(
              onClick = {},
              isInteractive = false,
              height = buttonSize,
              horizontalPadding = 4.dp,
            ) {
              LiquidPillButton(
                onClick = { viewModel.setLoopA() },
                modifier =
                  if (loopA == null) Modifier.requiredSize(buttonSize - 4.dp)
                  else Modifier.widthIn(min = buttonSize - 4.dp),
                height = buttonSize - 4.dp,
                horizontalPadding = if (loopA != null) 8.dp else 4.dp,
                surfaceColor = if (loopA != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
              ) {
                Text(
                  text = if (loopA != null) viewModel.formatTimestamp(loopA) else "A",
                  style = MaterialTheme.typography.labelLarge,
                  color = if (loopA != null) MaterialTheme.colorScheme.onTertiaryContainer else if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                )
              }
              LiquidIconButton(
                icon = Icons.RoundedFilled.Close,
                onClick = {
                  viewModel.clearABLoop()
                  viewModel.toggleABLoopExpanded()
                },
                size = buttonSize - 4.dp,
                iconSize = 16.dp,
              )
              LiquidPillButton(
                onClick = { viewModel.setLoopB() },
                modifier =
                  if (loopB == null) Modifier.requiredSize(buttonSize - 4.dp)
                  else Modifier.widthIn(min = buttonSize - 4.dp),
                height = buttonSize - 4.dp,
                horizontalPadding = if (loopB != null) 8.dp else 4.dp,
                surfaceColor = if (loopB != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
              ) {
                Text(
                  text = if (loopB != null) viewModel.formatTimestamp(loopB) else "B",
                  style = MaterialTheme.typography.labelLarge,
                  color = if (loopB != null) MaterialTheme.colorScheme.onTertiaryContainer else if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          } else {
            Surface(
              shape = MaterialTheme.shapes.extraLarge,
              color = playerButtonContainerColor(),
              border =
                if (borderless) {
                  null
                } else {
                  BorderStroke(
                    1.dp,
                    playerButtonBorderColor(),
                  )
                },
              modifier = Modifier.height(buttonSize),
            ) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
              ) {
                // Point A Button - always transparent background
                Surface(
                  shape = CircleShape,
                  color = if (loopA != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
                  modifier =
                    Modifier
                      .height(buttonSize - 4.dp)
                      .widthIn(min = buttonSize - 4.dp)
                      .clip(CircleShape)
                      .clickable(onClick = { viewModel.setLoopA() }),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                      text = if (loopA != null) viewModel.formatTimestamp(loopA) else "A",
                      style = MaterialTheme.typography.labelLarge,
                      color =
                        if (loopA != null) {
                          MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                          if (borderless) controlColor else MaterialTheme.colorScheme.onSurface
                        },
                      modifier = Modifier.padding(horizontal = if (loopA != null) 8.dp else 0.dp),
                    )
                  }
                }

                // Clear/Close Button - always has background
                Surface(
                  shape = CircleShape,
                  color = playerButtonContainerColor(),
                  border = BorderStroke(1.dp, playerButtonBorderColor()),
                  modifier =
                    Modifier
                      .size(buttonSize - 4.dp)
                      .clip(CircleShape)
                      .clickable(onClick = {
                        viewModel.clearABLoop()
                        viewModel.toggleABLoopExpanded()
                      }),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    AppSymbolIcon(
                      imageVector = Icons.RoundedFilled.Close,
                      contentDescription =
                        androidx.compose.ui.res.stringResource(
                          app.video.player.R.string.ui_clear_loop,
                        ),
                      tint = MaterialTheme.colorScheme.onSurface,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                }

                // Point B Button - always transparent background
                Surface(
                  shape = CircleShape,
                  color = if (loopB != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
                  modifier =
                    Modifier
                      .height(buttonSize - 4.dp)
                      .widthIn(min = buttonSize - 4.dp)
                      .clip(CircleShape)
                      .clickable(onClick = { viewModel.setLoopB() }),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                      text = if (loopB != null) viewModel.formatTimestamp(loopB) else "B",
                      style = MaterialTheme.typography.labelLarge,
                      color =
                        if (loopB != null) {
                          MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                          if (borderless) controlColor else MaterialTheme.colorScheme.onSurface
                        },
                      modifier = Modifier.padding(horizontal = if (loopB != null) 8.dp else 0.dp),
                    )
                  }
                }
              }
            }
          }
        } else {
          // Collapsed: Show the custom A-B loop icon
          val onLoopClick = {
            clickEvent()
            if (compact) {
              when {
                loopA == null -> viewModel.setLoopA()
                loopB == null -> viewModel.setLoopB()
                else -> viewModel.clearABLoop()
              }
            } else {
              viewModel.toggleABLoopExpanded()
            }
          }
          if (enableLiquidGlass) {
            LiquidPillButton(
              onClick = onLoopClick,
              height = buttonSize,
              horizontalPadding = 0.dp,
              modifier = Modifier.size(buttonSize),
            ) {
              AbLoopIcon(
                modifier = Modifier.size(30.dp),
                tint =
                  if (loopA != null &&
                    loopB != null
                  ) {
                    MaterialTheme.colorScheme.primary
                  } else {
                    MaterialTheme.colorScheme.onSurface
                  },
                isASet = loopA != null,
                isBSet = loopB != null,
              )
            }
          } else {
            Surface(
              shape = CircleShape,
              color =
                if (borderless) {
                  Color.Transparent
                } else {
                  playerButtonContainerColor()
                },
              border =
                if (borderless) {
                  null
                } else {
                  BorderStroke(
                    1.dp,
                    playerButtonBorderColor(),
                  )
                },
              modifier =
                Modifier
                  .size(buttonSize)
                  .clip(CircleShape)
                  .clickable(onClick = onLoopClick),
            ) {
              Box(contentAlignment = Alignment.Center) {
                AbLoopIcon(
                  modifier = Modifier.size(30.dp),
                  tint =
                    if (loopA != null &&
                      loopB != null
                    ) {
                      MaterialTheme.colorScheme.primary
                    } else {
                      MaterialTheme.colorScheme.onSurface
                    },
                  isASet = loopA != null,
                  isBSet = loopB != null,
                )
              }
            }
          }
        }
      }
    }

    PlayerButton.BACKGROUND_PLAYBACK -> {
      val currentItem = PlaybackSession.state.collectAsState().value.currentItem
      val isAudioOnly by viewModel.isAudioOnly.collectAsState()
      val isYouTubeVideo =
        currentItem != null &&
          app.video.player.ui.player.YouTubePlaybackResolver.isYouTubeItem(currentItem) &&
          !isAudioOnly
      val ytStore = org.koin.compose.koinInject<app.video.player.data.youtube.YouTubeTabStore>()
      val ytConfig by ytStore.config.collectAsState()
      val globalBgEnabled by PlaybackSession.videoBackgroundPlaybackEnabled.collectAsState(
        initial = PlaybackSession.isVideoBackgroundPlaybackEnabled(),
      )
      val backgroundPlaybackEnabled =
        if (isYouTubeVideo) {
          ytConfig.videoBackgroundBehavior ==
            app.video.player.data.youtube.YouTubeBackgroundBehavior.BACKGROUND_AUDIO
        } else {
          globalBgEnabled
        }
      ControlsButton(
        icon = button.icon,
        onClick = { activity.toggleBackgroundPlayback() },
        color =
          if (backgroundPlaybackEnabled) {
            MaterialTheme.colorScheme.primary
          } else if (borderless) {
            controlColor
          } else {
            MaterialTheme.colorScheme.onSurface
          },
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.AUDIO_MODE -> {
      val currentItem = PlaybackSession.state.collectAsState().value.currentItem
      val isAudioOnly by viewModel.isAudioOnly.collectAsState()
      val canSwitchToVideo by viewModel.canSwitchToVideo.collectAsState()
      val showButton =
        currentItem?.audiobook == null &&
          (!isAudioOnly || canSwitchToVideo)
      if (showButton) {
        ControlsButton(
          icon = if (isAudioOnly) Icons.RoundedFilled.Videocam else button.icon,
          onClick = {
            clickEvent()
            if (isAudioOnly) {
              viewModel.switchToVideoMode(context = activity)
            } else {
              viewModel.switchToAudioMode()
            }
          },
          title =
            stringResource(
              if (isAudioOnly) R.string.player_switch_to_video else R.string.player_switch_to_audio,
            ),
          color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.AMBIENT_MODE -> {
      val isAmbientEnabled by viewModel.isAmbientEnabled.collectAsState()
      val configOwned = isAnyMpvOptionOwnedByConfig(MpvConfigControlledFeatures.AMBIENT)
      val ambientColor =
        if (configOwned) {
          MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        } else if (isAmbientEnabled) {
          MaterialTheme.colorScheme.primary
        } else if (borderless) {
          controlColor
        } else {
          MaterialTheme.colorScheme.onSurface
        }
      if (enableLiquidGlass) {
        LiquidIconButton(
          icon = if (isAmbientEnabled) Icons.RoundedFilled.BlurOn else Icons.RoundedFilled.BlurOff,
          onClick = {
            if (!configOwned) {
              clickEvent()
              viewModel.toggleAmbientMode()
            }
          },
          onLongClick = {
            if (!configOwned) {
              clickEvent()
              onOpenSheet(Sheets.AmbientConfig)
            }
          },
          tint = ambientColor,
          size = buttonSize,
          iconSize = 24.dp,
        )
      } else {
        @OptIn(ExperimentalFoundationApi::class)
        Surface(
          shape = CircleShape,
          color =
            if (borderless) {
              Color.Transparent
            } else {
              playerButtonContainerColor()
            },
          contentColor =
            if (isAmbientEnabled) {
              MaterialTheme.colorScheme.primary
            } else {
              if (borderless) controlColor else MaterialTheme.colorScheme.onSurface
            },
          border =
            if (borderless) {
              null
            } else {
              BorderStroke(
                1.dp,
                playerButtonBorderColor(),
              )
            },
          modifier =
            Modifier
              .size(buttonSize)
              .clip(CircleShape)
              .combinedClickable(
                enabled = !configOwned,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = {
                  clickEvent()
                  viewModel.toggleAmbientMode()
                },
                onLongClick = {
                  clickEvent()
                  onOpenSheet(Sheets.AmbientConfig)
                },
              ),
        ) {
          Box(contentAlignment = Alignment.Center) {
            AppSymbolIcon(
              imageVector = if (isAmbientEnabled) Icons.RoundedFilled.BlurOn else Icons.RoundedFilled.BlurOff,
              contentDescription =
                androidx.compose.ui.res
                  .stringResource(app.video.player.R.string.ui_ambience_mode),
              tint =
                if (configOwned) {
                  MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                } else if (isAmbientEnabled) {
                  MaterialTheme.colorScheme.primary
                } else if (borderless) {
                  controlColor
                } else {
                  MaterialTheme.colorScheme.onSurface
                },
              modifier = Modifier.size(24.dp),
            )
          }
        }
      }
    }

    PlayerButton.POST_PROCESSING -> {
      val isPostProcessingEnabled by viewModel.isPostProcessingEnabled.collectAsState()
      val postProcColor =
        if (isPostProcessingEnabled) {
          MaterialTheme.colorScheme.primary
        } else if (borderless) {
          controlColor
        } else {
          MaterialTheme.colorScheme.onSurface
        }
      if (enableLiquidGlass) {
        LiquidIconButton(
          icon = Icons.RoundedFilled.PostProcessing,
          onClick = {
            clickEvent()
            viewModel.togglePostProcessing()
          },
          onLongClick = {
            clickEvent()
            onOpenSheet(Sheets.PostProcessingConfig)
          },
          tint = postProcColor,
          size = buttonSize,
          iconSize = 24.dp,
        )
      } else {
        @OptIn(ExperimentalFoundationApi::class)
        Surface(
          shape = CircleShape,
          color =
            if (borderless) {
              Color.Transparent
            } else {
              playerButtonContainerColor()
            },
          contentColor =
            if (isPostProcessingEnabled) {
              MaterialTheme.colorScheme.primary
            } else {
              if (borderless) controlColor else MaterialTheme.colorScheme.onSurface
            },
          border =
            if (borderless) {
              null
            } else {
              BorderStroke(
                1.dp,
                playerButtonBorderColor(),
              )
            },
          modifier =
            Modifier
              .size(buttonSize)
              .clip(CircleShape)
              .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = {
                  clickEvent()
                  viewModel.togglePostProcessing()
                },
                onLongClick = {
                  clickEvent()
                  onOpenSheet(Sheets.PostProcessingConfig)
                },
              ),
        ) {
          Box(contentAlignment = Alignment.Center) {
            AppSymbolIcon(
              imageVector = Icons.RoundedFilled.PostProcessing,
              contentDescription =
                androidx.compose.ui.res
                  .stringResource(app.video.player.R.string.btn_label_post_processing),
              tint =
                if (isPostProcessingEnabled) {
                  MaterialTheme.colorScheme.primary
                } else if (borderless) {
                  controlColor
                } else {
                  MaterialTheme.colorScheme.onSurface
                },
              modifier = Modifier.size(24.dp),
            )
          }
        }
      }
    }

    PlayerButton.BATTERY_SAVER -> {
      val isBatterySaver by viewModel.isBatterySaver.collectAsState()
      val batterySaverColor =
        if (isBatterySaver) {
          MaterialTheme.colorScheme.primary
        } else if (borderless) {
          controlColor
        } else {
          MaterialTheme.colorScheme.onSurface
        }
      ControlsButton(
        icon = Icons.RoundedFilled.Bolt,
        onClick = {
          clickEvent()
          viewModel.toggleBatterySaver()
        },
        color = batterySaverColor,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.TIME_NETWORK -> {
      val clockFormat by playerPreferences.clockFormat.collectAsState()
      val stat by rememberTimeAndNetworkStat(clockFormat)
      val toggleTimeAndNetwork = {
        if (PlaybackSession.getPropertyBoolean("user-data/mpv/console/open") == true) {
          PlaybackSession.command("script-message-to", "console", "disable")
        }
        if (statisticsPage == 6) {
          advancedPreferences.enabledStatisticsPage.set(0)
        } else {
          if (statisticsPage in 1..5) {
            PlaybackSession.command("script-binding", "stats/display-stats-toggle")
          }
          advancedPreferences.enabledStatisticsPage.set(6)
        }
        onOpenSheet(Sheets.None)
      }
      if (compact) {
        if (enableLiquidGlass) {
          LiquidIconButton(
            icon = Icons.RoundedFilled.AccessTime,
            onClick = toggleTimeAndNetwork,
            size = buttonSize,
          )
        } else {
          ControlsButton(
            icon = Icons.RoundedFilled.AccessTime,
            onClick = toggleTimeAndNetwork,
            modifier = Modifier.size(buttonSize),
          )
        }
      } else {
        if (enableLiquidGlass) {
          LiquidPillButton(
            onClick = {
              clickEvent()
              toggleTimeAndNetwork()
            },
            height = buttonSize,
            horizontalPadding = MaterialTheme.spacing.small,
            modifier = Modifier.widthIn(min = 176.dp),
          ) {
            AppSymbolIcon(
              imageVector = Icons.RoundedFilled.AccessTime,
              contentDescription =
                androidx.compose.ui.res
                  .stringResource(app.video.player.R.string.ui_time_and_network),
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "${stat.time} • ${stat.network}",
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        } else {
          Surface(
            shape = CircleShape,
            color =
              if (borderless) {
                Color.Transparent
              } else {
                playerButtonContainerColor()
              },
            contentColor = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            border =
              if (borderless) {
                null
              } else {
                BorderStroke(
                  1.dp,
                  playerButtonBorderColor(),
                )
              },
            modifier =
              Modifier
                .height(buttonSize)
                .clip(CircleShape)
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = ripple(bounded = true),
                  onClick = {
                    clickEvent()
                    toggleTimeAndNetwork()
                  },
                ),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier =
                Modifier
                  .widthIn(min = 176.dp)
                  .padding(horizontal = MaterialTheme.spacing.small),
            ) {
              AppSymbolIcon(
                imageVector = Icons.RoundedFilled.AccessTime,
                contentDescription =
                  androidx.compose.ui.res
                    .stringResource(app.video.player.R.string.ui_time_and_network),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "${stat.time} • ${stat.network}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }

      PlayerButton.SHARE -> {
        val currentItem = PlaybackSession.state.collectAsState().value.currentItem
        val shareCtx = androidx.compose.ui.platform.LocalContext.current
        if (currentItem != null) {
          ControlsButton(
            icon = button.icon,
            onClick = {
              clickEvent()
              sharePlaybackItem(shareCtx, currentItem)
            },
            title = "Share",
            color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(buttonSize),
          )
        }
      }

      PlayerButton.DOWNLOAD -> {
        val currentItem = PlaybackSession.state.collectAsState().value.currentItem
        val downloadController = LocalYouTubePlayerDownloadController.current
        if (currentItem != null &&
          app.video.player.ui.player.YouTubePlaybackResolver.isYouTubeItem(currentItem) &&
          downloadController != null
        ) {
          ControlsButton(
            icon = button.icon,
            onClick = {
              clickEvent()
              downloadController.triggerDownload(currentItem)
            },
            title = "Download",
            color = if (borderless) controlColor else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(buttonSize),
          )
        }
      }

      PlayerButton.NONE -> { // Do nothing
      }
    }
  }
}

private data class TimeAndNetworkStat(
  val time: String,
  val network: String,
  val battery: String,
)

internal data class BatterySnapshot(
  val percentageText: String,
  val rateText: String,
  val wattsText: String,
  val tempText: String,
)

internal fun readBatterySnapshot(context: Context): BatterySnapshot {
  val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
  val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
  val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
  val percentage =
    if (level >= 0 && scale > 0) {
      ((level.toFloat() / scale.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    } else {
      null
    }

  val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
  val currentMicroAmps =
    listOf(
      batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
      batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE),
    ).firstOrNull { value ->
      value != null && value != Long.MIN_VALUE && value != 0L
    }

  val voltageMilliVolts = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }

  val status =
    batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
      ?: BatteryManager.BATTERY_STATUS_UNKNOWN
  val statusText =
    when (status) {
      BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
      BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
      BatteryManager.BATTERY_STATUS_FULL -> "Full"
      BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
      else ->
        when {
          (currentMicroAmps ?: 0L) > 0L -> "Charging"
          (currentMicroAmps ?: 0L) < 0L -> "Discharging"
          else -> "Unknown"
        }
    }

  val currentMilliAmps = currentMicroAmps?.let { abs(it).toFloat() / 1000f }?.takeIf { it > 0f }
  val rateText =
    if (currentMilliAmps != null && statusText != "Full" && statusText != "Unknown") {
      val formattedCurrent =
        if (currentMilliAmps >= 100f) {
          String.format("%.0f mA", currentMilliAmps)
        } else {
          String.format("%.1f mA", currentMilliAmps)
        }
      "$statusText $formattedCurrent"
    } else {
      statusText
    }

  val wattsText =
    if (currentMilliAmps != null && voltageMilliVolts != null && voltageMilliVolts > 0) {
      val watts = (currentMilliAmps / 1000f) * (voltageMilliVolts / 1000f)
      String.format("%.2f W", watts)
    } else {
      "-- W"
    }

  val tempCelsius = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }
  val tempText =
    if (tempCelsius != null) {
      String.format("%.1f°C", tempCelsius / 10f)
    } else {
      "--°C"
    }

  return BatterySnapshot(
    percentageText = percentage?.let { "$it%" } ?: "--%",
    rateText = rateText,
    wattsText = wattsText,
    tempText = tempText,
  )
}

@Composable
private fun rememberTimeAndNetworkStat(
  clockFormat: PlayerClockFormat,
): androidx.compose.runtime.State<TimeAndNetworkStat> {
  val context = LocalContext.current.applicationContext
  return produceState(
    initialValue = TimeAndNetworkStat("--:--", "0 KB/s | --%", "--%"),
    key1 = clockFormat,
  ) {
    while (true) {
      val now = formatClock(context, clockFormat)
      val bps = readNetworkBytesPerSecond()
      val network =
        when {
          bps >= 1024 * 1024 -> String.format("%.1f MB/s", bps / (1024 * 1024))
          bps >= 1024 -> String.format("%.0f KB/s", bps / 1024)
          else -> "${bps.toInt()} B/s"
        }
      val battery = readBatterySnapshot(context).percentageText
      value = TimeAndNetworkStat(now, "$network | $battery", battery)
      delay(1000)
    }
  }
}

internal fun formatClock(
  context: Context,
  clockFormat: PlayerClockFormat,
  millis: Long = System.currentTimeMillis(),
): String {
  val use24Hour =
    when (clockFormat) {
      PlayerClockFormat.SYSTEM -> DateFormat.is24HourFormat(context)
      PlayerClockFormat.TWELVE_HOUR -> false
      PlayerClockFormat.TWENTY_FOUR_HOUR -> true
    }
  return DateFormat.format(if (use24Hour) "HH:mm" else "h:mm a", millis).toString()
}

private fun readNetworkBytesPerSecond(): Double {
  val directBytesPerSecond =
    listOf("cache-speed")
      .asSequence()
      .mapNotNull { name -> runCatching { PlaybackSession.getPropertyDouble(name) }.getOrNull() }
      .firstOrNull { it > 0.0 }

  if (directBytesPerSecond != null) return directBytesPerSecond

  // Do not fall back to video-bitrate/audio-bitrate here. Those properties are optional and
  // routinely become unavailable during seeks/reconfigures; querying them once per second only
  // creates native error spam and the sum is not a reliable measurement of network throughput.
  return 0.0
}

