package com.aotv.app.ui.movies

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * JOTV 1.0.32 item 5 (lote v1.54.0) — "Ajustar sozinho" INSTANTÂNEO pela
 * legenda embutida do arquivo.
 *
 * A base por TEXTO já existe desde a v1.19.0 (lote 9 do porte, ver
 * [PlayerAutoSync]): o player amostra `currentCues` tocando (até 90 s) e
 * casa cada fala com a de mesmo texto na legenda externa
 * ([estimateSubDelay]). O delta do JOTV é o INSTANTÂNEO: ler as falas da
 * faixa de legenda muxada DIRETO do arquivo Matroska — Tracks → Clusters
 * → SimpleBlock/BlockGroup — sem esperar a reprodução amostrar (e sem
 * ligar a faixa embutida na tela). O casamento por texto, a mediana e o
 * retiming afim continuam sendo EXATAMENTE os de [PlayerAutoSync].
 *
 * Vale p/ ARQUIVO LOCAL (`file://` — download do app): o caminho EBML
 * anda pelo arquivo inteiro com seek, lendo só cabeçalhos e payloads de
 * legenda. Para stream de rede isso exigiria um pedido por bloco (centenas
 * de requisições) e `content://` (pasta SAF) não é seekable — nesses casos
 * o fluxo cai na amostragem de sempre (nunca inventa nada).
 *
 * Limites honestos: só S_TEXT/UTF8 e S_TEXT/ASS (e o SSA legado) viram
 * texto — WebVTT embutido e legenda de bitmap (VobSub/PGS/HDMV) são
 * pulados; bloco com lacing é pulado (legenda não usa lacing); payload
 * maior que 1 MB não é legenda; lê no máximo [AUTOSYNC_TARGET_CUES] × 400
 * falas (uma legenda de filme inteiro ~1.500 — sobra); nunca lança.
 */
object MatroskaSubtitles {

    /** Faixa de legenda embutida achada no Tracks do arquivo. */
    data class MkvSubTrack(val number: Long, val codec: String)

    // ── EBML: ID (VINT com marcadores) e tamanho (VINT sem marcadores) ──
    // Mesmo leitor do MatroskaChapters (CinemaOS 17, lote 7) — copiado
    // aqui de propósito: o parser de capítulos é código já revisado e o
    // papel aqui é outro (blocos de Clusters, não metadados do começo).

    private const val UNKNOWN_SIZE = -1L
    private const val BAD_SIZE = -2L

    private const val ID_SEGMENT = 0x18538067L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_TIMECODE = 0xE7L
    private const val ID_SIMPLE_BLOCK = 0xA3L
    private const val ID_BLOCK_GROUP = 0xA0L
    private const val ID_BLOCK = 0xA1L
    private const val ID_BLOCK_DURATION = 0x9BL

    /** TrackType 0x11 = faixa de legenda. */
    private const val TRACK_TYPE_SUBTITLE = 0x11L

    /** Payload de bloco maior que isto não é legenda (é mídia). */
    private const val MAX_PAYLOAD = 1_000_000

    private class Rd(val b: ByteArray, var p: Int, val end: Int) {
        val left: Long get() = (end - p).toLong()
        fun u8(): Int = if (p < end) b[p++].toInt() and 0xFF else -1

        /** ID EBML (VINT COM os bits marcadores — o valor não os inclui). */
        fun vintId(): Long {
            val first = u8()
            if (first < 0) return -1L
            val len = when {
                first and 0x80 != 0 -> 1
                first and 0x40 != 0 -> 2
                first and 0x20 != 0 -> 3
                first and 0x10 != 0 -> 4
                else -> return -1L
            }
            var v = first.toLong()
            var ok = true
            repeat(len - 1) {
                val x = u8()
                if (x < 0) { p = end; ok = false; return@repeat }
                v = (v shl 8) or x.toLong()
            }
            return if (ok) v else -1L
        }

        /** Tamanho VINT (bits marcadores FORA do valor). */
        fun vintSize(): Long {
            val first = u8()
            if (first < 0) return BAD_SIZE
            var len = 1
            var mask = 0x80
            while (len < 8 && first and mask == 0) { mask = mask shr 1; len++ }
            var v = (first and (mask - 1)).toLong()
            var ok = true
            repeat(len - 1) {
                val x = u8()
                if (x < 0) { p = end; ok = false; return@repeat }
                v = (v shl 8) or x.toLong()
            }
            if (!ok) return BAD_SIZE
            val allOnes = (1L shl (7 * len)) - 1
            return if (v == allOnes) UNKNOWN_SIZE else v
        }

        /** Uint EBML big-endian (até [maxBytes] bytes). */
        fun uint(maxBytes: Int = 8): Long {
            var v = 0L
            var n = 0
            while (n < maxBytes && p < end) {
                v = (v shl 8) or (b[p++].toLong() and 0xFF)
                n++
            }
            return v
        }
    }

    private inline fun walk(r: Rd, end: Long, onElement: (id: Long, bodyStart: Int, bodyEnd: Long) -> Unit) {
        while (r.p < end && r.left > 0) {
            val id = r.vintId()
            if (id < 0) return
            val sz = r.vintSize()
            if (sz == BAD_SIZE) return
            val bodyStart = r.p
            val bodyEnd = if (sz == UNKNOWN_SIZE) end else minOf(end, bodyStart + sz)
            onElement(id, bodyStart, bodyEnd)
            if (r.p < bodyEnd) r.p = bodyEnd.toInt()
        }
    }

    /** Faixas de legenda (TrackType 0x11) no começo de um Matroska. */
    fun parseTracks(data: ByteArray): List<MkvSubTrack> {
        val out = ArrayList<MkvSubTrack>()
        if (data.size < 8) return out
        runCatching {
            walk(Rd(data, 0, data.size), data.size.toLong()) { id, s, e ->
                if (id == ID_SEGMENT) lerTracksDoSegmento(Rd(data, s, e.toInt()), e, out)
            }
        }
        return out
    }

    private fun lerTracksDoSegmento(r: Rd, end: Long, out: MutableList<MkvSubTrack>) {
        walk(r, end) { id, s, e ->
            if (id == ID_TRACKS) lerTracks(Rd(r.b, s, e.toInt()), e, out)
        }
    }

    private fun lerTracks(r: Rd, end: Long, out: MutableList<MkvSubTrack>) {
        walk(r, end) { id, s, e ->
            if (id == ID_TRACK_ENTRY) {
                var numero = -1L
                var tipo = -1L
                var codec = ""
                walk(Rd(r.b, s, e.toInt()), e) { i2, s2, e2 ->
                    when (i2) {
                        ID_TRACK_NUMBER -> numero = Rd(r.b, s2, e2.toInt()).uint()
                        ID_TRACK_TYPE -> tipo = Rd(r.b, s2, e2.toInt()).uint()
                        ID_CODEC_ID -> codec = String(
                            r.b, s2, (e2 - s2).toInt().coerceAtLeast(0), Charsets.UTF_8,
                        ).trim()
                    }
                }
                if (tipo == TRACK_TYPE_SUBTITLE && numero >= 0 && codec.isNotBlank()) {
                    out += MkvSubTrack(numero, codec)
                }
            }
        }
    }

    /**
     * Falas das faixas de legenda [faixas] nos Clusters do Matroska —
     * tempo em ms (Timecode do cluster + relativo do bloco, ambos em
     * unidades de TimestampScale; padrão 1.000.000 ns = 1 ms). Dados
     * truncados devolvem o que deu p/ ler — nunca lança.
     */
    fun parseCues(data: ByteArray, faixas: List<MkvSubTrack>, maxCues: Int = 4_000): List<SubCue> {
        val out = ArrayList<SubCue>()
        if (data.size < 8 || faixas.isEmpty()) return out
        runCatching {
            val escalaNs = escalaDe(data)
            val mapa = faixas.associateBy { it.number }
            walk(Rd(data, 0, data.size), data.size.toLong()) { id, s, e ->
                if (id == ID_SEGMENT) {
                    walk(Rd(data, s, e.toInt()), e) { id2, s2, e2 ->
                        if (id2 == ID_CLUSTER) lerCluster(Rd(data, s2, e2.toInt()), e2, mapa, escalaNs, out, maxCues)
                    }
                }
            }
        }
        return out.sortedBy { it.start }
    }

    /** TimestampScale do Info (ns por unidade de tempo; padrão 1.000.000). */
    private fun escalaDe(data: ByteArray): Long {
        var escala = 1_000_000L
        runCatching {
            walk(Rd(data, 0, data.size), data.size.toLong()) { id, s, e ->
                if (id == ID_SEGMENT) {
                    walk(Rd(data, s, e.toInt()), e) { id2, s2, e2 ->
                        if (id2 == ID_INFO) {
                            walk(Rd(data, s2, e2.toInt()), e2) { id3, s3, e3 ->
                                if (id3 == ID_TIMESTAMP_SCALE) {
                                    val v = Rd(data, s3, e3.toInt()).uint()
                                    if (v > 0) escala = v
                                }
                            }
                        }
                    }
                }
            }
        }
        return escala
    }

    private fun lerCluster(
        r: Rd,
        end: Long,
        faixas: Map<Long, MkvSubTrack>,
        escalaNs: Long,
        out: MutableList<SubCue>,
        maxCues: Int,
    ) {
        var timecode = 0L
        walk(r, end) { id, s, e ->
            when (id) {
                ID_TIMECODE -> timecode = Rd(r.b, s, e.toInt()).uint()
                ID_SIMPLE_BLOCK -> blocoParaCue(
                    r.b, s, e, timecode, 0L, faixas, escalaNs,
                )?.let { if (out.size < maxCues) out += it }
                ID_BLOCK_GROUP -> {
                    // O BlockDuration vem DEPOIS do Block no grupo — o cue fica
                    // pendente e o fim é completado quando a duração aparecer.
                    var durMs = 0L
                    var pendente: SubCue? = null
                    walk(Rd(r.b, s, e.toInt()), e) { id2, s2, e2 ->
                        when (id2) {
                            ID_BLOCK_DURATION -> durMs = Rd(r.b, s2, e2.toInt()).uint() * escalaNs / 1_000_000L
                            ID_BLOCK -> pendente = blocoParaCue(
                                r.b, s2, e2, timecode, 0L, faixas, escalaNs,
                            )
                        }
                    }
                    pendente?.let { c ->
                        if (out.size < maxCues) out += SubCue(c.start, c.start + durMs, c.text)
                    }
                }
            }
        }
    }

    /**
     * SimpleBlock/Block: nº da faixa (VINT com marcador), tempo relativo
     * (2 bytes, com sinal), flags, e o payload. Lacing (flags 0x60) é
     * pulado — legenda não usa; payload grande não é legenda.
     */
    private fun blocoParaCue(
        b: ByteArray,
        start: Int,
        end: Long,
        timecode: Long,
        durMs: Long,
        faixas: Map<Long, MkvSubTrack>,
        escalaNs: Long,
    ): SubCue? {
        var p = start
        fun u8(): Int = if (p < end) b[p++].toInt() and 0xFF else -1
        // Nº da faixa: VINT com marcadores (1–8 bytes; o valor não os inclui).
        val first = u8()
        if (first < 0) return null
        var len = 1
        var mask = 0x80
        while (len < 8 && first and mask == 0) { mask = mask shr 1; len++ }
        var track = (first and (mask - 1)).toLong()
        var ok = true
        repeat(len - 1) {
            val x = u8()
            if (x < 0) { ok = false; return@repeat }
            track = (track shl 8) or x.toLong()
        }
        if (!ok) return null
        val faixa = faixas[track] ?: return null
        if (end - p < 3) return null
        val rel = (((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)).toShort().toInt()
        p += 2
        val flags = u8()
        if (flags < 0) return null
        if (flags and 0x60 != 0) return null // lacing — legenda não usa; pulado
        val payloadLen = (end - p).toInt().coerceAtLeast(0)
        if (payloadLen <= 0 || payloadLen > MAX_PAYLOAD) return null
        val texto = when {
            faixa.codec.contains("UTF8", true) || faixa.codec.contains("UTF-8", true) ->
                textoUtf8(String(b, p, payloadLen, Charsets.UTF_8))
            faixa.codec.contains("ASS", true) || faixa.codec.contains("SSA", true) ->
                textoAss(String(b, p, payloadLen, Charsets.UTF_8))
            else -> return null // WebVTT/bitmap: não vira texto (limite honesto)
        }
        if (texto.isBlank()) return null
        val ms = timecode * escalaNs / 1_000_000L + rel * escalaNs / 1_000_000L
        return SubCue(ms.coerceAtLeast(0L), (ms + durMs).coerceAtLeast(0L), texto)
    }

    /** S_TEXT/UTF8: quebras de linha viram espaço (o texto casado é 1 linha). */
    private fun textoUtf8(s: String): String =
        s.replace("\r\n", "\n").replace('\r', '\n').replace('\n', ' ').trim()

    /**
     * S_TEXT/ASS (e SSA legado): o bloco é a linha `Dialogue:` sem o
     * prefixo, com campo extra de ReadOrder na frente no Matroska
     * (ReadOrder, Layer, Start, End, Style, Name, ML, MR, MV, Effect,
     * Text) — o texto é o que vem depois do 10º comma; no SSA legado
     * (sem ReadOrder), depois do 9º. Tags de override `{…}` e quebras
     * `\N`/`\h` somem — o casamento é por texto normalizado.
     */
    internal fun textoAss(payload: String): String {
        val commas = payload.count { it == ',' }
        val semCampos = if (commas >= 10) payload.substringAfter(',', payload).let { linha ->
            // Pula os 10 primeiros campos: 9 cortes + 1.
            var restante = linha
            repeat(9) { restante = restante.substringAfter(',', "") }
            restante
        } else if (commas >= 9) {
            var restante = payload
            repeat(9) { restante = restante.substringAfter(',', "") }
            restante
        } else payload
        return semCampos
            .replace(Regex("\\{[^}]*}"), " ")
            .replace("\\N", " ").replace("\\n", " ").replace("\\h", " ")
            .replace("\r\n", " ").replace("\r", " ").replace("\n", " ")
            .trim()
    }

    // ── Arquivo local: anda pelo MKV com seek (só cabeçalhos e payloads de legenda) ──

    /**
     * Falas da legenda embutida de um ARQUIVO LOCAL MKV (`file://`).
     * Vazio quando não é arquivo local, não é MKV legível ou não tem
     * faixa de texto — o chamador cai na amostragem de sempre.
     */
    suspend fun cuesDeArquivo(url: String, maxCues: Int = 4_000): List<SubCue> =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("file://")) return@withContext emptyList()
            val path = runCatching { java.net.URI(url).path }.getOrNull() ?: return@withContext emptyList()
            val f = File(path)
            if (!f.exists() || f.length() == 0L) return@withContext emptyList()
            runCatching { lerArquivo(f, maxCues) }.getOrDefault(emptyList())
        }

    private fun lerArquivo(f: File, maxCues: Int): List<SubCue> {
        RandomAccessFile(f, "r").use { raf ->
            val faixas = ArrayList<MkvSubTrack>()
            val cues = ArrayList<SubCue>()
            var escalaNs = 1_000_000L
            val fim = raf.length()
            var p = 0L
            // Elementos de topo: EBML header (pula) + Segment.
            while (p < fim) {
                val cab = cabecalho(raf, p, fim) ?: break
                val (id, corpo0, corpoFim) = cab
                val fimCorpo = if (corpoFim < 0) fim else corpoFim
                when (id) {
                    ID_SEGMENT -> {
                        var q = corpo0
                        while (q < fimCorpo && cues.size < maxCues) {
                            val c = cabecalho(raf, q, fimCorpo) ?: break
                            val cFim = if (c.third < 0) fimCorpo else c.third
                            when (c.first) {
                                ID_TRACKS -> {
                                    val corpo = lerBytes(raf, c.second, (cFim - c.second).toInt().coerceAtLeast(0), 4 shl 20)
                                    if (corpo != null) faixas += parseTracksCorpo(corpo)
                                }
                                ID_INFO -> {
                                    val corpo = lerBytes(raf, c.second, (cFim - c.second).toInt().coerceAtLeast(0), 64 shl 10)
                                    if (corpo != null) {
                                        val v = escalaCorpo(corpo)
                                        if (v > 0) escalaNs = v
                                    }
                                }
                                ID_CLUSTER -> lerClusterArquivo(raf, c.second, cFim, faixas, escalaNs, cues, maxCues)
                            }
                            q = cFim
                        }
                    }
                }
                p = fimCorpo
            }
            return cues.sortedBy { it.start }
        }
    }

    /** O corpo lido já é o elemento Tracks (os TrackEntries são os filhos diretos). */
    private fun parseTracksCorpo(corpo: ByteArray): List<MkvSubTrack> {
        val out = ArrayList<MkvSubTrack>()
        lerTracks(Rd(corpo, 0, corpo.size), corpo.size.toLong(), out)
        return out
    }

    private fun escalaCorpo(corpo: ByteArray): Long {
        var escala = -1L
        walk(Rd(corpo, 0, corpo.size), corpo.size.toLong()) { id, s, e ->
            if (id == ID_TIMESTAMP_SCALE) escala = Rd(corpo, s, e.toInt()).uint()
        }
        return escala
    }

    private fun lerClusterArquivo(
        raf: RandomAccessFile,
        p0: Long,
        fim: Long,
        faixas: List<MkvSubTrack>,
        escalaNs: Long,
        out: MutableList<SubCue>,
        maxCues: Int,
    ) {
        if (faixas.isEmpty()) return
        val mapa = faixas.associateBy { it.number }
        var timecode = 0L
        var q = p0
        while (q < fim && out.size < maxCues) {
            val c = cabecalho(raf, q, fim) ?: return
            val cFim = if (c.third < 0) fim else c.third
            when (c.first) {
                ID_TIMECODE -> {
                    val corpo = lerBytes(raf, c.second, (cFim - c.second).toInt().coerceAtLeast(0), 8)
                    if (corpo != null) timecode = Rd(corpo, 0, corpo.size).uint()
                }
                ID_SIMPLE_BLOCK -> blocoDeArquivo(raf, c.second, cFim, timecode, 0L, mapa, escalaNs, out, maxCues)
                ID_BLOCK_GROUP -> {
                    var durMs = 0L
                    var g = c.second
                    while (g < cFim) {
                        val b = cabecalho(raf, g, cFim) ?: break
                        val bFim = if (b.third < 0) cFim else b.third
                        when (b.first) {
                            ID_BLOCK_DURATION -> {
                                val corpo = lerBytes(raf, b.second, (bFim - b.second).toInt().coerceAtLeast(0), 8)
                                if (corpo != null) durMs = Rd(corpo, 0, corpo.size).uint() * escalaNs / 1_000_000L
                            }
                            ID_BLOCK -> blocoDeArquivo(raf, b.second, bFim, timecode, durMs, mapa, escalaNs, out, maxCues)
                        }
                        g = bFim
                    }
                }
            }
            q = cFim
        }
    }

    /** Lê o bloco do arquivo e, se for de faixa de legenda pequena, vira fala. */
    private fun blocoDeArquivo(
        raf: RandomAccessFile,
        p0: Long,
        fim: Long,
        timecode: Long,
        durMs: Long,
        mapa: Map<Long, MkvSubTrack>,
        escalaNs: Long,
        out: MutableList<SubCue>,
        maxCues: Int,
    ) {
        val total = (fim - p0).toInt().coerceAtLeast(0)
        if (total <= 4 || total > MAX_PAYLOAD + 64) return
        val bytes = lerBytes(raf, p0, total, total) ?: return
        val cue = blocoParaCue(bytes, 0, bytes.size.toLong(), timecode, durMs, mapa, escalaNs)
        if (cue != null && out.size < maxCues) out += cue
    }

    /** ID + tamanho do elemento em [pos]. `third < 0` = tamanho desconhecido. */
    private fun cabecalho(raf: RandomAccessFile, pos: Long, fim: Long): Triple<Long, Long, Long>? {
        if (pos >= fim) return null
        val cab = lerBytes(raf, pos, 12, 12) ?: return null
        val r = Rd(cab, 0, cab.size)
        val id = r.vintId()
        if (id < 0) return null
        val sz = r.vintSize()
        if (sz == BAD_SIZE) return null
        val corpo0 = pos + r.p
        return Triple(id, corpo0, if (sz == UNKNOWN_SIZE) -1L else corpo0 + sz)
    }

    /** Lê até [max] bytes em [pos] (o chamador já limitou o tamanho). */
    private fun lerBytes(raf: RandomAccessFile, pos: Long, len: Int, max: Int): ByteArray? {
        if (len <= 0 || len > max) return null
        return runCatching {
            raf.seek(pos)
            val out = ByteArrayOutputStream(minOf(len, 1 shl 16))
            val chunk = ByteArray(64 * 1024)
            var total = 0
            while (total < len) {
                val n = raf.read(chunk, 0, minOf(chunk.size, len - total))
                if (n < 0) break
                out.write(chunk, 0, n)
                total += n
            }
            out.toByteArray()
        }.getOrNull()
    }
}
