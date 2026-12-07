package com.aotv.app.data.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Portal Stalker (Ministra) — FIDALGO, lote v1.54.0. "Stalker completo (MAC,
 * serial, device IDs, assinatura, handshake)": o app fala o protocolo do
 * portal que os receptores MAG/Ministra falam, e a fonte guarda a identidade
 * do aparelho (tabela `sources` com `stalkerSerialNumber`, `stalkerDeviceId`,
 * `stalkerSignature`).
 *
 * Como funciona o protocolo (o básico que TODOS os portais Ministra falam):
 *
 * 1. HANDSHAKE — `GET {portal}/portal.php?type=stb&action=handshake` com o
 *    cookie `mac=…` (a identidade do aparelho). O portal devolve
 *    `{"js":{"token":"…"}}`; o token vai no cookie das chamadas seguintes.
 * 2. CANAIS — `GET …/portal.php?type=itv&action=get_all_channels` (e
 *    `get_genres` p/ os nomes das categorias) com `mac` + `token`. Cada canal
 *    traz `name`, `num`, `logo`, `tv_genre_id` e o `cmd` (ex.:
 *    "ffmpeg http://…").
 * 3. LINK — `GET …/portal.php?type=itv&action=create_link&cmd={cmd}` com o
 *    token: devolve `{"js":{"cmd":"ffmpeg http://…"}}` — o prefixo ("ffmpeg",
 *    "auto", "vlc") sai e a URL direta toca no player.
 *
 * Os campos OPCIONAIS da identidade (`sn` serial, `device_id`, `device_id2`,
 * `signature`) vão junto no cookie quando o usuário preenche — portais que
 * amarram a conta a um aparelho específico exigem; os que aceitam qualquer
 * MAC funcionam só com o MAC.
 *
 * O MAC em branco é GERADO no cadastro (faixa 00:1A:79 da Infomir, SecureRandom)
 * e fica SALVO na fonte — estável entre atualizações, como um aparelho de
 * verdade. Sem isso, cada atualização de listas mudaria o MAC e o portal
 * veria um aparelho novo a cada vez.
 *
 * Limites honestos (documentados, não inventados):
 * - O `cmd` cru NÃO toca: a URL direta sai do `create_link` na hora de tocar
 *   (mesma ideia do canal de addon — resolve antes de abrir o player).
 * - Guia: o EPG curto do portal (`get_short_epg`, por canal) NÃO entra neste
 *   lote — o guia segue o XMLTV extra (campo "Guia XMLTV" da fonte, igual às
 *   listas M3U).
 * - VOD do portal não entra (só TV ao vivo).
 * - Catch-up/timeshift do portal não entram (sem `create_link` para o tempo
 *   passado — os portais variam demais no comando).
 */

/** Identidade do aparelho perante o portal. Campos vazios = o portal não exige. */
data class StalkerCredentials(
    /** Base do portal, ex. "http://portal.exemplo.com/c" (sem /portal.php). */
    val portal: String,
    /** MAC do "aparelho" (00:1A:79:…). Obrigatório — gerado se o usuário não trouxer. */
    val mac: String,
    /** Nº de série (`sn`). */
    val serial: String = "",
    val deviceId: String = "",
    val deviceId2: String = "",
    /** Assinatura (`signature`). */
    val signature: String = "",
)

/** Um canal do portal, do jeito que `get_all_channels` trouxe. */
data class StalkerChannel(
    val id: String,
    val name: String,
    val number: Int,
    val logo: String,
    val genre: String,
    /** Comando cru do portal (ex.: "ffmpeg http://…") — vira o `url` do canal. */
    val cmd: String,
)

object StalkerPortal {

    /** User-Agent de receptor MAG (portais recusam UA estranho no handshake). */
    const val MAG_USER_AGENT = "Model: MAG250; Link: Wireless"

    /** Prefixos que o portal põe na frente da URL real no `cmd`. */
    private val CMD_PREFIXES = listOf("ffmpeg ", "auto ", "vlc ", "av ")

    /** Prefixo de MAC da Infomir (receptores MAG de verdade). */
    private const val MAC_PREFIX = "00:1A:79"

    private val random = SecureRandom()

    /** Gera um MAC na faixa MAG (00:1A:79:XX:XX:XX). */
    fun newMac(): String = buildString {
        append(MAC_PREFIX)
        repeat(3) {
            append(':')
            append("%02X".format(random.nextInt(256)))
        }
    }

    /** Confere o formato XX:XX:XX:XX:XX:XX (hex, 6 pares). */
    fun macValida(mac: String): Boolean =
        Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$").matches(mac.trim())

    /**
     * Normaliza o endereço do portal: aceita com ou sem esquema, corta o
     * que vier depois do portal (…/portal.php, …/server/load.php) e devolve
     * a base sem barra final. null = endereço vazio ou inválido.
     */
    fun normalizePortal(input: String): String? {
        val raw = input.trim().ifBlank { return null }
        val withScheme = if ("://" in raw) raw else "http://$raw"
        val base = withScheme
            .substringBefore("/portal.php")
            .substringBefore("/server/load.php")
            .trimEnd('/')
        return base.takeIf { Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(it) }
    }

    /** Cookie de identidade: `mac` sempre; `token` e a identidade extra quando existem. */
    fun cookieOf(c: StalkerCredentials, token: String?): String = buildString {
        append("mac=").append(c.mac.trim())
        append("; stb_lang=en; timezone=America/Sao_Paulo")
        token?.takeIf { it.isNotBlank() }?.let { append("; token=").append(it) }
        c.serial.trim().takeIf { it.isNotBlank() }?.let { append("; sn=").append(it) }
        c.deviceId.trim().takeIf { it.isNotBlank() }?.let { append("; device_id=").append(it) }
        c.deviceId2.trim().takeIf { it.isNotBlank() }?.let { append("; device_id2=").append(it) }
        c.signature.trim().takeIf { it.isNotBlank() }?.let { append("; signature=").append(it) }
    }

    /** URL de uma ação do portal, com o `JsHttpRequest=1-xml` que o portal espera. */
    fun urlOf(portal: String, type: String, action: String, extra: String = ""): String =
        "${portal.trimEnd('/')}/portal.php?type=$type&action=$action&JsHttpRequest=1-xml$extra"

    // ── Parsers puros (testados sem rede) ──

    /**
     * Token do handshake (`js.token`). null quando não veio — aí o motivo
     * real (erro do portal, corpo estranho) vai na mensagem de quem chama.
     */
    fun parseToken(json: String): String? = runCatching {
        val o = JSONObject(json)
        o.optJSONObject("js")?.optString("token")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Texto de erro que o portal mandou no corpo (`error` de 1º nível), quando houver. */
    fun portalError(json: String): String? = runCatching {
        val o = JSONObject(json)
        o.optString("error")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Canais de `get_all_channels`: `js.data` (objeto) ou `js` direto (array,
     * em alguns portais). Sem `js`, sem `data` ou canal sem `cmd` — fica de
     * fora (o mesmo espírito dos parsers da lista: linha sem o essencial,
     * não é canal).
     */
    fun parseChannels(json: String, genres: Map<String, String>): List<StalkerChannel> = runCatching {
        val root = JSONObject(json)
        val js = root.opt("js") ?: return@runCatching emptyList()
        val arr: JSONArray = when (js) {
            is JSONArray -> js
            is JSONObject -> js.optJSONArray("data") ?: return@runCatching emptyList()
            else -> return@runCatching emptyList()
        }
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val cmd = o.optString("cmd").ifBlank { return@mapNotNull null }
            val chId = o.optString("id").ifBlank { return@mapNotNull null }
            StalkerChannel(
                id = chId,
                name = o.optString("name").ifBlank { "Canal $chId" },
                number = o.optInt("number", i + 1),
                logo = o.optString("logo"),
                genre = genres[o.optString("tv_genre_id")].orEmpty(),
                cmd = cmd,
            )
        }
    }.getOrDefault(emptyList())

    /**
     * URL direta do `create_link` (`js.cmd`): tira o prefixo do player
     * ("ffmpeg http://…" → "http://…"). null quando não veio URL nenhuma.
     */
    fun parseLink(json: String): String? = runCatching {
        val cmd = JSONObject(json).optJSONObject("js")?.optString("cmd").orEmpty()
        stripCmdPrefix(cmd).takeIf { it.startsWith("http", true) }
    }.getOrNull()

    /** Tira o prefixo de player do cmd ("ffmpeg http://…" → "http://…"). */
    fun stripCmdPrefix(cmd: String): String {
        val t = cmd.trim()
        for (p in CMD_PREFIXES) {
            if (t.startsWith(p, ignoreCase = true)) return t.substring(p.length).trim()
        }
        return t
    }

    // ── Pedidos (cliente injetável p/ teste) ──

    /** Pedido GET no portal com os headers de MAG e o cookie de identidade. */
    private fun request(portal: String, type: String, action: String, c: StalkerCredentials, token: String?, extra: String = ""): Request =
        Request.Builder()
            .url(urlOf(portal, type, action, extra))
            .header("User-Agent", MAG_USER_AGENT)
            .header("X-User-Agent", MAG_USER_AGENT)
            .header("Cookie", cookieOf(c, token))
            .get()
            .build()

    private fun get(client: OkHttpClient, req: Request): String {
        val resp = client.newCall(req).execute()
        resp.use {
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                val motivo = portalError(body)?.let { e -> " — o portal diz: \"$e\"" }.orEmpty()
                throw IllegalStateException("O portal respondeu HTTP ${it.code}$motivo")
            }
            return body
        }
    }

    /**
     * Handshake: devolve o token. Erro com motivo real (HTTP, corpo sem
     * token, erro declarado pelo portal). Núcleo BLOQUEANTE — a versão
     * suspend ([handshake]) manda para a thread de IO; o caminho bloqueante
     * ([LiveTvRepository.fetch], que já roda em IO) chama direto.
     */
    fun handshakeBlocking(client: OkHttpClient, c: StalkerCredentials): String {
        val body = get(client, request(c.portal, "stb", "handshake", c, null))
        val motivo = portalError(body)?.let { " — o portal diz: \"$it\"" }.orEmpty()
        return parseToken(body) ?: throw IllegalStateException("O portal não entregou o token no handshake$motivo")
    }

    /** Versão suspend de [handshakeBlocking] — a API p/ quem já está em coroutine. */
    suspend fun handshake(client: OkHttpClient, c: StalkerCredentials): String =
        withContext(Dispatchers.IO) { handshakeBlocking(client, c) }

    /**
     * Gêneros (`get_genres`) — id → título. Mapa vazio quando o portal não
     * trouxe (a lista segue sem grupos, honesta).
     */
    fun genresBlocking(client: OkHttpClient, c: StalkerCredentials, token: String): Map<String, String> =
        runCatching {
            val body = get(client, request(c.portal, "itv", "get_genres", c, token))
            val js = JSONObject(body).opt("js") ?: return@runCatching emptyMap<String, String>()
            val arr: JSONArray = when (js) {
                is JSONArray -> js
                is JSONObject -> js.optJSONArray("data") ?: return@runCatching emptyMap<String, String>()
                else -> return@runCatching emptyMap<String, String>()
            }
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to o.optString("title")
            }.toMap()
        }.getOrDefault(emptyMap())

    /** Versão suspend de [genresBlocking]. */
    suspend fun genres(client: OkHttpClient, c: StalkerCredentials, token: String): Map<String, String> =
        withContext(Dispatchers.IO) { genresBlocking(client, c, token) }

    /**
     * Canais do portal: handshake + gêneros + `get_all_channels`. Lista
     * vazia = o portal não tem canais (o chamador decide se é erro).
     */
    fun channelsBlocking(client: OkHttpClient, c: StalkerCredentials): List<StalkerChannel> {
        val token = handshakeBlocking(client, c)
        val genreMap = genresBlocking(client, c, token)
        val body = get(client, request(c.portal, "itv", "get_all_channels", c, token))
        return parseChannels(body, genreMap)
    }

    /** Versão suspend de [channelsBlocking]. */
    suspend fun channels(client: OkHttpClient, c: StalkerCredentials): List<StalkerChannel> =
        withContext(Dispatchers.IO) { channelsBlocking(client, c) }

    /**
     * URL direta de um canal: `create_link` com o token. Quando o portal
     * falha SEM declarar erro (HTTP, corpo estranho, sem `js.cmd`) mas o
     * `cmd` já traz uma URL http, devolve o `cmd` sem o prefixo — o fallback
     * é honesto (a URL veio do próprio portal, não foi inventada). Com erro
     * DECLARADO no corpo, lança com o motivo (recusa real de conta/canal —
     * o handshake acabou de aceitar o token).
     */
    fun createLinkBlocking(client: OkHttpClient, c: StalkerCredentials, token: String, cmd: String): String {
        val cmdEncoded = java.net.URLEncoder.encode(cmd, "UTF-8").replace("+", "%20")
        val body = runCatching {
            get(client, request(c.portal, "itv", "create_link", c, token, extra = "&cmd=$cmdEncoded&forced_storage=undefined&disable_ad=0"))
        }.getOrNull()
        val link = body?.let { runCatching { parseLink(it) }.getOrNull() }
        if (link != null) return link
        // Correção do review do lote 13: o portal ACABOU de aceitar o handshake
        // (o token é válido) — um erro DECLARADO no create_link é recusa real
        // (conta/canal), não "portal que não usa token para links". Nesse caso
        // o motivo chega ao usuário; devolver o cmd cru silenciava a recusa e
        // o player mostrava um erro sem contexto. O fallback fica SÓ para
        // falha SEM erro declarado (HTTP, corpo estranho, sem js.cmd).
        body?.let { portalError(it) }?.takeIf { it.isNotBlank() }?.let { e ->
            throw IllegalStateException("O portal não entregou o link do canal — o portal diz: \"$e\"")
        }
        // Fallback: o cmd cru do portal, sem o prefixo de player.
        val fallback = stripCmdPrefix(cmd)
        if (fallback.startsWith("http", true)) return fallback
        throw IllegalStateException("O portal não entregou o link do canal")
    }

    /** Versão suspend de [createLinkBlocking]. */
    suspend fun createLink(client: OkHttpClient, c: StalkerCredentials, token: String, cmd: String): String =
        withContext(Dispatchers.IO) { createLinkBlocking(client, c, token, cmd) }
}
