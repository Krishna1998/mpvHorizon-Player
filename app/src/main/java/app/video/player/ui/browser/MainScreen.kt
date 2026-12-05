/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser

import android.annotation.SuppressLint
import android.os.Build
import app.video.player.ui.utils.NavigationBackHandler as BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import app.video.player.ui.utils.NavigationPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.roundToInt
import app.video.player.R
import app.video.player.preferences.AppearancePreferences
import app.video.player.preferences.BottomNavigationBarStyle
import app.video.player.preferences.BrowserPreferences
import app.video.player.preferences.MediaLibraryType
import app.video.player.preferences.MediaServerPreferences
import app.video.player.preferences.MusicSourceProvider
import app.video.player.preferences.PlayerPreferences
import app.video.player.preferences.preference.collectAsState
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.video.player.presentation.Screen
import app.video.player.presentation.components.AppAlertDialog
import app.video.player.presentation.components.AppDialogTextButton
import app.video.player.presentation.components.ProvideLiquidGlassBackdrop
import app.video.player.ui.utils.LocalBackStack
import app.video.player.ui.utils.navigateTo
import app.video.player.ui.browser.components.FloatingSearchButton
import app.video.player.ui.browser.folderlist.FolderListScreen
import app.video.player.ui.browser.music.MusicLibraryContent
import app.video.player.ui.browser.music.MusicLibraryViewModel
import app.video.player.ui.browser.music.MusicTab
import app.video.player.ui.browser.networkstreaming.NetworkStreamingScreen
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.player.controls.components.rememberTvInitialFocusRequester
import app.video.player.ui.player.controls.components.tvFocusHighlight
import app.video.player.ui.player.controls.components.tvInitialFocus
import app.video.player.ui.player.NavigationAnimStyle
import app.video.player.ui.utils.navigationDurationMillis
import app.video.player.ui.utils.navigationTabAnimationSpec
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.theme.LocalAppBackgroundBackdrop
import app.video.player.ui.theme.LocalAppWallpaperActive
import app.video.player.ui.theme.wallpaperAwareBackgroundColor
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import app.video.player.ui.liquidglass.drawShapeTint
import app.video.player.ui.liquidglass.liquidGlassEffects
import app.video.player.ui.liquidglass.rememberLiquidGlassSettings
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import app.video.player.ui.tv.RegisterTvContentFocus
import app.video.player.ui.tv.TvEdgeToEdgeScreen
import app.video.player.ui.tv.TvFocusMemory
import app.video.player.ui.tv.TvSafeArea
import app.video.player.ui.tv.tryRequestFocus

@Serializable
object MainScreen : Screen, TvEdgeToEdgeScreen {
  internal enum class MainTab {
    HOME,
    MOVIES,
    VIDEOS,
    MUSIC,
    NETWORK,
    YOUTUBE,
    PROFILE,
  }

  /**
   * Update selection state and navigation bar visibility
   * This method should be called whenever selection changes
   */
  fun updateSelectionState(
    isInSelectionMode: Boolean,
    isOnlyVideosSelected: Boolean,
    selectionManager: Any?,
  ) {
    NavigationBarState.updateSelectionState(
      inSelectionMode = isInSelectionMode,
      onlyVideos = isOnlyVideosSelected,
    )
  }

  /**
   * Update permission state to control FAB visibility
   */
  fun updatePermissionState(isDenied: Boolean) {
    NavigationBarState.updatePermissionState(isDenied)
  }

  /**
   * Get current permission denied state
   */
  fun getPermissionDeniedState(): Boolean = NavigationBarState.isPermissionDenied

  /**
   * Opens directly on the YouTube tab when relaunching after closing the app if
   * background playback is currently active for a YouTube video or YouTube music track.
   */
  private fun resolveInitialMainTab(visibleTabs: List<MainTab>): MainTab {
    if (MainTab.YOUTUBE !in visibleTabs) return MainTab.HOME
    val sessionState = app.video.player.ui.player.PlaybackSession.state.value
    val currentItem = sessionState.currentItem ?: return MainTab.HOME
    val isPlaybackActive =
      app.video.player.ui.player.MediaPlaybackService.isNotificationOwnerReady() ||
        app.video.player.ui.player.MediaPlaybackService.isRunning() ||
        NavigationBarState.isMiniPlayerVisible ||
        sessionState.phase == app.video.player.ui.player.PlaybackPhase.LOADING ||
        sessionState.phase == app.video.player.ui.player.PlaybackPhase.READY ||
        sessionState.phase == app.video.player.ui.player.PlaybackPhase.BACKGROUND
    return if (isPlaybackActive && app.video.player.ui.player.YouTubePlaybackResolver.isYouTubeItem(currentItem)) {
      MainTab.YOUTUBE
    } else {
      MainTab.HOME
    }
  }

  /**
   * Update bottom navigation bar visibility based on floating bottom bar state
   */
  fun updateBottomBarVisibility(shouldShow: Boolean) {
    NavigationBarState.updateBottomBarVisibility(shouldShow)
  }

  @SuppressLint("ComposableNaming")
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val appearancePreferences = koinInject<AppearancePreferences>()
    val browserPreferences = koinInject<BrowserPreferences>()
    val playerPreferences = koinInject<PlayerPreferences>()
    val navStyle by playerPreferences.appNavStyle.collectAsState()
    val animSpeed by playerPreferences.animationSpeed.collectAsState()
    val duration = navigationDurationMillis(animSpeed)
    val reduceMotion = AppMotion.shouldReduceMotion()
    val mediaServerPreferences = koinInject<MediaServerPreferences>()
    val musicSourceProvider by mediaServerPreferences.musicSourceProvider.collectAsState()
    val musicLibraryViewModel: MusicLibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val localMusicTabs by musicLibraryViewModel.visibleTabs.collectAsStateWithLifecycle()
    val showProfileTab by appearancePreferences.showProfileTab.collectAsState()
    val showNetworkTab by appearancePreferences.showNetworkTab.collectAsState()
    val showYouTubeTab by appearancePreferences.showYouTubeTab.collectAsState()
    val liquidGlassEnabled by appearancePreferences.liquidGlassEnabled.collectAsState()
    val progressiveNavigationBlur by appearancePreferences.progressiveNavigationBlur.collectAsState()
    val appBackgroundBackdrop = LocalAppBackgroundBackdrop.current
    val backdropBackgroundColor = MaterialTheme.colorScheme.background
    val liquidLayerBackdrop = rememberLayerBackdrop {
      // Previews or other hosts without a background capture still need an opaque source.
      if (appBackgroundBackdrop == null) drawRect(backdropBackgroundColor)
      drawContent()
    }
    // Transparent pages contain text without the wallpaper behind it. Composite the real
    // background before blur/refraction so the original sharp text cannot show through.
    val liquidNavigationBackdrop =
      if (appBackgroundBackdrop != null) {
        rememberCombinedBackdrop(appBackgroundBackdrop, liquidLayerBackdrop)
      } else {
        liquidLayerBackdrop
      }
    val hideNavigationBar = NavigationBarState.shouldHideNavigationBar
    val isPermissionDenied = NavigationBarState.isPermissionDenied
    val isDualPaneFolderSelected = NavigationBarState.isDualPaneFolderSelected
    val isMiniPlayerVisible = NavigationBarState.isMiniPlayerVisible

    val bottomNavigationOrder by appearancePreferences.bottomNavigationOrder.collectAsState()
    val enabledBottomNavTabs by appearancePreferences.enabledBottomNavTabs.collectAsState()
    val bottomNavBarStyle by appearancePreferences.bottomNavigationBarStyle.collectAsState()
    val visibleTabs =
      remember(showProfileTab, showNetworkTab, showYouTubeTab, bottomNavigationOrder, enabledBottomNavTabs) {
        mainNavigationTabs(
          showProfile = showProfileTab,
          showNetwork = showNetworkTab,
          showYouTube = showYouTubeTab,
          order = bottomNavigationOrder,
          enabledTabs = enabledBottomNavTabs,
        )
      }
    var persistentSelectedTab by rememberSaveable {
      mutableStateOf(resolveInitialMainTab(visibleTabs))
    }
    val navigationTabs = visibleTabs.takeIf { it.size > 1 }.orEmpty()
    val isTelevision = app.video.player.utils.device.DeviceFormFactor.isTelevision(
      androidx.compose.ui.platform.LocalContext.current,
    )
    // The legacy bar spans the bottom edge, so it would ride on top of the keyboard while typing.
    // It leaves as soon as the keyboard starts to open and returns once it has fully closed.
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val isImeOpen by remember(imeInsets, density) { derivedStateOf { imeInsets.getBottom(density) > 0 } }
    val showBottomNavigation =
      !isTelevision && !hideNavigationBar && navigationTabs.isNotEmpty() && !isPermissionDenied &&
        !isImeOpen
    val showTvRail = isTelevision && visibleTabs.isNotEmpty() && !isPermissionDenied
    val tvRailFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    // TV: follows the settled tab page, so the rail and the screen host can send focus into it.
    val tvContentFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    var isTvRailFocused by remember { mutableStateOf(false) }
    var isTvScreenFocused by remember { mutableStateOf(false) }
    RegisterTvContentFocus(tvContentFocusRequester)
    // The exact card that was left when focus went to the rail, else the current tab's first item.
    val focusTvContent: () -> Boolean = {
      TvFocusMemory.restore(MainScreen) || tvContentFocusRequester.tryRequestFocus()
    }

    // Track whether the floating pill nav bar is on screen so the mini player can
    // sit at the very bottom when navigating to screens without it.
    DisposableEffect(Unit) {
      onDispose {
        NavigationBarState.isNavBarVisible = false
        NavigationBarState.isDualPaneLayout = false
        NavigationBarState.dockBackdrop = null
      }
    }
    SideEffect {
      NavigationBarState.dockBackdrop = liquidLayerBackdrop
      NavigationBarState.navigationBarBottomSpacing =
        if (bottomNavBarStyle.isFullDockedBar) 0.dp else NavigationBarState.floatingBarSpacing
    }

    val coroutineScope = rememberCoroutineScope()

    val initialPageIndex =
      remember(visibleTabs) {
        visibleTabs.indexOf(persistentSelectedTab).coerceAtLeast(0)
      }

    // The page count and key provider must belong to the same tab snapshot. Reusing the old
    // PagerState while tabs are removed lets its key-index map request an already-removed page.
    val pagerState = key(visibleTabs) {
      rememberPagerState(
        initialPage = initialPageIndex,
        pageCount = { visibleTabs.size },
      )
    }
    var tabNavigationJob by remember { mutableStateOf<Job?>(null) }
    var activeAnimationTargetTab by remember { mutableStateOf<MainTab?>(null) }
    val tabContentAlpha = remember { Animatable(1f) }
    var isDirectTabJumpInProgress by remember { mutableStateOf(false) }

    // Adjacent tabs are pre-composed for instant swipes, but not during startup: composing Music
    // beside Home doubled first-frame work and started its library scan and cover decoding while
    // Home was being scrolled. Pre-compose once the lists have been idle for a moment.
    var adjacentTabsWarm by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      if (adjacentTabsWarm) return@LaunchedEffect
      delay(ADJACENT_TAB_WARMUP_DELAY_MS)
      while (true) {
        val idleFor = android.os.SystemClock.uptimeMillis() - NavigationBarState.lastContentScrollUptimeMs
        if (idleFor >= ADJACENT_TAB_IDLE_MS) break
        delay(ADJACENT_TAB_IDLE_MS - idleFor)
      }
      adjacentTabsWarm = true
    }

    LaunchedEffect(pagerState, visibleTabs) {
      tabNavigationJob?.cancelAndJoin()
      tabNavigationJob = null
      tabContentAlpha.snapTo(1f)
      isDirectTabJumpInProgress = false
      if (visibleTabs.isEmpty()) {
        persistentSelectedTab = MainTab.HOME
        return@LaunchedEffect
      }

      val restorePage = visibleTabs.indexOf(persistentSelectedTab).takeIf { it >= 0 } ?: 0
      val isRestorePageSettled =
        pagerState.settledPage == restorePage &&
          pagerState.currentPage == restorePage &&
          pagerState.currentPageOffsetFraction == 0f
      if (!isRestorePageSettled) {
        pagerState.scrollToPage(restorePage)
      }

      snapshotFlow { pagerState.settledPage }
        .collect { page ->
          visibleTabs.getOrNull(page)?.let { settledTab ->
            persistentSelectedTab = settledTab
            if (settledTab != MainTab.HOME) {
              NavigationBarState.isDualPaneFolderSelected = false
            }
          }
        }
    }

    val youTubeTabStore = koinInject<app.video.player.data.youtube.YouTubeTabStore>()
    val youTubeConfig by youTubeTabStore.config.collectAsStateWithLifecycle()
    val targetPage = pagerState.targetPage.coerceIn(0, (visibleTabs.size - 1).coerceAtLeast(0))
    val selectedTab = activeAnimationTargetTab ?: visibleTabs.getOrNull(targetPage) ?: visibleTabs.firstOrNull() ?: MainTab.HOME
    val isYouTubeFocusMode = selectedTab == MainTab.YOUTUBE && youTubeConfig.backButtonExitMode
    SideEffect {
      NavigationBarState.isHomeTabActive = (selectedTab == MainTab.HOME)
      NavigationBarState.isNavBarVisible =
        backStack.lastOrNull() == MainScreen && showBottomNavigation && !isYouTubeFocusMode
    }

    LaunchedEffect(persistentSelectedTab) {
      if (persistentSelectedTab == MainTab.MUSIC) {
        musicLibraryViewModel.setTab(localMusicTabs.firstOrNull() ?: MusicTab.SONGS)
      }
    }

    var showYouTubeEnterConfirm by rememberSaveable { mutableStateOf(false) }
    var navigationPillResetKey by remember { mutableStateOf(0) }

    val performTabSelection: (MainScreen.MainTab) -> Unit = { tab ->
      NavigationBarState.clearSearchTrigger()
      if (tab == MainTab.HOME) {
        NavigationBarState.dismissSearch()
        browserPreferences.includeAudioBrowser.set(true)
        browserPreferences.mediaLibraryType.set(MediaLibraryType.All)
        NavigationBarState.requestAllMediaTab()
      }
      val targetIndex = visibleTabs.indexOf(tab)
      val isAlreadySettled =
        targetIndex >= 0 &&
          pagerState.settledPage == targetIndex &&
          !pagerState.isScrollInProgress &&
          pagerState.currentPageOffsetFraction == 0f
      val isAlreadyNavigatingHere = tabNavigationJob?.isActive == true && activeAnimationTargetTab == tab
      if (targetIndex >= 0 && !isAlreadySettled && !isAlreadyNavigatingHere) {
        // Bottom-nav taps switch between independent full-screen tabs cleanly using fade + instant
        // pager switch instead of sliding two full-screen blurred Scaffolds side-by-side.
        val previousJob = tabNavigationJob
        previousJob?.cancel()
        activeAnimationTargetTab = tab
        tabNavigationJob =
          coroutineScope.launch {
            previousJob?.join()

            tabContentAlpha.stop()

            if (navStyle == NavigationAnimStyle.None || reduceMotion) {
              isDirectTabJumpInProgress = true
              try {
                pagerState.scrollToPage(targetIndex)
              } finally {
                tabContentAlpha.snapTo(1f)
                isDirectTabJumpInProgress = false
              }
            } else {
              isDirectTabJumpInProgress = true
              try {
                val outDuration =
                  (navigationDurationMillis(animSpeed, 65) * tabContentAlpha.value).roundToInt().coerceAtLeast(1)
                tabContentAlpha.animateTo(
                  targetValue = 0f,
                  animationSpec =
                    tween(
                      durationMillis = outDuration,
                      easing = FastOutSlowInEasing,
                    ),
                )
                pagerState.scrollToPage(targetIndex)
                withFrameNanos { }
                tabContentAlpha.animateTo(
                  targetValue = 1f,
                  animationSpec =
                    tween(
                      durationMillis = navigationDurationMillis(animSpeed, 120),
                      easing = FastOutSlowInEasing,
                    ),
                )
              } finally {
                tabContentAlpha.snapTo(1f)
                isDirectTabJumpInProgress = false
                if (activeAnimationTargetTab == tab) activeAnimationTargetTab = null
              }
            }
            if (activeAnimationTargetTab == tab) activeAnimationTargetTab = null
          }
      }
    }

    val onTabSelected: (MainScreen.MainTab) -> Unit = { tab ->
      if (tab == MainTab.YOUTUBE && selectedTab != MainTab.YOUTUBE) {
        showYouTubeEnterConfirm = true
      } else {
        performTabSelection(tab)
      }
    }

    val shouldReturnHome by remember(pagerState) {
      derivedStateOf {
        pagerState.settledPage != 0 || pagerState.currentPage != 0 || pagerState.isScrollInProgress
      }
    }
    // Register before page content: selection, search and nested navigation handle Back first.
    val activityContext = androidx.compose.ui.platform.LocalContext.current
    BackHandler(enabled = backStack.lastOrNull() == MainScreen && shouldReturnHome) {
      if (selectedTab == MainTab.YOUTUBE && youTubeConfig.backButtonExitMode) {
        (activityContext as? android.app.Activity)?.finish()
      } else {
        onTabSelected(MainTab.HOME)
      }
    }
    // TV: Back from page content first moves focus to the side rail (NuvioTV behaviour); once the
    // rail owns focus, Back falls through to the return-home handler above and then exits.
    BackHandler(enabled = showTvRail && backStack.lastOrNull() == MainScreen && !isTvRailFocused) {
      runCatching { tvRailFocusRequester.requestFocus() }
    }
    val onTvTabSelected: (MainTab) -> Unit = { tab ->
      onTabSelected(tab)
      val pendingJob = tabNavigationJob
      coroutineScope.launch {
        pendingJob?.join()
        // The new tab may still be loading. Retry briefly; if it never gets anything focusable,
        // or the user moves on first, focus simply stays where it is.
        repeat(TV_TAB_FOCUS_ATTEMPTS) {
          withFrameNanos { }
          if (!isTvRailFocused || tvContentFocusRequester.tryRequestFocus()) return@launch
          delay(TV_TAB_FOCUS_RETRY_MS)
        }
      }
    }
    // Focus must never be left on nothing: if a tab change took the focused item with it, move
    // into the tab that is now showing. Opening the screen is left to the screen host.
    LaunchedEffect(isTelevision, pagerState) {
      if (!isTelevision) return@LaunchedEffect
      snapshotFlow { pagerState.settledPage }
        .drop(1)
        .collect {
          withFrameNanos { }
          if (!isTvScreenFocused && !isTvRailFocused && backStack.lastOrNull() == MainScreen) focusTvContent()
        }
    }

    // Keep the app's established Haze path for the normal navigation bar. Liquid Glass uses the
    // separate Kyant layer backdrop declared with the screen state above.
    val navigationBackdrop = rememberHazeState()

    val mainNavBar = @Composable { modifier: Modifier ->
      ExpressivePillNavigationBar(
        visibleTabs = navigationTabs,
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        pagerState = pagerState,
        hazeBackdrop = navigationBackdrop,
        kyantBackdrop = liquidNavigationBackdrop,
        liquidGlassEnabled = liquidGlassEnabled,
        selectionResetKey = navigationPillResetKey,
        modifier = modifier,
      )
    }

    val isDualPaneLayout = !isPermissionDenied &&
      isDualPaneFolderSelected && selectedTab == MainTab.HOME
    SideEffect {
      NavigationBarState.isDualPaneLayout = backStack.lastOrNull() == MainScreen && isDualPaneLayout
    }
    val contentBottomPadding =
      when {
        // Lists still scroll to the screen edge, but their last row rests above the overscan
        // margin, the selection bar and the mini player card.
        isTelevision -> TvSafeArea.Vertical + NavigationBarState.bottomOverlayClearance
        isDualPaneLayout -> NavigationBarState.bottomBarClearance
        else -> NavigationBarState.bottomOverlayClearance
      }
    // TV: reserve the rail on the start edge, but avoid wasting a full overscan gutter on
    // the trailing edge. TV lists reserve their own clearance for scaled focus highlights.
    val tvContentPadding =
      if (isTelevision) {
        PaddingValues(
          start = if (showTvRail) TvSideNavigationDefaults.CollapsedWidth else TvSafeArea.Horizontal,
          top = TvSafeArea.Vertical,
          end = 12.dp,
        )
      } else {
        PaddingValues(0.dp)
      }
    val context = androidx.compose.ui.platform.LocalContext.current
    val networkStreamingViewModel: app.video.player.ui.browser.networkstreaming.NetworkStreamingViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        factory =
          app.video.player.ui.browser.networkstreaming.NetworkStreamingViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )
    val jellyfinViewModel: app.video.player.ui.browser.jellyfin.JellyfinViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        factory =
          app.video.player.ui.browser.jellyfin.JellyfinViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )
    val navidromeViewModel: app.video.player.ui.browser.navidrome.NavidromeViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        factory =
          app.video.player.ui.browser.navidrome.NavidromeViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )
    // Scaffold with bottom navigation bar
    Scaffold(
      modifier = Modifier.fillMaxSize(),
      containerColor = wallpaperAwareBackgroundColor(),
    ) { paddingValues ->
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .onFocusChanged { isTvScreenFocused = it.hasFocus },
      ) {
        if (visibleTabs.isEmpty()) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .padding(tvContentPadding)
                .then(
                    when {
                      liquidGlassEnabled -> Modifier.layerBackdrop(liquidLayerBackdrop)
                      else -> Modifier.hazeSource(navigationBackdrop)
                    },
                  ),
          ) {
            CompositionLocalProvider(
              LocalNavigationBarHeight provides contentBottomPadding,
              LocalMainNavigationBar provides mainNavBar,
              LocalIsMainTabPage provides true,
            ) {
              FolderListScreen.Content()
            }
          }
        } else {
          CompositionLocalProvider(
            LocalNavigationBarHeight provides contentBottomPadding,
            LocalMainNavigationBar provides mainNavBar,
            LocalIsMainTabPage provides true,
          ) {
            NavigationPager(
              state = pagerState,
              modifier =
                Modifier
                  .fillMaxSize()
                  .padding(tvContentPadding)
                  .clipToBounds()
                  .graphicsLayer { alpha = tabContentAlpha.value }
                  .nestedScroll(NavigationBarState.navScrollConnection)
                  .then(
                    when {
                      liquidGlassEnabled -> Modifier.layerBackdrop(liquidLayerBackdrop)
                      else -> Modifier.hazeSource(navigationBackdrop)
                    },
                  ),
              key = { page -> visibleTabs.getOrNull(page)?.name ?: "removed-tab-$page" },
              beyondViewportPageCount = if (adjacentTabsWarm) 1 else 0,
              userScrollEnabled = false,
              activePageFocusRequester = tvContentFocusRequester.takeIf { isTelevision },
            ) { page ->
              val tab = visibleTabs.getOrNull(page) ?: return@NavigationPager
              when (tab) {
                MainTab.HOME -> FolderListScreen.Content(forcedTab = app.video.player.ui.browser.medialibrary.MediaLibraryTabItem.All)
                MainTab.MOVIES -> FolderListScreen.Content(forcedTab = app.video.player.ui.browser.medialibrary.MediaLibraryTabItem.Movies)
                MainTab.VIDEOS -> FolderListScreen.Content(forcedTab = app.video.player.ui.browser.medialibrary.MediaLibraryTabItem.Video)
                MainTab.NETWORK -> NetworkStreamingScreen.Content(networkStreamingViewModel)
                MainTab.MUSIC -> {
                  if (musicSourceProvider == MusicSourceProvider.JELLYFIN) {
                    val jellyfinUiState by jellyfinViewModel.uiState.collectAsStateWithLifecycle()
                    if (jellyfinUiState.activeServer == null) {
                      Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                      ) {
                        androidx.compose.material3.Card(
                          shape = MaterialTheme.shapes.extraLarge,
                          colors =
                            androidx.compose.material3.CardDefaults.cardColors(
                              containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        ) {
                          Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                          ) {
                            androidx.compose.material3.Icon(
                              painter = painterResource(R.drawable.ic_jellyfin),
                              contentDescription = null,
                              modifier = Modifier.size(56.dp),
                              tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                              text = stringResource(R.string.music_source_jellyfin),
                              style = MaterialTheme.typography.titleLarge,
                              fontWeight = FontWeight.Bold,
                            )
                            Text(
                              text = stringResource(R.string.pref_jellyfin_no_server),
                              style = MaterialTheme.typography.bodyMedium,
                              color = MaterialTheme.colorScheme.onSurfaceVariant,
                              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            androidx.compose.material3.FilledTonalButton(
                              onClick = {
                                backStack.navigateTo(app.video.player.ui.preferences.PreferencesScreen)
                              },
                            ) {
                              Text(stringResource(R.string.generic_configure))
                            }
                            androidx.compose.material3.TextButton(
                              onClick = {
                                mediaServerPreferences.musicSourceProvider.set(MusicSourceProvider.LOCAL)
                              },
                            ) {
                              Text(stringResource(R.string.music_source_local))
                            }
                          }
                        }
                      }
                    } else if (!jellyfinUiState.isLoading && !jellyfinUiState.hasMusicLibrary && jellyfinUiState.libraries.isNotEmpty()) {
                      Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                      ) {
                        androidx.compose.material3.Card(
                          shape = MaterialTheme.shapes.extraLarge,
                          colors =
                            androidx.compose.material3.CardDefaults.cardColors(
                              containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        ) {
                          Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                          ) {
                            androidx.compose.material3.Icon(
                              painter = painterResource(R.drawable.ic_jellyfin),
                              contentDescription = null,
                              modifier = Modifier.size(56.dp),
                              tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                              text = stringResource(R.string.music_source_jellyfin),
                              style = MaterialTheme.typography.titleLarge,
                              fontWeight = FontWeight.Bold,
                            )
                            Text(
                              text = stringResource(R.string.jellyfin_no_music_library),
                              style = MaterialTheme.typography.bodyMedium,
                              color = MaterialTheme.colorScheme.onSurfaceVariant,
                              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            androidx.compose.material3.FilledTonalButton(
                              onClick = {
                                mediaServerPreferences.musicSourceProvider.set(MusicSourceProvider.LOCAL)
                              },
                            ) {
                              Text(stringResource(R.string.music_source_local))
                            }
                            androidx.compose.material3.TextButton(
                              onClick = {
                                backStack.navigateTo(app.video.player.ui.preferences.PreferencesScreen)
                              },
                            ) {
                              Text(stringResource(R.string.generic_configure))
                            }
                          }
                        }
                      }
                    } else {
                      LaunchedEffect(jellyfinUiState.libraries) {
                        jellyfinViewModel.ensureMusicDataLoaded()
                      }
                      app.video.player.ui.browser.jellyfin.JellyfinContent(
                        viewModel = jellyfinViewModel,
                        isMusicOnlyMode = true,
                      )
                    }
                  } else if (musicSourceProvider == MusicSourceProvider.NAVIDROME) {
                    val navidromeUiState by navidromeViewModel.uiState.collectAsStateWithLifecycle()
                    if (navidromeUiState.activeServer == null) {
                      Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                      ) {
                        androidx.compose.material3.Card(
                          shape = MaterialTheme.shapes.extraLarge,
                          colors =
                            androidx.compose.material3.CardDefaults.cardColors(
                              containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        ) {
                          Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                          ) {
                            androidx.compose.material3.Icon(
                              painter = painterResource(R.drawable.ic_navidrome),
                              contentDescription = null,
                              modifier = Modifier.size(56.dp),
                              tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                              text = stringResource(R.string.music_source_navidrome),
                              style = MaterialTheme.typography.titleLarge,
                              fontWeight = FontWeight.Bold,
                            )
                            Text(
                              text = stringResource(R.string.pref_navidrome_no_server),
                              style = MaterialTheme.typography.bodyMedium,
                              color = MaterialTheme.colorScheme.onSurfaceVariant,
                              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            androidx.compose.material3.FilledTonalButton(
                              onClick = {
                                backStack.navigateTo(app.video.player.ui.preferences.PreferencesScreen)
                              },
                            ) {
                              Text(stringResource(R.string.generic_configure))
                            }
                            androidx.compose.material3.TextButton(
                              onClick = {
                                mediaServerPreferences.musicSourceProvider.set(MusicSourceProvider.LOCAL)
                              },
                            ) {
                              Text(stringResource(R.string.music_source_local))
                            }
                          }
                        }
                      }
                    } else {
                      app.video.player.ui.browser.navidrome.NavidromeContent(
                        viewModel = navidromeViewModel,
                        isMusicOnlyMode = true,
                      )
                    }
                  } else {
                    MusicLibraryContent(
                      musicViewModel = musicLibraryViewModel,
                    )
                  }
                }
                MainTab.YOUTUBE -> app.video.player.ui.browser.youtube.YouTubeTabScreen(
                  onExitYouTube = { onTabSelected(MainTab.HOME) },
                )
                MainTab.PROFILE -> app.video.player.ui.browser.profile.ProfileScreen.Content()
              }
            }
          }
        }

        if (showTvRail) {
          TvSideNavigation(
            tabs = visibleTabs,
            selectedTab = selectedTab,
            onTabSelected = onTvTabSelected,
            onOpenSettings = { backStack.navigateTo(app.video.player.ui.preferences.PreferencesScreen) },
            selectedItemFocusRequester = tvRailFocusRequester,
            onRailFocusChanged = { isTvRailFocused = it },
            onFocusContent = focusTvContent,
            modifier = Modifier.align(Alignment.CenterStart),
          )
        }

        // Animated bottom navigation bar with slide animations
        val isTopMainScreen = backStack.lastOrNull() == MainScreen
        ProvideLiquidGlassBackdrop(
          backdrop = liquidLayerBackdrop,
          enabled = liquidGlassEnabled,
        ) {
          AnimatedVisibility(
            visible = showBottomNavigation && isTopMainScreen && !isYouTubeFocusMode,
            enter = if (navStyle == NavigationAnimStyle.None) EnterTransition.None else
              slideInVertically(
                animationSpec = tween(duration, easing = FastOutSlowInEasing),
                initialOffsetY = { fullHeight -> fullHeight / 2 },
              ) + fadeIn(tween((duration * 0.82f).roundToInt())),
            exit = if (navStyle == NavigationAnimStyle.None) ExitTransition.None else
              slideOutVertically(
                animationSpec = tween((duration * 0.78f).roundToInt(), easing = FastOutSlowInEasing),
                targetOffsetY = { fullHeight -> fullHeight / 2 },
              ) + fadeOut(tween((duration * 0.62f).roundToInt())),
            modifier =
              Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart),
          ) {
            val isFullDockedBar = bottomNavBarStyle.isFullDockedBar
            Box(Modifier.fillMaxWidth()) {
              Box(Modifier.matchParentSize()) {
                // Haze progressive strip only runs behind floating bars; full-docked bars blur directly within their shape.
                if (!liquidGlassEnabled && progressiveNavigationBlur && !isFullDockedBar) {
                  ProgressiveNavigationBackdrop(
                    state = navigationBackdrop,
                    modifier =
                      Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(if (isDualPaneFolderSelected && selectedTab == MainTab.HOME) 0.4f else 1f)
                        .align(Alignment.BottomStart),
                  )
                }
              }
              BoxWithConstraints(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .then(
                      if (isFullDockedBar) {
                        Modifier.padding(top = 12.dp, bottom = 0.dp)
                      } else {
                        Modifier
                          .windowInsetsPadding(
                            WindowInsets.safeDrawing
                              .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                          )
                          .padding(
                            top = 24.dp,
                            bottom = NavigationBarState.floatingBarSpacing,
                          )
                      },
                    ),
              ) {
                val hideNavBarLabels by appearancePreferences.hideNavigationBarLabels.collectAsState()
                val shrinkNavBarOnScroll by appearancePreferences.shrinkNavigationBarOnScroll.collectAsState()
                LaunchedEffect(shrinkNavBarOnScroll) {
                  NavigationBarState.allowShrinkOnScroll = shrinkNavBarOnScroll
                  if (!shrinkNavBarOnScroll) {
                    NavigationBarState.expandNavLabels()
                  }
                }
                val effectiveNavLabelVisibility = if (shrinkNavBarOnScroll) NavigationBarState.navLabelVisibility else 1f
                val horizontalMargin by animateDpAsState(
                  targetValue = when {
                    isFullDockedBar -> 0.dp
                    NavigationBarState.isMiniPlayerDocked -> NavigationBarState.floatingBarSpacing
                    else -> NavigationBarState.navigationPillMaxMargin - 30.dp * (if (hideNavBarLabels) 0f else effectiveNavLabelVisibility)
                  },
                  animationSpec = if (navStyle == NavigationAnimStyle.None) snap() else tween(300, easing = NavigationBarEasing),
                  label = "navigation_margin",
                )
                val centerFraction = animateFloatAsState(
                  targetValue = when {
                    isDualPaneFolderSelected && selectedTab == MainTab.HOME -> 0.2f
                    else -> 0.5f
                  },
                  animationSpec = if (navStyle == NavigationAnimStyle.None) snap() else tween(duration, easing = FastOutSlowInEasing),
                  label = "pill_alignment",
                )

                val compactIcons = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
                val labelStyle = if (compactIcons) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium
                val labelHeight = with(density) { labelStyle.lineHeight.toDp() }.coerceIn(12.dp, 16.dp)
                val labelFraction by animateFloatAsState(
                  targetValue = if (hideNavBarLabels) 0f else effectiveNavLabelVisibility,
                  animationSpec = if (navStyle == NavigationAnimStyle.None) snap() else tween(300, easing = NavigationBarEasing),
                  label = "navigation_labels",
                )
                val safeDrawingInsets = WindowInsets.safeDrawing
                val bottomSystemInsetDp = with(density) { safeDrawingInsets.getBottom(density).toDp() }

                val searchButtonSize = 48.dp + labelHeight * labelFraction

                  val navModifier = Modifier
                    .layout { measurable, constraints ->
                      val margin = horizontalMargin.roundToPx()
                      val paneWidth =
                        if (isDualPaneFolderSelected && selectedTab == MainTab.HOME) {
                          (constraints.maxWidth * 0.4f).roundToInt()
                        } else {
                          constraints.maxWidth
                        }
                      val availableWidth = (paneWidth - margin * 2).coerceAtLeast(0)
                      val targetMaxWidth = if (isFullDockedBar) availableWidth else minOf(NavigationBarState.navigationPillMaxWidth.roundToPx(), availableWidth)
                      val placeable =
                        measurable.measure(
                          constraints.copy(
                            minWidth = if (isFullDockedBar) targetMaxWidth else 0,
                            maxWidth = targetMaxWidth,
                          ),
                        )
                      layout(constraints.maxWidth, placeable.height) {
                        val desired =
                          if (isFullDockedBar) 0
                          else (constraints.maxWidth * centerFraction.value - placeable.width / 2f).roundToInt()
                        val maxStart = (paneWidth - margin - placeable.width).coerceAtLeast(margin)
                        val start = desired.coerceIn(margin, maxStart)
                        placeable.placeRelative(start, 0)
                      }
                    }

                  Row(
                    modifier =
                      navModifier
                        .onGloballyPositioned { coordinates ->
                          NavigationBarState.navbarWidth = with(density) { coordinates.size.width.toDp() }
                          val rawHeight = with(density) { coordinates.size.height.toDp() }
                          NavigationBarState.navigationPillHeight =
                            if (isFullDockedBar) (rawHeight - bottomSystemInsetDp).coerceAtLeast(48.dp) else rawHeight
                          NavigationBarState.navbarLeftOffset = with(density) { coordinates.positionInRoot().x.toDp() }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    ExpressivePillNavigationBar(
                      visibleTabs = navigationTabs,
                      selectedTab = selectedTab,
                      onTabSelected = onTabSelected,
                      pagerState = pagerState,
                      hazeBackdrop = navigationBackdrop,
                      kyantBackdrop = liquidNavigationBackdrop,
                      liquidGlassEnabled = liquidGlassEnabled,
                      labelFraction = labelFraction,
                      navBarStyle = bottomNavBarStyle,
                      selectionResetKey = navigationPillResetKey,
                      modifier = if (isFullDockedBar) Modifier.fillMaxWidth() else Modifier.weight(1f, fill = false),
                    )
                  }
                }
              }
            }
          }
        }
      }

      if (showYouTubeEnterConfirm) {
        val dismissYouTubePrompt: () -> Unit = {
          showYouTubeEnterConfirm = false
          navigationPillResetKey++
        }
        AppAlertDialog(
          onDismissRequest = dismissYouTubePrompt,
          icon = {
            Icon(
              imageVector = Icons.RoundedFilled.SmartDisplay,
              contentDescription = null,
              tint = Color(0xFFFF3B30),
            )
          },
          title = { Text("Open YouTube?") },
          text = { Text("Are you sure you want to enter YouTube?") },
          confirmButton = {
            androidx.compose.material3.Button(
              onClick = {
                showYouTubeEnterConfirm = false
                performTabSelection(MainTab.YOUTUBE)
              },
            ) {
              Text("Enter")
            }
          },
          dismissButton = {
            AppDialogTextButton(onClick = dismissYouTubePrompt) {
              Text(stringResource(R.string.generic_cancel))
            }
          },
        )
      }
    }
  }

@Composable
private fun ProgressiveNavigationBackdrop(
  state: HazeState,
  modifier: Modifier = Modifier,
) {
  val surfaceColor = MaterialTheme.colorScheme.surface
  BoxWithConstraints(modifier = modifier) {
    val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val blurStyle = remember(surfaceColor, heightPx) {
      HazeBlurStyle {
        blurRadius(28.dp)
        noiseFactor(0f)
        backgroundColor(surfaceColor)
        colorEffects(listOf(HazeColorEffect.tint(surfaceColor.copy(alpha = 0.16f))))
        fallbackColorEffect(HazeColorEffect.tint(surfaceColor.copy(alpha = 0.85f)))
        progressive(HazeProgressive.verticalGradient(endY = heightPx * 0.75f))
        mask(
          Brush.verticalGradient(
            0f to Color.Transparent,
            0.5f to Color.Black,
            1f to Color.Black,
          ),
        )
      }
    }
    Box(Modifier.fillMaxSize().hazeBlur(input = HazeInput.Sources(state), style = blurStyle))
  }
}

private fun mainTabGlowColor(tab: MainScreen.MainTab): Color =
  when (tab) {
    MainScreen.MainTab.HOME -> Color(0xFF38BDF8)
    MainScreen.MainTab.MUSIC -> Color(0xFFFF4D97)
    MainScreen.MainTab.MOVIES -> Color(0xFFB77DFF)
    MainScreen.MainTab.VIDEOS -> Color(0xFF00E676)
    MainScreen.MainTab.NETWORK -> Color(0xFF4F8BFF)
    MainScreen.MainTab.YOUTUBE -> Color(0xFFFF3B30)
    MainScreen.MainTab.PROFILE -> Color(0xFFFFB300)
  }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ExpressivePillNavigationBar(
  visibleTabs: List<MainScreen.MainTab>,
  selectedTab: MainScreen.MainTab,
  onTabSelected: (MainScreen.MainTab) -> Unit,
  modifier: Modifier = Modifier,
  pagerState: PagerState? = null,
  hazeBackdrop: HazeState? = null,
  kyantBackdrop: Backdrop? = null,
  liquidGlassEnabled: Boolean = false,
  labelFraction: Float? = null,
  navBarStyle: BottomNavigationBarStyle = BottomNavigationBarStyle.FloatingLiquidGlass,
  selectionResetKey: Int = 0,
) {
  if (visibleTabs.isEmpty()) return

  val glassSettings = rememberLiquidGlassSettings()
  val initialFocusRequester = rememberTvInitialFocusRequester(visibleTabs.isNotEmpty())
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val selectedIndex = pagerState?.targetPage?.takeIf { it in visibleTabs.indices }
    ?: visibleTabs.indexOf(selectedTab).coerceAtLeast(0)
  val labels = visibleTabs.map { tab -> mainNavigationLabel(tab) }
  fun visualIndex(index: Int) = if (isRtl) visibleTabs.lastIndex - index else index
  val motion = remember(visibleTabs, isRtl) { NavigationJellyMotion(visualIndex(selectedIndex), visibleTabs.size) }
  val playerPreferences = koinInject<PlayerPreferences>()
  val navStyle by playerPreferences.appNavStyle.collectAsState()
  val reducedMotion = AppMotion.shouldReduceMotion() || navStyle == NavigationAnimStyle.None
  val density = LocalDensity.current
  val currentSelectedTab by rememberUpdatedState(selectedTab)
  val currentOnTabSelected by rememberUpdatedState(onTabSelected)
  val appearancePreferences = koinInject<AppearancePreferences>()
  val navigationHaptics = app.video.player.ui.utils.rememberAppHaptics()
  val glowEnabled by appearancePreferences.navigationBarGlow.collectAsState()
  val isFullDocked = navBarStyle.isFullDockedBar
  val isFullDockedClean = navBarStyle == BottomNavigationBarStyle.FullDockedClean
  val isTabGlowStyle = navBarStyle == BottomNavigationBarStyle.FloatingGlow || navBarStyle == BottomNavigationBarStyle.FullDocked
  val glowStrength by animateFloatAsState(
    targetValue = if (glowEnabled) 1f else 0f,
    animationSpec = if (reducedMotion) snap() else tween(420, easing = NavigationBarEasing),
    label = "navigation_glow",
  )
  val activeTabGlowColor by animateColorAsState(
    targetValue = mainTabGlowColor(selectedTab),
    animationSpec = if (reducedMotion) snap() else tween(320, easing = NavigationBarEasing),
    label = "navigation_tab_glow_color",
  )
  val compactIcons = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
  val iconSize = if (compactIcons) 24.dp else 26.dp
  val labelStyle = if (compactIcons) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium
  val activeLabelStyle =
    if (compactIcons) MaterialTheme.typography.labelSmallEmphasized else MaterialTheme.typography.labelMediumEmphasized
  val labelHeight = with(density) { labelStyle.lineHeight.toDp() }.coerceIn(12.dp, 16.dp)
  val hideNavBarLabels by appearancePreferences.hideNavigationBarLabels.collectAsState()
  val shrinkNavBarOnScroll by appearancePreferences.shrinkNavigationBarOnScroll.collectAsState()
  val effectiveNavLabelVisibility = if (shrinkNavBarOnScroll) NavigationBarState.navLabelVisibility else 1f
  val animatedLabelFraction by animateFloatAsState(
    targetValue = if (hideNavBarLabels) 0f else effectiveNavLabelVisibility,
    animationSpec = if (reducedMotion) snap() else tween(300, easing = NavigationBarEasing),
    label = "navigation_labels",
  )
  val effectiveLabelFraction = labelFraction ?: animatedLabelFraction
  val dockProgress = NavigationBarState.dockProgress
  val standaloneCorner = (48.dp + labelHeight * effectiveLabelFraction) / 2f
  val joiningCorner = standaloneCorner * (1f - dockProgress) + NavigationBarState.connectedDockCorner * dockProgress
  val outsideCorner = standaloneCorner * (1f - dockProgress) + 20.dp * dockProgress
  val navigationShape = when {
    isFullDocked -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
    dockProgress <= 0f -> CircleShape
    else -> RoundedCornerShape(
      topStart = joiningCorner,
      topEnd = joiningCorner,
      bottomEnd = outsideCorner,
      bottomStart = outsideCorner,
    )
  }
  var hasInitializedSelection by remember(motion) { mutableStateOf(false) }
  LaunchedEffect(selectedTab) { NavigationBarState.expandNavLabels() }
  LaunchedEffect(selectedIndex, motion, reducedMotion, selectionResetKey) {
    if (!hasInitializedSelection || reducedMotion) {
      hasInitializedSelection = true
      motion.snapTo(visualIndex(selectedIndex))
    } else {
      motion.select(visualIndex(selectedIndex))
    }
  }
  LaunchedEffect(motion.running, reducedMotion) {
    if (!motion.running || reducedMotion) return@LaunchedEffect
    var previousFrame = withFrameNanos { it }
    while (motion.running) {
      withFrameNanos { now ->
        motion.advance((now - previousFrame) / 1_000_000_000.0)
        previousFrame = now
      }
    }
  }

  val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val accentColor = if (isTabGlowStyle) activeTabGlowColor else MaterialTheme.colorScheme.primary
  val selectedSurface = when {
    isTabGlowStyle -> activeTabGlowColor.copy(alpha = if (isDarkTheme) 0.22f else 0.14f)
    isFullDockedClean -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (isDarkTheme) 0.60f else 0.75f)
    isDarkTheme -> Color.White.copy(alpha = 0.22f)
    else -> accentColor.copy(alpha = 0.16f)
  }

  val tabRow: @Composable (Boolean) -> Unit = { active ->
      Row(
        modifier = Modifier.fillMaxSize().padding(4.dp).clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
      ) {
        visibleTabs.forEachIndexed { index, tab ->
          key(tab) {
            val label = labels[index]
            val baseColor = if (isFullDockedClean) MaterialTheme.colorScheme.primary else mainTabGlowColor(tab)
            val contentColor = if (active) {
              if (isTabGlowStyle) {
                androidx.compose.ui.graphics.lerp(baseColor, Color.White, if (isDarkTheme) 0.42f else 0.10f)
              } else {
                baseColor
              }
            } else {
              if (isDarkTheme) {
                androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.55f), baseColor, 0.38f)
              } else {
                androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f), baseColor, 0.42f)
              }
            }

            Box(
              modifier =
                Modifier
                  .weight(1f)
                  .fillMaxHeight()
                  .graphicsLayer {
                    val contentScale = if (active) motion.frame.contentScale else 1f
                    scaleX = contentScale
                    scaleY = contentScale
                  },
              contentAlignment = Alignment.Center,
            ) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxHeight(),
              ) {
                val isTabSelected = index == selectedIndex
                MainTabIcon(tab, contentColor, null, iconSize)
                if (effectiveLabelFraction > 0f && isTabSelected) {
                  Spacer(Modifier.height(2.dp * effectiveLabelFraction))
                  Box(
                    modifier = Modifier
                      .height(labelHeight * effectiveLabelFraction)
                      .fillMaxWidth()
                      .clipToBounds()
                      .graphicsLayer { alpha = effectiveLabelFraction },
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = label,
                      style = if (isTabSelected) activeLabelStyle else labelStyle,
                      color = contentColor,
                      maxLines = 1,
                      softWrap = false,
                      overflow = TextOverflow.Ellipsis,
                      textAlign = TextAlign.Center,
                      modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
  }

  val trackHeight = 48.dp + labelHeight * effectiveLabelFraction
  val wallpaperActive = LocalAppWallpaperActive.current
  val isAmoledBlack = MaterialTheme.colorScheme.background == Color.Black
  val canRealFullDockedBlur =
    (liquidGlassEnabled && kyantBackdrop != null) ||
      (!liquidGlassEnabled && hazeBackdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
  // Mirror BrowserTopBar.fullDockedTopBarSurface frosted translucency and blur so bottom and top bars match.
  val fullDockedSurface = when {
    wallpaperActive -> Color.Black.copy(alpha = if (canRealFullDockedBlur) 0.24f else 0.42f)
    isAmoledBlack -> Color(0xFF14171E).copy(alpha = if (canRealFullDockedBlur) 0.52f else 0.84f)
    isDarkTheme -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (canRealFullDockedBlur) 0.56f else 0.86f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (canRealFullDockedBlur) 0.68f else 0.88f)
  }
  val fullDockedBlurBg = when {
    wallpaperActive -> Color.Transparent
    isDarkTheme -> Color(0xFF0D0F14).copy(alpha = 0.68f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f)
  }
  val isTablet = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
  val fullDockedBlurStyle = remember(fullDockedBlurBg, isTablet) {
    HazeBlurStyle {
      blurRadius(if (isTablet) 16.dp else 28.dp)
      backgroundColor(fullDockedBlurBg)
      colorEffects(listOf(HazeColorEffect.tint(Color.Transparent)))
      noiseFactor(0f)
    }
  }
  val barBackdrop: @Composable (Modifier) -> Unit = { backdropModifier ->
    if (liquidGlassEnabled && kyantBackdrop != null) {
      Box(
        modifier =
          backdropModifier
            .drawBackdrop(
              backdrop = kyantBackdrop,
              shape = { navigationShape },
              effects = {
                liquidGlassEffects(
                  glassSettings, 8.dp.toPx(), 24.dp.toPx(), 24.dp.toPx(),
                  vibrant = true,
                  refractionEnabled = !reducedMotion,
                )
              },
              highlight = {
                glassSettings.highlight(
                  Highlight.Ambient.copy(alpha = if (isFullDocked) 0f else 0.58f * glowStrength * (1f - dockProgress)),
                )
              },
              shadow = {
                Shadow(
                  radius = if (isFullDocked) 0.dp else 8.dp,
                  color = Color.Black.copy(alpha = if (isFullDocked) 0f else 0.14f * glowStrength * (1f - dockProgress)),
                )
              },
              onDrawSurface = {
                drawShapeTint(
                  navigationShape,
                  glassSettings.surfaceColor((if (isFullDocked) fullDockedSurface else surfaceColor.copy(alpha = 0.34f))),
                )
              },
            ).then(
              if (isFullDocked) Modifier
              else Modifier.navigationGlassRim(glowStrength * glassSettings.highlightStrength.coerceAtMost(1f), navigationShape, dockProgress),
            )
            .drawWithContent {
              drawContent()
              if (isFullDocked) {
                drawNavigationDockedHeaderTopAccent(
                  motion.frame,
                  visibleTabs.size,
                  activeTabGlowColor,
                  isDarkTheme,
                  drawAccentBar = isTabGlowStyle,
                )
              } else {
                drawNavigationJellyGlow(motion.frame, accentColor.copy(alpha = glowStrength))
              }
            },
      )
    } else if (isFullDocked) {
      val frostedBlurModifier =
        if (hazeBackdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          Modifier.hazeBlur(input = HazeInput.Sources(hazeBackdrop), style = fullDockedBlurStyle)
        } else {
          Modifier
        }
      Box(
        modifier = backdropModifier
          .clip(navigationShape)
          .then(frostedBlurModifier)
          .background(fullDockedSurface, navigationShape)
          .drawWithContent {
            drawContent()
            drawNavigationDockedHeaderTopAccent(
              motion.frame,
              visibleTabs.size,
              activeTabGlowColor,
              isDarkTheme,
              drawAccentBar = isTabGlowStyle,
            )
          },
      )
    } else {
      Box(
        modifier = backdropModifier
          .clip(navigationShape)
          .drawWithContent {
            drawContent()
            drawNavigationJellyGlow(motion.frame, accentColor.copy(alpha = glowStrength))
          },
      ) {
        NavigationGlassSurface(hazeBackdrop, surfaceColor, glowStrength, Modifier.matchParentSize(), navigationShape, dockProgress)
      }
    }
  }

  val dragTouchModifier = if (reducedMotion) {
    Modifier
  } else {
    Modifier.pointerInput(motion, density, isRtl, navigationHaptics) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        motion.begin(down.position.x / density.density, down.position.y / density.density)
        var claimed = false
        var finished = false
        try {
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!motion.dragging) { finished = true; break }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (event.changes.count { it.pressed } > 1) break
            val delta = change.position - down.position
            if (maxOf(kotlin.math.abs(delta.x), kotlin.math.abs(delta.y)) > viewConfiguration.touchSlop) claimed = true
            if (claimed) change.consume()
            awaitPointerEvent(PointerEventPass.Main)
            if (!motion.dragging) { finished = true; break }
            if (change.isConsumed && !claimed) break
            motion.drag(delta.x / density.density, delta.y / density.density)
            if (!change.pressed) {
              val target = motion.finish()
              finished = true
              if (claimed) {
                val targetTab = visibleTabs[if (isRtl) visibleTabs.lastIndex - target else target]
                if (targetTab != currentSelectedTab) {
                  navigationHaptics.selection(true)
                }
                currentOnTabSelected(targetTab)
              }
              change.consume()
              break
            }
          }
        } finally {
          if (!finished) {
            val restoreIndex = visualIndex(visibleTabs.indexOf(currentSelectedTab).coerceAtLeast(0))
            if (reducedMotion) motion.snapTo(restoreIndex) else motion.select(restoreIndex)
          }
        }
      }
    }
  }

  val containerModifier =
    if (isFullDocked) {
      modifier
        .fillMaxWidth()
        .then(
          if (isTabGlowStyle) {
            Modifier.drawWithContent {
              drawNavigationOuterTabBloom(motion.frame, visibleTabs.size, activeTabGlowColor, intensity = 0.72f)
              drawContent()
            }
          } else {
            Modifier
          },
        )
    } else {
      modifier
        .widthIn(max = NavigationBarState.navigationPillMaxWidth)
        .fillMaxWidth()
        .height(trackHeight)
        .then(
          if (isTabGlowStyle) {
            Modifier.drawWithContent {
              drawNavigationOuterTabBloom(motion.frame, visibleTabs.size, activeTabGlowColor, intensity = 1f)
              drawContent()
            }
          } else {
            Modifier
          },
        )
    }

  val trackModifier =
    Modifier
      .fillMaxWidth()
      .height(trackHeight)
      .onSizeChanged { motion.resize(it.width / density.density, it.height / density.density) }
      .onGloballyPositioned { coordinates ->
        // When not hosted inside outer Row with search button, measure pill for mini-player clearance.
        if (NavigationBarState.navbarWidth <= 0.dp) {
          NavigationBarState.navbarWidth = with(density) { coordinates.size.width.toDp() }
          NavigationBarState.navigationPillHeight = with(density) { coordinates.size.height.toDp() }
          NavigationBarState.navbarLeftOffset = with(density) { coordinates.positionInRoot().x.toDp() }
        }
      }
      .then(dragTouchModifier)

  Box(containerModifier) {
    if (isFullDocked) {
      barBackdrop(Modifier.matchParentSize())
    }
    Box(
      modifier =
        if (isFullDocked) {
          Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .then(trackModifier)
        } else {
          Modifier
            .matchParentSize()
            .then(trackModifier)
            .graphicsLayer {
              scaleX = motion.frame.trackScale
              scaleY = motion.frame.trackScale
            }
            .graphicsLayer {
              val frame = motion.frame
              transformOrigin = TransformOrigin(if (size.width > 0) frame.originX * density.density / size.width else 0.5f, 0.5f)
              scaleX = frame.trackScaleX
              translationY = frame.trackOffsetY * density.density
            }
            .graphicsLayer {
              translationX = motion.frame.panelOffset * density.density
            }
        },
    ) {
      if (!isFullDocked) {
        barBackdrop(Modifier.matchParentSize())
      }
      Box(Modifier.matchParentSize().drawWithContent {
        clipPath(navigationJellyPath(motion.frame, visibleTabs.size), ClipOp.Difference) {
          this@drawWithContent.drawContent()
        }
      }) { tabRow(false) }
      Box(Modifier.matchParentSize().drawWithContent {
        val pillPath = navigationJellyPath(motion.frame, visibleTabs.size)
        // Outer pill frosted highlight
        drawPath(pillPath, selectedSurface)
        if (isTabGlowStyle) {
          clipPath(pillPath) {
            drawNavigationInnerTabGlow(
              motion.frame,
              visibleTabs.size,
              activeTabGlowColor,
              isDarkTheme,
              intensity = if (isFullDocked) 0.90f else 1f,
            )
          }
        }
        if (!isFullDockedClean) {
          // Specular inner glass border on active floating pill
          val pillOutlineStroke = if (isTabGlowStyle) 1.2.dp.toPx() else 1.dp.toPx()
          val pillBorderBrush = Brush.verticalGradient(
            when {
              isTabGlowStyle -> listOf(
                activeTabGlowColor.copy(alpha = 0.92f),
                Color.White.copy(alpha = 0.42f),
                activeTabGlowColor.copy(alpha = 0.62f),
              )
              isDarkTheme -> listOf(
                Color.White.copy(alpha = 0.50f),
                Color.White.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.35f),
              )
              else -> listOf(
                accentColor.copy(alpha = 0.45f),
                Color.White.copy(alpha = 0.35f),
                accentColor.copy(alpha = 0.25f),
              )
            },
          )
          drawPath(pillPath, brush = pillBorderBrush, style = Stroke(width = pillOutlineStroke))
          // Liquid bubble highlight with convex upper-left reflection and soft inset shade
          drawLiquidBubbleHighlight(pillPath, isDarkTheme, accentColor, intensity = 1f)
        }
        clipPath(pillPath) {
          if (!isFullDockedClean) {
            drawNavigationJellyGlow(motion.frame, accentColor.copy(alpha = glowStrength))
          }
          this@drawWithContent.drawContent()
        }
      }) { tabRow(true) }
      Row(Modifier.matchParentSize().padding(horizontal = 4.dp).selectableGroup()) {
        visibleTabs.forEachIndexed { index, tab ->
          Box(
            Modifier.weight(1f).fillMaxHeight()
              .then(if (tab == selectedTab) Modifier.tvInitialFocus(initialFocusRequester) else Modifier)
              .tvFocusHighlight(CircleShape, focusedScale = 1.04f)
              .clip(CircleShape)
              .selectable(
                selected = tab == selectedTab,
                role = Role.Tab,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) {
                if (tab != selectedTab) navigationHaptics.selection(true)
                if (reducedMotion) motion.snapTo(visualIndex(index)) else motion.select(visualIndex(index))
                onTabSelected(tab)
              }
              .semantics { contentDescription = labels[index] },
          )
        }
      }
    }
  }
}

@Composable
internal fun mainNavigationLabel(tab: MainScreen.MainTab): String =
  stringResource(when (tab) {
    MainScreen.MainTab.HOME -> R.string.ui_home
    MainScreen.MainTab.MOVIES -> R.string.ui_movies
    MainScreen.MainTab.VIDEOS -> R.string.ui_videos
    MainScreen.MainTab.NETWORK -> R.string.ui_network
    MainScreen.MainTab.MUSIC -> R.string.ui_music
    MainScreen.MainTab.YOUTUBE -> R.string.ui_youtube
    MainScreen.MainTab.PROFILE -> R.string.ui_profile
  })

@Composable
internal fun MainTabIcon(
  tab: MainScreen.MainTab,
  tint: Color,
  contentDescription: String?,
  iconSize: androidx.compose.ui.unit.Dp = MainNavigationIconSize,
) {
  if (tab == MainScreen.MainTab.PROFILE) {
    app.video.player.ui.browser.profile.ProfileAvatar(
      size = iconSize,
      tint = tint,
      contentDescription = contentDescription,
    )
    return
  }
  val icon = when (tab) {
    MainScreen.MainTab.HOME -> Icons.RoundedFilled.Home
    MainScreen.MainTab.MOVIES -> Icons.RoundedFilled.Movie
    MainScreen.MainTab.VIDEOS -> Icons.RoundedFilled.VideoLibrary
    MainScreen.MainTab.NETWORK -> Icons.RoundedFilled.CloudDownload
    MainScreen.MainTab.MUSIC -> Icons.RoundedFilled.Audiotrack
    MainScreen.MainTab.YOUTUBE -> Icons.RoundedFilled.SmartDisplay
    MainScreen.MainTab.PROFILE -> Icons.RoundedFilled.AccountCircle
  }
  Icon(
    icon,
    contentDescription = contentDescription,
    tint = tint,
    modifier = Modifier.size(iconSize),
  )
}

private val MainNavigationIconSize = 28.dp
private val NavigationBarEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val ADJACENT_TAB_WARMUP_DELAY_MS = 2_500L
private const val ADJACENT_TAB_IDLE_MS = 1_200L
private const val TV_TAB_FOCUS_ATTEMPTS = 6
private const val TV_TAB_FOCUS_RETRY_MS = 100L

/**
 * Bottom-navigation tab order. Home is the permanent root so Back never exits directly from another
 * tab. The Profile tab absorbs Recents, Playlists and Snapshots, which stay reachable from inside it.
 */
internal fun mainNavigationTabs(
  showProfile: Boolean,
  showNetwork: Boolean = true,
  showYouTube: Boolean = true,
  order: List<String> = emptyList(),
  enabledTabs: Set<String> = setOf("HOME", "MOVIES", "MUSIC", "NETWORK"),
): List<MainScreen.MainTab> {
  val available = buildList {
    add(MainScreen.MainTab.HOME)
    if ("MOVIES" in enabledTabs || "VIDEOS" in enabledTabs) add(MainScreen.MainTab.MOVIES)
    if ("MUSIC" in enabledTabs) add(MainScreen.MainTab.MUSIC)
    if (showNetwork && "NETWORK" in enabledTabs) add(MainScreen.MainTab.NETWORK)
    if (showYouTube) add(MainScreen.MainTab.YOUTUBE)
    if (showProfile) add(MainScreen.MainTab.PROFILE)
  }
  val byName = available.associateBy { it.name }
  return listOf(MainScreen.MainTab.HOME) +
    (order.mapNotNull(byName::get) + available)
      .distinct()
      .filterNot { it == MainScreen.MainTab.HOME }
}

// Content clearance above the visible app bars, excluding system insets.
val LocalNavigationBarHeight = compositionLocalOf { 0.dp }

// True for a screen hosted as a bottom-navigation page; false when the same screen is pushed on the back stack.
val LocalIsMainTabPage = compositionLocalOf { false }

// CompositionLocal for main navigation bar
val LocalMainNavigationBar =
  compositionLocalOf<@Composable (Modifier) -> Unit> {
    { }
  }
