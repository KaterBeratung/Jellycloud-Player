package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * "Entdecken" unter Filme und Serien (Apple 116.13, Plan-Apple-B118 R9) gegen den Testserver: "Bibliothek wechseln" steht auch mit nur einer
 * Bibliothek da, darunter "Entdecken"; ohne Seerr der Weg zum Verbinden, verbunden laedt die Seite von selbst. "Liste und Filter": drei Listen, Genre
 * (nur "Beliebt"), "Nur Fehlende" (gemerkt, ohne neue Abfrage). Serien: weitere Seiten von selbst, Fehler mit "Erneut versuchen", abgelaufene
 * Anmeldung mit "Erneut anmelden". Bilder entdecken-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class DiscoverTest {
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
        debug("/__debug/reset?seerr=1")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val main get() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
    /** Wartet auf `ok` und arbeitet dabei die Schlange des Hauptthreads ab (die Antworten des Netzes setzen dort fort). */
    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            main.idle()
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                screen.onRoot().captureRoboImage("build/outputs/roborazzi/entdecken-fehler-${what.filter { it.isLetterOrDigit() }}.png")
                val texts = screen.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
                    .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                throw AssertionError("$what: nach $ms ms nicht erreicht (Menue ${menu()}, Seerr ${model().seerr.connection.value}, Texte $texts)")
            }
            Thread.sleep(20)
        }
    }
    /** Text oder Beschreibung (Stand-Etiketten sprechen ihren Stand als Beschreibung). */
    private fun seen(text: String) = screen.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun settle(ms: Long = 900) {
        main.idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        main.idle()
    }
    private fun shot(name: String) {
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private val inMenu = hasAnyAncestor(isPopup())
    /** Die Eintraege des offenen Menues (je Eintrag der erste Text: ohne die Angabe darunter). */
    private fun menu(): List<String> = screen.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
    private fun open(description: String) {
        screen.onNode(hasContentDescription(description) and hasClickAction()).performClick()
        until("Menue $description") { menu().isNotEmpty() }
        settle(400)
    }
    private fun pick(text: String) {
        screen.onNode(SemanticsMatcher("Eintrag $text") { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == text } and inMenu and hasClickAction())
            .performClick()
    }
    private fun pickAndClose(text: String) {
        pick(text)
        until("Menue zu") { screen.onAllNodes(isPopup()).fetchSemanticsNodes().isEmpty() }
    }
    private fun log() = debug("/__debug/discover")
    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Die Einstellungen ueberleben im selben Prozess den vorigen Test (DataStore): "Nur Fehlende" aus
        var job: kotlinx.coroutines.Job? = null
        screen.runOnUiThread { job = model().viewModelScope.launch { model().settings.update { it.copy(discoverOnlyMissing = false) } } }
        until("Einstellungen") { job?.isCompleted == true && !model().prefs.value.discoverOnlyMissing }
    }
    private fun connectSeerr() {
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
        until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        settle()
        if (seen("Nicht jetzt")) { screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick(); settle() }
    }

    @Test fun entdeckenUnterFilme() {
        signIn()
        screen.onNode(hasContentDescription("Filme") and hasClickAction()).performClick()
        until("Bibliothek") { seen(" Titel") }
        val heading = { text: String -> screen.onNode(hasText(text) and androidx.compose.ui.test.isHeading()).fetchSemanticsNode().boundsInRoot }
        val libraryTitle = heading("Filme")
        // "Bibliothek wechseln" auch mit nur einer Bibliothek; unter den Bibliotheken "Entdecken"
        open("Bibliothek wechseln")
        val entries = menu()
        assertEquals("Filme", entries.first())
        assertEquals("Entdecken", entries.last())
        shot("entdecken-menue-bibliothek")
        pickAndClose("Entdecken")
        // Ohne Seerr: der Weg zum Verbinden, "Liste und Filter" gesperrt, keine Angabe unter dem Titel
        until("ohne Seerr") { seen("Seerr nicht verbunden") && seen("Seerr verbinden") }
        screen.onNode(hasContentDescription("Liste und Filter")).assertIsNotEnabled()
        assertTrue("keine Liste ohne Seerr", !seen("Beliebt"))
        // Der Titel bleibt an seinem Platz, auch ohne Angabe darunter
        assertEquals("Titel springt nicht", libraryTitle.top, heading("Entdecken").top, 1f)
        shot("entdecken-ohne-seerr")

        // Seerr verbunden: die Seite laedt von selbst ("Beliebt"); Mock Arrival ist in der Mediathek
        connectSeerr()
        until("Beliebt") { seen("Mock Arrival") && seen("Mock Matrix Resurrection") }
        screen.onNode(hasContentDescription("Liste und Filter")).assertIsEnabled()
        assertTrue(seen("Beliebt"))
        assertTrue("Stand am Plakat", seen("Verfügbar"))
        assertTrue("gesperrte Titel fehlen", !seen("Trend Gesperrt"))
        assertEquals("Titel springt nicht", libraryTitle.top, heading("Entdecken").top, 1f)
        shot("entdecken-beliebt")

        // Liste und Filter
        open("Liste und Filter")
        assertEquals(listOf("Beliebt", "Im Trend", "Demnächst", "Genre", "Nur Fehlende"), menu())
        shot("entdecken-menue")
        pick("Genre")
        until("Genres") { menu().contains("Action") }
        assertEquals(listOf("Zurück", "Alle Genres", "Action", "Drama"), menu())
        shot("entdecken-genre")
        pickAndClose("Action")
        until("Action") { seen("Beliebt · Action") && !seen("Mock Matrix Resurrection") }
        assertTrue(seen("Mock Arrival"))
        assertTrue(log(), log().contains("\"genre\":28"))

        // Nur Fehlende (gemerkt): Mock Arrival ist da und faellt weg, ohne neue Abfrage (gezaehlt die mit Genre: die Startseite fragt ohne)
        val actionQueries = { Regex("\"genre\":28").findAll(log()).count() }
        val before = actionQueries()
        open("Liste und Filter")
        pickAndClose("Nur Fehlende")
        until("Nur Fehlende") { !seen("Mock Arrival") }
        assertTrue(model().prefs.value.discoverOnlyMissing)
        assertEquals("keine neue Abfrage", before, actionQueries())
        shot("entdecken-nur-fehlende")

        // Im Trend: das Genre faellt weg, im Menue gibt es keins
        open("Liste und Filter")
        pickAndClose("Im Trend")
        until("Im Trend") { seen("Trend Film Eins") && !seen("Beliebt") }
        assertTrue(!seen("Im Trend · Action"))
        open("Liste und Filter")
        assertTrue("${menu()}", "Genre" !in menu())
        pickAndClose("Im Trend")
        assertTrue(log(), log().contains("\"path\":\"/discover/movies\""))

        // Zurueck zur Bibliothek
        open("Bibliothek wechseln")
        pickAndClose("Filme")
        until("Bibliothek wieder da") { seen(" Titel") && !seen("Trend Film Eins") }
    }

    @Test fun serienNachladenFehlerUndAbgelaufen() {
        debug("/__debug/discover?extra=30")
        signIn()
        connectSeerr()
        screen.onNode(hasContentDescription("Serien") and hasClickAction()).performClick()
        until("Bibliothek") { seen(" Titel") }
        open("Bibliothek wechseln")
        assertEquals("Entdecken", menu().last())
        pickAndClose("Entdecken")
        // Die erste Seite fuellt den Bildschirm nicht: die zweite kommt von selbst; Wintersignale ist teilweise da
        until("Serien") { seen("Wintersignale") }
        until("Seite 2") { log().contains("\"path\":\"/discover/tv\",\"page\":2") }
        assertTrue(seen("Teilweise"))
        shot("entdecken-serien")

        // Nur Fehlende behaelt teilweise vorhandene Serien (es fehlen Staffeln)
        open("Liste und Filter")
        pickAndClose("Nur Fehlende")
        settle()
        assertTrue(seen("Wintersignale"))

        // Fehler beim Wechsel: der Grund und "Erneut versuchen"
        debug("/__debug/discover?error=1")
        open("Liste und Filter")
        pickAndClose("Demnächst")
        until("Fehler") { seen("Erneut versuchen") && !seen("Wintersignale") }
        shot("entdecken-fehler-seite")
        debug("/__debug/discover?error=0")
        screen.onNode(hasText("Erneut versuchen") and hasClickAction()).performClick()
        until("wieder da") { seen("Entdeckt") && seen("Demnächst") }

        // Abgelaufene Anmeldung: der naechste Wechsel scheitert mit 401, die Seite bietet "Erneut anmelden"
        debug("/__debug/mode?set=expired")
        open("Liste und Filter")
        pickAndClose("Beliebt")
        until("abgelaufen") { seen("Seerr-Anmeldung abgelaufen") && seen("Erneut anmelden") }
        assertEquals(SeerrHub.Status.UNAUTHORIZED, model().seerr.connection.value.status)
        shot("entdecken-abgelaufen")
    }
}
