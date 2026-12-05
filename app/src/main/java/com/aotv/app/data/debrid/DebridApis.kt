package com.aotv.app.data.debrid

import com.aotv.app.data.torrent.TorrentFile
import com.aotv.app.data.torrent.TorrentFiles
import com.aotv.app.data.torrent.TorrentSpec
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** HTTP dos serviços de debrid. Tudo bloqueante, quem chama já está no Dispatchers.IO. */
/** Aberta só para os testes trocarem a rede por respostas prontas. */
internal open class DebridHttp(private val client: OkHttpClient?) {
    data class Res(val code: Int, val body: String) {
        val ok get() = code in 200..299
        fun json(): JSONObject? = runCatching { JSONObject(body) }.getOrNull()
    }

    private fun call(b: Request.Builder, bearer: String?): Res {
        b.header("User-Agent", "AOTV")
        if (!bearer.isNullOrBlank()) b.header("Authorization", "Bearer $bearer")
        return runCatching {
            client!!.newCall(b.build()).execute().use { Res(it.code, it.body?.string().orEmpty()) }
        }.getOrElse { Res(-1, it.message.orEmpty()) }
    }

    open fun get(url: String, bearer: String? = null) = call(Request.Builder().url(url), bearer)

    open fun form(url: String, fields: List<Pair<String, String>>, bearer: String? = null): Res {
        val fb = FormBody.Builder()
        fields.forEach { (k, v) -> fb.add(k, v) }
        return call(Request.Builder().url(url).post(fb.build()), bearer)
    }

    open fun json(url: String, body: String, bearer: String? = null): Res =
        call(Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())), bearer)

    open fun multipart(url: String, fields: List<Pair<String, String>>, bearer: String? = null): Res {
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
        fields.forEach { (k, v) -> mb.addFormDataPart(k, v) }
        return call(Request.Builder().url(url).post(mb.build()), bearer)
    }

    open fun delete(url: String, bearer: String? = null) = call(Request.Builder().url(url).delete(), bearer)
}

/** Data ISO do serviço (2026-12-01T00:00:00.000Z) em epoch ms. 0 se não der para ler. */
internal fun isoMs(s: String?): Long {
    if (s.isNullOrBlank()) return 0L
    val clean = s.trim().replace(Regex("\\.\\d+"), "").replace("Z", "+0000").replace(Regex("([+-]\\d\\d):(\\d\\d)$"), "$1$2")
    for (p in listOf("yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd")) {
        runCatching {
            val f = java.text.SimpleDateFormat(p, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            return f.parse(clean)!!.time
        }
    }
    return 0L
}

/** Arquivo do torrent no serviço, com o id que o serviço usa para pedir o link. */
internal data class RemoteFile(val serviceId: String, val file: TorrentFile, val link: String = "")

internal fun pickRemote(files: List<RemoteFile>, spec: TorrentSpec, indexReliable: Boolean, season: Int, episode: Int): RemoteFile? {
    val picked = TorrentFiles.pickDebrid(files.map { it.file }, spec, indexReliable, season, episode) ?: return null
    return files.firstOrNull { it.file === picked }
}

// ── Real-Debrid ─────────────────────────────────────────────────────────────────

internal class RealDebridApi(private val http: DebridHttp) {
    companion object {
        const val BASE = "https://api.real-debrid.com/rest/1.0"
        const val OAUTH = "https://api.real-debrid.com/oauth/v2"
        /** Cliente público que o Real-Debrid libera para apps de código aberto (login por código). */
        const val OPEN_CLIENT = "X245A4XAIBGVM"
        private const val DEVICE_GRANT = "http://oauth.net/grant_type/device/1.0"
        private val WORKING = setOf("queued", "downloading", "compressing", "uploading")
        private val BROKEN = setOf("magnet_error", "error", "virus", "dead")
    }

    /** Nome e fim do premium. null quando o token não vale. */
    fun user(token: String): Pair<String, Long>? {
        val r = http.get("$BASE/user", token)
        val o = r.json() ?: return null
        if (!r.ok) return null
        val left = o.optLong("premium", 0L)
        val until = if (left > 0) System.currentTimeMillis() + left * 1000 else isoMs(o.optString("expiration"))
        return o.optString("username").ifBlank { o.optString("email") } to until
    }

    fun deviceStart(): DeviceCode? {
        val o = http.get("$OAUTH/device/code?client_id=$OPEN_CLIENT&new_credentials=yes").json() ?: return null
        val code = o.optString("device_code").ifBlank { return null }
        return DeviceCode(
            DebridProvider.REAL_DEBRID, code, o.optString("user_code"),
            o.optString("direct_verification_url").ifBlank { o.optString("verification_url").ifBlank { "https://real-debrid.com/device" } },
            o.optInt("interval", 5).coerceIn(2, 15),
            System.currentTimeMillis() + o.optLong("expires_in", 600) * 1000,
            manualUrl = o.optString("verification_url").ifBlank { "https://real-debrid.com/device" },
        )
    }

    fun devicePoll(d: DeviceCode): DevicePoll {
        if (System.currentTimeMillis() > d.expiresAt) return DevicePoll.Expired
        val cred = http.get("$OAUTH/device/credentials?client_id=$OPEN_CLIENT&code=${d.deviceCode}")
        if (!cred.ok) return if (cred.code == 403 || cred.code == 400 || cred.code == -1) DevicePoll.Pending else DevicePoll.Failed("Real-Debrid recusou (${cred.code})")
        val c = cred.json() ?: return DevicePoll.Pending
        val id = c.optString("client_id")
        val secret = c.optString("client_secret")
        if (id.isBlank() || secret.isBlank()) return DevicePoll.Pending
        val t = http.form("$OAUTH/token", listOf("client_id" to id, "client_secret" to secret, "code" to d.deviceCode, "grant_type" to DEVICE_GRANT))
        val o = t.json() ?: return DevicePoll.Failed("Real-Debrid não devolveu o token")
        val token = o.optString("access_token").ifBlank { return DevicePoll.Failed("Real-Debrid não devolveu o token") }
        val (user, until) = user(token) ?: ("" to 0L)
        return DevicePoll.Done(
            DebridAccount(
                DebridProvider.REAL_DEBRID, token, user, until,
                refresh = o.optString("refresh_token"), clientId = id, clientSecret = secret,
                expiresAt = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000,
            )
        )
    }

    /** Renova o token do login por código. null se a renovação foi recusada. */
    fun refresh(a: DebridAccount): DebridAccount? {
        if (a.refresh.isBlank() || a.clientId.isBlank()) return null
        val o = http.form("$OAUTH/token", listOf("client_id" to a.clientId, "client_secret" to a.clientSecret, "code" to a.refresh, "grant_type" to DEVICE_GRANT)).json() ?: return null
        val token = o.optString("access_token").ifBlank { return null }
        return a.copy(
            token = token, refresh = o.optString("refresh_token").ifBlank { a.refresh },
            expiresAt = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000,
        )
    }

    /**
     * Sem a consulta de cache (o Real-Debrid tirou), o jeito é adicionar e ver se fica pronto na
     * hora. Torrent que começa a baixar não está no cache e sai da conta.
     */
    fun resolve(token: String, magnet: String, spec: TorrentSpec, season: Int, episode: Int): DebridResolve {
        val add = http.form("$BASE/torrents/addMagnet", listOf("magnet" to magnet), token)
        if (add.code == 401) return DebridResolve.Failed("Token do Real-Debrid venceu. Conecte de novo.")
        if (add.code == 403) return DebridResolve.Failed("Conta do Real-Debrid sem premium")
        val id = add.json()?.optString("id").orEmpty()
        if (!add.ok || id.isBlank()) return DebridResolve.Failed("Real-Debrid não aceitou o torrent (${add.code})")
        var keep = false
        try {
            var info = waitInfo(token, id) ?: return DebridResolve.NotCached
            if (info.optString("status") in BROKEN) return DebridResolve.NotCached
            val files = filesOf(info)
            val chosen = pickRemote(files, spec, indexReliable = true, season, episode) ?: return DebridResolve.Failed("Arquivo de vídeo não encontrado no torrent")
            if (info.optString("status") == "waiting_files_selection") {
                http.form("$BASE/torrents/selectFiles/$id", listOf("files" to chosen.serviceId), token)
                info = afterSelect(token, id) ?: return DebridResolve.NotCached
            }
            if (info.optString("status") != "downloaded") return DebridResolve.NotCached
            val link = linkFor(info, chosen) ?: return DebridResolve.NotCached
            val un = http.form("$BASE/unrestrict/link", listOf("link" to link), token)
            val url = un.json()?.optString("download").orEmpty()
            if (!un.ok || url.isBlank()) return DebridResolve.Failed("Real-Debrid não liberou o link (${un.code})")
            keep = true
            return DebridResolve.Ok(url, DebridProvider.REAL_DEBRID)
        } finally {
            // Torrent que não serviu sai da conta da pessoa.
            if (!keep) http.delete("$BASE/torrents/delete/$id", token)
        }
    }

    /**
     * Manda o torrent para baixar na conta (quando não está no cache). O
     * download fica no site do serviço; o app só confirma que entrou na fila.
     */
    fun queue(token: String, magnet: String): DebridSend {
        val add = http.form("$BASE/torrents/addMagnet", listOf("magnet" to magnet), token)
        if (add.code == 401) return DebridSend.Failed("Token do Real-Debrid venceu. Conecte de novo.")
        if (add.code == 403) return DebridSend.Failed("Conta do Real-Debrid sem premium")
        val id = add.json()?.optString("id").orEmpty()
        if (!add.ok || id.isBlank()) return DebridSend.Failed("Real-Debrid não aceitou o torrent (${add.code})")
        val info = waitInfo(token, id)
        if (info != null && info.optString("status") == "waiting_files_selection") {
            http.form("$BASE/torrents/selectFiles/$id", listOf("files" to "all"), token)
        }
        return DebridSend.Queued(info?.optString("filename").orEmpty().ifBlank { "torrent" })
    }

    private fun waitInfo(token: String, id: String): JSONObject? {
        repeat(14) { i ->
            val o = http.get("$BASE/torrents/info/$id", token).json()
            val st = o?.optString("status")
            if (o != null && st != "magnet_conversion" && (o.optJSONArray("files")?.length() ?: 0) > 0) return o
            if (st in BROKEN) return o
            Thread.sleep(if (i < 4) 500 else 900)
        }
        return null
    }

    /** Depois de escolher o arquivo. Pronto na hora é cache. Começou a baixar não é. */
    private fun afterSelect(token: String, id: String): JSONObject? {
        var last: JSONObject? = null
        for (i in 0 until 6) {
            Thread.sleep(if (i == 0) 400 else 800)
            last = http.get("$BASE/torrents/info/$id", token).json() ?: continue
            val st = last.optString("status")
            if (st == "downloaded" || st in BROKEN) return last
            if (st in WORKING && i >= 1) return last
        }
        return last
    }

    private fun filesOf(info: JSONObject): List<RemoteFile> {
        val arr = info.optJSONArray("files") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = f.optInt("id", -1).takeIf { it > 0 } ?: return@mapNotNull null
            RemoteFile(id.toString(), TorrentFile(id - 1, f.optString("path").trimStart('/'), f.optLong("bytes")))
        }
    }

    /** Os links vêm na ordem dos arquivos selecionados. */
    private fun linkFor(info: JSONObject, chosen: RemoteFile): String? {
        val links = info.optJSONArray("links") ?: return null
        val selected = info.optJSONArray("files")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optInt("selected") == 1 }.map { it.optInt("id").toString() }
        }.orEmpty()
        val idx = selected.indexOf(chosen.serviceId).takeIf { it >= 0 } ?: if (links.length() == 1) 0 else return null
        return links.optString(idx).takeIf { it.isNotBlank() }
    }
}

// ── TorBox ──────────────────────────────────────────────────────────────────────

internal class TorBoxApi(private val http: DebridHttp) {
    companion object { const val BASE = "https://api.torbox.app/v1/api" }

    fun user(token: String): Pair<String, Long>? {
        val r = http.get("$BASE/user/me", token)
        val o = r.json() ?: return null
        if (!r.ok || !o.optBoolean("success", r.ok)) return null
        val d = o.optJSONObject("data") ?: return null
        return d.optString("email") to isoMs(d.optString("premium_expires_at"))
    }

    fun deviceStart(): DeviceCode? {
        val d = http.get("$BASE/user/auth/device/start?app=AOTV").json()?.optJSONObject("data") ?: return null
        val code = d.optString("device_code").ifBlank { return null }
        return DeviceCode(
            DebridProvider.TORBOX, code, d.optString("code"),
            d.optString("verification_url").ifBlank { d.optString("friendly_verification_url") },
            d.optInt("interval", 5).coerceIn(2, 15),
            isoMs(d.optString("expires_at")).takeIf { it > 0 } ?: (System.currentTimeMillis() + 600_000),
            manualUrl = d.optString("friendly_verification_url").ifBlank { d.optString("verification_url") },
        )
    }

    fun devicePoll(d: DeviceCode): DevicePoll {
        if (System.currentTimeMillis() > d.expiresAt) return DevicePoll.Expired
        val r = http.json("$BASE/user/auth/device/token", JSONObject().put("device_code", d.deviceCode).toString())
        val o = r.json()
        val token = o?.optJSONObject("data")?.optString("access_token").orEmpty()
        if (r.ok && token.isNotBlank()) {
            val (user, until) = user(token) ?: ("" to 0L)
            return DevicePoll.Done(DebridAccount(DebridProvider.TORBOX, token, user, until))
        }
        val msg = (o?.optString("detail").orEmpty() + " " + o?.optString("error").orEmpty()).lowercase()
        return when {
            r.code == 410 || "expired" in msg -> DevicePoll.Expired
            r.code in setOf(-1, 400, 404, 409, 425) || listOf("pending", "not authorized", "not been used", "not used", "scan").any { it in msg } -> DevicePoll.Pending
            else -> DevicePoll.Failed("TorBox recusou (${r.code})")
        }
    }

    /** Hashes que o TorBox tem prontos. */
    fun cached(token: String, hashes: List<String>): Set<String> {
        val out = HashSet<String>()
        hashes.chunked(80).forEach { part ->
            val body = JSONObject().put("hashes", JSONArray(part)).toString()
            val d = http.json("$BASE/torrents/checkcached?format=object&list_files=false", body, token).json()?.opt("data")
            when (d) {
                is JSONObject -> d.keys().forEach { out += it.lowercase() }
                is JSONArray -> (0 until d.length()).forEach { i -> d.optJSONObject(i)?.optString("hash")?.let { out += it.lowercase() } }
            }
        }
        return out
    }

    /**
     * Manda o torrent para baixar na conta (quando não está no cache). Sem
     * `add_only_if_cached`, o TorBox baixa de verdade e avisa quando ficar pronto.
     */
    fun queue(token: String, magnet: String): DebridSend {
        val c = http.multipart("$BASE/torrents/createtorrent", listOf("magnet" to magnet, "add_only_if_cached" to "false", "allow_zip" to "false"), token)
        if (c.code == 401 || c.code == 403) return DebridSend.Failed("Chave do TorBox não vale mais. Conecte de novo.")
        val name = c.json()?.optJSONObject("data")?.optString("name").orEmpty()
        return if (c.ok) DebridSend.Queued(name.ifBlank { "torrent" })
        else DebridSend.Failed("TorBox não aceitou o torrent (${c.code})")
    }

    fun resolve(token: String, magnet: String, spec: TorrentSpec, season: Int, episode: Int): DebridResolve {
        val c = http.multipart("$BASE/torrents/createtorrent", listOf("magnet" to magnet, "add_only_if_cached" to "true", "allow_zip" to "false"), token)
        if (c.code == 401 || c.code == 403) return DebridResolve.Failed("Chave do TorBox não vale mais. Conecte de novo.")
        val co = c.json()
        val id = co?.optJSONObject("data")?.let { it.optString("torrent_id").ifBlank { it.optString("id") } }.orEmpty()
        if (id.isBlank()) {
            val msg = (co?.optString("detail").orEmpty() + " " + co?.optString("error").orEmpty()).lowercase()
            return if (c.code == 409 || "cache" in msg) DebridResolve.NotCached else DebridResolve.Failed("TorBox não aceitou o torrent (${c.code})")
        }
        val list = http.get("$BASE/torrents/mylist?id=$id&bypass_cache=true", token).json()?.opt("data")
        val t = when (list) { is JSONObject -> list; is JSONArray -> list.optJSONObject(0); else -> null }
            ?: return DebridResolve.Failed("TorBox não listou o torrent")
        val arr = t.optJSONArray("files") ?: JSONArray()
        val files = (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val fid = f.optInt("id", i)
            RemoteFile(fid.toString(), TorrentFile(fid, f.optString("name").ifBlank { f.optString("short_name") }, f.optLong("size")))
        }
        val chosen = pickRemote(files, spec, indexReliable = true, season, episode) ?: return DebridResolve.Failed("Arquivo de vídeo não encontrado no torrent")
        val r = http.get("$BASE/torrents/requestdl?token=$token&torrent_id=$id&file_id=${chosen.serviceId}&zip_link=false&redirect=false", token)
        val url = r.json()?.optString("data").orEmpty()
        return if (r.ok && url.startsWith("http")) DebridResolve.Ok(url, DebridProvider.TORBOX)
        else DebridResolve.Failed("TorBox não liberou o link (${r.code})")
    }

    // ── Nuvem do debrid (CinemaOS 6, lote v1.54.0) ──────────────────────────

    /**
     * Torrents prontos da conta (o porte lista a nuvem do TorBox). Só entra
     * torrent com download_state "completed" — o que ainda está baixando não
     * toca, e mostrar arquivo pela metade seria enganar. Falha de rede/chave
     * LANÇA com motivo (nunca lista vazia — ver [cloudFolder]).
     */
    fun cloudList(token: String): List<CloudFile> {
        val r = http.get("$BASE/torrents/mylist?bypass_cache=true", token)
        if (r.code == 401 || r.code == 403) throw IllegalStateException("Chave do TorBox não vale mais. Conecte de novo.")
        val o = r.json() ?: throw IllegalStateException("TorBox não respondeu (${r.code})")
        if (!r.ok) throw IllegalStateException("TorBox não respondeu (${r.code})")
        val arr = o.optJSONArray("data") ?: throw IllegalStateException("TorBox não listou a nuvem")
        return (0 until arr.length()).mapNotNull { i ->
            parseCloudTorrent(arr.optJSONObject(i) ?: return@mapNotNull null)
        }
    }

    /** Uma pasta do TorBox = um torrent: mylist?id=<id> devolve só ele. */
    fun cloudTorrent(token: String, torrentId: String): List<CloudFile> {
        val r = http.get("$BASE/torrents/mylist?id=$torrentId&bypass_cache=true", token)
        if (r.code == 401 || r.code == 403) throw IllegalStateException("Chave do TorBox não vale mais. Conecte de novo.")
        val o = r.json() ?: throw IllegalStateException("TorBox não respondeu (${r.code})")
        if (!r.ok) throw IllegalStateException("TorBox não respondeu (${r.code})")
        val d = o.opt("data")
            ?: throw IllegalStateException("TorBox não listou esse torrent — ele pode ter sido apagado da conta")
        val t = when (d) { is JSONObject -> d; is JSONArray -> d.optJSONObject(0); else -> null }
            ?: throw IllegalStateException("TorBox não listou esse torrent — ele pode ter sido apagado da conta")
        return parseCloudTorrentFiles(t, torrentId)
    }

    /** Torrent pronto → entrada: 1 arquivo vira o arquivo direto, vários viram pasta. */
    internal fun parseCloudTorrent(t: JSONObject): CloudFile? {
        if (t.optString("download_state") != "completed") return null
        val id = t.optInt("id", -1).takeIf { it > 0 }?.toString() ?: return null
        val name = t.optString("name").ifBlank { return null }
        val files = t.optJSONArray("files")?.length() ?: 0
        val only = if (files == 1) t.optJSONArray("files")?.optJSONObject(0) else null
        if (only != null) {
            val fid = only.optInt("id", -1)
            return CloudFile(
                DebridProvider.TORBOX, CloudKeys.torboxFile(id, fid.toString()),
                only.optString("name").ifBlank { name }, only.optLong("size", t.optLong("size", 0L)),
                torrentId = id, fileId = fid.toString(),
            )
        }
        return CloudFile(
            DebridProvider.TORBOX, CloudKeys.folder(DebridProvider.TORBOX, id),
            name, t.optLong("size", 0L), isFolder = true,
        )
    }

    /** Arquivos de um torrent do TorBox (a pasta aberta). */
    internal fun parseCloudTorrentFiles(t: JSONObject, torrentId: String): List<CloudFile> {
        val arr = t.optJSONArray("files") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val fid = f.optInt("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null
            val name = f.optString("name").ifBlank { f.optString("short_name") }.ifBlank { return@mapNotNull null }
            CloudFile(
                DebridProvider.TORBOX, CloudKeys.torboxFile(torrentId, fid.toString()),
                name, f.optLong("size", 0L), torrentId = torrentId, fileId = fid.toString(),
            )
        }
    }

    /** Link do arquivo na nuvem, na hora de tocar (mesmo requestdl do resolve). */
    fun cloudLink(token: String, torrentId: String, fileId: String): String? {
        val r = http.get("$BASE/torrents/requestdl?token=$token&torrent_id=$torrentId&file_id=$fileId&zip_link=false&redirect=false", token)
        val url = r.json()?.optString("data").orEmpty()
        return url.takeIf { r.ok && it.startsWith("http") }
    }
}

// ── Premiumize ──────────────────────────────────────────────────────────────────

internal class PremiumizeApi(private val http: DebridHttp) {
    companion object { const val BASE = "https://www.premiumize.me/api" }

    fun user(key: String): Pair<String, Long>? {
        val o = http.get("$BASE/account/info?apikey=${enc(key)}").json() ?: return null
        if (o.optString("status") != "success") return null
        return o.optString("customer_id") to o.optLong("premium_until", 0L) * 1000
    }

    fun cached(key: String, hashes: List<String>): Set<String> {
        val out = HashSet<String>()
        hashes.chunked(80).forEach { part ->
            val o = http.form("$BASE/cache/check", listOf("apikey" to key) + part.map { "items[]" to it }).json() ?: return@forEach
            val res = o.optJSONArray("response") ?: return@forEach
            part.forEachIndexed { i, h -> if (res.optBoolean(i, false)) out += h.lowercase() }
        }
        return out
    }

    /** Manda o torrent para baixar na conta (quando não está no cache). */
    fun queue(key: String, magnet: String): DebridSend {
        val r = http.form("$BASE/transfer/create", listOf("apikey" to key, "src" to magnet))
        if (r.code == 401 || r.code == 403) return DebridSend.Failed("Chave do Premiumize não vale mais. Conecte de novo.")
        val o = r.json() ?: return DebridSend.Failed("Premiumize não respondeu (${r.code})")
        return if (o.optString("status") == "success") DebridSend.Queued(o.optString("name").ifBlank { "torrent" })
        else DebridSend.Failed(o.optString("message").ifBlank { "Premiumize recusou o torrent" })
    }

    /**
     * Nuvem do debrid (CinemaOS 6, lote v1.54.0): uma pasta da conta. Raiz =
     * parent_id vazio. Pastas voltam com type "folder" (navegáveis por id);
     * arquivos já trazem o link direto — a nuvem do Premiumize é a única que
     * entrega o link pronto na listagem.
     *
     * Correção do review do lote 9: falha de rede/chave LANÇA com motivo —
     * devolver lista vazia aqui fazia a tela ler "conta vazia" num 401 ou
     * sem rede (o mesmo modo de falha que o lote promete evitar).
     */
    fun cloudFolder(key: String, parentId: String): List<CloudFile> {
        val pid = java.net.URLEncoder.encode(parentId, "UTF-8")
        val r = http.get("$BASE/folder/list?apikey=${enc(key)}&parent_id=$pid")
        if (r.code == 401 || r.code == 403) throw IllegalStateException("Chave do Premiumize não vale mais. Conecte de novo.")
        val o = r.json() ?: throw IllegalStateException("Premiumize não respondeu (${r.code})")
        if (!r.ok) throw IllegalStateException("Premiumize não respondeu (${r.code})")
        if (o.optString("status") != "success") {
            throw IllegalStateException(o.optString("message").ifBlank { "Premiumize recusou a listagem da nuvem" })
        }
        return parseCloudFolder(o)
    }

    /** Parse puro do /folder/list (separado p/ ficar legível; sem rede aqui). */
    internal fun parseCloudFolder(o: JSONObject): List<CloudFile> {
        val arr = o.optJSONArray("content") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = f.optString("id").ifBlank { return@mapNotNull null }
            val name = f.optString("name").ifBlank { return@mapNotNull null }
            val isFolder = f.optString("type") == "folder"
            CloudFile(
                DebridProvider.PREMIUMIZE,
                if (isFolder) CloudKeys.folder(DebridProvider.PREMIUMIZE, id) else id,
                name, f.optLong("size", 0L),
                link = f.optString("link"),
                isFolder = isFolder,
            )
        }
    }

    fun resolve(key: String, magnet: String, spec: TorrentSpec, season: Int, episode: Int): DebridResolve {
        val r = http.form("$BASE/transfer/directdl", listOf("apikey" to key, "src" to magnet))
        if (r.code == 401 || r.code == 403) return DebridResolve.Failed("Chave do Premiumize não vale mais. Conecte de novo.")
        val o = r.json() ?: return DebridResolve.Failed("Premiumize não respondeu (${r.code})")
        if (o.optString("status") != "success") {
            val msg = (o.optString("message") + " " + o.optString("code")).lowercase()
            return if ("cache" in msg || "not found" in msg) DebridResolve.NotCached else DebridResolve.Failed("Premiumize recusou o torrent")
        }
        val arr = o.optJSONArray("content") ?: JSONArray()
        // A ordem do directdl não é a do torrent, então o fileIdx do addon não serve aqui.
        val files = (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val link = f.optString("link").ifBlank { f.optString("stream_link") }
            if (link.isBlank()) null else RemoteFile(i.toString(), TorrentFile(i, f.optString("path"), f.optLong("size")), link)
        }
        val chosen = pickRemote(files, spec, indexReliable = false, season, episode) ?: return DebridResolve.NotCached
        return DebridResolve.Ok(chosen.link, DebridProvider.PREMIUMIZE)
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}

// ── AllDebrid (Lote 10, v1.20.0) ─────────────────────────────────────────────

/**
 * AllDebrid, API v4 (status na v4.1). A chave vai na query (`apikey=`); o
 * parâmetro `agent` não é mais exigido desde 2025-01-15.
 *
 * Sem consulta de cache que não mexa na conta: o `/magnet/instant` saiu do
 * ar, então a "consulta" é o próprio upload — o campo `ready` da resposta
 * diz na hora se o serviço já tem o torrent. Por isso [cached] devolve
 * vazio e o [DebridService.check] resolve os primeiros magnets como faz
 * com o Real-Debrid. Torrent que não fica pronto sai da conta (delete no
 * `finally` do resolve, igual ao Real-Debrid).
 */
internal class AllDebridApi(private val http: DebridHttp) {
    companion object {
        const val BASE = "https://api.alldebrid.com/v4"
        const val BASE41 = "https://api.alldebrid.com/v4.1"
        /** statusCode do /magnet/status v4.1: 0 fila, 1 baixando, 2 comprimindo, 3 enviando, 4 pronto, 5–15 erro. */
        const val STATUS_READY = 4
    }

    private fun auth(key: String) = "apikey=" + java.net.URLEncoder.encode(key, "UTF-8")
    private fun ok(o: JSONObject?) = o?.optString("status") == "success"

    /** Nome e fim do premium. null quando a chave não vale. */
    fun user(key: String): Pair<String, Long>? {
        val o = http.get("$BASE/user?${auth(key)}").json() ?: return null
        if (!ok(o)) return null
        val u = o.optJSONObject("data")?.optJSONObject("user") ?: return null
        val raw = u.optLong("premiumUntil", 0L)
        val until = when {
            raw <= 0 -> 0L
            raw > 1_000_000_000_000L -> raw
            else -> raw * 1000
        }
        return u.optString("username") to until
    }

    /** Sem probe sem efeito: o /magnet/instant não existe mais. Ver o comentário da classe.
     *  Lote 17 item 9: o [DebridService.check] NÃO chama resolve() p/ adivinhar cache
     *  em RD/AD — o cache só se descobre resolvendo 1x na hora de tocar. */
    fun cached(key: String, hashes: List<String>): Set<String> = emptySet()

    fun resolve(key: String, magnet: String, spec: TorrentSpec, season: Int, episode: Int): DebridResolve {
        val up = http.form("$BASE/magnet/upload?${auth(key)}", listOf("magnets[]" to magnet))
        if (up.code == 401 || up.code == 403) return DebridResolve.Failed("Chave do AllDebrid não vale mais. Conecte de novo.")
        val upObj = up.json()
        val first = upObj?.optJSONObject("data")?.optJSONArray("magnets")?.optJSONObject(0)
        val id = first?.optInt("id", -1) ?: -1
        if (!ok(upObj) || id <= 0) {
            val msg = first?.optJSONObject("error")?.optString("message").orEmpty()
            return DebridResolve.Failed(msg.ifBlank { "AllDebrid não aceitou o torrent (${up.code})" })
        }
        var keep = false
        try {
            var ready = first?.optBoolean("ready", false) ?: false
            var tries = 0
            while (!ready && tries < 12) {
                Thread.sleep(if (tries == 0) 800L else 2500L)
                tries++
                val st = status(key, id) ?: return DebridResolve.NotCached
                val code = st.optInt("statusCode", -1)
                if (code == STATUS_READY) ready = true
                else if (code >= 5) return DebridResolve.NotCached
            }
            if (!ready) return DebridResolve.NotCached
            val files = filesOf(key, id)
            val chosen = pickRemote(files, spec, indexReliable = true, season, episode)
                ?: return DebridResolve.Failed("Arquivo de vídeo não encontrado no torrent")
            val un = http.form("$BASE/link/unlock?${auth(key)}", listOf("link" to chosen.link))
            val unObj = un.json()
            val url = unObj?.optJSONObject("data")?.optString("link").orEmpty()
            if (!ok(unObj) || url.isBlank()) return DebridResolve.Failed("AllDebrid não liberou o link (${un.code})")
            keep = true
            return DebridResolve.Ok(url, DebridProvider.ALL_DEBRID)
        } finally {
            // Torrent que não serviu sai da conta da pessoa.
            if (!keep) http.get("$BASE/magnet/delete?${auth(key)}&id=$id")
        }
    }

    /** Manda o torrent para baixar na conta (quando não está no cache). */
    fun queue(key: String, magnet: String): DebridSend {
        val o = http.form("$BASE/magnet/upload?${auth(key)}", listOf("magnets[]" to magnet)).json()
        val first = o?.optJSONObject("data")?.optJSONArray("magnets")?.optJSONObject(0)
        if (!ok(o) || first == null) {
            val msg = first?.optJSONObject("error")?.optString("message").orEmpty()
            return DebridSend.Failed(msg.ifBlank { "AllDebrid não aceitou o torrent" })
        }
        return DebridSend.Queued(first.optString("filename").ifBlank { "torrent" })
    }

    /** Um magnet do /magnet/status v4.1 (o array `magnets[0]`; objeto como fallback). */
    private fun status(key: String, id: Int): JSONObject? {
        val o = http.get("$BASE41/magnet/status?${auth(key)}&id=$id").json() ?: return null
        if (!ok(o)) return null
        val d = o.optJSONObject("data") ?: return null
        return d.optJSONArray("magnets")?.optJSONObject(0) ?: d.optJSONObject("magnets")
    }

    /** Arquivos do magnet, achatando a árvore (`n` nome, `s` tamanho, `l` link, `e` filhos). */
    private fun filesOf(key: String, id: Int): List<RemoteFile> {
        val o = http.form("$BASE/magnet/files?${auth(key)}", listOf("id[]" to id.toString())).json()
        val data = o?.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<RemoteFile>()
        for (i in 0 until data.length()) {
            val tree = data.optJSONObject(i)?.optJSONArray("files") ?: continue
            for (j in 0 until tree.length()) flatten(tree.optJSONObject(j) ?: continue, "", out)
        }
        return out
    }

    private fun flatten(node: JSONObject, prefix: String, out: MutableList<RemoteFile>) {
        val children = node.optJSONArray("e")
        if (children != null) {
            val next = prefix + node.optString("n") + "/"
            for (i in 0 until children.length()) flatten(children.optJSONObject(i) ?: continue, next, out)
            return
        }
        val link = node.optString("l")
        if (link.isBlank()) return
        val idx = out.size
        out += RemoteFile(idx.toString(), TorrentFile(idx, prefix + node.optString("n"), node.optLong("s")), link)
    }
}
