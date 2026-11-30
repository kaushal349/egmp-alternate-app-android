package com.bluewink.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.DarkModePreference

// 1. Ocean Blue — Classic Bluewink EV Navy & Electric Blue
private val OceanLight = lightColorScheme(
    primary = Color(0xFF0C4A9E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4FF),
    onPrimaryContainer = Color(0xFF001A43),
    secondary = Color(0xFF4A5D78),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E3F5),
    onSecondaryContainer = Color(0xFF102038),
    tertiary = Color(0xFF006B5E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFA6F2E2),
    onTertiaryContainer = Color(0xFF00201B),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474E),
)

private val OceanDark = darkColorScheme(
    primary = Color(0xFFA9C7FF),
    onPrimary = Color(0xFF002E6E),
    primaryContainer = Color(0xFF0C2340),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Color(0xFFBCC7DB),
    onSecondary = Color(0xFF253144),
    secondaryContainer = Color(0xFF1F2B3D),
    onSecondaryContainer = Color(0xFFD9E3F5),
    tertiary = Color(0xFF8AD6C6),
    onTertiary = Color(0xFF003730),
    tertiaryContainer = Color(0xFF005046),
    onTertiaryContainer = Color(0xFFA6F2E2),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF282B33),
    onSurfaceVariant = Color(0xFFC4C6D0),
)

// 2. Cyber Emerald — Eco EV Green & Mint
private val EmeraldLight = lightColorScheme(
    primary = Color(0xFF006C4C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF89F8C7),
    onPrimaryContainer = Color(0xFF002114),
    secondary = Color(0xFF4C6358),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFE9DA),
    onSecondaryContainer = Color(0xFF092017),
    tertiary = Color(0xFF3E6374),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC2E8FC),
    onTertiaryContainer = Color(0xFF001F2A),
    surface = Color(0xFFF6FBF6),
    onSurface = Color(0xFF171D1A),
    surfaceVariant = Color(0xFFDBE5DE),
    onSurfaceVariant = Color(0xFF404944),
)

private val EmeraldDark = darkColorScheme(
    primary = Color(0xFF6CDBAC),
    onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF005138),
    onPrimaryContainer = Color(0xFF89F8C7),
    secondary = Color(0xFFB3CCBE),
    onSecondary = Color(0xFF1F352B),
    secondaryContainer = Color(0xFF354B41),
    onSecondaryContainer = Color(0xFFCFE9DA),
    tertiary = Color(0xFFA6CCE0),
    onTertiary = Color(0xFF093544),
    tertiaryContainer = Color(0xFF254B5B),
    onTertiaryContainer = Color(0xFFC2E8FC),
    surface = Color(0xFF0F1512),
    onSurface = Color(0xFFDEE4DF),
    surfaceVariant = Color(0xFF25302A),
    onSurfaceVariant = Color(0xFFBFC9C2),
)

// 3. Midnight OLED — True Pitch-Black Surface + Electric Cyan Accents
private val MidnightOledLight = lightColorScheme(
    primary = Color(0xFF006780),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB8EAFF),
    onPrimaryContainer = Color(0xFF001F28),
    secondary = Color(0xFF4C626B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFE6F1),
    onSecondaryContainer = Color(0xFF071E26),
    tertiary = Color(0xFF5B5B7E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE1E0FF),
    onTertiaryContainer = Color(0xFF181837),
    surface = Color(0xFFF7FAFC),
    onSurface = Color(0xFF171C1E),
    surfaceVariant = Color(0xFFDCE4E8),
    onSurfaceVariant = Color(0xFF40484C),
)

private val MidnightOledDark = darkColorScheme(
    primary = Color(0xFF5CD5FB),
    onPrimary = Color(0xFF003544),
    primaryContainer = Color(0xFF002633),
    onPrimaryContainer = Color(0xFFB8EAFF),
    secondary = Color(0xFFB3CAD5),
    onSecondary = Color(0xFF1E333C),
    secondaryContainer = Color(0xFF141D22),
    onSecondaryContainer = Color(0xFFCFE6F1),
    tertiary = Color(0xFFC4C3EB),
    onTertiary = Color(0xFF2D2D4D),
    tertiaryContainer = Color(0xFF1E1E38),
    onTertiaryContainer = Color(0xFFE1E0FF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE6ECF0),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFE6ECF0),
    surfaceVariant = Color(0xFF14181C),
    onSurfaceVariant = Color(0xFFBFC8CC),
)

// 4. Sunset Copper — Warm Performance Amber / Terracotta & Slate
private val SunsetLight = lightColorScheme(
    primary = Color(0xFF9C4319),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCC),
    onPrimaryContainer = Color(0xFF360F00),
    secondary = Color(0xFF765749),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBCC),
    onSecondaryContainer = Color(0xFF2C160B),
    tertiary = Color(0xFF665F30),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEEE3A9),
    onTertiaryContainer = Color(0xFF201C00),
    surface = Color(0xFFFFF8F6),
    onSurface = Color(0xFF221A16),
    surfaceVariant = Color(0xFFF4DED5),
    onSurfaceVariant = Color(0xFF52443D),
)

private val SunsetDark = darkColorScheme(
    primary = Color(0xFFFFB596),
    onPrimary = Color(0xFF5A1D00),
    primaryContainer = Color(0xFF7D2E06),
    onPrimaryContainer = Color(0xFFFFDBCC),
    secondary = Color(0xFFE6BEAD),
    onSecondary = Color(0xFF432A1E),
    secondaryContainer = Color(0xFF5C4033),
    onSecondaryContainer = Color(0xFFFFDBCC),
    tertiary = Color(0xFFD2C78F),
    onTertiary = Color(0xFF363107),
    tertiaryContainer = Color(0xFF4E471B),
    onTertiaryContainer = Color(0xFFEEE3A9),
    surface = Color(0xFF181210),
    onSurface = Color(0xFFF0DFD8),
    surfaceVariant = Color(0xFF332823),
    onSurfaceVariant = Color(0xFFD7C2BA),
)

fun themeSwatchColor(theme: AppTheme): Color = when (theme) {
    AppTheme.OCEAN -> Color(0xFF0C4A9E)
    AppTheme.EMERALD -> Color(0xFF00875F)
    AppTheme.MIDNIGHT_OLED -> Color(0xFF00B8E6)
    AppTheme.SUNSET -> Color(0xFFD15B26)
}

fun resolveColorScheme(theme: AppTheme, darkTheme: Boolean): ColorScheme = when (theme) {
    AppTheme.OCEAN -> if (darkTheme) OceanDark else OceanLight
    AppTheme.EMERALD -> if (darkTheme) EmeraldDark else EmeraldLight
    AppTheme.MIDNIGHT_OLED -> if (darkTheme) MidnightOledDark else MidnightOledLight
    AppTheme.SUNSET -> if (darkTheme) SunsetDark else SunsetLight
}

@Composable
fun BluewinkTheme(
    appTheme: AppTheme = AppTheme.OCEAN,
    darkMode: DarkModePreference = DarkModePreference.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (darkMode) {
        DarkModePreference.SYSTEM -> isSystemInDarkTheme()
        DarkModePreference.LIGHT -> false
        DarkModePreference.DARK -> true
    }

    MaterialTheme(
        colorScheme = resolveColorScheme(appTheme, isDark),
        content = content,
    )
}
