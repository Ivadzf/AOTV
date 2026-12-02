package com.aotv.app.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvLayoutTest {
    // TV_REM_SCALE 1.45 (rem maior na TV, item 2.1 pós-teste v1.52.0): a proporção
    // entre as resoluções continua igual.
    @Test fun proporcaoDaInterfaceIgualEmHdFullHdEQuatroK() {
        assertEquals(1280f / 120 * 1.45f, tvRem(1280, 720), .001f)
        assertEquals(23.2f, tvRem(1920, 1080), .001f)
        assertEquals(46.4f, tvRem(3840, 2160), .001f)
    }

    @Test fun telaLargaOuAltaRespeitaADimensaoMenor() {
        assertEquals(23.2f, tvRem(2560, 1080), .001f)
        assertEquals(23.2f, tvRem(1920, 1200), .001f)
        assertEquals(17.4f, tvRem(1440, 1080), .001f)
    }
}
