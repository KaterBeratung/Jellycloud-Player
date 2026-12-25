package dev.jellycloud.player

import android.content.Intent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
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
import org.robolectric.shadows.ShadowToast

/**
 * Seerr (K11) durch die Oberflaeche gegen den Seerr-Nachbau des Testservers: verbinden (ohne Passwort hier nicht erlaubt: kein https, kein Heimnetz),
 * mit Passwort verbinden, Suche mit "Nicht in der Bibliothek", Seite eines Seerr-Titels, Staffeln anfragen, Reiter Anfragen. Was unterwegs ist (Anfrage,
 * Antwort zu einer Meldung), laeuft nach dem Zurueckgehen und Drehen zu Ende.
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
    private val http = OkHttpClient()

    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()
    private fun state() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { it.body?.string().orEmpty() }
    private fun seerrState() = org.json.JSONObject(state()).getJSONObject("seerr")

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1")
    }
    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/fault?clear=1") }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    /** Wartet auf den Testserver; dazwischen laeuft der Hauptfaden weiter (dort setzen die Antworten fort). */
    private fun waitServer(ok: () -> Boolean) = screen.waitUntil(20_000) { screen.waitForIdle(); ok() }
    private fun count(matcher: SemanticsMatcher) = screen.onAllNodes(matcher).fetchSemanticsNodes().size
    /** Tippt auf das eine Element, sobald es da ist und die Seite steht. */
    private fun tap(matcher: SemanticsMatcher) {
        screen.waitUntil(20_000) { count(matcher) == 1 }
        settle()
        screen.onNode(matcher).performClick()
    }
    private fun settle() {
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
    }
    private fun shot(name: String) {
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    /** Angemeldet und mit Seerr verbunden, ohne den Weg durch die Einstellungen; die Frage nach den Mitteilungen ist beantwortet. */
    private fun connected() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        if (count(hasText("Nicht jetzt") and hasClickAction()) > 0) screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
    }

    /** Oeffnet den Treffer `title` der Suche nach `query`. */
    private fun search(query: String, title: String) {
        // Nach "Zurueck" steht die Suche noch offen; dann heisst auch ihr Feld "Suche"
        if (count(hasSetTextAction()) == 0) screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        screen.waitUntil(10_000) { count(hasSetTextAction()) == 1 }
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput(query)
        val card = hasText(title) and hasClickAction() and !hasSetTextAction()
        screen.waitUntil(20_000) { count(card) > 0 }
        screen.onAllNodes(card)[0].performClick()
    }

    @Test fun verbindenSuchenAnfragen() {
        signIn()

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
        val before = model().seerr.requestsTick.value
        screen.onNode(hasText("Staffeln anfragen", substring = true) and hasText("2", substring = true) and hasClickAction()).performClick()
        screen.waitUntil(20_000) { model().seerr.requestsTick.value > before }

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
        connected()
        val app = shadowOf(screen.activity)
        while (app.nextStartedActivity != null) Unit
        val more = hasContentDescription("Mehr") and hasClickAction()
        val entry = hasText("In Seerr öffnen") and hasClickAction()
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

    // ---------- Einstellungen von Seerr ----------

    /** Derselbe Testserver unter einem anderen Namen: die externe Adresse. */
    private val alt get() = mock.replace("127.0.0.1", "localhost")
    private fun fields() = screen.onAllNodes(hasSetTextAction())

    /** Meldet "demo" an und oeffnet Einstellungen > Seerr, noch nicht verbunden. */
    private fun openSettings() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        for (step in listOf(hasContentDescription("Profil", substring = true), hasText("Einstellungen"), hasText("Seerr"))) {
            screen.waitUntil(20_000) { screen.onAllNodes(step and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            screen.onAllNodes(step and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnClick)
        }
        waitText("Oder mit Passwort")
    }

    /** Drehen baut das Fenster neu: die eingetippten Adressen bleiben stehen, und ein laufendes Verbinden kommt zum Ende (bis 1.2.127 beides nicht). */
    @Test fun drehenBeimVerbinden() {
        openSettings()
        fields()[0].performTextReplacement(mock)
        fields()[1].performTextInput(alt)
        screen.activityRule.scenario.recreate()
        waitText("Oder mit Passwort")
        assertEquals(listOf(mock, alt), (0..1).map { fields()[it].fetchSemanticsNode().config[SemanticsProperties.EditableText].text })
        // Die Antwort kommt erst, wenn das Fenster wieder steht
        debug("/__debug/delay?auth=1")
        try {
            fields()[3].performTextInput("demo")
            screen.onNode(hasText("Mit Passwort verbinden") and hasClickAction()).performClick()
            screen.activityRule.scenario.recreate()
            screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        } finally {
            debug("/__debug/delay?auth=0")
        }
        screen.waitUntil(10_000) { model().account.value?.seerr?.alternateUrl == alt }
        // Auch die Frage, die auf das Verbinden folgt, kommt noch, und sie uebersteht das naechste Drehen: gestellt wird sie nur einmal
        waitText("Mitteilungen aktivieren?")
        screen.activityRule.scenario.recreate()
        waitText("Mitteilungen aktivieren?")
    }

    /** Fernbedienung: den Fokus auf den Knopf und Auswaehlen druecken. */
    @OptIn(ExperimentalTestApi::class)
    private fun press(button: SemanticsMatcher) {
        screen.onNode(button).performSemanticsAction(SemanticsActions.RequestFocus)
        screen.waitForIdle()
        screen.onNode(button).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    /** Wartet, bis der Fokus auf `target` liegt; sonst nennt der Fehler, wo er stattdessen ist. */
    private fun awaitFocus(after: String, target: SemanticsMatcher) = try {
        screen.waitUntil(10_000) { screen.onAllNodes(target and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("$after: der Fokus liegt auf ${screen.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config }}", e)
    }

    /**
     * Fernseher: verschwindet beim Verbinden, Speichern oder Trennen der Knopf, der eben gedrueckt wurde, liegt der Fokus auf dem, was als Naechstes dran ist.
     * Bis 1.2.127 fiel er auf den Reiter der oberen Leiste.
     */
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherBehaeltDenFokus() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        model().lastSeerrUrl = mock
        // Wie auf einem Fernseher: ohne Beruehrmodus (Robolectric beginnt jedes neue Fenster sonst darin, Android TV nie)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        openSettings()
        val status = { text: String -> hasText(text, substring = true) and !hasClickAction() }
        val inDialog = hasAnyAncestor(hasTestTag("tvDialog"))
        val quick = hasText("Ohne Passwort verbinden") and hasClickAction()
        awaitFocus("Geoeffnet", quick)

        fields()[3].performTextInput("demo")
        press(hasText("Mit Passwort verbinden") and hasClickAction())
        waitText("Mitteilungen aktivieren?")
        press(hasText("Nicht jetzt") and hasClickAction())
        awaitFocus("Verbunden", status("Angemeldet als Demo"))

        fields()[0].performTextInput(alt)
        press(hasText("Speichern") and hasClickAction())
        screen.waitUntil(10_000) { model().account.value?.seerr?.alternateUrl == alt }
        awaitFocus("Zweite Adresse gespeichert", status("Angemeldet als Demo"))
        shot("tv-seerr-einstellungen")

        debug("/__debug/mode?set=expired")
        press(hasText("Erneut prüfen") and hasClickAction())
        waitText("Anmeldung nicht mehr gültig")
        awaitFocus("Sitzung abgelaufen", status("Anmeldung nicht mehr gültig"))

        press(hasText("Trennen") and hasClickAction() and !inDialog)
        waitText("Seerr trennen?")
        press(hasText("Trennen") and hasClickAction() and inDialog)
        screen.waitUntil(10_000) { model().account.value?.seerr == null }
        awaitFocus("Getrennt", quick)
    }

    /** Fernseher: mit dem ersten Zeichen der Adresse sind die Knoepfe waehlbar; der Fokus bleibt trotzdem im Feld (bis 1.2.127 nahm ihn der Hauptknopf). */
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherTipptDieAdresse() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        model().lastSeerrUrl = ""
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        openSettings()
        for (c in "srv") {
            fields()[0].performTextInput("$c")
            settle()
            awaitFocus("Nach '$c'", hasSetTextAction() and hasText("srv".substringBefore(c) + c))
        }
        screen.onNode(hasText("Ohne Passwort verbinden") and hasClickAction()).assertIsEnabled()
    }

    /** Drehen laesst die offene Staffelwahl samt Haken stehen (bis 1.2.127 war sie zu). */
    @Test fun staffelwahlUeberstehtDasDrehen() {
        connected()
        search("Wintersignale", "Wintersignale")
        tap(hasText("Weitere Staffeln anfragen") and hasClickAction())
        val season = { n: Int -> SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasText("Staffel $n") }
        tap(season(3))
        screen.activityRule.scenario.recreate()
        screen.waitUntil(20_000) { count(season(3)) == 1 }
        screen.onNode(season(2)).assertIsOn()
        screen.onNode(season(3)).assertIsOff()
    }

    /** Ebenso die Rueckfrage zu einer Anfrage; bestaetigt wirkt sie. */
    @Test fun rueckfrageUeberstehtDasDrehen() {
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo; das Testkonto darf Anfragen verwalten
        connected()
        tap(hasContentDescription("Anfragen") and hasClickAction())
        val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
        screen.waitUntil(20_000) { count(request) == 1 }
        settle()
        screen.onNode(request).performSemanticsAction(SemanticsActions.OnLongClick)
        val decline = hasText("Ablehnen") and hasClickAction()
        tap(decline)
        waitText("Anfrage ablehnen?")
        screen.activityRule.scenario.recreate()
        waitText("Anfrage ablehnen?")
        tap(decline)
        waitServer { seerrState().getJSONArray("requests").getJSONObject(0).getInt("status") == 3 }
    }

    /**
     * Warum eine Aktion an einer Anfrage scheiterte, steht ueber den Plakaten, auch nach dem Drehen. Mit dem Verlassen der Seite ist es erledigt (bis 1.2.127
     * stand der Grund noch da, wenn man Stunden spaeter wiederkam).
     */
    @Test fun grundGehtMitDerSeite() {
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo; das Testkonto darf Anfragen verwalten
        connected()
        val requests = hasContentDescription("Anfragen") and hasClickAction()
        tap(requests)
        val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
        screen.waitUntil(20_000) { count(request) == 1 }
        settle()
        debug("/__debug/delay?writes=hold")
        screen.onNode(request).performSemanticsAction(SemanticsActions.OnLongClick)
        tap(hasText("Genehmigen") and hasClickAction())
        waitServer { "held POST /api/v1/request/" in state() }
        debug("/__debug/mode?set=down")
        debug("/__debug/delay?writes=0")
        val reason = hasText("antwortet nicht", substring = true) and !hasClickAction()
        screen.waitUntil(20_000) { count(reason) == 1 }
        debug("/__debug/mode?set=ok")
        shot("anfragen-gescheitert")
        screen.activityRule.scenario.recreate()
        screen.waitUntil(20_000) { count(request) == 1 }
        settle()
        assertEquals("nach dem Drehen", 1, count(reason))
        tap(hasContentDescription("Filme") and hasClickAction())
        settle()
        tap(requests)
        screen.waitUntil(20_000) { count(request) == 1 }
        settle()
        assertEquals("nach dem Verlassen", 0, count(reason))
    }

    /** Scheitert erst nach dem Zurueckgehen, was noch unterwegs war, sagt es ein Hinweis: die Zeile auf der Seite saehe niemand mehr. */
    @Test fun gescheitertesNachDemZurueck() {
        fun failsLater(button: SemanticsMatcher, held: String, said: String) {
            debug("/__debug/delay?writes=hold")
            tap(button)
            waitServer { "held POST $held" in state() }
            screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
            debug("/__debug/mode?set=down")
            debug("/__debug/delay?writes=0")
            waitServer { ShadowToast.getTextOfLatestToast() == said }
            debug("/__debug/mode?set=ok")
        }
        debug("/__debug/permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        connected()
        screen.waitUntil(20_000) { model().seerr.user.value != null }
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        search("Dialog", "Dialog Anfrage Film")
        failsLater(hasText("Film anfragen") and hasClickAction(), "/api/v1/request", "Die Anfrage wurde nicht gesendet. Server antwortet nicht.")

        checkSeerr(model())
        tap(hasContentDescription("Anfragen") and hasClickAction())
        tap(hasContentDescription("Gemeldete Probleme") and hasClickAction())
        tap(hasText("Das Bild ruckelt") and hasClickAction())
        failsLater(hasText("Als gelöst markieren") and hasClickAction(), "/api/v1/issue/1/resolved", "Die Meldung wurde nicht geändert. Server antwortet nicht.")
    }

    /** Antworten mit abgelaufener Anmeldung: der Grund ist sie, nicht das Recht des Kontos. Seerr antwortet fuer beides mit 403. */
    @Test fun antwortMitAbgelaufenerAnmeldung() {
        debug("/__debug/permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        connected()
        screen.waitUntil(20_000) { model().seerr.user.value != null }
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        tap(hasContentDescription("Anfragen") and hasClickAction())
        tap(hasContentDescription("Gemeldete Probleme") and hasClickAction())
        tap(hasText("Das Bild ruckelt") and hasClickAction())
        waitText("Als gelöst markieren")
        settle()
        screen.onNode(hasSetTextAction()).performTextInput("Neue Datei liegt da")
        debug("/__debug/mode?set=expired")
        tap(hasText("Antworten") and hasClickAction())
        waitText("Seerr-Anmeldung abgelaufen. Melde dich in den Einstellungen neu bei Seerr an.")
        assertEquals("kein Wort von fehlendem Recht", 0, count(hasText("nicht möglich", substring = true)))
        assertEquals("der Verlauf bleibt stehen", 1, count(hasText("Das Bild ruckelt")))
        // Neu angemeldet, ist der Satz erledigt; was im Feld steht, bleibt
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { count(expired) == 0 }
        screen.onNode(hasSetTextAction() and hasText("Neue Datei liegt da")).assertExists()
    }

    private val expired = hasText("Seerr-Anmeldung abgelaufen", substring = true)

    /** Meldet neu bei Seerr an: der Satz zur abgelaufenen Anmeldung geht damit, nicht erst mit der Antwort, und danach steht `content` da. */
    private fun signInAgain(content: SemanticsMatcher) {
        debug("/__debug/delay?seerr=hold")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(10_000) { count(expired) == 0 }
        assertEquals("leer heisst eine Liste erst nach der Antwort", 0, count(hasText("Keine offenen", substring = true)))
        debug("/__debug/delay?seerr=0")
        screen.waitUntil(20_000) { count(content) == 1 }
    }

    /**
     * Neu angemeldet, laden die Seiten von selbst, die an der abgelaufenen Sitzung gescheitert waren (bis 1.2.127 stand dort weiter der alte Fehler, bis man
     * "Erneut versuchen" antippte).
     */
    @Test fun neuAngemeldetLadenDieSeiten() {
        fun whileExpired(open: () -> Unit) {
            debug("/__debug/mode?set=expired")
            open()
            screen.waitUntil(20_000) { count(expired) > 0 }
        }
        debug("/__debug/permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo
        connected()
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        whileExpired { tap(hasContentDescription("Anfragen") and hasClickAction()) }
        signInAgain(hasText("Anfrage 90001", substring = true) and hasClickAction())

        val issue = hasText("Das Bild ruckelt") and hasClickAction()
        whileExpired { tap(hasContentDescription("Gemeldete Probleme") and hasClickAction()) }
        signInAgain(issue)
        whileExpired { tap(issue) }
        signInAgain(hasText("Als gelöst markieren") and hasClickAction())

        val ask = hasText("Film anfragen") and hasClickAction()
        whileExpired {
            val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
            screen.runOnUiThread { navigator.push(Page.SeerrTitle("movie", 2468)) }
        }
        signInAgain(ask)
        // Ebenso, warum eine Anfrage scheiterte
        whileExpired { tap(ask) }
        settle()
        assertTrue("der Grund bleibt, bis die Anmeldung wieder gilt", count(expired) > 0)
        signInAgain(ask)
        screen.onNode(ask).assertIsEnabled()
    }

    /** Ebenso nach einem Ausfall: antwortet Seerr wieder, steht gleich die Liste da (bis 1.2.127 erst noch einmal der alte Fehler). */
    @Test fun nachDemAusfallStehtDieListe() {
        debug("/__debug/requests?count=1&open=1")
        connected()
        debug("/__debug/mode?set=down")
        tap(hasContentDescription("Anfragen") and hasClickAction())
        val again = hasText("Erneut versuchen") and hasClickAction()
        screen.waitUntil(20_000) { count(again) == 1 }
        checkSeerr(model())
        assertEquals(SeerrHub.Status.UNREACHABLE, model().seerr.connection.value.status)
        debug("/__debug/mode?set=ok")
        tap(again)
        val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
        screen.waitUntil(20_000) { count(request) == 1 }
    }

    /** Eine Anfrage laeuft zu Ende, auch wenn man gleich nach dem Tippen zurueckgeht (bis 1.2.127 brach sie mit der Seite ab). */
    @Test fun anfrageNachDemZurueck() {
        connected()
        search("Dialog", "Dialog Anfrage Film")
        val request = hasText("Film anfragen") and hasClickAction()
        screen.waitUntil(20_000) { count(request) == 1 }
        settle()
        val before = model().seerr.requestsTick.value
        debug("/__debug/delay?writes=hold")
        screen.onNode(request).performClick()
        waitServer { "held POST /api/v1/request" in state() }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.waitUntil(10_000) { count(hasSetTextAction()) == 1 } // wieder die Suche
        settle()
        debug("/__debug/delay?writes=0")
        waitServer { seerrState().getJSONArray("requests").length() == 1 }
        screen.waitUntil(20_000) { model().seerr.requestsTick.value > before }
    }

    /**
     * Seite einer Meldung: die Meldung und die angefangene Antwort stehen nach dem Drehen (die Aktivitaet beginnt neu) noch da; was gerade unterwegs ist,
     * kommt an und steht danach im Verlauf, und auch wer inzwischen zurueckgeht, bricht es nicht ab.
     */
    @Test fun meldungUeberstehtDrehenUndZurueck() {
        debug("/__debug/permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        connected()
        screen.waitUntil(20_000) { model().seerr.user.value != null }
        tap(hasContentDescription("Anfragen") and hasClickAction())
        tap(hasContentDescription("Gemeldete Probleme") and hasClickAction())
        // Noch ohne Meldung: unter jeder Auswahl steht ihr eigener Satz, und wer nur seine eigenen sieht, liest das
        waitText("Gemeldete Probleme erscheinen hier.")
        debug("/__debug/permissions?set=${32 + 4194304}")
        checkSeerr(model())
        waitText("Probleme, die du zu einem Titel meldest, erscheinen hier.")
        debug("/__debug/permissions?set=${1072 + 1048576}")
        checkSeerr(model())
        waitText("Gemeldete Probleme erscheinen hier.")
        tap(hasText("Gelöst") and hasClickAction())
        waitText("Gelöste Meldungen erscheinen hier.")
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        tap(hasText("Offen") and hasClickAction())
        tap(hasText("Das Bild ruckelt") and hasClickAction())
        waitText("Als gelöst markieren")
        settle()
        val field = hasSetTextAction()
        screen.onNode(field).performTextInput("Neue Datei liegt da")
        screen.waitForIdle()
        screen.activityRule.scenario.recreate()
        waitText("Das Bild ruckelt")
        screen.onNode(field and hasText("Neue Datei liegt da")).assertExists()
        shot("meldung-nach-dem-drehen")

        // Gedreht, waehrend die Antwort unterwegs ist: danach steht sie im Verlauf. Was derweil dazukam, bleibt als naechste Antwort im Feld
        debug("/__debug/delay?writes=hold")
        screen.onNode(hasText("Antworten") and hasClickAction()).performClick()
        waitServer { "held POST /api/v1/issue/1/comment" in state() }
        screen.activityRule.scenario.recreate()
        waitText("Das Bild ruckelt")
        screen.onNode(field).performTextInput(" und läuft")
        debug("/__debug/delay?writes=0")
        screen.waitUntil(20_000) { count(hasText("Neue Datei liegt da") and !field) == 1 }
        screen.onNode(field and hasText("und läuft")).assertExists()
        settle()

        // Als geloest markiert und gleich zurueck: der neue Stand kommt an, die Liste der offenen ist leer
        debug("/__debug/delay?writes=hold")
        screen.onNode(hasText("Als gelöst markieren") and hasClickAction()).performClick()
        waitServer { "held POST /api/v1/issue/1/resolved" in state() }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        waitText("Gemeldete Probleme")
        settle()
        debug("/__debug/delay?writes=0")
        waitText("Keine offenen Meldungen")
        assertEquals("geloest", 2, seerrState().getJSONArray("issues").getJSONObject(0).getInt("status"))
    }
}
