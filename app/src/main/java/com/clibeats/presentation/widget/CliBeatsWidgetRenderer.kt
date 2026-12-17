@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.clibeats.MainActivity
import com.clibeats.R
import com.clibeats.domain.model.WidgetStyle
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

internal data class WidgetColors(
    val primaryText: Int,
    val secondaryText: Int,
    val accentText: Int,
)

private const val MINI_MAX_HEIGHT_DP = 80
private const val COMPACT_MAX_HEIGHT_DP = 100
private const val SMALL_MAX_WIDTH_DP = 180
private const val LARGE_MIN_HEIGHT_DP = 184
private const val INLINE_LYRICS_MIN_HEIGHT_DP = 132
private const val LYRICS_ROOMY_HEIGHT_DP = 128
private const val ROOMY_CARD_HEIGHT_DP = 120
private const val TALL_MEDIUM_CARD_HEIGHT_DP = 152
private const val INLINE_LYRICS_FONT_SCALE_PADDING_DP = 28f
private const val WIDE_CARD_MIN_WIDTH_DP = 320
private const val MINI_ARTWORK_WIDTH_DP = 144

/** Wider than any widget cell, so width and height pairs never collide in a [WidgetRenderSpec.sizeKey]. */
private const val SIZE_KEY_STRIDE = 1_000
private const val MEDIUM_WAVEFORM_HEIGHT_DP = 20
private const val LARGE_WAVEFORM_HEIGHT_DP = 30
private const val REQ_OPEN_APP = 4100
private const val REQ_SEEK = 4105
private const val REQ_OPEN_PLAYER = 4106

private const val TEXT_PRIMARY_DARK = 0xFFF2F2F2.toInt()
private const val TEXT_SECONDARY_DARK = 0xFFCCCCCC.toInt()
private const val TEXT_PRIMARY_LIGHT = 0xFF111111.toInt()
private const val TEXT_SECONDARY_LIGHT = 0xFF333333.toInt()

internal data class WidgetPlacement(
    val size: SizeF,
    val widgetId: Int,
    val focused: Boolean,
) {
    val widthDp: Int get() = size.width.roundToInt()
    val heightDp: Int get() = size.height.roundToInt()
    val bucket: WidgetSizeBucket get() = CliBeatsWidgetRenderer.resolveBucket(widthDp, heightDp)
}

/** What a widget renders: the layout it will inflate and how the bucket is interpreted. */
internal data class WidgetRenderSpec(
    val layoutId: Int,
    val bucket: WidgetSizeBucket,
    val lyricsOnly: Boolean,
    val idle: Boolean,
    /** Changes whenever the cell size changes, so a resize re-applies the responsive padding. */
    val sizeKey: Int,
)

/** Builds OEM-hardened, responsive RemoteViews across 2x1, 2x2, 4x1, 4x2, 4x3, and Idle states. */
object CliBeatsWidgetRenderer {
    fun buildResponsive(
        context: Context,
        snapshot: WidgetStateSnapshot,
        assets: WidgetVisualAssets,
        options: Bundle?,
        widgetId: Int,
    ): RemoteViews {
        val placement = placementFor(context, options, widgetId)
        return buildForBucket(context, snapshot, assets, placement, specFor(placement, snapshot))
    }

    /**
     * Re-binds only the views that can change without a new layout or new images, so a sung word costs
     * two text actions instead of re-sending the backdrop, the cover and the waveform over Binder.
     */
    internal fun buildIncremental(
        context: Context,
        snapshot: WidgetStateSnapshot,
        placement: WidgetPlacement,
        shot: AppliedWidgetShot,
    ): RemoteViews {
        val colors = colorsFor(snapshot)
        val spec = shot.spec
        val withWaveform = shot.progressBucket != snapshot.progressBucket
        val views = RemoteViews(context.packageName, shot.hostLayoutId)
        views.setTextViewText(R.id.widget_title, snapshot.title)
        views.setTextColor(R.id.widget_title, colors.primaryText)
        views.setTextViewText(R.id.widget_artist, subtitleFor(snapshot, spec.bucket))
        views.setTextColor(R.id.widget_artist, colors.secondaryText)
        if (spec.lyricsOnly) {
            bindLyricsMode(context, views, snapshot, colors, roomy = placement.heightDp >= LYRICS_ROOMY_HEIGHT_DP)
        } else {
            bindOptionalDetails(context, views, snapshot, placement, colors)
            bindWaveformContent(context, views, snapshot, placement, withBitmap = withWaveform)
        }
        bindOutputIcon(views, snapshot, colors.accentText, colors.secondaryText)
        bindControls(context, views, snapshot, spec.bucket, colors)
        return views
    }

    internal fun lyricUpdate(
        context: Context,
        snapshot: WidgetStateSnapshot,
        shot: AppliedWidgetShot,
    ): RemoteViews? {
        val views = RemoteViews(context.packageName, shot.hostLayoutId)
        val colors = colorsFor(snapshot)
        when {
            shot.spec.lyricsOnly ->
                bindLyricsMode(context, views, snapshot, colors, roomy = shot.heightDp >= LYRICS_ROOMY_HEIGHT_DP)
            shot.spec.bucket == WidgetSizeBucket.MEDIUM_CARD -> {
                bindMediumPreview(context, views, snapshot, colors, shot.heightDp)
            }
            shot.spec.bucket == WidgetSizeBucket.LARGE_CARD -> {
                views.setViewVisibility(R.id.widget_secondary_line, View.VISIBLE)
                views.setTextViewText(R.id.widget_secondary_line, lyricText(snapshot, colors))
            }
            else -> return null
        }
        return views
    }

    internal fun showsLyrics(
        context: Context,
        options: Bundle,
    ): Boolean {
        val size = resolveSize(context, options)
        return resolveBucket(size.width.roundToInt(), size.height.roundToInt()).supportsLyrics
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
}

internal fun placementFor(
    context: Context,
    options: Bundle?,
    widgetId: Int,
): WidgetPlacement =
    WidgetPlacement(
        size = resolveSize(context, options),
        widgetId = widgetId,
        focused = options?.getBoolean(CliBeatsWidgetProvider.OPTION_LYRICS_FOCUSED) == true,
    )

internal fun specFor(
    placement: WidgetPlacement,
    snapshot: WidgetStateSnapshot,
): WidgetRenderSpec {
    val idle = !snapshot.hasTrack
    val lyricsOnly = !idle && placement.bucket.supportsLyrics && placement.focused
    return WidgetRenderSpec(
        layoutId = if (idle) R.layout.widget_clibeats_idle else widgetLayout(placement.bucket, lyricsOnly),
        bucket = placement.bucket,
        lyricsOnly = lyricsOnly,
        idle = idle,
        sizeKey = placement.widthDp * SIZE_KEY_STRIDE + placement.heightDp,
    )
}

private fun colorsFor(snapshot: WidgetStateSnapshot): WidgetColors {
    val isLight = snapshot.themeMode == CliBeatsThemeMode.LIGHT
    return WidgetColors(
        primaryText = if (isLight) TEXT_PRIMARY_LIGHT else TEXT_PRIMARY_DARK,
        secondaryText = if (isLight) TEXT_SECONDARY_LIGHT else TEXT_SECONDARY_DARK,
        accentText = WidgetBackdropRenderer.ensureReadableAccent(snapshot.accentArgb, isLight),
    )
}

/**
 * A small fixed inset crowds the artwork into the rounded corner once the launcher grants a taller
 * cell, so the bigger cards get room to breathe while the smallest cells keep every line they fit
 * today. Lyrics mode never goes below 12dp: beneath that the first row tucks under the 22dp corner.
 */
private fun applyResponsivePadding(
    context: Context,
    views: RemoteViews,
    spec: WidgetRenderSpec,
    widthDp: Int,
    heightDp: Int,
) {
    val (horizontal, vertical) =
        when {
            spec.lyricsOnly ->
                18 to if (heightDp >= LYRICS_ROOMY_HEIGHT_DP) 16 else 12
            spec.bucket == WidgetSizeBucket.MEDIUM_CARD ->
                (if (widthDp >= WIDE_CARD_MIN_WIDTH_DP) 18 else 16) to
                    when {
                        heightDp >= TALL_MEDIUM_CARD_HEIGHT_DP -> 14
                        heightDp >= ROOMY_CARD_HEIGHT_DP -> 8
                        heightDp < 112 -> 3
                        else -> 4
                    }
            spec.bucket == WidgetSizeBucket.LARGE_CARD -> 18 to 14
            else -> return
        }
    val density = context.resources.displayMetrics.density
    val horizontalPx = (horizontal * density).roundToInt()
    val verticalPx = (vertical * density).roundToInt()
    views.setViewPadding(R.id.widget_root, horizontalPx, verticalPx, horizontalPx, verticalPx)
}

private fun buildForBucket(
    context: Context,
    snapshot: WidgetStateSnapshot,
    assets: WidgetVisualAssets,
    placement: WidgetPlacement,
    spec: WidgetRenderSpec,
): RemoteViews {
    val colors = colorsFor(snapshot)
    if (spec.idle) return buildIdle(context, snapshot, assets, colors)

    val views = RemoteViews(context.packageName, spec.layoutId)
    applyResponsivePadding(context, views, spec, placement.widthDp, placement.heightDp)
    views.setImageViewBitmap(R.id.widget_backdrop, assets.backdrop)
    bindGlassLayers(views, snapshot, assets)
    if (assets.framedArtwork != null) {
        views.setImageViewBitmap(R.id.widget_artwork, assets.framedArtwork)
    } else {
        views.setImageViewResource(R.id.widget_artwork, R.drawable.ic_stat_clibeats)
    }
    val showArtwork = spec.bucket != WidgetSizeBucket.MINI_PILL || placement.widthDp >= MINI_ARTWORK_WIDTH_DP
    views.setViewVisibility(R.id.widget_artwork, if (showArtwork) View.VISIBLE else View.GONE)

    views.setTextViewText(R.id.widget_title, snapshot.title)
    views.setTextColor(R.id.widget_title, colors.primaryText)
    views.setTextViewText(R.id.widget_artist, subtitleFor(snapshot, spec.bucket))
    views.setTextColor(R.id.widget_artist, colors.secondaryText)
    views.setOnClickPendingIntent(R.id.widget_root, WidgetActions.openApp(context, openPlayer = true))

    if (spec.bucket.supportsLyrics) {
        bindLyricsToggle(context, views, placement.widgetId, spec.lyricsOnly, colors)
        bindOutputIcon(views, snapshot, colors.accentText, colors.secondaryText)
        if (spec.bucket == WidgetSizeBucket.MEDIUM_CARD && !spec.lyricsOnly) {
            // Tapping the preview opens the full lyric view, so the lyrics are one tap away.
            lyricsToggleIntent(context, placement.widgetId)?.let {
                views.setOnClickPendingIntent(R.id.widget_lyric_preview, it)
            }
        }
    }
    if (spec.lyricsOnly) {
        bindLyricsMode(context, views, snapshot, colors, roomy = placement.heightDp >= LYRICS_ROOMY_HEIGHT_DP)
    } else {
        bindWaveform(context, views, snapshot, placement)
        bindOptionalDetails(context, views, snapshot, placement, colors)
    }
    bindControls(context, views, snapshot, spec.bucket, colors)
    return views
}

internal fun bindGlassLayers(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    assets: WidgetVisualAssets,
) {
    val isFrosted =
        snapshot.widgetStyle == WidgetStyle.FROSTED_GLASS ||
            (snapshot.widgetStyle == WidgetStyle.COLORED_GLASS && !assets.hasOpticalRim)
    val isClear = snapshot.widgetStyle == WidgetStyle.LIQUID_GLASS && snapshot.backdropOpacityPercent > 0
    val isBorderless = snapshot.widgetStyle == WidgetStyle.BORDERLESS
    views.setViewVisibility(
        R.id.widget_backdrop,
        if (isBorderless && snapshot.backdropOpacityPercent == 0) View.GONE else View.VISIBLE,
    )
    views.setViewVisibility(R.id.widget_grain, if (isFrosted) View.VISIBLE else View.GONE)
    views.setViewVisibility(R.id.widget_rim, if (!isBorderless && (isFrosted || isClear)) View.VISIBLE else View.GONE)
    val rim =
        when {
            isClear -> R.drawable.widget_glass_rim_clear
            snapshot.themeMode == CliBeatsThemeMode.LIGHT -> R.drawable.widget_glass_rim_light
            else -> R.drawable.widget_glass_rim_dark
        }
    views.setImageViewResource(R.id.widget_rim, rim)
}

private fun inlineLyricsMinHeightDp(context: Context): Int {
    val extraFontScale = (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)
    return (INLINE_LYRICS_MIN_HEIGHT_DP + extraFontScale * INLINE_LYRICS_FONT_SCALE_PADDING_DP).roundToInt()
}

private fun bindMediumPreview(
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

private fun bindOptionalDetails(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    placement: WidgetPlacement,
    colors: WidgetColors,
) {
    when (placement.bucket) {
        WidgetSizeBucket.MEDIUM_CARD ->
            bindMediumPreview(context, views, snapshot, colors, placement.heightDp)
        WidgetSizeBucket.LARGE_CARD -> {
            bindMetaRow(views, snapshot, colors)
            val secondaryLine =
                if (snapshot.hasLyric) lyricText(snapshot, colors) else snapshot.upNextLabel.takeIf { it.isNotBlank() }
            views.setViewVisibility(R.id.widget_secondary_line, if (secondaryLine == null) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.widget_secondary_line, secondaryLine)
            views.setTextColor(R.id.widget_secondary_line, colors.secondaryText)
        }
        else -> Unit
    }
}

private fun bindWaveform(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    placement: WidgetPlacement,
) {
    if (!placement.bucket.supportsLyrics) return
    if (snapshot.trackId.isNullOrBlank() || snapshot.durationMs <= 0L) {
        views.setViewVisibility(R.id.widget_waveform_row, View.GONE)
        return
    }
    views.setViewVisibility(R.id.widget_waveform_row, View.VISIBLE)
    bindWaveformContent(context, views, snapshot, placement)
    bindSeekTargets(context, views, snapshot, WidgetWaveformRenderer.contentWidthDp(placement.widthDp))
}

private fun bindWaveformContent(
    context: Context,
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    placement: WidgetPlacement,
    withBitmap: Boolean = true,
) {
    val secondaryText = colorsFor(snapshot).secondaryText
    // The clock is two text actions; the bars are a bitmap. An incremental push refreshes the clock
    // every poll and only repaints the bars when playback crosses a five-second bucket.
    views.setTextViewText(R.id.widget_time_elapsed, formatTime(snapshot.positionMs))
    views.setTextColor(R.id.widget_time_elapsed, secondaryText)
    views.setTextViewText(R.id.widget_time_total, formatTime(snapshot.durationMs))
    views.setTextColor(R.id.widget_time_total, secondaryText)
    if (!withBitmap) return

    val isLarge = placement.bucket == WidgetSizeBucket.LARGE_CARD
    val density = context.resources.displayMetrics.density
    val waveformWidthDp = WidgetWaveformRenderer.contentWidthDp(placement.widthDp)
    val widthPx = (waveformWidthDp * density).roundToInt()
    val waveformHeightDp = if (isLarge) LARGE_WAVEFORM_HEIGHT_DP else MEDIUM_WAVEFORM_HEIGHT_DP
    val heightPx = (waveformHeightDp * density).roundToInt()
    val barCount = WidgetWaveformRenderer.barCount(waveformWidthDp, isLarge)
    val waveformBitmap = WidgetWaveformRenderer.render(snapshot, widthPx, heightPx, barCount)
    views.setImageViewBitmap(R.id.widget_waveform, waveformBitmap)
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

private val WidgetSizeBucket.supportsLyrics: Boolean
    get() = this == WidgetSizeBucket.MEDIUM_CARD || this == WidgetSizeBucket.LARGE_CARD

internal fun widgetSeekTargets(widthDp: Int): List<Int> {
    val count = (widthDp / 32).coerceIn(3, 8)
    return List(count) { segment -> (segment * 95.0 / (count - 1)).roundToInt() }
}

internal object WidgetActions {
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

private fun subtitleFor(
    snapshot: WidgetStateSnapshot,
    bucket: WidgetSizeBucket,
): CharSequence =
    when {
        bucket != WidgetSizeBucket.COMPACT_BAR -> snapshot.artist
        snapshot.codecLabel.isNotBlank() -> "${snapshot.artist} · ${snapshot.codecLabel}"
        else -> snapshot.artist
    }

/** The source and codec row in player mode. */
private fun bindMetaRow(
    views: RemoteViews,
    snapshot: WidgetStateSnapshot,
    colors: WidgetColors,
) {
    val metaLine = listOf(snapshot.sourceLabel, snapshot.codecLabel).filter { it.isNotBlank() }.joinToString(" · ")
    val visible = metaLine.isNotBlank()
    views.setViewVisibility(R.id.widget_meta, if (visible) View.VISIBLE else View.GONE)
    if (visible) {
        views.setTextViewText(R.id.widget_meta, metaLine)
        views.setTextColor(R.id.widget_meta, colors.secondaryText)
    }
}
