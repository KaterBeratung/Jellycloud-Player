package dev.jellycloud.player

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Sprungknoepfe des Players (Apple Build 146.3, `JumpTurn`): je Druck dreht der Pfeil einmal in Pfeilrichtung, die Zahl bleibt stehen; ein zweiter Druck
 * waehrend der Drehung haengt eine weitere an; ohne Animationen des Systems dreht nichts, der Pfeil blendet kurz ab. Dieselben Faelle wie das Szenario
 * `player-jump` unter Windows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlayerJumpTest {
    private class FakeHost : PlayerHost {
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
    }

    private fun open(): ActivityController<PlayerActivity> {
        PlayerActivity.setHost(FakeHost())
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "") // kein Server: der Steuerkanal bleibt zu
            putString("lang", "de")
        }
        return Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup()
    }

    @After fun clear() {
        PlayerActivity.setHost(null)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Steuerung bereit und eingeblendet (ohne echte Quelle, die Wiedergabe selbst spielt hier keine Rolle). */
    private fun controls(a: PlayerActivity): View {
        PlayerActivity::class.java.getDeclaredField("loading").apply { isAccessible = true }.setBoolean(a, false)
        val c = PlayerActivity::class.java.getDeclaredField("controls").apply { isAccessible = true }.get(a) as View
        c.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(c, true)
        c.javaClass.getDeclaredMethod("show").apply { isAccessible = true }.invoke(c)
        idle(400)
        return c
    }

    /** Ein Sprungknopf (ueber seine Beschriftung fuer Bedienungshilfen) mit Pfeil und Zahl. */
    private class Step(val button: ViewGroup) {
        val arrow = (0 until button.childCount).map(button::getChildAt).filterIsInstance<ImageView>().single()
        val number = (0 until button.childCount).map(button::getChildAt).filterIsInstance<TextView>().single()
    }

    private fun step(c: View, label: String): Step {
        val found = ArrayList<View>()
        c.findViewsWithText(found, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return Step(found.single() as ViewGroup)
    }

    /**
     * Der Winkel des Pfeils in jedem Bildtakt. Robolectric laesst eine Animation in einem Zug ablaufen (die Uhr laeuft dabei mit); mitten hinein sieht
     * nur ein Zuhoerer am Animator des Pfeils. `each` laeuft nach jedem Takt.
     */
    private fun frames(step: Step, each: (Float) -> Unit = {}): List<Float> {
        val out = mutableListOf<Float>()
        step.arrow.animate().setUpdateListener {
            out += step.arrow.rotation
            each(step.arrow.rotation)
        }
        return out
    }

    @Test fun zurueckDrehtEinmalGegenDenUhrzeigersinnUndDieZahlSteht() {
        val controller = open()
        val back = step(controls(controller.get()), "10 Sekunden zurück")
        assertEquals(0f, back.arrow.rotation, 0f)
        assertEquals("10", back.number.text.toString())
        val numbers = mutableListOf<Float>()
        var restAt = 0L
        val seen = frames(back) {
            numbers += back.number.rotation
            restAt = SystemClock.uptimeMillis()
        }
        val t0 = SystemClock.uptimeMillis()
        back.button.performClick()
        idle(1000)
        assertEquals(-360f, back.arrow.rotation, 0f)
        assertTrue("Zwischenwerte: $seen", seen.count { it < -5f && it > -355f } >= 5)
        assertTrue("laeuft nur gegen den Uhrzeigersinn: $seen", seen.zipWithNext().all { (a, b) -> b <= a + 0.01f })
        assertTrue("die Zahl dreht in keinem Takt mit", numbers.isNotEmpty() && numbers.all { it == 0f })
        assertEquals("eine Drehung dauert 480 ms", 480f, (restAt - t0).toFloat(), 40f)
        controller.pause().stop().destroy()
    }

    @Test fun vorDrehtMitDemUhrzeigersinnUndDerAndereKnopfSteht() {
        val controller = open()
        val c = controls(controller.get())
        val forward = step(c, "10 Sekunden vor")
        val back = step(c, "10 Sekunden zurück")
        assertEquals("der Pfeil fuer vor ist gespiegelt", -1f, forward.arrow.scaleX, 0f)
        val seen = frames(forward)
        forward.button.performClick()
        idle(1000)
        assertEquals(360f, forward.arrow.rotation, 0f)
        assertTrue("Zwischenwerte: $seen", seen.count { it > 5f && it < 355f } >= 5)
        assertTrue("laeuft nur mit dem Uhrzeigersinn: $seen", seen.zipWithNext().all { (a, b) -> b >= a - 0.01f })
        assertEquals(0f, back.arrow.rotation, 0f)
        controller.pause().stop().destroy()
    }

    @Test fun einZweiterDruckHaengtEineDrehungAn() {
        val controller = open()
        val back = step(controls(controller.get()), "10 Sekunden zurück")
        var again = true
        // Mitten in der ersten Drehung (nach einem Drittel) noch einmal druecken, wie ein Finger zwischen zwei Bildtakten
        val seen = frames(back) { angle ->
            if (again && angle < -120f) {
                again = false
                back.arrow.post { back.button.performClick() }
            }
        }
        back.button.performClick()
        idle(2000)
        assertEquals(-720f, back.arrow.rotation, 0f)
        assertTrue("der zweite Druck kam mitten in der Drehung", !again && seen.any { it < -120f && it > -360f })
        assertTrue("der Winkel laeuft nie zurueck: $seen", seen.zipWithNext().all { (a, b) -> b <= a + 0.01f })
        controller.pause().stop().destroy()
    }

    @Test fun ohneAnimationenDrehtNichtsUndDerPfeilBlendetKurzAb() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val controller = open()
        val back = step(controls(controller.get()), "10 Sekunden zurück")
        back.button.performClick()
        assertEquals(0f, back.arrow.rotation, 0f)
        assertEquals(0.35f, back.arrow.alpha, 0f)
        idle(100)
        back.button.performClick() // noch einmal waehrend des Abblendens: die Frist beginnt neu
        idle(150)
        assertEquals(0.35f, back.arrow.alpha, 0f)
        idle(100)
        assertEquals(1f, back.arrow.alpha, 0f)
        assertEquals(0f, back.arrow.rotation, 0f)
        controller.pause().stop().destroy()
    }
}
