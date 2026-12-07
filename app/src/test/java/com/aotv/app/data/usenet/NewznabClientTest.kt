package com.aotv.app.data.usenet

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JOTV 1.0.31 item 8 (lote v1.54.0) — a CADEIA de download do NZB
 * (API `t=get` → link do release → anexo da página). O HTTP é falso por
 * interceptor, então cada degrau é servido por URL.
 */
class NewznabClientTest {

    private val nzb = """<?xml version="1.0" encoding="UTF-8"?><nzb xmlns="http://www.newzbin.com/DTD/2003/nzb">
<file poster="p" date="1700000000"><groups><group>alt.bin</group></groups>
<segments><segment bytes="100" number="1">a@b</segment></segments></file></nzb>""".toByteArray()

    private val paginaLogin = "<html><body><form>Faça login para baixar o NZB</form></body></html>".toByteArray()

    private val rssComEnclosure = """<?xml version="1.0"?><rss><channel>
<item><title>Filme.1080p.BluRay.x264</title><guid>abc123</guid>
<enclosure url="https://idx.example/dl/Filme.nzb?i=1&amp;r=K" length="100"/>
<newznab:attr name="size" value="100"/></item></channel></rss>"""

    private class FakeApi(private val regras: List<Pair<String, () -> Pair<Int, ByteArray>>>) : Interceptor {
        val pedidos = mutableListOf<String>()
        override fun intercept(chain: Interceptor.Chain): Response {
            val url = chain.request().url.toString()
            pedidos += url
            val r = regras.firstOrNull { url.contains(it.first) }
            val (code, body) = r?.second() ?: (404 to ByteArray(0))
            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake")
                .body(ResponseBody.create(null, body))
                .build()
        }
    }

    private fun cliente(fake: FakeApi): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(fake).build()

    @Test
    fun `nzb sai pela api no primeiro degrau sem pedidos extras`() {
        val fake = FakeApi(listOf("t=get" to { 200 to nzb }))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        assertEquals(String(nzb, Charsets.UTF_8), c.fetchNzb("123", "https://idx.example/dl/Filme.nzb"))
        assertEquals(1, fake.pedidos.size)
        assertTrue(fake.pedidos[0].contains("t=get"))
    }

    @Test
    fun `api abriu pagina de login e o link do release serve o nzb`() {
        val fake = FakeApi(listOf(
            "t=get" to { 200 to paginaLogin },
            "dl/Filme.nzb" to { 200 to nzb },
        ))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        assertEquals(String(nzb, Charsets.UTF_8), c.fetchNzb("123", "https://idx.example/dl/Filme.nzb"))
        assertEquals(2, fake.pedidos.size)
        assertTrue(fake.pedidos[1].contains("dl/Filme.nzb"))
    }

    @Test
    fun `link abriu a pagina do release e o anexo dentro dela serve o nzb`() {
        val fake = FakeApi(listOf(
            "t=get" to { 200 to paginaLogin },
            "details" to { 200 to "<html><a href=\"https://idx.example/dl/Filme.nzb?i=1&amp;r=K\">Baixar NZB</a></html>".toByteArray() },
            "dl/Filme.nzb" to { 200 to nzb },
        ))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val nzbTexto = c.fetchNzb("123", "https://idx.example/details/Filme")
        assertEquals(String(nzb, Charsets.UTF_8), nzbTexto)
        // O anexo foi pedido com o &amp; da página DES-escapado.
        assertTrue(fake.pedidos.any { it.contains("dl/Filme.nzb?i=1&r=K") })
        assertEquals(3, fake.pedidos.size)
    }

    @Test
    fun `cadeia falha em todos os degraus com o motivo de cada um`() {
        // API e link abrem página, e a página do release não mostra anexo:
        // a falha final diz o que aconteceu em CADA degrau tentado.
        val fake = FakeApi(listOf(
            "t=get" to { 200 to paginaLogin },
            "details" to { 200 to "<html><p>Sem link de NZB aqui</p></html>".toByteArray() },
        ))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val e = runCatching { c.fetchNzb("123", "https://idx.example/details/Filme") }
            .exceptionOrNull() as NewznabClient.NewznabException
        val msg = e.message.orEmpty()
        assertTrue(msg, msg.contains("pela API") && msg.contains("página da web"))
        assertTrue(msg, msg.contains("pelo anexo da página"))
    }

    @Test
    fun `link que falha em http entra na falha final com o motivo`() {
        val fake = FakeApi(listOf("t=get" to { 200 to paginaLogin })) // link não tem regra → 404
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val e = runCatching { c.fetchNzb("123", "https://idx.example/dl/Filme.nzb") }
            .exceptionOrNull() as NewznabClient.NewznabException
        val msg = e.message.orEmpty()
        assertTrue(msg, msg.contains("pela API"))
        assertTrue(msg, msg.contains("pelo link do release") && msg.contains("HTTP 404"))
    }

    @Test
    fun `sem link no rss a falha diz que nao ha de onde tentar`() {
        val fake = FakeApi(listOf("t=get" to { 200 to paginaLogin }))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val e = runCatching { c.fetchNzb("123", null) }.exceptionOrNull() as NewznabClient.NewznabException
        assertTrue(e.message.orEmpty(), e.message!!.contains("não trouxe link no RSS"))
        assertEquals(1, fake.pedidos.size)
    }

    @Test
    fun `recusa da api chave ruim nao desce a cadeia`() {
        val fake = FakeApi(listOf("t=get" to {
            200 to """<error code="100" description="chave"/></error>""".toByteArray()
        }))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val e = runCatching { c.fetchNzb("123", "https://idx.example/dl/Filme.nzb") }
            .exceptionOrNull() as NewznabClient.NewznabException
        assertTrue(e.message.orEmpty(), e.message!!.contains("recusou o NZB"))
        assertEquals(1, fake.pedidos.size)
    }

    @Test
    fun `busca captura o link do nzb do enclosure do rss`() {
        val fake = FakeApi(listOf("t=search" to { 200 to rssComEnclosure.toByteArray() }))
        val c = NewznabClient("https://idx.example", "K", "UA", cliente(fake))
        val rel = c.searchMovie("", "Filme").first()
        assertEquals("abc123", rel.id)
        assertEquals("https://idx.example/dl/Filme.nzb?i=1&r=K", rel.nzbLink)
    }

    @Test
    fun `linkAnexoDoHtml - pega o href de nzb, des-escapa e resolve relativo`() {
        assertEquals(
            "https://idx.example/dl/a.nzb?i=1&r=K",
            NewznabClient.linkAnexoDoHtml("<a href=\"/dl/a.nzb?i=1&amp;r=K\">x</a>")
                ?.let { NewznabClient.resolveUrl("https://idx.example/details/f", it) },
        )
        assertEquals(
            "https://outro.example/nzb/arquivo.nzb",
            NewznabClient.linkAnexoDoHtml("<a href='https://outro.example/nzb/arquivo.nzb'>x</a>")
                ?.let { NewznabClient.resolveUrl("https://idx.example/details/f", it) },
        )
        // Rota /nzb/ sem extensão também vale (2º nível da busca).
        assertEquals(
            "/download/nzb/12345",
            NewznabClient.linkAnexoDoHtml("<html><a href=\"/detalhe\">página</a><a href=\"/download/nzb/12345\">baixar</a></html>"),
        )
        assertNull(NewznabClient.linkAnexoDoHtml("<html><a href=\"/detalhe\">sem nzb</a></html>"))
    }
}
