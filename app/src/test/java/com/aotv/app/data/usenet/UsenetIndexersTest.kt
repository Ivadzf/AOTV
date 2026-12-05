package com.aotv.app.data.usenet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U1 (JOTV 1.0.31, lote v1.54.0) — testes do multi-indexador Newznab:
 * persistência linha-URL-encodada, chave de versão, dedupe com prioridade
 * 1–5 e desempate por latência, URL da fonte com cópias, erro que vale
 * troca de cópia, ativos() e resolução da chave por base.
 *
 * JUnit4 puro — nada de Android aqui (org.json não existe de verdade nos
 * testes, por isso o serializer é linha/URL-encode, não JSON).
 */
class UsenetIndexersTest {

    private fun rel(id: String, title: String, size: Long = 0L) =
        NewznabClient.Release(id, title, size, 0L)

    private fun ix(base: String, priority: Int = 3, enabled: Boolean = true, key: String = "k") =
        UsenetIndexer(base, key, priority = priority, enabled = enabled)

    private fun ir(
        id: String,
        title: String,
        base: String,
        priority: Int = 3,
        latencyMs: Int = 100,
        enabled: Boolean = true,
        key: String = "k",
    ) = UsenetIndexers.IndexedRelease(rel(id, title), ix(base, priority, enabled, key), latencyMs)

    // ── Persistência: parse/toJson round-trip ─────────────────────────────

    @Test
    fun roundTripParseToJsonPreservaCamposComAcentosPipeEAmpersand() {
        val lista = listOf(
            UsenetIndexer("https://dognzb.cr/api", "chave-com-espa\u00e7os e acentua\u00e7\u00e3o \u00e7\u00e3o", apiPath = "/api/v1", priority = 1),
            UsenetIndexer("https://nzb.cat|extra", "a&b=2|x", apiPath = "", priority = 5, enabled = false),
        )
        val volta = UsenetIndexers.parse(UsenetIndexers.toJson(lista))
        assertEquals(2, volta.size)
        assertEquals(lista[0], volta[0])
        assertEquals(lista[1], volta[1])
    }

    @Test
    fun parseIgnoraLinhaIncompletaFixaPrioridadeForaDaFaixaEValorNaoNumericoViraTres() {
        val campo = { pri: String ->
            listOf(
                java.net.URLEncoder.encode("https://x.y", "UTF-8"),
                java.net.URLEncoder.encode("k", "UTF-8"),
                java.net.URLEncoder.encode("", "UTF-8"),
                pri,
                "1",
            ).joinToString("|")
        }
        val lista = UsenetIndexers.parse(
            listOf("s%C3%B3-um-campo", campo("9"), campo("abc")).joinToString("\n"),
        )
        assertEquals(2, lista.size)
        assertEquals(5, lista[0].priority) // 9 fora de 1..5: fixado no teto
        assertEquals(3, lista[1].priority) // "abc": prioridade padrão
    }

    // ── Chave de versão ───────────────────────────────────────────────────

    @Test
    fun versionKeyTrataPontosHifensEMaiusculasComoEspaco() {
        assertEquals("filme 2024 1080p hevc x", UsenetIndexers.versionKey("Filme.2024.1080p.HEVC-X"))
        assertEquals(UsenetIndexers.versionKey("Filme.2024.1080p.HEVC-X"), UsenetIndexers.versionKey("filme 2024 1080p hevc x"))
        assertTrue(UsenetIndexers.versionKey("Outro.720p") != UsenetIndexers.versionKey("Filme.2024.1080p.HEVC-X"))
    }

    // ── Dedupe por versão ─────────────────────────────────────────────────

    @Test
    fun dedupeMesmaVersaoEmDoisIndexadoresViraUmComPrincipalDeMenorPrioridade() {
        val merged = UsenetIndexers.dedupeByVersion(
            listOf(
                ir("a", "Filme.2024.1080p", "https://lento.example", priority = 3),
                ir("b", "filme 2024 1080p", "https://rapido.example", priority = 1),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals("https://rapido.example", merged[0].principal.indexer.base)
        assertEquals(1, merged[0].copies.size)
        assertEquals("https://lento.example", merged[0].copies[0].indexer.base)
    }

    @Test
    fun dedupeEmpateDePrioridadePrefereOMenorTempoDeResposta() {
        val merged = UsenetIndexers.dedupeByVersion(
            listOf(
                ir("a", "Filme.2024.1080p", "https://devagar.example", priority = 2, latencyMs = 900),
                ir("b", "Filme.2024.1080p", "https://rapido.example", priority = 2, latencyMs = 90),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals("https://rapido.example", merged[0].principal.indexer.base)
    }

    @Test
    fun dedupeVersoesDistintasNaoSeMisturam() {
        val merged = UsenetIndexers.dedupeByVersion(
            listOf(
                ir("a", "Filme.2024.1080p.HEVC", "https://a.example"),
                ir("b", "Filme.2024.720p.x264", "https://b.example"),
            ),
        )
        assertEquals(2, merged.size)
        assertTrue(merged.all { it.copies.isEmpty() })
    }

    // ── URL da fonte com base e cópias ────────────────────────────────────

    @Test
    fun sourceUrlRoundTripComCopias() {
        val url = UsenetIndexers.sourceUrl(
            "abc123",
            "Filme.2024.1080p.HEVC-X",
            2_000_000_000L,
            "https://principal.example/api",
            listOf("https://reserva1.example" to "xyz789", "https://reserva2.example/a&b" to "id|especial"),
        )
        assertEquals("abc123", UsenetIndexers.idFromUrl(url))
        assertEquals("https://principal.example/api", UsenetIndexers.baseFromUrl(url))
        val copias = UsenetIndexers.copiesFromUrl(url)
        assertEquals(2, copias.size)
        assertEquals("https://reserva1.example" to "xyz789", copias[0])
        assertEquals("https://reserva2.example/a&b" to "id|especial", copias[1])
    }

    @Test
    fun sourceUrlSemCopiasNaoTemParametroC() {
        val url = UsenetIndexers.sourceUrl("abc123", "Filme", 0L, "https://a.example", emptyList())
        assertTrue(!url.contains("&c="))
        assertTrue(UsenetIndexers.copiesFromUrl(url).isEmpty())
        assertTrue(!UsenetIndexers.baseFromUrl(url).isNullOrBlank())
    }

    // ── Erro que vale troca de cópia ──────────────────────────────────────

    @Test
    fun erroDeArtigoOuNzbValeTrocarDeCopia() {
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("Artigo n\u00e3o existe mais no provedor"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("CRC32 n\u00e3o bate (artigo corrompido no servidor)"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("Artigo truncado: 100 de 750000 bytes"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("Artigo vazio na Usenet"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("O segmento veio com outro tamanho"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("cabe\u00e7alho de rar incompleto"))
        assertTrue(UsenetIndexers.erroQueValeTrocarDeCopia("o conte\u00fado \u00e9 um rar"))
    }

    @Test
    fun erroDeProvedorNaoValeTrocarDeCopia() {
        assertFalse(UsenetIndexers.erroQueValeTrocarDeCopia("usu\u00e1rio ou senha recusados pelo provedor"))
        assertFalse(UsenetIndexers.erroQueValeTrocarDeCopia("tempo esgotado ao conectar"))
        assertFalse(UsenetIndexers.erroQueValeTrocarDeCopia("falha de DNS ao resolver o provedor"))
    }

    // ── ativos() ──────────────────────────────────────────────────────────

    @Test
    fun ativosOrdenaPorPrioridadeEFiltraDesligadosEIncompletos() {
        val ativos = UsenetIndexers.ativos(
            listOf(
                ix("https://c.example", priority = 2),
                ix("https://a.example", priority = 1, enabled = false),
                ix("", key = "", priority = 1), // sem base e sem chave: não participa
                ix("https://b.example", priority = 1),
            ),
            legacyBase = "",
            legacyKey = "",
        )
        assertEquals(listOf("https://b.example", "https://c.example"), ativos.map { it.base })
    }

    @Test
    fun ativosComListaVaziaSintetizaDoCadastroLegado() {
        val ativos = UsenetIndexers.ativos(emptyList(), "https://legado.example", "chave-legado")
        assertEquals(1, ativos.size)
        assertEquals("https://legado.example", ativos[0].base)
        assertEquals("chave-legado", ativos[0].apiKey)
    }

    // ── apiKeyFor ─────────────────────────────────────────────────────────

    @Test
    fun apiKeyForResolvePelaBaseNormalizadaComFallbackLegado() {
        val lista = listOf(ix("https://a.example/", priority = 1, key = "k1"))
        assertEquals("k1", UsenetIndexers.apiKeyFor(lista, "", "", "https://a.example"))
        assertEquals("k1", UsenetIndexers.apiKeyFor(lista, "", "", "https://a.example")) // com e sem barra final
        assertEquals("kl", UsenetIndexers.apiKeyFor(emptyList(), "https://legado.example", "kl", "https://legado.example"))
        assertEquals("", UsenetIndexers.apiKeyFor(lista, "", "", "https://desconhecido.example"))
    }

    // ── JOTV item 8 (lote v1.54.0): o link do release na URL da fonte ──

    @Test
    fun linkDoReleaseVaiNaUrlDaFonteECvoltaInteiro() {
        val url = UsenetIndexers.sourceUrl(
            id = "abc123", title = "S01E01 1080p", size = 100L, base = "https://idx.example",
            copies = emptyList(),
            link = "https://idx.example/dl/Filme.nzb?i=1&r=K&x=1",
        )
        assertTrue(url.contains("&l="))
        assertEquals("https://idx.example/dl/Filme.nzb?i=1&r=K&x=1", UsenetIndexers.linkFromUrl(url))
        // O id/título continuam intactos com o parâmetro novo na URL.
        assertEquals("abc123", UsenetIndexers.idFromUrl(url))
        assertEquals("S01E01 1080p", UsenetIndexers.tituloFromUrl(url))
    }

    @Test
    fun urlAntigaSemLinkLeLinkVazio() {
        val url = UsenetIndexers.sourceUrl("abc", "T", 1L, "https://idx.example", emptyList())
        assertEquals("", UsenetIndexers.linkFromUrl(url))
    }
}
