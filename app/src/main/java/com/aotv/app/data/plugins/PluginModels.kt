package com.aotv.app.data.plugins

/**
 * Metadados de um repositório de plugins do Nuvio (o manifest.json).
 * O manifest do repo do Davi tem "name", "version" e "scrapers": cada scraper
 * traz id, name, description, version, author, supportedTypes ["movie"/"tv"],
 * filename (caminho relativo ao manifest, ex. "providers/fshd.js") e enabled.
 */
data class PluginRepoManifest(
    val name: String,
    val version: String,
    val scrapers: List<PluginScraperMeta>,
)

data class PluginScraperMeta(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String = "",
    val author: String = "",
    val supportedTypes: List<String> = listOf("movie", "tv"),
    val filename: String,
    val enabled: Boolean = true,
    val contentLanguage: String = "",
)

/** Repositório instalado (a URL do manifest + nome/versão lidos dele). */
data class PluginRepo(
    val url: String,
    val name: String = "",
    val version: String = "",
    /** Última atualização dos códigos desse repo (ms desde epoch). Refresh a cada 6h. */
    val updatedAt: Long = 0L,
    /** Pausado: os plugins dele não rodam nas fontes (igual a pausar o repositório no JOTV). */
    val enabled: Boolean = true,
)

/**
 * Plugin instalado. O código JS fica em filesDir/plugin-code/<id>.js (com SHA256
 * guardado aqui); os cookies ficam em filesDir/plugin-cookies/<id>.json.
 * As configurações do plugin (onSettings) ficam em PlatformPrefs.pluginSettings.
 */
data class InstalledPlugin(
    val id: String,
    val name: String,
    val repoUrl: String,
    val version: String = "",
    val enabled: Boolean = true,
    val sha256: String = "",
    val updatedAt: Long = 0L,
    /** Tipos que o scraper atende, do manifest ("movie" e/ou "tv"). */
    val supportedTypes: List<String> = listOf("movie", "tv"),
)

/** Um descritor de configuração devolvido por onSettings() do plugin. */
data class PluginSettingDescriptor(
    val type: String, // "header" | "select" | "toggle" | "text"
    val key: String = "",
    val label: String = "",
    val options: List<PluginSettingOption> = emptyList(),
    val defaultValue: Any? = null,
)

data class PluginSettingOption(
    val label: String,
    val value: String,
)

/** Stream cru devolvido por getStreams(), antes de normalizar p/ StremioStream. */
data class PluginStreamRaw(
    val url: String,
    val title: String = "",
    val label: String = "",
)

/** Resultado de um restore de backup: quantos repos voltaram, quantos falharam e quantos plugins tiveram o estado aplicado. */
data class PluginRestoreResult(
    val reposOk: Int,
    val reposFail: Int,
    val pluginsOk: Int,
)

/**
 * Último resultado de uma execução de plugin (diagnóstico visível na tela de
 * Plugins — sem ele, uma falha só aparece no logcat, que o usuário não vê).
 */
data class PluginLastRun(
    /** "ok" | "empty" | "timeout" | "error". */
    val status: String,
    /** Quantos streams a execução devolveu (0 quando falhou). */
    val streams: Int = 0,
    /** Duração da execução em ms. */
    val millis: Long = 0L,
    /** Quando terminou (ms desde epoch). */
    val at: Long = 0L,
    /** Detalhe curto: mensagem do erro, ou "fetch: <status> · <duração>s" em ok/empty. */
    val detail: String = "",
)

/**
 * Frente 4 (item 4.5, v1.52.0): motivo LEGÍVEL de uma falha de rede, p/ o
 * usuário saber o que aconteceu em vez de "falhou (0) — sem resposta".
 *
 * Funciona nos dois caminhos que o erro chega:
 *  - Exceção Kotlin real (OkHttp/Java): casa a CLASSE na cadeia de causas.
 *  - Erro vindo do JS do plugin: a mensagem é texto — casa pelas frases
 *    conhecidas do OkHttp/Java que aparecem dentro dela.
 *
 * null = sem motivo reconhecido (quem chama mostra a mensagem original).
 */
fun networkErrorReason(t: Throwable?): String? {
    if (t == null) return null
    // Cadeia inteira: mensagem + nome da classe de cada elo (até 6 níveis).
    val chain = generateSequence(t) { it.cause }.take(6)
        .joinToString(" | ") { e -> "${e.javaClass.simpleName} ${e.message ?: ""}" }
    return when {
        chain.contains("UnknownHostException", true) || chain.contains("Unable to resolve host", true) ->
            "domínio inexistente (DNS não resolveu o endereço)"
        chain.contains("SSLPeerUnverifiedException", true) || chain.contains("SSLException", true) ||
            chain.contains("certificate", true) || chain.contains("SSLHandshake", true) ||
            chain.contains("Trust anchor", true) ->
            "certificado TLS inválido ou recusado pelo servidor"
        chain.contains("SocketTimeoutException", true) || chain.contains("timed out", true) ||
            chain.contains("timeout", true) ->
            "prazo estourado (o servidor não respondeu a tempo)"
        chain.contains("ConnectException", true) || chain.contains("ECONNREFUSED", true) ||
            chain.contains("failed to connect", true) ->
            "o servidor recusou a conexão"
        chain.contains("cleartext", true) || chain.contains("CleartextNotAllowed", true) ->
            "HTTP puro bloqueado pelo Android (cleartext) — o endereço precisa ser https"
        else -> null
    }
}
