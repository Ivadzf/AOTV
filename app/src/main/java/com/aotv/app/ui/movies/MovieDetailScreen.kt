package com.aotv.app.ui.movies

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.Toast
import androidx.compose.ui.focus.focusProperties
import kotlin.math.roundToInt
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.aotv.app.data.clips.BatchDownloadManager
import com.aotv.app.data.clips.BatchEpisodeRequest
import com.aotv.app.data.ratings.MODE_AVERAGE
import com.aotv.app.data.ratings.MODE_TRAKT
import com.aotv.app.data.ratings.episodeRatingOriginCaption
import com.aotv.app.data.remote.durationGuardMismatch
import com.aotv.app.data.remote.hasAtmos
import com.aotv.app.data.remote.hasDolbyVision
import com.aotv.app.data.remote.hasHdr
import com.aotv.app.data.remote.heightLabel
import com.aotv.app.data.remote.langOf
import com.aotv.app.domain.model.EpisodeItem
import com.aotv.app.domain.model.MediaType
import com.aotv.app.domain.model.MovieItem
import com.aotv.app.domain.model.yearRange
import com.aotv.app.ui.common.GlassCircleButton
import com.aotv.app.ui.common.rememberCustomPosterUrl
import com.aotv.app.ui.common.AotvPrimaryButton
import com.aotv.app.ui.common.FrostedScrim
import com.aotv.app.ui.common.blurBehind
import com.aotv.app.ui.common.rememberPanelBlurEffect
import com.aotv.app.ui.common.pressScale
import com.aotv.app.ui.common.topInsetsPadding
import com.aotv.app.ui.theme.*

/** Data ISO (yyyy-MM-dd) → dd/MM/yyyy (minimalista). "" se vazio/invalido. */
private fun fmtIsoDateMobile(iso: String): String {
    if (iso.isBlank()) return ""
    val p = iso.split("-")
    return if (p.size == 3) "${p[2]}/${p[1]}/${p[0]}" else iso
}

/**
 * Ações do Lote 23 no detalhe (selo "Assistido em outro lugar" + Abandonar
 * série): a MovieDetailViewModel é de outra frente, então este VM pequeno
 * lê as prefs reativas e avisa os trackers quando a série é abandonada.
 */
@HiltViewModel
class MovieDetailL23ViewModel @Inject constructor(
    private val prefs: com.aotv.app.data.local.PlatformPrefs,
    private val trakt: com.aotv.app.data.remote.TraktService,
    private val simkl: com.aotv.app.data.remote.SimklService,
) : ViewModel() {
    val droppedSeries: StateFlow<Set<Int>> = prefs.droppedSeriesFlow
    val watchedElsewhere: StateFlow<Set<Int>> = prefs.watchedElsewhereFlow

    fun dropSeries(tmdbId: Int) {
        if (tmdbId <= 0) return
        prefs.dropSeries(tmdbId)
        simkl.seriesDropped(tmdbId)
        trakt.seriesDropped(tmdbId)
    }

    fun undropSeries(tmdbId: Int) {
        if (tmdbId <= 0) return
        prefs.undropSeries(tmdbId)
    }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun MovieDetailScreen(
    item: MovieItem,
    // (tmdbId, season, episode, episodeTotal). O player busca as fontes do episódio nos addons.
    onPlayEpisode: (Int, Int, Int, Int) -> Unit,
    onBack: () -> Unit,
    onRelatedClick: (MovieItem) -> Unit = {},
    // Lote 2 item 9b — tocar uma produtora abre a página dela (id, nome).
    onCompanyClick: (Int, String) -> Unit = { _, _ -> },
    // (url, startPos, lastEp, sources, season, episode, episodeTotal)
    // season/episode/episodeTotal != 0 habilitam os botões anterior/próximo episódio no player.
    onPlayDirect: (String, Long, String, List<MoviePlayerSource>, Int, Int, Int) -> Unit = { _, _, _, _, _, _, _ -> },
    // Mesmo play, com a fonte travada (guarda de duração confirmada, v1.21.0).
    // Padrão = o play normal; a navegação passa o travado.
    onPlayDirectLocked: (String, Long, String, List<MoviePlayerSource>, Int, Int, Int) -> Unit = onPlayDirect,
    // v1.4, Fase 4 — tocar um addon Kodi na folha de fontes abre o
    // navegador dele (a navegação passa pela MoviesNavigation).
    // v1.5 — busca automática: leva (addonId, título) — filme: título do
    // filme; série: título da SÉRIE (decisão do Davi). O navegador busca
    // o título no Vulgata; outros addons abrem na raiz.
    onOpenKodiAddon: (String, String) -> Unit = { _, _ -> },
    viewModel: MovieDetailViewModel = hiltViewModel(),
    // Preferências da página de detalhes (Fase B): fundo, transição, ícones, abas, episódios.
    detailPrefs: DetailPrefsViewModel = hiltViewModel(),
    // Lote 23: selo "Assistido em outro lugar" + Abandonar série.
    l23Vm: MovieDetailL23ViewModel = hiltViewModel(),
    // Lote 23: ordenação de episódios do TVDB.
    tvdbOrderVm: TvdbEpisodeOrderViewModel = hiltViewModel(),
) {
    // Passa o item completo (título/poster/ano/tipo) p/ a ViewModel poder salvar na
    // Minha Lista e registrar reprodução; também abre os coletores reativos da BIBLIOTECA.
    LaunchedEffect(item.tmdbId) { viewModel.load(item) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Lote 23: séries abandonadas e títulos assistidos em outro lugar.
    val droppedSeries by l23Vm.droppedSeries.collectAsStateWithLifecycle()
    val watchedElsewhere by l23Vm.watchedElsewhere.collectAsStateWithLifecycle()
    val tvdbOrder by tvdbOrderVm.order.collectAsStateWithLifecycle()
    val pad = com.aotv.app.ui.common.pagePadding()
    val wide = com.aotv.app.ui.common.isWideLayout()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val fontScale = configuration.fontScale.coerceAtLeast(1f)
    // Trailer: 1º tenta extrair p/ o ExoPlayer (toca até com embed bloqueado); senão IFrame.
    var trailerOpen by remember { mutableStateOf(false) }  // IFrame (fallback)
    var trailerExo by remember { mutableStateOf<com.aotv.app.data.remote.YoutubeTrailer.TrailerStream?>(null) }
    // Lote 2 item 9h — folha expansível do trailer (entre o mini e a tela cheia).
    var trailerSheet by remember { mutableStateOf<com.aotv.app.data.remote.YoutubeTrailer.TrailerStream?>(null) }
    var trailerLoading by remember { mutableStateOf(false) }
    // Lote 21 (v1.31.0) — autoplay do trailer: mini-player embutido no topo do
    // detalhe (não o overlay de tela cheia); minimizar vira PiP flutuante.
    // Declarados ANTES do `activeTrailerStream` (abaixo), que já lê `trailerMini`.
    var trailerMini by remember { mutableStateOf<com.aotv.app.data.remote.YoutubeTrailer.TrailerStream?>(null) }
    var trailerMiniPip by remember { mutableStateOf(false) }
    // Um só ExoPlayer içado p/ o trailer: mini, folha e tela cheia usam a MESMA
    // instância (criada só quando há trailer ativo) — expandir não recomeça o vídeo.
    val activeTrailerStream = trailerMini ?: trailerSheet ?: trailerExo
    val trailerContext = androidx.compose.ui.platform.LocalContext.current
    val trailerPlayer = remember(activeTrailerStream?.videoUrl, activeTrailerStream?.audioUrl) {
        activeTrailerStream?.let { com.aotv.app.ui.common.createTrailerExo(trailerContext, it.videoUrl, it.audioUrl) }
    }
    DisposableEffect(trailerPlayer) { onDispose { trailerPlayer?.release() } }
    // Uma tentativa de autoplay por título (reseta ao trocar de título).
    var trailerAutoplayed by remember(item.tmdbId) { mutableStateOf(false) }
    // Autoplay: 3 s após abrir, só com a pref ligada e (por padrão) só no
    // Wi-Fi. Se o usuário já abriu o trailer na mão, não dispara.
    val detailContext = androidx.compose.ui.platform.LocalContext.current
    // Lote mpv 4 (v1.39.0): pré-carrega o motor Libmpv em 2º plano quando o
    // motor do perfil é o Libmpv — o player reabre um motor já quente em
    // vez de construir a frio (o crash da 1ª abertura). Preguiçoso e
    // descartável: se o usuário não abrir o player, a piscina descarta o
    // motor depois de 120 s sem uso; não trava a abertura do detalhe.
    LaunchedEffect(item.tmdbId) { MpvWarmPool.warmup(detailContext) }
    LaunchedEffect(state.trailerKey) {
        if (state.trailerKey.isBlank() || trailerAutoplayed) return@LaunchedEffect
        kotlinx.coroutines.delay(3_000)
        if (trailerAutoplayed || trailerMini != null || trailerSheet != null || trailerExo != null || trailerOpen) return@LaunchedEffect
        trailerAutoplayed = true
        if (!viewModel.trailerAutoplayOn()) return@LaunchedEffect
        if (viewModel.trailerAutoplayWifiOnly() && !com.aotv.app.data.local.MobileDataUsage.isWifiActive(detailContext)) return@LaunchedEffect
        trailerLoading = true
        val s = viewModel.trailerStream()
        trailerLoading = false
        if (s != null) trailerMini = s
    }
    // Folha Sobre o título (Lote 11, v1.21.0) e guarda de duração.
    var aboutOpen by remember { mutableStateOf(false) }
    // Round 2 do design (v1.48.0): a fileira de ações (Trailer, Minha Lista,
    // Gostei...) fica ESCONDIDA por padrão e o "..." ao lado do Reproduzir é
    // o único caminho p/ ela — tocar revela, tocar de novo esconde.
    var actionsRevealed by rememberSaveable { mutableStateOf(false) }
    var guardPending by remember { mutableStateOf<GuardPending?>(null) }
    // Painel de opções do episódio (Lote 14, v1.24.0): segurar o card abre
    // marcar/desmarcar, anteriores, temporada e ver fontes.
    var episodeOptions by remember { mutableStateOf<com.aotv.app.domain.model.EpisodeItem?>(null) }
    val detailScope = rememberCoroutineScope()
    // Foco inicial (TV): botão Assistir/Continuar já vem selecionado no D-pad.
    val primaryFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val detailList = androidx.compose.foundation.lazy.rememberLazyListState()
    var primaryGotFocus by remember { mutableStateOf(false) }

    // Item que chegou só com o id IMDb e teve o TMDB resolvido ao abrir: o resto da tela
    // (temporadas, player) usa o id resolvido.
    val detailItem = if (state.resolvedTmdbId > 0) item.copy(tmdbId = state.resolvedTmdbId) else item
    val primary = rememberDetailPrimary(detailItem, state, viewModel, onPlayEpisode, onPlayDirect, onPlayDirectLocked)
    val playerSources = primary.playerSources
    // Guarda de duração (Lote 11, v1.21.0): (runtimeMin, fileMin) quando o
    // arquivo da URL destoa >10% da duração do título no TMDB; null quando
    // toca direto (séries, guarda desligada, ou sem uma das durações).
    val durationGuardOn by detailPrefs.durationGuard.collectAsStateWithLifecycle()
    // "Fontes só no player" (Frente 4, item 4.6, v1.52.0): o detalhe esconde o
    // cartão/aba "Ver fontes" e o Assistir escolhe a fonte sozinho — a troca de
    // fonte fica na folha DENTRO do player.
    val sourcesOnlyPlayer by detailPrefs.sourcesOnlyPlayer.collectAsStateWithLifecycle()
    fun guardFor(url: String): Pair<Int, Int>? {
        if (item.type == MediaType.SERIES || !durationGuardOn) return null
        val runtime = state.runtimeMin
        if (runtime <= 0) return null
        val sec = state.probes[url]?.sec ?: return null
        if (!durationGuardMismatch(runtime, sec)) return null
        return runtime to (sec / 60).roundToInt()
    }
    // Lote 2 item 9d — fontes do filme numa folha (a lista inline saiu): o botão
    // principal abre a folha; a retomada (Continuar) continua tocando direto.
    var movieSourcesOpen by remember { mutableStateOf(false) }
    /** Botão principal com a guarda: pergunta antes de tocar, quando a duração destoa. */
    fun tryPrimaryPlay() {
        if (!primary.enabled) return
        // Filme sem retomada: escolhe a fonte na folha (não toca a melhor direto).
        // Frente 4 (item 4.6, v1.52.0): com "Fontes só no player" ligado, o Assistir
        // pula a folha e toca a melhor fonte direto (a troca fica no player).
        if (item.type != MediaType.SERIES && !primary.canResume && !sourcesOnlyPlayer) { movieSourcesOpen = true; return }
        val g = primary.pendingMovieUrl?.let { guardFor(it) }
        if (g == null) { primary.play(); return }
        guardPending = GuardPending.Primary(fileMin = g.second, runtimeMin = g.first)
    }
    /** Confirmação da guarda: toca com a fonte travada (o player não auto-troca). */
    fun confirmGuard(p: GuardPending) {
        when (p) {
            is GuardPending.Primary -> primary.playLocked()
            is GuardPending.Source -> {
                viewModel.recordPlayback()
                onPlayDirectLocked(p.stream.url, 0, "", playerSources, 0, 0, 0)
            }
        }
    }
    // Clique numa fonte: toca no ExoPlayer (com a guarda de duração p/ filmes).
    fun playStremio(s: com.aotv.app.data.remote.StremioStream) {
        val g = guardFor(s.url)
        if (g != null) { guardPending = GuardPending.Source(s, fileMin = g.second, runtimeMin = g.first); return }
        viewModel.recordPlayback(); onPlayDirect(s.url, 0, "", playerSources, 0, 0, 0)
    }

    val title       = state.item?.title ?: state.series?.title ?: item.title
    val overview    = state.item?.overview ?: state.series?.overview ?: item.overview
    val backdropUrl = state.item?.backdropUrl ?: state.series?.backdropUrl ?: item.backdropUrl
    // Round 2 (v1.48.0): tocar o pôster de uma temporada troca o fundo — o
    // hero mostra a arte DAQUELA temporada. Temporada sem pôster volta p/ o
    // backdrop do título (nunca inventa arte). É estado de tela, não pref.
    var seasonBackdropUrl by remember(detailItem.tmdbId) { mutableStateOf<String?>(null) }
    // Pôster personalizado (Lote 19, item 3): com modelo de link, o fundo do
    // hero vem dele (shape "backdrop"); a temporada tocada ganha, e o backdrop
    // normal é o último recurso.
    val customHeroBackdrop = rememberCustomPosterUrl(
        tmdbId = detailItem.tmdbId,
        imdbId = state.seriesImdbId,
        type = item.type.name.lowercase(),
        shape = "backdrop",
        fallback = null,
    )
    val heroBackdropUrl = seasonBackdropUrl ?: customHeroBackdrop ?: backdropUrl
    val year        = state.item?.year ?: state.series?.firstAirYear ?: item.year
    // Nota exibida (Lote 12 — Frente 3, v1.22.0): a agregada do MDBList
    // quando a fonte permite e há nota p/ o título; sem ela, a do TMDB.
    // Episódios seguem sempre TMDB (a API do MDBList não tem nota por episódio).
    val rating      = state.displayRating ?: (state.item?.rating ?: state.series?.rating ?: item.rating)
    val ratingSource = if (state.displayRating != null) state.displayRatingSource else "TMDB"
    val genres      = state.item?.genres ?: state.series?.genres ?: item.genres
    val certification = state.item?.certification ?: state.series?.certification ?: ""
    val isSeries    = item.type == MediaType.SERIES
    // Intervalo de exibição (remodel v1.44.0, estilo Nuvio): série encerrada
    // "1998–2008", em produção "1998–", filme = o ano. Sem dado de fim, só o
    // início — nunca inventa.
    val yearRange = if (isSeries) state.series?.yearRange().orEmpty().ifBlank { year } else year
    val matchPct    = (rating * 10).toInt()

    // Seasons info
    val numberOfSeasons = primary.numberOfSeasons
    val durationLabel = if (isSeries) "$numberOfSeasons temp." else ""
    // Série abandonada (Lote 23): o botão vira "Desfazer abandono".
    val isDropped = detailItem.tmdbId in droppedSeries
    // Lote v1.47.3 — aviso de estreia no calendário: botão só aparece quando
    // o título AINDA vai lançar (filme: data de lançamento futura; série:
    // próximo episódio futuro). Estado na pref por perfil (calendar_manual_v1).
    val releaseReminderOn by viewModel.releaseReminder.collectAsStateWithLifecycle()
    LaunchedEffect(detailItem.tmdbId, item.type) { viewModel.syncReleaseReminder(detailItem.tmdbId, item.type.name) }
    val futureRelease = remember(state.item, state.series) {
        val iso = if (isSeries) state.series?.nextEpisodeDate.orEmpty() else state.item?.releaseDate.orEmpty()
        val at = airDateMs(iso)
        at != null && at >= todayMs()
    }
    // Ordem TVDB (Lote 23): carrega o mapa da série quando o detalhe abre
    // (ou quando muda o título); sem chave ou com erro, o mapa fica null e
    // o navegador segue na ordem oficial.
    LaunchedEffect(detailItem.tmdbId, title) { tvdbOrderVm.load(detailItem.tmdbId, title) }
    // Data de lançamento (completa) + próximo episódio (séries semanais/em produção).
    val releaseDateStr = fmtIsoDateMobile(if (isSeries) state.series?.firstAirDate.orEmpty() else state.item?.releaseDate.orEmpty())
    val nextEpDateStr = fmtIsoDateMobile(state.series?.nextEpisodeDate.orEmpty())
    // Série terminada (último ep ≥90%) → sugere "Próximo seriado" (1ª série relacionada).
    val nextSeries = primary.nextSeries

    // Folha Sobre (Lote 11, v1.21.0): o botão só aparece quando há pelo
    // menos um dado real p/ a ficha — sem dado, não há o que mostrar.
    val hasAbout = state.originalTitle.isNotBlank() && !state.originalTitle.equals(title, ignoreCase = true) ||
        releaseDateStr.isNotBlank() || nextEpDateStr.isNotBlank() || certification.isNotBlank() ||
        rating > 0 || state.aggregateScore != null || state.cast.isNotEmpty() ||
        state.studios.isNotEmpty() || state.collectionName.isNotBlank()

    // Ken Burns scale animation — parado com a folha de fontes aberta: a
    // animação infinita recompõe o hero a cada quadro por baixo da folha.
    val sheetOpen = state.selectedEpisode != null || movieSourcesOpen
    val infiniteTransition = rememberInfiniteTransition(label = "kenburns")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1.08f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(16000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "kenburns_scale",
    )

    // Preferências da página de detalhes (Fase B). Mudam na hora, sem reabrir.
    val cinematicBg by detailPrefs.cinematic.collectAsStateWithLifecycle()
    // Lote 2 item 9a — fundo Ambilight: gradiente com a matiz do pôster (o mesmo
    // da Início); sem matiz, o fundo sólido de sempre. O cinematográfico segue preto.
    // v1.48.1 — o gradiente também recebe o brilho/croma do pôster: pôster escuro
    // (Dexter) não vira preto e acinzentado não vira uma cor agressiva (Duna).
    val posterHue = com.aotv.app.ui.common.rememberPosterHue(detailItem)
    val posterShade = com.aotv.app.ui.common.rememberPosterShade(detailItem)
    // Redesign Lote 1 (v1.49.0) — gradiente do detalhe e emenda herói/página.
    // Cor só com pôster realmente colorido e claro (modelo de confiança);
    // acinzentado/quase preto → neutro levantado; sem leitura → fundo sólido.
    val detailGrad = com.aotv.app.ui.common.detailHeroGradient(posterHue, posterShade)
    val seamTop = detailGrad?.top
        ?: (if (posterShade != null) com.aotv.app.ui.common.detailNeutralGradient().top else Background)
    val seamMid = detailGrad?.mid
        ?: (if (posterShade != null) com.aotv.app.ui.common.detailNeutralGradient().mid else Background)
    // A parada do MEIO do gradiente da página fica EXATAMENTE na altura do
    // herói: a arte dissolve nele e a fronteira herói/gradiente coincide cor
    // por cor — não há linha possível (o problema da máscara DstOut v1.48.x).
    val heroDp = (if (wide) (configuration.screenHeightDp * .95f).coerceIn(280f, 400f) else 380f) + (fontScale - 1f) * 180f
    val heroFrac = (heroDp / configuration.screenHeightDp.coerceAtLeast(1)).coerceIn(0.2f, 0.85f)
    val pageBrush = remember(seamTop, seamMid, heroFrac) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to seamTop,
                heroFrac to seamMid,
                1f to Background,
            ),
        )
    }
    // Dissolução do herói (modo cinematográfico): pinta por cima da arte um
    // degradê das PRÓPRIAS cores da página (topo transparente → meio opaco).
    // Onde o pêndulo termina, a página continua na mesma cor — sem faixa.
    val heroFadeBrush = remember(seamTop, seamMid) {
        val blend = androidx.compose.ui.graphics.lerp(seamTop, seamMid, 0.62f)
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to seamTop.copy(alpha = 0f),
                0.32f to seamTop.copy(alpha = 0f),
                0.62f to blend.copy(alpha = 0.72f),
                1f to seamMid,
            ),
        )
    }
    val posterTransition by detailPrefs.posterTransition.collectAsStateWithLifecycle()
    val iconActions by detailPrefs.iconActions.collectAsStateWithLifecycle()
    val detailTabsOn by detailPrefs.tabs.collectAsStateWithLifecycle()
    val episodeStyleId by detailPrefs.episodeStyle.collectAsStateWithLifecycle()
    val episodeStyle = EpisodeCardStyle.fromId(episodeStyleId)
    // Lote 2 item 9e — temporadas por pôsteres ou texto (padrão: pôsteres).
    val seasonStyleId by detailPrefs.seasonStyle.collectAsStateWithLifecycle()
    // Notas dos episódios (Lote 2 item 5, por perfil; padrão: mostrar).
    val showEpisodeRatings by detailPrefs.episodeRatings.collectAsStateWithLifecycle()
    // Lote 24 item 12 (v1.34.0) — modo da nota dos episódios (rótulo de origem do mapa).
    val episodeRatingMode by viewModel.episodeRatingMode.collectAsStateWithLifecycle()

    // Blur nos painéis (Lote 3 item 4, v1.11.0): o efeito é criado 1x; abaixo
    // do Android 12 ele é null e o fallback é o scrim fosco ([FrostedScrim],
    // Lote 4) — o toggle continua valendo lá.
    // REMODEL v1.44.0: o desfoque ATRÁS das folhas saiu do detalhe — a capa/
    // backdrop fica limpa (estilo Nuvio) e a folha escurece a página com o
    // próprio scrim. O blur anti-spoiler dos episódios (no card do episódio)
    // e o FrostedScrim (< Android 12) continuam; o toggle "Blur nos painéis"
    // segue existindo p/ as outras superfícies que o usam.
    val panelBlurOn by detailPrefs.panelBlur.collectAsStateWithLifecycle()
    val panelBlurEffect = rememberPanelBlurEffect()
    // Blur anti-spoiler (Lote 11, v1.21.0): com a pref ligada, os episódios
    // não assistidos escondem arte, título e sinopse no card. A pref do
    // calendário (Lote 8) também vale aqui: episódio que ainda não foi ao ar
    // esconde o título até a data, mesmo com o blur desligado.
    val spoilerBlurOn by detailPrefs.spoilerBlur.collectAsStateWithLifecycle()
    val calendarHideSpoilersOn by detailPrefs.calendarHideSpoilers.collectAsStateWithLifecycle()
    // Título em idioma original (Lote 3 item 6, por perfil; padrão: desligado).
    val showOriginalTitle by detailPrefs.originalTitle.collectAsStateWithLifecycle()

    // Lote 8 — Tela de detalhe (v1.18.0): nota agregada, avaliações do Trakt,
    // frases e ficha. Padrão: mostrar (cada seção some sem dado real).
    val showAggregateRating by detailPrefs.showAggregateRating.collectAsStateWithLifecycle()
    val showTraktReviews by detailPrefs.showTraktReviews.collectAsStateWithLifecycle()
    val showQuotes by detailPrefs.showQuotes.collectAsStateWithLifecycle()

    // Navegador de episódios (Lote 2 item 3): busca + ordenação da TEMPORADA
    // selecionada, em memória (sem recarregar a série). O estado vive aqui,
    // na tela — não é pref: trocar de série recomeça a busca do zero.
    var episodeQuery by rememberSaveable { mutableStateOf("") }
    var episodeSortId by rememberSaveable { mutableStateOf(EpisodeSort.NUMBER.id) }

    // Transição do pôster (Fase B): escala 0.94→1 + fade na primeira composição.
    var detailEntered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { detailEntered = true }
    val introScale by animateFloatAsState(
        targetValue = if (posterTransition && !detailEntered) 0.94f else 1f,
        animationSpec = tween(350, easing = FastOutSlowInEasing),
        label = "detail_intro_scale",
    )
    val introAlpha by animateFloatAsState(
        targetValue = if (posterTransition && !detailEntered) 0f else 1f,
        animationSpec = tween(350),
        label = "detail_intro_alpha",
    )

    // Layout de abas (Fase B, opt-in): agrupa as seções em abas; desligado, a rolagem única atual.
    val detailTabList = buildList {
        if (isSeries) add("episodios" to "Episódios") else {
            if (overview.isNotBlank()) add("sobre" to "Sobre")
            // Frente 4 (item 4.6, v1.52.0): "Fontes só no player" tira a aba Fontes.
            if (!sourcesOnlyPlayer) add("fontes" to "Fontes")
        }
        if (state.cast.isNotEmpty()) add("elenco" to "Elenco")
        if (state.collectionItems.size > 1 || state.related.isNotEmpty()) add("mais" to "Mais como isto")
        if (showAggregateRating && (state.aggregateScore != null || state.aggregateError != null) ||
            showTraktReviews && (state.traktShowReviews.isNotEmpty() || state.traktEpisodeReviews.isNotEmpty() || state.traktReviewsError != null) ||
            showQuotes && (state.wikiSummary != null || state.wikiQuotes.isNotEmpty() || state.wikiError != null)) {
            add("detalhe-extra" to "Notas e frases")
        }
    }
    var detailTab by rememberSaveable { mutableStateOf("") }
    val activeDetailTab = detailTabList.firstOrNull { it.first == detailTab }?.first
        ?: detailTabList.firstOrNull()?.first.orEmpty()

    // Na TV o botão aceita foco mesmo travado ("Carregando fontes…"), então basta a tela carregar.
    LaunchedEffect(state.isLoading, primary.enabled) {
        if (state.isLoading) return@LaunchedEffect
        repeat(12) {
            if (primaryGotFocus) return@LaunchedEffect
            runCatching { primaryFocus.requestFocus() }
            kotlinx.coroutines.delay(150)
        }
    }

    // Abrir o trailer (extrai p/ o ExoPlayer; WebView = fallback). Usado pelo
    // botão em vidro (layout atual) e pelo ícone (ações em ícones, Fase B).
    // Lote 2 item 9h: abre a folha expansível (o mesmo player do mini) — a
    // tela cheia só vem do botão de expandir da folha.
    fun openTrailer() {
        if (!trailerLoading) detailScope.launch {
            trailerLoading = true
            val s = viewModel.trailerStream()
            trailerLoading = false
            if (s != null) trailerSheet = s else trailerOpen = true
        }
    }

    // Lambda de download p/ SourceRow: só retorna ação se a URL for .mp4 baixável.
    fun dl(url: String): (() -> Unit)? =
        if (viewModel.isDownloadable(url)) ({ viewModel.downloadSource(url) }) else null

    Box(
        Modifier
            .fillMaxSize()
            // Round 2 (v1.48.0): o fundo do detalhe é SEMPRE o gradiente pela
            // matiz do pôster (estilo Nuvio) — inclusive no modo cinematográfico,
            // que deixou de mostrar a arte desfocada atrás da página.
            .background(pageBrush),
    ) {
        // Blur real (Lote 19, item 4): com folha aberta (fontes, filmografia)
        // e o toggle ligado, a PÁGINA inteira desfoca de verdade (RenderEffect)
        // — a folha fica nítida por cima. Abaixo do Android 12 o efeito é null
        // e o FrostedScrim abaixo cumpre o papel dele.
        Box(
            Modifier
                .fillMaxSize()
                .blurBehind(panelBlurOn && (sheetOpen || state.personName != null), panelBlurEffect),
        ) {
        // Fundo cinematográfico (Fase B, opt-in): round 2 (v1.48.0) — era arte
        // desfocada em tela cheia; agora é só o gradiente da matiz (o fundo do
        // Box acima), sem pôster/backdrop desfocado por trás.
        LazyColumn(
            Modifier.fillMaxSize(),
            state = detailList,
            // Inset inferior = barra de navegação do sistema, p/ a última seção (Fontes /
            // episódios) não ficar escondida atrás da navigation bar no fim da tela.
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
        ) {
            // ── Backdrop hero — Ken-Burns ─────────────────────────────────────
            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        // Hotfix v1.47.1 (Fix 5a): hero 420dp → 380dp no celular — o
                        // vão entre os botões de ação e a sinopse era grande demais.
                        .height(((if (wide) (configuration.screenHeightDp * .95f).coerceIn(280f, 400f) else 380f) + (fontScale - 1f) * 180f).dp)
                        // clipToBounds: a imagem com .scale() (Ken Burns) não vaza p/ baixo
                        // do hero (era a "faixa" esverdeada atrás da sinopse).
                        .clipToBounds()
                        // Transição do pôster (Fase B): cresce e aparece ao abrir.
                        .graphicsLayer {
                            scaleX = introScale
                            scaleY = introScale
                            alpha = introAlpha
                        },
                ) {
                    // Ken Burns backdrop image. No modo cinematográfico a arte
                    // VOLTOU ao herói (v1.48.1 — sem ela o herói ficava só o
                    // gradiente): o fundo da página continua sendo o gradiente da
                    // matiz, e a arte dissolve no gradiente no pé do herói
                    // (máscara DstOut em vez da faixa sólida de Background).
                    if (heroBackdropUrl.isNotBlank()) {
                        AsyncImage(
                            model = heroBackdropUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                // Folha aberta: escala fixa — o valor animado não é
                                // lido, então a recomposição por quadro para.
                                .scale(if (sheetOpen) 1.08f else scale)
                                .then(
                                    if (cinematicBg) Modifier.drawWithContent {
                                        drawContent()
                                        // Apaga a arte do pé p/ cima do degradê: onde a
                                        // máscara é opaca (preta) o pixel sai — o gradiente
                                        // da página aparece por baixo, sem emenda dura.
                                        // v1.48.2: dissolução mais LONGA e com curva (começa
                                        // a 30% e já perde mais da metade a 65%) — a faixa
                                        // escura na fronteira da arte lia como uma linha
                                        // dividindo o pôster do gradiente (estilo BestCine).
                                        // Redesign Lote 1 (v1.49.0): a arte dissolve DENTRO
                                        // das cores da página (heroFadeBrush) — substitui a
                                        // máscara DstOut das v1.48.x, que deixava uma faixa
                                        // escura lendo como linha entre pôster e gradiente.
                                        drawRect(heroFadeBrush)
                                    } else Modifier,
                                ),
                        )
                    } else if (heroBackdropUrl.isBlank()) {
                        // Sem arte: cinematográfico pinta as cores da página (emenda
                        // perfeita com o fundo); fora dele, o gradiente azul de antes.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    if (cinematicBg) Brush.verticalGradient(listOf(seamTop, seamMid))
                                    else Brush.linearGradient(listOf(Color(0xFF1A2840), Color(0xFF0B1422))),
                                ),
                        )
                    }

                    // Radial highlight (topo-esquerda) — assinatura visual TV
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                                    center = Offset(180f, 120f),
                                    radius = 620f,
                                ),
                            ),
                    )

                    // Horizontal scrim p/ contraste do texto
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Background.copy(.62f),
                                        0.55f to Color.Transparent,
                                    ),
                                ),
                            ),
                    )

                    // Top scrim p/ legibilidade dos botões
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Background.copy(.55f), Color.Transparent),
                                ),
                            ),
                    )

                    // Bottom fade vertical to Background. Fora no modo cinematográfico:
                    // no cinematográfico a emenda é o DstOut da arte acima (o gradiente
                    // da página aparece por baixo).
                    // Lote 15 item 3 — o fade terminava em 0.99, colado na fronteira
                    // cabeçalho/conteúdo: a rampa (arte ainda visível sob o fundo
                    // semi-transparente) virava uma banda que parecia uma sombra
                    // logo abaixo da sinopse. Agora o fade completa em 0.62 — o
                    // terço final do cabeçalho já é Background sólido, igual ao
                    // conteúdo abaixo, e a fronteira some.
                    if (!cinematicBg) Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        // Redesign Lote 1 (v1.49.0): o fade mira a cor da
                                        // EMENDA (o meio do gradiente na altura do herói),
                                        // não o fundo fixo — com gradiente ativo a fronteira
                                        // herói/página some como no cinematográfico.
                                        0.30f to seamMid.copy(alpha = 0.45f),
                                        0.62f to seamMid,
                                    ),
                                ),
                            ),
                    )

                    // Top bar: voltar + lista (glass circles) — abaixo da barra de status
                    // Na TV o Voltar do controle e o botão salvar da fileira de ações bastam.
                    // A barra sai do caminho do foco e o controle começa no Assistir.
                    val tvMode = com.aotv.app.ui.common.LocalIsTv.current
                    Row(
                        Modifier
                            .then(if (tvMode) Modifier.focusProperties { canFocus = false } else Modifier)
                            .fillMaxWidth()
                            .topInsetsPadding()
                            .padding(horizontal = pad, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassCircleButton(
                            icon = Icons.Default.ArrowBack,
                            onClick = onBack,
                            iconTint = TextPrimary,
                            contentDescription = "Voltar",
                        )
                        GlassCircleButton(
                            icon = if (state.isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            onClick = { viewModel.toggleSave() },
                            iconTint = if (state.isSaved) Accent else TextPrimary,
                            contentDescription = if (state.isSaved) "Salvo" else "Minha lista",
                        )
                    }

                    // Bottom content: eyebrow + título + meta
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .then(if (wide) Modifier.fillMaxWidth(0.62f) else Modifier)
                            .padding(horizontal = pad, vertical = 16.dp),
                    ) {
                        com.aotv.app.ui.common.Eyebrow(if (isSeries) "Série" else "Filme", Modifier.padding(bottom = 8.dp))
                        // LOGO do título (TMDB PT-BR → metahub) no lugar do texto; texto = fallback.
                        if (state.logoUrl.isNotBlank()) {
                            AsyncImage(
                                model = state.logoUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.BottomStart,
                                modifier = Modifier
                                    .widthIn(max = 360.dp)
                                    .heightIn(min = 60.dp, max = 110.dp),
                            )
                        } else {
                            Text(
                                title,
                                fontFamily = SoraFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 34.sp,
                                color = TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 37.sp,
                                letterSpacing = (-0.5).sp,
                            )
                        }
                        // Selo "Assistido em outro lugar" (Lote 23): a sincronia
                        // (Trakt/Simkl) marcou o título como visto fora daqui;
                        // dar play no título limpa a marca.
                        if (detailItem.tmdbId in watchedElsewhere) {
                            com.aotv.app.ui.common.Badge(
                                "Assistido em outro lugar",
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                        // Título em idioma original (Lote 3 item 6): linha secundária
                        // abaixo do título traduzido (ou do logo, quando há). Só quando a
                        // pref está ligada, o TMDB trouxe o original E ele é diferente do
                        // traduzido. Nos cards NÃO aparece — não cabe sem ruído; só no detalhe.
                        val originalTitle = state.originalTitle.takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) }
                        if (showOriginalTitle && originalTitle != null) {
                            Text(
                                originalTitle,
                                fontSize = 15.sp,
                                color = TextTertiary,
                                fontFamily = ManropeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(11.dp))
                        // Meta row: classificação · ★rating · match% · year · duration
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (certification.isNotBlank()) {
                                val isAdult = certification.filter { it.isDigit() }.toIntOrNull()?.let { it >= 18 } == true ||
                                    certification.uppercase() in setOf("NC-17", "R", "18", "A")
                                val certColor = if (isAdult) LiveRed else GreenMatch
                                Text(
                                    if (certification.equals("L", true) || certification.isBlank()) "L" else certification,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 11.sp,
                                    color = certColor,
                                    fontFamily = ManropeFontFamily,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.dp, certColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                                MetaDot(Modifier.align(Alignment.CenterVertically))
                            }
                            if (rating > 0) {
                                Text(
                                    "★ %.1f".format(rating),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    color = Gold,
                                    fontFamily = ManropeFontFamily,
                                )
                                // Fonte da nota exibida (MDBList ou TMDB).
                                Text(
                                    ratingSource,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = TextTertiary,
                                    fontFamily = ManropeFontFamily,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                                MetaDot(Modifier.align(Alignment.CenterVertically))
                            }
                            if (matchPct > 0) {
                                Text(
                                    "${matchPct}% relevante",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    color = GreenMatch,
                                    fontFamily = ManropeFontFamily,
                                )
                                MetaDot(Modifier.align(Alignment.CenterVertically))
                            }
                            if (yearRange.isNotBlank()) {
                                Text(
                                    yearRange,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = TextSecondary,
                                    fontFamily = ManropeFontFamily,
                                )
                            }
                            if (durationLabel.isNotBlank()) {
                                MetaDot(Modifier.align(Alignment.CenterVertically))
                                Text(
                                    durationLabel,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = TextSecondary,
                                    fontFamily = ManropeFontFamily,
                                )
                            }
                        }
                        // Data de lançamento (minimalista) + próximo episódio (séries semanais).
                        if (releaseDateStr.isNotBlank() || nextEpDateStr.isNotBlank()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 6.dp),
                            ) {
                                if (releaseDateStr.isNotBlank()) Text("Lançamento · $releaseDateStr", fontSize = 13.sp, color = TextTertiary, fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold)
                                if (nextEpDateStr.isNotBlank()) Text("Novo episódio · $nextEpDateStr", fontSize = 13.sp, color = Accent, fontFamily = ManropeFontFamily, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // ── Content below backdrop ──────────────────────────────────────
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = pad)
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    // Lote mpv 1 (v1.36.0), correção 3: a sinopse desceu p/
                    // depois das ações — antes ela empurrava a fileira de
                    // opções (Favoritar, Gostei...) p/ longe da classificação
                    // no topo. Nada some: só muda a ordem.
                    // Primary action row: Assistir (CTA branco) + glass actions
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AotvPrimaryButton(
                            text = primary.label,
                            onClick = { tryPrimaryPlay() },
                            icon = if (primary.enabled) Icons.Default.PlayArrow else null,
                            enabled = primary.enabled,
                            // Hotfix v1.47.1 (Fix 5b): 1f → 0.78f no celular — o "..."
                            // (52dp + 10dp de vão) precisa caber ao lado do Reproduzir.
                            modifier = Modifier.fillMaxWidth(if (fontScale > 1.3f || configuration.screenWidthDp < 420) 0.78f else .62f).focusRequester(primaryFocus)
                                .onFocusChanged { if (it.isFocused) primaryGotFocus = true },
                        )
                        // Hotfix v1.47.1 (Fix 5b) + round 2 (v1.48.0): "..." ao lado do
                        // Reproduzir, estilo Nuvio — agora revela/esconde a fileira de
                        // ações, que fica escondida por padrão.
                        GlassCircleButton(
                            icon = Icons.Default.MoreHoriz,
                            onClick = { actionsRevealed = !actionsRevealed },
                            size = 52.dp,
                            iconTint = if (actionsRevealed) Accent else TextPrimary,
                            contentDescription = if (actionsRevealed) "Esconder ações" else "Mais opções",
                        )
                        // Ações em vidro (layout atual): SÓ depois do "...". Com ações em
                        // ícones (Fase B) elas descem p/ uma fileira de ícones com rótulo,
                        // abaixo do Reproduzir — também só depois do "...".
                        if (actionsRevealed && !iconActions) {
                            // Trailer (YouTube) — extrai e toca no NOSSO ExoPlayer; WebView = fallback.
                            if (state.trailerKey.isNotBlank()) {
                                GlassCircleButton(
                                    icon = Icons.Default.Theaters,
                                    onClick = { openTrailer() },
                                    size = 52.dp,
                                    iconTint = TextPrimary,
                                    contentDescription = if (trailerLoading) "Carregando trailer" else "Trailer",
                                    busy = trailerLoading,
                                )
                            }
                            // Botão "Transmitir" removido daqui: era sem ação (o Cast real fica no player).
                            // (B) Botão Minha Lista — reflete estado salvo (preenchido + Accent) /
                            // não salvo (contorno). Liga ao toggleSave da ViewModel.
                            SaveListButton(
                                saved = state.isSaved,
                                onClick = { viewModel.toggleSave() },
                            )
                            // Abandonar série (Lote 23): some do Continuar e do
                            // calendário; o botão vira "Desfazer abandono".
                            if (isSeries) {
                                GlassCircleButton(
                                    icon = if (isDropped) Icons.Default.Restore else Icons.Default.Block,
                                    onClick = {
                                        if (isDropped) l23Vm.undropSeries(detailItem.tmdbId)
                                        else l23Vm.dropSeries(detailItem.tmdbId)
                                    },
                                    size = 52.dp,
                                    iconTint = if (isDropped) Accent else LiveRed,
                                    contentDescription = if (isDropped) "Desfazer abandono" else "Abandonar série",
                                )
                            }
                            // Aviso de estreia no calendário (Lote v1.47.3): só quando
                            // o título ainda vai lançar; ligado, entra no calendário de
                            // lançamentos mesmo fora da Minha Lista/histórico.
                            if (futureRelease) {
                                GlassCircleButton(
                                    icon = Icons.Default.CalendarMonth,
                                    onClick = { viewModel.toggleReleaseReminder(detailItem.tmdbId, item.type.name) },
                                    size = 52.dp,
                                    iconTint = if (releaseReminderOn) Accent else TextPrimary,
                                    contentDescription = if (releaseReminderOn) "Tirar do calendário de lançamentos" else "Avisar estreia no calendário",
                                )
                            }
                            // Lote 21 (v1.31.0) — 👍/👎/⭐ do gosto: o 👎 tira o
                            // título das recomendações; ⭐ com 3+ vira semente.
                            GlassCircleButton(
                                icon = Icons.Default.ThumbUp,
                                onClick = { viewModel.toggleTasteLike() },
                                size = 52.dp,
                                iconTint = if (state.tasteLiked) Accent else TextPrimary,
                                contentDescription = if (state.tasteLiked) "Tirar o Gostei" else "Gostei",
                            )
                            GlassCircleButton(
                                icon = Icons.Default.ThumbDown,
                                onClick = { viewModel.toggleTasteDislike() },
                                size = 52.dp,
                                iconTint = if (state.tasteDisliked) LiveRed else TextPrimary,
                                contentDescription = if (state.tasteDisliked) "Tirar o Não gostei" else "Não gostei",
                            )
                            GlassCircleButton(
                                icon = if (state.tasteFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                onClick = { viewModel.toggleTasteFavorite() },
                                size = 52.dp,
                                iconTint = if (state.tasteFavorite) Gold else TextPrimary,
                                contentDescription = if (state.tasteFavorite) "Tirar dos favoritos do gosto" else "Favorito do gosto",
                            )
                            // Folha Sobre o título (Lote 11, v1.21.0): ficha do TMDB.
                            // Só aparece quando há pelo menos um dado p/ a ficha.
                            if (hasAbout) {
                                GlassCircleButton(
                                    icon = Icons.Default.Info,
                                    onClick = { aboutOpen = true },
                                    size = 52.dp,
                                    iconTint = TextPrimary,
                                    contentDescription = "Sobre o título",
                                )
                            }
                        }
                    }

                    // Ações em ícones (Fase B): as mesmas ações de cima, em ícones com
                    // rótulo pequeno — nada novo, nada removido. Só depois do "..."
                    // (round 2, v1.48.0).
                    if (actionsRevealed && iconActions) {
                        // Round 2 (v1.48.0): 8dp → 2dp — a sinopse fica colada nos botões.
                        Spacer(Modifier.height(2.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            if (state.trailerKey.isNotBlank()) {
                                DetailActionIcon(
                                    icon = Icons.Default.Theaters,
                                    label = "Trailer",
                                    busy = trailerLoading,
                                    onClick = { openTrailer() },
                                )
                            }
                            DetailActionIcon(
                                icon = if (state.isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                label = if (state.isSaved) "Salvo" else "Minha Lista",
                                tint = if (state.isSaved) Accent else TextPrimary,
                                onClick = { viewModel.toggleSave() },
                            )
                            // Abandonar série (Lote 23): some do Continuar e do calendário.
                            if (isSeries) {
                                DetailActionIcon(
                                    icon = if (isDropped) Icons.Default.Restore else Icons.Default.Block,
                                    label = if (isDropped) "Desfazer abandono" else "Abandonar série",
                                    tint = if (isDropped) Accent else LiveRed,
                                    onClick = {
                                        if (isDropped) l23Vm.undropSeries(detailItem.tmdbId)
                                        else l23Vm.dropSeries(detailItem.tmdbId)
                                    },
                                )
                            }
                            // Aviso de estreia no calendário (Lote v1.47.3).
                            if (futureRelease) {
                                DetailActionIcon(
                                    icon = Icons.Default.CalendarMonth,
                                    label = if (releaseReminderOn) "No calendário ✓" else "Avisar",
                                    tint = if (releaseReminderOn) Accent else TextPrimary,
                                    onClick = { viewModel.toggleReleaseReminder(detailItem.tmdbId, item.type.name) },
                                )
                            }
                            // Lote 21 (v1.31.0) — 👍/👎/⭐ do gosto.
                            DetailActionIcon(
                                icon = Icons.Default.ThumbUp,
                                label = if (state.tasteLiked) "Gostei ✓" else "Gostei",
                                tint = if (state.tasteLiked) Accent else TextPrimary,
                                onClick = { viewModel.toggleTasteLike() },
                            )
                            DetailActionIcon(
                                icon = Icons.Default.ThumbDown,
                                label = if (state.tasteDisliked) "Não gostei ✓" else "Não gostei",
                                tint = if (state.tasteDisliked) LiveRed else TextPrimary,
                                onClick = { viewModel.toggleTasteDislike() },
                            )
                            DetailActionIcon(
                                icon = if (state.tasteFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                label = if (state.tasteFavorite) "Favorito ✓" else "Favorito",
                                tint = if (state.tasteFavorite) Gold else TextPrimary,
                                onClick = { viewModel.toggleTasteFavorite() },
                            )
                            // Folha Sobre o título (Lote 11, v1.21.0).
                            if (hasAbout) {
                                DetailActionIcon(
                                    icon = Icons.Default.Info,
                                    label = "Sobre",
                                    onClick = { aboutOpen = true },
                                )
                            }
                        }
                    }

                    // Sinopse da série (Lote mpv 1, correção 3): ABAIXO das
                    // ações, p/ a classificação não ficar separada das opções.
                    // Filmes têm a sinopse na seção Sobre, abaixo.
                    if (isSeries && overview.isNotBlank()) {
                        Text(
                            overview,
                            fontSize = 15.sp,
                            color = TextSecondary,
                            lineHeight = 23.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 14.dp),
                        )
                    }

                    // Direção e roteiro (remodel v1.44.0): abaixo da sinopse da série.
                    if (isSeries) CrewCredits(state.directors, state.writers)

                    // Linha "Ready" (Lote 11, v1.21.0): a melhor fonte antes de
                    // tocar — resolução, HDR/DV/áudio. Só com fontes prontas e
                    // pelo menos um dado real; sem dado nenhum, some (nunca inventa).
                    if (!isSeries && primary.ready) {
                        val facts = state.movieFacts()
                        val bestFact = facts.getOrNull(viewModel.bestSourceIndex())
                        val readyParts = bestFact?.let { f ->
                            buildList {
                                if (f.rank > 0) add(heightLabel(f.rank))
                                if (hasDolbyVision(f.label)) add("Dolby Vision") else if (hasHdr(f.label)) add("HDR")
                                if (hasAtmos(f.label)) add("Atmos")
                                when (langOf(f.label)) {
                                    "dub" -> add("Dublado")
                                    "leg" -> add("Legendado")
                                }
                            }
                        }.orEmpty()
                        if (readyParts.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.Check, null, tint = Accent, modifier = Modifier.size(16.dp))
                                Text(
                                    "Melhor fonte · " + readyParts.joinToString(" · "),
                                    fontSize = 13.sp,
                                    color = TextSecondary,
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Erro de carregamento (TMDB falhou / load travou): nunca tela preta
                    // para sempre — mostra o erro e o retry.
                    val loadError = state.error
                    if (loadError != null && !state.isLoading) {
                        Spacer(Modifier.height(14.dp))
                        ErrorRetryCard(message = loadError, onRetry = { viewModel.retry() })
                    }

                    // Hotfix v1.47.1 (Fix 5c): o "Próximo seriado" saiu daqui p/
                    // o FIM do detalhe (último item do LazyColumn).

                    Spacer(Modifier.height(16.dp))

                    // Genre chips (pill, padrão TV)
                    if (genres.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            genres.forEach { genre ->
                                Text(
                                    genre,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextSecondary,
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Surface2)
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                    }

                    // Título da seção de episódios (séries) — sem aba "Sobre" (sinopse já está acima).
                    // Com abas (Fase B) o título some: a aba "Episódios" já diz tudo.
                    if (isSeries && !detailTabsOn) {
                        com.aotv.app.ui.common.Eyebrow("Temporadas", Modifier.padding(bottom = 3.dp))
                        Text(
                            "Episódios",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = TextPrimary,
                        )
                    }
                }
            }

            // ── Abas do detalhe (Fase B, opt-in) ─────────────────────────────
            // Fixa no topo ao rolar; com uma aba só, nem aparece.
            if (detailTabsOn && detailTabList.size > 1) {
                stickyHeader(key = "detail-tabs") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (cinematicBg) Background.copy(alpha = 0.85f) else Background)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = pad, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        detailTabList.forEach { (id, label) ->
                            com.aotv.app.ui.common.FilterChipPill(label, activeDetailTab == id, onClick = { detailTab = id })
                        }
                    }
                }
            }

            // ── Seção "Sobre" (sinopse + fontes) — SÓ filme (série tem sinopse acima) ──
            if (!isSeries && (!detailTabsOn || activeDetailTab == "sobre")) {
                // Synopsis
                item {
                    if (overview.isNotBlank()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = pad)
                                .padding(top = 22.dp),
                        ) {
                            com.aotv.app.ui.common.Eyebrow("Sinopse", Modifier.padding(bottom = 8.dp))
                            Text(
                                overview,
                                fontSize = 15.sp,
                                color = TextSecondary,
                                lineHeight = 24.sp,
                                modifier = Modifier.widthIn(max = 760.dp),
                            )
                            // Orçamento e receita (Lote 3 item 7): só filmes, só quando o
                            // TMDB trouxe valor > 0. Séries não têm esses campos no TMDB —
                            // budget/revenue ficam 0 e nada aparece. Sem dado, não mostra nada.
                            if (state.budget > 0 || state.revenue > 0) {
                                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (state.budget > 0) Text(
                                        "Orçamento · ${formatMoneyUsdBr(state.budget)}",
                                        fontSize = 14.sp, color = TextSecondary, fontFamily = ManropeFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (state.revenue > 0) Text(
                                        "Receita · ${formatMoneyUsdBr(state.revenue)}",
                                        fontSize = 14.sp, color = TextSecondary, fontFamily = ManropeFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            // Direção e roteiro (remodel v1.44.0): abaixo da sinopse do filme.
                            CrewCredits(state.directors, state.writers, Modifier.padding(top = 14.dp))
                            // Produção (Lote 2 item 9b): logos em cartões brancos, como no
                            // BestCine; tocar abre a página da produtora. Sem logo, o nome.
                            if (state.studioDetails.isNotEmpty()) {
                                Text(
                                    "Produção",
                                    fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary,
                                    modifier = Modifier.padding(top = 22.dp, bottom = 10.dp),
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(state.studioDetails, key = { it.id }) { studio ->
                                        val logoUrl = studio.logoPath?.takeIf { it.isNotBlank() }
                                            ?.let { "https://image.tmdb.org/t/p/w185$it" }
                                        Box(
                                            Modifier
                                                .width(104.dp).height(56.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White)
                                                .clickable(enabled = studio.id > 0) { onCompanyClick(studio.id, studio.name) }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (logoUrl != null) {
                                                AsyncImage(
                                                    model = logoUrl,
                                                    contentDescription = studio.name,
                                                    contentScale = ContentScale.Fit,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Text(
                                                    studio.name, color = Color.Black, fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily,
                                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Fontes do FILME (Lote 2 item 9d): a lista inline saiu — as fontes
            // vivem numa folha, aberta pelo Reproduzir ou por este cartão.
            // Frente 4 (item 4.6, v1.52.0): "Fontes só no player" esconde a seção.
            if (!isSeries && !sourcesOnlyPlayer && (!detailTabsOn || activeDetailTab == "fontes")) {
                item {
                    val sourceCount = state.stremioStreams.size
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = pad)
                            .padding(top = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column {
                                com.aotv.app.ui.common.Eyebrow("Disponível em", Modifier.padding(bottom = 3.dp))
                                Text("Fontes", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
                            }
                            if (state.isLoading) {
                                CircularProgressIndicator(
                                    color = Accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text(
                                    "$sourceCount encontrada${if (sourceCount != 1) "s" else ""}",
                                    fontSize = 13.sp,
                                    color = TextTertiary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = ManropeFontFamily,
                                )
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(BackgroundCard)
                                .border(1.dp, Border, RoundedCornerShape(14.dp))
                                // Libera com >=1 fonte achada: não espera os addons Stremio
                                // terminarem (a folha continua buscando com ela aberta).
                                .clickable(enabled = sourceCount >= 1) { movieSourcesOpen = true }
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Ver fontes",
                                    fontSize = 15.sp, color = TextPrimary,
                                    fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily,
                                )
                                Icon(Icons.Default.ChevronRight, "Ver fontes", tint = TextTertiary)
                            }
                        }
                        if (state.stremioLoading) {
                            Text(
                                "Buscando em addons Stremio…",
                                color = TextTertiary, fontSize = 12.sp,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }

                // Spacer before bottom
                item { Spacer(Modifier.height(28.dp)) }
            }

            // ── Episódios tab (series only) ─────────────────────────────────
            if (isSeries && (!detailTabsOn || activeDetailTab == "episodios")) {
                // Temporadas (Lote 2 item 9e): pôsteres (padrão) ou texto, com
                // toggle no cabeçalho — como no BestCine. Sem pôster no TMDB,
                // só os chips de texto (o toggle nem aparece).
                val postersOn = seasonStyleId == "posters" && state.seasonPosters.isNotEmpty()
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = pad)
                            .padding(top = 18.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Temporadas", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
                        if (state.seasonPosters.isNotEmpty()) {
                            com.aotv.app.ui.common.FilterChipPill(
                                if (postersOn) "Pôsteres" else "Texto",
                                true,
                                onClick = { detailPrefs.setSeasonStyle(if (postersOn) "text" else "posters") },
                            )
                        }
                    }
                }
                if (postersOn) {
                    item {
                        LazyRow(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = pad)
                                .padding(top = 4.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items((1..maxOf(1, numberOfSeasons)).toList(), key = { it }) { season ->
                                val selected = state.selectedSeason == season
                                val posterUrl = state.seasonPosters[season]
                                Column(
                                    Modifier
                                        .width(104.dp)
                                        // Round 2 (v1.48.0): o fundo acompanha a temporada
                                        // tocada — o pôster dela vira o backdrop do hero.
                                        .clickable {
                                            seasonBackdropUrl = posterUrl
                                            viewModel.loadSeason(detailItem.tmdbId, season)
                                        },
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .width(104.dp).aspectRatio(2f / 3f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(BackgroundCard)
                                            .border(
                                                if (selected) 2.dp else 1.dp,
                                                if (selected) Accent else Border,
                                                RoundedCornerShape(12.dp),
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (posterUrl != null) {
                                            AsyncImage(
                                                model = posterUrl,
                                                contentDescription = "Temporada $season",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Text(
                                                "T$season", color = TextTertiary, fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily,
                                            )
                                        }
                                    }
                                    Text(
                                        "Temporada $season",
                                        fontSize = 13.sp, color = if (selected) TextPrimary else TextSecondary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                        fontFamily = ManropeFontFamily, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Season chips (FilterChipPill pattern)
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = pad)
                                .padding(top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (1..maxOf(1, numberOfSeasons)).forEach { season ->
                                val selected = state.selectedSeason == season
                                SeasonChip(
                                    label = "Temporada $season",
                                    selected = selected,
                                    onClick = { viewModel.loadSeason(detailItem.tmdbId, season) },
                                )
                            }
                        }
                    }
                }

                // Lista exibida: temporada selecionada, filtrada pela busca e
                // ordenada pelo modo escolhido — calculada 1x e usada pelo
                // mapa, pelo contador e pelos cards (mesma ordem nos três).
                val seasonEpisodes = state.seasons[state.selectedSeason] ?: emptyList()
                val baseEpisodes = sortEpisodes(filterEpisodes(seasonEpisodes, episodeQuery), EpisodeSort.fromId(episodeSortId))
                // Ordem TVDB (Lote 23): só reordena quando o modo é "Nº" —
                // Data/Nota continuam mandando — e só quando o mapa carregou
                // (sem mapa, a lista segue na ordem oficial).
                val episodes = if (episodeSortId == EpisodeSort.NUMBER.id) sortEpisodesByTvdb(baseEpisodes, tvdbOrder) else baseEpisodes

                // ── Navegador de episódios (Lote 2 item 3) ─────────────────
                // Busca + ordenação + Rating Map, SOBRE os cards da Fase B.
                // Escopo: a temporada do chip selecionado (as temporadas
                // carregam sob demanda; buscar em todas exigiria baixar todas).
                // Tudo filtra em memória — trocar a busca não recarrega a série.
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = pad)
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = episodeQuery,
                            onValueChange = { episodeQuery = it },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, null, tint = TextTertiary) },
                            trailingIcon = {
                                if (episodeQuery.isNotEmpty()) IconButton(onClick = { episodeQuery = "" }) {
                                    Icon(Icons.Default.Clear, "Limpar busca", tint = TextTertiary)
                                }
                            },
                            placeholder = { Text("Buscar episódio…", color = TextTertiary, fontSize = 15.sp) },
                            textStyle = LocalTextStyle.current.copy(color = TextPrimary, fontSize = 15.sp),
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Accent, unfocusedBorderColor = Color.Transparent, cursorColor = Accent,
                                focusedContainerColor = Surface2, unfocusedContainerColor = Surface2,
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Ordenar:",
                                color = TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = ManropeFontFamily,
                            )
                            EpisodeSort.entries.forEach { sort ->
                                com.aotv.app.ui.common.FilterChipPill(
                                    sort.label,
                                    episodeSortId == sort.id,
                                    onClick = { episodeSortId = sort.id },
                                )
                            }
                        }
                        // Rating Map (Lote 2 item 4): uma célula por episódio da
                        // lista exibida, pintada pela nota. Some quando as notas
                        // são desligadas (item 5) — o mapa É a nota, em cor.
                        if (showEpisodeRatings && episodes.isNotEmpty()) {
                            RatingMap(
                                episodes = episodes,
                                onEpisodeClick = { ep -> viewModel.selectEpisode(ep.seasonNumber, ep.episodeNumber) },
                                ratingOrigin = episodeRatingOriginCaption(episodeRatingMode),
                            )
                        }
                        // Lote mpv 2 (v1.37.0), correção C: a nota do Trakt
                        // sumia em silêncio quando não havia Client ID (a
                        // fonte exigia login, mas o endpoint é público).
                        // Sem Client ID, avisa aqui em vez de calar — só
                        // nos modos que usam o Trakt (média ou só Trakt).
                        if (showEpisodeRatings && (episodeRatingMode == MODE_AVERAGE || episodeRatingMode == MODE_TRAKT) && !viewModel.traktConfigured) {
                            Text(
                                "Nota do Trakt indisponível: configure o Client ID do Trakt em Configurações → Trackers (só o Client ID — não precisa conectar a conta).",
                                color = TextTertiary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = ManropeFontFamily,
                            )
                        }
                        if (episodeQuery.isNotBlank()) {
                            Text(
                                "${episodes.size} de ${seasonEpisodes.size} episódios",
                                color = TextTertiary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = ManropeFontFamily,
                            )
                        }
                    }
                }

                // Episódios na horizontal (Lote 2 item 9f): fileira rolável abaixo
                // das temporadas, reutilizando o EpisodeRowCard (largura fixa).
                item {
                    Text(
                        "Temporada ${state.selectedSeason}",
                        fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = pad).padding(top = 14.dp, bottom = 10.dp),
                    )
                }
                item {
                    LazyRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = pad),
                    ) {
                        items(episodes, key = { it.episodeNumber }) { ep ->
                            EpisodeRowCard(
                                episode = ep,
                                // (D) visto (≥90%) vs vendo (em andamento)
                                watched = state.watchedEpisodes.contains("${ep.seasonNumber}:${ep.episodeNumber}"),
                                watching = state.watchingEpisode == "${ep.seasonNumber}:${ep.episodeNumber}",
                                style = episodeStyle,
                                // (Lote 2 item 5) notas desligadas somem da meta do card.
                                showRating = showEpisodeRatings,
                                // (Lote 11, v1.21.0) blur anti-spoiler + esconder-spoilers do calendário.
                                spoilerBlur = spoilerBlurOn,
                                hideUnairedSpoilers = calendarHideSpoilersOn,
                                // (v1.47.1) card mais largo p/ legibilidade no celular.
                                modifier = Modifier.width(340.dp),
                                onPlay = {
                                    onPlayEpisode(detailItem.tmdbId, ep.seasonNumber, ep.episodeNumber, state.seasons[ep.seasonNumber]?.size ?: 0)
                                },
                                // (A) tocar o card abre o painel de fontes/servidores do episódio
                                onSelect = { viewModel.selectEpisode(ep.seasonNumber, ep.episodeNumber) },
                                // (Lote 14, v1.24.0) segurar o card abre o painel de opções do episódio.
                                onLongClick = { episodeOptions = ep },
                            )
                        }
                    }
                }

                // Busca sem resultado: avisa e oferece limpar (diferente de
                // temporada vazia, que é falha de carregamento — ver abaixo).
                if (seasonEpisodes.isNotEmpty() && episodes.isEmpty() && episodeQuery.isNotBlank()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Nenhum episódio corresponde à busca.",
                                color = TextSecondary,
                                fontSize = 14.sp,
                                fontFamily = ManropeFontFamily,
                            )
                            Text(
                                "Limpar busca",
                                color = Accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = ManropeFontFamily,
                                modifier = Modifier.clickable { episodeQuery = "" }.padding(8.dp),
                            )
                        }
                    }
                }

                // Temporada sem episódios carregados e sem erro: avisa e oferece retry
                // em vez de deixar a lista vazia sem explicação.
                if (seasonEpisodes.isEmpty() && !state.isLoading && state.error == null) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Nenhum episódio carregado nesta temporada.",
                                color = TextSecondary,
                                fontSize = 14.sp,
                                fontFamily = ManropeFontFamily,
                            )
                            Text(
                                "Tentar novamente",
                                color = Accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = ManropeFontFamily,
                                modifier = Modifier.clickable { viewModel.retry() }.padding(8.dp),
                            )
                        }
                    }
                }

                item { Spacer(Modifier.height(28.dp)) }
            }

            // ── Lote 8 — Nota agregada, avaliações e frases ───────────────────
            // Cada seção some sem dado real. Com abas, ficam na aba "Notas e frases".
            if (!detailTabsOn || activeDetailTab == "detalhe-extra") {
                if (showAggregateRating && (state.aggregateScore != null || state.aggregateError != null)) {
                    item {
                        AggregateRatingSection(
                            score = state.aggregateScore,
                            sources = state.aggregateSources,
                            error = state.aggregateError,
                            modifier = Modifier.padding(horizontal = pad, vertical = 8.dp),
                        )
                    }
                }
                // Lote 25 (v1.35.0) — Frente D, item 10: onde assistir (TMDB, BR).
                // Smart cast não funciona em propriedade delegada (`state` é `by`
                // collectAsStateWithLifecycle): ler p/ um val local antes do null.
                val watchProviders = state.watchProviders
                if (state.watchProvidersLoaded && watchProviders != null && !watchProviders.isEmpty) {
                    item {
                        WatchProvidersSection(
                            result = watchProviders,
                            modifier = Modifier.padding(horizontal = pad, vertical = 8.dp),
                        )
                    }
                }
                if (showTraktReviews && (state.traktReviewsLoading || state.traktShowReviews.isNotEmpty() || state.traktEpisodeReviews.isNotEmpty() || state.traktReviewsError != null)) {
                    item {
                        TraktReviewsSection(
                            showReviews = state.traktShowReviews,
                            episodeReviews = state.traktEpisodeReviews,
                            isSeries = isSeries,
                            selectedEpisode = state.selectedEpisode,
                            error = state.traktReviewsError,
                            loading = state.traktReviewsLoading,
                            modifier = Modifier.padding(horizontal = pad, vertical = 8.dp),
                        )
                    }
                }
                if (showQuotes && (state.wikiSummary != null || state.wikiQuotes.isNotEmpty() || state.wikiError != null)) {
                    item {
                        WikiQuotesSection(
                            summaryTitle = state.wikiSummaryTitle,
                            summary = state.wikiSummary,
                            quotes = state.wikiQuotes,
                            error = state.wikiError,
                            modifier = Modifier.padding(horizontal = pad, vertical = 8.dp),
                        )
                    }
                }
            }

            // ── Elenco (TMDB credits) ──────────────────────────────────────────
            if (state.cast.isNotEmpty() && (!detailTabsOn || activeDetailTab == "elenco")) {
                item {
                    com.aotv.app.ui.common.SectionHeader("Elenco", Modifier.padding(top = 14.dp), eyebrow = "Quem está no título")
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = PaddingValues(horizontal = pad),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.cast, key = { it.id }) { c ->
                            CastCard(c, onClick = { viewModel.openPerson(c.id, c.name) })
                        }
                    }
                }
            }

            // ── Coleção/franquia em ordem cronológica ──────────────────────────
            if (state.collectionItems.size > 1 && (!detailTabsOn || activeDetailTab == "mais")) {
                item {
                    Column {
                        com.aotv.app.ui.common.Eyebrow("Coleção", Modifier.padding(start = pad, top = 22.dp, bottom = 3.dp))
                        Row(
                            Modifier.fillMaxWidth().padding(start = pad, end = pad, bottom = 10.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                state.collectionName,
                                color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                "${state.collectionItems.size} filmes",
                                color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                        androidx.compose.foundation.lazy.LazyRow(
                            contentPadding = PaddingValues(horizontal = pad),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(state.collectionItems, key = { _, m -> m.tmdbId }) { idx, movie ->
                                CollectionPoster(
                                    order = idx + 1,
                                    movie = movie,
                                    isCurrent = movie.tmdbId == state.item?.tmdbId,
                                    onClick = { onRelatedClick(movie) },
                                )
                            }
                        }
                    }
                }
            }

            // ── Relacionados (TMDB recommendations) ────────────────────────────
            if (state.related.isNotEmpty() && (!detailTabsOn || activeDetailTab == "mais")) {
                item {
                    com.aotv.app.ui.common.SectionHeader("Relacionados", Modifier.padding(top = 18.dp), eyebrow = "Você também pode gostar")
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = PaddingValues(horizontal = pad),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.related, key = { rowKey(it) }) { rel ->
                            val click = remember(rel) { { onRelatedClick(rel) } }
                            com.aotv.app.ui.common.PosterCard(item = rel, onClick = click, modifier = Modifier.width(com.aotv.app.ui.common.posterWidth()))
                        }
                    }
                }
            }

            // Hotfix v1.47.1 (Fix 5c): "Próximo seriado" no FIM do detalhe
            // (antes ficava logo depois da sinopse). Série terminada abre a
            // 1ª série relacionada. Fora do filtro de abas: aparece no fim
            // de qualquer aba ativa, sempre depois de temporadas/episódios e
            // das demais seções.
            if (nextSeries != null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(start = pad, end = pad, top = 18.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(BackgroundCard2)
                            .clickable { onRelatedClick(nextSeries) }
                            .padding(horizontal = pad, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Default.SkipNext, null, tint = Accent, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Próximo seriado", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = SoraFontFamily)
                            Text(nextSeries.title, color = TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = TextTertiary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            item { Spacer(Modifier.height(28.dp)) }
        }
        // Fallback < Android 12 (Lote 4): sem RenderEffect, o scrim fosco
        // escurece o conteúdo atrás da folha quando o toggle está ligado.
        // REMODEL v1.44.0: no Android 12+ não há mais blur atrás das folhas
        // no detalhe (capa limpa) — o scrim escuro da própria folha basta.
        FrostedScrim(panelBlurOn && (sheetOpen || state.personName != null), panelBlurEffect)
        } // fecha o Box do conteúdo do detalhe

        // Lote 21 (v1.31.0) — mini-player do trailer: no topo do detalhe
        // (autoplay) ou PiP flutuante no canto (minimizado). Um só composable
        // e um só player: ao minimizar não desmonta, só muda de lugar — o
        // trailer continua de onde estava. Expandir abre a folha expansível
        // (Lote 2 item 9h); a tela cheia só vem da folha.
        val miniStream = trailerMini
        if (miniStream != null) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = if (trailerMiniPip) Alignment.BottomEnd else Alignment.TopCenter,
            ) {
                com.aotv.app.ui.common.TrailerMiniPlayer(
                    stream = miniStream,
                    pip = trailerMiniPip,
                    modifier = if (trailerMiniPip) {
                        Modifier.width(200.dp).aspectRatio(16f / 9f)
                            .padding(end = 12.dp, bottom = 12.dp).navigationBarsPadding()
                    } else {
                        Modifier.fillMaxWidth().padding(horizontal = pad)
                            .padding(top = 56.dp).aspectRatio(16f / 9f)
                    },
                    onExpand = { trailerMini = null; trailerMiniPip = false; trailerSheet = miniStream },
                    onMinimize = { trailerMiniPip = true },
                    onClose = { trailerMini = null; trailerMiniPip = false },
                    sharedExo = trailerPlayer,
                )
            }
        }

        // ── Folha expansível do trailer (Lote 2 item 9h) ────────────────────
        // O mesmo player do mini e da tela cheia — expandir não recomeça.
        trailerSheet?.let { sheetStream ->
            trailerPlayer?.let { exo ->
                com.aotv.app.ui.common.TrailerSheet(
                    exo = exo,
                    title = title,
                    onExpandFullscreen = { trailerSheet = null; trailerExo = sheetStream },
                    onMinimize = { trailerSheet = null; trailerMini = sheetStream; trailerMiniPip = true },
                    onClose = { trailerSheet = null },
                )
            }
        }

        // ── (A) Painel de FONTES/SERVIDORES do episódio selecionado ────────────
        // Reaproveita o visual do bloco "Fontes" do filme (SourceRow), como bottom sheet.
        // Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, itens 2, 3 e 4): o gerente
        // de lote/inteligente (singleton por applicationContext — a MESMA
        // fila que a tela de Downloads mostra). O download em lote e o
        // inteligente precisam da fonte RESOLVIDA do episódio, e ela só
        // existe aqui, quando a folha abre: o efeito abaixo cumpre o
        // pedido pendente (próximo do inteligente ou episódio querido da
        // temporada) com a melhor fonte baixável da lista; o
        // `onDownloadStremio` abaixo desvia o download p/ o lote quando
        // a folha foi aberta por "Baixar episódio".
        val batchManager = remember { BatchDownloadManager.get(detailContext) }
        LaunchedEffect(state.selectedEpisode, state.episodeStremioStreams) {
            val selected = state.selectedEpisode ?: return@LaunchedEffect
            val selectedSeason = selected.first
            val selectedEpisode = selected.second
            val streams = state.episodeStremioStreams
            if (streams.isEmpty()) return@LaunchedEffect
            batchManager.maybeAutoDownload(
                tmdbId = detailItem.tmdbId,
                type = detailItem.type.name,
                title = title,
                posterUrl = detailItem.posterUrl,
                season = selectedSeason,
                episode = selectedEpisode,
                streams = streams,
            )
        }
        state.selectedEpisode?.let { (season, episode) ->
            EpisodeServersSheet(
                season = season,
                episode = episode,
                // REMODEL v1.44.0: folha opaca — sem blur atrás dela no detalhe,
                // o card translúcido mostraria o conteúdo nítido por baixo.
                stremioStreams = state.episodeStremioStreams,
                facts = state.episodeFacts(),
                debridTag = state.debridTag,
                debridNameTemplate = state.debridNameTemplate,
                stremioLoading = state.episodeStremioLoading,
                pluginDone = state.episodePluginDone,
                pluginTotal = state.episodePluginTotal,
                onDismiss = { viewModel.clearSelectedEpisode() },
                // v1.8.1 — botão Recarregar da folha: re-busca as fontes do episódio.
                onReloadSources = { viewModel.reloadEpisodeSources() },
                onPlayStremio = { s ->
                    // Não marca "visto" ao clicar — só ao passar de 90% no player.
                    viewModel.clearSelectedEpisode()
                    onPlayDirect(
                        s.url, 0, "T$season:E$episode",
                        state.episodeStremioStreams.map { MoviePlayerSource(it.label, it.url, addon = it.addon, stream = it) },
                        season, episode, state.seasons[season]?.size ?: 0,
                    )
                },
                isDownloadable = { viewModel.isDownloadable(it) },
                // A4 (v1.54.0): selo "Não toca neste aparelho" no cartão.
                devicePlayable = { viewModel.isPlayable(it) },
                // Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, item 4): a folha
                // foi aberta por "Baixar episódio" — o download sai da
                // fonte TOCADA aqui. .mp4 segue o caminho antigo
                // (DownloadManager, com "Só Wi-Fi" e fila); HLS/outra
                // fonte vai p/ a fila do lote ([ClipDownloader.downloadFull]
                // resolve a fonte na hora, como o player: a URL da fonte
                // é a URL tocável — o que não é HLS nem MP4 direto é
                // recusado com o motivo, sem baixar nada). Sem pedido de
                // download (abriu por "Ver fontes"), nada muda.
                onDownloadStremio = { s ->
                    if (batchManager.consumeDownloadModeRequest(detailItem.tmdbId, season, episode)) {
                        if (viewModel.isDownloadable(s.url)) {
                            viewModel.downloadSource(s.url, "T$season:E$episode")
                        } else {
                            batchManager.enqueueEpisode(
                                BatchEpisodeRequest(
                                    tmdbId = detailItem.tmdbId,
                                    type = detailItem.type.name,
                                    title = title,
                                    posterUrl = detailItem.posterUrl,
                                    season = season,
                                    episode = episode,
                                    streamUrl = s.url,
                                ),
                            )
                            Toast.makeText(detailContext, "Episódio na fila de downloads.", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        viewModel.downloadSource(s.url, "T$season:E$episode")
                    }
                },
                kodiAddons = state.kodiVideoAddons,
                onOpenKodiAddon = { addonId ->
                    viewModel.clearSelectedEpisode()
                    onOpenKodiAddon(addonId, title)
                },
            )
        }

        // ── Folha de fontes do FILME (Lote 2 item 9d) ─────────────────────────
        // A lista inline saiu: o Reproduzir (sem retomada) e o cartão "Ver
        // fontes" abrem esta folha; cada fonte tocada passa pela guarda de
        // duração (playStremio), como a lista inline fazia.
        if (movieSourcesOpen && !isSeries) {
            EpisodeServersSheet(
                season = 0,
                episode = 0,
                sheetTitle = title,
                stremioStreams = state.stremioStreams,
                facts = state.movieFacts(),
                debridTag = state.debridTag,
                debridNameTemplate = state.debridNameTemplate,
                stremioLoading = state.stremioLoading,
                onDismiss = { movieSourcesOpen = false },
                onReloadSources = { viewModel.reloadMovieSources() },
                // Lote 17 — mesmo ranking da folha do player, diagnóstico
                // honesto sem fonte e a última fonte deste título (como a
                // lista inline fazia antes da folha).
                ranked = viewModel.rankedSources(),
                diagnosis = viewModel.sourceDiagnosis(),
                lastPick = viewModel.lastPickForTitle(),
                onPlayStremio = { s ->
                    movieSourcesOpen = false
                    playStremio(s)
                },
                isDownloadable = { viewModel.isDownloadable(it) },
                // A4 (v1.54.0): selo "Não toca neste aparelho" no cartão.
                devicePlayable = { viewModel.isPlayable(it) },
                onDownloadStremio = { s -> dl(s.url)?.invoke() },
                kodiAddons = state.kodiVideoAddons,
                onOpenKodiAddon = { addonId ->
                    movieSourcesOpen = false
                    onOpenKodiAddon(addonId, title)
                },
            )
        }

        // ── Painel de opções do episódio (Lote 14, v1.24.0) ───────────────────
        // "Ver fontes" abre a mesma folha que tocar o card; as marcações usam
        // só os episódios do catálogo local da temporada selecionada.
        // Lote 23: o painel local (EpisodeOptionsDialogL23, no fim do
        // arquivo) soma a trava de episódio não lançado e "Desmarcar
        // temporada" — o EpisodeOptionsDialog original é de outra frente e
        // não pode ganhar parâmetros sem mexer no arquivo dele.
        episodeOptions?.let { ep ->
            // Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, item 3): números
            // lançados da temporada — o gatilho do download inteligente
            // precisa deles p/ achar o próximo episódio.
            val releasedNumbers = state.seasons[ep.seasonNumber].orEmpty()
                .filter { episodeItem -> isEpisodeReleased(episodeItem) }
                .map { episodeItem -> episodeItem.episodeNumber }.sorted()
            EpisodeOptionsDialogL23(
                episodeLabel = "T${ep.seasonNumber} E${ep.episodeNumber} · ${ep.name.ifBlank { "Episódio ${ep.episodeNumber}" }}",
                episode = ep,
                seasonEpisodes = state.seasons[ep.seasonNumber].orEmpty(),
                watchedEpisodes = state.watchedEpisodes,
                watched = state.watchedEpisodes.contains("${ep.seasonNumber}:${ep.episodeNumber}"),
                hasPrevious = ep.episodeNumber > 1,
                onDismiss = { episodeOptions = null },
                onToggleWatched = {
                    // Só marcação (não desmarcação) alimenta o inteligente.
                    val markingWatched = !state.watchedEpisodes.contains("${ep.seasonNumber}:${ep.episodeNumber}")
                    viewModel.toggleEpisodeWatched(ep.seasonNumber, ep.episodeNumber)
                    if (markingWatched) {
                        batchManager.noteEpisodeWatched(detailItem.tmdbId, detailItem.type.name, title, detailItem.posterUrl, ep.seasonNumber, ep.episodeNumber, releasedNumbers)
                    }
                },
                onMarkPrevious = {
                    viewModel.markPreviousEpisodesWatched(ep.seasonNumber, ep.episodeNumber)
                    val lastPrevious = releasedNumbers.filter { n -> n < ep.episodeNumber }.maxOrNull()
                    if (lastPrevious != null) {
                        batchManager.noteEpisodeWatched(detailItem.tmdbId, detailItem.type.name, title, detailItem.posterUrl, ep.seasonNumber, lastPrevious, releasedNumbers)
                    }
                },
                onMarkSeason = {
                    viewModel.markSeasonWatched(ep.seasonNumber)
                    val lastReleased = releasedNumbers.maxOrNull()
                    if (lastReleased != null) {
                        batchManager.noteEpisodeWatched(detailItem.tmdbId, detailItem.type.name, title, detailItem.posterUrl, ep.seasonNumber, lastReleased, releasedNumbers)
                    }
                },
                onMarkEpisodes = { numbers ->
                    numbers.forEach { n -> viewModel.markEpisodeWatched(ep.seasonNumber, n) }
                    val lastMarked = numbers.maxOrNull()
                    if (lastMarked != null) {
                        batchManager.noteEpisodeWatched(detailItem.tmdbId, detailItem.type.name, title, detailItem.posterUrl, ep.seasonNumber, lastMarked, releasedNumbers)
                    }
                },
                onUnmarkEpisodes = { numbers -> numbers.forEach { n -> viewModel.toggleEpisodeWatched(ep.seasonNumber, n) } },
                onViewSources = { viewModel.selectEpisode(ep.seasonNumber, ep.episodeNumber) },
                // Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, itens 2 e 4):
                // "Baixar episódio" abre a folha de fontes em modo
                // download (a fonte tocada lá é a baixada); "Baixar
                // temporada inteira" marca os lançados como queridos —
                // cada um baixa quando a fonte dele for resolvida.
                onDownloadEpisode = {
                    batchManager.requestEpisodeDownload(detailItem.tmdbId, ep.seasonNumber, ep.episodeNumber)
                    viewModel.selectEpisode(ep.seasonNumber, ep.episodeNumber)
                },
                onDownloadSeason = {
                    batchManager.wantSeason(detailItem.tmdbId, detailItem.type.name, title, detailItem.posterUrl, ep.seasonNumber, releasedNumbers)
                    Toast.makeText(detailContext, "Temporada na fila: cada episódio baixa quando a fonte dele for resolvida.", Toast.LENGTH_LONG).show()
                },
            )
        }

        // ── Trailer no NOSSO ExoPlayer (stream extraído — toca até com embed bloqueado) ──
        trailerExo?.let { s ->
            com.aotv.app.ui.common.TrailerExoOverlay(s.videoUrl, s.audioUrl, onClose = { trailerExo = null }, title = title, sharedExo = trailerPlayer)
        }
        // Fallback: IFrame oficial do YouTube (se a extração falhar).
        if (trailerOpen && state.trailerKey.isNotBlank()) {
            com.aotv.app.ui.common.TrailerYoutubeOverlay(state.trailerKeys.ifEmpty { listOf(state.trailerKey) }) { trailerOpen = false }
        }

        // ── Guarda de duração (Lote 11, v1.21.0): pergunta antes de tocar ───
        guardPending?.let { g ->
            AlertDialog(
                onDismissRequest = { guardPending = null },
                title = { Text("Duração diferente do esperado?") },
                text = { Text("Este arquivo tem ${g.fileMin} min, mas o título tem ${g.runtimeMin} min no TMDB. Pode ser outro filme com o mesmo nome.") },
                confirmButton = {
                    TextButton(onClick = { guardPending = null; confirmGuard(g) }) { Text("Tocar mesmo assim") }
                },
                dismissButton = {
                    TextButton(onClick = { guardPending = null }) { Text("Escolher outra fonte") }
                },
            )
        }

        // ── Sobre o título (Lote 11, v1.21.0): ficha do TMDB ────────────────
        if (aboutOpen) {
            AboutTitleSheet(
                title = title,
                originalTitle = state.originalTitle,
                isSeries = isSeries,
                releaseDate = if (isSeries) state.series?.firstAirDate.orEmpty() else state.item?.releaseDate.orEmpty(),
                // Intervalo de exibição ("1998–2008" / "1998–") p/ a ficha.
                yearRange = yearRange,
                nextEpisodeDate = state.series?.nextEpisodeDate.orEmpty(),
                nextEpisodeSE = state.series?.nextEpisodeSE.orEmpty(),
                certification = certification,
                rating = rating,
                ratingSource = ratingSource,
                voteCount = state.item?.voteCount ?: 0,
                aggregateScore = state.aggregateScore,
                cast = state.cast,
                studios = state.studios,
                collectionName = state.collectionName,
                collectionItems = state.collectionItems,
                onDismiss = { aboutOpen = false },
            )
        }

        // ── Filmografia do ATOR (clicou no elenco) ──────────────────────────────
        state.personName?.let { person ->
            PersonFilmographySheet(
                name = person,
                items = state.personCredits,
                loading = state.personLoading,
                bio = state.personBio,
                details = state.personDetails,
                // REMODEL v1.44.0: folha opaca, como a de fontes (sem blur atrás no detalhe).
                onDismiss = { viewModel.closePerson() },
                onItemClick = { rel -> viewModel.closePerson(); onRelatedClick(rel) },
            )
        }

    }
}

// ── Guarda de duração (Lote 11, v1.21.0) ─────────────────────────────────────
// Play pendente de confirmação: o arquivo destoa >10% da duração do título.
private sealed interface GuardPending {
    val fileMin: Int
    val runtimeMin: Int
    data class Primary(override val fileMin: Int, override val runtimeMin: Int) : GuardPending
    data class Source(val stream: com.aotv.app.data.remote.StremioStream, override val fileMin: Int, override val runtimeMin: Int) : GuardPending
}

// ── Folha Sobre o título (Lote 11, v1.21.0) ──────────────────────────────────
// Ficha do TMDB: datas de lançamento, classificação etária, notas, pessoas,
// estúdios e coleção. Cada linha SOME sem dado real — nunca inventa. Mesmo
// visual da folha de filmografia (scrim + card inferior). Só no detalhe do
// celular; na TV o detalhe não tem esta folha (documentado).
@Composable
private fun AboutTitleSheet(
    title: String,
    originalTitle: String,
    isSeries: Boolean,
    releaseDate: String,
    /** Intervalo de exibição da série ("1998–2008" / "1998–"). "" = sem dado. */
    yearRange: String = "",
    nextEpisodeDate: String,
    nextEpisodeSE: String,
    certification: String,
    rating: Double,
    ratingSource: String = "TMDB",
    voteCount: Int,
    aggregateScore: Int?,
    cast: List<com.aotv.app.domain.model.CastMember>,
    studios: List<String>,
    collectionName: String,
    collectionItems: List<MovieItem>,
    blurred: Boolean = false,
    onDismiss: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(if (blurred) Background.copy(alpha = 0.86f) else Background)
                .border(1.dp, Border, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                // REMODEL v1.44.0: mesmo gutter da página (28.dp em tela larga).
                .padding(com.aotv.app.ui.common.pagePadding())
                .navigationBarsPadding(),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SOBRE", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, fontFamily = ManropeFontFamily, letterSpacing = 1.2.sp)
                    Text(title, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, fontFamily = SoraFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassCircleButton(icon = Icons.Default.Close, onClick = onDismiss, size = 38.dp, iconTint = TextSecondary, contentDescription = "Fechar")
            }
            Spacer(Modifier.height(6.dp))
            // Notas: fonte da nota exibida (MDBList ou TMDB) + agregada
            // (MDBList). Os votos são do TMDB e só acompanham a nota TMDB.
            // Sem nota nenhuma, a linha some.
            val notesValue = buildList {
                if (rating > 0) {
                    val votes = if (ratingSource == "TMDB" && voteCount > 0) " · ${java.text.NumberFormat.getInstance(java.util.Locale("pt", "BR")).format(voteCount)} votos" else ""
                    add("$ratingSource · ${"%.1f".format(rating).replace('.', ',')}/10$votes")
                }
                if (aggregateScore != null) add("Agregada · $aggregateScore/100")
            }.joinToString("\n")
            val hasAnyRow = (originalTitle.isNotBlank() && !originalTitle.equals(title, ignoreCase = true)) ||
                releaseDate.isNotBlank() || nextEpisodeDate.isNotBlank() || certification.isNotBlank() ||
                notesValue.isNotBlank() || cast.isNotEmpty() || studios.isNotEmpty() || collectionName.isNotBlank()
            if (!hasAnyRow) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Sem ficha disponível", color = TextTertiary, fontSize = 14.sp)
                }
            } else {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    if (originalTitle.isNotBlank() && !originalTitle.equals(title, ignoreCase = true)) {
                        item { AboutRow("Título original", originalTitle) }
                    }
                    if (releaseDate.isNotBlank()) {
                        item { AboutRow(if (isSeries) "Estreia" else "Lançamento", fmtIsoDateMobile(releaseDate)) }
                    }
                    // Intervalo de exibição (remodel v1.44.0): o fim só existe no detalhe.
                    if (isSeries && yearRange.isNotBlank()) {
                        item { AboutRow("Exibição", yearRange) }
                    }
                    if (nextEpisodeDate.isNotBlank()) {
                        val nextValue = if (nextEpisodeSE.isNotBlank()) "$nextEpisodeSE · ${fmtIsoDateMobile(nextEpisodeDate)}" else fmtIsoDateMobile(nextEpisodeDate)
                        item { AboutRow("Próximo episódio", nextValue) }
                    }
                    if (certification.isNotBlank()) {
                        item { AboutRow("Classificação etária", certification) }
                    }
                    if (notesValue.isNotBlank()) {
                        item { AboutRow("Notas", notesValue) }
                    }
                    if (cast.isNotEmpty()) {
                        val shown = cast.take(8)
                        val lines = shown.joinToString("\n") { m ->
                            m.name + if (m.character.isNotBlank()) " — ${m.character}" else ""
                        } + if (cast.size > 8) "\n+ mais ${cast.size - 8}" else ""
                        item { AboutRow("Elenco", lines) }
                    }
                    if (studios.isNotEmpty()) {
                        item { AboutRow("Estúdios", studios.joinToString(" · ")) }
                    }
                    if (collectionName.isNotBlank()) {
                        val count = if (collectionItems.isNotEmpty()) " · ${collectionItems.size} filmes" else ""
                        item { AboutRow("Coleção", collectionName + count) }
                    }
                }
            }
        }
    }
}

/** Direção e roteiro abaixo da sinopse (remodel v1.44.0, referência Nuvio). Some sem dado. */
@Composable
private fun CrewCredits(
    directors: List<String>,
    writers: List<String>,
    modifier: Modifier = Modifier,
) {
    if (directors.isEmpty() && writers.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (directors.isNotEmpty()) CrewLine("Direção", directors.joinToString(" · "))
        if (writers.isNotEmpty()) CrewLine("Roteiro", writers.joinToString(" · "))
    }
}

@Composable
private fun CrewLine(label: String, names: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily)
        Text(
            names, color = TextSecondary, fontSize = 13.sp, fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Uma linha da ficha: rótulo pequeno + valor. */
@Composable
private fun AboutRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, fontFamily = ManropeFontFamily, letterSpacing = 1.2.sp)
        Text(value, color = TextPrimary, fontSize = 15.sp, fontFamily = ManropeFontFamily, lineHeight = 22.sp)
    }
}

// ── Filmografia do ator (grade de títulos em que atuou) ───────────────────────
@Composable
private fun PersonFilmographySheet(
    name: String,
    items: List<MovieItem>,
    loading: Boolean,
    bio: String? = null,
    details: String? = null,
    // Lote 3 item 4: com o blur ligado, o card fica translúcido (vidro fosco)
    // e o conteúdo da página atrás aparece desfocado; desligado, opaco como antes.
    blurred: Boolean = false,
    onDismiss: () -> Unit,
    onItemClick: (MovieItem) -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(if (blurred) Background.copy(alpha = 0.86f) else Background)
                .border(1.dp, Border, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                // REMODEL v1.44.0: mesmo gutter da página (28.dp em tela larga).
                .padding(com.aotv.app.ui.common.pagePadding())
                .navigationBarsPadding(),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("FILMOGRAFIA", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, fontFamily = ManropeFontFamily, letterSpacing = 1.2.sp)
                    Text(name, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, fontFamily = SoraFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassCircleButton(icon = Icons.Default.Close, onClick = onDismiss, size = 38.dp, iconTint = TextSecondary, contentDescription = "Fechar")
            }
            // Lote 21 (v1.31.0): ficha da pessoa — bio (TMDB, senão Wikipédia)
            // + departamento/nascimento/local. Sem dado, a seção some.
            if (!details.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(details, color = TextSecondary, fontSize = 13.sp, fontFamily = ManropeFontFamily)
            }
            if (!bio.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    bio, color = TextSecondary, fontSize = 14.sp, lineHeight = 21.sp,
                    fontFamily = ManropeFontFamily, maxLines = 8, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
            } else if (items.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nada encontrado", color = TextTertiary, fontSize = 14.sp)
                }
            } else {
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(com.aotv.app.ui.common.posterWidth()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    gridItems(items, key = { it.tmdbId }) { m ->
                        com.aotv.app.ui.common.PosterCard(item = m, onClick = { onItemClick(m) }, typeBadge = true)
                    }
                }
            }
        }
    }
}

// ── (A) Bottom sheet de fontes/servidores de um episódio ──────────────────────
// Lote 2 item 9d: a mesma folha serve o FILME (sheetTitle = título do filme;
// season/episode ficam 0 e só o cabeçalho muda).
@Composable
private fun EpisodeServersSheet(
    season: Int,
    episode: Int,
    stremioStreams: List<com.aotv.app.data.remote.StremioStream>,
    facts: List<com.aotv.app.data.remote.SourceFacts>,
    debridTag: String = "",
    /** CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid (vazio = nome de sempre). */
    debridNameTemplate: String = "",
    stremioLoading: Boolean,
    // Título do cabeçalho (filme); null = "Episódio N · Fontes" (série).
    sheetTitle: String? = null,
    // v1.0.7 — progresso dos plugins do Nuvio (quantos já responderam de
    // quantos); o rodapé mostra "Buscando em plugins… X/55" enquanto houver
    // pendente, para não parecer travado.
    pluginDone: Int = 0,
    pluginTotal: Int = 0,
    onDismiss: () -> Unit,
    // v1.8.1 — botão Recarregar: re-busca as fontes do episódio (ViewModel).
    // null = sem botão (só aparece quando há de onde recarregar).
    onReloadSources: (() -> Unit)? = null,
    onPlayStremio: (com.aotv.app.data.remote.StremioStream) -> Unit,
    isDownloadable: (String) -> Boolean = { false },
    onDownloadStremio: (com.aotv.app.data.remote.StremioStream) -> Unit = {},
    // v1.4, Fase 4 — grupo "Addons Kodi" na folha (addons de vídeo
    // habilitados; tocar abre o navegador do addon).
    kodiAddons: List<com.aotv.app.data.kodi.KodiAddonStore.KodiAddon> = emptyList(),
    onOpenKodiAddon: (String) -> Unit = {},
    // Fase C — prefs da folha (busca, emblemas, logo, fixadas).
    streamPrefs: StreamPrefsViewModel = hiltViewModel(),
    // Lote 17 — ranking, diagnóstico e última fonte (a lista inline do filme
    // passava; a folha do filme passa também — o episódio segue sem).
    ranked: List<com.aotv.app.data.remote.RankedSource> = emptyList(),
    diagnosis: String = "",
    lastPick: com.aotv.app.data.local.LastSourcePick? = null,
    /** A4 (v1.54.0): selo "Não toca neste aparelho" no cartão da fonte. */
    devicePlayable: (String) -> Boolean = { true },
    // Lote 3 item 4: com o blur ligado, o card fica translúcido (vidro fosco)
    // e o conteúdo da página atrás aparece desfocado; desligado, opaco como antes.
    blurred: Boolean = false,
) {
    // Scrim cobre a tela inteira; toque fora fecha.
    val scrimSrc = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = scrimSrc, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Card inferior — não fecha ao tocar dentro. Altura limitada a 80% da tela
        // (remodel v1.44.0, estilo Nuvio: folha compacta, não quase-tela-cheia) e
        // lista rolável: com muitas fontes o card crescia além da tela e o resto ficava
        // inalcançável (sem rolagem, nem o "Mostrar mais" aparecia).
        val cardSrc = remember { MutableInteractionSource() }
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(if (blurred) BackgroundCard.copy(alpha = 0.86f) else BackgroundCard)
                .border(1.dp, Border, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .clickable(interactionSource = cardSrc, indication = null, onClick = {})
                // REMODEL v1.44.0: mesmo gutter da página (28.dp em tela larga).
                .padding(horizontal = com.aotv.app.ui.common.pagePadding())
                .padding(top = 12.dp, bottom = 14.dp)
                .navigationBarsPadding(),
        ) {
            // Grabber
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BorderSubtle),
            )
            Spacer(Modifier.height(10.dp))
            // Header: eyebrow + título + fechar
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        "DISPONÍVEL EM",
                        color = Accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = ManropeFontFamily,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                    Text(
                        sheetTitle ?: "Episódio $episode · Fontes",
                        fontFamily = SoraFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        color = TextPrimary,
                        letterSpacing = (-0.3).sp,
                    )
                }
                GlassCircleButton(
                    icon = Icons.Default.Close,
                    onClick = onDismiss,
                    size = 38.dp,
                    iconTint = TextSecondary,
                    contentDescription = "Fechar",
                )
            }
            Spacer(Modifier.height(12.dp))

            // Estado da lista (filtros/limite) lembrado aqui, na folha — a função
            // auxiliar LazyListScope.sourceListItems não compilava (o compilador
            // recusou chamar @Composable com receiver LazyListScope de dentro do
            // conteúdo do LazyColumn), então os items ficam inline aqui.
            // Fase C: emblemas, logo e fixadas vêm das prefs de streams. A busca
            // é SEMPRE visível na folha (remodel v1.44.0, referência Nuvio) —
            // a pref só vale p/ a lista inline do filme.
            val pinned by streamPrefs.pinned.collectAsStateWithLifecycle()
            val cardPrefs = rememberStreamCardPrefs(streamPrefs)
            val sourceData = rememberSourceListData(
                stremioStreams, facts, pinned,
                // Recarregar fica ocupado enquanto addons ou plugins ainda respondem.
                loading = stremioLoading || (pluginTotal > 0 && pluginDone < pluginTotal),
                onReloadSources = onReloadSources,
                ranked = ranked,
                diagnosis = diagnosis,
                lastPick = lastPick,
                devicePlayable = devicePlayable,
                debridTag = debridTag,
                debridNameTemplate = debridNameTemplate,
            )
            val cols = if (com.aotv.app.ui.common.isWideLayout()) 2 else 1

            // LazyColumn com keys estáveis: a posição do scroll sobrevive quando
            // fontes chegam e a lista cresce (com Column + verticalScroll, o
            // "Mostrar mais" voltava pro topo e as outras fontes não apareciam).
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Fontes dos addons, tocam no ExoPlayer.
                if (sourceData.groups.isNotEmpty()) item(key = "count") {
                    Text("${sourceData.groups.size} versões em ${sourceData.streamCount} fontes", color = TextTertiary, fontSize = 13.sp)
                }
                // REMODEL v1.44.0: busca sempre visível + chips combinados numa
                // só fileira (provedores com contagem, idioma, qualidade).
                item(key = "filters") { SourceListFilters(sourceData, showSearch = true, combinedChips = true) }
                sourceData.sections.forEach { (addon, gs) ->
                    item(key = "section-$addon") {
                        SourceSectionHeader(addon, gs.size, pinned = addon in pinned,
                            onTogglePin = { streamPrefs.togglePin(addon) })
                    }
                    gs.chunked(cols.coerceAtLeast(1)).forEach { row ->
                        // Key = url do lead do 1º grupo da fileira (estável por grupo).
                        item(key = "row-${row.first().lead.url}") {
                            SourceCardRow(
                                row, sourceData, "", onPlayStremio,
                                { s -> if (isDownloadable(s.url)) ({ onDownloadStremio(s) }) else null },
                                cols, debridTag, cardPrefs,
                            )
                        }
                    }
                }
                if (sourceData.filtered.size > sourceData.limit) item(key = "more") {
                    com.aotv.app.ui.common.AotvButton("Mostrar mais (${sourceData.filtered.size - sourceData.limit})", { sourceData.onMore() })
                }
                // v1.4, Fase 4 — grupo "Addons Kodi": os addons de vídeo
                // habilitados entram como fontes navegáveis (o Kodi não
                // busca por título aqui — tocar abre o catálogo do addon).
                if (kodiAddons.isNotEmpty()) {
                    item(key = "kodi-header") { SourceSectionHeader("Addons Kodi", kodiAddons.size) }
                    kodiAddons.forEach { addon ->
                        item(key = "kodi-${addon.id}") {
                            SourceRow(
                                label = com.aotv.app.data.kodi.KodiPluginRunner.cleanKodiText(
                                    addon.name.ifBlank { addon.id },
                                ),
                                quality = "v${addon.version.ifBlank { "?" }}",
                                tag = "KODI",
                                tagColor = Accent,
                                onClick = { onOpenKodiAddon(addon.id) },
                            )
                        }
                    }
                }
                if (sourceData.filtered.isEmpty() && stremioStreams.isNotEmpty()) item(key = "empty-list") {
                    Text(
                        if (sourceData.query.isNotBlank()) "Nenhuma fonte bate com essa busca."
                        else if (sourceData.wrongCount > 0 && !sourceData.showWrong) "As fontes encontradas parecem ser de outro filme. Use Mostrar todas para conferir."
                        else "Nenhuma versão neste filtro.", color = TextSecondary, fontSize = 13.sp,
                    )
                }
                if (stremioLoading) {
                    item(key = "loading") {
                        Text(
                            "Buscando em addons Stremio…",
                            color = TextTertiary, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                } else if (stremioStreams.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            "Nenhum addon tem este episódio.",
                            color = TextTertiary, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
                // v1.0.7 — progresso dos plugins do Nuvio: enquanto houver
                // plugin sem responder, mostra quantos já voltaram, para não
                // parecer que a folha travou (a fila leva minutos).
                if (pluginTotal > 0 && pluginDone < pluginTotal) {
                    item(key = "loading-plugins") {
                        Text(
                            "Buscando em plugins… $pluginDone/$pluginTotal",
                            color = TextTertiary, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

// ── Lista de fontes com filtros e o resultado do teste ──────────────────────
private val SRC_FILTERS = listOf<Triple<String, String, (com.aotv.app.data.remote.SourceFacts) -> Boolean>>(
    Triple("all", "Todas") { true },
    Triple("dub", "Dublado") { it.lang == "dub" },
    Triple("leg", "Legendado") { it.lang == "leg" },
    // Qualidade do nome primeiro (igual ao webOS). Filme 1080p em scope tem 800 linhas reais.
    Triple("4k", "4K") { (it.labelRank.takeIf { q -> q > 0 } ?: it.rank) >= 2000 },
    Triple("1080", "1080p") { (it.labelRank.takeIf { q -> q > 0 } ?: it.rank) in 1000..1199 },
    Triple("hdr", "HDR") { com.aotv.app.data.remote.hasHdr(it.label) || com.aotv.app.data.remote.hasDolbyVision(it.label) },
    Triple("instant", "Instantâneo") { it.debrid >= 2 },
)

/**
 * Estado + dados derivados da lista de fontes. Compartilhado entre o SourceList
 * em Column (filme/TV) e a versão em LazyColumn da folha de episódio: o estado
 * (filtros, limite) sobrevive à recriação com rememberSaveable, e a LazyColumn
 * com keys estáveis segura a posição do scroll quando a lista cresce.
 */
private class SourceListData(
    val groups: List<ReleaseGroup>,
    val streamCount: Int,
    val wrongCount: Int,
    val visible: List<ReleaseGroup>,
    val counts: Map<String, Int>,
    /** Fontes presentes (nome, nº de grupos), na ordem das seções. */
    val sources: List<Pair<String, Int>>,
    val filtered: List<ReleaseGroup>,
    val shown: List<ReleaseGroup>,
    val sections: List<Map.Entry<String, List<ReleaseGroup>>>,
    val best: String?,
    val filter: String,
    val onFilterChange: (String) -> Unit,
    val showWrong: Boolean,
    val onShowWrongChange: (Boolean) -> Unit,
    val sourceFilter: String,
    val onSourceFilterChange: (String) -> Unit,
    /** Busca por texto livre (Fase C): só da sessão, não persiste. */
    val query: String,
    val onQueryChange: (String) -> Unit,
    val limit: Int,
    val onMore: () -> Unit,
    /** true enquanto as fontes ainda estão chegando (o Recarregar gira e trava). */
    val loading: Boolean,
    /** Recarrega as fontes e reseta o "Mostrar mais". null = sem botão Recarregar. */
    val onReload: (() -> Unit)?,
    val fact: (com.aotv.app.data.remote.StremioStream) -> com.aotv.app.data.remote.SourceFacts,
    val playable: (ReleaseGroup) -> com.aotv.app.data.remote.StremioStream,
    val addonOf: (ReleaseGroup) -> String,
    /** A4 (v1.54.0): o aparelho toca a fonte com este rótulo? Default true
     *  (sem dado medido, nada é marcado). Alimenta o selo no cartão. */
    val devicePlayable: (String) -> Boolean = { true },
    /** Sigla do debrid em uso ("RD", "TB", "PM") — alimenta o {servico} do modelo. */
    val debridTag: String = "",
    /** CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid. Vazio = nome de sempre. */
    val debridNameTemplate: String = "",
    /** Score do ranking por URL (Lote 17): o mesmo do player. Vazio = sem ranking. */
    val rankedByUrl: Map<String, com.aotv.app.data.remote.RankedSource> = emptyMap(),
    /** Filtro de idioma acima da lista (Lote 17 item 5): "" | "dub" | "leg" | "original". */
    val langFilter: String = "",
    val onLangFilterChange: (String) -> Unit = {},
    /** Diagnóstico honesto quando não há fonte (Lote 17 item 7). */
    val diagnosis: String = "",
    /** Última fonte à mão neste título (Lote 17 item 6): addon + qualidade, nunca a URL. */
    val lastPick: com.aotv.app.data.local.LastSourcePick? = null,
)

/** Normaliza p/ busca: minúsculo e sem acento ("Dublado" casa com "dublado"). */
private fun normBusca(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .lowercase()

/** Palavras de qualidade que o rank do stream cobre ("4k" casa com 2160p e vice-versa). */
private fun qualityWords(rank: Int): String = when {
    rank >= 2160 -> "4k 2160p uhd"
    rank >= 1440 -> "1440p 2k"
    rank >= 1080 -> "1080p fullhd fhd"
    rank >= 720 -> "720p hd"
    rank >= 480 -> "480p sd"
    else -> ""
}

/**
 * A busca casa com addon, qualidade, idioma, codec, servidor/grupo e título do arquivo:
 * o rótulo cru do addon já traz quase tudo isso, e o resto (qualidade normalizada, idioma,
 * nome do arquivo) entra no texto. Toda palavra digitada precisa aparecer em algum lugar
 * do grupo.
 */
private fun groupMatchesQuery(
    group: ReleaseGroup,
    words: List<String>,
    fact: (com.aotv.app.data.remote.StremioStream) -> com.aotv.app.data.remote.SourceFacts,
): Boolean {
    val hay = normBusca(buildString {
        group.members.forEach { s ->
            append(' '); append(s.addon)
            append(' '); append(s.label)
            append(' '); append(s.fileName)
            append(' '); append(qualityWords(fact(s).rank))
            append(' '); append(when (fact(s).lang) { "dub" -> "dublado dub"; "leg" -> "legendado leg"; else -> "" })
        }
    })
    return words.all { it in hay }
}

@Composable
private fun rememberSourceListData(
    streams: List<com.aotv.app.data.remote.StremioStream>,
    facts: List<com.aotv.app.data.remote.SourceFacts>,
    /** Addons fixados, na ordem escolhida (Fase C): as seções deles vão p/ o topo. */
    pinned: List<String> = emptyList(),
    /** true enquanto as fontes ainda estão chegando (botão Recarregar ocupado). */
    loading: Boolean = false,
    /** Re-busca as fontes (ViewModel). null = sem botão Recarregar. */
    onReloadSources: (() -> Unit)? = null,
    /** Ranking com score explicado (Lote 17): o mesmo da folha do player. */
    ranked: List<com.aotv.app.data.remote.RankedSource> = emptyList(),
    /** Diagnóstico honesto quando não há fonte (Lote 17 item 7). */
    diagnosis: String = "",
    /** Última fonte à mão neste título (Lote 17 item 6). */
    lastPick: com.aotv.app.data.local.LastSourcePick? = null,
    /** A4 (v1.54.0): selo "Não toca neste aparelho" no cartão da fonte. */
    devicePlayable: (String) -> Boolean = { true },
    debridTag: String = "",
    debridNameTemplate: String = "",
): SourceListData {
    var filter by rememberSaveable { mutableStateOf("all") }
    var showWrong by rememberSaveable { mutableStateOf(false) }
    // Filtro por fonte (""): "Todas" ou o nome do addon/provider.
    var sourceFilter by rememberSaveable { mutableStateOf("") }
    // Filtro de idioma acima da lista (Lote 17 item 5): "" | "dub" | "leg" | "original".
    var langFilter by rememberSaveable { mutableStateOf("") }
    // Busca por texto livre (Fase C): só da sessão, não persiste.
    var query by rememberSaveable { mutableStateOf("") }
    // O limite reseta quando qualquer filtro muda (comportamento antigo).
    var limit by rememberSaveable(filter, showWrong, sourceFilter, query, langFilter) { mutableStateOf(24) }
    // ── Lote 17 item 8 — ordem congelada por ranking (o fix do Lote 14, no detalhe) ──
    // Antes, `filtered` era reordenado a cada probe/addon que chegava (só o
    // pin segurava alguma coisa): a lista pulava no meio da busca, igual ao
    // que o Lote 14 corrigiu na folha do player. Agora a ordem é a do ranking
    // fotografado na chegada — o que já apareceu fica onde está, o novo entra
    // no fim — e o ranking só vale 1x por leva (não a cada probe).
    var frozenOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(ranked) {
        val urls = ranked.map { it.fact.url }
        val known = frozenOrder.toSet()
        frozenOrder = frozenOrder.filter { it in urls } + urls.filter { it !in known }
    }
    val rankedByUrl = remember(ranked) { ranked.associateBy { it.fact.url } }
    val frozenIndex = remember(frozenOrder) { frozenOrder.withIndex().associate { it.value to it.index } }
    // Ordem das fixadas (Fase C): índice na lista de fixadas; quem não está fixado vai depois.
    val pinIndex = remember(pinned) { pinned.withIndex().associate { it.value to it.index } }
    // ── Teste da v1.47.1: a folha travava ao carregar ── Antes, cada emissão do
    // UiState (um probe, um addon) re-derivava TODAS as listas na Main (o
    // remember por lista não segurava porque as entradas mudavam a cada vez).
    // Agora a derivação inteira roda no Dispatchers.Default (produceState): a
    // composição recebe as listas prontas e o initialValue vazio deixa a folha
    // abrir na hora — a primeira leva preenche em seguida.
    val derived by androidx.compose.runtime.produceState(
        initialValue = EMPTY_DERIVED_SOURCE_LISTS,
        streams, facts, filter, showWrong, sourceFilter, query, langFilter, pinIndex, frozenIndex, limit,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            deriveSourceLists(streams, facts, filter, showWrong, sourceFilter, query, langFilter, pinIndex, frozenIndex, limit)
        }
    }
    val groups = derived.groups
    fun fact(s: com.aotv.app.data.remote.StremioStream) = derived.byUrl[s.url]
        ?: com.aotv.app.data.remote.SourceFacts(s.url, s.addon, s.releaseText.ifBlank { s.label }, s.qualityRank)
    fun memberAddon(s: com.aotv.app.data.remote.StremioStream) =
        // Frente 4 (item 4.3d): agregador (AIOStreams) agrupa pelo nome interno
        // (Comet, Torrentio…) quando o stream o trouxe.
        s.sourceAddon.ifBlank { fact(s).addon.ifBlank { s.addon } }.ifBlank { "Outras fontes" }
    fun playable(group: ReleaseGroup) =
        group.members.firstOrNull { !fact(it).dead && !fact(it).wrongTitle && (sourceFilter.isEmpty() || memberAddon(it) == sourceFilter) }
            ?: group.members.firstOrNull { !fact(it).dead && !fact(it).wrongTitle } ?: group.lead
    fun addonOf(group: ReleaseGroup) = memberAddon(playable(group))
    val best = remember(ranked, facts) {
        ranked.firstOrNull()?.fact?.url
            ?: facts.getOrNull(com.aotv.app.data.remote.bestIndex(facts))?.url
    }
    return SourceListData(
        groups = groups, streamCount = streams.size, wrongCount = derived.wrongCount,
        visible = derived.visible, counts = derived.counts, sources = derived.sources,
        filtered = derived.filtered, shown = derived.shown, sections = derived.sections, best = best,
        filter = filter, onFilterChange = { filter = it },
        showWrong = showWrong, onShowWrongChange = { showWrong = it },
        sourceFilter = sourceFilter, onSourceFilterChange = { sourceFilter = it },
        query = query, onQueryChange = { query = it },
        limit = limit, onMore = { limit += 24 },
        loading = loading,
        // Recarregar reseta o "Mostrar mais" (volta a 24) e MANTÉM busca, filtro
        // por addon, filtro de idioma e fixadas (nenhum deles é tocado aqui).
        onReload = onReloadSources?.let { src -> { limit = 24; src() } },
        fact = { s -> fact(s) }, playable = { g -> playable(g) }, addonOf = { g -> addonOf(g) },
        rankedByUrl = rankedByUrl,
        langFilter = langFilter, onLangFilterChange = { langFilter = it },
        diagnosis = diagnosis, lastPick = lastPick,
        devicePlayable = devicePlayable,
        debridTag = debridTag, debridNameTemplate = debridNameTemplate,
    )
}

/**
 * Listas derivadas da folha de fontes (Lote v1.47.2 item 2): calculadas fora da
 * Main por [deriveSourceLists] e entregues prontas para a composição.
 */
private class DerivedSourceLists(
    val groups: List<ReleaseGroup>,
    /** Fatos por URL (o mesmo mapa que alimentava o fact() na composição). */
    val byUrl: Map<String, com.aotv.app.data.remote.SourceFacts>,
    val wrongCount: Int,
    val visible: List<ReleaseGroup>,
    val counts: Map<String, Int>,
    /** Fontes presentes (nome, nº de grupos), na ordem das seções. */
    val sources: List<Pair<String, Int>>,
    val filtered: List<ReleaseGroup>,
    val shown: List<ReleaseGroup>,
    val sections: List<Map.Entry<String, List<ReleaseGroup>>>,
)

/** Primeira composição, antes do produceState terminar: folha abre vazia. */
private val EMPTY_DERIVED_SOURCE_LISTS = DerivedSourceLists(
    groups = emptyList(), byUrl = emptyMap(), wrongCount = 0, visible = emptyList(),
    counts = emptyMap(), sources = emptyList(), filtered = emptyList(),
    shown = emptyList(), sections = emptyList(),
)

/**
 * Deriva todas as listas da folha de fontes (Lote v1.47.2 item 2). Função pura,
 * sem estado do Compose: roda no Dispatchers.Default dentro do produceState de
 * [rememberSourceListData] — antes, cada resposta de addon/probe re-derivava
 * tudo na Main e a folha travava com muitas fontes (161 no teste).
 */
private fun deriveSourceLists(
    streams: List<com.aotv.app.data.remote.StremioStream>,
    facts: List<com.aotv.app.data.remote.SourceFacts>,
    filter: String,
    showWrong: Boolean,
    sourceFilter: String,
    query: String,
    langFilter: String,
    /** Ordem das fixadas (Fase C): índice na lista de fixadas. */
    pinIndex: Map<String, Int>,
    /** Ordem congelada por ranking (Lote 17 item 8): índice por URL. */
    frozenIndex: Map<String, Int>,
    /** Limite do "Mostrar mais". */
    limit: Int,
): DerivedSourceLists {
    val byUrl = facts.associateBy { it.url }
    fun fact(s: com.aotv.app.data.remote.StremioStream) = byUrl[s.url]
        ?: com.aotv.app.data.remote.SourceFacts(s.url, s.addon, s.releaseText.ifBlank { s.label }, s.qualityRank)
    fun memberAddon(s: com.aotv.app.data.remote.StremioStream) =
        // Frente 4 (item 4.3d): agregador (AIOStreams) agrupa pelo nome interno
        // (Comet, Torrentio…) quando o stream o trouxe.
        s.sourceAddon.ifBlank { fact(s).addon.ifBlank { s.addon } }.ifBlank { "Outras fontes" }
    fun playable(group: ReleaseGroup) =
        group.members.firstOrNull { !fact(it).dead && !fact(it).wrongTitle && (sourceFilter.isEmpty() || memberAddon(it) == sourceFilter) }
            ?: group.members.firstOrNull { !fact(it).dead && !fact(it).wrongTitle } ?: group.lead
    fun addonOf(group: ReleaseGroup) = memberAddon(playable(group))

    val groups = groupReleases(streams)
    val wrongCount = groups.count { g -> g.members.all { fact(it).wrongTitle } }
    val visible = groups.filter { g -> showWrong || g.members.any { !fact(it).wrongTitle } }
    val counts = SRC_FILTERS.associate { (k, _, fn) -> k to visible.count { g -> g.members.any { fn(fact(it)) } } }
    val predicate = SRC_FILTERS.firstOrNull { it.first == filter }?.third ?: { true }
    // Filtro de idioma (Lote 17 item 5): vale por grupo — basta UM membro no
    // idioma. "Original" = sem marca de dublado nem legendado no rótulo.
    val langPredicate: (com.aotv.app.data.remote.SourceFacts) -> Boolean = when (langFilter) {
        "dub" -> { f -> f.lang == "dub" }
        "leg" -> { f -> f.lang == "leg" }
        "original" -> { f -> f.lang.isEmpty() }
        else -> { _ -> true }
    }
    val langFiltered = visible.filter { g -> g.members.any { predicate(fact(it)) && langPredicate(fact(it)) } }
    // Fontes presentes (dentro do filtro de idioma), ordenadas pelo melhor stream.
    // Fixadas primeiro, na ordem escolhida; o resto segue por rank como antes.
    val sources = langFiltered.groupBy(::addonOf).entries
        .sortedWith(compareBy({ pinIndex[it.key] ?: Int.MAX_VALUE }, { -it.value.maxOf { g -> fact(playable(g)).rank } }))
        .map { it.key to it.value.size }
    val bySource = if (sourceFilter.isEmpty()) langFiltered
    else langFiltered.filter { addonOf(it) == sourceFilter }
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.map(::normBusca)
    val byQuery = if (words.isEmpty()) bySource else bySource.filter { groupMatchesQuery(it, words, ::fact) }
    // Ordem congelada por ranking (Lote 17 item 8): o que chegou primeiro
    // fica primeiro; fixadas primeiro, na ordem escolhida. Ordenação
    // estável: o resto mantém a ordem congelada, e as fixadas sobrevivem
    // ao corte do "Mostrar mais".
    val filtered = byQuery.sortedWith(
        compareBy({ pinIndex[addonOf(it)] ?: Int.MAX_VALUE },
            { playable(it).url.let { u -> frozenIndex[u] ?: Int.MAX_VALUE } }),
    )
    // O limite ("Mostrar mais") corta antes de agrupar, então ele
    // continua valendo no total.
    val shown = filtered.take(limit)
    val sections = shown.groupBy(::addonOf).entries.sortedWith(
        compareBy({ pinIndex[it.key] ?: Int.MAX_VALUE },
            { it.value.minOf { g -> frozenIndex[playable(g).url] ?: Int.MAX_VALUE } }),
    )
    return DerivedSourceLists(
        groups = groups, byUrl = byUrl, wrongCount = wrongCount, visible = visible,
        counts = counts, sources = sources, filtered = filtered, shown = shown, sections = sections,
    )
}

/** Cabeçalho de uma seção por fonte ("VêTela Brasil · 5 versões"). */
@Composable
private fun SourceSectionHeader(
    addon: String,
    count: Int,
    /** A seção está fixada (pin preenchido). */
    pinned: Boolean = false,
    /** null = sem botão de pin (grupo "Addons Kodi"). Na TV o botão não aparece. */
    onTogglePin: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(addon, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, fontFamily = SoraFontFamily)
        Text("$count ${if (count == 1) "versão" else "versões"}", color = TextTertiary, fontSize = 12.5.sp, fontFamily = ManropeFontFamily)
        // Pin (Fase C): só no celular — na TV mantém o comportamento atual, sem o botão.
        if (onTogglePin != null && !com.aotv.app.ui.common.LocalIsTv.current) {
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp)) {
                Icon(
                    if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    if (pinned) "Desfixar fonte" else "Fixar fonte",
                    tint = if (pinned) Accent else TextTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Uma fileira de cards (1 ou 2 por linha, conforme cols). */
@Composable
private fun SourceCardRow(
    row: List<ReleaseGroup>,
    data: SourceListData,
    mediaTitle: String,
    onPlay: (com.aotv.app.data.remote.StremioStream) -> Unit,
    onDownload: (com.aotv.app.data.remote.StremioStream) -> (() -> Unit)?,
    cols: Int,
    debridTag: String,
    cardPrefs: StreamCardPrefs = StreamCardPrefs(),
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        row.forEach { group ->
            val source = data.playable(group)
            val f = data.fact(source)
            // parseSourceLabel + ~10 regexes por linha: memorizado por URL
            // (antes rodava em toda linha visível, a cada recomposição).
            var info = remember(source.url, mediaTitle, f.probe?.height, source.sourceAddon) {
                // Frente 4 (item 4.3d): com nome interno (AIOStreams → Comet), ele é a
                // linha principal do cartão; sem ele, o nome do addon externo, como antes.
                releaseInfo(source, mediaTitle, group.members.map { it.sourceAddon.ifBlank { it.addon } }.distinct())
            }
            if (source.qualityRank == 0 && (f.probe?.height ?: 0) > 0) info = info.copy(quality = com.aotv.app.data.remote.heightLabel(f.probe!!.height))
            // CinemaOS 14 (lote v1.54.0) — modelo do nome da fonte debrid: com a
            // pref global preenchida, a FONTE DE TORRENT (exatamente a que o
            // debrid resolve) mostra o nome montado pelo modelo em vez do título
            // do addon. Os dados são SÓ os que a folha já extraiu do rótulo
            // (releaseInfo) + a sigla do debrid em uso — o engine nunca inventa
            // campo, e o modelo em branco não muda nada (comportamento atual).
            // O nome do addon continua na pill de provedores do cartão — e o
            // LOGO do cartão olha o addon ORIGINAL (guardado antes da troca;
            // logoForAddon é lookup por nome e o nome renderizado não casa).
            val addonName = info.addon
            if (data.debridNameTemplate.isNotBlank() && com.aotv.app.data.torrent.TorrentMagnet.isMagnet(source.url)) {
                val out = com.aotv.app.data.debrid.DebridNameTemplate.render(
                    data.debridNameTemplate,
                    com.aotv.app.data.debrid.DebridNameTemplate.Dados(
                        servico = data.debridTag,
                        qualidade = info.quality,
                        codec = info.tags.firstOrNull { it in setOf("HEVC", "AV1", "H.264") }.orEmpty(),
                        audio = info.language,
                        tamanho = info.size,
                        seeds = info.seeds.takeIf { it > 0 }?.toString().orEmpty(),
                        origem = info.server,
                        addon = info.addon,
                        arquivo = info.fileName,
                    ),
                )
                if (out.isNotBlank()) info = info.copy(addon = out)
            }
            val ranked = data.rankedByUrl[source.url]
            val isLastPick = data.lastPick != null &&
                data.lastPick.addon.equals(source.addon, ignoreCase = true) &&
                (data.lastPick.qualityRank == 0 || data.lastPick.qualityRank == f.rank)
            val note = when {
                f.wrongTitle -> "Parece ser outro filme com nome parecido"
                f.dead -> "Não respondeu no teste agora"
                // A4 (v1.54.0): com o filtro "só o que toca" DESLIGADO, a fonte
                // que falha no teste granular (perfil 4K/10-bit do decoder)
                // volta à lista marcada — o usuário vê por que ela não vale.
                !data.devicePlayable(f.label) -> "Não toca neste aparelho"
                isLastPick -> "Última fonte neste título"
                else -> null
            }
            // Frente 4 (item 4.3b, v1.52.0): o tipo da fonte virou PILL COM
            // ÍCONE (Debrid ⚡ / P2P / Direto / Usenet) no lugar do selo de
            // texto ("DEBRID"/"P2P"). Mesma informação, visual novo.
            // NOVO 1 (lote v1.53.0): rótulos mais específicos — debrid em cache
            // vs genérico, Usenet com o NNTP explícito e o protocolo real do
            // link (HTTPS/HTTP) no lugar do "Direto". O fact() só sabe o cache
            // do MAGNET (o debrid consulta por hash); o link direto ganha o
            // protocolo que ele de fato usa.
            val sourceType = when {
                f.debrid >= 2 -> "Debrid · em cache"
                f.p2p -> "P2P"
                source.url.startsWith("nntp://", true) || source.url.startsWith("nzb://", true) || source.url.startsWith("usenet://", true) -> "Usenet · NNTP"
                source.url.startsWith("https://", true) -> "HTTPS"
                source.url.startsWith("http://", true) -> "HTTP"
                else -> ""
            }
            val (tag, color) = when {
                f.wrongTitle -> "OUTRO" to LiveRed
                else -> "" to TextTertiary
            }
            Box(Modifier.weight(1f)) {
                androidx.compose.runtime.key(source.url) {
                    SourceCard(info, tag, color, onClick = { onPlay(source) }, onDownload = onDownload(source), note = note,
                        suggested = group.members.any { it.url == data.best },
                        logoUrl = if (cardPrefs.showLogo) cardPrefs.logoOf(addonName) else "",
                        cardPrefs = cardPrefs,
                        // Frente 4 (item 4.3a/b/c, v1.52.0): tipo com ícone e o
                        // modo de exibição da pref source_visual_v1 (o [debridTag]
                        // do chamador ficou sem uso — o pill cobre o mesmo dado).
                        sourceType = sourceType,
                        visualMode = cardPrefs.visualMode,
                        rawText = source.releaseText.ifBlank { source.label },
                        scoreText = ranked?.let { "#${it.rank} · ${it.score}" },
                        scoreReason = ranked?.reason)
                }
            }
        }
        repeat(cols.coerceAtLeast(1) - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** Fileiras de filtros: busca por texto (Fase C), por fonte (novo) e por idioma (existente). */
@Composable
private fun SourceListFilters(
    data: SourceListData,
    showSearch: Boolean = false,
    /**
     * Folha compacta (remodel v1.44.0): uma só fileira rolável com todos os
     * filtros — provedores com contagem, idioma e qualidade — na ordem da
     * referência (Nuvio). Mesmos estados, só o layout muda; a lista inline
     * do filme mantém as três fileiras de antes.
     */
    combinedChips: Boolean = false,
) {
    // Contagem por idioma (p/ a fileira de idioma e p/ a fileira combinada).
    // Hoisted p/ o topo: remember dentro de `if` condicional é inválido no Compose.
    val langCounts = remember(data.visible, data.fact) {
        mapOf(
            "" to data.visible.size,
            "dub" to data.visible.count { g -> g.members.any { data.fact(it).lang == "dub" } },
            "leg" to data.visible.count { g -> g.members.any { data.fact(it).lang == "leg" } },
            "original" to data.visible.count { g -> g.members.any { data.fact(it).lang.isEmpty() } },
        )
    }
    // Busca por texto livre (Fase C) + botão Recarregar (v1.8.1), lado a lado e
    // visíveis sem rolar, acima dos chips. O Recarregar é um GlassCircleButton
    // (foco D-pad na TV; gira e trava enquanto carrega) e não mexe em busca,
    // filtros nem fixadas — só re-busca as fontes e reseta o "Mostrar mais".
    if (showSearch || data.onReload != null) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSearch) {
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                com.aotv.app.ui.common.TvTextFieldGate(Modifier.weight(1f)) { gate ->
                    OutlinedTextField(
                        value = data.query,
                        onValueChange = data.onQueryChange,
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = TextTertiary) },
                        trailingIcon = {
                            if (data.query.isNotEmpty()) IconButton(onClick = { data.onQueryChange("") }) {
                                Icon(Icons.Default.Clear, "Limpar busca", tint = TextTertiary)
                            }
                        },
                        placeholder = { Text("Buscar nas fontes…", color = TextTertiary, fontSize = 15.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TextPrimary, fontSize = 15.sp),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Accent, unfocusedBorderColor = Color.Transparent, cursorColor = Accent,
                            focusedContainerColor = Surface2, unfocusedContainerColor = Surface2,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        modifier = gate,
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            data.onReload?.let { reload ->
                GlassCircleButton(
                    icon = Icons.Default.Refresh,
                    onClick = reload,
                    size = 38.dp,
                    iconTint = TextSecondary,
                    contentDescription = "Recarregar fontes",
                    busy = data.loading,
                )
            }
        }
    }
    // Fileira combinada (remodel v1.44.0, folha de fontes): provedores com
    // contagem, idioma e qualidade numa só rolagem horizontal, na ordem da
    // referência — "Todas / provedor N / Dublado / Legendado / Original /
    // 1080p". Tocar num chip ativo DESLIGA o filtro (não há "Todas" p/
    // qualidade aqui — o chip ativo é o próprio reset). Ranking, failover e
    // ordem das fontes não mudam: só o layout dos chips.
    if (combinedChips) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (data.sources.size > 1) {
                SeasonChip("Todas ${data.sources.sumOf { it.second }}", data.sourceFilter.isEmpty()) { data.onSourceFilterChange("") }
                data.sources.forEach { (name, n) ->
                    SeasonChip("$name $n", data.sourceFilter == name) { data.onSourceFilterChange(if (data.sourceFilter == name) "" else name) }
                }
            }
            if (data.groups.isNotEmpty()) {
                listOf("" to "Todos", "dub" to "Dublado", "leg" to "Legendado", "original" to "Original").forEach { (key, name) ->
                    val n = langCounts[key] ?: 0
                    if (key.isEmpty() || n > 0) SeasonChip("$name $n", data.langFilter == key) { data.onLangFilterChange(if (data.langFilter == key) "" else key) }
                }
            }
            // Qualidade com contagem (4K / 1080p / HDR / Instantâneo). "Todas",
            // "Dublado" e "Legendado" do SRC_FILTERS já estão nas fileiras acima.
            SRC_FILTERS.forEach { (key, name, _) ->
                if (key in setOf("4k", "1080", "hdr", "instant")) {
                    val n = data.counts[key] ?: 0
                    if (n > 0) SeasonChip("$name $n", data.filter == key) { data.onFilterChange(if (data.filter == key) "all" else key) }
                }
            }
            if (data.wrongCount > 0) SeasonChip(if (data.showWrong) "Ocultar outro filme (${data.wrongCount})" else "Mostrar todas (${data.wrongCount} de outro filme)", data.showWrong) { data.onShowWrongChange(!data.showWrong) }
        }
        return
    }
    // Por fonte: um chip por addon/provider presente, com contagem. Só aparece
    // quando há mais de 1 fonte — com uma só, a seção já diz tudo.
    if (data.sources.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SeasonChip("Todas ${data.sources.sumOf { it.second }}", data.sourceFilter.isEmpty()) { data.onSourceFilterChange("") }
        data.sources.forEach { (name, n) ->
            SeasonChip("$name $n", data.sourceFilter == name) { data.onSourceFilterChange(name) }
        }
    }
    // Por idioma (Lote 17 item 5): sempre visível quando há fontes — é o
    // filtro que o Davi mais usa (dublado/legendado), não só quando há 5 grupos.
    if (data.groups.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("" to "Todos", "dub" to "Dublado", "leg" to "Legendado", "original" to "Original").forEach { (key, name) ->
            val n = langCounts[key] ?: 0
            if (key.isEmpty() || n > 0) SeasonChip("$name $n", data.langFilter == key) { data.onLangFilterChange(key) }
        }
    }
    if (data.groups.size > 4 || data.wrongCount > 0) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (data.groups.size > 4) SRC_FILTERS.forEach { (key, name, _) ->
            val n = data.counts[key] ?: 0
            if (key == "all" || n > 0) SeasonChip("$name $n", data.filter == key) { data.onFilterChange(key) }
        }
        if (data.wrongCount > 0) SeasonChip(if (data.showWrong) "Ocultar outro filme (${data.wrongCount})" else "Mostrar todas (${data.wrongCount} de outro filme)", data.showWrong) { data.onShowWrongChange(!data.showWrong) }
    }
}

/**
 * Cartões das fontes (filme e episódio). Chips de filtro com contagem só do que está visível,
 * fonte de outro filme escondida atrás do chip "Mostrar todas", resolução real quando o nome
 * não diz e aviso de fonte que não respondeu no teste.
 */
@Composable
internal fun SourceList(
    streams: List<com.aotv.app.data.remote.StremioStream>,
    facts: List<com.aotv.app.data.remote.SourceFacts>,
    mediaTitle: String,
    onPlay: (com.aotv.app.data.remote.StremioStream) -> Unit,
    onDownload: (com.aotv.app.data.remote.StremioStream) -> (() -> Unit)?,
    cols: Int = if (com.aotv.app.ui.common.isWideLayout()) 2 else 1,
    debridTag: String = "",
    television: Boolean = false,
    // v1.4, Fase 4 — grupo "Addons Kodi" (addons de vídeo habilitados;
    // tocar abre o navegador do addon).
    kodiAddons: List<com.aotv.app.data.kodi.KodiAddonStore.KodiAddon> = emptyList(),
    onOpenKodiAddon: (String) -> Unit = {},
    // Fase C — prefs da lista (busca, emblemas, logo, fixadas).
    streamPrefs: StreamPrefsViewModel = hiltViewModel(),
    // v1.8.1 — botão Recarregar: re-busca as fontes (ViewModel). null = sem botão.
    onReloadSources: (() -> Unit)? = null,
    /** true enquanto as fontes ainda estão chegando (botão Recarregar ocupado). */
    loading: Boolean = false,
    /** Ranking com score explicado (Lote 17): o mesmo da folha do player. */
    ranked: List<com.aotv.app.data.remote.RankedSource> = emptyList(),
    /** Diagnóstico honesto quando não há fonte (Lote 17 item 7). */
    diagnosis: String = "",
    /** Última fonte à mão neste título (Lote 17 item 6). */
    lastPick: com.aotv.app.data.local.LastSourcePick? = null,
    /** A4 (v1.54.0): selo "Não toca neste aparelho" no cartão da fonte. */
    devicePlayable: (String) -> Boolean = { true },
) {
    if (television) {
        com.aotv.app.ui.tv.TvScaled { SourceList(streams, facts, mediaTitle, onPlay, onDownload, cols, debridTag, television = false, kodiAddons = kodiAddons, onOpenKodiAddon = onOpenKodiAddon, streamPrefs = streamPrefs, onReloadSources = onReloadSources, loading = loading, ranked = ranked, diagnosis = diagnosis, lastPick = lastPick, devicePlayable = devicePlayable) }
        return
    }
    val searchOn by streamPrefs.search.collectAsStateWithLifecycle()
    val pinned by streamPrefs.pinned.collectAsStateWithLifecycle()
    val cardPrefs = rememberStreamCardPrefs(streamPrefs)
    val data = rememberSourceListData(streams, facts, pinned, loading = loading, onReloadSources = onReloadSources, ranked = ranked, diagnosis = diagnosis, lastPick = lastPick, devicePlayable = devicePlayable)
    // Sem fonte nenhuma e sem busca em curso: diagnóstico honesto + Tentar
    // novamente + QR com o diagnóstico (Lote 17 item 7). Antes, a tela ficava
    // vazia em silêncio — sem dizer por que nem o que fazer.
    if (streams.isEmpty() && !loading) {
        SourceEmptyState(diagnosis = diagnosis.ifBlank { "Nenhuma fonte encontrada para este título." }, onRetry = onReloadSources)
        return
    }
    if (data.groups.isNotEmpty()) Text("${data.groups.size} versões em ${data.streamCount} fontes", color = TextTertiary, fontSize = 13.sp)
    SourceListFilters(data, showSearch = searchOn)
    data.sections.forEach { (addon, gs) ->
        SourceSectionHeader(addon, gs.size, pinned = addon in pinned,
            onTogglePin = { streamPrefs.togglePin(addon) })
        gs.chunked(cols.coerceAtLeast(1)).forEach { row ->
            SourceCardRow(row, data, mediaTitle, onPlay, onDownload, cols, debridTag, cardPrefs)
        }
    }
    // v1.4, Fase 4 — grupo "Addons Kodi": os addons de vídeo habilitados
    // entram como fontes navegáveis (o Kodi não busca por título aqui —
    // tocar abre o catálogo do addon).
    if (kodiAddons.isNotEmpty()) {
        SourceSectionHeader("Addons Kodi", kodiAddons.size)
        kodiAddons.forEach { addon ->
            SourceRow(
                label = com.aotv.app.data.kodi.KodiPluginRunner.cleanKodiText(
                    addon.name.ifBlank { addon.id },
                ),
                quality = "v${addon.version.ifBlank { "?" }}",
                tag = "KODI",
                tagColor = Accent,
                onClick = { onOpenKodiAddon(addon.id) },
            )
        }
    }
    if (data.filtered.size > data.limit) com.aotv.app.ui.common.AotvButton("Mostrar mais (${data.filtered.size - data.limit})", { data.onMore() })
    if (data.filtered.isEmpty() && streams.isNotEmpty()) Text(
        if (data.query.isNotBlank()) "Nenhuma fonte bate com essa busca."
        else if (data.wrongCount > 0 && !data.showWrong) "As fontes encontradas parecem ser de outro filme. Use Mostrar todas para conferir."
        else "Nenhuma versão neste filtro.", color = TextSecondary, fontSize = 13.sp,
    )
}

// ── Meta dot separator ──────────────────────────────────────────────────────
@Composable
private fun MetaDot(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(3.dp)
            .clip(CircleShape)
            .background(TextTertiary),
    )
}

// ── Season chip (pill, padrão FilterChipPill) ────────────────────────────────
@Composable
private fun SeasonChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    com.aotv.app.ui.common.FilterChipPill(label, selected, onClick)
}

// ── Source row card ─────────────────────────────────────────────────────────
@Composable
private fun SourceRow(
    label: String,
    quality: String,
    tag: String,
    tagColor: Color,
    onClick: () -> Unit,
    onDownload: (() -> Unit)? = null,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    // Foco D-pad (TV): borda branca + fundo Accent + elevação para mostrar a fonte selecionada.
    val borderColor = if (focused) Color.White else if (pressed) Accent else Border

    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(src)
            .shadow(if (focused) 16.dp else if (pressed) 10.dp else 0.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(if (focused) AccentSoft else BackgroundCard)
            .border(if (focused) 2.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        // Left icon box
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tagColor.copy(.14f))
                .border(1.dp, tagColor.copy(.35f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.PlayArrow,
                null,
                tint = tagColor,
                modifier = Modifier.size(18.dp),
            )
        }
        // Labels
        Column(Modifier.weight(1f)) {
            Text(
                label,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                color = TextPrimary,
                fontFamily = ManropeFontFamily,
            )
            Text(
                quality,
                fontSize = 11.5.sp,
                color = TextTertiary,
                fontFamily = ManropeFontFamily,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        // Tag pill
        Text(
            tag,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(tagColor.copy(.18f))
                .border(1.dp, tagColor.copy(.35f), RoundedCornerShape(6.dp))
                .padding(horizontal = 9.dp, vertical = 4.dp),
            color = tagColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = ManropeFontFamily,
            letterSpacing = 0.5.sp,
        )
        // Botão de download (só fontes .mp4 baixáveis)
        if (onDownload != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Accent.copy(0.18f))
                    .clickable { onDownload() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Download, "Baixar", tint = Accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// Mostra qualidade/áudio da fonte Stremio ANTES de tocar (resolução + addon + dub/leg).
private fun stremioQuality(s: com.aotv.app.data.remote.StremioStream): String {
    val res = when {
        s.qualityRank >= 2160 -> "4K"
        s.qualityRank >= 1080 -> "1080p"
        s.qualityRank >= 720 -> "720p"
        s.qualityRank >= 480 -> "480p"
        else -> "HD"
    }
    val audio = when {
        s.label.contains("legenda", true) || Regex("\\bleg\\b", RegexOption.IGNORE_CASE).containsMatchIn(s.label) -> "Legendado"
        s.label.contains("dubl", true) || s.label.contains("portugu", true) || s.label.contains("nacional", true) ||
            Regex("\\bdub\\b", RegexOption.IGNORE_CASE).containsMatchIn(s.label) -> "Dublado"
        else -> ""
    }
    return listOf(res, audio).filter { it.isNotBlank() }.joinToString(" · ")
        .ifBlank { if (com.aotv.app.data.torrent.TorrentMagnet.isMagnet(s.url)) "P2P" else "HTTP" }
}

// ── Cartão de ator (elenco) ───────────────────────────────────────────────────
@Composable
private fun CastCard(member: com.aotv.app.domain.model.CastMember, onClick: () -> Unit = {}) {
    Column(
        Modifier.width(100.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Ver filmes de ${member.name}", onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(92.dp).clip(CircleShape).background(Surface2),
            contentAlignment = Alignment.Center,
        ) {
            if (member.photoUrl.isNotBlank()) {
                AsyncImage(
                    model = member.photoUrl,
                    contentDescription = member.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
            } else {
                Icon(Icons.Default.Person, null, tint = TextTertiary, modifier = Modifier.size(36.dp))
            }
        }
        Text(
            member.name,
            color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        if (member.character.isNotBlank()) {
            Text(
                member.character,
                color = TextTertiary, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            )
        }
    }
}

// ── Empty state for unavailable sources ───────────────────────────────────────
/**
 * Sem fonte: o motivo real + o que fazer (Lote 17 item 7). O QR carrega o
 * mesmo diagnóstico em texto — a pessoa mostra a tela p/ pedir ajuda sem
 * precisar digitar o erro. O botão "Tentar novamente" re-busca as fontes.
 */
@Composable
private fun SourceEmptyState(
    diagnosis: String = "Nenhuma fonte encontrada para este título.",
    onRetry: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(BackgroundCard)
            .border(1.dp, Border, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(BackgroundCard2)
                    .border(1.dp, Border, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    null,
                    tint = TextTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "Indisponível no momento",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = TextPrimary,
                    fontFamily = SoraFontFamily,
                )
                Text(
                    diagnosis,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    fontFamily = ManropeFontFamily,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onRetry != null) com.aotv.app.ui.common.AotvButton("Tentar novamente", onClick = onRetry)
            // QR com o diagnóstico (texto, não link — não há página de ajuda
            // p/ apontar; o QR serve p/ mostrar o erro a outra pessoa).
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                com.aotv.app.ui.settings.QrCode(
                    "AOTV — sem fontes: $diagnosis",
                    Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color.White).padding(6.dp),
                    "Código QR com o diagnóstico",
                )
                Text("QR com o diagnóstico", color = TextTertiary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

// ── Episode row card ────────────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeRowCard(
    episode: EpisodeItem,
    watched: Boolean,
    watching: Boolean = false,
    style: EpisodeCardStyle = EpisodeCardStyle.HORIZONTAL,
    // (Lote 2 item 5) notas desligadas: a "★ nota" some da meta do card
    // (nos dois estilos). A nota da série no hero NÃO é afetada — só a do episódio.
    showRating: Boolean = true,
    // (Lote 11, v1.21.0) blur anti-spoiler: com a pref ligada, o episódio
    // não assistido (e não em andamento) esconde arte, título e sinopse.
    spoilerBlur: Boolean = false,
    // (Lote 8) esconder título/episódio até ir ao ar: vale aqui também.
    hideUnairedSpoilers: Boolean = false,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onSelect: () -> Unit,
    // (Lote 14, v1.24.0) segurar o card abre o painel de opções do episódio.
    onLongClick: (() -> Unit)? = null,
) {
    val rowSrc = remember { MutableInteractionSource() }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val stacked = config.screenHeightDp >= 480 && (config.screenWidthDp < 360 || config.screenWidthDp < 600 && fontScale > 1.3f)
    val watchingColor = Color(0xFFF5A623) // âmbar = "vendo"
    // Visto -> leve dim; vendo -> destaque âmbar sem dim.
    val cardAlpha = if (watched) 0.62f else 1f
    val cardBorder = when {
        watched -> Accent.copy(alpha = 0.35f)
        watching -> watchingColor.copy(alpha = 0.55f)
        else -> Border
    }
    // ── Anti-spoiler (Lote 11, v1.21.0) ─────────────────────────────────
    // "Não assistido = sem spoiler visível": com o blur ligado, o episódio
    // não visto (e não em andamento) perde arte, título e sinopse — só o
    // número ("Episódio 5") e a meta (data/duração) continuam. Episódio
    // visto ou em andamento nunca é escondido. A pref do calendário (Lote 8)
    // soma a mesma regra p/ episódios que ainda não foram ao ar: sem data
    // no TMDB, não há como saber — aí não esconde por esse motivo.
    // O efeito é o blur do Lote 3/4 (RenderEffect no Android 12+); abaixo
    // dele o efeito é null e o véu escuro cobre a arte no lugar do blur.
    val spoilerBlurEffect = rememberPanelBlurEffect(radius = 20f)
    val airMs = episode.airDate.takeIf { it.isNotBlank() }?.let { airDateMs(it) }
    val unairedHidden = hideUnairedSpoilers && airMs != null && airMs >= todayMs()
    val hideSpoiler = (spoilerBlur && !watched && !watching) || unairedHidden
    // Título sem spoiler: só o número. Com spoiler visível, o de sempre.
    val displayTitle = if (hideSpoiler) "Episódio ${episode.episodeNumber}" else "${episode.episodeNumber}. ${episode.name}"
    // Meta do episódio: data de lançamento · duração · nota (minimalista).
    // A nota só entra quando as notas estão ligadas (item 5) — e só quando
    // existe (rating 0 = sem votos no TMDB, não "nota zero"). Com a nota
    // resolvida (Lote 24 item 12), a origem acompanha: "★ 8,4 · Trakt" ou
    // "★ 8,4 · média de 3 fontes"; sem origem, é só o TMDB ("★ 8,4").
    val epMeta = remember(episode.airDate, episode.runtimeMin, episode.rating, episode.ratingSource, showRating) {
        buildList {
            fmtIsoDateMobile(episode.airDate).takeIf { it.isNotBlank() }?.let { add(it) }
            if (episode.runtimeMin > 0) add("${episode.runtimeMin} min")
            if (showRating && episode.rating > 0) {
                val source = episode.ratingSource?.let { " · $it" }.orEmpty()
                add("★ %.1f$source".format(episode.rating))
            }
        }
    }
    // Empilhado com foco em texto (Fase B): sem arte, título + sinopse + duração.
    if (style == EpisodeCardStyle.STACKED) {
        Column(
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(BackgroundCard)
                .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
                // (A) tocar o card abre o painel de fontes/servidores do episódio
                .combinedClickable(interactionSource = rowSrc, indication = androidx.compose.foundation.LocalIndication.current, onClick = onSelect, onLongClick = onLongClick)
                .padding(12.dp)
                .alpha(cardAlpha),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    displayTitle,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    color = TextPrimary,
                    maxLines = 2,
                    lineHeight = 19.sp,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = SoraFontFamily,
                    modifier = Modifier.weight(1f),
                )
                // Badge: VISTO (≥90%) ou VENDO (em andamento)
                if (watched || watching) {
                    val badgeColor = if (watched) Accent else watchingColor
                    Text(
                        if (watched) "VISTO" else "VENDO",
                        color = badgeColor,
                        fontSize = 8.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = ManropeFontFamily,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (epMeta.isNotEmpty()) {
                Text(
                    epMeta.joinToString("  ·  "),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = ManropeFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (episode.overview.isNotBlank() && !hideSpoiler) {
                Text(
                    episode.overview,
                    fontSize = 12.sp,
                    color = TextTertiary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = ManropeFontFamily,
                    lineHeight = 17.sp,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        watched -> "Visto"
                        watching -> "Continuando"
                        else -> "Episódio ${episode.episodeNumber}"
                    },
                    fontSize = 11.sp,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = ManropeFontFamily,
                )
                SmallPlayBtn("PLAY", Accent, onPlay)
            }
        }
        return
    }
    // Round 2 (v1.48.0), estilo Nuvio: card GRANDE e de ALTURA IGUAL — a arte
    // 16:9 ocupa o card inteiro e a informação fica DENTRO dela (scrim em
    //baixo). A descrição corta com reticências: nunca estica o card.
    Box(
        modifier
            .then(if (stacked) Modifier.fillMaxWidth().aspectRatio(16f / 9f) else Modifier.height(191.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(BackgroundCard)
            .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
            // (A) tocar o card abre o painel de fontes/servidores do episódio
            .combinedClickable(interactionSource = rowSrc, indication = androidx.compose.foundation.LocalIndication.current, onClick = onSelect, onLongClick = onLongClick)
            .alpha(cardAlpha),
    ) {
        // Arte em tela cheia (anti-spoiler do Lote 11 mantido: não visto =
        // blur; abaixo do Android 12, véu escuro).
        if (episode.stillUrl.isNotBlank()) {
            AsyncImage(
                model = episode.stillUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blurBehind(hideSpoiler, spoilerBlurEffect),
            )
        }
        if (hideSpoiler && spoilerBlurEffect == null) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)))
        }
        // Scrim de legibilidade: escurece embaixo, onde a informação entra.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.10f),
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.88f),
                    ),
                ),
        )
        // Play no centro: o círculo dá play; o card abre as fontes.
        Box(
            Modifier
                .align(Alignment.Center)
                .size(40.dp)
                .clip(CircleShape)
                .background(when {
                    watched -> Accent.copy(alpha = 0.92f)
                    watching -> watchingColor.copy(alpha = 0.92f)
                    else -> GlassBg
                })
                .border(1.dp, when {
                    watched -> Accent
                    watching -> watchingColor
                    else -> BorderSubtle
                }, CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPlay,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (watched) Icons.Default.Check else Icons.Default.PlayArrow,
                null,
                tint = if (watched || watching) Color.White else TextPrimary,
                modifier = Modifier.size(17.dp),
            )
        }
        // Nº do episódio no canto superior-esquerdo; VISTO/VENDO no direito.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                "EP ${episode.episodeNumber}",
                color = Color.White,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ManropeFontFamily,
                letterSpacing = 0.5.sp,
            )
        }
        if (watched || watching) {
            val badgeColor = if (watched) Accent else watchingColor
            Text(
                if (watched) "VISTO" else "VENDO",
                color = badgeColor,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ManropeFontFamily,
                letterSpacing = 0.5.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        // Informação DENTRO da arte (canto inferior): título · meta · parte da
        // sinopse — cada linha corta com reticências, o card nunca estica.
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                displayTitle,
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = SoraFontFamily,
            )
            if (epMeta.isNotEmpty()) {
                Text(
                    epMeta.joinToString("  ·  "),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = Color.White.copy(alpha = 0.78f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = ManropeFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (episode.overview.isNotBlank() && !hideSpoiler) {
                Text(
                    episode.overview,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = ManropeFontFamily,
                )
            }
        }
    }
}

// ── Small play button (tag pill clicável) ─────────────────────────────────────
@Composable
private fun SmallPlayBtn(label: String, accentColor: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val src = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier.heightIn(min = 48.dp)
            .pressScale(src)
            .clip(RoundedCornerShape(7.dp))
            .background(if (focused) accentColor else accentColor.copy(alpha = 0.16f))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else accentColor.copy(alpha = 0.40f), RoundedCornerShape(7.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val fg = if (focused) OnAccent else accentColor
        Icon(
            Icons.Default.PlayArrow,
            null,
            tint = fg,
            modifier = Modifier.size(11.dp),
        )
        Text(
            label,
            color = fg,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = ManropeFontFamily,
            letterSpacing = 0.4.sp,
        )
    }
}

// ── Ação em ícone com rótulo (Fase B) ─────────────────────────────────────────
@Composable
private fun DetailActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = TextPrimary,
    busy: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    Column(
        Modifier
            .pressScale(src)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Surface2)
                .border(1.dp, Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Accent)
            else Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        }
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary, fontFamily = ManropeFontFamily)
    }
}

// ── (B) Botão "Minha Lista" / "Salvo" (glass circular com estado) ─────────────
@Composable
private fun SaveListButton(saved: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressScale(src)
            .size(52.dp)
            .clip(CircleShape)
            .background(if (saved) AccentSoft else Surface2)
            .border(1.dp, if (saved) Accent.copy(alpha = 0.6f) else Color.Transparent, CircleShape)
            // Indicação do tema. Na TV vira o anel de foco do controle.
            .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            contentDescription = if (saved) "Salvo na Minha Lista" else "Adicionar à Minha Lista",
            tint = if (saved) Accent else TextPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}

/**
 * Cartão de erro do detalhe: mensagem + "Tentar novamente". É o que impede a tela
 * de ficar preta para sempre quando o TMDB falha ou o load trava.
 */
@Composable
private fun ErrorRetryCard(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BackgroundCard2)
            .border(1.dp, LiveRed.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            message,
            color = TextPrimary,
            fontSize = 14.sp,
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp,
        )
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text("Tentar novamente", fontWeight = FontWeight.Bold, fontSize = 14.sp, fontFamily = ManropeFontFamily)
        }
    }
}

// ─── Lote 8 — Tela de detalhe (v1.18.0) ──────────────────────────────────────
// Nota agregada, avaliações do Trakt e frases/ficha. Regra comum: sem dado
// real a seção NÃO é chamada (o chamador só monta quando há score/erro/
// comentários/resumo/frases); erro real aparece como texto, nunca genérico.

/** Nota agregada 0–100 com uma barra por fonte (MDBList). */
@Composable
private fun AggregateRatingSection(
    score: Int?,
    sources: List<DetailSourceRating>,
    error: String?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.aotv.app.ui.common.Eyebrow("Nota agregada", Modifier.padding(bottom = 3.dp))
        if (score != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "$score",
                    color = TextPrimary,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = SoraFontFamily,
                )
                Text("de 100", color = TextTertiary, fontSize = 14.sp, fontFamily = ManropeFontFamily)
            }
            sources.forEach { src ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(src.source, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = ManropeFontFamily)
                        Text("${src.score100}", color = TextSecondary, fontSize = 13.sp, fontFamily = ManropeFontFamily)
                    }
                    Box(
                        Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)).background(Surface2),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(src.score100 / 100f).height(6.dp)
                                .clip(RoundedCornerShape(999.dp)).background(Accent),
                        )
                    }
                }
            }
            Text(
                "Média das fontes com nota (MDBList).",
                color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily,
            )
        }
        if (error != null) {
            Text("Não foi possível carregar as notas: $error", color = TextTertiary, fontSize = 13.sp, fontFamily = ManropeFontFamily)
        }
    }
}

/** Onde assistir (Lote 25, v1.35.0 — Frente D, item 10): provedores do TMDB no BR. */
@Composable
private fun WatchProvidersSection(
    result: com.aotv.app.data.remote.WatchProvidersResult,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.aotv.app.ui.common.SectionHeader("Onde assistir", eyebrow = "Streaming no Brasil")
        if (result.flatrate.isNotEmpty()) {
            WatchProviderRow(label = "Assinatura", entries = result.flatrate)
        }
        if (result.rent.isNotEmpty()) {
            WatchProviderRow(label = "Aluguel", entries = result.rent)
        }
        if (result.buy.isNotEmpty()) {
            WatchProviderRow(label = "Compra", entries = result.buy)
        }
        Text(
            "Disponibilidade pelo TMDB (JustWatch). O app não vende nem aluga — é só onde o título está.",
            color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily,
        )
    }
}

@Composable
private fun WatchProviderRow(label: String, entries: List<com.aotv.app.data.remote.WatchProviderEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = ManropeFontFamily)
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries, key = { entry -> entry.id }) { entry ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val logo = com.aotv.app.data.remote.watchProviderLogoUrl(entry.logoPath)
                    if (logo.isNotBlank()) {
                        AsyncImage(
                            model = logo,
                            contentDescription = entry.name,
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                        )
                    } else {
                        Box(
                            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Surface2),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(entry.name.take(2), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(entry.name, color = TextSecondary, fontSize = 11.sp, fontFamily = ManropeFontFamily)
                }
            }
        }
    }
}

/** "O que estão dizendo": comentários do Trakt, abas Série / Episódio. */
@Composable
private fun TraktReviewsSection(
    showReviews: List<com.aotv.app.data.remote.TraktComment>,
    episodeReviews: List<com.aotv.app.data.remote.TraktComment>,
    isSeries: Boolean,
    selectedEpisode: Pair<Int, Int>?,
    error: String?,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableStateOf("serie") }
    val episodeTab = isSeries
    val shown = if (tab == "episodio" && episodeTab) episodeReviews else showReviews
    Column(modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.aotv.app.ui.common.Eyebrow("O que estão dizendo", Modifier.padding(bottom = 3.dp))
        Text("Avaliações do Trakt", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
        if (episodeTab) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.aotv.app.ui.common.FilterChipPill("Série", tab == "serie", onClick = { tab = "serie" })
                com.aotv.app.ui.common.FilterChipPill("Episódio", tab == "episodio", onClick = { tab = "episodio" })
            }
        }
        if (loading && shown.isEmpty()) {
            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        }
        if (error != null) {
            Text("Não foi possível carregar as avaliações: $error", color = TextTertiary, fontSize = 13.sp, fontFamily = ManropeFontFamily)
        }
        if (!loading && error == null && shown.isEmpty()) {
            val emptyText = if (tab == "episodio" && episodeTab) {
                if (selectedEpisode == null) "Selecione um episódio para ver as avaliações dele."
                else "Sem avaliações para este episódio."
            } else "Sem avaliações no Trakt para este título."
            Text(emptyText, color = TextTertiary, fontSize = 14.sp, fontFamily = ManropeFontFamily)
        }
        shown.forEach { comment ->
            TraktCommentCard(comment = comment)
        }
    }
}

/** Um comentário do Trakt; spoiler fica escondido atrás de um toque. */
@Composable
private fun TraktCommentCard(comment: com.aotv.app.data.remote.TraktComment) {
    var revealed by rememberSaveable(comment.id) { mutableStateOf(false) }
    val body = comment.comment.orEmpty()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(comment.author, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily)
            if (comment.likes > 0) {
                Text("${comment.likes} curtidas", color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily)
            }
        }
        if (body.isNotBlank()) {
            if (comment.spoiler && !revealed) {
                Text(
                    "Contém spoiler — toque para revelar",
                    color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = ManropeFontFamily,
                    modifier = Modifier.clickable { revealed = true },
                )
            } else {
                Text(body, color = TextSecondary, fontSize = 14.sp, lineHeight = 21.sp, fontFamily = ManropeFontFamily)
            }
        }
    }
}

/** Frases do Wikiquote + resumo da Wikipédia (ficha de produção). */
@Composable
private fun WikiQuotesSection(
    summaryTitle: String?,
    summary: String?,
    quotes: List<String>,
    error: String?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.aotv.app.ui.common.Eyebrow("Frases e ficha de produção", Modifier.padding(bottom = 3.dp))
        Text("Frases e ficha", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
        if (summary != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!summaryTitle.isNullOrBlank()) {
                    Text(summaryTitle, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = ManropeFontFamily)
                }
                Text(summary, color = TextSecondary, fontSize = 14.sp, lineHeight = 21.sp, fontFamily = ManropeFontFamily)
                Text("Fonte: Wikipédia", color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily)
            }
        }
        quotes.forEach { quote ->
            Text(
                "“$quote”",
                color = TextSecondary, fontSize = 15.sp, lineHeight = 23.sp, fontFamily = ManropeFontFamily,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BackgroundCard2)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
        if (quotes.isNotEmpty()) {
            Text("Fonte: Wikiquote", color = TextTertiary, fontSize = 12.sp, fontFamily = ManropeFontFamily)
        }
        if (error != null) {
            Text("Não foi possível carregar frases e ficha: $error", color = TextTertiary, fontSize = 13.sp, fontFamily = ManropeFontFamily)
        }
    }
}

// ── Painel de opções do episódio (Lote 23) ──────────────────────────────────
// Mesmo desenho do EpisodeOptionsDialog (OptionsPanels.kt — outra frente),
// com a trava de episódio não lançado e "Desmarcar temporada". Local porque
// o original não pode ganhar parâmetros sem mexer no arquivo dele; quando
// unificarem, apaga-se este e volta-se a usar o original.
//
// Trava: episódio sem data de estreia ou com estreia futura não pode ser
// marcado — a linha vira texto desabilitado com a data ("Estreia em
// dd/MM/yyyy"). "Marcar temporada" e "Marcar anteriores" usam o caminho em
// lote da ViewModel quando tudo está lançado; com episódio não lançado no
// meio, marcam só os lançados, um a um (só os números que existem no
// catálogo local da temporada — nada é inventado). "Desmarcar temporada"
// desmarca só os que estão marcados (o toggle de cada um só anda p/ o lado
// de desmarcar, porque a lista já é só de vistos).
@Composable
private fun EpisodeOptionsDialogL23(
    episodeLabel: String,
    episode: EpisodeItem,
    seasonEpisodes: List<EpisodeItem>,
    watchedEpisodes: Set<String>,
    watched: Boolean,
    hasPrevious: Boolean,
    onDismiss: () -> Unit,
    onToggleWatched: () -> Unit,
    onMarkPrevious: () -> Unit,
    onMarkSeason: () -> Unit,
    onMarkEpisodes: (List<Int>) -> Unit,
    onUnmarkEpisodes: (List<Int>) -> Unit,
    onViewSources: () -> Unit,
    /**
     * Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, itens 2 e 4): "Baixar
     * episódio" abre a folha de fontes em modo download; "Baixar
     * temporada inteira" marca os lançados da temporada como queridos.
     * null = sem download (compat: o diálogo antigo não tinha).
     */
    onDownloadEpisode: (() -> Unit)? = null,
    onDownloadSeason: (() -> Unit)? = null,
) {
    val released = isEpisodeReleased(episode)
    val releasedNumbers = seasonEpisodes.filter { isEpisodeReleased(it) }.map { it.episodeNumber }.sorted()
    val previousNumbers = seasonEpisodes.filter { it.episodeNumber < episode.episodeNumber }.map { it.episodeNumber }.sorted()
    val previousReleased = previousNumbers.intersect(releasedNumbers.toSet()).sorted()
    val watchedNumbers = seasonEpisodes
        .map { it.episodeNumber }
        .filter { n -> "${episode.seasonNumber}:$n" in watchedEpisodes }
        .sorted()
    val seasonAllReleased = seasonEpisodes.isNotEmpty() && releasedNumbers.size == seasonEpisodes.size
    val airLabel = formatAirDateBr(episode.airDate).ifBlank { "" }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = BackgroundCard) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(
                    "Opções do episódio",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ManropeFontFamily,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                if (episodeLabel.isNotBlank()) {
                    Text(
                        episodeLabel,
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontFamily = ManropeFontFamily,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    )
                }
                if (released) {
                    EpisodeOptionsRowL23(
                        label = if (watched) "Desmarcar como assistido" else "Marcar como assistido",
                        icon = if (watched) Icons.Default.Close else Icons.Default.Check,
                        onClick = { onDismiss(); onToggleWatched() },
                    )
                } else {
                    // Desabilitado: não marca o que ainda não estreou.
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Check, null, tint = TextTertiary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(
                                "Marcar como assistido",
                                color = TextTertiary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = ManropeFontFamily,
                            )
                            Text(
                                if (airLabel.isBlank()) "Sem data de estreia" else "Estreia em $airLabel",
                                color = TextTertiary,
                                fontSize = 13.sp,
                                fontFamily = ManropeFontFamily,
                            )
                        }
                    }
                }
                if (hasPrevious && previousReleased.isNotEmpty()) {
                    EpisodeOptionsRowL23(
                        label = "Marcar anteriores como assistidos",
                        icon = Icons.Default.SkipPrevious,
                        onClick = {
                            onDismiss()
                            if (previousReleased.size == previousNumbers.size) onMarkPrevious()
                            else onMarkEpisodes(previousReleased)
                        },
                    )
                }
                EpisodeOptionsRowL23(
                    label = "Marcar temporada como assistida",
                    icon = Icons.Default.DoneAll,
                    onClick = {
                        onDismiss()
                        if (seasonAllReleased) onMarkSeason()
                        else onMarkEpisodes(releasedNumbers)
                    },
                )
                if (watchedNumbers.isNotEmpty()) {
                    EpisodeOptionsRowL23(
                        label = "Desmarcar temporada como assistida",
                        icon = Icons.Default.Close,
                        onClick = { onDismiss(); onUnmarkEpisodes(watchedNumbers) },
                    )
                }
                EpisodeOptionsRowL23(
                    label = "Ver fontes",
                    icon = Icons.Default.List,
                    onClick = { onDismiss(); onViewSources() },
                )
                // Lote 1 pós-v1.45.0 (v1.46.0 — Frente B, itens 2 e 4):
                // download com escolha da fonte (a folha abre em modo
                // download) e temporada inteira. Episódio não lançado
                // não baixa (nem tem fonte ainda); a temporada baixa
                // só os lançados (o contador diz quantos).
                if (released && onDownloadEpisode != null) {
                    EpisodeOptionsRowL23(
                        label = "Baixar episódio",
                        icon = Icons.Default.Download,
                        onClick = { onDismiss(); onDownloadEpisode?.invoke() },
                    )
                }
                if (releasedNumbers.isNotEmpty() && onDownloadSeason != null) {
                    EpisodeOptionsRowL23(
                        label = "Baixar temporada inteira (${releasedNumbers.size} ${if (releasedNumbers.size == 1) "episódio" else "episódios"})",
                        icon = Icons.Default.Download,
                        onClick = { onDismiss(); onDownloadSeason?.invoke() },
                    )
                }
            }
        }
    }
}

/** Uma linha do painel: ícone + rótulo, largura toda, toca e fecha. */
@Composable
private fun EpisodeOptionsRowL23(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            label,
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ManropeFontFamily,
        )
    }
}
