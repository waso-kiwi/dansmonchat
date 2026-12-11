package fr.dansmonchat.model

internal enum class ReadingTheme { System, Light, Dark }

internal enum class ReadingSize(val multiplier: Float) {
    System(1f),
    Large(1.125f),
    ExtraLarge(1.25f),
}

internal enum class ReadingSpacing(val lineHeight: Float) {
    Standard(1.5f),
    Relaxed(1.8f),
}

internal data class ReadingPreferences(
    val theme: ReadingTheme = ReadingTheme.System,
    val size: ReadingSize = ReadingSize.System,
    val spacing: ReadingSpacing = ReadingSpacing.Standard,
)
