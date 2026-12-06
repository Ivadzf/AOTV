// ─── ui/movies/AutoSkipTypes.kt (lote 10, v1.54.0 — CinemaOS item 26) ───
// Escolher QUAIS segmentos o pulo automático pode pular. Até aqui o toggle
// do pulo automático valia para tudo: abertura E encerramento juntos. A
// referência escolhe por tipo (`autoSkipSegmentTypes`); aqui é o mesmo
// mecanismo em duas peças: o toggle geral liga o mecanismo (como antes) e
// cada tipo (abertura/encerramento) liga ou desliga a sua regra.
//
// Persistido como CSV na pref por perfil `pref_player_auto_skip_types`
// ("intro,outro" = os dois, comportamento de quem nunca mexeu; "" = nenhum
// marcado — o pulo automático fica ligado mas nunca pula, sem reativar por
// conta própria).
package com.aotv.app.ui.movies

object AutoSkipTypes {
    const val INTRO = "intro"
    const val OUTRO = "outro"
    val TODOS = setOf(INTRO, OUTRO)

    /** CSV → conjunto só com os tipos conhecidos (desconhecido sai). Branco = nenhum. */
    fun parse(csv: String): Set<String> =
        csv.split(',').map { it.trim().lowercase() }.filter { it in TODOS }.toSet()

    /** Conjunto → CSV canônico na ordem fixa (intro, outro). */
    fun serialize(types: Set<String>): String =
        listOf(INTRO, OUTRO).filter { it in types }.joinToString(",")

    /** Liga/desliga um tipo no conjunto, devolvendo o conjunto novo (puro). */
    fun alternar(types: Set<String>, tipo: String): Set<String> =
        if (tipo in types) types - tipo else types + tipo
}
