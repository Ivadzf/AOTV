package com.aotv.app.data.recordings

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.UUID

/**
 * Regras de série (OwnTV item 14, lote v1.54.0) — a tabela `recording_rules`
 * da evidência (`profileId, sourceId, channelId, channelName, title, titleKey,
 * enabled, createdAt`): uma regra por canal + título grava sozinha os
 * episódios futuros de uma série, a partir do guia em disco.
 *
 * Como funciona:
 * - A regra nasce no diálogo de gravação, quando o título da série é
 *   conhecido (fileira "Próximos"/detalhe com série): "Gravar todos os
 *   episódios desta série" cria a regra e aplica na hora.
 * - [aplicar] varre o guia em disco (o MESMO que o [GameScoreWorker] lê:
 *   nomes/URLs nos `ch_*.json`, programas no índice SQLite [com.aotv.app.data.live.EpgDb])
 *   e agenda ([RecordingStore.schedule]) cada programa futuro do canal cujo
 *   título casa com a regra — o título da série vai no `seriesTitle`, então
 *   a gravação cai na pasta da série (Lote 12 — Frente 2).
 * - Idempotente: programa que já tem gravação agendada (mesmo canal + mesmo
 *   início, não cancelada) não é agendado de novo.
 *
 * CASAMENTO (honesto): o EPG do AOTV não marca séries — o título do episódio
 * costuma CONTER o nome da série ("Serie T2 E5 — Nome"). A regra casa por
 * [titleKeyFor] normalizado e o título do programa contém a chave da regra.
 * Repeties com o título exato também casam. Título que não contém o nome da
 * série não casa — sem chute.
 *
 * LIMITES documentados: a regra é do APARELHO (a lista de gravações também é
 * — o arquivo é local e a pasta não viaja), o `profileId` vai registrado como
 * informação de quem criou; o EPG em disco cobre janela de ~3 dias (a mesma
 * do vigia de jogos), então episódios além disso entram quando o guia os
 * trouxer ([aplicar] roda de novo a cada aplicação).
 */
object RecordingRules {

    /** Um programa do guia em disco (só o que o casamento precisa). */
    data class ProgramaGuia(
        val channelId: String,
        val channelName: String,
        val channelUrl: String,
        val channelHeaders: Map<String, String>,
        val title: String,
        val startMs: Long,
        val stopMs: Long,
    ) {
        val titleKey: String get() = titleKeyFor(title)
    }

    /** Chave de título: minúscula, sem acento, só letras/números/espaços (colapsados). */
    fun titleKeyFor(title: String): String {
        val semAcento = Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return semAcento.map { c -> if (c.isLetterOrDigit()) c else ' ' }
            .joinToString("").trim().replace(Regex("\\s+"), " ")
    }

    /** Chave única do lembrete/registro de uma regra (p/ reuso futuro). */
    fun ruleKey(rule: RecordingRule) = "rule:${rule.channelId}:${rule.titleKey}"

    /**
     * Casamento PURO (testável): quais programas do guia a regra agenda
     * agora — canal igual, futuro, título contendo a chave da regra e sem
     * gravação já agendada para o mesmo canal + início (cancelada não conta).
     */
    fun combinar(
        regra: RecordingRule,
        programas: List<ProgramaGuia>,
        existentes: List<ScheduledRecording>,
        now: Long,
    ): List<ProgramaGuia> {
        if (!regra.enabled) return emptyList()
        val chave = regra.titleKey.trim()
        if (regra.channelId.isBlank() || chave.isBlank()) return emptyList()
        val ocupados = existentes
            .filter { it.status != ScheduledRecording.STATUS_CANCELLED }
            .map { it.channelId to it.startMs }
            .toSet()
        return programas.filter { p ->
            p.channelId == regra.channelId &&
                p.startMs > now &&
                p.titleKey.contains(chave) &&
                (p.channelId to p.startMs) !in ocupados
        }
    }

    /**
     * Aplica TODAS as regras ativas ao guia em disco e agenda o que casou.
     * Devolve quantas gravações foram agendadas (0 = nada novo; erros de
     * leitura do guia devolvem 0 — sem guia não há o que casar, sem chute).
     */
    fun aplicar(context: Context): Int {
        val store = RecordingStore(context)
        val rules = store.rules().filter { it.enabled }
        if (rules.isEmpty()) return 0
        val programas = lerGuia(context) ?: return 0
        val now = System.currentTimeMillis()
        var agendadas = 0
        rules.forEach { regra ->
            combinar(regra, programas, store.list(), now).forEach { p ->
                store.schedule(
                    channelId = p.channelId, channelName = p.channelName, channelUrl = p.channelUrl,
                    channelHeaders = p.channelHeaders, programTitle = p.title,
                    startMs = p.startMs, stopMs = p.stopMs, seriesTitle = regra.title,
                )
                agendadas += 1
            }
        }
        return agendadas
    }

    /**
     * Lê o guia em disco: nomes/URLs/cabeçalhos nos `ch_*.json` e programas no
     * [com.aotv.app.data.live.EpgDb] (janela de -48 h a +3 dias, a mesma do
     * vigia de jogos). CÓPIA DECLARADA do leitor do [GameScoreWorker]
     * (AotvWorkers) — o dele é private e só precisa de nome; aqui a URL e os
     * cabeçalhos do canal também vêm, p/ agendar gravação de verdade.
     */
    internal fun lerGuia(context: Context): List<ProgramaGuia>? {
        val dir = java.io.File(context.filesDir, "live")
        val canais = HashMap<String, Triple<String, String, Map<String, String>>>() // id -> (nome, url, headers)
        dir.listFiles()?.filter { it.name.startsWith("ch_") && it.name.endsWith(".json") }?.forEach { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val a = o.getJSONArray("ch")
                (0 until a.length()).forEach { i ->
                    val c = a.optJSONObject(i) ?: return@forEach
                    val id = c.optString("i")
                    val name = c.optString("n")
                    val url = c.optString("u")
                    if (id.isNotBlank() && name.isNotBlank() && url.isNotBlank()) {
                        val h = runCatching { c.optJSONObject("h") }.getOrNull() ?: JSONObject()
                        canais[id] = Triple(
                            name, url,
                            h.keys().asSequence().associateWith { h.optString(it) },
                        )
                    }
                }
            }
        }
        if (canais.isEmpty()) return null
        val now = System.currentTimeMillis()
        val db = com.aotv.app.data.live.EpgDb(context)
        val out = ArrayList<ProgramaGuia>()
        canais.forEach { (id, info) ->
            db.window(id, now - 48 * 3_600_000L, now + 3L * 24 * 3_600_000L).forEach { p ->
                out += ProgramaGuia(
                    channelId = id, channelName = info.first, channelUrl = info.second,
                    channelHeaders = info.third, title = p.title, startMs = p.start, stopMs = p.stop,
                )
            }
        }
        return if (out.isEmpty()) null else out
    }

    /** Cria a regra de série (o diálogo passa série + canal). Devolve a regra criada. */
    fun criarRegra(
        store: RecordingStore,
        profileId: String,
        sourceId: String,
        channelId: String,
        channelName: String,
        seriesTitle: String,
    ): RecordingRule {
        val regra = RecordingRule(
            id = UUID.randomUUID().toString(),
            profileId = profileId, sourceId = sourceId,
            channelId = channelId, channelName = channelName,
            title = seriesTitle.trim(), titleKey = titleKeyFor(seriesTitle),
            createdAt = System.currentTimeMillis(),
        )
        store.addRule(regra)
        return regra
    }
}
