package com.aotv.app.data.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * OwnTV 9 (lote v1.54.0) — TIMESIFT LOCAL: canais SEM catch-up do provedor
 * são salvos neste aparelho enquanto você os assiste, e o player pode
 * voltar minutos na transmissão (pausar/retroceder sem catch-up).
 *
 * Como funciona: um gravador de fundo baixa o stream em PEDACOS de MPEG-TS
 * (segmentos do HLS .ts, ou fatias de bytes do stream progressivo) para a
 * pasta cache e mantém só a janela configurada (anel: o mais velho sai
 * quando o teto de bytes estoura). Voltar = tocar os pedaços locais a
 * partir do alvo (ConcatenatingMediaSource, TsExtractor) — o mesmo
 * pressuposto do [com.aotv.app.data.recordings.RecordingService]: segmentos
 * com o mesmo codec, sem remux.
 *
 * Limitações honestas (documentadas na PR):
 *  - fMP4 (#EXT-X-MAP ou segmentos .m4s/.mp4) NÃO é suportado — o gravador
 *    desiste e o player nem mostra os botões (sem remux, o replay local
 *    exigiria init segment + tracks — fora do escopo).
 *  - Enquanto o timeshift grava, o stream é baixado 2× (o player toca o
 *    ao vivo E o gravador guarda) — é o custo do recurso, por isso ele
 *    nasce DESLIGADO (pref `live_timeshift_min` = 0).
 */

/** Anel de pedaços — PURA (testável): só metadados, sem rede nem Android. */
class TimeshiftRing(private val maxBytes: Long) {

    data class Chunk(val file: File, val startMs: Long, val endMs: Long, val bytes: Long)

    private val _chunks = ArrayDeque<Chunk>()

    /** Cópia do anel, do mais antigo ao mais novo. */
    val chunks: List<Chunk> get() = synchronized(this) { _chunks.toList() }

    /** Bytes somados dos pedaços vivos. */
    val totalBytes: Long get() = synchronized(this) { _chunks.sumOf { it.bytes } }

    /** Início do que ainda está no anel (0 = vazio). */
    val coveredFromMs: Long get() = synchronized(this) { _chunks.firstOrNull()?.startMs ?: 0L }

    /** Fim do que ainda está no anel (0 = vazio). */
    val coveredUntilMs: Long get() = synchronized(this) { _chunks.lastOrNull()?.endMs ?: 0L }

    /** Acrescenta um pedaço e apara o anel pelo teto de bytes. Devolve os apagados. */
    fun add(file: File, startMs: Long, endMs: Long, bytes: Long): List<Chunk> = synchronized(this) {
        _chunks.addLast(Chunk(file, startMs, endMs, bytes))
        val removed = mutableListOf<Chunk>()
        while (_chunks.size > 1 && _chunks.sumOf { it.bytes } > maxBytes) {
            removed.add(_chunks.removeFirst())
        }
        removed
    }

    /**
     * Índice do pedaço que cobre o instante [targetMs] (0 = o mais antigo
     * do anel quando o alvo é anterior a tudo; -1 = anel vazio ou alvo
     * depois do fim; dentro do anel, o primeiro pedaço cujo fim é depois
     * do alvo — `endMs` é exclusivo).
     */
    fun indexFor(targetMs: Long): Int = synchronized(this) {
        if (_chunks.isEmpty()) return -1
        if (targetMs <= _chunks.first().startMs) return 0
        if (targetMs >= _chunks.last().endMs) return -1
        for (i in _chunks.indices) {
            val c = _chunks[i]
            if (targetMs < c.endMs) return i
        }
        -1
    }

    /** Apaga do disco os pedaços informados (falha silenciosa — cache). */
    fun deleteAll(removed: List<Chunk>) {
        removed.forEach { runCatching { it.file.delete() } }
    }

    fun clear() = synchronized(this) {
        _chunks.forEach { runCatching { it.file.delete() } }
        _chunks.clear()
    }
}

/**
 * Gravador de fundo do timeshift. Uma instância POR SESSÃO de canal
 * (start ao abrir, stop ao sair/trocar de canal).
 */
class LiveTimeshiftRecorder(
    private val client: OkHttpClient,
    private val dir: File,
    /** Anel vivo desta sessão (o player lê para montar o replay). */
    val ring: TimeshiftRing,
) {
    companion object {
        /** Tamanho alvo de cada fatia de stream progressivo (~6 s a 5 Mbps). */
        const val PROG_CHUNK_BYTES = 4_000_000L

        /** Intervalo entre leituras da playlist HLS. */
        const val HLS_POLL_MS = 4_000L

        /** O stream é HLS? (pela URL, igual ao RecordingService) */
        fun isHls(url: String): Boolean =
            url.substringBefore('?').lowercase().let { p ->
                p.endsWith(".m3u8") || p.endsWith(".m3u") || p.contains(".m3u8")
            }
    }

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var job: kotlinx.coroutines.Job? = null

    val running: Boolean get() = job?.isActive == true

    /** Começa a gravar (idempotente — chamada de novo não duplica). Pasta por stream. */
    fun start(url: String, headers: Map<String, String>) {
        if (job?.isActive == true) return
        // OwnTV 9 (lote v1.54.0): varre sessões ÓRFÃS antes de abrir a nova —
        // se o app morreu no meio do timeshift, o dispose() nunca rodou e a
        // pasta da sessão anterior (até ~1,35 GB) ficaria órfã para sempre:
        // o anel não volta na próxima sessão (anel novo, vazio) e nada mais
        // apaga a pasta. Como só existe um gravador por vez, apagar TODAS as
        // pastas filhas aqui é seguro (a desta sessão é recriada logo abaixo).
        runCatching {
            dir.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }
        }
        val sessao = File(dir, "c" + (url.hashCode().toUInt().toString(16)))
        sessao.mkdirs()
        job = scope.launch {
            try {
                if (isHls(url)) recordHls(url, headers, sessao) else recordProgressive(url, headers, sessao)
            } catch (_: Exception) {
                // Cache best-effort: falha do gravador NUNCA derruba a reprodução.
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Apaga tudo (anel + pasta) — ao sair do canal. */
    fun dispose() {
        stop()
        ring.clear()
        runCatching { dir.deleteRecursively() }
    }

    // ── HLS: anel de segmentos .ts ────────────────────────────────────────

    private suspend fun recordHls(url: String, headers: Map<String, String>, dir: File) = withContext(Dispatchers.IO) {
        val vistos = HashSet<String>()
        var seq = 0
        while (currentCoroutineContext().isActive) {
            val playlist = get(url, headers) ?: break
            // fMP4: desiste (ver doc da classe).
            if (playlist.contains("#EXT-X-MAP")) break
            val lines = playlist.lines()
            var durSec = 0.0
            val pendentes = mutableListOf<Pair<String, Double>>() // (url absoluta, duração)
            for (line in lines) {
                val t = line.trim()
                when {
                    t.startsWith("#EXTINF:") -> durSec = t.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 0.0
                    t.isNotEmpty() && !t.startsWith("#") -> pendentes.add(resolveUrl(url, t) to durSec)
                }
            }
            for ((segUrl, d) in pendentes) {
                if (segUrl in vistos) continue
                vistos.add(segUrl)
                val f = File(dir, "seg_%05d.ts".format(seq++))
                val startMs = System.currentTimeMillis()
                val bytes = downloadToFile(segUrl, headers, f)
                if (bytes <= 0) {
                    runCatching { f.delete() }
                    continue
                }
                val removed = ring.add(f, startMs, startMs + (d * 1000).toLong().coerceAtLeast(1), bytes)
                ring.deleteAll(removed)
            }
            delay(HLS_POLL_MS)
        }
    }

    // ── Progressivo: fatias de bytes do stream ────────────────────────────

    private suspend fun recordProgressive(url: String, headers: Map<String, String>, dir: File) = withContext(Dispatchers.IO) {
        var seq = 0
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext
            val input = resp.body?.byteStream() ?: return@withContext
            var current: File? = null
            var out: java.io.FileOutputStream? = null
            var written = 0L
            var startMs = 0L
            try {
                val buf = ByteArray(64 * 1024)
                while (currentCoroutineContext().isActive) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    if (current == null) {
                        current = File(dir, "seg_%05d.ts".format(seq++))
                        out = java.io.FileOutputStream(current)
                        written = 0
                        startMs = System.currentTimeMillis()
                    }
                    out!!.write(buf, 0, n)
                    written += n
                    if (written >= PROG_CHUNK_BYTES) {
                        out.flush(); out.close()
                        val endMs = System.currentTimeMillis()
                        val removed = ring.add(current, startMs, endMs, written)
                        ring.deleteAll(removed)
                        current = null; out = null
                    }
                }
                // Resto final (< 1 fatia): entra no anel se tiver conteúdo.
                current?.let { f ->
                    runCatching { out?.flush(); out?.close() }
                    if (written > 0) {
                        val removed = ring.add(f, startMs, System.currentTimeMillis(), written)
                        ring.deleteAll(removed)
                    } else runCatching { f.delete() }
                }
            } finally {
                runCatching { out?.close() }
            }
        }
    }

    private fun get(url: String, headers: Map<String, String>): String? = runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build())
            .execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun downloadToFile(url: String, headers: Map<String, String>, target: File): Long = runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build())
            .execute().use { resp ->
                if (!resp.isSuccessful) return 0L
                val input = resp.body?.byteStream() ?: return 0L
                java.io.FileOutputStream(target).use { out -> input.copyTo(out) }
                target.length()
            }
    }.getOrDefault(0L)

    /** Resolve uma linha de segmento contra a URL da playlist (relativa/absoluta). */
    private fun resolveUrl(base: String, raw: String): String = runCatching {
        java.net.URI(base).resolve(raw.trim()).toString()
    }.getOrDefault(raw.trim())
}
