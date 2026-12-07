package com.aotv.app.data.usenet

import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.remote.StremioStream
import com.aotv.app.data.remote.qualityRankOf

/**
 * Busca na Usenet p/ a folha de fontes (Frente 4, item 4.1, v1.52.0).
 *
 * O fluxo completo:
 *  1. Configurações tem provedor NNTP + indexador(es) Newznab (chave do
 *     usuário — NADA embutido; sem cadastro, devolve lista VAZIA e nada muda);
 *  2. U1 (JOTV 1.0.31, lote v1.54.0): a busca vai a TODOS os indexadores
 *     ligados, na ordem de prioridade, e cada resposta mede o tempo;
 *  3. a MESMA VERSÃO em vários indexadores vira UM resultado só — o NZB sai
 *     do indexador de prioridade mais alta (no empate, o mais rápido), e o
 *     label mostra o indexador principal + quantas cópias existem
 *     ("host +2 cópias"); as cópias viajam na URL p/ a TROCA DE CÓPIA do
 *     motor ([UsenetStreamer.Job]);
 *  4. ao tocar, o motor baixa o NZB (do principal; falhando, da cópia),
 *     valida (arquivo único, sem RAR) e serve por HTTP local com Range.
 *
 * Erros: na BUSCA são silenciosos por indexador (um indexador fora do ar
 * não pode travar a folha — o que ele tem a mais aparece sem ele); ao TOCAR
 * o motivo aparece na tela de erro (o servidor local devolve a mensagem).
 * É a mesma polidez que os addons têm.
 */
object UsenetService {

    /**
     * Fontes NNTP do título. Vazio = sem cadastro, sem rede ou sem resultado.
     *
     * Correção (v1.52.0, rodada 2): a busca Newznab é OkHttp síncrono —
     * chamada direto na Main ela virava NetworkOnMainThreadException e
     * CRASHAVA o app. A função é suspensa e roda em IO.
     */
    suspend fun sourcesFor(
        prefs: PlatformPrefs,
        title: String,
        imdbId: String,
        season: Int = 0,
        episode: Int = 0,
        limit: Int = 6,
    ): List<StremioStream> {
        val cfg = Usenet.config(prefs)
        if (!cfg.ready || title.isBlank()) return emptyList()
        val ativos = UsenetIndexers.ativos(cfg.indexers, cfg.newznabBase, cfg.newznabKey)
        if (ativos.isEmpty()) return emptyList()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val encontrados = ativos.flatMap { ix ->
                    val t0 = System.nanoTime()
                    val releases = runCatching {
                        UsenetIndexers.clientFor(ix, cfg.userAgent).let { api ->
                            if (season > 0) api.searchEpisode(title, season, episode, limit)
                            else api.searchMovie(imdbId, title, limit)
                        }
                    }.getOrElse { emptyList() }
                    // Empate de prioridade = o indexador que respondeu mais rápido.
                    val latencia = ((System.nanoTime() - t0) / 1_000_000L).toInt()
                    releases.filter { it.id.isNotBlank() }
                        .map { UsenetIndexers.IndexedRelease(it, ix, latencia) }
                }
                UsenetIndexers.dedupeByVersion(encontrados).map { m -> mergedToStream(m) }
            }.getOrDefault(emptyList())
        }
    }

    /** Release mesclado → fonte `nntp://nzb/…` com origem + cópias na URL. */
    private fun mergedToStream(m: UsenetIndexers.MergedRelease): StremioStream {
        val r = m.principal.release
        val ix = m.principal.indexer
        val label = buildString {
            append(r.title.ifBlank { "Release Usenet" })
            append(" · ").append(UsenetIndexers.hostOf(ix.base).ifBlank { "indexador" })
            if (m.copies.isNotEmpty()) {
                append(" +").append(m.copies.size).append(if (m.copies.size == 1) " cópia" else " cópias")
            }
        }
        return StremioStream(
            label = label,
            url = UsenetIndexers.sourceUrl(
                id = r.id,
                title = r.title,
                size = r.size,
                base = ix.base,
                copies = m.copies.map { UsenetIndexers.normalizeBase(it.indexer.base) to it.release.id },
                // JOTV 1.0.31 item 8 (lote v1.54.0): o link do release vai na
                // URL p/ a cadeia de download do NZB (link → anexo) quando o
                // pedido pela API abrir página de login/limite. Só o PRINCIPAL
                // leva link — as cópias de reserva baixam pelo id mesmo.
                link = r.nzbLink,
            ),
            addon = "Usenet",
            qualityRank = qualityRankOf(r.title),
            // Texto CRU do release p/ o modo "texto do addon" (item 4.3c):
            // é o que o indexador mandou, sem reescrever dado.
            releaseText = r.title,
            fileSize = r.size,
        )
    }

    /** Fontes ligadas? (p/ o usuário saber por que nada apareceu — opcional nas telas.) */
    fun configured(prefs: PlatformPrefs): Boolean = Usenet.config(prefs).ready
}
