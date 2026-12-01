package com.aotv.app.data.live

import org.json.JSONArray
import org.json.JSONObject

/**
 * Derivação do guia Xtream a partir das URLs de stream (Frente 1, itens 1.1 e
 * 1.2 — v1.52.0).
 *
 * Uma lista M3U do painel Xtream não declara `url-tvg` (ex.: a lista Ramys),
 * mas as URLs dos canais carregam as credenciais do painel — nos query params
 * (`username`/`password`, `user`/`pass`, `uname`/`pwd`) ou no caminho
 * (`/live/<user>/<pass>/<id>.ext`, ou, quando o último segmento é numérico —
 * o id do stream —, os dois segmentos anteriores). Com as credenciais dá p/
 * pedir o `xmltv.php` do próprio painel e o `get_short_epg` por `stream_id`.
 * Nada é inventado: sem credenciais extraíveis, sem descoberta.
 */
object XtreamEpg {

    /** Credenciais + base derivadas de uma URL de stream. [streamId] só quando o caminho revela. */
    data class Panel(val base: String, val user: String, val pass: String, val streamId: String = "")

    private val NUMERIC = Regex("^\\d{2,}$")

    /**
     * Extrai usuário/senha de qualquer URL Xtream. Query params primeiro
     * (`username`/`password`, `user`/`pass`, `uname`/`pwd`), depois caminho:
     * `/live/<user>/<pass>/…`, ou, quando o último segmento é numérico (id do
     * stream), os dois segmentos anteriores.
     */
    fun credentialsFromStreamUrl(url: String): Panel? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http", true)) return null
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return null
        val afterScheme = trimmed.substring(schemeEnd + 3)
        val authority = afterScheme.substringBefore('/').substringBefore('?')
        if (authority.isBlank()) return null
        val base = "${trimmed.substring(0, schemeEnd)}://$authority"
        val query = afterScheme.substringAfter('?', "").substringBefore('#')
        val path = afterScheme.substringBefore('?').substringBefore('#')

        // 1) Query params (qualquer ordem, chaves em qualquer caixa).
        if (query.isNotBlank()) {
            val params = query.split('&')
                .mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1] } }
                .toMap()
            val user = params["username"] ?: params["user"] ?: params["uname"]
            val pass = params["password"] ?: params["pass"] ?: params["pwd"]
            if (!user.isNullOrBlank() && !pass.isNullOrBlank()) {
                return Panel(base, dec(user), dec(pass), streamIdFromPath(path))
            }
        }

        // 2) Caminho /live/<user>/<pass>/<id>.<ext> — o padrão do painel.
        val segs = path.split('/').filter { it.isNotBlank() }
        val liveIdx = segs.indexOfFirst { it.equals("live", true) }
        if (liveIdx >= 0 && segs.size >= liveIdx + 3) {
            val user = segs[liveIdx + 1]
            val pass = segs[liveIdx + 2]
            val id = segs.getOrNull(liveIdx + 3)?.substringBefore('.') ?: ""
            if (user.isNotBlank() && pass.isNotBlank()) return Panel(base, dec(user), dec(pass), id)
        }

        // 3) Último segmento numérico (id do stream) → os dois anteriores.
        if (segs.size >= 3 && NUMERIC.matches(segs.last().substringBefore('.'))) {
            val user = segs[segs.size - 3]
            val pass = segs[segs.size - 2]
            val id = segs.last().substringBefore('.')
            if (user.isNotBlank() && pass.isNotBlank()) return Panel(base, dec(user), dec(pass), id)
        }
        return null
    }

    /** O id do stream no caminho, quando dá p/ ver (só segmento numérico vale). */
    private fun streamIdFromPath(path: String): String {
        val last = path.split('/').lastOrNull { it.isNotBlank() } ?: return ""
        val id = last.substringBefore('.')
        return id.takeIf { NUMERIC.matches(it) } ?: ""
    }

    private fun dec(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /**
     * Candidatos de guia do painel, na ordem de tentativa (Frente 1, item 1.1):
     * xmltv.php explícito, get.php type=xmltv e type=xml, e os "sem parâmetro
     * de senha" de cada um (alguns painéis aceitam só com a sessão do usuário).
     */
    fun xmltvCandidates(p: Panel): List<String> {
        val u = enc(p.user); val pw = enc(p.pass)
        return listOf(
            "${p.base}/xmltv.php?username=$u&password=$pw",
            "${p.base}/get.php?username=$u&password=$pw&type=xmltv",
            "${p.base}/get.php?username=$u&password=$pw&type=xml",
            "${p.base}/xmltv.php",
            "${p.base}/get.php?username=$u&password=$pw",
        ).distinct()
    }

    /** `player_api.php?action=get_short_epg&stream_id=<id>&limit=24` (1.2). */
    fun shortEpgUrl(p: Panel, streamId: String, limit: Int = 24): String? {
        if (p.user.isBlank() || p.pass.isBlank() || streamId.isBlank()) return null
        return "${p.base}/player_api.php?username=${enc(p.user)}&password=${enc(p.pass)}&action=get_short_epg&stream_id=${enc(streamId)}&limit=$limit"
    }

    /** Fallback sem `limit` (alguns painéis rejeitam o parâmetro). */
    fun shortEpgUrlNoLimit(p: Panel, streamId: String): String? {
        if (p.user.isBlank() || p.pass.isBlank() || streamId.isBlank()) return null
        return "${p.base}/player_api.php?username=${enc(p.user)}&password=${enc(p.pass)}&action=get_short_epg&stream_id=${enc(streamId)}"
    }

    /** Segundo fallback: `get_simple_data_table&stream_id=<id>`. */
    fun simpleTableUrl(p: Panel, streamId: String): String? {
        if (p.user.isBlank() || p.pass.isBlank() || streamId.isBlank()) return null
        return "${p.base}/player_api.php?username=${enc(p.user)}&password=${enc(p.pass)}&action=get_simple_data_table&stream_id=${enc(streamId)}"
    }

    /**
     * Resposta do `get_short_epg`: array de objetos com `title`,
     * `start_timestamp`/`stop_timestamp` (segundos) e, em alguns painéis,
     * `start`/`end` ("yyyy-MM-dd HH:mm:ss"). Só dado real — sem timestamps
     * válidos, o programa é descartado.
     */
    fun parseShortEpg(json: String, now: Long = System.currentTimeMillis()): List<LiveProgram> = runCatching {
        val a = JSONArray(json)
        val out = ArrayList<LiveProgram>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isEmpty()) continue
            val start = secMs(o.optString("start_timestamp"))
                .takeIf { it > 0 } ?: dateTimeMs(o.optString("start"))
            val stop = secMs(o.optString("stop_timestamp"))
                .takeIf { it > 0 } ?: dateTimeMs(o.optString("end"))
            if (start <= 0) continue
            // Painel às vezes manda janelas absurdas (0 stop): 3 h é o teto honesto.
            val safeStop = if (stop > start) stop else start + 3_600_000L
            out += LiveProgram(start, safeStop, title, o.optString("description").take(400))
        }
        out.filter { it.stop > now - 48 * 3_600_000L }.sortedBy { it.start }.distinctBy { it.start }
    }.getOrDefault(emptyList())

    /**
     * Resposta do `get_simple_data_table`: {"data": [["título", "início",
     * "fim", "descrição"], …]} com datas "yyyy-MM-dd HH:mm:ss".
     */
    fun parseSimpleDataTable(json: String, now: Long = System.currentTimeMillis()): List<LiveProgram> = runCatching {
        val data = JSONObject(json).optJSONArray("data") ?: return emptyList()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val out = ArrayList<LiveProgram>(data.length())
        for (i in 0 until data.length()) {
            val row = data.optJSONArray(i) ?: continue
            val title = row.optString(0).trim()
            if (title.isEmpty()) continue
            val start = runCatching { fmt.parse(row.optString(1))?.time ?: 0L }.getOrDefault(0L)
            val stop = runCatching { fmt.parse(row.optString(2))?.time ?: 0L }.getOrDefault(0L)
            if (start <= 0) continue
            out += LiveProgram(start, if (stop > start) stop else start + 3_600_000L, title, row.optString(3).take(400))
        }
        out.filter { it.stop > now - 48 * 3_600_000L }.sortedBy { it.start }.distinctBy { it.start }
    }.getOrDefault(emptyList())

    private fun secMs(s: String): Long = s.trim().toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 0L

    private fun dateTimeMs(s: String): Long {
        if (s.isBlank()) return 0L
        return runCatching {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            fmt.parse(s.trim())?.time ?: 0L
        }.getOrDefault(0L)
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
