package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

class CliBeatsCompactWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsMiniWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsSmallWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsLargeWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsKvaesitsoWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsKvaesitsoCompactWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsKvaesitsoLargeWidgetProvider : CliBeatsWidgetProvider()

/** Ultra-low-power OLED Battery Saver widget: strictly event-driven, zero periodic/waveform/lyric updates. */
class CliBeatsEcoWidgetProvider : CliBeatsWidgetProvider()

object CliBeatsWidgetComponents {
    private val kvaesitsoProviderNames =
        setOf(
            CliBeatsKvaesitsoWidgetProvider::class.java.name,
            CliBeatsKvaesitsoCompactWidgetProvider::class.java.name,
            CliBeatsKvaesitsoLargeWidgetProvider::class.java.name,
        )

    fun eco(context: Context): ComponentName = ComponentName(context, CliBeatsEcoWidgetProvider::class.java)

    fun standard(context: Context): List<ComponentName> =
        listOf(
            ComponentName(context, CliBeatsWidgetProvider::class.java),
            ComponentName(context, CliBeatsMiniWidgetProvider::class.java),
            ComponentName(context, CliBeatsSmallWidgetProvider::class.java),
            ComponentName(context, CliBeatsCompactWidgetProvider::class.java),
            ComponentName(context, CliBeatsLargeWidgetProvider::class.java),
            ComponentName(context, CliBeatsKvaesitsoWidgetProvider::class.java),
            ComponentName(context, CliBeatsKvaesitsoCompactWidgetProvider::class.java),
            ComponentName(context, CliBeatsKvaesitsoLargeWidgetProvider::class.java),
        )

    fun all(context: Context): List<ComponentName> = standard(context) + eco(context)

    internal fun isKvaesitso(
        context: Context,
        widgetId: Int,
    ): Boolean =
        widgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
            runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider?.className }
                .getOrNull() in kvaesitsoProviderNames
}
