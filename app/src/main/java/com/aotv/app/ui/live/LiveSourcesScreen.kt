package com.aotv.app.ui.live

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.data.live.LiveSource
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.live.LiveSourceType
import com.aotv.app.ui.common.ButtonTone
import com.aotv.app.ui.common.AotvButton
import com.aotv.app.ui.common.topInsetsPadding
import com.aotv.app.ui.theme.*

/** Fontes da TV ao vivo. Listas M3U, contas Xtream, guia extra e a aba na barra. */
@Composable
fun LiveSourcesScreen(
    onBack: () -> Unit,
    viewModel: LiveSourcesViewModel = hiltViewModel(),
    /** Abre o gerenciador de canais (Lote 12, v1.22.0). Sem ele, o botão some. */
    onManageChannels: () -> Unit = {},
) {
    val st by viewModel.state.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val pad = com.aotv.app.ui.common.pagePadding()
    var kind by remember { mutableStateOf(LiveSourceType.M3U) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    // FIDALGO (lote v1.54.0): Portal Stalker — identidade do aparelho.
    var stalkerMac by remember { mutableStateOf("") }
    var stalkerSerial by remember { mutableStateOf("") }
    var stalkerDev by remember { mutableStateOf("") }
    var stalkerDev2 by remember { mutableStateOf("") }
    var stalkerSig by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    // Edição (v1.17.0): fonte sendo editada; null = formulário de adição.
    var editingSource by remember { mutableStateOf<LiveSource?>(null) }
    // OwnTV 3 (lote v1.54.0): ajustes POR FONTE em edição (UA/Referer/Desistir após/Catch-up).
    var editUa by remember { mutableStateOf("") }
    var editRef by remember { mutableStateOf("") }
    var editTune by remember { mutableStateOf("") }
    var editCoff by remember { mutableStateOf("") }
    val editing = editingSource
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val context = LocalContext.current
    // OwnTV 9/10 (lote v1.54.0): prefs do timeshift local e da prévia na lista.
    val livePrefs = remember { PlatformPrefs(context) }
    val tsMin by livePrefs.liveTimeshiftMinFlow.collectAsStateWithLifecycle()
    val listPreview by livePrefs.liveListPreviewFlow.collectAsStateWithLifecycle()
    // Importar lista M3U por arquivo (SAF): o ViewModel guarda a URI e os canais.
    val pickM3uFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.addM3uFromFile(context, uri, name, epg)
    }
    // Pré-preenche o formulário com a fonte; o tipo fica travado.
    fun startEdit(s: LiveSource) {
        editingSource = s
        kind = s.type
        name = s.name
        url = if (s.type == LiveSourceType.M3U) s.url else ""
        epg = s.epgUrl
        server = if (s.type == LiveSourceType.XTREAM || s.type == LiveSourceType.STALKER) s.server else ""
        user = if (s.type == LiveSourceType.XTREAM) s.user else ""
        pass = if (s.type == LiveSourceType.XTREAM) s.pass else ""
        // FIDALGO (lote v1.54.0): identidade Stalker pré-preenchida — o MAC
        // gerado no cadastro volta no campo (o usuário vê o aparelho).
        stalkerMac = s.stalkerMac
        stalkerSerial = s.stalkerSerial
        stalkerDev = s.stalkerDeviceId
        stalkerDev2 = s.stalkerDeviceId2
        stalkerSig = s.stalkerSignature
        editUa = s.userAgent
        editRef = s.referer
        editTune = if (s.tuneTimeoutSecs > 0) s.tuneTimeoutSecs.toString() else ""
        editCoff = if (s.catchupOffsetMin != 0) s.catchupOffsetMin.toString() else ""
    }
    fun cancelEdit() {
        editingSource = null
        name = ""; url = ""; epg = ""; server = ""; user = ""; pass = ""
        stalkerMac = ""; stalkerSerial = ""; stalkerDev = ""; stalkerDev2 = ""; stalkerSig = ""
        editUa = ""; editRef = ""; editTune = ""; editCoff = ""
    }
    // Deu certo, limpa o formulário e fecha o teclado.
    LaunchedEffect(ui.message) {
        if (ui.message != null) {
            name = ""; url = ""; epg = ""; server = ""; user = ""; pass = ""
            stalkerMac = ""; stalkerSerial = ""; stalkerDev = ""; stalkerDev2 = ""; stalkerSig = ""
            editingSource = null; focus.clearFocus()
        }
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Accent, unfocusedBorderColor = Border,
        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
    )

    Column(Modifier.fillMaxSize().background(Background).topInsetsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = pad, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!com.aotv.app.ui.common.LocalIsTv.current) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
            }
            com.aotv.app.ui.common.PageHeader("TV ao vivo", Modifier.weight(1f), sub = "${st.sources.size} fontes · ${st.channels.size} canais")
            if (st.sources.isNotEmpty()) com.aotv.app.ui.common.GlassCircleButton(
                Icons.Default.Refresh, viewModel::refresh, contentDescription = "Atualizar canais e guia", busy = ui.busy == "refresh" || st.loading,
            )
        }

        // Lote 8 (v1.18.0): banner de progresso visível durante a atualização
        // (o botão "Atualizar agora" força listas + guia) — nunca toast genérico.
        if (st.loading || ui.busy == "refresh") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp)).background(BackgroundCard2).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Text("Atualizando canais e guia…", color = TextSecondary, fontSize = 13.sp)
            }
        }

        val summary: @Composable () -> Unit = {
            com.aotv.app.ui.common.SummaryCard {
                Text("Canais", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(10.dp))
                com.aotv.app.ui.common.SummaryRow("Fontes", "${st.sources.count { it.enabled }} ligadas de ${st.sources.size}")
                com.aotv.app.ui.common.SummaryRow("Canais", "${st.channels.size}")
                com.aotv.app.ui.common.SummaryRow("Com guia", "${st.epg.size}")
                com.aotv.app.ui.common.SummaryRow("Favoritos", "${st.favorites.size}")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Canais e guia ficam salvos no aparelho. A tela abre na hora e atualiza sozinha quando passa o intervalo configurado (listas e guia têm intervalos próprios em Configurações → TV ao vivo).",
                    color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
        }

        com.aotv.app.ui.common.ContentWithSummary(summary) { below ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = pad).padding(top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ui.message?.let { Notice(it, true, viewModel::clearMessage) }
                ui.error?.let { Notice(it, false, viewModel::clearMessage) }

                if (st.sources.isNotEmpty()) {
                    com.aotv.app.ui.common.SettingsSection("Suas fontes")
                    st.sources.forEach { s ->
                        val count = st.channels.count { it.sourceId == s.id }
                        val acc = st.accounts[s.id]
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                                // Lote 12 (v1.22.0): detalhes da conta Xtream — SÓ o que
                                // `player_api.php?action=user_info` devolve (ver
                                // XtreamParser::account): status, expiração, conexões
                                // máximas e formatos. Sem dado, a linha some. A API
                                // NÃO devolve nº de VOD/séries — por isso não há
                                // essas linhas aqui (o nº de canais vem da lista
                                // já carregada, não da conta).
                                val parts = listOfNotNull(
                                    when (s.type) {
                                        LiveSourceType.M3U -> "Lista M3U"
                                        LiveSourceType.XTREAM -> "Xtream"
                                        LiveSourceType.STALKER -> "Portal Stalker"
                                    },
                                    if (s.enabled) "$count canais" else "Desligada",
                                    // FIDALGO (lote v1.54.0): o MAC é a identidade
                                    // do "aparelho" perante o portal — mostra o que
                                    // está em uso (gerado ou informado).
                                    if (s.type == LiveSourceType.STALKER && s.stalkerMac.isNotBlank()) "MAC ${s.stalkerMac}" else null,
                                ) + (acc?.let { a ->
                                    listOfNotNull(
                                        a.status.takeIf { it.isNotBlank() },
                                        if (a.expiresAt > 0) "vence em ${date(a.expiresAt)}" else null,
                                        // Lote 20 (v1.30.0): telas em uso (`active_cons`).
                                        when {
                                            a.maxConnections > 0 && a.activeConnections > 0 -> "${a.activeConnections} de ${a.maxConnections} telas em uso"
                                            a.maxConnections > 0 -> "até ${a.maxConnections} conexões"
                                            a.activeConnections > 0 -> "${a.activeConnections} telas em uso"
                                            else -> null
                                        },
                                        a.formats.takeIf { it.isNotEmpty() }?.let { "formatos: ${it.joinToString(", ")}" },
                                    )
                                }.orEmpty())
                                Text(parts.joinToString(" · "), color = TextTertiary, fontSize = 13.sp)
                            }
                            // OwnTV 4 (lote v1.54.0): "Testar esta fonte?" — veredito
                            // de acesso (M3U) ou de assinatura/conexões (Xtream), com
                            // o resultado no aviso no alto da tela.
                            TextButton(
                                onClick = { viewModel.testSource(s.id) },
                                enabled = ui.busy == null,
                            ) {
                                Text("Testar", color = Accent, fontSize = 13.sp)
                            }
                            Switch(
                                checked = s.enabled, onCheckedChange = { viewModel.setEnabled(s.id, it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Accent, uncheckedThumbColor = TextTertiary, uncheckedTrackColor = BackgroundCard2, uncheckedBorderColor = Border),
                            )
                            // Lote 20 (v1.30.0): atualizar a conta Xtream (status,
                            // vencimento, telas em uso) sem tocar nos canais.
                            if (s.type == LiveSourceType.XTREAM) {
                                IconButton(
                                    onClick = { viewModel.refreshAccount(s.id) },
                                    enabled = ui.busy == null,
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Refresh, "Atualizar conta de ${s.name}", tint = TextSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                            // Edição — lápis (v1.17.0): pré-preenche o formulário abaixo.
                            IconButton(onClick = { startEdit(s) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Edit, "Editar ${s.name}", tint = TextSecondary, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { confirmRemove = s.id }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Delete, "Remover ${s.name}", tint = LiveRed)
                            }
                        }
                    }
                    com.aotv.app.ui.common.SettingsRow(
                        icon = Icons.Default.LiveTv,
                        title = "Aba Ao vivo na barra",
                        sub = "Mostra os canais na barra de baixo",
                        trailing = {
                            Switch(
                                checked = st.showInBar, onCheckedChange = viewModel::setShowInBar,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Accent, uncheckedThumbColor = TextTertiary, uncheckedTrackColor = BackgroundCard2, uncheckedBorderColor = Border),
                            )
                        },
                        onClick = { viewModel.setShowInBar(!st.showInBar) },
                    )
                    // OwnTV 9 (lote v1.54.0): TIMESIFT LOCAL p/ canais SEM catch-up do
                    // provedor — o canal é salvo neste aparelho enquanto assiste e o
                    // player ganha "−1 min"/"−5 min". Ciclo 0→5→10→15→30→0; 0 = desligado
                    // (padrão: enquanto grava, o stream é baixado 2×).
                    com.aotv.app.ui.common.SettingsRow(
                        icon = Icons.Default.History,
                        title = "Timeshift local (canais sem catch-up)",
                        sub = "Salva o canal neste aparelho enquanto você assiste, para voltar minutos depois. Enquanto grava, o stream é baixado 2×.",
                        trailing = {
                            TextButton(onClick = {
                                livePrefs.liveTimeshiftMin = when (livePrefs.liveTimeshiftMin) {
                                    0 -> 5; 5 -> 10; 10 -> 15; 15 -> 30; else -> 0
                                }
                            }) {
                                Text(if (tsMin == 0) "Desligado" else tsMin.toString() + " min", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        },
                    )
                    // OwnTV 10 (lote v1.54.0): PRÉVIA AO VIVO NA LISTA — o canal em
                    // foco (TV) ou em toque longo (celular) toca mudo num painel
                    // pequeno. Desligada por padrão (consome dados como um canal tocando).
                    com.aotv.app.ui.common.SettingsRow(
                        icon = Icons.Default.PlayCircle,
                        title = "Prévia ao focar ou segurar o canal na lista",
                        sub = "O canal em foco toca mudo num painel pequeno ao lado da lista. Consome dados como um canal tocando.",
                        trailing = {
                            Switch(
                                checked = listPreview, onCheckedChange = { livePrefs.liveListPreview = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Accent, uncheckedThumbColor = TextTertiary, uncheckedTrackColor = BackgroundCard2, uncheckedBorderColor = Border),
                            )
                        },
                    )
                    // Lote 12 (v1.22.0): gerenciar canais — ocultar, reordenar,
                    // renomear, renumerar, grupo próprio, Assign EPG, time
                    // shift e logo (por perfil).
                    com.aotv.app.ui.common.SettingsRow(
                        icon = Icons.Default.Edit,
                        title = "Gerenciar canais",
                        sub = "Ocultar, reordenar, renomear, trocar a logo e associar o guia de cada canal",
                        onClick = onManageChannels,
                    )
                }

                com.aotv.app.ui.common.SettingsSection(if (editing == null) "Adicionar fonte" else "Editar fonte")
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (editing == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.aotv.app.ui.common.FilterChipPill("Lista M3U", kind == LiveSourceType.M3U, { kind = LiveSourceType.M3U })
                            com.aotv.app.ui.common.FilterChipPill("Conta Xtream", kind == LiveSourceType.XTREAM, { kind = LiveSourceType.XTREAM })
                            com.aotv.app.ui.common.FilterChipPill("Portal Stalker", kind == LiveSourceType.STALKER, { kind = LiveSourceType.STALKER })
                        }
                    } else {
                        // Tipo travado na edição: só nome, endereço/credenciais e guia mudam.
                        Text(
                            when (editing.type) {
                                LiveSourceType.M3U -> "Lista M3U — o tipo não muda"
                                LiveSourceType.XTREAM -> "Conta Xtream — o tipo não muda"
                                LiveSourceType.STALKER -> "Portal Stalker — o tipo não muda"
                            },
                            color = TextSecondary, fontSize = 13.sp,
                        )
                    }
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nome (opcional)") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                    if (kind == LiveSourceType.M3U) {
                        OutlinedTextField(
                            url, { url = it.trim() }, singleLine = true, label = { Text("Endereço da lista (.m3u)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        OutlinedTextField(
                            epg, { epg = it.trim() }, singleLine = true, label = { Text("Guia XMLTV (opcional)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        if (editing == null) {
                            AotvButton(
                                "Escolher arquivo .m3u", { pickM3uFile.launch(arrayOf("*/*")) }, tone = ButtonTone.SECONDARY,
                                busy = ui.busy == "m3u-file", busyLabel = "Lendo arquivo…", enabled = ui.busy == null, compact = true,
                            )
                            AotvButton(
                                "Adicionar lista", { viewModel.addM3u(name, url, epg) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "m3u", busyLabel = "Carregando canais…", enabled = (ui.busy == null || ui.busy == "m3u") && url.startsWith("http", true), compact = true,
                            )
                        } else {
                            AotvButton(
                                "Salvar alterações", { viewModel.updateM3u(editing.id, name, url, epg) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "m3u", busyLabel = "Salvando…",
                                enabled = (ui.busy == null || ui.busy == "m3u") && (url.startsWith("http", true) || url.startsWith("content://")),
                                compact = true,
                            )
                        }
                    } else if (kind == LiveSourceType.STALKER) {
                        // FIDALGO (lote v1.54.0): Portal Stalker — a identidade do
                        // aparelho vai no cookie dos pedidos (handshake, canais e
                        // link). MAC em branco = o app gera um da faixa MAG e SALVA.
                        OutlinedTextField(
                            server, { server = it.trim() }, singleLine = true, label = { Text("Portal") }, placeholder = { Text("http://portal.exemplo.com/c") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        OutlinedTextField(
                            stalkerMac, { stalkerMac = it.trim() }, singleLine = true, label = { Text("MAC (opcional — vazio gera um da faixa MAG)") },
                            placeholder = { Text("00:1A:79:00:00:00") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        Text(
                            "Identidade extra que alguns portais exigem (tudo opcional):",
                            color = TextTertiary, fontSize = 12.sp,
                        )
                        OutlinedTextField(stalkerSerial, { stalkerSerial = it.trim() }, singleLine = true, label = { Text("Serial (sn)") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(stalkerDev, { stalkerDev = it.trim() }, singleLine = true, label = { Text("Device ID") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(stalkerDev2, { stalkerDev2 = it.trim() }, singleLine = true, label = { Text("Device ID 2") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(stalkerSig, { stalkerSig = it.trim() }, singleLine = true, label = { Text("Assinatura (signature)") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(
                            epg, { epg = it.trim() }, singleLine = true, label = { Text("Guia XMLTV (opcional — o EPG curto do portal não entra)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        if (editing == null) {
                            AotvButton(
                                "Conectar portal", { viewModel.addStalker(name, server, stalkerMac, stalkerSerial, stalkerDev, stalkerDev2, stalkerSig, epg) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "stalker", busyLabel = "Falando com o portal…", enabled = (ui.busy == null || ui.busy == "stalker") && server.isNotBlank(), compact = true,
                            )
                        } else {
                            AotvButton(
                                "Salvar alterações", { viewModel.updateStalker(editing.id, name, server, stalkerMac, stalkerSerial, stalkerDev, stalkerDev2, stalkerSig, epg) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "stalker", busyLabel = "Salvando…", enabled = (ui.busy == null || ui.busy == "stalker") && server.isNotBlank(), compact = true,
                            )
                        }
                    } else {
                        OutlinedTextField(
                            server, { server = it.trim() }, singleLine = true, label = { Text("Servidor (com a porta)") }, placeholder = { Text("http://servidor.com:8080") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        OutlinedTextField(user, { user = it.trim() }, singleLine = true, label = { Text("Usuário") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(
                            pass, { pass = it }, singleLine = true, label = { Text("Senha") }, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        )
                        if (editing == null) {
                            AotvButton(
                                "Conectar conta", { viewModel.addXtream(name, server, user, pass) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "xtream", busyLabel = "Conferindo…", enabled = (ui.busy == null || ui.busy == "xtream") && server.isNotBlank() && user.isNotBlank() && pass.isNotBlank(), compact = true,
                            )
                        } else {
                            AotvButton(
                                "Salvar alterações", { viewModel.updateXtream(editing.id, name, server, user, pass) }, tone = ButtonTone.PRIMARY,
                                busy = ui.busy == "xtream", busyLabel = "Salvando…", enabled = (ui.busy == null || ui.busy == "xtream") && server.isNotBlank() && user.isNotBlank() && pass.isNotBlank(), compact = true,
                            )
                        }
                    }
                    if (editing != null) {
                        // OwnTV 3 (lote v1.54.0): ajustes POR FONTE. Valem p/ todos
                        // os canais da fonte; o header que a lista manda vence.
                        Text(
                            "Ajustes desta fonte (opcionais)",
                            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                        )
                        OutlinedTextField(editUa, { editUa = it }, singleLine = true, label = { Text("User-Agent para os canais desta fonte") }, placeholder = { Text("o que a lista manda, quando ela não traz") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(editRef, { editRef = it.trim() }, singleLine = true, label = { Text("Referer para os canais desta fonte") }, placeholder = { Text("vazio = sem Referer") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(editTune, { editTune = it.filter { ch -> ch.isDigit() }.take(3) }, singleLine = true, label = { Text("Desistir após (segundos) — 0 usa o padrão") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        OutlinedTextField(editCoff, { editCoff = it.filter { ch -> ch.isDigit() || ch == '-' }.take(4) }, singleLine = true, label = { Text("Correção do relógio do catch-up (minutos)") }, placeholder = { Text("positiva adianta, negativa atrasa") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), colors = fieldColors)
                        AotvButton(
                            "Salvar ajustes", {
                                viewModel.updateTuning(
                                    editing.id, editUa, editRef, editTune.toIntOrNull() ?: 0, editCoff.toIntOrNull() ?: 0,
                                )
                            }, tone = ButtonTone.SECONDARY,
                            busy = ui.busy == "tuning", busyLabel = "Salvando ajustes…",
                            enabled = ui.busy == null || ui.busy == "tuning", compact = true,
                        )
                        TextButton(onClick = { cancelEdit() }) { Text("Cancelar edição", color = TextSecondary) }
                    }
                    Text(
                        "Use só listas e contas que você tem direito de assistir. O AOTV não fornece canais.",
                        color = TextTertiary, fontSize = 12.sp, lineHeight = 17.sp,
                    )
                }
                below?.let { Spacer(Modifier.height(8.dp)); it() }
            }
        }
    }

    confirmRemove?.let { id ->
        val s = st.sources.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            containerColor = BackgroundCard,
            title = { Text("Remover ${s?.name ?: "fonte"}?", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
            text = { Text("Os canais dessa fonte saem da aba Ao vivo. Favoritos dela também deixam de aparecer.", color = TextSecondary, fontSize = 14.sp) },
            confirmButton = { TextButton(onClick = { viewModel.remove(id); confirmRemove = null }) { Text("Remover", color = LiveRed, fontWeight = FontWeight.ExtraBold) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancelar", color = TextSecondary) } },
        )
    }
}

@Composable
private fun Notice(text: String, ok: Boolean, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background((if (ok) Ok else DangerText).copy(alpha = .12f)).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline, null, tint = if (ok) Ok else DangerText, modifier = Modifier.size(18.dp))
        Text(text, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        TextButton(onClick = onClose) { Text("Ok", color = TextSecondary) }
    }
}

private fun date(ms: Long) = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(ms))
