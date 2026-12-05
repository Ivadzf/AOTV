package com.aotv.app.data.live

/**
 * FIDAL 5 (lote v1.54.0) — prioridade das fontes do guia. O AOTV já juntava
 * várias fontes XMLTV (x-tvg-url das listas + epgUrl manual), mas sem ordem:
 * vencia a lista com MAIS programas. Agora o usuário ordena (subir/descer nas
 * Configurações) e a que está MAIS ACIMA vence quando duas fontes listam o
 * mesmo canal (mesma regra do OwnTV `settings_epg_sources_priority`).
 *
 * FIDAL 7 (lote v1.54.0) — modos de atualização automática do guia
 * (OwnTV `EpgAutoRefresh`: OFF / STARTUP / desatualizado / intervalo /
 * manual), no lugar do inteiro "a cada N horas" que era a única opção.
 */
object EpgFeeds {

    /**
     * Ordem de DOWNLOAD dos feeds: os salvos (na ordem salva) primeiro,
     * depois os que ainda não são conhecidos na ordem de chegada. Sem ordem
     * salva, a ordem de chegada vale (comportamento de antes).
     */
    fun ordered(urls: List<String>, saved: List<String>): List<String> {
        val out = mutableListOf<String>()
        saved.forEach { s -> if (urls.any { it == s } && s !in out) out += s }
        urls.forEach { u -> if (u !in out) out += u }
        return out
    }

    /** União que LEMBRA os feeds conhecidos: salvos + novos, sem repetir. */
    fun remembered(urls: List<String>, saved: List<String>): List<String> {
        val out = mutableListOf<String>()
        saved.forEach { s -> if (s.isNotBlank() && s !in out) out += s }
        urls.forEach { u -> if (u.isNotBlank() && u !in out) out += u }
        return out
    }

    /**
     * Junção por PRIORIDADE: canal por canal, vence o PRIMEIRO feed (na
     * ordem dada) que trouxe programas para ele. Feed sem o canal não bloqueia
     * — o seguinte cobre. Diferente do critério antigo ("mais programas
     * vencem"), que não dava controle ao usuário.
     */
    fun mergePorPrioridade(
        feeds: List<Map<String, List<LiveProgram>>>,
    ): Map<String, List<LiveProgram>> {
        val out = HashMap<String, List<LiveProgram>>()
        for (feed in feeds) {
            for ((ch, progs) in feed) {
                if (progs.isEmpty()) continue
                if (out[ch] == null) out[ch] = progs
            }
        }
        return out
    }

    /** Rótulo do feed p/ a lista de prioridade: host da URL (caminho cortado). */
    fun hostOf(url: String): String = runCatching {
        java.net.URI(url).host ?: url.substringBefore('/')
    }.getOrNull() ?: url.substringBefore('/')
}

/** Modos da atualização automática do guia (FIDAL 7, lote v1.54.0). */
enum class EpgRefreshMode(val id: Int) {
    /** A cada N horas (o comportamento de sempre — padrão, compatível). */
    INTERVAL(0),
    /** Nunca atualiza sozinho; só o botão "Atualizar agora" força. */
    OFF(1),
    /** Uma vez por abertura do app, depois não insiste. */
    STARTUP(2),
    /** Intervalo OU quando os dados estão acabando (o fim da janela chega perto). */
    STALE(3),
    /** Igual a desligada — explícito p/ quem só usa o botão. */
    MANUAL(4),
}

fun epgRefreshModeFrom(id: Int): EpgRefreshMode =
    EpgRefreshMode.entries.firstOrNull { it.id == id } ?: EpgRefreshMode.INTERVAL
