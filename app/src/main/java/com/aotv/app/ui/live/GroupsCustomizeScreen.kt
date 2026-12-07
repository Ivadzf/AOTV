package com.aotv.app.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.ui.settings.SetPinDialog
import com.aotv.app.ui.settings.VerifyPinDialog
import com.aotv.app.ui.theme.*

/**
 * OwnTV item 22 (lote v1.54.0) — tela "Personalizar categorias": os grupos
 * de canais da aba Ao vivo com Ocultar/Exibir, Mover (▲▼), Renomear e
 * Bloquear categoria por grupo + renomeação em MASSA com regras
 * (Adicionar/Remover, `settings_bulk_rename_*`) e limpeza automática
 * (✨ `settings_bulk_rename_auto_cleanup`). As alterações são guardadas pelo
 * PIN (item 21 — o gate entra na navegação, [com.aotv.app.ui.settings.CategoryEditPinGate]).
 *
 * Ocultar uma categoria tira o CARTÃO/grupo da aba (os canais seguem na lista
 * "Todos" e na busca — ocultar categoria não é ocultar canal, que é o
 * Gerenciar canais). Renomear muda SÓ o nome exibido (os dados da lista não
 * mudam). Bloquear usa a lista de grupos trancados (o PIN p/ abrir é o das
 * categorias quando definido; sem ele, cai no PIN dos pais do Lote 11).
 */
@Composable
fun GroupsCustomizeScreen(
    onBack: () -> Unit,
    viewModel: GroupsCustomizeViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val regras by viewModel.regras.collectAsStateWithLifecycle()
    val erroRegra by viewModel.erroRegra.collectAsStateWithLifecycle()
    var renameFor by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var lockPending by remember { mutableStateOf<String?>(null) }
    var createCategoryPin by remember { mutableStateOf(false) }
    // (correção do review) grupo que pediu a CRIAÇÃO do PIN — é trancado no onSet.
    var pendingCreatePinGroup by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var novoValor by remember { mutableStateOf("") }
    var acaoAdd by remember { mutableStateOf(true) }
    val pad = 16.dp

    // Mensagem efêmera (aplicar regras, limpeza, reset).
    LaunchedEffect(ui.message) {
        if (ui.message != null) {
            kotlinx.coroutines.delay(2500)
            viewModel.consumirMensagem()
        }
    }

    Column(Modifier.fillMaxSize().background(Background)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
            }
            Column {
                Text("Personalizar categorias", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Ocultar, mover, renomear e bloquear os grupos da aba Ao vivo",
                    color = TextSecondary, fontSize = 12.sp,
                )
            }
        }

        if (ui.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Carregando categorias…", color = TextSecondary, fontSize = 14.sp)
            }
            return@Column
        }
        if (ui.groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Nenhuma categoria ainda — a aba Ao vivo cria as categorias a partir dos grupos dos canais das suas fontes.",
                    color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(32.dp),
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ui.message?.let { msg ->
                item(key = "msg") {
                    Text(msg, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            items(ui.groups, key = { it.name }) { g ->
                GroupCustomizeCard(
                    row = g,
                    onToggleHidden = { viewModel.toggleHidden(g.name) },
                    onRename = { renameFor = g.name; renameText = g.display },
                    onMoveUp = { viewModel.move(g.name, up = true) },
                    onMoveDown = { viewModel.move(g.name, up = false) },
                    onToggleLock = {
                        if (g.locked) {
                            // Destrancar pede o PIN das categorias (ou o dos pais, sem PIN de categoria).
                            lockPending = g.name
                        } else if (!viewModel.prefs.hasCategoryAccessPin) {
                            // Trancar sem PIN nenhum: cria o PIN das categorias primeiro
                            // (e, no onSet, TRANCA o grupo — correção do review).
                            pendingCreatePinGroup = g.name
                            createCategoryPin = true
                        } else {
                            viewModel.prefs.toggleLiveGroupLocked(g.name)
                            viewModel.recarregarSync()
                        }
                    },
                )
            }
            item(key = "bulk") {
                BulkRenameCard(
                    regras = regras,
                    erro = erroRegra,
                    novoValor = novoValor,
                    acaoAdd = acaoAdd,
                    onValor = { novoValor = it },
                    onAcao = { acaoAdd = it },
                    onAdd = { viewModel.addRegra(if (acaoAdd) BulkRename.Action.ADD else BulkRename.Action.REMOVE, novoValor); novoValor = "" },
                    onRemoveRegra = { viewModel.removeRegra(it) },
                    previa = viewModel.previaRegras(),
                    onAplicar = { viewModel.aplicarRegras() },
                    onLimpeza = { viewModel.limpezaAutomatica() },
                    onReset = { confirmReset = true },
                )
            }
        }
    }

    // ── Diálogos ──
    renameFor?.let { original ->
        AlertDialog(
            onDismissRequest = { renameFor = null },
            containerColor = BackgroundCard,
            title = { Text("Renomear categoria", color = TextPrimary) },
            text = {
                Column {
                    Text("Original: \"$original\"", color = TextSecondary, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    com.aotv.app.ui.common.TvTextFieldGate { gate ->
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                            label = { Text("Nome exibido") },
                            modifier = gate,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Accent, unfocusedBorderColor = Border,
                                focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                            ),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.rename(original, renameText); renameFor = null },
                    enabled = renameText.isNotBlank(),
                ) { Text("Salvar", color = Accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text("Cancelar", color = TextSecondary) } },
        )
    }
    lockPending?.let { group ->
        VerifyPinDialog(
            // (R3 da rodada) o título conta qual PIN é aceito de verdade —
            // sem PIN de categoria, o aceito é o dos pais.
            title = if (viewModel.prefs.hasCategoryPin) "PIN das categorias" else "PIN dos pais",
            onConfirm = { pin ->
                viewModel.prefs.checkCategoryAccessPin(pin).also { ok ->
                    if (ok) {
                        viewModel.prefs.unlockCategoryForSession()
                        // (correção do review) destrancar tira os DOIS nomes.
                        viewModel.prefs.unlockLiveGroupQualquer(group, BulkRename.nomeExibido(group, viewModel.prefs.liveGroupCustomNames))
                        viewModel.recarregarSync()
                    }
                }
            },
            onDismiss = { lockPending = null },
        )
    }
    if (createCategoryPin) {
        SetPinDialog(
            title = "Criar PIN das categorias",
            onSet = { pin ->
                viewModel.prefs.setCategoryPin(pin)
                viewModel.prefs.unlockCategoryForSession()
                // (correção do review) o grupo que pediu a criação do PIN é
                // TRANcado de verdade — o toque no cadeado não precisa ser repetido.
                pendingCreatePinGroup?.let { viewModel.prefs.toggleLiveGroupLocked(it) }
                pendingCreatePinGroup = null
                createCategoryPin = false
                viewModel.recarregarSync()
            },
            onDismiss = { pendingCreatePinGroup = null; createCategoryPin = false },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = BackgroundCard,
            title = { Text("Limpar personalizações?", color = TextPrimary) },
            text = { Text("Ocultar, renomear e a ordem das categorias voltam ao original. Os grupos trancados continuam trancados.", color = TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { viewModel.resetTudo(); confirmReset = false }) { Text("Limpar", color = DangerText, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancelar", color = TextSecondary) } },
        )
    }
}

/** Cartão de um grupo com as quatro ações (OwnTV: Ocultar/Mover/Renomear/Bloquear). */
@Composable
private fun GroupCustomizeCard(
    row: GroupRow,
    onToggleHidden: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleLock: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(BackgroundCard)
            .clickable(onClick = onRename)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    row.display + (if (row.renamed) "  ✎" else ""),
                    color = if (row.hidden) TextTertiary else TextPrimary,
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    buildString {
                        append("${row.channels} canais")
                        if (row.hidden) append(" · oculta")
                        if (row.locked) append(" · trancada")
                    },
                    color = TextTertiary, fontSize = 12.sp,
                )
            }
            IconButton(onClick = onToggleLock) {
                Icon(
                    if (row.locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                    if (row.locked) "Destrancar" else "Trancar",
                    tint = if (row.locked) Accent else TextSecondary,
                )
            }
            IconButton(onClick = onToggleHidden) {
                Icon(
                    if (row.hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    if (row.hidden) "Exibir" else "Ocultar",
                    tint = if (row.hidden) TextTertiary else TextSecondary,
                )
            }
            IconButton(onClick = onMoveUp, enabled = true) {
                Icon(Icons.Filled.KeyboardArrowUp, "Mover para cima", tint = TextSecondary)
            }
            IconButton(onClick = onMoveDown) {
                Icon(Icons.Filled.KeyboardArrowDown, "Mover para baixo", tint = TextSecondary)
            }
        }
    }
}

/** Cartão da renomeação em massa: regras, prévia, aplicar e limpeza automática. */
@Composable
private fun BulkRenameCard(
    regras: List<BulkRename.Rule>,
    erro: String?,
    novoValor: String,
    acaoAdd: Boolean,
    onValor: (String) -> Unit,
    onAcao: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onRemoveRegra: (Int) -> Unit,
    previa: Map<String, String>,
    onAplicar: () -> Unit,
    onLimpeza: () -> Unit,
    onReset: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(BackgroundCard)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Renomear em massa", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Regras aplicadas a TODAS as categorias — 'Adicionar' põe o valor na frente; 'Remover' tira cada valor (separe vários com ;).",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 16.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = acaoAdd, onClick = { onAcao(true) }, label = { Text("Adicionar") })
            FilterChip(selected = !acaoAdd, onClick = { onAcao(false) }, label = { Text("Remover") })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = novoValor,
                onValueChange = onValor,
                singleLine = true,
                label = { Text(if (acaoAdd) "Valor (1 só)" else "Valor (use ; p/ vários)") },
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent, unfocusedBorderColor = Border,
                    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                ),
            )
            Button(onClick = onAdd, enabled = novoValor.isNotBlank()) { Text("✎ Adicionar regra") }
        }
        erro?.let { Text(it, color = DangerText, fontSize = 12.sp) }
        regras.forEachIndexed { i, r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (r.action == BulkRename.Action.ADD) "Adicionar \"" else "Remover \"") + r.value + "\"",
                    color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onRemoveRegra(i) }) { Text("Tirar", color = TextSecondary) }
            }
        }
        if (previa.isNotEmpty()) {
            Text("Prévia:", color = TextSecondary, fontSize = 12.sp)
            previa.entries.take(6).forEach { (de, para) ->
                Text("$de  →  $para", color = TextPrimary, fontSize = 12.sp)
            }
            if (previa.size > 6) Text("… e mais ${previa.size - 6}", color = TextTertiary, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAplicar, enabled = regras.isNotEmpty()) { Text("Aplicar") }
            OutlinedButton(onClick = onLimpeza) { Text("✨ Limpeza automática") }
        }
        Text(
            "A limpeza automática tira prefixo de país/provedor, emoji e fichas de qualidade/codec (HD, FHD, 4K, H265…) de todos os nomes.",
            color = TextTertiary, fontSize = 11.sp, lineHeight = 14.sp,
        )
        TextButton(onClick = onReset) { Text("Limpar todas as personalizações", color = TextSecondary) }
    }
}
