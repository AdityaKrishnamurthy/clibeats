@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "MagicNumber")

package com.clibeats.presentation.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clibeats.presentation.theme.CliBeatsAccent
import com.clibeats.presentation.theme.CliBeatsBorderInactive
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import kotlin.math.roundToInt

/**
 * Inline Now Playing volume + boost bar.
 * Keeps the existing VOL slider, percentage badge, `[ EQ ]`, and output chip in a single row.
 * Tapping the percentage badge (`100%`) switches the slider in-place to Volume Boost (`100%..200%`,
 * up to +12 dB PCM gain with stereo-linked peak limiting) and reveals a one-tap Reset button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun NowPlayingVolumeBar(
    volume: Float,
    volumeBoost: Float,
    onVolumeChange: (Float) -> Unit,
    onVolumeBoostChange: (Float) -> Unit,
    onResetBoost: () -> Unit,
    onOpenEqualizer: () -> Unit,
    modifier: Modifier = Modifier,
    trailingOutput: @Composable RowScope.() -> Unit = {},
) {
    val boostActive = volumeBoost > BOOST_EPSILON
    var boostMode by remember { mutableStateOf(boostActive) }
    LaunchedEffect(boostActive) {
        if (boostActive) boostMode = true
    }

    val effectivePercent = effectiveVolumePercent(volume, volumeBoost)
    val accent = CliBeatsAccent
    val sliderAccent = boostSliderColor(accent, boostMode, volumeBoost)
    val toggleBoostMode = {
        if (boostMode) {
            boostMode = false
        } else {
            if (volume < 1f) onVolumeChange(1f)
            boostMode = true
        }
    }

    Row(
        modifier = modifier.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VolumeModeLabel(
            boostMode = boostMode,
            highlighted = boostMode || boostActive,
            highlightColor = sliderAccent,
        )
        Slider(
            value = if (boostMode) volumeBoost else volume,
            valueRange = 0f..1f,
            thumb = {
                Box(
                    Modifier
                        .size(width = 4.dp, height = 20.dp)
                        .background(sliderAccent, RoundedCornerShape(2.dp)),
                )
            },
            onValueChange = if (boostMode) onVolumeBoostChange else onVolumeChange,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp)
                    .semantics {
                        contentDescription =
                            if (boostMode) {
                                "Volume boost $effectivePercent percent"
                            } else {
                                "Volume $effectivePercent percent"
                            }
                    },
            colors =
                SliderDefaults.colors(
                    thumbColor = sliderAccent,
                    activeTrackColor = sliderAccent,
                    inactiveTrackColor = CliBeatsBorderInactive,
                ),
        )
        VolumePercentBadge(
            percent = effectivePercent,
            boostMode = boostMode,
            boostActive = boostActive,
            accent = accent,
            highlightColor = sliderAccent,
            onToggle = toggleBoostMode,
        )
        if (boostMode || boostActive) {
            VolumeResetButton(
                boostActive = boostActive,
                highlightColor = sliderAccent,
                onReset = {
                    onResetBoost()
                    boostMode = false
                },
            )
        }
        Text(
            text = "[ EQ ]",
            style = MaterialTheme.typography.labelLarge,
            color = accent,
            modifier =
                Modifier
                    .padding(start = if (boostMode || boostActive) 6.dp else 12.dp)
                    .clickable(onClickLabel = "Open equalizer", onClick = onOpenEqualizer)
                    .padding(vertical = 8.dp, horizontal = 4.dp),
        )
        trailingOutput()
    }
}

@Composable
private fun VolumeModeLabel(
    boostMode: Boolean,
    highlighted: Boolean,
    highlightColor: Color,
) {
    Text(
        text = if (boostMode) "BST" else "VOL",
        style = MaterialTheme.typography.labelSmall,
        color = if (highlighted) highlightColor else CliBeatsTextSecondary,
        modifier = Modifier.padding(end = 2.dp),
    )
}

@Suppress("LongParameterList")
@Composable
private fun VolumePercentBadge(
    percent: Int,
    boostMode: Boolean,
    boostActive: Boolean,
    accent: Color,
    highlightColor: Color,
    onToggle: () -> Unit,
) {
    val active = boostMode || boostActive
    val badgeShape = RoundedCornerShape(4.dp)
    val badgeBorder = if (active) highlightColor else accent.copy(alpha = 0.45f)
    val badgeBg = if (active) highlightColor.copy(alpha = 0.14f) else Color.Transparent

    Text(
        text = "$percent%",
        style = MaterialTheme.typography.labelSmall,
        color = if (active) highlightColor else accent,
        modifier =
            Modifier
                .clip(badgeShape)
                .background(badgeBg)
                .border(1.dp, badgeBorder, badgeShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (boostMode) "Close volume boost" else "Open volume boost",
                    onClick = onToggle,
                )
                .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
private fun VolumeResetButton(
    boostActive: Boolean,
    highlightColor: Color,
    onReset: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .padding(start = 4.dp)
                .clip(RoundedCornerShape(4.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Reset volume boost to 100%",
                    onClick = onReset,
                )
                .padding(4.dp)
                .semantics { contentDescription = "Reset volume boost" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.RestartAlt,
            contentDescription = null,
            tint = if (boostActive) highlightColor else CliBeatsTextSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun boostSliderColor(
    accent: Color,
    boostMode: Boolean,
    volumeBoost: Float,
): Color {
    if (!boostMode || volumeBoost <= HOT_BOOST_THRESHOLD) return accent
    val t = ((volumeBoost - HOT_BOOST_THRESHOLD) / (1f - HOT_BOOST_THRESHOLD)).coerceIn(0f, 1f)
    return lerp(accent, BOOST_HOT_COLOR, t * 0.65f)
}

internal fun effectiveVolumePercent(
    volume: Float,
    volumeBoost: Float,
): Int {
    val safeBoost = volumeBoost.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
    return if (safeBoost > BOOST_EPSILON) {
        100 + (safeBoost * 100f).roundToInt()
    } else {
        val safeVol = volume.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
        (safeVol * 100f).roundToInt()
    }
}

private const val BOOST_EPSILON = 0.001f
private const val HOT_BOOST_THRESHOLD = 0.5f
private val BOOST_HOT_COLOR = Color(0xFFFFB74D)
