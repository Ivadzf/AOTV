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
    }

    data class Release(
        val id: String,
        val title: String,
        val size: Long,
        val pubDate: Long,
        val grabs: Int = 0,
    )

    class NewznabException(msg: String, cause: Throwable? = null) : IOException(msg, cause)

    private fun url(path: String, params: List<Pair<String, String>>): String {
        val b = base.trimEnd('/')
        val q = params.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        // Correção (v1.52.0, rodada 2): a chave também vai URL-ENCODED, igual
        // aos demais parâmetros (chave com '+', '&' ou '=' não quebra mais a
        // query — antes ia crua e o indexador lia um parâmetro errado).
        return "$b/api?t=$path&apikey=${URLEncoder.encode(apiKey, "UTF-8")}" + (if (q.isNotEmpty()) "&$q" else "")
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

    /** Baixa o NZB cru (XML) do release. */
    fun fetchNzb(releaseId: String): String = http(url("get", listOf("id" to releaseId)))

    private fun fetch(path: String, params: List<Pair<String, String>>, limit: Int): List<Release> {
        val body = http(url(path, params + listOf("limit" to limit.toString(), "extended" to "0")))
        // Newznab devolve 200 com <error code="…"/> quando a key é ruim.
        errorFrom(body)?.let { throw NewznabException("Indexador Newznab: $it") }
        return parseRss(body)
    }

    private fun http(url: String): String {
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
            if (!it.isSuccessful) throw NewznabException("Indexador Newznab: HTTP ${it.code}")
            return it.body?.string().orEmpty()
        }
    }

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
