package com.aotv.app.ui.live

/**
 * OwnTV item 22 (lote v1.54.0) — renomeação em MASSA de categorias (grupos)
 * com regras e a limpeza automática. Puro (sem Android) p/ testar sem rede
 * nem aparelho.
 *
 * As regras vêm da evidência OwnTV: `settings_bulk_rename_action_add`/
 * `settings_bulk_rename_action_remove` ("Adicionar"/"Remover") e a mensagem
 * `settings_bulk_rename_add_single_value_error` ("'Adicionar' exige
 * exatamente um valor — os pontos e vírgulas são usados nas regras de
 * Remover."). Decisões de porte documentadas:
 * - **Adicionar** toma o valor como PREFIXO do nome ("BR | " + nome) — é o
 *   uso típico (marcar o país/provedor na frente) e o espelho do Remover.
 * - **Remover** aceita VÁRIOS valores separados por ";" (por isso o
 *   "exatamente um valor" do erro do Adicionar): cada valor sai do nome,
 *   e os separadores que ficarem órfãos ("BR |  | X") são arrumados.
 * - A limpeza automática (`settings_bulk_rename_auto_cleanup`, AutoLabel
 *   COUNTRY_PROVIDER/EMOJI_SYMBOLS/QUALITY_CODEC) tira de uma vez: prefixo
 *   de país/provedor ("BR | "), emoji e símbolos decorativos, e fichas de
 *   qualidade/codec ("HD", "FHD", "SD", "4K", "H265", "HEVC", "VIP"…).
 */
object BulkRename {

    /** Ação de uma regra: [ADD] põe o valor na frente; [REMOVE] tira do nome. */
    enum class Action { ADD, REMOVE }

    /** Uma regra da renomeação em massa. [value] cru — o ";" só vale p/ [REMOVE]. */
    data class Rule(val action: Action, val value: String)

    /** Mensagem exata da evidência OwnTV p/ o erro do Adicionar. */
    const val ERRO_ADD_UM_VALOR = "'Adicionar' exige exatamente um valor — os pontos e vírgulas são usados nas regras de Remover."

    /**
     * Valida a regra: [Action.ADD] exige exatamente um valor — sem ";" e não
     * vazia. [Action.REMOVE] aceita vários separados por ";". null = válida.
     */
    fun validarRegra(r: Rule): String? = when (r.action) {
        Action.ADD -> when {
            r.value.isBlank() -> ERRO_ADD_UM_VALOR
            r.value.contains(';') -> ERRO_ADD_UM_VALOR
            else -> null
        }
        Action.REMOVE ->
            if (r.value.split(';').all { it.isBlank() }) "A regra de 'Remover' precisa de pelo menos um valor."
            else null
    }

    /** Fichas de qualidade/codec que a limpeza automática tira do nome. */
    private val FICHAS_QUALIDADE = listOf(
        "HD", "FHD", "UHD", "SD", "4K", "8K", "H265", "H264", "HEVC", "AVC",
        "SDR", "HDR", "VIP", "4K HDR", "FULL HD", "ULTRA HD",
    )

    /** Separador no começo do nome (usado pelo [arrumar]). */
    private val SEPARADORES = Regex("^\\s*[|:\\-•·]\\s*")

    /** Emoji e símbolos decorativos (fora de letra/número/pontuação comum). */
    // (o "|" entra na lista de permitidos: é Sm — símbolo matemático, fora de 
    // \p{P} — e é o separador do prefixo de país, que o passo de baixo precisa ver)
    private val EMOJI = Regex("[^\\p{L}\\p{N}\\p{P}\\p{Zs}|]")

    /**
     * Aplica UMA regra ao nome. [Action.ADD] põe o valor como prefixo
     * ("valor nome"); [Action.REMOVE] tira cada valor (separado por ";",
     * sem ligar p/ maiúscula) e arruma os separadores órfãos.
     */
    fun aplicarRegra(nome: String, regra: Rule): String = when (regra.action) {
        Action.ADD -> {
            val v = regra.value.trim()
            val t = nome.trim()
            if (v.isEmpty() || t.isEmpty()) t
            // Já tem o prefixo? Não duplica.
            else if (t.startsWith(v, ignoreCase = true)) t
            else "$v $t"
        }
        Action.REMOVE -> {
            var t = nome
            regra.value.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { alvo ->
                t = t.replace(alvo, "", ignoreCase = true)
            }
            arrumar(t)
        }
    }

    /** Aplica as regras NA ORDEM ao nome. */
    fun aplicarRegras(nome: String, regras: List<Rule>): String =
        regras.fold(nome.trim()) { acc, r -> aplicarRegra(acc, r) }

    /** Prefixo de país/provedor no começo (a mesma noção do cleanGroupName da Live). */
    private val PREFIXO_PAIS = Regex("^[A-Za-z]{2,3}\\s*[|:-]\\s*")

    /**
     * Limpeza automática: tira emoji/símbolos, fichas de qualidade/codec
     * (palavra inteira, sem ligar p/ maiúscula) e o prefixo de país/
     * provedor, e arruma separadores e espaços.
     */
    fun limpezaAutomatica(nome: String): String {
        var t = nome.trim()
        // Emoji/símbolos primeiro (não são palavra, não confundem o corte de fichas).
        t = t.replace(EMOJI, " ")
        // Fichas de qualidade/codec — palavra inteira. Mais longa primeiro
        // ("FULL HD" antes de "HD", senão sobra o "FULL" órfão).
        FICHAS_QUALIDADE.sortedByDescending { it.length }.forEach { q ->
            t = t.replace(Regex("\\b${Regex.escape(q)}\\b", RegexOption.IGNORE_CASE), " ")
        }
        // A limpeza de emoji deixa espaço no começo (a bandeira vira
        // espaços) e o corte das fichas também pode ("HD Filmes") — o
        // PREFIXO_PAIS é ancorado no ^, então corta as pontas antes.
        t = t.trim()
        // Prefixo de país/provedor no começo — repete p/ dois níveis
        // ("US - | Sports" perde "US - " e depois o "| ").
        repeat(2) { t = t.replace(PREFIXO_PAIS, "") }
        return arrumar(t)
    }

    /** Arruma o nome: separadores órfãos, espaços duplicados e pontas. */
    fun arrumar(nome: String): String = nome
        .replace(Regex("\\s*[|:]\\s*(\\||:)\\s*"), " ")
        .replace(SEPARADORES, "")
        .replace(Regex("\\s{2,}"), " ")
        .replace(Regex("\\s*[|:]\\s*$"), "")
        .trim()

    // ── Exibição e ordem dos grupos (aplicação das personalizações) ──

    /**
     * Nome de exibição do grupo: o nome custom quando existe (e não é igual
     * ao original), senão o original.
     */
    fun nomeExibido(original: String, custom: Map<String, String>): String =
        custom[original.trim()]?.takeIf { it.isNotBlank() && it != original.trim() } ?: original

    /**
     * Ordena os grupos: primeiro os que estão na lista de ordem (na ordem
     * dela), depois os que faltam na ordem natural de [nomes]. Estável.
     */
    fun ordenarGrupos(nomes: List<String>, ordem: List<String>): List<String> {
        val idx = ordem.withIndex().associate { it.value to it.index }
        return nomes.sortedWith(compareBy({ idx[it] ?: Int.MAX_VALUE }, { nomes.indexOf(it) }))
    }
}
