@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "MagicNumber", "ForbiddenImport")

package com.clibeats.presentation.settings

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.playback.lockWallpaperController
import com.clibeats.playback.lockscreen.LiveWallpaperStatus
import com.clibeats.playback.lockscreen.LockArtworkRenderer
import com.clibeats.playback.lockscreen.LockFocusPoint
import com.clibeats.playback.lockscreen.LockWallpaperCapability
import com.clibeats.playback.lockscreen.LockWallpaperController
import com.clibeats.playback.lockscreen.LockWallpaperState
import com.clibeats.presentation.lockscreen.ArtworkWallpaper
import com.clibeats.presentation.theme.LocalAccentColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings -> Appearance -> Lock screen panel.
 * Manages the user's private restore wallpaper (via Android Photo Picker), portrait framing,
 * static cover ownership, and live wallpaper capability inspection without touching Home.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun LockScreenSettingsPanel(
    lockMotion: Boolean,
    onLockMotionChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val controller = remember(context) { lockWallpaperController(context) }
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var capability by remember { mutableStateOf(controller.inspectCapabilities()) }
    var pendingEnableAfterPick by remember { mutableStateOf(false) }
    var showSetupDialog by remember { mutableStateOf(false) }
    var showForgetDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    capability = controller.inspectCapabilities()
                    scope.launch(Dispatchers.IO) { controller.onAppReopened() }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val photoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) {
                pendingEnableAfterPick = false
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val result = controller.saveRestoreImage(uri)
                if (result.isFailure) {
                    pendingEnableAfterPick = false
                    Toast.makeText(context, "Could not use that image. Previous copy kept.", Toast.LENGTH_LONG).show()
                } else if (pendingEnableAfterPick) {
                    pendingEnableAfterPick = false
                    controller.setEnabled(true)
                    Toast.makeText(context, "Restore wallpaper saved and album art enabled", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Restore wallpaper updated", Toast.LENGTH_SHORT).show()
                }
            }
        }

    fun launchPicker(enableAfter: Boolean = false) {
        pendingEnableAfterPick = enableAfter
        runCatching {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            pendingEnableAfterPick = false
            Toast.makeText(context, "Could not open photo picker", Toast.LENGTH_SHORT).show()
        }
    }

    SettingsPanel(label = "Lock screen") {
        if (state.legacyNeedsRestoreSetup) {
            LockInfoBanner(
                title = "Pick your restore wallpaper once",
                body =
                    "Android 15 does not allow apps to read your previous lock wallpaper. " +
                        "Pick your original lock wallpaper (or a replacement) so CLIBeats can restore it " +
                        "whenever playback pauses, stops, or closes.",
                actionLabel = "[ PICK IMAGE ]",
                onAction = { launchPicker(enableAfter = true) },
            )
        } else if (state.externallyReplaced) {
            LockInfoBanner(
                title = "Paused for your new wallpaper",
                body =
                    "Your lock screen wallpaper was changed outside CLIBeats, so album art paused " +
                        "to keep your new wallpaper intact.",
                actionLabel = "[ RE-ENABLE ]",
                onAction = { scope.launch { controller.setEnabled(true) } },
            )
        }

        val liveBlocksStatic = capability.isOurLiveActiveOnLock
        SettingsSwitchRow(
            icon = null,
            title = "Lock screen album art",
            summary =
                when {
                    !capability.setWallpaperAllowed -> "Setting wallpapers is disabled on this device."
                    liveBlocksStatic -> "Paused while the CLIBeats live wallpaper is active on Lock."
                    state.hasRestoreImage ->
                        "Shows framed artwork while playing and restores your chosen image when stopped or closed. " +
                            "Home never changes."
                    else -> "Pick your restore wallpaper once so CLIBeats can safely switch back when playback stops."
                },
            checked = state.enabled && !liveBlocksStatic,
            onCheckedChange = { want ->
                if (!capability.setWallpaperAllowed || liveBlocksStatic) return@SettingsSwitchRow
                if (want) {
                    if (state.hasRestoreImage) {
                        scope.launch { controller.setEnabled(true) }
                    } else {
                        showSetupDialog = true
                    }
                } else {
                    scope.launch { controller.setEnabled(false) }
                }
            },
        )

        RestoreWallpaperCard(
            controller = controller,
            state = state,
            onPickOrReplace = { launchPicker(enableAfter = !state.hasRestoreImage && state.legacyNeedsRestoreSetup) },
            onForget = { showForgetDialog = true },
        )

        if (state.hasRestoreImage) {
            FramingOptionsBlock(
                state = state,
                onAutoSubjectChange = controller::setFillAutoSubject,
                onFillFocusChange = controller::setFillFocus,
            )
        }

        LiveWallpaperSection(
            capability = capability,
            lockMotion = lockMotion,
            onLockMotionChange = onLockMotionChange,
            onOpenPreview = {
                val component = ComponentName(context, ArtworkWallpaper::class.java)
                val preview =
                    Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
                runCatching { context.startActivity(preview) }.onFailure {
                    Toast.makeText(context, "Open Live wallpapers in system settings.", Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    if (showSetupDialog) {
        AlertDialog(
            onDismissRequest = { showSetupDialog = false },
            title = { Text("Choose your restore wallpaper") },
            text = {
                Text(
                    "Android does not let apps read your current lock wallpaper. " +
                        "Pick the wallpaper you want CLIBeats to restore when playback pauses, ends, " +
                        "closes from Recents, or when you turn this off. " +
                        "It stays private on this device and your Home wallpaper never changes.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSetupDialog = false
                    launchPicker(enableAfter = true)
                }) { Text("Pick wallpaper") }
            },
            dismissButton = {
                TextButton(onClick = { showSetupDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showForgetDialog) {
        AlertDialog(
            onDismissRequest = { showForgetDialog = false },
            title = { Text("Forget restore wallpaper?") },
            text = {
                Text(
                    "CLIBeats will restore your wallpaper first if album art is currently active, " +
                        "turn off lock screen album art, and delete the saved private copy.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showForgetDialog = false
                    scope.launch {
                        controller.forgetRestoreImage()
                        Toast.makeText(context, "Restore wallpaper removed", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Forget") }
            },
            dismissButton = {
                TextButton(onClick = { showForgetDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun LockInfoBanner(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val accent = LocalAccentColor.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, accent, SettingsShape)
                .background(accent.copy(alpha = 0.08f), SettingsShape)
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall, color = accent)
        Text(text = body, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier =
                Modifier
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(vertical = 4.dp),
        )
    }
}

@Suppress("LongMethod")
@Composable
private fun RestoreWallpaperCard(
    controller: LockWallpaperController,
    state: LockWallpaperState,
    onPickOrReplace: () -> Unit,
    onForget: () -> Unit,
) {
    val accent = LocalAccentColor.current
    val (displayW, displayH) = remember(controller) { controller.displayPortraitSize() }
    val displayAspect = displayW.toFloat() / displayH.coerceAtLeast(1)

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var sourceAspect by remember { mutableStateOf(displayAspect) }

    LaunchedEffect(state.hasRestoreImage, state.restoreRevision, state.restoreFocus) {
        if (!state.hasRestoreImage) {
            previewBitmap = null
            return@LaunchedEffect
        }
        val rendered =
            withContext(Dispatchers.IO) {
                val raw = controller.decodeRestorePreview(maxSidePx = 720) ?: return@withContext null
                try {
                    val aspect = raw.width.toFloat() / raw.height.coerceAtLeast(1)
                    val previewW = 240
                    val previewH = (previewW / displayAspect).toInt().coerceIn(320, 640)
                    val cropped = LockArtworkRenderer.renderRestore(raw, previewW, previewH, state.restoreFocus)
                    cropped to aspect
                } finally {
                    raw.recycle()
                }
            }
        previewBitmap = rendered?.first
        rendered?.second?.let { sourceAspect = it }
    }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, SettingsShape)
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (previewBitmap != null) {
                Box(
                    modifier =
                        Modifier
                            .width(68.dp)
                            .aspectRatio(displayAspect)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(6.dp)),
                ) {
                    Image(
                        bitmap = previewBitmap!!.asImageBitmap(),
                        contentDescription = "Restore wallpaper portrait preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Subtle lock clock guide in the preview.
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp)
                                .width(26.dp)
                                .height(4.dp)
                                .background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(2.dp)),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Restore wallpaper",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text =
                        if (state.hasRestoreImage) {
                            "Stored privately on this phone (excluded from cloud backup)."
                        } else {
                            "No restore image saved yet. Pick your real lock wallpaper once."
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (state.hasRestoreImage) "[ REPLACE ]" else "[ PICK IMAGE ]",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        modifier =
                            Modifier
                                .clickable(role = Role.Button, onClick = onPickOrReplace)
                                .padding(vertical = 4.dp),
                    )
                    if (state.hasRestoreImage) {
                        Text(
                            text = "[ FORGET ]",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .clickable(role = Role.Button, onClick = onForget)
                                    .padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }

        if (state.hasRestoreImage && sourceAspect > displayAspect * 1.04f) {
            FocusSliderRow(
                label = "Restore horizontal crop",
                value = state.restoreFocus.x,
                onChange = { controller.setRestoreFocus(state.restoreFocus.copy(x = it)) },
            )
        } else if (state.hasRestoreImage && sourceAspect < displayAspect * 0.96f) {
            FocusSliderRow(
                label = "Restore vertical crop",
                value = state.restoreFocus.y,
                onChange = { controller.setRestoreFocus(state.restoreFocus.copy(y = it)) },
            )
        }
    }
}

@Composable
private fun FramingOptionsBlock(
    state: LockWallpaperState,
    onAutoSubjectChange: (Boolean) -> Unit,
    onFillFocusChange: (LockFocusPoint) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "ARTWORK FRAMING",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsSwitchRow(
            icon = null,
            title = "Auto subject framing",
            summary =
                "Full-screen edge-to-edge covers framed automatically around detected faces and subjects. " +
                    "Turn off to choose a manual focal point.",
            checked = state.fillAutoSubject,
            onCheckedChange = onAutoSubjectChange,
        )
        if (!state.fillAutoSubject) {
            FocusSliderRow(
                label = "Horizontal focal point (left – right)",
                value = state.fillFocus.x,
                onChange = { onFillFocusChange(state.fillFocus.copy(x = it)) },
            )
            FocusSliderRow(
                label = "Vertical focal point (top – bottom)",
                value = state.fillFocus.y,
                onChange = { onFillFocusChange(state.fillFocus.copy(y = it)) },
            )
        }
    }
}

@Composable
private fun FocusSliderRow(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${(value * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = LocalAccentColor.current,
            )
        }
        Slider(value = value, onValueChange = onChange, valueRange = 0f..1f)
    }
}

@Composable
private fun LiveWallpaperSection(
    capability: LockWallpaperCapability,
    lockMotion: Boolean,
    onLockMotionChange: (Boolean) -> Unit,
    onOpenPreview: () -> Unit,
) {
    val shortStatus =
        when (capability.liveStatus) {
            LiveWallpaperStatus.ACTIVE_LOCK_ONLY -> "Active on Lock screen only"
            LiveWallpaperStatus.ACTIVE_HOME_AND_LOCK -> "Active on Home & Lock"
            LiveWallpaperStatus.ACTIVE_HOME_ONLY -> "Active on Home only"
            LiveWallpaperStatus.INACTIVE -> "Not applied · preview only"
            LiveWallpaperStatus.UNSUPPORTED -> "Not supported on this device"
        }
    val detailNote =
        when (capability.liveStatus) {
            LiveWallpaperStatus.ACTIVE_LOCK_ONLY ->
                "Static lock covers stay paused while the live wallpaper is active on Lock."
            LiveWallpaperStatus.ACTIVE_HOME_AND_LOCK ->
                "Applied to both Home and Lock. Change Home in Android wallpaper settings if you want Home separate."
            LiveWallpaperStatus.ACTIVE_HOME_ONLY ->
                "Currently applied only to Home, not Lock."
            LiveWallpaperStatus.INACTIVE ->
                "Opening preview does not apply it. On many Android phones (including Nothing OS), the system live " +
                    "wallpaper picker does not offer a Lock-screen-only option without changing Home too — use " +
                    "Lock screen album art above to keep Home untouched."
            LiveWallpaperStatus.UNSUPPORTED ->
                "This device does not support live wallpapers; use static lock screen album art above."
        }
    Spacer(Modifier.height(4.dp))
    SettingsNavRow(
        icon = Icons.Outlined.Wallpaper,
        title =
            if (capability.isOurLiveActiveOnLock) {
                "Live wallpaper (Active)"
            } else {
                "Live wallpaper preview"
            },
        summary = shortStatus,
        onClick = onOpenPreview,
    )
    Text(
        text = detailNote,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SettingsSwitchRow(
        icon = null,
        title = "Animate live wallpaper",
        summary = "Applies only when the live wallpaper is active. Static lock covers stay still.",
        checked = lockMotion,
        onCheckedChange = onLockMotionChange,
    )
}
