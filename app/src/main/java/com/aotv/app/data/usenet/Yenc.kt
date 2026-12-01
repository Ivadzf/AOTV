package com.aotv.app.data.usenet

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32

/**
 * yEnc (Frente 4, item 4.1, v1.52.0) — a codificação padrão dos artigos NNTP
 * binários. O decoder:
 *  - ignora linhas `=ybegin` / `=ypart` / `=yend` (metadados);
 *  - desloca cada byte −42 (yEnc "shift");
 *  - trata o escape `=` (0x3D): o byte seguinte sofre −64 no lugar de −42;
 *  - descarta CR/LF (não fazem parte do dado).
 *
 * Quando o `=yend` declara crc32, o dado decodificado é conferido — artigo
 * corrompido falha com motivo e nunca entra no stream (dado honesto).
 */
object Yenc {

    class CorruptedException(msg: String) : IOException(msg)

    /**
     * Decodifica [input] (corpo do artigo) p/ [out]. Retorna bytes escritos.
     * [checkCrc] = conferir contra o crc32 do `=yend` (quando declarado).
     */
    fun decode(input: InputStream, out: OutputStream, checkCrc: Boolean = true): Long {
        val crc = CRC32()
        val line = LineReader(input)
        val buf = ByteArray(64 * 1024)
        var written = 0L
        var crcExpected = -1L
        var ybeginSize = -1L
        while (true) {
            val l = line.readLine() ?: break
            val s = String(l, Charsets.ISO_8859_1)
            if (s.startsWith("=ybegin")) {
                Regex("""size=(\d+)""").find(s)?.groupValues?.get(1)?.toLongOrNull()?.let { ybeginSize = it }
                continue
            }
            if (s.startsWith("=yend")) {
                crcExpected = Regex("""crc32=([0-9a-fA-F]+)""").find(s)?.groupValues?.get(1)?.toLongOrNull(16) ?: -1L
                continue
            }
            if (s.startsWith("=y")) continue // =ypart e variações
            val n = decodeLine(l, buf, out)
            written += n
            if (checkCrc && n > 0) crc.update(buf, 0, n)
        }
        if (written == 0L) throw CorruptedException("Artigo vazio na Usenet")
        // Tamanho declarado no =ybegin tem que bater (dado truncado não entra).
        if (ybeginSize > 0 && written != ybeginSize) {
            throw CorruptedException("Artigo truncado: $written de $ybeginSize bytes")
        }
        if (checkCrc && crcExpected >= 0 && crc.value != crcExpected.toUnsigned()) {
            throw CorruptedException("CRC32 não bate (artigo corrompido no servidor)")
        }
        return written
    }

    private fun Long.toUnsigned(): Long = this and 0xFFFFFFFFL

    private fun decodeLine(line: ByteArray, buf: ByteArray, out: OutputStream): Int {
        var n = 0
        var i = 0
        while (i < line.size) {
            val b = line[i].toInt() and 0xFF
            if (b == 0x0D || b == 0x0A) { i++; continue }
            if (b == 0x3D && i + 1 < line.size) {
                buf[n++] = (((line[i + 1].toInt() and 0xFF) - 64) and 0xFF).toByte()
                i += 2
            } else {
                buf[n++] = ((b - 42) and 0xFF).toByte()
                i++
            }
        }
        if (n > 0) out.write(buf, 0, n)
        return n
    }

    /** Lê linhas cruas (bytes) de um InputStream. */
    private class LineReader(private val input: InputStream) {
        private val buf = ByteArray(64 * 1024)
        private var pos = 0
        private var len = 0

        fun readLine(): ByteArray? {
            val out = java.io.ByteArrayOutputStream(512)
            while (true) {
                if (pos >= len) {
                    len = input.read(buf)
                    pos = 0
                    if (len < 0) return if (out.size() > 0) out.toByteArray() else null
                }
                while (pos < len) {
                    val b = buf[pos++]
                    if (b == 0x0A.toByte()) return out.toByteArray()
                    out.write(b.toInt())
                }
            }
        }
    }
}
