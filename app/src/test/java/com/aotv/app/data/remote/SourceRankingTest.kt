package com.aotv.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes das capacidades de vídeo granulares (v1.54.0, ref. CinemaOS
 * DeviceVideoCaps): o filtro de codec por NOME já existia (Lote 17) —
 * o novo confere o PERFIL (4K, 10-bit/HDR) quando o dado medido existe.
 * Caso-alvo: FrostStream · Prism de 2026-12-03 — HEVC 4K HDR que o decoder
 * de hardware recusou no configure() (NO_EXCEEDS_CAPABILITIES) mas o filtro
 * antigo deixava passar (o aparelho "tem HEVC").
 */
class SourceRankingTest {

    private val aparelhoHevcSo1080 = DeviceVideoCaps(
        maxDisplayHeight = 1088, hevc = true, hevc4k = false, hevc10bit = false,
        av1 = false, av14k = false, h2644k = false, h264 = true,
    )

    private val aparelhoCompleto = DeviceVideoCaps(
        maxDisplayHeight = 4352, hevc = true, hevc4k = true, hevc10bit = true,
        av1 = true, av14k = true, h2644k = true, h264 = true,
    )

    @Test
    fun filtroAntigoContinuaValendo() {
        val suporta = setOf("HEVC", "H264")
        // Codec ausente: esconde (regra antiga, Lote 17).
        assertFalse(isPlayableOnDevice("Filme.2024.2160p.AV1", suporta))
        // Sem codec citado: assume que toca.
        assertTrue(isPlayableOnDevice("Filme.2024.1080p.WEB-DL", suporta))
        // Sem dado medido (caps null): só o nome do codec decide.
        assertTrue(isPlayableOnDevice("Filme.2024.2160p.HEVC.HDR", suporta, caps = null))
        // Set vazio = sem dado: não esconde nada.
        assertTrue(isPlayableOnDevice("Filme.2160p.AV1", emptySet(), aparelhoCompleto))
    }

    @Test
    fun hevc4kSemNivel4kEEscondido() {
        val suporta = setOf("HEVC", "H264")
        // O caso Prism: HEVC 4K HDR num aparelho cujo HEVC só chega a 1080p.
        assertFalse(isPlayableOnDevice("FrostStream Prism 2160p HEVC HDR", suporta, aparelhoHevcSo1080))
        assertFalse(isPlayableOnDevice("Filme.2024.4K.HEVC", suporta, aparelhoHevcSo1080))
        // Mesmo rótulo no aparelho completo: passa.
        assertTrue(isPlayableOnDevice("FrostStream Prism 2160p HEVC HDR", suporta, aparelhoCompleto))
        // HEVC 1080p no aparelho fraco: passa (o problema é só 4K).
        assertTrue(isPlayableOnDevice("Filme.2024.1080p.HEVC", suporta, aparelhoHevcSo1080))
    }

    @Test
    fun hevc10bitSemMain10EEscondido() {
        val suporta = setOf("HEVC", "H264")
        val semMain10 = aparelhoHevcSo1080.copy(hevc4k = false)
        // Rótulos que denunciam 10-bit de formas diferentes — todos recusados.
        assertFalse(isPlayableOnDevice("Filme.2160p.HEVC.10bit", suporta, semMain10))
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.HDR", suporta, semMain10))
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.DV", suporta, semMain10))
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.Dolby Vision", suporta, semMain10))
        // 1080p SDR (sem 10-bit citado): passa.
        assertTrue(isPlayableOnDevice("Filme.1080p.HEVC", suporta, semMain10))
    }

    @Test
    fun h264EOutrosCodecs() {
        val suporta = setOf("H264", "AV1")
        val fraco = aparelhoHevcSo1080.copy(hevc = false)
        // H264 4K em aparelho sem h2644k nem display 4K: recusado.
        assertFalse(isPlayableOnDevice("Filme.2160p.x264", suporta, fraco))
        // AV1 4K sem av14k: recusado (av1 decoder existe, o 4K não).
        val comAv1 = fraco.copy(av1 = true)
        assertFalse(isPlayableOnDevice("Filme.2160p.AV1", suporta, comAv1))
        assertTrue(isPlayableOnDevice("Filme.1080p.AV1", suporta, comAv1))
    }

    @Test
    fun rankSourcesAplicaOFiltroGranular() {
        val caps = aparelhoHevcSo1080
        val mk: (Int, String) -> SourceFacts = { i, label ->
            SourceFacts(url = "http://f/$i", addon = "a", label = label, labelRank = qualityRankOf(label))
        }
        val facts = listOf(mk(0, "Filme.2160p.HEVC.HDR"), mk(1, "Filme.1080p.HEVC"))
        val r = rankSources(
            facts = facts,
            hideUnplayable = true,
            supportedCodecs = setOf("HEVC"),
            videoCaps = caps,
        )
        // A 4K HDR (o caso Prism) sai da lista; a 1080p fica e vira #1.
        assertEquals(1, r.size)
        assertEquals("Filme.1080p.HEVC", r[0].fact.label)
        assertEquals(1, r[0].rank)
    }

    @Test
    fun rankSourcesSemCapsNaoEsconde() {
        val mk: (Int, String) -> SourceFacts = { i, label ->
            SourceFacts(url = "http://f/$i", addon = "a", label = label, labelRank = qualityRankOf(label))
        }
        val facts = listOf(mk(0, "Filme.2160p.HEVC.HDR"), mk(1, "Filme.1080p.HEVC"))
        val r = rankSources(facts = facts, hideUnplayable = true, supportedCodecs = setOf("HEVC"))
        assertEquals(2, r.size)
    }

    @Test
    fun h264QuatroKSemNivel4kEEscondido() {
        val suporta = setOf("H264")
        // Review (v1.54.0, correção 2): maxDisplayHeight 4352 vem de OUTRO
        // decoder (HEVC 8K, p. ex.) — o gate antigo nunca esconderia um
        // H264 4K neste aparelho. Com o campo h264, o AVC 4K sai mesmo
        // com o display chegando a 4K.
        val avcSo1080 = DeviceVideoCaps(
            maxDisplayHeight = 4352, hevc = true, hevc4k = true, hevc10bit = true,
            av1 = false, av14k = false, h2644k = false, h264 = true,
        )
        assertFalse(isPlayableOnDevice("Filme.2160p.x264", suporta, avcSo1080))
        // H264 1080p no mesmo aparelho: passa.
        assertTrue(isPlayableOnDevice("Filme.1080p.x264", suporta, avcSo1080))
        // Sem decoder AVC (h264 = false): a regra granular não age — o
        // filtro por nome já cobre o caso (H264 fora do suporte).
        val semAvc = avcSo1080.copy(h264 = false)
        assertTrue(isPlayableOnDevice("Filme.2160p.x264", suporta, semAvc))
    }

    @Test
    fun rotulosHlgEBt2020DenunciamDezBit() {
        val suporta = setOf("HEVC")
        val semMain10 = aparelhoHevcSo1080.copy(hevc4k = false)
        // Review (v1.54.0, correção 5): HLG e BT.2020 também são 10-bit em
        // HEVC — antes escapavam do regex e a fonte quebraria no
        // configure() (o mesmo bug do Prism, noutro rótulo).
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.HLG", suporta, semMain10))
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.BT2020", suporta, semMain10))
        assertFalse(isPlayableOnDevice("Filme.1080p.HEVC.BT.2020", suporta, semMain10))
        // SDR (sem 10-bit citado): passa.
        assertTrue(isPlayableOnDevice("Filme.1080p.HEVC", suporta, semMain10))
    }
}
