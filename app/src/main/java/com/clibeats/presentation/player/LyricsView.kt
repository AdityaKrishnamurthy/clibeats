@file:Suppress(
    "FunctionNaming",
    "ktlint:standard:function-naming",
    "MagicNumber",
    "TooManyFunctions",
    "LoopWithTooManyJumpStatements",
    "MatchingDeclarationName",
)

package com.clibeats.presentation.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Abc
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.LyricsProvider
import com.clibeats.domain.model.PlaybackState
import com.clibeats.domain.model.SourceStatus
import com.clibeats.presentation.theme.CliBeatsTextPrimary
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import com.clibeats.presentation.theme.LocalAccentColor
import com.clibeats.presentation.theme.LocalLyricsTypography
import com.clibeats.presentation.theme.PoppinsFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter

/** The translation / pronunciation switches and what they show. */
internal class LyricsExtras(
    val showTranslation: Boolean,
    val showPronunciation: Boolean,
    /** Translations or pronunciations are being fetched. */
    val loading: Boolean,
    val onToggleTranslation: () -> Unit,
    val onTogglePronunciation: () -> Unit,
) {
    val showsAny get() = showTranslation || showPronunciation
}

/** The source list in the lyrics toolbar (online songs only). */
internal class LyricsSourceMenu(
    /** Each service's answer for the playing song; null until the list is first opened. */
    val sources: LyricsSources?,
    val onOpen: () -> Unit,
    /** A service to use for this song, or null for the automatic pick. */
    val onPick: (LyricsProvider?) -> Unit,
)

/**
 * The lyrics area of Now Playing.
 * - Syllable-synced lyrics fill in syllable by syllable as they're sung.
 * - Line-synced lyrics light up line by line.
 * - Either way the current line stays in view; scroll yourself and it waits a few seconds before following
 *   again. Tap a line to jump there.
 * - Plain lyrics are shown as text to scroll.
 * - A slim bar on top says how they're timed and where they're from, with the Translate and Pronunciation
 *   switches; each line's translation / pronunciation shows under it.
 */
@Suppress("LongParameterList")
@Composable
internal fun LyricsPanel(
    state: LyricsState,
    playback: PlaybackState,
    isLocalSong: Boolean,
    onSeek: (Long) -> Unit,
    /** The player's exact position now (read every frame). */
    livePosition: () -> Long,
    /** The position as the player reports it (a few times a second), to follow seeks while paused. */
    positionTicks: State<Long>,
    extras: LyricsExtras,
    modifier: Modifier = Modifier,
    sourceMenu: LyricsSourceMenu? = null,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (state is LyricsState.Loaded) LyricsToolbar(state, extras, sourceMenu)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (state) {
                LyricsState.Idle, LyricsState.Loading ->
                    if (!isLocalSong) LyricsMessage("Searching for lyrics…", busy = true)
                LyricsState.None ->
                    LyricsMessage(
                        if (isLocalSong) {
                            "No embedded lyrics in this file."
                        } else {
                            "No lyrics found for this song."
                        },
                    )
                LyricsState.Offline ->
                    LyricsMessage(
                        "You're offline, and this song's lyrics haven't been saved yet.\n\n" +
                            "They load when you're back online (downloaded songs keep theirs).",
                    )
                is LyricsState.Loaded ->
                    when (val lyrics = state.lyrics) {
                        is Lyrics.Synced -> {
                            val hasWords = remember(lyrics) { lyrics.lines.any { it.words.isNotEmpty() } }
                            val position = rememberPlaybackPosition(playback, livePosition, positionTicks, hasWords)
                            SyncedLyrics(lyrics, position, onSeek, extras)
                        }
                        is Lyrics.Plain -> PlainLyrics(lyrics, extras)
                    }
            }
        }
    }
}

/** "SYLLABLE · LYRICSPLUS · APPLE", and the Translate / Pronunciation switches. */
@Composable
private fun LyricsToolbar(
    state: LyricsState.Loaded,
    extras: LyricsExtras,
    sourceMenu: LyricsSourceMenu?,
) {
    val lyrics = state.lyrics
    val timing = timingLabel(lyrics)
    // "LyricsPlus · Apple" → "APPLE": where the timing really comes from, short enough to never reach the buttons.
    val origin = (lyrics.source ?: "from file").substringAfterLast(" · ").uppercase()
    val label = "$timing · $origin"
    val buttons = if (state.canPronounce) 2 else 1
    Box(modifier = Modifier.fillMaxWidth().height(TOGGLE_SIZE + 6.dp).padding(bottom = 6.dp)) {
        Box(
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(end = (TOGGLE_SIZE + 8.dp) * buttons + 22.dp),
        ) {
            if (sourceMenu == null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = CliBeatsTextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                SourceButton(label = label, current = lyrics, menu = sourceMenu)
            }
        }
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolbarButtons(state, extras)
        }
    }
}

/** The timing and source, with a small arrow: opens the list of lyrics services to pick from. */
@Composable
private fun SourceButton(
    label: String,
    current: Lyrics,
    menu: LyricsSourceMenu,
) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    Box {
        Row(
            modifier =
                Modifier
                    .clip(shape)
                    .background(Color.Black.copy(alpha = 0.22f))
                    .border(1.dp, CliBeatsTextPrimary.copy(alpha = 0.22f), shape)
                    .clickable(role = Role.Button, onClickLabel = "Choose lyrics source") {
                        menu.onOpen()
                        open = true
                    }.padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (current.pickedByUser) {
                Box(Modifier.size(5.dp).background(LocalAccentColor.current, CircleShape))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = CliBeatsTextSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = Icons.Outlined.ArrowDropDown,
                contentDescription = null,
                tint = CliBeatsTextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        SourceMenu(open = open, current = current, menu = menu, onDismiss = { open = false })
    }
}

/**
 * The lyrics services, each with a dot: green when it has lyrics for this song (with how they're timed),
 * hollow when it has none, red when it couldn't be reached, and a spinner while it's still answering.
 */
@Composable
private fun SourceMenu(
    open: Boolean,
    current: Lyrics,
    menu: LyricsSourceMenu,
    onDismiss: () -> Unit,
) {
    val accent = readableAccent(LocalAccentColor.current)
    val shownProvider = LyricsProvider.of(current)
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        modifier = Modifier.border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(4.dp)),
    ) {
        Text(
            text = "> lyrics --source",
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
        SourceRow(
            title = "Auto",
            detail = "best match",
            dot = null,
            selected = !current.pickedByUser,
            enabled = true,
            accent = accent,
            onClick = {
                onDismiss()
                if (current.pickedByUser) menu.onPick(null)
            },
        )
        LyricsProvider.entries.forEach { provider ->
            val status = menu.sources?.statuses?.get(provider) ?: SourceStatus.Searching
            val found = (status as? SourceStatus.Found)?.lyrics
            SourceRow(
                title = found?.source ?: provider.label,
                detail =
                    when (status) {
                        is SourceStatus.Found -> timingLabel(status.lyrics).lowercase()
                        SourceStatus.Missing -> "none"
                        SourceStatus.Unreachable -> "offline"
                        SourceStatus.Searching -> "searching…"
                    },
                dot = status,
                selected = current.pickedByUser && provider == shownProvider,
                enabled = found != null,
                accent = accent,
                onClick = {
                    onDismiss()
                    menu.onPick(provider)
                },
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun SourceRow(
    title: String,
    detail: String,
    dot: SourceStatus?,
    selected: Boolean,
    enabled: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        enabled = enabled,
        onClick = onClick,
        leadingIcon = {
            Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                when (dot) {
                    null -> Unit
                    SourceStatus.Searching ->
                        CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 1.5.dp, color = accent)
                    is SourceStatus.Found -> Box(Modifier.size(8.dp).background(SOURCE_FOUND, CircleShape))
                    SourceStatus.Missing ->
                        Box(Modifier.size(8.dp).border(1.dp, CliBeatsTextSecondary.copy(alpha = 0.6f), CircleShape))
                    SourceStatus.Unreachable -> Box(Modifier.size(8.dp).background(SOURCE_OFFLINE, CircleShape))
                }
            }
        },
        trailingIcon = {
            if (selected) Icon(Icons.Outlined.Check, contentDescription = "In use", tint = accent)
        },
        text = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) CliBeatsTextPrimary else CliBeatsTextSecondary.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = CliBeatsTextSecondary.copy(alpha = if (enabled) 1f else 0.6f),
                )
            }
        },
    )
}

private fun timingLabel(lyrics: Lyrics): String =
    when {
        lyrics is Lyrics.Synced && lyrics.hasWordTiming -> "SYLLABLE"
        lyrics is Lyrics.Synced -> "LINE SYNCED"
        else -> "PLAIN"
    }

@Composable
private fun ToolbarButtons(
    state: LyricsState.Loaded,
    extras: LyricsExtras,
) {
    if (extras.loading) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 1.5.dp,
            color = LocalAccentColor.current,
        )
    }
    LyricsToggle(
        icon = Icons.Outlined.Translate,
        label = "Translation",
        on = extras.showTranslation,
        onClick = extras.onToggleTranslation,
    )
    if (state.canPronounce) {
        LyricsToggle(
            icon = Icons.Outlined.Abc,
            label = "Pronunciation",
            on = extras.showPronunciation,
            onClick = extras.onTogglePronunciation,
        )
    }
}

/** A small framed switch: accent and filled when on. */
@Composable
private fun LyricsToggle(
    icon: ImageVector,
    label: String,
    on: Boolean,
    onClick: () -> Unit,
) {
    // The song's colour, lifted until it reads clearly on the dark background (a dark cover's colour could
    // make the buttons nearly invisible).
    val accent = readableAccent(LocalAccentColor.current)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier =
            Modifier
                .size(TOGGLE_SIZE)
                .clip(shape)
                .background(if (on) accent.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.25f))
                .border(1.dp, if (on) accent else CliBeatsTextPrimary.copy(alpha = 0.35f), shape)
                .toggleable(value = on, role = Role.Switch, onValueChange = { onClick() })
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (on) accent else CliBeatsTextPrimary.copy(alpha = 0.85f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun LyricsMessage(
    text: String,
    busy: Boolean = false,
) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = LocalAccentColor.current,
                )
            }
            Text(text = text, style = MaterialTheme.typography.bodyMedium, color = CliBeatsTextSecondary)
        }
    }
}

/**
 * The playback position, read from the player's own clock on every frame. It's exact at all times, including
 * right after tapping a line (the player reports the new spot at once), so syllables never fill twice.
 */
@Composable
private fun rememberPlaybackPosition(
    playback: PlaybackState,
    livePosition: () -> Long,
    positionTicks: State<Long>,
    hasWordTiming: Boolean,
): State<Long> {
    val position = remember { mutableLongStateOf(livePosition()) }
    val trackId = playback.currentTrack?.id
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> resumed = true
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> resumed = false
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(trackId, playback.isPlaying, hasWordTiming, resumed) {
        position.longValue = livePosition()
        if (!playback.isPlaying || !resumed) return@LaunchedEffect
        if (hasWordTiming) {
            while (true) {
                withFrameNanos { position.longValue = livePosition() }
            }
        } else {
            // Line-synced lyrics only change every few seconds: avoid pinning the display at 120Hz.
            while (true) {
                delay(200L)
                position.longValue = livePosition()
            }
        }
    }
    // Paused: still follow seeks (the waveform, a tapped line).
    LaunchedEffect(playback.isPlaying) {
        if (playback.isPlaying) return@LaunchedEffect
        snapshotFlow { positionTicks.value }.collect { position.longValue = livePosition() }
    }
    return position
}

/** The lyrics, with a blank break line added up front when singing starts a while into the song. */
private fun withIntro(lines: List<LyricLine>): List<LyricLine> {
    val first = lines.firstOrNull() ?: return lines
    return if (first.startMs >= INTRO_MIN_MS) listOf(LyricLine(0L, first.startMs, "")) + lines else lines
}

@Composable
private fun SyncedLyrics(
    lyrics: Lyrics.Synced,
    position: State<Long>,
    onSeek: (Long) -> Unit,
    extras: LyricsExtras,
) {
    val lines = remember(lyrics) { withIntro(lyrics.lines) }
    val starts = remember(lines) { LongArray(lines.size) { lines[it].startMs } }
    val active by remember(lines) { derivedStateOf { activeIndex(starts, position.value) } }
    val listState = rememberLazyListState()
    // Following the song pauses while you scroll yourself, then picks up again.
    var followPausedUntil by remember { mutableLongStateOf(0L) }
    var autoScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.filter { it && !autoScrolling }.collect {
            followPausedUntil = System.currentTimeMillis() + FOLLOW_PAUSE_MS
        }
    }
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(followPausedUntil) {
        following = false
        val wait = followPausedUntil - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        following = true
    }
    LaunchedEffect(active, following) {
        if (!following || active < 0) return@LaunchedEffect
        autoScrolling = true
        try {
            glideTo(listState, active)
        } finally {
            autoScrolling = false
        }
    }
    val accent = LocalAccentColor.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize().fadingEdges()) {
        val topPad = maxHeight * ACTIVE_LINE_AT
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad, bottom = maxHeight - topPad),
            verticalArrangement = Arrangement.spacedBy(if (extras.showsAny) LINE_GAP_WITH_EXTRAS else LINE_GAP),
        ) {
            itemsIndexed(lines, key = { i, line -> "$i@${line.startMs}" }) { index, line ->
                // Lines further from the current one fade a little more (cheap, unlike a blur).
                val distance = if (active < 0) index + 1 else kotlin.math.abs(index - active)
                if (line.text.isBlank()) {
                    BreakDots(line, isActive = index == active, position = position, accent = accent)
                } else {
                    LyricLineText(
                        line = line,
                        isActive = index == active,
                        isPast = active >= 0 && index < active,
                        position = position,
                        distance = if (following) distance else 1,
                        extras = extras,
                        onClick = { onSeek(line.startMs) },
                    )
                }
            }
        }
    }
}

/**
 * Brings line [index] to the reading spot. On screen: an eased scroll by the exact distance. Off screen (after a
 * seek or your own scrolling): jump close first, then glide.
 */
private suspend fun glideTo(
    listState: androidx.compose.foundation.lazy.LazyListState,
    index: Int,
) {
    if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
        listState.scrollToItem((index - 1).coerceAtLeast(0))
    }
    val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (target == null) {
        listState.animateScrollToItem(index)
    } else {
        listState.animateScrollBy(target.offset.toFloat(), tween(FOLLOW_SCROLL_MS, easing = FastOutSlowInEasing))
    }
}

/** The last line that has started (-1 before the first). */
private fun activeIndex(
    starts: LongArray,
    position: Long,
): Int {
    var low = 0
    var high = starts.size - 1
    var found = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (starts[mid] <= position) {
            found = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return found
}

/** A lyrics text style in the font and size picked in Settings → Fonts (Poppins at normal size by default). */
@Composable
private fun lyricsText(
    base: TextStyle,
    weight: FontWeight,
    size: Float,
    lineHeight: Float,
    letterSpacing: Float = 0f,
): TextStyle {
    val picked = LocalLyricsTypography.current
    return base.copy(
        fontFamily = picked.family ?: PoppinsFamily,
        fontWeight = weight,
        fontSize = (size * picked.scale).sp,
        lineHeight = (lineHeight * picked.scale).sp,
        letterSpacing = letterSpacing.sp,
    )
}

private val lyricStyle: TextStyle
    @Composable get() = lyricsText(MaterialTheme.typography.headlineSmall, FontWeight.Bold, 28f, 36f)

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun LyricLineText(
    line: LyricLine,
    isActive: Boolean,
    isPast: Boolean,
    position: State<Long>,
    distance: Int,
    extras: LyricsExtras,
    onClick: () -> Unit,
) {
    val bright = CliBeatsTextPrimary
    val dimAlpha by animateFloatAsState(
        targetValue =
            when {
                isActive && line.words.isEmpty() -> 1f
                isActive -> DIM_ACTIVE_ALPHA
                isPast -> DIM_PAST_ALPHA * distanceFade(distance)
                else -> DIM_ALPHA * distanceFade(distance)
            },
        animationSpec = tween(LINE_FADE_MS),
        label = "lineAlpha",
    )
    val scale by animateFloatAsState(if (isActive) 1f else INACTIVE_SCALE, tween(LINE_FADE_MS), label = "lineScale")
    val style = lyricStyle
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                }.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "Play from this line",
                    onClick = onClick,
                ).padding(vertical = 2.dp)
                .semantics { contentDescription = line.text },
    ) {
        Box {
            Text(text = line.text, style = style, color = bright.copy(alpha = dimAlpha))
            // Syllable sync: the same text in full colour, shown only over the part already sung.
            if (isActive && line.words.isNotEmpty()) {
                // Each character's box is measured once per layout; every frame only picks which are sung.
                var boxes by remember(line) { mutableStateOf<List<Rect>>(emptyList()) }
                val path = remember { Path() }
                Text(
                    text = line.text,
                    style = style,
                    color = bright,
                    onTextLayout = { boxes = characterBoxes(it) },
                    modifier =
                        Modifier.drawWithContent {
                            if (boxes.isEmpty()) return@drawWithContent
                            sungPath(path, line, boxes, position.value)
                            clipPath(path) { this@drawWithContent.drawContent() }
                        },
                )
            }
        }
        SubLines(
            pronunciation = line.pronunciation.takeIf { extras.showPronunciation },
            translation = line.translation.takeIf { extras.showTranslation },
            alpha = if (isActive) SUB_ACTIVE_ALPHA else SUB_ALPHA * distanceFade(distance),
            // Syllable sync: the pronunciation fills along with the line, at the same pace.
            sung = if (isActive && line.words.isNotEmpty()) ({ sungFraction(line, position.value) }) else null,
            active = isActive,
        )
    }
}

/**
 * A line's pronunciation and / or translation, smaller, under it. With [sung] (how much of the line has been
 * sung, 0..1) the pronunciation fills in step with the syllables.
 */
@Composable
private fun SubLines(
    pronunciation: String?,
    translation: String?,
    alpha: Float,
    sung: (() -> Float)? = null,
    /** The line being sung: its translation turns white (whole line, no word-by-word fill). */
    active: Boolean = false,
) {
    val shown = pronunciation?.takeIf { it.isNotBlank() }
    val hasPronunciation = shown != null
    if (shown != null) {
        Box(modifier = Modifier.padding(top = SUB_TOP_GAP)) {
            if (sung == null) {
                Text(text = shown, style = pronunciationStyle, color = CliBeatsTextPrimary.copy(alpha = alpha))
            } else {
                SyncedPronunciation(shown, sung)
            }
        }
    }
    if (!translation.isNullOrBlank()) {
        Text(
            text = translation,
            style = translationStyle,
            color = translationColor(active, alpha),
            modifier = Modifier.padding(top = if (hasPronunciation) 2.dp else SUB_TOP_GAP),
        )
    }
}

@Composable
private fun translationColor(
    active: Boolean,
    alpha: Float,
): Color {
    val target =
        if (active) {
            CliBeatsTextPrimary.copy(alpha = TRANSLATION_ACTIVE_ALPHA)
        } else {
            CliBeatsTextSecondary.copy(alpha = alpha)
        }
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = tween(LINE_FADE_MS),
        label = "translationColor",
    )
    return color
}

/** The pronunciation of the line being sung: dim, with the sung part bright (same idea as the line itself). */
@Composable
private fun SyncedPronunciation(
    text: String,
    sung: () -> Float,
) {
    var boxes by remember(text) { mutableStateOf<List<Rect>>(emptyList()) }
    val path = remember { Path() }
    Text(text = text, style = pronunciationStyle, color = CliBeatsTextPrimary.copy(alpha = SUB_DIM_ALPHA))
    Text(
        text = text,
        style = pronunciationStyle,
        color = CliBeatsTextPrimary,
        onTextLayout = { boxes = characterBoxes(it) },
        modifier =
            Modifier.drawWithContent {
                if (boxes.isEmpty()) return@drawWithContent
                fractionPath(path, boxes, sung())
                clipPath(path) { this@drawWithContent.drawContent() }
            },
    )
}

private val pronunciationStyle: TextStyle
    @Composable get() = lyricsText(MaterialTheme.typography.titleMedium, FontWeight.SemiBold, 18f, 25f, 0.2f)

private val translationStyle: TextStyle
    @Composable get() = lyricsText(MaterialTheme.typography.titleMedium, FontWeight.Medium, 16f, 23f, 0.1f)

/** How much of [line] has been sung by [positionMs], by characters (0..1). */
private fun sungFraction(
    line: LyricLine,
    positionMs: Long,
): Float {
    val total = line.words.sumOf { it.text.length }
    if (total == 0) return 0f
    var sung = 0f
    for (word in line.words) {
        if (positionMs < word.startMs) break
        val progress =
            if (positionMs >= word.endMs || word.endMs <= word.startMs) {
                1f
            } else {
                (positionMs - word.startMs).toFloat() / (word.endMs - word.startMs)
            }
        sung += word.text.length * progress
        if (progress < 1f) break
    }
    return sung / total
}

/** Sets [path] to the first [fraction] of the text whose character [boxes] these are. */
private fun fractionPath(
    path: Path,
    boxes: List<Rect>,
    fraction: Float,
) {
    path.reset()
    val upTo = fraction.coerceIn(0f, 1f) * boxes.size
    for ((i, box) in boxes.withIndex()) {
        if (upTo <= i) break
        val filled = (upTo - i).coerceAtMost(1f)
        path.addRect(Rect(box.left, box.top, box.left + box.width * filled, box.bottom))
    }
}

/** Each character's box, as tall as its text line (so ascenders and descenders are covered). */
private fun characterBoxes(layout: TextLayoutResult): List<Rect> =
    List(layout.layoutInput.text.length) { at ->
        val box = layout.getBoundingBox(at)
        val lineIndex = layout.getLineForOffset(at)
        Rect(box.left, layout.getLineTop(lineIndex), box.right, layout.getLineBottom(lineIndex))
    }

/**
 * Sets [path] to the part of [line] sung by [positionMs]: whole syllables, and the current one up to how far
 * it has got (each of its characters takes an equal share of its time).
 */
private fun sungPath(
    path: Path,
    line: LyricLine,
    boxes: List<Rect>,
    positionMs: Long,
) {
    path.reset()
    var offset = 0
    for (word in line.words) {
        val chars = word.text.length
        if (positionMs < word.startMs) break
        val progress =
            if (positionMs >= word.endMs || word.endMs <= word.startMs) {
                1f
            } else {
                (positionMs - word.startMs).toFloat() / (word.endMs - word.startMs)
            }
        for (i in 0 until chars) {
            val box = boxes.getOrNull(offset + i) ?: break
            val charStart = i.toFloat() / chars
            if (progress <= charStart) break
            val filled = ((progress - charStart) * chars).coerceIn(0f, 1f)
            path.addRect(Rect(box.left, box.top, box.left + box.width * filled, box.bottom))
        }
        offset += chars
    }
}

/** An instrumental break: three dots that fill as the break goes on, while it's the current line. */
@Composable
private fun BreakDots(
    line: LyricLine,
    isActive: Boolean,
    position: State<Long>,
    accent: Color,
) {
    val height = if (isActive && line.endMs - line.startMs >= BREAK_DOTS_MIN_MS) BREAK_HEIGHT else 0.dp
    Row(
        modifier = Modifier.height(height).padding(start = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (height == 0.dp) return@Row
        repeat(BREAK_DOTS) { dot ->
            Box(
                modifier =
                    Modifier.size(9.dp).drawBehind {
                        val span = (line.endMs - line.startMs).coerceAtLeast(1L).toFloat()
                        val progress = ((position.value - line.startMs) / span).coerceIn(0f, 1f)
                        val lit = (progress * BREAK_DOTS - dot).coerceIn(0f, 1f)
                        drawCircle(color = accent.copy(alpha = 0.25f + 0.75f * lit))
                    },
            )
        }
    }
}

/** Plain (untimed) lyrics: the text, verse by verse (line by line with translations / pronunciations on). */
@Composable
private fun PlainLyrics(
    lyrics: Lyrics.Plain,
    extras: LyricsExtras,
) {
    val lines = remember(lyrics.text) { lyrics.text.lines() }
    val lineStyle = lyricsText(MaterialTheme.typography.titleMedium, FontWeight.SemiBold, 20f, 30f)
    LazyColumn(
        modifier = Modifier.fillMaxSize().fadingEdges(),
        contentPadding = PaddingValues(vertical = 24.dp),
    ) {
        itemsIndexed(lines) { i, line ->
            if (line.isBlank()) {
                Box(Modifier.height(22.dp))
            } else {
                Column(modifier = Modifier.padding(bottom = if (extras.showsAny) 16.dp else 4.dp)) {
                    Text(text = line.trim(), style = lineStyle, color = CliBeatsTextPrimary.copy(alpha = 0.92f))
                    SubLines(
                        pronunciation = lyrics.pronunciations.getOrNull(i).takeIf { extras.showPronunciation },
                        translation = lyrics.translations.getOrNull(i).takeIf { extras.showTranslation },
                        alpha = SUB_ALPHA,
                    )
                }
            }
        }
    }
}

/** Fades the list out at the top and bottom edges instead of cutting lines off. */
private fun Modifier.fadingEdges(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(
            brush =
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    EDGE_FADE to Color.Black,
                    1f - EDGE_FADE to Color.Black,
                    1f to Color.Transparent,
                ),
            blendMode = BlendMode.DstIn,
        )
    }

/** 1 for the lines next to the current one, a little less further away. */
private fun distanceFade(distance: Int): Float = if (distance <= 1) 1f else maxOf(0.45f, 1f - 0.18f * (distance - 1))

private const val FOLLOW_SCROLL_MS = 520
private const val SUB_ALPHA = 0.5f
private const val TRANSLATION_ACTIVE_ALPHA = 0.95f
private const val SUB_DIM_ALPHA = 0.4f
private val SUB_TOP_GAP = 6.dp
private val LINE_GAP_WITH_EXTRAS = 26.dp
private const val SUB_ACTIVE_ALPHA = 0.82f
private val TOGGLE_SIZE = 34.dp
private const val INTRO_MIN_MS = 4_000L
private const val FOLLOW_PAUSE_MS = 3_000L
private const val ACTIVE_LINE_AT = 0.28f
private val LINE_GAP = 18.dp
private const val DIM_ALPHA = 0.32f
private const val DIM_PAST_ALPHA = 0.26f
private const val DIM_ACTIVE_ALPHA = 0.36f
private const val INACTIVE_SCALE = 0.94f
private const val LINE_FADE_MS = 280
private const val BREAK_DOTS = 3
private const val BREAK_DOTS_MIN_MS = 3_000L
private val BREAK_HEIGHT = 30.dp
private const val EDGE_FADE = 0.08f
private val SOURCE_FOUND = Color(0xFF3DDC84)
private val SOURCE_OFFLINE = Color(0xFFE5534B)

/** [color] lightened toward white until it stands out on a dark background (it keeps its hue). */
private fun readableAccent(color: Color): Color {
    var c = color
    var step = 0
    while (c.luminance() < MIN_TOGGLE_LUMINANCE && step < 10) {
        c = androidx.compose.ui.graphics.lerp(c, Color.White, 0.15f)
        step++
    }
    return c
}

private const val MIN_TOGGLE_LUMINANCE = 0.38f
