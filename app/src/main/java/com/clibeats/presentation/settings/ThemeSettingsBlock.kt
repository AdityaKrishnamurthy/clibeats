@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "MagicNumber")

package com.clibeats.presentation.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.theme.Accent
import com.clibeats.presentation.theme.AccentColor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import com.clibeats.presentation.theme.LocalAccentColor
import com.clibeats.presentation.theme.ThemePalette
import kotlin.math.roundToInt

@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun ThemeSettingsBlock(
    uiState: SettingsUiState,
    palette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit,
    onThemeModeChange: (CliBeatsThemeMode) -> Unit,
    onAccentColorChange: (AccentColor) -> Unit,
    onCustomAccentChange: (Color) -> Unit,
    onWidgetStyleChange: (WidgetStyle) -> Unit,
    onWidgetOpacityChange: (Int) -> Unit,
    onAnimatedCoversChange: (Boolean) -> Unit,
    onAnimatedBackgroundChange: (Boolean) -> Unit = {},
    lockMotion: Boolean = true,
    onLockMotionChange: (Boolean) -> Unit = {},
    importantFeedback: Boolean = false,
    onImportantFeedbackChange: (Boolean) -> Unit = {},
) {
    val systemDark = isSystemInDarkTheme()
    val shownDark = uiState.themeMode.resolve(systemDark) != CliBeatsThemeMode.LIGHT
    var expanded by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsPanel(label = "Theme") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemeHeading(palette = palette, uiState = uiState, shownDark = shownDark, expanded = expanded) {
                    expanded = !expanded
                }
                if (expanded) {
                    ThemeChoices(
                        uiState = uiState,
                        palette = palette,
                        shownDark = shownDark,
                        onPaletteChange = onPaletteChange,
                        onThemeModeChange = onThemeModeChange,
                        onCreate = { creating = true },
                    )
                    Spacer(Modifier.height(4.dp))
                    SectionLabel("ACCENT COLOR — ${uiState.accentColor.displayName.uppercase()}")
                    AccentColorPicker(
                        selected = uiState.accentColor,
                        onSelect = onAccentColorChange,
                        onCustom = onCustomAccentChange,
                    )
                }
            }
        }
        AnimatedCoverSettings(
            enabled = uiState.animatedCovers,
            onChange = onAnimatedCoversChange,
            animatedBackground = uiState.animatedBackground,
            onAnimatedBackgroundChange = onAnimatedBackgroundChange,
            lockMotion = lockMotion,
            onLockMotionChange = onLockMotionChange,
        )
        FeedbackSettings(importantFeedback, onImportantFeedbackChange)
        SettingsPanel(label = "Widgets") {
            WidgetAppearanceSettings(
                selected = uiState.widgetStyle,
                opacityPercent = uiState.widgetOpacityPercent,
                onSelect = onWidgetStyleChange,
                onOpacityChange = onWidgetOpacityChange,
            )
        }
    }
    if (creating) {
        CustomAccentDialog(
            initial = palette.swatch,
            title = "> theme --create (pick its colour)",
            onDismiss = { creating = false },
            onApply = {
                creating = false
                onPaletteChange(ThemePalette.custom(it))
            },
        )
    }
}

/** The big "Theme" heading: the current theme's orb, its name and scheme, and a hint to tap it. */
@Composable
private fun ThemeHeading(
    palette: ThemePalette,
    uiState: SettingsUiState,
    shownDark: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val accent = LocalAccentColor.current
    val shape = RoundedCornerShape(2.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .border(1.dp, accent, shape)
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Hide themes" else "Change theme") {
                    onClick()
                }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .background(if (shownDark) darkOrb(palette) else lightOrb(palette), shape)
                    .border(1.dp, accent, shape),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "> THEME", style = MaterialTheme.typography.titleLarge, color = accent)
            Text(
                text = "${palette.displayName} · ${uiState.themeMode.displayName}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (expanded) "Tap to close" else "Tap to change colours, themes and accent",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = if (expanded) "[ CLOSE ]" else "[ OPEN ]",
            style = MaterialTheme.typography.labelMedium,
            color = accent,
        )
    }
}

/** Color scheme cards, then the themes (and Create theme). */
@Suppress("LongParameterList")
@Composable
private fun ThemeChoices(
    uiState: SettingsUiState,
    palette: ThemePalette,
    shownDark: Boolean,
    onPaletteChange: (ThemePalette) -> Unit,
    onThemeModeChange: (CliBeatsThemeMode) -> Unit,
    onCreate: () -> Unit,
) {
    val accent = LocalAccentColor.current
    SectionLabel("COLOR SCHEME")
    CliBeatsThemeMode.entries.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { mode ->
                SchemeCard(
                    mode = mode,
                    palette = palette,
                    selected = uiState.themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f)) { SectionLabel("THEMES") }
        Text(
            text = "[ + Create theme ]",
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.clickable(role = Role.Button, onClick = onCreate).padding(vertical = 6.dp),
        )
    }
    // A custom theme, when one is in use, comes first.
    val options = listOfNotNull(palette.takeIf { it.isCustom }) + ThemePalette.entries
    options.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { option ->
                PaletteCard(
                    palette = option,
                    selected = option == palette,
                    shownDark = shownDark,
                    onClick = { if (option.isCustom) onCreate() else onPaletteChange(option) },
                    onPickLight = {
                        onPaletteChange(option)
                        onThemeModeChange(CliBeatsThemeMode.LIGHT)
                    },
                    onPickDark = {
                        onPaletteChange(option)
                        // AMOLED stays AMOLED (it's the dark version on black).
                        if (uiState.themeMode != CliBeatsThemeMode.AMOLED) {
                            onThemeModeChange(CliBeatsThemeMode.DARK)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun AccentColorPicker(
    selected: Accent,
    onSelect: (AccentColor) -> Unit,
    onCustom: (Color) -> Unit,
) {
    val currentAccent = LocalAccentColor.current
    var showCustom by remember { mutableStateOf(false) }
    val options: List<AccentColor?> = AccentColor.entries + null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.chunked(ACCENTS_PER_ROW).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { option ->
                    if (option != null) {
                        AccentSwatch(
                            fill = SolidColor(option.color),
                            label = option.displayName,
                            isSelected = selected.preset == option,
                            currentAccent = currentAccent,
                            onClick = { onSelect(option) },
                        )
                    } else {
                        val isCustom = selected.preset == null
                        AccentSwatch(
                            fill = if (isCustom) SolidColor(selected.color) else CUSTOM_SWATCH_BRUSH,
                            label = "Custom",
                            isSelected = isCustom,
                            currentAccent = currentAccent,
                            onClick = { showCustom = true },
                        )
                    }
                }
                repeat(ACCENTS_PER_ROW - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
    if (showCustom) {
        CustomAccentDialog(
            initial = selected.color,
            onDismiss = { showCustom = false },
            onApply = {
                showCustom = false
                onCustom(it)
            },
        )
    }
}

private val CUSTOM_SWATCH_BRUSH = Brush.sweepGradient(hueSpectrum())

@Composable
private fun RowScope.AccentSwatch(
    fill: Brush,
    label: String,
    isSelected: Boolean,
    currentAccent: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .weight(1f)
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(vertical = 4.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(fill)
                    .then(
                        if (isSelected) {
                            Modifier.border(2.dp, currentAccent, RoundedCornerShape(4.dp))
                        } else {
                            Modifier
                        },
                    ),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) currentAccent else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetAppearanceSettings(
    selected: WidgetStyle,
    opacityPercent: Int?,
    onSelect: (WidgetStyle) -> Unit,
    onOpacityChange: (Int) -> Unit,
) {
    val accent = LocalAccentColor.current
    val savedOpacity = opacityPercent ?: selected.defaultOpacityPercent
    var opacity by remember(savedOpacity) { mutableFloatStateOf(savedOpacity.toFloat()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EcoWidgetCard()
        SectionLabel("HOME WIDGET STYLE")
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WidgetStyle.entries.forEach { style ->
                val isSelected = style == selected
                Text(
                    text = style.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .border(
                                1.dp,
                                if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant,
                                SettingsShape,
                            )
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(style) }
                            .padding(horizontal = 12.dp, vertical = 16.dp),
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SectionLabel("BACKGROUND OPACITY")
            Text("${opacity.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = accent)
        }
        Slider(
            value = opacity,
            onValueChange = { opacity = it },
            onValueChangeFinished = { onOpacityChange(opacity.roundToInt()) },
            valueRange = 0f..100f,
            modifier = Modifier.semantics { contentDescription = "Widget background opacity" },
        )
    }
}

private const val ACCENTS_PER_ROW = 5

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A little picture of the app in that scheme (the System card is half light, half dark). */
@Composable
private fun SchemeCard(
    mode: CliBeatsThemeMode,
    palette: ThemePalette,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccentColor.current
    val shape = RoundedCornerShape(2.dp)
    Column(
        modifier =
            modifier
                .border(
                    width = 1.dp,
                    color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                    shape = shape,
                )
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(64.dp).clip(shape)) {
            when (mode) {
                CliBeatsThemeMode.SYSTEM -> {
                    MiniApp(previewColors(palette, CliBeatsThemeMode.LIGHT), accent, Modifier.weight(1f))
                    MiniApp(previewColors(palette, CliBeatsThemeMode.DARK), accent, Modifier.weight(1f))
                }
                else -> MiniApp(previewColors(palette, mode), accent, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = mode.displayName,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private class PreviewColors(
    val background: Color,
    val panel: Color,
    val line: Color,
)

private fun previewColors(
    palette: ThemePalette,
    mode: CliBeatsThemeMode,
): PreviewColors =
    when (mode) {
        CliBeatsThemeMode.LIGHT ->
            PreviewColors(palette.lightBackground, palette.lightSurfaceVariant, Color(0x22000000))
        CliBeatsThemeMode.AMOLED ->
            PreviewColors(Color.Black, lerp(palette.darkSurface, Color.Black, 0.4f), Color(0x22FFFFFF))
        else -> PreviewColors(palette.darkBackground, palette.darkSurfaceVariant, Color(0x22FFFFFF))
    }

@Composable
private fun MiniApp(
    colors: PreviewColors,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxHeight().background(colors.background).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth(0.7f).height(6.dp).background(colors.line))
        Box(Modifier.fillMaxWidth(0.5f).height(6.dp).background(colors.line))
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(2.dp)).background(colors.panel),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Box(Modifier.padding(end = 3.dp).size(8.dp).clip(CircleShape).background(accent))
        }
    }
}

/** A theme: its light and dark versions as two orbs; the one in use has a ring. */
@Suppress("LongParameterList")
@Composable
private fun PaletteCard(
    palette: ThemePalette,
    selected: Boolean,
    shownDark: Boolean,
    onClick: () -> Unit,
    onPickLight: () -> Unit,
    onPickDark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccentColor.current
    val shape = RoundedCornerShape(2.dp)
    Column(
        modifier =
            modifier
                .border(
                    width = 1.dp,
                    color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                    shape = shape,
                )
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Orb(
                brush = lightOrb(palette),
                ringed = selected && !shownDark,
                ring = accent,
                label = "${palette.displayName} light",
                onClick = onPickLight,
            )
            Orb(
                brush = darkOrb(palette),
                ringed = selected && shownDark,
                ring = accent,
                label = "${palette.displayName} dark",
                onClick = onPickDark,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = palette.displayName,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Orb(
    brush: Brush,
    ringed: Boolean,
    ring: Color,
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier =
            Modifier
                .size(54.dp)
                .then(if (ringed) Modifier.border(2.dp, ring, shape) else Modifier)
                .padding(4.dp)
                .background(brush, shape)
                .border(1.dp, Color.White.copy(alpha = 0.2f), shape)
                .clickable(role = Role.RadioButton, onClickLabel = label, onClick = onClick),
    )
}

internal fun lightOrb(palette: ThemePalette): Brush =
    Brush.linearGradient(listOf(Color.White, lerp(Color.White, palette.swatch, 0.45f), palette.lightSurfaceVariant))

internal fun darkOrb(palette: ThemePalette): Brush =
    Brush.linearGradient(
        listOf(palette.darkBackground, lerp(palette.darkSurfaceVariant, palette.swatch, 0.55f), Color.Black),
    )
