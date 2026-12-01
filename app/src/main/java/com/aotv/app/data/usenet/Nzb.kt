package com.aotv.app.data.usenet

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.Reader

/**
 * NZB (Frente 4, item 4.1, v1.52.0) — o XML que o indexador Newznab entrega
 * com a lista de artigos NNTP de um release. O app NÃO monta programação nem
 * busca feed de terceiros: o NZB vem do indexador que o próprio usuário
 * cadastrou em Configurações (nada embutido).
 *
 * Regra dura da Frente 4 (JOTV 1.0.28): RAR comprimido ou com senha não toca
 * (mesma limitação do JOTV). O parser aceita só NZB de ARQUIVO ÚNICO —
 * coleção de partes (.rar/.r00/…) é recusada com motivo, nunca tocada pela
 * metade.
 */
data class NzbSegment(
    /** Message-ID completo do artigo ("\<abc@group\>"). */
    val msgId: String,
    /** Grupo onde o artigo vive. */
    val group: String,
    /** Tamanho em bytes DECODIFICADO (o atributo bytes do NZB é o do dado yEnc puro). */
    val bytes: Long,
    /** Ordem do artigo no arquivo (1, 2, 3…). */
    val number: Int,
)

data class NzbFile(
    /** Nome do arquivo (subject yEnc "name=…" ou o próprio subject). */
    val name: String,
    val segments: List<NzbSegment>,
) {
    val size: Long get() = segments.sumOf { it.bytes }
    /** Offsets ACUMULADOS: segment i começa em starts[i] no arquivo final. */
    val starts: LongArray by lazy {
        LongArray(segments.size).also { out ->
            var off = 0L
            for (i in segments.indices) { out[i] = off; off += segments[i].bytes }
        }
    }
    /** Índice do segmento que contém o byte [offset] do arquivo final. */
    fun segmentAt(offset: Long): Int {
        // Busca binária em starts (ordenado por construção).
        var lo = 0; var hi = segments.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val s = starts[mid]
            val e = s + segments[mid].bytes
            if (offset < s) hi = mid - 1
            else if (offset >= e) lo = mid + 1
            else return mid
        }
        return segments.size - 1
    }
}

data class Nzb(val name: String, val files: List<NzbFile>) {
    val totalSize: Long get() = files.sumOf { it.size }
    /** O motor só toca NZB de arquivo único — coleção RAR é recusada com motivo. */
    val singleFile: NzbFile? get() = files.singleOrNull()
}

object NzbParser {

    private val RAR_PART = Regex("""\.(rar|r\d\d|part\d+|s\d\d)$""", RegexOption.IGNORE_CASE)
    // Correção (v1.52.0, rodada 2): a raw string antiga terminava em 4 aspas
    // seguidas ("\"\"\"\""). Compila (o Kotlin fecha a raw no ÚLTIMO triple-
    // quote, a aspa excedente é conteúdo), mas é ambígua de ler e de auditar
    // — trocada por string comum com escapes, mesmo regex, zero dúvida.
    private val NAME_IN_SUBJECT = Regex("name\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)

    /**
     * Arquivo é coleção RAR (item 4.1): rejeita com motivo legível — o
     * usuário vê POR QUE a fonte não toca, e o app nunca baixa GBs à toa.
     */
    fun rarReason(nzb: Nzb): String? {
        if (nzb.files.size > 1) return "Coleção RAR (${nzb.files.size} partes) — o app toca só arquivo único da Usenet"
        val name = nzb.files.firstOrNull()?.name.orEmpty()
        if (RAR_PART.containsMatchIn(name)) return "Arquivo RAR — RAR comprimido ou com senha não toca (mesma limitação do JOTV)"
        return null
    }

    fun parse(reader: Reader): Nzb {
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(reader)
        val files = mutableListOf<NzbFile>()
        var curName = ""
        var curSegments = mutableListOf<NzbSegment>()
        var inFile = false
        var inSegments = false
        var inSegment = false
        var segGroup = ""; var segBytes = 0L; var segNumber = 0; var segText = ""

        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "file" -> { inFile = true; curName = subjectName(p.getAttributeValue(null, "subject")); curSegments = mutableListOf() }
                    "segments" -> inSegments = true
                    "segment" -> {
                        inSegment = true
                        segGroup = p.getAttributeValue(null, "group").orEmpty()
                        segBytes = p.getAttributeValue(null, "bytes")?.toLongOrNull() ?: 0L
                        segNumber = p.getAttributeValue(null, "number")?.toIntOrNull() ?: 0
                        segText = ""
                    }
                }
                XmlPullParser.TEXT -> if (inSegment) segText += p.text
                XmlPullParser.END_TAG -> when (p.name) {
                    "segment" -> {
                        inSegment = false
                        val msgId = segText.trim()
                        if (msgId.isNotBlank() && segBytes > 0) {
                            curSegments.add(NzbSegment(msgId, segGroup, segBytes, segNumber))
                        }
                    }
                    "segments" -> inSegments = false
                    "file" -> {
                        inFile = false
                        if (curSegments.isNotEmpty()) {
                            files.add(NzbFile(curName.ifBlank { "release" }, curSegments.sortedBy { it.number }))
                        }
                    }
                }
            }
        }
        return Nzb(files.firstOrNull()?.name.orEmpty(), files)
    }

    /** Nome do arquivo: `name="…"` do subject yEnc; senão o subject limpo. */
    fun subjectName(subject: String?): String {
        val s = subject.orEmpty()
        return NAME_IN_SUBJECT.find(s)?.groupValues?.get(1)
            ?: s.substringBeforeLast("(1/").trim().ifBlank { s.trim() }
    }
}
