package com.aotv.app.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import com.aotv.app.data.remote.SourceBadge
import com.aotv.app.data.remote.extractSourceBadges
import com.aotv.app.data.remote.resolvePackBadges
import com.aotv.app.ui.common.pressScale
import com.aotv.app.ui.theme.*

/**
 * Uma fonte já traduzida pro que a tela precisa mostrar. O label cru dos addons Stremio vem
 * cheio de emoji, repete o título do filme e mistura tudo numa linha só. [parseSourceLabel]
 * quebra isso em pedaços e a linha desenha cada pedaço no seu lugar.
 */
data class SourceInfo(
    /** Nome do addon de origem ("FrostStream"). Linha principal. */
    val addon: String,
    /** Servidor/provedor dentro do addon ("Servidor Athena"). "" se não houver. */
    val server: String,
    /** "4K", "1080p", "720p"… "" se desconhecido. */
    val quality: String,
    /** "Dublado", "Legendado", "Original"… "" se desconhecido. */
    val language: String,
    /** Pills técnicas extras (tamanho, MP4, HTTP, verificado…). */
    val tags: List<String>,
    val fileName: String = "",
    val size: String = "",
    val seeds: Int = 0,
    val providers: List<String> = emptyList(),
    /** Selos extraídos do texto da fonte (Lote 19 item 9) — o pack com logo só troca a imagem. */
    val badges: List<SourceBadge> = emptyList(),
)

private val EMOJI = Regex(
    "[\\p{So}\\p{Cn}\\uFE0F\\u200D]|[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"
)

/** Tira emoji e separadores soltos que sobram no meio ("· ·" vira "·"). */
private fun clean(s: String): String = s
    .replace(EMOJI, " ")
    .replace(Regex("\\s*·\\s*(·\\s*)+"), " · ")
    .replace(Regex("\\s{2,}"), " ")
    .trim()
    .trim('·', '-', '|', ' ')

private val SIZE = Regex("""\b\d+([.,]\d+)?\s?(GB|MB)\b""", RegexOption.IGNORE_CASE)
private val SEEDS = Regex("""\b(\d+)\s*(seeds?|seeders?)\b""", RegexOption.IGNORE_CASE)
private val QUALITY_WORDS = Regex("""\b(4K|2160p?|1440p|1080p|720p|480p|360p|FHD|UHD|HDR|HD)\b""", RegexOption.IGNORE_CASE)
private val CODEC = Regex("""\b(x\.?264|h\.?264|avc|x\.?265|h\.?265|hevc|av1)\b""", RegexOption.IGNORE_CASE)
private val RELEASE = Regex("""\b(blu-?ray|remux|web-?dl|web-?rip|br-?rip|bd-?rip|hdtv|dvd-?rip)\b""", RegexOption.IGNORE_CASE)
private val ONLY_NUMBERS = Regex("""^[\d\s/.,%]+$""")

/**
 * Traduz o label cru de uma fonte em [SourceInfo].
 *
 * [mediaTitle] é o nome do filme/série aberto. Aparece repetido em toda linha de alguns addons,
 * então some daqui: a tela inteira já é sobre esse título.
 */
fun parseSourceLabel(
    rawLabel: String,
    addonName: String,
    qualityRank: Int,
    mediaTitle: String = "",
): SourceInfo {
    val label = clean(rawLabel)

    // Normaliza pra comparar título: sem acento, sem ano entre parênteses, sem pontuação.
    fun chave(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("\\(\\s*\\d{4}\\s*\\)"), " ")
        .replace(Regex("[^A-Za-z0-9]+"), " ")
        .trim().lowercase()

    val tituloChave = chave(mediaTitle)
    // Quebra pelos separadores comuns dos addons.
    val parts = label.split("·", "|", "•", "\n")
        .map { clean(it) }
        .filter { it.isNotBlank() }
        // Tira o nome do título. Comparação tolerante porque o addon escreve
        // "Tron O Legado (2010)" e o TMDB "Tron O Legado" — igualdade exata não pegava, e o
        // nome do filme acabava aparecendo como se fosse o servidor.
        .filterNot { p -> tituloChave.isNotBlank() && chave(p).let { it == tituloChave || it.startsWith(tituloChave) } }

    val quality = when {
        qualityRank >= 2160 -> "4K"
        qualityRank >= 1440 -> "1440p"
        qualityRank >= 1080 -> "1080p"
        qualityRank >= 720 -> "720p"
        qualityRank >= 480 -> "480p"
        else -> QUALITY_WORDS.find(label)?.value?.uppercase()?.replace("2160P", "4K") ?: ""
    }

    val language = parts.firstOrNull { p ->
        p.contains("dubl", true) || p.contains("legend", true) || p.contains("dual", true) ||
            p.equals("dub", true) || p.equals("leg", true) || p.contains("nacional", true)
    }?.let {
        when {
            it.contains("dubl", true) || it.equals("dub", true) || it.contains("nacional", true) -> "Dublado"
            it.contains("dual", true) -> "Dual áudio"
            else -> "Legendado"
        }
    } ?: ""

    // Servidor: pedaço que fala de servidor, senão o primeiro que sobrar sem ser qualidade/idioma.
    // Torrent não tem servidor, a origem (Bluray, WEB-DL) é o que diferencia uma da outra.
    val server = parts.firstOrNull { it.contains("servidor", true) || it.contains("sevidor", true) || it.contains("server", true) }
        ?: parts.firstOrNull { RELEASE.containsMatchIn(it) && it.length <= 28 }
        ?: parts.firstOrNull { p ->
            !QUALITY_WORDS.matches(p) && !p.contains("dubl", true) && !p.contains("legend", true) &&
                !ONLY_NUMBERS.matches(p) && !p.contains("dual", true) &&
                !p.contains("filme", true) && !p.contains("série", true) && !p.contains("serie", true) &&
                !SIZE.containsMatchIn(p) && p.length in 3..28 &&
                // Pedaço que começa igual ao título é o nome do filme, não servidor.
                !(tituloChave.isNotBlank() && chave(p).startsWith(tituloChave.take(8)))
        }
        ?: ""

    val tags = buildList {
        // Addon de torrent marca quem compartilha com 👤 (some na limpeza de emoji, então lê do rótulo cru).
        (SEEDS.find(label)?.groupValues?.get(1) ?: com.aotv.app.data.torrent.TorrentMagnet.seeders(rawLabel).takeIf { it > 0 }?.toString())
            ?.let { add("$it seeds") }
        SIZE.find(label)?.value?.let { add(it.uppercase()) }
        CODEC.find(label)?.value?.lowercase()?.let { c ->
            add(when { "av1" in c -> "AV1"; "265" in c || "hevc" in c -> "HEVC"; else -> "H.264" })
        }
        if (label.contains("HDR", true)) add("HDR")
        if (label.contains("verificad", true)) add("Verificado")
        if (label.contains("mp4", true)) add("MP4")
    }.distinct().take(3)

    return SourceInfo(
        addon = addonName.ifBlank { "Fonte" },
        server = if (server.equals(addonName, true)) "" else server,
        quality = quality,
        language = language,
        tags = tags,
        badges = extractSourceBadges(rawLabel, SIZE.find(label)?.value.orEmpty()),
    )
}

/** Cor da faixa de qualidade. 4K em dourado, o resto no azul do app, baixa resolução apagada. */
private fun qualityColor(q: String): Color = when {
    q == "4K" || q == "1440p" -> Gold
    q == "1080p" -> Accent
    q == "720p" -> TextSecondary
    else -> TextTertiary
}

/**
 * Linha de fonte do detalhe. Faixa de qualidade à esquerda, addon em destaque, servidor e
 * idioma embaixo, pills técnicas e os botões de tocar e baixar à direita.
 *
 * [cardPrefs] (Fase C) liga as prefs de streams: logo do addon, emblemas de tamanho/codec/
 * idioma e onde o tamanho aparece ("stats" no canto ou "pills" na linha de pills).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourceCard(
    info: SourceInfo,
    tag: String,
    tagColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDownload: (() -> Unit)? = null,
    note: String? = null,
    selected: Boolean = false,
    suggested: Boolean = false,
    focusedByDpad: Boolean = false,
    manualFocus: Boolean = false,
    /** URL do logo do addon ("" = sem logo, só o nome como antes). */
    logoUrl: String = "",
    cardPrefs: StreamCardPrefs = StreamCardPrefs(),
    /** Score do ranking, Lote 17 (v1.27.0): "#1 · 84" — null = sem ranking (não inventa). */
    scoreText: String? = null,
    /** Motivo do score em palavras simples ("1080p · rápido · 0 falhas"). */
    scoreReason: String? = null,
    /**
     * Frente 4 (item 4.3a, v1.52.0) — selo "Testada": resultado REAL desta
     * abertura ("tocou" / "falhou" / "probe"). Vazio = não testada agora.
     */
    testState: String = "",
    /**
     * Frente 4 (item 4.3b, v1.52.0) — tipo da fonte: "Debrid", "P2P",
     * "Direto", "Usenet". Vazio = não determinado (não inventa).
     */
    sourceType: String = "",
    /** Frente 4 (item 4.3c, v1.52.0): "padrao" / "addon" (texto cru) / "aiostreams" (modelo). */
    visualMode: String = "padrao",
    /** Texto cru do addon (releaseText/label) p/ o modo "addon" — dado bruto nunca reescrito. */
    rawText: String = "",
) {
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val focus = focused || focusedByDpad
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth().pressScale(interaction).clip(shape)
            // Selecionada com borda branca, como o card "720p / Selected" do Nuvio
            // (antes: fundo AccentSoft + borda Accent 1.dp). Foco D-pad não muda.
            .background(if (focus) AccentSoft else if (selected) Color.White.copy(alpha = 0.06f) else BackgroundCard2)
            .border(if (focus || selected) 2.dp else 1.dp, if (focus) FocusRing else if (selected) Color.White.copy(alpha = 0.9f) else Border, shape)
            .onFocusChanged { focused = it.isFocused }
            .then(if (manualFocus) Modifier.focusProperties { canFocus = false } else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            // REMODEL v1.44.0: card compacto (16.dp → 12.dp, respiro 12.dp → 8.dp)
            // p/ a folha de fontes caber mais versões na tela. Só visual — a
            // lógica de resolução/ranking não muda.
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Selo do selecionado com check, como o Nuvio marca a faixa/qualidade ativa.
        if (selected || suggested) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Default.Check, null, tint = Accent, modifier = Modifier.size(13.dp))
            Text(if (selected) "Tocando agora" else "Melhor opção", color = Accent,
                fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
        }
        // Frente 4 (item 4.3a, v1.52.0) — selo "Testada" por fonte: só o que
        // aconteceu DE VERDADE nesta abertura (tocou / falhou / respondeu na
        // sonda). Sem resultado, nada aparece — nunca inventa teste.
        if (testState.isNotBlank()) {
            val (tIcon, tColor, tLabel) = when (testState) {
                "tocou" -> Triple(Icons.Default.CheckCircle, Ok, "Testada · tocou")
                "falhou" -> Triple(Icons.Default.ErrorOutline, LiveRed, "Testada · não carregou")
                else -> Triple(Icons.Default.NetworkCheck, TextSecondary, "Testada · respondeu na sonda")
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(tIcon, null, tint = tColor, modifier = Modifier.size(13.dp))
                Text(tLabel, color = tColor, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val font = androidx.compose.ui.platform.LocalDensity.current.fontScale
            if (maxWidth < (280f * font.coerceAtLeast(1f)).dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceIdentity(info, Modifier.fillMaxWidth(), logoUrl, cardPrefs.showLogo)
                SourceStats(info, cardPrefs.showSize && !cardPrefs.sizeAsPill)
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                SourceIdentity(info, Modifier.weight(1f), logoUrl, cardPrefs.showLogo)
                SourceStats(info, cardPrefs.showSize && !cardPrefs.sizeAsPill)
            }
        }

        // Selos com logo (Lote 19 item 9): quando há pack carregado e o toggle
        // está ligado, os selos extraídos do texto ganham a imagem do pack
        // (só os que o pack cobre — o resto continua como texto). Sem pack,
        // a lista fica vazia e a fileira abaixo desenha os pills de sempre.
        val logoBadges = remember(info.badges, cardPrefs.packBadges, cardPrefs.logoBadgesEnabled) {
            if (!cardPrefs.logoBadgesEnabled) emptyList()
            else resolvePackBadges(info.badges, cardPrefs.packBadges)
                .filter { it.imageUrl != null }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    // Frente 4 (item 4.3b, v1.52.0) — tipo da fonte no 1º pill,
                    // com ícone: Debrid ⚡ (dourado), P2P (nós), Direto (globo).
                    if (sourceType.isNotBlank()) SourceTypePill(sourceType)
                    if (visualMode == "padrao") {
                        if (logoBadges.isNotEmpty()) {
                            // Fileira de selos com logo, estilo Fusion/Elite: 4K,
                            // Dolby Vision, DTS-HD MA… e o SIZE como pill de texto.
                            logoBadges.forEach { badge -> LogoBadge(badge) }
                            if (cardPrefs.showSize && info.size.isNotBlank()) SourcePill("SIZE ${info.size}")
                        } else {
                            if (info.quality.isNotBlank()) com.aotv.app.ui.common.Badge(info.quality,
                                if (info.quality in listOf("4K", "2K")) Gold else Accent)
                            // "pills": o tamanho sai do canto e vira pill aqui (só o que o provider informou).
                            if (cardPrefs.sizeAsPill && cardPrefs.showSize && info.size.isNotBlank()) SourcePill(info.size)
                            info.tags.filter { cardPrefs.showCodec || it !in CODEC_TAGS }.take(10).forEach { SourcePill(it) }
                            if (cardPrefs.showLang && info.language.isNotBlank()) SourcePill(info.language)
                        }
                    }
                    if (tag.isNotBlank()) com.aotv.app.ui.common.Badge(tag, tagColor)
                }
                // Frente 4 (item 4.3c, v1.52.0) — modos alternativos de exibição:
                // "addon" mostra o texto CRU que o addon mandou (dado bruto,
                // sem reescrever); "aiostreams" mostra a linha única no modelo
                // do formatador do AIOStreams, montada só do que já sabemos.
                if (visualMode == "addon" && rawText.isNotBlank()) Text(
                    rawText, color = if (focus) TextOnLight else Color.White,
                    fontSize = 13.sp, lineHeight = 18.sp, maxLines = 5, overflow = TextOverflow.Ellipsis,
                )
                if (visualMode == "aiostreams") Text(
                    aiostreamsLine(info), color = if (focus) TextOnLight else Color.White,
                    fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (info.providers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    info.providers.distinct().take(3).forEach { SourcePill(it) }
                    if (info.providers.distinct().size > 3) SourcePill("+${info.providers.distinct().size - 3}")
                }
            }
            if (onDownload != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onDownload), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Download, "Baixar", tint = TextPrimary, modifier = Modifier.size(20.dp))
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (focus) FocusSurface else FillTint.copy(alpha = .1f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, tint = if (focus) OnFocusSurface else TextPrimary, modifier = Modifier.size(24.dp))
            }
        }
        if (note != null) Text(note, color = Gold, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // Score do ranking (Lote 17): uma linha só, com o motivo — o que faz
        // o #1 ser o #1. Sem score, nada aparece (não inventa número).
        if (scoreText != null) Text(
            scoreText + (scoreReason?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()),
            color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (info.fileName.isNotBlank()) Text(info.fileName, color = TextTertiary, fontSize = 11.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Pills de codec (Fase C): escondidas quando o emblema de codec está desligado. */
private val CODEC_TAGS = setOf("HEVC", "AV1", "H.264")

@Composable
private fun SourceIdentity(info: SourceInfo, modifier: Modifier, logoUrl: String = "", showLogo: Boolean = true) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Logo do addon (Fase C): círculo de 36dp. Sem logo, só o nome como antes.
        if (showLogo && logoUrl.isNotBlank()) AsyncImage(
            model = logoUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(36.dp).clip(CircleShape),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(info.addon.ifBlank { "Fonte" }, color = TextPrimary, fontSize = 16.sp, lineHeight = 21.sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (info.server.isNotBlank()) Text(info.server, color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SourceStats(info: SourceInfo, showSize: Boolean = true) {
    if (!showSize && info.seeds <= 0) return
    if (showSize && info.size.isBlank() && info.seeds <= 0) return
    Column(horizontalAlignment = Alignment.End) {
        if (showSize && info.size.isNotBlank()) Text(info.size, color = TextPrimary, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
        if (info.seeds > 0) Text("${info.seeds} seeds", color = TextTertiary, fontSize = 11.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun SourcePill(text: String) {
    Text(
        text,
        color = TextSecondary,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = ManropeFontFamily,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(FillSubtle)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * Um selo com logo (Lote 19 item 9, v1.29.0). A imagem vem da URL do pack,
 * com o cache do Coil (não baixa de novo a cada abertura da folha). Enquanto
 * carrega, ocupa o espaço sem piscar; se falhar, volta a ser pill de texto
 * com o rótulo — o card nunca fica com um buraco no lugar do selo.
 */
@Composable
fun LogoBadge(badge: SourceBadge, modifier: Modifier = Modifier) {
    val url = badge.imageUrl.orEmpty()
    if (url.isBlank()) {
        SourcePill(badge.label)
        return
    }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = badge.label,
        contentScale = ContentScale.Fit,
        modifier = modifier.height(20.dp),
        loading = { Box(Modifier.height(20.dp).width(28.dp)) {} },
        error = { SourcePill(badge.label) },
    )
}

/**
 * Pôster de um filme da coleção. Traz o NÚMERO da ordem cronológica no canto e marca o
 * título que está aberto agora, pra pessoa se localizar dentro da franquia.
 */
@Composable
fun CollectionPoster(
    order: Int,
    movie: com.aotv.app.domain.model.MovieItem,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    // O número da ordem ocupa o canto, então o pôster sai sem etiqueta (igual ao webOS).
    Box(Modifier.width(128.dp)) {
        com.aotv.app.ui.common.PosterCard(
            item = movie, onClick = onClick, modifier = Modifier.fillMaxWidth(), showTag = false,
            caption = movie.title, sub = if (isCurrent) "Assistindo" else movie.year.ifBlank { "Sem data" }, highlight = isCurrent,
        )
        // Selo da ordem. Accent no filme atual, escuro nos outros.
        Box(
            Modifier
                .padding(8.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(if (isCurrent) Accent else Color.Black.copy(alpha = 0.72f))
                .border(1.dp, if (isCurrent) Accent else Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                order.toString(),
                color = if (isCurrent) OnAccent else Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = SoraFontFamily,
            )
        }
    }
}

// ── Frente 4 (item 4.3b/c, v1.52.0) ─────────────────────────────────────────

/** Pill do TIPO da fonte com ícone: Debrid ⚡, P2P, Direto, Usenet/NNTP.
 *  NOVO 1 (lote v1.53.0): o tipo ficou mais específico ("Debrid · em cache",
 *  "Debrid · vai baixar", "Usenet · NNTP", "HTTPS"/"HTTP") — o ícone casa
 *  pelo PREFIXO, então os rótulos novos mantêm o visual de antes. */
@Composable
fun SourceTypePill(type: String) {
    val (icon, tint) = when {
        type.startsWith("Debrid", true) -> Icons.Default.Bolt to Gold
        type.equals("P2P", true) -> Icons.Default.Hub to TextSecondary
        type.startsWith("Usenet", true) || type.equals("NNTP", true) -> Icons.Default.Hub to TextSecondary
        else -> Icons.Default.Language to Accent
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(12.dp))
        Text(type, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Linha única no modelo do formatador do AIOStreams (item 4.3c): qualidade,
 * código, áudio/idioma, tamanho e seeders, na ordem canônica, separados por
 * " | ". Montada SÓ do que o [SourceInfo] já tem de fato — campo vazio some
 * da linha (nunca inventa).
 */
internal fun aiostreamsLine(info: SourceInfo): String = listOf(
    info.quality,
    info.tags.firstOrNull { it in CODEC_TAGS },
    info.language,
    info.size,
    info.seeds.takeIf { it > 0 }?.let { "👤 $it" },
).filterNotNull().filter { it.isNotBlank() }.joinToString(" | ")
