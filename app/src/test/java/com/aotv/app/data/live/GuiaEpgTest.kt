package com.aotv.app.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIDAL 5/6/7/8 (lote v1.54.0) — Guia/EPG: prioridade das fontes de guia
 * (primeiro da ordem que cobre vence), modos de atualização automática,
 * ordenação do guia e dos catálogos, sugestões de correspondência do
 * Assign EPG e memória de navegação (helpers puros; a parte de prefs
 * precisa de Context e fica coberta pela suíte de aparelho).
 */
class GuiaEpgTest {

    // ---------- EpgFeeds.ordered (FIDAL 5) ----------

    @Test
    fun `ordered - salvos primeiro na ordem salva, novos anexados no fim`() {
        val out = EpgFeeds.ordered(
            urls = listOf("novo1", "salvo2", "novo2", "salvo1"),
            saved = listOf("salvo1", "salvo2"),
        )
        assertEquals(listOf("salvo1", "salvo2", "novo1", "novo2"), out)
    }

    @Test
    fun `ordered - sem ordem salva mantem a ordem de chegada`() {
        val urls = listOf("a", "b", "c")
        assertEquals(urls, EpgFeeds.ordered(urls, saved = emptyList()))
    }

    @Test
    fun `ordered - salvo que saiu da lista e descartado, sem duplicar`() {
        val out = EpgFeeds.ordered(
            urls = listOf("a", "b"),
            saved = listOf("x", "b", "a", "b"),
        )
        assertEquals(listOf("b", "a"), out)
    }

    // ---------- EpgFeeds.remembered ----------

    @Test
    fun `remembered - uniao sem repetir e sem blank`() {
        val out = EpgFeeds.remembered(
            urls = listOf("novo", "", "salvo1"),
            saved = listOf("salvo1", "", "salvo2"),
        )
        assertEquals(listOf("salvo1", "salvo2", "novo"), out)
    }

    // ---------- EpgFeeds.mergePorPrioridade (FIDAL 5) ----------

    private fun progs(titulo: String, qtd: Int = 1) =
        (1..qtd).map { LiveProgram(start = it * 1_000L, stop = it * 1_000L + 500L, title = titulo) }

    @Test
    fun `merge - primeiro feed que cobre vence, mesmo com lista menor`() {
        val feed1 = mapOf("ch1" to progs("do-feed-1", qtd = 2))
        val feed2 = mapOf("ch1" to progs("do-feed-2", qtd = 5))
        val out = EpgFeeds.mergePorPrioridade(listOf(feed1, feed2))
        assertEquals("do-feed-1", out["ch1"]!!.first().title)
        assertEquals(2, out["ch1"]!!.size)
    }

    @Test
    fun `merge - feed sem o canal nao bloqueia, o seguinte cobre`() {
        val feed1 = mapOf("outro" to progs("x"))
        val feed2 = mapOf("ch1" to progs("do-feed-2"))
        val out = EpgFeeds.mergePorPrioridade(listOf(feed1, feed2))
        assertEquals("do-feed-2", out["ch1"]!!.first().title)
        assertEquals("x", out["outro"]!!.first().title)
    }

    @Test
    fun `merge - feed com lista vazia para o canal e ignorado`() {
        val feed1 = mapOf("ch1" to emptyList<LiveProgram>())
        val feed2 = mapOf("ch1" to progs("do-feed-2"))
        val out = EpgFeeds.mergePorPrioridade(listOf(feed1, feed2))
        assertEquals("do-feed-2", out["ch1"]!!.first().title)
    }

    @Test
    fun `merge - canal que ninguem cobre simplesmente nao sai no resultado`() {
        val out = EpgFeeds.mergePorPrioridade(listOf(mapOf("a" to progs("p"))))
        assertTrue("b" !in out)
        assertEquals(1, out.size)
    }

    // ---------- EpgFeeds.hostOf ----------

    @Test
    fun `hostOf - url completa vira so o host`() {
        assertEquals("a.com", EpgFeeds.hostOf("https://a.com/x.xml"))
        assertEquals("epg.b.org", EpgFeeds.hostOf("http://epg.b.org:8080/guia.xml.gz"))
    }

    // ---------- EpgRefreshMode (FIDAL 7) ----------

    @Test
    fun `modo de atualizacao - ids 0 a 4 mapeiam e invalido cai no INTERVAL`() {
        assertEquals(EpgRefreshMode.INTERVAL, epgRefreshModeFrom(0))
        assertEquals(EpgRefreshMode.OFF, epgRefreshModeFrom(1))
        assertEquals(EpgRefreshMode.STARTUP, epgRefreshModeFrom(2))
        assertEquals(EpgRefreshMode.STALE, epgRefreshModeFrom(3))
        assertEquals(EpgRefreshMode.MANUAL, epgRefreshModeFrom(4))
        assertEquals(EpgRefreshMode.INTERVAL, epgRefreshModeFrom(99))
        assertEquals(EpgRefreshMode.INTERVAL, epgRefreshModeFrom(-1))
    }

    // ---------- GuideSort (FIDAL 6) ----------

    private data class Linha(val nome: String, val catchup: Boolean = false, val fav: Boolean = false, val fonte: String = "f1")

    @Test
    fun `sortGuide - ALPHA ordena por nome ignorando caixa`() {
        val rows = listOf(Linha("Canal B"), Linha("canal a"), Linha("Canal C"))
        val out = sortGuide(rows, GuideSort.ALPHA, nameOf = { it.nome }, catchupOf = { it.catchup }, favoriteOf = { it.fav }, providerOf = { it.fonte })
        assertEquals(listOf("canal a", "Canal B", "Canal C"), out.map { it.nome })
    }

    @Test
    fun `sortGuide - CATCHUP coloca quem tem catch-up primeiro, depois alfabeticamente`() {
        val rows = listOf(Linha("zeta", catchup = false), Linha("Marelo", catchup = true), Linha("azul", catchup = true))
        val out = sortGuide(rows, GuideSort.CATCHUP, nameOf = { it.nome }, catchupOf = { it.catchup }, favoriteOf = { it.fav }, providerOf = { it.fonte })
        assertEquals(listOf("azul", "Marelo", "zeta"), out.map { it.nome })
    }

    @Test
    fun `sortGuide - FAVORITES coloca favoritos primeiro, depois alfabeticamente`() {
        val rows = listOf(Linha("zeta", fav = true), Linha("alfa"), Linha("bravo", fav = true))
        val out = sortGuide(rows, GuideSort.FAVORITES, nameOf = { it.nome }, catchupOf = { it.catchup }, favoriteOf = { it.fav }, providerOf = { it.fonte })
        assertEquals(listOf("bravo", "zeta", "alfa"), out.map { it.nome })
    }

    @Test
    fun `sortGuide - PROVIDER agrupa por fonte e depois ordena por nome`() {
        val rows = listOf(Linha("zeta", fonte = "B"), Linha("alfa", fonte = "A"), Linha("meio", fonte = "B"))
        val out = sortGuide(rows, GuideSort.PROVIDER, nameOf = { it.nome }, catchupOf = { it.catchup }, favoriteOf = { it.fav }, providerOf = { it.fonte })
        assertEquals(listOf("alfa", "meio", "zeta"), out.map { it.nome })
    }

    @Test
    fun `sortGuide - SOURCE devolve na ordem da fonte e ids invalidos caem no SOURCE`() {
        val rows = listOf(Linha("b"), Linha("a"))
        val out = sortGuide(rows, GuideSort.SOURCE, nameOf = { it.nome }, catchupOf = { it.catchup }, favoriteOf = { it.fav }, providerOf = { it.fonte })
        assertEquals(listOf("b", "a"), out.map { it.nome })
        assertEquals(GuideSort.SOURCE, guideSortFrom(42))
        assertEquals(GuideSort.PROVIDER, guideSortFrom(4))
    }

    // ---------- CatalogSort (FIDAL 6) ----------

    private data class Item(val titulo: String, val nota: String = "")

    @Test
    fun `ratingOf - ponto, virgula e rotulos ilegiveis`() {
        assertEquals(8.5f, ratingOf("8.5"))
        assertEquals(8.5f, ratingOf("8,5"))
        assertNull(ratingOf("N/A"))
        assertNull(ratingOf(""))
        assertNull(ratingOf("99")) // fora de 0..10 nao vale nota
    }

    @Test
    fun `sortCatalog - RATING decrescente, sem nota vai pro fim e empate alfabeticamente`() {
        val items = listOf(
            Item("sem-nota-b"),
            Item("Zulu", nota = "7"),
            Item("alfa", nota = "9"),
            Item("bravo", nota = "7"),
            Item("sem-nota-a"),
        )
        val out = sortCatalog(items, CatalogSort.RATING, titleOf = { it.titulo }, ratingRawOf = { it.nota })
        assertEquals(listOf("alfa", "bravo", "Zulu", "sem-nota-a", "sem-nota-b"), out.map { it.titulo })
    }

    @Test
    fun `sortCatalog - ALPHA e PLAYLIST`() {
        val items = listOf(Item("beta"), Item("Alfa"))
        assertEquals(
            listOf("Alfa", "beta"),
            sortCatalog(items, CatalogSort.ALPHA, titleOf = { it.titulo }, ratingRawOf = { it.nota }).map { it.titulo },
        )
        assertEquals(
            listOf("beta", "Alfa"),
            sortCatalog(items, CatalogSort.PLAYLIST, titleOf = { it.titulo }, ratingRawOf = { it.nota }).map { it.titulo },
        )
        assertEquals(CatalogSort.PLAYLIST, catalogSortFrom(77))
        assertEquals(CatalogSort.RATING, catalogSortFrom(2))
    }

    // ---------- EpgMatch (FIDAL 5) ----------

    @Test
    fun `dismissKey - junta canal e guia com barra`() {
        assertEquals("canal1|guia2", EpgMatch.dismissKey("canal1", "guia2"))
    }

    @Test
    fun `suggestible - so score alto e nao dispensada`() {
        assertTrue(EpgMatch.suggestible(80, "c", "g", emptySet()))
        assertTrue(EpgMatch.suggestible(100, "c", "g", emptySet()))
        assertFalse(EpgMatch.suggestible(79, "c", "g", emptySet()))
        assertFalse(EpgMatch.suggestible(100, "c", "g", setOf("c|g")))
        assertFalse(EpgMatch.suggestible(100, "c", "g", setOf("outro|g", "c|g")))
    }
}
