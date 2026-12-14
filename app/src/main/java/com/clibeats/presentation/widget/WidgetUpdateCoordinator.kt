@file:Suppress("ForbiddenImport", "LongParameterList")

package com.clibeats.presentation.widget

import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.clibeats.R
import com.clibeats.data.lyrics.LocalLyricsRepository
import com.clibeats.data.lyrics.online.OnlineLyricsRepository
import com.clibeats.data.lyrics.online.OnlineLyricsResult
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.AudioOutput
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.PlaybackState
import com.clibeats.domain.model.Track
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.domain.repository.LibraryRepository
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.playback.AudioOutputMonitor
import com.clibeats.presentation.theme.Accent
import com.clibeats.presentation.theme.CliBeatsThemeMode
import com.clibeats.util.ARTWORK_THUMB_PX
import com.clibeats.util.artworkUrlFor
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private const val WIDGET_DEBOUNCE_MS = 40L
private const val LYRIC_TICK_MS = 160L
private const val INITIAL_FADE_RATIO = 0.35f
private const val MAX_EXTRAPOLATION_MS = 3_000L
private const val LOCAL_PROVIDER = "local"

private data class WallpaperPalette(
    val primary: Int?,
    val secondary: Int?,
)

private data class WidgetChrome(
    val modeName: String,
    val accentName: String,
    val widgetStyle: WidgetStyle,
    val widgetOpacityPercent: Int?,
    val wallpaper: WallpaperPalette,
)

private data class WidgetTrackLyrics(
    val trackId: String,
    val loading: Boolean,
    val lyrics: Lyrics? = null,
)

/** What was last applied to a widget, so the next push can stay a cheap partial update. */
private data class AppliedWidgetShot(
    val layoutId: Int,
    val progressBucket: Long,
    val sizeKey: Int,
)

/**
 * Observes playback state, favorites, audio route, and theme preferences to push debounced,
 * cached [WidgetVisualAssets] to any placed home-screen widgets without wasting battery.
 */
@Suppress("LargeClass", "TooManyFunctions")
@Singleton
class WidgetUpdateCoordinator
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val playbackRepository: PlaybackRepository,
        private val libraryRepository: LibraryRepository,
        private val audioOutputMonitor: AudioOutputMonitor,
        private val appPreferences: AppPreferences,
        private val imageLoader: Lazy<ImageLoader>,
        private val localLyrics: LocalLyricsRepository,
        private val onlineLyrics: OnlineLyricsRepository,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val started = AtomicBoolean(false)
        private val manualRefresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        private val hasLyricsWidget = MutableStateFlow(false)

        private var cachedArtworkUrl: String? = null
        private var cachedArtworkBitmap: Bitmap? = null
        private var cachedAssetKey: WidgetVisualAssetKey? = null
        private var cachedAssets: WidgetVisualAssets? = null
        private val renderMutex = Mutex()
        private var fadeJob: Job? = null

        /** The layout and progress bucket last applied to each widget, so text-only pushes stay partial. */
        private val appliedWidgets = HashMap<Int, AppliedWidgetShot>()

        /** Timed lyrics for the current track, kept so the karaoke can advance between position polls. */
        private var loadedLyrics: WidgetTrackLyrics? = null
        private var displayedTrackId: String? = null

        /** When the newest position was received, so a lyric tick can extrapolate from it. */
        @Volatile
        private var positionAnchorElapsed = 0L

        /** The lyric frame last pushed, so a tick that lands on the same glyph stays silent. */
        private var lastTickedTrack: String? = null
        private var lastTickedLyric: Pair<String, Int>? = null

        // Read in the background once started: asking for wallpaper colours can be slow, and this object is
        // created while the app is starting.
        private val wallpaperPalette = MutableStateFlow(WallpaperPalette(null, null))

        /** The newest state, so a widget added later shows the current song at once. */
        @Volatile
        private var latest: WidgetStateSnapshot? = null
        private val wallpaperListener =
            WallpaperManager.OnColorsChangedListener { colors, which ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && which and WallpaperManager.FLAG_SYSTEM != 0) {
                    wallpaperPalette.value =
                        WallpaperPalette(
                            primary = colors?.primaryColor?.toArgb(),
                            secondary = colors?.secondaryColor?.toArgb(),
                        )
                }
            }

        fun start() {
            if (!started.compareAndSet(false, true)) return
            registerWallpaperListener()

            scope.launch {
                wallpaperPalette.value = readWallpaperPalette()
                refreshLyricsWidgetState()
                launch {
                    stateFlow().collect { snapshot ->
                        latest = snapshot
                        positionAnchorElapsed = SystemClock.elapsedRealtime()
                        lastTickedTrack = snapshot.trackId
                        lastTickedLyric = snapshot.lyricLine to snapshot.lyricSungChars
                        pushToLaunchers(snapshot, persist = true)
                    }
                }
                launch {
                    manualRefresh.collect {
                        pushToLaunchers(latest ?: WidgetSnapshotStore.load(context), persist = false)
                    }
                }
                launch { runLyricTicker() }
            }
        }

        /** The debounced widget state: playback, lyrics, favourites, audio route and chrome. */
        @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private fun stateFlow(): Flow<WidgetStateSnapshot> {
            val likedIdsFlow = libraryRepository.getLikedSongs().map { list -> list.mapTo(HashSet()) { it.id } }
            val chromeFlow =
                combine(
                    appPreferences.themeMode,
                    appPreferences.accentColorName,
                    appPreferences.widgetStyle,
                    appPreferences.widgetOpacityPercent,
                    wallpaperPalette,
                    ::WidgetChrome,
                )

            val lyricsFlow =
                combine(
                    hasLyricsWidget,
                    playbackRepository.playbackState
                        .map { it.currentTrack }
                        .distinctUntilChanged { a, b -> a?.id == b?.id },
                ) { on, track -> track.takeIf { on } }
                    .distinctUntilChanged { a, b -> a?.id == b?.id }
                    .flatMapLatest { track ->
                        if (track == null) {
                            flowOf<WidgetTrackLyrics?>(null)
                        } else {
                            flow {
                                emit(WidgetTrackLyrics(track.id, loading = true))
                                val lyrics = runCatching { lyricsFor(track) }.getOrNull()
                                emit(WidgetTrackLyrics(track.id, loading = false, lyrics = lyrics))
                            }
                        }
                    }
                    .onEach { loadedLyrics = it }
            val playbackWithLyrics =
                combine(playbackRepository.playbackState, lyricsFlow) { playback, lyrics -> playback to lyrics }

            return combine(
                playbackWithLyrics,
                likedIdsFlow,
                audioOutputMonitor.current,
                chromeFlow,
                playbackRepository.queueState,
            ) { (playback, lyrics), likedIds, output, chrome, queue ->
                buildSnapshot(playback, likedIds, output, chrome, queue, lyrics)
            }
                .distinctUntilChanged { a, b -> a.toRenderKey() == b.toRenderKey() }
                .debounce(WIDGET_DEBOUNCE_MS)
        }

        fun requestImmediateRefresh() {
            start()
            scope.launch {
                refreshLyricsWidgetState()
                manualRefresh.emit(Unit)
            }
        }

        /**
         * Repaints the play/pause glyph the instant it is tapped, before the playback service reports
         * back. A launcher hands a widget no pressed state and RemoteViews cannot animate, so this flip
         * is the only immediate feedback a tap can show; the real snapshot lands later and corrects drift.
         */
        fun echoPlaying(playing: Boolean) {
            val base = latest ?: WidgetSnapshotStore.load(context)
            scope.launch {
                runCatching {
                    renderMutex.withLock {
                        val manager = AppWidgetManager.getInstance(context)
                        widgetIds(manager).forEach { id ->
                            val layoutId =
                                appliedWidgets[id]?.layoutId
                                    ?: currentLayoutId(manager, id, base)
                                    ?: return@forEach
                            val views = RemoteViews(context.packageName, layoutId)
                            bindPlayingEcho(context, views, playing)
                            manager.partiallyUpdateAppWidget(id, views)
                        }
                    }
                }
            }
        }

        private fun currentLayoutId(
            manager: AppWidgetManager,
            widgetId: Int,
            snapshot: WidgetStateSnapshot,
        ): Int? =
            specFor(placementFor(context, manager.getAppWidgetOptions(widgetId), widgetId), snapshot)
                .takeUnless { it.idle }
                ?.layoutId

        private fun widgetIds(manager: AppWidgetManager): List<Int> =
            CliBeatsWidgetComponents.all(context)
                .flatMap { component -> manager.getAppWidgetIds(component).toList() }
                .distinct()

        private fun refreshLyricsWidgetState() {
            val manager = AppWidgetManager.getInstance(context)
            hasLyricsWidget.value =
                CliBeatsWidgetComponents.all(context).any { component ->
                    manager.getAppWidgetIds(component).any { id ->
                        CliBeatsWidgetRenderer.showsLyrics(context, manager.getAppWidgetOptions(id))
                    }
                }
        }

        private fun buildSnapshot(
            playback: PlaybackState,
            likedIds: Set<String>,
            output: AudioOutput,
            chrome: WidgetChrome,
            queue: List<Track>,
            lyrics: WidgetTrackLyrics?,
        ): WidgetStateSnapshot {
            val track = playback.currentTrack
            val trackLyrics = lyrics?.takeIf { it.trackId == track?.id }
            // With the screen off nobody reads the widget: don't redraw it for every sung word.
            val lyric = if (power.isInteractive) widgetLyricAt(trackLyrics?.lyrics, playback.positionMs) else null
            val upNext =
                playback.currentIndex
                    .takeIf { it >= 0 }
                    ?.let { queue.getOrNull(it + 1) }
            val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val systemDark = nightMask == Configuration.UI_MODE_NIGHT_YES
            val storedMode =
                CliBeatsThemeMode.entries.firstOrNull { it.name == chrome.modeName } ?: CliBeatsThemeMode.DARK
            val resolvedMode = storedMode.resolve(systemDark)
            val accentArgb = Accent.fromStored(chrome.accentName).color.toArgb()
            return WidgetStateSnapshot(
                trackId = track?.id,
                title = track?.title.orEmpty(),
                artist = track?.artist.orEmpty(),
                sourceLabel = if (track?.providerId == "local") "local" else "yt_music",
                codecLabel = formatCodec(playback),
                artworkUrl = track?.artworkUrl?.let { artworkUrlFor(it, ARTWORK_THUMB_PX) },
                isPlaying = playback.isPlaying,
                isLiked = track != null && track.id in likedIds,
                outputLabel = outputBadgeLabel(output),
                outputIconName = output.toWidgetOutputIcon().name,
                upNextLabel = upNext?.let { "${it.title} · ${it.artist}" }.orEmpty(),
                wallpaperPrimaryArgb = chrome.wallpaper.primary,
                wallpaperSecondaryArgb = chrome.wallpaper.secondary,
                themeModeName = resolvedMode.name,
                accentArgb = accentArgb,
                widgetStyleName = chrome.widgetStyle.name,
                widgetOpacityPercent = chrome.widgetOpacityPercent,
                positionMs = playback.positionMs,
                durationMs = playback.durationMs,
                lyricLine = lyric?.current.orEmpty(),
                lyricSungChars = lyric?.sungChars ?: 0,
                lyricNext = lyric?.next.orEmpty(),
                lyricsLoading = trackLyrics?.loading ?: true,
            )
        }

        private suspend fun lyricsFor(track: Track): Lyrics? =
            if (track.providerId == LOCAL_PROVIDER) {
                localLyrics.lyricsFor(track)
            } else {
                (onlineLyrics.lyricsFor(track) as? OnlineLyricsResult.Found)?.lyrics
            }

        private val power by lazy { context.getSystemService(Context.POWER_SERVICE) as PowerManager }

        private fun registerWallpaperListener() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
            val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
            runCatching {
                manager.addOnColorsChangedListener(wallpaperListener, Handler(Looper.getMainLooper()))
            }
        }

        private fun readWallpaperPalette(): WallpaperPalette {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return WallpaperPalette(null, null)
            val colors =
                runCatching {
                    WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                }.getOrNull()
            return WallpaperPalette(
                primary = colors?.primaryColor?.toArgb(),
                secondary = colors?.secondaryColor?.toArgb(),
            )
        }

        private suspend fun pushToLaunchers(
            snapshot: WidgetStateSnapshot,
            persist: Boolean,
        ) {
            var pendingFade: Pair<Bitmap, Bitmap>? = null
            var fadeTargetIds: List<Int> = emptyList()
            renderMutex.withLock {
                val manager = AppWidgetManager.getInstance(context)
                val ids = widgetIds(manager)
                // No widget on the home screen: nothing to draw or save while music plays.
                if (ids.isEmpty()) return
                if (persist) WidgetSnapshotStore.save(context, snapshot)

                val artwork = loadArtworkIfChanged(snapshot.artworkUrl)
                val assetKey = snapshot.toVisualAssetKey(snapshot.accentArgb)
                val previous = cachedAssets
                val reused = previous?.takeIf { cachedAssetKey == assetKey }
                val assets =
                    reused ?: WidgetBackdropRenderer.render(artwork, snapshot, allowHardware = true).also { rendered ->
                        cachedAssetKey = assetKey
                        cachedAssets = rendered
                    }

                // Publish track metadata, cover art, and controls immediately with zero fade delay.
                // When switching songs, start from an initial 35% blend and cross-fade the remaining
                // steps asynchronously so rapid skips or button taps are never stalled by renderMutex.
                val fadeFrom = previous?.backdrop?.takeIf { shouldFade(snapshot, persist, reused == null) }
                val initialFrame =
                    if (fadeFrom != null) {
                        fadeJob?.cancel()
                        blendBackdrops(fadeFrom, assets.backdrop, INITIAL_FADE_RATIO)
                    } else {
                        null
                    }
                val initialAssets =
                    if (initialFrame != null) assets.copy(backdrop = initialFrame) else assets

                try {
                    ids.forEach { id ->
                        applyWidgetUpdate(manager, id, snapshot, initialAssets, reused == null)
                    }
                } finally {
                    initialFrame?.recycle()
                }
                if (persist) displayedTrackId = snapshot.trackId
                if (fadeFrom != null && initialFrame != null) {
                    pendingFade = fadeFrom to assets.backdrop
                    fadeTargetIds = ids
                }
            }
            val (from, to) = pendingFade ?: return
            val manager = AppWidgetManager.getInstance(context)
            fadeJob =
                scope.launch {
                    fadeBackdrop(manager, fadeTargetIds, from, to)
                }
        }

        private fun applyWidgetUpdate(
            manager: AppWidgetManager,
            id: Int,
            snapshot: WidgetStateSnapshot,
            assets: WidgetVisualAssets,
            repainted: Boolean,
        ) {
            val options = manager.getAppWidgetOptions(id)
            val placement = placementFor(context, options, id)
            val spec = specFor(placement, snapshot)
            val applied = appliedWidgets[id]
            val full =
                applied == null ||
                    applied.layoutId != spec.layoutId ||
                    applied.sizeKey != spec.sizeKey ||
                    spec.idle ||
                    repainted
            if (full) {
                val views = CliBeatsWidgetRenderer.buildResponsive(context, snapshot, assets, options, id)
                manager.updateAppWidget(id, views)
            } else {
                val views =
                    CliBeatsWidgetRenderer.buildIncremental(
                        context = context,
                        snapshot = snapshot,
                        placement = placement,
                        spec = spec,
                        withWaveform = applied.progressBucket != snapshot.progressBucket,
                    )
                manager.partiallyUpdateAppWidget(id, views)
            }
            appliedWidgets[id] = AppliedWidgetShot(spec.layoutId, snapshot.progressBucket, spec.sizeKey)
        }

        private fun shouldFade(
            snapshot: WidgetStateSnapshot,
            persist: Boolean,
            repainted: Boolean,
        ): Boolean =
            persist &&
                repainted &&
                displayedTrackId != null &&
                displayedTrackId != snapshot.trackId &&
                snapshot.isPlaying &&
                power.isInteractive

        /**
         * Two blended frames published before the real update. Launchers that coalesce widget updates
         * simply show the final frame, so this degrades to today's behaviour rather than glitching.
         */
        private suspend fun fadeBackdrop(
            manager: AppWidgetManager,
            ids: List<Int>,
            from: Bitmap,
            to: Bitmap,
        ) {
            for (ratio in BACKDROP_FADE_RATIOS) {
                delay(BACKDROP_FADE_FRAME_MS)
                val frame = if (ratio >= 1f) null else blendBackdrops(from, to, ratio)
                val bitmap = frame ?: to
                try {
                    renderMutex.withLock {
                        ids.forEach { id ->
                            val applied = appliedWidgets[id] ?: return@forEach
                            val views = RemoteViews(context.packageName, applied.layoutId)
                            views.setImageViewBitmap(R.id.widget_backdrop, bitmap)
                            manager.partiallyUpdateAppWidget(id, views)
                        }
                    }
                } finally {
                    frame?.recycle()
                }
            }
        }

        private suspend fun runLyricTicker() {
            while (currentCoroutineContext().isActive) {
                delay(LYRIC_TICK_MS)
                runCatching { tickLyric() }
            }
        }

        /**
         * The player publishes its position twice a second, so a karaoke highlight would sit still
         * between polls. Extrapolate from the newest position and push only the lyric line.
         */
        @Suppress("ReturnCount")
        private suspend fun tickLyric() {
            if (!power.isInteractive || !hasLyricsWidget.value) return
            val snapshot = latest ?: return
            if (!snapshot.isPlaying || snapshot.trackId.isNullOrBlank()) return
            val lyrics = loadedLyrics?.takeIf { it.trackId == snapshot.trackId && !it.loading } ?: return
            if (lastTickedTrack != snapshot.trackId) {
                lastTickedTrack = snapshot.trackId
                lastTickedLyric = null
            }
            val elapsed = SystemClock.elapsedRealtime() - positionAnchorElapsed
            if (elapsed !in 1..MAX_EXTRAPOLATION_MS) return
            val lyric = widgetLyricAt(lyrics.lyrics, snapshot.positionMs + elapsed) ?: return
            val frame = lyric.current to lyric.sungChars
            if (frame == lastTickedLyric) return
            pushToLaunchers(
                snapshot.copy(
                    lyricLine = lyric.current,
                    lyricSungChars = lyric.sungChars,
                    lyricNext = lyric.next,
                ),
                persist = false,
            )
            lastTickedLyric = frame
        }

        private suspend fun loadArtworkIfChanged(url: String?): Bitmap? =
            when {
                url.isNullOrBlank() -> {
                    cachedArtworkUrl = null
                    cachedArtworkBitmap = null
                    null
                }
                url == cachedArtworkUrl && cachedArtworkBitmap?.isRecycled == false -> cachedArtworkBitmap
                else -> {
                    val request =
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(ARTWORK_THUMB_PX)
                            .allowHardware(false)
                            .build()
                    val result = runCatching { imageLoader.get().execute(request) }.getOrNull()
                    val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                    cachedArtworkUrl = url
                    cachedArtworkBitmap = bitmap
                    bitmap
                }
            }

        private fun formatCodec(playback: PlaybackState): String =
            listOfNotNull(
                playback.codec?.takeIf { it.isNotBlank() }?.uppercase(),
                playback.bitrateKbps?.takeIf { it > 0 }?.let { "${it}k" },
            ).joinToString(" · ")

        private fun outputBadgeLabel(output: AudioOutput): String =
            when (output.kind) {
                AudioOutput.Kind.PHONE -> "Speaker"
                AudioOutput.Kind.WIRED -> output.name.ifBlank { "Wired headphones" }
                AudioOutput.Kind.BLUETOOTH -> output.name.ifBlank { "Bluetooth" }
                AudioOutput.Kind.OTHER -> output.name.ifBlank { "External audio device" }
            }
    }

internal fun AudioOutput.toWidgetOutputIcon(): WidgetOutputIcon =
    when (kind) {
        AudioOutput.Kind.BLUETOOTH -> WidgetOutputIcon.BLUETOOTH
        AudioOutput.Kind.WIRED -> WidgetOutputIcon.HEADPHONES
        AudioOutput.Kind.PHONE, AudioOutput.Kind.OTHER -> WidgetOutputIcon.SPEAKER
    }
