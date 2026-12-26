@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.clibeats.MainActivity
import com.clibeats.R
import com.clibeats.playback.service.PlaybackService
import com.clibeats.presentation.theme.CliBeatsThemeMode

private const val ECO_REQ_OPEN_APP = 4200
private const val ECO_REQ_OPEN_PLAYER = 4201
private const val ECO_REQ_PLAY_PAUSE = 4202
private const val ECO_REQ_NEXT = 4203
private const val ECO_REQ_PREV = 4204
private const val ECO_REQ_LIKE = 4205

private const val ECO_TEXT_PRIMARY_DARK = 0xFFF2F2F2.toInt()
private const val ECO_TEXT_SECONDARY_DARK = 0xFFA0A0A6.toInt()
private const val ECO_TEXT_PRIMARY_LIGHT = 0xFF111111.toInt()
private const val ECO_TEXT_SECONDARY_LIGHT = 0xFF555555.toInt()

/**
 * Renders the ultra-low-power AMOLED Battery Saver widget using pure XML vectors and zero backdrop
 * or waveform bitmaps. Updates strictly on discrete playback events (track change, play/pause,
 * favorite, audio output, or theme change).
 */
object WidgetEcoRenderer {
    fun build(
        context: Context,
        snapshot: WidgetStateSnapshot,
        framedArtwork: Bitmap?,
    ): RemoteViews {
        val isLight = snapshot.themeMode == CliBeatsThemeMode.LIGHT
        val primaryText = if (isLight) ECO_TEXT_PRIMARY_LIGHT else ECO_TEXT_PRIMARY_DARK
        val secondaryText = if (isLight) ECO_TEXT_SECONDARY_LIGHT else ECO_TEXT_SECONDARY_DARK
        val accentText = WidgetBackdropRenderer.ensureReadableAccent(snapshot.accentArgb, isLight)

        val views = RemoteViews(context.packageName, R.layout.widget_clibeats_eco)
        views.setInt(
            android.R.id.background,
            "setBackgroundResource",
            if (isLight) R.drawable.widget_eco_bg_light else R.drawable.widget_eco_bg_dark,
        )
        val railColor = if (snapshot.isPlaying) accentText else Color.argb(64, 140, 140, 150)
        views.setInt(R.id.widget_eco_rail, "setBackgroundColor", railColor)
        views.setTextColor(R.id.widget_eco_badge, accentText)
        bindOutputIcon(views, snapshot, accentText, secondaryText)

        if (framedArtwork != null && snapshot.hasTrack) {
            views.setImageViewBitmap(R.id.widget_artwork, framedArtwork)
        } else {
            views.setImageViewResource(R.id.widget_artwork, R.drawable.ic_stat_clibeats)
        }
        bindTrackInfo(context, views, snapshot, primaryText, secondaryText)
        bindControls(context, views, snapshot, isLight, primaryText, accentText)
        return views
    }

    private fun bindOutputIcon(
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        accentText: Int,
        secondaryText: Int,
    ) {
        val (iconRes, iconTint) =
            when (snapshot.outputIcon) {
                WidgetOutputIcon.BLUETOOTH -> R.drawable.ic_widget_output_bluetooth to accentText
                WidgetOutputIcon.HEADPHONES -> R.drawable.ic_widget_output_headphones to accentText
                WidgetOutputIcon.SPEAKER -> R.drawable.ic_widget_output_speaker to secondaryText
            }
        views.setImageViewResource(R.id.widget_output_icon, iconRes)
        views.setInt(R.id.widget_output_icon, "setColorFilter", iconTint)
        views.setContentDescription(
            R.id.widget_output_icon,
            snapshot.outputLabel.ifBlank { snapshot.outputIcon.name },
        )
    }

    private fun bindTrackInfo(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        primaryText: Int,
        secondaryText: Int,
    ) {
        if (snapshot.hasTrack) {
            val status = if (snapshot.isPlaying) "playing" else "paused"
            val meta = listOf(status, snapshot.codecLabel).filter { it.isNotBlank() }.joinToString(" · ")
            views.setTextViewText(R.id.widget_meta, "> $meta")
            views.setTextColor(R.id.widget_meta, secondaryText)
            val prefix = if (snapshot.isPlaying) "▸ " else "‖ "
            views.setTextViewText(R.id.widget_title, "$prefix${snapshot.title}")
            views.setTextColor(R.id.widget_title, primaryText)
            views.setTextViewText(R.id.widget_artist, snapshot.artist)
            views.setTextColor(R.id.widget_artist, secondaryText)
            if (snapshot.upNextLabel.isNotBlank()) {
                views.setViewVisibility(R.id.widget_secondary_line, View.VISIBLE)
                views.setTextViewText(R.id.widget_secondary_line, "next: ${snapshot.upNextLabel}")
                views.setTextColor(R.id.widget_secondary_line, secondaryText)
            } else {
                views.setViewVisibility(R.id.widget_secondary_line, View.GONE)
            }
            views.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context, openPlayer = true))
        } else {
            views.setTextViewText(R.id.widget_meta, "> idle · zero-poll")
            views.setTextColor(R.id.widget_meta, secondaryText)
            views.setTextViewText(R.id.widget_title, "▸ CLIBeats Eco")
            views.setTextColor(R.id.widget_title, primaryText)
            views.setTextViewText(R.id.widget_artist, "Tap play to resume")
            views.setTextColor(R.id.widget_artist, secondaryText)
            views.setViewVisibility(R.id.widget_secondary_line, View.GONE)
            views.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context, openPlayer = false))
        }
    }

    @Suppress("LongParameterList")
    private fun bindControls(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        isLight: Boolean,
        primaryText: Int,
        accentText: Int,
    ) {
        val keycapRes = if (isLight) R.drawable.widget_eco_keycap_light else R.drawable.widget_eco_keycap_dark
        views.setInt(R.id.widget_btn_prev, "setBackgroundResource", keycapRes)
        views.setInt(R.id.widget_btn_play_pause, "setBackgroundResource", keycapRes)
        views.setInt(R.id.widget_btn_next, "setBackgroundResource", keycapRes)
        views.setInt(R.id.widget_btn_like, "setBackgroundResource", keycapRes)

        views.setTextViewText(R.id.widget_btn_play_pause, if (snapshot.isPlaying) "[ ‖ PAUSE ]" else "[ ▶ PLAY ]")
        views.setTextColor(R.id.widget_btn_play_pause, accentText)
        views.setOnClickPendingIntent(
            R.id.widget_btn_play_pause,
            serviceIntent(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, ECO_REQ_PLAY_PAUSE),
        )
        views.setTextColor(R.id.widget_btn_prev, primaryText)
        views.setTextColor(R.id.widget_btn_next, primaryText)
        views.setOnClickPendingIntent(
            R.id.widget_btn_prev,
            serviceIntent(context, PlaybackService.ACTION_WIDGET_PREV, ECO_REQ_PREV),
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            serviceIntent(context, PlaybackService.ACTION_WIDGET_NEXT, ECO_REQ_NEXT),
        )
        views.setTextViewText(R.id.widget_btn_like, if (snapshot.isLiked) "♥" else "♡")
        views.setTextColor(R.id.widget_btn_like, if (snapshot.isLiked) accentText else primaryText)
        views.setOnClickPendingIntent(
            R.id.widget_btn_like,
            serviceIntent(context, PlaybackService.ACTION_WIDGET_TOGGLE_LIKE, ECO_REQ_LIKE),
        )
    }

    private fun serviceIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, PlaybackService::class.java).apply { this.action = action }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getForegroundService(context, requestCode, intent, flags)
    }

    private fun openAppIntent(
        context: Context,
        openPlayer: Boolean,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, openPlayer)
            }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(
            context,
            if (openPlayer) ECO_REQ_OPEN_PLAYER else ECO_REQ_OPEN_APP,
            intent,
            flags,
        )
    }
}
