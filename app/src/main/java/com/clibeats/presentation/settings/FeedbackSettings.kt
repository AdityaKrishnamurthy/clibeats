package com.clibeats.presentation.settings

import androidx.compose.runtime.Composable

@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@Composable
internal fun FeedbackSettings(
    importantFeedback: Boolean,
    onImportantFeedbackChange: (Boolean) -> Unit,
) {
    SettingsPanel(label = "Feedback messages") {
        SettingsSwitchRow(
            icon = null,
            title = "Important only",
            summary = if (importantFeedback) "Errors, warnings and actions" else "All messages",
            checked = importantFeedback,
            onCheckedChange = onImportantFeedbackChange,
        )
    }
}
