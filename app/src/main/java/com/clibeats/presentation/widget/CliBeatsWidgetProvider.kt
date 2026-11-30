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
        if (intent.action != ACTION_SEEK) {
            super.onReceive(context, intent)
        } else {
            seek(context, intent)
        }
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
        val cached = WidgetSnapshotStore.load(context)
        val fallbackAssets = WidgetBackdropRenderer.render(artwork = null, snapshot = cached)
        appWidgetIds.forEach { id ->
            val options = appWidgetManager.getAppWidgetOptions(id)
            val views = CliBeatsWidgetRenderer.buildResponsive(context, cached, fallbackAssets, options)
            appWidgetManager.updateAppWidget(id, views)
        }

        runCatching {
            widgetEntryPoint(context).widgetUpdateCoordinator().requestImmediateRefresh()
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    private fun widgetEntryPoint(context: Context): WidgetEntryPoint =
        EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)

    companion object {
        internal const val ACTION_SEEK = "com.clibeats.action.WIDGET_SEEK"
        private const val SEEK_RESTORE_TIMEOUT_MS = 5_000L
    }
}
