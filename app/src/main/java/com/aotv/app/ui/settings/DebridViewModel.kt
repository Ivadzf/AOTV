package com.aotv.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aotv.app.data.debrid.CloudFile
import com.aotv.app.data.debrid.CloudKeys
import com.aotv.app.data.debrid.DebridAccount
import com.aotv.app.data.debrid.DebridProvider
import com.aotv.app.data.debrid.DebridSend
import com.aotv.app.data.debrid.DebridService
import com.aotv.app.data.debrid.DebridSettings
import com.aotv.app.data.debrid.DeviceCode
import com.aotv.app.data.debrid.DevicePoll
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DebridViewModel @Inject constructor(
    private val debrid: DebridService,
    // CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid (pref global).
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
) : ViewModel() {

    data class Ui(
        val accounts: List<DebridAccount> = emptyList(),
        val settings: DebridSettings = DebridSettings(),
        /** Serviço com conexão em andamento (botão girando e travado). */
        val busy: DebridProvider? = null,
        val error: String? = null,
        val device: DeviceCode? = null,
        val message: String? = null,
        // Nuvem do debrid (CinemaOS 6, lote v1.54.0): pasta aberta (vazio =
        // raiz), o que ela tem, carregando e recusa honesta. O caminho guarda
        // (chave, nome) de cada pasta — subir reabre a chave anterior.
        val cloudKey: String = "",
        val cloudPath: List<Pair<String, String>> = emptyList(),
        val cloudFiles: List<CloudFile> = emptyList(),
        val cloudLoading: Boolean = false,
        val cloudError: String? = null,
        // CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid.
        val nameTemplate: String = "",
    ) {
        /** true quando a conta em uso tem nuvem listável (TorBox/Premiumize). */
        val cloudSupported: Boolean
            get() = active?.let { it.provider == DebridProvider.TORBOX || it.provider == DebridProvider.PREMIUMIZE } == true
        val active: DebridAccount? get() =
            if (!settings.enabled) null else accounts.firstOrNull { it.provider.id == settings.preferred } ?: accounts.firstOrNull()
    }

    private val local = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = combine(local, debrid.accounts, debrid.settings) { l, a, s -> l.copy(accounts = a, settings = s) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Ui())

    private var polling: Job? = null

    init {
        local.update { it.copy(nameTemplate = runCatching { prefs.debridNameTemplate }.getOrDefault("")) }
        // CinemaOS 6 (correção do review do lote 9): a nuvem carrega SOZINHA na
        // 1ª abertura da tela — sem fetch, o texto "Nada na nuvem da conta
        // ainda" aparecia sem nenhum request ter acontecido (mentia).
        if (debrid.active() != null) openCloudFolder("")
        // Conta trocando (conectou, desconectou, preferiu outra): a nuvem
        // antiga é da conta anterior — volta à raiz e recarrega.
        // Correção do review do lote 10: a 1ª CONEXÃO na vida deste
        // ViewModel também tem de carregar sozinha — a tela de Debrid é onde
        // se conecta, e até aqui o coletor só recarregava quando JÁ havia
        // nuvem carregada (chave ou lista não vazia), então conectar a 1ª
        // conta ali mesmo deixava a seção com o texto de vazio sem fetch.
        // O gate `active() != null` é obrigatório: `cloudFiles("")` sem conta
        // falha com motivo, e um coletor sem o gate mostraria erro ao
        // DESCONECTAR (accounts emite, nuvem já zerada).
        viewModelScope.launch {
            debrid.accounts.collect {
                if (debrid.active() == null) return@collect
                val nuncaCarregada = local.value.cloudKey.isBlank() &&
                    local.value.cloudFiles.isEmpty() && !local.value.cloudLoading
                if (local.value.cloudKey.isNotBlank() || local.value.cloudFiles.isNotEmpty() || nuncaCarregada) {
                    openCloudFolder("")
                }
            }
        }
    }

    fun connectKey(p: DebridProvider, key: String) {
        if (local.value.busy != null) return
        local.update { it.copy(busy = p, error = null, message = null) }
        viewModelScope.launch {
            val r = debrid.connectKey(p, key)
            local.update {
                it.copy(
                    busy = null,
                    error = r.exceptionOrNull()?.message,
                    message = r.getOrNull()?.let { a -> "${p.label} conectado" + if (a.user.isNotBlank()) " como ${a.user}" else "" },
                )
            }
        }
    }

    fun startDevice(p: DebridProvider) {
        if (local.value.busy != null) return
        local.update { it.copy(busy = p, error = null, message = null) }
        polling?.cancel()
        polling = viewModelScope.launch {
            val code = debrid.startDevice(p).getOrElse { e ->
                local.update { it.copy(busy = null, error = e.message) }
                return@launch
            }
            local.update { it.copy(device = code) }
            while (true) {
                delay(code.intervalSec * 1000L)
                when (val r = debrid.pollDevice(code)) {
                    DevicePoll.Pending -> continue
                    is DevicePoll.Done -> {
                        local.update {
                            it.copy(busy = null, device = null, message = "${p.label} conectado" + if (r.account.user.isNotBlank()) " como ${r.account.user}" else "")
                        }
                        return@launch
                    }
                    DevicePoll.Expired -> { local.update { it.copy(busy = null, device = null, error = "O código venceu. Peça outro.") }; return@launch }
                    is DevicePoll.Failed -> { local.update { it.copy(busy = null, device = null, error = r.message) }; return@launch }
                }
            }
        }
    }

    fun cancelDevice() {
        polling?.cancel()
        local.update { it.copy(busy = null, device = null) }
    }

    fun disconnect(p: DebridProvider) {
        debrid.disconnect(p)
        local.update { it.copy(message = "${p.label} desconectado", error = null) }
    }

    fun setEnabled(on: Boolean) = debrid.setEnabled(on)
    fun setPreferred(p: DebridProvider) = debrid.setPreferred(p)
    fun setHideUncached(on: Boolean) = debrid.setHideUncached(on)

    /** Manda um magnet que o serviço não tem pronto para baixar na conta. */
    fun sendMagnet(magnet: String) {
        if (magnet.isBlank()) {
            local.update { it.copy(error = "Cole um magnet primeiro") }
            return
        }
        viewModelScope.launch {
            local.update { it.copy(error = null, message = null) }
            when (val r = debrid.sendUncached(magnet.trim())) {
                is DebridSend.Queued -> local.update {
                    it.copy(message = "Na fila do ${debrid.active()?.provider?.label ?: "debrid"}: ${r.label}")
                }
                is DebridSend.Failed -> local.update { it.copy(error = r.message) }
            }
        }
    }

    // ── Nuvem do debrid (CinemaOS 6, lote v1.54.0) ──────────────────────

    /** Abre uma pasta da nuvem (chave vazia = raiz). [nome] entra no caminho de cima. */
    fun openCloudFolder(key: String, nome: String = "") {
        viewModelScope.launch {
            local.update { it.copy(cloudLoading = true, cloudError = null) }
            debrid.cloudFiles(key).fold(
                onSuccess = { files ->
                    local.update { cur ->
                        // Entrou numa pasta: (chave, nome) entra no caminho. Se a
                        // chave JÁ está no caminho (é o caso do "subir", que reabre
                        // a pasta anterior), TRUNCA até ela em vez de empilhar —
                        // senão o caminho cresce ao subir e o próximo "subir"
                        // reabre a pasta da qual o usuário acabou de sair.
                        val caminho = when {
                            key == cur.cloudKey -> cur.cloudPath
                            key.isBlank() -> emptyList()
                            else -> cur.cloudPath.indexOfFirst { it.first == key }.takeIf { it >= 0 }
                                ?.let { idx -> cur.cloudPath.subList(0, idx + 1).toList() }
                                ?: (cur.cloudPath + (key to nome))
                        }
                        cur.copy(
                            cloudKey = key, cloudFiles = files, cloudPath = caminho,
                            cloudLoading = false, cloudError = null,
                        )
                    }
                },
                onFailure = { e ->
                    local.update {
                        it.copy(
                            cloudLoading = false, cloudError = e.message ?: "A nuvem não respondeu agora",
                            cloudFiles = emptyList(),
                            // Raiz que falhou limpa o caminho; pasta que falhou mantém o caminho
                            // (o usuário sobe um nível em vez de recomeçar da raiz).
                            cloudKey = if (key.isBlank()) "" else it.cloudKey,
                        )
                    }
                },
            )
        }
    }

    /** Sobe um nível no caminho da nuvem (raiz quando não há de onde subir). */
    fun cloudUp() {
        val st = local.value
        if (st.cloudPath.size <= 1) openCloudFolder("")
        else openCloudFolder(st.cloudPath[st.cloudPath.size - 2].first)
    }

    /** Toca um arquivo da nuvem: resolve o link (TorBox pede agora) e devolve por callback. */
    fun playCloudFile(file: CloudFile, onPlay: (String, String) -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(cloudLoading = true, cloudError = null) }
            debrid.cloudPlayLink(file).fold(
                onSuccess = { url ->
                    local.update { it.copy(cloudLoading = false) }
                    onPlay(url, file.name)
                },
                onFailure = { e -> local.update { it.copy(cloudLoading = false, cloudError = e.message ?: "Não deu para abrir o arquivo") } },
            )
        }
    }

    /** Recarrega a pasta aberta (o TorBox lista de novo — torrent novo aparece). */
    fun refreshCloud() = openCloudFolder(local.value.cloudKey)

    fun clearCloudError() = local.update { it.copy(cloudError = null) }

    // ── CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid ──────

    /** Salva o modelo do nome (pref global do aparelho; vazio = nome de sempre). */
    fun setNameTemplate(t: String) {
        runCatching { prefs.debridNameTemplate = t }
        local.update { it.copy(nameTemplate = t) }
    }

    fun clearMessage() = local.update { it.copy(error = null, message = null) }
}
