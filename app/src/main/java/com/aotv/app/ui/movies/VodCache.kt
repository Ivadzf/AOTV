package com.aotv.app.ui.movies

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * CinemaOS 9 (lote v1.54.0) — cache de VOD em disco do ExoPlayer.
 *
 * O que resolve: cada VOD era baixado de novo a cada abertura — rever um
 * trecho, retomar de ontem ou reassistir gastava a internet outra vez. Com
 * o cache, os bytes que o ExoPlayer baixa de uma fonte .mp4/HLS direta
 * ficam em disco ([SimpleCache]) e a próxima abertura do MESMO URL lê do
 * disco: começa na hora e não gasta rede.
 *
 * O que NÃO entra no cache (guarda no `vodCacheFor`, no MoviePlayerScreen):
 * torrent/P2P (127.0.0.1 — já é local), arquivo de download (file:///
 * content:// — já está no disco) e TV ao vivo (outra tela, outro player).
 * O cache é do EXOPLAYER: Libmpv, player externo e Cast não o usam.
 *
 * Onde mora: `cacheDir/vod_cache` — pasta de CACHE do Android, que o
 * sistema pode reivindicar quando o aparelho ficar sem espaço (o app não
 * perde nada: é cache). A reserva de 1 GB livre ([VodCacheSizing.FREE_RESERVE_BYTES])
 * é o nosso próprio piso: com menos que isso utilizável, o cache desliga.
 */
object VodCacheSizing {
    /** Piso do CinemaOS: abaixo disso o cache não vale a pasta. */
    const val MIN_BYTES: Long = 100L * 1024 * 1024 // 100 MB

    /** Teto do CinemaOS. */
    const val MAX_BYTES: Long = 64L * 1024 * 1024 * 1024 // 64 GB

    /** "Pelo menos 1 GB sempre fica livre" — o cache nunca come desta reserva. */
    const val FREE_RESERVE_BYTES: Long = 1L * 1024 * 1024 * 1024

    /** Modo automático: usa até 25% do espaço livre da pasta de cache. */
    const val AUTO_FRACTION = 0.25

    /** Modo automático: teto de 2 GB (o auto é para "funcionar sem pensar"). */
    const val AUTO_MAX_BYTES: Long = 2L * 1024 * 1024 * 1024

    const val MODE_OFF = "off"
    const val MODE_AUTO = "auto"
    const val MODE_MANUAL = "manual"

    /**
     * Tamanho-alvo do cache em bytes, dado o modo, o valor manual e o
     * espaço livre na pasta. 0 = cache desligado.
     *
     * Regras (todas aplicadas também ao manual — a reserva é inegociável):
     * - espaço utilizável = livre − reserva de 1 GB; menor que o piso de
     *   100 MB → 0 (desligado: não adianta um cache de 60 MB);
     * - auto: 25% do espaço LIVRE, teto de 2 GB;
     * - manual: o valor escolhido (clampado ao teto de 64 GB);
     * - o resultado final nunca passa do utilizável e volta a 0 se cair
     *   abaixo do piso (o clamp da reserva "comeu" o cache).
     */
    fun resolveBytes(mode: String, manualBytes: Long, freeBytes: Long): Long {
        val usable = (freeBytes - FREE_RESERVE_BYTES).coerceAtLeast(0L)
        if (usable < MIN_BYTES) return 0L
        val target = when (mode) {
            MODE_AUTO -> (freeBytes * AUTO_FRACTION).toLong().coerceAtMost(AUTO_MAX_BYTES)
            MODE_MANUAL -> manualBytes.coerceIn(0L, MAX_BYTES)
            else -> 0L
        }
        val effective = target.coerceAtMost(usable)
        return if (effective < MIN_BYTES) 0L else effective
    }
}

/**
 * Instância única do [SimpleCache] por processo (a Media3 exige UMA
 * instância por pasta — criar duas crasha o acesso ao índice). O tamanho
 * do evictor (LRU) é fixado na PRIMEIRA criação do processo: mudar a pref
 * de tamanho vale na PRÓXIMA abertura do app (o texto da tela avisa).
 * Falha ao criar (disco cheio, índice corrompido) devolve null e o player
 * toca sem cache, como sempre — nunca derruba a reprodução.
 */
@OptIn(androidx.media3.common.util.UnstableApi::class)
object VodCache {
    @Volatile
    private var instance: SimpleCache? = null

    fun get(context: Context, sizeBytes: Long): SimpleCache? {
        if (sizeBytes <= 0L) return null
        return instance ?: synchronized(this) {
            instance ?: runCatching {
                val dir = File(context.cacheDir, "vod_cache")
                // A Media3 1.6.0 só tem o LeastRecentlyUsedCacheEvictor(maxBytes)
                // — o banco (StandaloneDatabaseProvider) guarda o índice do cache.
                val db = StandaloneDatabaseProvider(context)
                SimpleCache(dir, LeastRecentlyUsedCacheEvictor(sizeBytes), db)
            }.getOrNull().also { instance = it }
        }
    }
}
