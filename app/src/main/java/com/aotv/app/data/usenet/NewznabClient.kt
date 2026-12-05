package com.aotv.app.data.usenet

import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Indexador Newznab (Frente 4, item 4.1, v1.52.0) — API padrão newznab do
 * indexador que o USUÁRIO cadastrou (URL base + API key em Configurações;
 * NADA embutido, sem indexador público chumbado).
 *
 * Só o que o player precisa:
 *  - busca do release (`t=movie`/`t=tvsearch`/`t=search`, com o imdb quando há);
 *  - download do NZB (`t=get&id=…`) p/ o motor NNTP baixar os artigos.
 *
 * Erros com o motivo (item 4.5): DNS/TLS/timeout/recusa HTTP/erro da API
 * (newznab devolve 200 com código de erro no XML) — o usuário lê o PORQUÊ.
 *
 * Lote v1.53.0: o caminho da API. O padrão newznab é "/api"; alguns
 * indexadores só respondem em "/Api" (case-sensitive). Se o usuário colar a
 * base JÁ com o caminho (…/api), ele é respeitado do jeito que veio; senão o
 * app chama "/api" e, num 404, retenta uma vez "/Api" e memoriza por indexador
 * (ver [apiPathMemo]).
 */
class NewznabClient(private val base: String, private val apiKey: String, private val userAgent: String) {

    companion object {
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        /**
         * Lote v1.53.0 (relato de usuário do JOTV): alguns indexadores Newznab
         * só respondem no caminho "/Api" (com A maiúsculo) — servidores
         * case-sensitive (nginx/resharper-style routing) devolvem 404 para o
         * "/api" minúsculo do padrão. Descoberto no 1º 404 e MEMORIZADO AQUI
         * por indexador (root normalizado), porque os clientes nascem novos a
         * cada busca/NZB — sem a memória, cada chamada repetiria o erro.
         */
        private val apiPathMemo = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    data class Release(
        val id: String,
        val title: String,
        val size: Long,
        val pubDate: Long,
        val grabs: Int = 0,
    )

    class NewznabException(msg: String, cause: Throwable? = null) : IOException(msg, cause)

    // Base SEM o caminho da API (o usuário pode colar a base já com /api).
    private val root: String = base.trim().trimEnd('/').let { b ->
        if (b.length > 4 && b.drop(b.length - 4).equals("/api", ignoreCase = true)) b.dropLast(4) else b
    }

    /**
     * Caminho FIXADO pelo usuário, colado na base — DO JEITO QUE VEIO
     * ("/Api" maiúsculo preservado). Correção (rodada 3, v1.53.0): antes o
     * código normalizava p/ "/api" minúsculo e, como o fallback de caixa
     * estava desligado p/ caminho fixado, o indexador "/Api" dava 404 sem
     * saída — exatamente o caso que motivou o recurso.
     */
    private val userApiPath: String? = base.trim().trimEnd('/').let { b ->
        if (b.length > 4 && b.drop(b.length - 4).equals("/api", ignoreCase = true)) b.drop(b.length - 4) else null
    }

    private fun url(path: String, params: List<Pair<String, String>>): String {
        // A memória (caminho que já funcionou) vence: se o fallback corrigiu a
        // caixa uma vez, os próximos pedidos já vão direto no caminho certo.
        val p = apiPathMemo[root] ?: userApiPath ?: "/api"
        val q = params.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        // Correção (v1.52.0, rodada 2): a chave também vai URL-ENCODED, igual
        // aos demais parâmetros (chave com '+', '&' ou '=' não quebra mais a
        // query — antes ia crua e o indexador lia um parâmetro errado).
        return "$root$p?t=$path&apikey=${URLEncoder.encode(apiKey, "UTF-8")}" + (if (q.isNotEmpty()) "&$q" else "")
    }

    /** Busca filmes pelo imdb ("tt…"); sem imdb, pelo título. Devolve até [limit] releases. */
    fun searchMovie(imdbId: String, title: String, limit: Int = 8): List<Release> =
        if (imdbId.startsWith("tt", true)) fetch("movie", listOf("imdbid" to imdbId.removePrefix("tt")), limit)
        else fetch("search", listOf("q" to title), limit)

    /** Busca séries por título + temporada/episódio (S/E são os params newznab `season`/`ep`). */
    fun searchEpisode(title: String, season: Int, episode: Int, limit: Int = 8): List<Release> =
        fetch("tvsearch", buildList {
            add("q" to title)
            if (season > 0) add("season" to season.toString())
            if (episode > 0) add("ep" to episode.toString())
        }, limit)

    /**
     * Baixa o NZB cru (XML) do release.
     *
     * U1 (JOTV 1.0.31, lote v1.54.0): o download distingue o MOTIVO —
     * `<error>` da API (key ruim, limite) vira "O indexador recusou o NZB",
     * uma página de login/limite no lugar do arquivo é detectada (HTML) e
     * NZB entregue compactado (gzip) abre mesmo sem o cabeçalho de resposta.
     * Antes um 200 com `<error>` ou um HTML viravam "NZB sem artigos",
     * escondendo o motivo real.
     */
    fun fetchNzb(releaseId: String): String {
        val xml = String(httpBytes(url("get", listOf("id" to releaseId))), Charsets.UTF_8)
        errorFrom(xml)?.let { throw NewznabException("O indexador recusou o NZB: $it") }
        if (xml.contains("<html", ignoreCase = true) || xml.contains("<!doctype html", ignoreCase = true)) {
            throw NewznabException(
                "O link do NZB abriu uma página da web em vez do arquivo (login, limite ou bloqueio do indexador)",
            )
        }
        return xml
    }

    /**
     * U1 (JOTV 1.0.31, lote v1.54.0) — teste do indexador p/ as opções
     * "Testar" de Configurações. null = o indexador respondeu e a chave foi
     * aceita ("sem resultados" conta como ok — a API respondeu com um erro
     * de BUSCA vazia, não de chave); não-null = o motivo legível.
     */
    fun test(): String? = try {
        fetch("search", listOf("q" to "aotv-teste"), 1)
        null
    } catch (e: NewznabException) {
        if (e.message.orEmpty().contains("sem resultados")) null else e.message
    } catch (e: Exception) {
        e.message
    }

    private fun fetch(path: String, params: List<Pair<String, String>>, limit: Int): List<Release> {
        val body = String(httpBytes(url(path, params + listOf("limit" to limit.toString(), "extended" to "0"))), Charsets.UTF_8)
        // Newznab devolve 200 com <error code="…"/> quando a key é ruim.
        errorFrom(body)?.let { throw NewznabException("Indexador Newznab: $it") }
        return parseRss(body)
    }

    private fun httpBytes(url: String): ByteArray {
        val req = try {
            Request.Builder().url(url).header("User-Agent", userAgent).build()
        } catch (e: IllegalArgumentException) {
            throw NewznabException("Indexador Newznab: endereço inválido (${e.message.orEmpty()})", e)
        }
        val resp = try {
            client.newCall(req).execute()
        } catch (e: java.net.UnknownHostException) {
            throw NewznabException("Indexador Newznab: host não existe (DNS)", e)
        } catch (e: javax.net.ssl.SSLException) {
            throw NewznabException("Indexador Newznab: certificado TLS recusado", e)
        } catch (e: java.net.SocketTimeoutException) {
            throw NewznabException("Indexador Newznab: não respondeu (timeout)", e)
        } catch (e: IOException) {
            throw NewznabException("Indexador Newznab: sem resposta", e)
        }
        resp.use {
            // 404 no caminho da API = o indexador pode servir a API na OUTRA
            // caixa ("/api" ↔ "/Api", servidor case-sensitive). Correção (rodada
            // 3, v1.53.0): vale TAMBÉM quando o usuário fixou o caminho na base
            // (colou "/Api" e o serviço só responde "/api", ou vice-versa).
            // Retenta UMA vez; confirmando, memoriza p/ todos os próximos clientes.
            if (it.code == 404) {
                val alt = when {
                    "/api?" in url -> "/Api?"
                    "/Api?" in url -> "/api?"
                    else -> null
                }
                if (alt != null) {
                    val altUrl = url.replaceFirst(if ("/api?" in url) "/api?" else "/Api?", alt)
                    val altResp = try {
                        client.newCall(Request.Builder().url(altUrl).header("User-Agent", userAgent).build()).execute()
                    } catch (e: IOException) {
                        throw NewznabException("Indexador Newznab: HTTP 404 (também não respondeu no caminho alternativo)", e)
                    }
                    altResp.use { a ->
                        if (a.isSuccessful) {
                            apiPathMemo[root] = alt.dropLast(1)
                            return descomprimir(a.body?.bytes() ?: ByteArray(0))
                        }
                    }
                    throw NewznabException("Indexador Newznab: HTTP 404 (testei $url e o caminho alternativo — confira o endereço do indexador)")
                }
            }
            if (!it.isSuccessful) throw NewznabException("Indexador Newznab: HTTP ${it.code}")
            return descomprimir(it.body?.bytes() ?: ByteArray(0))
        }
    }

    /**
     * U1 (JOTV 1.0.31, lote v1.54.0): NZB gzip SEM o cabeçalho
     * `Content-Encoding` chega cru — o OkHttp só descomprime o gzip que ele
     * mesmo pediu. Magic 0x1F 0x8B descomprime aqui, com cabeçalho ou sem.
     */
    private fun descomprimir(b: ByteArray): ByteArray =
        if (b.size >= 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) {
            runCatching { java.util.zip.GZIPInputStream(b.inputStream()).readBytes() }.getOrElse { b }
        } else b

    private fun errorFrom(xml: String): String? {
        if (!xml.contains("<error", ignoreCase = true)) return null
        return runCatching {
            val p = XmlPullParserFactory.newInstance().newPullParser()
            p.setInput(StringReader(xml))
            while (true) {
                val ev = p.next()
                if (ev == XmlPullParser.END_DOCUMENT) break
                if (ev == XmlPullParser.START_TAG && p.name == "error") {
                    val code = p.getAttributeValue(null, "code").orEmpty()
                    val desc = p.getAttributeValue(null, "description").orEmpty()
                    val human = when (code) {
                        "100" -> "chave de API incorreta"
                        "101" -> "chave de API faltando"
                        "102" -> "sem permissão (conta do indexador)"
                        "201", "202", "203" -> "solicitação incorreta ($code)"
                        "410" -> "sem resultados"
                        "420" -> "limite de requisições do indexador atingido"
                        "450" -> "sem resultados"
                        "501" -> "função não suportada por este indexador"
                        else -> "erro $code da API"
                    }
                    return@runCatching human + (if (desc.isNotBlank() && desc != human) " — $desc" else "")
                }
            }
            null
        }.getOrNull()
    }

    private fun parseRss(xml: String): List<Release> = runCatching {
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(StringReader(xml))
        val out = mutableListOf<Release>()
        var inItem = false
        var title = ""; var guid = ""; var size = 0L; var date = 0L; var grabs = 0
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "item" -> { inItem = true; title = ""; guid = ""; size = 0L; date = 0L; grabs = 0 }
                    "title" -> if (inItem) title = p.nextText().trim()
                    "guid" -> if (inItem) guid = p.nextText().trim()
                    "grabs" -> if (inItem) grabs = p.nextText().trim().toIntOrNull() ?: 0
                    "pubDate" -> if (inItem) date = parseDate(p.nextText().trim())
                    "attr", "size" -> {
                        if (inItem && p.getAttributeValue(null, "name") == "size") {
                            size = p.getAttributeValue(null, "value")?.toLongOrNull() ?: 0L
                        } else if (inItem && p.name == "size") {
                            size = p.nextText().trim().toLongOrNull() ?: 0L
                        }
                    }
                }
                XmlPullParser.END_TAG -> if (ev == XmlPullParser.END_TAG && p.name == "item") {
                    inItem = false
                    if (guid.isNotBlank()) out.add(Release(guid, title, size, date, grabs))
                }
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun parseDate(s: String): Long = runCatching {
        java.time.OffsetDateTime.parse(s, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrElse { 0L }
}
