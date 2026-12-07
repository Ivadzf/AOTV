package com.aotv.app.ui.movies

import androidx.lifecycle.ViewModel
import com.aotv.app.data.local.DEFAULT_PLAYER_BUTTONS
import com.aotv.app.data.local.DEFAULT_PLAYER_TOP_ACTIONS
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.local.SubLangs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Rótulo em pt-BR de um botão do player, pelo id canônico. */
fun playerButtonLabel(id: String): String = when (id) {
    "subs" -> "Legendas"
    "audio" -> "Áudio"
    "sources" -> "Fontes"
    "episodes" -> "Episódios"
    "prev" -> "Anterior"
    "next" -> "Próximo"
    "screen" -> "Tela"
    "speed" -> "Velocidade"
    "pin" -> "Fixar fonte"
    "skip" -> "Pular abertura"
    "color" -> "Cor"
    "info" -> "Infos técnicas"
    // Hotfix v1.38.1: os 11 chips que já existiam no player mas não estavam
    // no catálogo + "engine" (troca de motor dentro do player).
    "enhance" -> "Melhorar imagem"
    "eq" -> "Equalizador"
    "night" -> "Modo noturno"
    "aspect" -> "Aspecto"
    "ambilight" -> "Ambilight"
    "sensory" -> "Sensorial"
    "xray" -> "X-Ray"
    "sleep" -> "Sleep timer"
    "private" -> "Modo privado"
    "external" -> "Player externo"
    "clip" -> "Baixar trecho"
    "engine" -> "Motor"
    else -> id
}

/** Rótulo em pt-BR de um botão do topo do player ("Voltar" sempre aparece). */
fun playerTopActionLabel(id: String): String = when (id) {
    "cast" -> "Transmitir"
    "rotate" -> "Girar"
    "lock" -> "Travar"
    else -> id
}

/**
 * Botões do player em vigor: os guardados, ou o padrão quando não há nada salvo.
 *
 * Hotfix v1.38.1 — migração: ids novos do catálogo que faltam numa lista
 * guardada entram na posição do padrão, sem reordenar o que o usuário já
 * moveu. Sem isto, quem salvou a lista antiga de 12 veria os 11 chips
 * novos sumirem do player ([orderPlayerChips] descarta id do catálogo
 * fora da lista guardada) — e nunca os veria nas Configurações.
 */
fun effectivePlayerButtons(saved: List<String>): List<String> {
    if (saved.isEmpty()) return DEFAULT_PLAYER_BUTTONS
    val merged = saved.toMutableList()
    for (id in DEFAULT_PLAYER_BUTTONS) {
        if (id !in merged) {
            val pos = merged.count { DEFAULT_PLAYER_BUTTONS.indexOf(it) < DEFAULT_PLAYER_BUTTONS.indexOf(id) }
            merged.add(pos.coerceIn(0, merged.size), id)
        }
    }
    return merged
}

/** Botões do topo do player em vigor: os guardados, ou o padrão quando não há nada salvo. */
fun effectivePlayerTopActions(saved: List<String>): List<String> =
    saved.ifEmpty { DEFAULT_PLAYER_TOP_ACTIONS }

/**
 * Preferências do player (Fase C). Lê os fluxos do PlatformPrefs, então mudar
 * nas Configurações aplica na hora no player, mesmo com ele na pilha.
 * Lista guardada vazia = padrão; guardar a lista igual ao padrão limpa o salvo.
 */
@HiltViewModel
class PlayerPrefsViewModel @Inject constructor(
    private val prefs: PlatformPrefs,
) : ViewModel() {
    /** Botões do player guardados, na ordem (vazio = padrão). */
    val buttons: StateFlow<List<String>> = prefs.playerButtonsFlow

    /** Move um botão da lista em vigor ([delta] -1 sobe, 1 desce). Só vale para botão ligado. */
    fun moveButton(id: String, delta: Int) {
        val cur = effectivePlayerButtons(buttons.value).toMutableList()
        val i = cur.indexOf(id)
        val j = i + delta
        if (i < 0 || j !in cur.indices) return
        cur[i] = cur[j].also { cur[j] = cur[i] }
        saveButtons(cur)
    }

    /** Liga ou desliga um botão. Ligar volta o botão na posição que ele tem no padrão. */
    fun setButtonEnabled(id: String, enabled: Boolean) {
        val cur = effectivePlayerButtons(buttons.value).toMutableList()
        if (enabled) {
            if (id !in cur) {
                val pos = cur.count { DEFAULT_PLAYER_BUTTONS.indexOf(it) < DEFAULT_PLAYER_BUTTONS.indexOf(id) }
                cur.add(pos, id)
            }
        } else {
            cur.remove(id)
        }
        saveButtons(cur)
    }

    /** Volta os botões do player para o padrão (limpa o salvo). */
    fun resetButtons() { prefs.playerButtons = emptyList() }

    private fun saveButtons(list: List<String>) {
        prefs.playerButtons = if (list == DEFAULT_PLAYER_BUTTONS) emptyList() else list
    }

    /** Botões do topo do player guardados (vazio = padrão). "Voltar" sempre aparece. */
    val topActions: StateFlow<List<String>> = prefs.playerTopActionsFlow

    /** Liga ou desliga um botão do topo. */
    fun setTopActionEnabled(id: String, enabled: Boolean) {
        val cur = effectivePlayerTopActions(topActions.value).toMutableList()
        if (enabled) {
            if (id !in cur) {
                val pos = cur.count { DEFAULT_PLAYER_TOP_ACTIONS.indexOf(it) < DEFAULT_PLAYER_TOP_ACTIONS.indexOf(id) }
                cur.add(pos, id)
            }
        } else {
            cur.remove(id)
        }
        prefs.playerTopActions = if (cur == DEFAULT_PLAYER_TOP_ACTIONS) emptyList() else cur
    }

    val tapSeek: StateFlow<Boolean> = prefs.playerTapSeekFlow
    fun setTapSeek(v: Boolean) { prefs.playerTapSeek = v }

    /** Sincronizar a taxa de atualização da tela com o fps do stream (Lote 16 item 4). */
    val frameRate: StateFlow<Boolean> = prefs.playerFrameRateFlow
    fun setFrameRate(v: Boolean) { prefs.playerFrameRate = v }

    /** Gate de dados móveis ao dar play (Lote 25 item 7, v1.35.0 — Frente C):
     * "ask" (perguntar sempre) | "allow" (liberar sempre) | "block" (só Wi-Fi). */
    val mobileDataGate: StateFlow<String> = prefs.mobileDataGateFlow
    fun setMobileDataGate(v: String) { prefs.mobileDataGate = v }

    /** Governador de bateria (Lote 25 item 8, v1.35.0 — Frente C): com
     * bateria ≤ 20% e sem carregar, sugere o modo economia 1x por sessão. */
    val batteryGovernor: StateFlow<Boolean> = prefs.batteryGovernorFlow
    fun setBatteryGovernor(v: Boolean) { prefs.batteryGovernor = v }

    /** Saída de áudio (Lote 25 item 9, v1.35.0 — Frente C): GLOBAL (do
     * aparelho, não do perfil) — "auto" | "speakers" | "receiver". */
    val audioOutput: StateFlow<String> = prefs.audioOutputFlow
    fun setAudioOutput(v: String) { prefs.audioOutput = v }

    /** Passthrough Dolby/DTS (Lote 25 item 9, v1.35.0 — Frente C): GLOBAL.
     * Só vale a partir da próxima reprodução (o sink nasce com o player). */
    val audioPassthrough: StateFlow<Boolean> = prefs.audioPassthroughFlow
    fun setAudioPassthrough(v: Boolean) { prefs.audioPassthrough = v }

    /** "Foreign audio only" (Lote 16 item 3): a legenda só abre sozinha quando o áudio é estrangeiro. */
    val subForeignOnly: StateFlow<Boolean> = prefs.subForeignOnlyFlow
    fun setSubForeignOnly(v: Boolean) { prefs.subForeignOnly = v }

    /** Ocultar legendas SDH/CC na escolha automática (Lote 16 item 3). */
    val subHideSdh: StateFlow<Boolean> = prefs.subHideSdhFlow
    fun setSubHideSdh(v: Boolean) { prefs.subHideSdh = v }

    val swipeSeek: StateFlow<Boolean> = prefs.playerSwipeSeekFlow
    fun setSwipeSeek(v: Boolean) { prefs.playerSwipeSeek = v }

    /** Intervalos de pulo em segundos (Lote 2 item 4, v1.47.0): 5/10/15/20/30, voltar e avançar independentes. */
    val skipBackSecs: StateFlow<Int> = prefs.playerSkipBackSecsFlow
    fun setSkipBackSecs(v: Int) { prefs.playerSkipBackSecs = v }
    val skipFwdSecs: StateFlow<Int> = prefs.playerSkipFwdSecsFlow
    fun setSkipFwdSecs(v: Int) { prefs.playerSkipFwdSecs = v }

    val volBoost: StateFlow<Boolean> = prefs.playerVolBoostFlow
    fun setVolBoost(v: Boolean) { prefs.playerVolBoost = v }

    val volBoostLevel: StateFlow<Float> = prefs.playerVolBoostLevelFlow
    fun setVolBoostLevel(v: Float) { prefs.playerVolBoostLevel = v.coerceIn(1f, 2f) }

    val mini: StateFlow<Boolean> = prefs.playerMiniFlow
    fun setMini(v: Boolean) { prefs.playerMini = v }

    val autoNext: StateFlow<Boolean> = prefs.playerAutoNextFlow
    fun setAutoNext(v: Boolean) { prefs.playerAutoNext = v }

    val autoNextDelay: StateFlow<Int> = prefs.playerAutoNextDelayFlow
    fun setAutoNextDelay(v: Int) { prefs.playerAutoNextDelay = v }

    val autoSwitch: StateFlow<Boolean> = prefs.playerAutoSwitchFlow
    fun setAutoSwitch(v: Boolean) { prefs.playerAutoSwitch = v }

    /**
     * Procurar outra fonte no começo (Lote mpv 3, v1.38.0): com o toggle
     * ligado, valem a troca automática ao abrir e o upgrade 1x de qualidade;
     * desligado, o player fica na fonte que começou. Em fonte P2P/torrent as
     * duas trocas NUNCA rodam sozinhas, mesmo com o toggle ligado.
     */
    val autoSwitchAtStart: StateFlow<Boolean> = prefs.playerAutoSwitchAtStartFlow
    fun setAutoSwitchAtStart(v: Boolean) { prefs.playerAutoSwitchAtStart = v }

    /**
     * CinemaOS 11 (lote v1.54.0, correção do review): prova do Fix A — o
     * `mpv.create()` do Libmpv já sobreviveu neste aparelho. GLOBAL (flag do
     * aparelho, setada pelo [MpvPlayer] logo após o create; default
     * `false`). Enquanto falsa, o modo Automático não roteia anime p/ o
     * Libmpv ([resolveAutoPlaybackEngine]).
     */
    val mpvCreateProven: Boolean get() = prefs.mpvCreateProven

    /** Guarda de duração (Lote 11, v1.21.0): avisar antes de tocar um arquivo com duração >10% diferente da do título. */
    val durationGuard: StateFlow<Boolean> = prefs.durationGuardFlow
    fun setDurationGuard(v: Boolean) { prefs.durationGuard = v }
    /** "Fontes só no player" (Frente 4, item 4.6, v1.52.0). */
    val sourcesOnlyPlayer: StateFlow<Boolean> = prefs.sourcesOnlyPlayerFlow
    fun setSourcesOnlyPlayer(v: Boolean) { prefs.sourcesOnlyPlayer = v }

    /** Tempo do watchdog antes de trocar de fonte, em segundos (8/12/20/30/45/60). */
    val sourceTimeout: StateFlow<Int> = prefs.playerSourceTimeoutFlow
    fun setSourceTimeout(v: Int) {
        val allowed = listOf(8, 12, 20, 30, 45, 60)
        prefs.playerSourceTimeout = allowed.minByOrNull { kotlin.math.abs(it - v) } ?: 12
    }

    /**
     * Subir a qualidade sozinho (Lote 19 item 7e, v1.29.0): com o toggle
     * ligado, o player troca 1x p/ uma fonte melhor logo no começo, sem
     * perder o ponto; desligado, fica na qualidade que começou. Padrão ligado.
     */
    val autoUpgrade: StateFlow<Boolean> = prefs.playerAutoUpgradeFlow
    fun setAutoUpgrade(v: Boolean) { prefs.playerAutoUpgrade = v }

    /**
     * Debrid só com arquivo pronto (Lote 19 item 7f, v1.29.0): com o toggle
     * ligado, a troca automática nunca abre torrent que o debrid ativo ainda
     * não tem pronto, p/ a conta não começar downloads sozinha. Sem conta de
     * debrid ativa, não muda nada. Padrão ligado.
     */
    val debridReadyOnly: StateFlow<Boolean> = prefs.playerDebridReadyOnlyFlow
    fun setDebridReadyOnly(v: Boolean) { prefs.playerDebridReadyOnly = v }

    /** Client ID do Anime-Skip, digitado pelo usuário ("" = desligado). */
    val animeSkipClientId: StateFlow<String> = prefs.playerAnimeSkipClientIdFlow
    fun setAnimeSkipClientId(v: String) { prefs.playerAnimeSkipClientId = v.trim() }

    /** Chave grátis do SubDL, digitada pelo usuário ("" = SubDL desligado, Lote 16 item 3). */
    val subDlApiKey: StateFlow<String> = prefs.subDlApiKeyFlow
    fun setSubDlApiKey(v: String) { prefs.subDlApiKey = v.trim() }

    // ── Lote 4 — Player parte 2 (v1.12.0) ────────────────────────────────────
    // Idiomas preferidos de áudio/legenda + reutilizar a última fonte do título.

    /**
     * Idioma preferido da faixa de ÁUDIO (código SubLangs, ex. "pob", "eng";
     * padrão "pob"). O player usa a família ISO 639-1 dele no ExoPlayer e
     * escolhe a faixa nesse idioma ao abrir o vídeo. Valor desconhecido volta
     * p/ "pob" (mesmo comportamento de antes, que era "pt" fixo).
     */
    val audioLang: StateFlow<String> = prefs.playerAudioLangFlow
    fun setAudioLang(v: String) { prefs.playerAudioLang = v }

    /**
     * Idioma preferido da LEGENDA. A pref já existia (`pref_sub_lang`, por
     * perfil, no PlatformPrefs) e o pickAutoSub já a usava; aqui ela só ganha
     * o mesmo acesso do PlayerPrefsViewModel que o áudio, p/ a tela do player
     * e as Configurações lerem as duas no mesmo lugar. O fluxo local espelha
     * o valor guardado (mesmo padrão do SettingsViewModel).
     */
    private val _subLang = MutableStateFlow(prefs.subLang)
    val subLang: StateFlow<String> = _subLang
    fun setSubLang(v: String) {
        val clean = v.takeIf { SubLangs.of(it) != null } ?: SubLangs.DEFAULT
        prefs.subLang = clean; _subLang.value = clean
    }

    /** Reutilizar a última fonte escolhida à mão em cada título (padrão ligado). */
    val reuseLastSource: StateFlow<Boolean> = prefs.playerReuseLastSourceFlow
    fun setReuseLastSource(v: Boolean) { prefs.playerReuseLastSource = v }

    /** Modo privado do perfil (Lote 2, v1.10.0): assistir sem gravar nada. */
    val privateMode: StateFlow<Boolean> = prefs.privateModeFlow
    fun setPrivateMode(v: Boolean) { prefs.privateMode = v }

    /** Blur/vidro fosco nos painéis do player (Lote 4, v1.12.0): mesma pref `pref_panel_blur` do detalhe. */
    val panelBlur: StateFlow<Boolean> = prefs.panelBlurFlow

    /** Cor do texto da legenda (ARGB; branco por padrão). v1.9.0. */
    val subColor: StateFlow<Int> = prefs.subColorFlow
    fun setSubColor(v: Int) { prefs.subColor = v }

    /** Opacidade do fundo da legenda (0,5–0,9; 0,78 por padrão). v1.9.0. */
    val subBgOpacity: StateFlow<Float> = prefs.subBgOpacityFlow
    fun setSubBgOpacity(v: Float) { prefs.subBgOpacity = v }

    /** Contorno preto ao redor do texto quando não há fundo. v1.9.0. */
    val subOutline: StateFlow<Boolean> = prefs.subOutlineFlow
    fun setSubOutline(v: Boolean) { prefs.subOutline = v }

    /** Fonte da legenda ("default", "monospace", "serif" ou "sans"). v1.9.0. */
    val subFont: StateFlow<String> = prefs.subFontFlow
    fun setSubFont(v: String) { prefs.subFont = v }

    /** Velocidade de reprodução salva do perfil (0,5x–2x; 1x por padrão). v1.9.0. */
    val speed: StateFlow<Float> = prefs.playerSpeedFlow
    fun setSpeed(v: Float) { prefs.playerSpeed = v }

    /**
     * Notas dos episódios visíveis (Lote 2 item 5). Só LEITURA aqui: a pref é
     * do detalhe (`pref_detail_episode_ratings`, por perfil) e o controle de
     * verdade fica em Configurações → Página de detalhes → Episódios. O player
     * só consome, p/ esconder o "★ nota" do painel de episódios junto com os
     * cards do detalhe — uma fonte única, sem segunda pref p/ o mesmo ajuste.
     */
    val episodeRatings: StateFlow<Boolean> = prefs.detailEpisodeRatingsFlow

    /** Filtro de correção de cor do vídeo (Lote 1, v1.9.0). */
    val colorBrightness: StateFlow<Float> = prefs.playerColorBrightnessFlow
    fun setColorBrightness(v: Float) { prefs.playerColorBrightness = v.coerceIn(-1f, 1f) }

    val colorContrast: StateFlow<Float> = prefs.playerColorContrastFlow
    fun setColorContrast(v: Float) { prefs.playerColorContrast = v.coerceIn(0f, 2f) }

    val colorSaturation: StateFlow<Float> = prefs.playerColorSaturationFlow
    fun setColorSaturation(v: Float) { prefs.playerColorSaturation = v.coerceIn(0f, 2f) }

    val colorHue: StateFlow<Float> = prefs.playerColorHueFlow
    fun setColorHue(v: Float) { prefs.playerColorHue = v.coerceIn(-180f, 180f) }

    val colorPreset: StateFlow<String> = prefs.playerColorPresetFlow
    fun setColorPreset(v: String) { prefs.playerColorPreset = v }

    val colorDaltonism: StateFlow<String> = prefs.playerColorDaltonismFlow
    fun setColorDaltonism(v: String) { prefs.playerColorDaltonism = v }

    // ── Melhorar imagem (Lote mpv 2, v1.37.0) — só vale com o Libmpv ────────

    /** Preset do upscaler ("auto", "anime_a"... "light", "off"). */
    val enhancePreset: StateFlow<String> = prefs.enhancePresetFlow
    fun setEnhancePreset(v: String) { prefs.enhancePreset = v }

    /** Qualidade da cadeia ("fast" = redes S, "high" = redes M/L). */
    val enhanceQuality: StateFlow<String> = prefs.enhanceQualityFlow
    fun setEnhanceQuality(v: String) { prefs.enhanceQuality = v }

    /** Saída do upscaler ("fit", "2x" ou "4x"). */
    val enhanceOutput: StateFlow<String> = prefs.enhanceOutputFlow
    fun setEnhanceOutput(v: String) { prefs.enhanceOutput = v }

    /** Cadeia própria do modo Avançado (JSON); "" = vale a cadeia do preset. */
    val enhanceChain: StateFlow<String> = prefs.enhanceChainFlow
    fun setEnhanceChain(v: String) { prefs.enhanceChain = v }

    /** Debanding ligado. */
    val enhanceDeband: StateFlow<Boolean> = prefs.enhanceDebandFlow
    fun setEnhanceDeband(v: Boolean) { prefs.enhanceDeband = v }

    /** Debanding como CSV "iter,limiar,alcance,grão". */
    val enhanceDebandCfg: StateFlow<String> = prefs.enhanceDebandCfgFlow
    fun setEnhanceDebandCfg(v: String) { prefs.enhanceDebandCfg = v }

    /** Movimento suave (interpolação do mpv). */
    val enhanceSmoothMotion: StateFlow<Boolean> = prefs.enhanceSmoothMotionFlow
    fun setEnhanceSmoothMotion(v: Boolean) { prefs.enhanceSmoothMotion = v }

    /** Tone-mapping p/ HDR em tela comum ("auto" = o padrão do mpv). */
    val enhanceToneMapping: StateFlow<String> = prefs.enhanceToneMappingFlow
    fun setEnhanceToneMapping(v: String) { prefs.enhanceToneMapping = v }

    /** Calcular o pico do HDR (hdr-compute-peak). */
    val enhanceHdrPeak: StateFlow<Boolean> = prefs.enhanceHdrPeakFlow
    fun setEnhanceHdrPeak(v: Boolean) { prefs.enhanceHdrPeak = v }

    /** Entrelaçado ("auto", "yes" ou "no"). */
    val enhanceDeinterlace: StateFlow<String> = prefs.enhanceDeinterlaceFlow
    fun setEnhanceDeinterlace(v: String) { prefs.enhanceDeinterlace = v }

    /** Escalador de ampliação (scale). */
    val enhanceScale: StateFlow<String> = prefs.enhanceScaleFlow
    fun setEnhanceScale(v: String) { prefs.enhanceScale = v }

    /** Escalador de croma (cscale). */
    val enhanceCscale: StateFlow<String> = prefs.enhanceCscaleFlow
    fun setEnhanceCscale(v: String) { prefs.enhanceCscale = v }

    /** Escalador de redução (dscale). */
    val enhanceDscale: StateFlow<String> = prefs.enhanceDscaleFlow
    fun setEnhanceDscale(v: String) { prefs.enhanceDscale = v }

    /** Antiring 0..1 (vale p/ os três escaladores juntos). */
    val enhanceAntiring: StateFlow<Float> = prefs.enhanceAntiringFlow
    fun setEnhanceAntiring(v: Float) { prefs.enhanceAntiring = v.coerceIn(0f, 1f) }

    /** Gama do mpv, -100..100 (0 = sem mudança). */
    val enhanceGamma: StateFlow<Float> = prefs.enhanceGammaFlow
    fun setEnhanceGamma(v: Float) { prefs.enhanceGamma = v.coerceIn(-100f, 100f) }

    /** Renderizador do mpv ("gpu" ou "gpu-next"). */
    val enhanceVo: StateFlow<String> = prefs.enhanceVoFlow
    fun setEnhanceVo(v: String) { prefs.enhanceVo = if (v == "gpu-next") "gpu-next" else "gpu" }

    /** Teto do vigia: preset mais pesado que a placa aguentou ("" = nenhum). */
    val enhanceWatchdogCap: StateFlow<String> = prefs.enhanceWatchdogCapFlow
    fun setEnhanceWatchdogCap(v: String) { prefs.enhanceWatchdogCap = v }

    // ── Lote mpv 3 (v1.38.0) — Playback avançado ─────────────────────────

    /** Estilo da interpolação de quadros do mpv: "off", "light", "standard", "smooth" ou "cinema". */
    val enhanceInterpPreset: StateFlow<String> = prefs.enhanceInterpPresetFlow
    fun setEnhanceInterpPreset(v: String) {
        prefs.enhanceInterpPreset = when (v) {
            "off", "light", "smooth", "cinema" -> v
            else -> "standard"
        }
    }

    /** Detecção de hardware do upscaling: "auto" (mede na 1ª vez que o mpv é usado), "weak" ou "strong". */
    val enhanceHwMode: StateFlow<String> = prefs.enhanceHwModeFlow
    fun setEnhanceHwMode(v: String) {
        prefs.enhanceHwMode = when (v) {
            "weak", "strong" -> v
            else -> "auto"
        }
    }

    /** Força medida do hardware: "" = ainda não medida, "weak" ou "strong". */
    val enhanceHwClass: StateFlow<String> = prefs.enhanceHwClassFlow
    fun setEnhanceHwClass(v: String) { prefs.enhanceHwClass = v }

    /** Taxa da tela p/ o video-sync do mpv, em Hz (0 = deixar o mpv detectar). */
    val mpvDisplayFps: StateFlow<Float> = prefs.mpvDisplayFpsFlow
    fun setMpvDisplayFps(v: Float) {
        val allowed = listOf(0f, 24f, 25f, 30f, 50f, 60f, 120f)
        prefs.mpvDisplayFps = allowed.minByOrNull { kotlin.math.abs(it - v) } ?: 0f
    }

    /** Sincronização de vídeo do mpv: "display-resample", "display-vdrop" ou "audio". */
    val mpvVideoSync: StateFlow<String> = prefs.mpvVideoSyncFlow
    fun setMpvVideoSync(v: String) {
        prefs.mpvVideoSync = when (v) {
            "display-vdrop", "audio" -> v
            else -> "display-resample"
        }
    }

    /** Decodificação por hardware do mpv: "mediacodec" (zero-copy), "mediacodec-copy" ou "no" (software). */
    val mpvHwdec: StateFlow<String> = prefs.mpvHwdecFlow
    fun setMpvHwdec(v: String) {
        prefs.mpvHwdec = when (v) {
            "mediacodec-copy", "no" -> v
            else -> "mediacodec"
        }
    }

    /** Cache do demuxer do mpv, em segundos (0 = padrão do mpv). */
    val mpvCacheSecs: StateFlow<Int> = prefs.mpvCacheSecsFlow
    fun setMpvCacheSecs(v: Int) {
        val allowed = listOf(0, 10, 30, 60, 120)
        prefs.mpvCacheSecs = allowed.minByOrNull { kotlin.math.abs(it - v) } ?: 0
    }

    /** Manter o tom da voz ao mudar a velocidade (mpv audio-pitch-correction; no ExoPlayer, o pitch acompanha o toggle). */
    val mpvPitchCorrection: StateFlow<Boolean> = prefs.mpvPitchCorrectionFlow
    fun setMpvPitchCorrection(v: Boolean) { prefs.mpvPitchCorrection = v }

    /** Posição vertical das legendas no mpv (sub-pos, 0..100; 100 = embaixo). */
    val mpvSubPos: StateFlow<Int> = prefs.mpvSubPosFlow
    fun setMpvSubPos(v: Int) { prefs.mpvSubPos = v.coerceIn(0, 100) }

    // ── Lote v1.45.0 ───────────────────────────────────────────────────────
    // Volume do mpv (item 2), corrida de fontes (item 6), prioridade do
    // autoplay (item 7), pré-busca do próximo episódio (item 8), URL da
    // IntroDB (item 4), trava do limite kids (item 10) e prévias de busca
    // (item 5). Espelham as prefs por perfil de PlatformPrefs.

    /** Volume do mpv, 0–200% (item 2). 100 = sem ganho. */
    val mpvVolume: StateFlow<Int> = prefs.mpvVolumeFlow
    fun setMpvVolume(v: Int) { prefs.mpvVolume = v.coerceIn(0, 200) }

    /** Corrida de fontes ligada (item 6). */
    val sourceRace: StateFlow<Boolean> = prefs.sourceRaceFlow
    fun setSourceRace(v: Boolean) { prefs.sourceRace = v }

    /** Corrida de fontes só no Wi-Fi (item 6). */
    val sourceRaceWifiOnly: StateFlow<Boolean> = prefs.sourceRaceWifiOnlyFlow
    fun setSourceRaceWifiOnly(v: Boolean) { prefs.sourceRaceWifiOnly = v }

    /** Ordem de prioridade dos addons no autoplay, JSON (item 7). */
    val autoplayAddonPriority: StateFlow<String> = prefs.autoplayAddonPriorityFlow
    fun setAutoplayAddonPriority(v: String) { prefs.autoplayAddonPriority = v }

    /** Ordem de prioridade das qualidades no autoplay (item 7). */
    val autoplayQualityPriority: StateFlow<String> = prefs.autoplayQualityPriorityFlow
    fun setAutoplayQualityPriority(v: String) { prefs.autoplayQualityPriority = v }

    /** Pré-busca das fontes do próximo episódio (item 8). */
    val nextEpPrefetch: StateFlow<Boolean> = prefs.nextEpPrefetchFlow
    fun setNextEpPrefetch(v: Boolean) { prefs.nextEpPrefetch = v }

    /** URL base da IntroDB (item 4). */
    val introDbBaseUrl: StateFlow<String> = prefs.introDbBaseUrlFlow
    fun setIntroDbBaseUrl(v: String) {
        prefs.introDbBaseUrl = v
        com.aotv.app.data.remote.IntroDbService.baseUrl = prefs.introDbBaseUrl
    }

    /** Trava do limite de idade kids por PIN (item 10). */
    val kidsAgeLimitLocked: StateFlow<Boolean> = prefs.kidsAgeLimitLockedFlow
    fun setKidsAgeLimitLocked(v: Boolean) { prefs.kidsAgeLimitLocked = v }

    /** Prévias na busca (item 5). */
    val seekPreview: StateFlow<Boolean> = prefs.seekPreviewFlow
    fun setSeekPreview(v: Boolean) { prefs.seekPreview = v }

    /** Pré-carregar o motor Libmpv ao abrir o detalhe do título (Lote mpv 4, v1.39.0). */
    val mpvPreload: StateFlow<Boolean> = prefs.mpvPreloadFlow
    fun setMpvPreload(v: Boolean) { prefs.mpvPreload = v }

    /** Carregar scripts Lua do mpv (pasta filesDir/mpv/scripts). */
    val mpvScripts: StateFlow<Boolean> = prefs.mpvScriptsFlow
    fun setMpvScripts(v: Boolean) { prefs.mpvScripts = v }

    /** Servidor IPC do mpv (socket no armazenamento interno; desligado por padrão). */
    val mpvIpc: StateFlow<Boolean> = prefs.mpvIpcFlow
    fun setMpvIpc(v: Boolean) { prefs.mpvIpc = v }

    /** Player padrão do perfil (Lote 4, v1.12.0): "exoplayer" (interno), "libmpv" (interno, Lote mpv 1 — v1.36.0) ou "external". */
    val engine: StateFlow<String> = prefs.playerEngineFlow
    fun setEngine(v: String) {
        prefs.playerEngine = when (v) {
            "external" -> "external"
            "libmpv" -> "libmpv"
            "auto" -> "auto" // CinemaOS 11 (lote v1.54.0): motor por conteúdo.
            else -> "exoplayer"
        }
    }

    /** Decoder de vídeo do perfil (Lote 4, v1.12.0): "hw" ou "hw_fallback". */
    val decoder: StateFlow<String> = prefs.playerDecoderFlow
    fun setDecoder(v: String) { prefs.playerDecoder = if (v == "hw_fallback") "hw_fallback" else "hw" }

    /**
     * Perfil de buffer do ExoPlayer (Lote 5 item 1, v1.14.0): "low", "normal"
     * ou "high" (ver [BufferProfile] em PlayerEngine.kt). "normal" é o
     * padrão do ExoPlayer. Vale a partir da próxima reprodução (o LoadControl
     * entra na criação do player). Valor desconhecido volta p/ "normal".
     */
    val buffer: StateFlow<String> = prefs.playerBufferFlow
    fun setBuffer(v: String) { prefs.playerBuffer = v }

    // ── CinemaOS 9 (lote v1.54.0): cache de VOD em disco — GLOBAL ──
    /** Modo do cache ("off" | "auto" | "manual"). Padrão desligado. */
    val vodCacheMode: StateFlow<String> = prefs.vodCacheModeFlow
    fun setVodCacheMode(v: String) {
        prefs.vodCacheMode = when (v) {
            "auto" -> "auto"
            "manual" -> "manual"
            else -> "off"
        }
    }

    /** Tamanho do cache no modo manual (bytes; a lista de opções é a de baixo). */
    val vodCacheManualBytes: StateFlow<Long> = prefs.vodCacheManualBytesFlow
    fun setVodCacheManualBytes(v: Long) { prefs.vodCacheManualBytes = v }

    /** Opções do tamanho manual do cache (CinemaOS: 100 MB–64 GB). */
    val vodCacheSizeOptions: List<Pair<Long, String>> = listOf(
        100L * 1024 * 1024 to "100 MB",
        250L * 1024 * 1024 to "250 MB",
        500L * 1024 * 1024 to "500 MB",
        1L * 1024 * 1024 * 1024 to "1 GB",
        2L * 1024 * 1024 * 1024 to "2 GB",
        4L * 1024 * 1024 * 1024 to "4 GB",
        8L * 1024 * 1024 * 1024 to "8 GB",
        16L * 1024 * 1024 * 1024 to "16 GB",
        32L * 1024 * 1024 * 1024 to "32 GB",
        64L * 1024 * 1024 * 1024 to "64 GB",
    )

    // ── Lote 9 — Player parte 3 (v1.19.0) ───────────────────────────────────
    // AutoSync (mede o atraso contra a legenda embutida, nunca inventa),
    // pular abertura automático, cartão "A seguir" e equalizador. Ver
    // PlayerAutoSync.kt e PlayerEqualizer.kt.

    /** Sincronização automática da legenda (padrão desligada; o botão no painel de Legendas mede o atraso). */
    val autoSync: StateFlow<Boolean> = prefs.playerAutoSyncFlow
    fun setAutoSync(v: Boolean) { prefs.playerAutoSync = v }

    /** Pular abertura/encerramento automaticamente ao entrar no segmento (padrão desligado). */
    val autoSkip: StateFlow<Boolean> = prefs.playerAutoSkipFlow
    fun setAutoSkip(v: Boolean) { prefs.playerAutoSkip = v }

    /**
     * QUAIS segmentos o pulo automático pode pular (CinemaOS item 26, lote
     * 10): CSV cru da pref — decodificar com [AutoSkipTypes.parse]. Vazio =
     * nenhum (o pulo automático fica ligado mas nunca pula).
     */
    val autoSkipTypesRaw: StateFlow<String> = prefs.playerAutoSkipTypesFlow
    fun setAutoSkipTypes(types: Set<String>) { prefs.playerAutoSkipTypes = AutoSkipTypes.serialize(types) }

    /** Cartão "A seguir" no fim do episódio (padrão ligado; o avanço automático é outra pref). */
    val upNext: StateFlow<Boolean> = prefs.playerUpNextFlow
    fun setUpNext(v: Boolean) { prefs.playerUpNext = v }

    /** Equalizador ligado (padrão desligado; só vale com o player aberto). */
    val equalizer: StateFlow<Boolean> = prefs.playerEqualizerFlow
    fun setEqualizer(v: Boolean) { prefs.playerEqualizer = v }

    /** Preset do equalizador (nome do preset do aparelho; "flat" = tudo em 0 dB). */
    val eqPreset: StateFlow<String> = prefs.playerEqPresetFlow
    fun setEqPreset(v: String) { prefs.playerEqPreset = v }

    /** Bandas do equalizador em dB inteiros, CSV ("0,3,-2,0,0"); "" = tudo em 0 dB. */
    val eqBands: StateFlow<String> = prefs.playerEqBandsFlow
    fun setEqBands(v: String) { prefs.playerEqBands = v }

    // ── Lote 12 — Frente 2 (Player e fontes, v1.22.0) ───────────────────────

    /** Modo de tela padrão do player (0 = Automático, 1 = Ajustar, 2 = Preencher, 3 = Zoom, 4 = Esticar). */
    val screenMode: StateFlow<Int> = prefs.playerScreenModeFlow
    fun setScreenMode(v: Int) { prefs.playerScreenMode = v }

    /** Folha de fontes em ranking (melhor → pior) em vez de agrupada por addon (padrão desligado). */
    val sourcesRanked: StateFlow<Boolean> = prefs.playerSourcesRankedFlow
    fun setSourcesRanked(v: Boolean) { prefs.playerSourcesRanked = v }
}
