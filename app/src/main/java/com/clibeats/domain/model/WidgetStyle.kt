package com.clibeats.domain.model

@Suppress("MagicNumber")
enum class WidgetStyle(
    val displayName: String,
    val defaultOpacityPercent: Int,
) {
    LIQUID_GLASS("Liquid Glass", 78),
    FROSTED_GLASS("Frosted", 70),
    SOLID_TUI("Solid TUI", 100),
    TRANSLUCENT("Translucent", 45),
    ;

    companion object {
        fun fromName(name: String?): WidgetStyle = entries.firstOrNull { it.name == name } ?: LIQUID_GLASS
    }
}
