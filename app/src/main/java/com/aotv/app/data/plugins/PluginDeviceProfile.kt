package com.aotv.app.data.plugins

/**
 * Perfil de desempenho do aparelho p/ os plugins (Frente 4 — JOTV 1.0.28,
 * item 4.2, v1.52.0).
 *
 * Requisito do item: "prazo e uso de CPU se ajustam à velocidade do aparelho".
 * No JOTV o isolamento é por worker WASM com terminate(); aqui o runtime é
 * nativo (QuickJS), então a adaptação é feita em duas alavancas:
 *
 * - PRAZO: o timeout configurado (30–180 s) é multiplicado por um fator do
 *   aparelho — um telefone fraco tem menos CPU por plugin e precisa de mais
 *   tempo p/ o mesmo trabalho; um aparelho rápido mantém o valor configurado.
 * - CPU: a concorrência PADRÃO (quantos plugins rodam ao mesmo tempo) é menor
 *   em aparelho fraco — cada motor aberto custa RAM + CPU. Só o default se
 *   adapta: se o usuário escolheu um valor nas Configurações, a escolha dele
 *   vence (a pref só é escrita quando o usuário muda).
 *
 * A medição é feita sem Context, pelo Runtime: núcleos disponíveis e o teto
 * de heap do app (proxy honesto de classe do aparelho — aparelhos de entrada
 * têm heap de 128–256 MB, intermediários 256 MB, topo de linha 512 MB+).
 * Nada é inventado: o que não dá p/ medir não entra no cálculo.
 */
object PluginDeviceProfile {

    /** Núcleos disponíveis (mínimo 1 — nunca 0 em VM estranha). */
    val cores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    /** Teto de heap do app (proxy de classe do aparelho). */
    private val heapBytes: Long = runCatching { Runtime.getRuntime().maxMemory() }.getOrDefault(0L)

    /** Aparelho de entrada: poucos núcleos ou heap baixo. */
    val isLowEnd: Boolean = cores <= 4 || (heapBytes > 0 && heapBytes <= 192L * 1024L * 1024L)

    /** Intermediário: nem entrada, nem topo de linha. */
    val isMidEnd: Boolean = !isLowEnd && cores <= 6

    /**
     * Fator multiplicador do prazo de cada execução de plugin. Aparelho fraco
     * ganha mais tempo (o mesmo provider pode demorar o dobro nele); aparelho
     * rápido mantém o valor configurado (fator 1,0).
     */
    fun timeoutFactor(): Double = when {
        isLowEnd -> 1.5
        isMidEnd -> 1.25
        else -> 1.0
    }

    /**
     * Concorrência PADRÃO de plugins (quantos motores abertos ao mesmo tempo).
     * Aparelho fraco: menos motores simultâneos (cada runtime QuickJS custa
     * RAM + uma thread dedicada). É só o default da pref — a escolha explícita
     * do usuário nas Configurações sempre vence.
     */
    fun defaultConcurrency(): Int = when {
        isLowEnd -> 4
        isMidEnd -> 8
        else -> 10
    }
}
