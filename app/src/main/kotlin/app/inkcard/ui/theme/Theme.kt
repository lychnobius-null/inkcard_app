package app.inkcard.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import app.inkcard.data.ThemeMode

// Extracted from the reference device's Material You dynamic color scheme (TONAL_SPOT, seed #0080FF).
private val Light = lightColorScheme(
    primary = Color(0xFF475F8B),
    onPrimary = Color(0xFFF9F8FF),
    primaryContainer = Color(0xFFB4CCFE),
    onPrimaryContainer = Color(0xFF2B446D),
    inversePrimary = Color(0xFFB4CCFE),
    secondary = Color(0xFF575F72),
    onSecondary = Color(0xFFF9F8FF),
    secondaryContainer = Color(0xFFDAE2F9),
    onSecondaryContainer = Color(0xFF495264),
    tertiary = Color(0xFF675881),
    onTertiary = Color(0xFFFEF7FF),
    tertiaryContainer = Color(0xFFE0CCFD),
    onTertiaryContainer = Color(0xFF51426A),
    background = Color(0xFFFAF9FE),
    onBackground = Color(0xFF2F323A),
    surface = Color(0xFFFAF9FE),
    onSurface = Color(0xFF2F323A),
    surfaceVariant = Color(0xFFE0E2ED),
    onSurfaceVariant = Color(0xFF5C5F68),
    surfaceTint = Color(0xFF475F8B),
    inverseSurface = Color(0xFF0D0E12),
    inverseOnSurface = Color(0xFF9C9CA2),
    error = Color(0xFFA83836),
    onError = Color(0xFFFFF7F6),
    errorContainer = Color(0xFFFA746F),
    onErrorContainer = Color(0xFF6E0A12),
    outline = Color(0xFF787A84),
    outlineVariant = Color(0xFFAFB2BC),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFAF9FE),
    surfaceDim = Color(0xFFD7DAE4),
    surfaceContainer = Color(0xFFEDEDF6),
    surfaceContainerHigh = Color(0xFFE6E8F1),
    surfaceContainerHighest = Color(0xFFE0E2ED),
    surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    primaryFixed = Color(0xFFB4CCFE),
    primaryFixedDim = Color(0xFFA7BFF0),
    onPrimaryFixed = Color(0xFF153058),
    onPrimaryFixedVariant = Color(0xFF354D77),
    secondaryFixed = Color(0xFFDAE2F9),
    secondaryFixedDim = Color(0xFFCCD4EA),
    onSecondaryFixed = Color(0xFF373F51),
    onSecondaryFixedVariant = Color(0xFF535C6E),
    tertiaryFixed = Color(0xFFE0CCFD),
    tertiaryFixedDim = Color(0xFFD1BEEE),
    onTertiaryFixed = Color(0xFF3D2F56),
    onTertiaryFixedVariant = Color(0xFF5A4B74),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB5C7ED),
    onPrimary = Color(0xFF2F4060),
    primaryContainer = Color(0xFF415373),
    onPrimaryContainer = Color(0xFFD8E3FF),
    inversePrimary = Color(0xFF4E5F81),
    secondary = Color(0xFFBEC6DC),
    onSecondary = Color(0xFF384052),
    secondaryContainer = Color(0xFF333C4D),
    onSecondaryContainer = Color(0xFFB7BFD5),
    tertiary = Color(0xFFECDCFF),
    onTertiary = Color(0xFF5A4A73),
    tertiaryContainer = Color(0xFFE0CCFD),
    onTertiaryContainer = Color(0xFF51426A),
    background = Color(0xFF0D0E12),
    onBackground = Color(0xFFE3E5EF),
    surface = Color(0xFF0D0E12),
    onSurface = Color(0xFFE3E5EF),
    surfaceVariant = Color(0xFF22262D),
    onSurfaceVariant = Color(0xFFA8ABB5),
    surfaceTint = Color(0xFFB5C7ED),
    inverseSurface = Color(0xFFFAF9FE),
    inverseOnSurface = Color(0xFF545559),
    error = Color(0xFFFA746F),
    onError = Color(0xFF490006),
    errorContainer = Color(0xFF871F21),
    onErrorContainer = Color(0xFFFF9993),
    outline = Color(0xFF72757E),
    outlineVariant = Color(0xFF454850),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF292C34),
    surfaceDim = Color(0xFF0D0E12),
    surfaceContainer = Color(0xFF171A1F),
    surfaceContainerHigh = Color(0xFF1D2026),
    surfaceContainerHighest = Color(0xFF22262D),
    surfaceContainerLow = Color(0xFF111318),
    surfaceContainerLowest = Color(0xFF000000),
    primaryFixed = Color(0xFFB4CCFE),
    primaryFixedDim = Color(0xFFA7BFF0),
    onPrimaryFixed = Color(0xFF153058),
    onPrimaryFixedVariant = Color(0xFF354D77),
    secondaryFixed = Color(0xFFDAE2F9),
    secondaryFixedDim = Color(0xFFCCD4EA),
    onSecondaryFixed = Color(0xFF373F51),
    onSecondaryFixedVariant = Color(0xFF535C6E),
    tertiaryFixed = Color(0xFFE0CCFD),
    tertiaryFixedDim = Color(0xFFD1BEEE),
    onTertiaryFixed = Color(0xFF3D2F56),
    onTertiaryFixedVariant = Color(0xFF5A4B74),
)

private const val ThemeTransitionMillis = 320

@Composable
fun InkTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    animate: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val targetScheme = remember(context, dark, dynamicColor) {
        when {
            dynamicColor && dark -> dynamicDarkColorScheme(context)
            dynamicColor -> dynamicLightColorScheme(context)
            dark -> Dark
            else -> Light
        }
    }

    // Drive every ColorScheme role from a single Animatable so all surfaces, text, chips, and dock
    // cross-fade in exact lockstep without staggered flicker.
    var settled by remember { mutableStateOf(false) }
    var fromScheme by remember { mutableStateOf(targetScheme) }
    var fromDark by remember { mutableStateOf(dark) }
    var activeTarget by remember { mutableStateOf(targetScheme) }
    var activeDark by remember { mutableStateOf(dark) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(targetScheme, animate) {
        if (!animate) {
            fromScheme = targetScheme
            activeTarget = targetScheme
            fromDark = dark
            activeDark = dark
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (!settled) {
            settled = true
            fromScheme = targetScheme
            activeTarget = targetScheme
            fromDark = dark
            activeDark = dark
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (targetScheme == activeTarget && progress.value >= 1f) return@LaunchedEffect
        val currentScheme = if (progress.value >= 1f) activeTarget else lerpColorScheme(fromScheme, activeTarget, progress.value)
        fromScheme = currentScheme
        fromDark = if (progress.value >= 0.5f) activeDark else fromDark
        activeTarget = targetScheme
        activeDark = dark
        progress.snapTo(0f)
        progress.animateTo(1f, tween(ThemeTransitionMillis, easing = FastOutSlowInEasing))
        fromScheme = targetScheme
        fromDark = dark
    }

    val p = progress.value
    val displayedScheme = if (p >= 1f) activeTarget else lerpColorScheme(fromScheme, activeTarget, p)

    val view = LocalView.current
    val lightSystemBars = if (p >= 0.5f) !activeDark else !fromDark
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = lightSystemBars
                isAppearanceLightNavigationBars = lightSystemBars
            }
            window.decorView.setBackgroundColor(displayedScheme.background.toArgb())
        }
    }

    MaterialTheme(colorScheme = displayedScheme, content = content)
}

private fun lerpColorScheme(from: ColorScheme, to: ColorScheme, fraction: Float): ColorScheme {
    val t = fraction.coerceIn(0f, 1f)
    return to.copy(
        primary = lerp(from.primary, to.primary, t),
        onPrimary = lerp(from.onPrimary, to.onPrimary, t),
        primaryContainer = lerp(from.primaryContainer, to.primaryContainer, t),
        onPrimaryContainer = lerp(from.onPrimaryContainer, to.onPrimaryContainer, t),
        inversePrimary = lerp(from.inversePrimary, to.inversePrimary, t),
        secondary = lerp(from.secondary, to.secondary, t),
        onSecondary = lerp(from.onSecondary, to.onSecondary, t),
        secondaryContainer = lerp(from.secondaryContainer, to.secondaryContainer, t),
        onSecondaryContainer = lerp(from.onSecondaryContainer, to.onSecondaryContainer, t),
        tertiary = lerp(from.tertiary, to.tertiary, t),
        onTertiary = lerp(from.onTertiary, to.onTertiary, t),
        tertiaryContainer = lerp(from.tertiaryContainer, to.tertiaryContainer, t),
        onTertiaryContainer = lerp(from.onTertiaryContainer, to.onTertiaryContainer, t),
        background = lerp(from.background, to.background, t),
        onBackground = lerp(from.onBackground, to.onBackground, t),
        surface = lerp(from.surface, to.surface, t),
        onSurface = lerp(from.onSurface, to.onSurface, t),
        surfaceVariant = lerp(from.surfaceVariant, to.surfaceVariant, t),
        onSurfaceVariant = lerp(from.onSurfaceVariant, to.onSurfaceVariant, t),
        surfaceTint = lerp(from.surfaceTint, to.surfaceTint, t),
        inverseSurface = lerp(from.inverseSurface, to.inverseSurface, t),
        inverseOnSurface = lerp(from.inverseOnSurface, to.inverseOnSurface, t),
        error = lerp(from.error, to.error, t),
        onError = lerp(from.onError, to.onError, t),
        errorContainer = lerp(from.errorContainer, to.errorContainer, t),
        onErrorContainer = lerp(from.onErrorContainer, to.onErrorContainer, t),
        outline = lerp(from.outline, to.outline, t),
        outlineVariant = lerp(from.outlineVariant, to.outlineVariant, t),
        scrim = lerp(from.scrim, to.scrim, t),
        surfaceBright = lerp(from.surfaceBright, to.surfaceBright, t),
        surfaceDim = lerp(from.surfaceDim, to.surfaceDim, t),
        surfaceContainer = lerp(from.surfaceContainer, to.surfaceContainer, t),
        surfaceContainerHigh = lerp(from.surfaceContainerHigh, to.surfaceContainerHigh, t),
        surfaceContainerHighest = lerp(from.surfaceContainerHighest, to.surfaceContainerHighest, t),
        surfaceContainerLow = lerp(from.surfaceContainerLow, to.surfaceContainerLow, t),
        surfaceContainerLowest = lerp(from.surfaceContainerLowest, to.surfaceContainerLowest, t),
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
