package com.aotv.app.data.party

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * Testes do Lote 19 pela internet (CinemaOS 18) — só as decisões PURAS:
 * a normalização do endereço do servidor ([PartyInternetServer]) e o modo
 * acompanhante ([PartyCompanion]). A rede em si (OkHttp, WebRTC) não é
 * testável aqui — é o mesmo corte dos testes da caixa LAN.
 */
class PartyInternetTest {

    // ── PartyInternetServer.normalizeUrl ──────────────────────────────────

    @Test
    fun `normalizeUrl aceita host com porta e completa o esquema http`() {
        assertEquals("http://192.168.1.10:8095", PartyInternetServer.normalizeUrl("192.168.1.10:8095"))
    }

    @Test
    fun `normalizeUrl mantem https e remove a barra final`() {
        assertEquals("https://party.meudominio.com", PartyInternetServer.normalizeUrl("https://party.meudominio.com/"))
        assertEquals("https://party.meudominio.com:8443", PartyInternetServer.normalizeUrl(" https://party.meudominio.com:8443 "))
    }

    @Test
    fun `normalizeUrl recusa vazio espaco ou endereco sem host`() {
        assertNull(PartyInternetServer.normalizeUrl(""))
        assertNull(PartyInternetServer.normalizeUrl("   "))
        assertNull(PartyInternetServer.normalizeUrl("http://meu servidor:8095"))
        assertNull(PartyInternetServer.normalizeUrl("https://"))
    }

    @Test
    fun `normalizeUrl nao inventa porta nem reescreve o caminho`() {
        assertEquals(
            "http://192.168.1.10:8095/sinalizacao",
            PartyInternetServer.normalizeUrl("192.168.1.10:8095/sinalizacao"),
        )
    }

    // ── PartyCompanion.mediaFlags ─────────────────────────────────────────

    @Test
    fun `acompanhante desliga voz e camera mesmo com as duas ligadas no perfil`() {
        val flags = PartyCompanion.mediaFlags(voiceEnabled = true, cameraEnabled = true, companionMode = true)
        assertFalse(flags.voiceOn)
        assertFalse(flags.cameraOn)
    }

    @Test
    fun `fora do modo acompanhante as escolhas do perfil valem`() {
        assertEquals(
            PartyCompanion.MediaFlags(voiceOn = true, cameraOn = false),
            PartyCompanion.mediaFlags(voiceEnabled = true, cameraEnabled = false, companionMode = false),
        )
        assertEquals(
            PartyCompanion.MediaFlags(voiceOn = false, cameraOn = true),
            PartyCompanion.mediaFlags(voiceEnabled = false, cameraEnabled = true, companionMode = false),
        )
    }

    // ── Código da sessão (o que viaja no convite pela internet) ───────────

    @Test
    fun `codigo gerado com SecureRandom tem 6 caracteres do alfabeto valido`() {
        val random = SecureRandom()
        repeat(50) {
            val code = WatchParty.generateCode(random)
            assertTrue(WatchParty.isValidCode(code))
            assertEquals(WatchParty.CODE_LENGTH, code.length)
            assertTrue(code.all { it in "ABCDEFGHJKMNPQRSTUVWXYZ23456789" })
            assertFalse(code.any { it in "OIL0" }) // os que confundem ao ditar não entram
        }
    }

    @Test
    fun `normalizar codigo aceita o colado com espaco e caixa baixa`() {
        assertEquals("K7M2QX", WatchParty.normalizeCode(" k7m2qx "))
        assertTrue(WatchParty.isValidCode(WatchParty.normalizeCode("k7m2qx")))
        assertFalse(WatchParty.isValidCode("K7M2Q"))      // curto demais
        assertFalse(WatchParty.isValidCode("K7M2QO"))     // O não existe no alfabeto
    }
}
