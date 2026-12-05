package com.aotv.app.ui.movies

import com.aotv.app.data.local.ExtAudioPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PlayerExtrasTest {

    @Test
    fun `rotulo do atraso do som`() {
        assertEquals("Sincronia original", audioDelayLabel(0.0))
        assertEquals("Som atrasado 1,35 s", audioDelayLabel(1.35))
        assertEquals("Som adiantado 2 s", audioDelayLabel(-2.0))
        assertEquals("Som atrasado 0,05 s", audioDelayLabel(0.05))
        assertEquals("Som atrasado 0,5 s", audioDelayLabel(0.5))
        assertEquals("+1,35 s", syncValue(1.35))
        assertEquals("−0,05 s", syncValue(-0.05))
        assertEquals("0,00 s", syncValue(0.0))
        assertEquals("Legenda adiantada 0,5 s", subDelayLabel(-0.5))
    }

    @Test
    fun `passos somados nao acumulam erro`() {
        var d = 0.0
        repeat(7) { d = addDelay(d, 0.05) }
        assertEquals(0.35, d, 0.0)
        assertEquals(1.0, syncStep(0.05, 20), 0.0)
        assertEquals(-0.25, syncStep(-0.05, 6), 0.0)
        assertEquals(5.0, syncStep(1.0, 7), 0.0)
        assertEquals(-10.0, syncStep(-10.0, 30), 0.0)
    }

    @Test
    fun `assinatura ignora o link e separa espelhos`() {
        val a = MoviePlayerSource("Clube da Luta · Servidor Neon · 1080p · Dublado", "https://x/1?token=a", "FrostStream")
        val b = a.copy(url = "https://x/2?token=b")
        val c = a.copy(label = "Clube da Luta · Servidor Zeus · 1080p · Dublado")
        assertEquals(sourceSig(a, "Clube da Luta"), sourceSig(b, "Clube da Luta"))
        assertTrue(sourceSig(a, "Clube da Luta") != sourceSig(c, "Clube da Luta"))
    }

    @Test
    fun `imagem segue o som - sinal e teto do pulo`() {
        // Fora de 1,5 s o SOM pula (a imagem não acelera mais que isso).
        assertNull(seguirSom(1_501, 1f))
        assertNull(seguirSom(-1_501, 1f))
        // Zona morta de 25 ms: ruído de medição não vira correção.
        assertEquals(1f, seguirSom(10, 1f))
        // Som ADIANTADO (positivo) = imagem ACELERA (sinal invertido do
        // mecanismo antigo, em que o som é que seguia a imagem).
        val adiantado = seguirSom(100, 1f)!!
        val atrasado = seguirSom(-100, 1f)!!
        assertTrue(adiantado > 1f && adiantado <= 1.04f)
        assertTrue(atrasado < 1f && atrasado >= 0.96f)
        // A correção entra POR CIMA da velocidade base do usuário.
        assertEquals(1.5f, seguirSom(0, 1.5f))
        val comBase = seguirSom(100, 1.5f)!!
        assertTrue(comBase > 1.5f && comBase <= 1.5f * 1.04f + 0.001f)
        // Teto do pulo é o constante novo (1,5 s), não o 0,3 s antigo.
        assertTrue(seguirSom(1_000, 1f) != null)
        assertEquals(SOM_PULA_APOS_MS, 1_500L)
    }

    @Test
    fun `transmissao hls e dash nao sao arquivo direto`() {
        assertTrue(ehTransmissao("https://x.com/live/index.m3u8?token=abc"))
        assertTrue(ehTransmissao("https://x.com/live/index.MPD"))
        assertTrue(ehTransmissao("https://x.com/live/manifest.m3u8"))
        // Arquivo direto (MKV, MP4 e parecidos) e link sem extensão: não é transmissão.
        assertTrue(!ehTransmissao("https://x.com/filme.mkv"))
        assertTrue(!ehTransmissao("https://x.com/filme.mp4?token=abc"))
        assertTrue(!ehTransmissao("http://127.0.0.1:8080/nzb/stream"))
        assertTrue(!ehTransmissao(""))
        // Sufixo Kodi não disfarça: continua sendo transmissão.
        assertTrue(ehTransmissao("https://x.com/live.m3u8|Referer=https://y/"))
    }

    @Test
    fun `desligar audio do video decide pela url do video e nao pela do som`() {
        // Vídeo principal HLS + som externo em MP4: NÃO desliga (mexer em faixa
        // de HLS troca variante/perfil no meio — o mute por volume cobre).
        assertTrue(!desligarAudioDoVideoPara("https://x.com/live/index.m3u8?token=abc"))
        // Vídeo principal MP4 + som externo em HLS: DESLIGA (é o benefício do lote).
        assertTrue(desligarAudioDoVideoPara("https://x.com/filme.mp4"))
        assertTrue(desligarAudioDoVideoPara("https://x.com/filme.mkv"))
        // HLS principal com sufixo Kodi continua sendo transmissão.
        assertTrue(!desligarAudioDoVideoPara("https://x.com/live.m3u8|Referer=https://y/"))
        // URL do vídeo desconhecida/vazia = NÃO desliga (direção segura).
        assertTrue(!desligarAudioDoVideoPara(null))
        assertTrue(!desligarAudioDoVideoPara(""))
        assertTrue(!desligarAudioDoVideoPara("   "))
    }

    @Test
    fun `guarda no maximo 60 titulos, os mais recentes`() {
        val all = (1..65).associate { "MOVIE:$it" to ExtAudioPick("s", 0.0, it.toLong()) }
        val kept = keepNewest(all)
        assertEquals(60, kept.size)
        assertTrue("MOVIE:65" in kept && "MOVIE:5" !in kept && "MOVIE:6" in kept)
    }

    @Test
    fun `relogio conta a velocidade`() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = 21 * 3_600_000L + 4 * 60_000L
        assertEquals("21h04  ·  termina às 22h04", clockLine(now, 0, 3_600_000L, 1f, utc))
        assertEquals("21h04  ·  termina às 21h34", clockLine(now, 0, 3_600_000L, 2f, utc))
        assertEquals("21h04", clockLine(now, 0, 0, 1f, utc))
    }

    @Test
    fun `legenda srt com atraso`() {
        val cues = parseSubs("1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>Oi</i>\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nTudo bem?\r\n")
        assertEquals(2, cues.size)
        assertEquals("Oi", cueAt(cues, 1_500, 0))
        assertEquals("", cueAt(cues, 2_700, 0))
        assertEquals("Oi", cueAt(cues, 2_700, 500))
        assertEquals("Tudo bem?", cueAt(cues, 2_600, -500))
        assertEquals(1, parseSubs("WEBVTT\n\n00:01.000 --> 00:02.000\nVTT").size)
    }
}
