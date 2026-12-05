package com.aotv.app.data.usenet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U2 (JOTV 1.0.31 itens 4/5/6, lote v1.54.0) — pacote de temporada abre o
 * episódio pedido, partes .001/.002 tocam inteiro, provedor de reserva.
 * Funções puras do [NzbParser] e da reserva de artigo do motor Usenet.
 */
class NzbPacoteTest {

    // ── Partes de vídeo (.001/.002) ─────────────────────────────────────────

    private fun arquivo(nome: String, tamanho: Long = 1_000L) =
        NzbFile(nome, listOf(NzbSegment("<a@test>", "alt.bin", tamanho, 1)))

    @Test
    fun `partes em ordem embaralhada voltam ordenadas`() {
        val partes = NzbParser.partesDeVideoEmOrdem(
            listOf(arquivo("Filme.2024.003"), arquivo("Filme.2024.001"), arquivo("Filme.2024.002")),
        )
        assertEquals(
            listOf("Filme.2024.001", "Filme.2024.002", "Filme.2024.003"),
            partes!!.map { it.name },
        )
    }

    @Test
    fun `parte faltando no meio recusa`() {
        assertNull(NzbParser.partesDeVideoEmOrdem(listOf(arquivo("Filme.001"), arquivo("Filme.003"))))
    }

    @Test
    fun `sem a primeira parte recusa`() {
        assertNull(NzbParser.partesDeVideoEmOrdem(listOf(arquivo("Filme.002"), arquivo("Filme.003"))))
    }

    @Test
    fun `misto com rar recusa`() {
        assertNull(
            NzbParser.partesDeVideoEmOrdem(
                listOf(arquivo("Filme.001"), arquivo("Filme.002"), arquivo("Filme.rar")),
            ),
        )
    }

    @Test
    fun `um arquivo so não é junção de partes`() {
        assertNull(NzbParser.partesDeVideoEmOrdem(listOf(arquivo("Filme.001"))))
    }

    // ── rarReason ────────────────────────────────────────────────────────────

    @Test
    fun `rarReason passa partes numeradas de um video`() {
        val nzb = Nzb("Show", listOf(arquivo("Filme.001"), arquivo("Filme.002")))
        assertNull(NzbParser.rarReason(nzb))
    }

    @Test
    fun `rarReason recusa colecao RAR com motivo novo`() {
        val nzb = Nzb("Show", listOf(arquivo("Show.rar"), arquivo("Show.r00")))
        val motivo = NzbParser.rarReason(nzb)
        assertTrue(motivo!!.startsWith("Coleção RAR"))
    }

    @Test
    fun `rarReason recusa volume de continuacao unico`() {
        val nzb = Nzb("Show", listOf(arquivo("Show.r00")))
        assertTrue(NzbParser.rarReason(nzb)!!.contains("Volumes do RAR faltando"))
    }

    @Test
    fun `rarReason passa arquivo unico normal`() {
        assertNull(NzbParser.rarReason(Nzb("Show", listOf(arquivo("Filme.2024.1080p.mkv")))))
    }

    // ── Marcador de episódio ────────────────────────────────────────────────

    @Test
    fun `marcador SxxEyy casa`() {
        assertEquals(1 to 2, NzbParser.episodioDe("Show S01E02 1080p"))
    }

    @Test
    fun `marcador NxNN casa`() {
        assertEquals(1 to 2, NzbParser.episodioDe("Show 1x02"))
    }

    @Test
    fun `sem marcador devolve nulo`() {
        assertNull(NzbParser.episodioDe("Show S01 1080p Completo"))
    }

    // ── Escolha do episódio no pacote ───────────────────────────────────────

    @Test
    fun `pacote abre o episodio pedido`() {
        val nzb = Nzb(
            "Show",
            listOf(arquivo("Show S01E01"), arquivo("Show S01E02"), arquivo("Show S01E03")),
        )
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show S01E02 1080p")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Ok)
        assertEquals("Show S01E02", (escolha as NzbParser.EscolhaDePacote.Ok).arquivo.name)
    }

    @Test
    fun `episodio pedido fora do pacote recusa com aviso`() {
        val nzb = Nzb("Show", listOf(arquivo("Show S01E01"), arquivo("Show S01E02")))
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show S01E09 1080p")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Recusado)
        assertTrue((escolha as NzbParser.EscolhaDePacote.Recusado).motivo.contains("não tem o episódio pedido"))
    }

    @Test
    fun `arquivos sem marcador recusam em vez de chutar`() {
        val nzb = Nzb("Show", listOf(arquivo("Show ep 1"), arquivo("Show ep 2")))
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show S01E02 1080p")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Recusado)
        assertTrue((escolha as NzbParser.EscolhaDePacote.Recusado).motivo.contains("nenhum nome diz qual episódio"))
    }

    @Test
    fun `titulo pedido sem marcador recusa`() {
        val nzb = Nzb("Show", listOf(arquivo("Show S01E01"), arquivo("Show S01E02"), arquivo("Show S01E03")))
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show temporada completa 1080p")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Recusado)
        assertTrue((escolha as NzbParser.EscolhaDePacote.Recusado).motivo.contains("não diz qual abrir"))
    }

    @Test
    fun `nfo com o mesmo marcador não vence o vídeo`() {
        // Correção (rodada 6): pacotes de release trazem .nfo/.srt com o nome
        // do release (com SxxEyy) — o VÍDEO é o que toca, não o primeiro casado.
        val nzb = Nzb(
            "Show",
            listOf(arquivo("Show.S01E02.1080p.nfo"), arquivo("Show.S01E02.1080p.mkv")),
        )
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show S01E02 1080p")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Ok)
        assertEquals("Show.S01E02.1080p.mkv", (escolha as NzbParser.EscolhaDePacote.Ok).arquivo.name)
    }

    @Test
    fun `sem vídeo entre os casados, o maior arquivo é servido`() {
        val nzb = Nzb(
            "Show",
            listOf(
                arquivo("Show.S01E02.sample", 100L),
                arquivo("Show.S01E02.completo", 900_000L),
            ),
        )
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Show S01E02")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Ok)
        assertEquals("Show.S01E02.completo", (escolha as NzbParser.EscolhaDePacote.Ok).arquivo.name)
    }

    @Test
    fun `arquivo unico abre sem olhar marcador`() {
        val nzb = Nzb("Show", listOf(arquivo("Filme.2024.1080p")))
        val escolha = NzbParser.escolherArquivoDePacote(nzb, "Qualquer título")
        assertTrue(escolha is NzbParser.EscolhaDePacote.Ok)
    }

    // ── Erro de conexão do artigo (reserva) ─────────────────────────────────

    @Test
    fun `queda de conexão vale retentativa`() {
        assertTrue(erroDeConexaoDeArtigo("Provedor Usenet: conexão caiu antes da resposta"))
    }

    @Test
    fun `timeout de resposta vale retentativa`() {
        assertTrue(erroDeConexaoDeArtigo("Provedor Usenet: não respondeu em 15 s"))
    }

    @Test
    fun `login recusado não é erro de conexão`() {
        assertFalse(erroDeConexaoDeArtigo("usuário ou senha recusados pelo provedor"))
    }

    @Test
    fun `artigo fora do ar não é erro de conexão`() {
        assertFalse(erroDeConexaoDeArtigo("Artigo não existe mais no provedor"))
    }

    @Test
    fun `crc não bate não é erro de conexão`() {
        assertFalse(erroDeConexaoDeArtigo("CRC32 não bate (artigo corrompido no servidor)"))
    }

    @Test
    fun `tamanho errado não é erro de conexão`() {
        assertFalse(erroDeConexaoDeArtigo("Segmento 3/10 veio com 100 bytes (esperado 750000)"))
    }

    @Test
    fun `exceção crua de timeout da JVM vale retentativa`() {
        // SocketTimeoutException cru, sem embrulho (body/readLine do meio do artigo).
        assertTrue(erroDeConexaoDeArtigo("Read timed out"))
    }

    @Test
    fun `exceção crua de conexão resetada vale retentativa`() {
        // SocketException cru ("Connection reset") — queda no meio do artigo.
        assertTrue(erroDeConexaoDeArtigo("Connection reset"))
    }

    // ── Título da fonte (t= da URL nntp) ────────────────────────────────────

    @Test
    fun `titulo da url decodifica`() {
        assertEquals(
            "Show S01E02 1080p",
            UsenetIndexers.tituloFromUrl("nntp://nzb/abc?t=Show%20S01E02%201080p&s=1&b=b1&c=x"),
        )
    }

    @Test
    fun `url sem titulo devolve vazio`() {
        assertEquals("", UsenetIndexers.tituloFromUrl("nntp://nzb/abc?s=1&b=b1&c=x"))
    }
}
