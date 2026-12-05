package com.aotv.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aotv.app.data.debrid.CloudFile
import com.aotv.app.data.debrid.CloudKeys
import com.aotv.app.data.debrid.DebridAccount
import com.aotv.app.data.debrid.DebridNameTemplate
import com.aotv.app.data.debrid.DebridProvider
import com.aotv.app.ui.common.topInsetsPadding
import com.aotv.app.ui.theme.*

/**
 * Debrid. Conecta Real-Debrid, TorBox, Premiumize ou AllDebrid para os torrents
 * tocarem por link direto.
 *
 * [onPlay] (CinemaOS 6, lote v1.54.0): tocar um arquivo da NUVEM da conta — o
 * MoviesNavigation plumba com o player de VOD.
 */
@Composable
fun DebridScreen(
    onBack: () -> Unit,
    onPlay: (url: String, title: String) -> Unit = { _, _ -> },
    viewModel: DebridViewModel = hiltViewModel(),
) {
    val st by viewModel.ui.collectAsStateWithLifecycle()
    val pad = com.aotv.app.ui.common.pagePadding()
    val context = LocalContext.current
    // Só abre link web. O endereço vem da resposta do serviço e não deve abrir outro tipo de app.
    fun open(url: String) = runCatching {
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return@runCatching
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    Column(Modifier.fillMaxSize().background(Background).topInsetsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = pad, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!com.aotv.app.ui.common.LocalIsTv.current) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
            }
            com.aotv.app.ui.common.PageHeader(
                "Debrid", Modifier.weight(1f),
                sub = st.active?.let { "${it.provider.label} em uso" } ?: if (st.accounts.isEmpty()) "Nenhuma conta conectada" else "Desligado",
            )
        }

        val summary: @Composable () -> Unit = {
            com.aotv.app.ui.common.SummaryCard {
                Text("Torrent sem espera", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(10.dp))
                val a = st.active
                com.aotv.app.ui.common.SummaryRow("Em uso", a?.provider?.label ?: "Nenhum", if (a != null) Ok else TextPrimary)
                if (a != null) com.aotv.app.ui.common.SummaryRow("Premium", premiumLabel(a), if (premiumLeftDays(a) in 0..5) DangerText else TextPrimary)
                com.aotv.app.ui.common.SummaryRow("Contas", if (st.accounts.isEmpty()) "Nenhuma" else st.accounts.joinToString(" · ") { it.provider.short })
                com.aotv.app.ui.common.SummaryRow("Sem cache", if (st.settings.hideUncached) "Esconde" else "Toca por P2P")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Com debrid, o serviço já tem o arquivo e entrega o vídeo direto. O aparelho não compartilha nada com ninguém.",
                    color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
        }

        com.aotv.app.ui.common.ContentWithSummary(summary) { below ->
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = pad, end = pad, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                st.message?.let { m -> item { Notice(m, ok = true, onClose = viewModel::clearMessage) } }
                st.error?.let { e -> item { Notice(e, ok = false, onClose = viewModel::clearMessage) } }

                item { com.aotv.app.ui.common.SettingsSection("Serviços") }
                items(DebridProvider.entries.toList(), key = { it.id }) { p ->
                    ProviderCard(
                        provider = p,
                        account = st.accounts.firstOrNull { it.provider == p },
                        inUse = st.active?.provider == p,
                        many = st.accounts.size > 1,
                        busy = st.busy == p,
                        locked = st.busy != null && st.busy != p,
                        onKey = { viewModel.connectKey(p, it) },
                        onDevice = { viewModel.startDevice(p) },
                        onUse = { viewModel.setPreferred(p) },
                        onDisconnect = { viewModel.disconnect(p) },
                        onOpenKeyPage = { open(p.keyPage) },
                    )
                }

                if (st.accounts.isNotEmpty()) {
                    item { com.aotv.app.ui.common.SettingsSection("Ajustes") }
                    item {
                        com.aotv.app.ui.common.SettingsRow(
                            icon = Icons.Default.Bolt,
                            iconTint = Accent,
                            title = "Usar debrid nos torrents",
                            sub = "Desligado, as fontes de torrent voltam a tocar por P2P",
                            trailing = { Switch(checked = st.settings.enabled, onCheckedChange = viewModel::setEnabled, colors = debridSwitch()) },
                            onClick = { viewModel.setEnabled(!st.settings.enabled) },
                        )
                    }
                    item {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Torrent que o serviço não tem pronto", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                com.aotv.app.ui.common.FilterChipPill("Tocar por P2P", !st.settings.hideUncached, { viewModel.setHideUncached(false) })
                                com.aotv.app.ui.common.FilterChipPill("Esconder", st.settings.hideUncached, { viewModel.setHideUncached(true) })
                            }
                            Text(
                                "O Real-Debrid e o AllDebrid não informam o cache antes. Eles conferem as melhores fontes de cada título e o resto toca por P2P.",
                                color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp,
                            )
                        }
                    }
                    // ── Nuvem do debrid (CinemaOS 6, lote v1.54.0) ──────────
                    // A conta vira biblioteca: pastas e arquivos que o serviço
                    // já tem, tocáveis ali mesmo. Honesto com o porte: só
                    // TorBox e Premiumize têm nuvem listável aqui; RD/AD
                    // recebem a recusa explicada (nunca uma lista vazia).
                    if (st.active != null) {
                        item { com.aotv.app.ui.common.SettingsSection("Nuvem") }
                        if (!st.cloudSupported) {
                            item {
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Icon(Icons.Default.Cloud, null, tint = TextTertiary, modifier = Modifier.size(20.dp))
                                        Text("Nuvem da conta", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text(
                                        "A nuvem do debrid hoje lista só TorBox e Premiumize — o porte do CinemaOS cobre esses dois. Conecte uma dessas contas para ver os arquivos daqui.",
                                        color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp,
                                    )
                                }
                            }
                        } else {
                            // Caminho de pastas (raiz → … → pasta aberta) + recarregar.
                            item {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        if (st.cloudPath.isEmpty()) "Arquivos da conta"
                                        else st.cloudPath.joinToString(" › ") { it.second },
                                        color = TextSecondary, fontSize = 13.sp,
                                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (st.cloudPath.isNotEmpty()) {
                                        com.aotv.app.ui.common.GlassCircleButton(
                                            icon = Icons.Default.ArrowUpward,
                                            onClick = viewModel::cloudUp,
                                            size = 38.dp,
                                            iconTint = TextSecondary,
                                            contentDescription = "Subir uma pasta na nuvem",
                                            busy = false,
                                        )
                                    }
                                    com.aotv.app.ui.common.GlassCircleButton(
                                        icon = Icons.Default.Refresh,
                                        onClick = viewModel::refreshCloud,
                                        size = 38.dp,
                                        iconTint = TextSecondary,
                                        contentDescription = "Recarregar a nuvem",
                                        busy = st.cloudLoading,
                                    )
                                }
                            }
                            st.cloudError?.let { e -> item { Notice(e, ok = false, onClose = viewModel::clearCloudError) } }
                            // Correção do review do lote 10 (R1): com erro de
                            // load à vista, o texto de "conta vazia" some — o
                            // Notice já explica; os dois juntos são ruído e o
                            // de vazio soa como conta limpa após uma falha.
                            if (st.cloudFiles.isEmpty() && !st.cloudLoading && st.cloudError == null) {
                                item {
                                    Text(
                                        if (st.cloudKey.isBlank())
                                            "Nada na nuvem da conta ainda. Use \"Enviar torrent para baixar\" — o que o serviço baixar aparece aqui."
                                        else "Pasta vazia.",
                                        color = TextTertiary, fontSize = 13.sp,
                                    )
                                }
                            }
                            items(st.cloudFiles, key = { it.key }) { f ->
                                CloudRow(f) {
                                    if (f.isFolder) viewModel.openCloudFolder(f.key, f.name)
                                    else viewModel.playCloudFile(f, onPlay)
                                }
                            }
                        }
                    }

                    // ── Modelo do nome da fonte (CinemaOS 14, lote v1.54.0) ──
                    if (st.active != null) {
                        item { com.aotv.app.ui.common.SettingsSection("Nome da fonte") }
                        item {
                            var tplOpen by remember { mutableStateOf(false) }
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Modelo do nome da fonte", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { tplOpen = !tplOpen }) {
                                        Text(if (tplOpen) "Fechar" else "Editar", color = Accent, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(
                                    if (st.nameTemplate.isBlank())
                                        "As fontes de torrent mostram o nome de sempre. Com um modelo, o nome sai dos dados da própria fonte."
                                    else st.nameTemplate,
                                    color = if (st.nameTemplate.isBlank()) TextTertiary else TextSecondary,
                                    fontSize = 13.sp, lineHeight = 18.sp,
                                )
                                if (tplOpen) {
                                    OutlinedTextField(
                                        value = st.nameTemplate,
                                        onValueChange = viewModel::setNameTemplate,
                                        singleLine = true,
                                        label = { Text("Modelo com {placeholders}") },
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = Accent, unfocusedBorderColor = Border,
                                            focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                                        ),
                                    )
                                    Text(DebridNameTemplate.AJUDA, color = TextTertiary, fontSize = 12.sp, lineHeight = 16.sp)
                                }
                            }
                        }
                    }

                    // Enviar torrent para baixar (Lote 10, v1.20.0): quando o serviço
                    // não tem o arquivo pronto, o magnet vai para a fila de download
                    // da conta — depois ele toca por link direto.
                    item {
                        var sendMagnet by remember { mutableStateOf("") }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BackgroundCard2).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Enviar torrent para baixar", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "O serviço não tem o arquivo pronto? Cole o magnet aqui: ele baixa na sua conta (${st.active?.provider?.label ?: "debrid em uso"}) e depois toca por link direto.",
                                color = TextTertiary, fontSize = 13.sp, lineHeight = 18.sp,
                            )
                            OutlinedTextField(
                                value = sendMagnet, onValueChange = { sendMagnet = it }, singleLine = true,
                                label = { Text("Magnet do torrent") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Accent, unfocusedBorderColor = Border,
                                    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                                ),
                            )
                            com.aotv.app.ui.common.AotvButton(
                                "Enviar para download", { viewModel.sendMagnet(sendMagnet) },
                                tone = com.aotv.app.ui.common.ButtonTone.PRIMARY,
                                enabled = sendMagnet.isNotBlank(), compact = true,
                            )
                        }
                    }
                }
                below?.let { b -> item { Spacer(Modifier.height(8.dp)); b() } }
            }
        }
    }

    st.device?.let { d ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDevice,
            containerColor = BackgroundCard,
            title = { Text("Entrar no ${d.provider.label}", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Abra o endereço no celular ou no computador e digite o código", color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Text(
                        d.userCode, color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    QrCode(d.verifyUrl, Modifier.size(170.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp), "Código QR para entrar no ${d.provider.label}")
                    Text(d.manualUrl.removePrefix("https://").removePrefix("http://"), color = Accent, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Text("Aguardando a confirmação…", color = TextTertiary, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open(d.verifyUrl) }) { Text("Abrir no navegador", color = Accent, fontWeight = FontWeight.ExtraBold) } },
            dismissButton = { TextButton(onClick = viewModel::cancelDevice) { Text("Cancelar", color = TextSecondary) } },
        )
    }
}

@Composable
private fun ProviderCard(
    provider: DebridProvider,
    account: DebridAccount?,
    inUse: Boolean,
    many: Boolean,
    busy: Boolean,
    locked: Boolean,
    onKey: (String) -> Unit,
    onDevice: () -> Unit,
    onUse: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenKeyPage: () -> Unit,
) {
    var keyOpen by remember(provider) { mutableStateOf(false) }
    var key by remember(provider) { mutableStateOf("") }
    // Lote 20 (v1.30.0) — olho p/ exibir/mascarar a chave da API do debrid
    // (mesmo padrão da TMDB: só ela tinha o olho).
    var keyVisible by remember(provider) { mutableStateOf(false) }
    // Confirmar antes de desconectar (v1.13.0).
    var confirmDisconnect by remember { mutableStateOf(false) }
    LaunchedEffect(account) { if (account != null) { keyOpen = false; key = "" } }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(BackgroundCard2)
            .then(if (inUse) Modifier.border(1.dp, Accent.copy(alpha = .45f), RoundedCornerShape(16.dp)) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (account != null) AccentSoft else Surface2),
                contentAlignment = Alignment.Center,
            ) { Text(provider.short, color = if (account != null) Accent else TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
            Column(Modifier.weight(1f)) {
                Text(provider.label, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    when {
                        account == null -> if (provider.device) "Entre com código ou cole a chave da API" else "Cole a chave da API"
                        else -> listOf(account.user.ifBlank { "Conectado" }, premiumLabel(account)).joinToString(" · ")
                    },
                    color = TextTertiary, fontSize = 13.sp, maxLines = 2,
                )
            }
            if (inUse) Icon(Icons.Default.CheckCircle, "Em uso", tint = Accent, modifier = Modifier.size(22.dp))
        }

        if (account == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (provider.device) com.aotv.app.ui.common.AotvButton(
                    "Entrar com código", onDevice, icon = Icons.Default.QrCode2,
                    tone = com.aotv.app.ui.common.ButtonTone.PRIMARY, busy = busy && !keyOpen, busyLabel = "Gerando código…",
                    enabled = !locked, compact = true,
                )
                com.aotv.app.ui.common.AotvButton(
                    if (keyOpen) "Fechar" else "Colar chave", { keyOpen = !keyOpen }, icon = Icons.Default.Key,
                    enabled = !locked && !busy, compact = true,
                )
            }
            if (keyOpen) {
                OutlinedTextField(
                    value = key, onValueChange = { key = it.trim() }, singleLine = true,
                    label = { Text("Chave da API do ${provider.label}") },
                    trailingIcon = {
                        IconButton(onClick = { keyVisible = !keyVisible }) {
                            Icon(
                                if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (keyVisible) "Ocultar chave da API" else "Mostrar chave da API",
                            )
                        }
                    },
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent, unfocusedBorderColor = Border,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.aotv.app.ui.common.AotvButton(
                        "Conectar", { onKey(key) }, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY,
                        busy = busy, busyLabel = "Conectando…", enabled = key.length >= 8 && !locked, compact = true,
                    )
                    TextButton(onClick = onOpenKeyPage) {
                        Icon(Icons.Default.OpenInNew, null, tint = Accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Onde pego a chave", color = Accent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (many && !inUse) com.aotv.app.ui.common.AotvButton("Usar este", onUse, tone = com.aotv.app.ui.common.ButtonTone.PRIMARY, compact = true)
                com.aotv.app.ui.common.AotvButton("Desconectar", { confirmDisconnect = true }, compact = true)
            }
        }
    }
    // Confirmar antes de desconectar (v1.13.0): a chave sai do aparelho.
    if (confirmDisconnect) AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        containerColor = BackgroundCard,
        title = { Text("Desconectar do ${provider.label}?", color = TextPrimary, fontWeight = FontWeight.ExtraBold) },
        text = { Text("A conta debrid sai deste aparelho. Para usar de novo, cole a chave outra vez.", color = TextSecondary) },
        confirmButton = {
            TextButton(onClick = { onDisconnect(); confirmDisconnect = false }) { Text("Desconectar", color = DangerText) }
        },
        dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancelar", color = TextSecondary) } },
    )
}

@Composable
private fun Notice(text: String, ok: Boolean, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background((if (ok) Ok else DangerText).copy(alpha = .12f)).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline, null, tint = if (ok) Ok else DangerText, modifier = Modifier.size(18.dp))
        Text(text, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        TextButton(onClick = onClose) { Text("Ok", color = TextSecondary) }
    }
}

/**
 * Linha da nuvem (CinemaOS 6, lote v1.54.0): pasta abre, arquivo toca. O
 * tamanho aparece quando o serviço informou — nunca inventado.
 */
@Composable
private fun CloudRow(f: CloudFile, onClick: () -> Unit) {
    com.aotv.app.ui.common.SettingsRow(
        icon = if (f.isFolder) Icons.Default.Folder else Icons.Default.PlayCircle,
        iconTint = if (f.isFolder) Accent else Ok,
        title = f.name,
        sub = when {
            f.isFolder -> "Pasta"
            f.sizeBytes > 0 -> humanBytes(f.sizeBytes) + (if (f.link.isBlank()) " · link na hora de tocar" else "")
            else -> if (f.link.isBlank()) "Link na hora de tocar" else ""
        },
        onClick = onClick,
    )
}

private fun humanBytes(b: Long): String {
    if (b <= 0) return ""
    val gb = b / (1024.0 * 1024 * 1024)
    return if (gb >= 1) String.format(java.util.Locale.US, "%.2f GB", gb).replace('.', ',')
    else "${b / (1024 * 1024)} MB"
}

private fun premiumLeftDays(a: DebridAccount): Int =
    if (a.premiumUntil <= 0) -1 else ((a.premiumUntil - System.currentTimeMillis()) / 86_400_000L).toInt()

private fun premiumLabel(a: DebridAccount): String {
    if (a.premiumUntil <= 0) return "Premium ativo"
    val d = premiumLeftDays(a)
    val date = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(a.premiumUntil))
    return if (d < 0) "Premium vencido" else "Premium até $date"
}

@Composable
private fun debridSwitch() = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = Accent,
    uncheckedThumbColor = TextTertiary, uncheckedTrackColor = BackgroundCard2, uncheckedBorderColor = Border,
)
