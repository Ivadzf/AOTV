package com.aotv.app.data.debrid

import android.content.Context
import com.aotv.app.data.local.MAIN_PROFILE
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.torrent.TorrentMagnet
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Debrid do app. Guarda as contas POR PERFIL, com herança primária (ver
 * [accountsOwnerId]), diz quais torrents o serviço tem prontos e troca o
 * magnet pelo link direto na hora de tocar. O magnet continua sendo a fonte
 * guardada. O resto (ligado, preferido, esconder sem cache) é do aparelho.
 */
@Singleton
class DebridService @Inject constructor(
    @ApplicationContext context: Context,
    private val prefs: PlatformPrefs,
) {
    private val debridPrefs = context.getSharedPreferences("aotv_debrid", Context.MODE_PRIVATE)
    private val http = DebridHttp(
        com.aotv.app.data.remote.AppDns.mediaClient.newBuilder()
            .callTimeout(25, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    )
    private val rd = RealDebridApi(http)
    private val tb = TorBoxApi(http)
    private val pm = PremiumizeApi(http)
    private val ad = AllDebridApi(http)

    /**
     * Dono efetivo das contas: com "usar addons primários" ligado, o perfil
     * usa as contas do principal em vez das suas. Não existe flag própria
     * de debrid no Nuvio — a chave de debrid faz parte da "configuração
     * primária" (ver PlatformPrefs.addonOwnerId).
     */
    private fun accountsOwnerId(): String = prefs.addonOwnerId()

    @Volatile
    private var accountsOwner: String = accountsOwnerId()

    private val _accounts = MutableStateFlow(readAccounts(accountsOwner))
    val accounts: StateFlow<List<DebridAccount>> = _accounts.asStateFlow()

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<DebridSettings> = _settings.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Recarrega as contas do dono efetivo. Público para a importação da
     * conta Nuvio: depois de trocar de perfil, a leitura seguinte já vê as
     * contas do destino — sem esperar o coletor. O cache do serviço é do
     * dono antigo e sai junto (o que o serviço tinha pronto era da conta
     * antiga).
     */
    fun refreshAccounts() {
        val owner = accountsOwnerId()
        if (owner == accountsOwner) return
        accountsOwner = owner
        cache.clear()
        resolved.clear()
        _accounts.value = readAccounts(owner)
    }

    /** Conta que resolve os torrents agora. null com debrid desligado ou sem conta. */
    fun active(): DebridAccount? {
        val s = _settings.value
        if (!s.enabled) return null
        val list = _accounts.value
        return list.firstOrNull { it.provider.id == s.preferred } ?: list.firstOrNull()
    }

    // ── Contas ──────────────────────────────────────────────────────────────────

    /** Conecta com a chave colada. Confere no serviço antes de guardar. */
    suspend fun connectKey(provider: DebridProvider, key: String): Result<DebridAccount> = withContext(Dispatchers.IO) {
        val k = key.trim()
        if (k.length < 8) return@withContext Result.failure(IllegalArgumentException("Chave curta demais"))
        val info = when (provider) {
            DebridProvider.REAL_DEBRID -> rd.user(k)
            DebridProvider.TORBOX -> tb.user(k)
            DebridProvider.PREMIUMIZE -> pm.user(k)
            DebridProvider.ALL_DEBRID -> ad.user(k)
        } ?: return@withContext Result.failure(IllegalStateException("${provider.label} não aceitou essa chave"))
        val acc = DebridAccount(provider, k, info.first, info.second)
        save(acc)
        Result.success(acc)
    }

    suspend fun startDevice(provider: DebridProvider): Result<DeviceCode> = withContext(Dispatchers.IO) {
        val d = when (provider) {
            DebridProvider.REAL_DEBRID -> rd.deviceStart()
            DebridProvider.TORBOX -> tb.deviceStart()
            DebridProvider.PREMIUMIZE -> null
            DebridProvider.ALL_DEBRID -> null
        }
        if (d == null) Result.failure(IllegalStateException("${provider.label} não deu o código agora. Tente de novo ou use a chave."))
        else Result.success(d)
    }

    /** Uma consulta. Quem chama repete no intervalo do código até sair de Pending. */
    suspend fun pollDevice(d: DeviceCode): DevicePoll = withContext(Dispatchers.IO) {
        val r = when (d.provider) {
            DebridProvider.REAL_DEBRID -> rd.devicePoll(d)
            DebridProvider.TORBOX -> tb.devicePoll(d)
            DebridProvider.PREMIUMIZE -> DevicePoll.Failed("Premiumize só entra com a chave")
            DebridProvider.ALL_DEBRID -> DevicePoll.Failed("AllDebrid só entra com a chave")
        }
        if (r is DevicePoll.Done) save(r.account)
        r
    }

    fun disconnect(provider: DebridProvider) {
        val list = _accounts.value.filterNot { it.provider == provider }
        writeAccounts(list)
        cache.keys.removeAll { it.startsWith(provider.id + ":") }
        resolved.keys.removeAll { it.startsWith(provider.id + ":") }
    }

    fun setEnabled(on: Boolean) = writeSettings(_settings.value.copy(enabled = on))
    fun setPreferred(p: DebridProvider) = writeSettings(_settings.value.copy(preferred = p.id))
    fun setHideUncached(on: Boolean) = writeSettings(_settings.value.copy(hideUncached = on))

    private fun save(acc: DebridAccount) {
        writeAccounts(_accounts.value.filterNot { it.provider == acc.provider } + acc)
    }

    // ── Cache do serviço ────────────────────────────────────────────────────────

    /** "provedor:hash" → o serviço tem pronto. Vale enquanto o app está aberto. */
    private val cache = ConcurrentHashMap<String, Boolean>()

    /** O que já se sabe do torrent no serviço ativo. null quando ainda não foi consultado. */
    fun knownCached(magnetOrHash: String?): Boolean? {
        val a = active() ?: return null
        val h = hashOf(magnetOrHash) ?: return null
        return cache["${a.provider.id}:$h"]
    }

    /**
     * Consulta de uma vez os torrents da lista — SÓ quando a consulta é de
     * leitura, sem efeito na conta (Lote 17 item 9). TorBox e Premiumize
     * respondem em lote e não mexem em nada. O Real-Debrid e o AllDebrid
     * NÃO têm consulta sem efeito: o que o [check] antigo fazia era
     * RESOLVER os 3 primeiros magnets (upload na conta + apagar os não
     * cacheados) só p/ adivinhar o cache — e o `resolve()` na hora de tocar
     * já deixa o link pronto de qualquer jeito. Por isso RD/AD NÃO entram
     * aqui: o cache deles só se descobre resolvendo na hora de tocar (1x,
     * ver [resolve]), nunca ao listar fontes. Sem conta ativa, vazio.
     */
    suspend fun check(magnets: List<String>, season: Int = 0, episode: Int = 0): Map<String, Boolean> = withContext(Dispatchers.IO) {
        val a = active() ?: return@withContext emptyMap()
        val hashes = magnets.mapNotNull { hashOf(it) }.distinct()
        val todo = hashes.filter { cache["${a.provider.id}:$it"] == null }
        when (a.provider) {
            DebridProvider.TORBOX, DebridProvider.PREMIUMIZE -> if (todo.isNotEmpty()) {
                val ok = if (a.provider == DebridProvider.TORBOX) tb.cached(a.token, todo) else pm.cached(a.token, todo)
                todo.forEach { cache["${a.provider.id}:$it"] = it in ok }
            }
            // RD/AD: sem consulta de leitura — NÃO resolver p/ adivinhar cache.
            DebridProvider.REAL_DEBRID, DebridProvider.ALL_DEBRID -> Unit
        }
        hashes.mapNotNull { h -> cache["${a.provider.id}:$h"]?.let { h to it } }.toMap()
    }

    /** O debrid ativo responde consulta de cache só de leitura (TorBox/Premiumize)? */
    fun hasReadOnlyCacheCheck(): Boolean {
        val a = active() ?: return false
        return a.provider == DebridProvider.TORBOX || a.provider == DebridProvider.PREMIUMIZE
    }

    // ── Link direto ─────────────────────────────────────────────────────────────

    private data class Hit(val result: DebridResolve.Ok, val at: Long)
    /** Link pronto por 15 min (o serviço dá algumas horas, mas a fonte pode mudar). */
    private val resolved = ConcurrentHashMap<String, Hit>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<DebridResolve>>()

    /** Link já resolvido para o magnet, sem rede. Serve para o Chromecast. */
    fun resolvedNow(magnet: String?, season: Int = 0, episode: Int = 0): String? {
        val a = active() ?: return null
        val k = keyOf(a, magnet ?: return null, season, episode) ?: return null
        return resolved[k]?.takeIf { System.currentTimeMillis() - it.at < RESOLVED_TTL }?.result?.url
    }

    suspend fun resolve(magnet: String, season: Int = 0, episode: Int = 0): DebridResolve {
        var a = active() ?: return DebridResolve.NoAccount
        val spec = TorrentMagnet.parse(magnet) ?: return DebridResolve.Failed("Fonte sem torrent válido")
        val key = keyOf(a, magnet, season, episode)!!
        resolved[key]?.let { if (System.currentTimeMillis() - it.at < RESOLVED_TTL) return it.result }
        val mine = CompletableDeferred<DebridResolve>()
        val running = inFlight.putIfAbsent(key, mine)
        if (running != null) return running.await()
        var result: DebridResolve = DebridResolve.Failed("Cancelado")
        try {
            result = try {
                withContext(Dispatchers.IO) {
                    if (a.provider == DebridProvider.REAL_DEBRID && a.expiresAt > 0 && a.expiresAt - System.currentTimeMillis() < 120_000) {
                        rd.refresh(a)?.let { save(it); a = it }
                    }
                    // Magnet limpo (hash, trackers, nome) é o que os serviços entendem.
                    val clean = TorrentMagnet.forEngine(spec) + (spec.fileName?.let { "&dn=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
                    when (a.provider) {
                        DebridProvider.REAL_DEBRID -> rd.resolve(a.token, clean, spec, season, episode)
                        DebridProvider.TORBOX -> tb.resolve(a.token, clean, spec, season, episode)
                        DebridProvider.PREMIUMIZE -> pm.resolve(a.token, clean, spec, season, episode)
                        DebridProvider.ALL_DEBRID -> ad.resolve(a.token, clean, spec, season, episode)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DebridResolve.Failed(e.message ?: "Falha no ${a.provider.label}")
            }
            when (val r = result) {
                is DebridResolve.Ok -> { resolved[key] = Hit(r, System.currentTimeMillis()); cache["${a.provider.id}:${spec.infoHash}"] = true }
                DebridResolve.NotCached -> cache["${a.provider.id}:${spec.infoHash}"] = false
                else -> Unit
            }
            return result
        } finally {
            // Sai da fila mesmo cancelado, senão o próximo pedido do mesmo torrent esperaria para sempre.
            inFlight.remove(key, mine)
            mine.complete(result)
        }
    }

    // ── Nuvem do debrid (CinemaOS 6, lote v1.54.0) ──────────────────────────

    /**
     * Lista a nuvem da conta ativa: [key] vazio = raiz; pasta = chave de
     * [CloudKeys]. Honestidade do porte (e do CinemaOS): só TorBox e
     * Premiumize têm nuvem listável aqui — o Real-Debrid e o AllDebrid ficam
     * fora com recusa explicada, nunca uma lista vazia que pareça conta
     * limpa. Sem conta ativa (desligado ou sem conta), falha igual.
     */
    suspend fun cloudFiles(key: String = ""): Result<List<CloudFile>> = withContext(Dispatchers.IO) {
        val a = active() ?: return@withContext Result.failure(
            IllegalStateException("Nenhuma conta de debrid conectada (ou debrid desligado)")
        )
        runCatching {
            when (a.provider) {
                // Correção do review do lote 9: chave malformada (ou chave de
                // arquivo usada como pasta) LANÇA com motivo — lista vazia
                // silenciosa aqui era lida como "conta vazia".
                DebridProvider.PREMIUMIZE -> if (key.isBlank()) pm.cloudFolder(a.token, "")
                else CloudKeys.folderId(key)?.let { pm.cloudFolder(a.token, it) }
                    ?: throw IllegalStateException("Pasta da nuvem não reconhecida — abra a nuvem de novo")
                DebridProvider.TORBOX -> when {
                    key.isBlank() -> tb.cloudList(a.token)
                    key.startsWith("tb:") -> CloudKeys.folderId(key)?.let { tb.cloudTorrent(a.token, it) }
                        ?: throw IllegalStateException("Pasta da nuvem não reconhecida — abra a nuvem de novo")
                    else -> throw IllegalStateException("Chave de arquivo não é uma pasta — toque nele para tocar")
                }
                // RD/AD: fora do porte da nuvem (ver KDoc) — recusa com motivo.
                DebridProvider.REAL_DEBRID, DebridProvider.ALL_DEBRID ->
                    throw IllegalStateException("A nuvem do debrid hoje lista só TorBox e Premiumize — conecte uma dessas contas")
            }
        }
    }

    /**
     * Link tocável de um arquivo da nuvem: Premiumize já devolve o link na
     * listagem (usa direto); TorBox pede o `requestdl` agora. Falha com
     * motivo quando o serviço não libera.
     */
    suspend fun cloudPlayLink(file: CloudFile): Result<String> = withContext(Dispatchers.IO) {
        val a = active()
            ?: return@withContext Result.failure(IllegalStateException("Nenhuma conta de debrid conectada"))
        if (a.provider != file.provider) {
            return@withContext Result.failure(IllegalStateException("A conta em uso mudou — abra a nuvem de novo"))
        }
        runCatching {
            when (a.provider) {
                DebridProvider.PREMIUMIZE -> file.link.takeIf { it.startsWith("http") }
                    ?: throw IllegalStateException("Premiumize não trouxe o link deste arquivo — abra a pasta de novo")
                DebridProvider.TORBOX -> tb.cloudLink(a.token, file.torrentId, file.fileId)
                    ?: throw IllegalStateException("TorBox não liberou o link deste arquivo agora")
                // RD/AD nunca geram CloudFile (fora da nuvem) — defensivo.
                DebridProvider.REAL_DEBRID, DebridProvider.ALL_DEBRID ->
                    throw IllegalStateException("A nuvem do debrid hoje lista só TorBox e Premiumize")
            }
        }
    }

    /**
     * Manda um torrent que o serviço NÃO tem pronto para baixar na conta (Lote 10,
     * v1.20.0). O download fica no site do serviço — o app só confirma que entrou
     * na fila. Sem conta ativa, [DebridSend.Failed].
     */
    suspend fun sendUncached(magnet: String): DebridSend = withContext(Dispatchers.IO) {
        val a = active() ?: return@withContext DebridSend.Failed("Nenhuma conta de debrid conectada")
        val spec = TorrentMagnet.parse(magnet) ?: return@withContext DebridSend.Failed("Magnet inválido")
        val clean = TorrentMagnet.forEngine(spec) + (spec.fileName?.let { "&dn=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        runCatching {
            when (a.provider) {
                DebridProvider.REAL_DEBRID -> rd.queue(a.token, clean)
                DebridProvider.TORBOX -> tb.queue(a.token, clean)
                DebridProvider.PREMIUMIZE -> pm.queue(a.token, clean)
                DebridProvider.ALL_DEBRID -> ad.queue(a.token, clean)
            }
        }.getOrElse { DebridSend.Failed(it.message ?: "Falha no ${a.provider.label}") }
    }

    private fun keyOf(a: DebridAccount, magnet: String, season: Int, episode: Int): String? {
        val s = TorrentMagnet.parse(magnet) ?: return null
        return "${a.provider.id}:${s.infoHash}:${s.fileIdx}:${s.fileName}:${s.mustInclude}:$season:$episode"
    }

    private fun hashOf(magnetOrHash: String?): String? {
        if (magnetOrHash == null) return null
        if (Regex("^[0-9a-fA-F]{40}$").matches(magnetOrHash)) return magnetOrHash.lowercase()
        return TorrentMagnet.parse(magnetOrHash)?.infoHash
    }

    init {
        // Troca de perfil (ou da flag de primários) muda o dono das contas:
        // recarrega o fluxo para o dono novo. Fica no fim da classe de
        // propósito: o coletor escreve em `cache`/`resolved` (ver
        // [refreshAccounts]) e tudo o que ele toca já existe aqui. O
        // coletor também dispara na inscrição, com o dono atual —
        // [refreshAccounts] ignora quando o dono não mudou.
        scope.launch { prefs.profileId.collect { refreshAccounts() } }
        scope.launch { prefs.profiles.collect { refreshAccounts() } }
    }

    // ── Persistência ────────────────────────────────────────────────────────────

    private fun readAccounts(ownerId: String): List<DebridAccount> = runCatching {
        val arr = org.json.JSONArray(debridPrefs.getString(accountsKeyFor(ownerId), "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val p = DebridProvider.of(o.optString("p")) ?: return@mapNotNull null
            DebridAccount(
                p, o.optString("t"), o.optString("u"), o.optLong("pu"),
                o.optString("r"), o.optString("ci"), o.optString("cs"), o.optLong("ex"),
            ).takeIf { it.token.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun writeAccounts(list: List<DebridAccount>) {
        val arr = org.json.JSONArray()
        list.forEach {
            arr.put(
                org.json.JSONObject().put("p", it.provider.id).put("t", it.token).put("u", it.user).put("pu", it.premiumUntil)
                    .put("r", it.refresh).put("ci", it.clientId).put("cs", it.clientSecret).put("ex", it.expiresAt)
            )
        }
        debridPrefs.edit().putString(accountsKeyFor(accountsOwner), arr.toString()).apply()
        _accounts.value = list
    }

    private fun readSettings() = DebridSettings(
        enabled = debridPrefs.getBoolean("enabled", true),
        preferred = debridPrefs.getString("preferred", "").orEmpty(),
        hideUncached = debridPrefs.getBoolean("hide_uncached", false),
    )

    private fun writeSettings(s: DebridSettings) {
        debridPrefs.edit().putBoolean("enabled", s.enabled).putString("preferred", s.preferred).putBoolean("hide_uncached", s.hideUncached).apply()
        _settings.value = s
    }

    companion object {
        const val RESOLVED_TTL = 15 * 60_000L

        /**
         * Chave das contas de um dono na pref "aotv_debrid": "accounts" para
         * o principal, "accounts.p.<id>" para os demais — mesmo padrão de
         * [com.aotv.app.data.local.scopedKey], com o escopo depois do nome.
         * O principal usa a chave antiga, então quem já usava o app não
         * perde nada.
         */
        fun accountsKeyFor(ownerId: String): String =
            if (ownerId == MAIN_PROFILE) "accounts" else "accounts.p.$ownerId"
    }
}
