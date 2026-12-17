@file:Suppress(
    "ktlint:standard:function-naming",
    "ktlint:standard:max-line-length",
    "FunctionNaming",
    "MagicNumber",
    "LongMethod",
    "LongParameterList",
    "LoopWithTooManyJumpStatements",
    "UnusedPrivateProperty",
    "ArgumentListWrapping",
    "MaxLineLength",
    "MaximumLineLength",
)

package com.clibeats.presentation.equalizer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.domain.model.EQUALIZER_BANDS_HZ
import com.clibeats.domain.model.EQUALIZER_MAX_GAIN_DB
import com.clibeats.domain.model.EQUALIZER_MIN_GAIN_DB
import com.clibeats.domain.model.EqualizerPreset
import com.clibeats.presentation.component.TuiBlock
import com.clibeats.presentation.component.TuiButton
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import com.clibeats.presentation.theme.LocalAccentColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** Full-screen terminal equalizer: response graph, live waveform, draggable bands and presets. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerScreen(
    onClose: () -> Unit,
    viewModel: EqualizerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    var panelMessage by remember { mutableStateOf<String?>(null) }
    var liveGains by remember { mutableStateOf(state.gainsDb) }

    LaunchedEffect(viewModel) { viewModel.setEnabled(true) }
    LaunchedEffect(state.gainsDb) { liveGains = state.gainsDb }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "< Back",
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                modifier =
                    Modifier
                        .clickable(role = Role.Button, onClick = onClose)
                        .padding(vertical = 8.dp, horizontal = 4.dp),
            )
            Text(
                text = "Equalizer",
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                modifier = Modifier.padding(start = 12.dp).weight(1f),
            )
            Text(
                text = if (state.enabled) "[ ON ]" else "[ OFF ]",
                style = MaterialTheme.typography.labelLarge,
                color = if (state.enabled) accent else CliBeatsTextSecondary,
                modifier =
                    Modifier
                        .clickable(role = Role.Switch) { viewModel.setEnabled(!state.enabled) }
                        .padding(8.dp),
            )
        }

        Spectrum(viewModel.spectrum, accent)

        TuiBlock(title = "Bands (dB)", isActive = state.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                EQUALIZER_BANDS_HZ.forEachIndexed { index, frequency ->
                    BandSlider(
                        frequencyHz = frequency,
                        gainDb = liveGains.getOrElse(index) { 0f },
                        accent = accent,
                        onChange = { gain ->
                            liveGains = liveGains.toMutableList().also { it[index] = gain }
                            viewModel.previewGains(liveGains)
                        },
                        onFinish = { gain ->
                            if (gain == null) {
                                liveGains = state.gainsDb
                                viewModel.discardPreview()
                            } else {
                                viewModel.setBand(index, gain)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        TuiBlock(title = "Presets", isActive = state.enabled) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    maxItemsInEachRow = 3,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EqualizerPreset.selectable.forEach { preset ->
                        PresetChip(
                            preset = preset,
                            selected = state.preset == preset,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                liveGains = preset.gains()
                                viewModel.setPreset(preset)
                            },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "PRE-AMP",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    StepButton("−") { viewModel.stepPreamp(-PREAMP_STEP_DB) }
                    Text(
                        text = formatDb(state.preampDb),
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        modifier = Modifier.width(72.dp),
                        textAlign = TextAlign.Center,
                    )
                    StepButton("+") { viewModel.stepPreamp(PREAMP_STEP_DB) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TuiButton(
                        text = "RESET",
                        onClick = {
                            liveGains = EqualizerPreset.FLAT.gains()
                            viewModel.reset()
                        },
                    )
                    TuiButton(
                        text = "SYSTEM EQ",
                        onClick = {
                            panelMessage =
                                if (viewModel.openSystemPanel(context)) {
                                    null
                                } else {
                                    "Play something first, or this phone has no audio-effects panel."
                                }
                        },
                    )
                }
                panelMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Animate in the draw phase. Let the bars settle when playback stops delivering PCM. */
@Composable
private fun Spectrum(
    spectrum: StateFlow<FloatArray>,
    accent: Color,
) {
    val frame by spectrum.collectAsStateWithLifecycle()
    var active by remember { mutableStateOf(false) }
    LaunchedEffect(frame) {
        active = true
        delay(180)
        active = false
    }
    val bars =
        frame.map { level ->
            animateFloatAsState(if (active) level else 0f, tween(if (active) 85 else 300), label = "level")
        }
    Canvas(Modifier.fillMaxWidth().height(92.dp).padding(horizontal = 10.dp)) {
        val step = size.width / bars.size
        val segment = size.height / 18
        bars.forEachIndexed { i, bar ->
            val color = lerp(accent, Color.Cyan, 0.65f * i / bars.lastIndex)
            val height = bar.value * 18
            repeat(18) { row ->
                val alpha = (height - row).coerceIn(if (row == 0) 0.35f else 0.06f, 1f)
                drawRect(
                    color.copy(alpha = alpha),
                    Offset((i + 0.12f) * step, size.height - (row + 1) * segment),
                    Size(step * 0.76f, segment * 0.76f),
                )
            }
        }
    }
}

@Composable
private fun BandSlider(
    frequencyHz: Int,
    gainDb: Float,
    accent: Color,
    onChange: (Float) -> Unit,
    onFinish: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnFinish by rememberUpdatedState(onFinish)
    val border = MaterialTheme.colorScheme.outlineVariant

    Column(
        modifier = modifier.semantics { contentDescription = "${formatFrequency(frequencyHz)} band" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = formatGainShort(gainDb),
            style = MaterialTheme.typography.labelSmall,
            color = if (gainDb == 0f) CliBeatsTextSecondary else accent,
            fontSize = 9.sp,
            maxLines = 1,
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(128.dp)
                    .pointerInput(frequencyHz) {
                        val top = 7.dp.toPx()
                        val bottom = size.height - 7.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var last = gainAtY(down.position.y, top, bottom)
                            var finalGain: Float? = null
                            try {
                                currentOnChange(last)
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    last = gainAtY(change.position.y, top, bottom)
                                    currentOnChange(last)
                                    change.consume()
                                }
                                finalGain = last
                            } finally {
                                currentOnFinish(finalGain)
                            }
                        }
                    },
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 3.dp)) {
                val cx = size.width / 2f
                val top = 7.dp.toPx()
                val bottom = size.height - 7.dp.toPx()
                val zero = (top + bottom) / 2f
                val thumbY = top + (1f - (gainDb - EQUALIZER_MIN_GAIN_DB) / (EQUALIZER_MAX_GAIN_DB - EQUALIZER_MIN_GAIN_DB)) * (bottom - top)

                drawLine(border.copy(alpha = 0.6f), Offset(cx, top), Offset(cx, bottom), 1.dp.toPx())
                listOf(-6f, 0f, 6f).forEach { db ->
                    val y = top + (1f - (db - EQUALIZER_MIN_GAIN_DB) / (EQUALIZER_MAX_GAIN_DB - EQUALIZER_MIN_GAIN_DB)) * (bottom - top)
                    drawLine(
                        color = if (db == 0f) border else border.copy(alpha = 0.4f),
                        start = Offset(cx - 5.dp.toPx(), y),
                        end = Offset(cx + 5.dp.toPx(), y),
                        strokeWidth = 0.7.dp.toPx(),
                    )
                }
                drawLine(
                    color = accent.copy(alpha = 0.25f),
                    start = Offset(cx, zero.coerceAtLeast(thumbY)),
                    end = Offset(cx, zero.coerceAtMost(thumbY)),
                    strokeWidth = 6.dp.toPx(),
                )
                drawRect(
                    color = accent,
                    topLeft = Offset(cx - 10.dp.toPx(), thumbY - 3.dp.toPx()),
                    size = Size(20.dp.toPx(), 6.dp.toPx()),
                )
                drawRect(
                    color = accent,
                    topLeft = Offset(cx - 10.dp.toPx(), thumbY - 3.dp.toPx()),
                    size = Size(20.dp.toPx(), 6.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
        Text(
            text = formatFrequencyShort(frequencyHz),
            style = MaterialTheme.typography.labelSmall,
            color = CliBeatsTextSecondary,
            fontSize = 9.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun StepButton(
    label: String,
    onClick: () -> Unit,
) {
    Text(
        text = "[ $label ]",
        style = MaterialTheme.typography.labelMedium,
        color = LocalAccentColor.current,
        modifier =
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun PresetChip(
    preset: EqualizerPreset,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val accent = LocalAccentColor.current
    Text(
        text = preset.label,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelSmall,
        color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            modifier
                .background(accent.copy(alpha = if (selected) 0.14f else 0f))
                .border(1.dp, if (selected) accent else MaterialTheme.colorScheme.outlineVariant)
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 12.dp),
    )
}

private fun gainAtY(
    y: Float,
    topPx: Float,
    bottomPx: Float,
): Float {
    val fraction = ((y - topPx) / (bottomPx - topPx)).coerceIn(0f, 1f)
    val gain = EQUALIZER_MAX_GAIN_DB - fraction * (EQUALIZER_MAX_GAIN_DB - EQUALIZER_MIN_GAIN_DB)
    return if (kotlin.math.abs(gain) < 0.5f) 0f else gain
}

private fun formatFrequency(hz: Int): String = if (hz >= 1_000) "${hz / 1_000} kHz" else "$hz Hz"

private fun formatFrequencyShort(hz: Int): String = if (hz >= 1_000) "${hz / 1_000}k" else "$hz"

private fun formatGainShort(db: Float): String =
    if (kotlin.math.abs(db) < 0.5f) "0" else String.format(Locale.US, "%+.0f", db)

private fun formatDb(db: Float): String = String.format(Locale.US, "%+.1f dB", db)

private const val PREAMP_STEP_DB = 0.5f
