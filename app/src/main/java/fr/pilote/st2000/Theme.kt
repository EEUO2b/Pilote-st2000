package fr.pilote.st2000

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Choix du thème : Auto suit le réglage du téléphone, Clair et Sombre sont forcés. */
enum class ThemeMode(val label: String) {
    SYSTEM("Auto"),
    LIGHT("Clair"),
    DARK("Sombre"),
}

/** Couleurs de l'instrument. Rouge = bâbord, vert = tribord dans les deux thèmes. */
@Immutable
data class Palette(
    val bg: Color,
    val panel: Color,
    /** Fond de la jauge de barre. */
    val bar: Color,
    val ink: Color,
    val inkDim: Color,
    val port: Color,
    val starboard: Color,
    val auto: Color,
    val standby: Color,
    val track: Color,
    val wind: Color,
    /** Couleur du texte sur les boutons colorés. */
    val onButton: Color,
)

val DarkPalette = Palette(
    bg = Color(0xFF0D1B26),
    panel = Color(0xFF15293A),
    bar = Color(0xFF22384B),
    ink = Color(0xFFE9EFF3),
    inkDim = Color(0xFF8FA3B3),
    port = Color(0xFFE5484D),
    starboard = Color(0xFF3DB87A),
    auto = Color(0xFF4DB8D4),
    standby = Color(0xFFF0A93B),
    track = Color(0xFFB394F0),
    wind = Color(0xFF7FB2FF),
    onButton = Color(0xFF07131C),
)

/** Teintes plus foncées que le thème sombre, pour garder le contraste du texte blanc sur les boutons en plein soleil. */
val LightPalette = Palette(
    bg = Color(0xFFEEF2F5),
    panel = Color(0xFFFFFFFF),
    bar = Color(0xFFD5DEE5),
    ink = Color(0xFF10202C),
    inkDim = Color(0xFF566773),
    port = Color(0xFFC62828),
    starboard = Color(0xFF17804F),
    auto = Color(0xFF0F7C99),
    standby = Color(0xFFA65F00),
    track = Color(0xFF6A4FC4),
    wind = Color(0xFF2F6FDB),
    onButton = Color(0xFFFFFFFF),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

/** Palette courante, à utiliser dans les composables : `pal.ink`, `pal.port`, etc. */
val pal: Palette
    @Composable
    @ReadOnlyComposable
    get() = LocalPalette.current

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Suppress("DEPRECATION")
@Composable
fun AutopilotTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val p = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) {
        darkColorScheme(
            primary = p.auto,
            background = p.bg,
            surface = p.panel,
            surfaceContainerHigh = p.panel,
            onBackground = p.ink,
            onSurface = p.ink,
        )
    } else {
        lightColorScheme(
            primary = p.auto,
            background = p.bg,
            surface = p.panel,
            surfaceContainerHigh = p.panel,
            onBackground = p.ink,
            onSurface = p.ink,
        )
    }

    // Barres système : même couleur que le fond, icônes claires ou sombres selon le thème.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            window.statusBarColor = p.bg.toArgb()
            window.navigationBarColor = p.bg.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
