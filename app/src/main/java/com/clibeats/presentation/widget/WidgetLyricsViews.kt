package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.clibeats.R
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.roundToInt

private const val INLINE_LYRICS_MIN_HEIGHT_DP = 132
private const val INLINE_LYRICS_FONT_SCALE_PADDING_DP = 28f

private fun inlineLyricsMinHeightDp(context: Context): Int {
    val extraFontScale = (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)
    return (INLINE_LYRICS_MIN_HEIGHT_DP + extraFontScale * INLINE_LYRICS_FONT_SCALE_PADDING_DP).roundToInt()
}

internal fun bindMediumPreview(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
    heightDp: Int,
) {
    // On short launchers the lyric takes the waveform slot, preserving metadata and controls.
    val showWaveform =
        !snapshot.trackId.isNullOrBlank() && snapshot.durationMs > 0L &&
            (!snapshot.hasLyric || heightDp >= inlineLyricsMinHeightDp(context))
    views.setViewVisibility(R.id.widget_waveform_row, if (showWaveform) View.VISIBLE else View.GONE)
    bindLyricPreview(views, snapshot, colors)
}

internal fun lyricsToggleIntent(
    context: Context,
    widgetId: Int,
): PendingIntent? {
    val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider ?: return null
    val intent =
        Intent(CliBeatsWidgetProvider.ACTION_TOGGLE_LYRICS)
            .setComponent(provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    return PendingIntent.getBroadcast(context, widgetId, intent, PendingIntent.FLAG_IMMUTABLE)
}

internal fun bindLyricsToggle(
    context: Context,
    views: RemoteViews,
    widgetId: Int,
    focused: Boolean,
    colors: WidgetColors,
) {
    val pending = lyricsToggleIntent(context, widgetId) ?: return
    val label = if (focused) R.string.widget_show_player else R.string.widget_show_lyrics

    val icon = if (focused) R.drawable.ic_widget_close else R.drawable.ic_widget_lyrics
    views.setImageViewResource(R.id.widget_btn_lyrics, icon)
    views.setContentDescription(R.id.widget_btn_lyrics, context.getText(label))
    views.setInt(R.id.widget_btn_lyrics, "setColorFilter", colors.secondaryText)
    views.setOnClickPendingIntent(R.id.widget_btn_lyrics, pending)
}

internal fun bindLyricsMode(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
    roomy: Boolean,
) {
    views.setTextColor(R.id.widget_lyric_current, restLyricColor(colors.primaryText, snapshot.isLightTheme))
    val line =
        when {
            snapshot.hasLyric -> lyricText(snapshot, colors)
            snapshot.lyricsLoading -> context.getText(R.string.widget_loading_lyrics)
            else -> context.getText(R.string.widget_no_synced_lyrics)
        }
    views.setTextViewText(R.id.widget_lyric_current, line)
    // On a short cell the next line would steal the height the sung line needs, so it only shows
    // when the card actually has room for two lines.
    val showNext = roomy && snapshot.lyricNext.isNotBlank()
    views.setViewVisibility(R.id.widget_lyric_next, if (showNext) View.VISIBLE else View.GONE)
    views.setTextColor(R.id.widget_lyric_next, colors.secondaryText)
    views.setTextViewText(R.id.widget_lyric_next, snapshot.lyricNext)
}

internal fun bindLyricPreview(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    val visible = snapshot.hasLyric
    views.setViewVisibility(R.id.widget_lyric_preview, if (visible) View.VISIBLE else View.GONE)
    if (visible) views.setTextViewText(R.id.widget_lyric_preview, lyricText(snapshot, colors))
}

internal fun lyricText(
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
): CharSequence =
    widgetLyricText(
        line = snapshot.lyricLine,
        sung = snapshot.lyricSungChars,
        sungColor = sungLyricColor(colors.accentText, snapshot.isLightTheme),
        restColor = restLyricColor(colors.primaryText, snapshot.isLightTheme),
    )

internal val WidgetStateSnapshot.isLightTheme: Boolean
    get() = themeMode == CliBeatsThemeMode.LIGHT
