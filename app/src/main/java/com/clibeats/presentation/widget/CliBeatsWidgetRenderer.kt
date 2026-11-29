@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.clibeats.MainActivity
import com.clibeats.R
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.playback.service.PlaybackService
import com.clibeats.presentation.player.formatTime
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.roundToInt

enum class WidgetSizeBucket {
    MINI_PILL,
    SMALL_SQUARE,
    COMPACT_BAR,
    MEDIUM_CARD,
    LARGE_CARD,
}

private data class WidgetColors(
    val primaryText: Int,
    val secondaryText: Int,
    val accentText: Int,
)

private const val MINI_MAX_HEIGHT_DP = 80
private const val COMPACT_MAX_HEIGHT_DP = 100
private const val SMALL_MAX_WIDTH_DP = 180
private const val LARGE_MIN_HEIGHT_DP = 160
private const val WAVEFORM_CHROME_DP = 84
private const val MEDIUM_WAVEFORM_HEIGHT_DP = 20
private const val LARGE_WAVEFORM_HEIGHT_DP = 30
private const val DEFAULT_WIDGET_WIDTH_DP = 250
private const val REQ_OPEN_APP = 4100
private const val REQ_PLAY_PAUSE = 4101
private const val REQ_NEXT = 4102
private const val REQ_PREV = 4103
private const val REQ_LIKE = 4104

private const val TEXT_PRIMARY_DARK = 0xFFF2F2F2.toInt()
private const val TEXT_SECONDARY_DARK = 0xFFA8A8A8.toInt()
private const val TEXT_PRIMARY_LIGHT = 0xFF111111.toInt()
private const val TEXT_SECONDARY_LIGHT = 0xFF555555.toInt()

/** Builds OEM-hardened, responsive RemoteViews across 2x1, 2x2, 4x1, 4x2, 4x3, and Idle states. */
object CliBeatsWidgetRenderer {
    fun buildResponsive(
        context: Context,
        snapshot: WidgetStateSnapshot,
        assets: WidgetVisualAssets,
        options: Bundle?,
    ): RemoteViews {
        // Build only the resolved size. Packing every bitmap variant into a RemoteViews(Map)
        // doubles/triples high-DPI waveform bytes and can exceed launcher Binder limits.
        return buildForBucket(context, snapshot, assets, resolveBucket(options), options)
    }

    internal fun resolveBucket(options: Bundle?): WidgetSizeBucket {
        if (options == null) return WidgetSizeBucket.MEDIUM_CARD
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120)
        return when {
            minH < MINI_MAX_HEIGHT_DP && minW < SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.MINI_PILL
            minH < COMPACT_MAX_HEIGHT_DP && minW >= SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.COMPACT_BAR
            minW < SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.SMALL_SQUARE
            minH >= LARGE_MIN_HEIGHT_DP -> WidgetSizeBucket.LARGE_CARD
            else -> WidgetSizeBucket.MEDIUM_CARD
        }
    }

    private fun colorsFor(snapshot: WidgetStateSnapshot): WidgetColors {
        val isLight = snapshot.themeMode == CliBeatsThemeMode.LIGHT
        return WidgetColors(
            primaryText = if (isLight) TEXT_PRIMARY_LIGHT else TEXT_PRIMARY_DARK,
            secondaryText = if (isLight) TEXT_SECONDARY_LIGHT else TEXT_SECONDARY_DARK,
            accentText = WidgetBackdropRenderer.ensureReadableAccent(snapshot.accentArgb, isLight),
        )
    }

    private fun buildForBucket(
        context: Context,
        snapshot: WidgetStateSnapshot,
        assets: WidgetVisualAssets,
        bucket: WidgetSizeBucket,
        options: Bundle?,
    ): RemoteViews {
        val colors = colorsFor(snapshot)
        if (!snapshot.hasTrack) return buildIdle(context, snapshot, assets, colors)

        val layoutId =
            when (bucket) {
                WidgetSizeBucket.MINI_PILL -> R.layout.widget_clibeats_mini
                WidgetSizeBucket.SMALL_SQUARE -> R.layout.widget_clibeats_small
                WidgetSizeBucket.COMPACT_BAR -> R.layout.widget_clibeats_compact
                WidgetSizeBucket.MEDIUM_CARD -> R.layout.widget_clibeats_medium
                WidgetSizeBucket.LARGE_CARD -> R.layout.widget_clibeats_large
            }

        val views = RemoteViews(context.packageName, layoutId)
        views.setImageViewBitmap(R.id.widget_backdrop, assets.backdrop)
        bindGlassLayers(views, snapshot, colors)
        if (assets.framedArtwork != null) {
            views.setImageViewBitmap(R.id.widget_artwork, assets.framedArtwork)
        } else {
            views.setImageViewResource(R.id.widget_artwork, R.drawable.ic_stat_clibeats)
        }

        val prefix = if (snapshot.isPlaying) "▸ " else "‖ "
        views.setTextViewText(R.id.widget_title, "$prefix${snapshot.title}")
        views.setTextColor(R.id.widget_title, colors.primaryText)

        val subtitle =
            if (bucket == WidgetSizeBucket.COMPACT_BAR && snapshot.codecLabel.isNotBlank()) {
                "${snapshot.artist} · ${snapshot.codecLabel}"
            } else {
                snapshot.artist
            }
        views.setTextViewText(R.id.widget_artist, subtitle)
        views.setTextColor(R.id.widget_artist, colors.secondaryText)

        bindOptionalHeaders(views, snapshot, bucket, colors)
        bindWaveform(context, views, snapshot, bucket, colors.secondaryText, options)
        bindControls(context, views, snapshot, bucket, colors)
        views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context, openPlayer = true))
        return views
    }

    private fun buildIdle(
        context: Context,
        snapshot: WidgetStateSnapshot,
        assets: WidgetVisualAssets,
        colors: WidgetColors,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_clibeats_idle)
        views.setImageViewBitmap(R.id.widget_backdrop, assets.backdrop)
        bindGlassLayers(views, snapshot, colors)
        views.setTextColor(R.id.widget_idle_prompt, colors.secondaryText)
        views.setTextColor(R.id.widget_idle_hint, colors.primaryText)
        views.setTextColor(R.id.widget_btn_resume, colors.accentText)

        views.setOnClickPendingIntent(
            R.id.widget_btn_resume,
            serviceActionPendingIntent(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE),
        )
        views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context, openPlayer = false))
        return views
    }

    private fun bindGlassLayers(
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        colors: WidgetColors,
    ) {
        val isFrosted = snapshot.widgetStyle == WidgetStyle.FROSTED_GLASS
        views.setViewVisibility(R.id.widget_grain, if (isFrosted) View.VISIBLE else View.GONE)
        views.setImageViewResource(
            R.id.widget_rim,
            if (snapshot.themeMode == CliBeatsThemeMode.LIGHT) {
                R.drawable.widget_glass_rim_light
            } else {
                R.drawable.widget_glass_rim_dark
            },
        )
        val accentBarColor = if (snapshot.isPlaying) colors.accentText else Color.TRANSPARENT
        views.setInt(R.id.widget_accent_bar, "setBackgroundColor", accentBarColor)
    }

    private fun bindOptionalHeaders(
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        bucket: WidgetSizeBucket,
        colors: WidgetColors,
    ) {
        if (bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD || bucket == WidgetSizeBucket.SMALL_SQUARE) {
            val prompt = if (snapshot.isPlaying) "> now_playing" else "> paused"
            views.setTextViewText(R.id.widget_prompt, prompt)
            views.setTextColor(R.id.widget_prompt, colors.secondaryText)
        }
        if (bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD) {
            views.setTextViewText(R.id.widget_output_badge, "[ ${snapshot.outputLabel} ]")
            views.setTextColor(R.id.widget_output_badge, colors.secondaryText)

            val metaLine =
                listOf(snapshot.sourceLabel, snapshot.codecLabel)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            if (metaLine.isNotBlank()) {
                views.setViewVisibility(R.id.widget_meta, View.VISIBLE)
                views.setTextViewText(R.id.widget_meta, "[$metaLine]")
                views.setTextColor(R.id.widget_meta, colors.accentText)
            } else {
                views.setViewVisibility(R.id.widget_meta, View.GONE)
            }
        }
        if (bucket == WidgetSizeBucket.LARGE_CARD) {
            views.setTextViewText(R.id.widget_secondary_line, "next: ${snapshot.upNextLabel.ifBlank { "queue end" }}")
            views.setTextColor(R.id.widget_secondary_line, colors.secondaryText)
        }
    }

    private fun bindWaveform(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        bucket: WidgetSizeBucket,
        secondaryText: Int,
        options: Bundle?,
    ) {
        if (bucket != WidgetSizeBucket.MEDIUM_CARD && bucket != WidgetSizeBucket.LARGE_CARD) return
        val trackSeed = snapshot.trackId.orEmpty()
        if (trackSeed.isBlank() || snapshot.durationMs <= 0L) {
            views.setViewVisibility(R.id.widget_waveform_row, View.GONE)
            return
        }

        val isLarge = bucket == WidgetSizeBucket.LARGE_CARD
        val widthPx = widgetWaveformWidthPx(context, options)
        val heightDp = if (isLarge) LARGE_WAVEFORM_HEIGHT_DP else MEDIUM_WAVEFORM_HEIGHT_DP
        val heightPx = (heightDp * context.resources.displayMetrics.density).roundToInt()
        val waveformBitmap =
            WidgetWaveformRenderer.render(
                trackSeed = trackSeed,
                progressFraction = snapshot.progressFraction,
                accentArgb = snapshot.accentArgb,
                themeMode = snapshot.themeMode,
                isPlaying = snapshot.isPlaying,
                widthPx = widthPx,
                heightPx = heightPx,
                barCount =
                    if (isLarge) {
                        WidgetWaveformRenderer.largeBarCount(widthPx)
                    } else {
                        WidgetWaveformRenderer.mediumBarCount(widthPx)
                    },
            )

        views.setViewVisibility(R.id.widget_waveform_row, View.VISIBLE)
        views.setImageViewBitmap(R.id.widget_waveform, waveformBitmap)
        views.setTextViewText(R.id.widget_time_elapsed, formatTime(snapshot.positionMs))
        views.setTextColor(R.id.widget_time_elapsed, secondaryText)
        views.setTextViewText(R.id.widget_time_total, formatTime(snapshot.durationMs))
        views.setTextColor(R.id.widget_time_total, secondaryText)
    }

    private fun widgetWaveformWidthPx(
        context: Context,
        options: Bundle?,
    ): Int {
        val density = context.resources.displayMetrics.density
        val widgetWidthDp =
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, DEFAULT_WIDGET_WIDTH_DP)
                ?: DEFAULT_WIDGET_WIDTH_DP
        return ((widgetWidthDp - WAVEFORM_CHROME_DP).coerceAtLeast(160) * density).roundToInt()
    }

    private fun bindControls(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        bucket: WidgetSizeBucket,
        colors: WidgetColors,
    ) {
        val isWide = bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD
        val playLabel =
            when {
                isWide && snapshot.isPlaying -> "[ ‖ PAUSE ]"
                isWide -> "[ ▶ PLAY ]"
                snapshot.isPlaying -> "[ ‖ ]"
                else -> "[ ▶ ]"
            }
        views.setTextViewText(R.id.widget_btn_play_pause, playLabel)
        views.setTextColor(R.id.widget_btn_play_pause, colors.accentText)
        views.setOnClickPendingIntent(
            R.id.widget_btn_play_pause,
            serviceActionPendingIntent(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE),
        )

        if (bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD || bucket == WidgetSizeBucket.COMPACT_BAR) {
            views.setTextColor(R.id.widget_btn_prev, colors.primaryText)
            views.setTextColor(R.id.widget_btn_next, colors.primaryText)
            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                serviceActionPendingIntent(context, PlaybackService.ACTION_WIDGET_PREV, REQ_PREV),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                serviceActionPendingIntent(context, PlaybackService.ACTION_WIDGET_NEXT, REQ_NEXT),
            )
        }

        if (bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD || bucket == WidgetSizeBucket.SMALL_SQUARE) {
            views.setTextViewText(R.id.widget_btn_like, if (snapshot.isLiked) "[ ♥ ]" else "[ ♡ ]")
            views.setTextColor(R.id.widget_btn_like, if (snapshot.isLiked) colors.accentText else colors.primaryText)
            views.setOnClickPendingIntent(
                R.id.widget_btn_like,
                serviceActionPendingIntent(context, PlaybackService.ACTION_WIDGET_TOGGLE_LIKE, REQ_LIKE),
            )
        }
    }

    private fun serviceActionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, PlaybackService::class.java).apply { this.action = action }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getForegroundService(context, requestCode, intent, flags)
    }

    private fun openAppPendingIntent(
        context: Context,
        openPlayer: Boolean,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, openPlayer)
            }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, REQ_OPEN_APP, intent, flags)
    }
}
