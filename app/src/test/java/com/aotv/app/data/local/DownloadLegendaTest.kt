package com.aotv.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * CinemaOS 10 (lote v1.54.0) — migração 7→8 (legenda do download) e escolha
 * da legenda do download. Mesmo padrão do ProfileDataTest: o SQL da migração
 * roda num SQLite de verdade (jdbc:sqlite::memory:), sobre o CREATE da
 * versão 7 copiado do AppDatabase_Impl gerado pelo Room.
 */
class DownloadLegendaTest {

    @Test
    fun escolherLegendaPrefereOIdiomaDoPerfilDepoisAFamiliaDepoisOPrimeiro() {
        val pob = com.aotv.app.data.remote.ExternalSub("u1", "pob", "Português (Brasil)")
        val por = com.aotv.app.data.remote.ExternalSub("u2", "por", "Português (Portugal)")
        val eng = com.aotv.app.data.remote.ExternalSub("u3", "eng", "English")
        val spa = com.aotv.app.data.remote.ExternalSub("u4", "spa", "Español")
        val E = com.aotv.app.data.repository.DownloadRepository.Companion::escolherLegenda

        // Código exato do perfil vence, mesmo fora de ordem (o serviço já
        // entrega ordenada, mas a regra não depende disso).
        assertEquals(pob, E(listOf(eng, por, pob, spa), "pob"))
        // Sem o código exato: a MESMA FAMÍLIA serve ("pob" e "por" são pt).
        assertEquals(por, E(listOf(eng, por, spa), "pob"))
        assertEquals(pob, E(listOf(eng, pob, spa), "por"))
        // Sem nada do idioma: a primeira disponível (o porte diz "ou a
        // primeira disponível").
        assertEquals(eng, E(listOf(eng, spa), "pob"))
        // Idioma desconhecido ("zz" não existe em SubLangs): cai no primeiro.
        assertEquals(eng, E(listOf(eng, spa), "zz"))
        // Lista vazia = null (sem legenda disponível).
        assertEquals(null, E(emptyList(), "pob"))
    }

    // CREATE da versão 7, copiado do AppDatabase_Impl gerado pelo Room antes da mudança.
    private val v7Downloads =
        "CREATE TABLE IF NOT EXISTS `downloads` (`id` TEXT NOT NULL, `tmdbId` INTEGER NOT NULL, `type` TEXT NOT NULL, `title` TEXT NOT NULL, `posterUrl` TEXT NOT NULL, `sourceUrl` TEXT NOT NULL, `localUri` TEXT NOT NULL, `lastEpisode` TEXT NOT NULL, `downloadId` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"

    private fun mem(): Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql) }
    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            val n = rs.metaData.columnCount
            buildList { while (rs.next()) add((1..n).map { rs.getObject(it) }) }
        }
    }

    @Test
    fun migracao7Para8AcrescentaAs4ColunasDaLegendaSemPerderLinha() = mem().use { db ->
        db.exec(v7Downloads)
        db.exec("INSERT INTO downloads VALUES ('603:MOVIE:', 603, 'MOVIE', 'Matrix', 'p.jpg', 'http://x', 'file:///m.mp4', '', 9, 'done', 1)")
        db.exec("INSERT INTO downloads VALUES ('1399:SERIES:T1:E3', 1399, 'SERIES', 'GoT', 'g.jpg', 'http://y', '', 'T1:E3', 8, 'downloading', 2)")

        MIGRATION_7_8_SQL.forEach { db.exec(it) }

        // As linhas antigas continuam lá, com as colunas novas vazias (sem legenda).
        assertEquals(2, db.rows("SELECT * FROM downloads").size)
        assertEquals(
            listOf(listOf("", "", "", ""), listOf("", "", "", "")),
            db.rows("SELECT subtitleUrl, subtitleLang, subtitleLabel, subtitleLocalUri FROM downloads ORDER BY createdAt"),
        )
        // E a coluna nova aceita registro de legenda (o caminho do updateSubtitle).
        db.exec("UPDATE downloads SET subtitleLang = 'pob', subtitleLocalUri = 'file:///m.srt' WHERE id = '603:MOVIE:'")
        assertEquals(
            listOf(listOf("pob", "file:///m.srt")),
            db.rows("SELECT subtitleLang, subtitleLocalUri FROM downloads WHERE id = '603:MOVIE:'"),
        )
    }
}
