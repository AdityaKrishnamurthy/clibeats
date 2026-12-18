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

object CliBeatsWidgetComponents {
    private val kvaesitsoProviderNames =
        setOf(
            CliBeatsKvaesitsoWidgetProvider::class.java.name,
            CliBeatsKvaesitsoCompactWidgetProvider::class.java.name,
            CliBeatsKvaesitsoLargeWidgetProvider::class.java.name,
        )

    fun all(context: Context): List<ComponentName> =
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

    internal fun isKvaesitso(
        context: Context,
        widgetId: Int,
    ): Boolean =
        widgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
            runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider?.className }
                .getOrNull() in kvaesitsoProviderNames
}
