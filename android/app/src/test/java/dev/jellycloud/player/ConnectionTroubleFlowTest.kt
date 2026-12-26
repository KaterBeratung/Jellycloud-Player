package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.time.Duration

/**
 * Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5, Plan-Apple-B132 S1) gegen den Testserver: ohne Antwort (503, Zwischenrechner)
 * "Über den Wolken ist gerade niemand", ohne Netz laut System "Keine Verbindung"; ein anderer Fehler mit seiner eigenen Meldung. Ein vergebliches
 * "Erneut versuchen" sagt kurz, warum sich nichts aendert: auf dem Handy die Kapsel ueber der Reiterleiste, auf dem Fernseher eine Zeile unter dem
 * Knopf (121.7), deren Platz von Anfang an da ist, und der Fokus geht zurueck auf den Knopf. Aktionen (Gesehen, Favorit) sagen, was nicht geschah,
 * und kurz den Grund. Bilder verbindung-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class ConnectionTroubleFlowTest {
    private val temp = TemporaryFolder()

    /**
     * Wie in der App laeuft alles, was die Oberflaeche startet, im Hauptfaden. Die Regel von Haus aus arbeitet nach einer Antwort in dem Faden weiter, der
     * sie bringt (OkHttp): das Ende des Versuchs geriet damit zwischen das neue Bild und das Weggehen des alten Hinweises, der den Satz mitnahm, und die
     * Zeile unter dem Knopf blieb selten aus.
     */
    @OptIn(ExperimentalTestApi::class)
    private val screen = createAndroidComposeRule<MainActivity>(StandardTestDispatcher())
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()
    private val http = OkHttpClient()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())
    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("fault?clear=1") }

    private fun debug(query: String) =
        http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/$query").post("".toRequestBody()).build()).execute().close()

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun shown(tag: String) = screen.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(ms: Long = 20_000, cond: () -> Boolean) = screen.waitUntil(ms, cond)
    private fun retryButton() = screen.onNode(hasText("Erneut versuchen") and hasClickAction())
    /** Was die Kapsel sagt (ihr Text ist Bild, vorgelesen wird die Beschreibung). */
    private fun capsuleText(): String = screen.onAllNodes(hasTestTag("retryNotice")).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }?.joinToString(" | ").orEmpty()
    private fun texts(tag: String): String =
        screen.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { t -> t.text } }.joinToString(" | ")

    /** Wartet auf den Hinweis `text`; kommt er nicht, nennt der Fehler den zuletzt gezeigten und was der Testserver zuletzt beantwortete. */
    private fun waitForToast(text: String) = try {
        // Der Hinweis zaehlt erst, wenn der Hauptfaden weiterlaeuft (wie in HandoffFlowTest)
        waitFor { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)); ShadowToast.getTextOfLatestToast() == text }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        val log = org.json.JSONObject(state()).optJSONArray("log")
        val last = (0 until (log?.length() ?: 0)).map { log!!.getJSONObject(it).optString("at") }.filter { "Played" in it || "Favorite" in it || "fault" in it }
            .takeLast(8)
        throw AssertionError("Hinweis: ${ShadowToast.getTextOfLatestToast()}; Testserver zuletzt: $last", e)
    }
    /** Wartet auf die Zeile unter dem Knopf (Fernseher); kommt sie nicht, nennt der Fehler, was die Seite zeigt, und die letzten Anfragen. */
    private fun waitForLine(cond: () -> Boolean) = try { waitFor(cond = cond) } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        val log = org.json.JSONObject(state()).optJSONArray("log")
        val last = (0 until (log?.length() ?: 0)).map { log!!.getJSONObject(it).optString("at") }.takeLast(10)
        fun said(n: androidx.compose.ui.semantics.SemanticsNode) = (n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
            n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }).joinToString(" ")
        val page = screen.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes().map(::said).take(30)
        val focus = screen.onAllNodes(isFocused()).fetchSemanticsNodes().map(::said)
        throw AssertionError("Zeile unter dem Knopf fehlt; Hinweis ${shown("pageStatus")}, ohne Server ${shown("serverNoAnswer")}, Fokus $focus, Seite $page, " +
            "Testserver zuletzt $last", e)
    }
    private fun state(): String =
        http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/state").build()).execute().use { it.body?.string().orEmpty() }

    private fun signIn() {
        waitFor(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        waitFor { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun capture(name: String) {
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name")
    }

    /** Eine Seite ohne Server, "Erneut versuchen" vergeblich: Kapsel mit der Lage; ein anderer Fehler mit seinem Grund; ohne Netz; dann geladen. */
    @Test fun seiteOhneServerUndErneutVersuchen() {
        signIn()
        screen.waitForText("Weiterschauen")
        debug("fault?lists=503")
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitFor { shown("serverNoAnswer") }
        assertTrue(has("Über den Wolken ist gerade niemand"))
        assertTrue(has("Dein Server antwortet nicht. Prüf deine Verbindung oder versuch es gleich noch einmal."))
        assertFalse("vor dem ersten Versuch keine Kapsel", shown("retryNotice"))
        capture("verbindung-seite.png")

        // Vergeblich: dieselbe Seite, dazu die Kapsel ueber der Reiterleiste
        retryButton().performClick()
        waitFor { shown("retryNotice") }
        assertEquals("Server antwortet nicht", capsuleText())
        assertTrue(shown("serverNoAnswer"))
        capture("verbindung-kapsel.png")

        // Ein anderer Fehler (500): die Seite nennt ihn, die Kapsel kurz dasselbe
        debug("fault?lists=500")
        retryButton().performClick()
        waitFor { !shown("serverNoAnswer") && has("Der Server antwortet mit HTTP 500") }
        waitFor { capsuleText() == "Der Server antwortet mit HTTP 500" }

        // Ohne Netz laut System: "Keine Verbindung"
        val before = ConnectionTrouble.environment
        ConnectionTrouble.environment = ConnectionTrouble.Environment(networkMissing = { true }, note = before.note)
        try {
            debug("fault?lists=503")
            retryButton().performClick()
            waitFor { shown("connectionMissing") }
            assertTrue(has("Du bist gerade offline. Prüf deine Verbindung und versuch es noch einmal."))
            waitFor { capsuleText() == "Keine Verbindung" }
            capture("verbindung-offline.png")
        } finally {
            ConnectionTrouble.environment = before
        }

        // Der Server ist wieder da: die Seite laedt, kein Hinweis mehr
        debug("fault?clear=1")
        retryButton().performClick()
        waitFor { has(" Titel") }
        assertFalse(shown("pageStatus"))
    }

    /**
     * Niedriges Fenster (Apple 147.19/147.25: "Erneut versuchen" lag im kleinsten Fenster unter der Reiterleiste): der Hinweis steht unter der
     * Kopfzeile, sein Knopf ueber der Reiterleiste; nach einem vergeblichen Versuch rueckt nichts. `capsuleFree`: das Fenster ist hoch genug, dass
     * auch die Kapsel den Knopf nicht verdeckt (im ganz niedrigen liegt sie ihre vier Sekunden lang darueber, `PageStatusRule`).
     */
    private fun hinweisBleibtFrei(name: String, capsuleFree: Boolean) {
        signIn()
        waitFor { has("Start") }
        debug("fault?lists=503")
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitFor { shown("serverNoAnswer") }
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        fun bounds(tag: String) = screen.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot
        fun button() = retryButton().fetchSemanticsNode().boundsInRoot
        val bar = bounds("tabBar")
        val notice = bounds("serverNoAnswer")
        val title = screen.onNode(hasText("Filme") and androidx.compose.ui.test.isHeading()).fetchSemanticsNode().boundsInRoot
        capture("verbindung-$name.png")
        assertTrue("der Hinweis beginnt unter dem Seitentitel (${notice.top}, Titel bis ${title.bottom})", notice.top >= title.bottom)
        assertTrue("der Knopf steht ganz im Bild (${button()})", button().height > 0f && button().top >= notice.bottom)
        assertTrue("der Knopf endet ueber der Reiterleiste (${button().bottom}, Leiste ab ${bar.top})", button().bottom <= bar.top)
        val before = button()

        retryButton().performClick()
        waitFor { shown("retryNotice") }
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        val capsule = bounds("retryNotice")
        capture("verbindung-$name-kapsel.png")
        assertEquals("der Knopf rueckt nicht, wenn die Kapsel kommt", before.top, button().top, 0.5f)
        if (capsuleFree) assertTrue("der Knopf endet ueber der Kapsel (${button().bottom}, Kapsel ab ${capsule.top})", button().bottom <= capsule.top)
    }

    /** Handy quer: 393 dp hoch. */
    @Config(qualifiers = "de-rDE-w851dp-h393dp-land-night-xxhdpi")
    @Test fun hinweisImQuerformat() = hinweisBleibtFrei("quer", capsuleFree = false)

    /** Geteilter Bildschirm: die halbe Hoehe eines Handys. */
    @Config(qualifiers = "de-rDE-w393dp-h420dp-port-night-xxhdpi")
    @Test fun hinweisImGeteiltenBildschirm() = hinweisBleibtFrei("geteilt", capsuleFree = false)

    /** Etwas hoeher (grosser Teil eines geteilten Bildschirms): der Knopf rueckt so weit hoch, dass auch die Kapsel ihn nicht verdeckt. */
    @Config(qualifiers = "de-rDE-w393dp-h520dp-port-night-xxhdpi")
    @Test fun hinweisUeberDerKapsel() = hinweisBleibtFrei("mittel", capsuleFree = true)

    /** Gesehen und Favorit scheitern: der alte Stand bleibt, der Hinweis sagt, was nicht geschah, und kurz den Grund (Apple `noteNotDone`). */
    @Test fun aktionOhneServerSagtDenGrund() {
        signIn()
        screen.onNode(hasContentDescription("Filme")).performClick()
        screen.waitForText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        val watched = hasContentDescription("Als gesehen markieren") or hasContentDescription("Als ungesehen markieren")
        waitFor { screen.onAllNodes(watched).fetchSemanticsNodes().isNotEmpty() }
        // Die Seite steht (Einblenden vorbei): sonst trifft der Tipp, was waehrenddessen an der Stelle liegt
        Thread.sleep(800)
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        val label = screen.onNode(watched).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

        debug("fault?played=503&count=1")
        screen.onNode(watched).performClick()
        waitForToast("„Gesehen“ wurde nicht gespeichert. Server antwortet nicht.")
        waitFor { screen.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }

        debug("fault?favorites=500&count=1")
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        screen.waitForText("Untertitel")
        screen.onNode(hasText("Favorit", substring = true) and hasClickAction()).performClick()
        waitForToast("Der Favorit wurde nicht gespeichert. Der Server antwortet mit HTTP 500.")

        // 401, und die Anmeldung gilt trotzdem: der Nutzer bleibt, wo er ist, und erfaehrt es (bis 1.2.128 stand er vor der Anmeldung)
        debug("fault?played=401&count=1")
        screen.onNode(watched).performClick()
        waitForToast("„Gesehen“ wurde nicht gespeichert. Dein Jellyfin-Konto hat dafür keine Berechtigung.")
        waitFor { screen.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)
    }

    /** Die Seite nennt die fehlende Berechtigung, die Anmeldung bleibt. */
    private fun refused() {
        waitFor { has("Dein Jellyfin-Konto hat dafür keine Berechtigung.") }
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)
        assertFalse(has("Nicht angemeldet"))
    }

    /** Ein 401, obwohl die Anmeldung gilt: das Raster der Mediathek und die Suche. */
    @Test fun abgelehntInMediathekUndSuche() {
        signIn()
        screen.waitForText("Weiterschauen")
        debug("fault?lists=401")
        screen.onNode(hasContentDescription("Filme")).performClick()
        refused()
        debug("fault?clear=1")
        retryButton().performClick()
        screen.waitForText(" Titel")

        screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        debug("fault?lists=401")
        screen.onNode(hasSetTextAction()).performTextInput("glass")
        refused()
        debug("fault?clear=1")
        retryButton().performClick()
        waitFor { has("The Glass Garden") }
    }

    /**
     * Eine einzelne Anfrage lehnt der Server mit 401 ab, die Anmeldung aber nimmt er an (`/Users/Me`): die Seite sagt es und bietet einen neuen Versuch.
     * Bis 1.2.128 galt jedes 401 als abgelaufene Sitzung, und der Nutzer stand ohne Grund vor der Anmeldung.
     */
    @Test fun abgelehntObwohlDieAnmeldungGilt() {
        debug("fault?lists=401")
        signIn()
        refused()
        capture("verbindung-keine-berechtigung.png")
        debug("fault?clear=1")
        retryButton().performClick()
        screen.waitForText("Weiterschauen")

        // Die Folgen einer Serie: der Hinweis steht an ihrer Stelle, statt dass der Kreisel ohne Ende dreht
        screen.onNode(hasContentDescription("Serien")).performClick()
        screen.waitForText(" Titel")
        debug("fault?episodes=401")
        screen.onNode(hasText("Starfall Station") and hasClickAction()).performClick()
        refused()
        debug("fault?clear=1")
        retryButton().performClick()
        waitFor { has("Arrival") }

        // Die Titel einer Person
        val person = runBlocking { model().client.value!!.personByTmdb(9202, "Mara Ellison")!!.id }
        debug("fault?lists=401")
        screen.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Person(person, "Mara Ellison"))
        }
        refused()
        debug("fault?clear=1")
        retryButton().performClick()
        waitFor { has("in deiner Bibliothek") }
    }

    /**
     * Fernseher (Apple 121.7): statt der Kapsel eine Zeile unter "Erneut versuchen"; ihr Platz ist von Anfang an da (der Knopf rueckt nicht), sie
     * erscheint nach dem vergeblichen Versuch, der Fokus steht wieder auf dem Knopf. Gelingt der naechste, ist sie weg.
     */
    @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    @Test fun fernseherZeileUnterDemKnopf() {
        signIn()
        screen.waitForText("Neu in")
        debug("fault?lists=503")
        screen.onNode(hasContentDescription("Filme") and hasClickAction() and hasAnyAncestor(hasTestTag("tvTopBar"))).performClick()
        waitFor { shown("serverNoAnswer") }
        // Die Zeile jedes Mal neu gesucht: waehrend des Versuchs zeigt die Seite ihr Laden, Hinweis und Zeile sind kurz weg
        fun line() = screen.onAllNodes(hasTestTag("retryFeedback"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue("Platz der Zeile von Anfang an, fuer die Bedienungshilfen verborgen",
            line()?.config?.contains(SemanticsProperties.HideFromAccessibility) == true)
        // Mitte statt Oberkante: der Knopf mit Fokus waechst auf dem Fernseher um seine Mitte
        val middle = retryButton().fetchSemanticsNode().boundsInRoot.center.y

        retryButton().performClick()
        waitForLine { line()?.config?.contains(SemanticsProperties.HideFromAccessibility) == false }
        assertEquals("Server antwortet nicht", texts("retryFeedback"))
        waitFor { screen.onAllNodes(isFocused() and hasText("Erneut versuchen")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("der Knopf rueckt nicht", middle, retryButton().fetchSemanticsNode().boundsInRoot.center.y, 0.5f)
        assertFalse("keine Kapsel auf dem Fernseher", shown("retryNotice"))
        capture("verbindung-fernseher.png")

        debug("fault?clear=1")
        retryButton().performClick()
        waitFor { !shown("pageStatus") }
        assertFalse(shown("retryFeedback"))
    }
}
