@file:Suppress("ktlint:standard:function-naming", "FunctionNaming")

package com.clibeats.presentation.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.clibeats.presentation.theme.LocalAccentColor
import com.clibeats.presentation.widget.CliBeatsEcoWidgetProvider

/** Featured Eco / Battery Saver widget card placed at the top of Settings -> Appearance -> Widgets. */
@Composable
internal fun EcoWidgetCard() {
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, SettingsShape)
                .border(1.dp, accent, SettingsShape)
                .clickable(role = Role.Button) {
                    val manager = AppWidgetManager.getInstance(context)
                    val provider = ComponentName(context, CliBeatsEcoWidgetProvider::class.java)
                    val pinned =
                        manager.isRequestPinAppWidgetSupported &&
                            runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
                    if (!pinned) {
                        Toast.makeText(
                            context,
                            "Add \"CLIBeats · Battery Saver (4×2)\" from your home screen widgets",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = "Battery Saver (Eco · 4×2)",
                style = MaterialTheme.typography.titleSmall,
                color = accent,
            )
            Text(
                text = "True-black OLED · zero polling, event-only updates",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "[ + ADD ]",
            style = MaterialTheme.typography.labelMedium,
            color = accent,
        )
    }
}
