package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.clibeats.R

internal fun bindLyricsToggle(
    context: Context,
    views: RemoteViews,
    widgetId: Int,
    focused: Boolean,
    colors: WidgetColors,
) {
    val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider ?: return
    val intent =
        Intent(CliBeatsWidgetProvider.ACTION_TOGGLE_LYRICS)
            .setComponent(provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    val pending = PendingIntent.getBroadcast(context, widgetId, intent, PendingIntent.FLAG_IMMUTABLE)
    val label = if (focused) R.string.widget_show_player else R.string.widget_show_lyrics
    views.setContentDescription(R.id.widget_btn_lyrics, context.getText(label))
    views.setInt(R.id.widget_btn_lyrics, "setColorFilter", if (focused) colors.accentText else colors.primaryText)
    views.setOnClickPendingIntent(R.id.widget_btn_lyrics, pending)
}

internal fun bindLyricsMode(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    views.setTextColor(R.id.widget_lyric_current, colors.primaryText)
    val line =
        when {
            snapshot.hasLyric -> lyricText(snapshot, colors)
            snapshot.lyricsLoading -> context.getText(R.string.widget_loading_lyrics)
            else -> context.getText(R.string.widget_no_synced_lyrics)
        }
    views.setTextViewText(R.id.widget_lyric_current, line)
    views.setViewVisibility(R.id.widget_lyric_next, if (snapshot.lyricNext.isBlank()) View.GONE else View.VISIBLE)
    views.setTextColor(R.id.widget_lyric_next, colors.secondaryText)
    views.setTextViewText(R.id.widget_lyric_next, snapshot.lyricNext)
}

internal fun bindLyricPreview(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    views.setViewVisibility(R.id.widget_lyric_preview, if (snapshot.hasLyric) View.VISIBLE else View.GONE)
    if (snapshot.hasLyric) views.setTextViewText(R.id.widget_lyric_preview, lyricText(snapshot, colors))
}

internal fun lyricText(
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
): CharSequence = widgetLyricText(snapshot.lyricLine, snapshot.lyricSungChars, colors.accentText, colors.primaryText)
