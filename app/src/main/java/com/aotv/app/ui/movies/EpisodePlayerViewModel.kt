package com.aotv.app.ui.movies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.local.SmartAutoplay
import com.aotv.app.data.remote.StremioAddonService
import com.aotv.app.data.remote.SubDlService
import com.aotv.app.data.remote.TmdbApiService
import com.aotv.app.data.remote.dto.bestLogoUrl
import com.aotv.app.data.remote.dto.toCastMember
import com.aotv.app.data.remote.dto.toDomain
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Resolve a URL de um episódio diretamente por (tmdbId, season, episode) — usado pelo
 * player para os botões "Próximo/Anterior episódio", sem depender do estado da tela de detalhe.
 *
 * As fontes vêm só dos addons Stremio e tocam no ExoPlayer. O player tenta manter o mesmo
 * addon e a mesma qualidade do episódio anterior.
 */
@HiltViewModel
class EpisodePlayerViewModel @Inject constructor(
    private val stremio: StremioAddonService,
    private val tmdb: TmdbApiService,
    private val prefs: PlatformPrefs,
    private val subtitleService: com.aotv.app.data.remote.SubtitleService,
    private val subDl: SubDlService,
    private val prober: com.aotv.app.data.remote.SourceProber,
    private val debrid: com.aotv.app.data.debrid.DebridService,
    private val wiki: com.aotv.app.data.remote.WikiService,
    private val downloads: com.aotv.app.data.repository.DownloadRepository,
) : ViewModel() {

    /** Serviço de debrid em uso ("Real-Debrid"). null sem conta ou desligado. */
    fun debridLabel(): String? = debrid.active()?.provider?.label
    /** O serviço tem esse torrent pronto? null quando ainda não se sabe. */
    fun debridCached(url: String): Boolean? = debrid.knownCached(url)
    /**
     * Consulta de cache só de leitura (Lote 19 item 7f, v1.29.0): TorBox e
     * Premiumize respondem em lote sem mexer em nada na conta; Real-Debrid e
     * AllDebrid não entram (só descobrem o cache resolvendo — ver
     * DebridService.check). O player pede quando a lista assenta, p/ a troca
     * automática saber o que já está pronto sem resolver nada. Sem conta
     * ativa, não faz nada. Erro de rede não derruba o player.
     */
    fun debridCheckCache(magnets: List<String>, season: Int = 0, episode: Int = 0) {
        if (magnets.isEmpty()) return
        viewModelScope.launch { runCatching { debrid.check(magnets, season, episode) } }
    }
    /** Link direto já resolvido, sem rede (serve para o Chromecast). */
    fun debridNow(url: String, season: Int, episode: Int): String? = debrid.resolvedNow(url, season, episode)
    suspend fun debridResolve(url: String, season: Int, episode: Int) = debrid.resolve(url, season, episode)
    /** Torrent sem cache fica de fora (ajuste do Debrid). */
    fun debridHideUncached(): Boolean = debrid.settings.value.hideUncached

    /** Teste da fonte já feito (no detalhe ou aqui), sem esperar. */
    fun probeCached(url: String) = prober.cached(url)
    // JOTV 1.0.30 (Fix A2, lote v1.53.0): o probe leva os proxyHeaders do addon
    // (mesmos headers do player) — servidor que recusa o Referer genérico
    // media errado (ou falhava) sem eles.
    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()) = prober.probe(url, headers)

    /** Duração do filme no TMDB, em minutos. 0 = desconhecida. */
    suspend fun movieRuntime(tmdbId: Int): Int {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) return 0
        return runCatching { tmdb.getMovieDetail(tmdbId, apiKey = apiKey).runtime }.getOrNull() ?: 0
    }

    // ── X-RAY (Lote 21, v1.31.0) ────────────────────────────────────────────

    /** Elenco (top 8) + diretor do título, p/ o painel X-Ray do player. */
    data class XRayCredits(val cast: List<com.aotv.app.domain.model.CastMember>, val director: String?)

    suspend fun xrayCredits(tmdbId: Int, type: String): XRayCredits {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) return XRayCredits(emptyList(), null)
        val cast = runCatching {
            if (type == "SERIES") tmdb.getSeriesDetail(tmdbId, apiKey = apiKey).credits?.cast.orEmpty()
            else tmdb.getMovieDetail(tmdbId, apiKey = apiKey).credits?.cast.orEmpty()
        }.getOrDefault(emptyList())
            .filter { it.name.isNotBlank() }.take(8)
            .map { it.toCastMember() }
        val director = runCatching {
            if (type == "SERIES") tmdb.getTvCredits(tmdbId, apiKey = apiKey).crew
            else tmdb.getMovieCredits(tmdbId, apiKey = apiKey).crew
        }.getOrDefault(emptyList())
            .firstOrNull { it.job == "Director" }?.name?.takeIf { it.isNotBlank() }
        return XRayCredits(cast, director)
    }

    /** "A história por trás" — resumo do título na Wikipédia (PT-BR). Null sem resumo. */
    suspend fun xrayTitleSummary(title: String): String? =
        runCatching { wiki.getSummary(title) }.getOrNull()?.extract?.trim()?.takeIf { it.isNotBlank() }

    /** Legendas externas (OpenSubtitles + SubDL) do filme/episódio. Vazio se sem imdb. */
    suspend fun subtitlesFor(tmdbId: Int, type: String, season: Int, episode: Int): List<com.aotv.app.data.remote.ExternalSub> {
        val imdb = imdbId(tmdbId, type) ?: return emptyList()
        val base = subtitleService.subtitles(imdb, type, season, episode)
        // Lote 16 item 3 — SubDL como 2ª fonte (só com a chave grátis do
        // usuário nas Configurações; sem chave, desligado e sem chamada).
        val key = (prefs.rawPref(SubDlService.SUBDL_API_KEY_PREF) as? String).orEmpty()
        if (key.isBlank()) return base
        val extra = runCatching { subDl.search(key, imdb, type, season, episode) }.getOrDefault(emptyList())
            .map { it.toExternalSub() }
        if (extra.isEmpty()) return base
        val seen = base.map { it.url }.toSet()
        return base + extra.filter { it.url !in seen }
    }

    /** Falas de uma legenda externa (SRT, VTT ou ASS). Vazio se não baixou. */
    suspend fun subtitleCues(url: String): List<SubCue> =
        subtitleService.download(url)?.let { parseSubs(it) }.orEmpty()

    /**
     * A legenda salva junto com o download do título (CinemaOS 10, lote
     * v1.54.0), p/ o player OFFLINE — toca o arquivo do download sem rede e
     * ainda tem legenda. Devolve (uri "salva://", rótulo) ou null quando o
     * download não tem legenda salva. O player coloca ela na MESMA lista de
     * legendas externas (com a URL fantasma), então a escolha automática e
     * o painel funcionam igual.
     */
    suspend fun savedDownloadSubtitle(tmdbId: Int, type: String, lastEpisode: String): Pair<String, String>? =
        runCatching { downloads.savedSubtitle(tmdbId, type, lastEpisode) }.getOrNull()

    /**
     * Falas de um arquivo de legenda importado no player (Lote do remodel
     * v1.44.0 — Frente 1): os bytes já estão em memória (lidos do SAF
     * pela tela), então não há rede aqui — só a decodificação
     * ([SubtitleService.decodeSubtitleBytes]: ZIP, BOM UTF-16/UTF-8,
     * UTF-8 → windows-1252 → ISO-8859-1, o mesmo tratamento do
     * download) e o parser ([parseSubs]: SRT/VTT/ASS). [fileName] só
     * serve p/ a mensagem — o formato é detectado pelo conteúdo, não
     * pela extensão. Vazio quando o arquivo não é uma legenda legível.
     */
    fun importedSubtitleCues(bytes: ByteArray, fileName: String): List<SubCue> =
        subtitleService.decodeSubtitleBytes(bytes)?.let { parseSubs(it) }.orEmpty()

    // Cache do IMDB ID por tmdbId p/ não re-resolver a cada troca de episódio.
    private val imdbCache = mutableMapOf<Int, String?>()

    private suspend fun resolveImdb(tmdbId: Int): String? = imdbCache.getOrPut(tmdbId) {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) null
        else runCatching { tmdb.getSeriesExternalIds(tmdbId, apiKey).imdbId }
            .getOrNull()?.takeIf { it.startsWith("tt") }
    }

    /** Nº de episódios da temporada (TMDB). 0 se desconhecido. Habilita "próximo episódio" no resume. */
    suspend fun seasonEpisodeCount(tmdbId: Int, season: Int): Int {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0 || season <= 0) return 0
        return runCatching { tmdb.getSeason(tmdbId, season, apiKey = apiKey).episodes.size }.getOrDefault(0)
    }

    private val seasonCache = mutableMapOf<Pair<Int, Int>, List<com.aotv.app.domain.model.EpisodeItem>>()

    suspend fun seasonEpisodes(tmdbId: Int, season: Int): List<com.aotv.app.domain.model.EpisodeItem> {
        seasonCache[tmdbId to season]?.let { return it }
        if (prefs.tmdbApiKey.isBlank() || tmdbId <= 0 || season <= 0) return emptyList()
        val episodes = runCatching { tmdb.getSeason(tmdbId, season, apiKey = prefs.tmdbApiKey).episodes.map { it.toDomain() } }
            .getOrDefault(emptyList())
        if (episodes.isNotEmpty()) {
            if (seasonCache.size >= 10) seasonCache.remove(seasonCache.keys.first())
            seasonCache[tmdbId to season] = episodes
        }
        return episodes
    }

    /** Nº de temporadas da série (p/ oferecer "Próxima Temporada" no fim da última). 0 se falhar. */
    suspend fun seasonCount(tmdbId: Int): Int {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) return 0
        return runCatching { tmdb.getSeriesDetail(tmdbId, apiKey = apiKey).numberOfSeasons }.getOrDefault(0)
    }

    /** Logo do título via TMDB (PT-BR). "" se não houver. Player usa como principal (metahub fallback). */
    suspend fun tmdbLogoUrl(tmdbId: Int, type: String): String {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) return ""
        return runCatching {
            if (type == "SERIES") tmdb.getSeriesImages(tmdbId, apiKey = apiKey)
            else tmdb.getMovieImages(tmdbId, apiKey = apiKey)
        }.getOrNull().bestLogoUrl()
    }

    /** IMDB id (tt...) por tmdbId, respeitando o tipo (série/filme). Usado p/ logo/background metahub. */
    suspend fun imdbId(tmdbId: Int, type: String): String? {
        if (type == "SERIES") return resolveImdb(tmdbId)
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank() || tmdbId <= 0) return null
        return runCatching { tmdb.getMovieExternalIds(tmdbId, apiKey).imdbId }
            .getOrNull()?.takeIf { it.startsWith("tt") }
    }

    /**
     * Streams Stremio (HTTP direto) do episódio, ordenados por qualidade (4K→720).
     * Vazio se não houver addon, imdb ou streams. Cada item vira um MoviePlayerSource.
     */
    suspend fun stremioEpisodeSources(
        tmdbId: Int,
        season: Int,
        episode: Int,
        // Frente 4 (item 4.1, v1.52.0): título da série p/ a busca Newznab.
        title: String = "",
    ): List<MoviePlayerSource> {
        val addons = prefs.stremioAddonList()
        // Sem IMDB ainda dá pra tentar: addon que indexa por TMDB responde a "tmdb:{id}".
        val imdb = resolveImdb(tmdbId).orEmpty()
        // Frente 4 (item 4.1, v1.52.0) — Usenet: release do indexador DO USUÁRIO
        // entra como fonte `nntp://nzb/…` (sem cadastro, lista vazia e nada
        // muda). Fonte independente: entra mesmo sem addon Stremio instalado.
        val usenet = com.aotv.app.data.usenet.UsenetService.sourcesFor(prefs, title, imdb, season, episode)
            .map { MoviePlayerSource(it.label, it.url, addon = it.addon, stream = it) }
        if (addons.isEmpty() || (imdb.isBlank() && tmdbId <= 0)) return usenet
        val addonSources = runCatching { stremio.getStreamsFrom(addons, "series", imdb, season, episode, tmdbId) }
            .getOrDefault(emptyList())
            // getStreamsFrom já devolve na ordem dos addons; só ordena por qualidade DENTRO
            // de cada addon, pra prioridade do gerenciador continuar valendo.
            .groupBy { it.addon }.values.flatMap { g -> g.sortedByDescending { it.qualityRank } }
            .let { prefs.sortStreams(it) }
            .map { MoviePlayerSource(it.label, it.url, addon = it.addon, stream = it) }
        return (addonSources + usenet)
            // v1.45.0 (item 7): prioridade configurável do autoplay (addons +
            // qualidades) + boost da última fonte do título (7 dias).
            .let { applyAutoplayPriority(it, tmdbId) }
    }

    /**
     * Ordena as fontes p/ o autoplay com a prioridade configurada (v1.45.0,
     * item 7): lista de addons + lista de qualidades das prefs, com o
     * boost da última fonte escolhida à mão neste título (7 dias). A ordem
     * de idioma/qualidade do `sortStreams` já foi aplicada antes — aqui só
     * desempata o resto, sem reordenar por idioma.
     */
    private fun applyAutoplayPriority(
        sources: List<MoviePlayerSource>,
        tmdbId: Int,
    ): List<MoviePlayerSource> {
        if (sources.size <= 1) return sources
        val lastPick = prefs.lastSourcePicks[SmartAutoplay.keyFor(tmdbId, "SERIES")]
        val ranked = SmartAutoplay.rank(
            candidates = sources.map {
                SmartAutoplay.Candidate(
                    addon = it.addon,
                    label = it.label,
                    qualityRank = it.stream?.qualityRank ?: 0,
                    url = it.url,
                )
            },
            addonPriority = SmartAutoplay.parseAddonPriority(prefs.autoplayAddonPriority),
            qualityPriority = SmartAutoplay.parseQualityPriority(prefs.autoplayQualityPriority),
            lastPick = lastPick,
        )
        val byUrl = ranked.map { it.url }.toSet()
        val ordered = ranked.mapNotNull { c -> sources.firstOrNull { it.url == c.url } }
        val merged = ordered + sources.filter { it.url !in byUrl }
        // JOTV 1.0.29 (N5, lote v1.53.0): com o motor Usenet configurado, a
        // fonte NNTP vem ANTES do debrid/torrent ("Debrid apenas com cache"
        // inclusive) — é a regra NNTP-primeiro do 1.0.29. Partição ESTÁVEL:
        // mantém a ordem de qualidade dentro de cada grupo; sem Usenet
        // configurada, nada muda.
        return if (merged.any { it.url.startsWith("nntp://") }) {
            merged.filter { it.url.startsWith("nntp://") } + merged.filterNot { it.url.startsWith("nntp://") }
        } else merged
    }
    // Dois ganhos. (1) Cache pré-carregado enquanto o episódio atual toca, aí o "Próximo"
    // não faz rede nenhuma. (2) Entrega progressiva, que começa a tocar no primeiro addon
    // que responde em vez de esperar o mais lento da lista.

    private class CachedEp(val at: Long, val sources: List<MoviePlayerSource>)

    private val epCache = mutableMapOf<String, CachedEp>()
    private val inFlight = mutableSetOf<String>()

    private fun key(tmdbId: Int, season: Int, episode: Int) = "$tmdbId:$season:$episode"

    /** Fontes já prontas do episódio, ou null. Link de addon expira, então vale 15 min. */
    fun cachedEpisodeSources(tmdbId: Int, season: Int, episode: Int): List<MoviePlayerSource>? {
        val c = epCache[key(tmdbId, season, episode)] ?: return null
        if (System.currentTimeMillis() - c.at > EP_CACHE_TTL_MS) {
            epCache.remove(key(tmdbId, season, episode))
            return null
        }
        return c.sources.takeIf { it.isNotEmpty() }
    }

    /** Resolve o episódio em background e guarda no cache. Chamado no meio do episódio atual. */
    fun prefetchEpisode(tmdbId: Int, season: Int, episode: Int) {
        if (tmdbId <= 0 || season <= 0 || episode <= 0) return
        val k = key(tmdbId, season, episode)
        if (k in inFlight || cachedEpisodeSources(tmdbId, season, episode) != null) return
        inFlight += k
        viewModelScope.launch {
            val sources = runCatching { stremioEpisodeSources(tmdbId, season, episode) }.getOrDefault(emptyList())
            if (sources.isNotEmpty()) epCache[k] = CachedEp(System.currentTimeMillis(), sources)
            inFlight -= k
        }
    }

    /**
     * Igual [stremioEpisodeSources], mas chama [onPartial] a cada addon que responde. Quem
     * chama toca a primeira fonte que chegar e deixa as outras irem entrando no seletor.
     * No fim guarda o resultado completo no cache.
     */
    suspend fun stremioEpisodeSourcesProgressive(
        tmdbId: Int,
        season: Int,
        episode: Int,
        // Frente 4 (item 4.1, v1.52.0): título da série p/ a busca Newznab.
        title: String = "",
        onPartial: (List<MoviePlayerSource>) -> Unit,
    ) {
        val addons = prefs.stremioAddonList()
        val imdb = resolveImdb(tmdbId).orEmpty()
        // Frente 4 (item 4.1, v1.52.0) — Usenet: os releases entram no FIM da
        // emissão (a busca não segura os addons; quando ela volta, entram na
        // folha como `nntp://nzb/…`). Sem cadastro, lista vazia e nada muda.
        val usenet = runCatching {
            com.aotv.app.data.usenet.UsenetService.sourcesFor(prefs, title, imdb, season, episode)
                .map { MoviePlayerSource(it.label, it.url, addon = it.addon, stream = it) }
        }.getOrDefault(emptyList())
        if (addons.isEmpty()) { onPartial(usenet); return }
        if (imdb.isBlank() && tmdbId <= 0) { onPartial(usenet); return }
        var last: List<MoviePlayerSource> = emptyList()
        runCatching {
            stremio.streamsProgressive(addons, "series", imdb, season, episode, tmdbId) { partial ->
                last = prefs.sortStreams(partial).map { MoviePlayerSource(it.label, it.url, addon = it.addon, stream = it) }
                onPartial(last)
            }
        }
        if (usenet.isNotEmpty()) {
            last = last + usenet
            onPartial(last)
        }
        if (last.isNotEmpty()) epCache[key(tmdbId, season, episode)] = CachedEp(System.currentTimeMillis(), last)
    }

    private companion object {
        const val EP_CACHE_TTL_MS = 15 * 60_000L
    }
}
