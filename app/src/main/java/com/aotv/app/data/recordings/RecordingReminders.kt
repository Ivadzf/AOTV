package com.aotv.app.data.recordings

import android.content.Context
import com.aotv.app.data.sports.SportsGame
import com.aotv.app.ui.movies.CalendarEntry

/**
 * Lembretes e alertas (Lote 8, v1.18.0; app fechado no Lote 13, v1.23.0).
 *
 * - Lembrete 1 min antes: episódio da fileira "Próximos" ou jogo de esporte
 *   que começa dentro de 1 minuto (ou começou há menos de 1 minuto, caso o
 *   app tenha aberto atrasado — o texto diz "começou agora" nesse caso).
 * - Alerta de jogo: quando um programa de esporte começa (pref
 *   `sports_game_alerts`), na mesma janela de 1 minuto.
 *
 * AGENDAMENTO (Lote 13): [checkDue] continua sendo o caminho com o app
 * aberto (chamado pela Início ao abrir e a cada minuto com ela aberta, ver
 * MoviesHomeScreen), e o [WorkScheduler] agenda o MESMO lembrete no
 * WorkManager p/ disparar com o app fechado (ver [ReminderWorker]). Os dois
 * caminhos usam a MESMA chave ([reminderKeyFor]) e o MESMO registro de
 * "já avisado" no [RecordingStore]: o que já avisou por um caminho não
 * avisa de novo pelo outro. O texto é recalculado na hora de avisar
 * ([reminderTextForEpisode]/[reminderTextForGame]), então um lembrete
 * atrasado pelo Doze diz "começou agora" em vez de mentir "em 1 minuto".
 *
 * Modo privado: lembretes NÃO gravam nada (só leem a lista de episódios e
 * jogos e postam a notificação) — não há scrobble nem registro de assistido
 * aqui. Spoilers: com `calendar_hide_spoilers` ligado e o episódio ainda
 * sem ir ao ar, o lembrete esconde T/E (só diz que um episódio da série
 * começa em X minutos).
 *
 * OwnTV item 15 (lote v1.54.0): a antecedência (pref `reminder_lead_min`,
 * default 1 min) e o modo (`reminder_mode`) vêm das prefs do perfil — o
 * modo é lido NA HORA do disparo. "Só avisar" posta a notificação simples;
 * "Perguntar antes de mudar" e "Mudar" postam a notificação que ABRE O
 * CANAL quando o usuário toca ([PlayChannelDeepLink.pendingIntent]) — o
 * Android não deixa o app tocar sozinho em 2º plano, então o "mudar" vale
 * quando o usuário toca no lembrete (limite documentado). Lembretes MANUAIS
 * do guia ("Lembrar", [ManualReminder]) entram na mesma varredura do
 * [checkDue], com a MESMA antecedência, e são apagados ao avisar.
 */
object RecordingReminders {

    /** Antecedência padrão do lembrete (a pref pode mudar, 1–60 min). */
    const val REMINDER_MS = 60_000L

    /** Chave única do lembrete de um episódio (in-app e worker usam a mesma). */
    fun reminderKeyFor(entry: CalendarEntry) =
        "ep:${entry.tmdbId}:${entry.season}:${entry.episode}:${entry.airDate}"

    /** Chave única do alerta de um jogo (in-app e worker usam a mesma). */
    fun reminderKeyFor(game: SportsGame) = "game:${game.channelId}:${game.startMs}"

    /** "em 1 minuto" / "em 5 minutos" — arredonda p/ cima (0,5 min vira "1"). */
    fun minutosAte(atrasoMs: Long): Int = ((atrasoMs + 59_999) / 60_000L).toInt().coerceAtLeast(1)

    /** "1 minuto" / "N minutos" — singular no 1 (R1 do review do lote 15). */
    fun minutosTexto(minutos: Int): String = if (minutos == 1) "1 minuto" else "$minutos minutos"

    /**
     * Texto do lembrete do episódio no instante [now]. null = fora da janela
     * (±[leadMs], default 1 min) — não há o que avisar.
     */
    fun reminderTextForEpisode(entry: CalendarEntry, hideSpoilers: Boolean, now: Long, leadMs: Long = REMINDER_MS): String? {
        val untilStart = entry.atMs - now
        val startedAgo = now - entry.atMs
        return when {
            untilStart in 0..leadMs -> if (hideSpoilers) {
                "Um episódio de ${entry.title} começa em ${minutosTexto(minutosAte(untilStart))}"
            } else {
                "${entry.title} — ${entry.seLabel} começa em ${minutosTexto(minutosAte(untilStart))}"
            }
            startedAgo in 0..leadMs -> if (hideSpoilers) {
                "Um episódio de ${entry.title} começou agora"
            } else {
                "${entry.title} — ${entry.seLabel} começou agora"
            }
            else -> null
        }
    }

    /** Texto do alerta do jogo no instante [now]. null = fora da janela (±[leadMs]). */
    fun reminderTextForGame(game: SportsGame, now: Long, leadMs: Long = REMINDER_MS): String? {
        val untilStart = game.startMs - now
        val startedAgo = now - game.startMs
        return when {
            untilStart in 0..leadMs -> "Jogo começa em ${minutosTexto(minutosAte(untilStart))}: ${game.title} (${game.channelName})"
            startedAgo in 0..leadMs -> "Jogo começou agora: ${game.title} (${game.channelName})"
            else -> null
        }
    }

    /** Chave única do lembrete manual (in-app e worker usam a mesma). */
    fun reminderKeyForManual(r: ManualReminder) = "rem:${r.id}"

    /**
     * Texto do lembrete MANUAL de programa no instante [now]. null = fora da
     * janela (±[leadMs]). Com [modo] "ask"/"switch", a última linha diz que o
     * toque abre o canal (o modo real acontece no toque — ver o KDoc da
     * classe; o Android não muda de canal sozinho em 2º plano).
     */
    fun reminderTextForManual(r: ManualReminder, now: Long, leadMs: Long = REMINDER_MS, modo: String = "notify"): String? {
        val untilStart = r.startMs - now
        val startedAgo = now - r.startMs
        val base = when {
            untilStart in 0..leadMs -> "${r.programTitle} começa em ${minutosTexto(minutosAte(untilStart))}"
            startedAgo in 0..leadMs -> "${r.programTitle} começou agora"
            else -> return null
        }
        val canal = if (r.channelName.isNotBlank()) " (${r.channelName})" else ""
        return when (modo) {
            "switch" -> "$base$canal — toque para mudar p/ o canal"
            "ask" -> "$base$canal — toque para abrir o canal"
            else -> "$base$canal"
        }
    }

    /**
     * Checa episódios, jogos e lembretes manuais devidos e posta as
     * notificações. [hideSpoilers] e [gameAlerts] vêm das prefs do perfil (a
     * Início passa os valores do UiState); a ANTECEDÊNCIA e o MODO são lidos
     * AQUI das prefs (OwnTV item 15) — mudar de ideia nas Configurações vale
     * na hora. Sem permissão de notificação, não faz nada.
     */
    fun checkDue(
        context: Context,
        episodes: List<CalendarEntry>,
        games: List<SportsGame>,
        hideSpoilers: Boolean,
        gameAlerts: Boolean,
    ) {
        if (!LocalNotifications.hasPermission(context)) return
        val store = RecordingStore(context)
        val prefs = com.aotv.app.data.local.PlatformPrefs(context)
        val lead = prefs.reminderLeadMin * 60_000L
        val modo = prefs.reminderMode
        val now = System.currentTimeMillis()
        episodes.forEach { entry ->
            if (entry.isLastAired) return@forEach
            val key = reminderKeyFor(entry)
            if (store.wasNotified(key)) return@forEach
            val text = reminderTextForEpisode(entry, hideSpoilers, now, lead) ?: return@forEach
            LocalNotifications.notify(
                context, LocalNotifications.CHANNEL_REMINDERS,
                key.hashCode(), "Próximo episódio", text,
            )
            store.markNotified(key)
        }
        if (gameAlerts) {
            games.forEach { game ->
                val key = reminderKeyFor(game)
                if (store.wasNotified(key)) return@forEach
                val text = reminderTextForGame(game, now, lead) ?: return@forEach
                LocalNotifications.notify(
                    context, LocalNotifications.CHANNEL_REMINDERS,
                    key.hashCode(), "Alerta de jogo", text,
                )
                store.markNotified(key)
            }
        }
        // Lembretes manuais do guia (OwnTV item 15): mesma janela e mesmo
        // registro de "já avisado"; ao avisar, o lembrete SAI da lista (a
        // notificação é 1x — "Esquecer" depois não faz nada, e um lembrete
        // cuja janela passou sem avisar também sai, p/ não acumular).
        store.manualReminders().forEach { r ->
            val key = reminderKeyForManual(r)
            val janelaPassou = now > r.startMs + lead
            if (janelaPassou) {
                store.removeManualReminder(r.id)
                return@forEach
            }
            if (store.wasNotified(key)) return@forEach
            val text = reminderTextForManual(r, now, lead, modo) ?: return@forEach
            val intent = if (modo != "notify" && r.channelId.isNotBlank()) {
                com.aotv.app.data.live.PlayChannelDeepLink.pendingIntent(context, r.channelId)
            } else null
            LocalNotifications.notify(
                context, LocalNotifications.CHANNEL_REMINDERS,
                key.hashCode(), "Lembrete de programa", text,
                contentIntent = intent,
            )
            store.markNotified(key)
            store.removeManualReminder(r.id)
        }
    }
}
