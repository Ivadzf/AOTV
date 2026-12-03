package com.aotv.app.data.usenet

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory

/**
 * Cliente NNTP (Frente 4, item 4.1, v1.52.0) — provedor Usenet que o usuário
 * cadastrou em Configurações (host/porta/SSL/usuário/senha; NADA embutido).
 *
 * Só o necessário p/ baixar artigos de um NZB:
 *  - AUTHINFO USER/PASS (prova de identidade do provedor);
 *  - GROUP (selecionar o grupo antes do BODY — alguns provedores exigem);
 *  - BODY \<msgid\> (o artigo binário em yEnc);
 *  - QUIT.
 *
 * Motivo nas falhas (mesmo padrão do item 4.5): DNS não achou / TLS recusado /
 * credencial recusada / artigo ausente / timeout — o texto vai p/ a tela de
 * erro do player, nunca um "falhou (0)" genérico.
 *
 * Um [NntpClient] = uma conexão (o provedor limita conexões por conta; o
 * [UsenetStreamer] usa 2 em paralelo, o mínimo que acelera sem abusar).
 */
class NntpClient(
    private val host: String,
    private val port: Int,
    private val useSsl: Boolean,
    private val user: String,
    private val pass: String,
    private val userAgent: String,
) {
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null

    companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
    }

    class NntpException(msg: String, cause: Throwable? = null) : IOException(msg, cause)

    /** Conecta, negocia TLS (quando pedido) e autentica. Lança [NntpException] com o motivo. */
    fun connect() {
        val s = try {
            val raw = Socket()
            raw.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            raw.soTimeout = READ_TIMEOUT_MS
            if (useSsl) {
                val f = SSLContext.getDefault().socketFactory
                f.createSocket(raw, host, port, true)
            } else raw
        } catch (e: java.net.UnknownHostException) {
            throw NntpException("Provedor Usenet: host \"$host\" não existe (DNS)", e)
        } catch (e: javax.net.ssl.SSLException) {
            throw NntpException("Provedor Usenet: certificado TLS recusado por $host", e)
        } catch (e: SocketTimeoutException) {
            throw NntpException("Provedor Usenet: $host:$port não respondeu em ${CONNECT_TIMEOUT_MS / 1000} s", e)
        } catch (e: java.net.ConnectException) {
            throw NntpException("Provedor Usenet: conexão recusada por $host:$port", e)
        } catch (e: IOException) {
            throw NntpException("Provedor Usenet: sem resposta de $host:$port", e)
        }
        socket = s
        // JOTV 1.0.29 (N6, lote v1.53.0): buffers conforme a memória do aparelho
        // (antes 64/16 KB FIXOS — numa TV com pouco heap p/ o app, o remux
        // pesado fechava o app; aparelho folgado ganha buffer maior).
        input = BufferedInputStream(s.getInputStream(), com.aotv.app.data.usenet.UsenetMemory.readBufferKb() * 1024)
        output = BufferedOutputStream(s.getOutputStream(), com.aotv.app.data.usenet.UsenetMemory.writeBufferKb() * 1024)

        val hello = readStatus()
        if (hello.code !in listOf(200, 201)) throw NntpException("Provedor Usenet: saudação inesperada (${hello.code})")

        // Alguns servidores exigem MODE READER antes do AUTHINFO (perda de 1 pedido só quando recusa).
        if (user.isNotBlank()) {
            send("AUTHINFO USER $user")
            var st = readStatus()
            if (st.code == 381) {
                send("AUTHINFO PASS $pass")
                st = readStatus()
            }
            if (st.code != 281) throw NntpException("Provedor Usenet: usuário ou senha recusados")
        }
    }

    /** Baixa o corpo do artigo (yEnc decodificado). null = artigo não existe no provedor. */
    fun body(msgId: String, group: String): ByteArray {
        val s = socket ?: throw NntpException("Provedor Usenet: desconectado")
        if (group.isNotBlank()) {
            send("GROUP $group")
            val st = readStatus()
            // 411 = grupo inexistente NESTE provedor; tenta sem grupo (alguns não exigem).
            if (st.code != 211) {
                // Provedor não conhece o grupo: os índices globais de msgid
                // costumam aceitar ARTICLE direto — segue sem GROUP.
            }
        }
        send("BODY $msgId")
        val st = readStatus()
        when (st.code) {
            222 -> return readMultilineBody()
            423, 430 -> throw NntpException("Artigo não existe mais no provedor ($msgId)")
            480, 381 -> throw NntpException("Provedor Usenet: autenticação exigida no meio da sessão")
            else -> throw NntpException("Provedor Usenet: resposta inesperada ao pedir artigo (${st.code})")
        }
    }

    fun quit() {
        runCatching {
            send("QUIT")
            readStatus()
        }
        close()
    }

    fun close() {
        runCatching { socket?.close() }
        socket = null; input = null; output = null
    }

    private fun send(cmd: String) {
        val out = output ?: throw NntpException("Provedor Usenet: desconectado")
        out.write((cmd + "\r\n").toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private class Status(val code: Int, val text: String)

    private fun readStatus(): Status {
        val line = readLine() ?: throw NntpException("Provedor Usenet: conexão caiu antes da resposta")
        val code = line.substringBefore(' ').toIntOrNull()
            ?: throw NntpException("Provedor Usenet: resposta ilegível (${line.take(40)})")
        return Status(code, line)
    }

    /**
     * Corpo multi-linha (termina em "." sozinho). Unstuffing de ponto
     * (RFC 3977 §9.4): a linha dot-stuffed "..X" vira ".X" — tira UM ponto
     * de uma linha que começa com DOIS. Correção (v1.52.0, rodada 2): a
     * condição antiga fazia o contrário (tinha o ponto da linha ".X" e
     * mantinha o do "..X"), o yEnc decodificado ganhava bytes e o CRC32/
     * tamanho declarado falhava — praticamente todo artigo era recusado.
     */
    private fun readMultilineBody(): ByteArray {
        val inp = input ?: throw NntpException("Provedor Usenet: desconectado")
        val raw = ByteArrayOutputStream(256 * 1024)
        while (true) {
            val line = readLineRaw(inp) ?: break
            if (line.size == 1 && line[0] == '.'.code.toByte()) break
            var start = 0
            if (line.size >= 2 && line[0] == '.'.code.toByte() && line[1] == '.'.code.toByte()) start = 1
            raw.write(line, start, line.size - start)
            raw.write('\r'.code); raw.write('\n'.code)
        }
        return raw.toByteArray()
    }

    private var pending: ByteArray? = null

    /** Lê uma linha CR-LF do socket sem alocar decoder de chars. */
    private fun readLineRaw(inp: java.io.InputStream): ByteArray? {
        val out = ByteArrayOutputStream(512)
        while (true) {
            val b = inp.read()
            if (b < 0) return if (out.size() > 0) out.toByteArray() else null
            if (b == '\n'.code) return out.toByteArray()
            if (b != '\r'.code) out.write(b)
        }
    }

    private fun readLine(): String? {
        val inp = input ?: return null
        val sb = StringBuilder(80)
        while (true) {
            val b = inp.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
    }
}
