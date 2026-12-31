package com.gvigniter.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.gvigniter.app.model.ConnectionStage
import com.gvigniter.app.model.ThemePreset

@Immutable
data class IgniterPalette(
    val isLight: Boolean,
    val canvasTop: Color,
    val canvasBottom: Color,
    val cardGlass: Color,
    val cardGlassSelected: Color,
    val cardInnerGlow: Color,
    val borderHighlightTop: Color,
    val borderHighlightBottom: Color,
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val onPrimaryAccent: Color,
    val emeraldConnected: Color,
    val glacierCyan: Color,
    val amberIgniting: Color,
    val coralError: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val sheetSurface: Color,
    val sheetScrim: Color,
    val terminalSurface: Color,
    val terminalBarSurface: Color,
    val trackBg: Color,
    val subtleOutline: Color
)

val LocalIgniterPalette = staticCompositionLocalOf {
    IgniterPalette(
        isLight = false,
        canvasTop = Color(0xFF06080C),
        canvasBottom = Color(0xFF0C1118),
        cardGlass = Color(0xB8111823),
        cardGlassSelected = Color(0xCC152232),
        cardInnerGlow = Color(0x12FFFFFF),
        borderHighlightTop = Color(0x24FFFFFF),    // rgba(255,255,255,0.14)
        borderHighlightBottom = Color(0x08FFFFFF), // rgba(255,255,255,0.03)
        primaryAccent = Color(0xFF38BDF8),
        secondaryAccent = Color(0xFF94A3B8),
        onPrimaryAccent = Color(0xFF05080D),
        emeraldConnected = Color(0xFF10B981),
        glacierCyan = Color(0xFF2DD4BF),
        amberIgniting = Color(0xFFF59E0B),
        coralError = Color(0xFFFB7185),
        textPrimary = Color(0xFFF1F5F9),
        textSecondary = Color(0xFF94A3B8),
        textMuted = Color(0xFF64748B),
        sheetSurface = Color(0xFF0B1018),
        sheetScrim = Color(0xBF000000),
        terminalSurface = Color(0xFF04060A),
        terminalBarSurface = Color(0xD90A0E15),
        trackBg = Color(0x1FFFFFFF),
        subtleOutline = Color(0x1FFFFFFF)
    )
}

val TabularMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum"
)

val TabularSansStyle = TextStyle(
    fontFeatureSettings = "tnum",
    letterSpacing = 0.2.sp
)

@Composable
fun resolveAmbientGlowColor(stage: ConnectionStage, palette: IgniterPalette): Color {
    val alphaScale = if (palette.isLight) 0.72f else 1.0f
    val target = when (stage) {
        ConnectionStage.IDLE -> palette.primaryAccent.copy(alpha = 0.20f * alphaScale)
        ConnectionStage.PROBING_PREHOP, ConnectionStage.DISCONNECTING_GV -> palette.amberIgniting.copy(alpha = 0.28f * alphaScale)
        ConnectionStage.WAKING_GV -> Color(0xFF0EA5E9).copy(alpha = 0.30f * alphaScale)
        ConnectionStage.GV_CONNECTED -> palette.emeraldConnected.copy(alpha = 0.28f * alphaScale)
        ConnectionStage.DIRECT_CONNECTED -> palette.glacierCyan.copy(alpha = 0.26f * alphaScale)
        ConnectionStage.ERROR -> palette.coralError.copy(alpha = 0.24f * alphaScale)
    }
    val animated by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 850),
        label = "ambientGlow"
    )
    return animated
}

@Composable
fun GVIgniterTheme(
    themePreset: ThemePreset,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val useLight = when (themePreset) {
        ThemePreset.PORCELAIN_FROST -> true
        ThemePreset.MATERIAL_YOU -> !systemDark
        ThemePreset.OBSIDIAN_TITANIUM, ThemePreset.NOIR_GOLD -> false
    }

    val dynamicScheme = if (themePreset == ThemePreset.MATERIAL_YOU && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (useLight) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
    } else null

    val palette = when (themePreset) {
        ThemePreset.OBSIDIAN_TITANIUM -> IgniterPalette(
            isLight = false,
            canvasTop = Color(0xFF06080C),
            canvasBottom = Color(0xFF0C1118),
            cardGlass = Color(0xBA101722),
            cardGlassSelected = Color(0xD4142234),
            cardInnerGlow = Color(0x12CBE5FF),
            borderHighlightTop = Color(0x24FFFFFF),
            borderHighlightBottom = Color(0x08FFFFFF),
            primaryAccent = Color(0xFF38BDF8),
            secondaryAccent = Color(0xFF7DD3FC),
            onPrimaryAccent = Color(0xFF05080D),
            emeraldConnected = Color(0xFF10B981),
            glacierCyan = Color(0xFF2DD4BF),
            amberIgniting = Color(0xFFF59E0B),
            coralError = Color(0xFFFB7185),
            textPrimary = Color(0xFFF3F6FA),
            textSecondary = Color(0xFF9FB0C5),
            textMuted = Color(0xFF607086),
            sheetSurface = Color(0xFF0B1018),
            sheetScrim = Color(0xBF000000),
            terminalSurface = Color(0xFF04060A),
            terminalBarSurface = Color(0xD90A0E15),
            trackBg = Color(0x1FFFFFFF),
            subtleOutline = Color(0x1FFFFFFF)
        )

        ThemePreset.PORCELAIN_FROST -> IgniterPalette(
            isLight = true,
            canvasTop = Color(0xFFF4F7FC),
            canvasBottom = Color(0xFFE7EEF8),
            cardGlass = Color(0xE8FFFFFF),
            cardGlassSelected = Color(0xF5F0F7FF),
            cardInnerGlow = Color(0xFFFFFFFF),
            borderHighlightTop = Color(0x220F172A),
            borderHighlightBottom = Color(0x0D0F172A),
            primaryAccent = Color(0xFF0284C7),
            secondaryAccent = Color(0xFF0EA5E9),
            onPrimaryAccent = Color(0xFFFFFFFF),
            emeraldConnected = Color(0xFF059669),
            glacierCyan = Color(0xFF0D9488),
            amberIgniting = Color(0xFFD97706),
            coralError = Color(0xFFE11D48),
            textPrimary = Color(0xFF0F172A),
            textSecondary = Color(0xFF475569),
            textMuted = Color(0xFF64748B),
            sheetSurface = Color(0xFFF8FAFD),
            sheetScrim = Color(0x660F172A),
            terminalSurface = Color(0xFFEEF3F9),
            terminalBarSurface = Color(0xEEFFFFFF),
            trackBg = Color(0x1A0F172A),
            subtleOutline = Color(0x1C0F172A)
        )

        ThemePreset.NOIR_GOLD -> IgniterPalette(
            isLight = false,
            canvasTop = Color(0xFF060607),
            canvasBottom = Color(0xFF110F0C),
            cardGlass = Color(0xBF171410),
            cardGlassSelected = Color(0xD9241E14),
            cardInnerGlow = Color(0x14F5D78E),
            borderHighlightTop = Color(0x29FFE7B3),
            borderHighlightBottom = Color(0x0AFFFFFF),
            primaryAccent = Color(0xFFE5C158),
            secondaryAccent = Color(0xFFF7DF9C),
            onPrimaryAccent = Color(0xFF060607),
            emeraldConnected = Color(0xFF34D399),
            glacierCyan = Color(0xFFE5C158),
            amberIgniting = Color(0xFFF59E0B),
            coralError = Color(0xFFFB7185),
            textPrimary = Color(0xFFFAF6EE),
            textSecondary = Color(0xFFC2B69F),
            textMuted = Color(0xFF7D725F),
            sheetSurface = Color(0xFF100E0B),
            sheetScrim = Color(0xBF000000),
            terminalSurface = Color(0xFF070605),
            terminalBarSurface = Color(0xD912100C),
            trackBg = Color(0x1FFFFFFF),
            subtleOutline = Color(0x22FFE7B3)
        )

        ThemePreset.MATERIAL_YOU -> {
            if (useLight) {
                val dynPrimary = dynamicScheme?.primary ?: Color(0xFF0284C7)
                val dynTertiary = dynamicScheme?.tertiary ?: Color(0xFF059669)
                val dynBg = dynamicScheme?.background ?: Color(0xFFF5F7FB)
                val dynSurfaceContainer = dynamicScheme?.surfaceContainerLow ?: Color(0xFFEDF2F9)
                IgniterPalette(
                    isLight = true,
                    canvasTop = dynBg,
                    canvasBottom = dynSurfaceContainer,
                    cardGlass = Color(0xEBFFFFFF),
                    cardGlassSelected = dynPrimary.copy(alpha = 0.11f),
                    cardInnerGlow = Color(0xFFFFFFFF),
                    borderHighlightTop = Color(0x200F172A),
                    borderHighlightBottom = Color(0x0C0F172A),
                    primaryAccent = dynPrimary,
                    secondaryAccent = dynTertiary,
                    onPrimaryAccent = Color(0xFFFFFFFF),
                    emeraldConnected = Color(0xFF059669),
                    glacierCyan = dynTertiary,
                    amberIgniting = Color(0xFFD97706),
                    coralError = Color(0xFFE11D48),
                    textPrimary = Color(0xFF0F172A),
                    textSecondary = Color(0xFF475569),
                    textMuted = Color(0xFF64748B),
                    sheetSurface = dynBg,
                    sheetScrim = Color(0x660F172A),
                    terminalSurface = dynSurfaceContainer,
                    terminalBarSurface = Color(0xF0FFFFFF),
                    trackBg = Color(0x1A0F172A),
                    subtleOutline = Color(0x1C0F172A)
                )
            } else {
                val dynPrimary = dynamicScheme?.primary ?: Color(0xFF7DD3FC)
                val dynTertiary = dynamicScheme?.tertiary ?: Color(0xFF34D399)
                IgniterPalette(
                    isLight = false,
                    canvasTop = Color(0xFF06080C),
                    canvasBottom = Color(0xFF0D121A),
                    cardGlass = Color(0xBD121923),
                    cardGlassSelected = dynPrimary.copy(alpha = 0.18f),
                    cardInnerGlow = dynPrimary.copy(alpha = 0.10f),
                    borderHighlightTop = Color(0x24FFFFFF),
                    borderHighlightBottom = Color(0x08FFFFFF),
                    primaryAccent = dynPrimary,
                    secondaryAccent = dynTertiary,
                    onPrimaryAccent = Color(0xFF05080D),
                    emeraldConnected = Color(0xFF10B981),
                    glacierCyan = dynTertiary,
                    amberIgniting = Color(0xFFFBBF24),
                    coralError = Color(0xFFFB7185),
                    textPrimary = Color(0xFFF3F6FA),
                    textSecondary = Color(0xFFA4B3C6),
                    textMuted = Color(0xFF69788C),
                    sheetSurface = Color(0xFF0B1018),
                    sheetScrim = Color(0xBF000000),
                    terminalSurface = Color(0xFF04060A),
                    terminalBarSurface = Color(0xD90A0E15),
                    trackBg = Color(0x1FFFFFFF),
                    subtleOutline = Color(0x1FFFFFFF)
                )
            }
        }
    }

    // Android 15–18 compliant dynamic Edge-to-Edge system bar icon brightness (zero deprecated APIs)
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? ComponentActivity
            if (activity != null) {
                if (palette.isLight) {
                    activity.enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        ),
                        navigationBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    )
                } else {
                    activity.enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    )
                }
            }
        }
    }

    val baseScheme = dynamicScheme ?: if (palette.isLight) lightColorScheme() else darkColorScheme()
    val colorScheme = baseScheme.copy(
        primary = palette.primaryAccent,
        onPrimary = palette.onPrimaryAccent,
        secondary = palette.secondaryAccent,
        background = palette.canvasTop,
        surface = palette.sheetSurface,
        surfaceContainerHigh = if (palette.isLight) Color(0xFFEAF0F7) else Color(0xFF151D29),
        onBackground = palette.textPrimary,
        onSurface = palette.textPrimary,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.subtleOutline,
        error = palette.coralError
    )

    CompositionLocalProvider(LocalIgniterPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MaterialTheme.typography.copy(
                titleLarge = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                titleMedium = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            ),
            content = content
        )
    }
}
