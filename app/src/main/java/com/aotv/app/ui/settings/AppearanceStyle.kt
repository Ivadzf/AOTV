package com.aotv.app.ui.settings

/**
 * Motores puros do Lote 18 (OwnTV itens 30/31/33/34/35 — Aparência).
 *
 * Toda a decisão de aparência nova mora aqui, em funções e dados puros,
 * testáveis fora do Android (mesmo padrão de AutoSkipTypes, DebridNameTemplate
 * e BulkRename). As telas leem as prefs (ver PlatformPrefs — bloco "Lote 18,
 * v1.54.1") e chamam estes helpers; nenhum valor é inventado: chave
 * desconhecida, vazio ou fora da faixa volta ao padrão de sempre (o
 * comportamento de antes do lote).
 */

// ── Item 30 — Fonte da interface ────────────────────────────────────────────

/**
 * Uma fonte da interface. [id] é o valor guardado na pref; [googleFontName]
 * é o nome na Google Fonts (downloadable — NADA é embutido no APK, o custo
 * de peso é zero e a fonte que falha volta ao Padrão sozinha, comportamento
 * do androidx ui-text-google-fonts). `padrao` = a Plus Jakarta Sans local
 * (R.font.plus_jakarta_sans, a fonte de sempre) e `mono` = a monoespaçada do
 * sistema (sem download).
 */
data class UiFontChoice(val id: String, val label: String, val googleFontName: String?) {
    companion object {
        val PADRAO = UiFontChoice("padrao", "Padrão (Plus Jakarta Sans)", null)
        val MONO = UiFontChoice("mono", "Monoespaçada", null)

        /** As fontes do OwnTV, na ordem do seletor. */
        val ALL = listOf(
            PADRAO,
            UiFontChoice("lora", "Lora", "Lora"),
            UiFontChoice("playfair", "Playfair Display", "Playfair Display"),
            UiFontChoice("poppins", "Poppins", "Poppins"),
            UiFontChoice("dancing", "Dancing Script", "Dancing Script"),
            MONO,
        )

        /** Fonte pelo id salvo; id desconhecido (ou vazio) volta ao Padrão. */
        fun fromId(raw: String?): UiFontChoice =
            ALL.firstOrNull { it.id == raw?.trim() } ?: PADRAO

        /** Próxima fonte da lista, ciclando (toque na linha das Configurações). */
        fun next(current: String): UiFontChoice {
            val i = ALL.indexOfFirst { it.id == current }
            return ALL[(i + 1).coerceAtLeast(0) % ALL.size]
        }
    }
}

/** Tamanhos da fonte da interface, em % (o OwnTV mede em %). */
object UiFontPercent {
    /** Faixa válida. */
    const val MIN = 80
    const val MAX = 130
    const val DEFAULT = 100

    /** Presets do seletor (%). */
    val ALL = listOf(80, 90, 100, 110, 120, 130)

    /** Valor dentro da faixa; null/inválido volta a 100. */
    fun clamp(raw: Int?): Int = (raw ?: DEFAULT).coerceIn(MIN, MAX)

    /** Próximo preset, ciclando; valor fora da lista volta ao primeiro ≥ valor. */
    fun next(current: Int): Int {
        val i = ALL.indexOfFirst { it == current }
        return ALL[((i + 1).coerceAtLeast(0)) % ALL.size]
    }
}

// ── Item 31 — Navegação fixa/flutuante + tamanhos ───────────────────────────

/** Estilo da pílula de navegação do celular. */
enum class NavStyle(val key: String, val label: String, val description: String) {
    /** Como sempre: o conteúdo abre espaço para a pílula. */
    DOCKED("docked", "Fixa", "Sempre na tela; o conteúdo abre espaço."),

    /** Sobre o conteúdo: sem reserva de espaço (a pílula cobre a borda de baixo). */
    FLOATING("floating", "Flutuante", "Sobre o conteúdo, sem abrir espaço."),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido (ou vazio) volta à Fixa (comportamento de antes). */
        fun fromKey(raw: String?): NavStyle = entries.firstOrNull { it.key == raw?.trim() } ?: DOCKED

        /** Alterna Fixa ↔ Flutuante. */
        fun next(current: String): NavStyle = if (fromKey(current) == DOCKED) FLOATING else DOCKED
    }
}

/** Tamanho da pílula (altura do item, ícone e rótulo). */
enum class NavSize(val key: String, val label: String, val itemHeightDp: Int, val iconDp: Int) {
    COMPACT("compact", "Compacto", 48, 20),
    NORMAL("normal", "Normal", 56, 24),
    WIDE("wide", "Largo", 64, 28),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Normal (o de sempre). */
        fun fromKey(raw: String?): NavSize = entries.firstOrNull { it.key == raw?.trim() } ?: NORMAL

        /** Próximo tamanho, ciclando. */
        fun next(current: String): NavSize {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }
    }
}

/** Comprimento da pílula na largura da tela. */
enum class NavLength(val key: String, val label: String, val widthFraction: Float, val maxWidthDp: Int) {
    /** Ajustado ao conteúdo (as abas): largura mínima para caberem os itens. */
    FIT("fit", "Ajustado", 0.72f, 480),

    /** Como sempre: 94% da largura (máx. 560dp). */
    FULL("full", "Toda a largura", 0.94f, 560),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Toda a largura (o de sempre). */
        fun fromKey(raw: String?): NavLength = entries.firstOrNull { it.key == raw?.trim() } ?: FULL

        /** Alterna Ajustado ↔ Toda a largura. */
        fun next(current: String): NavLength = if (fromKey(current) == FULL) FIT else FULL
    }
}

/** Menu dinâmico/estático: quando a pílula some e volta. */
enum class NavMenuMode(val key: String, val label: String, val description: String) {
    /** Some no teclado e no player em tela cheia (o comportamento de sempre, generalizado). */
    DYNAMIC("dynamic", "Dinâmico", "Some quando o teclado abre e no player em tela cheia."),

    /** Sempre visível (menos no player em tela cheia, onde nada sobrevive). */
    STATIC("static", "Estático", "Sempre visível, mesmo com o teclado aberto."),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Dinâmico (o de sempre). */
        fun fromKey(raw: String?): NavMenuMode = entries.firstOrNull { it.key == raw?.trim() } ?: DYNAMIC

        /** Alterna Dinâmico ↔ Estático. */
        fun next(current: String): NavMenuMode = if (fromKey(current) == DYNAMIC) STATIC else DYNAMIC
    }
}

// ── Item 33 — Destaque de foco (cor + espessura) ────────────────────────────

/** Estilo do anel de foco do D-pad (LivePlayerScreen e vocabulário da TV). */
object FocusRingStyle {
    /** Faixa da espessura, em dp. */
    const val MIN_DP = 1
    const val MAX_DP = 8
    const val DEFAULT_DP = 2

    /** Cores de preset do anel (ARGB opaco). O padrão do app é o tema (hex ""). */
    val PRESETS: List<Pair<String, String>> = listOf(
        "" to "Do tema",
        "#FFFFFF" to "Branco",
        "#00C2B8" to "Turquesa",
        "#F5F7F8" to "Gelo",
        "#F4CC75" to "Âmbar",
        "#7DD3FC" to "Celeste",
    )

    /** Espessura dentro da faixa; null/inválido volta a 2 dp (o de sempre). */
    fun clampThickness(raw: Int?): Int = (raw ?: DEFAULT_DP).coerceIn(MIN_DP, MAX_DP)

    /** Próxima espessura, ciclando dentro da faixa. */
    fun nextThickness(current: Int): Int = if (current >= MAX_DP) MIN_DP else current + 1

    /** Rótulo da cor ("Do tema" quando o hex salvo não casa com preset algum). */
    fun colorLabel(hex: String): String =
        PRESETS.firstOrNull { it.first == hex }?.second ?: "Personalizada"

    /** Próxima cor de preset, ciclando (o último volta ao Do tema). */
    fun nextColor(current: String): String {
        val i = PRESETS.indexOfFirst { it.first == current }
        return PRESETS[((i + 1).coerceAtLeast(0)) % PRESETS.size].first
    }
}

// ── Item 34 — Vidro: opacidade + brilho ambiente ────────────────────────────

/** Opacidade do vidro fosco (o alfa do fundo translúcido). */
object GlassOpacity {
    /** Faixa válida. Menos que 0,2 o texto some; mais que 0,95 não é vidro. */
    const val MIN = 0.30f
    const val MAX = 0.95f
    const val DEFAULT = 0.78f

    /** Presets do seletor. */
    val ALL = listOf(0.40f, 0.50f, 0.65f, 0.78f, 0.90f)

    /** Valor dentro da faixa; null/inválido volta a 0,78 (o de sempre). */
    fun clamp(raw: Float?): Float = (raw ?: DEFAULT).coerceIn(MIN, MAX)

    /** Próximo preset, ciclando. */
    fun next(current: Float): Float {
        val i = ALL.indexOfFirst { it == current }
        return ALL[((i + 1).coerceAtLeast(0)) % ALL.size]
    }
}

/** Brilho ambiente da cor de destaque. */
enum class AmbientGlow(val key: String, val label: String, val description: String) {
    OFF("off", "Desligado", "Sem brilho ambiente."),
    ON("on", "Fixo", "Brilho suave da cor de destaque no alto da tela."),
    PULSE("pulse", "Pulsante", "Brilho que respira devagar (4 s por ciclo)."),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Desligado. */
        fun fromKey(raw: String?): AmbientGlow = entries.firstOrNull { it.key == raw?.trim() } ?: OFF

        /** Próximo modo, ciclando. */
        fun next(current: String): AmbientGlow {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }

        /** Período da pulsação, em ms (a "respiração" do OwnTV). */
        const val PULSE_MS = 4000

        /** Alfa do brilho (fraco de propósito: é ambiente, não destaque). */
        const val GLOW_ALPHA = 0.10f
    }
}

// ── Item 35 — Minirreprodutor e PiP ─────────────────────────────────────────

/** Estilo do mini player (o pequeno player que aparece ao minimizar). */
enum class MiniStyle(val key: String, val label: String, val description: String) {
    /** Barra encaixada acima da pílula (o comportamento de sempre). */
    DOCKED("docked", "Encaixado", "Barra acima da pílula de navegação."),

    /** Janela pequena num canto da tela, por cima do conteúdo. */
    FLOATING("floating", "Flutuante", "Janela pequena num canto da tela."),

    /** Sem mini player: minimizar para o player e volta do Continuar assistindo. */
    OFF("off", "Desligado", "Sem minirreprodutor: minimizar encerra a sessão."),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Encaixado (o de sempre). */
        fun fromKey(raw: String?): MiniStyle = entries.firstOrNull { it.key == raw?.trim() } ?: DOCKED

        /** Próximo estilo, ciclando. */
        fun next(current: String): MiniStyle {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }
    }
}

/** Tamanho do mini player. */
enum class MiniSize(val key: String, val label: String, val widthDp: Int, val posterDp: Int) {
    SMALL("small", "Pequeno", 200, 40),
    MEDIUM("medium", "Médio", 260, 48),
    LARGE("large", "Grande", 320, 56),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Médio. */
        fun fromKey(raw: String?): MiniSize = entries.firstOrNull { it.key == raw?.trim() } ?: MEDIUM

        /** Próximo tamanho, ciclando. */
        fun next(current: String): MiniSize {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }
    }
}

/** Canto do mini player flutuante. */
enum class MiniCorner(val key: String, val label: String, val alignEnd: Boolean, val top: Boolean) {
    BOTTOM_LEFT("bottom_left", "Canto inferior esquerdo", alignEnd = false, top = false),
    BOTTOM_RIGHT("bottom_right", "Canto inferior direito", alignEnd = true, top = false),
    TOP_LEFT("top_left", "Canto superior esquerdo", alignEnd = false, top = true),
    TOP_RIGHT("top_right", "Canto superior direito", alignEnd = true, top = true),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao inferior esquerdo. */
        fun fromKey(raw: String?): MiniCorner =
            entries.firstOrNull { it.key == raw?.trim() } ?: BOTTOM_LEFT

        /** Próximo canto, girando no sentido horário. */
        fun next(current: String): MiniCorner {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }
    }
}

/** Tamanho da janela do PiP do sistema (o PiP em si é do Android; aqui só a proporção). */
enum class PipSize(val key: String, val label: String, val ratioWide: Float) {
    LARGE("large", "Grande", 1.33f),
    MEDIUM("medium", "Médio", 1.77f),
    SMALL("small", "Pequeno", 2.39f),
    ;

    companion object {
        /** Pelo valor salvo; desconhecido volta ao Médio (16:9, o de sempre). */
        fun fromKey(raw: String?): PipSize = entries.firstOrNull { it.key == raw?.trim() } ?: MEDIUM

        /** Próximo tamanho, ciclando. */
        fun next(current: String): PipSize {
            val i = entries.indexOfFirst { it.key == current }
            return entries[((i + 1).coerceAtLeast(0)) % entries.size]
        }
    }
}
