package dev.jellycloud.player

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Fernbedienung und Meldungen des Players (seit 1.2.128): eine gehaltene Pfeiltaste sammelt ihre Spruenge zu einem, OK drueckt "Intro ueberspringen", auch
 * wenn die Steuerung aus ist, mit ihr steht der Fokus auf Abspielen, und das Ende meldet nur, wer angefangen hat. Dazu Netzfehler (retryHere): wann er neu
 * ansetzt und wann er schliesst.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlayerKeysTest {
    private class FakeHost : PlayerHost {
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
    }

    /** Zeit in kleinen Schritten: je Schritt der Uhr kommt hoechstens ein Bild (ShadowChoreographer angehalten), Bewegungen kaemen sonst nicht ans Ende. */
    private fun idle(ms: Long) = repeat((ms / 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    private fun field(name: String) = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }

    /**
     * Ein Player mitten in der Wiedergabe (ohne echte Quelle), die Steuerung ausgeblendet. `paused`: angehalten bleibt sie nach dem Einblenden stehen, sonst
     * geht sie nach einer Weile von selbst.
     */
    private fun playing(paused: Boolean = false): PlayerActivity {
        // Bilder im Takt der Uhr: sonst stellt Robolectric sie je Bild einer Animation vor, und 50 ms werden eine halbe Sekunde
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        PlayerActivity.setHost(FakeHost())
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "") // kein Server: der Steuerkanal bleibt zu
            putString("lang", "de")
        }
        val a = Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup().get()
        if (paused) { (field("player").get(a) as Player).pause(); idle(10) }
        field("loading").setBoolean(a, false)
        field("reportedStart").setBoolean(a, true)
        val c = field("controls").get(a) as View
        c.javaClass.getDeclaredMethod("setActive", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(c, true)
        c.javaClass.getDeclaredMethod("hide").apply { isAccessible = true }.invoke(c)
        idle(1000)
        return a
    }

    /** Alle Spruenge des Players in Millisekunden, in ihrer Reihenfolge. */
    private fun jumps(a: PlayerActivity): List<Long> {
        val out = mutableListOf<Long>()
        (field("player").get(a) as Player).addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, now: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) out += now.positionMs
            }
        })
        return out
    }

    private fun press(a: PlayerActivity, code: Int, repeat: Int = 0) = a.dispatchKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, repeat))

    @After fun clear() = PlayerActivity.setHost(null)

    @Test fun gehalteneTasteSammeltIhreSpruenge() {
        val a = playing()
        val seen = jumps(a)
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("der erste Druck gilt sofort", listOf(10_000L), seen)
        // Gehalten kommt die Taste nach einer halben Sekunde wieder, dann alle 50 ms, jede vierte zaehlt: noch vier Spruenge
        idle(450)
        for (n in 1..16) { idle(50); press(a, KeyEvent.KEYCODE_DPAD_RIGHT, n) }
        assertEquals("solange sie gehalten wird, laeuft kein weiterer", listOf(10_000L), seen)
        idle(400)
        assertEquals("losgelassen ein einziger Sprung ans Ziel", listOf(10_000L, 50_000L), seen)
        idle(400)
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("danach zaehlt wieder jeder sofort", listOf(10_000L, 50_000L, 40_000L), seen)
    }

    @Test fun okDruecktIntroUeberspringenAuchOhneSteuerung() {
        val a = playing()
        val seen = jumps(a)
        a.supply(Bundle().apply {
            putString("itemId", "")
            putString("segments", """[{"type":"Intro","start":0,"end":90}]""")
        })
        PlayerActivity::class.java.getDeclaredMethod("tickRules").apply { isAccessible = true }.invoke(a)
        val skip = field("skipButton").get(a) as View
        assertEquals("der Knopf steht im Bild", View.VISIBLE, skip.visibility)
        assertTrue(press(a, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals("ans Ende des Intros", listOf(90_000L), seen)
        idle(1000)
        assertEquals("der Knopf geht", View.GONE, skip.visibility)
    }

    /**
     * Fernseher mit gezeigter Steuerung: der Fokus steht auf Abspielen, OK wirkt gleich. "Intro ueberspringen" steht frei ueber "Naechste Folge", die Pfeile
     * finden beide. Nach dem Druck geht der Fokus zurueck auf Abspielen (bis 1.2.127 lag er beide Male auf "Zurueck": OK schloss den Player).
     */
    @Test @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi") fun mitDerSteuerungStehtDerFokusAufAbspielen() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val a = playing(paused = true)
        val controls = field("controls").get(a) as View
        fun part(name: String) = controls.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(controls) as View
        fun box(v: View) = Rect().also { v.getGlobalVisibleRect(it) }
        controls.javaClass.getDeclaredMethod("show").apply { isAccessible = true }.invoke(controls)
        idle(600)
        assertTrue("beim Erscheinen", part("playButton").hasFocus())
        a.supply(Bundle().apply {
            putString("itemId", "")
            putString("segments", """[{"type":"Intro","start":0,"end":90}]""")
            putString("next", """{"label":"S1 · E5","title":"Die Rückkehr"}""")
        })
        fun tick() = PlayerActivity::class.java.getDeclaredMethod("tickRules").apply { isAccessible = true }.invoke(a)
        tick()
        idle(1000)
        val skip = field("skipButton").get(a) as View
        val next = part("nextChip")
        assertEquals("beide stehen im Bild", listOf(View.VISIBLE, View.VISIBLE), listOf(skip.visibility, next.visibility))
        assertTrue("uebereinander: ${box(skip)} ueber ${box(next)}", box(skip).bottom <= box(next).top)
        assertEquals("rechts buendig", box(next).right, box(skip).right)
        assertSame("hoch von \"Nächste Folge\"", skip, next.focusSearch(View.FOCUS_UP))
        assertSame("runter von \"Intro überspringen\"", next, skip.focusSearch(View.FOCUS_DOWN))
        skip.requestFocus()
        idle(400)
        assertEquals("mit dem Fokus etwas groesser", 1.08f, skip.scaleX)
        skip.performClick()
        idle(1000)
        assertEquals("der Knopf geht", View.GONE, skip.visibility)
        assertTrue("der Fokus geht auf Abspielen", part("playButton").hasFocus())
        // Zurueck ins Intro: er steht ohne Fokus wieder da, so gross wie zuvor
        (field("player").get(a) as Player).seekTo(10_000)
        tick()
        idle(1000)
        assertEquals("wieder im Intro", View.VISIBLE, skip.visibility)
        assertEquals("in seiner Groesse", 1f, skip.scaleX)
    }

    private fun listener(a: PlayerActivity) = field("listener").get(a) as Player.Listener
    private fun fail(a: PlayerActivity, code: Int = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) = listener(a).onPlayerError(PlaybackException("", null, code))
    /** Nur die Uhr, nicht der Hauptfaden: ohne Quelle waere der Player nach dem neuen Ansatz am Ende. */
    private fun pass(seconds: Long) = ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))

    @Test fun netzfehlerVorDemErstenBildSetztNeuAn() {
        val a = playing()
        a.load(Bundle().apply {
            putString("itemId", "1".repeat(32))
            putString("url", "http://192.0.2.1/stream.mp4") // Adresse im Testnetz: laedt hier nie
        })
        val player = field("player").get(a) as Player
        player.stop() // wie Media3 nach einem Fehler
        fail(a)
        assertFalse("ohne Verbindung bleibt er offen", a.isFinishing)
        idle(1000)
        assertEquals("und laedt nach 1 s wieder", Player.STATE_BUFFERING, player.playbackState)
        fail(a, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
        assertFalse(a.isFinishing)
        fail(a, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertTrue("lehnt der Server den Strom ab, hilft Warten nicht", a.isFinishing)
    }

    /** Fuer eine andere Spur gab es keinen Plan, der alte Strom laeuft weiter: antwortet der Server darauf erst einmal mit einem Fehler, setzt er neu an. */
    @Test fun nachEinemGescheitertenWechselSetztEinHttpFehlerNeuAn() {
        val a = playing()
        a.load(Bundle().apply {
            putString("itemId", "1".repeat(32))
            putString("url", "http://192.0.2.1/stream.mp4")
        })
        listener(a).onPlaybackStateChanged(Player.STATE_READY)
        field("loading").setBoolean(a, true) // wie endHere: der Server kennt das Ende schon, die Huelle sucht den neuen Plan
        a.keepPlaying("Keine Verbindung")
        fail(a, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertFalse("der Strom lief schon", a.isFinishing)
    }

    @Test fun netzfehlerNachEinemGelungenenAnsatzIstEineNeueStoerung() {
        val a = playing()
        fun ready() = listener(a).onPlaybackStateChanged(Player.STATE_READY)
        fail(a)
        pass(15)
        ready()
        // Angehalten, fast an derselben Stelle: mehr als eine Minute nach dem ersten Fehler
        pass(50)
        fail(a)
        assertFalse("der Film stand wieder bereit: die Minute beginnt neu", a.isFinishing)
        ready()
        pass(70)
        for (n in 1..3) {
            fail(a)
            assertFalse("eine neue Stoerung hat wieder alle drei Ansaetze ($n)", a.isFinishing)
            ready()
        }
        fail(a)
        assertTrue("reisst es an derselben Stelle immer wieder ab, ist Schluss", a.isFinishing)
    }

    @Test fun ohneGelungenenAnsatzIstNachEinerMinuteSchluss() {
        val a = playing()
        fail(a)
        pass(59) // ein Ansatz dauert ohne Netz selbst schon so lange
        fail(a)
        assertFalse(a.isFinishing)
        pass(2)
        fail(a)
        assertTrue(a.isFinishing)
    }

    /**
     * Gibt der Player nach einem Ausfall auf, geht die Stelle trotzdem an den Server: mit "Failed" merkt Jellyfin sie sich nicht, und nach einem Neustart
     * des Servers waere sie weg gewesen (bis 1.2.128).
     */
    @Test fun dasEndeNachEinemNetzfehlerMeldetDieStelle() {
        val server = MockWebServer().apply { repeat(4) { enqueue(MockResponse().setResponseCode(204)) }; start() }
        try {
            val a = playing()
            field("baseUrl").set(a, server.url("/").toString())
            a.load(Bundle().apply {
                putString("itemId", "1".repeat(32))
                putString("url", "http://192.0.2.1/stream.mp4")
                putLong("startMs", 90_000L)
            })
            listener(a).onPlaybackStateChanged(Player.STATE_READY)
            assertEquals("/Sessions/Playing", server.takeRequest(5, TimeUnit.SECONDS)?.path)
            for (n in 1..4) fail(a)
            assertTrue("dreimal neu angesetzt, dann Schluss", a.isFinishing)
            val end = generateSequence { server.takeRequest(5, TimeUnit.SECONDS) }.first { it.path == "/Sessions/Playing/Stopped" }.body.readUtf8()
            assertTrue(end, "\"PositionTicks\":900000000" in end)
            assertFalse(end, "Failed" in end)
        } finally {
            server.shutdown()
        }
    }

    @Test fun dasEndeMeldetNurWerAngefangenHat() {
        val server = MockWebServer().apply { repeat(4) { enqueue(MockResponse().setResponseCode(204)) }; start() }
        try {
            fun reporter(): Any = Class.forName("dev.jellycloud.player.playback.JellyfinReporter").declaredConstructors.single().apply { isAccessible = true }
                .newInstance(server.url("/").toString(), "MediaBrowser Token=\"t\"", "geraet", "film", "quelle", "sitzung", "Transcode", true)
            fun Any.call(name: String, vararg args: Any) = javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(this, *args)
            fun next() = server.takeRequest(5, TimeUnit.SECONDS)?.let { "${it.method} ${it.path?.substringBefore('?')}" }

            reporter().call("stop", 0L)
            assertEquals("nie angefangen: nur der Strom des Servers endet", "DELETE /Videos/ActiveEncodings", next())
            val r = reporter()
            r.call("start", 5_000L, false)
            r.call("stop", 60_000L)
            assertEquals("POST /Sessions/Playing", next())
            assertEquals("POST /Sessions/Playing/Stopped", next())
            assertEquals("DELETE /Videos/ActiveEncodings", next())
            assertEquals("sonst nichts", 4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
