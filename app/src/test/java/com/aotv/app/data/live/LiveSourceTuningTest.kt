package com.aotv.app.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * OwnTV 3/4 (lote v1.54.0) — ajustes POR FONTE: headers (User-Agent/
 * Referer) que só preenchem o que a lista não mandou, prazo "Desistir
 * após" e correção do relógio do catch-up. Funções puras (sem Android).
 */
class LiveSourceTuningTest {

    // ── headersFor ────────────────────────────────────────────────────────

    @Test
    fun headersDaFontePreenchemOQueOCanalNaoTrouxe() {
        val h = LiveSourceTuning.headersFor(emptyMap(), "VLC/3.0", "http://servidor.tv")
        assertEquals("VLC/3.0", h["User-Agent"])
        assertEquals("http://servidor.tv", h["Referer"])
    }

    @Test
    fun headerQueAListaMandaVenceOAjusteDaFonte() {
        val h = LiveSourceTuning.headersFor(
            mapOf("User-Agent" to "ListaUA/1.0"),
            "FonteUA/2.0", "http://servidor.tv",
        )
        assertEquals("ListaUA/1.0", h["User-Agent"]) // o do canal vence
        assertEquals("http://servidor.tv", h["Referer"])
    }

    @Test
    fun ajusteVazioNaoSujahHeadersEValoresVaziosDoCanalSaoDescartados() {
        val h = LiveSourceTuning.headersFor(mapOf("Referer" to ""), "", "")
        assertEquals(emptyMap<String, String>(), h)
    }

    @Test
    fun canalComRefererMasSemUserAgentRecebeSoOUserAgentDaFonte() {
        val h = LiveSourceTuning.headersFor(mapOf("Referer" to "http://lista.tv"), "FonteUA/2.0", "")
        assertEquals("FonteUA/2.0", h["User-Agent"])
        assertEquals("http://lista.tv", h["Referer"])
    }

    // ── tuneTimeoutMs ─────────────────────────────────────────────────────

    @Test
    fun desistirAposZeroUsaOPadraoDoApp() {
        assertNull(LiveSourceTuning.tuneTimeoutMs(0))
        assertNull(LiveSourceTuning.tuneTimeoutMs(-5))
    }

    @Test
    fun desistirAposEmSegundosViraMilissegundos() {
        assertEquals(25_000L, LiveSourceTuning.tuneTimeoutMs(25))
        assertEquals(1_000L, LiveSourceTuning.tuneTimeoutMs(1))
    }

    // ── catchupShifted ────────────────────────────────────────────────────

    @Test
    fun correcaoZeroNaoMudaNada() {
        assertEquals(1_700_000_000L to 1_700_003_600L, LiveSourceTuning.catchupShifted(1_700_000_000L, 1_700_003_600L, 0))
    }

    @Test
    fun correcaoDeslocaInicioEFimJuntosEDuracaoFicaIgual() {
        val (s, e) = LiveSourceTuning.catchupShifted(1_700_000_000L, 1_700_003_600L, 5)
        assertEquals(1_700_000_300L, s)
        assertEquals(1_700_003_900L, e)
        assertEquals(3_600L, e - s)
        val (sn, en) = LiveSourceTuning.catchupShifted(1_700_000_000L, 1_700_003_600L, -10)
        assertEquals(1_699_999_400L, sn)
        assertEquals(1_700_003_000L, en)
        assertEquals(3_600L, en - sn)
    }
}
