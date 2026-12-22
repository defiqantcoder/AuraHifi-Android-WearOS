package com.vibeplay.wear.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Typography
import com.vibeplay.wear.R

object WearAuraColors {
    val OledBlack = Color(0xFF000000)
    val SurfaceElevated = Color(0xFF16181C)
    val SurfaceActive = Color(0xFF1E2127)
    val Divider = Color(0xFF24272D)
    val OnSurface = Color(0xFFECEFF4)
    val OnSurfaceVariant = Color(0xFF8C929C)
    val SignalAmber = Color(0xFFE89B3C)
    val OnSignalAmber = Color(0xFF0E0F11)
    val PhosphorMint = Color(0xFF52C49A)
    val Error = Color(0xFFFF5449)
}

private val WearSpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
)

private val WearInter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
)

private val WearJetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
)

val WearMonoSmall = TextStyle(
    fontFamily = WearJetBrainsMono,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.4.sp,
    fontFeatureSettings = "tnum",
)

private val WearColorPalette = Colors(
    primary = WearAuraColors.SignalAmber,
    primaryVariant = WearAuraColors.SignalAmber,
    secondary = WearAuraColors.PhosphorMint,
    secondaryVariant = WearAuraColors.PhosphorMint,
    background = WearAuraColors.OledBlack,
    surface = WearAuraColors.SurfaceActive,
    error = WearAuraColors.Error,
    onPrimary = WearAuraColors.OnSignalAmber,
    onSecondary = WearAuraColors.OnSignalAmber,
    onBackground = WearAuraColors.OnSurface,
    onSurface = WearAuraColors.OnSurface,
    onSurfaceVariant = WearAuraColors.OnSurfaceVariant,
    onError = WearAuraColors.OnSignalAmber,
)

private val WearTypography = Typography(
    title2 = TextStyle(
        fontFamily = WearSpaceGrotesk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 1.6.sp,
    ),
    title3 = TextStyle(
        fontFamily = WearSpaceGrotesk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    body2 = TextStyle(
        fontFamily = WearInter,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    button = TextStyle(
        fontFamily = WearInter,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
)

@Composable
fun WearAuraTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colors = WearColorPalette,
        typography = WearTypography,
        content = content,
    )
}
