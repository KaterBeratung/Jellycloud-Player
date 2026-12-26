package dev.jellycloud.player

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.os.Looper
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.QuickActionActivity
import dev.jellycloud.player.app.QuickActionInbox
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.QuickActions
import dev.jellycloud.player.playback.PlayerActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Kurzbefehle am App-Symbol (Plan-Apple-B115 N5, Apple 115.1) gegen den Testserver: nach der Anmeldung stehen "Weiterschauen" (mit dem Titel aus der
 * Startseite) und "Suche" am Symbol, mit Seerr dazu "Anfragen"; abgemeldet keiner. Das Antippen geht ueber die Zwischenstation (`QuickActionActivity`):
 * Suche mit Fokus im Feld, Anfragen auf ihrem Reiter, Weiterschauen startet den Player; ein Titel eines anderen Profils und ein Kurzbefehl bei
 * laufendem Player tun nichts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class QuickActionFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun pumped(cond: () -> Boolean): Boolean {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        return cond()
    }
    private fun waitFor(ms: Long = 20_000, cond: () -> Boolean) = screen.waitUntil(ms) { pumped(cond) }
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private val manager get() = screen.activity.getSystemService(ShortcutManager::class.java)
    private fun shortcuts(): List<ShortcutInfo> = manager.dynamicShortcuts.sortedBy { it.rank }
    private fun ids() = shortcuts().map { it.id }

    /** Tippt einen Kurzbefehl an, wie es der Starter tut: sein Intent startet die Zwischenstation (das System gibt NEW_TASK dazu). */
    private fun tap(intent: Intent): Intent? {
        val trampoline = Robolectric.buildActivity(QuickActionActivity::class.java, Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).create()
        assertTrue("die Zwischenstation geht sofort", trampoline.get().isFinishing)
        // Ohne vorhandene Aufgabe startet sie die App wie vom Symbol (Robolectric kennt keine Aufgaben)
        val next = shadowOf(trampoline.get()).nextStartedActivity
        trampoline.destroy()
        return next
    }
    private fun tap(id: String) = tap(shortcuts().single { it.id == id }.intent!!)

    @Test fun kurzbefehleAmAppSymbol() {
        waitFor(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        assertTrue("abgemeldet keiner", manager.dynamicShortcuts.isEmpty())
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        waitFor { model().phase.value == AppModel.Phase.SIGNED_IN }
        val profile = model().account.value!!.id

        // Nach dem Laden der Startseite: Weiterschauen (mit dem Titel) und Suche; ohne Seerr keine Anfragen
        waitFor { ids() == listOf(QuickActions.Action.RESUME.id, QuickActions.Action.SEARCH.id) }
        val resume = shortcuts()[0]
        val entry = model().quickActionEntries.value[0]
        assertEquals("Weiterschauen", resume.shortLabel)
        assertTrue("Titel als lange Beschriftung: ${resume.longLabel}", !entry.subtitle.isNullOrBlank() && resume.longLabel == entry.subtitle)
        assertEquals("Suche", shortcuts()[1].shortLabel)
        val intent = resume.intent!!
        assertEquals(QuickActionActivity::class.java.name, intent.component?.className)
        assertEquals(QuickActions.Action.RESUME.id, intent.action)
        assertEquals(QuickActions.profileKey(profile), intent.getStringExtra(QuickActions.KEY_PROFILE))
        assertNotNull(intent.getStringExtra(QuickActions.KEY_ITEM))
        // Der Intent nennt nur Titel und Kennwert des Profils: keine Adresse, kein Benutzer, keine Sitzung
        assertEquals(setOf(QuickActions.KEY_ITEM, QuickActions.KEY_PROFILE), intent.extras!!.keySet())

        // Mit Seerr kommt "Anfragen" dazu
        onMain { model().seerr.connect(mock, "demo", "demo") }
        waitFor { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        waitFor { ids() == QuickActions.Action.entries.map { it.id } }
        assertEquals("Anfragen", shortcuts()[2].shortLabel)

        // Suche: der Reiter mit dem Fokus im Feld; die Zwischenstation startet die App, wenn sie keine Aufgabe findet
        val launch = tap(QuickActions.Action.SEARCH.id)
        assertEquals(MainActivity::class.java.name, launch?.component?.className)
        waitFor { QuickActionInbox.pending.value == null && screen.onAllNodes(hasText("Suche") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(hasSetTextAction()).assertIsFocused()
        shot("kurzbefehl-suche")

        // Anfragen: ihr Reiter
        tap(QuickActions.Action.REQUESTS.id)
        waitFor { screen.onAllNodes(hasText("Anfragen") and isSelected()).fetchSemanticsNodes().isNotEmpty() }

        // Ein "Weiterschauen" eines anderen Profils: nichts (kein Profilwechsel von selbst, nichts aus einem anderen Profil)
        shadowOf(screen.activity).clearNextStartedActivities()
        tap(Intent(intent).putExtra(QuickActions.KEY_PROFILE, "000000000000"))
        waitFor { QuickActionInbox.pending.value == null }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertFalse(PlaybackHost.isActive)
        assertNull(shadowOf(screen.activity).nextStartedActivity)

        // Weiterschauen: der Titel kommt mit seinem Stand vom Server, der Player startet
        tap(intent)
        var started: Intent? = null
        waitFor {
            started = started ?: shadowOf(screen.activity).nextStartedActivity
            started != null
        }
        assertEquals(PlayerActivity::class.java.name, started!!.component?.className)
        assertTrue(PlaybackHost.isActive)

        // Laeuft der Player, bleibt es dabei: ein weiterer Kurzbefehl verfaellt (er kaeme sonst nach dem Schliessen hinterher)
        tap(QuickActions.Action.SEARCH.id)
        assertNull(QuickActionInbox.pending.value)
        val player = Robolectric.buildActivity(PlayerActivity::class.java, started).setup()
        player.get().closeFromHost()
        waitFor { !PlaybackHost.isActive }
        player.pause().stop().destroy()
        assertTrue("noch auf Anfragen", screen.onAllNodes(hasText("Anfragen") and isSelected()).fetchSemanticsNodes().isNotEmpty())

        // Abgemeldet: keiner mehr am Symbol
        screen.runOnUiThread { model().signOut() }
        waitFor { model().phase.value == AppModel.Phase.SIGNED_OUT }
        waitFor { manager.dynamicShortcuts.isEmpty() }
    }

    /** Angetippt und das Handy gleich quer genommen: der Titel wird weiter geholt, und der Player geht in dem Fenster auf, das dann da ist. */
    @Test fun weiterschauenBeimDrehen() {
        waitFor(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        waitFor { ids().firstOrNull() == QuickActions.Action.RESUME.id }
        debug("/__debug/delay?lists=hold")
        tap(QuickActions.Action.RESUME.id)
        waitFor { QuickActionInbox.pending.value == null }
        screen.activityRule.scenario.recreate()
        repeat(5) { pumped { true } }
        assertFalse("der Titel kommt noch", PlaybackHost.isActive)
        debug("/__debug/delay?lists=0")
        waitFor { PlaybackHost.isActive }
        assertEquals("im neuen Fenster", PlayerActivity::class.java.name, shadowOf(screen.activity).nextStartedActivity?.component?.className)
    }

    /** Die drei Symbole am App-Symbol (adaptiv: der Starter gibt ihnen seine Form, hier die Maske des Systems), als Bild zum Ansehen. */
    @Test fun symbole() {
        val size = 192
        val out = android.graphics.Bitmap.createBitmap(size * 3 + 64, size + 32, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.rgb(242, 242, 247))
        listOf(R.drawable.ic_shortcut_resume, R.drawable.ic_shortcut_search, R.drawable.ic_shortcut_requests).forEachIndexed { i, id ->
            val d = screen.activity.getDrawable(id)!!
            assertTrue("adaptiv ab Android 8", d is android.graphics.drawable.AdaptiveIconDrawable)
            d.setBounds(16 + i * (size + 16), 16, 16 + i * (size + 16) + size, 16 + size)
            d.draw(canvas)
        }
        java.io.File("build/outputs/roborazzi").mkdirs()
        java.io.FileOutputStream("build/outputs/roborazzi/kurzbefehl-symbole.png").use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After fun aufraeumen() {
        if (mock.isEmpty()) return
        debug("/__debug/delay?lists=0")
        debug("/__debug/reset?all=1")
    }
}
