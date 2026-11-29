package app.video.player.ui.player.controls.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.video.player.preferences.MusicPlayingIndicatorStyle

/**
 * A sleek mini audio visualizer bar indicator that animates when playing
 * and pauses smoothly at resting height when playback is paused.
 */
@Composable
fun MiniAudioVisualizer(
  isPlaying: Boolean,
  modifier: Modifier = Modifier,
  color: Color = MaterialTheme.colorScheme.primary,
  barCount: Int = 3,
  barWidth: Dp = 2.5.dp,
  barSpacing: Dp = 2.dp,
) {
  val infiniteTransition = rememberInfiniteTransition(label = "mini_visualizer_bars")

  val bar1Target by if (isPlaying) {
    infiniteTransition.animateFloat(
      initialValue = 0.2f,
      targetValue = 0.95f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 480, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "bar_1",
    )
  } else {
    remember { mutableFloatStateOf(0.3f) }
  }

  val bar2Target by if (isPlaying) {
    infiniteTransition.animateFloat(
      initialValue = 0.4f,
      targetValue = 1.0f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 620, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "bar_2",
    )
  } else {
    remember { mutableFloatStateOf(0.65f) }
  }

  val bar3Target by if (isPlaying) {
    infiniteTransition.animateFloat(
      initialValue = 0.2f,
      targetValue = 0.85f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 400, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "bar_3",
    )
  } else {
    remember { mutableFloatStateOf(0.25f) }
  }

  val bar4Target by if (isPlaying) {
    infiniteTransition.animateFloat(
      initialValue = 0.3f,
      targetValue = 0.75f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 540, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "bar_4",
    )
  } else {
    remember { mutableFloatStateOf(0.45f) }
  }

  val bar1Height by animateFloatAsState(targetValue = bar1Target, label = "bar1_smooth")
  val bar2Height by animateFloatAsState(targetValue = bar2Target, label = "bar2_smooth")
  val bar3Height by animateFloatAsState(targetValue = bar3Target, label = "bar3_smooth")
  val bar4Height by animateFloatAsState(targetValue = bar4Target, label = "bar4_smooth")

  val anims = listOf(bar1Height, bar2Height, bar3Height, bar4Height)

  Canvas(modifier = modifier) {
    val count = barCount.coerceIn(2, 4)
    val widthPx = barWidth.toPx()
    val spacingPx = barSpacing.toPx()
    val totalWidth = count * widthPx + (count - 1) * spacingPx
    val startX = (size.width - totalWidth) / 2f
    val cornerRadius = CornerRadius(widthPx / 2f, widthPx / 2f)

    for (i in 0 until count) {
      val barHeightFraction = anims[i % anims.size].coerceIn(0.15f, 1f)
      val barHeight = size.height * barHeightFraction
      val x = startX + i * (widthPx + spacingPx)
      val y = size.height - barHeight

      drawRoundRect(
        color = color,
        topLeft = Offset(x, y),
        size = Size(widthPx, barHeight),
        cornerRadius = cornerRadius,
      )
    }
  }
}

/**
 * Renders the currently-playing indicator overlay on a music card's artwork without obscuring the
 * center cover art, styled by [style] (FrostedPill, CornerVinyl, or CornerEqChip).
 */
@Composable
fun BoxScope.MusicPlayingArtworkIndicator(
  style: MusicPlayingIndicatorStyle,
  isPlaybackActive: Boolean,
  compact: Boolean = false,
) {
  val primary = MaterialTheme.colorScheme.primary
  val edgePadding = if (compact) 4.dp else 7.dp

  when (style) {
    MusicPlayingIndicatorStyle.FrostedPill -> {
      Surface(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(edgePadding),
        shape = RoundedCornerShape(999.dp),
        color = Color(0xCC14161F),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.72f)),
        shadowElevation = 6.dp,
      ) {
        Row(
          modifier = Modifier.padding(
            horizontal = if (compact) 5.dp else 7.dp,
            vertical = if (compact) 3.dp else 4.dp,
          ),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          MiniAudioVisualizer(
            isPlaying = isPlaybackActive,
            color = primary,
            barCount = 3,
            barWidth = if (compact) 1.8.dp else 2.2.dp,
            barSpacing = 1.5.dp,
            modifier = Modifier.size(
              width = if (compact) 9.dp else 11.dp,
              height = if (compact) 9.dp else 11.dp,
            ),
          )
          if (!compact) {
            Text(
              text = if (isPlaybackActive) "PLAYING" else "PAUSED",
              style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.5.sp,
              ),
              color = Color.White,
            )
          }
        }
      }
    }

    MusicPlayingIndicatorStyle.CornerVinyl -> {
      val rotation = remember { Animatable(0f) }
      LaunchedEffect(isPlaybackActive) {
        if (isPlaybackActive) {
          while (true) {
            val start = rotation.value % 360f
            rotation.snapTo(start)
            rotation.animateTo(
              targetValue = start + 360f,
              animationSpec = tween(durationMillis = 3600, easing = LinearEasing),
            )
          }
        }
      }

      if (!compact) {
        Box(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(3.dp)
            .background(
              Brush.horizontalGradient(
                colors = listOf(
                  primary.copy(alpha = 0.95f),
                  MaterialTheme.colorScheme.tertiary.copy(alpha = 0.75f),
                  primary.copy(alpha = 0.25f),
                ),
              ),
            ),
        )
      }

      val discSize = if (compact) 22.dp else 32.dp
      Surface(
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(edgePadding)
          .size(discSize),
        shape = CircleShape,
        color = Color(0xFF12131A),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        shadowElevation = 6.dp,
      ) {
        Canvas(
          modifier = Modifier
            .size(discSize)
            .graphicsLayer { rotationZ = rotation.value },
        ) {
          val radius = size.minDimension / 2f
          val center = Offset(size.width / 2f, size.height / 2f)
          drawCircle(
            color = Color(0xFF191B24),
            radius = radius,
            center = center,
          )
          drawCircle(
            color = Color.White.copy(alpha = 0.14f),
            radius = radius * 0.72f,
            center = center,
            style = Stroke(width = 1.dp.toPx()),
          )
          drawCircle(
            color = Color.White.copy(alpha = 0.10f),
            radius = radius * 0.54f,
            center = center,
            style = Stroke(width = 0.8.dp.toPx()),
          )
          drawCircle(
            color = primary,
            radius = radius * 0.34f,
            center = center,
          )
          drawCircle(
            color = Color(0xFF12131A),
            radius = radius * 0.12f,
            center = center,
          )
        }
      }
    }

    MusicPlayingIndicatorStyle.CornerEqChip -> {
      val chipSize = if (compact) 22.dp else 32.dp
      Surface(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(edgePadding)
          .size(chipSize),
        shape = RoundedCornerShape(if (compact) 7.dp else 10.dp),
        color = Color(0xCC211D30),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.65f)),
        shadowElevation = 6.dp,
      ) {
        Box(contentAlignment = Alignment.Center) {
          MiniAudioVisualizer(
            isPlaying = isPlaybackActive,
            color = primary,
            barCount = 3,
            barWidth = if (compact) 2.dp else 2.6.dp,
            barSpacing = if (compact) 1.5.dp else 2.dp,
            modifier = Modifier.size(if (compact) 12.dp else 16.dp),
          )
        }
      }
    }
  }
}

/**
 * Compact "Active • Now Playing" status row rendered below the song title/subtitle when
 * [MusicPlayingIndicatorStyle.CornerEqChip] is selected.
 */
@Composable
fun MusicPlayingStatusRow(
  isPlaybackActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val primary = MaterialTheme.colorScheme.primary
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    MiniAudioVisualizer(
      isPlaying = isPlaybackActive,
      color = primary,
      barCount = 3,
      barWidth = 1.8.dp,
      barSpacing = 1.5.dp,
      modifier = Modifier.size(width = 10.dp, height = 10.dp),
    )
    Text(
      text = if (isPlaybackActive) "Active" else "Paused",
      style = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
      ),
      color = primary,
    )
    Surface(
      shape = RoundedCornerShape(999.dp),
      color = primary.copy(alpha = 0.16f),
      border = BorderStroke(0.5.dp, primary.copy(alpha = 0.45f)),
    ) {
      Text(
        text = "Now Playing",
        style = MaterialTheme.typography.labelSmall.copy(
          fontSize = 8.5.sp,
          fontWeight = FontWeight.Bold,
        ),
        color = primary,
        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
      )
    }
  }
}
