@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "MagicNumber")

package com.clibeats.presentation.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.clibeats.domain.model.WaveformColor
import com.clibeats.presentation.theme.LocalAccentColor

/**
 * Settings → Appearance → Waveform: the colour of the played part of the Now Playing waveform (white by
 * default), with a small preview, and whether the buttons on it hide while dragging (off by default).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WaveformSettingsBlock(
    color: WaveformColor,
    hideControls: Boolean,
    onColorChange: (WaveformColor) -> Unit,
    onHideControlsChange: (Boolean) -> Unit,
) {
    val accent = LocalAccentColor.current
    SettingsPanel(label = "Waveform") {
        WaveformPreview(played = previewColor(color))
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WaveformColor.entries.forEach { option ->
                val isSelected = option == color
                Text(
                    text = if (option == WaveformColor.WHITE) "${option.label} (default)" else option.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier =
                        Modifier
                            .border(
                                1.dp,
                                if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant,
                                SettingsShape,
                            ).selectable(selected = isSelected, role = Role.RadioButton) { onColorChange(option) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
        Column {
            NoteLine("Seeking keeps a clear contrast with any colour.")
        }
        SettingsSwitchRow(
            icon = null,
            title = "Hide buttons while seeking",
            summary = "Off: play, skip and shuffle stay put.",
            checked = hideControls,
            onCheckedChange = onHideControlsChange,
        )
    }
}

/** The played colour as Now Playing draws it, for the preview. */
@Composable
private fun previewColor(color: WaveformColor): Color {
    val onSurface = MaterialTheme.colorScheme.onSurface
    return when (color) {
        WaveformColor.WHITE -> onSurface.copy(alpha = 0.92f)
        WaveformColor.SOFT -> onSurface.copy(alpha = 0.55f)
        WaveformColor.GREY -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f)
        WaveformColor.ACCENT -> LocalAccentColor.current.copy(alpha = 0.9f)
    }
}

/** A short strip of bars: the first part played in [played], the rest dim. */
@Composable
private fun WaveformPreview(played: Color) {
    val idle = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    Canvas(modifier = Modifier.fillMaxWidth().height(40.dp)) {
        val bars = PREVIEW_BARS.size
        val step = size.width / bars
        val barWidth = step * 0.62f
        PREVIEW_BARS.forEachIndexed { i, amplitude ->
            val h = size.height * amplitude
            drawRoundRect(
                color = if (i < bars * 0.45f) played else idle,
                topLeft = Offset(i * step + (step - barWidth) / 2, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

private val PREVIEW_BARS =
    listOf(
        0.35f, 0.6f, 0.45f, 0.8f, 0.55f, 0.9f, 0.4f, 0.7f, 0.5f, 0.85f, 0.3f, 0.65f, 0.75f, 0.45f, 0.95f, 0.5f,
        0.6f, 0.35f, 0.8f, 0.55f, 0.7f, 0.4f, 0.9f, 0.5f, 0.65f, 0.3f, 0.75f, 0.45f, 0.6f, 0.4f,
    )
