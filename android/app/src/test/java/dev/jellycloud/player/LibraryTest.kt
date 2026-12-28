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
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.ShellModel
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
    /** Stand des Knopfs "Filter" fuer TalkBack. */
    private fun filterState() = screen.onNode(hasContentDescription("Filter")).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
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
        assertEquals("ohne Filter kein Stand", null, filterState())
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
        assertEquals("TalkBack nennt am Knopf, was gesetzt ist", letter, filterState())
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
        assertEquals(null, filterState())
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

    /** Zwei Filme liefen, waehrend ein anderer Reiter vorn war: danach stehen beide als gesehen da (bis 1.2.128 nur der zweite). */
    @Test fun allesGespielteKommtNeu() {
        debug("/__debug/reset?all=1")
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
        fun select(tab: MainTab) { screen.runOnUiThread { navigator.select(tab) }; screen.waitForIdle() }
        select(MainTab.MOVIES)
        waitText(" Titel")
        val store = navigator.stack(MainTab.MOVIES).first().store.entries.first { it.key.startsWith("lib-") }.value as LibraryStore
        val films = store.items.filter { it.userData?.played != true }.take(2).map { it.id }
        try {
            select(MainTab.HOME)
            for (id in films) {
                runBlocking { model().client.value!!.setPlayed(id, true) }
                screen.runOnUiThread { model().playbackConfirmed(AppModel.PlaybackDone(setOf(id), emptySet())) }
                screen.waitForIdle()
            }
            select(MainTab.MOVIES)
            screen.waitUntil(10_000) { screen.waitForIdle(); store.items.filter { it.userData?.played == true }.map { it.id }.containsAll(films) }
        } finally {
            debug("/__debug/reset?all=1")
        }
    }

    /** Die naechste Seite laedt zu Ende, auch wenn inzwischen ein anderer Reiter vorn ist (bis 1.2.128 brach sie ab und begann bei der Rueckkehr noch einmal). */
    @Test fun naechsteSeiteLaedtImHintergrundZuEnde() {
        debug("/__debug/reset?all=1")
        debug("/__debug/movies?count=150")
        try {
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            waitText("Weiterschauen") // erst die Startseite: sonst hielte der Testserver auch ihre Listen fest, und mehr als fuenf Anfragen gehen nicht hinaus
            val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
            fun select(tab: MainTab) { screen.runOnUiThread { navigator.select(tab) }; screen.waitForIdle() }
            select(MainTab.MOVIES)
            waitText(" Titel")
            val store = navigator.stack(MainTab.MOVIES).first().store.entries.first { it.key.startsWith("lib-") }.value as LibraryStore
            debug("/__debug/delay?lists=hold")
            screen.onNode(hasTestTag("libraryGrid")).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
            screen.waitUntil(10_000) { store.isLoading }
            select(MainTab.HOME)
            debug("/__debug/delay?lists=0")
            screen.waitUntil(10_000) { screen.waitForIdle(); store.items.size > LibraryStore.PAGE } // die Antwort kommt im Hauptfaden an
        } finally {
            debug("/__debug/delay?lists=0")
            debug("/__debug/movies?count=0")
        }
    }

    // ---------- Weiterblaettern und Neuladen (1.2.129) ----------

    private suspend fun client(): JellyfinClient {
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "lib-test")
        val auth = c0.authenticateByName("demo", "demo")
        return c0.withSession(auth.accessToken, auth.user.id)
    }
    private suspend fun movieQuery(c: JellyfinClient): Libraries.Query {
        val movies = Libraries.own(c.getViews(), Libraries.Tab.MOVIES).first()
        return Libraries.Query(movies.id, Libraries.includeTypes(movies.collectionType))
    }
    private fun ids(store: LibraryStore) = store.items.map { it.id }
    /** Was der Server zu dieser Abfrage hat, in seiner Reihenfolge. */
    private suspend fun all(c: JellyfinClient, q: Libraries.Query) = c.getItems(q.params(0, 5_000)).items.map { it.id }
    /** Blaettert bis ans Ende wie der Sammler der Seite; bricht ab, wenn es keines gibt. */
    private suspend fun toEnd(c: JellyfinClient, store: LibraryStore) {
        var pages = 0
        while (store.canLoadMore) {
            store.loadMore(c)
            assertTrue("das Raster endet nicht: ${store.items.size} von ${store.total} nach ${++pages} Seiten", pages < 20)
        }
    }
    private fun withMovies(count: Int, test: suspend (JellyfinClient) -> Unit) = runBlocking {
        debug("/__debug/reset?all=1")
        debug("/__debug/movies?count=$count")
        try { test(client()) } finally { debug("/__debug/fault?clear=1"); debug("/__debug/reset?all=1") }
    }

    /**
     * Ein Titel kommt waehrend des Blaetterns vorn dazu: der letzte der ersten Seite kommt noch einmal. Er steht nur einmal da, und das Raster endet. Bis
     * 1.2.128 fragte es ohne Ende nach dem einen, der laut Zahl noch fehlte (Ladezeichen am Ende).
     */
    @Test fun einTitelKommtWaehrendDesBlaetternsDazu() = withMovies(150) { c ->
        val store = LibraryStore(movieQuery(c).copy(descending = true))
        store.load(c, refresh = 1)
        debug("/__debug/movies?count=151")
        toEnd(c, store)
        assertEquals("keine Doppelten", ids(store).distinct(), ids(store))
        assertEquals("jeder Titel, den es beim ersten Laden gab", 1, all(c, store.query).size - store.items.size)
        // Das naechste Neuladen holt den neuen
        store.load(c, refresh = 2)
        assertEquals(all(c, store.query), ids(store))
    }

    /**
     * Scheitert das stille Neuladen (ein Film ist fort), holt das naechste Weiterblaettern die Liste von vorn samt der naechsten Seite: jeder Titel steht
     * genau einmal da, der entfernte nicht mehr. Bis 1.2.128 fehlte einer an der Nahtstelle. Scheitert auch das, steht der Grund am Ende.
     */
    @Test fun gescheitertesNeuladenWirdBeimBlaetternNachgeholt() = withMovies(150) { c ->
        val store = LibraryStore(movieQuery(c).copy(descending = true))
        store.load(c, refresh = 1)
        debug("/__debug/movies?count=149")
        debug("/__debug/fault?lists=500&count=1")
        assertTrue("still gescheitert", store.load(c, refresh = 2) != null && store.error == null)
        toEnd(c, store)
        assertEquals(all(c, store.query), ids(store))

        val again = LibraryStore(store.query)
        again.load(c, refresh = 1)
        debug("/__debug/movies?count=148")
        debug("/__debug/fault?lists=500&count=2")
        again.load(c, refresh = 2)
        val before = ids(again)
        again.loadMore(c)
        assertTrue("der Grund am Ende, das Raster bleibt", again.error != null && ids(again) == before && !again.canLoadMore && !again.isLoading)
        again.retry(c)
        assertEquals("die Liste von vorn samt der naechsten Seite", all(c, again.query).take(2 * LibraryStore.PAGE), ids(again))
        toEnd(c, again)
        assertEquals(all(c, again.query), ids(again))
    }

    /** Eine andere Auswahl und gleich zurueck: das Raster bleibt so lang, wie es war (bis 1.2.128 fiel es auf die erste Seite zurueck). */
    @Test fun zurueckZurSelbenAuswahlBleibtDasRasterSoLang() = withMovies(150) { c ->
        val store = LibraryStore(movieQuery(c))
        store.load(c, refresh = 1)
        store.loadMore(c)
        val before = ids(store)
        assertEquals(2 * LibraryStore.PAGE, before.size)
        val first = store.query
        store.change(first.copy(filter = Libraries.Filter.FAVORITES))
        store.change(first)
        store.load(c, refresh = 1)
        assertEquals(before, ids(store))
    }

    /**
     * Gesehen und Favorit von anderswo: gefiltert laedt die Liste still neu, der Titel faellt heraus bzw. kommt dazu; ohne Filter aendert sich nur die
     * Karte. Bis 1.2.128 blieb er stehen, und das Weiterblaettern uebersprang den naechsten.
     */
    @Test fun gefilterteListeFolgtGesehenUndFavorit() = withMovies(150) { c ->
        val store = LibraryStore(movieQuery(c).copy(filter = Libraries.Filter.UNPLAYED))
        store.load(c, refresh = 1)
        val watched = store.items[3].id
        c.setPlayed(watched, true)
        store.refreshItem(c, watched)
        assertTrue("gesehen: nicht mehr unter Ungesehen", watched !in ids(store))
        assertEquals("so lang wie zuvor", LibraryStore.PAGE, store.items.size)
        toEnd(c, store)
        assertEquals(all(c, store.query), ids(store))

        val favorites = LibraryStore(movieQuery(c).copy(filter = Libraries.Filter.FAVORITES))
        favorites.load(c, refresh = 1)
        assertTrue(watched !in ids(favorites))
        c.setFavorite(watched, true)
        favorites.refreshItem(c, watched)
        assertTrue("neuer Favorit", watched in ids(favorites))

        val everything = LibraryStore(movieQuery(c))
        everything.load(c, refresh = 1)
        val card = everything.items[5].id
        c.setPlayed(card, true)
        // Beim Server ist die Liste inzwischen eine andere: hier wird nur der Eintrag gelesen
        val before = ids(everything)
        debug("/__debug/movies?count=0")
        everything.refreshItem(c, card)
        assertEquals("ohne Filter nur die Karte", before to true, ids(everything) to (everything.items[5].userData?.played == true))
    }

    /** Die Karte einer Kollektion zaehlt ihre ungesehenen Titel: sie folgt auch, wenn einer davon gesehen wird (bis 1.2.128 erst nach dem Aktualisieren). */
    @Test fun kollektionenZaehlenIhreUngesehenenTitel() = withMovies(0) { c ->
        debug("/__debug/collections?on=1")
        val store = LibraryStore(Libraries.Query(c.getViews().first { it.collectionType == "boxsets" }.id, Libraries.includeTypes("boxsets")))
        store.load(c, refresh = 1)
        val before = ids(store)
        fun nights() = store.items.first { it.name == "Nachtfahrten" }
        assertEquals(2, nights().userData?.unplayedItemCount)
        for (film in c.getCollectionItems(nights().id)) {
            c.setPlayed(film.id, true)
            store.refreshItem(c, film.id)
        }
        assertEquals("beide gesehen", 0 to true, nights().userData?.unplayedItemCount to nights().userData?.played)
        assertEquals("dieselben Karten", before, ids(store))
    }

    /**
     * Lehnt der Server mit 401 ab, sagt es die Liste wie jeden anderen Fehler, sobald feststeht, dass die Anmeldung noch gilt. Ist sie abgelaufen, nennt sie
     * keinen: gleich steht die Anmeldung da.
     */
    @Test fun abgelehnteAnmeldungStehtDa() = withMovies(150) { c ->
        val shown = LibraryStore(movieQuery(c))
        shown.load(c, refresh = 1)
        debug("/__debug/expire")
        val fresh = LibraryStore(shown.query)
        val reason = fresh.load(c, refresh = 1)
        assertTrue("nichts da: der Grund auf der Seite", reason != null && fresh.error == reason && !fresh.isLoading)
        shown.loadMore(c)
        assertTrue("am Ende: der Grund statt des Kreisels", shown.error != null && !shown.canLoadMore && shown.items.isNotEmpty())

        val expired = LibraryStore(shown.query) { _, _ -> null }
        assertEquals("abgelaufen", null to null, expired.load(c, refresh = 1) to expired.error)
    }
}
