package `in`.share.yourview.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val YourViewLightColorScheme = lightColorScheme(
    primary = YvPrimary,
    onPrimary = Color.White,
    primaryContainer = YvSoftAccent,
    onPrimaryContainer = YvPrimaryDark,
    secondary = YvPrimaryDark,
    onSecondary = Color.White,
    secondaryContainer = YvSoftAccent,
    onSecondaryContainer = YvPrimaryDark,
    tertiary = YvMuted,
    onTertiary = Color.White,
    background = YvBackground,
    onBackground = YvInk,
    surface = YvSurface,
    onSurface = YvInk,
    surfaceVariant = YvSurfaceVariant,
    onSurfaceVariant = YvMuted,
    outline = YvBorder,
    outlineVariant = YvBorder,
    error = YvErrorInk,
    onError = Color.White,
    errorContainer = YvErrorBg,
    onErrorContainer = YvErrorInk
)

val Share2YVShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp)
)

@Composable
fun Share2YVTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = YourViewLightColorScheme,
        typography = Share2YVTypography,
        shapes = Share2YVShapes,
        content = content
    )
}
