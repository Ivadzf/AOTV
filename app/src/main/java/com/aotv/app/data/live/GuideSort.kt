package com.aotv.app.data.live

/**
 * FIDAL 6 (lote v1.54.0) — ordenação do guia e dos catálogos (OwnTV
 * `GuideSort` / `SortMode`). Funções puras com lambdas p/ servirem às linhas
 * do guia ([LiveRow], no pacote de UI) e aos itens do On Demand ([VodItem])
 * sem acoplar aos modelos.
 *
 * GuideSort do OwnTV tem 5 modos; o AOTV implementa 4 — o "ao vivo" não tem
 * correspondente (no guia TUDO é ao vivo; não há canais "offline" para
 * separar). Nos catálogos, o modo "adicionado" (DATE_ADDED) do OwnTV não
 * existe aqui porque o item de catálogo Xtream/addon não traz data de
 * adição — ordenar por ela seria inventar dado.
 */
enum class GuideSort(val id: Int) {
    /** A ordem da fonte (como sempre foi — padrão). */
    SOURCE(0),
    /** Alfabética pelo nome do canal. */
    ALPHA(1),
    /** Canais com catch-up primeiro (depois alfabética). */
    CATCHUP(2),
    /** Favoritos primeiro (depois alfabética). */
    FAVORITES(3),
    /** Agrupado por fonte/provedor (depois alfabética). */
    PROVIDER(4),
}

fun guideSortFrom(id: Int): GuideSort =
    GuideSort.entries.firstOrNull { it.id == id } ?: GuideSort.SOURCE

fun <T> sortGuide(
    rows: List<T>,
    sort: GuideSort,
    nameOf: (T) -> String,
    catchupOf: (T) -> Boolean,
    favoriteOf: (T) -> Boolean,
    providerOf: (T) -> String,
): List<T> = when (sort) {
    GuideSort.SOURCE -> rows
    GuideSort.ALPHA -> rows.sortedBy { nameOf(it).lowercase() }
    GuideSort.CATCHUP -> rows.sortedWith(
        compareByDescending<T> { catchupOf(it) }.thenBy { nameOf(it).lowercase() },
    )
    GuideSort.FAVORITES -> rows.sortedWith(
        compareByDescending<T> { favoriteOf(it) }.thenBy { nameOf(it).lowercase() },
    )
    GuideSort.PROVIDER -> rows.sortedWith(
        compareBy({ providerOf(it).lowercase() }, { nameOf(it).lowercase() }),
    )
}

/** Ordenação dos catálogos do On Demand (OwnTV `SortMode`, sem DATE_ADDED). */
enum class CatalogSort(val id: Int) {
    /** A ordem que a fonte trouxe (padrão). */
    PLAYLIST(0),
    /** Alfabética pelo título. */
    ALPHA(1),
    /** Nota decrescente (sem nota vai para o fim, depois alfabética). */
    RATING(2),
}

fun catalogSortFrom(id: Int): CatalogSort =
    CatalogSort.entries.firstOrNull { it.id == id } ?: CatalogSort.PLAYLIST

/** Nota do rótulo ("8.5", "8,5") em Float; null quando não dá p/ ler. */
fun ratingOf(raw: String): Float? =
    raw.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in 0f..10f }

fun <T> sortCatalog(
    items: List<T>,
    sort: CatalogSort,
    titleOf: (T) -> String,
    ratingRawOf: (T) -> String,
): List<T> = when (sort) {
    CatalogSort.PLAYLIST -> items
    CatalogSort.ALPHA -> items.sortedBy { titleOf(it).lowercase() }
    CatalogSort.RATING -> items.sortedWith(
        compareByDescending<T> { ratingOf(ratingRawOf(it)) ?: -1f }
            .thenBy { titleOf(it).lowercase() },
    )
}
