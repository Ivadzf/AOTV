package com.aotv.app.ui.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.live.LiveTvRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * OwnTV item 22 (lote v1.54.0) — tela "Personalizar categorias": os GRUPOS
 * de canais da aba Ao vivo com ocultar/mover/renomear/bloquear + a
 * renomeação em massa com regras e a limpeza automática ([BulkRename]).
 *
 * Os grupos vêm da lista de exibição do repositório (com os nomes/números/
 * grupos próprios do "Gerenciar canais" já aplicados) — o mesmo cálculo da
 * aba ([LiveTvViewModel.groupsOf]/[groupNames]), então o que se personaliza
 * aqui é o que a aba mostra. As personalizações ficam na [PlatformPrefs]
 * (por perfil) e a aba aplica na montagem da vista.
 *
 * Filmes e séries NÃO entram: no AOTV eles não têm grupos de canais — as
 * fileiras da Início já têm ocultar/mover/renomear no Personalizar Início
 * (HomeCustomizeScreen), e é lá que a personalização deles vive (limite
 * honesto documentado).
 */
data class GroupRow(
    /** Nome ORIGINAL do grupo (a chave das personalizações). */
    val name: String,
    /** Nome exibido (custom quando o usuário renomeou). */
    val display: String,
    val channels: Int,
    val hidden: Boolean,
    val locked: Boolean,
    /** true = já tem nome custom (p/ marcar na lista). */
    val renamed: Boolean,
)

data class GroupsCustomizeUi(
    val groups: List<GroupRow> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
)

@HiltViewModel
class GroupsCustomizeViewModel @Inject constructor(
    private val repo: LiveTvRepository,
    val prefs: PlatformPrefs,
) : ViewModel() {

    private val _ui = MutableStateFlow(GroupsCustomizeUi())
    val ui: StateFlow<GroupsCustomizeUi> = _ui.asStateFlow()

    /** Prévia da renomeação em massa: regras + resultado por grupo (nome original → novo). */
    val regras = MutableStateFlow<List<BulkRename.Rule>>(emptyList())
    val erroRegra = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { recarregar() }
    }

    /** Recarrega os grupos da lista de exibição com as personalizações atuais. */
    suspend fun recarregar() {
        val st = repo.state.value
        val custom = prefs.liveGroupCustomNames
        val ordem = prefs.liveGroupOrder
        val counts = LinkedHashMap<String, Int>()
        st.channels.forEach { c ->
            LiveTvViewModel.groupNames(c, prefs.liveCleanGroupNames).forEach { g ->
                counts[g] = (counts[g] ?: 0) + 1
            }
        }
        val names = BulkRename.ordenarGrupos(counts.keys.toList(), ordem)
        val rows = names.map { original ->
            val display = BulkRename.nomeExibido(original, custom)
            GroupRow(
                name = original,
                display = display,
                channels = counts[original] ?: 0,
                hidden = original in prefs.liveHiddenGroups,
                // (correção do review) identidade única do cadeado: casa o nome
                // ORIGINAL e o EXIBIDO — cadeado criado no cartão da aba (exibido)
                // aparece aqui, e o daqui (original) aparece lá.
                locked = prefs.isLiveGroupLockedQualquer(original, display),
                renamed = custom[original]?.let { it.isNotBlank() && it != original } == true,
            )
        }
        _ui.value = _ui.value.copy(groups = rows, loading = false)
    }

    fun toggleHidden(original: String) {
        prefs.toggleLiveGroupHidden(original)
        viewModelScope.launch { recarregar() }
    }

    fun rename(original: String, custom: String) {
        prefs.setLiveGroupName(original, custom)
        viewModelScope.launch { recarregar() }
    }

    /**
     * Move o grupo na ordem exibida: monta a lista COMPLETA de nomes
     * originais na ordem atual, troca com o vizinho e grava (quem não está
     * na lista gravada segue depois, na ordem natural).
     */
    fun move(original: String, up: Boolean) {
        val atual = _ui.value.groups.map { it.name }
        val i = atual.indexOf(original)
        if (i < 0) return
        val j = if (up) i - 1 else i + 1
        if (j < 0 || j >= atual.size) return
        val nova = atual.toMutableList().also { it[i] = it[j]; it[j] = original }
        prefs.liveGroupOrder = nova
        viewModelScope.launch { recarregar() }
    }

    /** Limpa TODAS as personalizações de grupos (ocultos, nomes e ordem). */
    fun resetTudo() {
        prefs.liveHiddenGroups = emptyList()
        prefs.liveGroupCustomNames = emptyMap()
        prefs.liveGroupOrder = emptyList()
        viewModelScope.launch { recarregar() }
        _ui.value = _ui.value.copy(message = "Personalizações de categorias limpas")
    }

    // ── Renomeação em massa ──

    /** Adiciona uma regra (validada — o erro do "Adicionar" com ";" volta aqui). */
    fun addRegra(action: BulkRename.Action, value: String) {
        val r = BulkRename.Rule(action, value)
        val erro = BulkRename.validarRegra(r)
        erroRegra.value = erro
        if (erro != null) return
        regras.value = regras.value + r
    }

    fun removeRegra(index: Int) {
        regras.value = regras.value.filterIndexed { i, _ -> i != index }
        erroRegra.value = null
    }

    /** Prévia: nome original → nome com as regras aplicadas (só quem muda). */
    fun previaRegras(): Map<String, String> {
        val custom = prefs.liveGroupCustomNames
        return _ui.value.groups.mapNotNull { g ->
            val base = g.display
            val novo = BulkRename.aplicarRegras(base, regras.value)
            if (novo != base && novo.isNotBlank()) g.name to novo else null
        }.toMap()
    }

    /** Aplica a prévia como nomes custom (por cima dos que já existem). */
    fun aplicarRegras() {
        val previa = previaRegras()
        if (previa.isEmpty()) {
            erroRegra.value = "As regras não mudam nenhum nome."
            return
        }
        val custom = prefs.liveGroupCustomNames.toMutableMap()
        previa.forEach { (original, novo) -> custom[original] = novo }
        prefs.liveGroupCustomNames = custom
        regras.value = emptyList()
        viewModelScope.launch {
            recarregar()
            _ui.value = _ui.value.copy(message = "${previa.size} categorias renomeadas")
        }
    }

    /** ✨ Limpeza automática: aplica a limpeza a TODOS os nomes exibidos de uma vez. */
    fun limpezaAutomatica() {
        val custom = prefs.liveGroupCustomNames.toMutableMap()
        var n = 0
        _ui.value.groups.forEach { g ->
            val novo = BulkRename.limpezaAutomatica(g.display)
            if (novo != g.display && novo.isNotBlank()) { custom[g.name] = novo; n++ }
        }
        prefs.liveGroupCustomNames = custom
        viewModelScope.launch {
            recarregar()
            _ui.value = _ui.value.copy(message = if (n == 0) "Nada a limpar — os nomes já estão limpos" else "$n nomes limpos")
        }
    }

    fun consumirMensagem() { _ui.value = _ui.value.copy(message = null) }

    /** Recarga p/ chamadas de tela fora de coroutine (toggle de cadeado etc.). */
    fun recarregarSync() { viewModelScope.launch { recarregar() } }
}
