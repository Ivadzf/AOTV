package com.aotv.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * EPG por meta de addon (Lote v1.47.3): [epgFromMeta] deriva a programação do
 * canal a partir do próprio meta do catálogo de TV. Regra do app: nunca
 * inventar guia — só videos[] com startTime/endTime e linhas "HH:MM - Título".
 */
class AddonTvEpgTest {

    private val zone = ZoneId.of("America/Sao_Paulo")
    // 13/11/2026, 12:00 em São Paulo (UTC-3) — mesmo "hoje" dos outros testes de calendário.
    private val now = java.time.LocalDateTime.of(2026, 11, 13, 12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun meta(desc: String = "", videos: List<AddonMetaVideo> = emptyList()) =
        AddonMeta(id = "canal1", name = "Canal 1", poster = "", background = "", year = "", description = desc, rating = 0.0, videos = videos)

    private fun msHour(ms: Long): Int = java.time.Instant.ofEpochMilli(ms).atZone(zone).hour
    private fun msMinute(ms: Long): Int = java.time.Instant.ofEpochMilli(ms).atZone(zone).minute
    private fun msDay(ms: Long): Int = java.time.Instant.ofEpochMilli(ms).atZone(zone).dayOfMonth

    @Test
    fun `videos do meta viram programas do guia na ordem`() {
        val list = epgFromMeta(
            meta(videos = listOf(
                AddonMetaVideo("Tarde", 1000L, 2000L),
                AddonMetaVideo("Manhã", 500L, 1000L),
            )),
            now, zone,
        )
        assertEquals(2, list.size)
        assertEquals("Manhã", list[0].title)
        assertEquals(500L, list[0].start)
        assertEquals(2000L, list[1].stop)
    }

    @Test
    fun `video sem fim ou com janela invalida nao vira programa`() {
        val list = epgFromMeta(
            meta(videos = listOf(
                AddonMetaVideo("Sem fim", 1000L, 1000L),
                AddonMetaVideo("Invertido", 2000L, 1000L),
            )),
            now, zone,
        )
        assertTrue(list.isEmpty())
    }

    @Test
    fun `linhas HH-MM da descricao viram programas de hoje com fim no proximo`() {
        val desc = "AGORA: Jornal\nA SEGUIR: Série\n14:00 - Filme da tarde\n15h30 – Série das três\n22:00 - Último"
        val list = epgFromMeta(meta(desc = desc), now, zone)
        // "AGORA:" e "A SEGUIR:" sem hora não entram (nada de slot de 30 min inventado);
        // cada programa acaba quando o próximo começa; o último, sem hora de fim, não entra.
        assertEquals(2, list.size)
        assertEquals("Filme da tarde", list[0].title)
        assertEquals(14, msHour(list[0].start))
        assertEquals(15, msHour(list[0].stop))
        assertEquals(30, msMinute(list[0].stop))
        assertEquals("Série das três", list[1].title)
        assertEquals(15, msHour(list[1].start))
        assertEquals(22, msHour(list[1].stop))
    }

    @Test
    fun `descricao sem horario real nao gera guia`() {
        assertTrue(epgFromMeta(meta(desc = "AGORA: Jornal\nA SEGUIR: Série"), now, zone).isEmpty())
        assertTrue(epgFromMeta(meta(), now, zone).isEmpty())
    }

    @Test
    fun `videos vencem quando o meta traz os dois`() {
        val list = epgFromMeta(meta(desc = "14:00 - Filme", videos = listOf(AddonMetaVideo("Real", 10L, 20L))), now, zone)
        assertEquals(1, list.size)
        assertEquals("Real", list[0].title)
    }

    @Test
    fun `hora da descricao fica no dia de now`() {
        // Duas linhas: cada programa acaba quando o próximo começa.
        val list = epgFromMeta(meta(desc = "08:00 - Manhã\n09:00 - Jornal"), now, zone)
        assertEquals(1, list.size)
        // 08:00 do dia 13/11/2026 em São Paulo — antes do meio-dia, já passou.
        assertTrue(list[0].start < now)
        assertEquals(13, msDay(list[0].start))
    }
}
