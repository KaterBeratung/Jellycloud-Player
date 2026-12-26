package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Neuerungen der App (Plan-Apple-B115 N4, Apple 115.10) wie nach einem Update: ein Profil, das schon vor dem Update gespeichert war (hier aus der
 * Uebernahme der alten App, dem ersten Start mit vorhandenem Profil), bekommt die Neuerungen. Die Kapsel "Neu: … · +2" erscheint einmal, ohne Seerr
 * gibt es die Mitteilungen im Profilmenue mit "3 neue"; jede Neuerung fuehrt an ihre Stelle (Profil, Einstellungen › Mediatheken, Reiter Filme) und ist
 * dann gelesen; "Alle entfernen" leert die Liste, die leere Seite und die Einstellungen sagen, was ohne Seerr gilt.
 */
@OptIn(ExperimentalEncodingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class NewsFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    private val mock = System.getProperty("jc.mock").orEmpty()

    // Das Profil muss da sein, bevor die Regel die Activity startet (das App-Modell bereitet beim ersten Start die vorhandenen Profile vor)
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            // Eigene Ablage der Mitteilungen: das Merkmal "schon vorbereitet" liegt dort, nicht in den Einstellungen der App (die behaelt Robolectric
            // zwischen Tests; so kam im vollen Lauf keine Neuerung)
            useTestAccounts(temp.root)
            if (mock.isEmpty()) return
            val text = runBlocking {
                val probe = JellyfinClient.probe(mock)
                val auth = JellyfinClient(probe.url, deviceId = "news-device-1").authenticateByName("demo", "demo")
                val token = "plain:" + Base64.encode(auth.accessToken.toByteArray())
                """{ "version": 10, "deviceId": "news-device-1", "activeServerId": "b",
                     "servers": [{ "id": "b", "url": "${probe.url}", "name": "Mock", "userId": "${auth.user.id}", "userName": "demo", "token": "$token" }] }"""
            }
            AppModel.legacySource = { LegacyImportTest.FakeSource(text) }
        }
    }).around(screen)

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val main get() = shadowOf(Looper.getMainLooper())
    private fun waitText(text: String, ms: Long = 20_000) = screen.waitForText(text, ms)
    private fun settle(ms: Long = 800) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun shot(name: String) {
        settle(1000)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private fun back() {
        screen.onNode(hasContentDescription("Zurück") and hasClickAction()).performClick()
        settle()
    }
    private fun card(title: String) = screen.onNode(hasText(title) and hasClickAction())
    private fun notice() = model().notifications.state.value.notice

    private fun capsule() = screen.onAllNodes(hasTestTag("newsNotice")).fetchSemanticsNodes().isNotEmpty()

    /**
     * Wartet Bild fuer Bild auf `ok`, bei angehaltener Uhr der Oberflaeche (vorher `mainClock.autoAdvance = false`): sonst liessen die Animationen der
     * ladenden Startseite die vier Sekunden der Kapsel verstreichen, bevor der Test hinsieht (wie SecondAddressFlowTest).
     */
    private fun frames(what: String, ms: Long = 30_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) {
                val s = model().notifications.state.value
                throw AssertionError("$what: Kapsel ${capsule()}, Profil ${s.profile == model().account.value?.id}, neu ${s.notice}, Kapsel aus ${s.announce}, " +
                    "Adresse ${model().addressNotice.value}/${model().addressNoticeDue.value}, Fortsetzen ${model().handoff.feed.value.offers.size}, " +
                    "Player ${dev.jellycloud.player.app.PlaybackHost.open.value}, da ${s.available}, Eintraege ${s.entries.size}, " +
                    "Profil ${model().account.value?.id}, Ablage " +
                    java.io.File(temp.root, "notifications").listFiles()?.joinToString { it.name + "=" + it.readText() })
            }
            main.idle()
            screen.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
    }

    @Test fun neuerungenNachDemUpdate() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        screen.mainClock.autoAdvance = false
        frames("angemeldet") { model().phase.value != AppModel.Phase.LAUNCHING }
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)

        // Die Kapsel nennt die erste Neuerung und wie viele noch kommen; erschienen, kommt sie fuer diese Lieferung nicht wieder
        frames("Kapsel") { capsule() }
        screen.onNode(hasTestTag("newsNotice") and hasContentDescription("Neu: Zwei Adressen je Profil · +3")).assertExists()
        assertTrue(model().notifications.state.value.announce.isEmpty())
        assertEquals(4, notice())
        screen.mainClock.advanceTimeBy(1_000)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/neuerungen-kapsel.png")
        assertTrue("nach 1 s noch da", capsule())

        // Antippen oeffnet die Mitteilungen: vier Neuerungen, je mit Symbol statt Plakat
        screen.onNode(hasTestTag("newsNotice")).performClick()
        screen.mainClock.autoAdvance = true
        waitText("Nach Buchstaben filtern")
        waitText("Zwei Adressen je Profil")
        waitText("Filter und Sortierung merken")
        waitText("Kurzbefehle am App-Symbol")
        shot("neuerungen-liste")

        // Kurzbefehle am App-Symbol (N5): ohne Ziel, Antippen merkt sie nur als gelesen, die Mitteilungen bleiben stehen
        card("Kurzbefehle am App-Symbol").performClick()
        screen.waitUntil(5_000) { notice() == 3 }
        settle()
        waitText("Zwei Adressen je Profil")

        // Profil: die Seite des aktiven Profils mit der externen Adresse; die Neuerung ist gelesen
        card("Zwei Adressen je Profil").performClick()
        waitText("Externe Adresse")
        screen.waitUntil(5_000) { notice() == 2 }
        back()
        // Einstellungen › Mediatheken mit dem Schalter
        card("Filter und Sortierung merken").performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Filter und Sortierung merken") and isToggleable()).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { notice() == 1 }
        back()
        // Filme: der Reiter auf seiner ersten Seite (mit dem Menue "Sortieren", in dem "A–Z" steht)
        card("Nach Buchstaben filtern").performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasContentDescription("Sortieren") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { notice() == 0 }

        // Zurueck auf Start liegen die Mitteilungen noch obenauf (nur der Pfad von Filme wurde geleert, wie bei Apple); "Alle entfernen" leert sie
        screen.onNode(hasContentDescription("Start")).performClick()
        settle()
        waitText("Nach Buchstaben filtern")
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        waitText("Alle entfernen")
        screen.onNode(hasText("Alle entfernen") and hasClickAction()).performClick()
        waitText("Keine Mitteilungen")
        waitText("Hier stehen Neuerungen der App und, wenn Seerr verbunden ist")
        assertTrue(model().notifications.state.value.entries.isEmpty())
        shot("neuerungen-leer")
        back()
        // Ohne Seerr gibt es die Mitteilungen weiter im Profilmenue (ohne Zahl: nichts Neues)
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Mitteilungen")
        assertTrue("ohne Zahl", screen.onAllNodesWithText("neue", substring = true).fetchSemanticsNodes().isEmpty())
        shot("neuerungen-profilmenue")

        // Einstellungen: "Mitteilungen" ohne Wert; die Seite sagt, was ohne Seerr gilt
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Neuerungen und Anfragen")
        assertTrue("ohne Seerr kein Wert", screen.onAllNodesWithText("Nicht verfügbar").fetchSemanticsNodes().isEmpty())
        screen.onNode(hasText("Mitteilungen") and hasClickAction()).performClick()
        waitText("Hier erscheinen Neuerungen der App.")
        shot("neuerungen-einstellungen")
    }
}
