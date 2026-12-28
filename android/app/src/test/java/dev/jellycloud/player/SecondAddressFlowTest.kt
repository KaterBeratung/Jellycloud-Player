package dev.jellycloud.player

import android.net.ConnectivityManager
import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.LibraryFilterMemory
import dev.jellycloud.player.core.SeerrAccount
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.shell.ADDRESS_NOTICE_MS
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/reset?seerr=1") } // samt Ausfaellen und Umleitungen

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
                "faellig ${model().addressNoticeDue.value}, Fortsetzen ${model().handoff.feed.value.offers.size}, Player ${PlaybackHost.open.value}, Adresse ${used()}")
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

    /**
     * Abgemeldet, waehrend die Adresse dieses Profils noch geprueft wird (sein Server antwortet nicht): das naechste Profil bekommt eine eigene Pruefung und
     * geht zur externen. Bis 1.2.128 zaehlte die laufende fuer es mit, und es blieb an der internen, die niemand erreicht.
     */
    @Test fun abgemeldetWaehrendDerPruefung() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        MockWebServer().use { silent ->
            silent.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
            silent.start()
            val other = StoredAccount(silent.address, "Ferienhaus", "Gast", "Alex", "token-2", deviceId = "geraet-2", serverId = "ferienhaus")
            onMain {
                model().accounts.add(other)
                model().accounts.activate(account.id)
            }
            screen.runOnUiThread { model().switchAccount(other) }
            screen.waitUntil(10_000) { used() == silent.address }
            debug("/__debug/down?host=$host")
            screen.runOnUiThread { model().checkAddress() }
            settled()
            screen.runOnUiThread { model().signOut() }
            screen.waitUntil(15_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); used() == alt }
        }
    }

    /**
     * Still zurueck auf der internen Adresse (die Seiten bleiben stehen): die Mediathek blaettert ueber sie weiter. Bis 1.2.128 fragte sie die externe,
     * mit der sie aufgegangen war, und zeigte einen Fehler, wenn die nicht mehr antwortete.
     */
    @Test fun mediathekBlaettertUeberDieAktuelleAdresse() {
        debug("/__debug/movies?count=150")
        try {
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            onMain { model().setAlternateAddress(model().account.value!!, alt) }
            debug("/__debug/down?host=$host")
            screen.runOnUiThread { model().checkAddress() }
            screen.waitUntil(20_000) { used() == alt }
            val last = runBlocking {
                model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName",
                    "sortOrder" to "Descending", "limit" to "1"))
            }.items.single().name!!
            screen.waitForIdle()
            screen.onNode(hasContentDescription("Filme")).performClick()
            waitText(" Titel")

            debug("/__debug/down?host=$host&on=0")
            screen.runOnUiThread { model().checkAddress() }
            screen.waitUntil(20_000) { used() == mock }
            debug("/__debug/down?host=${alt.removePrefix("http://")}")
            screen.waitUntil(20_000) {
                screen.onNode(hasTestTag("libraryGrid")).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
                screen.mainClock.advanceTimeBy(300)
                screen.waitForIdle()
                assertFalse("Fehler am Ende", has("Erneut versuchen"))
                has(last)
            }
        } finally {
            debug("/__debug/movies?count=0")
        }
    }

    // ---------- Ein 401 heisst nicht immer, dass die Sitzung abgelaufen ist ----------

    /** Unter der Adresse des Profils antwortet jetzt ein anderer Jellyfin: er kennt die Anmeldung des Profils nicht. */
    private fun foreign(address: String) = debug("/__debug/server?host=${address.removePrefix("http://")}&id=fremd")
    private fun asked(path: String): Int = state().getJSONArray("log").let { log -> (0 until log.length()).count { log.getJSONObject(it).optString("at") == path } }
    private fun state() = OkHttpClient().newCall(Request.Builder().url("$alt/__debug/state").build()).execute().use { org.json.JSONObject(it.body!!.string()) }
    /** Laesst zu Ende kommen, was am Server noch gefragt wird. */
    private fun settled() = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) }
    private fun film() = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single() }
    private fun open(page: Page) = screen.runOnUiThread { ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(page) }

    /**
     * Im fremden WLAN antwortet unter der internen Adresse ein anderer Jellyfin und lehnt die Anmeldung ab: die App geht zur externen, das Profil bleibt
     * angemeldet. Bis 1.2.128 hiess das "Die Sitzung ist abgelaufen". Hilft die andere auch nicht, sagt die Seite, wer da antwortet, und im eigenen Netz geht
     * es weiter.
     */
    @Test fun andererServerUnterDerInternenAdresse() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        foreign(mock)
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(20_000) { used() != mock }
        assertEquals(alt to AppModel.Phase.SIGNED_IN, used() to model().phase.value)
        assertEquals(account.copy(alternateUrl = alt), model().account.value)
        assertNull(model().expiredAccount)

        foreign(alt)
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText("Hier antwortet ein anderer Server")
        assertEquals(alt to AppModel.Phase.SIGNED_IN, used() to model().phase.value)
        assertEquals(account.copy(alternateUrl = alt), model().account.value)
        shot("adresse-anderer-server")

        debug("/__debug/server?clear=1")
        screen.onNode(hasText("Erneut versuchen") and hasClickAction()).performClick()
        waitText(" Titel")
    }

    /** Mehrere Ablehnungen zugleich (jede Reihe der Startseite) teilen sich eine Nachfrage, und die Kennung wird ohne Anmeldung erfragt. */
    @Test fun gleichzeitigeAblehnungenTeilenSichEinePruefung() {
        signIn()
        waitText("Weiterschauen")
        val before = asked("/Users/Me")
        screen.runOnUiThread { repeat(5) { model().sessionExpired(model().client.value!!) } }
        screen.waitUntil(10_000) { asked("/Users/Me") > before }
        settled()
        assertEquals(before + 1, asked("/Users/Me"))
        assertEquals("/Users/Me nahm sie an: sie gilt weiter", AppModel.Phase.SIGNED_IN, model().phase.value)
    }

    /**
     * Ein Zugang vor dem Server (Anmeldeseite eines Proxys) lehnt alles mit 401 ab: das ist kein Jellyfin, der Server ist nicht erreichbar. Das Profil bleibt
     * angemeldet, sein Token bekommt der Zugang nach der Ablehnung nicht noch einmal zu sehen; mit zweiter Adresse geht es dort weiter.
     */
    @Test fun zugangVorDemServerLehntAb() {
        var closed = false
        val http = OkHttpClient()
        MockWebServer().use { gate ->
            gate.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (closed) return MockResponse().setResponseCode(401).setHeader("Content-Type", "text/html").setBody("<html><body>Bitte anmelden</body></html>")
                    if (request.path!!.startsWith("/socket")) return MockResponse().setResponseCode(404)
                    val type = request.getHeader("Content-Type")?.toMediaTypeOrNull()
                    val body = if (request.method == "POST") request.body.readByteArray().toRequestBody(type) else null
                    return http.newCall(Request.Builder().url(mock + request.path).method(request.method!!, body)
                        .header("Authorization", request.getHeader("Authorization").orEmpty()).build()).execute().use {
                        MockResponse().setResponseCode(it.code).setHeader("Content-Type", it.header("Content-Type").orEmpty()).setBody(Buffer().write(it.body!!.bytes()))
                    }
                }
            }
            gate.start()
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(gate.address, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN && model().seerr.profileId != null }
            waitText("Weiterschauen")
            val account = model().account.value!!
            val film = film()

            closed = true
            open(Page.Detail(film.id, film.name))
            waitText("Dein Server antwortet nicht")
            assertEquals(gate.address to AppModel.Phase.SIGNED_IN, used() to model().phase.value)

            onMain { model().accounts.setAlternate(account.id, mock, account.serverId) }
            screen.runOnUiThread { model().sessionExpired(model().client.value!!) }
            screen.waitUntil(20_000) { used() == mock }
            assertEquals(account.id to AppModel.Phase.SIGNED_IN, model().account.value?.id to model().phase.value)
        }
    }

    /** Waehrend der Wiedergabe wechselt nichts, und niemand wird abgemeldet, weil dort ein anderer Jellyfin antwortet; danach gilt die andere Adresse. */
    @Test fun andererServerWaehrendDerWiedergabe() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        PlaybackHost.start(screen.activity, model(), PlayRequest(film()))
        try {
            assertTrue(PlaybackHost.isActive)
            foreign(mock)
            assertFalse(onMain { model().checkAddressNow() })
            screen.runOnUiThread { model().sessionExpired(model().client.value!!) }
            settled()
            assertEquals(mock to AppModel.Phase.SIGNED_IN, used() to model().phase.value)
        } finally {
            PlaybackHost.finished(0L, 0L, false, null, null)
        }
        screen.waitUntil(20_000) { used() == alt }
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)
    }

    /**
     * Zu Hause losgegangen: die erste Seite, die die interne Adresse nicht mehr erreicht, bringt die App zur externen, ohne dass jemand tippt. Bis 1.2.138
     * blieb sie beim Fehler stehen, bis man "Erneut versuchen" waehlte, in die App zurueckkehrte oder das Netz wechselte.
     */
    @Test fun eineSeiteFindetDieAndereAdresse() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        val film = film()
        debug("/__debug/down?host=$host")
        open(Page.Detail(film.id, film.name))
        screen.waitUntil(20_000) { used() == alt }
        waitText("Weiterschauen")
        assertFalse(has("Erneut versuchen"))
    }

    /**
     * Antwortete auch die externe nicht, sagt die Seite "Server antwortet nicht": "Erneut versuchen" sucht beide Adressen, ohne den Takt abzuwarten. Bis
     * 1.2.128 fragte es immer nur die eine, die niemand mehr erreicht.
     */
    private fun retryFindsTheOtherAddress() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        val film = film()
        debug("/__debug/down?host=$host")
        debug("/__debug/down?host=${alt.removePrefix("http://")}")
        open(Page.Detail(film.id, film.name))
        val again = hasText("Erneut versuchen") and hasClickAction()
        screen.waitUntil(20_000) { screen.onAllNodes(again).fetchSemanticsNodes().isNotEmpty() }
        settled()
        debug("/__debug/down?host=${alt.removePrefix("http://")}&on=0")
        assertEquals("beide schwiegen", mock, used())
        screen.onNode(again).performClick()
        screen.waitUntil(20_000) { used() == alt }
        waitText("Weiterschauen")
        assertFalse(has("Erneut versuchen"))
    }

    @Test fun erneutVersuchenFindetDieAndereAdresse() {
        retryFindsTheOtherAddress()
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        assertTrue("keine Kapsel, die den alten Fehler nennt", screen.onAllNodes(hasTestTag("retryNotice")).fetchSemanticsNodes().isEmpty())
    }

    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherErneutVersuchenFindetDieAndereAdresse() {
        retryFindsTheOtherAddress()
        screen.waitUntil(10_000) { screen.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * Meldet sich ein Profil neu an und bekommt dabei eine andere Geraetekennung, endet die alte Anmeldung am Server: bis 1.2.128 blieb sie dort als zweites
     * Geraet stehen, samt gueltigem Token. Bei gleicher Kennung meldet Jellyfin die alte selbst ab; ein Abmelden traefe die neue.
     */
    @Test fun abgeloesteAnmeldungEndetAmServer() {
        val account = signIn()
        fun signInAgain() {
            val epoch = model().accountEpoch.value
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().accountEpoch.value > epoch }
        }
        signInAgain()
        assertEquals(account.deviceId, model().account.value?.deviceId)

        // Ein Profil an einem anderen Server traegt dieselbe Kennung (aus der Capacitor-App): die neue Anmeldung bekommt eine eigene
        onMain {
            model().accounts.add(StoredAccount("http://192.168.1.20:8096", "Ferienhaus", "Gast", "Alex", "token-2", deviceId = account.deviceId, serverId = "ferienhaus"))
            model().accounts.activate(account.id)
        }
        signInAgain()
        assertNotEquals(account.deviceId, model().account.value?.deviceId)
        screen.waitUntil(10_000) { logouts().isNotEmpty() }
        assertEquals("genau die abgeloeste, nicht die gleiche Kennung davor", listOf(account.deviceId), logouts())
    }

    // ---------- Eine gemerkte Adresse leitet um (der Server antwortet nur noch ueber https, oder er ist umgezogen) ----------

    /** Leitet ab jetzt alles unter `from` um, wie ein Proxy vor dem Server; die Steuerung des Testservers antwortet weiter. */
    private fun redirect(from: String, to: String) = debug("/__debug/redirect?host=${from.removePrefix("http://")}&to=$to")

    /** Ein eigener Rechner, der alles nach `to` umleitet: eine dritte Adresse desselben Servers. */
    private fun gateway(to: String) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(301).setHeader("Location", to + request.path)
        }
        start()
    }
    private val MockWebServer.address get() = "http://127.0.0.1:$port"

    /** Eine weitere Adresse desselben Servers: ein eigener Anschluss, der alles an ihn weiterreicht. `seen` bekommt jede Anfrage. */
    private fun front(seen: (RecordedRequest) -> Unit = {}) = MockWebServer().apply {
        val http = OkHttpClient.Builder().followRedirects(false).build()
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen(request)
                return request.forward(alt, http)
            }
        }
        start()
    }
    /** Dieselbe Adresse unter einem anderen Namen: fuer die App ein anderer Rechner. */
    private val MockWebServer.elsewhere get() = "http://localhost:$port"

    private fun logouts() = state().getJSONArray("log").let { log -> (0 until log.length()).map { log.getJSONObject(it) } }
        .filter { it.optString("at") == "/Sessions/Logout" }.map { it.optString("deviceId") }

    /** Wartet auf ein Modell, das keine Oberflaeche zeigt: dabei laeuft der Hauptthread nicht von selbst weiter. */
    private fun idling(ok: () -> Boolean) = screen.waitUntil(15_000) { shadowOf(Looper.getMainLooper()).idle(); ok() }

    /** Wie ein Neustart der App: ein neues Modell, das seine Profile aus derselben Ablage liest. */
    private fun restarted(check: (AppModel) -> Unit) {
        val models = ViewModelStore()
        try {
            lateinit var next: AppModel
            screen.runOnUiThread { next = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(screen.activity.application))[AppModel::class.java] }
            idling { next.phase.value != AppModel.Phase.LAUNCHING }
            check(next)
        } finally {
            screen.runOnUiThread { models.clear() }
        }
    }

    /**
     * Leitet die Adresse des Profils um, tritt die neue an ihre Stelle, ohne neue Anmeldung und ohne dass etwas verloren geht: eigener Name, Reihen, Filter,
     * Seerr, Mitteilungen. Bis 1.2.128 scheiterte jede Seite, bis man die Adresse von Hand aenderte.
     */
    @Test fun umgeleiteteAdresseWirdErsetzt() = front().use { front ->
        val next = front.address
        debug("/__debug/requests?count=1&open=1")
        val before = signIn()
        onMain {
            model().accounts.rename(before.id, "Wohnzimmer")
            model().settings.update {
                it.copy(homeRowsByProfile = mapOf(before.id to HomeRowSetup(hidden = listOf("latest"))),
                    libraryFiltersByProfile = mapOf(before.id to LibraryFilterMemory(remember = true)))
            }
            model().seerr.connect(mock, "demo", "demo")
        }
        screen.waitUntil(10_000) { model().notifications.active }
        screen.runOnUiThread { model().notifications.markOffered() }
        val seerr = model().account.value!!.seerr!!
        val owner = model().seerr.owner!!
        idling { model().myRequests.of(owner) != null }
        debug("/__debug/delay?requests=hold") // ab jetzt kommt "Meine Anfragen" nur noch aus dem, was gemerkt ist
        val epoch = model().accountEpoch.value
        val states = mutableListOf<SeerrHub.Status>()
        val watching = CoroutineScope(Dispatchers.Main.immediate).launch { model().seerr.connection.collect { states += it.status } }

        redirect(mock, next)
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(20_000) { used() == next }
        // Seerr steht hinter derselben Umleitung und geht mit, sobald eine Anfrage daran scheitert; derselbe Rechner unter einem anderen Anschluss, dorthin darf
        // auch seine Sitzung
        screen.waitUntil(20_000) { model().savedAccounts.value.single().seerr?.url == next }
        val now = model().account.value!!
        assertEquals("dasselbe Profil unter der neuen Adresse", listOf(before.copy(url = next, alias = "Wohnzimmer", seerr = seerr.copy(url = next))),
            model().savedAccounts.value)
        assertEquals("die Seiten bleiben stehen", epoch, model().accountEpoch.value)
        val prefs = onMain { model().settings.current() }
        assertEquals(mapOf(now.id to HomeRowSetup(hidden = listOf("latest"))), prefs.homeRowsByProfile)
        assertEquals(mapOf(now.id to LibraryFilterMemory(remember = true)), prefs.libraryFiltersByProfile)
        assertEquals("Mitteilungen", listOf(now.id, next), model().notifications.run { listOf(profile, seerrUrl) })
        assertEquals("ihre Oberflaeche", now.id to true, model().notifications.state.value.run { profile to offered })
        assertEquals("Seerr gehoert zum selben Profil", now.id, model().seerr.profileId)
        assertEquals(listOf(next, next), model().seerr.client.value.let { listOf(it?.origin, it?.baseUrl) })
        assertEquals("Seerr blieb die ganze Zeit verbunden", listOf(SeerrHub.Status.CONNECTED), states.distinct())
        watching.cancel()
        assertEquals("dasselbe Konto", owner.copy(profile = now.id, address = next), model().seerr.owner)
        assertEquals("Meine Anfragen gehoeren weiter dazu", 1, model().myRequests.of(model().seerr.owner!!)?.size)
        debug("/__debug/delay?requests=0")
        restarted { assertEquals("Der naechste Start beginnt dort", next, it.client.value?.baseUrl) }
    }

    /**
     * Ist der Server umgezogen, endet die Sitzung beim Abmelden und beim Entfernen eines Profils am Ziel: sonst gaelte sie dort weiter, und niemand kennte sie
     * mehr.
     */
    @Test fun abmeldenNachEinemUmzug() {
        val account = signIn()
        onMain {
            model().accounts.add(account.copy(userId = "gast", userName = "gast", deviceId = "geraet-des-gastes"))
            model().accounts.activate(account.id)
        }
        redirect(mock, alt)
        screen.runOnUiThread { model().removeAccount(model().savedAccounts.value.single { it.userName == "gast" }) {} }
        idling { logouts() == listOf("geraet-des-gastes") }
        screen.runOnUiThread { model().signOut() }
        idling { logouts() == listOf("geraet-des-gastes", account.deviceId) }
    }

    /** Der Umzug beginnt, waehrend die App offen ist: die erste Seite, die daran scheitert, bringt die Verbindung dorthin und laedt. */
    @Test fun eineSeiteFindetDenUmzug() {
        signIn()
        val film = film()
        settled()
        redirect(mock, alt)
        open(Page.Detail(film.id, film.name))
        screen.waitUntil(20_000) { used() == alt }
        waitText("Besetzung")
    }

    /** Dabei ist sein Editor offen: das Feld zeigt die neue Adresse, der eben eingegebene Name bleibt und laesst sich speichern. */
    @Test fun editorGehtMitDerNeuenAdresse() {
        signIn()
        openProfileEditor()
        screen.onAllNodes(hasSetTextAction())[0].performTextReplacement("Wohnzimmer")
        redirect(mock, alt)
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(20_000) { used() == alt }
        screen.waitForIdle()
        assertEquals(listOf("Wohnzimmer", alt, ""), (0..2).map { screen.onAllNodes(hasSetTextAction())[it].fetchSemanticsNode().config[SemanticsProperties.EditableText].text })
        screen.onNode(hasText("Speichern") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().account.value?.alias == "Wohnzimmer" }
        assertEquals(listOf(alt), model().savedAccounts.value.map { it.url })
    }

    /** Dasselbe Konto ist unter der neuen Adresse schon als eigenes Profil gemerkt: beide bleiben, nur die Verbindung geht dorthin, und sie bleibt dort. */
    @Test fun doppeltGemerktBleibtBeimUmleiten() {
        val account = signIn()
        front().use { second -> // eine zweite Adresse, die auch antwortet
            onMain {
                model().accounts.add(account.copy(url = alt))
                model().accounts.setAlternate(account.id, second.address, null)
                model().accounts.activate(account.id)
            }
            val saved = model().savedAccounts.value
            redirect(mock, alt)
            onMain { model().checkAddressNow() }
            assertEquals(alt, used())
            assertFalse("die naechste Pruefung wechselt nicht", onMain { model().checkAddressNow() })
            assertEquals(alt to account.id, used() to model().account.value?.id)
            assertEquals(saved, model().savedAccounts.value)
        }
    }

    /** Waehrend der Wiedergabe zieht nichts um, ihr Strom haengt an der alten Adresse; danach schon. */
    @Test fun umleitungWartetAufDasEndeDerWiedergabe() {
        val account = signIn()
        val film = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single() }
        PlaybackHost.start(screen.activity, model(), PlayRequest(film))
        try {
            assertTrue(PlaybackHost.isActive)
            redirect(mock, alt)
            assertFalse(onMain { model().checkAddressNow() })
            assertEquals(mock to account.id, used() to model().account.value?.id)
        } finally {
            PlaybackHost.finished(0L, 0L, false, null, null)
        }
        screen.waitUntil(20_000) { used() == alt }
        assertEquals(alt to null, model().account.value?.let { it.url to it.alternateUrl })
    }

    /** Leitet die zweite Adresse um, wird sie ersetzt; die erste und das Profil bleiben. */
    @Test fun umgeleiteteZweiteAdresseWirdErsetzt() {
        val account = signIn()
        gateway(alt).use { front ->
            onMain { model().accounts.setAlternate(account.id, front.address, account.serverId) }
            debug("/__debug/down?host=$host")
            screen.runOnUiThread { model().checkAddress() }
            screen.waitUntil(20_000) { used() == alt }
        }
        assertEquals(listOf(account.id to alt), model().savedAccounts.value.map { it.id to it.alternateUrl })
        assertEquals(alt, model().rememberedAddress(account.id))
    }

    /**
     * Fuehrt die Umleitung nicht zum Server des Profils (Anmeldeseite eines WLANs, ein anderer Jellyfin), bleibt das Profil, wie es ist, und dort kommt
     * keine Anmeldung an.
     */
    @Test fun umleitungWoandershinZaehltNicht() {
        val account = signIn()
        val page = MockResponse().setHeader("Content-Type", "text/html").setBody("<html><body>Willkommen im Hotel</body></html>")
        val foreign = MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"Id":"fremd","ServerName":"Fremd","Version":"10.11.0","ProductName":"Jellyfin Server"}""")
        for (answer in listOf(page, foreign)) MockWebServer().use { other ->
            other.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer }
            other.start()
            redirect(mock, other.address)
            assertFalse(onMain { model().checkAddressNow() })
            assertEquals(listOf(account), model().savedAccounts.value)
            assertEquals(mock, used())
            val asked = List(other.requestCount) { other.takeRequest().run { "$path ${headers.toMultimap()}" } }
            assertTrue("$asked", asked.none { account.token in it })
        }
    }

    /** Das Ende erreicht die interne Adresse nicht mehr (WLAN verlassen): es kommt ueber die externe nach, sobald die App dorthin gewechselt hat. */
    @Test fun dasEndeKommtUeberDieErreichbareAdresseNach() {
        val account = signIn()
        onMain { model().setAlternateAddress(account, alt) }
        val film = runBlocking { model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single() }
        PlaybackHost.start(screen.activity, model(), PlayRequest(film))
        val player = Robolectric.buildActivity(PlayerActivity::class.java, shadowOf(screen.activity).nextStartedActivity).setup()
        fun field(name: String): Any? = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(player.get())
        try {
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); field("loading") == false }
            (field("player") as Player).stop()
            (field("listener") as Player.Listener).onPlaybackStateChanged(Player.STATE_READY)
            (field("player") as Player).seekTo(1_234_000)
            debug("/__debug/down?host=$host")
        } finally {
            player.get().closeFromHost()
            player.pause().stop().destroy()
        }
        fun saved() = OkHttpClient().newCall(Request.Builder().url("$alt/__debug/state").build()).execute().use {
            JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
        }["progress"]!!.jsonObject[film.id]?.jsonPrimitive?.long
        screen.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); saved() == 12_340_000_000L }
        assertEquals(alt, used())
        debug("/__debug/reset?all=1")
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
     * Dasselbe Konto am selben Server, angemeldet unter einer Adresse, die das Profil noch nicht hatte: sie wird seine zweite und die zuletzt benutzte, auch
     * wenn alle vier Plaetze belegt sind. Bis 1.2.128 entstand ein zweites Profil, oder die Grenze von vier stand im Weg.
     */
    @Test fun unterNeuerAdresseAngemeldetIstDasselbeProfil() {
        val account = signIn()
        onMain {
            model().accounts.rename(account.id, "Wohnzimmer")
            for (n in 2..4) model().accounts.add(StoredAccount("http://192.168.1.2$n:8096", "Server $n", "Gast", "Gast $n", "token-$n", deviceId = "geraet-$n",
                serverId = "anderer-$n"))
            model().accounts.activate(account.id)
        }
        val before = model().savedAccounts.value.map { it.id }.toSet()
        screen.runOnUiThread { model().login(alt, "demo", "demo") }
        screen.waitUntil(20_000) { !model().isBusy.value }
        assertNull(model().errorMessage.value)
        assertEquals(before, model().savedAccounts.value.map { it.id }.toSet())
        assertEquals(account.copy(alias = "Wohnzimmer", alternateUrl = alt), model().account.value)
        assertEquals(alt to alt, used() to model().rememberedAddress(account.id))
        debug("/__debug/down?host=$host")
        restarted { assertEquals("Der naechste Start beginnt dort", alt, it.client.value?.baseUrl) }
    }

    /** Leitet die erste Adresse selbst zur neuen um, tritt die an ihre Stelle: kein Paar, dessen eine Haelfte nur auf die andere zeigt. */
    @Test fun ersteAdresseLeitetZurNeuenUm() {
        val account = signIn()
        redirect(mock, alt)
        screen.runOnUiThread { model().login(alt, "demo", "demo") }
        screen.waitUntil(20_000) { model().account.value?.url == alt }
        assertEquals(listOf(account.copy(url = alt)), model().savedAccounts.value)
        assertEquals(listOf(alt, alt), model().client.value.let { listOf(it?.origin, it?.baseUrl) })
    }

    /** Ohne die Kennung des Servers (aus der Capacitor-App) erkennt die App ein Profil unter einer neuen Adresse nicht: sie traegt sie beim Start nach. */
    @Test fun kennungDesServersWirdNachgetragen() {
        val account = signIn()
        onMain {
            model().accounts.replace(account.id, account.copy(serverId = null))
            model().accounts.add(StoredAccount("http://192.168.1.20:8096", "Ferienhaus", "Gast", "Alex", "token-2", deviceId = "geraet-2", serverId = "ferienhaus"))
        }
        restarted { next -> idling { next.accounts.accounts.value.accounts.first { it.id == account.id }.serverId == account.serverId } }
    }

    /** Ein Start fragt nur einmal nach dem Benutzer des Profils: dieselbe Antwort sagt, ob der Server da ist und ob das Konto ihn verwalten darf. */
    @Test fun derStartFragtEinmal() {
        debug("/__debug/admin?on=1")
        try {
            signIn()
            settled()
            debug("/__debug/reset") // das Protokoll beginnt neu
            restarted { next ->
                idling { next.serverAdmin.value }
                settled()
            }
            assertEquals(1, asked("/Users/Me"))
        } finally { debug("/__debug/admin?on=0") }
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

    /**
     * Die Sitzung bei Seerr gilt nicht mehr (abgelaufen, verworfen), und die App wurde seitdem neu gestartet: "Neu anmelden" fragt die interne Adresse und,
     * weil sie unterwegs schweigt, die externe. Bis 1.2.128 hiess es "Seerr nicht erreichbar".
     */
    @Test fun neuBeiSeerrAnmeldenFindetDieAndereAdresse() {
        signIn()
        onMain {
            model().seerr.connect(mock, "demo", "demo")
            model().seerr.setAlternate(alt)
        }
        val saved = model().account.value!!
        screen.runOnUiThread { model().seerr.activate(saved.copy(seerr = saved.seerr!!.copy(cookie = ""))) }
        debug("/__debug/down?host=$host")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
        assertEquals(listOf(mock, alt), model().seerr.client.value.let { listOf(it?.origin, it?.baseUrl) })
        assertEquals("beide bleiben", mock to alt, model().account.value?.seerr?.let { it.url to it.alternateUrl })
    }

    /** Leitet die zweite Adresse von Seerr um, wird sie ersetzt; Sitzung und erste Adresse bleiben. */
    @Test fun umgeleiteteZweiteAdresseVonSeerr() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        front().use { front -> gateway(front.address).use { second ->
            val seerr = seerrWith(second.address)
            debug("/__debug/down?host=$host")
            checkSeerr(model(), quiet = true)
            assertEquals(listOf(mock, front.address), model().seerr.client.value.let { listOf(it?.origin, it?.baseUrl) })
            assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
            screen.waitUntil(5_000) { model().account.value?.seerr == seerr.copy(alternateUrl = front.address) }
        } }
    }

    /**
     * Ein Profil aus einer aelteren Version kennt die Nummer seines Benutzers bei Seerr nicht: die erste Pruefung traegt sie nach. Es ist dasselbe Konto, auch wenn
     * die Adresse dabei umleitet, und die zweite Adresse bleibt.
     */
    @Test fun nummerBeiSeerrWirdNachgetragen() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        front().use { front ->
            redirect(mock, front.address)
            val old = seerrWith(alt, user = null)
            val before = model().seerr.owner!!
            assertNull(before.user)
            screen.waitUntil(20_000) { model().account.value?.seerr == old.copy(url = front.address, seerrUserId = 1) }
            assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
            assertEquals("dasselbe Konto", before.copy(address = front.address, user = 1), model().seerr.owner)
        }
    }

    /** Nachgetragen wird sie dem Eintrag, wie er dann ist: eine zweite Adresse, die waehrend der Pruefung entfernt wurde, bleibt entfernt. */
    @Test fun nachtragenHoltNichtsZurueck() {
        signIn()
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        var hold = false
        front { r -> if (hold && r.path == "/api/v1/auth/me") { asked.countDown(); answer.await(4, TimeUnit.SECONDS) } }.use { front ->
            onMain { model().seerr.connect(front.address, "demo", "demo") }
            hold = true
            val old = seerrWith(alt, user = null)
            idling { asked.count == 0L }
            onMain { model().seerr.setAlternate("") }
            answer.countDown()
            screen.waitUntil(20_000) { model().account.value?.seerr?.seerrUserId == 1 }
            assertEquals(old.copy(alternateUrl = null, seerrUserId = 1), model().account.value?.seerr)
        }
    }

    /**
     * Traegt eine zweite Adresse von Seerr ein, ohne sie zu pruefen: als haette sie erst spaeter angefangen umzuleiten. `user` null: als waere das Profil noch aus
     * einer aelteren Version.
     */
    private fun seerrWith(alternate: String, user: Int? = 1): SeerrAccount {
        val account = model().account.value!!
        val seerr = account.seerr!!.copy(alternateUrl = alternate, seerrUserId = user)
        onMain { model().accounts.setSeerr(account.id, seerr) }
        screen.runOnUiThread { model().seerr.activate(account.copy(seerr = seerr)) }
        return seerr
    }

    /**
     * Fuehrt die Adresse von Seerr zu einem anderen Rechner, geht die Sitzung nicht mit, denn Seerr nennt ohne sie keine Kennung (bis 1.2.134 bekam sie jedes
     * Seerr am Ende der Umleitung). Die Einstellungen nennen das Ziel, und dort neu angemeldet steht es an der Stelle der alten Adresse.
     */
    @Test fun seerrZiehtAufEinenAnderenRechner() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        val sessions = CopyOnWriteArrayList<String>()
        front { r -> r.getHeader("Cookie")?.let { sessions += r.path.orEmpty() } }.use { away ->
            redirect(mock, away.elsewhere)
            checkSeerr(model(), quiet = true)
            assertEquals(SeerrHub.Connection(SeerrHub.Status.UNAUTHORIZED, movedTo = away.elsewhere), model().seerr.connection.value)
            assertEquals(mock, model().account.value?.seerr?.url)
            open(Page.SeerrSettings)
            waitText("führt jetzt zu ${away.elsewhere}")
            shot("seerr-umgezogen")
            assertEquals(emptyList<String>(), sessions)
            onMain { model().seerr.connect(mock, "demo", "demo") }
            assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
            assertEquals(away.elsewhere, model().account.value?.seerr?.url)
        }
    }

    /** Dasselbe unterwegs, ueber die zweite Adresse. Und ohne Ausfall gibt die App keine Verbindung auf, die steht, um sich anderswo neu anzumelden. */
    @Test fun zweiteAdresseVonSeerrFuehrtZuEinemAnderenRechner() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        val sessions = CopyOnWriteArrayList<String>()
        front { r -> r.getHeader("Cookie")?.let { sessions += r.path.orEmpty() } }.use { away -> gateway(away.elsewhere).use { second ->
            seerrWith(second.address)
            debug("/__debug/down?host=$host")
            checkSeerr(model(), quiet = true)
            assertEquals(SeerrHub.Connection(SeerrHub.Status.UNAUTHORIZED, movedTo = away.elsewhere), model().seerr.connection.value)
            assertEquals(emptyList<String>(), sessions)
            onMain { model().seerr.connect(mock, "demo", "demo") }
            assertEquals(mock to away.elsewhere, model().account.value?.seerr?.let { it.url to it.alternateUrl })

            debug("/__debug/down?clear=1")
            redirect(mock, alt)
            checkSeerr(model(), quiet = true)
            assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
            assertEquals(away.elsewhere, model().seerr.client.value?.baseUrl)
        } }
    }

    /** Beim Eintragen der zweiten Adresse ebenso: die App nennt das Ziel und schickt die Sitzung nicht hin. Wer es selbst eintraegt, meint es. */
    @Test fun umgeleiteteZweiteAdresseVonSeerrEintragen() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        val sessions = CopyOnWriteArrayList<String>()
        front { r -> r.getHeader("Cookie")?.let { sessions += r.path.orEmpty() } }.use { away -> gateway(away.elsewhere).use { second ->
            val refused = runCatching { onMain { model().seerr.setAlternate(second.address) } }.exceptionOrNull()
            assertTrue("$refused", refused is SeerrError && away.elsewhere in refused.message.orEmpty())
            assertEquals(emptyList<String>() to null, sessions.toList() to model().account.value?.seerr?.alternateUrl)
            onMain { model().seerr.setAlternate(away.elsewhere) }
            assertEquals(away.elsewhere, model().account.value?.seerr?.alternateUrl)
        } }
    }

    /** Fuehren beide Adressen von Seerr woandershin, bleibt die App bei der benutzten; antwortet die wieder, findet sie es im naechsten Takt selbst. */
    @Test fun beideAdressenVonSeerrFuehrenWoandershin() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        front().use { away -> gateway(away.elsewhere).use { second ->
            seerrWith(second.address)
            redirect(mock, away.elsewhere)
            repeat(3) {
                checkSeerr(model(), quiet = true)
                assertEquals(SeerrHub.Connection(SeerrHub.Status.UNAUTHORIZED, movedTo = away.elsewhere) to mock, model().seerr.run { connection.value to client.value?.baseUrl })
            }
            debug("/__debug/redirect?clear=1")
            nextCheck()
            assertEquals(mock, model().seerr.client.value?.baseUrl)
        } }
    }

    /** Scheiterte eine Seite daran, dass die Adresse von Seerr zu einem anderen Rechner fuehrte, laedt sie, sobald das vorbei ist. */
    @Test fun fuehrtSeerrNichtMehrWoandershinLaedtDieSeite() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        front().use { away ->
            redirect(mock, away.elsewhere)
            open(Page.SeerrTitle("movie", 603))
            screen.waitUntil(20_000) { model().seerr.connection.value.movedTo != null }
            screen.waitForIdle()
            fun shown() = screen.onAllNodes(hasText("Mock Matrix Resurrection")).fetchSemanticsNodes().size
            assertEquals(0, shown())
            debug("/__debug/redirect?clear=1")
            nextCheck()
            screen.waitUntil(20_000) { shown() > 0 }
        }
    }

    /** Zieht Seerr um, waehrend die App offen ist, bringt die erste Seite, die daran scheitert, die Verbindung dorthin und laedt. */
    @Test fun eineSeiteFindetDenUmzugVonSeerr() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        front().use { next ->
            redirect(mock, next.address)
            open(Page.SeerrTitle("movie", 603))
            screen.waitUntil(20_000) { model().seerr.client.value?.baseUrl == next.address }
            assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
            waitText("Mock Matrix Resurrection")
        }
    }

    /**
     * Antwortete Seerr nicht, findet die App es von selbst wieder: mit dem naechsten Netz (bis 1.2.128 nur mit zweiter Adresse) und sonst nach zehn Sekunden
     * (bis 1.2.128 erst nach einer Rueckkehr in die App, bis 1.2.138 nach einer Minute).
     */
    @Test fun seerrMeldetSichVonSelbstWieder() {
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        fun outage() {
            debug("/__debug/mode?set=down")
            checkSeerr(model(), quiet = true)
            assertEquals(SeerrHub.Status.UNREACHABLE, model().seerr.connection.value.status)
            debug("/__debug/mode?set=ok")
        }
        outage()
        val cm = screen.activity.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork!!
        shadowOf(cm).setActiveNetworkInfo(null)
        screen.runOnUiThread { shadowOf(cm).networkCallbacks.forEach { it.onLost(network) } }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        outage()
        nextCheck()
    }

    /** Zehn Sekunden nach dem Ende der letzten Pruefung fragt die App wieder nach Seerr, und es antwortet. */
    private fun nextCheck() {
        settled()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ServerAddresses.RETRY_MS))
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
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
