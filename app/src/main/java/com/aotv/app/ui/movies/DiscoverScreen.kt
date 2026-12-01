package com.aotv.app.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.LocalMovies
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.domain.model.MovieItem
import com.aotv.app.ui.common.FilterChipPill
import com.aotv.app.ui.common.GlassCircleButton
import com.aotv.app.ui.common.AotvEmptyState
import com.aotv.app.ui.common.MediaPosterCard
import com.aotv.app.ui.common.topInsetsPadding
import com.aotv.app.ui.theme.*

/**
 * Página "Descobrir": o usuário monta a busca do jeito dele (tipo, ordenação, gêneros,
 * classificação indicativa, nota e ano) e rola uma lista infinita.
 *
 * Serve celular E TV com o mesmo código: FilterChipPill e MediaPosterCard já reagem a foco
 * de D-pad (borda branca + escala), então não precisa de uma segunda tela só pra TV.
 * [columns] é o único ajuste, a TV cabe mais pôster por linha.
 */
@Composable
fun DiscoverScreen(
    onItemClick: (MovieItem) -> Unit,
    onBack: () -> Unit,
    columns: Int = 3,
    viewModel: DiscoverViewModel = hiltViewModel(),
    // Lote 25 (v1.35.0) — Frente D: entradas p/ Streaming (item 10) e Vídeos grátis (item 11).
    onStreamingClick: () -> Unit = {},
    onFreeVideosClick: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    // Filtros começam abertos. Depois de escolher, o usuário fecha e sobra tela pro resultado.
    var filtersOpen by rememberSaveable { mutableStateOf(true) }
    var catalogPicker by rememberSaveable { mutableStateOf(false) }

    // Scroll infinito: pede a próxima página quando falta pouco pro fim.
    val nearEnd by remember {
        derivedStateOf {
            val li = gridState.layoutInfo
            val total = li.totalItemsCount
            val last = li.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - (columns * 2)
        }
    }
    LaunchedEffect(nearEnd) { if (nearEnd) viewModel.loadMore() }
    // Filtro novo volta pro topo, senão o usuário fica no meio de uma lista que mudou.
    LaunchedEffect(state.loading) { if (state.loading) runCatching { gridState.scrollToItem(0) } }

    Column(Modifier.fillMaxSize().background(Background)) {
        DiscoverTopBar(
            total = state.totalResults,
            filterCount = state.activeFilterCount,
            filtersOpen = filtersOpen,
            onToggleFilters = { filtersOpen = !filtersOpen },
            onClear = { viewModel.clearFilters() },
            onBack = onBack,
        )

        // Seletor de catálogo (Lote 14): só aparece quando há catálogo de addon disponível.
        // Sem addon ligado (ou perfil infantil), nem existe — o Descobrir fica só no TMDB.
        if (state.catalogs.isNotEmpty() && !state.isKidsProfile) {
            CatalogBar(
                label = state.catalogLabel,
                onPick = { catalogPicker = true },
            )
        }
        if (catalogPicker) {
            CatalogPickerDialog(
                state = state,
                onPick = { viewModel.selectCatalog(it); catalogPicker = false },
                onDismiss = { catalogPicker = false },
            )
        }

        // Lote 25 (v1.35.0) — Frente D: entradas p/ Streaming (item 10) e
        // Vídeos grátis (item 11). Só no celular (a TV usa TvDiscoverScreen).
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DiscoverEntryButton("Streaming", Modifier.weight(1f), onClick = onStreamingClick)
            DiscoverEntryButton("Vídeos grátis", Modifier.weight(1f), onClick = onFreeVideosClick)
        }

        LazyVerticalGrid(
            // Celular em pé 3 colunas, tela larga cabe mais (pôster de 112dp ou mais).
            columns = GridCells.Adaptive(com.aotv.app.ui.common.posterWidth()),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = com.aotv.app.ui.common.pagePadding(), end = com.aotv.app.ui.common.pagePadding(), bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                if (filtersOpen) FiltersPanel(state, viewModel)
                else ActiveFiltersBar(state, viewModel)
            }

            when {
                state.loading -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 3.dp)
                    }
                }

                state.connectionError -> item(span = { GridItemSpan(maxLineSpan) }) {
                    AotvEmptyState(
                        icon = Icons.Outlined.LocalMovies,
                        title = "Catálogo vazio",
                        message = "Confira a conexão ou escolha outro catálogo",
                    )
                }

                state.emptyCatalog -> item(span = { GridItemSpan(maxLineSpan) }) {
                    AotvEmptyState(
                        icon = Icons.Outlined.LocalMovies,
                        title = "Catálogo vazio",
                        message = "Esse catálogo não trouxe títulos com o filtro escolhido. Tente outro filtro ou outro catálogo.",
                    )
                }

                state.noTmdbMatch -> item(span = { GridItemSpan(maxLineSpan) }) {
                    AotvEmptyState(
                        icon = Icons.Outlined.LocalMovies,
                        title = "Sem par no TMDB",
                        message = "Os títulos desse catálogo não existem no TMDB, o que é comum em catálogo de anime",
                    )
                }

                state.items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    AotvEmptyState(
                        icon = Icons.Outlined.LocalMovies,
                        title = "Nada com esses filtros",
                        message = "Tire alguma condição e tente de novo. Gênero somado a nota alta e ano fechado costuma zerar a lista.",
                    )
                }

                else -> {
                    items(state.items, key = { it.tmdbId }) { item ->
                        DiscoverPoster(item, onClick = { onItemClick(item) })
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Com o painel fechado, mostra em chips o que está filtrando agora. Tocar num chip remove
 * aquele filtro. Sem isso o usuário fecharia o painel e perderia de vista o que aplicou.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ActiveFiltersBar(state: DiscoverViewModel.UiState, vm: DiscoverViewModel) {
    // Catálogo de addon: os chips ativos são os filtros do addon (tocar volta o
    // obrigatório p/ a 1ª opção e limpa o opcional).
    if (state.selectedCatalog != null) {
        if (state.activeFilterCount == 0) { Spacer(Modifier.height(2.dp)); return }
        FlowRow(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.selectedExtras.forEach { (name, value) ->
                val extra = state.addonExtras.firstOrNull { it.name == name } ?: return@forEach
                val isDefault = extra.isRequired && value == extra.options.firstOrNull()
                if (!isDefault) FilterChipPill(value, true, onClick = {
                    vm.setExtra(name, if (extra.isRequired) extra.options.firstOrNull().orEmpty() else "")
                })
            }
        }
        return
    }
    if (state.activeFilterCount == 0) { Spacer(Modifier.height(2.dp)); return }
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.selectedGenres.forEach { id ->
            val name = state.genres.firstOrNull { it.id == id }?.name ?: return@forEach
            FilterChipPill(name, true, onClick = { vm.toggleGenre(id) })
        }
        if (state.cert.isNotBlank()) FilterChipPill(state.cert, true, onClick = { vm.setCert(state.cert) })
        state.minRating?.let { r -> FilterChipPill("${r.toInt()}+", true, onClick = { vm.setMinRating(r) }) }
        // Frente 4 (item 4.7, v1.52.0): chip do intervalo de anos ("2020 – 2025",
        // ano único, "desde 2020" ou "até 2025"). Tocar limpa os dois lados.
        if (state.yearFrom != null || state.yearTo != null) {
            val label = when {
                state.yearFrom != null && state.yearFrom == state.yearTo -> state.yearFrom.toString()
                state.yearFrom != null && state.yearTo != null -> "${state.yearFrom} – ${state.yearTo}"
                state.yearFrom != null -> "desde ${state.yearFrom}"
                else -> "até ${state.yearTo}"
            }
            FilterChipPill(label, true, onClick = { vm.setYearFrom(null); vm.setYearTo(null) })
        }
    }
}

/** Pôster com o título ABAIXO da arte. Ano e nota ficam na faixa do próprio pôster. */
@Composable
private fun DiscoverPoster(item: MovieItem, onClick: () -> Unit) {
    com.aotv.app.ui.common.PosterCard(item = item, onClick = onClick)
}

/** Botão de entrada p/ Streaming / Vídeos grátis (Lote 25, v1.35.0 — Frente D). */
@Composable
private fun DiscoverEntryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Accent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DiscoverTopBar(
    total: Int,
    filterCount: Int,
    filtersOpen: Boolean,
    onToggleFilters: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .topInsetsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Na TV o menu lateral e o Voltar do controle fazem esse papel.
        if (!com.aotv.app.ui.common.LocalIsTv.current) GlassCircleButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            onClick = onBack,
            size = 44.dp,
            iconTint = TextSecondary,
            contentDescription = "Voltar",
        )
        Column(Modifier.weight(1f)) {
            Text(
                "Descobrir",
                color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                fontFamily = SoraFontFamily, letterSpacing = (-0.4).sp,
            )
            if (total > 0) {
                Text(
                    "%,d títulos".format(total).replace(',', '.'),
                    color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily,
                )
            }
        }
        if (filterCount > 0) {
            Text(
                "Limpar",
                color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                fontFamily = ManropeFontFamily,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onClear)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            )
        }
        // Abre/fecha o painel. O número mostra quantos filtros estão valendo agora.
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (filterCount > 0) AccentSoft else FillSubtle)
                .border(1.dp, if (filterCount > 0) Accent else Border, RoundedCornerShape(999.dp))
                .clickable(onClick = onToggleFilters)
                .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                if (filterCount > 0) "Filtros $filterCount" else "Filtros",
                color = if (filterCount > 0) TextPrimary else TextSecondary,
                fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily,
            )
            Icon(
                if (filtersOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = if (filterCount > 0) Accent else TextTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FiltersPanel(state: DiscoverViewModel.UiState, vm: DiscoverViewModel) {
    // Catálogo de addon: os filtros do TMDB somem e entram os que o addon declara.
    if (state.selectedCatalog != null) {
        AddonFiltersPanel(state, vm)
        return
    }
    val isMovie = state.kind == DiscoverViewModel.Kind.MOVIE
    // Painel é uma superfície só, com borda e fundo próprios. Antes as seções ficavam soltas
    // sobre o fundo da tela e não dava pra saber onde o filtro acabava e o resultado começava.
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(BackgroundCard)
            .border(1.dp, Border, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        FilterGroup("Tipo", wrap = true) {
            FilterChipPill("Filmes", isMovie, onClick = { vm.setKind(DiscoverViewModel.Kind.MOVIE) })
            FilterChipPill("Séries", state.kind == DiscoverViewModel.Kind.SERIES,
                onClick = { vm.setKind(DiscoverViewModel.Kind.SERIES) })
        }

        FilterDivider()

        FilterGroup("Ordenar por", wrap = true) {
            FilterChipPill("Populares", state.sort == DiscoverViewModel.SORT_POPULAR,
                onClick = { vm.setSort(DiscoverViewModel.SORT_POPULAR) })
            FilterChipPill("Melhor nota", state.sort == DiscoverViewModel.SORT_TOP_RATED,
                onClick = { vm.setSort(DiscoverViewModel.SORT_TOP_RATED) })
            val releaseSort = if (isMovie) DiscoverViewModel.SORT_RELEASE_MOVIE else DiscoverViewModel.SORT_RELEASE_TV
            FilterChipPill("Lançamentos", state.sort == releaseSort, onClick = { vm.setSort(releaseSort) })
            FilterChipPill("Título A-Z", state.sort == DiscoverViewModel.SORT_TITLE,
                onClick = { vm.setSort(DiscoverViewModel.SORT_TITLE) })
        }

        if (state.genres.isNotEmpty()) {
            FilterDivider()
            // Gênero quebra linha em vez de rolar: a pessoa vê a lista toda de uma vez e
            // escolhe, em vez de descobrir por acaso que tem mais coisa à direita.
            FilterGroup("Gêneros", wrap = true, count = state.selectedGenres.size) {
                state.genres.forEach { g ->
                    FilterChipPill(g.name, g.id in state.selectedGenres, onClick = { vm.toggleGenre(g.id) })
                }
            }
        }

        // O TMDB só classifica filme, então a seção some no modo Séries.
        if (isMovie) {
            FilterDivider()
            FilterGroup("Classificação", wrap = true, count = if (state.cert.isNotBlank()) 1 else 0) {
                DiscoverViewModel.CERTS.forEach { c ->
                    FilterChipPill(c, state.cert == c, onClick = { vm.setCert(c) })
                }
            }
        }

        FilterDivider()
        FilterGroup("Nota mínima", wrap = true, count = if (state.minRating != null) 1 else 0) {
            listOf(6f, 7f, 8f, 9f).forEach { r ->
                FilterChipPill("${r.toInt()}+", state.minRating == r, onClick = { vm.setMinRating(r) })
            }
        }

        FilterDivider()
        // Frente 4 (item 4.7, v1.52.0): intervalo de anos — dois seletores (De/Até) no
        // lugar do ano único. Ano único continua em 2 toques (mesmo ano nos dois lados);
        // a validação de ≤ até fica no ViewModel (o outro lado acompanha se inverter).
        // Ano é naturalmente longo e ordenado, então rolar horizontal faz mais sentido
        // que quebrar em cinco linhas de número.
        FilterGroup("Ano (de)", wrap = false, count = if (state.yearFrom != null) 1 else 0) {
            (2026 downTo 1990).forEach { y ->
                FilterChipPill(y.toString(), state.yearFrom == y, onClick = { vm.setYearFrom(if (state.yearFrom == y) null else y) })
            }
        }
        FilterGroup("Ano (até)", wrap = false, count = if (state.yearTo != null) 1 else 0) {
            (2026 downTo 1990).forEach { y ->
                FilterChipPill(y.toString(), state.yearTo == y, onClick = { vm.setYearTo(if (state.yearTo == y) null else y) })
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun FilterDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.6f)))
}

/**
 * Filtros do catálogo de addon (Lote 14): Tipo (Filmes/Séries mantém o mesmo addon) +
 * um grupo por filtro que o addon declara. Filtro OBRIGATÓRIO abre na 1ª opção, sem
 * "Todos"; opcional ganha o chip "Todos" na frente. Até 1.000 opções por filtro.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AddonFiltersPanel(state: DiscoverViewModel.UiState, vm: DiscoverViewModel) {
    val isMovie = state.kind == DiscoverViewModel.Kind.MOVIE
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(BackgroundCard)
            .border(1.dp, Border, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        FilterGroup("Tipo", wrap = true) {
            FilterChipPill("Filmes", isMovie, onClick = { vm.setKind(DiscoverViewModel.Kind.MOVIE) })
            FilterChipPill("Séries", state.kind == DiscoverViewModel.Kind.SERIES,
                onClick = { vm.setKind(DiscoverViewModel.Kind.SERIES) })
        }
        state.addonExtras.forEach { extra ->
            FilterDivider()
            // Poucas opções quebram linha; muitas rolam na horizontal.
            val wrap = extra.options.size <= 12
            val options = extra.options.take(com.aotv.app.data.remote.AddonLinks.MAX_FILTER_OPTIONS)
            val current = state.selectedExtras[extra.name].orEmpty()
            FilterGroup(extra.name, wrap = wrap, count = if (current.isNotBlank()) 1 else 0) {
                if (!extra.isRequired) {
                    FilterChipPill("Todos", current.isBlank(), onClick = { vm.setExtra(extra.name, "") })
                }
                options.forEach { option ->
                    FilterChipPill(option, current == option, onClick = { vm.setExtra(extra.name, option) })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/**
 * Linha do seletor de catálogo: o catálogo atual + o botão "Selecionar catálogo".
 * Só existe quando há catálogo de addon disponível (ver DiscoverScreen).
 */
@Composable
private fun CatalogBar(label: String, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            label,
            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            fontFamily = ManropeFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(FillSubtle)
                .border(1.dp, Border, RoundedCornerShape(999.dp))
                .clickable(onClick = onPick)
                .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                "Selecionar catálogo",
                color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                fontFamily = ManropeFontFamily,
            )
            Icon(Icons.Default.ExpandMore, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(18.dp))
        }
    }
}

/** Diálogo do seletor: TMDB primeiro, depois os catálogos dos addons por tipo. */
@Composable
private fun CatalogPickerDialog(
    state: DiscoverViewModel.UiState,
    onPick: (com.aotv.app.data.remote.AddonDiscoverCatalog?) -> Unit,
    onDismiss: () -> Unit,
) {
    val movies = state.catalogs.filter { it.type == "movie" }
    val series = state.catalogs.filter { it.type == "series" }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BackgroundCard,
        title = { Text("Selecionar catálogo", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CatalogOptionRow(
                    label = "TMDB · Filtros avançados",
                    selected = state.selectedCatalog == null,
                    onClick = { onPick(null) },
                )
                if (movies.isNotEmpty()) {
                    Text(
                        "Filmes dos seus addons",
                        color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                        fontFamily = ManropeFontFamily,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    movies.forEach { catalog ->
                        CatalogOptionRow(
                            label = catalog.label,
                            selected = state.selectedCatalog == catalog,
                            onClick = { onPick(catalog) },
                        )
                    }
                }
                if (series.isNotEmpty()) {
                    Text(
                        "Séries dos seus addons",
                        color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                        fontFamily = ManropeFontFamily,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    series.forEach { catalog ->
                        CatalogOptionRow(
                            label = catalog.label,
                            selected = state.selectedCatalog == catalog,
                            onClick = { onPick(catalog) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun CatalogOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) AccentSoft else FillSubtle)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            color = TextPrimary, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            fontFamily = ManropeFontFamily, modifier = Modifier.weight(1f),
        )
        if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
    }
}

/**
 * Título da seção + chips. [wrap] true quebra linha (FlowRow), false rola na horizontal.
 * [count] desenha quantos itens dessa seção estão marcados.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(
    title: String,
    wrap: Boolean,
    count: Int = 0,
    chips: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(top = 14.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                title.uppercase(),
                color = if (count > 0) Accent else TextTertiary,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ManropeFontFamily,
                letterSpacing = 1.2.sp,
            )
            if (count > 0) {
                Text(
                    count.toString(),
                    color = OnAccent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ManropeFontFamily,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Accent)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        if (wrap) {
            FlowRow(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { chips() }
        } else {
            LazyRow(
                Modifier.padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() } }
            }
        }
    }
}
