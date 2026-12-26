package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.shell.ADDRESS_NOTICE_MS
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        // "Läuft gerade": ein Blatt mit dem Stream (Konto · Programm, Titel, Geraet, Stelle)
        screen.onNode(hasContentDescription("Läuft gerade, 1 Stream") and hasClickAction()).performClick()
        waitFor { has("demo · Jellycloud") }
        shot("laeuft-gerade")
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !has("demo · Jellycloud") }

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
        waitFor { has("demo · Jellycloud iPadOS") }
        val titles = screen.onAllNodes(hasTestTag("sessionTitle")).fetchSemanticsNodes()
        assertEquals(2, titles.size)
        assertEquals(setOf("Titel öffnen", "Serie öffnen"), titles.map { it.config[SemanticsActions.OnClick].label }.toSet())
        assertTrue("Pause steht neben dem Knopf, nicht darin",
            screen.onAllNodes(hasContentDescription("pausieren", substring = true) and hasAnyAncestor(hasTestTag("sessionTitle"))).fetchSemanticsNodes().isEmpty())
        assertTrue("Pause gibt es", hasDescription("Auf „Wohnzimmer Apple TV“ pausieren"))
        shot("sitzung-titel-blatt")

        // Die Folge oeffnet ihre Serie, das Blatt geht zu
        screen.onNode(hasTestTag("sessionTitle") and hasText("Starfall Station", substring = true)).performClick()
        waitFor { !has("demo · Jellycloud iPadOS") }
        waitFor { detailShown() && has("Staffel 1") }
        shot("sitzung-titel-serie")
        androidx.test.espresso.Espresso.pressBack()
        waitFor { !detailShown() }
        // Zurueck auf der Startseite laeuft die Abfrage wieder; das Blatt bleibt zu (bis 1.2.106 ging es unter Last einmal von selbst wieder auf)
        waitFor { hasDescription("Läuft gerade, 2 Streams") }
        assertTrue("Das Blatt bleibt zu", !has("demo · Jellycloud iPadOS"))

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
        waitFor { has("demo · Jellycloud") }
        screen.onNode(hasTestTag("sessionTitle")).performClick()
        // Was nicht geschah, dahinter kurz der Grund (Apple `noteNotDone`, 121.5): der Server kennt den Titel fuer dieses Konto nicht
        waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Der Titel lässt sich gerade nicht öffnen. Eintrag nicht gefunden." }
        waitFor { !has("demo · Jellycloud") }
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
        waitFor { has("demo · Jellycloud") }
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
        assertTrue("Das Blatt bleibt zu", !has("demo · Jellycloud"))
    }

    // ---------- Auf vier Seiten (1.2.129) ----------

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN && model().seerr.profileId != null }
    }
    private val capsule = hasContentDescription("Läuft auf Wohnzimmer Apple TV", substring = true) and hasClickAction()
    private fun shown(matcher: SemanticsMatcher) = screen.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun capsuleShown() = shown(capsule)
    private fun tab(name: String) = screen.onNode(hasContentDescription(name) and hasClickAction()).performClick()
    private fun settle() { screen.mainClock.advanceTimeBy(900); screen.waitForIdle() }
    private fun back() = screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
    private fun expand() {
        screen.onNode(capsule).performClick()
        waitFor { has("Hier fortsetzen") }
        settle()
    }

    /** Bild fuer Bild bei angehaltener Uhr (vorher `mainClock.autoAdvance = false`); `each` prueft jedes Bild. */
    private fun frames(what: String, ms: Long = 20_000, each: () -> Unit = {}, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what: Kapsel ${capsuleShown()}, Hinweis ${shown(hasTestTag("addressNotice"))}, " +
                "bereit ${model().addressNotice.value}, Angebote ${model().handoff.feed.value.offers.size}")
            shadowOf(Looper.getMainLooper()).idle()
            screen.mainClock.advanceTimeByFrame()
            each()
            Thread.sleep(5)
        }
    }
    private fun nextFrames(n: Int, each: () -> Unit) = repeat(n) { screen.mainClock.advanceTimeByFrame(); each() }

    /** Die Schrift in `list`; nur platzierte Eintraege (das Raster baut die naechste Zeile vorab auf, ohne sie zu zeigen). */
    private fun lines(list: SemanticsMatcher) = screen.onAllNodes(hasAnyAncestor(list) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
    private fun assertEndsAboveCapsule(what: String, list: SemanticsMatcher) {
        waitFor { lines(list).isNotEmpty() } // die Kapsel kann vor dem Inhalt der Seite stehen
        repeat(3) {
            screen.onNode(list).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
            settle()
        }
        val top = screen.onNode(capsule).fetchSemanticsNode().boundsInRoot.top
        val end = lines(list).maxOf { it.positionInRoot.y + it.size.height }
        assertTrue("$what: die letzte Zeile endet ueber der Kapsel (Ende $end, Kapsel ab $top)", end <= top + 0.5f)
        assertTrue("$what: gerollt bis ans Ende (Ende $end, Kapsel ab $top)", end > top - 200 * screen.density.density)
    }

    /**
     * Die Kapsel steht auf der ersten Seite von Start, Filme, Serien und Anfragen, nicht in der Suche und nicht auf einer Unterseite. Beim Wechsel zwischen den
     * vier Reitern bleibt sie stehen (derselbe Knoten an derselben Stelle in jedem Bild), statt aus- und wieder einzublenden.
     */
    private fun fourPages(name: String) {
        debug("/__debug/reset?all=1&seerr=1")
        debug("/__debug/requests?count=30&open=30")
        debug("/__debug/movies?count=60")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&title=Neon%20Harbor&at=600")
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        waitFor { capsuleShown() }
        settle()
        assertEndsAboveCapsule("Start", hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        shot("$name-start")

        val before = screen.onNode(capsule).fetchSemanticsNode()
        val place = before.boundsInRoot
        for (page in listOf("Filme", "Serien", "Anfragen", "Start", "Anfragen", "Filme")) {
            screen.mainClock.autoAdvance = false
            tab(page)
            nextFrames(40) {
                val now = screen.onNode(capsule).fetchSemanticsNode()
                assertEquals("$page: dieselbe Kapsel", before.id, now.id)
                assertEquals("$page: an derselben Stelle", place, now.boundsInRoot)
            }
            screen.mainClock.autoAdvance = true
        }

        waitFor { has(" Titel") && shown(hasTestTag("libraryGrid")) }
        assertEndsAboveCapsule("Filme", hasTestTag("libraryGrid"))
        shot("$name-filme")
        tab("Anfragen")
        waitFor { shown(hasTestTag("requestsGrid")) }
        assertEndsAboveCapsule("Anfragen", hasTestTag("requestsGrid"))
        shot("$name-anfragen")

        tab("Suche")
        waitFor { !capsuleShown() }
        tab("Filme")
        waitFor { capsuleShown() }
        screen.onAllNodes(hasAnyAncestor(hasTestTag("libraryGrid")) and hasClickAction())[0].performClick()
        waitFor { detailShown() && !capsuleShown() }
        back()
        waitFor { !detailShown() && capsuleShown() }

        // "Entdecken" ist auch eine erste Seite von Filme
        screen.onNode(hasContentDescription("Bibliothek wechseln") and hasClickAction()).performClick()
        waitFor { shown(hasText("Entdecken") and hasClickAction()) }
        screen.onNode(hasText("Entdecken") and hasClickAction()).performClick()
        waitFor { shown(hasTestTag("discoverGrid")) }
        settle()
        assertTrue(capsuleShown())
        assertEndsAboveCapsule("Entdecken", hasTestTag("discoverGrid"))
    }

    @Test fun kapselAufVierSeiten() = fourPages("fortsetzen-handy")

    @Test @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-night-xhdpi")
    fun kapselAufVierSeitenTablet() = fourPages("fortsetzen-tablet")

    /** Eine Abfrage fuer das ganze Fenster, alle 5 s, auch beim Wechsel der Reiter; in der Suche und auf Unterseiten ruht sie. */
    @Test fun eineAbfrageFuerDasGanzeFenster() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        waitFor { capsuleShown() }
        screen.mainClock.autoAdvance = false
        fun polls(seconds: Int, tabs: List<String>): Int {
            debug("/__debug/reset")
            repeat(seconds) { s ->
                if (s % 3 == 0) tabs.getOrNull(s / 3 % maxOf(1, tabs.size))?.let(::tab)
                repeat(4) { screen.mainClock.advanceTimeBy(250); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
            }
            return Regex("GET /Sessions overview").findAll(log()).count()
        }
        val four = polls(30, listOf("Filme", "Serien", "Anfragen", "Start"))
        assertTrue("30 s auf vier Seiten: $four Abfragen", four in 5..7)
        val movies = polls(20, listOf("Filme"))
        assertTrue("20 s auf Filme: $movies Abfragen", movies in 3..5)
        polls(1, listOf("Suche"))
        assertEquals("in der Suche ruht sie", 0, polls(10, emptyList()))
    }

    /**
     * "Verbunden über …" geht vor: rund vier Sekunden an derselben Stelle, danach steht die Kapsel wieder da, nie beide zugleich, und der Platz fuer sie aendert
     * sich nicht. Bis 1.2.128 entfiel der Hinweis. An der aufgeklappten Karte wartet er, bis sie zu ist.
     */
    @Test fun kurzerHinweisLoestDieKapselAb() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        onMain { model().setAlternateAddress(model().account.value!!, mock.replace("127.0.0.1", "localhost")) }
        waitFor { capsuleShown() }
        tab("Anfragen") // ohne Seerr: ein Hinweis in der Mitte des freien Platzes
        waitFor { shown(hasTestTag("pageStatus")) }
        settle()
        val status = hasAnyAncestor(hasTestTag("pageStatus")) and hasClickAction()
        fun statusAt() = screen.onNode(status).fetchSemanticsNode().boundsInRoot
        val place = statusAt()
        val notice = hasTestTag("addressNotice")
        val once = {
            assertFalse("nie zwei Kapseln zugleich", capsuleShown() && shown(notice))
            assertEquals("die Seite bleibt stehen", place, statusAt())
        }

        screen.mainClock.autoAdvance = false
        screen.runOnUiThread { model().checkAddress(announce = true) }
        frames("Hinweis kommt", each = once) { shown(notice) }
        nextFrames(((ADDRESS_NOTICE_MS - 1_000) / 16).toInt(), once)
        assertTrue("nach 3 s noch da", shown(notice))
        frames("Kapsel kommt wieder", each = once) { capsuleShown() }
        screen.mainClock.autoAdvance = true
        settle()
        assertTrue("sie bleibt", capsuleShown() && !shown(notice))

        expand()
        screen.runOnUiThread { model().checkAddress(announce = true) }
        waitFor { model().addressNotice.value != null }
        settle()
        assertTrue("die offene Karte bleibt, der Hinweis wartet", has("Hier fortsetzen") && !shown(notice) && model().addressNotice.value != null)
        screen.mainClock.autoAdvance = false
        back()
        frames("Hinweis nach dem Zuklappen") { shown(notice) }
        assertFalse(has("Hier fortsetzen"))
        screen.mainClock.autoAdvance = true
    }

    /**
     * Die offene Karte auf jeder Seite: Zurueck klappt sie zu (der Reiter bleibt), ein Tipp daneben auch, ohne die Seite darunter zu treffen; die Reiterleiste
     * bleibt bedienbar, und der Wechsel klappt sie zu.
     */
    @Test fun offeneKarteAufJederSeite() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        waitFor { capsuleShown() }
        tab("Filme")
        waitFor { shown(hasTestTag("libraryGrid")) }
        expand()
        back()
        waitFor { capsuleShown() && !has("Hier fortsetzen") }
        assertTrue("noch auf Filme", shown(hasTestTag("libraryGrid")))

        expand()
        screen.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(centerX, height * 0.35f)); up() }
        waitFor { capsuleShown() && !has("Hier fortsetzen") }
        settle()
        assertTrue("die Karte darunter blieb zu", shown(hasTestTag("libraryGrid")) && !detailShown())

        expand()
        tab("Serien")
        waitFor { capsuleShown() && !has("Hier fortsetzen") && !has("Neon Harbor · ") }
        // Zurueck fuehrt wieder zum Start
        back()
        waitFor { has("Weiterschauen") && capsuleShown() }
    }

    /** Der Player hat hier begonnen; er oeffnet und schliesst wie ueblich. */
    private fun startsHere() {
        var started: android.content.Intent? = null
        waitFor { started = started ?: shadowOf(screen.activity).nextStartedActivity; started != null }
        val player = Robolectric.buildActivity(PlayerActivity::class.java, started!!).setup()
        player.get().closeFromHost()
        waitFor { !PlaybackHost.isActive }
        player.pause().stop().destroy()
    }

    /**
     * Eine begonnene Uebernahme geht weiter, auch wenn man die Seite wechselt: der Player startet. Laeuft hier selbst etwas, steht keine Kapsel da.
     */
    @Test fun uebernahmeUeberdauertDenWechselDerSeite() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        waitFor { capsuleShown() }
        tab("Filme")
        waitFor { shown(hasTestTag("libraryGrid")) }
        expand()
        debug("/__debug/delay?writes=hold")
        screen.onNode(hasText("Hier fortsetzen") and hasClickAction()).performClick()
        waitFor { log().contains("held POST") && log().contains("Playing/Stop") }
        tab("Suche")
        settle()
        tab("Serien")
        settle()
        debug("/__debug/delay?writes=0")
        startsHere()

        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        waitFor { capsuleShown() }
        val film = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single() }
        PlaybackHost.start(screen.activity, model(), PlayRequest(film))
        try {
            settle()
            assertFalse("hier laeuft selbst ein Film", capsuleShown())
        } finally { PlaybackHost.finished(0L, 0L, false, null, null) }
        waitFor { capsuleShown() }
    }

    /**
     * Mitten in der Uebernahme antwortet die interne Adresse wieder, und die App kehrt still zu ihr zurueck: es ist dieselbe Anmeldung, der Player startet. Bis
     * 1.2.128 war dort angehalten, und hier geschah nichts.
     */
    @Test fun uebernahmeUeberdauertDenWechselDerAdresse() {
        fun used() = model().client.value?.baseUrl
        val internal = "/__debug/down?host=${mock.removePrefix("http://")}"
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        onMain { model().setAlternateAddress(model().account.value!!, mock.replace("127.0.0.1", "localhost")) }
        debug(internal)
        screen.runOnUiThread { model().checkAddress() }
        waitFor { used() != mock }
        debug("$internal&on=0")
        waitFor { capsuleShown() }
        expand()
        debug("/__debug/delay?writes=hold")
        screen.onNode(hasText("Hier fortsetzen") and hasClickAction()).performClick()
        waitFor { log().contains("held POST") && log().contains("Playing/Stop") }
        screen.runOnUiThread { model().checkAddress() }
        waitFor { used() == mock }
        debug("/__debug/delay?writes=0")
        startsHere()
    }

    /**
     * Auf einer gefilterten Mediathek geht "Läuft auf …" vor: Frage und "Filter zurücksetzen" warten, der Eintrag steht solange im Menue "Filter". Endet die
     * Wiedergabe dort, kommt erst die Frage, dann das Zuruecksetzen, nie zwei zugleich.
     */
    @Test fun filterkapselWartetUndStehtImMenue() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        val profile = model().account.value!!.id
        fun unanswered() = onMain { model().settings.update { it.copy(libraryFiltersByProfile = it.libraryFiltersByProfile - profile) } }
        unanswered()
        try {
            waitFor { capsuleShown() }
            tab("Filme")
            waitFor { shown(hasTestTag("libraryGrid")) }
            fun entry(text: String) = hasText(text) and hasAnyAncestor(isPopup()) and hasClickAction()
            fun openMenu() { screen.onNode(hasContentDescription("Filter")).performClick(); waitFor { shown(entry("Alle")) } }
            fun filterState() = screen.onNode(hasContentDescription("Filter")).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
            openMenu()
            assertFalse("ungefiltert kein Eintrag", shown(entry("Filter zurücksetzen")))
            screen.onNode(entry("Ungesehen")).performClick()
            waitFor { filterState() == "Ungesehen" && model().libraryFilters.question.value != null && model().libraryFilters.resetOffer.value != null }
            settle()
            assertTrue("sie geht vor", capsuleShown() && !shown(hasTestTag("filterQuestion")) && !shown(hasTestTag("filterResetCapsule")))
            openMenu()
            screen.onNode(entry("Filter zurücksetzen")).performClick()
            waitFor { filterState() == null }

            openMenu()
            screen.onNode(entry("Ungesehen")).performClick()
            waitFor { filterState() == "Ungesehen" }
            settle()
            debug("/__debug/session?clear=1")
            fun together() = listOf(capsuleShown(), shown(hasTestTag("filterQuestion")), shown(hasTestTag("filterResetCapsule"))).count { it }
            screen.mainClock.autoAdvance = false
            val single = { assertTrue("nie zwei Kapseln zugleich", together() <= 1) }
            frames("Frage", 30_000, single) { shown(hasTestTag("filterQuestion")) }
            nextFrames(40, single)
            screen.onNode(hasContentDescription("Nicht merken")).performClick()
            frames("Zuruecksetzen", each = single) { shown(hasTestTag("filterResetCapsule")) }
            screen.mainClock.autoAdvance = true
            settle()
            openMenu()
            assertFalse("die Kapsel steht: kein Eintrag im Menue", shown(entry("Filter zurücksetzen")))
        } finally { unanswered() }
    }

    /** Die Rueckmeldung auf ein vergebliches "Erneut versuchen" gilt einem Tipp des Nutzers: sie klappt eine inzwischen geoeffnete Karte zu und steht gleich da. */
    @Test fun erneutVersuchenKlapptDieKarteZu() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        waitFor { capsuleShown() && has("Weiterschauen") }
        debug("/__debug/fault?lists=500")
        tab("Filme")
        val again = hasText("Erneut versuchen") and hasClickAction()
        waitFor { shown(again) }
        val button = screen.onNode(again).fetchSemanticsNode().boundsInRoot
        val top = screen.onNode(capsule).fetchSemanticsNode().boundsInRoot.top
        assertTrue("der Knopf liegt ueber der Kapsel (Ende ${button.bottom}, Kapsel ab $top)", button.bottom <= top)
        debug("/__debug/delay?lists=hold")
        screen.onNode(again).performClick()
        expand()
        debug("/__debug/delay?lists=0")
        waitFor { shown(hasTestTag("retryNotice")) }
        assertFalse(has("Hier fortsetzen"))
        waitFor { capsuleShown() && !shown(hasTestTag("retryNotice")) }
    }

    /** Loest ein kurzer Hinweis die Frage ab, lesen die Bedienungshilfen sie bei ihrer Rueckkehr nicht noch einmal vor. */
    @Test fun frageWirdNurEinmalVorgelesen() {
        signIn()
        onMain { model().setAlternateAddress(model().account.value!!, mock.replace("127.0.0.1", "localhost")) }
        val profile = model().account.value!!.id
        fun unanswered() = onMain { model().settings.update { it.copy(libraryFiltersByProfile = it.libraryFiltersByProfile - profile) } }
        unanswered()
        try {
            tab("Filme")
            waitFor { shown(hasTestTag("libraryGrid")) }
            screen.onNode(hasContentDescription("Filter")).performClick()
            val unseen = hasText("Ungesehen") and hasAnyAncestor(isPopup())
            waitFor { shown(unseen) }
            screen.onNode(unseen).performClick()
            val question = hasTestTag("filterQuestion")
            fun spoken() = shown(hasAnyAncestor(question) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            waitFor { shown(question) }
            assertTrue("sie wird vorgelesen", spoken())
            screen.mainClock.autoAdvance = false
            screen.runOnUiThread { model().checkAddress(announce = true) }
            frames("Hinweis") { shown(hasTestTag("addressNotice")) }
            frames("Frage kommt wieder", each = { assertFalse(shown(question) && shown(hasTestTag("addressNotice"))) }) { shown(question) }
            screen.mainClock.autoAdvance = true
            assertFalse("nicht noch einmal", spoken())
        } finally { unanswered() }
    }

    /** Eine Detailseite ist vorn: nur sie hat die Kapsel "Gesehen" ("Informationen" liegt bei Serien unter dem sichtbaren Teil). */
    private fun detailShown() = hasDescription("Als gesehen markieren") || hasDescription("Als ungesehen markieren")

    @After fun aufraeumen() {
        if (mock.isEmpty()) return
        // Gestellte Sitzungen und die gemerkte Stelle gehoeren nur diesem Test
        debug("/__debug/fault?clear=1") // samt festgehaltenen Antworten
        debug("/__debug/session?clear=1")
        debug("/__debug/reset?all=1&seerr=1")
    }
}
