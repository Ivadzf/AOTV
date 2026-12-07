package com.aotv.app.data.local

import android.view.KeyEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Atalhos do controle remoto atribuíveis (OwnTV item 26, lote v1.54.0).
 *
 * O OwnTV tem 25 ações ([RemoteShortcutAction] dele); aqui o conjunto é o que
 * faz sentido NO AOTV — as ações que o app de fato sabe executar (as globais
 * navegam, as do player só existem no player ao vivo). Nada inventado: as
 * ações que o AOTV não tem (Abrir coleção, Trocar de perfil…) não entraram.
 *
 * A captura segue o padrão do [GamepadCapture] (Lote 22): a MainActivity
 * consome a tecla enquanto a captura está ativa e oferece para a tela. Aqui
 * o toque é curto OU longo ("Pressione ou segure um botão livre e depois
 * escolha a ação" — evidência do OwnTV): a captura mede a duração e o
 * intervalo entre segurar o botão.
 *
 * Os atalhos são GLOBAIS (pref sem escopo de perfil), igual ao mapeamento do
 * gamepad: o controle é propriedade do aparelho, não do perfil.
 *
 * Teclas reservadas (navegação, dígitos, volume, teclas coloridas…) não são
 * atribuíveis — ver [RemoteShortcuts.reservedReason].
 */
enum class RemoteShortcutPress { SHORT, LONG }

enum class RemoteShortcutAction(val label: String, val playerOnly: Boolean) {
    // Globais (a navegação as executa — MoviesNavigation).
    OPEN_HOME("Ir para a Início", false),
    OPEN_LIVE("Abrir a TV ao vivo", false),
    OPEN_SEARCH("Abrir a busca", false),
    // Só no player ao vivo (LivePlayerScreen).
    CHANNEL_LIST("Lista de canais (player)", true),
    SHOW_CONTROLS("Mostrar os controles (player)", true),
    PROGRAMME_INFO("Informações do programa (player)", true),
    GUIDE("Guia de programação (player)", true),
    ZAP_UP("Próximo canal (player)", true),
    ZAP_DOWN("Canal anterior (player)", true),
}

/** Um atalho: botão do controle + tipo de toque → ação. */
data class RemoteShortcut(val keyCode: Int, val press: RemoteShortcutPress, val action: RemoteShortcutAction)

/** Resultado da captura: botão apertado (ou segurado) enquanto a captura estava ativa. */
data class RemoteShortcutCapture(val keyCode: Int, val press: RemoteShortcutPress)

/**
 * Etapas da decisão do despachante — PURO, p/ os testes provarem a regra de
 * curto/longo sem KeyEvent (a regra: tecla com atalho longo espera, ou o
 * toque curto dispara na hora no DOWN, ou no UP quando a tecla também tem
 * atalho longo; a repetição (segurar) dispara o longo uma vez).
 */
enum class RemoteKeyStep { IGNORE, CONSUMED, FIRE_SHORT_NOW, WAIT, FIRE_LONG }

object RemoteShortcuts {

    /** Pref global (sem escopo de perfil — o controle é do aparelho). */
    const val KEY = "remote_shortcuts_v1"

    /** Duração a partir da qual um toque conta como "segurar". */
    const val LONG_PRESS_MS = 600L

    // ── Modelo ─────────────────────────────────────────────────────────────

    /** Lê o JSON salvo. Nunca lança (JSON quebrado/ação desconhecida = fora). */
    fun parse(raw: String?): List<RemoteShortcut> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<RemoteShortcut>(arr.length())
            val seen = HashSet<String>()
            (0 until arr.length()).forEach { i ->
                val o = arr.optJSONObject(i) ?: return@forEach
                val keyCode = o.optInt("k", 0)
                val action = runCatching { RemoteShortcutAction.valueOf(o.optString("a")) }.getOrNull()
                val press = when (o.optString("p")) { "long" -> RemoteShortcutPress.LONG; else -> RemoteShortcutPress.SHORT }
                if (keyCode == 0 || action == null) return@forEach
                // Um botão + toque só pode ter uma ação: duplicado fica o primeiro.
                if (!seen.add("$keyCode:$press")) return@forEach
                out += RemoteShortcut(keyCode, press, action)
            }
            out
        }.getOrDefault(emptyList())
    }

    fun encode(list: List<RemoteShortcut>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().put("k", s.keyCode).put("p", if (s.press == RemoteShortcutPress.LONG) "long" else "short").put("a", s.action.name))
        }
        return arr.toString()
    }

    /** Ação do botão no tipo de toque, ou null quando não há atalho. */
    fun actionFor(list: List<RemoteShortcut>, keyCode: Int, press: RemoteShortcutPress): RemoteShortcutAction? =
        list.firstOrNull { it.keyCode == keyCode && it.press == press }?.action

    /** Versão "uma ação nova tira a antiga do mesmo botão+toque". */
    fun upsert(list: List<RemoteShortcut>, shortcut: RemoteShortcut): List<RemoteShortcut> =
        list.filterNot { it.keyCode == shortcut.keyCode && it.press == shortcut.press } + shortcut

    // ── Teclas reservadas ──────────────────────────────────────────────────

    /** Por que a tecla não é atribuíível (null = é livre). Puro, testável. */
    fun reservedReason(keyCode: Int): String? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        -> "é a navegação do D-pad"
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> "é o Voltar"
        KeyEvent.KEYCODE_MENU -> "abre o menu do sistema"
        KeyEvent.KEYCODE_HOME -> "é do sistema (o app nunca a recebe)"
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> "é do volume"
        KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN,
        KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_PROG_BLUE,
        -> "já tem uso no player de filmes (fontes, legendas e áudio)"
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9,
        KeyEvent.KEYCODE_NUMPAD_0, KeyEvent.KEYCODE_NUMPAD_1, KeyEvent.KEYCODE_NUMPAD_2,
        KeyEvent.KEYCODE_NUMPAD_3, KeyEvent.KEYCODE_NUMPAD_4, KeyEvent.KEYCODE_NUMPAD_5,
        KeyEvent.KEYCODE_NUMPAD_6, KeyEvent.KEYCODE_NUMPAD_7, KeyEvent.KEYCODE_NUMPAD_8,
        KeyEvent.KEYCODE_NUMPAD_9,
        -> "é o teclado numérico (sintonia por número no player)"
        else -> null
    }

    // ── Despacho (regras puras usadas pela MainActivity) ───────────────────

    /** ACTION_DOWN sem repetição: dispara o curto na hora, ou espera (tecla com atalho longo). */
    fun downStep(hasShort: Boolean, hasLong: Boolean): RemoteKeyStep = when {
        hasLong -> RemoteKeyStep.WAIT
        hasShort -> RemoteKeyStep.FIRE_SHORT_NOW
        else -> RemoteKeyStep.IGNORE
    }

    /** ACTION_DOWN repetido (o sistema repete enquanto segura). */
    fun repeatStep(hasLong: Boolean, longFired: Boolean): RemoteKeyStep = when {
        hasLong && !longFired -> RemoteKeyStep.FIRE_LONG
        hasLong -> RemoteKeyStep.CONSUMED
        else -> RemoteKeyStep.CONSUMED
    }

    /** ACTION_UP: o toque curto de uma tecla que também tem atalho longo sai aqui. */
    fun upStep(hasShort: Boolean, hasLong: Boolean, shortFired: Boolean, longFired: Boolean): RemoteKeyStep = when {
        longFired || shortFired -> RemoteKeyStep.CONSUMED
        hasShort -> RemoteKeyStep.FIRE_SHORT_NOW
        hasLong -> RemoteKeyStep.CONSUMED // só longo: toque rápido não faz nada
        else -> RemoteKeyStep.IGNORE
    }

    /** Dígito de uma tecla numérica (0–9, incluindo o teclado numérico), ou null. */
    fun digitOf(keyCode: Int): Char? = when (keyCode) {
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> '0'
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> '1'
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> '2'
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> '3'
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> '4'
        KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> '5'
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> '6'
        KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> '7'
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> '8'
        KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> '9'
        else -> null
    }

    // ── Nome legível do botão ──────────────────────────────────────────────

    /** Nome legível p/ a tela de atalhos (complementa o do gamepad com as teclas do controle). */
    fun keyCodeLabel(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_PROG_RED -> "Tecla vermelha"
        KeyEvent.KEYCODE_PROG_GREEN -> "Tecla verde"
        KeyEvent.KEYCODE_PROG_YELLOW -> "Tecla amarela"
        KeyEvent.KEYCODE_PROG_BLUE -> "Tecla azul"
        KeyEvent.KEYCODE_GUIDE -> "Guia"
        KeyEvent.KEYCODE_INFO -> "Info"
        KeyEvent.KEYCODE_SETTINGS -> "Configurações"
        KeyEvent.KEYCODE_TV -> "TV"
        KeyEvent.KEYCODE_CAPTIONS -> "Legendas (CC)"
        KeyEvent.KEYCODE_MEDIA_PLAY -> "Play"
        KeyEvent.KEYCODE_MEDIA_PAUSE -> "Pause"
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "Play/Pause"
        KeyEvent.KEYCODE_MEDIA_STOP -> "Stop"
        KeyEvent.KEYCODE_MEDIA_NEXT -> "Próximo"
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "Anterior"
        KeyEvent.KEYCODE_MEDIA_REWIND -> "Voltar ⏪"
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "Avançar ⏩"
        KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> "Pular ⏭"
        KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> "Pular ⏮"
        KeyEvent.KEYCODE_CHANNEL_UP -> "CH +"
        KeyEvent.KEYCODE_CHANNEL_DOWN -> "CH −"
        else -> GamepadManager.keyCodeLabel(keyCode)
    }

    // ── Captura (padrão do GamepadCapture) ─────────────────────────────────

    object Capture {
        private val _captured = MutableStateFlow<RemoteShortcutCapture?>(null)
        val captured: StateFlow<RemoteShortcutCapture?> = _captured.asStateFlow()

        @Volatile var capturing: Boolean = false
            private set

        // Estado do toque em curso (só a main fala aqui).
        private var downKeyCode = 0
        private var downAtMs = 0L

        fun start() {
            capturing = true
            _captured.value = null
            downKeyCode = 0
            downAtMs = 0L
        }

        fun stop() {
            capturing = false
            downKeyCode = 0
            downAtMs = 0L
        }

        /** MainActivity chama no ACTION_DOWN (sem repetição). */
        fun noteDown(keyCode: Int, atMs: Long) {
            downKeyCode = keyCode
            downAtMs = atMs
        }

        /** MainActivity chama no ACTION_UP; [longObserved] = o sistema repetiu a tecla (segurou). */
        fun noteUp(keyCode: Int, atMs: Long, longObserved: Boolean) {
            if (!capturing || downKeyCode != keyCode) return
            val long = longObserved || downAtMs in 1 until atMs && (atMs - downAtMs) >= LONG_PRESS_MS
            _captured.value = RemoteShortcutCapture(keyCode, if (long) RemoteShortcutPress.LONG else RemoteShortcutPress.SHORT)
            capturing = false
        }

        fun consume() {
            _captured.value = null
        }
    }
}

/**
 * Barramento das ações dos atalhos: a MainActivity despacha aqui e quem sabe
 * executar coleta (MoviesNavigation as globais; LivePlayerScreen as do player).
 */
object RemoteShortcutBus {
    private val _events = MutableSharedFlow<RemoteShortcutAction>(
        replay = 0, extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<RemoteShortcutAction> = _events.asSharedFlow()

    fun offer(action: RemoteShortcutAction) {
        _events.tryEmit(action)
    }
}
