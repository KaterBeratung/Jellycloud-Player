package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.time.Duration

/**
 * Menues und Melden nach Apple 121.10 und 119.10 (Plan-Apple-B132 S3) gegen den Testserver:
 * - Sortieren: "Jahr" statt "Erscheinungsjahr", der Haken an der gewaehlten mit ihrer Richtung, dieselbe noch einmal kehrt die Richtung um.
 * - "Problem melden": ein Fehler steht oben im Blatt, ueber der Wahl der Art (unten verdeckte ihn die Tastatur); gesendet schliesst das Blatt und
 *   der Hinweis sagt "Gemeldet. Danke!". Was unterwegs ist, kommt auch nach dem Zurueckgehen an; der Entwurf uebersteht das Drehen.
 * Bilder mediathek-sortieren-symbole.png, melden-fehler-oben.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class FilterMenuAndReportTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()

    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
    private fun state() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { it.body?.string().orEmpty() }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1")
    }
    @After fun aufraeumen() { if (mock.isNotEmpty()) { debug("/__debug/reset?seerr=1"); debug("/__debug/fault?clear=1") } }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val main get() = shadowOf(Looper.getMainLooper())
    /** Wartet auf `ok` und arbeitet dabei die Schlange des Hauptthreads ab (die Antworten des Netzes setzen dort fort). */
    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            main.idleFor(Duration.ofMillis(20))
            screen.mainClock.advanceTimeBy(20)
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                screen.onRoot().captureRoboImage("build/outputs/roborazzi/filtermenue-fehler-${what.filter { it.isLetterOrDigit() }}.png")
                val texts = screen.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
                    .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                throw AssertionError("$what: nach $ms ms nicht erreicht (Texte $texts, Hinweis ${ShadowToast.getTextOfLatestToast()})")
            }
            Thread.sleep(20)
        }
    }
    private fun seen(text: String) = screen.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun settle(ms: Long = 900) {
        main.idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        main.idle()
    }
    private val inMenu = hasAnyAncestor(isPopup())
    private fun menu(): List<String> = screen.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }

    private fun signIn(seerr: Boolean = false) {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        if (seerr) {
            onMain { model().seerr.connect(mock, "demo", "demo") }
            until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        }
    }

    private fun openSort(): List<String> {
        screen.onNode(hasContentDescription("Sortieren") and hasClickAction()).performClick()
        until("Menue Sortieren") { menu().isNotEmpty() }
        settle(400)
        return menu()
    }

    private fun pick(label: String) {
        screen.onNode(inMenu and hasClickAction() and hasText(label)).performClick()
        until("Menue zu nach $label") { menu().isEmpty() }
    }

    @Test fun sortierenMitJahrUndRichtung() {
        signIn()
        screen.onNode(hasContentDescription("Filme")).performClick()
        until("Mediathek") { seen(" Titel") }
        settle()
        val first = openSort()
        assertEquals("Sortierungen, Name gewaehlt (aufsteigend)", listOf("Name ↑", "Hinzugefügt", "Jahr", "Bewertung"), first)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-sortieren-symbole.png")
        pick("Jahr")
        assertEquals("Jahr beginnt absteigend", "Jahr ↓", openSort()[2])
        pick("Jahr ↓")
        val again = openSort()
        assertEquals("dieselbe Sortierung noch einmal kehrt die Richtung um", "Jahr ↑", again[2])
        assertFalse("kein Erscheinungsjahr mehr: $again", again.any { it.startsWith("Erscheinungsjahr") })
        pick("Name")
    }

    private val send = hasText("Melden") and hasClickAction()
    /** Zu ist das Blatt erst ohne seine Ueberschrift: der Knopf "Melden" verliert seine Schrift schon waehrend des Sendens (Ladekreis). */
    private fun sheetOpen() = screen.onAllNodes(hasText("Problem melden") and isHeading()).fetchSemanticsNodes().isNotEmpty()
    private fun issues() = org.json.JSONObject(state()).getJSONObject("seerr").getJSONArray("issues")

    /** Angemeldet mit Seerr, auf der Detailseite von "Paper Moons" (bei Seerr bekannt) das Blatt "Problem melden". */
    private fun openReport() {
        debug("/__debug/permissions?set=${1072 + 4194304}") // Recht "Probleme melden" dazu
        signIn(seerr = true)
        until("Seerr-Benutzer") { model().seerr.user.value != null }
        screen.onNode(hasContentDescription("Filme")).performClick()
        until("Mediathek") { seen(" Titel") }
        // "Paper Moons" liegt weiter unten im Raster
        val paperMoons = hasText("Paper Moons") and hasClickAction()
        screen.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(paperMoons)
        settle(400)
        screen.onNode(paperMoons).performClick()
        until("Detailseite") { screen.onAllNodes(hasContentDescription("Mehr") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle()
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        until("Menue") { menu().contains("Problem melden") }
        screen.onNode(inMenu and hasClickAction() and hasText("Problem melden")).performClick()
        until("Blatt Problem melden") { screen.onAllNodes(send).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    @Test fun meldenFehlerObenUndDanke() {
        openReport()

        // Seerr antwortet nicht: der Fehler steht oben im Blatt, ueber der Wahl der Art
        debug("/__debug/mode?set=down")
        screen.onNode(send).performClick()
        until("Fehler im Blatt") { screen.onAllNodes(hasTestTag("reportIssueError")).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        val errorNode = screen.onNode(hasTestTag("reportIssueError")).fetchSemanticsNode()
        // Die Art "Video" im selben Blatt (die Seite darunter kann das Wort auch tragen)
        val sheet = generateSequence(errorNode) { it.parent }.last().id
        val kind = screen.onAllNodes(hasText("Video") and hasClickAction()).fetchSemanticsNodes()
            .single { n -> generateSequence(n) { it.parent }.last().id == sheet }.boundsInRoot
        val error = errorNode.boundsInRoot
        assertTrue("Fehler ueber der Wahl der Art: Fehler $error, Art $kind", error.bottom <= kind.top)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/melden-fehler-oben.png")

        // Wieder erreichbar: gesendet schliesst das Blatt, der Hinweis dankt
        debug("/__debug/mode?set=ok")
        screen.onNode(send).performClick()
        until("Blatt zu") { !sheetOpen() }
        assertEquals("eine Meldung bei Seerr: ${issues()}", 1, issues().length())
        until("Hinweis") { ShadowToast.getTextOfLatestToast() == "Gemeldet. Danke!" }
    }

    /**
     * Die Anmeldung bei Seerr ist abgelaufen: der Satz im Blatt mit dem Weg zur neuen Anmeldung daneben. Art und Text gehen dabei nicht verloren: zurueck
     * aus den Einstellungen steht das Blatt noch da. Bis 1.2.128 stand nur der Grund da, ohne Weg.
     */
    @Test fun meldenMitAbgelaufenerAnmeldung() {
        openReport()
        val inSheet = hasAnyAncestor(isDialog())
        screen.onNode(inSheet and hasClickAction() and hasText("Ton")).performClick()
        screen.onNode(inSheet and hasSetTextAction()).performTextInput("Ab Minute 12 stumm")
        debug("/__debug/mode?set=expired")
        screen.onNode(send).performClick()
        until("Satz im Blatt") { screen.onAllNodes(hasTestTag("reportIssueError")).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        assertTrue("der gemeinsame Satz", seen("Seerr-Anmeldung abgelaufen. Melde dich in den Einstellungen neu bei Seerr an."))
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/melden-abgelaufen.png")
        screen.onNode(inSheet and hasText("Erneut anmelden") and hasClickAction()).performClick()
        until("Einstellungen von Seerr") { seen("Mit Passwort anmelden") }
        assertFalse("die Einstellungen liegen nicht unter dem Blatt", sheetOpen())
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        until("Blatt wieder da") { sheetOpen() }
        settle()
        assertFalse("neu angemeldet, ist der Satz erledigt", seen("Seerr-Anmeldung abgelaufen"))
        screen.onNode(inSheet and hasClickAction() and hasText("Ton")).assertIsSelected()
        assertTrue("der Text steht noch da", seen("Ab Minute 12 stumm"))
        screen.onNode(send).performClick()
        until("Blatt zu") { !sheetOpen() }
        assertEquals("eine Meldung bei Seerr: ${issues()}", 1, issues().length())
    }

    /** "Melden" gedrueckt, und waehrend die Meldung unterwegs ist, das Blatt zu und zurueck in die Mediathek. */
    private fun sendAndLeave() {
        openReport()
        debug("/__debug/delay?writes=hold")
        screen.onNode(send).performClick()
        until("Meldung unterwegs") { "held POST /api/v1/issue" in state() }
        screen.onNode(hasText("Abbrechen") and hasClickAction()).performClick()
        until("Blatt zu") { !sheetOpen() }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        until("Detailseite zu") { screen.onAllNodes(hasContentDescription("Mehr") and hasClickAction()).fetchSemanticsNodes().isEmpty() }
        settle()
    }

    /** Die Meldung geht hinaus, auch wenn man gleich zurueckgeht (bis 1.2.127 brach sie mit der Seite ab); der Hinweis dankt trotzdem. */
    @Test fun meldungGehtNachDemZurueckHinaus() {
        sendAndLeave()
        debug("/__debug/delay?writes=0")
        until("Hinweis") { ShadowToast.getTextOfLatestToast() == "Gemeldet. Danke!" }
        assertEquals("eine Meldung bei Seerr: ${issues()}", 1, issues().length())
    }

    /** Scheitert sie erst, wenn das Blatt schon zu ist, sagt es ein Hinweis: die Zeile im Blatt saehe niemand mehr. */
    @Test fun gescheiterteMeldungSagtEsNachDemZurueck() {
        sendAndLeave()
        debug("/__debug/mode?set=down")
        debug("/__debug/delay?writes=0")
        until("Hinweis") { ShadowToast.getTextOfLatestToast() == "Melden fehlgeschlagen. Server antwortet nicht." }
        assertEquals("keine Meldung bei Seerr: ${issues()}", 0, issues().length())
    }

    /** Das Geraet dreht sich, waehrend man schreibt (die Aktivitaet beginnt neu): Blatt, Art und Text stehen noch da und gehen so hinaus. */
    @Test fun entwurfUeberstehtDasDrehen() {
        openReport()
        val inSheet = hasAnyAncestor(isDialog())
        screen.onNode(inSheet and hasClickAction() and hasText("Ton")).performClick()
        screen.onNode(inSheet and hasSetTextAction()).performTextInput("Ab Minute 12 stumm")
        settle(400)
        screen.activityRule.scenario.recreate()
        until("Blatt nach dem Drehen") { sheetOpen() }
        settle()
        assertTrue("der Text steht noch da", seen("Ab Minute 12 stumm"))
        screen.onNode(inSheet and hasClickAction() and hasText("Ton")).assertIsSelected()
        screen.onNode(send).performClick()
        until("Blatt zu") { !sheetOpen() }
        val sent = issues().getJSONObject(0)
        assertEquals("Ton (2) mit dem Text: $sent", 2 to "Ab Minute 12 stumm", sent.getInt("issueType") to sent.getString("message"))
    }
}
