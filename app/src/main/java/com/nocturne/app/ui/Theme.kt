package com.nocturne.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object NocturneColors {
    // Deep tonal palette (Pixel/Material You feel): layered green-black
    // surfaces with real depth, restrained premium accent — no neon, no AI glow.
    val Black = Color(0xFF040605)
    val NearBlack = Color(0xFF0A0E0B)
    val Surface = Color(0xFF111613)
    val SurfaceHigh = Color(0xFF1A211C)
    val SurfaceHighest = Color(0xFF232B25)
    val TextPrimary = Color(0xFFE6ECE6)
    val TextSecondary = Color(0xFFA9B5AA)
    val TextTertiary = Color(0xFF758277)

    // Distinct hues only — no two near-identical greens.
    val accents: Map<String, Color> = mapOf(
        "emerald" to Color(0xFF3ECF8E),
        "ocean" to Color(0xFF4FA8E0),
        "cyan" to Color(0xFF35C4C9),
        "violet" to Color(0xFF9A7FE0),
        "rose" to Color(0xFFE06A9A),
        "crimson" to Color(0xFFE05252),
        "orange" to Color(0xFFF08A3C),
        "gold" to Color(0xFFE0B84F)
    )

    fun accent(name: String): Color {
        if (name.startsWith("custom:#")) {
            return try {
                Color(android.graphics.Color.parseColor(name.removePrefix("custom:")))
            } catch (e: Exception) {
                accents.getValue("emerald")
            }
        }
        return accents[name] ?: when (name) {
        "mint" -> accents.getValue("emerald")
        "coral" -> accents.getValue("orange")
        "blue" -> accents.getValue("ocean")
        "pink" -> accents.getValue("rose")
        else -> accents.getValue("emerald")
        }
    }
}

val LocalAccent = staticCompositionLocalOf { NocturneColors.accent("emerald") }
val LocalLyricsFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

/** Bundled music-player fonts plus the user's custom font file. */
fun fontFamilyFor(name: String, context: android.content.Context): FontFamily =
    when (name) {
        "poppins" -> FontFamily(
            Font(com.nocturne.app.R.font.poppins_regular, FontWeight.Normal),
            Font(com.nocturne.app.R.font.poppins_semibold, FontWeight.SemiBold),
            Font(com.nocturne.app.R.font.poppins_bold, FontWeight.Bold)
        )
        "inter" -> FontFamily(Font(com.nocturne.app.R.font.inter))
        "montserrat" -> FontFamily(Font(com.nocturne.app.R.font.montserrat))
        "nunito" -> FontFamily(Font(com.nocturne.app.R.font.nunito))
        "quicksand" -> FontFamily(Font(com.nocturne.app.R.font.quicksand))
        "raleway" -> FontFamily(Font(com.nocturne.app.R.font.raleway))
        "playfair" -> FontFamily(Font(com.nocturne.app.R.font.playfair))
        "lora" -> FontFamily(Font(com.nocturne.app.R.font.lora))
        "outfit" -> FontFamily(Font(com.nocturne.app.R.font.outfit))
        "manrope" -> FontFamily(Font(com.nocturne.app.R.font.manrope))
        "dmsans" -> FontFamily(Font(com.nocturne.app.R.font.dmsans))
        "custom" -> try {
            val file = java.io.File(context.filesDir, "fonts/custom-font")
            if (file.exists() && file.length() > 0) FontFamily(Font(file))
            else FontFamily.Default
        } catch (e: Exception) {
            FontFamily.Default
        }
        else -> FontFamily.Default
    }

private fun nocturneTypography(family: FontFamily) = Typography(
    displaySmall = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Bold,
        fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Bold,
        fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = family, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = family, fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp, lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Normal,
        fontSize = 16.sp, lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = family, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 16.sp
    )
)

@Composable
fun NocturneTheme(
    accentName: String,
    fontName: String = "default",
    lyricsFontName: String = "default",
    content: @Composable () -> Unit
) {
    val accent = NocturneColors.accent(accentName)
    val context = LocalContext.current
    val family = remember(fontName) { fontFamilyFor(fontName, context) }
    val lyricsFamily = remember(lyricsFontName, family) {
        if (lyricsFontName == "default") family
        else fontFamilyFor(lyricsFontName, context)
    }
    val typography = remember(family) { nocturneTypography(family) }
    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = Color(0xFF04120B),
        background = NocturneColors.Black,
        onBackground = NocturneColors.TextPrimary,
        surface = NocturneColors.Surface,
        onSurface = NocturneColors.TextPrimary,
        surfaceVariant = NocturneColors.SurfaceHigh,
        onSurfaceVariant = NocturneColors.TextSecondary,
        surfaceContainerLow = NocturneColors.NearBlack,
        surfaceContainer = NocturneColors.Surface,
        surfaceContainerHigh = NocturneColors.SurfaceHigh,
        surfaceContainerHighest = NocturneColors.SurfaceHighest,
        outline = Color.White.copy(alpha = 0.12f),
        outlineVariant = Color.White.copy(alpha = 0.07f)
    )
    CompositionLocalProvider(LocalAccent provides accent, LocalLyricsFont provides lyricsFamily) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
