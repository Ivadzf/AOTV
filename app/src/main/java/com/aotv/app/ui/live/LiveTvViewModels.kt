package com.aotv.app.ui.live

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aotv.app.data.live.LiveChannel
import com.aotv.app.data.live.LiveProgram
import com.aotv.app.data.live.LiveSourceType
import com.aotv.app.data.live.LiveTvRepository
import com.aotv.app.data.live.VodCategory
import com.aotv.app.data.live.VodEpisode
import com.aotv.app.data.live.VodItem
import com.aotv.app.data.live.VodSeriesDetail
import com.aotv.app.data.remote.AddonTvCatalog
import com.aotv.app.data.remote.AddonTvCatalogLoader
import com.aotv.app.data.remote.AddonTvCatalogs
import com.aotv.app.data.remote.AddonTvChannel
import com.aotv.app.data.remote.AddonTvDiag
import com.aotv.app.data.remote.epgFromMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Linha da lista de canais com o que está passando agora. */
data class LiveRow(val channel: LiveChannel, val now: LiveProgram?, val next: LiveProgram?, val favorite: Boolean)

@HiltViewModel
class LiveTvViewModel @Inject constructor(
    private val repo: LiveTvRepository,
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
    private val tvCatalogs: AddonTvCatalogLoader,
) : ViewModel() {

    data class View(
        val hasSources: Boolean = false,
        val rows: List<LiveRow> = emptyList(),
        /** Grupos com a contagem, na ordem em que aparecem na lista. */
        val groups: List<Pair<String, Int>> = emptyList(),
        /** Canais por grupo (a lista INTEIRA, sem filtro nem busca), p/ os cartões do hub da Live TV (Lote 9, v1.19.0). Um canal em 2 grupos aparece nos 2, igual à contagem de [groups]. */
        val groupedRows: Map<String, List<LiveRow>> = emptyMap(),
        val favoriteCount: Int = 0,
        val recentCount: Int = 0,
        val total: Int = 0,
        val filter: String = ALL,
        val query: String = "",
        val loading: Boolean = false,
        val epgLoading: Boolean = false,
        val error: String? = null,
        val now: Long = System.currentTimeMillis(),
        /** Guia completo por canal (a grade usa a lista inteira, não só agora/a seguir). */
        val epg: Map<String, List<LiveProgram>> = emptyMap(),
        /** Hora da última atualização do guia (epoch ms, 0 = nunca) — a grade mostra "guia salvo de HH:mm". */
        val epgUpdatedAt: Long = 0L,
        // Lote 8 (v1.18.0): guia configurável e exibição de canais (por perfil).
        val guideDaysAhead: Int = 3,
        val guideHoursBack: Int = 1,
        val showLogos: Boolean = true,
        val showNames: Boolean = true,
        val showNumbers: Boolean = false,
        val cleanGroupNames: Boolean = false,
        // Lote 15 (v1.25.0, Bloco 2): canais de TV dos addons ligados.
        /** Carregando os catálogos de TV dos addons. */
        val addonLoading: Boolean = false,
        /** Falha ao ler TODOS os addons (nenhum respondeu); null = ok ou sem addon de TV. */
        val addonError: String? = null,
        /**
         * Diagnóstico (Lote 16, v1.26.0): addons que RESPONDERAM mas não
         * renderam catálogo de TV, com os types que cada um declara
         * (ex.: ["movie", "series", "channel"]). Vazio = nada a diagnosticar.
         * Não some com o [addonError]: quando NENHUM addon respondeu, o erro
         * continua sendo o de cima e este fica vazio.
         */
        val addonDiag: List<AddonTvDiag> = emptyList(),
        /** Canal de addon resolvendo o stream (/stream/tv/{id}.json). */
        val addonResolvingId: String? = null,
        /** Falha ao resolver o stream do canal de addon. */
        val addonResolveError: String? = null,
        /** Nome dos addons com catálogo de TV (id do manifest → nome), p/ os chips de fonte. */
        val addonNames: Map<String, String> = emptyMap(),
        /** Addons com catálogo de TV + visibilidade, p/ o seletor da aba (Lote 2, item 2). */
        val tvAddons: List<TvAddonOption> = emptyList(),
    )

    /** Um addon com catálogo de TV no seletor da aba Ao vivo (Lote 2, item 2). */
    data class TvAddonOption(val id: String, val name: String, val visible: Boolean, val channelCount: Int)

    /**
     * Canais de TV dos addons ligados (Lote 15, Bloco 2, v1.25.0). Fora do
     * repo: sem EPG, sem catch-up, sem gravação — só o stream, resolvido no
     * toque. O repo continua sendo a única fonte de M3U/Xtream.
     */
    private data class AddonTvData(
        val channels: List<LiveChannel> = emptyList(),
        /** Catálogos de TV carregados (id/nome do addon), p/ o seletor (Lote 2, item 2). */
        val catalogs: List<AddonTvCatalog> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val diag: List<AddonTvDiag> = emptyList(),
        val resolvingId: String? = null,
        val resolveError: String? = null,
    )

    private val addonTv = MutableStateFlow(AddonTvData())

    private val filter = MutableStateFlow(ALL)
    private val query = MutableStateFlow("")
    private val clock = MutableStateFlow(System.currentTimeMillis())

    // combine de 6 flows SÓ compila na forma vararg (build #235): os valores
    // vêm do array, na ordem, com cast (mesmo padrão do 2º ViewModel deste arquivo).
    val view: StateFlow<View> = combine(repo.state, filter, query, clock, addonTv, prefs.liveVisibleAddonIdsFlow) { arr ->
        val st = arr[0] as LiveTvRepository.State
        val f = arr[1] as String
        val q = arr[2] as String
        val now = arr[3] as Long
        val atv = arr[4] as AddonTvData
        val visibleAddonIds = arr[5] as Set<String>?
        val favs = st.favorites
        // Lote 12 (v1.22.0): canais de exibição — ocultos fora, nome/número/
        // grupo/logo próprios aplicados e na ordem do usuário. O guia já vem
        // com Assign EPG + time shift (ver repo.epgForChannel). Tudo abaixo
        // usa ESTA lista e ESTE guia, nunca a lista crua do estado.
        // Lote 15 (v1.25.0, Bloco 2): os canais de TV dos addons entram no
        // FIM da lista, como grupo/fonte ao lado de M3U e Xtream (mesmos
        // filtros, busca, favoritos e cartões do hub). Sem EPG, o guia deles
        // vem vazio (repo.epgForChannel devolve vazio p/ id desconhecido).
        // Lote 2 (v1.47.0, item 2): addons ocultos no seletor nem entram na
        // lista (null = todos visíveis); o id do addon é o sourceId sem o
        // prefixo "addon-tv:".
        val visibleAddonChannels = if (visibleAddonIds == null) atv.channels
            else atv.channels.filter { it.sourceId.removePrefix(AddonTvCatalogs.PREFIX) in visibleAddonIds }
        val display = repo.displayChannels(st.channels) + visibleAddonChannels
        val epgById = display.associate { it.id to repo.epgForChannel(it.id) }
        val byId = display.associateBy { it.id }
        val clean = prefs.liveCleanGroupNames
        // OwnTV item 22 (lote v1.54.0) — categorias personalizadas: nome
        // custom (mapa original → exibido), grupos ocultos (fora dos cartões
        // e da grade de grupos — os CANAIS seguem na lista "Todos" e na
        // busca: ocultar categoria não é ocultar canal) e a ordem manual
        // (tela Personalizar). Tudo por perfil.
        val customNames = prefs.liveGroupCustomNames
        val hiddenGroups = prefs.liveHiddenGroups.toSet()
        fun nomesExibidos(c: LiveChannel): List<String> =
            groupNames(c, clean).map { BulkRename.nomeExibido(it, customNames) }.distinct()
        val base = when {
            f == FAV -> display.filter { it.id in favs }
            f == RECENT -> st.recents.mapNotNull { byId[it] }
            f.startsWith("g:") -> f.removePrefix("g:").let { g -> display.filter { g in nomesExibidos(it) } }
            else -> display
        }
        val needle = q.trim().lowercase()
        // Lote 2 (v1.47.0, item 7): a busca casa também o título de qualquer
        // programa do guia do canal (mesmo filtro do guia, LiveGuideScreen)
        // — "A Feiticeira" acha o canal que está passando A Feiticeira.
        val list = if (needle.isEmpty()) base else base.filter {
            it.name.lowercase().contains(needle) || it.group.lowercase().contains(needle) ||
                (epgById[it.id].orEmpty()).any { p -> p.title.lowercase().contains(needle) }
        }
        // Grupos na ordem em que aparecem na lista, com a contagem (uma passada só).
        // OwnTV item 22: nome custom, ocultos fora e a ordem manual da tela
        // Personalizar (quem não está na ordem gravada segue a natural).
        val counts = LinkedHashMap<String, Int>()
        // OwnTV item 22 (correção do review): a ordem manual (liveGroupOrder)
        // guarda nomes ORIGINAIS (o ▲▼ da Personalizar grava o `name` da linha),
        // então ordena pelos originais e SÓ DEPOIS mapeia p/ o exibido — grupo
        // renomeado (ou com limpeza de prefixo) casa na ordem igual, e as duas
        // telas (Personalizar e aba) concordam.
        val exibidoDe = LinkedHashMap<String, String>() // original -> exibido
        display.forEach { c ->
            groupNames(c, clean).forEach { orig ->
                val g = BulkRename.nomeExibido(orig, customNames)
                counts[g] = (counts[g] ?: 0) + 1
                if (orig !in exibidoDe) exibidoDe[orig] = g
            }
        }
        val groups = BulkRename.ordenarGrupos(exibidoDe.keys.toList(), prefs.liveGroupOrder)
            // Ocultar guarda o ORIGINAL (a Personalizar usa o nome original).
            .filter { it !in hiddenGroups }
            .map { exibidoDe[it] ?: it }
            .distinct()
            .map { g -> g to (counts[g] ?: 0) }
        // Lote 9 (v1.19.0): canais por grupo p/ os cartões do hub — a lista
        // inteira, sem o filtro nem a busca (o hub só aparece sem filtro e
        // sem busca; com filtro/busca a tela segue com a grade plana).
        val allRows = display.map { c ->
            val (n, nx) = nowNext(epgById[c.id], now)
            LiveRow(c, n, nx, c.id in favs)
        }
        // (correção do review): na ORDEM de `groups` — a lista já ordenada pela
        // ordem manual e sem os ocultos. O hub (LiveGroupCards) só ordena
        // favoritos primeiro (estável), então a ordem manual chega aos cartões
        // do hub, aos chips de filtro e à grade BestCine. Grupo oculto não é
        // chave aqui, então os canais dele não entram.
        val groupedRows = LinkedHashMap<String, MutableList<LiveRow>>()
        groups.forEach { (g, _) -> groupedRows[g] = mutableListOf() }
        allRows.forEach { row ->
            nomesExibidos(row.channel).forEach { g ->
                groupedRows[g]?.add(row)
            }
        }
        View(
            // Lote 15 (v1.25.0, Bloco 2): addon de TV conta como fonte — com
            // canais de addon e sem M3U/Xtream, a aba mostra os canais em vez
            // do estado vazio; carregando, mostra "Carregando canais…".
            hasSources = st.hasSources || atv.channels.isNotEmpty() || atv.loading,
            rows = list.map { c ->
                val (n, nx) = nowNext(epgById[c.id], now)
                LiveRow(c, n, nx, c.id in favs)
            },
            groups = groups,
            groupedRows = groupedRows,
            favoriteCount = display.count { it.id in favs },
            recentCount = st.recents.count { it in byId },
            total = display.size,
            filter = f, query = q, loading = st.loading, epgLoading = st.epgLoading, error = st.error, now = now,
            epg = epgById,
            epgUpdatedAt = repo.lastEpgAtMs(),
            guideDaysAhead = prefs.liveGuideDaysAhead,
            guideHoursBack = prefs.liveGuideHoursBack,
            showLogos = prefs.liveShowLogos,
            showNames = prefs.liveShowNames,
            showNumbers = prefs.liveShowNumbers,
            cleanGroupNames = clean,
            addonLoading = atv.loading,
            addonError = atv.error,
            addonDiag = atv.diag,
            addonResolvingId = atv.resolvingId,
            addonResolveError = atv.resolveError,
            addonNames = atv.catalogs.associate { it.addonId to it.addonName },
            tvAddons = atv.catalogs.map { c ->
                TvAddonOption(
                    id = c.addonId,
                    name = c.addonName,
                    visible = visibleAddonIds == null || c.addonId in visibleAddonIds,
                    channelCount = visibleAddonChannels.count { it.sourceId.removePrefix(AddonTvCatalogs.PREFIX) == c.addonId },
                )
            },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), View())

    init {
        viewModelScope.launch { repo.refreshIfStale() }
        loadAddonTv()
        // O "agora" do guia anda sozinho.
        viewModelScope.launch { while (true) { delay(30_000); clock.value = System.currentTimeMillis() } }
    }

    fun reload() {
        viewModelScope.launch { repo.refresh(true) }
        loadAddonTv()
    }

    /**
     * Liga/desliga um addon de TV na aba (Lote 2, item 2, v1.47.0). A pref
     * guarda null = todos visíveis; desligar o 1º materializa o conjunto
     * (todos menos ele) e, quando todos voltam, a pref volta p/ null.
     */
    fun setTvAddonVisible(addonId: String, visible: Boolean) {
        val all = addonTv.value.catalogs.map { it.addonId }.toSet()
        if (all.isEmpty() || addonId !in all) return
        val current = prefs.liveVisibleAddonIds ?: all
        val next = if (visible) current + addonId else current - addonId
        prefs.liveVisibleAddonIds = if (next == all) null else next
    }

    /** Todos os addons de TV de volta (limpa o filtro). */
    fun showAllTvAddons() {
        prefs.liveVisibleAddonIds = null
    }

    /**
     * Lê os catálogos de TV dos addons ligados e a 1ª página de cada um
     * (Lote 15, Bloco 2, v1.25.0). Sem addon ligado, não faz nada e a aba
     * fica exatamente como hoje. O erro só aparece quando NENHUM addon
     * respondeu; catálogo vazio ou sem catálogo de TV é silêncio, não erro.
     */
    private fun loadAddonTv() {
        if (addonTv.value.loading) return
        if (prefs.addons.value.none { it.enabled }) {
            // Sem addon ligado não há catálogo de TV — a aba some se não
            // houver M3U/Xtream (o cache não fica mentindo) e o guia
            // derivado dos metas também não vale mais.
            repo.setAddonTvAvailable(false)
            repo.setAddonEpg(emptyMap())
            return
        }
        addonTv.update { it.copy(loading = true, error = null, diag = emptyList()) }
        viewModelScope.launch {
            val result = tvCatalogs.loadCatalogs()
            val now = System.currentTimeMillis()
            val perCatalog = coroutineScope {
                result.catalogs.map { catalog ->
                    async {
                        // Lote 20 (v1.30.0): 2ª página do catálogo (skip=100 —
                        // o Stremio devolve 100 por página). As duas páginas
                        // em paralelo; dedup por id (addon que ignora o skip
                        // repetiria a 1ª página) e o teto por catálogo vale
                        // p/ o total.
                        val metas = coroutineScope {
                            val first = async { tvCatalogs.loadChannels(catalog, 0).orEmpty() }
                            val second = async { tvCatalogs.loadChannels(catalog, 100).orEmpty() }
                            (first.await() + second.await()).distinctBy { it.id }
                        }
                        val channels = ArrayList<LiveChannel>(metas.size)
                        val epg = LinkedHashMap<String, List<LiveProgram>>()
                        // Lote v1.47.3 — EPG por meta de addon: só o que o meta
                        // trouxer de REAL (videos[] com startTime/endTime ou
                        // linhas "HH:MM - Título" da descrição); sem guia no
                        // meta o canal continua "Sem guia".
                        for (meta in metas.take(MAX_ADDON_TV_CHANNELS_PER_CATALOG)) {
                            if (meta.id.isBlank() || meta.name.isBlank()) continue
                            val ch = AddonTvChannel(
                                catalog, meta.id, meta.name,
                                meta.poster.ifBlank { meta.background },
                            ).toLiveChannel()
                            channels += ch
                            val programs = runCatching { epgFromMeta(meta, now) }.getOrNull().orEmpty()
                            if (programs.isNotEmpty()) epg[ch.id] = programs
                        }
                        channels to epg
                    }
                }.awaitAll()
            }
            val channels = perCatalog.flatMap { it.first }.distinctBy { it.id }
            val addonEpg = LinkedHashMap<String, List<LiveProgram>>()
            perCatalog.forEach { addonEpg.putAll(it.second) }
            // Antes do update do addonTv: o combine reage a ele e lê o guia já preenchido.
            repo.setAddonEpg(addonEpg)
            addonTv.update {
                it.copy(
                    channels = channels,
                    catalogs = result.catalogs,
                    loading = false,
                    error = if (result.catalogs.isEmpty() && !result.anyResponded)
                        "Não deu para ler os addons — os canais de TV deles não apareceram. Confira a conexão e toque em Atualizar."
                    else null,
                    diag = result.diagnostics,
                )
            }
            // Follow-up do Bloco 2: guarda se há catálogo de TV p/ a aba
            // aparecer mesmo sem M3U/Xtream; sem resposta de nenhum addon,
            // mantém o cache (a rede pode ter falhado — uma falha
            // transitória não esconde a aba).
            if (result.anyResponded) repo.setAddonTvAvailable(result.catalogs.isNotEmpty())
        }
    }

    /**
     * Resolve o stream do canal de addon (/stream/{type}/{id}.json — o type
     * vem do id do canal, "tv" ou "channel") e, achando um
     * stream direto, registra o canal resolvido no repo (só em memória, com
     * a URL) e chama [onReady] com o id p/ tocar — o player encontra o
     * canal pelo id "addon-tv:..." (follow-up do Bloco 2). Sem stream, ou
     * se o canal saiu da lista, mostra o erro real e NÃO navega — o player
     * não teria o que tocar.
     *
     * O id é autocontido (base + catálogo + meta + type, ver [AddonTvCatalogs]).
     */
    fun playAddonChannel(channelId: String, onReady: (String) -> Unit) {
        val ref = AddonTvCatalogs.parseChannelId(channelId) ?: return
        if (addonTv.value.resolvingId != null) return
        addonTv.update { it.copy(resolvingId = channelId, resolveError = null) }
        viewModelScope.launch {
            // Lote v1.47.2 item 4: leva TODOS os streams http (o 1º toca; os
            // outros viram alternativa quando ele dá erro) e os proxyHeaders do
            // addon (Referer/User-Agent que o host exige — o Nuvio aplica e o
            // AOTV não, por isso o live por addon dava erro de fonte).
            val streams = tvCatalogs.resolveStreams(ref.base, ref.metaId, ref.type)
            val channel = addonTv.value.channels.firstOrNull { it.id == channelId }
            if (streams.isNotEmpty() && channel != null) {
                val first = streams.first()
                repo.registerAddonChannel(
                    channel.copy(
                        url = first.url,
                        headers = channel.headers + first.proxyHeaders,
                        altUrls = streams.drop(1).map { it.url },
                        altHeaders = streams.drop(1).map { channel.headers + it.proxyHeaders },
                    ),
                )
                addonTv.update { it.copy(resolvingId = null) }
                onReady(channelId)
            } else {
                addonTv.update {
                    it.copy(
                        resolvingId = null,
                        resolveError = "Esse canal não trouxe um stream para tocar agora. Tente de novo mais tarde.",
                    )
                }
            }
        }
    }
    /**
     * FIDALGO (lote v1.54.0): o canal é de Portal Stalker? O `cmd` cru do
     * portal não toca — o toque resolve o link direto antes de abrir o player
     * (mesma ideia do canal de addon, [playAddonChannel]).
     */
    fun isStalkerChannel(channel: LiveChannel): Boolean =
        repo.state.value.sources.firstOrNull { it.id == channel.sourceId }?.type == LiveSourceType.STALKER

    /**
     * Resolve o link direto do canal Stalker (handshake → create_link, no
     * repo — o canal resolvido fica só em memória) e chama [onReady] com o
     * id p/ o player achar. Falhou: chama [onError] com o motivo real e NÃO
     * navega — o player não teria o que tocar.
     */
    fun playStalkerChannel(channelId: String, onReady: (String) -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            val channel = repo.channel(channelId)
            if (channel == null) { onError("Canal não encontrado na lista"); return@launch }
            val r = repo.resolveStalkerChannel(channel)
            r.fold(
                onSuccess = { onReady(channelId) },
                onFailure = { e -> onError(e.message ?: "Não deu para abrir o canal no portal") },
            )
        }
    }

    /** Guia instantâneo (Lote 12, v1.22.0): atualiza o EPG em 2º plano quando passou o intervalo — a grade já abriu com o salvo. */
    fun refreshEpgIfStale() { viewModelScope.launch { repo.refreshEpgIfStale() } }
    fun setFilter(f: String) { filter.value = f }
    fun setQuery(q: String) { query.value = q }
    fun toggleFavorite(id: String) = repo.toggleFavorite(id)

    companion object {
        const val ALL = "all"
        const val FAV = "fav"
        const val RECENT = "recent"
        const val NO_GROUP = "Sem grupo"
        /** Teto de segurança por catálogo de TV de addon (a 1ª página já vem limitada pelo addon). */
        const val MAX_ADDON_TV_CHANNELS_PER_CATALOG = 200

        /** Categorias do canal. Listas como a do iptv-org juntam várias com ";" no mesmo grupo. */
        fun groupsOf(c: LiveChannel): List<String> =
            c.group.split(';').map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf(NO_GROUP) }

        /** Grupo para mostrar ("Filmes · Música"). */
        fun groupLabel(c: LiveChannel): String = c.group.split(';').map { it.trim() }.filter { it.isNotBlank() }.joinToString(" · ")

        /** Tira prefixo de país tipo "BR | " do nome do grupo, SÓ p/ exibir (os dados não mudam). */
        fun cleanGroupName(name: String): String {
            val t = name.trim()
            val m = Regex("^[A-Za-z]{2,3}\\s*[|:\\-]\\s*").find(t) ?: return t
            return t.substring(m.value.length).trim().ifBlank { t }
        }

        /** Nomes de grupo p/ exibir (com a limpeza de prefixo quando ligada). */
        fun groupNames(c: LiveChannel, clean: Boolean): List<String> =
            groupsOf(c).map { if (clean) cleanGroupName(it) else it }

        fun nowNext(list: List<LiveProgram>?, now: Long): Pair<LiveProgram?, LiveProgram?> {
            if (list.isNullOrEmpty()) return null to null
            val i = list.indexOfFirst { it.isNow(now) }
            return if (i < 0) null to list.firstOrNull { it.start > now } else list[i] to list.getOrNull(i + 1)
        }
    }
}

/**
 * Só diz se a aba "Ao vivo" aparece na barra. Barato, a navegação observa o tempo todo.
 *
 * Lote 15 (v1.25.0, Bloco 2 follow-up): a aba aparece também p/ quem só tem
 * addons de TV (sem M3U/Xtream) — o [LiveTvRepository.hasAddonTv] guarda se
 * algum addon ligado tem catálogo de TV. A checagem roda aqui porque a aba
 * precisa existir ANTES de abrir a tela Ao vivo (o LiveTvViewModel, que lê
 * os catálogos, só nasce com a tela): quando não há fonte M3U/Xtream e a
 * lista de addons ligados mudou desde a última checagem, lê os manifests
 * (só eles — sem pedir as páginas de canais) e guarda o resultado no repo.
 * Sem resposta de nenhum addon, o cache fica como está e a checagem tenta
 * de novo no próximo cold start; nesta sessão, uma vez por assinatura.
 */
@HiltViewModel
class LiveBarViewModel @Inject constructor(
    private val repo: LiveTvRepository,
    prefs: com.aotv.app.data.local.PlatformPrefs,
    private val tvCatalogs: AddonTvCatalogLoader,
) : ViewModel() {
    // Lista de IPTV pode ter canal adulto, então o perfil infantil não vê a aba.
    private val kids = prefs.isKids
    val show: StateFlow<Boolean> = repo.state.map { !kids && (it.hasSources || it.hasAddonTv) && it.showInBar }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.state.value.let { !kids && (it.hasSources || it.hasAddonTv) && it.showInBar })

    /** Assinatura dos addons ligados já conferida nesta sessão (não repete a rede). */
    private var attemptedSig: String? = null

    init {
        viewModelScope.launch {
            combine(repo.state, prefs.addons) { st, _ -> st }.collect { st ->
                if (st.sources.isNotEmpty()) return@collect
                val sig = repo.addonTvSig()
                if (sig == repo.addonTvCheckedSig() || sig == attemptedSig) return@collect
                attemptedSig = sig
                if (sig.isBlank()) {
                    repo.setAddonTvAvailable(false)
                    return@collect
                }
                val result = runCatching { tvCatalogs.loadCatalogs() }.getOrNull() ?: return@collect
                if (result.anyResponded) repo.setAddonTvAvailable(result.catalogs.isNotEmpty())
            }
        }
    }
}

@HiltViewModel
class LivePlayerViewModel @Inject constructor(
    private val repo: LiveTvRepository,
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
    private val library: com.aotv.app.data.repository.LibraryRepository,
) : ViewModel() {
    // Lote 12 (v1.22.0): o player vê os canais de exibição (ocultos fora,
    // nome/logo próprios aplicados) — a lista lateral e o próximo/anterior
    // respeitam o gerenciar canais. O estado cru do repo não é exposto.
    // Lote 15 (v1.25.0, Bloco 2 follow-up): os canais de addon resolvidos
    // entram DEPOIS (mesmo padrão do LiveTvViewModel: display + addon) —
    // o player encontra o canal "addon-tv:..." pelo id e a lista lateral
    // mostra os canais de addon do mesmo grupo.
    val state: StateFlow<LiveTvRepository.State> = repo.state
        .map { st -> st.copy(channels = repo.displayChannels(st.channels)) }
        .map { st -> st.copy(channels = st.channels + repo.addonChannels()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repo.state.value.copy(channels = repo.displayChannels()))
    fun channel(id: String) = repo.channel(id)
    fun watched(id: String) = repo.markWatched(id)

    /** Guia EPG do canal (v1.45.0, item 3): atualiza o EPG quando o programa atual terminou — o guia pede 1x por canal. */
    fun refreshEpgIfStale() { viewModelScope.launch { repo.refreshEpgIfStale() } }
    fun toggleFavorite(id: String) = repo.toggleFavorite(id)
    fun nowNext(id: String, now: Long) = repo.nowNext(id, now)

    /** URL de catch-up de um programa ([startSec]/[stopSec] em epoch segundos, como na rota). */
    fun getCatchupUrl(channel: LiveChannel, startSec: Long, stopSec: Long): String? =
        repo.catchupUrl(channel, LiveProgram(startSec * 1000, stopSec * 1000, ""))

    /** Canal reserva ligado neste perfil. */
    val backupEnabled: Boolean get() = prefs.liveBackupChannel

    /**
     * Outro canal com o MESMO nome de outra fonte (Lote 8, v1.18.0). O player
     * tenta este UMA vez quando o canal falha; se ele também falhar, mostra
     * o erro real. Nunca entra em loop.
     */
    fun backupChannel(channel: LiveChannel): LiveChannel? =
        state.value.channels.firstOrNull {
            it.id != channel.id && it.sourceId != channel.sourceId &&
                it.name.equals(channel.name, ignoreCase = true)
        }

    /**
     * Ao vivo no Continuar assistindo (Lote 8, v1.18.0): grava no MESMO
     * histórico dos filmes e séries (tipo "LIVE", tmdbId estável do canal),
     * com o programa atual no selo e os horários no addon — o toque no card
     * volta pelo embedId "live|<canal>|<inicioSec>:<fimSec>" (ver
     * MoviesNavigation). Respeita a pref e o modo privado (no privado, nada
     * é gravado).
     */
    fun recordLiveContinue(channel: LiveChannel, program: LiveProgram?) {
        // Canal de addon de TV (Bloco 2 follow-up): sem EPG não há programa
        // nem janela p/ retomar — o card do Continuar não conseguiria voltar
        // ao player (o embedId "live|<canal>|" não desmonta) — então o canal
        // nem entra no Continuar. Tocar de novo é pela aba Ao vivo.
        if (AddonTvCatalogs.isAddonTvChannelId(channel.id)) return
        if (!prefs.liveInContinue || prefs.privateMode) return
        viewModelScope.launch {
            runCatching {
                library.saveProgress(
                    tmdbId = liveTmdbId(channel.id),
                    type = LIVE_TYPE,
                    title = channel.name,
                    posterUrl = channel.logo,
                    positionMs = 0L,
                    durationMs = 0L,
                    lastEpisode = program?.title.orEmpty(),
                    lastSourceUrl = channel.id,
                    lastAddon = if (program == null) "" else "${program.start / 1000}:${program.stop / 1000}",
                )
            }
        }
    }

    /** Última faixa de áudio lembrada deste canal (idioma ou rótulo), ou null. */
    fun savedAudio(channelId: String): String? =
        if (!prefs.liveRememberAudio) null else prefs.liveAudioPicks[channelId]?.lang

    /**
     * Placar fixado na tela cheia (Lote 13, v1.23.0 — item 19): (título do
     * programa, placar) ou null. Usa o placar que já existe — extraído do
     * texto do EPG ([visibleScore]) — e SÓ aparece quando ele existe:
     * sem placar no texto, sem placar na tela, nunca inventado. Respeita
     * as prefs do perfil: `sports_live_scores` (placares ao vivo),
     * `sports_hide_scores` (esconder) e `sports_score_delay_sec`
     * (atraso anti-spoiler). Só p/ programa de esporte.
     */
    fun pinnedScore(channelId: String, now: Long): Pair<String, String>? {
        if (!prefs.sportsLiveScores) return null
        val (program, _) = repo.nowNext(channelId, now)
        val p = program ?: return null
        if (!com.aotv.app.data.sports.isSportsProgram(p)) return null
        val score = com.aotv.app.data.sports.visibleScore(
            p, now, prefs.sportsHideScores, prefs.sportsScoreDelaySec,
        ) ?: return null
        return p.title to score
    }

    /** Guarda a faixa de áudio escolhida neste canal (só quando a pref está ligada). */
    fun saveAudio(channelId: String, lang: String) {
        if (!prefs.liveRememberAudio || lang.isBlank()) return
        prefs.liveAudioPicks = prefs.liveAudioPicks +
            (channelId to com.aotv.app.data.local.LiveAudioPick(lang, System.currentTimeMillis()))
    }

    companion object {
        /** Tipo do histórico p/ canais ao vivo (não é MOVIE nem SERIES). */
        const val LIVE_TYPE = "LIVE"

        /** tmdbId estável (positivo) de um canal, p/ a chave do histórico. */
        fun liveTmdbId(channelId: String): Int {
            val h = ("live:" + channelId).hashCode()
            return if (h == Int.MIN_VALUE) Int.MAX_VALUE else kotlin.math.abs(h)
        }

        /** "live|<canal>|<inicioSec>:<fimSec>" do card do Continuar, ou null. */
        fun parseLiveEmbed(embedId: String): Triple<String, Long, Long>? {
            val parts = embedId.split("|")
            if (parts.size != 3 || parts[0] != "live") return null
            val times = parts[2].split(":")
            if (times.size != 2) return null
            val start = times[0].toLongOrNull() ?: return null
            val stop = times[1].toLongOrNull() ?: return null
            return Triple(parts[1], start, stop)
        }
    }
}

@HiltViewModel
class LiveSourcesViewModel @Inject constructor(private val repo: LiveTvRepository) : ViewModel() {
    data class Ui(val busy: String? = null, val message: String? = null, val error: String? = null)

    val state = repo.state
    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui

    fun addM3u(name: String, url: String, epg: String) {
        if (_ui.value.busy != null) return
        if (!url.trim().startsWith("http", true)) { _ui.update { it.copy(error = "Cole o endereço da lista (http ou https)") }; return }
        _ui.update { it.copy(busy = "m3u", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.addM3u(name, url, epg).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            repo.refresh(true)
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update {
                if (n == 0) it.copy(busy = null, error = "A lista não trouxe canais. Confira o endereço.")
                else it.copy(busy = null, message = "$n canais de ${s.name}")
            }
        }
    }

    /** Importa uma lista M3U de um arquivo (SAF); o repo guarda a URI e relê no refresh. */
    fun addM3uFromFile(context: Context, uri: Uri, name: String, epg: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "m3u-file", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.addM3uFromFile(context, uri, name, epg).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            repo.refresh(true)
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update {
                if (n == 0) it.copy(busy = null, error = "A lista não trouxe canais. Confira o arquivo.")
                else it.copy(busy = null, message = "$n canais de ${s.name}")
            }
        }
    }

    /** Edita uma fonte M3U existente (o repo revalida e recarrega os canais se o endereço mudou). */
    fun updateM3u(id: String, name: String, url: String, epg: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "m3u", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.updateM3u(id, name, url, epg).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update { it.copy(busy = null, message = "$n canais de ${s.name}") }
        }
    }

    /** Edita uma conta Xtream existente (o repo revalida e recarrega os canais). */
    fun updateXtream(id: String, name: String, server: String, user: String, pass: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "xtream", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.updateXtream(id, name, server, user, pass).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update { it.copy(busy = null, message = "$n canais de ${s.name}") }
        }
    }

    fun addXtream(name: String, server: String, user: String, pass: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "xtream", error = null, message = null) }
        viewModelScope.launch {
            val r = repo.addXtream(name, server, user, pass)
            val s = r.getOrElse { e -> _ui.update { it.copy(busy = null, error = e.message) }; return@launch }
            repo.refresh(true)
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update { it.copy(busy = null, message = "$n canais de ${s.name}") }
        }
    }

    /** FIDALGO (lote v1.54.0): cadastra Portal Stalker (confere o handshake antes de salvar). */
    fun addStalker(name: String, portal: String, mac: String, serial: String, deviceId: String, deviceId2: String, signature: String, epg: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "stalker", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.addStalker(name, portal, mac, serial, deviceId, deviceId2, signature, epg).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            repo.refresh(true)
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update { it.copy(busy = null, message = "$n canais de ${s.name}") }
        }
    }

    /** FIDALGO (lote v1.54.0): edita Portal Stalker (revalida; portal novo recarrega os canais). */
    fun updateStalker(id: String, name: String, portal: String, mac: String, serial: String, deviceId: String, deviceId2: String, signature: String, epg: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "stalker", error = null, message = null) }
        viewModelScope.launch {
            val s = repo.updateStalker(id, name, portal, mac, serial, deviceId, deviceId2, signature, epg).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            val n = repo.state.value.channels.count { it.sourceId == s.id }
            _ui.update { it.copy(busy = null, message = "$n canais de ${s.name}") }
        }
    }

    /** Atualiza os dados da conta Xtream (status, vencimento, telas em uso). */
    fun refreshAccount(id: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "account", error = null, message = null) }
        viewModelScope.launch {
            val acc = repo.refreshAccount(id).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }; return@launch
            }
            val whenText = if (acc.expiresAt > 0) {
                " · vence em ${java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(acc.expiresAt))}"
            } else ""
            _ui.update { it.copy(busy = null, message = "Conta atualizada: ${acc.status}$whenText") }
        }
    }

    /** OwnTV 4 (lote v1.54.0): testa a fonte (acesso/assinatura/conexões) com veredito. */
    fun testSource(id: String) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "test", error = null, message = null) }
        viewModelScope.launch {
            val verdict = repo.testSource(id).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }
                return@launch
            }
            _ui.update { it.copy(busy = null, message = verdict) }
        }
    }

    /** OwnTV 3 (lote v1.54.0): salva os ajustes por fonte (UA/Referer/Desistir após/Catch-up). */
    fun updateTuning(id: String, userAgent: String, referer: String, tuneTimeoutSecs: Int, catchupOffsetMin: Int) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "tuning", error = null, message = null) }
        viewModelScope.launch {
            val updated = repo.updateTuning(id, userAgent, referer, tuneTimeoutSecs, catchupOffsetMin).getOrElse { e ->
                _ui.update { it.copy(busy = null, error = e.message) }
                return@launch
            }
            _ui.update { it.copy(busy = null, message = "Ajustes de ${updated.name} salvos") }
        }
    }

    fun refresh() {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = "refresh", error = null, message = null) }
        viewModelScope.launch {
            repo.refresh(true)
            _ui.update { it.copy(busy = null, message = "${repo.state.value.channels.size} canais atualizados", error = repo.state.value.error) }
        }
    }

    fun setEnabled(id: String, on: Boolean) = repo.setEnabled(id, on)
    fun remove(id: String) = repo.remove(id)
    fun setShowInBar(on: Boolean) = repo.setShowInBar(on)
    fun clearMessage() = _ui.update { it.copy(message = null, error = null) }
}

/** Gerenciar canais (Lote 12, v1.22.0): ocultar, reordenar, renomear, renumerar, grupo próprio, Assign EPG, time shift e logo. */
@HiltViewModel
class LiveChannelManagerViewModel @Inject constructor(
    private val repo: LiveTvRepository,
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
) : ViewModel() {
    val state = repo.state

    /** Todos os canais (inclusive os ocultos), na ordem efetiva de exibição. */
    fun orderedChannels(): List<LiveChannel> {
        val all = repo.state.value.channels
        val order = prefs.liveChannelOrder
        if (order.isEmpty()) return all
        val pos = order.withIndex().associate { it.value to it.index }
        return all.sortedWith(compareBy({ pos[it.id] ?: Int.MAX_VALUE }, { all.indexOf(it) }))
    }

    fun displayChannel(c: LiveChannel): LiveChannel = repo.displayChannel(c)

    /** Canais com guia, p/ o seletor de Assign EPG: (id do canal, nome, id do guia). Um id de guia aparece uma só vez. */
    fun epgChoices(): List<Triple<String, String, String>> =
        repo.state.value.channels.mapNotNull { c ->
            val epgId = repo.effectiveEpgId(c)
            if (epgId.isBlank() || repo.state.value.epg[c.id].isNullOrEmpty()) null
            else Triple(c.id, repo.displayChannel(c).name, epgId)
        }.distinctBy { it.third }

    fun toggleHidden(id: String) = prefs.toggleLiveChannelHidden(id)
    fun isHidden(id: String): Boolean = id in prefs.liveHiddenChannels

    /** Move o canal na ordem própria (delta -1 sobe, +1 desce); sem efeito no topo/fim. */
    fun move(id: String, delta: Int) {
        val cur = orderedChannels().map { it.id }
        val i = cur.indexOf(id)
        val j = (i + delta).coerceIn(0, cur.size - 1)
        if (i < 0 || i == j) return
        val next = cur.toMutableList()
        val moved = next.removeAt(i)
        next.add(j, moved)
        prefs.liveChannelOrder = next
    }

    fun setName(id: String, name: String) = prefs.setLiveChannelName(id, name)
    fun setGroup(id: String, group: String) = prefs.setLiveChannelGroup(id, group)
    fun setNumber(id: String, number: Int?) = prefs.setLiveChannelNumber(id, number)
    fun setLogo(id: String, url: String) = prefs.setLiveChannelLogo(id, url)
    // Frente 1 (item 1.4, v1.52.0 — correção da rodada 2): gravar a pref não
    // basta — o guia em memória (_state.epg) tem que reemitir p/ a grade e o
    // seletor reagirem na MESMA sessão ("Nenhum guia" some na hora; o combine
    // do LiveTvViewModel relê epgForChannel, que já respeita a sentinela).
    fun setEpgAssign(id: String, epgId: String) {
        prefs.setLiveEpgAssign(id, epgId)
        viewModelScope.launch { repo.rebuildEpgFromIndex() }
    }
    // Frente 1 (item 1.4, v1.52.0): shift em MINUTOS (passo de 30 min).
    // Mesmo rebuild: o shift é aplicado na leitura, e a leitura só refaz
    // quando o estado muda.
    fun setEpgShift(id: String, minutes: Int) {
        prefs.setLiveEpgShift(id, minutes)
        viewModelScope.launch { repo.rebuildEpgFromIndex() }
    }
    fun epgAssign(id: String): String? = prefs.liveEpgAssign[id]
    fun epgShift(id: String): Int = prefs.liveEpgShiftMinutes[id] ?: 0

    /**
     * Frente 1 (item 1.4, v1.52.0): escolhas de guia RANQUEADAS pela
     * semelhança com o canal (ou com o que foi digitado). Score 0–100: nome
     * igual depois da limpeza = 100; um nome dentro do outro = 80; Jaccard de
     * palavras no resto; NÚMEROS decidem o canal — "NPO 1" não é "NPO 2"
     * (conflito de número derruba o score). Empate: ordem do id (estável).
     * Roda FORA da Main (o chamador manda p/ Dispatchers.Default).
     */
    fun rankedEpgChoices(targetName: String, query: String): List<Triple<String, String, String>> {
        val needle = query.trim()
        val q = epgClean(if (needle.isEmpty()) targetName else needle)
        return epgChoices()
            .map { c -> c to epgScore(q, c.second, needle) }
            .filter { needle.isBlank() || it.second > 0 }
            .sortedWith(compareByDescending<Pair<Triple<String, String, String>, Int>> { it.second }.thenBy { it.first.third })
            .map { it.first }
    }

    /**
     * FIDAL 5 (lote v1.54.0): a MELHOR escolha de guia para o canal (sem
     * busca), com o score — base da sugestão aceitar/dispensar do diálogo de
     * Assign EPG ([com.aotv.app.data.live.EpgMatch] decide o limiar).
     */
    fun bestEpgChoice(targetName: String): Pair<Triple<String, String, String>, Int>? {
        val q = epgClean(targetName)
        if (q.isEmpty()) return null
        return epgChoices()
            .map { it to epgScore(q, it.second, "") }
            .maxByOrNull { it.second }
    }

    fun isEpgSuggestionDismissed(channelId: String, epgId: String): Boolean =
        com.aotv.app.data.live.EpgMatch.dismissKey(channelId, epgId) in prefs.liveEpgSuggestDismissed

    fun dismissEpgSuggestion(channelId: String, epgId: String) {
        prefs.liveEpgSuggestDismissed =
            prefs.liveEpgSuggestDismissed + com.aotv.app.data.live.EpgMatch.dismissKey(channelId, epgId)
    }

    private fun epgScore(qClean: String, choiceName: String, needle: String): Int {
        val c = epgClean(choiceName)
        if (qClean.isEmpty() || c.isEmpty()) return 0
        var score = when {
            qClean == c -> 100
            qClean.contains(c) || c.contains(qClean) -> 80
            else -> (jaccardWords(qClean, c) * 60).toInt()
        }
        // "NPO 1" não é "NPO 2": números dos dois lados sem interseção derrubam.
        val qn = Regex("\\d+").findAll(if (needle.isBlank()) qClean else needle).map { it.value }.toSet()
        val cn = Regex("\\d+").findAll(choiceName).map { it.value }.toSet()
        if (qn.isNotEmpty() && cn.isNotEmpty() && qn.intersect(cn).isEmpty()) score = minOf(score, 15)
        return score
    }

    private fun epgClean(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\b(fhd|uhd|hd|sd|4k|hevc|h265|1080p?|720p?|480p?)\\b"), " ")
            .replace(Regex("[^a-z0-9 ]"), " ").trim()

    private fun jaccardWords(a: String, b: String): Float {
        val wa = a.split(' ').filter { it.isNotBlank() }.toSet()
        val wb = b.split(' ').filter { it.isNotBlank() }.toSet()
        if (wa.isEmpty() || wb.isEmpty()) return 0f
        return wa.intersect(wb).size.toFloat() / wa.union(wb).size
    }
}

/** On Demand Xtream (Lote 9, v1.19.0): filmes e séries da conta já configurada. */
@HiltViewModel
class OnDemandViewModel @Inject constructor(
    private val repo: LiveTvRepository,
) : ViewModel() {

    /** Detalhe aberto (filme ou série); [loading] enquanto o detalhe carrega. */
    data class Detail(val movie: VodItem? = null, val series: VodSeriesDetail? = null, val loading: Boolean = false)

    private data class Data(
        val vodCats: List<VodCategory> = emptyList(),
        val vodItems: List<VodItem> = emptyList(),
        val seriesCats: List<VodCategory> = emptyList(),
        val seriesItems: List<VodItem> = emptyList(),
        val loaded: Set<String> = emptySet(),
        val loading: Boolean = false,
        val error: String? = null,
    )

    data class View(
        val hasXtream: Boolean = false,
        val sourceName: String = "",
        val tab: String = MOVIES,
        /** Categorias com item, na ordem da API. */
        val categories: List<VodCategory> = emptyList(),
        /** Contagem por id de categoria. */
        val categoryCounts: Map<String, Int> = emptyMap(),
        /** Id da categoria filtrada; "" = todas. */
        val category: String = "",
        val items: List<VodItem> = emptyList(),
        /** Itens da aba, sem filtro nem busca (p/ o estado vazio honesto). */
        val total: Int = 0,
        val query: String = "",
        val loading: Boolean = false,
        val error: String? = null,
        val detail: Detail = Detail(),
    )

    private val tab = MutableStateFlow(MOVIES)
    private val category = MutableStateFlow("")
    private val query = MutableStateFlow("")
    private val detail = MutableStateFlow(Detail())
    private val data = MutableStateFlow(Data())

    /** Deep link da Início (acréscimo v1.26.0): (aba, id) a abrir quando a lista chegar. */
    private var pendingOpen: Pair<String, String>? = null

    // combine de 6 flows SÓ compila na forma vararg (build #235): os valores
    // vêm do array, na ordem, com cast.
    val view: StateFlow<View> = combine(repo.state, tab, category, query, detail, data) { arr ->
        val st = arr[0] as LiveTvRepository.State
        val t = arr[1] as String
        val cat = arr[2] as String
        val q = arr[3] as String
        val det = arr[4] as Detail
        val d = arr[5] as Data
        val source = st.sources.firstOrNull { it.enabled && it.type == LiveSourceType.XTREAM }
        val cats = if (t == SERIES) d.seriesCats else d.vodCats
        val all = if (t == SERIES) d.seriesItems else d.vodItems
        val counts = LinkedHashMap<String, Int>()
        all.forEach { counts[it.categoryId] = (counts[it.categoryId] ?: 0) + 1 }
        val needle = q.trim().lowercase()
        val list = all.filter {
            (cat.isBlank() || it.categoryId == cat) &&
                (needle.isEmpty() || it.title.lowercase().contains(needle))
        }
        View(
            hasXtream = source != null,
            sourceName = source?.name.orEmpty(),
            tab = t,
            categories = cats.filter { (counts[it.id] ?: 0) > 0 },
            categoryCounts = counts,
            category = cat,
            items = list,
            total = all.size,
            query = q,
            loading = d.loading,
            error = d.error,
            detail = det,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), View())

    init { load() }

    fun setTab(t: String) {
        if (tab.value == t) return
        tab.value = t
        category.value = ""
        load()
    }

    fun setCategory(c: String) { category.value = c }
    fun setQuery(q: String) { query.value = q }
    fun refresh() { load(force = true) }

    private fun load(force: Boolean = false) {
        val source = repo.xtreamSources().firstOrNull() ?: return
        val t = tab.value
        if (!force && t in data.value.loaded) return
        data.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val res = repo.fetchOnDemand(source, t == SERIES)
            if (res == null) {
                pendingOpen = null
                data.update {
                    it.copy(
                        loading = false,
                        error = "Não deu para carregar o On Demand de ${source.name}. Confira a conexão e tente de novo.",
                    )
                }
                return@launch
            }
            val (cats, items) = res
            data.update {
                val next = it.copy(loading = false, error = null, loaded = it.loaded + t)
                if (t == SERIES) next.copy(seriesCats = cats, seriesItems = items)
                else next.copy(vodCats = cats, vodItems = items)
            }
            openPending()
        }
    }

    /** Abre o detalhe do filme (enriquece com get_vod_info se a lista veio rala). */
    fun openMovie(item: VodItem) {
        detail.value = Detail(movie = item, loading = true)
        viewModelScope.launch {
            val source = repo.xtreamSources().firstOrNull()
            val full = if (source == null) item else repo.fetchVodInfo(source, item)
            if (detail.value.movie?.id == item.id) detail.value = Detail(movie = full)
        }
    }

    /** Abre o detalhe da série (get_series_info: info + episódios por temporada). */
    fun openSeries(item: VodItem) {
        detail.value = Detail(loading = true)
        viewModelScope.launch {
            val source = repo.xtreamSources().firstOrNull()
            val det = source?.let { repo.fetchSeriesDetail(it, item.id) }
            if (detail.value.loading) detail.value = Detail(series = det ?: VodSeriesDetail(item))
        }
    }

    fun closeDetail() { detail.value = Detail() }

    /**
     * Abre o detalhe que chegou pendente (deep link da Início): consome 1x.
     * Item fora da lista some em silêncio — abre só a aba, sem inventar detalhe.
     */
    private fun openPending() {
        val (t, id) = pendingOpen ?: return
        pendingOpen = null
        val all = if (t == SERIES) data.value.seriesItems else data.value.vodItems
        val item = all.firstOrNull { it.id == id } ?: return
        if (t == SERIES) openSeries(item) else openMovie(item)
    }

    /**
     * Deep link da Início (acréscimo v1.26.0): abre o On Demand na aba do
     * item e o detalhe dele quando a lista chegar (ou na hora, se já
     * carregada). Chamada 1x por entrada na tela; repetir não reabre.
     */
    fun openById(tab: String, itemId: String) {
        if (itemId.isBlank() || pendingOpen != null) return
        val t = if (tab == SERIES) SERIES else MOVIES
        pendingOpen = t to itemId
        if (t != this.tab.value) {
            setTab(t)
            if (t in data.value.loaded) openPending()
        } else if (t in data.value.loaded) openPending() else load()
    }

    /** URL do filme no padrão Xtream (mesmo do ao vivo, com container_extension). */
    fun streamUrl(item: VodItem): String? =
        repo.xtreamSources().firstOrNull()?.let { repo.vodStreamUrl(it, item) }

    /** URL do episódio no padrão Xtream (/series/...). */
    fun episodeUrl(episode: VodEpisode): String? =
        repo.xtreamSources().firstOrNull()?.let { repo.episodeStreamUrl(it, episode) }

    companion object {
        const val MOVIES = "movies"
        const val SERIES = "series"
    }
}
