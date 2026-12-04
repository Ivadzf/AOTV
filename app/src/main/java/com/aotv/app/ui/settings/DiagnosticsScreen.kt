package com.aotv.app.ui.settings

import android.content.Context
import android.view.Choreographer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.data.local.DeviceFacts
import com.aotv.app.ui.movies.MpvIpc
import com.aotv.app.ui.movies.MpvObservedProperties
import com.aotv.app.data.local.CrashLog
import com.aotv.app.data.local.MpvStepLog
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.local.PosterInfo
import com.aotv.app.data.local.TuningSuggestion
import com.aotv.app.data.local.bufferLabel
import com.aotv.app.data.local.measureDeviceFacts
import com.aotv.app.data.local.ramGb
import com.aotv.app.data.local.suggestTuning
import com.aotv.app.ui.common.AotvButton
import com.aotv.app.ui.common.ButtonTone
import com.aotv.app.ui.theme.BackgroundCard
import com.aotv.app.ui.theme.TextPrimary
import com.aotv.app.ui.theme.TextSecondary
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject

/**
 * Diagnóstico (Lote 11, v1.21.0 — ideia do fork KE).
 *
 * Aparelho, addons/fontes, memória e tempos de quadro — tudo MEDIDO na hora
 * (nada inventado: sem dado, a linha diz que não mediu). Os tempos de quadro
 * são medidos com o Choreographer enquanto a tela está aberta (média, p95 e
 * quantos quadros passaram de 33 ms); antes de 10 amostras, a tela diz que
 * a medição está em andamento. A sugestão de ajuste é a mesma da primeira
 * abertura ([suggestTuning]): buffer pelo tamanho da RAM e "Só Wi-Fi" quando
 * a rede medida é móvel. Aplicar nunca é automático — é o botão desta tela.
 *
 * A taxa da tela é só informada: o player acompanha a taxa da tela sozinho
 * e não há ajuste de frame-rate no app, então ela não vira sugestão.
 * Na TV a tela funciona igual (mesma moldura das telas de VPN/Watch Party);
 * o amostrador de quadros mede a interface da TV como a do celular.
 *
 * Último crash (Lote 13, v1.23.0 — Frente 3, Bug 1 da TV): o [CrashLog]
 * grava stack trace + aparelho/Android/hora num arquivo interno quando o
 * app fecha sozinho, e esta tela mostra ele — a causa do crash da Início
 * da TV só é confirmada quando o log aparecer aqui. Sem registro, a seção
 * diz que não houve crash. O botão "Limpar registro" apaga o arquivo.
 */

/** Estatísticas dos quadros medidos desde que a tela abriu. */
data class FrameStats(val samples: Int, val avgMs: Double, val p95Ms: Double, val slowFrames: Int)

/**
 * Amostrador de tempos de quadro via Choreographer. Só roda enquanto a tela
 * está aberta (start/stop no DisposableEffect). Guarda no máximo os últimos
 * 240 intervalos; [stats] devolve null antes de 10 amostras.
 */
class FrameTimeSampler {
    private val intervals = ArrayDeque<Long>()
    private var lastNanos = 0L
    private var running = false
    private val callback: Choreographer.FrameCallback = Choreographer.FrameCallback { t ->
        if (lastNanos != 0L) {
            val dt = (t - lastNanos) / 1_000_000
            if (dt in 1..1000) {
                intervals.addLast(dt)
                while (intervals.size > 240) intervals.removeFirst()
            }
        }
        lastNanos = t
        if (running) Choreographer.getInstance().postFrameCallback(callback)
    }

    fun start() {
        if (running) return
        running = true
        lastNanos = 0L
        Choreographer.getInstance().postFrameCallback(callback)
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(callback)
    }

    fun stats(): FrameStats? {
        if (intervals.size < 10) return null
        val sorted = intervals.sorted()
        val p95 = sorted[((sorted.size - 1) * 0.95).toInt()].toDouble()
        val slow = intervals.count { it > 33 }
        return FrameStats(intervals.size, intervals.average(), p95, slow)
    }
}

/** Estado da tela de diagnóstico. */
data class DiagnosticsUiState(
    val facts: DeviceFacts? = null,
    val addonsTotal: Int = 0,
    val addonsEnabled: Int = 0,
    val cachedTitles: Int = 0,
    val frameStats: FrameStats? = null,
    val suggestion: TuningSuggestion? = null,
    val currentBuffer: String = "normal",
    val currentWifiOnly: Boolean = false,
    val applied: Boolean = false,
    /** Registro do último crash (Lote 13, v1.23.0), ou null sem crash. */
    val lastCrash: String? = null,
    /** Últimos passos do libmpv (Lote mpv 3, v1.38.0), ou "" sem registro. */
    val mpvSteps: String = "",
    /** Servidor IPC do mpv ligado (Lote mpv 4, v1.39.0 — Frente 3). */
    val mpvIpcEnabled: Boolean = false,
    /** Caminho do socket IPC do mpv (só quando ligado). */
    val mpvIpcSocket: String = "",
)

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val prefs: PlatformPrefs,
    private val posterInfo: PosterInfo,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {
    private val _ui = MutableStateFlow(DiagnosticsUiState())
    val ui: StateFlow<DiagnosticsUiState> = _ui.asStateFlow()
    private val sampler = FrameTimeSampler()

    init {
        refresh()
    }

    /** Mede tudo de novo (aparelho, addons, fontes em cache e sugestão). */
    fun refresh() {
        val facts = measureDeviceFacts(appContext)
        val addons = prefs.addons.value
        _ui.value = _ui.value.copy(
            facts = facts,
            addonsTotal = addons.size,
            addonsEnabled = addons.count { it.enabled },
            cachedTitles = posterInfo.quality.value.size,
            currentBuffer = prefs.playerBuffer,
            currentWifiOnly = prefs.downloadsWifiOnly,
            suggestion = suggestTuning(facts, prefs.playerBuffer, prefs.downloadsWifiOnly),
            applied = false,
            lastCrash = CrashLog.read(appContext),
            mpvSteps = MpvStepLog.read(appContext),
            mpvIpcEnabled = prefs.mpvIpc,
            mpvIpcSocket = if (prefs.mpvIpc) MpvIpc.socketPath(appContext).absolutePath else "",
        )
    }

    /** Apaga o registro do último crash e atualiza a tela. */
    fun clearCrashLog() {
        CrashLog.clear(appContext)
        refresh()
    }

    /** Apaga os passos do mpv e atualiza a tela. */
    fun clearMpvSteps() {
        MpvStepLog.clear(appContext)
        refresh()
    }

    fun startSampling() {
        sampler.start()
    }

    fun stopSampling() {
        sampler.stop()
    }

    /** Atualiza as estatísticas dos quadros com o que foi medido até agora. */
    fun refreshFrameStats() {
        sampler.stats()?.let { _ui.value = _ui.value.copy(frameStats = it) }
    }

    /** Aplica a sugestão (buffer e/ou "Só Wi-Fi") e mostra "aplicada". */
    fun applySuggestion() {
        val s = _ui.value.suggestion ?: return
        if (s.buffer != null) prefs.playerBuffer = s.buffer
        if (s.wifiOnly != null) prefs.downloadsWifiOnly = s.wifiOnly
        refresh()
        _ui.value = _ui.value.copy(applied = true)
    }
}

@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    highlightAnchor: String? = null,
    // Lote 25 (v1.35.0) — Frente B: "Report a problem" + saúde dos addons.
    onOpenReportProblem: () -> Unit = {},
    onOpenAddonHealth: () -> Unit = {},
    viewModel: DiagnosticsViewModel = hiltViewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    var dismissed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        viewModel.startSampling()
        onDispose { viewModel.stopSampling() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            viewModel.refreshFrameStats()
        }
    }
    VpnPartyScaffold("Diagnóstico", "Aparelho, fontes e quadros — tudo medido", onBack, highlightAnchor = highlightAnchor) {
        val facts = state.facts
        VpnPartySection("Aparelho", anchor = SettingsAnchors.DIAG_DEVICE)
        DiagCard {
            DiagRow("Aparelho", facts?.model ?: "não medido")
            DiagRow("Android", facts?.let { if (it.androidRelease.isNotBlank()) "Android ${it.androidRelease} (API ${it.androidSdk})" else "API ${it.androidSdk}" } ?: "não medido")
            DiagRow("Tipo", facts?.let { (if (it.isTv) "TV" else "Celular/tablet") + " · ${it.screenWidthDp} dp de largura" } ?: "não medido")
            DiagRow("Memória", facts?.let { "${ramGb(it.totalRamBytes)} GB total · ${ramGb(it.availRamBytes)} GB livres" } ?: "não medida")
            DiagRow("Taxa da tela", facts?.let { if (it.refreshRateHz > 0f) "${it.refreshRateHz.toInt()} Hz" else "não medida" } ?: "não medida")
            DiagRow("Rede", facts?.let { it.networkKind + if (it.meteredNetwork) " (medida)" else "" } ?: "não medida")
        }
        VpnPartySection("Addons e fontes", anchor = SettingsAnchors.DIAG_ADDONS)
        DiagCard {
            DiagRow("Addons Stremio", "${state.addonsEnabled} ativos de ${state.addonsTotal}")
            DiagRow("Fontes em cache", "${state.cachedTitles} títulos com resumo (de até 500)")
        }
        Text(
            "O resumo das fontes é o que os selos de qualidade do pôster mostram (4K, Remux, BluRay, WEB-DL, DV, HDR10+). Sem fonte lida, sem selo.",
            fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp,
        )
        // Lote 25 (v1.35.0) — Frente B, item 6: saúde dos addons.
        AotvButton("Saúde dos addons", onOpenAddonHealth, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
        VpnPartySection("Último crash", anchor = SettingsAnchors.DIAG_CRASH)
        // `state` é propriedade delegada (by): smart cast não funciona nela —
        // ler para um val local antes do teste de null (build #248).
        val lastCrash = state.lastCrash
        if (lastCrash == null) {
            DiagCard {
                Text(
                    "Nenhum crash registrado desde que este registro foi instalado. Se o app fechar sozinho, volte aqui: o registro aparece nesta seção.",
                    fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                )
                // Fix D12 (JOTV 1.0.30, lote v1.53.0): a tela prometia um registro
                // que crash NATIVO nunca entrega — o handler é só JVM
                // (Thread.setDefaultUncaughtExceptionHandler); o libmpv morrendo
                // em JNI mata o processo ANTES do handler rodar.
                Text(
                    "Este registro só cobre erro do próprio Android (JVM). Crash NATIVO (Libmpv morrendo por dentro) não gera registro aqui — veja a seção \"Últimos passos do mpv\" abaixo.",
                    fontSize = 13.sp, color = TextSecondary, lineHeight = 18.sp,
                )
            }
            // Fix D11 (JOTV 1.0.30, lote v1.53.0): sem registro JVM mas com o
            // aviso de sessão não limpa no step log = o app fechou SEM encerrar
            // o mpv — crash nativo PROVÁVEL (não prova: o sistema também pode
            // ter matado o app). Aponta para os passos, que localizam o passo.
            // Fix A3 (v1.54.0): o aviso só existia quando a PRÓXIMA sessão de mpv
            // marcava "[aviso] sessão anterior..." no beginSession — quem abria o
            // Diagnóstico logo depois da morte não via nada. Mostra o cartão
            // também quando o registro atual já termina SEM "destroy: ok" (e a
            // última linha não é o próprio aviso, que já cai no teste de cima).
            val mpvStepLines = state.mpvSteps.lines().filter { it.isNotBlank() }
            // (R2 do review, v1.54.0): a exclusão de "(possível crash nativo)"
            // que estava aqui era código morto — se a última linha é o próprio
            // aviso, o primeiro ramo do || já é true.
            val mpvSessaoSemFim = state.mpvSteps.contains("sessão anterior terminou sem encerramento limpo") ||
                (mpvStepLines.isNotEmpty() &&
                    !mpvStepLines.last().endsWith("destroy: ok"))
            if (mpvSessaoSemFim) {
                DiagCard {
                    Text(
                        "⚠ O app fechou sem encerramento limpo do Libmpv e sem registro JVM — crash nativo provável. Os passos do mpv (abaixo) dizem em qual passo ele parou.",
                        fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                    )
                }
            }
        } else {
            // Hotfix v1.38.1: o COMEÇO do erro num cartão próprio — a tela
            // mostrava só o texto corrido (take 4000) e o print do Davi
            // pegou o FIM do stack, sem o tipo da exceção (a 1ª linha depois
            // de "Thread:"). O head cabe sempre no topo da seção.
            Text(
                "Começo do erro — é isto que identifica o crash (tipo da exceção + primeiras linhas):",
                fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp,
            )
            DiagCard {
                Text(
                    crashHeadText(lastCrash),
                    fontSize = 13.sp, color = TextPrimary, lineHeight = 18.sp,
                )
            }
            DiagCard {
                Text(
                    lastCrash.take(4000),
                    fontSize = 13.sp, color = TextPrimary, lineHeight = 18.sp,
                )
            }
            Text(
                "Só fica no aparelho: nada deste registro sai do app. Anote o começo do erro (a primeira linha depois de \"Thread:\") e mande p/ quem mantém o app.",
                fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp,
            )
            AotvButton("Limpar registro", { viewModel.clearCrashLog() }, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
        }
        // Lote mpv 3 (v1.38.0) — Últimos passos do mpv: o crash nativo do
        // libmpv mata o processo antes do handler JVM (o "Último crash"
        // acima fica vazio). Os passos mostram até onde o mpv chegou
        // (create/init/attachSurface/loadfile/destroy) e, se a sessão
        // anterior não terminou limpa, o aviso de possível crash nativo.
        VpnPartySection("Últimos passos do mpv", anchor = SettingsAnchors.DIAG_MPV_STEPS)
        if (state.mpvSteps.isBlank()) {
            DiagCard {
                Text(
                    "Nenhum passo do mpv registrado ainda. Abra um vídeo com o motor Libmpv: os passos aparecem aqui.",
                    fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                )
            }
        } else {
            DiagCard {
                Text(
                    state.mpvSteps.take(4000),
                    fontSize = 13.sp, color = TextPrimary, lineHeight = 18.sp,
                )
            }
            Text(
                "Só fica no aparelho: nada deste registro sai do app. Se o app fechou na 1ª abertura de uma fonte com o Libmpv, o último passo antes do aviso diz onde o mpv parou.",
                fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp,
            )
            AotvButton("Limpar passos do mpv", { viewModel.clearMpvSteps() }, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
        }
        // Lote mpv 4 (v1.39.0) — Frente 3: propriedades observadas do mpv
        // (time-pos, duration, pause, paused-for-cache, core-idle) + status
        // do servidor IPC. Os valores vêm do MpvObservedProperties, que o
        // player alimenta enquanto o Libmpv toca (valores já formatados).
        VpnPartySection("Propriedades observadas do mpv", anchor = SettingsAnchors.DIAG_MPV_PROPS)
        val mpvProps by MpvObservedProperties.values.collectAsStateWithLifecycle()
        DiagCard {
            if (mpvProps.isEmpty()) {
                Text(
                    "Sem valores ainda — abra um vídeo com o Libmpv.",
                    fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                )
            } else {
                DiagRow("Posição", mpvProps["time-pos"] ?: "—")
                DiagRow("Duração", mpvProps["duration"] ?: "—")
                DiagRow("Pausa", mpvProps["pause"] ?: "—")
                DiagRow("Pausa p/ cache", mpvProps["paused-for-cache"] ?: "—")
                DiagRow("Núcleo parado", mpvProps["core-idle"] ?: "—")
            }
            DiagRow("Servidor IPC", if (state.mpvIpcEnabled) "Ligado" else "Desligado")
            if (state.mpvIpcEnabled && state.mpvIpcSocket.isNotBlank()) {
                Text(
                    state.mpvIpcSocket,
                    fontSize = 13.sp, color = TextPrimary, lineHeight = 18.sp,
                )
            }
        }
        // Lote 25 (v1.35.0) — Frente B, item 5: "Report a problem".
        VpnPartySection("Reportar um problema", anchor = SettingsAnchors.DIAG_REPORT)
        DiagCard {
            Text(
                "Monta um relato pré-preenchido (versão, aparelho e o último crash) p/ compartilhar ou copiar — sem nenhuma chave, token ou senha. Inclui teste de velocidade, só sob demanda.",
                fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
            )
        }
        AotvButton("Reportar um problema", onOpenReportProblem, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
        VpnPartySection("Quadros", anchor = SettingsAnchors.DIAG_FRAMES)
        DiagCard {
            val stats = state.frameStats
            if (stats == null) {
                DiagRow("Tempos de quadro", "Medindo… role a tela por alguns segundos")
            } else {
                DiagRow("Média", "${msText(stats.avgMs)} ms por quadro")
                DiagRow("P95", "${msText(stats.p95Ms)} ms por quadro")
                DiagRow("Quadros lentos", "${stats.slowFrames} acima de 33 ms em ${stats.samples} medidos")
            }
        }
        VpnPartySection("Sugestão de ajuste", anchor = SettingsAnchors.DIAG_SUGGESTION)
        // Local val (não a prop delegada): o smart cast funciona aqui.
        val suggestion = if (dismissed) null else state.suggestion
        if (state.applied) {
            DiagCard {
                Text(
                    "Sugestão aplicada. O buffer vale a partir da próxima reprodução; o \"Só Wi-Fi\" já vale.",
                    fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                )
            }
        } else if (suggestion != null) {
            DiagCard {
                suggestion.reasons.forEach { reason ->
                    Text(reason, fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp)
                }
                if (suggestion.buffer != null) DiagRow("Buffer", "${bufferLabel(state.currentBuffer)} → ${bufferLabel(suggestion.buffer)}")
                if (suggestion.wifiOnly != null) DiagRow("Só Wi-Fi", "Desligado → Ligado")
            }
            AotvButton("Aplicar sugestão", { viewModel.applySuggestion() }, tone = ButtonTone.PRIMARY, modifier = Modifier.fillMaxWidth())
            AotvButton("Manter padrão", { dismissed = true }, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
        } else {
            DiagCard {
                Text(
                    "Nada a sugerir: o buffer e a rede já estão no perfil certo p/ este aparelho.",
                    fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp,
                )
            }
        }
        Text(
            "A taxa da tela é só informada: o player acompanha a taxa da tela sozinho e não há ajuste de frame-rate no app.",
            fontSize = 14.sp, color = TextSecondary, lineHeight = 20.sp,
        )
        AotvButton("Atualizar medições", { viewModel.refresh() }, tone = ButtonTone.SECONDARY, modifier = Modifier.fillMaxWidth())
    }
}

/** Milissegundos com 1 casa decimal, vírgula brasileira ("16,7"). */
/**
 * Começo do registro de crash (hotfix v1.38.1): cabeçalho (versão, aparelho,
 * Thread) + tipo da exceção + primeiros frames — as 12 primeiras linhas.
 * O registro do [CrashLog] começa com o cabeçalho e o
 * `Log.getStackTraceString` põe a exceção logo depois; 12 linhas cobrem o
 * cabeçalho + a exceção + ~7 frames. Vazio só com registro em branco.
 */
private fun crashHeadText(crash: String): String {
    val head = crash.lineSequence().take(12).joinToString("\n").trimEnd()
    return head.ifBlank { crash.take(600) }
}

private fun msText(ms: Double): String = String.format(Locale.US, "%.1f", ms).replace('.', ',')

/** Cartão simples de linhas (rótulo à esquerda, valor à direita). */
@Composable
private fun DiagCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(BackgroundCard, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text(value, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
