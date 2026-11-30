package com.aotv.app.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.aotv.app.data.local.DayRanks
import com.aotv.app.data.local.PosterInfo
import com.aotv.app.data.local.SourceQuality
import com.aotv.app.data.local.dayString
import com.aotv.app.data.local.fresh
import com.aotv.app.data.local.posterKey
import com.aotv.app.domain.model.MediaType
import com.aotv.app.domain.model.MovieItem
import com.aotv.app.domain.model.yearRange
import com.aotv.app.ui.theme.Accent
import com.aotv.app.ui.theme.Gold
import com.aotv.app.ui.theme.Inter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Ranking, resumo das fontes e cor dos pôsteres. Nulo em prévia, e aí o cartão sai sem eles. */
val LocalPosterInfo = staticCompositionLocalOf<PosterInfo?> { null }

/**
 * Ranking de hoje e resumo das fontes, lidos uma vez na raiz do app. Antes cada pôster abria dois coletores
 * (um por fluxo), e uma tela cheia tem dezenas de pôsteres.
 */
val LocalPosterRanks = staticCompositionLocalOf<State<DayRanks?>?> { null }
val LocalPosterQuality = staticCompositionLocalOf<State<Map<String, SourceQuality>>?> { null }

// ── Regras da etiqueta e da faixa (iguais ao webOS) ─────────────────────────

internal val GENRE_SHORT = mapOf(
    28 to "Ação", 12 to "Aventura", 16 to "Animação", 35 to "Comédia", 80 to "Crime", 99 to "Documentário",
    18 to "Drama", 10751 to "Família", 14 to "Fantasia", 36 to "História", 27 to "Terror", 10402 to "Música",
    9648 to "Mistério", 10749 to "Romance", 878 to "Ficção", 10770 to "Telefilme", 53 to "Suspense",
    10752 to "Guerra", 37 to "Faroeste", 10759 to "Ação", 10762 to "Infantil", 10763 to "Notícias",
    10764 to "Reality", 10765 to "Ficção", 10766 to "Novela", 10767 to "Talk show", 10768 to "Guerra",
)

internal val LANG_TAG = mapOf(
    "es" to "Espanhol", "fr" to "Francês", "de" to "Alemão", "it" to "Italiano", "ja" to "Japonês",
    "ko" to "Coreano", "zh" to "Chinês", "cn" to "Chinês", "hi" to "Indiano", "ta" to "Indiano",
    "te" to "Indiano", "ml" to "Indiano", "kn" to "Indiano", "th" to "Tailandês", "tr" to "Turco",
    "da" to "Dinamarquês", "sv" to "Sueco", "no" to "Norueguês", "nb" to "Norueguês", "fi" to "Finlandês",
    "pl" to "Polonês", "ru" to "Russo", "nl" to "Holandês", "ar" to "Árabe", "he" to "Hebraico",
    "id" to "Indonésio", "tl" to "Filipino", "uk" to "Ucraniano", "fa" to "Persa", "is" to "Islandês",
)

internal data class PosterTag(val text: String, val top: Boolean = false)

private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")

/** Etiqueta do topo. Ranking de hoje, estreia, idioma original ou nota alta, nessa ordem. */
internal fun posterTag(item: MovieItem, rank: Int, today: String, monthAgo: String): PosterTag? {
    if (rank > 0) return PosterTag("#$rank Hoje", top = rank <= 3)
    val d = item.releaseDate.takeIf { DATE.matches(it) }
    if (d != null && d > today) return PosterTag("Em breve")
    if (d != null && d > monthAgo) return PosterTag(if (item.type == MediaType.SERIES) "Série nova" else "Novo")
    val lang = if (item.originalLanguage == "pt") {
        if ("PT" in item.originCountry) "Português" else "Nacional"
    } else LANG_TAG[item.originalLanguage]
    if (lang != null) return PosterTag(lang)
    if (item.rating >= 8 && item.voteCount >= 500) return PosterTag("Imperdível")
    return null
}

/** Ano e gênero curto da faixa de baixo. Série com dado de fim mostra o intervalo ("1998–2008", "1998–"); sem dado, só o início — igual ao catálogo. Sem nenhum dos dois fica Filme ou Série. */
internal fun stripParts(item: MovieItem): List<String> {
    val genre = item.genreIds.firstNotNullOfOrNull { GENRE_SHORT[it] }
    return listOfNotNull(item.yearRange().ifBlank { null }, genre)
        .ifEmpty { listOf(if (item.type == MediaType.SERIES) "Série" else "Filme") }
}

internal fun ratingText(r: Double) = String.format(Locale.US, "%.1f", r).replace('.', ',')

/** Rótulo da resolução. Abaixo de 720p não vira selo. */
internal fun qualityLabel(q: Int) = when {
    q >= 2160 -> "4K"
    q >= 1440 -> "2K"
    q >= 1080 -> "1080p"
    q >= 720 -> "720p"
    else -> null
}

/**
 * Matiz dominante (média pesada pela saturação), de 0 a 359. -1 é pôster sem cor ou com cores
 * que se anulam (azul com laranja), que ficam no cinza claro.
 */
internal fun hueOf(argb: IntArray): Int {
    var x = 0.0
    var y = 0.0
    var w = 0.0
    for (p in argb) {
        val r = (p shr 16 and 0xFF) / 255.0
        val g = (p shr 8 and 0xFF) / 255.0
        val b = (p and 0xFF) / 255.0
        val max = maxOf(r, g, b)
        val c = max - minOf(r, g, b)
        if (c < 0.1) continue
        val sector = when (max) {
            r -> (g - b) / c
            g -> (b - r) / c + 2
            else -> (r - g) / c + 4
        }
        val a = sector * PI / 3
        val wt = c * max
        x += cos(a) * wt
        y += sin(a) * wt
        w += wt
    }
    if (argb.isEmpty() || w / argb.size < 0.05 || sqrt(x * x + y * y) < w * 0.4) return -1
    val hue = (atan2(y, x) * 180 / PI).roundToInt()
    return if (hue < 0) hue + 360 else hue
}

/** Cor pastel da etiqueta e da faixa. Texto escuro por cima passa de 9:1 de contraste. */
internal fun tintColor(hue: Int?): Color =
    if (hue == null || hue < 0) Color.hsl(220f, 0.09f, 0.84f) else Color.hsl(hue.toFloat(), 0.58f, 0.80f)

/** Matiz do pôster reduzido a 8 por 12. null quando o bitmap não deixa ler. */
private fun posterHue(bmp: Bitmap): Int? = runCatching {
    val small = Bitmap.createScaledBitmap(bmp, 8, 12, true)
    val px = IntArray(96)
    small.getPixels(px, 0, 8, 0, 0, 8, 12)
    if (small !== bmp) small.recycle()
    hueOf(px)
}.getOrNull()

/** Matiz do drawable JÁ exibido na tela, subamostrado para 8×12. Bitmap de hardware não deixa
 * ler pixel: copia para software antes (em Dispatchers.Default, pelo chamador).
 * BLINDADO (Lote 13, v1.23.0 — Bug 1 da TV): qualquer falha aqui (cópia null, bitmap
 * reciclado, GPU da TV sem readback) devolve null em vez de derrubar o app — a matiz
 * fica null e o pôster usa a cor padrão. */
private fun hueFromDrawable(drawable: Drawable): Int? = runCatching {
    val bmp = (drawable as? BitmapDrawable)?.bitmap ?: return@runCatching null
    if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return@runCatching null
    if (bmp.config == Bitmap.Config.HARDWARE) {
        val soft = bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
        val h = posterHue(soft)
        runCatching { soft.recycle() }
        h
    } else {
        posterHue(bmp)
    }
}.getOrNull()

/** Espera o load() restaurar os tints salvos (no máximo 5 s): sem isso, a matiz inicial
 * null dispara a leitura do disco antes do salvo chegar. */
private suspend fun PosterInfo.waitTintsLoaded() {
    if (tintsLoaded.value) return
    withTimeoutOrNull(5_000) { tintsLoaded.first { it } }
}

// ── Cartão ──────────────────────────────────────────────────────────────────

private val INK = Color(0xFF121316)
private val TOP_INK = Color(0xFF062019)
private val CHIP = RoundedCornerShape(5.dp)
private val TAG_SHAPE = RoundedCornerShape(bottomStart = 7.dp, bottomEnd = 7.dp)

internal val DolbyIcon: ImageVector by lazy {
    ImageVector.Builder("dolby", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M1 5h3.5a7 7 0 0 1 0 14H1zM23 5h-3.5a7 7 0 0 0 0 14H23z"), fill = SolidColor(Color.White))
        .build()
}

/**
 * Pôster do catálogo igual ao do webOS. Etiqueta no topo, faixa de ano, gênero e nota na cor
 * tirada do pôster e, no canto, o que as fontes dos addons têm (4K, Remux, BluRay, WEB-DL, DV,
 * HDR10+, Dolby, DUB — Lote 11, v1.21.0). [badge] troca a etiqueta por um selo da tela e tira
 * os selos de qualidade, [typeBadge] mostra Filme ou Série e [showTag] falso tira a etiqueta
 * (franquia, que tem o número no canto). Título embaixo quando [caption] não é nulo.
 */
@Composable
fun PosterCard(
    item: MovieItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = item.title,
    sub: String? = null,
    highlight: Boolean = false,
    badge: String? = null,
    typeBadge: Boolean = false,
    showTag: Boolean = true,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    /** Falso esconde a etiqueta do topo e os selos de qualidade (Fase B, modo compacto). */
    showBadges: Boolean = true,
    /** Falso esconde SÓ os selos de qualidade/fonte (Lote 11, v1.21.0 — ligados por padrão). */
    showQualityBadges: Boolean = true,
    /** Raio dos cantos do pôster (Fase B, configurável na página Layout). */
    cornerRadius: Dp = 14.dp,
) {
    val visual = rememberPosterVisual(item, badge, typeBadge, showTag, showBadges = showBadges, showQualityBadges = showQualityBadges)
    val unit = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f).dp
    // decor estável por item/visual: lambda nova a cada composição tornava o
    // card não-pulável. Só desenha depois que a imagem carregou (loaded).
    val decor: @Composable BoxScope.() -> Unit = remember(item, visual, unit) {
        { if (visual.loaded) PosterDecorations(item, visual, unit = unit, imageBottom = unit * 22) }
    }
    Column(modifier) {
        // Pôster personalizado (Lote 19, item 3): com modelo de link definido,
        // a arte vem dele ({imdb_id} não existe no card — vira vazio); sem
        // modelo ou sem dado, o pôster normal do TMDB/addon.
        val customPoster = rememberCustomPosterUrl(
            tmdbId = item.tmdbId,
            imdbId = null,
            type = item.type.name.lowercase(),
            shape = "poster",
            fallback = item.posterUrl.ifBlank { item.backdropUrl }.ifBlank { null },
        )
        MediaPosterCard(
            title = item.title,
            imageUrl = customPoster,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier.fillMaxWidth(),
            cleanPoster = true,
            progress = progress,
            imageBottom = unit * 22,
            onImage = visual.onImage,
            onImageError = visual.onImageError,
            cornerRadius = cornerRadius,
            decor = decor,
        )
        if (caption != null) PosterCaption(caption, sub, highlight)
    }
}

/**
 * Matiz dominante do pôster pela URL, numa leitura de 8 por 12 pixels. Com
 * o cache ligado (memória e disco): a leitura reaproveita o pôster já
 * baixado em vez de baixar de novo, e o resultado fica guardado para a
 * próxima abertura. Null quando a leitura falha (sem crash — o chamador
 * decide se tenta de novo). Só o caminho do detalhe/Hero usa esta leitura;
 * a leitura antecipada dos cartões continua só do disco (ver
 * [rememberPosterVisual]).
 */
private suspend fun readPosterHue(
    context: Context,
    url: String,
    // Políticas de cache do chamador (padrão: tudo ligado — o caminho do
    // detalhe/Hero). Os cartões passam DISABLED (ver [rememberPosterVisual]):
    // a leitura 8×12 é descartável e nunca vai p/ o cache de memória.
    memory: CachePolicy = CachePolicy.ENABLED,
    network: CachePolicy = CachePolicy.ENABLED,
): Int? {
    val small = context.imageLoader.execute(
        ImageRequest.Builder(context).data(url).size(8, 12).precision(Precision.INEXACT).scale(Scale.FILL)
            .allowHardware(false).memoryCachePolicy(memory).networkCachePolicy(network).build(),
    )
    val bmp = (small.drawable as? BitmapDrawable)?.bitmap ?: return null
    return withContext(Dispatchers.Default) { posterHue(bmp) }
}

/**
 * Brilho (0–100) e croma (0–100) MÉDIOS do pôster — o quão escuro e o quão
 * colorido ele é (Lote 19, v1.48.0). O gradiente do fundo do detalhe usa os
 * dois para não sair preto num pôster escuro (Dexter) nem numa cor agressiva
 * num pôster acinzentado (a matiz de pôster escuro é pouco confiável).
 */
internal data class PosterShade(val brightness: Int, val chroma: Int)

/** Brilho/croma médios de uma leitura 8 por 12 (mesma amostra da matiz). */
private fun posterShade(bmp: Bitmap): PosterShade? = runCatching {
    val small = Bitmap.createScaledBitmap(bmp, 8, 12, true)
    val px = IntArray(96)
    small.getPixels(px, 0, 8, 0, 0, 8, 12)
    if (small !== bmp) small.recycle()
    var lum = 0.0
    var chroma = 0.0
    for (p in px) {
        val r = (p shr 16 and 0xFF) / 255.0
        val g = (p shr 8 and 0xFF) / 255.0
        val b = (p and 0xFF) / 255.0
        val max = maxOf(r, g, b)
        lum += 0.2126 * r + 0.7152 * g + 0.0722 * b
        chroma += max - minOf(r, g, b)
    }
    PosterShade((lum / px.size * 100).roundToInt(), (chroma / px.size * 100).roundToInt())
}.getOrNull()

/** Lê o pôster 8×12 (memória ligada — no detalhe a matiz já o trouxe ao cache) e mede o brilho/croma. */
private suspend fun readPosterShade(context: Context, url: String): PosterShade? {
    val small = context.imageLoader.execute(
        ImageRequest.Builder(context).data(url).size(8, 12).precision(Precision.INEXACT).scale(Scale.FILL)
            .allowHardware(false).memoryCachePolicy(CachePolicy.ENABLED).networkCachePolicy(CachePolicy.ENABLED).build(),
    )
    val bmp = (small.drawable as? BitmapDrawable)?.bitmap ?: return null
    return withContext(Dispatchers.Default) { posterShade(bmp) }
}

/**
 * Brilho/croma do pôster pela URL, na mesma leitura da matiz ([rememberPosterHue]).
 * Cache em "chave#shade" (ver [com.aotv.app.data.local.PosterInfo.shade]).
 */
@Composable
internal fun rememberPosterShade(item: MovieItem): PosterShade? {
    val info = LocalPosterInfo.current
    val key = posterKey(item)
    var shade by remember(key) { mutableStateOf(info?.shade(key)?.let { PosterShade(it.first, it.second) }) }
    val readShade = remember(key) { shade == null && info != null && key.isNotEmpty() && item.posterUrl.startsWith("https://image.tmdb.org/") }
    val context = LocalContext.current
    if (readShade) LaunchedEffect(key) {
        info?.waitTintsLoaded()
        val cached = info?.shade(key)
        if (cached != null) { shade = PosterShade(cached.first, cached.second); return@LaunchedEffect }
        var s = runCatching { readPosterShade(context, item.posterUrl) }.getOrNull()
        if (s == null) {
            delay(500)
            s = runCatching { readPosterShade(context, item.posterUrl) }.getOrNull()
        }
        val v = s ?: return@LaunchedEffect
        shade = v
        info?.putShade(key, v.brightness, v.chroma)
    }
    return shade
}

/**
 * Matiz dominante do pôster (0–359, null sem cor ou sem leitura). A cor sai de uma
 * leitura de 8 por 12 pixels, vinda do cache em disco, que nunca é desenhada.
 * O cartão parado na tela usa a mesma leitura em [rememberPosterVisual].
 */
@Composable
internal fun rememberPosterHue(item: MovieItem): Int? {
    val info = LocalPosterInfo.current
    val key = posterKey(item)
    var hue by remember(key) { mutableStateOf(if (key.isEmpty()) null else info?.tint(key)) }
    // Só pôster do TMDB e só enquanto não tem cor salva.
    val readHue = remember(key) { hue == null && info != null && key.isNotEmpty() && item.posterUrl.startsWith("https://image.tmdb.org/") }
    val context = LocalContext.current
    // Sem pôster exibido aqui para esperar (o destaque mostra o backdrop): a leitura
    // de 8 por 12 pixels baixa sozinha e grava no cache, para o cartão reaproveitar.
    // Espera o load() e confere o salvo antes: sem isso, a matiz inicial null
    // (o salvo ainda não chegou) disparava a leitura em rajada na abertura.
    if (readHue) LaunchedEffect(key) {
        info?.waitTintsLoaded()
        val cached = info?.tint(key)
        if (cached != null) { hue = cached; return@LaunchedEffect }
        // Blindado (Lote 13, v1.23.0): falha no disco não derruba o app.
        // Hotfix v1.47.1 (Fix 4): a leitura usa o cache (antes o DISABLED
        // baixava o pôster de novo a cada abertura) e tenta 1x de novo após
        // 500 ms — na internet lenta a primeira tentativa falha e o detalhe
        // ficava sem o gradiente do pôster até reabrir.
        var h = runCatching { readPosterHue(context, item.posterUrl) }.getOrNull()
        if (h == null) {
            delay(500)
            h = runCatching { readPosterHue(context, item.posterUrl) }.getOrNull()
        }
        val hueValue = h ?: return@LaunchedEffect
        hue = hueValue
        info?.putTint(key, hueValue)
    }
    return hue
}

internal data class PosterVisual(
    val tint: Color,
    val tag: PosterTag?,
    val quality: SourceQuality?,
    val onImage: ((Drawable) -> Unit)?,
    /** True quando a imagem exibida carregou — as decorações só desenham aí. */
    val loaded: Boolean = false,
    /** True quando a matiz ainda precisa ser lida do drawable exibido (nada
     * em cache). A TV usa para desligar o hardware bitmap só nesse caso —
     * com fromDisplayed = false (Lote 13, v1.23.0) fica false e o bitmap
     * de hardware continua ligado na TV. */
    val huePending: Boolean = false,
    /** Fallback 8×12 quando a imagem não carregou (sem bitmap exibido para ler). */
    val onImageError: (() -> Unit)? = null,
)

@Composable
internal fun rememberPosterVisual(
    item: MovieItem,
    badge: String? = null,
    typeBadge: Boolean = false,
    showTag: Boolean = true,
    requestQuality: Boolean = true,
    /** Falso esconde a etiqueta automática do topo e os selos de qualidade (Fase B, compacto). */
    showBadges: Boolean = true,
    /**
     * Falso esconde SÓ os selos de qualidade/fonte (4K, Remux, BluRay, WEB-DL,
     * DV, HDR10+, DUB). Lote 11 (v1.21.0): decisão do Davi, LIGADO por padrão —
     * separado do [showBadges] da Fase B, que continua controlando a etiqueta
     * do topo (desligada por padrão). A leitura das fontes só é pedida quando
     * estes selos estão ligados: sem eles, nada aparece em lugar nenhum.
     */
    showQualityBadges: Boolean = true,
    /**
     * Falso na TV (Lote 13, v1.23.0 — Bug 1): a matiz NUNCA sai do drawable
     * exibido. Ler pixel do bitmap na tela é readback da GPU + cópia de
     * hardware bitmap — suspeito do crash da Início da TV, que só acontece
     * quando os pôsteres terminam de carregar. Com false, a matiz vem só
     * da leitura 8×12 do disco (o LaunchedEffect abaixo), que já existe;
     * sem ela, a faixa usa a cor padrão. O celular mantém true (default)
     * e não muda nada.
     */
    fromDisplayed: Boolean = true,
): PosterVisual {
    val info = LocalPosterInfo.current
    val key = posterKey(item)
    val ranks = LocalPosterRanks.current?.value
    val qualityMap = LocalPosterQuality.current
    // O cartão só recompõe quando o resumo dele muda, e não a cada resumo novo de qualquer título.
    val quality by remember(key, qualityMap, badge, showQualityBadges) {
        derivedStateOf { qualityMap?.value?.get(key)?.takeIf { showQualityBadges && badge == null && it.fresh(System.currentTimeMillis()) } }
    }

    var hue by remember(key) { mutableStateOf(if (key.isEmpty()) null else info?.tint(key)) }
    // Só pôster do TMDB e só enquanto não tem cor salva. A cor sai do bitmap
    // JÁ exibido (onImage) — nada de segundo decode. O execute 8×12 só entra
    // no fallback (onImageError), quando a imagem não carregou.
    val readHue = remember(key) { hue == null && info != null && key.isNotEmpty() && item.posterUrl.startsWith("https://image.tmdb.org/") }
    var loaded by remember(key) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Sempre presente: marca a imagem como carregada (as decorações dependem
    // disso) e, quando falta a matiz, tira ela do drawable exibido — salvo
    // na TV, onde fromDisplayed é false (Lote 13, v1.23.0).
    val onImage = remember(key, readHue, fromDisplayed) { { drawable: Drawable ->
        loaded = true
        if (readHue && fromDisplayed) {
            scope.launch(Dispatchers.Default) {
                if (hue != null) return@launch
                // Espera os salvos: na abertura, a matiz inicial null disparava
                // a cópia do bitmap (readback da GPU) mesmo com a cor salva.
                info?.waitTintsLoaded()
                val cached = info?.tint(key)
                if (cached != null) { hue = cached; return@launch }
                if (hue != null) return@launch
                val h = hueFromDrawable(drawable) ?: return@launch
                hue = h
                info?.putTint(key, h)
            }
        }
    } }
    // Só quando a imagem não carregou: espera o load() restaurar os tints
    // salvos, confere o cache e só então faz a leitura 8×12 do disco.
    // Blindado (Lote 13, v1.23.0): falha no disco não derruba o app.
    val onImageError = remember(key, readHue) { {
        if (readHue) {
            scope.launch {
                info?.waitTintsLoaded()
                if (hue != null) return@launch
                val cached = info?.tint(key)
                if (cached != null) { hue = cached; return@launch }
                // Hotfix v1.47.1 (Fix 4): tenta 1x de novo após 500 ms — na
                // internet lenta a primeira tentativa falha e a matiz ficava
                // sem leitura até reabrir. Mesmas políticas de antes (sem
                // memória; rede ligada — a imagem falhou, só a rede resolve).
                var h = runCatching { readPosterHue(context, item.posterUrl, CachePolicy.DISABLED, CachePolicy.ENABLED) }.getOrNull()
                if (h == null) {
                    delay(500)
                    h = runCatching { readPosterHue(context, item.posterUrl, CachePolicy.DISABLED, CachePolicy.ENABLED) }.getOrNull()
                }
                val hueValue = h ?: return@launch
                hue = hueValue
                info?.putTint(key, hueValue)
            }
        }
    } }
    // Matiz cedo, em paralelo com o download da imagem: leitura 8×12 só do
    // disco (sem rede — sem isso, o execute baixaria o pôster de novo em
    // paralelo com o AsyncImage). Evita a cópia do bitmap exibido (readback
    // da GPU + escala da imagem inteira) na maioria dos casos, e a matiz
    // costuma chegar junto com a imagem — a faixa já nasce com a cor certa,
    // sem uma segunda recomposição por cartão. Sem pôster no disco, o
    // execute falha e a matiz sai do onImage, como antes (nada se perde).
    if (readHue) LaunchedEffect(key) {
        info?.waitTintsLoaded()
        val cached = info?.tint(key)
        if (cached != null) { hue = cached; return@LaunchedEffect }
        // Blindado (Lote 13, v1.23.0): falha no disco não derruba o app.
        // Na TV este é o ÚNICO caminho da matiz (fromDisplayed = false).
        // Hotfix v1.47.1 (Fix 4): tenta 1x de novo após 500 ms — o pôster
        // pode ter chegado ao disco nesse meio-tempo (o AsyncImage baixa
        // em paralelo). Políticas intactas: só do disco, sem rede — o
        // networkCachePolicy DISABLED do Coil PROÍBE a rede, não o disco.
        var h = runCatching { readPosterHue(context, item.posterUrl, CachePolicy.DISABLED, CachePolicy.DISABLED) }.getOrNull()
        if (h == null) {
            delay(500)
            h = runCatching { readPosterHue(context, item.posterUrl, CachePolicy.DISABLED, CachePolicy.DISABLED) }.getOrNull()
        }
        val hueValue = h ?: return@LaunchedEffect
        hue = hueValue
        info?.putTint(key, hueValue)
    }
    // Cartão parado na tela por 0,7 s pede a leitura das fontes. Saiu antes da vez, sai da fila.
    // Sem selos de qualidade nem pede: a leitura não aparece em lugar nenhum.
    if (showQualityBadges && requestQuality && info != null && badge == null && key.isNotEmpty()) LaunchedEffect(key) {
        delay(700)
        info.want(item)
        try { awaitCancellation() } finally { info.unwant(item) }
    }

    val days = remember { dayString() to dayString(30) }
    val tag = when {
        !showTag -> null
        badge != null -> PosterTag(badge)
        typeBadge -> PosterTag(if (item.type == MediaType.SERIES) "Série" else "Filme")
        !showBadges -> null
        else -> posterTag(item, info?.rankOf(ranks, item) ?: 0, days.first, days.second)
    }
    // A cor da faixa entra na hora. Animada, recompunha o cartão inteiro a cada quadro por 300 ms.
    val tint = tintColor(hue)
    // Na TV a matiz nunca sai do drawable exibido: huePending false desliga
    // o allowHardware(false) do TvPoster (Lote 13, v1.23.0).
    return PosterVisual(tint, tag, quality, onImage, loaded, readHue && fromDisplayed, onImageError)
}

@Composable
internal fun BoxScope.PosterDecorations(
    item: MovieItem,
    visual: PosterVisual,
    unit: Dp = 1.dp,
    textUnit: TextUnit = 1.sp,
    imageBottom: Dp = 0.dp,
) {
    visual.tag?.let { TagChip(it, visual.tint, Modifier.align(Alignment.TopCenter), unit, textUnit) }
    visual.quality?.let { QualityChips(it, Modifier.align(Alignment.TopEnd), unit, textUnit) }
    if (item.rating > 0) RatingBadge(item.rating, Modifier.align(Alignment.BottomStart).padding(start = unit * 6, bottom = imageBottom + unit * 6), unit, textUnit)
    Strip(item, visual.tint, Modifier.align(Alignment.BottomCenter), unit, textUnit)
}

/** Selo de nota sobre o pôster (estilo Nuvio): estrela dourada + nota num chip escuro. */
@Composable
private fun RatingBadge(rating: Double, modifier: Modifier, unit: Dp, textUnit: TextUnit) {
    Row(
        modifier.background(Color.Black.copy(alpha = .72f), CHIP).padding(horizontal = unit * 6, vertical = unit * 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, null, tint = Gold, modifier = Modifier.size(unit * 10))
        Spacer(Modifier.width(unit * 3))
        Text(
            ratingText(rating), color = Color.White, fontSize = textUnit * 10.5f, lineHeight = textUnit * 12f,
            fontWeight = FontWeight.ExtraBold, fontFamily = Inter,
        )
    }
}

@Composable
private fun TagChip(tag: PosterTag, tint: Color, modifier: Modifier, unit: Dp, textUnit: TextUnit) {
    // Até 86% da largura, centrada, e o texto longo termina em reticências.
    Box(modifier.fillMaxWidth(0.86f), contentAlignment = Alignment.TopCenter) {
        Text(
            tag.text, color = if (tag.top) TOP_INK else INK, fontSize = textUnit * 10f, lineHeight = textUnit * 12f,
            fontWeight = FontWeight.ExtraBold, fontFamily = Inter, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(if (tag.top) Accent else tint, TAG_SHAPE)
                .padding(horizontal = unit * 7, vertical = unit * 2),
        )
    }
}

@Composable
private fun Strip(item: MovieItem, tint: Color, modifier: Modifier, unit: Dp, textUnit: TextUnit) {
    Row(
        modifier.fillMaxWidth().height(unit * 22).background(tint).padding(horizontal = unit * 6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        // O ano não encolhe. O gênero encolhe com reticências. A nota saiu para o selo sobre o pôster.
        stripParts(item).forEachIndexed { i, p ->
            if (i > 0) StripDot(unit, textUnit)
            StripText(p, if (i == 0) Modifier else Modifier.weight(1f, fill = false), textUnit)
        }
    }
}

@Composable
private fun StripText(text: String, modifier: Modifier, textUnit: TextUnit) = Text(
    text, color = INK, fontSize = textUnit * 10.5f, lineHeight = textUnit * 12f, fontWeight = FontWeight.Bold, fontFamily = Inter,
    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier,
)

@Composable
private fun StripDot(unit: Dp, textUnit: TextUnit) = Text(
    "·", color = INK.copy(alpha = .5f), fontSize = textUnit * 10.5f, lineHeight = textUnit * 12f, fontWeight = FontWeight.Bold,
    modifier = Modifier.padding(horizontal = unit * 4),
)

/**
 * Selos de qualidade/fonte no canto do pôster (Lote 11, v1.21.0): resolução,
 * origem do arquivo (Remux, BluRay ou WEB-DL), Dolby/DV/HDR10+/HDR e DUB.
 * A origem só vira selo quando o texto da fonte informou (sem origem, sem
 * selo inventado); sem nenhum selo, não desenha nada. O "HDR" vira "DV"
 * quando há Dolby Vision e "HDR10+" quando há HDR10+ sem Dolby Vision.
 */
@Composable
private fun QualityChips(q: SourceQuality, modifier: Modifier, unit: Dp, textUnit: TextUnit) {
    val res = qualityLabel(q.q)
    val kind = q.kind.takeIf { it == "Remux" || it == "BluRay" || it == "WEB-DL" }
    val dolby = q.dolbyVision || q.atmos
    val hdrLabel = when {
        q.dolbyVision -> "DV"
        q.hdr10plus -> "HDR10+"
        q.hdr -> "HDR"
        else -> null
    }
    if (res == null && kind == null && !dolby && hdrLabel == null && !q.ptAudio) return
    Column(
        modifier.padding(top = unit * 21, end = unit * 5),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(unit * 3),
    ) {
        if (res != null) Text(
            res, color = Color(0xFF0D0D0D), fontSize = textUnit * 10f, lineHeight = textUnit * 12f, fontWeight = FontWeight.ExtraBold,
            fontFamily = Inter,
            modifier = Modifier.background(Color(0xFFF2F2F2), CHIP).padding(horizontal = unit * 5, vertical = unit),
        )
        if (kind != null) Text(
            kind, color = Color.White, fontSize = textUnit * 8.5f, lineHeight = textUnit * 10f, fontWeight = FontWeight.ExtraBold,
            fontFamily = Inter, letterSpacing = textUnit * .4f,
            modifier = Modifier.background(Color.Black.copy(alpha = .8f), CHIP).padding(horizontal = unit * 4, vertical = unit * 2),
        )
        if (dolby || hdrLabel != null) Row(
            Modifier.background(Color.Black.copy(alpha = .8f), CHIP).padding(horizontal = unit * 4, vertical = unit * 2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dolby) Icon(DolbyIcon, "Dolby", tint = Color.White, modifier = Modifier.size(unit * 13))
            if (dolby && hdrLabel != null) Spacer(Modifier.width(unit * 3))
            if (hdrLabel != null) Text(
                hdrLabel, color = Color.White, fontSize = textUnit * 8f, lineHeight = textUnit * 10f, fontWeight = FontWeight.ExtraBold,
                fontFamily = Inter, letterSpacing = textUnit * .4f,
                modifier = Modifier.border(unit, Color.White.copy(alpha = .92f), RoundedCornerShape(unit * 3)).padding(horizontal = unit * 3),
            )
        }
        if (q.ptAudio) Text(
            "DUB", color = Color.White, fontSize = textUnit * 8.5f, lineHeight = textUnit * 10f, fontWeight = FontWeight.ExtraBold,
            fontFamily = Inter, letterSpacing = textUnit * .4f,
            modifier = Modifier.background(Color.Black.copy(alpha = .8f), CHIP).padding(horizontal = unit * 4, vertical = unit * 2),
        )
    }
}
