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
import androidx.compose.ui.text.style.TextOverflow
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
        SettingsPanel {
            GestureSwipeRows(gestures = gestures, onUpdate = viewModel::update)
            GestureDivider()
            GestureScreenRows(gestures = gestures, onUpdate = viewModel::update)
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
private fun GestureSwipeRows(
    gestures: GestureSettings,
    onUpdate: ((GestureSettings) -> GestureSettings) -> Unit,
) {
    SwipeActionRow(
        title = "Swipe song right",
        summary = "Action when swiping a song row right",
        action = gestures.songSwipeRight,
        choices = SwipeAction.SONG_CHOICES,
    ) { action ->
        onUpdate { it.copy(songSwipeRight = action) }
    }
    GestureDivider()
    SwipeActionRow(
        title = "Swipe song left",
        summary = "Action when swiping a song row left",
        action = gestures.songSwipeLeft,
        choices = SwipeAction.SONG_CHOICES,
    ) { action ->
        onUpdate { it.copy(songSwipeLeft = action) }
    }
    GestureDivider()
    SwipeActionRow(
        title = "Queue: swipe right",
        summary = "Action when swiping a track in the Queue",
        action = gestures.queueSwipeRight,
        choices = SwipeAction.QUEUE_CHOICES,
    ) { action ->
        onUpdate { it.copy(queueSwipeRight = action) }
    }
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
        title = "Now Playing: swipe down",
        summary = "Drag down on Now Playing to close it",
        checked = gestures.nowPlayingSwipeDown,
        onCheckedChange = { enabled -> onUpdate { it.copy(nowPlayingSwipeDown = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Now Playing: swipe up",
        summary = "Switch between cover art and lyrics",
        checked = gestures.nowPlayingSwipeUp,
        onCheckedChange = { enabled -> onUpdate { it.copy(nowPlayingSwipeUp = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Swipe to skip songs",
        summary = "Swipe the cover or mini player left / right for next / previous",
        checked = gestures.playerSwipeToSkip,
        onCheckedChange = { enabled -> onUpdate { it.copy(playerSwipeToSkip = enabled) } },
    )
    GestureDivider()
    SettingsSwitchRow(
        icon = null,
        title = "Reverse player swipe",
        summary = "Swipe right for the next song, left for the previous",
        checked = gestures.reversePlayerSwipe,
        onCheckedChange = { enabled -> onUpdate { it.copy(reversePlayerSwipe = enabled) } },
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
    summary: String,
    action: SwipeAction,
    choices: List<SwipeAction>,
    onPick: (SwipeAction) -> Unit,
) {
    val accent = LocalAccentColor.current
    var open by remember { mutableStateOf(false) }
    val active = action != SwipeAction.OFF
    val borderColor = if (active) accent else MaterialTheme.colorScheme.outlineVariant
    val labelColor = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant

    // Title and the picked action on one line, the explanation under them at full width, so neither the
    // sentence nor the action's label gets squeezed onto a second line.
    Column(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.padding(vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
        Text(
            text = summary,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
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
            maxLines = 1,
            softWrap = false,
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
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    onClick = { onPick(option) },
                )
            }
        }
    }
}
