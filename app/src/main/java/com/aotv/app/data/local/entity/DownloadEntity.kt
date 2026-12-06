package com.aotv.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Um download de filme/episódio (.mp4 direto via DownloadManager do sistema). */
@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,         // "tmdbId:type:lastEpisode"
    val tmdbId: Int,
    val type: String,                   // MOVIE | SERIES
    val title: String,
    val posterUrl: String,
    val sourceUrl: String,
    val localUri: String = "",          // file:// quando concluído
    val lastEpisode: String = "",       // "T1:E3" p/ série
    val downloadId: Long = 0,           // id do DownloadManager
    val status: String = "downloading", // downloading | done | failed | queued ("queued" = na fila aguardando Wi-Fi, Lote 5)
    val createdAt: Long = 0,
    // ── CinemaOS 10 (lote v1.54.0) — legenda salva junto com o vídeo ──
    // Quando o download conclui, o app busca a melhor legenda do título
    // (OpenSubtitles/addon, idioma do perfil) e guarda o arquivo .srt ao
    // lado do vídeo; o player offline lê daqui (sem rede).
    val subtitleUrl: String = "",       // URL de origem da legenda (dedupe/auditoria)
    val subtitleLang: String = "",      // código do idioma ("pob", "eng"…)
    val subtitleLabel: String = "",     // rótulo p/ o painel de legendas
    val subtitleLocalUri: String = "",  // file:// do .srt salvo; vazio = sem legenda
)
