package com.aotv.app.data.recordings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes da reserva de conexão (OwnTV item 14, lote v1.54.0) — as partes
 * PURAS do [ConnectionReserve] (host, casamento de fonte, veredito e parsing
 * do JSON "sources"). A chamada HTTP em si fica no RecordingService (fail-open
 * documentado) e não é coberta aqui.
 */
class ConnectionReserveTest {

    private fun fonte(server: String, user: String = "joao", pass: String = "pw") =
        ConnectionReserve.FonteXtream(server, user, pass)

    // ---------- hostDe ----------

    @Test
    fun `host de url http e https, minúscula, sem porta`() {
        assertEquals("servidor.provedor.com", ConnectionReserve.hostDe("http://SERVIDOR.provedor.com:8080/live/user/pw/123.m3u8"))
        assertEquals("servidor.provedor.com", ConnectionReserve.hostDe("https://servidor.provedor.com/x.ts?token=1"))
    }

    @Test
    fun `url sem host devolve null (não chuta)`() {
        assertNull(ConnectionReserve.hostDe("não é url"))
        assertNull(ConnectionReserve.hostDe(""))
    }

    // ---------- casaFonte ----------

    @Test
    fun `casa a fonte cujo servidor tem o mesmo host do canal`() {
        val fontes = listOf(
            fonte("http://outro.com:80"),
            fonte("http://servidor.provedor.com:25461", user = "joao"),
        )
        val casa = ConnectionReserve.casaFonte("http://servidor.provedor.com:25461/live/joao/pw/123.ts", fontes)
        assertEquals("joao", casa?.user)
    }

    @Test
    fun `host diferente não casa — canal de lista M3U não pergunta a Xtream`() {
        val fontes = listOf(fonte("http://servidor.provedor.com:25461"))
        assertNull(ConnectionReserve.casaFonte("http://cdn-m3u.com/stream/1.ts", fontes))
    }

    @Test
    fun `sem fonte nenhuma não casa`() {
        assertNull(ConnectionReserve.casaFonte("http://servidor.com/x.ts", emptyList()))
    }

    // ---------- avaliar ----------

    @Test
    fun `provedor sem limite declarado pode gravar`() {
        assertNull(ConnectionReserve.avaliar(maxConnections = 0, activeConnections = 3))
        assertNull(ConnectionReserve.avaliar(maxConnections = 0, activeConnections = 0))
    }

    @Test
    fun `ainda sobra conexão DEPOIS da gravação pode gravar`() {
        // max 3, 1 em uso: a gravação toma a 2ª e sobra 1 → pode.
        assertNull(ConnectionReserve.avaliar(maxConnections = 3, activeConnections = 1))
        assertNull(ConnectionReserve.avaliar(maxConnections = 3, activeConnections = 0))
    }

    @Test
    fun `conta de 1 conexão com a reserva ligada não grava (a reserva é estrita)`() {
        // Gravar tomaria a única conexão — o assistente ficaria sem nenhuma.
        assertTrue(ConnectionReserve.avaliar(maxConnections = 1, activeConnections = 0) != null)
    }

    @Test
    fun `última conexão livre é reservada — recusa com motivo legível`() {
        // max 2, 1 em uso: a gravação tomaria a última livre.
        val motivo = ConnectionReserve.avaliar(maxConnections = 2, activeConnections = 1)
        assertTrue(motivo!!.contains("Reserva de conexão"))
        assertTrue(motivo.contains("1 de 2"))
        assertTrue(motivo.contains("Manter uma conexão livre"))
    }

    @Test
    fun `estourado por completo também recusa`() {
        assertTrue(ConnectionReserve.avaliar(maxConnections = 1, activeConnections = 2) != null)
    }

    // ---------- fontesDe ----------

    @Test
    fun `json das prefs sources devolve só as Xtream com credenciais`() {
        val json = """
            [
              {"id":"a","type":"M3U","url":"http://lista.com/lista.m3u"},
              {"id":"b","type":"XTREAM","server":"http://servidor.provedor.com:25461","user":"joao","pass":"pw"},
              {"id":"c","type":"STALKER","server":"http://portal.com/c/"},
              {"id":"d","type":"XTREAM","server":"","user":"x","pass":"y"}
            ]
        """.trimIndent()
        val fontes = ConnectionReserve.fontesDe(json)
        assertEquals(1, fontes.size)
        assertEquals("http://servidor.provedor.com:25461", fontes[0].server)
        assertEquals("joao", fontes[0].user)
        assertEquals("pw", fontes[0].pass)
    }

    @Test
    fun `json ilegível devolve lista vazia (fail-open)`() {
        assertTrue(ConnectionReserve.fontesDe("não é json").isEmpty())
        assertTrue(ConnectionReserve.fontesDe("").isEmpty())
    }
}
