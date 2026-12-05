package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 11 (lote v1.54.0) — modo Automático do motor: anime → Libmpv,
 * HDR/Dolby Vision → ExoPlayer, resto → ExoPlayer; detecção de HDR e de
 * anime no rótulo/gênero. Ressalva do doc TRAVADA EM CÓDIGO (correção do
 * review do lote 7): o anime → Libmpv só vale com a prova do mpv
 * (mpvProven = o mpv.create() já sobreviveu no aparelho, flag
 * pref_mpv_create_proven_v1); sem a prova, o anime fica no ExoPlayer — o
 * Auto nunca roteia p/ um motor que crasha o app.
 */
class PlayerEngineAutoTest {

    @Test
    fun `resolveAutoPlaybackEngine - anime sem prova do mpv fica no ExoPlayer, com prova vai pro Libmpv`() {
        // SEM prova (default false — o estado de todo aparelho enquanto o
        // Fix A não passar): o anime NUNCA vai pro Libmpv, mesmo com HDR.
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = false))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = true))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = false, mpvProven = false))
        // COM prova (flag setada logo após um mpv.create() sobreviver): a
        // regra do anime vale — e o anime decide sobre o HDR (o caso que
        // mais ganha com o mpv; registrado no KDoc).
        assertEquals(PlayerEngineMode.LIBMPV, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = false, mpvProven = true))
        assertEquals(PlayerEngineMode.LIBMPV, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = true, mpvProven = true))
    }

    @Test
    fun `resolveAutoPlaybackEngine - HDR e resto ficam no ExoPlayer com ou sem prova do mpv`() {
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = true))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = false))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = true, mpvProven = true))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = false, mpvProven = true))
    }

    @Test
    fun `fromId - auto resolve e desconhecido continua caindo no ExoPlayer`() {
        assertEquals(PlayerEngineMode.AUTO, PlayerEngineMode.fromId("auto"))
        assertEquals(PlayerEngineMode.EXOPLAYER, PlayerEngineMode.fromId("exoplayer"))
        assertEquals(PlayerEngineMode.LIBMPV, PlayerEngineMode.fromId("libmpv"))
        assertEquals(PlayerEngineMode.EXTERNAL, PlayerEngineMode.fromId("external"))
        assertEquals(PlayerEngineMode.EXOPLAYER, PlayerEngineMode.fromId("qualquer-coisa"))
    }

    @Test
    fun `isHdrDolbyLabel - HDR, Dolby Vision, HLG e BT2020 no rótulo`() {
        assertTrue(isHdrDolbyLabel("FrostStream · Prism · 4K HDR 10-bit HEVC"))
        assertTrue(isHdrDolbyLabel("HDR10+ REMUX"))
        assertTrue(isHdrDolbyLabel("Dolby Vision · WEB-DL"))
        assertTrue(isHdrDolbyLabel("dovi 2160p"))
        assertTrue(isHdrDolbyLabel("Série HLG 1080p"))
        assertTrue(isHdrDolbyLabel("Release BT.2020"))
        assertFalse(isHdrDolbyLabel("1080p x264 AAC"))
        assertFalse(isHdrDolbyLabel("WEB-DL 4K HEVC"))
        assertFalse(isHdrDolbyLabel(""))
    }

    @Test
    fun `isAnimeContent - gêneros do catálogo (TMDB Animação ou Animation)`() {
        assertTrue(isAnimeContent(listOf("Animação", "Aventura")))
        assertTrue(isAnimeContent(listOf("Action", "Animation")))
        assertTrue(isAnimeContent(listOf("animation")))
        assertFalse(isAnimeContent(listOf("Drama", "Ação")))
        assertFalse(isAnimeContent(emptyList()))
    }
}
