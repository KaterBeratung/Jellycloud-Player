package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Live-Aktualisierung (R11, Apple 116.12) gegen den Testserver: nach der Anmeldung eine Verbindung ohne Steuerung; eine Meldung der Mediathek laedt die
 * offenen Seiten nach 3 s still nach (nicht sofort, einmal); eine leere Meldung nichts; der Spielstand wartet seinen Abstand ab, eine Meldung der
 * Mediathek zieht vor und beide ergeben ein Nachladen; im Hintergrund ist die Verbindung zu, zurueck wieder offen. Was unter dem Player oder im
 * Hintergrund faellig war, kommt danach einmal. Die Uhr ist die von Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class LiveRefreshFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
    private fun state() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { it.body?.string().orEmpty() }
    private fun sockets() = Regex("\"sockets\":\\[([^\\]]*)\\]").find(state())?.groupValues?.get(1)?.split(',')?.count { it.isNotBlank() } ?: 0
    private fun mediaControl() = state().contains("\"mediaControl\":true")
    private fun sent(type: String) = Regex("\"sent\":(\\d+)").find(debug("/__debug/push?type=$type"))?.groupValues?.get(1)?.toInt() ?: -1

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun refreshes() = model().refresh.value
    /** Wartet bei stehender Uhr auf das, was gerade unterwegs ist: sonst liefe der Pruefung der Verbindung beim naechsten Sprung der Uhr die Frist ab. */
    private fun arrive() = repeat(15) { screen.waitForIdle(); Thread.sleep(20) }
    /** Laesst die Uhr laufen, bis die Bedingung gilt (Meldungen kommen auf einem Faden von OkHttp an und gehen ueber den Hauptfaden). */
    private fun waitFor(ms: Long = 10_000, cond: () -> Boolean) = screen.waitUntil(ms) { idle(100); cond() }

    /** Angemeldet, die Verbindung steht. */
    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitFor { sockets() == 1 }
        idle(500)
    }

    /** Zurueck in der App: war sie laenger als 20 s weg, laden die offenen Seiten einmal neu; nach kurzer Zeit steht alles noch da. */
    @Test fun rueckkehrNachLangerPauseLaedtNeu() {
        signIn()
        fun loads() = Regex("\"resumeReads\":(\\d+)").find(state())!!.groupValues[1].toInt()
        fun awayFor(ms: Long) {
            screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            idle(ms)
            screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor { sockets() == 1 }
            arrive()
            idle(2_000)
        }
        waitFor { loads() > 0 }
        val r0 = refreshes()
        awayFor(15_000)
        assertEquals("nach 15 s", r0, refreshes())
        val before = loads()
        awayFor(21_000)
        waitFor { refreshes() > r0 && loads() > before }
        idle(2_000)
        assertEquals("nach 21 s, einmal", r0 + 1 to before + 1, refreshes() to loads())
    }

    @Test fun meldungenLadenStillNach() {
        signIn()
        // Eine Verbindung ohne Steuerung
        assertFalse("keine Steuerung angemeldet", mediaControl())

        // Eine Meldung der Mediathek: nicht sofort, nach 3 s, einmal
        val r0 = refreshes()
        assertEquals(1, sent("library"))
        waitFor { model().liveReloadPending }
        idle(1_500)
        assertEquals("nicht sofort", r0, refreshes())
        idle(1_600)
        assertEquals("nach 3 s", r0 + 1, refreshes())
        idle(15_000)
        assertEquals("einmal", r0 + 1, refreshes())

        // Leere Meldung: nichts; Spielstand: wartet seinen Abstand (60 s seit dem letzten Nachladen) ab
        assertEquals(1, sent("empty"))
        assertEquals(1, sent("userdata"))
        waitFor { model().liveReloadPending }
        idle(12_000)
        assertEquals("leer und Spielstand: noch nichts", r0 + 1, refreshes())
        // Die Mediathek zieht vor; beide ergeben ein Nachladen. Die Meldung kommt auf dem Faden von OkHttp an und geht ueber den Faden des Kanals auf den
        // Hauptfaden: abwarten, bis sie das Nachladen vorgezogen hat (bis 1.2.86 nahm der Test an, sie sei nach 200 ms der Testuhr da, ohne es zu pruefen)
        val planned = model().liveReloadDueAt ?: error("Spielstand ohne geplantes Nachladen")
        assertEquals(1, sent("updated"))
        waitFor { (model().liveReloadDueAt ?: Long.MAX_VALUE) < planned }
        idle(3_100)
        assertEquals("vorgezogen", r0 + 2, refreshes())
        idle(70_000)
        assertEquals("nur einmal fuer beide", r0 + 2, refreshes())
        assertFalse(model().liveReloadPending)

        // Hintergrund: Verbindung zu, das geplante Nachladen ruht; zurueck, auch nach kurzer Zeit: wieder offen, und es kommt einmal (bis 1.2.128 nie)
        assertEquals(1, sent("library"))
        waitFor { model().liveReloadPending }
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        waitFor { sockets() == 0 }
        assertFalse("ruht", model().liveReloadPending)
        assertEquals("im Hintergrund kommt nichts an", 0, sent("library"))
        idle(15_000)
        assertEquals(r0 + 2, refreshes())
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor { sockets() == 1 }
        arrive()
        idle(5_000)
        assertEquals("nachgeholt", r0 + 3, refreshes())
        idle(70_000)
        assertEquals("einmal", r0 + 3, refreshes())

        // War die App so lange weg, dass die Seiten ohnehin neu laden, bleibt es bei einem
        assertEquals(1, sent("library"))
        waitFor { model().liveReloadPending }
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        idle(30_000)
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor { sockets() == 1 }
        arrive()
        idle(70_000)
        assertEquals("nach langer Pause auch nur einmal", r0 + 4, refreshes())
    }

    /**
     * Nach einem Ausfall steht die Verbindung, sobald der Server wieder antwortet, und die Seiten laden einmal. Bis 1.2.138 wartete sie noch ihre eigene Pause ab,
     * die mit jedem Fehlschlag bis auf eine Minute waechst, und was der Server derweil meldete, ging verloren.
     */
    @Test fun nachEinemAusfallGleichWiederVerbunden() {
        signIn()
        val host = mock.removePrefix("http://")
        val r0 = refreshes()
        debug("/__debug/down?host=$host")
        waitFor { sockets() == 0 }
        screen.runOnUiThread { model().refreshAll() }
        arrive()
        repeat(80) { idle(1_000); Thread.sleep(20) } // lange genug, dass ihre Pause gewachsen ist
        assertEquals(0 to r0 + 1, sockets() to refreshes())
        debug("/__debug/down?host=$host&on=0")
        repeat(10) { idle(1_000); arrive() } // bis zum naechsten Takt; von da an steht die Uhr
        screen.waitUntil(10_000) { idle(0); sockets() == 1 }
        idle(5_000)
        assertEquals("einmal nachgeladen", r0 + 2, refreshes())
        assertEquals(1, sent("empty"))
    }

    /**
     * Was waehrend der Wiedergabe faellig wird (Meldungen des Servers, die Viertelstunde, eine lange Pause der App), laedt nicht unter dem Player, sondern
     * einmal nach seinem Schliessen. Bis 1.2.128 fiel es weg: Neues stand erst eine Viertelstunde spaeter da.
     */
    @Test fun unterDemPlayerFaelligesKommtDanach() {
        signIn()
        val movie = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.first() }
        val r0 = refreshes()
        fun play() {
            screen.runOnUiThread { PlaybackHost.start(screen.activity, model(), PlayRequest(movie)) }
            assertTrue("Player offen", PlaybackHost.isActive)
        }
        fun close() {
            screen.runOnUiThread { PlaybackHost.finished(0, 0, false, null, null) }
            assertFalse(PlaybackHost.isActive)
            arrive()
        }
        try {
            // Zwei Meldungen nacheinander und zwei Viertelstunden
            play()
            repeat(2) {
                assertEquals(1, sent("library"))
                waitFor { model().liveReloadPending }
                waitFor { !model().liveReloadPending }
            }
            idle(31 * 60_000L)
            assertEquals("unter dem Player nichts", r0, refreshes())
            // Erst wenn die Meldungen des Players beim Server sind: sonst kaeme noch einmal die alte Stelle
            close()
            idle(2_000)
            assertEquals("vor der Bestaetigung noch nicht", r0, refreshes())
            screen.runOnUiThread { model().playbackConfirmed(AppModel.PlaybackDone(setOf(movie.id), emptySet())) }
            idle(100)
            assertEquals("nach dem Schliessen, einmal", r0 + 1, refreshes())
            idle(60_000)
            assertEquals(r0 + 1, refreshes())

            // Nur die Viertelstunde, und der Player ging zu, ohne dass etwas spielte
            play()
            idle(16 * 60_000L)
            assertEquals(r0 + 1, refreshes())
            close()
            idle(6_000)
            assertEquals("die Viertelstunde nachgeholt", r0 + 2, refreshes())

            // War nichts faellig, laedt das Schliessen nichts
            play()
            idle(30_000)
            close()
            idle(30_000)
            assertEquals("nichts faellig", r0 + 2, refreshes())
        } finally {
            if (PlaybackHost.isActive) close()
        }
    }
}
