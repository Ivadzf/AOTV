package com.aotv.app.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aotv.app.R
import com.aotv.app.ui.settings.AmbientGlow
import com.aotv.app.ui.settings.FocusRingStyle
import com.aotv.app.ui.settings.UiFontChoice

// Mesma fonte local do webOS. Cada peso usa o eixo wght do arquivo variável.
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun jakarta(w: FontWeight) = Font(
    R.font.plus_jakarta_sans, w,
    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w.weight)),
)
val PlusJakartaSans = FontFamily(
    jakarta(FontWeight.Normal), jakarta(FontWeight.Medium), jakarta(FontWeight.SemiBold),
    jakarta(FontWeight.Bold), jakarta(FontWeight.ExtraBold),
)
val Inter = PlusJakartaSans
val JetBrainsSans = Inter

val DisplayFont = PlusJakartaSans

// Nomes mantidos para os componentes existentes.
val SoraFontFamily    = Inter
val ManropeFontFamily = Inter
val InterFontFamily   = Inter

// ── Lote 18 (v1.54.1) — fonte da interface (OwnTV item 30) ──────────────────
// Mesmo desenho do holder da paleta (ver Palette.kt): a MainActivity observa
// as prefs e publica aqui; o AotvTheme lê o State e recompõe a árvore com a
// fonte nova. As fontes do Google Fonts são downloadables (peso zero no APK):
// se o download falhar, o provider do androidx volta à fonte do sistema
// sozinho — e a construção cai no Plus Jakarta Sans local por segurança.

/** Provedor do Google Fonts (certs em res/values/font_certs.xml). */
private val googleFontsProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

/** Fonte variável do Google Fonts num peso (eixo wght), igual ao jakarta() acima. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun googleFont(gf: GoogleFont, w: FontWeight) = androidx.compose.ui.text.googlefonts.Font(
    gf, googleFontsProvider, w,
    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
        androidx.compose.ui.text.font.FontVariation.weight(w.weight),
    ),
)

/** FontFamily da escolha. Padrão = a fonte local de sempre; mono = a do sistema. */
fun uiFontFamily(choice: UiFontChoice): FontFamily = runCatching {
    when {
        choice === UiFontChoice.PADRAO -> PlusJakartaSans
        choice === UiFontChoice.MONO -> FontFamily.Monospace
        else -> {
            val gf = GoogleFont(choice.googleFontName ?: return@runCatching PlusJakartaSans)
            FontFamily(
                googleFont(gf, FontWeight.Normal), googleFont(gf, FontWeight.Medium),
                googleFont(gf, FontWeight.SemiBold), googleFont(gf, FontWeight.Bold),
                googleFont(gf, FontWeight.ExtraBold),
            )
        }
    }
}.getOrDefault(PlusJakartaSans)

/**
 * Fonte da interface ativa no momento. State como o da paleta: só a
 * MainActivity publica (via [setCurrentUiFont], a partir da pref do
 * PlatformPrefs); quem lê dentro de composição recompõe quando troca.
 */
val currentUiFontState = mutableStateOf(UiFontChoice.PADRAO)

/** Publica a fonte ativa. Chamado pela MainActivity. */
fun setCurrentUiFont(choice: UiFontChoice) {
    currentUiFontState.value = choice
}

// ── Lote 18 (v1.54.1) — brilho ambiente (OwnTV item 34) ─────────────────────
// Mesmo holder: a MainActivity publica o modo salvo; o AotvTheme desenha o
// brilho por cima do app (fraco de propósito — é luz ambiente, não destaque).

/** Brilho ambiente ativo no momento (lido pelo [AotvTheme]). */
val currentAmbientGlowState = mutableStateOf(AmbientGlow.OFF)

/** Publica o modo do brilho ambiente. Chamado pela MainActivity. */
fun setCurrentAmbientGlow(glow: AmbientGlow) {
    currentAmbientGlowState.value = glow
}

// ── Lote 18 (v1.54.1) — anel de foco do D-pad (OwnTV item 33) ───────────────
// Mesmo holder: a MainActivity publica cor + espessura salvos; o
// liveControlFocus (LivePlayerScreen) lê aqui dentro do composed — reagindo
// à troca na hora, sem construir prefs dentro do modificador.

/** Anel de foco ativo: hex ("vazio" = a cor do tema) e espessura em dp. */
data class FocusRingPref(val hex: String = "", val dp: Int = com.aotv.app.ui.settings.FocusRingStyle.DEFAULT_DP)

/** Anel de foco ativo no momento (lido pelo liveControlFocus). */
val currentFocusRingState = mutableStateOf(FocusRingPref())

/** Publica o anel de foco. Chamado pela MainActivity. */
fun setCurrentFocusRing(hex: String, dp: Int) {
    currentFocusRingState.value = FocusRingPref(
        hex,
        com.aotv.app.ui.settings.FocusRingStyle.clampThickness(dp),
    )
}

private fun aotvColorScheme(palette: AotvPalette) =
    if (palette.isLight) lightColorScheme(
        primary            = palette.accent,
        onPrimary          = palette.onAccent,
        primaryContainer   = palette.accentSoft,
        onPrimaryContainer = palette.textPrimary,
        secondary          = palette.accentDark,
        onSecondary        = palette.onAccent,
        background         = palette.background,
        onBackground       = palette.textPrimary,
        surface            = palette.backgroundCard,
        onSurface          = palette.textPrimary,
        surfaceVariant     = palette.backgroundCard2,
        surfaceContainerHighest = palette.surface2,
        surfaceContainerHigh = palette.backgroundCard2,
        surfaceContainer   = palette.backgroundCard,
        onSurfaceVariant   = palette.textSecondary,
        error              = palette.danger,
        onError            = Color.White,
        outline            = palette.border,
        outlineVariant     = palette.borderSubtle,
    ) else darkColorScheme(
        primary            = palette.accent,
        onPrimary          = palette.onAccent,
        primaryContainer   = palette.accentSoft,
        onPrimaryContainer = palette.textPrimary,
        secondary          = palette.accentDark,
        onSecondary        = palette.onAccent,
        background         = palette.background,
        onBackground       = palette.textPrimary,
        surface            = palette.backgroundCard,
        onSurface          = palette.textPrimary,
        surfaceVariant     = palette.backgroundCard2,
        surfaceContainerHighest = palette.surface2,
        surfaceContainerHigh = palette.backgroundCard2,
        surfaceContainer   = palette.backgroundCard,
        onSurfaceVariant   = palette.textSecondary,
        error              = palette.danger,
        onError            = Color.White,
        outline            = palette.border,
        outlineVariant     = palette.borderSubtle,
    )

// Títulos em ExtraBold com letra mais junta, como no webOS. Vira função da
// FontFamily no Lote 18 (item 30): o AotvTheme chama com a fonte escolhida;
// com a Padrão o resultado é idêntico ao val de sempre.
private fun aotvTypography(font: FontFamily) = Typography(
    displayLarge   = TextStyle(fontFamily = font, fontWeight = FontWeight.ExtraBold,     fontSize = 38.sp, lineHeight = 42.sp, letterSpacing = (-1.2).sp),
    displayMedium  = TextStyle(fontFamily = font, fontWeight = FontWeight.ExtraBold,     fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.8).sp),
    displaySmall   = TextStyle(fontFamily = font, fontWeight = FontWeight.ExtraBold,     fontSize = 28.sp, lineHeight = 32.sp, letterSpacing = (-0.6).sp),
    headlineLarge  = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.5).sp),
    headlineSmall  = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.4).sp),
    titleLarge     = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium    = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp),
    titleSmall     = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    bodyLarge      = TextStyle(fontFamily = font, fontWeight = FontWeight.Normal,   fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium     = TextStyle(fontFamily = font, fontWeight = FontWeight.Normal,   fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall      = TextStyle(fontFamily = font, fontWeight = FontWeight.Normal,   fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge     = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium    = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 0.8.sp),
    labelSmall     = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.8.sp),
)

// Raios do webOS. Etiqueta 6, pôster e cartão 14, resumo e diálogo 20.
private val AotvShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small      = RoundedCornerShape(10.dp),
    medium     = RoundedCornerShape(14.dp),
    large      = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Brilho ambiente por cima do app (fraco de propósito: ambiente, não destaque). */
@Composable
private fun AmbientGlowOverlay(mode: AmbientGlow, accent: Color) {
    val alpha = if (mode == AmbientGlow.PULSE) {
        // A "respiração" do OwnTV: 0→1→0 em 4 s por ciclo.
        val t = rememberInfiniteTransition(label = "ambientGlow")
        val p by t.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(AmbientGlow.PULSE_MS, easing = LinearEasing)),
            label = "ambientGlowPulse",
        )
        1f - kotlin.math.abs(p * 2f - 1f)
    } else 1f
    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = AmbientGlow.GLOW_ALPHA * alpha), Color.Transparent),
                ),
            ),
    )
}

@Composable
fun AotvTheme(content: @Composable () -> Unit) {
    // A paleta vem do holder (publicado pela MainActivity a partir do
    // PlatformPrefs): ler aqui assina o State e recompõe a árvore inteira
    // quando o tema troca. As cores dos vals de Color.kt leem o mesmo holder.
    val palette = currentPaletteState.value
    val scheme = remember(palette) { aotvColorScheme(palette) }
    // Fonte da interface (Lote 18, item 30): mesmo desenho do holder da paleta.
    // remember por escolha: a família (e o download) só é montada uma vez.
    val fontChoice = currentUiFontState.value
    val uiFont = remember(fontChoice) { uiFontFamily(fontChoice) }
    val typography = remember(uiFont) { aotvTypography(uiFont) }
    // Brilho ambiente (Lote 18, item 34): overlay por cima do app, lendo o
    // holder publicado pela MainActivity.
    val glow = currentAmbientGlowState.value
    MaterialTheme(
        colorScheme = scheme,
        typography  = typography,
        shapes      = AotvShapes,
    ) {
        if (glow == AmbientGlow.OFF) {
            content()
        } else {
            Box(Modifier.fillMaxSize()) {
                content()
                AmbientGlowOverlay(glow, palette.accent)
            }
        }
    }
}
