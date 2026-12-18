@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.util.SizeF
import androidx.core.os.BundleCompat
import com.clibeats.R

internal fun resolveSize(
    context: Context,
    options: Bundle?,
): SizeF {
    // Build only the resolved size. Packing every bitmap variant into a RemoteViews(Map)
    // doubles/triples high-DPI waveform bytes and can exceed launcher Binder limits.
    val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val minWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) ?: 250
    val minHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120) ?: 120
    val maxWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth) ?: minWidth
    val maxHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight) ?: minHeight
    val sizes =
        options?.let {
            BundleCompat.getParcelableArrayList(it, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
        }
    return if (landscape) {
        sizes?.maxByOrNull { it.width } ?: SizeF(maxWidth.toFloat(), minHeight.toFloat())
    } else {
        sizes?.minByOrNull { it.width } ?: SizeF(minWidth.toFloat(), maxHeight.toFloat())
    }
}

private const val KVAESITSO_HOST_PADDING_DP = 16f
private const val MIN_KVAESITSO_WIDTH_DP = 110f
private const val MIN_KVAESITSO_HEIGHT_DP = 48f

internal fun adjustSizeForHost(
    size: SizeF,
    kvaesitso: Boolean,
): SizeF =
    if (!kvaesitso) {
        size
    } else {
        // Kvaesitso pads AppWidgetHostView by 8dp on all sides while reporting the unpadded outer size.
        SizeF(
            (size.width - KVAESITSO_HOST_PADDING_DP).coerceAtLeast(MIN_KVAESITSO_WIDTH_DP),
            (size.height - KVAESITSO_HOST_PADDING_DP).coerceAtLeast(MIN_KVAESITSO_HEIGHT_DP),
        )
    }

internal fun widgetLayout(
    bucket: WidgetSizeBucket,
    lyricsOnly: Boolean,
): Int =
    when {
        lyricsOnly -> R.layout.widget_clibeats_lyrics
        else ->
            when (bucket) {
                WidgetSizeBucket.MINI_PILL -> R.layout.widget_clibeats_mini
                WidgetSizeBucket.SMALL_SQUARE -> R.layout.widget_clibeats_small
                WidgetSizeBucket.COMPACT_BAR -> R.layout.widget_clibeats_compact
                WidgetSizeBucket.MEDIUM_CARD -> R.layout.widget_clibeats_medium
                WidgetSizeBucket.LARGE_CARD -> R.layout.widget_clibeats_large
            }
    }
