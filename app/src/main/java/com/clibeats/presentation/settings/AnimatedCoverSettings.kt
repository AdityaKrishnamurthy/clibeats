package com.clibeats.presentation.settings

import androidx.compose.runtime.Composable

@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@Composable
internal fun AnimatedCoverSettings(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SettingsPanel(label = "Now Playing") {
        SettingsSwitchRow(
            icon = null,
            title = "Animated covers",
            summary = "Play motion artwork for supported online tracks and local files.",
            checked = enabled,
            onCheckedChange = onChange,
        )
    }
}
