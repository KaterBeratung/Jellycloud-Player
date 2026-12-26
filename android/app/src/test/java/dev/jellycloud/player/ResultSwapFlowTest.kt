package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.ui.detail.DetailStore
import dev.jellycloud.player.ui.library.LibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ruhiges Neuladen (Apple Build 115.5, Plan-Apple-B115 N2) gegen den Testserver: eine andere Sortierung der Mediathek blendet das Raster aus, bis
 * das neue Ergebnis da ist (die alten Karten sind nicht mehr erreichbar, ein Kreisel steht da); eine andere Staffel blendet die Folgen aus, nur die
 * Antwort zur gewaehlten Staffel zaehlt; kamen die Folgen nicht, steht "Folgen nicht geladen" mit "Erneut versuchen" da (R115-15), eine leere
 * Staffel sagt es. Bilder swap-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi") // hoch genug, dass Staffeln und erste Folgen ohne Rollen dastehen
class ResultSwapFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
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
    private fun shows(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun loading() = screen.onAllNodes(hasContentDescription("Wird geladen")).fetchSemanticsNodes().isNotEmpty()

    private fun client(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "swap-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }

    private suspend fun series(c: JellyfinClient, name: String): BaseItem =
        c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Series")).items.first { it.name == name }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun capture(name: String) {
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name")
    }

    /** Die Mediathek haelt das gezeigte Ergebnis, bis das neue da ist; dieselbe Abfrage noch einmal aendert nichts. */
    @Test fun mediathekHaeltDasAlteBisZumNeuen() = runBlocking {
        val c = client()
        val movies = Libraries.own(c.getViews(), Libraries.Tab.MOVIES).first()
        val store = LibraryStore(Libraries.Query(movies.id, Libraries.includeTypes(movies.collectionType)))
        assertFalse("vor dem ersten Ergebnis nichts auszublenden", store.swapping)
        store.reload(c)
        val shown = store.items.map { it.id }
        assertEquals(store.query, store.shownQuery)
        store.change(store.query)
        assertFalse("dieselbe Abfrage: kein Wechsel", store.swapping)
        store.change(store.query.copy(sortBy = "DateCreated", descending = true))
        assertTrue(store.swapping)
        assertEquals("das gezeigte Ergebnis bleibt bis zum neuen", shown, store.items.map { it.id })
        assertFalse("waehrend des Wechsels wird nichts nachgeladen", store.canLoadMore)
        store.reload(c)
        assertFalse(store.swapping)
        assertEquals(store.query, store.shownQuery)
    }

    /** Nur die Antwort zur gewaehlten Staffel zaehlt; ein Fehler sagt den Grund (Erneut versuchen); scheitert nur das stille Neuladen, bleiben die Folgen. */
    @Test fun staffelnDerReiheNach() = runBlocking {
        val c = client()
        val store = DetailStore(series(c, "The Winter Archive").id)
        store.load(c)
        val (s1, s2) = store.seasons
        assertEquals(s1.id, store.episodesFor)
        assertFalse(store.seasonSwapping)
        val first = store.episodes.map { it.id }
        // Festgehalten: S2 gewaehlt, die Folgen von S1 stehen (ausgeblendet) weiter da; zurueck zu S1 blendet sie wieder ein
        debug("delay?episodes=hold")
        val toS2 = async(Dispatchers.IO) { store.selectSeason(c, s2.id) }
        while (store.selectedSeason != s2.id) delay(10)
        assertTrue(store.seasonSwapping)
        assertEquals(first, store.episodes.map { it.id })
        val back = async(Dispatchers.IO) { store.selectSeason(c, s1.id) }
        while (store.selectedSeason != s1.id) delay(10)
        assertFalse(store.seasonSwapping)
        debug("delay?episodes=0")
        toS2.await()
        back.await()
        assertEquals("die spaete Antwort zu S2 zaehlt nicht", s1.id, store.episodesFor)
        assertEquals(first, store.episodes.map { it.id })
        // Fehler: der Grund statt "keine Folgen", Erneut versuchen laedt sie
        debug("fault?episodes=500&count=1")
        store.selectSeason(c, s2.id)
        assertEquals(s2.id, store.episodesFor)
        assertNotNull(store.episodesError)
        assertTrue(store.episodes.isEmpty())
        assertTrue(store.loadEpisodes(c))
        assertNull(store.episodesError)
        assertTrue(store.episodes.all { it.seasonId == s2.id })
        // Stilles Neuladen derselben Staffel scheitert: die Folgen bleiben, kein Fehler
        val second = store.episodes.map { it.id }
        debug("fault?episodes=500&count=1")
        assertFalse(store.loadEpisodes(c))
        assertEquals(second, store.episodes.map { it.id })
        assertNull(store.episodesError)
        // Eine Staffel ohne Folgen ist kein Fehler
        debug("fault?episodes=none&count=1")
        store.selectSeason(c, s1.id)
        assertEquals(s1.id, store.episodesFor)
        assertTrue(store.episodes.isEmpty())
        assertNull(store.episodesError)
    }

    /** Auf dem Bildschirm: Raster bzw. Folgen ausgeblendet (nicht erreichbar) mit Kreisel, dann das Neue; Fehler mit Grund und Knopf, leere Staffel. */
    @Test fun aufDemBildschirm() {
        val c = client()
        val c1 = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending", "limit" to "1")).items.first() }
        signIn()
        screen.onNode(hasContentDescription("Filme")).performClick()
        screen.waitForText(" Titel")
        screen.waitUntil(10_000) { shows(c1.name!!) }
        // Andere Sortierung, die Antwort festgehalten: die alten Karten sind weg aus der Bedienung, ein Kreisel steht da
        debug("delay?lists=hold")
        screen.onNode(hasContentDescription("Sortieren")).performClick()
        screen.waitForText("Hinzugefügt")
        screen.onNode(hasText("Hinzugefügt") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { !shows(c1.name!!) && loading() }
        capture("swap-mediathek-wechsel.png")
        debug("delay?lists=0")
        screen.waitUntil(10_000) { !loading() && screen.onAllNodes(hasClickAction() and hasText("", substring = true)).fetchSemanticsNodes().size > 5 }
        capture("swap-mediathek-neu.png")

        // Serie: Staffel 2 festgehalten -> Folgen ausgeblendet, Kreisel; freigegeben -> die Folgen von Staffel 2
        screen.onNode(hasContentDescription("Serien")).performClick()
        screen.waitForText("The Winter Archive")
        screen.onNode(hasText("The Winter Archive") and hasClickAction()).performClick()
        screen.waitForText("Staffel 2")
        screen.waitForText("Episode 1:")
        debug("delay?episodes=hold")
        screen.onNode(hasText("Staffel 2") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { !shows("Episode 1:") && loading() }
        capture("swap-staffel-wechsel.png")
        debug("delay?episodes=0")
        screen.waitForText("Episode 1:")
        screen.waitUntil(5_000) { !loading() }
        capture("swap-staffel-neu.png")
        // Folgen kamen nicht: Grund und "Erneut versuchen", das sie laedt
        debug("fault?episodes=500&count=1")
        screen.onNode(hasText("Staffel 1") and hasClickAction()).performClick()
        screen.waitForText("Folgen nicht geladen")
        assertTrue(shows("Erneut versuchen"))
        assertFalse(shows("Episode 1:"))
        capture("swap-staffel-fehler.png")
        screen.onNode(hasText("Erneut versuchen") and hasClickAction()).performClick()
        screen.waitForText("Episode 1:")
        assertFalse(shows("Folgen nicht geladen"))
        // Staffel ohne Folgen: ein Satz statt eines Kreisels
        debug("fault?episodes=none&count=1")
        screen.onNode(hasText("Staffel 2") and hasClickAction()).performClick()
        screen.waitForText("Keine Folgen in dieser Staffel.")
        screen.waitUntil(5_000) { !loading() }
        capture("swap-staffel-leer.png")
    }

    /**
     * Haengt eine Seite der vorigen Auswahl noch, blaettert die neue trotzdem weiter. Bis 1.2.128 wartete das Raster auf die alte Antwort und blieb bei
     * seiner ersten Seite stehen (Kreisel am Ende).
     */
    @Test fun haengendeSeiteHaeltDasNeueRasterNichtAuf() {
        debug("movies?count=150")
        try {
            val c = client()
            val order = runBlocking {
                c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending", "limit" to "1000"))
            }.items.map { it.name!! }
            signIn()
            screen.onNode(hasContentDescription("Filme")).performClick()
            screen.waitForText(" Titel")
            screen.waitUntil(10_000) { shows(order.first()) }
            fun toEnd() {
                screen.onNode(hasTestTag("libraryGrid")).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
                screen.mainClock.advanceTimeBy(300)
                screen.waitForIdle()
            }
            // Die zweite Seite bekommt erst nach 60 s eine Antwort, alles danach gleich
            debug("delay?lists=60")
            toEnd()
            Thread.sleep(1_000)
            screen.waitForIdle()
            debug("delay?lists=0")
            // "Name" noch einmal: absteigend
            screen.onNode(hasContentDescription("Sortieren")).performClick()
            screen.waitForText("Hinzugefügt")
            screen.onNode(hasText("Name ↑") and hasClickAction()).performClick()
            screen.waitUntil(10_000) { shows(order.last()) && !shows(order.first()) }
            screen.waitUntil(15_000) { toEnd(); shows(order.first()) }
        } finally {
            debug("movies?count=0")
        }
    }
}
