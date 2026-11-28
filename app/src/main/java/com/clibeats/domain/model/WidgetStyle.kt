package com.clibeats.domain.model

enum class WidgetStyle(
    val displayName: String,
) {
    FROSTED_GLASS("Frosted"),
    SOLID_TUI("Solid TUI"),
    ;

    companion object {
        fun fromName(name: String?): WidgetStyle = entries.firstOrNull { it.name == name } ?: FROSTED_GLASS
    }
}
