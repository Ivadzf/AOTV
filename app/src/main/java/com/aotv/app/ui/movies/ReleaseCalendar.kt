package com.aotv.app.ui.movies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.remote.MovieReleaseCache
import com.aotv.app.data.remote.SeriesDetailCache
import com.aotv.app.data.remote.TrackerShowsCache
import com.aotv.app.data.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Calendário de lançamentos (Lote v1.47.3) — tela mês/semana do que o perfil
 * acompanha: Minha Lista + histórico (Continuar assistindo) + avisos manuais
 * pedidos no detalhe do título.
 *
 * Datas (nunca inventadas):
 * - séries: `next_episode_to_air` / `last_episode_to_air` do TMDB (o mesmo
 *   dado e as mesmas regras do Calendário da Biblioteca — [calendarEntriesOf]);
 * - filmes: a data de lançamento do TMDB (`release_date` do `movie/{id}`),
 *   SÓ quando ainda vai lançar — ver [movieEntryOf].
 *
 * O aviso é renovado a cada 6 h (mesmo TTL dos caches de detalhe): abrir a
 * tela antes disso reusa a carga anterior.
 */

/** Dia do mês com as linhas que caem nele. */
data class CalendarDayCell(
    val date: LocalDate,
    /** false = dia de outro mês que preenche a 1ª/última semana (cinza na grade). */
    val inMonth: Boolean,
    val entries: List<CalendarEntry>,
) {
    val isToday: Boolean get() = date == LocalDate.now()
    /** true = algum lançamento FUTURO (estreia) cai neste dia. */
    val hasPremiere: Boolean get() = entries.any { !it.isLastAired }
}

/** Semana da grade do mês: 7 dias, domingo → sábado. */
data class CalendarWeekCell(val days: List<CalendarDayCell>)

/** Rótulo do mês: "novembro de 2026" (capitalizado p/ o cabeçalho). */
internal fun monthLabel(date: LocalDate): String {
    val s = date.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale("pt", "BR"))
    return s.replaceFirstChar { it.uppercase() } + " de " + date.year
}

/** Agrupa as linhas por dia (no fuso [zone]). */
internal fun groupEntriesByDay(entries: List<CalendarEntry>, zone: ZoneId): Map<LocalDate, List<CalendarEntry>> =
    entries.groupBy { Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate() }

/**
 * Grade do mês: semanas de 7 dias começando no domingo (padrão BR).
 * Os dias de fora do mês entram para a grade fechar (são só cenário).
 */
internal fun monthGrid(year: Int, month: Int, byDay: Map<LocalDate, List<CalendarEntry>>): List<CalendarWeekCell> {
    val first = LocalDate.of(year, month, 1)
    // ISO: segunda = 1 … domingo = 7 → domingo começa a semana (offset 0).
    val offset = (first.dayOfWeek.value % 7).toLong()
    val length = first.lengthOfMonth().toLong()
    val weeks = (((offset + length) + 6) / 7).toInt()
    val out = ArrayList<CalendarWeekCell>(weeks)
    for (w in 0 until weeks) {
        val days = (0 until 7).map { d ->
            val date = first.minusDays(offset).plusDays((w * 7 + d).toLong())
            CalendarDayCell(date, date.monthValue == month, byDay[date].orEmpty())
        }
        out += CalendarWeekCell(days)
    }
    return out
}

/** Faixa de 7 dias (visão semana) da semana do dia selecionado. */
internal fun weekStrip(center: LocalDate, byDay: Map<LocalDate, List<CalendarEntry>>): List<CalendarDayCell> {
    // Semana do dia selecionado: domingo → sábado.
    val start = center.minusDays(((center.dayOfWeek.value % 7)).toLong())
    return (0 until 7).map { d ->
        val date = start.plusDays(d.toLong())
        CalendarDayCell(date, true, byDay[date].orEmpty())
    }
}

/**
 * Lançamentos do dia que o perfil pediu p/ ser avisado: as linhas de [today]
 * (no fuso [zone]) que NÃO são "foi ao ar" e cujo título tem o toggle
 * "Avisar" do detalhe ligado (pref `calendar_manual_v1` — é esse toggle que
 * o aviso em 2º plano respeita; Minha Lista/histórico entram na tela, não
 * na notificação).
 */
internal fun releasesDueToday(
    entries: List<CalendarEntry>,
    manualKeys: Set<String>,
    today: LocalDate,
    zone: ZoneId,
): List<CalendarEntry> =
    groupEntriesByDay(entries, zone)[today].orEmpty()
        .filter { !it.isLastAired && manualReminderKey(it) in manualKeys }

/** Chave do aviso manual de uma linha: "MOVIE:<id>" (filme) ou "SERIES:<id>" (série). */
internal fun manualReminderKey(entry: CalendarEntry): String =
    (if (entry.isMovie) "MOVIE" else "SERIES") + ":" + entry.tmdbId

/**
 * Chave de "já avisado" de um lançamento (MESMO registro de já avisado dos
 * lembretes — [com.aotv.app.data.recordings.RecordingStore]): a data entra na
 * chave, então repetir a rodada no mesmo dia não notifica 2x, e um próximo
 * episódio novo (data diferente) avisa de novo.
 */
internal fun releaseNotifyKey(entry: CalendarEntry): String =
    "rel:${manualReminderKey(entry)}:${entry.season}:${entry.episode}:${entry.airDate}"

/**
 * Carrega as linhas do calendário (Lote v1.47.4): a lógica era do ViewModel
 * e virou carregador próprio p/ que a TELA e o trabalho periódico de 2º
 * plano ([com.aotv.app.data.recordings.ReleaseCalendarWorker]) usem o MESMO
 * carregador e os MESMOS caches de 6 h — o que o 2º plano buscou, a tela
 * reusa, e vice-versa.
 *
 * Sem [force], devolve a carga anterior quando ela ainda está fresca (6 h)
 * ou quando o conjunto de títulos não mudou: navegar de volta p/ a tela não
 * refaz 60 chamadas ao TMDB. null = nada novo a mostrar (a carga anterior
 * ainda não existe).
 */
@Singleton
class ReleaseCalendarLoader @Inject constructor(
    private val library: LibraryRepository,
    private val prefs: PlatformPrefs,
    private val seriesDetailCache: SeriesDetailCache,
    private val movieReleaseCache: MovieReleaseCache,
    private val trackerShows: TrackerShowsCache,
) {

    /** Carga pronta: as linhas ordenadas e se o perfil acompanha algum título. */
    data class Loaded(
        val entries: List<CalendarEntry>,
        val hasTitles: Boolean,
    )

    private var lastLoadAt = 0L
    private var lastKey = ""
    private var last: Loaded? = null

    suspend fun load(force: Boolean = false, now: Long = System.currentTimeMillis()): Loaded? {
        val stale = now - lastLoadAt > SeriesDetailCache.TTL_MS
        if (!force && !stale) return last
        val watchlistNow = library.watchlist().first()
        val recentNow = library.recentlyPlayed().first()
        val tracker = if (prefs.calendarAutoAddTrackers) trackerShows.get(force) else emptyList()
        val manual = prefs.calendarManual
        val knownIds = (watchlistNow.map { it.tmdbId } + recentNow.map { it.tmdbId }).toSet()
        val manualSeries = manual.mapNotNull { k ->
            k.split(":").takeIf { it.size == 2 && it[0] == "SERIES" }?.get(1)?.toIntOrNull()
        }.filter { it !in knownIds }
        val manualMovies = manual.mapNotNull { k ->
            k.split(":").takeIf { it.size == 2 && it[0] == "MOVIE" }?.get(1)?.toIntOrNull()
        }.filter { it !in knownIds }
        val series = (recentNow.filter { it.type == "SERIES" }.map { Triple(it.tmdbId, it.title, it.posterUrl) } +
            watchlistNow.filter { it.type == "SERIES" }.map { Triple(it.tmdbId, it.title, it.posterUrl) } +
            tracker + manualSeries.map { Triple(it, "", "") })
            .distinctBy { it.first }
            .filterNot { prefs.isSeriesDropped(it.first) }
            .take(CALENDAR_MAX_SERIES)
        val movies = (recentNow.filter { it.type == "MOVIE" }.map { Triple(it.tmdbId, it.title, it.posterUrl) } +
            watchlistNow.filter { it.type == "MOVIE" }.map { Triple(it.tmdbId, it.title, it.posterUrl) } +
            manualMovies.map { Triple(it, "", "") })
            .distinctBy { it.first }
            .take(CALENDAR_MAX_TITLES)
        val key = series.joinToString(",") { "s${it.first}" } + "|" + movies.joinToString(",") { "m${it.first}" }
        if (key == lastKey && !force) return last
        lastKey = key
        if (series.isEmpty() && movies.isEmpty()) {
            last = Loaded(emptyList(), false)
            return last
        }
        val entries = coroutineScope {
            val seriesEntries = series.map { (id, title, poster) ->
                async {
                    val d = seriesDetailCache.get(id) ?: return@async emptyList<CalendarEntry>()
                    val last = d.lastEpisodeToAir
                    val seen = last != null && library.isEpisodeWatched(id, last.season, last.episode)
                    calendarEntriesOf(id, title.ifBlank { d.name }, poster, d, seen, now)
                }
            }
            val movieEntries = movies.map { (id, title, poster) ->
                async {
                    val d = movieReleaseCache.get(id) ?: return@async emptyList<CalendarEntry>()
                    listOfNotNull(
                        movieEntryOf(
                            id,
                            title.ifBlank { d.title ?: d.name.orEmpty() },
                            poster.ifBlank {
                                if (d.posterPath != null) "https://image.tmdb.org/t/p/w342${d.posterPath}" else ""
                            },
                            d.releaseDate ?: "",
                            now,
                        ),
                    )
                }
            }
            (seriesEntries + movieEntries).awaitAll().flatten()
        }
        lastLoadAt = System.currentTimeMillis()
        last = Loaded(
            entries = sortCalendarEntries(entries),
            hasTitles = series.isNotEmpty() || movies.isNotEmpty(),
        )
        return last
    }
}

@HiltViewModel
class ReleaseCalendarViewModel @Inject constructor(
    private val loader: ReleaseCalendarLoader,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = false,
        val entries: List<CalendarEntry> = emptyList(),
        /** O perfil acompanha algum título (senão a tela orienta a salvar/avisar). */
        val hasTitles: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * Carrega as linhas (via [ReleaseCalendarLoader] — o mesmo do 2º plano).
     * A guarda de "já carregando" continua: o [load] é chamado pela tela a cada
     * recomposição observável, e uma carga em curso não deve recomeçar.
     */
    fun load(force: Boolean = false) {
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true)
        viewModelScope.launch {
            val r = loader.load(force)
            if (r == null) {
                _state.value = _state.value.copy(loading = false)
            } else {
                _state.value = UiState(loading = false, entries = r.entries, hasTitles = r.hasTitles)
            }
        }
    }
}

/** Teto de filmes consultados por carga do calendário (o mesmo critério das séries). */
const val CALENDAR_MAX_TITLES = 30
