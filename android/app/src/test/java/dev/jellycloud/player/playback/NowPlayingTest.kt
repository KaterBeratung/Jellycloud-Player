package dev.jellycloud.player.playback

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import dev.jellycloud.player.R
import dev.jellycloud.player.app.NowPlayingArtwork
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.function.Consumer

/**
 * Eine Taste an die Mediensitzung, wie das System sie bringt (Kopfhoerer; die Fernbedienung, solange die Steuerung des Players aus ist): gedrueckt, auf
 * Wunsch gehalten, losgelassen.
 */
internal fun pressMediaKey(np: NowPlaying, code: Int, repeats: Int = 0) =
    sendMediaKeys(np, (0..repeats).map { KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, it) } + KeyEvent(KeyEvent.ACTION_UP, code))

/** Danach vergeht eine Sekunde, denn Android wartet bei "Play/Pause" selbst einen Doppeltipp ab. */
internal fun sendMediaKeys(np: NowPlaying, events: List<KeyEvent>) {
    val session = NowPlaying::class.java.getDeclaredField("session").apply { isAccessible = true }.get(np) as MediaSession
    val send = MediaSession::class.java.getDeclaredMethod("dispatchMediaButton", MediaSessionManager.RemoteUserInfo::class.java, Intent::class.java).apply { isAccessible = true }
    for (e in events)
        send.invoke(session, MediaSessionManager.RemoteUserInfo("android", 1, 1000), Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, e))
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
}

/**
 * „Laeuft gerade“ des Systems (Apple 105.3, Plan-Apple-B114 P7): Mediensitzung mit Titel, Stelle und Bild, Mitteilung im Stil „Medien“ (nicht auf dem
 * Fernseher), Befehle wie die Knoepfe des Players; im Hintergrund kein Abspielen von aussen. Dazu das Bild (Logo mittig auf Schwarz).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class NowPlayingTest {
    private class Commands : NowPlaying.Commands {
        val log = mutableListOf<String>()
        override fun play() { log += "play" }
        override fun pause() { log += "pause" }
        override fun seekTo(positionMs: Long) { log += "seekTo $positionMs" }
        override fun seekBy(deltaMs: Long) { log += "seekBy $deltaMs" }
    }

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun session(icon: Int = R.drawable.ic_stat_notify): Triple<NowPlaying, NowPlaying, Commands> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val commands = Commands()
        val np = NowPlaying(activity, icon, PlayerTexts.of("de"), commands)
        return Triple(np, np, commands)
    }

    private fun square(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    @Test fun titelStelleUndBild() {
        val (np, controller, _) = session()
        np.setItem("a", "S1 · E2 · Der Anfang", "Aurora", 3_000_000L)
        np.setPlayback(true, true, 60_000L, 3_000_000L, 1f)
        val meta = controller.metadata()!!
        assertEquals("S1 · E2 · Der Anfang", meta.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Aurora", meta.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals(3_000_000L, meta.getLong(MediaMetadata.METADATA_KEY_DURATION))
        assertNull("Bild kommt spaeter", meta.getBitmap(MediaMetadata.METADATA_KEY_ART))
        val state = controller.state()!!
        assertEquals(PlaybackState.STATE_PLAYING, state.state)
        assertEquals(60_000L, state.position)
        assertEquals(1f, state.playbackSpeed, 0f)
        assertEquals(listOf("jc.rewind", "jc.forward"), state.customActions.map { it.action })
        // Bild fuer einen anderen Eintrag verfaellt, fuer diesen kommt es an
        np.setArtwork("b", square(600, 600))
        assertNull(controller.metadata()!!.getBitmap(MediaMetadata.METADATA_KEY_ART))
        np.setArtwork("a", square(600, 600))
        assertNotNull(controller.metadata()!!.getBitmap(MediaMetadata.METADATA_KEY_ART))
        // Naechste Folge: das alte Bild gilt nicht mehr
        np.setItem("b", "S1 · E3 · Weiter", "Aurora", 2_000_000L)
        assertNull(controller.metadata()!!.getBitmap(MediaMetadata.METADATA_KEY_ART))
        np.release()
    }

    @Test fun mitteilungImStilMedienUndWegBeimSchliessen() {
        val (np, _, _) = session()
        np.setItem("a", "Brightwater", "Jellycloud", 0L)
        np.setPlayback(true, false, 0L, 0L, 1f)
        val n = shadowOf(notifications).allNotifications.single()
        assertEquals(Notification.CATEGORY_TRANSPORT, n.category)
        assertEquals(R.drawable.ic_stat_notify, n.smallIcon.resId)
        assertNotNull("mit der Sitzung verbunden", n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, android.media.session.MediaSession.Token::class.java))
        assertEquals(listOf("10 Sekunden zurück", "Pause", "10 Sekunden vor"), n.actions.map { it.title.toString() })
        assertTrue("laeuft: nicht wegwischbar", n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull("Tippen holt die App", n.contentIntent)
        assertEquals("Wiedergabe", notifications.getNotificationChannel("jc_playback").name)
        // Angehalten: wegwischbar, Abspielen statt Pause
        np.setPlayback(false, false, 5_000L, 0L, 1f)
        val paused = shadowOf(notifications).allNotifications.single()
        assertEquals(listOf("10 Sekunden zurück", "Abspielen", "10 Sekunden vor"), paused.actions.map { it.title.toString() })
        assertEquals(0, paused.flags and Notification.FLAG_ONGOING_EVENT)
        np.release()
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        np.release() // zweimal: nichts passiert
    }

    @Test fun ohneSymbolNurDieSitzung() {
        val (np, controller, _) = session(icon = 0)
        np.setItem("a", "Brightwater", "Jellycloud", 0L)
        assertEquals("Brightwater", controller.metadata()!!.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        np.release()
    }

    @Test fun befehleUndHintergrund() {
        val (np, controller, commands) = session()
        np.setItem("a", "Brightwater", "Jellycloud", 600_000L)
        np.setPlayback(true, true, 0L, 600_000L, 1f)
        // Befehle, wie das System sie gibt (Robolectric verbindet keinen MediaController mit der Sitzung)
        val t = controller.callback()
        t.onPause(); t.onPlay(); t.onSeekTo(42_000L)
        t.onCustomAction("jc.forward", null); t.onCustomAction("jc.rewind", null)
        t.onFastForward(); t.onRewind()
        assertEquals(listOf("pause", "play", "seekTo 42000", "seekBy 10000", "seekBy -10000", "seekBy 10000", "seekBy -10000"), commands.log)
        assertTrue(controller.active())
        assertTrue(controller.state()!!.actions and PlaybackState.ACTION_PLAY != 0L)
        // Nicht zu sehen und angehalten: kein Abspielen von aussen, weder in der Sitzung noch in der Mitteilung
        np.setVisible(false)
        np.setPlayback(false, false, 0L, 600_000L, 1f)
        assertEquals(0L, controller.state()!!.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE))
        assertEquals(listOf("10 Sekunden zurück", "10 Sekunden vor"), shadowOf(notifications).allNotifications.single().actions.map { it.title.toString() })
        commands.log.clear()
        t.onPlay()
        assertTrue("ignoriert", commands.log.isEmpty())
        t.onPause()
        assertEquals("Pause geht immer", listOf("pause"), commands.log)
        np.setVisible(true)
        assertTrue(controller.state()!!.actions and PlaybackState.ACTION_PLAY != 0L)
        np.release()
        assertFalse(controller.active())
    }

    /**
     * Eine Taste fuer beides (Fernbedienung, Knopf am Kabel) entscheidet nach dem, was der Film will. Android fragt dafuer die Sitzung, und die meldet beim
     * Laden nicht "laeuft": bis 1.2.128 kam die Pause dann als Abspielen an.
     */
    @Test fun eineTasteFuerBeides() {
        val (np, _, commands) = session()
        np.setItem("a", "Brightwater", "Jellycloud", 600_000L)
        fun press(code: Int, repeats: Int = 0): List<String> {
            commands.log.clear()
            pressMediaKey(np, code, repeats)
            return commands.log.toList()
        }
        for (key in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)) {
            np.setPlayback(true, false, 0L, 600_000L, 1f)
            assertEquals("laedt", listOf("pause"), press(key))
            np.setPlayback(true, true, 0L, 600_000L, 1f)
            assertEquals("laeuft, gehalten", listOf("pause"), press(key, repeats = 3))
            np.setPlayback(false, false, 0L, 600_000L, 1f)
            assertEquals("angehalten", listOf("play"), press(key))
            np.setVisible(false)
            assertEquals("nicht zu sehen", emptyList<String>(), press(key))
            np.setVisible(true)
        }
        np.setPlayback(true, false, 0L, 600_000L, 1f)
        assertEquals("ausdruecklich Abspielen haelt nie an", listOf("play"), press(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(listOf("pause"), press(KeyEvent.KEYCODE_MEDIA_PAUSE))
        np.release()
    }

    @Test fun knoepfeDerMitteilung() {
        val (np, _, commands) = session()
        np.setItem("a", "Brightwater", "Jellycloud", 600_000L)
        np.setPlayback(true, true, 0L, 600_000L, 1f)
        val actions = shadowOf(notifications).allNotifications.single().actions
        actions.forEach { it.actionIntent.send() }
        idle()
        assertEquals(listOf("seekBy -10000", "pause", "seekBy 10000"), commands.log)
        np.release()
    }

    @Test fun logoMittigAufSchwarz() {
        val wide = NowPlayingArtwork.logoFrame(1000, 300)!!
        assertEquals(504f, wide.width(), 1e-3f)
        assertEquals(151.2f, wide.height(), 1e-3f)
        assertEquals(48f, wide.left, 1e-3f)
        assertEquals(300f, wide.centerY(), 1e-3f)
        val tall = NowPlayingArtwork.logoFrame(300, 600)!!
        assertEquals(252f, tall.width(), 1e-3f)
        assertEquals(504f, tall.height(), 1e-3f)
        assertNull(NowPlayingArtwork.logoFrame(0, 10))
        val out = NowPlayingArtwork.square(square(1000, 300))!!
        assertEquals(600, out.width)
        assertEquals(600, out.height)
        assertFalse("undurchsichtig", out.hasAlpha())
        assertEquals(Color.BLACK, out.getPixel(0, 0))
        assertEquals(Color.BLACK, out.getPixel(300, 100))
        assertEquals(Color.WHITE, out.getPixel(300, 300))
        assertEquals(Color.WHITE, out.getPixel(60, 300))
        assertEquals(Color.BLACK, out.getPixel(40, 300))
        // Zum Ansehen: ein Schriftzug wie ein Logo des Servers (durchsichtig um die Schrift)
        val logo = Bitmap.createBitmap(800, 220, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(logo).drawText("AURORA", 400f, 170f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 180f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        java.io.File("build/outputs/roborazzi").mkdirs()
        java.io.FileOutputStream("build/outputs/roborazzi/laeuft-gerade-logo.png").use { NowPlayingArtwork.square(logo)!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------- im Player ----------

    private class Host : PlayerHost {
        val artworkFor = mutableListOf<String>()
        var answer: Bitmap? = null
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun artwork(itemId: String, done: Consumer<Bitmap?>) {
            artworkFor += itemId
            done.accept(answer)
        }
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
    }

    @After fun clear() = PlayerActivity.setHost(null)

    @Test fun derPlayerMeldetSichUndRaeumtAuf() {
        val host = Host().apply { answer = square(600, 600) }
        PlayerActivity.setHost(host)
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "")
            putString("lang", "de")
            putInt("nowPlayingIcon", R.drawable.ic_stat_notify)
        }
        val controller = Robolectric.buildActivity(PlayerActivity::class.java, Intent(context, PlayerActivity::class.java).putExtras(extras)).setup()
        val a = controller.get()
        val np = PlayerActivity::class.java.getDeclaredField("nowPlaying").apply { isAccessible = true }.get(a) as NowPlaying
        val session = np
        // Erster Plan (Adresse im Testnetz: laedt hier nie fertig, darum geht es nicht)
        val plan = Bundle().apply {
            putString("itemId", "11111111111111111111111111111111")
            putString("title", "Der Anfang")
            putString("subtitle", "Aurora · S1:E2")
            putString("nowPlayingTitle", "S1 · E2 · Der Anfang")
            putString("nowPlayingArtist", "Aurora")
            putString("url", "http://192.0.2.1/stream.mp4")
            putLong("durationMs", 3_000_000L)
        }
        a.load(plan)
        assertEquals(listOf("11111111111111111111111111111111"), host.artworkFor)
        val meta = session.metadata()!!
        assertEquals("S1 · E2 · Der Anfang", meta.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Aurora", meta.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertNotNull(meta.getBitmap(MediaMetadata.METADATA_KEY_ART))
        assertEquals(1, shadowOf(notifications).allNotifications.size)
        // Dieselbe Folge neu geladen (Spur, Transcode): kein neues Bild
        a.load(plan)
        assertEquals(1, host.artworkFor.size)
        assertSame(a, PlayerActivity.current())
        a.closeFromHost()
        assertTrue("Mitteilung weg", shadowOf(notifications).allNotifications.isEmpty())
        assertFalse("Sitzung beendet", session.active())
        controller.pause().stop().destroy()
    }
}
