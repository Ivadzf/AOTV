package com.aotv.app.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvLayoutTest {
    // TV_REM_SCALE 1.25 (rem maior na TV): a proporção entre as resoluções continua igual.
    @Test fun proporcaoDaInterfaceIgualEmHdFullHdEQuatroK() {
        assertEquals(1280f / 120 * 1.25f, tvRem(1280, 720), .001f)
        assertEquals(20f, tvRem(1920, 1080), .001f)
        assertEquals(40f, tvRem(3840, 2160), .001f)
    }

    @Test fun telaLargaOuAltaRespeitaADimensaoMenor() {
        assertEquals(20f, tvRem(2560, 1080), .001f)
        assertEquals(20f, tvRem(1920, 1200), .001f)
        assertEquals(15f, tvRem(1440, 1080), .001f)
    }
}
