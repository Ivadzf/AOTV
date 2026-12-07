package com.aotv.app.data.repository

import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.aotv.app.data.local.MobileDataUsage
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.data.local.dao.DownloadDao
import com.aotv.app.data.local.entity.DownloadEntity
import com.aotv.app.ui.movies.STREAM_HEADERS
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resto de arquivo na pasta de downloads (Lote 18 item 4): .mp4 que nenhum
 * DownloadEntity referencia. [path] é absoluto, dentro da pasta do app.
 */
data class OrphanFile(val name: String, val sizeBytes: Long, val path: String)

/**
 * Baixa filmes/episódios de fontes .mp4 diretas via DownloadManager do sistema
 * (gerencia notificação, rede e retomada). Arquivo vai p/ a pasta privada do app
 * (sem permissão de storage). O player toca o arquivo local depois.
 *
 * Lote 18 (v1.28.0) — retomada, link colado e restos: [resumeDownload]
 * retoma um download "failed"/"queued" (re-download do zero — o
 * DownloadManager não retoma um id falhado); [enqueueDirectLink] baixa
 * um .mp4 colado na busca (sem tmdbId); [findOrphans]/[deleteOrphan]
 * acham e limpam .mp4 sem dono na pasta de downloads.
 *
 * Lote 5 (v1.14.0) — downloads e dados móveis:
 * - "Só Wi-Fi" ([PlatformPrefs.downloadsWifiOnly]): ligado, download novo em
 *   dados móveis NÃO vai p/ o DownloadManager — fica com status "queued" na
 *   fila e só começa quando o Wi-Fi volta (ou o toggle desliga). O
 *   DownloadManager também recebe setAllowedOverMetered(false), então o
 *   próprio sistema pausa o download se a rede virar móvel no meio.
 *   DESLIGADO (padrão), tudo funciona exatamente como antes.
 * - Pasta de download (SAF): o DownloadManager NÃO aceita destino
 *   content://, então o download sempre cai na pasta do app e, na conclusão,
 *   o arquivo é movido p/ a pasta escolhida ([PlatformPrefs.downloadFolderUri]).
 *   Sem pasta escolhida, ou se a mudança falhar (sem permissão, pasta sumiu),
 *   o arquivo fica na pasta do app — nunca se perde um download por isso.
 * - Dados móveis: cada consulta ao DownloadManager soma ao contador o delta
 *   de COLUMN_BYTES_DOWNLOADED_SO_FAR observado enquanto a rede é móvel (ver
 *   [countMobileBytes]). O streaming do player, torrents e API/pôsteres NÃO
 *   entram na conta — não são mensuráveis daqui (ver [MobileDataUsage]).
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val prefs: PlatformPrefs,
    // CinemaOS 10 (lote v1.54.0): a legenda do download vem dos mesmos
    // serviços do player (OpenSubtitles/addon — SubtitleService; imdb do
    // TMDB — TmdbApiService).
    private val subtitleService: com.aotv.app.data.remote.SubtitleService,
    private val tmdb: com.aotv.app.data.remote.TmdbApiService,
) {
    private val dm by lazy { context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }

    /** Bytes já observados por downloadId do DownloadManager (p/ contar só o delta). */
    private val lastSeenBytes = mutableMapOf<Long, Long>()

    /** Escopo do repo p/ retomar a fila quando o Wi-Fi volta (sem dono de tela). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // Wi-Fi voltou: tira da fila os downloads "queued" sem esperar a tela
        // de Downloads abrir. Só observa; o DownloadManager continua mandando.
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (prefs.downloadsWifiOnly && MobileDataUsage.isWifiActive(context)) {
                        scope.launch { runCatching { resumeQueued() } }
                    }
                }
            })
        }
    }

    fun all(): Flow<List<DownloadEntity>> = dao.getAll()

    /** Só .mp4 direto é baixável (HLS/embed não). */
    fun isDownloadable(url: String): Boolean =
        url.startsWith("http") && url.substringBefore('?').endsWith(".mp4", ignoreCase = true)

    suspend fun get(id: String): DownloadEntity? = dao.get(id)

    /** Enfileira o download. id = "tmdbId:type:lastEpisode". */
    suspend fun enqueue(
        tmdbId: Int, type: String, title: String, posterUrl: String,
        sourceUrl: String, lastEpisode: String = "",
    ): Boolean {
        if (!isDownloadable(sourceUrl)) return false
        val id = "$tmdbId:$type:$lastEpisode"
        val existingStatus = dao.get(id)?.status
        if (existingStatus == "done" || existingStatus == "downloading" || existingStatus == "queued") return true // já baixado, baixando ou na fila
        // "Só Wi-Fi" ligado e sem Wi-Fi: entra na fila, sem tocar no DownloadManager.
        if (prefs.downloadsWifiOnly && !MobileDataUsage.isWifiActive(context)) {
            dao.upsert(
                DownloadEntity(
                    id = id, tmdbId = tmdbId, type = type, title = title, posterUrl = posterUrl,
                    sourceUrl = sourceUrl, lastEpisode = lastEpisode, downloadId = 0,
                    status = "queued", createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }
        return startDownload(tmdbId, type, title, posterUrl, sourceUrl, lastEpisode, id)
    }

    /** Começa o download no DownloadManager (ou retoma um "queued"). */
    private suspend fun startDownload(
        tmdbId: Int, type: String, title: String, posterUrl: String,
        sourceUrl: String, lastEpisode: String, id: String,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean {
        val safeName = (title + if (lastEpisode.isNotBlank()) "_$lastEpisode" else "")
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        val req = DownloadManager.Request(Uri.parse(sourceUrl))
            .setTitle(title)
            .setDescription(if (lastEpisode.isNotBlank()) lastEpisode else "Filme")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_MOVIES, "$safeName.mp4")
            // "Só Wi-Fi" ligado: o próprio sistema não roda em rede medida nem em
            // roaming (a fila "queued" já barra a entrada, isto é o cinto de segurança).
            .setAllowedOverMetered(!prefs.downloadsWifiOnly)
            .setAllowedOverRoaming(!prefs.downloadsWifiOnly)
        // Headers que a fonte exige (Referer/User-Agent) — sem isso, fonte que os cobra falha o download.
        STREAM_HEADERS.forEach { (k, v) -> req.addRequestHeader(k, v) }
        val downloadId = runCatching { dm.enqueue(req) }.getOrElse { return false }
        dao.upsert(
            DownloadEntity(
                id = id, tmdbId = tmdbId, type = type, title = title, posterUrl = posterUrl,
                sourceUrl = sourceUrl, lastEpisode = lastEpisode, downloadId = downloadId,
                status = "downloading", createdAt = createdAt,
            ),
        )
        return true
    }

    /**
     * Tira da fila os downloads "queued" (Wi-Fi voltou ou o toggle desligou).
     * Devolve quantos começaram. Sem Wi-Fi e com "Só Wi-Fi" ligado, não faz nada.
     */
    suspend fun resumeQueued(): Int {
        if (prefs.downloadsWifiOnly && !MobileDataUsage.isWifiActive(context)) return 0
        var resumed = 0
        dao.getQueued().forEach { d ->
            if (startDownload(d.tmdbId, d.type, d.title, d.posterUrl, d.sourceUrl, d.lastEpisode, d.id, d.createdAt)) resumed++
        }
        return resumed
    }

    /**
     * Retoma um download parado (Lote 18 item 4): "failed" ou "queued"
     * começam de novo no DownloadManager (o registro antigo é cancelado
     * antes — o DownloadManager não retoma um "failed" sozinho). Honesto:
     * é um re-download do zero, não uma retomada do byte parado — o
     * DownloadManager não expõe continuar de onde parou p/ um id
     * falhado. "downloading" e "done" não fazem nada (devolvem true).
     * Com "Só Wi-Fi" ligado e sem Wi-Fi, volta p/ a fila ("queued").
     */
    suspend fun resumeDownload(entity: DownloadEntity): Boolean {
        if (entity.status == "done" || entity.status == "downloading") return true
        if (entity.downloadId > 0L) runCatching { dm.remove(entity.downloadId) }
        if (prefs.downloadsWifiOnly && !MobileDataUsage.isWifiActive(context)) {
            dao.updateStatus(entity.id, "queued", "")
            return true
        }
        return startDownload(
            entity.tmdbId, entity.type, entity.title, entity.posterUrl,
            entity.sourceUrl, entity.lastEpisode, entity.id, entity.createdAt,
        )
    }

    /**
     * Enfileira um link .mp4 direto colado na busca (Lote 18 item 3):
     * sem tmdbId (não veio de um título) — o id é "link:<hash da URL>",
     * um por URL colada. Mesma regra de "Só Wi-Fi" do [enqueue]
     * (fila quando ligado e sem Wi-Fi) e mesma pasta de destino.
     */
    suspend fun enqueueDirectLink(url: String, title: String): Boolean {
        if (!isDownloadable(url)) return false
        val cleanTitle = title.takeIf { it.isNotBlank() } ?: "Link direto"
        val id = "link:${url.hashCode()}"
        val existingStatus = dao.get(id)?.status
        if (existingStatus == "done" || existingStatus == "downloading" || existingStatus == "queued") return true
        if (prefs.downloadsWifiOnly && !MobileDataUsage.isWifiActive(context)) {
            dao.upsert(
                DownloadEntity(
                    id = id, tmdbId = 0, type = "MOVIE", title = cleanTitle, posterUrl = "",
                    sourceUrl = url, lastEpisode = "", downloadId = 0,
                    status = "queued", createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }
        return startDownload(0, "MOVIE", cleanTitle, "", url, "", id)
    }

    /**
     * Restos de arquivos (Lote 18 item 4): .mp4 na pasta de downloads do
     * app que NENHUM DownloadEntity referencia — download apagado da
     * lista sem apagar o arquivo, download interrompido fora do app, ou
     * arquivo parcial que o DownloadManager deixou p/ trás. A comparação
     * é pelo nome do arquivo (o localUri pode ser file:// ou content://
     * depois de movido p/ a pasta SAF — o que foi movido não é resto).
     * Devolve ordenado por nome. Vazio = nada p/ limpar.
     */
    suspend fun findOrphans(): List<OrphanFile> = withContext(Dispatchers.IO) {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return@withContext emptyList()
        val knownNames = dao.getAllOnce().mapNotNull { entity ->
            entity.localUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it).lastPathSegment }
        }.toSet()
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".mp4", ignoreCase = true) && it.name !in knownNames }
            ?.map { OrphanFile(name = it.name, sizeBytes = it.length(), path = it.absolutePath) }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /**
     * Apaga um resto de arquivo ([findOrphans]). Só apaga dentro da pasta
     * de downloads do app — caminho fora dela é recusado (nunca apaga
     * arquivo de outro lugar por engano).
     */
    suspend fun deleteOrphan(path: String): Boolean = withContext(Dispatchers.IO) {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return@withContext false
        val file = java.io.File(path)
        if (!file.absolutePath.startsWith(dir.absolutePath)) return@withContext false
        runCatching { file.isFile && file.delete() }.getOrDefault(false)
    }

    /** Consulta o DownloadManager e atualiza status/localUri dos downloads em andamento. */
    suspend fun refreshStatuses() {
        // Wi-Fi voltou (ou o toggle desligou) desde a última visita: retoma a fila antes de olhar o resto.
        runCatching { resumeQueued() }
        dao.getDownloading().forEach { d ->
            val q = DownloadManager.Query().setFilterById(d.downloadId)
            runCatching {
                dm.query(q)?.use { c ->
                    if (c.moveToFirst()) {
                        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val soFar = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                countMobileBytes(d.downloadId, soFar, isFinal = true)
                                val uri = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) ?: ""
                                dao.updateStatus(d.id, "done", uri)
                                // Pasta SAF escolhida: move o arquivo p/ lá (falha = fica na pasta do app).
                                runCatching { moveToDownloadFolder(d, uri) }
                                // CinemaOS 10 (lote v1.54.0): busca e salva a legenda do título
                                // junto (fora do caminho do status — falha de legenda não muda
                                // o resultado do download).
                                scope.launch { runCatching { baixarLegendaDoDownload(d) } }
                            }
                            DownloadManager.STATUS_FAILED -> {
                                lastSeenBytes.remove(d.downloadId)
                                dao.updateStatus(d.id, "failed", "")
                            }
                            else -> countMobileBytes(d.downloadId, soFar, isFinal = false) // running/pending — segue
                        }
                    }
                }
            }
        }
    }

    /**
     * Soma ao contador de dados móveis o delta de bytes baixados DESDE A
     * ÚLTIMA OBSERVAÇÃO deste download, só quando a rede ativa é móvel.
     * O valor em bytes vem do DownloadManager (medido, não estimado).
     * - Download nunca observado e concluído: conta o total, atribuído à rede
     *   de agora (o app estava fechado durante o download; o total é real, só
     *   a atribuição à rede é pelo momento da observação).
     * - Download nunca observado e ainda baixando: conta 0 — só contamos
     *   daqui p/ frente, sem inventar o passado.
     * - [progress] NÃO conta: ele roda no mesmo loop da tela de Downloads que
     *   [refreshStatuses]; contar nos dois somaria dobrado.
     */
    private fun countMobileBytes(downloadId: Long, soFar: Long, isFinal: Boolean) {
        val prev = lastSeenBytes[downloadId]
        val delta = when {
            prev == null && isFinal -> soFar.coerceAtLeast(0L)
            prev == null -> 0L
            else -> (soFar - prev).coerceAtLeast(0L)
        }
        if (isFinal) lastSeenBytes.remove(downloadId) else lastSeenBytes[downloadId] = soFar
        if (delta > 0 && MobileDataUsage.isCellularActive(context)) prefs.recordMobileBytes(delta)
    }

    /**
     * Move o arquivo concluído p/ a pasta escolhida pelo usuário (SAF).
     * O DownloadManager não aceita destino content://, então a mudança é
     * sempre pós-download: copia p/ a pasta (DocumentsContract.createDocument)
     * e só apaga o original depois da cópia completa. Sem pasta escolhida,
     * sem permissão persistida ou com qualquer falha, o arquivo fica na pasta
     * do app e o download continua "done" — nunca se perde um download por
     * causa da pasta. O player toca content:// (DefaultDataSource delega).
     */
    private suspend fun moveToDownloadFolder(d: DownloadEntity, localUri: String) {
        val treeUriStr = prefs.downloadFolderUri
        if (treeUriStr.isBlank() || localUri.isBlank() || localUri.startsWith("content://")) return
        withContext(Dispatchers.IO) {
            val srcPath = Uri.parse(localUri).path ?: return@withContext
            val srcFile = java.io.File(srcPath)
            if (!srcFile.exists() || !srcFile.isFile) return@withContext
            val treeUri = Uri.parse(treeUriStr)
            val rootDoc = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri),
            )
            val destDoc = DocumentsContract.createDocument(
                context.contentResolver, rootDoc, "video/mp4", srcFile.name,
            ) ?: return@withContext
            context.contentResolver.openInputStream(Uri.fromFile(srcFile))?.use { input ->
                context.contentResolver.openOutputStream(destDoc)?.use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext
            // Só apaga o original depois da cópia completa.
            if (srcFile.delete()) dao.updateStatus(d.id, "done", destDoc.toString())
        }
    }

    /** Progresso (0..100) por id dos downloads em andamento, consultando o DownloadManager. */
    suspend fun progress(): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        dao.getDownloading().forEach { d ->
            runCatching {
                dm.query(DownloadManager.Query().setFilterById(d.downloadId))?.use { c ->
                    if (c.moveToFirst()) {
                        val soFar = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        out[d.id] = if (total > 0) ((soFar * 100) / total).toInt().coerceIn(0, 100) else 0
                    }
                }
            }
        }
        return out
    }

    suspend fun delete(entity: DownloadEntity) {
        // Cancela no DownloadManager: para o download em andamento, remove da fila/notificação
        // e apaga o arquivo (parcial ou completo) que ele gerencia.
        runCatching { dm.remove(entity.downloadId) }
        // Garantia: apaga o arquivo local manualmente (algumas versões do Android não
        // removem o arquivo em getExternalFilesDir via dm.remove). Arquivo já movido
        // p/ a pasta SAF é content:// — apaga pelo ContentResolver, não por File.
        // CinemaOS 10 (correção do review do lote 8): apaga TAMBÉM o .srt
        // salvo junto — sem isto a legenda fica órfã na pasta de downloads.
        runCatching {
            listOf(entity.localUri, entity.subtitleLocalUri)
                .filter { it.isNotBlank() }
                .forEach { uriStr ->
                    if (uriStr.startsWith("content://")) {
                        context.contentResolver.delete(Uri.parse(uriStr), null, null)
                    } else {
                        Uri.parse(uriStr).path?.let { java.io.File(it).delete() }
                    }
                }
        }
        dao.delete(entity)
    }

    // ── CinemaOS 10 (lote v1.54.0) — legendas no download ─────────────────


    /**
     * Busca, valida e salva a legenda do título junto com o vídeo
     * concluído. Chamada quando o DownloadManager marca SUCCESSFUL (fora
     * do caminho do status: falha aqui NÃO muda o resultado do download —
     * o vídeo fica "done" sem legenda e a próxima tela de Downloads nem
     * vê diferença).
     *
     * Caminho: imdb do título (TMDB external_ids) → legendas do
     * [com.aotv.app.data.remote.SubtitleService] (OpenSubtitles v3 + addons;
     * SubDL só com chave) → [escolherLegenda] pelo idioma do perfil →
     * download do arquivo (trata GZIP/ZIP/charsets) → salva o TEXTO
     * decodificado como .srt ao lado do vídeo (mesmo nome-base, na pasta
     * de downloads do app) → registra no manifesto ([DownloadDao.updateSubtitle]).
     * Silencioso por desenho: sem imdb, sem legenda disponível ou sem
     * rede, o download fica sem legenda (nunca falha o vídeo por causa
     * dela).
     */
    private suspend fun baixarLegendaDoDownload(d: DownloadEntity) {
        if (d.tmdbId <= 0) return // link colado (Lote 18 item 3): sem título no TMDB, sem legenda
        val atual = dao.get(d.id) ?: return
        if (atual.subtitleLocalUri.isNotBlank()) return // já tem
        val imdb = runCatching {
            if (d.type == "SERIES") tmdb.getSeriesExternalIds(d.tmdbId, apiKey = prefs.tmdbApiKey).imdbId
            else tmdb.getMovieExternalIds(d.tmdbId, apiKey = prefs.tmdbApiKey).imdbId
        }.getOrNull()?.takeIf { it.startsWith("tt") } ?: return
        val m = if (d.lastEpisode.isNotBlank()) Regex("T(\\d+):E(\\d+)").find(d.lastEpisode) else null
        val subs = runCatching {
            subtitleService.subtitles(imdb, d.type, m?.groupValues?.get(1)?.toIntOrNull() ?: 0, m?.groupValues?.get(2)?.toIntOrNull() ?: 0)
        }.getOrDefault(emptyList())
        val chosen = escolherLegenda(subs, prefs.subLang) ?: return
        val texto = runCatching { subtitleService.download(chosen.url) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        // Mesmo nome-base do vídeo (startDownload): o player e o gerenciador
        // de arquivos mostram os dois juntos.
        val safeName = (d.title + if (d.lastEpisode.isNotBlank()) "_${d.lastEpisode}" else "")
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        val salvo = withContext(Dispatchers.IO) {
            runCatching {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return@runCatching null
                val f = java.io.File(dir, "$safeName.srt")
                f.writeText(texto)
                Uri.fromFile(f).toString()
            }.getOrNull()
        } ?: return
        dao.updateSubtitle(d.id, chosen.url, chosen.lang, chosen.label, salvo)
    }

    /**
     * A legenda salva do download ([baixarLegendaDoDownload]), p/ o player
     * tocar o arquivo offline com legenda sem rede. null = download não
     * concluído, sem legenda salva ou link colado.
     */
    suspend fun savedSubtitle(tmdbId: Int, type: String, lastEpisode: String): Pair<String, String>? {
        if (tmdbId <= 0) return null
        val d = dao.get("$tmdbId:$type:$lastEpisode") ?: return null
        if (d.status != "done" || d.subtitleLocalUri.isBlank()) return null
        return d.subtitleLocalUri to d.subtitleLabel.ifBlank { "Legenda do download" }
    }
    companion object {
        /**
         * Escolhe a legenda do download entre as disponíveis, puro p/ servir
         * aos testes. Regra do porte do item 10 ("a legenda escolhida, ou a
         * primeira disponível"): primeiro a que casa com o idioma preferido do
         * perfil ([prefLang], código SubLangs tipo "pob") — por código exato OU
         * pela mesma família ("pt" casa "pob"/"pt-BR"); sem casamento, a
         * primeira da lista (o [com.aotv.app.data.remote.SubtitleService] já
         * entrega ordenada pelo rank do idioma do perfil). Lista vazia = null.
         */
        fun escolherLegenda(
            subs: List<com.aotv.app.data.remote.ExternalSub>,
            prefLang: String,
        ): com.aotv.app.data.remote.ExternalSub? {
            if (subs.isEmpty()) return null
            val prefFamily = com.aotv.app.data.local.SubLangs.of(prefLang)?.family
            return subs.firstOrNull { it.lang == prefLang }
                ?: subs.firstOrNull { prefFamily != null && com.aotv.app.data.local.SubLangs.of(it.lang)?.family == prefFamily }
                ?: subs.first()
        }
    }
}
