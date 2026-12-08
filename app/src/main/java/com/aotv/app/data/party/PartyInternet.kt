package com.aotv.app.data.party

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Watch Party pela internet (CinemaOS 18) — caixa de sinalização própria.
 *
 * O MKCinema resolve "amigos em outra rede" com Supabase Realtime (backend
 * fechado de terceiro, com chave embutida no APK): proibido aqui, pelas
 * mesmas regras do Lote 19 (ver PartySignaling). O caminho do AOTV é um
 * SERVIDOR DO USUÁRIO: um script de um arquivo, sem dependência (ver
 * `scripts/servidor-sinalizacao.py` no repositório), que fala O MESMO
 * protocolo da caixa LAN (mesmos endpoints, mesmo envelope
 * [SignalEnvelope], mesmo header `x-aotv-peer-secret`) com duas diferenças:
 *
 * - `POST /party/host`: o anfitrião REGISTRA a sala (código + peerId +
 *   título) e recebe o segredo dele — na LAN o servidor nasce junto com a
 *   sala, aqui ele já estava rodando antes.
 * - A caixa vive até 12 h sem atividade (na LAN ela morre com o servidor).
 *
 * Como o protocolo é o mesmo, o runtime fala com a caixa pela internet com
 * o [PartyLanClient] de sempre (apontando o endereço do servidor) — este
 * arquivo só traz o que é diferente: o registro do anfitrião
 * ([PartyBoxClient.hostRegister]), o teste do endereço
 * ([PartyBoxClient.ping]) e os helpers puros ([PartyInternetServer] e
 * [PartyCompanion], testáveis sem rede). NADA é embutido: sem servidor
 * configurado, o modo pela internet não existe (o motivo é honesto, na
 * tela). O endereço do servidor fica no aparelho, FORA do backup — é
 * infraestrutura, como o TURN (ver PlatformPrefs).
 */

// ─── Helpers puros (testáveis sem rede) ──────────────────────────────────

/**
 * Normalização do endereço do servidor de sinalização do usuário.
 * null = endereço inválido (vazio, com espaço ou sem host).
 */
object PartyInternetServer {

    /**
     * Aceita `http://host:porta` ou `https://host:porta` (e sem o esquema,
     * que vira `http://` — o script padrão é HTTP puro). Espaço, vazio ou
     * barra final errada não passam: a barra final é removida, o resto
     * volta como veio (o DNS/proxy do usuário é respeitado).
     */
    fun normalizeUrl(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        if (clean.any { it.isWhitespace() }) return null
        val withScheme = if (clean.startsWith("http://") || clean.startsWith("https://")) {
            clean
        } else {
            "http://$clean"
        }
        // O host precisa existir e não pode ser só o esquema. O teste é feito
        // ANTES de tirar a barra final: trimEnd('/') em "https://" deixa só
        // "https:", e substringAfter("://") devolveria "https:" como host.
        val afterScheme = withScheme.substringAfter("://")
        if (afterScheme.isBlank() || afterScheme.startsWith("/")) return null
        return withScheme.trimEnd('/')
    }
}

/**
 * Modo acompanhante: alguém que só ASSISTE e conversa no chat (o celular
 * de alguém na sala, por exemplo) — voz e câmera FORÇADAS desligadas,
 * mesmo que o perfil tenha as duas ligadas. Quem assiste junto não vira
 * transmissão de propósito: a intenção é visível na tela (checkbox) e o
 * [PartyRuntime] não liga nem o microfone (o anel de "falando" fica mudo).
 */
object PartyCompanion {
    /** Sinalizações de mídia efetivas deste aparelho na sala. */
    data class MediaFlags(val voiceOn: Boolean, val cameraOn: Boolean)

    /**
     * Modo acompanhante → voz e câmera off, SEM EXCEÇÃO. Fora dele, as
     * escolhas do perfil valem (o comportamento de sempre).
     */
    fun mediaFlags(voiceEnabled: Boolean, cameraEnabled: Boolean, companionMode: Boolean): MediaFlags =
        if (companionMode) MediaFlags(voiceOn = false, cameraOn = false)
        else MediaFlags(voiceOn = voiceEnabled, cameraOn = cameraEnabled)
}

// ─── Cliente da caixa (o que é diferente da LAN) ─────────────────────────

/**
 * Cliente do servidor próprio. Só o que a LAN não tem: o registro do
 * anfitrião ([hostRegister]) e o teste do endereço ([ping]). O resto
 * (info, envio, leitura da caixa) é o [PartyLanClient] mesmo — protocolo
 * idêntico, de propósito, para o runtime não ter dois caminhos.
 */
object PartyBoxClient {
    private val boxClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Testa se o servidor está no ar (GET / — o texto vem do script). */
    suspend fun ping(baseUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = baseUrl.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Endereço inválido.")
            val req = Request.Builder().url(url).get().build()
            boxClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("O servidor respondeu ${resp.code}.")
                if (!text.contains("AOTV")) {
                    throw IllegalStateException(
                        "Algo respondeu neste endereço, mas não é o servidor da Watch Party.",
                    )
                }
            }
        }
    }

    /**
     * Anfitrião: registra a sala no servidor e recebe o segredo dele
     * (o mesmo papel do `hostSecret` do [PartyLanServer] na LAN). Toda
     * sinalização do anfitrião precisa deste segredo no header
     * `x-aotv-peer-secret`.
     */
    suspend fun hostRegister(
        baseUrl: String,
        code: String,
        hostPeerId: String,
        hostName: String,
        title: String,
        tmdbId: Int = 0,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$baseUrl/party/host".toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Endereço inválido.")
            val body = JSONObject()
                .put("code", code)
                .put("hostPeerId", hostPeerId)
                .put("hostName", hostName)
                .put("title", title)
                .put("tmdbId", tmdbId)
                .toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url(url).post(body).build()
            boxClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException(
                    if (resp.code == 403) "Código inválido para o servidor."
                    else text.ifBlank { "O servidor respondeu ${resp.code}." },
                )
                val json = JSONObject(text)
                json.optString("secret").takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("O servidor não devolveu o segredo da sala.")
            }
        }
    }

    /** Lista de peers da sala, no formato do /party/info (p/ conferência). */
    fun parsePeers(info: JSONObject): List<Pair<String, String>> {
        val arr = info.optJSONArray("peers") ?: JSONArray()
        val out = ArrayList<Pair<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("peerId")
            if (id.isNotBlank()) out.add(id to o.optString("name"))
        }
        return out
    }
}
