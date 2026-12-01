package com.aotv.app.data.remote

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.aotv.app.data.torrent.TorrentMagnet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Metadados do manifest de um addon (p/ exibir na tela de gerenciamento). */
data class AddonManifest(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val logo: String = "",
    val version: String = "",
    val types: List<String> = emptyList(),
    val resources: List<String> = emptyList(),
    /** Catálogos que podem virar fileira na Início (filme e série sem filtro obrigatório). */
    val catalogs: List<AddonCatalog> = emptyList(),
)

/** Vídeo/programação de um meta de canal de TV de addon (Lote v1.47.3 — EPG por meta).
 * Só janela REAL startTime→endTime: sem as duas pontas, ou com stop ≤ start,
 * o vídeo não vira programa do guia (regra do app de nunca inventar horário). */
data class AddonMetaVideo(
    val title: String,
    val start: Long,
    val stop: Long,
    val description: String = "",
    val image: String = "",
)

/** Item de um catálogo de addon, ainda com o id do Stremio (tt... ou tmdb:...). */
data class AddonMeta(
    val id: String,
    val name: String,
    val poster: String,
    val background: String,
    val year: String,
    val description: String,
    val rating: Double,
    /** Programação que o meta do canal de TV trouxe (vazio = sem guia no meta). */
    val videos: List<AddonMetaVideo> = emptyList(),
)

/** Episódio do meta de um addon de catálogo (Frente 4 item 3.2, v1.52.0).
 * Só campos que o addon mandou de verdade — sem inventar runtime nem nota. */
data class AddonEpisodeMeta(
    val season: Int,
    val episode: Int,
    val title: String,
    val overview: String = "",
    val thumbnail: String = "",
    /** Data de exibição (yyyy-MM-dd, recortada do "released" ISO do addon). */
    val released: String = "",
)

/** Meta completo de um addon de catálogo (recurso `meta`) — Frente 4 item 3.2.
 * Fallback de metadados quando o TMDB não resolve (sem chave ou sem par):
 * o detalhe abre a partir daqui. O TMDB continua ganhando quando resolve. */
data class AddonCatalogMeta(
    val id: String = "",
    val name: String = "",
    val poster: String = "",
    val background: String = "",
    val description: String = "",
    /** Ex. "2024" (filme) / "2020–2025" (série) — texto do próprio addon. */
    val releaseInfo: String = "",
    val imdbRating: String = "",
    val runtime: String = "",
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val videos: List<AddonEpisodeMeta> = emptyList(),
)

/** Stream HTTP resolvido de um addon Stremio (toca direto no ExoPlayer). */
data class StremioStream(
    val label: String,
    val url: String,
    val addon: String = "",
    val qualityRank: Int = 0, // 2160=4K, 1080, 720… p/ ordenar (maior primeiro)
    // Selos do pôster, lidos do texto inteiro do addon (o rótulo de 80 caracteres cortava o fim).
    val hdr: Boolean = false,
    val dolbyVision: Boolean = false,
    val atmos: Boolean = false,
    val ptAudio: Boolean = false,
    val releaseText: String = "",
    val fileName: String = "",
    val fileSize: Long = 0,
    /** behaviorHints.proxyHeaders do addon (Referer/User-Agent que o host exige).
     * Lote v1.47.2 item 4: antes nunca era lido e o live por addon dava erro
     * de fonte — o Nuvio aplica esses cabeçalhos, agora o AOTV também. */
    val proxyHeaders: Map<String, String> = emptyMap(),
    /** Frente 4 (item 4.3d, v1.52.0): nome do addon INTERNO que fez a fonte
     * (Comet, Torrentio…), quando o addon externo é agregador (AIOStreams).
     * Vem do dado real do stream (primeira linha do name); nunca inventado. */
    val sourceAddon: String = "",
)

private data class StremioStreamDto(
    @SerializedName("name") val name: String? = null,
    @SerializedName("title") val title: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("url") val url: String? = null,
    @SerializedName("infoHash") val infoHash: String? = null,
    @SerializedName("fileIdx") val fileIdx: Int? = null,
    @SerializedName("sources") val sources: List<String>? = null,
    // JsonElement de propósito, um formato inesperado de um addon não derruba as outras fontes dele.
    @SerializedName("behaviorHints") val behaviorHints: com.google.gson.JsonElement? = null,
)

private data class StremioStreamResponse(
    @SerializedName("streams") val streams: List<StremioStreamDto> = emptyList(),
)

/**
 * Cliente de addon Stremio. Lê {base}/stream/{type}/{id}.json e devolve as fontes.
 * Filme: id = imdbId. Série: id = "imdbId:temporada:episodio".
 */
@Singleton
class StremioAddonService @Inject constructor(
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
) {

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .dns(AppDns.cloudflare)
        // FenixFlix migrou p/ AWS (rápido) — sem mais cold start de 75s. Timeouts curtos = addons
        // carregam rápido e um addon lento/morto não segura os outros.
        .callTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    // UA de BROWSER: FrostStream (WAF Cloudflare) BLOQUEIA qualquer UA com "Stremio"
                    // (retorna reset/000) → não puxava nenhum filme. Chrome passa (200).
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "application/json")
                    .build()
            )
        }
        .build()

    /** Normaliza o link colado. Regra em [AddonLinks.normalizeManifestUrl]. */
    fun normalizeManifestUrl(input: String): String = AddonLinks.normalizeManifestUrl(input)

    private fun encodePath(url: String) = AddonLinks.encodePath(url)

    /** Nome do addon por base URL (preenchido ao ler o manifest) — usado p/ rotular as fontes. */
    private val addonNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Logo do manifest por NOME do addon (p/ a folha de fontes). Preenchido ao ler o
     * manifest, o que já acontece ao buscar os streams de cada addon — sem chamada extra.
     * v1.9.0 (Lote 1): persistido junto com o manifest guardado (`addon_meta_v1`, via
     * [com.aotv.app.data.local.PlatformPrefs.cacheManifest]) e hidratado aqui na abertura,
     * então o logo sobrevive ao reinício do app — antes era só memória e sumia ao fechar.
     */
    private val addonLogos = java.util.concurrent.ConcurrentHashMap<String, String>()

    init {
        prefs.addonMetaFlow.value.values.forEach { cached ->
            if (cached.name.isNotBlank() && cached.logo.isNotBlank()) addonLogos[cached.name] = cached.logo
        }
    }

    /** Logo do addon ("" quando não há logo ou o manifest ainda não foi lido). */
    fun logoForAddon(name: String): String = addonLogos[name].orEmpty()

    private fun baseOf(manifestOrBase: String) = manifestOrBase.trim()
        .removeSuffix("/manifest.json").removeSuffix("/")

    /** Baixa e lê o manifest do addon. null se não responder ou não for um manifest válido. */
    suspend fun getManifest(manifestUrl: String): AddonManifest? = withContext(Dispatchers.IO) {
        val url = normalizeManifestUrl(manifestUrl)
        if (url.isBlank()) return@withContext null
        val body = runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use {
                if (it.isSuccessful) it.body?.string() else null
            }
        }.getOrNull() ?: return@withContext null
        runCatching {
            val o = org.json.JSONObject(body)
            val json = com.google.gson.JsonParser.parseString(body).asJsonObject
            // "resources" aceita string ou objeto. Antes o objeto virava JSON cru no selo.
            val res = AddonLinks.resourcesOf(json)
            val types = o.optJSONArray("types")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty()
            val id = o.optString("id")
            // Sem id ou sem resources não é manifest de addon de verdade (ex.: addon com config
            // errada que devolve {"error":"..."} com HTTP 200).
            if (id.isBlank() || res.isEmpty()) return@runCatching null
            AddonManifest(
                id = id,
                name = o.optString("name").ifBlank { hostOf(url) },
                description = o.optString("description"),
                logo = o.optString("logo").ifBlank { o.optString("icon") },
                version = o.optString("version"),
                types = types,
                resources = res,
                catalogs = AddonLinks.homeCatalogs(json),
            ).also { m ->
                if (m.name.isNotBlank()) addonNames[baseOf(url)] = m.name
                if (m.name.isNotBlank() && m.logo.isNotBlank()) addonLogos[m.name] = m.logo
                // A Início monta as fileiras de addon a partir disso, sem esperar a rede.
                prefs.cacheManifest(url, m.name, m.catalogs, m.id, m.logo)
            }
        }.getOrNull()
    }

    /** Frente 4 (item 3.2, v1.52.0): lê {base}/meta/{type}/{id}.json de UM addon de
     * catálogo (recurso `meta`). null se o addon não responde/não tem o título —
     * quem decide o fallback é [getCatalogMetaFor]. */
    suspend fun getCatalogMeta(baseOrManifest: String, type: String, id: String): AddonCatalogMeta? = withContext(Dispatchers.IO) {
        val base = baseOrManifest.trim().removeSuffix("/manifest.json").removeSuffix("/")
        if (base.isBlank() || id.isBlank()) return@withContext null
        val body = runCatching {
            client.newCall(Request.Builder().url("$base/meta/$type/${encodePath(id)}.json").build()).execute().use {
                if (it.isSuccessful) it.body?.string() else null
            }
        }.getOrNull() ?: return@withContext null
        runCatching {
            val m = org.json.JSONObject(body).optJSONObject("meta") ?: return@runCatching null
            AddonCatalogMeta(
                id = m.optString("id"),
                name = m.optString("name").ifBlank { m.optString("title") },
                poster = m.optString("poster"),
                background = m.optString("background").ifBlank { m.optString("logo") },
                description = m.optString("description"),
                releaseInfo = m.optString("releaseInfo"),
                imdbRating = m.optString("imdbRating"),
                runtime = m.optString("runtime"),
                genres = m.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
                cast = m.optJSONArray("cast")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
                videos = m.optJSONArray("videos")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val v = arr.optJSONObject(i) ?: return@mapNotNull null
                        // O id do vídeo é "tt123:2:3"; season/episode no objeto são
                        // mais confiáveis quando existem (nem todo addon manda).
                        val parts = v.optString("id").split(":")
                        val season = v.optInt("season", parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: 0)
                        val episode = v.optInt("episode", parts.lastOrNull()?.toIntOrNull() ?: 0)
                        if (season <= 0 || episode <= 0) return@mapNotNull null
                        AddonEpisodeMeta(
                            season = season,
                            episode = episode,
                            title = v.optString("name").ifBlank { v.optString("title") },
                            overview = v.optString("overview").ifBlank { v.optString("description") },
                            thumbnail = v.optString("thumbnail"),
                            released = v.optString("released").takeIf { it.length >= 10 }?.take(10).orEmpty(),
                        )
                    }
                }.orEmpty(),
            ).takeIf { it.name.isNotBlank() }
        }.getOrNull()
    }

    /**
     * Frente 4 (item 3.2, v1.52.0): meta do addon de catálogo p/ o título.
     * Cinemeta primeiro (vem instalado por padrão — [seedCinemeta]); sem ele, os
     * demais addons na ordem da lista, limitado a 4 tentativas p/ não martelar a
     * rede do usuário. id aceita "tt…" (IMDb) ou "tmdb:{id}".
     */
    suspend fun getCatalogMetaFor(type: String, imdbId: String, tmdbId: Int = 0): AddonCatalogMeta? = withContext(Dispatchers.IO) {
        val id = imdbId.trim().ifBlank { if (tmdbId > 0) "tmdb:$tmdbId" else "" }
        if (id.isBlank()) return@withContext null
        val entries = prefs.addonEntries.filter { it.enabled }
        if (entries.isEmpty()) return@withContext null
        val cinemeta = entries.firstOrNull {
            it.url.contains("cinemeta", true) || it.id.equals("cinemeta", true)
        }
        val ordered = if (cinemeta != null) listOf(cinemeta) + (entries - cinemeta) else entries
        ordered.take(4).firstNotNullOfOrNull { e ->
            runCatching { getCatalogMeta(e.url, type, id) }.getOrNull()
        }
    }

    /** Busca streams de UM addon. baseOrManifest pode ser a URL do manifest ou a base. */
    suspend fun getStreams(
        baseOrManifest: String,
        type: String,           // "movie" | "series"
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        /** TMDB id do título. Usado como 2ª tentativa quando o addon não indexa por IMDB. */
        tmdbId: Int = 0,
    ): List<StremioStream> = withContext(Dispatchers.IO) { coroutineScope {
        // Aceita "tt..." (IMDB) e "tmdb:{id}" (TMDB).
        if (imdbId.isBlank() && tmdbId <= 0) return@coroutineScope emptyList()
        val base = baseOrManifest.trim()
            .removeSuffix("/manifest.json")
            .removeSuffix("/")
        // Nome REAL do addon (do manifest). Se ainda não leu, lê AGORA em paralelo com os
        // streams, então não custa tempo nenhum. Sem isso a lista mostrava o host cru, e no
        // BestCine (configuração embutida na URL) mostrava a URL inteira como nome.
        // Frente 4 (item 4.3d): o manifest inteiro fica à mão p/ detectar agregador
        // (AIOStreams) pelo id — a ordem que ELE mandou precisa ser preservada.
        val nomeD = async {
            addonNames[base]?.let { null } ?: getManifest("$base/manifest.json")
        }

        fun idFor(root: String) =
            if (type == "series" && season != null && episode != null) "$root:$season:$episode" else root

        // Catálogo de addon varia: FrostStream só responde a "tt", UnioFlix devolve MAIS
        // streams por "tmdb:" do que por IMDB, e tem addon que só conhece um dos dois.
        // Tenta IMDB primeiro e, sem resultado, repete com o id do TMDB.
        val candidates = buildList {
            if (imdbId.isNotBlank()) add(idFor(imdbId))
            if (tmdbId > 0) add(idFor("tmdb:$tmdbId"))
        }

        var streams: List<StremioStreamDto> = emptyList()
        for (id in candidates) {
            val body = fetchStreams(encodePath("$base/stream/$type/$id.json")) ?: continue
            val resp = runCatching { gson.fromJson(body, StremioStreamResponse::class.java) }.getOrNull()
            if (!resp?.streams.isNullOrEmpty()) { streams = resp!!.streams; break }
        }
        if (streams.isEmpty()) return@coroutineScope emptyList()

        val manifest = nomeD.await()
        if (manifest?.name?.isNotBlank() == true) addonNames[base] = manifest.name
        val addonName = manifest?.name?.takeIf { it.isNotBlank() }
            ?: addonNames[base] ?: hostOf(base)
        // AIOStreams (Frente 4, item 4.3d): agregador que devolve as fontes de VÁRIOS
        // addons internos (Comet, Torrentio…) JÁ NA ORDEM que o usuário configurou nele.
        // Detectado pelo id do manifest (aiostreams) ou pelo nome — a lista dele NÃO é
        // re-ordenada por qualidade aqui (isso destruiria a ordem do agregador).
        val isAio = manifest?.id?.contains("aiostreams", true) == true || addonName.contains("aiostreams", true)
        val ep = if (type == "series") episode else null
        val sn = if (type == "series") season else null
        streams.mapNotNull { s ->
            val raw = (s.title ?: s.name ?: "Stream")
            val file = hint(s.behaviorHints, "filename").orEmpty()
            // Texto inteiro com teto de tamanho, porque vem do addon.
            val full = "${s.name.orEmpty()}\n${s.title.orEmpty()}\n${s.description.orEmpty()}\n$file".take(3000)
            // Resolução costuma vir no "name" ("FrostStream 1080p"). Sem ela, o nome do arquivo e
            // depois o texto todo (igual ao webOS).
            val rank = qualityRankOf(s.name.orEmpty()).takeIf { it > 0 }
                ?: qualityRankOf(file).takeIf { it > 0 }
                ?: qualityRankOf(full)
            val url = when {
                !s.url.isNullOrBlank() && s.url.startsWith("http") -> s.url
                // Torrent toca pelo motor P2P embutido. Vira magnet estável com as dicas de qual arquivo tocar.
                TorrentMagnet.isMagnet(s.url) -> TorrentMagnet.parse(s.url)?.let {
                    if (it.fileIdx == null && it.mustInclude == null && sn != null && ep != null)
                        it.copy(mustInclude = TorrentMagnet.episodePattern(sn, ep)) else it
                }?.let(TorrentMagnet::build)
                !s.infoHash.isNullOrBlank() -> TorrentMagnet.fromStremio(
                    s.infoHash, s.sources, s.fileIdx, hint(s.behaviorHints, "filename"), hint(s.behaviorHints, "fileMustInclude"), sn, ep,
                )?.let(TorrentMagnet::build)
                else -> null
            } ?: return@mapNotNull null
            // Addon de torrent costuma pôr a resolução só no name, que então entra no rótulo pra aparecer na lista.
            val text = if (TorrentMagnet.isMagnet(url) && qualityRankOf(raw) == 0 && !s.name.isNullOrBlank() && s.name != raw) "${s.name} · $raw" else raw
            // Nome interno (Comet, Torrentio…): no AIOStreams costuma ser a 1ª linha do
            // name, quando difere do nome do agregador. Dado real do stream.
            val internalAddon = if (isAio)
                s.name.orEmpty().trim().lineSequence().firstOrNull()
                    ?.takeIf { it.isNotBlank() && !it.equals(addonName, true) }?.take(40).orEmpty()
            else ""
            StremioStream(
                text.replace("\n", " · ").take(80), url, addon = addonName, qualityRank = rank,
                hdr = hasHdr(full), dolbyVision = hasDolbyVision(full), atmos = hasAtmos(full), ptAudio = ptAudio(full),
                releaseText = full, fileName = file.take(512),
                fileSize = hint(s.behaviorHints, "videoSize")?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                proxyHeaders = proxyHeadersOf(s.behaviorHints),
                sourceAddon = internalAddon,
            )
            // 4K primeiro, depois 1080p, 720p… — EXCETO no agregador que manda a ordem.
        }.let { if (isAio) it else it.sortedByDescending { s -> s.qualityRank } }
    } }

    private fun hostOf(url: String): String = AddonLinks.hostOf(url)

    private fun hint(hints: com.google.gson.JsonElement?, key: String): String? =
        hints?.takeIf { it.isJsonObject }?.asJsonObject?.get(key)?.takeIf { it.isJsonPrimitive }?.asString

    /**
     * GET do endpoint de stream. UMA repetição quando o host devolve 502/503/504, que é o
     * cold start de hospedagem grátis (UnioFlix no baby-beamup responde 504 na 1ª chamada e
     * entrega normal na 2ª). Erro de rede ou 404 NÃO repete, pra addon morto não segurar a lista.
     */
    private fun fetchStreams(url: String): String? {
        repeat(2) { attempt ->
            val r = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use {
                    if (it.isSuccessful) it.body?.string() to it.code else null to it.code
                }
            }.getOrNull() ?: return null
            val (body, code) = r
            if (body != null) return body
            val coldStart = code == 502 || code == 503 || code == 504
            if (!coldStart || attempt == 1) return null
            Thread.sleep(2_500)
        }
        return null
    }

    /** Busca em vários addons EM PARALELO — um addon morto/lento não bloqueia os outros. */
    suspend fun getStreamsFrom(
        addons: List<String>,
        type: String,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        tmdbId: Int = 0,
    ): List<StremioStream> = coroutineScope {
        addons.map { it.trim() }.filter { it.isNotBlank() }
            .map { a ->
                async {
                    runCatching { getStreams(a, type, imdbId, season, episode, tmdbId) }.getOrDefault(emptyList())
                }
            }
            .awaitAll()
            .flatten()
    }

    /**
     * Igual [getStreamsFrom], mas ENTREGA CONFORME CHEGA. Cada addon que responde já dispara
     * [onPartial] com tudo que existe até ali, ordenado por qualidade. Quem chama pode tocar a
     * primeira fonte sem esperar o addon mais lento (ou morto) da lista.
     *
     * Roda no dispatcher de quem chamou (getStreams faz o próprio withContext(IO)), então na
     * UI o [onPartial] cai na Main e pode escrever estado do Compose direto.
     */
    suspend fun streamsProgressive(
        addons: List<String>,
        type: String,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        tmdbId: Int = 0,
        onPartial: (List<StremioStream>) -> Unit,
    ) = coroutineScope {
        val list = addons.map { it.trim() }.filter { it.isNotBlank() }
        if (list.isEmpty()) { onPartial(emptyList()); return@coroutineScope }
        val slots = arrayOfNulls<List<StremioStream>>(list.size)
        list.mapIndexed { i, a ->
            launch {
                val l = runCatching { getStreams(a, type, imdbId, season, episode, tmdbId) }.getOrDefault(emptyList())
                // Ordem = a do GERENCIADOR DE ADDONS (slots seguem a lista do usuário) e, dentro
                // de cada addon, a maior qualidade primeiro. Antes ordenava só por qualidade e
                // a prioridade que a pessoa montou não valia de nada.
                // Frente 4 (item 4.3d): agregador que manda a própria ordem (AIOStreams)
                // entra SEM re-ordenar — a ordem configurada nele é a que aparece.
                val aggregatorOrder = (addonNames[a] ?: a).contains("aiostreams", true)
                slots[i] = if (aggregatorOrder) l else l.sortedByDescending { s -> s.qualityRank }
                onPartial(slots.filterNotNull().flatMap { it })
            }
        }.joinAll()
    }

    // ── Catálogo da comunidade (stremio-addons.net) ──────────────────────────
    // O site é ele mesmo um addon com o recurso addon_catalog. A lista muda todo dia, então é
    // lida ao vivo com cache curto de 10 minutos.
    private var communityCache: Pair<Long, List<CommunityAddon>>? = null

    suspend fun communityCatalog(force: Boolean = false): List<CommunityAddon>? = withContext(Dispatchers.IO) {
        communityCache?.let { (at, list) ->
            if (!force && System.currentTimeMillis() - at < 10 * 60_000) return@withContext list
        }
        val body = runCatching {
            client.newBuilder().callTimeout(40, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(COMMUNITY_CATALOG).build()).execute()
                .use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return@withContext null
        AddonLinks.parseCommunity(body).takeIf { it.isNotEmpty() }
            ?.also { communityCache = System.currentTimeMillis() to it }
    }

    /**
     * Uma página de um catálogo do addon. Lê {base}/catalog/{type}/{id}[/genre=G&skip=N].json.
     * Devolve null quando o addon não respondeu.
     */
    suspend fun catalogMetas(base: String, type: String, id: String, skip: Int, genre: String? = null): List<AddonMeta>? =
        catalogMetasWithExtras(base, type, id, skip, genre?.takeIf { it.isNotBlank() }?.let { mapOf("genre" to it) }.orEmpty())

    /**
     * Uma página de um catálogo do addon com os filtros que ele declara
     * ({base}/catalog/{type}/{id}[/filtro=valor&...&skip=N].json). [extras] já vem sem os
     * filtros vazios ("Todos"). Devolve null quando o addon não respondeu.
     */
    suspend fun catalogMetasWithExtras(base: String, type: String, id: String, skip: Int, extras: Map<String, String>): List<AddonMeta>? = withContext(Dispatchers.IO) {
        val parts = extras.entries.filter { it.value.isNotBlank() }
            .map { (k, v) -> "$k=" + AddonLinks.encodeURIComponent(v) } +
            (if (skip > 0) listOf("skip=$skip") else emptyList())
        val path = "${AddonLinks.baseOf(base)}/catalog/$type/${AddonLinks.encodeURIComponent(id)}" +
            (if (parts.isEmpty()) "" else "/" + parts.joinToString("&")) + ".json"
        val body = runCatching {
            client.newCall(Request.Builder().url(encodePath(path)).build()).execute()
                .use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return@withContext null
        runCatching {
            val metas = com.google.gson.JsonParser.parseString(body).asJsonObject.getAsJsonArray("metas")
            metas.mapNotNull { el ->
                val m = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                fun str(k: String) = m.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                AddonMeta(
                    id = str("id"),
                    name = str("name"),
                    poster = str("poster").takeIf { it.startsWith("http", true) }.orEmpty(),
                    background = str("background").takeIf { it.startsWith("http", true) }.orEmpty(),
                    year = str("releaseInfo").ifBlank { str("year") }.take(4),
                    description = str("description"),
                    rating = str("imdbRating").toDoubleOrNull() ?: 0.0,
                    videos = videosOf(m),
                )
            }
        }.getOrNull()
    }

    /** Catálogos do addon que servem de fonte de coleção, com os gêneros do manifest. */
    suspend fun collectionCatalogs(manifestUrl: String): List<AddonCatalogOption> = withContext(Dispatchers.IO) {
        val url = normalizeManifestUrl(manifestUrl)
        if (url.isBlank()) return@withContext emptyList()
        val body = runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return@withContext emptyList()
        runCatching { AddonLinks.collectionCatalogs(com.google.gson.JsonParser.parseString(body).asJsonObject) }.getOrDefault(emptyList())
    }

    /**
     * Catálogos do addon usáveis no Descobrir, com os filtros que o manifest declara.
     * Addon sem catálogo de filme/série (ou que não responde) simplesmente não aparece
     * no seletor. [base] de cada catálogo já vem preenchida.
     */
    suspend fun discoverCatalogs(manifestUrl: String): List<AddonDiscoverCatalog> = withContext(Dispatchers.IO) {
        val url = normalizeManifestUrl(manifestUrl)
        if (url.isBlank()) return@withContext emptyList()
        val body = runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return@withContext emptyList()
        runCatching {
            AddonLinks.discoverCatalogs(com.google.gson.JsonParser.parseString(body).asJsonObject)
                .map { it.copy(base = AddonLinks.baseOf(url)) }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val COMMUNITY_CATALOG = "https://stremio-addons.net/api/addon_catalog/all/stremio-addons.net.json"
    }
}

/** behaviorHints.proxyHeaders do stream. Formato documentado do Stremio aninha os headers
 * da requisição em {"request": {"Referer": …, "User-Agent": …}} (o Nuvio lê o request);
 * alguns addons mandam também o formato plano {"Referer": …} direto. Aceitamos os dois:
 * começa pelas chaves planas e o objeto request entra por cima. Vale pra filmes, séries
 * e ao vivo — sem isso o player pede a playlist sem Referer/Origin/UA e o host nega (403).
 * Entrada estranha (não-string) não derruba as outras. Função de nível de arquivo p/ o teste JVM. */
internal fun proxyHeadersOf(hints: com.google.gson.JsonElement?): Map<String, String> {
    val obj = hints?.takeIf { it.isJsonObject }?.asJsonObject
        ?.get("proxyHeaders")?.takeIf { it.isJsonObject }?.asJsonObject
        ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (k in obj.keySet()) {
        val v = obj.get(k)?.takeIf { it.isJsonPrimitive }?.takeIf { it.asJsonPrimitive.isString }?.asString ?: continue
        if (k.isNotBlank() && v.isNotBlank()) out[k] = v
    }
    obj.get("request")?.takeIf { it.isJsonObject }?.asJsonObject?.let { req ->
        for (k in req.keySet()) {
            val v = req.get(k)?.takeIf { it.isJsonPrimitive }?.takeIf { it.asJsonPrimitive.isString }?.asString ?: continue
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
    }
    return out
}

/** Epoch ms de startTime/endTime de um vídeo do meta: número em segundos ou ms,
 * string numérica ou ISO-8601 ("2026-02-10T00:00:00Z", com offset também).
 * null = não dá pra interpretar — e aí o vídeo não vira programa do guia. */
private fun epochMsOf(el: com.google.gson.JsonElement?): Long? {
    val p = el?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    val asNumber = if (p.isNumber) p.asDouble else p.asString.trim().toDoubleOrNull()
    if (asNumber != null && asNumber.isFinite())
        return if (asNumber > 1e12) asNumber.toLong() else (asNumber * 1000).toLong()
    val t = p.asString.trim()
    if (t.isBlank()) return null
    return runCatching { java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(t).toEpochMilli() }.getOrNull()
}

/** Array videos[] de um meta de canal de TV. Só vira programa o vídeo com
 * startTime E endTime reais (stop > start) e título; imagem só quando http. */
private fun videosOf(m: com.google.gson.JsonObject): List<AddonMetaVideo> {
    val arr = m.get("videos")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    return arr.mapNotNull { v ->
        val o = v.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        fun s(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val start = epochMsOf(o.get("startTime")) ?: return@mapNotNull null
        val stop = epochMsOf(o.get("endTime")) ?: return@mapNotNull null
        if (stop <= start) return@mapNotNull null
        val title = s("name").ifBlank { s("title") }.trim()
        if (title.isBlank()) return@mapNotNull null
        val img = listOf("thumbnail", "icon", "poster")
            .map { s(it) }.firstOrNull { it.startsWith("http", true) }.orEmpty()
        AddonMetaVideo(title, start, stop, s("description").ifBlank { s("overview") }, img)
    }
}
