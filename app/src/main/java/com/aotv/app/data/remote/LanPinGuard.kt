package com.aotv.app.data.remote

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PIN e bloqueio por tentativas dos servidores temporários da LAN:
 * [RemoteControlServer], [com.aotv.app.data.backup.BackupWifiServer] e [KeysQrServer].
 *
 * Por que existe: esses servidores escutam em `0.0.0.0` e o PIN era a única
 * barreira para baixar o backup, trocar chaves e mandar instalar addons. O PIN
 * tinha 4 dígitos, vinha de `kotlin.random.Random` e não havia limite de
 * tentativas: qualquer aparelho da mesma rede testava as 10 mil combinações
 * por força bruta.
 *
 * Regras:
 * - PIN novo de [PIN_LENGTH] dígitos, gerado com [SecureRandom], a cada servidor.
 * - Só conta como tentativa um PIN *enviado e errado*. Requisição sem PIN (ou
 *   com o campo vazio) leva 403, mas não conta: o navegador pede `/favicon.ico`
 *   sozinho e a página do controle remoto tem links com `?pin=` vazio — nada
 *   disso pode trancar quem está só abrindo a página.
 * - [MAX_FAILURES_BEFORE_COOLDOWN] erros seguidos → [COOLDOWN_MS] de espera. Na
 *   espera todo PIN é recusado, até o certo (senão o atacante continuaria
 *   testando e saberia que acertou).
 * - [MAX_TOTAL_FAILURES] erros no total → trava até a tela ser fechada e aberta
 *   de novo (o que gera outro PIN).
 * - Comparação em tempo constante.
 *
 * Não depende de Android nem do NanoHTTPD: roda na JVM (ver `LanPinGuardTest`).
 * A parte HTTP (resposta 429/403) fica em `LanPinHttp.kt`.
 */
class LanPinGuard(
    /** PIN esperado. */
    val pin: String,
    private val maxFailuresBeforeCooldown: Int = MAX_FAILURES_BEFORE_COOLDOWN,
    private val cooldownMs: Long = COOLDOWN_MS,
    private val maxTotalFailures: Int = MAX_TOTAL_FAILURES,
    /** Relógio em ms. Padrão: monotônico (mudar a hora do aparelho não destrava). */
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    /** Resultado de conferir um PIN. */
    enum class Verdict {
        /** PIN certo. */
        OK,

        /** PIN enviado e errado (conta como tentativa). */
        WRONG,

        /** Nenhum PIN (ou vazio): recusa sem contar tentativa. */
        MISSING,

        /** Em espera ou travado: recusa tudo, até o PIN certo. */
        LOCKED,
    }

    private var consecutiveFailures = 0
    private var totalFailures = 0
    private var cooldownActive = false
    private var cooldownEndsAtMs = 0L

    /** true se o servidor está em espera ou travado de vez. */
    @Synchronized
    fun isLocked(): Boolean = lockedNow()

    /**
     * Segundos até acabar a espera. 0 quando não há bloqueio ou quando o
     * bloqueio é definitivo (só fechar e abrir a tela de novo resolve).
     */
    @Synchronized
    fun retryAfterSeconds(): Int {
        if (totalFailures >= maxTotalFailures || !lockedNow()) return 0
        val left = cooldownEndsAtMs - nowMs()
        return if (left <= 0L) 0 else ((left + 999L) / 1000L).toInt()
    }

    /** Confere o PIN recebido e atualiza os contadores de erro. */
    @Synchronized
    fun check(candidate: String?): Verdict {
        if (lockedNow()) return Verdict.LOCKED
        if (candidate.isNullOrEmpty()) return Verdict.MISSING
        if (constantTimeEquals(candidate, pin)) {
            consecutiveFailures = 0
            return Verdict.OK
        }
        consecutiveFailures++
        totalFailures++
        if (consecutiveFailures >= maxFailuresBeforeCooldown) {
            consecutiveFailures = 0
            cooldownActive = true
            cooldownEndsAtMs = nowMs() + cooldownMs
        }
        return Verdict.WRONG
    }

    private fun lockedNow(): Boolean {
        if (totalFailures >= maxTotalFailures) return true
        if (cooldownActive) {
            // Diferença (e não "agora < fim") p/ não depender da origem do relógio.
            if (nowMs() - cooldownEndsAtMs < 0L) return true
            cooldownActive = false
        }
        return false
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        /** Tamanho do PIN que os servidores geram. */
        const val PIN_LENGTH = 6

        /**
         * Limites do campo de PIN nos clientes (telas que digitam o PIN do
         * outro aparelho). O mínimo de 4 mantém a conversa com versões antigas
         * do app, que ainda mostram PIN de 4 dígitos.
         */
        const val PIN_INPUT_MIN = 4
        const val PIN_INPUT_MAX = 8

        /** Erros seguidos que disparam a espera. */
        const val MAX_FAILURES_BEFORE_COOLDOWN = 5

        /** Duração da espera. */
        const val COOLDOWN_MS = 60_000L

        /** Erros no total que travam o servidor até a tela ser reaberta. */
        const val MAX_TOTAL_FAILURES = 20

        /** PIN numérico aleatório; zeros à esquerda valem. */
        fun newPin(length: Int = PIN_LENGTH, random: SecureRandom = SecureRandom()): String {
            require(length > 0) { "O PIN precisa de ao menos 1 dígito." }
            val sb = StringBuilder(length)
            repeat(length) { sb.append(random.nextInt(10)) }
            return sb.toString()
        }

        /** Guarda com um PIN recém-gerado. */
        fun withNewPin(): LanPinGuard = LanPinGuard(newPin())
    }
}
