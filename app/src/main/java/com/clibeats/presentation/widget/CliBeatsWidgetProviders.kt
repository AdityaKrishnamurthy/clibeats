package com.clibeats.presentation.widget

import android.content.ComponentName
import android.content.Context

class CliBeatsCompactWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsLargeWidgetProvider : CliBeatsWidgetProvider()

object CliBeatsWidgetComponents {
    fun all(context: Context): List<ComponentName> =
        listOf(
            ComponentName(context, CliBeatsWidgetProvider::class.java),
            ComponentName(context, CliBeatsCompactWidgetProvider::class.java),
            ComponentName(context, CliBeatsLargeWidgetProvider::class.java),
        )
}
