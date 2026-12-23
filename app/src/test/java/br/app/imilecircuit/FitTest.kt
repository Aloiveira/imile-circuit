package br.app.imilecircuit

import org.junit.Assert.*
import org.junit.Test

class FitTest {
    @Test fun celularContinuaComoEra() {
        for (w in listOf(320, 360, 392, 411, 480)) {
            assertFalse(Fit.isTablet(w)); assertFalse(Fit.isWide(w, 915))      // celular deitado não vira tablet
            assertEquals(16, Fit.side(w, Fit.PAGE, 16)); assertEquals(20, Fit.side(w, 600, 20)); assertEquals(0, Fit.side(w, Fit.PAGE, 0))
        }
    }
    @Test fun tabletEmPeFicaNoMeio() {
        assertTrue(Fit.isTablet(600)); assertTrue(Fit.isTablet(800)); assertFalse(Fit.isWide(800, 800)); assertFalse(Fit.isWide(600, 600))
        assertEquals(40, Fit.side(800, Fit.PAGE, 16)); assertEquals(16, Fit.side(600, Fit.PAGE, 16))
    }
    @Test fun tabletDeitadoTemDuasColunas() {
        assertTrue(Fit.isWide(800, 1280)); assertTrue(Fit.isWide(600, 960)); assertTrue(Fit.isWide(1024, 1024)); assertFalse(Fit.isWide(800, 640))      // meia tela
    }
}
