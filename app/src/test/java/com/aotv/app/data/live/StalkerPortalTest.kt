package com.aotv.app.data.live

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIDALGO (lote v1.54.0) — Portal Stalker (Ministra): handshake com o cookie
 * `mac`, `get_all_channels` (js.data OU js array), `create_link` no toque e
 * os helpers puros (normalização do portal, MAC da faixa MAG, cookie de
 * identidade, prefixos de cmd). O HTTP é falso por interceptor — cada ação
 * do portal é servida por URL, como no NewznabClientTest.
 */
class StalkerPortalTest {

    private class FakeApi(private val regras: List<Pair<String, () -> Pair<Int, ByteArray>>>) : Interceptor {
        val urls = mutableListOf<String>()
        val cookies = mutableListOf<String?>()
        val agents = mutableListOf<String?>()
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            urls += req.url.toString()
            cookies += req.header("Cookie")
            agents += req.header("User-Agent")
            val r = regras.firstOrNull { req.url.toString().contains(it.first) }
            val (code, body) = r?.second() ?: (404 to ByteArray(0))
            return Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake")
                .body(ResponseBody.create(null, body))
                .build()
        }
    }

    private fun cliente(fake: FakeApi): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(fake).build()

    private fun creds(portal: String = "http://portal.exemplo.com/c", mac: String = "00:1A:79:11:22:33") =
        StalkerCredentials(portal = portal, mac = mac, serial = "SN123", deviceId = "DEV1", deviceId2 = "DEV2", signature = "SIG")

    // ── Handshake ──

    @Test
    fun `handshake devolve o token e leva a identidade no cookie`() = runBlocking {
        val fake = FakeApi(listOf("action=handshake" to { 200 to """{"js":{"token":"tok123"}}""".toByteArray() }))
        val c = creds()
        assertEquals("tok123", StalkerPortal.handshake(cliente(fake), c))
        assertEquals(1, fake.urls.size)
        assertTrue(fake.urls[0].contains("type=stb"))
        assertTrue(fake.urls[0].contains("action=handshake"))
        assertTrue(fake.urls[0].contains("JsHttpRequest=1-xml"))
        assertTrue(fake.cookies[0]!!.contains("mac=00:1A:79:11:22:33"))
        assertTrue(fake.agents[0] == StalkerPortal.MAG_USER_AGENT)
    }

    @Test
    fun `handshake com cookie completo leva serial device ids e assinatura`() = runBlocking {
        val fake = FakeApi(listOf("action=handshake" to { 200 to """{"js":{"token":"t"}}""".toByteArray() }))
        StalkerPortal.handshake(cliente(fake), creds())
        val cookie = fake.cookies[0]!!
        assertTrue(cookie.contains("sn=SN123"))
        assertTrue(cookie.contains("device_id=DEV1"))
        assertTrue(cookie.contains("device_id2=DEV2"))
        assertTrue(cookie.contains("signature=SIG"))
        // O token NÃO vai no handshake (ainda não existe).
        assertFalse(cookie.contains("token="))
    }

    @Test
    fun `cookieOf leva o token nas chamadas depois do handshake`() {
        val cookie = StalkerPortal.cookieOf(creds(), "tok9")
        assertTrue(cookie.contains("token=tok9"))
        assertTrue(cookie.contains("mac=00:1A:79:11:22:33"))
        // Sem token: o cookie fica sem a entrada.
        assertFalse(StalkerPortal.cookieOf(creds(), null).contains("token="))
    }

    @Test
    fun `handshake com erro do portal traz o motivo na mensagem`() = runBlocking {
        val fake = FakeApi(listOf("action=handshake" to { 403 to """{"error":"Access denied"}""".toByteArray() }))
        val e = runCatching { StalkerPortal.handshake(cliente(fake), creds()) }.exceptionOrNull()
        assertEquals(true, e is IllegalStateException)
        assertTrue(e!!.message!!.contains("HTTP 403"))
        assertTrue(e.message!!.contains("Access denied"))
    }

    @Test
    fun `handshake sem token no corpo falha com motivo`() = runBlocking {
        val fake = FakeApi(listOf("action=handshake" to { 200 to """{"js":{}}""".toByteArray() }))
        val e = runCatching { StalkerPortal.handshake(cliente(fake), creds()) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("não entregou o token"))
    }

    // ── Canais ──

    @Test
    fun `channels fluxo completo - handshake generos get_all_channels`() = runBlocking {
        val fake = FakeApi(
            listOf(
                "action=handshake" to { 200 to """{"js":{"token":"tok"}}""".toByteArray() },
                "action=get_genres" to { 200 to """{"js":[{"id":"1","title":"Notícias"},{"id":"2","title":"Esportes"}]}""".toByteArray() },
                "action=get_all_channels" to { 200 to """{"js":{"data":[
                    {"id":"10","name":"Canal A","number":"101","tv_genre_id":"1","logo":"http://l/a.png","cmd":"ffmpeg http://s/a.m3u8"},
                    {"id":"11","name":"Canal B","number":"205","tv_genre_id":"2","cmd":"auto http://s/b.m3u8"}
                ]}}""".toByteArray() },
            ),
        )
        val lista = StalkerPortal.channels(cliente(fake), creds())
        assertEquals(2, lista.size)
        assertEquals("Canal A", lista[0].name)
        assertEquals("Notícias", lista[0].genre)
        // Correção do review do lote 13: o protocolo usa "number" (não "num")
        // e o portal devolve em STRING — os valores NÃO coincidem com a
        // posição, então o teste prova o mapeamento de verdade (antes, com
        // "num", o default i+1 mascarava o campo errado).
        assertEquals(101, lista[0].number)
        assertEquals(205, lista[1].number)
        assertEquals("ffmpeg http://s/a.m3u8", lista[0].cmd)
        assertEquals("Esportes", lista[1].genre)
        assertEquals(3, fake.urls.size)
        assertTrue(fake.urls[1].contains("action=get_genres"))
        assertTrue(fake.urls[2].contains("action=get_all_channels"))
        // Token do handshake vai no cookie das duas chamadas seguintes.
        assertTrue(fake.cookies[1]!!.contains("token=tok"))
        assertTrue(fake.cookies[2]!!.contains("token=tok"))
    }

    @Test
    fun `parseChannels aceita js array direto e descarta canal sem cmd ou id`() {
        val json = """{"js":[{"name":"sem cmd","id":"1"},{"cmd":"ffmpeg http://s/x","id":""},{"cmd":"vlc http://s/y","id":"7","name":"Y"}]}"""
        val lista = StalkerPortal.parseChannels(json, emptyMap())
        assertEquals(1, lista.size)
        assertEquals("7", lista[0].id)
        assertEquals("vlc http://s/y", lista[0].cmd)
        assertEquals("http://s/y", StalkerPortal.stripCmdPrefix(lista[0].cmd))
    }

    @Test
    fun `parseChannels com corpo estranho devolve lista vazia sem lançar`() {
        assertTrue(StalkerPortal.parseChannels("não é json", emptyMap()).isEmpty())
        assertTrue(StalkerPortal.parseChannels("""{"js":"texto"}""", emptyMap()).isEmpty())
        assertTrue(StalkerPortal.parseChannels("""{"outro":1}""", emptyMap()).isEmpty())
        assertTrue(StalkerPortal.parseChannels("""{"js":{"data":[]}}""", emptyMap()).isEmpty())
    }

    // ── Link ──

    @Test
    fun `createLink devolve a url sem o prefixo e leva o cmd encoded`() = runBlocking {
        val fake = FakeApi(listOf("action=create_link" to { 200 to """{"js":{"cmd":"ffmpeg http://s/live/a.m3u8"}}""".toByteArray() }))
        val url = StalkerPortal.createLink(cliente(fake), creds(), "tok", "ffmpeg http://s/live/a.m3u8")
        assertEquals("http://s/live/a.m3u8", url)
        assertTrue(fake.urls[0].contains("action=create_link"))
        assertTrue(fake.urls[0].contains("cmd=ffmpeg%20http"))
        assertTrue(fake.urls[0].contains("forced_storage=undefined"))
    }

    @Test
    fun `createLink com o portal falhando cai no cmd cru sem prefixo`() = runBlocking {
        val fake = FakeApi(listOf("action=create_link" to { 500 to ByteArray(0) }))
        val url = StalkerPortal.createLink(cliente(fake), creds(), "tok", "auto http://s/direto.ts")
        assertEquals("http://s/direto.ts", url)
    }

    @Test
    fun `createLink com erro declarado no corpo lança com o motivo - não cai no cmd cru`() = runBlocking {
        // Correção do review do lote 13: o handshake acabou de aceitar o token,
        // então erro DECLARADO no create_link é recusa real (conta/canal) — o
        // motivo tem que chegar ao usuário; o cmd cru silenciaria a recusa.
        val fake = FakeApi(listOf("action=create_link" to { 200 to """{"error":"no such channel"}""".toByteArray() }))
        val e = runCatching { StalkerPortal.createLink(cliente(fake), creds(), "tok", "http://s/ja-direto.m3u8") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("não entregou o link"))
        assertTrue(e.message!!.contains("no such channel"))
    }

    @Test
    fun `createLink sem url em lugar nenhum falha com o motivo do portal`() = runBlocking {
        val fake = FakeApi(listOf("action=create_link" to { 200 to """{"error":"link off"}""".toByteArray() }))
        val e = runCatching { StalkerPortal.createLink(cliente(fake), creds(), "tok", "udp://@239.1.1.1:5000") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("não entregou o link"))
        assertTrue(e.message!!.contains("link off"))
    }

    @Test
    fun `stripCmdPrefix tira os prefixos conhecidos e mantém cmd sem prefixo`() {
        assertEquals("http://s/a", StalkerPortal.stripCmdPrefix("ffmpeg http://s/a"))
        assertEquals("http://s/b", StalkerPortal.stripCmdPrefix("auto http://s/b"))
        assertEquals("http://s/c", StalkerPortal.stripCmdPrefix("vlc http://s/c"))
        assertEquals("http://s/d", StalkerPortal.stripCmdPrefix("av http://s/d"))
        assertEquals("http://s/e", StalkerPortal.stripCmdPrefix("http://s/e"))
        assertEquals("ffmpeghttp://s/f", StalkerPortal.stripCmdPrefix("ffmpeghttp://s/f"))
    }

    // ── Portal / MAC ──

    @Test
    fun `normalizePortal aceita com e sem esquema e corta o fim`() {
        assertEquals("http://portal.exemplo.com/c", StalkerPortal.normalizePortal("http://portal.exemplo.com/c/portal.php"))
        assertEquals("http://portal.exemplo.com/c", StalkerPortal.normalizePortal("http://portal.exemplo.com/c/server/load.php"))
        assertEquals("http://portal.exemplo.com/c", StalkerPortal.normalizePortal("portal.exemplo.com/c/"))
        assertEquals("http://portal.exemplo.com", StalkerPortal.normalizePortal("portal.exemplo.com"))
        assertNull(StalkerPortal.normalizePortal(""))
        assertNull(StalkerPortal.normalizePortal("   "))
        assertNull(StalkerPortal.normalizePortal("não é endereço"))
    }

    @Test
    fun `macValida e newMac - faixa MAG e formato XX-X6`() {
        assertTrue(StalkerPortal.macValida("00:1A:79:00:00:00"))
        assertTrue(StalkerPortal.macValida("a1:b2:c3:d4:e5:f6"))
        assertFalse(StalkerPortal.macValida("00:1A:79:00:00"))
        assertFalse(StalkerPortal.macValida("00-1A-79-00-00-00"))
        assertFalse(StalkerPortal.macValida(""))
        val mac = StalkerPortal.newMac()
        assertTrue(StalkerPortal.macValida(mac))
        assertTrue(mac.startsWith("00:1A:79:"))
        // Gerados em sequência não colidem (24 bits de espaço — 3 bytes
        // aleatórios; colisão desprezível para o número de fontes de um app).
        assertFalse(StalkerPortal.newMac() == mac && StalkerPortal.newMac() == mac && StalkerPortal.newMac() == mac)
    }

    @Test
    fun `parseToken e portalError não lançam em corpo estranho`() {
        assertNull(StalkerPortal.parseToken("não é json"))
        assertNull(StalkerPortal.parseToken("""{"js":{}}"""))
        assertNull(StalkerPortal.parseToken("""{"js":{"token":""}}"""))
        assertNull(StalkerPortal.portalError("não é json"))
        assertEquals("Erro", StalkerPortal.portalError("""{"error":"Erro"}"""))
    }
}
