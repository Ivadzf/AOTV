package com.aotv.app.data.debrid

/** Serviços de debrid aceitos. [device] diz se dá para entrar com código, sem colar chave. */
enum class DebridProvider(
    val id: String,
    val label: String,
    val short: String,
    val keyPage: String,
    val device: Boolean,
) {
    REAL_DEBRID("realdebrid", "Real-Debrid", "RD", "https://real-debrid.com/apitoken", true),
    TORBOX("torbox", "TorBox", "TB", "https://torbox.app/settings", true),
    PREMIUMIZE("premiumize", "Premiumize", "PM", "https://www.premiumize.me/account", false),
    /** Lote 10 (v1.20.0): só chave da API, sem login por código. */
    ALL_DEBRID("alldebrid", "AllDebrid", "AD", "https://alldebrid.com/apikeys", false);

    companion object {
        fun of(id: String?): DebridProvider? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Conta conectada. [refresh], [clientId] e [clientSecret] só existem no login por código do
 * Real-Debrid, que dá um token de algumas horas. Chave colada não expira ([expiresAt] 0).
 */
data class DebridAccount(
    val provider: DebridProvider,
    val token: String,
    val user: String = "",
    /** Fim do premium em epoch ms. 0 quando o serviço não informou. */
    val premiumUntil: Long = 0L,
    val refresh: String = "",
    val clientId: String = "",
    val clientSecret: String = "",
    val expiresAt: Long = 0L,
)

/** Código para entrar pelo site do serviço. */
data class DeviceCode(
    val provider: DebridProvider,
    val deviceCode: String,
    val userCode: String,
    /** Endereço que o QR e o botão abrem (já leva o código quando o serviço deixa). */
    val verifyUrl: String,
    val intervalSec: Int,
    val expiresAt: Long,
    /** Página curta para digitar o código à mão. */
    val manualUrl: String = verifyUrl,
)

sealed interface DevicePoll {
    data object Pending : DevicePoll
    data class Done(val account: DebridAccount) : DevicePoll
    data object Expired : DevicePoll
    data class Failed(val message: String) : DevicePoll
}

/** Resultado de transformar um torrent em link direto. */
sealed interface DebridResolve {
    data class Ok(val url: String, val provider: DebridProvider) : DebridResolve
    /** O serviço não tem o arquivo pronto. Quem chama toca por P2P ou passa para outra fonte. */
    data object NotCached : DebridResolve
    data object NoAccount : DebridResolve
    data class Failed(val message: String) : DebridResolve
}

/**
 * Resultado de mandar um torrent NÃO-cacheado para baixar no serviço (Lote 10,
 * v1.20.0). O download fica na conta da pessoa, no site do serviço — o app só
 * avisa que entrou na fila; não há progresso aqui.
 */
sealed interface DebridSend {
    /** Entrou na fila do serviço. [label] é o nome que o serviço deu ao torrent. */
    data class Queued(val label: String) : DebridSend
    data class Failed(val message: String) : DebridSend
}

/**
 * Arquivo da NUVEM do debrid (CinemaOS 6, lote v1.54.0): o que já está na conta
 * do serviço, listado como biblioteca tocável — não é a folha de fontes de um
 * título. Pastas entram com [isFolder] e se navegam por [key]; arquivos tocam
 * por [link] (Premiumize, que já entrega o link na listagem) ou por
 * [torrentId]+[fileId] (TorBox — o link do `requestdl` se pede na hora de
 * tocar, ver [DebridService.cloudPlayLink]).
 *
 * Honestidade do porte: o CinemaOS lista Premiumize e TorBox. O Real-Debrid e
 * o AllDebrid ficam FORA (o porte não os cita; o RD ainda não tem listagem de
 * nuvem que caiba aqui) — ver a recusa em [DebridService.cloudFiles].
 */
data class CloudFile(
    val provider: DebridProvider,
    /** Chave de navegação da entrada (ver [CloudKeys]): pasta ou arquivo. */
    val key: String,
    val name: String,
    /** Tamanho em bytes. 0 quando o serviço não informou. */
    val sizeBytes: Long = 0L,
    /** Link direto pronto. Vazio = resolver na hora de tocar (TorBox). */
    val link: String = "",
    val isFolder: Boolean = false,
    /** Só TorBox: torrent e arquivo dentro dele, p/ o requestdl no play. */
    val torrentId: String = "",
    val fileId: String = "",
)

/**
 * Chaves de navegação da nuvem (strings puras, testáveis sem rede):
 * raiz = ""; pasta do Premiumize = "pm:<folderId>"; torrent do TorBox
 * (pasta) = "tb:<torrentId>"; arquivo do TorBox = "tbf:<torrentId>:<fileId>".
 */
object CloudKeys {
    fun folder(provider: DebridProvider, id: String): String =
        (if (provider == DebridProvider.TORBOX) "tb:" else "pm:") + id

    fun torboxFile(torrentId: String, fileId: String): String = "tbf:$torrentId:$fileId"

    /** true quando a chave é uma pasta navegável (não raiz, não arquivo do TorBox). */
    fun isFolderKey(key: String): Boolean = key.startsWith("pm:") || key.startsWith("tb:")

    /** Id do serviço dentro da chave de pasta ("pm:12" → "12"). Chave estranha → null. */
    fun folderId(key: String): String? = when {
        key.startsWith("pm:") -> key.removePrefix("pm:").takeIf { it.isNotBlank() }
        key.startsWith("tb:") -> key.removePrefix("tb:").takeIf { it.isNotBlank() }
        else -> null
    }

    /** Decanta uma chave "tbf:<torrentId>:<fileId>". Outra chave → null. */
    fun torboxFileIds(key: String): Pair<String, String>? {
        if (!key.startsWith("tbf:")) return null
        val rest = key.removePrefix("tbf:")
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep == rest.length - 1) return null
        return rest.substring(0, sep) to rest.substring(sep + 1)
    }
}

/** Ajustes do debrid (do aparelho, valem para todos os perfis). */
data class DebridSettings(
    /** Usa o debrid nas fontes de torrent. */
    val enabled: Boolean = true,
    /** Serviço usado quando há mais de um conectado. Vazio = o primeiro. */
    val preferred: String = "",
    /** Esconde o torrent que o serviço disse que não tem pronto (sem isso ele toca por P2P). */
    val hideUncached: Boolean = false,
)
