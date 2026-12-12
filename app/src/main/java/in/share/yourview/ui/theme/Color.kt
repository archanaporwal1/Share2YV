package `in`.share.yourview.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class YvSemanticColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryDark: Color,
    val softAccent: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val successBg: Color,
    val successInk: Color,
    val warningBg: Color,
    val warningInk: Color,
    val errorBg: Color,
    val errorInk: Color,
    val goldAccent: Color,
    val floatingTrayBg: Color,
    val floatingTrayInk: Color
)

val YvLightColors = YvSemanticColors(
    isDark = false,
    background = Color(0xFFF1F0EA),
    surface = Color(0xFFFAFAF6),
    surfaceVariant = Color(0xFFE9E7DF),
    primary = Color(0xFF1F6F5C),
    onPrimary = Color.White,
    primaryDark = Color(0xFF123F34),
    softAccent = Color(0xFFE3EFEB),
    ink = Color(0xFF17181B),
    muted = Color(0xFF55575E),
    border = Color(0xFFDAD8CE),
    successBg = Color(0xFFE3EFEB),
    successInk = Color(0xFF123F34),
    warningBg = Color(0xFFF6EFE0),
    warningInk = Color(0xFF7A4E0B),
    errorBg = Color(0xFFF9E6E5),
    errorInk = Color(0xFF9E2A2B),
    goldAccent = Color(0xFFC89B3C),
    floatingTrayBg = Color(0xFF17181B),
    floatingTrayInk = Color.White
)

val YvDarkColors = YvSemanticColors(
    isDark = true,
    background = Color(0xFF0C1210),
    surface = Color(0xFF141D1A),
    surfaceVariant = Color(0xFF1D2925),
    primary = Color(0xFF2FA483),
    onPrimary = Color.White,
    primaryDark = Color(0xFFAEEBD5),
    softAccent = Color(0xFF18342C),
    ink = Color(0xFFF2F4F1),
    muted = Color(0xFFA6B2AE),
    border = Color(0xFF283832),
    successBg = Color(0xFF15342B),
    successInk = Color(0xFF94E7CA),
    warningBg = Color(0xFF332613),
    warningInk = Color(0xFFF3C677),
    errorBg = Color(0xFF3B1B1D),
    errorInk = Color(0xFFF7A3A1),
    goldAccent = Color(0xFFE7C278),
    floatingTrayBg = Color(0xFF1B2823),
    floatingTrayInk = Color(0xFFF2F4F1)
)
