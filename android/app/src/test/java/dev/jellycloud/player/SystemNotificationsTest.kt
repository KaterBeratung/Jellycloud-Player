package dev.jellycloud.player

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import dev.jellycloud.player.app.SystemNotifications
import dev.jellycloud.player.core.Notifications
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Plakat in den Mitteilungen des Systems (Apple 117.7, Plan-Apple-B118 R7, E3): grosses Symbol aus der Mitte des Plakats, hoechstens 6 s gewartet,
 * Reihenfolge bleibt, was waehrend des Ladens zurueckgenommen wird, erscheint nicht. Das Plakat kommt aus einem Ersatz statt von TMDB.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE")
class SystemNotificationsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val profile = "profil-a"

    @Before fun allow() { shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS) }

    private fun note(n: Int, poster: String? = "/plakat0000$n.jpg") =
        Notifications.AppNotification("seerr-$n-available", Notifications.Kind.AVAILABLE, 1_000, false, "movie", 90_000 + n, "Film $n", poster, emptyList(), null)

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    /** Der Zuschnitt laeuft auf einem anderen Faden: so lange die Hauptschleife leeren, bis `ok` gilt (hoechstens 3 s echte Zeit). */
    private fun waitFor(what: String, ok: () -> Boolean) {
        repeat(300) { idle(); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("$what: nicht eingetreten (gezeigt: ${shown().keys})")
    }
    private fun einfarbig(color: Int): Bitmap = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun shown(): Map<String, Notification> = shadowOf(nm).activeNotifications.associate { it.tag.substringAfter('.') to it.notification }
    private fun iconOf(n: Notification): Bitmap? = n.getLargeIcon()?.let { (it.loadDrawable(context) as? BitmapDrawable)?.bitmap }

    /** Ein Plakat im Hochformat: oberes Drittel rot, mittleres gruen, unteres blau. */
    private fun plakat(w: Int = 400, h: Int = 600): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until h) for (x in 0 until w) setPixel(x, y, if (y < h / 3) Color.RED else if (y < 2 * h / 3) Color.GREEN else Color.BLUE)
    }

    @Test fun ausschnittAusDerMitte() {
        assertArrayEquals(intArrayOf(0, 50, 200), SystemNotifications.squareCut(200, 300))
        assertArrayEquals(intArrayOf(50, 0, 200), SystemNotifications.squareCut(300, 200))
        assertNull(SystemNotifications.squareCut(0, 10))
        val square = SystemNotifications.centerSquare(plakat(200, 300), 256)!!
        assertEquals("kleiner als die Kante: bleibt so gross", 200, square.width)
        assertEquals(200, square.height)
        assertEquals("oben: aus dem roten Drittel", Color.RED, square.getPixel(100, 10))
        assertEquals("Mitte: gruen", Color.GREEN, square.getPixel(100, 100))
        assertEquals("unten: blau", Color.BLUE, square.getPixel(100, 190))
    }

    @Test fun mitPlakatAlsGrossesSymbol() {
        val asked = mutableListOf<String>()
        val sys = SystemNotifications(context).apply { poster = { url -> asked += url; plakat() } }
        sys.deliver(listOf(note(1), note(2, poster = null)), profile, silent = true)
        waitFor("beide gezeigt") { shown().size == 2 }
        assertEquals(listOf("https://image.tmdb.org/t/p/w185/plakat00001.jpg"), asked)
        val all = shown()
        assertEquals(setOf("seerr-1-available", "seerr-2-available"), all.keys)
        val icon = iconOf(all.getValue("seerr-1-available"))
        assertNotNull("mit Plakat: grosses Symbol", icon)
        // Android verkleinert es beim Melden selbst auf seine Groesse (48 dp seit Android 12; der Test laeuft mit mdpi): quadratisch bleibt es
        assertTrue("quadratisch, hoechstens ICON_SIDE", icon!!.width == icon.height && icon.width in 1..SystemNotifications.ICON_SIDE)
        assertEquals("Ausschnitt aus der Mitte (oben rot, Mitte gruen)", Color.GREEN, icon.getPixel(icon.width / 2, icon.height / 2))
        assertEquals("oben rot", Color.RED, icon.getPixel(icon.width / 2, 2))
        assertNull("ohne Plakat: keins", all.getValue("seerr-2-available").getLargeIcon())
        assertEquals("Text bleibt", "„Film 1“ wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden.", all.getValue("seerr-1-available").extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    }

    @Test fun zuLangsamOhneBildReihenfolgeBleibt() {
        assertEquals("wie Apple posterWait", 6_000L, SystemNotifications.POSTER_WAIT_MS)
        val sys = SystemNotifications(context).apply {
            posterWaitMs = 300
            poster = { url -> if (url.endsWith("plakat00001.jpg")) awaitCancellation() else plakat() }
        }
        sys.deliver(listOf(note(1), note(2)), profile, silent = false)
        idle()
        Thread.sleep(100) // der Zuschnitt des zweiten Plakats ist fertig
        idle()
        assertTrue("die zweite wartet auf die erste, deren Plakat noch laedt", shown().isEmpty())
        idle(320)
        waitFor("beide gezeigt") { shown().size == 2 }
        val all = shown()
        assertEquals(setOf("seerr-1-available", "seerr-2-available"), all.keys)
        assertNull("nach der Grenze ohne Bild", all.getValue("seerr-1-available").getLargeIcon())
        assertNotNull("die zweite mit", all.getValue("seerr-2-available").getLargeIcon())
    }

    @Test fun zurueckgenommenWaehrendDesLadens() {
        val gates = mutableMapOf<String, CompletableDeferred<Bitmap?>>()
        val sys = SystemNotifications(context).apply { poster = { url -> gates.getOrPut(url) { CompletableDeferred() }.await() } }
        sys.deliver(listOf(note(1), note(2), note(3)), profile, silent = true)
        idle()
        assertEquals(3, gates.size)
        sys.withdraw(listOf("seerr-1-available"), profile)
        gates.values.forEach { it.complete(plakat()) }
        waitFor("die beiden uebrigen gezeigt") { shown().size >= 2 }
        Thread.sleep(50)
        idle()
        assertEquals("die zurueckgenommene erscheint nicht", setOf("seerr-2-available", "seerr-3-available"), shown().keys)

        // Alle des Profils (Seerr getrennt), waehrend eine weitere laedt: auch sie erscheint nicht (danach eine ohne Plakat als Marke, dass die
        // Lieferung durch ist)
        gates.clear()
        sys.deliver(listOf(note(4)), profile, silent = true)
        idle()
        sys.withdraw(null, profile)
        gates.values.forEach { it.complete(plakat()) }
        sys.deliver(listOf(note(6, poster = null)), profile, silent = true)
        waitFor("die Marke gezeigt") { "seerr-6-available" in shown() }
        assertEquals(setOf("seerr-6-available"), shown().keys)
        sys.withdraw(null, profile)

        // Dieselbe Kennung zweimal, die erste laedt noch: nur die neuere erscheint (gelb statt rot)
        gates.clear()
        sys.deliver(listOf(note(5, "/aelter00005.jpg")), profile, silent = true)
        sys.deliver(listOf(note(5, "/neuer000005.jpg")), profile, silent = true)
        idle()
        gates.getValue("https://image.tmdb.org/t/p/w185/aelter00005.jpg").complete(einfarbig(Color.RED))
        gates.getValue("https://image.tmdb.org/t/p/w185/neuer000005.jpg").complete(einfarbig(Color.YELLOW))
        waitFor("die neuere gezeigt") { "seerr-5-available" in shown() }
        Thread.sleep(50)
        idle()
        assertEquals(setOf("seerr-5-available"), shown().keys)
        assertEquals("die neuere", Color.YELLOW, iconOf(shown().getValue("seerr-5-available"))?.getPixel(10, 10))
    }
}
