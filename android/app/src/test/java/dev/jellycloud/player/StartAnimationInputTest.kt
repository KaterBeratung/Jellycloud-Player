package dev.jellycloud.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import dev.jellycloud.player.app.StartAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Eingaben und Startanimation (Apple Build 147, F2: was erscheint, nimmt Eingaben vom ersten Bild an). Solange die Animation die Oberflaeche verdeckt,
 * ueberspringt ein Tipp sie und trifft die Seite nicht; sobald die Oberflaeche einblendet (ab 1,95 s, reduziert ab 45 % davon) oder nach dem
 * Ueberspringen, trifft jeder Tipp die Seite, und die Animation laeuft ungestoert zu Ende. Bis 1.2.99 nahm die Ebene bis zu ihrem Ende jeden Tipp als
 * "Ueberspringen". Die Seite ist hier eine Flaeche, die Tipps zaehlt.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-port-night-xxhdpi")
class StartAnimationInputTest {
    @get:Rule val rule = createComposeRule()

    private var taps = 0
    private var done by mutableStateOf(false) // wie RootView: danach ist die Ebene fort
    private var shown = 0f

    private fun start(reduced: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().clickable { taps++ })
                if (!done) StartAnimation(ready = true, reduced = reduced, reveal = { shown = it }) { done = true }
            }
        }
    }

    private fun tap() = rule.onRoot().performTouchInput { click(center) }
    private fun after(ms: Long) = rule.mainClock.advanceTimeBy(ms)

    @Test fun verdecktUeberspringtEinTippUndTrifftDieSeiteNicht() {
        start()
        after(1000)
        assertEquals("noch verdeckt", 0f, shown, 0f)
        tap()
        after(100)
        assertEquals("der Tipp gehoert dem Vorspann", 0, taps)
        assertEquals("die Oberflaeche kommt sofort", 1f, shown, 0f)
        assertFalse("blendet noch aus", done)
        // Waehrend der Vorspann ausblendet (0,26 s), gehoert der naechste Tipp schon der Seite
        tap()
        after(100)
        assertEquals(1, taps)
        after(400)
        assertTrue(done)
    }

    @Test fun abDemEinblendenTrifftJederTippDieSeite() {
        start()
        after(1900)
        assertEquals("kurz vor dem Einblenden", 0f, shown, 0f)
        after(150) // 2,05 s: die Oberflaeche blendet ein, der Vorspann liegt noch darueber
        assertTrue("blendet ein: $shown", shown > 0f && shown < 1f)
        tap()
        after(50)
        assertEquals("der Tipp trifft die Seite", 1, taps)
        assertTrue("die Animation laeuft weiter, nicht uebersprungen: $shown", shown < 1f && !done)
        tap()
        after(50)
        assertEquals(2, taps)
        after(900)
        assertTrue(done)
        assertEquals(1f, shown, 0f)
    }

    @Test fun reduziertBeginntDasEinblendenFrueher() {
        start(reduced = true)
        after(700) // 45 % der Zeit: das Einblenden beginnt bei 0,88 s
        tap()
        after(100)
        assertEquals("noch verdeckt: ueberspringen", 0, taps)
        after(400)
        assertTrue(done)
    }

    @Test fun reduziertTrifftAbDemEinblendenDieSeite() {
        start(reduced = true)
        after(980)
        assertTrue("blendet ein: $shown", shown > 0f && shown < 1f)
        tap()
        after(50)
        assertEquals(1, taps)
        assertFalse(done)
        after(500)
        assertTrue(done)
    }
}
