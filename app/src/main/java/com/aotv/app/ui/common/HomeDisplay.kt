package com.aotv.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aotv.app.data.local.HomeDensity
import com.aotv.app.data.local.PosterSize
import com.aotv.app.ui.theme.Background

/**
 * Largura do card da fileira da Início para o tamanho escolhido (Fase B, frente
 * compacta). Mesma conta do [posterWidth] — só muda a base: Pequeno 108dp (o
 * padrão novo, estilo Nuvio), Médio 136dp (o tamanho antigo) e Grande 168dp.
 */
@Composable
fun posterWidthFor(size: PosterSize): Dp {
    val width = LocalConfiguration.current.screenWidthDp
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    return (size.widthDp * font.coerceAtMost(1.65f)).coerceAtMost((width - 32f) * .72f).dp
}

/** Espaço vertical entre as seções da Início. Compacta aperta, Confortável mantém o antigo. */
fun homeSectionSpacing(density: HomeDensity): Dp = if (density == HomeDensity.COMPACT) 12.dp else 22.dp

/** Espaço entre os cards de uma fileira. */
fun homeRowSpacing(density: HomeDensity): Dp = if (density == HomeDensity.COMPACT) 10.dp else 14.dp

/** Espaço vertical entre as linhas de um grid da Início ("Ver Tudo"). */
fun homeGridSpacing(density: HomeDensity): Dp = if (density == HomeDensity.COMPACT) 10.dp else 16.dp

/**
 * Fundo da Início tingido com a matiz do destaque (Fase B, opt-in). Sem matiz
 * (pôster sem cor ou ainda sem leitura) volta ao fundo sólido de sempre.
 * Hotfix v1.47.1 (Fix 4): presença mais forte — o meio (L 0.09) tinha quase
 * a mesma luminosidade do Background (0xFF0D0D0D, L ~0.05), então o gradiente
 * sumia e o detalhe ficava preto mesmo com a matiz lida. Mesma matiz, mesma
 * estrutura (topo → meio → Background); só mais luz e saturação.
 *
 * [shade] (Lote 19, v1.48.0) traz o brilho/croma MÉDIOS do pôster: pôster
 * escuro clareia o gradiente (não vira preto) e dessatura (a matiz de pôster
 * escuro é pouco confiável); pôster acinzentado (croma baixo) DEIXA de usar a
 * matiz — croma < 20 vai direto p/ o gradiente neutro (fix 1.48.2: 27–34% de
 * saturação na matiz 166 do Duna ainda lia como verde numa tela cheia, mesmo
 * modulado — o piso 0.18 da fórmula velha garantia saturação demais). Sem
 * [shade], o comportamento é exatamente o de antes (os valores de baixo batem
 * com os antigos).
 */
internal fun dynamicHomeBackground(hue: Int?, shade: PosterShade? = null): Brush {
    if (hue == null || hue < 0) {
        // Pôster escuro/acinzentado sem matiz confiável (ex.: Dexter): um
        // gradiente neutro levemente levantado, em vez do fundo sólido que lia
        // como preto puro. Sem leitura de brilho, fundo sólido de sempre.
        if (shade != null && shade.brightness < 40) {
            return Brush.verticalGradient(
                listOf(Color.hsl(220f, 0.10f, 0.17f), Color.hsl(220f, 0.08f, 0.12f), Background),
            )
        }
        return Brush.verticalGradient(listOf(Background, Background))
    }
    val chromaF = ((shade?.chroma ?: 100) / 35f).coerceIn(0f, 1f)
    val brightF = ((shade?.brightness ?: 100) / 45f).coerceIn(0f, 1f)
    // Opção A (fix 1.48.2): pôster ACINZENTADO (croma < 20, ex.: Duna ~15) —
    // a matiz média não é confiável, descarta e usa o gradiente neutro.
    if (shade != null && shade.chroma < 20) {
        return Brush.verticalGradient(
            listOf(Color.hsl(220f, 0.10f, 0.17f), Color.hsl(220f, 0.08f, 0.12f), Background),
        )
    }
    val darkDamp = 0.55f + 0.45f * brightF
    // Opção B (fix 1.48.2): sem o piso 0.18 — a saturação nasce do croma do
    // pôster (0.37 × chromaF × darkDamp; Duna ficaria em ~16%). Sem shade, o
    // 0.55 de sempre (presença forte da Início, hotfix v1.47.1).
    val sBase = shade?.let { 0.37f * chromaF } ?: 0.55f
    val sTop = sBase * darkDamp
    val lTop = 0.27f - 0.05f * brightF
    val top = Color.hsl(hue.toFloat(), sTop, lTop)
    val mid = Color.hsl(hue.toFloat(), sTop * 0.8f, 0.17f - 0.03f * brightF)
    return Brush.verticalGradient(listOf(top, mid, Background))
}
