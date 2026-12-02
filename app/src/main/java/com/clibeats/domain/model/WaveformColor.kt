package com.clibeats.domain.model

/** Colour of the played part of the Now Playing waveform (Settings → Appearance → Waveform). */
enum class WaveformColor(
    val label: String,
) {
    /** Bright white: the original look. */
    WHITE("White"),

    /** White, dimmed: easier on the eyes in the dark. */
    SOFT("Soft"),

    /** The song's colour (or the theme accent). */
    ACCENT("Accent"),

    /** The theme's grey text colour. */
    GREY("Grey"),
    ;

    companion object {
        fun fromStored(name: String?): WaveformColor = entries.firstOrNull { it.name == name } ?: WHITE
    }
}
