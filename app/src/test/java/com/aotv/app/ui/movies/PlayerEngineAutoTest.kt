package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 11 (lote v1.54.0) — modo Automático do motor: anime → Libmpv,
 * HDR/Dolby Vision → ExoPlayer, resto → ExoPlayer; detecção de HDR e de
 * anime no rótulo/gênero. Ressalva do doc: o anime → Libmpv só vale
 * depois de o mpv.create() sobreviver no aparelho (Fix A).
 */
class PlayerEngineAutoTest {

    @Test
    fun `resolveAutoPlaybackEngine - anime vai pro Libmpv, HDR e resto ficam no ExoPlayer`() {
        assertEquals(PlayerEngineMode.LIBMPV, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = false))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = true))
        assertEquals(PlayerEngineMode.EXOPLAYER, resolveAutoPlaybackEngine(isAnime = false, isHdrDolby = false))
        // Anime E HDR: a regra do anime vem primeiro (o doc do CinemaOS diz
        // "anime → mpv, HDR → ExoPlayer" — aqui o anime decide, pois é o
        // caso que mais ganha com o mpv; registrado no KDoc).
        assertEquals(PlayerEngineMode.LIBMPV, resolveAutoPlaybackEngine(isAnime = true, isHdrDolby = true))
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
