package com.aotv.app.data.recordings

/**
 * Reserva de conexão (OwnTV item 14, lote v1.54.0 — "Manter uma conexão livre
 * para assistir"): antes de gravar, o serviço pergunta ao provedor Xtream
 * (`player_api.php`, o mesmo endpoint que a tela de fontes já lê) quantas
 * conexões estão em uso; se a gravação tomaria a ÚLTIMA conexão livre, ela
 * falha com o motivo — assistir vale mais que gravar.
 *
 * FAIL-OPEN (documentado, de propósito): provedor que não responde, rede fora
 * ou resposta ilegível → grava do mesmo jeito. Travar uma gravação sem saber
 * o estado real seria pior (a gravação é re-agendável, o jogo não volta).
 * Fonte que não é Xtream não tem conta a perguntar → grava também.
 *
 * PARTE PURA (testável): [hostDe], [casaFonte], [avaliar] e [fontesDe] não
 * tocam rede — a chamada HTTP fica no [RecordingService].
 */
object ConnectionReserve {

    /** O que o serviço precisa de uma fonte Xtream (lida das prefs "aotv_live"). */
    data class FonteXtream(val server: String, val user: String, val pass: String)

    /** Host da URL (minúscula, sem porta); null quando a URL não é http(s) válida. */
    fun hostDe(url: String): String? = runCatching {
        java.net.URI(url.trim()).host?.lowercase()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * A fonte Xtream que serve o canal: host do servidor IGUAL ao host da URL
     * do canal. null = o canal não vem de nenhuma conta Xtream conhecida (M3U,
     * Stalker, addon ou Xtream fora da lista) — nada a perguntar.
     */
    fun casaFonte(url: String, fontes: List<FonteXtream>): FonteXtream? {
        val host = hostDe(url) ?: return null
        return fontes.firstOrNull { f -> hostDe(f.server) == host }
    }

    /**
     * O veredito: null = pode gravar (não declarou limite, ou ainda sobra UMA
     * conexão livre DEPOIS de a gravação tomar a dela); não-null = o motivo
     * legível da recusa (vai no erro da gravação e na notificação de falha).
     *
     * A reserva é ESTRITA (é o que a evidência promete: "deixa uma das
     * conexões livre, para que sempre haja uma para assistir"): só grava se,
     * depois da gravação, ainda restar uma conexão. Conta de 1 conexão com a
     * reserva ligada não grava nunca — o motivo diz p/ desligar a reserva.
     */
    fun avaliar(maxConnections: Int, activeConnections: Int): String? {
        if (maxConnections <= 0) return null
        // Depois da gravação: activeConnections + 1 em uso; precisa sobrar 1.
        if (activeConnections + 1 <= maxConnections - 1) return null
        return "Reserva de conexão: o provedor está em $activeConnections de $maxConnections " +
            "conexões em uso — a gravação não começou para deixar uma conexão livre para assistir. " +
            "Para gravar em todas, desligue \"Manter uma conexão livre\" em Downloads → Gravações"
    }

    /**
     * Fontes Xtream do JSON `"sources"` das prefs "aotv_live" (o MESMO formato
     * que o LiveTvRepository grava — campos `type`, `server`, `user`, `pass`).
     * Ilegível ou sem Xtream → lista vazia (fail-open).
     */
    fun fontesDe(json: String): List<FonteXtream> = runCatching {
        val a = org.json.JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("type") != "XTREAM") return@mapNotNull null
            val server = o.optString("server")
            val user = o.optString("user")
            val pass = o.optString("pass")
            if (server.isBlank() || user.isBlank()) return@mapNotNull null
            FonteXtream(server, user, pass)
        }
    }.getOrDefault(emptyList())
}
