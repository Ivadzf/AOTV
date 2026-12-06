package com.aotv.app.ui.movies

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * CinemaOS 17 (lote v1.54.0) — capítulos MKV no caminho do ExoPlayer.
 *
 * O extrator Matroska da Media3 1.6.0 NÃO expõe os capítulos do container
 * (no mpv eles vêm das propriedades `chapter-list/N/...`, ver
 * [MpvPlayer.readChapters]). Aqui o começo do arquivo (os elementos de
 * metadados vivem no início do Segment, antes dos Clusters) é lido e o
 * elemento `Chapters` é parseado direto do EBML — o mesmo papel do
 * MatroskaChapterParser do CinemaOS. Os capítulos alimentam os MESMOS
 * marcadores de progresso que o mpv já usa ([PlayerSession.progressMarkers]
 * via [PlayerSession.mpvChapters]).
 *
 * Limites honestos: só o começo do arquivo (padrão 3 MB) — Matroska sem
 * Chapters nos primeiros bytes não tem capítulos lidos; título vazio vira
 * "" (a barra mostra "Capítulo N", igual ao mpv); ChapterAtom aninhado
 * (capítulo dentro de capítulo) é pulado — valem os de topo; nunca lança.
 */
object MatroskaChapters {

    /** O URL aponta para um Matroska? (caminho, sem query, termina .mkv/.mka) */
    fun isMkvUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val path = url.substringBefore('?').substringBefore('#')
        return path.endsWith(".mkv", ignoreCase = true) || path.endsWith(".mka", ignoreCase = true)
    }

    /**
     * Lê o começo do arquivo ([maxBytes], padrão 3 MB). HTTP(S) usa Range
     * (o servidor pode ignorar e mandar tudo — o leitor corta no teto);
     * `file://` (download local) lê direto. Null quando não dá p/ ler.
     */
    suspend fun headBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = 3 * 1024 * 1024,
    ): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            when {
                url.startsWith("file://") -> {
                    val f = File(java.net.URI(url).path)
                    if (!f.exists() || f.length() == 0L) null
                    else f.inputStream().use { it.readUpTo(maxBytes) }
                }
                url.startsWith("http", true) -> {
                    val b = okhttp3.Request.Builder().url(url)
                    headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) b.header(k, v) }
                    b.header("Range", "bytes=0-${maxBytes - 1}")
                    com.aotv.app.data.remote.AppDns.mediaClient.newCall(b.build()).execute().use { r ->
                        if (!r.isSuccessful) null
                        else r.body?.byteStream()?.use { it.readUpTo(maxBytes) }
                    }
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun InputStream.readUpTo(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 1 shl 20))
        val chunk = ByteArray(64 * 1024)
        var total = 0
        while (total < maxBytes) {
            val n = read(chunk, 0, minOf(chunk.size, maxBytes - total))
            if (n < 0) break
            out.write(chunk, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    /**
     * Parseia os capítulos do começo de um Matroska. Dados truncados ou
     * malformados devolvem o que deu p/ ler (pode ser vazio) — nunca lança.
     */
    fun parse(data: ByteArray): List<MpvChapter> {
        val out = ArrayList<MpvChapter>()
        if (data.size < 8) return out
        runCatching { scan(Rd(data, 0, data.size), data.size.toLong(), 0, out) }
        return out.sortedBy { it.timeMs }
    }

    // ── EBML: ID (VINT com marcadores) e tamanho (VINT sem marcadores) ──

    private const val UNKNOWN_SIZE = -1L

    /** Tamanho inválido/cortado — o caminho abandona o nível atual. */
    private const val BAD_SIZE = -2L

    /** IDs EBML usados no caminho Segment → Chapters → ChapterAtom. */
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_EDITION_ENTRY = 0x45B9L
    private const val ID_CHAPTER_ATOM = 0xB6L
    private const val ID_CHAPTER_TIME_START = 0x91L
    private const val ID_CHAPTER_DISPLAY = 0x80L
    private const val ID_CHAP_STRING = 0x86L

    /** Elementos mestres por dentro dos quais vale descer (o resto é pulado). */
    private val DESCEND = setOf(
        0x1A45DFA3L, // EBML header
        ID_SEGMENT,
        0x114D9B74L, // SeekHead
        0x1549A966L, // Info
        0x1654AE6BL, // Tracks
        ID_CHAPTERS,
        ID_EDITION_ENTRY,
    )

    private class Rd(val b: ByteArray, var p: Int, val end: Int) {
        val left: Long get() = (end - p).toLong()
        fun u8(): Int = if (p < end) b[p++].toInt() and 0xFF else -1

        /** ID EBML (1–4 bytes; os bits 1 à esquerda dizem o comprimento). */
        fun id(): Long {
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

        /** Tamanho VINT (1–8 bytes; os bits marcadores NÃO fazem parte do valor). */
        fun size(): Long {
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
            // Todos os bits de valor setados = tamanho desconhecido (vai até o fim do pai).
            val allOnes = (1L shl (7 * len)) - 1
            return if (v == allOnes) UNKNOWN_SIZE else v
        }

        /** Uint little-endian big (EBML); lê até [maxBytes] bytes. */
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

    /** Caminha pelos filhos de um elemento mestre. */
    private inline fun walk(r: Rd, end: Long, onElement: (id: Long, bodyStart: Int, bodyEnd: Long) -> Unit) {
        while (r.p < end && r.left > 0) {
            val id = r.id()
            if (id < 0) return
            val sz = r.size()
            if (sz == BAD_SIZE) return
            val bodyStart = r.p
            val bodyEnd = if (sz == UNKNOWN_SIZE) end else minOf(end, bodyStart + sz)
            onElement(id, bodyStart, bodyEnd)
            if (r.p < bodyEnd) r.p = bodyEnd.toInt()
        }
    }

    private fun scan(r: Rd, end: Long, depth: Int, out: MutableList<MpvChapter>) {
        if (depth > 6) return
        walk(r, end) { id, bodyStart, bodyEnd ->
            when {
                id == ID_CHAPTERS -> readChapters(Rd(r.b, bodyStart, bodyEnd.toInt()), bodyEnd, out)
                id in DESCEND -> scan(r, bodyEnd, depth + 1, out)
                // Cluster, Cues, Attachments etc.: o corpo é pulado inteiro.
            }
        }
    }

    private fun readChapters(r: Rd, end: Long, out: MutableList<MpvChapter>) {
        walk(r, end) { id, bodyStart, bodyEnd ->
            if (id == ID_EDITION_ENTRY) {
                readEdition(Rd(r.b, bodyStart, bodyEnd.toInt()), bodyEnd, out)
            }
        }
    }

    private fun readEdition(r: Rd, end: Long, out: MutableList<MpvChapter>) {
        walk(r, end) { id, bodyStart, bodyEnd ->
            if (id == ID_CHAPTER_ATOM) {
                readChapterAtom(Rd(r.b, bodyStart, bodyEnd.toInt()), bodyEnd, out)
            }
        }
    }

    /** ChapterAtom de TOPO: tempo + título. ChapterAtom aninhado é pulado. */
    private fun readChapterAtom(r: Rd, end: Long, out: MutableList<MpvChapter>) {
        var timeMs = -1L
        var title = ""
        walk(r, end) { id, bodyStart, bodyEnd ->
            when (id) {
                ID_CHAPTER_TIME_START -> {
                    // Nanosegundos → ms.
                    timeMs = Rd(r.b, bodyStart, bodyEnd.toInt()).uint().let { if (it > 0) it / 1_000_000L else 0L }
                }
                ID_CHAPTER_DISPLAY -> {
                    if (title.isEmpty()) title = readChapString(Rd(r.b, bodyStart, bodyEnd.toInt()), bodyEnd)
                }
                // ChapterAtom aninhado, ChapProcess, ChapLanguage etc.: pula.
            }
        }
        if (timeMs >= 0) out += MpvChapter(title, timeMs)
    }

    private fun readChapString(r: Rd, end: Long): String {
        var found = ""
        walk(r, end) { id, bodyStart, bodyEnd ->
            if (id == ID_CHAP_STRING && found.isEmpty()) {
                val len = (bodyEnd - bodyStart).toInt().coerceAtLeast(0)
                found = if (len == 0) "" else String(r.b, bodyStart, len, Charsets.UTF_8)
            }
        }
        return found
    }
}
