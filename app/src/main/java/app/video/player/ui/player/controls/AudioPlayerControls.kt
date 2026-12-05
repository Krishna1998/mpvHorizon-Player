/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.ui.player.controls

import app.video.player.ui.player.AudiobookPlayback
import app.video.player.ui.player.InAppMusicSheetState
import app.video.player.ui.player.PlayerSheetDestination
import app.video.player.ui.player.PlayerUpdates
import app.video.player.ui.player.inAppMusicSheetDrag
import app.video.player.ui.player.playerSheetAnchor
import app.video.player.ui.player.swipeDownToMiniPlayer
import app.video.player.ui.player.PlaybackSession
import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import app.video.player.ui.player.controls.components.VolumeSlider
import app.video.player.preferences.VolumeAndBrightnessHudStyle
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.palette.graphics.Palette
import app.video.player.database.repository.PlaylistRepository
import app.video.player.repository.JellyfinRepository
import app.video.player.repository.NavidromeRepository
import app.video.player.domain.media.model.Video
import app.video.player.ui.browser.dialogs.AddToPlaylistDialog
import app.video.player.ui.browser.dialogs.toPlaylistCandidates
import app.video.player.ui.liquidglass.LocalKyantPlayerBackdrop
import app.video.player.ui.liquidglass.outsideShadow
import com.kyant.backdrop.Backdrop
import app.video.player.ui.player.resolveUri
import app.video.player.ui.player.controls.components.MiniAudioVisualizer
import app.video.player.ui.player.controls.components.stableNumericWidth
import app.video.player.ui.player.controls.components.withTabularDigits
import app.video.player.ui.player.controls.components.rememberSmoothedPositionMs
import app.video.player.ui.player.controls.components.AnimatedLyricWord
import app.video.player.ui.player.controls.components.hasRtlDirection
import android.text.format.DateUtils
import app.video.player.ui.player.controls.components.sheets.PlaylistItem
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import app.video.player.ui.utils.ReorderFeedback
import app.video.player.ui.utils.dragElevation
import app.video.player.ui.utils.rememberReorderFeedback
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlinx.coroutines.flow.collect
import kotlin.math.roundToInt
import app.video.player.R
import app.video.player.utils.media.HttpUtils
import app.video.player.preferences.BrowserPreferences
import app.video.player.domain.thumbnail.EmbeddedArtworkResolver
import app.video.player.domain.thumbnail.getArtwork
import app.video.player.domain.thumbnail.isLocalArtworkSource
import app.video.player.ui.player.EmbeddedMotionArtwork
import app.video.player.ui.player.MotionArtworkImage
import app.video.player.ui.player.rememberMotionArtworkDrawable
import app.video.player.presentation.components.RemoteImage
import app.video.player.preferences.AppearancePreferences
import app.video.player.preferences.AudioPreferences
import app.video.player.preferences.LyricsTranslationDisplayMode
import app.video.player.preferences.PlayerPreferences
import app.video.player.preferences.preference.collectAsState
import app.video.player.ui.icons.Icon
import app.video.player.ui.icons.AnimatedIcon
import app.video.player.ui.theme.AppMotion
import app.video.player.ui.theme.appPressFeedback
import app.video.player.ui.icons.Icons
import app.video.player.ui.player.Panels
import app.video.player.ui.player.PlayerActivity
import app.video.player.ui.player.PlayerViewModel
import app.video.player.ui.player.PlaybackPhase
import app.video.player.ui.player.AudioQuality
import app.video.player.ui.player.resolveAudioFormatInfo
import app.video.player.ui.player.RepeatMode
import app.video.player.ui.player.Sheets
import app.video.player.ui.player.controls.components.AbLoopIcon
import app.video.player.ui.player.controls.components.SeekbarWithTimers
import app.video.player.ui.player.controls.components.rememberTvInitialFocusRequester
import app.video.player.ui.player.controls.components.tvFocusHighlight
import app.video.player.ui.player.controls.components.tvInitialFocus
import app.video.player.ui.player.visualizer.AudioFeatures
import app.video.player.ui.player.visualizer.VisualizerPalette
import app.video.player.ui.player.visualizer.resolveWaveformColors
import app.video.player.ui.player.visualizer.rememberAudioVisualizerFeatures
import app.video.player.ui.theme.fontFamilyForText
import app.video.player.ui.utils.isMpvOptionOwnedByConfig
import app.video.player.ui.utils.rememberAppHaptics
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private data class AudioPresentationMetadata(
  val artwork: Bitmap?,
  val artist: String?,
  val motionArtwork: ByteArray? = null,
)

/**
 * One bounded native-metadata pipeline for the current song, swipe previews, and queue rows.
 *
 * Previously each consumer created its own MediaMetadataRetriever (and the current track created a
 * second retriever just for artist fallback), so entering Now Playing could parse the same file
 * several times and hold several native retrievers concurrently. The cache is byte-sized by
 * artwork memory, metadata-only/missing-art entries still consume a small fixed weight, and the
 * mutex intentionally serializes cache misses to cap native decoder/retriever pressure.
 */
private object AudioPresentationMetadataCache {
  private const val MAX_CACHE_KB = 16 * 1024
  private const val METADATA_ONLY_WEIGHT_KB = 64
  @Volatile private var loadMutex = Mutex()
  private var activeRevision = -1L

  fun invalidate(revision: Long) = synchronized(cache) {
    if (activeRevision != revision) {
      activeRevision = revision
      cache.evictAll()
      loadMutex = Mutex()
    }
  }
  private val cache =
    object : LruCache<String, AudioPresentationMetadata>(MAX_CACHE_KB) {
      override fun sizeOf(
        key: String,
        value: AudioPresentationMetadata,
      ): Int =
        maxOf(
          METADATA_ONLY_WEIGHT_KB,
          ((value.artwork?.byteCount ?: 0) + (value.motionArtwork?.size ?: 0)) / 1024,
        )
    }

  private fun cacheKey(
    pathOrUri: String,
    artworkUri: String?,
  ): String = "$pathOrUri\u0000${artworkUri.orEmpty()}"

  fun peek(
    pathOrUri: String,
    artworkUri: String?,
    generator: app.video.player.preferences.ThumbnailGenerator,
    revision: Long,
    title: String? = null,
    artist: String? = null,
  ): AudioPresentationMetadata? {
    val key = "${cacheKey(pathOrUri, artworkUri)}|$title|$artist|$generator|$revision"
    return synchronized(cache) { cache.get(key) }
  }

  suspend fun resolve(
    context: android.content.Context,
    pathOrUri: String,
    artworkUri: String?,
    repository: app.video.player.domain.thumbnail.ThumbnailRepository,
    generator: app.video.player.preferences.ThumbnailGenerator,
    revision: Long,
    title: String? = null,
    artist: String? = null,
  ): AudioPresentationMetadata =
    withContext(Dispatchers.IO) {
      val key = "${cacheKey(pathOrUri, artworkUri)}|$title|$artist|$generator|$revision"
      synchronized(cache) { cache.get(key) }?.let { return@withContext it }

      val browserPrefs = org.koin.java.KoinJavaComponent.get<app.video.player.preferences.BrowserPreferences>(
        app.video.player.preferences.BrowserPreferences::class.java,
      )
      val autoFetchOnline = browserPrefs.autoFetchOnlineMusicArtwork.get()

      // 1. Check if online music artwork is already cached in memory or on disk
      if (autoFetchOnline) {
        val cachedOnline = repository.onlineMusicArtworkRepository.getCachedArtworkBitmap(
          pathOrUri = pathOrUri,
          title = title,
          artist = artist,
          widthPx = 960,
          heightPx = 960,
        )
        if (cachedOnline != null) {
          val loaded = AudioPresentationMetadata(artwork = cachedOnline, artist = artist)
          synchronized(cache) { if (activeRevision == revision) cache.put(key, loaded) }
          return@withContext loaded
        }
      }

      // 2. Decode explicit artwork URI if valid
      val nativeArtworkUri = artworkUri?.takeUnless {
        isLocalArtworkSource(pathOrUri) && runCatching { Uri.parse(it).authority == android.provider.MediaStore.AUTHORITY }.getOrDefault(false)
      }
      val explicitArtwork = EmbeddedArtworkResolver.decodeArtworkUri(context, nativeArtworkUri)
      if (explicitArtwork != null) {
        val loaded = AudioPresentationMetadata(artwork = explicitArtwork, artist = artist)
        synchronized(cache) { if (activeRevision == revision) cache.put(key, loaded) }
        return@withContext loaded
      }

      // 3. If local audio source and auto-fetch online artwork is enabled, try repository getArtwork (which fetches online)
      if (isLocalArtworkSource(pathOrUri) && autoFetchOnline) {
        val repoArtwork = repository.getArtwork(
          source = pathOrUri,
          artworkUri = artworkUri,
          isAudio = true,
          widthPx = 960,
          heightPx = 960,
          title = title,
          artist = artist,
        )
        if (repoArtwork != null) {
          val loaded = AudioPresentationMetadata(artwork = repoArtwork, artist = artist)
          synchronized(cache) { if (activeRevision == revision) cache.put(key, loaded) }
          return@withContext loaded
        }
      }

      loadMutex.withLock {
        synchronized(cache) { cache.get(key) }?.let { return@withLock it }
        val cleanPath =
          when {
            pathOrUri.startsWith("file://") -> Uri.parse(pathOrUri).path ?: pathOrUri.removePrefix("file://")
            pathOrUri.startsWith("content://") -> {
              val uri = Uri.parse(pathOrUri)
              uri.resolveUri(context, allowFdFallback = false)
            }
            else -> pathOrUri
          }
        val isNetworkStream = pathOrUri.startsWith("http://", ignoreCase = true) || pathOrUri.startsWith("https://", ignoreCase = true)
        val retriever = if (!isNetworkStream) MediaMetadataRetriever() else null
        val loaded =
          try {
            if (retriever != null) {
              if (cleanPath != null && java.io.File(cleanPath).canRead()) {
                retriever.setDataSource(cleanPath)
              } else if (pathOrUri.startsWith("content://")) {
                val uri = Uri.parse(pathOrUri)
                try {
                  context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    retriever.setDataSource(pfd.fileDescriptor)
                  }
                } catch (_: Exception) {
                  retriever.setDataSource(context, uri)
                }
              } else {
                retriever.setDataSource(context, Uri.parse(pathOrUri))
              }
            }

            val extractedArtist = retriever?.let {
              it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
                ?: it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
            } ?: artist

            val extractedTitle = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: title

            val replaceEmbedded = repository.browserPreferences.replaceEmbeddedWithOnlineMusicArtwork.get()
            val pictureBytes = retriever?.embeddedPicture
            val embeddedArtwork = explicitArtwork ?: retriever?.let {
              EmbeddedArtworkResolver.decodeEmbeddedArtwork(cleanPath ?: pathOrUri, it, pictureBytes)
            } ?: (cleanPath?.let { EmbeddedArtworkResolver.decodeSidecar(it) })

            var finalArtwork: Bitmap? = null
            if (replaceEmbedded && autoFetchOnline) {
              finalArtwork = repository.onlineMusicArtworkRepository.getCachedArtworkBitmap(
                pathOrUri = pathOrUri,
                title = extractedTitle,
                artist = extractedArtist,
                widthPx = 960,
                heightPx = 960,
              ) ?: repository.onlineMusicArtworkRepository.getOrFetchArtworkForTrack(
                pathOrUri = pathOrUri,
                title = extractedTitle,
                artist = extractedArtist,
                widthPx = 960,
                heightPx = 960,
                timeoutMs = 3000L,
              ) ?: embeddedArtwork
            } else {
              finalArtwork = embeddedArtwork ?: if (autoFetchOnline) {
                repository.onlineMusicArtworkRepository.getCachedArtworkBitmap(
                  pathOrUri = pathOrUri,
                  title = extractedTitle,
                  artist = extractedArtist,
                  widthPx = 960,
                  heightPx = 960,
                ) ?: repository.onlineMusicArtworkRepository.getOrFetchArtworkForTrack(
                  pathOrUri = pathOrUri,
                  title = extractedTitle,
                  artist = extractedArtist,
                  widthPx = 960,
                  heightPx = 960,
                  timeoutMs = 3000L,
                )
              } else null
            }

            AudioPresentationMetadata(
              artwork = finalArtwork,
              artist = extractedArtist,
              motionArtwork = EmbeddedMotionArtwork.animatedBytes(pictureBytes),
            )
          } catch (_: Exception) {
            val fallbackArtwork = explicitArtwork ?: if (cleanPath != null && !isNetworkStream) {
              EmbeddedArtworkResolver.decodeSidecar(cleanPath)
            } else null
            AudioPresentationMetadata(artwork = fallbackArtwork, artist = artist)
          } finally {
            runCatching { retriever?.release() }
          }

        synchronized(cache) { if (activeRevision == revision) cache.put(key, loaded) }
        loaded
      }
    }
}

@Composable
private fun rememberAudioPresentationMetadata(
  pathOrUri: String?,
  artworkUri: String? = null,
  title: String? = null,
  artist: String? = null,
): AudioPresentationMetadata? {
  val context = LocalContext.current
  val repository = koinInject<app.video.player.domain.thumbnail.ThumbnailRepository>()
  val revision by repository.cacheRevision.collectAsState()
  val generator by koinInject<BrowserPreferences>().thumbnailGenerator.collectAsState()
  AudioPresentationMetadataCache.invalidate(revision)
  var metadata by remember(pathOrUri, artworkUri, title, artist, generator, revision) {
    mutableStateOf(
      if (pathOrUri.isNullOrBlank()) null
      else AudioPresentationMetadataCache.peek(pathOrUri, artworkUri, generator, revision, title, artist),
    )
  }
  LaunchedEffect(pathOrUri, artworkUri, title, artist, generator, revision) {
    metadata = if (pathOrUri.isNullOrBlank()) null else {
      AudioPresentationMetadataCache.resolve(
        context = context,
        pathOrUri = pathOrUri,
        artworkUri = artworkUri,
        repository = repository,
        generator = generator,
        revision = revision,
        title = title,
        artist = artist,
      )
    }
  }

  // Reactive listener: when background online artwork finishes fetching for this track, refresh instantly
  LaunchedEffect(pathOrUri, title, artist) {
    if (!pathOrUri.isNullOrBlank()) {
      repository.thumbnailReadyKeys.collect {
        val updated = AudioPresentationMetadataCache.resolve(
          context = context,
          pathOrUri = pathOrUri,
          artworkUri = artworkUri,
          repository = repository,
          generator = generator,
          revision = revision,
          title = title,
          artist = artist,
        )
        if (updated.artwork != null) {
          metadata = updated
        }
      }
    }
  }

  return metadata
}

@Composable
internal fun rememberAudioAlbumArt(
  pathOrUri: String?,
  artworkUri: String? = null,
  title: String? = null,
  artist: String? = null,
): Bitmap? = rememberAudioPresentationMetadata(pathOrUri, artworkUri, title, artist)?.artwork

private fun contrastingVisualizerTone(
  colorArgb: Int,
  backgrounds: List<Int>,
): Int {
  val hsl = FloatArray(3)
  ColorUtils.colorToHSL(colorArgb, hsl)
  if (hsl[1] >= 0.12f) hsl[1] = hsl[1].coerceIn(0.45f, 0.85f)
  val originalLightness = hsl[2].coerceIn(0.18f, 0.82f)
  val candidates =
    (0..32).map { step ->
      val lightness = 0.18f + step * 0.02f
      hsl[2] = lightness
      val color = ColorUtils.HSLToColor(hsl)
      val contrast =
        backgrounds.minOf { background ->
          ColorUtils.calculateContrast(
            ColorUtils.compositeColors(ColorUtils.setAlphaComponent(color, 220), background),
            background,
          )
        }
      Triple(color, contrast, abs(lightness - originalLightness))
    }
  return candidates.filter { it.second >= 3.0 }.minByOrNull { it.third }?.first
    ?: candidates.maxBy { it.second }.first
}

private fun VisualizerPalette.withThemeContrast(backgrounds: List<Int>): VisualizerPalette =
  copy(
    primary = contrastingVisualizerTone(primary, backgrounds),
    secondary = contrastingVisualizerTone(secondary, backgrounds),
    tertiary = contrastingVisualizerTone(tertiary, backgrounds),
  )

private fun artworkVisualizerPalette(
  bitmap: Bitmap,
  materialPalette: VisualizerPalette,
): VisualizerPalette {
  val extracted = Palette.from(bitmap).resizeBitmapArea(128 * 128).maximumColorCount(16).clearFilters().generate()
  val maximumPopulation = extracted.swatches.maxOfOrNull { it.population }?.coerceAtLeast(1) ?: 1
  val rankedSwatches =
    extracted.swatches
      .filter { it.hsl[1] >= 0.18f && it.hsl[2] in 0.12f..0.88f }
      .ifEmpty { extracted.swatches.filter { it.hsl[2] in 0.08f..0.92f }.ifEmpty { extracted.swatches } }
      .sortedByDescending { swatch ->
        val population = swatch.population.toFloat() / maximumPopulation
        val centeredLightness = 1f - abs(swatch.hsl[2] - 0.52f)
        swatch.hsl[1] * 0.58f + population * 0.27f + centeredLightness * 0.15f
      }
  val accents = mutableListOf<Palette.Swatch>()
  for (swatch in rankedSwatches) {
    val similar =
      accents.any { existing ->
        val hueDistance = abs(existing.hsl[0] - swatch.hsl[0])
        minOf(hueDistance, 360f - hueDistance) < 30f &&
          abs(existing.hsl[1] - swatch.hsl[1]) < 0.25f &&
          abs(existing.hsl[2] - swatch.hsl[2]) < 0.18f
      }
    if (!similar) accents += swatch
    if (accents.size == 3) break
  }
  val primary = accents.firstOrNull()?.rgb ?: materialPalette.primary
  val secondary = accents.getOrNull(1)?.rgb ?: primary
  return materialPalette.copy(
    primary = primary,
    secondary = secondary,
    tertiary = accents.getOrNull(2)?.rgb ?: secondary,
  )
}

@Composable
private fun Modifier.audioPlaybackGestures(viewModel: PlayerViewModel, onTap: () -> Unit, onHold: () -> Unit = {}): Modifier {
  val tap by rememberUpdatedState(onTap)
  val hold by rememberUpdatedState(onHold)
  return this
    .semantics {
      onClick { tap(); true }
      onLongClick { hold(); true }
    }
    .pointerInput(viewModel) {
      detectTapGestures(
        onTap = { tap() },
        onLongPress = { hold() },
        onDoubleTap = { position ->
          when {
            position.x < size.width / 3f -> viewModel.handleLeftTap()
            position.x > size.width * 2f / 3f -> viewModel.handleRightTap()
            else -> viewModel.handleCenterTap()
          }
        },
      )
    }
}

/** One capture owner feeds the main visualizer and seekbar ribbon. */
@Composable
private fun AudioSpectrumCaptureEffect(
  enabled: Boolean,
  requestPermission: Boolean,
  features: AudioFeatures,
) {
  // RECORD_AUDIO permission is removed; live audio capture is disabled.
}

@Composable
private fun CoverArtCardImage(
  bitmap: Bitmap?,
  artworkUrl: String? = null,
  contentScale: ContentScale = ContentScale.Crop,
  motionArtwork: ByteArray? = null,
  isPlaying: Boolean = false,
) {
  val context = LocalContext.current
  val client = org.koin.compose.koinInject<okhttp3.OkHttpClient>()
  var remoteBitmap by remember(artworkUrl) {
    mutableStateOf<Bitmap?>(
      artworkUrl?.let { app.video.player.presentation.components.RemoteImageLoader.getFromMemory(it) }
    )
  }

  LaunchedEffect(artworkUrl) {
    if (artworkUrl.isNullOrBlank() || (!artworkUrl.startsWith("http://", ignoreCase = true) && !artworkUrl.startsWith("https://", ignoreCase = true))) {
      remoteBitmap = null
      return@LaunchedEffect
    }
    if (remoteBitmap == null) {
      remoteBitmap = withContext(Dispatchers.IO) {
        app.video.player.presentation.components.RemoteImageLoader.load(context, client, artworkUrl)
          ?: app.video.player.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUrl)
      }
    }
  }

  val finalBitmap = bitmap ?: remoteBitmap
  val imageBitmap = remember(finalBitmap) { finalBitmap?.asImageBitmap() }
  val animatedDrawable = rememberMotionArtworkDrawable(motionArtwork)
  val reduceMotion = AppMotion.playerReducedMotion()

  Box(Modifier.fillMaxSize()) {
    if (animatedDrawable != null) {
      MotionArtworkImage(
        drawable = animatedDrawable,
        isPlaying = isPlaying,
        fit = contentScale == ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Crossfade(
        targetState = imageBitmap,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220, easing = FastOutSlowInEasing),
        label = "coverArtDecodeFade",
        modifier = Modifier.fillMaxSize(),
      ) { targetImg ->
        if (targetImg != null) {
          Image(
            bitmap = targetImg,
            contentDescription = null,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Audiotrack,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(64.dp),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerControls(
  viewModel: PlayerViewModel,
  mediaTitle: String?,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  modifier: Modifier = Modifier,
  sheetBackdrop: Backdrop? = null,
  inAppSheet: InAppMusicSheetState? = null,
) {
  // The queue can move on while the app is in the background; catch the lyrics up on return.
  val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
  androidx.compose.runtime.DisposableEffect(lifecycleOwner, viewModel) {
    val observer =
      androidx.lifecycle.LifecycleEventObserver { _, event ->
        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) viewModel.syncLyricsWithPlayback()
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  val speedConfigOwned = isMpvOptionOwnedByConfig("speed")
  val audioFiltersConfigOwned = isMpvOptionOwnedByConfig("af")
  val paused by PlaybackSession.propBoolean["pause"].collectAsState()
  val duration by PlaybackSession.propInt["duration"].collectAsState()
  val audioCodecName by PlaybackSession.propString["audio-codec-name"].collectAsState()
  val audioSampleRate by PlaybackSession.propInt["audio-params/samplerate"].collectAsState()
  val preciseDuration by viewModel.preciseDuration.collectAsState()
  val playbackState by PlaybackSession.state.collectAsStateWithLifecycle()
  val queueState by PlaybackSession.queue.collectAsStateWithLifecycle()
  val currentItem = playbackState.currentItem ?: queueState.currentItem
  val activeBook by app.video.player.ui.player.AudiobookPlayback.book.collectAsStateWithLifecycle()
  val audiobook = activeBook?.takeIf { it.book.id == currentItem?.audiobook?.bookId }
  val isAudiobook = currentItem?.audiobook != null
  val sleepTimerRemaining by viewModel.remainingTime.collectAsStateWithLifecycle()
  val audiobookTimer by app.video.player.ui.player.AudiobookPlayback.timer.collectAsStateWithLifecycle()
  val activeSleepTimerSeconds = if (isAudiobook) (audiobookTimer?.remainingSeconds ?: 0) else sleepTimerRemaining
  val filePosition = viewModel.precisePosition.collectAsStateWithLifecycle()
  val playlistItems by viewModel.playlistItems.collectAsState()
  val isAudioOnly by viewModel.isAudioOnly.collectAsState()
  val canSwitchToVideo by viewModel.canSwitchToVideo.collectAsState()
  val filteredPlaylist =
    remember(playlistItems, isAudioOnly) {
      if (isAudioOnly) playlistItems else playlistItems.filter { it.isAudio }
    }

  var showInPlaceLyrics by rememberSaveable { mutableStateOf(false) }
  var wasLyricsActiveBeforeLandscape by rememberSaveable { mutableStateOf(false) }
  var tabletDualPaneTab by rememberSaveable { mutableIntStateOf(0) }
  var isLyricsFullscreen by remember { mutableStateOf(false) }
  var lastUserInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }

  val resetInactivityTimer = {
    lastUserInteractionTime = System.currentTimeMillis()
    if (isLyricsFullscreen) {
      isLyricsFullscreen = false
    }
  }

  BackHandler(enabled = isLyricsFullscreen || showInPlaceLyrics) {
    if (isLyricsFullscreen) {
      resetInactivityTimer()
    } else if (showInPlaceLyrics) {
      showInPlaceLyrics = false
    }
  }

  val currentPath by PlaybackSession.propString["path"].collectAsState()
  val currentStreamFilename by PlaybackSession.propString["stream-open-filename"].collectAsState()
  val mediaPath = currentPath?.takeIf { it.isNotBlank() } ?: currentStreamFilename
  val youtubeDownloadController = rememberYouTubePlayerDownloadController()
  val currentMediaSource =
    currentItem?.originalUri?.takeIf { it.isNotBlank() }
      ?: currentItem?.playableUri?.takeIf { it.isNotBlank() }
      ?: mediaPath

  val playbackSpeed by PlaybackSession.propFloat["speed"].collectAsState()

  // Use the active decoder's metadata; the indicator must never start an artwork/file probe.
  val audioCodec by PlaybackSession.propString["current-tracks/audio/codec"].collectAsState()
  val audioCodecProfile by PlaybackSession.propString["current-tracks/audio/codec-profile"].collectAsState()
  val sampleRate by PlaybackSession.propInt["audio-params/samplerate"].collectAsState()
  val bitsPerSample by PlaybackSession.propString["metadata/by-key/BITS_PER_SAMPLE"].collectAsState()
  val bitsPerSampleAlt by PlaybackSession.propString["metadata/by-key/bits_per_sample"].collectAsState()
  val audioTracks by viewModel.audioTracks.collectAsStateWithLifecycle()
  val selectedAudioTrack = audioTracks.firstOrNull { it.isSelected }
  val audioFormatInfo = remember(
    playbackState.generation, playbackState.phase, audioCodec, audioCodecProfile,
    sampleRate, bitsPerSample, bitsPerSampleAlt, selectedAudioTrack, audioTracks.size,
  ) {
    if (playbackState.phase != PlaybackPhase.READY && playbackState.phase != PlaybackPhase.BACKGROUND) {
      null
    } else {
      resolveAudioFormatInfo(
        codec = audioCodec?.takeIf(String::isNotBlank) ?: selectedAudioTrack?.codec,
        profile = audioCodecProfile?.takeIf(String::isNotBlank) ?: selectedAudioTrack?.codecProfile,
        sampleRate = selectedAudioTrack?.demuxSampleRate?.toInt()?.takeIf { it > 0 } ?: sampleRate,
        bitsPerSample = if (audioTracks.size <= 1) bitsPerSample?.takeIf(String::isNotBlank) ?: bitsPerSampleAlt else null,
        bitrate = selectedAudioTrack?.effectiveBitrate,
        trackMetadata = selectedAudioTrack?.metadata,
      )
    }
  }
  val qualityLabel = stringResource(
    when (audioFormatInfo?.quality ?: AudioQuality.Unknown) {
      AudioQuality.HiRes -> R.string.audio_quality_hi_res
      AudioQuality.Lossless -> R.string.audio_quality_lossless
      AudioQuality.Lossy -> R.string.audio_quality_lossy
      AudioQuality.Dsd -> R.string.audio_quality_dsd
      AudioQuality.Unknown -> R.string.audio_quality_audio
    },
  )
  var showAudioFormatDetails by remember(currentItem?.stableId, mediaPath, selectedAudioTrack?.id) { mutableStateOf(false) }

  val currentArtworkUri =
    audiobook?.book?.coverUri?.takeIf(String::isNotBlank)
      ?: currentItem?.artworkUri?.takeIf { it.isNotBlank() }
      ?: filteredPlaylist.firstOrNull { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }?.tvgLogo?.takeIf { it.isNotBlank() }

  val currentAudioPresentation =
    rememberAudioPresentationMetadata(
      pathOrUri = currentMediaSource?.takeIf { isAudiobook || isLocalArtworkSource(it) } ?: mediaPath?.takeIf { it.isNotBlank() } ?: currentMediaSource,
      artworkUri = currentArtworkUri,
      title = currentItem?.title ?: mediaTitle,
      artist = currentItem?.artist,
    )
  val albumArtBitmap = currentAudioPresentation?.artwork

  fun cleanSongTitle(
    title: String,
    artist: String?,
  ): String {
    val titleWithoutExt = title.stripAudioExtension()
    if (!artist.isNullOrBlank() && artist != "Unknown Artist") {
      val prefixes = listOf("$artist - ", "$artist – ", "$artist — ", "$artist- ", "$artist : ")
      for (prefix in prefixes) {
        if (titleWithoutExt.startsWith(prefix, ignoreCase = true)) {
          return titleWithoutExt.substring(prefix.length).trim()
        }
      }
      val suffixes = listOf(" - $artist", " – $artist", " — $artist", " -$artist")
      for (suffix in suffixes) {
        if (titleWithoutExt.endsWith(suffix, ignoreCase = true)) {
          return titleWithoutExt.substring(0, titleWithoutExt.length - suffix.length).trim()
        }
      }
    }
    return titleWithoutExt
  }

  val isYouTubeSource = HttpUtils.isYouTubeUrl(currentItem?.originalUri)
  val itemTitle = currentItem?.title?.takeIf {
    it.isNotBlank() && (!isYouTubeSource || !HttpUtils.isLikelyJunkTitle(it))
  }
  val controlsTitle = mediaTitle?.takeIf {
    it.isNotBlank() && (!isYouTubeSource || !HttpUtils.isLikelyJunkTitle(it))
  }
  var lastValidTitle by remember(currentItem?.stableId) {
    mutableStateOf(
      itemTitle?.stripAudioExtension()
        ?: controlsTitle?.stripAudioExtension()
        ?: "Audio Track",
    )
  }
  LaunchedEffect(currentItem?.stableId, itemTitle, controlsTitle) {
    val updatedTitle = itemTitle ?: controlsTitle
    if (!updatedTitle.isNullOrBlank()) {
      lastValidTitle = updatedTitle.stripAudioExtension()
    }
  }

  val context = LocalContext.current
  val rawArtist by PlaybackSession.propString["metadata/by-key/Artist"].collectAsState()
  val rawArtistAlt by PlaybackSession.propString["metadata/artist"].collectAsState()
  val rawAlbumArtist by PlaybackSession.propString["metadata/by-key/album_artist"].collectAsState()
  val rawPerformer by PlaybackSession.propString["metadata/by-key/PERFORMER"].collectAsState()
  val retrievedArtist = currentAudioPresentation?.artist

  val displayArtist =
    remember(audiobook?.book?.author, currentItem?.artist, rawArtist, rawArtistAlt, rawAlbumArtist, rawPerformer, retrievedArtist) {
      sequenceOf(audiobook?.book?.author, currentItem?.artist, rawArtist, rawArtistAlt, rawAlbumArtist, rawPerformer, retrievedArtist)
        .filterNotNull()
        .firstOrNull { it.isNotBlank() } ?: "Unknown Artist"
    }

  val audioPreferences = koinInject<AudioPreferences>()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val playerButtonsScale by appearancePreferences.playerButtonsScale.collectAsState()
  val audioButtonScale = playerButtonsScale.coerceIn(0.7f, 1.4f)
  val audioWavySeekbar by audioPreferences.audioWavySeekbar.collectAsState()
  val backgroundPlaybackEnabled by audioPreferences.audioBackgroundPlayback.collectAsState()
  val colorScheme = MaterialTheme.colorScheme
  val currentAppTheme by appearancePreferences.appTheme.collectAsState()
  val (pulsingWave1, pulsingWave2, pulsingWave3) = remember(currentAppTheme, colorScheme) {
    resolveWaveformColors(currentAppTheme, colorScheme)
  }
  val palette =
    remember(colorScheme, pulsingWave1, pulsingWave2, pulsingWave3) {
      VisualizerPalette(
        background = colorScheme.surface.toArgb(),
        primary = pulsingWave3.toArgb(),
        secondary = pulsingWave1.toArgb(),
        tertiary = pulsingWave2.toArgb(),
      )
    }
  val artworkPalette by produceState(
    initialValue = palette,
    key1 = albumArtBitmap,
    key2 = palette,
  ) {
    val artwork = albumArtBitmap
    value = palette
    value =
      if (artwork == null) {
        palette
      } else {
        withContext(Dispatchers.Default) {
          runCatching { artworkVisualizerPalette(artwork, palette) }.getOrDefault(palette)
        }
      }
  }

   val isPlaying = paused == false
   val currentDurSec =
     if (preciseDuration > 0f) {
       preciseDuration
     } else if ((duration ?: 0) > 0) {
       duration!!.toFloat()
     } else {
       currentItem?.durationSeconds?.takeIf { it > 0 }?.toFloat() ?: 0f
     }
   val currentVolumePercent by viewModel.currentVolumePercent.collectAsState()
   val volumeScale = currentVolumePercent / 100f
   val visualizerFeatures = rememberAudioVisualizerFeatures(isPlaying, volumeScale)

  // Hardware buttons, Bluetooth devices and system panels can change STREAM_MUSIC without
  // going through the player's volume callbacks. Keep the visualizer's gain synchronized.
  LaunchedEffect(viewModel, isPlaying) {
    viewModel.syncCurrentVolumeState()
    while (isPlaying && isActive) {
      kotlinx.coroutines.delay(200L)
      viewModel.syncCurrentVolumeState()
    }
  }

  val repeatMode by viewModel.repeatMode.collectAsState()
  val shuffleEnabled by viewModel.shuffleEnabled.collectAsState()
  val playlistModeEnabled = viewModel.hasPlaylistSupport()
  var addToPlaylistDialogOpen by rememberSaveable { mutableStateOf(false) }
  val sheetShown by viewModel.sheetShown.collectAsState()
  val isSheetOpen = sheetShown != Sheets.None || (addToPlaylistDialogOpen && !mediaPath.isNullOrBlank())
  val tvPlayFocusRequester = rememberTvInitialFocusRequester(enabled = !isSheetOpen, requestKey = isSheetOpen)

  AudioSpectrumCaptureEffect(
    enabled =
      isPlaying &&
        inAppSheet?.isSettledOpen != false &&
        !isSheetOpen &&
        audioWavySeekbar &&
        !isLyricsFullscreen,
    requestPermission = false,
    features = visualizerFeatures,
  )

  val abLoop by viewModel.abLoopState.collectAsState()
  val abLoopA = abLoop.a
  val abLoopB = abLoop.b

  val playerPreferences = koinInject<PlayerPreferences>()
  val actionHaptics = app.video.player.ui.utils.rememberAppHaptics()
  val playlistRepository = koinInject<PlaylistRepository>()
  val jellyfinRepository = koinInject<JellyfinRepository>()
  val jellyfinServers by jellyfinRepository.allServers.collectAsState(initial = emptyList())
  val navidromeRepository = koinInject<NavidromeRepository>()
  val navidromeServers by navidromeRepository.allServers.collectAsState(initial = emptyList())
  val coroutineScope = rememberCoroutineScope()
  val activeTrackPath = mediaPath?.takeIf { it.isNotBlank() } ?: currentMediaSource

  val audioVolumeGesture by audioPreferences.audioVolumeGesture.collectAsState()
  val isVolumeSliderShown by viewModel.isVolumeSliderShown.collectAsState()
  val volumeSliderTimestamp by viewModel.volumeSliderTimestamp.collectAsState()
  val currentMPVVolume by PlaybackSession.propInt["volume"].collectAsState()
  val boostCap by audioPreferences.volumeBoostCap.collectAsState()
  val displayVolumeAsPercentage by playerPreferences.displayVolumeAsPercentage.collectAsState()
  val volumeBoostingCap = audioPreferences.volumeBoostCap.get()
  val volumeHaptics = app.video.player.ui.utils.rememberAdjustmentHaptics(
    0f, 100f + volumeBoostingCap, landmarks = listOf(100f),
  )

  LaunchedEffect(volumeSliderTimestamp) {
    if (isVolumeSliderShown && volumeSliderTimestamp > 0) {
      kotlinx.coroutines.delay(1200L)
      viewModel.isVolumeSliderShown.value = false
    }
  }

  val jellyfinInfo = remember(activeTrackPath, mediaPath) {
    val path = mediaPath?.takeIf { it.isNotBlank() } ?: activeTrackPath
    if (path.isNullOrBlank()) null
    else {
      val uri = runCatching { Uri.parse(path) }.getOrNull()
      if (uri == null) null
      else {
        val pathSegments = uri.pathSegments
        val mediaIndex = pathSegments.indexOfFirst {
          it.equals("Videos", ignoreCase = true) ||
            it.equals("Audio", ignoreCase = true) ||
            it.equals("Items", ignoreCase = true)
        }
        if (mediaIndex != -1 && mediaIndex + 1 < pathSegments.size) {
          val itemId = pathSegments[mediaIndex + 1]
          val apiKey = uri.getQueryParameter("api_key") ?: uri.getQueryParameter("ApiKey")
          val scheme = uri.scheme ?: "http"
          val authority = uri.encodedAuthority
          val subPathSegments = pathSegments.subList(0, mediaIndex)
          val baseUrl = if (authority != null) {
            if (subPathSegments.isEmpty()) "$scheme://$authority"
            else "$scheme://$authority/" + subPathSegments.joinToString("/")
          } else null
          if (itemId.isNotBlank() && baseUrl != null) {
            Triple(baseUrl, itemId, apiKey)
          } else null
        } else null
      }
    }
  }

  val activeJellyfinServer = remember(jellyfinServers, jellyfinInfo) {
    if (jellyfinInfo == null) null
    else {
      jellyfinServers.firstOrNull { s ->
        s.serverUrl.contains(runCatching { Uri.parse(jellyfinInfo.first).host.orEmpty() }.getOrDefault("")) ||
          (!jellyfinInfo.third.isNullOrBlank() && s.accessToken == jellyfinInfo.third)
      } ?: jellyfinServers.firstOrNull()
    }
  }

  var jellyfinFavoriteOverride by remember(activeTrackPath, mediaPath) { mutableStateOf<Boolean?>(null) }

  LaunchedEffect(activeJellyfinServer, jellyfinInfo?.second) {
    val server = activeJellyfinServer
    val itemId = jellyfinInfo?.second
    if (server != null && !itemId.isNullOrBlank()) {
      val item = withContext(Dispatchers.IO) {
        jellyfinRepository.getItem(server, itemId).getOrNull()
      }
      if (item != null) {
        jellyfinFavoriteOverride = item.isFavorite
      }
    }
  }

  val navidromeInfo = remember(activeTrackPath, mediaPath, currentMediaSource) {
    val path = mediaPath?.takeIf { it.isNotBlank() } ?: activeTrackPath ?: currentMediaSource
    if (path.isNullOrBlank()) null
    else {
      val uri = runCatching { Uri.parse(path) }.getOrNull()
      if (uri == null) null
      else {
        if (uri.path?.contains("/rest/stream", ignoreCase = true) == true ||
            uri.path?.contains("stream.view", ignoreCase = true) == true ||
            uri.query?.contains("stream.view", ignoreCase = true) == true) {
          val songId = uri.getQueryParameter("id")
          val username = uri.getQueryParameter("u")
          val scheme = uri.scheme ?: "http"
          val authority = uri.encodedAuthority
          val baseUrl = if (authority != null) "$scheme://$authority" else null
          if (!songId.isNullOrBlank()) {
            Triple(baseUrl, songId, username)
          } else null
        } else null
      }
    }
  }

  val activeNavidromeServer = remember(navidromeServers, navidromeInfo) {
    if (navidromeInfo == null) null
    else {
      navidromeServers.firstOrNull { s ->
        s.serverUrl.contains(runCatching { Uri.parse(navidromeInfo.first.orEmpty()).host.orEmpty() }.getOrDefault("")) ||
          (!navidromeInfo.third.isNullOrBlank() && s.username == navidromeInfo.third)
      } ?: navidromeServers.firstOrNull()
    }
  }

  var navidromeFavoriteOverride by remember(activeTrackPath, mediaPath) { mutableStateOf<Boolean?>(null) }

  LaunchedEffect(activeNavidromeServer, navidromeInfo?.second) {
    val server = activeNavidromeServer
    val songId = navidromeInfo?.second
    if (server != null && !songId.isNullOrBlank()) {
      val song = withContext(Dispatchers.IO) {
        navidromeRepository.getSong(server, songId).getOrNull()
      }
      if (song != null) {
        navidromeFavoriteOverride = song.isFavorite
      }
    }
  }

  val isCurrentTrackFavoriteLocal by remember(activeTrackPath, mediaPath) {
    playlistRepository.observeIsFavorite((mediaPath?.takeIf { it.isNotBlank() } ?: activeTrackPath).orEmpty(), isAudio = true)
  }.collectAsState(initial = false)

  val isCurrentTrackFavorite = jellyfinFavoriteOverride ?: navidromeFavoriteOverride ?: isCurrentTrackFavoriteLocal

  val seekbarStyle by appearancePreferences.audioSeekbarStyle.collectAsState()
  val invertDuration by playerPreferences.invertDuration.collectAsState()
  val showChapterIndicators by playerPreferences.showChapterIndicators.collectAsState()
  val chapters by viewModel.playbackChapters.collectAsState()
  val bookChapterIndex by remember(currentItem?.audiobook, chapters, audiobook?.tracks) {
    derivedStateOf {
      val seconds = currentItem?.audiobook?.let { info -> audiobook?.positionInBook(info.trackId, (filePosition.value * 1000).toLong())?.div(1000f) }
        ?: filePosition.value
      chapters.indexOfLast { it.start <= seconds }
    }
  }
  val seekbarChapters =
    remember(chapters, showChapterIndicators) {
      if (showChapterIndicators) chapters.toImmutableList() else persistentListOf()
    }

  LaunchedEffect(audiobook?.book?.id, audiobook?.tracks) {
    viewModel.refreshPlaylistItems(forceMetadata = !isAudiobook)
  }

  val configuration = LocalConfiguration.current
  val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
  // Orientation-independent, as sw600dp and every other tablet check in the app are: screenWidthDp
  // is the width of the current rotation, so it makes any phone held sideways a tablet.
  val isTablet = configuration.smallestScreenWidthDp >= 600
  val isTabletLandscape = !isPortrait && isTablet
  val isTabletPortrait = isPortrait && isTablet
  val isCompactLandscape = !isPortrait && configuration.screenHeightDp < 480

  LaunchedEffect(isTabletLandscape) {
    if (isTabletLandscape) {
      if (showInPlaceLyrics || wasLyricsActiveBeforeLandscape) {
        tabletDualPaneTab = 1
        wasLyricsActiveBeforeLandscape = true
        showInPlaceLyrics = false
      }
    } else {
      if (wasLyricsActiveBeforeLandscape || tabletDualPaneTab == 1) {
        showInPlaceLyrics = true
        wasLyricsActiveBeforeLandscape = false
      }
    }
  }

  LaunchedEffect(showInPlaceLyrics, isPlaying, isTabletLandscape, lastUserInteractionTime) {
    if (showInPlaceLyrics && !isTabletLandscape && isPlaying) {
      kotlinx.coroutines.delay(5000L)
      isLyricsFullscreen = true
    } else {
      isLyricsFullscreen = false
    }
  }

  val ambientModeEnabled by audioPreferences.audioAmbientMode.collectAsState()
  val immersiveArtworkEnabled by audioPreferences.immersiveArtwork.collectAsState()
  val effectiveAmbientMode = ambientModeEnabled && !immersiveArtworkEnabled
  val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f

  val ambientColors by produceState<Pair<Color, Color>?>(
    initialValue = null,
    key1 = albumArtBitmap,
    key2 = effectiveAmbientMode,
    key3 = isDarkTheme,
  ) {
    if (!effectiveAmbientMode || albumArtBitmap == null) {
      value = null
      return@produceState
    }
    withContext(Dispatchers.Default) {
      runCatching {
        val palette = Palette.from(albumArtBitmap).resizeBitmapArea(128 * 128).maximumColorCount(16).generate()
        val vibrant = palette.getVibrantColor(
          palette.getDominantColor(
            palette.getMutedColor(0)
          )
        )
        val darkVibrant = palette.getDarkVibrantColor(
          palette.getDarkMutedColor(vibrant)
        )
        val lightVibrant = palette.getLightVibrantColor(0)
        val lightMuted = palette.getLightMutedColor(0)

        val primaryColorInt = if (isDarkTheme) {
          if (vibrant != 0) vibrant else darkVibrant
        } else {
          if (lightVibrant != 0) lightVibrant else if (vibrant != 0) vibrant else lightMuted
        }
        val secondaryColorInt = if (isDarkTheme) {
          if (darkVibrant != 0) darkVibrant else vibrant
        } else {
          if (lightMuted != 0) lightMuted else palette.getMutedColor(primaryColorInt)
        }

        if (primaryColorInt == 0 && secondaryColorInt == 0) return@runCatching null

        val topAlpha = if (isDarkTheme) 0.50f else 0.25f
        val bottomAlpha = if (isDarkTheme) 0.30f else 0.15f
        val topColor = Color(if (primaryColorInt != 0) primaryColorInt else secondaryColorInt).copy(alpha = topAlpha)
        val bottomColor = Color(if (secondaryColorInt != 0) secondaryColorInt else primaryColorInt).copy(alpha = bottomAlpha)
        Pair(topColor, bottomColor)
      }.onSuccess { colors ->
        value = colors
      }.onFailure {
        value = null
      }
    }
  }

  val targetTopColor = if (effectiveAmbientMode) (ambientColors?.first ?: Color.Transparent) else Color.Transparent
  val targetBottomColor = if (effectiveAmbientMode) (ambientColors?.second ?: Color.Transparent) else Color.Transparent

  val animatedAmbientTop: Color by animateColorAsState(
    targetValue = targetTopColor,
    animationSpec = tween(durationMillis = 800),
    label = "ambient_top_color",
  )

  val animatedAmbientBottom: Color by animateColorAsState(
    targetValue = targetBottomColor,
    animationSpec = tween(durationMillis = 800),
    label = "ambient_bottom_color",
  )
  val visualizerPalette =
    remember(artworkPalette, targetTopColor, targetBottomColor) {
      val surface = artworkPalette.background
      val topBackdrop =
        ColorUtils.compositeColors(
          targetTopColor.copy(alpha = targetTopColor.alpha * 0.65f).toArgb(),
          ColorUtils.compositeColors(targetTopColor.toArgb(), surface),
        )
      val bottomBackdrop =
        ColorUtils.compositeColors(
          targetBottomColor.copy(alpha = targetBottomColor.alpha * 0.35f).toArgb(),
          ColorUtils.compositeColors(targetBottomColor.toArgb(), surface),
        )
      artworkPalette.withThemeContrast(
        listOf(surface, topBackdrop, bottomBackdrop, ColorUtils.blendARGB(topBackdrop, bottomBackdrop, 0.5f)),
      )
    }
  // In-place lyrics run flush against the screen edges, so the root padding moves onto
  // the header and the footer instead of boxing the lyrics in.
  val flushInPlaceLyrics = showInPlaceLyrics && isPortrait
  val controlsSidePadding = if (flushInPlaceLyrics) 16.dp else 0.dp
  // The header keeps the side and top padding the root gives up while the lyrics are flush.
  val headerContentPadding =
    if (flushInPlaceLyrics) Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp) else Modifier

  val artworkRevision by koinInject<app.video.player.domain.thumbnail.ThumbnailRepository>().cacheRevision.collectAsState()
  var activeCoverOverride by remember(artworkRevision) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(currentItem?.stableId, albumArtBitmap) {
    activeCoverOverride = null
  }
  val activeAmbientBitmap = activeCoverOverride ?: albumArtBitmap
  val ambientImageBitmap = remember(activeAmbientBitmap) { activeAmbientBitmap?.asImageBitmap() }

  Box(
    modifier =
      modifier
        .then(
          if (inAppSheet != null) {
            // The live sheet moves with the finger, so it tracks the drag itself in window space.
            Modifier.inAppMusicSheetDrag(
              state = inAppSheet,
              collapsing = true,
              enabled = !isSheetOpen && !showInPlaceLyrics && !isLyricsFullscreen,
            )
          } else {
            Modifier
              .playerSheetAnchor(
                destination = PlayerSheetDestination.FULL,
                mediaId = currentItem?.stableId,
                backgroundColor = MaterialTheme.colorScheme.surface,
              )
              .swipeDownToMiniPlayer(
                mediaId = currentItem?.stableId,
                enabled = !isSheetOpen && !showInPlaceLyrics && !isLyricsFullscreen,
                onMinimize = viewModel::minimizeToMiniPlayer,
              )
          },
        )
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.surface),
  ) {
    // 1. Full-Screen Ambient Blurred Canvas (Option B: Dual-Layer Ambient Canvas)
    if (immersiveArtworkEnabled && ambientImageBitmap != null) {
      val reduceMotionAmbient = AppMotion.playerReducedMotion()
      Box(modifier = Modifier.fillMaxSize()) {
        Crossfade(
          targetState = ambientImageBitmap,
          animationSpec = tween(durationMillis = if (reduceMotionAmbient) 0 else 420, easing = FastOutSlowInEasing),
          label = "ambientCanvasCrossfade",
          modifier = Modifier.fillMaxSize(),
        ) { targetAmbient ->
          Image(
            bitmap = targetAmbient,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
              Modifier
                .fillMaxSize()
                .graphicsLayer {
                  scaleX = 1.30f
                  scaleY = 1.30f
                  compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                }
                .blur(36.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
          )
        }
        // High-contrast atmospheric scrim: dark tone in dark mode, light frosted tone in light mode
        val scrimBase = if (isDarkTheme) Color.Black else MaterialTheme.colorScheme.surface
        val scrimAlphas = if (isDarkTheme) {
          listOf(0.42f, 0.25f, 0.65f, 0.85f)
        } else {
          listOf(0.55f, 0.40f, 0.82f, 0.94f)
        }
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .background(
                Brush.verticalGradient(
                  colors = scrimAlphas.map { scrimBase.copy(alpha = it) },
                ),
              ),
        )
      }
    }

    // 2. Dynamic Radial Color Mesh (palette-tinted glow)
    if (effectiveAmbientMode && (animatedAmbientTop != Color.Transparent || animatedAmbientBottom != Color.Transparent)) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .drawWithCache {
              val topColor = animatedAmbientTop
              val bottomColor = animatedAmbientBottom
              val radialGradient =
                Brush.radialGradient(
                  colors =
                    listOf(
                      topColor,
                      bottomColor,
                      Color.Transparent,
                    ),
                  center = Offset(size.width * 0.5f, size.height * 0.25f),
                  radius = size.width * 1.3f,
                )
              val linearGradient =
                Brush.verticalGradient(
                  colors =
                    listOf(
                      topColor.copy(alpha = topColor.alpha * 0.50f),
                      bottomColor.copy(alpha = bottomColor.alpha * 0.25f),
                      Color.Transparent,
                    ),
                  startY = 0f,
                  endY = size.height * 0.80f,
                )
              onDrawBehind {
                drawRect(radialGradient)
                drawRect(linearGradient)
              }
            },
      )
    }

    // 3. Foreground Controls and Visualizer Layer
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .windowInsetsPadding(WindowInsets.safeDrawing)
          .padding(horizontal = if (flushInPlaceLyrics) 0.dp else 16.dp)
          .padding(top = if (flushInPlaceLyrics) 0.dp else 6.dp, bottom = 12.dp),
    ) {
    @OptIn(ExperimentalFoundationApi::class)
    val headerBar = @Composable {
      Box(modifier = Modifier.fillMaxWidth()) {
        if (!isTabletLandscape || showInPlaceLyrics || isLyricsFullscreen) {
          ReactiveIconButton(
            onClick = {
              if (isLyricsFullscreen) {
                isLyricsFullscreen = false
              } else if (showInPlaceLyrics) {
                showInPlaceLyrics = false
              } else {
                onBackPress()
              }
            },
            modifier =
              Modifier
                .align(Alignment.CenterStart)
                .audioGlassSurface(
                  shape = CircleShape,
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                  highlightAlpha = 0.28f,
                  elevation = 3.dp,
                )
                .size(42.dp * audioButtonScale),
          ) {
            Icon(
              imageVector = if (showInPlaceLyrics || isLyricsFullscreen) Icons.RoundedFilled.ArrowBack else Icons.RoundedFilled.ExpandMore,
              contentDescription = stringResource(if (showInPlaceLyrics || isLyricsFullscreen) R.string.back else R.string.ui_close),
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size((if (showInPlaceLyrics || isLyricsFullscreen) 24.dp else 28.dp) * audioButtonScale),
            )
          }
        }

        val playlistInfo = viewModel.getPlaylistInfo()
        val trackText = if (isAudiobook && bookChapterIndex >= 0) {
          "${stringResource(R.string.audiobook_chapter_number, bookChapterIndex + 1)} / ${chapters.size}"
        } else if (playlistInfo != null) {
          "Track $playlistInfo"
        } else {
          null
        }

        Column(
          modifier =
            Modifier
              .align(Alignment.Center)
              .audioGlassSurface(
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.42f),
                highlightAlpha = 0.24f,
                elevation = 3.dp,
              )
              .padding(horizontal = 16.dp, vertical = 4.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = stringResource(R.string.ui_now_playing),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDarkTheme) 0.7f else 0.88f),
            letterSpacing = 2.sp,
          )
          if (trackText != null) {
            Text(
              text = trackText,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.combinedClickable(
                onClick = { onOpenSheet(Sheets.Chapters) },
                onLongClick = {
                  if (viewModel.preparePlaybackBookmark()) onOpenSheet(Sheets.BookmarkEditor)
                },
              ),
            )
          }
        }

        Row(
          modifier = Modifier.align(Alignment.CenterEnd),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (canSwitchToVideo) {
            ReactiveIconButton(
              onClick = { viewModel.switchToVideoMode(context = context, inAppSheet = inAppSheet) },
              modifier =
                Modifier
                  .audioGlassSurface(
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                    highlightAlpha = 0.28f,
                    elevation = 3.dp,
                  )
                  .size(42.dp * audioButtonScale),
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Videocam,
                contentDescription = stringResource(R.string.player_switch_to_video),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp * audioButtonScale),
              )
            }
          }
          val codecUpper = audioCodecName?.trim()?.uppercase().orEmpty()
          if (codecUpper.isNotEmpty()) {
            val sampleRate = audioSampleRate ?: 0
            val isLosslessCodec = codecUpper in setOf("FLAC", "ALAC", "WAVPACK", "APE", "DSD") || codecUpper.startsWith("PCM")
            val isSurroundCodec = codecUpper in setOf("AC3", "EAC3", "DTS", "TRUEHD", "MLP")
            val isHiRes = sampleRate >= 88200 || (isLosslessCodec && sampleRate > 48000)
            val badgeRes = when {
              isHiRes -> R.drawable.ic_badge_hires_audio
              isLosslessCodec -> R.drawable.ic_badge_lossless
              isSurroundCodec -> R.drawable.ic_badge_dolby
              else -> R.drawable.ic_badge_audio_format
            }
            val badgeLabel = when {
              isHiRes -> "HI-RES"
              isLosslessCodec -> if (codecUpper.startsWith("PCM")) "LOSSLESS" else codecUpper
              codecUpper == "EAC3" -> "DD+"
              codecUpper == "AC3" -> "DOLBY"
              else -> codecUpper
            }
          }
          ReactiveIconButton(
            onClick = { onOpenSheet(Sheets.AudioProperties) },
            modifier =
              Modifier
                .audioGlassSurface(
                  shape = CircleShape,
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                  highlightAlpha = 0.28f,
                  elevation = 3.dp,
                )
                .size(42.dp * audioButtonScale),
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Info,
              contentDescription = stringResource(R.string.player_sheets_more_title),
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(24.dp * audioButtonScale),
            )
          }
        }
      }
    }


    val animatableOffsetX = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val haptic = rememberAppHaptics()
    val currentTrackAnimationKey =
      currentItem?.queueEntryId?.toString()
        ?: currentItem?.stableId
        ?: mediaPath
        ?: ""
    val queueState by PlaybackSession.queue.collectAsStateWithLifecycle()
    val currentQueueIndex = queueState.currentIndex
    var skipDirection by remember { mutableIntStateOf(1) }
    var prevTrackedIndex by remember { mutableIntStateOf(currentQueueIndex) }
    val lastSwipeCommitUptimeMs = remember { longArrayOf(0L) }
    LaunchedEffect(currentQueueIndex) {
      if (currentQueueIndex >= 0 && prevTrackedIndex >= 0 && currentQueueIndex != prevTrackedIndex) {
        skipDirection = if (currentQueueIndex < prevTrackedIndex) -1 else 1
      }
      prevTrackedIndex = currentQueueIndex
    }

    val nextItem = remember(filteredPlaylist, mediaPath) {
      val idx = filteredPlaylist.indexOfFirst { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }
      if (idx in 0 until filteredPlaylist.lastIndex) filteredPlaylist[idx + 1] else null
    }

    val prevItem = remember(filteredPlaylist, mediaPath) {
      val idx = filteredPlaylist.indexOfFirst { it.isPlaying || it.path == mediaPath || it.uri.toString() == mediaPath }
      if (idx > 0) filteredPlaylist[idx - 1] else null
    }

    val allowAdjacentPreload = inAppSheet == null || inAppSheet.isSettledOpen
    val nextCoverBitmap =
      rememberAudioAlbumArt(
        pathOrUri = if (allowAdjacentPreload) nextItem?.let { it.path.ifBlank { it.uri.toString() } } else null,
        artworkUri = nextItem?.tvgLogo,
        title = nextItem?.title,
        artist = nextItem?.artist,
      )
    val prevCoverBitmap =
      rememberAudioAlbumArt(
        pathOrUri = if (allowAdjacentPreload) prevItem?.let { it.path.ifBlank { it.uri.toString() } } else null,
        artworkUri = prevItem?.tvgLogo,
        title = prevItem?.title,
        artist = prevItem?.artist,
      )
    val swipeNextCoverBitmap by androidx.compose.runtime.rememberUpdatedState(nextCoverBitmap ?: albumArtBitmap)
    val swipePrevCoverBitmap by androidx.compose.runtime.rememberUpdatedState(prevCoverBitmap ?: albumArtBitmap)

    @OptIn(ExperimentalFoundationApi::class)
    val centerVisualizerView = @Composable { visualizerModifier: Modifier ->
      BoxWithConstraints(
        modifier =
          visualizerModifier
            .clipToBounds()
            .then(
              if (showInPlaceLyrics) {
                Modifier
              } else {
                Modifier.audioPlaybackGestures(
                  viewModel,
                  onTap = resetInactivityTimer,
                )
              },
            ),
        contentAlignment = Alignment.Center,
      ) {
        val containerWidthPx = constraints.maxWidth.toFloat()
        val currentOffset = animatableOffsetX.value

        if (showInPlaceLyrics && !isTabletLandscape) {
          app.video.player.ui.player.controls.components.LyricsView(
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize(),
            isLyricsFullscreen = isLyricsFullscreen,
            onTap = resetInactivityTimer,
          )
        } else {
          val isFullBleedPortrait = isPortrait && !isTabletPortrait
          val coverShape =
            if (isFullBleedPortrait) {
              RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
            } else {
              RoundedCornerShape(32.dp)
            }
          val density = LocalDensity.current
          val gap = with(density) { 24.dp.toPx() }
          val stride = containerWidthPx + gap

          Box(
            modifier = Modifier
              .fillMaxHeight()
              .fillMaxWidth(if (isTabletPortrait) 0.56f else 1f)
              .pointerInput(viewModel, mediaPath, containerWidthPx, isAudiobook, audioVolumeGesture) {
                if (containerWidthPx <= 0f) return@pointerInput
                awaitEachGesture {
                  val down = awaitFirstDown(requireUnconsumed = false)
                  val startPosition = down.position

                  var gestureType: String? = null // "horizontal" or "vertical"
                  var startingY = 0f
                  var mpvVolumeStartingY = 0f
                  var originalVolumePercent = viewModel.currentVolumePercent.value
                  var originalMPVVolume = PlaybackSession.propInt["volume"].value ?: 100
                  var lastVolumePercentValue = originalVolumePercent
                  var lastMPVVolumeValue = originalMPVVolume
                  val volumeGestureSens = 0.22f
                  val mpvVolumeGestureSens = 0.15f

                  coroutineScope.launch { animatableOffsetX.snapTo(0f) }

                  while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break

                    val currentPosition = change.position
                    val deltaX = currentPosition.x - startPosition.x
                    val deltaY = currentPosition.y - startPosition.y

                    if (gestureType == null) {
                      val slop = viewConfiguration.touchSlop
                      if (kotlin.math.abs(deltaX) > slop || kotlin.math.abs(deltaY) > slop) {
                        if (kotlin.math.abs(deltaX) >= kotlin.math.abs(deltaY) * 1.2f) {
                          if (!isAudiobook) {
                            gestureType = "horizontal"
                          }
                        } else if (kotlin.math.abs(deltaY) >= kotlin.math.abs(deltaX) * 1.2f) {
                          if (audioVolumeGesture) {
                            gestureType = "vertical"
                            startingY = currentPosition.y
                            mpvVolumeStartingY = 0f
                            originalVolumePercent = viewModel.currentVolumePercent.value
                            originalMPVVolume = PlaybackSession.propInt["volume"].value ?: 100
                            lastVolumePercentValue = originalVolumePercent
                            lastMPVVolumeValue = originalMPVVolume
                          }
                        }
                      }
                    }

                    if (gestureType == "horizontal") {
                      change.consume()
                      coroutineScope.launch {
                        animatableOffsetX.snapTo(deltaX)
                      }
                    } else if (gestureType == "vertical") {
                      change.consume()
                      val amount = currentPosition.y - startPosition.y
                      val currentVP = viewModel.currentVolumePercent.value
                      val currentMPV = PlaybackSession.propInt["volume"].value ?: 100
                      val isIncreasingBoost = volumeBoostingCap > 0 && currentVP == 100 && (currentMPV - 100) < volumeBoostingCap && amount < 0
                      val isDecreasingBoost = volumeBoostingCap > 0 && currentVP == 100 && (currentMPV - 100) in 1..volumeBoostingCap && amount > 0

                      if (isIncreasingBoost || isDecreasingBoost) {
                        if (mpvVolumeStartingY == 0f) {
                          startingY = 0f
                          originalVolumePercent = currentVP
                          mpvVolumeStartingY = currentPosition.y
                        }
                        val newMPVVolume = calculateNewVerticalGestureValue(
                          originalMPVVolume,
                          mpvVolumeStartingY,
                          currentPosition.y,
                          mpvVolumeGestureSens,
                        ).coerceIn(100..volumeBoostingCap + 100)

                        if (newMPVVolume != lastMPVVolumeValue) {
                          viewModel.changeMPVVolumeTo(newMPVVolume)
                          volumeHaptics.move(lastMPVVolumeValue.toFloat(), newMPVVolume.toFloat())
                          lastMPVVolumeValue = newMPVVolume
                        }
                      } else {
                        if (startingY == 0f) {
                          mpvVolumeStartingY = 0f
                          originalMPVVolume = currentMPV
                          startingY = currentPosition.y
                        }
                        val newVolumePercent = calculateNewVerticalGestureValue(
                          originalVolumePercent,
                          startingY,
                          currentPosition.y,
                          volumeGestureSens,
                        ).coerceIn(0, 100)

                        if (newVolumePercent != lastVolumePercentValue) {
                          viewModel.changeVolumePercentTo(newVolumePercent, showSystemUi = false)
                          volumeHaptics.move(lastVolumePercentValue.toFloat(), newVolumePercent.toFloat())
                          lastVolumePercentValue = newVolumePercent
                        }
                      }

                      viewModel.displayVolumeSlider()
                    }
                  }

                  if (gestureType == "horizontal") {
                    val threshold = containerWidthPx * 0.25f
                    val dragVal = animatableOffsetX.value
                    coroutineScope.launch {
                      if (dragVal < -threshold) {
                        haptic.pickup()
                        animatableOffsetX.animateTo(
                          targetValue = -stride,
                          animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                        )
                        activeCoverOverride = swipeNextCoverBitmap
                        skipDirection = 1
                        lastSwipeCommitUptimeMs[0] = android.os.SystemClock.uptimeMillis()
                        animatableOffsetX.snapTo(0f)
                        if (viewModel.hasPlaylistSupport()) {
                          viewModel.playNext()
                        } else {
                          runCatching { PlaybackSession.command("playlist-next") }
                        }
                      } else if (dragVal > threshold) {
                        haptic.pickup()
                        animatableOffsetX.animateTo(
                          targetValue = stride,
                          animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                        )
                        activeCoverOverride = swipePrevCoverBitmap
                        skipDirection = -1
                        lastSwipeCommitUptimeMs[0] = android.os.SystemClock.uptimeMillis()
                        animatableOffsetX.snapTo(0f)
                        if (viewModel.hasPlaylistSupport()) {
                          viewModel.playPrevious()
                        } else {
                          runCatching { PlaybackSession.command("playlist-prev") }
                        }
                      } else {
                        animatableOffsetX.animateTo(
                          targetValue = 0f,
                          animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
                        )
                      }
                    }
                  } else {
                    coroutineScope.launch {
                      animatableOffsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f))
                    }
                  }
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            val cardShadowAlpha = if (isDarkTheme) 0.60f else 0.22f
            val cardBorderBrush = if (isDarkTheme) {
              Brush.verticalGradient(
                listOf(
                  Color.White.copy(alpha = 0.35f),
                  Color.White.copy(alpha = 0.10f),
                  Color.Transparent,
                ),
              )
            } else {
              Brush.verticalGradient(
                listOf(
                  Color.White.copy(alpha = 0.70f),
                  MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                  Color.Transparent,
                ),
              )
            }

            // 1. Previous Cover Art Card (Visible when dragging right -> currentOffset > 0)
            if (currentOffset > 0f) {
              Surface(
                modifier = Modifier
                  .aspectRatio(1f)
                  .offset { IntOffset((-stride + currentOffset).roundToInt(), 0) }
                  .shadow(
                    elevation = 24.dp,
                    shape = coverShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = cardShadowAlpha),
                    spotColor = Color.Black.copy(alpha = cardShadowAlpha),
                  )
                  .clip(coverShape)
                  .border(
                    1.dp,
                    cardBorderBrush,
                    coverShape,
                  ),
                shape = coverShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
              ) {
                CoverArtCardImage(
                  bitmap = prevCoverBitmap,
                  artworkUrl = prevItem?.tvgLogo?.takeIf { it.isNotBlank() && !isLocalArtworkSource(prevItem.path) },
                  contentScale = if (isAudiobook) ContentScale.Fit else ContentScale.Crop,
                )
              }
            }

            // 2. Next Cover Art Card (Visible when dragging left -> currentOffset < 0)
            if (currentOffset < 0f) {
              Surface(
                modifier = Modifier
                  .aspectRatio(1f)
                  .offset { IntOffset((stride + currentOffset).roundToInt(), 0) }
                  .shadow(
                    elevation = 24.dp,
                    shape = coverShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = cardShadowAlpha),
                    spotColor = Color.Black.copy(alpha = cardShadowAlpha),
                  )
                  .clip(coverShape)
                  .border(
                    1.dp,
                    cardBorderBrush,
                    coverShape,
                  ),
                shape = coverShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
              ) {
                CoverArtCardImage(
                  bitmap = nextCoverBitmap,
                  artworkUrl = nextItem?.tvgLogo?.takeIf { it.isNotBlank() && !isLocalArtworkSource(nextItem.path) },
                  contentScale = if (isAudiobook) ContentScale.Fit else ContentScale.Crop,
                )
              }
            }

            // 3. Current Cover Art Card
            val isBorderlessFade = isFullBleedPortrait || !isPortrait
            Surface(
              modifier =
                Modifier
                  .aspectRatio(1f)
                  .offset { IntOffset(currentOffset.roundToInt(), 0) }
                  .then(
                    if (isBorderlessFade) {
                      Modifier
                    } else {
                      Modifier
                        .shadow(
                          elevation = 24.dp,
                          shape = coverShape,
                          clip = false,
                          ambientColor = Color.Black.copy(alpha = cardShadowAlpha),
                          spotColor = Color.Black.copy(alpha = cardShadowAlpha),
                        )
                        .clip(coverShape)
                        .border(
                          1.dp,
                          cardBorderBrush,
                          coverShape,
                        )
                    },
                  ),
              shape = coverShape,
              color = if (isBorderlessFade) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
            ) {
              Box(
                Modifier
                  .fillMaxSize()
                  .then(
                    if (isBorderlessFade) {
                      Modifier
                        .graphicsLayer {
                          compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                          drawContent()
                          drawRect(
                            brush =
                              Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.14f to Color.Black,
                                0.86f to Color.Black,
                                1f to Color.Transparent,
                              ),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                          )
                          drawRect(
                            brush =
                              Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.14f to Color.Black,
                                0.86f to Color.Black,
                                1f to Color.Transparent,
                              ),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                          )
                        }
                    } else {
                      Modifier
                    },
                  ),
              ) {
                val reduceCoverMotion = AppMotion.playerReducedMotion()
                AnimatedContent(
                  targetState =
                    Triple(
                      currentTrackAnimationKey,
                      activeCoverOverride ?: albumArtBitmap,
                      currentArtworkUri?.takeUnless { isLocalArtworkSource(currentMediaSource) },
                    ),
                  contentKey = { it.first },
                  transitionSpec = {
                    val fromSwipe = android.os.SystemClock.uptimeMillis() - lastSwipeCommitUptimeMs[0] < 350L
                    if (fromSwipe || reduceCoverMotion) {
                      EnterTransition.None togetherWith ExitTransition.None
                    } else {
                      val dir = if (skipDirection >= 0) 1 else -1
                      (slideInHorizontally(animationSpec = tween(320, easing = FastOutSlowInEasing)) { w -> (w * 0.28f * dir).roundToInt() } +
                        fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.94f, animationSpec = tween(300, easing = FastOutSlowInEasing)))
                        .togetherWith(
                          slideOutHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { w -> -(w * 0.28f * dir).roundToInt() } +
                            fadeOut(animationSpec = tween(200, easing = FastOutSlowInEasing)) +
                            scaleOut(targetScale = 0.94f, animationSpec = tween(260, easing = FastOutSlowInEasing)),
                        )
                    }
                  },
                  label = "audioCoverTrackTransition",
                  modifier = Modifier.fillMaxSize(),
                ) { (_, targetBitmap, targetUrl) ->
                  CoverArtCardImage(
                    bitmap = targetBitmap,
                    artworkUrl = targetUrl,
                    contentScale = if (isAudiobook) ContentScale.Fit else ContentScale.Crop,
                    isPlaying = isPlaying,
                  )
                }
              }
            }

            // 4. Floating Volume HUD Pill
            val hudStyle by appearancePreferences.volumeAndBrightnessHudStyle.collectAsState()
            androidx.compose.animation.AnimatedVisibility(
              visible = isVolumeSliderShown,
              enter =
                if (hudStyle.isTopHorizontal) {
                  slideInVertically(animationSpec = tween(180), initialOffsetY = { -it }) + fadeIn(tween(150))
                } else {
                  fadeIn(animationSpec = tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(180))
                },
              exit =
                if (hudStyle.isTopHorizontal) {
                  slideOutVertically(animationSpec = tween(180), targetOffsetY = { -it }) + fadeOut(tween(200))
                } else {
                  fadeOut(animationSpec = tween(200)) + scaleOut(targetScale = 0.85f, animationSpec = tween(180))
                },
              modifier =
                if (hudStyle.isTopHorizontal) {
                  Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
                } else {
                  Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 16.dp)
                },
            ) {
              val currentBoost = (currentMPVVolume ?: 100) - 100
              val showBoost = boostCap > 0 || currentBoost > 0
              val effBoostCap = maxOf(boostCap, currentBoost)

              VolumeSlider(
                volume = (currentVolumePercent * viewModel.maxVolume / 100f).roundToInt(),
                volumePercentage = currentVolumePercent,
                mpvVolume = currentMPVVolume ?: 100,
                range = 0..viewModel.maxVolume,
                boostRange = if (showBoost) 0..effBoostCap else null,
                displayAsPercentage = displayVolumeAsPercentage,
              )
            }
          }
        }
      }
    }

    @OptIn(ExperimentalFoundationApi::class)
    val trackMetadataView = @Composable {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        val displayTitle =
          remember(audiobook?.book?.title, lastValidTitle, displayArtist) {
            audiobook?.book?.title ?: cleanSongTitle(lastValidTitle, displayArtist)
          }

        val reduceMetadataMotion = AppMotion.playerReducedMotion()
        AnimatedContent(
          targetState = Triple(currentTrackAnimationKey, displayTitle, displayArtist),
          contentKey = { it.first },
          transitionSpec = {
            if (reduceMetadataMotion) {
              EnterTransition.None togetherWith ExitTransition.None
            } else {
              val dir = if (skipDirection >= 0) 1 else -1
              (slideInHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { w -> (w * 0.14f * dir).roundToInt() } +
                fadeIn(animationSpec = tween(240, easing = FastOutSlowInEasing)))
                .togetherWith(
                  slideOutHorizontally(animationSpec = tween(180, easing = FastOutSlowInEasing)) { w -> -(w * 0.14f * dir).roundToInt() } +
                    fadeOut(animationSpec = tween(160, easing = FastOutSlowInEasing)),
                )
            }
          },
          label = "audioTrackMetadataTransition",
          modifier = Modifier.fillMaxWidth(),
        ) { (_, slotTitle, slotArtist) ->
          Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            // 1. Song Title Only
            Text(
              text = slotTitle,
              style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
              fontFamily = fontFamilyForText(slotTitle),
              color = MaterialTheme.colorScheme.onSurface,
              textAlign = TextAlign.Center,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
            )
            Spacer(modifier = Modifier.height(2.dp))

            // 2. Singer / Artist Name
            Text(
              text = slotArtist,
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
              fontFamily = fontFamilyForText(slotArtist),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
            )
          }
        }
        Spacer(modifier = Modifier.height(2.dp))

        // 3. Track Info | A-B Loop Control
        audiobook?.book?.narrator?.takeIf(String::isNotBlank)?.let { narrator ->
          Text(
            text = "${stringResource(R.string.audiobook_narrator)}: $narrator",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(4.dp))
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (isPortrait && !isAudiobook) {
              ReactiveIconButton(
                onClick = {
                  val act = context as? PlayerActivity
                  if (act != null) {
                    act.toggleAudioBackgroundPlayback()
                  } else {
                    audioPreferences.audioBackgroundPlayback.set(!backgroundPlaybackEnabled)
                  }
                },
                modifier =
                  Modifier
                    .audioGlassSurface(
                      shape = CircleShape,
                      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                      highlightAlpha = 0.28f,
                      elevation = 3.dp,
                    )
                    .size(40.dp * audioButtonScale),
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Headset,
                  contentDescription = stringResource(R.string.btn_label_background_playback),
                  tint = if (backgroundPlaybackEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(20.dp * audioButtonScale),
                )
              }
            }
            AnimatedContent(
              targetState = abLoop.isExpanded,
              transitionSpec = {
                (fadeIn(animationSpec = tween(200)) + expandHorizontally(animationSpec = tween(250)))
                  .togetherWith(fadeOut(animationSpec = tween(200)) + shrinkHorizontally(animationSpec = tween(250)))
              },
              label = "AudioABLoopExpand",
            ) { expanded ->
              if (expanded) {
                Row(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Surface(
                    shape = CircleShape,
                    color =
                      if (abLoopA !=
                        null
                      ) {
                        MaterialTheme.colorScheme.primaryContainer
                      } else {
                        MaterialTheme.colorScheme.surfaceVariant
                      },
                    modifier = Modifier.height(30.dp).clip(CircleShape).clickable(onClick = { viewModel.setLoopA() }),
                  ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                      Text(
                        text = if (abLoopA != null) formatSec(abLoopA.toLong()) else "A",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color =
                          if (abLoopA !=
                            null
                          ) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                          } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                          },
                      )
                    }
                  }
                  Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier =
                      Modifier.size(30.dp).clip(CircleShape).clickable(onClick = {
                        viewModel.clearABLoop()
                        viewModel.toggleABLoopExpanded()
                      }),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        imageVector = Icons.RoundedFilled.Close,
                        contentDescription = "Clear A-B Loop",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                  }
                  Surface(
                    shape = CircleShape,
                    color =
                      if (abLoopB !=
                        null
                      ) {
                        MaterialTheme.colorScheme.primaryContainer
                      } else {
                        MaterialTheme.colorScheme.surfaceVariant
                      },
                    modifier = Modifier.height(30.dp).clip(CircleShape).clickable(onClick = { viewModel.setLoopB() }),
                  ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                      Text(
                        text = if (abLoopB != null) formatSec(abLoopB.toLong()) else "B",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color =
                          if (abLoopB !=
                            null
                          ) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                          } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                          },
                      )
                    }
                  }
                }
              } else {
                Surface(
                  shape = CircleShape,
                  color = Color.Transparent,
                  modifier = Modifier.clip(CircleShape).clickable(onClick = viewModel::toggleABLoopExpanded),
                ) {
                  AbLoopIcon(
                    modifier = Modifier.size(30.dp),
                    tint =
                      if (abLoopA != null ||
                        abLoopB != null
                      ) {
                        MaterialTheme.colorScheme.primary
                      } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                      },
                    isASet = abLoopA != null,
                    isBSet = abLoopB != null,
                  )
                }
              }
            }
            if (currentItem != null || !currentMediaSource.isNullOrBlank() || !mediaPath.isNullOrBlank()) {
              ReactiveIconButton(
                onClick = {
                  actionHaptics.confirm()
                  sharePlaybackItem(
                    context = context,
                    item = currentItem,
                    fallbackUri = currentMediaSource ?: mediaPath,
                    fallbackTitle = displayTitle,
                  )
                },
                modifier =
                  Modifier
                    .audioGlassSurface(
                      shape = CircleShape,
                      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                      highlightAlpha = 0.28f,
                      elevation = 3.dp,
                    )
                    .size(34.dp * audioButtonScale),
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Share,
                  contentDescription = "Share",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp * audioButtonScale),
                )
              }
            }
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (currentItem != null && app.video.player.ui.player.YouTubePlaybackResolver.isYouTubeItem(currentItem)) {
              ReactiveIconButton(
                onClick = {
                  actionHaptics.confirm()
                  youtubeDownloadController.triggerDownload(currentItem)
                },
                modifier =
                  Modifier
                    .audioGlassSurface(
                      shape = CircleShape,
                      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                      highlightAlpha = 0.28f,
                      elevation = 3.dp,
                    )
                    .size(40.dp * audioButtonScale),
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Download,
                  contentDescription = "Download",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(22.dp * audioButtonScale),
                )
              }
            }

            // Favorite Button (right before Add to Playlist)
            ReactiveIconButton(
              onClick = {
                val path = mediaPath?.takeIf { it.isNotBlank() } ?: activeTrackPath ?: return@ReactiveIconButton
                val server = activeJellyfinServer
                val itemId = jellyfinInfo?.second
                val navServer = activeNavidromeServer
                val navSongId = navidromeInfo?.second
                val newFavState = !isCurrentTrackFavorite

                coroutineScope.launch {
                  // Toggle local Room favorite state
                  playlistRepository.toggleFavorite(filePath = path, fileName = displayTitle, isAudio = true)
                  actionHaptics.selection(newFavState)
                  // Toggle Jellyfin server favorite status via API if playing from Jellyfin
                  if (server != null && !itemId.isNullOrBlank()) {
                    jellyfinFavoriteOverride = newFavState
                    withContext(Dispatchers.IO) {
                      jellyfinRepository.toggleFavorite(server = server, itemId = itemId, isFavorite = newFavState)
                    }
                  }
                  // Toggle Navidrome server favorite status via API if playing from Navidrome
                  if (navServer != null && !navSongId.isNullOrBlank()) {
                    navidromeFavoriteOverride = newFavState
                    withContext(Dispatchers.IO) {
                      navidromeRepository.toggleFavorite(server = navServer, songId = navSongId, isFavorite = newFavState)
                    }
                  }
                }
              },
              modifier =
                Modifier
                  .audioGlassSurface(
                    shape = CircleShape,
                    containerColor =
                      if (isCurrentTrackFavorite) {
                        Color(0xFFE91E63).copy(alpha = 0.35f)
                      } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                      },
                    highlightAlpha = if (isCurrentTrackFavorite) 0.40f else 0.28f,
                    elevation = 3.dp,
                  )
                  .size(40.dp * audioButtonScale),
            ) {
              AnimatedIcon(
                imageVector = if (isCurrentTrackFavorite) Icons.RoundedFilled.Favorite else Icons.RoundedFilled.FavoriteBorder,
                contentDescription = stringResource(
                  if (isCurrentTrackFavorite) R.string.generic_remove_from_favorites else R.string.notification_add_to_favorites,
                ),
                tint = if (isCurrentTrackFavorite) Color(0xFFFF4081) else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp * audioButtonScale),
                reduceMotion = AppMotion.playerReducedMotion(),
              )
            }

            ReactiveIconButton(
              onClick = { addToPlaylistDialogOpen = true },
              modifier =
                Modifier
                  .audioGlassSurface(
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                    highlightAlpha = 0.28f,
                    elevation = 3.dp,
                  )
                  .size(40.dp * audioButtonScale),
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.PlaylistAdd,
                contentDescription = stringResource(R.string.ui_add_to_playlist),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp * audioButtonScale),
              )
            }
          }
        }
      }
    }

    val lyricsSourceLineView = @Composable {}

    val currentLyricStripView = @Composable {
      val lyricsState by viewModel.lyricsUiState.collectAsState()
      val translationDisplayMode by audioPreferences.lyricsTranslationDisplayMode.collectAsState()
      val activeLyrics = lyricsState.lyrics
      val syncedLines = activeLyrics?.synced
      val activeIndex = lyricsState.activeLineIndex
      val precisePosition by viewModel.precisePosition.collectAsStateWithLifecycle()
      val paused by PlaybackSession.propBoolean["pause"].collectAsState()
      val playbackSpeed by PlaybackSession.propFloat["speed"].collectAsState()

      val currentPosMs = remember(precisePosition, lyricsState.syncOffsetMs) {
        (precisePosition * 1000).toLong() + lyricsState.syncOffsetMs
      }
      val smoothPositionMs = rememberSmoothedPositionMs(currentPosMs, paused == false, playbackSpeed ?: 1f)

      val currentLine = syncedLines?.getOrNull(activeIndex)
      val hasSyncedLyrics = !syncedLines.isNullOrEmpty()
      val isInstrumentalGap = hasSyncedLyrics && (currentLine == null || currentLine.line.isBlank() || currentLine.line.trim().equals("[instrumental]", ignoreCase = true) || currentLine.line.trim().equals("instrumental", ignoreCase = true))

      val lyricGlassShape = RoundedCornerShape(16.dp)
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier =
          Modifier
            .fillMaxWidth()
            .audioGlassSurface(
              shape = lyricGlassShape,
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.40f),
              highlightAlpha = 0.25f,
              elevation = 3.dp,
            )
            .clickable {
              if (isTabletLandscape) {
                tabletDualPaneTab = 1
              } else {
                showInPlaceLyrics = true
              }
              resetInactivityTimer()
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
      ) {
        Box(
          modifier = Modifier.weight(1f, fill = false),
          contentAlignment = Alignment.CenterStart,
        ) {
          if (lyricsState.isLoading) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Start,
            ) {
              CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
              )
              Spacer(Modifier.width(8.dp))
              val loadingLine =
                app.video.player.ui.player.controls.components.rememberPlaceholderLine(
                  app.video.player.ui.player.controls.components.LyricsPlaceholders.LOADING,
                  app.video.player.ui.player.controls.components.PLACEHOLDER_ROTATE_MS,
                )
              Text(
                text = loadingLine,
                style = MaterialTheme.typography.titleMedium.copy(
                  fontSize = 18.sp,
                  fontWeight = FontWeight.Bold,
                  fontFamily = fontFamilyForText(loadingLine),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
              )
            }
          } else if (hasSyncedLyrics) {
            if (isInstrumentalGap) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Audiotrack,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                // Before the first line it is the intro, which deserves more than a label.
                val gapLabel =
                  if (activeIndex <= 0) {
                    app.video.player.ui.player.controls.components.rememberPlaceholderLine(app.video.player.ui.player.controls.components.LyricsPlaceholders.INTRO)
                  } else {
                    stringResource(R.string.instrumental)
                  }
                Text(
                  text = gapLabel,
                  style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = fontFamilyForText(gapLabel),
                  ),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  textAlign = TextAlign.Start,
                )
              }
            } else {
              val rawTrans = currentLine?.translation?.trim()
              val displayText = if (translationDisplayMode == LyricsTranslationDisplayMode.Replace && !rawTrans.isNullOrBlank()) {
                rawTrans
              } else {
                currentLine?.line?.trim() ?: ""
              }

              AnimatedContent(
                targetState = Triple(currentLine, syncedLines.getOrNull(activeIndex + 1)?.time, displayText),
                transitionSpec = {
                  (fadeIn(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                    slideInVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) { height -> (height * 0.4f).toInt() })
                    .togetherWith(
                      fadeOut(animationSpec = tween(280, easing = FastOutSlowInEasing)) +
                        slideOutVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) { height -> -(height * 0.4f).toInt() },
                    ).using(
                      SizeTransform(clip = false),
                    )
                },
                label = "currentLyricTransition",
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.fillMaxWidth(),
              ) { (line, nextLineTime, text) ->
                val words = if (line != null && text == line.line.trim()) line.words else null
                val scrollState = rememberScrollState()
                val wordWidths = remember(line, text) { mutableStateMapOf<Int, Int>() }
                val lineStartMs = line?.time?.toLong() ?: 0L
                val lineEndMs = nextLineTime?.toLong()?.takeIf { it > lineStartMs } ?: (lineStartMs + 8_000L)
                val wordEndTimes = remember(words, lineStartMs, nextLineTime) {
                  words.orEmpty().mapIndexed { wordIndex, word ->
                    val wordStartMs = word.time.toLong()
                    words?.getOrNull(wordIndex + 1)?.time?.toLong()
                      ?.takeIf { it > wordStartMs }
                      ?: nextLineTime?.toLong()
                        ?.coerceAtMost(lineStartMs + 8_000L)
                        ?.takeIf { it > wordStartMs }
                      ?: (wordStartMs + 600L)
                  }
                }

                LaunchedEffect(line, nextLineTime, text, scrollState) {
                  snapshotFlow {
                    val maxScroll = scrollState.maxValue
                    val viewportWidth = scrollState.viewportSize
                    if (maxScroll <= 0 || maxScroll == Int.MAX_VALUE || viewportWidth <= 0) {
                      0
                    } else {
                      val positionMs = smoothPositionMs.value
                      val highlightPosition = if (!words.isNullOrEmpty()) {
                        val activeWordIndex = words.indexOfLast { it.time.toLong() <= positionMs }
                        if (activeWordIndex < 0 || wordWidths.size != words.size) {
                          0f
                        } else {
                          val wordStartMs = words[activeWordIndex].time.toLong()
                          val wordDurationMs = (wordEndTimes[activeWordIndex] - wordStartMs).coerceAtLeast(1L)
                          val progress = ((positionMs - wordStartMs).toFloat() / wordDurationMs).coerceIn(0f, 1f)
                          val precedingWidth = (0 until activeWordIndex).sumOf { wordWidths[it] ?: 0 }
                          precedingWidth + (wordWidths[activeWordIndex] ?: 0) * progress
                        }
                      } else {
                        val progress = ((positionMs - lineStartMs).toFloat() / (lineEndMs - lineStartMs))
                          .coerceIn(0f, 1f)
                        (maxScroll.toFloat() + viewportWidth) * progress
                      }
                      (highlightPosition - viewportWidth * 0.65f).roundToInt().coerceIn(0, maxScroll)
                    }
                  }.collect { offset ->
                    scrollState.scrollTo(offset)
                  }
                }

                if (!words.isNullOrEmpty()) {
                  val activeColor = MaterialTheme.colorScheme.onSurface
                  val inactiveColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f)
                  val isRtl = text.hasRtlDirection()
                  CompositionLocalProvider(
                    LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                  ) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState, enabled = false),
                      horizontalArrangement = Arrangement.Start,
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      words.forEachIndexed { wordIndex, word ->
                        Box(Modifier.onSizeChanged { wordWidths[wordIndex] = it.width }) {
                          AnimatedLyricWord(
                            word = word,
                            endTimeMs = wordEndTimes[wordIndex],
                            positionMs = smoothPositionMs,
                            activeColor = activeColor,
                            inactiveColor = inactiveColor,
                            fontSize = 19.sp,
                            isRtl = isRtl,
                          )
                        }
                      }
                    }
                  }
                } else {
                  Text(
                    text = text,
                    modifier = Modifier.fillMaxWidth().horizontalScroll(scrollState, enabled = false),
                    style = MaterialTheme.typography.titleMedium.copy(
                      fontSize = 19.sp,
                      fontWeight = FontWeight.ExtraBold,
                      fontFamily = fontFamilyForText(text),
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    textAlign = TextAlign.Start,
                  )
                }
              }
            }
          } else if (!activeLyrics?.plain.isNullOrEmpty()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Start,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Audiotrack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.player_lyrics_title),
                style = MaterialTheme.typography.titleMedium.copy(
                  fontSize = 18.sp,
                  fontWeight = FontWeight.Bold,
                  fontFamily = fontFamilyForText(stringResource(R.string.player_lyrics_title)),
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
              )
            }
          } else {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Start,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Lyrics,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              val emptyLine =
                if (isAudiobook) {
                  stringResource(R.string.audiobook_no_text)
                } else {
                  app.video.player.ui.player.controls.components.rememberPlaceholderLine(app.video.player.ui.player.controls.components.LyricsPlaceholders.EMPTY)
                }
              Text(
                text = emptyLine,
                style = MaterialTheme.typography.titleMedium.copy(
                  fontSize = 18.sp,
                  fontWeight = FontWeight.Normal,
                  fontFamily = fontFamilyForText(emptyLine),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDarkTheme) 0.7f else 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
              )
            }
          }
        }
      }
    }

    val seekbarView = @Composable {
      val position by PlaybackSession.propInt["time-pos"].collectAsStateWithLifecycle()
      val remaining  by PlaybackSession.propFloat["playtime-remaining"].collectAsState()
      val precisePosition by viewModel.precisePosition.collectAsStateWithLifecycle()
      val currentPosSec = if (precisePosition > 0f) precisePosition else position?.toFloat() ?: 0f
      val isPaused = paused ?: false
      val bookOffset = currentItem?.audiobook?.let { audiobook?.positionInBook(it.trackId, 0) }?.div(1000f) ?: 0f
      val timelinePosition = if (audiobook != null) (bookOffset + currentPosSec).coerceIn(0f, audiobook.durationMs / 1000f) else currentPosSec
      val timelineDuration = audiobook?.durationMs?.div(1000f) ?: currentDurSec
      val effectiveRemaining =
        if (audiobook != null) (timelineDuration - timelinePosition).coerceAtLeast(0f) / (playbackSpeed ?: 1f).coerceAtLeast(0.1f)
        else if (timelineDuration > 0f && timelinePosition > 0f) {
          ((timelineDuration - timelinePosition) / (playbackSpeed ?: 1f).coerceAtLeast(0.1f)).coerceAtLeast(0f)
        } else {
          (remaining ?: 0f).takeIf { it > 0f } ?: (currentDurSec - currentPosSec).coerceAtLeast(0f)
        }

      androidx.compose.runtime.key(audiobook?.book?.id ?: currentItem?.stableId) {
      SeekbarWithTimers(
        position = timelinePosition,
        committedPosition = timelinePosition,
        duration = timelineDuration.coerceAtLeast(1f),
        remaining = effectiveRemaining,
        onValueChange = { value -> if (!isAudiobook) viewModel.scrubTo(value) },
        onValueChangeFinished = viewModel::seekAudioTo,
        timersInverted = Pair(false, invertDuration),
        durationTimerOnCLick = { playerPreferences.invertDuration.set(!invertDuration) },
        positionTimerOnClick = {},
        chapters = seekbarChapters,
        skipSegments = persistentListOf(),
        paused = isPaused,
        seekbarStyle = seekbarStyle,
        showWavyVisualizer = audioWavySeekbar,
        waveFeatures = visualizerFeatures.takeIf { audioWavySeekbar },
        wavePalette = visualizerPalette,
        waveSheetOpen = isSheetOpen,
        loopStart = abLoopA?.toFloat()?.plus(bookOffset),
        loopEnd = abLoopB?.toFloat()?.plus(bookOffset),
        isPortrait = true,
        applyHorizontalPadding = false,
        centerContent = {
          audioFormatInfo?.let { format ->
            Surface(
              shape = CircleShape,
              color = Color.Transparent,
              modifier =
                Modifier
                  .audioGlassSurface(
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.50f),
                    highlightAlpha = 0.28f,
                    elevation = 3.dp,
                  )
                  .clickable { onOpenSheet(Sheets.AudioProperties) },
            ) {
              Text(
                text = when {
                  showAudioFormatDetails -> format.details(qualityLabel)
                  format.quality == AudioQuality.Unknown -> format.codecLabel
                  else -> "${format.codecLabel} · $qualityLabel"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.8.sp),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        },
        modifier = Modifier.fillMaxWidth(),
      )
      }
    }

    val playbackControlsRow = @Composable {
      val seekable by PlaybackSession.propBoolean["seekable"].collectAsStateWithLifecycle()
      val canSeek = seekable == true && playbackState.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
      val prevEnabled = if (isAudiobook) bookChapterIndex >= 0 else playlistModeEnabled
      val nextEnabled = if (isAudiobook) bookChapterIndex >= 0 && bookChapterIndex < chapters.lastIndex else playlistModeEnabled
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .then(if (isAudiobook) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val audioButtonScale = playerButtonsScale.coerceIn(0.7f, 1.4f)
        val skipShape = if (!isAudiobook) RoundedCornerShape(18.dp) else CircleShape
        val skipModifier =
          if (!isAudiobook) {
            Modifier
              .width((if (isPortrait) 76.dp else 96.dp) * audioButtonScale)
              .height((if (isPortrait) 58.dp else 56.dp) * audioButtonScale)
          } else {
            Modifier.size(48.dp * audioButtonScale)
          }
        ReactiveIconButton(
          onClick = {
            skipDirection = -1
            if (isAudiobook) viewModel.stepPlaybackChapter(-1) else viewModel.playPrevious()
          },
          enabled = prevEnabled,
          modifier =
            Modifier
              .audioGlassSurface(
                shape = skipShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.35f),
                highlightAlpha = 0.22f,
                elevation = 2.dp,
              )
              .then(skipModifier),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipPrevious,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_previous_chapter) else null,
            tint =
              if (prevEnabled) {
                MaterialTheme.colorScheme.onSurface
              } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
              },
            modifier = Modifier.size((if (isAudiobook) 28.dp else 38.dp) * audioButtonScale),
          )
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = false,
            seconds = 30,
            enabled = canSeek,
            modifier = Modifier.size(48.dp * audioButtonScale),
          ) {
            viewModel.seekBy(-30)
            actionHaptics.confirm()
          }
        }
        val playPillShape = RoundedCornerShape(20.dp)
        ReactiveSurfaceButton(
          onClick = { viewModel.pauseUnpause() },
          shape = playPillShape,
          color = MaterialTheme.colorScheme.primary,
          modifier =
            Modifier
              .tvInitialFocus(tvPlayFocusRequester)
              .outsideShadow(playPillShape, radius = 12.dp, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
              .border(
                1.5.dp,
                Brush.verticalGradient(
                  listOf(
                    Color.White.copy(alpha = 0.50f),
                    Color.White.copy(alpha = 0.15f),
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                  ),
                ),
                playPillShape,
              )
              .width((if (isPortrait) 140.dp else 180.dp) * audioButtonScale)
              .height((if (isPortrait) 64.dp else 56.dp) * audioButtonScale),
          shadowElevation = 0.dp,
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            AnimatedIcon(
              imageVector = if (isPlaying) Icons.RoundedFilled.Pause else Icons.RoundedFilled.PlayArrow,
              contentDescription = stringResource(if (isPlaying) R.string.audiobook_pause else R.string.ui_play),
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size((if (isPortrait) 44.dp else 36.dp) * audioButtonScale),
              reduceMotion = AppMotion.playerReducedMotion(),
            )
          }
        }
        if (isAudiobook) {
          AudioSeekButton(
            forward = true,
            seconds = 30,
            enabled = canSeek,
            modifier = Modifier.size(48.dp * audioButtonScale),
          ) {
            viewModel.seekBy(30)
            actionHaptics.confirm()
          }
        }
        ReactiveIconButton(
          onClick = {
            skipDirection = 1
            if (isAudiobook) viewModel.stepPlaybackChapter(1) else viewModel.playNext()
          },
          enabled = nextEnabled,
          modifier =
            Modifier
              .audioGlassSurface(
                shape = skipShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.35f),
                highlightAlpha = 0.22f,
                elevation = 2.dp,
              )
              .then(skipModifier),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.SkipNext,
            contentDescription = if (isAudiobook) stringResource(R.string.audiobook_next_chapter) else null,
            tint =
              if (nextEnabled) {
                MaterialTheme.colorScheme.onSurface
              } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
              },
            modifier = Modifier.size((if (isAudiobook) 28.dp else 38.dp) * audioButtonScale),
          )
        }
      }
    }

    val playbackModeButtons: @Composable RowScope.() -> Unit = {
      val audioButtonScale = playerButtonsScale.coerceIn(0.7f, 1.4f)
      val chipShape = RoundedCornerShape(14.dp)
      val chipHeight = 44.dp * audioButtonScale
      val chipGlass =
        Modifier
          .weight(1f)
          .height(chipHeight)
          .audioGlassSurface(
            shape = chipShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
            highlightAlpha = 0.35f,
            elevation = 6.dp,
          )
      if (isAudiobook) {
        ReactiveIconButton(onClick = { onOpenSheet(Sheets.AudiobookRewind) }, modifier = chipGlass) {
          Icon(Icons.RoundedFilled.Replay, stringResource(R.string.audiobook_smart_rewind), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      } else {
        ReactiveIconButton(
          onClick = { viewModel.toggleShuffle(); actionHaptics.selection(!shuffleEnabled) },
          enabled = playlistModeEnabled,
          modifier = chipGlass,
        ) {
          AnimatedIcon(if (shuffleEnabled) Icons.RoundedFilled.ShuffleOn else Icons.RoundedFilled.Shuffle, null,
            tint = if (shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            reduceMotion = AppMotion.playerReducedMotion())
        }
        if (isPortrait) {
          ReactiveIconButton(onClick = { viewModel.cycleRepeatMode(); actionHaptics.confirm() }, modifier = chipGlass) {
            AnimatedIcon(when (repeatMode) {
              RepeatMode.OFF -> Icons.RoundedFilled.Repeat
              RepeatMode.ONE -> Icons.RoundedFilled.RepeatOne
              RepeatMode.ALL -> Icons.RoundedFilled.RepeatOn
            }, null, tint = if (repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              reduceMotion = AppMotion.playerReducedMotion())
          }
        } else {
          ReactiveIconButton(
            onClick = {
              val act = context as? PlayerActivity
              if (act != null) {
                act.toggleAudioBackgroundPlayback()
              } else {
                audioPreferences.audioBackgroundPlayback.set(!backgroundPlaybackEnabled)
              }
            },
            modifier = chipGlass,
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Headset,
              contentDescription = stringResource(R.string.btn_label_background_playback),
              tint = if (backgroundPlaybackEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    val bottomActionRow = @Composable {
      val speedButton: @Composable RowScope.() -> Unit = {
        val chipShape = RoundedCornerShape(14.dp)
        Surface(
          shape = chipShape,
          color = Color.Transparent,
          modifier =
            Modifier
              .weight(1f)
              .height(44.dp * audioButtonScale)
              .audioGlassSurface(
                shape = chipShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                highlightAlpha = 0.35f,
                elevation = 6.dp,
              )
              .clip(chipShape)
              .combinedClickable(
                enabled = !speedConfigOwned,
                onClick = {
                  val current = playbackSpeed ?: 1f
                  val nextSpeed =
                    when {
                      current < 0.999f -> 1.00f
                      current < 1.249f -> 1.25f
                      current < 1.499f -> 1.50f
                      current < 1.749f -> 1.75f
                      current < 1.999f -> 2.00f
                      else -> 1.00f
                    }
                  val isAudiobookItem = PlaybackSession.state.value.currentItem?.audiobook != null
                  if (isAudiobookItem) {
                    AudiobookPlayback.setSpeed(nextSpeed)
                  } else {
                    audioPreferences.defaultAudioSpeed.set(nextSpeed)
                    PlaybackSession.setPropertyFloat("speed", nextSpeed)
                  }
                  viewModel.playerUpdate.value = PlayerUpdates.DynamicSpeedControl(nextSpeed)
                },
                onLongClick = { onOpenSheet(Sheets.PlaybackSpeed) },
              ),
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Speed,
              contentDescription = stringResource(R.string.ui_playback_speed),
              tint =
                if (kotlin.math.abs((playbackSpeed ?: 1f) - 1f) > 0.001f) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (speedConfigOwned) 0.38f else 1f)
                },
              modifier = Modifier.size(22.dp * audioButtonScale),
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ReactiveIconButton(
          onClick = { onOpenSheet(Sheets.Equalizer) },
          enabled = !audioFiltersConfigOwned,
          modifier =
            Modifier
              .audioGlassSurface(
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                highlightAlpha = 0.35f,
                elevation = 6.dp,
              )
              .size(48.dp * audioButtonScale),
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
              imageVector = Icons.RoundedFilled.Equalizer,
              contentDescription = "Equalizer",
              tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (audioFiltersConfigOwned) 0.38f else 1f),
              modifier = Modifier.size(24.dp * audioButtonScale),
            )
          }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Box(
          modifier = Modifier.weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            playbackModeButtons()
            speedButton()
            if (!isAudiobook) {
              if (activeSleepTimerSeconds > 0) {
                Surface(
                  onClick = { onOpenSheet(Sheets.SleepTimer) },
                  shape = RoundedCornerShape(14.dp),
                  color = Color.Transparent,
                  modifier =
                    Modifier
                      .height(44.dp * audioButtonScale)
                      .audioGlassSurface(
                        shape = RoundedCornerShape(14.dp),
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.70f),
                        highlightAlpha = 0.35f,
                        elevation = 6.dp,
                      ),
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    modifier = Modifier.padding(horizontal = 10.dp),
                  ) {
                    Icon(
                      imageVector = Icons.RoundedFilled.Timer,
                      contentDescription = "Sleep Timer",
                      tint = MaterialTheme.colorScheme.onPrimaryContainer,
                      modifier = Modifier.size(18.dp * audioButtonScale),
                    )
                    Text(
                      text = DateUtils.formatElapsedTime(activeSleepTimerSeconds.toLong()),
                      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).withTabularDigits(),
                      color = MaterialTheme.colorScheme.onPrimaryContainer,
                      maxLines = 1,
                      softWrap = false,
                    )
                  }
                }
              } else {
                ReactiveIconButton(
                  onClick = { onOpenSheet(Sheets.SleepTimer) },
                  modifier =
                    Modifier
                      .weight(1f)
                      .height(44.dp * audioButtonScale)
                      .audioGlassSurface(
                        shape = RoundedCornerShape(14.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        highlightAlpha = 0.35f,
                        elevation = 6.dp,
                      ),
                ) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Timer,
                    contentDescription = "Sleep Timer",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp * audioButtonScale),
                  )
                }
              }
            }
          }
        }
        if (isPortrait) {
          Spacer(modifier = Modifier.width(12.dp))
          ReactiveIconButton(
            onClick = { onOpenSheet(Sheets.Playlist) },
            modifier =
              Modifier
                .audioGlassSurface(
                  shape = CircleShape,
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                  highlightAlpha = 0.35f,
                  elevation = 6.dp,
                )
                .size(48.dp * audioButtonScale),
          ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
              Icon(
                imageVector = Icons.RoundedFilled.QueueMusic,
                contentDescription = if (isAudiobook) stringResource(R.string.audiobook_chapters) else stringResource(R.string.player_up_next_title),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp * audioButtonScale),
              )
            }
          }
        } else {
          Spacer(modifier = Modifier.width(12.dp))
          ReactiveIconButton(
            onClick = { viewModel.cycleRepeatMode(); actionHaptics.confirm() },
            modifier =
              Modifier
                .audioGlassSurface(
                  shape = CircleShape,
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                  highlightAlpha = 0.35f,
                  elevation = 6.dp,
                )
                .size(48.dp * audioButtonScale),
          ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
              AnimatedIcon(
                when (repeatMode) {
                  RepeatMode.OFF -> Icons.RoundedFilled.Repeat
                  RepeatMode.ONE -> Icons.RoundedFilled.RepeatOne
                  RepeatMode.ALL -> Icons.RoundedFilled.RepeatOn
                },
                contentDescription = null,
                tint = if (repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp * audioButtonScale),
                reduceMotion = AppMotion.playerReducedMotion(),
              )
            }
          }
        }
      }
    }

    if (isPortrait) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .clickable(
            enabled = showInPlaceLyrics,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
          ) { resetInactivityTimer() },
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        androidx.compose.animation.AnimatedVisibility(
          visible = !isLyricsFullscreen,
          enter = fadeIn(animationSpec = tween(300)) +
            androidx.compose.animation.expandVertically(animationSpec = tween(300)),
          exit = fadeOut(animationSpec = tween(300)) +
            androidx.compose.animation.shrinkVertically(animationSpec = tween(300)),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().then(headerContentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            headerBar()
            if (!showInPlaceLyrics) Spacer(modifier = Modifier.height(16.dp))
          }
        }

        centerVisualizerView(Modifier.weight(1f).fillMaxWidth())

        androidx.compose.animation.AnimatedVisibility(
          visible = !isLyricsFullscreen,
          enter = fadeIn(animationSpec = tween(300)) + androidx.compose.animation.expandVertically(animationSpec = tween(300)),
          exit = fadeOut(animationSpec = tween(300)) + androidx.compose.animation.shrinkVertically(animationSpec = tween(300)),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = controlsSidePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Spacer(modifier = Modifier.height(4.dp))
            trackMetadataView()
            if (!showInPlaceLyrics) {
              Spacer(modifier = Modifier.height(6.dp))
              currentLyricStripView()
              Spacer(modifier = Modifier.height(4.dp))
            } else {
              Spacer(modifier = Modifier.height(6.dp))
              lyricsSourceLineView()
              Spacer(modifier = Modifier.height(4.dp))
            }
            seekbarView()
            Spacer(modifier = Modifier.height(18.dp))
            playbackControlsRow()
            Spacer(modifier = Modifier.height(26.dp))
            bottomActionRow()
          }
        }
      }
    } else if (isTabletLandscape) {
      Box(modifier = Modifier.fillMaxSize()) {
        Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
          verticalArrangement = Arrangement.SpaceBetween,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = controlsSidePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            headerBar()
            Spacer(modifier = Modifier.height(6.dp))
          }
          centerVisualizerView(
            Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp, horizontal = 24.dp),
          )
          Column(
            modifier = Modifier.padding(horizontal = controlsSidePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Spacer(modifier = Modifier.height(6.dp))
            trackMetadataView()
            if (tabletDualPaneTab != 1) {
              Spacer(modifier = Modifier.height(4.dp))
              currentLyricStripView()
              Spacer(modifier = Modifier.height(4.dp))
            } else {
              Spacer(modifier = Modifier.height(4.dp))
              lyricsSourceLineView()
              Spacer(modifier = Modifier.height(4.dp))
            }
            seekbarView()
            Spacer(modifier = Modifier.height(14.dp))
            playbackControlsRow()
            Spacer(modifier = Modifier.height(16.dp))
            bottomActionRow()
          }
        }

        Surface(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(end = controlsSidePadding)
            .clip(RoundedCornerShape(24.dp)),
          color = Color.Transparent,
          shape = RoundedCornerShape(24.dp),
        ) {
          DualPaneSidePanel(
            viewModel = viewModel,
            playlist = filteredPlaylist,
            selectedTab = tabletDualPaneTab,
            onTabSelected = { tabletDualPaneTab = it },
          )
        }
        }
        ReactiveIconButton(
          onClick = { onBackPress() },
          modifier =
            Modifier
              .align(Alignment.BottomEnd)
              .padding(end = 16.dp, bottom = 76.dp)
              .audioGlassSurface(
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                highlightAlpha = 0.35f,
                elevation = 6.dp,
              )
              .size(48.dp * audioButtonScale),
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.ExpandMore,
            contentDescription = stringResource(R.string.ui_close),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp * audioButtonScale),
          )
        }
      }
    } else {
      Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(if (isCompactLandscape) 12.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        centerVisualizerView(
          Modifier
            .weight(if (isCompactLandscape) 0.9f else 1f)
            .fillMaxHeight(),
        )
        Column(
          modifier =
            Modifier
              .weight(if (isCompactLandscape) 1.35f else 1.2f)
              .fillMaxHeight()
              .padding(end = controlsSidePadding)
              .verticalScroll(rememberScrollState())
              .padding(vertical = 4.dp),
          verticalArrangement =
            if (isCompactLandscape) Arrangement.spacedBy(4.dp) else Arrangement.SpaceEvenly,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          headerBar()
          trackMetadataView()
          if (!showInPlaceLyrics) {
            if (isCompactLandscape) {
              currentLyricStripView()
            } else {
              LandscapeLyricsQueueCard(
                viewModel = viewModel,
                audioPlaylistItems = filteredPlaylist,
                currentTrackUri = activeTrackPath ?: mediaPath,
                onOpenLyrics = {
                  if (isTabletLandscape) {
                    tabletDualPaneTab = 1
                  } else {
                    showInPlaceLyrics = true
                  }
                  resetInactivityTimer()
                },
                modifier = Modifier.fillMaxWidth().height(168.dp),
              )
            }
          }
          seekbarView()
          playbackControlsRow()
          bottomActionRow()
        }
      }
    }
    }
  }

  // A sibling of the captured controls: the sheet must never sample its own glass surface.
  if (addToPlaylistDialogOpen && !mediaPath.isNullOrBlank()) {
    val displayTitle = remember(lastValidTitle, displayArtist) {
      cleanSongTitle(lastValidTitle, displayArtist)
    }
    val videoForPlaylist =
      remember(mediaPath, displayTitle) {
        Video(
          id = mediaPath.hashCode().toLong(),
          title = displayTitle,
          displayName = displayTitle,
          path = mediaPath,
          uri = Uri.parse(mediaPath),
          duration = duration?.toLong() ?: currentItem?.durationSeconds?.toLong() ?: 0L,
          durationFormatted = "",
          size = 0L,
          sizeFormatted = "",
          dateModified = 0L,
          dateAdded = 0L,
          mimeType = "audio/*",
          bucketId = "",
          bucketDisplayName = "",
          width = 0,
          height = 0,
          fps = 0f,
          resolution = "",
          isAudio = true,
        )
      }

    val isJellyfinMedia = remember(mediaPath) {
      !mediaPath.isNullOrBlank() &&
        (mediaPath.contains("api_key=", ignoreCase = true) ||
          mediaPath.contains("/Items/", ignoreCase = true) ||
          mediaPath.contains("/Audio/", ignoreCase = true) ||
          mediaPath.contains("jellyfin", ignoreCase = true) ||
          mediaPath.contains("/rest/stream", ignoreCase = true))
    }

    CompositionLocalProvider(LocalKyantPlayerBackdrop provides sheetBackdrop) {
      AddToPlaylistDialog(
        isOpen = true,
        candidates = listOf(videoForPlaylist).toPlaylistCandidates(),
        onDismiss = { addToPlaylistDialogOpen = false },
        onSuccess = { addToPlaylistDialogOpen = false },
        isJellyfin = isJellyfinMedia,
        usePlayerSheet = true,
      )
    }
  }
}

@Composable
private fun DualPaneSidePanel(
  viewModel: PlayerViewModel,
  playlist: List<PlaylistItem>,
  selectedTab: Int = 0,
  onTabSelected: (Int) -> Unit = {},
) {
  val playbackState by PlaybackSession.state.collectAsStateWithLifecycle()
  val isAudiobook = playbackState.currentItem?.audiobook != null

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(16.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      androidx.compose.material3.FilterChip(
        selected = selectedTab == 0,
        onClick = { onTabSelected(0) },
        label = {
          Text(
            text = if (isAudiobook) stringResource(R.string.audiobook_chapters) else stringResource(R.string.player_up_next_title),
            fontWeight = FontWeight.Bold,
          )
        },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.4f),
          selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
          selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
      )
      androidx.compose.material3.FilterChip(
        selected = selectedTab == 1,
        onClick = { onTabSelected(1) },
        label = { Text(stringResource(R.string.player_lyrics_title), fontWeight = FontWeight.Bold) },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.4f),
          selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
          selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      if (selectedTab == 0) {
        UpNextPlaylistContent(
          viewModel = viewModel,
          playlist = playlist,
        )
      } else {
        app.video.player.ui.player.controls.components.LyricsView(
          viewModel = viewModel,
          showTitleHeader = false,
        )
      }
    }
  }
}

@Composable
private fun UpNextPlaylistContent(
  viewModel: PlayerViewModel,
  playlist: List<PlaylistItem>,
) {
  val lazyListState = rememberLazyListState()
  val isM3U = viewModel.isPlaylistM3U()
  val playbackState by PlaybackSession.state.collectAsStateWithLifecycle()

  if (playbackState.currentItem?.audiobook != null) {
    val chapters by viewModel.playbackChapters.collectAsStateWithLifecycle()
    val filePosition by viewModel.precisePosition.collectAsStateWithLifecycle()
    val activeBook by app.video.player.ui.player.AudiobookPlayback.book.collectAsStateWithLifecycle()
    val currentItem = playbackState.currentItem
    val audiobook = activeBook?.takeIf { it.book.id == currentItem?.audiobook?.bookId }
    val currentChapterIndex by remember(currentItem?.audiobook, chapters, audiobook?.tracks, filePosition) {
      derivedStateOf {
        val seconds = currentItem?.audiobook?.let { info -> audiobook?.positionInBook(info.trackId, (filePosition * 1000).toLong())?.div(1000f) }
          ?: filePosition
        chapters.indexOfLast { it.start <= seconds }
      }
    }

    LaunchedEffect(currentChapterIndex) {
      if (currentChapterIndex >= 0) {
        lazyListState.scrollToItem(currentChapterIndex)
      }
    }

    Column(modifier = Modifier.fillMaxSize()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 12.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.audiobook_chapters),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Surface(
          shape = RoundedCornerShape(50),
          color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        ) {
          Text(
            text = "${chapters.size} chapters",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }

      if (chapters.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.playback_bookmarks_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(
          state = lazyListState,
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(chapters.size, key = { index -> "${chapters[index].name}_${chapters[index].start}" }) { index ->
            val chapter = chapters[index]
            val isSelected = currentChapterIndex == index
            val bgColor = if (isSelected) {
              MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
              MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.4f)
            }
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { viewModel.seekToPlaybackChapter(chapter) },
              shape = RoundedCornerShape(12.dp),
              color = bgColor,
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = "${index + 1}. ${chapter.name}",
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                  color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Text(
                  text = `is`.xyz.mpv.Utils.prettyTime(chapter.start.toInt()),
                  style = MaterialTheme.typography.labelMedium,
                  color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(start = 12.dp),
                )
              }
            }
          }
        }
      }
    }
    return
  }

  var displayPlaylist by remember(playlist) { mutableStateOf(playlist) }
  LaunchedEffect(playlist) {
    displayPlaylist = playlist
  }

  val showDragHandle = !isM3U && playbackState.currentItem?.audiobook == null && displayPlaylist.size > 1

  val playingItemIndex by remember(displayPlaylist) {
    derivedStateOf { displayPlaylist.indexOfFirst { it.isPlaying } }
  }
  val playingItemKey = displayPlaylist.getOrNull(playingItemIndex)?.queueEntryId

  LaunchedEffect(playingItemKey) {
    if (playingItemIndex >= 0) {
      lazyListState.animateScrollToItem(playingItemIndex)
    }
  }

  var dragStartIndex by remember { mutableIntStateOf(-1) }
  var dragEndIndex by remember { mutableIntStateOf(-1) }
  val reorderFeedback = rememberReorderFeedback()

  val reorderableLazyListState = rememberReorderableLazyListState(lazyListState) { from, to ->
    if (showDragHandle) {
      if (dragStartIndex == -1) {
        dragStartIndex = from.index
      }
      dragEndIndex = to.index
      displayPlaylist = displayPlaylist.toMutableList().apply {
        add(to.index, removeAt(from.index))
      }
      reorderFeedback.move(from.index, to.index)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 12.dp, start = 4.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Coming up next",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
      ) {
        Text(
          text = "${displayPlaylist.size} tracks",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
      }
    }

    if (displayPlaylist.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "No songs in queue",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      LazyColumn(
        state = lazyListState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // Queue entry IDs stay with rows when positions change, including duplicate URIs.
        items(displayPlaylist.size, key = { index -> displayPlaylist[index].queueEntryId }) { index ->
          val item = displayPlaylist[index]
          if (showDragHandle) {
            ReorderableItem(
              reorderableLazyListState,
              key = item.queueEntryId,
              animateItemModifier = Modifier,
            ) { isDragging ->
              val isDraggingPrev = remember { mutableStateOf(false) }
              LaunchedEffect(isDragging) {
                if (isDraggingPrev.value && !isDragging) {
                  if (dragStartIndex != -1 && dragEndIndex != -1 && dragStartIndex != dragEndIndex) {
                    viewModel.reorderPlaylistItem(dragStartIndex, dragEndIndex)
                  }
                  dragStartIndex = -1
                  dragEndIndex = -1
                }
                isDraggingPrev.value = isDragging
              }

              UpNextPlaylistItemRow(
                item = item,
                isPlaying = item.isPlaying,
                onClick = { viewModel.playPlaylistItem(index) },
                scope = this,
                isDragging = isDragging,
                reorderFeedback = reorderFeedback,
              )
            }
          } else {
            UpNextPlaylistItemRow(
              item = item,
              isPlaying = item.isPlaying,
              onClick = { viewModel.playPlaylistItem(index) },
              scope = null,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun UpNextPlaylistItemRow(
  item: PlaylistItem,
  isPlaying: Boolean,
  onClick: () -> Unit,
  scope: ReorderableCollectionItemScope?,
  isDragging: Boolean = false,
  reorderFeedback: ReorderFeedback? = null,
) {
  val bgColor = if (isPlaying) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
  } else {
    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.4f)
  }

  val itemCoverArt =
    rememberAudioAlbumArt(
      pathOrUri = item.path.ifBlank { item.uri.toString() },
      artworkUri = item.tvgLogo,
    )

  Surface(
    onClick = onClick,
    modifier =
      Modifier
        .fillMaxWidth()
        .outsideShadow(
          RoundedCornerShape(16.dp),
          radius = dragElevation(isDragging, app.video.player.ui.theme.AppMotion.playerReducedMotion()),
        ),
    shape = RoundedCornerShape(16.dp),
    color = bgColor,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (scope != null) {
        Icon(
          imageVector = Icons.RoundedFilled.DragHandle,
          contentDescription = "Reorder",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = with(scope) {
            Modifier
              .size(24.dp)
              .draggableHandle(
                interactionSource = reorderFeedback?.interactions,
                onDragStarted = { reorderFeedback?.start() },
              )
          },
        )
        Spacer(modifier = Modifier.width(8.dp))
      }

      Surface(
        modifier = Modifier.size(44.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
      ) {
        val itemImageBitmap = remember(itemCoverArt) { itemCoverArt?.asImageBitmap() }
        val hasRemoteImage = item.tvgLogo.isNotBlank() && (item.tvgLogo.startsWith("http://", ignoreCase = true) || item.tvgLogo.startsWith("https://", ignoreCase = true))
        if (itemImageBitmap != null || hasRemoteImage) {
          if (itemImageBitmap != null) {
            Image(
              bitmap = itemImageBitmap,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            RemoteImage(
              url = item.tvgLogo,
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          }
          if (isPlaying) {
            val paused by PlaybackSession.propBoolean["pause"].collectAsState()
            val isPlaybackActive = paused != true
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
              contentAlignment = Alignment.Center,
            ) {
              MiniAudioVisualizer(
                isPlaying = isPlaybackActive,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(width = 18.dp, height = 16.dp),
              )
            }
          }
        } else {
          if (isPlaying) {
            val paused by PlaybackSession.propBoolean["pause"].collectAsState()
            val isPlaybackActive = paused != true
            Box(
              modifier = Modifier.fillMaxSize(),
              contentAlignment = Alignment.Center,
            ) {
              MiniAudioVisualizer(
                isPlaying = isPlaybackActive,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(width = 18.dp, height = 16.dp),
              )
            }
          } else {
            Icon(
              imageVector = Icons.RoundedFilled.Audiotrack,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.title.stripAudioExtension(),
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.SemiBold,
          color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (item.duration.isNotBlank()) {
          Text(
            text = item.duration,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}



private fun formatSec(totalSeconds: Long): String {
  val secs = totalSeconds.coerceAtLeast(0L)
  val hours = secs / 3600
  val minutes = (secs % 3600) / 60
  val remainingSecs = secs % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSecs)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, remainingSecs)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSeekButton(
  forward: Boolean,
  seconds: Int,
  enabled: Boolean,
  modifier: Modifier = Modifier.size(48.dp),
  onClick: () -> Unit,
) {
  val duration = pluralStringResource(R.plurals.seconds, seconds, seconds)
  val label = stringResource(if (forward) R.string.player_seek_forward else R.string.player_seek_backward, duration)
  val tint =
    if (enabled) {
      MaterialTheme.colorScheme.onSurface
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
  TooltipBox(
    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    tooltip = { PlainTooltip { Text(label) } },
    state = rememberTooltipState(),
  ) {
    ReactiveIconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
      Icon(
        imageVector = if (forward) Icons.RoundedFilled.FastForward else Icons.RoundedFilled.FastRewind,
        contentDescription = label,
        tint = tint,
        modifier = Modifier.size(28.dp),
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReactiveIconButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  onLongClickLabel: String? = null,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val reducedMotion = app.video.player.ui.theme.AppMotion.playerReducedMotion()

  if (onLongClick != null) {
    Box(
      modifier =
        modifier
          .tvFocusHighlight(CircleShape, enabled = enabled, focusedScale = 1.08f)
          .appPressFeedback(interactionSource, enabled, pressedScale = 0.96f, reduceMotion = reducedMotion)
          .clip(CircleShape)
          .combinedClickable(
            interactionSource = interactionSource,
            indication = ripple(bounded = false, radius = 24.dp),
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
          )
          .padding(8.dp),
      contentAlignment = Alignment.Center,
    ) {
      content()
    }
  } else {
    IconButton(
      onClick = onClick,
      enabled = enabled,
      interactionSource = interactionSource,
      modifier =
        modifier
          .tvFocusHighlight(CircleShape, enabled = enabled, focusedScale = 1.08f)
          .appPressFeedback(interactionSource, enabled, pressedScale = 0.96f, reduceMotion = reducedMotion),
    ) {
      content()
    }
  }
}

@Composable
private fun ReactiveSurfaceButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  shape: Shape = CircleShape,
  color: Color = MaterialTheme.colorScheme.primary,
  shadowElevation: Dp = 0.dp,
  enabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val reducedMotion = app.video.player.ui.theme.AppMotion.playerReducedMotion()

  Surface(
    onClick = onClick,
    shape = shape,
    color = color,
    shadowElevation = shadowElevation,
    enabled = enabled,
    interactionSource = interactionSource,
    modifier =
      modifier
        .tvFocusHighlight(shape, enabled = enabled, focusedScale = 1.06f)
        .appPressFeedback(interactionSource, enabled, pressedScale = 0.95f, reduceMotion = reducedMotion),
  ) {
    content()
  }
}

@Composable
private fun Modifier.audioGlassSurface(
  shape: Shape,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
  highlightAlpha: Float = 0.28f,
  borderWidth: Dp = 1.dp,
  elevation: Dp = 4.dp,
): Modifier {
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val adjustedContainerColor = if (isDark) {
    containerColor
  } else {
    MaterialTheme.colorScheme.surfaceContainerHighest.copy(
      alpha = (containerColor.alpha * 1.35f).coerceIn(0.55f, 0.90f),
    )
  }
  val fill = Brush.verticalGradient(
    0f to adjustedContainerColor.copy(alpha = (adjustedContainerColor.alpha * 1.15f).coerceIn(0f, 1f)),
    0.4f to adjustedContainerColor.copy(alpha = (adjustedContainerColor.alpha * 0.85f).coerceIn(0f, 1f)),
    1f to adjustedContainerColor.copy(alpha = (adjustedContainerColor.alpha * 1.05f).coerceIn(0f, 1f)),
  )
  val specularBorder = if (isDark) {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = highlightAlpha),
        Color.White.copy(alpha = highlightAlpha * 0.25f),
        Color.White.copy(alpha = highlightAlpha * 0.05f),
        adjustedContainerColor.copy(alpha = 0.20f),
      ),
    )
  } else {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = (highlightAlpha * 1.5f).coerceIn(0f, 1f)),
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f),
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        MaterialTheme.colorScheme.outline.copy(alpha = 0.15f),
      ),
    )
  }
  return this
    .outsideShadow(shape, radius = elevation)
    .clip(shape)
    .background(fill, shape)
    .border(borderWidth, specularBorder, shape)
}

private fun String.stripAudioExtension(): String {
  val dotIndex = lastIndexOf('.')
  if (dotIndex <= 0) return this
  val ext = substring(dotIndex + 1)
  return if (ext.length in 2..5 && ext.none { it.isWhitespace() }) substring(0, dotIndex) else this
}

@Composable
private fun LandscapeLyricsQueueCard(
  viewModel: PlayerViewModel,
  audioPlaylistItems: List<PlaylistItem>,
  currentTrackUri: String?,
  onOpenLyrics: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var selectedTab by rememberSaveable { mutableIntStateOf(0) }
  val lyricsState by viewModel.lyricsUiState.collectAsState()
  val activeLyrics = lyricsState.lyrics
  val syncedLines = activeLyrics?.synced
  val activeIndex = lyricsState.activeLineIndex
  val hasSyncedLyrics = !syncedLines.isNullOrEmpty()
  val currentLine = syncedLines?.getOrNull(activeIndex)
  val isInstrumentalGap =
    hasSyncedLyrics &&
      (currentLine == null ||
        currentLine.line.isBlank() ||
        currentLine.line.trim().equals("[instrumental]", ignoreCase = true) ||
        currentLine.line.trim().equals("instrumental", ignoreCase = true))

  val cardShape = RoundedCornerShape(18.dp)
  Column(
    modifier =
      modifier
        .audioGlassSurface(
          shape = cardShape,
          containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.40f),
          highlightAlpha = 0.25f,
          elevation = 3.dp,
        )
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier =
          Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        listOf("Lyrics", "Up Next").forEachIndexed { index, label ->
          val isSelected = selectedTab == index
          Box(
            modifier =
              Modifier
                .clip(RoundedCornerShape(50))
                .background(
                  if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                  else Color.Transparent,
                )
                .clickable { selectedTab = index }
                .padding(horizontal = 12.dp, vertical = 4.dp),
          ) {
            Text(
              text = label,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
              color =
                if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      if (selectedTab == 0) {
        Text(
          text = "Expand",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          modifier =
            Modifier
              .clip(RoundedCornerShape(50))
              .clickable { onOpenLyrics() }
              .padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
    }

    if (selectedTab == 0) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onOpenLyrics() },
        contentAlignment = Alignment.CenterStart,
      ) {
        if (lyricsState.isLoading) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
              modifier = Modifier.size(16.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
            Text(
              text = "Loading lyrics...",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else if (hasSyncedLyrics) {
          if (isInstrumentalGap) {
            val placeholder =
              app.video.player.ui.player.controls.components.rememberPlaceholderLine(
                app.video.player.ui.player.controls.components.LyricsPlaceholders.LOADING,
                app.video.player.ui.player.controls.components.PLACEHOLDER_ROTATE_MS,
              )
            Text(
              text = "♪ $placeholder",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          } else {
            Column(
              verticalArrangement = Arrangement.spacedBy(4.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              val prevLine = syncedLines.getOrNull(activeIndex - 1)?.line?.takeIf { it.isNotBlank() }
              val currLine = currentLine?.line?.takeIf { it.isNotBlank() }
              val nextLine = syncedLines.getOrNull(activeIndex + 1)?.line?.takeIf { it.isNotBlank() }

              if (prevLine != null) {
                Text(
                  text = prevLine,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (currLine != null) {
                Text(
                  text = currLine,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (nextLine != null) {
                Text(
                  text = nextLine,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        } else if (!activeLyrics?.plain.isNullOrEmpty()) {
          Text(
            text = activeLyrics.plain.joinToString("\n").trim(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
          )
        } else {
          Text(
            text = "No lyrics available • Tap to search",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
          )
        }
      }
    } else {
      val currentIndex =
        remember(audioPlaylistItems, currentTrackUri) {
          val playingIdx = audioPlaylistItems.indexOfFirst { it.isPlaying }
          if (playingIdx >= 0) playingIdx
          else if (currentTrackUri != null) audioPlaylistItems.indexOfFirst { it.uri.toString() == currentTrackUri }
          else -1
        }
      val upcomingItems =
        remember(audioPlaylistItems, currentIndex) {
          if (currentIndex >= 0 && currentIndex + 1 < audioPlaylistItems.size) {
            audioPlaylistItems.subList(
              currentIndex + 1,
              minOf(currentIndex + 4, audioPlaylistItems.size),
            )
          } else {
            emptyList()
          }
        }

      if (upcomingItems.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.CenterStart,
        ) {
          Text(
            text = "End of queue",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
          )
        }
      } else {
        Column(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          upcomingItems.forEachIndexed { offset, item ->
            val targetIndex = currentIndex + 1 + offset
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .clickable { viewModel.playPlaylistItem(targetIndex) }
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = item.title.stripAudioExtension(),
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.Medium,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!item.artist.isNullOrBlank()) {
                  Text(
                    text = item.artist,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              Text(
                text = "#${targetIndex + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 8.dp),
              )
            }
          }
        }
      }
    }
  }
}
