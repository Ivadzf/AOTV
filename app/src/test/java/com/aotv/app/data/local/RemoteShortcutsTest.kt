package com.aotv.app.data.local

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes dos atalhos do controle remoto (OwnTV item 26, lote v1.54.0) —
 * parse/encode, regra de substituição, teclas reservadas e a decisão de
 * toque curto/longo do despachante (pura, sem KeyEvent construído).
 */
class RemoteShortcutsTest {

    private val atalho = RemoteShortcut(
        KeyEvent.KEYCODE_PROG_BLUE, RemoteShortcutPress.SHORT, RemoteShortcutAction.OPEN_LIVE,
    )
    private val atalhoLongo = RemoteShortcut(
        KeyEvent.KEYCODE_INFO, RemoteShortcutPress.LONG, RemoteShortcutAction.PROGRAMME_INFO,
    )

    // ── Parse/encode ─────────────────────────────────────────────────────────

    @Test
    fun `encode e parse voltam iguais`() {
        val lista = listOf(atalho, atalhoLongo)
        assertEquals(lista, RemoteShortcuts.parse(RemoteShortcuts.encode(lista)))
    }

    @Test
    fun `parse de JSON vazio, nulo ou quebrado devolve lista vazia`() {
        assertTrue(RemoteShortcuts.parse(null).isEmpty())
        assertTrue(RemoteShortcuts.parse("").isEmpty())
        assertTrue(RemoteShortcuts.parse("   ").isEmpty())
        assertTrue(RemoteShortcuts.parse("não é json").isEmpty())
        assertTrue(RemoteShortcuts.parse("[{\"k\":1}]").isEmpty()) // sem ação
    }

    @Test
    fun `parse descarta ação desconhecida e keyCode zero`() {
        val raw = "[{\"k\":0,\"p\":\"short\",\"a\":\"OPEN_HOME\"}," +
            "{\"k\":101,\"p\":\"short\",\"a\":\"NAO_EXISTE\"}," +
            "{\"k\":102,\"p\":\"long\",\"a\":\"GUIDE\"}]"
        val lista = RemoteShortcuts.parse(raw)
        assertEquals(1, lista.size)
        assertEquals(RemoteShortcutAction.GUIDE, lista[0].action)
        assertEquals(RemoteShortcutPress.LONG, lista[0].press)
    }

    @Test
    fun `parse sem p é toque curto e duplicado fica o primeiro`() {
        val raw = "[{\"k\":50,\"a\":\"OPEN_HOME\"},{\"k\":50,\"p\":\"short\",\"a\":\"OPEN_SEARCH\"}]"
        val lista = RemoteShortcuts.parse(raw)
        assertEquals(1, lista.size)
        assertEquals(RemoteShortcutAction.OPEN_HOME, lista[0].action)
    }

    @Test
    fun `o mesmo botão pode ter curto e longo`() {
        val lista = listOf(
            RemoteShortcut(KeyEvent.KEYCODE_INFO, RemoteShortcutPress.SHORT, RemoteShortcutAction.SHOW_CONTROLS),
            atalhoLongo,
        )
        assertEquals(RemoteShortcutAction.SHOW_CONTROLS, RemoteShortcuts.actionFor(lista, KeyEvent.KEYCODE_INFO, RemoteShortcutPress.SHORT))
        assertEquals(RemoteShortcutAction.PROGRAMME_INFO, RemoteShortcuts.actionFor(lista, KeyEvent.KEYCODE_INFO, RemoteShortcutPress.LONG))
    }

    @Test
    fun `upsert troca a ação do mesmo botão e toque e preserva o outro toque`() {
        val lista = listOf(atalho, atalhoLongo)
        val nova = RemoteShortcut(KeyEvent.KEYCODE_PROG_BLUE, RemoteShortcutPress.SHORT, RemoteShortcutAction.OPEN_SEARCH)
        val saida = RemoteShortcuts.upsert(lista, nova)
        assertEquals(2, saida.size)
        assertEquals(RemoteShortcutAction.OPEN_SEARCH, RemoteShortcuts.actionFor(saida, KeyEvent.KEYCODE_PROG_BLUE, RemoteShortcutPress.SHORT))
        assertEquals(RemoteShortcutAction.PROGRAMME_INFO, RemoteShortcuts.actionFor(saida, KeyEvent.KEYCODE_INFO, RemoteShortcutPress.LONG))
    }

    // ── Teclas reservadas ────────────────────────────────────────────────────

    @Test
    fun `navegação, voltar, volume, dígitos e coloridas são reservados`() {
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_DPAD_CENTER))
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_BACK))
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_VOLUME_UP))
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_5))
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_NUMPAD_0))
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_PROG_RED))
        // Coloridas são RESERVADAS (já têm uso no player de filmes: fontes,
        // legendas e áudio) — o mesmo motivo do PROG_RED.
        assertNotNull(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_PROG_BLUE))
        assertFalse(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_INFO) != null)
        assertFalse(RemoteShortcuts.reservedReason(KeyEvent.KEYCODE_CHANNEL_UP) != null)
    }

    // ── Decisão curto/longo (despachante) ───────────────────────────────────

    @Test
    fun `só curto dispara no DOWN na hora`() {
        assertEquals(RemoteKeyStep.FIRE_SHORT_NOW, RemoteShortcuts.downStep(hasShort = true, hasLong = false))
    }

    @Test
    fun `com longo configurado o DOWN espera e a repetição dispara o longo uma vez`() {
        assertEquals(RemoteKeyStep.WAIT, RemoteShortcuts.downStep(hasShort = false, hasLong = true))
        assertEquals(RemoteKeyStep.WAIT, RemoteShortcuts.downStep(hasShort = true, hasLong = true))
        assertEquals(RemoteKeyStep.FIRE_LONG, RemoteShortcuts.repeatStep(hasLong = true, longFired = false))
        assertEquals(RemoteKeyStep.CONSUMED, RemoteShortcuts.repeatStep(hasLong = true, longFired = true))
        // tecla só com curto: repetições são consumidas (o curto já saiu no DOWN)
        assertEquals(RemoteKeyStep.CONSUMED, RemoteShortcuts.repeatStep(hasLong = false, longFired = false))
    }

    @Test
    fun `UP dispara o curto quando ele não saiu no DOWN`() {
        assertEquals(RemoteKeyStep.FIRE_SHORT_NOW, RemoteShortcuts.upStep(hasShort = true, hasLong = true, shortFired = false, longFired = false))
        assertEquals(RemoteKeyStep.CONSUMED, RemoteShortcuts.upStep(hasShort = true, hasLong = true, shortFired = false, longFired = true))
        assertEquals(RemoteKeyStep.CONSUMED, RemoteShortcuts.upStep(hasShort = true, hasLong = false, shortFired = true, longFired = false))
        // só longo: toque rápido não faz nada
        assertEquals(RemoteKeyStep.CONSUMED, RemoteShortcuts.upStep(hasShort = false, hasLong = true, shortFired = false, longFired = false))
        // sem atalho nenhum: ignora (a tecla passa reto)
        assertEquals(RemoteKeyStep.IGNORE, RemoteShortcuts.upStep(hasShort = false, hasLong = false, shortFired = false, longFired = false))
    }

    // ── Dígitos e rótulos ───────────────────────────────────────────────────

    @Test
    fun `digitOf cobre a 1ª fileira e o teclado numérico`() {
        assertEquals('0', RemoteShortcuts.digitOf(KeyEvent.KEYCODE_0))
        assertEquals('9', RemoteShortcuts.digitOf(KeyEvent.KEYCODE_9))
        assertEquals('7', RemoteShortcuts.digitOf(KeyEvent.KEYCODE_NUMPAD_7))
        assertNull(RemoteShortcuts.digitOf(KeyEvent.KEYCODE_A))
        assertNull(RemoteShortcuts.digitOf(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun `rótulos legíveis das teclas do controle`() {
        assertEquals("Tecla vermelha", RemoteShortcuts.keyCodeLabel(KeyEvent.KEYCODE_PROG_RED))
        assertEquals("CH +", RemoteShortcuts.keyCodeLabel(KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals("Info", RemoteShortcuts.keyCodeLabel(KeyEvent.KEYCODE_INFO))
        assertTrue(RemoteShortcuts.keyCodeLabel(5000).isNotBlank()) // desconhecida não explode
    }

    private fun assertNotNull(v: Any?) = assertTrue(v != null)
}
