@file:Suppress("ForbiddenImport", "LongParameterList", "TooManyFunctions", "LargeClass")

package com.clibeats.presentation.widget

import android.animation.ValueAnimator
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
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
    val batterySaver: Boolean = false,
)

private data class WidgetTrackLyrics(
    val trackId: String,
    val loading: Boolean,
    val lyrics: Lyrics? = null,
)

/** What was last applied to a widget, so the next push can stay a cheap partial update. */
internal data class AppliedWidgetShot(
    val trackId: String?,
    val hostLayoutId: Int,
    val generation: Int,
    val spec: WidgetRenderSpec,
    val progressBucket: Long,
    val heightDp: Int,
) {
    fun canPatch(next: AppliedWidgetShot): Boolean = spec == next.spec && trackId == next.trackId && !spec.idle

    fun shouldAnimate(
        nextTrack: String?,
        spec: WidgetRenderSpec,
    ): Boolean =
        trackId != null && nextTrack != null && !spec.idle &&
            (trackId != nextTrack || (this.spec.sizeKey == spec.sizeKey && this.spec.lyricsOnly != spec.lyricsOnly))
}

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

        // Serialize snapshot preparation, but allow transport feedback while cover art is loading.
        private val prepareMutex = Mutex()
        private val renderMutex = Mutex()

        /** The layout and progress bucket last applied to each widget, so text-only pushes stay partial. */
        private val appliedWidgets = HashMap<Int, AppliedWidgetShot>()

        /** Timed lyrics for the current track, kept so the karaoke can advance between position polls. */
        private var loadedLyrics: WidgetTrackLyrics? = null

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

        @Volatile
        private var lastPushedStaticKey: WidgetStaticKey? = null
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

        fun hasCachedSnapshot(): Boolean = latest != null

        /** Starts only when the user actually has at least one CLIBeats widget on their home screen. */
        fun startIfWidgetsPlaced() {
            if (hasAnyPlacedWidgets()) start()
        }

        private fun hasAnyPlacedWidgets(): Boolean {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return false
            return CliBeatsWidgetComponents.all(context).any { manager.getAppWidgetIds(it).isNotEmpty() }
        }

        fun start() {
            if (!started.compareAndSet(false, true)) return
            registerWallpaperListener()
            registerScreenOnReceiver()
            scope.launch {
                wallpaperPalette.value = readWallpaperPalette()
                refreshLyricsWidgetState()
                launch {
                    stateFlow().collect { snapshot ->
                        latest = snapshot
                        positionAnchorElapsed = SystemClock.elapsedRealtime()
                        lastTickedTrack = snapshot.trackId
                        lastTickedLyric = snapshot.lyricLine to snapshot.lyricSungChars
                        pushToLaunchers(snapshot, persist = true, forceAll = false)
                    }
                }
                launch {
                    manualRefresh.collect {
                        pushToLaunchers(latest ?: WidgetSnapshotStore.load(context), persist = false, forceAll = true)
                    }
                }
                launch { runLyricTicker() }
            }
        }

        private fun registerScreenOnReceiver() {
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    object : BroadcastReceiver() {
                        override fun onReceive(
                            ctx: Context?,
                            intent: Intent?,
                        ) {
                            if (intent?.action == Intent.ACTION_SCREEN_ON && hasAnyPlacedWidgets()) {
                                scope.launch { manualRefresh.emit(Unit) }
                            }
                        }
                    },
                    IntentFilter(Intent.ACTION_SCREEN_ON),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
        }

        private fun buildChromeFlow() =
            combine(
                combine(
                    appPreferences.themeMode,
                    appPreferences.accentColorName,
                    appPreferences.widgetStyle,
                    appPreferences.widgetOpacityPercent,
                    wallpaperPalette,
                    ::WidgetChrome,
                ),
                appPreferences.batterySaver,
            ) { base, batterySaver ->
                batterySaverActive = batterySaver
                base.copy(batterySaver = batterySaver)
            }

        @Volatile
        private var batterySaverActive: Boolean = false

        /** The debounced widget state: playback, lyrics, favourites, audio route and chrome. */
        @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private fun stateFlow(): Flow<WidgetStateSnapshot> {
            val likedIdsFlow = libraryRepository.getLikedSongs().map { list -> list.mapTo(HashSet()) { it.id } }
            val chromeFlow = buildChromeFlow()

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
                                val cached =
                                    if (track.providerId == LOCAL_PROVIDER) null else onlineLyrics.cached(track)
                                emit(WidgetTrackLyrics(track.id, loading = cached == null, lyrics = cached))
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
                                appliedWidgets[id]?.hostLayoutId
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
            // Eco widgets never request or display live lyrics.
            hasLyricsWidget.value =
                CliBeatsWidgetComponents.standard(context).any { component ->
                    manager.getAppWidgetIds(component).any { id ->
                        CliBeatsWidgetRenderer.showsLyrics(context, manager.getAppWidgetOptions(id), id)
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
            val interactive = power.isInteractive && !chrome.batterySaver
            // With screen off or Battery Saver on, freeze lyrics & progress so widgets only update on events.
            val lyric = if (interactive) widgetLyricAt(trackLyrics?.lyrics, playback.positionMs) else null
            val effectivePositionMs = if (interactive) playback.positionMs else 0L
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
                positionMs = effectivePositionMs,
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
                (onlineLyrics.lyricsFor(track, preferSyllables = true) as? OnlineLyricsResult.Found)?.lyrics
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

        @Suppress("CyclomaticComplexMethod", "ReturnCount")
        private suspend fun pushToLaunchers(
            snapshot: WidgetStateSnapshot,
            persist: Boolean,
            forceAll: Boolean = false,
        ) {
            prepareMutex.withLock {
                if (!persist && !forceAll && latest?.let { it !== snapshot } == true) return
                val manager = AppWidgetManager.getInstance(context)
                val ecoIds = manager.getAppWidgetIds(CliBeatsWidgetComponents.eco(context)).toList()
                val standardIds =
                    CliBeatsWidgetComponents.standard(context)
                        .flatMap { component -> manager.getAppWidgetIds(component).toList() }
                        .distinct()
                // No widget on the home screen: nothing to draw or save while music plays.
                if (ecoIds.isEmpty() && standardIds.isEmpty()) return

                val staticKey = snapshot.toStaticKey()
                val staticChanged = forceAll || staticKey != lastPushedStaticKey
                val targetEcoIds = if (staticChanged) ecoIds else emptyList()
                val targetStandardIds =
                    if (staticChanged || !batterySaverActive) {
                        standardIds
                    } else {
                        emptyList()
                    }
                if (targetEcoIds.isEmpty() && targetStandardIds.isEmpty()) return

                if (staticChanged) {
                    lastPushedStaticKey = staticKey
                    if (persist) WidgetSnapshotStore.save(context, snapshot)
                }

                val artwork = loadArtworkIfChanged(snapshot.artworkUrl)
                val assetKey = snapshot.toVisualAssetKey(snapshot.accentArgb)
                val previous = cachedAssets
                val reused = previous?.takeIf { cachedAssetKey == assetKey }
                val assets =
                    reused ?: WidgetBackdropRenderer.render(artwork, snapshot, allowHardware = true).also { rendered ->
                        cachedAssetKey = assetKey
                        cachedAssets = rendered
                    }

                renderMutex.withLock {
                    appliedWidgets.keys.retainAll(standardIds.toSet())
                    targetEcoIds.forEach { id ->
                        val views = WidgetEcoRenderer.build(context, snapshot, assets.framedArtwork)
                        manager.updateAppWidget(id, views)
                    }
                    targetStandardIds.forEach { id ->
                        applyWidgetUpdate(manager, id, snapshot, assets, previous?.backdrop, reused == null)
                    }
                }
            }
        }

        private fun applyWidgetUpdate(
            manager: AppWidgetManager,
            id: Int,
            snapshot: WidgetStateSnapshot,
            assets: WidgetVisualAssets,
            previousBackdrop: Bitmap?,
            repainted: Boolean,
        ) {
            val options = manager.getAppWidgetOptions(id)
            val placement = placementFor(context, options, id)
            val spec = specFor(placement, snapshot)
            val applied = appliedWidgets[id]
            val next =
                AppliedWidgetShot(
                    trackId = snapshot.trackId,
                    hostLayoutId = spec.layoutId,
                    generation = (applied?.generation ?: 0) + 1,
                    spec = spec,
                    progressBucket = snapshot.progressBucket,
                    heightDp = placement.heightDp,
                )
            if (applied?.canPatch(next) == true && !repainted) {
                val delta = CliBeatsWidgetRenderer.buildIncremental(context, snapshot, placement, applied)
                manager.partiallyUpdateAppWidget(id, delta)
                appliedWidgets[id] = applied.copy(progressBucket = next.progressBucket)
                return
            }
            val views = CliBeatsWidgetRenderer.buildResponsive(context, snapshot, assets, options, id)
            val motionEnabled = power.isInteractive && !batterySaverActive && ValueAnimator.areAnimatorsEnabled()
            val animate = motionEnabled && applied?.shouldAnimate(next.trackId, spec) == true
            val result =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && animate) {
                    val songChanged = applied?.trackId != next.trackId
                    val coloured = snapshot.widgetStyle == WidgetStyle.COLORED_GLASS
                    val outgoing = previousBackdrop.takeIf { songChanged && coloured }
                    widgetMotionScene(views, assets.backdrop, outgoing, songChanged, next.generation)
                } else {
                    views
                }
            manager.updateAppWidget(id, result)
            appliedWidgets[id] = next.copy(hostLayoutId = result.layoutId)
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
            if (!power.isInteractive || batterySaverActive || !hasLyricsWidget.value) return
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
            val tick =
                snapshot.copy(lyricLine = lyric.current, lyricSungChars = lyric.sungChars, lyricNext = lyric.next)
            renderMutex.withLock {
                if (latest !== snapshot) return
                publishLyric(tick)
                lastTickedLyric = frame
            }
        }

        private fun publishLyric(tick: WidgetStateSnapshot) {
            val manager = AppWidgetManager.getInstance(context)
            appliedWidgets.forEach { (id, shot) ->
                if (shot.trackId == tick.trackId) {
                    val delta = CliBeatsWidgetRenderer.lyricUpdate(context, tick, shot)
                    if (delta != null) manager.partiallyUpdateAppWidget(id, delta)
                }
            }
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
