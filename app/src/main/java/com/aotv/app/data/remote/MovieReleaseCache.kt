package com.aotv.app.data.remote

import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.remote.dto.TmdbMovieDto
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cache em memória do detalhe de FILME do TMDB (Lote v1.47.3 — Calendário de
 * lançamentos). O padrão é o [SeriesDetailCache] das séries: os dois lados que
 * leem estreias de filme (a seção do calendário na Biblioteca e a tela de
 * calendário mês/semana) compartilham o mesmo cache, então o filme que um lado
 * já buscou o outro não busca de novo.
 *
 * Regras (as mesmas do cache de séries):
 * - 1 entrada por tmdbId, válida por 6h (data de lançamento não muda a cada minuto);
 * - falha de rede NÃO é cacheada (a próxima leitura tenta de novo);
 * - sem chave TMDB, devolve null sem chamar a rede;
 * - só o detalhe "magro" (append = ""): a data de lançamento (`release_date`)
 *   vem no corpo padrão do `movie/{id}` — as `release_dates` (país/certificação)
 *   não são precisas p/ o calendário;
 * - é cache de sessão: morrer com o processo é esperado; nada aqui é persistido.
 */
@Singleton
class MovieReleaseCache @Inject constructor(
    private val tmdb: TmdbApiService,
    private val prefs: PlatformPrefs,
) {
    private data class Cached(val detail: TmdbMovieDto, val atMs: Long)

    companion object {
        /** Validade de uma entrada do cache (mesmo ritmo do cache de séries). */
        const val TTL_MS = 6 * 60 * 60 * 1000L
    }

    private val lock = Any()
    private val cache = HashMap<Int, Cached>()

    /** Detalhe do filme, do cache quando válido, senão do TMDB. null sem chave ou em falha. */
    suspend fun get(tmdbId: Int): TmdbMovieDto? {
        if (tmdbId <= 0) return null
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val hit = cache[tmdbId]
            if (hit != null && now - hit.atMs < TTL_MS) return hit.detail
        }
        val apiKey = prefs.tmdbApiKey
        if (apiKey.isBlank()) return null
        val detail = runCatching { tmdb.getMovieDetail(tmdbId, append = "", apiKey = apiKey) }.getOrNull()
            ?: return null
        synchronized(lock) { cache[tmdbId] = Cached(detail, System.currentTimeMillis()) }
        return detail
    }

    /** Esvazia o cache (troca de perfil — mesmo motivo do [SeriesDetailCache.clear]). */
    fun clear() {
        synchronized(lock) { cache.clear() }
    }
}
