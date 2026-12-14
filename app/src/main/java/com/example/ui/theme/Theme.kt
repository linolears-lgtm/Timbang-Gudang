package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class IndustrialPalette(
    val emerald: Color = EmeraldPrimary,
    val emeraldBright: Color = EmeraldBright,
    val emeraldContainer: Color = EmeraldContainer,
    val amber: Color = AmberSecondary,
    val amberBright: Color = AmberBright,
    val amberContainer: Color = AmberContainer,
    val teal: Color = TealTertiary,
    val tealBright: Color = TealBright,
    val tealContainer: Color = TealContainer,
    val coral: Color = CoralDanger,
    val coralBright: Color = CoralBright,
    val coralContainer: Color = CoralContainer,
    val border: Color = SlateBorder,
    val borderStrong: Color = SlateBorderStrong,
    val surfaceLow: Color = SlateSurface,
    val surfaceMid: Color = SlateSurfaceElevated,
    val surfaceHigh: Color = SlateSurfaceHighest,
    val textMuted: Color = TextMuted
)

val LocalIndustrialPalette = staticCompositionLocalOf { IndustrialPalette() }

private val FieldDarkIndustrialScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmerald,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldBright,
    secondary = AmberSecondary,
    onSecondary = OnAmber,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = AmberBright,
    tertiary = TealTertiary,
    onTertiary = OnTeal,
    tertiaryContainer = TealContainer,
    onTertiaryContainer = TealBright,
    error = CoralDanger,
    onError = OnCoral,
    errorContainer = CoralContainer,
    onErrorContainer = CoralBright,
    background = SlateBg,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = SlateBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceElevated,
    surfaceContainerHigh = SlateSurfaceHighest,
    surfaceContainerHighest = Color(0xFF2E3B4E),
    outline = SlateBorder,
    outlineVariant = SlateBorderStrong
)

val IndustrialShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun TimbangGudangTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalIndustrialPalette provides IndustrialPalette()) {
        MaterialTheme(
            colorScheme = FieldDarkIndustrialScheme,
            typography = Typography,
            shapes = IndustrialShapes,
            content = content
        )
    }
}
