package com.aotv.app.ui.movies

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * JOTV 1.0.29 (N2, lote v1.53.0) — "Ajustar sozinho": sincronia automática do
 * SOM DE OUTRA FONTE por comparação de PICOS de música/efeitos.
 *
 * Como funciona (mesmo espírito do PlayerAutoSync de legenda, que mede falas;
 * aqui a fala da dublagem é DIFERENTE da original e fica de fora da conta —
 * o que os dois áudios têm EM COMUM é a trilha e os efeitos):
 *
 * 1. Um "tap" de PCM em cada lado: o áudio da fonte ATUAL (imagem) e o da
 *    fonte EXTERNA (som). O tap recebe os bytes ANTES do atraso — é conteúdo
 *    no tempo da MÍDIA, não afetado pelo delay atual ([AudioDelayProcessor].
 *    queueInput entrega os bytes que entraram).
 * 2. Cada tap alimenta um ENVELOPE RMS em janelas de 100 ms (10 Hz), indexado
 *    pelo relógio da parede ([AudioEnvelopeTrack]).
 * 3. A correlação cruzada dos envelopes dá o atraso L entre os dois áudios
 *    (ext[t] ≈ main[t − L]) e a confiança (pico nítido da correlação).
 * 4. Com o delay atual D e o lag L, o delay certo é **D_novo = D − L**
 *    (o offset intrínseco da dublagem é d = D − L; a barra manual só mexe em D).
 *    Faixa válida: ±10 s ([OWN_AUDIO_DELAY_MIN_SEC]..[OWN_AUDIO_DELAY_MAX_SEC]).
 * 5. SÓ APLICA COM CERTEZA: correlação alta, pico nítido (destaca dos vizinhos),
 *    pelo menos 30 s de sobreposição ativa (os dois tocando) e lag ESTÁVEL
 *    (a metade inicial e a final da janela medem o MESMO lag — dublagem em
 *    velocidade diferente do original, cortes no meio ou 25 contra 24 quadros
 *    dá lag que anda → rejeita e o ajuste manual continua valendo).
 *
 * Tolerância ao corte no começo da dublada: o corte é um offset fixo — entra
 * no próprio d que o passo 4 mede. Onde os dois áudios se sobrepõem (trilha),
 * a correlação continua achando o L correto.
 */

/** Faixa de lag que a correlação varre (±60 s, degrau de 100 ms = 10 Hz). */
private const val LAG_RANGE_SEC = 60.0

/** Sobreposição mínima ATIVA (os dois com som) p/ aceitar a medição. */
private const val MIN_OVERLAP_SEC = 30.0

/** Correlação mínima no pico p/ aplicar. */
private const val MIN_PEAK_CORR = 0.75

/** O pico precisa destacar dos vizinhos imediatos (pico nítido, não platô ruído). */
private const val MIN_PEAK_PROMINENCE = 1.15

/** Lag precisa ser ESTÁVEL: metades da janela discordam no máximo 200 ms. */
private const val MAX_HALF_DRIFT_SEC = 0.2

/** Reavalia a cada 2 s enquanto ouve. */
private const val CHECK_EVERY_MS = 2_000L

/** Janela de envelopes guardada (3 min) — o trimming joga fora o resto. */
private const val KEEP_MS = 3 * 60_000L

/**
 * Envelope RMS de um áudio em buckets de 100 ms (10 Hz) indexados pelo
 * relógio da parede. [feed] é chamado pelo tap do processador de áudio
 * (thread do ExoPlayer); a leitura ([snapshot]/[trim]) é da coroutine do
 * ajuste. Thread-safe por lock; os buckets guardam rms² somado + contagem
 * (a média quadrática do bucket, sem precisar de bytes alinhados).
 */
class AudioEnvelopeTrack {
    private val lock = Any()
    private var accSq = 0.0
    private var accN = 0
    private var curBucket = -1L
    private val buckets = LinkedHashMap<Long, Double>() // bucketIndex → rms

    /** RMS médio do bucket fechado, ou null. */
    fun snapshot(): Map<Long, Double> = synchronized(lock) { buckets.toMap() }

    /**
     * Consome um pedaço de PCM (16 bits little-endian; outros formatos são
     * ignorados sem erro — o tap é diagnóstico, nunca pode quebrar o som).
     */
    fun feed(bytes: ByteArray) {
        val nowBucket = System.currentTimeMillis() / 100
        var sumSq = 0.0
        var n = 0
        var i = 0
        val end = bytes.size - 1
        // PCM 16-bit LE: pares de bytes. Interlaced com todos os canais —
        // para RMS de pico/energia tanto faz, a trilha domina todos.
        while (i < end) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            sumSq += (sample * sample).toDouble()
            n++
            i += 2
        }
        if (n == 0) return
        synchronized(lock) {
            if (curBucket != nowBucket) {
                // Fecha o bucket anterior com o rms acumulado.
                if (curBucket >= 0 && accN > 0) buckets[curBucket] = sqrt(accSq / accN)
                curBucket = nowBucket
                accSq = 0.0
                accN = 0
                trimLocked(nowBucket)
            }
            accSq += sumSq
            accN += n
        }
    }

    /** Joga fora buckets mais velhos que a janela útil. */
    private fun trimLocked(nowBucket: Long) {
        val floor = nowBucket - KEEP_MS / 100
        buckets.keys.removeAll { it < floor }
    }

    /** Segundos de sobreposição com a OUTRA trilha na janela (os dois com som). */
    fun overlapSec(other: AudioEnvelopeTrack): Double {
        val a = snapshot()
        val b = other.snapshot()
        val common = a.keys.intersect(b.keys)
        return common.size * 0.1
    }
}

/** Resultado de uma rodada de medição. */
data class AutoAudioSyncEstimate(
    /** Delay NOVO a aplicar (D − L), já na faixa ±10 s. */
    val newDelaySec: Double,
    /** Lag medido L, em segundos (ext atrasa L em relação ao main). */
    val lagSec: Double,
    /** Correlação do pico (0..1). */
    val peakCorr: Double,
    /** Sobreposição ativa usada, em segundos. */
    val overlapSec: Double,
)

object AudioAutoSync {
    /**
     * Uma rodada: correlaciona [main] (imagem/som atual) com [ext] (som de
     * outra fonte) e devolve o delay novo — null quando NÃO tem certeza
     * (sem sobreposição, correlação fraca, pico chapado ou lag instável).
     * [currentDelaySec] é o delay em vigor agora (o D da fórmula D_novo = D − L).
     */
    fun estimate(
        main: AudioEnvelopeTrack,
        ext: AudioEnvelopeTrack,
        currentDelaySec: Double,
    ): AutoAudioSyncEstimate? {
        val a = main.snapshot() // buckets do som da fonte atual
        val b = ext.snapshot()  // buckets do som externo
        if (a.isEmpty() || b.isEmpty()) return null
        val step = 0.1
        val maxLagSteps = (LAG_RANGE_SEC / step).toInt()
        val best = DoubleArray(maxLagSteps * 2 + 1)
        val overlapCounts = DoubleArray(maxLagSteps * 2 + 1)
        // Correlação cruzada de envelopes NORMALIZADOS (por passo de lag,
        // normaliza pelos módulos dos dois vetores da janela — correlação
        // de Pearson sem média subtraída, robusta p/ picos de energia).
        for (k in best.indices) {
            val lagSteps = k - maxLagSteps
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            var cnt = 0
            for ((tb, vb) in b) {
                val ta = tb + lagSteps
                val va = a[ta] ?: continue
                dot += va * vb
                na += va * va
                nb += vb * vb
                cnt++
            }
            if (cnt < MIN_OVERLAP_SEC / step) continue
            best[k] = if (na > 0 && nb > 0) dot / sqrt(na * nb) else 0.0
            overlapCounts[k] = cnt * step
        }
        var bestK = -1
        var bestV = 0.0
        for (k in best.indices) if (best[k] > bestV) { bestV = best[k]; bestK = k }
        if (bestK < 0 || bestV < MIN_PEAK_CORR) return null
        // Pico nítido: compara com os vizinhos imediatos (não pode ser platô).
        val left = best.getOrElse(bestK - 1) { 0.0 }
        val right = best.getOrElse(bestK + 1) { 0.0 }
        val neighborhood = maxOf(left, right)
        if (neighborhood <= 0.0 || bestV / neighborhood < MIN_PEAK_PROMINENCE) return null
        // Lag ESTÁVEL: correlaciona as metades do tempo separadamente.
        val lagSec = (bestK - maxLagSteps) * step
        val firstHalf = bestLag(main, ext, lagSec, firstHalf = true)
        val secondHalf = bestLag(main, ext, lagSec, firstHalf = false)
        if (firstHalf == null || secondHalf == null) return null
        if (abs(firstHalf - secondHalf) > MAX_HALF_DRIFT_SEC) return null
        val newDelay = currentDelaySec - lagSec
        if (abs(newDelay) > OWN_AUDIO_DELAY_MAX_SEC) return null
        return AutoAudioSyncEstimate(
            newDelaySec = newDelay.coerceIn(OWN_AUDIO_DELAY_MIN_SEC, OWN_AUDIO_DELAY_MAX_SEC),
            lagSec = lagSec,
            peakCorr = bestV,
            overlapSec = overlapCounts[bestK],
        )
    }

    /**
     * Recalcula o melhor lag só na PRIMEIRA ou SEGUNDA metade da janela —
     * dublagem em velocidade diferente (25 vs 24 fps) dá lag que anda; o
     * ajuste manual é o caminho certo nesses casos.
     */
    private fun bestLag(main: AudioEnvelopeTrack, ext: AudioEnvelopeTrack, nearSec: Double, firstHalf: Boolean): Double? {
        val a = main.snapshot()
        val b = ext.snapshot()
        if (a.isEmpty() || b.isEmpty()) return null
        val nowBucket = System.currentTimeMillis() / 100
        val lo = nowBucket - KEEP_MS / 100
        val hi = nowBucket
        val mid = lo + (hi - lo) / 2
        val step = 0.1
        val maxLagSteps = (LAG_RANGE_SEC / step).toInt()
        var bestV = 0.0
        var bestLag: Double? = null
        for (k in -maxLagSteps..maxLagSteps) {
            val lagSteps = k
            var dot = 0.0; var na = 0.0; var nb = 0.0; var cnt = 0
            for ((tb, vb) in b) {
                val inHalf = if (firstHalf) tb in lo until mid else tb >= mid
                if (!inHalf) continue
                val va = a[tb + lagSteps] ?: continue
                dot += va * vb; na += va * va; nb += vb * vb; cnt++
            }
            if (cnt < (MIN_OVERLAP_SEC / 2) / step) continue
            if (na <= 0 || nb <= 0) continue
            val corr = dot / sqrt(na * nb)
            if (corr > bestV) { bestV = corr; bestLag = k * step }
        }
        return bestLag
    }
}

/**
 * Controle da sessão de escuta (modelo do PlayerAutoSync de legenda):
 * a coroutine reavalia a cada 2 s, aplica no primeiro resultado CERTO e
 * avisa quando desiste depois de [MAX_LISTEN_MS] ouvindo.
 */
private const val MAX_LISTEN_MS = 120_000L

fun launchAudioAutoSync(
    scope: kotlinx.coroutines.CoroutineScope,
    main: AudioEnvelopeTrack,
    ext: AudioEnvelopeTrack,
    currentDelaySec: () -> Double,
    applyDelay: (Double) -> Unit,
    onStatus: (String) -> Unit,
    onFinish: (AutoAudioSyncEstimate?) -> Unit,
): Job = scope.launch {
    onStatus("Ouvindo os dois áudios…")
    val t0 = System.currentTimeMillis()
    while (System.currentTimeMillis() - t0 < MAX_LISTEN_MS) {
        delay(CHECK_EVERY_MS)
        // A correlação é matemática pesada (até ~1200 lags × buckets) —
        // fora da Main.
        val est = withContext(Dispatchers.Default) { AudioAutoSync.estimate(main, ext, currentDelaySec()) }
        if (est != null) {
            applyDelay(est.newDelaySec)
            onFinish(est)
            return@launch
        }
    }
    onFinish(null)
}
