package com.aotv.app.data.party

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class PartySignalingLanTest {

    private val server = PartyLanServer("ABC123", "Filme", 0, "Anfitrião", "host123")
    private val base get() = "http://127.0.0.1:${server.port}"

    @Before
    fun abrir() {
        server.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (server.port == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("servidor não abriu", server.port > 0)
    }

    @After
    fun fechar() {
        server.stop()
    }

    private fun post(
        query: String,
        env: SignalEnvelope,
        secret: String? = null,
        code: String = "ABC123",
    ): Pair<Int, JSONObject> {
        val conn = URL("$base/party/signal?code=$code&$query").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        if (secret != null) conn.setRequestProperty("x-aotv-peer-secret", secret)
        conn.outputStream.use { it.write(env.toJson().toString().toByteArray()) }
        val status = conn.responseCode
        val text = (if (status < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        return status to runCatching { JSONObject(text) }.getOrDefault(JSONObject())
    }

    private fun hello(from: String, name: String) =
        SignalEnvelope(from = from, to = "host123", kind = "hello", payload = name)

    @Test
    fun `hello emite segredo e os demais envios exigem o segredo do peer`() {
        val (status, resposta) = post("", hello("peer1", "Convidado 1"))
        assertEquals(200, status)
        val segredo = resposta.optString("secret")
        assertTrue(segredo.isNotBlank())

        val (semSegredo, _) = post("", SignalEnvelope(from = "peer1", to = "*", kind = "ice", payload = "{}"))
        assertEquals(403, semSegredo)

        val (segredoErrado, _) = post("", SignalEnvelope(from = "peer1", to = "*", kind = "ice", payload = "{}"), secret = "0".repeat(32))
        assertEquals(403, segredoErrado)

        val (comSegredo, _) = post("", SignalEnvelope(from = "peer1", to = "*", kind = "ice", payload = "{}"), secret = segredo)
        assertEquals(200, comSegredo)
    }

    @Test
    fun `hello de id já registrado sem o segredo é recusado`() {
        val (_, primeira) = post("", hello("peer1", "Convidado 1"))
        val segredo = primeira.optString("secret")

        val (hijack, _) = post("", hello("peer1", "Impostor"))
        assertEquals(403, hijack)

        val (rebind, _) = post("", hello("peer1", "Convidado 1"), secret = segredo)
        assertEquals(200, rebind)
    }

    @Test
    fun `cada peer recebe o próprio segredo`() {
        val (_, a) = post("", hello("peer1", "Convidado 1"))
        val (_, b) = post("", hello("peer2", "Convidado 2"))
        val segredo1 = a.optString("secret")
        val segredo2 = b.optString("secret")
        assertTrue(segredo1.isNotBlank() && segredo2.isNotBlank())
        assertNotEquals(segredo1, segredo2)
    }

    @Test
    fun `código errado segue recusado antes de qualquer peer`() {
        val (status, _) = post("", hello("peer1", "Convidado 1"), code = "ERRADO")
        assertEquals(403, status)
    }
}
