// ─── data/usenet/NntpHost.kt (lote 10, v1.54.0 — JOTV 1.0.33 item 12) ───
// Endereço do provedor NNTP colado com `https://` passa a funcionar: o app
// guarda SÓ o domínio, sem esquema, caminho, usuário ou porta — e isso vale
// também para quem já tinha salvo o endereço assim (a LEITURA normaliza,
// então o valor antigo migra sem precisar salvar de novo).
//
// Antes: o campo "Host do provedor NNTP" era salvo com um .trim() só
// (SettingsPages) e o NntpClient usava o valor cru no InetSocketAddress —
// colar `https://news.provedor.com:563/caminho` dava erro de DNS
// ("Provedor Usenet: host ... não existe").
package com.aotv.app.data.usenet

object NntpHost {

    /** Esquema colado na frente (`https://`, `nntp://`…) — os dois regexes são os mesmos do JOTV 1.0.33. */
    private val SCHEME_RE = Regex("^[A-Za-z][A-Za-z0-9+.\\-]*://")

    /**
     * `host:porta` no fim do endereço — só corta quando o depois do `:` é
     * numérico (1 a 5 dígitos), para não partir um IPv6 literal (que tem `:`).
     */
    private val HOST_PORT_RE = Regex("^([^:]+):\\d{1,5}$")

    /**
     * Domínio puro a partir do que o usuário colou. Entrada em branco volta
     * em branco (sem inventar valor). Passos, na ordem:
     * 1. tira espaços das pontas;
     * 2. tira o esquema (`https://news…` → `news…`);
     * 3. corta o caminho (`news…/caminho` → `news…`) e o `usuario:senha@`
     *    colado antes do host;
     * 4. tira a porta (`news…:563` → `news…`) — só quando é numérica.
     */
    fun normalizar(raw: String): String {
        var s = raw.trim()
        if (s.isBlank()) return ""
        s = s.replace(SCHEME_RE, "")
        val slash = s.indexOf('/')
        if (slash >= 0) s = s.substring(0, slash)
        val at = s.lastIndexOf('@')
        if (at >= 0) s = s.substring(at + 1)
        val m = HOST_PORT_RE.find(s)
        if (m != null) s = m.groupValues[1]
        return s.trim()
    }
}
