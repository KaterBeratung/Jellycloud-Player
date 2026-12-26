package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.Http
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.search.SearchStore
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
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

/** Suche (K9) gegen den Testserver: Hinweis bei leerem Feld, Treffer als Raster, "Keine Ergebnisse" nur fuer den beantworteten Text, Feld leeren. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class SearchTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private suspend fun client(http: OkHttpClient = Http.shared): JellyfinClient {
        val base = JellyfinClient.probe(mock).url
        val auth = JellyfinClient(base, deviceId = "search-test").authenticateByName("demo", "demo")
        return JellyfinClient(base, deviceId = "search-test", http = http).withSession(auth.accessToken, auth.user.id)
    }

    @Test fun suchenTrefferUndHinweise() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        waitText("Filme, Serien und Folgen finden.")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche-leer.png")

        val field = screen.onNode(hasSetTextAction())
        field.performTextInput("glass")
        waitText("The Glass Garden")
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche.png")

        // Ein Text ohne Treffer: "Keine Ergebnisse" fuer genau diesen Text
        field.performTextClearance()
        field.performTextInput("zzqq")
        waitText("Keine Ergebnisse")
        waitText("„zzqq“")

        // Leeren ueber den Knopf: wieder der Hinweis
        screen.onNode(hasContentDescription("Suchtext löschen")).performClick()
        waitText("Filme, Serien und Folgen finden.")
        assertEquals(0, screen.onAllNodesWithText("Keine Ergebnisse", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun nurDieJuengsteSucheZaehlt() = kotlinx.coroutines.runBlocking {
        val c = client()
        val store = SearchStore()
        store.text = "glass"
        store.search(c, "k1", quiet = false)
        assertEquals(listOf("The Glass Garden"), store.results.map { it.name })
        assertEquals("glass", store.answered)
        // Leerer Text: sofort leer, ohne Anfrage
        store.text = "  "
        store.search(c, "k2")
        assertEquals(emptyList<String>(), store.results.map { it.name })
        assertEquals(dev.jellycloud.player.core.SearchStatus.Status.Prompt, store.status)
    }

    /**
     * "Erneut versuchen" laeuft weiter, wenn man gleich einen anderen Text eingibt: was es danach noch bringt, zaehlt nicht mehr (bis 1.2.128 standen die
     * Treffer des alten Texts unter dem neuen, und ein spaeter Fehler leerte dessen Treffer und liess die Seite endlos laden).
     */
    @Test fun spaeteAntwortZaehltNicht() = kotlinx.coroutines.runBlocking {
        val asked = AtomicInteger()
        val gates = mapOf("spaet" to CountDownLatch(1), "gescheitert" to CountDownLatch(1), "geleert" to CountDownLatch(1))
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            // Die Suche nach "glass" haengt, bis der Test sie freigibt; dann antwortet der Server oder die Verbindung ist fort
            val how = chain.request().header("X-Test-Weg")
            if (how != null && chain.request().url.queryParameter("searchTerm") == "glass") {
                asked.incrementAndGet()
                gates.getValue(how).await(20, TimeUnit.SECONDS)
                if (how == "gescheitert") throw IOException("weg")
            }
            chain.proceed(chain.request())
        }.build()
        fun held(how: String) = http.newBuilder().apply { interceptors().add(0, okhttp3.Interceptor { it.proceed(it.request().newBuilder().header("X-Test-Weg", how).build()) }) }.build()
        for ((n, how) in gates.keys.withIndex()) {
            val store = SearchStore()
            store.text = "glass"
            val old = launch { store.search(client(held(how)), "alt", quiet = false) }
            while (asked.get() == n) delay(10)
            store.text = if (how == "geleert") "" else "starfall"
            store.search(client(http), "neu", quiet = false)
            val found = store.results.map { it.name }
            assertEquals(how, how != "geleert", "Starfall Station" in found)
            gates.getValue(how).countDown()
            old.join()
            assertEquals(how, found, store.results.map { it.name })
            assertEquals(how, listOf(store.text, store.text, "neu", null, false), listOf(store.answered, store.resultsTerm, store.doneKey, store.error, store.searching))
        }
    }

    /** "Gesehen" an einer Serie gilt fuer alle ihre Folgen: auch deren Karten unter den Treffern zeigen es (bis 1.2.128 erst nach dem Aktualisieren). */
    @Test fun gesehenAnDerSerieZeigenAuchIhreFolgen() = kotlinx.coroutines.runBlocking {
        debug("/__debug/reset?all=1")
        try {
            val c = client()
            val store = SearchStore()
            store.text = "harbor"
            store.search(c, "k1", quiet = false)
            val names = store.results.map { it.name }
            val show = store.results.single { it.name == "Harbor Lights" }
            val (inside, others) = store.results.partition { it.id == show.id || it.seriesId == show.id }
            assertEquals("die Serie und Folgen von ihr", true, inside.size > 2)
            c.setPlayed(show.id, true)
            store.refreshItem(c, show.id)
            assertEquals(inside.map { it.id }, store.results.filter { it.userData?.played == true }.map { it.id })
            assertEquals("die uebrigen Treffer bleiben", others, store.results - store.results.filter { it.userData?.played == true }.toSet())
            assertEquals(names, store.results.map { it.name })
        } finally {
            debug("/__debug/reset?all=1")
        }
    }

    /** Eine Kollektion unter den Treffern zaehlt ihre ungesehenen Titel: mit "Gesehen" an einem davon einer weniger. */
    @Test fun gesehenAnEinemTitelZaehltAuchSeineKollektion() = kotlinx.coroutines.runBlocking {
        debug("/__debug/reset?all=1")
        debug("/__debug/collections?on=1")
        try {
            val c = client()
            val store = SearchStore()
            store.text = "meridian"
            store.search(c, "k1", quiet = false)
            fun unseen() = store.results.single { it.name == "Meridian-Reihe" }.userData?.unplayedItemCount
            assertEquals(3, unseen())
            val film = store.results.single { it.name == "Iron Meridian" }
            c.setPlayed(film.id, true)
            store.refreshItem(c, film.id)
            assertEquals(2, unseen())
        } finally {
            debug("/__debug/reset?all=1")
        }
    }

    /**
     * Die offene Suche laedt still nach, der Server hat schon gelesen, die Antwort ist noch unterwegs: "Gesehen" an einem Treffer bleibt trotzdem stehen (bis
     * 1.2.128 nahm sie seiner Karte den Haken wieder).
     */
    @Test fun aeltereAntwortNimmtDenHakenNicht() = kotlinx.coroutines.runBlocking {
        debug("/__debug/reset?all=1")
        val searches = AtomicInteger()
        val gate = CountDownLatch(1)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val answer = chain.proceed(chain.request())
            if (chain.request().url.queryParameter("searchTerm") != null && searches.incrementAndGet() == 2) gate.await(20, TimeUnit.SECONDS)
            answer
        }.build()
        try {
            val c = client(http)
            val store = SearchStore()
            store.text = "glass"
            fun film() = store.results.single { it.name == "The Glass Garden" }
            store.search(c, "k", quiet = false, refresh = 1)
            assertEquals(false, film().userData?.played)
            val silent = launch { store.search(c, "k", quiet = false, refresh = 2) }
            while (searches.get() < 2) delay(10)
            c.setPlayed(film().id, true)
            store.refreshItem(c, film().id)
            assertEquals(true, film().userData?.played)
            gate.countDown()
            silent.join()
            assertEquals(true, film().userData?.played)
        } finally {
            gate.countDown()
            debug("/__debug/reset?all=1")
        }
    }

    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}$path").post("".toRequestBody()).build()).execute().close()
    private fun count(matcher: SemanticsMatcher) = screen.onAllNodes(matcher).fetchSemanticsNodes().size
    private fun card(title: String) = hasText(title) and hasClickAction() and !hasSetTextAction()
    private fun type(text: String) {
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput(text)
    }

    /**
     * Antwortet Seerr nicht wie erwartet, sagt die Suche es, und die Treffer zum selben Text bleiben stehen (bis 1.2.128 fehlten sie ohne ein Wort, bzw. es
     * hiess "Keine Ergebnisse … Prüfe die Schreibweise"): ein Fehler, nicht erreichbar, abgelaufen; "Erneut versuchen" sieht zuerst nach Seerr.
     */
    @Test fun wasSeerrNichtBeantwortet() {
        debug("/__debug/reset?seerr=1")
        try {
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
            screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
            screen.mainClock.advanceTimeBy(800)
            screen.waitForIdle()
            if (count(hasText("Nicht jetzt") and hasClickAction()) > 0) screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
            type("glass")
            val library = card("The Glass Garden")
            val seerr = card("The Glass Garden: Die Serie")
            screen.waitUntil(20_000) { count(library) == 1 && count(seerr) == 1 }

            // Dieselbe Suche noch einmal (nach einer Anfrage): die Treffer bleiben, darunter steht, was Seerr meldet
            debug("/__debug/search?error=1")
            screen.runOnUiThread { model().seerr.requested() }
            waitText("Seerr: Unable to retrieve search results.")
            assertEquals("Treffer von Seerr bleiben", 1, count(seerr))
            debug("/__debug/search?error=0")
            screen.runOnUiThread { model().seerr.requested() }
            screen.waitUntil(20_000) { count(hasText("Unable to", substring = true)) == 0 }

            // Ohne Netz zurueckgeholt: Seerr und die Mediathek antworten nicht, die Treffer beider bleiben
            debug("/__debug/mode?set=down")
            debug("/__debug/fault?lists=500")
            checkSeerr(model())
            waitText("Seerr ist nicht erreichbar")
            waitText("500")
            assertEquals("Treffer beider Quellen bleiben", listOf(1, 1), listOf(count(library), count(seerr)))
            screen.mainClock.advanceTimeBy(1000)
            screen.waitForIdle()
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche-seerr-fehlt.png")
            debug("/__debug/fault?lists=off")

            // Ein anderer Text, den nur Seerr kennt: kein "Prüfe die Schreibweise"; "Erneut versuchen" sieht zuerst nach Seerr
            type("Dialog")
            val again = hasText("Erneut versuchen") and hasClickAction()
            screen.waitUntil(20_000) { count(again) == 1 }
            waitText("Seerr ist nicht erreichbar")
            assertEquals(0, count(hasText("Schreibweise", substring = true)))
            assertEquals("die alten Treffer sind fort", 0, count(seerr))
            screen.mainClock.advanceTimeBy(1000)
            screen.waitForIdle()
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche-seerr-fehlt-ohne-treffer.png")
            debug("/__debug/mode?set=ok")
            screen.onNode(again).performClick()
            screen.waitUntil(20_000) { count(card("Dialog Anfrage Film")) == 1 }

            // Abgelaufen: die Suche meldet es, und die Seite fuehrt zur Anmeldung
            debug("/__debug/mode?set=expired")
            type("Wintersignale")
            waitText("Seerr-Anmeldung abgelaufen")
            assertEquals(SeerrHub.Status.UNAUTHORIZED, model().seerr.connection.value.status)
            assertEquals(1, count(hasText("Erneut anmelden") and hasClickAction()))
            // Mit Treffern der Mediathek steht der Hinweis samt Weg darunter (bis 1.2.128 nur ein Satz)
            type("glass")
            screen.waitUntil(20_000) { count(library) == 1 }
            waitText("Melde dich in den Einstellungen neu bei Seerr an.")
            assertEquals(1, count(hasText("Erneut anmelden") and hasClickAction()))
            screen.mainClock.advanceTimeBy(1000)
            screen.waitForIdle()
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche-seerr-abgelaufen.png")
        } finally {
            debug("/__debug/reset?seerr=1")
            debug("/__debug/fault?clear=1")
        }
    }

    /**
     * Die offene Suche folgt dem Aktualisieren der App (Neues beim Server, Rueckkehr) wie die Mediathek: still, ohne Laden dazwischen, und ein Fehler dabei
     * aendert nichts (bis 1.2.128 blieb sie, wie sie war).
     */
    @Test fun offeneSucheFolgtDemAktualisieren() {
        debug("/__debug/movies?count=0")
        try {
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
            type("Testfilm")
            waitText("Keine Ergebnisse")

            fun refresh() = screen.runOnUiThread { model().refreshAll() }
            fun pause() = repeat(6) { Thread.sleep(50); screen.mainClock.advanceTimeBy(100); screen.waitForIdle() }
            debug("/__debug/movies?count=2")
            debug("/__debug/delay?lists=hold")
            refresh()
            pause()
            assertEquals("bis zur Antwort bleibt der Hinweis", 1, count(hasText("Keine Ergebnisse")))
            assertEquals("kein Laden dazwischen", 0, count(hasContentDescription("Wird geladen")))
            debug("/__debug/delay?lists=0")
            screen.waitUntil(20_000) { count(card("Testfilm 00001")) == 1 }

            debug("/__debug/movies?count=3")
            debug("/__debug/fault?lists=500")
            refresh()
            pause()
            assertEquals("die Treffer bleiben", 2, count(hasText("Testfilm 0", substring = true) and hasClickAction()))
            assertEquals("ohne Hinweis", 0, count(hasText("500", substring = true)))
            debug("/__debug/fault?lists=off")
            refresh()
            screen.waitUntil(20_000) { count(card("Testfilm 00002")) == 1 }
        } finally {
            debug("/__debug/fault?clear=1")
            debug("/__debug/movies?count=0")
        }
    }
}
