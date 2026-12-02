@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "MagicNumber")

package com.clibeats.presentation.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.domain.model.FontFile
import com.clibeats.presentation.theme.FontChoice
import com.clibeats.presentation.theme.LYRICS_SCALE_MAX
import com.clibeats.presentation.theme.LYRICS_SCALE_MIN
import com.clibeats.presentation.theme.LocalAccentColor
import com.clibeats.presentation.theme.NOW_PLAYING_SCALE_MAX
import com.clibeats.presentation.theme.NOW_PLAYING_SCALE_MIN
import com.clibeats.presentation.theme.PoppinsFamily
import com.clibeats.presentation.theme.fontFamilyFromFile
import com.clibeats.presentation.theme.nowPlayingArtistStyle
import com.clibeats.presentation.theme.nowPlayingTitleStyle
import com.clibeats.presentation.theme.rememberFontFamily
import com.clibeats.presentation.theme.withFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Settings → Fonts: the lyrics font and size, and the font of the song title and artist on Now Playing. */
@Suppress("LongMethod")
@Composable
internal fun FontsSettingsBlock(viewModel: FontsViewModel) {
    val lyricsFont by viewModel.lyricsFont.collectAsStateWithLifecycle()
    val lyricsScale by viewModel.lyricsScale.collectAsStateWithLifecycle()
    val nowPlayingFont by viewModel.nowPlayingFont.collectAsStateWithLifecycle()
    val nowPlayingScale by viewModel.nowPlayingScale.collectAsStateWithLifecycle()
    val imported by viewModel.importedFonts.collectAsStateWithLifecycle()
    val device by viewModel.deviceFonts.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<FontTarget?>(null) }
    var importFor by remember { mutableStateOf(FontTarget.LYRICS) }
    val context = LocalContext.current
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }
    val importer =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.import(uri, importFor)
        }
    val known = remember(imported, device) { imported + device.orEmpty() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            SettingsGroupLabel("Fonts")
            NoteLine("Built in, already on your phone, or your own .ttf / .otf.")
            NoteLine("Phone fonts are used in place, so the app doesn't grow.")
        }
        SettingsPanel(label = "Now Playing") {
            FontRow(
                title = "Song title & artist",
                current = fontName(nowPlayingFont, FontTarget.NOW_PLAYING, known),
                onClick = { picking = FontTarget.NOW_PLAYING },
            )
            var songScale by remember(nowPlayingScale) { mutableFloatStateOf(nowPlayingScale) }
            SizeSlider(
                scale = songScale,
                range = NOW_PLAYING_SCALE_MIN..NOW_PLAYING_SCALE_MAX,
                onChange = { songScale = it },
                onDone = { viewModel.setNowPlayingScale(songScale) },
            )
            NowPlayingPreview(choice = nowPlayingFont, scale = songScale)
        }
        SettingsPanel(label = "Lyrics") {
            FontRow(
                title = "Font",
                current = fontName(lyricsFont, FontTarget.LYRICS, known),
                onClick = { picking = FontTarget.LYRICS },
            )
            var scale by remember(lyricsScale) { mutableFloatStateOf(lyricsScale) }
            SizeSlider(
                scale = scale,
                range = LYRICS_SCALE_MIN..LYRICS_SCALE_MAX,
                onChange = { scale = it },
                onDone = { viewModel.setLyricsScale(scale) },
            )
            LyricsPreview(choice = lyricsFont, scale = scale)
        }
    }

    picking?.let { target ->
        LaunchedEffect(target) { viewModel.loadDeviceFonts() }
        FontPickerDialog(
            target = target,
            current = if (target == FontTarget.LYRICS) lyricsFont else nowPlayingFont,
            imported = imported,
            device = device,
            onPick = {
                viewModel.choose(target, it)
                picking = null
            },
            onImport = {
                importFor = target
                picking = null
                importer.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "*/*"))
            },
            onDelete = viewModel::delete,
            onDismiss = { picking = null },
        )
    }
}

/** One sentence of explanation on its own line. */
@Composable
internal fun NoteLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

@Composable
private fun FontRow(
    title: String,
    current: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, SettingsShape)
                .clickable(role = Role.Button, onClickLabel = "Change font", onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = current,
                style = MaterialTheme.typography.labelSmall,
                color = LocalAccentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(text = "[ CHANGE ]", style = MaterialTheme.typography.labelMedium, color = LocalAccentColor.current)
    }
}

/**
 * SIZE: a slider in 5% steps with the value beside it, and RESET when it's not 100%. It moves a local value so
 * the preview follows the finger; the value is saved on letting go.
 */
@Composable
private fun SizeSlider(
    scale: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    val accent = LocalAccentColor.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "SIZE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = scale,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = ((range.endInclusive - range.start) / SCALE_STEP).roundToInt() - 1,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
        )
        Text(
            text = "${(scale * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium,
            color = if (scale.isNormalSize()) MaterialTheme.colorScheme.onSurfaceVariant else accent,
            maxLines = 1,
            softWrap = false,
            modifier =
                Modifier
                    .clickable(enabled = !scale.isNormalSize(), onClickLabel = "Reset size") {
                        onChange(1f)
                        onDone()
                    }.padding(vertical = 8.dp),
        )
    }
}

private fun Float.isNormalSize() = (this * 100).roundToInt() == 100

@Composable
private fun LyricsPreview(
    choice: FontChoice,
    scale: Float,
) {
    val family = rememberFontFamily(choice) ?: PoppinsFamily
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), SettingsShape)
                .padding(12.dp),
    ) {
        Text(
            text = "And the night sings along",
            style = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = (28 * scale).sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "with every word",
            style = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = (28 * scale).sp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
        )
    }
}

@Composable
private fun NowPlayingPreview(
    choice: FontChoice,
    scale: Float,
) {
    val family = rememberFontFamily(choice)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), SettingsShape)
                .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Song Title",
            style = nowPlayingTitleStyle(choice, family, scale),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = "Artist",
            style = nowPlayingArtistStyle(choice, family, scale),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** The fonts to pick from: built in, imported (with Import), then the phone's own, each shown in itself. */
@Suppress("LongParameterList", "LongMethod")
@Composable
private fun FontPickerDialog(
    target: FontTarget,
    current: FontChoice,
    imported: List<FontFile>,
    device: List<FontFile>?,
    onPick: (FontChoice) -> Unit,
    onImport: () -> Unit,
    onDelete: (FontFile) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val accent = LocalAccentColor.current
    val shownDevice =
        remember(device, query) { device.orEmpty().filter { query.isBlank() || it.name.contains(query, true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.border(1.dp, accent),
        title = { Text(if (target == FontTarget.LYRICS) "> font --lyrics" else "> font --now-playing") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 460.dp)) {
                item { PickerLabel("BUILT IN") }
                items(builtIns(target)) { choice ->
                    PickerRow(
                        name = fontName(choice, target, emptyList()),
                        family = rememberFontFamily(choice),
                        selected = choice == current,
                        onClick = { onPick(choice) },
                    )
                }
                item { PickerLabel("IMPORTED") }
                item {
                    Text(
                        text = "[ + IMPORT .TTF / .OTF ]",
                        style = MaterialTheme.typography.labelLarge,
                        color = accent,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button, onClick = onImport)
                                .padding(vertical = 10.dp),
                    )
                }
                items(imported, key = { "imported:" + it.path }) { font ->
                    FileFontRow(
                        font = font,
                        selected = current == FontChoice.FromFile(font.path),
                        onClick = { onPick(FontChoice.FromFile(font.path)) },
                        onDelete = { onDelete(font) },
                    )
                }
                item { PickerLabel("ON THIS PHONE") }
                item {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle =
                            MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(accent),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), SettingsShape)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        decorationBox = { field ->
                            if (query.isEmpty()) {
                                Text(
                                    text = "> search fonts",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            field()
                        },
                    )
                }
                if (device == null) {
                    item {
                        Row(
                            modifier = Modifier.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.5.dp,
                                color = accent,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Reading the phone's fonts…", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                } else if (shownDevice.isEmpty()) {
                    item {
                        Text(
                            text = if (query.isBlank()) "No fonts found on this phone." else "No match.",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                items(shownDevice, key = { "device:" + it.path }) { font ->
                    FileFontRow(
                        font = font,
                        selected = current == FontChoice.FromFile(font.path),
                        onClick = { onPick(FontChoice.FromFile(font.path)) },
                        onDelete = null,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PickerLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

/** A font file's row, its name drawn in the font itself (read off the main thread). */
@Composable
private fun FileFontRow(
    font: FontFile,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val family by produceState<FontFamily?>(null, font.path) {
        value = withContext(Dispatchers.IO) { fontFamilyFromFile(font.path) }
    }
    PickerRow(name = font.name, family = family, selected = selected, onClick = onClick, onDelete = onDelete)
}

@Composable
private fun PickerRow(
    name: String,
    family: FontFamily?,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val accent = LocalAccentColor.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge.withFont(family),
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) Icon(Icons.Outlined.Check, contentDescription = "In use", tint = accent)
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "Delete $name",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun builtIns(target: FontTarget): List<FontChoice> =
    when (target) {
        FontTarget.LYRICS -> listOf(FontChoice.Default, FontChoice.JetBrainsMono, FontChoice.System)
        FontTarget.NOW_PLAYING ->
            listOf(
                FontChoice.Default,
                FontChoice.JetBrainsMono,
                FontChoice.Poppins,
                FontChoice.System,
            )
    }

/** How a font is named in Settings. */
internal fun fontName(
    choice: FontChoice,
    target: FontTarget,
    known: List<FontFile>,
): String =
    when (choice) {
        FontChoice.Default -> if (target == FontTarget.LYRICS) "Poppins (default)" else "Space Grotesk (default)"
        FontChoice.Poppins -> "Poppins"
        FontChoice.SpaceGrotesk -> "Space Grotesk"
        FontChoice.JetBrainsMono -> "JetBrains Mono (terminal)"
        FontChoice.System -> "Phone's font"
        is FontChoice.FromFile -> known.firstOrNull { it.path == choice.path }?.name ?: choice.name
    }

private const val SCALE_STEP = 0.05f
