package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.ui.library.LibraryStore
import kotlinx.coroutines.runBlocking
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

/** Mediathek (K6) gegen den Testserver: Laden, Sortieren, Filter, Nachladen ohne Doppelte; Bildaufnahmen mediathek-*.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class LibraryTest {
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
    private fun shown(tag: String) = screen.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun shownDescription(text: String) = screen.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    @Test fun rasterUndMenues() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        Thread.sleep(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-filme.png")
        screen.onNode(hasContentDescription("Sortieren")).performClick()
        waitText("Hinzugefügt")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-sortieren.png")
    }

    /**
     * Buchstabenfilter "A–Z", "Filter zurücksetzen" und "Filter und Sortierung merken" (Apple Build 115.3 und 115.4; Plan-Apple-B115 N1): Untermenue mit
     * den Buchstaben, die es gibt ("#" zuletzt), ein Buchstabe filtert (Zahl in der Kopfzeile), nach dem Schliessen des Menues die Frage in der Kapsel,
     * der Haken merkt die Auswahl, Zuruecksetzen behaelt die Sortierung, der Schalter unter Einstellungen › Mediatheken zeigt die Antwort. Bilder
     * mediathek-az-*.png.
     */
    @Test fun buchstabenFrageUndMerken() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        val profile = model().account.value!!.id
        assertEquals("Standard: keine Antwort", null, model().prefs.value.libraryFilters(profile).remember)
        // Erwartung aus den Sortiernamen des Testservers (dieselbe Regel wie die App)
        val c = model().client.value!!
        val movies = runBlocking { Libraries.own(c.getViews(), Libraries.Tab.MOVIES).first() }
        val base = Libraries.Query(movies.id, Libraries.includeTypes(movies.collectionType))
        val catalog = runBlocking { dev.jellycloud.player.core.LetterCatalog(c.getSortNames(base.catalogParams())) }
        assertTrue("Testserver mit mehreren Buchstaben", catalog.letters.size > 2)
        val letter = catalog.letters.first()

        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onNode(hasContentDescription("Filter")).performClick()
        waitText("A–Z")
        screen.onNode(hasText("A–Z") and hasClickAction()).performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasText(catalog.letters.last()) and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-az-buchstaben.png")
        // Nur vorhandene Buchstaben, in der Reihenfolge des Menues ("#" zuletzt); nur im Menue gesucht (Plakate ohne Bild zeigen ihren Anfangsbuchstaben)
        val inMenu = { text: String -> hasText(text) and hasAnyAncestor(isPopup()) }
        val entries = screen.onAllNodes(hasAnyAncestor(isPopup()) and hasClickAction()).fetchSemanticsNodes()
            .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
        assertEquals(listOf("Zurück", "Alle") + catalog.letters, entries)
        screen.onNode(inMenu(letter)).performClick()
        waitText(Libraries.countLabel(catalog.ids(letter).size))
        // Nach dem Schliessen des Menues: die Frage (einmal je Profil, bis es antwortet)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("filterQuestion")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(600)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-az-frage.png")
        // "Filter zurücksetzen" (Apple 116.1) wartet hinter der Frage: nie zwei Kapseln zugleich
        assertTrue("Zuruecksetzen wartet hinter der Frage", !shown("filterResetCapsule"))
        screen.onNode(hasContentDescription("Merken")).performClick()
        screen.waitUntil(5_000) { model().prefs.value.libraryFilters(profile).selection(movies.id)?.letter == letter }
        assertEquals(true, model().prefs.value.libraryFilters(profile).remember)
        screen.waitUntil(5_000) { !shown("filterQuestion") }
        // Danach steht "Filter zurücksetzen" in der Kapsel ueber der Reiterleiste
        screen.waitUntil(5_000) { shown("filterResetCapsule") }
        Thread.sleep(600)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-filter-zuruecksetzen.png")
        // Im Menue "Filter" steht es auf dem Handy nicht mehr (der Fernseher behaelt es); "Alle" ist schon gewaehlt und schliesst das Menue nur
        screen.onNode(hasContentDescription("Filter")).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(hasText("A–Z") and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("kein Eintrag im Menue", screen.onAllNodes(hasText("Filter zurücksetzen") and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isEmpty())
        screen.onNode(hasText("Alle") and hasAnyAncestor(isPopup())).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(isPopup()).fetchSemanticsNodes().isEmpty() }
        // Eine Seite darueber nimmt die Kapsel mit, zurueck steht sie wieder da
        screen.onAllNodes(hasAnyAncestor(hasTestTag("libraryGrid")) and hasClickAction())[0].performClick()
        screen.waitUntil(10_000) { shownDescription("Als gesehen markieren") || shownDescription("Als ungesehen markieren") }
        screen.waitUntil(5_000) { !shown("filterResetCapsule") }
        assertEquals(null, model().libraryFilters.resetOffer.value)
        screen.activity.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.waitUntil(5_000) { shown("filterResetCapsule") }
        // Ein Tipp: der Buchstabe geht (alle Titel), die Kapsel auch, die Grundeinstellung ist kein eigener Eintrag mehr
        screen.onNode(hasTestTag("filterResetCapsule")).performClick()
        screen.waitUntil(5_000) { model().prefs.value.libraryFilters(profile).selection(movies.id) == null }
        waitText(Libraries.countLabel(catalog.count))
        screen.waitUntil(5_000) { !shown("filterResetCapsule") }
        assertEquals(null, model().libraryFilters.resetOffer.value)
        assertTrue("keine zweite Frage nach der Antwort", !shown("filterQuestion"))
        // Der Schalter unter Einstellungen › Mediatheken zeigt dieselbe Antwort
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Mediatheken")
        screen.onNode(hasText("Mediatheken")).performClick()
        waitText("Filter und Sortierung merken")
        screen.onNode(hasText("Filter und Sortierung merken")).assertIsOn()
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-az-einstellungen.png")
        // Aus verwirft und fragt nicht wieder
        screen.onNode(hasText("Filter und Sortierung merken")).performClick()
        screen.waitUntil(5_000) { model().prefs.value.libraryFilters(profile).remember == false }
    }

    /**
     * Platz fuer die stehende Kapsel (Apple 145.19, Plan-Apple-B147 U5): steht "Filter und Sortierung merken?" ueber der Reiterleiste, endet die
     * letzte Zeile des Rasters ueber ihr, auch wenn nur die Sortierung geaendert ist (bis 1.2.101 hielt nur die gefilterte Mediathek Platz frei, die
     * Frage verdeckte die letzte Zeile). Geht die Kapsel, bleibt der Platz, solange die Seite steht: das Ende des Rasters springt nicht.
     * Bild mediathek-kapsel-platz.png.
     */
    @Test fun platzFuerDieStehendeKapsel() {
        debug("/__debug/movies?count=30")
        // Die Einstellungen bleiben zwischen den Pruefungen liegen: das Profil hat hier noch nicht geantwortet, und danach wieder nicht
        var profile: String? = null
        fun unanswered() = onMain { model().settings.update { it.copy(libraryFiltersByProfile = it.libraryFiltersByProfile - profile.orEmpty()) } }
        try {
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            profile = model().account.value!!.id
            unanswered()
            screen.waitUntil(5_000) { model().prefs.value.libraryFilters(profile).remember == null }
            screen.onNode(hasContentDescription("Filme")).performClick()
            waitText(" Titel")
            val grid = hasTestTag("libraryGrid")
            fun cards() = screen.onAllNodes(hasAnyAncestor(grid) and hasClickAction()).fetchSemanticsNodes().size
            fun settle() { screen.mainClock.advanceTimeBy(900); screen.waitForIdle() }
            fun toEnd() {
                screen.onNode(grid).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
                settle()
            }
            /**
             * Unterkante der letzten Zeile: die unterste Schrift im Raster (das Jahr unter dem Plakat). Nur platzierte Karten: das Raster baut die
             * naechste Zeile vorab auf, ohne sie zu zeigen.
             */
            fun end() = screen.onAllNodes(hasAnyAncestor(grid) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                .fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.maxOf { it.positionInRoot.y + it.size.height }
            screen.waitUntil(10_000) { cards() > 5 }
            toEnd()
            val free = end()

            // Nur die Sortierung: nach dem Schliessen des Menues steht die Frage da, gefiltert ist nichts
            screen.onNode(hasContentDescription("Sortieren")).performClick()
            waitText("Hinzugefügt")
            screen.onNode(hasText("Hinzugefügt") and hasClickAction()).performClick()
            screen.waitUntil(5_000) { shown("filterQuestion") }
            assertTrue("nicht gefiltert", !shown("filterResetCapsule") && model().libraryFilters.resetOffer.value == null)
            screen.waitUntil(10_000) { cards() > 5 }
            settle()
            toEnd()
            val capsule = screen.onNode(hasTestTag("filterQuestion")).fetchSemanticsNode().positionInRoot.y
            assertTrue("ohne Platz laege die letzte Zeile hinter der Kapsel (Ende $free, Kapsel ab $capsule)", free > capsule)
            val held = end()
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/mediathek-kapsel-platz.png")
            assertTrue("die letzte Zeile endet ueber der Kapsel (Ende $held, ohne Kapsel $free, Kapsel ab $capsule)", held <= capsule + 0.5f)

            // Die Frage ist beantwortet, die Kapsel geht: der Platz bleibt, das Raster springt nicht
            screen.onNode(hasContentDescription("Nicht merken")).performClick()
            screen.waitUntil(5_000) { !shown("filterQuestion") }
            settle()
            assertEquals("das Ende des Rasters bleibt, wo es stand", held, end(), 1f)
        } finally {
            debug("/__debug/movies?count=0")
            if (profile != null) unanswered()
        }
    }

    @Test fun ladenSortierenFiltern() = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "lib-test")
        val auth = c0.authenticateByName("demo", "demo")
        val c = c0.withSession(auth.accessToken, auth.user.id)
        val movies = Libraries.own(c.getViews(), Libraries.Tab.MOVIES).first()
        val store = LibraryStore(Libraries.Query(movies.id, Libraries.includeTypes(movies.collectionType)))
        store.reload(c)
        assertTrue(store.items.isNotEmpty())
        assertTrue(store.total >= store.items.size)
        val names = store.items.map { it.name.orEmpty() }
        assertEquals("nach Name", names.sortedBy { it.lowercase() }, names.sortedBy { it.lowercase() })
        store.change(store.query.copy(sortBy = "SortName", descending = true))
        store.reload(c)
        assertEquals(names.first(), store.items.last().name)
        store.loadMore(c)
        assertEquals(store.items.size, store.items.distinctBy { it.id }.size)
        store.change(store.query.copy(filter = Libraries.Filter.FAVORITES))
        store.reload(c)
        assertTrue(store.items.all { it.userData?.isFavorite == true })
    }

    private fun debug(path: String) =
        okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url(mock.trimEnd('/') + path).post("".toRequestBody()).build()).execute().close()

    /**
     * Apple 116.10 (`reload(keepLoaded:)`): Aktualisieren liest so viele Titel neu, wie schon da sind, statt auf die erste Seite zurueckzufallen
     * (bis 1.2.69 sprang das Raster so nach oben); danach geht das Nachladen ohne Doppelte weiter. Mit Buchstabe ebenso, ueber die Kennungen in Bloecken.
     */
    @Test fun aktualisierenBehaeltDieGeladenenTitel() = runBlocking {
        debug("/__debug/movies?count=150")
        try {
            val probe = JellyfinClient.probe(mock)
            val c0 = JellyfinClient(probe.url, deviceId = "lib-test")
            val auth = c0.authenticateByName("demo", "demo")
            val c = c0.withSession(auth.accessToken, auth.user.id)
            val movies = Libraries.own(c.getViews(), Libraries.Tab.MOVIES).first()
            val store = LibraryStore(Libraries.Query(movies.id, Libraries.includeTypes(movies.collectionType)))
            store.reload(c)
            store.loadMore(c)
            assertEquals("zwei Seiten", 2 * LibraryStore.PAGE, store.items.size)
            val before = store.items.map { it.id }
            store.reload(c, keep = store.loaded)
            assertEquals("so viele wie vorher, dieselben", before, store.items.map { it.id })
            store.reload(c)
            assertEquals("ohne keep: nur die erste Seite", LibraryStore.PAGE, store.items.size)
            store.reload(c, keep = 2 * LibraryStore.PAGE)
            store.loadMore(c)
            assertEquals("weiter ohne Doppelte", store.items.size, store.items.distinctBy { it.id }.size)
            assertTrue(store.items.size > 2 * LibraryStore.PAGE)

            store.change(store.query.copy(letter = "T"))
            store.load(c, refresh = 1)
            store.loadMore(c)
            val letter = store.items.map { it.id }
            assertTrue("mit Buchstabe mehr als eine Seite: ${letter.size}", letter.size > LibraryStore.PAGE)
            store.load(c, refresh = 2) // aktualisiert: auch der Katalog der Buchstaben kommt neu
            assertEquals("mit Buchstabe dieselben, in der Reihenfolge des Katalogs", letter, store.items.map { it.id })
            assertTrue(store.items.all { it.name.orEmpty().startsWith("T") })
        } finally {
            debug("/__debug/movies?count=0")
        }
    }
}
