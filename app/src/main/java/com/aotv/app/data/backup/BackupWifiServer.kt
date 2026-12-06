package com.aotv.app.data.backup

import com.aotv.app.data.remote.LanPinGuard
import com.aotv.app.data.remote.lanErrorMessage
import com.aotv.app.data.remote.lockedResponse
import com.aotv.app.data.remote.rejection
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

/**
 * Servidor Wi-Fi temporário do backup (v1.13.0), no desenho do JOTV 1.0.19:
 * sem servidor externo — o outro aparelho (TV, celular ou PC) abre o backup
 * direto no navegador da rede local.
 *
 * - Escuta em `0.0.0.0` (NÃO 127.0.0.1 como o TorrentStreamer: precisa
 *   alcançar a LAN) numa porta efêmera, com PIN de 6 dígitos gerado na hora
 *   (SecureRandom, com espera após erros seguidos — ver LanPinGuard).
 * - GET / → página simples (baixar com PIN + enviar arquivo com PIN).
 * - GET /backup?pin=XXXX → baixa o backup (.json, limite de 8 MB).
 * - POST /upload (PIN na query, no header `X-AOTV-PIN` ou no campo do
 *   formulário) → recebe um backup e restaura neste aparelho.
 * - GET /ping?pin=XXXX → {"ok":true}, p/ o outro aparelho conferir o PIN.
 * - PIN errado → 403. O PIN nunca vai p/ log.
 *
 * FIDALGO (lote v1.54.0) — PORTAL COMPANION: fontes e serviços pelo
 * navegador de outro aparelho na mesma Wi-Fi (evidence do OwnTV: rotas
 * `/xtream`, `/m3u`, `/serviceconfig`; aqui a rota stalker entra junto).
 * Com [CompanionHooks] ligado, a página ganha os formulários e o POST
 * adiciona a fonte (com a MESMA validação do app — o Xtream confere a
 * conta, o M3U testa a URL, o Stalker faz o handshake) ou salva as chaves
 * de serviço (TMDB/OMDB). Sem [CompanionHooks], o servidor segue o de
 * antes: SÓ backup (as rotas respondem 404 com o motivo).
 *
 * O backup servido é o instantâneo da hora em que o servidor abriu (a tela
 * monta o JSON antes de ligar o servidor). O servidor vive SÓ enquanto a
 * tela de Backup está aberta: a tela para ele ao sair (e o ViewModel no
 * onCleared).
 */
/**
 * FIDALGO (lote v1.54.0) — ganchos do portal companion: o que o servidor
 * faz quando o navegador de outro aparelho adiciona uma fonte ou configura
 * um serviço. Cada gancho devolve (ok, mensagem) — a mensagem é a MESMA que
 * a tela do app mostraria (erro real da validação incluído). Roda na thread
 * do servidor (o chamador cuida do bloqueio — runBlocking, como no onUpload).
 */
class CompanionHooks(
    val xtream: (name: String, server: String, user: String, pass: String) -> Pair<Boolean, String>,
    val m3u: (name: String, url: String, epg: String) -> Pair<Boolean, String>,
    val stalker: (name: String, portal: String, mac: String, serial: String, deviceId: String, deviceId2: String, signature: String) -> Pair<Boolean, String>,
    val serviceConfig: (tmdbKey: String, omdbKey: String) -> Pair<Boolean, String>,
)

class BackupWifiServer(
    /** JSON do backup, montado quando o servidor abre. */
    private val backupJson: String,
    /** Recebe o JSON enviado p/ cá e devolve a mensagem de resultado. Roda na thread do servidor. */
    private val onUpload: (String) -> String,
    /** FIDALGO (lote v1.54.0): companion ligado quando não-nulo — rotas de fonte/serviço na página. */
    private val companion: CompanionHooks? = null,
) {
    /** PIN + bloqueio por tentativas (ver [LanPinGuard]). */
    private val guard = LanPinGuard.withNewPin()

    /** PIN de [LanPinGuard.PIN_LENGTH] dígitos (SecureRandom), gerado na hora. Mostrado na tela junto do QR. */
    val pin: String get() = guard.pin

    private val server = object : NanoHTTPD("0.0.0.0", 0) {
        override fun serve(s: IHTTPSession): Response {
            return try {
                route(s)
            } catch (e: Exception) {
                text(Response.Status.INTERNAL_ERROR, "Erro no servidor")
            }
        }

        private fun route(s: IHTTPSession): Response {
            val path = s.uri.trimEnd('/')
            val isPage = path.isEmpty() || path == "/"
            // Em espera/travado por PINs errados: não lê (nem grava em disco) o corpo do POST. Só a página inicial segue aberta.
            if (!isPage && guard.isLocked()) return guard.lockedResponse()
            // POST precisa do parseBody antes de ler os parâmetros (formulário/multipart).
            val files = HashMap<String, String>()
            if (s.method == Method.POST) {
                val length = s.headers["content-length"]?.toLongOrNull() ?: 0L
                if (length > AotvBackup.MAX_BACKUP_BYTES) return text(Response.Status.PAYLOAD_TOO_LARGE, "Backup grande demais (limite de 8 MB)")
                runCatching { s.parseBody(files) }.onFailure { return text(Response.Status.BAD_REQUEST, "Não foi possível ler o envio.") }
            }
            if (isPage) return htmlPage()
            guard.rejection(pinFrom(s), "PIN inválido.")?.let { return it }
            return when (path) {
                "/ping" -> json(JSONObject().put("ok", true).toString())
                "/backup" -> {
                    if (backupJson.toByteArray(Charsets.UTF_8).size > AotvBackup.MAX_BACKUP_BYTES) {
                        return text(Response.Status.PAYLOAD_TOO_LARGE, "Backup grande demais (limite de 8 MB)")
                    }
                    newFixedLengthResponse(Response.Status.OK, "application/json", backupJson).apply {
                        addHeader("Content-Disposition", "attachment; filename=\"aotv-backup.json\"")
                    }
                }
                "/upload" -> {
                    val text = readUpload(s, files)
                        ?: return text(Response.Status.BAD_REQUEST, "Nenhum backup enviado.")
                    if (text.toByteArray(Charsets.UTF_8).size > AotvBackup.MAX_BACKUP_BYTES) {
                        return text(Response.Status.PAYLOAD_TOO_LARGE, "Backup grande demais (limite de 8 MB)")
                    }
                    val message = onUpload(text)
                    json(JSONObject().put("ok", true).put("message", message).toString())
                }
                // FIDALGO (lote v1.54.0) — portal companion. Sem hooks, a rota
                // responde 404 com o motivo (o servidor segue sendo SÓ backup).
                "/xtream" -> companionAction(s, files) { p ->
                    companion!!.xtream(p("name"), p("server"), p("user"), p("pass"))
                }
                "/m3u" -> companionAction(s, files) { p ->
                    companion!!.m3u(p("name"), p("url"), p("epg"))
                }
                "/stalker" -> companionAction(s, files) { p ->
                    companion!!.stalker(p("name"), p("portal"), p("mac"), p("serial"), p("deviceid"), p("deviceid2"), p("signature"))
                }
                "/serviceconfig" -> companionAction(s, files) { p ->
                    companion!!.serviceConfig(p("tmdb"), p("omdb"))
                }
                else -> text(Response.Status.NOT_FOUND, "Não encontrado.")
            }
        }

        /**
         * FIDALGO (lote v1.54.0): roda o gancho do companion com os campos do
         * formulário e devolve {ok, message}. O formulário repete o PIN (o
         * guard já validou acima); o gancho é null-checked antes do invoke.
         */
        private fun companionAction(s: IHTTPSession, files: Map<String, String>, hook: (param: (String) -> String) -> Pair<Boolean, String>): Response {
            if (companion == null) return text(Response.Status.NOT_FOUND, "Este servidor só faz backup.")
            fun param(key: String): String =
                files[key]?.takeIf { it.isNotBlank() } ?: s.parameters[key]?.firstOrNull().orEmpty()
            val (ok, message) = hook(::param)
            return json(JSONObject().put("ok", ok).put("message", message).toString())
        }

        /** PIN na query, no header X-AOTV-PIN ou no campo do formulário (null = não veio). */
        private fun pinFrom(s: IHTTPSession): String? =
            s.parameters["pin"]?.firstOrNull() ?: s.headers["x-aotv-pin"]

        /** Corpo do upload: arquivo do formulário, campo de texto ou JSON cru. */
        private fun readUpload(s: IHTTPSession, files: Map<String, String>): String? {
            files["file"]?.let { path ->
                return runCatching { java.io.File(path).readText(Charsets.UTF_8) }.getOrNull()
            }
            files["postData"]?.let { if (it.isNotBlank()) return it }
            s.parameters["json"]?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
            return null
        }

        private fun text(status: Response.Status, msg: String) =
            newFixedLengthResponse(status, MIME_PLAINTEXT, msg)

        private fun json(body: String) =
            newFixedLengthResponse(Response.Status.OK, "application/json", body)

        private fun htmlPage() = newFixedLengthResponse(
            Response.Status.OK, MIME_HTML,
            // FIDALGO (lote v1.54.0): com o companion ligado, a página ganha os
            // formulários de fonte (Xtream/M3U/Stalker) e de serviço (TMDB/OMDB);
            // o formulário repete o PIN (mesma autorização do backup). Sem
            // companion, a página segue a de antes (só backup).
            """
            <!doctype html><html lang="pt-BR"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Backup do AOTV</title></head>
            <body style="font-family:sans-serif;max-width:560px;margin:32px auto;padding:0 16px">
            <h1>Backup do AOTV</h1>
            <p>Sem servidor externo. Tudo fica entre os seus aparelhos.</p>
            <h2>Baixar backup</h2>
            <form method="get" action="/backup">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label>
            <button type="submit">Baixar (.json)</button></form>
            <h2>Enviar backup p/ este aparelho</h2>
            <form method="post" action="/upload" enctype="multipart/form-data">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label><br><br>
            <input type="file" name="file" accept=".json,application/json" required><br><br>
            <button type="submit">Enviar e restaurar</button></form>
            <p>O backup enviado restaura neste aparelho. Senhas e sessões só vêm
            quando o backup foi feito com "Incluir chaves e sessões" ligado.</p>
            ${companionForms()}
            </body></html>
            """.trimIndent(),
        )

        /** Formulários do companion (só com hooks ligados — a página é montada a cada pedido). */
        private fun companionForms(): String {
            if (companion == null) return ""
            return """
            <h2>Adicionar fonte neste aparelho</h2>
            <p style="color:#555">A fonte é conferida como no app antes de salvar.</p>
            <form method="post" action="/xtream">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label><br><br>
            <input name="name" placeholder="Nome (opcional)" style="width:100%"><br><br>
            <input name="server" placeholder="Servidor (http://servidor.com:8080)" required style="width:100%"><br><br>
            <input name="user" placeholder="Usuário" required style="width:100%"><br><br>
            <input name="pass" type="password" placeholder="Senha" required style="width:100%"><br><br>
            <button type="submit">Adicionar conta Xtream</button></form>
            <form method="post" action="/m3u" style="margin-top:16px">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label><br><br>
            <input name="name" placeholder="Nome (opcional)" style="width:100%"><br><br>
            <input name="url" placeholder="Endereço da lista (.m3u)" required style="width:100%"><br><br>
            <input name="epg" placeholder="Guia XMLTV (opcional)" style="width:100%"><br><br>
            <button type="submit">Adicionar lista M3U</button></form>
            <form method="post" action="/stalker" style="margin-top:16px">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label><br><br>
            <input name="name" placeholder="Nome (opcional)" style="width:100%"><br><br>
            <input name="portal" placeholder="Portal (http://portal.exemplo.com/c)" required style="width:100%"><br><br>
            <input name="mac" placeholder="MAC (opcional — vazio gera um da faixa MAG)" style="width:100%"><br><br>
            <input name="serial" placeholder="Serial (opcional)" style="width:100%"><br><br>
            <input name="deviceid" placeholder="Device ID (opcional)" style="width:100%"><br><br>
            <input name="deviceid2" placeholder="Device ID 2 (opcional)" style="width:100%"><br><br>
            <input name="signature" placeholder="Assinatura (opcional)" style="width:100%"><br><br>
            <button type="submit">Adicionar Portal Stalker</button></form>
            <h2>Serviços</h2>
            <form method="post" action="/serviceconfig">
            <label>PIN <input name="pin" inputmode="numeric" autocomplete="off" required></label><br><br>
            <input name="tmdb" placeholder="Chave TMDB (opcional)" style="width:100%"><br><br>
            <input name="omdb" placeholder="Chave OMDB (opcional)" style="width:100%"><br><br>
            <button type="submit">Salvar chaves</button></form>
            <p style="color:#555">As chaves salvas valem para este aparelho (o campo vazio não apaga a existente).</p>
            """.trimIndent()
        }
    }

    /** Liga o servidor. Devolve a URL p/ mostrar na tela (null sem IP de LAN). */
    fun start(): String? {
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        return url()
    }

    fun stop() = runCatching { server.stop() }

    /** Porta efêmera que o servidor abriu. 0 antes de ligar. */
    val port: Int get() = server.listeningPort

    /** URL da página inicial, ex. http://192.168.1.10:12345/ (o que vai no QR). */
    fun url(): String? = lanIpAddress()?.let { "http://$it:${server.listeningPort}/" }

    companion object {
        /** IP da LAN (Wi-Fi/Ethernet). null sem rede local. Sem WifiManager: só enumeração. */
        fun lanIpAddress(): String? {
            val ifs = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
            val up = ifs.filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            fun firstIp(list: List<NetworkInterface>): String? = list
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                .firstOrNull()?.hostAddress
            // Prefere Wi-Fi/Ethernet; qualquer IPv4 não-loopback serve de fallback.
            return firstIp(up.filter { it.name.startsWith("wlan") || it.name.startsWith("eth") })
                ?: firstIp(up)
        }

        private val lanClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .build()
        }

        /**
         * Baixa o backup de outro aparelho pelo Wi-Fi (GET /backup?pin=).
         * Cliente próprio, sem DoH: IP de LAN não passa pelo DNS.
         */
        suspend fun fetchBackupFrom(host: String, port: Int, pin: String): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val url = "http://$host:$port/backup?pin=$pin".toHttpUrlOrNull()
                    ?: throw IllegalArgumentException("Endereço inválido.")
                val req = Request.Builder().url(url).get().build()
                lanClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException(lanErrorMessage(resp.code))
                    val bytes = resp.body?.bytes() ?: throw IllegalStateException("Resposta vazia.")
                    if (bytes.size > AotvBackup.MAX_BACKUP_BYTES) throw IllegalStateException("Backup grande demais (limite de 8 MB)")
                    String(bytes, Charsets.UTF_8)
                }
            }
        }

        /** Envia o backup p/ outro aparelho pelo Wi-Fi (POST /upload?pin=). */
        suspend fun sendBackupTo(host: String, port: Int, pin: String, json: String): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val url = "http://$host:$port/upload?pin=$pin".toHttpUrlOrNull()
                    ?: throw IllegalArgumentException("Endereço inválido.")
                val body = json.toRequestBody("application/json".toMediaType())
                val req = Request.Builder().url(url).post(body).build()
                lanClient.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IllegalStateException(lanErrorMessage(resp.code))
                    runCatching { JSONObject(text).optString("message") }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: "Backup enviado."
                }
            }
        }
    }
}
