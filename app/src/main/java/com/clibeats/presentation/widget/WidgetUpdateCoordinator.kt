@file:Suppress("ForbiddenImport", "LongParameterList")

package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.toArgb
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.AudioOutput
import com.clibeats.domain.model.PlaybackState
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private const val WIDGET_DEBOUNCE_MS = 250L
private const val OUTPUT_MAX_CHARS = 12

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
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val started = AtomicBoolean(false)
        private val manualRefresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        private var cachedArtworkUrl: String? = null
        private var cachedArtworkBitmap: Bitmap? = null
        private var cachedAssetKey: WidgetVisualAssetKey? = null
        private var cachedBackdropBitmap: Bitmap? = null
        private var cachedFramedArtwork: Bitmap? = null

        @OptIn(FlowPreview::class)
        fun start() {
            if (!started.compareAndSet(false, true)) return

            scope.launch {
                val likedIdsFlow = libraryRepository.getLikedSongs().map { list -> list.mapTo(HashSet()) { it.id } }
                val themeConfigFlow =
                    combine(
                        appPreferences.themeMode,
                        appPreferences.accentColorName,
                        appPreferences.widgetStyle,
                    ) { mode, accent, style -> Triple(mode, accent, style) }

                val snapshotFlow =
                    combine(
                        playbackRepository.playbackState,
                        likedIdsFlow,
                        audioOutputMonitor.current,
                        themeConfigFlow,
                    ) { playback, likedIds, output, (modeName, accentName, widgetStyle) ->
                        buildSnapshot(playback, likedIds, output, modeName, accentName, widgetStyle)
                    }
                        .distinctUntilChanged { a, b -> a.toRenderKey() == b.toRenderKey() }
                        .debounce(WIDGET_DEBOUNCE_MS)

                launch { snapshotFlow.collect { snapshot -> pushToLaunchers(snapshot) } }
                launch { manualRefresh.collect { pushToLaunchers(WidgetSnapshotStore.load(context)) } }
            }
        }

        fun requestImmediateRefresh() {
            manualRefresh.tryEmit(Unit)
        }

        private fun buildSnapshot(
            playback: PlaybackState,
            likedIds: Set<String>,
            output: AudioOutput,
            modeName: String,
            accentName: String,
            widgetStyle: WidgetStyle,
        ): WidgetStateSnapshot {
            val track = playback.currentTrack
            val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val systemDark = nightMask == Configuration.UI_MODE_NIGHT_YES
            val storedMode = CliBeatsThemeMode.entries.firstOrNull { it.name == modeName } ?: CliBeatsThemeMode.DARK
            val resolvedMode = storedMode.resolve(systemDark)
            val accentArgb = Accent.fromStored(accentName).color.toArgb()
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
                themeModeName = resolvedMode.name,
                accentArgb = accentArgb,
                widgetStyleName = widgetStyle.name,
                positionMs = playback.positionMs,
                durationMs = playback.durationMs,
            )
        }

        private suspend fun pushToLaunchers(snapshot: WidgetStateSnapshot) {
            WidgetSnapshotStore.save(context, snapshot)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CliBeatsWidgetProvider::class.java))
            if (ids.isEmpty()) return

            val artwork = loadArtworkIfChanged(snapshot.artworkUrl)
            val assetKey = snapshot.toVisualAssetKey(snapshot.accentArgb)
            val assets =
                if (cachedAssetKey == assetKey && cachedBackdropBitmap != null) {
                    val waveform =
                        snapshot.trackId?.takeIf { it.isNotBlank() }?.let {
                            WidgetBackdropRenderer.renderWaveformBar(
                                trackKey = it,
                                progressFraction = snapshot.progressFraction,
                                accentArgb = snapshot.accentArgb,
                                themeMode = snapshot.themeMode,
                                isPlaying = snapshot.isPlaying,
                            )
                        }
                    WidgetVisualAssets(
                        backdrop = cachedBackdropBitmap!!,
                        framedArtwork = cachedFramedArtwork,
                        waveformBar = waveform,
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
                val views = CliBeatsWidgetRenderer.buildResponsive(context, snapshot, assets, options)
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
