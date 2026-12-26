package com.clibeats.presentation.widget

import android.content.Context
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val WIDGET_PREFS_NAME = "clibeats_widget_cache"
private const val KEY_SNAPSHOT_JSON = "snapshot_json"
private const val DEFAULT_ACCENT_ARGB = 0xFF1DB954.toInt()
internal const val WIDGET_PROGRESS_BUCKET_MS = 5_000L

enum class WidgetOutputIcon {
    SPEAKER,
    BLUETOOTH,
    HEADPHONES,
    ;

    companion object {
        fun fromName(name: String?): WidgetOutputIcon = entries.firstOrNull { it.name == name } ?: SPEAKER
    }
}

@Serializable
data class WidgetStateSnapshot(
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val sourceLabel: String = "",
    val codecLabel: String = "",
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val isLiked: Boolean = false,
    val outputLabel: String = "Speaker",
    val outputIconName: String = WidgetOutputIcon.SPEAKER.name,
    val upNextLabel: String = "",
    val wallpaperPrimaryArgb: Int? = null,
    val wallpaperSecondaryArgb: Int? = null,
    val themeModeName: String = CliBeatsThemeMode.DARK.name,
    val accentArgb: Int = DEFAULT_ACCENT_ARGB,
    val widgetStyleName: String = WidgetStyle.LIQUID_GLASS.name,
    val widgetOpacityPercent: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** The lyric line being sung, when lyrics on the widget are on and the song has timed lyrics. */
    val lyricLine: String = "",
    val lyricSungChars: Int = 0,
    val lyricNext: String = "",
    val lyricsLoading: Boolean = true,
) {
    val hasLyric: Boolean
        get() = lyricLine.isNotBlank()

    val hasTrack: Boolean
        get() = !trackId.isNullOrBlank() && title.isNotBlank()

    val themeMode: CliBeatsThemeMode
        get() = CliBeatsThemeMode.entries.firstOrNull { it.name == themeModeName } ?: CliBeatsThemeMode.DARK

    val widgetStyle: WidgetStyle
        get() = WidgetStyle.fromName(widgetStyleName)

    val backdropOpacityPercent: Int
        get() = (widgetOpacityPercent ?: widgetStyle.defaultOpacityPercent).coerceIn(0, 100)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val progressBucket: Long
        get() = (positionMs.coerceAtLeast(0L)) / WIDGET_PROGRESS_BUCKET_MS

    val outputIcon: WidgetOutputIcon
        get() = WidgetOutputIcon.fromName(outputIconName)
}

/**
 * Event-only deduplication key for battery-saver and compact widgets that do not show live
 * waveform progress or lyrics. Changes strictly on track change, play/pause, favorite, output, or theme.
 */
data class WidgetStaticKey(
    val trackId: String?,
    val title: String,
    val artist: String,
    val codecLabel: String,
    val artworkUrl: String?,
    val isPlaying: Boolean,
    val isLiked: Boolean,
    val outputIconName: String,
    val upNextLabel: String,
    val wallpaperPrimaryArgb: Int?,
    val wallpaperSecondaryArgb: Int?,
    val themeModeName: String,
    val accentArgb: Int,
    val widgetStyleName: String,
    val backdropOpacityPercent: Int,
)

/**
 * Render deduplication key that quantizes [positionMs] into 5-second buckets and updates lyrics
 * per line (not per syllable) so playback ticks never flood AppWidgetManager IPC.
 */
data class WidgetRenderKey(
    val trackId: String?,
    val title: String,
    val artist: String,
    val codecLabel: String,
    val artworkUrl: String?,
    val isPlaying: Boolean,
    val isLiked: Boolean,
    val outputIconName: String,
    val outputLabel: String,
    val upNextLabel: String,
    val wallpaperPrimaryArgb: Int?,
    val wallpaperSecondaryArgb: Int?,
    val themeModeName: String,
    val accentArgb: Int,
    val widgetStyleName: String,
    val backdropOpacityPercent: Int,
    val progressBucket: Long,
    val durationMs: Long,
    val lyricLine: String,
    val lyricNext: String,
    val lyricsLoading: Boolean,
)

/** Subset key governing static visual assets (backdrop blur + artwork frame). */
data class WidgetVisualAssetKey(
    val trackId: String?,
    val artworkUrl: String?,
    val themeModeName: String,
    val accentArgb: Int,
    val widgetStyleName: String,
    val backdropOpacityPercent: Int,
    val wallpaperPrimaryArgb: Int?,
    val wallpaperSecondaryArgb: Int?,
)

fun WidgetStateSnapshot.toStaticKey(): WidgetStaticKey =
    WidgetStaticKey(
        trackId = trackId,
        title = title,
        artist = artist,
        codecLabel = codecLabel,
        artworkUrl = artworkUrl,
        isPlaying = isPlaying,
        isLiked = isLiked,
        outputIconName = outputIconName,
        upNextLabel = upNextLabel,
        wallpaperPrimaryArgb = wallpaperPrimaryArgb,
        wallpaperSecondaryArgb = wallpaperSecondaryArgb,
        themeModeName = themeModeName,
        accentArgb = accentArgb,
        widgetStyleName = widgetStyleName,
        backdropOpacityPercent = backdropOpacityPercent,
    )

fun WidgetStateSnapshot.toRenderKey(): WidgetRenderKey =
    WidgetRenderKey(
        trackId = trackId,
        title = title,
        artist = artist,
        codecLabel = codecLabel,
        artworkUrl = artworkUrl,
        isPlaying = isPlaying,
        isLiked = isLiked,
        outputIconName = outputIconName,
        outputLabel = outputLabel,
        upNextLabel = upNextLabel,
        wallpaperPrimaryArgb = wallpaperPrimaryArgb,
        wallpaperSecondaryArgb = wallpaperSecondaryArgb,
        themeModeName = themeModeName,
        accentArgb = accentArgb,
        widgetStyleName = widgetStyleName,
        backdropOpacityPercent = backdropOpacityPercent,
        progressBucket = progressBucket,
        durationMs = durationMs,
        lyricLine = lyricLine,
        lyricNext = lyricNext,
        lyricsLoading = lyricsLoading,
    )

fun WidgetStateSnapshot.toVisualAssetKey(effectiveAccentArgb: Int): WidgetVisualAssetKey =
    WidgetVisualAssetKey(
        trackId = trackId,
        artworkUrl = artworkUrl,
        themeModeName = themeModeName,
        accentArgb = effectiveAccentArgb,
        widgetStyleName = widgetStyleName,
        backdropOpacityPercent = backdropOpacityPercent,
        wallpaperPrimaryArgb = wallpaperPrimaryArgb,
        wallpaperSecondaryArgb = wallpaperSecondaryArgb,
    )

object WidgetSnapshotStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun save(
        context: Context,
        snapshot: WidgetStateSnapshot,
    ) {
        val prefs = context.getSharedPreferences(WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SNAPSHOT_JSON, json.encodeToString(snapshot)).apply()
    }

    fun load(context: Context): WidgetStateSnapshot {
        val prefs = context.getSharedPreferences(WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SNAPSHOT_JSON, null) ?: return WidgetStateSnapshot()
        return runCatching { json.decodeFromString<WidgetStateSnapshot>(raw) }.getOrElse { WidgetStateSnapshot() }
    }
}
