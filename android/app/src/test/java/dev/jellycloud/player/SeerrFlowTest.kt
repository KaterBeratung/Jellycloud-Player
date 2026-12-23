package dev.jellycloud.player

import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Seerr (K11) durch die Oberflaeche gegen den Seerr-Nachbau des Testservers: verbinden (ohne Passwort hier nicht erlaubt: kein https, kein Heimnetz),
 * mit Passwort verbinden, Suche mit "Nicht in der Bibliothek", Seite eines Seerr-Titels, Staffeln anfragen, Reiter Anfragen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1000dp-port-night-xxhdpi")
class SeerrFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun verbindenSuchenAnfragen() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }

        // Anfragen ohne Seerr: der Weg in die Einstellungen
        screen.onNode(hasContentDescription("Anfragen") and hasClickAction()).performClick()
        waitText("Seerr nicht verbunden")
        screen.onNode(hasText("Seerr verbinden") and hasClickAction()).performClick()
        waitText("Oder mit Passwort")
        val fields = screen.onAllNodes(hasSetTextAction())
        fields[0].performTextClearance()
        fields[0].performTextInput(mock)
        // Ohne Passwort nur ueber https oder im Heimnetz (Robolectric meldet Mobilfunk)
        screen.onNode(hasText("Ohne Passwort verbinden") and hasClickAction()).performClick()
        waitText("Melde dich hier mit Konto und Passwort an.")
        // Felder: interne und externe Adresse (seit 1.2.49), Konto (vorbelegt), Passwort
        fields[3].performTextInput("demo")
        screen.onNode(hasText("Mit Passwort verbinden") and hasClickAction()).performClick()
        try {
            screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        } catch (e: Throwable) {
            throw AssertionError("Stand ${model().seerr.connection.value}; Texte: " + screen.onRoot().printToString(maxDepth = 60).lines()
                .filter { "Text" in it || "EditableText" in it }.joinToString("\n"), e)
        }
        // Nach dem Verbinden einmal die Frage nach den Mitteilungen des Systems (Android hat noch nicht entschieden)
        try {
            waitText("Mitteilungen aktivieren?")
        } catch (e: Throwable) {
            throw AssertionError("Mitteilungen ${model().notifications.state.value.let { "active=${it.active} offered=${it.offered} prefs=${it.preferences}" }} " +
                "Erlaubnis ${model().systemNotifications.permission(screen.activity)} Konto-Seerr ${model().account.value?.seerr?.url}", e)
        }
        screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { model().notifications.state.value.offered }
        waitText("Angemeldet als Demo")
        shot("seerr-einstellungen")
        // Gespeichert ist die Sitzung beim Profil, nie das Passwort
        val saved = model().account.value?.seerr
        assertNotNull(saved)
        assertEquals(mock, saved!!.url)

        // Suche: was es nicht gibt, steht unter "Nicht in der Bibliothek"
        screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        screen.onNode(hasSetTextAction()).performTextInput("glass")
        waitText("Nicht in der Bibliothek")
        waitText("The Glass Garden: Die Serie")
        shot("suche-seerr")

        // Eine Serie mit offenen Staffeln anfragen
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput("Wintersignale")
        // Die Karte, nicht das Suchfeld mit demselben Text
        val card = hasText("Wintersignale") and hasClickAction() and !hasSetTextAction()
        screen.waitUntil(20_000) { screen.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(card).performClick()
        waitText("Weitere Staffeln anfragen")
        shot("seerr-titel")
        screen.onNode(hasText("Weitere Staffeln anfragen") and hasClickAction()).performClick()
        waitText("Staffeln anfragen")
        // Staffel 1 ist schon da (Apple 117.2): eine Angabe mit Folgen und Stand, kein angehaktes, gesperrtes Kaestchen wie bis 1.2.71; waehlbar
        // sind nur "Alle offenen Staffeln", 2 und 3
        val taken = screen.onAllNodes(hasTestTag("takenSeason")).fetchSemanticsNodes()
        assertEquals(1, taken.size)
        screen.onNode(hasTestTag("takenSeason") and hasText("Staffel 1") and hasText("8 Folgen") and hasContentDescription("Verfügbar")).assertExists()
        assertTrue("kein Kaestchen, nichts zu tippen", taken[0].config.getOrNull(SemanticsProperties.ToggleableState) == null &&
            taken[0].config.getOrNull(SemanticsActions.OnClick) == null)
        val boxes = screen.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.Text).orEmpty().firstOrNull()?.text }
        assertEquals(listOf("Alle offenen Staffeln", "Staffel 2", "Staffel 3"), boxes)
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/staffelwahl.png")
        screen.onAllNodes(hasText("Staffeln anfragen", substring = true) and hasClickAction()).fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        screen.onNode(hasText("Staffeln anfragen", substring = true) and hasText("2", substring = true) and hasClickAction()).performClick()
        screen.waitUntil(20_000) { model().seerr.requestsTick.value > 0 }

        // Reiter Anfragen: die neue Anfrage steht da (Titel nachgeladen)
        screen.onNode(hasContentDescription("Anfragen", substring = true) and hasClickAction()).performClick()
        screen.onNode(hasContentDescription("Anfragen", substring = true) and hasClickAction()).performClick()
        waitText("Staffel")
        waitText("Wintersignale")
        shot("anfragen")
    }

    /**
     * "In Seerr oeffnen" im Menue "…" der Seite eines Seerr-Titels (seit 1.2.113): oeffnet die Seite des Titels bei Seerr ueber die verbundene Adresse, fuer
     * eine Serie und einen Film (dort hinter dem Trailer); ohne Browser auf dem Geraet geschieht nichts. Bilder seerr-menue und seerr-menue-tablet.
     */
    @Test fun inSeerrOeffnen() = seerrPages("seerr-menue")

    @Test @Config(qualifiers = "de-rDE-w800dp-h1280dp-port-night-xhdpi") fun inSeerrOeffnenAufDemTablet() = seerrPages("seerr-menue-tablet")

    private fun seerrPages(name: String) {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
        }
        val app = shadowOf(screen.activity)
        while (app.nextStartedActivity != null) Unit
        val more = hasContentDescription("Mehr") and hasClickAction()
        val entry = hasText("In Seerr öffnen") and hasClickAction()
        fun search(query: String, title: String) {
            // Nach "Zurueck" steht die Suche noch offen; dann heisst auch ihr Feld "Suche"
            if (screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()) {
                screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
            }
            screen.waitUntil(10_000) { screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
            screen.onNode(hasSetTextAction()).performTextClearance()
            screen.onNode(hasSetTextAction()).performTextInput(query)
            val card = hasText(title) and hasClickAction() and !hasSetTextAction()
            screen.waitUntil(20_000) { screen.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
            screen.onAllNodes(card)[0].performClick()
        }
        fun openMenu() {
            screen.waitUntil(20_000) { screen.onAllNodes(more).fetchSemanticsNodes().size == 1 }
            screen.onNode(more).performClick()
            screen.waitUntil(10_000) { screen.onAllNodes(entry).fetchSemanticsNodes().isNotEmpty() }
            screen.mainClock.advanceTimeBy(800)
            screen.waitForIdle()
        }
        fun opened(): Intent? {
            screen.onNode(entry).performClick()
            screen.waitForIdle()
            assertTrue("das Menue ist zu", screen.onAllNodes(entry).fetchSemanticsNodes().isEmpty())
            return app.nextStartedActivity
        }

        // Serie ohne Trailer: das Menue gibt es trotzdem
        search("Wintersignale", "Wintersignale")
        waitText("Weitere Staffeln anfragen")
        openMenu()
        val series = opened()
        assertEquals(Intent.ACTION_VIEW, series?.action)
        assertEquals("$mock/tv/2001", series?.dataString)
        assertNull("genau eine Seite", app.nextStartedActivity)

        // Kein Browser auf dem Geraet: nichts geschieht, die App laeuft weiter
        shadowOf(screen.activity.application).checkActivities(true)
        openMenu()
        assertNull(opened())
        shadowOf(screen.activity.application).checkActivities(false)
        waitText("Weitere Staffeln anfragen")

        // Film mit Trailer (ueber die Empfehlungen eines anderen): der Eintrag steht hinter dem Trailer
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        search("Matrix", "Mock Matrix Resurrection")
        val film = hasText("Trend Film Eins") and hasClickAction()
        screen.waitUntil(20_000) { screen.onAllNodes(more).fetchSemanticsNodes().size == 1 }
        screen.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Mock Matrix Resurrection"))).performScrollToNode(film)
        screen.onNode(film).performClick()
        screen.waitUntil(20_000) { screen.onAllNodes(hasText("Mock Matrix Resurrection")).fetchSemanticsNodes().isEmpty() }
        openMenu()
        val top = { m: SemanticsMatcher -> screen.onNode(m).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("hinter dem Trailer", top(entry) > top(hasText("Trailer") and hasClickAction()))
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        assertEquals("$mock/movie/7001", opened()?.dataString)
    }
}
