package com.aotv.app.data.usenet

import android.content.Context
import com.aotv.app.data.local.PlatformPrefs
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Motor Usenet (Frente 4, item 4.1, v1.52.0) — download de artigos NNTP de um
 * NZB servido ao player por um HTTP local com Range (mesma arquitetura do
 * motor de torrent: NanoHTTPD em 127.0.0.1 com token, seek mapeado).
 *
 * Onde cada peça mora:
 *  - fonte na folha: `nntp://nzb/<id>?t=<título>&s=<bytes>` (o id é o GUID do
 *    release no indexador Newznab do usuário — NADA embutido);
 *  - [playUrl] devolve a URL local que o ExoPlayer/mpv abre;
 *  - no 1º pedido o job busca o NZB no indexador, valida (arquivo único, sem
 *    RAR — ver [NzbParser.rarReason]) e passa a servir artigos sob demanda:
 *    Range → segmento(s) → [NntpClient.body] → [Yenc.decode] → stream.
 *
 * Cache de segmentos: ~32 artigos (o NZB típico tem 750 KB/artigo ⇒ ~24 MB),
 * LRU — seek p/ trás reusa o que ainda está quente, o resto baixa de novo.
 * 2 conexões com o provedor (o mínimo que acelera sem abusar da conta).
 */
object Usenet {

    class Config(
        val host: String,
        val port: Int,
        val ssl: Boolean,
        val user: String,
        val pass: String,
        val newznabBase: String,
        val newznabKey: String,
        val userAgent: String,
        // U1 (JOTV 1.0.31, lote v1.54.0): VÁRIOS indexadores Newznab — a
        // lista completa (prioridade 1–5, liga/desliga, caminho da API).
        // Os campos singulares continuam como espelho do principal (fallback).
        val indexers: List<UsenetIndexer> = emptyList(),
        // U2 (JOTV 1.0.31 item 6, lote v1.54.0): PROVEDOR DE RESERVA —
        // artigo que faltou/estragou no principal é pedido a este segundo
        // provedor. Opcional (host em branco = sem reserva).
        val backupHost: String = "",
        val backupPort: Int = 0,
        val backupSsl: Boolean = true,
        val backupUser: String = "",
        val backupPass: String = "",
    ) {
        val providerOk: Boolean get() = host.isNotBlank() && port > 0
        val backupOk: Boolean get() = backupHost.isNotBlank() && backupPort > 0
        val indexerOk: Boolean get() =
            (newznabBase.isNotBlank() && newznabKey.isNotBlank()) ||
                UsenetIndexers.ativos(indexers, newznabBase, newznabKey).isNotEmpty()
        val ready: Boolean get() = providerOk && indexerOk
    }

    fun config(prefs: PlatformPrefs): Config = Config(
        host = prefs.usenetHost,
        port = prefs.usenetPort,
        ssl = prefs.usenetSsl,
        user = prefs.usenetUser,
        pass = prefs.usenetPass,
        newznabBase = prefs.newznabBase,
        newznabKey = prefs.newznabApiKey,
        userAgent = prefs.usenetUserAgent,
        indexers = UsenetIndexers.load(prefs),
        backupHost = prefs.usenetBackupHost,
        backupPort = prefs.usenetBackupPort,
        backupSsl = prefs.usenetBackupSsl,
        backupUser = prefs.usenetBackupUser,
        backupPass = prefs.usenetBackupPass,
    )

    @Volatile private var engine: UsenetStreamer? = null

    fun get(prefs: PlatformPrefs): UsenetStreamer {
        val c = config(prefs)
        engine?.let { existing ->
            existing.updateConfig(c)
            return existing
        }
        synchronized(this) {
            engine?.let { existing -> existing.updateConfig(c); return existing }
            return UsenetStreamer(c).also { engine = it }
        }
    }

    fun get(context: Context): UsenetStreamer = get(PlatformPrefs(context.applicationContext))

    /** Há download da Usenet ativo agora (p/ avisos de saída, igual ao torrent). */
    fun hasActiveDownload(): Boolean = engine?.hasReaders() == true

    fun stopAll() {
        engine?.closeAll()
    }
}

/**
 * U2 (JOTV 1.0.31 item 6, lote v1.54.0): o erro é de CONEXÃO (queda,
 * timeout, DNS/TLS, sessão derrubada no meio do artigo) — uma conexão
 * NOVA resolve. Erro do ARTIGO (não existe mais, CRC não bate, truncado,
 * tamanho diferente) NÃO melhora com reconectar: é o conteúdo que está
 * ruim — o caminho dele é o provedor de reserva / troca de cópia.
 */
internal fun erroDeConexaoDeArtigo(msg: String): Boolean {
    val m = msg.lowercase()
    return listOf(
        "dns", "tls", "não respondeu", "sem resposta", "conexão recusada",
        "conexão caiu", "desconectado", "resposta ilegível", "saudação inesperada",
        "autenticação exigida no meio",
        // Exceções cruas da JVM: SocketTimeoutException ("Read timed out") e
        // SocketException ("Connection reset") escapam de body()/readLine()
        // SEM embrulho (só o connect() embrulha timeout) — são exatamente as
        // quedas mais comuns no MEIO do artigo.
        "timed out", "connection reset",
    ).any { it in m }
}

/**
 * JOTV 1.0.29 (N6, lote v1.53.0) — memória do motor Usenet CONFORME O
 * APARELHO. Antes era tudo fixo: buffers 64/16 KB em [NntpClient] e cache
 * de ~32 artigos (~24 MB) em [UsenetStreamer.Job] — numa TV/celular com
 * pouca memória livre p/ o app, o remux pesado fechava o app. As classes
 * abaixo leem o HEAP MÁXIMO do app (Runtime.maxMemory — o mesmo teto que
 * o sistema dá ao ART; aparelho fraco = heap pequeno) e escalam os três
 * números: sem Context e sem ActivityManager, funciona nos mesmos caminhos
 * de sempre (player, pré-carregamento, limpeza).
 */
object UsenetMemory {
    /** Heap máximo do app, em MB (mínimo 16 p/ não zerar nada em teste). */
    fun maxHeapMb(): Long = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(16L)

    /** Buffer de LEITURA do socket NNTP (bytes do artigo chegam por aqui). */
    fun readBufferKb(): Int = when {
        maxHeapMb() < 128 -> 32
        maxHeapMb() < 256 -> 64
        else -> 128
    }

    /** Buffer de ESCRITA (comandos AUTHINFO/GROUP/BODY — trânsito pequeno). */
    fun writeBufferKb(): Int = when {
        maxHeapMb() < 128 -> 8
        maxHeapMb() < 256 -> 16
        else -> 32
    }

    /** Artigos decodificados em memória (o NZB típico tem ~750 KB/artigo). */
    fun segmentCacheSize(): Int = when {
        maxHeapMb() < 128 -> 12  // ~9 MB
        maxHeapMb() < 256 -> 24  // ~18 MB
        else -> 32               // ~24 MB (valor de antes)
    }
}

class UsenetStreamer(private var cfg: Usenet.Config) {

    init {
        // Limpeza de ociosos (mesmo espírito do motor de torrent): job sem
        // leitor há 10 min sai e fecha as conexões do provedor.
        Thread({
            while (true) {
                Thread.sleep(5 * 60_000L)
                runCatching { idleSweep() }
            }
        }, "usenet-limpeza").apply { isDaemon = true }.start()
    }

    private val token = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    @Volatile private var server: Server? = null
    private val lock = Any()

    /**
     * Job por release: nzb preguiçoso (busca no 1º pedido do player).
     *
     * U1 (JOTV 1.0.31, lote v1.54.0): além do id, o job sabe DE QUAL
     * indexador o id saiu ([homeBase]) e quais cópias do MESMO release
     * existem em outros indexadores ([copies]) — é por elas que a troca
     * de cópia acontece (no download do NZB e no meio do vídeo).
     */
    inner class Job(
        val releaseId: String,
        // U2 (item 4): o título do release buscado (`t=` da URL) — é o que
        // diz QUAL episódio abrir num pacote de temporada (SxxEyy).
        val tituloPedido: String,
        val homeBase: String?,
        copies: List<Pair<String, String>>,
        // JOTV 1.0.31 item 8 (lote v1.54.0): o link do release no RSS (`l=`
        // da URL) — 1º degrau alternativo da cadeia de download do NZB
        // (quando o pedido pela API abre página de login/limite).
        val releaseLink: String = "",
    ) {
        @Volatile var nzb: Nzb? = null
        @Volatile var lastError: String? = null
        @Volatile var lastUse = System.currentTimeMillis()
        val readers = AtomicInteger()
        /** Cópias ainda não usadas (base, id), na ordem de reserva. */
        @Volatile private var copiasRestantes: List<Pair<String, String>> = copies
        // Cache LRU de segmentos decodificados (contagem — NZB típico ≈ 750 KB/artigo).
        // JOTV 1.0.29 (N6, lote v1.53.0): o tamanho segue a memória do aparelho
        // (antes ~32 artigos fixos; aparelho fraco reduz p/ não fechar o app).
        private val cache = object : LinkedHashMap<Int, ByteArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>): Boolean = size > UsenetMemory.segmentCacheSize()
        }
        // 2 conexões com o provedor, cada uma com dono exclusivo por fetch.
        private val conns = arrayOfNulls<NntpClient>(2)
        private val connLocks = Array(2) { Any() }

        /** NZB resolvido (busca no indexador 1x; erro fica em [lastError]). */
        fun resolve(): Nzb {
            nzb?.let { return it }
            synchronized(this) {
                nzb?.let { return it }
                if (!cfg.ready) throw IOException("Usenet: cadastre provedor e indexador Newznab em Configurações")
                // U1 (JOTV 1.0.31, lote v1.54.0) — TROCA DE CÓPIA no download
                // do NZB: o NZB sai do indexador de prioridade mais alta; se
                // a cópia não baixa, é recusada (<error>), abre página de
                // login, vem sem artigos ou é coleção RAR, o app passa para
                // a cópia do outro indexador (ordem de reserva da URL).
                val origem = homeBase ?: cfg.newznabBase
                val tentativas = buildList {
                    add(origem to releaseId)
                    synchronized(this@Job) { copiasRestantes.forEach { (b, id) -> add(b to id) } }
                }.distinctBy { "${it.first} ${it.second}" }
                var ultimoErro: Exception? = null
                for ((base, id) in tentativas) {
                    try {
                        // O link do release vale SÓ para a tentativa do
                        // PRINCIPAL — as cópias de reserva baixam pelo id,
                        // como antes (o link é da origem; para as cópias ele
                        // nem apontaria para o indexador certo).
                        val linkPara = if (base == origem && id == releaseId) releaseLink else ""
                        val parsed = resolverNzbDe(base, id, linkPara)
                        synchronized(this@Job) {
                            copiasRestantes = copiasRestantes.filter { (b, i) -> !(b == base && i == id) }
                        }
                        nzb = parsed
                        return parsed
                    } catch (e: Exception) {
                        ultimoErro = e
                    }
                }
                throw ultimoErro ?: IOException("NZB do release não está disponível em nenhum indexador")
            }
        }

        /** Baixa e valida o NZB do release [id] no indexador [base]. */
        private fun resolverNzbDe(base: String, id: String, link: String): Nzb {
            val key = UsenetIndexers.apiKeyFor(cfg.indexers, cfg.newznabBase, cfg.newznabKey, base)
            if (key.isBlank()) throw IOException("Indexador sem chave de API cadastrada: ${UsenetIndexers.hostOf(base)}")
            val api = NewznabClient(base, key, cfg.userAgent)
            // JOTV item 8 (lote v1.54.0): a cadeia do NZB (API → link → anexo)
            // fica no NewznabClient; as CÓPIAS de reserva não levam link
            // (só o principal o carrega na URL) e baixam pelo id mesmo.
            val raw = api.fetchNzb(id, link)
            val parsed = NzbParser.parse(StringReader(raw))
            if (parsed.files.isEmpty()) throw IOException("NZB do release não tem artigos")
            NzbParser.rarReason(parsed)?.let { throw IOException(it) }
            // U2 (itens 4/5): normaliza p/ o motor de arquivo único — partes
            // .001/.002 viram UM arquivo e o pacote escolhe o episódio pedido.
            return normalizarNzb(parsed)
        }

        /**
         * U2 (JOTV 1.0.31 itens 4/5, lote v1.54.0): normaliza o NZB p/ o motor.
         * Partes de vídeo (.001/.002… consecutivas) viram UM arquivo — os
         * segmentos juntados na ordem dos nomes, então os offsets do Range
         * passam a cobrir o vídeo inteiro e o player toca sem saber da junção.
         * Pacote de temporada: escolhe o arquivo do EPISÓDIO PEDIDO; quando
         * os nomes não dizem qual é, RECUSA com aviso (nunca toca o
         * episódio errado — antes o maior arquivo do pacote tocava).
         */
        private fun normalizarNzb(nzb: Nzb): Nzb {
            val partes = NzbParser.partesDeVideoEmOrdem(nzb.files)
            if (partes != null) {
                if (partes.size == 1) return nzb
                val nome = partes.first().name.replace(Regex("\\.\\d{3}$", RegexOption.IGNORE_CASE), "")
                return Nzb(nzb.name, listOf(NzbFile(nome.ifBlank { nzb.name }, partes.flatMap { it.segments })))
            }
            if (nzb.files.size > 1) {
                when (val esc = NzbParser.escolherArquivoDePacote(nzb, tituloPedido)) {
                    is NzbParser.EscolhaDePacote.Ok -> return Nzb(nzb.name, listOf(esc.arquivo))
                    is NzbParser.EscolhaDePacote.Recusado -> throw IOException(esc.motivo)
                }
            }
            return nzb
        }

        /**
         * Baixa (com cache LRU) o segmento [i] decodificado. Erro lança com
         * motivo.
         *
         * U1 (JOTV 1.0.31, lote v1.54.0) — TROCA DE CÓPIA no MEIO do vídeo:
         * artigo que caiu do provedor, CRC32 do yEnc que não bate, artigo truncado ou parte faltando
         * num NZB pode existir na cópia de outro indexador (outro upload,
         * outros message-ids). A cópia só serve se o arquivo tem o MESMO
         * tamanho — os offsets do Range do player continuam batendo e o
         * servidor local segue do mesmo ponto, sem o player saber.
         */
        fun segment(i: Int): ByteArray {
            var copiasTentadas = 0
            while (true) {
                val f = resolve().singleFile ?: throw IOException("NZB do release não tem arquivo único")
                synchronized(cache) { cache[i]?.let { return it } }
                // Conexão livre: a que ninguém estiver usando (round-robin pelo índice).
                val idx = (i % 2 + 2) % 2
                var trocarCopia = false
                synchronized(connLocks[idx]) {
                synchronized(cache) { cache[i]?.let { return it } } // duplo-cheque pós espera
                lastUse = System.currentTimeMillis()
                var data: ByteArray? = null
                try {
                    // U2 (item 6, lote v1.54.0): o artigo passa pelo provedor
                    // PRINCIPAL (com retentativa em conexão nova quando a
                    // conexão cai no meio do artigo) e, falhando, pelo
                    // provedor de RESERVA — ver [baixarComReserva].
                    data = baixarComReserva(idx, i, f)
                } catch (e: Exception) {
                    // U1: erro de artigo/NZB (não de provedor) com cópia de
                    // outro indexador disponível e do mesmo tamanho = troca e
                    // refaz o segmento (o while lê o NZB novo no resolve()).
                    val valeTrocar = copiasTentadas < 3 &&
                        UsenetIndexers.erroQueValeTrocarDeCopia(e.message.orEmpty()) &&
                        trocarParaProximaCopia(f.size)
                    if (valeTrocar) {
                        copiasTentadas++
                        trocarCopia = true // o continue acontece FORA do synchronized
                    } else {
                        throw e
                    }
                }
                if (!trocarCopia) {
                    val d = data ?: throw IOException("Segmento ${i + 1} veio vazio da Usenet")
                    // JOTV 1.0.29 (N3, lote v1.53.0): o 1º segmento decide pelo
                    // CONTEÚDO. Um NZB de arquivo único com nome .rar pode ser
                    // um vídeo com nome embaralhado (indexador erra) — e um com
                    // nome de vídeo pode ser um RAR. Só se recusa com a
                    // assinatura real na mão (nunca GBs baixados à toa: é o
                    // 1º artigo, ~750 KB).
                    if (i == 0) {
                        when (NzbParser.rarKindOf(d)) {
                            NzbParser.RarKind.RAR -> throw IOException(
                                "O arquivo é um RAR (reconhecido pelo conteúdo) — RAR comprimido ou com senha não toca (mesma limitação do JOTV)",
                            )
                            NzbParser.RarKind.TRUNCATED -> throw IOException(
                                "Cabeçalho de RAR cortado — volume incompleto na Usenet",
                            )
                            NzbParser.RarKind.NONE -> Unit // é vídeo (ou outro mídia): toca, mesmo com nome .rar
                        }
                    }
                    synchronized(cache) { cache[i] = d }
                    return d
                }
                }
                if (trocarCopia) continue
            }
        }

        /**
         * Passa o job para a próxima cópia (NZB de outro indexador), só se
         * o arquivo dela tem o MESMO tamanho do atual (senão os offsets do
         * Range não batem e a cópia não serve). true = trocou.
         */
        private fun trocarParaProximaCopia(tamanhoAtual: Long): Boolean {
            while (true) {
                val proxima = synchronized(this@Job) {
                    val p = copiasRestantes.firstOrNull() ?: return false
                    copiasRestantes = copiasRestantes.drop(1)
                    p
                }
                val parsed = try {
                    // Cópia de reserva baixa pelo id (não leva link na URL — ver resolverNzbDe).
                    resolverNzbDe(proxima.first, proxima.second, "")
                } catch (e: Exception) {
                    continue
                }
                val outro = parsed.singleFile ?: continue
                if (outro.size != tamanhoAtual) continue
                nzb = parsed
                return true
            }
        }

        /** Conexões do PROVEDOR DE RESERVA (2 slots, como o principal). */
        private val connsReserva = arrayOfNulls<NntpClient>(2)

        /**
         * U2 (JOTV 1.0.31 item 6, lote v1.54.0): baixa o artigo [i] com as
         * duas redes de segurança do JOTV 1.0.31:
         *  1. provedor PRINCIPAL: conexão que cai NO MEIO de um artigo
         *     (queda, timeout, sessão derrubada) é TENTADA DE NOVO numa
         *     conexão nova antes de a fonte falhar;
         *  2. provedor de RESERVA (se cadastrado): artigo que faltou, veio
         *     com CRC errado ou truncado é pedido ao segundo provedor
         *     (outros retentions, outros artigos perdidos).
         * Sobe o erro do lado que falhou por ÚLTIMO: no caminho de CONEXÃO o
         * erro da RESERVA sobe sem embrulho (deixa a troca de cópia ver um
         * erro de artigo da reserva); no caminho de ARTIGO o erro do
         * PRINCIPAL sobe (`throw e`) — é o que a folha/troca de cópia
         * conhecem.
         */
        private fun baixarComReserva(idx: Int, i: Int, f: NzbFile): ByteArray {
            try {
                return pedirArtigo(idx, false, i, f)
            } catch (e: Exception) {
                if (erroDeConexaoDeArtigo(e.message.orEmpty())) {
                    // Queda de conexão: retenta no MESMO provedor com conexão nova.
                    try {
                        return pedirArtigo(idx, false, i, f)
                    } catch (e2: Exception) {
                        if (!cfg.backupOk) throw e2
                        return pedirArtigo(idx, true, i, f)
                    }
                }
                // Erro do ARTIGO (fora do ar/CRC/truncado): prova o reserva.
                if (!cfg.backupOk) throw e
                return try {
                    pedirArtigo(idx, true, i, f)
                } catch (e2: Exception) {
                    // Os dois provedores não têm o artigo — sobe o erro do
                    // principal (o que a troca de cópia conhece).
                    throw e
                }
            }
        }

        /** Pede 1 artigo (conexão do slot criada sob demanda). Falha fecha a conexão do slot. */
        private fun pedirArtigo(idx: Int, reserva: Boolean, i: Int, f: NzbFile): ByteArray {
            val slot = if (reserva) connsReserva else conns
            val c = slot[idx] ?: criarConexao(reserva).also { client ->
                client.connect()
                slot[idx] = client
            }
            return try {
                val seg = f.segments[i]
                val raw = c.body(seg.msgId, seg.group)
                val out = ByteArrayOutputStream(seg.bytes.toInt().coerceAtLeast(1024))
                Yenc.decode(raw.inputStream(), out)
                val dados = out.toByteArray()
                if (dados.size.toLong() != seg.bytes) {
                    throw IOException("Segmento ${i + 1}/${f.segments.size} veio com ${dados.size} bytes (esperado ${seg.bytes})")
                }
                dados
            } catch (e: Exception) {
                // Conexão quebrada não reaproveita estado: fecha p/ reconectar na próxima.
                runCatching { c.close() }
                slot[idx] = null
                throw e
            }
        }

        private fun criarConexao(reserva: Boolean): NntpClient =
            if (reserva) {
                NntpClient(cfg.backupHost, cfg.backupPort, cfg.backupSsl, cfg.backupUser, cfg.backupPass, cfg.userAgent)
            } else {
                NntpClient(cfg.host, cfg.port, cfg.ssl, cfg.user, cfg.pass, cfg.userAgent)
            }

        fun closeAll() {
            conns.forEach { runCatching { it?.close() } }
            for (i in conns.indices) conns[i] = null
            connsReserva.forEach { runCatching { it?.close() } }
            for (i in connsReserva.indices) connsReserva[i] = null
            synchronized(cache) { cache.clear() }
        }
    }

    private val jobs = ConcurrentHashMap<String, Job>()

    fun hasReaders(): Boolean = jobs.values.any { it.readers.get() > 0 }

    fun closeAll() {
        jobs.values.forEach { it.closeAll() }
    }

    fun updateConfig(c: Usenet.Config) {
        if (c.host != cfg.host || c.port != cfg.port || c.ssl != cfg.ssl || c.user != cfg.user || c.pass != cfg.pass ||
            c.backupHost != cfg.backupHost || c.backupPort != cfg.backupPort || c.backupSsl != cfg.backupSsl ||
            c.backupUser != cfg.backupUser || c.backupPass != cfg.backupPass
        ) {
            // Provedor mudou: conexões abertas não valem mais.
            closeAll()
            jobs.clear()
        }
        cfg = c
    }

    fun idleSweep() {
        val now = System.currentTimeMillis()
        jobs.entries.removeIf { (_, j) ->
            j.readers.get() == 0 && now - j.lastUse > 10 * 60_000L
        }
    }

    private fun idOf(nntpUrl: String): String? {
        // nntp://nzb/<id>?t=…&s=…
        val path = nntpUrl.removePrefix("nntp://nzb/").substringBefore('?')
        return path.takeIf { it.isNotBlank() }
    }

    private fun jobId(nntpUrl: String): String =
        MessageDigest.getInstance("SHA-256").digest(idOf(nntpUrl)?.toByteArray() ?: ByteArray(0))
            .joinToString("") { "%02x".format(it) }.take(24)

    /** URL local que o player abre no lugar do nntp://… (o NZB é buscado no 1º pedido). */
    fun playUrl(nntpUrl: String): String {
        if (!nntpUrl.startsWith("nntp://nzb/")) return nntpUrl
        val jid = jobId(nntpUrl)
        jobs.computeIfAbsent(jid) {
            Job(
                idOf(nntpUrl).orEmpty(),
                UsenetIndexers.tituloFromUrl(nntpUrl),
                UsenetIndexers.baseFromUrl(nntpUrl),
                UsenetIndexers.copiesFromUrl(nntpUrl),
                UsenetIndexers.linkFromUrl(nntpUrl),
            )
        }
        ensureServer()
        return "http://127.0.0.1:${server?.listeningPort ?: 0}/$token/$jid?u=" + URLEncoder.encode(nntpUrl, "UTF-8")
    }

    private fun ensureServer(): Server = server ?: synchronized(lock) {
        server ?: Server().also { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true); server = it }
    }

    private inner class Server : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(s: IHTTPSession): Response {
            val seg = s.uri.trim('/').split('/')
            if (seg.size != 2 || seg[0] != token) return text(Response.Status.FORBIDDEN)
            val job = jobs[seg[1]] ?: return text(Response.Status.NOT_FOUND, "Job da Usenet não existe mais")
            val f = try { job.resolve().singleFile!! } catch (e: Exception) {
                return text(Response.Status.SERVICE_UNAVAILABLE, e.message.orEmpty().ifBlank { "NZB indisponível" })
            }
            val range = s.headers["range"]?.takeIf { it.startsWith("bytes=") }
            var start = 0L
            var end = f.size - 1
            if (range != null) {
                val r = range.removePrefix("bytes=").substringBefore(',').trim()
                val from = r.substringBefore('-')
                val to = r.substringAfter('-', "")
                if (from.isEmpty()) start = (f.size - (to.toLongOrNull() ?: 0L)).coerceAtLeast(0L)
                else {
                    start = from.toLongOrNull() ?: 0L
                    to.toLongOrNull()?.let { end = minOf(it, f.size - 1) }
                }
            }
            if (start >= f.size || start > end) {
                return text(Response.Status.RANGE_NOT_SATISFIABLE).apply { addHeader("Content-Range", "bytes */${f.size}") }
            }
            val partial = range != null
            job.readers.incrementAndGet()
            return newFixedLengthResponse(
                if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                mime(f.name), SegmentStream(job, f, start, end), end - start + 1,
            ).apply {
                addHeader("Accept-Ranges", "bytes")
                if (partial) addHeader("Content-Range", "bytes $start-$end/${f.size}")
            }
        }

        private fun text(st: Response.Status, msg: String = "") = newFixedLengthResponse(st, MIME_PLAINTEXT, msg)
    }

    /** Stream que anda pelos segmentos do NZB entre [start] e [end]. */
    private class SegmentStream(
        private val job: Job,
        private val f: NzbFile,
        private var start: Long,
        private val end: Long,
    ) : InputStream() {
        private var segIdx = f.segmentAt(start)
        private var segData: ByteArray? = null
        private var posInSeg = (start - f.starts[segIdx]).toInt()

        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, off: Int, len: Int): Int {
            if (start > end) return -1
            var written = 0
            while (written < len && start <= end) {
                var data = segData
                if (data == null) {
                    try {
                        data = job.segment(segIdx)
                    } catch (e: Exception) {
                        throw IOException(e.message.orEmpty().ifBlank { "Falha ao baixar artigo da Usenet" }, e)
                    }
                    segData = data
                    posInSeg = (start - f.starts[segIdx]).toInt()
                }
                val segEnd = f.starts[segIdx] + f.segments[segIdx].bytes
                val remainingInSeg = (segEnd - start).toInt()
                val n = minOf(len - written, remainingInSeg, (end - start + 1).toInt())
                System.arraycopy(data, posInSeg, buffer, off + written, n)
                written += n; start += n; posInSeg += n
                if (posInSeg >= data.size || start > end) {
                    segIdx++; segData = null; posInSeg = 0
                }
            }
            return if (written == 0) -1 else written
        }

        override fun close() {
            job.readers.decrementAndGet()
            job.lastUse = System.currentTimeMillis()
            super.close()
        }
    }

    private fun mime(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v", "mov" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }
}
