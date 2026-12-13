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
import androidx.compose.ui.graphics.toArgb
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private const val WIDGET_DEBOUNCE_MS = 250L
private const val OUTPUT_MAX_CHARS = 12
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

/**
 * Observes playback state, favorites, audio route, and theme preferences to push debounced,
 * cached [WidgetVisualAssets] to any placed home-screen widgets without wasting battery.
 */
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
        private var cachedBackdropBitmap: Bitmap? = null
        private var cachedFramedArtwork: Bitmap? = null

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

        @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        fun start() {
            if (!started.compareAndSet(false, true)) return
            registerWallpaperListener()

            scope.launch {
                wallpaperPalette.value = readWallpaperPalette()
                refreshLyricsWidgetState()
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
                val playbackWithLyrics =
                    combine(playbackRepository.playbackState, lyricsFlow) { playback, lyrics -> playback to lyrics }

                val snapshotFlow =
                    combine(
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

                launch {
                    snapshotFlow.collect { snapshot ->
                        latest = snapshot
                        pushToLaunchers(snapshot)
                    }
                }
                launch { manualRefresh.collect { pushToLaunchers(latest ?: WidgetSnapshotStore.load(context)) } }
            }
        }

        fun requestImmediateRefresh() {
            start()
            scope.launch {
                refreshLyricsWidgetState()
                manualRefresh.emit(Unit)
            }
        }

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

        private suspend fun pushToLaunchers(snapshot: WidgetStateSnapshot) {
            val manager = AppWidgetManager.getInstance(context)
            val ids =
                CliBeatsWidgetComponents.all(context)
                    .flatMap { component -> manager.getAppWidgetIds(component).toList() }
                    .distinct()
            // No widget on the home screen: nothing to draw or save while music plays.
            if (ids.isEmpty()) return
            WidgetSnapshotStore.save(context, snapshot)

            val artwork = loadArtworkIfChanged(snapshot.artworkUrl)
            val assetKey = snapshot.toVisualAssetKey(snapshot.accentArgb)
            val assets =
                if (cachedAssetKey == assetKey && cachedBackdropBitmap != null) {
                    WidgetVisualAssets(
                        backdrop = cachedBackdropBitmap!!,
                        framedArtwork = cachedFramedArtwork,
                    )
                } else {
                    WidgetBackdropRenderer.render(
                        artwork = artwork,
                        snapshot = snapshot,
                    ).also { rendered ->
                        cachedAssetKey = assetKey
                        cachedBackdropBitmap = rendered.backdrop
                        cachedFramedArtwork = rendered.framedArtwork
                    }
                }

            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val views = CliBeatsWidgetRenderer.buildResponsive(context, snapshot, assets, options, id)
                manager.updateAppWidget(id, views)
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
                AudioOutput.Kind.PHONE -> "SPEAKER"
                AudioOutput.Kind.WIRED -> "WIRED"
                AudioOutput.Kind.BLUETOOTH -> output.name.ifBlank { "BT" }.take(OUTPUT_MAX_CHARS).uppercase()
                AudioOutput.Kind.OTHER -> output.name.ifBlank { "EXT" }.take(OUTPUT_MAX_CHARS).uppercase()
            }
    }

internal fun AudioOutput.toWidgetOutputIcon(): WidgetOutputIcon =
    when (kind) {
        AudioOutput.Kind.BLUETOOTH -> WidgetOutputIcon.BLUETOOTH
        AudioOutput.Kind.WIRED -> WidgetOutputIcon.HEADPHONES
        AudioOutput.Kind.PHONE, AudioOutput.Kind.OTHER -> WidgetOutputIcon.SPEAKER
    }
