package com.aotv.app.data.live

/**
 * FIDAL 5 (lote v1.54.0) — sugestões de correspondência do Assign EPG
 * (OwnTV `EpgMatchSuggestion` com accept/dismiss). O ranqueamento por
 * semelhança já existe no gerenciar canais (score 0–100); a sugestão é a
 * melhor escolha com score ALTO apresentada com "aceitar / dispensar" —
 * dispensada não volta.
 */
object EpgMatch {
    /** Score mínimo p/ sugerir (nome igual depois da limpeza = 100, dentro do outro = 80). */
    const val MIN_SCORE = 80

    /** Chave de dispensa (canal + guia): a mesma sugestão não volta pro mesmo canal. */
    fun dismissKey(channelId: String, epgId: String): String = "$channelId|$epgId"

    /** A escolha pode ser sugerida? Score alto e não dispensada antes. */
    fun suggestible(score: Int, channelId: String, epgId: String, dismissed: Set<String>): Boolean =
        score >= MIN_SCORE && dismissKey(channelId, epgId) !in dismissed
}
