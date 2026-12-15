package com.sysora.app.core.design

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sysora.app.AppContainer
import com.sysora.app.core.common.AppSettings
import com.sysora.app.core.common.ThemeMode

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

// Sysora brand palette (used when dynamic color is off): deep teal primary, signal amber accent.
private val BrandLight = lightColorScheme(
    primary = Color(0xFF00677D), onPrimary = Color.White, primaryContainer = Color(0xFFB2EBFF), onPrimaryContainer = Color(0xFF001F27),
    secondary = Color(0xFF4B6269), onSecondary = Color.White, secondaryContainer = Color(0xFFCEE7EF), onSecondaryContainer = Color(0xFF061F25),
    tertiary = Color(0xFF7D5800), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDEA8), onTertiaryContainer = Color(0xFF271900),
    background = Color(0xFFF5FAFC), surface = Color(0xFFF5FAFC), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFEFF4F7), surfaceContainer = Color(0xFFE9EFF1), surfaceContainerHigh = Color(0xFFE3E9EB), surfaceContainerHighest = Color(0xFFDEE3E6),
)
private val BrandDark = darkColorScheme(
    primary = Color(0xFF5BD5F9), onPrimary = Color(0xFF003542), primaryContainer = Color(0xFF004E5F), onPrimaryContainer = Color(0xFFB2EBFF),
    secondary = Color(0xFFB2CBD3), onSecondary = Color(0xFF1D343A), secondaryContainer = Color(0xFF344A51), onSecondaryContainer = Color(0xFFCEE7EF),
    tertiary = Color(0xFFF8BD48), onTertiary = Color(0xFF422C00), tertiaryContainer = Color(0xFF5F4100), onTertiaryContainer = Color(0xFFFFDEA8),
    background = Color(0xFF0F1416), surface = Color(0xFF0F1416), surfaceContainerLowest = Color(0xFF0A0F11),
    surfaceContainerLow = Color(0xFF171C1E), surfaceContainer = Color(0xFF1B2022), surfaceContainerHigh = Color(0xFF252B2D), surfaceContainerHighest = Color(0xFF303638),
)

private fun ColorScheme.amoled() = copy(
    background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808), surfaceContainer = Color(0xFF0E0E0E),
    surfaceContainerHigh = Color(0xFF161616), surfaceContainerHighest = Color(0xFF1E1E1E),
)

private val base = Typography()
private val SysoraTypography = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall,
    bodyLarge = base.bodyLarge, bodyMedium = base.bodyMedium, bodySmall = base.bodySmall,
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold), labelMedium = base.labelMedium, labelSmall = base.labelSmall,
)

/** Tabular figures keep live numbers from jittering as they change. */
val Numeric = TextStyle(fontFeatureSettings = "tnum", fontFamily = FontFamily.Default)

private val SysoraShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun SysoraTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    var scheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> BrandDark
        else -> BrandLight
    }
    if (dark && settings.amoled) scheme = scheme.amoled()
    androidx.compose.runtime.CompositionLocalProvider(LocalAppSettings provides settings) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = if (settings.reduceMotion) MotionScheme.standard() else MotionScheme.expressive(),
            shapes = SysoraShapes,
            typography = SysoraTypography,
            content = content,
        )
    }
}
