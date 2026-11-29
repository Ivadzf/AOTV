package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Calendário de lançamentos (Lote v1.47.3): lógica pura da grade mês/semana
 * e das linhas de estreia de filme. "Hoje" = 13/11/2026 (sexta).
 */
class ReleaseCalendarTest {

    private val zone = ZoneId.of("America/Sao_Paulo")
    private val now = 1_794_528_000_000L + 12 * 3_600_000L // 2026-11-13 12:00 UTC (airDateMs do dia)

    private fun entry(day: Int, month: Int, lastAired: Boolean = false, movie: Boolean = false) =
        CalendarEntry(
            tmdbId = 1, title = "Título", posterUrl = "",
            season = if (movie) 0 else 2, episode = if (movie) 0 else 5,
            airDate = "%04d-%02d-%02d".format(2026, month, day),
            atMs = airDateMs("%04d-%02d-%02d".format(2026, month, day))!!,
            isLastAired = lastAired, isMovie = movie,
        )

    @Test
    fun `grade de novembro de 2026 comeca no domingo e tem 5 semanas`() {
        // 01/11/2026 é domingo: offset 0, 30 dias → 5 semanas (35 células).
        val weeks = monthGrid(2026, 11, emptyMap())
        assertEquals(5, weeks.size)
        assertEquals(35, weeks.sumOf { it.days.size })
        assertEquals(LocalDate.of(2026, 11, 1), weeks[0].days[0].date)
        assertTrue(weeks[0].days[0].inMonth)
        assertFalse(weeks[4].days[6].inMonth)
        assertEquals(LocalDate.of(2026, 12, 5), weeks[4].days[6].date)
    }

    @Test
    fun `grade completa os dias do mes com os lancamentos do dia`() {
        val byDay = groupEntriesByDay(listOf(entry(10, 11), entry(10, 11, lastAired = true)), zone)
        val weeks = monthGrid(2026, 11, byDay)
        val day10 = weeks.flatMap { it.days }.first { it.date == LocalDate.of(2026, 11, 10) }
        assertEquals(2, day10.entries.size)
        assertTrue(day10.hasPremiere)
    }

    @Test
    fun `semana do dia selecionado vai de domingo a sabado`() {
        // 13/11/2026 é sexta — a semana começa no domingo 08/11.
        val strip = weekStrip(LocalDate.of(2026, 11, 13), emptyMap())
        assertEquals(7, strip.size)
        assertEquals(LocalDate.of(2026, 11, 8), strip[0].date)
        assertEquals(LocalDate.of(2026, 11, 14), strip[6].date)
    }

    @Test
    fun `rotulo do mes capitalizado em pt-BR`() {
        assertEquals("Novembro de 2026", monthLabel(LocalDate.of(2026, 11, 1)))
        assertEquals("Janeiro de 2027", monthLabel(LocalDate.of(2027, 1, 1)))
    }

    @Test
    fun `estreia de filme so quando ainda vai lancar`() {
        val futura = movieEntryOf(42, "Filme", "http://p.jpg", "2027-02-10", now)
        assertTrue(futura != null && futura.isMovie)
        assertEquals(0, futura!!.season)
        assertEquals("estreia 10/02/2027", futura.describe())
        // Lançado, sem data ou data parcial ("2027") não vira linha — data nunca inventada.
        assertNull(movieEntryOf(42, "Filme", "", "2025-01-01", now))
        assertNull(movieEntryOf(42, "Filme", "", "", now))
        assertNull(movieEntryOf(42, "Filme", "", "2027", now))
    }

    @Test
    fun `linhas de serie continuam com rotulo T E`() {
        val e = entry(10, 11)
        assertFalse(e.isMovie)
        assertEquals("T2 E5 · estreia 10/11/2026", e.describe())
    }

    @Test
    fun `aviso do dia pega so lancamento de hoje com o toggle ligado`() {
        val hoje = listOf(entry(13, 11), entry(13, 11, lastAired = true), entry(14, 11), entry(13, 11, movie = true))
            .map { it.copy(tmdbId = if (it.isMovie) 7 else 1) }
        val manual = setOf("SERIES:1", "MOVIE:7", "MOVIE:999")
        val due = releasesDueToday(hoje, manual, LocalDate.of(2026, 11, 13), zone)
        // "foi ao ar", dia seguinte e título sem o toggle ficam de fora; série e filme de hoje entram.
        assertEquals(2, due.size)
        assertTrue(due.any { !it.isMovie && it.season == 2 && it.episode == 5 })
        assertTrue(due.any { it.isMovie && it.tmdbId == 7 })
    }

    @Test
    fun `chaves do aviso distinguem titulo e dia`() {
        val serie = entry(13, 11)
        val filme = entry(13, 11, movie = true).copy(tmdbId = 7)
        assertEquals("SERIES:1", manualReminderKey(serie))
        assertEquals("MOVIE:7", manualReminderKey(filme))
        assertEquals("rel:SERIES:1:2:5:2026-11-13", releaseNotifyKey(serie))
        assertEquals("rel:MOVIE:7:0:0:2026-11-13", releaseNotifyKey(filme))
        // Próximo episódio novo (data diferente) = chave diferente = avisa de novo.
        assertTrue(releaseNotifyKey(serie) != releaseNotifyKey(serie.copy(airDate = "2026-11-20")))
    }
}
