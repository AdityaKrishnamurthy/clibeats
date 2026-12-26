@file:Suppress("ktlint:standard:function-naming", "FunctionNaming")

package com.clibeats.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.clibeats.domain.model.StreamQualityChoice
import com.clibeats.presentation.theme.LocalAccentColor

/** Settings → Playback & quality: DND & battery saver up top, transitions, and Wi-Fi / mobile quality. */
@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun StreamingSettingsBlock(
    wifi: StreamQualityChoice,
    mobile: StreamQualityChoice,
    onWifiChange: (StreamQualityChoice) -> Unit,
    onMobileChange: (StreamQualityChoice) -> Unit,
    automix: Boolean = false,
    onAutomixChange: (Boolean) -> Unit = {},
    playbackDnd: Boolean = false,
    dndAccessGranted: Boolean = true,
    onPlaybackDndChange: (Boolean) -> Unit = {},
    batterySaver: Boolean = false,
    onBatterySaverChange: (Boolean) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroup(
            label = "Focus & battery",
            highlighted = true,
            rows =
                listOf(
                    {
                        val dndSummary =
                            if (!dndAccessGranted) {
                                "Silence app notifications while playing; allow calls and alarms. Tap to grant access."
                            } else {
                                "Silence app notifications while playing; allow calls and alarms."
                            }
                        SettingsSwitchRow(
                            icon = Icons.Outlined.DoNotDisturbOn,
                            title = "DND mode",
                            summary = dndSummary,
                            checked = playbackDnd && dndAccessGranted,
                            onCheckedChange = onPlaybackDndChange,
                        )
                    },
                    {
                        SettingsSwitchRow(
                            icon = Icons.Outlined.BatterySaver,
                            title = "Battery saver",
                            summary =
                                "Low-bitrate streams, hardware offload, " +
                                    "no background prefetch or live widget ticks.",
                            checked = batterySaver,
                            onCheckedChange = onBatterySaverChange,
                        )
                    },
                ),
        )
        SettingsPanel(label = "Transitions") {
            SettingsSwitchRow(
                icon = null,
                title = "Automix",
                summary = "Songs fade into each other, and quiet endings are skipped. Not on repeat-one.",
                checked = automix,
                onCheckedChange = onAutomixChange,
            )
        }
        SettingsPanel(label = "Wi-Fi") {
            QualityChoices(selected = wifi, default = StreamQualityChoice.HIGH, onSelect = onWifiChange)
        }
        SettingsPanel(label = "Mobile data") {
            QualityChoices(selected = mobile, default = StreamQualityChoice.HIGH, onSelect = onMobileChange)
        }
        NoteLine("Applies from the next song.")
    }
}

/** High, Auto and Low, with the network's default marked. */
@Composable
private fun QualityChoices(
    selected: StreamQualityChoice,
    default: StreamQualityChoice,
    onSelect: (StreamQualityChoice) -> Unit,
) {
    Column(modifier = Modifier.selectableGroup()) {
        CHOICE_ORDER.forEach { option ->
            QualityOption(
                title = if (option == default) "${option.label} (default)" else option.label,
                hint = hintFor(option),
                selected = option == selected,
                onSelect = { onSelect(option) },
            )
        }
    }
}

private val CHOICE_ORDER = listOf(StreamQualityChoice.HIGH, StreamQualityChoice.AUTO, StreamQualityChoice.LOW)

private fun hintFor(option: StreamQualityChoice): String =
    when (option) {
        StreamQualityChoice.AUTO -> "High when fast; medium or low when slow."
        StreamQualityChoice.HIGH -> "Best stream, even on a slow connection."
        StreamQualityChoice.LOW -> "Smallest stream; saves the most data."
    }

@Composable
private fun QualityOption(
    title: String,
    hint: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val accent = LocalAccentColor.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = accent),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
