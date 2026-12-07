package com.aotv.app.data.live

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deep link "tocar canal" (OwnTV item 15, lote v1.54.0): o lembrete com modo
 * "Perguntar antes de mudar"/"Mudar" abre o canal quando o usuário toca na
 * notificação. MESMO PADRÃO do [com.aotv.app.data.remote.WatchNextDeepLink]:
 * quem posta a notificação oferece (via extra no intent da MainActivity) e a
 * navegação consome, navegando p/ o player do canal.
 *
 * LIMITE DA PLATAFORMA (honesto): o Android NÃO deixa o app abrir o player
 * sozinho com o app em 2º plano — o "Mudar" acontece QUANDO O USUÁRIO TOCA no
 * lembrete, não automaticamente na hora (o texto do modo na tela de
 * Configurações explica isso).
 */
object PlayChannelDeepLink {

    /** Extra que a MainActivity lê do intent da notificação. */
    const val EXTRA_PLAY_CHANNEL_ID = "play_channel_id"

    private val _channelId = MutableStateFlow<String?>(null)

    /** Canal a tocar (o último oferecido vence). */
    val channelId: StateFlow<String?> = _channelId.asStateFlow()

    /** A MainActivity oferece o canal do intent (sem id válido, nada). */
    fun offer(id: String) {
        if (id.isNotBlank()) _channelId.value = id
    }

    /** A navegação consome depois de navegar. */
    fun consume() {
        _channelId.value = null
    }

    /**
     * PendingIntent da notificação p/ este canal: abre a MainActivity com o
     * extra (mesmos flags do padrão Watch Next: NEW_TASK + CLEAR_TOP).
     * null = não conseguiu criar (a notificação sai sem ação — "só avisar").
     */
    fun pendingIntent(context: Context, channelId: String): PendingIntent? = runCatching {
        val intent = Intent(context, com.aotv.app.MainActivity::class.java)
            .putExtra(EXTRA_PLAY_CHANNEL_ID, channelId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        PendingIntent.getActivity(
            context,
            ("aotv-play:$channelId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()
}
