package com.aotv.app.ui.movies

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.qualifiers.ApplicationContext
import com.aotv.app.data.kodi.KodiAddonStore
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.ratings.EpisodeRatingsResolver
import com.aotv.app.data.ratings.MODE_TMDB
import com.aotv.app.data.remote.TmdbApiService
import com.aotv.app.data.remote.dto.bestLogoUrl
import com.aotv.app.data.remote.dto.bestTrailerKey
import com.aotv.app.data.remote.dto.trailerKeys
import com.aotv.app.data.remote.dto.crewNames
import com.aotv.app.data.remote.dto.toCastMember
import com.aotv.app.data.remote.dto.toDomain
import com.aotv.app.data.remote.dto.toMovieItem
import com.aotv.app.data.repository.LibraryRepository
import com.aotv.app.domain.model.EpisodeItem
import com.aotv.app.domain.model.MediaType
import com.aotv.app.domain.model.MovieItem
import com.aotv.app.domain.model.SeriesItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Nota de uma fonte na nota agregada (Lote 8, v1.18.0): [score100] já
 * normalizado para a escala 0–100 (IMDb/TMDB/Trakt 0–10 ×10, Letterboxd
 * 0–5 ×20, RT/Metacritic já 0–100, RogerEbert 0–4 ×25).
 */
data class DetailSourceRating(val source: String, val score100: Int)

@HiltViewModel
class MovieDetailViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val tmdb: TmdbApiService,
    private val prefs: PlatformPrefs,
    private val library: LibraryRepository,
    private val stremio: com.aotv.app.data.remote.StremioAddonService,
    private val downloads: com.aotv.app.data.repository.DownloadRepository,
    private val youtubeTrailer: com.aotv.app.data.remote.YoutubeTrailer,
    private val prober: com.aotv.app.data.remote.SourceProber,
    private val trakt: com.aotv.app.data.remote.TraktService,
    private val mdbList: com.aotv.app.data.remote.MDBListService,
    private val wiki: com.aotv.app.data.remote.WikiService,
    private val simkl: com.aotv.app.data.remote.SimklService,
    private val debrid: com.aotv.app.data.debrid.DebridService,
    private val posterInfo: com.aotv.app.data.local.PosterInfo,
    private val pluginService: com.aotv.app.data.plugins.PluginService,
    private val kodiStore: KodiAddonStore,
    // Lote 24 item 12 (v1.34.0) — fontes da nota dos episódios.
    private val episodeRatings: EpisodeRatingsResolver,
) : ViewModel() {

    // URLs já mandadas pro teste. A lista é recriada a cada addon que responde, então o
    // resultado fica por URL em [UiState.probes].
    private val probing = mutableSetOf<String>()

    // Debounce das emissões de fontes/probes: cada addon/plugin que responde
    // emitia um UiState novo e recompunha o detalhe inteiro (folha inclusa).
    // As respostas que chegam juntas (300–400 ms) viram 1 emissão só.
    private val pendingProbes = mutableMapOf<String, com.aotv.app.data.remote.ProbeResult>()
    private var probeDebounceJob: Job? = null
    private var streamDebounceJob: Job? = null

    // Lote 24 item 12 (v1.34.0) — enriquecimento das notas dos episódios
    // (Trakt/OMDb/TVmaze em 2º plano). 1 job por temporada carregada: trocar
    // de temporada cancela o anterior.
    private var seasonRatingsJob: Job? = null

    /** Modo da nota dos episódios ("average" por padrão) — a tela lê p/ o rótulo de origem do mapa. */
    val episodeRatingMode: StateFlow<String> = episodeRatings.modeFlow

    /** Trakt configurado p/ a nota dos episódios (só o Client ID — sem login). A tela avisa quando falta. */
    val traktConfigured: Boolean get() = episodeRatings.traktConfigured

    /** Aplica [apply] no UiState depois de 800 ms sem outra chamada (cancela a anterior).
     * Teste da v1.47.1: 300 ms deixava a folha de fontes re-derivando a cada
     * resposta de addon — com a derivação fora da Main (Lote v1.47.2), o
     * debounce maior agrupa as respostas que chegam em rajada. */
    private fun updateStreamsDebounced(apply: (UiState) -> UiState) {
        streamDebounceJob?.cancel()
        streamDebounceJob = viewModelScope.launch {
            delay(800)
            _uiState.update(apply)
        }
    }

    /** Testa as fontes novas (64 KB cada, 4 por vez no prober) e guarda o resultado. */
    private fun verify(streams: List<com.aotv.app.data.remote.StremioStream>) {
        streams.map { it.url }.filter { it.startsWith("http") && probing.add(it) }.forEach { u ->
            viewModelScope.launch {
                // JOTV 1.0.30 (Fix A2, lote v1.53.0): proxyHeaders do addon vão
                // no probe (mesmos headers que o player vai mandar).
                val r = prober.probe(u, streams.firstOrNull { it.url == u }?.proxyHeaders.orEmpty())
                pendingProbes[u] = r
                probeDebounceJob?.cancel()
                probeDebounceJob = viewModelScope.launch {
                    delay(400)
                    val batch = pendingProbes.toMap()
                    pendingProbes.clear()
                    // Saúde aprendida (Lote 17 item 1): o probe diz se o host
                    // respondeu — grava 1x por leva, não 1x por fonte.
                    val now = System.currentTimeMillis()
                    var health = prefs.sourceHealth
                    batch.forEach { (url, r) ->
                        health = if (r.ok) com.aotv.app.data.remote.recordSourceSuccess(health, url, r.ms, now)
                        else com.aotv.app.data.remote.recordSourceFailure(health, url, now)
                    }
                    prefs.sourceHealth = health
                    _uiState.update { it.copy(probes = it.probes + batch) }
                }
            }
        }
        scheduleDebridCheck()
    }

    private var debridJob: kotlinx.coroutines.Job? = null

    /**
     * Jobs dos plugins do episódio selecionado. São cancelados ao trocar de
     * episódio — mas NÃO ao fechar a folha (v1.0.7): antes, fechar cancelava
     * os 55 jobs e reabrir relançava tudo do zero, então a fila (55 plugins,
     * 10 por vez, até 100 s cada) nunca drenava. Agora os jobs terminam em
     * segundo plano e o resultado fica no cache do episódio.
     */
    private var episodePluginJobs = mutableListOf<kotlinx.coroutines.Job>()

    /**
     * Cache dos resultados de plugin por episódio (v1.0.7): a chave é
     * (season, episode); os slots guardam o resultado de cada plugin
     * (null = ainda não respondeu) e [episodePluginCacheIds] os ids dos
     * plugins daquela rodada. Reabrir o mesmo episódio restaura os streams
     * já encontrados e só lança jobs para os slots ainda vazios — sem
     * relançar o que já terminou nem o que já está rodando
     * ([episodePluginJobRunning]).
     */
    private var episodePluginCacheKey: Pair<Int, Int>? = null
    private var episodePluginCacheIds: List<String> = emptyList()
    private var episodePluginCacheSlots: Array<List<com.aotv.app.data.remote.StremioStream>?> = emptyArray()
    private var episodePluginJobRunning = BooleanArray(0)

    /**
     * Pergunta ao debrid quais torrents ele tem prontos. Espera os addons pararem de chegar
     * (1,2 s), porque só vale gastar com os melhores. Lote 17 item 9: SÓ quando a
     * consulta é de leitura (TorBox/Premiumize). Real-Debrid e AllDebrid NÃO têm
     * consulta sem efeito — o check antigo resolvia os 3 primeiros magnets só p/
     * adivinhar o cache, e o resolve() na hora de tocar já deixa o link pronto.
     * Com RD/AD, nem chama: os torrents ficam na lista e resolvem 1x ao tocar.
     */
    private fun scheduleDebridCheck() {
        val a = debrid.active() ?: return
        if (!debrid.hasReadOnlyCacheCheck()) return
        debridJob?.cancel()
        debridJob = viewModelScope.launch {
            kotlinx.coroutines.delay(1_200)
            val st = _uiState.value
            val ep = st.selectedEpisode
            val streams = if (ep != null) st.episodeStremioStreams else st.stremioStreams
            val cap = prefs.maxQuality.takeIf { it > 0 } ?: Int.MAX_VALUE
            val magnets = streams.filter { com.aotv.app.data.torrent.TorrentMagnet.isMagnet(it.url) }
                .sortedWith(
                    compareByDescending<com.aotv.app.data.remote.StremioStream> { if (it.qualityRank > cap) 0 else it.qualityRank }
                        .thenByDescending { com.aotv.app.data.torrent.TorrentMagnet.seeders(it.label) }
                ).map { it.url }
            if (magnets.isEmpty()) return@launch
            debrid.check(magnets, ep?.first ?: 0, ep?.second ?: 0)
            val known = magnets.mapNotNull { u -> debrid.knownCached(u)?.let { u to it } }.toMap()
            _uiState.update { cur ->
                val map = cur.debridCached + known
                val hide = debrid.settings.value.hideUncached
                cur.copy(
                    debridCached = map,
                    debridTag = a.provider.short,
                    stremioStreams = if (hide) cur.stremioStreams.filterNot { map[it.url] == false } else cur.stremioStreams,
                    episodeStremioStreams = if (hide) cur.episodeStremioStreams.filterNot { map[it.url] == false } else cur.episodeStremioStreams,
                )
            }
        }
    }

    /** Tira da lista o torrent que o debrid disse que não tem, quando o ajuste pede. */
    private fun dropUncached(list: List<com.aotv.app.data.remote.StremioStream>, st: UiState) =
        if (!debrid.settings.value.hideUncached || debrid.active() == null) list
        else list.filterNot { st.debridCached[it.url] == false }

    /**
     * Ranking de fontes do filme (Lote 17 item 1/8): o MESMO score da folha
     * do player ([rankSources]) — resolução, velocidade do probe, saúde
     * aprendida, idioma, debrid, CAM/sample. Sem score, a ordem parecia
     * sorteio; aqui o #1 do detalhe é o #1 do player.
     */
    private val supportedCodecs by lazy { com.aotv.app.data.remote.deviceSupportedCodecs() }
    // v1.54.0 (ref. CinemaOS DeviceVideoCaps): capacidades granulares por codec
    // (perfil/nível, 4K, 10-bit) — o nome do codec não diz se o HEVC do aparelho
    // chega a 4K ou Main10 (caso Prism: HEVC 4K HDR recusado no configure()).
    // R4 do review (v1.54.0): o MediaCodecList não muda em runtime — medir
    // 1× por processo (memo) em vez de 1× por tela de detalhe aberta.
    private val videoCaps by lazy { com.aotv.app.data.remote.DeviceCapsMemo.current }

    /** A4 (v1.54.0, review — correção 4): o aparelho toca a fonte com este
     *  rótulo? Nome do codec + perfil medido (4K/10-bit). Com o filtro
     *  "só o que toca" desligado, alimenta o selo "Não toca neste
     *  aparelho" no cartão da fonte (mesmo caminho no celular e na TV). */
    fun isPlayable(label: String): Boolean =
        com.aotv.app.data.remote.isPlayableOnDevice(label, supportedCodecs, videoCaps)

    /** Última fonte à mão neste título, quando a pref "lembrar" está ligada. */
    fun lastPickForTitle(): com.aotv.app.data.local.LastSourcePick? {
        if (!prefs.sourceRememberPick) return null
        val item = stubItem ?: return null
        return prefs.lastSourcePicks["${item.type.name}:${item.tmdbId}"]
    }

    fun rankedSources(): List<com.aotv.app.data.remote.RankedSource> =
        com.aotv.app.data.remote.rankSources(
            facts = _uiState.value.movieFacts(),
            health = prefs.sourceHealth,
            preset = com.aotv.app.data.remote.SourcePreset.of(prefs.sourcePreset),
            strategy = com.aotv.app.data.remote.SourceStrategy.of(prefs.sourceStrategy),
            langPref = prefs.audioPref,
            maxQuality = prefs.maxQuality,
            manualOrder = prefs.sourceManualOrder,
            langFilter = prefs.sourceLangFilter,
            hideUnplayable = prefs.sourceHideUnplayable,
            supportedCodecs = supportedCodecs,
            videoCaps = videoCaps,
            lastPick = lastPickForTitle(),
            originalFirst = prefs.sourceOriginalFirst,
            runtimeMin = _uiState.value.runtimeMin,
            formatPref = com.aotv.app.data.remote.SourceFormat.of(prefs.sourceFormat),
        )

    /** Diagnóstico honesto quando não há fonte tocável (Lote 17 item 7). */
    fun sourceDiagnosis(): String {
        val a = debrid.active()
        return com.aotv.app.data.remote.diagnoseNoSources(
            facts = _uiState.value.movieFacts(),
            debridActive = a != null,
            debridLabel = a?.provider?.label.orEmpty(),
        )
    }

    /**
     * Índice da fonte do Assistir dentro de [UiState.stremioStreams]: o #1
     * do ranking com score explicado (Lote 17). Sem fontes rankeadas, cai
     * no melhor índice antigo.
     */
    fun bestSourceIndex(): Int =
        rankedSources().firstOrNull()?.index
            ?: com.aotv.app.data.remote.bestIndex(_uiState.value.movieFacts(), prefs.maxQuality)

    /** Extrai o stream do trailer (YouTube) p/ o ExoPlayer — toca até com embed bloqueado. null = falhou. */
    suspend fun trailerStream(): com.aotv.app.data.remote.YoutubeTrailer.TrailerStream? {
        val keys = _uiState.value.trailerKeys.ifEmpty { listOf(_uiState.value.trailerKey) }.filter { it.isNotBlank() }
        for (k in keys) { youtubeTrailer.stream(k)?.let { return it } }
        return null
    }

    /** URL é baixável (.mp4 direto)? */
    fun isDownloadable(url: String) = downloads.isDownloadable(url)

    /** Enfileira o download de uma fonte .mp4 (filme ou episódio). */
    fun downloadSource(url: String, lastEpisode: String = "") {
        val it = stubItem ?: return
        viewModelScope.launch {
            downloads.enqueue(
                tmdbId = it.tmdbId, type = it.type.name, title = it.title,
                posterUrl = it.posterUrl, sourceUrl = url, lastEpisode = lastEpisode,
            )
        }
    }

    data class UiState(
        val item: MovieItem? = null,
        val series: SeriesItem? = null,
        /** Id do TMDB resolvido ao abrir (item de addon que chegou só com o id IMDb). 0 = sem resolução. */
        val resolvedTmdbId: Int = 0,
        val seasons: Map<Int, List<EpisodeItem>> = emptyMap(),
        val selectedSeason: Int = 1,
        // (B) Minha Lista — item salvo? (reativo via LibraryRepository.isSaved)
        val isSaved: Boolean = false,
        // ── Lote 21 (v1.31.0) — 👍/👎/favorito do gosto neste perfil ──
        val tasteLiked: Boolean = false,
        val tasteDisliked: Boolean = false,
        val tasteFavorite: Boolean = false,
        // (D) Episódios já vistos desta série, como Set "season:episode" (ex "1:3")
        val watchedEpisodes: Set<String> = emptySet(),
        // Episódio EM ANDAMENTO (< 90%) — estado "vendo" no card. "" se nenhum.
        val watchingEpisode: String = "",
        // (A) Episódio SELECIONADO na aba Episódios (season, episode)
        val selectedEpisode: Pair<Int, Int>? = null,
        // IMDB ID da série (addons Stremio só aceitam "tt")
        val seriesImdbId: String? = null,
        // Streams Stremio (HTTP/4K) do episódio selecionado
        val episodeStremioStreams: List<com.aotv.app.data.remote.StremioStream> = emptyList(),
        val episodeStremioLoading: Boolean = false,
        // Progresso dos plugins do Nuvio no episódio: quantos já responderam
        // de quantos. O rodapé da folha mostra "Buscando em plugins… X/55"
        // enquanto houver pendente (v1.0.7).
        val episodePluginDone: Int = 0,
        val episodePluginTotal: Int = 0,
        // Streams de addons Stremio (só HTTP direto)
        val stremioStreams: List<com.aotv.app.data.remote.StremioStream> = emptyList(),
        val stremioLoading: Boolean = false,
        // Addons Kodi de vídeo habilitados (v1.4, Fase 4) — grupo
        // "Addons Kodi" na folha de fontes; tocar abre o navegador
        // do addon (o Kodi não busca por título aqui — é navegação).
        val kodiVideoAddons: List<KodiAddonStore.KodiAddon> = emptyList(),
        // true até os addons responderem. "Assistir" só libera quando false.
        val sourcesLoading: Boolean = true,
        // Continuar assistindo — progresso salvo (posição + última fonte + episódio)
        val resumePositionMs: Long = 0,
        val resumeDurationMs: Long = 0,
        val resumeSourceUrl: String = "",
        val resumeLastEpisode: String = "",
        /**
         * Já consultou o histórico? Enquanto false o botão principal NÃO age: tocar antes
         * disso caía no caminho "Assistir do zero" e o player salvava posição 0 por cima
         * do progresso real, apagando o "continuar assistindo".
         */
        val resumeLoaded: Boolean = false,
        /** Temporada que o usuário está assistindo (do histórico). 0 = nenhuma. */
        val watchingSeason: Int = 0,
        // Elenco + filmes/séries relacionados (TMDB credits + recommendations)
        val cast: List<com.aotv.app.domain.model.CastMember> = emptyList(),
        /** Direção e roteiro (TMDB credits.crew, já vem no detalhe). Vazio = sem dado (a linha some). */
        val directors: List<String> = emptyList(),
        val writers: List<String> = emptyList(),
        /** Estúdios de produção (TMDB, folha Sobre v1.21.0). Vazio = sem dado (a linha some). */
        val studios: List<String> = emptyList(),
        /** Estúdios com id + logo (Lote 2 item 9b — seção Produção). Vazio = sem dado. */
        val studioDetails: List<com.aotv.app.data.remote.dto.TmdbCompanyDto> = emptyList(),
        /** Pôster por temporada (Lote 2 item 9e — toggle Pôsteres/Texto). Vazio = sem dado. */
        val seasonPosters: Map<Int, String> = emptyMap(),
        val related: List<MovieItem> = emptyList(),
        // ── Coleção/franquia do filme, em ordem cronológica de lançamento ──
        val collectionName: String = "",
        val collectionItems: List<MovieItem> = emptyList(),
        // Chave YouTube do trailer ("" se não houver)
        val trailerKey: String = "",
        // Todos os trailers (melhor primeiro) — tenta o próximo se um bloquear embed (erro 152).
        val trailerKeys: List<String> = emptyList(),
        // Logo do título (TMDB PT-BR → metahub fallback). "" = usa texto.
        val logoUrl: String = "",
        // Filmografia do ator selecionado (clicar no elenco) — null = fechado.
        val personName: String? = null,
        val personCredits: List<MovieItem> = emptyList(),
        val personLoading: Boolean = false,
        /** Lote 21 (v1.31.0): ficha da pessoa — bio (TMDB, senão Wikipédia),
         * linha de detalhes ("Direção · Nascido em 12/03/1975 · Rio de Janeiro"). */
        val personBio: String? = null,
        val personDetails: String? = null,
        val isLoading: Boolean = true,
        val error: String? = null,
        /** Duração do filme no TMDB, em minutos. 0 = desconhecida. */
        val runtimeMin: Int = 0,
        /** Título em idioma original (TMDB original_title / original_name). "" = sem dado. */
        val originalTitle: String = "",
        /** Orçamento do filme em dólares (TMDB). 0 = sem dado; séries sempre 0. */
        val budget: Long = 0,
        /** Receita do filme em dólares (TMDB). 0 = sem dado; séries sempre 0. */
        val revenue: Long = 0,
        // ── Lote 8 — Tela de detalhe (v1.18.0) ──────────────────────────
        // Nota agregada: null = sem fonte com nota (a seção SOME, nunca
        // inventa nota). aggregateError = erro real da busca (MDBList).
        val aggregateScore: Int? = null,
        val aggregateSources: List<DetailSourceRating> = emptyList(),
        val aggregateError: String? = null,
        // ── Lote 12 — Frente 3 (Notas, v1.22.0) ───────────────────────
        // Nota EXIBIDA de filmes e séries (0–10): a agregada do MDBList
        // quando a pref de fonte permite e há nota p/ o título; null =
        // sem nota MDBList (ou fonte TMDB) e a tela usa a nota do TMDB
        // como fallback — a nota nunca some por falta do MDBList nem é
        // inventada. displayRatingSource diz de onde ela veio ("MDBList"
        // ou "TMDB") e a UI mostra o selo. Episódios seguem sempre TMDB.
        val displayRating: Double? = null,
        val displayRatingSource: String = "TMDB",
        // Avaliações do Trakt: série e episódio SEPARADOS — a aba de
        // episódio nunca mostra os comentários da série. Erro real em
        // traktReviewsError; sem Trakt configurado as listas ficam vazias.
        val traktShowReviews: List<com.aotv.app.data.remote.TraktComment> = emptyList(),
        val traktEpisodeReviews: List<com.aotv.app.data.remote.TraktComment> = emptyList(),
        val traktReviewsError: String? = null,
        val traktReviewsLoading: Boolean = false,
        // Frases e ficha (Wikiquote/Wikipédia): null/vazio = sem dado real
        // (a seção SOME). wikiError = erro real da chamada.
        val wikiSummary: String? = null,
        val wikiSummaryTitle: String? = null,
        val wikiQuotes: List<String> = emptyList(),
        val wikiError: String? = null,
        /** Teste das fontes por URL (filme e episódio). */
        val probes: Map<String, com.aotv.app.data.remote.ProbeResult> = emptyMap(),
        /** Onde assistir (Lote 25, v1.35.0 — Frente D, item 10): provedores do TMDB p/ o BR. */
        val watchProviders: com.aotv.app.data.remote.WatchProvidersResult? = null,
        /** Já buscou o onde assistir (true mesmo sem provedor — a seção some, sem retry infinito). */
        val watchProvidersLoaded: Boolean = false,
        /** Magnet → o debrid tem pronto (true) ou não tem (false). Ausente = não se sabe. */
        val debridCached: Map<String, Boolean> = emptyMap(),
        /** Sigla do debrid em uso ("RD", "TB", "PM"). */
        val debridTag: String = "",
        /**
         * CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid
         * ({placeholders}). Vazio = o nome de sempre — a folha não reescreve
         * nada (a pref é GLOBAL do aparelho).
         */
        val debridNameTemplate: String = "",
    ) {
        /** Fontes com o resultado do teste. [runtime] 0 desliga a checagem de outro filme. */
        fun factsOf(streams: List<com.aotv.app.data.remote.StremioStream>, runtime: Int) = streams.map {
            val p = probes[it.url]
            com.aotv.app.data.remote.SourceFacts(
                it.url, it.addon, it.releaseText.ifBlank { it.label }, it.qualityRank, p,
                wrongTitle = p != null && com.aotv.app.data.remote.durationMismatch(runtime, p.sec),
                debrid = if (debridCached[it.url] == true) 2 else 0,
            )
        }
        fun movieFacts() = factsOf(stremioStreams, runtimeMin)
        // Episódio não confere duração (o TMDB varia muito por episódio), igual ao webOS.
        fun episodeFacts() = factsOf(episodeStremioStreams, 0)

        /** Todas as fontes do filme parecem de outro filme (já testadas e com duração errada). */
        val allWrongTitle get() = stremioStreams.isNotEmpty() && movieFacts().all { it.wrongTitle }
    }

    /** Chave canônica de um episódio em [UiState.watchedEpisodes]. */
    private fun epKey(season: Int, episode: Int) = "$season:$episode"

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // Stub do MovieItem que abriu a tela (título/poster/ano) — usado p/ salvar na lista
    // e registrar reprodução, já que load() recebe apenas embedId/tmdbId/type.
    private var stubItem: MovieItem? = null
    // Garante que os coletores reativos (isSaved / watchedEpisodes) só sejam abertos 1x.
    private var observersStarted = false
    // Job do load() em curso: um load novo cancela o anterior (sem dois loads
    // concorrentes disputando o state) e o seq invalida o cão de guarda velho.
    private var loadJob: Job? = null
    private var loadSeq = 0

    companion object {
        // Cão de guarda do load(): aconteça o que acontecer, a tela NUNCA fica presa
        // em "Carregando fontes…" para sempre — em 120s ela destrava e mostra erro.
        private const val LOAD_WATCHDOG_MS = 120_000L
        private const val LOAD_ERROR_MSG = "Não foi possível carregar os detalhes. Verifique a conexão e toque em Tentar novamente."
        private const val LOAD_TIMEOUT_MSG = "O carregamento demorou demais. Toque em Tentar novamente."
    }

    /**
     * Inicializa a tela. Guarda o [stub] (p/ salvar na lista e registrar histórico),
     * abre os coletores reativos da BIBLIOTECA (B: isSaved, D: episódios vistos) e
     * dispara o carregamento de detalhes/fontes.
     */
    fun load(stub: MovieItem) {
        stubItem = stub
        startLibraryObservers(stub.tmdbId, stub.type)
        refreshTaste()
        // Addons Kodi de vídeo (v1.4, Fase 4) — p/ o grupo "Addons Kodi"
        // na folha de fontes. Disco local, nunca trava a tela.
        viewModelScope.launch(Dispatchers.IO) {
            val kodi = runCatching { kodiStore.videoAddons() }.getOrDefault(emptyList())
            _uiState.update { it.copy(kodiVideoAddons = kodi) }
        }
        // Continuar assistindo: lê progresso salvo (posição + última fonte + episódio).
        // withTimeoutOrNull: a leitura local do histórico NUNCA pode segurar o botão
        // "Assistir" — se o Room travar, assume sem progresso e libera em 3s.
        viewModelScope.launch {
            val pb = withTimeoutOrNull(3_000) {
                runCatching { library.getPlayback(stub.tmdbId, stub.type.name) }.getOrNull()
            }
            if (pb == null) {
                _uiState.update { it.copy(resumeLoaded = true) }
            } else {
                // "Vendo": tem progresso mas ainda não passou de 90% (não terminou).
                val notFinished = pb.durationMs <= 0 || pb.positionMs < pb.durationMs * 0.9
                val watching = if (notFinished) {
                    Regex("T(\\d+):E(\\d+)").find(pb.lastEpisode)?.let { m ->
                        val s = m.groupValues[1].toIntOrNull(); val e = m.groupValues[2].toIntOrNull()
                        if (s != null && e != null) epKey(s, e) else ""
                    } ?: ""
                } else ""
                // Temporada do histórico: a lista de episódios abre NELA, não sempre na 1ª.
                val seasonOfHistory = Regex("T(\\d+):E(\\d+)").find(pb.lastEpisode)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                _uiState.update {
                    it.copy(
                        resumePositionMs = pb.positionMs,
                        resumeDurationMs = pb.durationMs,
                        resumeSourceUrl = pb.lastSourceUrl,
                        resumeLastEpisode = pb.lastEpisode,
                        watchingEpisode = watching,
                        resumeLoaded = true,
                        watchingSeason = seasonOfHistory,
                        selectedSeason = if (seasonOfHistory > 0) seasonOfHistory else it.selectedSeason,
                    )
                }
            }
        }
        load(stub.embedId, stub.tmdbId, stub.type)
    }

    /**
     * Recarrega as fontes do filme (botão Recarregar da lista, v1.8.1): re-roda
     * load() no mesmo item — o load de filme não tem cache, então addons e plugins
     * buscam de novo do zero e a lista antiga fica visível até as novas chegarem.
     */
    fun reloadMovieSources() {
        val stub = stubItem ?: return
        load(stub)
    }

    /** Abre os Flows reativos da BIBLIOTECA (uma única vez por tela). */
    private fun startLibraryObservers(tmdbId: Int, type: MediaType) {
        if (observersStarted) return
        observersStarted = true
        // (B) item salvo na Minha Lista?
        viewModelScope.launch {
            library.isSaved(tmdbId, type.name).collect { saved ->
                _uiState.update { it.copy(isSaved = saved) }
            }
        }
        // (D) episódios vistos (apenas séries têm; p/ filmes o Flow fica vazio)
        if (type == MediaType.SERIES) {
            viewModelScope.launch {
                library.watchedEpisodes(tmdbId).collect { list ->
                    _uiState.update { st ->
                        st.copy(watchedEpisodes = list.map { epKey(it.season, it.episode) }.toSet())
                    }
                }
            }
        }
    }

    fun load(embedId: String, tmdbId: Int, type: MediaType) {
        loadJob?.cancel()
        // Emissões adiadas do detalhe anterior não podem cair no novo.
        streamDebounceJob?.cancel()
        probeDebounceJob?.cancel()
        val seq = ++loadSeq
        loadJob = viewModelScope.launch {
            // Cão de guarda: se este load não destravar as flags em 120s (await que
            // não volta, joinAll que não retorna), força o destrave + erro/retry.
            viewModelScope.launch {
                delay(LOAD_WATCHDOG_MS)
                if (seq == loadSeq) {
                    _uiState.update {
                        if (it.isLoading || it.sourcesLoading || it.stremioLoading) it.copy(
                            isLoading = false, sourcesLoading = false, stremioLoading = false,
                            error = it.error ?: LOAD_TIMEOUT_MSG,
                        ) else it
                    }
                }
            }
            try {
                _uiState.update { it.copy(isLoading = true, sourcesLoading = true, error = null) }
                // CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid + a
                // sigla do serviço em uso, lidos no começo do load — o modelo é
                // pref GLOBAL; mudou nas Configurações, a folha nova já usa.
                _uiState.update {
                    it.copy(
                        debridNameTemplate = runCatching { prefs.debridNameTemplate }.getOrDefault(""),
                        debridTag = debrid.active()?.provider?.short ?: it.debridTag,
                    )
                }
            val apiKey = prefs.tmdbApiKey
            // Item de catálogo de addon sem par no TMDB (chegou com o id IMDb): resolve aqui,
            // agora que pode haver chave. Sem chave, o filme toca pelo id IMDb; a série fica
            // sem a lista de episódios (que só o TMDB dá).
            val tmdbId = if (tmdbId <= 0 && embedId.startsWith("tt") && apiKey.isNotBlank()) {
                runCatching {
                    val r = tmdb.findByImdb(embedId, apiKey = apiKey)
                    (if (type == MediaType.SERIES) r.tvResults.firstOrNull() ?: r.movieResults.firstOrNull()
                    else r.movieResults.firstOrNull() ?: r.tvResults.firstOrNull())?.id
                }.getOrNull() ?: 0
            } else tmdbId
            // Item chegou só com o id IMDb e o TMDB foi resolvido agora: o resto da tela
            // (temporadas, player, Minha Lista) precisa do id certo, não do 0.
            if (embedId.startsWith("tt") && tmdbId > 0) {
                stubItem = stubItem?.copy(tmdbId = tmdbId)
                _uiState.update { it.copy(resolvedTmdbId = tmdbId) }
            }

            if (type == MediaType.MOVIE) {
                val addons = prefs.stremioAddonList()

                // Busca o detalhe PRIMEIRO — /movie/{id} inclui imdb_id (rápido, ~500ms).
                val detailDto = if (apiKey.isNotBlank() && tmdbId > 0) {
                    runCatching { tmdb.getMovieDetail(tmdbId, apiKey = apiKey) }.getOrNull()
                } else null

                // Resolve IMDB ID: 1) embedId já é "tt...", 2) imdb_id do detail, 3) external_ids
                val resolvedEmbedId = when {
                    embedId.startsWith("tt") -> embedId
                    detailDto?.imdbId?.startsWith("tt") == true -> detailDto.imdbId!!
                    apiKey.isNotBlank() && tmdbId > 0 ->
                        runCatching { tmdb.getMovieExternalIds(tmdbId, apiKey).imdbId }
                            .getOrNull()?.takeIf { it.startsWith("tt") } ?: embedId
                    else -> embedId
                }

                // Dispara Stremio com IMDB ID (FrostStream SÓ aceita "tt"; FenixFlix aceita tt e tmdb:).
                // IMDB quando existe. O getStreams repete com "tmdb:{id}" sozinho quando o
                // addon não devolve nada por IMDB (UnioFlix rende mais assim, FrostStream só "tt").
                val stremioId = if (resolvedEmbedId.startsWith("tt")) resolvedEmbedId else ""
                val srcJobs = mutableListOf<kotlinx.coroutines.Job>()
                val slots = arrayOfNulls<List<com.aotv.app.data.remote.StremioStream>>(addons.size)
                // Plugins do Nuvio (JS): mesmo slot por plugin, mesma lista de fontes.
                // Os dois merges (addon e plugin) leem os dois arrays, senão um
                // update apagaria as fontes do outro.
                val plugins = if (tmdbId > 0) pluginService.enabledPlugins("movie") else emptyList()
                val pluginSlots = arrayOfNulls<List<com.aotv.app.data.remote.StremioStream>>(plugins.size)
                // Frente 4 (item 4.1, v1.52.0): slot da Usenet — release do
                // indexador DO USUÁRIO (provedor NNTP + Newznab em Configurações;
                // sem cadastro, o slot fica vazio e nada muda).
                val usenetSlot = arrayOfNulls<List<com.aotv.app.data.remote.StremioStream>>(1)
                fun mergedSources() = (slots.filterNotNull() + pluginSlots.filterNotNull() + usenetSlot.filterNotNull())
                    .flatMap { g -> g.sortedByDescending { it.qualityRank } }
                fun sourcesPending() = slots.any { it == null } || pluginSlots.any { it == null } || usenetSlot[0] == null
                if (addons.isNotEmpty() && (tmdbId > 0 || stremioId.isNotBlank())) {
                    // PROGRESSIVO por addon: cada um aparece assim que chega, na ORDEM dos addons
                    // (FrostStream 1º). Addon morto/lento preenche seu slot vazio no timeout, mas
                    // NÃO segura os que já carregaram (antes o awaitAll esperava todos).
                    _uiState.update { it.copy(stremioLoading = true) }
                    addons.forEachIndexed { idx, addon ->
                        srcJobs += launch {
                            val s = runCatching { stremio.getStreams(addon, "movie", stremioId, tmdbId = tmdbId) }.getOrDefault(emptyList())
                            slots[idx] = s
                            // Merge/sort fora do Main, e a emissão com debounce:
                            // cada addon que responde não recompõe o detalhe sozinho.
                            val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedSources()) }
                            updateStreamsDebounced { st ->
                                st.copy(
                                    stremioStreams = dropUncached(merged, st),
                                    stremioLoading = sourcesPending(),
                                )
                            }
                            verify(s)
                        }
                    }
                }

                if (plugins.isNotEmpty()) {
                    // PROGRESSIVO por plugin, igual aos addons: cada provider aparece
                    // assim que responde, com o nome dele como "addon" (o agrupamento
                    // por addon da v1.0.1 mostra FSHD, Redeflix etc. como um grupo).
                    _uiState.update { it.copy(stremioLoading = true) }
                    plugins.forEachIndexed { idx, plugin ->
                        srcJobs += launch {
                            val s = pluginService.getStreamsForPlugin(plugin, tmdbId, "movie")
                            pluginSlots[idx] = s
                            val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedSources()) }
                            updateStreamsDebounced { st ->
                                st.copy(
                                    stremioStreams = dropUncached(merged, st),
                                    stremioLoading = sourcesPending(),
                                )
                            }
                            verify(s)
                        }
                    }
                }

                // Frente 4 (item 4.1, v1.52.0): fonte da Usenet entra na folha
                // (busca Newznab; sem cadastro devolve vazio na hora).
                srcJobs += launch {
                    if (!com.aotv.app.data.usenet.UsenetService.configured(prefs)) {
                        usenetSlot[0] = emptyList(); return@launch
                    }
                    _uiState.update { it.copy(stremioLoading = true) }
                    usenetSlot[0] = com.aotv.app.data.usenet.UsenetService.sourcesFor(
                        prefs, stubItem?.title.orEmpty(),
                        resolvedEmbedId.takeIf { it.startsWith("tt") }.orEmpty(),
                    )
                    val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedSources()) }
                    updateStreamsDebounced { st ->
                        st.copy(
                            stremioStreams = dropUncached(merged, st),
                            stremioLoading = sourcesPending(),
                        )
                    }
                }

                val detail = detailDto?.toMovieItem(resolvedEmbedId)
                // Frente 4 (item 3.2, v1.52.0): o TMDB não resolveu (sem chave, sem par
                // ou chamada falhou) — o detalhe abre a partir do meta do addon de
                // catálogo (Cinemeta vem por padrão; sem ele, os demais addons na
                // ordem). O TMDB continua ganhando quando resolve; o que o addon manda
                // de verdade é exibido, e o que ele não manda fica vazio (nunca inventa).
                val metaDetail = if (detail == null) runCatching {
                    stremio.getCatalogMetaFor("movie", stremioId, tmdbId)
                }.getOrNull() else null
                val detailFinal = detail ?: metaDetail?.let { m ->
                    MovieItem(
                        tmdbId = tmdbId, embedId = resolvedEmbedId, title = m.name,
                        overview = m.description, posterUrl = m.poster, backdropUrl = m.background,
                        year = m.releaseInfo.take(4), rating = m.imdbRating.toDoubleOrNull() ?: 0.0,
                        genres = m.genres, type = MediaType.MOVIE,
                    )
                }
                val castList = detailDto?.credits?.cast.orEmpty()
                    .filter { it.name.isNotBlank() }.take(20).map { it.toCastMember() }
                    .ifEmpty { metaDetail?.cast?.take(20)?.map { n -> com.aotv.app.domain.model.CastMember(0, n, "", "") } ?: emptyList() }
                val relatedList = detailDto?.recommendations?.results.orEmpty()
                    .filterNot { it.adult }.map { it.toMovieItem() }.take(20)

                // Mostra o filme JÁ (hero). As fontes dos addons entram conforme chegam.
                val trailer = detailDto?.videos.bestTrailerKey()
                val trailers = detailDto?.videos.trailerKeys()
                _uiState.update { it.copy(item = detailFinal, runtimeMin = detailDto?.runtime ?: metaDetail?.runtime?.takeWhile { c -> c.isDigit() }?.toIntOrNull() ?: 0, originalTitle = detailDto?.originalTitle.orEmpty(), budget = detailDto?.budget ?: 0, revenue = detailDto?.revenue ?: 0, cast = castList, directors = detailDto?.credits.crewNames("Director").orEmpty(), writers = detailDto?.credits.crewNames("Writer", "Screenplay", "Story").orEmpty(), studios = detailDto?.productionCompanies.orEmpty().map { c -> c.name }.filter { it.isNotBlank() }, studioDetails = detailDto?.productionCompanies.orEmpty(), related = relatedList, trailerKey = trailer, trailerKeys = trailers, isLoading = false, error = if (detailDto == null && metaDetail == null && apiKey.isNotBlank() && tmdbId > 0) LOAD_ERROR_MSG else null) }

                loadDetailExtras(tmdbId, detailFinal?.title.orEmpty(), detailFinal?.year?.toIntOrNull(), true, detailDto?.originalTitle.orEmpty())

                // Franquia (Harry Potter, Velozes…): carrega em paralelo e ordena por data de
                // lançamento, que é a ordem cronológica que o usuário espera assistir.
                detailDto?.collection?.takeIf { it.id > 0 }?.let { ref ->
                    launch {
                        val col = runCatching { tmdb.getCollection(ref.id, apiKey = apiKey) }.getOrNull()
                        val parts = col?.parts.orEmpty()
                            .filterNot { it.adult }
                            .filter { !it.posterPath.isNullOrBlank() }
                            // Sem data (ainda não lançado) vai pro fim, não pro começo.
                            .sortedBy { it.releaseDate?.takeIf { d -> d.isNotBlank() } ?: "9999" }
                            .map { it.toMovieItem() }
                        if (parts.size > 1) {
                            _uiState.update {
                                it.copy(collectionName = col?.name.orEmpty().ifBlank { ref.name }, collectionItems = parts)
                            }
                        }
                    }
                }

                // Logo do título: TMDB (PT-BR) principal, metahub fallback.
                launch {
                    val tmdbLogo = if (apiKey.isNotBlank() && tmdbId > 0)
                        runCatching { tmdb.getMovieImages(tmdbId, apiKey = apiKey).bestLogoUrl() }.getOrNull().orEmpty()
                    else ""
                    val logo = tmdbLogo.ifBlank {
                        if (resolvedEmbedId.startsWith("tt")) "https://images.metahub.space/logo/medium/$resolvedEmbedId/img" else ""
                    }
                    if (logo.isNotBlank()) _uiState.update { it.copy(logoUrl = logo) }
                }

                // Libera "Assistir" só quando todos os addons responderem.
                launch {
                    srcJobs.joinAll()
                    // Resumo para os selos do pôster (4K, HDR, Dolby, DUB), igual ao webOS.
                    if (srcJobs.isNotEmpty()) {
                        val all = withContext(Dispatchers.Default) { mergedSources() }
                        posterInfo.remember(com.aotv.app.domain.model.MediaType.MOVIE, tmdbId, all)
                    }
                    _uiState.update { it.copy(sourcesLoading = false) }
                }
            } else {
                // Chamadas INDEPENDENTES em paralelo (antes tudo em série → detalhe de série lento).
                val detailDtoD = async {
                    if (apiKey.isNotBlank() && tmdbId > 0) runCatching { tmdb.getSeriesDetail(tmdbId, apiKey = apiKey) }.getOrNull() else null
                }
                val seriesImdbD = async {
                    when {
                        embedId.startsWith("tt") -> embedId
                        apiKey.isNotBlank() && tmdbId > 0 ->
                            runCatching { tmdb.getSeriesExternalIds(tmdbId, apiKey).imdbId }.getOrNull()?.takeIf { it.startsWith("tt") }
                        else -> null
                    }
                }
                // null = a chamada FALHOU (diferente de lista vazia): o erro aparece
                // na tela em vez da lista de episódios sumir em silêncio.
                val episodesD = async {
                    if (apiKey.isNotBlank() && tmdbId > 0)
                        runCatching { tmdb.getSeason(tmdbId, 1, apiKey = apiKey).episodes.map { it.toDomain() } }.getOrNull()
                    else emptyList()
                }
                val detailDto = detailDtoD.await()
                // Frente 4 (item 3.2, v1.52.0): TMDB não resolveu — o detalhe da série
                // abre a partir do meta do addon de catálogo (Cinemeta por padrão),
                // incluindo a lista de episódios dos vídeos do meta (sem chave TMDB a
                // série ficava sem episódio nenhum). TMDB continua ganhando quando
                // resolve; episódio sem temporada/nº no meta fica de fora.
                val metaSeries = if (detailDto == null) runCatching {
                    stremio.getCatalogMetaFor("series", embedId.takeIf { it.startsWith("tt") }.orEmpty(), tmdbId)
                }.getOrNull() else null
                val seriesDetail = detailDto?.toDomain(embedId) ?: metaSeries?.let { m ->
                    SeriesItem(
                        tmdbId = tmdbId, embedId = embedId, title = m.name,
                        overview = m.description, posterUrl = m.poster, backdropUrl = m.background,
                        firstAirYear = m.releaseInfo.take(4), rating = m.imdbRating.toDoubleOrNull() ?: 0.0,
                        // Correção (v1.52.0, rodada 2): conta só temporadas reais
                        // (>= 1) — especiais (0) não criam aba fantasma e o total
                        // bate com o mapa de episódios agrupado por temporada.
                        numberOfSeasons = m.videos.map { it.season }.filter { it >= 1 }.distinct().size.coerceAtLeast(1),
                        genres = m.genres,
                    )
                }
                val metaEpisodes = metaSeries?.videos?.takeIf { it.isNotEmpty() }?.map { v ->
                    EpisodeItem(
                        episodeNumber = v.episode, seasonNumber = v.season, name = v.title,
                        overview = v.overview, stillUrl = v.thumbnail, airDate = v.released,
                    )
                }.orEmpty()
                val seriesImdb = seriesImdbD.await()
                val episodes = episodesD.await()
                val castList = detailDto?.credits?.cast.orEmpty()
                    .filter { it.name.isNotBlank() }.take(20).map { it.toCastMember() }
                    .ifEmpty { metaSeries?.cast?.take(20)?.map { n -> com.aotv.app.domain.model.CastMember(0, n, "", "") } ?: emptyList() }
                val relatedList = detailDto?.recommendations?.results.orEmpty()
                    .filterNot { it.adult }.map { it.toMovieItem() }.take(20)
                val trailer = detailDto?.videos.bestTrailerKey()
                val trailers = detailDto?.videos.trailerKeys()
                _uiState.update { state ->
                    state.copy(
                        series = seriesDetail,
                        originalTitle = detailDto?.originalName.orEmpty(),
                        cast = castList,
                        directors = detailDto?.credits.crewNames("Director").orEmpty(),
                        writers = detailDto?.credits.crewNames("Writer", "Screenplay", "Story").orEmpty(),
                        studios = detailDto?.productionCompanies.orEmpty().map { c -> c.name }.filter { it.isNotBlank() },
                        studioDetails = detailDto?.productionCompanies.orEmpty(),
                        // Pôsteres das temporadas (Lote 2 item 9e): do /tv/{id}; sem pôster, fora do mapa.
                        seasonPosters = detailDto?.seasons.orEmpty().mapNotNull { s ->
                            s.posterPath?.takeIf { it.isNotBlank() }?.let { s.seasonNumber to "https://image.tmdb.org/t/p/w342$it" }
                        }.toMap(),
                        related = relatedList,
                        trailerKey = trailer,
                        trailerKeys = trailers,
                        // Hotfix v1.38.1: FUNDIR, não substituir — o loadSeason()
                        // pode já ter preenchido outras temporadas enquanto o
                        // detalhe carregava; `mapOf(1 to ...)` (ou emptyMap()
                        // com a T1 vazia) apagava os episódios que acabaram de
                        // aparecer. Lista vazia NÃO é cacheada (ver loadSeason/
                        // retry): preserva o que já existe.
                        //
                        // Correção (v1.52.0, rodada 2 — hotfix 3.2): os episódios
                        // do meta do addon de catálogo vão para a temporada DE
                        // CADA um (o vídeo do Cinemeta traz seasonNumber). Antes
                        // TODOS caíam na chave 1: numa série de várias temporadas
                        // a aba "Temporada 1" mostrava tudo misturado e as abas
                        // 2+ ficavam vazias (o loadSeason retorna cedo sem chave
                        // TMDB). O ramo TMDB continua na chave 1 (getSeason(tmdbId, 1)).
                        // Temporada 0 (especiais) fica de fora — não há aba pra ela
                        // e misturá-la na T1 era parte do bug.
                        seasons = (episodes?.takeIf { it.isNotEmpty() } ?: metaEpisodes.takeIf { it.isNotEmpty() })
                            ?.let { eps ->
                                if (episodes != null && episodes.isNotEmpty()) state.seasons + (1 to eps)
                                else {
                                    val bySeason = eps.groupBy { it.seasonNumber }.filterKeys { it >= 1 }
                                    if (bySeason.isEmpty()) state.seasons else state.seasons + bySeason
                                }
                            }
                            ?: state.seasons,
                        seriesImdbId = seriesImdb,
                        isLoading = false,
                        sourcesLoading = false,
                        error = when {
                            detailDto == null && metaSeries == null && apiKey.isNotBlank() && tmdbId > 0 -> LOAD_ERROR_MSG
                            episodes == null && apiKey.isNotBlank() && tmdbId > 0 -> "Não foi possível carregar os episódios. Verifique a conexão e toque em Tentar novamente."
                            else -> null
                        },
                    )
                }
                loadDetailExtras(tmdbId, seriesDetail?.title.orEmpty(), seriesDetail?.firstAirYear?.toIntOrNull(), false, detailDto?.originalName.orEmpty())
                // Temporada 1 (Lote mpv 2, v1.37.0): os episódios dela já vêm
                // no carregamento inicial — sem esta chamada, o enriquecimento
                // das notas (Trakt/OMDb/TVmaze) só rodava ao trocar de
                // temporada (loadSeason) e a 1ª tela da série mostrava só a
                // nota do TMDB. O resolver lê título, IMDb id e título
                // original do estado, já preenchidos no update acima.
                if (episodes?.isNotEmpty() == true) enrichSeasonRatings(tmdbId, 1, episodes)
                // Lote v1.46.0 item 6: pré-carrega as outras temporadas juntas (T2..TN, em
                // paralelo com no máximo 3 por vez) — antes só a T1 vinha com o detalhe e o
                // resto carregava por aba sob demanda. Mesmo tratamento do loadSeason: só
                // funde lista não vazia (falha ou lista vazia não cacheia nem apaga nada) e
                // nunca toca no erro da tela — a aba continua carregando sob demanda como
                // antes, e trocar de aba chama loadSeason (que re-busca e enriquece as notas).
                // Sem detalhe (sem nº de temporadas) ou sem chave, nada a pré-carregar.
                val totalSeasons = detailDto?.numberOfSeasons ?: 0
                if (apiKey.isNotBlank() && tmdbId > 0 && totalSeasons > 1) {
                    launch {
                        (2..totalSeasons).chunked(3).forEach { chunk ->
                            chunk.map { s ->
                                async {
                                    if (_uiState.value.seasons[s]?.isNotEmpty() == true) null
                                    else runCatching { tmdb.getSeason(tmdbId, s, apiKey = apiKey).episodes.map { it.toDomain() } }.getOrNull()
                                        ?.takeIf { it.isNotEmpty() }?.let { eps -> s to eps }
                                }
                            }.forEach { deferred ->
                                val loaded = deferred.await() ?: return@forEach
                                val (s, eps) = loaded
                                _uiState.update { st -> st.copy(seasons = st.seasons + (s to eps)) }
                            }
                        }
                    }
                }
                // Logo do título: TMDB (PT-BR) principal, metahub fallback.
                launch {
                    val tmdbLogo = if (apiKey.isNotBlank() && tmdbId > 0)
                        runCatching { tmdb.getSeriesImages(tmdbId, apiKey = apiKey).bestLogoUrl() }.getOrNull().orEmpty()
                    else ""
                    val logo = tmdbLogo.ifBlank {
                        if (seriesImdb?.startsWith("tt") == true) "https://images.metahub.space/logo/medium/$seriesImdb/img" else ""
                    }
                    if (logo.isNotBlank()) _uiState.update { it.copy(logoUrl = logo) }
                }
            }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Qualquer exceção fora dos runCatching (ex. mapeamento de DTO) antes
                // travava a tela no estado inicial para sempre, sem erro e sem retry.
                _uiState.update {
                    it.copy(isLoading = false, sourcesLoading = false, stremioLoading = false, error = LOAD_ERROR_MSG)
                }
            }
        }
    }

    // ── Lote 8 — Tela de detalhe (v1.18.0): seções novas ─────────────────
    // Só LEITURA: nenhuma destas chamadas grava nada (modo privado não
    // precisa bloquear — não há scrobble nem registro aqui). Cada seção
    // some quando não há dado real; erro real vai p/ o campo de erro da
    // seção, nunca "não respondeu" genérico.

    /** Normaliza a nota de uma fonte do MDBList para 0–100 (ver DetailSourceRating).
     * Escalas (Lote 21, v1.31.0 — ver MDBListService.sourceScale100): o array
     * `ratings` da API traz imdb 0–10, letterboxd 0–5, rogerebert 0–4 e o
     * resto (RT, Metacritic, Trakt, TMDB, MDBList) já em 0–100. ATENÇÃO: o
     * tmdb do MDBList é 0–100 — NÃO é o vote_average 0–10 do TMDB. */
    fun normalizeSourceScore(source: String, value: Double): Int {
        val scaled = value * com.aotv.app.data.remote.MDBListService.sourceScale100(source)
        return scaled.roundToInt().coerceIn(0, 100)
    }

    /**
     * Nota agregada do MDBList (0–100) a partir do mapa de fontes
     * ([MDBListService.getRatings]): média das fontes habilitadas, cada uma
     * normalizada p/ 0–100 ([normalizeSourceScore] — mesmo cálculo da seção
     * agregada do Lote 8). null = nenhuma fonte com nota p/ o título.
     */
    fun aggregateMdbScore100(ratings: Map<String, Double?>): Int? {
        val sources = ratings.mapNotNull { (source, value) ->
            if (value == null) null else normalizeSourceScore(source, value)
        }
        return if (sources.isEmpty()) null else sources.sum() / sources.size
    }

    /**
     * Motivo em PT-BR p/ a seção agregada quando o MDBList não devolveu
     * nota (Lote 19, v1.29.0): a seção mostra o motivo em vez de sumir.
     * Nunca inventa nota — só explica por que não há.
     */
    private fun mdbEmptyReason(lookup: com.aotv.app.data.remote.MdbRatingLookup, title: String, originalTitle: String): String {
        lookup.apiError?.let { return mdbList.translateApiError(it) }
        if (lookup.matchedTitle != null) {
            return "O MDBList achou o título, mas nenhuma das fontes de nota ativadas tem nota para ele."
        }
        val original = originalTitle.trim()
        return if (lookup.attemptedTitles.size > 1 && original.isNotBlank()) {
            "O MDBList não achou “$title” nem pelo título original “$original”."
        } else {
            "O MDBList não achou “$title”."
        }
    }

    /**
     * A nota exibida de filmes/séries pode vir do MDBList? Só quando a pref
     * de fonte permite ("auto" ou "mdblist" — "tmdb" força o TMDB) E o
     * MDBList está habilitado (chave configurada + ligado no perfil).
     * "auto" sem chave ou com MDBList desligado cai no TMDB, como hoje.
     */
    fun useMdbListRating(): Boolean =
        prefs.ratingsSource != "tmdb" && mdbList.isEnabled

    private fun loadDetailExtras(tmdbId: Int, title: String, year: Int?, isMovie: Boolean, originalTitle: String) {
        // Onde assistir (Lote 25, v1.35.0 — Frente D, item 10): provedores do
        // TMDB p/ o BR. Sem chave ou sem resposta, fica null e a seção some.
        viewModelScope.launch {
            val repo = com.aotv.app.data.remote.WatchProvidersRepository(tmdb, prefs)
            val result = repo.forTitle(tmdbId, isMovie)
            _uiState.update { it.copy(watchProviders = result, watchProvidersLoaded = true) }
        }
        if (title.isBlank()) return
        // Nota agregada (MDBList) + nota exibida: UMA só chamada p/ os dois
        // usos. Busca quando a seção agregada está ligada OU quando a nota
        // exibida pode vir do MDBList; sem fonte com nota, fica null, a
        // seção mostra o motivo (Lote 19) e o TMDB assume como fallback
        // (nunca inventa nota).
        if ((prefs.detailShowAggregateRating || useMdbListRating()) && mdbList.isEnabled) {
            viewModelScope.launch {
                // Lote 19 (v1.29.0): getRatingsWithFallback tenta o título
                // localizado e depois o original; sem nota, o motivo vai p/
                // aggregateError e a seção o mostra em vez de sumir.
                // Lote 21 (v1.31.0): busca POR ID TMDB primeiro (o detalhe
                // já tem o tmdbId) — título só como fallback.
                mdbList.getRatingsWithFallback(title, originalTitle, year, isMovie, tmdbId).onSuccess { lookup ->
                    val ratings = lookup.ratings
                    val sources = ratings.mapNotNull { (source, value) ->
                        if (value == null) null else DetailSourceRating(source, normalizeSourceScore(source, value))
                    }
                    val score = aggregateMdbScore100(ratings)
                    _uiState.update {
                        it.copy(
                            aggregateScore = if (prefs.detailShowAggregateRating) score else it.aggregateScore,
                            aggregateSources = if (prefs.detailShowAggregateRating) sources else it.aggregateSources,
                            aggregateError = if (prefs.detailShowAggregateRating) {
                                if (score != null) null else mdbEmptyReason(lookup, title, originalTitle)
                            } else it.aggregateError,
                            // Nota exibida em 0–10 (mesma média da agregada).
                            // Sem nota MDBList p/ o título, displayRating fica
                            // null e a tela mostra a nota do TMDB.
                            displayRating = if (useMdbListRating() && score != null) score / 10.0 else it.displayRating,
                            displayRatingSource = if (useMdbListRating() && score != null) "MDBList" else it.displayRatingSource,
                        )
                    }
                }.onFailure { e ->
                    _uiState.update { it.copy(aggregateError = e.message ?: e.javaClass.simpleName) }
                }
            }
        }
        // Avaliações do Trakt (série/filme): só com client ID configurado.
        if (prefs.detailShowTraktReviews && trakt.configured) {
            viewModelScope.launch {
                _uiState.update { it.copy(traktReviewsLoading = true) }
                val result = if (isMovie) trakt.getMovieComments(tmdbId) else trakt.getShowComments(tmdbId)
                result.onSuccess { comments ->
                    _uiState.update { it.copy(traktShowReviews = comments, traktReviewsError = null, traktReviewsLoading = false) }
                }.onFailure { e ->
                    _uiState.update { it.copy(traktReviewsError = e.message ?: e.javaClass.simpleName, traktReviewsLoading = false) }
                }
            }
            if (!isMovie) {
                val ep = _uiState.value.selectedEpisode
                if (ep != null) loadEpisodeReviews(tmdbId, ep.first, ep.second)
            }
        }
        // Frases e ficha (Wikiquote/Wikipédia): sem credencial, sem dado = some.
        if (prefs.detailShowQuotes) {
            viewModelScope.launch {
                val summary = runCatching { wiki.getSummary(title, originalTitle) }
                val quotes = runCatching { wiki.getQuotes(title, originalTitle) }
                val summaryValue = summary.getOrNull()
                val error = summary.exceptionOrNull() ?: quotes.exceptionOrNull()
                _uiState.update {
                    it.copy(
                        wikiSummary = summaryValue?.extract,
                        wikiSummaryTitle = summaryValue?.title,
                        wikiQuotes = quotes.getOrDefault(emptyList()),
                        wikiError = error?.message ?: error?.javaClass?.simpleName,
                    )
                }
            }
        }
    }

    /** Avaliações do Trakt do episódio selecionado (só séries). */
    fun loadEpisodeReviews(tmdbId: Int, season: Int, episode: Int) {
        if (!prefs.detailShowTraktReviews || !trakt.configured) return
        if (season <= 0 || episode <= 0 || tmdbId <= 0) return
        viewModelScope.launch {
            trakt.getEpisodeComments(tmdbId, season, episode).onSuccess { comments ->
                _uiState.update { it.copy(traktEpisodeReviews = comments) }
            }.onFailure { e ->
                _uiState.update { it.copy(traktReviewsError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    /**
     * Reexecuta o carregamento do detalhe (botão "Tentar novamente" do cartão de
     * erro e da tela de temporada vazia). Usa o stub guardado em [load].
     *
     * Lote mpv 3 (v1.38.0): o retry também recarrega a temporada selecionada.
     * Antes só o detalhe era recarregado e uma lista vazia cacheada em
     * `seasons` nunca era refeita — o botão não resolvia (o Davi viu isso
     * na Temporada 6 de O Mentalista). A entrada vazia é limpa na hora e a
     * temporada é recarregada depois que o detalhe assenta (o load() repõe
     * `seasons` com a temporada 1; recarregar antes seria apagado por ele).
     */
    fun retry() {
        _uiState.update { it.copy(error = null) }
        stubItem?.let { item ->
            if (item.type == MediaType.SERIES) {
                val season = _uiState.value.selectedSeason
                if (season > 0) {
                    _uiState.update { it.copy(seasons = it.seasons - season) }
                }
            }
            load(item)
            if (item.type == MediaType.SERIES) {
                val season = _uiState.value.selectedSeason
                val tmdbId = item.tmdbId
                if (season > 0) {
                    viewModelScope.launch {
                        withTimeoutOrNull(60_000) { _uiState.first { !it.isLoading } }
                        val current = _uiState.value.seasons[season]
                        if (current.isNullOrEmpty()) loadSeason(tmdbId, season)
                    }
                }
            }
        }
    }

    // ───────────────────────── (B) MINHA LISTA ─────────────────────────

    /**
     * Alterna o item atual na Minha Lista. Usa o [stubItem] (título/poster/ano/tipo)
     * passado em [load]. Sem stub não há o que salvar (no-op).
     */
    fun toggleSave() {
        val item = stubItem ?: return
        viewModelScope.launch {
            val adding = !_uiState.value.isSaved
            if (adding) library.saveToList(item) else library.removeFromList(item)
            trakt.watchlistChanged(item.tmdbId, item.type.name, adding)
            // Simkl: adicionar sincroniza (plantowatch); remover é no-op de
            // propósito dentro do serviço (nunca apaga o histórico assistido).
            simkl.watchlistChanged(item.tmdbId, item.type.name, adding)
            // Lote 25 (v1.35.0) — Frente D, item 14: a mudança local entra no
            // sync contínuo (envio 3 s depois, sem eco).
            com.aotv.app.data.sync.HistoryContinuousSync.noteLocalChange(simkl, trakt, prefs, playing = false)
            // o estado isSaved é atualizado pelo coletor reativo de startLibraryObservers
        }
    }

    // ───────────────────────── LOTE 21 — GOSTO (👍/👎/⭐) ─────────────────────────

    /** Lê os sinais de gosto do título atual (chamado ao carregar o detalhe). */
    fun refreshTaste() {
        val item = stubItem ?: return
        val key = tasteKey(item.tmdbId, item.type.name)
        _uiState.update {
            it.copy(
                tasteLiked = key in parseTasteCsv(prefs.tasteLikes),
                tasteDisliked = key in parseTasteCsv(prefs.tasteDislikes),
                tasteFavorite = key in parseTasteCsv(prefs.tasteFavorites),
            )
        }
    }

    /** Autoplay do trailer ligado neste perfil (Lote 21, item 3). */
    fun trailerAutoplayOn(): Boolean = prefs.trailerAutoplay

    /** Autoplay do trailer só no Wi-Fi (padrão: sim). */
    fun trailerAutoplayWifiOnly(): Boolean = prefs.trailerAutoplayWifiOnly

    // ── Lote v1.47.3 — aviso de estreia no calendário ──────────────────────
    // Botão do detalhe que aparece quando o título AINDA vai lançar (filme:
    // release_date futura; série: próximo episódio futuro). A data em si não
    // vive aqui: o calendário de lançamentos relê do TMDB (cache de 6 h).

    private val _releaseReminder = MutableStateFlow(false)

    /** O título aberto tem aviso de estreia no calendário? */
    val releaseReminder: kotlinx.coroutines.flow.StateFlow<Boolean> = _releaseReminder.asStateFlow()

    /** Sincroniza o estado do aviso com a pref (quando o detalhe abre). */
    fun syncReleaseReminder(tmdbId: Int, type: String) {
        _releaseReminder.value = prefs.isCalendarManual("$type:$tmdbId")
    }

    /** Liga/desliga o aviso de estreia no calendário. */
    fun toggleReleaseReminder(tmdbId: Int, type: String) {
        val key = "$type:$tmdbId"
        if (prefs.isCalendarManual(key)) prefs.removeCalendarManual(key) else prefs.addCalendarManual(key)
        _releaseReminder.value = prefs.isCalendarManual(key)
        // Lote v1.47.4: o vigia de 2º plano segue os avisos manuais — o
        // 1º "Avisar" liga o trabalho periódico; tirar o último desliga.
        com.aotv.app.data.recordings.WorkScheduler.syncReleaseCalendarWatch(
            appContext,
            prefs.calendarManual.isNotEmpty(),
        )
    }

    /** 👍 neste título (tira o 👎 se houver). */
    fun toggleTasteLike() {
        val item = stubItem ?: return
        val key = tasteKey(item.tmdbId, item.type.name)
        val likes = parseTasteCsv(prefs.tasteLikes).toMutableSet()
        val dislikes = parseTasteCsv(prefs.tasteDislikes).toMutableSet()
        if (key in likes) likes.remove(key) else { likes.add(key); dislikes.remove(key) }
        prefs.tasteLikes = tasteCsvOf(likes)
        prefs.tasteDislikes = tasteCsvOf(dislikes)
        refreshTaste()
    }

    /** 👎 neste título (tira o 👍 se houver; o título some das recomendações). */
    fun toggleTasteDislike() {
        val item = stubItem ?: return
        val key = tasteKey(item.tmdbId, item.type.name)
        val likes = parseTasteCsv(prefs.tasteLikes).toMutableSet()
        val dislikes = parseTasteCsv(prefs.tasteDislikes).toMutableSet()
        if (key in dislikes) dislikes.remove(key) else { dislikes.add(key); likes.remove(key) }
        prefs.tasteLikes = tasteCsvOf(likes)
        prefs.tasteDislikes = tasteCsvOf(dislikes)
        refreshTaste()
    }

    /** ⭐ favorito do gosto (3+ viram sementes das recomendações). */
    fun toggleTasteFavorite() {
        val item = stubItem ?: return
        val key = tasteKey(item.tmdbId, item.type.name)
        val favorites = parseTasteCsv(prefs.tasteFavorites).toMutableSet()
        if (key in favorites) favorites.remove(key) else favorites.add(key)
        prefs.tasteFavorites = tasteCsvOf(favorites)
        refreshTaste()
    }

    // ───────────────────────── (C) CONTINUAR ASSISTINDO ─────────────────────────

    /**
     * Registra o título atual no histórico de reproduções (filme ou série). Chamado
     * no clique de "Assistir"/fonte — não depende do player abrir de fato.
     * [lastEpisode] ex "T1:E3" p/ série, vazio p/ filme.
     * Modo privado (Lote 2, v1.10.0): não registra — o título não entra no
     * Continuar assistindo nem no histórico.
     */
    fun recordPlayback(lastEpisode: String = "") {
        if (prefs.privateMode) return
        val item = stubItem ?: return
        viewModelScope.launch {
            library.recordPlayback(item, lastEpisode = lastEpisode)
        }
    }

    // ───────────────────────── FILMOGRAFIA DO ATOR ─────────────────────────

    /**
     * Abre a página da pessoa (Lote 21, v1.31.0): filmografia (combined_credits
     * do TMDB, ordenada por popularidade/ano) + ficha (bio do TMDB, senão da
     * Wikipédia em PT-BR, + departamento/nascimento/local). Sem dado, a seção
     * some — nunca inventa bio.
     */
    fun openPerson(personId: Int, name: String) {
        _uiState.update {
            it.copy(personName = name, personCredits = emptyList(), personLoading = true, personBio = null, personDetails = null)
        }
        viewModelScope.launch {
            val apiKey = prefs.tmdbApiKey
            val credits = if (apiKey.isNotBlank() && personId > 0) {
                runCatching { tmdb.getPersonCredits(personId, apiKey = apiKey).cast }.getOrDefault(emptyList())
            } else emptyList()
            val items = credits
                .filterNot { it.adult }
                .filter { (it.posterPath != null) && (it.title != null || it.name != null) }
                .map { it.toMovieItem() }
                .distinctBy { it.tmdbId }
                .sortedByDescending { it.year }
            // Ficha: TMDB primeiro (bio PT-BR quando houver), Wikipédia como
            // fallback p/ a bio. Depois da filmografia, sem travar a tela.
            val person = if (apiKey.isNotBlank() && personId > 0) {
                runCatching { tmdb.getPerson(personId, apiKey = apiKey) }.getOrNull()
            } else null
            val wikiBio = if (person?.biography.isNullOrBlank()) {
                runCatching { wiki.getSummary(name) }.getOrNull()?.extract?.takeIf { it.isNotBlank() }
            } else null
            val bio = person?.biography?.trim()?.takeIf { it.isNotBlank() } ?: wikiBio
            val details = buildList {
                person?.department?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
                person?.birthday?.trim()?.takeIf { it.isNotBlank() }?.let { add("Nascido em ${formatBrDate(it)}") }
                person?.placeOfBirth?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ").takeIf { it.isNotBlank() }
            _uiState.update {
                if (it.personName != name) it // outro ator/foi fechado
                else it.copy(personCredits = items, personLoading = false, personBio = bio, personDetails = details)
            }
        }
    }

    /** "1975-03-12" → "12/03/1975" (best-effort; sem data válida, volta cru). */
    private fun formatBrDate(iso: String): String {
        val parts = iso.trim().split("-")
        return if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else iso
    }

    fun closePerson() {
        _uiState.update { it.copy(personName = null, personCredits = emptyList(), personLoading = false, personBio = null, personDetails = null) }
    }

    // ───────────────────────── (D) EPISÓDIOS VISTOS ─────────────────────────

    /**
     * Marca um episódio como visto (chamado ao tocar o episódio).
     * Modo privado (Lote 2, v1.10.0): não marca — o episódio não aparece
     * como visto depois, nem a série entra no Continuar assistindo.
     */
    fun markEpisodeWatched(season: Int, episode: Int) {
        if (prefs.privateMode) return
        val item = stubItem ?: return
        viewModelScope.launch {
            library.markEpisodeWatched(item.tmdbId, season, episode)
            // (C) também registra a série no "continuar assistindo" com o último episódio
            library.recordPlayback(item, lastEpisode = "T$season:E$episode")
        }
    }

    /**
     * Painel de opções do episódio (Lote 14, v1.24.0): marca/desmarca UM
     * episódio. Desmarcar só tira de vistos — não apaga o progresso do
     * player nem tira a série do Continuar (o que foi assistido continua
     * assistido; só a marca some).
     */
    fun toggleEpisodeWatched(season: Int, episode: Int) {
        if (prefs.privateMode) return
        val item = stubItem ?: return
        val key = epKey(season, episode)
        if (_uiState.value.watchedEpisodes.contains(key)) {
            viewModelScope.launch { library.unmarkEpisodeWatched(item.tmdbId, season, episode) }
        } else {
            markEpisodeWatched(season, episode)
        }
    }

    /** Números dos episódios da temporada que o catálogo local conhece. */
    private fun seasonEpisodeNumbers(season: Int): List<Int> =
        _uiState.value.seasons[season]?.map { it.episodeNumber }.orEmpty()

    /**
     * Painel de opções do episódio (Lote 14, v1.24.0): marca todos os
     * episódios ANTERIORES ao [episode] na mesma temporada — só os que
     * existem no catálogo local ([seasonEpisodeNumbers]). O Continuar
     * continua apontando p/ o episódio do painel (o próximo a ver).
     */
    fun markPreviousEpisodesWatched(season: Int, episode: Int) {
        if (prefs.privateMode) return
        val item = stubItem ?: return
        val previous = seasonEpisodeNumbers(season).filter { it in 1 until episode }
        if (previous.isEmpty()) return
        viewModelScope.launch {
            library.markEpisodesWatched(item.tmdbId, season, previous)
            library.recordPlayback(item, lastEpisode = "T$season:E$episode")
        }
    }

    /**
     * Painel de opções do episódio (Lote 14, v1.24.0): marca TODA a
     * temporada como assistida — só os episódios que existem no catálogo
     * local. O Continuar aponta p/ o último episódio da temporada.
     */
    fun markSeasonWatched(season: Int) {
        if (prefs.privateMode) return
        val item = stubItem ?: return
        val all = seasonEpisodeNumbers(season)
        if (all.isEmpty()) return
        val last = all.max()
        viewModelScope.launch {
            library.markEpisodesWatched(item.tmdbId, season, all)
            library.recordPlayback(item, lastEpisode = "T$season:E$last")
        }
    }

    // ───────────────────────── (A) FONTES DO EPISÓDIO SELECIONADO ─────────────────────────

    /** Busca nos addons as fontes do episódio selecionado, para o painel de fontes. */
    fun selectEpisode(season: Int, episode: Int) {
        // Emissões adiadas do episódio anterior não podem cair no novo.
        streamDebounceJob?.cancel()
        probeDebounceJob?.cancel()
        // Stremio do episódio (HTTP/4K) — PROGRESSIVO por addon: cada um aparece assim que
        // responde, na ordem dos addons. Addon lento/morto não segura os que já chegaram
        // (antes o awaitAll esperava todos → até 10s de tela vazia ao trocar de episódio).
        val imdb = _uiState.value.seriesImdbId.orEmpty()
        // Série não preenche state.item, então o tmdbId vem do stub que abriu a tela.
        val seriesTmdb = stubItem?.tmdbId ?: 0
        // Avaliações do episódio selecionado (Lote 8): nunca reuse as da série.
        loadEpisodeReviews(seriesTmdb, season, episode)
        val addons = prefs.stremioAddonList()
        // Plugins do Nuvio (JS) precisam do id do TMDB (não usam IMDb).
        val plugins = if (seriesTmdb > 0) pluginService.enabledPlugins("tv") else emptyList()
        val pluginIds = plugins.map { it.id }
        val key = season to episode
        // v1.0.7 — troca de episódio (ou da lista de plugins): descarta a rodada
        // anterior. Reabrir o MESMO episódio reaproveita o cache: os jobs que
        // ainda rodam continuam, os que já terminaram não relançam.
        if (key != episodePluginCacheKey || pluginIds != episodePluginCacheIds) {
            episodePluginJobs.forEach { it.cancel() }
            episodePluginJobs.clear()
            episodePluginCacheKey = key
            episodePluginCacheIds = pluginIds
            episodePluginCacheSlots = arrayOfNulls(plugins.size)
            episodePluginJobRunning = BooleanArray(plugins.size)
        }
        val pluginSlots = episodePluginCacheSlots
        // Frente 4 (item 4.1, v1.52.0): Usenet entra na folha do episódio mesmo
        // sem addon/plugin — é fonte independente (provedor + indexador do usuário).
        val usenetOn = com.aotv.app.data.usenet.UsenetService.configured(prefs)
        val canSearch = ((imdb.isNotBlank() || seriesTmdb > 0) && addons.isNotEmpty()) || plugins.isNotEmpty() || usenetOn
        if (canSearch) {
            val slots = arrayOfNulls<List<com.aotv.app.data.remote.StremioStream>>(addons.size)
            val usenetSlot = arrayOfNulls<List<com.aotv.app.data.remote.StremioStream>>(1)
            fun mergedEpisodeSources() = (slots.filterNotNull() + pluginSlots.filterNotNull() + usenetSlot.filterNotNull())
                .flatMap { g -> g.sortedByDescending { it.qualityRank } }
            fun episodePending() = slots.any { it == null } || pluginSlots.any { it == null } || usenetSlot[0] == null
            fun pluginDone() = pluginSlots.count { it != null }
            fun maybeRememberPoster() {
                if (slots.none { it == null } && pluginSlots.none { it == null }) {
                    posterInfo.remember(com.aotv.app.domain.model.MediaType.SERIES, seriesTmdb, mergedEpisodeSources())
                }
            }
            _uiState.update {
                it.copy(
                    selectedEpisode = season to episode,
                    // Restaura os streams de plugin já encontrados (cache); os
                    // addons recomeçam (são rápidos) e entram à medida que respondem.
                    episodeStremioStreams = dropUncached(prefs.sortStreams(mergedEpisodeSources()), it),
                    episodeStremioLoading = episodePending(),
                    episodePluginDone = pluginDone(),
                    episodePluginTotal = plugins.size,
                )
            }
            addons.forEachIndexed { idx, addon ->
                viewModelScope.launch {
                    val s = runCatching { stremio.getStreams(addon, "series", imdb, season, episode, seriesTmdb) }
                        .getOrDefault(emptyList())
                    slots[idx] = s
                    // Todos os addons responderam. O episódio também vale para o pôster da série.
                    maybeRememberPoster()
                    if (_uiState.value.selectedEpisode == (season to episode)) verify(s)
                    val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedEpisodeSources()) }
                    updateStreamsDebounced { st ->
                        if (st.selectedEpisode != (season to episode)) st
                        else st.copy(
                            // Ordem dos ADDONS (slots seguem o gerenciador) e, dentro de cada
                            // addon, maior qualidade primeiro.
                            episodeStremioStreams = dropUncached(merged, st),
                            episodeStremioLoading = episodePending(),
                        )
                    }
                }
            }
            plugins.forEachIndexed { idx, plugin ->
                // Já tem resultado (cache) ou já está rodando: não relança.
                if (pluginSlots[idx] != null || episodePluginJobRunning.getOrElse(idx) { false }) return@forEachIndexed
                episodePluginJobRunning[idx] = true
                episodePluginJobs += viewModelScope.launch {
                    try {
                        val s = pluginService.getStreamsForPlugin(plugin, seriesTmdb, "tv", season, episode)
                        pluginSlots[idx] = s
                        maybeRememberPoster()
                        if (_uiState.value.selectedEpisode == (season to episode)) verify(s)
                        val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedEpisodeSources()) }
                        updateStreamsDebounced { st ->
                            if (st.selectedEpisode != (season to episode)) st
                            else st.copy(
                                episodeStremioStreams = dropUncached(merged, st),
                                episodeStremioLoading = episodePending(),
                                episodePluginDone = pluginDone(),
                                episodePluginTotal = plugins.size,
                            )
                        }
                    } finally {
                        episodePluginJobRunning[idx] = false
                    }
                }
            }
            // Frente 4 (item 4.1, v1.52.0): release da Usenet (indexador do
            // usuário) entra na folha do episódio como fonte `nntp://nzb/…`.
            viewModelScope.launch {
                usenetSlot[0] = com.aotv.app.data.usenet.UsenetService.sourcesFor(
                    prefs, stubItem?.title.orEmpty(), imdb, season, episode,
                )
                if (_uiState.value.selectedEpisode != (season to episode)) return@launch
                val merged = withContext(Dispatchers.Default) { prefs.sortStreams(mergedEpisodeSources()) }
                updateStreamsDebounced { st ->
                    if (st.selectedEpisode != (season to episode)) st
                    else st.copy(
                        episodeStremioStreams = dropUncached(merged, st),
                        episodeStremioLoading = episodePending(),
                        episodePluginDone = pluginDone(),
                        episodePluginTotal = plugins.size,
                    )
                }
            }
        } else {
            _uiState.update {
                it.copy(
                    selectedEpisode = season to episode,
                    episodeStremioStreams = emptyList(),
                    episodeStremioLoading = false,
                    episodePluginDone = 0,
                    episodePluginTotal = 0,
                )
            }
        }
    }

    /**
     * Recarrega as fontes do episódio selecionado (botão Recarregar da folha, v1.8.1).
     * Invalida o cache de plugins p/ os jobs relançarem de verdade — selectEpisode
     * sozinho reaproveitaria o cache do mesmo episódio — e re-chama selectEpisode
     * no mesmo episódio. A folha não fecha (selectedEpisode continua setado) e o
     * estado de carregamento aparece como na 1ª busca.
     */
    fun reloadEpisodeSources() {
        val (season, episode) = _uiState.value.selectedEpisode ?: return
        episodePluginCacheKey = null
        selectEpisode(season, episode)
    }

    /** Fecha o painel de servidores do episódio selecionado. */
    fun clearSelectedEpisode() {
        // v1.0.7: fechar a folha NÃO cancela mais os jobs de plugin — eles
        // terminam em segundo plano e o resultado fica no cache do episódio;
        // reabrir o mesmo episódio restaura tudo sem recomeçar a fila.
        // (Antes, fechar cancelava os 55 jobs e reabrir relançava tudo do
        // zero, então a fila nunca drenava.) Os jobs morrem sozinhos ao
        // trocar de episódio (selectEpisode) ou ao sair da tela (ViewModel).
        _uiState.update {
            it.copy(
                selectedEpisode = null,
                episodeStremioStreams = emptyList(), episodeStremioLoading = false,
                episodePluginDone = 0, episodePluginTotal = 0,
            )
        }
    }

    fun loadSeason(tmdbId: Int, season: Int) {
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(selectedSeason = season) }
            val episodes = runCatching {
                tmdb.getSeason(tmdbId, season, apiKey = apiKey).episodes.map { it.toDomain() }
            }.getOrNull()
            if (episodes != null && episodes.isNotEmpty()) {
                _uiState.update { it.copy(seasons = it.seasons + (season to episodes)) }
                enrichSeasonRatings(tmdbId, season, episodes)
            } else {
                // Lote mpv 3 (v1.38.0): lista vazia NÃO é cacheada — pode ser
                // resposta transitória (conexão lenta) e um `[]` em `seasons`
                // nunca seria refeito (ver [retry]). Temporada que o TMDB
                // lista sem episódios de verdade cai no mesmo erro (rara).
                // Antes a falha sobrescrevia a temporada com lista vazia e não avisava
                // nada — os episódios sumiam sem explicação.
                _uiState.update { it.copy(error = "Não foi possível carregar a Temporada $season. Toque em Tentar novamente.") }
            }
        }
    }

    // ── Notas dos episódios — fontes extras (Lote 24 item 12, v1.34.0) ───
    // Lazy e em 2º plano: a temporada abre com a nota do TMDB como hoje e
    // as outras fontes enriquecem cada episódio quando chegam (timeout de
    // 8 s por fonte, falha de uma nunca quebra as outras — ver
    // [EpisodeRatingsResolver]). Cada episódio resolvido atualiza só o seu
    // card e a sua célula do mapa (a ordenação por nota e as cores passam a
    // usar a nota resolvida). Modo "tmdb": nada a enriquecer.
    //
    // Guarda: se a temporada foi recarregada (ou a série trocada) enquanto
    // o job rodava, a lista atual não casa mais com a capturada e o
    // resultado é descartado — nunca aplica nota de uma temporada em outra.

    private fun enrichSeasonRatings(tmdbId: Int, season: Int, episodes: List<EpisodeItem>) {
        if (episodeRatings.modeFlow.value == MODE_TMDB) return
        val title = _uiState.value.series?.title ?: _uiState.value.item?.title.orEmpty()
        val originalTitle = _uiState.value.originalTitle
        val imdbId = _uiState.value.seriesImdbId
        seasonRatingsJob?.cancel()
        seasonRatingsJob = viewModelScope.launch {
            val episodeNumbers = episodes.map { it.episodeNumber }.toSet()
            val jobs = episodes.map { ep ->
                async {
                    try {
                        val resolved = episodeRatings.resolve(
                            tmdbId = tmdbId,
                            season = season,
                            episode = ep.episodeNumber,
                            title = title,
                            imdbId = imdbId,
                            tmdbRating = ep.rating,
                            originalTitle = originalTitle,
                        )
                        ep to resolved
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        null
                    }
                }
            }
            jobs.forEach { deferred ->
                val pair = deferred.await() ?: return@forEach
                val (ep, resolved) = pair
                if (!resolved.hasRating) return@forEach
                _uiState.update { state ->
                    val current = state.seasons[season] ?: return@update state
                    if (current.map { it.episodeNumber }.toSet() != episodeNumbers) return@update state
                    val updated = current.map { cur ->
                        if (cur.episodeNumber == ep.episodeNumber) {
                            cur.copy(rating = resolved.value, ratingSource = resolved.label)
                        } else {
                            cur
                        }
                    }
                    state.copy(seasons = state.seasons + (season to updated))
                }
            }
        }
    }
}
