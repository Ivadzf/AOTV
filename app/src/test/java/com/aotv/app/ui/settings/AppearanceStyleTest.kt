package com.aotv.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes dos motores puros do Lote 18 (OwnTV itens 30/31/33/34/35 —
 * Aparência). JUnit4 puro, sem Android.
 */
class AppearanceStyleTest {

    // ── Item 30 — Fonte da interface ────────────────────────────────────

    @Test
    fun `fonte - id desconhecido ou vazio volta ao Padrao`() {
        assertEquals(UiFontChoice.PADRAO, UiFontChoice.fromId(null))
        assertEquals(UiFontChoice.PADRAO, UiFontChoice.fromId(""))
        assertEquals(UiFontChoice.PADRAO, UiFontChoice.fromId("comic-sans"))
        assertEquals(UiFontChoice.PADRAO, UiFontChoice.fromId(" POPPINS "))
    }

    @Test
    fun `fonte - as fontes do OwnTV existem na lista`() {
        val ids = UiFontChoice.ALL.map { it.id }
        assertTrue(ids.containsAll(listOf("padrao", "lora", "playfair", "poppins", "dancing", "mono")))
        // Google fonts NÃO são embutidas: só nome de download, peso zero no APK.
        assertTrue(UiFontChoice.ALL.filter { it.googleFontName != null }.size == 4)
    }

    @Test
    fun `fonte - ciclo completa e volta ao inicio`() {
        var current = UiFontChoice.ALL.first().id
        repeat(UiFontChoice.ALL.size) { current = UiFontChoice.next(current).id }
        assertEquals(UiFontChoice.ALL.first().id, current)
    }

    @Test
    fun `tamanho da fonte - fora da faixa volta ao padrao ou trava na borda`() {
        assertEquals(100, UiFontPercent.clamp(null))
        assertEquals(80, UiFontPercent.clamp(10))
        assertEquals(130, UiFontPercent.clamp(500))
        assertEquals(105, UiFontPercent.clamp(105))
        assertEquals(80, UiFontPercent.MIN)
        assertEquals(130, UiFontPercent.MAX)
    }

    @Test
    fun `tamanho da fonte - ciclo percorre os presets`() {
        var current = 100
        repeat(UiFontPercent.ALL.size) { current = UiFontPercent.next(current) }
        assertEquals(100, current)
        // Valor fora da lista: o ciclo volta ao primeiro preset, não some.
        assertEquals(UiFontPercent.ALL.first(), UiFontPercent.next(105))
    }

    // ── Item 31 — Navegação ─────────────────────────────────────────────

    @Test
    fun `navegacao - chave desconhecida volta ao comportamento de sempre`() {
        assertEquals(NavStyle.DOCKED, NavStyle.fromKey(null))
        assertEquals(NavStyle.DOCKED, NavStyle.fromKey("xpto"))
        assertEquals(NavSize.NORMAL, NavSize.fromKey(""))
        assertEquals(NavLength.FULL, NavLength.fromKey("curta"))
        assertEquals(NavMenuMode.DYNAMIC, NavMenuMode.fromKey(null))
    }

    @Test
    fun `navegacao - fixa e flutuante alternam entre si`() {
        assertEquals(NavStyle.FLOATING, NavStyle.next(NavStyle.DOCKED.key))
        assertEquals(NavStyle.DOCKED, NavStyle.next(NavStyle.FLOATING.key))
        assertEquals(NavLength.FIT, NavLength.next(NavLength.FULL.key))
        assertEquals(NavLength.FULL, NavLength.next(NavLength.FIT.key))
        assertEquals(NavMenuMode.STATIC, NavMenuMode.next(NavMenuMode.DYNAMIC.key))
        assertEquals(NavMenuMode.DYNAMIC, NavMenuMode.next(NavMenuMode.STATIC.key))
    }

    @Test
    fun `navegacao - tamanhos mudam altura e icono na direcao certa`() {
        assertTrue(NavSize.COMPACT.itemHeightDp < NavSize.NORMAL.itemHeightDp)
        assertTrue(NavSize.NORMAL.itemHeightDp < NavSize.WIDE.itemHeightDp)
        assertTrue(NavSize.COMPACT.iconDp < NavSize.WIDE.iconDp)
        var current = NavSize.NORMAL.key
        repeat(NavSize.entries.size) { current = NavSize.next(current).key }
        assertEquals(NavSize.NORMAL.key, current)
    }

    // ── Item 33 — Destaque de foco ──────────────────────────────────────

    @Test
    fun `foco - espessura fora da faixa trava ou volta ao padrao`() {
        assertEquals(2, FocusRingStyle.clampThickness(null))
        assertEquals(1, FocusRingStyle.clampThickness(-3))
        assertEquals(8, FocusRingStyle.clampThickness(42))
        assertEquals(4, FocusRingStyle.clampThickness(4))
    }

    @Test
    fun `foco - espessura cicla dentro da faixa`() {
        var current = FocusRingStyle.DEFAULT_DP
        repeat(FocusRingStyle.MAX_DP - FocusRingStyle.MIN_DP + 1) { current = FocusRingStyle.nextThickness(current) }
        assertEquals(FocusRingStyle.DEFAULT_DP, current)
    }

    @Test
    fun `foco - cor desconhecida mostra Personalizada e o ciclo inclui o tema`() {
        assertEquals("Personalizada", FocusRingStyle.colorLabel("#123456"))
        assertEquals("Do tema", FocusRingStyle.colorLabel(""))
        var current = ""
        repeat(FocusRingStyle.PRESETS.size) { current = FocusRingStyle.nextColor(current) }
        assertEquals("", current)
    }

    // ── Item 34 — Vidro e brilho ambiente ───────────────────────────────

    @Test
    fun `vidro - opacidade fora da faixa trava e o padrao e o de sempre`() {
        assertEquals(0.78f, GlassOpacity.clamp(null))
        assertEquals(GlassOpacity.MIN, GlassOpacity.clamp(0.05f))
        assertEquals(GlassOpacity.MAX, GlassOpacity.clamp(1.5f))
        assertEquals(0.78f, GlassOpacity.DEFAULT)
        var current = GlassOpacity.DEFAULT
        repeat(GlassOpacity.ALL.size) { current = GlassOpacity.next(current) }
        assertEquals(GlassOpacity.DEFAULT, current)
    }

    @Test
    fun `brilho ambiente - desconhecido desliga e o ciclo passa pelos 3 modos`() {
        assertEquals(AmbientGlow.OFF, AmbientGlow.fromKey(null))
        assertEquals(AmbientGlow.OFF, AmbientGlow.fromKey("sempre"))
        var current = AmbientGlow.OFF.key
        repeat(AmbientGlow.entries.size) { current = AmbientGlow.next(current).key }
        assertEquals(AmbientGlow.OFF.key, current)
    }

    // ── Item 35 — Minirreprodutor e PiP ─────────────────────────────────

    @Test
    fun `mini player - desconhecido volta ao comportamento de sempre`() {
        assertEquals(MiniStyle.DOCKED, MiniStyle.fromKey(null))
        assertEquals(MiniStyle.DOCKED, MiniStyle.fromKey("janela"))
        assertEquals(MiniSize.MEDIUM, MiniSize.fromKey(""))
        assertEquals(MiniCorner.BOTTOM_LEFT, MiniCorner.fromKey(null))
        assertEquals(PipSize.MEDIUM, PipSize.fromKey("x"))
    }

    @Test
    fun `mini player - desligado existe e o ciclo passa por ele`() {
        val keys = MiniStyle.entries.map { it.key }
        assertTrue(keys.contains("off"))
        var current = MiniStyle.DOCKED.key
        repeat(MiniStyle.entries.size) { current = MiniStyle.next(current).key }
        assertEquals(MiniStyle.DOCKED.key, current)
    }

    @Test
    fun `mini player - cantos giram no sentido horário e tamanhos crescem`() {
        assertEquals(MiniCorner.BOTTOM_RIGHT, MiniCorner.next(MiniCorner.BOTTOM_LEFT.key))
        assertEquals(MiniCorner.TOP_RIGHT, MiniCorner.next(MiniCorner.BOTTOM_RIGHT.key))
        assertEquals(MiniCorner.TOP_LEFT, MiniCorner.next(MiniCorner.TOP_RIGHT.key))
        assertEquals(MiniCorner.BOTTOM_LEFT, MiniCorner.next(MiniCorner.TOP_LEFT.key))
        assertTrue(MiniSize.SMALL.widthDp < MiniSize.MEDIUM.widthDp)
        assertTrue(MiniSize.MEDIUM.widthDp < MiniSize.LARGE.widthDp)
        // PiP: pequeno é mais panorâmico (proporção maior), grande é mais alto.
        assertTrue(PipSize.SMALL.ratioWide > PipSize.MEDIUM.ratioWide)
        assertTrue(PipSize.MEDIUM.ratioWide > PipSize.LARGE.ratioWide)
    }
}
