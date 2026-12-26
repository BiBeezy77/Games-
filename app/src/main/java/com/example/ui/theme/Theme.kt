package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ArcadeStadiumColorScheme = darkColorScheme(
    primary = PitchLime,
    onPrimary = PitchLimeDark,
    primaryContainer = ArcadeNavyHigh,
    onPrimaryContainer = PitchLime,
    secondary = FloodlightCyan,
    onSecondary = FloodlightCyanDark,
    secondaryContainer = ArcadeNavyCard,
    onSecondaryContainer = FloodlightCyan,
    tertiary = TrophyGold,
    onTertiary = TrophyGoldDark,
    background = StadiumVoid,
    onBackground = CrispWhite,
    surface = StadiumDeep,
    onSurface = CrispWhite,
    surfaceVariant = StadiumSurface,
    onSurfaceVariant = MistGray,
    surfaceContainerLowest = StadiumVoid,
    surfaceContainerLow = StadiumDeep,
    surfaceContainer = StadiumSurface,
    surfaceContainerHigh = StadiumSurfaceHigh,
    outline = StadiumBorder,
    outlineVariant = StadiumBorder.copy(alpha = 0.5f),
    error = MatchRed,
    onError = CrispWhite,
    errorContainer = MatchRedContainer,
    onErrorContainer = MatchRed
)

val PitchGuessShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun PitchGuessTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ArcadeStadiumColorScheme,
        typography = PitchGuessTypography,
        shapes = PitchGuessShapes,
        content = content
    )
}
