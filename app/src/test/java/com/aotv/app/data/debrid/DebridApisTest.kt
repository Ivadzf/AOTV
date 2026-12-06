package com.aotv.app.data.debrid

import com.aotv.app.data.remote.SourceFacts
import com.aotv.app.data.remote.bestIndex
import com.aotv.app.data.torrent.TorrentFile
import com.aotv.app.data.torrent.TorrentFiles
import com.aotv.app.data.torrent.TorrentSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rede de mentira. Cada chamada procura a primeira regra cujo trecho aparece na URL. */
private class FakeHttp(private val rules: MutableList<Pair<String, () -> DebridHttp.Res>>) : DebridHttp(null) {
    val calls = mutableListOf<String>()
    private fun answer(method: String, url: String): DebridHttp.Res {
        calls += "$method $url"
        val i = rules.indexOfFirst { url.contains(it.first) }
        return if (i < 0) DebridHttp.Res(404, "{}") else rules[i].second()
    }
    override fun get(url: String, bearer: String?) = answer("GET", url)
    override fun form(url: String, fields: List<Pair<String, String>>, bearer: String?) = answer("POST", url)
    override fun json(url: String, body: String, bearer: String?) = answer("POST", url)
    override fun multipart(url: String, fields: List<Pair<String, String>>, bearer: String?) = answer("POST", url)
    override fun delete(url: String, bearer: String?) = answer("DELETE", url)
}

private fun res(body: String, code: Int = 200) = DebridHttp.Res(code, body)

class DebridApisTest {
    private val hash = "a".repeat(40)
    private val magnet = "magnet:?xt=urn:btih:$hash"
    private val pack = """[{"id":1,"path":"/Show/Show.S01E01.1080p.mkv","bytes":900,"selected":0},
        {"id":2,"path":"/Show/Show.S01E02.1080p.mkv","bytes":950,"selected":0},
        {"id":3,"path":"/Show/sample.mkv","bytes":10,"selected":0}]"""

    @Test
    fun `real-debrid com cache devolve o link do episodio certo`() {
        var infoCalls = 0
        val http = FakeHttp(mutableListOf(
            "addMagnet" to { res("""{"id":"T1"}""", 201) },
            "torrents/info/T1" to {
                infoCalls++
                if (infoCalls == 1) res("""{"status":"waiting_files_selection","files":$pack,"links":[]}""")
                else res("""{"status":"downloaded","files":${pack.replace("\"id\":2,\"path\":\"/Show/Show.S01E02.1080p.mkv\",\"bytes\":950,\"selected\":0", "\"id\":2,\"path\":\"/Show/Show.S01E02.1080p.mkv\",\"bytes\":950,\"selected\":1")},"links":["https://real-debrid.com/d/E2"]}""")
            },
            "selectFiles/T1" to { res("", 204) },
            "unrestrict/link" to { res("""{"download":"https://cdn.rd/E2.mkv"}""") },
        ))
        val r = RealDebridApi(http).resolve("tok", magnet, TorrentSpec(hash, emptyList()), season = 1, episode = 2)
        assertEquals(DebridResolve.Ok("https://cdn.rd/E2.mkv", DebridProvider.REAL_DEBRID), r)
        assertTrue("não pode apagar torrent que serviu", http.calls.none { it.startsWith("DELETE") })
    }

    @Test
    fun `real-debrid sem cache apaga o torrent e avisa`() {
        var infoCalls = 0
        val http = FakeHttp(mutableListOf(
            "addMagnet" to { res("""{"id":"T2"}""", 201) },
            "torrents/info/T2" to {
                infoCalls++
                if (infoCalls == 1) res("""{"status":"waiting_files_selection","files":$pack}""")
                else res("""{"status":"downloading","progress":1,"files":$pack,"links":[]}""")
            },
            "selectFiles/T2" to { res("", 204) },
            "torrents/delete/T2" to { res("", 204) },
        ))
        val r = RealDebridApi(http).resolve("tok", magnet, TorrentSpec(hash, emptyList()), 1, 1)
        assertEquals(DebridResolve.NotCached, r)
        assertTrue(http.calls.any { it == "DELETE https://api.real-debrid.com/rest/1.0/torrents/delete/T2" })
    }

    @Test
    fun `real-debrid sem premium nao tenta de novo`() {
        val http = FakeHttp(mutableListOf("addMagnet" to { res("""{"error":"permission_denied"}""", 403) }))
        val r = RealDebridApi(http).resolve("tok", magnet, TorrentSpec(hash, emptyList()), 0, 0)
        assertTrue(r is DebridResolve.Failed)
    }

    @Test
    fun `torbox le o cache e resolve pelo id do arquivo`() {
        val http = FakeHttp(mutableListOf(
            "checkcached" to { res("""{"success":true,"data":{"$hash":{"name":"x","size":1}}}""") },
            "createtorrent" to { res("""{"success":true,"data":{"torrent_id":77}}""") },
            "mylist" to { res("""{"success":true,"data":{"id":77,"files":[{"id":0,"name":"Movie/sample.mp4","size":5},{"id":1,"name":"Movie/Movie.2010.mkv","size":800}]}}""") },
            "requestdl" to { res("""{"success":true,"data":"https://tb.cdn/Movie.mkv"}""") },
        ))
        val api = TorBoxApi(http)
        assertEquals(setOf(hash), api.cached("k", listOf(hash, "b".repeat(40))))
        val r = api.resolve("k", magnet, TorrentSpec(hash, emptyList()), 0, 0)
        assertEquals(DebridResolve.Ok("https://tb.cdn/Movie.mkv", DebridProvider.TORBOX), r)
        assertTrue(http.calls.any { it.contains("file_id=1") })
    }

    @Test
    fun `torbox sem cache vira NotCached`() {
        val http = FakeHttp(mutableListOf("createtorrent" to { res("""{"success":false,"detail":"Torrent is not cached"}""", 400) }))
        assertEquals(DebridResolve.NotCached, TorBoxApi(http).resolve("k", magnet, TorrentSpec(hash, emptyList()), 0, 0))
    }

    @Test
    fun `premiumize ignora o fileIdx e acha o episodio pelo nome`() {
        val http = FakeHttp(mutableListOf(
            "cache/check" to { res("""{"status":"success","response":[true,false]}""") },
            "directdl" to {
                res("""{"status":"success","content":[
                    {"path":"Show/Show.S02E05.mkv","size":700,"link":"https://pm/5"},
                    {"path":"Show/Show.S02E04.mkv","size":900,"link":"https://pm/4"}]}""")
            },
        ))
        val api = PremiumizeApi(http)
        assertEquals(setOf(hash), api.cached("k", listOf(hash, "b".repeat(40))))
        // fileIdx 0 apontaria para o E05 se a ordem fosse confiável, e o episódio pedido é o E04.
        val r = api.resolve("k", magnet, TorrentSpec(hash, emptyList(), fileIdx = 0), 2, 4)
        assertEquals(DebridResolve.Ok("https://pm/4", DebridProvider.PREMIUMIZE), r)
    }

    @Test
    fun `escolha do arquivo segue nome exato, padrao e fileIdx`() {
        val files = listOf(
            TorrentFile(0, "Pack/Show.S01E01.mkv", 500),
            TorrentFile(1, "Pack/Show.S01E02.mkv", 400),
            TorrentFile(2, "Pack/extras/featurette.mkv", 900),
        )
        val byName = TorrentSpec(hash, emptyList(), fileName = "show.s01e02.mkv")
        assertEquals(1, TorrentFiles.pickDebrid(files, byName, indexReliable = true)?.index)
        val byIdx = TorrentSpec(hash, emptyList(), fileIdx = 0)
        assertEquals(0, TorrentFiles.pickDebrid(files, byIdx, indexReliable = true)?.index)
        // Sem ordem confiável e sem dica, o episódio da tela decide.
        assertEquals(1, TorrentFiles.pickDebrid(files, byIdx, indexReliable = false, season = 1, episode = 2)?.index)
        assertEquals(2, TorrentFiles.pickDebrid(files, TorrentSpec(hash, emptyList()), indexReliable = false)?.index)
    }

    @Test
    fun `torrent pronto no debrid passa na frente de p2p maior`() {
        val p2p4k = SourceFacts("magnet:?xt=urn:btih:${"c".repeat(40)}", "T", "4K 👤 900", 2160)
        val rd1080 = SourceFacts("magnet:?xt=urn:btih:${"d".repeat(40)}", "T", "1080p 👤 10", 1080, debrid = 2)
        assertEquals(1, bestIndex(listOf(p2p4k, rd1080)))
        assertTrue(!rd1080.p2p)
    }

    @Test
    fun `data iso do servico vira epoch`() {
        assertEquals(1_764_547_200_000L, isoMs("2025-12-01T00:00:00.000Z"))
        assertEquals(1_764_547_200_000L, isoMs("2025-12-01T00:00:00+00:00"))
        assertEquals(0L, isoMs(""))
    }
}

/**
 * CinemaOS 6 (lote v1.54.0) — nuvem do debrid: a conta vira biblioteca
 * tocável (Premiumize folder/list e TorBox mylist/requestdl, via rede falsa).
 */
class DebridCloudApiTest {
    private fun api(http: DebridHttp) = Pair(PremiumizeApi(http), TorBoxApi(http))

    @Test
    fun `premiumize lista a raiz com pastas e arquivos com link`() {
        val (pm, _) = api(FakeHttp(mutableListOf(
            "folder/list" to { res(
                """{"status":"success","content":[
                    {"id":"f1","name":"Filmes","type":"folder","size":0},
                    {"id":"a9","name":"Filme.2024.mkv","type":"file","size":7340032000,"link":"https://pm.example/dl/a9"}]}"""
            ) },
        )))
        val files = pm.cloudFolder("chave", "")
        assertEquals(2, files.size)
        val pasta = files[0]
        assertTrue(pasta.isFolder)
        assertEquals("Filmes", pasta.name)
        assertEquals("pm:f1", pasta.key)
        assertTrue(pasta.link.isBlank())
        val arq = files[1]
        assertTrue(!arq.isFolder)
        assertEquals("https://pm.example/dl/a9", arq.link)
        assertEquals(7340032000L, arq.sizeBytes)
    }

    @Test
    fun `premiumize com erro lança com motivo, nunca lista vazia`() {
        val (pm, _) = api(FakeHttp(mutableListOf(
            "folder/list" to { res("""{"status":"error","message":"auth"}""", 401) },
        )))
        val e = runCatching { pm.cloudFolder("chave", "") }.exceptionOrNull()
        assertEquals("Chave do Premiumize não vale mais. Conecte de novo.", e?.message)
    }

    @Test
    fun `torbox sem resposta lança com motivo, nunca lista vazia`() {
        val (_, tb) = api(FakeHttp(mutableListOf())) // sem regra = 404
        val e = runCatching { tb.cloudList("tok") }.exceptionOrNull()
        assertEquals("TorBox não respondeu (404)", e?.message)
    }

    @Test
    fun `torbox torrent apagado da conta lança ao abrir a pasta`() {
        val (_, tb) = api(FakeHttp(mutableListOf(
            "mylist?id=99" to { res("""{"success":true,"data":null}""") },
        )))
        val e = runCatching { tb.cloudTorrent("tok", "99") }.exceptionOrNull()
        assertTrue(e?.message?.contains("não listou esse torrent") == true)
    }

    @Test
    fun `torbox lista só torrent pronto, arquivo único direto e pasta quando vários`() {
        val (_, tb) = api(FakeHttp(mutableListOf(
            "torrents/mylist" to { res(
                """{"success":true,"data":[
                    {"id":77,"name":"Filme.2024","size":7340032000,"download_state":"completed",
                     "files":[{"id":3,"name":"Filme.2024.mkv","size":7340032000}]},
                    {"id":78,"name":"Pack.2024","size":2000,"download_state":"completed",
                     "files":[{"id":1,"name":"a.mkv","size":1000},{"id":2,"name":"b.mkv","size":1000}]},
                    {"id":79,"name":"Baixando.ainda","size":5,"download_state":"downloading",
                     "files":[{"id":1,"name":"x.mkv","size":5}]}]}"""
            ) },
        )))
        val files = tb.cloudList("tok")
        assertEquals(2, files.size)
        // Torrent com 1 arquivo de vídeo: entrada DIRETA (sem pasta no meio).
        val arq = files[0]
        assertTrue(!arq.isFolder)
        assertEquals("tbf:77:3", arq.key)
        assertEquals("77", arq.torrentId)
        assertEquals("3", arq.fileId)
        assertEquals("Filme.2024.mkv", arq.name)
        // Pack com 2: vira pasta navegável.
        val pasta = files[1]
        assertTrue(pasta.isFolder)
        assertEquals("tb:78", pasta.key)
        // Torrent baixando não entra — arquivo pela metade engana.
        assertTrue(files.none { it.name == "Baixando.ainda" })
    }

    @Test
    fun `torbox abre a pasta e devolve os arquivos dela`() {
        val (_, tb) = api(FakeHttp(mutableListOf(
            "mylist?id=78" to { res(
                """{"success":true,"data":{"id":78,"name":"Pack.2024","download_state":"completed",
                    "files":[{"id":1,"name":"a.mkv","size":1000},{"id":2,"name":"b.mkv","size":1000}]}}"""
            ) },
        )))
        val files = tb.cloudTorrent("tok", "78")
        assertEquals(2, files.size)
        assertEquals("tbf:78:1", files[0].key)
        assertEquals(1000L, files[0].sizeBytes)
    }

    @Test
    fun `torbox pede o link do arquivo na hora de tocar`() {
        val (_, tb) = api(FakeHttp(mutableListOf(
            "requestdl" to { res("""{"success":true,"data":"https://dl.torbox.example/f/3"}""") },
        )))
        assertEquals("https://dl.torbox.example/f/3", tb.cloudLink("tok", "77", "3"))
    }
}
