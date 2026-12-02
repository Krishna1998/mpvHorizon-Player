/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.browser.youtube

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.video.player.R
import app.video.player.data.youtube.YouTubeFeedCategory
import app.video.player.data.youtube.YouTubeVideoItem
import app.video.player.data.youtube.YouTubeViewMode
import app.video.player.presentation.components.RemoteImage
import app.video.player.ui.browser.LocalIsMainTabPage
import app.video.player.ui.browser.LocalNavigationBarHeight
import app.video.player.ui.browser.NavigationBarState
import app.video.player.ui.browser.components.BrowserTopBar
import app.video.player.ui.browser.components.LocalBrowserTopBarContentPadding
import app.video.player.ui.browser.components.ProvideBrowserTopBarBackdrop
import app.video.player.ui.browser.components.withoutTop
import app.video.player.ui.components.IconSwitch
import app.video.player.ui.components.InlineSearchBar
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.Icons
import app.video.player.ui.theme.wallpaperAwareBackgroundColor
import app.video.player.ui.utils.NavigationBackHandler as BackHandler

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun YouTubeTabScreen(
  viewModel: YouTubeViewModel = viewModel(),
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val config by viewModel.config.collectAsStateWithLifecycle()
  val savedVideos by viewModel.saved.collectAsStateWithLifecycle()
  val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()

  var isSearching by rememberSaveable { mutableStateOf(false) }
  val searchFocusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importSubscriptionsFromUri(uri)
    }

  val exportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      if (uri != null) viewModel.exportSubscriptionsToUri(uri)
    }

  LaunchedEffect(isSearching) {
    if (isSearching) {
      runCatching { searchFocusRequester.requestFocus() }
    }
  }

  BackHandler(enabled = isSearching) {
    isSearching = false
    viewModel.updateSearchQuery("")
    if (uiState.activeSearchLabel.isNotBlank()) {
      viewModel.selectCategory(YouTubeFeedCategory.TRENDING)
    }
  }

  ProvideBrowserTopBarBackdrop { topBarSourceModifier ->
    Scaffold(
      containerColor = wallpaperAwareBackgroundColor(),
      modifier = modifier.fillMaxSize(),
      topBar = {
        Column(modifier = Modifier.fillMaxWidth()) {
          if (isSearching) {
            InlineSearchBar(
              query = uiState.searchQuery,
              onQueryChange = viewModel::updateSearchQuery,
              onSearch = { submitted ->
                keyboardController?.hide()
                viewModel.search(submitted)
              },
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              inputFieldModifier = Modifier.focusRequester(searchFocusRequester),
              placeholder = { Text(stringResource(R.string.youtube_search_hint)) },
              leadingIcon = {
                Icon(
                  imageVector = Icons.RoundedFilled.Search,
                  contentDescription = stringResource(R.string.youtube_search_hint),
                )
              },
              trailingIcon = {
                IconButton(
                  onClick = {
                    if (uiState.searchQuery.isNotBlank()) {
                      viewModel.updateSearchQuery("")
                    } else {
                      isSearching = false
                      viewModel.selectCategory(YouTubeFeedCategory.TRENDING)
                    }
                  },
                ) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Close,
                    contentDescription = stringResource(R.string.generic_cancel),
                  )
                }
              },
              shape = MaterialTheme.shapes.extraLarge,
              tonalElevation = 6.dp,
            )
          } else {
            BrowserTopBar(
              title = stringResource(R.string.ui_youtube),
              isInSelectionMode = false,
              selectedCount = 0,
              totalCount = uiState.videos.size,
              onBackClick = if (LocalIsMainTabPage.current) null else ({}),
              onCancelSelection = {},
              onSearchClick = { isSearching = true },
              onSettingsClick = null,
              additionalActions = {
                IconButton(
                  onClick = {
                    val next =
                      when (config.viewMode) {
                        YouTubeViewMode.CARD -> YouTubeViewMode.GRID
                        YouTubeViewMode.GRID -> YouTubeViewMode.LIST
                        YouTubeViewMode.LIST -> YouTubeViewMode.CARD
                      }
                    viewModel.updateConfig { it.copy(viewMode = next) }
                  },
                ) {
                  val modeIcon =
                    when (config.viewMode) {
                      YouTubeViewMode.CARD -> Icons.RoundedFilled.ViewAgenda
                      YouTubeViewMode.GRID -> Icons.RoundedFilled.ViewModule
                      YouTubeViewMode.LIST -> Icons.RoundedFilled.ViewList
                    }
                  Icon(
                    imageVector = modeIcon,
                    contentDescription = "Layout: ${config.viewMode.title}",
                  )
                }
                IconButton(onClick = viewModel::refreshCurrent) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Refresh,
                    contentDescription = stringResource(R.string.youtube_refresh),
                  )
                }
                IconButton(onClick = viewModel::openSettingsSheet) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Tune,
                    contentDescription = stringResource(R.string.youtube_options_title),
                  )
                }
              },
            )
          }
        }
      },
    ) { paddingValues ->
      val topPadding = paddingValues.calculateTopPadding()
      val bottomClearance = maxOf(LocalNavigationBarHeight.current, NavigationBarState.miniPlayerClearance) + 16.dp

      androidx.compose.runtime.CompositionLocalProvider(
        LocalBrowserTopBarContentPadding provides topPadding,
      ) {
        Column(
          modifier =
            Modifier
              .fillMaxSize()
              .then(topBarSourceModifier)
              .padding(paddingValues.withoutTop())
              .padding(top = topPadding),
        ) {
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(YouTubeFeedCategory.entries) { category ->
              val label =
                if (category == YouTubeFeedCategory.SUBSCRIPTIONS && subscriptions.isNotEmpty()) {
                  "${category.title} (${subscriptions.size})"
                } else {
                  category.title
                }
              FilterChip(
                selected = uiState.activeSearchLabel.isBlank() && uiState.selectedCategory == category,
                onClick = {
                  isSearching = false
                  viewModel.selectCategory(category)
                },
                label = { Text(label) },
              )
            }
          }

          uiState.statusBanner?.let { banner ->
            Surface(
              color = MaterialTheme.colorScheme.secondaryContainer,
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = banner,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::dismissStatusBanner) {
                  Text(stringResource(R.string.youtube_dismiss))
                }
              }
            }
          }

          if (uiState.activeSearchLabel.isBlank() && uiState.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                modifier = Modifier.weight(1f),
              ) {
                Icon(imageVector = Icons.RoundedFilled.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.youtube_import_subs))
              }
              OutlinedButton(
                onClick = { exportLauncher.launch("horizon_youtube_subscriptions.json") },
                enabled = subscriptions.isNotEmpty(),
                modifier = Modifier.weight(1f),
              ) {
                Icon(imageVector = Icons.RoundedFilled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.youtube_export_subs))
              }
            }

            if (subscriptions.isNotEmpty()) {
              LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                item(key = "all_channels") {
                  FilterChip(
                    selected = uiState.selectedSubscriptionChannelId == null,
                    onClick = { viewModel.selectSubscriptionChannelFilter(null) },
                    label = { Text("All (${subscriptions.size})") },
                  )
                }
                items(subscriptions, key = { it.channelId }) { sub ->
                  FilterChip(
                    selected = uiState.selectedSubscriptionChannelId == sub.channelId,
                    onClick = { viewModel.selectSubscriptionChannelFilter(sub.channelId) },
                    label = { Text(sub.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = {
                      Icon(
                        imageVector = Icons.RoundedFilled.Close,
                        contentDescription = "Unsubscribe",
                        modifier =
                          Modifier
                            .size(14.dp)
                            .clickable { viewModel.removeSubscription(sub.channelId) },
                      )
                    },
                  )
                }
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text =
                if (uiState.activeSearchLabel.isNotBlank()) {
                  "Search: ${uiState.activeSearchLabel}"
                } else {
                  "${uiState.selectedCategory.title} • Ad-Free"
                },
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              AssistChip(
                onClick = viewModel::openSettingsSheet,
                label = {
                  Text(
                    text = config.qualityLabel(),
                    style = MaterialTheme.typography.labelSmall,
                  )
                },
              )
              AssistChip(
                onClick = viewModel::openSettingsSheet,
                label = {
                  Text(
                    text = if (config.sponsorBlockEnabled) "SponsorBlock ON" else "SponsorBlock OFF",
                    style = MaterialTheme.typography.labelSmall,
                  )
                },
              )
            }
          }

          when {
            uiState.isLoading && uiState.videos.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
              }
            }
            uiState.activeSearchLabel.isBlank() &&
              uiState.selectedCategory == YouTubeFeedCategory.SUBSCRIPTIONS &&
              subscriptions.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Subscriptions,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary,
                  )
                  Text(
                    text = stringResource(R.string.youtube_no_subs_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = stringResource(R.string.youtube_no_subs_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Button(onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }) {
                    Icon(imageVector = Icons.RoundedFilled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.youtube_import_subs))
                  }
                }
              }
            }
            uiState.errorMessage != null && uiState.videos.isEmpty() -> {
              Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  Text(
                    text = uiState.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Button(onClick = viewModel::refreshCurrent) {
                    Text(stringResource(R.string.youtube_retry))
                  }
                }
              }
            }
            else -> {
              when (config.viewMode) {
                YouTubeViewMode.GRID -> {
                  LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 250.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomClearance),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    gridItems(uiState.videos, key = { it.videoId }) { video ->
                      val isSaved = savedVideos.any { it.videoId == video.videoId }
                      val isSubscribed =
                        video.channelId.isNotBlank() && subscriptions.any { it.channelId == video.channelId }
                      YouTubeVideoCard(
                        video = video,
                        isSaved = isSaved,
                        isSubscribed = isSubscribed,
                        compact = true,
                        onClick = { viewModel.onVideoCardClick(video) },
                        onMoreClick = { viewModel.openVideoSheet(video) },
                        onToggleSave = { viewModel.toggleSaved(video) },
                        onToggleSubscribe = {
                          viewModel.toggleSubscription(video.channelId, video.channelName)
                        },
                      )
                    }
                  }
                }
                YouTubeViewMode.LIST -> {
                  LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomClearance),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    items(uiState.videos, key = { it.videoId }) { video ->
                      val isSaved = savedVideos.any { it.videoId == video.videoId }
                      val isSubscribed =
                        video.channelId.isNotBlank() && subscriptions.any { it.channelId == video.channelId }
                      YouTubeVideoListRow(
                        video = video,
                        isSaved = isSaved,
                        isSubscribed = isSubscribed,
                        onClick = { viewModel.onVideoCardClick(video) },
                        onMoreClick = { viewModel.openVideoSheet(video) },
                        onToggleSave = { viewModel.toggleSaved(video) },
                        onToggleSubscribe = {
                          viewModel.toggleSubscription(video.channelId, video.channelName)
                        },
                      )
                    }
                  }
                }
                YouTubeViewMode.CARD -> {
                  LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomClearance),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    items(uiState.videos, key = { it.videoId }) { video ->
                      val isSaved = savedVideos.any { it.videoId == video.videoId }
                      val isSubscribed =
                        video.channelId.isNotBlank() && subscriptions.any { it.channelId == video.channelId }
                      YouTubeVideoCard(
                        video = video,
                        isSaved = isSaved,
                        isSubscribed = isSubscribed,
                        compact = false,
                        onClick = { viewModel.onVideoCardClick(video) },
                        onMoreClick = { viewModel.openVideoSheet(video) },
                        onToggleSave = { viewModel.toggleSaved(video) },
                        onToggleSubscribe = {
                          viewModel.toggleSubscription(video.channelId, video.channelName)
                        },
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
  }

  // Video Quality + Subscribe + SponsorBlock Preview Sheet
  uiState.selectedVideo?.let { selected ->
    val isSub = selected.channelId.isNotBlank() && subscriptions.any { it.channelId == selected.channelId }
    ModalBottomSheet(
      onDismissRequest = viewModel::closeVideoSheet,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = selected.title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = selected.channelName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
          if (selected.channelId.isNotBlank()) {
            FilterChip(
              selected = isSub,
              onClick = { viewModel.toggleSubscription(selected.channelId, selected.channelName) },
              label = { Text(if (isSub) "Subscribed" else "Subscribe") },
            )
          }
        }

        if (uiState.sponsorSegments.isNotEmpty()) {
          Text(
            text = "SponsorBlock: ${uiState.sponsorSegments.size} segment(s) will be skipped",
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFF00C853),
          )
        }

        when {
          uiState.isResolvingStream -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
              Text(stringResource(R.string.youtube_resolving_stream))
            }
          }
          uiState.resolveError != null -> {
            Text(
              text = uiState.resolveError.orEmpty(),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
            )
            Button(
              onClick = { viewModel.openVideoSheet(selected) },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(stringResource(R.string.youtube_retry))
            }
          }
          uiState.resolvedStream != null -> {
            val stream = uiState.resolvedStream!!
            val autoOption = remember(stream) { viewModel.resolveAutoQualityOption(stream.qualities) }
            if (autoOption != null) {
              Button(
                onClick = {
                  viewModel.closeVideoSheet()
                  viewModel.launchPlayback(stream.video, autoOption)
                },
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text("Play Auto (${autoOption.label})")
              }
            }
            Text(
              text = stringResource(R.string.youtube_choose_quality),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              stream.qualities.forEach { option ->
                OutlinedButton(
                  onClick = {
                    viewModel.closeVideoSheet()
                    viewModel.launchPlayback(stream.video, option)
                  },
                ) {
                  Text(option.label)
                }
              }
            }
          }
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }

  // Isolated In-Tab YouTube, Subscriptions Import/Export & SponsorBlock Options Sheet
  if (uiState.showSettingsSheet) {
    ModalBottomSheet(
      onDismissRequest = viewModel::closeSettingsSheet,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = stringResource(R.string.youtube_options_title),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
        )

        YouTubeToggleRow(
          title = "Enable SponsorBlock",
          subtitle = "Detect sponsors, self-promos, intros & interaction reminders",
          checked = config.sponsorBlockEnabled,
          onCheckedChange = { enabled -> viewModel.updateConfig { it.copy(sponsorBlockEnabled = enabled) } },
        )
        YouTubeToggleRow(
          title = "Auto-skip SponsorBlock segments",
          subtitle = "Turn off to show a manual Skip button instead",
          checked = config.sponsorBlockAutoSkip,
          enabled = config.sponsorBlockEnabled,
          onCheckedChange = { auto -> viewModel.updateConfig { it.copy(sponsorBlockAutoSkip = auto) } },
        )
        YouTubeToggleRow(
          title = "Skip Sponsors",
          checked = config.skipSponsor,
          enabled = config.sponsorBlockEnabled,
          onCheckedChange = { v -> viewModel.updateConfig { it.copy(skipSponsor = v) } },
        )
        YouTubeToggleRow(
          title = "Skip Self-Promotion & Reminders",
          checked = config.skipSelfPromo && config.skipInteraction,
          enabled = config.sponsorBlockEnabled,
          onCheckedChange = { v -> viewModel.updateConfig { it.copy(skipSelfPromo = v, skipInteraction = v) } },
        )
        YouTubeToggleRow(
          title = "Skip Intros / Outros / Off-Topic Music",
          checked = config.skipIntroOutro && config.skipNonMusic,
          enabled = config.sponsorBlockEnabled,
          onCheckedChange = { v -> viewModel.updateConfig { it.copy(skipIntroOutro = v, skipNonMusic = v) } },
        )

        Text(
          text = "View Layout",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          YouTubeViewMode.entries.forEach { mode ->
            FilterChip(
              selected = config.viewMode == mode,
              onClick = { viewModel.updateConfig { it.copy(viewMode = mode) } },
              label = { Text(mode.title) },
            )
          }
        }

        Text(
          text = "Preferred Video Quality",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          val qualityOptions =
            listOf(
              -1 to "Auto",
              2160 to "4K",
              1440 to "1440p",
              1080 to "1080p",
              720 to "720p",
              480 to "480p",
              360 to "360p",
              0 to "Audio Only",
            )
          qualityOptions.forEach { (height, label) ->
            FilterChip(
              selected = config.preferredQualityHeight == height,
              onClick = { viewModel.updateConfig { it.copy(preferredQualityHeight = height) } },
              label = { Text(label) },
            )
          }
        }
        YouTubeToggleRow(
          title = "Always ask quality before playing",
          subtitle = "Opens quality selector instead of auto-playing on tap",
          checked = config.askQualityOnPlay,
          onCheckedChange = { ask -> viewModel.updateConfig { it.copy(askQualityOnPlay = ask) } },
        )

        Text(
          text = "Subscriptions (${subscriptions.size})",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = {
              viewModel.closeSettingsSheet()
              importLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
            },
            modifier = Modifier.weight(1f),
          ) {
            Icon(imageVector = Icons.RoundedFilled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.youtube_import_subs))
          }
          OutlinedButton(
            onClick = {
              viewModel.closeSettingsSheet()
              exportLauncher.launch("horizon_youtube_subscriptions.json")
            },
            enabled = subscriptions.isNotEmpty(),
            modifier = Modifier.weight(1f),
          ) {
            Icon(imageVector = Icons.RoundedFilled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.youtube_export_subs))
          }
        }

        OutlinedButton(
          onClick = {
            viewModel.clearHistory()
            viewModel.closeSettingsSheet()
          },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(imageVector = Icons.RoundedFilled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(stringResource(R.string.youtube_clear_history))
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }
}

@Composable
private fun YouTubeVideoCard(
  video: YouTubeVideoItem,
  isSaved: Boolean,
  isSubscribed: Boolean,
  compact: Boolean = false,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  onToggleSave: () -> Unit,
  onToggleSubscribe: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(if (compact) 14.dp else 18.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f)),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(if (compact) 14.dp else 18.dp)).clickable(onClick = onClick),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
        RemoteImage(
          url = video.thumbnailUrl,
          contentDescription = video.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        if (video.durationText.isNotBlank()) {
          Surface(
            color = if (video.isLive) Color(0xFFE53935) else Color.Black.copy(alpha = 0.78f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
          ) {
            Text(
              text = video.durationText,
              color = Color.White,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            )
          }
        }
      }

      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(start = if (compact) 10.dp else 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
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
        if (!compact && video.channelId.isNotBlank()) {
          IconButton(onClick = onToggleSubscribe) {
            Icon(
              imageVector = Icons.RoundedFilled.Subscriptions,
              contentDescription = if (isSubscribed) "Unsubscribe" else "Subscribe",
              tint = if (isSubscribed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (!compact) {
          IconButton(onClick = onToggleSave) {
            Icon(
              imageVector = Icons.RoundedFilled.Bookmark,
              contentDescription = "Save video",
              tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        IconButton(onClick = onMoreClick) {
          Icon(
            imageVector = Icons.RoundedFilled.Tune,
            contentDescription = "Quality & options",
          )
        }
      }
    }
  }
}

@Composable
private fun YouTubeVideoListRow(
  video: YouTubeVideoItem,
  isSaved: Boolean,
  isSubscribed: Boolean,
  onClick: () -> Unit,
  onMoreClick: () -> Unit,
  onToggleSave: () -> Unit,
  onToggleSubscribe: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f)),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier.width(136.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)),
      ) {
        RemoteImage(
          url = video.thumbnailUrl,
          contentDescription = video.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        if (video.durationText.isNotBlank()) {
          Surface(
            color = if (video.isLive) Color(0xFFE53935) else Color.Black.copy(alpha = 0.78f),
            shape = RoundedCornerShape(4.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
          ) {
            Text(
              text = video.durationText,
              color = Color.White,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
          }
        }
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = video.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = video.channelName,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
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

      Row(verticalAlignment = Alignment.CenterVertically) {
        if (video.channelId.isNotBlank()) {
          IconButton(onClick = onToggleSubscribe) {
            Icon(
              imageVector = Icons.RoundedFilled.Subscriptions,
              contentDescription = if (isSubscribed) "Unsubscribe" else "Subscribe",
              tint = if (isSubscribed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        IconButton(onClick = onToggleSave) {
          Icon(
            imageVector = Icons.RoundedFilled.Bookmark,
            contentDescription = "Save video",
            tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onMoreClick) {
          Icon(
            imageVector = Icons.RoundedFilled.Tune,
            contentDescription = "Quality & options",
          )
        }
      }
    }
  }
}

@Composable
private fun YouTubeToggleRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  subtitle: String? = null,
  enabled: Boolean = true,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(MaterialTheme.shapes.medium)
        .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    IconSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
  }
}
