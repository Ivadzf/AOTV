package com.aotv.app

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.aotv.app.data.local.CrashLog
import com.aotv.app.data.sync.ContinuousSync
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.Dispatchers

@HiltAndroidApp
class AotvApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        // Registro do último crash (Lote 13, v1.23.0): arquivo local lido na
        // página de Diagnóstico. Primeiro, para pegar crash de qualquer init.
        CrashLog.install(this)
        // Inicializa o Google Cast (lazy). Em aparelho sem Google Play Services (algumas TV
        // boxes), getSharedInstance lança — engolimos: o app funciona sem Cast.
        runCatching {
            com.google.android.gms.cast.framework.CastContext.getSharedInstance(this)
        }
        // Lote 23 (v1.33.0): sync contínuo p/ o Drive — agenda o trabalho
        // periódico quando o toggle está ligado (e desagenda quando
        // desligado) e dispara um sync se o último tem mais de 24 h.
        // Nada trava a abertura: o sync roda em 2º plano e qualquer falha
        // só fica p/ o próximo ciclo (ver ContinuousSync).
        ContinuousSync.applyEnabled(this)
        ContinuousSync.maybeSyncOnOpen(this)
        // Lote VPN (v1.40.0): ligar automático da VPN — conecta o perfil
        // ativo ao abrir o app quando o toggle está ligado. Sem travar a
        // abertura: se o sistema ainda não autorizou, fica pendente p/ a
        // tela da VPN (ver VpnAutoConnect).
        runCatching { com.aotv.app.data.vpn.VpnAutoConnect.maybeConnectOnOpen(this) }
        // Lote v1.47.4: vigia do calendário de lançamentos — reajusta o
        // trabalho periódico (6 h) conforme os avisos manuais do perfil
        // ativo (ligado só quando há título com o toggle "Avisar" do
        // detalhe). Sem travar a abertura.
        runCatching {
            com.aotv.app.data.recordings.WorkScheduler.syncReleaseCalendarWatch(
                this,
                com.aotv.app.data.local.PlatformPrefs(this).calendarManual.isNotEmpty(),
            )
        }
    }

    // ImageLoader afinado para TV box / aparelhos fracos (Android 9+):
    // - cache de memória limitado (15%) e disco (256MB) evita OOM/jank
    // - RGB_565 corta uso de memória de bitmap pela metade (posters/backdrops)
    // - crossfade leve; sem allowHardware em telas que reusam bitmaps em listas
    override fun newImageLoader(): ImageLoader {
        // Device fraco (TV box / low-RAM): sem crossfade (anima bitmap a cada scroll = jank),
        // sem hardware bitmap (Mali antiga estoura o limite em listas) e cache menor.
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val lowRam = am.isLowRamDevice || am.memoryClass <= 128
        return ImageLoader.Builder(this)
            // As imagens seguem o resolvedor do catálogo para evitar capas vazias por falha de DNS.
            .okHttpClient { com.aotv.app.data.remote.AppDns.mediaClient }
            // v1.0.9 — no máximo 8 imagens baixando/decodificando ao mesmo tempo
            // (era 4 na v1.0.8). Com 4, o catálogo demorava demais pra encher
            // depois que a troca de tamanho invalidou o cache. O OkHttp já
            // limita image.tmdb.org a 5 conexões por host, então 8 é limitado
            // na prática — e sem limite, a home disparava dezenas de downloads
            // juntos e saturava a conexão em internet lenta.
            .dispatcher(Dispatchers.IO.limitedParallelism(8))
            // Sem crossfade nem fora de low-RAM: animar o bitmap a cada scroll
            // em lista = jank (antes era 150 ms fora de low-RAM).
            .crossfade(0)
            .allowRgb565(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (lowRam) 0.10 else 0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            .apply {
                // Sem hardware bitmap em Android < 8 OU device fraco (mais estável em listas longas).
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || lowRam) allowHardware(false)
            }
            // GIF anima (capa das pastas das coleções). Android 9+ usa o decodificador do sistema.
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(coil.decode.ImageDecoderDecoder.Factory())
                else add(coil.decode.GifDecoder.Factory())
            }
            .build()
    }
}
