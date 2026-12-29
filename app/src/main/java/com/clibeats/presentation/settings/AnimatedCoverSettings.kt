package com.clibeats.presentation.settings

import androidx.compose.runtime.Composable

@Suppress("FunctionNaming", "ktlint:standard:function-naming", "LongParameterList")
@Composable
internal fun AnimatedCoverSettings(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    animatedBackground: Boolean = true,
    onAnimatedBackgroundChange: (Boolean) -> Unit = {},
    lockMotion: Boolean = true,
    onLockMotionChange: (Boolean) -> Unit = {},
) {
    SettingsPanel(label = "Now Playing") {
        SettingsSwitchRow(
            icon = null,
            title = "Animated covers",
            summary = "Play motion artwork for supported online tracks and local files.",
            checked = enabled,
            onCheckedChange = onChange,
        )
        SettingsSwitchRow(
            icon = null,
            title = "Animated blurred background",
            summary = "Sync and blur the Now Playing background with animated album art when available.",
            checked = animatedBackground,
            onCheckedChange = onAnimatedBackgroundChange,
        )
    }
    LockScreenSettingsPanel(
        lockMotion = lockMotion,
        onLockMotionChange = onLockMotionChange,
    )
}
