package com.aotv.app.data.recordings

import com.aotv.app.ui.movies.CalendarEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes do texto dos lembretes com antecedência configurável (OwnTV item 15,
 * lote v1.54.0 — a antecedência era fixa em 1 min, [RecordingReminders.REMINDER_MS]).
 * Tudo PURO: os textos não tocam Context — o modo e o intent ficam com quem chama.
 */
class RecordingRemindersTextTest {

    private fun episodio(atMs: Long) = CalendarEntry(
        tmdbId = 1, title = "Serie Teste", posterUrl = "",
        season = 2, episode = 5, airDate = "2026-01-01", atMs = atMs, isLastAired = false,
    )

    private fun jogo(startMs: Long) = com.aotv.app.data.sports.SportsGame(
        channelId = "ch1", channelName = "Canal Esp", channelUrl = "",
        title = "Time A x Time B", startMs = startMs, stopMs = startMs + 6_000_000,
    )

    private fun manual(startMs: Long) = ManualReminder(
        id = "rem1", channelId = "ch1", channelName = "Canal Esp",
        programTitle = "Programa do Guia", startMs = startMs, stopMs = startMs + 3_600_000,
    )

    // ---------- lead do episódio ----------

    @Test
    fun `lead de 5 min diz em 5 minutos e avisa antes de 5 min`() {
        val start = 100_000L
        val now = start - 5 * 60_000L // exatamente na borda da janela
        val text = RecordingReminders.reminderTextForEpisode(episodio(start), hideSpoilers = false, now = now, leadMs = 5 * 60_000L)
        assertTrue(text!!.contains("começa em 5 minutos"))
    }

    @Test
    fun `fora da janela do lead não avisa (antes nem depois)`() {
        val start = 100_000L
        val lead = 5 * 60_000L
        assertNull(RecordingReminders.reminderTextForEpisode(episodio(start), false, start - lead - 1, lead))
        assertNull(RecordingReminders.reminderTextForEpisode(episodio(start), false, start + lead + 1, lead))
    }

    @Test
    fun `atrasado pelo Doze diz começou agora`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForEpisode(episodio(start), false, start + 30_000L, 60_000L)
        assertTrue(text!!.contains("começou agora"))
    }

    @Test
    fun `lead de 1 min (padrão) mantém o comportamento antigo — no SINGULAR`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForEpisode(episodio(start), false, start - 60_000L, RecordingReminders.REMINDER_MS)
        assertTrue(text!!.contains("começa em 1 minuto"))
        assertTrue(!text!!.contains("1 minutos"))
    }

    @Test
    fun `spoiler escondido não mostra T E`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForEpisode(episodio(start), hideSpoilers = true, now = start - 60_000L, leadMs = 60_000L)
        assertTrue(text!!.contains("Um episódio de Serie Teste"))
        assertTrue(!text.contains("T2 E5"))
    }

    // ---------- lead do jogo ----------

    @Test
    fun `jogo com lead de 15 min diz em quantos minutos começa`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForGame(jogo(start), now = start - 15 * 60_000L, leadMs = 15 * 60_000L)
        assertTrue(text!!.contains("começa em 15 minutos"))
        assertTrue(text.contains("Time A x Time B"))
    }

    @Test
    fun `minutosTexto singulariza o 1`() {
        assertEquals("1 minuto", RecordingReminders.minutosTexto(1))
        assertEquals("2 minutos", RecordingReminders.minutosTexto(2))
        assertEquals("15 minutos", RecordingReminders.minutosTexto(15))
    }

    // ---------- lembrete manual e modo ----------

    @Test
    fun `lembrete manual respeita o lead e nomeia o programa`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForManual(manual(start), now = start - 10 * 60_000L, leadMs = 10 * 60_000L)
        assertTrue(text!!.contains("Programa do Guia começa em 10 minutos"))
        assertTrue(text.contains("(Canal Esp)"))
    }

    @Test
    fun `modo só avisar não promete abrir o canal`() {
        val start = 100_000L
        val text = RecordingReminders.reminderTextForManual(manual(start), now = start - 60_000L, leadMs = 60_000L, modo = "notify")
        assertTrue(text!!.contains("Programa do Guia"))
        assertTrue(!text.contains("toque"))
    }

    @Test
    fun `modo mudar e perguntar dizem que o toque abre o canal`() {
        val start = 100_000L
        val mudar = RecordingReminders.reminderTextForManual(manual(start), now = start - 60_000L, leadMs = 60_000L, modo = "switch")
        assertTrue(mudar!!.contains("toque para mudar p/ o canal"))
        val perguntar = RecordingReminders.reminderTextForManual(manual(start), now = start - 60_000L, leadMs = 60_000L, modo = "ask")
        assertTrue(perguntar!!.contains("toque para abrir o canal"))
    }

    @Test
    fun `fora da janela o lembrete manual não avisa`() {
        val start = 100_000L
        assertNull(RecordingReminders.reminderTextForManual(manual(start), now = start - 61_000L, leadMs = 60_000L))
        assertNull(RecordingReminders.reminderTextForManual(manual(start), now = start + 61_000L, leadMs = 60_000L))
    }

    // ---------- minutosAte (arredondamento p/ cima) ----------

    @Test
    fun `minutos até arredonda para cima`() {
        assertEquals(1, RecordingReminders.minutosAte(1L))
        assertEquals(1, RecordingReminders.minutosAte(59_999L))
        assertEquals(2, RecordingReminders.minutosAte(60_001L))
        assertEquals(5, RecordingReminders.minutosAte(5 * 60_000L))
    }
}
