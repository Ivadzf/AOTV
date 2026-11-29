// ─── ui/common/CustomPosterUrl.kt (Lote 19 — item 3, pôster personalizado) ──
// Resolvedor em Compose: lê o modelo de link (CustomPosters.template) e
// devolve a URL montada, ou o fallback (pôster normal) quando não dá p/
// montar. Reage à troca do modelo em Configurações → Layout → Pôsteres.

package com.aotv.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.data.local.CustomPosters

@Composable
fun rememberCustomPosterUrl(
    tmdbId: Int?,
    imdbId: String?,
    type: String?,
    shape: String,
    fallback: String?,
): String? {
    val template by CustomPosters.template.collectAsStateWithLifecycle()
    return remember(template, tmdbId, imdbId, type, shape) {
        CustomPosters.resolve(template, tmdbId, imdbId, type, shape) ?: fallback
    }
}
