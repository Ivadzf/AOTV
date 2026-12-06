package com.aotv.app.data.live

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Índice SQLite do guia (Frente 1, item 1.5 — v1.52.0).
 *
 * Substitui o cache `epg.json` (JSONObject inteiro em memória) por consultas
 * por janela indexadas: a grade abre instantâneo mesmo numa lista enorme e
 * programas de até 48 h atrás continuam alcançáveis.
 *
 * Modelagem "feed + alias" (Frente 1, item 1.3): os programas ficam guardados
 * UMA vez por feed (a chave do guia — o tvg-id, ou o nome normalizado quando o
 * canal não tem id) e cada canal aponta para o feed dele via [ALIAS]. Variantes
 * HD/FHD/SD/LQ que partilham o guia apontam para o MESMO feed — o dado não é
 * duplicado nem no banco nem em memória.
 */
class EpgDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    fun window(channelId: String, fromMs: Long, toMs: Long): List<LiveProgram> {
        val feeds = feedsFor(channelId)
        if (feeds.isEmpty()) return emptyList()
        val out = ArrayList<LiveProgram>()
        feeds.forEach { feed ->
            readableDatabase.rawQuery(
                "SELECT start, stop, title, descr, image FROM $PROGRAMS WHERE feed=? AND stop>? AND start<? ORDER BY start",
                arrayOf(feed, fromMs.toString(), toMs.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    out += LiveProgram(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3) ?: "", c.getString(4) ?: "")
                }
            }
        }
        return out.sortedBy { it.start }.distinctBy { it.start }
    }

    /** Mapa canal → programas na janela — p/ popular o estado em memória. */
    fun all(now: Long, hoursBack: Int, daysAhead: Int): Map<String, List<LiveProgram>> {
        val from = now - hoursBack * 3_600_000L
        val to = now + daysAhead * 24 * 3_600_000L
        val out = HashMap<String, List<LiveProgram>>()
        readableDatabase.rawQuery("SELECT channel FROM $ALIAS", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = emptyList()
        }
        readableDatabase.rawQuery("SELECT DISTINCT feed FROM $PROGRAMS", null).use { c ->
            while (c.moveToNext()) out.putIfAbsent(c.getString(0), emptyList())
        }
        out.keys.toList().forEach { ch -> out[ch] = window(ch, from, to) }
        return out.filterValues { it.isNotEmpty() }
    }

    /** Substitui TUDO (refresh completo do guia). Aliases antigos fora. */
    fun replaceAll(feeds: Map<String, List<LiveProgram>>, alias: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(PROGRAMS, null, null)
            db.delete(ALIAS, null, null)
            insertAll(db, feeds, alias)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Grava/mescla o guia de UMA fonte curta (get_short_epg) sem tocar no resto. */
    fun putFeed(feed: String, programs: List<LiveProgram>, channels: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(PROGRAMS, "feed=?", arrayOf(feed))
            programs.forEach { p ->
                db.insertWithOnConflict(
                    PROGRAMS, null, ContentValues().apply {
                        put("feed", feed); put("start", p.start); put("stop", p.stop)
                        put("title", p.title); put("descr", p.desc); put("image", p.image)
                    }, SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            channels.forEach { ch ->
                db.insertWithOnConflict(ALIAS, null, ContentValues().apply {
                    put("channel", ch); put("feed", feed)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun meta(key: String): String? =
        readableDatabase.rawQuery("SELECT v FROM $META WHERE k=?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun putMeta(key: String, value: String) {
        writableDatabase.insertWithOnConflict(META, null, ContentValues().apply {
            put("k", key); put("v", value)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * FIDAL 7 (lote v1.54.0): fim da programação conhecida (maior `stop` do
     * banco). "Quando desatualizado" = o fim da janela chegando perto de agora.
     */
    fun maxStop(): Long =
        readableDatabase.rawQuery("SELECT MAX(stop) FROM $PROGRAMS", null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }

    fun isEmpty(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM $PROGRAMS LIMIT 1", null).use { !it.moveToFirst() }

    private fun insertAll(db: SQLiteDatabase, feeds: Map<String, List<LiveProgram>>, alias: Map<String, String>) {
        val pv = ContentValues()
        feeds.forEach { (feed, progs) ->
            progs.forEach { p ->
                pv.clear()
                pv.put("feed", feed); pv.put("start", p.start); pv.put("stop", p.stop)
                pv.put("title", p.title); pv.put("descr", p.desc); pv.put("image", p.image)
                db.insertWithOnConflict(PROGRAMS, null, pv, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        val av = ContentValues()
        alias.forEach { (ch, feed) ->
            av.clear()
            av.put("channel", ch); av.put("feed", feed)
            db.insertWithOnConflict(ALIAS, null, av, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** Feeds que alimentam um canal: o próprio id (legado) + os apontados em [ALIAS]. */
    private fun feedsFor(channelId: String): List<String> {
        val out = mutableListOf(channelId)
        readableDatabase.rawQuery("SELECT feed FROM $ALIAS WHERE channel=?", arrayOf(channelId)).use { c ->
            while (c.moveToNext()) {
                val f = c.getString(0)
                if (f !in out) out += f
            }
        }
        return out
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $PROGRAMS (feed TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, title TEXT NOT NULL, descr TEXT NOT NULL DEFAULT '', image TEXT NOT NULL DEFAULT '', PRIMARY KEY (feed, start))")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epg_window ON $PROGRAMS (feed, start, stop)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $ALIAS (channel TEXT PRIMARY KEY, feed TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $META (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    companion object {
        private const val DB_NAME = "epg_index.db"
        private const val DB_VERSION = 1
        private const val PROGRAMS = "programs"
        private const val ALIAS = "alias"
        private const val META = "meta"
    }
}
