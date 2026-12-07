package com.aotv.app.ui.live

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import android.view.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import android.widget.Toast
import com.aotv.app.data.live.LiveChannel
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.recordings.RecordingService
import com.aotv.app.data.recordings.RecordingStore
import com.aotv.app.data.recordings.ScheduledRecording
import com.aotv.app.ui.movies.ColorFilterDebouncer
import com.aotv.app.ui.movies.ColorFilterPanel
import com.aotv.app.ui.movies.ColorFilterState
import com.aotv.app.ui.movies.ColorPreset
import com.aotv.app.ui.movies.DaltonismMode
import com.aotv.app.ui.movies.RecordProgramDialog
import com.aotv.app.ui.movies.buildColorEffects
import com.aotv.app.ui.theme.*
import kotlinx.coroutines.delay
import androidx.media3.exoplayer.source.ConcatenatingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.FileDataSource
import android.net.Uri
import java.io.File
import com.aotv.app.data.live.LiveTimeshiftRecorder
import com.aotv.app.data.live.TimeshiftRing

/**
 * Frente 4 pós-teste (item 2.2, v1.52.0): destaque de foco do D-pad nos botões do
 * overlay do player ao vivo — SÓ na TV (o celular não muda nada: o foco visual só
 * aparece com navegação por controle, e no celular ele não é usado). Borda anelar
 * ([FocusRing]) + leve fundo claro quando focado, igual ao vocabulário da TV.
 * Também avisa quando o foco entrou/saiu p/ o overlay pausar o auto-hide.
 */
private fun Modifier.liveControlFocus(onInOverlay: (Boolean) -> Unit = {}): Modifier = composed {
    val isTv = com.aotv.app.ui.common.LocalIsTv.current
    if (!isTv) return@composed this
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    // Lote 18 (v1.54.1, OwnTV item 33): cor e espessura vêm do holder
    // publicado pela MainActivity (prefs "Destaque de foco"). Hex vazio
    // (ou inválido) = a cor do tema, como antes; espessura clampada 1–8dp.
    val ring = com.aotv.app.ui.theme.currentFocusRingState.value
    val ringColor = if (ring.hex.isBlank()) FocusRing
    else runCatching { Color(android.graphics.Color.parseColor(ring.hex)) }.getOrDefault(FocusRing)
    this
        .onFocusChanged { focused = it.isFocused; onInOverlay(it.isFocused) }
        .clip(shape)
        .background(if (focused) Color.White.copy(alpha = 0.14f) else Color.Transparent)
        .border(if (focused) ring.dp.dp else 0.dp, ringColor, shape)
}

/**
 * Player de canal ao vivo. Toca HLS ou TS com os cabeçalhos que a lista pede, mostra o que está
 * passando e troca de canal pela lista lateral ou pelas setas.
 *
 * Lote 8 (v1.18.0): canal reserva (outro canal com o mesmo nome de outra fonte, 1 tentativa),
 * erro real na tela, faixa de áudio lembrada por canal e registro no Continuar assistindo.
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(
    channelId: String,
    onBack: () -> Unit,
    viewModel: LivePlayerViewModel = hiltViewModel(),
    // Catch-up (v1.17.0): início e fim do programa, em epoch segundos; 0 = ao vivo normal.
    catchupStart: Long = 0L,
    catchupStop: Long = 0L,
    // Lote 12 (v1.22.0): abrir o guia a partir do player — voltar do guia
    // retorna ao player (a rota do guia fica por cima na pilha). Sem ele,
    // o botão do guia não aparece.
    onOpenGuide: (String) -> Unit = {},
) {
    com.aotv.app.ui.common.ImmersiveFullscreen()
    com.aotv.app.ui.common.KeepScreenOn()
    val context = LocalContext.current
    val st by viewModel.state.collectAsStateWithLifecycle()
    var currentId by remember { mutableStateOf(channelId) }
    val channel = st.channels.firstOrNull { it.id == currentId }
    // OwnTV 3 (lote v1.54.0): a fonte do canal carrega os AJUSTES POR FONTE
    // (User-Agent/Referer/Desistir após/correção do catch-up).
    val source = st.sources.firstOrNull { it.id == channel?.sourceId }
    // O listener do player é criado uma vez: lê o canal por aqui, sempre atual.
    val latestChannelState = rememberUpdatedState(channel)
    val latestSourceState = rememberUpdatedState(source)
    // A lista lateral segue o mesmo grupo do canal aberto (favoritos entram juntos).
    val siblings = remember(st.channels, channel?.group) { st.channels.filter { it.group == channel?.group }.ifEmpty { st.channels } }
    var overlay by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    // v1.45.0 (item 3): guia EPG do canal sob o preview.
    var showEpg by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // OwnTV 4 (lote v1.54.0): a fonte já deu o 1º quadro nesta tentativa?
    var tuneReady by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var retries by remember { mutableIntStateOf(0) }
    // Lote v1.47.2 item 4: alternativa de stream do addon em uso (0 = URL principal;
    // 1… = índice em LiveChannel.altUrls já tentado pelo retry).
    var altTried by remember { mutableIntStateOf(0) }
    // Lote 8 (v1.18.0): canal reserva em uso (1 tentativa), detalhe do erro
    // real do player, seletor de faixa de áudio e a quem a faixa lembrada
    // já foi aplicada nesta sessão.
    var backupId by remember { mutableStateOf<String?>(null) }
    var failDetail by remember { mutableStateOf<String?>(null) }
    var showAudioPicker by remember { mutableStateOf(false) }
    // Lote 16 item 8: painel de cor no ao vivo (botão "Cor" nos controles).
    var showColorPanel by remember { mutableStateOf(false) }
    var audioAppliedFor by remember { mutableStateOf<String?>(null) }
    // Lote 12 — Frente 2: gravar o programa atual (ou o de catch-up).
    var showRecordDialog by remember { mutableStateOf(false) }
    // Frente 3 (item 3.1, v1.52.0): gravação manual SEM programa no guia —
    // duração escolhida (title, start, stop calculados na escolha) e o
    // MESMO diálogo/serviço do fluxo com programa (nada duplicado).
    var showManualDuration by remember { mutableStateOf(false) }
    var manualRec by remember { mutableStateOf<Triple<String, Long, Long>?>(null) }
    val recordStore = remember { RecordingStore(context) }
    val recordPrefs = remember { PlatformPrefs(context) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    // Catch-up: programa passado vira uma sessão com início/fim; sem URL de catch-up,
    // cai para o ao vivo e avisa. "Voltar ao vivo" desliga o modo na sessão.
    val isCatchup = catchupStart > 0L
    val catchupDurationMs = if (isCatchup) (catchupStop - catchupStart) * 1000L else 0L
    var showCatchupUnavailable by remember { mutableStateOf(false) }
    var forceLive by remember { mutableStateOf(false) }
    val inCatchup = isCatchup && !forceLive

    // OwnTV 9 (lote v1.54.0): TIMESIFT LOCAL — canais SEM catch-up do provedor
    // são salvos neste aparelho enquanto o usuário assiste, e os botões
    // "−1 min"/"−5 min" tocam os pedaços gravados (ver LiveTimeshift).
    // Desligado por padrão (pref 0): enquanto grava, o stream é baixado 2×.
    val tsMin by recordPrefs.liveTimeshiftMinFlow.collectAsStateWithLifecycle()
    val semCatchup = (channel?.catchupDays ?: 0) == 0
    var tsChunks by remember { mutableStateOf<List<TimeshiftRing.Chunk>>(emptyList()) }
    var tsMode by remember { mutableStateOf(false) }
    var tsAtrasoMin by remember { mutableIntStateOf(0) }
    // Teto de bytes do anel: ~45 MB por minuto de canal (≈6 Mbps médio).
    // Recriado quando a pref muda — o anel novo começa vazio.
    val tsRing = remember(tsMin) { TimeshiftRing(if (tsMin > 0) tsMin * 45L * 1_000_000L else 1_000_000L) }
    val tsRecorder = remember(tsMin) {
        LiveTimeshiftRecorder(
            com.aotv.app.data.remote.AppDns.mediaClient,
            File(context.filesDir, "live_timeshift"),
            tsRing,
        )
    }
    // Ciclo de vida do gravador: liga com o canal (sem catch-up, pref ligada,
    // stream http) e desliga/apaga ao sair ou trocar de canal — o dispose
    // limpa o anel e apaga a pasta, então a troca de canal recomeça do zero.
    LaunchedEffect(channel?.id, tsMin, inCatchup) {
        val c = channel ?: return@LaunchedEffect
        if (inCatchup || tsMin <= 0 || c.catchupDays != 0 || !c.url.startsWith("http")) {
            tsRecorder.stop()
            return@LaunchedEffect
        }
        try {
            // Mesmos headers do play(): UA/Referer da FONTE entram quando o
            // canal não trouxe os próprios (fonte que exige UA próprio daria
            // 403 no gravador e nenhum pedaço entraria no anel).
            val srcTs = latestSourceState.value
            val tsHeaders = com.aotv.app.data.live.LiveSourceTuning.headersFor(
                c.headers, srcTs?.userAgent ?: "", srcTs?.referer ?: "",
            )
            tsRecorder.start(c.url, tsHeaders)
            while (true) {
                tsChunks = tsRecorder.ring.chunks
                delay(2_000)
            }
        } finally {
            tsRecorder.dispose()
            tsChunks = emptyList()
        }
    }
    var positionMs by remember { mutableLongStateOf(0L) }
    // Lote 16 (v1.26.0): filtro de cor na TV ao vivo — o MESMO
    // ColorFilterState/buildColorEffects do player de filmes, com as
    // MESMAS prefs por perfil (pref_player_color_*, via rawPref) e o
    // MESMO debounce (ColorFilterDebouncer). O painel abre pelo botão
    // "Cor" nos controles (abaixo) e salva nas mesmas prefs do perfil.
    var liveColorState by remember {
        mutableStateOf(
            ColorFilterState(
                brightness = (recordPrefs.rawPref("pref_player_color_brightness") as? Float) ?: 0f,
                contrast = (recordPrefs.rawPref("pref_player_color_contrast") as? Float) ?: 1f,
                saturation = (recordPrefs.rawPref("pref_player_color_saturation") as? Float) ?: 1f,
                hueDegrees = (recordPrefs.rawPref("pref_player_color_hue") as? Float) ?: 0f,
                preset = (recordPrefs.rawPref("pref_player_color_preset") as? String) ?: ColorPreset.PADRAO.id,
                daltonism = DaltonismMode.fromId((recordPrefs.rawPref("pref_player_color_daltonism") as? String) ?: "off"),
            )
        )
    }
    var prevLiveColorState by remember { mutableStateOf(liveColorState) }

    val activity = context as? android.app.Activity
    // Lote v1.47.2 item 3: a live tem LoadControl próprio. A TV ao vivo
    // depende de vazão contínua e o padrão do ExoPlayer esvazia em segundos
    // quando a rede oscila (imagem congela sem spinner e o áudio para —
    // o teste da v1.47.1). Buffer maior p/ live (30–60 s) e rebuffer mais
    // tolerante; a pref `pref_player_buffer` continua NÃO valendo aqui
    // (Lote 5 item 1, v1.14.0) — o ajuste dela segue só p/ filmes e episódios.
    val player = remember {
        ExoPlayer.Builder(context)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 30_000,
                        /* maxBufferMs = */ 60_000,
                        /* bufferForPlaybackMs = */ 4_000,
                        /* bufferForPlaybackAfterRebufferMs = */ 8_000,
                    )
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .build().apply { playWhenReady = true }
    }
    // Duração do programa p/ o slider de catch-up (o player ainda não sabe: usa o programa).
    val durationMs = player.duration.takeIf { it > 0 } ?: catchupDurationMs
    // Posição do slider de catch-up, atualizada 1x por segundo.
    LaunchedEffect(inCatchup) {
        while (inCatchup) {
            positionMs = player.currentPosition
            delay(1_000)
        }
    }
    // Ao entrar, trava em paisagem; ao sair, solta o player e volta a tela para o automático.
    DisposableEffect(Unit) {
        activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            player.release()
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }
    /**
     * Aplica a faixa de áudio lembrada deste canal (Lote 8, v1.18.0): procura,
     * entre as faixas de áudio do stream, a que tem o idioma (ou rótulo)
     * guardado e trava a seleção nela via trackSelectionParameters. Sem faixa
     * igual, deixa o padrão do ExoPlayer. [tracks] vem do listener quando há;
     * sem ele, lê do player.
     */
    fun applyAudioTrack(lang: String, tracks: Tracks? = null) {
        val current = tracks ?: player.currentTracks
        var foundGroup: Tracks.Group? = null
        var foundTrack = -1
        for (gi in 0 until current.groups.size) {
            val g = current.groups[gi]
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (ti in 0 until g.length) {
                val f = g.getTrackFormat(ti)
                val key = f.language?.takeIf { it.isNotBlank() } ?: f.label.orEmpty()
                if (key.isNotBlank() && key.equals(lang, ignoreCase = true)) {
                    foundGroup = g
                    foundTrack = ti
                    break
                }
            }
            if (foundGroup != null) break
        }
        val group = foundGroup ?: return
        if (foundTrack < 0) return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, foundTrack))
            .build()
    }

    /** Aplica a faixa lembrada do canal atual, uma vez por canal (ver [applyAudioTrack]). */
    fun applySavedAudioIfNeeded(tracks: Tracks? = null) {
        val c = latestChannelState.value ?: return
        if (audioAppliedFor == c.id) return
        val saved = viewModel.savedAudio(c.id)
        if (saved == null) {
            audioAppliedFor = c.id
            return
        }
        val current = tracks ?: player.currentTracks
        if (current.groups.isEmpty()) return
        applyAudioTrack(saved, current)
        audioAppliedFor = c.id
    }

    /** Faixas de áudio do stream atual, p/ o seletor (chave → rótulo). */
    fun audioTrackKeys(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val current = player.currentTracks
        for (gi in 0 until current.groups.size) {
            val g = current.groups[gi]
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (ti in 0 until g.length) {
                val f = g.getTrackFormat(ti)
                val key = f.language?.takeIf { it.isNotBlank() } ?: f.label.orEmpty()
                val label = f.label?.takeIf { it.isNotBlank() }
                    ?: f.language?.takeIf { it.isNotBlank() }
                    ?: "Faixa ${out.size + 1}"
                out += (key.ifBlank { label }) to label
            }
        }
        return out
    }

    /** (Re)aplica o filtro de cor no player ao vivo, sem reiniciar o vídeo. */
    fun applyLiveColorEffects() {
        runCatching { player.setVideoEffects(buildColorEffects(liveColorState)) }
    }

    /** Salva o estado do filtro nas prefs do perfil (as mesmas do player de filmes). */
    fun saveLiveColorState(ns: ColorFilterState) {
        recordPrefs.writeRawPref("pref_player_color_brightness", ns.brightness)
        recordPrefs.writeRawPref("pref_player_color_contrast", ns.contrast)
        recordPrefs.writeRawPref("pref_player_color_saturation", ns.saturation)
        recordPrefs.writeRawPref("pref_player_color_hue", ns.hueDegrees)
        recordPrefs.writeRawPref("pref_player_color_preset", ns.preset)
        recordPrefs.writeRawPref("pref_player_color_daltonism", ns.daltonism.id)
    }

    /** Novo estado vindo do painel: salva; a aplicação vai pelo LaunchedEffect com debounce. */
    fun applyLiveColorState(ns: ColorFilterState) {
        liveColorState = ns
        saveLiveColorState(ns)
    }

    val liveColorScope = rememberCoroutineScope()
    val liveColorDebouncer = remember {
        ColorFilterDebouncer(liveColorScope) { applyLiveColorEffects() }
    }

    /** Ao soltar o slider do painel: aplica o filtro na hora (cancela o debounce pendente). */
    fun onLiveColorSliderFinished() {
        liveColorDebouncer.applyNow()
    }

    // Slider mexeu: espera ~200 ms sem mudança p/ aplicar (mesmo fix do
    // player de filmes — Lote 16 item 8); preset/daltonismo aplicam na hora.
    LaunchedEffect(liveColorState) {
        liveColorDebouncer.onStateChanged(liveColorState, prevLiveColorState)
        prevLiveColorState = liveColorState
    }

    // Lido dentro do listener (criado 1x): ENDED só é erro na live, não no catch-up.
    val latestInCatchup by rememberUpdatedState(inCatchup)
    // OwnTV 9 (lote v1.54.0): lido no listener — ENDED em MODO TIMESHIFT é
    // o fim do buffer gravado (ConcatenatingMediaSource fixa), não morte da
    // fonte: volta ao vivo em vez de disparar o failover. A ação é o
    // `play()` do canal — declarado MAIS ABAIXO, então chega por aqui por
    // este holder (preenchido logo depois da declaração do play()).
    val latestTsMode by rememberUpdatedState(tsMode)
    var voltarAoVivoAcao: (() -> Unit)? by remember { mutableStateOf(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { failed = false; retries = 0; tuneReady = true; applySavedAudioIfNeeded() }
                // Lote v1.47.2 item 3: ENDED na live não é fim de verdade — a
                // fonte cortou a vazão e o buffer esvaziou (o teste mostrou a
                // imagem voltando sozinha em ~1 min). Trata como erro p/ entrar
                // na retomada em vez de preto sem explicação. No catch-up,
                // ENDED é o fim real do programa.
                if (state == Player.STATE_ENDED && latestTsMode) {
                    // OwnTV 9 (lote v1.54.0): os pedaços gravados acabaram — volta
                    // ao vivo em vez de falhar (o failover trocaria de fonte/canal
                    // por um "erro" que é só o fim do buffer do timeshift).
                    voltarAoVivoAcao?.invoke()
                } else if (state == Player.STATE_ENDED && !latestInCatchup) {
                    failed = true
                    failDetail = "A transmissão terminou na fonte (queda de vazão do stream ao vivo)"
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                failDetail = error.message?.takeIf { it.isNotBlank() }
            }
            override fun onTracksChanged(tracks: Tracks) { applySavedAudioIfNeeded(tracks) }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }

    // OwnTV 4 (lote v1.54.0): "Desistir após, POR FONTE" — se o 1º quadro
    // não chegar no prazo configurado na fonte, falha com motivo claro
    // (o retry tenta o stream alternativo/canal reserva). 0 = usa o
    // padrão do app (sem prazo próprio). A chave reinicia o relógio a
    // cada tentativa (troca de canal, alternativa ou reserva).
    LaunchedEffect(currentId, altTried, backupId) {
        val src = latestSourceState.value
        val prazo = com.aotv.app.data.live.LiveSourceTuning.tuneTimeoutMs(src?.tuneTimeoutSecs ?: 0)
        if (prazo != null) {
            delay(prazo)
            if (!tuneReady && !failed && !latestInCatchup) {
                failed = true
                failDetail = "Desistiu após ${src?.tuneTimeoutSecs ?: 0}s: a fonte não deu o primeiro quadro no prazo (ajuste \"Desistir após\" desta fonte)"
            }
        }
    }

    fun play(c: LiveChannel) {
        failed = false
        // OwnTV 9 (lote v1.54.0): qualquer reprodução nova volta ao AO VIVO (sai do timeshift).
        tsMode = false
        tuneReady = false
        failDetail = null
        buffering = true
        audioAppliedFor = null
        // Lote v1.47.2 item 4: depois de falhar, o retry avança altTried e toca
        // o próximo stream que o addon trouxe, com os cabeçalhos dele (os da
        // lista + proxyHeaders do addon).
        val liveUrl = if (altTried in 1..c.altUrls.size) c.altUrls[altTried - 1] else c.url
        var liveHeaders = if (altTried in 1..c.altUrls.size) c.altHeaders.getOrNull(altTried - 1) ?: c.headers else c.headers
        // OwnTV 3 (lote v1.54.0): UA/Referer da FONTE entram só quando o canal
        // não trouxe os próprios — o header da lista sempre vence.
        val src = st.sources.firstOrNull { it.id == c.sourceId }
        liveHeaders = com.aotv.app.data.live.LiveSourceTuning.headersFor(
            liveHeaders, src?.userAgent ?: "", src?.referer ?: "",
        )
        // Catch-up: resolve a URL da gravação; sem ela, toca o ao vivo e avisa.
        // OwnTV 3: correção do relógio por fonte — início e fim deslocam juntos.
        val targetUrl = if (inCatchup) {
            val (cs, ce) = com.aotv.app.data.live.LiveSourceTuning.catchupShifted(
                catchupStart, catchupStop, src?.catchupOffsetMin ?: 0,
            )
            val resolved = viewModel.getCatchupUrl(c, cs, ce)
            if (resolved == null) {
                showCatchupUnavailable = true
                liveUrl
            } else resolved
        } else liveUrl
        // Medição de streaming em dados móveis (Lote 18 item 7, v1.28.0):
        // mesmo medidor do player de filmes (ver StreamingDataMeter).
        val http = com.aotv.app.data.local.StreamingDataMeter(context.applicationContext)
            .meteredFactory(
                OkHttpDataSource.Factory(com.aotv.app.data.remote.AppDns.mediaClient)
                    .setDefaultRequestProperties(liveHeaders)
                    .setUserAgent(liveHeaders["User-Agent"] ?: "Mozilla/5.0 (Linux; Android) AOTV"),
            )
        val item = MediaItem.Builder().setUri(targetUrl).apply {
            val path = targetUrl.substringBefore('?').lowercase()
            if (path.endsWith(".m3u8") || path.endsWith(".m3u")) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        // Lote 16 (v1.26.0): filtro de cor no ao vivo — 1x antes do
        // prepare, como no player de filmes (setVideoEffects aceito:
        // o player ao vivo é um ExoPlayer comum).
        player.setVideoEffects(buildColorEffects(liveColorState))
        player.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(item))
        player.prepare()
        // Lote 8 (v1.18.0): registra no Continuar assistindo (o mesmo
        // histórico dos filmes e séries), com o programa atual — respeita a
        // pref e o modo privado (nada é gravado no privado).
        val (currentProgram, _) = viewModel.nowNext(c.id, System.currentTimeMillis())
        viewModel.recordLiveContinue(c, currentProgram)
        viewModel.watched(c.id)
    }

    // OwnTV 9 (lote v1.54.0): a ação de "voltar ao vivo" do listener — o
    // play() zera tsMode, então voltar é reproduzir o canal de novo.
    voltarAoVivoAcao = { channel?.let { play(it) } }

    // OwnTV 9 (lote v1.54.0): voltar N minutos no timeshift — monta a
    // sequência de pedaços LOCAIS a partir do instante alvo (TsExtractor
    // pela extensão .ts, mesmo pressuposto do RecordingService: segmentos
    // com o mesmo codec, sem remux) e toca a partir dali.
    fun voltarTimeshift(mins: Int) {
        if (!tsRecorder.running || tsMin <= 0) return
        val alvo = System.currentTimeMillis() - mins * 60_000L
        val idx = tsRecorder.ring.indexFor(alvo)
        if (idx < 0) return
        // Anel VIVO (não o snapshot `tsChunks`, que fica até 2 s defasado —
        // um aparo nesse intervalo incluiria um arquivo já apagado do disco).
        val pedacos = tsRecorder.ring.chunks.drop(idx)
        if (pedacos.isEmpty()) return
        val fontes = pedacos.map { ch ->
            ProgressiveMediaSource.Factory(FileDataSource.Factory()).createMediaSource(
                MediaItem.Builder().setUri(Uri.fromFile(ch.file)).setMimeType("video/mp2t").build(),
            )
        }
        player.setMediaSource(ConcatenatingMediaSource(*fontes.toTypedArray()))
        player.prepare()
        player.playWhenReady = true
        tsMode = true
        tsAtrasoMin = ((System.currentTimeMillis() - pedacos.first().startMs) / 60_000L).toInt().coerceAtLeast(1)
    }

    // ── Lote 12 — Frente 2: gravar o programa atual ─────────────────────
    // Ao vivo: o programa do guia agora. Em catch-up: o programa da janela
    // de catch-up (o título e os horários vêm da janela, não do "agora").
    // Sem programa no guia, não há o que gravar — o botão avisa, sem inventar.
    val recordProgram = channel?.let { c ->
        if (inCatchup) viewModel.nowNext(c.id, catchupStart * 1000L).first
        else viewModel.nowNext(c.id, now).first
    }
    val recordStartMs = if (inCatchup) catchupStart * 1000L else recordProgram?.start ?: 0L
    val recordStopMs = if (inCatchup) catchupStop * 1000L else recordProgram?.stop ?: 0L
    val recordTitle = recordProgram?.title?.takeIf { it.isNotBlank() }

    fun onRecordClick() {
        val c = channel ?: return
        if (recordTitle == null || recordStartMs <= 0L || recordStopMs <= recordStartMs) {
            // Frente 3 (item 3.1, v1.52.0): SEM programa no guia, o botão abre
            // a gravação MANUAL em vez do toast — o usuário escolhe a duração
            // (30 min/1 h/2 h/3 h) e o serviço existente grava o canal e para
            // sozinho. Em catch-up continua o aviso (a gravação de catch-up
            // precisa da janela do programa).
            if (inCatchup) {
                Toast.makeText(context, "Sem programa no guia para gravar agora", Toast.LENGTH_LONG).show()
                return
            }
            // As mesmas salvaguardas do fluxo com programa (uma gravação por
            // vez + espaço livre).
            if (recordStore.list().any { it.status == ScheduledRecording.STATUS_RECORDING }) {
                Toast.makeText(context, "Já há uma gravação em andamento", Toast.LENGTH_LONG).show()
                return
            }
            val freeMb = runCatching {
                android.os.StatFs(context.filesDir.path).availableBytes / (1024L * 1024L)
            }.getOrDefault(0L)
            val limitMb = recordPrefs.recordLowSpaceMb
            if (limitMb > 0 && freeMb < limitMb) {
                Toast.makeText(
                    context,
                    "Espaço livre abaixo de $limitMb MB ($freeMb MB livres) — libere espaço antes de gravar",
                    Toast.LENGTH_LONG,
                ).show()
                return
            }
            showManualDuration = true
            return
        }
        // Uma gravação por vez (padrão do Lote 8): o serviço recusa a 2ª.
        if (recordStore.list().any { it.status == ScheduledRecording.STATUS_RECORDING }) {
            Toast.makeText(context, "Já há uma gravação em andamento", Toast.LENGTH_LONG).show()
            return
        }
        // Aviso de espaço (padrão do Lote 8): o serviço pára abaixo do limite.
        val freeMb = runCatching {
            android.os.StatFs(context.filesDir.path).availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)
        val limitMb = recordPrefs.recordLowSpaceMb
        if (limitMb > 0 && freeMb < limitMb) {
            Toast.makeText(
                context,
                "Espaço livre abaixo de $limitMb MB ($freeMb MB livres) — libere espaço antes de gravar",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        showRecordDialog = true
    }

    // Lote 13 — Frente 1: placar fixado na tela cheia (item 19) — o placar
    // do jogo (só quando o texto do EPG traz um) fica visível mesmo com os
    // controles escondidos; sem placar no texto, sem chip na tela.
    val pinned = channel?.let { viewModel.pinnedScore(it.id, now) }

    LaunchedEffect(channel?.id) { altTried = 0; channel?.let { play(it) } }
    // Canal caiu. Tenta de novo duas vezes; depois, com o canal reserva
    // ligado, tenta UMA vez outro canal com o mesmo nome de outra fonte
    // (Lote 8, v1.18.0); se ele também falhar, mostra o erro real.
    LaunchedEffect(failed) {
        if (!failed || channel == null) return@LaunchedEffect
        // Lote v1.47.2 item 4: antes de repetir a mesma URL, tenta o próximo
        // stream que o addon trouxe (o 1º acabou de dar erro).
        if (altTried < channel.altUrls.size) {
            delay(1_000); altTried++; play(channel)
        } else if (retries < 2) {
            delay(2_500); retries++; play(channel)
        } else if (backupId == null && viewModel.backupEnabled) {
            val backup = viewModel.backupChannel(channel)
            if (backup != null) {
                backupId = backup.id
                retries = 0
                currentId = backup.id
            }
        }
    }
    // Lote v1.47.2 item 3: watchdog de trava. O congelamento silencioso
    // (state READY, posição parada, sem spinner) não dispara nem buffering
    // nem onPlayerError — só volta sozinho quando a fonte recupera a vazão.
    // ~12 s sem avanço de posição re-prepara o player na borda ao vivo
    // (voltar já era o que acontecia; agora é imediato). No catch-up não
    // vale: posição parada e ENDED são legítimos lá.
    var watchdogPos by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var watchdogStuck by remember { mutableIntStateOf(0) }
    LaunchedEffect(player, inCatchup) {
        if (inCatchup) return@LaunchedEffect
        while (true) {
            delay(4_000)
            if (failed || player.playbackState == Player.STATE_BUFFERING) continue
            val pos = player.currentPosition
            if (pos == watchdogPos) {
                watchdogStuck++
                if (watchdogStuck >= 3) {
                    buffering = true
                    player.seekToDefaultPosition()
                    player.prepare()
                    watchdogStuck = 0
                    watchdogPos = Long.MIN_VALUE
                }
            } else {
                watchdogStuck = 0
                watchdogPos = pos
            }
        }
    }
    // Frente 4 pós-teste (item 2.2): na TV o foco entra no overlay ao abrir e
    // enquanto o usuário navega pelos botões o overlay NÃO some sozinho — o
    // auto-hide só corre com o foco fora ([overlayNav] falso).
    val isTv = com.aotv.app.ui.common.LocalIsTv.current
    var overlayNav by remember { mutableStateOf(false) }
    val overlayFirstControl = remember { FocusRequester() }
    // EPG aberto também pausa (o usuário navega nos programas; fechar é pelo
    // botão Guia ou ao escolher um programa — antes ele sumia em 5 s no meio).
    LaunchedEffect(overlay, panel, overlayNav, showEpg) { if (overlay && !panel && !overlayNav && !showEpg) { delay(5_000); overlay = false } }
    LaunchedEffect(overlay, panel, showEpg, showColorPanel, showAudioPicker) {
        if (overlay && isTv && !panel && !showEpg && !showColorPanel && !showAudioPicker) {
            withFrameNanos { }
            delay(120)
            runCatching { overlayFirstControl.requestFocus() }
        }
    }

    fun step(delta: Int) {
        if (siblings.isEmpty()) return
        val i = siblings.indexOfFirst { it.id == currentId }
        backupId = null
        currentId = siblings[((if (i < 0) 0 else i) + delta + siblings.size) % siblings.size].id
        overlay = true
    }

    // Erro real só quando não há mais o que tentar: com reserva disponível,
    // a troca acontece sozinha e a tela não pisca o erro no meio.
    val backupAvailable = channel != null && backupId == null && viewModel.backupEnabled &&
        viewModel.backupChannel(channel) != null
    val showError = failed && retries >= 2 && !backupAvailable
    // Lote 12 (v1.22.0): swipe vertical troca de canal (p/ cima = próximo,
    // p/ baixo = anterior). O `step` fecha sobre `siblings`, que muda com o
    // grupo — o rememberUpdatedState lê sempre a versão atual.
    val latestStep = rememberUpdatedState({ d: Int -> step(d) })

    // ── OwnTV item 26 (lote v1.54.0): o que cada tecla faz NO PLAYER AO VIVO ──
    // Prefs por perfil (D-pad Cima/Baixo, OK curto, OK longo, inversão CH+/CH−
    // e Cima/Baixo) + SINTONIA POR NÚMERO (digitar + OK sintoniza, Voltar
    // cancela). Os atalhos atribuííveis chegam pela MainActivity (barramento
    // RemoteShortcutBus — coletado abaixo); o que é tecla FIXA do player
    // (dígitos, D-pad, OK) é decidido aqui pela pref, não por atalho.
    val dpadMode by recordPrefs.liveDpadUpDownFlow.collectAsStateWithLifecycle()
    val okShortMode by recordPrefs.liveOkShortFlow.collectAsStateWithLifecycle()
    val okLongMode by recordPrefs.liveOkLongFlow.collectAsStateWithLifecycle()
    val chSwap by recordPrefs.liveChPagingSwapFlow.collectAsStateWithLifecycle()
    // Sintonia por número: dígitos acumulam; OK sintoniza; Voltar cancela.
    var channelEntry by remember { mutableStateOf("") }
    var channelEntryError by remember { mutableStateOf("") }
    // OK curto/longo: DOWN arma (quando o longo está configurado), a repetição
    // do sistema dispara o longo e o UP dispara o curto.
    var okArmed by remember { mutableStateOf(false) }
    var okLongDone by remember { mutableStateOf(false) }
    // O root precisa do foco p/ receber teclas com o overlay fechado (com o
    // overlay aberto, o foco está nos botões — e a tecla chega igual pelo
    // onPreviewKeyEvent, que é de túnel).
    val playerFocus = remember { FocusRequester() }
    LaunchedEffect(overlay, panel, showEpg, showColorPanel, showAudioPicker, showRecordDialog, showManualDuration) {
        if (!overlay && !panel && !showEpg && !showColorPanel && !showAudioPicker && !showRecordDialog && !showManualDuration) {
            withFrameNanos { }
            runCatching { playerFocus.requestFocus() }
        }
    }
    // Número digitado some sozinho (3 s sem teclar = desistiu).
    LaunchedEffect(channelEntry) {
        if (channelEntry.isNotEmpty()) { delay(3_000); if (channelEntry.isNotEmpty()) channelEntry = "" }
    }
    // Ações dos atalhos atribuííveis que só fazem sentido aqui (a MainActivity
    // despacha; as globais são da navegação e não chegam a fazer nada neste
    // when de propósito).
    LaunchedEffect(Unit) {
        com.aotv.app.data.local.RemoteShortcutBus.events.collect { a ->
            when (a) {
                com.aotv.app.data.local.RemoteShortcutAction.CHANNEL_LIST -> { panel = true; overlay = true }
                com.aotv.app.data.local.RemoteShortcutAction.SHOW_CONTROLS -> overlay = true
                com.aotv.app.data.local.RemoteShortcutAction.PROGRAMME_INFO -> { overlay = true; showEpg = true }
                com.aotv.app.data.local.RemoteShortcutAction.GUIDE -> channel?.let { onOpenGuide(it.id) }
                com.aotv.app.data.local.RemoteShortcutAction.ZAP_UP -> step(1)
                com.aotv.app.data.local.RemoteShortcutAction.ZAP_DOWN -> step(-1)
                else -> {}
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(playerFocus).focusable()
            .onPreviewKeyEvent { ev ->
                val kc = ev.nativeKeyEvent.keyCode
                val isDown = ev.nativeKeyEvent.action == KeyEvent.ACTION_DOWN
                val isUp = ev.nativeKeyEvent.action == KeyEvent.ACTION_UP
                if (!isDown && !isUp) return@onPreviewKeyEvent false
                // ── Sintonia por número: vale sempre (dígitos não conflitam
                // com nada focado; com overlay aberto também funciona). ──
                val digit = com.aotv.app.data.local.RemoteShortcuts.digitOf(kc)
                if (digit != null && isDown) {
                    if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    if (channelEntry.length < 4) channelEntry += digit
                    channelEntryError = ""
                    return@onPreviewKeyEvent true
                }
                if (channelEntry.isNotEmpty()) {
                    if (isDown && (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER)) {
                        if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        val n = channelEntry.toIntOrNull() ?: 0
                        val alvo = st.channels.firstOrNull { it.number == n }
                        channelEntry = ""
                        if (alvo != null) {
                            if (alvo.id != currentId) { backupId = null; currentId = alvo.id; overlay = true }
                        } else {
                            channelEntryError = "Sem canal $n"
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (isDown && (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE)) {
                        channelEntry = ""; channelEntryError = ""
                        return@onPreviewKeyEvent true // cancela a digitação; não sai do player
                    }
                }
                // Com overlay/painel aberto, as teclas abaixo são da navegação
                // de foco — o player não as rouba (a captura consumiu o que era
                // dela lá em cima).
                val bloqueado = overlay || panel || showEpg || showColorPanel || showAudioPicker || showRecordDialog || showManualDuration
                if (bloqueado) return@onPreviewKeyEvent false
                // ── CH+/CH− (e Próximo/Anterior de controle que só manda
                // tecla de mídia) — com a inversão da pref. CH+ = próximo.
                // Sem repetição: segurar zapa 1 vez (não em cascata). ──
                if (isDown && (kc == KeyEvent.KEYCODE_CHANNEL_UP || kc == KeyEvent.KEYCODE_CHANNEL_DOWN ||
                        kc == KeyEvent.KEYCODE_MEDIA_NEXT || kc == KeyEvent.KEYCODE_MEDIA_PREVIOUS)) {
                    if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    var dir = if (kc == KeyEvent.KEYCODE_CHANNEL_UP || kc == KeyEvent.KEYCODE_MEDIA_NEXT) 1 else -1
                    if (chSwap) dir = -dir
                    step(dir)
                    return@onPreviewKeyEvent true
                }
                // ── D-pad Cima/Baixo: zapa (padrão), abre controles +
                // histórico do canal, ou não faz nada — pela pref. Cima é o
                // canal ANTERIOR (a seta de cima do overlay já é "Canal
                // anterior") e a inversão da pref vale aqui também. ──
                if (isDown && (kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_DPAD_DOWN)) {
                    when (dpadMode) {
                        0 -> {
                            if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                            var dir = if (kc == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                            if (chSwap) dir = -dir
                            step(dir)
                        }
                        1 -> if (ev.nativeKeyEvent.repeatCount == 0) { overlay = true; showEpg = true }
                    }
                    return@onPreviewKeyEvent true // desligado (2) também consome: nada de foco fugir
                }
                // ── OK curto/longo (só com o overlay fechado; com o overlay
                // aberto o OK é do foco). Longo configurado: DOWN arma, a
                // repetição dispara o longo e o UP dispara o curto; longo
                // desligado: o curto sai no próprio DOWN, como antes. ──
                if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER) {
                    if (isDown) {
                        if (ev.nativeKeyEvent.repeatCount == 0) {
                            if (okLongMode == 0) {
                                okArmed = false; okLongDone = false
                                when (okShortMode) {
                                    0 -> { panel = true; overlay = true }
                                    1 -> channel?.let { onOpenGuide(it.id) }
                                    else -> overlay = true
                                }
                            } else {
                                okArmed = true; okLongDone = false
                            }
                        } else if (okArmed && !okLongDone) {
                            okLongDone = true; okArmed = false
                            when (okLongMode) {
                                1 -> { panel = true; overlay = true }
                                2 -> channel?.let { onOpenGuide(it.id) }
                                3 -> { overlay = true; showEpg = true }
                            }
                        }
                    } else {
                        val era = okArmed
                        okArmed = false
                        if (era && okLongMode != 0) {
                            when (okShortMode) {
                                0 -> { panel = true; overlay = true }
                                1 -> channel?.let { onOpenGuide(it.id) }
                                else -> overlay = true
                            }
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                false
            }
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { _, amount -> total += amount },
                    onDragEnd = {
                        if (total < -120f) latestStep.value(1)
                        else if (total > 120f) latestStep.value(-1)
                    },
                )
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { overlay = !overlay; if (!overlay) panel = false },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering && !failed) CircularProgressIndicator(color = Accent, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(44.dp))

        // Lote 13 (v1.23.0, item 19): placar fixado — fica na tela mesmo
        // com os controles escondidos (fora do AnimatedVisibility do
        // overlay). Só aparece quando o EPG traz o placar (ver
        // LivePlayerViewModel.pinnedScore); sem placar, sem chip.
        if (pinned != null) {
            Column(
                Modifier.align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = 72.dp)
                    .clip(RoundedCornerShape(999.dp)).background(Color(0xCC000000))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(pinned.first, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Placar: ${pinned.second}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
        }

        // OwnTV item 26 (lote v1.54.0): SINTONIA POR NÚMERO — os dígitos do
        // controle acumulam no canto; OK sintoniza o canal com esse número,
        // Voltar cancela (a digitação é cancelada antes do Voltar sair do
        // player — ver onPreviewKeyEvent acima).
        if (channelEntry.isNotEmpty() || channelEntryError.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = 72.dp, end = 16.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xCC000000))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (channelEntry.isNotEmpty()) channelEntry else channelEntryError,
                    color = if (channelEntryError.isNotEmpty()) Color(0xFFFF6B6B) else Color.White,
                    fontSize = 26.sp, fontWeight = FontWeight.ExtraBold,
                )
                Text("OK sintoniza · Voltar cancela", color = TextSecondary, fontSize = 11.sp)
            }
        }

        if (showError) Column(
            Modifier.align(Alignment.Center).padding(24.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xCC0B0F17)).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Canal fora do ar agora", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                failDetail ?: "Não foi possível tocar este canal. Tente de novo ou mude de canal.",
                color = TextSecondary, fontSize = 14.sp,
            )
            if (backupId != null) Text("O canal reserva de outra fonte também não tocou.", color = TextSecondary, fontSize = 14.sp)
            com.aotv.app.ui.common.AotvButton("Tentar de novo", { retries = 0; channel?.let { play(it) } }, icon = Icons.Default.Refresh, compact = true)
        }

        AnimatedVisibility(overlay, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                // Topo com o canal.
                Row(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Frente 4 pós-teste (item 2.2): o foco do D-pad entra aqui ao
                    // abrir o overlay (1º botão) e navega por TODOS os botões.
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp).focusRequester(overlayFirstControl).liveControlFocus { overlayNav = it }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White) }
                    if (!channel?.logo.isNullOrBlank()) AsyncImage(channel!!.logo, null, contentScale = ContentScale.Fit, modifier = Modifier.size(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text(channel?.name ?: "Canal", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!channel?.group.isNullOrBlank()) Text(LiveTvViewModel.groupLabel(channel!!), color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val fav = channel != null && channel.id in st.favorites
                    IconButton(onClick = { channel?.let { viewModel.toggleFavorite(it.id) } }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) {
                        Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, if (fav) "Tirar dos favoritos" else "Favoritar", tint = if (fav) Gold else Color.White)
                    }
                    IconButton(onClick = {
                        val cur = activity?.requestedOrientation
                        activity?.requestedOrientation =
                            if (cur == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        overlay = true
                    }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) {
                        Icon(Icons.Default.ScreenRotation, "Girar a tela", tint = Color.White)
                    }
                    IconButton(onClick = { panel = !panel; overlay = true }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) {
                        Icon(Icons.Default.List, "Lista de canais", tint = Color.White)
                    }
                    // Lote 12 (v1.22.0): guia a partir do player — voltar do
                    // guia retorna a este player (rota por cima na pilha).
                    IconButton(onClick = { channel?.let { onOpenGuide(it.id) } }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) {
                        Icon(Icons.Default.GridView, "Guia de programação", tint = Color.White)
                    }
                }
                // Base com agora e a seguir, e as setas de canal.
                Row(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000))))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val (n, nx) = channel?.let { viewModel.nowNext(it.id, now) } ?: (null to null)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (inCatchup) "CATCH-UP" else if (tsMode) "TIMESHIFT · atraso ~${tsAtrasoMin}min" else "AO VIVO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(AccentSecondary).padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                            Text(n?.title ?: "Sem guia para este canal", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (n != null) {
                            com.aotv.app.ui.common.ProgressBar(n.progress(now), Modifier.fillMaxWidth(0.7f), height = 3.dp)
                            Text("${hhmm(n.start)} até ${hhmm(n.stop)}", color = TextSecondary, fontSize = 12.sp)
                        }
                        nx?.let { Text("A seguir ${hhmm(it.start)} ${it.title}", color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (inCatchup) CatchupControls(
                            positionMs = positionMs,
                            durationMs = durationMs,
                            onSeek = { player.seekTo(it) },
                            onBackToLive = { forceLive = true; channel?.let { play(it) } },
                        )
                        // OwnTV 9 (lote v1.54.0): controles do timeshift local — só
                        // fora do catch-up, em canal sem catch-up, com a pref ligada
                        // e com pedaços já gravados (senão nem aparecem).
                        if (!inCatchup && semCatchup && tsMin > 0 && tsChunks.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (tsMode) {
                                    TextButton(onClick = { channel?.let { play(it) } }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                                        Text("Voltar ao vivo", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                TextButton(onClick = { voltarTimeshift(1) }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                                    Text("−1 min", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                TextButton(onClick = { voltarTimeshift(5) }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                                    Text("−5 min", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    IconButton(onClick = { step(-1) }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) { Icon(Icons.Default.KeyboardArrowUp, "Canal anterior", tint = Color.White) }
                    IconButton(onClick = { step(1) }, modifier = Modifier.size(48.dp).liveControlFocus { overlayNav = it }) { Icon(Icons.Default.KeyboardArrowDown, "Próximo canal", tint = Color.White) }
                    // Lote 8 (v1.18.0): faixa de áudio — a escolha fica guardada
                    // neste canal e volta sozinha na próxima vez.
                    TextButton(onClick = { showAudioPicker = true }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                        Text("Áudio", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    // Lote 16 item 8: filtro de cor no ao vivo (mesmo painel
                    // do player de filmes, mesmas prefs do perfil).
                    TextButton(onClick = { showColorPanel = true }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                        Text("Cor", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    // v1.45.0 (item 3): guia EPG do canal sob o preview —
                    // atual com progresso, próximos abaixo, passados acima.
                    TextButton(onClick = { showEpg = !showEpg; overlay = true }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                        Text("Guia", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    // Lote 12 — Frente 2: gravar o programa atual (em
                    // catch-up, grava o programa em catch-up). Só com o app
                    // aberto — o diálogo avisa (ver RecordProgramDialog).
                    TextButton(onClick = { onRecordClick() }, modifier = Modifier.liveControlFocus { overlayNav = it }) {
                        Text("Gravar", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                // v1.45.0 (item 3): guia EPG do canal sob o preview — o
                // painel fica acima da barra de baixo (só com o overlay).
                // Os programas vêm do estado (o repo já carrega o EPG); o
                // guia só pede atualização quando o programa atual termina.
                AnimatedVisibility(
                    showEpg, enter = fadeIn(), exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 110.dp),
                ) {
                    ChannelEpgGuide(
                        programs = st.epg[currentId] ?: emptyList(),
                        now = now,
                        onProgramClick = { showEpg = false },
                        onCurrentProgramEnded = { viewModel.refreshEpgIfStale() },
                        modifier = Modifier.fillMaxWidth(0.92f).heightIn(max = 320.dp),
                    )
                }
            }
        }

        AnimatedVisibility(panel, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterEnd)) {
            val listState = rememberLazyListState()
            LaunchedEffect(Unit) { siblings.indexOfFirst { it.id == currentId }.takeIf { it >= 0 }?.let { listState.scrollToItem(it) } }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxHeight().widthIn(max = 360.dp).fillMaxWidth(0.8f).background(Color(0xEE080B12))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)),
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(siblings, key = { _, c -> c.id }) { _, c ->
                    val active = c.id == currentId
                    val (n, _) = viewModel.nowNext(c.id, now)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (active) AccentSoft else Color.White.copy(alpha = .05f))
                            .clickable { backupId = null; currentId = c.id; panel = false }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(width = 48.dp, height = 34.dp), contentAlignment = Alignment.Center) {
                            if (c.logo.isNotBlank()) AsyncImage(c.logo, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            else Text(c.name.take(2).uppercase(), color = TextSecondary, fontWeight = FontWeight.ExtraBold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(c.name, color = if (active) Accent else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            n?.let { Text(it.title, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }

        // Catch-up sem URL: caiu para o ao vivo e avisa.
        // (catch-up indisponível: sem URL de gravação, toca o ao vivo.)
        if (showCatchupUnavailable) Snackbar(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp, start = 16.dp, end = 16.dp),
            action = { TextButton(onClick = { showCatchupUnavailable = false }) { Text("Ok", color = Color.White) } },
        ) { Text("Catch-up indisponível para este programa — tocando ao vivo") }

        // Seletor de faixa de áudio (Lote 8, v1.18.0): a escolha fica guardada
        // neste canal (ver LiveAudioPick) e volta sozinha na próxima vez.
        if (showAudioPicker) {
            val tracks = audioTrackKeys()
            val saved = channel?.let { viewModel.savedAudio(it.id) }
            AlertDialog(
                onDismissRequest = { showAudioPicker = false },
                containerColor = BackgroundCard,
                title = { Text("Faixa de áudio", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (tracks.isEmpty()) {
                            Text("Nenhuma faixa de áudio disponível neste canal.", color = TextSecondary, fontSize = 14.sp)
                        } else {
                            Text("A escolha fica guardada neste canal.", color = TextTertiary, fontSize = 13.sp)
                            tracks.forEach { (key, label) ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            channel?.let { c ->
                                                applyAudioTrack(key)
                                                viewModel.saveAudio(c.id, key)
                                            }
                                            showAudioPicker = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        label, color = if (saved == key) Accent else TextPrimary,
                                        fontSize = 15.sp, fontWeight = if (saved == key) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (saved == key) Text("Atual", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showAudioPicker = false }) { Text("Fechar", color = TextSecondary) } },
            )
        }

        // Filtro de cor (Lote 16 item 8): o mesmo painel do player de filmes,
        // com o mesmo estado/debounce; salva nas mesmas prefs do perfil.
        if (showColorPanel) {
            ColorFilterPanel(
                state = liveColorState,
                focusIdx = 0,
                onStateChange = ::applyLiveColorState,
                onSliderFinished = ::onLiveColorSliderFinished,
                onDismiss = { showColorPanel = false },
                television = com.aotv.app.ui.common.LocalIsTv.current,
            )
        }

        // Frente 3 (item 3.1, v1.52.0): escolha da duração da gravação MANUAL
        // (sem programa no guia). O título é canal + data/hora (nada
        // inventado), começa agora e para sozinho após a duração.
        if (showManualDuration && channel != null) {
            val c = channel
            AlertDialog(
                onDismissRequest = { showManualDuration = false },
                containerColor = com.aotv.app.ui.theme.BackgroundCard,
                title = { Text("Gravar ${c.name}", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Sem programa no guia para este canal agora. A gravação começa já e para sozinha depois da duração escolhida.",
                            color = TextSecondary, fontSize = 14.sp,
                        )
                        listOf(
                            "30 minutos" to 30L,
                            "1 hora" to 60L,
                            "2 horas" to 120L,
                            "3 horas" to 180L,
                        ).forEach { (label, minutes) ->
                            TextButton(
                                onClick = {
                                    val start = System.currentTimeMillis()
                                    val title = "${c.name} — gravação manual " +
                                        java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date(start))
                                    manualRec = Triple(title, start, start + minutes * 60_000L)
                                    showManualDuration = false
                                    showRecordDialog = true
                                },
                            ) {
                                Text(label, color = Accent, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            "Com o app fechado, a gravação só acontece com o app aberto — igual às outras gravações.",
                            color = TextSecondary, fontSize = 13.sp,
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showManualDuration = false }) { Text("Cancelar", color = TextSecondary) }
                },
            )
        }
        // Lote 12 — Frente 2: diálogo de gravar (reuso do Lote 8). Em
        // catch-up, grava pela URL de catch-up (o ao vivo não tem o programa
        // passado); ao vivo, pelo canal. A janela é início−2min/fim+5min
        // (prefs do perfil); o programa atual já está na janela, então o
        // serviço começa na hora. Só com o app aberto — o diálogo avisa.
        // Frente 3 (item 3.1, v1.52.0): com gravação manual escolhida, o MESMO
        // diálogo abre com título/datas da gravação manual.
        val effRecordTitle = manualRec?.first ?: recordTitle
        val effRecordStart = manualRec?.second ?: recordStartMs
        val effRecordStop = manualRec?.third ?: recordStopMs
        if (showRecordDialog && channel != null && effRecordTitle != null && effRecordStart > 0L && effRecordStop > effRecordStart) {
            val c = channel
            RecordProgramDialog(
                channelId = c.id,
                channelName = c.name,
                channelUrl = if (inCatchup) viewModel.getCatchupUrl(c, catchupStart, catchupStop) ?: c.url else c.url,
                channelHeaders = c.headers,
                programTitle = effRecordTitle,
                startMs = effRecordStart,
                stopMs = effRecordStop,
                onDismiss = { showRecordDialog = false; manualRec = null },
                onScheduled = { rec ->
                    showRecordDialog = false
                    manualRec = null
                    RecordingService.start(context, rec.id)
                    Toast.makeText(context, "Gravação iniciada: ${rec.programTitle}", Toast.LENGTH_LONG).show()
                },
            )
        }
    }
}

/** Controles do modo catch-up: selo, voltar ao vivo e slider mm:ss. */
@Composable
private fun CatchupControls(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onBackToLive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Selo CATCH-UP + voltar ao vivo
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .background(
                        color = MaterialTheme.colorScheme.tertiary,
                        shape = RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "CATCH-UP",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = onBackToLive) {
                Icon(
                    imageVector = Icons.Default.LiveTv,
                    contentDescription = "Ao vivo",
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(4.dp))
                Text("Ao vivo", color = MaterialTheme.colorScheme.primary)
            }
        }

        // Slider de progresso com timestamp mm:ss
        val positionSec = positionMs / 1000
        val durationSec = if (durationMs > 0) durationMs / 1000 else 1
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = formatCatchupTime(positionSec),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = positionSec.toFloat(),
                onValueChange = { onSeek((it * 1000).toLong()) },
                valueRange = 0f..durationSec.toFloat(),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Text(
                text = formatCatchupTime(durationSec),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                modifier = Modifier.width(44.dp),
                textAlign = TextAlign.End,
            )
        }
    }
}

/** Segundos em mm:ss. */
private fun formatCatchupTime(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

