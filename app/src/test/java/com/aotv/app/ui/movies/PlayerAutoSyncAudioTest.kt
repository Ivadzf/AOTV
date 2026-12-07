package com.aotv.app.ui.movies

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * JOTV 1.0.32 item 5 (lote v1.54.0, correção do review) — o atalho pelas
 * FALAS EMBUTIDAS no "Ajustar sozinho" do SOM: vídeo e som de outra fonte
 * ambos ARQUIVO LOCAL MKV → as falas dos dois arquivos casam por texto
 * normalizado (a mesma [estimateSubDelay] da base de legenda, com as MESMAS
 * travas) e a mediana do desvio vira o palpite do atraso do som.
 * Os bytes são Matroska sintético escrito por helpers EBML aqui (mesmo
 * padrão do MatroskaSubtitlesTest).
 */
class PlayerAutoSyncAudioTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ── helpers: escritor EBML mínimo (mesmo padrão do MatroskaSubtitlesTest) ──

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
        // O 1º byte só tem 7−len bits de valor (um bit é o marcador); os
        // bytes seguintes são cheios — o bug latente dos tamanhos ≥ 128
        // (corrigido no lote 12) não volta aqui.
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

    /** SimpleBlock: nª faixa (VINT com marcador), tempo relativo (16 bits c/ sinal), flags, payload. */
    private fun bloco(numero: Int, relMs: Int, payload: ByteArray): ByteArray =
        el(0xA3L, vint(numero.toLong()) +
            byteArrayOf((relMs shr 8).toByte(), relMs.toByte(), 0.toByte()) + payload)

    private fun faixaLegenda(numero: Int): ByteArray = el(
        0xAEL,
        el(0xD7L, byteArrayOf(numero.toByte())) +
            el(0x83L, byteArrayOf(0x11)) + // TrackType 0x11 = legenda
            el(0x86L, utf8("S_TEXT/UTF8")),
    )

    private fun faixaVideo(numero: Int): ByteArray = el(
        0xAEL,
        el(0xD7L, byteArrayOf(numero.toByte())) +
            el(0x83L, byteArrayOf(0x01)) + // TrackType 0x01 = vídeo
            el(0x86L, utf8("V_MPEG4/ISO/AVC")),
    )

    /**
     * MKV sintético: faixa de legenda UTF8 nº1 + vídeo nº2; TODAS as falas
     * num cluster só (tempo absoluto em ms cabe no rel de 16 bits dos
     * testes — tudo abaixo de 32 s).
     */
    private fun mkv(falas: List<Pair<Long, String>>): ByteArray {
        val tracks = el(0x1654AE6BL, faixaLegenda(1) + faixaVideo(2))
        val info = el(0x1549A966L, el(0x2AD7B1L, uint64(1_000_000L)))
        var blocos = ByteArray(0)
        for ((t, texto) in falas) blocos += bloco(1, t.toInt(), utf8(texto))
        val cluster = el(0x1F43B675L, el(0xE7L, uint64(0L)) + blocos)
        return el(0x1A45DFA3L, utf8("ebml")) + el(0x18538067L, info + tracks + cluster)
    }

    private fun falasDoFilme() = listOf(
        1000L to "Primeira fala do filme",
        5000L to "Segunda linha do dialogo",
        9000L to "Terceira fala distinta",
        13000L to "Quarta fala do dialogo",
    )

    @Test
    fun `palpite pelas falas - dois MKVs locais com as mesmas falas deslocadas dao a mediana como palpite`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        // O som tem as MESMAS falas 700 ms DEPOIS na própria timeline dele.
        fSom.writeBytes(mkv(falasDoFilme().map { (t, s) -> t + 700 to s }))
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertEquals(4, est!!.matchedCues)
        assertEquals(700L, est.medianOffsetMs)
        // A linha do som soa 700 ms depois → o som precisa ser ADIANTADO:
        // ajuste NEGATIVO, a mesma conta da legenda externa.
        assertEquals(-0.7, est.adjustmentSec, 1e-9)
    }

    @Test
    fun `palpite pelas falas - sinal invertido quando o som esta adiantado no arquivo`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        // Falas do som 500 ms ANTES na timeline dele → atrasar o som.
        fSom.writeBytes(mkv(falasDoFilme().map { (t, s) -> t - 500 to s }))
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertEquals(-500L, est!!.medianOffsetMs)
        assertEquals(0.5, est.adjustmentSec, 1e-9)
    }

    @Test
    fun `palpite pelas falas - menos de 3 falas casadas nao qualifica`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        // Só as 2 primeiras falas existem no som.
        fSom.writeBytes(mkv(falasDoFilme().take(2).map { (t, s) -> t + 700 to s }))
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertNull(est)
    }

    @Test
    fun `palpite pelas falas - mediana acima de 10 s nao qualifica`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        // 11 s de desvio = outro arquivo/versão (mesma trava da base).
        fSom.writeBytes(mkv(falasDoFilme().map { (t, s) -> t + 11_000 to s }))
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertNull(est)
    }

    @Test
    fun `palpite pelas falas - falas de texto diferente (idioma) nao casam e nao qualifica`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        // Dublagem com SDH em OUTRO idioma: nenhum texto casa.
        fSom.writeBytes(mkv(falasDoFilme().map { (t, _) -> t + 700 to "Linha em outro idioma $t" }))
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertNull(est)
    }

    @Test
    fun `palpite pelas falas - fora de arquivo local ou fora de mkv nao qualifica`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        fSom.writeBytes(mkv(falasDoFilme().map { (t, s) -> t + 700 to s }))
        runBlocking {
            // Rede no vídeo: a leitura por seek não serve — cai na correlação.
            assertNull(palpitePelasFalas("https://x.com/a/Filme.mkv", "file://" + fSom.absolutePath))
            // content:// (SAF): idem.
            assertNull(palpitePelasFalas("content://midia/video.mkv", "file://" + fSom.absolutePath))
            // Som fora de MKV (ex.: .mp4): não há falas embutidas p/ ler.
            assertNull(palpitePelasFalas("file://" + fVideo.absolutePath, "file:///som/arquivo.mp4"))
            // URL faltando.
            assertNull(palpitePelasFalas(null, "file://" + fSom.absolutePath))
            assertNull(palpitePelasFalas("file://" + fVideo.absolutePath, null))
        }
    }

    @Test
    fun `palpite pelas falas - arquivo sem fala embutida nao qualifica`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        fSom.writeBytes(mkv(emptyList())) // MKV sem nenhum bloco de legenda
        val est = runBlocking {
            palpitePelasFalas("file://" + fVideo.absolutePath, "file://" + fSom.absolutePath)
        }
        assertNull(est)
    }

    @Test
    fun `launchAudioAutoSync - atalho pelas falas aplica e NAO dispara a escuta`() {
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        val fSom = tmp.newFile("som.mkv")
        fSom.writeBytes(mkv(falasDoFilme().map { (t, s) -> t + 700 to s }))
        var aplicado = Double.NaN
        var escutou = false
        var resultado: AudioAutoSyncOutcome? = null
        runBlocking {
            launchAudioAutoSync(
                CoroutineScope(Dispatchers.Default),
                AudioEnvelopeTrack(),
                AudioEnvelopeTrack(),
                currentDelaySec = { 0.0 },
                applyDelay = { aplicado = it },
                onStatus = { },
                onFinish = { resultado = it },
                videoUrl = "file://" + fVideo.absolutePath,
                extUrl = "file://" + fSom.absolutePath,
                onEscuta = { escutou = true },
            ).join()
        }
        // Aplicou o palpite da mediana e terminou SEM escutar (a faixa de
        // áudio do vídeo não reabilita — nada de PCM foi necessário).
        assertEquals(-0.7, aplicado, 1e-9)
        assertFalse(escutou)
        val r = resultado as AudioAutoSyncOutcome.PelasFalas
        assertEquals(4, r.matchedCues)
        assertEquals(700L, r.medianOffsetMs)
        assertEquals(-0.7, r.newDelaySec, 1e-9)
    }

    @Test
    fun `launchAudioAutoSync - atalho que nao qualifica cai na escuta (fallback)`() {
        // Vídeo local + som na REDE: o atalho não roda — a escuta começa
        // (onEscuta dispara) e, sem PCM nenhum, desiste com null.
        val fVideo = tmp.newFile("video.mkv")
        fVideo.writeBytes(mkv(falasDoFilme()))
        var escutou = false
        var resultado: AudioAutoSyncOutcome? = null
        runBlocking {
            launchAudioAutoSync(
                CoroutineScope(Dispatchers.Default),
                AudioEnvelopeTrack(),
                AudioEnvelopeTrack(),
                currentDelaySec = { 0.0 },
                applyDelay = { },
                onStatus = { },
                onFinish = { resultado = it },
                videoUrl = "file://" + fVideo.absolutePath,
                extUrl = "https://x.com/a/Dublado.mkv",
                onEscuta = { escutou = true },
                maxListenMs = 50L,
                checkEveryMs = 10L,
            ).join()
        }
        assertTrue(escutou)
        assertNull(resultado)
    }
}
