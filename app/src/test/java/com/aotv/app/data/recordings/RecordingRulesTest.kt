package com.aotv.app.data.recordings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes das regras de série (OwnTV item 14, lote v1.54.0) — tudo PURO:
 * [RecordingRules.titleKeyFor] e [RecordingRules.combinar] não tocam disco,
 * rede nem Context. O [RecordingRules.aplicar] (Context + guia em disco) fica
 * fora — o casamento e o dedupe, que são a regra de verdade, são cobertos aqui.
 */
class RecordingRulesTest {

    private fun regra(
        channelId: String = "ch1",
        title: String = "Serie Teste",
        enabled: Boolean = true,
    ) = RecordingRule(
        id = "r1", channelId = channelId, title = title,
        titleKey = RecordingRules.titleKeyFor(title), enabled = enabled,
    )

    private fun programa(
        channelId: String = "ch1",
        title: String = "Serie Teste T2 E5",
        startMs: Long = 10_000L,
        stopMs: Long = 11_000L,
    ) = RecordingRules.ProgramaGuia(
        channelId = channelId, channelName = "Canal 1", channelUrl = "http://x/$channelId",
        channelHeaders = emptyMap(), title = title, startMs = startMs, stopMs = stopMs,
    )

    private fun agendada(
        channelId: String = "ch1",
        startMs: Long = 10_000L,
        status: String = ScheduledRecording.STATUS_SCHEDULED,
    ) = ScheduledRecording(
        id = "x", channelId = channelId, channelName = "", channelUrl = "http://x",
        programTitle = "qualquer", startMs = startMs, stopMs = startMs + 1_000, status = status,
    )

    // ---------- titleKeyFor ----------

    @Test
    fun `titleKey tira acento, pontuacao e colapsa espacos`() {
        assertEquals("serie teste t2 e5", RecordingRules.titleKeyFor("  Série  Teste — T2: E5!  "))
        assertEquals("coracao", RecordingRules.titleKeyFor("Coração"))
        assertEquals("full hd", RecordingRules.titleKeyFor("FULL-HD"))
    }

    @Test
    fun `titleKey de titulos iguais com formatacao diferente casa`() {
        assertEquals(RecordingRules.titleKeyFor("Série Teste"), RecordingRules.titleKeyFor("SERIE TESTE"))
        assertEquals(RecordingRules.titleKeyFor("Serie  Teste"), RecordingRules.titleKeyFor("serie-teste"))
    }

    // ---------- combinar ----------

    @Test
    fun `casa episodio futuro do canal com titulo contendo a serie`() {
        val matches = RecordingRules.combinar(
            regra(), listOf(programa(title = "Serie Teste T2 E5 — A Queda")),
            existentes = emptyList(), now = 5_000L,
        )
        assertEquals(1, matches.size)
        assertEquals("Serie Teste T2 E5 — A Queda", matches[0].title)
    }

    @Test
    fun `regra desligada nao casa nada`() {
        val matches = RecordingRules.combinar(
            regra(enabled = false), listOf(programa()), existentes = emptyList(), now = 5_000L,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `canal diferente nao casa`() {
        val matches = RecordingRules.combinar(
            regra(channelId = "ch1"), listOf(programa(channelId = "ch2")),
            existentes = emptyList(), now = 5_000L,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `programa passado nao casa`() {
        val matches = RecordingRules.combinar(
            regra(), listOf(programa(startMs = 4_999L)),
            existentes = emptyList(), now = 5_000L,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `titulo que nao contem a serie nao casa`() {
        val matches = RecordingRules.combinar(
            regra(), listOf(programa(title = "Jornal da Noite")),
            existentes = emptyList(), now = 5_000L,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `episodio com gravação já agendada no mesmo canal e horário não casa de novo`() {
        val matches = RecordingRules.combinar(
            regra(), listOf(programa()), listOf(agendada(channelId = "ch1", startMs = 10_000L)), now = 5_000L,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `gravação CANCELADA não ocupa o horário — o episódio volta a casar`() {
        val matches = RecordingRules.combinar(
            regra(),
            listOf(programa()),
            listOf(agendada(channelId = "ch1", startMs = 10_000L, status = ScheduledRecording.STATUS_CANCELLED)),
            now = 5_000L,
        )
        assertEquals(1, matches.size)
    }

    @Test
    fun `mesmo horário em canal diferente não conflita`() {
        val matches = RecordingRules.combinar(
            regra(channelId = "ch1"),
            listOf(programa(channelId = "ch2")),
            listOf(agendada(channelId = "ch2", startMs = 10_000L)),
            now = 5_000L,
        )
        // A regra é do canal ch1; o programa é do ch2 — nem casa (canal diferente
        // vem primeiro). O dedupe por (canal, início) não cruza canais.
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `dois episodios do mesmo canal casam os dois`() {
        val matches = RecordingRules.combinar(
            regra(),
            listOf(programa(startMs = 10_000L), programa(startMs = 20_000L, title = "Serie Teste T2 E6")),
            existentes = emptyList(), now = 5_000L,
        )
        assertEquals(2, matches.size)
    }
}
