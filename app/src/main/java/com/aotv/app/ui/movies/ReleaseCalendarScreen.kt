package com.aotv.app.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.domain.model.MediaType
import com.aotv.app.ui.common.FilterChipPill
import com.aotv.app.ui.theme.Accent
import com.aotv.app.ui.theme.Background
import com.aotv.app.ui.theme.BackgroundCard
import com.aotv.app.ui.theme.Gold
import com.aotv.app.ui.theme.SoraFontFamily
import com.aotv.app.ui.theme.TextPrimary
import com.aotv.app.ui.theme.TextSecondary
import com.aotv.app.ui.theme.TextTertiary
import java.time.LocalDate
import java.time.ZoneId

/**
 * Calendário de lançamentos (Lote v1.47.3): visão MÊS (grade com 7 colunas,
 * domingo → sábado) e SEMANA (faixa de 7 dias), com as estreias e episódios
 * do que o perfil acompanha. Tocar num lançamento abre o título.
 */
@Composable
fun ReleaseCalendarScreen(
    onBack: () -> Unit,
    onOpenTitle: (com.aotv.app.domain.model.MovieItem) -> Unit,
    vm: ReleaseCalendarViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.load() }
    var weekMode by remember { mutableStateOf(false) }
    var monthAnchor by remember { mutableStateOf(LocalDate.now()) }
    var selected by remember { mutableStateOf(LocalDate.now()) }
    val zone = ZoneId.systemDefault()
    val byDay = remember(state.entries, zone) { groupEntriesByDay(state.entries, zone) }
    val today = remember(state.entries) { todayMs() }
    val dayEntries = byDay[selected].orEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .background(Background)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Voltar", tint = TextPrimary)
            }
            Text(
                "Calendário",
                fontFamily = SoraFontFamily, fontWeight = FontWeight.ExtraBold,
                fontSize = 20.sp, color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (state.entries.isNotEmpty()) {
                IconButton(onClick = { vm.load(force = true) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Atualizar datas", tint = TextTertiary)
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChipPill("Mês", !weekMode, onClick = { weekMode = false })
            FilterChipPill("Semana", weekMode, onClick = { weekMode = true })
        }
        Spacer(Modifier.height(8.dp))

        if (state.loading && state.entries.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Buscando datas…", color = TextTertiary, fontSize = 14.sp)
            }
        } else if (!state.hasTitles) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Nada acompanhado ainda. Salve títulos na Minha Lista, assista algo " +
                        "(vai para o histórico) ou toque no calendário no detalhe de um título " +
                        "que ainda vai lançar.",
                    color = TextTertiary, fontSize = 14.sp, lineHeight = 20.sp,
                )
            }
        } else if (weekMode) {
            DayRow(weekStrip(selected, byDay), selected, onSelect = { selected = it })
            DayEntries(dayEntries, today, onOpenTitle)
        } else {
            MonthHeader(
                monthAnchor,
                onPrev = { monthAnchor = monthAnchor.minusMonths(1) },
                onNext = { monthAnchor = monthAnchor.plusMonths(1) },
                onToday = { monthAnchor = LocalDate.now(); selected = LocalDate.now() },
            )
            MonthGrid(monthAnchor, byDay, selected, onSelect = { selected = it })
            Spacer(Modifier.height(8.dp))
            Text(
                "Dia ${selected.dayOfMonth}/${selected.monthValue}",
                color = TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            DayEntries(dayEntries, today, onOpenTitle)
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Cabeçalho do mês: ‹ novembro de 2026 › + Hoje. */
@Composable
private fun MonthHeader(month: LocalDate, onPrev: () -> Unit, onNext: () -> Unit, onToday: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Mês anterior", tint = TextPrimary)
        }
        Text(
            monthLabel(month),
            color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            "Hoje", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onToday)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        IconButton(onClick = onNext) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Próximo mês", tint = TextPrimary)
        }
    }
}

/** Grade do mês: semanas de 7 dias, com os pontos dos lançamentos. */
@Composable
private fun MonthGrid(
    month: LocalDate,
    byDay: Map<LocalDate, List<CalendarEntry>>,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    val weeks = remember(month, byDay) { monthGrid(month.year, month.monthValue, byDay) }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("D", "S", "T", "Q", "Q", "S", "S").forEach { d ->
                Text(
                    d, color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        weeks.forEach { week ->
            DayRow(week.days, selected, onSelect)
        }
    }
}

/** Uma fileira de dias (grade do mês ou faixa da semana). */
@Composable
private fun DayRow(days: List<CalendarDayCell>, selected: LocalDate, onSelect: (LocalDate) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days.forEach { day ->
            val hasEntries = day.entries.isNotEmpty()
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            day.date == selected && day.inMonth -> BackgroundCard.copy(alpha = 1f)
                            else -> androidx.compose.ui.graphics.Color.Transparent
                        },
                    )
                    .clickable(enabled = day.inMonth, role = Role.Button, onClick = { onSelect(day.date) })
                    .padding(vertical = 6.dp),
            ) {
                Text(
                    "${day.date.dayOfMonth}",
                    color = when {
                        !day.inMonth -> TextTertiary.copy(alpha = 0.4f)
                        day.date == selected -> Accent
                        day.date == LocalDate.now() -> Gold
                        else -> TextPrimary
                    },
                    fontSize = 14.sp, fontWeight = if (day.date == selected) FontWeight.ExtraBold else FontWeight.Normal,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                if (hasEntries) {
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        day.entries.take(3).forEach { e ->
                            Box(
                                Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (e.isLastAired) TextTertiary else Accent),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** Linhas do dia selecionado (estreias e episódios). */
@Composable
private fun DayEntries(entries: List<CalendarEntry>, todayMs: Long, onOpenTitle: (com.aotv.app.domain.model.MovieItem) -> Unit) {
    if (entries.isEmpty()) {
        Text(
            "Nenhum lançamento neste dia.",
            color = TextTertiary, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        return
    }
    entries.forEach { e ->
        val aired = e.isAired(todayMs)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(BackgroundCard)
                .clickable(role = Role.Button) {
                    onOpenTitle(
                        com.aotv.app.domain.model.MovieItem(
                            tmdbId = e.tmdbId,
                            embedId = "",
                            title = e.title,
                            overview = "",
                            posterUrl = e.posterUrl,
                            backdropUrl = "",
                            year = e.airDate.take(4),
                            rating = 0.0,
                            type = if (e.isMovie) MediaType.MOVIE else MediaType.SERIES,
                        ),
                    )
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                Icons.Default.CalendarMonth, null,
                tint = if (aired) TextTertiary else Accent,
                modifier = Modifier.size(24.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    e.title,
                    color = if (aired) TextSecondary else TextPrimary,
                    fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(e.describe(), color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp)
            }
            Text(
                e.dateLabel(todayMs),
                color = if (aired) TextTertiary else Accent,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
