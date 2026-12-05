package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 17 (lote v1.54.0) — parser de capítulos MKV p/ o ExoPlayer:
 * caminho EBML Segment → Chapters → EditionEntry → ChapterAtom (tempo em
 * ns → ms, título UTF-8), Cluster pulado, dados truncados não lançam.
 * Os bytes são um Matroska sintético escrito por helpers EBML aqui no teste.
 */
class MatroskaChaptersTest {

    // ── helpers: escritor EBML mínimo ──

    /** ID EBML em bytes big-endian (já vem com os bits marcadores, como no container). */
    private fun id(id: Long): ByteArray {
        val len = when {
            id shr 24 != 0L -> 4
            id shr 16 != 0L -> 3
            id shr 8 != 0L -> 2
            else -> 1
        }
        val out = ByteArray(len)
        for (i in 0 until len) out[i] = (id shr (8 * (len - 1 - i))).toByte()
        return out
    }

    /** Tamanho VINT (bits marcadores fora do valor). */
    private fun vint(v: Long): ByteArray {
        var len = 1
        while (v >= (1L shl (7 * len)) - 1) len++
        val marker = 0x80L shr (len - 1)
        val out = ByteArray(len)
        // O valor cabe em 7·len bits, mas o 1º byte só tem 7−len bits de
        // valor (um bit é o marcador) — os bytes seguintes são cheios.
        var resto = v
        for (i in len - 1 downTo 1) { out[i] = (resto and 0xFF).toByte(); resto = resto shr 8 }
        out[0] = ((marker or resto) and 0xFF).toByte()
        return out
    }

    private fun el(idv: Long, body: ByteArray): ByteArray =
        id(idv) + vint(body.size.toLong()) + body

    private fun uint64(v: Long): ByteArray {
        val out = ByteArray(8)
        for (i in 0 until 8) out[i] = (v shr (8 * (7 - i))).toByte()
        return out
    }

    private fun utf8(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    private val ID_EBML = 0x1A45DFA3L
    private val ID_SEGMENT = 0x18538067L
    private val ID_INFO = 0x1549A966L
    private val ID_TRACKS = 0x1654AE6BL
    private val ID_CHAPTERS = 0x1043A770L
    private val ID_EDITION = 0x45B9L
    private val ID_ATOM = 0xB6L
    private val ID_TIME_START = 0x91L
    private val ID_DISPLAY = 0x80L
    private val ID_CHAP_STRING = 0x86L
    private val ID_CLUSTER = 0x1F43B675L

    private fun atom(timeNs: Long, title: String?): ByteArray {
        val body = el(ID_TIME_START, uint64(timeNs)) +
            (title?.let { el(ID_DISPLAY, el(ID_CHAP_STRING, utf8(it))) } ?: ByteArray(0))
        return el(ID_ATOM, body)
    }

    /** Arquivo MKV sintético: header + Segment(Info, Tracks, Chapters, Cluster). */
    private fun mkv(): ByteArray {
        val chapters = el(
            ID_CHAPTERS,
            el(ID_EDITION, atom(0L, "Intro") + atom(60_000_000_000L, null) + atom(7_200_000_000_000L, "Créditos")),
        )
        val segmentBody =
            el(ID_INFO, utf8("junk-info")) +
                el(ID_TRACKS, utf8("junk-tracks")) +
                chapters +
                el(ID_CLUSTER, utf8("cluster-pesado-com-midias-nao-metadados"))
        return el(ID_EBML, utf8("ebml")) + el(ID_SEGMENT, segmentBody)
    }

    @Test
    fun `parse - 3 capitulos, tempo ns para ms e titulo vazio quando nao tem display`() {
        val caps = MatroskaChapters.parse(mkv())
        assertEquals(3, caps.size)
        assertEquals("Intro", caps[0].title)
        assertEquals(0L, caps[0].timeMs)
        assertEquals("", caps[1].title)
        assertEquals(60_000L, caps[1].timeMs)
        assertEquals("Créditos", caps[2].title)
        assertEquals(7_200_000L, caps[2].timeMs)
    }

    @Test
    fun `parse - dados truncados no meio dos capitulos devolvem o que deu, sem lancar`() {
        val all = mkv()
        // Corta 60 bytes do fim: apaga o Cluster inteiro e a cauda do
        // último capítulo — os anteriores continuam legíveis.
        val caps = MatroskaChapters.parse(all.copyOfRange(0, all.size - 60))
        assertTrue(caps.size >= 1)
        assertEquals("Intro", caps[0].title)
        assertEquals(0L, caps[0].timeMs)
    }

    @Test
    fun `parse - bytes que nao sao EBML devolvem vazio`() {
        assertTrue(MatroskaChapters.parse(ByteArray(64) { it.toByte() }).isEmpty())
        assertTrue(MatroskaChapters.parse(ByteArray(0)).isEmpty())
    }

    @Test
    fun `isMkvUrl - so o caminho conta, query e fragmento nao`() {
        assertTrue(MatroskaChapters.isMkvUrl("https://x.com/a/Filme.2160p.mkv"))
        assertTrue(MatroskaChapters.isMkvUrl("https://x.com/a/Filme.MKV?token=abc#t=1"))
        assertTrue(MatroskaChapters.isMkvUrl("https://x.com/a/album.mka"))
        assertTrue(MatroskaChapters.isMkvUrl("file:///storage/emulated/0/Download/Filme.mkv"))
        assertFalse(MatroskaChapters.isMkvUrl("https://x.com/a/playlist.m3u8"))
        assertFalse(MatroskaChapters.isMkvUrl("https://x.com/a/episode.mp4"))
        assertFalse(MatroskaChapters.isMkvUrl(null))
        assertFalse(MatroskaChapters.isMkvUrl(""))
    }

    @Test
    fun `headBytes - url sem esquema conhecido nao tenta rede`() {
        assertNull(kotlinx.coroutines.runBlocking { MatroskaChapters.headBytes("content://algo/x.mkv") })
    }
}
