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
}
