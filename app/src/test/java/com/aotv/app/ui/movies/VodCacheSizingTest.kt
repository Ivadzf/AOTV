package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 9 (lote v1.54.0) — dimensionamento do cache de VOD em disco:
 * 100 MB–64 GB, reserva de 1 GB livre sempre, auto = 25% do livre (teto 2 GB),
 * manual = o valor escolhido; modo desconhecido/desligado = 0.
 */
class VodCacheSizingTest {

    private val mb = 1024L * 1024
    private val gb = 1024L * mb
    private val reserva = VodCacheSizing.FREE_RESERVE_BYTES

    @Test
    fun `manual usa o valor escolhido e clampa ao teto de 64 GB`() {
        val livre = 100L * gb
        assertEquals(500L * mb, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 500L * mb, livre))
        // Pedir mais que o teto: fica no teto (o aparelho tem de sobra).
        assertEquals(VodCacheSizing.MAX_BYTES, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 500L * gb, livre))
        // Pedir menos que o piso: desliga (um cache de 60 MB não vale a pasta).
        assertEquals(0L, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 50L * mb, livre))
    }

    @Test
    fun `auto usa 25 por cento do livre com teto de 2 GB`() {
        // Livre de 4 GB → 25% = 1 GB (abaixo do teto).
        assertEquals(1L * gb, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_AUTO, 0L, 4L * gb))
        // Livre de 40 GB → 25% passaria do teto: fica em 2 GB.
        assertEquals(VodCacheSizing.AUTO_MAX_BYTES, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_AUTO, 0L, 40L * gb))
    }

    @Test
    fun `reserva de 1 GB livre é inegociável`() {
        // Livre = reserva + 100 MB exatos: o utilizável é o piso — passa.
        assertEquals(100L * mb, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 500L * mb, reserva + 100L * mb))
        // Livre = reserva + 99 MB: o utilizável fica abaixo do piso → desliga.
        assertEquals(0L, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 500L * mb, reserva + 99L * mb))
        // Livre menor que a reserva (aparelho lotado): desliga, nunca empurra
        // o aparelho para menos de 1 GB livre.
        assertEquals(0L, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_AUTO, 0L, reserva - mb))
        assertEquals(0L, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_AUTO, 0L, 0L))
    }

    @Test
    fun `manual acima do espaço utilizável cai para o utilizável`() {
        val livre = reserva + 300L * mb
        assertEquals(300L * mb, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_MANUAL, 8L * gb, livre))
    }

    @Test
    fun `modo desligado ou desconhecido é 0`() {
        val livre = 100L * gb
        assertEquals(0L, VodCacheSizing.resolveBytes(VodCacheSizing.MODE_OFF, 8L * gb, livre))
        assertEquals(0L, VodCacheSizing.resolveBytes("qualquer", 8L * gb, livre))
        assertEquals(0L, VodCacheSizing.resolveBytes("", 8L * mb, livre))
    }

    @Test
    fun `constantes batem com a spec do CinemaOS`() {
        assertEquals(100L * mb, VodCacheSizing.MIN_BYTES)
        assertEquals(64L * gb, VodCacheSizing.MAX_BYTES)
        assertEquals(1L * gb, reserva)
        assertTrue(VodCacheSizing.AUTO_FRACTION in 0.0..1.0)
    }
}
