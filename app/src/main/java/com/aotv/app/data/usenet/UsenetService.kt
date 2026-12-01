package com.aotv.app.data.usenet

import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.remote.StremioStream
import com.aotv.app.data.remote.qualityRankOf

/**
 * Busca na Usenet p/ a folha de fontes (Frente 4, item 4.1, v1.52.0).
 *
 * O fluxo completo:
 *  1. Configurações tem provedor NNTP + indexador Newznab (chave do usuário —
 *     NADA embutido; sem cadastro, devolve lista VAZIA e nada muda);
 *  2. busca do release (`t=movie` por imdb / `t=tvsearch` por T+S+E);
 *  3. cada release vira uma fonte `nntp://nzb/<id>` na folha — o label carrega
 *     o título + o tamanho REAL informado pelo indexador (nunca inventado);
 *  4. ao tocar, o motor ([UsenetStreamer]) baixa o NZB, valida (arquivo único,
 *     sem RAR) e serve por HTTP local com Range.
 *
 * Erros: na BUSCA são silenciosos (a folha não pode travar por causa da
 * Usenet — devolve vazio); ao TOCAR o motivo aparece na tela de erro (o
 * servidor local devolve a mensagem). É a mesma polidez que os addons têm.
 */
object UsenetService {

    /**
     * Fontes NNTP do título. Vazio = sem cadastro, sem rede ou sem resultado.
     *
     * Correção (v1.52.0, rodada 2): a busca Newznab é OkHttp síncrono —
     * chamada direto na Main ela virava NetworkOnMainThreadException e
     * CRASHAVA o app ao abrir detalhe/player com a Usenet configurada
     * (nos caminhos com runCatching a exceção era engolida em silêncio e a
     * Usenet nunca aparecia). A função agora é suspensa e roda em IO: os
     * slots do filme/episódio e a folha do player já a chamam de coroutine.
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
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val api = NewznabClient(cfg.newznabBase, cfg.newznabKey, cfg.userAgent)
                val releases = if (season > 0) api.searchEpisode(title, season, episode, limit)
                    else api.searchMovie(imdbId, title, limit)
                releases.filter { it.id.isNotBlank() }.map { r ->
                    StremioStream(
                        label = if (r.size > 0) r.title else r.title.ifBlank { "Release Usenet" },
                        url = "nntp://nzb/${r.id}?t=${java.net.URLEncoder.encode(r.title, "UTF-8")}" +
                            (if (r.size > 0) "&s=${r.size}" else ""),
                        addon = "Usenet",
                        qualityRank = qualityRankOf(r.title),
                        // Texto CRU do release p/ o modo "texto do addon" (item 4.3c):
                        // é o que o indexador mandou, sem reescrever dado.
                        releaseText = r.title,
                        fileSize = r.size,
                    )
                }
            }.getOrDefault(emptyList())
        }
    }

    /** Fontes ligadas? (p/ o usuário saber por que nada apareceu — opcional nas telas.) */
    fun configured(prefs: PlatformPrefs): Boolean = Usenet.config(prefs).ready
}
