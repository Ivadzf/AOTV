package com.aotv.app.data.remote

import com.aotv.app.data.remote.LanPinGuard.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanPinGuardTest {

    private var now = 1_000L
    private val guard = LanPinGuard(pin = "123456", nowMs = { now })

    private fun wrong() = guard.check("000000")

    @Test
    fun `PIN novo tem o tamanho pedido, so digitos, e muda a cada chamada`() {
        val pins = List(200) { LanPinGuard.newPin() }
        assertTrue(pins.all { it.length == LanPinGuard.PIN_LENGTH && it.all(Char::isDigit) })
        assertTrue("200 PINs iguais seria sorte demais", pins.toSet().size > 1)
        assertEquals(8, LanPinGuard.newPin(length = 8).length)
    }

    @Test
    fun `PIN certo passa e errado e recusado, inclusive de tamanho diferente`() {
        assertEquals(Verdict.OK, guard.check("123456"))
        assertEquals(Verdict.WRONG, guard.check("123457"))
        assertEquals(Verdict.WRONG, guard.check("12345"))
        assertEquals(Verdict.WRONG, guard.check("1234567"))
    }

    @Test
    fun `zeros a esquerda valem`() {
        val g = LanPinGuard(pin = "004217")
        assertEquals(Verdict.OK, g.check("004217"))
        assertEquals(Verdict.WRONG, g.check("4217"))
    }

    @Test
    fun `sem PIN ou com campo vazio recusa mas nao conta tentativa`() {
        // Navegador pedindo /favicon.ico, link "?pin=" vazio etc.: nunca pode trancar o usuario.
        repeat(100) {
            assertEquals(Verdict.MISSING, guard.check(null))
            assertEquals(Verdict.MISSING, guard.check(""))
        }
        assertFalse(guard.isLocked())
        assertEquals(Verdict.OK, guard.check("123456"))
    }

    @Test
    fun `cinco erros seguidos disparam a espera e ate o PIN certo e recusado`() {
        repeat(LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) { assertEquals(Verdict.WRONG, wrong()) }
        assertTrue(guard.isLocked())
        assertEquals(60, guard.retryAfterSeconds())
        assertEquals(Verdict.LOCKED, guard.check("123456"))
        assertEquals(Verdict.LOCKED, guard.check("000000"))
        assertEquals(Verdict.LOCKED, guard.check(null))
    }

    @Test
    fun `a espera acaba sozinha e retryAfter arredonda para cima`() {
        repeat(LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) { wrong() }
        now += 59_000L
        assertEquals(1, guard.retryAfterSeconds())
        assertTrue(guard.isLocked())
        now += 1_001L
        assertFalse(guard.isLocked())
        assertEquals(0, guard.retryAfterSeconds())
        assertEquals(Verdict.OK, guard.check("123456"))
    }

    @Test
    fun `acertar zera a contagem de erros seguidos`() {
        repeat(4) { wrong() }
        assertEquals(Verdict.OK, guard.check("123456"))
        repeat(4) { assertEquals(Verdict.WRONG, wrong()) }
        assertFalse(guard.isLocked())
        wrong() // 5o erro seguido depois do acerto
        assertTrue(guard.isLocked())
    }

    @Test
    fun `vinte erros no total travam de vez ate reabrir a tela`() {
        repeat(LanPinGuard.MAX_TOTAL_FAILURES / LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) {
            repeat(LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) { assertEquals(Verdict.WRONG, wrong()) }
            now += LanPinGuard.COOLDOWN_MS + 1
        }
        // A espera de 60 s ja passou, mas o bloqueio definitivo continua.
        now += 10 * 60_000L
        assertTrue(guard.isLocked())
        assertEquals(0, guard.retryAfterSeconds())
        assertEquals(Verdict.LOCKED, guard.check("123456"))
    }

    @Test
    fun `depois da trava definitiva um guarda novo, de tela reaberta, volta a funcionar`() {
        repeat(LanPinGuard.MAX_TOTAL_FAILURES / LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) {
            repeat(LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) { wrong() }
            now += LanPinGuard.COOLDOWN_MS + 1
        }
        val fresh = LanPinGuard.withNewPin()
        assertFalse(fresh.isLocked())
        assertNotEquals("", fresh.pin)
        assertEquals(Verdict.OK, fresh.check(fresh.pin))
    }

    @Test
    fun `relogio com origem negativa nao trava no inicio`() {
        // System.nanoTime() pode ser negativo; o guarda compara diferencas, nao valores absolutos.
        now = -5_000_000L
        assertFalse(guard.isLocked())
        assertEquals(Verdict.OK, guard.check("123456"))
        repeat(LanPinGuard.MAX_FAILURES_BEFORE_COOLDOWN) { wrong() }
        assertTrue(guard.isLocked())
        now += LanPinGuard.COOLDOWN_MS + 1
        assertFalse(guard.isLocked())
    }
}
