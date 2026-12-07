package com.aotv.app.data.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TV ao vivo. Guarda as fontes (listas M3U e contas Xtream), baixa os canais e o guia e lembra
 * favoritos e recentes. Canais e guia ficam em arquivo e a tela abre sem esperar a rede; a
 * atualização automática segue os intervalos das prefs (Lote 8: listas 24 h, guia 12 h).
 */
@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val platformPrefs: com.aotv.app.data.local.PlatformPrefs,
) {
    data class State(
        val sources: List<LiveSource> = emptyList(),
        val channels: List<LiveChannel> = emptyList(),
        val epg: Map<String, List<LiveProgram>> = emptyMap(),
        val favorites: Set<String> = emptySet(),
        val recents: List<String> = emptyList(),
        val loading: Boolean = false,
        val epgLoading: Boolean = false,
        val error: String? = null,
        val accounts: Map<String, XtreamAccount> = emptyMap(),
        /** Aba "Ao vivo" na barra de baixo. */
        val showInBar: Boolean = true,
        /**
         * Algum addon ligado tem catálogo de TV (Lote 15, Bloco 2 follow-up,
         * v1.25.0): a aba aparece mesmo sem M3U/Xtream. Só um cache (prefs
         * "aotv_live"), atualizado quando os catálogos carregam.
         */
        val hasAddonTv: Boolean = false,
    ) {
        val hasSources get() = sources.isNotEmpty()
    }

    private val prefs = context.getSharedPreferences("aotv_live", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "live").apply { mkdirs() }
    private val client = com.aotv.app.data.remote.AppDns.mediaClient.newBuilder()
        .callTimeout(90, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val lock = Mutex()

    // Frente 1 (item 1.5, v1.52.0): índice SQLite do guia — consultas por
    // janela instantâneas no lugar do cache JSON, com feed + alias p/ variantes.
    private val epgDb by lazy { EpgDb(context) }

    // Lote 8 (v1.18.0): avisos de formato Xtream da última atualização (fonte
    // que não libera o formato escolhido) e a hora da última atualização de
    // listas e de guia — o refresh automático compara com os intervalos das
    // prefs. O refresh de listas/guia NÃO é agendado em 2º plano (o WorkManager
    // do Lote 13, v1.23.0, serve só a alertas e gravações): a checagem acontece
    // ao abrir a aba Ao vivo + no manual.
    private val formatWarnings = mutableListOf<String>()
    private var lastListsAt: Long
        get() = prefs.getLong("live_last_lists_at", 0L)
        set(value) { prefs.edit().putLong("live_last_lists_at", value).apply() }
    private var lastEpgAt: Long
        get() = prefs.getLong("live_last_epg_at", 0L)
        set(value) { prefs.edit().putLong("live_last_epg_at", value).apply() }

    // FIDAL 5 (lote v1.54.0): logos que os feeds XMLTV trazem nos seus
    // `<channel><icon>` (id do guia minúsculo → URL). Em memória + meta
    // "epg_logos" no banco (sobrevive ao processo); carregado sob demanda.
    @Volatile private var epgFeedLogosLoaded = false
    @Volatile private var epgFeedLogos: Map<String, String> = emptyMap()
    private fun feedLogos(): Map<String, String> {
        if (!epgFeedLogosLoaded) {
            epgFeedLogos = runCatching {
                val raw = epgDb.meta("epg_logos") ?: "{}"
                val o = org.json.JSONObject(raw)
                val out = HashMap<String, String>()
                o.keys().forEach { k -> out[k] = o.optString(k) }
                out
            }.getOrDefault(emptyMap())
            epgFeedLogosLoaded = true
        }
        return epgFeedLogos
    }

    /** FIDAL 7 (lote v1.54.0): a atualização "na inicialização" roda 1× por processo. */
    private var epgStartupRefreshDone = false

    /** Intervalo da atualização das listas, em ms (pref por perfil, padrão 24 h). */
    fun listsIntervalMs(): Long = platformPrefs.liveRefreshListsHours.coerceIn(1, 168) * 3_600_000L

    /** Intervalo da atualização do guia, em ms (pref por perfil, padrão 12 h). */
    fun epgIntervalMs(): Long = platformPrefs.liveRefreshEpgHours.coerceIn(1, 168) * 3_600_000L

    private val _state = MutableStateFlow(
        State(
            sources = readSources(),
            favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(),
            recents = prefs.getString("recents", "").orEmpty().split('\n').filter { it.isNotBlank() },
            showInBar = prefs.getBoolean("show_in_bar", true),
            hasAddonTv = prefs.getBoolean("has_addon_tv", false),
        )
    )
    val state: StateFlow<State> = _state.asStateFlow()

    // Lote 15 (v1.25.0, Bloco 2 follow-up): canais de addon de TV com o
    // stream já resolvido no toque — SÓ em memória (a URL costuma trazer
    // token de validade curta e não pode ir p/ o disco); o player os
    // encontra pelo id "addon-tv:..." (ver [channel] e o estado do
    // LivePlayerViewModel). Acesso pela Main (ViewModels) — o synchronized
    // cobre leituras de outras threads.
    private val addonChannels = LinkedHashMap<String, LiveChannel>()

    /** Guarda o canal de addon com o stream resolvido (só em memória). */
    fun registerAddonChannel(channel: LiveChannel) {
        synchronized(addonChannels) { addonChannels[channel.id] = channel }
    }

    // Lote v1.47.3 — EPG dos canais de addon, derivado do meta do canal que o
    // catálogo de TV já baixou (ver epgFromMeta em AddonTvCatalogs). Só em
    // memória, separado do [State.epg]: o refreshEpg substitui o mapa das
    // listas INTEIRO e não pode apagar o dos addons (ids "addon-tv:...").
    private val addonEpg = LinkedHashMap<String, List<LiveProgram>>()

    /** Guia dos canais de addon (mapa id → programas). Substitui o anterior. */
    fun setAddonEpg(epg: Map<String, List<LiveProgram>>) {
        synchronized(addonEpg) {
            addonEpg.clear()
            addonEpg.putAll(epg)
        }
    }

    /** Canais de addon registrados (com o stream resolvido). */
    fun addonChannels(): List<LiveChannel> =
        synchronized(addonChannels) { addonChannels.values.toList() }

    /**
     * Assinatura dos addons ligados (URLs ordenadas): diz se a checagem de
     * catálogo de TV está desatualizada (addon instalado, ligado ou
     * desligado depois da última checagem).
     */
    fun addonTvSig(): String =
        platformPrefs.addons.value.filter { it.enabled }.map { it.url }.sorted().joinToString("\n")

    /** Assinatura da última checagem de catálogo de TV guardada. */
    fun addonTvCheckedSig(): String = prefs.getString("addon_tv_sig", "").orEmpty()

    /**
     * Guarda se algum addon ligado tem catálogo de TV (cache p/ a aba Ao
     * vivo aparecer sem M3U/Xtream) + a assinatura conferida. Só a aba lê
     * isto ([hasAddonTv] no [State]).
     */
    fun setAddonTvAvailable(has: Boolean) {
        prefs.edit().putBoolean("has_addon_tv", has).putString("addon_tv_sig", addonTvSig()).apply()
        _state.update { it.copy(hasAddonTv = has) }
    }

    init {
        // Abre com o que estava em arquivo. A atualização pela rede vem quando a tela pede.
        // Frente 1 (item 1.5, v1.52.0): o guia agora vive no índice SQLite —
        // o epg.json legado migra na primeira abertura e o resto lê do banco.
        val s = _state.value.sources.filter { it.enabled }
        val chans = s.flatMap { readChannels(it.id)?.first.orEmpty() }
        migrateLegacyEpgJson()
        runCatching { feedLogos() }
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                channels = chans,
                epg = epgDb.all(
                    now,
                    platformPrefs.liveGuideHoursBack.coerceIn(0, 48),
                    platformPrefs.liveGuideDaysAhead.coerceIn(1, 7),
                ),
            )
        }
    }

    /** Frente 1 (1.5): importa o epg.json legado para o SQLite na 1ª abertura e apaga o arquivo. */
    private fun migrateLegacyEpgJson() {
        val legacy = readEpg() ?: return
        if (epgDb.isEmpty()) {
            val feeds = HashMap<String, List<LiveProgram>>()
            val alias = HashMap<String, String>()
            legacy.first.forEach { (ch, progs) ->
                if (progs.isNotEmpty()) { feeds["f$ch"] = progs; alias[ch] = "f$ch" }
            }
            if (feeds.isNotEmpty()) epgDb.replaceAll(feeds, alias)
        }
        runCatching { File(dir, "epg.json").delete() }
    }

    // ── Fontes ──────────────────────────────────────────────────────────────────

    /**
     * Adiciona lista M3U por endereço. Valida o endereço antes de guardar: URL
     * inacessível ou sem `#EXTM3U` volta em [Result.failure] com a mensagem real.
     */
    suspend fun addM3u(name: String, url: String, epgUrl: String): Result<LiveSource> = try {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http", true)) { "Cole o endereço da lista (http ou https)" }
        validateM3uUrl(cleanUrl)
        val src = LiveSource(newId(), name.trim().ifBlank { hostOf(cleanUrl) }, LiveSourceType.M3U, url = cleanUrl, epgUrl = epgUrl.trim())
        writeSources(_state.value.sources + src)
        Result.success(src)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * Testa acessibilidade da URL M3U antes de salvar.
     * Retorna o começo do conteúdo em caso de sucesso (vazio quando o HEAD bastou).
     */
    private suspend fun validateM3uUrl(url: String): String = withContext(Dispatchers.IO) {
        val headReq = Request.Builder().url(url).head().build()
        val headResp = runCatching { client.newCall(headReq).execute() }.getOrNull()
        // Se HEAD não for suportado (405) ou falhar, tenta GET com range mínimo.
        if (headResp == null || headResp.code == 405) {
            headResp?.close()
            val getReq = Request.Builder().url(url).addHeader("Range", "bytes=0-511").build()
            client.newCall(getReq).execute().use { r ->
                if (!r.isSuccessful) throw Exception("URL inacessível (${r.code}): ${r.message}")
                val preview = r.body?.string() ?: ""
                if (preview.isNotBlank() && !preview.trimStart().startsWith("#EXTM3U")) {
                    throw Exception("URL não retornou uma playlist M3U válida")
                }
                return@withContext preview
            }
        }
        headResp?.use {
            if (!it.isSuccessful) throw Exception("URL inacessível (${it.code}): ${it.message}")
        }
        ""
    }

    /**
     * Importa playlist M3U por arquivo via SAF (Storage Access Framework).
     * [uri] vem de Intent.ACTION_OPEN_DOCUMENT. A URI fica guardada na fonte
     * ([LiveSource.isFileUri]) e o [refresh] a relê pelo ContentResolver.
     */
    suspend fun addM3uFromFile(
        context: Context,
        uri: Uri,
        name: String,
        epgUrl: String = "",
    ): Result<LiveSource> = try {
        withContext(Dispatchers.IO) {
            val doc = DocumentFile.fromSingleUri(context, uri)
                ?: throw Exception("Arquivo não encontrado")
            val mimeType = doc.type ?: ""
            require(
                mimeType.contains("mpegurl", ignoreCase = true)
                    || mimeType.contains("text", ignoreCase = true)
                    || doc.name?.endsWith(".m3u", ignoreCase = true) == true
                    || doc.name?.endsWith(".m3u8", ignoreCase = true) == true
            ) { "Arquivo não reconhecido como playlist M3U (tipo: $mimeType)" }
            val content = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw Exception("Não foi possível ler o arquivo")
            require(content.isNotEmpty()) { "Arquivo vazio" }
            val text = content.toString(Charsets.UTF_8)
            require(text.trimStart().startsWith("#EXTM3U")) {
                "Arquivo não começa com #EXTM3U — verifique se é uma playlist válida"
            }
            // Permissão persistida p/ reler o arquivo depois (o refresh usa a URI guardada).
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val source = LiveSource(
                id = UUID.randomUUID().toString(),
                name = name.ifBlank { doc.name ?: "M3U" },
                type = LiveSourceType.M3U,
                url = uri.toString(),
                epgUrl = epgUrl,
                enabled = true,
                isFileUri = true,
            )
            val parsed = M3uParser.parse(text, source.id)
            writeSources(_state.value.sources + source)
            writeChannels(source.id, parsed.channels, parsed.epgUrls)
            _state.update { it.copy(channels = it.channels + parsed.channels) }
            val epgUrls = (parsed.epgUrls + listOfNotNull(epgUrl.takeIf { it.startsWith("http", true) })).distinct()
            refreshEpg(parsed.channels, epgUrls, false)
            Result.success(source)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * Monta a URL de catch-up para um canal e programa.
     * [LiveProgram.start]/[stop] são epoch ms (como no resto do app); aqui viram segundos.
     * Suporta template explícito (`catchup-template`), `catchup-source=default`
     * (`?utc=&utcend=`), `append`, `timeshift` e Xtream nativo (`/live/` → `/timeshift/`).
     * Retorna null se o canal não tem catch-up ou o programa não é passado.
     */
    fun catchupUrl(channel: LiveChannel, program: LiveProgram): String? {
        if (channel.catchupDays <= 0) return null
        val start = program.start / 1000
        val stop = program.stop / 1000
        if (start <= 0 || stop <= 0) return null
        val nowSec = System.currentTimeMillis() / 1000
        if (start >= nowSec) return null // programa futuro — sem catch-up
        if (nowSec - start > channel.catchupDays * 86400L) return null // mais velho que catchupDays

        val baseUrl = channel.url.ifBlank { return null }
        val catchupSource = channel.catchupSource.ifBlank { null }
        val catchupTemplate = channel.catchupTemplate.ifBlank { null }

        return when {
            // 1. Template explícito na M3U (catchup-source + catchup-template)
            catchupTemplate != null -> catchupTemplate
                .replace("{utc}", "$start")
                .replace("{utcend}", "$stop")
                .replace("{Y}", java.time.format.DateTimeFormatter.ofPattern("yyyy")
                    .format(java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneOffset.UTC)))
                .replace("{m}", java.time.format.DateTimeFormatter.ofPattern("MM")
                    .format(java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneOffset.UTC)))
                .replace("{d}", java.time.format.DateTimeFormatter.ofPattern("dd")
                    .format(java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneOffset.UTC)))
                .replace("{hh}", java.time.format.DateTimeFormatter.ofPattern("HH")
                    .format(java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneOffset.UTC)))
                .replace("{duration}", "${stop - start}")

            // 2. catchup-source=default (ou ausente) → params utc/utcend
            catchupSource == "default" || catchupSource == null -> {
                val sep = if (baseUrl.contains('?')) '&' else '?'
                "$baseUrl${sep}utc=$start&utcend=$stop"
            }

            // 3. catchup-source=append
            catchupSource == "append" -> "$baseUrl$start-${stop - start}"

            // 4. catchup-source=timeshift
            catchupSource == "timeshift" -> {
                val duration = (stop - start) / 60
                val sep = if (baseUrl.contains('?')) '&' else '?'
                "$baseUrl${sep}timeshift=$duration"
            }

            // 5. Xtream: detecta padrão /live/ e usa action timeshift
            baseUrl.contains("/live/") -> {
                val parts = baseUrl.split("/live/")
                if (parts.size == 2) {
                    val serverPart = parts[0]
                    val rest = parts[1].split("/")
                    if (rest.size >= 3) {
                        val user = rest[0]
                        val pass = rest[1]
                        val streamId = rest[2].split(".")[0]
                        // Lote 8 (v1.18.0): com catch-up em HLS, a gravação vem em
                        // .m3u8 em vez de .ts. Só vale p/ o timeshift Xtream.
                        val ext = if (platformPrefs.liveCatchupHls) "m3u8" else "ts"
                        "$serverPart/timeshift/$user/$pass/${(stop - start) / 60}/$start/$streamId.$ext"
                    } else null
                } else null
            }

            else -> null
        }
    }

    /**
     * Edita metadados de uma fonte M3U existente.
     * Mantém o id e o estado enabled/disabled. Recarrega os canais se a URL mudou.
     */
    suspend fun updateM3u(
        id: String,
        name: String,
        url: String,
        epgUrl: String,
    ): Result<LiveSource> = try {
        val existing = getSource(id) ?: throw Exception("Fonte $id não encontrada")
        require(existing.type == LiveSourceType.M3U) { "Fonte $id não é M3U" }
        val cleanUrl = url.trim()
        val urlChanged = existing.url != cleanUrl
        if (urlChanged && cleanUrl.isNotBlank() && !cleanUrl.startsWith("content://")) {
            validateM3uUrl(cleanUrl)
        }
        val updated = existing.copy(name = name.trim().ifBlank { existing.name }, url = cleanUrl, epgUrl = epgUrl.trim())
        writeSources(_state.value.sources.map { if (it.id == id) updated else it })
        if (urlChanged) {
            deleteChannelsBySource(id)
            refresh(true)
        }
        Result.success(updated)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * Edita credenciais de uma fonte Xtream existente.
     * Revalida antes de salvar (mesmo padrão do addXtream) e recarrega os canais.
     */
    suspend fun updateXtream(
        id: String,
        name: String,
        server: String,
        user: String,
        pass: String,
    ): Result<LiveSource> = try {
        val existing = getSource(id) ?: throw Exception("Fonte $id não encontrada")
        require(existing.type == LiveSourceType.XTREAM) { "Fonte $id não é Xtream" }
        val (base, acc) = validateXtreamAccount(server, user, pass).getOrThrow()
        val updated = existing.copy(
            name = name.trim().ifBlank { existing.name },
            server = base,
            user = user.trim(),
            pass = pass,
        )
        writeSources(_state.value.sources.map { if (it.id == id) updated else it })
        _state.update { it.copy(accounts = it.accounts + (id to acc)) }
        deleteChannelsBySource(id)
        refresh(true)
        Result.success(updated)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * Atualiza os dados da conta Xtream (status, vencimento, telas em uso)
     * sem tocar nos canais. Lote 20 (v1.30.0): a conta era buscada só ao
     * adicionar/editar a fonte e ao abrir o app — o botão "Atualizar conta"
     * na tela de fontes revalida na hora.
     */
    suspend fun refreshAccount(id: String): Result<XtreamAccount> = try {
        val existing = getSource(id) ?: throw Exception("Fonte $id não encontrada")
        require(existing.type == LiveSourceType.XTREAM) { "Fonte $id não é Xtream" }
        val (_, acc) = validateXtreamAccount(existing.server, existing.user, existing.pass).getOrThrow()
        _state.update { it.copy(accounts = it.accounts + (id to acc)) }
        Result.success(acc)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * OwnTV 3 (lote v1.54.0) — salva os AJUSTES POR FONTE (User-Agent,
     * Referer, "Desistir após" e correção do relógio do catch-up) sem
     * tocar em credenciais nem recarregar canais.
     */
    suspend fun updateTuning(
        id: String,
        userAgent: String,
        referer: String,
        tuneTimeoutSecs: Int,
        catchupOffsetMin: Int,
    ): Result<LiveSource> = try {
        val existing = getSource(id) ?: throw Exception("Fonte $id não encontrada")
        val updated = existing.copy(
            userAgent = userAgent.trim(),
            referer = referer.trim(),
            tuneTimeoutSecs = tuneTimeoutSecs.coerceIn(0, 600),
            catchupOffsetMin = catchupOffsetMin.coerceIn(-720, 720),
        )
        writeSources(_state.value.sources.map { if (it.id == id) updated else it })
        Result.success(updated)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * OwnTV 4 (lote v1.54.0) — TESTE DA FONTE com veredito: "Conexão
     * correta", recusa de acesso (HTTP 401/403), "Esta assinatura
     * expirou" e "Conexões: X de Y em uso". M3U por arquivo não testa
     * pela rede. [Result.failure] carrega o motivo no texto.
     */
    suspend fun testSource(id: String): Result<String> = withContext(Dispatchers.IO) {
        val src = getSource(id) ?: return@withContext Result.failure(Exception("Fonte não encontrada"))
        // FIDALGO (lote v1.54.0): portal Stalker — o veredito é o HANDSHAKE
        // (o portal aceitou o MAC/identidade) + a contagem de canais.
        if (src.type == LiveSourceType.STALKER) {
            return@withContext try {
                val canais = StalkerPortal.channels(client, stalkerCreds(src))
                if (canais.isEmpty()) Result.failure(Exception("O portal aceitou o MAC, mas não trouxe canais"))
                else Result.success("Conexão correta — o portal aceitou o MAC e entregou ${canais.size} canais")
            } catch (e: Exception) {
                Result.failure(Exception(e.message ?: "O portal recusou a conexão"))
            }
        }
        when {
            src.type == LiveSourceType.M3U && src.isFileUri ->
                Result.success("Fonte local por arquivo — nada a testar pela rede")
            src.type == LiveSourceType.M3U -> {
                val url = src.url
                if (!url.startsWith("http", true)) {
                    Result.failure(Exception("A fonte não tem um endereço válido"))
                } else {
                    try {
                        client.newCall(Request.Builder().url(url).addHeader("Range", "bytes=0-511").build()).execute().use { r ->
                            when {
                                r.code == 401 || r.code == 403 ->
                                    Result.failure(Exception("A lista recusou o acesso (HTTP ${r.code}) — confira o endereço ou o token"))
                                !r.isSuccessful ->
                                    Result.failure(Exception("A lista respondeu HTTP ${r.code}"))
                                else -> {
                                    val head = r.peekBody(512).string().trimStart()
                                    if (head.startsWith("#EXTM3U")) Result.success("Conexão correta — a lista respondeu e é um M3U válido")
                                    else Result.failure(Exception("O endereço respondeu, mas o começo do arquivo não é uma lista M3U"))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Result.failure(Exception("Não consegui abrir a lista: ${e.message ?: "erro de rede"}"))
                    }
                }
            }
            else -> {
                val json = getText("${src.server}/player_api.php?username=${enc(src.user)}&password=${enc(src.pass)}")
                    ?: return@withContext Result.failure(Exception("Servidor não aceitou usuário e senha"))
                val acc = XtreamParser.account(json)
                    ?: return@withContext Result.failure(Exception("Servidor não aceitou usuário e senha"))
                val conns = when {
                    acc.maxConnections > 0 -> "Conexões: ${acc.activeConnections} de ${acc.maxConnections} em uso"
                    acc.activeConnections > 0 -> "${acc.activeConnections} telas em uso"
                    else -> null
                }
                val expires = if (acc.expiresAt > 0) {
                    " · vence em " + java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(acc.expiresAt))
                } else ""
                when (acc.status.lowercase()) {
                    "active" -> Result.success("Conexão correta$expires" + (conns?.let { " · $it" } ?: ""))
                    "expired" -> Result.failure(Exception("Esta assinatura expirou" + (conns?.let { " · $it" } ?: "")))
                    "banned", "disabled" -> Result.failure(Exception("A conta está ${acc.status.lowercase()} no servidor"))
                    else -> Result.success("O servidor diz: '" + acc.status + "'" + (conns?.let { " · $it" } ?: ""))
                }
            }
        }
    }

    /** Confere usuário e senha no servidor Xtream. Devolve a base normalizada e a conta. */
    private suspend fun validateXtreamAccount(
        server: String,
        user: String,
        pass: String,
    ): Result<Pair<String, XtreamAccount>> = withContext(Dispatchers.IO) {
        val base = normalizeServer(server)
            ?: return@withContext Result.failure(IllegalArgumentException("Endereço do servidor inválido"))
        val acc = getText("$base/player_api.php?username=${enc(user)}&password=${enc(pass)}")?.let(XtreamParser::account)
            ?: return@withContext Result.failure(IllegalStateException("Servidor não aceitou usuário e senha"))
        Result.success(base to acc)
    }

    private fun getSource(id: String): LiveSource? = _state.value.sources.firstOrNull { it.id == id }

    /** Apaga o cache de canais de uma fonte (p/ recarregar depois de editar). */
    private fun deleteChannelsBySource(id: String) {
        File(dir, "ch_$id.json").delete()
        _state.update { st -> st.copy(channels = st.channels.filterNot { it.sourceId == id }) }
    }

    /** Confere a conta no servidor antes de guardar. */
    suspend fun addXtream(name: String, server: String, user: String, pass: String, epgUrl: String = ""): Result<LiveSource> = withContext(Dispatchers.IO) {
        val base = normalizeServer(server) ?: return@withContext Result.failure(IllegalArgumentException("Endereço do servidor inválido"))
        val acc = getText("$base/player_api.php?username=${enc(user)}&password=${enc(pass)}")?.let(XtreamParser::account)
            ?: return@withContext Result.failure(IllegalStateException("Servidor não aceitou usuário e senha"))
        val src = LiveSource(newId(), name.trim().ifBlank { hostOf(base) }, LiveSourceType.XTREAM, server = base, user = user.trim(), pass = pass, epgUrl = epgUrl.trim())
        writeSources(_state.value.sources + src)
        _state.update { it.copy(accounts = it.accounts + (src.id to acc)) }
        Result.success(src)
    }

    // ── Portal Stalker (FIDALGO, lote v1.54.0) ──────────────────────────────────────────────────────────────────────

    /** Identidade Stalker de uma fonte (portal + MAC + serial/device IDs/assinatura). */
    private fun stalkerCreds(s: LiveSource): StalkerCredentials = StalkerCredentials(
        portal = s.server,
        mac = s.stalkerMac,
        serial = s.stalkerSerial,
        deviceId = s.stalkerDeviceId,
        deviceId2 = s.stalkerDeviceId2,
        signature = s.stalkerSignature,
    )

    /**
     * Confere o portal ANTES de guardar (mesmo padrão do addXtream): handshake
     * + lista de canais. O MAC em branco é gerado aqui (faixa MAG 00:1A:79) e
     * FICA SALVO na fonte — estável entre atualizações, como um aparelho.
     */
    suspend fun addStalker(
        name: String,
        portal: String,
        mac: String,
        serial: String,
        deviceId: String,
        deviceId2: String,
        signature: String,
        epgUrl: String = "",
    ): Result<LiveSource> = withContext(Dispatchers.IO) {
        try {
            val base = StalkerPortal.normalizePortal(portal)
                ?: return@withContext Result.failure(IllegalArgumentException("Endereço do portal inválido"))
            val macLimpo = mac.trim()
            when {
                macLimpo.isEmpty() -> Unit // gera abaixo e salva
                !StalkerPortal.macValida(macLimpo) ->
                    return@withContext Result.failure(IllegalArgumentException("MAC inválido — use o formato 00:1A:79:00:00:00"))
            }
            val macFinal = macLimpo.ifBlank { StalkerPortal.newMac() }
            val creds = StalkerCredentials(base, macFinal, serial.trim(), deviceId.trim(), deviceId2.trim(), signature.trim())
            val canais = StalkerPortal.channels(client, creds)
            if (canais.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("O portal aceitou o MAC, mas não trouxe canais"))
            }
            val src = LiveSource(
                newId(), name.trim().ifBlank { hostOf(base) }, LiveSourceType.STALKER,
                server = base, epgUrl = epgUrl.trim(),
                stalkerMac = macFinal, stalkerSerial = serial.trim(),
                stalkerDeviceId = deviceId.trim(), stalkerDeviceId2 = deviceId2.trim(),
                stalkerSignature = signature.trim(),
            )
            writeSources(_state.value.sources + src)
            Result.success(src)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Edita um portal Stalker (revalida o handshake; trocar o portal recarrega os canais). */
    suspend fun updateStalker(
        id: String,
        name: String,
        portal: String,
        mac: String,
        serial: String,
        deviceId: String,
        deviceId2: String,
        signature: String,
        epgUrl: String = "",
    ): Result<LiveSource> = withContext(Dispatchers.IO) {
        try {
            val atual = getSource(id) ?: return@withContext Result.failure(IllegalArgumentException("Fonte não encontrada"))
            val base = StalkerPortal.normalizePortal(portal)
                ?: return@withContext Result.failure(IllegalArgumentException("Endereço do portal inválido"))
            val macLimpo = mac.trim()
            when {
                macLimpo.isEmpty() && atual.stalkerMac.isBlank() -> Unit // gera abaixo
                macLimpo.isNotEmpty() && !StalkerPortal.macValida(macLimpo) ->
                    return@withContext Result.failure(IllegalArgumentException("MAC inválido — use o formato 00:1A:79:00:00:00"))
            }
            val macFinal = macLimpo.ifBlank { atual.stalkerMac.ifBlank { StalkerPortal.newMac() } }
            val creds = StalkerCredentials(base, macFinal, serial.trim(), deviceId.trim(), deviceId2.trim(), signature.trim())
            val canais = StalkerPortal.channels(client, creds)
            if (canais.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("O portal aceitou o MAC, mas não trouxe canais"))
            }
            val updated = atual.copy(
                name = name.trim().ifBlank { atual.name },
                server = base,
                epgUrl = epgUrl.trim(),
                stalkerMac = macFinal,
                stalkerSerial = serial.trim(),
                stalkerDeviceId = deviceId.trim(),
                stalkerDeviceId2 = deviceId2.trim(),
                stalkerSignature = signature.trim(),
            )
            if (atual.server != base) deleteChannelsBySource(id)
            writeSources(_state.value.sources.map { if (it.id == id) updated else it })
            // Correção do review do lote 13: trocar o portal APAGAVA os canais
            // do cache e da lista e nada os buscava de volta até o próximo
            // refresh — a mensagem do ViewModel contava "0 canais" logo depois
            // de uma edição que o portal acabou de validar. Mesmo padrão do
            // updateM3u (recarrega quando a URL muda): refresh(true) traz os
            // canais do portal novo na hora. O updateStalker já roda em
            // withContext(IO); o precedente do updateXtream prova que não há
            // deadlock com o lock do refresh.
            if (atual.server != base) refresh(true)
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolve o link DIRETO de um canal Stalker na hora de tocar (handshake →
     * create_link) e registra o canal resolvido (só em memória, mesmo padrão
     * do canal de addon — o player acha pelo id em [channel]). O `cmd` cru do
     * portal não toca.
     */
    suspend fun resolveStalkerChannel(channel: LiveChannel): Result<LiveChannel> = withContext(Dispatchers.IO) {
        try {
            val src = getSource(channel.sourceId) ?: throw IllegalStateException("Fonte do canal não encontrada")
            if (src.type != LiveSourceType.STALKER) throw IllegalStateException("O canal não é de Portal Stalker")
            val creds = stalkerCreds(src)
            val token = StalkerPortal.handshake(client, creds)
            val link = StalkerPortal.createLink(client, creds, token, channel.url)
            val resolved = channel.copy(url = link)
            synchronized(stalkerResolved) { stalkerResolved[channel.id] = resolved }
            Result.success(resolved)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun setEnabled(id: String, on: Boolean) {
        writeSources(_state.value.sources.map { if (it.id == id) it.copy(enabled = on) else it })
        val s = _state.value.sources.filter { it.enabled }
        _state.update { st -> st.copy(channels = s.flatMap { readChannels(it.id)?.first.orEmpty() }) }
    }

    fun remove(id: String) {
        writeSources(_state.value.sources.filterNot { it.id == id })
        File(dir, "ch_$id.json").delete()
        _state.update { st -> st.copy(channels = st.channels.filterNot { it.sourceId == id }, accounts = st.accounts - id) }
    }

    fun setShowInBar(on: Boolean) {
        prefs.edit().putBoolean("show_in_bar", on).apply()
        _state.update { it.copy(showInBar = on) }
    }

    // ── Canais e guia ───────────────────────────────────────────────────────────

    /** Atualiza canais (e depois o guia). [force] ignora o arquivo e baixa tudo de novo. */
    suspend fun refresh(force: Boolean = false) = lock.withLock {
        withContext(Dispatchers.IO) {
            val sources = _state.value.sources.filter { it.enabled }
            if (sources.isEmpty()) { _state.update { it.copy(channels = emptyList(), error = null) }; return@withContext }
            _state.update { it.copy(loading = true, error = null) }
            formatWarnings.clear()
            val errors = mutableListOf<String>()
            val epgUrls = LinkedHashSet<String>()
            val all = ArrayList<LiveChannel>()
            for (s in sources) {
                val cached = readChannels(s.id)
                val fresh = cached != null && System.currentTimeMillis() - cached.third < listsIntervalMs()
                val (chans, urls) = if (!force && fresh) cached!!.first to cached.second
                else runCatching { fetch(s) }.getOrNull()?.also { (c, u) -> writeChannels(s.id, c, u) } ?: run {
                    errors += s.name
                    (cached?.first.orEmpty()) to (cached?.second.orEmpty())
                }
                all += chans
                epgUrls += urls
                if (s.epgUrl.startsWith("http", true)) epgUrls += s.epgUrl
            }
            lastListsAt = System.currentTimeMillis()
            val errorParts = mutableListOf<String>()
            if (errors.isNotEmpty()) errorParts += "Não deu para atualizar ${errors.joinToString(", ")}. Mostrando o que estava salvo."
            if (formatWarnings.isNotEmpty()) {
                val label = if (platformPrefs.liveXtreamFormat == "hls") "HLS" else "TS"
                errorParts += "Formato $label indisponível em ${formatWarnings.joinToString(", ")} — usando o formato da conta."
            }
            _state.update {
                it.copy(
                    channels = all, loading = false,
                    error = errorParts.joinToString(" ").takeIf { it.isNotBlank() },
                )
            }
            refreshEpg(all, epgUrls.toList(), force)
        }
    }

    /**
     * Atualiza sozinho ao abrir a aba Ao vivo (Lote 8, v1.18.0): se passou o
     * intervalo das listas, baixa tudo; senão, só o guia se passou o dele.
     * Não há agendamento em 2º plano (sem WorkManager no app) — a checagem
     * é na abertura + no botão "Atualizar agora".
     */
    suspend fun refreshIfStale() {
        val now = System.currentTimeMillis()
        if (now - lastListsAt >= listsIntervalMs()) refresh(true) else refresh(false)
    }

    /**
     * Extensão do stream Xtream (Lote 8, v1.18.0). "auto" usa o da conta
     * (m3u8 quando a conta deixa, senão ts); "ts"/"hls" forçam o formato.
     * Se a conta não libera o formato escolhido, volta ao da conta e anota
     * o aviso, que o [refresh] mostra como erro real na tela.
     */
    private fun xtreamExt(acc: XtreamAccount?, sourceName: String): String {
        val auto = if (acc == null || acc.formats.isEmpty() || "m3u8" in acc.formats) "m3u8" else "ts"
        return when (platformPrefs.liveXtreamFormat) {
            "ts" -> {
                if (acc != null && acc.formats.isNotEmpty() && "ts" !in acc.formats) {
                    formatWarnings += sourceName
                    auto
                } else "ts"
            }
            "hls" -> {
                if (acc != null && acc.formats.isNotEmpty() && "m3u8" !in acc.formats) {
                    formatWarnings += sourceName
                    auto
                } else "m3u8"
            }
            else -> auto
        }
    }

    private fun fetch(s: LiveSource): Pair<List<LiveChannel>, List<String>>? = when (s.type) {
        LiveSourceType.M3U -> {
            // Lista por arquivo (SAF): relê pelo ContentResolver, não por HTTP.
            val text = if (s.isFileUri || s.url.startsWith("content://", true)) {
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(s.url))
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            } else getText(s.url)
            text?.let { M3uParser.parse(it, s.id) }?.takeIf { it.channels.isNotEmpty() }?.let { it.channels to it.epgUrls }
        }
        LiveSourceType.XTREAM -> {
            val base = "${s.server}/player_api.php?username=${enc(s.user)}&password=${enc(s.pass)}"
            val acc = getText(base)?.let(XtreamParser::account)
            if (acc != null) _state.update { it.copy(accounts = it.accounts + (s.id to acc)) }
            val ext = xtreamExt(acc, s.name)
            val groups = getText("$base&action=get_live_categories")?.let(XtreamParser::categories).orEmpty()
            getText("$base&action=get_live_streams")?.let { XtreamParser.live(it, s, groups, ext) }?.takeIf { it.isNotEmpty() }
                ?.let { it to listOf("${s.server}/xmltv.php?username=${enc(s.user)}&password=${enc(s.pass)}") }
        }
        // FIDALGO (lote v1.54.0): canais do portal com o `cmd` cru no url —
        // o link DIRETO sai do create_link na hora de tocar
        // ([resolveStalkerChannel]). Sem guia do portal (get_short_epg fica
        // de fora): o XMLTV extra da fonte (s.epgUrl) é o caminho do guia.
        LiveSourceType.STALKER -> {
            val canais = StalkerPortal.channelsBlocking(client, stalkerCreds(s))
            canais.takeIf { it.isNotEmpty() }?.let { lista ->
                lista.map { ch ->
                    LiveChannel(
                        id = "${s.id}:${ch.id}",
                        sourceId = s.id,
                        name = ch.name,
                        url = ch.cmd,
                        logo = ch.logo,
                        group = ch.genre,
                        number = ch.number,
                    )
                } to listOfNotNull(s.epgUrl.takeIf { it.startsWith("http", true) })
            }
        }
    }

    // ── On Demand Xtream (Lote 9, v1.19.0) ───────────────────────────────────

    /** Contas Xtream ativas. O On Demand usa SÓ elas — nenhuma outra forma de login. */
    fun xtreamSources(): List<LiveSource> =
        _state.value.sources.filter { it.enabled && it.type == LiveSourceType.XTREAM }

    /** Base do player_api.php de uma fonte Xtream. */
    private fun xtreamApi(s: LiveSource) =
        "${s.server}/player_api.php?username=${enc(s.user)}&password=${enc(s.pass)}"

    /**
     * Extensão do VOD: a que a API declara (container_extension) quando vem;
     * sem ela, a do formato Xtream configurado ([xtreamExt]).
     */
    private fun vodExt(acc: XtreamAccount?, sourceName: String, containerExt: String): String {
        val ext = containerExt.trim().lowercase()
        if (ext.isNotBlank()) return ext
        return xtreamExt(acc, sourceName)
    }

    /** URL do filme Xtream: /movie/usuario/senha/id.ext (mesmo padrão do ao vivo). */
    fun vodStreamUrl(source: LiveSource, item: VodItem): String {
        val base = source.server.trimEnd('/')
        val ext = vodExt(_state.value.accounts[source.id], source.name, item.containerExtension)
        return "$base/movie/${enc(source.user)}/${enc(source.pass)}/${item.id}.$ext"
    }

    /** URL do episódio Xtream: /series/usuario/senha/idEpisodio.ext. */
    fun episodeStreamUrl(source: LiveSource, episode: VodEpisode): String {
        val base = source.server.trimEnd('/')
        val ext = vodExt(_state.value.accounts[source.id], source.name, episode.containerExtension)
        return "$base/series/${enc(source.user)}/${enc(source.pass)}/${episode.id}.$ext"
    }

    /**
     * On Demand de uma conta Xtream: categorias + filmes (get_vod_streams) ou
     * séries (get_series). Devolve null quando a LISTA não veio (rede/servidor
     * falhou) — lista vazia é honesta (a conta não tem nada ali), não erro.
     */
    suspend fun fetchOnDemand(source: LiveSource, series: Boolean): Pair<List<VodCategory>, List<VodItem>>? = withContext(Dispatchers.IO) {
        val base = xtreamApi(source)
        val catAction = if (series) "get_series_categories" else "get_vod_categories"
        val listAction = if (series) "get_series" else "get_vod_streams"
        val catText = getText("$base&action=$catAction")
        val groups = catText?.let(XtreamParser::categories).orEmpty()
        val cats = catText?.let(XtreamParser::categoryList).orEmpty()
        val listText = getText("$base&action=$listAction") ?: return@withContext null
        cats.ifEmpty { groups.entries.map { VodCategory(it.key, it.value) } } to
            XtreamParser.vod(listText, source, groups, series)
    }

    /** Detalhe de uma série (get_series_info): info + episódios por temporada. */
    suspend fun fetchSeriesDetail(source: LiveSource, seriesId: String): VodSeriesDetail? = withContext(Dispatchers.IO) {
        val base = xtreamApi(source)
        getText("$base&action=get_series_info&series_id=${enc(seriesId)}")
            ?.let { XtreamParser.seriesInfo(it, seriesId, source) }
    }

    /** Detalhe de um filme (get_vod_info): preenche os campos que a lista não trouxe. */
    suspend fun fetchVodInfo(source: LiveSource, item: VodItem): VodItem = withContext(Dispatchers.IO) {
        val base = xtreamApi(source)
        getText("$base&action=get_vod_info&vod_id=${enc(item.id)}")
            ?.let { XtreamParser.vodInfo(it, item) } ?: item
    }

    private suspend fun refreshEpg(channels: List<LiveChannel>, urls: List<String>, force: Boolean) {
        if (channels.isEmpty()) return
        // Lote 8 (v1.18.0): a janela do guia vem das prefs (dias à frente e
        // horas para trás). Frente 1 (item 1.5, v1.52.0): até 48 h para trás
        // (padrão) — mudar a janela invalida o cache guardado.
        val daysAhead = platformPrefs.liveGuideDaysAhead.coerceIn(1, 7)
        val hoursBack = platformPrefs.liveGuideHoursBack.coerceIn(0, 48)
        val now = System.currentTimeMillis()
        // O Assign EPG entra na assinatura: trocar a associação força o
        // download do guia novo junto com o resto.
        val sig = (urls.joinToString("|") + channels.size + "|$daysAhead|$hoursBack|" + platformPrefs.liveEpgAssign.hashCode())
        if (!force && epgDb.meta("sig") == sig && now - (epgDb.meta("at")?.toLongOrNull() ?: 0L) < epgIntervalMs()) {
            _state.update { it.copy(epg = epgDb.all(now, hoursBack, daysAhead)) }
            lastEpgAt = System.currentTimeMillis()
            return
        }
        _state.update { it.copy(epgLoading = true) }
        // Casamento multi-chave (Frente 1, item 1.3): id exato, nome
        // normalizado e chave regional guide-region:<país>:<nome>.
        val wanted = HashMap<String, MutableList<String>>()
        val names = HashMap<String, MutableList<String>>()
        val regions = HashMap<String, String>()
        channels.forEach { c ->
            // Lote 12 (v1.22.0): o Assign EPG manual também entra no
            // "wanted" — o guia associado é baixado junto com o resto.
            val effId = effectiveEpgId(c)
            if (effId.isNotBlank()) wanted.getOrPut(effId.lowercase()) { mutableListOf() } += c.id
            // Sentinela "nenhum guia" (Frente 1, item 1.4 — fix pós-teste): o
            // canal marcado com EPG_NONE fica SEM programação DE VERDADE. Sem
            // isto o effId só tirava o canal do casamento por id, mas ele
            // continuava no casamento por nome/regional — o bug do "A&E HD ²":
            // escolher "Nenhum guia (esconder a programação)" não escondia nada.
            if (platformPrefs.liveEpgAssign[c.id] == com.aotv.app.data.local.PlatformPrefs.EPG_NONE) return@forEach
            val norm = XmltvParser.norm(c.name)
            if (norm.isNotBlank()) {
                names.getOrPut(norm) { mutableListOf() } += c.id
                val region = XmltvParser.regionOf(c.name)
                if (region.isNotBlank()) {
                    regions[c.id] = region
                    // Canais do mesmo país com o mesmo nome-base partilham a
                    // identidade — variantes HD/FHD/SD/LQ de um canal casam
                    // mesmo quando só uma tem o id do provedor.
                    names.getOrPut("r:$region:$norm") { mutableListOf() } += c.id
                }
            }
        }
        val merged = HashMap<String, List<LiveProgram>>()
        // FIDAL 5 (lote v1.54.0): os feeds baixam na ORDEM DE PRIORIDADE
        // (salva pelo usuário; sem ordem salva, a ordem de chegada) e a
        // junção é "primeira que cobre vence" — quando duas fontes listam o
        // mesmo canal, vale a que está mais acima na lista.
        val orderedUrls = EpgFeeds.ordered(urls, platformPrefs.liveEpgFeedOrder)
        platformPrefs.liveEpgFeedOrder = EpgFeeds.remembered(urls, platformPrefs.liveEpgFeedOrder)
        // Logos do feed (`<channel><icon>`): coletados num mapa VAZIO na
        // ordem dos feeds — o primeiro da ordem que trouxer o logo do canal
        // vence (correção do review do lote 6: semear com os persistidos
        // fazia o logo ANTIGO vencer o feed de maior prioridade). Ao
        // persistir, o fresco sobrepõe o antigo; o persistido fica só para
        // o canal que nenhum feed cobriu nesta rodada.
        val feedLogosNovos = LinkedHashMap<String, String>()
        fun downloadParse(u: String): Map<String, List<LiveProgram>>? = runCatching {
            client.newCall(Request.Builder().url(u).header("User-Agent", "AOTV").build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val raw = BufferedInputStream(r.body!!.byteStream())
                raw.mark(2)
                val gz = raw.read() == 0x1f && raw.read() == 0x8b
                raw.reset()
                val input = if (gz || u.substringBefore('?').endsWith(".gz", true)) GZIPInputStream(raw) else raw
                XmltvParser.parse(input, wanted, names, now, hoursBack, daysAhead, regions, feedLogosNovos)
            }
        }.getOrNull()
        for (u in orderedUrls) {
            val parsed = downloadParse(u) ?: continue
            for ((k, v) in parsed) if (merged[k] == null && v.isNotEmpty()) merged[k] = v
        }
        val logosFinais = LinkedHashMap<String, String>(feedLogos())
        feedLogosNovos.forEach { (k, v) -> logosFinais[k] = v }
        if (logosFinais != feedLogos()) {
            epgFeedLogos = logosFinais
            epgFeedLogosLoaded = true
            epgDb.putMeta("epg_logos", org.json.JSONObject(logosFinais).toString())
        }
        // Frente 1 (item 1.1): fontes M3U sem url-tvg (ex.: lista Ramys) —
        // deriva o xmltv.php do painel das URLs de stream e tenta os
        // candidatos com medição de cobertura.
        discoverPanelEpg(channels, merged, wanted, names, regions, now, hoursBack, daysAhead)
        if (merged.isNotEmpty()) {
            // Frente 1 (item 1.3): programas guardados UMA vez por feed + alias
            // canal → feed. Canais que casam com o mesmo elemento do guia
            // (variantes HD/FHD/SD) apontam para o MESMO feed — o dado não é
            // duplicado no banco nem em memória.
            val feeds = HashMap<String, List<LiveProgram>>()
            val alias = HashMap<String, String>()
            val keyOf = java.util.IdentityHashMap<List<LiveProgram>, String>()
            merged.forEach { (ch, list) ->
                if (list.isEmpty()) return@forEach
                val feed = keyOf.getOrPut(list) { "f$ch" }
                feeds[feed] = list
                alias[ch] = feed
            }
            epgDb.replaceAll(feeds, alias)
            epgDb.putMeta("sig", sig)
            epgDb.putMeta("at", System.currentTimeMillis().toString())
            lastEpgAt = System.currentTimeMillis()
        }
        // Frente 1 (item 1.2): short EPG por stream_id — vence onde cobre
        // (dado mais fresco do que o XMLTV tem prioridade).
        fetchShortEpg(channels, now)
        _state.update {
            it.copy(epg = epgDb.all(System.currentTimeMillis(), hoursBack, daysAhead), epgLoading = false)
        }
    }

    /**
     * Frente 1 (item 1.1, v1.52.0): para cada fonte M3U com canais sem guia,
     * extrai as credenciais Xtream das URLs de stream e tenta os candidatos
     * de guia do painel ([XtreamEpg.xmltvCandidates]) em ordem, medindo a
     * cobertura (canais da fonte que ganharam programas). Para na
     * cobertura-alvo (60%). A melhor URL fica nas prefs — a próxima rodada
     * tenta ela primeiro, sem re-probar a lista inteira.
     */
    private fun discoverPanelEpg(
        channels: List<LiveChannel>,
        merged: HashMap<String, List<LiveProgram>>,
        wanted: Map<String, List<String>>,
        names: Map<String, List<String>>,
        regions: Map<String, String>,
        now: Long,
        hoursBack: Int,
        daysAhead: Int,
    ) {
        val sources = _state.value.sources.filter { it.enabled && it.type == LiveSourceType.M3U }
        for (s in sources) {
            val chans = channels.filter { it.sourceId == s.id }
            if (chans.isEmpty()) continue
            val needing = chans.filter { merged[it.id].isNullOrEmpty() }
            if (needing.isEmpty()) continue
            val panel = chans.firstNotNullOfOrNull { XtreamEpg.credentialsFromStreamUrl(it.url) } ?: continue
            val cacheKey = "derived_epg_${s.id}"
            var candidates = XtreamEpg.xmltvCandidates(panel)
            prefs.getString(cacheKey, null)?.takeIf { it.isNotBlank() }?.let { cached ->
                candidates = listOf(cached) + candidates.filter { it != cached }
            }
            var bestUrl: String? = null
            var bestParsed: Map<String, List<LiveProgram>>? = null
            var bestCoverage = 0f
            val target = 0.6f
            for (u in candidates) {
                val parsed = runCatching {
                    client.newCall(Request.Builder().url(u).header("User-Agent", "AOTV").build()).execute().use { r ->
                        if (!r.isSuccessful) return@use null
                        val raw = BufferedInputStream(r.body!!.byteStream())
                        // Probe barato: só parseia quando o corpo é XML/HTML
                        // (o get.php sem type pode devolver a M3U inteira).
                        raw.mark(8192)
                        val head = ByteArray(4096).let { b ->
                            val n = raw.read(b); String(b, 0, maxOf(0, n), Charsets.ISO_8859_1)
                        }
                        raw.reset()
                        if (!head.contains("<")) return@use null
                        val gz = raw.read() == 0x1f && raw.read() == 0x8b
                        raw.reset()
                        val input = if (gz || u.substringBefore('?').endsWith(".gz", true)) GZIPInputStream(raw) else raw
                        XmltvParser.parse(input, wanted, names, now, hoursBack, daysAhead, regions)
                    }
                }.getOrNull() ?: continue
                val coverage = if (needing.isEmpty()) 0f
                else needing.count { parsed[it.id]?.isNotEmpty() == true }.toFloat() / needing.size
                if (coverage > bestCoverage) {
                    bestCoverage = coverage; bestUrl = u; bestParsed = parsed
                }
                if (coverage >= target) break
            }
            val accepted = bestParsed
            if (accepted != null && bestCoverage > 0f && !bestUrl.isNullOrBlank()) {
                // O papel do painel derivado é PREENCHER LACUNAS, não competir
                // por prioridade (correção do review do lote 6: com "mais
                // programas vencem" o painel de 7 dias sobrescrevia canais já
                // cobertos pelo feed de maior prioridade).
                accepted.forEach { (k, v) -> if (merged[k] == null) merged[k] = v }
                prefs.edit().putString(cacheKey, bestUrl).apply()
            }
        }
    }

    /**
     * Frente 1 (item 1.2, v1.52.0): `get_short_epg` por `stream_id` para os
     * canais M3U/Xtream cuja URL revela as credenciais do painel. Concorrência
     * 2, visível-primeiro (favoritos e recentes na frente), teto de 150 canais
     * por rodada e cache de 45 min por canal — na internet lenta a rodada
     * seguinte cobre o resto. Onde cobre, vence por cima do XMLTV (mais
     * fresco): o alias do canal aponta para o feed curto.
     */
    private suspend fun fetchShortEpg(channels: List<LiveChannel>, now: Long) {
        val creds = ArrayList<Pair<LiveChannel, XtreamEpg.Panel>>()
        channels.forEach { c ->
            // Sentinela "nenhum guia" (Frente 1, item 1.4 — fix pós-teste):
            // o short EPG do painel não entra num canal marcado com EPG_NONE
            // (antes era gravado no banco sem checar a sentinela).
            if (platformPrefs.liveEpgAssign[c.id] == com.aotv.app.data.local.PlatformPrefs.EPG_NONE) return@forEach
            val p = XtreamEpg.credentialsFromStreamUrl(c.url) ?: return@forEach
            if (p.streamId.isBlank()) return@forEach
            creds += c to p
        }
        if (creds.isEmpty()) return
        val favs = _state.value.favorites
        val recents = _state.value.recents
        val ordered = creds.sortedWith(
            compareByDescending<Pair<LiveChannel, XtreamEpg.Panel>> { it.first.id in favs }
                .thenBy { recents.indexOf(it.first.id).let { i -> if (i < 0) Int.MAX_VALUE else i } },
        )
        val todo = ordered
            .filter { now - (epgDb.meta("sep:${it.first.id}")?.toLongOrNull() ?: 0L) > 45 * 60_000L }
            .take(150)
        if (todo.isEmpty()) return
        val sem = kotlinx.coroutines.sync.Semaphore(2)
        coroutineScope {
            todo.map { (c, p) ->
                launch(Dispatchers.IO) {
                    sem.withPermit {
                        val progs = fetchShortPrograms(p, now)
                        if (progs.isNotEmpty()) {
                            epgDb.putFeed("sep:${c.id}", progs, listOf(c.id))
                            epgDb.putMeta("sep:${c.id}", System.currentTimeMillis().toString())
                        }
                    }
                }
            }.joinAll()
        }
    }

    /** Cadeia do short EPG: com `limit`, sem `limit` e `get_simple_data_table`. */
    private fun fetchShortPrograms(p: XtreamEpg.Panel, now: Long): List<LiveProgram> {
        XtreamEpg.shortEpgUrl(p, p.streamId)?.let { url ->
            getText(url)?.let { text ->
                val progs = XtreamEpg.parseShortEpg(text, now)
                if (progs.isNotEmpty()) return progs
            }
        }
        XtreamEpg.shortEpgUrlNoLimit(p, p.streamId)?.let { url ->
            getText(url)?.let { text ->
                val progs = XtreamEpg.parseShortEpg(text, now)
                if (progs.isNotEmpty()) return progs
            }
        }
        XtreamEpg.simpleTableUrl(p, p.streamId)?.let { url ->
            getText(url)?.let { text ->
                val progs = XtreamEpg.parseSimpleDataTable(text, now)
                if (progs.isNotEmpty()) return progs
            }
        }
        return emptyList()
    }

    /**
     * Canal pelo id — o de addon resolvido vem primeiro (só em memória, ver
     * [registerAddonChannel]), depois o de Stalker resolvido no toque (só em
     * memória, ver [resolveStalkerChannel]); sem ele, o da lista M3U/Xtream.
     */
    fun channel(id: String): LiveChannel? =
        synchronized(addonChannels) { addonChannels[id] }
            ?: synchronized(stalkerResolved) { stalkerResolved[id] }
            ?: _state.value.channels.firstOrNull { it.id == id }

    /**
     * Canais Stalker com o link direto resolvido no toque (FIDALGO, lote
     * v1.54.0) — só em memória, SEPARADO do mapa de addons p/ o canal não
     * aparecer DUPLICADO na lista lateral do player (o Stalker já está em
     * state.channels; o addon de TV não está).
     */
    private val stalkerResolved = LinkedHashMap<String, LiveChannel>()

    // ── Lote 12 (v1.22.0) — Gerenciar canais + Assign EPG + time shift ──
    // As personalizações do usuário (por perfil, em PlatformPrefs) valem em
    // TODAS as vistas: quem lê canais p/ exibir usa [displayChannels] e
    // quem lê o guia usa [epgForChannel] — nunca a lista crua do estado.

    /** Aplica nome, número, grupo e logo próprios de um canal (vazio = o da lista). */
    fun displayChannel(c: LiveChannel): LiveChannel {
        val names = platformPrefs.liveChannelNames
        val groups = platformPrefs.liveChannelGroups
        val numbers = platformPrefs.liveChannelNumbers
        val logos = platformPrefs.liveChannelLogos
        val name = names[c.id]
        val group = groups[c.id]
        val number = numbers[c.id]
        val logo = logos[c.id]
        // Lote 20 (v1.30.0) — logo do tv-logos quando o canal não traz
        // nenhum: só preenche o vazio, nunca sobrescreve o logo da lista
        // nem o manual. O nome usado é o exibido (com renome, se houver).
        val effectiveName = name ?: c.name
        val fallbackLogo = if (logo == null && c.logo.isBlank()) ChannelLogos.urlFor(effectiveName) else null
        // FIDAL 5 (lote v1.54.0): "Usar os logotipos de canais deste guia" —
        // quando ligado, o logo do FEED XMLTV vence o da lista ("em vez dos
        // fornecidos pela sua lista de reprodução"). Desligado, lista manda.
        val doFeed = platformPrefs.liveEpgUseFeedLogos
        val feedLogo = if (doFeed) feedLogos()[effectiveEpgId(c).lowercase()] else null
        if (name == null && group == null && number == null && logo == null && fallbackLogo == null && feedLogo == null) return c
        return c.copy(
            name = name ?: c.name,
            group = group ?: c.group,
            number = number ?: c.number,
            logo = feedLogo ?: logo ?: c.logo.ifBlank { fallbackLogo.orEmpty() },
        )
    }

    /** Canais visíveis, com as personalizações aplicadas e na ordem própria. */
    fun displayChannels(channels: List<LiveChannel> = _state.value.channels): List<LiveChannel> {
        val hidden = platformPrefs.liveHiddenChannels.toSet()
        val order = platformPrefs.liveChannelOrder
        val visible = channels.filterNot { it.id in hidden }.map { displayChannel(it) }
        if (order.isEmpty()) return visible
        val pos = order.withIndex().associate { it.value to it.index }
        // Canais na ordem própria primeiro; fora da lista, na ordem da fonte.
        return visible.sortedWith(compareBy({ pos[it.id] ?: Int.MAX_VALUE }, { visible.indexOf(it) }))
    }

    /** Id do guia efetivo de um canal (Assign EPG manual, ou o tvg-id da lista). */
    fun effectiveEpgId(channel: LiveChannel): String {
        val assigned = platformPrefs.liveEpgAssign[channel.id] ?: return channel.epgId
        // Sentinela "nenhum guia" (Frente 1, item 1.4): guia claramente errado —
        // o canal fica SEM programação de propósito, nem o tvg-id da lista vale.
        if (assigned == com.aotv.app.data.local.PlatformPrefs.EPG_NONE) return ""
        return assigned.takeIf { it.isNotBlank() } ?: channel.epgId
    }

    /** Deslocamento do guia de um canal, em MINUTOS (Frente 1, item 1.4: passo de 30 min, ±24 h). */
    fun epgShiftMinutes(channelId: String): Int = platformPrefs.liveEpgShiftMinutes[channelId] ?: 0

    /**
     * Guia de um canal com Assign EPG + time shift aplicados. O deslocamento
     * move TODOS os programas do canal (o "agora" casa com o guia deslocado);
     * só vale p/ este canal. Sem associação nem deslocamento, é o guia cru.
     */
    fun epgForChannel(channelId: String): List<LiveProgram> {
        // Sentinela "nenhum guia" (Frente 1, item 1.4 — correção da rodada 2,
        // v1.52.0): o guarda vale na LEITURA também, não só no download. Sem
        // isto, quem marca "Nenhum guia" continua vendo o guia já guardado
        // (mapa em memória/SQLite) na MESMA sessão — só a próxima abertura
        // do Ao vivo reconstruiria o estado.
        if (platformPrefs.liveEpgAssign[channelId] == com.aotv.app.data.local.PlatformPrefs.EPG_NONE) return emptyList()
        // O Assign EPG já vale no download (ver refreshEpg): o guia
        // associado chega guardado sob o id deste canal. Aqui só desloca.
        // Canal de addon (id "addon-tv:...") lê o guia derivado do meta.
        val base = _state.value.epg[channelId]
            // Frente 1 (1.5): canal que não veio no carregamento em massa
            // consulta o índice SQLite por janela (instantâneo, indexado).
            ?: epgDb.window(
                channelId,
                System.currentTimeMillis() - 48 * 3_600_000L,
                System.currentTimeMillis() + 8L * 24 * 3_600_000L,
            ).ifEmpty { null }
            ?: synchronized(addonEpg) { addonEpg[channelId] }.orEmpty()
        val shift = epgShiftMinutes(channelId)
        if (shift == 0) return base
        val delta = shift * 60_000L
        return base.map { it.copy(start = it.start + delta, stop = it.stop + delta) }
    }

    /** Hora da última atualização do guia (epoch ms, 0 = nunca) — p/ a grade mostrar "guia salvo de HH:mm". */
    fun lastEpgAtMs(): Long = lastEpgAt

    /**
     * Frente 2 (item 2.3, v1.52.0): títulos do guia de UM canal numa janela
     * (±3 h do jogo) — usado p/ os candidatos "confirmados" da folha do
     * jogo (o EPG do canal no horário da partida menciona os 2 times).
     * Consulta direta no índice SQLite (Frente 1, item 1.5) — instantânea.
     * Aplica o time shift do canal (o mesmo da exibição).
     */
    fun epgTitlesBetween(channelId: String, fromMs: Long, toMs: Long): List<String> {
        if (channelId.isBlank()) return emptyList()
        // Mesmo guarda da sentinela de [epgForChannel]: canal marcado com
        // "Nenhum guia" não confirma candidato de jogo pelo EPG dele.
        if (platformPrefs.liveEpgAssign[channelId] == com.aotv.app.data.local.PlatformPrefs.EPG_NONE) return emptyList()
        val shift = epgShiftMinutes(channelId) * 60_000L
        return epgDb.window(channelId, fromMs - shift, toMs - shift).map { it.title }
    }

    /**
     * Frente 2 (item 2.6, v1.52.0): eventos AO VIVO dos addons de esporte
     * anexados a um jogo do guia por IDENTIDADE + janela de ±2 h — canais de
     * addon (id "addon-tv:...") cujo nome contém os dois times normalizados
     * (nome do addon-evento, ex. "Flamengo x Palmeiras"). Quando o addon
     * traz programação derivada do meta ([epgForChannel]), o casamento ainda
     * exige que um programa dele intercepte a janela do jogo (identidade +
     * horário); sem programação, o nome casado basta (o toque resolve o
     * stream no addon na hora). Vira candidato "fonte de addon" na folha do
     * jogo — nunca fonte embutida, só o que o usuário instalou.
     */
    fun sportsAddonChannels(homeTeam: String, awayTeam: String, gameStartMs: Long): List<LiveChannel> {
        val home = com.aotv.app.data.sports.normalizeSportsName(homeTeam)
        val away = com.aotv.app.data.sports.normalizeSportsName(awayTeam)
        if (home.isBlank() || away.isBlank()) return emptyList()
        val addons = _state.value.channels.filter { com.aotv.app.data.remote.AddonTvCatalogs.isAddonTvChannelId(it.id) }
        if (addons.isEmpty()) return emptyList()
        val from = gameStartMs - 2L * 3_600_000L
        val to = gameStartMs + 2L * 3_600_000L
        return addons.filter { c ->
            val hay = com.aotv.app.data.sports.normalizeSportsName(c.name + " " + c.group)
            if (home !in hay || away !in hay) return@filter false
            val epg = epgForChannel(c.id)
            // Sem programação no meta: o casamento de identidade vale sozinho.
            if (epg.isEmpty()) return@filter true
            // Com programação: um programa do addon tem de interceptar ±2 h.
            epg.any { it.start < to && it.stop > from }
        }.distinctBy { it.id }
    }

    /**
     * Guia instantâneo (Lote 12, v1.22.0): a grade abre na hora com o EPG
     * salvo em disco (o init já o carrega); aqui só atualiza em 2º plano
     * quando o app está aberto e passou o intervalo da pref — sem
     * WorkManager (não há agendamento com o app fechado) e sem tocar nas
     * listas. Sem efeito quando o guia ainda está fresco.
     */
    suspend fun refreshEpgIfStale() = lock.withLock {
        withContext(Dispatchers.IO) {
            // FIDAL 7 (lote v1.54.0): modos da atualização automática —
            // desligada/manual não atualizam sozinhas (só o botão "Atualizar
            // agora", que passa force e não passa por aqui); "na
            // inicialização" roda 1× por processo; "quando desatualizado"
            // atualiza no intervalo OU quando o fim da programação conhecida
            // chega a menos de 2 h de agora.
            // Força o download quando o modo pede refresh MESMO com a
            // assinatura igual (o gate interno do refreshEpg pela hora da
            // última rodada pularia — "na inicialização" tem que baixar).
            var forcarModo = false
            when (epgRefreshModeFrom(platformPrefs.liveRefreshEpgMode)) {
                EpgRefreshMode.OFF, EpgRefreshMode.MANUAL -> return@withContext
                EpgRefreshMode.STARTUP -> {
                    if (epgStartupRefreshDone) return@withContext
                    epgStartupRefreshDone = true
                    forcarModo = true
                }
                EpgRefreshMode.STALE -> {
                    val fimConhecido = runCatching { epgDb.maxStop() }.getOrDefault(0L)
                    val acabando = fimConhecido in 1..(System.currentTimeMillis() + 2 * 3_600_000L)
                    if (acabando) {
                        forcarModo = true
                    } else if (System.currentTimeMillis() - lastEpgAt < epgIntervalMs()) return@withContext
                }
                EpgRefreshMode.INTERVAL -> {}
            }
            if (!forcarModo && System.currentTimeMillis() - lastEpgAt < epgIntervalMs()) return@withContext
            val sources = _state.value.sources.filter { it.enabled }
            if (sources.isEmpty()) return@withContext
            val all = sources.flatMap { readChannels(it.id)?.first.orEmpty() }
            val urls = LinkedHashSet<String>()
            sources.forEach { s ->
                readChannels(s.id)?.second?.let { urls += it }
                if (s.epgUrl.startsWith("http", true)) urls += s.epgUrl
            }
            refreshEpg(all, urls.toList(), forcarModo)
        }
    }

    /**
     * Reconstrói o mapa de guia em memória a partir do índice SQLite, SEM
     * rede (mesma leitura do caminho "sem mudança" do refreshEpg). Correção
     * da rodada 2 (v1.52.0): Assign EPG/shift passam a reemitir o estado na
     * hora — a grade do Ao vivo reage na MESMA sessão (o combine do
     * LiveTvViewModel relê epgForChannel, que já respeita a sentinela), em
     * vez de esperar o próximo refresh/tick.
     */
    suspend fun rebuildEpgFromIndex() = lock.withLock {
        withContext(Dispatchers.IO) {
            val hoursBack = platformPrefs.liveGuideHoursBack.coerceIn(0, 48)
            val daysAhead = platformPrefs.liveGuideDaysAhead.coerceIn(1, 7)
            _state.update { it.copy(epg = epgDb.all(System.currentTimeMillis(), hoursBack, daysAhead)) }
            lastEpgAt = System.currentTimeMillis()
        }
    }

    /** Programa de agora e o próximo (com Assign EPG + time shift do canal). */
    fun nowNext(id: String, now: Long = System.currentTimeMillis()): Pair<LiveProgram?, LiveProgram?> {
        val list = epgForChannel(id)
        if (list.isEmpty()) return null to null
        val i = list.indexOfFirst { it.isNow(now) }
        if (i < 0) return null to list.firstOrNull { it.start > now }
        return list[i] to list.getOrNull(i + 1)
    }

    fun toggleFavorite(id: String) {
        val f = _state.value.favorites.let { if (id in it) it - id else it + id }
        prefs.edit().putStringSet("favorites", f).apply()
        _state.update { it.copy(favorites = f) }
    }

    fun markWatched(id: String) {
        val r = (listOf(id) + _state.value.recents.filterNot { it == id }).take(30)
        prefs.edit().putString("recents", r.joinToString("\n")).apply()
        _state.update { it.copy(recents = r) }
    }

    fun clearRecents() {
        prefs.edit().remove("recents").apply()
        _state.update { it.copy(recents = emptyList()) }
    }

    // ── Rede e arquivos ─────────────────────────────────────────────────────────

    private fun getText(url: String): String? = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", "AOTV").build()).execute().use {
            if (it.isSuccessful) it.body?.string() else null
        }
    }.getOrNull()

    private fun readSources(): List<LiveSource> = runCatching {
        val a = JSONArray(prefs.getString("sources", "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            LiveSource(
                o.getString("id"), o.optString("name"), runCatching { LiveSourceType.valueOf(o.optString("type")) }.getOrDefault(LiveSourceType.M3U),
                o.optString("url"), o.optString("server"), o.optString("user"), o.optString("pass"), o.optString("epg"), o.optBoolean("on", true),
                o.optBoolean("file", false),
                o.optString("ua"), o.optString("ref"), o.optInt("tune", 0), o.optInt("coff", 0),
                o.optString("smac"), o.optString("ssn"), o.optString("sdev"), o.optString("sdev2"), o.optString("ssig"),
            )
        }
    }.getOrDefault(emptyList())

    private fun writeSources(list: List<LiveSource>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("id", it.id).put("name", it.name).put("type", it.type.name).put("url", it.url)
                    .put("server", it.server).put("user", it.user).put("pass", it.pass).put("epg", it.epgUrl).put("on", it.enabled)
                    .put("file", it.isFileUri)
                    .put("ua", it.userAgent).put("ref", it.referer).put("tune", it.tuneTimeoutSecs).put("coff", it.catchupOffsetMin)
                    .put("smac", it.stalkerMac).put("ssn", it.stalkerSerial).put("sdev", it.stalkerDeviceId)
                    .put("sdev2", it.stalkerDeviceId2).put("ssig", it.stalkerSignature)
            )
        }
        prefs.edit().putString("sources", a.toString()).apply()
        _state.update { it.copy(sources = list) }
    }

    private fun writeChannels(sourceId: String, list: List<LiveChannel>, epgUrls: List<String>) = runCatching {
        val a = JSONArray()
        list.forEach { c ->
            val h = JSONObject()
            c.headers.forEach { (k, v) -> h.put(k, v) }
            a.put(
                JSONObject().put("i", c.id).put("n", c.name).put("u", c.url).put("l", c.logo).put("g", c.group)
                    .put("e", c.epgId).put("c", c.number).put("h", h)
                    .put("cd", c.catchupDays).put("cs", c.catchupSource).put("ct", c.catchupTemplate)
            )
        }
        File(dir, "ch_$sourceId.json").writeText(
            JSONObject().put("at", System.currentTimeMillis()).put("epg", JSONArray(epgUrls)).put("ch", a).toString()
        )
    }

    /** Canais, guias do cabeçalho e hora da gravação. null sem arquivo. */
    private fun readChannels(sourceId: String): Triple<List<LiveChannel>, List<String>, Long>? = runCatching {
        val f = File(dir, "ch_$sourceId.json")
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        val a = o.getJSONArray("ch")
        val chans = (0 until a.length()).mapNotNull { i ->
            val c = a.optJSONObject(i) ?: return@mapNotNull null
            val h = c.optJSONObject("h")
            LiveChannel(
                c.getString("i"), sourceId, c.optString("n"), c.optString("u"), c.optString("l"), c.optString("g"),
                c.optString("e"), c.optInt("c"), h?.keys()?.asSequence()?.associateWith { k -> h.optString(k) }.orEmpty(),
                c.optInt("cd"), c.optString("cs"), c.optString("ct"),
            )
        }
        val epg = o.optJSONArray("epg")?.let { e -> (0 until e.length()).map { e.optString(it) } }.orEmpty()
        Triple(chans, epg, o.optLong("at"))
    }.getOrNull()

    /** Frente 1 (1.5): mantido SÓ para a migração do epg.json legado. */
    private fun readEpg(): Triple<Map<String, List<LiveProgram>>, String, Long>? = runCatching {
        val f = File(dir, "epg.json")
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        val p = o.getJSONObject("p")
        val map = p.keys().asSequence().associateWith { k ->
            val a = p.getJSONArray(k)
            (0 until a.length()).map { i -> a.getJSONObject(i).let { LiveProgram(it.getLong("s"), it.getLong("e"), it.optString("t"), it.optString("d"), it.optString("i")) } }
        }
        Triple(map, o.optString("sig"), o.optLong("at"))
    }.getOrNull()

    private fun newId() = "s" + java.lang.Long.toString(System.currentTimeMillis(), 36)

    private fun hostOf(url: String) = Regex("^[a-z]+://([^/:?]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1) ?: "Lista"

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    companion object {
        /** "servidor.com:8080" ou "http://servidor.com:8080/player_api.php" viram a base. */
        fun normalizeServer(input: String): String? {
            val raw = input.trim().ifBlank { return null }
            val withScheme = if ("://" in raw) raw else "http://$raw"
            val base = withScheme.substringBefore("/player_api.php").substringBefore("/get.php").trimEnd('/')
            return base.takeIf { Regex("^https?://[^/\\s]+", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        }
    }
}
