/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.ui.preferences

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Color
import app.video.player.ui.theme.LocalAppWallpaperActive
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import me.zhanghai.compose.preference.preferenceTheme

/**
 * Shared visual contract for every preference-backed settings screen.
 *
 * Preference storage remains owned by ComposePreference; this wrapper only supplies HorizonPlayer's
 * expressive density, hierarchy and semantic colors so individual screens cannot silently drift
 * back to the library defaults.
 */
@Composable
internal fun ProvideExpressivePreferenceLocals(
  horizontalSpacing: Dp = 16.dp,
  content: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val typography = MaterialTheme.typography
  val isWallpaperActive = LocalAppWallpaperActive.current
  val isAndroid17 = isAndroid17SettingsStyle()
  val titleColor = if (isWallpaperActive) Color.White else colors.onSurface
  val summaryColor = if (isWallpaperActive) Color.White.copy(alpha = 0.82f) else colors.onSurfaceVariant
  ProvidePreferenceLocals(
    theme =
      preferenceTheme(
        categoryPadding = if (isAndroid17) {
          PaddingValues(start = 24.dp, top = 22.dp, end = 24.dp, bottom = 6.dp)
        } else {
          PaddingValues(start = 24.dp, top = 22.dp, end = 24.dp, bottom = 10.dp)
        },
        categoryColor = colors.primary,
        categoryTextStyle = if (isAndroid17) {
          typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        } else {
          typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        },
        padding = if (isAndroid17) {
          PaddingValues(horizontal = 16.dp, vertical = 13.dp)
        } else {
          PaddingValues(horizontal = 20.dp, vertical = 16.dp)
        },
        horizontalSpacing = horizontalSpacing,
        verticalSpacing = 4.dp,
        iconContainerMinWidth = 48.dp,
        iconColor = colors.primary,
        titleColor = titleColor,
        titleTextStyle = if (isAndroid17) {
          typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        } else {
          typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
        },
        summaryColor = summaryColor,
        summaryTextStyle = if (isAndroid17) {
          typography.bodySmall.copy(fontSize = 12.5.sp)
        } else {
          typography.bodyMedium
        },
        dividerHeight = 20.dp,
      ),
    content = content,
  )
}
