package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.playback.PlayerActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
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
 * "Auf diesem Geraet fortsetzen" und "Laeuft gerade" (K14) gegen den Testserver: eine gestellte Wiedergabe auf einem anderen Geraet desselben Kontos
 * erscheint als Kapsel unten auf der Startseite und im Knopf "Läuft gerade"; die Karte pausiert das andere Geraet (Fernbedienung, nur Pause/Unpause);
 * "Hier fortsetzen" haelt es an und startet den Player hier an der Stelle, die es beim Anhalten gemeldet hat. Ein fremdes Konto wird nie angeboten.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class HandoffFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
    private fun log() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { it.body?.string().orEmpty() }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset")
        debug("/__debug/session?clear=1")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    /** Laesst die Uhr des Hauptfadens laufen (Wartezeiten der Uebernahme auf Dispatchers.Main), dann die Bedingung. */
    private fun pumped(cond: () -> Boolean): Boolean {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        return cond()
    }
    private fun waitFor(ms: Long = 20_000, cond: () -> Boolean) = screen.waitUntil(ms) { pumped(cond) }
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasDescription(text: String) = screen.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun fortsetzenUndFernbedienung() {
        // Ein anderes Konto schaut auch: nie angeboten (der Knopf "Läuft gerade" nennt ohne Verwaltungsrechte nur das eigene Konto)
        debug("/__debug/session?device=Lenas%20iPad&user=other")
        val created = debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        val itemId = Regex("\"item\":\"([^\"]+)\"").find(created)!!.groupValues[1]

        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }

        // Die Kapsel unten und "Läuft gerade" oben
        waitFor { has("Läuft auf Wohnzimmer Apple TV") }
        waitFor { hasDescription("Läuft gerade, 1 Stream") }
        assertTrue("ein fremdes Konto wird nicht angeboten", !has("Lenas iPad"))
        shot("fortsetzen-kapsel")
        // "Läuft gerade" ist so gross wie das Profil daneben und steht auf derselben Hoehe (W5, 1.2.59; bis 1.2.58 ein groesserer, dunkler Knopf)
        val now = screen.onNode(hasContentDescription("Läuft gerade, 1 Stream") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val profile = screen.onNode(hasContentDescription("Profil: ", substring = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("Läuft gerade $now, Profil $profile", kotlin.math.abs(now.width - profile.width) < 1f && kotlin.math.abs(now.height - profile.height) < 1f &&
            kotlin.math.abs(now.center.y - profile.center.y) < 1f)

        // "Läuft gerade": ein Blatt mit dem Stream (Konto · Programm · Geraet, Titel, Stelle)
        screen.onNode(hasContentDescription("Läuft gerade, 1 Stream") and hasClickAction()).performClick()
        waitFor { has("Jellycloud · Wohnzimmer Apple TV") }
        shot("laeuft-gerade")
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !has("Jellycloud · Wohnzimmer Apple TV") }

        // Aufklappen: Steuerkarte mit Pause und "Hier fortsetzen"
        screen.onNode(hasContentDescription("Läuft auf Wohnzimmer Apple TV", substring = true) and hasClickAction()).performClick()
        waitFor { has("Hier fortsetzen") }
        shot("fortsetzen-karte")

        // Fernbedienung: Pause am anderen Geraet (nie PlayPause); danach zeigt der Knopf "abspielen"
        screen.onNode(hasContentDescription("Auf „Wohnzimmer Apple TV“ pausieren") and hasClickAction()).performClick()
        waitFor { log().contains("\"RemotePlaystate\"") && log().contains("\"Command\":\"Pause\"") }
        waitFor { hasDescription("Auf „Wohnzimmer Apple TV“ abspielen") }
        waitFor { has("Pausiert") }

        // "Hier fortsetzen": dort angehalten, hier startet der Player an der gemeldeten Stelle (rund 600 s)
        screen.onNode(hasText("Hier fortsetzen") and hasClickAction()).performClick()
        waitFor { log().contains("\"RemoteStop\"") }
        var started: android.content.Intent? = null
        waitFor(20_000) {
            started = started ?: shadowOf(screen.activity).nextStartedActivity
            started != null
        }
        val intent = started!!
        assertEquals("dev.jellycloud.player.playback.PlayerActivity", intent.component?.className)
        val startMs = intent.getLongExtra("startMs", -1)
        assertTrue("Start an der Stelle des anderen Geraets: $startMs", startMs in 595_000..700_000)
        assertNotNull(itemId)
        // Uebernommen: das Angebot ist erledigt
        waitFor { model().handoff.feed.value.offers.none { it.deviceName == "Wohnzimmer Apple TV" } }

        // Der Player oeffnet und schliesst wie ueblich (die Huelle gilt danach nicht mehr als belegt)
        val player = Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
        player.get().closeFromHost()
        waitFor { !PlaybackHost.isActive }
        player.pause().stop().destroy()
    }

    /**
     * Bild und Titel oeffnen den Titel (Plan-Apple-B118 R2, Apple 116.3): im Blatt "Läuft gerade" ist je Stream Bild mit Angaben ein Knopf (Pause und
     * Stelle stehen ausserhalb), eine Folge oeffnet ihre Serie und das Blatt geht zu; in der aufgeklappten Karte oeffnet der Film seine Seite und die Karte
     * klappt zu. Einen Titel, den das Konto nicht sehen darf, oeffnet die App nicht: ein Hinweis, die Startseite bleibt. (Die Bildadressen prueft
     * HandoffTest; Coil liest die SVG-Bilder des Testservers nicht.)
     */
    @Test fun bildUndTitelOeffnenDenTitel() {
        debug("/__debug/thumbs?on=1")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&title=Neon%20Harbor")
        debug("/__debug/session?device=iPad&series=Starfall%20Station&client=Jellycloud%20iPadOS&idle=3")

        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitFor { hasDescription("Läuft gerade, 2 Streams") }

        // Blatt: zwei Knoepfe mit Bild und Angaben; jeder nennt, was er oeffnet; Pause liegt nicht darin
        screen.onNode(hasContentDescription("Läuft gerade, 2 Streams") and hasClickAction()).performClick()
        waitFor { has("Jellycloud iPadOS · iPad") }
        val titles = screen.onAllNodes(hasTestTag("sessionTitle")).fetchSemanticsNodes()
        assertEquals(2, titles.size)
        assertEquals(setOf("Titel öffnen", "Serie öffnen"), titles.map { it.config[SemanticsActions.OnClick].label }.toSet())
        assertTrue("Pause steht neben dem Knopf, nicht darin",
            screen.onAllNodes(hasContentDescription("pausieren", substring = true) and hasAnyAncestor(hasTestTag("sessionTitle"))).fetchSemanticsNodes().isEmpty())
        assertTrue("Pause gibt es", hasDescription("Auf „Wohnzimmer Apple TV“ pausieren"))
        shot("sitzung-titel-blatt")

        // Die Folge oeffnet ihre Serie, das Blatt geht zu
        screen.onNode(hasTestTag("sessionTitle") and hasText("Starfall Station", substring = true)).performClick()
        waitFor { !has("Jellycloud iPadOS · iPad") }
        waitFor { detailShown() && has("Staffel 1") }
        shot("sitzung-titel-serie")
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !detailShown() }
        // Zurueck auf der Startseite laeuft die Abfrage wieder; das Blatt bleibt zu (bis 1.2.106 ging es unter Last einmal von selbst wieder auf)
        waitFor { hasDescription("Läuft gerade, 2 Streams") }
        assertTrue("Das Blatt bleibt zu", !has("Jellycloud iPadOS · iPad"))

        // Karte: der Film oeffnet seine Seite, die Karte klappt zu
        screen.onNode(hasContentDescription("Läuft auf 2 Geräten", substring = true) and hasClickAction()).performClick()
        waitFor { has("Hier fortsetzen") }
        assertEquals(2, screen.onAllNodes(hasTestTag("sessionTitle")).fetchSemanticsNodes().size)
        assertTrue("Hier fortsetzen steht neben dem Knopf, nicht darin",
            screen.onAllNodes(hasText("Hier fortsetzen") and hasAnyAncestor(hasTestTag("sessionTitle"))).fetchSemanticsNodes().isEmpty())
        shot("sitzung-titel-karte")
        screen.onNode(hasTestTag("sessionTitle") and hasText("Neon Harbor", substring = true)).performClick()
        waitFor { !has("Hier fortsetzen") }
        waitFor { detailShown() && !has("Staffel 1") }
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !detailShown() }

        // Ein Titel, den das Konto nicht sehen darf: Hinweis, die Startseite bleibt
        debug("/__debug/session?clear=1")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&title=Neon%20Harbor&hidden=1")
        waitFor { hasDescription("Läuft gerade, 1 Stream") }
        screen.onNode(hasContentDescription("Läuft gerade, 1 Stream") and hasClickAction()).performClick()
        waitFor { has("Jellycloud · Wohnzimmer Apple TV") }
        screen.onNode(hasTestTag("sessionTitle")).performClick()
        // Was nicht geschah, dahinter kurz der Grund (Apple `noteNotDone`, 121.5): der Server kennt den Titel fuer dieses Konto nicht
        waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Der Titel lässt sich gerade nicht öffnen. Eintrag nicht gefunden." }
        waitFor { !has("Jellycloud · Wohnzimmer Apple TV") }
        assertTrue("die Startseite bleibt", !detailShown())
    }

    /**
     * Ein Tipp auf einen Titel schliesst das Blatt "Läuft gerade", auch wenn seine Bewegung nach unten nicht zu Ende kommt (hier haelt ein Finger sie im
     * ersten Bild an): bis 1.2.106 blieb es dann gemerkt offen, lag ueber der Seite des Titels und ging bei der Rueckkehr auf die Startseite von selbst
     * wieder auf.
     */
    @Test fun tippAufTitelSchliesstDasBlattEndgueltig() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&title=Neon%20Harbor")
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitFor { hasDescription("Läuft gerade, 1 Stream") }
        screen.onNode(hasContentDescription("Läuft gerade, 1 Stream") and hasClickAction()).performClick()
        waitFor { has("Jellycloud · Wohnzimmer Apple TV") }
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()

        // Tipp auf den Titel; im ersten Bild der Bewegung liegt ein Finger auf dem Blatt und haelt sie an
        screen.mainClock.autoAdvance = false
        screen.onNode(hasTestTag("sessionTitle")).performClick()
        screen.mainClock.advanceTimeByFrame()
        screen.onNodeWithText("Läuft gerade").performTouchInput { down(center); up() }
        screen.mainClock.autoAdvance = true

        // Die Seite des Titels steht (die Startseite ist darunter fort), zurueck laeuft die Abfrage wieder
        waitFor { detailShown() }
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !detailShown() }
        waitFor { hasDescription("Läuft gerade, 1 Stream") }
        assertTrue("Das Blatt bleibt zu", !has("Jellycloud · Wohnzimmer Apple TV"))
    }

    /** Eine Detailseite ist vorn: nur sie hat die Kapsel "Gesehen" ("Informationen" liegt bei Serien unter dem sichtbaren Teil). */
    private fun detailShown() = hasDescription("Als gesehen markieren") || hasDescription("Als ungesehen markieren")

    @After fun aufraeumen() {
        if (mock.isEmpty()) return
        // Gestellte Sitzungen und die gemerkte Stelle gehoeren nur diesem Test
        debug("/__debug/session?clear=1")
        debug("/__debug/reset?all=1")
    }
}
