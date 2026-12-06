package com.aotv.app.data.usenet

import com.aotv.app.data.local.PlatformPrefs
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * U1 (JOTV 1.0.31, lote v1.54.0) — VÁRIOS indexadores Newznab.
 *
 * Antes o AOTV tinha UM indexador (cadastro singular) e a busca mapeava
 * release 1:1 em fonte. Agora:
 *  - o usuário cadastra quantos indexadores quiser, cada um com
 *    **prioridade 1–5** (1 sai primeiro; no empate, o que respondeu mais
 *    rápido) e liga/desliga;
 *  - a MESMA VERSÃO encontrada em vários indexadores vira UM resultado só
 *    na folha — o label mostra o indexador principal e quantos outros têm
 *    a mesma versão ("host +2 cópias");
 *  - a URL da fonte carrega a cópia (base + id) de cada indexador reserva —
 *    o motor ([UsenetStreamer.Job]) usa isso p/ a TROCA DE CÓPIA: NZB que
 *    não baixa, é recusado, abre página de login, vem sem artigos, é
 *    coleção RAR ou perde artigos no meio do vídeo passa p/ a cópia do
 *    outro indexador.
 *
 * NADA embutido: indexador é do usuário (base + chave), como sempre.
 */
data class UsenetIndexer(
    /** URL base, com ou sem o caminho da API colado. */
    val base: String,
    val apiKey: String,
    /** Caminho explícito da API ("" = automático: /api com fallback /Api). */
    val apiPath: String = "",
    /** 1 (o mais alto — sai primeiro) a 5. Empate = o que respondeu mais rápido. */
    val priority: Int = 3,
    val enabled: Boolean = true,
) {
    val ok: Boolean get() = base.isNotBlank() && apiKey.isNotBlank()
}

object UsenetIndexers {

    // ── Persistência ─────────────────────────────────────────────────────
    // Uma linha por indexador, campos URL-encodados separados por "|" —
    // sem depender de org.json (que não existe de verdade nos testes de
    // unidade) e à prova de "|", "&" e quebra de linha dentro dos campos.
    // A lista INTEIRA vai no cofre (secGetGlobal/secPutGlobal), com a mesma
    // proteção que a chave singular já tinha.

    fun parse(json: String): List<UsenetIndexer> = json.lines()
        .filter { it.isNotBlank() }
        .mapNotNull { line ->
            val f = line.split('|')
            if (f.size < 5) return@mapNotNull null
            runCatching {
                UsenetIndexer(
                    base = URLDecoder.decode(f[0], "UTF-8"),
                    apiKey = URLDecoder.decode(f[1], "UTF-8"),
                    apiPath = URLDecoder.decode(f[2], "UTF-8"),
                    priority = f[3].toIntOrNull()?.coerceIn(1, 5) ?: 3,
                    enabled = f[4] == "1",
                )
            }.getOrNull()
        }

    fun toJson(list: List<UsenetIndexer>): String = list.joinToString("\n") { ix ->
        listOf(
            URLEncoder.encode(ix.base.trim(), "UTF-8"),
            URLEncoder.encode(ix.apiKey.trim(), "UTF-8"),
            URLEncoder.encode(ix.apiPath.trim(), "UTF-8"),
            ix.priority.coerceIn(1, 5).toString(),
            if (ix.enabled) "1" else "0",
        ).joinToString("|")
    }

    /**
     * Lê a lista (cofre). Migração: com a lista vazia e o cadastro singular
     * (v1.52.0–v1.53.0) preenchido, ele vira o 1º indexador e já é salvo.
     */
    fun load(prefs: PlatformPrefs): List<UsenetIndexer> {
        val lista = parse(prefs.usenetIndexersJson)
        if (lista.isNotEmpty()) return lista
        val legacyBase = prefs.newznabBase
        if (legacyBase.isNotBlank()) {
            val seeded = listOf(UsenetIndexer(legacyBase, prefs.newznabApiKey))
            save(prefs, seeded)
            return seeded
        }
        return emptyList()
    }

    /** Grava a lista no cofre e espelha o principal nos campos singulares legados. */
    fun save(prefs: PlatformPrefs, list: List<UsenetIndexer>) {
        prefs.usenetIndexersJson = toJson(list.map { ix ->
            ix.copy(base = ix.base.trim(), apiKey = ix.apiKey.trim(), apiPath = ix.apiPath.trim())
        })
        val principal = list.firstOrNull { it.enabled && it.ok }
        prefs.newznabBase = principal?.base.orEmpty()
        prefs.newznabApiKey = principal?.apiKey.orEmpty()
    }

    /** Indexadores que participam da busca: ligados, completos, por prioridade. */
    fun ativos(indexers: List<UsenetIndexer>, legacyBase: String, legacyKey: String): List<UsenetIndexer> {
        val lista = if (indexers.isNotEmpty()) indexers else listOf(UsenetIndexer(legacyBase, legacyKey))
        return lista.filter { it.enabled && it.ok }.sortedWith(compareBy({ it.priority }, { it.base }))
    }

    /** Cliente Newznab do indexador — com o caminho da API explícito, quando fixado. */
    fun clientFor(ix: UsenetIndexer, userAgent: String): NewznabClient =
        NewznabClient(
            if (ix.apiPath.isBlank()) ix.base else ix.base.trim().trimEnd('/') + ix.apiPath.trim(),
            ix.apiKey,
            userAgent,
        )

    /** Chave da API de um indexador pela base (usada p/ baixar a cópia do NZB). */
    fun apiKeyFor(indexers: List<UsenetIndexer>, legacyBase: String, legacyKey: String, base: String): String {
        val alvo = normalizeBase(base)
        indexers.firstOrNull { normalizeBase(it.base) == alvo }?.let { return it.apiKey }
        if (normalizeBase(legacyBase) == alvo) return legacyKey
        return ""
    }

    fun normalizeBase(b: String): String = b.trim().trimEnd('/')

    /** Host p/ mostrar no label ("indexador principal") — nunca a chave. */
    fun hostOf(base: String): String = runCatching {
        java.net.URI(base).host.orEmpty()
    }.getOrNull() ?: base.removePrefix("https://").removePrefix("http://").substringBefore('/')

    // ── Dedupe de versão (JOTV: "a mesma versão vira um resultado só") ────

    /**
     * Chave de versão do release: minúsculas, tudo que não é letra/dígito
     * vira espaço, espaços colapsados. "Filme.2024.1080p.HEVC-X" e
     * "filme 2024 1080p hevc x" são a MESMA versão.
     */
    fun versionKey(title: String): String =
        title.lowercase()
            .map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("")
            .split(Regex(" +"))
            .filter { it.isNotBlank() }
            .joinToString(" ")

    data class IndexedRelease(
        val release: NewznabClient.Release,
        val indexer: UsenetIndexer,
        /** Tempo de resposta da busca (empate de prioridade = o mais rápido). */
        val latencyMs: Int,
    )

    data class MergedRelease(val principal: IndexedRelease, val copies: List<IndexedRelease>)

    /**
     * Agrupa os resultados por versão. O principal é o de prioridade MENOR
     * (1 vence); no empate, o que respondeu mais rápido; desempate final
     * estável pelo id. Os demais viram cópias, na mesma ordem.
     */
    fun dedupeByVersion(all: List<IndexedRelease>): List<MergedRelease> {
        val porVersao = LinkedHashMap<String, MutableList<IndexedRelease>>()
        all.forEach { r ->
            val key = versionKey(r.release.title)
            if (key.isNotBlank()) porVersao.getOrPut(key) { mutableListOf() }.add(r)
        }
        return porVersao.values.map { grupo ->
            val ordenado = grupo.sortedWith(
                compareBy({ it.indexer.priority }, { it.latencyMs }, { it.release.id }),
            )
            MergedRelease(ordenado.first(), ordenado.drop(1))
        }
    }

    // ── URL da fonte com o indexador de origem e as cópias ───────────────

    /**
     * `nntp://nzb/<id>?t=<título>&s=<bytes>&b=<base>&c=<cópias>&l=<link>` — o `b`
     * diz DE QUAL indexador o id saiu (a chave vem das prefs, nunca da
     * URL), o `c` carrega as cópias ("base|id", encoded, separadas por
     * ";") na ordem de reserva e o `l` (JOTV 1.0.31 item 8, lote v1.54.0)
     * carrega o link do release no RSS — 1º degrau alternativo da cadeia
     * de download do NZB. URLs antigas sem `l` continuam funcionando.
     */
    fun sourceUrl(
        id: String,
        title: String,
        size: Long,
        base: String,
        copies: List<Pair<String, String>>,
        link: String = "",
    ): String {
        val sb = StringBuilder("nntp://nzb/").append(id)
            .append("?t=").append(URLEncoder.encode(title.ifBlank { "Release Usenet" }, "UTF-8"))
        if (size > 0) sb.append("&s=").append(size)
        sb.append("&b=").append(URLEncoder.encode(base, "UTF-8"))
        if (copies.isNotEmpty()) {
            sb.append("&c=").append(copies.joinToString(";") { (b, i) -> URLEncoder.encode("$b|$i", "UTF-8") })
        }
        if (link.isNotBlank()) sb.append("&l=").append(URLEncoder.encode(link, "UTF-8"))
        return sb.toString()
    }

    private fun queryParam(url: String, name: String): String? {
        val q = url.substringAfter('?', "")
        for (p in q.split('&')) {
            if (p.substringBefore('=') == name) {
                return runCatching { URLDecoder.decode(p.substringAfter('=', ""), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    fun baseFromUrl(url: String): String? = queryParam(url, "b")?.takeIf { it.isNotBlank() }

    fun copiesFromUrl(url: String): List<Pair<String, String>> =
        queryParam(url, "c")?.takeIf { it.isNotBlank() }
            ?.split(';')
            ?.mapNotNull { item ->
                val dec = runCatching { URLDecoder.decode(item, "UTF-8") }.getOrNull() ?: return@mapNotNull null
                val sep = dec.indexOf('|')
                if (sep <= 0) return@mapNotNull null
                dec.substring(0, sep) to dec.substring(sep + 1)
            }
            .orEmpty()

    fun idFromUrl(url: String): String =
        url.removePrefix("nntp://nzb/").substringBefore('?')

    /**
     * U2 (JOTV 1.0.31 item 4, lote v1.54.0): o título do release (`t=` da
     * URL) — é o que o motor usa p/ saber QUAL episódio abrir num pacote
     * de temporada (marcador SxxEyy).
     */
    fun tituloFromUrl(url: String): String = queryParam(url, "t").orEmpty()

    /** JOTV item 8 (lote v1.54.0): o link do release no RSS (`l=` da URL). */
    fun linkFromUrl(url: String): String = queryParam(url, "l").orEmpty()

    // ── Troca de cópia ────────────────────────────────────────────────────

    /**
     * O erro vale trocar p/ a cópia de outro indexador? São os erros do
     * ARTIGO/NZB (o outro upload tem outros message-ids, pode ter o que
     * este perdeu): artigo fora do ar (437/430), CRC32 do yEnc que não
     * bate, artigo truncado/vazio, segmento com tamanho errado (faltou
     * parte), RAR cortado ou RAR reconhecido pelo conteúdo. Erro de
     * PROVEDOR (login recusado, DNS, timeout) NÃO vale — a cópia usa o
     * mesmo provedor.
     */
    fun erroQueValeTrocarDeCopia(msg: String): Boolean {
        val m = msg.lowercase()
        return listOf(
            "não existe mais",     // artigo fora do ar no provedor (NntpClient)
            "não bate",           // CRC32 do yEnc não bate (Yenc.kt: "CRC32 não bate")
            "truncado",            // artigo truncado (Yenc.kt: "Artigo truncado: N de M bytes")
            "vazio",               // artigo vazio (Yenc.kt: "Artigo vazio na Usenet")
            "veio com",            // segmento com tamanho diferente (faltou parte)
            "cabeçalho de rar",    // RAR cortado (volume incompleto)
            "é um rar",            // RAR reconhecido pelo conteúdo
        ).any { it in m }
    }
}
