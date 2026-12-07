package com.aotv.app.data.live

/**
 * OwnTV 3/4 (lote v1.54.0) — AJUSTES POR FONTE (por playlist).
 *
 * A [LiveSource] ganhou campos de ajuste que valem para TODOS os canais
 * dela (antes o ajuste era só global). O que a fonte da lista manda
 * (headers do #EXTINF) SEMPRE vence o ajuste da fonte — o ajuste só
 * PREENCHE o que falta. Funções puras (sem Android/org.json) p/ os
 * testes de unidade.
 */
object LiveSourceTuning {

    /**
     * Headers finais do canal: os da lista vencem; o User-Agent e o
     * Referer configurados na FONTE entram só quando o canal não trouxe
     * o próprio ("" ou ausente). Mapa sem chaves vazias.
     */
    fun headersFor(
        channelHeaders: Map<String, String>,
        sourceUserAgent: String,
        sourceReferer: String,
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        channelHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) out[k] = v }
        if (out["User-Agent"].isNullOrBlank() && sourceUserAgent.isNotBlank()) out["User-Agent"] = sourceUserAgent.trim()
        if (out["Referer"].isNullOrBlank() && sourceReferer.isNotBlank()) out["Referer"] = sourceReferer.trim()
        return out
    }

    /**
     * "Desistir após, por fonte": prazo em ms p/ o PRIMEIRO quadro.
     * null = usa o padrão do app (sem prazo próprio). Valor inválido
     * (≤ 0) = padrão.
     */
    fun tuneTimeoutMs(tuneTimeoutSecs: Int): Long? =
        if (tuneTimeoutSecs > 0) tuneTimeoutSecs * 1000L else null

    /**
     * Correção do relógio do CATCH-UP por fonte (minutos; positiva
     * adianta, negativa atrasa). Início e fim deslocam JUNTOS — a
     * duração do programa (e do slider) fica igual.
     */
    fun catchupShifted(startSec: Long, stopSec: Long, offsetMin: Int): Pair<Long, Long> {
        if (offsetMin == 0) return startSec to stopSec
        val d = offsetMin * 60L
        return (startSec + d) to (stopSec + d)
    }
}
