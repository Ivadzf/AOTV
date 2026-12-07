package com.aotv.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.ui.common.DeviceLayout
import com.aotv.app.ui.common.LocalPosterQuality
import com.aotv.app.ui.common.LocalPosterRanks
import com.aotv.app.ui.common.setCurrentGlassOpacity
import com.aotv.app.ui.common.currentDeviceLayout
import com.aotv.app.ui.navigation.MoviesNavigation
import com.aotv.app.ui.lote24.withAmoled
import com.aotv.app.ui.settings.AmbientGlow
import com.aotv.app.ui.settings.UiFontChoice
import com.aotv.app.ui.theme.AotvPalette
import com.aotv.app.ui.theme.AotvTheme
import com.aotv.app.ui.theme.currentPalette
import com.aotv.app.ui.theme.setCurrentAmbientGlow
import com.aotv.app.ui.theme.setCurrentFocusRing
import com.aotv.app.ui.theme.setCurrentPalette
import com.aotv.app.ui.theme.setCurrentUiFont
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var platformPrefs: PlatformPrefs
    @Inject lateinit var posterInfo: com.aotv.app.data.local.PosterInfo

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.45.0 (item 4): a URL base da IntroDB vem da pref
        // `pref_introdb_base_url_v1` — o padrão é a API pública.
        com.aotv.app.data.remote.IntroDbService.baseUrl = platformPrefs.introDbBaseUrl
        offerPartyDeepLink(intent)
        offerAddonDeepLink(intent)
        offerWatchNextDeepLink(intent)
        offerAniListDeepLink(intent)
        offerPlayChannelDeepLink(intent)
        enableEdgeToEdge()
        hideSystemBars()

        setContent {
            // Paleta de cores (Fase A, Frente 3): publica a escolha salva no
            // holder que os vals de Color.kt e o AotvTheme leem — FORA da
            // composição, num efeito, para a escrita não invalidar a árvore.
            val paletteId by platformPrefs.themePalette.collectAsStateWithLifecycle()
            // Lote 3 (v1.11.0): com o Personalizado selecionado, a paleta vem das
            // 6 cores editáveis salvas — editar uma cor recompõe o app na hora.
            val customColors by platformPrefs.customThemeFlow.collectAsStateWithLifecycle()
            // Lote 24 (v1.34.0), item 1: AMOLED puro por cima do tema
            // escolhido. NÃO usar resolveLote24Palette aqui: ele não conhece
            // o id "custom" do tema personalizado e voltaria ao Padrão — o
            // fromId com as cores salvas é quem resolve o "custom". O
            // withAmoled() vale p/ qualquer base (no tema AMOLED é idempotente).
            val amoled by platformPrefs.homeAmoledFlow.collectAsStateWithLifecycle()
            val basePalette = AotvPalette.fromId(paletteId, customColors)
            val palette = if (amoled) basePalette.withAmoled() else basePalette
            LaunchedEffect(palette) { if (currentPalette != palette) setCurrentPalette(palette) }
            // Lote 18 (v1.54.1) — Aparência (OwnTV itens 30/34): publica a
            // fonte e o brilho ambiente nos holders que o AotvTheme lê, com o
            // MESMO desenho da paleta (efeito fora da composição p/ a escrita
            // não invalidar a árvore antes da hora).
            val uiFontId by platformPrefs.uiFontIdFlow.collectAsStateWithLifecycle()
            LaunchedEffect(uiFontId) { setCurrentUiFont(UiFontChoice.fromId(uiFontId)) }
            val ambientGlow by platformPrefs.ambientGlowFlow.collectAsStateWithLifecycle()
            LaunchedEffect(ambientGlow) { setCurrentAmbientGlow(AmbientGlow.fromKey(ambientGlow)) }
            // Opacidade do vidro fosco (item 34): publica no holder que o
            // frostedColor (PanelBlur) lê como padrão — todos os call sites
            // existentes passam a respeitar a pref sem serem editados.
            val glassOpacity by platformPrefs.glassOpacityFlow.collectAsStateWithLifecycle()
            LaunchedEffect(glassOpacity) { setCurrentGlassOpacity(glassOpacity) }
            // Anel de foco do D-pad (item 33): publica no holder que o
            // liveControlFocus (LivePlayerScreen) lê no composed.
            val focusRingHex by platformPrefs.focusRingHexFlow.collectAsStateWithLifecycle()
            val focusRingDp by platformPrefs.focusRingDpFlow.collectAsStateWithLifecycle()
            LaunchedEffect(focusRingHex, focusRingDp) { setCurrentFocusRing(focusRingHex, focusRingDp) }
            AotvTheme {
                // Escala global da interface (Lote 19, item 5): o fator do
                // usuário multiplica a densidade — tudo que mede em dp/sp
                // (controles do player, botões, painéis, listas, textos)
                // cresce/encolhe junto, como o TV_REM_SCALE fixo da TV
                // generalizado p/ escolha do usuário.
                // Lote 18 (item 30): o tamanho da fonte da interface (em %)
                // entra no MESMO fator de densidade — 100% = o fator de antes.
                val uiScale by platformPrefs.uiScaleFlow.collectAsStateWithLifecycle()
                val uiFontPercent by platformPrefs.uiFontPercentFlow.collectAsStateWithLifecycle()
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        baseDensity.density * uiScale * (uiFontPercent / 100f),
                        baseDensity.fontScale,
                    ),
                ) {
                val deviceLayout = currentDeviceLayout(platformPrefs.platformMode)
                // Estável entre recomposições: sem ele, o lambda novo a cada vez
                // impedia o Compose de pular o MoviesNavigation no wrapper.
                val onRestartApp = remember { { restartApp() } }
                // 1ª abertura: nome do perfil + confirmar a plataforma detectada. Só uma vez.
                var onboarding by rememberSaveable { mutableStateOf(!platformPrefs.onboarded) }
                // Com mais de um perfil, celular e TV perguntam quem está assistindo ao abrir.
                var picking by rememberSaveable {
                    mutableStateOf(platformPrefs.profiles.value.size > 1 && !intent.getBooleanExtra(EXTRA_PICKED, false))
                }
                // Troca de perfil SEM reiniciar o app (v1.45.0, item 1 —
                // ideia do NuvioAstra, reimplementada). Antes este efeito
                // chamava restartApp(picked = true) e a Activity inteira
                // nascia de novo. Agora: [ProfileEpoch.beginSwitch] limpa
                // os caches em memória registrados, o [ProfileEpoch.epoch]
                // avança e a navegação é recriada com `key(epoch)` — os
                // ViewModels nascem de novo já com o perfil novo, sem
                // recriar a Activity. O progresso do que estava tocando é
                // salvo pelo onDispose do player ao sair da composição; o
                // MiniPlayer é fechado aqui p/ não tocar por cima do perfil
                // novo. As prefs por perfil já eram relidas por
                // `refreshLayout()` no `selectProfile` — nada muda lá.
                // restartApp continua existindo p/ os caminhos que ainda
                // precisam dele (ver `onRestartApp`).
                val profileEpoch by com.aotv.app.data.local.ProfileEpoch.epoch.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                    combine(platformPrefs.profileId, platformPrefs.profiles) { id, list -> id to list.firstOrNull { it.id == id }?.kids }
                        .distinctUntilChanged().drop(1).collect {
                            com.aotv.app.ui.movies.MiniPlayerState.close()
                            com.aotv.app.ui.movies.KidsGateViewModel.clearCache()
                            com.aotv.app.data.local.ProfileEpoch.beginSwitch()
                        }
                }
                if (onboarding) {
                    com.aotv.app.ui.common.ProvideTvMode(deviceLayout == DeviceLayout.TV) {
                        com.aotv.app.ui.settings.FirstRunScreen(onDone = { onboarding = false })
                    }
                    return@CompositionLocalProvider
                }
                if (picking) {
                    com.aotv.app.ui.common.ProvideTvMode(deviceLayout == DeviceLayout.TV) {
                        com.aotv.app.ui.settings.ProfilesScreen(onPicked = { picking = false })
                    }
                    return@CompositionLocalProvider
                }
                // Ranking e resumo das fontes, lidos num wrapper próprio e
                // entregues aos cartões por CompositionLocal — antes cada emissão
                // recompunha o setContent inteiro (tema + navegação). Agora a
                // emissão só invalida este wrapper; o conteúdo é pulado quando
                // os parâmetros não mudam.
                PosterInfoScope(posterInfo) {
                    key(profileEpoch) {
                        MoviesNavigation(
                            deviceLayout = deviceLayout,
                            onRestartApp = onRestartApp,
                        )
                    }
                }
                }
            }
        }
    }

    // Deep link da Watch Party (Lote 10, v1.20.0): app já aberto quando o
    // convite chega — atualiza o intent e oferece o código de novo.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        offerPartyDeepLink(intent)
        offerAddonDeepLink(intent)
        offerWatchNextDeepLink(intent)
        offerAniListDeepLink(intent)
        offerPlayChannelDeepLink(intent)
    }

    // Deep link "tocar canal" (OwnTV item 15, lote v1.54.0): o lembrete com
    // modo "Perguntar antes de mudar"/"Mudar" abre a MainActivity com o id do
    // canal — MoviesNavigation consome e navega p/ o player (o "mudar" acontece
    // no toque na notificação, não sozinho em 2º plano — limite documentado).
    private fun offerPlayChannelDeepLink(intent: Intent?) {
        val channelId = intent?.getStringExtra(com.aotv.app.data.live.PlayChannelDeepLink.EXTRA_PLAY_CHANNEL_ID).orEmpty()
        if (channelId.isBlank()) return
        com.aotv.app.data.live.PlayChannelDeepLink.offer(channelId)
    }

    // Extrai o código de `aotv://party/?code=XXXXXX` e oferece p/ navegação
    // (MoviesNavigation consome). Sem código válido, não faz nada.
    private fun offerPartyDeepLink(intent: Intent?) {
        val code = com.aotv.app.data.party.WatchParty.parseDeepLink(intent?.data) ?: return
        com.aotv.app.data.party.PartyDeepLink.offer(code)
    }

    // Deep link stremio:// (Lote 17, v1.27.0): oferece a URL completa p/
    // instalação (MoviesNavigation navega p/ movies_addons e o
    // AddonsViewModel consome). Só o esquema é checado aqui; a validação
    // (host, /manifest.json) fica p/ quem consome. Sem stremio://, nada.
    private fun offerAddonDeepLink(intent: Intent?) {
        val url = com.aotv.app.data.party.AddonDeepLink.parse(intent?.data) ?: return
        com.aotv.app.data.party.AddonDeepLink.offer(url)
    }

    // Deep link do Watch Next do launcher (Lote 22, item 4): o PendingIntent
    // do programa (TvContract) abre a MainActivity com os extras do título —
    // MoviesNavigation consome e abre o detalhe. Sem extras, nada.
    private fun offerWatchNextDeepLink(intent: Intent?) {
        val tmdbId = intent?.getIntExtra(EXTRA_WATCH_NEXT_TMDBID, 0) ?: 0
        val type = intent?.getStringExtra(EXTRA_WATCH_NEXT_TYPE) ?: return
        if (tmdbId <= 0) return
        com.aotv.app.data.remote.WatchNextDeepLink.offer(tmdbId, type)
    }

    // Deep link do AniList (Lote 23, v1.33.0): extrai o `code` de
    // `aotv://anilist/callback?code=...` e oferece p/ o TrackersViewModel
    // (que troca pelo token quando a tela de Trackers está aberta). Sem
    // código válido, não faz nada. O intent-filter já existe no Manifest.
    private fun offerAniListDeepLink(intent: Intent?) {
        val code = com.aotv.app.data.remote.AniListDeepLink.parse(intent?.data) ?: return
        com.aotv.app.data.remote.AniListDeepLink.offer(code)
    }

    // ── Gamepad (Lote 22, item 5) ─────────────────────────────────────────
    // O gamepad fala em keyCodes próprios (BOTÃO_A, BOTÃO_X…); o app fala em
    // DPAD/teclas de mídia. A tradução acontece aqui, no dispatchKeyEvent,
    // antes do Compose — assim vale p/ TODAS as telas, sem tocar em cada uma.
    // O botão mapeado p/ uma ação vira o KeyEvent padrão da ação (ex.:
    // BOTÃO_A → DPAD_CENTER p/ confirmar; BOTÃO_Y → MEDIA_PLAY_PAUSE).
    // O DPAD e as teclas de mídia que o controle JÁ manda passam direto
    // (são os KeyEvents padrão) — só o mapeado é reescrito. O botão PS/Home
    // (KEYCODE_HOME) nunca chega aqui: o sistema o reserva. O modo de
    // captura (remapeamento manual) consome a tecla e NÃO a repassa.
    private val gamepadManager by lazy {
        com.aotv.app.data.local.GamepadManager(platformPrefs)
    }

    // ── Atalhos do controle remoto (OwnTV item 26, lote v1.54.0) ──
    // Botões LIVRES do controle (as teclas de navegação/_volume/numéricas
    // ficam de fora — ver RemoteShortcuts.reservedReason) podem executar
    // ações: toque curto ou segurar. A decisão de curto/longo:
    //   • tecla SÓ com atalho curto: dispara no próprio DOWN (imediato);
    //   • tecla com atalho longo: DOWN espera — a REPETIÇÃO do sistema
    //     (segurar) dispara o longo uma vez; se soltar sem repetição,
    //     o UP dispara o curto.
    // A ação vai pelo [RemoteShortcutBus]; MoviesNavigation executa as
    // globais e o LivePlayerScreen as do player. Teclas sem atalho passam
    // reto (o Compose/ MediaSession fazem o de sempre).
    private var remoteDownKeyCode = 0
    private var remoteShortFired = false
    private var remoteLongFired = false

    private fun dispararAtalho(action: com.aotv.app.data.local.RemoteShortcutAction) {
        com.aotv.app.data.local.RemoteShortcutBus.offer(action)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (gamepadManager.isGamepadEvent(event)) {
            if (com.aotv.app.data.local.GamepadCapture.capturing) {
                com.aotv.app.data.local.GamepadCapture.offer(event.keyCode)
                return true
            }
            val action = gamepadManager.actionFor(event)
            if (action != null) {
                val standardKeyCode = com.aotv.app.data.local.GamepadManager.toAndroidKeyCode(action)
                if (standardKeyCode != event.keyCode) {
                    val translated = android.view.KeyEvent(
                        event.downTime, event.eventTime, event.action, standardKeyCode,
                        event.repeatCount, event.metaState, event.deviceId, event.scanCode,
                        event.flags, event.source,
                    )
                    return super.dispatchKeyEvent(translated)
                }
            }
        }
        // Captura de atalho do controle remoto: consome a tecla e mede o toque.
        val rs = com.aotv.app.data.local.RemoteShortcuts
        if (com.aotv.app.data.local.RemoteShortcuts.Capture.capturing) {
            when (event.action) {
                android.view.KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) com.aotv.app.data.local.RemoteShortcuts.Capture.noteDown(event.keyCode, event.eventTime)
                android.view.KeyEvent.ACTION_UP -> com.aotv.app.data.local.RemoteShortcuts.Capture.noteUp(event.keyCode, event.eventTime, event.repeatCount > 0)
            }
            return true
        }
        // Despacho dos atalhos salvos (lista pequena; parse por evento).
        val shortcuts = rs.parse(platformPrefs.remoteShortcutsJson)
        if (shortcuts.isNotEmpty()) {
            val kc = event.keyCode
            val shortAction = rs.actionFor(shortcuts, kc, com.aotv.app.data.local.RemoteShortcutPress.SHORT)
            val longAction = rs.actionFor(shortcuts, kc, com.aotv.app.data.local.RemoteShortcutPress.LONG)
            when (event.action) {
                android.view.KeyEvent.ACTION_DOWN -> when {
                    event.repeatCount == 0 -> {
                        remoteDownKeyCode = kc; remoteShortFired = false; remoteLongFired = false
                        when (rs.downStep(shortAction != null, longAction != null)) {
                            com.aotv.app.data.local.RemoteKeyStep.FIRE_SHORT_NOW -> {
                                remoteShortFired = true
                                shortAction?.let { dispararAtalho(it) }
                                return true
                            }
                            com.aotv.app.data.local.RemoteKeyStep.WAIT -> return true
                            else -> {}
                        }
                    }
                    kc == remoteDownKeyCode -> when (rs.repeatStep(longAction != null, remoteLongFired)) {
                        com.aotv.app.data.local.RemoteKeyStep.FIRE_LONG -> {
                            remoteLongFired = true
                            longAction?.let { dispararAtalho(it) }
                            return true
                        }
                        else -> return true
                    }
                }
                android.view.KeyEvent.ACTION_UP -> if (kc == remoteDownKeyCode) {
                    remoteDownKeyCode = 0
                    when (rs.upStep(shortAction != null, longAction != null, remoteShortFired, remoteLongFired)) {
                        com.aotv.app.data.local.RemoteKeyStep.FIRE_SHORT_NOW -> {
                            shortAction?.let { dispararAtalho(it) }
                            return true
                        }
                        com.aotv.app.data.local.RemoteKeyStep.CONSUMED -> return true
                        else -> {}
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // Coleta ranks/quality isolada: cada emissão só recompõe este wrapper.
    @androidx.compose.runtime.Composable
    private fun PosterInfoScope(
        posterInfo: com.aotv.app.data.local.PosterInfo,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        val posterRanks = posterInfo.ranks.collectAsStateWithLifecycle()
        val posterQuality = posterInfo.quality.collectAsStateWithLifecycle()
        androidx.compose.runtime.CompositionLocalProvider(
            com.aotv.app.ui.common.LocalPosterInfo provides posterInfo,
            LocalPosterRanks provides posterRanks,
            LocalPosterQuality provides posterQuality,
        ) {
            content()
        }
    }

    // Tela cheia: esconde barras de status e navegação no app inteiro (reaparecem ao deslizar).
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // Picture-in-Picture: ao sair do app (Home) durante um filme/série, entra na mini tela.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        com.aotv.app.ui.movies.PipState.enter?.invoke()
    }

    // Aviso ao sair do app com um torrent baixando (Lote 18 item 4,
    // v1.28.0): notificação local — o app em 2º plano não pode abrir
    // diálogo. Não dispara ao girar a tela (troca de configuração) nem
    // ao entrar em PiP (o onStop não é chamado no PiP).
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            com.aotv.app.data.torrent.TorrentExitWarning.notifyIfTorrentDownloading(this)
        }
    }

    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        com.aotv.app.ui.movies.PipState.inPip.value = isInPip
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun restartApp(picked: Boolean = false) {
        val intent = Intent(this, MainActivity::class.java).putExtra(EXTRA_PICKED, picked)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
    }

    private companion object {
        /** Reabertura depois de escolher o perfil. Não pergunta de novo quem está assistindo. */
        const val EXTRA_PICKED = "profile_picked"

        /** Watch Next (Lote 22, item 4): o PendingIntent do programa do launcher. */
        const val EXTRA_WATCH_NEXT_TMDBID = "watch_next_tmdb_id"
        const val EXTRA_WATCH_NEXT_TYPE = "watch_next_type"
    }
}

