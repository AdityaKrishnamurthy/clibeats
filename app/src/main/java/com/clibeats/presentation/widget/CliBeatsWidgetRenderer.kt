@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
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
private const val LARGE_MIN_HEIGHT_DP = 184
private const val SHORT_CARD_HEIGHT_DP = 132
private const val MINI_ARTWORK_WIDTH_DP = 144
private const val MEDIUM_WAVEFORM_HEIGHT_DP = 20
private const val LARGE_WAVEFORM_HEIGHT_DP = 30
private const val REQ_OPEN_APP = 4100
private const val REQ_PLAY_PAUSE = 4101
private const val REQ_NEXT = 4102
private const val REQ_PREV = 4103
private const val REQ_LIKE = 4104
private const val REQ_SEEK = 4105
private const val REQ_OPEN_PLAYER = 4106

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
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val minWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) ?: 250
        val minHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120) ?: 120
        val maxWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth) ?: minWidth
        val maxHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight) ?: minHeight
        val sizes =
            options?.let {
                BundleCompat.getParcelableArrayList(it, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            }
        val size =
            if (landscape) {
                sizes?.maxByOrNull { it.width } ?: SizeF(maxWidth.toFloat(), minHeight.toFloat())
            } else {
                sizes?.minByOrNull { it.width } ?: SizeF(minWidth.toFloat(), maxHeight.toFloat())
            }
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        return buildForBucket(context, snapshot, assets, width, height)
    }

    internal fun resolveBucket(
        width: Int,
        height: Int,
    ): WidgetSizeBucket =
        when {
            height < MINI_MAX_HEIGHT_DP && width < SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.MINI_PILL
            height < COMPACT_MAX_HEIGHT_DP && width >= SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.COMPACT_BAR
            width < SMALL_MAX_WIDTH_DP -> WidgetSizeBucket.SMALL_SQUARE
            height >= LARGE_MIN_HEIGHT_DP -> WidgetSizeBucket.LARGE_CARD
            else -> WidgetSizeBucket.MEDIUM_CARD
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
        widthDp: Int,
        heightDp: Int,
    ): RemoteViews {
        val bucket = resolveBucket(widthDp, heightDp)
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
        val showArtwork = bucket != WidgetSizeBucket.MINI_PILL || widthDp >= MINI_ARTWORK_WIDTH_DP
        views.setViewVisibility(R.id.widget_artwork, if (showArtwork) View.VISIBLE else View.GONE)

        val prefix = if (snapshot.isPlaying) "▸ " else "‖ "
        views.setTextViewText(R.id.widget_title, "$prefix${snapshot.title}")
        views.setTextColor(R.id.widget_title, colors.primaryText)

        val subtitle = subtitleFor(snapshot, bucket, colors)
        views.setTextViewText(R.id.widget_artist, subtitle)
        views.setTextColor(R.id.widget_artist, colors.secondaryText)

        bindOptionalHeaders(views, snapshot, bucket, colors, heightDp)
        bindWaveform(context, views, snapshot, bucket, widthDp)
        bindControls(context, views, snapshot, bucket, colors)
        views.setOnClickPendingIntent(R.id.widget_root, WidgetActions.openApp(context, openPlayer = true))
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
            WidgetActions.service(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE),
        )
        views.setOnClickPendingIntent(R.id.widget_root, WidgetActions.openApp(context, openPlayer = false))
        return views
    }

    private fun bindGlassLayers(
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        colors: WidgetColors,
    ) {
        val isFrosted = snapshot.widgetStyle == WidgetStyle.FROSTED_GLASS
        views.setViewVisibility(R.id.widget_grain, if (isFrosted) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_rim, if (isFrosted) View.VISIBLE else View.GONE)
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
        heightDp: Int,
    ) {
        val shortCard = bucket == WidgetSizeBucket.MEDIUM_CARD && heightDp < SHORT_CARD_HEIGHT_DP
        val showsHeader =
            bucket == WidgetSizeBucket.MEDIUM_CARD ||
                bucket == WidgetSizeBucket.LARGE_CARD ||
                bucket == WidgetSizeBucket.SMALL_SQUARE
        if (showsHeader) {
            views.setViewVisibility(R.id.widget_prompt, if (shortCard) View.GONE else View.VISIBLE)
            val prompt = if (snapshot.isPlaying) "> now_playing" else "> paused"
            views.setTextViewText(R.id.widget_prompt, prompt)
            views.setTextColor(R.id.widget_prompt, colors.secondaryText)
        }
        val showsTrackDetails = bucket == WidgetSizeBucket.MEDIUM_CARD || bucket == WidgetSizeBucket.LARGE_CARD
        if (showsTrackDetails) {
            bindOutputIcon(views, snapshot, colors.accentText, colors.secondaryText, shortCard)

            bindMetaRow(
                views,
                snapshot,
                colors,
                showMeta = !shortCard,
                lyricRow = bucket == WidgetSizeBucket.MEDIUM_CARD,
            )
        }
        if (bucket == WidgetSizeBucket.LARGE_CARD) {
            bindLargeLyrics(views, snapshot, colors)
            views.setTextViewText(
                R.id.widget_secondary_line,
                "next: ${snapshot.upNextLabel.ifBlank { "queue end" }}",
            )
            views.setTextColor(R.id.widget_secondary_line, colors.secondaryText)
        }
    }

    private fun bindWaveform(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        bucket: WidgetSizeBucket,
        widthDp: Int,
    ) {
        if (bucket != WidgetSizeBucket.MEDIUM_CARD && bucket != WidgetSizeBucket.LARGE_CARD) return
        if (snapshot.trackId.isNullOrBlank() || snapshot.durationMs <= 0L) {
            views.setViewVisibility(R.id.widget_waveform_row, View.GONE)
            return
        }

        val isLarge = bucket == WidgetSizeBucket.LARGE_CARD
        val density = context.resources.displayMetrics.density
        val waveformWidthDp = WidgetWaveformRenderer.contentWidthDp(widthDp)
        val widthPx = (waveformWidthDp * density).roundToInt()
        val heightDp = if (isLarge) LARGE_WAVEFORM_HEIGHT_DP else MEDIUM_WAVEFORM_HEIGHT_DP
        val heightPx = (heightDp * density).roundToInt()
        val barCount = WidgetWaveformRenderer.barCount(waveformWidthDp, isLarge)
        val waveformBitmap = WidgetWaveformRenderer.render(snapshot, widthPx, heightPx, barCount)
        val secondaryText = colorsFor(snapshot).secondaryText

        views.setViewVisibility(R.id.widget_waveform_row, View.VISIBLE)
        views.setImageViewBitmap(R.id.widget_waveform, waveformBitmap)
        views.setTextViewText(R.id.widget_time_elapsed, formatTime(snapshot.positionMs))
        views.setTextColor(R.id.widget_time_elapsed, secondaryText)
        views.setTextViewText(R.id.widget_time_total, formatTime(snapshot.durationMs))
        views.setTextColor(R.id.widget_time_total, secondaryText)
        bindSeekTargets(context, views, snapshot, waveformWidthDp)
    }

    private fun bindSeekTargets(
        context: Context,
        views: RemoteViews,
        snapshot: WidgetStateSnapshot,
        widthDp: Int,
    ) {
        val id = snapshot.trackId ?: return
        views.removeAllViews(R.id.widget_waveform_seek_targets)
        for (percent in widgetSeekTargets(widthDp)) {
            val time = formatTime(snapshot.durationMs * percent / 100)
            val target = RemoteViews(context.packageName, R.layout.widget_waveform_seek_target)
            target.setContentDescription(
                R.id.widget_waveform_seek_target,
                context.getString(R.string.widget_seek_to, time),
            )
            target.setOnClickPendingIntent(R.id.widget_waveform_seek_target, WidgetActions.seek(context, id, percent))
            views.addView(R.id.widget_waveform_seek_targets, target)
        }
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
            WidgetActions.service(context, PlaybackService.ACTION_WIDGET_PLAY_PAUSE, REQ_PLAY_PAUSE),
        )

        val showsTransport =
            bucket == WidgetSizeBucket.MEDIUM_CARD ||
                bucket == WidgetSizeBucket.LARGE_CARD ||
                bucket == WidgetSizeBucket.COMPACT_BAR
        if (showsTransport) {
            bindTransport(context, views, colors)
        }
        val showsLike =
            bucket == WidgetSizeBucket.MEDIUM_CARD ||
                bucket == WidgetSizeBucket.LARGE_CARD ||
                bucket == WidgetSizeBucket.SMALL_SQUARE
        if (showsLike) {
            bindLike(context, views, snapshot, colors)
        }
    }
}

internal fun widgetSeekTargets(widthDp: Int): List<Int> {
    val count = (widthDp / 32).coerceIn(3, 8)
    return List(count) { segment -> (segment * 95.0 / (count - 1)).roundToInt() }
}

private fun bindTransport(
    context: Context,
    views: RemoteViews,
    colors: WidgetColors,
) {
    views.setTextColor(R.id.widget_btn_prev, colors.primaryText)
    views.setTextColor(R.id.widget_btn_next, colors.primaryText)
    views.setOnClickPendingIntent(
        R.id.widget_btn_prev,
        WidgetActions.service(context, PlaybackService.ACTION_WIDGET_PREV, REQ_PREV),
    )
    views.setOnClickPendingIntent(
        R.id.widget_btn_next,
        WidgetActions.service(context, PlaybackService.ACTION_WIDGET_NEXT, REQ_NEXT),
    )
}

private fun bindLike(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    views.setTextViewText(R.id.widget_btn_like, if (snapshot.isLiked) "[ ♥ ]" else "[ ♡ ]")
    views.setTextColor(R.id.widget_btn_like, if (snapshot.isLiked) colors.accentText else colors.primaryText)
    views.setOnClickPendingIntent(
        R.id.widget_btn_like,
        WidgetActions.service(context, PlaybackService.ACTION_WIDGET_TOGGLE_LIKE, REQ_LIKE),
    )
}

private object WidgetActions {
    fun seek(
        context: Context,
        trackId: String,
        percent: Int,
    ): PendingIntent {
        val intent =
            Intent(context, CliBeatsWidgetProvider::class.java).apply {
                action = CliBeatsWidgetProvider.ACTION_SEEK
                data =
                    Uri.Builder()
                        .scheme("clibeats")
                        .authority("widget-seek")
                        .appendPath(trackId)
                        .appendPath(percent.toString())
                        .build()
            }
        return PendingIntent.getBroadcast(context, REQ_SEEK, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    fun service(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, PlaybackService::class.java).apply { this.action = action }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getForegroundService(context, requestCode, intent, flags)
    }

    fun openApp(
        context: Context,
        openPlayer: Boolean,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, openPlayer)
            }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, if (openPlayer) REQ_OPEN_PLAYER else REQ_OPEN_APP, intent, flags)
    }
}

private fun bindOutputIcon(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    accentText: Int,
    secondaryText: Int,
    shortCard: Boolean,
) {
    views.setViewVisibility(R.id.widget_output_icon, if (shortCard) View.GONE else View.VISIBLE)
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

private fun lyricText(
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
): CharSequence = widgetLyricText(snapshot.lyricLine, snapshot.lyricSungChars, colors.accentText, colors.primaryText)

private fun subtitleFor(
    snapshot: WidgetStateSnapshot,
    bucket: WidgetSizeBucket,
    colors: WidgetColors,
): CharSequence =
    when {
        bucket != WidgetSizeBucket.COMPACT_BAR -> snapshot.artist
        // Compact bar: the line being sung replaces the artist.
        snapshot.hasLyric -> lyricText(snapshot, colors)
        snapshot.codecLabel.isNotBlank() -> "${snapshot.artist} · ${snapshot.codecLabel}"
        else -> snapshot.artist
    }

/** The source / codec row; on the medium card the line being sung takes it when lyrics are on. */
private fun bindMetaRow(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
    showMeta: Boolean,
    lyricRow: Boolean,
) {
    val metaLine = listOf(snapshot.sourceLabel, snapshot.codecLabel).filter { it.isNotBlank() }.joinToString(" · ")
    when {
        lyricRow && snapshot.hasLyric -> {
            views.setViewVisibility(R.id.widget_meta, View.VISIBLE)
            views.setTextViewText(R.id.widget_meta, lyricText(snapshot, colors))
        }
        showMeta && metaLine.isNotBlank() -> {
            views.setViewVisibility(R.id.widget_meta, View.VISIBLE)
            views.setTextViewText(R.id.widget_meta, "[$metaLine]")
            views.setTextColor(R.id.widget_meta, colors.accentText)
        }
        else -> views.setViewVisibility(R.id.widget_meta, View.GONE)
    }
}

/** Large card: the line being sung and the next one, in place of the "next:" strip (same card height). */
private fun bindLargeLyrics(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    val lyric = if (snapshot.hasLyric) View.VISIBLE else View.GONE
    views.setViewVisibility(R.id.widget_lyric_current, lyric)
    views.setViewVisibility(R.id.widget_lyric_next, if (snapshot.lyricNext.isNotBlank()) lyric else View.GONE)
    views.setViewVisibility(R.id.widget_secondary_line, if (snapshot.hasLyric) View.GONE else View.VISIBLE)
    if (snapshot.hasLyric) {
        views.setTextViewText(R.id.widget_lyric_current, lyricText(snapshot, colors))
        views.setTextViewText(R.id.widget_lyric_next, snapshot.lyricNext)
        views.setTextColor(R.id.widget_lyric_next, colors.secondaryText)
    }
}
