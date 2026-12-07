package com.aotv.app.data.local

import android.content.Context
import com.aotv.app.BuildConfig
import com.aotv.app.data.sports.normalizeSportsName
import com.aotv.app.data.torrent.TorrentTempCap
import com.aotv.app.data.usenet.NntpHost
import com.aotv.app.data.remote.UpdateChannels
import com.aotv.app.ui.settings.AmbientGlow
import com.aotv.app.ui.settings.FocusRingStyle
import com.aotv.app.ui.settings.GlassOpacity
import com.aotv.app.ui.settings.MiniCorner
import com.aotv.app.ui.settings.MiniSize
import com.aotv.app.ui.settings.MiniStyle
import com.aotv.app.ui.settings.NavLength
import com.aotv.app.ui.settings.NavMenuMode
import com.aotv.app.ui.settings.NavSize
import com.aotv.app.ui.settings.NavStyle
import com.aotv.app.ui.settings.PipSize
import com.aotv.app.ui.settings.UiFontChoice
import com.aotv.app.ui.settings.UiFontPercent
import com.aotv.app.ui.theme.CustomThemeColors
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class PlatformMode { AUTO, TV, PHONE }

/** Fonte que dá o som de um título ([sig] reconhece a fonte, o link muda) e o atraso em segundos. */
data class ExtAudioPick(val sig: String, val delaySec: Double, val at: Long)

/** Atraso do áudio próprio de um título (Lote 14 item 3, v1.24.0), em segundos. Chave "TIPO:tmdbId". */
data class OwnAudioDelay(val delaySec: Double, val at: Long)

/**
 * Última fonte ESCOLHIDA À MÃO num título (Lote 4 item 6, v1.12.0).
 * Identidade estável = addon + qualidade (ver [pickPreferredSource] no player:
 * o rótulo muda a cada episódio e a URL muda a cada resolve). NUNCA guarda a
 * URL: links de addon costumam trazer token/assinatura com validade curta e
 * não podem ficar persistidos. [at] é p/ cortar os títulos mais velhos.
 */
data class LastSourcePick(val addon: String, val qualityRank: Int, val at: Long)

/** Última faixa de áudio escolhida num canal ao vivo (Lote 8, v1.18.0). [lang] é o idioma da faixa (ex. "por") ou, sem idioma, o rótulo dela. [at] é p/ cortar os canais mais velhos. */
data class LiveAudioPick(val lang: String, val at: Long)

/**
 * Um addon Stremio instalado. A ordem da lista é a prioridade (o 1º é tentado primeiro).
 * [id] é o id do manifest, serve para reconhecer o mesmo addon com URL configurada diferente.
 */
data class AddonEntry(val url: String, val enabled: Boolean = true, val id: String = "")

/** Catálogo de addon marcado para virar fileira na Início. */
data class HomeCatalogRef(val base: String, val type: String, val id: String, val name: String, val addon: String) {
    val key get() = "$base|$type|$id"
}

/**
 * Perfil de quem assiste. [color] é o índice em [PROFILE_COLORS].
 * Campos novos (v1.11.0, Lote 3) são todos opcionais com default, então perfis
 * salvos antes deles continuam válidos: sem avatar = inicial colorida, sem
 * PIN = troca livre, sem "addons primários" = comportamento atual.
 * [avatarUrl] URL de imagem colada pelo usuário (http/https); [avatarId] id
 * de um preset do catálogo embutido ([AVATAR_CATALOG]); [pinHash] hash do
 * PIN do perfil ("" = sem PIN); [usePrimaryAddons] resolve as fontes fixadas
 * com a lista do perfil principal em vez da própria (ver [pinnedOwnerId]) e
 * os addons com a lista do principal (ver [addonOwnerId]); [usePrimaryPlugins]
 * faz o mesmo para os repositórios de plugins (ver [pluginOwnerId]).
 */
data class Profile(
    val id: String,
    val name: String,
    val color: Int = 0,
    val kids: Boolean = false,
    val avatarUrl: String = "",
    val avatarId: String = "",
    val pinHash: String = "",
    val usePrimaryAddons: Boolean = false,
    val usePrimaryPlugins: Boolean = false,
)

/** Cores dos perfis, nas cores do AOTV (turquesa e vermelho escuro). */
val PROFILE_COLORS = listOf(0xFF00C2B8, 0xFF9E1B1B, 0xFF3DDC84, 0xFFF5A524, 0xFFA970FF, 0xFFFF6FB5)
const val MAX_PROFILES = 5
const val MAIN_PROFILE = "main"

/**
 * Chave de preferência de um perfil. O principal usa a chave antiga, então quem já usava o app
 * não perde nada. Os outros ganham o prefixo "p.<id>." (igual ao fullKey do webOS).
 */
fun scopedKey(key: String, profileId: String): String =
    if (profileId == MAIN_PROFILE) key else "p.$profileId.$key"

/**
 * Chaves cujo valor fica CIFRADO em repouso (Lote 19 — [SecureStore], AES-GCM
 * com a chave no AndroidKeyStore): tokens, sessões, chaves de API e perfis de
 * VPN. O nome é o da chave lógica (sem o prefixo de perfil). O backup/sync
 * continua levando o valor EM CLARO quando o toggle de segredos está ligado —
 * a cifra é só no arquivo do aparelho.
 */
internal val SECURE_AT_REST = setOf(
    // Por perfil (tokens/sessões dos trackers e servidores de mídia).
    "trakt_access_token_v1", "trakt_refresh_token_v1", "trakt_client_secret_v1",
    "simkl_v1", "simkl_client_id_v1", "mdblist_key_v1", "mdblist_api_key",
    "anilist_v1", "anilist_access_token", "wetrakr_v1", "publicmetadb_v1",
    "discord_v1", "jellyfin_v1", "emby_v1", "tvdb_api_key", "tvdb_auth_token",
    // Do aparelho.
    "tmdb_api_key", "omdb_api_key", "parental_pin_hash", "vpn_profiles_v1",
    "plugin_settings_v1", "sports_thesportsdb_key",
    // Frente 4 (item 4.1, v1.52.0) — credenciais do provedor Usenet e da API
    // do indexador Newznab (do usuário, nada embutido): cifradas em repouso.
    "usenet_user", "usenet_pass", "newznab_apikey",
)

/** Preferências que são de cada perfil. O resto (addons, modo, chave TMDB, aberturas) é do aparelho. */
internal val SCOPED_KEYS = listOf(
    "recent_searches", "ext_audio_v1", "own_audio_delay_v1", "home_catalogs_v1", "sub_size", "sub_bg",
    "sub_color", "sub_bg_opacity", "sub_outline", "sub_font",
    "pref_audio", "pref_max_quality", "pref_hero_trailer",
    "trakt_access_token_v1", "trakt_refresh_token_v1", "trakt_expires_at_v1",
    "trakt_enabled_v1", "trakt_user_v1",
    "home_layout_v1", "home_hero_v1", "pref_subtitle_on", "pref_sub_lang", "collections_v1",
    // Lote v1.54.0 (OwnTV item 32): estilo da fileira Em alta (pôsteres/só
    // destaque) e modo da fileira de esportes ao vivo (cartões/agora) — por
    // perfil, como as irmãs home_* (viajam no backup e morrem com o perfil).
    "home_trending_style", "home_live_row_mode",
    "pref_hero_on", "pref_hero_type_suffix", "pref_hide_unreleased", "home_hero_catalogs_v1",
    "pref_poster_size", "pref_poster_radius", "pref_home_density", "pref_poster_badges",
    "pref_poster_quality_badges",
    "pref_hero_style", "pref_dynamic_bg", "pref_section_underline",
    "pref_detail_cinematic", "pref_detail_poster_transition", "pref_detail_icon_actions",
    "pref_detail_tabs", "pref_detail_episode_style", "pref_detail_episode_ratings",
    "pref_stream_search", "pref_stream_badges_size", "pref_stream_badges_codec",
    "pref_stream_badges_lang", "pref_stream_badges_pos", "pref_stream_logo",
    // Lote 19 item 9 — Selos com logo (v1.29.0): URL do pack (JSON) colada
    // pelo usuário (começa VAZIA — nenhuma URL de terceiro embutida), JSON
    // guardado do pack e o toggle dos selos com logo.
    "pref_badge_pack_url", "pref_badge_pack_json", "pref_badge_pack_enabled",
    "pref_stream_pinned",
    // Lote 17 — Ranking de fontes (v1.27.0): preset, estratégia, filtro de
    // idioma, original primeiro, ordem manual, saúde aprendida, esconder o
    // que o aparelho não toca e lembrar a escolha por título.
    "pref_source_preset_v1", "pref_source_strategy_v1", "pref_source_lang_filter_v1",
    "pref_source_original_first_v1", "pref_source_manual_order_v1", "pref_source_health_v1",
    "pref_source_hide_unplayable_v1", "pref_source_remember_pick_v1", "pref_source_format_v1",
    // Frente 4 (item 4.3c, v1.52.0) — "Visual das fontes": modo de exibição do
    // cartão de fonte (padrão do app / texto cru do addon / modelo AIOStreams).
    // Preferência de exibição do perfil — viaja no backup/restore e some ao
    // apagar o perfil, igual às irmãs de streams acima.
    "source_visual_v1",
    "pref_player_buttons", "pref_player_top_actions", "pref_player_tap_seek",
    "pref_player_vol_boost", "pref_player_vol_boost_level", "pref_player_mini",
    "pref_player_auto_next", "pref_player_auto_next_delay",
    "pref_player_auto_switch", "pref_player_auto_switch_start_v1", "pref_player_source_timeout",
    // Lote 19 item 7 (v1.29.0) — Opções de Reprodução do JOTV: subir a
    // qualidade sozinho e debrid só com arquivo pronto.
    "pref_player_auto_upgrade", "pref_player_debrid_ready_only",
    // Lote 11 — Guarda de duração (v1.21.0): avisar antes de tocar um
    // arquivo cuja duração destoa >10% da do título no TMDB.
    "pref_duration_guard",
    // Frente 4 (item 4.6, v1.52.0) — "Fontes só no player": o detalhe esconde
    // o cartão "Ver fontes" e o Assistir escolhe a fonte sozinho (a troca
    // fica na folha DENTRO do player).
    "pref_sources_only_player",
    "pref_player_animeskip_client_id", "pref_player_speed", "pref_player_swipe_seek",
    // Lote 4 — Player parte 2 (v1.12.0): idioma de áudio preferido, reutilizar
    // a última fonte do título e o mapa da última fonte escolhida por título.
    "pref_player_audio_lang", "pref_player_reuse_last_source", "last_source_v1",
    "pref_player_color_brightness", "pref_player_color_contrast", "pref_player_color_saturation",
    "pref_player_color_hue", "pref_player_color_preset", "pref_player_color_daltonism",
    // Lote 4 — motor do player (v1.12.0): player padrão (interno/externo) e decoder.
    "pref_player_engine", "pref_player_decoder",
    // Lote 5 — buffer do player (v1.14.0): perfil de buffer do ExoPlayer.
    "pref_player_buffer",
    // Lote 9 — Player parte 3 (v1.19.0): AutoSync de legendas, pular abertura
    // automático, cartão "A seguir" e equalizador (liga, preset, bandas em dB).
    "pref_player_autosync", "pref_player_auto_skip", "pref_player_auto_skip_types", "pref_player_up_next",
    "pref_player_equalizer", "pref_player_eq_preset", "pref_player_eq_bands",
    // Lote 16 — Player parte 4 (v1.26.0): taxa de quadros, legendas nível 2
    // (foreign-only, ocultar SDH) e chave grátis do SubDL (2ª fonte).
    "pref_player_frame_rate", "sub_foreign_only", "sub_hide_sdh", "subdl_api_key",
    // Lote 12 — Frente 2 (Player e fontes, v1.22.0): modo de tela padrão,
    // vista em ranking da folha de fontes e gravações marcadas como vistas.
    "pref_player_screen_mode", "pref_player_sources_ranked", "recordings_seen_v1",
    // OwnTV itens 21 e 22 (lote v1.54.0) — PINs separados + categorias. Os
    // hashes dos PINs novos vão também p/ SECRET_SCOPED_KEYS (segredo, como
    // o parental_pin_hash); as personalizações de grupo são custo do perfil.
    "settings_pin_hash_v1", "category_pin_hash_v1", "settings_lock_menus_v1",
    "live_hidden_groups_v1", "live_group_names_v1", "live_group_order_v1",
    // Lote 3 — Página de detalhes: título em idioma original (v1.11.0).
    "pref_detail_original_title",
    // Lote 8 — Tela de detalhe (v1.18.0): toggles das seções novas.
    "pref_detail_show_aggregate_rating", "pref_detail_show_trakt_reviews", "pref_detail_show_quotes",
    // Lote 12 — Frente 3 (Notas e atualizador, v1.22.0): fonte da nota
    // exibida de filmes e séries ("auto" = MDBList quando conectado, senão
    // TMDB; "mdblist" / "tmdb" forçam uma fonte). Episódios seguem TMDB.
    "pref_ratings_source",
    // Lote 2 — modo privado (v1.10.0): assistir sem gravar nada no perfil.
    "pref_private_mode",
    // Lote 2 — Biblioteca e Descoberta: Continuar assistindo novo + Modo aleatório.
    "pref_random_include_continue", "pref_random_include_watchlist", "pref_random_unwatched_only",
    // Lote 8 — Esportes, Gravações e Calendário (v1.18.0).
    "sports_show", "sports_hide_scores", "sports_score_delay_sec",
    "sports_live_scores", "sports_game_alerts",
    // Lote v1.54.0 (OwnTV item 16): tipo de evento do alerta de jogo —
    // por perfil, como o master "sports_game_alerts" (viajam no backup e
    // morrem com o perfil).
    "sports_alert_goals", "sports_alert_halftime", "sports_alert_fulltime",
    // Lote 13 — Esportes parte 2 (v1.23.0): Fix Channel — override
    // jogo/rede/time → canal (mapa JSON, por perfil, no padrão de
    // "live_audio_v1"). Só ids de canal das listas do usuário.
    "sports_fix_channel_v1",
    // Lote 15 — Aba de Esportes (v1.25.0, Bloco 1): ligas ligadas no seletor
    // da aba, ligas seguidas e times seguidos (listas de ids/nomes, por perfil).
    // Lote 18 (v1.28.0): snapshot dos ids conhecidos quando a lista de ligas
    // ligadas foi guardada (p/ as ligas novas entrarem ligadas).
    "sports_tab_leagues_v1", "sports_followed_leagues_v1", "sports_followed_teams_v1",
    "sports_tab_leagues_known_v1",
    "record_start_early_min", "record_run_late_min", "record_keep_episodes",
    "record_low_space_mb", "record_notifications",
    // Lote v1.54.0 (OwnTV itens 14/15): reserva de conexão das gravações e
    // antecedência/modo dos lembretes — por perfil, como as irmãs acima.
    "recording_reserve_connection", "reminder_lead_min", "reminder_mode",
    // Lote 20 (v1.30.0): mover p/ o destino ao concluir (grava local e move)
    // e os times cujos jogos são gravados sozinhos.
    "record_move_to_destination", "record_team_games_v1",
    "calendar_hide_spoilers",
    // Lote 13 (v1.23.0): auto-add do calendário via trackers + "Não hoje"
    // dos episódios novos (mapa tmdbId -> data do dispenso).
    "calendar_auto_add_trackers", "not_today_v1",
    // Lote v1.47.3: avisos manuais de estreia do calendário (por perfil).
    "calendar_manual_v1",
    // v1.13.0 — Backup: títulos removidos do Continuar assistindo (por perfil).
    "hidden_continue_v1",
    // Fase D — trackers, Discord e servidores de mídia (por perfil, como o Trakt).
    "simkl_v1", "simkl_client_id_v1", "mdblist_key_v1",
    "anilist_v1", "wetrakr_v1", "publicmetadb_v1",
    "discord_v1", "jellyfin_v1", "emby_v1",
    // v1.17.0 — MDBList, AniList, TheTVDB e avaliação pós-filme (por perfil).
    // As chaves de conta (API key / client ID / token) são DO APARELHO e
    // vivem nas listas do AotvBackup, não aqui — ver o comentário lá.
    "mdblist_enabled", "mdblist_rating_sources",
    // Lote 21 (v1.31.0): 👍/👎 e favoritos do gosto + autoplay de trailer.
    "taste_likes_v1", "taste_dislikes_v1", "taste_favorites_v1",
    "pref_trailer_autoplay", "pref_trailer_autoplay_wifi_only",
    "anilist_access_token", "anilist_enabled",
    "tvdb_episode_ordering", "tvdb_ordering_enabled",
    "post_play_rating_enabled",
    // Lote 8 — Live TV (v1.18.0): guia, atualização, exibição de canais,
    // canal reserva, Continuar assistindo, faixa de áudio e catch-up HLS
    // (tudo por perfil). O formato do stream Xtream é GLOBAL ("live_xtream_format")
    // e NÃO entra aqui. A última faixa de áudio por canal ("live_audio_v1")
    // segue o mapa JSON de "last_source_v1".
    // Lote 9 — Hub da Live TV (v1.19.0): grupos favoritos do hub
    // ("live_group_favorites_v1", lista de nomes de grupo, por perfil).
    "live_guide_days_ahead", "live_guide_hours_back",
    "live_refresh_lists_hours", "live_refresh_epg_hours",
    "live_show_logos", "live_show_names", "live_show_numbers", "live_clean_group_names",
    "live_backup_channel", "live_in_continue", "live_remember_audio", "live_catchup_hls",
    // OwnTV 9/10 (lote v1.54.0): timeshift local e prévia na lista, por perfil.
    "live_timeshift_min", "live_list_preview",
    // Lote v1.54.0 (OwnTV item 26): o que o D-pad e o OK (curto/longo) fazem
    // no player ao vivo e a inversão CH+/CH− e Cima/Baixo — por perfil, como
    // as irmãs live_* (viajam no backup e morrem com o perfil).
    "live_dpad_updown", "live_ok_short", "live_ok_long", "live_ch_paging_swap",
    // FIDAL 5/6/7/8 (lote v1.54.0): prioridade/logos do guia, modo de
    // atualização do EPG, memória de navegação por seção e dispensas de
    // sugestão de Assign EPG — tudo por perfil.
    "live_refresh_epg_mode", "live_epg_use_feed_logos", "live_epg_suggest_dismissed",
    "browsing_last_category",
    "browse_last_guide_cat", "browse_last_guide_chan",
    "browse_last_ondemand_movies_cat", "browse_last_ondemand_series_cat",
    "browse_last_ondemand_movies_idx", "browse_last_ondemand_series_idx",
    "live_audio_v1", "live_group_favorites_v1",
    // Lote 12 (v1.22.0) — Live TV parte 2 (Frente 1): Multiview, gerenciar
    // canais (ocultar, ordem, renomear, grupo, número), Assign EPG + time
    // shift e logo próprio por canal (tudo por perfil, mapas JSON).
    "live_multiview_layout",
    "live_hidden_channels_v1", "live_channel_order_v1",
    "live_channel_names_v1", "live_channel_groups_v1", "live_channel_numbers_v1",
    "live_epg_assign_v1", "live_epg_shift_v1", "live_epg_shift_min_v1", "live_channel_logos_v1",
    // Frente 2 (item 2.4, v1.52.0) — memória automática do canal por
    // competição/rede na aba de Esportes ("sports_channel_memory_v1", mapa
    // JSON por perfil — o último canal escolhido num jogo da liga/rede volta
    // a aparecer primeiro na folha do jogo seguinte).
    "sports_channel_memory_v1",
    // Lote 11 (v1.21.0) — PIN parental por grupo (Frente 2): grupos de canais
    // trancados com PIN (lista de nomes de grupo, por perfil). O PIN em si é
    // o PIN dos pais do aparelho ("parental_pin_hash", segredo global — ver
    // AotvBackup.SECRET_GLOBAL_KEYS); só os NOMES dos grupos viajam aqui.
    "live_locked_groups_v1",
    // Lote 25 (v1.35.0) — Frente C
    "pref_mobile_data_gate_v1", "pref_battery_governor_v1",
    // Lote 11 (v1.21.0) — Blur anti-spoiler (Frente 2): borrar arte e esconder
    // título/sinopse dos episódios não assistidos no detalhe da série.
    "pref_detail_spoiler_blur",
    // Lote 10 — VPN (v1.20.0): perfis trazidos pelo usuário. A Frente 3 (VPN)
    // é dona de quem ESCREVE estas chaves; o backup/sync só as CARREGA no
    // payload (o mesmo JSON do backup local). `vpn_profiles_v1` é JSON com os
    // perfis (inclui a chave privada do WireGuard/OpenVPN) e por isso é
    // segredo: só viaja com o toggle "Incluir chaves e sessões" (ver
    // AotvBackup.SECRET_SCOPED_KEYS). As outras duas não são segredo: só o
    // perfil ativo (id/nome) e o ligar automático.
    "vpn_profiles_v1", "vpn_active_profile_v1", "vpn_auto_connect_v1",
    // Lote 10 — Servidores de mídia (v1.20.0, Frente 1): mostrar o atalho dos
    // servidores (Jellyfin/Emby/Plex) na Biblioteca. As contas em si são do
    // aparelho (SharedPreferences própria, fora do backup) e NÃO entram aqui.
    "media_servers_show_v1",
    // Lote 10 — Watch Party (v1.20.0, Frente 3): sessão local e efêmera
    // (código + papel). Sem servidor, sem segredo: o código expira ao sair
    // da sessão.
    "party_session_v1",
    // Lote 19 — Watch Party real (v1.29.0): voz, câmera e catch-up
    // automático a 1,5× (por perfil). O relay TURN é DO APARELHO (ver as
    // vars partyTurn* abaixo) e NÃO entra aqui (não vai p/ backup/sync).
    "party_voice_v1", "party_camera_v1", "party_catchup_v1",
    // Lote 19 — Social Hub (v1.29.0, item 2): amigos locais (só nomes),
    // "quer assistir" anotado à mão e film nights agendadas. Tudo por
    // perfil, sem segredo (só nomes e títulos, nenhuma credencial) e sem
    // servidor: a atividade ao vivo não existe fora de uma Watch Party.
    "social_friends_v1", "social_wants_v1", "social_film_nights_v1",
    // Lote 14 (v1.24.0) — Descobrir com catálogos dos addons: o catálogo escolhido
    // ("addonId|type|id", vazio = TMDB). Só a escolha, sem credencial.
    "pref_discover_catalog_v1",
    // Lote 25 (v1.35.0) — Frente D: catálogo de vídeos grátis escolhido
    // ("ccc"/"blender"/"peertube") + toggle e último sync da sincronia
    // contínua do histórico (Trakt/Simkl). Tudo por perfil.
    "pref_free_catalog_v1", "hist_cont_sync_v1", "hist_cont_last_sync_v1",
    // Lote 22 (v1.32.0, item 6) — Player externo por título/tipo (por
    // perfil): pacote escolhido p/ filmes e p/ séries ("" = interno),
    // mapa JSON "tmdbId:TIPO" -> pacote p/ um título específico, e se
    // pergunta toda vez. Sem credencial: só nomes de pacote.
    "external_player_default_movie", "external_player_default_series",
    "external_player_by_title", "external_player_ask",
    // Lote 23 (v1.33.0) — Biblioteca, perfis e sincronização: limite de
    // idade do perfil infantil, gêneros bloqueados, ordenação da Minha
    // Lista, séries abandonadas, "assistido em outro lugar", sync do
    // Simkl, legenda forçada automática e período das estatísticas.
    "kids_age_limit_v1", "blocked_genres_v1", "mylist_order_v1",
    "dropped_series_v1", "watched_elsewhere_v1", "simkl_sync_v1",
    "simkl_last_pull_v1", "pref_forced_subs", "stats_period_v1",
    // Lote 24 (v1.34.0) — Temas/início: pastas da Home, abas visíveis e
    // aba padrão, fonte do MK Channel, Peak Cinema ligado/humor, Ambilight
    // e intensidade, modo sensorial e fonte da nota dos episódios. As prefs
    // globais do lote (AMOLED, rotação do herói, prévia ao focar, chave do
    // OMDb e último código de setup) são do aparelho e NÃO entram aqui.
    "home_folders_v1", "bottom_tabs_hidden_v1", "bottom_tab_default_v1",
    "mk_channel_source_v1", "peak_cinema_enabled_v1", "peak_cinema_mood_v1",
    "pref_player_ambilight_v1", "pref_player_ambilight_intensity_v1",
    "pref_player_sensory_friendly_v1", "episode_rating_mode_v1",
    // Lote mpv 2 (v1.37.0) — Painel "Melhorar imagem" (só Libmpv): preset
    // do upscaler, qualidade, saída, cadeia própria (JSON), debanding
    // (liga + "iter,limiar,alcance,grão"), movimento suave, tone-mapping,
    // pico do HDR, entrelaçado, escaladores (ampliação/croma/redução),
    // antiring, gama, renderizador (vo) e o teto guardado pelo vigia
    // (preset mais pesado que a placa aguentou). Tudo por perfil.
    "pref_enhance_preset_v1", "pref_enhance_quality_v1", "pref_enhance_output_v1",
    "pref_enhance_chain_v1", "pref_enhance_deband_v1", "pref_enhance_deband_cfg_v1",
    "pref_enhance_smooth_motion_v1", "pref_enhance_tone_mapping_v1", "pref_enhance_hdr_peak_v1",
    "pref_enhance_deinterlace_v1", "pref_enhance_scale_v1", "pref_enhance_cscale_v1",
    "pref_enhance_dscale_v1", "pref_enhance_antiring_v1", "pref_enhance_gamma_v1",
    "pref_enhance_vo_v1", "pref_enhance_watchdog_cap_v1",
    // Lote mpv 3 (v1.38.0) — Playback avançado: estilo da interpolação,
    // detecção de hardware do upscaling (modo + força medida) e as opções
    // do mpv (display-fps, video-sync, hwdec, cache, correção de tom e
    // posição vertical das legendas). Tudo por perfil.
    // Lote mpv 4 (v1.39.0) — pré-carregar o motor, scripts Lua e IPC do mpv.
    "pref_enhance_interp_preset_v1", "pref_enhance_hw_mode_v1", "pref_enhance_hw_class_v1",
    "pref_mpv_display_fps_v1", "pref_mpv_video_sync_v1", "pref_mpv_hwdec_v1",
    "pref_mpv_cache_secs_v1", "pref_mpv_pitch_correction_v1", "pref_mpv_sub_pos_v1",
    "pref_mpv_preload_v1", "pref_mpv_scripts_v1", "pref_mpv_ipc_v1",
    // Lote v1.45.0 — volume do mpv (0–200%), URL base da IntroDB, corrida
    // de fontes (+ só Wi-Fi), prioridade do autoplay (addons/qualidades),
    // pré-busca do próximo episódio, trava do limite de idade kids por PIN
    // e prévias de busca. Tudo por perfil. (O "último link bom" do item 7
    // NÃO ganha chave própria: reusa [LastSourcePick], addon + qualidade,
    // com TTL de 7 dias — URL resolvida nunca é persistida.)
    "pref_mpv_volume_v1", "pref_introdb_base_url_v1",
    "pref_source_race_v1", "pref_source_race_wifi_only_v1",
    "pref_autoplay_addon_priority_v1", "pref_autoplay_quality_priority_v1",
    "pref_next_ep_prefetch_v1",
    "pref_kids_age_limit_locked_v1", "pref_seek_preview_v1",
    // Lote v1.46.0 — download inteligente (desligado por padrão, + só Wi-Fi)
    // e arte do card do Continuar (thumb do episódio ou capa da série).
    "pref_smart_download_v1", "pref_smart_download_wifi_only_v1",
    "pref_continue_artwork_v1",
    // Lote 2 (v1.47.0) — busca por addon, addons visíveis no Ao vivo, estilo
    // da aba Ao vivo, intervalos de pulo e estilo das temporadas. Tudo por perfil.
    // Redesign Lote 2 (v1.50.0): sports_style_v1 (estilo da aba Esportes) —
    // mesma intenção da irmã live_style_v1: por perfil, viaja no backup/restore
    // e é limpa ao apagar o perfil.
    "search_addon_ids_v1", "live_visible_addon_ids_v1", "live_style_v1",
    "sports_style_v1",
    "pref_player_skip_back_secs", "pref_player_skip_fwd_secs",
    "pref_detail_season_style",
)

/**
 * Ordem padrão dos botões do player (ids usados pelo construtor de chips em
 * MoviePlayerScreen.kt). Lista vazia guardada = padrão (o construtor usa esta
 * lista quando não há nada salvo).
 */
val DEFAULT_PLAYER_BUTTONS = listOf(
    "subs", "audio", "sources", "episodes", "prev", "next", "screen", "speed", "pin", "skip", "color", "info",
    // Hotfix v1.38.1: os 11 chips que o player já montava mas não estavam
    // no catálogo (por isso não apareciam p/ editar em Reprodução) +
    // "engine" (troca de motor dentro do player, v1.38.1).
    "enhance", "eq", "night", "aspect", "ambilight", "sensory", "xray", "sleep", "private", "external", "clip", "engine",
)

/** Botões do topo do player (voltar sempre aparece; estes são os opcionais). */
val DEFAULT_PLAYER_TOP_ACTIONS = listOf("cast", "rotate", "lock")

@Singleton
class PlatformPrefs @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        /**
         * Sentinela do Assign EPG (Frente 1, item 1.4, v1.52.0): "nenhum guia"
         * — guia claramente errado; o canal fica sem programação de propósito
         * nem o tvg-id da lista vale. Diferente de "sem associação" (que volta
         * ao tvg-id da lista).
         */
        const val EPG_NONE = "@none"
        // Chave TMDB do app. Vem da gradle property TMDB_API_KEY (~/.gradle/gradle.properties,
        // fora do controle de versão, veja o README). Sem ela fica em branco e cada pessoa
        // informa a própria chave em Configurações.
        private val DEFAULT_TMDB_KEY = BuildConfig.TMDB_API_KEY

        /** Chave do formato novo (JSON com ordem + ativo). */
        private const val KEY_ADDONS_V2 = "stremio_addons_v2"

        /** Frente 4 (item 3.1, v1.52.0): Cinemeta — catálogo público do Stremio,
         * instalado por padrão (seedCinemeta). Sem chave, sem credencial. */
        const val CINEMETA_URL = "https://v3-cinemeta.strem.io/manifest.json"
        const val CINEMETA_ID = "cinemeta"

        /** Histórico de busca (uma consulta por linha, mais recente primeiro). */
        private const val KEY_RECENT_SEARCHES = "recent_searches"
        private const val MAX_RECENT_SEARCHES = 10

        /** Aberturas aprendidas por série (JSON tmdbId → [inicioMs, fimMs]). */
        private const val KEY_INTRO_MARKS = "intro_marks_v1"

        /** Catálogos de addon que viram fileira na Início (JSON, na ordem em que foram marcados). */
        private const val KEY_HOME_CATALOGS = "home_catalogs_v1"

        /** Vínculo perfil local -> índice do perfil do Nuvio (JSON id -> index). */
        private const val KEY_NUVIO_PROFILE_LINKS = "nuvio_profile_links_v1"

        /** Repositórios de plugins do Nuvio instalados (JSON array). */
        private const val KEY_PLUGIN_REPOS = "plugin_repos_v1"

        /** Plugins do Nuvio instalados (JSON array). O código JS fica em arquivo, não aqui. */
        private const val KEY_PLUGINS = "plugins_v1"

        /** Configurações dos plugins (JSON id -> {chave: valor}, do onSettings()). */
        private const val KEY_PLUGIN_SETTINGS = "plugin_settings_v1"

        /** Timeout de cada execução de plugin, em segundos (30–180, padrão 60). */
        private const val KEY_PLUGIN_TIMEOUT = "plugin_timeout_sec"

        /** Último resultado de cada plugin (JSON id -> PluginLastRun, p/ diagnóstico). */
        private const val KEY_PLUGIN_LAST_RUN = "plugin_last_run_v1"

        /** Id da paleta de cores ativa (ver [com.aotv.app.ui.theme.AotvPalette]). */
        private const val KEY_THEME_PALETTE = "theme_palette_v1"

        /** Paleta padrão (Padrão, id "default"). */
        private const val DEFAULT_THEME_PALETTE = "default"

        /**
         * As 6 cores editáveis do tema personalizado (JSON, ver [CustomThemeColors]).
         * Do aparelho, como o tema: vale p/ todo mundo que usa o aparelho.
         */
        private const val KEY_CUSTOM_THEME = "custom_theme_v1"

        /** Blur real atrás das folhas/painéis (Lote 3, v1.11.0). Do aparelho, como o tema. */
        private const val KEY_PANEL_BLUR = "pref_panel_blur"
        /** Fator da escala global da interface (Lote 19, item 5). 1 = padrão. */
        private const val KEY_UI_SCALE = "ui_scale"

        // ── Lote 18 (v1.54.1) — Aparência: OwnTV itens 30/31/33/34/35. ──
        // Tudo DO APARELHO (a tela é do aparelho, não do perfil), como o
        // ui_scale e o blur. Entram no backup/sync (AotvBackup.GLOBAL_KEYS).
        /** Fonte da interface: id de [UiFontChoice]. "padrao" = a fonte de sempre. */
        private const val KEY_UI_FONT = "ui_font_v1"
        /** Tamanho da fonte da interface, em % (80–130; 100 = padrão). */
        private const val KEY_UI_FONT_PERCENT = "ui_font_percent"
        /** Estilo da pílula de navegação do celular: "docked"/"floating". */
        private const val KEY_NAV_STYLE = "nav_style_v1"
        /** Tamanho da pílula: "compact"/"normal"/"wide". */
        private const val KEY_NAV_SIZE = "nav_size_v1"
        /** Comprimento da pílula: "fit"/"full". */
        private const val KEY_NAV_LENGTH = "nav_length_v1"
        /** Menu dinâmico/estático: "dynamic"/"static". */
        private const val KEY_NAV_MENU_MODE = "nav_menu_mode_v1"
        /** Cor do anel de foco: "#RRGGBB" ou "" = a cor do tema. */
        private const val KEY_FOCUS_RING_HEX = "focus_ring_hex_v1"
        /** Espessura do anel de foco, em dp (1–8; 2 = o de sempre). */
        private const val KEY_FOCUS_RING_DP = "focus_ring_dp_v1"
        /** Opacidade do vidro fosco (0,30–0,95; 0,78 = o de sempre). */
        private const val KEY_GLASS_OPACITY = "glass_opacity_v1"
        /** Brilho ambiente: "off"/"on"/"pulse". */
        private const val KEY_AMBIENT_GLOW = "ambient_glow_v1"
        /** Mini player: "docked"/"floating"/"off". */
        private const val KEY_MINI_STYLE = "mini_style_v1"
        /** Tamanho do mini player: "small"/"medium"/"large". */
        private const val KEY_MINI_SIZE = "mini_size_v1"
        /** Canto do mini player flutuante: bottom_left…top_right. */
        private const val KEY_MINI_CORNER = "mini_corner_v1"
        /** Tamanho da janela do PiP: "large"/"medium"/"small". */
        private const val KEY_PIP_SIZE = "pip_size_v1"
        /** Modelo de link do pôster personalizado (Lote 19, item 3). "" = desligado. */
        private const val KEY_CUSTOM_POSTER_TEMPLATE = "custom_poster_template"

        /** Medidor de quadros global (Lote 2 item 3, v1.47.0). Do aparelho, como o blur. */
        private const val KEY_FRAME_METER = "pref_frame_meter_v1"

        /** Incluir chaves e sessões no backup (v1.13.0). Do aparelho. DESLIGADO por padrão. */
        private const val KEY_BACKUP_INCLUDE_SECRETS = "backup_include_secrets"

        // ── Sync via Google Drive (Lote 10, v1.20.0) — do aparelho ─────
        // Client ID OAuth configurável, vazio por padrão (ver DriveSyncService):
        // sem ele a função fica desligada. A conta, o id do arquivo e as
        // datas do último sync viajam no backup (ver AotvBackup.GLOBAL_KEYS);
        // o client ID é segredo (ver AotvBackup.SECRET_GLOBAL_KEYS) e só
        // viaja com o toggle "Incluir chaves e sessões" — mesmo precedente
        // do client ID do Trakt.

        /** Client ID OAuth do Google Drive (tipo "Aplicativo da Web", do projeto do usuário no Google Cloud). "" = sync desligado. */
        private const val KEY_DRIVE_CLIENT_ID = "drive_client_id"

        /** E-mail da conta Google conectada ao Drive (só p/ mostrar na tela). */
        private const val KEY_DRIVE_ACCOUNT_EMAIL = "drive_account_email"

        /** Id do arquivo `aotv-backup.json` no Drive (p/ atualizar o mesmo arquivo). */
        private const val KEY_DRIVE_FILE_ID = "drive_file_id"

        /** Quando foi o último sync com o Drive (epoch ms). 0 = nunca. */
        private const val KEY_DRIVE_LAST_SYNC_AT = "drive_last_sync_at"

        /** `modifiedTime` do arquivo remoto no último sync (epoch ms): base do conflito. 0 = nunca. */
        private const val KEY_DRIVE_LAST_REMOTE_MODIFIED = "drive_last_remote_modified_ms"

        // ── Downloads e dados móveis (Lote 5, v1.14.0) — do aparelho ─────
        // Tudo global (NÃO vai p/ SCOPED_KEYS): a lista de downloads, a pasta
        // e a rede são do aparelho, não do perfil — a fila é a mesma p/ todo
        // mundo que usa o aparelho. O backup leva estas chaves (ver
        // AotvBackup.GLOBAL_KEYS); a URI da pasta viaja como texto, mas a
        // permissão persistida NÃO viaja no backup — depois de restaurar, a
        // tela de Downloads pede p/ escolher a pasta de novo.

        /** "Só Wi-Fi" nos downloads: ligado, download só roda em Wi-Fi. */
        private const val KEY_DOWNLOADS_WIFI_ONLY = "downloads_wifi_only"

        /** URI da pasta de download escolhida (SAF, ACTION_OPEN_DOCUMENT_TREE). "" = pasta do app. */
        private const val KEY_DOWNLOADS_FOLDER_URI = "downloads_folder_uri"

        /** Nome de exibição da pasta escolhida (só p/ mostrar na tela). */
        private const val KEY_DOWNLOADS_FOLDER_NAME = "downloads_folder_name"

        /** Bytes de dados móveis medidos hoje (ver MobileDataUsage). */
        private const val KEY_MOBILE_DATA_TODAY = "mobile_data_today_bytes"

        /** Bytes de dados móveis medidos no mês. */
        private const val KEY_MOBILE_DATA_MONTH = "mobile_data_month_bytes"

        /** Dia do contador de hoje ("yyyy-MM-dd"); mudou = zera o de hoje. */
        private const val KEY_MOBILE_DATA_DAY = "mobile_data_day"

        /** Mês do contador ("yyyy-MM"); mudou = zera o do mês. */
        private const val KEY_MOBILE_DATA_MONTH_KEY = "mobile_data_month"

        /** Limite mensal de dados móveis, em MB. 0 = sem limite (padrão). */
        private const val KEY_MOBILE_DATA_LIMIT_MB = "mobile_data_limit_mb"

        // Lote 18 (v1.28.0) — contadores por tipo (streaming/torrent).
        // Mesmo dia/mês dos contadores totais (KEY_MOBILE_DATA_DAY e
        // KEY_MOBILE_DATA_MONTH_KEY): a virada zera os 3 juntos.

        /** Bytes de STREAMING medidos hoje em dados móveis. */
        private const val KEY_MOBILE_DATA_STREAMING_TODAY = "mobile_data_streaming_today_bytes"

        /** Bytes de STREAMING medidos no mês em dados móveis. */
        private const val KEY_MOBILE_DATA_STREAMING_MONTH = "mobile_data_streaming_month_bytes"

        /** Bytes de TORRENT medidos hoje em dados móveis. */
        private const val KEY_MOBILE_DATA_TORRENT_TODAY = "mobile_data_torrent_today_bytes"

        /** Bytes de TORRENT medidos no mês em dados móveis. */
        private const val KEY_MOBILE_DATA_TORRENT_MONTH = "mobile_data_torrent_month_bytes"

        /** URI da pasta de gravações escolhida (SAF, ACTION_OPEN_DOCUMENT_TREE). "" = pasta do app. */
        private const val KEY_RECORDINGS_FOLDER_URI = "recordings_folder_uri"

        /** Nome de exibição da pasta de gravações (só p/ mostrar na tela). */
        private const val KEY_RECORDINGS_FOLDER_NAME = "recordings_folder_name"
    }

    private val prefs = context.getSharedPreferences("aotv_prefs", Context.MODE_PRIVATE)

    // ── Perfis ────────────────────────────────────────────────────────────────
    private val _profiles = MutableStateFlow(readProfiles())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _profileId = MutableStateFlow(
        (prefs.getString("profile", MAIN_PROFILE) ?: MAIN_PROFILE).takeIf { id -> _profiles.value.any { it.id == id } }
            ?: _profiles.value.first().id,
    )
    /** Perfil ativo. Quem lê dado de perfil observa isso para trocar junto. */
    val profileId: StateFlow<String> = _profileId.asStateFlow()

    val profile: Profile get() = _profiles.value.firstOrNull { it.id == _profileId.value } ?: _profiles.value.first()
    val isKids: Boolean get() = profile.kids

    /** Chave já no escopo do perfil ativo. */
    private fun sk(key: String) = scopedKey(key, _profileId.value)

    // ─── Segredos cifrados em repouso (Lote 19) ─────────────────────
    // Lê/decifra e grava/cifra uma chave secreta por perfil ([SecureStore]):
    // o valor legado em texto puro migra p/ cifrado na primeira leitura.
    private fun secGet(key: String): String {
        val raw = prefs.getString(sk(key), null) ?: return ""
        if (raw.isEmpty()) return ""
        val plain = SecureStore.decrypt(raw) ?: return ""
        if (!raw.startsWith("enc1:")) prefs.edit().putString(sk(key), SecureStore.encryptIfPlain(plain)).apply()
        return plain
    }

    private fun secPut(key: String, value: String) {
        prefs.edit().putString(sk(key), if (value.isEmpty()) "" else SecureStore.encryptIfPlain(value)).apply()
    }

    /** Mesmo do [secGet]/[secPut] p/ chave do APARELHO (sem escopo de perfil). */
    private fun secGetGlobal(key: String): String {
        val raw = prefs.getString(key, null) ?: return ""
        if (raw.isEmpty()) return ""
        val plain = SecureStore.decrypt(raw) ?: return ""
        if (!raw.startsWith("enc1:")) prefs.edit().putString(key, SecureStore.encryptIfPlain(plain)).apply()
        return plain
    }

    private fun secPutGlobal(key: String, value: String) {
        prefs.edit().putString(key, if (value.isEmpty()) "" else SecureStore.encryptIfPlain(value)).apply()
    }

    /** Literal "null" gravado como texto vira vazio: o servidor já devolveu a string "null" no lugar de foto ausente e ela ficou persistida nos perfis. Vale na leitura (limpa o legado) e na escrita (nunca grava "null" de novo) — a exibição já sanitiza por fora ([com.aotv.app.ui.settings.validAvatarUrl]). */
    private fun sanitizeStoredAvatarUrl(raw: String): String {
        val v = raw.trim()
        return if (v.equals("null", ignoreCase = true)) "" else v
    }

    private fun readProfiles(): List<Profile> = runCatching {
        val arr = org.json.JSONArray(prefs.getString("profiles", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Profile(
                o.getString("id"), o.optString("name", "Perfil"), o.optInt("color", 0), o.optBoolean("kids", false),
                // Campos novos (v1.11.0): opt* com default = perfil antigo lê como se
                // nunca tivesse avatar/PIN/primários, sem perder nome, cor ou infantil.
                sanitizeStoredAvatarUrl(o.optString("avatar_url", "")), o.optString("avatar_id", ""),
                o.optString("pin_hash", ""), o.optBoolean("use_primary_addons", false),
                o.optBoolean("use_primary_plugins", false),
            )
        }
    }.getOrDefault(emptyList()).ifEmpty { listOf(Profile(MAIN_PROFILE, "Principal")) }

    private fun saveProfiles(list: List<Profile>) {
        val clean = list.map { it.copy(avatarUrl = sanitizeStoredAvatarUrl(it.avatarUrl)) }
        val arr = org.json.JSONArray()
        clean.forEach {
            arr.put(
                org.json.JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("kids", it.kids)
                    .put("avatar_url", it.avatarUrl).put("avatar_id", it.avatarId)
                    .put("pin_hash", it.pinHash).put("use_primary_addons", it.usePrimaryAddons)
                    .put("use_primary_plugins", it.usePrimaryPlugins),
            )
        }
        prefs.edit().putString("profiles", arr.toString()).apply()
        _profiles.value = clean
    }

    /** Cria um perfil. null quando já tem o máximo. */
    fun addProfile(name: String, kids: Boolean): Profile? {
        val list = _profiles.value
        if (list.size >= MAX_PROFILES) return null
        val p = Profile(
            "p" + java.lang.Long.toString(System.currentTimeMillis(), 36),
            name.trim().take(20).ifBlank { "Perfil" }, list.size % PROFILE_COLORS.size, kids,
        )
        saveProfiles(list + p)
        return p
    }

    fun updateProfile(p: Profile) {
        // Antes só copiava o nome (o resto — cor, infantil, avatar, PIN,
        // primários — se perdia no salvar). Agora grava o perfil inteiro,
        // só normalizando o nome; quem chama passa o copy completo.
        val clean = p.copy(name = p.name.trim().take(20).ifBlank { "Perfil" })
        saveProfiles(_profiles.value.map { if (it.id == p.id) clean else it })
        // Trocar "usar addons primários" muda DE QUAL perfil vem a lista de
        // fontes fixadas: recarrega o fluxo efetivo na hora.
        _streamPinned.value = readStringListFor("pref_stream_pinned", pinnedOwnerId())
        // O mesmo vale para addons e plugins: a flag muda o dono efetivo, e
        // o debrid recarrega sozinho observando os perfis (ver DebridService).
        _addons.value = readAddonEntries()
        // Lote 2 item 1 (v1.47.0): addons selecionados p/ a pesquisa, por perfil.
        _searchAddonIds.value = readStringList("search_addon_ids_v1")
        _pluginRepos.value = readPluginRepos()
    }

    /**
     * Apaga o perfil e as preferências dele. Nunca apaga o último. O que fica no banco (lista,
     * histórico) quem apaga é o LibraryRepository. Devolve false quando não pôde remover.
     */
    fun removeProfile(id: String): Boolean {
        val list = _profiles.value
        if (list.size <= 1 || list.none { it.id == id }) return false
        val ed = prefs.edit()
        SCOPED_KEYS.forEach { ed.remove(scopedKey(it, id)) }
        // Addons e plugins têm escopo próprio (não entram em SCOPED_KEYS, p/
        // não mudar o backup): a chave do perfil removido sai aqui.
        ed.remove(scopedKey(KEY_ADDONS_V2, id)).remove(scopedKey(KEY_PLUGIN_REPOS, id))
        ed.apply()
        // Debrid: as contas vivem noutro SharedPreferences ("aotv_debrid") —
        // sai só a chave com escopo do perfil removido (ver
        // DebridService.accountsKeyFor); as do principal ficam.
        context.getSharedPreferences("aotv_debrid", Context.MODE_PRIVATE).edit()
            .remove(com.aotv.app.data.debrid.DebridService.accountsKeyFor(id)).apply()
        removeNuvioProfileLink(id)
        saveProfiles(list.filterNot { it.id == id })
        if (_profileId.value == id) selectProfile(_profiles.value.first().id)
        return true
    }

    /**
     * Junta perfis com o mesmo nome (v1.46.1, hotfix): a importação da
     * v1.46.0 renomeou o Principal para o nome do principal do Nuvio sem
     * checar se outro perfil local já tinha esse nome (e o "Adicionar"
     * manual também não checa), deixando duplicados no seletor. Em cada
     * grupo de mesmo nome normalizado fica UM — prioridade: (1) o Principal,
     * (2) o que tem vínculo Nuvio, (3) o primeiro da lista. Os demais saem
     * por [removeProfile] (limpa as chaves do perfil). Roda no init (limpa
     * o estado herdado) e no fim da importação. As linhas do banco (Minha
     * Lista, Continuar assistindo) dos ids removidos ficam órfãs — são
     * chaveadas pelo id morto, inalcançáveis, e não entram em nada.
     */
    fun dedupeProfiles() {
        val groups = _profiles.value.groupBy { it.name.trim().lowercase() }.filterValues { it.size > 1 }
        if (groups.isEmpty()) return
        val links = nuvioProfileLinks
        groups.values.forEach { group ->
            val keeper = group.firstOrNull { it.id == MAIN_PROFILE }
                ?: group.firstOrNull { links.containsKey(it.id) }
                ?: group.first()
            group.filter { it.id != keeper.id }.forEach { removeProfile(it.id) }
        }
    }

    fun selectProfile(id: String) {
        if (_profiles.value.none { it.id == id }) return
        prefs.edit().putString("profile", id).apply()
        _profileId.value = id
        refreshLayout()
    }

    // ── Vínculo perfil local -> perfil do Nuvio ───────────────────────────────
    // Quando a conta Nuvio conecta, os perfis dela viram perfis locais com o mesmo nome
    // e cada um guarda aqui o índice do perfil do Nuvio, para a importação (addons, lista,
    // progresso, debrid, coleções) usar o perfil certo do Nuvio.

    /** Mapa perfil local -> índice do perfil do Nuvio. */
    var nuvioProfileLinks: Map<String, Int>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(KEY_NUVIO_PROFILE_LINKS, null) ?: "{}")
            o.keys().asSequence().associateWith { o.optInt(it, -1) }.filterValues { it >= 0 }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.forEach { (k, v) -> o.put(k, v) }
            prefs.edit().putString(KEY_NUVIO_PROFILE_LINKS, o.toString()).apply()
        }

    /** Índice do perfil do Nuvio vinculado ao perfil local. null = sem vínculo. */
    fun nuvioProfileIndexFor(profileId: String): Int? = nuvioProfileLinks[profileId]

    /** Vincula um perfil local a um perfil do Nuvio. */
    fun setNuvioProfileLink(profileId: String, nuvioIndex: Int) {
        nuvioProfileLinks = nuvioProfileLinks + (profileId to nuvioIndex)
    }

    /** Desfaz o vínculo de um perfil local. */
    fun removeNuvioProfileLink(profileId: String) {
        if (profileId in nuvioProfileLinks) nuvioProfileLinks = nuvioProfileLinks - profileId
    }

    // ── Reprodução (por perfil) ───────────────────────────────────────────────

    /** Áudio preferido das fontes. "any", "dub" ou "leg". */
    var audioPref: String
        get() = prefs.getString(sk("pref_audio"), "any") ?: "any"
        set(value) { prefs.edit().putString(sk("pref_audio"), value).apply() }

    /** Qualidade máxima (0 sem limite, 2160, 1080 ou 720). */
    var maxQuality: Int
        get() = prefs.getInt(sk("pref_max_quality"), 0)
        set(value) { prefs.edit().putInt(sk("pref_max_quality"), value).apply() }

    /** Trailer mudo no destaque da Início. */
    var heroTrailer: Boolean
        get() = prefs.getBoolean(sk("pref_hero_trailer"), true)
        set(value) { prefs.edit().putBoolean(sk("pref_hero_trailer"), value).apply() }

    /** Legenda ligada ou não, lembrada entre episódios e sessões do mesmo perfil. */
    var subtitleOn: Boolean
        get() = prefs.getBoolean(sk("pref_subtitle_on"), false)
        set(value) { prefs.edit().putBoolean(sk("pref_subtitle_on"), value).apply() }

    /** Idioma em que a legenda liga sozinha, código do OpenSubtitles (ver [SubLangs]). */
    var subLang: String
        get() = prefs.getString(sk("pref_sub_lang"), null)?.takeIf { SubLangs.of(it) != null } ?: SubLangs.DEFAULT
        set(value) { prefs.edit().putString(sk("pref_sub_lang"), value).apply() }

    /** Fontes na ordem da preferência do perfil (estável, igual ao sortSources do webOS). */
    fun sortStreams(list: List<com.aotv.app.data.remote.StremioStream>) =
        com.aotv.app.data.remote.sortByPrefs(list, audioPref, maxQuality, { it.label }, { it.qualityRank })

    // ── Trakt (v1.17.0) ───────────────────────────────────────────────────
    // Client ID/secret são DO APARELHO (não por perfil): a conta do Trakt é
    // de cada perfil, mas o app registrado em trakt.tv/oauth/applications é
    // um só. Sessão (tokens, expiração, ligado, usuário) é POR PERFIL, como
    // o Simkl. A sessão antiga ("trakt_v1", JSON cru) foi removida: quem
    // tinha login precisa conectar de novo (o formato mudou e a chave não
    // existe mais). Nenhum destes campos tem valor padrão embutido.

    /** Client ID do Trakt, colado pelo usuário em Configurações. Vazio = desligado. */
    var traktClientId: String
        get() = prefs.getString("trakt_client_id_v1", "") ?: ""
        set(value) { prefs.edit().putString("trakt_client_id_v1", value.trim()).apply() }

    /** Client secret do Trakt, colado pelo usuário. Opcional: sem ele o refresh não roda e o usuário reconecta quando o token expira. */
    var traktClientSecret: String
        get() = secGetGlobal("trakt_client_secret_v1")
        set(value) { secPutGlobal("trakt_client_secret_v1", value.trim()) }

    /** Access token do Trakt do perfil. Vazio sem login. */
    var traktAccessToken: String
        get() = secGet("trakt_access_token_v1")
        set(value) { secPut("trakt_access_token_v1", value) }

    /** Refresh token do Trakt do perfil. Vazio sem login (ou quando o fluxo não devolveu um). */
    var traktRefreshToken: String
        get() = secGet("trakt_refresh_token_v1")
        set(value) { secPut("trakt_refresh_token_v1", value) }

    /** Expiração do access token do perfil (ms desde epoch). 0 = sem token. */
    var traktExpiresAt: Long
        get() = prefs.getLong(sk("trakt_expires_at_v1"), 0L)
        set(value) { prefs.edit().putLong(sk("trakt_expires_at_v1"), value).apply() }

    /** Scrobble do Trakt ligado neste perfil (só vale com login). */
    var traktEnabled: Boolean
        get() = prefs.getBoolean(sk("trakt_enabled_v1"), false)
        set(value) { prefs.edit().putBoolean(sk("trakt_enabled_v1"), value).apply() }

    /** Nome da conta do Trakt conectada neste perfil. Vazio quando o Trakt não deu o nome. */
    var traktUser: String
        get() = prefs.getString(sk("trakt_user_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("trakt_user_v1"), value).apply() }

    // ── Lote 8 — Live TV (v1.18.0) ──────────────────────────────────────────
    // Guia configurável, atualização, exibição de canais, canal reserva,
    // Continuar assistindo, faixa de áudio e catch-up HLS. Tudo por perfil
    // (sk), exceto o formato do stream Xtream, que é GLOBAL (vale p/ todas
    // as contas do aparelho) e por isso NÃO usa sk() nem entra em SCOPED_KEYS.
    // Os fluxos são recarregados na troca de perfil em refreshLayout().

    private val _liveGuideDaysAhead = MutableStateFlow(prefs.getInt(sk("live_guide_days_ahead"), 3))
    /** Dias à frente que o guia permite alcançar (1–7, padrão 3). */
    val liveGuideDaysAheadFlow: StateFlow<Int> = _liveGuideDaysAhead.asStateFlow()
    var liveGuideDaysAhead: Int
        get() = _liveGuideDaysAhead.value
        set(value) { val v = value.coerceIn(1, 7); prefs.edit().putInt(sk("live_guide_days_ahead"), v).apply(); _liveGuideDaysAhead.value = v }

    // Frente 1 (item 1.5, v1.52.0): janela padrão de 48 h para trás (era 1 h)
    // — o índice SQLite aguenta; quem já tinha valor gravado continua com ele.
    private val _liveGuideHoursBack = MutableStateFlow(prefs.getInt(sk("live_guide_hours_back"), 48))
    /** Horas para trás que o guia permite alcançar (0–48, padrão 48). */
    val liveGuideHoursBackFlow: StateFlow<Int> = _liveGuideHoursBack.asStateFlow()
    var liveGuideHoursBack: Int
        get() = _liveGuideHoursBack.value
        set(value) { val v = value.coerceIn(0, 48); prefs.edit().putInt(sk("live_guide_hours_back"), v).apply(); _liveGuideHoursBack.value = v }

    private val _liveRefreshListsHours = MutableStateFlow(prefs.getInt(sk("live_refresh_lists_hours"), 24))
    /** Intervalo da atualização automática das listas, em horas (1–168, padrão 24). */
    val liveRefreshListsHoursFlow: StateFlow<Int> = _liveRefreshListsHours.asStateFlow()
    var liveRefreshListsHours: Int
        get() = _liveRefreshListsHours.value
        set(value) { val v = value.coerceIn(1, 168); prefs.edit().putInt(sk("live_refresh_lists_hours"), v).apply(); _liveRefreshListsHours.value = v }

    private val _liveRefreshEpgHours = MutableStateFlow(prefs.getInt(sk("live_refresh_epg_hours"), 12))
    /** Intervalo da atualização automática do guia, em horas (1–168, padrão 12). */
    val liveRefreshEpgHoursFlow: StateFlow<Int> = _liveRefreshEpgHours.asStateFlow()
    var liveRefreshEpgHours: Int
        get() = _liveRefreshEpgHours.value
        set(value) { val v = value.coerceIn(1, 168); prefs.edit().putInt(sk("live_refresh_epg_hours"), v).apply(); _liveRefreshEpgHours.value = v }

    // FIDAL 7 (lote v1.54.0): modo da atualização automática do guia —
    // 0 intervalo (padrão), 1 desligada, 2 na inicialização, 3 quando
    // desatualizado, 4 manual. As horas continuam valendo p/ 0 e 3.
    private val _liveRefreshEpgMode = MutableStateFlow(prefs.getInt(sk("live_refresh_epg_mode"), 0))
    val liveRefreshEpgModeFlow: StateFlow<Int> = _liveRefreshEpgMode.asStateFlow()
    var liveRefreshEpgMode: Int
        get() = _liveRefreshEpgMode.value
        set(value) { val v = value.coerceIn(0, 4); prefs.edit().putInt(sk("live_refresh_epg_mode"), v).apply(); _liveRefreshEpgMode.value = v }

    // FIDAL 5 (lote v1.54.0): "Usar os logotipos de canais deste guia" —
    // quando ligado, o `<icon>` do `<channel>` do feed XMLTV vence o logo
    // da lista. Desligado (padrão), a lista continua mandando.
    private val _liveEpgUseFeedLogos = MutableStateFlow(prefs.getBoolean(sk("live_epg_use_feed_logos"), false))
    val liveEpgUseFeedLogosFlow: StateFlow<Boolean> = _liveEpgUseFeedLogos.asStateFlow()
    var liveEpgUseFeedLogos: Boolean
        get() = _liveEpgUseFeedLogos.value
        set(value) { prefs.edit().putBoolean(sk("live_epg_use_feed_logos"), value).apply(); _liveEpgUseFeedLogos.value = value }

    // FIDAL 5 (lote v1.54.0): ordem de PRIORIDADE das fontes do guia
    // (subir/descer). GLOBAL de propósito: os feeds vêm das fontes ao vivo
    // (que são globais) — a ordem acompanha elas, não o perfil.
    var liveEpgFeedOrder: List<String>
        get() = runCatching {
            val a = org.json.JSONArray(prefs.getString("live_epg_feed_order_v1", "[]") ?: "[]")
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
        set(value) {
            val a = org.json.JSONArray()
            value.forEach { a.put(it) }
            prefs.edit().putString("live_epg_feed_order_v1", a.toString()).apply()
        }

    /** Sugestões de Assign EPG dispensadas ("canal|guia"), por perfil (FIDAL 5). */
    var liveEpgSuggestDismissed: Set<String>
        get() = runCatching {
            val a = org.json.JSONArray(prefs.getString(sk("live_epg_suggest_dismissed"), "[]") ?: "[]")
            (0 until a.length()).map { a.getString(it) }.toSet()
        }.getOrDefault(emptySet())
        set(value) {
            val a = org.json.JSONArray()
            value.sorted().forEach { a.put(it) }
            prefs.edit().putString(sk("live_epg_suggest_dismissed"), a.toString()).apply()
        }

    /** Toggle "Lembrar última categoria" (FIDAL 8; padrão ligado, como no OwnTV). */
    var browsingLastCategory: Boolean
        get() = prefs.getBoolean(sk("browsing_last_category"), true)
        set(value) { prefs.edit().putBoolean(sk("browsing_last_category"), value).apply() }

    // ── Memória de navegação por seção (FIDAL 8, lote v1.54.0) ──
    // Chaves simples (sem JSON — org.json não existe nos testes e o volume é
    // pequeno). Sem StateFlow: são lidas UMA vez na abertura da seção e
    // escritas ao sair/trocar — não há observador.
    var browseLastGuideCat: String
        get() = prefs.getString(sk("browse_last_guide_cat"), "") ?: ""
        set(value) { prefs.edit().putString(sk("browse_last_guide_cat"), value).apply() }
    var browseLastGuideChan: String
        get() = prefs.getString(sk("browse_last_guide_chan"), "") ?: ""
        set(value) { prefs.edit().putString(sk("browse_last_guide_chan"), value).apply() }
    fun browseLastOnDemandCat(tab: String): String =
        prefs.getString(sk("browse_last_ondemand_${tab}_cat"), "") ?: ""
    fun setBrowseLastOnDemandCat(tab: String, value: String) =
        prefs.edit().putString(sk("browse_last_ondemand_${tab}_cat"), value).apply()
    fun browseLastOnDemandIdx(tab: String): Int =
        prefs.getInt(sk("browse_last_ondemand_${tab}_idx"), 0)
    fun setBrowseLastOnDemandIdx(tab: String, value: Int) =
        prefs.edit().putInt(sk("browse_last_ondemand_${tab}_idx"), value.coerceAtLeast(0)).apply()

    private val _liveShowLogos = MutableStateFlow(prefs.getBoolean(sk("live_show_logos"), true))
    /** Logo do canal visível nas fileiras da aba Ao vivo. */
    val liveShowLogosFlow: StateFlow<Boolean> = _liveShowLogos.asStateFlow()
    var liveShowLogos: Boolean
        get() = _liveShowLogos.value
        set(value) { prefs.edit().putBoolean(sk("live_show_logos"), value).apply(); _liveShowLogos.value = value }

    private val _liveShowNames = MutableStateFlow(prefs.getBoolean(sk("live_show_names"), true))
    /** Nome do canal visível nas fileiras da aba Ao vivo. */
    val liveShowNamesFlow: StateFlow<Boolean> = _liveShowNames.asStateFlow()
    var liveShowNames: Boolean
        get() = _liveShowNames.value
        set(value) { prefs.edit().putBoolean(sk("live_show_names"), value).apply(); _liveShowNames.value = value }

    private val _liveShowNumbers = MutableStateFlow(prefs.getBoolean(sk("live_show_numbers"), false))
    /** Número do canal (tvg-chno) visível nas fileiras da aba Ao vivo. */
    val liveShowNumbersFlow: StateFlow<Boolean> = _liveShowNumbers.asStateFlow()
    var liveShowNumbers: Boolean
        get() = _liveShowNumbers.value
        set(value) { prefs.edit().putBoolean(sk("live_show_numbers"), value).apply(); _liveShowNumbers.value = value }

    private val _liveCleanGroupNames = MutableStateFlow(prefs.getBoolean(sk("live_clean_group_names"), false))
    /** Limpa prefixos tipo "BR | " dos nomes de grupos SÓ na exibição (os dados não mudam). */
    val liveCleanGroupNamesFlow: StateFlow<Boolean> = _liveCleanGroupNames.asStateFlow()
    var liveCleanGroupNames: Boolean
        get() = _liveCleanGroupNames.value
        set(value) { prefs.edit().putBoolean(sk("live_clean_group_names"), value).apply(); _liveCleanGroupNames.value = value }

    private val _liveTimeshiftMin = MutableStateFlow(prefs.getInt(sk("live_timeshift_min"), 0))
    /**
     * OwnTV 9 (lote v1.54.0) — TIMESIFT LOCAL p/ canais SEM catch-up: quantos
     * minutos do stream ficam salvos no aparelho enquanto você assiste
     * (0 = desligado, padrão — o stream é baixado 2× enquanto grava).
     */
    val liveTimeshiftMinFlow: StateFlow<Int> = _liveTimeshiftMin.asStateFlow()
    var liveTimeshiftMin: Int
        get() = _liveTimeshiftMin.value
        set(value) { prefs.edit().putInt(sk("live_timeshift_min"), value.coerceIn(0, 60)).apply(); _liveTimeshiftMin.value = value.coerceIn(0, 60) }

    private val _liveListPreview = MutableStateFlow(prefs.getBoolean(sk("live_list_preview"), false))
    /**
     * OwnTV 10 (lote v1.54.0) — PRÉVIA AO VIVO NA LISTA: o canal em foco
     * (TV) ou com toque longo (celular) toca mudo num painel pequeno.
     * Desligada por padrão (consome dados como um canal tocando).
     */
    val liveListPreviewFlow: StateFlow<Boolean> = _liveListPreview.asStateFlow()
    var liveListPreview: Boolean
        get() = _liveListPreview.value
        set(value) { prefs.edit().putBoolean(sk("live_list_preview"), value).apply(); _liveListPreview.value = value }

    // ── OwnTV item 26 (lote v1.54.0): o que cada tecla faz NO PLAYER AO VIVO ──
    // Por perfil, como as irmãs live_* (as 4 entram no SCOPED_KEYS).

    /** D-pad Cima/Baixo no player: 0 zapa, 1 abre controles + histórico do canal, 2 desligado. */
    private val _liveDpadUpDown = MutableStateFlow(prefs.getInt(sk("live_dpad_updown"), 0))
    val liveDpadUpDownFlow: StateFlow<Int> = _liveDpadUpDown.asStateFlow()
    var liveDpadUpDown: Int
        get() = _liveDpadUpDown.value
        set(value) { val v = value.coerceIn(0, 2); prefs.edit().putInt(sk("live_dpad_updown"), v).apply(); _liveDpadUpDown.value = v }

    /** OK curto no player (com overlay fechado): 0 lista de canais, 1 guia, 2 mostrar controles (comportamento de antes). */
    private val _liveOkShort = MutableStateFlow(prefs.getInt(sk("live_ok_short"), 2))
    val liveOkShortFlow: StateFlow<Int> = _liveOkShort.asStateFlow()
    var liveOkShort: Int
        get() = _liveOkShort.value
        set(value) { val v = value.coerceIn(0, 2); prefs.edit().putInt(sk("live_ok_short"), v).apply(); _liveOkShort.value = v }

    /** OK longo (segurar) no player: 0 desligado, 1 lista de canais, 2 guia, 3 informações do programa. */
    private val _liveOkLong = MutableStateFlow(prefs.getInt(sk("live_ok_long"), 0))
    val liveOkLongFlow: StateFlow<Int> = _liveOkLong.asStateFlow()
    var liveOkLong: Int
        get() = _liveOkLong.value
        set(value) { val v = value.coerceIn(0, 3); prefs.edit().putInt(sk("live_ok_long"), v).apply(); _liveOkLong.value = v }

    /** Inverter CH+/CH− e Cima/Baixo no player (settings_ch_paging do OwnTV). */
    private val _liveChPagingSwap = MutableStateFlow(prefs.getBoolean(sk("live_ch_paging_swap"), false))
    val liveChPagingSwapFlow: StateFlow<Boolean> = _liveChPagingSwap.asStateFlow()
    var liveChPagingSwap: Boolean
        get() = _liveChPagingSwap.value
        set(value) { prefs.edit().putBoolean(sk("live_ch_paging_swap"), value).apply(); _liveChPagingSwap.value = value }

    private val _liveBackupChannel = MutableStateFlow(prefs.getBoolean(sk("live_backup_channel"), true))
    /** Canal reserva ligado: se o canal falhar, tenta outro com o mesmo nome de outra fonte (1 vez). */
    val liveBackupChannelFlow: StateFlow<Boolean> = _liveBackupChannel.asStateFlow()
    var liveBackupChannel: Boolean
        get() = _liveBackupChannel.value
        set(value) { prefs.edit().putBoolean(sk("live_backup_channel"), value).apply(); _liveBackupChannel.value = value }

    private val _liveInContinue = MutableStateFlow(prefs.getBoolean(sk("live_in_continue"), true))
    /** O que é assistido ao vivo entra no Continuar assistindo. */
    val liveInContinueFlow: StateFlow<Boolean> = _liveInContinue.asStateFlow()
    var liveInContinue: Boolean
        get() = _liveInContinue.value
        set(value) { prefs.edit().putBoolean(sk("live_in_continue"), value).apply(); _liveInContinue.value = value }

    private val _liveRememberAudio = MutableStateFlow(prefs.getBoolean(sk("live_remember_audio"), true))
    /** Lembra a última faixa de áudio escolhida em cada canal ao vivo. */
    val liveRememberAudioFlow: StateFlow<Boolean> = _liveRememberAudio.asStateFlow()
    var liveRememberAudio: Boolean
        get() = _liveRememberAudio.value
        set(value) { prefs.edit().putBoolean(sk("live_remember_audio"), value).apply(); _liveRememberAudio.value = value }

    private val _liveCatchupHls = MutableStateFlow(prefs.getBoolean(sk("live_catchup_hls"), false))
    /** Catch-up prefere a variante HLS (.m3u8) do timeshift Xtream em vez de .ts. */
    val liveCatchupHlsFlow: StateFlow<Boolean> = _liveCatchupHls.asStateFlow()
    var liveCatchupHls: Boolean
        get() = _liveCatchupHls.value
        set(value) { prefs.edit().putBoolean(sk("live_catchup_hls"), value).apply(); _liveCatchupHls.value = value }

    private val _liveXtreamFormat = MutableStateFlow(prefs.getString("live_xtream_format", "auto") ?: "auto")
    /** Formato do stream Xtream: "auto" (o da conta), "ts" ou "hls". GLOBAL, do aparelho. */
    val liveXtreamFormatFlow: StateFlow<String> = _liveXtreamFormat.asStateFlow()
    var liveXtreamFormat: String
        get() = _liveXtreamFormat.value
        set(value) { val v = if (value == "ts" || value == "hls") value else "auto"; prefs.edit().putString("live_xtream_format", v).apply(); _liveXtreamFormat.value = v }

    /**
     * Última faixa de áudio escolhida por canal ao vivo (Lote 8, v1.18.0):
     * id do canal → idioma da faixa (ex. "por") ou, sem idioma, o rótulo
     * ("Português"). No máximo 60 canais (os mais recentes); o resto cai no
     * cortar por [at]. Por perfil (SCOPED_KEYS "live_audio_v1"). Sem fluxo:
     * só o player lê e grava, como "last_source_v1".
     */
    var liveAudioPicks: Map<String, LiveAudioPick>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("live_audio_v1"), null) ?: "{}")
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                LiveAudioPick(v.optString("l"), v.optLong("t", 0L))
            }.filterValues { it.lang.isNotBlank() }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.entries.sortedByDescending { it.value.at }.take(60).forEach { (k, p) ->
                o.put(k, org.json.JSONObject().put("l", p.lang).put("t", p.at))
            }
            prefs.edit().putString(sk("live_audio_v1"), o.toString()).apply()
        }

    // ── Lote 9 — Hub da Live TV (v1.19.0) ───────────────────────────────────
    // Grupos de canais favoritos do hub (a estrela no cartão do grupo).
    // Lista de NOMES DE GRUPO como aparecem na tela (com a limpeza de
    // prefixo aplicada, igual a LiveTvViewModel.groups) — se a limpeza
    // ligar/desligar, o nome muda e o favorito pode não casar; é só
    // exibição, o grupo em si não muda. Guardada no mesmo formato de
    // lista JSON das outras prefs de lista (readStringList/writeStringList,
    // como "pref_stream_pinned"). Por perfil (SCOPED_KEYS). Vazio = nenhum
    // favorito. Grupos favoritos sobem p/ o topo do hub e a estrela fica
    // preenchida (ver LiveTvHub.kt).

    private val _liveGroupFavorites = MutableStateFlow(readStringList("live_group_favorites_v1"))
    /** Nomes dos grupos de canais favoritos no hub da Live TV, que avisam quem observa. */
    val liveGroupFavoritesFlow: StateFlow<List<String>> = _liveGroupFavorites.asStateFlow()
    /** Nomes dos grupos de canais favoritos no hub da Live TV. Vazio = nenhum favorito. */
    var liveGroupFavorites: List<String>
        get() = _liveGroupFavorites.value
        set(value) { writeStringList("live_group_favorites_v1", value); _liveGroupFavorites.value = value }

    /** Liga/desliga o favorito de um grupo de canais no hub da Live TV. */
    fun toggleLiveGroupFavorite(group: String) {
        val clean = group.trim()
        if (clean.isBlank()) return
        liveGroupFavorites = if (clean in liveGroupFavorites) liveGroupFavorites - clean else liveGroupFavorites + clean
    }

    // ── PIN parental por grupo (Lote 11, v1.21.0) ─────────────────────────
    // Grupos de canais trancados com o PIN dos pais (o mesmo PIN global de
    // "parental_pin_hash" — sem PIN novo e sem hash novo). A lista guarda só
    // os NOMES dos grupos, como "live_group_favorites_v1" (por perfil,
    // SCOPED_KEYS). Vazio = nenhum grupo trancado. O desbloqueio vale só
    // p/ a sessão (a tela guarda os grupos liberados em memória); fechar o
    // app tranca de novo. NÃO há detecção de conteúdo adulto — o usuário
    // marca os grupos que quer trancar, um por um, no cartão do grupo.

    private val _liveLockedGroups = MutableStateFlow(readStringList("live_locked_groups_v1"))
    /** Nomes dos grupos de canais trancados com o PIN dos pais, que avisam quem observa. */
    val liveLockedGroupsFlow: StateFlow<List<String>> = _liveLockedGroups.asStateFlow()
    /** Nomes dos grupos de canais trancados com o PIN dos pais. Vazio = nenhum trancado. */
    var liveLockedGroups: List<String>
        get() = _liveLockedGroups.value
        set(value) { writeStringList("live_locked_groups_v1", value); _liveLockedGroups.value = value }

    /** O grupo está trancado com o PIN dos pais? */
    fun isLiveGroupLocked(group: String): Boolean = group.trim() in liveLockedGroups

    /** Liga/desliga o cadeado de um grupo de canais. */
    fun toggleLiveGroupLocked(group: String) {
        val clean = group.trim()
        if (clean.isBlank()) return
        liveLockedGroups = if (clean in liveLockedGroups) liveLockedGroups - clean else liveLockedGroups + clean
    }

    /** Destranca um grupo (tira da lista). Usado ao remover o cadeado pelas Configurações. */
    fun unlockLiveGroup(group: String) {
        val clean = group.trim()
        if (clean.isBlank()) return
        liveLockedGroups = liveLockedGroups - clean
    }

    // OwnTV item 22 (lote v1.54.0, correção do review) — identidade ÚNICA do
    // cadeado: a lista pode ter o nome ORIGINAL (cadeado criado na tela
    // Personalizar) ou o EXIBIDO (cadeado criado no cartão da aba, ou grupo
    // renomeado DEPOIS de trancado — com a limpeza de prefixo, "BR | Sports"
    // exibe "Sports"). Quem consulta casa os dois; quem destranca tira os dois.

    /** O grupo está trancado por QUALQUER um dos nomes (original ou exibido)? */
    fun isLiveGroupLockedQualquer(original: String, display: String): Boolean =
        isLiveGroupLocked(original) || (display != original && isLiveGroupLocked(display))

    /** Destranca o grupo pelos DOIS nomes (original e exibido) — destrancar por um lado não deixa o outro na lista. */
    fun unlockLiveGroupQualquer(original: String, display: String) {
        unlockLiveGroup(original)
        if (display.trim().isNotBlank() && display.trim() != original.trim()) unlockLiveGroup(display)
    }

    // ── OwnTV itens 21 e 22 (lote v1.54.0) — PINs separados + categorias ─────
    // Três PINs, não um (evidência OwnTV: "cada bloqueio tem o seu próprio
    // PIN, e nenhum abre outro"): PIN do perfil (pinHash, Lote 3), PIN das
    // Configurações (config/backup/sync e alterações de toque longo) e PIN
    // das categorias (grupos trancados e as alterações da tela Personalizar).
    // Os dois novos ficam POR PERFIL, como hash (mesmo padrão do pinHash:
    // SHA-256 com sal próprio — sais DIFERENTES p/ um hash não abrir outro).
    // "" = PIN não definido (gate desligado).

    private fun hashScopedPin(salt: String, pin: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("$salt:$pin").toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Hash do PIN das Configurações do perfil ativo. "" = não definido. */
    var settingsPinHash: String
        get() = prefs.getString(sk("settings_pin_hash_v1"), "").orEmpty()
        private set(value) { prefs.edit().putString(sk("settings_pin_hash_v1"), value).apply() }

    val hasSettingsPin: Boolean get() = settingsPinHash.isNotBlank()

    fun setSettingsPin(pin: String) { settingsPinHash = hashScopedPin("aotv-settings-pin", pin) }

    fun clearSettingsPin() { settingsPinHash = "" }

    fun checkSettingsPin(pin: String): Boolean =
        settingsPinHash.isNotBlank() && settingsPinHash == hashScopedPin("aotv-settings-pin", pin)

    /** Hash do PIN das categorias do perfil ativo. "" = não definido. */
    var categoryPinHash: String
        get() = prefs.getString(sk("category_pin_hash_v1"), "").orEmpty()
        private set(value) { prefs.edit().putString(sk("category_pin_hash_v1"), value).apply() }

    val hasCategoryPin: Boolean get() = categoryPinHash.isNotBlank()

    fun setCategoryPin(pin: String) { categoryPinHash = hashScopedPin("aotv-category-pin", pin) }

    fun clearCategoryPin() { categoryPinHash = "" }

    fun checkCategoryPin(pin: String): Boolean =
        categoryPinHash.isNotBlank() && categoryPinHash == hashScopedPin("aotv-category-pin", pin)

    /**
     * PIN p/ grupos trancados: o das categorias quando definido (o bloqueio
     * de categoria tem o PIN dele); SEM PIN de categoria, cai no PIN dos
     * pais (compatibilidade com os grupos trancados do Lote 11, que usavam
     * o PIN global).
     */
    fun checkCategoryAccessPin(pin: String): Boolean =
        if (hasCategoryPin) checkCategoryPin(pin) else checkParentalPin(pin)

    val hasCategoryAccessPin: Boolean get() = hasCategoryPin || hasParentalPin

    // Liberação de sessão (OwnTV: "Um PIN correto as libera até você sair do
    // aplicativo ou trocar de perfil"): flag EM MEMÓRIA — morre ao fechar o
    // app e o selectProfile zera (troca de perfil re-trava).
    private val _settingsPinUnlocked = MutableStateFlow(false)
    val settingsPinUnlockedFlow: StateFlow<Boolean> = _settingsPinUnlocked.asStateFlow()
    val settingsPinUnlocked: Boolean get() = _settingsPinUnlocked.value
    fun unlockSettingsForSession() { _settingsPinUnlocked.value = true }

    /** Mesma liberação de sessão p/ o PIN das categorias (tela Personalizar e destranco de grupo). */
    private val _categoryPinUnlocked = MutableStateFlow(false)
    val categoryPinUnlockedFlow: StateFlow<Boolean> = _categoryPinUnlocked.asStateFlow()
    val categoryPinUnlocked: Boolean get() = _categoryPinUnlocked.value
    fun unlockCategoryForSession() { _categoryPinUnlocked.value = true }

    /**
     * Toggle "Pedir o PIN das Configurações nas alterações do toque longo"
     * (OwnTV settings_lock_menus): com isto ligado E o PIN das Configurações
     * definido, as alterações de personalização que NÃO passam pelo hub
     * (cadeado do grupo na aba Ao vivo, tela Personalizar, Gerenciar canais,
     * Personalizar Início) pedem o PIN antes — um PIN correto libera a
     * sessão. Favoritar e reproduzir nunca pedem.
     */
    private val _settingsLockMenus = MutableStateFlow(prefs.getBoolean(sk("settings_lock_menus_v1"), false))
    val settingsLockMenusFlow: StateFlow<Boolean> = _settingsLockMenus.asStateFlow()
    var settingsLockMenus: Boolean
        get() = _settingsLockMenus.value
        set(value) { prefs.edit().putBoolean(sk("settings_lock_menus_v1"), value).apply(); _settingsLockMenus.value = value }

    /** O toque longo/personalização pede o PIN das Configurações agora? (ligado + PIN definido + sessão não liberada). */
    fun menusPedemPin(): Boolean = settingsLockMenus && hasSettingsPin && !settingsPinUnlocked

    // OwnTV item 22 — personalização de CATEGORIAS (grupos de canais), por
    // perfil: ocultar, renomear (mapa nome original → nome exibido) e
    // reordenar (lista de nomes na ordem escolhida; quem não está nela segue
    // a ordem natural depois). Bloquear usa a lista liveLockedGroups de cima.
    // A aba Ao vivo aplica na montagem da vista (LiveTvViewModel).

    private val _liveHiddenGroups = MutableStateFlow(readStringList("live_hidden_groups_v1"))
    /** Grupos ocultos na aba Ao vivo (some o cartão/grupo, não os canais da lista "Todos"). */
    val liveHiddenGroupsFlow: StateFlow<List<String>> = _liveHiddenGroups.asStateFlow()
    var liveHiddenGroups: List<String>
        get() = _liveHiddenGroups.value
        set(value) { writeStringList("live_hidden_groups_v1", value); _liveHiddenGroups.value = value }

    fun toggleLiveGroupHidden(group: String) {
        val clean = group.trim()
        if (clean.isBlank()) return
        liveHiddenGroups = if (clean in liveHiddenGroups) liveHiddenGroups - clean else liveHiddenGroups + clean
    }

    /** Mapa grupo original → nome exibido. Quem não está no mapa mostra o original. */
    var liveGroupCustomNames: Map<String, String>
        get() = readStringMap("live_group_names_v1")
        set(value) { writeStringMap("live_group_names_v1", value) }

    fun setLiveGroupName(original: String, custom: String) {
        val m = liveGroupCustomNames.toMutableMap()
        val clean = custom.trim()
        if (clean.isBlank() || clean == original.trim()) m.remove(original.trim()) else m[original.trim()] = clean
        liveGroupCustomNames = m
    }

    /**
     * Ordem manual dos grupos (nomes originais). A tela Personalizar monta a
     * lista COMPLETA na ordem exibida (com a troca ▲▼ aplicada) e grava aqui;
     * quem não está na lista vem depois, na ordem natural
     * ([com.aotv.app.ui.live.BulkRename.ordenarGrupos]).
     */
    private val _liveGroupOrder = MutableStateFlow(readStringList("live_group_order_v1"))
    val liveGroupOrderFlow: StateFlow<List<String>> = _liveGroupOrder.asStateFlow()
    var liveGroupOrder: List<String>
        get() = _liveGroupOrder.value
        set(value) { writeStringList("live_group_order_v1", value); _liveGroupOrder.value = value }

    // ── Lote 12 — Live TV parte 2 (v1.22.0, Frente 1) ─────────────────────
    // Multiview, gerenciar canais, Assign EPG + time shift e logo próprio
    // por canal. Tudo por perfil (sk + SCOPED_KEYS). Os mapas são JSON
    // (canal → valor) no mesmo padrão de "live_audio_v1"; as listas usam
    // readStringList/writeStringList. Sem fluxo p/ os mapas: quem lê é o
    // repositório ao montar a lista de exibição (ver LiveTvRepository).
    // As listas (ocultos e ordem) têm fluxo: a aba Ao vivo reage na hora.

    private val _liveMultiviewLayout = MutableStateFlow(prefs.getInt(sk("live_multiview_layout"), 1))
    /** Canais na tela do Multiview: 1, 2 ou 4 (padrão 1). Fora da faixa volta p/ 1. */
    val liveMultiviewLayoutFlow: StateFlow<Int> = _liveMultiviewLayout.asStateFlow()
    var liveMultiviewLayout: Int
        get() = _liveMultiviewLayout.value
        set(value) { val v = if (value == 2 || value == 4) value else 1; prefs.edit().putInt(sk("live_multiview_layout"), v).apply(); _liveMultiviewLayout.value = v }

    // Lote 2 item 2 (v1.47.0) — addons de TV visíveis na aba Ao vivo (ids de
    // addon). null = todos os addons ligados (sem filtro); vazio = nenhum.
    private fun readLiveVisibleAddonIds(): Set<String>? = prefs.getStringSet(sk("live_visible_addon_ids_v1"), null)?.toSet()
    private val _liveVisibleAddonIds = MutableStateFlow(readLiveVisibleAddonIds())
    val liveVisibleAddonIdsFlow: StateFlow<Set<String>?> = _liveVisibleAddonIds.asStateFlow()
    var liveVisibleAddonIds: Set<String>?
        get() = _liveVisibleAddonIds.value
        set(value) {
            val ed = prefs.edit()
            if (value == null) ed.remove(sk("live_visible_addon_ids_v1"))
            else ed.putStringSet(sk("live_visible_addon_ids_v1"), value.toSet())
            ed.apply()
            _liveVisibleAddonIds.value = value
        }

    // Lote 2 item 7 (v1.47.0) — estilo da aba Ao vivo: "novo" (destaque do
    // programa + lista de canais, referência Arvio TV), "aotv" (cartões por
    // grupo + fileiras, o padrão antigo, agora alternativa) ou "bestcine"
    // (grade de canais + barra lateral de categorias + busca de programa no
    // EPG + zapping por canal). Redesign Lote 2 (v1.50.0): o padrão virou o
    // estilo novo dos outros apps; o AOTV atual ficou como segunda opção.
    // Por perfil. Perfis que já gravaram "aotv" continuam no estilo antigo.
    private val _liveStyle = MutableStateFlow(prefs.getString(sk("live_style_v1"), "novo") ?: "novo")
    val liveStyleFlow: StateFlow<String> = _liveStyle.asStateFlow()
    var liveStyle: String
        get() = _liveStyle.value
        set(value) {
            val clean = when (value) {
                "bestcine" -> "bestcine"
                "aotv" -> "aotv"
                else -> "novo"
            }
            prefs.edit().putString(sk("live_style_v1"), clean).apply(); _liveStyle.value = clean
        }

    // Redesign Lote 2 (v1.50.0) — estilo da aba Esportes: "novo" (jogo em
    // destaque no herói + jogos agrupados por liga + selo AO VIVO vermelho,
    // referência Arvio TV) ou "classico" (lista plana de cards, o padrão
    // antigo, agora alternativa). Por perfil.
    private val _sportsStyle = MutableStateFlow(prefs.getString(sk("sports_style_v1"), "novo") ?: "novo")
    val sportsStyleFlow: StateFlow<String> = _sportsStyle.asStateFlow()
    var sportsStyle: String
        get() = _sportsStyle.value
        set(value) {
            val clean = if (value == "classico") "classico" else "novo"
            prefs.edit().putString(sk("sports_style_v1"), clean).apply(); _sportsStyle.value = clean
        }

    private val _liveHiddenChannels = MutableStateFlow(readStringList("live_hidden_channels_v1"))
    /** Ids dos canais ocultos pelo usuário — somem de todas as vistas (hub, grade, lista, busca, guia e player). */
    val liveHiddenChannelsFlow: StateFlow<List<String>> = _liveHiddenChannels.asStateFlow()
    var liveHiddenChannels: List<String>
        get() = _liveHiddenChannels.value
        set(value) { writeStringList("live_hidden_channels_v1", value); _liveHiddenChannels.value = value }

    /** Oculta ou mostra um canal. */
    fun toggleLiveChannelHidden(channelId: String) {
        if (channelId.isBlank()) return
        liveHiddenChannels = if (channelId in liveHiddenChannels) liveHiddenChannels - channelId else liveHiddenChannels + channelId
    }

    private val _liveChannelOrder = MutableStateFlow(readStringList("live_channel_order_v1"))
    /** Ordem própria dos canais (ids, na ordem de exibição). Canal fora da lista fica depois, na ordem da fonte. */
    val liveChannelOrderFlow: StateFlow<List<String>> = _liveChannelOrder.asStateFlow()
    var liveChannelOrder: List<String>
        get() = _liveChannelOrder.value
        set(value) { writeStringList("live_channel_order_v1", value); _liveChannelOrder.value = value }

    /** Nome próprio de um canal (vazio = o nome da lista). */
    var liveChannelNames: Map<String, String>
        get() = readStringMap("live_channel_names_v1")
        set(value) { writeStringMap("live_channel_names_v1", value) }

    /** Renomeia um canal (nome em branco volta ao nome da lista). */
    fun setLiveChannelName(channelId: String, name: String) {
        if (channelId.isBlank()) return
        val m = liveChannelNames.toMutableMap()
        if (name.isBlank()) m.remove(channelId) else m[channelId] = name.trim()
        liveChannelNames = m
    }

    /** Grupo próprio de um canal (vazio = o grupo da lista). */
    var liveChannelGroups: Map<String, String>
        get() = readStringMap("live_channel_groups_v1")
        set(value) { writeStringMap("live_channel_groups_v1", value) }

    /** Muda o grupo de um canal (grupo em branco volta ao grupo da lista). */
    fun setLiveChannelGroup(channelId: String, group: String) {
        if (channelId.isBlank()) return
        val m = liveChannelGroups.toMutableMap()
        if (group.isBlank()) m.remove(channelId) else m[channelId] = group.trim()
        liveChannelGroups = m
    }

    /** Número próprio de um canal (id → número). */
    var liveChannelNumbers: Map<String, Int>
        get() = readStringMap("live_channel_numbers_v1").mapNotNull { (k, v) -> v.toIntOrNull()?.let { k to it } }.toMap()
        set(value) { writeStringMap("live_channel_numbers_v1", value.mapValues { it.value.toString() }) }

    /** Renumera um canal (null ou ≤ 0 volta ao número da lista). */
    fun setLiveChannelNumber(channelId: String, number: Int?) {
        if (channelId.isBlank()) return
        val m = liveChannelNumbers.toMutableMap()
        if (number == null || number <= 0) m.remove(channelId) else m[channelId] = number
        liveChannelNumbers = m
    }

    /** EPG associado manualmente a um canal (id do canal → id do guia). */
    var liveEpgAssign: Map<String, String>
        get() = readStringMap("live_epg_assign_v1")
        set(value) { writeStringMap("live_epg_assign_v1", value) }

    /** Associa uma fonte de EPG a um canal (id em branco desfaz a associação). */
    fun setLiveEpgAssign(channelId: String, epgId: String) {
        if (channelId.isBlank()) return
        val m = liveEpgAssign.toMutableMap()
        if (epgId.isBlank()) m.remove(channelId) else m[channelId] = epgId.trim()
        liveEpgAssign = m
    }

    /**
     * Deslocamento do guia por canal, em MINUTOS (Frente 1, item 1.4, v1.52.0:
     * passo de 30 min; antes eram horas inteiras em live_epg_shift_v1). A
     * chave antiga migra na carga (horas → minutos) e sai do arquivo.
     */
    var liveEpgShiftMinutes: Map<String, Int>
        get() = readStringMap("live_epg_shift_min_v1").mapNotNull { (k, v) -> v.toIntOrNull()?.takeIf { it in -1440..1440 }?.let { k to it } }.toMap()
        set(value) { writeStringMap("live_epg_shift_min_v1", value.mapValues { it.value.toString() }) }

    /** Desloca o guia de um canal em minutos (passo 30 min, -24 h..+24 h; 0 limpa). */
    fun setLiveEpgShift(channelId: String, minutes: Int) {
        if (channelId.isBlank()) return
        val m = liveEpgShiftMinutes.toMutableMap()
        if (minutes == 0) m.remove(channelId) else m[channelId] = minutes.coerceIn(-1440, 1440)
        liveEpgShiftMinutes = m
    }

    /** Logo próprio de um canal (id → URL). Vazio = a logo da lista. */
    var liveChannelLogos: Map<String, String>
        get() = readStringMap("live_channel_logos_v1")
        set(value) { writeStringMap("live_channel_logos_v1", value) }

    /** Troca a logo de um canal (URL em branco volta à logo da lista). */
    fun setLiveChannelLogo(channelId: String, url: String) {
        if (channelId.isBlank()) return
        val m = liveChannelLogos.toMutableMap()
        if (url.isBlank()) m.remove(channelId) else m[channelId] = url.trim()
        liveChannelLogos = m
    }

    // ── MDBList / AniList / TheTVDB (v1.17.0) ───────────────────────────────
    // Mesmo padrão do Trakt: chave de conta é DO APARELHO (a chave de API
    // ou o client ID é um só p/ o aparelho), sessão e toggles são POR
    // PERFIL (sk). Os nomes das chaves são os dos companions dos serviços
    // (MDBListService.PREF_*, AniListService.PREF_*, TvdbService.PREF_*),
    // repetidos aqui como literais, no mesmo padrão dos vars do Trakt —
    // se um lado mudar, o outro tem que mudar junto. Nenhum destes campos
    // tem valor padrão embutido; vazio = serviço desligado. As chaves
    // antigas da Fase D ("mdblist_key_v1", "anilist_v1") continuam onde
    // estão, inertes: os serviços novos NÃO as leem.

    /** Chave de API do MDBList, colada pelo usuário. Vazio = desligado. */
    var mdbListApiKey: String
        get() = secGetGlobal("mdblist_api_key")
        set(value) { secPutGlobal("mdblist_api_key", value.trim()) }

    /** MDBList ligado neste perfil (só vale com chave de API). */
    var mdbListEnabled: Boolean
        get() = prefs.getBoolean(sk("mdblist_enabled"), false)
        set(value) { prefs.edit().putBoolean(sk("mdblist_enabled"), value).apply() }

    /** Fontes de nota do MDBList ativas neste perfil, em CSV. "" = padrão do serviço. */
    var mdbListRatingSources: String
        get() = prefs.getString(sk("mdblist_rating_sources"), "") ?: ""
        set(value) { prefs.edit().putString(sk("mdblist_rating_sources"), value).apply() }

    // Lote 21 — "Picked for you" explicável (v1.31.0): 👍/👎 por título e
    // favoritos do gosto ("tastePick"), por perfil, em CSV "tmdbId:TIPO"
    // (ex.: "123:MOVIE,456:SERIES"). Vazio = sem sinal. O 👍/👎 alimenta
    // as recomendações (👎 some da lista, 👍 e favoritos viram sementes) e
    // a tela "O que molda suas recomendações" explica as regras.
    /** Títulos com 👍 neste perfil (CSV "tmdbId:TIPO"). */
    var tasteLikes: String
        get() = prefs.getString(sk("taste_likes_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("taste_likes_v1"), value).apply() }
    /** Títulos com 👎 neste perfil (CSV "tmdbId:TIPO") — nunca recomendados. */
    var tasteDislikes: String
        get() = prefs.getString(sk("taste_dislikes_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("taste_dislikes_v1"), value).apply() }
    /** Favoritos do gosto neste perfil (CSV "tmdbId:TIPO", 3+ p/ valer). */
    var tasteFavorites: String
        get() = prefs.getString(sk("taste_favorites_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("taste_favorites_v1"), value).apply() }

    // Lote 21 — Trailers (v1.31.0): autoplay no topo do detalhe, só no
    // Wi-Fi por padrão. Desligado, o trailer só toca no botão ▷ Trailer.
    // Lote 22 (v1.32.0, item 7 — teste do Davi na v1.31.0): o default era
    // `true` e o trailer autoplayava ao entrar no conteúdo — o Davi não
    // quer. Default agora é `false`: só toca sozinho quem LIGAR o
    // interruptor em Reprodução. Quem já ligou não muda nada (só o default
    // de quem nunca mexeu).
    /** Trailer toca sozinho no detalhe, alguns segundos após abrir (padrão: desligado). */
    var trailerAutoplay: Boolean
        get() = prefs.getBoolean(sk("pref_trailer_autoplay"), false)
        set(value) { prefs.edit().putBoolean(sk("pref_trailer_autoplay"), value).apply() }
    /** Autoplay do trailer só no Wi-Fi (padrão: ligado). */
    var trailerAutoplayWifiOnly: Boolean
        get() = prefs.getBoolean(sk("pref_trailer_autoplay_wifi_only"), true)
        set(value) { prefs.edit().putBoolean(sk("pref_trailer_autoplay_wifi_only"), value).apply() }

    // ── Lote 22 (v1.32.0) — Controle remoto, Send to TV, Watch Next,
    // gamepad e player externo ───────────────────────────────────────────
    // Watch Next e gamepad são do APARELHO (não do perfil): o launcher da
    // TV e o controle físico não mudam com o perfil. O player externo é
    // POR PERFIL (entra no SCOPED_KEYS, acima) — cada perfil escolhe o seu.
    private val _watchNextEnabled = MutableStateFlow(prefs.getBoolean("watch_next_enabled_v1", true))
    /** "Continuar assistindo" no launcher da TV (Watch Next). Padrão: ligado. */
    val watchNextEnabledFlow: StateFlow<Boolean> = _watchNextEnabled.asStateFlow()
    var watchNextEnabled: Boolean
        get() = _watchNextEnabled.value
        set(value) { prefs.edit().putBoolean("watch_next_enabled_v1", value).apply(); _watchNextEnabled.value = value }

    private val _gamepadPreset = MutableStateFlow(prefs.getString("gamepad_preset_v1", "auto") ?: "auto")
    /** Preset de gamepad ("auto" = pelo modelo do aparelho, ou o id do preset). */
    val gamepadPresetFlow: StateFlow<String> = _gamepadPreset.asStateFlow()
    var gamepadPreset: String
        get() = _gamepadPreset.value
        set(value) { prefs.edit().putString("gamepad_preset_v1", value).apply(); _gamepadPreset.value = value }

    private val _gamepadMappingJson = MutableStateFlow(prefs.getString("gamepad_mapping_v1", "") ?: "")
    /** Mapeamento manual de botões do gamepad (JSON ação -> keyCode). Vazio = só o preset. */
    val gamepadMappingJsonFlow: StateFlow<String> = _gamepadMappingJson.asStateFlow()
    var gamepadMappingJson: String
        get() = _gamepadMappingJson.value
        set(value) { prefs.edit().putString("gamepad_mapping_v1", value).apply(); _gamepadMappingJson.value = value }

    // OwnTV item 26 (lote v1.54.0): atalhos do controle remoto atribuííveis —
    // GLOBAIS como o gamepad (o controle é do aparelho, não do perfil).
    // Modelo/persistência em RemoteShortcuts.kt; a MainActivity despacha e
    // MoviesNavigation/LivePlayerScreen executam.
    private val _remoteShortcutsJson = MutableStateFlow(prefs.getString(RemoteShortcuts.KEY, "") ?: "")
    val remoteShortcutsJsonFlow: StateFlow<String> = _remoteShortcutsJson.asStateFlow()
    var remoteShortcutsJson: String
        get() = _remoteShortcutsJson.value
        set(value) { prefs.edit().putString(RemoteShortcuts.KEY, value).apply(); _remoteShortcutsJson.value = value }

    private val _externalPlayerDefaultMovie = MutableStateFlow(prefs.getString(sk("external_player_default_movie"), "") ?: "")
    /** Pacote do player externo padrão p/ filmes ("" = sem padrão: pergunta ou usa o primeiro instalado). */
    val externalPlayerDefaultMovieFlow: StateFlow<String> = _externalPlayerDefaultMovie.asStateFlow()
    var externalPlayerDefaultMovie: String
        get() = _externalPlayerDefaultMovie.value
        set(value) { prefs.edit().putString(sk("external_player_default_movie"), value).apply(); _externalPlayerDefaultMovie.value = value }

    private val _externalPlayerDefaultSeries = MutableStateFlow(prefs.getString(sk("external_player_default_series"), "") ?: "")
    /** Pacote do player externo padrão p/ séries ("" = sem padrão: pergunta ou usa o primeiro instalado). */
    val externalPlayerDefaultSeriesFlow: StateFlow<String> = _externalPlayerDefaultSeries.asStateFlow()
    var externalPlayerDefaultSeries: String
        get() = _externalPlayerDefaultSeries.value
        set(value) { prefs.edit().putString(sk("external_player_default_series"), value).apply(); _externalPlayerDefaultSeries.value = value }

    private val _externalPlayerByTitle = MutableStateFlow(prefs.getString(sk("external_player_by_title"), "") ?: "")
    /** Player externo por título (JSON "tmdbId:TIPO" -> pacote). "" = nenhum título fixado. */
    val externalPlayerByTitleFlow: StateFlow<String> = _externalPlayerByTitle.asStateFlow()
    var externalPlayerByTitle: String
        get() = _externalPlayerByTitle.value
        set(value) { prefs.edit().putString(sk("external_player_by_title"), value).apply(); _externalPlayerByTitle.value = value }

    private val _externalPlayerAsk = MutableStateFlow(prefs.getBoolean(sk("external_player_ask"), true))
    /** Perguntar qual player externo usar quando houver mais de um instalado (padrão: sim). */
    val externalPlayerAskFlow: StateFlow<Boolean> = _externalPlayerAsk.asStateFlow()
    var externalPlayerAsk: Boolean
        get() = _externalPlayerAsk.value
        set(value) { prefs.edit().putBoolean(sk("external_player_ask"), value).apply(); _externalPlayerAsk.value = value }

    /** Client ID do AniList, colado pelo usuário. Vazio = desligado. */
    var anilistClientId: String
        get() = prefs.getString("anilist_client_id", "") ?: ""
        set(value) { prefs.edit().putString("anilist_client_id", value.trim()).apply() }

    /** Access token do AniList do perfil. Vazio sem login. */
    var anilistAccessToken: String
        get() = secGet("anilist_access_token")
        set(value) { secPut("anilist_access_token", value) }

    /** AniList ligado neste perfil (só vale com login). */
    var anilistEnabled: Boolean
        get() = prefs.getBoolean(sk("anilist_enabled"), false)
        set(value) { prefs.edit().putBoolean(sk("anilist_enabled"), value).apply() }

    /** Chave de API do TheTVDB, colada pelo usuário. Vazio = desligado. */
    var tvdbApiKey: String
        get() = secGetGlobal("tvdb_api_key")
        set(value) { secPutGlobal("tvdb_api_key", value.trim()) }

    /** Token de auth do TheTVDB, cacheado (renovado pelo serviço). Vazio sem login. */
    var tvdbAuthToken: String
        get() = secGetGlobal("tvdb_auth_token")
        set(value) { secPutGlobal("tvdb_auth_token", value) }

    /** Expiração do token do TheTVDB (ms desde epoch). 0 = sem token. */
    var tvdbTokenExpiry: Long
        get() = prefs.getLong("tvdb_token_expiry", 0L)
        set(value) { prefs.edit().putLong("tvdb_token_expiry", value).apply() }

    /** Ordem de episódios do TheTVDB neste perfil: "official", "dvd" ou "absolute". */
    var tvdbOrdering: String
        get() = prefs.getString(sk("tvdb_episode_ordering"), "official") ?: "official"
        set(value) { prefs.edit().putString(sk("tvdb_episode_ordering"), value).apply() }

    /** Ordenação do TheTVDB ligada neste perfil (só vale com chave de API). */
    var tvdbOrderingEnabled: Boolean
        get() = prefs.getBoolean(sk("tvdb_ordering_enabled"), false)
        set(value) { prefs.edit().putBoolean(sk("tvdb_ordering_enabled"), value).apply() }

    /** Avaliação pós-filme ligada neste perfil (o diálogo é de outra frente). */
    var postPlayRatingEnabled: Boolean
        get() = prefs.getBoolean(sk("post_play_rating_enabled"), false)
        set(value) { prefs.edit().putBoolean(sk("post_play_rating_enabled"), value).apply() }

    // ── Lote 10 — VPN e Watch Party (v1.20.0, Frente 3) ──────────────────
    // Perfis de VPN importados pelo usuário (ver VpnProfileStore): o JSON
    // de `vpn_profiles_v1` guarda metadados + segredos e é chave SECRETA
    // (só viaja no backup/sync com o toggle de segredos). O escopo vive
    // DENTRO de cada perfil ("app" = só o AOTV, "device" = todo o aparelho).
    // A sessão da Watch Party (`party_session_v1`) é local e efêmera.

    /** Perfis de VPN (JSON array de VpnProfile, com segredos embutidos). "[]" = nenhum perfil. */
    var vpnProfilesJson: String
        get() = secGet("vpn_profiles_v1").ifBlank { "[]" }
        set(value) { secPut("vpn_profiles_v1", value) }

    /** Id do perfil de VPN ativo. "" = nenhum. */
    var vpnActiveProfileId: String
        get() = prefs.getString(sk("vpn_active_profile_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("vpn_active_profile_v1"), value).apply() }

    /** Ligar o perfil de VPN ativo ao abrir o app. Só vale quando a conexão existir (sem motor, sem efeito). */
    var vpnAutoConnect: Boolean
        get() = prefs.getBoolean(sk("vpn_auto_connect_v1"), false)
        set(value) { prefs.edit().putBoolean(sk("vpn_auto_connect_v1"), value).apply() }

    /** Sessão atual da Watch Party (JSON {"code","role","createdAt"}). "" = sem sessão. */
    var partySessionJson: String
        get() = prefs.getString(sk("party_session_v1"), "") ?: ""
        set(value) { prefs.edit().putString(sk("party_session_v1"), value).apply() }

    /** Microfone da Watch Party ligado neste perfil (padrão: ligado). */
    var partyVoiceEnabled: Boolean
        get() = prefs.getBoolean(sk("party_voice_v1"), true)
        set(value) { prefs.edit().putBoolean(sk("party_voice_v1"), value).apply() }

    /** Câmera da Watch Party ligada neste perfil (padrão: desligada). */
    var partyCameraEnabled: Boolean
        get() = prefs.getBoolean(sk("party_camera_v1"), false)
        set(value) { prefs.edit().putBoolean(sk("party_camera_v1"), value).apply() }

    /** "Catch up" automático a 1,5× ligado neste perfil (padrão: ligado). */
    var partyCatchUpEnabled: Boolean
        get() = prefs.getBoolean(sk("party_catchup_v1"), true)
        set(value) { prefs.edit().putBoolean(sk("party_catchup_v1"), value).apply() }

    // ── Lote 19 — Relay TURN da Watch Party (v1.29.0, DO APARELHO) ───────
    // Conta de TURN DO USUÁRIO (URL + usuário + senha), colada por ele em
    // Configurações. Vazio = sem relay (a sala só funciona em P2P direto:
    // mesma rede Wi-Fi ou NAT aberto). NUNCA há valor embutido. NÃO vai p/
    // SCOPED_KEYS (não viaja no backup/sync) e NÃO é lida por nenhuma
    // outra frente: só o PartyCallManager monta os ICE servers com ela.
    /** URL do TURN do usuário (ex.: turn:seu-servidor:3478). "" = sem relay. */
    var partyTurnUrl: String
        get() = prefs.getString("party_turn_url_v1", "") ?: ""
        set(value) { prefs.edit().putString("party_turn_url_v1", value.trim()).apply() }

    /** Usuário do TURN do usuário. "" = sem autenticação. */
    var partyTurnUsername: String
        get() = prefs.getString("party_turn_username_v1", "") ?: ""
        set(value) { prefs.edit().putString("party_turn_username_v1", value.trim()).apply() }

    /** Senha do TURN do usuário. "" = sem autenticação. */
    var partyTurnPassword: String
        get() = prefs.getString("party_turn_password_v1", "") ?: ""
        set(value) { prefs.edit().putString("party_turn_password_v1", value).apply() }

    // CinemaOS 18 (Lote 19, v1.54.1) — servidor de sinalização "pela
    // internet" (self-hosted, do usuário). Global do APARELHO e FORA do
    // backup/sync de propósito (como o endereço do TURN): é infraestrutura
    // do aparelho, não preferência de tela.
    /** Endereço do servidor de sinalização do usuário ("" = não configurado). */
    var partyInternetServer: String
        get() = prefs.getString("party_internet_server_v1", "") ?: ""
        set(value) { prefs.edit().putString("party_internet_server_v1", value.trim()).apply() }

    // ── Lote 19 — Social Hub (v1.29.0, item 2) ───────────────────────────
    // Amigos locais, "quer assistir" e film nights (JSON arrays, por
    // perfil — ver SocialHubStore). Sem segredo: só nomes e títulos.

    /** Amigos locais (JSON array de SocialFriend). "[]" = nenhum amigo. */
    var socialFriendsJson: String
        get() = prefs.getString(sk("social_friends_v1"), "[]") ?: "[]"
        set(value) { prefs.edit().putString(sk("social_friends_v1"), value).apply() }

    /** Títulos que os amigos querem assistir (JSON array de FriendWant). "[]" = nenhum. */
    var socialWantsJson: String
        get() = prefs.getString(sk("social_wants_v1"), "[]") ?: "[]"
        set(value) { prefs.edit().putString(sk("social_wants_v1"), value).apply() }

    /** Film nights agendadas (JSON array de FilmNight). "[]" = nenhuma. */
    var socialFilmNightsJson: String
        get() = prefs.getString(sk("social_film_nights_v1"), "[]") ?: "[]"
        set(value) { prefs.edit().putString(sk("social_film_nights_v1"), value).apply() }

    // ── Fase D — trackers, Discord e servidores de mídia (por perfil) ─────────
    // Sessões em JSON cru, como o Trakt. IDs/chaves são configuráveis pelo usuário
    // em Configurações e NUNCA vão para o código (regra dura do projeto): vazio =
    // serviço desligado. Nenhum destes campos tem valor padrão embutido.
    /** Sessão do SIMKL do perfil (JSON cru: access/refresh/expires/user). */
    var simklSession: String
        get() = secGet("simkl_v1")
        set(value) { secPut("simkl_v1", value) }

    /** Client ID do SIMKL, colado pelo usuário em Configurações. Vazio = desligado. */
    var simklClientId: String
        get() = secGet("simkl_client_id_v1")
        set(value) { prefs.edit().putString(sk("simkl_client_id_v1"), value.trim()).apply() }

    /** Chave de API do MDBList, colada pelo usuário. Vazio = desligado. */
    var mdblistApiKey: String
        get() = secGet("mdblist_key_v1")
        set(value) { secPut("mdblist_key_v1", value.trim()) }

    /** Token do AniList do perfil (JSON cru). Vazio sem login. */
    var anilistSession: String
        get() = secGet("anilist_v1")
        set(value) { secPut("anilist_v1", value) }

    /** Token do WeTrakr do perfil (JSON cru). Vazio sem login. */
    var wetrakrSession: String
        get() = secGet("wetrakr_v1")
        set(value) { secPut("wetrakr_v1", value) }

    /** Token do PublicMetaDB do perfil (JSON cru). Vazio sem login. */
    var publicMetaDbSession: String
        get() = secGet("publicmetadb_v1")
        set(value) { secPut("publicmetadb_v1", value) }

    /** Sessão do Discord do perfil (JSON cru). Vazio sem login. */
    var discordSession: String
        get() = secGet("discord_v1")
        set(value) { secPut("discord_v1", value) }

    /** Servidor Jellyfin do perfil (JSON cru: url/userId/token/user). Vazio sem servidor. */
    var jellyfinSession: String
        get() = secGet("jellyfin_v1")
        set(value) { secPut("jellyfin_v1", value) }

    /** Servidor Emby do perfil (JSON cru: url/userId/token/user). Vazio sem servidor. */
    var embySession: String
        get() = secGet("emby_v1")
        set(value) { secPut("emby_v1", value) }

    var platformMode: PlatformMode
        get() = PlatformMode.valueOf(prefs.getString("platform_mode", PlatformMode.AUTO.name)!!)
        set(value) { prefs.edit().putString("platform_mode", value.name).apply() }

    /**
     * Já passou pela tela de nome + plataforma na primeira abertura. Só pergunta uma vez.
     * Sem a chave ainda (app nunca gravou nada), o padrão olha se já existe QUALQUER
     * preferência salva. Instalação zerada = prefs vazio = pergunta. Quem já usa o app
     * (ou restaurou backup) já tem alguma chave salva, então não pergunta de novo.
     */
    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", prefs.all.isNotEmpty())
        set(value) { prefs.edit().putBoolean("onboarded", value).apply() }

    // ── Tema (do aparelho) ───────────────────────────────────────────────────
    // Paleta de cores do app (Fase A, Frente 3). É do aparelho, não do perfil:
    // troca o app inteiro e vale para todo mundo que usa o aparelho. O id
    // guardado aqui é o [com.aotv.app.ui.theme.AotvPalette.id]; id desconhecido
    // volta ao Padrão na leitura (ver AotvPalette.fromId).

    private val _themePalette = MutableStateFlow(
        prefs.getString(KEY_THEME_PALETTE, DEFAULT_THEME_PALETTE) ?: DEFAULT_THEME_PALETTE,
    )
    /** Id da paleta ativa, que avisa quem observa. */
    val themePalette: StateFlow<String> = _themePalette.asStateFlow()

    /** Id da paleta ativa. Gravar aqui já avisa quem observa. */
    var themePaletteId: String
        get() = _themePalette.value
        set(value) { prefs.edit().putString(KEY_THEME_PALETTE, value).apply(); _themePalette.value = value }

    // Lote 24 (v1.34.0), item 1 — AMOLED puro (global, do aparelho):
    // preto puro por cima do tema escolhido. A MainActivity resolve a
    // paleta final com resolveLote24Palette(themeId, amoled).
    private val _homeAmoled = MutableStateFlow(prefs.getBoolean("home_amoled_v1", false))
    val homeAmoledFlow: StateFlow<Boolean> = _homeAmoled.asStateFlow()
    var homeAmoled: Boolean
        get() = _homeAmoled.value
        set(value) { prefs.edit().putBoolean("home_amoled_v1", value).apply(); _homeAmoled.value = value }

    // Lote 25 (v1.35.0), item 4 — Tour de boas-vindas (global, do aparelho):
    // false até o usuário ver (ou pular) o tour na primeira abertura após
    // a v1.35.0. NÃO vai p/ SCOPED_KEYS: o tour é do aparelho, não do perfil.
    var onboardingTourSeenV1: Boolean
        get() = prefs.getBoolean("onboarding_tour_seen_v1", false)
        set(value) { prefs.edit().putBoolean("onboarding_tour_seen_v1", value).apply() }

    // ── Tema personalizado (Lote 3, v1.11.0) — do aparelho, como o tema ─────
    // As 6 cores editáveis (ver CustomThemeColors); o resto da paleta é
    // derivado delas em derivedCustomPalette. Editar aqui já avisa a
    // MainActivity, então com o Personalizado selecionado a mudança aparece
    // na hora, sem reabrir nada. NÃO vai p/ SCOPED_KEYS: tema é do aparelho,
    // não do perfil.

    private val _customTheme = MutableStateFlow(
        CustomThemeColors.fromJson(prefs.getString(KEY_CUSTOM_THEME, null)),
    )
    /** As 6 cores editáveis do tema personalizado, que avisam quem observa. */
    val customThemeFlow: StateFlow<CustomThemeColors> = _customTheme.asStateFlow()

    /** As 6 cores editáveis do tema personalizado. Gravar aqui já avisa quem observa. */
    var customTheme: CustomThemeColors
        get() = _customTheme.value
        set(value) { prefs.edit().putString(KEY_CUSTOM_THEME, value.toJson()).apply(); _customTheme.value = value }

    /** Troca uma das 6 cores editáveis (chave desconhecida = sem mudança). */
    fun updateCustomThemeColor(key: String, argb: Int) {
        customTheme = customTheme.withColor(key, argb)
    }

    /** Volta as 6 cores editáveis p/ as do tema Padrão. */
    fun resetCustomTheme() {
        customTheme = CustomThemeColors()
    }

    // ── Blur nos painéis (Lote 3, v1.11.0) — do aparelho, como o tema ───────
    // Liga o blur real (RenderEffect, API 31+) atrás das folhas do detalhe
    // (fontes e filmografia). Padrão LIGADO: em aparelho abaixo do Android 12
    // não há efeito (só o scrim escuro), então ligar por padrão não muda nada
    // p/ quem não tem o recurso. NÃO vai p/ SCOPED_KEYS: é do aparelho.

    private val _panelBlur = MutableStateFlow(prefs.getBoolean(KEY_PANEL_BLUR, true))
    /** Blur nos painéis ligado, que avisa quem observa. */
    val panelBlurFlow: StateFlow<Boolean> = _panelBlur.asStateFlow()

    // ─── Escala da interface (Lote 19, item 5) ──────────────────────
    // Fator aplicado à densidade no MainActivity: TUDO que mede em dp/sp
    // (controles do player, botões, barra de progresso, painéis, listas,
    // textos) cresce/encolhe junto. A TV já tinha fator fixo (TV_REM_SCALE,
    // Lote 13); isto generaliza p/ o usuário escolher. É do APARELHO e viaja
    // no backup/sync como tema e blur (AotvBackup.GLOBAL_KEYS).
    private val _uiScale = MutableStateFlow(prefs.getFloat(KEY_UI_SCALE, 1f))
    val uiScaleFlow: StateFlow<Float> = _uiScale.asStateFlow()

    var uiScale: Float
        get() = _uiScale.value
        set(value) { prefs.edit().putFloat(KEY_UI_SCALE, value).apply(); _uiScale.value = value }

    /** Blur nos painéis ligado. Gravar aqui já avisa quem observa. */
    var panelBlur: Boolean
        get() = _panelBlur.value
        set(value) { prefs.edit().putBoolean(KEY_PANEL_BLUR, value).apply(); _panelBlur.value = value }

    // ─── Lote 18 (v1.54.1) — Aparência: OwnTV 30/31/33/34/35 ───────────
    // Do APARELHO (mesmo critério do ui_scale e do blur): a tela é do
    // aparelho. Todos os leitores tolerantes voltam ao comportamento de
    // sempre quando a chave é desconhecida (ver AppearanceStyle.kt). Viajam
    // no backup/sync como o tema (AotvBackup.GLOBAL_KEYS).

    // Item 30 — Fonte da interface (família + tamanho em %). O tamanho entra
    // no MESMO fator de densidade do ui_scale no MainActivity, como o porte
    // do item pede ("aplicado como o uiScale — fator de densidade").
    private val _uiFontId = MutableStateFlow(prefs.getString(KEY_UI_FONT, UiFontChoice.PADRAO.id) ?: UiFontChoice.PADRAO.id)
    /** Fonte da interface escolhida, que avisa quem observa. */
    val uiFontIdFlow: StateFlow<String> = _uiFontId.asStateFlow()

    var uiFontId: String
        get() = _uiFontId.value
        set(value) { prefs.edit().putString(KEY_UI_FONT, value).apply(); _uiFontId.value = value }

    private val _uiFontPercent = MutableStateFlow(UiFontPercent.clamp(prefs.getInt(KEY_UI_FONT_PERCENT, UiFontPercent.DEFAULT)))
    /** Tamanho da fonte da interface (%), que avisa quem observa. */
    val uiFontPercentFlow: StateFlow<Int> = _uiFontPercent.asStateFlow()

    var uiFontPercent: Int
        get() = _uiFontPercent.value
        set(value) { prefs.edit().putInt(KEY_UI_FONT_PERCENT, UiFontPercent.clamp(value)).apply(); _uiFontPercent.value = UiFontPercent.clamp(value) }

    // Item 31 — Navegação do celular (fixa/flutuante + tamanho + comprimento
    // + menu dinâmico/estático). A navegação da TV NÃO mexe: o modelo de
    // foco do D-pad da TvSideMenu quebraria (registrado na TvSideMenu).
    private val _navStyle = MutableStateFlow(NavStyle.fromKey(prefs.getString(KEY_NAV_STYLE, null)).key)
    /** Estilo da pílula (fixa/flutuante), que avisa quem observa. */
    val navStyleFlow: StateFlow<String> = _navStyle.asStateFlow()

    var navStyle: String
        get() = _navStyle.value
        set(value) { prefs.edit().putString(KEY_NAV_STYLE, NavStyle.fromKey(value).key).apply(); _navStyle.value = NavStyle.fromKey(value).key }

    private val _navSize = MutableStateFlow(NavSize.fromKey(prefs.getString(KEY_NAV_SIZE, null)).key)
    /** Tamanho da pílula, que avisa quem observa. */
    val navSizeFlow: StateFlow<String> = _navSize.asStateFlow()

    var navSize: String
        get() = _navSize.value
        set(value) { prefs.edit().putString(KEY_NAV_SIZE, NavSize.fromKey(value).key).apply(); _navSize.value = NavSize.fromKey(value).key }

    private val _navLength = MutableStateFlow(NavLength.fromKey(prefs.getString(KEY_NAV_LENGTH, null)).key)
    /** Comprimento da pílula, que avisa quem observa. */
    val navLengthFlow: StateFlow<String> = _navLength.asStateFlow()

    var navLength: String
        get() = _navLength.value
        set(value) { prefs.edit().putString(KEY_NAV_LENGTH, NavLength.fromKey(value).key).apply(); _navLength.value = NavLength.fromKey(value).key }

    private val _navMenuMode = MutableStateFlow(NavMenuMode.fromKey(prefs.getString(KEY_NAV_MENU_MODE, null)).key)
    /** Menu dinâmico/estático, que avisa quem observa. */
    val navMenuModeFlow: StateFlow<String> = _navMenuMode.asStateFlow()

    var navMenuMode: String
        get() = _navMenuMode.value
        set(value) { prefs.edit().putString(KEY_NAV_MENU_MODE, NavMenuMode.fromKey(value).key).apply(); _navMenuMode.value = NavMenuMode.fromKey(value).key }

    // Item 33 — Destaque de foco (cor + espessura do anel do D-pad).
    private val _focusRingHex = MutableStateFlow(prefs.getString(KEY_FOCUS_RING_HEX, "") ?: "")
    /** Cor do anel de foco ("" = cor do tema), que avisa quem observa. */
    val focusRingHexFlow: StateFlow<String> = _focusRingHex.asStateFlow()

    var focusRingHex: String
        get() = _focusRingHex.value
        set(value) { prefs.edit().putString(KEY_FOCUS_RING_HEX, value).apply(); _focusRingHex.value = value }

    private val _focusRingDp = MutableStateFlow(FocusRingStyle.clampThickness(prefs.getInt(KEY_FOCUS_RING_DP, FocusRingStyle.DEFAULT_DP)))
    /** Espessura do anel de foco (dp), que avisa quem observa. */
    val focusRingDpFlow: StateFlow<Int> = _focusRingDp.asStateFlow()

    var focusRingDp: Int
        get() = _focusRingDp.value
        set(value) { prefs.edit().putInt(KEY_FOCUS_RING_DP, FocusRingStyle.clampThickness(value)).apply(); _focusRingDp.value = FocusRingStyle.clampThickness(value) }

    // Item 34 — Vidro: opacidade + brilho ambiente.
    private val _glassOpacity = MutableStateFlow(GlassOpacity.clamp(prefs.getFloat(KEY_GLASS_OPACITY, GlassOpacity.DEFAULT)))
    /** Opacidade do vidro fosco, que avisa quem observa. */
    val glassOpacityFlow: StateFlow<Float> = _glassOpacity.asStateFlow()

    var glassOpacity: Float
        get() = _glassOpacity.value
        set(value) { prefs.edit().putFloat(KEY_GLASS_OPACITY, GlassOpacity.clamp(value)).apply(); _glassOpacity.value = GlassOpacity.clamp(value) }

    private val _ambientGlow = MutableStateFlow(AmbientGlow.fromKey(prefs.getString(KEY_AMBIENT_GLOW, null)).key)
    /** Modo do brilho ambiente, que avisa quem observa. */
    val ambientGlowFlow: StateFlow<String> = _ambientGlow.asStateFlow()

    var ambientGlow: String
        get() = _ambientGlow.value
        set(value) { prefs.edit().putString(KEY_AMBIENT_GLOW, AmbientGlow.fromKey(value).key).apply(); _ambientGlow.value = AmbientGlow.fromKey(value).key }

    // Item 35 — Minirreprodutor e PiP.
    private val _miniStyle = MutableStateFlow(MiniStyle.fromKey(prefs.getString(KEY_MINI_STYLE, null)).key)
    /** Estilo do mini player, que avisa quem observa. */
    val miniStyleFlow: StateFlow<String> = _miniStyle.asStateFlow()

    var miniStyle: String
        get() = _miniStyle.value
        set(value) { prefs.edit().putString(KEY_MINI_STYLE, MiniStyle.fromKey(value).key).apply(); _miniStyle.value = MiniStyle.fromKey(value).key }

    private val _miniSize = MutableStateFlow(MiniSize.fromKey(prefs.getString(KEY_MINI_SIZE, null)).key)
    /** Tamanho do mini player, que avisa quem observa. */
    val miniSizeFlow: StateFlow<String> = _miniSize.asStateFlow()

    var miniSize: String
        get() = _miniSize.value
        set(value) { prefs.edit().putString(KEY_MINI_SIZE, MiniSize.fromKey(value).key).apply(); _miniSize.value = MiniSize.fromKey(value).key }

    private val _miniCorner = MutableStateFlow(MiniCorner.fromKey(prefs.getString(KEY_MINI_CORNER, null)).key)
    /** Canto do mini player flutuante, que avisa quem observa. */
    val miniCornerFlow: StateFlow<String> = _miniCorner.asStateFlow()

    var miniCorner: String
        get() = _miniCorner.value
        set(value) { prefs.edit().putString(KEY_MINI_CORNER, MiniCorner.fromKey(value).key).apply(); _miniCorner.value = MiniCorner.fromKey(value).key }

    private val _pipSize = MutableStateFlow(PipSize.fromKey(prefs.getString(KEY_PIP_SIZE, null)).key)
    /** Tamanho da janela do PiP, que avisa quem observa. */
    val pipSizeFlow: StateFlow<String> = _pipSize.asStateFlow()

    var pipSize: String
        get() = _pipSize.value
        set(value) { prefs.edit().putString(KEY_PIP_SIZE, PipSize.fromKey(value).key).apply(); _pipSize.value = PipSize.fromKey(value).key }

    // ─── Pôster personalizado por modelo de link (Lote 19, item 3) ──
    // O usuário cola um modelo (ex.: PublicMetaDB) e os marcadores viram o id
    // do título na hora de montar a URL. É DO APARELHO e NÃO entra em
    // SCOPED_KEYS/GLOBAL_KEYS de propósito: o modelo pode trazer chave/assinatura
    // na URL, então backup, Drive e sync NUNCA o levam (as listas do
    // AotvBackup são whitelist — chave fora delas simplesmente não viaja).
    private val _customPosterTemplate = MutableStateFlow(prefs.getString(KEY_CUSTOM_POSTER_TEMPLATE, "") ?: "")
    val customPosterTemplateFlow: StateFlow<String> = _customPosterTemplate.asStateFlow()

    var customPosterTemplate: String
        get() = prefs.getString(KEY_CUSTOM_POSTER_TEMPLATE, "") ?: ""
        set(value) {
            val v = value.trim()
            prefs.edit().putString(KEY_CUSTOM_POSTER_TEMPLATE, v).apply()
            _customPosterTemplate.value = v
            CustomPosters.set(v)
        }

    // ── Medidor de quadros global (Lote 2 item 3, v1.47.0) — do aparelho, ──
    // como o blur: vale p/ todo mundo que usa o aparelho. NÃO vai p/
    // SCOPED_KEYS. Liga o overlay com fps, p90 e % de quadros >16 ms / >33 ms.
    private val _frameMeter = MutableStateFlow(prefs.getBoolean(KEY_FRAME_METER, false))
    /** Medidor de quadros ligado, que avisa quem observa. */
    val frameMeterFlow: StateFlow<Boolean> = _frameMeter.asStateFlow()

    /** Medidor de quadros ligado. Gravar aqui já avisa quem observa. */
    var frameMeter: Boolean
        get() = _frameMeter.value
        set(value) { prefs.edit().putBoolean(KEY_FRAME_METER, value).apply(); _frameMeter.value = value }

    // ── Ícone do app (Lote 11, v1.21.0) — do aparelho, como o tema ────────
    // Variante de ícone colorido (ver AppIconVariants): o ícone é do
    // aparelho, não do perfil — trocar vale p/ todo mundo que usa o aparelho.
    // "default" é o ícone atual (fundo preto, wordmark vermelho + turquesa).
    // NÃO vai p/ SCOPED_KEYS: é global e viaja no backup (ver
    // AotvBackup.GLOBAL_KEYS). A troca em si (liga/desliga os activity-alias)
    // mora em [AppIconVariants.applyVariant].

    /** Id da variante de ícone ativa ("default" = o ícone atual). */
    var appIconVariant: String
        get() = prefs.getString("app_icon_variant", AppIconVariants.DEFAULT_ID) ?: AppIconVariants.DEFAULT_ID
        set(value) {
            val clean = if (AppIconVariants.byId(value) != null) value else AppIconVariants.DEFAULT_ID
            prefs.edit().putString("app_icon_variant", clean).apply()
        }

    // ── Ajuste inicial (Lote 11, v1.21.0) — do aparelho ───────────────────
    // O auto-ajuste da primeira abertura só pergunta uma vez: true depois
    // que a sugestão foi mostrada (aplicada ou dispensada) ou quando não
    // havia nada a sugerir. NÃO vai p/ SCOPED_KEYS nem p/ o backup: num
    // aparelho novo a medição é outra e a sugestão vale ser refeita.

    /** O ajuste inicial da primeira abertura já foi oferecido (ou não havia o que sugerir). */
    var tuningSuggested: Boolean
        get() = prefs.getBoolean("tuning_suggested_v1", false)
        set(value) { prefs.edit().putBoolean("tuning_suggested_v1", value).apply() }

    // ── Backup e restauração (v1.13.0) ───────────────────────────────────────
    // Títulos removidos do Continuar assistindo: segurar o card esconde o
    // título por perfil, para um backup antigo (ou a sincronia) não trazer
    // ele de volta. Assistir de novo libera o progresso (ver
    // LibraryRepository.recordPlayback/saveProgress).

    /** Chave estável de um título no oculto: "TIPO:tmdbId". */
    fun continueKey(tmdbId: Int, type: String) = "$type:$tmdbId"

    private val _hiddenContinue = MutableStateFlow(readStringList("hidden_continue_v1").toSet())
    /** Títulos ocultos do Continuar assistindo no perfil ativo, que avisam quem observa. */
    val hiddenContinueFlow: StateFlow<Set<String>> = _hiddenContinue.asStateFlow()

    /** Títulos ocultos do Continuar assistindo no perfil ativo. */
    var hiddenContinue: Set<String>
        get() = _hiddenContinue.value
        set(value) { writeStringList("hidden_continue_v1", value.sorted()); _hiddenContinue.value = value }

    /** Esconde um título do Continuar assistindo (long-press no card). */
    fun hideContinue(tmdbId: Int, type: String) { hiddenContinue = hiddenContinue + continueKey(tmdbId, type) }

    /** Libera o título (assistir de novo chama isto via LibraryRepository). */
    fun unhideContinue(tmdbId: Int, type: String) { hiddenContinue = hiddenContinue - continueKey(tmdbId, type) }

    /** O título está oculto do Continuar assistindo neste perfil? */
    fun isContinueHidden(tmdbId: Int, type: String): Boolean = continueKey(tmdbId, type) in hiddenContinue

    /** Incluir chaves e sessões no backup. DESLIGADO por padrão (ver BackupViewModel). */
    var backupIncludeSecrets: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_INCLUDE_SECRETS, false)
        set(value) { prefs.edit().putBoolean(KEY_BACKUP_INCLUDE_SECRETS, value).apply() }

    // ── Sync via Google Drive (Lote 10, v1.20.0) — do aparelho ──────────
    // Client ID configurável, vazio por padrão (ver DriveSyncService): sem
    // ele a função fica desligada e o backup local/Wi-Fi continua. A conta,
    // o id do arquivo e as datas do último sync são do aparelho (não do
    // perfil) e viajam no backup (ver AotvBackup.GLOBAL_KEYS); o client ID
    // é segredo (ver AotvBackup.SECRET_GLOBAL_KEYS) e só viaja com o toggle
    // "Incluir chaves e sessões" — mesmo precedente do client ID do Trakt.

    /** Client ID OAuth do Google Drive ("" = sync desligado). */
    var driveClientId: String
        get() = prefs.getString(KEY_DRIVE_CLIENT_ID, "") ?: ""
        set(value) { prefs.edit().putString(KEY_DRIVE_CLIENT_ID, value.trim()).apply() }

    /** E-mail da conta Google conectada ("" = desconectado). */
    var driveAccountEmail: String
        get() = prefs.getString(KEY_DRIVE_ACCOUNT_EMAIL, "") ?: ""
        set(value) { prefs.edit().putString(KEY_DRIVE_ACCOUNT_EMAIL, value).apply() }

    /** Id do arquivo de backup no Drive ("" = ainda não subiu nada). */
    var driveFileId: String
        get() = prefs.getString(KEY_DRIVE_FILE_ID, "") ?: ""
        set(value) { prefs.edit().putString(KEY_DRIVE_FILE_ID, value).apply() }

    /** Último sync com o Drive, em epoch ms (0 = nunca). */
    var driveLastSyncAt: Long
        get() = prefs.getLong(KEY_DRIVE_LAST_SYNC_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_DRIVE_LAST_SYNC_AT, value).apply() }

    /** `modifiedTime` do arquivo remoto no último sync, em epoch ms (0 = nunca). */
    var driveLastRemoteModifiedMs: Long
        get() = prefs.getLong(KEY_DRIVE_LAST_REMOTE_MODIFIED, 0L)
        set(value) { prefs.edit().putLong(KEY_DRIVE_LAST_REMOTE_MODIFIED, value).apply() }

    // ── Downloads e dados móveis (Lote 5, v1.14.0) — do aparelho ──────────
    // "Só Wi-Fi", pasta SAF e contadores de dados móveis. Tudo global: a fila
    // de downloads e a rede são do aparelho, não do perfil (ver as chaves no
    // companion). Os contadores só somam o que o app MEDIU de fato: downloads
    // .mp4 via DownloadManager (Lote 5) e, desde o Lote 18 (v1.28.0),
    // streaming do player e torrents, separados por tipo (ver o bloco
    // "Torrent/Downloads (Lote 18)" abaixo). API/pôsteres NÃO entram na conta.

    private val _downloadsWifiOnly = MutableStateFlow(prefs.getBoolean(KEY_DOWNLOADS_WIFI_ONLY, false))
    /** "Só Wi-Fi" nos downloads ligado, que avisa quem observa. */
    val downloadsWifiOnlyFlow: StateFlow<Boolean> = _downloadsWifiOnly.asStateFlow()
    /** "Só Wi-Fi" nos downloads. Ligado, download novo em dados móveis entra na fila ("queued") em vez de baixar. Padrão DESLIGADO: tudo funciona como antes. */
    var downloadsWifiOnly: Boolean
        get() = _downloadsWifiOnly.value
        set(value) { prefs.edit().putBoolean(KEY_DOWNLOADS_WIFI_ONLY, value).apply(); _downloadsWifiOnly.value = value }

    // Lote 12 — Frente 3 (Notas e atualizador, v1.22.0): checagem de
    // atualização do app (releases do GitHub). Tudo GLOBAL (do aparelho,
    // não do perfil; ver AotvBackup.GLOBAL_KEYS): a versão instalada é uma
    // só p/ o aparelho. Nada aqui é segredo.
    private val _appUpdateCheckEnabled = MutableStateFlow(prefs.getBoolean("app_update_check_enabled", true))
    /** Checagem automática de atualização ligada. Padrão: ligada. */
    val appUpdateCheckEnabledFlow: StateFlow<Boolean> = _appUpdateCheckEnabled.asStateFlow()
    var appUpdateCheckEnabled: Boolean
        get() = _appUpdateCheckEnabled.value
        set(value) { prefs.edit().putBoolean("app_update_check_enabled", value).apply(); _appUpdateCheckEnabled.value = value }

    // CinemaOS item 5 (lote 10): canal de atualização do aparelho — "stable"
    // (só releases oficiais, como sempre) ou "beta" (aceita pré-lançamento,
    // lista /releases em vez do releases/latest). GLOBAL, como as demais
    // prefs do atualizador (a versão instalada é uma só p/ o aparelho).
    private val _appUpdateChannel = MutableStateFlow(
        UpdateChannels.normalize(prefs.getString("app_update_channel", "stable") ?: "stable"),
    )
    /** Canal de atualização: [UpdateChannels.STABLE] (padrão) ou [UpdateChannels.BETA]. */
    val appUpdateChannelFlow: StateFlow<String> = _appUpdateChannel.asStateFlow()
    var appUpdateChannel: String
        get() = _appUpdateChannel.value
        set(value) {
            val clean = UpdateChannels.normalize(value)
            prefs.edit().putString("app_update_channel", clean).apply()
            _appUpdateChannel.value = clean
        }

    private val _appUpdateLastCheck = MutableStateFlow(prefs.getLong("app_update_last_check_v1", 0L))
    /** Última checagem de atualização (ms desde epoch). 0 = nunca checado. */
    val appUpdateLastCheckFlow: StateFlow<Long> = _appUpdateLastCheck.asStateFlow()
    var appUpdateLastCheck: Long
        get() = _appUpdateLastCheck.value
        set(value) { prefs.edit().putLong("app_update_last_check_v1", value).apply(); _appUpdateLastCheck.value = value }

    /** Versão instalada no último check automático. Lote 20 (v1.30.0)
     * usava essa chave p/ ignorar o gate de 24 h quando a versão mudava;
     * o Lote 22 (v1.32.0) removeu o gate (checa em todo cold start) e a
     * chave virou só registro — [AppUpdateService.checkLatest] continua
     * gravando. Chave do aparelho (não entra no SCOPED_KEYS), como as
     * outras `app_update_*`. */
    var appUpdateLastCheckVersion: String
        get() = prefs.getString("app_update_last_check_version_v1", "") ?: ""
        set(value) { prefs.edit().putString("app_update_last_check_version_v1", value).apply() }

    // ── Atualizador (Lote 18) ────────────────────────────────────────────
    // Download em 2º plano + "What's new" após atualizar (v1.28.0). Tudo
    // GLOBAL (do aparelho, não do perfil; ver AotvBackup.GLOBAL_KEYS): a
    // versão instalada é uma só p/ o aparelho. Nada aqui é segredo.
    // A bolinha no avatar vive em SettingsViewModel (o que a tela observa);
    // aqui ficam só os dados: versão vista, changelog guardado e versão
    // cuja novidade já foi vista.

    private val _appUpdateBackgroundEnabled = MutableStateFlow(prefs.getBoolean("app_update_background_enabled", true))
    /** Download da atualização em 2º plano ligado. Padrão: ligado. */
    val appUpdateBackgroundEnabledFlow: StateFlow<Boolean> = _appUpdateBackgroundEnabled.asStateFlow()
    var appUpdateBackgroundEnabled: Boolean
        get() = _appUpdateBackgroundEnabled.value
        set(value) { prefs.edit().putBoolean("app_update_background_enabled", value).apply(); _appUpdateBackgroundEnabled.value = value }

    private val _appUpdateReadyTag = MutableStateFlow(prefs.getString("app_update_ready_tag", "") ?: "")
    /** Tag da versão cujo APK já foi baixado e conferido em 2º plano. "" = nada pronto. */
    val appUpdateReadyTagFlow: StateFlow<String> = _appUpdateReadyTag.asStateFlow()
    var appUpdateReadyTag: String
        get() = _appUpdateReadyTag.value
        set(value) { prefs.edit().putString("app_update_ready_tag", value).apply(); _appUpdateReadyTag.value = value }

    private val _appUpdateReadyHashVerified = MutableStateFlow(prefs.getBoolean("app_update_ready_hash_verified", false))
    /** O APK pronto teve o SHA-256 conferido (false = só o tamanho). */
    val appUpdateReadyHashVerifiedFlow: StateFlow<Boolean> = _appUpdateReadyHashVerified.asStateFlow()
    var appUpdateReadyHashVerified: Boolean
        get() = _appUpdateReadyHashVerified.value
        set(value) { prefs.edit().putBoolean("app_update_ready_hash_verified", value).apply(); _appUpdateReadyHashVerified.value = value }

    /** Versão instalada na última abertura do app ("" = nunca registrado). */
    var appLastSeenVersion: String
        get() = prefs.getString("app_last_seen_version", "") ?: ""
        set(value) { prefs.edit().putString("app_last_seen_version", value).apply() }

    /** Versão do changelog guardado (sem "v", ex. "1.28.0"). */
    var whatsNewVersion: String
        get() = prefs.getString("app_whatsnew_version", "") ?: ""
        set(value) { prefs.edit().putString("app_whatsnew_version", value).apply() }

    /** Texto do changelog da versão nova (do feed ou do corpo da release). */
    var whatsNewChangelog: String
        get() = prefs.getString("app_whatsnew_changelog", "") ?: ""
        set(value) { prefs.edit().putString("app_whatsnew_changelog", value).apply() }

    /** Versão cuja novidade o usuário já viu (bolinha do avatar apagada). */
    var whatsNewSeenVersion: String
        get() = prefs.getString("app_whatsnew_seen_version", "") ?: ""
        set(value) { prefs.edit().putString("app_whatsnew_seen_version", value).apply() }

    private val _downloadFolderUri = MutableStateFlow(prefs.getString(KEY_DOWNLOADS_FOLDER_URI, "") ?: "")
    /** URI SAF da pasta de download, que avisa quem observa. "" = pasta do app (padrão). */
    val downloadFolderUriFlow: StateFlow<String> = _downloadFolderUri.asStateFlow()
    /** URI SAF da pasta de download (ACTION_OPEN_DOCUMENT_TREE, permissão persistida). "" = pasta do app. */
    var downloadFolderUri: String
        get() = _downloadFolderUri.value
        set(value) { prefs.edit().putString(KEY_DOWNLOADS_FOLDER_URI, value).apply(); _downloadFolderUri.value = value }

    private val _downloadFolderName = MutableStateFlow(prefs.getString(KEY_DOWNLOADS_FOLDER_NAME, "") ?: "")
    /** Nome de exibição da pasta de download, que avisa quem observa. */
    val downloadFolderNameFlow: StateFlow<String> = _downloadFolderName.asStateFlow()
    /** Nome de exibição da pasta de download (só p/ mostrar na tela). */
    var downloadFolderName: String
        get() = _downloadFolderName.value
        set(value) { prefs.edit().putString(KEY_DOWNLOADS_FOLDER_NAME, value).apply(); _downloadFolderName.value = value }

    // ── Torrent/Downloads (Lote 18) ─────────────────────────────────────────
    // ÂNCORA ÚNICA: "Torrent/Downloads (Lote 18)". Itens 2 e 7 do Lote 18
    // (v1.28.0) — teto de espaço temporário do torrent com descarte do já
    // assistido (ver TorrentTempCap) e medição de streaming/torrent no
    // contador de dados móveis, separada por tipo (ver StreamingDataMeter).
    // Tudo global (do aparelho, não do perfil), como o resto de Downloads:
    // a rede e o motor de torrent são do aparelho. O backup leva estas
    // chaves (ver AotvBackup.GLOBAL_KEYS).

    private val _torrentTempLimitMb = MutableStateFlow(
        TorrentTempCap.clampLimitMb(prefs.getInt(TorrentTempCap.KEY_TEMP_LIMIT_MB, TorrentTempCap.DEFAULT_LIMIT_MB)),
    )
    /** Teto do espaço temporário do torrent, em MB (32–256). Padrão 128 MB. */
    val torrentTempLimitMbFlow: StateFlow<Int> = _torrentTempLimitMb.asStateFlow()
    /** Teto do espaço temporário do torrent, em MB. Fora de 32–256 volta p/ dentro. */
    var torrentTempLimitMb: Int
        get() = _torrentTempLimitMb.value
        set(value) {
            val clean = TorrentTempCap.clampLimitMb(value)
            prefs.edit().putInt(TorrentTempCap.KEY_TEMP_LIMIT_MB, clean).apply()
            _torrentTempLimitMb.value = clean
        }

    private val _torrentDiscardWatched = MutableStateFlow(prefs.getBoolean(TorrentTempCap.KEY_DISCARD_WATCHED, true))
    /** Descartar do disco as peças já assistidas quando passar do teto. Padrão ligado. */
    val torrentDiscardWatchedFlow: StateFlow<Boolean> = _torrentDiscardWatched.asStateFlow()
    /** Descartar do disco as peças já assistidas quando passar do teto. */
    var torrentDiscardWatched: Boolean
        get() = _torrentDiscardWatched.value
        set(value) { prefs.edit().putBoolean(TorrentTempCap.KEY_DISCARD_WATCHED, value).apply(); _torrentDiscardWatched.value = value }

    /** Lê um contador por tipo de hoje, já com a virada do dia. */
    private fun readTypedToday(key: String): Long =
        if (prefs.getString(KEY_MOBILE_DATA_DAY, "") == MobileDataUsage.dayKey()) prefs.getLong(key, 0L) else 0L

    /** Lê um contador por tipo do mês, já com a virada do mês. */
    private fun readTypedMonth(key: String): Long =
        if (prefs.getString(KEY_MOBILE_DATA_MONTH_KEY, "") == MobileDataUsage.monthKey()) prefs.getLong(key, 0L) else 0L

    private val _mobileStreamingToday = MutableStateFlow(readTypedToday(KEY_MOBILE_DATA_STREAMING_TODAY))
    /** Bytes de streaming medidos hoje em dados móveis, que avisam quem observa. */
    val mobileStreamingTodayFlow: StateFlow<Long> = _mobileStreamingToday.asStateFlow()

    private val _mobileStreamingMonth = MutableStateFlow(readTypedMonth(KEY_MOBILE_DATA_STREAMING_MONTH))
    /** Bytes de streaming medidos no mês em dados móveis, que avisam quem observa. */
    val mobileStreamingMonthFlow: StateFlow<Long> = _mobileStreamingMonth.asStateFlow()

    private val _mobileTorrentToday = MutableStateFlow(readTypedToday(KEY_MOBILE_DATA_TORRENT_TODAY))
    /** Bytes de torrent medidos hoje em dados móveis, que avisam quem observa. */
    val mobileTorrentTodayFlow: StateFlow<Long> = _mobileTorrentToday.asStateFlow()

    private val _mobileTorrentMonth = MutableStateFlow(readTypedMonth(KEY_MOBILE_DATA_TORRENT_MONTH))
    /** Bytes de torrent medidos no mês em dados móveis, que avisam quem observa. */
    val mobileTorrentMonthFlow: StateFlow<Long> = _mobileTorrentMonth.asStateFlow()

    /** Soma bytes a um contador por tipo (hoje + mês), com virada de dia/mês. Ignora <= 0. */
    private fun addTypedBytes(
        todayKey: String,
        monthKey: String,
        bytes: Long,
        todayState: MutableStateFlow<Long>,
        monthState: MutableStateFlow<Long>,
    ) {
        if (bytes <= 0L) return
        val today = MobileDataUsage.dayKey()
        val month = MobileDataUsage.monthKey()
        val ed = prefs.edit()
        var t = prefs.getLong(todayKey, 0L)
        var m = prefs.getLong(monthKey, 0L)
        if (prefs.getString(KEY_MOBILE_DATA_DAY, "") != today) {
            t = 0L
            ed.putString(KEY_MOBILE_DATA_DAY, today)
        }
        if (prefs.getString(KEY_MOBILE_DATA_MONTH_KEY, "") != month) {
            m = 0L
            ed.putString(KEY_MOBILE_DATA_MONTH_KEY, month)
        }
        t += bytes
        m += bytes
        ed.putLong(todayKey, t).putLong(monthKey, m).apply()
        todayState.value = t
        monthState.value = m
    }

    /**
     * Soma bytes MEDIDOS de streaming em dados móveis: ao contador por
     * tipo E ao total do mês/hoje (que o limite olha). Ignora quando a
     * rede NÃO é móvel — diferente de [recordMobileBytes], que confia em
     * quem chama: o medidor de streaming chama a cada flush, sem checar
     * a rede antes. Ignora <= 0.
     */
    fun recordStreamingMobileBytes(bytes: Long) {
        if (bytes <= 0L || !MobileDataUsage.isCellularActive(context)) return
        addTypedBytes(
            KEY_MOBILE_DATA_STREAMING_TODAY, KEY_MOBILE_DATA_STREAMING_MONTH, bytes,
            _mobileStreamingToday, _mobileStreamingMonth,
        )
        recordMobileBytes(bytes)
    }

    /**
     * Soma bytes MEDIDOS de torrent em dados móveis: ao contador por
     * tipo E ao total do mês/hoje (que o limite olha). Mesma regra do
     * streaming: ignora quando a rede não é móvel e quando <= 0.
     */
    fun recordTorrentMobileBytes(bytes: Long) {
        if (bytes <= 0L || !MobileDataUsage.isCellularActive(context)) return
        addTypedBytes(
            KEY_MOBILE_DATA_TORRENT_TODAY, KEY_MOBILE_DATA_TORRENT_MONTH, bytes,
            _mobileTorrentToday, _mobileTorrentMonth,
        )
        recordMobileBytes(bytes)
    }

    /** Recarrega os contadores por tipo com a virada de dia/mês (junto com os totais). */
    fun refreshTypedMobileDataCounters() {
        _mobileStreamingToday.value = readTypedToday(KEY_MOBILE_DATA_STREAMING_TODAY)
        _mobileStreamingMonth.value = readTypedMonth(KEY_MOBILE_DATA_STREAMING_MONTH)
        _mobileTorrentToday.value = readTypedToday(KEY_MOBILE_DATA_TORRENT_TODAY)
        _mobileTorrentMonth.value = readTypedMonth(KEY_MOBILE_DATA_TORRENT_MONTH)
    }

    // ── Lote 8 — Esportes, Gravações e Calendário (v1.18.0) ───────────────
    // Tudo por perfil (SCOPED_KEYS), menos a pasta de gravações, que é do
    // aparelho como a de downloads. NENHUMA destas prefs inventa dado: sem
    // EPG não há jogo, sem placar no texto do EPG não há placar na tela
    // (ver SportsScores), sem air_date não há episódio no calendário.

    private val _sportsShow = MutableStateFlow(prefs.getBoolean(sk("sports_show"), true))
    /** Mostrar a seção de esportes no Ao vivo e os jogos na fileira "Próximos". */
    val sportsShowFlow: StateFlow<Boolean> = _sportsShow.asStateFlow()
    var sportsShow: Boolean
        get() = _sportsShow.value
        set(value) { prefs.edit().putBoolean(sk("sports_show"), value).apply(); _sportsShow.value = value }

    // ── Lote 10 — Servidores de mídia (v1.20.0) ─────────────────────────────
    private val _mediaServersShow = MutableStateFlow(prefs.getBoolean(sk("media_servers_show_v1"), true))
    /** Mostrar o atalho dos servidores de mídia (Jellyfin/Emby/Plex) na Biblioteca. */
    val mediaServersShowFlow: StateFlow<Boolean> = _mediaServersShow.asStateFlow()
    var mediaServersShow: Boolean
        get() = _mediaServersShow.value
        set(value) { prefs.edit().putBoolean(sk("media_servers_show_v1"), value).apply(); _mediaServersShow.value = value }

    private val _sportsHideScores = MutableStateFlow(prefs.getBoolean(sk("sports_hide_scores"), false))
    /** Esconder os placares extraídos do EPG (anti-spoiler). */
    val sportsHideScoresFlow: StateFlow<Boolean> = _sportsHideScores.asStateFlow()
    var sportsHideScores: Boolean
        get() = _sportsHideScores.value
        set(value) { prefs.edit().putBoolean(sk("sports_hide_scores"), value).apply(); _sportsHideScores.value = value }

    private val _sportsScoreDelaySec = MutableStateFlow(prefs.getInt(sk("sports_score_delay_sec"), 30))
    /** Atraso p/ mostrar o placar extraído, em segundos (anti-spoiler). */
    val sportsScoreDelaySecFlow: StateFlow<Int> = _sportsScoreDelaySec.asStateFlow()
    var sportsScoreDelaySec: Int
        get() = _sportsScoreDelaySec.value
        set(value) { prefs.edit().putInt(sk("sports_score_delay_sec"), value.coerceIn(0, 600)).apply(); _sportsScoreDelaySec.value = value.coerceIn(0, 600) }

    private val _sportsLiveScores = MutableStateFlow(prefs.getBoolean(sk("sports_live_scores"), true))
    /** Placares ao vivo nos canais de esporte (só o que o EPG traz no texto). */
    val sportsLiveScoresFlow: StateFlow<Boolean> = _sportsLiveScores.asStateFlow()
    var sportsLiveScores: Boolean
        get() = _sportsLiveScores.value
        set(value) { prefs.edit().putBoolean(sk("sports_live_scores"), value).apply(); _sportsLiveScores.value = value }

    private val _sportsGameAlerts = MutableStateFlow(prefs.getBoolean(sk("sports_game_alerts"), false))
    /** Alertar quando um jogo de esporte começa (notificação local, só com o app aberto — ver RecordingReminders). */
    val sportsGameAlertsFlow: StateFlow<Boolean> = _sportsGameAlerts.asStateFlow()
    var sportsGameAlerts: Boolean
        get() = _sportsGameAlerts.value
        set(value) { prefs.edit().putBoolean(sk("sports_game_alerts"), value).apply(); _sportsGameAlerts.value = value }

    // OwnTV item 16 (lote v1.54.0) — o alerta de jogo ganhou tipo de evento:
    // o master [sportsGameAlerts] continua mandando (o GameScoreWorker nem
    // roda sem ele); estes três filtram DENTRO dele o que é avisado. Placar
    // (gol) e fim vêm ligados — são o ponto do jogo; intervalo vem desligado
    // porque só a ESPN o declara (o texto do EPG não marca intervalo). Cartão
    // vermelho NÃO existe (o modelo ESPN não traz cartões — limite documentado
    // no GameScoreWorker).
    private val _sportsAlertGoals = MutableStateFlow(prefs.getBoolean(sk("sports_alert_goals"), true))
    /** Avisar quando o placar muda (gol) nos jogos seguidos. */
    val sportsAlertGoalsFlow: StateFlow<Boolean> = _sportsAlertGoals.asStateFlow()
    var sportsAlertGoals: Boolean
        get() = _sportsAlertGoals.value
        set(value) { prefs.edit().putBoolean(sk("sports_alert_goals"), value).apply(); _sportsAlertGoals.value = value }

    private val _sportsAlertHalftime = MutableStateFlow(prefs.getBoolean(sk("sports_alert_halftime"), false))
    /** Avisar no intervalo (só a ESPN declara; 1x por jogo). */
    val sportsAlertHalftimeFlow: StateFlow<Boolean> = _sportsAlertHalftime.asStateFlow()
    var sportsAlertHalftime: Boolean
        get() = _sportsAlertHalftime.value
        set(value) { prefs.edit().putBoolean(sk("sports_alert_halftime"), value).apply(); _sportsAlertHalftime.value = value }

    private val _sportsAlertFulltime = MutableStateFlow(prefs.getBoolean(sk("sports_alert_fulltime"), true))
    /** Avisar o fim de jogo. */
    val sportsAlertFulltimeFlow: StateFlow<Boolean> = _sportsAlertFulltime.asStateFlow()
    var sportsAlertFulltime: Boolean
        get() = _sportsAlertFulltime.value
        set(value) { prefs.edit().putBoolean(sk("sports_alert_fulltime"), value).apply(); _sportsAlertFulltime.value = value }

    // Lote 2 item 8 (v1.47.0) — ids de jogos já avisados do lembrete "vai
    // jogar" (kickoff), p/ o GameScoreWorker não notificar 2x. Do aparelho
    // (não é dado de perfil) e NÃO entra em SCOPED_KEYS. Sem fluxo: só o
    // worker lê e grava.
    /** Ids de eventos já avisados do "vai jogar". Do aparelho. */
    var kickoffNotifiedIds: Set<String>
        get() = prefs.getStringSet("sports_kickoff_notified_v1", null)?.toSet().orEmpty()
        set(value) { prefs.edit().putStringSet("sports_kickoff_notified_v1", value.toSet()).apply() }

    // ── Lote 13 — Esportes parte 2 (v1.23.0): Fix Channel ─────────────────
    // Override jogo/rede/time → canal (ver FixChannel.kt): quando o canal
    // achado p/ um jogo está errado, o usuário escolhe o certo uma vez e o
    // app lembra. Mapa JSON (chave "game:<id>" / "network:<rede>" /
    // "team:<time>" → {c: id do canal, n: nome do canal, t: quando}),
    // no mesmo padrão de "live_audio_v1". No máximo 100 (os mais recentes);
    // o resto cai no cortar por [at]. Por perfil (SCOPED_KEYS
    // "sports_fix_channel_v1"). Sem fluxo: só a tela de esportes lê e grava.
    var sportsChannelFixes: Map<String, com.aotv.app.data.sports.ChannelFix>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("sports_fix_channel_v1"), null) ?: "{}")
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                val scope = runCatching { com.aotv.app.data.sports.FixScope.valueOf(v.optString("s")) }.getOrDefault(com.aotv.app.data.sports.FixScope.GAME)
                val key = v.optString("k")
                com.aotv.app.data.sports.ChannelFix(scope, key, v.optString("c"), v.optString("n"), v.optLong("t", 0L))
            }.filterValues { it.channelId.isNotBlank() && it.key.isNotBlank() }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.entries.sortedByDescending { it.value.at }.take(100).forEach { (k, fix) ->
                o.put(k, org.json.JSONObject().put("s", fix.scope.name).put("k", fix.key).put("c", fix.channelId).put("n", fix.channelName).put("t", fix.at))
            }
            prefs.edit().putString(sk("sports_fix_channel_v1"), o.toString()).apply()
        }

    /** Guarda um override de canal (Fix Channel). */
    fun setChannelFix(fix: com.aotv.app.data.sports.ChannelFix) {
        if (fix.channelId.isBlank() || fix.key.isBlank()) return
        sportsChannelFixes = sportsChannelFixes + (com.aotv.app.data.sports.fixMapKey(fix.scope, fix.key) to fix)
    }

    /** Apaga um override de canal (pela chave do mapa). */
    fun removeChannelFix(mapKey: String) {
        if (mapKey.isBlank()) return
        sportsChannelFixes = sportsChannelFixes - mapKey
    }

    // Frente 2 (item 2.4, v1.52.0) — memória automática do canal por
    // competição/rede: o usuário que toca um jogo da liga X no canal Y vê o
    // canal Y primeiro na folha do PRÓXIMO jogo da liga X (e da rede que
    // casou). Diferente do FixChannel manual (sports_fix_channel_v1): este é
    // automático e NUNCA sobrescreve a escolha explícita do usuário — o
    // FixChannel continua vencendo na resolução. Mapa JSON chave
    // ("comp:<idLiga>" / "net:<rede>") → {c: canal, n: nome, t: quando},
    // no mesmo padrão do FixChannel; no máximo 64 (os mais recentes). Por
    // perfil (SCOPED_KEYS). Sem fluxo: só a folha do jogo lê e grava.
    var sportsChannelMemory: Map<String, Pair<String, Long>>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("sports_channel_memory_v1"), null) ?: "{}")
            o.keys().asSequence().mapNotNull { k ->
                val v = o.optJSONObject(k) ?: return@mapNotNull null
                val channelId = v.optString("c")
                if (channelId.isBlank()) null else k to (channelId to v.optLong("t", 0L))
            }.toMap()
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.entries.sortedByDescending { it.value.second }.take(64).forEach { (k, pair) ->
                o.put(k, org.json.JSONObject().put("c", pair.first).put("t", pair.second))
            }
            prefs.edit().putString(sk("sports_channel_memory_v1"), o.toString()).apply()
        }

    /** Lembra o canal usado num jogo da competição/rede (chamado ao tocar). */
    fun rememberSportsChannel(key: String, channelId: String, at: Long = System.currentTimeMillis()) {
        if (key.isBlank() || channelId.isBlank()) return
        sportsChannelMemory = sportsChannelMemory + (key to (channelId to at))
    }

    // ── Lote 15 — Aba de Esportes (v1.25.0, Bloco 1) ─────────────────────
    // Ligas ligadas no seletor da aba ("sports_tab_leagues_v1", lista de ids
    // de SPORTS_LEAGUES): null (chave ausente) = TODAS ligadas; lista vazia
    // = nenhuma ligada. Ligas/times seguidos ("sports_followed_*"): vazio
    // = nada seguido — "Meus esportes" começa vazio, com empty state
    // honesto; nenhum default inventado (nada de "futebol BR + NHL").
    // Listas de nomes/ids do usuário — nada embutido, nada de fora.
    var sportsTabEnabledLeagues: List<String>?
        get() = if (prefs.contains(sk("sports_tab_leagues_v1"))) readStringList("sports_tab_leagues_v1") else null
        set(value) {
            if (value == null) prefs.edit().remove(sk("sports_tab_leagues_v1")).apply()
            else writeStringList("sports_tab_leagues_v1", value.distinct())
        }

    /** Ids das ligas ligadas no seletor (só as que o app conhece). */
    fun sportsEnabledLeagueIds(allIds: List<String>): List<String> {
        val enabled = sportsTabEnabledLeagues ?: return allIds
        // Lote 18 (v1.28.0): lista salva antiga NÃO desliga as ligas novas
        // em silêncio. `known` = ids que existiam quando a lista foi
        // guardada; tudo que chegou depois entra LIGADO (o merge é na
        // leitura, sem reescrever a lista do usuário). Sem snapshot
        // guardado (instalação anterior à v1.28.0), o conhecido é o
        // conjunto das 13 ligas da v1.26.0 — liga desligada pelo usuário
        // continua desligada; só as ligas novas entram ligadas.
        val known = sportsTabKnownLeagueIds
            ?: com.aotv.app.data.sports.SPORTS_LEAGUE_IDS_BEFORE_V128
        val newlyAdded = allIds.filter { it !in known }
        return (enabled.filter { it in allIds } + newlyAdded).distinct()
    }

    /** Liga/desliga uma liga no seletor (volta a null = todas quando completa). */
    fun setSportsLeagueEnabled(leagueId: String, enabled: Boolean, allIds: List<String>) {
        if (leagueId.isBlank()) return
        val current = sportsEnabledLeagueIds(allIds).toMutableSet()
        if (enabled) current += leagueId else current -= leagueId
        sportsTabEnabledLeagues = if (current.size == allIds.size) null else current.toList()
        // Lote 18 (v1.28.0): a lista foi reescrita contra os ids atuais —
        // eles passam a ser o conjunto conhecido (ver sportsEnabledLeagueIds).
        sportsTabKnownLeagueIds = allIds
    }

    // ── Lote 18 — Ligas novas entram ligadas (v1.28.0) ──────────────────
    // Snapshot dos ids de SPORTS_LEAGUES conhecidos quando a lista de
    // ligas ligadas foi guardada pela última vez ("sports_tab_leagues_known_v1").
    // null (chave ausente) = nunca registrado — o resolver usa o conjunto
    // das 13 ligas da v1.26.0 como conhecido. Só ids, nada de fora.
    var sportsTabKnownLeagueIds: List<String>?
        get() = if (prefs.contains(sk("sports_tab_leagues_known_v1"))) readStringList("sports_tab_leagues_known_v1") else null
        set(value) {
            if (value == null) prefs.edit().remove(sk("sports_tab_leagues_known_v1")).apply()
            else writeStringList("sports_tab_leagues_known_v1", value.distinct())
        }

    /** Ligas seguidas (ids de SPORTS_LEAGUES). Vazio = nenhuma seguida. */
    var sportsFollowedLeagues: List<String>
        get() = readStringList("sports_followed_leagues_v1")
        set(value) { writeStringList("sports_followed_leagues_v1", value.distinct()) }

    /** Times seguidos (nomes como a ESPN traz). Vazio = nenhum seguido. */
    var sportsFollowedTeams: List<String>
        get() = readStringList("sports_followed_teams_v1")
        set(value) { writeStringList("sports_followed_teams_v1", value.distinct()) }

    /** Seguir/deixar de seguir uma liga. */
    fun toggleSportsFollowedLeague(leagueId: String) {
        if (leagueId.isBlank()) return
        val cur = sportsFollowedLeagues
        sportsFollowedLeagues = if (leagueId in cur) cur - leagueId else cur + leagueId
    }

    /**
     * Seguir/deixar de seguir um time. Membro por NOME NORMALIZADO
     * (Lote 18, item 9): "São Paulo" e "Sao Paulo" são o mesmo time —
     * a estrela numa variante desliga a outra, sem duplicar. Guarda a
     * grafia de exibição (a lista Seguindo mostra o nome bonito).
     */
    fun toggleSportsFollowedTeam(team: String) {
        val clean = team.trim()
        if (clean.isBlank()) return
        val norm = normalizeSportsName(clean)
        if (norm.isBlank()) return
        val cur = sportsFollowedTeams
        val matched = cur.filter { normalizeSportsName(it) == norm }
        sportsFollowedTeams = if (matched.isEmpty()) cur + clean else cur - matched
    }

    // ── Lote 18 — Migração dos times seguidos (v1.28.0, item 9) ─────────
    // Colapsa nomes guardados que só diferem por acento/maiúscula/
    // pontuação ("São Paulo" + "Sao Paulo" → um só, mantendo a 1ª
    // grafia). Idempotente; só escreve quando há algo p/ colapsar;
    // nunca apaga um time distinto (grafias genuinamente diferentes,
    // ex. "Athletico-PR" x "Athletico Paranaense", continuam 2).
    fun migrateSportsFollowedTeams() {
        val cur = sportsFollowedTeams
        val seen = LinkedHashSet<String>()
        val deduped = ArrayList<String>()
        for (name in cur) {
            if (seen.add(normalizeSportsName(name))) deduped += name
        }
        if (deduped.size != cur.size) sportsFollowedTeams = deduped
    }

    private val _recordStartEarlyMin = MutableStateFlow(prefs.getInt(sk("record_start_early_min"), 2))
    /** Começar a gravação este tanto de minutos ANTES do programa. */
    val recordStartEarlyMinFlow: StateFlow<Int> = _recordStartEarlyMin.asStateFlow()
    var recordStartEarlyMin: Int
        get() = _recordStartEarlyMin.value
        set(value) { prefs.edit().putInt(sk("record_start_early_min"), value.coerceIn(0, 30)).apply(); _recordStartEarlyMin.value = value.coerceIn(0, 30) }

    private val _recordRunLateMin = MutableStateFlow(prefs.getInt(sk("record_run_late_min"), 5))
    /** Continuar gravando este tanto de minutos DEPOIS do fim do programa. */
    val recordRunLateMinFlow: StateFlow<Int> = _recordRunLateMin.asStateFlow()
    var recordRunLateMin: Int
        get() = _recordRunLateMin.value
        set(value) { prefs.edit().putInt(sk("record_run_late_min"), value.coerceIn(0, 60)).apply(); _recordRunLateMin.value = value.coerceIn(0, 60) }

    // OwnTV item 14 (lote v1.54.0) — reserva de conexão: quando o provedor
    // Xtream declara limite de conexões, uma gravação não pode tomar a última
    // conexão livre (o usuário fica sem assistir). Antes de gravar, o serviço
    // pergunta ao player_api quantas conexões estão em uso; acima do limite,
    // a gravação falha com o motivo. Fail-open: se o provedor não responder,
    // grava do mesmo jeito (gravar errado é melhor que não gravar — e a
    // gravação é re-agendável). Desligado = gravar em todas as conexões.
    private val _recordingReserveConnection = MutableStateFlow(prefs.getBoolean(sk("recording_reserve_connection"), true))
    /** Manter uma conexão livre para assistir (gravações não tomam a última conexão do provedor). */
    val recordingReserveConnectionFlow: StateFlow<Boolean> = _recordingReserveConnection.asStateFlow()
    var recordingReserveConnection: Boolean
        get() = _recordingReserveConnection.value
        set(value) { prefs.edit().putBoolean(sk("recording_reserve_connection"), value).apply(); _recordingReserveConnection.value = value }

    // OwnTV item 15 (lote v1.54.0) — lembretes de programa: antecedência
    // configurável (antes era fixo 1 min, REMINDER_MS) e o que acontece na
    // hora: só avisar (notificação), perguntar/mudar (notificação que abre o
    // canal — o Android não deixa o app tocar sozinho em 2º plano, então o
    // "mudar" vale quando o usuário toca no lembrete). O modo é lido NA HORA
    // do disparo — mudar de ideia não exige recriar o lembrete.
    private val _reminderLeadMin = MutableStateFlow(prefs.getInt(sk("reminder_lead_min"), 1))
    /** Quanto tempo antes do início do programa o lembrete aparece, em minutos. */
    val reminderLeadMinFlow: StateFlow<Int> = _reminderLeadMin.asStateFlow()
    var reminderLeadMin: Int
        get() = _reminderLeadMin.value
        set(value) { prefs.edit().putInt(sk("reminder_lead_min"), value.coerceIn(1, 60)).apply(); _reminderLeadMin.value = value.coerceIn(1, 60) }

    private val _reminderMode = MutableStateFlow(prefs.getString(sk("reminder_mode"), "notify") ?: "notify")
    /** O que o lembrete faz na hora: "notify" (só avisar), "ask" (abre o canal ao tocar — pergunta antes de mudar) ou "switch" (abre o canal ao tocar). */
    val reminderModeFlow: StateFlow<String> = _reminderMode.asStateFlow()
    var reminderMode: String
        get() = _reminderMode.value
        set(value) {
            val v = if (value in setOf("notify", "ask", "switch")) value else "notify"
            prefs.edit().putString(sk("reminder_mode"), v).apply(); _reminderMode.value = v
        }

    private val _recordKeepEpisodes = MutableStateFlow(prefs.getInt(sk("record_keep_episodes"), 5))
    /** Nº de gravações a manter; acima disso apaga a mais antiga. */
    val recordKeepEpisodesFlow: StateFlow<Int> = _recordKeepEpisodes.asStateFlow()
    var recordKeepEpisodes: Int
        get() = _recordKeepEpisodes.value
        set(value) { prefs.edit().putInt(sk("record_keep_episodes"), value.coerceIn(1, 50)).apply(); _recordKeepEpisodes.value = value.coerceIn(1, 50) }

    private val _recordLowSpaceMb = MutableStateFlow(prefs.getInt(sk("record_low_space_mb"), 1024))
    /** Avisar (e parar a gravação) quando o espaço livre ficar abaixo disto, em MB. */
    val recordLowSpaceMbFlow: StateFlow<Int> = _recordLowSpaceMb.asStateFlow()
    var recordLowSpaceMb: Int
        get() = _recordLowSpaceMb.value
        set(value) { prefs.edit().putInt(sk("record_low_space_mb"), value.coerceIn(0, 10240)).apply(); _recordLowSpaceMb.value = value.coerceIn(0, 10240) }

    private val _recordNotifications = MutableStateFlow(prefs.getBoolean(sk("record_notifications"), true))
    /** Notificar início, fim e falha da gravação (precisa da permissão de notificação). */
    val recordNotificationsFlow: StateFlow<Boolean> = _recordNotifications.asStateFlow()
    var recordNotifications: Boolean
        get() = _recordNotifications.value
        set(value) { prefs.edit().putBoolean(sk("record_notifications"), value).apply(); _recordNotifications.value = value }

    private val _recordMoveToDestination = MutableStateFlow(prefs.getBoolean(sk("record_move_to_destination"), true))
    /** Gravar sempre local e mover p/ a pasta de destino ao concluir
     * (Lote 20, v1.30.0): a gravação direta em rede/USB via SAF é lenta e
     * falha no meio; local + mover no fim é confiável. Sem pasta de
     * destino, não há o que mover — fica local. */
    val recordMoveToDestinationFlow: StateFlow<Boolean> = _recordMoveToDestination.asStateFlow()
    var recordMoveToDestination: Boolean
        get() = _recordMoveToDestination.value
        set(value) { prefs.edit().putBoolean(sk("record_move_to_destination"), value).apply(); _recordMoveToDestination.value = value }

    /** Times cujos jogos são gravados sozinhos (Lote 20, v1.30.0): nomes
     * como aparecem no guia (a comparação normaliza acento/maiúscula).
     * Vazio = nenhum jogo gravado automaticamente. */
    var recordTeamGames: List<String>
        get() = readStringList("record_team_games_v1")
        set(value) { writeStringList("record_team_games_v1", value.distinct()) }

    /** Liga/desliga a gravação automática dos jogos de um time. */
    fun toggleRecordTeamGames(team: String) {
        val clean = team.trim()
        if (clean.isBlank()) return
        val norm = normalizeSportsName(clean)
        if (norm.isBlank()) return
        val cur = recordTeamGames
        val matched = cur.filter { normalizeSportsName(it) == norm }
        recordTeamGames = if (matched.isEmpty()) cur + clean else cur - matched
    }

    /** O time tem a gravação automática dos jogos ligada. */
    fun isRecordTeamGames(team: String): Boolean {
        val norm = normalizeSportsName(team.trim())
        if (norm.isBlank()) return false
        return recordTeamGames.any { normalizeSportsName(it) == norm }
    }

    private val _calendarHideSpoilers = MutableStateFlow(prefs.getBoolean(sk("calendar_hide_spoilers"), false))
    /** Esconder título/sinopse do episódio até ele ir ao ar (fileira "Próximos" e lembretes). */
    val calendarHideSpoilersFlow: StateFlow<Boolean> = _calendarHideSpoilers.asStateFlow()
    var calendarHideSpoilers: Boolean
        get() = _calendarHideSpoilers.value
        set(value) { prefs.edit().putBoolean(sk("calendar_hide_spoilers"), value).apply(); _calendarHideSpoilers.value = value }

    private val _calendarAutoAddTrackers = MutableStateFlow(prefs.getBoolean(sk("calendar_auto_add_trackers"), true))
    /**
     * Auto-add do calendário (Lote 13, v1.23.0): séries acompanhadas no Trakt/Simkl
     * entram no calendário e nas fileiras "Novos episódios"/"Próximos" sozinhas,
     * sem estar na Minha Lista. Ligado por padrão (é o ponto do recurso); desligar
     * volta ao conjunto local. Por perfil (SCOPED_KEYS "calendar_auto_add_trackers").
     */
    val calendarAutoAddTrackersFlow: StateFlow<Boolean> = _calendarAutoAddTrackers.asStateFlow()
    var calendarAutoAddTrackers: Boolean
        get() = _calendarAutoAddTrackers.value
        set(value) { prefs.edit().putBoolean(sk("calendar_auto_add_trackers"), value).apply(); _calendarAutoAddTrackers.value = value }

    /**
     * "Não hoje" (Lote 13, v1.23.0): tmdbId -> data local (yyyy-MM-dd) em que o
     * episódio novo da série foi dispensado. O cartão some até amanhã — a data
     * guardada é a de hoje, então amanhã ele reaparece sozinho. Mapa lido do
     * disco a cada acesso (como os mapas de canal), sem fluxo. Por perfil
     * (SCOPED_KEYS "not_today_v1").
     */
    private var notTodayMap: Map<String, String>
        get() = readStringMap("not_today_v1")
        set(value) { writeStringMap("not_today_v1", value) }

    /** O episódio novo desta série foi dispensado hoje ("Não hoje"). */
    fun isNotToday(tmdbId: Int): Boolean =
        tmdbId > 0 && notTodayMap[tmdbId.toString()] == dayString()

    /** Dispensa o episódio novo desta série até amanhã. */
    fun markNotToday(tmdbId: Int) {
        if (tmdbId <= 0) return
        val m = notTodayMap.toMutableMap()
        m[tmdbId.toString()] = dayString()
        notTodayMap = m
    }

    // ── Blur anti-spoiler (Lote 11, v1.21.0) ───────────────────────────────
    // Borra a arte e esconde título/sinopse dos episódios NÃO assistidos no
    // detalhe da série (mesma lógica de "não assistido = sem spoiler visível"
    // da pref `calendar_hide_spoilers` do Lote 8). Episódio visto ou em
    // andamento nunca é borrado. Desligado por padrão (opt-in). Reaproveita
    // o blur do Lote 3/4 (RenderEffect no Android 12+, véu escuro abaixo).
    private val _detailSpoilerBlur = MutableStateFlow(prefs.getBoolean(sk("pref_detail_spoiler_blur"), false))
    /** Blur anti-spoiler nos cards de episódio não assistidos, que avisa quem observa. */
    val detailSpoilerBlurFlow: StateFlow<Boolean> = _detailSpoilerBlur.asStateFlow()
    /** Blur anti-spoiler nos cards de episódio não assistidos. */
    var detailSpoilerBlur: Boolean
        get() = _detailSpoilerBlur.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_spoiler_blur"), value).apply(); _detailSpoilerBlur.value = value }

    private val _recordingsFolderUri = MutableStateFlow(prefs.getString(KEY_RECORDINGS_FOLDER_URI, "") ?: "")
    /** URI SAF da pasta de gravações, que avisa quem observa. "" = pasta do app (padrão). Do aparelho, como a de downloads. */
    val recordingsFolderUriFlow: StateFlow<String> = _recordingsFolderUri.asStateFlow()
    /** URI SAF da pasta de gravações (ACTION_OPEN_DOCUMENT_TREE, permissão persistida). "" = pasta do app. */
    var recordingsFolderUri: String
        get() = _recordingsFolderUri.value
        set(value) { prefs.edit().putString(KEY_RECORDINGS_FOLDER_URI, value).apply(); _recordingsFolderUri.value = value }

    private val _recordingsFolderName = MutableStateFlow(prefs.getString(KEY_RECORDINGS_FOLDER_NAME, "") ?: "")
    /** Nome de exibição da pasta de gravações, que avisa quem observa. */
    val recordingsFolderNameFlow: StateFlow<String> = _recordingsFolderName.asStateFlow()
    /** Nome de exibição da pasta de gravações (só p/ mostrar na tela). */
    var recordingsFolderName: String
        get() = _recordingsFolderName.value
        set(value) { prefs.edit().putString(KEY_RECORDINGS_FOLDER_NAME, value).apply(); _recordingsFolderName.value = value }

    /** Lê o contador de hoje já com a virada do dia (0 quando o dia guardado não é hoje). */
    private fun readMobileToday(): Long =
        if (prefs.getString(KEY_MOBILE_DATA_DAY, "") == MobileDataUsage.dayKey()) prefs.getLong(KEY_MOBILE_DATA_TODAY, 0L) else 0L

    /** Lê o contador do mês já com a virada do mês (0 quando o mês guardado não é o atual). */
    private fun readMobileMonth(): Long =
        if (prefs.getString(KEY_MOBILE_DATA_MONTH_KEY, "") == MobileDataUsage.monthKey()) prefs.getLong(KEY_MOBILE_DATA_MONTH, 0L) else 0L

    private val _mobileDataToday = MutableStateFlow(readMobileToday())
    /** Bytes de dados móveis medidos hoje, que avisam quem observa. */
    val mobileDataTodayFlow: StateFlow<Long> = _mobileDataToday.asStateFlow()

    private val _mobileDataMonth = MutableStateFlow(readMobileMonth())
    /** Bytes de dados móveis medidos no mês, que avisam quem observa. */
    val mobileDataMonthFlow: StateFlow<Long> = _mobileDataMonth.asStateFlow()

    private val _mobileDataLimitMb = MutableStateFlow(prefs.getLong(KEY_MOBILE_DATA_LIMIT_MB, 0L))
    /** Limite mensal de dados móveis em MB, que avisa quem observa. 0 = sem limite. */
    val mobileDataLimitMbFlow: StateFlow<Long> = _mobileDataLimitMb.asStateFlow()
    /** Limite mensal de dados móveis, em MB. 0 = sem limite (só aviso, nunca bloqueia nada). */
    var mobileDataLimitMb: Long
        get() = _mobileDataLimitMb.value
        set(value) {
            val clean = value.coerceAtLeast(0L)
            prefs.edit().putLong(KEY_MOBILE_DATA_LIMIT_MB, clean).apply()
            _mobileDataLimitMb.value = clean
            refreshMobileDataLimitReached()
        }

    private val _mobileDataLimitReached = MutableStateFlow(mobileDataLimitReached())
    /** Limite mensal atingido (mês >= limite), que avisa quem observa. false sem limite. */
    val mobileDataLimitReachedFlow: StateFlow<Boolean> = _mobileDataLimitReached.asStateFlow()

    /** Limite mensal atingido? false sem limite configurado. */
    fun mobileDataLimitReached(): Boolean {
        val limit = prefs.getLong(KEY_MOBILE_DATA_LIMIT_MB, 0L)
        return limit > 0 && readMobileMonth() >= limit * 1024L * 1024L
    }

    private fun refreshMobileDataLimitReached() {
        _mobileDataLimitReached.value = mobileDataLimitReached()
    }

    /** Soma bytes MEDIDOS em dados móveis aos contadores (hoje + mês), com virada de dia/mês. Ignora <= 0. Quem chama já verificou que a rede é móvel (ver DownloadRepository). */
    fun recordMobileBytes(bytes: Long) {
        if (bytes <= 0L) return
        val today = MobileDataUsage.dayKey()
        val month = MobileDataUsage.monthKey()
        val ed = prefs.edit()
        var t = prefs.getLong(KEY_MOBILE_DATA_TODAY, 0L)
        var m = prefs.getLong(KEY_MOBILE_DATA_MONTH, 0L)
        if (prefs.getString(KEY_MOBILE_DATA_DAY, "") != today) {
            t = 0L
            ed.putString(KEY_MOBILE_DATA_DAY, today)
        }
        if (prefs.getString(KEY_MOBILE_DATA_MONTH_KEY, "") != month) {
            m = 0L
            ed.putString(KEY_MOBILE_DATA_MONTH_KEY, month)
        }
        t += bytes
        m += bytes
        ed.putLong(KEY_MOBILE_DATA_TODAY, t).putLong(KEY_MOBILE_DATA_MONTH, m).apply()
        _mobileDataToday.value = t
        _mobileDataMonth.value = m
        refreshMobileDataLimitReached()
    }

    /** Recarrega os contadores com a virada de dia/mês (p/ a tela de Downloads abrir com o número certo). */
    fun refreshMobileDataCounters() {
        _mobileDataToday.value = readMobileToday()
        _mobileDataMonth.value = readMobileMonth()
        refreshTypedMobileDataCounters()
        refreshMobileDataLimitReached()
    }

    /** Substitui a lista de perfis pela do backup (o hash do PIN só vem com segredos). */
    fun restoreProfiles(list: List<Profile>) {
        if (list.isEmpty()) return
        saveProfiles(list)
        if (_profiles.value.none { it.id == _profileId.value }) selectProfile(list.first().id)
    }

    // ── Acesso cru às prefs (p/ o backup) ────────────────────────────────────
    // O backup lê e grava as prefs cruas (por perfil via SCOPED_KEYS + as
    // globais da lista do BackupViewModel), sem passar pelos vars tipados:
    // são dezenas de chaves e o formato precisa sobreviver a prefs novas
    // sem tocar no backup. O que é segredo (sessões, chaves) só entra com
    // o toggle `backupIncludeSecrets` ligado (ver BackupViewModel).

    /** Valor cru de uma pref do perfil (String/Int/Long/Float/Boolean/Set). null = ausente. */
    fun rawPref(key: String, profileId: String = _profileId.value): Any? {
        val v = prefs.all[scopedKey(key, profileId)]
        // Segredo cifrado em repouso: o backup/leitura cru recebe o valor em
        // claro (o toggle de segredos continua mandando no que viaja).
        return if (key in SECURE_AT_REST && v is String) SecureStore.decrypt(v) else v
    }

    /** Grava o valor cru de uma pref do perfil. Tipos aceitos: os do SharedPreferences. */
    fun writeRawPref(key: String, value: Any?, profileId: String = _profileId.value) {
        val k = scopedKey(key, profileId)
        val ed = prefs.edit()
        when (value) {
            null -> ed.remove(k)
            is String -> ed.putString(k, if (key in SECURE_AT_REST && value.isNotEmpty()) SecureStore.encryptIfPlain(value) else value)
            is Int -> ed.putInt(k, value)
            is Long -> ed.putLong(k, value)
            is Float -> ed.putFloat(k, value)
            is Boolean -> ed.putBoolean(k, value)
            is Set<*> -> ed.putStringSet(k, value.filterIsInstance<String>().toSet())
            else -> return
        }
        ed.apply()
    }

    /** Valor cru de uma pref do aparelho (não é por perfil). null = ausente. */
    fun rawGlobalPref(key: String): Any? {
        val v = prefs.all[key]
        return if (key in SECURE_AT_REST && v is String) SecureStore.decrypt(v) else v
    }

    /** Grava o valor cru de uma pref do aparelho. */
    fun writeRawGlobalPref(key: String, value: Any?) {
        val ed = prefs.edit()
        when (value) {
            null -> ed.remove(key)
            is String -> ed.putString(key, if (key in SECURE_AT_REST && value.isNotEmpty()) SecureStore.encryptIfPlain(value) else value)
            is Int -> ed.putInt(key, value)
            is Long -> ed.putLong(key, value)
            is Float -> ed.putFloat(key, value)
            is Boolean -> ed.putBoolean(key, value)
            is Set<*> -> ed.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> return
        }
        ed.apply()
    }

    // ── Exibição da Início (por perfil, Fase B) ─────────────────────────────
    // Pôster pequeno por padrão (o Davi achou a Início grande demais). Um fluxo
    // só carrega as 7 prefs juntas; cada setter reescreve o conjunto e avisa.
    // Troca de perfil passa por refreshLayout() e recarrega as dele.
    private fun readHomeDisplay(): HomeDisplayPrefs {
        val size = runCatching { PosterSize.valueOf(prefs.getString(sk("pref_poster_size"), null) ?: "") }
            .getOrDefault(PosterSize.SMALL)
        val density = runCatching { HomeDensity.valueOf(prefs.getString(sk("pref_home_density"), null) ?: "") }
            .getOrDefault(HomeDensity.COMPACT)
        val hero = runCatching { HeroStyle.valueOf(prefs.getString(sk("pref_hero_style"), null) ?: "") }
            .getOrDefault(HeroStyle.FULL_BLEED)
        return HomeDisplayPrefs(
            posterSize = size,
            posterRadiusDp = prefs.getInt(sk("pref_poster_radius"), 14).coerceIn(4, 24),
            density = density,
            showPosterBadges = prefs.getBoolean(sk("pref_poster_badges"), false),
            // Lote 11 (v1.21.0): selos de qualidade/fonte LIGADOS por padrão
            // (decisão do Davi) — diferente do showPosterBadges da Fase B.
            showQualityBadges = prefs.getBoolean(sk("pref_poster_quality_badges"), true),
            heroStyle = hero,
            dynamicBackground = prefs.getBoolean(sk("pref_dynamic_bg"), false),
            sectionUnderline = prefs.getBoolean(sk("pref_section_underline"), true),
        )
    }

    private val _homeDisplay = MutableStateFlow(readHomeDisplay())
    /** Exibição da Início do perfil ativo, que avisa quem observa. */
    val homeDisplayFlow: StateFlow<HomeDisplayPrefs> = _homeDisplay.asStateFlow()

    /** Exibição da Início do perfil ativo. Gravar aqui já avisa quem observa. */
    var homeDisplay: HomeDisplayPrefs
        get() = _homeDisplay.value
        set(value) {
            prefs.edit()
                .putString(sk("pref_poster_size"), value.posterSize.name)
                .putInt(sk("pref_poster_radius"), value.posterRadiusDp)
                .putString(sk("pref_home_density"), value.density.name)
                .putBoolean(sk("pref_poster_badges"), value.showPosterBadges)
                .putBoolean(sk("pref_poster_quality_badges"), value.showQualityBadges)
                .putString(sk("pref_hero_style"), value.heroStyle.name)
                .putBoolean(sk("pref_dynamic_bg"), value.dynamicBackground)
                .putBoolean(sk("pref_section_underline"), value.sectionUnderline)
                .apply()
            _homeDisplay.value = value
        }

    /** Reescreve a exibição da Início a partir da atual. */
    fun updateHomeDisplay(transform: (HomeDisplayPrefs) -> HomeDisplayPrefs) {
        homeDisplay = transform(homeDisplay)
    }

    // Lote 24 (v1.34.0), itens 3–6 — Pastas da Home, abas da pílula,
    // MK Channel e Peak Cinema (por perfil, SCOPED_KEYS). Pastas guardam
    // JSON de HomeFolder24 (ver ui/lote24/HomeFolders24.kt); abas escondidas
    // guardam CSV de ids de BottomTab24 (nunca todas — ver sanitizeHidden).
    private val _homeFolders = MutableStateFlow(prefs.getString(sk("home_folders_v1"), "[]") ?: "[]")
    val homeFoldersFlow: StateFlow<String> = _homeFolders.asStateFlow()
    var homeFolders: String
        get() = _homeFolders.value
        set(value) { prefs.edit().putString(sk("home_folders_v1"), value).apply(); _homeFolders.value = value }

    private val _bottomTabsHidden = MutableStateFlow(prefs.getString(sk("bottom_tabs_hidden_v1"), "") ?: "")
    val bottomTabsHiddenFlow: StateFlow<String> = _bottomTabsHidden.asStateFlow()
    var bottomTabsHidden: String
        get() = _bottomTabsHidden.value
        set(value) { prefs.edit().putString(sk("bottom_tabs_hidden_v1"), value).apply(); _bottomTabsHidden.value = value }

    private val _bottomTabDefault = MutableStateFlow(prefs.getString(sk("bottom_tab_default_v1"), "home") ?: "home")
    val bottomTabDefaultFlow: StateFlow<String> = _bottomTabDefault.asStateFlow()
    var bottomTabDefault: String
        get() = _bottomTabDefault.value
        set(value) { prefs.edit().putString(sk("bottom_tab_default_v1"), value).apply(); _bottomTabDefault.value = value }

    private val _mkChannelSource = MutableStateFlow(prefs.getString(sk("mk_channel_source_v1"), "up_next") ?: "up_next")
    val mkChannelSourceFlow: StateFlow<String> = _mkChannelSource.asStateFlow()
    var mkChannelSource: String
        get() = _mkChannelSource.value
        set(value) {
            val clean = if (value in setOf("up_next", "watchlist", "marathon")) value else "up_next"
            prefs.edit().putString(sk("mk_channel_source_v1"), clean).apply(); _mkChannelSource.value = clean
        }

    private val _peakCinemaEnabled = MutableStateFlow(prefs.getBoolean(sk("peak_cinema_enabled_v1"), true))
    val peakCinemaEnabledFlow: StateFlow<Boolean> = _peakCinemaEnabled.asStateFlow()
    var peakCinemaEnabled: Boolean
        get() = _peakCinemaEnabled.value
        set(value) { prefs.edit().putBoolean(sk("peak_cinema_enabled_v1"), value).apply(); _peakCinemaEnabled.value = value }

    private val _peakCinemaMood = MutableStateFlow(prefs.getString(sk("peak_cinema_mood_v1"), "acao_adrenalina") ?: "acao_adrenalina")
    val peakCinemaMoodFlow: StateFlow<String> = _peakCinemaMood.asStateFlow()
    var peakCinemaMood: String
        get() = _peakCinemaMood.value
        set(value) { prefs.edit().putString(sk("peak_cinema_mood_v1"), value).apply(); _peakCinemaMood.value = value }

    // ── Página de detalhes (por perfil, Fase B) ─────────────────────────────
    // Fundo cinematográfico, transição do pôster, ações em ícones, layout de
    // abas e estilo do card de episódio. Cada pref tem um fluxo que avisa quem
    // observa (o detalhe lê daqui e aplica na hora, mesmo voltando das
    // Configurações); o var é o valor guardado, no mesmo padrão do heroTrailer.
    // Troca de perfil passa por refreshLayout() e recarrega as dele.

    private val _detailCinematic = MutableStateFlow(prefs.getBoolean(sk("pref_detail_cinematic"), false))
    /** Fundo cinematográfico ligado. Desligado, fica o backdrop no topo. */
    val detailCinematicFlow: StateFlow<Boolean> = _detailCinematic.asStateFlow()
    var detailCinematic: Boolean
        get() = _detailCinematic.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_cinematic"), value).apply(); _detailCinematic.value = value }

    private val _detailPosterTransition = MutableStateFlow(prefs.getBoolean(sk("pref_detail_poster_transition"), true))
    /** Transição do pôster ao abrir os detalhes. */
    val detailPosterTransitionFlow: StateFlow<Boolean> = _detailPosterTransition.asStateFlow()
    var detailPosterTransition: Boolean
        get() = _detailPosterTransition.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_poster_transition"), value).apply(); _detailPosterTransition.value = value }

    private val _detailIconActions = MutableStateFlow(prefs.getBoolean(sk("pref_detail_icon_actions"), true))
    /** Ações em ícones com rótulo abaixo do Reproduzir (em vez dos botões em vidro). */
    val detailIconActionsFlow: StateFlow<Boolean> = _detailIconActions.asStateFlow()
    var detailIconActions: Boolean
        get() = _detailIconActions.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_icon_actions"), value).apply(); _detailIconActions.value = value }

    private val _detailTabs = MutableStateFlow(prefs.getBoolean(sk("pref_detail_tabs"), false))
    /** Seções do detalhe em abas. Desligado, fica a rolagem única atual. */
    val detailTabsFlow: StateFlow<Boolean> = _detailTabs.asStateFlow()
    var detailTabs: Boolean
        get() = _detailTabs.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_tabs"), value).apply(); _detailTabs.value = value }

    private val _detailEpisodeStyle = MutableStateFlow(prefs.getString(sk("pref_detail_episode_style"), "horizontal") ?: "horizontal")
    /** Estilo do card de episódio: "horizontal" (com arte, o atual) ou "stacked" (foco em texto). */
    val detailEpisodeStyleFlow: StateFlow<String> = _detailEpisodeStyle.asStateFlow()
    var detailEpisodeStyle: String
        get() = _detailEpisodeStyle.value
        set(value) { prefs.edit().putString(sk("pref_detail_episode_style"), value).apply(); _detailEpisodeStyle.value = value }

    // Lote 2 item 9e (v1.47.0) — temporadas no detalhe: "posters" (grade de
    // pôsteres, estilo BestCine) ou "text" (chips de texto, o de antes).
    private val _detailSeasonStyle = MutableStateFlow(prefs.getString(sk("pref_detail_season_style"), "posters") ?: "posters")
    val detailSeasonStyleFlow: StateFlow<String> = _detailSeasonStyle.asStateFlow()
    var detailSeasonStyle: String
        get() = _detailSeasonStyle.value
        set(value) {
            val clean = if (value == "text") "text" else "posters"
            prefs.edit().putString(sk("pref_detail_season_style"), clean).apply(); _detailSeasonStyle.value = clean
        }

    // (v1.10.0, Lote 2 item 5) Mostrar ou ocultar as notas (ratings do TMDB) nos
    // cards de episódio — detalhe e painel de episódios do player. Padrão true:
    // quem não mexer continua vendo as notas como antes. Desligado, a nota some
    // da meta do card E o Rating Map some junto (o mapa É a nota, em cor).
    private val _detailEpisodeRatings = MutableStateFlow(prefs.getBoolean(sk("pref_detail_episode_ratings"), true))
    /** Notas dos episódios visíveis nos cards (e no Rating Map / painel do player). */
    val detailEpisodeRatingsFlow: StateFlow<Boolean> = _detailEpisodeRatings.asStateFlow()
    var detailEpisodeRatings: Boolean
        get() = _detailEpisodeRatings.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_episode_ratings"), value).apply(); _detailEpisodeRatings.value = value }

    // (v1.11.0, Lote 3 item 6) Título em idioma original na página de
    // detalhes — linha secundária abaixo do título traduzido (ou do logo).
    // Padrão false: quem não mexer continua vendo só o título traduzido.
    // Sem dado do TMDB (original_title/original_name vazio) não mostra nada.
    private val _detailOriginalTitle = MutableStateFlow(prefs.getBoolean(sk("pref_detail_original_title"), false))
    /** Título original (TMDB) visível na página de detalhes. */
    val detailOriginalTitleFlow: StateFlow<Boolean> = _detailOriginalTitle.asStateFlow()
    var detailOriginalTitle: Boolean
        get() = _detailOriginalTitle.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_original_title"), value).apply(); _detailOriginalTitle.value = value }

    // Lote 8 — Tela de detalhe (v1.18.0): nota agregada, avaliações do Trakt
    // e frases/ficha (Wikiquote/Wikipédia). Padrão true: quem não mexer
    // continua vendo as seções quando houver dado real para mostrar.
    private val _detailShowAggregateRating = MutableStateFlow(prefs.getBoolean(sk("pref_detail_show_aggregate_rating"), true))
    /** Nota agregada (MDBList) visível na página de detalhes. */
    val detailShowAggregateRatingFlow: StateFlow<Boolean> = _detailShowAggregateRating.asStateFlow()
    var detailShowAggregateRating: Boolean
        get() = _detailShowAggregateRating.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_show_aggregate_rating"), value).apply(); _detailShowAggregateRating.value = value }

    private val _detailShowTraktReviews = MutableStateFlow(prefs.getBoolean(sk("pref_detail_show_trakt_reviews"), true))
    /** Avaliações do Trakt ("O que estão dizendo") visíveis na página de detalhes. */
    val detailShowTraktReviewsFlow: StateFlow<Boolean> = _detailShowTraktReviews.asStateFlow()
    var detailShowTraktReviews: Boolean
        get() = _detailShowTraktReviews.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_show_trakt_reviews"), value).apply(); _detailShowTraktReviews.value = value }

    private val _detailShowQuotes = MutableStateFlow(prefs.getBoolean(sk("pref_detail_show_quotes"), true))
    /** Frases e ficha de produção (Wikiquote/Wikipédia) visíveis na página de detalhes. */
    val detailShowQuotesFlow: StateFlow<Boolean> = _detailShowQuotes.asStateFlow()
    var detailShowQuotes: Boolean
        get() = _detailShowQuotes.value
        set(value) { prefs.edit().putBoolean(sk("pref_detail_show_quotes"), value).apply(); _detailShowQuotes.value = value }

    // Lote 12 — Frente 3 (Notas e atualizador, v1.22.0): fonte da nota
    // exibida de FILMES e SÉRIES no detalhe (e da série no navegador de
    // episódios). "auto" (padrão) = MDBList quando conectado e ligado, senão
    // TMDB; "mdblist" força o MDBList (sem nota p/ o título, o TMDB assume
    // como fallback — nunca se inventa nota); "tmdb" força o TMDB.
    // O MDBList não tem nota por episódio (`m` só aceita `movie|show`), por
    // isso a nota DO EPISÓDIO segue a pref abaixo (Lote 24, item 12).
    // Por perfil (SCOPED_KEYS).
    private val _ratingsSource = MutableStateFlow(prefs.getString(sk("pref_ratings_source"), "auto") ?: "auto")
    /** Fonte da nota exibida de filmes e séries: "auto" | "mdblist" | "tmdb". */
    val ratingsSourceFlow: StateFlow<String> = _ratingsSource.asStateFlow()
    var ratingsSource: String
        get() = _ratingsSource.value
        set(value) {
            val clean = if (value in setOf("auto", "mdblist", "tmdb")) value else "auto"
            prefs.edit().putString(sk("pref_ratings_source"), clean).apply(); _ratingsSource.value = clean
        }

    // Lote 24 (v1.34.0), item 12 — Fontes da nota dos episódios (ver
    // data/ratings/EpisodeRatings.kt). O modo é por perfil (SCOPED_KEYS);
    // a chave do OMDb é DO USUÁRIO e global (do aparelho), no mesmo padrão
    // da chave do MDBList: vazio = fonte desligada. Nenhuma chave embutida.
    private val _episodeRatingMode = MutableStateFlow(prefs.getString(sk("episode_rating_mode_v1"), "average") ?: "average")
    val episodeRatingModeFlow: StateFlow<String> = _episodeRatingMode.asStateFlow()
    var episodeRatingMode: String
        get() = _episodeRatingMode.value
        set(value) {
            val clean = if (value in setOf("average", "tmdb", "trakt", "omdb", "tvmaze")) value else "average"
            prefs.edit().putString(sk("episode_rating_mode_v1"), clean).apply(); _episodeRatingMode.value = clean
        }

    private val _omdbApiKey = MutableStateFlow(secGetGlobal("omdb_api_key"))
    val omdbApiKeyFlow: StateFlow<String> = _omdbApiKey.asStateFlow()
    var omdbApiKey: String
        get() = _omdbApiKey.value
        set(value) { val clean = value.trim(); secPutGlobal("omdb_api_key", clean); _omdbApiKey.value = clean }

    // Frente 2 (item 2.2, v1.52.0) — chave PREMIUM da TheSportsDB, DO USUÁRIO
    // (global, do aparelho — igual à do OMDb/TheTVDB). Nada é embutido no app:
    // sem a chave, a fonte `eventsday`/`eventstv` fica desligada e a aba
    // Esportes se comporta exatamente como antes. Segredo: cifrado em repouso
    // (SECURE_AT_REST) e só viaja no backup com o toggle de segredos ligado
    // (SECRET_GLOBAL_KEYS).
    private val _sportsDbApiKey = MutableStateFlow(secGetGlobal("sports_thesportsdb_key"))
    val sportsDbApiKeyFlow: StateFlow<String> = _sportsDbApiKey.asStateFlow()
    var sportsDbApiKey: String
        get() = _sportsDbApiKey.value
        set(value) { val clean = value.trim(); secPutGlobal("sports_thesportsdb_key", clean); _sportsDbApiKey.value = clean }

    // ── Frente 4 (item 4.1, v1.52.0) — Motor Usenet (NNTP) + Newznab ───────
    // Tudo DO USUÁRIO (provedor + indexador), NADA embutido: sem cadastro, a
    // Usenet continua só pelo TorBox, como antes. Credenciais (usuário/senha
    // do provedor e API key do indexador) cifradas em repouso como as demais
    // chaves; host/porta/SSL/base/UA são config do aparelho (GLOBAL_KEYS do
    // backup). Os segredos viajam só com o toggle de segredos ligado
    // (SECRET_GLOBAL_KEYS do AotvBackup — mesmo precedente do OMDb/MDBList).
    var usenetHost: String
        // JOTV 1.0.33 (lote 10): guarda SÓ o domínio — e a leitura normaliza
        // o valor já salvo, p/ quem colou com `https://` antes da mudança
        // migrar sem precisar salvar de novo (ver [NntpHost.normalizar]).
        get() = NntpHost.normalizar(prefs.getString("usenet_host", "") ?: "")
        set(value) { prefs.edit().putString("usenet_host", NntpHost.normalizar(value)).apply() }
    var usenetPort: Int
        get() = prefs.getInt("usenet_port", 563)
        set(value) { prefs.edit().putInt("usenet_port", value.coerceIn(1, 65535)).apply() }
    var usenetSsl: Boolean
        get() = prefs.getBoolean("usenet_ssl", true)
        set(value) { prefs.edit().putBoolean("usenet_ssl", value).apply() }
    var usenetUser: String
        get() = secGetGlobal("usenet_user")
        set(value) { secPutGlobal("usenet_user", value.trim()) }
    var usenetPass: String
        get() = secGetGlobal("usenet_pass")
        set(value) { secPutGlobal("usenet_pass", value.trim()) }
    // U2 (JOTV 1.0.31 item 6, lote v1.54.0): PROVEDOR DE RESERVA — artigo que
    // faltou, veio com CRC errado ou truncado no provedor principal é pedido
    // a este segundo provedor antes de a fonte falhar. Opcional (em branco =
    // sem reserva, comportamento de antes). Mesmo tratamento do principal:
    // usuário/senha cifrados no cofre (SECRET_GLOBAL_KEYS do AotvBackup),
    // host/porta/SSL globais.
    var usenetBackupHost: String
        // Mesma normalização do provedor principal (JOTV 1.0.33, lote 10).
        get() = NntpHost.normalizar(prefs.getString("usenet_host_backup", "") ?: "")
        set(value) { prefs.edit().putString("usenet_host_backup", NntpHost.normalizar(value)).apply() }
    var usenetBackupPort: Int
        get() = prefs.getInt("usenet_port_backup", 563)
        set(value) { prefs.edit().putInt("usenet_port_backup", value.coerceIn(1, 65535)).apply() }
    var usenetBackupSsl: Boolean
        get() = prefs.getBoolean("usenet_ssl_backup", true)
        set(value) { prefs.edit().putBoolean("usenet_ssl_backup", value).apply() }
    var usenetBackupUser: String
        get() = secGetGlobal("usenet_user_backup")
        set(value) { secPutGlobal("usenet_user_backup", value.trim()) }
    var usenetBackupPass: String
        get() = secGetGlobal("usenet_pass_backup")
        set(value) { secPutGlobal("usenet_pass_backup", value.trim()) }
    var newznabBase: String
        get() = prefs.getString("newznab_base", "")?.trim().orEmpty()
        set(value) { prefs.edit().putString("newznab_base", value.trim().trimEnd('/')).apply() }
    var newznabApiKey: String
        get() = secGetGlobal("newznab_apikey")
        set(value) { secPutGlobal("newznab_apikey", value.trim()) }
    // U1 (JOTV 1.0.31, lote v1.54.0): VÁRIOS indexadores Newznab — a lista
    // serializada (uma linha por indexador; campos URL-encodados separados
    // por |) vai no COFRE, com a mesma proteção da chave singular antiga.
    // Sintaxe/ migração em [UsenetIndexers.load]/[UsenetIndexers.save].
    var usenetIndexersJson: String
        get() = secGetGlobal("usenet_indexers_v1")
        set(value) { secPutGlobal("usenet_indexers_v1", value) }
    /** User agent do cliente NNTP/Newznab — editável, como o JOTV 1.0.28 pede. */
    var usenetUserAgent: String
        get() = prefs.getString("usenet_ua", "")?.trim().takeUnless { it.isNullOrBlank() }
            ?: "AOTV/${com.aotv.app.BuildConfig.VERSION_NAME} (Android)"
        set(value) { prefs.edit().putString("usenet_ua", value.trim()).apply() }

    // Lote 24 (v1.34.0), item 3 — Último código de setup de addons gerado
    // (global, do aparelho). O código em si não tem segredo: é só a lista de
    // addons instalados codificada p/ compartilhar com outro aparelho.
    private val _addonShareCodeLast = MutableStateFlow(prefs.getString("addon_share_code_last_v1", "") ?: "")
    val addonShareCodeLastFlow: StateFlow<String> = _addonShareCodeLast.asStateFlow()
    var addonShareCodeLast: String
        get() = _addonShareCodeLast.value
        set(value) { prefs.edit().putString("addon_share_code_last_v1", value).apply(); _addonShareCodeLast.value = value }

    // ── Streams: folha de fontes (por perfil, Fase C) ───────────────────────
    // Pesquisa, emblemas, logo do addon e fontes fixadas. Cada pref tem um fluxo
    // que avisa quem observa (a folha lê daqui e aplica na hora); o var é o valor
    // guardado, no mesmo padrão das prefs da Fase B. Troca de perfil passa por
    // refreshLayout() e recarrega as dele.

    private val _streamSearch = MutableStateFlow(prefs.getBoolean(sk("pref_stream_search"), true))
    /** Barra de pesquisa na folha de fontes. */
    val streamSearchFlow: StateFlow<Boolean> = _streamSearch.asStateFlow()
    var streamSearch: Boolean
        get() = _streamSearch.value
        set(value) { prefs.edit().putBoolean(sk("pref_stream_search"), value).apply(); _streamSearch.value = value }

    private val _streamBadgesSize = MutableStateFlow(prefs.getBoolean(sk("pref_stream_badges_size"), true))
    /** Emblema de tamanho nas fontes (ex.: "2,4 GB", quando o provider informa). */
    val streamBadgesSizeFlow: StateFlow<Boolean> = _streamBadgesSize.asStateFlow()
    var streamBadgesSize: Boolean
        get() = _streamBadgesSize.value
        set(value) { prefs.edit().putBoolean(sk("pref_stream_badges_size"), value).apply(); _streamBadgesSize.value = value }

    private val _streamBadgesCodec = MutableStateFlow(prefs.getBoolean(sk("pref_stream_badges_codec"), true))
    /** Emblema de codec nas fontes (ex.: "HEVC", "AV1", quando o provider informa). */
    val streamBadgesCodecFlow: StateFlow<Boolean> = _streamBadgesCodec.asStateFlow()
    var streamBadgesCodec: Boolean
        get() = _streamBadgesCodec.value
        set(value) { prefs.edit().putBoolean(sk("pref_stream_badges_codec"), value).apply(); _streamBadgesCodec.value = value }

    private val _streamBadgesLang = MutableStateFlow(prefs.getBoolean(sk("pref_stream_badges_lang"), true))
    /** Emblema de idioma nas fontes ("Dublado" / "Legendado"). */
    val streamBadgesLangFlow: StateFlow<Boolean> = _streamBadgesLang.asStateFlow()
    var streamBadgesLang: Boolean
        get() = _streamBadgesLang.value
        set(value) { prefs.edit().putBoolean(sk("pref_stream_badges_lang"), value).apply(); _streamBadgesLang.value = value }

    private val _streamBadgesPos = MutableStateFlow(prefs.getString(sk("pref_stream_badges_pos"), "stats") ?: "stats")
    /** Posição dos emblemas: "stats" (no canto superior direito, o atual) ou "pills" (na linha de pills). */
    val streamBadgesPosFlow: StateFlow<String> = _streamBadgesPos.asStateFlow()
    var streamBadgesPos: String
        get() = _streamBadgesPos.value
        set(value) { prefs.edit().putString(sk("pref_stream_badges_pos"), value).apply(); _streamBadgesPos.value = value }

    private val _streamLogo = MutableStateFlow(prefs.getBoolean(sk("pref_stream_logo"), true))
    /** Logo do addon ao lado do nome da fonte (quando o addon tem logo no manifest). */
    val streamLogoFlow: StateFlow<Boolean> = _streamLogo.asStateFlow()
    var streamLogo: Boolean
        get() = _streamLogo.value
        set(value) { prefs.edit().putBoolean(sk("pref_stream_logo"), value).apply(); _streamLogo.value = value }

    // ── Selos com logo (Lote 19 item 9, v1.29.0) ─────────────────────────
    private val _badgePackUrl = MutableStateFlow(prefs.getString(sk("pref_badge_pack_url"), "") ?: "")
    /** URL do pack de selos (JSON) colada pelo usuário. "" = sem pack (padrão). */
    val badgePackUrlFlow: StateFlow<String> = _badgePackUrl.asStateFlow()
    var badgePackUrl: String
        get() = _badgePackUrl.value
        set(value) { prefs.edit().putString(sk("pref_badge_pack_url"), value).apply(); _badgePackUrl.value = value }

    private val _badgePackJson = MutableStateFlow(prefs.getString(sk("pref_badge_pack_json"), "") ?: "")
    /** JSON do pack carregado (guardado; as imagens ficam no cache do Coil). */
    val badgePackJsonFlow: StateFlow<String> = _badgePackJson.asStateFlow()
    var badgePackJson: String
        get() = _badgePackJson.value
        set(value) { prefs.edit().putString(sk("pref_badge_pack_json"), value).apply(); _badgePackJson.value = value }

    private val _badgePackEnabled = MutableStateFlow(prefs.getBoolean(sk("pref_badge_pack_enabled"), true))
    /** Selos com logo ligados. Desligado, a folha usa só os selos de texto. */
    val badgePackEnabledFlow: StateFlow<Boolean> = _badgePackEnabled.asStateFlow()
    var badgePackEnabled: Boolean
        get() = _badgePackEnabled.value
        set(value) { prefs.edit().putBoolean(sk("pref_badge_pack_enabled"), value).apply(); _badgePackEnabled.value = value }

    /**
     * SEMÂNTICA DE "USAR PRIMÁRIOS" (Lote 3, v1.11.0; plugins e escopo em
     * v1.46.0, Lote 1 item 1) — espelho do NuvioAccountService (perfil do
     * Nuvio com usesPrimaryAddons resolve os addons com o índice 1, o
     * principal). A lista de addons Stremio ([addonEntries]) e os
     * repositórios de plugins ([pluginRepoList]) são POR PERFIL, com
     * herança primária: com o toggle ligado, o perfil lê E grava a lista
     * do perfil principal em vez da sua ([addonOwnerId]/[pluginOwnerId]);
     * desligado, cada perfil tem a sua. O perfil principal com o toggle
     * ligado é no-op (ele já é o primário). As chaves de debrid seguem a
     * flag de addons primários (ver DebridService) — não há flag própria
     * de debrid no Nuvio. O que também é por perfil é a lista de FONTES
     * FIXADAS (pref_stream_pinned, Fase C: a ordem/fixação na folha de
     * fontes), que usa [pinnedOwnerId]. A importação da conta Nuvio (que
     * já usa usesPrimaryAddons no servidor) troca para o perfil de
     * destino antes de escrever, e os accessors resolvem o dono sozinhos.
     */
    fun pinnedOwnerId(): String =
        if (profile.usePrimaryAddons && _profileId.value != MAIN_PROFILE) MAIN_PROFILE else _profileId.value

    /**
     * Dono efetivo dos addons do perfil ativo: com "usar addons primários"
     * ligado, o perfil lê e grava os addons do principal em vez dos seus.
     * O principal é dono de si mesmo.
     */
    fun addonOwnerId(): String =
        if (profile.usePrimaryAddons && _profileId.value != MAIN_PROFILE) MAIN_PROFILE else _profileId.value

    /**
     * Dono efetivo dos repositórios de plugins do perfil ativo: igual ao
     * de addons, com a flag de plugins ([Profile.usePrimaryPlugins]).
     */
    fun pluginOwnerId(): String =
        if (profile.usePrimaryPlugins && _profileId.value != MAIN_PROFILE) MAIN_PROFILE else _profileId.value

    private fun readStringList(key: String): List<String> = readStringListFor(key, _profileId.value)

    private fun readStringListFor(key: String, profileId: String): List<String> = runCatching {
        val arr = org.json.JSONArray(prefs.getString(scopedKey(key, profileId), "[]"))
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun writeStringList(key: String, value: List<String>) {
        val arr = org.json.JSONArray()
        value.forEach { arr.put(it) }
        prefs.edit().putString(sk(key), arr.toString()).apply()
    }

    // Lote 12 (v1.22.0): mapa canal → texto guardado como objeto JSON
    // (mesmo padrão de "live_audio_v1"). Chave vazia ou valor em branco
    // não entram; leitura tolera JSON quebrado (volta vazio).
    private fun readStringMap(key: String): Map<String, String> = runCatching {
        val o = org.json.JSONObject(prefs.getString(sk(key), null) ?: "{}")
        o.keys().asSequence().associateWith { k -> o.optString(k) }.filterValues { it.isNotBlank() }
    }.getOrDefault(emptyMap())

    private fun writeStringMap(key: String, value: Map<String, String>) {
        val o = org.json.JSONObject()
        value.entries.filter { it.key.isNotBlank() && it.value.isNotBlank() }.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString(sk(key), o.toString()).apply()
    }

    /** Grava a lista de fixadas no dono efetivo (ver [pinnedOwnerId]). */
    private fun writePinnedList(value: List<String>) {
        val arr = org.json.JSONArray()
        value.forEach { arr.put(it) }
        prefs.edit().putString(scopedKey("pref_stream_pinned", pinnedOwnerId()), arr.toString()).apply()
    }

    private val _streamPinned = MutableStateFlow(readStringListFor("pref_stream_pinned", pinnedOwnerId()))
    /** Addons fixados no topo da folha de fontes, na ordem (nomes de addon). Vazio = nenhum fixado. Com "usar addons primários" ligado, é a lista do perfil principal (ver [pinnedOwnerId]). */
    val streamPinnedFlow: StateFlow<List<String>> = _streamPinned.asStateFlow()
    var streamPinned: List<String>
        get() = _streamPinned.value
        set(value) { writePinnedList(value); _streamPinned.value = value }

    // ── Ranking de fontes (Lote 17, v1.27.0) ─────────────────────────────
    // Preset, estratégia, filtro de idioma e ordem manual — por perfil, no
    // mesmo padrão de fluxo + var das prefs da Fase C. A saúde aprendida
    // ([sourceHealth]) é mapa host → [SourceHealth], lido do disco a cada
    // acesso (sem fluxo: quem grava é o teste das fontes e o player, em lote).

    private val _sourcePreset = MutableStateFlow(prefs.getString(sk("pref_source_preset_v1"), "balanced") ?: "balanced")
    /** Preset de fonte: "best" (melhor imagem) | "balanced" | "fast" (início rápido). */
    val sourcePresetFlow: StateFlow<String> = _sourcePreset.asStateFlow()
    var sourcePreset: String
        get() = _sourcePreset.value
        set(value) {
            val clean = if (value in setOf("best", "balanced", "fast")) value else "balanced"
            prefs.edit().putString(sk("pref_source_preset_v1"), clean).apply(); _sourcePreset.value = clean
        }

    private val _sourceStrategy = MutableStateFlow(prefs.getString(sk("pref_source_strategy_v1"), "quality") ?: "quality")
    /** Estratégia de ranking: "quality" | "speed" | "reliability" | "language". */
    val sourceStrategyFlow: StateFlow<String> = _sourceStrategy.asStateFlow()
    var sourceStrategy: String
        get() = _sourceStrategy.value
        set(value) {
            val clean = if (value in setOf("quality", "speed", "reliability", "language")) value else "quality"
            prefs.edit().putString(sk("pref_source_strategy_v1"), clean).apply(); _sourceStrategy.value = clean
        }

    private val _sourceLangFilter = MutableStateFlow(prefs.getString(sk("pref_source_lang_filter_v1"), "") ?: "")
    /** Filtro de idioma da lista: "" (todos) | "dub" | "leg" | "original". */
    val sourceLangFilterFlow: StateFlow<String> = _sourceLangFilter.asStateFlow()
    var sourceLangFilter: String
        get() = _sourceLangFilter.value
        set(value) {
            val clean = if (value in setOf("", "dub", "leg", "original")) value else ""
            prefs.edit().putString(sk("pref_source_lang_filter_v1"), clean).apply(); _sourceLangFilter.value = clean
        }

    private val _sourceOriginalFirst = MutableStateFlow(prefs.getBoolean(sk("pref_source_original_first_v1"), false))
    /** "Original primeiro": áudio sem marca de dublado/legendado ganha pontos no ranking. */
    val sourceOriginalFirstFlow: StateFlow<Boolean> = _sourceOriginalFirst.asStateFlow()
    var sourceOriginalFirst: Boolean
        get() = _sourceOriginalFirst.value
        set(value) { prefs.edit().putBoolean(sk("pref_source_original_first_v1"), value).apply(); _sourceOriginalFirst.value = value }

    private val _sourceManualOrder = MutableStateFlow(readStringList("pref_source_manual_order_v1"))
    /** Ordem manual das fontes (nomes de addon, na ordem escolhida): vale por cima do ranking. Vazio = sem ordem manual. */
    val sourceManualOrderFlow: StateFlow<List<String>> = _sourceManualOrder.asStateFlow()
    var sourceManualOrder: List<String>
        get() = _sourceManualOrder.value
        set(value) { writeStringList("pref_source_manual_order_v1", value); _sourceManualOrder.value = value }

    private val _sourceHideUnplayable = MutableStateFlow(prefs.getBoolean(sk("pref_source_hide_unplayable_v1"), true))
    /** Esconde fontes com codec que este aparelho não decodifica (AV1/HEVC sem suporte). */
    val sourceHideUnplayableFlow: StateFlow<Boolean> = _sourceHideUnplayable.asStateFlow()
    var sourceHideUnplayable: Boolean
        get() = _sourceHideUnplayable.value
        set(value) { prefs.edit().putBoolean(sk("pref_source_hide_unplayable_v1"), value).apply(); _sourceHideUnplayable.value = value }

    private val _sourceRememberPick = MutableStateFlow(prefs.getBoolean(sk("pref_source_remember_pick_v1"), true))
    /** "Lembrar minha escolha por título": a última fonte à mão ganha pontos no ranking do título. */
    val sourceRememberPickFlow: StateFlow<Boolean> = _sourceRememberPick.asStateFlow()
    var sourceRememberPick: Boolean
        get() = _sourceRememberPick.value
        set(value) { prefs.edit().putBoolean(sk("pref_source_remember_pick_v1"), value).apply(); _sourceRememberPick.value = value }

    private val _sourceFormat = MutableStateFlow(prefs.getString(sk("pref_source_format_v1"), "auto") ?: "auto")
    /** Formato de fonte preferido (Lote mpv 3, v1.38.0): "auto" (sem bônus), "hls" ou "mp4" — vale como bônus no score do ranking (ver SourceRanking). */
    val sourceFormatFlow: StateFlow<String> = _sourceFormat.asStateFlow()
    var sourceFormat: String
        get() = _sourceFormat.value
        set(value) { prefs.edit().putString(sk("pref_source_format_v1"), value).apply(); _sourceFormat.value = value }

    // Frente 4 (item 4.3c, v1.52.0): modo de exibição do cartão de fonte —
    // "padrao" = o de sempre (pills de qualidade, codec, tamanho…), "addon" =
    // o texto CRU que o addon mandou (releaseText/label — dado bruto nunca
    // reescrito), "aiostreams" = linha única no modelo do formatador do
    // AIOStreams ("4K | HEVC | DD+ | Dublado | 2,3 GB"), montada SÓ do que o
    // app já sabe de fato (nunca inventa campo).
    private val _sourceVisualMode = MutableStateFlow(prefs.getString(sk("source_visual_v1"), "padrao") ?: "padrao")
    /** Modo de exibição do cartão de fonte (item 4.3c): "padrao" / "addon" / "aiostreams". */
    val sourceVisualModeFlow: StateFlow<String> = _sourceVisualMode.asStateFlow()
    var sourceVisualMode: String
        get() = _sourceVisualMode.value
        set(value) {
            val v = if (value in listOf("padrao", "addon", "aiostreams")) value else "padrao"
            prefs.edit().putString(sk("source_visual_v1"), v).apply(); _sourceVisualMode.value = v
        }

    /** Saúde aprendida por host (ver [SourceHealth]): o que funciona neste aparelho. */
    var sourceHealth: Map<String, com.aotv.app.data.remote.SourceHealth>
        get() = com.aotv.app.data.remote.decodeHealthMap(prefs.getString(sk("pref_source_health_v1"), null))
        set(value) { prefs.edit().putString(sk("pref_source_health_v1"), com.aotv.app.data.remote.encodeHealthMap(value)).apply() }

    // ── Player (por perfil, Fase C) ──────────────────────────────────────────
    // Botões configuráveis, tocar-p/-buscar, Volume Boost, mini player e
    // "A seguir" automático. Mesmo padrão de fluxo + var das prefs da Fase B.

    private val _playerButtons = MutableStateFlow(readStringList("pref_player_buttons"))
    /** Botões do player na ordem escolhida (ids de [DEFAULT_PLAYER_BUTTONS]). Vazio = padrão. */
    val playerButtonsFlow: StateFlow<List<String>> = _playerButtons.asStateFlow()
    var playerButtons: List<String>
        get() = _playerButtons.value
        set(value) { writeStringList("pref_player_buttons", value); _playerButtons.value = value }

    init {
        // Lote 19 (item 3): o modelo de link mora aqui, mas quem resolve as
        // URLs é o CustomPosters (usado por cards/detalhe) — sincroniza agora.
        CustomPosters.set(customPosterTemplate)
        migratePlayerButtonsV127()
        // v1.46.1 (hotfix): junta perfis duplicados herdados da v1.46.0.
        dedupeProfiles()
        // v1.47.0 (Lote 2 item 6): Continuar assistindo fora do destaque.
        migrateHeroCatalogsV147()
    }

    /**
     * Migração v1.27.0 (Lote 17 item 15): "color" e "info" entraram no
     * [DEFAULT_PLAYER_BUTTONS] e ganharam toggle. Quem salvou uma ordem antes
     * disso nunca teve como desligá-los — a falta deles na lista guardada NÃO
     * é "desligado", é "não existia o toggle". Anexa os dois no fim (na ordem
     * do padrão) uma única vez por perfil; quem desligar depois, o toggle tira.
     * A flag é só contabilidade e NÃO entra em SCOPED_KEYS (não é dado do usuário).
     */
    private fun migratePlayerButtonsV127() {
        if (prefs.getBoolean(sk("player_buttons_v127_migrated"), false)) return
        val saved = readStringList("pref_player_buttons")
        if (saved.isNotEmpty()) {
            val missing = listOf("color", "info").filterNot { it in saved }
            if (missing.isNotEmpty()) {
                val migrated = saved + missing
                writeStringList("pref_player_buttons", migrated)
                _playerButtons.value = migrated
            }
        }
        prefs.edit().putBoolean(sk("player_buttons_v127_migrated"), true).apply()
    }

    /**
     * Migração v1.47.0 (Lote 2 item 6): o Continuar assistindo sai dos
     * catálogos do destaque por padrão — os itens dele não têm nota nem
     * sinopse e dominam as 12 vagas do Hero. Remove "sys:continue" dos
     * conjuntos já gravados, em todos os perfis, uma única vez; quem quiser
     * religa o toggle em Personalizar Início. A flag é global (não é dado
     * de perfil) e NÃO entra em SCOPED_KEYS. Opera direto nas prefs (não no
     * flow `_heroCatalogs`, que só inicializa depois deste init e lê o valor
     * já migrado).
     */
    private fun migrateHeroCatalogsV147() {
        if (prefs.getBoolean("hero_catalogs_v147_migrated", false)) return
        val ed = prefs.edit()
        (_profiles.value.map { it.id } + MAIN_PROFILE).distinct().forEach { id ->
            val key = scopedKey("home_hero_catalogs_v1", id)
            val saved = prefs.getStringSet(key, null) ?: return@forEach
            if (SystemRow.CONTINUE.key in saved) {
                ed.putStringSet(key, (saved - SystemRow.CONTINUE.key).toSet())
            }
        }
        ed.putBoolean("hero_catalogs_v147_migrated", true).apply()
    }

    private val _playerTopActions = MutableStateFlow(readStringList("pref_player_top_actions"))
    /** Botões do topo do player (ids de [DEFAULT_PLAYER_TOP_ACTIONS]). Vazio = padrão. "Voltar" sempre aparece. */
    val playerTopActionsFlow: StateFlow<List<String>> = _playerTopActions.asStateFlow()
    var playerTopActions: List<String>
        get() = _playerTopActions.value
        set(value) { writeStringList("pref_player_top_actions", value); _playerTopActions.value = value }

    private val _playerTapSeek = MutableStateFlow(prefs.getBoolean(sk("pref_player_tap_seek"), true))
    /** Tocar na barra de progresso pula para aquele ponto (além de arrastar). */
    val playerTapSeekFlow: StateFlow<Boolean> = _playerTapSeek.asStateFlow()
    var playerTapSeek: Boolean
        get() = _playerTapSeek.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_tap_seek"), value).apply(); _playerTapSeek.value = value }

    private val _playerFrameRate = MutableStateFlow(prefs.getBoolean(sk("pref_player_frame_rate"), true))
    /** Sincronizar a taxa de atualização da tela com o fps do stream (Lote 16 item 4). */
    val playerFrameRateFlow: StateFlow<Boolean> = _playerFrameRate.asStateFlow()
    var playerFrameRate: Boolean
        get() = _playerFrameRate.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_frame_rate"), value).apply(); _playerFrameRate.value = value }

    private val _subForeignOnly = MutableStateFlow(prefs.getBoolean(sk("sub_foreign_only"), false))
    /** "Foreign audio only" (Lote 16 item 3): a legenda só abre sozinha quando o áudio é estrangeiro p/ o idioma do perfil. */
    val subForeignOnlyFlow: StateFlow<Boolean> = _subForeignOnly.asStateFlow()
    var subForeignOnly: Boolean
        get() = _subForeignOnly.value
        set(value) { prefs.edit().putBoolean(sk("sub_foreign_only"), value).apply(); _subForeignOnly.value = value }

    private val _subHideSdh = MutableStateFlow(prefs.getBoolean(sk("sub_hide_sdh"), false))
    /** Ocultar legendas SDH/CC (Lote 16 item 3) na escolha automática da legenda. */
    val subHideSdhFlow: StateFlow<Boolean> = _subHideSdh.asStateFlow()
    var subHideSdh: Boolean
        get() = _subHideSdh.value
        set(value) { prefs.edit().putBoolean(sk("sub_hide_sdh"), value).apply(); _subHideSdh.value = value }

    private val _playerSwipeSeek = MutableStateFlow(prefs.getBoolean(sk("pref_player_swipe_seek"), true))
    /** Deslizar horizontalmente sobre o vídeo avança/retrocede 10s (Lote 1, v1.9.0). */
    val playerSwipeSeekFlow: StateFlow<Boolean> = _playerSwipeSeek.asStateFlow()
    var playerSwipeSeek: Boolean
        get() = _playerSwipeSeek.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_swipe_seek"), value).apply(); _playerSwipeSeek.value = value }

    // Lote 2 item 4 (v1.47.0) — intervalos de pulo do player, em segundos
    // (5/10/15/20/30), voltar e avançar independentes. Padrão 10 (o fixo de
    // antes). Por perfil, como tapSeek/swipeSeek.
    private val _playerSkipBackSecs = MutableStateFlow(prefs.getInt(sk("pref_player_skip_back_secs"), 10))
    /** Segundos do pulo p/ trás (botões, DPAD, duplo toque e deslizar). */
    val playerSkipBackSecsFlow: StateFlow<Int> = _playerSkipBackSecs.asStateFlow()
    var playerSkipBackSecs: Int
        get() = _playerSkipBackSecs.value
        set(value) { val v = value.coerceIn(5, 30); prefs.edit().putInt(sk("pref_player_skip_back_secs"), v).apply(); _playerSkipBackSecs.value = v }

    private val _playerSkipFwdSecs = MutableStateFlow(prefs.getInt(sk("pref_player_skip_fwd_secs"), 10))
    /** Segundos do pulo p/ frente (botões, DPAD, duplo toque e deslizar). */
    val playerSkipFwdSecsFlow: StateFlow<Int> = _playerSkipFwdSecs.asStateFlow()
    var playerSkipFwdSecs: Int
        get() = _playerSkipFwdSecs.value
        set(value) { val v = value.coerceIn(5, 30); prefs.edit().putInt(sk("pref_player_skip_fwd_secs"), v).apply(); _playerSkipFwdSecs.value = v }

    private val _playerSpeed = MutableStateFlow(prefs.getFloat(sk("pref_player_speed"), 1f))
    /** Velocidade de reprodução salva do perfil (0,5x–2x; Lote 1, v1.9.0). */
    val playerSpeedFlow: StateFlow<Float> = _playerSpeed.asStateFlow()
    var playerSpeed: Float
        get() = _playerSpeed.value
        set(value) { prefs.edit().putFloat(sk("pref_player_speed"), value).apply(); _playerSpeed.value = value }

    // ── Filtro de correção de cor do player (Lote 1, v1.9.0) — por perfil ──

    private val _playerColorBrightness = MutableStateFlow(prefs.getFloat(sk("pref_player_color_brightness"), 0f))
    /** Brilho do vídeo (−1..1; 0 = sem mudança). */
    val playerColorBrightnessFlow: StateFlow<Float> = _playerColorBrightness.asStateFlow()
    var playerColorBrightness: Float
        get() = _playerColorBrightness.value
        set(value) { prefs.edit().putFloat(sk("pref_player_color_brightness"), value).apply(); _playerColorBrightness.value = value }

    private val _playerColorContrast = MutableStateFlow(prefs.getFloat(sk("pref_player_color_contrast"), 1f))
    /** Contraste do vídeo (0..2; 1 = sem mudança). */
    val playerColorContrastFlow: StateFlow<Float> = _playerColorContrast.asStateFlow()
    var playerColorContrast: Float
        get() = _playerColorContrast.value
        set(value) { prefs.edit().putFloat(sk("pref_player_color_contrast"), value).apply(); _playerColorContrast.value = value }

    private val _playerColorSaturation = MutableStateFlow(prefs.getFloat(sk("pref_player_color_saturation"), 1f))
    /** Saturação do vídeo (0..2; 1 = sem mudança). */
    val playerColorSaturationFlow: StateFlow<Float> = _playerColorSaturation.asStateFlow()
    var playerColorSaturation: Float
        get() = _playerColorSaturation.value
        set(value) { prefs.edit().putFloat(sk("pref_player_color_saturation"), value).apply(); _playerColorSaturation.value = value }

    private val _playerColorHue = MutableStateFlow(prefs.getFloat(sk("pref_player_color_hue"), 0f))
    /** Matiz do vídeo em graus (−180..180; 0 = sem mudança). */
    val playerColorHueFlow: StateFlow<Float> = _playerColorHue.asStateFlow()
    var playerColorHue: Float
        get() = _playerColorHue.value
        set(value) { prefs.edit().putFloat(sk("pref_player_color_hue"), value).apply(); _playerColorHue.value = value }

    private val _playerColorPreset = MutableStateFlow(prefs.getString(sk("pref_player_color_preset"), "padrao") ?: "padrao")
    /** Preset de cor do vídeo ("padrao", "vivo", "cinema", "pb" ou "custom"). */
    val playerColorPresetFlow: StateFlow<String> = _playerColorPreset.asStateFlow()
    var playerColorPreset: String
        get() = _playerColorPreset.value
        set(value) { prefs.edit().putString(sk("pref_player_color_preset"), value).apply(); _playerColorPreset.value = value }

    private val _playerColorDaltonism = MutableStateFlow(prefs.getString(sk("pref_player_color_daltonism"), "off") ?: "off")
    /** Correção p/ daltonismo no vídeo ("off", "deuteranomalia", "protanomalia", "tritanomalia"). */
    val playerColorDaltonismFlow: StateFlow<String> = _playerColorDaltonism.asStateFlow()
    var playerColorDaltonism: String
        get() = _playerColorDaltonism.value
        set(value) { prefs.edit().putString(sk("pref_player_color_daltonism"), value).apply(); _playerColorDaltonism.value = value }

    // ── Painel "Melhorar imagem" (Lote mpv 2, v1.37.0) — por perfil ────────
    // So vale com o Libmpv; no ExoPlayer o painel abre desabilitado. Ver
    // EnhanceCatalog.kt (presets, cadeias, custos) e MpvPlayer.applyEnhance.

    private val _enhancePreset = MutableStateFlow(prefs.getString(sk("pref_enhance_preset_v1"), "auto") ?: "auto")
    /** Preset do upscaler ("auto", "anime_a"... "light", "off"). */
    val enhancePresetFlow: StateFlow<String> = _enhancePreset.asStateFlow()
    var enhancePreset: String
        get() = _enhancePreset.value
        set(value) { prefs.edit().putString(sk("pref_enhance_preset_v1"), value).apply(); _enhancePreset.value = value }

    private val _enhanceQuality = MutableStateFlow(prefs.getString(sk("pref_enhance_quality_v1"), "fast") ?: "fast")
    /** Qualidade da cadeia ("fast" = redes S, "high" = redes M/L). */
    val enhanceQualityFlow: StateFlow<String> = _enhanceQuality.asStateFlow()
    var enhanceQuality: String
        get() = _enhanceQuality.value
        set(value) { prefs.edit().putString(sk("pref_enhance_quality_v1"), value).apply(); _enhanceQuality.value = value }

    private val _enhanceOutput = MutableStateFlow(prefs.getString(sk("pref_enhance_output_v1"), "fit") ?: "fit")
    /** Saida do upscaler ("fit", "2x" ou "4x"). */
    val enhanceOutputFlow: StateFlow<String> = _enhanceOutput.asStateFlow()
    var enhanceOutput: String
        get() = _enhanceOutput.value
        set(value) { prefs.edit().putString(sk("pref_enhance_output_v1"), value).apply(); _enhanceOutput.value = value }

    private val _enhanceChain = MutableStateFlow(prefs.getString(sk("pref_enhance_chain_v1"), "") ?: "")
    /** Cadeia propria do modo Avancado (JSON); "" = vale a cadeia do preset. */
    val enhanceChainFlow: StateFlow<String> = _enhanceChain.asStateFlow()
    var enhanceChain: String
        get() = _enhanceChain.value
        set(value) { prefs.edit().putString(sk("pref_enhance_chain_v1"), value).apply(); _enhanceChain.value = value }

    private val _enhanceDeband = MutableStateFlow(prefs.getBoolean(sk("pref_enhance_deband_v1"), false))
    /** Debanding ligado. */
    val enhanceDebandFlow: StateFlow<Boolean> = _enhanceDeband.asStateFlow()
    var enhanceDeband: Boolean
        get() = _enhanceDeband.value
        set(value) { prefs.edit().putBoolean(sk("pref_enhance_deband_v1"), value).apply(); _enhanceDeband.value = value }

    private val _enhanceDebandCfg = MutableStateFlow(prefs.getString(sk("pref_enhance_deband_cfg_v1"), "4,64,16,48") ?: "4,64,16,48")
    /** Debanding como CSV "iter,limiar,alcance,grao" (ver parseDebandCfg). */
    val enhanceDebandCfgFlow: StateFlow<String> = _enhanceDebandCfg.asStateFlow()
    var enhanceDebandCfg: String
        get() = _enhanceDebandCfg.value
        set(value) { prefs.edit().putString(sk("pref_enhance_deband_cfg_v1"), value).apply(); _enhanceDebandCfg.value = value }

    private val _enhanceSmoothMotion = MutableStateFlow(prefs.getBoolean(sk("pref_enhance_smooth_motion_v1"), false))
    /** Movimento suave (interpolacao do mpv; o video-sync ja e display-resample). */
    val enhanceSmoothMotionFlow: StateFlow<Boolean> = _enhanceSmoothMotion.asStateFlow()
    var enhanceSmoothMotion: Boolean
        get() = _enhanceSmoothMotion.value
        set(value) { prefs.edit().putBoolean(sk("pref_enhance_smooth_motion_v1"), value).apply(); _enhanceSmoothMotion.value = value }

    private val _enhanceToneMapping = MutableStateFlow(prefs.getString(sk("pref_enhance_tone_mapping_v1"), "auto") ?: "auto")
    /** Tone-mapping p/ HDR em tela comum ("auto" = o padrao do mpv). */
    val enhanceToneMappingFlow: StateFlow<String> = _enhanceToneMapping.asStateFlow()
    var enhanceToneMapping: String
        get() = _enhanceToneMapping.value
        set(value) { prefs.edit().putString(sk("pref_enhance_tone_mapping_v1"), value).apply(); _enhanceToneMapping.value = value }

    private val _enhanceHdrPeak = MutableStateFlow(prefs.getBoolean(sk("pref_enhance_hdr_peak_v1"), false))
    /** Calcular o pico do HDR (hdr-compute-peak). */
    val enhanceHdrPeakFlow: StateFlow<Boolean> = _enhanceHdrPeak.asStateFlow()
    var enhanceHdrPeak: Boolean
        get() = _enhanceHdrPeak.value
        set(value) { prefs.edit().putBoolean(sk("pref_enhance_hdr_peak_v1"), value).apply(); _enhanceHdrPeak.value = value }

    private val _enhanceDeinterlace = MutableStateFlow(prefs.getString(sk("pref_enhance_deinterlace_v1"), "auto") ?: "auto")
    /** Entrelacado ("auto", "yes" ou "no"). */
    val enhanceDeinterlaceFlow: StateFlow<String> = _enhanceDeinterlace.asStateFlow()
    var enhanceDeinterlace: String
        get() = _enhanceDeinterlace.value
        set(value) { prefs.edit().putString(sk("pref_enhance_deinterlace_v1"), value).apply(); _enhanceDeinterlace.value = value }

    private val _enhanceScale = MutableStateFlow(prefs.getString(sk("pref_enhance_scale_v1"), "ewa_lanczos") ?: "ewa_lanczos")
    /** Escalador de ampliacao (scale). */
    val enhanceScaleFlow: StateFlow<String> = _enhanceScale.asStateFlow()
    var enhanceScale: String
        get() = _enhanceScale.value
        set(value) { prefs.edit().putString(sk("pref_enhance_scale_v1"), value).apply(); _enhanceScale.value = value }

    private val _enhanceCscale = MutableStateFlow(prefs.getString(sk("pref_enhance_cscale_v1"), "spline36") ?: "spline36")
    /** Escalador de croma (cscale). */
    val enhanceCscaleFlow: StateFlow<String> = _enhanceCscale.asStateFlow()
    var enhanceCscale: String
        get() = _enhanceCscale.value
        set(value) { prefs.edit().putString(sk("pref_enhance_cscale_v1"), value).apply(); _enhanceCscale.value = value }

    private val _enhanceDscale = MutableStateFlow(prefs.getString(sk("pref_enhance_dscale_v1"), "mitchell") ?: "mitchell")
    /** Escalador de reducao (dscale). */
    val enhanceDscaleFlow: StateFlow<String> = _enhanceDscale.asStateFlow()
    var enhanceDscale: String
        get() = _enhanceDscale.value
        set(value) { prefs.edit().putString(sk("pref_enhance_dscale_v1"), value).apply(); _enhanceDscale.value = value }

    private val _enhanceAntiring = MutableStateFlow(prefs.getFloat(sk("pref_enhance_antiring_v1"), 0f))
    /** Antiring 0..1 (aplica o mesmo valor em scale/cscale/dscale). */
    val enhanceAntiringFlow: StateFlow<Float> = _enhanceAntiring.asStateFlow()
    var enhanceAntiring: Float
        get() = _enhanceAntiring.value
        set(value) { prefs.edit().putFloat(sk("pref_enhance_antiring_v1"), value).apply(); _enhanceAntiring.value = value }

    private val _enhanceGamma = MutableStateFlow(prefs.getFloat(sk("pref_enhance_gamma_v1"), 0f))
    /** Gama do mpv, -100..100 (0 = sem mudanca). */
    val enhanceGammaFlow: StateFlow<Float> = _enhanceGamma.asStateFlow()
    var enhanceGamma: Float
        get() = _enhanceGamma.value
        set(value) { prefs.edit().putFloat(sk("pref_enhance_gamma_v1"), value).apply(); _enhanceGamma.value = value }

    private val _enhanceVo = MutableStateFlow(prefs.getString(sk("pref_enhance_vo_v1"), "gpu") ?: "gpu")
    /** Renderizador do mpv ("gpu" ou "gpu-next"). */
    val enhanceVoFlow: StateFlow<String> = _enhanceVo.asStateFlow()
    var enhanceVo: String
        get() = _enhanceVo.value
        set(value) { prefs.edit().putString(sk("pref_enhance_vo_v1"), value).apply(); _enhanceVo.value = value }

    private val _enhanceWatchdogCap = MutableStateFlow(prefs.getString(sk("pref_enhance_watchdog_cap_v1"), "") ?: "")
    /** Teto do vigia: preset mais pesado que a placa aguentou ("" = nenhum). */
    val enhanceWatchdogCapFlow: StateFlow<String> = _enhanceWatchdogCap.asStateFlow()
    var enhanceWatchdogCap: String
        get() = _enhanceWatchdogCap.value
        set(value) { prefs.edit().putString(sk("pref_enhance_watchdog_cap_v1"), value).apply(); _enhanceWatchdogCap.value = value }

    private val _enhanceInterpPreset = MutableStateFlow(prefs.getString(sk("pref_enhance_interp_preset_v1"), "standard") ?: "standard")
    /** Estilo da interpolação de quadros do mpv (Lote mpv 3, v1.38.0): "off", "light", "standard", "smooth" ou "cinema" — mapeia p/ o tscale do mpv (ver EnhanceCatalog). Só vale com o Movimento suave ligado. */
    val enhanceInterpPresetFlow: StateFlow<String> = _enhanceInterpPreset.asStateFlow()
    var enhanceInterpPreset: String
        get() = _enhanceInterpPreset.value
        set(value) { prefs.edit().putString(sk("pref_enhance_interp_preset_v1"), value).apply(); _enhanceInterpPreset.value = value }

    private val _enhanceHwMode = MutableStateFlow(prefs.getString(sk("pref_enhance_hw_mode_v1"), "auto") ?: "auto")
    /** Detecção de hardware do upscaling (Lote mpv 3, v1.38.0): "auto" (mede na 1ª vez que o mpv é usado), "weak" ou "strong" — o override manual vale por cima da medição. */
    val enhanceHwModeFlow: StateFlow<String> = _enhanceHwMode.asStateFlow()
    var enhanceHwMode: String
        get() = _enhanceHwMode.value
        set(value) { prefs.edit().putString(sk("pref_enhance_hw_mode_v1"), value).apply(); _enhanceHwMode.value = value }

    private val _enhanceHwClass = MutableStateFlow(prefs.getString(sk("pref_enhance_hw_class_v1"), "") ?: "")
    /** Força medida do hardware (Lote mpv 3, v1.38.0): "" = ainda não medida, "weak" ou "strong" — medida pelo "Testar a minha placa" (ou pela medição automática na 1ª vez que o mpv é usado). */
    val enhanceHwClassFlow: StateFlow<String> = _enhanceHwClass.asStateFlow()
    var enhanceHwClass: String
        get() = _enhanceHwClass.value
        set(value) { prefs.edit().putString(sk("pref_enhance_hw_class_v1"), value).apply(); _enhanceHwClass.value = value }

    // ── Opções do mpv (Lote mpv 3, v1.38.0) — por perfil ───────────────────
    // display-fps, video-sync, hwdec, cache e tom da voz: valem no init do
    // mpv (ou na próxima reprodução) e são reaplicadas ao vivo quando mudam
    // em Configurações com o player na pilha. Padrões = o comportamento de
    // hoje (display-fps 0 = detectar, video-sync display-resample, hwdec
    // mediacodec zero-copy, cache 0 = padrão do mpv, correção de tom ligada).

    private val _mpvDisplayFps = MutableStateFlow(prefs.getFloat(sk("pref_mpv_display_fps_v1"), 0f))
    /** Taxa da tela p/ o video-sync do mpv, em Hz (0 = deixar o mpv detectar). */
    val mpvDisplayFpsFlow: StateFlow<Float> = _mpvDisplayFps.asStateFlow()
    var mpvDisplayFps: Float
        get() = _mpvDisplayFps.value
        set(value) { prefs.edit().putFloat(sk("pref_mpv_display_fps_v1"), value).apply(); _mpvDisplayFps.value = value }

    private val _mpvVideoSync = MutableStateFlow(prefs.getString(sk("pref_mpv_video_sync_v1"), "display-resample") ?: "display-resample")
    /** Sincronização de vídeo do mpv: "display-resample", "display-vdrop" ou "audio". */
    val mpvVideoSyncFlow: StateFlow<String> = _mpvVideoSync.asStateFlow()
    var mpvVideoSync: String
        get() = _mpvVideoSync.value
        set(value) { prefs.edit().putString(sk("pref_mpv_video_sync_v1"), value).apply(); _mpvVideoSync.value = value }

    private val _mpvHwdec = MutableStateFlow(prefs.getString(sk("pref_mpv_hwdec_v1"), "mediacodec") ?: "mediacodec")
    /** Decodificação por hardware do mpv: "mediacodec" (zero-copy), "mediacodec-copy" ou "no" (software). NUNCA mediacodec-copy como padrão em aparelho fraco — copia cada quadro p/ a CPU. */
    val mpvHwdecFlow: StateFlow<String> = _mpvHwdec.asStateFlow()
    var mpvHwdec: String
        get() = _mpvHwdec.value
        set(value) { prefs.edit().putString(sk("pref_mpv_hwdec_v1"), value).apply(); _mpvHwdec.value = value }

    private val _mpvCacheSecs = MutableStateFlow(prefs.getInt(sk("pref_mpv_cache_secs_v1"), 0))
    /** Cache do demuxer do mpv, em segundos (0 = padrão do mpv). */
    val mpvCacheSecsFlow: StateFlow<Int> = _mpvCacheSecs.asStateFlow()
    var mpvCacheSecs: Int
        get() = _mpvCacheSecs.value
        set(value) { prefs.edit().putInt(sk("pref_mpv_cache_secs_v1"), value).apply(); _mpvCacheSecs.value = value }

    private val _mpvPitchCorrection = MutableStateFlow(prefs.getBoolean(sk("pref_mpv_pitch_correction_v1"), true))
    /** Manter o tom da voz ao mudar a velocidade (mpv audio-pitch-correction; no ExoPlayer, o pitch acompanha o toggle). */
    val mpvPitchCorrectionFlow: StateFlow<Boolean> = _mpvPitchCorrection.asStateFlow()
    var mpvPitchCorrection: Boolean
        get() = _mpvPitchCorrection.value
        set(value) { prefs.edit().putBoolean(sk("pref_mpv_pitch_correction_v1"), value).apply(); _mpvPitchCorrection.value = value }

    private val _mpvSubPos = MutableStateFlow(prefs.getInt(sk("pref_mpv_sub_pos_v1"), 100))
    /** Posição vertical das legendas no mpv (sub-pos, 0..100; 100 = embaixo). */
    val mpvSubPosFlow: StateFlow<Int> = _mpvSubPos.asStateFlow()
    var mpvSubPos: Int
        get() = _mpvSubPos.value
        set(value) { prefs.edit().putInt(sk("pref_mpv_sub_pos_v1"), value).apply(); _mpvSubPos.value = value }

    // ── Pré-carregamento e extras do mpv (Lote mpv 4, v1.39.0) — por perfil ─
    // Pré-carregar o motor ao abrir o detalhe (o player reabre um motor já
    // quente em vez de construir a frio — o crash da 1ª abertura); scripts
    // Lua do mpv (pasta filesDir/mpv/scripts); servidor IPC do mpv (socket
    // filesDir/mpv/ipc.sock, desligado por padrão).
    private val _mpvPreload = MutableStateFlow(prefs.getBoolean(sk("pref_mpv_preload_v1"), true))
    /** Pré-carregar o motor Libmpv ao abrir o detalhe do título. */
    val mpvPreloadFlow: StateFlow<Boolean> = _mpvPreload.asStateFlow()
    var mpvPreload: Boolean
        get() = _mpvPreload.value
        set(value) { prefs.edit().putBoolean(sk("pref_mpv_preload_v1"), value).apply(); _mpvPreload.value = value }

    private val _mpvScripts = MutableStateFlow(prefs.getBoolean(sk("pref_mpv_scripts_v1"), true))
    /** Carregar scripts Lua do mpv (pasta filesDir/mpv/scripts). */
    val mpvScriptsFlow: StateFlow<Boolean> = _mpvScripts.asStateFlow()
    var mpvScripts: Boolean
        get() = _mpvScripts.value
        set(value) { prefs.edit().putBoolean(sk("pref_mpv_scripts_v1"), value).apply(); _mpvScripts.value = value }

    private val _mpvIpc = MutableStateFlow(prefs.getBoolean(sk("pref_mpv_ipc_v1"), false))
    /** Servidor IPC do mpv (socket no armazenamento interno; desligado por padrão). */
    val mpvIpcFlow: StateFlow<Boolean> = _mpvIpc.asStateFlow()
    var mpvIpc: Boolean
        get() = _mpvIpc.value
        set(value) { prefs.edit().putBoolean(sk("pref_mpv_ipc_v1"), value).apply(); _mpvIpc.value = value }

    // ── Motor do player (Lote 4, v1.12.0) — por perfil ─────────────────────
    // Player padrão: "exoplayer" (interno), "libmpv" (interno, Lote mpv 1 —
    // v1.36.0) ou "external" (abre o link resolvido num player instalado,
    // via ACTION_VIEW + seletor do sistema).

    private val _playerEngine = MutableStateFlow(prefs.getString(sk("pref_player_engine"), "exoplayer") ?: "exoplayer")
    /** Player padrão do perfil ("exoplayer", "libmpv" ou "external"). */
    val playerEngineFlow: StateFlow<String> = _playerEngine.asStateFlow()
    var playerEngine: String
        get() = _playerEngine.value
        set(value) { prefs.edit().putString(sk("pref_player_engine"), value).apply(); _playerEngine.value = value }

    // CinemaOS 11 (lote v1.54.0, correção do review) — prova do Fix A,
    // GLOBAL (é do APARELHO, não do perfil): o `mpv.create()` do Libmpv
    // sobreviveu pelo menos uma vez aqui. O crash nativo do relato (6× no
    // mesmo passo, v1.53.0/99) acontece DENTRO do create, então sobreviver
    // a ele é a prova — o [com.aotv.app.ui.movies.MpvPlayer] seta a flag
    // logo após o passo "init: mpv.create() ok" do MpvStepLog. Enquanto
    // falsa, o modo Automático ([PlayerEngineMode.AUTO]) NUNCA roteia
    // anime p/ o Libmpv (cai no ExoPlayer) — o mpv fica "desabilitado na
    // prática" p/ o Auto, como a spec do item 11 exige até o Fix A passar
    // no aparelho.
    private val _mpvCreateProven = MutableStateFlow(prefs.getBoolean("pref_mpv_create_proven_v1", false))
    /** O `mpv.create()` já sobreviveu neste aparelho (prova do Fix A). */
    val mpvCreateProvenFlow: StateFlow<Boolean> = _mpvCreateProven.asStateFlow()
    var mpvCreateProven: Boolean
        // Correção do review do lote 8: o getter lê do DISCO a cada acesso —
        // a flag é escrita por OUTRA instância (o PlatformPrefs descartável
        // do MpvPlayer), e o fluxo do singleton nasce uma vez só na
        // construção; ler do fluxo deixava o call site preso em `false` até
        // o processo morrer (o destrave só valeria depois de reiniciar o
        // app). Mesmo padrão das prefs "lidas do disco a cada acesso, sem
        // fluxo" que o arquivo já usa (subtitleOn etc.). O fluxo continua
        // sendo atualizado no set, p/ quem observar.
        get() = prefs.getBoolean("pref_mpv_create_proven_v1", false)
        set(value) { prefs.edit().putBoolean("pref_mpv_create_proven_v1", value).apply(); _mpvCreateProven.value = value }

    // ── CinemaOS 9 (lote v1.54.0): cache de VOD em disco — GLOBAL (é do
    // APARELHO, não do perfil). "off" (padrão) | "auto" (25% do espaço
    // livre, teto 2 GB) | "manual" (o valor de pref_vod_cache_manual_bytes).
    // Tamanho entre 100 MB e 64 GB, sempre respeitando a reserva de 1 GB
    // livre ([com.aotv.app.ui.movies.VodCacheSizing]). O cache só vale no
    // ExoPlayer (VOD; não vale p/ TV ao vivo, torrent nem Libmpv) e o
    // tamanho muda só na próxima abertura do app (o evictor LRU nasce com
    // o tamanho da 1ª criação no processo).
    private val _vodCacheMode = MutableStateFlow(prefs.getString("pref_vod_cache_mode", "off") ?: "off")
    /** Modo do cache de VOD ("off" | "auto" | "manual"). */
    val vodCacheModeFlow: StateFlow<String> = _vodCacheMode.asStateFlow()
    var vodCacheMode: String
        get() = _vodCacheMode.value
        set(value) { prefs.edit().putString("pref_vod_cache_mode", value).apply(); _vodCacheMode.value = value }

    private val _vodCacheManualBytes = MutableStateFlow(prefs.getLong("pref_vod_cache_manual_bytes", 2L * 1024 * 1024 * 1024))
    /** Tamanho escolhido no modo manual (bytes; clamps em VodCacheSizing). */
    val vodCacheManualBytesFlow: StateFlow<Long> = _vodCacheManualBytes.asStateFlow()
    var vodCacheManualBytes: Long
        get() = _vodCacheManualBytes.value
        set(value) { prefs.edit().putLong("pref_vod_cache_manual_bytes", value).apply(); _vodCacheManualBytes.value = value }

    // ── CinemaOS 14 (lote v1.54.0): modelo do nome da fonte debrid — GLOBAL
    // (é do APARELHO, não do perfil). Modelo com {placeholders} que a folha
    // de fontes usa para montar o nome exibido das fontes de torrent (que o
    // debrid resolve). Vazio (padrão) = o nome de sempre, sem reescrever
    // nada. Lido do DISCO a cada acesso (mesmo padrão de mpvCreateProven):
    // é editado na tela de Debrid e consumido nos ViewModels — sem fluxo
    // preso a uma instância só.
    var debridNameTemplate: String
        get() = prefs.getString("pref_debrid_name_template", "").orEmpty()
        set(value) { prefs.edit().putString("pref_debrid_name_template", value).apply() }

    // Decoder de vídeo: "hw" (só hardware) ou "hw_fallback" (tenta outro
    // decoder de plataforma se o de hardware falhar ao iniciar). NÃO há
    // modo SW: exigiria a extensão FFmpeg do Media3, não incluída
    // (ver DecoderMode em PlayerEngine.kt).

    // Fix B4 (JOTV 1.0.30, lote v1.53.0): o default agora é "hw_fallback" —
    // relato real: ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED (avc1.640028) com
    // o decoder de hardware recusando no configure() e NENHUM outro decoder
    // tentado. Com fallback, o ExoPlayer tenta outro decoder de plataforma
    // antes de morrer. Valor JÁ SALVO do usuário é respeitado (o default só
    // vale p/ quem nunca mexeu na pref).
    private val _playerDecoder = MutableStateFlow(prefs.getString(sk("pref_player_decoder"), "hw_fallback") ?: "hw_fallback")
    /** Decoder de vídeo do perfil ("hw" ou "hw_fallback"). Vale a partir da próxima reprodução. */
    val playerDecoderFlow: StateFlow<String> = _playerDecoder.asStateFlow()
    var playerDecoder: String
        get() = _playerDecoder.value
        set(value) { prefs.edit().putString(sk("pref_player_decoder"), value).apply(); _playerDecoder.value = value }

    // ── Buffer do player (Lote 5 item 1, v1.14.0) — por perfil ─────────────
    // Perfil de buffer do ExoPlayer ("low", "normal" ou "high", ver
    // [BufferProfile] em PlayerEngine.kt). "normal" é o padrão do ExoPlayer,
    // então quem não mexer continua exatamente como antes. Só vale na
    // criação do player: mudar em Configurações vale a partir da próxima
    // reprodução. Valor desconhecido volta p/ "normal".

    private val _playerBuffer = MutableStateFlow(prefs.getString(sk("pref_player_buffer"), "normal") ?: "normal")
    /** Perfil de buffer do ExoPlayer do perfil ("low", "normal" ou "high"). */
    val playerBufferFlow: StateFlow<String> = _playerBuffer.asStateFlow()
    var playerBuffer: String
        get() = _playerBuffer.value
        set(value) {
            val clean = if (value in listOf("low", "normal", "high")) value else "normal"
            prefs.edit().putString(sk("pref_player_buffer"), clean).apply(); _playerBuffer.value = clean
        }

    // ── Player parte 3 (Lote 9, v1.19.0) — por perfil ───────────────────
    // AutoSync: mede o atraso da legenda externa contra a embutida (ver
    // PlayerAutoSync.kt) — nunca inventa atraso. Pular abertura automático:
    // pula intro/encerramento sozinho ao entrar no segmento (ver
    // PlayerSession.maybeAutoSkip). "A seguir": o cartão no fim do episódio.
    // Equalizador: liga, preset do aparelho ("flat" = tudo em 0 dB) e bandas
    // em dB inteiros separadas por vírgula ("0,3,-2,0,0").

    private val _playerAutoSync = MutableStateFlow(prefs.getBoolean(sk("pref_player_autosync"), false))
    /** Sincronização automática da legenda ligada (botão no painel de Legendas mede o atraso). */
    val playerAutoSyncFlow: StateFlow<Boolean> = _playerAutoSync.asStateFlow()
    var playerAutoSync: Boolean
        get() = _playerAutoSync.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_autosync"), value).apply(); _playerAutoSync.value = value }

    private val _playerAutoSkip = MutableStateFlow(prefs.getBoolean(sk("pref_player_auto_skip"), false))
    /** Pular abertura/encerramento automaticamente ao entrar no segmento. */
    val playerAutoSkipFlow: StateFlow<Boolean> = _playerAutoSkip.asStateFlow()
    var playerAutoSkip: Boolean
        get() = _playerAutoSkip.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_auto_skip"), value).apply(); _playerAutoSkip.value = value }

    // CinemaOS item 26 (lote 10): QUAIS segmentos o pulo automático pode
    // pular ("intro,outro" = os dois, como antes; "" = nenhum). Branco na
    // PREF é "nenhum" — o default de quem nunca mexeu é "intro,outro".
    private val _playerAutoSkipTypes = MutableStateFlow(
        prefs.getString(sk("pref_player_auto_skip_types"), "intro,outro") ?: "intro,outro",
    )
    /** CSV dos segmentos que o pulo automático pode pular (ver [com.aotv.app.ui.movies.AutoSkipTypes]). */
    val playerAutoSkipTypesFlow: StateFlow<String> = _playerAutoSkipTypes.asStateFlow()
    var playerAutoSkipTypes: String
        get() = _playerAutoSkipTypes.value
        set(value) { prefs.edit().putString(sk("pref_player_auto_skip_types"), value).apply(); _playerAutoSkipTypes.value = value }

    private val _playerUpNext = MutableStateFlow(prefs.getBoolean(sk("pref_player_up_next"), true))
    /** Cartão "A seguir" no fim do episódio (o avanço automático continua sendo `pref_player_auto_next`). */
    val playerUpNextFlow: StateFlow<Boolean> = _playerUpNext.asStateFlow()
    var playerUpNext: Boolean
        get() = _playerUpNext.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_up_next"), value).apply(); _playerUpNext.value = value }

    private val _playerEqualizer = MutableStateFlow(prefs.getBoolean(sk("pref_player_equalizer"), false))
    /** Equalizador ligado (só vale com o player aberto; ao fechar, desliga junto). */
    val playerEqualizerFlow: StateFlow<Boolean> = _playerEqualizer.asStateFlow()
    var playerEqualizer: Boolean
        get() = _playerEqualizer.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_equalizer"), value).apply(); _playerEqualizer.value = value }

    private val _playerEqPreset = MutableStateFlow(prefs.getString(sk("pref_player_eq_preset"), "flat") ?: "flat")
    /** Preset do equalizador (nome do preset do aparelho; "flat" = tudo em 0 dB). */
    val playerEqPresetFlow: StateFlow<String> = _playerEqPreset.asStateFlow()
    var playerEqPreset: String
        get() = _playerEqPreset.value
        set(value) { prefs.edit().putString(sk("pref_player_eq_preset"), value).apply(); _playerEqPreset.value = value }

    private val _playerEqBands = MutableStateFlow(prefs.getString(sk("pref_player_eq_bands"), "") ?: "")
    /** Bandas do equalizador em dB inteiros, separadas por vírgula ("0,3,-2,0,0"). "" = tudo em 0 dB. */
    val playerEqBandsFlow: StateFlow<String> = _playerEqBands.asStateFlow()
    var playerEqBands: String
        get() = _playerEqBands.value
        set(value) { prefs.edit().putString(sk("pref_player_eq_bands"), value).apply(); _playerEqBands.value = value }

    // ── Lote 12 — Frente 2 (Player e fontes, v1.22.0) ───────────────────────
    // Modo de tela padrão do player (0 = Automático, 1 = Ajustar, 2 =
    // Preencher, 3 = Zoom, 4 = Esticar). O chip "Tela" do player salva aqui
    // a cada troca; o player abre no modo guardado (antes zerava sempre).

    private val _playerScreenMode = MutableStateFlow(prefs.getInt(sk("pref_player_screen_mode"), 0).coerceIn(0, 4))
    /** Modo de tela padrão do player (0 = Automático). Vale a partir da próxima reprodução. */
    val playerScreenModeFlow: StateFlow<Int> = _playerScreenMode.asStateFlow()
    var playerScreenMode: Int
        get() = _playerScreenMode.value
        set(value) { val clean = value.coerceIn(0, 4); prefs.edit().putInt(sk("pref_player_screen_mode"), clean).apply(); _playerScreenMode.value = clean }

    private val _playerSourcesRanked = MutableStateFlow(prefs.getBoolean(sk("pref_player_sources_ranked"), false))
    /** Folha de fontes em ranking (melhor → pior) em vez de agrupada por addon. */
    val playerSourcesRankedFlow: StateFlow<Boolean> = _playerSourcesRanked.asStateFlow()
    var playerSourcesRanked: Boolean
        get() = _playerSourcesRanked.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_sources_ranked"), value).apply(); _playerSourcesRanked.value = value }

    private val _recordingsSeen = MutableStateFlow(readStringList("recordings_seen_v1").toSet())
    /** Ids das gravações marcadas como vistas (por perfil). */
    val recordingsSeenFlow: StateFlow<Set<String>> = _recordingsSeen.asStateFlow()
    var recordingsSeen: Set<String>
        get() = _recordingsSeen.value
        set(value) { writeStringList("recordings_seen_v1", value.sorted()); _recordingsSeen.value = value }

    /** Marca (ou desmarca) uma gravação como vista. */
    fun setRecordingSeen(id: String, seen: Boolean) {
        recordingsSeen = if (seen) recordingsSeen + id else recordingsSeen - id
    }

    /** Esta gravação já foi marcada como vista. */
    fun isRecordingSeen(id: String): Boolean = id in recordingsSeen

    private val _playerVolBoost = MutableStateFlow(prefs.getBoolean(sk("pref_player_vol_boost"), false))
    /** Volume Boost: deixa o volume passar de 100% (via LoudnessEnhancer). */
    val playerVolBoostFlow: StateFlow<Boolean> = _playerVolBoost.asStateFlow()
    var playerVolBoost: Boolean
        get() = _playerVolBoost.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_vol_boost"), value).apply(); _playerVolBoost.value = value }

    private val _playerVolBoostLevel = MutableStateFlow(prefs.getFloat(sk("pref_player_vol_boost_level"), 1.5f))
    /** Nível do Volume Boost como multiplicador (1,0 = 100% até 2,0 = 200%). */
    val playerVolBoostLevelFlow: StateFlow<Float> = _playerVolBoostLevel.asStateFlow()
    var playerVolBoostLevel: Float
        get() = _playerVolBoostLevel.value
        set(value) { prefs.edit().putFloat(sk("pref_player_vol_boost_level"), value).apply(); _playerVolBoostLevel.value = value }

    private val _playerMini = MutableStateFlow(prefs.getBoolean(sk("pref_player_mini"), true))
    /** Mini player: permite minimizar o player para uma janela flutuante e navegar no app. */
    val playerMiniFlow: StateFlow<Boolean> = _playerMini.asStateFlow()
    var playerMini: Boolean
        get() = _playerMini.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_mini"), value).apply(); _playerMini.value = value }

    private val _playerAutoNext = MutableStateFlow(prefs.getBoolean(sk("pref_player_auto_next"), true))
    /** "A seguir" automático: ao fim do episódio, avança sozinho para o próximo. */
    val playerAutoNextFlow: StateFlow<Boolean> = _playerAutoNext.asStateFlow()
    var playerAutoNext: Boolean
        get() = _playerAutoNext.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_auto_next"), value).apply(); _playerAutoNext.value = value }

    private val _playerAutoNextDelay = MutableStateFlow(prefs.getInt(sk("pref_player_auto_next_delay"), 10))
    /** Contagem regressiva do "A seguir" automático, em segundos. */
    val playerAutoNextDelayFlow: StateFlow<Int> = _playerAutoNextDelay.asStateFlow()
    var playerAutoNextDelay: Int
        get() = _playerAutoNextDelay.value
        set(value) { prefs.edit().putInt(sk("pref_player_auto_next_delay"), value).apply(); _playerAutoNextDelay.value = value }

    private val _playerAutoSwitch = MutableStateFlow(prefs.getBoolean(sk("pref_player_auto_switch"), true))
    /** Troca automática de fonte (v1.8.1): com o toggle ligado, o watchdog troca de fonte quando a atual não inicia/trava; desligado, o player espera sem trocar. */
    val playerAutoSwitchFlow: StateFlow<Boolean> = _playerAutoSwitch.asStateFlow()
    var playerAutoSwitch: Boolean
        get() = _playerAutoSwitch.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_auto_switch"), value).apply(); _playerAutoSwitch.value = value }

    private val _playerAutoSwitchAtStart = MutableStateFlow(prefs.getBoolean(sk("pref_player_auto_switch_start_v1"), true))
    /** Procurar outra fonte no começo (Lote mpv 3, v1.38.0): com o toggle ligado, valem a troca automática ao abrir e o upgrade 1x de qualidade; desligado, o player fica na fonte que começou. Em fonte P2P/torrent as duas trocas NUNCA rodam sozinhas, mesmo com o toggle ligado. */
    val playerAutoSwitchAtStartFlow: StateFlow<Boolean> = _playerAutoSwitchAtStart.asStateFlow()
    var playerAutoSwitchAtStart: Boolean
        get() = _playerAutoSwitchAtStart.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_auto_switch_start_v1"), value).apply(); _playerAutoSwitchAtStart.value = value }

    private val _durationGuard = MutableStateFlow(prefs.getBoolean(sk("pref_duration_guard"), true))
    /** Guarda de duração (Lote 11, v1.21.0): antes de tocar um filme, avisa quando a duração do arquivo destoa >10% da do título no TMDB. Ligada por padrão. */
    val durationGuardFlow: StateFlow<Boolean> = _durationGuard.asStateFlow()
    var durationGuard: Boolean
        get() = _durationGuard.value
        set(value) { prefs.edit().putBoolean(sk("pref_duration_guard"), value).apply(); _durationGuard.value = value }

    private val _sourcesOnlyPlayer = MutableStateFlow(prefs.getBoolean(sk("pref_sources_only_player"), false))
    /** "Fontes só no player" (Frente 4, item 4.6, v1.52.0): com o toggle ligado, o detalhe esconde o cartão "Ver fontes" e o Assistir escolhe a fonte sozinho (a troca de fonte fica na folha DENTRO do player). Desligado por padrão. */
    val sourcesOnlyPlayerFlow: StateFlow<Boolean> = _sourcesOnlyPlayer.asStateFlow()
    var sourcesOnlyPlayer: Boolean
        get() = _sourcesOnlyPlayer.value
        set(value) { prefs.edit().putBoolean(sk("pref_sources_only_player"), value).apply(); _sourcesOnlyPlayer.value = value }

    private val _playerSourceTimeout = MutableStateFlow(prefs.getInt(sk("pref_player_source_timeout"), 12))
    /** Tempo que o watchdog espera antes de trocar de fonte, em segundos (8/12/20/30/45/60). */
    val playerSourceTimeoutFlow: StateFlow<Int> = _playerSourceTimeout.asStateFlow()
    var playerSourceTimeout: Int
        get() = _playerSourceTimeout.value
        set(value) { prefs.edit().putInt(sk("pref_player_source_timeout"), value).apply(); _playerSourceTimeout.value = value }

    private val _playerAutoUpgrade = MutableStateFlow(prefs.getBoolean(sk("pref_player_auto_upgrade"), true))
    /** Subir a qualidade sozinho (Lote 19 item 7e, v1.29.0): com o toggle ligado, o upgrade 1x do player vale — se acha uma fonte melhor logo no começo, troca uma vez sem perder o ponto; desligado, fica na qualidade que começou. */
    val playerAutoUpgradeFlow: StateFlow<Boolean> = _playerAutoUpgrade.asStateFlow()
    var playerAutoUpgrade: Boolean
        get() = _playerAutoUpgrade.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_auto_upgrade"), value).apply(); _playerAutoUpgrade.value = value }

    private val _playerDebridReadyOnly = MutableStateFlow(prefs.getBoolean(sk("pref_player_debrid_ready_only"), true))
    /** Debrid só com arquivo pronto (Lote 19 item 7f, v1.29.0): com o toggle ligado, a troca AUTOMÁTICA nunca abre torrent que o debrid ativo ainda não tem pronto, p/ a conta não começar downloads sozinha. Sem conta de debrid ativa, não muda nada (o magnet vai p/ P2P). */
    val playerDebridReadyOnlyFlow: StateFlow<Boolean> = _playerDebridReadyOnly.asStateFlow()
    var playerDebridReadyOnly: Boolean
        get() = _playerDebridReadyOnly.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_debrid_ready_only"), value).apply(); _playerDebridReadyOnly.value = value }

    private val _playerAnimeSkipClientId = MutableStateFlow(prefs.getString(sk("pref_player_animeskip_client_id"), "") ?: "")
    /** Client ID do Anime-Skip (v1.8.1), digitado pelo usuário em Configurações. "" = Anime-Skip desligado. NUNCA embutir um ID no código. */
    val playerAnimeSkipClientIdFlow: StateFlow<String> = _playerAnimeSkipClientId.asStateFlow()
    var playerAnimeSkipClientId: String
        get() = _playerAnimeSkipClientId.value
        set(value) { prefs.edit().putString(sk("pref_player_animeskip_client_id"), value).apply(); _playerAnimeSkipClientId.value = value }

    private val _subDlApiKey = MutableStateFlow(prefs.getString(sk("subdl_api_key"), "") ?: "")
    /** Chave grátis do SubDL (Lote 16 item 3), digitada pelo usuário em Configurações. "" = SubDL desligado. NUNCA embutir uma chave no código. */
    val subDlApiKeyFlow: StateFlow<String> = _subDlApiKey.asStateFlow()
    var subDlApiKey: String
        get() = _subDlApiKey.value
        set(value) { prefs.edit().putString(sk("subdl_api_key"), value).apply(); _subDlApiKey.value = value }

    // ── Idiomas preferidos de áudio/legenda do player (Lote 4 item 7, v1.12.0) ──
    // Áudio: código do OpenSubtitles (ver [SubLangs], mesma lista da legenda) — o
    // player usa a família ISO 639-1 dele ("pob" → "pt") no ExoPlayer. A legenda
    // já tinha a pref (`pref_sub_lang`, `subLang`); o áudio era "pt" FIXO na
    // criação do ExoPlayer. Padrão "pob" = mesmo comportamento de antes.

    private val _playerAudioLang = MutableStateFlow(
        prefs.getString(sk("pref_player_audio_lang"), null)?.takeIf { SubLangs.of(it) != null } ?: SubLangs.DEFAULT,
    )
    /** Idioma preferido da faixa de áudio (código SubLangs, ex. "pob", "eng"). */
    val playerAudioLangFlow: StateFlow<String> = _playerAudioLang.asStateFlow()
    var playerAudioLang: String
        get() = _playerAudioLang.value
        set(value) {
            val clean = value.takeIf { SubLangs.of(it) != null } ?: SubLangs.DEFAULT
            prefs.edit().putString(sk("pref_player_audio_lang"), clean).apply(); _playerAudioLang.value = clean
        }

    // ── Reutilizar a última fonte do título (Lote 4 item 6, v1.12.0) ──────────
    // Ligado, o player abre o título na última fonte escolhida À MÃO nele
    // (addon + qualidade, ver [LastSourcePick]) quando ela ainda existe na
    // lista; sem ela, cai no comportamento atual sem erro. Desligado, nem
    // grava nem lê a escolha. Padrão ligado.

    private val _playerReuseLastSource = MutableStateFlow(prefs.getBoolean(sk("pref_player_reuse_last_source"), true))
    /** Reutilizar a última fonte escolhida à mão em cada título. */
    val playerReuseLastSourceFlow: StateFlow<Boolean> = _playerReuseLastSource.asStateFlow()
    var playerReuseLastSource: Boolean
        get() = _playerReuseLastSource.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_reuse_last_source"), value).apply(); _playerReuseLastSource.value = value }

    // ── Modo privado (Lote 2, v1.10.0) — por perfil ─────────────────────────
    // Ligado, assistir não grava nada: nem progresso (poll do player, saída
    // e ON_STOP), nem Continuar assistindo, nem episódio visto, nem scrobble
    // pro Trakt. O bloqueio mora nos ViewModels que gravam (PlayerProgress e
    // MovieDetail) e lê esta pref — desligar volta ao normal e o que foi
    // assistido no privado NÃO aparece depois, porque nunca foi gravado.
    // NÃO apaga o progresso anterior: só impede o novo.

    private val _privateMode = MutableStateFlow(prefs.getBoolean(sk("pref_private_mode"), false))
    /** Modo privado ligado no perfil ativo. */
    val privateModeFlow: StateFlow<Boolean> = _privateMode.asStateFlow()
    var privateMode: Boolean
        get() = _privateMode.value
        set(value) { prefs.edit().putBoolean(sk("pref_private_mode"), value).apply(); _privateMode.value = value }

    // ── Modo aleatório (Lote 2, v1.10.0) — por perfil ───────────────────────
    // O que entra no sorteio (ver RandomEpisode.kt p/ a decisão do conjunto):
    // séries do Continuar assistindo e/ou da Minha Lista. "Só não vistos" tenta
    // evitar episódios já marcados como vistos; sem episódio não visto no
    // sorteio, o modo mostra o estado vazio em vez de tocar um repetido.

    private val _randomIncludeContinue = MutableStateFlow(prefs.getBoolean(sk("pref_random_include_continue"), true))
    /** Séries do Continuar assistindo entram no sorteio do Modo aleatório. */
    val randomIncludeContinueFlow: StateFlow<Boolean> = _randomIncludeContinue.asStateFlow()
    var randomIncludeContinue: Boolean
        get() = _randomIncludeContinue.value
        set(value) { prefs.edit().putBoolean(sk("pref_random_include_continue"), value).apply(); _randomIncludeContinue.value = value }

    private val _randomIncludeWatchlist = MutableStateFlow(prefs.getBoolean(sk("pref_random_include_watchlist"), true))
    /** Séries da Minha Lista entram no sorteio do Modo aleatório. */
    val randomIncludeWatchlistFlow: StateFlow<Boolean> = _randomIncludeWatchlist.asStateFlow()
    var randomIncludeWatchlist: Boolean
        get() = _randomIncludeWatchlist.value
        set(value) { prefs.edit().putBoolean(sk("pref_random_include_watchlist"), value).apply(); _randomIncludeWatchlist.value = value }

    private val _randomUnwatchedOnly = MutableStateFlow(prefs.getBoolean(sk("pref_random_unwatched_only"), false))
    /** Sortear só episódios ainda não vistos. Desligado, um episódio já visto pode sair (o sorteio tenta evitá-lo primeiro). */
    val randomUnwatchedOnlyFlow: StateFlow<Boolean> = _randomUnwatchedOnly.asStateFlow()
    var randomUnwatchedOnly: Boolean
        get() = _randomUnwatchedOnly.value
        set(value) { prefs.edit().putBoolean(sk("pref_random_unwatched_only"), value).apply(); _randomUnwatchedOnly.value = value }

    // ── PIN do perfil (Lote 3, v1.11.0) ─────────────────────────────────────
    // Um PIN por perfil, guardado como hash no próprio Profile (pinHash).
    // Mesmo padrão do PIN dos pais (SHA-256 com sal fixo do app, gate de uso
    // doméstico, não cofre). O sal NÃO inclui o id do perfil de propósito:
    // o PIN pode ser definido no editor ANTES de o perfil existir (id novo
    // só nasce no addProfile) e precisa continuar válido depois de criado.
    // "" = perfil sem PIN (troca livre).
    fun hashProfilePin(pin: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("aotv-profile-pin:$pin").toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun checkProfilePin(p: Profile, pin: String): Boolean =
        p.pinHash.isNotBlank() && p.pinHash == hashProfilePin(pin)

    // ── PIN dos pais ─────────────────────────────────────────────────────────
    // Vale pro aparelho inteiro (não é por perfil): trava sair do infantil e abrir
    // Addons/TMDB/Aparelho nas Configurações enquanto o perfil infantil está ativo.
    // Hash simples (SHA-256 com um sal fixo do app), suficiente pra um gate de uso doméstico,
    // não é cofre contra ataque sério. "" = nenhum PIN definido ainda (gate desligado).
    var parentalPinHash: String
        get() = secGetGlobal("parental_pin_hash")
        set(value) { secPutGlobal("parental_pin_hash", value) }

    val hasParentalPin: Boolean get() = parentalPinHash.isNotBlank()

    fun hashPin(pin: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("aotv-parental-pin:$pin").toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun setParentalPin(pin: String) { parentalPinHash = hashPin(pin) }
    fun clearParentalPin() { parentalPinHash = "" }
    fun checkParentalPin(pin: String): Boolean = hasParentalPin && parentalPinHash == hashPin(pin)

    var customTmdbApiKey: String
        get() = secGetGlobal("tmdb_api_key").trim().takeUnless { it == DEFAULT_TMDB_KEY }.orEmpty()
        set(value) {
            val key = value.trim()
            prefs.edit().apply {
                if (key.isBlank() || key == DEFAULT_TMDB_KEY) remove("tmdb_api_key")
                else putString("tmdb_api_key", SecureStore.encryptIfPlain(key))
            }.apply()
        }

    var tmdbApiKey: String
        get() = customTmdbApiKey.ifBlank { DEFAULT_TMDB_KEY }
        set(value) { customTmdbApiKey = value }

    /**
     * Addons Stremio (uma URL de manifest por linha).
     * Ausente (nunca configurado) → padrões. Campo vazio ("") → usuário OPTOU POR NENHUM.
     * Mantido por compatibilidade; a fonte de verdade agora é [addonEntries] (com ordem e ativo).
     */
    var stremioAddons: String
        get() = addonEntries.joinToString("\n") { it.url }
        set(value) {
            val urls = value.split("\n", ",").map { it.trim() }.filter { it.startsWith("http") }
            // Preserva o estado "ativo" dos que já existiam.
            val prev = addonEntries.associateBy { it.url }
            addonEntries = urls.map { AddonEntry(it, prev[it]?.enabled ?: true) }
        }

    /** URLs dos addons ATIVOS, na ordem de prioridade definida pelo usuário. */
    fun stremioAddonList(): List<String> = addonEntries.filter { it.enabled }.map { it.url }

    /** Últimas buscas do usuário, mais recente primeiro. Alimenta a tela de busca vazia. */
    var recentSearches: List<String>
        get() = prefs.getString(sk(KEY_RECENT_SEARCHES), "").orEmpty()
            .split("\n").map { it.trim() }.filter { it.isNotBlank() }
        set(value) {
            val clean = value.map { it.trim() }.filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }.take(MAX_RECENT_SEARCHES)
            prefs.edit().putString(sk(KEY_RECENT_SEARCHES), clean.joinToString("\n")).apply()
        }

    /** Empurra uma consulta para o topo do histórico (sem duplicar). */
    fun pushRecentSearch(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        recentSearches = listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }
    }

    // ── Abertura das séries ───────────────────────────────────────────────────
    // Não existe API pública de timestamp de intro fora do AniSkip (só anime). Então o app
    // aprende sozinho: quando o usuário arrasta a barra pra frente no começo do episódio,
    // esse pulo vira o marcador da série e nos próximos episódios vira o botão "Pular abertura".

    /** Abertura aprendida da série (inicioMs, fimMs). null enquanto o usuário nunca pulou. */
    fun introMarker(tmdbId: Int): Pair<Long, Long>? {
        if (tmdbId <= 0) return null
        val raw = prefs.getString(KEY_INTRO_MARKS, null) ?: return null
        val arr = runCatching { org.json.JSONObject(raw).optJSONArray(tmdbId.toString()) }.getOrNull() ?: return null
        if (arr.length() < 2) return null
        val start = arr.optLong(0, -1L)
        val end = arr.optLong(1, -1L)
        return if (start >= 0 && end > start) start to end else null
    }

    /** Grava a abertura da série (sobrescreve a anterior, o último pulo é o mais confiável). */
    fun saveIntroMarker(tmdbId: Int, startMs: Long, endMs: Long) {
        if (tmdbId <= 0 || endMs <= startMs) return
        val root = runCatching { org.json.JSONObject(prefs.getString(KEY_INTRO_MARKS, null) ?: "{}") }
            .getOrDefault(org.json.JSONObject())
        root.put(tmdbId.toString(), org.json.JSONArray().put(startMs).put(endMs))
        prefs.edit().putString(KEY_INTRO_MARKS, root.toString()).apply()
    }

    // ── Legenda e som de outra fonte (player) ─────────────────────────────────

    /** Tamanho da legenda (0,8 pequena, 1 média, 1,25 grande, 1,5 muito grande). */
    var subSize: Float
        get() = prefs.getFloat(sk("sub_size"), 1f)
        set(value) { prefs.edit().putFloat(sk("sub_size"), value).apply() }

    /** Fundo escuro atrás da legenda. */
    var subBg: Boolean
        get() = prefs.getBoolean(sk("sub_bg"), true)
        set(value) { prefs.edit().putBoolean(sk("sub_bg"), value).apply() }

    // ── Personalização de legenda (Lote 1, v1.9.0) — por perfil, com Flow p/ o player ──

    private val _subColor = MutableStateFlow(prefs.getInt(sk("sub_color"), -1))
    /** Cor do texto da legenda (ARGB; -1 = branco). */
    val subColorFlow: StateFlow<Int> = _subColor.asStateFlow()
    var subColor: Int
        get() = _subColor.value
        set(value) { prefs.edit().putInt(sk("sub_color"), value).apply(); _subColor.value = value }

    private val _subBgOpacity = MutableStateFlow(prefs.getFloat(sk("sub_bg_opacity"), 0.78f))
    /** Opacidade do fundo da legenda (0,5–0,9). */
    val subBgOpacityFlow: StateFlow<Float> = _subBgOpacity.asStateFlow()
    var subBgOpacity: Float
        get() = _subBgOpacity.value
        set(value) { prefs.edit().putFloat(sk("sub_bg_opacity"), value).apply(); _subBgOpacity.value = value }

    private val _subOutline = MutableStateFlow(prefs.getBoolean(sk("sub_outline"), true))
    /** Contorno preto ao redor do texto da legenda quando não há fundo. */
    val subOutlineFlow: StateFlow<Boolean> = _subOutline.asStateFlow()
    var subOutline: Boolean
        get() = _subOutline.value
        set(value) { prefs.edit().putBoolean(sk("sub_outline"), value).apply(); _subOutline.value = value }

    private val _subFont = MutableStateFlow(prefs.getString(sk("sub_font"), "default") ?: "default")
    /** Fonte da legenda ("default", "monospace", "serif" ou "sans"). */
    val subFontFlow: StateFlow<String> = _subFont.asStateFlow()
    var subFont: String
        get() = _subFont.value
        set(value) { prefs.edit().putString(sk("sub_font"), value).apply(); _subFont.value = value }

    /** Escolhas de som de outra fonte por título, chave "TIPO:tmdbId". */
    var extAudioPicks: Map<String, ExtAudioPick>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("ext_audio_v1"), null) ?: "{}")
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                ExtAudioPick(v.getString("s"), v.optDouble("d", 0.0), v.optLong("t", 0L))
            }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.forEach { (k, p) -> o.put(k, org.json.JSONObject().put("s", p.sig).put("d", p.delaySec).put("t", p.at)) }
            prefs.edit().putString(sk("ext_audio_v1"), o.toString()).apply()
        }

    /**
     * Atraso do áudio próprio por título (Lote 14 item 3, v1.24.0), chave
     * "TIPO:tmdbId". Só guarda atraso != 0 (0 = sincronia original, não
     * precisa de registro) e no máximo 60 títulos, os mais recentes.
     * Por perfil (SCOPED_KEYS "own_audio_delay_v1"). Quem grava é o
     * PlayerProgressViewModel, no mesmo padrão do som de outra fonte.
     */
    var ownAudioDelays: Map<String, OwnAudioDelay>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("own_audio_delay_v1"), null) ?: "{}")
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                OwnAudioDelay(v.optDouble("d", 0.0), v.optLong("t", 0L))
            }.filterValues { it.delaySec != 0.0 }
        }.getOrDefault(emptyMap())
        set(value) {
            val kept = value.entries.sortedByDescending { it.value.at }.take(60)
            val o = org.json.JSONObject()
            kept.forEach { (k, p) -> o.put(k, org.json.JSONObject().put("d", p.delaySec).put("t", p.at)) }
            prefs.edit().putString(sk("own_audio_delay_v1"), o.toString()).apply()
        }

    /**
     * Última fonte escolhida À MÃO por título (Lote 4 item 6, v1.12.0), chave
     * "TIPO:tmdbId". Guarda SÓ addon + qualidade — nunca a URL (token/assinatura).
     * No máximo 60 títulos (os mais recentes); o resto cai no cortar por [LastSourcePick.at].
     * Por perfil (SCOPED_KEYS "last_source_v1"). Quem grava é o
     * PlayerProgressViewModel, que já bloqueia no modo privado.
     * v1.45.0 (item 7): o getter descarta o que passou de 7 dias — o "último
     * link bom" só vale por 7 dias, depois o autoplay volta à prioridade.
     */
    var lastSourcePicks: Map<String, LastSourcePick>
        get() = runCatching {
            val o = org.json.JSONObject(prefs.getString(sk("last_source_v1"), null) ?: "{}")
            val now = System.currentTimeMillis()
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                LastSourcePick(v.optString("a"), v.optInt("q", 0), v.optLong("t", 0L))
            }.filterValues { it.addon.isNotBlank() && now - it.at in 0..com.aotv.app.data.local.SmartAutoplay.LAST_GOOD_LINK_TTL_MS }
        }.getOrDefault(emptyMap())
        set(value) {
            val kept = value.entries.sortedByDescending { it.value.at }.take(60)
            val o = org.json.JSONObject()
            kept.forEach { (k, p) -> o.put(k, org.json.JSONObject().put("a", p.addon).put("q", p.qualityRank).put("t", p.at)) }
            prefs.edit().putString(sk("last_source_v1"), o.toString()).apply()
        }

    /**
     * Lista completa de addons (ordem = prioridade, 1º é tentado primeiro) com o flag de ativo.
     * Guardada em JSON, POR PERFIL com herança primária (ver [addonOwnerId]): o principal usa a
     * chave antiga ("stremio_addons_v2"), então quem já usava o app não perde nada; os demais
     * ganham "p.<id>.stremio_addons_v2". Migra automaticamente do formato antigo (uma URL por linha).
     */
    var addonEntries: List<AddonEntry>
        get() = readAddonEntries()
        set(value) {
            val clean = value.distinctBy { it.url }
            prefs.edit().putString(scopedKey(KEY_ADDONS_V2, addonOwnerId()), encodeEntries(clean)).apply()
            _addons.value = clean
            refreshLayout()
        }

    private fun readAddonEntries(): List<AddonEntry> {
        val raw = prefs.getString(scopedKey(KEY_ADDONS_V2, addonOwnerId()), null)
        if (raw != null) return seedCinemeta(decodeEntries(raw))
        // Migração do formato legado (texto com uma URL por linha). A lista
        // antiga era do aparelho: só o principal a herda; os demais perfis
        // começam sem addon nenhum — cada um escolhe e instala pela Loja.
        if (addonOwnerId() != MAIN_PROFILE) return seedCinemeta(emptyList())
        val legacy = prefs.getString("stremio_addons", null)
        return seedCinemeta((legacy?.split("\n", ",") ?: emptyList()).map { it.trim() }
            .filter { it.startsWith("http") }
            .map { AddonEntry(it, true) })
    }

    /** Frente 4 (item 3.1, v1.52.0) — Cinemeta (catálogo público do Stremio, sem
     * chave) vem instalado por padrão: primeira instalação ou perfil que ainda não
     * o tem. UMA única vez por perfil, marcada por "cinemeta_seed_v1" (não viaja no
     * backup — é estado de ciclo de vida do seed, não dado do perfil). Se o addon
     * já está na lista (veio pela sync da conta Stremio, por exemplo), nada é
     * adicionado — casa por URL ou pelo id do manifest, igual [addonIndex]. Quem
     * remover depois fica sem: a marca impede o re-seed. A lista aumentada é
     * PERSISTIDA aqui mesmo (o getter não pode depender de uma escrita futura para
     * a 2ª leitura devolver o mesmo). */
    private fun seedCinemeta(list: List<AddonEntry>): List<AddonEntry> {
        if (prefs.getBoolean(sk("cinemeta_seed_v1"), false)) return list
        prefs.edit().putBoolean(sk("cinemeta_seed_v1"), true).apply()
        if (list.any { it.url.equals(CINEMETA_URL, true) || it.id.equals(CINEMETA_ID, true) }) return list
        val seeded = list + AddonEntry(CINEMETA_URL, true, CINEMETA_ID)
        prefs.edit().putString(scopedKey(KEY_ADDONS_V2, addonOwnerId()), encodeEntries(seeded)).apply()
        autoOnBases = autoOnBases + baseOf(CINEMETA_URL)
        // Se o fluxo já existe (construção terminou), avisar quem observa — o
        // gerenciador de addons e a Início veem o Cinemeta sem reiniciar.
        @Suppress("SENSELESS_COMPARISON")
        if (_addons != null) _addons.value = seeded
        return seeded
    }

    private val _addons = MutableStateFlow(addonEntries)
    /** Lista de addons que avisa quem observa. A loja instala e o gerenciador já vê. */
    val addons: StateFlow<List<AddonEntry>> = _addons.asStateFlow()

    /** Posição do addon pela URL ou pelo id do manifest. -1 se não está instalado. */
    fun addonIndex(url: String, id: String = ""): Int = addonEntries.indexOfFirst {
        it.url.equals(url, true) || (id.isNotBlank() && it.id == id)
    }

    /**
     * Instala no fim da fila, ou troca a URL no lugar quando o mesmo addon já existe.
     * Os catálogos de addon instalado daqui em diante entram ligados na Início.
     */
    fun installAddon(url: String, id: String = "") {
        val list = addonEntries.toMutableList()
        val i = addonIndex(url, id)
        if (i >= 0) list[i] = AddonEntry(url, true, id.ifBlank { list[i].id })
        else list += AddonEntry(url, true, id)
        autoOnBases = autoOnBases + baseOf(url)
        addonEntries = list
    }

    /** Remove o addon. As fileiras dele saem da Início de todos os perfis (o normalize tira). */
    fun removeAddon(url: String, id: String = "") {
        val i = addonIndex(url, id)
        if (i < 0) return
        val gone = addonEntries[i]
        autoOnBases = autoOnBases - baseOf(gone.url)
        addonEntries = addonEntries.filterIndexed { idx, _ -> idx != i }
    }

    /** Mensagem de addon instalado, a mesma na loja, no link e na importação das contas. */
    fun installText(name: String, url: String): String {
        val rows = homeLayout.filter { it.ref?.base == baseOf(url) }
        return HomeLayout.installText(name, rows.count { it.enabled }, rows.size)
    }

    /** A Minha Início deve rolar até as fileiras novas do addon recém instalado. */
    var homeFocusNew: Boolean
        get() = prefs.getBoolean("home_focus_new", false)
        set(value) { prefs.edit().putBoolean("home_focus_new", value).apply() }

    private fun baseOf(url: String) = url.trim().removeSuffix("/manifest.json").trimEnd('/')

    /**
     * Addon que mudou de URL (token novo, host novo). As fileiras dele na Início de todos os
     * perfis passam para a base nova, com o liga e desliga e o nome que cada perfil escolheu.
     */
    fun rebaseAddon(oldUrl: String, newUrl: String) {
        val old = baseOf(oldUrl)
        val new = baseOf(newUrl)
        if (old == new) return
        val ed = prefs.edit()
        _profiles.value.forEach { p ->
            val k = scopedKey("home_layout_v1", p.id)
            HomeLayout.decode(prefs.getString(k, null))?.let { list ->
                ed.putString(k, HomeLayout.encode(list.map { r ->
                    val ref = r.ref
                    if (ref != null && ref.base == old) ref.copy(base = new).let { nr -> r.copy(key = nr.key, ref = nr) } else r
                }))
            }
            val hk = scopedKey("home_hero_v1", p.id)
            val hero = prefs.getString(hk, "").orEmpty()
            if (hero.startsWith("$old|")) ed.putString(hk, new + hero.removePrefix(old))
        }
        ed.apply()
        if (old in autoOnBases) autoOnBases = autoOnBases - old + new
        refreshLayout()
    }

    // ── Plugins do Nuvio (scrapers JS) ────────────────────────────────────────
    // Mesmo padrão dos addons Stremio: metadados em JSON no SharedPreferences, com
    // StateFlow para a tela de Plugins observar. O código JS de cada plugin fica em
    // filesDir/plugin-code/<id>.js e os cookies em filesDir/plugin-cookies/<id>.json
    // (ver PluginStore); aqui só vão metadados, nunca código nem cookie.

    private fun readPluginRepos(): List<com.aotv.app.data.plugins.PluginRepo> =
        readPluginReposFor(pluginOwnerId())

    private fun readPluginReposFor(ownerId: String): List<com.aotv.app.data.plugins.PluginRepo> = runCatching {
        val arr = org.json.JSONArray(prefs.getString(scopedKey(KEY_PLUGIN_REPOS, ownerId), null) ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            com.aotv.app.data.plugins.PluginRepo(
                url = o.optString("url"), name = o.optString("name"),
                version = o.optString("version"), updatedAt = o.optLong("updatedAt", 0L),
                enabled = o.optBoolean("enabled", true),
            )
        }
    }.getOrDefault(emptyList())

    private val _pluginRepos = MutableStateFlow(readPluginRepos())
    val pluginRepos: StateFlow<List<com.aotv.app.data.plugins.PluginRepo>> = _pluginRepos.asStateFlow()

    /**
     * Repositórios instalados (ordem = ordem de instalação). POR PERFIL com
     * herança primária (ver [pluginOwnerId]): o principal usa a chave antiga
     * ("plugin_repos_v1"), então quem já usava o app não perde nada.
     */
    var pluginRepoList: List<com.aotv.app.data.plugins.PluginRepo>
        get() = _pluginRepos.value
        set(value) {
            val arr = org.json.JSONArray()
            value.forEach { r ->
                arr.put(org.json.JSONObject().put("url", r.url).put("name", r.name)
                    .put("version", r.version).put("updatedAt", r.updatedAt)
                    .put("enabled", r.enabled))
            }
            prefs.edit().putString(scopedKey(KEY_PLUGIN_REPOS, pluginOwnerId()), arr.toString()).apply()
            _pluginRepos.value = value
        }

    fun upsertPluginRepo(repo: com.aotv.app.data.plugins.PluginRepo) {
        val list = pluginRepoList.toMutableList()
        val i = list.indexOfFirst { it.url.equals(repo.url, true) }
        if (i >= 0) list[i] = repo else list += repo
        pluginRepoList = list
    }

    fun removePluginRepo(url: String) {
        pluginRepoList = pluginRepoList.filterNot { it.url.equals(url, true) }
    }

    /** Pausa/retoma um repositório (os plugins dele param de rodar nas fontes). */
    fun setPluginRepoEnabled(url: String, enabled: Boolean) {
        pluginRepoList = pluginRepoList.map { if (it.url.equals(url, true)) it.copy(enabled = enabled) else it }
    }

    /** Liga/desliga todos os plugins de um repositório de uma vez. */
    fun setPluginsOfRepoEnabled(repoUrl: String, enabled: Boolean) {
        installedPluginList = installedPluginList.map {
            if (it.repoUrl.equals(repoUrl, true)) it.copy(enabled = enabled) else it
        }
    }

    private fun readPlugins(): List<com.aotv.app.data.plugins.InstalledPlugin> = runCatching {
        val arr = org.json.JSONArray(prefs.getString(KEY_PLUGINS, null) ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            com.aotv.app.data.plugins.InstalledPlugin(
                id = o.optString("id"), name = o.optString("name"),
                repoUrl = o.optString("repoUrl"), version = o.optString("version"),
                enabled = o.optBoolean("enabled", true), sha256 = o.optString("sha256"),
                updatedAt = o.optLong("updatedAt", 0L),
                supportedTypes = o.optJSONArray("supportedTypes")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                }.orEmpty().ifEmpty { listOf("movie", "tv") },
            )
        }
    }.getOrDefault(emptyList())

    private val _installedPlugins = MutableStateFlow(readPlugins())
    /** Plugins instalados, que avisam quem observa. A tela de detalhe lê daqui. */
    val installedPlugins: StateFlow<List<com.aotv.app.data.plugins.InstalledPlugin>> =
        _installedPlugins.asStateFlow()

    /** Plugins instalados (ordem = ordem de instalação). */
    var installedPluginList: List<com.aotv.app.data.plugins.InstalledPlugin>
        get() = _installedPlugins.value
        set(value) {
            val arr = org.json.JSONArray()
            value.forEach { p ->
                val types = org.json.JSONArray()
                p.supportedTypes.forEach { types.put(it) }
                arr.put(org.json.JSONObject().put("id", p.id).put("name", p.name)
                    .put("repoUrl", p.repoUrl).put("version", p.version)
                    .put("enabled", p.enabled).put("sha256", p.sha256)
                    .put("updatedAt", p.updatedAt).put("supportedTypes", types))
            }
            prefs.edit().putString(KEY_PLUGINS, arr.toString()).apply()
            _installedPlugins.value = value
        }

    fun upsertPlugin(plugin: com.aotv.app.data.plugins.InstalledPlugin) {
        val list = installedPluginList.toMutableList()
        val i = list.indexOfFirst { it.id == plugin.id }
        if (i >= 0) list[i] = plugin else list += plugin
        installedPluginList = list
    }

    fun removePlugin(id: String) {
        installedPluginList = installedPluginList.filterNot { it.id == id }
        val settings = pluginSettingsMap - id
        pluginSettingsMap = settings
    }

    fun setPluginEnabled(id: String, enabled: Boolean) {
        installedPluginList = installedPluginList.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    /** Configurações de todos os plugins (id -> mapa chave/valor, do onSettings()). */
    var pluginSettingsMap: Map<String, Map<String, Any?>>
        get() = runCatching {
            // Segredo cifrado em repouso (Lote 19): decifra na leitura — o
            // restore grava via writeRawGlobalPref, que cifra. O legado em
            // texto puro volta como está (o decrypt não mexe no sem prefixo).
            val raw = prefs.getString(KEY_PLUGIN_SETTINGS, null) ?: "{}"
            val o = org.json.JSONObject(SecureStore.decrypt(raw) ?: "{}")
            o.keys().asSequence().associateWith { id ->
                val inner = o.optJSONObject(id) ?: org.json.JSONObject()
                inner.keys().asSequence().associateWith { k -> inner.opt(k) as Any? }
            }
        }.getOrDefault(emptyMap())
        set(value) {
            val o = org.json.JSONObject()
            value.forEach { (id, map) ->
                val inner = org.json.JSONObject()
                map.forEach { (k, v) ->
                    when (v) {
                        is Boolean -> inner.put(k, v)
                        is Number -> inner.put(k, v)
                        is String -> inner.put(k, v)
                        null -> inner.put(k, org.json.JSONObject.NULL)
                        else -> inner.put(k, v.toString())
                    }
                }
                o.put(id, inner)
            }
            prefs.edit().putString(KEY_PLUGIN_SETTINGS, SecureStore.encryptIfPlain(o.toString())).apply()
        }

    /** Configurações de um plugin (vazio = usar os padrões do onSettings()). */
    fun pluginSettings(id: String): Map<String, Any?> = pluginSettingsMap[id].orEmpty()

    fun setPluginSettings(id: String, values: Map<String, Any?>) {
        pluginSettingsMap = pluginSettingsMap + (id to values)
    }

    /** Timeout de cada execução de plugin, em segundos (30–180, padrão 60). */
    var pluginTimeoutSec: Int
        get() = prefs.getInt(KEY_PLUGIN_TIMEOUT, 60).coerceIn(30, 180)
        set(value) { prefs.edit().putInt(KEY_PLUGIN_TIMEOUT, value.coerceIn(30, 180)).apply() }

    /** Pausa global: desligado, nenhum plugin roda nas fontes (botão "Pausar plugins"). */
    var pluginGlobalEnabled: Boolean
        get() = prefs.getBoolean("plugin_global_enabled", true)
        set(value) { prefs.edit().putBoolean("plugin_global_enabled", value).apply() }

    /** Atualização automática dos repositórios vencidos ao abrir a tela de Plugins. */
    var pluginAutoUpdate: Boolean
        get() = prefs.getBoolean("plugin_auto_update", true)
        set(value) { prefs.edit().putBoolean("plugin_auto_update", value).apply() }

    /**
     * Plugins rodando ao mesmo tempo na folha de fontes (1–32, o teto da v1.0.11).
     * 32 é o do JOTV ("Buscar em paralelo"); 1 é "Um de cada vez".
     * v1.52.0 (Frente 4, item 4.2): o DEFAULT se ajusta à velocidade do
     * aparelho (aparelho fraco abre menos motores ao mesmo tempo — cada
     * runtime QuickJS custa RAM + uma thread dedicada). Só o default: se o
     * usuário já escolheu um valor, a escolha dele vence (a pref só existe
     * gravada quando o usuário mudou).
     */
    var pluginConcurrency: Int
        get() = prefs.getInt(
            "plugin_concurrency",
            com.aotv.app.data.plugins.PluginDeviceProfile.defaultConcurrency(),
        ).coerceIn(1, 32)
        set(value) { prefs.edit().putInt("plugin_concurrency", value.coerceIn(1, 32)).apply() }

    /** Último resultado de cada plugin (id -> PluginLastRun, p/ diagnóstico). */
    private fun readPluginLastRuns(): Map<String, com.aotv.app.data.plugins.PluginLastRun> = runCatching {
        val o = org.json.JSONObject(prefs.getString(KEY_PLUGIN_LAST_RUN, null) ?: "{}")
        o.keys().asSequence().associateWith { id ->
            val r = o.optJSONObject(id) ?: org.json.JSONObject()
            com.aotv.app.data.plugins.PluginLastRun(
                status = r.optString("status", "error"),
                streams = r.optInt("streams", 0),
                millis = r.optLong("millis", 0L),
                at = r.optLong("at", 0L),
                detail = r.optString("detail", ""),
            )
        }
    }.getOrDefault(emptyMap())

    private val _pluginLastRuns = MutableStateFlow(readPluginLastRuns())
    /** Último resultado por plugin, que avisa quem observa (tela de Plugins). */
    val pluginLastRuns: StateFlow<Map<String, com.aotv.app.data.plugins.PluginLastRun>> =
        _pluginLastRuns.asStateFlow()

    fun setPluginLastRun(id: String, run: com.aotv.app.data.plugins.PluginLastRun) {
        val map = _pluginLastRuns.value + (id to run)
        val o = org.json.JSONObject()
        map.forEach { (pid, r) ->
            o.put(pid, org.json.JSONObject().put("status", r.status).put("streams", r.streams)
                .put("millis", r.millis).put("at", r.at).put("detail", r.detail))
        }
        prefs.edit().putString(KEY_PLUGIN_LAST_RUN, o.toString()).apply()
        _pluginLastRuns.value = map
    }

    // ── Catálogo AOTV (o catálogo próprio do app, fixo e desligável como um addon) ──
    private val _catalogOn = MutableStateFlow(prefs.getBoolean("aotv_catalog_on", true))
    /** Catálogo AOTV ligado. Desligado, as fileiras do TMDB somem da Início de todos os perfis. */
    val catalogOnFlow: StateFlow<Boolean> = _catalogOn.asStateFlow()
    var catalogOn: Boolean
        get() = _catalogOn.value
        set(value) { prefs.edit().putBoolean("aotv_catalog_on", value).apply(); _catalogOn.value = value }

    /**
     * Catálogo escolhido no Descobrir (Lote 14, v1.24.0): "addonId|type|id", vazio = TMDB.
     * Por perfil, para o catálogo sobreviver ao fechar o app e à troca Filmes/Séries.
     */
    var discoverCatalog: String
        get() = prefs.getString(sk("pref_discover_catalog_v1"), "").orEmpty()
        set(value) { prefs.edit().putString(sk("pref_discover_catalog_v1"), value).apply() }

    // Lote 2 item 1 (v1.47.0) — addons selecionados p/ a pesquisa (ids de
    // addon, por perfil). Lista vazia = todos os addons ligados (sem filtro).
    private val _searchAddonIds = MutableStateFlow(readStringList("search_addon_ids_v1"))
    val searchAddonIdsFlow: StateFlow<List<String>> = _searchAddonIds.asStateFlow()
    var searchAddonIds: List<String>
        get() = _searchAddonIds.value
        set(value) { writeStringList("search_addon_ids_v1", value); _searchAddonIds.value = value }

    // ── Manifests guardados (nome e catálogos de cada addon, para a Início abrir sem rede) ──
    private val _addonMeta = MutableStateFlow(HomeLayout.decodeAddons(prefs.getString("addon_meta_v1", null)))
    val addonMetaFlow: StateFlow<Map<String, CachedAddon>> = _addonMeta.asStateFlow()

    /**
     * Guarda o que o manifest diz. Chamado toda vez que um manifest é lido com sucesso, às vezes
     * vários ao mesmo tempo (o gerenciador lê todos em paralelo), daí o synchronized.
     */
    fun cacheManifest(url: String, name: String, catalogs: List<com.aotv.app.data.remote.AddonCatalog>, id: String = "", logo: String = "") {
        val base = baseOf(url)
        val now = CachedAddon(name, catalogs, id, logo)
        synchronized(_addonMeta) {
            if (_addonMeta.value[base] == now) return
            val map = _addonMeta.value + (base to now)
            prefs.edit().putString("addon_meta_v1", HomeLayout.encodeAddons(map)).apply()
            _addonMeta.value = map
        }
        refreshLayout()
    }

    // ── Diagnóstico Lote 25 (v1.35.0) — Frente B ──────────────────────────
    // Histórico de latência dos addons, log de chamadas e último teste de
    // velocidade. Tudo GLOBAL (dado do aparelho, não do perfil): NÃO vai
    // p/ SCOPED_KEYS. Ver data/diagnostics/AddonHealth.kt e SpeedTest.kt.
    /** Histórico de latência por addon, JSON (teto de 20 amostras por addon). */
    var addonHealthHistoryJson: String
        get() = prefs.getString("addon_health_history_v1", "").orEmpty()
        set(value) { prefs.edit().putString("addon_health_history_v1", value).apply() }

    /** Log das últimas chamadas de addon, JSON (teto de 50 entradas). */
    var addonHealthLogJson: String
        get() = prefs.getString("addon_health_log_v1", "").orEmpty()
        set(value) { prefs.edit().putString("addon_health_log_v1", value).apply() }

    /** Último resultado do teste de velocidade, JSON (ou "" quando nunca testou). */
    var speedTestLastJson: String
        get() = prefs.getString("speed_test_last_v1", "").orEmpty()
        set(value) { prefs.edit().putString("speed_test_last_v1", value).apply() }

    /** Bases de addon instalado depois da Início personalizável. Catálogo novo deles entra ligado. */
    private var autoOnBases: Set<String>
        get() = prefs.getStringSet("home_auto_on_v1", emptySet()).orEmpty()
        set(value) { prefs.edit().putStringSet("home_auto_on_v1", value.toSet()).apply() }

    // ── Início personalizável (por perfil) ────────────────────────────────────
    /** De onde vem o destaque do topo. Vazio = automático (em alta do AOTV ou a 1ª fileira). */
    private val _heroSource = MutableStateFlow(prefs.getString(sk("home_hero_v1"), "").orEmpty())
    val heroSourceFlow: StateFlow<String> = _heroSource.asStateFlow()
    var heroSource: String
        get() = _heroSource.value
        set(value) { prefs.edit().putString(sk("home_hero_v1"), value).apply(); _heroSource.value = value }

    // ── Layout da Página Inicial (Bloco 3, Lote 15, v1.25.0) ────────────────
    // Por perfil, como o resto do Personalizar Início. Defaults = comportamento
    // atual: destaque ligado, sem sufixo de tipo, sem ocultar não lançados e
    // catálogos do destaque no automático (null). Quem nunca abrir a tela não
    // percebe diferença.
    /** Carrossel do destaque no topo da Início (e Destaques da busca, mesma fonte). */
    private val _heroOn = MutableStateFlow(prefs.getBoolean(sk("pref_hero_on"), true))
    val heroOnFlow: StateFlow<Boolean> = _heroOn.asStateFlow()
    var heroOn: Boolean
        get() = _heroOn.value
        set(value) { prefs.edit().putBoolean(sk("pref_hero_on"), value).apply(); _heroOn.value = value }

    /** Sufixo de tipo (" · Filme" / " · Série") no título das fileiras de addon na Início. */
    private val _heroTypeSuffix = MutableStateFlow(prefs.getBoolean(sk("pref_hero_type_suffix"), false))
    val heroTypeSuffixFlow: StateFlow<Boolean> = _heroTypeSuffix.asStateFlow()
    var heroTypeSuffix: Boolean
        get() = _heroTypeSuffix.value
        set(value) { prefs.edit().putBoolean(sk("pref_hero_type_suffix"), value).apply(); _heroTypeSuffix.value = value }

    /** Ocultar conteúdo não lançado (estreia depois de hoje) nas fileiras e no destaque. */
    private val _hideUnreleased = MutableStateFlow(prefs.getBoolean(sk("pref_hide_unreleased"), false))
    val hideUnreleasedFlow: StateFlow<Boolean> = _hideUnreleased.asStateFlow()
    var hideUnreleased: Boolean
        get() = _hideUnreleased.value
        set(value) { prefs.edit().putBoolean(sk("pref_hide_unreleased"), value).apply(); _hideUnreleased.value = value }

    // Lote 24 (v1.34.0), item 2 — Herói auto-rotativo + prévia ao focar
    // (globais, do aparelho). "auto" usa o default do aparelho (ligado no
    // celular; na TV só se não for fraca — ver heroAutoRotateEffective).
    private val _heroAutoRotate = MutableStateFlow(prefs.getString("hero_autorotate_v1", "auto") ?: "auto")
    val heroAutoRotateFlow: StateFlow<String> = _heroAutoRotate.asStateFlow()
    var heroAutoRotate: String
        get() = _heroAutoRotate.value
        set(value) {
            val clean = if (value in setOf("auto", "on", "off")) value else "auto"
            prefs.edit().putString("hero_autorotate_v1", clean).apply(); _heroAutoRotate.value = clean
        }

    private val _heroPreviewOnFocus = MutableStateFlow(prefs.getBoolean("hero_preview_on_focus_v1", true))
    val heroPreviewOnFocusFlow: StateFlow<Boolean> = _heroPreviewOnFocus.asStateFlow()
    var heroPreviewOnFocus: Boolean
        get() = _heroPreviewOnFocus.value
        set(value) { prefs.edit().putBoolean("hero_preview_on_focus_v1", value).apply(); _heroPreviewOnFocus.value = value }

    // Lote 25 (v1.35.0), item 9 — Frente C: saída de áudio GLOBAL (é do
    // aparelho, não do perfil — NÃO entra em SCOPED_KEYS): "auto" |
    // "speakers" | "receiver" + passthrough Dolby/DTS.
    private val _audioOutput = MutableStateFlow(prefs.getString("audio_output_v1", "auto") ?: "auto")
    val audioOutputFlow: StateFlow<String> = _audioOutput.asStateFlow()
    var audioOutput: String
        get() = _audioOutput.value
        set(value) {
            val clean = if (value in setOf("auto", "speakers", "receiver")) value else "auto"
            prefs.edit().putString("audio_output_v1", clean).apply(); _audioOutput.value = clean
        }

    private val _audioPassthrough = MutableStateFlow(prefs.getBoolean("audio_passthrough_v1", false))
    val audioPassthroughFlow: StateFlow<Boolean> = _audioPassthrough.asStateFlow()
    var audioPassthrough: Boolean
        get() = _audioPassthrough.value
        set(value) { prefs.edit().putBoolean("audio_passthrough_v1", value).apply(); _audioPassthrough.value = value }

    // Lote 24 (v1.34.0), itens 8 e 9 — Ambilight e modo sensorial no
    // player (por perfil, SCOPED_KEYS). O player já lia estas chaves por
    // rawPref desde a Frente B; aqui elas ganham fluxo + var p/ as
    // Configurações e p/ a troca de perfil (refreshLayout).
    private val _playerAmbilight = MutableStateFlow(prefs.getBoolean(sk("pref_player_ambilight_v1"), false))
    val playerAmbilightFlow: StateFlow<Boolean> = _playerAmbilight.asStateFlow()
    var playerAmbilight: Boolean
        get() = _playerAmbilight.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_ambilight_v1"), value).apply(); _playerAmbilight.value = value }

    private val _playerAmbilightIntensity = MutableStateFlow(prefs.getString(sk("pref_player_ambilight_intensity_v1"), "medium") ?: "medium")
    val playerAmbilightIntensityFlow: StateFlow<String> = _playerAmbilightIntensity.asStateFlow()
    var playerAmbilightIntensity: String
        get() = _playerAmbilightIntensity.value
        set(value) {
            val clean = if (value in setOf("low", "medium", "high")) value else "medium"
            prefs.edit().putString(sk("pref_player_ambilight_intensity_v1"), clean).apply(); _playerAmbilightIntensity.value = clean
        }

    private val _playerSensoryFriendly = MutableStateFlow(prefs.getBoolean(sk("pref_player_sensory_friendly_v1"), false))
    val playerSensoryFriendlyFlow: StateFlow<Boolean> = _playerSensoryFriendly.asStateFlow()
    var playerSensoryFriendly: Boolean
        get() = _playerSensoryFriendly.value
        set(value) { prefs.edit().putBoolean(sk("pref_player_sensory_friendly_v1"), value).apply(); _playerSensoryFriendly.value = value }

    // Lote 25 (v1.35.0), itens 7 e 8 — Frente C: gate de dados móveis na
    // reprodução ("ask" | "allow" | "block", padrão "ask") e governador
    // de bateria (ligado por padrão). Por perfil, SCOPED_KEYS. A
    // liberação "desta vez" do gate NÃO é pref: é efêmera, em memória,
    // na sessão do player (ver MobileDataGate.kt).
    private val _mobileDataGate = MutableStateFlow(prefs.getString(sk("pref_mobile_data_gate_v1"), "ask") ?: "ask")
    val mobileDataGateFlow: StateFlow<String> = _mobileDataGate.asStateFlow()
    var mobileDataGate: String
        get() = _mobileDataGate.value
        set(value) {
            val clean = if (value in setOf("ask", "allow", "block")) value else "ask"
            prefs.edit().putString(sk("pref_mobile_data_gate_v1"), clean).apply(); _mobileDataGate.value = clean
        }

    private val _batteryGovernor = MutableStateFlow(prefs.getBoolean(sk("pref_battery_governor_v1"), true))
    val batteryGovernorFlow: StateFlow<Boolean> = _batteryGovernor.asStateFlow()
    var batteryGovernor: Boolean
        get() = _batteryGovernor.value
        set(value) { prefs.edit().putBoolean(sk("pref_battery_governor_v1"), value).apply(); _batteryGovernor.value = value }

    /**
     * Catálogos que alimentam o destaque no automático (chaves das fileiras).
     * null = padrão (o automático de sempre); vazio = nenhum catálogo no destaque.
     * A escolha é por chave estável da fileira, não por posição — a ordem muda.
     */
    private fun readHeroCatalogs(): Set<String>? = prefs.getStringSet(sk("home_hero_catalogs_v1"), null)?.toSet()
    private val _heroCatalogs = MutableStateFlow(readHeroCatalogs())
    val heroCatalogsFlow: StateFlow<Set<String>?> = _heroCatalogs.asStateFlow()
    var heroCatalogs: Set<String>?
        get() = _heroCatalogs.value
        set(value) {
            val ed = prefs.edit()
            if (value == null) ed.remove(sk("home_hero_catalogs_v1"))
            else ed.putStringSet(sk("home_hero_catalogs_v1"), value.toSet())
            ed.apply()
            _heroCatalogs.value = value
        }

    // ── Coleções (formato do Nuvio), por perfil. Antes do layout, que conta com elas. ──
    private fun readCollections(): List<com.aotv.app.data.collections.MediaCollection> =
        prefs.getString(sk("collections_v1"), null)
            ?.let { com.aotv.app.data.collections.CollectionsJson.parse(it).getOrNull() }
            .orEmpty()

    private val _collections = MutableStateFlow(readCollections())
    val collectionsFlow: StateFlow<List<com.aotv.app.data.collections.MediaCollection>> = _collections.asStateFlow()

    fun saveCollections(list: List<com.aotv.app.data.collections.MediaCollection>) {
        prefs.edit().putString(sk("collections_v1"), com.aotv.app.data.collections.CollectionsJson.encode(list)).apply()
        refreshLayout()
    }

    private val _homeLayout = MutableStateFlow(computeLayout())
    /** Todas as fileiras do perfil na ordem escolhida, ligadas ou não. */
    val homeLayoutFlow: StateFlow<List<HomeRowPref>> = _homeLayout.asStateFlow()
    val homeLayout: List<HomeRowPref> get() = _homeLayout.value

    /** Liga ou desliga a fileira. [ref] serve para catálogo que ainda não estava na lista. */
    fun setHomeRowEnabled(key: String, on: Boolean, ref: HomeCatalogRef? = null) {
        val cur = homeLayout
        saveLayout(
            if (cur.any { it.key == key }) cur.map { if (it.key == key) it.copy(enabled = on) else it }
            else if (ref != null) cur + HomeRowPref(key, on, "", ref) else cur
        )
    }

    /** Liga ou desliga várias fileiras de uma vez (Marcar/Desmarcar todas do painel). */
    fun setHomeRowsEnabled(keys: Set<String>, on: Boolean) {
        val cur = homeLayout
        saveLayout(cur.map { if (it.key in keys) it.copy(enabled = on) else it })
    }

    /** Fixa (ou solta) a fileira no TOPO da Início (OwnTV/CinemaOS item 27, lote v1.54.0). */
    fun setHomeRowPinned(key: String, pinned: Boolean) {
        // Gêneros nunca fixa (item 27): carrega sem fim, com ela no topo as
        // fileiras de baixo nunca apareceriam (a tela nem mostra o botão nela).
        if (key == SystemRow.GENRES.key) return
        val cur = homeLayout
        if (cur.none { it.key == key }) return
        saveLayout(cur.map { if (it.key == key) it.copy(pinned = pinned) else it })
    }

    // OwnTV item 32 (lote v1.54.0): estilo da fileira de tendências e modo da
    // fileira de esportes ao vivo — por perfil, como o layout da Início.

    /** Como a fileira Em alta aparece: 0 pôsteres (fileira de sempre), 1 SÓ no destaque (as fileiras saem da Início). */
    private val _homeTrendingStyle = MutableStateFlow(prefs.getInt(sk("home_trending_style"), 0))
    val homeTrendingStyleFlow: StateFlow<Int> = _homeTrendingStyle.asStateFlow()
    var homeTrendingStyle: Int
        get() = _homeTrendingStyle.value
        set(value) { val v = value.coerceIn(0, 1); prefs.edit().putInt(sk("home_trending_style"), v).apply(); _homeTrendingStyle.value = v }

    /** Fileira de esportes ao vivo: 0 cartões (agora + próximos), 1 só o que está rolando agora. */
    private val _homeLiveRowMode = MutableStateFlow(prefs.getInt(sk("home_live_row_mode"), 0))
    val homeLiveRowModeFlow: StateFlow<Int> = _homeLiveRowMode.asStateFlow()
    var homeLiveRowMode: Int
        get() = _homeLiveRowMode.value
        set(value) { val v = value.coerceIn(0, 1); prefs.edit().putInt(sk("home_live_row_mode"), v).apply(); _homeLiveRowMode.value = v }

    /** Dá outro nome à fileira. Vazio volta ao nome original. */
    fun renameHomeRow(key: String, title: String) =
        saveLayout(homeLayout.map { if (it.key == key) it.copy(title = title.trim().take(60)) else it })

    fun moveHomeRow(key: String, delta: Int, visible: (HomeRowPref) -> Boolean = { true }) {
        val cur = homeLayout
        val moved = HomeLayout.move(cur, key, delta, visible)
        if (moved !== cur) saveLayout(moved)
    }

    fun resetHomeLayout() {
        saveLayout(HomeLayout.reset(homeLayout))
        heroSource = ""
        // O destaque volta ao padrão: automático e ligado. Sufixo de tipo e
        // ocultar não lançados são prefs de exibição e ficam como estão.
        heroOn = true
        heroCatalogs = null
    }

    private fun saveLayout(list: List<HomeRowPref>) {
        prefs.edit().putString(sk("home_layout_v1"), HomeLayout.encode(list)).apply()
        refreshLayout()
    }

    private fun refreshLayout() {
        // Proteção para chamada durante a construção, antes do fluxo existir.
        @Suppress("SENSELESS_COMPARISON")
        if (_homeLayout == null) return
        migratePlayerButtonsV127()
        // OwnTV item 21 (lote v1.54.0): troca de perfil RE-TRAVA os PINs de
        // sessão — "um PIN correto as libera até você sair do aplicativo ou
        // trocar de perfil". selectProfile passa por aqui; o init também (o
        // app abrindo já começa travado).
        _settingsPinUnlocked.value = false
        _categoryPinUnlocked.value = false
        // Coleções são do perfil. Troca de perfil passa por aqui e recarrega as dele.
        _collections.value = readCollections()
        _homeLayout.value = computeLayout()
        _heroSource.value = prefs.getString(sk("home_hero_v1"), "").orEmpty()
        _heroOn.value = prefs.getBoolean(sk("pref_hero_on"), true)
        _heroTypeSuffix.value = prefs.getBoolean(sk("pref_hero_type_suffix"), false)
        _hideUnreleased.value = prefs.getBoolean(sk("pref_hide_unreleased"), false)
        _heroCatalogs.value = readHeroCatalogs()
        _homeDisplay.value = readHomeDisplay()
        // Lote 24 (v1.34.0): pastas, abas, MK Channel e Peak Cinema são por
        // perfil — recarregar na troca, como o resto do layout.
        _homeFolders.value = prefs.getString(sk("home_folders_v1"), "[]") ?: "[]"
        _bottomTabsHidden.value = prefs.getString(sk("bottom_tabs_hidden_v1"), "") ?: ""
        _bottomTabDefault.value = prefs.getString(sk("bottom_tab_default_v1"), "home") ?: "home"
        _mkChannelSource.value = prefs.getString(sk("mk_channel_source_v1"), "up_next") ?: "up_next"
        _peakCinemaEnabled.value = prefs.getBoolean(sk("peak_cinema_enabled_v1"), true)
        _peakCinemaMood.value = prefs.getString(sk("peak_cinema_mood_v1"), "acao_adrenalina") ?: "acao_adrenalina"
        // Lote 24 (v1.34.0): Ambilight e modo sensorial também são por perfil.
        _playerAmbilight.value = prefs.getBoolean(sk("pref_player_ambilight_v1"), false)
        _playerAmbilightIntensity.value = prefs.getString(sk("pref_player_ambilight_intensity_v1"), "medium") ?: "medium"
        _playerSensoryFriendly.value = prefs.getBoolean(sk("pref_player_sensory_friendly_v1"), false)
        // Lote 25 (v1.35.0), itens 7 e 8 — Frente C: gate de dados móveis
        // e governador de bateria também são por perfil.
        _mobileDataGate.value = prefs.getString(sk("pref_mobile_data_gate_v1"), "ask") ?: "ask"
        _batteryGovernor.value = prefs.getBoolean(sk("pref_battery_governor_v1"), true)
        _detailCinematic.value = prefs.getBoolean(sk("pref_detail_cinematic"), false)
        _detailPosterTransition.value = prefs.getBoolean(sk("pref_detail_poster_transition"), true)
        _detailIconActions.value = prefs.getBoolean(sk("pref_detail_icon_actions"), true)
        _detailTabs.value = prefs.getBoolean(sk("pref_detail_tabs"), false)
        _detailEpisodeStyle.value = prefs.getString(sk("pref_detail_episode_style"), "horizontal") ?: "horizontal"
        // Lote 2 item 9e (v1.47.0): estilo das temporadas, por perfil.
        _detailSeasonStyle.value = prefs.getString(sk("pref_detail_season_style"), "posters") ?: "posters"
        _detailEpisodeRatings.value = prefs.getBoolean(sk("pref_detail_episode_ratings"), true)
        _detailOriginalTitle.value = prefs.getBoolean(sk("pref_detail_original_title"), false)
        _detailShowAggregateRating.value = prefs.getBoolean(sk("pref_detail_show_aggregate_rating"), true)
        _detailShowTraktReviews.value = prefs.getBoolean(sk("pref_detail_show_trakt_reviews"), true)
        _detailShowQuotes.value = prefs.getBoolean(sk("pref_detail_show_quotes"), true)
        _ratingsSource.value = prefs.getString(sk("pref_ratings_source"), "auto") ?: "auto"
        // Lote 24 (v1.34.0), item 12: modo da nota dos episódios, por perfil.
        _episodeRatingMode.value = prefs.getString(sk("episode_rating_mode_v1"), "average") ?: "average"
        _streamSearch.value = prefs.getBoolean(sk("pref_stream_search"), true)
        _streamBadgesSize.value = prefs.getBoolean(sk("pref_stream_badges_size"), true)
        _streamBadgesCodec.value = prefs.getBoolean(sk("pref_stream_badges_codec"), true)
        _streamBadgesLang.value = prefs.getBoolean(sk("pref_stream_badges_lang"), true)
        _streamBadgesPos.value = prefs.getString(sk("pref_stream_badges_pos"), "stats") ?: "stats"
        _streamLogo.value = prefs.getBoolean(sk("pref_stream_logo"), true)
        _badgePackUrl.value = prefs.getString(sk("pref_badge_pack_url"), "") ?: ""
        _badgePackJson.value = prefs.getString(sk("pref_badge_pack_json"), "") ?: ""
        _badgePackEnabled.value = prefs.getBoolean(sk("pref_badge_pack_enabled"), true)
        _streamPinned.value = readStringListFor("pref_stream_pinned", pinnedOwnerId())
        // Addons e plugins são por perfil com herança primária: a troca de
        // perfil (ou da flag) recarrega os fluxos do dono efetivo.
        _addons.value = readAddonEntries()
        // Lote 2 item 1 (v1.47.0): addons selecionados p/ a pesquisa, por perfil.
        _searchAddonIds.value = readStringList("search_addon_ids_v1")
        _pluginRepos.value = readPluginRepos()
        _sourcePreset.value = prefs.getString(sk("pref_source_preset_v1"), "balanced") ?: "balanced"
        _sourceStrategy.value = prefs.getString(sk("pref_source_strategy_v1"), "quality") ?: "quality"
        _sourceLangFilter.value = prefs.getString(sk("pref_source_lang_filter_v1"), "") ?: ""
        _sourceOriginalFirst.value = prefs.getBoolean(sk("pref_source_original_first_v1"), false)
        _sourceManualOrder.value = readStringList("pref_source_manual_order_v1")
        _sourceHideUnplayable.value = prefs.getBoolean(sk("pref_source_hide_unplayable_v1"), true)
        _sourceRememberPick.value = prefs.getBoolean(sk("pref_source_remember_pick_v1"), true)
        // Frente 4 (item 4.3c, v1.52.0): modo de exibição do cartão de fonte.
        _sourceVisualMode.value = prefs.getString(sk("source_visual_v1"), "padrao") ?: "padrao"
        _playerButtons.value = readStringList("pref_player_buttons")
        _playerTopActions.value = readStringList("pref_player_top_actions")
        _playerTapSeek.value = prefs.getBoolean(sk("pref_player_tap_seek"), true)
        // Lote 2 item 4 (v1.47.0): intervalos de pulo, por perfil.
        _playerSkipBackSecs.value = prefs.getInt(sk("pref_player_skip_back_secs"), 10)
        _playerSkipFwdSecs.value = prefs.getInt(sk("pref_player_skip_fwd_secs"), 10)
        _playerFrameRate.value = prefs.getBoolean(sk("pref_player_frame_rate"), true)
        _subForeignOnly.value = prefs.getBoolean(sk("sub_foreign_only"), false)
        _subHideSdh.value = prefs.getBoolean(sk("sub_hide_sdh"), false)
        _playerSwipeSeek.value = prefs.getBoolean(sk("pref_player_swipe_seek"), true)
        _playerSpeed.value = prefs.getFloat(sk("pref_player_speed"), 1f)
        _playerColorBrightness.value = prefs.getFloat(sk("pref_player_color_brightness"), 0f)
        _playerColorContrast.value = prefs.getFloat(sk("pref_player_color_contrast"), 1f)
        _playerColorSaturation.value = prefs.getFloat(sk("pref_player_color_saturation"), 1f)
        _playerColorHue.value = prefs.getFloat(sk("pref_player_color_hue"), 0f)
        _playerColorPreset.value = prefs.getString(sk("pref_player_color_preset"), "padrao") ?: "padrao"
        _playerColorDaltonism.value = prefs.getString(sk("pref_player_color_daltonism"), "off") ?: "off"
        // Lote mpv 2 (v1.37.0) — Melhorar imagem, por perfil.
        _enhancePreset.value = prefs.getString(sk("pref_enhance_preset_v1"), "auto") ?: "auto"
        _enhanceQuality.value = prefs.getString(sk("pref_enhance_quality_v1"), "fast") ?: "fast"
        _enhanceOutput.value = prefs.getString(sk("pref_enhance_output_v1"), "fit") ?: "fit"
        _enhanceChain.value = prefs.getString(sk("pref_enhance_chain_v1"), "") ?: ""
        _enhanceDeband.value = prefs.getBoolean(sk("pref_enhance_deband_v1"), false)
        _enhanceDebandCfg.value = prefs.getString(sk("pref_enhance_deband_cfg_v1"), "4,64,16,48") ?: "4,64,16,48"
        _enhanceSmoothMotion.value = prefs.getBoolean(sk("pref_enhance_smooth_motion_v1"), false)
        _enhanceToneMapping.value = prefs.getString(sk("pref_enhance_tone_mapping_v1"), "auto") ?: "auto"
        _enhanceHdrPeak.value = prefs.getBoolean(sk("pref_enhance_hdr_peak_v1"), false)
        _enhanceDeinterlace.value = prefs.getString(sk("pref_enhance_deinterlace_v1"), "auto") ?: "auto"
        _enhanceScale.value = prefs.getString(sk("pref_enhance_scale_v1"), "ewa_lanczos") ?: "ewa_lanczos"
        _enhanceCscale.value = prefs.getString(sk("pref_enhance_cscale_v1"), "spline36") ?: "spline36"
        _enhanceDscale.value = prefs.getString(sk("pref_enhance_dscale_v1"), "mitchell") ?: "mitchell"
        _enhanceAntiring.value = prefs.getFloat(sk("pref_enhance_antiring_v1"), 0f)
        _enhanceGamma.value = prefs.getFloat(sk("pref_enhance_gamma_v1"), 0f)
        _enhanceVo.value = prefs.getString(sk("pref_enhance_vo_v1"), "gpu") ?: "gpu"
        _enhanceWatchdogCap.value = prefs.getString(sk("pref_enhance_watchdog_cap_v1"), "") ?: ""
        _playerEngine.value = prefs.getString(sk("pref_player_engine"), "exoplayer") ?: "exoplayer"
        _playerDecoder.value = prefs.getString(sk("pref_player_decoder"), "hw_fallback") ?: "hw_fallback"
        _playerBuffer.value = prefs.getString(sk("pref_player_buffer"), "normal") ?: "normal"
        _playerAutoSync.value = prefs.getBoolean(sk("pref_player_autosync"), false)
        _playerAutoSkip.value = prefs.getBoolean(sk("pref_player_auto_skip"), false)
        _playerAutoSkipTypes.value = prefs.getString(sk("pref_player_auto_skip_types"), "intro,outro") ?: "intro,outro"
        _playerUpNext.value = prefs.getBoolean(sk("pref_player_up_next"), true)
        _playerEqualizer.value = prefs.getBoolean(sk("pref_player_equalizer"), false)
        _playerEqPreset.value = prefs.getString(sk("pref_player_eq_preset"), "flat") ?: "flat"
        _playerEqBands.value = prefs.getString(sk("pref_player_eq_bands"), "") ?: ""
        // Lote 12 — Frente 2 (Player e fontes, v1.22.0).
        _playerScreenMode.value = prefs.getInt(sk("pref_player_screen_mode"), 0).coerceIn(0, 4)
        _playerSourcesRanked.value = prefs.getBoolean(sk("pref_player_sources_ranked"), false)
        _recordingsSeen.value = readStringList("recordings_seen_v1").toSet()
        _subColor.value = prefs.getInt(sk("sub_color"), -1)
        _subBgOpacity.value = prefs.getFloat(sk("sub_bg_opacity"), 0.78f)
        _subOutline.value = prefs.getBoolean(sk("sub_outline"), true)
        _subFont.value = prefs.getString(sk("sub_font"), "default") ?: "default"
        _playerVolBoost.value = prefs.getBoolean(sk("pref_player_vol_boost"), false)
        _playerVolBoostLevel.value = prefs.getFloat(sk("pref_player_vol_boost_level"), 1.5f)
        _playerMini.value = prefs.getBoolean(sk("pref_player_mini"), true)
        _playerAutoNext.value = prefs.getBoolean(sk("pref_player_auto_next"), true)
        _playerAutoNextDelay.value = prefs.getInt(sk("pref_player_auto_next_delay"), 10)
        _playerAutoSwitch.value = prefs.getBoolean(sk("pref_player_auto_switch"), true)
        _durationGuard.value = prefs.getBoolean(sk("pref_duration_guard"), true)
        // Frente 4 (item 4.6, v1.52.0) — "Fontes só no player".
        _sourcesOnlyPlayer.value = prefs.getBoolean(sk("pref_sources_only_player"), false)
        _playerSourceTimeout.value = prefs.getInt(sk("pref_player_source_timeout"), 12)
        // Lote 19 item 7 (v1.29.0) — Opções de Reprodução do JOTV.
        _playerAutoUpgrade.value = prefs.getBoolean(sk("pref_player_auto_upgrade"), true)
        _playerDebridReadyOnly.value = prefs.getBoolean(sk("pref_player_debrid_ready_only"), true)
        _playerAnimeSkipClientId.value = prefs.getString(sk("pref_player_animeskip_client_id"), "") ?: ""
        _subDlApiKey.value = prefs.getString(sk("subdl_api_key"), "") ?: ""
        _playerAudioLang.value =
            prefs.getString(sk("pref_player_audio_lang"), null)?.takeIf { SubLangs.of(it) != null } ?: SubLangs.DEFAULT
        _playerReuseLastSource.value = prefs.getBoolean(sk("pref_player_reuse_last_source"), true)
        // Lote v1.45.0.
        _mpvVolume.value = prefs.getInt(sk("pref_mpv_volume_v1"), 100).coerceIn(0, 200)
        _introDbBaseUrl.value = readIntroDbBaseUrl()
        // Frente 4 (item 4.4, v1.52.0): o default aqui tem que ser o MESMO do
        // inicializador (_sourceRace acima) — com "true", toda troca de perfil
        // religava a corrida p/ quem nunca escolheu nada.
        _sourceRace.value = prefs.getBoolean(sk("pref_source_race_v1"), false)
        _sourceRaceWifiOnly.value = prefs.getBoolean(sk("pref_source_race_wifi_only_v1"), true)
        _autoplayAddonPriority.value = prefs.getString(sk("pref_autoplay_addon_priority_v1"), "") ?: ""
        _autoplayQualityPriority.value = prefs.getString(sk("pref_autoplay_quality_priority_v1"), "1080p,720p,2160p,480p") ?: "1080p,720p,2160p,480p"
        _nextEpPrefetch.value = prefs.getBoolean(sk("pref_next_ep_prefetch_v1"), true)
        _kidsAgeLimitLocked.value = prefs.getBoolean(sk("pref_kids_age_limit_locked_v1"), true)
        _seekPreview.value = prefs.getBoolean(sk("pref_seek_preview_v1"), true)
        _privateMode.value = prefs.getBoolean(sk("pref_private_mode"), false)
        _hiddenContinue.value = readStringList("hidden_continue_v1").toSet()
        _randomIncludeContinue.value = prefs.getBoolean(sk("pref_random_include_continue"), true)
        _randomIncludeWatchlist.value = prefs.getBoolean(sk("pref_random_include_watchlist"), true)
        _randomUnwatchedOnly.value = prefs.getBoolean(sk("pref_random_unwatched_only"), false)
        // Lote 8 — Live TV (v1.18.0): o formato Xtream é GLOBAL e não precisa
        // recarregar aqui; o resto é por perfil.
        _liveGuideDaysAhead.value = prefs.getInt(sk("live_guide_days_ahead"), 3).coerceIn(1, 7)
        _liveGuideHoursBack.value = prefs.getInt(sk("live_guide_hours_back"), 1).coerceIn(0, 24)
        _liveRefreshListsHours.value = prefs.getInt(sk("live_refresh_lists_hours"), 24).coerceIn(1, 168)
        _liveRefreshEpgHours.value = prefs.getInt(sk("live_refresh_epg_hours"), 12).coerceIn(1, 168)
        _liveRefreshEpgMode.value = prefs.getInt(sk("live_refresh_epg_mode"), 0).coerceIn(0, 4)
        _liveEpgUseFeedLogos.value = prefs.getBoolean(sk("live_epg_use_feed_logos"), false)
        _liveShowLogos.value = prefs.getBoolean(sk("live_show_logos"), true)
        _liveShowNames.value = prefs.getBoolean(sk("live_show_names"), true)
        _liveShowNumbers.value = prefs.getBoolean(sk("live_show_numbers"), false)
        _liveCleanGroupNames.value = prefs.getBoolean(sk("live_clean_group_names"), false)
        _liveBackupChannel.value = prefs.getBoolean(sk("live_backup_channel"), true)
        _liveInContinue.value = prefs.getBoolean(sk("live_in_continue"), true)
        _liveRememberAudio.value = prefs.getBoolean(sk("live_remember_audio"), true)
        _liveCatchupHls.value = prefs.getBoolean(sk("live_catchup_hls"), false)
        // OwnTV 9/10 (lote v1.54.0): timeshift local (0 = desligado, 0-60) e prévia.
        _liveTimeshiftMin.value = prefs.getInt(sk("live_timeshift_min"), 0).coerceIn(0, 60)
        _liveListPreview.value = prefs.getBoolean(sk("live_list_preview"), false)
        // Lote 9 — Hub da Live TV (v1.19.0): grupos favoritos, por perfil.
        _liveGroupFavorites.value = readStringList("live_group_favorites_v1")
        // Lote 11 (v1.21.0): grupos trancados com o PIN dos pais, por perfil.
        _liveLockedGroups.value = readStringList("live_locked_groups_v1")
        // Lote 12 (v1.22.0): Multiview e gerenciar canais (listas com fluxo).
        // Os mapas (nomes, grupos, números, EPG, logos) são lidos direto do
        // disco a cada acesso, sem fluxo — não precisam de reload aqui.
        _liveMultiviewLayout.value = prefs.getInt(sk("live_multiview_layout"), 1).let { if (it == 2 || it == 4) it else 1 }
        // Lote 2 itens 2 e 7 (v1.47.0): addons visíveis e estilo da aba, por perfil.
        _liveVisibleAddonIds.value = readLiveVisibleAddonIds()
        _liveStyle.value = prefs.getString(sk("live_style_v1"), "novo") ?: "novo"
        // Frente 1 (item 1.4, v1.52.0): migração do shift em horas (chave
        // antiga) p/ minutos — roda uma vez e remove a chave antiga.
        runCatching {
            val oldShift = readStringMap("live_epg_shift_v1")
            if (oldShift.isNotEmpty()) {
                val cur = liveEpgShiftMinutes.toMutableMap()
                oldShift.forEach { (k, v) -> v.toIntOrNull()?.takeIf { it != 0 }?.let { h -> cur.putIfAbsent(k, h * 60) } }
                liveEpgShiftMinutes = cur
                prefs.edit().remove(sk("live_epg_shift_v1")).apply()
            }
        }
        // Redesign Lote 2 (v1.50.0): estilo da aba Esportes, por perfil.
        _sportsStyle.value = prefs.getString(sk("sports_style_v1"), "novo") ?: "novo"
        _liveHiddenChannels.value = readStringList("live_hidden_channels_v1")
        _liveChannelOrder.value = readStringList("live_channel_order_v1")
        // Lote 11 (v1.21.0): blur anti-spoiler + o esconder-spoilers do
        // calendário (Lote 8, que não era recarregado na troca de perfil —
        // o valor ficava o do perfil anterior até reiniciar o app).
        _detailSpoilerBlur.value = prefs.getBoolean(sk("pref_detail_spoiler_blur"), false)
        _calendarHideSpoilers.value = prefs.getBoolean(sk("calendar_hide_spoilers"), false)
        // Lote 13 (v1.23.0): auto-add do calendário via trackers. O mapa
        // "Não hoje" é lido do disco a cada acesso — não precisa de reload.
        _calendarAutoAddTrackers.value = prefs.getBoolean(sk("calendar_auto_add_trackers"), true)
    }

    private fun computeLayout(): List<HomeRowPref> {
        val entries = addonEntries
        val meta = _addonMeta.value
        val available = entries.flatMap { e ->
            val base = baseOf(e.url)
            val m = meta[base] ?: return@flatMap emptyList()
            m.catalogs.map { c -> HomeCatalogRef(base, c.type, c.id, c.name, m.name) }
        }
        val saved = HomeLayout.decode(prefs.getString(sk("home_layout_v1"), null)) ?: HomeLayout.default(readHomeCatalogs())
        return HomeLayout.normalize(saved, entries.mapTo(HashSet()) { baseOf(it.url) }, available, autoOnBases, _collections.value)
    }

    private fun readHomeCatalogs(): List<HomeCatalogRef> = runCatching {
        val arr = org.json.JSONArray(prefs.getString(sk(KEY_HOME_CATALOGS), "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            HomeCatalogRef(o.optString("b"), o.optString("t"), o.optString("i"), o.optString("n"), o.optString("a"))
                .takeIf { it.base.startsWith("http") && it.id.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun decodeEntries(raw: String): List<AddonEntry> = runCatching {
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val u = o.optString("u").trim()
            if (u.startsWith("http")) AddonEntry(u, o.optBoolean("e", true), o.optString("i")) else null
        }
    }.getOrDefault(emptyList())

    private fun encodeEntries(list: List<AddonEntry>): String {
        val arr = org.json.JSONArray()
        list.forEach {
            val o = org.json.JSONObject().put("u", it.url).put("e", it.enabled)
            if (it.id.isNotBlank()) o.put("i", it.id)
            arr.put(o)
        }
        return arr.toString()
    }

    // ── Lote 23 (v1.33.0) — Biblioteca, perfis e sincronização ──────────
    // Padrão das prefs da Fase C: o `var` lê do disco a cada acesso (sempre
    // no perfil ativo — trocar de perfil não deixa valor velho), e o fluxo
    // só existe p/ quem observa a tela. Conjuntos guardam JSON array de
    // strings (mesmo formato de writeStringList/readStringList).

    private val _statsPeriodFlow = MutableStateFlow(
        (prefs.getString(sk("stats_period_v1"), "30d") ?: "30d")
            .takeIf { it in setOf("7d", "30d", "90d", "all") } ?: "30d",
    )
    /** Período da tela de Estatísticas, que avisa quem observa. */
    val statsPeriodFlow: StateFlow<String> = _statsPeriodFlow.asStateFlow()

    /** Período da tela de Estatísticas ("7d" | "30d" | "90d" | "all"). */
    var statsPeriod: String
        get() = (prefs.getString(sk("stats_period_v1"), "30d") ?: "30d")
            .takeIf { it in setOf("7d", "30d", "90d", "all") } ?: "30d"
        set(value) {
            val clean = value.takeIf { it in setOf("7d", "30d", "90d", "all") } ?: "30d"
            prefs.edit().putString(sk("stats_period_v1"), clean).apply()
            _statsPeriodFlow.value = clean
        }

    private val _kidsAgeLimitFlow = MutableStateFlow(prefs.getInt(sk("kids_age_limit_v1"), 12))
    /** Limite de idade do perfil infantil, que avisa quem observa. */
    val kidsAgeLimitFlow: StateFlow<Int> = _kidsAgeLimitFlow.asStateFlow()

    /** Limite de idade do perfil infantil, em anos (padrão 12 — ver kidsBlocked). 0 = sem limite além do gênero. */
    var kidsAgeLimit: Int
        get() = prefs.getInt(sk("kids_age_limit_v1"), 12)
        set(value) {
            val clean = value.coerceIn(0, 18)
            prefs.edit().putInt(sk("kids_age_limit_v1"), clean).apply()
            _kidsAgeLimitFlow.value = clean
        }

    // ── Lote v1.45.0 ───────────────────────────────────────────────────────
    // Volume do mpv, URL da IntroDB, corrida de fontes, prioridade do
    // autoplay, último link bom, pré-busca do próximo episódio, trava do
    // limite kids e prévias de busca. Tudo por perfil (SCOPED_KEYS).

    private val _mpvVolume = MutableStateFlow(prefs.getInt(sk("pref_mpv_volume_v1"), 100).coerceIn(0, 200))
    /** Volume do mpv, 0–200% (item 2). 100 = sem ganho; acima de 100 é ganho digital e pode distorcer. */
    val mpvVolumeFlow: StateFlow<Int> = _mpvVolume.asStateFlow()
    var mpvVolume: Int
        get() = _mpvVolume.value
        set(value) {
            val clean = value.coerceIn(0, 200)
            prefs.edit().putInt(sk("pref_mpv_volume_v1"), clean).apply()
            _mpvVolume.value = clean
        }

    private val _introDbBaseUrl = MutableStateFlow(readIntroDbBaseUrl())
    /** URL base da IntroDB (item 4): a API já existia desde a v1.8.1, mas o endereço era fixo no código. */
    val introDbBaseUrlFlow: StateFlow<String> = _introDbBaseUrl.asStateFlow()
    var introDbBaseUrl: String
        get() = _introDbBaseUrl.value
        set(value) {
            val clean = sanitizeIntroDbBaseUrl(value)
            prefs.edit().putString(sk("pref_introdb_base_url_v1"), clean).apply()
            _introDbBaseUrl.value = clean
        }

    private fun readIntroDbBaseUrl(): String =
        sanitizeIntroDbBaseUrl(prefs.getString(sk("pref_introdb_base_url_v1"), null) ?: "")

    /** Limpa a URL base da IntroDB (item 4): sem esquema vira o padrão; sem barra no fim. */
    private fun sanitizeIntroDbBaseUrl(raw: String): String {
        val clean = raw.trim().trimEnd('/')
        if (clean.isBlank()) return "https://api.introdb.app"
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return "https://api.introdb.app"
        return clean
    }

    // Frente 4 (item 4.4, v1.52.0): default agora é DESLIGADA — link direto vai
    // direto pro player, sem a sonda de 1 KB antes de tocar (o play começa na
    // hora; link morto cai pelo teto de 30 s). Quem ligou de propósito mantém.
    private val _sourceRace = MutableStateFlow(prefs.getBoolean(sk("pref_source_race_v1"), false))
    /** Corrida de fontes ligada (item 6): testa até 8 links em paralelo e toca o 1º com vídeo de verdade. */
    val sourceRaceFlow: StateFlow<Boolean> = _sourceRace.asStateFlow()
    var sourceRace: Boolean
        get() = _sourceRace.value
        set(value) { prefs.edit().putBoolean(sk("pref_source_race_v1"), value).apply(); _sourceRace.value = value }

    private val _sourceRaceWifiOnly = MutableStateFlow(prefs.getBoolean(sk("pref_source_race_wifi_only_v1"), true))
    /** Corrida de fontes só no Wi-Fi (item 6): em dados móveis, toca a 1ª fonte sem sondar as outras. */
    val sourceRaceWifiOnlyFlow: StateFlow<Boolean> = _sourceRaceWifiOnly.asStateFlow()
    var sourceRaceWifiOnly: Boolean
        get() = _sourceRaceWifiOnly.value
        set(value) { prefs.edit().putBoolean(sk("pref_source_race_wifi_only_v1"), value).apply(); _sourceRaceWifiOnly.value = value }

    private val _autoplayAddonPriority = MutableStateFlow(prefs.getString(sk("pref_autoplay_addon_priority_v1"), "") ?: "")
    /** Ordem de prioridade dos addons no autoplay (item 7): JSON com os nomes, na ordem. Vazio = ordem do gerenciador. */
    val autoplayAddonPriorityFlow: StateFlow<String> = _autoplayAddonPriority.asStateFlow()
    var autoplayAddonPriority: String
        get() = _autoplayAddonPriority.value
        set(value) {
            val clean = value.trim().take(2000)
            prefs.edit().putString(sk("pref_autoplay_addon_priority_v1"), clean).apply()
            _autoplayAddonPriority.value = clean
        }

    private val _autoplayQualityPriority = MutableStateFlow(prefs.getString(sk("pref_autoplay_quality_priority_v1"), "1080p,720p,2160p,480p") ?: "1080p,720p,2160p,480p")
    /** Ordem de prioridade das qualidades no autoplay (item 7): rótulos separados por vírgula, na ordem. */
    val autoplayQualityPriorityFlow: StateFlow<String> = _autoplayQualityPriority.asStateFlow()
    var autoplayQualityPriority: String
        get() = _autoplayQualityPriority.value
        set(value) {
            val clean = value.trim().take(200).ifBlank { "1080p,720p,2160p,480p" }
            prefs.edit().putString(sk("pref_autoplay_quality_priority_v1"), clean).apply()
            _autoplayQualityPriority.value = clean
        }

    private val _nextEpPrefetch = MutableStateFlow(prefs.getBoolean(sk("pref_next_ep_prefetch_v1"), true))
    /** Pré-busca das fontes do próximo episódio enquanto o atual toca (item 8). */
    val nextEpPrefetchFlow: StateFlow<Boolean> = _nextEpPrefetch.asStateFlow()
    var nextEpPrefetch: Boolean
        get() = _nextEpPrefetch.value
        set(value) { prefs.edit().putBoolean(sk("pref_next_ep_prefetch_v1"), value).apply(); _nextEpPrefetch.value = value }

    // Lote v1.46.0 — download inteligente (item 3) e arte do Continuar (item 9).
    private val _smartDownload = MutableStateFlow(prefs.getBoolean(sk("pref_smart_download_v1"), false))
    /** Download inteligente: baixa os próximos episódios e apaga conforme assistidos. DESLIGADO por padrão, p/ não ocupar espaço. */
    val smartDownloadFlow: StateFlow<Boolean> = _smartDownload.asStateFlow()
    var smartDownload: Boolean
        get() = _smartDownload.value
        set(value) { prefs.edit().putBoolean(sk("pref_smart_download_v1"), value).apply(); _smartDownload.value = value }

    private val _smartDownloadWifiOnly = MutableStateFlow(prefs.getBoolean(sk("pref_smart_download_wifi_only_v1"), true))
    /** Download inteligente só no Wi-Fi. */
    val smartDownloadWifiOnlyFlow: StateFlow<Boolean> = _smartDownloadWifiOnly.asStateFlow()
    var smartDownloadWifiOnly: Boolean
        get() = _smartDownloadWifiOnly.value
        set(value) { prefs.edit().putBoolean(sk("pref_smart_download_wifi_only_v1"), value).apply(); _smartDownloadWifiOnly.value = value }

    private val _continueArtwork = MutableStateFlow(prefs.getString(sk("pref_continue_artwork_v1"), "episode") ?: "episode")
    /** Arte do card do Continuar: "episode" (thumb do episódio) ou "poster" (capa da série). */
    val continueArtworkFlow: StateFlow<String> = _continueArtwork.asStateFlow()
    var continueArtwork: String
        get() = _continueArtwork.value
        set(value) {
            val clean = if (value == "poster") "poster" else "episode"
            prefs.edit().putString(sk("pref_continue_artwork_v1"), clean).apply()
            _continueArtwork.value = clean
        }

    private val _kidsAgeLimitLocked = MutableStateFlow(prefs.getBoolean(sk("pref_kids_age_limit_locked_v1"), true))
    /** Trava do limite de idade kids por PIN (item 10). Ligada por padrão. */
    val kidsAgeLimitLockedFlow: StateFlow<Boolean> = _kidsAgeLimitLocked.asStateFlow()
    var kidsAgeLimitLocked: Boolean
        get() = _kidsAgeLimitLocked.value
        set(value) { prefs.edit().putBoolean(sk("pref_kids_age_limit_locked_v1"), value).apply(); _kidsAgeLimitLocked.value = value }

    /**
     * Troca o limite de idade do perfil infantil com a trava de PIN (item
     * 10): com a trava ligada E um PIN dos pais definido, só muda com o PIN
     * certo (ver [checkParentalPin]); sem PIN dos pais definido, a trava
     * não trava nada — é preciso definir o PIN primeiro. Devolve false
     * quando recusou (limite mantido) e true quando aplicou.
     */
    fun setKidsAgeLimitChecked(newLimit: Int, pin: String?): Boolean {
        if (kidsAgeLimitLocked && hasParentalPin && (pin == null || !checkParentalPin(pin))) return false
        kidsAgeLimit = newLimit
        return true
    }

    private val _seekPreview = MutableStateFlow(prefs.getBoolean(sk("pref_seek_preview_v1"), true))
    /** Prévias na busca (item 5): miniatura do momento ao buscar ±10 s. */
    val seekPreviewFlow: StateFlow<Boolean> = _seekPreview.asStateFlow()
    var seekPreview: Boolean
        get() = _seekPreview.value
        set(value) { prefs.edit().putBoolean(sk("pref_seek_preview_v1"), value).apply(); _seekPreview.value = value }

    /** Tentativas falhas seguidas do PIN parental (GLOBAL, do aparelho). */
    var parentalPinFailures: Int
        get() = prefs.getInt("parental_pin_failures_v1", 0)
        set(value) { prefs.edit().putInt("parental_pin_failures_v1", value.coerceAtLeast(0)).apply() }

    /** Até quando o PIN parental fica travado, em epoch ms (GLOBAL, 0 = livre). */
    var parentalLockoutUntilMs: Long
        get() = prefs.getLong("parental_lockout_until_v1", 0L)
        set(value) { prefs.edit().putLong("parental_lockout_until_v1", value.coerceAtLeast(0L)).apply() }

    /** PIN parental travado agora? (5 falhas seguidas = 5 minutos.) */
    val isParentalLockedOut: Boolean get() = System.currentTimeMillis() < parentalLockoutUntilMs

    /**
     * Registra uma falha do PIN parental. Na 5ª seguida, trava por 5
     * minutos e zera o contador. Devolve true quando travou agora.
     */
    fun recordParentalPinFailure(): Boolean {
        val n = parentalPinFailures + 1
        parentalPinFailures = n
        if (n >= 5) {
            parentalLockoutUntilMs = System.currentTimeMillis() + 5 * 60_000L
            parentalPinFailures = 0
            return true
        }
        return false
    }

    /** PIN parental certo: zera as falhas seguidas. */
    fun resetParentalPinFailures() { parentalPinFailures = 0 }

    private val _blockedGenresFlow = MutableStateFlow(readStringList("blocked_genres_v1").mapNotNull { it.toIntOrNull() }.toSet())
    /** Gêneros bloqueados no perfil ativo (ids TMDB), que avisam quem observa. */
    val blockedGenresFlow: StateFlow<Set<Int>> = _blockedGenresFlow.asStateFlow()

    /** Gêneros bloqueados no perfil ativo (ids TMDB). Vazio = nada bloqueado. */
    var blockedGenres: Set<Int>
        get() = readStringList("blocked_genres_v1").mapNotNull { it.toIntOrNull() }.toSet()
        set(value) { writeStringList("blocked_genres_v1", value.map { it.toString() }); _blockedGenresFlow.value = value }

    private val _droppedSeriesFlow = MutableStateFlow(readStringList("dropped_series_v1").mapNotNull { it.toIntOrNull() }.toSet())
    /** Séries abandonadas no perfil ativo, que avisam quem observa. */
    val droppedSeriesFlow: StateFlow<Set<Int>> = _droppedSeriesFlow.asStateFlow()

    /** Séries abandonadas no perfil ativo (tmdbId). Abandonada some do Continuar e do calendário. */
    var droppedSeries: Set<Int>
        get() = readStringList("dropped_series_v1").mapNotNull { it.toIntOrNull() }.toSet()
        set(value) { writeStringList("dropped_series_v1", value.map { it.toString() }); _droppedSeriesFlow.value = value }

    /** Marca uma série como abandonada (some do Continuar e do calendário). */
    fun dropSeries(tmdbId: Int) { droppedSeries = droppedSeries + tmdbId }

    /** Tira uma série do abandono. */
    fun undropSeries(tmdbId: Int) { droppedSeries = droppedSeries - tmdbId }

    /** A série está abandonada neste perfil? */
    fun isSeriesDropped(tmdbId: Int): Boolean = tmdbId in droppedSeries

    // Lote v1.47.3 — Calendário de lançamentos: avisos MANUAIS de estreia,
    // pedidos no detalhe do título (botão só aparece quando ele ainda vai
    // lançar). Formato "MOVIE:123" / "SERIES:456" — o resto (título, pôster,
    // data) vem do detalhe no TMDB quando o calendário carrega, então aqui
    // só o id + tipo bastam. Por perfil (SCOPED_KEYS).
    private val _calendarManualFlow = MutableStateFlow(readStringList("calendar_manual_v1").toSet())

    /** Avisos manuais do calendário no perfil ativo. */
    val calendarManualFlow: StateFlow<Set<String>> = _calendarManualFlow.asStateFlow()

    var calendarManual: Set<String>
        get() = readStringList("calendar_manual_v1").toSet()
        set(value) { writeStringList("calendar_manual_v1", value.toList()); _calendarManualFlow.value = value }

    /** Marca "avisar estreia" no calendário ("MOVIE:123" / "SERIES:456"). */
    fun addCalendarManual(key: String) { calendarManual = calendarManual + key }

    /** Tira o aviso de estreia do calendário. */
    fun removeCalendarManual(key: String) { calendarManual = calendarManual - key }

    /** O título tem aviso manual de estreia neste perfil? */
    fun isCalendarManual(key: String): Boolean = key in calendarManual

    private val _watchedElsewhereFlow = MutableStateFlow(readStringList("watched_elsewhere_v1").mapNotNull { it.toIntOrNull() }.toSet())
    /** Títulos assistidos em outro lugar no perfil ativo, que avisam quem observa. */
    val watchedElsewhereFlow: StateFlow<Set<Int>> = _watchedElsewhereFlow.asStateFlow()

    /**
     * Títulos que a sincronia (Trakt/Simkl) marcou como vistos fora daqui
     * (tmdbId). O detalhe mostra o selo "Assistido em outro lugar"; dar
     * play no título limpa a marca.
     */
    var watchedElsewhere: Set<Int>
        get() = readStringList("watched_elsewhere_v1").mapNotNull { it.toIntOrNull() }.toSet()
        set(value) { writeStringList("watched_elsewhere_v1", value.map { it.toString() }); _watchedElsewhereFlow.value = value }

    /** Marca um título como assistido em outro lugar. */
    fun markWatchedElsewhere(tmdbId: Int) { watchedElsewhere = watchedElsewhere + tmdbId }

    /** Limpa a marca de assistido em outro lugar (ao dar play no título). */
    fun clearWatchedElsewhere(tmdbId: Int) { watchedElsewhere = watchedElsewhere - tmdbId }

    /** O título foi assistido em outro lugar (pela sincronia)? */
    fun isWatchedElsewhere(tmdbId: Int): Boolean = tmdbId in watchedElsewhere

    private val _myListOrderFlow = MutableStateFlow(
        (prefs.getString(sk("mylist_order_v1"), "recent") ?: "recent")
            .takeIf { it in setOf("recent", "name", "unwatched") } ?: "recent",
    )
    /** Ordenação da Minha Lista, que avisa quem observa. */
    val myListOrderFlow: StateFlow<String> = _myListOrderFlow.asStateFlow()

    /** Ordenação da Minha Lista ("recent" | "name" | "unwatched"). */
    var myListOrder: String
        get() = (prefs.getString(sk("mylist_order_v1"), "recent") ?: "recent")
            .takeIf { it in setOf("recent", "name", "unwatched") } ?: "recent"
        set(value) {
            val clean = value.takeIf { it in setOf("recent", "name", "unwatched") } ?: "recent"
            prefs.edit().putString(sk("mylist_order_v1"), clean).apply()
            _myListOrderFlow.value = clean
        }

    private val _simklSyncEnabledFlow = MutableStateFlow(prefs.getBoolean(sk("simkl_sync_v1"), true))
    /** Sync de 2 vias do Simkl ligado, que avisa quem observa. */
    val simklSyncEnabledFlow: StateFlow<Boolean> = _simklSyncEnabledFlow.asStateFlow()

    /** Sync de 2 vias do Simkl ligado (puxar assistidos + Minha Lista). */
    var simklSyncEnabled: Boolean
        get() = prefs.getBoolean(sk("simkl_sync_v1"), true)
        set(value) { prefs.edit().putBoolean(sk("simkl_sync_v1"), value).apply(); _simklSyncEnabledFlow.value = value }

    private val _simklLastPullMsFlow = MutableStateFlow(prefs.getLong(sk("simkl_last_pull_v1"), 0L))
    /** Último pull do Simkl, que avisa quem observa. */
    val simklLastPullMsFlow: StateFlow<Long> = _simklLastPullMsFlow.asStateFlow()

    /** Último pull do Simkl, em epoch ms (0 = nunca). */
    var simklLastPullMs: Long
        get() = prefs.getLong(sk("simkl_last_pull_v1"), 0L)
        set(value) { prefs.edit().putLong(sk("simkl_last_pull_v1"), value).apply(); _simklLastPullMsFlow.value = value }

    // ── Lote 25 (v1.35.0) — Frente D, item 11: vídeos grátis ────────────────
    private val _freeCatalogFlow = MutableStateFlow(prefs.getString(sk("pref_free_catalog_v1"), "ccc").orEmpty())
    /** Catálogo de vídeos grátis escolhido, que avisa quem observa. */
    val freeCatalogFlow: StateFlow<String> = _freeCatalogFlow.asStateFlow()

    /** Catálogo de vídeos grátis escolhido ("ccc", "blender" ou "peertube"). */
    var freeCatalog: String
        get() = prefs.getString(sk("pref_free_catalog_v1"), "ccc").orEmpty()
        set(value) { prefs.edit().putString(sk("pref_free_catalog_v1"), value).apply(); _freeCatalogFlow.value = value }

    // ── Lote 25 (v1.35.0) — Frente D, item 14: sincronia contínua ──────────
    private val _histContSyncEnabledFlow = MutableStateFlow(prefs.getBoolean(sk("hist_cont_sync_v1"), false))
    /** Sincronia contínua do histórico ligada, que avisa quem observa. */
    val histContSyncEnabledFlow: StateFlow<Boolean> = _histContSyncEnabledFlow.asStateFlow()

    /** Sincronia contínua do histórico (Trakt/Simkl) ligada. Desligada por padrão. */
    var histContSyncEnabled: Boolean
        get() = prefs.getBoolean(sk("hist_cont_sync_v1"), false)
        set(value) { prefs.edit().putBoolean(sk("hist_cont_sync_v1"), value).apply(); _histContSyncEnabledFlow.value = value }

    private val _histContLastSyncMsFlow = MutableStateFlow(prefs.getLong(sk("hist_cont_last_sync_v1"), 0L))
    /** Último sync contínuo do histórico, que avisa quem observa. */
    val histContLastSyncMsFlow: StateFlow<Long> = _histContLastSyncMsFlow.asStateFlow()

    /** Último sync contínuo do histórico, em epoch ms (0 = nunca). */
    var histContLastSyncMs: Long
        get() = prefs.getLong(sk("hist_cont_last_sync_v1"), 0L)
        set(value) { prefs.edit().putLong(sk("hist_cont_last_sync_v1"), value).apply(); _histContLastSyncMsFlow.value = value }

    private val _forcedSubsAuto = MutableStateFlow(prefs.getBoolean(sk("pref_forced_subs"), true))
    /** Legenda forçada automática ligada, que avisa quem observa. */
    val forcedSubsAutoFlow: StateFlow<Boolean> = _forcedSubsAuto.asStateFlow()

    /**
     * Legenda forçada automática (JOTV 1.0.22 §4.4): ligada por padrão.
     * Quando a legenda completa não liga, entra sozinha a faixa forçada
     * (só as falas em outro idioma); nunca toma o lugar da completa.
     */
    var forcedSubsAuto: Boolean
        get() = _forcedSubsAuto.value
        set(value) { prefs.edit().putBoolean(sk("pref_forced_subs"), value).apply(); _forcedSubsAuto.value = value }

    private val _continuousSync = MutableStateFlow(prefs.getBoolean("pref_continuous_sync_v1", false))
    /** Sync contínuo p/ o Drive ligado, que avisa quem observa. */
    val continuousSyncEnabledFlow: StateFlow<Boolean> = _continuousSync.asStateFlow()

    /**
     * Sync contínuo (GLOBAL, do aparelho): com o Drive configurado, sobe o
     * backup sozinho de tempos em tempos e na abertura, sem esperar o
     * botão manual. DESLIGADO por padrão.
     */
    var continuousSyncEnabled: Boolean
        get() = _continuousSync.value
        set(value) { prefs.edit().putBoolean("pref_continuous_sync_v1", value).apply(); _continuousSync.value = value }

    private val _continuousSyncLastMsFlow = MutableStateFlow(prefs.getLong("continuous_sync_last_v1", 0L))
    /** Último sync contínuo, que avisa quem observa. */
    val continuousSyncLastMsFlow: StateFlow<Long> = _continuousSyncLastMsFlow.asStateFlow()

    /** Último sync contínuo, em epoch ms (0 = nunca). GLOBAL. */
    var continuousSyncLastMs: Long
        get() = prefs.getLong("continuous_sync_last_v1", 0L)
        set(value) { prefs.edit().putLong("continuous_sync_last_v1", value).apply(); _continuousSyncLastMsFlow.value = value }
}
