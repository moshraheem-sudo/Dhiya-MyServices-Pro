package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.preferences.AppFontFamily
import com.example.core.preferences.DisplayScale

val IbmPlexArabicFamily = FontFamily(Font(R.font.ibm_plex_sans_arabic, FontWeight.Normal))
val CairoFamily = FontFamily(Font(R.font.cairo, FontWeight.Normal))
val TajawalFamily = FontFamily(Font(R.font.tajawal, FontWeight.Normal))
val AlmaraiFamily = FontFamily(Font(R.font.almarai, FontWeight.Normal))
val AlexandriaFamily = FontFamily(Font(R.font.alexandria, FontWeight.Normal))

fun AppFontFamily.toComposeFontFamily(): FontFamily = when (this) {
    AppFontFamily.IBM_PLEX -> IbmPlexArabicFamily
    AppFontFamily.CAIRO -> CairoFamily
    AppFontFamily.TAJAWAL -> TajawalFamily
    AppFontFamily.ALMARAI -> AlmaraiFamily
    AppFontFamily.ALEXANDRIA -> AlexandriaFamily
}

fun buildAppTypography(
    fontChoice: AppFontFamily = AppFontFamily.CAIRO,
    scale: DisplayScale = DisplayScale.NORMAL
): Typography {
    val family = fontChoice.toComposeFontFamily()
    val f = scale.factor
    return Typography(
        displaySmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = (23 * f).sp,
            lineHeight = (30 * f).sp
        ),
        headlineMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = (19 * f).sp,
            lineHeight = (26 * f).sp
        ),
        headlineSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = (17 * f).sp,
            lineHeight = (23 * f).sp
        ),
        titleLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = (15.5f * f).sp,
            lineHeight = (21 * f).sp
        ),
        titleMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = (13.5f * f).sp,
            lineHeight = (19 * f).sp
        ),
        titleSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = (12 * f).sp,
            lineHeight = (17 * f).sp
        ),
        bodyLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Normal,
            fontSize = (13.5f * f).sp,
            lineHeight = (19 * f).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Normal,
            fontSize = (12 * f).sp,
            lineHeight = (17 * f).sp
        ),
        bodySmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Normal,
            fontSize = (11 * f).sp,
            lineHeight = (15 * f).sp
        ),
        labelLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = (11.5f * f).sp,
            lineHeight = (15 * f).sp
        ),
        labelMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = (10.5f * f).sp,
            lineHeight = (14 * f).sp
        ),
        labelSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = (9.5f * f).sp,
            lineHeight = (13 * f).sp
        )
    )
}
