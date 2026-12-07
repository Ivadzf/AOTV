package com.aotv.app.data.debrid

/**
 * CinemaOS 14 (lote v1.54.0) — modelo do nome da fonte debrid.
 *
 * O CinemaOS monta o nome exibido da fonte resolvida pelo debrid a partir de
 * um modelo do usuário com `{placeholders}` e condições. Aqui o modelo se
 * aplica sobre os dados que a folha de fontes JÁ extraiu do rótulo
 * ([com.aotv.app.ui.movies.releaseInfo]/[com.aotv.app.ui.movies.parseSourceLabel]) —
 * o engine não inventa nada: campo sem valor sai do texto final (e a
 * condição `{campo?texto}` só escreve o texto quando o campo tem valor).
 *
 * Placeholders aceitos (ver [AJUDA]): `{servico}` (sigla do debrid em uso,
 * ex. "RD"), `{qualidade}`, `{codec}`, `{audio}`, `{tamanho}`, `{seeds}`,
 * `{origem}` (WEB-DL, BluRay…), `{addon}` (nome do addon da fonte),
 * `{arquivo}` (nome do arquivo, quando o addon informa).
 *
 * Regras:
 * - `{campo}` → o valor do campo; campo vazio ou nome desconhecido → nada.
 * - `{campo?texto}` → `texto` (que pode ter outros placeholders) só quando
 *   o campo TEM valor. Ex.: `{seeds? · {seeds} seeds}`.
 * - `\{` e `\}` escapam as chaves literais.
 * - Modelo em branco → `""` = a tela mantém o nome de sempre (comportamento
 *   atual; a pref nasce vazia).
 *
 * Espaços duplicados que sobram de campos vazios colapsam em um, e o
 * resultado vem aparado — o nome nunca começa com separador órfão.
 */
object DebridNameTemplate {

    /** Campos do modelo, todos opcionais (o que não tem valor some). */
    data class Dados(
        val servico: String = "",
        val qualidade: String = "",
        val codec: String = "",
        val audio: String = "",
        val tamanho: String = "",
        val seeds: String = "",
        val origem: String = "",
        val addon: String = "",
        val arquivo: String = "",
    ) {
        /** Valor de um campo pelo nome; `null` quando o nome não é um campo. */
        fun campo(nome: String): String? = when (nome) {
            "servico" -> servico
            "qualidade" -> qualidade
            "codec" -> codec
            "audio" -> audio
            "tamanho" -> tamanho
            "seeds" -> seeds
            "origem" -> origem
            "addon" -> addon
            "arquivo" -> arquivo
            else -> null
        }
    }

    /** Ajuda exibida no campo das Configurações → Debrid. */
    const val AJUDA: String =
        "Placeholders: {servico} {qualidade} {codec} {audio} {tamanho} {seeds} {origem} {addon} {arquivo}. " +
            "Condição: {seeds? · {seeds} seeds} só escreve o trecho quando o campo tem valor. " +
            "\\{ e \\} escrevem chaves literais. Vazio = nome de sempre."

    /** true quando o nome é um campo conhecido (usado pela validação da tela). */
    fun campoValido(nome: String): Boolean =
        nome in setOf("servico", "qualidade", "codec", "audio", "tamanho", "seeds", "origem", "addon", "arquivo")

    /** Renderiza o modelo. Modelo em branco → `""` (a tela mantém o nome de sempre). */
    fun render(template: String, d: Dados): String {
        if (template.isBlank()) return ""
        val raw = renderBruto(template, d)
        // Pós-limpeza (mesma regra do clean() da folha de fontes): colapsa
        // espaços órfãos ("a  b"), separadores duplicados ("· ·" vira "·") e
        // apara pontas — o nome nunca começa/termina com separador solto.
        // SÓ aqui no topo: dentro de uma condição ({campo?…}) o texto vem
        // como o usuário escreveu — o aparar é da linha inteira.
        return raw
            .replace(Regex(" {2,}"), " ")
            .replace(Regex("\\s*·\\s*(·\\s*)+"), " · ")
            .trim()
            .trim('·', '-', '|', ' ')
            .trim()
    }

    /** O varredor de chaves, SEM o aparar das pontas (o topo faz isso 1x). */
    private fun renderBruto(template: String, d: Dados): String {
        val raw = StringBuilder()
        var i = 0
        val n = template.length
        while (i < n) {
            val c = template[i]
            // Escape: \{ e \} viram chaves literais (a barra some).
            if (c == '\\' && i + 1 < n && (template[i + 1] == '{' || template[i + 1] == '}')) {
                raw.append(template[i + 1]); i += 2; continue
            }
            if (c != '{') { raw.append(c); i++; continue }
            val close = chaveFechamento(template, i)
            // Chave sem par: vira texto literal, sem engolir o resto.
            if (close < 0) { raw.append(c); i++; continue }
            raw.append(renderInner(template.substring(i + 1, close), d))
            i = close + 1
        }
        return raw.toString()
    }

    /** Conteúdo entre chaves: placeholder simples, condição ou desconhecido (sai). */
    private fun renderInner(inner: String, d: Dados): String {
        val q = inner.indexOf('?')
        if (q > 0) {
            val cond = inner.substring(0, q).trim()
            // Só é condição se o prefixo for um campo conhecido; senão é um
            // placeholder desconhecido com "?" no meio — sai.
            val valor = d.campo(cond) ?: return ""
            return if (valor.isBlank()) "" else renderBruto(inner.substring(q + 1), d)
        }
        val nome = inner.trim()
        return d.campo(nome).orEmpty()
    }

    /** Índice do `}` que fecha o `{` em [open], contando chaves aninhadas. -1 se não fecha. */
    private fun chaveFechamento(s: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++ // escapa o próximo caractere (não conta como chave)
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }
}
