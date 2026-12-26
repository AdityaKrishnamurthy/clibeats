package com.clibeats.presentation.widget

import android.content.ComponentName
import android.content.Context

class CliBeatsCompactWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsMiniWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsSmallWidgetProvider : CliBeatsWidgetProvider()

class CliBeatsLargeWidgetProvider : CliBeatsWidgetProvider()

/** Ultra-low-power OLED Battery Saver widget: strictly event-driven, zero periodic/waveform/lyric updates. */
class CliBeatsEcoWidgetProvider : CliBeatsWidgetProvider()

object CliBeatsWidgetComponents {
    fun eco(context: Context): ComponentName = ComponentName(context, CliBeatsEcoWidgetProvider::class.java)

    fun standard(context: Context): List<ComponentName> =
        listOf(
            ComponentName(context, CliBeatsWidgetProvider::class.java),
            ComponentName(context, CliBeatsMiniWidgetProvider::class.java),
            ComponentName(context, CliBeatsSmallWidgetProvider::class.java),
            ComponentName(context, CliBeatsCompactWidgetProvider::class.java),
            ComponentName(context, CliBeatsLargeWidgetProvider::class.java),
        )

    fun all(context: Context): List<ComponentName> = standard(context) + eco(context)
}
