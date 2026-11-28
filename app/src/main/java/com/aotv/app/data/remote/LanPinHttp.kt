package com.aotv.app.data.remote

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response

/**
 * Ponte entre o [LanPinGuard] e o NanoHTTPD 2.3.1: monta as respostas de erro
 * dos servidores da LAN (controle remoto, backup por Wi-Fi e chaves por QR).
 */

/**
 * HTTP 429. Não dependemos de `Response.Status.TOO_MANY_REQUESTS`: o enum do
 * NanoHTTPD 2.3.1 não é garantido ter esse código. A descrição leva o número,
 * porque é exatamente o que o NanoHTTPD escreve na linha de status (`HTTP/1.1 429 ...`).
 */
private object TooManyRequestsStatus : Response.IStatus {
    override fun getDescription(): String = "429 Too Many Requests"
    override fun getRequestStatus(): Int = 429
}

/** Resposta 429 de bloqueio por tentativas de PIN (com `Retry-After` quando é só uma espera). */
internal fun LanPinGuard.lockedResponse(): Response {
    val wait = retryAfterSeconds()
    val message = if (wait > 0) {
        "Muitas tentativas de PIN. Aguarde $wait s e tente de novo."
    } else {
        "Muitas tentativas de PIN. Feche e abra a tela no outro aparelho para gerar um PIN novo."
    }
    val response = NanoHTTPD.newFixedLengthResponse(TooManyRequestsStatus, NanoHTTPD.MIME_PLAINTEXT, message)
    if (wait > 0) response.addHeader("Retry-After", wait.toString())
    return response
}

/**
 * Confere o PIN recebido. Devolve null quando está certo; senão a resposta de
 * erro pronta: 429 (em espera/travado) ou 403 com [wrongMessage] (errado ou ausente).
 */
internal fun LanPinGuard.rejection(candidate: String?, wrongMessage: String): Response? =
    when (check(candidate)) {
        LanPinGuard.Verdict.OK -> null
        LanPinGuard.Verdict.LOCKED -> lockedResponse()
        LanPinGuard.Verdict.WRONG, LanPinGuard.Verdict.MISSING ->
            NanoHTTPD.newFixedLengthResponse(Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, wrongMessage)
    }

/**
 * Mensagem p/ o código HTTP de erro devolvido pelo outro aparelho (lado cliente):
 * 403 = PIN errado, 429 = bloqueado por tentativas.
 */
internal fun lanErrorMessage(code: Int): String = when (code) {
    403 -> "PIN inválido."
    429 -> "Muitas tentativas de PIN. Aguarde 1 minuto ou feche e abra a tela no outro aparelho."
    else -> "O outro aparelho respondeu $code."
}
