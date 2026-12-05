package com.aotv.app.ui.movies

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.aotv.app.data.local.MpvStepLog
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.torrent.TorrentMagnet
import com.aotv.app.data.torrent.Torrents
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import java.io.File

/**
 * Libmpv como segundo motor interno do player (Lote mpv 1, v1.36.0).
 *
 * AAR pré-compilado `io.github.abdallahmehiz:mpv-android-lib:0.1.12`
 * (Maven Central, MIT) — traz libmpv.so + libplayer.so p/ arm64-v8a E
 * armeabi-v7a (a TV do Davi é 32 bits), então o APK continua universal.
 * SEM NDK no CI, SEM compilar código nativo: só a dependência no gradle.
 *
 * Ciclo de vida (mesmo padrão do BaseMPVView do AAR): create → opções →
 * init → attachSurface no surfaceCreated → loadfile. Sem superfície, o
 * load fica pendente e dispara quando ela aparece. O mpv renderiza no
 * próprio contexto OpenGL (vo=gpu), ligado ao ciclo da SurfaceView.
 *
 * Tudo aqui é best-effort com runCatching: qualquer falha de init/load
 * devolve o controle p/ a sessão, que cai p/ o ExoPlayer (fallback) sem
 * crash — ver [MpvListener.onInitFailed] e o `mpvFallback` da sessão.
 *
 * Faixas de áudio/legenda: lidas das propriedades escalares
 * `track-list/N/...` do mpv e convertidas p/ `Tracks.Group` do Media3,
 * para a UI existente (painéis de legenda/áudio, pickAutoSub,
 * pickAutoAudio, forced/SDH) funcionar sem mudar — só a APLICAÇÃO da
 * escolha muda (aid/sid no mpv em vez de trackSelectionParameters).
 */
class MpvPlayer(
    context: Context,
    // var (não val): a piscina quente (MpvWarmPool) re-liga o listener da
    // sessão ao adotar o motor — o observer lê o listener atual a cada
    // evento, então trocar aqui vale p/ os eventos seguintes.
    private var listener: MpvListener,
) {
    interface MpvListener {
        /** Arquivo carregado e tocando (equivale ao STATE_READY do ExoPlayer). */
        fun onFileLoaded()
        /** Fim do arquivo. [eofReached] = terminou de verdade; false = erro ao abrir. */
        fun onEndFile(eofReached: Boolean)
        /** O libmpv não iniciou neste aparelho (falta .so, init falhou...). */
        fun onInitFailed()
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mpv = MPV()

    private var initialized = false
    private var initFailed = false
    private var surfaceAttached = false
    private var destroyed = false

    /**
     * Renderizador escolhido no painel Melhorar imagem (Lote mpv 2):
     * "gpu" (padrao) ou "gpu-next" (os dois existem no mpv 0.41 do AAR).
     * Vale no init e na (re)anexacao da superficie; trocar em reproducao
     * reinicia o VO (ver [applyVo]).
     */
    var preferredVo: String = "gpu"
        private set

    /** Shaders ja copiados p/ filesDir (ver [shaderDir]). */
    private var shadersInstalled = false

    /** Load pedido antes do init/superfície — dispara quando ambos existirem. */
    private var pendingLoad: PendingLoad? = null

    data class PendingLoad(
        val url: String,
        val headers: Map<String, String>,
        val seekMs: Long,
        val speed: Float,
        val startPaused: Boolean,
        val audioLang: String,
        val subLang: String,
    )

    /**
     * Observer de eventos do mpv — guardado como campo p/ remover no
     * destroy() (Lote mpv 4): antes ele era criado inline no construtor e
     * nunca era removido, então um evento nativo podia chegar num
     * observer de um player já destruído. Os `eventProperty` alimentam o
     * [MpvObservedProperties] (o Diagnóstico mostra os últimos valores).
     */
    private val eventObserver = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit
        override fun eventProperty(property: String, value: Long) {
            MpvObservedProperties.update(property, value)
        }
        override fun eventProperty(property: String, value: Boolean) {
            MpvObservedProperties.update(property, value)
        }
        override fun eventProperty(property: String, value: String) {
            MpvObservedProperties.update(property, value)
        }
        override fun eventProperty(property: String, value: Double) {
            MpvObservedProperties.update(property, value)
        }
        override fun eventProperty(property: String, value: MPVNode) = Unit
        override fun event(eventId: Int, data: MPVNode) {
            // Chega na thread de eventos do mpv — tudo p/ a Main.
            when (eventId) {
                MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> mainHandler.post {
                    if (!destroyed) listener.onFileLoaded()
                }
                MPV.mpvEvent.MPV_EVENT_END_FILE -> mainHandler.post {
                    if (destroyed) return@post
                    val eof = runCatching { mpv.getPropertyBoolean("eof-reached") }.getOrNull() == true
                    listener.onEndFile(eof)
                }
            }
        }
    }

    init {
        MpvStepLog.beginSession(appContext)
        MpvStepLog.append(appContext, "create: MpvPlayer")
        mpv.addObserver(eventObserver)
    }

    /** Troca o listener (a piscina quente adota o motor com o listener da sessão). */
    fun rebindListener(newListener: MpvListener) {
        listener = newListener
    }

    /** Motor iniciado e saudável (pronto p/ adotar ou devolver à piscina). */
    val isWarm: Boolean get() = initialized && !initFailed && !destroyed

    /** Já destruído (nunca reutilizar). */
    val isDestroyed: Boolean get() = destroyed

    /** Para a reprodução e deixa o motor ocioso (p/ devolver à piscina quente). */
    fun stopPlayback() {
        if (!initialized || destroyed) return
        runCatching { mpv.command("stop") }
    }

    // ── Ciclo de vida ────────────────────────────────────────────────────

    /** Opções de playback do mpv (Lote mpv 3, v1.38.0) — valem no init e são reaplicadas ao vivo por [applyPlaybackOptions]. */
    var playbackOptions: MpvPlaybackOptions = MpvPlaybackOptions()
        private set

    /**
     * Aplica as opções de playback do mpv. Antes do init, só guarda (o init
     * lê o que está guardado); depois do init, aplica como propriedades —
     * todas valem sem reiniciar o vídeo (hwdec/cache valem no próximo
     * loadfile). A sessão chama isto quando as prefs mudam em Configurações.
     */
    fun applyPlaybackOptions(opts: MpvPlaybackOptions) {
        playbackOptions = opts
        if (!initialized || destroyed) return
        runCatching {
            mpv.setPropertyString("video-sync", opts.videoSync)
            mpv.setPropertyDouble("display-fps", opts.displayFps.toDouble())
            mpv.setPropertyString("hwdec", opts.hwdec)
            if (opts.cacheSecs > 0) mpv.setPropertyInt("cache-secs", opts.cacheSecs)
            mpv.setPropertyString("audio-pitch-correction", if (opts.pitchCorrection) "yes" else "no")
            mpv.setPropertyInt("sub-pos", opts.subPos.coerceIn(0, 100))
            // v1.45.0 (item 2): volume do mpv, 0–200% (o `volume-max` já foi fixado no init).
            mpv.setPropertyDouble("volume", opts.volumePercent.coerceIn(0, 200).toDouble())
        }
    }

    /** Atraso de áudio do mpv, em segundos (Lote mpv 3: a mesma barra de sincronia do ExoPlayer). */
    fun applyAudioDelay(seconds: Double) {
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyDouble("audio-delay", seconds) }
    }

    /** Volume do mpv, 0–200% (v1.45.0, item 2): o boost (LoudnessEnhancer) só vale no ExoPlayer; no mpv o ganho é a propriedade `volume` com `volume-max=200`. Acima de 100 pode distorcer — a UI avisa. */
    fun setVolumePercent(percent: Int) {
        val clean = percent.coerceIn(0, 200)
        playbackOptions = playbackOptions.copy(volumePercent = clean)
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyDouble("volume", clean.toDouble()) }
    }

    /** Volume atual do mpv, 0–200 (o que foi aplicado por último, não o que o mpv devolve). */
    val volumePercent: Int get() = playbackOptions.volumePercent

    /** Escreve um screenshot do quadro atual em [path] (v1.45.0, item 5: prévias de busca no mpv). False sem motor ou sem quadro. */
    fun screenshotToFile(path: String): Boolean {
        if (!initialized || destroyed) return false
        return runCatching { mpv.command("screenshot-to-file", path) }.isSuccess
    }

    /** Posição vertical das legendas (sub-pos, 0..100; 100 = embaixo). */
    fun applySubPos(pos: Int) {
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyInt("sub-pos", pos.coerceIn(0, 100)) }
    }

    /** Correção de tom ao mudar a velocidade (audio-pitch-correction). */
    fun applyPitchCorrection(enabled: Boolean) {
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyString("audio-pitch-correction", if (enabled) "yes" else "no") }
    }

    /**
     * Capítulos do arquivo (MKV e outros — Lote mpv 3, v1.38.0), lidos das
     * propriedades escalares `chapter-list/N/...` do mpv (mesmo padrão do
     * [readTracks]). Título vazio vira "" (a barra usa "Capítulo N").
     * O ExoPlayer (Media3 1.6.0) NÃO expõe capítulos MKV — lá a lista é
     * sempre vazia (ver [PlayerSession.progressMarkers]).
     */
    fun readChapters(): List<MpvChapter> {
        val out = ArrayList<MpvChapter>()
        val count = runCatching { mpv.getPropertyInt("chapter-list/count") }.getOrNull() ?: 0
        for (i in 0 until count) {
            val time = runCatching { mpv.getPropertyDouble("chapter-list/$i/time") }.getOrNull() ?: continue
            val title = runCatching { mpv.getPropertyString("chapter-list/$i/title") }.getOrNull().orEmpty()
            out += MpvChapter(title, (time * 1000).toLong().coerceAtLeast(0L))
        }
        return out
    }

    /** create + opções de init + init. Idempotente; falha → onInitFailed. */
    fun initIfNeeded() {
        if (initialized || initFailed || destroyed) return
        // Lote mpv 3: o init lê as prefs persistidas (são as mesmas que a
        // sessão aplica ao vivo) — o init pode correr antes do primeiro
        // LaunchedEffect da tela, então depender só da sessão deixaria a
        // 1ª reprodução com os padrões.
        runCatching {
            val p = PlatformPrefs(appContext)
            playbackOptions = MpvPlaybackOptions(
                displayFps = p.mpvDisplayFps,
                videoSync = p.mpvVideoSync,
                hwdec = p.mpvHwdec,
                cacheSecs = p.mpvCacheSecs,
                pitchCorrection = p.mpvPitchCorrection,
                subPos = p.mpvSubPos,
                volumePercent = p.mpvVolume,
            )
        }
        // Lote mpv 4: extras do init (scripts Lua, IPC, yt-dlp) — lidos aqui
        // porque o init pode correr antes do primeiro LaunchedEffect da tela
        // (e o pré-carregamento da piscina quente inicia sem tela nenhuma).
        val scriptsEnabled = runCatching { PlatformPrefs(appContext).mpvScripts }.getOrDefault(true)
        val ipcEnabled = runCatching { PlatformPrefs(appContext).mpvIpc }.getOrDefault(false)
        MpvStepLog.append(
            appContext,
            "init: opções vo=${preferredVo} hwdec=${playbackOptions.hwdec} video-sync=${playbackOptions.videoSync} display-fps=${playbackOptions.displayFps}",
        )
        val ok = runCatching {
            val configDir = File(appContext.filesDir, "mpv").apply { mkdirs() }
            val cacheDir = File(appContext.cacheDir, "mpv").apply { mkdirs() }
            // Scripts Lua (Lote mpv 4): os exemplos embutidos são copiados
            // p/ filesDir/mpv/scripts na 1ª vez; o mpv carrega sozinho os
            // .lua dessa pasta no init (config-dir = filesDir/mpv).
            runCatching { MpvScripts.ensureExamples(appContext) }
            mpv.create(appContext)
            // Fix C7 (JOTV 1.0.30, lote v1.53.0): passo gravado logo após o
            // mpv.create() — o crash nativo do relato (5× no mesmo passo, entre
            // "init: opções" e "init: ok/falhou") não dizia SE sobreviveu ao
            // create. Com este passo, a próxima morte localiza a chamada exata.
            MpvStepLog.append(appContext, "init: mpv.create() ok")
            // CinemaOS 11 (lote v1.54.0, correção do review): sobreviver ao
            // mpv.create() É a prova do Fix A — o crash nativo do relato
            // acontece dentro do create, então chegar aqui significa que o
            // motor abriu. Marca a flag GLOBAL que destrava o ramo
            // anime → Libmpv do modo Automático
            // ([resolveAutoPlaybackEngine]; prefs.mpvCreateProven). Com a
            // flag ainda falsa, o Auto mantém o anime no ExoPlayer.
            runCatching { PlatformPrefs(appContext).mpvCreateProven = true }
            mpv.setOptionString("config", "yes")
            mpv.setOptionString("config-dir", configDir.absolutePath)
            mpv.setOptionString("gpu-shader-cache-dir", cacheDir.absolutePath)
            mpv.setOptionString("icc-cache-dir", cacheDir.absolutePath)
            // Renderizador em contexto próprio (vo=gpu, contexto EGL do mpv).
            mpv.setOptionString("vo", preferredVo)
            // Decodificação por hardware no Android (MediaCodec por padrão);
            // "mediacodec-copy" ou "no" (software) só por escolha nas
            // Configurações — NUNCA mediacodec-copy como padrão em aparelho
            // fraco (copia cada quadro p/ a CPU e satura o SoC).
            mpv.setOptionString("hwdec", playbackOptions.hwdec)
            // Correcao A (Lote mpv 2, v1.37.0) — video engasgando: o video
            // ficava lento em partes apos alguns segundos, como perda de FPS
            // em jogo, sem travar tudo. Causa mais provavel: o padrao do mpv
            // (video-sync=audio) apresenta os quadros no relogio do audio;
            // num painel de 60 Hz, conteudo de 24 fps cai na cadencia 3:2
            // (quadros repetidos de forma desigual) e a correcao de deriva
            // audio-video aparece como "lentidao em partes". Com
            // video-sync=display-resample o mpv trava a apresentacao no
            // vsync da tela e reajusta a velocidade do audio (o display-fps
            // fica na deteccao automatica do mpv, padrao 0 = detectar).
            // Candidatos REJEITADOS, com motivo:
            // - hwdec=mediacodec-copy: COPIA cada quadro decodificado p/ a
            //   CPU antes de subir p/ a textura — num SoC fraco de TV satura
            //   a thread do codec (medido em 0,78x tempo real num Amlogic
            //   de 4x Cortex-A55) e reproduz o proprio sintoma relatado.
            //   O mediacodec zero-copy atual ja e o caminho certo.
            // - vo=gpu-next: existe no mpv 0.41, mas troca o pipeline de
            //   shaders inteiro (libplacebo) e ja quebrou com mediacodec em
            //   alguns aparelhos — fica como ESCOLHA no painel, nao padrao.
            // - demuxer-max-bytes / demuxer-readahead-secs: sao p/ engasgo
            //   de REDE (pausa p/ cache); o sintoma e de ritmo de quadro,
            //   nao de buffer — e o isBuffering ja cobre a pausa p/ cache.
            // A prova final e o teste do Davi na TV/celular (ver o reporte).
            // Lote mpv 3 (v1.38.0): o engasgo PERSISTIU na v1.37.0 mesmo com
            // display-resample — os valores acima agora vêm das prefs
            // (video-sync e display-fps manual nas Configurações do mpv) e
            // o display-fps pode ser fixado à mão quando a detecção
            // automática do mpv erra no painel do aparelho.
            mpv.setOptionString("video-sync", playbackOptions.videoSync)
            if (playbackOptions.displayFps > 0) {
                mpv.setOptionString("display-fps", playbackOptions.displayFps.toString())
            }
            if (playbackOptions.cacheSecs > 0) {
                mpv.setOptionString("cache-secs", playbackOptions.cacheSecs.toString())
            }
            mpv.setOptionString(
                "audio-pitch-correction",
                if (playbackOptions.pitchCorrection) "yes" else "no",
            )
            mpv.setOptionString("sub-pos", playbackOptions.subPos.coerceIn(0, 100).toString())
            // v1.45.0 (item 2): volume do mpv, 0–200%. O `volume-max` é
            // fixado no init (só vale como opção); o `volume` vale ao vivo
            // por [applyPlaybackOptions] e [setVolumePercent]. Acima de 100
            // é ganho digital e pode distorcer — a UI avisa.
            mpv.setOptionString("volume-max", "200")
            mpv.setOptionString("volume", playbackOptions.volumePercent.coerceIn(0, 200).toString())
            mpv.setOptionString("force-window", "no")
            // Scripts Lua (Lote mpv 4): "no" desliga o carregamento de
            // scripts; "yes" é o padrão do mpv.
            mpv.setOptionString("load-scripts", if (scriptsEnabled) "yes" else "no")
            // Servidor IPC do mpv (Lote mpv 4, cliente-servidor): socket no
            // armazenamento interno, só quando ligado nas Configurações.
            // O socket é do UID do app — só outro app no aparelho acessa.
            if (ipcEnabled) {
                mpv.setOptionString("input-ipc-server", MpvIpc.socketPath(appContext).absolutePath)
            }
            // Precisa ficar idle 1x p/ o loadfile funcionar antes da superfície.
            mpv.setOptionString("idle", "once")
            // O app escolhe as faixas sozinho (pickAutoSub/pickAutoAudio) —
            // o mpv não pré-seleciona legenda nenhuma.
            mpv.setOptionString("sub-auto", "no")
            // yt-dlp (Lote mpv 4): o AAR 0.1.12 não traz o binário yt-dlp —
            // sem ele, `ytdl=yes` não resolve nada. O ponto de integração é
            // [MpvYtdlp.binaryPath]: se um lote futuro embutir o binário, o
            // init liga o ytdl e aponta o caminho; até lá, fica desligado
            // (as fontes já chegam resolvidas pelos addons).
            val ytdlpPath = runCatching { MpvYtdlp.binaryPath(appContext) }.getOrNull()
            if (ytdlpPath != null) {
                mpv.setOptionString("ytdl", "yes")
                mpv.setOptionString("script-opts", "ytdl_hook-ytdl_path=$ytdlpPath")
            } else {
                mpv.setOptionString("ytdl", "no")
            }
            // Fix C7 (JOTV 1.0.30, lote v1.53.0): TODAS as opções passaram — o
            // crash nativo (se ocorrer) é dentro do mpv.init() em si.
            MpvStepLog.append(appContext, "init: opções aplicadas — entrando no mpv.init()")
            mpv.init()
            initialized = true
        }.isSuccess
        if (ok) {
            MpvStepLog.append(appContext, "init: ok")
            observePlaybackProperties()
        } else {
            MpvStepLog.append(appContext, "init: falhou")
            initFailed = true
            mainHandler.post { listener.onInitFailed() }
        }
    }

    /**
     * Observa as propriedades úteis p/ o app (Lote mpv 4) — os valores
     * chegam no [eventObserver] e vão p/ [MpvObservedProperties], que o
     * Diagnóstico mostra. Só depois do init: observar antes do handle
     * existir não registra nada.
     */
    private fun observePlaybackProperties() {
        runCatching {
            mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
            mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
            mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("core-idle", MPV.mpvFormat.MPV_FORMAT_FLAG)
        }
    }

    /** SurfaceView pronta: inicia (se preciso), anexa e dispara load pendente. */
    fun onSurfaceCreated(surface: Surface) {
        if (destroyed) return
        initIfNeeded()
        if (!initialized) return
        runCatching {
            mpv.attachSurface(surface)
            MpvStepLog.append(appContext, "attachSurface: ok")
            mpv.setOptionString("force-window", "yes")
            surfaceAttached = true
            // Lote mpv 4: o motor reutilizado da piscina volta com vo=null
            // (o giveBack soltou o VO no onSurfaceDestroyed) — restaura
            // antes do load, senão o vídeo toca sem imagem. P/ motor novo
            // é o mesmo valor do init (sem efeito).
            mpv.setPropertyString("vo", preferredVo)
            val pending = pendingLoad
            if (pending != null) {
                pendingLoad = null
                doLoad(pending)
            }
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyString("android-surface-size", "${width}x$height") }
    }

    /** SurfaceView destruída: solta o VO antes do detach (padrão do AAR). */
    fun onSurfaceDestroyed() {
        if (!initialized) return
        runCatching {
            mpv.setPropertyString("vo", "null")
            mpv.setPropertyString("force-window", "no")
            mpv.detachSurface()
            MpvStepLog.append(appContext, "detachSurface: ok")
            surfaceAttached = false
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        pendingLoad = null
        // Lote mpv 4: remover o observer antes de destruir — sem isto, um
        // evento nativo podia chegar num observer de um player morto.
        runCatching { mpv.removeObserver(eventObserver) }
        runCatching {
            if (surfaceAttached) {
                mpv.setPropertyString("vo", "null")
                mpv.detachSurface()
                surfaceAttached = false
            }
        }
        runCatching { mpv.destroy() }
        MpvStepLog.markCleanShutdown(appContext)
    }

    // ── Carregar ─────────────────────────────────────────────────────────

    /**
     * Toca [url] (já limpa: sem sufixo Kodi `|...`, magnet já resolvido
     * p/ a URL local do P2P). Headers vão p/ `http-header-fields` antes
     * do loadfile — é o que os links de addon exigem (Referer/UA).
     * Sem init/superfície, fica pendente. [seekMs] aplica no FILE_LOADED.
     */
    fun load(
        url: String,
        headers: Map<String, String>,
        seekMs: Long,
        speed: Float,
        startPaused: Boolean,
        audioLang: String,
        subLang: String,
    ) {
        val req = PendingLoad(url, headers, seekMs, speed, startPaused, audioLang, subLang)
        if (!initialized || !surfaceAttached) {
            pendingLoad = req
            initIfNeeded()
            return
        }
        doLoad(req)
    }

    private fun doLoad(req: PendingLoad) {
        // O log registra só o host (nunca a URL inteira — pode ter token).
        val host = runCatching { java.net.URL(req.url).host }.getOrNull()
            ?: if (TorrentMagnet.isMagnet(req.url)) "magnet" else "?"
        MpvStepLog.append(appContext, "loadfile: $host")
        runCatching {
            val fields = (STREAM_HEADERS + req.headers).entries
                .joinToString(",") { (k, v) -> "$k: ${escapeMpvListValue(v)}" }
            mpv.setOptionString("http-header-fields", fields)
            if (req.audioLang.isNotBlank()) mpv.setOptionString("alang", req.audioLang)
            if (req.subLang.isNotBlank()) mpv.setOptionString("slang", req.subLang)
            mpv.setPropertyDouble("speed", req.speed.toDouble())
            mpv.command("loadfile", req.url)
            if (req.startPaused) mpv.setPropertyBoolean("pause", true)
        }
    }

    /** Seek guardado p/ depois do FILE_LOADED (o loadfile ainda não aceita posição). */
    fun seekAfterLoad(seekMs: Long) {
        if (seekMs <= 0L) return
        runCatching { mpv.command("seek", (seekMs / 1000.0).toString(), "absolute") }
    }

    // ── Controles ────────────────────────────────────────────────────────

    fun positionMs(): Long =
        runCatching { mpv.getPropertyDouble("time-pos") }.getOrNull()
            ?.let { (it * 1000).toLong().coerceAtLeast(0L) } ?: 0L

    fun durationMs(): Long =
        runCatching { mpv.getPropertyDouble("duration") }.getOrNull()
            ?.let { (it * 1000).toLong().coerceAtLeast(0L) } ?: 0L

    fun isPlaying(): Boolean {
        if (!initialized || destroyed) return false
        val paused = runCatching { mpv.getPropertyBoolean("pause") }.getOrNull() == true
        val idle = runCatching { mpv.getPropertyBoolean("core-idle") }.getOrNull() == true
        return !paused && !idle
    }

    fun isBuffering(): Boolean =
        runCatching { mpv.getPropertyBoolean("paused-for-cache") }.getOrNull() == true

    fun setPlaying(playing: Boolean) {
        runCatching { mpv.setPropertyBoolean("pause", !playing) }
    }

    fun seekTo(ms: Long) {
        runCatching { mpv.command("seek", (ms / 1000.0).toString(), "absolute") }
    }

    fun setSpeed(rate: Float) {
        runCatching { mpv.setPropertyDouble("speed", rate.toDouble()) }
    }

    // ── Faixas (áudio/legenda) ───────────────────────────────────────────

    /** Faixa de áudio do mpv (id da track-list) ou null = nenhuma. */
    fun setAudioTrackId(id: Int?) {
        if (id == null) return
        runCatching { mpv.setPropertyInt("aid", id) }
    }

    /** Faixa de legenda do mpv (id da track-list); null = desligar. */
    fun setSubTrackId(id: Int?) {
        runCatching {
            if (id == null) mpv.setPropertyString("sid", "no")
            else mpv.setPropertyInt("sid", id)
        }
    }

    /**
     * Lê a track-list do mpv e devolve (áudio, legenda) como Groups do
     * Media3 — mesmo formato que o listener do ExoPlayer entrega, p/ a
     * UI e a lógica de escolha automática não saberem qual motor está
     * tocando. O id do mpv vai no [Format.id] (é o que selectAudio /
     * enableTextGroup usam p/ aplicar a escolha).
     */
    fun readTracks(): Pair<List<Tracks.Group>, List<Tracks.Group>> {
        val audio = ArrayList<Tracks.Group>()
        val text = ArrayList<Tracks.Group>()
        val count = runCatching { mpv.getPropertyInt("track-list/count") }.getOrNull() ?: 0
        for (i in 0 until count) {
            val type = runCatching { mpv.getPropertyString("track-list/$i/type") }.getOrNull() ?: continue
            if (type != "audio" && type != "sub") continue
            val id = runCatching { mpv.getPropertyInt("track-list/$i/id") }.getOrNull() ?: continue
            val lang = runCatching { mpv.getPropertyString("track-list/$i/lang") }.getOrNull()
            val title = runCatching { mpv.getPropertyString("track-list/$i/title") }.getOrNull()
                ?.takeIf { it.isNotBlank() }
            val codec = runCatching { mpv.getPropertyString("track-list/$i/codec") }.getOrNull()
            val selected = runCatching { mpv.getPropertyBoolean("track-list/$i/selected") }.getOrNull() == true
            val forced = runCatching { mpv.getPropertyBoolean("track-list/$i/forced") }.getOrNull() == true
            val isDefault = runCatching { mpv.getPropertyBoolean("track-list/$i/default") }.getOrNull() == true
            var flags = 0
            if (forced) flags = flags or C.SELECTION_FLAG_FORCED
            if (isDefault) flags = flags or C.SELECTION_FLAG_DEFAULT
            val format = Format.Builder()
                .setId(id.toString())
                .setLanguage(lang)
                .setLabel(title)
                .setSampleMimeType(mimeForCodec(codec, type))
                .setSelectionFlags(flags)
                .build()
            val group = Tracks.Group(
                TrackGroup("mpv-$id", format),
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(selected),
            )
            if (type == "audio") audio.add(group) else text.add(group)
        }
        return audio to text
    }

    private fun mimeForCodec(codec: String?, type: String): String? {
        val c = codec?.lowercase() ?: return null
        return when (type) {
            "audio" -> when (c) {
                "aac" -> "audio/mp4a-latm"
                "ac3" -> "audio/ac3"
                "eac3" -> "audio/eac3"
                "dts" -> "audio/vnd.dts"
                "truehd" -> "audio/true-hd"
                "opus" -> "audio/opus"
                "mp3" -> "audio/mpeg"
                "flac" -> "audio/flac"
                "vorbis" -> "audio/vorbis"
                "pcm_s16le", "pcm_s24le", "pcm_s32le" -> "audio/raw"
                else -> null
            }
            else -> when (c) {
                "subrip" -> "application/x-subrip"
                "ass", "ssa" -> "text/x-ssa"
                "mov_text" -> "application/mp4"
                "webvtt" -> "text/vtt"
                "hdmv_pgs_subtitle" -> "application/pgs"
                "dvd_subtitle" -> "application/vobsub"
                else -> null
            }
        }
    }

    // ── Estilo (cor + legenda) ───────────────────────────────────────────

    /** Sliders de cor do perfil (Lote 1, v1.9.0): os 4 que o mpv tem como propriedade. Preset e daltonismo ficam p/ o Lote mpv 2 (são cadeias de efeitos do ExoPlayer). */
    fun applyColor(state: ColorFilterState) {
        runCatching {
            mpv.setPropertyDouble("brightness", (state.brightness * 100).toDouble().coerceIn(-100.0, 100.0))
            mpv.setPropertyDouble("contrast", ((state.contrast - 1f) * 100).toDouble().coerceIn(-100.0, 100.0))
            mpv.setPropertyDouble("saturation", ((state.saturation - 1f) * 100).toDouble().coerceIn(-100.0, 100.0))
            mpv.setPropertyDouble("hue", state.hueDegrees.toDouble().coerceIn(-180.0, 180.0))
        }
    }

    /** Estilo da legenda do perfil (tamanho, cor, fundo, contorno, fonte). */
    fun applySubStyle(
        sizeScale: Float,
        textColorArgb: Int,
        withBg: Boolean,
        bgOpacity: Float,
        outline: Boolean,
        font: String,
    ) {
        runCatching {
            mpv.setOptionString("sub-font-size", (55 * sizeScale).toInt().coerceIn(10, 200).toString())
            mpv.setOptionString("sub-color", "#%08X".format(textColorArgb))
            val bgAlpha = (bgOpacity.coerceIn(0f, 1f) * 255).toInt()
            mpv.setOptionString(
                "sub-back-color",
                if (withBg) "#%02X000000".format(bgAlpha) else "#00000000",
            )
            mpv.setOptionString("sub-border-size", if (outline) "3" else "0")
            if (font.isNotBlank() && font != "default") mpv.setOptionString("sub-font", font)
        }
    }

    // ── Melhorar imagem (Lote mpv 2, v1.37.0) ─────────────────────────────

    /**
     * Troca o renderizador ("gpu" ou "gpu-next"). Guarda a escolha p/ o
     * init e p/ a proxima superficie; com o VO ja ativo, troca na hora
     * (o mpv reinicia o VO sozinho). Valor desconhecido volta p/ "gpu".
     * Best-effort: se a troca falhar, o video continua no VO atual.
     */
    fun applyVo(vo: String) {
        val clean = if (vo == "gpu-next") "gpu-next" else "gpu"
        preferredVo = clean
        if (!initialized || destroyed) return
        runCatching { mpv.setPropertyString("vo", clean) }
    }

    /**
     * Copia os shaders empacotados (assets/shaders/) p/ filesDir/mpv-shaders
     * na primeira utilizacao e devolve o diretorio. SO os arquivos da
     * allowlist ([ENHANCE_SHADER_ALLOWLIST]) sao copiados — nunca caminho
     * arbitrario (o painel so manda ids do catalogo). null = a copia falhou
     * (o upscaler degrada p/ os escaladores built-in; os filtros continuam).
     */
    fun shaderDir(): File? {
        val dir = File(appContext.filesDir, "mpv-shaders").apply { mkdirs() }
        if (shadersInstalled) return dir.takeIf { it.isDirectory }
        var ok = true
        for (name in ENHANCE_SHADER_ALLOWLIST) {
            runCatching {
                val target = File(dir, name)
                val bytes = appContext.assets.open("shaders/$name").use { it.readBytes() }
                if (!target.exists() || target.length() != bytes.size.toLong()) target.writeBytes(bytes)
            }.onFailure { ok = false }
        }
        shadersInstalled = ok
        return dir.takeIf { ok }
    }

    /**
     * Aplica o estado do painel Melhorar imagem no mpv, sem reiniciar o
     * video. A cadeia de shaders vai por caminho absoluto em `glsl-shaders`
     * (separador ":" — o formato do libmpv no Android); etapa cujo arquivo
     * nao foi instalado e PULADA (o preset degrada p/ os escaladores
     * built-in em vez de fingir que o shader existe). A daltonizacao vai
     * por ultimo na cadeia (correcao depois da gradacao, como no ReShade);
     * sem upscaler, ela vai sozinha. O `video-sync` NAO e mexido aqui:
     * fica display-resample do init (correcao A) — o movimento suave so
     * liga/desliga a `interpolation`.
     */
    fun applyEnhance(state: EnhanceState, daltonism: DaltonismMode) {
        if (!initialized || destroyed) return
        runCatching {
            val dir = shaderDir()
            val shaderFiles = ArrayList<String>()
            if (dir != null) {
                for (id in resolveEnhanceChain(state)) {
                    val file = enhanceStepById(id)?.file ?: continue
                    val f = File(dir, file)
                    if (f.exists()) shaderFiles.add(f.absolutePath)
                }
                daltonizeShaderFile(daltonism)?.let { name ->
                    val f = File(dir, name)
                    if (f.exists()) shaderFiles.add(f.absolutePath)
                }
            }
            mpv.setPropertyString("glsl-shaders", shaderFiles.joinToString(":"))
            val deband = state.debandParts
            mpv.setPropertyBoolean("deband", state.deband)
            mpv.setPropertyInt("deband-iterations", deband.iter)
            mpv.setPropertyDouble("deband-threshold", deband.threshold.toDouble())
            mpv.setPropertyDouble("deband-range", deband.range.toDouble())
            mpv.setPropertyDouble("deband-grain", deband.grain.toDouble())
            // Interpolação de quadros (Lote mpv 3, v1.38.0): o "Movimento
            // suave" liga/desliga e o estilo (interpPreset) escolhe o tscale.
            // "off" desliga mesmo com o toggle ligado; sem estilo conhecido
            // cai no "linear" (padrão do mpv). Custo: interpolar pesa na GPU
            // — em aparelho fraco o Auto já trava o preset no mais leve e o
            // vigia desce a cadeia (ver EnhanceCatalog.autoPickPreset).
            if (state.smoothMotion && state.interpPreset != "off") {
                mpv.setPropertyBoolean("interpolation", true)
                interpTscale(state.interpPreset)?.let { mpv.setPropertyString("tscale", it) }
            } else {
                mpv.setPropertyBoolean("interpolation", false)
            }
            if (state.toneMapping != "auto" && state.toneMapping in ENHANCE_TONE_MAPPINGS) {
                mpv.setPropertyString("tone-mapping", state.toneMapping)
            }
            mpv.setPropertyString("hdr-compute-peak", if (state.hdrPeak) "yes" else "auto")
            if (state.deinterlace in listOf("auto", "yes", "no")) {
                mpv.setPropertyString("deinterlace", state.deinterlace)
            }
            if (state.scale in ENHANCE_SCALERS) mpv.setPropertyString("scale", state.scale)
            if (state.cscale in ENHANCE_SCALERS) mpv.setPropertyString("cscale", state.cscale)
            if (state.dscale in ENHANCE_SCALERS) mpv.setPropertyString("dscale", state.dscale)
            // O mpv 0.41 nao tem opcao unica "antiring": sao tres (escala,
            // croma e reducao) e o slider unico aplica o mesmo valor nas tres.
            val antiring = state.antiring.coerceIn(0f, 1f).toDouble()
            mpv.setPropertyDouble("scale-antiring", antiring)
            mpv.setPropertyDouble("cscale-antiring", antiring)
            mpv.setPropertyDouble("dscale-antiring", antiring)
            mpv.setPropertyInt("gamma", state.gamma.toInt().coerceIn(-100, 100))
        }
    }

    /**
     * Custo por passada e contadores de quadros, lidos do proprio mpv (aba
     * Desempenho). `vo-passes` devolve um mapa categoria -> lista de
     * passadas, cada uma com `desc`, `avg`/`peak` em NANOSSEGUNDOS e
     * `samples`/`count` (ver o stats.lua embutido no mpv 0.41). O total e o
     * MAIOR total por categoria — as categorias se sobrepoem e soma-las
     * dobraria a conta. Qualquer falha de leitura devolve contadores zerados
     * e lista vazia (a aba mostra "sem dados"), nunca crasha.
     */
    fun readPerf(): MpvPerf {
        val dropped = runCatching { mpv.getPropertyInt("frame-drop-count") }.getOrNull() ?: 0
        val delayed = runCatching { mpv.getPropertyInt("vo-delayed-frame-count") }.getOrNull() ?: 0
        val mistimed = runCatching { mpv.getPropertyInt("mistimed-frame-count") }.getOrNull() ?: 0
        val fps = runCatching { mpv.getPropertyDouble("video-params/average-frame-rate") }.getOrNull()
            ?.takeIf { it > 0 }
        val passes = ArrayList<MpvPass>()
        var totalMs = 0.0
        runCatching {
            val json = mpv.getPropertyNode("vo-passes")?.toJson() ?: return@runCatching
            val root = org.json.JSONObject(json)
            val keys = root.keys()
            while (keys.hasNext()) {
                val category = keys.next()
                val arr = root.optJSONArray(category) ?: continue
                var categoryMs = 0.0
                for (i in 0 until arr.length()) {
                    val pass = arr.optJSONObject(i) ?: continue
                    val avgMs = pass.optDouble("avg", 0.0) / 1_000_000.0
                    val peakMs = pass.optDouble("peak", 0.0) / 1_000_000.0
                    val desc = pass.optString("desc", "").takeIf { it.isNotBlank() } ?: continue
                    passes.add(MpvPass("$category — $desc", avgMs, peakMs))
                    categoryMs += avgMs
                }
                if (categoryMs > totalMs) totalMs = categoryMs
            }
        }
        return MpvPerf(passes, dropped.toLong(), delayed.toLong(), mistimed.toLong(), fps, totalMs)
    }

    // ── Infos técnicas ───────────────────────────────────────────────────

    /** Dados do stream p/ o painel técnico (mesmo TechInfo do ExoPlayer). */
    fun techInfo(casting: Boolean): TechInfo {
        val w = runCatching { mpv.getPropertyInt("video-params/w") }.getOrNull()
        val h = runCatching { mpv.getPropertyInt("video-params/h") }.getOrNull()
        val fps = runCatching { mpv.getPropertyDouble("video-params/average-frame-rate") }.getOrNull()
        val vcodec = runCatching { mpv.getPropertyString("video-params/codec") }.getOrNull()
        val acodec = runCatching { mpv.getPropertyString("audio-params/codec") }.getOrNull()
        val vbr = runCatching { mpv.getPropertyInt("video-bitrate") }.getOrNull()
            ?.takeIf { it > 0 }?.div(1000)
        val battery = runCatching { readBatteryStatus(appContext) }.getOrNull()
        return TechInfo(
            engine = "Libmpv",
            videoCodec = vcodec,
            videoResolution = if (w != null && h != null && w > 0 && h > 0) "${w}x$h" else null,
            videoFps = fps?.takeIf { it > 0 }?.let { "%.3f".format(it).trimEnd('0').trimEnd('.') },
            videoBitrateKbps = vbr,
            audioCodec = acodec,
            audioOutput = collectAudioOutput(appContext, casting),
            batteryLevelPercent = battery?.levelPercent,
            batteryCharging = battery?.isCharging,
        )
    }

    /** Posição até onde há dados em cache (p/ a barra de progresso). */
    fun bufferedPositionMs(): Long {
        val ahead = runCatching { mpv.getPropertyDouble("demuxer-cache-time") }.getOrNull() ?: 0.0
        return (positionMs() + (ahead * 1000).toLong()).coerceAtLeast(0L)
    }

    /** FPS do stream (p/ a linha "24 fps · tela 60 Hz" das infos técnicas). */
    fun videoFps(): Float? =
        runCatching { mpv.getPropertyDouble("video-params/average-frame-rate") }.getOrNull()
            ?.takeIf { it > 0 }?.toFloat()

    /** Largura/altura do vídeo p/ o selo de qualidade e o modo Automático. */
    fun videoSize(): Pair<Int, Int> {
        val w = runCatching { mpv.getPropertyInt("video-params/w") }.getOrNull() ?: 0
        val h = runCatching { mpv.getPropertyInt("video-params/h") }.getOrNull() ?: 0
        return w to h
    }

    companion object {
        /** Escapa valor p/ lista do mpv separada por vírgula (\, e \\). */
        internal fun escapeMpvListValue(v: String): String =
            v.replace("\\", "\\\\").replace(",", "\\,")

        /** MediaItem só p/ reaproveitar o MIME (.m3u8) na hora de resolver a URL — o mpv toca a URL direta. */
        internal fun playUrlFor(context: Context, url: String): String {
            val (clean, _) = splitKodiStreamHeaders(url)
            return when {
                TorrentMagnet.isMagnet(clean) -> Torrents.get(context).playUrl(clean)
                // Frente 4 (item 4.1, v1.52.0): Usenet vira HTTP local com Range,
                // igual no ExoPlayer (ver mediaItemFor em MoviePlayerScreen).
                clean.startsWith("nntp://nzb/") -> com.aotv.app.data.usenet.Usenet.get(context).playUrl(clean)
                else -> clean
            }
        }
    }
}

/** Um capítulo do arquivo (ver [MpvPlayer.readChapters]). */
data class MpvChapter(val title: String, val timeMs: Long)

/**
 * Opções de playback do mpv (Lote mpv 3, v1.38.0). Padrões = o comportamento
 * de hoje: display-fps 0 (o mpv detecta), video-sync display-resample,
 * hwdec mediacodec zero-copy, cache 0 (padrão do mpv), correção de tom
 * ligada, legenda embaixo (sub-pos 100).
 */
data class MpvPlaybackOptions(
    val displayFps: Float = 0f,
    val videoSync: String = "display-resample",
    val hwdec: String = "mediacodec",
    val cacheSecs: Int = 0,
    val pitchCorrection: Boolean = true,
    val subPos: Int = 100,
    /** Volume do mpv, 0–200% (v1.45.0, item 2). 100 = sem ganho. */
    val volumePercent: Int = 100,
)

/** Uma passada do VO do mpv (ver [MpvPlayer.readPerf]): tempos em ms por quadro. */
data class MpvPass(val desc: String, val avgMs: Double, val peakMs: Double)

/**
 * Custo e contadores do mpv (aba Desempenho). [totalAvgMs] e o maior total
 * por categoria de `vo-passes` (as categorias se sobrepoem). [fps] e o fps
 * do video, ou null sem video.
 */
data class MpvPerf(
    val passes: List<MpvPass>,
    val dropped: Long,
    val delayed: Long,
    val mistimed: Long,
    val fps: Double?,
    val totalAvgMs: Double,
)
