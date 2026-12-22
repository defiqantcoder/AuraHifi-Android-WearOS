package com.vibeplay.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplay.app.R

/**
 * AuraHiFi — Tactile Instrument palette tokens (from Stitch design system).
 */
object AuraPalette {
    val SurfaceCarbon = Color(0xFF0E0F11)
    val SurfaceElevated = Color(0xFF16181C)
    val SurfaceRecessed = Color(0xFF0A0B0D)
    val SurfaceActive = Color(0xFF1E2127)
    val OledBlack = Color(0xFF000000)

    val OnSurface = Color(0xFFECEFF4)
    val OnSurfaceVariant = Color(0xFF8C929C)
    val ControlActive = Color(0xFFECEFF4)
    val OnControlActive = Color(0xFF0E0F11)

    val Divider = Color(0xFF24272D)
    val SignalAmber = Color(0xFFE89B3C)
    val SignalAmberDim = Color(0xFF482900)
    val PhosphorMint = Color(0xFF52C49A)
    val PhosphorMintDim = Color(0xFF003827)
    val Error = Color(0xFFFF5449)

    // Anodized Silver (optional high-contrast daylight instrument surface)
    val DaylightSurface = Color(0xFFF2F3F5)
    val DaylightElevated = Color(0xFFFFFFFF)
    val DaylightRecessed = Color(0xFFE5E7EB)
    val DaylightDivider = Color(0xFFD0D4DC)
    val DaylightOnSurface = Color(0xFF121418)
    val DaylightOnVariant = Color(0xFF565C68)
    val DaylightAmber = Color(0xFFC4791B)
    val DaylightMint = Color(0xFF1E8E68)
}

enum class AuraThemeVariant {
    TACTILE_CARBON,
    TACTILE_OLED,
    TACTILE_DAYLIGHT,
}

@Immutable
data class AuraInstrumentColors(
    val surfaceCanvas: Color,
    val surfaceElevated: Color,
    val surfaceRecessed: Color,
    val surfaceActive: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val controlActive: Color,
    val onControlActive: Color,
    val divider: Color,
    val signalAmber: Color,
    val signalAmberDim: Color,
    val phosphorMint: Color,
    val phosphorMintDim: Color,
    val error: Color,
)

private val TactileCarbonInstrument = AuraInstrumentColors(
    surfaceCanvas = AuraPalette.SurfaceCarbon,
    surfaceElevated = AuraPalette.SurfaceElevated,
    surfaceRecessed = AuraPalette.SurfaceRecessed,
    surfaceActive = AuraPalette.SurfaceActive,
    onSurface = AuraPalette.OnSurface,
    onSurfaceVariant = AuraPalette.OnSurfaceVariant,
    controlActive = AuraPalette.ControlActive,
    onControlActive = AuraPalette.OnControlActive,
    divider = AuraPalette.Divider,
    signalAmber = AuraPalette.SignalAmber,
    signalAmberDim = AuraPalette.SignalAmberDim,
    phosphorMint = AuraPalette.PhosphorMint,
    phosphorMintDim = AuraPalette.PhosphorMintDim,
    error = AuraPalette.Error,
)

private val TactileOledInstrument = TactileCarbonInstrument.copy(
    surfaceCanvas = AuraPalette.OledBlack,
    surfaceRecessed = AuraPalette.OledBlack,
    surfaceElevated = Color(0xFF111317),
)

private val TactileDaylightInstrument = AuraInstrumentColors(
    surfaceCanvas = AuraPalette.DaylightSurface,
    surfaceElevated = AuraPalette.DaylightElevated,
    surfaceRecessed = AuraPalette.DaylightRecessed,
    surfaceActive = Color(0xFFDCDEE4),
    onSurface = AuraPalette.DaylightOnSurface,
    onSurfaceVariant = AuraPalette.DaylightOnVariant,
    controlActive = AuraPalette.DaylightOnSurface,
    onControlActive = AuraPalette.DaylightElevated,
    divider = AuraPalette.DaylightDivider,
    signalAmber = AuraPalette.DaylightAmber,
    signalAmberDim = Color(0xFFFBE9D0),
    phosphorMint = AuraPalette.DaylightMint,
    phosphorMintDim = Color(0xFFD4F3E7),
    error = Color(0xFFD93025),
)

val LocalAuraColors = staticCompositionLocalOf { TactileCarbonInstrument }

private val SpaceGroteskFamily = FontFamily(
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
)

private val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
)

private val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
)

/**
 * Tabular monospace telemetry text styles (JetBrains Mono with `tnum`).
 */
@Immutable
data class AuraMonoTypography(
    val monoMd: TextStyle,
    val monoSm: TextStyle,
)

val LocalAuraMono = staticCompositionLocalOf {
    AuraMonoTypography(
        monoMd = TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.2.sp,
            fontFeatureSettings = "tnum",
        ),
        monoSm = TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.4.sp,
            fontFeatureSettings = "tnum",
        ),
    )
}

private val AuraTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.15).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 1.8.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

private val AuraShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

@Composable
fun AuraHiFiTheme(
    variant: AuraThemeVariant = AuraThemeVariant.TACTILE_CARBON,
    content: @Composable () -> Unit,
) {
    val instrument = when (variant) {
        AuraThemeVariant.TACTILE_CARBON -> TactileCarbonInstrument
        AuraThemeVariant.TACTILE_OLED -> TactileOledInstrument
        AuraThemeVariant.TACTILE_DAYLIGHT -> TactileDaylightInstrument
    }

    val colorScheme = if (variant == AuraThemeVariant.TACTILE_DAYLIGHT) {
        lightColorScheme(
            primary = instrument.signalAmber,
            onPrimary = Color.White,
            secondary = instrument.phosphorMint,
            onSecondary = Color.White,
            background = instrument.surfaceCanvas,
            onBackground = instrument.onSurface,
            surface = instrument.surfaceCanvas,
            onSurface = instrument.onSurface,
            surfaceVariant = instrument.surfaceElevated,
            onSurfaceVariant = instrument.onSurfaceVariant,
            outline = instrument.divider,
            error = instrument.error,
        )
    } else {
        darkColorScheme(
            primary = instrument.signalAmber,
            onPrimary = AuraPalette.SurfaceCarbon,
            secondary = instrument.phosphorMint,
            onSecondary = AuraPalette.SurfaceCarbon,
            background = instrument.surfaceCanvas,
            onBackground = instrument.onSurface,
            surface = instrument.surfaceCanvas,
            onSurface = instrument.onSurface,
            surfaceVariant = instrument.surfaceElevated,
            onSurfaceVariant = instrument.onSurfaceVariant,
            outline = instrument.divider,
            error = instrument.error,
        )
    }

    CompositionLocalProvider(LocalAuraColors provides instrument) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AuraTypography,
            shapes = AuraShapes,
            content = content,
        )
    }
}
