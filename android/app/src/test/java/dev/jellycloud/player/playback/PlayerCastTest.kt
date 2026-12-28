package dev.jellycloud.player.playback

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.children
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * Uebertragen aus dem Player (Plan-Chromecast.md, Abschnitt 8): das letzte Symbol der Kapsel oben rechts, nur wenn die Huelle es anbietet, und die
 * Geraeteliste, die sich fuellt, waehrend sie offen ist. Bilder player-uebertragen-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-night-xhdpi")
class PlayerCastTest {
    /** So bietet es die App an. */
    private class CastHost : PlayerHost {
        var view: CastView? = null
        val calls = mutableListOf<String>()
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
        override fun castView() = view
        override fun castList(open: Boolean) { calls += if (open) "auf" else "zu" }
        override fun castPick(id: String) { calls += id }
        override fun castAnswer(yes: Boolean) { calls += if (yes) "ja" else "nein" }
    }
    /** So die Capacitor-App: sie kennt die Uebertragung nicht. */
    private class OldHost : PlayerHost {
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
    }

    private fun view(phase: Int = CastView.OFF, note: String? = null, names: List<String> = emptyList(), ids: List<String> = names, details: List<String?> = names.map { null }, checked: Int = -1) =
        CastView(phase, "Auf ein Gerät übertragen", "Übertragen auf", note, ids.toTypedArray(), names.toTypedArray(), details.toTypedArray(), checked)

    private val players = mutableListOf<ActivityController<PlayerActivity>>()

    /** Ein offener Player hielte die App in anderen Tests davon ab, einen zu oeffnen (`PlayerActivity.current`). */
    @After fun clear() {
        players.forEach { it.pause().stop().destroy() }
        PlayerActivity.setHost(null)
    }

    private fun idle(ms: Long = 600) = repeat((ms / 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    private fun <T> PlayerActivity.field(name: String): T {
        @Suppress("UNCHECKED_CAST")
        return PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    }
    private fun PlayerActivity.set(name: String, value: Any) = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    private fun PlayerActivity.call(name: String, vararg values: Any): Any? =
        PlayerActivity::class.java.declaredMethods.single { it.name == name && it.parameterCount == values.size }.apply { isAccessible = true }.invoke(this, *values)

    private fun open(host: PlayerHost): PlayerActivity {
        PlayerActivity.setHost(host)
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "") // kein Server: der Steuerkanal bleibt zu
            putString("lang", "de")
            putString("title", "Neon Harbor")
        }
        val a = Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup().also { players += it }.get()
        a.set("loading", false)
        val controls = a.field<PlayerControls>("controls")
        controls.setTrackButtons(true, true)
        controls.setActive(true)
        controls.show()
        idle()
        return a
    }
    private fun PlayerActivity.symbol(): ImageView =
        PlayerControls::class.java.getDeclaredField("castButton").apply { isAccessible = true }.get(field<PlayerControls>("controls")) as ImageView
    private fun PlayerActivity.menu(): GlassMenu = field("menu")
    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> v.children.flatMap(::texts).toList()
        else -> emptyList()
    }
    private fun GlassMenu.row(text: String): View {
        // Die innerste Ansicht mit einem Tipp: auch die Karte selbst nimmt welche an
        fun find(v: View): View? = (v as? ViewGroup)?.let { g -> g.children.firstNotNullOfOrNull(::find) ?: g.takeIf { it.isClickable && text in texts(it) } }
        return checkNotNull(find(this)) { "\"$text\" fehlt in ${texts(this)}" }
    }
    private fun shot(a: PlayerActivity, name: String) {
        val root = a.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File("build/outputs/roborazzi/$name.png").apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun ohneAngebotKeinSymbol() {
        val a = open(OldHost())
        assertEquals(View.GONE, a.symbol().visibility)
        a.castChanged("Keine Verbindung") // auch kein Hinweis zu etwas, das es hier nicht gibt
        assertEquals(View.GONE, a.symbol().visibility)
        assertEquals(View.GONE, open(CastHost()).symbol().visibility)
    }

    @Test fun letztesZeichenDerKapsel() {
        val host = CastHost().apply { view = view() }
        val a = open(host)
        val symbol = a.symbol()
        val cluster = symbol.parent as ViewGroup
        assertEquals(View.VISIBLE, symbol.visibility)
        assertSame("immer das letzte Zeichen", cluster.getChildAt(cluster.childCount - 1), symbol)
        assertEquals("Auf ein Gerät übertragen", symbol.contentDescription)
        val d = a.resources.displayMetrics.density
        assertTrue("Trefferflaeche 48 dp: ${symbol.width / d} x ${symbol.height / d}", symbol.width >= 48 * d && symbol.height >= 48 * d)
        shot(a, "player-uebertragen-symbol")
        // Bei jedem Stand sein Zeichen, am selben Platz
        val left = symbol.left
        val drawings = listOf(CastView.OFF, CastView.CONNECTING, CastView.CONNECTED).map { phase ->
            host.view = view(phase)
            a.castChanged(null)
            idle(100)
            assertEquals(left, symbol.left)
            shadowOf(symbol.drawable).createdFromResId
        }
        assertEquals(listOf(R.drawable.jc_ic_cast, R.drawable.jc_cast_connecting, R.drawable.jc_ic_cast_on), drawings)
        shot(a, "player-uebertragen-verbunden")
    }

    @Test fun dieListeFuelltSichUndWaehlt() {
        val host = CastHost().apply { view = view(note = "Geräte werden gesucht …") }
        val a = open(host)
        a.symbol().performClick()
        idle()
        assertEquals("gesucht wird, solange sie offen ist", listOf("auf"), host.calls)
        assertEquals(listOf("ÜBERTRAGEN AUF", "Geräte werden gesucht …"), texts(a.menu()))
        shot(a, "player-uebertragen-suche")

        host.view = view(names = listOf("Wohnzimmer"), ids = listOf("living"), details = listOf("Chromecast"))
        a.castChanged(null)
        idle(100)
        val living = a.menu().row("Wohnzimmer")
        assertEquals(listOf("ÜBERTRAGEN AUF", "Wohnzimmer", "Chromecast"), texts(a.menu()))
        host.view = view(names = listOf("Wohnzimmer", "Schlafzimmer"), ids = listOf("living", "bedroom"), details = listOf("Chromecast", null))
        a.castChanged(null)
        idle(100)
        assertSame("die Zeile unter dem Finger bleibt dieselbe", living, a.menu().row("Wohnzimmer"))
        assertEquals(listOf("ÜBERTRAGEN AUF", "Wohnzimmer", "Chromecast", "Schlafzimmer"), texts(a.menu()))
        shot(a, "player-uebertragen-liste")

        a.menu().row("Schlafzimmer").performClick()
        idle()
        assertEquals("mit der Wahl geht sie zu", listOf("auf", "zu", "bedroom"), host.calls)
        assertFalse(a.menu().isOpen)
        assertFalse("der Film laeuft weiter", a.isFinishing)
        host.view = view(CastView.CONNECTING, names = listOf("Schlafzimmer"))
        a.castChanged(null)
        idle(100)
        assertFalse("ein neuer Stand oeffnet nichts", a.menu().isOpen)
        host.view = view()
        a.castChanged("Schlafzimmer antwortet nicht.")
        idle(300)
        assertTrue("der Grund steht im Player", "Schlafzimmer antwortet nicht." in texts(a.window.decorView))
        shot(a, "player-uebertragen-fehler")
    }

    @Test fun nochmalSuchen() {
        val host = CastHost().apply { view = view(note = "Kein Gerät gefunden", names = listOf("Erneut suchen"), ids = listOf("")) }
        val a = open(host)
        a.symbol().performClick()
        idle()
        shot(a, "player-uebertragen-nichts")
        val again = a.menu().row("Erneut suchen")
        host.view = view(note = "Geräte werden gesucht …")
        again.performClick()
        idle()
        assertTrue("die Liste steht wieder da", a.menu().isOpen)
        assertEquals(listOf("auf", "zu", "auf"), host.calls)
        assertEquals(listOf("ÜBERTRAGEN AUF", "Geräte werden gesucht …"), texts(a.menu()))
        a.menu().dismiss()
        idle()
        assertEquals("zu", host.calls.last())
    }

    /** Laeuft auf dem Geraet schon etwas, fragt der Player, bevor es ersetzt wird: das Menue geht von selbst auf, und zu heisst nein. */
    @Test fun fragtVorDemErsetzen() {
        val host = CastHost().apply { view = view() }
        val a = open(host)
        val question = "Auf Wohnzimmer läuft „Neon Harbor“. Stattdessen läuft dort dann „Aurora Protocol“."
        fun ask() {
            host.view = view(CastView.CONNECTING).ask("Übertragen", question, "Ersetzen", "Abbrechen")
            a.castChanged(null)
            idle()
        }
        ask()
        assertEquals(listOf("ÜBERTRAGEN", question, "Ersetzen", "Abbrechen"), texts(a.menu()))
        shot(a, "player-uebertragen-frage")
        a.castChanged(null) // ein neuer Stand mit derselben Frage oeffnet nichts Zweites
        idle()
        a.menu().row("Ersetzen").performClick()
        idle()
        assertEquals(listOf("ja"), host.calls)
        assertFalse(a.menu().isOpen)

        host.view = view()
        a.castChanged(null)
        ask()
        a.menu().row("Abbrechen").performClick()
        idle()
        host.view = view()
        a.castChanged(null)
        ask()
        a.menu().dismiss()
        idle()
        assertEquals("ohne Wahl geschlossen heisst nein", listOf("ja", "nein", "nein"), host.calls)

        // Hat sie sich erledigt, geht sie zu, ohne dass jemand geantwortet haette
        host.view = view()
        a.castChanged(null)
        ask()
        host.view = view()
        a.castChanged(null)
        idle()
        assertFalse(a.menu().isOpen)
        assertEquals(3, host.calls.size)
    }

    /** Schliesst der Player das Menue selbst, hat niemand geantwortet: nach dem Countdown und nach dem Laden steht die Frage wieder da. */
    @Test fun dieFrageWartetHinterDerNaechstenFolge() {
        val host = CastHost()
        val a = open(host)
        fun asks() = a.menu().isOpen && "Ersetzen" in texts(a.menu())
        host.view = view(CastView.CONNECTING).ask("Übertragen", "Auf Wohnzimmer läuft „Neon Harbor“.", "Ersetzen", "Abbrechen")
        a.castChanged(null)
        idle()
        assertTrue(asks())

        a.set("next", JSONObject("""{"id":"e2","title":"Folge 2"}"""))
        a.call("showCountdown", 10, true)
        idle()
        assertFalse(a.menu().isOpen)
        a.castChanged(null) // ein neuer Stand der Uebertragung
        idle()
        assertFalse("sie stuende ueber der naechsten Folge", a.menu().isOpen)
        a.call("hideCountdown")
        idle()
        assertTrue("ausgeblendet: jetzt", asks())

        a.set("reporter", JellyfinReporter("", "", "", "e1", "", "", "DirectPlay", false))
        a.field<Player>("player").pause() // ohne Film waere er sonst gleich zu Ende
        a.call("endHere", "switch") // eine andere Spur: der Player laedt neu
        idle()
        assertFalse(a.menu().isOpen)
        a.keepPlaying("Der Server antwortet nicht.")
        assertTrue(asks())
        assertEquals("niemand hat geantwortet", emptyList<String>(), host.calls)
    }

    /**
     * Auch solange die naechste Folge laedt, wartet die Frage. Hinter ihr liegt der Fokus der Fernbedienung dann auf Abspielen/Pause: auf "Zurueck" schloesse
     * das naechste OK den Player.
     */
    @Test fun dieFrageWartetAufDasBildDerNaechstenFolge() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val host = CastHost()
        val a = open(host)
        a.set("reporter", JellyfinReporter("", "", "", "e1", "", "", "DirectPlay", false))
        a.set("next", JSONObject("""{"label":"S1 · E2","title":"Folge 2"}"""))
        a.call("onEnded")
        host.view = view(CastView.CONNECTING).ask("Übertragen", "Auf Wohnzimmer läuft „Neon Harbor“.", "Ersetzen", "Abbrechen")
        a.castChanged(null)
        a.field<UpNextView>("upnext").play.performClick()
        a.load(Bundle().apply { putString("itemId", "e2"); putString("url", "http://127.0.0.1:9/film.ts") })
        idle()
        assertFalse("sie stuende ueber der wartenden Seite", a.menu().isOpen)
        a.field<Player.Listener>("listener").onRenderedFirstFrame()
        idle()
        assertTrue("mit dem Bild kommt sie", a.menu().isOpen)
        a.menu().dismiss()
        idle()
        assertEquals("Pause", a.window.decorView.findFocus()?.contentDescription)
    }
}
