package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

open class CliBeatsWidgetProvider : AppWidgetProvider() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun widgetUpdateCoordinator(): WidgetUpdateCoordinator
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
            val entryPoint =
                EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    WidgetEntryPoint::class.java,
                )
            entryPoint.widgetUpdateCoordinator().requestImmediateRefresh()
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
}
