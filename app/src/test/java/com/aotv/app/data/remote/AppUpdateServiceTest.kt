package com.aotv.app.data.remote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateServiceTest {

    private val base = "https://github.com/Ivadzf/AOTV/releases/download/v1.46.0/"
    private val hex = "a".repeat(64)

    private fun releaseJson(vararg assets: Pair<String, String>): JSONObject {
        val arr = JSONArray()
        assets.forEach { (name, url) ->
            arr.put(
                JSONObject()
                    .put("name", name)
                    .put("size", 123L)
                    .put("browser_download_url", url),
            )
        }
        return JSONObject()
            .put("tag_name", "v1.46.0")
            .put("name", "AOTV 1.46.0")
            .put("body", "SHA-256 (arm64-v8a): $hex")
            .put("assets", arr)
    }

    @Test
    fun `prefere o asset da ABI do aparelho e le o hash do corpo`() {
        val r = pickApkAsset(
            releaseJson(
                "AOTV-v1.46.0-universal.apk" to "${base}AOTV-v1.46.0-universal.apk",
                "AOTV-v1.46.0-arm64-v8a.apk" to "${base}AOTV-v1.46.0-arm64-v8a.apk",
            ),
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a"),
        )
        assertEquals("arm64-v8a", r?.abi)
        assertEquals(hex, r?.sha256)
    }

    @Test
    fun `sem asset da ABI cai no universal`() {
        val r = pickApkAsset(
            releaseJson(
                "AOTV-v1.46.0-universal.apk" to "${base}AOTV-v1.46.0-universal.apk",
                "AOTV-v1.46.0-arm64-v8a.apk" to "${base}AOTV-v1.46.0-arm64-v8a.apk",
            ),
            supportedAbis = arrayOf("x86"),
        )
        assertEquals("", r?.abi)
    }

    @Test
    fun `sem universal cai no primeiro asset apk da release`() {
        val r = pickApkAsset(
            releaseJson("AOTV-v1.46.0-armeabi-v7a.apk" to "${base}AOTV-v1.46.0-armeabi-v7a.apk"),
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertEquals("armeabi-v7a", r?.abi)
    }

    @Test
    fun `asset fora da release oficial nao vale`() {
        val r = pickApkAsset(
            releaseJson("AOTV-v1.46.0.apk" to "https://exemplo.com/AOTV-v1.46.0.apk"),
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertNull(r)
    }

    // ─── Canal de atualização (lote 10, CinemaOS item 5) ───

    private fun releaseListaJson(tag: String, prerelease: Boolean): JSONObject {
        val arr = JSONArray()
            .put(
                JSONObject()
                    .put("name", "AOTV-v$tag-universal.apk")
                    .put("size", 123L)
                    .put("browser_download_url", "${base.replace("v1.46.0", tag)}AOTV-v$tag-universal.apk"),
            )
        return JSONObject()
            .put("tag_name", tag)
            .put("name", "AOTV $tag")
            .put("prerelease", prerelease)
            .put("assets", arr)
    }

    @Test
    fun `canal estavel pula o pre-lancamento e pega a oficial mais nova`() {
        val lista = JSONArray()
            .put(releaseListaJson("v1.55.0-beta.1", prerelease = true))
            .put(releaseListaJson("v1.54.0", prerelease = false))
            .put(releaseListaJson("v1.53.0", prerelease = false))
        val releases = parseReleasesList(lista.toString(), arrayOf("arm64-v8a"))
        assertEquals(3, releases.size)
        assertEquals("v1.54.0", pickChannelRelease(releases, beta = false)?.tag)
    }

    @Test
    fun `canal beta aceita o pre-lancamento mais novo`() {
        val lista = JSONArray()
            .put(releaseListaJson("v1.55.0-beta.1", prerelease = true))
            .put(releaseListaJson("v1.54.0", prerelease = false))
        val releases = parseReleasesList(lista.toString(), arrayOf("arm64-v8a"))
        assertEquals("v1.55.0-beta.1", pickChannelRelease(releases, beta = true)?.tag)
    }

    @Test
    fun `lista so com pre-lancamento deixa o canal estavel sem release`() {
        val lista = JSONArray().put(releaseListaJson("v1.55.0-beta.1", prerelease = true))
        val releases = parseReleasesList(lista.toString(), arrayOf("arm64-v8a"))
        assertNull(pickChannelRelease(releases, beta = false))
        assertEquals("v1.55.0-beta.1", pickChannelRelease(releases, beta = true)?.tag)
    }

    @Test
    fun `release sem asset apk nao entra na lista`() {
        val semApk = JSONObject()
            .put("tag_name", "v1.52.0")
            .put("prerelease", false)
            .put("assets", JSONArray().put(JSONObject().put("name", "notas.txt").put("browser_download_url", "https://exemplo.com/notas.txt")))
        val lista = JSONArray()
            .put(releaseListaJson("v1.54.0", prerelease = false))
            .put(semApk)
        val releases = parseReleasesList(lista.toString(), arrayOf("arm64-v8a"))
        assertEquals(listOf("v1.54.0"), releases.map { it.tag })
    }

    @Test
    fun `corpo invalido da lista e lista vazia sem lancar`() {
        assertEquals(emptyList<AppRelease>(), parseReleasesList("", arrayOf("arm64-v8a")))
        assertEquals(emptyList<AppRelease>(), parseReleasesList("não é json", arrayOf("arm64-v8a")))
    }

    @Test
    fun `normalize do canal so aceita beta - resto e estavel`() {
        assertEquals("stable", UpdateChannels.normalize("stable"))
        assertEquals("beta", UpdateChannels.normalize("beta"))
        assertEquals("beta", UpdateChannels.normalize(" Beta "))
        assertEquals("stable", UpdateChannels.normalize(""))
        assertEquals("stable", UpdateChannels.normalize("qualquer coisa"))
        assertEquals(false, UpdateChannels.aceitaPrerelease("stable"))
        assertEquals(true, UpdateChannels.aceitaPrerelease("beta"))
    }
}
