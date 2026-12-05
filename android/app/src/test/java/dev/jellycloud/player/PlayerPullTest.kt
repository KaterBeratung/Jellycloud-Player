package dev.jellycloud.player

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Herunterwischen schliesst den Player (Apple Build 112.8, `PlayerPullClose`): der Player haengt am Finger (kleiner, runde Ecken, Steuerung blendet
 * aus), weit genug schliesst er und gleitet hinaus, zu kurz federt er zurueck. Seitlich und beim Laden zieht nichts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlayerPullTest {
    private class FakeHost : PlayerHost {
        val finished = mutableListOf<Long>()
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) {
            finished += positionMs
        }
    }

    private val host = FakeHost()

    private fun open(): ActivityController<PlayerActivity> {
        PlayerActivity.setHost(host)
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "") // kein Server: der Steuerkanal bleibt zu
            putString("lang", "de")
        }
        return Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup()
    }

    @After fun clear() = PlayerActivity.setHost(null)

    private fun field(a: PlayerActivity, name: String): Any? = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)
    private fun controls(a: PlayerActivity) = field(a, "controls") as View
    private fun stage(a: PlayerActivity) = field(a, "stage") as FrameLayout
    private fun radius(a: PlayerActivity): Float {
        val corners = field(a, "corners")!!
        return corners.javaClass.getDeclaredMethod("radius").apply { isAccessible = true }.invoke(corners) as Float
    }

    /** Wie nach dem ersten Plan: Laden vorbei, Steuerung nimmt Eingaben an (ohne echte Quelle, die Wiedergabe selbst spielt hier keine Rolle). */
    private fun ready(a: PlayerActivity) {
        PlayerActivity::class.java.getDeclaredField("loading").apply { isAccessible = true }.setBoolean(a, false)
        val c = controls(a)
        c.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(c, true)
    }

    /** Ein Finger ueber die Punkte, je Schritt `stepMs` spaeter; der letzte Punkt ist das Loslassen. */
    private fun swipe(target: View, points: List<Pair<Float, Float>>, stepMs: Long = 16) {
        val down = SystemClock.uptimeMillis()
        points.forEachIndexed { i, (x, y) ->
            val action = when (i) {
                0 -> MotionEvent.ACTION_DOWN
                points.lastIndex -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val e = MotionEvent.obtain(down, down + i * stepMs, action, x, y, 0)
            target.dispatchTouchEvent(e)
            e.recycle()
        }
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun weitGenugSchliesstUndGleitetHinaus() {
        val controller = open()
        val a = controller.get()
        ready(a)
        val c = controls(a)
        val d = a.resources.displayMetrics.density
        // Bis 100 dp gezogen und dort gehalten: der Player haengt am Finger
        val down = SystemClock.uptimeMillis()
        fun ev(action: Int, t: Long, y: Float) = MotionEvent.obtain(down, down + t, action, 200f * d, y * d, 0).also { c.dispatchTouchEvent(it); it.recycle() }
        ev(MotionEvent.ACTION_DOWN, 0, 100f)
        ev(MotionEvent.ACTION_MOVE, 16, 120f) // Entscheidung nach 16 dp: ab hier gezaehlt
        ev(MotionEvent.ACTION_MOVE, 120, 220f)
        val s = stage(a)
        assertEquals(100f * d, s.translationY, 0.5f)
        assertEquals(1f - 100f / 500f * 0.18f, s.scaleX, 1e-4f)
        assertEquals(s.scaleX, s.scaleY, 0f)
        assertEquals("Ecken hoechstens 22 dp", 22f * d, radius(a), 0.01f)
        assertEquals("Steuerung ab 70 dp aus", 0f, c.alpha, 0f)
        assertFalse(a.isFinishing)
        // Loslassen nach 120 dp: schliesst genau einmal, das Fenster gleitet nach unten hinaus
        ev(MotionEvent.ACTION_MOVE, 220, 240f)
        ev(MotionEvent.ACTION_UP, 320, 240f)
        assertTrue(a.isFinishing)
        assertEquals(1, host.finished.size)
        assertEquals(dev.jellycloud.player.playback.R.anim.jc_player_pull_out, shadowOf(a).pendingTransitionExitAnimationResourceId)
        controller.pause().stop().destroy()
        assertEquals(1, host.finished.size)
    }

    @Test fun zuKurzFedertZurueck() {
        val controller = open()
        val a = controller.get()
        ready(a)
        val c = controls(a)
        val d = a.resources.displayMetrics.density
        // 50 dp, langsam losgelassen: bleibt offen und kehrt in die Ruhelage zurueck
        swipe(c, listOf(200f to 100f, 200f to 120f, 200f to 150f, 200f to 170f, 200f to 170f).map { (x, y) -> x * d to y * d }, stepMs = 200)
        val s = stage(a)
        assertFalse(a.isFinishing)
        assertTrue("federt noch", s.translationY > 0f)
        idle(1000)
        assertEquals(0f, s.translationY, 0f)
        assertEquals(1f, s.scaleX, 0f)
        assertEquals(1f, c.alpha, 0f)
        assertEquals(0f, radius(a), 0f)
        assertTrue(host.finished.isEmpty())
        controller.pause().stop().destroy()
    }

    @Test fun wischAufEinemKnopfGehoertDemWisch() {
        val controller = open()
        val a = controller.get()
        ready(a)
        val c = controls(a)
        c.javaClass.getDeclaredMethod("show").apply { isAccessible = true }.invoke(c)
        idle(400)
        val play = c.javaClass.getDeclaredField("playButton").apply { isAccessible = true }.get(c) as View
        assertTrue("Knopf ausgelegt", play.width > 0)
        val inC = IntArray(2).also { c.getLocationInWindow(it) }
        val inB = IntArray(2).also { play.getLocationInWindow(it) }
        val x = (inB[0] - inC[0]) + play.width / 2f
        val y = (inB[1] - inC[1]) + play.height / 2f
        val d = a.resources.displayMetrics.density
        val player = field(a, "player")!!
        // Ueber die oeffentliche Schnittstelle (die Klasse dahinter ist nicht oeffentlich)
        fun playing() = Class.forName("androidx.media3.common.Player").getMethod("getPlayWhenReady").invoke(player) as Boolean
        val before = playing()
        val down = SystemClock.uptimeMillis()
        fun ev(action: Int, t: Long, dy: Float) = MotionEvent.obtain(down, down + t, action, x, y + dy * d, 0).also { c.dispatchTouchEvent(it); it.recycle() }
        ev(MotionEvent.ACTION_DOWN, 0, 0f)
        ev(MotionEvent.ACTION_MOVE, 16, 20f)
        assertFalse("Knopf bekommt CANCEL", play.isPressed)
        ev(MotionEvent.ACTION_MOVE, 100, 80f)
        assertEquals(60f * d, stage(a).translationY, 0.5f)
        // Dort gehalten und langsam losgelassen (60 dp): bleibt offen, federt zurueck, Abspielen/Pause schaltet nicht um
        ev(MotionEvent.ACTION_MOVE, 300, 80f)
        ev(MotionEvent.ACTION_MOVE, 500, 80f)
        ev(MotionEvent.ACTION_UP, 700, 80f)
        assertFalse(a.isFinishing)
        assertEquals(before, playing())
        idle(1000)
        assertEquals(0f, stage(a).translationY, 0f)
        assertEquals(before, playing())
        controller.pause().stop().destroy()
    }

    @Test fun seitlichOderBeimLadenZiehtNichts() {
        val controller = open()
        val a = controller.get()
        val d = a.resources.displayMetrics.density
        // Beim Laden nimmt die Steuerung nichts an
        swipe(controls(a), listOf(200f to 100f, 200f to 130f, 200f to 260f, 200f to 260f).map { (x, y) -> x * d to y * d })
        assertEquals(0f, stage(a).translationY, 0f)
        assertFalse(a.isFinishing)
        // Seitlich (Spulen per Wisch): kein Herunterwischen
        ready(a)
        swipe(controls(a), listOf(200f to 100f, 240f to 110f, 300f to 160f, 300f to 160f).map { (x, y) -> x * d to y * d })
        assertEquals(0f, stage(a).translationY, 0f)
        assertFalse(a.isFinishing)
        controller.pause().stop().destroy()
    }
}
