// ─── data/local/CustomPosters.kt (Lote 19 — item 3, pôster personalizado) ───
// Modelo de link p/ pôster/backdrop do usuário (ex.: PublicMetaDB):
//   https://publicmetadb.com/{type}/{tmdb_id}/{shape}.jpg
// Marcadores: {tmdb_id} e {id} (id do TMDB), {imdb_id}, {type} (movie/series)
// e {shape} (poster/backdrop). Marcador sem dado vira string vazia; sobrando
// marcador no final ou fora de http(s), não monta URL — cai no pôster normal
// (nunca inventa dado).

package com.aotv.app.data.local

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object CustomPosters {
    const val EXAMPLE = "https://publicmetadb.com/{type}/{tmdb_id}/{shape}.jpg"

    private val _template = MutableStateFlow("")
    val template: StateFlow<String> = _template.asStateFlow()

    fun set(value: String) { _template.value = value.trim() }

    /** URL do pôster personalizado ou null (sem modelo/dado insuficiente/modelo inválido). */
    fun resolve(template: String, tmdbId: Int?, imdbId: String?, type: String?, shape: String): String? {
        val t = template.trim()
        if (t.isEmpty()) return null
        val tmdb = tmdbId?.takeIf { it > 0 }?.toString().orEmpty()
        val imdb = imdbId?.trim().orEmpty()
        if (tmdb.isEmpty() && imdb.isEmpty()) return null
        val url = t
            .replace("{tmdb_id}", tmdb)
            .replace("{id}", tmdb)
            .replace("{imdb_id}", imdb)
            .replace("{type}", type?.trim().orEmpty())
            .replace("{shape}", shape)
        if (url.contains('{') || url.contains('}')) return null
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        return url
    }
}
