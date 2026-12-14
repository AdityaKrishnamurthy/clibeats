package com.clibeats.domain.model

/**
 * How the widget card is painted.
 *
 * [LIQUID_GLASS] keeps its constant name because that is what the preference store holds. It paints
 * a thin scrim with a lit rim and a specular sweep, and leaves the rest transparent so the launcher's
 * own wallpaper shows through and moves behind the card. It cannot refract that wallpaper: a
 * RemoteViews widget never receives the pixels drawn behind it, so there is no real image to bend.
 */
@Suppress("MagicNumber")
enum class WidgetStyle(
    val displayName: String,
    val defaultOpacityPercent: Int,
) {
    LIQUID_GLASS("Clear glass", 38),
    COLORED_GLASS("Coloured glass", 76),
    FROSTED_GLASS("Frosted", 70),
    SOLID_TUI("Solid TUI", 100),
    TRANSLUCENT("Translucent", 45),
    BORDERLESS("Borderless", 0),
    ;

    companion object {
        fun fromName(name: String?): WidgetStyle = entries.firstOrNull { it.name == name } ?: LIQUID_GLASS
    }
}
