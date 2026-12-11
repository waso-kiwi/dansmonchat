package fr.dansmonchat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import fr.dansmonchat.R
import fr.dansmonchat.model.ReadingPreferences
import fr.dansmonchat.model.ReadingTheme

private val lightMessagerie = lightColorScheme(
    primary = Color(0xFF4E6A2E),
    onPrimary = Color(0xFFFFFFFF),
    background = Color(0xFFE1E2E7),
    onBackground = Color(0xFF343B58),
    surface = Color(0xFFF2F3F7),
    onSurface = Color(0xFF343B58),
    onSurfaceVariant = Color(0xFF4C5478),
    outline = Color(0xFF6172B0),
    outlineVariant = Color(0xFFD3D6E1),
    surfaceVariant = Color(0xFFE3E5EC),
    error = Color(0xFFB0234A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFEFE3CC),
    onErrorContainer = Color(0xFF5C4413),
    secondary = Color(0xFF4E6A2E),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFF4E6A2E),
    onTertiary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3E5EC),
    onPrimaryContainer = Color(0xFF343B58),
    primaryFixed = Color(0xFFE3E5EC),
    primaryFixedDim = Color(0xFFE3E5EC),
    onPrimaryFixed = Color(0xFF343B58),
    onPrimaryFixedVariant = Color(0xFF4C5478),
    secondaryContainer = Color(0xFFE3E5EC),
    onSecondaryContainer = Color(0xFF343B58),
    secondaryFixed = Color(0xFFE3E5EC),
    secondaryFixedDim = Color(0xFFE3E5EC),
    onSecondaryFixed = Color(0xFF343B58),
    onSecondaryFixedVariant = Color(0xFF4C5478),
    tertiaryContainer = Color(0xFFE3E5EC),
    onTertiaryContainer = Color(0xFF343B58),
    tertiaryFixed = Color(0xFFE3E5EC),
    tertiaryFixedDim = Color(0xFFE3E5EC),
    onTertiaryFixed = Color(0xFF343B58),
    onTertiaryFixedVariant = Color(0xFF4C5478),
    surfaceContainer = Color(0xFFF2F3F7),
    surfaceDim = Color(0xFFF2F3F7),
    surfaceBright = Color(0xFFF2F3F7),
    surfaceContainerLowest = Color(0xFFF2F3F7),
    surfaceContainerLow = Color(0xFFF2F3F7),
    surfaceContainerHigh = Color(0xFFF2F3F7),
    surfaceContainerHighest = Color(0xFFF2F3F7),
    surfaceTint = Color(0xFFF2F3F7),
    inverseSurface = Color(0xFF1F2230),
    inverseOnSurface = Color(0xFFC0CAF5),
    inversePrimary = Color(0xFF9ECE6A),
    scrim = Color(0xFFE1E2E7),
)

private val darkMessagerie = darkColorScheme(
    primary = Color(0xFF9ECE6A),
    onPrimary = Color(0xFF16161E),
    background = Color(0xFF1A1B26),
    onBackground = Color(0xFFC0CAF5),
    surface = Color(0xFF1F2230),
    onSurface = Color(0xFFC0CAF5),
    onSurfaceVariant = Color(0xFF9AA2C8),
    outline = Color(0xFF6B7399),
    outlineVariant = Color(0xFF2C3048),
    surfaceVariant = Color(0xFF272B3F),
    error = Color(0xFFF7768E),
    onError = Color(0xFF16161E),
    errorContainer = Color(0xFF3A3226),
    onErrorContainer = Color(0xFFE0AF68),
    secondary = Color(0xFF9ECE6A),
    onSecondary = Color(0xFF16161E),
    tertiary = Color(0xFF9ECE6A),
    onTertiary = Color(0xFF16161E),
    primaryContainer = Color(0xFF272B3F),
    onPrimaryContainer = Color(0xFFC0CAF5),
    primaryFixed = Color(0xFFE3E5EC),
    primaryFixedDim = Color(0xFFE3E5EC),
    onPrimaryFixed = Color(0xFF343B58),
    onPrimaryFixedVariant = Color(0xFF4C5478),
    secondaryContainer = Color(0xFF272B3F),
    onSecondaryContainer = Color(0xFFC0CAF5),
    secondaryFixed = Color(0xFFE3E5EC),
    secondaryFixedDim = Color(0xFFE3E5EC),
    onSecondaryFixed = Color(0xFF343B58),
    onSecondaryFixedVariant = Color(0xFF4C5478),
    tertiaryContainer = Color(0xFF272B3F),
    onTertiaryContainer = Color(0xFFC0CAF5),
    tertiaryFixed = Color(0xFFE3E5EC),
    tertiaryFixedDim = Color(0xFFE3E5EC),
    onTertiaryFixed = Color(0xFF343B58),
    onTertiaryFixedVariant = Color(0xFF4C5478),
    surfaceContainer = Color(0xFF1F2230),
    surfaceDim = Color(0xFF1F2230),
    surfaceBright = Color(0xFF1F2230),
    surfaceContainerLowest = Color(0xFF1F2230),
    surfaceContainerLow = Color(0xFF1F2230),
    surfaceContainerHigh = Color(0xFF1F2230),
    surfaceContainerHighest = Color(0xFF1F2230),
    surfaceTint = Color(0xFF1F2230),
    inverseSurface = Color(0xFFF2F3F7),
    inverseOnSurface = Color(0xFF343B58),
    inversePrimary = Color(0xFF4E6A2E),
    scrim = Color(0xFF1A1B26),
)

internal data class ReaderChromePalette(
    val glass: Color,
    val glassOutline: Color,
    val warning: Color,
    val onWarning: Color,
    val tileBorder: Color,
    val replyRail: Color,
)

private val lightChrome = ReaderChromePalette(
    glass = Color(0xFFECEDF2).copy(alpha = .86f),
    glassOutline = Color(0xFF343B58).copy(alpha = .18f),
    warning = Color(0xFFEFE3CC),
    onWarning = Color(0xFF5C4413),
    tileBorder = Color(0xFFA8AECB),
    replyRail = Color(0xFFA8AECB),
)
private val darkChrome = ReaderChromePalette(
    glass = Color(0xFF1A1B26).copy(alpha = .86f),
    glassOutline = Color(0xFFC0CAF5).copy(alpha = .16f),
    warning = Color(0xFF3A3226),
    onWarning = Color(0xFFE0AF68),
    tileBorder = Color(0xFF414868),
    replyRail = Color(0xFF414868),
)

private val lightSpeakers = listOf(
    Color(0xFF114FA2),
    Color(0xFF6712D8),
    Color(0xFF7E4100),
    Color(0xFF005876),
    Color(0xFFA30835),
    Color(0xFF42582B),
    Color(0xFF644D2C),
    Color(0xFF0B5C4C),
    Color(0xFF951F62),
    Color(0xFF484F72),
)
private val darkSpeakers = listOf(
    Color(0xFF8BAEF8),
    Color(0xFFBE9FF7),
    Color(0xFFFF9E64),
    Color(0xFF7DCFFF),
    Color(0xFFF88FA3),
    Color(0xFF9ECE6A),
    Color(0xFFE0AF68),
    Color(0xFF73DACA),
    Color(0xFFFF85CB),
    Color(0xFFA9B1D6),
)

internal val LocalSpeakerColors = staticCompositionLocalOf { lightSpeakers }
internal val LocalReaderChrome = staticCompositionLocalOf { lightChrome }
internal val LocalReaderDarkTheme = staticCompositionLocalOf { false }
internal val LocalReadingPreferences = staticCompositionLocalOf { ReadingPreferences() }

private val luciole = FontFamily(
    Font(R.font.luciole_regular, FontWeight.Normal),
    Font(R.font.luciole_bold, FontWeight.Bold),
)

private val chromeFont = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight(100), variationSettings = FontVariation.Settings(FontVariation.weight(100))),
    Font(R.font.jetbrains_mono, FontWeight(200), variationSettings = FontVariation.Settings(FontVariation.weight(200))),
    Font(R.font.jetbrains_mono, FontWeight(300), variationSettings = FontVariation.Settings(FontVariation.weight(300))),
    Font(R.font.jetbrains_mono, FontWeight(400), variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jetbrains_mono, FontWeight(500), variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.jetbrains_mono, FontWeight(600), variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.jetbrains_mono, FontWeight(700), variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.jetbrains_mono, FontWeight(800), variationSettings = FontVariation.Settings(FontVariation.weight(800))),
)

private val readerTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = chromeFont),
        displayMedium = displayMedium.copy(fontFamily = chromeFont),
        displaySmall = displaySmall.copy(fontFamily = chromeFont),
        headlineLarge = TextStyle(fontFamily = chromeFont, fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 31.05.sp),
        headlineMedium = TextStyle(fontFamily = chromeFont, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 27.6.sp),
        headlineSmall = headlineSmall.copy(fontFamily = chromeFont),
        titleLarge = TextStyle(fontFamily = chromeFont, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.5.sp),
        titleMedium = TextStyle(fontFamily = chromeFont, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.8.sp),
        titleSmall = titleSmall.copy(fontFamily = chromeFont),
        bodyLarge = TextStyle(fontFamily = chromeFont, fontSize = 16.sp, lineHeight = 22.08.sp),
        bodyMedium = TextStyle(fontFamily = chromeFont, fontSize = 15.sp, lineHeight = 22.5.sp),
        bodySmall = TextStyle(fontFamily = chromeFont, fontSize = 13.sp, lineHeight = 18.2.sp),
        labelLarge = TextStyle(fontFamily = chromeFont, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 17.5.sp),
        labelMedium = TextStyle(fontFamily = chromeFont, fontSize = 12.sp, lineHeight = 14.4.sp),
        labelSmall = labelSmall.copy(fontFamily = chromeFont),
    )
}

internal fun TextStyle.inReadingFont(): TextStyle = copy(fontFamily = luciole)

@Composable
internal fun DansMonChatTheme(preferences: ReadingPreferences, content: @Composable () -> Unit) {
    val dark = when (preferences.theme) {
        ReadingTheme.System -> isSystemInDarkTheme()
        ReadingTheme.Light -> false
        ReadingTheme.Dark -> true
    }
    CompositionLocalProvider(
        LocalSpeakerColors provides if (dark) darkSpeakers else lightSpeakers,
        LocalReaderChrome provides if (dark) darkChrome else lightChrome,
        LocalReaderDarkTheme provides dark,
        LocalReadingPreferences provides preferences,
    ) {
        MaterialTheme(
            colorScheme = if (dark) darkMessagerie else lightMessagerie,
            typography = readerTypography,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(0.dp), small = RoundedCornerShape(0.dp),
                medium = RoundedCornerShape(0.dp), large = RoundedCornerShape(0.dp),
                extraLarge = RoundedCornerShape(0.dp),
            ),
            content = content,
        )
    }
}

@Composable
internal fun TextStyle.forReading(dialogue: Boolean = false): TextStyle {
    val preferences = LocalReadingPreferences.current
    val scale = preferences.size.multiplier
    return copy(
        fontSize = fontSize * scale,
        lineHeight = if (dialogue) preferences.spacing.lineHeight.em else lineHeight * scale,
    )
}
