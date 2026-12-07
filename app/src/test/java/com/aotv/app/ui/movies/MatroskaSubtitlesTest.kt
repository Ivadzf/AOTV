package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * JOTV 1.0.32 item 5 (lote v1.54.0) — "Ajustar sozinho" instantâneo:
 * falas da legenda embutida lidas DIRETO do arquivo Matroska (Tracks com
 * TrackType 0x11 → Clusters → SimpleBlock/BlockGroup), sem esperar a
 * reprodução amostrar (a base por texto é da v1.19.0, PlayerAutoSync).
 * Os bytes são um Matroska sintético escrito por helpers EBML aqui.
 */
class MatroskaSubtitlesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ── helpers: escritor EBML (mesmo padrão do MatroskaChaptersTest) ──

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
    private val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private val ID_TRACKS = 0x1654AE6BL
    private val ID_TRACK_ENTRY = 0xAEL
    private val ID_TRACK_NUMBER = 0xD7L
    private val ID_TRACK_TYPE = 0x83L
    private val ID_CODEC_ID = 0x86L
    private val ID_CLUSTER = 0x1F43B675L
    private val ID_TIMECODE = 0xE7L
    private val ID_SIMPLE_BLOCK = 0xA3L
    private val ID_BLOCK_GROUP = 0xA0L
    private val ID_BLOCK = 0xA1L
    private val ID_BLOCK_DURATION = 0x9BL

    private fun faixaLegenda(numero: Int, codec: String): ByteArray = el(
        ID_TRACK_ENTRY,
        el(ID_TRACK_NUMBER, byteArrayOf(numero.toByte())) +
            el(ID_TRACK_TYPE, byteArrayOf(0x11)) +
            el(ID_CODEC_ID, utf8(codec)),
    )

    private fun faixaVideo(numero: Int): ByteArray = el(
        ID_TRACK_ENTRY,
        el(ID_TRACK_NUMBER, byteArrayOf(numero.toByte())) +
            el(ID_TRACK_TYPE, byteArrayOf(0x01)) + // vídeo
            el(ID_CODEC_ID, utf8("V_MPEG4/ISO/AVC")),
    )

    /** SimpleBlock: nº da faixa (VINT com marcador), tempo relativo, flags, payload. */
    private fun bloco(numero: Int, relMs: Int, flags: Int, payload: ByteArray): ByteArray =
        el(ID_SIMPLE_BLOCK, vint(numero.toLong()) +
            byteArrayOf((relMs shr 8).toByte(), relMs.toByte(), flags.toByte()) + payload)

    /** MKV sintético: 2 legendas (UTF8 nº1, ASS nº3), vídeo nº2, 2 clusters (+ extra). */
    private fun mkv(extraCluster: ByteArray = ByteArray(0)): ByteArray {
        val tracks = el(ID_TRACKS, faixaLegenda(1, "S_TEXT/UTF8") + faixaVideo(2) + faixaLegenda(3, "S_TEXT/ASS"))
        val info = el(ID_INFO, el(ID_TIMESTAMP_SCALE, uint64(1_000_000L)))
        val payloadVideo = ByteArray(2048) { it.toByte() } // bloco de vídeo grande — não é fala
        val cluster1 = el(
            ID_CLUSTER,
            el(ID_TIMECODE, uint64(0L)) +
                bloco(2, 0, 0x80, payloadVideo) + // faixa de vídeo: ignorada
                bloco(1, 500, 0, utf8("Oi.\nTudo bem?")) +
                el(ID_BLOCK_GROUP, el(ID_BLOCK, vint(3) +
                    byteArrayOf((1500 shr 8).toByte(), 1500.toByte(), 0.toByte()) + utf8(
                    "1,0,0:00:01.50,0:00:03.50,Default,,0,0,0,,{\\i1}Segunda fala\\Ncom tag{\\i0}",
                )) + el(ID_BLOCK_DURATION, uint64(2_000L))),
        )
        val cluster2 = el(ID_CLUSTER, el(ID_TIMECODE, uint64(60_000L)) + bloco(1, 0, 0, utf8("Terceira")))
        return el(ID_EBML, utf8("ebml")) + el(ID_SEGMENT, info + tracks + cluster1 + cluster2 + extraCluster)
    }

    @Test
    fun `parseTracks - acha as faixas de legenda e ignora video`() {
        val faixas = MatroskaSubtitles.parseTracks(mkv())
        assertEquals(listOf(1L to "S_TEXT/UTF8", 3L to "S_TEXT/ASS"), faixas.map { it.number to it.codec })
    }

    @Test
    fun `parseCues - tempos em ms dos clusters e blocos, video ignorado, duracao do BlockGroup`() {
        val faixas = MatroskaSubtitles.parseTracks(mkv())
        val cues = MatroskaSubtitles.parseCues(mkv(), faixas)
        assertEquals(3, cues.size)
        assertEquals(500L, cues[0].start)
        assertEquals("Oi. Tudo bem?", cues[0].text)
        // ASS com ReadOrder + tags de override + \N, e fim pelo BlockDuration.
        assertEquals(1500L, cues[1].start)
        assertEquals(3500L, cues[1].end)
        assertEquals("Segunda fala com tag", cues[1].text)
        assertEquals(60_000L, cues[2].start)
        assertEquals("Terceira", cues[2].text)
    }

    @Test
    fun `bloco com lacing e pulado - legenda nao usa lacing`() {
        val comLacing = mkv(el(ID_CLUSTER, el(ID_TIMECODE, uint64(120_000L)) + bloco(1, 0, 0x20, utf8("laced"))))
        val cues = MatroskaSubtitles.parseCues(comLacing, MatroskaSubtitles.parseTracks(comLacing))
        assertTrue(cues.none { it.text.contains("laced") })
        assertEquals(3, cues.size)
    }

    @Test
    fun `arquivo truncado devolve o que deu sem lancar`() {
        val all = mkv()
        val faixas = MatroskaSubtitles.parseTracks(all)
        val cortado = all.copyOfRange(0, all.size - 40)
        val cues = MatroskaSubtitles.parseCues(cortado, faixas)
        assertTrue(cues.size >= 1)
        assertEquals("Oi. Tudo bem?", cues[0].text)
    }

    @Test
    fun `bytes que nao sao mkv devolvem vazio`() {
        val vazio = ByteArray(64) { it.toByte() }
        assertTrue(MatroskaSubtitles.parseTracks(vazio).isEmpty())
        assertTrue(MatroskaSubtitles.parseCues(vazio, emptyList()).isEmpty())
    }

    @Test
    fun `textoAss - ass com readorder, ssa legado e payload sem campos`() {
        // Matroska ASS: ReadOrder, Layer, Start, End, Style, Name, ML, MR, MV, Effect, Text.
        assertEquals(
            "Fala com vírgula, duas linhas",
            MatroskaSubtitles.textoAss("1,0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Fala com vírgula, duas linhas"),
        )
        // SSA legado (sem ReadOrder): o texto vem depois do 9º comma.
        assertEquals(
            "Só o texto",
            MatroskaSubtitles.textoAss("0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Só o texto"),
        )
        // Sem campos suficientes: o payload inteiro vira texto (sem crash).
        assertEquals("Só texto solto", MatroskaSubtitles.textoAss("Só texto solto"))
    }

    @Test
    fun `cuesDeArquivo - só arquivo local mkv vira falas`() {
        val f = tmp.newFile("Filme.mkv")
        f.writeBytes(mkv())
        val cues = kotlinx.coroutines.runBlocking { MatroskaSubtitles.cuesDeArquivo("file://" + f.absolutePath) }
        assertEquals(3, cues.size)
        assertEquals(500L, cues[0].start)
        // URL que não é arquivo local: vazio (cai na amostragem de sempre).
        assertTrue(kotlinx.coroutines.runBlocking { MatroskaSubtitles.cuesDeArquivo("https://x.com/a/Filme.mkv").isEmpty() })
        assertTrue(kotlinx.coroutines.runBlocking { MatroskaSubtitles.cuesDeArquivo("content://algo/x.mkv").isEmpty() })
        assertTrue(kotlinx.coroutines.runBlocking { MatroskaSubtitles.cuesDeArquivo("").isEmpty() })
    }
}
