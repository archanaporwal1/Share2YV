package `in`.share.yourview.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

private val LocalYvColors = staticCompositionLocalOf { YvLightColors }

object YvTheme {
    val colors: YvSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalYvColors.current
}

private val YourViewLightColorScheme = lightColorScheme(
    primary = YvLightColors.primary,
    onPrimary = YvLightColors.onPrimary,
    primaryContainer = YvLightColors.softAccent,
    onPrimaryContainer = YvLightColors.primaryDark,
    secondary = YvLightColors.primaryDark,
    onSecondary = YvLightColors.onPrimary,
    secondaryContainer = YvLightColors.softAccent,
    onSecondaryContainer = YvLightColors.primaryDark,
    tertiary = YvLightColors.muted,
    onTertiary = YvLightColors.onPrimary,
    background = YvLightColors.background,
    onBackground = YvLightColors.ink,
    surface = YvLightColors.surface,
    onSurface = YvLightColors.ink,
    surfaceVariant = YvLightColors.surfaceVariant,
    onSurfaceVariant = YvLightColors.muted,
    outline = YvLightColors.border,
    outlineVariant = YvLightColors.border,
    error = YvLightColors.errorInk,
    onError = YvLightColors.onPrimary,
    errorContainer = YvLightColors.errorBg,
    onErrorContainer = YvLightColors.errorInk
)

private val YourViewDarkColorScheme = darkColorScheme(
    primary = YvDarkColors.primary,
    onPrimary = YvDarkColors.onPrimary,
    primaryContainer = YvDarkColors.softAccent,
    onPrimaryContainer = YvDarkColors.primaryDark,
    secondary = YvDarkColors.primaryDark,
    onSecondary = YvDarkColors.background,
    secondaryContainer = YvDarkColors.softAccent,
    onSecondaryContainer = YvDarkColors.primaryDark,
    tertiary = YvDarkColors.muted,
    onTertiary = YvDarkColors.background,
    background = YvDarkColors.background,
    onBackground = YvDarkColors.ink,
    surface = YvDarkColors.surface,
    onSurface = YvDarkColors.ink,
    surfaceVariant = YvDarkColors.surfaceVariant,
    onSurfaceVariant = YvDarkColors.muted,
    outline = YvDarkColors.border,
    outlineVariant = YvDarkColors.border,
    error = YvDarkColors.errorInk,
    onError = YvDarkColors.background,
    errorContainer = YvDarkColors.errorBg,
    onErrorContainer = YvDarkColors.errorInk
)

val Share2YVShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(12.dp)
)

@Composable
fun Share2YVTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val semanticColors = if (darkTheme) YvDarkColors else YvLightColors
    val colorScheme = if (darkTheme) YourViewDarkColorScheme else YourViewLightColorScheme

    CompositionLocalProvider(LocalYvColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Share2YVTypography,
            shapes = Share2YVShapes,
            content = content
        )
    }
}
