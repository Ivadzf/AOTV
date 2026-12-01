package com.aotv.app.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.aotv.app.data.live.LiveChannel
import com.aotv.app.data.live.LiveTvRepository
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.sports.ChannelFix
import com.aotv.app.data.sports.EspnSportsApi
import com.aotv.app.data.sports.EspnSportsRepository
import com.aotv.app.data.sports.FormResult
import com.aotv.app.data.sports.GameDetail
import com.aotv.app.data.sports.GameStatus
import com.aotv.app.data.sports.LeagueGame
import com.aotv.app.data.sports.LeagueTable
import com.aotv.app.data.sports.SPORTS_LEAGUES
import com.aotv.app.data.sports.SportsLeague
import com.aotv.app.data.sports.TableZone
import com.aotv.app.data.sports.TheSportsDb
import com.aotv.app.data.sports.fixScopeLabel
import com.aotv.app.data.sports.leagueChannels
import com.aotv.app.data.sports.networkPriority
import com.aotv.app.data.sports.normalizeSportsName
import com.aotv.app.data.sports.resolveFixedChannel
import com.aotv.app.ui.theme.Accent
import com.aotv.app.ui.theme.Background
import com.aotv.app.ui.theme.BackgroundCard2
import com.aotv.app.ui.theme.TextPrimary
import com.aotv.app.ui.theme.TextSecondary
import com.aotv.app.ui.theme.TextTertiary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import com.aotv.app.data.sports.FixScope
import com.aotv.app.ui.theme.BackgroundCard
import com.aotv.app.ui.theme.Border

/** "dd/MM HH:mm" no fuso do aparelho. */
private fun sportsDateTime(ms: Long): String =
    java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date(ms))

/**
 * Frente 2 (item 2.3, v1.52.0): um canal candidato a passar o jogo na folha
 * do jogo. [confirmed] = o EPG do canal no horário da partida menciona os 2
 * times (dado do guia do usuário — nunca chute); senão é "provável" (o nome
 * do canal casa com uma emissora declarada da partida ou da liga).
 */
data class GameChannelCandidate(
    val channel: LiveChannel,
    val confirmed: Boolean,
    /** O canal é o último usado num jogo desta liga/rede (memória, item 2.4). */
    val fromMemory: Boolean = false,
)

/** "HH:mm" no fuso do aparelho. */
private fun sportsHhmm(ms: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date(ms))

/** "HH:mm" da hora da atualização da tabela. */
private fun sportsUpdatedAt(ms: Long): String = if (ms <= 0L) "" else sportsHhmm(ms)

/**
 * Cor de um time a partir do nome (Lote 2, item 8): a ESPN não traz cor do
 * time, então o matiz vem do hash do nome — estável por time, só p/ o
 * gradiente dos cards de jogo (nunca p/ dado).
 */
internal fun teamColorFor(name: String): Color {
    val hue = ((name.hashCode() % 360) + 360) % 360
    return Color.hsl(hue.toFloat(), 0.55f, 0.45f)
}

// ── ViewModels ─────────────────────────────────────────────────────────────

/**
 * Tabelas de ligas (Lote 13, v1.23.0). Estado único (sem `combine` de
 * vários flows): a tabela e os jogos vêm do repositório ESPN, os canais
 * do LiveTvRepository e os fixes das prefs do perfil.
 */
@HiltViewModel
class SportsTablesViewModel @Inject constructor(
    private val repo: EspnSportsRepository,
    private val liveRepo: LiveTvRepository,
    private val prefs: PlatformPrefs,
) : ViewModel() {
    data class Ui(
        val league: SportsLeague = SPORTS_LEAGUES[0],
        val table: LeagueTable? = null,
        val tableLoading: Boolean = false,
        val tableError: String? = null,
        val games: List<LeagueGame> = emptyList(),
        val gamesLoading: Boolean = false,
        val channels: List<LiveChannel> = emptyList(),
        val fixes: Map<String, ChannelFix> = emptyMap(),
        /** A liga aberta está seguida (Lote 2, item 8, v1.47.0). */
        val followed: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            liveRepo.state.collect { st ->
                _ui.update { it.copy(channels = liveRepo.displayChannels(st.channels)) }
            }
        }
        load()
    }

    fun selectLeague(league: SportsLeague) {
        if (league.id == _ui.value.league.id) return
        _ui.update { it.copy(league = league, table = null, games = emptyList()) }
        load()
    }

    fun refresh() = load()

    private fun load() {
        val league = _ui.value.league
        viewModelScope.launch {
            _ui.update { it.copy(tableLoading = true, tableError = null, gamesLoading = true) }
            val table = repo.leagueTable(league)
            val games = repo.gamesOn(league, System.currentTimeMillis())
            _ui.update {
                it.copy(
                    table = table, tableLoading = false,
                    tableError = if (table == null) "Sem dados da tabela agora — a ESPN não respondeu ou a temporada ainda não começou." else null,
                    games = games, gamesLoading = false,
                    fixes = prefs.sportsChannelFixes,
                    followed = league.id in prefs.sportsFollowedLeagues,
                )
            }
        }
    }

    /** Seguir/deixar de seguir a liga aberta (Lote 2, item 8). */
    fun toggleFollowLeague() {
        prefs.toggleSportsFollowedLeague(_ui.value.league.id)
        _ui.update { it.copy(followed = _ui.value.league.id in prefs.sportsFollowedLeagues) }
    }

    /** Abre a página já na liga pedida (Lote 2, item 8: "Ver tabela completa" da aba). */
    fun selectLeagueById(leagueId: String) {
        val league = SPORTS_LEAGUES.firstOrNull { it.id == leagueId } ?: return
        selectLeague(league)
    }

    fun saveFix(fix: ChannelFix) {
        prefs.setChannelFix(fix)
        _ui.update { it.copy(fixes = prefs.sportsChannelFixes) }
    }

    fun removeFix(mapKey: String) {
        prefs.removeChannelFix(mapKey)
        _ui.update { it.copy(fixes = prefs.sportsChannelFixes) }
    }

    /** Canais da liga achados nas playlists do usuário (League Networks). */
    fun networkChannels(league: SportsLeague): List<LiveChannel> =
        leagueChannels(league, _ui.value.channels)

    /** Palavra da rede que casou com algum canal (p/ o escopo NETWORK do Fix Channel). */
    fun matchedNetworkKeyword(league: SportsLeague): String? {
        val channels = _ui.value.channels
        if (channels.isEmpty()) return null
        return league.networkKeywords.firstOrNull { keyword ->
            val k = normalizeSportsName(keyword)
            k.isNotBlank() && channels.any { c -> k in normalizeSportsName(c.name + " " + c.group) }
        }
    }

    /**
     * Canal p/ tocar um jogo: Fix Channel primeiro (jogo > time > rede),
     * senão o 1º canal da League Networks. null = nenhum canal achado —
     * a tela avisa, sem inventar.
     */
    fun resolveChannel(game: LeagueGame, league: SportsLeague): LiveChannel? {
        val channels = _ui.value.channels
        val network = matchedNetworkKeyword(league)
        val fix = resolveFixedChannel(
            prefs.sportsChannelFixes, game.eventId, network,
            listOf(game.homeTeam, game.awayTeam),
        )
        if (fix != null) {
            channels.firstOrNull { it.id == fix.channelId }?.let { return it }
        }
        // Frente 2 (item 2.1 — fix pós-teste): a emissora DA PARTIDA vence a lista
        // fixa da liga TAMBÉM aqui, igual no resolveChannel da aba (SportsTabViewModel).
        // Sem isto o botão principal "Assistir: …" abria a ESPN para um jogo da Serie
        // A na DAZN. Ordem da fonte de emissoras preservada.
        for (bc in game.broadcasts) {
            val k = normalizeSportsName(bc)
            if (k.isBlank()) continue
            channels.firstOrNull { c -> k in normalizeSportsName(c.name + " " + c.group) }?.let { return it }
        }
        // Lote v1.47.2 item 5: a emissora mais relevante vence (o networkKeywords
        // da liga já vem em ordem de prioridade) — não o 1º da playlist do usuário.
        return networkChannels(league).minByOrNull { networkPriority(league, it) }
    }
}

/** Página de um jogo (Lote 13, v1.23.0): detalhe ESPN + Fix Channel. */
@HiltViewModel
class SportsGameViewModel @Inject constructor(
    private val repo: EspnSportsRepository,
    private val liveRepo: LiveTvRepository,
    private val tsdb: TheSportsDb,
    private val prefs: PlatformPrefs,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val leagueId: String = savedStateHandle.get<String>("league").orEmpty()
    val eventId: String = savedStateHandle.get<String>("eventId").orEmpty()
    val league: SportsLeague? = SPORTS_LEAGUES.firstOrNull { it.id == leagueId }

    data class Ui(
        val detail: GameDetail? = null,
        val table: LeagueTable? = null,
        val loading: Boolean = false,
        val error: String? = null,
        val channels: List<LiveChannel> = emptyList(),
        val fixes: Map<String, ChannelFix> = emptyMap(),
        /**
         * Frente 2 (item 2.3, v1.52.0): candidatos de canal do jogo aberto —
         * confirmados (EPG menciona os 2 times) primeiro, depois prováveis
         * (emissoras da partida/liga), com o último usado (memória) na frente.
         */
        val candidates: List<GameChannelCandidate> = emptyList(),
        val candidatesLoading: Boolean = false,
        /** Frente 2 (item 2.2 — fix): grade de TV da TheSportsDB por evento, p/ o resolveChannel. */
        val tvListings: Map<String, List<String>> = emptyMap(),
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            liveRepo.state.collect { st ->
                _ui.update { it.copy(channels = liveRepo.displayChannels(st.channels)) }
            }
        }
        load()
    }

    fun refresh() = load()

    private fun load() {
        val league = league ?: return
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, error = null) }
            val detail = repo.gameDetail(league, eventId)
            // Lote 15 (v1.25.0, Bloco 1): a tabela da liga na página do jogo
            // (mesma fonte do Lote 13 — summary da ESPN; null fora de
            // temporada, e aí a seção some, sem inventar).
            val table = repo.leagueTable(league)
            _ui.update {
                it.copy(
                    detail = detail, table = table, loading = false,
                    error = if (detail == null) "Sem dados deste jogo agora — a ESPN não respondeu." else null,
                    fixes = prefs.sportsChannelFixes,
                )
            }
        }
    }

    fun saveFix(fix: ChannelFix) {
        prefs.setChannelFix(fix)
        _ui.update { it.copy(fixes = prefs.sportsChannelFixes) }
    }

    fun networkChannels(league: SportsLeague): List<LiveChannel> =
        leagueChannels(league, _ui.value.channels)

    fun matchedNetworkKeyword(league: SportsLeague): String? {
        val channels = _ui.value.channels
        if (channels.isEmpty()) return null
        return league.networkKeywords.firstOrNull { keyword ->
            val k = normalizeSportsName(keyword)
            k.isNotBlank() && channels.any { c -> k in normalizeSportsName(c.name + " " + c.group) }
        }
    }

    fun resolveChannel(game: LeagueGame, league: SportsLeague): LiveChannel? {
        val channels = _ui.value.channels
        val network = matchedNetworkKeyword(league)
        val fix = resolveFixedChannel(
            prefs.sportsChannelFixes, game.eventId, network,
            listOf(game.homeTeam, game.awayTeam),
        )
        if (fix != null) {
            channels.firstOrNull { it.id == fix.channelId }?.let { return it }
        }
        // Frente 2 (item 2.1 — fix pós-teste): a emissora DA PARTIDA vence a lista
        // fixa da liga TAMBÉM aqui — é este resolveChannel que alimenta o botão
        // principal "Assistir: …" da folha do jogo (:1041). Sem isto um jogo da
        // Serie A na DAZN abria a ESPN, enquanto a lista de candidatos mostrava a
        // DAZN em primeiro. Mesma ordem do SportsTabViewModel: emissora da partida
        // → grade da TheSportsDB → lista fixa da liga.
        for (bc in game.broadcasts) {
            val k = normalizeSportsName(bc)
            if (k.isBlank()) continue
            channels.firstOrNull { c -> k in normalizeSportsName(c.name + " " + c.group) }?.let { return it }
        }
        // Grade de TV da TheSportsDB da partida (item 2.2), quando a folha já
        // carregou os candidatos e achou o jogo na fonte (tvListings no estado).
        channelsMatchingNames(_ui.value.tvListings[game.eventId].orEmpty())?.let { return it }
        // Lote v1.47.2 item 5: a emissora mais relevante vence (o networkKeywords
        // da liga já vem em ordem de prioridade) — não o 1º da playlist do usuário.
        return networkChannels(league).minByOrNull { networkPriority(league, it) }
    }

    // ── Frente 2 (itens 2.3 e 2.4, v1.52.0) — candidatos de canal do jogo ──

    /** 1º canal do usuário que casa com um dos nomes (na ordem da fonte). */
    private fun channelsMatchingNames(names: List<String>): LiveChannel? {
        val channels = _ui.value.channels
        for (name in names) {
            val key = normalizeSportsName(name)
            if (key.isBlank()) continue
            channels.firstOrNull { c -> key in normalizeSportsName(c.name + " " + c.group) }
                ?.let { return it }
        }
        return null
    }

    /**
     * Todos os canais do usuário que casam com os nomes de emissora (p/ a
     * lista completa de prováveis, não só o primeiro).
     */
    private fun channelsMatchingAll(names: List<String>): List<LiveChannel> {
        val out = ArrayList<LiveChannel>()
        val keys = names.map { normalizeSportsName(it) }.filter { it.isNotBlank() }
        if (keys.isEmpty()) return out
        for (c in _ui.value.channels) {
            if (out.any { it.id == c.id }) continue
            val hay = normalizeSportsName(c.name + " " + c.group)
            if (keys.any { it in hay }) out += c
        }
        return out
    }

    /**
     * Carrega os candidatos da folha do jogo (item 2.3):
     * - CONFIRMADOS: o EPG do canal na janela da partida (±3 h) menciona os
     *   2 times normalizados — dado do guia do usuário;
     * - PROVÁVEIS: o nome casa com emissora declarada da partida (broadcasts
     *   da ESPN, item 2.1; grade de TV da TheSportsDB, item 2.2) ou com a
     *   lista de emissoras da liga;
     * - MEMÓRIA (item 2.4): o último canal usado num jogo desta liga/rede
     *   sobe para a frente da lista.
     * Ordem final: memória → confirmados → prováveis (FixChannel manual
     * continua vencendo na resolução automática — ele é escolha explícita).
     */
    fun loadGameCandidates(game: LeagueGame, league: SportsLeague) {
        viewModelScope.launch {
            _ui.update { it.copy(candidatesLoading = true) }
            val (list, tvNames) = withContext(Dispatchers.IO) { buildGameCandidates(game, league) }
            _ui.update { it.copy(candidates = list, candidatesLoading = false, tvListings = mapOf(game.eventId to tvNames)) }
        }
    }

    private suspend fun buildGameCandidates(game: LeagueGame, league: SportsLeague): Pair<List<GameChannelCandidate>, List<String>> {
        val channels = _ui.value.channels
        if (channels.isEmpty()) return emptyList<GameChannelCandidate>() to emptyList<String>()
        // Prováveis: emissoras declaradas da partida + grade de TV da fonte + liga.
        val names = ArrayList<String>()
        names += game.broadcasts
        // Grade de TV da TheSportsDB da partida (devolvida p/ o estado — o
        // resolveChannel do botão principal usa a mesma fonte dos candidatos).
        val tsdbNames = ArrayList<String>()
        // Grade de TV da TheSportsDB (item 2.2) — o cliente cacheia o dia;
        // casar o jogo com um evento da fonte por time + janela de 3 h.
        val key = prefs.sportsDbApiKey
        if (key.isNotBlank()) {
            runCatching {
                val h = normalizeSportsName(game.homeTeam)
                val a = normalizeSportsName(game.awayTeam)
                val ymd = EspnSportsApi.ymd(game.dateMs)
                val sport = tsdbSportOf(league.espnSport)
                val ev = tsdb.eventsDay(key, sport, ymd).firstOrNull { e ->
                    listOf(normalizeSportsName(e.homeTeam), normalizeSportsName(e.awayTeam)).sorted() ==
                        listOf(h, a).sorted() && kotlin.math.abs(e.dateMs - game.dateMs) <= 3L * 60 * 60 * 1000
                }
                if (ev != null) {
                    val tvs = tsdb.eventTv(key, ev.idEvent).map { it.channel }
                    tsdbNames += tvs
                    names += tvs
                }
            }
        }
        names += league.networkKeywords
        val probable = channelsMatchingAll(names)
        // Frente 2 (item 2.6, v1.52.0): eventos ao vivo de addons de esporte
        // anexados ao jogo por identidade + janela de ±2 h — candidatos
        // adicionais ("fonte de addon") na folha.
        val addonSources = liveRepo.sportsAddonChannels(game.homeTeam, game.awayTeam, game.dateMs)
        // Confirmados: EPG do canal no horário do jogo contém os 2 times.
        val from = game.dateMs - 3L * 60 * 60 * 1000
        val to = game.dateMs + 3L * 60 * 60 * 1000
        val home = normalizeSportsName(game.homeTeam)
        val away = normalizeSportsName(game.awayTeam)
        val confirmedIds = HashSet<String>()
        if (home.isNotBlank() && away.isNotBlank()) {
            for (c in channels) {
                val titles = liveRepo.epgTitlesBetween(c.id, from, to).joinToString(" ")
                if (titles.isEmpty()) continue
                val hay = normalizeSportsName(titles)
                if (home in hay && away in hay) confirmedIds += c.id
            }
        }
        // Memória (item 2.4): último canal usado nesta liga (ou na rede que casou).
        val memory = prefs.sportsChannelMemory
        val netKey = matchedNetworkKeyword(league)?.let { "net:${normalizeSportsName(it)}" }
        val memoryChannelId = memory["comp:${league.id}"]?.first
            ?: netKey?.let { memory[it]?.first }
        val out = ArrayList<GameChannelCandidate>()
        val seen = HashSet<String>()
        fun add(channel: LiveChannel, confirmed: Boolean, fromMemory: Boolean) {
            if (channel.id in seen) return
            seen += channel.id
            out += GameChannelCandidate(channel, confirmed, fromMemory)
        }
        memoryChannelId?.let { id -> channels.firstOrNull { it.id == id }?.let { add(it, it.id in confirmedIds, true) } }
        channels.filter { it.id in confirmedIds }.forEach { add(it, true, false) }
        probable.forEach { add(it, false, false) }
        addonSources.forEach { add(it, false, false) }
        return out to tsdbNames
    }

    /** Esporte da liga (ESPN) na nomenclatura da TheSportsDB. */
    private fun tsdbSportOf(espnSport: String): String = when (espnSport) {
        "football" -> "American Football"
        "basketball" -> "Basketball"
        "hockey" -> "Ice Hockey"
        "baseball" -> "Baseball"
        else -> "Soccer"
    }

    /**
     * Lembra o canal usado num jogo desta competição/rede (item 2.4) —
     * automático, sem sobrescrever o FixChannel manual (que vence na
     * resolução automática).
     */
    fun rememberGameChannel(league: SportsLeague, channel: LiveChannel) {
        prefs.rememberSportsChannel("comp:${league.id}", channel.id)
        matchedNetworkKeyword(league)?.let { kw ->
            prefs.rememberSportsChannel("net:${normalizeSportsName(kw)}", channel.id)
        }
    }
}

// ── Tela: tabelas ──────────────────────────────────────────────────────────

/**
 * Tabelas de ligas + League Networks (Lote 13, v1.23.0).
 *
 * Seções: ligas (chips), jogos de hoje (placar da ESPN), tabela (posição,
 * últimos 5, vagas, rebaixamento), canais da liga (League Networks — só
 * canais das playlists do usuário) e canais corrigidos (Fix Channel).
 * Sem dado da fonte, estado vazio honesto — nunca número inventado.
 */
@Composable
fun SportsTablesScreen(
    onBack: () -> Unit,
    onPlayChannel: (String) -> Unit,
    onOpenGame: (String, String) -> Unit,
    /** Liga p/ abrir já selecionada (Lote 2, item 8: "Ver tabela completa" da aba). */
    initialLeagueId: String = "",
    viewModel: SportsTablesViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val pad = com.aotv.app.ui.common.pagePadding()
    // Liga pedida pela navegação (1x por abertura).
    LaunchedEffect(initialLeagueId) {
        if (initialLeagueId.isNotBlank()) viewModel.selectLeagueById(initialLeagueId)
    }
    Column(Modifier.fillMaxSize().background(Background).padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(end = pad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
            }
            com.aotv.app.ui.common.PageHeader(
                "Tabelas de ligas", Modifier.weight(1f),
                sub = "Placar, tabela e canais — dados da ESPN",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Lote 2 (v1.47.0, item 8): seguir a liga aberta, como
                        // no print do Nuvio (botão Follow no topo).
                        TextButton(onClick = { viewModel.toggleFollowLeague() }) {
                            Icon(
                                if (ui.followed) Icons.Default.Star else Icons.Default.StarBorder,
                                if (ui.followed) "Deixar de seguir" else "Seguir liga",
                                tint = if (ui.followed) Accent else TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                if (ui.followed) "Seguindo" else "Seguir",
                                color = if (ui.followed) Accent else TextSecondary,
                                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                        IconButton(onClick = { viewModel.refresh() }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary)
                        }
                    }
                },
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Lote 16 (v1.26.0): só as ligas com tabela (11: 7 de pontos
            // corridos + UCL/UEL/UECL + Libertadores) — as demais não têm
            // tabela na ESPN (o summary só traz o fragmento da divisão dos
            // 2 times do jogo).
            items(SPORTS_LEAGUES.filter { it.hasTable }, key = { it.id }) { league ->
                com.aotv.app.ui.common.FilterChipPill(
                    league.name, ui.league.id == league.id,
                    { viewModel.selectLeague(league) }, icon = Icons.Default.TableChart,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Jogos de hoje
            item(key = "games-header") {
                com.aotv.app.ui.common.SectionHeader(title = "Jogos de hoje", underline = true, compact = true)
            }
            if (ui.gamesLoading) {
                item(key = "games-loading") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                }
            } else if (ui.games.isEmpty()) {
                item(key = "games-empty") {
                    Text(
                        "Nenhum jogo desta liga hoje.",
                        color = TextTertiary, fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            } else {
                items(ui.games, key = { "game:${it.eventId}" }) { game ->
                    GameCard(game, onClick = { onOpenGame(game.leagueId, game.eventId) })
                }
            }
            // Tabela
            item(key = "table-header") {
                com.aotv.app.ui.common.SectionHeader(
                    title = "Tabela",
                    underline = true, compact = true,
                    action = {
                        val at = ui.table?.updatedAtMs ?: 0L
                        if (at > 0L) Text("Atualizada às ${sportsUpdatedAt(at)}", color = TextTertiary, fontSize = 12.sp)
                    },
                )
            }
            // `ui` é propriedade delegada (by): smart cast não funciona nela —
            // ler para vals locais antes da cadeia (build #248).
            val tableError = ui.tableError
            val table = ui.table
            if (ui.tableLoading) {
                item(key = "table-loading") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                }
            } else if (tableError != null) {
                item(key = "table-error") {
                    Text(tableError, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
            } else if (table != null) {
                item(key = "table-body") { LeagueTableCard(table) }
            }
            // League Networks
            item(key = "networks-header") {
                com.aotv.app.ui.common.SectionHeader(title = "Canais desta liga", underline = true, compact = true)
            }
            val networks = viewModel.networkChannels(ui.league)
            if (networks.isEmpty()) {
                item(key = "networks-empty") {
                    Text(
                        "Nenhum canal desta liga nas suas listas.",
                        color = TextTertiary, fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            } else {
                // Lote 21 (v1.31.0): dedup por id — mesmo fix da aba
                // Esportes (crash "Key net:... was already used").
                val uniqueNetworks = networks.distinctBy { it.id }
                items(uniqueNetworks, key = { "net:${it.id}" }) { channel ->
                    NetworkChannelRow(channel, onPlay = { onPlayChannel(channel.id) })
                }
            }
            // Fix Channel — canais corrigidos
            if (ui.fixes.isNotEmpty()) {
                item(key = "fixes-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Canais corrigidos", underline = true, compact = true)
                }
                val sortedFixes = ui.fixes.entries.sortedByDescending { it.value.at }
                items(sortedFixes, key = { "fix:${it.key}" }) { (mapKey, fix) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(fixScopeLabel(fix), color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("→ ${fix.channelName}", color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { viewModel.removeFix(mapKey) }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Delete, "Remover correção", tint = TextTertiary)
                        }
                    }
                }
            }
        }
    }
}

/** Card de um jogo: times, placar ou hora, selo de estado. */
@Composable
private fun GameCard(game: LeagueGame, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (game.isLive) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(Accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("AO VIVO", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Text(
                when {
                    game.isFinished -> "Fim de jogo"
                    game.status == GameStatus.SCHEDULED -> sportsDateTime(game.dateMs)
                    game.clock.isNotBlank() -> game.clock
                    else -> ""
                },
                color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            )
            if (game.venue.isNotBlank()) {
                Text(game.venue, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamScoreCell(game.homeTeam, game.homeLogo, game.homeScore, Modifier.weight(1f))
            Text("x", color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            TeamScoreCell(game.awayTeam, game.awayLogo, game.awayScore, Modifier.weight(1f), alignEnd = true)
        }
    }
}

@Composable
private fun TeamScoreCell(team: String, logo: String, score: Int?, modifier: Modifier = Modifier, alignEnd: Boolean = false) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, alignment = if (alignEnd) Alignment.End else Alignment.Start),
    ) {
        if (!alignEnd && logo.isNotBlank()) AsyncImage(logo, team, contentScale = ContentScale.Fit, modifier = Modifier.size(26.dp))
        Text(team, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (alignEnd) TextAlign.End else TextAlign.Start, modifier = Modifier.weight(1f, fill = false))
        if (score != null) Text(score.toString(), color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        if (alignEnd && logo.isNotBlank()) AsyncImage(logo, team, contentScale = ContentScale.Fit, modifier = Modifier.size(26.dp))
    }
}

/** Linha de canal da League Networks. */
@Composable
private fun NetworkChannelRow(channel: LiveChannel, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(width = 48.dp, height = 34.dp), contentAlignment = Alignment.Center) {
            if (channel.logo.isNotBlank()) AsyncImage(channel.logo, channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else Text(channel.name.take(2).uppercase(), color = TextSecondary, fontWeight = FontWeight.ExtraBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(channel.name, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.group.isNotBlank()) Text(channel.group, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onPlay) {
            Icon(Icons.Default.PlayArrow, "Assistir", tint = Accent, modifier = Modifier.size(20.dp))
            Text("Assistir", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Frente 2 (item 2.3, v1.52.0): linha de canal candidato da folha do jogo —
 * igual à de rede, com selo de origem: "Confirmado" (o EPG do canal no
 * horário do jogo menciona os 2 times), "Provável" (emissora declarada) ou
 * "Usado da última vez" (memória, item 2.4).
 */
@Composable
private fun CandidateChannelRow(candidate: GameChannelCandidate, onPlay: () -> Unit) {
    val channel = candidate.channel
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(width = 48.dp, height = 34.dp), contentAlignment = Alignment.Center) {
            if (channel.logo.isNotBlank()) AsyncImage(channel.logo, channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else Text(channel.name.take(2).uppercase(), color = TextSecondary, fontWeight = FontWeight.ExtraBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(channel.name, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.group.isNotBlank()) Text(channel.group, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    candidate.fromMemory -> "Usado da última vez"
                    candidate.confirmed -> "Confirmado pela guia"
                    else -> "Provável"
                },
                color = when {
                    candidate.fromMemory || candidate.confirmed -> Accent
                    else -> TextTertiary
                },
                fontSize = 11.sp, fontWeight = FontWeight.Bold,
            )
        }
        TextButton(onClick = onPlay) {
            Icon(Icons.Default.PlayArrow, "Assistir", tint = Accent, modifier = Modifier.size(20.dp))
            Text("Assistir", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Tabela: cabeçalho + linhas com zona colorida e últimos 5.
 * Lote 20 (v1.30.0): mais de um grupo (Libertadores) vira uma seção por
 * grupo, com o nome no cabeçalho; grupo único (o caso de todas as outras
 * ligas) renderiza como antes, sem cabeçalho. A legenda só mostra a zona
 * que a liga tem de verdade (sem "Rebaixamento" p/ quem não rebaixa). */
@Composable
private fun LeagueTableCard(table: LeagueTable) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        table.groups.forEach { group ->
            if (table.groups.size > 1) {
                Text(
                    group.name.ifBlank { "Tabela" },
                    color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center)
                Text("Time", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TableNumHeader("P")
                TableNumHeader("V")
                TableNumHeader("E")
                TableNumHeader("D")
                // Lote 2 (v1.47.0, item 8): GP = gols pró (o modelo já tinha
                // goalsFor; a UI só mostrava o saldo).
                TableNumHeader("GP")
                TableNumHeader("SG")
                TableNumHeader("Pts", bold = true)
                Text("Últimos 5", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(72.dp), textAlign = TextAlign.Center)
            }
            group.rows.forEach { row ->
                // Lote 2 (v1.47.0, item 8): a linha inteira tingida pela zona
                // (como no print do Nuvio), não só a barrinha lateral.
                val zoneColor = when (row.zone) {
                    TableZone.CONTINENTAL -> Accent
                    TableZone.RELEGATION -> Color(0xFFE5484D)
                    null -> null
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(zoneColor?.copy(alpha = 0.16f) ?: Color.Transparent)
                        .padding(vertical = 3.dp, horizontal = 4.dp),
                ) {
                    Text(row.rank.toString(), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center)
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (row.logo.isNotBlank()) AsyncImage(row.logo, row.team, contentScale = ContentScale.Fit, modifier = Modifier.size(20.dp))
                        Text(row.team, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TableNumCell(row.played.toString())
                    TableNumCell(row.wins.toString())
                    TableNumCell(row.draws.toString())
                    TableNumCell(row.losses.toString())
                    TableNumCell(row.goalsFor?.toString() ?: "–")
                    TableNumCell(if (row.goalDiff > 0) "+${row.goalDiff}" else row.goalDiff.toString())
                    TableNumCell(row.points.toString(), bold = true)
                    Row(Modifier.width(72.dp), horizontalArrangement = Arrangement.spacedBy(3.dp, alignment = Alignment.CenterHorizontally)) {
                        row.form.forEach { result ->
                            Box(
                                Modifier.size(11.dp).clip(CircleShape).background(
                                    when (result) {
                                        FormResult.W -> Color(0xFF3DDC84)
                                        FormResult.D -> Color(0xFF8A93A6)
                                        FormResult.L -> Color(0xFFE5484D)
                                    },
                                ),
                            )
                        }
                        if (row.form.isEmpty()) Text("–", color = TextTertiary, fontSize = 12.sp)
                    }
                }
            }
        }
        if (table.league.topSpots > 0 && table.league.topLabel.isNotBlank() ||
            table.league.relegationSpots > 0
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(start = 6.dp, top = 6.dp)) {
                if (table.league.topSpots > 0 && table.league.topLabel.isNotBlank()) ZoneLegend(Accent, table.league.topLabel)
                if (table.league.relegationSpots > 0) ZoneLegend(Color(0xFFE5484D), table.league.relegationLabel)
            }
        }
    }
}

@Composable
private fun TableNumHeader(text: String, bold: Boolean = false) {
    Text(text, color = TextTertiary, fontSize = 12.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
}

@Composable
private fun TableNumCell(text: String, bold: Boolean = false) {
    Text(text, color = TextPrimary, fontSize = 13.sp, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Normal, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
}

@Composable
private fun ZoneLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(width = 10.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, color = TextTertiary, fontSize = 12.sp)
    }
}

/** Abas da página do jogo (Lote 2, item 8 — como no Nuvio). */
private enum class GameTab(val label: String) {
    OVERVIEW("Resumo"),
    STATS("Estatísticas"),
    LINEUPS("Escalações"),
    TABLE("Tabela"),
    INFO("Info do jogo"),
    FORM("Forma"),
}

// ── Tela: página do jogo ───────────────────────────────────────────────────

/**
 * Página do jogo (Lote 13, v1.23.0): placar, gols por minuto, estatísticas,
 * escalações, emissoras — tudo da ESPN, só quando a fonte traz. Sem dado,
 * a seção some (nunca inventada). "Assistir" toca o canal resolvido
 * (Fix Channel > League Networks); "Corrigir canal" abre o diálogo.
 */
@Composable
fun SportsGameScreen(
    onBack: () -> Unit,
    onPlayChannel: (String) -> Unit,
    viewModel: SportsGameViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val league = viewModel.league
    val pad = com.aotv.app.ui.common.pagePadding()
    var showFixDialog by remember { mutableStateOf(false) }
    // Lote 2 (v1.47.0, item 8): abas do detalhe da partida — só as que têm
    // dado aparecem (sem dado, sem aba).
    var tab by remember { mutableStateOf(GameTab.OVERVIEW) }
    Column(Modifier.fillMaxSize().background(Background).padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(end = pad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
            }
            com.aotv.app.ui.common.PageHeader(
                league?.name ?: "Jogo", Modifier.weight(1f),
                sub = "Dados da ESPN",
                trailing = {
                    IconButton(onClick = { viewModel.refresh() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary)
                    }
                },
            )
        }
        if (league == null) {
            com.aotv.app.ui.common.AotvEmptyState(
                Icons.Default.SportsSoccer, "Liga desconhecida",
                "Esta liga não está na lista de tabelas.",
            )
            return@Column
        }
        if (ui.loading && ui.detail == null) {
            Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
            }
            return@Column
        }
        // `ui` é propriedade delegada (by): smart cast não funciona nela (build #248).
        val error = ui.error
        if (error != null && ui.detail == null) {
            com.aotv.app.ui.common.AotvEmptyState(
                Icons.Default.SportsSoccer, "Sem dados do jogo",
                error,
                action = { com.aotv.app.ui.common.AotvButton("Tentar de novo", { viewModel.refresh() }, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY) },
            )
            return@Column
        }
        val detail = ui.detail ?: return@Column
        val game = detail.game
        val resolved = viewModel.resolveChannel(game, league)
        // Frente 2 (item 2.3, v1.52.0): candidatos de canal do jogo (confirmados
        // pelo EPG + prováveis pelas emissoras) — recarrega se os canais chegarem
        // depois (playlists carregam em 2º plano).
        LaunchedEffect(game.eventId, ui.channels.size) {
            viewModel.loadGameCandidates(game, league)
        }
        // Abas com dado (Lote 2, item 8): Overview sempre; as outras só quando
        // a fonte trouxe o dado — sem dado, sem aba.
        val table = ui.table
        val hasStats = detail.stats.isNotEmpty()
        val hasLineups = detail.homeLineup != null || detail.awayLineup != null
        val hasForm = detail.lastFiveGames.isNotEmpty() ||
            (table != null && (table.rows.any { it.team == game.homeTeam && it.form.isNotEmpty() } ||
                table.rows.any { it.team == game.awayTeam && it.form.isNotEmpty() }))
        val tabs = buildList {
            add(GameTab.OVERVIEW)
            if (hasStats) add(GameTab.STATS)
            if (hasLineups) add(GameTab.LINEUPS)
            if (table != null) add(GameTab.TABLE)
            add(GameTab.INFO)
            if (hasForm) add(GameTab.FORM)
        }
        if (tab !in tabs) tab = GameTab.OVERVIEW
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "score") {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        // Lote 2 (v1.47.0, item 8): gradiente nas cores dos times.
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    teamColorFor(game.homeTeam).copy(alpha = 0.28f),
                                    teamColorFor(game.awayTeam).copy(alpha = 0.16f),
                                    BackgroundCard2,
                                ),
                            ),
                        )
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (game.isLive) {
                            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Accent).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                Text("AO VIVO", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                        Text(
                            when {
                                game.isFinished -> "Fim de jogo"
                                game.status == GameStatus.SCHEDULED -> sportsDateTime(game.dateMs)
                                game.clock.isNotBlank() -> game.clock
                                else -> ""
                            },
                            color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        GameTeamBig(game.homeTeam, game.homeLogo, game.homeScore)
                        Text("x", color = TextTertiary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        GameTeamBig(game.awayTeam, game.awayLogo, game.awayScore)
                    }
                    if (game.venue.isNotBlank()) Text(game.venue, color = TextTertiary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (resolved != null) {
                            com.aotv.app.ui.common.AotvButton(
                                "Assistir: ${resolved.name}", { onPlayChannel(resolved.id) },
                                icon = Icons.Default.PlayArrow, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY, compact = true,
                            )
                        } else {
                            Text("Nenhum canal desta liga nas suas listas.", color = TextTertiary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        com.aotv.app.ui.common.AotvButton(
                            "Corrigir canal", { showFixDialog = true },
                            icon = Icons.Default.Edit, compact = true,
                        )
                    }
                }
            }
            // Lote 2 (v1.47.0, item 8): abas do detalhe — Resumo, Estatísticas,
            // Escalações, Tabela, Info do jogo e Forma.
            item(key = "tabs") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tabs, key = { it.name }) { t ->
                        com.aotv.app.ui.common.FilterChipPill(t.label, tab == t, { tab = t })
                    }
                }
            }
            // Lote 20 (v1.30.0): placar por período — só os períodos que o
            // jogo alcançou; jogo agendado não tem a seção.
            if (tab == GameTab.OVERVIEW && detail.periodScores.isNotEmpty()) {
                item(key = "periods-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Placar por período", underline = true, compact = true)
                }
                item(key = "periods") {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        detail.periodScores.forEach { period ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(period.label, color = TextSecondary, fontSize = 13.sp)
                                Text(period.text, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            if (tab == GameTab.OVERVIEW && detail.goals.isNotEmpty()) {
                item(key = "goals-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Gols", underline = true, compact = true)
                }
                items(detail.goals, key = { "goal:${it.minute}:${it.scorer}" }) { goal ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(goal.minute, color = Accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(44.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                goal.scorer + if (goal.ownGoal) " (contra)" else if (goal.penalty) " (pênalti)" else "",
                                color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(goal.team, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            // Lote 2 (v1.47.0, item 8): destaques do jogo (artilheiro etc.).
            if (tab == GameTab.OVERVIEW && detail.topPerformers.isNotEmpty()) {
                item(key = "top-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Destaques", underline = true, compact = true)
                }
                items(detail.topPerformers, key = { "top:${it.team}:${it.player}" }) { perf ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(perf.player, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${perf.team} · ${perf.label}: ${perf.value}", color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            // Lote 2 (v1.47.0, item 8): "Passa nos seus canais" — os canais
            // do usuário que passam esta liga (League Networks), p/ tocar
            // direto. Frente 2 (item 2.3, v1.52.0): a folha mostra TODOS os
            // candidatos (confirmados pelo EPG + prováveis pelas emissoras),
            // com selo; sem candidato, cai p/ a lista de redes de sempre.
            val networkChannels = viewModel.networkChannels(league)
            val candidates = ui.candidates
            val candidatesLoading = ui.candidatesLoading
            if (tab == GameTab.OVERVIEW && (candidates.isNotEmpty() || candidatesLoading)) {
                item(key = "watch-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Canais do jogo", underline = true, compact = true)
                }
                if (candidatesLoading) {
                    item(key = "watch-loading") {
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                items(candidates, key = { "cand:${it.channel.id}" }) { candidate ->
                    CandidateChannelRow(candidate, onPlay = {
                        // Item 2.4: lembra o canal usado nesta competição/rede —
                        // o próximo jogo da liga abre com ele na frente.
                        viewModel.rememberGameChannel(league, candidate.channel)
                        onPlayChannel(candidate.channel.id)
                    })
                }
            } else if (tab == GameTab.OVERVIEW && networkChannels.isNotEmpty()) {
                item(key = "watch-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Passa nos seus canais", underline = true, compact = true)
                }
                items(networkChannels.distinctBy { it.id }, key = { "watch:${it.id}" }) { channel ->
                    NetworkChannelRow(channel, onPlay = { onPlayChannel(channel.id) })
                }
            }
            if (tab == GameTab.STATS && detail.stats.isNotEmpty()) {
                item(key = "stats-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Estatísticas", underline = true, compact = true)
                }
                item(key = "stats-body") {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(detail.game.homeTeam, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(detail.game.awayTeam, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                        }
                        detail.stats.forEach { stat ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stat.home, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp), textAlign = TextAlign.Center)
                                    Text(stat.label, color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                                    Text(stat.away, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp), textAlign = TextAlign.Center)
                                }
                                val hv = stat.home.trimEnd('%').toFloatOrNull()
                                val av = stat.away.trimEnd('%').toFloatOrNull()
                                if (hv != null && av != null && hv + av > 0f) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        com.aotv.app.ui.common.ProgressBar(
                                            hv / (hv + av), Modifier.weight(1f), height = 4.dp, fillColor = Accent,
                                        )
                                        Box(Modifier.width(8.dp))
                                        com.aotv.app.ui.common.ProgressBar(
                                            av / (hv + av), Modifier.weight(1f), height = 4.dp, fillColor = TextTertiary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // `ui` é propriedade delegada (by): smart cast não funciona nela (build #248).
            // (A tabela já foi lida antes da LazyColumn, p/ montar as abas.)
            if (tab == GameTab.TABLE && table != null) {
                item(key = "game-table-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Tabela — ${table.league.name}", underline = true, compact = true)
                }
                item(key = "game-table-body") { LeagueTableCard(table) }
            }
            val homeLineup = detail.homeLineup
            val awayLineup = detail.awayLineup
            if (tab == GameTab.LINEUPS && (homeLineup != null || awayLineup != null)) {
                item(key = "lineups-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Escalações", underline = true, compact = true)
                }
                if (homeLineup != null) item(key = "lineup-home") { LineupCard(homeLineup) }
                if (awayLineup != null) item(key = "lineup-away") { LineupCard(awayLineup) }
            }
            // Lote 2 (v1.47.0, item 8): aba Info do jogo — estádio, data, liga
            // e emissoras.
            if (tab == GameTab.INFO) {
                item(key = "info-header") {
                    com.aotv.app.ui.common.SectionHeader(title = "Info do jogo", underline = true, compact = true)
                }
                item(key = "info-body") {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (game.venue.isNotBlank()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Estádio", color = TextSecondary, fontSize = 13.sp)
                                Text(game.venue, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.End)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Data", color = TextSecondary, fontSize = 13.sp)
                            Text(sportsDateTime(game.dateMs), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Liga", color = TextSecondary, fontSize = 13.sp)
                            Text(league.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.End)
                        }
                        if (detail.broadcasts.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Transmissão", color = TextSecondary, fontSize = 13.sp)
                                Text(detail.broadcasts.joinToString(", "), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.End)
                            }
                        }
                    }
                }
            }
            // Lote 2 (v1.47.0, item 8): aba Forma — os últimos jogos dos dois
            // times, com placar e resultado (do `lastFiveGames` do summary;
            // sem ele, os últimos 5 da tabela).
            if (tab == GameTab.FORM) {
                if (detail.lastFiveGames.isNotEmpty()) {
                    detail.lastFiveGames.forEach { teamGames ->
                        item(key = "form-team:${teamGames.team}") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                com.aotv.app.ui.common.SectionHeader(title = teamGames.team, underline = true, compact = true)
                                teamGames.games.forEach { recent ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            Modifier.size(11.dp).clip(CircleShape).background(
                                                when (recent.result) {
                                                    FormResult.W -> Color(0xFF3DDC84)
                                                    FormResult.D -> Color(0xFF8A93A6)
                                                    FormResult.L -> Color(0xFFE5484D)
                                                },
                                            ),
                                        )
                                        Text(
                                            sportsDateTime(recent.dateMs), color = TextSecondary,
                                            fontSize = 13.sp, modifier = Modifier.width(96.dp),
                                        )
                                        Text(
                                            (if (recent.atHome) "vs " else "@ ") + recent.opponent,
                                            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                        )
                                        if (recent.score.isNotBlank()) Text(
                                            recent.score, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (table != null) {
                    listOf(game.homeTeam, game.awayTeam).forEach { teamName ->
                        val row = table.rows.firstOrNull { it.team == teamName }
                        if (row != null && row.form.isNotEmpty()) {
                            item(key = "form-table:$teamName") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    com.aotv.app.ui.common.SectionHeader(title = "$teamName — últimos 5", underline = true, compact = true)
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        row.form.forEach { result ->
                                            Box(
                                                Modifier.size(16.dp).clip(CircleShape).background(
                                                    when (result) {
                                                        FormResult.W -> Color(0xFF3DDC84)
                                                        FormResult.D -> Color(0xFF8A93A6)
                                                        FormResult.L -> Color(0xFFE5484D)
                                                    },
                                                ),
                                            )
                                        }
                                        Text(
                                            "V = vitória · E = empate · D = derrota",
                                            color = TextTertiary, fontSize = 12.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showFixDialog) {
            val network = viewModel.matchedNetworkKeyword(league)
            FixChannelDialog(
                game = game,
                networkKeyword = network,
                channels = ui.channels,
                onSave = { fix ->
                    viewModel.saveFix(fix)
                    showFixDialog = false
                },
                onDismiss = { showFixDialog = false },
            )
        }
    }
}

@Composable
private fun GameTeamBig(team: String, logo: String, score: Int?) {
    Column(
        Modifier.width(120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (logo.isNotBlank()) AsyncImage(logo, team, contentScale = ContentScale.Fit, modifier = Modifier.size(52.dp))
        Text(team, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (score != null) Text(score.toString(), color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** Escalação de um time: formação, titulares por posição e reservas. */
@Composable
private fun LineupCard(lineup: com.aotv.app.data.sports.TeamLineup) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lineup.logo.isNotBlank()) AsyncImage(lineup.logo, lineup.team, contentScale = ContentScale.Fit, modifier = Modifier.size(26.dp))
            Text(lineup.team, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (lineup.formation.isNotBlank()) Text(lineup.formation, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        lineup.starters.forEach { player ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(player.jersey.ifBlank { "–" }, color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp), textAlign = TextAlign.Center)
                Text(player.name, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (player.position.isNotBlank()) Text(player.position, color = TextSecondary, fontSize = 12.sp)
            }
        }
        if (lineup.bench.isNotEmpty()) {
            Text("Reservas", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            lineup.bench.forEach { player ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(player.jersey.ifBlank { "–" }, color = TextTertiary, fontSize = 13.sp, modifier = Modifier.width(24.dp), textAlign = TextAlign.Center)
                    Text(player.name, color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (player.position.isNotBlank()) Text(player.position, color = TextTertiary, fontSize = 12.sp)
                }
            }
        }
    }
}

// ── Diálogo: Fix Channel ───────────────────────────────────────────────────

// Lote 15 (v1.25.0 — Bloco 1): o diálogo virou `internal` p/ a aba de
// Esportes (SportsTabScreen.kt) reutilizar o mesmo — sem duplicar.
// (A extração p/ arquivo próprio foi revertida: o teste do Lote 13 (B9)
// cobra o diálogo neste arquivo.)
@Composable
internal fun FixChannelDialog(
    game: LeagueGame,
    networkKeyword: String?,
    channels: List<LiveChannel>,
    onSave: (ChannelFix) -> Unit,
    onDismiss: () -> Unit,
) {
    var scope by remember { mutableStateOf(FixScope.GAME) }
    var teamChoice by remember { mutableStateOf(game.homeTeam) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<LiveChannel?>(null) }
    val needle = query.trim().lowercase()
    val filtered = remember(channels, needle) {
        if (needle.isBlank()) channels
        else channels.filter { it.name.lowercase().contains(needle) || it.group.lowercase().contains(needle) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BackgroundCard,
        title = { Text("Corrigir canal", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vale para:", color = TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                FixScopeOption("Só este jogo", scope == FixScope.GAME) { scope = FixScope.GAME }
                FixScopeOption("Todos os jogos do ${game.homeTeam}", scope == FixScope.TEAM && teamChoice == game.homeTeam) {
                    scope = FixScope.TEAM
                    teamChoice = game.homeTeam
                }
                FixScopeOption("Todos os jogos do ${game.awayTeam}", scope == FixScope.TEAM && teamChoice == game.awayTeam) {
                    scope = FixScope.TEAM
                    teamChoice = game.awayTeam
                }
                if (networkKeyword != null) {
                    val label = networkKeyword.replaceFirstChar { it.uppercase() }
                    FixScopeOption("Todos os jogos da $label", scope == FixScope.NETWORK) { scope = FixScope.NETWORK }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Buscar canal") },
                    leadingIcon = { Icon(Icons.Default.Search, "Buscar", tint = TextTertiary) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent, unfocusedBorderColor = Border,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                    ),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { channel ->
                        val isSelected = selected?.id == channel.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) Accent.copy(alpha = 0.2f) else Color.Transparent)
                                .clickable { selected = channel }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.size(width = 40.dp, height = 28.dp), contentAlignment = Alignment.Center) {
                                if (channel.logo.isNotBlank()) AsyncImage(channel.logo, channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                else Text(channel.name.take(2).uppercase(), color = TextSecondary, fontWeight = FontWeight.ExtraBold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(channel.name, color = if (isSelected) Accent else TextPrimary, fontSize = 14.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (channel.group.isNotBlank()) Text(channel.group, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "no-channel") {
                            Text("Nenhum canal com esse nome nas suas listas.", color = TextTertiary, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val channel = selected ?: return@TextButton
                    val key = when (scope) {
                        FixScope.GAME -> game.eventId
                        FixScope.TEAM -> teamChoice
                        FixScope.NETWORK -> networkKeyword.orEmpty()
                    }
                    if (key.isBlank()) return@TextButton
                    onSave(ChannelFix(scope, key, channel.id, channel.name, System.currentTimeMillis()))
                },
                enabled = selected != null,
            ) { Text("Salvar correção", color = Accent, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar", color = TextSecondary) }
        },
    )
}

@Composable
private fun FixScopeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(
            selected = selected, onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = TextTertiary),
        )
        Text(label, color = TextPrimary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}
