@file:Suppress("ktlint:standard:function-naming")

package com.clibeats.presentation.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clibeats.domain.model.WaveformColor
import com.clibeats.presentation.theme.CliBeatsAccent
import com.clibeats.presentation.theme.CliBeatsBackground
import com.clibeats.presentation.theme.CliBeatsTextPrimary
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import kotlin.math.abs

/**
 * Waveform seek area (Poweramp-style): bars across the full width with the transport controls on top.
 *
 * Drag anywhere on it to scrub. Playback keeps running while you drag and its position stays marked;
 * coming back near it snaps the cursor onto it (with a tick), and letting go there doesn't seek. Letting go
 * anywhere else seeks once. The bars are a stable pattern per song, not decoded audio.
 */
@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
fun WaveformScrubber(
    trackKey: String?,
    positionMsProvider: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = WAVEFORM_HEIGHT_DP.dp,
    color: WaveformColor = WaveformColor.WHITE,
    /** Fade the controls away while dragging (Settings → Appearance → Waveform); off keeps them in place. */
    hideControlsWhileSeeking: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = waveformColors(color)
    val accent = colors.scrub
    val playedColor = colors.played
    val idle = CliBeatsTextSecondary.copy(alpha = IDLE_BAR_ALPHA)
    val liveMarker = CliBeatsTextPrimary.copy(alpha = LIVE_MARKER_ALPHA)
    val bars = remember(trackKey) { waveformFor(trackKey) }
    val haptics = LocalHapticFeedback.current
    val snapPx = with(LocalDensity.current) { SNAP_DP.dp.toPx() }

    val currentPositionProvider by rememberUpdatedState(positionMsProvider)
    val currentDuration by rememberUpdatedState(durationMs)
    var fingerFraction by remember { mutableStateOf<Float?>(null) }
    var snapped by remember { mutableStateOf(false) }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = "Seek: drag across the waveform" }
                .pointerInput(trackKey) {
                    fun liveFractionNow(): Float {
                        val d = currentDuration
                        return if (d > 0) (currentPositionProvider().toFloat() / d).coerceIn(0f, 1f) else 0f
                    }

                    fun update(x: Float) {
                        val raw = (x / size.width).coerceIn(0f, 1f)
                        val nowSnapped = abs(raw - liveFractionNow()) * size.width < snapPx
                        if (nowSnapped && !snapped) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        snapped = nowSnapped
                        fingerFraction = raw
                    }
                    var x = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            x = start.x
                            update(x)
                        },
                        onHorizontalDrag = { change, dx ->
                            change.consume()
                            x += dx
                            update(x)
                        },
                        onDragEnd = {
                            val target = fingerFraction
                            if (target != null && !snapped && currentDuration > 0) {
                                onSeek((target * currentDuration).toLong())
                            }
                            fingerFraction = null
                            snapped = false
                        },
                        onDragCancel = {
                            fingerFraction = null
                            snapped = false
                        },
                    )
                },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val live =
                if (currentDuration > 0) {
                    (currentPositionProvider().toFloat() / currentDuration).coerceIn(0f, 1f)
                } else {
                    0f
                }
            val scrub = fingerFraction?.let { if (snapped) live else it }
            val step = size.width / bars.size
            val barWidth = step * BAR_FILL
            val maxHeight = size.height * BAR_MAX_HEIGHT
            bars.forEachIndexed { index, amplitude ->
                val center = (index + HALF) / bars.size
                val played = center <= live
                val inScrubRange = scrub != null && center in minOf(live, scrub)..maxOf(live, scrub)
                val color =
                    when {
                        inScrubRange -> accent.copy(alpha = SCRUB_RANGE_ALPHA)
                        played -> playedColor
                        else -> idle
                    }
                val height = maxHeight * amplitude
                drawRoundRect(
                    color = color,
                    topLeft = Offset(index * step + (step - barWidth) / 2, (size.height - height) / 2),
                    size = Size(barWidth, height),
                    cornerRadius = CornerRadius(barWidth / 2),
                )
            }
            if (scrub != null) {
                drawLine(liveMarker, Offset(live * size.width, 0f), Offset(live * size.width, size.height), 1.dp.toPx())
                drawLine(accent, Offset(scrub * size.width, 0f), Offset(scrub * size.width, size.height), 2.dp.toPx())
            }
        }

        // With "hide while seeking" on, the controls fade away while scrubbing (and ignore touches).
        val controlsAlpha by animateFloatAsState(
            targetValue = if (fingerFraction == null || !hideControlsWhileSeeking) 1f else 0f,
            animationSpec = tween(if (fingerFraction == null) CONTROLS_RETURN_MS else CONTROLS_HIDE_MS),
            label = "controls",
        )
        if (controlsAlpha > 0f) {
            Box(
                modifier =
                    Modifier.matchParentSize().graphicsLayer {
                        alpha = controlsAlpha
                        val scale = CONTROLS_MIN_SCALE + (1f - CONTROLS_MIN_SCALE) * controlsAlpha
                        scaleX = scale
                        scaleY = scale
                    },
                content = content,
            )
        }

        WaveformPositionChip(
            positionMsProvider = positionMsProvider,
            durationMs = durationMs,
            fingerFraction = fingerFraction,
            snapped = snapped,
            modifier = Modifier.align(Alignment.BottomStart),
        )
        TimeChip(text = formatTime(durationMs), highlighted = false, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** The played bars' colour, and a scrub colour that stands apart from it. */
private class WaveformColors(
    val played: Color,
    val scrub: Color,
)

@Composable
private fun waveformColors(color: WaveformColor): WaveformColors {
    val accent = CliBeatsAccent
    val white = CliBeatsTextPrimary
    return when (color) {
        WaveformColor.WHITE -> WaveformColors(white.copy(alpha = PLAYED_BAR_ALPHA), accent)
        WaveformColor.SOFT -> WaveformColors(white.copy(alpha = SOFT_BAR_ALPHA), accent)
        WaveformColor.GREY -> WaveformColors(CliBeatsTextSecondary.copy(alpha = GREY_BAR_ALPHA), accent)
        // Accent bars: the scrub range and cursor turn white so they don't vanish into the bars.
        WaveformColor.ACCENT -> WaveformColors(accent.copy(alpha = ACCENT_BAR_ALPHA), white)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun WaveformPositionChip(
    positionMsProvider: () -> Long,
    durationMs: Long,
    fingerFraction: Float?,
    snapped: Boolean,
    modifier: Modifier = Modifier,
) {
    val live = if (durationMs > 0) (positionMsProvider().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val scrub = fingerFraction?.let { if (snapped) live else it }
    val shownMs = ((scrub ?: live) * durationMs).toLong()
    TimeChip(
        text = if (scrub != null && snapped) "${formatTime(shownMs)} ·now" else formatTime(shownMs),
        highlighted = scrub != null,
        modifier = modifier,
    )
}

@Suppress("FunctionNaming")
@Composable
private fun TimeChip(
    text: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (highlighted) CliBeatsAccent else CliBeatsTextSecondary,
        modifier =
            modifier
                .background(CliBeatsBackground.copy(alpha = CHIP_ALPHA), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

private const val WAVEFORM_HEIGHT_DP = 176
private const val BAR_FILL = 0.62f
private const val BAR_MAX_HEIGHT = 0.92f
private const val HALF = 0.5f
private const val SNAP_DP = 14
private const val IDLE_BAR_ALPHA = 0.28f
private const val PLAYED_BAR_ALPHA = 0.92f
private const val SOFT_BAR_ALPHA = 0.55f
private const val GREY_BAR_ALPHA = 0.9f
private const val ACCENT_BAR_ALPHA = 0.9f
private const val SCRUB_RANGE_ALPHA = 0.7f
private const val LIVE_MARKER_ALPHA = 0.7f
private const val CHIP_ALPHA = 0.85f
private const val CONTROLS_HIDE_MS = 140
private const val CONTROLS_RETURN_MS = 260
private const val CONTROLS_MIN_SCALE = 0.94f
