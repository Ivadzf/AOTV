package com.aotv.app.data.debrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CinemaOS 14 (lote v1.54.0) — modelo do nome da fonte debrid. Tudo puro:
 * nada de rede, nada de Android — o engine só conhece strings.
 */
class DebridNameTemplateTest {

    private val d = DebridNameTemplate.Dados(
        servico = "RD", qualidade = "4K", codec = "HEVC", audio = "Dublado",
        tamanho = "12,4 GB", seeds = "23", origem = "WEB-DL",
        addon = "Torrentio", arquivo = "Filme.2024.2160p.mkv",
    )

    @Test
    fun `modelo em branco não reescreve nada`() {
        assertEquals("", DebridNameTemplate.render("", d))
        assertEquals("", DebridNameTemplate.render("   ", d))
    }

    @Test
    fun `placeholders simples viram os valores`() {
        assertEquals("RD · 4K HEVC · 12,4 GB", DebridNameTemplate.render("{servico} · {qualidade} {codec} · {tamanho}", d))
        assertEquals("WEB-DL", DebridNameTemplate.render("{origem}", d))
        assertEquals("Filme.2024.2160p.mkv", DebridNameTemplate.render("{arquivo}", d))
    }

    @Test
    fun `campo vazio some e não deixa buraco`() {
        val semAudio = d.copy(audio = "")
        assertEquals("RD · 4K", DebridNameTemplate.render("{servico} · {audio} · {qualidade}", semAudio).trim())
        // Espaços duplicados que sobraram colapsam; não começa nem termina com espaço.
        assertFalse(DebridNameTemplate.render("{servico} {audio} {qualidade}", semAudio).contains("  "))
    }

    @Test
    fun `condição só escreve o trecho quando o campo tem valor`() {
        // Sozinha, a ponta esquerda é aparada (o nome não começa com separador).
        assertEquals("23 seeds", DebridNameTemplate.render("{seeds? · {seeds} seeds}", d))
        // Colada no serviço, o separador fica no meio e entra no texto.
        assertEquals("RD · 23 seeds", DebridNameTemplate.render("{servico}{seeds? · {seeds} seeds}", d))
        assertEquals("", DebridNameTemplate.render("{audio?dublado}", d.copy(audio = "")))
        // Condição com texto composto dentro.
        assertEquals("[Dublado]", DebridNameTemplate.render("{audio?[{audio}]}", d))
    }

    @Test
    fun `placeholder desconhecido sai do texto`() {
        assertEquals("RD", DebridNameTemplate.render("{servico}{inventado}", d))
        assertEquals("", DebridNameTemplate.render("{naoexiste}", d))
    }

    @Test
    fun `escape de chaves literais`() {
        assertEquals("{qualidade}", DebridNameTemplate.render("\\{qualidade\\}", d))
        // Chave sem par vira texto literal, não engole o resto.
        assertEquals("RD {aberto", DebridNameTemplate.render("{servico} {aberto", d))
    }

    @Test
    fun `chaves aninhadas fecham pela contagem`() {
        assertEquals("23 seeds", DebridNameTemplate.render("{seeds?{seeds} seeds}", d))
        // Aninhamento com o campo de fora vazio: nada aparece.
        assertEquals("", DebridNameTemplate.render("{audio?x {seeds} y}", d.copy(audio = "")))
    }

    @Test
    fun `nome nunca começa ou termina com separador órfão`() {
        assertEquals("Dublado · RD · 4K", DebridNameTemplate.render("{audio?{audio} · }{servico} · {qualidade}", d))
        // Separador duplicado no meio (campo vazio deixou dois "·"): vira um.
        assertEquals("RD · 4K", DebridNameTemplate.render("{servico} {audio} · {qualidade}", d.copy(audio = "")))
        // Separador solto no fim: apara.
        assertEquals("RD", DebridNameTemplate.render("{servico} {audio?· }", d))
    }

    @Test
    fun `campos válidos são os nove do modelo`() {
        assertTrue(DebridNameTemplate.campoValido("servico"))
        assertTrue(DebridNameTemplate.campoValido("arquivo"))
        assertFalse(DebridNameTemplate.campoValido("inventado"))
    }
}

/**
 * CinemaOS 6 (lote v1.54.0) — chaves de navegação da nuvem do debrid
 * (strings puras; o parse com rede está no DebridApisTest).
 */
class CloudKeysTest {
    @Test
    fun `chaves de pasta por provedor`() {
        assertEquals("pm:12", CloudKeys.folder(DebridProvider.PREMIUMIZE, "12"))
        assertEquals("tb:77", CloudKeys.folder(DebridProvider.TORBOX, "77"))
        assertTrue(CloudKeys.isFolderKey("pm:12"))
        assertTrue(CloudKeys.isFolderKey("tb:77"))
        assertFalse(CloudKeys.isFolderKey("tbf:77:3"))
        assertFalse(CloudKeys.isFolderKey(""))
    }

    @Test
    fun `id da pasta sai da chave`() {
        assertEquals("12", CloudKeys.folderId("pm:12"))
        assertEquals("77", CloudKeys.folderId("tb:77"))
        assertNull(CloudKeys.folderId("tbf:77:3"))
        assertNull(CloudKeys.folderId(""))
        assertNull(CloudKeys.folderId("pm:"))
    }

    @Test
    fun `chave de arquivo do torbox decanta torrent e arquivo`() {
        assertEquals("77" to "3", CloudKeys.torboxFileIds("tbf:77:3"))
        assertNull(CloudKeys.torboxFileIds("pm:12"))
        assertNull(CloudKeys.torboxFileIds("tbf:77"))
        assertNull(CloudKeys.torboxFileIds("tbf:77:"))
    }
}
