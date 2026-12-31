package dev.jellycloud.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import dev.jellycloud.player.playback.CastView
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * Lautstaerke im Player (Apple 151.260): die Leiste oben rechts ersetzt bei den Lautstaerketasten die Anzeige des Systems; ist die Steuerung aus, erscheint nur
 * sie und geht nach 3 s. Beim Laden, waehrend einer Uebertragung und am Fernseher bleiben die Tasten beim System.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
class PlayerVolumeTest {
    private class FakeHost(var cast: CastView? = null) : PlayerHost {
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
        override fun castView() = cast
    }

    private val audio get() = RuntimeEnvironment.getApplication().getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private fun level() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun idle(ms: Long) = repeat((ms / 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
    private fun call(owner: Any, name: String) = owner.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(owner)

    private class Player(val activity: PlayerActivity, val controls: ViewGroup, val chrome: View, val volume: ViewGroup?) {
        /** Die Bahn und der Lautsprecher in der Leiste. */
        val track: View get() = volume!!.getChildAt(0)
        val button: ImageView get() = volume!!.getChildAt(1) as ImageView
    }

    /** Ein Player mitten in der Wiedergabe (ohne echte Quelle), die Steuerung ausgeblendet. */
    private fun playing(host: FakeHost = FakeHost()): Player {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 8, 0)
        PlayerActivity.setHost(host)
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "")
            putString("lang", "de")
        }
        val a = Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup().get()
        PlayerActivity::class.java.getDeclaredField("loading").apply { isAccessible = true }.setBoolean(a, false)
        val controls = PlayerActivity::class.java.getDeclaredField("controls").apply { isAccessible = true }.get(a) as ViewGroup
        controls.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(controls, true)
        call(controls, "hide")
        idle(1000)
        return Player(a, controls, field(controls, "chrome") as View, field(controls, "volume") as ViewGroup?)
    }

    private fun send(p: Player, code: Int, action: Int = KeyEvent.ACTION_DOWN, repeat: Int = 0) = p.activity.dispatchKeyEvent(KeyEvent(0L, 0L, action, code, repeat))
    private fun press(p: Player, code: Int): Boolean = send(p, code).also { send(p, code, KeyEvent.ACTION_UP) }
    private fun there(v: View) = v.visibility == View.VISIBLE && v.alpha == 1f
    private fun away(v: View) = v.visibility == View.INVISIBLE

    @After fun clear() = PlayerActivity.setHost(null)

    @Test fun ohneSteuerungErscheintNurDieLeiste() {
        val p = playing()
        assertTrue("vorher ist nichts zu sehen", away(p.volume!!) && away(p.chrome))
        assertTrue("die Taste gehoert dem Player", send(p, KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue("auch ihr Loslassen", send(p, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP))
        idle(600)
        assertEquals("eine Stufe lauter", 9, level())
        assertTrue("die Leiste steht da", there(p.volume))
        assertTrue("die uebrige Steuerung bleibt weg", away(p.chrome))
        assertTrue("oben rechts", p.volume.right > p.controls.width * 0.85 && p.volume.top < p.controls.height / 4)
        idle(1500)
        press(p, KeyEvent.KEYCODE_VOLUME_DOWN)
        idle(2500)
        assertTrue("ein neuer Druck beginnt die 3 s neu", there(p.volume))
        assertEquals(8, level())
        idle(1000)
        assertTrue("3 s nach der letzten Taste ist sie weg", away(p.volume))
        assertTrue(away(p.chrome))
    }

    @Test fun mitDerSteuerungGehoertSieDazuUndBleibtAlleinStehen() {
        val p = playing()
        call(p.controls, "show")
        idle(600)
        assertTrue("sie steht mit der Steuerung da", there(p.volume!!) && there(p.chrome))
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
        idle(500)
        call(p.controls, "hide")
        idle(600)
        assertTrue("die Steuerung geht", away(p.chrome))
        assertTrue("die Leiste bleibt allein", there(p.volume))
        idle(2500)
        assertTrue("und geht dann auch", away(p.volume))
        call(p.controls, "show")
        idle(600)
        call(p.controls, "hide")
        idle(600)
        assertTrue("ohne Taste geht sie mit der Steuerung", away(p.volume) && away(p.chrome))
    }

    @Test fun stummschaltenPerTasteUndKnopf() {
        val p = playing()
        press(p, KeyEvent.KEYCODE_VOLUME_MUTE)
        idle(600)
        assertTrue(audio.isStreamMute(AudioManager.STREAM_MUSIC))
        assertEquals("Ton einschalten", p.button.contentDescription)
        p.button.performClick()
        idle(600)
        assertFalse(audio.isStreamMute(AudioManager.STREAM_MUSIC))
        assertEquals("Stumm schalten", p.button.contentDescription)
        assertEquals("der Stand von vorher", 8, level())
    }

    @Test fun ziehenFolgtDemFingerUndHaeltSieFest() {
        val p = playing()
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
        idle(600)
        val track = p.track
        val x = p.volume!!.left + track.left
        val y = p.volume.top + track.height / 2f
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, at: Float) = p.controls.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at, y, 0))
        touch(MotionEvent.ACTION_DOWN, x + track.width * 0.8f)
        assertEquals("die Beruehrung allein springt nicht an ihre Stelle", 9, level())
        touch(MotionEvent.ACTION_MOVE, x + track.width * 0.4f)
        assertTrue("vier Zehntel weiter links: ${level()} von ${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}", level() in 2..4)
        idle(4000)
        assertTrue("solange gezogen wird, bleibt sie", there(p.volume))
        touch(MotionEvent.ACTION_UP, x + track.width * 0.4f)
        idle(2000)
        assertTrue("losgelassen beginnen die 3 s", there(p.volume))
        idle(1500)
        assertTrue(away(p.volume))
        assertTrue("die Steuerung kam dabei nicht", away(p.chrome))
    }

    @Test fun beimLadenUndBeiEinerUebertragungBleibenDieTastenBeimSystem() {
        val host = FakeHost()
        val p = playing(host)
        p.controls.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(p.controls, false)
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
        idle(600)
        assertTrue("beim Laden und ueber \"Nächste Folge\" keine Leiste", away(p.volume!!))
        p.controls.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(p.controls, true)
        host.cast = CastView(CastView.CONNECTED, "Übertragen", "Übertragen auf", null, arrayOf(), arrayOf(), arrayOf(), -1)
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
        idle(600)
        assertTrue("waehrend der Uebertragung auch nicht", away(p.volume))
        host.cast = null
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
        idle(600)
        assertTrue(there(p.volume))
    }

    @Test fun amFernseherGibtEsKeineEigeneLeiste() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val p = playing()
        assertEquals(null, p.volume)
        press(p, KeyEvent.KEYCODE_VOLUME_UP)
    }

    /** Die Feder der Fuellung (kritisch gedaempft, Antwortzeit 0,29 s): kein Ueberschwingen, gleich bei jeder Bildrate. */
    @Test fun dieFeder() {
        val spring = Class.forName("dev.jellycloud.player.playback.VolumeBar").getDeclaredMethod("spring", DoubleArray::class.java, Double::class.javaPrimitiveType, Double::class.javaPrimitiveType)
            .apply { isAccessible = true }
        fun after(seconds: Double, step: Double): Double {
            val state = doubleArrayOf(0.0, 0.0)
            var t = 0.0
            while (t < seconds - 1e-9) {
                spring.invoke(null, state, 1.0, step)
                assertTrue("kein Ueberschwingen: ${state[0]}", state[0] <= 1.0)
                t += step
            }
            return state[0]
        }
        assertEquals("nach einer Viertelsekunde fast da", after(0.29, 0.29 / 58), after(0.29, 0.29 / 29), 1e-9)
        assertTrue(after(0.29, 0.29 / 29) > 0.98)
        assertTrue("am Anfang weich", after(0.02, 0.01) < 0.1)
    }
}
