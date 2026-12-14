@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.IdRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.clibeats.R
import com.clibeats.playback.service.PlaybackService
import com.clibeats.presentation.player.contrastRatio
import com.clibeats.presentation.player.readableTextColor
import com.clibeats.presentation.theme.CliBeatsThemeMode

private const val REQ_PLAY_PAUSE = 4101
private const val REQ_NEXT = 4102
private const val REQ_PREV = 4103
private const val REQ_LIKE = 4104

internal fun bindControls(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    bucket: WidgetSizeBucket,
    colors: WidgetColors,
) {
    val playing = snapshot.isPlaying
    bindPrimaryPill(views, R.id.widget_btn_play_pause, snapshot)
    val playIntent = playbackAction(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE)
    val icon = if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
    views.setImageViewResource(R.id.widget_btn_play_pause, icon)
    val description = if (playing) R.string.widget_pause else R.string.widget_play
    views.setContentDescription(R.id.widget_btn_play_pause, context.getText(description))
    views.setOnClickPendingIntent(R.id.widget_btn_play_pause, playIntent)

    if (bucket != WidgetSizeBucket.MINI_PILL && bucket != WidgetSizeBucket.SMALL_SQUARE) {
        views.setInt(R.id.widget_btn_prev, "setColorFilter", colors.primaryText)
        views.setInt(R.id.widget_btn_next, "setColorFilter", colors.primaryText)
        views.setOnClickPendingIntent(
            R.id.widget_btn_prev,
            playbackAction(context, PlaybackService.ACTION_WIDGET_PREV, REQ_PREV),
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            playbackAction(context, PlaybackService.ACTION_WIDGET_NEXT, REQ_NEXT),
        )
    }
    if (bucket != WidgetSizeBucket.MINI_PILL && bucket != WidgetSizeBucket.COMPACT_BAR) {
        bindLike(context, views, snapshot.isLiked, colors)
    }
}

internal fun bindResume(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
) {
    bindPrimaryPill(views, R.id.widget_btn_resume, snapshot)
    views.setOnClickPendingIntent(
        R.id.widget_btn_resume,
        playbackAction(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE),
    )
}

/**
 * Only the play/pause glyph and its label, for the echo a tap paints before the playback service has
 * reported back. A launcher hands a widget no pressed state and RemoteViews cannot animate, so the
 * icon flip is the one bit of feedback a tap can own.
 */
internal fun bindPlayingEcho(
    context: Context,
    views: RemoteViews,
    playing: Boolean,
) {
    views.setImageViewResource(
        R.id.widget_btn_play_pause,
        if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
    )
    val description = if (playing) R.string.widget_pause else R.string.widget_play
    views.setContentDescription(R.id.widget_btn_play_pause, context.getText(description))
}

private fun bindLike(
    context: Context,
    views: RemoteViews,
    liked: Boolean,
    colors: WidgetColors,
) {
    val icon = if (liked) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline
    views.setImageViewResource(R.id.widget_btn_like, icon)
    val description = if (liked) R.string.widget_unlike else R.string.widget_like
    views.setContentDescription(R.id.widget_btn_like, context.getText(description))
    views.setInt(R.id.widget_btn_like, "setColorFilter", if (liked) colors.accentText else colors.primaryText)
    views.setOnClickPendingIntent(
        R.id.widget_btn_like,
        playbackAction(context, PlaybackService.ACTION_WIDGET_TOGGLE_LIKE, REQ_LIKE),
    )
}

private fun bindPrimaryPill(
    views: RemoteViews,
    @IdRes id: Int,
    snapshot: WidgetStateSnapshot,
) {
    val lightTheme = snapshot.themeMode == CliBeatsThemeMode.LIGHT
    val ink = if (lightTheme) Color.White else Color.Black
    val accent = readableTextColor(Color(snapshot.accentArgb), listOf(ink), lightTheme)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && contrastRatio(accent, ink) >= 4.5f) {
        views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(accent.toArgb()))
        views.setInt(id, "setColorFilter", ink.toArgb())
    } else {
        // The XML pill is light on API 26–30, where RemoteViews cannot tint a background.
        views.setInt(id, "setColorFilter", Color.Black.toArgb())
    }
}

private fun playbackAction(
    context: Context,
    action: String,
    requestCode: Int,
): PendingIntent =
    PendingIntent.getForegroundService(
        context,
        requestCode,
        Intent(context, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
