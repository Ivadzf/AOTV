package com.aotv.app.data.sports

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Frente 2 (item 2.2, v1.52.0) — TheSportsDB como SEGUNDA fonte de jogos e
 * de emissoras da partida:
 *
 * - `eventsday.php?d=<data>` — jogos do dia (fora das 85 ligas da ESPN, o
 *   placar da ESPN não chega neles);
 * - `eventstv.php?id=<idEvent>` — grade de TV da partida (`strChannel`,
 *   `strCountry`, `strTimeStamp`), que vira candidato de canal na folha do
 *   jogo (item 2.3).
 *
 * REGRAS DURAS respeitadas:
 * - A chave é PREMIUM (`eventstv` não existe na chave gratuita) e é DO
 *   USUÁRIO, colada em Configurações → Esportes (`sports_thesportsdb_key`).
 *   NADA é embutido no app; sem chave, a fonte fica desligada e o app se
 *   comporta exatamente como antes.
 * - Nada é inventado: jogo sem `strTimestamp` (data/hora) não entra na
 *   lista (o dia sozinho não basta p/ ordenar e p/ a janela da partida);
 *   emissora só entra se a API devolveu o nome.
 *
 * Cache em arquivo (mesmo padrão de [EspnSportsRepository]) — internet
 * lenta não refaz a mesma chamada duas vezes.
 */

/** Um jogo do eventsday. [status] usa o mesmo enum do placar da ESPN. */
data class TsdbEvent(
    val idEvent: String,
    val name: String,
    val sport: String,
    val league: String,
    val dateMs: Long,
    val homeTeam: String,
    val awayTeam: String,
    val homeLogo: String,
    val awayLogo: String,
    val homeScore: Int?,
    val awayScore: Int?,
    val status: GameStatus,
)

/** Uma linha da grade de TV de uma partida (eventstv). */
data class TsdbListing(
    val channel: String,
    val country: String,
    val timestampMs: Long?,
)

class TheSportsDb @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val dir = File(context.filesDir, "sports").apply { mkdirs() }
    private val client: OkHttpClient = com.aotv.app.data.remote.AppDns.mediaClient.newBuilder()
        .callTimeout(30, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    /** Jogos do dia: atualiza rápido (placar ao vivo da fonte é secundário). */
    private val dayTtlMs = 15 * 60 * 1000L
    /** Grade de TV da partida: muda pouco — 6 h de cache. */
    private val tvTtlMs = 6 * 60 * 60 * 1000L

    private fun get(url: String): String? = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android) AOTV")
            .header("Accept", "application/json").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun readCache(name: String, ttlMs: Long): String? = runCatching {
        val f = File(dir, name)
        if (!f.exists()) return null
        val text = f.readText()
        if (text.isBlank()) return null
        if (System.currentTimeMillis() - f.lastModified() > ttlMs) return null
        text
    }.getOrNull()

    private fun readCacheStale(name: String): String? = runCatching {
        val f = File(dir, name)
        if (!f.exists()) return null
        f.readText().takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun writeCache(name: String, text: String) = runCatching {
        File(dir, name).writeText(text)
    }

    /** `2024-11-30 18:30:00` em UTC → ms (a API devolve UTC no strTimestamp). */
    private fun parseTimestampUtc(raw: String): Long? = runCatching {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        fmt.parse(raw.trim())?.time
    }.getOrNull()

    /** Status textual da fonte → o enum da aba (default: agendado). */
    private fun statusOf(raw: String): GameStatus = when (raw.trim().lowercase(Locale.US)) {
        "match finished", "finished", "ft", "aet", "ap" -> GameStatus.FULL_TIME
        "ht" -> GameStatus.HALFTIME
        "1h", "2h", "et", "bt", "p", "live", "in play" -> GameStatus.LIVE
        else -> GameStatus.SCHEDULED
    }

    private fun parseEvents(json: String): List<TsdbEvent> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<TsdbEvent>()
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val id = e.optString("idEvent")
            val timestamp = e.optString("strTimestamp")
            if (id.isBlank() || timestamp.isBlank()) continue
            val dateMs = parseTimestampUtc(timestamp) ?: continue
            out += TsdbEvent(
                idEvent = id,
                name = e.optString("strEvent"),
                sport = e.optString("strSport"),
                league = e.optString("strLeague"),
                dateMs = dateMs,
                homeTeam = e.optString("strHomeTeam"),
                awayTeam = e.optString("strAwayTeam"),
                homeLogo = e.optString("strHomeTeamBadge"),
                awayLogo = e.optString("strAwayTeamBadge"),
                homeScore = e.optString("intHomeScore").toIntOrNull(),
                awayScore = e.optString("intAwayScore").toIntOrNull(),
                status = statusOf(e.optString("strStatus").ifBlank { "Not Started" }),
            )
        }
        return out
    }

    /**
     * Jogos de um esporte num dia. [tsdbSport] é o nome que a fonte usa
     * (`Soccer`, `American Football`, `Basketball`, `Ice Hockey`,
     * `Baseball`). Sem rede e sem cache → lista vazia (nunca inventado).
     */
    suspend fun eventsDay(key: String, tsdbSport: String, ymd: String): List<TsdbEvent> =
        withContext(Dispatchers.IO) {
            if (key.isBlank()) return@withContext emptyList()
            val name = "tsdb_day_${tsdbSport.lowercase(Locale.US).replace(' ', '_')}_$ymd.json"
            val json = readCache(name, dayTtlMs)
                ?: get("https://www.thesportsdb.com/api/v1/json/${key}/eventsday.php?d=$ymd&s=${tsdbSport.replace(" ", "%20")}")
                    ?.also { writeCache(name, it) }
                ?: readCacheStale(name)
                ?: return@withContext emptyList()
            parseEvents(json)
        }

    private fun parseTvListings(json: String): List<TsdbListing> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr: JSONArray? = root.optJSONArray("eventstv") ?: root.optJSONArray("tvs")
        if (arr == null) return emptyList()
        val out = ArrayList<TsdbListing>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val channel = o.optString("strChannel")
            if (channel.isBlank()) continue
            out += TsdbListing(
                channel = channel,
                country = o.optString("strCountry"),
                timestampMs = parseTimestampUtc(o.optString("strTimeStamp")),
            )
        }
        return out
    }

    /** Grade de TV de uma partida (nomes de emissoras, sem inventar). */
    suspend fun eventTv(key: String, idEvent: String): List<TsdbListing> =
        withContext(Dispatchers.IO) {
            if (key.isBlank() || idEvent.isBlank()) return@withContext emptyList()
            val name = "tsdb_tv_$idEvent.json"
            val json = readCache(name, tvTtlMs)
                ?: get("https://www.thesportsdb.com/api/v1/json/${key}/eventstv.php?id=$idEvent")
                    ?.also { writeCache(name, it) }
                ?: readCacheStale(name)
                ?: return@withContext emptyList()
            parseTvListings(json)
        }
}
