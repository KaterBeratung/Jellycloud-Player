package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.ui.shell.ADDRESS_NOTICE_MS
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Zweite (externe) Adresse fuer Server und Seerr (Plan-Apple-B114 P5, Apple-App Build 113) gegen den Testserver: die interne Adresse ist 127.0.0.1, die
 * externe localhost (derselbe Server). Ein Ausfall der internen stellt der Testserver nach (/__debug/down: Anfragen an 127.0.0.1 enden ohne Antwort).
 * Eintragen mit Fehlern, Wechsel nach einem Ausfall (die Seiten bauen neu auf), still zurueck, Entfernen waehrend der Benutzung, Ausfall waehrend der
 * Wiedergabe, dasselbe fuer Seerr.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1300dp-port-night-xxhdpi")
class SecondAddressFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    /** Dieselbe Adresse mit anderem Namen: der Testserver lauscht auf 127.0.0.1, "localhost" fuehrt dorthin. */
    private val alt get() = mock.replace("127.0.0.1", "localhost")
    private val host get() = mock.removePrefix("http://")
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty() && mock.contains("127.0.0.1"))
        debug("/__debug/reset?seerr=1")
    }

    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/down?clear=1") }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) = screen.waitForText(text, ms)
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private fun used() = model().client.value?.baseUrl
    /** Was die Kapsel "Verbunden über …" gerade sagt (fuer die Bedienungshilfen, ohne Umbruchstellen); null ohne Kapsel. */
    private fun notice(): String? = screen.onAllNodes(hasTestTag("addressNotice")).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    /**
     * Wartet Bild fuer Bild auf `ok`, bei angehaltener Uhr der Oberflaeche (vorher `mainClock.autoAdvance = false`): sonst liessen die Animationen einer
     * neu ladenden Startseite die vier Sekunden des Hinweises verstreichen, bevor der Test hinsieht.
     */
    private fun frames(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what: Kapsel ${notice()}, bereit ${model().addressNotice.value}, " +
                "faellig ${model().addressNoticeDue.value}, Fortsetzen ${model().handoff.capsuleShown.value}, Player ${PlaybackHost.open.value}, Adresse ${used()}")
            screen.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
    }
    private fun openProfileEditor(inMenu: () -> Unit = {}) {
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        inMenu()
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.onNode(hasText("demo") and hasClickAction()).performClick()
        waitText("Profil hinzufügen")
        screen.onNode(hasText("· aktiv", substring = true) and hasClickAction()).performClick()
        waitText("Externe Adresse")
    }

    @Test fun zweiteAdresseDesServers() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        val account = model().account.value!!

        // Eintragen: dieselbe Adresse und eine ohne Server werden abgelehnt, nichts gespeichert
        val same = runCatching { onMain { model().setAlternateAddress(account, mock) } }.exceptionOrNull()
        assertTrue("$same", same is JellyfinError && same.message == AppModel.SAME_ADDRESS)
        val none = runCatching { onMain { model().setAlternateAddress(account, "http://127.0.0.1:9") } }.exceptionOrNull()
        assertTrue("$none", none is JellyfinError)
        assertNull(model().account.value?.alternateUrl)

        // In der Oberflaeche: interne und externe Adresse, gespeichert; "Verbunden über" nennt die benutzte (die interne)
        openProfileEditor()
        val fields = screen.onAllNodes(hasSetTextAction())
        fields[2].performTextInput(alt)
        screen.onNode(hasText("Speichern") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().account.value?.alternateUrl == alt }
        waitText("Verbunden über")
        assertTrue(has(host))
        shot("zweite-adresse-profil")

        // Pruefung wie bei Start und Profilwechsel (mit Ansage): die Kapsel nennt die benutzte Adresse, auch ohne Wechsel; nach 4 s geht sie
        screen.mainClock.autoAdvance = false
        screen.runOnUiThread { model().checkAddress(announce = true) }
        frames("Hinweis intern") { notice() == "Verbunden über $host (intern)" }
        assertEquals(false, model().addressNoticeDue.value)
        screen.mainClock.advanceTimeBy(ADDRESS_NOTICE_MS - 1_000)
        assertEquals("nach 3 s noch da", "Verbunden über $host (intern)", notice())
        screen.mainClock.advanceTimeBy(2_000)
        frames("Hinweis geht nach 4 s", 5_000) { notice() == null }

        // Ausfall der internen Adresse: die App wechselt zur externen, die Seiten bauen neu auf, die Adresse ist fuer den naechsten Start gemerkt.
        // Apple 115.9: der Wechsel nennt die Adresse unten in der Kapsel und steht im Verbindungsprotokoll (ohne Zugangsdaten)
        val epoch = model().accountEpoch.value
        debug("/__debug/down?host=$host")
        screen.runOnUiThread { model().checkAddress() }
        frames("Hinweis extern") { notice()?.contains("(extern)") == true }
        assertEquals(alt, used())
        assertEquals("Verbunden über ${alt.removePrefix("http://")} (extern)", notice())
        shot("zweite-adresse-hinweis")
        screen.mainClock.autoAdvance = true
        assertEquals(epoch + 1, model().accountEpoch.value)
        // Gelesen ueber das Modell selbst (dieselben Einstellungen wie beim naechsten Start): ueber den Kontext der Activity sah der Test im vollen
        // Lauf (Robolectric, nach anderen Tests) leere Einstellungen, obwohl das Modell die Adresse gemerkt hatte
        assertEquals(alt, model().rememberedAddress(account.id))
        model().connectionLog.flush()
        val logText = model().connectionLog.file!!.readText()
        assertTrue(logText, logText.contains("Jellyfin: Adresse gewechselt auf $alt (die bisherige antwortet nicht)"))
        // Profilmenue und Einstellungen nennen die benutzte Adresse
        openProfileEditor(inMenu = {
            assertTrue(has("Aktiv · $alt"))
            shot("zweite-adresse-profilmenue")
        })
        waitText("localhost")
        shot("zweite-adresse-ausfall")

        // Die interne ist wieder da: still zurueck (kein Neuaufbau); der Hinweis nennt sie
        screen.mainClock.autoAdvance = false
        debug("/__debug/down?host=$host&on=0")
        screen.runOnUiThread { model().checkAddress() }
        frames("Hinweis zurueck") { notice() == "Verbunden über $host (intern)" }
        screen.mainClock.autoAdvance = true
        assertEquals(mock, used())
        assertEquals(epoch + 1, model().accountEpoch.value)
        assertEquals(mock, model().rememberedAddress(account.id))
        model().connectionLog.flush()
        assertTrue(model().connectionLog.file!!.readText().contains("Jellyfin: Adresse gewechselt auf $mock (Adresse des Profils wieder erreichbar)"))

        // Entfernt, waehrend sie benutzt wird: zurueck auf die interne
        debug("/__debug/down?host=$host")
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(15_000) { used() == alt }
        debug("/__debug/down?host=$host&on=0")
        onMain { model().setAlternateAddress(model().account.value!!, "") }
        screen.waitUntil(5_000) { used() == mock }
        assertNull(model().account.value?.alternateUrl)
    }

    /**
     * Waehrend der Wiedergabe bleibt die Adresse, ihr Strom haengt daran. Faellt sie in dieser Zeit aus (WLAN verlassen), wechselt die App, sobald der
     * Player zu ist, auch wenn er nie einen Plan bekam: sonst scheiterten danach alle Seiten.
     */
    @Test fun nachDerWiedergabeGiltDieErreichbareAdresse() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().setAlternateAddress(model().account.value!!, alt) }
        val film = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single() }
        PlaybackHost.start(screen.activity, model(), PlayRequest(film))
        try {
            assertTrue(PlaybackHost.isActive)
            debug("/__debug/down?host=$host")
            assertFalse(onMain { model().checkAddressNow() })
            assertEquals(mock, used())
        } finally {
            PlaybackHost.finished(0L, 0L, false, null, null)
        }
        screen.waitUntil(20_000) { used() == alt }
    }

    @Test fun zweiteAdresseVonSeerr() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Seerr ist erst nach der Anmeldung bei Seerr bekannt: vorher laesst sich keine zweite Adresse eintragen
        screen.waitUntil(5_000) { model().seerr.profileId != null }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(10_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        val same = runCatching { onMain { model().seerr.setAlternate(mock) } }.exceptionOrNull()
        assertTrue("$same", same is SeerrError && same.message == SeerrHub.SAME_ADDRESS)

        // In der Oberflaeche: Abschnitt "Zweite Adresse", gespeichert; "Verbunden über" in der Verbindung
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.onNode(hasText("Anfragen und Trends", substring = true) and hasClickAction()).performClick()
        waitText("Zweite Adresse")
        screen.onAllNodes(hasSetTextAction())[0].performTextReplacement(alt)
        screen.onNode(hasText("Speichern") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().account.value?.seerr?.alternateUrl == alt }
        waitText("Verbunden über")
        shot("zweite-adresse-seerr")

        // Ausfall: Seerr wechselt zur externen und bleibt verbunden; danach still zurueck
        debug("/__debug/down?host=$host")
        checkSeerr(model(), quiet = true)
        assertEquals(alt, model().seerr.client.value?.baseUrl)
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
        debug("/__debug/down?host=$host&on=0")
        checkSeerr(model(), quiet = true)
        assertEquals(mock, model().seerr.client.value?.baseUrl)
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
    }

    private fun signIn(): StoredAccount {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN && model().seerr.profileId != null }
        return model().account.value!!
    }

    /**
     * Laeuft die Sitzung unterwegs ab, steht die Anmeldung mit der externen Adresse da, ueber die das Profil verbunden war. Angemeldet unter ihr ist es
     * dasselbe Profil mit beiden Adressen, kein weiteres.
     */
    @Test fun unterwegsAngemeldetIstDasselbeProfil() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        debug("/__debug/down?host=$host")
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(15_000) { used() == alt }
        debug("/__debug/expire")
        screen.runOnUiThread { model().refreshAll() }
        waitText("Die Sitzung ist abgelaufen")
        val fields = screen.onAllNodes(hasSetTextAction())
        assertEquals(alt, fields[0].fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        fields[2].performTextInput("demo")
        screen.onNode(hasText("Anmelden") and hasClickAction()).performClick()
        waitText("Anfragen")
        assertEquals(listOf(account.id to alt), model().savedAccounts.value.map { it.id to it.alternateUrl })
        assertEquals(alt, used())
    }

    /**
     * Unterwegs antwortet nur die externe Adresse, und die Anmeldung gilt nicht mehr, bei Seerr wie beim Server: die App geht trotzdem dorthin und bittet dort
     * um eine neue. Bis 1.2.127 blieb sie an der internen, die niemand mehr erreicht, und jede Seite scheiterte.
     */
    @Test fun unterwegsAbgelaufen() {
        val account = signIn()
        onMain {
            model().setAlternateAddress(account, alt)
            model().seerr.connect(mock, "demo", "demo")
            model().seerr.setAlternate(alt)
        }
        debug("/__debug/mode?set=expired")
        debug("/__debug/down?host=$host")
        checkSeerr(model(), quiet = true)
        assertEquals(alt to SeerrHub.Status.UNAUTHORIZED, model().seerr.client.value?.baseUrl to model().seerr.connection.value.status)

        debug("/__debug/expire")
        screen.runOnUiThread { model().checkAddress() }
        waitText("Die Sitzung ist abgelaufen")
        val fields = screen.onAllNodes(hasSetTextAction())
        assertEquals(listOf(alt, "demo"), (0..1).map { fields[it].fetchSemanticsNode().config[SemanticsProperties.EditableText].text })
        fields[2].performTextInput("demo")
        screen.onNode(hasText("Anmelden") and hasClickAction()).performClick()
        waitText("Anfragen")
        assertEquals("dasselbe Profil mit beiden Adressen", listOf(account.id to alt), model().savedAccounts.value.map { it.id to it.alternateUrl })
        assertEquals(alt, used())
    }

    /**
     * Neue Adresse fuer ein Profil, bei dem die Kennung des Servers fehlt (aus der Capacitor-App uebernommen): ein fremder Jellyfin-Server bekommt die
     * Anmeldung nicht zu sehen (bis 1.2.127 ging sie mit der ersten Frage nach dem Konto an ihn), auch nicht, wenn die bisherige Adresse gerade schweigt. Mit
     * der naechsten Verbindung merkt sich die App die Kennung; dann geht es auch ohne die bisherige.
     */
    @Test fun neueAdresseOhneKennungDesServers() {
        val before = signIn()
        val taken = before.copy(serverId = null)
        onMain {
            model().accounts.replace(before.id, taken)
            // Aktiv ist dabei ein anderes Profil: sonst traegt schon die laufende Verbindung die Kennung nach
            model().accounts.add(StoredAccount("http://192.168.1.20:8096", "Ferienhaus", "Gast", "Alex", "token-2", deviceId = "geraet-2", serverId = "ferienhaus"))
        }
        fun change(to: String) = runCatching { onMain { model().changeServerAddress(taken, to) } }.exceptionOrNull()?.message
        MockWebServer().use { foreign ->
            foreign.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"Id":"fremd","ServerName":"Fremd","Version":"10.11.0","ProductName":"Jellyfin Server"}""")
            }
            foreign.start()
            assertEquals(AppModel.PROFILE_UNKNOWN, change(foreign.url("/").toString()))
            // `toMultimap`: als Text zeigte OkHttp den Kopf Authorization geschwaerzt
            val asked = List(foreign.requestCount) { foreign.takeRequest().run { "$path ${headers.toMultimap()}" } }
            assertTrue("Gefragt nur nach der Kennung: $asked", asked.isNotEmpty() && asked.none { taken.token in it })
        }
        debug("/__debug/down?host=$host")
        assertEquals(AppModel.OLD_ADDRESS_DOWN, change(alt))
        debug("/__debug/down?clear=1")

        screen.runOnUiThread { model().switchAccount(taken) }
        screen.waitUntil(15_000) { model().account.value?.serverId == before.serverId }
        assertEquals(taken.id, model().account.value?.id)
        debug("/__debug/down?host=$host")
        assertNull(change(alt))
        screen.waitUntil(5_000) { model().account.value?.url == alt }
    }

    /**
     * Unterwegs, verbunden ueber die externe Adresse, laeuft die Anmeldung bei Seerr ab: neu angemeldet wird dort, wo es antwortet (bis 1.2.127 nur unter
     * der internen, also gar nicht), und beide Adressen bleiben. Auch nach einem Neustart ohne Sitzung beginnt es unter der externen.
     */
    @Test fun unterwegsNeuBeiSeerrAnmelden() {
        signIn()
        onMain {
            model().seerr.connect(mock, "demo", "demo")
            model().seerr.setAlternate(alt)
        }
        debug("/__debug/down?host=$host")
        checkSeerr(model(), quiet = true)
        assertEquals(alt, model().seerr.client.value?.baseUrl)
        debug("/__debug/mode?set=expired")
        checkSeerr(model(), quiet = true)
        assertEquals(SeerrHub.Status.UNAUTHORIZED, model().seerr.connection.value.status)

        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.onNode(hasText("Anfragen und Trends", substring = true) and hasClickAction()).performClick()
        waitText("Anmeldung abgelaufen")
        screen.onAllNodes(hasSetTextAction())[1].performTextInput("demo")
        screen.onNode(hasText("Mit Passwort anmelden") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        fun addresses() = model().seerr.client.value.let { listOf(it?.origin, it?.baseUrl) }
        assertEquals("gefuehrt unter der internen, verbunden ueber die externe", listOf(mock, alt), addresses())
        val saved = model().account.value!!
        assertEquals(mock to alt, saved.seerr?.let { it.url to it.alternateUrl })
        assertEquals("fuer ein weiteres Profil", mock, model().lastSeerrUrl)

        screen.runOnUiThread { model().seerr.activate(saved.copy(seerr = saved.seerr!!.copy(cookie = ""))) }
        assertEquals("ohne Sitzung", listOf(mock, alt), addresses())
        // Mit der neuen Sitzung geht es auch wieder ueber die interne
        screen.runOnUiThread { model().seerr.activate(saved) }
        debug("/__debug/down?clear=1")
        checkSeerr(model())
        assertEquals(listOf(mock, mock), addresses())
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
    }

    /** Wieder zu Hause geht Seerr still zurueck an die interne Adresse: die Liste der Anfragen bleibt dabei stehen (bis 1.2.127 verschwand sie und lud neu). */
    @Test fun anfragenBleibenBeimWechselDerAdresse() {
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo
        signIn()
        onMain {
            model().seerr.connect(mock, "demo", "demo")
            model().seerr.setAlternate(alt)
        }
        debug("/__debug/down?host=$host")
        checkSeerr(model(), quiet = true)
        assertEquals(alt, model().seerr.client.value?.baseUrl)
        screen.onNode(hasContentDescription("Anfragen") and hasClickAction()).performClick()
        val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
        fun shown() = screen.onAllNodes(request).fetchSemanticsNodes().size
        screen.waitUntil(20_000) { shown() == 1 }

        debug("/__debug/down?clear=1")
        debug("/__debug/delay?seerr=/request") // was jetzt neu geladen wird, kommt vorerst nicht
        checkSeerr(model(), quiet = true)
        assertEquals(mock, model().seerr.client.value?.baseUrl)
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        assertEquals(1, shown())
        debug("/__debug/delay?seerr=0")
    }
}
