/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser.components

import android.os.Build
import app.video.player.ui.components.AppToast as Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import app.video.player.ui.browser.profile.rememberProfileAvatar
import app.video.player.presentation.components.AppDropdownMenu as DropdownMenu
import app.video.player.presentation.components.AppDropdownMenuItem as DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import app.video.player.ui.background.SeasonalEvent
import app.video.player.ui.background.rememberSeasonalEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.sp
import app.video.player.R
import app.video.player.preferences.AppearancePreferences
import app.video.player.preferences.preference.collectAsState
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.presentation.components.captureLiquidGlassBackdrop
import app.video.player.presentation.components.rememberLiquidGlassBackdrop
import app.video.player.presentation.components.rememberSceneGlassBackdrop
import app.video.player.ui.liquidglass.appGlassSurface
import app.video.player.ui.liquidglass.drawShapeTint
import app.video.player.ui.liquidglass.liquidGlassActive
import app.video.player.ui.liquidglass.liquidGlassEffects
import app.video.player.ui.liquidglass.rememberLiquidGlassSettings
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import app.video.player.ui.player.controls.components.tvFocusHighlight
import app.video.player.ui.theme.DarkMode
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.utils.rememberAppHaptics
import app.video.player.ui.theme.LocalThemeTransitionState
import app.video.player.ui.theme.LocalAppWallpaperActive
import app.video.player.ui.theme.onWallpaper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import app.video.player.ui.browser.NavigationBarState

private fun Modifier.browserTopBarFocus(enabled: Boolean = true): Modifier =
  tvFocusHighlight(CircleShape, enabled = enabled, focusedScale = 1.06f)

@Composable
private fun SeasonalTitleIcon(event: SeasonalEvent, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val greeting = stringResource(event.greetingRes)
  val toast = remember(context) { Toast.makeText(context.applicationContext, "", Toast.LENGTH_SHORT) }
  DisposableEffect(toast) {
    onDispose { toast.cancel() }
  }
  IconButton(
    onClick = {
      toast.setText(greeting)
      toast.withIcon(event.icon)
      toast.show()
    },
    modifier = modifier.size(32.dp).browserTopBarFocus().semantics { contentDescription = greeting },
  ) {
    Text(
      text = event.icon,
      fontSize = 24.sp,
      lineHeight = 28.sp,
      modifier = Modifier.clearAndSetSemantics { },
    )
  }
}

/**
 * Top-bar action matching the built-in [BrowserTopBar] actions (touch target, spacing, 24dp icon,
 * TV focus), for screens that add their own actions via `additionalActions`.
 */
@Composable
fun BrowserTopBarActionButton(
  icon: app.video.player.ui.icons.AppIcon,
  contentDescription: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tint: Color = MaterialTheme.colorScheme.secondary.onWallpaper(),
) {
  IconButton(
    onClick = onClick,
    modifier = modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
  ) {
    Icon(
      icon,
      contentDescription = contentDescription,
      modifier = Modifier.size(24.dp),
      tint = tint,
    )
  }
}

/**
 * Unified top bar for browser screens that switches between normal and selection modes
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserTopBar(
  title: String,
  isInSelectionMode: Boolean,
  selectedCount: Int,
  totalCount: Int,
  onCancelSelection: () -> Unit,
  modifier: Modifier = Modifier,
  onBackClick: (() -> Unit)? = null,
  onSortClick: (() -> Unit)? = null,
  onSearchClick: (() -> Unit)? = null,
  onRequestClick: (() -> Unit)? = null,
  onSettingsClick: (() -> Unit)? = null,
  onDeleteClick: (() -> Unit)? = null,
  onRenameClick: (() -> Unit)? = null,
  isSingleSelection: Boolean = false,
  onInfoClick: (() -> Unit)? = null,
  onShareClick: (() -> Unit)? = null,
  onPlayClick: (() -> Unit)? = null,
  onBlacklistClick: (() -> Unit)? = null,
  onSelectAll: (() -> Unit)? = null,
  onInvertSelection: (() -> Unit)? = null,
  onDeselectAll: (() -> Unit)? = null,
  preSearchActions: @Composable RowScope.() -> Unit = { },
  postSearchActions: @Composable RowScope.() -> Unit = { },
  additionalActions: @Composable RowScope.() -> Unit = { },
  titleTrailing: (@Composable RowScope.() -> Unit)? = null,
  onTitleLongPress: (() -> Unit)? = null,
  onTitleDoubleTap: (() -> Unit)? = null,
  onMoveToSecureClick: (() -> Unit)? = null,
  useRemoveIcon: Boolean = false,
  onRestoreClick: (() -> Unit)? = null,
  colors: TopAppBarColors? = null,
  forceHeadlineSmall: Boolean = false,
  showBetaBadge: Boolean = false,
  customTitle: (@Composable () -> Unit)? = null,
  subCategoryContent: (@Composable () -> Unit)? = null,
) {
  val reducedMotion = AppMotion.shouldReduceMotion()
  val haptics = rememberAppHaptics()
  AnimatedContent(
    targetState = isInSelectionMode,
    modifier = modifier,
    transitionSpec = {
      val enter = fadeIn(tween(if (reducedMotion) 0 else 180))
      val exit = fadeOut(tween(if (reducedMotion) 0 else 100))
      if (reducedMotion) {
        (enter togetherWith exit).using(null)
      } else {
        ((enter + slideInVertically(tween(180)) { it / 10 }) togetherWith exit).using(null)
      }
    },
    label = "browserToolbarMode",
  ) { selectionMode ->
    val outgoing = selectionMode != isInSelectionMode
    val toolbarModifier =
      if (outgoing) {
        Modifier.clearAndSetSemantics { }
          .onPreviewKeyEvent { true }
          .pointerInput(Unit) {
            awaitPointerEventScope {
              while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
          }
      } else {
        Modifier
      }
    if (selectionMode) {
      SelectionTopBar(
        selectedCount = selectedCount,
        totalCount = totalCount,
        onCancel = {
          onCancelSelection()
          if (selectedCount > 0) haptics.selection(false)
        },
        onDelete = onDeleteClick,
        onRename = onRenameClick,
        isSingleSelection = isSingleSelection,
        onInfo = onInfoClick,
        onShare = onShareClick,
        onPlay = onPlayClick,
        onBlacklist = onBlacklistClick,
        onSelectAll = onSelectAll,
        onInvertSelection = onInvertSelection,
        onDeselectAll = onDeselectAll,
        onMoveToSecure = onMoveToSecureClick,
        onRestore = onRestoreClick,
        modifier = toolbarModifier,
        useRemoveIcon = useRemoveIcon,
        colors = colors,
        additionalActions = additionalActions,
      )
    } else {
      NormalTopBar(
        title = title,
        onBackClick = onBackClick,
        onSortClick = onSortClick,
        onSearchClick = onSearchClick,
        onRequestClick = onRequestClick,
        onSettingsClick = onSettingsClick,
        preSearchActions = preSearchActions,
        postSearchActions = postSearchActions,
        additionalActions = additionalActions,
        titleTrailing = titleTrailing,
        modifier = toolbarModifier,
        onTitleLongPress = onTitleLongPress,
        onTitleDoubleTap = onTitleDoubleTap,
        colors = colors,
        forceHeadlineSmall = forceHeadlineSmall,
        showBetaBadge = showBetaBadge,
        customTitle = customTitle,
        subCategoryContent = subCategoryContent,
      )
    }
  }
}

/**
 * CompositionLocals wiring real Haze / Liquid Glass backdrop blur and top scroll clearance
 * between a browser [Scaffold] body and [BrowserTopBar].
 */
val LocalBrowserTopBarHazeState = compositionLocalOf<HazeState?> { null }
val LocalBrowserTopBarKyantBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalBrowserTopBarContentPadding = compositionLocalOf { 0.dp }

/** Strips top padding from [Scaffold] insets so lists scroll underneath [BrowserTopBar] while preserving side/bottom insets. */
@Composable
fun PaddingValues.withoutTop(): PaddingValues {
  val dir = LocalLayoutDirection.current
  return PaddingValues(
    start = calculateStartPadding(dir),
    top = 0.dp,
    end = calculateEndPadding(dir),
    bottom = calculateBottomPadding(),
  )
}

/**
 * Provides a dedicated [HazeState] and [Backdrop] scoped to a screen's scrollable body so
 * [BrowserTopBar] can blur scrolling content behind it without creating a cyclic RenderNode.
 */
@Composable
fun ProvideBrowserTopBarBackdrop(
  content: @Composable (sourceModifier: Modifier) -> Unit,
) {
  val glassActive = liquidGlassActive()
  val hazeState = rememberHazeState()
  val liquidBackdrop = rememberLiquidGlassBackdrop().takeIf { glassActive }
  val sourceModifier =
    Modifier
      .captureLiquidGlassBackdrop(liquidBackdrop)
      .then(
        if (!glassActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          Modifier.hazeSource(hazeState)
        } else {
          Modifier
        },
      )
  CompositionLocalProvider(
    LocalBrowserTopBarHazeState provides hazeState,
    LocalBrowserTopBarKyantBackdrop provides liquidBackdrop,
  ) {
    content(sourceModifier)
  }
}

/**
 * Full Navigation Bar style frosted blur surface + curved bottom hairline divider for the browser
 * top bar, mirroring [BottomNavigationBarStyle.FullDocked] / [NavigationGlassSurface].
 */
@Composable
internal fun Modifier.fullDockedTopBarSurface(
  bottomCornerRadius: Dp = 24.dp,
): Modifier {
  val shape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = bottomCornerRadius,
    bottomEnd = bottomCornerRadius,
  )
  val wallpaperActive = LocalAppWallpaperActive.current
  val glassActive = liquidGlassActive()
  val hazeState = LocalBrowserTopBarHazeState.current
  val kyantBackdrop = LocalBrowserTopBarKyantBackdrop.current
  val sceneBackdrop = rememberSceneGlassBackdrop(kyantBackdrop)
  val glassSettings = rememberLiquidGlassSettings()
  val reducedMotion = AppMotion.shouldReduceMotion()
  val preferences = koinInject<AppearancePreferences>()
  val darkMode by preferences.darkMode.collectAsState()
  val darkTheme = isSystemInDarkTheme()
  val isDark = when (darkMode) {
    DarkMode.System -> darkTheme
    DarkMode.Dark -> true
    DarkMode.Light -> false
  }
  val isAmoledBlack = MaterialTheme.colorScheme.background == Color.Black
  val navGlowPref by preferences.navigationBarGlow.collectAsState()
  val primaryColor = MaterialTheme.colorScheme.primary

  val canRealBlur =
    (glassActive && sceneBackdrop != null) ||
      (!glassActive && hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)

  // Translucent frosted glass tint so scrolling content visibly blurs through the top bar,
  // even over custom wallpapers and AMOLED pure-black mode (matching the bottom FullDocked bar).
  val frostedTint = when {
    wallpaperActive -> Color.Black.copy(alpha = if (canRealBlur) 0.24f else 0.42f)
    isAmoledBlack -> Color(0xFF14171E).copy(alpha = if (canRealBlur) 0.52f else 0.84f)
    isDark -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (canRealBlur) 0.56f else 0.86f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (canRealBlur) 0.68f else 0.88f)
  }
  val blurFallbackBg = when {
    wallpaperActive -> Color.Transparent
    isDark -> Color(0xFF0D0F14).copy(alpha = 0.68f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f)
  }
  val isTablet = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
  val blurStyle = remember(blurFallbackBg, isTablet) {
    HazeBlurStyle {
      blurRadius(if (isTablet) 16.dp else 28.dp)
      backgroundColor(blurFallbackBg)
      colorEffects(listOf(HazeColorEffect.tint(Color.Transparent)))
      noiseFactor(0f)
    }
  }

  return this
    .clip(shape)
    .then(
      when {
        glassActive && sceneBackdrop != null -> {
          Modifier.drawBackdrop(
            backdrop = sceneBackdrop,
            shape = { shape },
            effects = {
              liquidGlassEffects(
                glassSettings,
                blurRadius = 14.dp.toPx(),
                refractionHeight = 16.dp.toPx(),
                refractionAmount = 20.dp.toPx(),
                vibrant = true,
                refractionEnabled = !reducedMotion,
              )
            },
            highlight = { glassSettings.highlight(Highlight.Ambient.copy(alpha = 0f)) },
            shadow = { Shadow(radius = 0.dp, color = Color.Transparent) },
            onDrawSurface = { drawShapeTint(shape, glassSettings.surfaceColor(frostedTint)) },
          )
        }
        glassActive -> {
          Modifier.appGlassSurface(
            shape = shape,
            containerColor = frostedTint,
            enabled = true,
          )
        }
        hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
          Modifier
            .hazeBlur(input = HazeInput.Sources(hazeState), style = blurStyle)
            .background(frostedTint, shape)
        }
        else -> Modifier.background(frostedTint, shape)
      },
    )
    .drawWithContent {
      drawContent()
      if (size.width > 0f && size.height > 0f) {
        val r = bottomCornerRadius.toPx().coerceIn(0f, minOf(size.width / 2f, size.height))
        val strokeHalf = 0.4.dp.toPx()
        val hairlineColor = if (isDark || wallpaperActive) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.09f)
        val bottomEdgePath = Path().apply {
          if (r > strokeHalf) {
            moveTo(strokeHalf, size.height - r)
            arcTo(
              rect = Rect(strokeHalf, size.height - 2f * r + strokeHalf, 2f * r - strokeHalf, size.height - strokeHalf),
              startAngleDegrees = 180f,
              sweepAngleDegrees = -90f,
              forceMoveTo = false,
            )
            lineTo(size.width - r, size.height - strokeHalf)
            arcTo(
              rect = Rect(size.width - 2f * r + strokeHalf, size.height - 2f * r + strokeHalf, size.width - strokeHalf, size.height - strokeHalf),
              startAngleDegrees = 90f,
              sweepAngleDegrees = -90f,
              forceMoveTo = false,
            )
          } else {
            moveTo(0f, size.height - strokeHalf)
            lineTo(size.width, size.height - strokeHalf)
          }
        }
        drawPath(
          path = bottomEdgePath,
          color = hairlineColor,
          style = Stroke(width = 0.8.dp.toPx(), cap = StrokeCap.Round),
        )

        if (navGlowPref) {
          val glowBrush = Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.15f to primaryColor.copy(alpha = 0.10f),
            0.5f to primaryColor.copy(alpha = 0.24f),
            0.85f to primaryColor.copy(alpha = 0.10f),
            1.0f to Color.Transparent,
          )
          drawPath(
            path = bottomEdgePath,
            brush = glowBrush,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
          )
        }
      }
    }
}

/**
 * Normal mode top bar
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NormalTopBar(
  title: String,
  onBackClick: (() -> Unit)?,
  onSortClick: (() -> Unit)?,
  onSearchClick: (() -> Unit)?,
  onRequestClick: (() -> Unit)? = null,
  onSettingsClick: (() -> Unit)?,
  preSearchActions: @Composable RowScope.() -> Unit = { },
  postSearchActions: @Composable RowScope.() -> Unit = { },
  additionalActions: @Composable RowScope.() -> Unit,
  titleTrailing: (@Composable RowScope.() -> Unit)? = null,
  modifier: Modifier = Modifier,
  onTitleLongPress: (() -> Unit)?,
  onTitleDoubleTap: (() -> Unit)? = null,
  colors: TopAppBarColors? = null,
  forceHeadlineSmall: Boolean = false,
  showBetaBadge: Boolean = false,
  customTitle: (@Composable () -> Unit)? = null,
  subCategoryContent: (@Composable () -> Unit)? = null,
) {
  val preferences = koinInject<AppearancePreferences>()
  val isMainTabPage = app.video.player.ui.browser.LocalIsMainTabPage.current
  val showProfileTab by preferences.showProfileTab.collectAsState()
  val showNetworkTab by preferences.showNetworkTab.collectAsState()
  val isOnlyHomeFilesTab = !showProfileTab && !showNetworkTab
  val showTopBarSearch = true
  val profileName by preferences.profileName.collectAsState()
  val profileImagePath by preferences.profileImagePath.collectAsState()
  val profileAvatar = rememberProfileAvatar(profileImagePath)
  val isProfileActiveInNavBar = showProfileTab
  val showProfilePictureInSettings = profileAvatar != null && !isProfileActiveInNavBar
  val appName = stringResource(R.string.app_name)
  val effectiveTitle = if (title == appName && profileName.isNotBlank()) profileName else title
  val wallpaperActive = LocalAppWallpaperActive.current
  val darkMode by preferences.darkMode.collectAsState()
  val darkTheme = isSystemInDarkTheme()
  val themeTransition = LocalThemeTransitionState.current
  val coroutineScope = rememberCoroutineScope()
  val seasonalEvent = rememberSeasonalEvent()

  // Track title bounds for animation position
  val titleBounds = remember { mutableStateOf(Rect.Zero) }

  // Helper function to toggle dark mode
  fun toggleDarkMode() {
    when (darkMode) {
      DarkMode.System ->
        if (darkTheme) {
          preferences.darkMode.set(DarkMode.Light)
        } else {
          preferences.darkMode.set(DarkMode.Dark)
        }
      DarkMode.Light ->
        if (darkTheme) {
          preferences.darkMode.set(DarkMode.System)
        } else {
          preferences.darkMode.set(DarkMode.Dark)
        }
      DarkMode.Dark ->
        if (darkTheme) {
          preferences.darkMode.set(DarkMode.Light)
        } else {
          preferences.darkMode.set(DarkMode.System)
        }
    }
  }

  val currentOnTitleLongPress by rememberUpdatedState(onTitleLongPress)
  val currentOnTitleDoubleTap by rememberUpdatedState(onTitleDoubleTap)
  val currentOnTitleTap by rememberUpdatedState(
    newValue = { localOffset: Offset ->
      if (themeTransition?.isAnimating != true) {
        val windowOffset =
          Offset(
            titleBounds.value.left + localOffset.x,
            titleBounds.value.top + localOffset.y,
          )
        themeTransition?.startTransition(windowOffset)
        coroutineScope.launch {
          delay(50)
          toggleDarkMode()
        }
      }
    },
  )

  val glassActive = liquidGlassActive()

  val topBarContent: @Composable (Modifier) -> Unit = { barModifier ->
    TopAppBar(
    colors =
      colors ?: TopAppBarDefaults.topAppBarColors(
        containerColor = Color.Transparent,
        titleContentColor = MaterialTheme.colorScheme.onSurface.onWallpaper(),
        navigationIconContentColor = MaterialTheme.colorScheme.onSurface.onWallpaper(),
        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant.onWallpaper(),
      ),
    title = {
      if (customTitle != null) {
        customTitle()
      } else {
        val betaBadgeSuffix =
          if (showBetaBadge) {
            stringResource(R.string.ui_beta_badge_suffix)
          } else {
            ""
          }
        val titleModifier =
          Modifier
            .onGloballyPositioned { coordinates ->
              titleBounds.value = coordinates.boundsInWindow()
            }.pointerInput(onTitleLongPress != null, onTitleDoubleTap != null) {
              // Keep an in-progress hold or double tap alive across callback/state updates.
              detectTapGestures(
                onTap = { currentOnTitleTap(it) },
                onDoubleTap =
                  if (onTitleDoubleTap != null) {
                    { currentOnTitleDoubleTap?.invoke() }
                  } else {
                    null
                  },
                onLongPress =
                  if (onTitleLongPress != null) {
                    { currentOnTitleLongPress?.invoke() }
                  } else {
                    null
                  },
              )
            }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            if (onBackClick == null) {
              Modifier.padding(start = 8.dp)
            } else {
              Modifier
            },
        ) {
          Box(
            modifier =
              Modifier
                .weight(1f, fill = false)
                .heightIn(min = 48.dp)
                .then(titleModifier),
            contentAlignment = Alignment.CenterStart,
          ) {
            Text(
              buildAnnotatedString {
                append(effectiveTitle)
                if (showBetaBadge) {
                  withStyle(
                    SpanStyle(
                      fontSize = MaterialTheme.typography.labelSmall.fontSize,
                      fontWeight = FontWeight.SemiBold,
                      baselineShift = BaselineShift.Superscript,
                    ),
                  ) {
                    append(betaBadgeSuffix)
                  }
                }
              },
              // Match the Profile hero title: headline styles use the app's bundled
              // expressive Google Sans Flex variable-display cut (or the user's chosen
              // display font), without overriding accessibility or language fallbacks.
              style =
                if (forceHeadlineSmall) {
                  MaterialTheme.typography.headlineSmallEmphasized.copy(fontWeight = FontWeight.ExtraBold)
                } else {
                  MaterialTheme.typography.headlineMediumEmphasized.copy(fontWeight = FontWeight.ExtraBold)
                },
              color = MaterialTheme.colorScheme.primary.onWallpaper(),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (seasonalEvent != null && onBackClick == null) {
            SeasonalTitleIcon(event = seasonalEvent, modifier = Modifier.padding(start = 4.dp))
          }
          if (titleTrailing != null) {
            titleTrailing()
          }
        }
      }
    },
    navigationIcon = {
      if (onBackClick != null) {
        IconButton(
          onClick = onBackClick,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.ArrowBack,
            contentDescription = stringResource(R.string.back),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }
    },
    actions = {
      preSearchActions()
      if (onRequestClick != null) {
        IconButton(
          onClick = onRequestClick,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Seerr,
            contentDescription =
              androidx.compose.ui.res.stringResource(
                app.video.player.R.string.seerr_discover,
              ),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }
      if (onSearchClick != null && showTopBarSearch) {
        IconButton(
          onClick = onSearchClick,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Search,
            contentDescription =
              androidx.compose.ui.res.stringResource(
                app.video.player.R.string.settings_search_title,
              ),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }
      postSearchActions()
      if (onSortClick != null) {
        IconButton(
          onClick = onSortClick,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.SortByAlpha,
            contentDescription = stringResource(R.string.sort),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }
      additionalActions()
      if (onSettingsClick != null) {
        IconButton(
          onClick = onSettingsClick,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          if (showProfilePictureInSettings) {
            Image(
              bitmap = profileAvatar,
              contentDescription = profileName.ifBlank { stringResource(R.string.ui_settings) },
              contentScale = ContentScale.Crop,
              modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .border(
                  width = 1.5.dp,
                  color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                  shape = CircleShape,
                ),
            )
          } else {
            Icon(
              imageVector = Icons.RoundedFilled.Settings,
              contentDescription =
                androidx.compose.ui.res
                  .stringResource(app.video.player.R.string.ui_settings),
              modifier = Modifier.size(23.dp),
              tint = MaterialTheme.colorScheme.onSurface.onWallpaper(),
            )
          }
        }
      }
    },
    modifier = barModifier,
  )
  }

  if (subCategoryContent != null) {
    Column(
      modifier = modifier.fillMaxWidth().fullDockedTopBarSurface(),
    ) {
      topBarContent(Modifier)
      subCategoryContent()
    }
  } else {
    topBarContent(modifier.fullDockedTopBarSurface())
  }
}

/**
 * Selection mode top bar
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
  selectedCount: Int,
  totalCount: Int,
  onCancel: () -> Unit,
  onDelete: (() -> Unit)?,
  onRename: (() -> Unit)?,
  isSingleSelection: Boolean,
  onInfo: (() -> Unit)?,
  onShare: (() -> Unit)?,
  onPlay: (() -> Unit)?,
  onBlacklist: (() -> Unit)?,
  onSelectAll: (() -> Unit)?,
  onInvertSelection: (() -> Unit)?,
  onDeselectAll: (() -> Unit)?,
  modifier: Modifier = Modifier,
  useRemoveIcon: Boolean = false,
  onMoveToSecure: (() -> Unit)? = null,
  onRestore: (() -> Unit)? = null,
  colors: TopAppBarColors? = null,
  additionalActions: @Composable RowScope.() -> Unit = { },
) {
  var showDropdown by remember { mutableStateOf(false) }
  val wallpaperActive = LocalAppWallpaperActive.current
  val haptics = rememberAppHaptics()
  val reducedMotion = AppMotion.shouldReduceMotion()
  val selectionDropdownShape = RoundedCornerShape(16.dp)
  val selectionActionCount = listOfNotNull(onSelectAll, onInvertSelection).size + 1

  val glassActive = liquidGlassActive()

  TopAppBar(
    colors =
      colors ?: TopAppBarDefaults.topAppBarColors(
        containerColor = Color.Transparent,
        titleContentColor = MaterialTheme.colorScheme.onSurface.onWallpaper(),
        navigationIconContentColor = MaterialTheme.colorScheme.onSurface.onWallpaper(),
        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant.onWallpaper(),
      ),
    title = {
      Box {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .clip(selectionDropdownShape)
              .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (wallpaperActive) 0.78f else 1f))
              .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (wallpaperActive) 0.5f else 0.35f),
                selectionDropdownShape,
              )
              .tvFocusHighlight(selectionDropdownShape, focusedScale = 1.02f)
              .clickable { showDropdown = true }
              .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
          Box(Modifier.weight(1f, fill = false)) {
            Text(
              stringResource(R.string.selected_items, totalCount, totalCount),
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.alpha(0f).clearAndSetSemantics { },
            )
            AnimatedContent(
              targetState = selectedCount,
              transitionSpec = {
                if (reducedMotion) {
                  (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(null)
                } else {
                  val direction = if (targetState > initialState) 1 else -1
                  ((fadeIn(tween(160)) + slideInVertically(tween(160)) { it * direction / 3 }) togetherWith
                    (fadeOut(tween(100)) + slideOutVertically(tween(100)) { -it * direction / 3 })).using(null)
                }
              },
              label = "selectionCount",
            ) { count ->
              Text(
                stringResource(R.string.selected_items, count, totalCount),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary.onWallpaper(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          Icon(
            Icons.RoundedFilled.ArrowDropDown,
            contentDescription = stringResource(R.string.selection_options),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary.onWallpaper(),
          )
        }
        DropdownMenu(
          expanded = showDropdown,
          onDismissRequest = { showDropdown = false },
          offset = DpOffset(0.dp, 8.dp),
          modifier = Modifier.widthIn(min = 208.dp, max = 300.dp),
        ) {
          if (onSelectAll != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.select_all)) },
              index = 0,
              itemCount = selectionActionCount,
              onClick = {
                onSelectAll()
                if (selectedCount != totalCount) haptics.selection(true)
                showDropdown = false
              },
            )
          }
          if (onInvertSelection != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.invert_selection)) },
              index = if (onSelectAll != null) 1 else 0,
              itemCount = selectionActionCount,
              onClick = {
                onInvertSelection()
                if (totalCount > 0) haptics.confirm()
                showDropdown = false
              },
            )
          }
          DropdownMenuItem(
            text = { Text(stringResource(R.string.deselect_all)) },
            index = (if (onSelectAll != null) 1 else 0) + (if (onInvertSelection != null) 1 else 0),
            itemCount = selectionActionCount,
            onClick = {
              if (onDeselectAll != null) {
                onDeselectAll()
                if (selectedCount > 0) haptics.selection(false)
              } else {
                // onCancel already plays the deselect haptic.
                onCancel()
              }
              showDropdown = false
            },
          )
        }
      }
    },
    actions = {
      additionalActions()
      if (onRestore != null) {
        IconButton(
          onClick = onRestore,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Restore,
            contentDescription = stringResource(R.string.secure_folder_restore),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }
      // Play icon
      if (onPlay != null) {
        IconButton(
          onClick = onPlay,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.PlayArrow,
            contentDescription =
              androidx.compose.ui.res
                .stringResource(app.video.player.R.string.ui_play),
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.primary.onWallpaper(),
          )
        }
      }

      // Rename icon
      if (onRename != null) {
        IconButton(
          onClick = onRename,
          enabled = isSingleSelection,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(enabled = isSingleSelection),
        ) {
          Icon(
            Icons.RoundedFilled.DriveFileRenameOutline,
            contentDescription = stringResource(R.string.rename),
            modifier = Modifier.size(24.dp),
            tint =
              if (isSingleSelection) {
                MaterialTheme.colorScheme.secondary
              } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
              },
          )
        }
      }

      if (onInfo != null) {
        val infoEnabled = selectedCount > 0
        IconButton(
          onClick = onInfo,
          enabled = infoEnabled,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(enabled = infoEnabled),
        ) {
          Icon(
            Icons.RoundedFilled.Info,
            contentDescription = stringResource(R.string.info),
            modifier = Modifier.size(24.dp),
            tint =
              if (infoEnabled) {
                MaterialTheme.colorScheme.secondary.onWallpaper()
              } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
              },
          )
        }
      }

      // Share icon
      if (onShare != null) {
        IconButton(
          onClick = onShare,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Share,
            contentDescription = stringResource(R.string.generic_share),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }

      // Move to Secure Folder icon
      if (onMoveToSecure != null) {
        IconButton(
          onClick = onMoveToSecure,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Lock,
            contentDescription = stringResource(R.string.secure_folder_move_to),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }

      // Blacklist icon
      if (onBlacklist != null) {
        IconButton(
          onClick = onBlacklist,
          modifier = Modifier.padding(horizontal = 1.dp).browserTopBarFocus(),
        ) {
          Icon(
            Icons.RoundedFilled.Block,
            contentDescription = stringResource(R.string.pref_folders_blacklist),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.secondary.onWallpaper(),
          )
        }
      }

      // Delete/Remove icon
      if (onDelete != null) {
        IconButton(
          onClick = onDelete,
          modifier = Modifier.padding(horizontal = 2.dp).browserTopBarFocus(),
        ) {
          Icon(
            imageVector = if (useRemoveIcon) Icons.RoundedFilled.RemoveCircle else Icons.RoundedFilled.Delete,
            contentDescription = stringResource(R.string.delete),
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    modifier = modifier.fullDockedTopBarSurface(),
  )
}
