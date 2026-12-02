package com.clibeats.presentation.theme

import android.graphics.Typeface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * A font picked in Settings → Fonts. The two bundled with the app cost no extra space; any other comes from a
 * file: one of the phone's installed fonts, or a TTF / OTF the user imported.
 */
sealed interface FontChoice {
    /** How it's saved in preferences. */
    val stored: String

    /** The place's own font (Poppins for lyrics; the usual mix on Now Playing). */
    data object Default : FontChoice {
        override val stored = "default"
    }

    data object Poppins : FontChoice {
        override val stored = "poppins"
    }

    data object JetBrainsMono : FontChoice {
        override val stored = "jetbrains"
    }

    data object SpaceGrotesk : FontChoice {
        override val stored = "spacegrotesk"
    }

    /** The phone's own text font (Roboto, One UI Sans, …). */
    data object System : FontChoice {
        override val stored = "system"
    }

    data class FromFile(
        val path: String,
    ) : FontChoice {
        override val stored get() = FILE_PREFIX + path
        val name: String get() = File(path).nameWithoutExtension
    }

    companion object {
        private const val FILE_PREFIX = "file:"

        fun parse(stored: String?): FontChoice =
            when {
                stored == null -> Default
                stored == Poppins.stored -> Poppins
                stored == JetBrainsMono.stored -> JetBrainsMono
                stored == SpaceGrotesk.stored -> SpaceGrotesk
                stored == System.stored -> System
                stored.startsWith(FILE_PREFIX) -> FromFile(stored.removePrefix(FILE_PREFIX))
                else -> Default
            }
    }
}

/**
 * The [FontFamily] for [choice]; null for [FontChoice.Default] (keep the place's own font) and for a file that
 * can't be read any more (deleted, or the phone's fonts changed), so text never fails to show.
 */
@Composable
fun rememberFontFamily(choice: FontChoice): FontFamily? =
    remember(choice) {
        when (choice) {
            FontChoice.Default -> null
            FontChoice.Poppins -> PoppinsFamily
            FontChoice.JetBrainsMono -> JetBrainsMonoFamily
            FontChoice.SpaceGrotesk -> SpaceGroteskFamily
            FontChoice.System -> FontFamily.Default
            is FontChoice.FromFile -> fontFamilyFromFile(choice.path)
        }
    }

/** Reads a font file once per path; null when Android can't read it. */
fun fontFamilyFromFile(path: String): FontFamily? =
    synchronized(fileFamilies) {
        fileFamilies.getOrPut(path) {
            runCatching {
                val file = File(path)
                if (!file.canRead()) null else FontFamily(Typeface.Builder(file).build() ?: return@runCatching null)
            }.getOrNull()
        }
    }

/** Drops a font file read earlier (after it's deleted, so a new file at the same path is read afresh). */
fun forgetFontFile(path: String) {
    synchronized(fileFamilies) { fileFamilies.remove(path) }
}

private val fileFamilies = HashMap<String, FontFamily?>()

/** The lyrics font and size picked in Settings → Fonts. */
data class LyricsTypography(
    /** null: Poppins, the default. */
    val family: FontFamily? = null,
    /** Text size as a share of the normal size. */
    val scale: Float = 1f,
)

val LocalLyricsTypography = staticCompositionLocalOf { LyricsTypography() }

/** Lyrics text size range in Settings, as shares of the normal size. */
const val LYRICS_SCALE_MIN = 0.7f
const val LYRICS_SCALE_MAX = 1.6f

/** This style in [family], or unchanged when there's none. */
fun TextStyle.withFont(family: FontFamily?): TextStyle = if (family == null) this else copy(fontFamily = family)

/** Now Playing title/artist size range in Settings, as shares of the normal size. */
const val NOW_PLAYING_SCALE_MIN = 0.8f
const val NOW_PLAYING_SCALE_MAX = 1.4f

/**
 * The song title on Now Playing:
 * - default: Space Grotesk Medium, 24 sp;
 * - JetBrains Mono: SemiBold 18 sp, the v2.10.0 terminal look (a monospace font needs the smaller size);
 * - any other font: Normal 24 sp.
 * [scale] is the size picked in Settings → Fonts.
 */
@Composable
fun nowPlayingTitleStyle(
    choice: FontChoice,
    family: FontFamily?,
    scale: Float,
): TextStyle {
    val base = MaterialTheme.typography.headlineSmall
    val style =
        when (choice) {
            FontChoice.JetBrainsMono -> base
            FontChoice.Default, FontChoice.SpaceGrotesk ->
                base.copy(
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    letterSpacing = (-0.2).sp,
                )
            else ->
                base.copy(
                    fontFamily = family ?: FontFamily.Default,
                    fontWeight = FontWeight.Normal,
                    fontSize = 24.sp,
                    lineHeight = 32.sp,
                )
        }
    return style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale)
}

/** The artist under the title on Now Playing: JetBrains Mono, unless a font other than the title's is picked. */
@Composable
fun nowPlayingArtistStyle(
    choice: FontChoice,
    family: FontFamily?,
    scale: Float,
): TextStyle {
    val keepsMono =
        choice == FontChoice.Default ||
            choice == FontChoice.JetBrainsMono ||
            choice == FontChoice.SpaceGrotesk
    val base = MaterialTheme.typography.bodyLarge.withFont(if (keepsMono) null else family)
    return base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale)
}
