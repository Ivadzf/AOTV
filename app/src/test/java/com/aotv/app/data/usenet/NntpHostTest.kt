// ─── teste: NntpHost (lote 10, JOTV 1.0.33 item 12) ───
package com.aotv.app.data.usenet

import org.junit.Assert.assertEquals
import org.junit.Test

class NntpHostTest {

    @Test
    fun `url completa colada vira so o dominio`() {
        assertEquals(
            "news.provedor.com",
            NntpHost.normalizar("https://news.provedor.com:563/caminho"),
        )
    }

    @Test
    fun `usuario e senha colados antes do host saem`() {
        assertEquals(
            "news.provedor.com",
            NntpHost.normalizar("https://usuario:senha@news.provedor.com:563"),
        )
    }

    @Test
    fun `host com porta sem esquema tambem normaliza`() {
        assertEquals("news.provedor.com", NntpHost.normalizar("news.provedor.com:119"))
    }

    @Test
    fun `host com caminho sem porta corta o caminho`() {
        assertEquals("news.provedor.com", NntpHost.normalizar("nntp://news.provedor.com/caminho/longo"))
    }

    @Test
    fun `host limpo nao muda`() {
        assertEquals("news.provedor.com", NntpHost.normalizar("news.provedor.com"))
        assertEquals("news.provedor.com", NntpHost.normalizar("  news.provedor.com  "))
    }

    @Test
    fun `ipv6 com porta nao e partido`() {
        // O regex de porta exige host sem ":" — um literal IPv6 passa inteiro.
        assertEquals("[2001:db8::1]:563", NntpHost.normalizar("[2001:db8::1]:563"))
    }

    @Test
    fun `entrada em branco volta em branco`() {
        assertEquals("", NntpHost.normalizar(""))
        assertEquals("", NntpHost.normalizar("   "))
    }

    @Test
    fun `valor de porta nao numerica nao e cortado como porta`() {
        // "host:abc" não casa o regex de porta — sai como veio (mesma regra do JOTV).
        assertEquals("host:abc", NntpHost.normalizar("host:abc"))
    }
}
