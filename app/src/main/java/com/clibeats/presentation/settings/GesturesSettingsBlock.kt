@file:Suppress("FunctionNaming", "ktlint:standard:function-naming", "MagicNumber")

package com.clibeats.presentation.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.domain.model.GestureSettings
import com.clibeats.domain.model.SwipeAction
import com.clibeats.presentation.theme.LocalAccentColor

/** Settings → Gestures: configure swipe actions and screen gestures in consistent terminal UI style. */
@Composable
internal fun GesturesSettingsBlock(viewModel: GesturesViewModel = hiltViewModel()) {
    val gestures by viewModel.gestures.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GesturesHeader(isDefault = gestures == GestureSettings(), onReset = viewModel::reset)
        SettingsPanel(label = "Song gestures") {
            SettingsSwitchRow(
                icon = null,
                title = "Drag for two actions",
                summary = "Off: swipe once per direction. On: drag 25% or 50% and release on the action you want.",
                checked = gestures.dragSongs,
                onCheckedChange = { enabled -> viewModel.update { it.copy(dragSongs = enabled) } },
            )
        }
        SongDirection(gestures, right = true, onUpdate = viewModel::update)
        SongDirection(gestures, right = false, onUpdate = viewModel::update)
        SettingsPanel(label = "Queue") {
            SwipeActionRow("Swipe right", gestures.queueSwipeRight, SwipeAction.QUEUE_CHOICES) { picked ->
                viewModel.update { it.copy(queueSwipeRight = picked) }
            }
        }
        SettingsPanel(label = "Album art & mini player") {
            PlayerSwipeRows(gestures, viewModel::update)
        }
        SettingsPanel(label = "Navigation") {
            GestureScreenRows(gestures, viewModel::update)
        }
    }
}

@Composable
private fun GesturesHeader(
    isDefault: Boolean,
    onReset: () -> Unit,
) {
    val accent = LocalAccentColor.current
    val borderColor = if (isDefault) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f) else accent
    val textColor = if (isDefault) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else accent

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "> SWIPES & GESTURES",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Text(
            text = "[ RESET ]",
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            modifier =
                Modifier
                    .semantics { contentDescription = "Reset gestures to default" }
                    .border(1.dp, borderColor, SettingsShape)
                    .clickable(enabled = !isDefault, role = Role.Button, onClick = onReset)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun SongDirection(
    gestures: GestureSettings,
    right: Boolean,
    onUpdate: ((GestureSettings) -> GestureSettings) -> Unit,
) {
    val first = if (right) gestures.songSwipeRight else gestures.songSwipeLeft
    val second = if (right) gestures.secondaryRight else gestures.secondaryLeft
    SettingsPanel(label = if (right) "Songs · Swipe right →" else "Songs · Swipe left ←") {
        val title = if (gestures.dragSongs) "Short · 25%" else "Single swipe"
        SwipeActionRow(title, first, SwipeAction.SONG_CHOICES) { picked ->
            onUpdate { if (right) it.copy(songSwipeRight = picked) else it.copy(songSwipeLeft = picked) }
        }
        if (gestures.dragSongs && first != SwipeAction.OFF) {
            GestureDivider()
            val secondTitle = "Long · 50%"
            SwipeActionRow(secondTitle, second, SwipeAction.SONG_CHOICES) { picked ->
                onUpdate { if (right) it.copy(secondaryRight = picked) else it.copy(secondaryLeft = picked) }
            }
        }
    }
}

@Composable
private fun PlayerSwipeRows(
    gestures: GestureSettings,
    onUpdate: ((GestureSettings) -> GestureSettings) -> Unit,
) {
    val directions = "← Swipe left for the next song\n→ Swipe right for the previous song"
    SettingsSwitchRow(
        icon = null,
        title = "Swipe on album art",
        summary = directions,
        checked = gestures.artworkSwipe,
        onCheckedChange = { enabled -> onUpdate { it.copy(artworkSwipe = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Swipe on mini player",
        summary = directions,
        checked = gestures.miniPlayerSwipe,
        onCheckedChange = { enabled -> onUpdate { it.copy(miniPlayerSwipe = enabled) } },
    )
}

@Composable
private fun GestureScreenRows(
    gestures: GestureSettings,
    onUpdate: ((GestureSettings) -> GestureSettings) -> Unit,
) {
    SettingsSwitchRow(
        icon = null,
        title = "Swipe between tabs",
        summary = "Swipe left or right to switch main tabs",
        checked = gestures.tabSwipe,
        onCheckedChange = { enabled -> onUpdate { it.copy(tabSwipe = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Now Playing: Swipe down",
        summary = "Minimize the player",
        checked = gestures.nowPlayingSwipeDown,
        onCheckedChange = { enabled -> onUpdate { it.copy(nowPlayingSwipeDown = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Now Playing: Swipe up",
        summary = "Switch between album art and lyrics",
        checked = gestures.nowPlayingSwipeUp,
        onCheckedChange = { enabled -> onUpdate { it.copy(nowPlayingSwipeUp = enabled) } },
    )
}

@Composable
private fun GestureDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

/** A song swipe and its selected action; tap to pick another action in a terminal menu. */
@Composable
private fun SwipeActionRow(
    title: String,
    action: SwipeAction,
    choices: List<SwipeAction>,
    onPick: (SwipeAction) -> Unit,
) {
    val accent = LocalAccentColor.current
    var open by remember { mutableStateOf(false) }
    val active = action != SwipeAction.OFF
    val borderColor = if (active) accent else MaterialTheme.colorScheme.outlineVariant
    val labelColor = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        SwipeActionDropdown(
            open = open,
            action = action,
            choices = choices,
            borderColor = borderColor,
            labelColor = labelColor,
            onDismiss = { open = false },
            onPick = {
                open = false
                onPick(it)
            },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun SwipeActionDropdown(
    open: Boolean,
    action: SwipeAction,
    choices: List<SwipeAction>,
    borderColor: Color,
    labelColor: Color,
    onDismiss: () -> Unit,
    onPick: (SwipeAction) -> Unit,
) {
    val accent = LocalAccentColor.current
    Box {
        Text(
            text = "[ ${action.label} ▾ ]",
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            modifier =
                Modifier
                    .border(1.dp, borderColor, SettingsShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = onDismiss,
            modifier =
                Modifier
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, SettingsShape),
        ) {
            choices.forEach { option ->
                val chosen = option == action
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (chosen) "● ${option.label}" else "  ${option.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (chosen) accent else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = { onPick(option) },
                )
            }
        }
    }
}
