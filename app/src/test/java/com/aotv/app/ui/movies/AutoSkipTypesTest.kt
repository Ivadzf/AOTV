// ─── teste: AutoSkipTypes (lote 10, CinemaOS item 26) ───
package com.aotv.app.ui.movies

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSkipTypesTest {

    @Test
    fun `csv default com os dois tipos parseia pros dois`() {
        assertEquals(setOf(AutoSkipTypes.INTRO, AutoSkipTypes.OUTRO), AutoSkipTypes.parse("intro,outro"))
    }

    @Test
    fun `tipo desconhecido sai do parse`() {
        assertEquals(setOf(AutoSkipTypes.INTRO), AutoSkipTypes.parse("intro,recap,xyz"))
    }

    @Test
    fun `csv em branco e conjunto vazio - pulo ligado que nunca pula`() {
        // A pref é salva com "" quando o usuário desmarca os dois — e tem de
        // voltar como vazio (sem reativar por conta própria).
        assertEquals(emptySet<String>(), AutoSkipTypes.parse(""))
    }

    @Test
    fun `serialize volta na ordem canonica e fecha o ciclo`() {
        val tipos = setOf(AutoSkipTypes.OUTRO, AutoSkipTypes.INTRO)
        assertEquals("intro,outro", AutoSkipTypes.serialize(tipos))
        assertEquals(tipos, AutoSkipTypes.parse(AutoSkipTypes.serialize(tipos)))
    }

    @Test
    fun `serialize de conjunto vazio e csv vazio e reparseia vazio`() {
        assertEquals("", AutoSkipTypes.serialize(emptySet()))
        assertEquals(emptySet<String>(), AutoSkipTypes.parse(AutoSkipTypes.serialize(emptySet())))
    }

    @Test
    fun `alternar liga e desliga um tipo`() {
        var tipos = AutoSkipTypes.TODOS
        tipos = AutoSkipTypes.alternar(tipos, AutoSkipTypes.INTRO)
        assertEquals(setOf(AutoSkipTypes.OUTRO), tipos)
        tipos = AutoSkipTypes.alternar(tipos, AutoSkipTypes.INTRO)
        assertEquals(AutoSkipTypes.TODOS, tipos)
    }
}
