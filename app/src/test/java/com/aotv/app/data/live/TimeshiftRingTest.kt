package com.aotv.app.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OwnTV 9 (lote v1.54.0) — anel do TIMESIFT LOCAL: aparo pelo teto de
 * bytes (o mais velho sai, nunca fica vazio), índice do instante alvo,
 * cobertura e ordem (do mais antigo ao mais novo). Função pura: os
 * [File] aqui são só metadados — o teste não cria nem lê arquivo real
 * (o [TimeshiftRing.deleteAll]/[TimeshiftRing.clear] falham silenciosos).
 */
class TimeshiftRingTest {

    /** Anel de 1.000 bytes p/ os testes de aparo. */
    private fun ring() = TimeshiftRing(maxBytes = 1_000L)

    // ── add + aparo por bytes ────────────────────────────────────────────────

    @Test
    fun `anel guarda pedacos na ordem do mais antigo ao mais novo`() {
        val r = ring()
        val c1 = File("/tmp/t/a.ts"); val c2 = File("/tmp/t/b.ts"); val c3 = File("/tmp/t/c.ts")
        r.add(c1, 0L, 10_000L, 300)
        r.add(c2, 10_000L, 20_000L, 300)
        r.add(c3, 20_000L, 30_000L, 300)
        assertEquals(listOf(c1, c2, c3), r.chunks.map { it.file })
        assertEquals(900L, r.totalBytes)
        assertEquals(0L, r.coveredFromMs)
        assertEquals(30_000L, r.coveredUntilMs)
    }

    @Test
    fun `teto de bytes estourado apaga o mais velho primeiro`() {
        val r = ring()
        val c1 = File("/tmp/t/a.ts"); val c2 = File("/tmp/t/b.ts"); val c3 = File("/tmp/t/c.ts")
        r.add(c1, 0L, 10_000L, 400)
        r.add(c2, 10_000L, 20_000L, 400)
        val removidos = r.add(c3, 20_000L, 30_000L, 400)
        // 1.200 > 1.000 → o 1º (a.ts) sai; os removidos vêm na devolução.
        assertEquals(listOf(c1), removidos.map { it.file })
        assertEquals(listOf(c2, c3), r.chunks.map { it.file })
        assertEquals(800L, r.totalBytes)
        assertEquals(10_000L, r.coveredFromMs)
    }

    @Test
    fun `aparo nunca deixa o anel vazio`() {
        val r = TimeshiftRing(maxBytes = 100L)
        val grande = File("/tmp/t/grande.ts")
        r.add(grande, 0L, 5_000L, 10_000L) // pedaço maior que o teto inteiro
        assertEquals(1, r.chunks.size)
        assertEquals(grande, r.chunks.single().file)
        // E um pedaço depois disso também não apaga o único vivo.
        r.add(File("/tmp/t/outro.ts"), 5_000L, 9_000L, 50)
        assertEquals(1, r.chunks.size)
        assertEquals("/tmp/t/outro.ts", r.chunks.single().file.path)
    }

    // ── indexFor ─────────────────────────────────────────────────────────────

    private fun anelCheio(): TimeshiftRing {
        val r = ring()
        r.add(File("/tmp/t/a.ts"), 0L, 10_000L, 300)
        r.add(File("/tmp/t/b.ts"), 10_000L, 20_000L, 300)
        r.add(File("/tmp/t/c.ts"), 20_000L, 30_000L, 300)
        return r
    }

    @Test
    fun `alvo antes do primeiro pedaco cai no indice zero`() {
        assertEquals(0, anelCheio().indexFor(5_000L))
        assertEquals(0, anelCheio().indexFor(0L))
    }

    @Test
    fun `alvo dentro do segundo pedaco devolve o indice dele`() {
        assertEquals(1, anelCheio().indexFor(15_000L))
        assertEquals(2, anelCheio().indexFor(25_000L))
    }

    @Test
    fun `alvo no fim do pedaco conta como o proprio pedaco`() {
        // endMs é exclusivo: o instante 10_000 é o primeiro do 2º pedaço.
        assertEquals(1, anelCheio().indexFor(10_000L))
    }

    @Test
    fun `alvo depois do fim do anel nao tem indice`() {
        assertEquals(-1, anelCheio().indexFor(30_000L))
        assertEquals(-1, anelCheio().indexFor(99_999L))
    }

    @Test
    fun `anel vazio nao tem indice`() {
        assertEquals(-1, TimeshiftRing(1_000L).indexFor(0L))
    }

    // ── cobertura e limpeza ──────────────────────────────────────────────────

    @Test
    fun `cobertura segue os pedacos vivos e fica vazia quando limpo`() {
        val r = TimeshiftRing(maxBytes = 500L)
        assertEquals(0L, r.coveredFromMs)
        assertEquals(0L, r.coveredUntilMs)
        r.add(File("/tmp/t/a.ts"), 0L, 10_000L, 300)
        r.add(File("/tmp/t/b.ts"), 10_000L, 20_000L, 300)
        r.add(File("/tmp/t/c.ts"), 20_000L, 30_000L, 300) // 900 > 500: apara o 1º E o 2º
        assertEquals(20_000L, r.coveredFromMs)
        assertEquals(30_000L, r.coveredUntilMs)
        r.clear()
        assertEquals(0, r.chunks.size)
        assertEquals(0L, r.totalBytes)
        assertEquals(-1, r.indexFor(15_000L))
    }

    // ── isHls (companion do gravador) ────────────────────────────────────────

    @Test
    fun `isHls reconhece playlist m3u8 com ou sem query`() {
        assertTrue(LiveTimeshiftRecorder.isHls("http://srv/live/canal.m3u8"))
        assertTrue(LiveTimeshiftRecorder.isHls("http://srv/live/canal.m3u8?token=abc&u=x"))
        assertTrue(LiveTimeshiftRecorder.isHls("http://srv/live/index.m3u"))
    }

    @Test
    fun `isHls rejeita stream progressivo e urls sem playlist`() {
        assertFalse(LiveTimeshiftRecorder.isHls("http://srv:8080/stream"))
        assertFalse(LiveTimeshiftRecorder.isHls("http://srv/live/canal.ts"))
        assertFalse(LiveTimeshiftRecorder.isHls("udp://239.1.1.1:5000"))
    }
}
