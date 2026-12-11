package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.core.preferences.AppFontFamily
import com.example.core.preferences.AppLanguage
import com.example.core.preferences.DesignStyle
import com.example.core.preferences.DisplayScale
import com.example.core.preferences.ThemeMode
import com.example.core.preferences.UserUiPreferences

val LocalDesignStyle = staticCompositionLocalOf { DesignStyle.MODERN }
val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.AR }

private val DarkColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = OnCyanPrimary,
    primaryContainer = CyanPrimaryContainer,
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = EmeraldSecondary,
    onSecondary = Color(0xFF002116),
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = VioletTertiary,
    onTertiary = Color.White,
    tertiaryContainer = VioletContainer,
    onTertiaryContainer = Color(0xFFDDD6FE),
    background = ObsidianNavy,
    onBackground = Color(0xFFF1F5F9),
    surface = DeepSlateSurface,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = ElevatedCardDark,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = SoftBorderDark,
    error = CoralDanger,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = OceanTealLight,
    onPrimary = Color.White,
    primaryContainer = OceanTealContainerLight,
    onPrimaryContainer = Color(0xFF164E63),
    secondary = EmeraldLight,
    onSecondary = Color.White,
    secondaryContainer = EmeraldContainerLight,
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = VioletTertiary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF4C1D95),
    background = CoolAlabaster,
    onBackground = SlateInk,
    surface = PureCardLight,
    onSurface = SlateInk,
    surfaceVariant = SoftSurfaceVariantLight,
    onSurfaceVariant = SlateMuted,
    outline = Color(0xFFCBD5E1),
    error = CoralDanger,
    onError = Color.White
)

private fun shapesForStyle(style: DesignStyle): Shapes = when (style) {
    DesignStyle.BASIC -> Shapes(
        small = RoundedCornerShape(6.dp),
        medium = RoundedCornerShape(10.dp),
        large = RoundedCornerShape(14.dp),
        extraLarge = RoundedCornerShape(18.dp)
    )
    DesignStyle.GLASS -> Shapes(
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(26.dp),
        extraLarge = RoundedCornerShape(32.dp)
    )
    DesignStyle.MODERN -> Shapes(
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(22.dp),
        extraLarge = RoundedCornerShape(28.dp)
    )
}

@Composable
fun MyServicesProTheme(
    prefs: UserUiPreferences = UserUiPreferences(),
    content: @Composable () -> Unit
) {
    val isDark = when (prefs.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme
    val layoutDirection = if (prefs.language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    val typography = buildAppTypography(prefs.fontFamily, prefs.displayScale)
    val shapes = shapesForStyle(prefs.designStyle)

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalDesignStyle provides prefs.designStyle,
        LocalAppLanguage provides prefs.language
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content
        )
    }
}
