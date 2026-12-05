package com.aotv.app.ui.movies

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.aotv.app.data.local.ExtAudioPick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

// Ajustes do player (legenda, relógio, som de outra fonte). Tudo que dá para testar sem
// aparelho fica aqui em funções puras. O sincronizador do som está no fim do arquivo.

/** Tamanhos de legenda, na ordem em que o toque passa por eles. */
internal val SUB_SIZES = listOf(0.8f to "Pequena", 1f to "Média", 1.25f to "Grande", 1.5f to "Muito grande")

internal fun subSizeLabel(v: Float) = SUB_SIZES.firstOrNull { it.first == v }?.second ?: "Média"
internal fun nextSubSize(v: Float) = SUB_SIZES[(SUB_SIZES.indexOfFirst { it.first == v } + 1) % SUB_SIZES.size].first

/** 1,35 e 2 e 0,05. Valor absoluto com até duas casas e vírgula. */
internal fun fmtSec(x: Double): String {
    val c = (abs(x) * 100).roundToLong()
    val i = c / 100
    val f = c % 100
    return when {
        f == 0L -> "$i"
        f % 10 == 0L -> "$i,${f / 10}"
        else -> "$i," + "%02d".format(f)
    }
}

/** Texto do atraso do som. Positivo é som atrasado. */
internal fun audioDelayLabel(d: Double) = when {
    abs(d) < 0.005 -> "Sincronia original"
    d > 0 -> "Som atrasado ${fmtSec(d)} s"
    else -> "Som adiantado ${fmtSec(d)} s"
}

/** Valor grande da barra de sincronia, sempre com centésimos (+1,35 s). */
internal fun syncValue(d: Double): String {
    val c = (abs(d) * 100).roundToLong()
    val sign = if (c == 0L) "" else if (d > 0) "+" else "−"
    return sign + "${c / 100}," + "%02d".format(c % 100) + " s"
}

/** Texto do atraso da legenda. Positivo é legenda atrasada (aparece depois). */
internal fun subDelayLabel(d: Double) = when {
    abs(d) < 0.05 -> "Sincronia original"
    d > 0 -> "Legenda atrasada ${fmtSec(d)} s"
    else -> "Legenda adiantada ${fmtSec(d)} s"
}

/** Soma um passo e arredonda em centésimos, para não acumular 0,30000000004. */
internal fun addDelay(d: Double, step: Double) = Math.round((d + step) * 100) / 100.0

/**
 * Passo de quem segura o botão (ou a seta). [rep] conta as repetições. O fino passa a 0,25 s
 * depois de 5 e a 1 s depois de 15. O de 1 s passa a 5 s depois de 6. O de 10 s não muda.
 */
internal fun syncStep(base: Double, rep: Int): Double {
    val s = if (base < 0) -1.0 else 1.0
    return when (abs(base)) {
        0.05 -> s * if (rep > 15) 1.0 else if (rep > 5) 0.25 else 0.05
        1.0 -> s * if (rep > 6) 5.0 else 1.0
        else -> base
    }
}

/** 21h04 no fuso dado. */
internal fun hhmm(epochMs: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = epochMs }
    return "%02dh%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
}

/** Hora atual e, com duração conhecida, a hora em que o vídeo acaba na velocidade atual. */
internal val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** Largura preserva a classificação do vídeo quando o filme tem barras de cinema. */
internal fun videoResolutionLabel(width: Int, height: Int): String = when {
    width <= 0 || height <= 0 -> ""
    width >= 3800 -> "4K"
    width >= 2500 -> "2K"
    width >= 1900 -> "1080p"
    width >= 1200 -> "720p"
    else -> "${height}p"
}

internal fun playbackSpeedText(speed: Float): String = (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString()).replace('.', ',') + "x"

/**
 * Ganho do Volume Boost (Fase C) em milibéis p/ o `LoudnessEnhancer.setTargetGain`.
 * O nível da pref é um multiplicador de amplitude (1,0–2,0x): ganho em dB =
 * 20·log10(nível), em milibéis ×100. 1,5x ≈ 352 mB; 2,0x ≈ 602 mB.
 * Limitado a 0–1000 mB (teto do efeito). 1,0x ou menos = 0 (sem boost).
 */
internal fun volBoostGainMb(level: Float): Int {
    if (level <= 1f) return 0
    val db = 20 * kotlin.math.log10(level.toDouble())
    return (db * 100).toInt().coerceIn(0, 1000)
}

internal fun clockLine(nowMs: Long, posMs: Long, durMs: Long, speed: Float, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    val now = hhmm(nowMs, tz)
    if (durMs <= 0 || posMs >= durMs) return now
    val left = ((durMs - posMs) / speed.coerceAtLeast(0.1f)).toLong()
    return "$now  ·  termina às ${hhmm(nowMs + left, tz)}"
}

/**
 * Assinatura de uma fonte para lembrar dela depois. O link muda a cada vez (token), então vale
 * o addon com o nome do espelho, a qualidade e o idioma.
 */
internal fun sourceSig(src: MoviePlayerSource, title: String): String {
    val v = parseSourceLabel(src.label, src.addon, sourceQualityRank(src.label), title)
    return listOf(src.addon, v.server, v.quality, v.language).joinToString("|")
}

/** Fica com as [max] escolhas mais recentes. */
internal fun keepNewest(all: Map<String, ExtAudioPick>, max: Int = 60): Map<String, ExtAudioPick> =
    if (all.size <= max) all
    else all.entries.sortedByDescending { it.value.at }.take(max).associate { it.key to it.value }

/** Por que uma fonte não serve como som, ou "" se serve. */
internal fun extAudioBlock(url: String) =
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true))
        "Link que não é de vídeo direto, não serve como som" else ""

// ─── JOTV 1.0.33 (lote 11, v1.54.0) — som de outra fonte mais leve ───

/**
 * Acima desta deriva o SOM pula direto p/ o alvo; dentro dela, a IMAGEM é
 * que acompanha o som acelerando ou freando de leve ([seguirSom]) — sem
 * cortes no som. Antes o teto era 0,3 s e o SOM era que seguia a imagem.
 */
internal const val SOM_PULA_APOS_MS = 1_500L

/**
 * Correção de deriva da IMAGEM (JOTV 1.0.33, item “a imagem acompanha o
 * som”): [errMs] positivo é o som ADIANTADO em relação à imagem — a imagem
 * ACELERA para alcançar (sinal invertido do mecanismo antigo, em que o som
 * é que seguia a imagem). Até 4% de correção, em degraus de 0,005, em cima
 * da velocidade base escolhida pelo usuário. null quando a diferença passa
 * de [SOM_PULA_APOS_MS] — aí o som pula direto em vez de a imagem ficar
 * acelerando demais. Zona morta de 25 ms (corrigir ruído de medição não).
 */
internal fun seguirSom(errMs: Long, speed: Float): Float? {
    if (abs(errMs) > SOM_PULA_APOS_MS) return null
    if (abs(errMs) < 25) return speed
    val c = (errMs / 2500f).coerceIn(-0.04f, 0.04f)
    return Math.round(speed * (1 + c) * 200) / 200f
}

/**
 * O vídeo principal é TRANSMISSÃO (HLS/DASH) e não arquivo direto? Mesmo
 * critério do `mediaItemFor` (extensão antes da query). O JOTV 1.0.33 só
 * desliga a faixa de áudio do vídeo em ARQUIVO DIRETO (MKV, MP4 e
 * parecidos); em transmissão o som do vídeo segue só mudo por volume, como
 * antes — mexer em faixa de HLS/DASH troca variante/perfil no meio.
 */
internal fun ehTransmissao(url: String): Boolean {
    // Sufixo Kodi `|Header=...` sai antes de checar (mesmo cuidado do
    // mediaItemFor) — um HLS com sufixo não vira "arquivo direto".
    val p = url.substringBefore('|').substringBefore('?').substringBefore('#').lowercase()
    return p.endsWith(".m3u8") || p.endsWith(".mpd")
}

/**
 * Desligar a faixa de áudio do VÍDEO principal? (JOTV 1.0.33, lote 11 +
 * correção do review) O critério é o VÍDEO ASSISTIDO — a URL classificada é
 * a do player principal ([com.aotv.app.ui.movies.MoviePlayerScreen] `streamUrl`),
 * NUNCA a da fonte do som externo (são diferentes por construção: o som é
 * outra fonte). Só desliga em arquivo direto; em transmissão (HLS/DASH) o
 * som do vídeo segue só mudo por volume — mexer em faixa de HLS/DASH troca
 * variante/perfil no meio. URL desconhecida/vazia = NÃO desliga (a direção
 * segura: cai no mute por volume de antes).
 */
internal fun desligarAudioDoVideoPara(videoUrl: String?): Boolean {
    val url = videoUrl?.trim().orEmpty()
    if (url.isBlank()) return false
    return !ehTransmissao(splitKodiStreamHeaders(url).first)
}

/**
 * Aviso do JOTV 1.0.33, mostrado quando o “Ajustar sozinho” desiste SEM
 * ter ouvido NENHUM som do vídeo na escuta: a faixa de áudio do vídeo
 * estava reabilitada e mesmo assim não veio PCM — o aparelho não decodifica
 * os dois áudios ao mesmo tempo (um Dolby por vez, passthrough), então não
 * há como comparar; o atraso fica nos botões.
 */
internal const val AVISO_DOIS_AUDIOS =
    "Este aparelho não toca os dois áudios ao mesmo tempo, então não dá para comparar. Ajuste com os botões."

// ── Hear it in your language (Lote 19 item 3, v1.29.0) ────────────────────

/**
 * Posição-alvo do som do celular p/ a posição [tvPositionMs] da TV e o
 * atraso [delaySec] (mesmo sinal do som de outra fonte: + atrasa o som).
 * É o `target()` do [ExtAudioSync] sem player: a TV (CastPlayer) só
 * entrega a posição aproximada do receiver, então o alvo é aproximado e
 * a correção fina da SyncBar faz o resto. Nunca negativo.
 */
internal fun hearItTargetMs(tvPositionMs: Long, delaySec: Double): Long =
    (tvPositionMs - (delaySec * 1000).roundToLong()).coerceAtLeast(0L)

/** Erro do som do celular em relação ao alvo: positivo = som adiantado. */
internal fun hearItDriftMs(audioPositionMs: Long, tvPositionMs: Long, delaySec: Double): Long =
    audioPositionMs - hearItTargetMs(tvPositionMs, delaySec)

/**
 * Fora da faixa que a correção de velocidade cobre no HEAR-IT (±300 ms —
 * teto PRÓPRIO do cast: a posição da TV é aproximada, então pular cedo
 * bate menos): aí o som do celular pula direto p/ o alvo em vez de
 * acelerar ou frear. O teto do som de outra fonte LOCAL é outro
 * ([SOM_PULA_APOS_MS], 1,5 s desde o lote 11).
 */
internal fun hearItNeedsJump(driftMs: Long): Boolean = abs(driftMs) > 300

// ── Legenda externa ───────────────────────────────────────────────────────────

/** Uma fala da legenda, em ms. */
data class SubCue(val start: Long, val end: Long, val text: String)

/**
 * Prefixo da "URL" da legenda importada de arquivo (Lote do remodel
 * v1.44.0 — Frente 1): o arquivo não tem URL — o [selectedSubUrl] do
 * player guarda `imported://<nome do arquivo>` como sentinela e as falas
 * vêm dos bytes guardados na importação (ver o `LaunchedEffect` de
 * `selectedSubUrl` no MoviePlayerScreen). Não é uma URL de rede: nada
 * tenta baixar daqui.
 */
const val IMPORTED_SUB_URL_PREFIX = "imported://"

/** Esta é a sentinela da legenda importada de arquivo (não uma URL de rede)? */
fun isImportedSubUrl(url: String?): Boolean =
    url != null && url.startsWith(IMPORTED_SUB_URL_PREFIX)

private val CUE_TIME = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})""")

/** Lê SRT, VTT ou ASS. Marcação (<i>, {\an8}) sai. */
internal fun parseSubs(body: String): List<SubCue> {
    // ASS (Lote do remodel v1.44.0 — Frente 1): o formato tem seção
    // [Events] e linhas "Dialogue:" — o parser SRT/VTT lia 0 falas em
    // silêncio (ver o GAP no fim de SubtitleLevel2.kt). O despacho é
    // pelo conteúdo, não pela extensão: um .ass baixado também passa a
    // valer pelo mesmo caminho.
    if ("[Events]" in body && "Dialogue:" in body) return parseAssSubs(body)
    val out = mutableListOf<SubCue>()
    for (block in body.replace("\r", "").split(Regex("\n{2,}"))) {
        val lines = block.trim().lines()
        val i = lines.indexOfFirst { CUE_TIME.containsMatchIn(it) }
        if (i < 0) continue
        val g = CUE_TIME.find(lines[i])!!.groupValues
        fun ms(h: String, m: String, s: String, f: String) =
            ((h.ifBlank { "0" }.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.toLong()
        val text = lines.drop(i + 1).joinToString("\n")
            .replace(Regex("<[^>]+>|\\{[^}]*\\}"), "").trim()
        if (text.isNotEmpty()) out += SubCue(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), text)
    }
    return out.sortedBy { it.start }
}

private val ASS_TIME = Regex("""(\d+):(\d{2}):(\d{2})\.(\d{2})""")

/**
 * Lê ASS/SSA (Lote do remodel v1.44.0 — Frente 1): só as linhas
 * `Dialogue:` da seção [Events] viram falas — o resto do arquivo
 * (estilos, fontes embutidas) é ignorado, como o player já faz com a
 * marcação do SRT. `Dialogue:` tem 9 vírgulas separando os 9 primeiros
 * campos (Layer, Start, End, Style, Name, MarginL, MarginR, MarginV,
 * Effect) e o texto é o 10º campo — o texto pode ter vírgula, por isso
 * o split é limitado a 10 partes. Tempo em centésimos (`0:01:02.34`).
 * `\N` vira quebra de linha e `{...}` (posicionamento/estilo) sai.
 */
internal fun parseAssSubs(body: String): List<SubCue> {
    fun ms(m: MatchResult): Long {
        val g = m.groupValues
        val h = g[1].toLongOrNull() ?: 0L
        val min = g[2].toLongOrNull() ?: 0L
        val s = g[3].toLongOrNull() ?: 0L
        val cs = g[4].toLongOrNull() ?: 0L
        return ((h * 60 + min) * 60 + s) * 1000 + cs * 10
    }
    val out = mutableListOf<SubCue>()
    for (raw in body.replace("\r", "").lines()) {
        val line = raw.trim()
        if (!line.startsWith("Dialogue:")) continue
        val fields = line.removePrefix("Dialogue:").split(",", limit = 10)
        if (fields.size < 10) continue
        val start = ASS_TIME.find(fields[1].trim())?.let { ms(it) } ?: continue
        val end = ASS_TIME.find(fields[2].trim())?.let { ms(it) } ?: continue
        if (end <= start) continue
        val text = fields[9]
            .replace("\\N", "\n").replace("\\n", "\n")
            .replace(Regex("\\{[^}]*\\}"), "")
            .replace(Regex("<[^>]+>"), "").trim()
        if (text.isNotEmpty()) out += SubCue(start, end, text)
    }
    return out.sortedBy { it.start }
}

/** Fala na tela no instante [posMs] com a legenda atrasada [delayMs]. Falas sobrepostas se juntam com "\n". */
internal fun cueAt(cues: List<SubCue>, posMs: Long, delayMs: Long): String {
    val t = posMs - delayMs
    return cues.filter { it.start <= t && t <= it.end }.joinToString("\n") { it.text }
}

// ── Som de outra fonte ────────────────────────────────────────────────────────

/**
 * Faz [ext] (um ExoPlayer só de áudio) acompanhar [main] pelo relógio do vídeo.
 *
 * O som sai de [ext] no tempo da imagem menos o atraso. A cada 200 ms compara os dois. Acima
 * de 0,3 s de diferença pula, abaixo muda a velocidade do som em poucos por cento até alinhar.
 * Se o som precisar carregar, a imagem espera ([onHold]). O principal fica mudo depois que
 * o som da outra fonte entra.
 *
 * Hear it (Lote 19 item 3, v1.29.0): [main] é um [Player] qualquer, não só o ExoPlayer
 * local — ao transmitir, o [reanchor] troca a referência p/ o CastPlayer e o som continua
 * no celular, em outro idioma, seguindo a posição da TV. O volume do [main] é guardado
 * antes de silenciar e devolvido na saída (a TV não fica muda p/ sempre nem volta a 100%).
 *
 * Limites honestos do Hear it (a UI diz isso): a posição do CastPlayer é a aproximada
 * que o receiver reporta (atualizada ~1x/s e extrapolada entre leituras), então a
 * sincronia é aproximada — a correção de deriva e o ajuste fino da SyncBar (±10 s)
 * mantêm o som perto, mas não há sample-accuracy entre dois aparelhos. Sem Chromecast
 * (TV com o app AOTV direto), não há canal vivo entre celular e TV: o som de outra
 * fonte só vale no mesmo aparelho — o pareamento celular↔TV é do Lote 22 (remoto).
 */
class ExtAudioSync(
    private var main: Player,
    private val ext: ExoPlayer,
    scope: CoroutineScope,
    delaySec: Double,
    /**
     * JOTV 1.0.33 (lote 11): desligar a FAIXA de áudio do vídeo p/ o aparelho
     * decodificar UM áudio só. Só vale em ARQUIVO DIRETO (a tela decide com
     * [ehTransmissao]) — em HLS/DASH o som do vídeo segue só mudo por volume,
     * como antes. O volume 0f continua como cinto e suspensório.
     */
    private val desligarAudioDoVideo: Boolean = false,
    private val onHold: (Boolean) -> Unit,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private var delayMs = (delaySec * 1000).roundToLong()
    private var ready = false
    private var held = false
    private var dead = false
    private var lastSeekAt = 0L
    // O som leva uns 300 ms para voltar a sair depois de um pulo com a imagem andando. O pulo
    // mira esse tanto à frente, e o valor se ajusta pelo erro medido depois de cada pulo.
    private var lead = 0L
    /** Volume do [main] antes de o som externo entrar (p/ devolver na saída). */
    private var prevVolume = runCatching { main.volume }.getOrDefault(1f)
    // JOTV 1.0.33 (lote 11): a IMAGEM segue o som — a correção de deriva
    // ([seguirSom]) entra POR CIMA da velocidade escolhida pelo usuário.
    // [userSpeed] é a base dele; o listener distingue a velocidade que NÓS
    // aplicamos (com [applyingSpeed] setado) da que o usuário/controlador
    // aplica, p/ não brigar com o controle de velocidade da tela.
    private var userSpeed = runCatching { main.playbackParameters.speed }.getOrDefault(1f)
    private var applyingSpeed = false

    /**
     * Liga/desliga a FAIXA de áudio do vídeo principal. `on = false` é o
     * estado de regime (som externo tocando, um decodificador só); `on = true`
     * reabilita temporariamente — é o que a tela faz durante o “Ajustar
     * sozinho”, porque o tap do PCM do vídeo precisa da faixa decodificando
     * (JOTV: “o som do vídeo só é analisado enquanto o ajuste sozinho compara
     * os dois áudios”). Idempotente e à prova de player sem suporte.
     */
    fun audioDoVideoLigado(on: Boolean) {
        if (!desligarAudioDoVideo || dead) return
        if (!on && !ready) return // só desliga com o som externo de fato tocando
        runCatching {
            main.trackSelectionParameters = main.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, !on)
                .build()
        }
    }

    private fun target() = main.currentPosition - delayMs

    private fun seekExt() {
        ext.seekTo((target() + if (main.isPlaying) lead else 0L).coerceAtLeast(0L))
        lastSeekAt = System.currentTimeMillis()
    }

    private fun hold(on: Boolean) {
        if (held == on) return
        held = on
        main.playWhenReady = !on
        onHold(on)
    }

    private val mainL = object : Player.Listener {
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (ready && (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)) seekExt()
        }

        override fun onPlaybackParametersChanged(params: PlaybackParameters) {
            // Velocidade trocada por fora (controle da tela): vira a nova base.
            if (!applyingSpeed) userSpeed = params.speed
        }
    }

    private val extL = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY && !ready) {
                if (!ext.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
                    fail("Essa fonte não tem som que o aparelho toque. Tente outra.")
                    return
                }
                ready = true
                android.util.Log.i("ExtAudio", "som pronto em ${ext.currentPosition} ms")
                runCatching { main.volume = 0f }
                // JOTV 1.0.33 (lote 11): arquivo direto decodifica um áudio só.
                audioDoVideoLigado(false)
                seekExt()
                hold(false)
                onReady()
            } else if (state == Player.STATE_READY) hold(false)
            else if (state == Player.STATE_BUFFERING && ready && main.playWhenReady) hold(true)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            fail("Não deu para usar o som dessa fonte. Voltou o som original.")
        }
    }

    private val loop: Job

    init {
        main.addListener(mainL)
        ext.addListener(extL)
        ext.seekTo(target().coerceAtLeast(0L))
        ext.playWhenReady = false
        ext.prepare()
        hold(true) // a imagem espera o som entrar
        loop = scope.launch {
            val t0 = System.currentTimeMillis()
            while (isActive && !dead) {
                if (!ready && System.currentTimeMillis() - t0 > 60_000) {
                    fail("Não deu para usar o som dessa fonte. Voltou o som original.")
                    break
                }
                tick()
                delay(200)
            }
        }
    }

    private fun tick() {
        if (!ready) return
        val t = target()
        // Imagem tocando e o som travou carregando depois de um pulo feito com o vídeo parado.
        if (main.isPlaying && !held && ext.playbackState == Player.STATE_BUFFERING) { hold(true); return }
        val play = main.isPlaying && !held && t >= 0
        if (ext.playWhenReady != play) ext.playWhenReady = play
        if (!play) {
            if (t < 0 && ext.currentPosition > 0) ext.seekTo(0)
            return
        }
        if (!ext.isPlaying || System.currentTimeMillis() - lastSeekAt < 1_000) return
        val err = ext.currentPosition - t
        // JOTV 1.0.33 (lote 11): a IMAGEM acompanha o SOM — acelera ou freia
        // de leve ([seguirSom], até 4% sobre a velocidade do usuário), sem
        // cortes no som. O som só PULA quando a diferença passa de 1,5 s
        // ([SOM_PULA_APOS_MS]) — antes o teto era 0,3 s e o som é que
        // acelerava/freava, com pulos audíveis a cada deslize maior.
        val fix = seguirSom(err, userSpeed)
        if (fix == null) {
            // Meio passo por vez, um pulo que caiu em dado já baixado não desfaz
            // o aprendizado. Janela mais larga que o teto do pulo: os pulos agora
            // nascem AQUI (a partir de 1,5 s), então o aprendizado tem de cobri-los.
            if (abs(err) < 10_000) lead = (lead - err / 2).coerceIn(0L, 1_500L)
            android.util.Log.i("ExtAudio", "deriva $err ms, pulando o som com $lead ms de antecipação")
            seekExt()
            return
        }
        // A correção vai no PLAYER DA IMAGEM (era no som, antes). O flag evita
        // que o nosso próprio ajuste seja lido como velocidade nova do usuário.
        if (runCatching { main.playbackParameters.speed }.getOrDefault(1f) != fix) {
            applyingSpeed = true
            runCatching { main.playbackParameters = PlaybackParameters(fix) }
            applyingSpeed = false
        }
    }

    /** Novo atraso. Chamado só depois que a pessoa para de mexer, para não cortar o som a cada toque. */
    fun setDelay(sec: Double) {
        val ms = (sec * 1000).roundToLong()
        if (ms == delayMs) return
        delayMs = ms
        if (ready) seekExt()
    }

    /**
     * Troca o player de referência sem recriar o som (Hear it, Lote 19 item 3):
     * local → CastPlayer ao transmitir, e de volta ao parar de transmitir. O som
     * continua no mesmo [ext]; só a referência de posição muda. O volume do player
     * antigo volta (a TV não fica muda) e o novo é silenciado quando o som já está
     * pronto — a TV mostra só a imagem e o celular toca o áudio do outro idioma.
     * Não mexe no playWhenReady do player antigo: a tela é dona dele (o Cast já
     * pausa o local ao transmitir e o retoma ao parar). Sem efeito se morto ou se
     * o novo é o mesmo de antes.
     */
    fun reanchor(newMain: Player) {
        if (dead || newMain === main) return
        main.removeListener(mainL)
        // Devolve volume E velocidade base E a faixa de áudio ao player antigo.
        runCatching { main.volume = prevVolume }
        runCatching { main.playbackParameters = PlaybackParameters(userSpeed) }
        audioDoVideoLigado(true)
        main = newMain
        prevVolume = runCatching { newMain.volume }.getOrDefault(1f)
        userSpeed = runCatching { newMain.playbackParameters.speed }.getOrDefault(1f)
        newMain.addListener(mainL)
        if (ready) {
            runCatching { newMain.volume = 0f }
            // No caminho de volta (cast → local) o vídeo volta a decodificar
            // um áudio só; no local → cast o CastPlayer pode ignorar (vol. 0
            // da TV já cobre) — tudo sob runCatching.
            audioDoVideoLigado(false)
            seekExt()
            hold(false)
        }
    }

    private fun fail(msg: String) {
        if (dead) return
        android.util.Log.i("ExtAudio", "falhou $msg")
        release()
        onError(msg)
    }

    /** Desliga o som da outra fonte e devolve o som original. */
    fun release() {
        if (dead) return
        // Restaurações ANTES do dead=true (o audioDoVideoLigado não opera morto).
        runCatching { main.volume = prevVolume }
        runCatching { main.playbackParameters = PlaybackParameters(userSpeed) }
        audioDoVideoLigado(true)
        dead = true
        loop.cancel()
        main.removeListener(mainL)
        ext.removeListener(extL)
        runCatching { ext.release() }
        if (held) { held = false; main.playWhenReady = true; onHold(false) }
    }
}
