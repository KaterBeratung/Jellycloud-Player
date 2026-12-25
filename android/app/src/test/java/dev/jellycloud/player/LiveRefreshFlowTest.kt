package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import dev.jellycloud.player.app.AppModel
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
 * Mediathek zieht vor und beide ergeben ein Nachladen; im Hintergrund ist die Verbindung zu, zurueck wieder offen. Die Uhr ist die von Robolectric.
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

        // Hintergrund: Verbindung zu, eine geplante Meldung verfaellt; zurueck: wieder offen
        assertEquals(1, sent("library"))
        waitFor { model().liveReloadPending }
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        waitFor { sockets() == 0 }
        assertFalse("verworfen", model().liveReloadPending)
        assertEquals("im Hintergrund kommt nichts an", 0, sent("library"))
        idle(15_000)
        assertEquals(r0 + 2, refreshes())
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor { sockets() == 1 }
        assertTrue(true)
    }
}
