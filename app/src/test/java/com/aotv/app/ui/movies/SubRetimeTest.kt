package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 16 (lote v1.54.0) — 2º estágio do AutoSync: retiming AFIM da
 * legenda (escala + deslocamento) quando o atraso fixo não serve. Funções
 * puras sobre os pares casados (tempo do vídeo, tempo externo).
 */
class SubRetimeTest {

    /** Falas p/ casar: embutida no tempo do vídeo, externa com outro ritmo. */
    private fun embutida() = listOf(
        SubCue(60_000L, 62_000L, "Fala um"),
        SubCue(120_000L, 122_000L, "Fala dois"),
        SubCue(300_000L, 302_000L, "Fala três"),
        SubCue(600_000L, 602_000L, "Fala quatro"),
    )

    /** Externa com e = 1,04·v + 5.000 (transcodificação mais lenta + deslocada). */
    private fun externaAfin() = listOf(
        SubCue(Math.round(1.04 * 60_000 + 5_000), 62_000L, "Fala um"),
        SubCue(Math.round(1.04 * 120_000 + 5_000), 122_000L, "Fala dois"),
        SubCue(Math.round(1.04 * 300_000 + 5_000), 302_000L, "Fala três"),
        SubCue(Math.round(1.04 * 600_000 + 5_000), 602_000L, "Fala quatro"),
    )

    @Test
    fun `matchedSubPairs - casa pelo texto normalizado e ignora o que nao casa`() {
        val external = externaAfin() + SubCue(1L, 2L, "Fala que não existe no vídeo")
        val pairs = matchedSubPairs(embutida(), external)
        assertEquals(4, pairs.size)
        assertEquals(Math.round(1.04 * 60_000 + 5_000), pairs[0].second)
    }

    @Test
    fun `fitSubRetime - encaixa escala e deslocamento reais`() {
        val retime = fitSubRetime(matchedSubPairs(embutida(), externaAfin()))!!
        assertEquals(1.04, retime.scale, 0.005)
        assertEquals(5_000.0, retime.offsetMs.toDouble(), 200.0)
    }

    @Test
    fun `fitSubRetime - escala insana, poucos pares ou variância nula = null`() {
        // Escala 2× está fora da faixa aceitável (0,9–1,1).
        val externaRapida = embutida().map { it.copy(start = it.start * 2, end = it.end * 2) }
        assertNull(fitSubRetime(matchedSubPairs(embutida(), externaRapida)))
        // Menos de AUTOSYNC_MIN_MATCHES pares.
        assertNull(fitSubRetime(matchedSubPairs(embutida().take(2), externaAfin())))
        // Todas as falas no mesmo instante (variância ~0).
        val mesmoInstante = List(4) { SubCue(100_000L, 101_000L, "Fala $it") }
        assertNull(fitSubRetime(matchedSubPairs(mesmoInstante, externaAfin().take(4))))
    }

    @Test
    fun `retimeVenceOFixo - ritmo diferente vence, ruído e resíduo grande não`() {
        val pairs = matchedSubPairs(embutida(), externaAfin())
        val retime = fitSubRetime(pairs)!!
        // Ritmo de verdade: o fixo (mediana de 9,8 s) erra muito, o afim encaixa.
        val medianaFixa = pairs.map { (v, e) -> e - v }.sorted()[1]
        assertTrue(retimeVenceOFixo(pairs, medianaFixa, retime))
        // Relação que não é uma reta (outro arquivo): o afim encaixa mal e não vale.
        val espalhado = listOf(
            60_000L to 68_000L,
            120_000L to 130_000L,
            300_000L to 298_000L,
            600_000L to 640_000L,
        )
        val retimeEspalhado = fitSubRetime(espalhado)!!
        assertFalse(retimeVenceOFixo(espalhado, 9_000L, retimeEspalhado))
    }

    @Test
    fun `retimeVenceOFixo - afim só levemente melhor que o fixo não vence`() {
        // Desvio fixo de 3 s com uma deriva MINÚSCULA (até 150 ms no total):
        // o afim encaixa, mas melhora quase nada sobre o fixo — é ruído da
        // amostragem, não ritmo diferente (ganho absoluto < 300 ms).
        val pairs = listOf(
            60_000L to 63_000L,
            120_000L to 123_050L,
            300_000L to 303_133L,
            600_000L to 603_150L,
        )
        val retime = fitSubRetime(pairs)!!
        assertFalse(retimeVenceOFixo(pairs, 3_000L, retime))
    }

    @Test
    fun `applySubRetime - reescreve os tempos externos para o tempo do vídeo`() {
        val retime = fitSubRetime(matchedSubPairs(embutida(), externaAfin()))!!
        val retimed = applySubRetime(externaAfin(), retime)
        // Cada fala externa retemporizada cai de volta no tempo do vídeo original.
        assertEquals(60_000.0, retimed[0].start.toDouble(), 200.0)
        assertEquals(600_000.0, retimed[3].start.toDouble(), 200.0)
        // Fim nunca fica antes do começo.
        retimed.forEach { assertTrue(it.end > it.start) }
    }

    @Test
    fun `estimateSubDelay continua valendo para o caso deslocado simples`() {
        // Legenda externa só DESLOCADA (5 s): o 1º estágio resolve sem afim.
        val external = embutida().map { it.copy(start = it.start + 5_000, end = it.end + 5_000) }
        val est = estimateSubDelay(embutida(), external)!!
        assertEquals(-5.0, est.adjustmentSec, 0.11)
        val pairs = matchedSubPairs(embutida(), external)
        val retime = fitSubRetime(pairs)!!
        // E o afim NÃO vence o fixo quando o deslocamento simples já encaixa.
        assertFalse(retimeVenceOFixo(pairs, est.medianOffsetMs, retime))
    }
}
