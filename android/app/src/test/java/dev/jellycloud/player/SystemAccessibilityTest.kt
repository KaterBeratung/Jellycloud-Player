package dev.jellycloud.player

import android.app.UiModeManager
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.junit4.createComposeRule
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Bedienungshilfen des Systems, waehrend die App laeuft (Apple 145.21, Plan-Apple-B147 U6): "Animationen entfernen" und "Kontrast" gelten
 * sofort. Bis 1.2.102 las das Design beide einmal; wer sie umschaltete und zurueckkam (Schnelleinstellung, geteilter Bildschirm), sah weiter den
 * Auftritt der Karten und das Schimmern bzw. die alten Farben, bis die App neu startete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val resolver = app.contentResolver

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    /** Stellt den Animationsfaktor wie das System: Wert schreiben, die Beobachter der Einstellung benachrichtigen. */
    private fun scale(value: Float) {
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, value)
        resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        settle()
    }

    private fun contrast(value: Float) {
        shadowOf(app.getSystemService(UiModeManager::class.java)).setContrast(value)
        settle()
    }

    @Test fun bewegungFolgtOhneNeustart() {
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var seen: Boolean? = null
        compose.setContent { JellycloudTheme { seen = LocalMotionReduced.current } }
        compose.waitForIdle()
        assertEquals("mit Animationen: volle Bewegung", false, seen)

        scale(0f)
        assertEquals("Animationen entfernt: zurueckgenommen, ohne Neustart", true, seen)
        scale(0.5f)
        assertEquals("halbes Tempo ist keine zurueckgenommene Bewegung", false, seen)
        scale(0f)
        assertEquals(true, seen)
        scale(1f)
        assertEquals("wieder eingeschaltet", false, seen)
    }

    @Test fun kontrastFolgtOhneNeustart() {
        contrast(0f)
        var seen: Boolean? = null
        compose.setContent { JellycloudTheme { seen = LocalTheme.current.increasedContrast } }
        compose.waitForIdle()
        assertEquals("Standard: gewoehnlicher Kontrast", false, seen)

        contrast(1f)
        assertEquals("hoch: erhoeht, ohne Neustart", true, seen)
        contrast(0.5f)
        assertEquals("mittel zaehlt als erhoeht", true, seen)
        contrast(0f)
        assertEquals("zurueck auf Standard", false, seen)
    }

    /** Wer das Design mit fester Angabe aufruft (Vorschau, Tests), bekommt sie, gleich was das System sagt. */
    @Test fun festeAngabeGilt() {
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        contrast(1f)
        var motion: Boolean? = null
        var high: Boolean? = null
        compose.setContent {
            JellycloudTheme(increasedContrast = false, motionReduced = false) {
                motion = LocalMotionReduced.current
                high = LocalTheme.current.increasedContrast
            }
        }
        compose.waitForIdle()
        assertEquals(false, motion)
        assertEquals(false, high)
    }
}
