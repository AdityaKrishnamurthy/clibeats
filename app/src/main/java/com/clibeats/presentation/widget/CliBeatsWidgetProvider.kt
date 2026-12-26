package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.clibeats.domain.repository.PlaybackRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

open class CliBeatsWidgetProvider : AppWidgetProvider() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun widgetUpdateCoordinator(): WidgetUpdateCoordinator

        fun playbackRepository(): PlaybackRepository
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            ACTION_SEEK -> seek(context, intent)
            ACTION_TOGGLE_LYRICS -> toggleLyrics(context, intent)
            else -> super.onReceive(context, intent)
        }
    }

    private fun toggleLyrics(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val manager = AppWidgetManager.getInstance(context)
        if (manager.getAppWidgetInfo(id)?.provider != intent.component) return
        val focused = manager.getAppWidgetOptions(id).getBoolean(OPTION_LYRICS_FOCUSED)
        manager.updateAppWidgetOptions(id, Bundle().apply { putBoolean(OPTION_LYRICS_FOCUSED, !focused) })
        widgetEntryPoint(context).widgetUpdateCoordinator().requestImmediateRefresh()
    }

    private fun seek(
        context: Context,
        intent: Intent,
    ) {
        val (trackId, rawPercent) = intent.data?.pathSegments?.takeIf { it.size == 2 } ?: return
        val percent = rawPercent.toIntOrNull()?.takeIf { it in 0 until 100 } ?: return
        val result = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                val playback = widgetEntryPoint(context).playbackRepository()
                withTimeoutOrNull(SEEK_RESTORE_TIMEOUT_MS) {
                    playback.awaitRestored()
                    val state = playback.playbackState.value
                    val track = state.currentTrack
                    val duration = state.durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0
                    if (track?.id == trackId && duration > 0) playback.seekTo(duration * percent / 100)
                }
            } finally {
                result.finish()
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val coordinator = runCatching { widgetEntryPoint(context).widgetUpdateCoordinator() }.getOrNull()
        if (coordinator == null || !coordinator.hasCachedSnapshot()) {
            val cached = WidgetSnapshotStore.load(context)
            if (this is CliBeatsEcoWidgetProvider) {
                appWidgetIds.forEach { id ->
                    val views = WidgetEcoRenderer.build(context, cached, framedArtwork = null)
                    appWidgetManager.updateAppWidget(id, views)
                }
            } else {
                // A placeholder until the coordinator supplies the cover: render the real glass treatment so
                // the card never shows the frosted wash and then swap.
                val fallbackAssets = WidgetBackdropRenderer.render(artwork = null, snapshot = cached)
                appWidgetIds.forEach { id ->
                    val options = appWidgetManager.getAppWidgetOptions(id)
                    val views = CliBeatsWidgetRenderer.buildResponsive(context, cached, fallbackAssets, options, id)
                    appWidgetManager.updateAppWidget(id, views)
                }
            }
        }
        coordinator?.requestImmediateRefresh()
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        // Options change when the widget is resized and when lyrics mode toggles. Re-laying out from a
        // freshly rendered fallback would flash a card without its cover, so let the coordinator
        // rebuild from the images it already has for this track.
        runCatching {
            widgetEntryPoint(context).widgetUpdateCoordinator().requestImmediateRefresh()
        }
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        super.onDeleted(context, appWidgetIds)
        widgetEntryPoint(context).widgetUpdateCoordinator().requestImmediateRefresh()
    }

    private fun widgetEntryPoint(context: Context): WidgetEntryPoint =
        EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)

    companion object {
        internal const val ACTION_SEEK = "com.clibeats.action.WIDGET_SEEK"
        internal const val ACTION_TOGGLE_LYRICS = "com.clibeats.action.WIDGET_TOGGLE_LYRICS"
        internal const val OPTION_LYRICS_FOCUSED = "com.clibeats.widget.lyrics_focused"
        private const val SEEK_RESTORE_TIMEOUT_MS = 5_000L
    }
}
