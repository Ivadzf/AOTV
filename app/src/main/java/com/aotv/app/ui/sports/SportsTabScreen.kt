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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.aotv.app.data.sports.GameStatus
import com.aotv.app.data.sports.LeagueGame
import com.aotv.app.data.sports.LeagueTable
import com.aotv.app.data.sports.SPORTS_LEAGUES
import com.aotv.app.data.sports.SportsLeague
import com.aotv.app.data.sports.TheSportsDb
import com.aotv.app.data.sports.TsdbEvent
import com.aotv.app.data.sports.leagueChannels
import com.aotv.app.data.sports.networkPriority
import com.aotv.app.data.sports.normalizeSportsName
import com.aotv.app.data.sports.resolveFixedChannel
import com.aotv.app.ui.theme.Accent
import com.aotv.app.ui.theme.Background
import com.aotv.app.ui.theme.BackgroundCard
import com.aotv.app.ui.theme.BackgroundCard2
import com.aotv.app.ui.theme.Border
import com.aotv.app.ui.theme.LiveRed
import com.aotv.app.ui.theme.TextPrimary
import com.aotv.app.ui.theme.TextSecondary
import com.aotv.app.ui.theme.TextTertiary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Aba de Esportes (Lote 15, v1.25.0 — Bloco 1; outros esportes no Lote 16,
 * v1.26.0): 6ª aba da pílula, SÓ no celular. Na TV, esportes ficam dentro
 * do hub do Ao vivo, como hoje.
 *
 * COBERTURA HONESTA: o app conhece 85 ligas da ESPN ([SPORTS_LEAGUES]) —
 * 8 de futebol com tabela + 77 sem tabela (29 1ªs divisões, 12 2ªs, 15
 * copas nacionais, 12 continentais, WNBA, NBL, G League e UFL — Lote 18;
 * slugs confirmados ao vivo em 2026-11-16/17). Sem prometer centenas de
 * ligas que o app não conhece. O seletor mostra "N de 85 ligas ligadas"
 * e o total disponível é 85. Todos os jogos vêm do scoreboard da ESPN
 * ([EspnSportsRepository.gamesOn]); sem resposta da fonte, estado vazio —
 * nunca placar, período, liga ou canal inventado. O filtro por esporte é
 * montado a partir dos dados ([SportsLeague.sportLabel]): Futebol,
 * Futebol Americano, Basquete, Hóquei e Beisebol.
 * Tabelas SÓ p/ o futebol: o summary das ligas americanas não traz tabela
 * de verdade (só fragmento de divisão; MLS sem `standings`) — ver
 * [EspnSportsRepository.leagueTable].
 *
 * "Meus esportes" = SÓ ligas/times seguidos; começa vazio (nenhum default).
 * "Seguindo" alimenta os alertas do WorkManager ([GameScoreWorker]) na
 * medida do que ele cobre hoje: ele vigia o guia de TV (EPG), não a ESPN —
 * a tela diz isso, sem prometer alerta de jogo da ESPN.
 */

/** Um dia em ms (seletor de data: -3..+3 ao redor de hoje). */
private const val SPORTS_TAB_DAY_MS = 24L * 60 * 60 * 1000

/** "dd/MM HH:mm" no fuso do aparelho. */
private fun sportsTabDateTime(ms: Long): String =
    SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(ms))

/** Rótulo do dia no seletor: Ontem / Hoje / Amanhã, senão "sex 13". */
fun sportsTabDateLabel(offset: Int, nowMs: Long = System.currentTimeMillis()): String {
    if (offset == -1) return "Ontem"
    if (offset == 0) return "Hoje"
    if (offset == 1) return "Amanhã"
    return SimpleDateFormat("EEE d", Locale("pt", "BR")).format(Date(nowMs + offset * SPORTS_TAB_DAY_MS))
}

/** Minuto do relógio da ESPN ("45'", "45'+2'", "90+3'") — null sem minuto ("Intervalo", "FT"). SÓ p/ o relógio do futebol; fora dele, sem uso. */
fun sportsClockMinute(clock: String): Int? {
    val m = Regex("""^(\d{1,3})""").find(clock.trim()) ?: return null
    return m.groupValues[1].toIntOrNull()
}

/**
 * Progresso estimado do jogo ao vivo (minuto/90, SÓ futebol — a ESPN não
 * informa o total). null sem minuto no relógio (a barra some, sem chutar).
 * NÃO se aplica a NFL/NBA/NHL/MLB (períodos, não minutos): quem chama
 * filtra por [SportsLeague.espnSport] == "soccer" antes.
 */
fun sportsLiveProgress(clock: String): Float? {
    val minute = sportsClockMinute(clock) ?: return null
    return (minute / 90f).coerceIn(0f, 1f)
}

/** Esporte de um jogo da ESPN — o rótulo em PT-BR da liga dele. */
fun sportsGameSport(league: SportsLeague): String = league.sportLabel

/** O jogo passa no filtro de busca (time, liga ou estádio, sem acento). */
fun sportsGameMatches(game: LeagueGame, league: SportsLeague, query: String): Boolean {
    val needle = normalizeSportsName(query.trim())
    if (needle.isBlank()) return true
    val hay = normalizeSportsName(game.homeTeam + " " + game.awayTeam + " " + league.name + " " + game.venue)
    return needle.split(" ").all { it in hay }
}

// ── Frente 2 (item 2.2, v1.52.0) — TheSportsDB: jogos fora das 85 ligas da ESPN ──

/**
 * Ligas sintéticas que agrupam os jogos da TheSportsDB (uma por esporte).
 * Não são ligas de verdade: sem tabela, sem slug ESPN, sem keywords de
 * rede — só agrupamento e rótulo do esporte p/ os filtros da aba.
 */
private val TSDB_LEAGUES = listOf(
    SportsLeague(
        "tsdb:soccer", "Outros (TheSportsDB) — Futebol", "", 0, "", 0,
        networkKeywords = emptyList(), espnSport = "soccer", sportLabel = "Futebol", hasTable = false,
    ),
    SportsLeague(
        "tsdb:americanfootball", "Outros (TheSportsDB) — Futebol Americano", "", 0, "", 0,
        networkKeywords = emptyList(), espnSport = "football", sportLabel = "Futebol Americano", hasTable = false,
    ),
    SportsLeague(
        "tsdb:basketball", "Outros (TheSportsDB) — Basquete", "", 0, "", 0,
        networkKeywords = emptyList(), espnSport = "basketball", sportLabel = "Basquete", hasTable = false,
    ),
    SportsLeague(
        "tsdb:hockey", "Outros (TheSportsDB) — Hóquei", "", 0, "", 0,
        networkKeywords = emptyList(), espnSport = "hockey", sportLabel = "Hóquei", hasTable = false,
    ),
    SportsLeague(
        "tsdb:baseball", "Outros (TheSportsDB) — Beisebol", "", 0, "", 0,
        networkKeywords = emptyList(), espnSport = "baseball", sportLabel = "Beisebol", hasTable = false,
    ),
)

/** Liga por id: as 85 da ESPN ou a sintética da TheSportsDB. */
fun sportsLeagueFor(leagueId: String): SportsLeague? =
    SPORTS_LEAGUES.firstOrNull { it.id == leagueId }
        ?: TSDB_LEAGUES.firstOrNull { it.id == leagueId }

/** O id é de liga sintética da TheSportsDB (sem detalhe/tabela na ESPN). */
fun isTsdbLeague(leagueId: String): Boolean = leagueId.startsWith("tsdb:")

/** Esporte na nomenclatura da TheSportsDB (o `s=` do eventsday). */
private val TSDB_SPORTS = mapOf(
    "tsdb:soccer" to "Soccer",
    "tsdb:americanfootball" to "American Football",
    "tsdb:basketball" to "Basketball",
    "tsdb:hockey" to "Ice Hockey",
    "tsdb:baseball" to "Baseball",
)

// ── ViewModel ─────────────────────────────────────────────────────────────

@HiltViewModel
class SportsTabViewModel @Inject constructor(
    private val repo: EspnSportsRepository,
    private val liveRepo: LiveTvRepository,
    private val tsdb: TheSportsDb,
    private val prefs: PlatformPrefs,
) : ViewModel() {
    enum class Section { MINE, ALL, SEARCH, FOLLOWING, NETWORKS }

    data class Ui(
        val section: Section = Section.MINE,
        val dateOffset: Int = 0,
        val games: Map<String, List<LeagueGame>> = emptyMap(),
        val loading: Boolean = false,
        val error: String? = null,
        val channels: List<LiveChannel> = emptyList(),
        val fixes: Map<String, ChannelFix> = emptyMap(),
        /** Ids das ligas ligadas no seletor (resolvido: vazio nas prefs = todas). */
        val enabledLeagueIds: List<String> = SPORTS_LEAGUES.map { it.id },
        val followedLeagues: List<String> = emptyList(),
        val followedTeams: List<String> = emptyList(),
        /** Times com gravação automática dos jogos ligada (Lote 20, v1.30.0). */
        val recordTeamGames: List<String> = emptyList(),
        val query: String = "",
        val sport: String = "Todos",
        /** Liga filtrada nos chips (null = todas) — Lote 2, item 8. */
        val leagueFilter: String? = null,
        /** Resumo da tabela da liga filtrada (Top 4 + seguidos) — Lote 2, item 8. */
        val tableSummary: LeagueTable? = null,
        val tableSummaryLeagueId: String? = null,
        val tableSummaryLoading: Boolean = false,
        /**
         * Frente 2 (item 2.2, v1.52.0): grade de TV da TheSportsDB por jogo
         * (`eventstv`) — id do jogo → nomes de emissoras. Só entra o que a
         * fonte devolveu; jogo sem grade não entra no mapa.
         */
        val tvListings: Map<String, List<String>> = emptyMap(),
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    /**
     * Frente 2 (item 2.2, v1.52.0): eventos do dia na TheSportsDB — usado
     * p/ casar um jogo da ESPN com a grade de TV da fonte (por time e
     * horário) sem pedido novo por jogo.
     */
    @Volatile private var tsdbEvents: List<TsdbEvent> = emptyList()

    /** Ligas ligadas no seletor (só as que o app conhece — 85). */
    fun enabledLeagues(): List<SportsLeague> {
        val ids = prefs.sportsEnabledLeagueIds(SPORTS_LEAGUES.map { it.id })
        return SPORTS_LEAGUES.filter { it.id in ids }
    }

    init {
        viewModelScope.launch {
            liveRepo.state.collect { st ->
                _ui.update { it.copy(channels = liveRepo.displayChannels(st.channels)) }
            }
        }
        load()
    }

    fun selectSection(section: Section) {
        _ui.update { it.copy(section = section) }
    }

    fun selectDate(offset: Int) {
        if (offset == _ui.value.dateOffset) return
        _ui.update { it.copy(dateOffset = offset) }
        load()
    }

    fun setQuery(query: String) {
        _ui.update { it.copy(query = query) }
    }

    fun setSport(sport: String) {
        _ui.update { it.copy(sport = sport) }
    }

    /**
     * Filtra os jogos por liga (Lote 2, item 8 — chips de liga como no print
     * do Nuvio). Com liga de tabela selecionada, carrega o resumo da tabela
     * (Top 4 + seguidos); sem liga, o resumo some.
     */
    fun setLeagueFilter(leagueId: String?) {
        if (leagueId == _ui.value.leagueFilter) return
        _ui.update { it.copy(leagueFilter = leagueId, tableSummary = null, tableSummaryLeagueId = null) }
        val league = leagueId?.let { id -> SPORTS_LEAGUES.firstOrNull { it.id == id } }
        if (league == null || !league.hasTable) return
        viewModelScope.launch {
            _ui.update { it.copy(tableSummaryLoading = true) }
            val table = repo.leagueTable(league)
            _ui.update { it.copy(tableSummary = table, tableSummaryLeagueId = league.id, tableSummaryLoading = false) }
        }
    }

    fun refresh() = load()

    private fun load() {
        // Migração 1x (Lote 18, item 9): colapsa variantes do mesmo time
        // seguido ("São Paulo" + "Sao Paulo") sem apagar time distinto;
        // idempotente, só escreve quando há algo p/ colapsar.
        prefs.migrateSportsFollowedTeams()
        val offset = _ui.value.dateOffset
        val dayMs = System.currentTimeMillis() + offset * SPORTS_TAB_DAY_MS
        val leagues = enabledLeagues()
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, error = null) }
            val results = leagues.map { league ->
                async { league.id to repo.gamesOn(league, dayMs) }
            }.awaitAll()
            val games = results.toMap().filterValues { it.isNotEmpty() }
            _ui.update {
                it.copy(
                    games = games, loading = false,
                    error = if (games.isEmpty()) "Sem jogos nas ligas ligadas neste dia — a ESPN não respondeu ou não há jogos." else null,
                    fixes = prefs.sportsChannelFixes,
                    enabledLeagueIds = prefs.sportsEnabledLeagueIds(SPORTS_LEAGUES.map { it.id }),
                    followedLeagues = prefs.sportsFollowedLeagues,
                    followedTeams = prefs.sportsFollowedTeams,
                    recordTeamGames = prefs.recordTeamGames,
                )
            }
            // Frente 2 (item 2.2, v1.52.0): TheSportsDB — jogos FORA das ligas
            // da ESPN + grade de TV por partida. Só com a chave do usuário
            // (Configurações → Esportes); sem chave, nada muda (regra dura:
            // nada embutido).
            loadTsdbGames(dayMs, games)
        }
    }

    /**
     * Jogos da TheSportsDB num dia, agrupados por esporte na liga sintética
     * (`tsdb:<esporte>`). Jogo que a ESPN já cobre NÃO entra (mesmo par de
     * times normalizados, tolerância de 3 h de relógio) — a fonte da ESPN
     * continua dona do jogo dela. Jogo sem `strTimestamp` não entra (sem
     * hora, não dá p/ ordenar nem casar emissora — nunca inventar).
     */
    private suspend fun loadTsdbGames(dayMs: Long, espnGames: Map<String, List<LeagueGame>>) {
        val key = prefs.sportsDbApiKey
        if (key.isBlank()) {
            tsdbEvents = emptyList()
            _ui.update { it.copy(tvListings = emptyMap()) }
            return
        }
        val ymd = EspnSportsApi.ymd(dayMs)
        val espnPairs = espnGames.values.flatten().map { g ->
            val h = normalizeSportsName(g.homeTeam)
            val a = normalizeSportsName(g.awayTeam)
            if (h.isBlank() || a.isBlank()) null else listOf(h, a).sorted() to g.dateMs
        }.filterNotNull()
        val fetched = coroutineScope {
            TSDB_SPORTS.entries.map { (leagueId, tsdbSport) ->
                async { leagueId to runCatching { tsdb.eventsDay(key, tsdbSport, ymd) }.getOrDefault(emptyList()) }
            }.awaitAll()
        }
        val byLeague = LinkedHashMap<String, List<LeagueGame>>()
        val allEvents = ArrayList<TsdbEvent>()
        for ((leagueId, events) in fetched) {
            allEvents += events
            val mapped = events.mapNotNull { e ->
                val pair = listOf(normalizeSportsName(e.homeTeam), normalizeSportsName(e.awayTeam)).sorted()
                if (pair.first().isBlank() || pair.last().isBlank()) return@mapNotNull null
                val duplicate = espnPairs.any { (p, ms) -> p == pair && kotlin.math.abs(ms - e.dateMs) <= 3L * 60 * 60 * 1000 }
                if (duplicate) return@mapNotNull null
                LeagueGame(
                    // Prefixo evita colisão de id numérico com eventos da ESPN
                    // (FixChannel é chaveado por eventId).
                    eventId = "tsdb-${e.idEvent}", leagueId = leagueId,
                    homeTeam = e.homeTeam, homeLogo = e.homeLogo,
                    homeScore = e.homeScore,
                    awayTeam = e.awayTeam, awayLogo = e.awayLogo,
                    awayScore = e.awayScore,
                    status = e.status, clock = "", dateMs = e.dateMs,
                )
            }.sortedBy { it.dateMs }
            if (mapped.isNotEmpty()) byLeague[leagueId] = mapped
        }
        tsdbEvents = allEvents
        if (byLeague.isNotEmpty()) {
            _ui.update { it.copy(games = it.games + byLeague) }
            fetchTsdbTvListings(key, byLeague.values.flatten())
        }
    }

    /**
     * Grade de TV (`eventstv`) dos jogos AO VIVO da TheSportsDB — concorrência
     * 2, teto de 20 partidas (internet lenta primeiro: o jogo ao vivo é o que
     * o usuário quer assistir agora). O resto vai sob demanda na folha do jogo
     * ([ensureTvListings]).
     */
    private suspend fun fetchTsdbTvListings(key: String, tsdbGames: List<LeagueGame>) {
        val live = tsdbGames.filter { it.isLive }.take(20)
        if (live.isEmpty()) return
        val sem = Semaphore(2)
        coroutineScope {
            live.map { g ->
                launch {
                    sem.withPermit {
                        val names = runCatching {
                            tsdb.eventTv(key, g.eventId.removePrefix("tsdb-"))
                                .map { it.channel }.filter { it.isNotBlank() }.distinct()
                        }.getOrDefault(emptyList())
                        if (names.isNotEmpty()) {
                            _ui.update { it.copy(tvListings = it.tvListings + (g.eventId to names)) }
                        }
                    }
                }
            }.joinAll()
        }
    }

    /**
     * Garante a grade de TV de UM jogo (folha do jogo / candidatos — item 2.3):
     * para jogos da TheSportsDB chama direto; p/ jogos da ESPN casa por time +
     * janela de 3 h com os eventos do dia já buscados. Cacheado em memória —
     * abrir a folha de novo não refaz o pedido.
     */
    suspend fun ensureTvListings(game: LeagueGame): List<String> {
        _ui.value.tvListings[game.eventId]?.let { return it }
        val key = prefs.sportsDbApiKey
        if (key.isBlank()) return emptyList()
        val idEvent = if (game.eventId.startsWith("tsdb-")) {
            game.eventId.removePrefix("tsdb-")
        } else {
            val h = normalizeSportsName(game.homeTeam)
            val a = normalizeSportsName(game.awayTeam)
            tsdbEvents.firstOrNull { e ->
                listOf(normalizeSportsName(e.homeTeam), normalizeSportsName(e.awayTeam)).sorted() ==
                    listOf(h, a).sorted() && kotlin.math.abs(e.dateMs - game.dateMs) <= 3L * 60 * 60 * 1000
            }?.idEvent ?: return emptyList()
        }
        val names = runCatching {
            tsdb.eventTv(key, idEvent).map { it.channel }.filter { it.isNotBlank() }.distinct()
        }.getOrDefault(emptyList())
        if (names.isNotEmpty()) {
            _ui.update { it.copy(tvListings = it.tvListings + (game.eventId to names)) }
        }
        return names
    }

    fun setLeagueEnabled(league: SportsLeague, enabled: Boolean) {
        prefs.setSportsLeagueEnabled(league.id, enabled, SPORTS_LEAGUES.map { it.id })
        load()
    }

    fun setAllLeaguesEnabled(enabled: Boolean) {
        prefs.sportsTabEnabledLeagues = if (enabled) null else emptyList()
        load()
    }

    fun toggleFollowLeague(leagueId: String) {
        prefs.toggleSportsFollowedLeague(leagueId)
        _ui.update { it.copy(followedLeagues = prefs.sportsFollowedLeagues) }
    }

    fun toggleFollowTeam(team: String) {
        prefs.toggleSportsFollowedTeam(team)
        _ui.update { it.copy(followedTeams = prefs.sportsFollowedTeams) }
    }

    /** Liga/desliga a gravação automática dos jogos do time (Lote 20, v1.30.0). */
    fun toggleRecordTeamGames(team: String) {
        prefs.toggleRecordTeamGames(team)
        _ui.update { it.copy(recordTeamGames = prefs.recordTeamGames) }
    }

    fun saveFix(fix: ChannelFix) {
        prefs.setChannelFix(fix)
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
     * Frente 2 (item 2.1, v1.52.0): canais do usuário que casam com as emissoras
     * DESSA partida (`game.broadcasts` — parseado do placar da fonte). O casamento
     * é por nome normalizado (sem acento/qualidade), no nome do canal + grupo da
     * playlist — igual ao casamento das League Networks. Ordem: a emissora da
     * partida vem na ordem que a fonte mandou. Vazio = a partida não declarou
     * emissora ou nenhum canal do usuário casa (nunca inventado).
     */
    fun gameBroadcasterChannels(game: LeagueGame): List<LiveChannel> {
        val channels = _ui.value.channels
        if (channels.isEmpty() || game.broadcasts.isEmpty()) return emptyList()
        val out = ArrayList<LiveChannel>()
        for (bc in game.broadcasts) {
            val key = normalizeSportsName(bc)
            if (key.isBlank()) continue
            for (c in channels) {
                if (out.any { it.id == c.id }) continue
                val hay = normalizeSportsName(c.name + " " + c.group)
                if (key in hay) out += c
            }
        }
        return out
    }

    /**
     * Frente 2 (item 2.2, v1.52.0): 1º canal do usuário que casa com um dos
     * nomes de emissora (na ordem da fonte) — usado pela grade de TV da
     * TheSportsDB e pelos candidatos da folha do jogo (item 2.3).
     */
    fun channelsMatchingNames(names: List<String>): LiveChannel? {
        val channels = _ui.value.channels
        if (channels.isEmpty()) return null
        for (name in names) {
            val key = normalizeSportsName(name)
            if (key.isBlank()) continue
            channels.firstOrNull { c -> key in normalizeSportsName(c.name + " " + c.group) }
                ?.let { return it }
        }
        return null
    }

    /**
     * Canal p/ tocar um jogo: Fix Channel primeiro (jogo > time > rede),
     * senão a emissora DA PARTIDA (`broadcasts[].media` — Frente 2, item 2.1,
     * v1.52.0), senão o 1º canal da League Networks. null = nenhum canal achado —
     * a tela mostra "Não está nos seus canais", sem inventar.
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
        // Frente 2 (item 2.1, v1.52.0): a emissora da partida vence a lista fixa
        // da liga — um jogo da Serie A na DAZN resolve p/ o DAZN do usuário, e não
        // p/ a ESPN que encabeça as keywords da liga. Só cai na lista fixa quando
        // o placar não trouxe emissora (ou nenhuma casou com a playlist).
        gameBroadcasterChannels(game).firstOrNull()?.let { return it }
        // Frente 2 (item 2.2, v1.52.0): grade de TV da TheSportsDB da partida
        // (`eventstv` — strChannel), quando o jogo tem uma na fonte.
        channelsMatchingNames(_ui.value.tvListings[game.eventId].orEmpty())?.let { return it }
        // Lote v1.47.2 item 5: a emissora mais relevante vence (o networkKeywords
        // da liga já vem em ordem de prioridade) — não o 1º da playlist do usuário.
        return networkChannels(league).minByOrNull { networkPriority(league, it) }
    }
}

/** Alvo do diálogo Fix Channel na aba: o jogo + a liga dele. */
private data class SportsFixTarget(val league: SportsLeague, val game: LeagueGame)

// ── Tela: aba de Esportes ──────────────────────────────────────────────────

/**
 * Aba de Esportes (celular). Chips do topo: Meus esportes / Todos os
 * eventos / Buscar / Seguindo / Redes. Seletor de data (-3..+3 dias),
 * filtro por esporte (montado a partir dos dados), "Mostrando N ligas" +
 * seletor persistido. Ordem das seções: Ao vivo primeiro, depois os
 * próximos jogos do dia (e os encerrados por último).
 */
@Composable
fun SportsTabScreen(
    onOpenGame: (String, String) -> Unit,
    onPlayChannel: (String) -> Unit,
    /** Abre a página da liga (Lote 2, item 8: "Ver tabela completa" do resumo). */
    onOpenLeague: (String) -> Unit = {},
    viewModel: SportsTabViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val pad = com.aotv.app.ui.common.pagePadding()
    var showLeaguePicker by remember { mutableStateOf(false) }
    var fixTarget by remember { mutableStateOf<SportsFixTarget?>(null) }
    // Redesign Lote 2 (v1.50.0): estilo da aba — "novo" (PADRÃO: jogo em
    // destaque no herói, jogos agrupados por liga e selo AO VIVO vermelho,
    // referência Arvio TV) ou "classico" (a lista plana de sempre).
    val styleCtx = androidx.compose.ui.platform.LocalContext.current
    val stylePrefs = remember(styleCtx) { PlatformPrefs(styleCtx) }
    val sportsStyle by stylePrefs.sportsStyleFlow.collectAsStateWithLifecycle()
    val newStyle = sportsStyle != "classico"
    // Chip "Ao vivo agora" (só no estilo novo): estado local — mostra só os
    // jogos ao vivo da Visão geral, sem seção nova na ViewModel.
    var liveNowOnly by remember { mutableStateOf(false) }
    // `ui` é propriedade delegada (by): smart cast não funciona nela —
    // ler para vals locais antes dos testes (build #248).
    val gamesByLeague = ui.games
    val followedLeagues = ui.followedLeagues
    val followedTeams = ui.followedTeams
    val recordTeamGames = ui.recordTeamGames
    val allGames = remember(gamesByLeague) {
        gamesByLeague.entries.flatMap { (leagueId, games) ->
            // Frente 2 (item 2.2, v1.52.0): `sportsLeagueFor` também resolve as
            // ligas sintéticas da TheSportsDB (jogos fora das 85 da ESPN).
            val league = sportsLeagueFor(leagueId) ?: return@flatMap emptyList()
            games.map { league to it }
        }
    }
    val enabledLeagues = remember(ui.enabledLeagueIds) {
        SPORTS_LEAGUES.filter { it.id in ui.enabledLeagueIds }
    }
    val sportsAvailable = remember(enabledLeagues) {
        enabledLeagues.map { it.sportLabel }.distinct()
    }
    val sportFiltered = remember(allGames, ui.sport, ui.leagueFilter) {
        var list = if (ui.sport == "Todos") allGames
            else allGames.filter { sportsGameSport(it.first) == ui.sport }
        if (ui.leagueFilter != null) list = list.filter { it.first.id == ui.leagueFilter }
        list
    }
    val liveGames = remember(sportFiltered) {
        sportFiltered.filter { it.second.isLive }.sortedBy { it.second.dateMs }
    }
    val upcomingGames = remember(sportFiltered) {
        sportFiltered.filter { it.second.status == GameStatus.SCHEDULED }.sortedBy { it.second.dateMs }
    }
    val finishedGames = remember(sportFiltered) {
        sportFiltered.filter { it.second.isFinished }.sortedBy { it.second.dateMs }
    }
    // Times seguidos, normalizados 1x (Lote 18, item 9): acento, case e
    // pontuação não quebram o casamento — "Grêmio" seguido casa com
    // "Gremio" do placar, e a estrela mostra o mesmo estado que o filtro.
    val followedTeamsNorm = remember(followedTeams) {
        followedTeams.map { normalizeSportsName(it) }.toSet()
    }
    val mineGames = remember(sportFiltered, followedLeagues, followedTeamsNorm) {
        sportFiltered.filter { (league, game) ->
            league.id in followedLeagues ||
                normalizeSportsName(game.homeTeam) in followedTeamsNorm ||
                normalizeSportsName(game.awayTeam) in followedTeamsNorm
        }.sortedBy { it.second.dateMs }
    }
    val query = ui.query
    val searchGames = remember(sportFiltered, query) {
        sportFiltered.filter { (league, game) -> sportsGameMatches(game, league, query) }
            .sortedBy { it.second.dateMs }
    }

    Column(Modifier.fillMaxSize().background(Background).padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(end = pad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.aotv.app.ui.common.PageHeader(
                "Esportes", Modifier.weight(1f),
                sub = "Placar e tabelas — dados da ESPN",
                trailing = {
                    IconButton(onClick = { viewModel.refresh() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary)
                    }
                },
            )
        }
        // Chips do topo
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val section = ui.section
            item(key = "chip-mine") {
                com.aotv.app.ui.common.FilterChipPill(
                    if (newStyle) "Seus times" else "Meus esportes",
                    section == SportsTabViewModel.Section.MINE && !(newStyle && liveNowOnly),
                    { liveNowOnly = false; viewModel.selectSection(SportsTabViewModel.Section.MINE) },
                )
            }
            item(key = "chip-all") {
                com.aotv.app.ui.common.FilterChipPill(
                    if (newStyle) "Visão geral" else "Todos os eventos",
                    section == SportsTabViewModel.Section.ALL && !(newStyle && liveNowOnly),
                    { liveNowOnly = false; viewModel.selectSection(SportsTabViewModel.Section.ALL) },
                )
            }
            // Redesign Lote 2 (v1.50.0): só no estilo novo — a aba "Ao vivo
            // agora" da referência Arvio (filtra p/ os jogos ao vivo).
            if (newStyle) item(key = "chip-live-now") {
                com.aotv.app.ui.common.FilterChipPill(
                    "Ao vivo agora", liveNowOnly,
                    { liveNowOnly = true; viewModel.selectSection(SportsTabViewModel.Section.ALL) },
                )
            }
            item(key = "chip-search") {
                com.aotv.app.ui.common.FilterChipPill(
                    "Buscar", section == SportsTabViewModel.Section.SEARCH,
                    { liveNowOnly = false; viewModel.selectSection(SportsTabViewModel.Section.SEARCH) },
                    icon = Icons.Default.Search,
                )
            }
            item(key = "chip-following") {
                com.aotv.app.ui.common.FilterChipPill(
                    "Seguindo", section == SportsTabViewModel.Section.FOLLOWING,
                    { liveNowOnly = false; viewModel.selectSection(SportsTabViewModel.Section.FOLLOWING) },
                )
            }
            item(key = "chip-networks") {
                com.aotv.app.ui.common.FilterChipPill(
                    "Redes", section == SportsTabViewModel.Section.NETWORKS,
                    { viewModel.selectSection(SportsTabViewModel.Section.NETWORKS) },
                )
            }
        }
        // Seletor de data: ontem / hoje / amanhã + dias ao redor
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items((-3..3).toList(), key = { "day:$it" }) { offset ->
                com.aotv.app.ui.common.FilterChipPill(
                    sportsTabDateLabel(offset), ui.dateOffset == offset,
                    { viewModel.selectDate(offset) },
                )
            }
        }
        // Filtro por esporte (Lote 2, item 8): FIXO — os esportes das ligas
        // ligadas, não só os dos jogos do dia (antes, um esporte sem jogo
        // no dia sumia do seletor). Críquete fora: a ESPN não serve
        // críquete neste endpoint (404 p/ ipl/icc/eng/bbl, verificado ao
        // vivo em 2026-11-26; o futebol responde 200 no mesmo dia).
        if (sportsAvailable.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "sport-all") {
                    com.aotv.app.ui.common.FilterChipPill(
                        "Todos", ui.sport == "Todos", { viewModel.setSport("Todos") },
                    )
                }
                items(sportsAvailable, key = { "sport:$it" }) { sport ->
                    com.aotv.app.ui.common.FilterChipPill(
                        sport, ui.sport == sport, { viewModel.setSport(sport) },
                    )
                }
            }
        }
        // Lote 2 (v1.47.0, item 8): chips de liga (como no print do Nuvio) —
        // só as ligas com jogos no dia; filtrar por liga mostra o resumo da
        // tabela dela (Top 4 + seguidos) acima dos jogos.
        val leaguesToday = remember(gamesByLeague) {
            // Frente 2 (item 2.2, v1.52.0): as ligas sintéticas da TheSportsDB
            // também entram como chip quando têm jogos no dia.
            gamesByLeague.keys.mapNotNull { id -> sportsLeagueFor(id) }
        }
        if (leaguesToday.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "league-all") {
                    com.aotv.app.ui.common.FilterChipPill(
                        "Todas as ligas", ui.leagueFilter == null, { viewModel.setLeagueFilter(null) },
                    )
                }
                items(leaguesToday, key = { "league:${it.id}" }) { league ->
                    com.aotv.app.ui.common.FilterChipPill(
                        league.name, ui.leagueFilter == league.id, { viewModel.setLeagueFilter(league.id) },
                    )
                }
            }
        }
        // "Mostrando N ligas" + seletor persistido
        Row(
            Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Mostrando ${enabledLeagues.size} de ${SPORTS_LEAGUES.size} ligas",
                color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showLeaguePicker = true }) {
                Text("Escolher ligas ›", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        when (ui.section) {
            SportsTabViewModel.Section.MINE -> Column(Modifier.fillMaxSize()) {
                SportsTableSummaryCard(
                    league = ui.leagueFilter?.let { id -> SPORTS_LEAGUES.firstOrNull { it.id == id } },
                    table = ui.tableSummary,
                    loading = ui.tableSummaryLoading,
                    followedTeamsNorm = followedTeamsNorm,
                    onOpenFull = { ui.leagueFilter?.let { onOpenLeague(it) } },
                    pad = pad,
                )
                // Redesign Lote 2 (v1.50.0): estilo novo — herói do primeiro jogo
                // (ao vivo primeiro) + a lista sem o jogo do herói.
                if (newStyle) {
                    val hero = mineGames.firstOrNull()
                    if (hero != null) {
                        SportsHeroCard(
                            league = hero.first, game = hero.second,
                            followedTeamsNorm = followedTeamsNorm, viewModel = viewModel,
                            onOpenGame = onOpenGame, onPlayChannel = onPlayChannel,
                            onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                            pad = pad,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    SportsTabGamesList(
                        games = if (hero == null) mineGames else mineGames.drop(1),
                        loading = ui.loading,
                        error = ui.error,
                        emptyTitle = "Nada seguido ainda",
                        emptyMessage = "Siga ligas ou times p/ ver só os seus jogos aqui — toque na estrela de um time ou siga uma liga.",
                        emptyActionLabel = "Escolher ligas",
                        onEmptyAction = { showLeaguePicker = true },
                        followedTeamsNorm = followedTeamsNorm,
                        viewModel = viewModel,
                        onOpenGame = onOpenGame,
                        onPlayChannel = onPlayChannel,
                        onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                        pad = pad,
                    )
                } else {
                    SportsTabGamesList(
                        games = mineGames,
                        loading = ui.loading,
                        error = ui.error,
                        emptyTitle = "Nada seguido ainda",
                        emptyMessage = "Siga ligas ou times p/ ver só os seus jogos aqui — toque na estrela de um time ou siga uma liga.",
                        emptyActionLabel = "Escolher ligas",
                        onEmptyAction = { showLeaguePicker = true },
                        followedTeamsNorm = followedTeamsNorm,
                        viewModel = viewModel,
                        onOpenGame = onOpenGame,
                        onPlayChannel = onPlayChannel,
                        onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                        pad = pad,
                    )
                }
            }
            // Redesign Lote 2 (v1.50.0): estilo novo — herói do jogo em destaque
            // (ao vivo primeiro) + "Ao vivo agora" (só os ao vivo) ou a lista
            // agrupada POR LIGA; o clássico segue exatamente como era.
            SportsTabViewModel.Section.ALL -> if (newStyle) Column(Modifier.fillMaxSize()) {
                SportsTableSummaryCard(
                    league = ui.leagueFilter?.let { id -> SPORTS_LEAGUES.firstOrNull { it.id == id } },
                    table = ui.tableSummary,
                    loading = ui.tableSummaryLoading,
                    followedTeamsNorm = followedTeamsNorm,
                    onOpenFull = { ui.leagueFilter?.let { onOpenLeague(it) } },
                    pad = pad,
                )
                val visible = if (liveNowOnly) liveGames else liveGames + upcomingGames + finishedGames
                val hero = visible.firstOrNull()
                if (hero != null) {
                    SportsHeroCard(
                        league = hero.first, game = hero.second,
                        followedTeamsNorm = followedTeamsNorm, viewModel = viewModel,
                        onOpenGame = onOpenGame, onPlayChannel = onPlayChannel,
                        onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                        pad = pad,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val rest = if (hero == null) visible else visible.drop(1)
                if (liveNowOnly) {
                    SportsTabGamesList(
                        games = rest,
                        loading = ui.loading,
                        error = ui.error,
                        emptyTitle = "Nenhum jogo ao vivo agora",
                        emptyMessage = "Nenhum jogo ao vivo nas ligas ligadas neste momento.",
                        emptyActionLabel = null,
                        onEmptyAction = null,
                        followedTeamsNorm = followedTeamsNorm,
                        viewModel = viewModel,
                        onOpenGame = onOpenGame,
                        onPlayChannel = onPlayChannel,
                        onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                        pad = pad,
                    )
                } else {
                    SportsLeagueGroupedList(
                        games = rest,
                        loading = ui.loading,
                        error = ui.error,
                        followedTeamsNorm = followedTeamsNorm,
                        viewModel = viewModel,
                        onOpenGame = onOpenGame,
                        onPlayChannel = onPlayChannel,
                        onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                        pad = pad,
                    )
                }
            } else Column(Modifier.fillMaxSize()) {
                SportsTableSummaryCard(
                    league = ui.leagueFilter?.let { id -> SPORTS_LEAGUES.firstOrNull { it.id == id } },
                    table = ui.tableSummary,
                    loading = ui.tableSummaryLoading,
                    followedTeamsNorm = followedTeamsNorm,
                    onOpenFull = { ui.leagueFilter?.let { onOpenLeague(it) } },
                    pad = pad,
                )
                SportsTabGamesList(
                    games = liveGames + upcomingGames + finishedGames,
                    loading = ui.loading,
                    error = ui.error,
                    emptyTitle = "Sem jogos neste dia",
                    emptyMessage = "Nenhum jogo nas ligas ligadas neste dia.",
                    emptyActionLabel = null,
                    onEmptyAction = null,
                    followedTeamsNorm = followedTeamsNorm,
                    viewModel = viewModel,
                    onOpenGame = onOpenGame,
                    onPlayChannel = onPlayChannel,
                    onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                    pad = pad,
                )
            }
            SportsTabViewModel.Section.SEARCH -> Column(Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = query, onValueChange = { viewModel.setQuery(it) }, singleLine = true,
                    placeholder = { Text("Buscar time, liga ou jogo") },
                    leadingIcon = { Icon(Icons.Default.Search, "Buscar", tint = TextTertiary) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 4.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent, unfocusedBorderColor = Border,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                    ),
                )
                Text(
                    "Busca nos jogos do dia (time, liga ou estádio).",
                    color = TextTertiary, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 2.dp),
                )
                SportsTabGamesList(
                    games = searchGames,
                    loading = ui.loading,
                    error = ui.error,
                    emptyTitle = if (query.isBlank()) "Busque um jogo" else "Nada encontrado",
                    emptyMessage = if (query.isBlank()) "Digite um time, uma liga ou um estádio."
                    else "Nenhum jogo do dia combina com \"$query\".",
                    emptyActionLabel = null,
                    onEmptyAction = null,
                    followedTeamsNorm = followedTeamsNorm,
                    viewModel = viewModel,
                    onOpenGame = onOpenGame,
                    onPlayChannel = onPlayChannel,
                    onFixChannel = { league, game -> fixTarget = SportsFixTarget(league, game) },
                    pad = pad,
                )
            }
            SportsTabViewModel.Section.FOLLOWING -> SportsTabFollowingList(
                followedLeagues = followedLeagues,
                followedTeams = followedTeams,
                recordTeamGames = recordTeamGames,
                viewModel = viewModel,
                pad = pad,
            )
            SportsTabViewModel.Section.NETWORKS -> SportsTabNetworksList(
                leagues = enabledLeagues,
                viewModel = viewModel,
                onPlayChannel = onPlayChannel,
                pad = pad,
            )
        }
    }
    if (showLeaguePicker) {
        SportsLeaguePickerDialog(
            enabledIds = ui.enabledLeagueIds,
            followedIds = followedLeagues,
            onToggle = { league, enabled -> viewModel.setLeagueEnabled(league, enabled) },
            onToggleFollow = { league -> viewModel.toggleFollowLeague(league.id) },
            onToggleAll = { viewModel.setAllLeaguesEnabled(it) },
            onDismiss = { showLeaguePicker = false },
        )
    }
    val target = fixTarget
    if (target != null) {
        FixChannelDialog(
            game = target.game,
            networkKeyword = viewModel.matchedNetworkKeyword(target.league),
            channels = ui.channels,
            onSave = { fix ->
                viewModel.saveFix(fix)
                fixTarget = null
            },
            onDismiss = { fixTarget = null },
        )
    }
}

// ── Lista de jogos (Meus / Todos / Buscar) ───────────────────────────────

/**
 * Resumo da tabela da liga filtrada (Lote 2, item 8 — como no print do
 * Nuvio): Top 4 + os times seguidos fora do Top 4, com "Ver tabela ›"
 * abrindo a página da liga. Fora da Libertadores (multi-grupo: o Top 4
 * plano não faz sentido) e sem liga filtrada.
 */
@Composable
private fun SportsTableSummaryCard(
    league: SportsLeague?,
    table: LeagueTable?,
    loading: Boolean,
    followedTeamsNorm: Set<String>,
    onOpenFull: () -> Unit,
    pad: androidx.compose.ui.unit.Dp,
) {
    if (league == null || league.multiGroup) return
    if (loading && table == null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
        return
    }
    val t = table ?: return
    val followedRows = t.rows.filter { normalizeSportsName(it.team) in followedTeamsNorm }
    val shown = (t.rows.take(4) + followedRows).distinctBy { it.rank }
    if (shown.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Tabela — ${t.league.name}", color = TextPrimary, fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onOpenFull) {
                Text("Ver tabela ›", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("#", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center)
            Text("Time", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("P", color = TextTertiary, fontSize = 12.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
            Text("SG", color = TextTertiary, fontSize = 12.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
            Text("Pts", color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
        }
        shown.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Text(row.rank.toString(), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (row.logo.isNotBlank()) AsyncImage(row.logo, row.team, contentScale = ContentScale.Fit, modifier = Modifier.size(20.dp))
                    Text(row.team, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(row.played.toString(), color = TextPrimary, fontSize = 13.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
                Text(if (row.goalDiff > 0) "+${row.goalDiff}" else row.goalDiff.toString(), color = TextPrimary, fontSize = 13.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
                Text(row.points.toString(), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
            }
        }
        Text("Top 4 + os times que você segue", color = TextTertiary, fontSize = 12.sp)
    }
}

// Redesign Lote 2 (v1.50.0): herói do jogo em destaque (referência Arvio TV) —
// gradiente nas cores dos dois times, selo AO VIVO vermelho, placar grande e
// "Assistir" pelo canal resolvido. Só dados reais: enquanto não há placar
// mostra a data/hora (nunca inventa score).
@Composable
private fun SportsHeroCard(
    league: SportsLeague,
    game: LeagueGame,
    followedTeamsNorm: Set<String>,
    viewModel: SportsTabViewModel,
    onOpenGame: (String, String) -> Unit,
    onPlayChannel: (String) -> Unit,
    onFixChannel: (SportsLeague, LeagueGame) -> Unit,
    pad: androidx.compose.ui.unit.Dp,
) {
    val resolved = viewModel.resolveChannel(game, league)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = pad)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        teamColorFor(game.homeTeam).copy(alpha = 0.55f),
                        teamColorFor(game.awayTeam).copy(alpha = 0.35f),
                        BackgroundCard2,
                    ),
                ),
            )
            .clickable { onOpenGame(league.id, game.eventId) }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (game.isLive) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(LiveRed)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        "AO VIVO", color = Color.White, fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp,
                    )
                }
            }
            Text(
                league.name, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (game.isLive && game.clock.isNotBlank()) {
                Text(game.clock, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            HeroTeam(
                team = game.homeTeam, logo = game.homeLogo, score = game.homeScore,
                followed = normalizeSportsName(game.homeTeam) in followedTeamsNorm,
                modifier = Modifier.weight(1f),
                onToggleFollow = { viewModel.toggleFollowTeam(game.homeTeam) },
            )
            val scoreText = if (game.homeScore != null && game.awayScore != null) {
                "${game.homeScore} — ${game.awayScore}"
            } else {
                sportsTabDateTime(game.dateMs)
            }
            Text(
                scoreText, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1.2f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            HeroTeam(
                team = game.awayTeam, logo = game.awayLogo, score = game.awayScore,
                followed = normalizeSportsName(game.awayTeam) in followedTeamsNorm,
                modifier = Modifier.weight(1f),
                onToggleFollow = { viewModel.toggleFollowTeam(game.awayTeam) },
            )
        }
        if (resolved != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                com.aotv.app.ui.common.AotvButton(
                    "Assistir: ${resolved.name}", { onPlayChannel(resolved.id) },
                    icon = Icons.Default.PlayArrow, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY, compact = true,
                )
                // Frente 2 (item 2.2, v1.52.0): jogos da TheSportsDB não têm
                // detalhe na ESPN — sem "Info do jogo" (a folha carregaria
                // dados de outra liga).
                if (!isTsdbLeague(league.id)) {
                    TextButton(onClick = { onOpenGame(league.id, game.eventId) }) {
                        Text("Info do jogo ›", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { onFixChannel(league, game) }) {
                    Text("Corrigir canal", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            TextButton(onClick = { onFixChannel(league, game) }) {
                Text("Não está nos seus canais — corrigir canal", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun HeroTeam(
    team: String,
    logo: String,
    score: Int?,
    followed: Boolean,
    modifier: Modifier = Modifier,
    onToggleFollow: () -> Unit,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (logo.isNotBlank()) {
            AsyncImage(logo, team, contentScale = ContentScale.Fit, modifier = Modifier.size(44.dp))
        }
        Text(
            team, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onToggleFollow, modifier = Modifier.size(28.dp)) {
                Icon(
                    if (followed) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = if (followed) "Deixar de seguir $team" else "Seguir $team",
                    tint = if (followed) Accent else TextTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (score != null) {
                Text(score.toString(), color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

// Redesign Lote 2 (v1.50.0): lista agrupada POR LIGA (referência Arvio TV) —
// um SectionHeader por liga com a contagem, cards do jogo logo abaixo. A
// ordem das ligas preserva a 1ª aparição na lista (que já chega ordenada por
// data: ao vivo → próximos → encerrados).
@Composable
private fun SportsLeagueGroupedList(
    games: List<Pair<SportsLeague, LeagueGame>>,
    loading: Boolean,
    error: String?,
    followedTeamsNorm: Set<String>,
    viewModel: SportsTabViewModel,
    onOpenGame: (String, String) -> Unit,
    onPlayChannel: (String) -> Unit,
    onFixChannel: (SportsLeague, LeagueGame) -> Unit,
    pad: androidx.compose.ui.unit.Dp,
) {
    if (loading && games.isEmpty()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        }
        return
    }
    if (games.isEmpty()) {
        if (error != null) {
            Text(
                error, color = TextSecondary, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 12.dp),
            )
        } else {
            com.aotv.app.ui.common.AotvEmptyState(
                Icons.Default.SportsSoccer, "Sem jogos neste dia",
                "Nenhum jogo das ligas acompanhadas nesta data.",
            )
        }
        return
    }
    val byLeague = remember(games) {
        val out = LinkedHashMap<String, List<Pair<SportsLeague, LeagueGame>>>()
        games.forEach { pair ->
            out[pair.first.id] = (out[pair.first.id] ?: emptyList()) + pair
        }
        out.values.toList()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        byLeague.forEach { group ->
            val league = group.first().first
            item(key = "lg:${league.id}") {
                com.aotv.app.ui.common.SectionHeader(
                    title = "${league.name} (${group.size})",
                    underline = true, compact = true,
                )
            }
            items(group, key = { "game:${it.second.eventId}" }) { (groupLeague, game) ->
                SportsTabGameCard(
                    league = groupLeague, game = game, followedTeamsNorm = followedTeamsNorm,
                    viewModel = viewModel, onOpenGame = onOpenGame,
                    onPlayChannel = onPlayChannel, onFixChannel = onFixChannel,
                    newStyle = true,
                )
            }
        }
    }
}

/**
 * Lista de jogos com cabeçalhos de seção: "Ao vivo agora" primeiro, depois
 * "Próximos jogos" e "Encerrados" por último. A lista chega já ordenada
 * (ao vivo → próximos → encerrados); o cabeçalho entra na transição.
 */
@Composable
private fun SportsTabGamesList(
    games: List<Pair<SportsLeague, LeagueGame>>,
    loading: Boolean,
    error: String?,
    emptyTitle: String,
    emptyMessage: String,
    emptyActionLabel: String?,
    onEmptyAction: (() -> Unit)?,
    followedTeamsNorm: Set<String>,
    viewModel: SportsTabViewModel,
    onOpenGame: (String, String) -> Unit,
    onPlayChannel: (String) -> Unit,
    onFixChannel: (SportsLeague, LeagueGame) -> Unit,
    pad: androidx.compose.ui.unit.Dp,
) {
    if (loading && games.isEmpty()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        }
        return
    }
    val gamesError = error
    if (games.isEmpty()) {
        if (gamesError != null) {
            Text(
                gamesError, color = TextSecondary, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 12.dp),
            )
        } else {
            com.aotv.app.ui.common.AotvEmptyState(
                Icons.Default.SportsSoccer, emptyTitle, emptyMessage,
                action = if (emptyActionLabel != null && onEmptyAction != null) {
                    { com.aotv.app.ui.common.AotvButton(emptyActionLabel, onEmptyAction, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY) }
                } else null,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(games, key = { _, pair -> "game:${pair.second.eventId}" }) { index, (league, game) ->
            val header = when {
                game.isLive && index == 0 -> "Ao vivo agora"
                game.status == GameStatus.SCHEDULED && (index == 0 || games[index - 1].second.isLive) -> "Próximos jogos"
                game.isFinished && (index == 0 || !games[index - 1].second.isFinished) -> "Encerrados"
                else -> null
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (header != null) {
                    com.aotv.app.ui.common.SectionHeader(
                        title = header + if (header == "Ao vivo agora") " (${games.count { it.second.isLive }})" else "",
                        underline = true, compact = true,
                    )
                }
                SportsTabGameCard(
                    league = league, game = game, followedTeamsNorm = followedTeamsNorm,
                    viewModel = viewModel, onOpenGame = onOpenGame,
                    onPlayChannel = onPlayChannel, onFixChannel = onFixChannel,
                )
            }
        }
    }
}

/** Card de um jogo como no print do Nuvio+IPTV: liga + estádio, selo LIVE, logos, placar, período e barra de progresso — só com dados reais. */
@Composable
private fun SportsTabGameCard(
    league: SportsLeague,
    game: LeagueGame,
    followedTeamsNorm: Set<String>,
    viewModel: SportsTabViewModel,
    onOpenGame: (String, String) -> Unit,
    onPlayChannel: (String) -> Unit,
    onFixChannel: (SportsLeague, LeagueGame) -> Unit,
    // Redesign Lote 2 (v1.50.0): estilo novo (Arvio) — selo AO VIVO vermelho
    // com texto branco + "Info do jogo" junto do Assistir.
    newStyle: Boolean = false,
) {
    val resolved = viewModel.resolveChannel(game, league)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            // Lote 2 (v1.47.0, item 8): gradiente nas cores dos times (como
            // no print do Nuvio) — o matiz vem do nome ([teamColorFor]).
            .background(
                Brush.horizontalGradient(
                    listOf(
                        teamColorFor(game.homeTeam).copy(alpha = 0.28f),
                        teamColorFor(game.awayTeam).copy(alpha = 0.16f),
                        BackgroundCard2,
                    ),
                ),
            )
            .clickable { onOpenGame(league.id, game.eventId) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (game.isLive) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (newStyle) LiveRed else Accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        "AO VIVO",
                        color = if (newStyle) Color.White else TextPrimary,
                        fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
            Text(league.name, color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (game.venue.isNotBlank()) {
                Text(game.venue, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        val statusText = when {
            game.isFinished -> "Fim de jogo"
            game.status == GameStatus.SCHEDULED -> sportsTabDateTime(game.dateMs)
            game.clock.isNotBlank() -> game.clock
            else -> ""
        }
        if (statusText.isNotBlank()) {
            Text(statusText, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        SportsTabTeamRow(
            team = game.homeTeam, logo = game.homeLogo, score = game.homeScore,
            followed = normalizeSportsName(game.homeTeam) in followedTeamsNorm,
            onToggleFollow = { viewModel.toggleFollowTeam(game.homeTeam) },
        )
        SportsTabTeamRow(
            team = game.awayTeam, logo = game.awayLogo, score = game.awayScore,
            followed = normalizeSportsName(game.awayTeam) in followedTeamsNorm,
            onToggleFollow = { viewModel.toggleFollowTeam(game.awayTeam) },
        )
        // Barra de progresso: minuto do relógio / 90 — SÓ futebol. NFL/NBA/
        // NHL/MLB têm períodos, não minuto: sem barra (o relógio da ESPN,
        // "Q3 8:12" etc., já aparece como texto acima).
        val progress = if (game.isLive && league.espnSport == "soccer") sportsLiveProgress(game.clock) else null
        if (progress != null) {
            com.aotv.app.ui.common.ProgressBar(progress, Modifier.fillMaxWidth(), height = 4.dp, fillColor = Accent)
        }
        if (resolved != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                com.aotv.app.ui.common.AotvButton(
                    "Assistir: ${resolved.name}", { onPlayChannel(resolved.id) },
                    icon = Icons.Default.PlayArrow, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY, compact = true,
                )
                // Frente 2 (item 2.2, v1.52.0): jogos da TheSportsDB não têm
                // detalhe na ESPN — sem "Info do jogo".
                if (newStyle && !isTsdbLeague(league.id)) {
                    TextButton(onClick = { onOpenGame(league.id, game.eventId) }) {
                        Text("Info do jogo ›", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { onFixChannel(league, game) }) {
                    Text("Corrigir canal", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            TextButton(onClick = { onFixChannel(league, game) }) {
                Text("Não está nos seus canais — corrigir canal", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SportsTabTeamRow(
    team: String,
    logo: String,
    score: Int?,
    followed: Boolean,
    onToggleFollow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onToggleFollow, modifier = Modifier.size(32.dp)) {
            Icon(
                if (followed) Icons.Default.Star else Icons.Default.StarBorder,
                if (followed) "Deixar de seguir $team" else "Seguir $team",
                tint = if (followed) Accent else TextTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (logo.isNotBlank()) AsyncImage(logo, team, contentScale = ContentScale.Fit, modifier = Modifier.size(26.dp))
        Text(team, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        // Lote 2 (v1.47.0, item 8): placar maior (18sp → 24sp, como no print).
        if (score != null) Text(score.toString(), color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
    }
}

// ── Seguindo ───────────────────────────────────────────────────────────────

/** Ligas e times seguidos + o aviso honesto sobre o alcance dos alertas. */
@Composable
private fun SportsTabFollowingList(
    followedLeagues: List<String>,
    followedTeams: List<String>,
    recordTeamGames: List<String>,
    viewModel: SportsTabViewModel,
    pad: androidx.compose.ui.unit.Dp,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "follow-leagues-header") {
            com.aotv.app.ui.common.SectionHeader(title = "Ligas seguidas", underline = true, compact = true)
        }
        if (followedLeagues.isEmpty()) {
            item(key = "follow-leagues-empty") {
                Text("Nenhuma liga seguida ainda — siga uma liga no seletor de ligas.", color = TextTertiary, fontSize = 14.sp)
            }
        } else {
            items(followedLeagues, key = { "follow-league:$it" }) { leagueId ->
                val league = SPORTS_LEAGUES.firstOrNull { it.id == leagueId }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        league?.name ?: leagueId, color = TextPrimary, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { viewModel.toggleFollowLeague(leagueId) }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Delete, "Deixar de seguir", tint = TextTertiary)
                    }
                }
            }
        }
        item(key = "follow-teams-header") {
            com.aotv.app.ui.common.SectionHeader(title = "Times seguidos", underline = true, compact = true)
        }
        if (followedTeams.isEmpty()) {
            item(key = "follow-teams-empty") {
                Text("Nenhum time seguido ainda — toque na estrela de um time num jogo.", color = TextTertiary, fontSize = 14.sp)
            }
        } else {
            items(followedTeams, key = { "follow-team:$it" }) { team ->
                // Lote 20 (v1.30.0): "Gravar jogos" — com ele ligado, o jogo
                // do time é gravado sozinho quando passa num canal do guia.
                val recordOn = recordTeamGames.any { normalizeSportsName(it) == normalizeSportsName(team) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BackgroundCard2)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        team, color = TextPrimary, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    com.aotv.app.ui.common.FilterChipPill(
                        "Gravar jogos", recordOn, { viewModel.toggleRecordTeamGames(team) },
                    )
                    IconButton(onClick = { viewModel.toggleFollowTeam(team) }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Delete, "Deixar de seguir", tint = TextTertiary)
                    }
                }
            }
        }
        item(key = "follow-alerts-note") {
            Text(
                "Alertas: o vigia (a cada 15 min) avisa placar, fim de jogo e o início dos jogos das ligas seguidas — vale p/ os times seguidos dentro dessas ligas. Time seguido numa liga não seguida não gera alerta. Gravar jogos: com o botão ligado, o jogo do time é gravado sozinho quando passa num canal do guia (Downloads → Gravações).",
                color = TextTertiary, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }
}

// ── Redes ──────────────────────────────────────────────────────────────────

// Frente 2 (item 2.5, v1.52.0) — Redes por MARCA (independente de liga):
// DAZN, beIN, TNT Sports... com até 6 canais por marca, quando a playlist
// do usuário tem o canal. Palavras-chave por marca casam com nome do canal
// + grupo, normalizados — nada embutido de fonte: só organiza o que o
// usuário já tem.
private data class SportsBrand(val label: String, val keywords: List<String>)

private val SPORTS_BRANDS = listOf(
    SportsBrand("DAZN", listOf("dazn")),
    SportsBrand("beIN Sports", listOf("bein")),
    SportsBrand("TNT Sports", listOf("tnt")),
    SportsBrand("Eurosport", listOf("eurosport")),
    SportsBrand("ESPN", listOf("espn")),
    SportsBrand("Premiere", listOf("premiere")),
    SportsBrand("SporTV", listOf("sportv", "spor tv")),
    SportsBrand("Globo", listOf("globo")),
    SportsBrand("CazéTV", listOf("caze")),
    SportsBrand("Band", listOf("band")),
    SportsBrand("Record", listOf("record")),
    SportsBrand("Sport TV", listOf("sport tv", "sporttv")),
    SportsBrand("Sky Sports", listOf("sky")),
)

/** Canais da playlist do usuário de UMA marca (até 6 — nunca inventados). */
private fun sportsBrandChannels(brand: SportsBrand, channels: List<LiveChannel>): List<LiveChannel> {
    val keys = brand.keywords.map { normalizeSportsName(it) }.filter { it.isNotBlank() }
    return channels.filter { c ->
        val hay = normalizeSportsName(c.name + " " + c.group)
        keys.any { it in hay }
    }.distinctBy { it.id }.take(6)
}

/** Tiles das marcas com canais na playlist; tocar num tile abre os canais dele. */
@Composable
private fun SportsBrandTilesRow(
    viewModel: SportsTabViewModel,
    onPlayChannel: (String) -> Unit,
) {
    val channels = viewModel.ui.collectAsStateWithLifecycle().value.channels
    val brandsWithChannels = remember(channels) {
        SPORTS_BRANDS.map { it to sportsBrandChannels(it, channels) }.filter { it.second.isNotEmpty() }
    }
    if (brandsWithChannels.isEmpty()) return
    var selectedBrand by remember(channels) { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(brandsWithChannels, key = { "brand:${it.first.label}" }) { (brand, list) ->
                val selected = selectedBrand == brand.label
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Accent else BackgroundCard2)
                        .clickable { selectedBrand = if (selected) null else brand.label }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        brand.label,
                        color = if (selected) com.aotv.app.ui.theme.TextPrimary else TextPrimary,
                        fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "${list.size}",
                        color = if (selected) com.aotv.app.ui.theme.TextPrimary else TextSecondary,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        selectedBrand?.let { label ->
            brandsWithChannels.firstOrNull { it.first.label == label }?.let { (_, list) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.forEach { channel ->
                        SportsTabNetworkRow(channel, onPlay = { onPlayChannel(channel.id) })
                    }
                }
            }
        }
    }
}

/** League Networks por liga: canal de cada liga, ou "sem canal mapeado". */
@Composable
private fun SportsTabNetworksList(
    leagues: List<SportsLeague>,
    viewModel: SportsTabViewModel,
    onPlayChannel: (String) -> Unit,
    pad: androidx.compose.ui.unit.Dp,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Frente 2 (item 2.5, v1.52.0): fileira de marcas (DAZN, beIN...) —
        // independente de liga; some quando a playlist não tem canal de marca.
        item(key = "brands-header") {
            com.aotv.app.ui.common.SectionHeader(title = "Redes por marca", underline = true, compact = true)
        }
        item(key = "brands-row") {
            SportsBrandTilesRow(viewModel, onPlayChannel)
        }
        item(key = "networks-header") {
            com.aotv.app.ui.common.SectionHeader(title = "Por liga", underline = true, compact = true)
        }
        if (leagues.isEmpty()) {
            item(key = "networks-none") {
                Text("Nenhuma liga ligada — ligue ao menos uma no seletor de ligas.", color = TextTertiary, fontSize = 14.sp)
            }
        }
        leagues.forEach { league ->
            item(key = "net-league:${league.id}") {
                com.aotv.app.ui.common.SectionHeader(title = league.name, underline = true, compact = true)
            }
            val channels = viewModel.networkChannels(league)
            if (channels.isEmpty()) {
                item(key = "net-empty:${league.id}") {
                    Text("Sem canal mapeado — nenhum canal das suas listas passa esta liga.", color = TextTertiary, fontSize = 14.sp)
                }
            } else {
                // Lote 21 (v1.31.0): dedup por id — dois canais com o mesmo
                // id (listas sobrepostas) quebravam a LazyColumn com
                // "Key net:... was already used" (crash da v1.25.0).
                val uniqueChannels = channels.distinctBy { it.id }
                items(uniqueChannels, key = { "net:${it.id}" }) { channel ->
                    SportsTabNetworkRow(channel, onPlay = { onPlayChannel(channel.id) })
                }
            }
        }
    }
}

@Composable
private fun SportsTabNetworkRow(channel: LiveChannel, onPlay: () -> Unit) {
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

// ── Seletor de ligas ───────────────────────────────────────────────────────

/**
 * "Escolher ligas": as ligas que o app REALMENTE conhece (85, da ESPN), com
 * busca dentro do seletor e ligar/desligar em massa. Persistido em
 * PlatformPrefs (`sports_tab_leagues_v1` — null = todas ligadas).
 * A estrela de cada linha SEGUE a liga (Lote 18, item 9 — antes não
 * havia como seguir liga nenhuma: alimenta "Meus esportes" e "Seguindo").
 */
@Composable
private fun SportsLeaguePickerDialog(
    enabledIds: List<String>,
    followedIds: List<String>,
    onToggle: (SportsLeague, Boolean) -> Unit,
    onToggleFollow: (SportsLeague) -> Unit,
    onToggleAll: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val needle = normalizeSportsName(query.trim())
    val filtered = remember(needle) {
        if (needle.isBlank()) SPORTS_LEAGUES
        else SPORTS_LEAGUES.filter { normalizeSportsName(it.name).contains(needle) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.aotv.app.ui.theme.BackgroundCard,
        title = { Text("Escolher ligas", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = { onToggleAll(true) }) {
                        Text("Ligar todas", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { onToggleAll(false) }) {
                        Text("Desligar todas", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Buscar liga") },
                    leadingIcon = { Icon(Icons.Default.Search, "Buscar", tint = TextTertiary) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent, unfocusedBorderColor = Border,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                    ),
                )
                Text(
                    "${enabledIds.size} de ${SPORTS_LEAGUES.size} ligas ligadas · ${SPORTS_LEAGUES.size} ligas disponíveis",
                    color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { league ->
                        val enabled = league.id in enabledIds
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { onToggle(league, !enabled) }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Checkbox(
                                checked = enabled,
                                onCheckedChange = { checked -> onToggle(league, checked) },
                            )
                            Text(league.name, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { onToggleFollow(league) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (league.id in followedIds) Icons.Default.Star else Icons.Default.StarBorder,
                                    if (league.id in followedIds) "Deixar de seguir ${league.name}" else "Seguir ${league.name}",
                                    tint = if (league.id in followedIds) Accent else TextTertiary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "no-league") {
                            Text(
                                "Nenhuma liga com esse nome — o app só conhece ${SPORTS_LEAGUES.size} ligas da ESPN.",
                                color = TextTertiary, fontSize = 14.sp, modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fechar", color = Accent, fontWeight = FontWeight.Bold) }
        },
    )
}
