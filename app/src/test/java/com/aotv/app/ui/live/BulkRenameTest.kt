package com.aotv.app.ui.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes do BulkRename (OwnTV item 22, lote v1.54.0) — regras de renomeação
 * em massa ("Adicionar"/"Remover"), a mensagem de erro do "Adicionar" com
 * pontos e vírgulas (settings_bulk_rename_add_single_value_error), a limpeza
 * automática (✨ settings_bulk_rename_auto_cleanup) e a ordenação/nome de
 * exibição dos grupos. Puro, sem Android.
 */
class BulkRenameTest {

    // ── validarRegra ──

    @Test
    fun `Adicionar exige exatamente um valor - pontos e vírgulas viram o erro da evidência`() {
        assertEquals(
            BulkRename.ERRO_ADD_UM_VALOR,
            BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.ADD, "BR;PT")),
        )
        assertEquals(
            BulkRename.ERRO_ADD_UM_VALOR,
            BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.ADD, "  ")),
        )
    }

    @Test
    fun `Regras válidas devolvem null`() {
        assertNull(BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.ADD, "BR")))
        // Remover aceita vários valores separados por ";".
        assertNull(BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.REMOVE, "BR |;HD")))
        // Remover sem ";" também é válido (um valor só).
        assertNull(BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.REMOVE, "VIP")))
    }

    @Test
    fun `Remover sem nenhum valor útil dá erro próprio`() {
        assertTrue(
            BulkRename.validarRegra(BulkRename.Rule(BulkRename.Action.REMOVE, " ;; "))
                ?.contains("pelo menos um valor") == true,
        )
    }

    // ── aplicarRegra / aplicarRegras ──

    @Test
    fun `Adicionar põe o valor como prefixo e não duplica`() {
        assertEquals(
            "BR Sports",
            BulkRename.aplicarRegra("Sports", BulkRename.Rule(BulkRename.Action.ADD, "BR")),
        )
        // Já tem o prefixo? Fica igual (sem duplicar).
        assertEquals(
            "BR Sports",
            BulkRename.aplicarRegra("BR Sports", BulkRename.Rule(BulkRename.Action.ADD, "BR")),
        )
        // Nome em branco ou valor em branco não inventa nada.
        assertEquals(
            "",
            BulkRename.aplicarRegra("  ", BulkRename.Rule(BulkRename.Action.ADD, "BR")),
        )
    }

    @Test
    fun `Remover tira vários valores sem ligar para maiúscula e arruma os separadores órfãos`() {
        assertEquals(
            "Sports",
            BulkRename.aplicarRegra("BR | Sports HD", BulkRename.Rule(BulkRename.Action.REMOVE, "BR |;hd")),
        )
        // Separadores que ficarem órfãos são arrumados ("A | | B" → "A B").
        assertEquals(
            "A B",
            BulkRename.aplicarRegra("A | | B", BulkRename.Rule(BulkRename.Action.REMOVE, "X")),
        )
    }

    @Test
    fun `Regras aplicam na ordem - Adicionar e depois Remover`() {
        val regras = listOf(
            BulkRename.Rule(BulkRename.Action.ADD, "BR"),
            BulkRename.Rule(BulkRename.Action.REMOVE, "HD"),
        )
        assertEquals("BR Sports", BulkRename.aplicarRegras("Sports HD", regras))
        // Sem regras, o nome só sai aparado.
        assertEquals("Sports", BulkRename.aplicarRegras(" Sports ", emptyList()))
    }

    // ── limpezaAutomatica ──

    @Test
    fun `Limpeza automática tira emoji, ficha de qualidade e prefixo de país de uma vez`() {
        assertEquals("Sports", BulkRename.limpezaAutomatica("\uD83C\uDDE7\uD83C\uDDF7 BR | Sports HD 4K"))
        // Dois níveis de prefixo ("US - " e depois "| ").
        assertEquals("Sports", BulkRename.limpezaAutomatica("US - | Sports"))
        // Ficha composta e maiúscula variada.
        assertEquals("Filmes", BulkRename.limpezaAutomatica("Filmes FULL HD"))
        // Nome limpo não muda.
        assertEquals("Esportes", BulkRename.limpezaAutomatica("Esportes"))
    }

    // ── nomeExibido / ordenarGrupos ──

    @Test
    fun `Nome exibido usa o custom e ignora custom vazio ou igual ao original`() {
        val custom = mapOf("Sports" to "Esportes", "News" to "  ", "Filmes" to "Filmes")
        assertEquals("Esportes", BulkRename.nomeExibido("Sports", custom))
        assertEquals("News", BulkRename.nomeExibido("News", custom))
        assertEquals("Filmes", BulkRename.nomeExibido("Filmes", custom))
        assertEquals("Kids", BulkRename.nomeExibido("Kids", custom))
    }

    @Test
    fun `Ordenar grupos põe a ordem gravada na frente e o resto na ordem natural`() {
        val nomes = listOf("Filmes", "Esportes", "News", "Kids")
        val ordem = listOf("News", "Filmes")
        // News e Filmes na ordem gravada; Esportes e Kids depois, na natural.
        assertEquals(listOf("News", "Filmes", "Esportes", "Kids"), BulkRename.ordenarGrupos(nomes, ordem))
        // Sem ordem gravada, a natural se mantém.
        assertEquals(nomes, BulkRename.ordenarGrupos(nomes, emptyList()))
    }
}
