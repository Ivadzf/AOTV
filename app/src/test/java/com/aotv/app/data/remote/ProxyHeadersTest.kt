package com.aotv.app.data.remote

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * proxyHeaders do stream (Lote v1.47.3): o formato documentado do Stremio
 * aninha os headers em {"request": {…}} (o Nuvio lê o request); alguns addons
 * mandam o formato plano direto. Sem o desembrulho, o player pedia a playlist
 * sem Referer/Origin/User-Agent e o host negava (403).
 */
class ProxyHeadersTest {

    private fun headers(json: String) = proxyHeadersOf(JsonParser.parseString(json))

    @Test
    fun `formato documentado com request aninhado nao volta mais vazio`() {
        val h = headers(
            """{"proxyHeaders": {"request": {"Referer": "https://2210.playerembcanais.com/",
               "Origin": "https://2210.playerembcanais.com", "User-Agent": "Mozilla/5.0"}}}""",
        )
        assertEquals("https://2210.playerembcanais.com/", h["Referer"])
        assertEquals("https://2210.playerembcanais.com", h["Origin"])
        assertEquals("Mozilla/5.0", h["User-Agent"])
        assertEquals(3, h.size)
    }

    @Test
    fun `formato plano continua valendo`() {
        val h = headers("""{"proxyHeaders": {"Referer": "https://site.tv/", "User-Agent": "ok"}}""")
        assertEquals("https://site.tv/", h["Referer"])
        assertEquals("ok", h["User-Agent"])
    }

    @Test
    fun `plano e request juntos se mesclam e request vence`() {
        val h = headers(
            """{"proxyHeaders": {"Referer": "https://plano.tv/", "User-Agent": "plano",
               "request": {"Referer": "https://request.tv/", "Origin": "https://request.tv/"}}}""",
        )
        assertEquals("https://request.tv/", h["Referer"])
        assertEquals("https://request.tv/", h["Origin"])
        assertEquals("plano", h["User-Agent"])
    }

    @Test
    fun `entrada estranha nao derruba as outras`() {
        val h = headers(
            """{"proxyHeaders": {"request": {"Referer": 123, "Origin": "https://ok.tv"},
               "nada": {"x": 1}, "vazio": ""}}""",
        )
        assertEquals("https://ok.tv", h["Origin"])
        assertTrue(!h.containsKey("Referer"))
        assertTrue(!h.containsKey("nada"))
        assertTrue(!h.containsKey("vazio"))
    }

    @Test
    fun `sem proxyHeaders volta vazio`() {
        assertTrue(headers("{}").isEmpty())
        assertTrue(headers("""{"behaviorHints": {}}""").isEmpty())
        assertTrue(headers("""{"proxyHeaders": "quebra"}""").isEmpty())
        assertTrue(proxyHeadersOf(null).isEmpty())
    }
}
