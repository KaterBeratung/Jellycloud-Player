package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Glow
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.JellyfinClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
import java.time.Duration

/**
 * Fokus auf dem Fernseher (Plan-Apple-B115 N6, Apple Build 115.6 bis 115.8) gegen den Testserver: verschwindet die Karte mit dem Fokus (Menue der
 * Karte, Rueckkehr von ihrer Seite), bekommt ihn die Karte an ihrem Platz; nach einem anderen Filter bleibt er auf dem Knopf "Filter"; "hoch" von
 * "Erneut versuchen" (Folgen nicht geladen) geht auf die gewaehlte Staffel; zurueck von einer Seite der Einstellungen liegt er auf der Zeile, die sie
 * geoeffnet hat. Bilder tv-fokus-*.png.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
class TvFocusTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        // Auch Gesehenes und Fortschritt wie am Anfang: in der ganzen Suite haben andere Tests "Weiterschauen" bis auf eine Karte geleert
        debug("reset?all=1")
    }
    @After fun aufraeumen() { if (mock.isNotEmpty()) { debug("fault?clear=1"); debug("reset") } }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun client(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "tv-focus-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun label(n: SemanticsNode?): String {
        if (n == null) return ""
        val c = n.config
        return (c.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + c.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text })
            .joinToString(" ")
    }
    private fun focusedLabel(): String = label(screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull())
    private fun waitFocus(what: String, ms: Long = 10_000, cond: (String) -> Boolean) =
        runCatching { screen.waitUntil(ms) { settle(100); cond(focusedLabel()) } }.onFailure { throw AssertionError("$what: Fokus auf '${focusedLabel()}'", it) }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitUntil(20_000) { screen.onAllNodesWithText("Neu in", substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle(1200)
    }

    private val inPanel = hasAnyAncestor(hasTestTag("tvMenu"))
    private fun inRow(id: String) = hasAnyAncestor(hasTestTag("homeRow-$id")) and hasClickAction()
    private fun card(row: String, title: String): SemanticsMatcher = inRow(row) and hasText(title, substring = true)
    private fun cards(row: String) = screen.onAllNodes(inRow(row)).fetchSemanticsNodes()
    /** Mit der Fernbedienung Reihe fuer Reihe nach unten, bis der Fokus in der Reihe `row` liegt (die Reihen weiter unten sind erst dann gebaut). */
    private fun toRow(row: String) {
        repeat(14) {
            if (screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("homeRow-$row"))).fetchSemanticsNodes().isNotEmpty()) return
            key(Key.DirectionDown)
            settle(400)
        }
        throw AssertionError("Reihe $row nicht erreicht, Fokus auf '${focusedLabel()}'")
    }

    /** Waehlt im Menue der Karte mit dem Fokus (langes Druecken) die Zeile `action`; die Glaskarte des Menues geht zu. */
    private fun cardMenu(card: SemanticsMatcher, action: String) {
        screen.onNode(card).performSemanticsAction(SemanticsActions.OnLongClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText(action) and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        screen.onNode(hasText(action) and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty() }
    }

    /** Apple 115.6: eine Karte verlaesst ihre Reihe per Menue (Favorit entfernen): der Fokus geht auf die nachgerueckte, bei der letzten auf die davor. */
    @Test fun karteVerschwindetAusDerReihe() {
        // Vier Favoriten, nach Namen sortiert wie die Reihe
        val c = client()
        val movies: List<BaseItem> = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending")).items }
        runBlocking { movies.take(4).forEach { c.setFavorite(it.id, true) } }
        val favorites = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie,Series", "filters" to "IsFavorite")).items }
            .map { it.name.orEmpty() }.sortedBy { it.lowercase() }
        assertTrue("mindestens vier Favoriten: $favorites", favorites.size >= 4)
        signIn()
        toRow("favorites")
        screen.waitUntil(20_000) { cards("favorites").size == favorites.size }

        // Zweite Karte mit dem Fokus, aus den Favoriten entfernt: der Fokus geht auf die dritte, die an ihren Platz rueckt
        screen.onNode(card("favorites", favorites[1])).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("zweite Karte") { it.contains(favorites[1]) }
        cardMenu(card("favorites", favorites[1]), "Favorit entfernen")
        screen.waitUntil(20_000) { cards("favorites").size == favorites.size - 1 }
        waitFocus("Karte am Platz der entfernten") { it.contains(favorites[2]) }
        settle(800)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-reihe.png")
        // Mit der Fernbedienung weiter: nach links die erste der Reihe (der Fokus liegt wirklich in der Reihe, nicht nur gemeldet)
        key(Key.DirectionLeft)
        waitFocus("nach links") { it.contains(favorites[0]) }

        // Die letzte entfernt: der Fokus geht auf die davor
        val last = favorites.size - 2
        val rest = favorites.filterIndexed { i, _ -> i != 1 }
        screen.onNode(card("favorites", rest.last())).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("letzte Karte") { it.contains(rest.last()) }
        cardMenu(card("favorites", rest.last()), "Favorit entfernen")
        screen.waitUntil(20_000) { cards("favorites").size == last }
        waitFocus("Karte vor der entfernten letzten") { it.contains(rest[rest.size - 2]) }
    }

    /**
     * "Aus „Weiterschauen“ entfernen" nimmt die Karte aus der Reihe (bis 1.2.64 blieb sie ohne Balken stehen); der Fokus geht auf die nachgerueckte.
     * Danach auf ihrer Seite als gesehen markiert und zurueck: die Karte ist fort, der Fokus liegt auf der an ihrem Platz, nicht am Anfang der Seite.
     */
    @Test fun weiterschauenUndRueckkehr() {
        signIn()
        toRow("continue")
        screen.waitUntil(20_000) { cards("continue").size >= 3 }
        val before = cards("continue").map { label(it) }
        // Zweite Karte: aus "Weiterschauen" entfernen
        val second = hasAnyAncestor(hasTestTag("homeRow-continue")) and hasClickAction() and SemanticsMatcher("zweite") { label(it) == before[1] }
        screen.onNode(second).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("zweite in Weiterschauen") { it == before[1] }
        cardMenu(second, "Aus „Weiterschauen“ entfernen")
        screen.waitUntil(20_000) { cards("continue").size == before.size - 1 }
        waitFocus("nachgerueckte in Weiterschauen") { it == before[2] }

        // Ihre Seite: als gesehen markieren, zurueck
        key(Key.DirectionCenter)
        screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Als gesehen markieren") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(hasContentDescription("Als gesehen markieren") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Als ungesehen markieren")).fetchSemanticsNodes().isNotEmpty() }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(1200)
        runCatching { screen.waitUntil(20_000) { cards("continue").size == before.size - 2 } }.onFailure {
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-rueckkehr-fehler.png")
            throw AssertionError("Weiterschauen nach der Rueckkehr: ${cards("continue").map { label(it) }}, vorher $before", it)
        }
        waitFocus("nach der Rueckkehr: die Karte an ihrem Platz") { it == before[0] }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-rueckkehr.png")
    }

    /**
     * Apple 115.7: nach einem anderen Filter (Glaskarte am Knopf) liegt der Fokus wieder auf dem Knopf "Filter", nicht auf einer Karte des neuen
     * Ergebnisses. Seit 1.2.78 steht die Karte unter dem Knopf an seiner rechten Kante (Apple TV), und der Knopf liegt in der Kopfzeile ueber dem Raster.
     */
    @Test fun filterKnopfBehaeltDenFokus() {
        signIn()
        key(Key.DirectionRight)
        settle(600)
        screen.waitUntil(20_000) { screen.onAllNodesWithText(" Titel", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val filter = hasContentDescription("Filter") and hasClickAction()
        screen.onNode(filter).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Filter-Knopf") { it.startsWith("Filter") }
        screen.onNode(filter).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Ungesehen") and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        screen.onNode(hasText("Ungesehen") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty() }
        settle(1500)
        waitFocus("nach dem Filter") { it.startsWith("Filter") }
        // Nach unten: in das neue Raster
        key(Key.DirectionDown)
        waitFocus("im Raster") { it.isNotEmpty() && !it.startsWith("Filter") }
    }

    /**
     * "Favorit entfernen" im Menue einer Karte der gefilterten Mediathek: die Karte faellt heraus (bis 1.2.128 blieb sie stehen), der Fokus geht auf die an
     * ihrem Platz. Mit der letzten geht das Raster: der Fokus liegt trotzdem auf etwas.
     */
    @Test fun karteFaelltAusDemGefiltertenRaster() {
        val c = client()
        runBlocking {
            val movies = c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending")).items
            movies.filter { it.userData?.isFavorite == true }.forEach { c.setFavorite(it.id, false) }
            movies.take(3).forEach { c.setFavorite(it.id, true) }
        }
        signIn()
        toMovies()
        val filter = hasContentDescription("Filter") and hasClickAction()
        screen.onNode(filter).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Favoriten") and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        screen.onNode(hasText("Favoriten") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(20_000) { settle(100); cardsIn("libraryGrid").size == 3 }
        val names = cardsIn("libraryGrid").map { label(it) }
        fun remove(name: String) {
            val card = hasAnyAncestor(hasTestTag("libraryGrid")) and hasClickAction() and SemanticsMatcher(name) { label(it) == name }
            screen.onNode(card).performSemanticsAction(SemanticsActions.RequestFocus)
            waitFocus("Karte $name") { it == name }
            cardMenu(card, "Favorit entfernen")
        }
        remove(names[1])
        screen.waitUntil(20_000) { settle(100); cardsIn("libraryGrid").size == 2 }
        waitFocus("Karte am Platz der entfernten") { it == names[2] }
        settle(800)
        assertEquals("und bleibt dort", names[2], focusedLabel())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-raster-gefiltert.png")
        remove(names[2])
        screen.waitUntil(20_000) { settle(100); cardsIn("libraryGrid").size == 1 }
        waitFocus("Karte vor der entfernten letzten") { it == names[0] }
        remove(names[0])
        screen.waitUntil(20_000) { settle(100); screen.onAllNodesWithText("Nichts gefunden").fetchSemanticsNodes().isNotEmpty() }
        settle(1_200)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-raster-leer.png")
        assertTrue("Fokus ohne Raster: '${focusedLabel()}'", focusedLabel().isNotEmpty())
    }

    private fun back() {
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(600)
    }
    private fun focusInBar(): Boolean = screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("tvTopBar"))).fetchSemanticsNodes().isNotEmpty()
    private fun tabSelected(title: String): Boolean =
        screen.onNode(hasContentDescription(title) and hasClickAction() and hasAnyAncestor(hasTestTag("tvTopBar"))).fetchSemanticsNode()
            .config.getOrElse(SemanticsProperties.Selected) { false }
    /** Die Reihe der Startseite, in der der Fokus liegt (`homeRow-…`), sonst "". */
    private fun focusedRow(): String {
        var n = screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
        while (n != null) {
            n.config.getOrElse(SemanticsProperties.TestTag) { "" }.let { if (it.startsWith("homeRow-")) return it }
            n = n.parent
        }
        return ""
    }
    /** Karten unter `tag` in Lesereihenfolge (Zeile, dann Spalte; nach der Mitte, die bleibt, wenn die Karte mit dem Fokus waechst). */
    private fun cardsIn(tag: String): List<SemanticsNode> = screen.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and hasClickAction()).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.boundsInRoot.center.y.toInt() / 8 }, { it.boundsInRoot.center.x }))
    private fun focusIn(tag: String): Boolean = screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(tag))).fetchSemanticsNodes().isNotEmpty()
    /** Mit der Fernbedienung nach unten, bis der Fokus im Raster der Mediathek liegt. */
    private fun toGrid() {
        repeat(4) { if (!focusIn("libraryGrid")) key(Key.DirectionDown) }
        assertTrue("Fokus im Raster: '${focusedLabel()}'", focusIn("libraryGrid"))
    }
    private fun toMovies() {
        key(Key.DirectionRight)
        settle(600)
        screen.waitUntil(20_000) { screen.onAllNodesWithText(" Titel", substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle(600)
    }

    /**
     * Plan-Apple-B118 TV1 a (Apple `cardFocusMemory`): wer von aussen in das Raster wandert, landet beim ersten Mal auf der ersten Karte, danach auf der
     * zuletzt gewaehlten, auch aus der oberen Leiste (bis 1.2.68: auf der Karte, die zufaellig unter dem Reiter stand).
     */
    @Test fun rasterMerktSichDieKarte() {
        signIn()
        toMovies()
        toGrid()
        assertEquals("zum ersten Mal: die erste Karte", label(cardsIn("libraryGrid").first()), focusedLabel())
        // Weit nach rechts (nicht unter dem Reiter "Filme"): von dort hinauf in die Leiste; gemerkt ist die letzte Karte vor der Leiste
        repeat(5) { key(Key.DirectionRight) }
        val row = cardsIn("libraryGrid")
        assertEquals("sechste Karte der ersten Zeile", label(row[5]), focusedLabel())
        var remembered = focusedLabel()
        repeat(4) {
            if (focusInBar()) return@repeat
            if (focusIn("libraryGrid")) remembered = focusedLabel()
            key(Key.DirectionUp)
        }
        assertTrue("Fokus in der Leiste: '${focusedLabel()}'", focusInBar() && focusedLabel().startsWith("Filme"))
        toGrid()
        assertEquals("wieder auf der gemerkten Karte, nicht auf der unter dem Reiter", remembered, focusedLabel())
    }

    /**
     * Plan-Apple-B118 TV1 a fuer die Reihen der Startseite: in eine neue Reihe beim ersten Mal auf ihre erste Karte (nicht die darunter), zurueck in die
     * vorige auf die Karte, die dort zuletzt den Fokus hatte.
     */
    @Test fun reihenMerkenSichDieKarte() {
        signIn()
        // Aus der Leiste in den Bildkopf (seit 1.2.75), von dort in die erste Reihe
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        settle(600)
        val first = focusedRow()
        assertTrue("Fokus in einer Reihe: '${focusedLabel()}'", first.isNotEmpty())
        runCatching { screen.waitUntil(20_000) { settle(100); cardsIn(first).size >= 3 } }
            .onFailure { throw AssertionError("mindestens drei Karten in $first: ${cardsIn(first).map { label(it) }}", it) }
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        val third = focusedLabel()
        assertEquals("dritte Karte", label(cardsIn(first)[2]), third)
        key(Key.DirectionDown)
        settle(600)
        val second = focusedRow()
        assertTrue("in der naechsten Reihe: $second", second.isNotEmpty() && second != first)
        assertEquals("zum ersten Mal in der Reihe: ihre erste Karte", label(cardsIn(second).first()), focusedLabel())
        key(Key.DirectionUp)
        settle(600)
        assertEquals("zurueck in $first", first, focusedRow())
        assertEquals("auf der gemerkten Karte", third, focusedLabel())
    }

    /** Die Reihen der Startseite (`homeRow-…`) von oben nach unten, auch die unter dem Bildschirm. */
    private fun homeRows(): List<String> = screen.onAllNodes(SemanticsMatcher("Reihe der Startseite") { rowTag(it).isNotEmpty() })
        .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map(::rowTag)
    private fun rowTag(n: SemanticsNode): String = n.config.getOrElse(SemanticsProperties.TestTag) { "" }.takeIf { it.startsWith("homeRow-") }.orEmpty()
    /** Der Fokus liegt auf einer Karte der Reihe (`homeRow-…`), nicht auf ihrem Titel. */
    private fun onCardOf(row: String): Boolean =
        screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(row)) and hasAnyAncestor(hasScrollToIndexAction())).fetchSemanticsNodes().isNotEmpty()

    /**
     * Mit der letzten Karte geht ihre ganze Reihe: der Fokus geht auf eine Karte der Reihe, die an ihren Platz rueckt, ohne eine andere in den Bildkopf.
     * Bis 1.2.127 ueberliess ihn die Startseite dem System, und er lag oben in der Leiste.
     */
    @Test fun reiheVerschwindetMitIhrerLetztenKarte() {
        signIn()
        toRow("favorites")
        assertEquals("ein Favorit", 1, cards("favorites").size)
        val rows = homeRows()
        val at = rows.indexOf("homeRow-favorites")
        val next = (rows - "homeRow-favorites").let { it[minOf(at, it.lastIndex)] }
        cardMenu(card("favorites", "The Last Lighthouse"), "Favorit entfernen")
        screen.waitUntil(20_000) { "homeRow-favorites" !in homeRows() }
        waitFocus("in der Reihe am Platz der Favoriten ($next)") { onCardOf(next) }
        settle(600)
        assertTrue("und bleibt dort: '${focusedLabel()}'", onCardOf(next))

        // Nur noch eine Reihe, und auch sie geht: in den Bildkopf
        val c = client()
        val movie = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending")).items.first() }
        runBlocking {
            c.setFavorite(movie.id, true)
            val hidden = homeRows().map { it.removePrefix("homeRow-") }
            model().settings.update { it.copy(homeRowsByProfile = mapOf(model().account.value!!.id to HomeRowSetup(hidden = hidden))) }
        }
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(20_000) { settle(100); homeRows() == listOf("homeRow-favorites") }
        settle(600)
        toRow("favorites")
        cardMenu(card("favorites", movie.name.orEmpty()), "Favorit entfernen")
        screen.waitUntil(20_000) { homeRows().isEmpty() }
        waitFocus("im Bildkopf") { focusIn("tvHero") }
        settle(1_200)
        assertTrue("und bleibt dort: '${focusedLabel()}'", focusIn("tvHero"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-ohne-reihen.png")
    }

    /** Ebenso beim Nachladen: der Titel ist zu Ende gesehen, "Weiterschauen" faellt weg, und die Reihe darunter kommt zugleich mit neuem Inhalt. */
    @Test fun reiheVerschwindetBeimNachladen() {
        val c = client()
        val started = runBlocking { c.getResume() }
        val episode = started.first { it.isEpisode }
        runBlocking { started.filter { it.id != episode.id }.forEach { c.setPlayed(it.id, false) } }
        signIn()
        toRow("continue")
        assertEquals("nur die Folge", 1, cards("continue").size)
        val next = homeRows()[1]
        val before = cardsIn(next).map { label(it) }
        runBlocking { c.setPlayed(episode.id, true) }
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(20_000) { "homeRow-continue" !in homeRows() }
        waitFocus("in der naechsten Reihe ($next)") { onCardOf(next) }
        assertNotEquals("mit neuem Inhalt", before, cardsIn(next).map { label(it) })
        settle(1_200)
        assertTrue("und bleibt dort: '${focusedLabel()}'", onCardOf(next))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-reihe-fort.png")
    }

    /**
     * Der Server ist nach einem Ausfall wieder da, und die Seite laedt still nach: der Fokus bleibt auf seiner Karte. Ging die Seite erst im Ausfall auf, hatte ihn
     * "Erneut versuchen"; laedt sie von selbst, hat ihn ihr Reiter in der Leiste, und nach unten geht es in das Raster: er geht nicht mit dem Knopf verloren.
     */
    @Test fun fokusNachEinemAusfall() {
        signIn()
        toRow("continue")
        key(Key.DirectionRight)
        settle()
        val card = focusedLabel()
        val host = mock.removePrefix("http://")
        fun outage(during: () -> Unit) {
            debug("down?host=$host")
            during()
            val refresh = model().refresh.value
            debug("down?host=$host&on=0")
            repeat(15) { if (model().refresh.value == refresh) settle(1_000) }
            assertTrue("spaetestens mit dem naechsten Takt", model().refresh.value > refresh)
        }
        outage {
            screen.runOnUiThread { model().refreshAll() }
            settle() // erst sein letztes Bild schickt die Anfragen ab
            settle(1_500)
        }
        repeat(4) { settle(500); assertEquals("beim Nachladen", card, focusedLabel()) }

        repeat(6) { if (!focusInBar()) key(Key.DirectionUp) }
        outage {
            key(Key.DirectionRight)
            settle(1_500)
            key(Key.DirectionDown)
            waitFocus("ohne Server") { "Erneut versuchen" in it }
        }
        waitFocus("geladen") { focusInBar() && it.startsWith("Filme") }
        toGrid()
    }

    /** Ebenso bei der Rueckkehr: die Reihe ging, waehrend die Seite ihres letzten Titels offen war (bis 1.2.127 lag der Fokus danach im Bildkopf). */
    @Test fun reiheVerschwindetHinterDerSeiteDesTitels() {
        signIn()
        toRow("favorites")
        assertEquals("ein Favorit", 1, cards("favorites").size)
        val rows = homeRows()
        val at = rows.indexOf("homeRow-favorites")
        assertTrue("nicht die erste Reihe: $rows", at > 0)
        val next = (rows - "homeRow-favorites").let { it[minOf(at, it.lastIndex)] }
        key(Key.DirectionCenter)
        val remove = hasContentDescription("Favorit entfernen") and hasClickAction()
        screen.waitUntil(20_000) { screen.onAllNodes(remove).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(remove).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Zu Favoriten")).fetchSemanticsNodes().isNotEmpty() }
        settle(1_200)
        back()
        screen.waitUntil(20_000) { homeRows().isNotEmpty() && "homeRow-favorites" !in homeRows() }
        waitFocus("nach der Rueckkehr in der Reihe am Platz der Favoriten ($next)") { onCardOf(next) }
        settle(1_200)
        assertTrue("und bleibt dort: '${focusedLabel()}'", onCardOf(next))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-reihe-fort-rueckkehr.png")
    }

    /**
     * Plan-Apple-B118 TV1 d (Apple `menuFocusesTopBar`, `PageScroll`): Zurueck aus dem Inhalt der ersten Seite eines Reiters geht in die Leiste und die
     * Seite rollt an ihren Anfang; erst aus der Leiste nach "Start". Bis 1.2.68 wechselte Zurueck sofort nach "Start".
     */
    @Test fun zurueckErstInDieLeiste() {
        signIn()
        toMovies()
        toGrid()
        val top = cardsIn("libraryGrid").first().boundsInRoot.top
        repeat(3) { key(Key.DirectionDown) }
        settle(600)
        assertTrue("Fokus im Raster: '${focusedLabel()}'", focusIn("libraryGrid"))
        back()
        waitFocus("Zurueck aus dem Raster") { it.startsWith("Filme") }
        assertTrue("Fokus in der Leiste", focusInBar())
        assertTrue("Seite bleibt Filme", tabSelected("Filme"))
        settle(1200)
        val again = cardsIn("libraryGrid").first().boundsInRoot.top
        assertEquals("Raster wieder am Anfang", top, again, 2f)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-zurueck-leiste.png")
        back()
        screen.waitUntil(5_000) { settle(100); tabSelected("Start") }
    }

    /** Plan-Apple-B118 TV1 b: in den Treffern der Suche nach unten behaelt eine Karte den Fokus (bis 1.2.68 nahm ihn jedes Rollen weg). */
    @Test fun sucheBehaeltDenFokus() {
        signIn()
        repeat(4) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Suche: '${focusedLabel()}'", focusedLabel().startsWith("Suche"))
        settle(600)
        screen.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("o")
        val result = hasClickAction() and hasText("Aurora Protocol")
        screen.waitUntil(20_000) { screen.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(result).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("erste Karte der Treffer") { it.contains("Aurora Protocol") }
        val seen = mutableListOf(focusedLabel())
        repeat(3) {
            key(Key.DirectionDown)
            settle(500)
            seen += focusedLabel()
            assertTrue("Fokus auf einer Karte nach unten: $seen", focusedLabel().isNotEmpty())
        }
        assertTrue("der Fokus ist gewandert: $seen", seen.distinct().size > 1)
    }

    /** Beim stillen Nachladen der Suche geht der Treffer mit dem Fokus (ein Titel von Seerr ist jetzt in der Mediathek): die Karte an seinem Platz hat ihn. */
    @Test fun sucheOhneDenTrefferMitDemFokus() {
        debug("reset?seerr=1")
        debug("provider?title=The%20Glass%20Garden&tmdb=1")
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        settle(800)
        val later = hasText("Nicht jetzt") and hasClickAction()
        if (screen.onAllNodes(later).fetchSemanticsNodes().isNotEmpty()) screen.onNode(later).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        repeat(4) { key(Key.DirectionRight) }
        settle(600)
        screen.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("glass")
        val hits = hasClickAction() and hasText("The Glass Garden")
        screen.waitUntil(20_000) { screen.onAllNodes(hits).fetchSemanticsNodes().size == 2 }
        settle(800)
        screen.onAllNodes(hits)[1].performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Treffer von Seerr") { screen.onAllNodes(hits)[1].fetchSemanticsNode().config.getOrElse(SemanticsProperties.Focused) { false } }
        debug("provider?title=The%20Glass%20Garden&tmdb=5501")
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(20_000) { settle(100); screen.onAllNodes(hits).fetchSemanticsNodes().size == 1 }
        waitFocus("Karte an seinem Platz") { it.contains("The Glass Garden: Die Serie") }
    }

    /**
     * Apple 115.8: kamen die Folgen nicht, geht "hoch" von "Erneut versuchen" auf die Staffelwahl neben "Folgen" (nicht auf die Knoepfe oben), runter
     * wieder zum Knopf. Kommen die Folgen nach "Erneut versuchen", hat die erste den Fokus, er geht nicht mit dem Knopf verloren (TV2c).
     */
    @Test fun hochVonErneutVersuchen() {
        signIn()
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        settle(600)
        screen.waitUntil(20_000) { screen.onAllNodes(hasText("The Winter Archive") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        debug("fault?episodes=500&count=1")
        screen.onNode(hasText("The Winter Archive") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        // Die Folgen stehen unter dem Bildkopf, der den ersten Bildschirm fuellt (seit 1.2.76): mit der Fernbedienung hinunter
        screen.waitUntil(20_000) { screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("tvDetailHead"))).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        val retry = hasText("Erneut versuchen") and hasClickAction()
        repeat(3) { if (screen.onAllNodes(retry).fetchSemanticsNodes().isEmpty()) key(Key.DirectionDown) }
        screen.waitUntil(20_000) { screen.onAllNodes(retry).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(hasText("Erneut versuchen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Erneut versuchen") { it.contains("Erneut versuchen") }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-erneut.png")
        key(Key.DirectionUp)
        waitFocus("hoch von Erneut versuchen") { it.startsWith("Staffel 1") }
        key(Key.DirectionDown)
        waitFocus("runter zu Erneut versuchen") { it.contains("Erneut versuchen") }
        // Der Fehler kam einmal (count=1): jetzt kommen die Folgen, die erste nimmt den Fokus
        key(Key.DirectionCenter)
        waitFocus("erste Folge nach Erneut versuchen") { it.contains("abspielen") }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-erneut-folgen.png")
    }

    /** Zeile der Einstellungen (ein Reiter der verborgenen Leiste kann genauso heissen). */
    private fun line(title: String): SemanticsMatcher = hasText(title) and hasClickAction() and !hasAnyAncestor(hasTestTag("tvTopBar"))
    private fun waitLine(what: String, title: String) =
        waitFocus("$what auf $title") { screen.onAllNodes(line(title) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    /** Oeffnet mit der Fernbedienung die Seite der Zeile `title`; `inside` steht nur auf ihr. */
    private fun openLine(title: String, inside: String) {
        screen.onNode(line(title)).performSemanticsAction(SemanticsActions.RequestFocus)
        waitLine("Fokus", title)
        key(Key.DirectionCenter)
        screen.waitForText(inside)
        settle(800)
    }
    private fun backTo(title: String) {
        back()
        waitLine("zurueck", title)
    }

    /**
     * Quick Connect fuer ein anderes Geraet, nur mit der Fernbedienung: der Fokus liegt in jedem Zustand auf dem, was die Karte anbietet (bis 1.2.127 lag
     * er bei "Erneut prüfen" und "Fertig" nirgends), nach einer Meldung auf "Bestätigen". "Fertig" fuehrt zurueck auf die Zeile. Bilder tv-quickconnect-*.
     */
    private fun quickConnect() {
        debug("quickconnect?disabled=1")
        try {
            openLine("Quick Connect", "Quick Connect ist ausgeschaltet")
            waitFocus("ausgeschaltet") { it == "Erneut prüfen" }
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-quickconnect-aus.png")
        } finally {
            debug("quickconnect?disabled=0")
        }
        key(Key.DirectionCenter)
        waitFocus("Eingabe") { it == "Code des anderen Geräts" }
        val field = hasSetTextAction() and hasContentDescription("Code des anderen Geräts")
        screen.onNode(field).performTextInput("111111")
        // Die Taste "Fertig" der Tastatur bestaetigt. Der Server lehnt ab, bevor ein Bild das Bestaetigen zeigt (so lange steht die Uhr der Bilder): bis 1.2.138
        // blieb der Fokus dann im Feld
        screen.mainClock.autoAdvance = false
        screen.onNode(field).performImeAction()
        repeat(50) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        screen.mainClock.autoAdvance = true
        screen.waitForText("Der Code ist ungültig oder abgelaufen")
        waitFocus("nach der Meldung") { it == "Bestätigen" }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-quickconnect-meldung.png")
        val code = runBlocking { JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "tv-anderes-geraet").quickConnectInitiate().code }
        screen.onNode(field).performTextReplacement(code)
        screen.onNode(hasText("Bestätigen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Bestaetigen") { it == "Bestätigen" }
        key(Key.DirectionCenter)
        screen.waitForText("Gerät bestätigt")
        waitFocus("bestaetigt") { it == "Fertig" }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-quickconnect-bestaetigt.png")
        key(Key.DirectionCenter)
        waitLine("zurueck", "Quick Connect")
    }

    /**
     * Einstellungen: zurueck von einer Seite liegt der Fokus wieder auf der Zeile, die sie geoeffnet hat (bis 1.2.127 auf der ersten der Seite), auf der
     * ersten Seite wie auf den Unterseiten. "Ambient Glow zurücksetzen" geht mit dem Druck: der Fokus steht dann auf der letzten Zeile darueber, nicht in
     * der Leiste. Bild tv-fokus-einstellungen.
     */
    @Test fun einstellungenMerkenSichDieZeile() {
        signIn()
        // Wie auf einem Fernseher: die Karte des Profils ist ein eigenes Fenster und begaenne im Test sonst im Beruehrungsmodus
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Einstellungen") and hasClickAction() and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(600)
        screen.onNode(hasText("Einstellungen") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitForText("Erscheinungsbild")
        settle(800)

        openLine("Info", "Datenschutzerklärung")
        backTo("Info")

        openLine("demo", "Profil hinzufügen")
        openLine("Quick Connect", "Gib den Code ein")
        backTo("Quick Connect")
        quickConnect()
        backTo("demo")

        openLine("Erscheinungsbild", "Akzentfarbe")
        openLine("Suche", "Eigene Einstellung")
        backTo("Suche")
        onMain { model().settings.update { Glow.setIntensity(it, null, 40) } }
        val reset = line("Ambient Glow zurücksetzen")
        screen.waitUntil(10_000) { screen.onAllNodes(reset).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(reset).performSemanticsAction(SemanticsActions.RequestFocus)
        waitLine("Fokus", "Ambient Glow zurücksetzen")
        key(Key.DirectionCenter)
        screen.waitUntil(10_000) { screen.onAllNodes(reset).fetchSemanticsNodes().isEmpty() }
        settle(600)
        waitLine("nach dem Zuruecksetzen", "Einstellungen")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-einstellungen.png")
        backTo("Erscheinungsbild")
    }

    /**
     * "Gesehen" im Bildkopf an einer Serie: "Abspielen" nennt sofort ihre erste Folge statt der angefangenen, auch waehrend der Server noch speichert, und der
     * Fokus bleibt auf dem Knopf. Scheitert es, steht alles wieder wie vorher da.
     */
    @Test fun gesehenImBildkopfGiltSofort() {
        signIn()
        key(Key.DirectionDown)
        repeat(12) {
            if (heroPlay().contains("S1 E4")) return@repeat
            screen.onNode(hasContentDescription("Nächster Titel") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle(900)
        }
        assertTrue("angefangene Folge: '${heroPlay()}'", heroPlay().contains("S1 E4 Fortsetzen"))
        val watch = hasContentDescription("Als gesehen markieren") and hasClickAction() and hasAnyAncestor(hasTestTag("tvHero"))
        screen.onNode(watch).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Gesehen") { it.contains("Als gesehen markieren") }
        debug("fault?played=503&count=1")
        key(Key.DirectionCenter)
        settle(1_500)
        assertTrue("nicht angenommen: '${heroPlay()}', '${focusedLabel()}'", heroPlay().contains("S1 E4 Fortsetzen") && focusedLabel().contains("Als gesehen markieren"))
        debug("delay?writes=hold")
        key(Key.DirectionCenter)
        settle(1_200)
        assertTrue("waehrend des Speicherns: '${heroPlay()}'", heroPlay().contains("S1 E1 Abspielen"))
        assertTrue("Fokus: '${focusedLabel()}'", focusedLabel().contains("Als ungesehen markieren"))
        debug("delay?writes=0")
        screen.waitUntil(20_000) { settle(100); screen.onAllNodes(hasTestTag("homeRow-nextUp")).fetchSemanticsNodes().isNotEmpty() }
        settle(1_500)
        assertTrue("danach: '${heroPlay()}'", heroPlay().contains("S1 E1 Abspielen"))
        assertTrue("Fokus danach: '${focusedLabel()}'", focusedLabel().contains("Als ungesehen markieren"))
    }
    private fun heroPlay(): String = screen.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("tvHero")) and (hasText("bspielen", substring = true) or hasText("ortsetzen", substring = true)))
        .fetchSemanticsNodes().joinToString { label(it) }

    /** Die Seerr-Reihen kommen einzeln dazu, auch ueber der Reihe mit dem Fokus: er bleibt auf seiner Karte, und sie bleibt an ihrer Stelle auf dem Bildschirm. */
    @Test fun reihenKommenEinzelnDazu() {
        debug("reset?seerr=1")
        debug("requests?count=2&open=1")
        signIn()
        val latest = homeRows().first { it.startsWith("homeRow-latest") }.removePrefix("homeRow-")
        toRow(latest)
        settle(800)
        val focused = focusedLabel()
        fun top() = screen.onAllNodes(isFocused()).fetchSemanticsNodes().first().boundsInRoot.top
        val at = top()
        val before = homeRows()
        fun stays(what: String) {
            settle(900)
            assertEquals("$what: Fokus", focused, focusedLabel())
            assertEquals("$what: Platz", at, top(), 2f)
        }
        debug("delay?requests=hold")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { settle(100); homeRows().containsAll(listOf("homeRow-top10Movies", "homeRow-seerrDiscover")) }
        assertTrue("darueber eingefuegt: ${homeRows()}, vorher $before", homeRows().indexOf("homeRow-top10Movies") < homeRows().indexOf("homeRow-$latest"))
        stays("Top 10")
        debug("delay?requests=0")
        screen.waitUntil(20_000) { settle(100); "homeRow-myRequests" in homeRows() }
        stays("Meine Anfragen")
        debug("reset?seerr=1")
    }

    /**
     * Der Fokus liegt in "Meine Anfragen", und Seerr nennt andere: er bleibt auf seiner Karte. Faellt die Reihe weg (die Anmeldung bei Seerr gilt nicht mehr),
     * geht er in die Reihe, die an ihren Platz rueckt.
     */
    @Test fun anfragenErsetztUndFort() {
        debug("reset?seerr=1")
        debug("requests?count=2&open=2")
        signIn()
        val rest = homeRows()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { settle(100); homeRows().containsAll(listOf("homeRow-myRequests", "homeRow-top10Movies")) }
        toRow("myRequests")
        key(Key.DirectionRight)
        waitFocus("die zweite Anfrage") { "Anfrage 90001" in it }
        debug("requests?count=1&open=1")
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(20_000) { settle(100); cards("myRequests").size == 3 }
        settle(900)
        assertTrue("bleibt auf seiner Karte: '${focusedLabel()}'", "Anfrage 90001" in focusedLabel())

        val above = homeRows().takeWhile { it != "homeRow-myRequests" }
        val next = rest.first { it !in above }
        debug("mode?set=expired")
        checkSeerr(model())
        screen.waitUntil(20_000) { settle(100); homeRows() == rest }
        runCatching { screen.waitUntil(10_000) { settle(100); onCardOf(next) } }.onFailure { throw AssertionError("Fokus in '${focusedRow()}' statt in $next: ${homeRows()}", it) }
        settle(900)
        assertTrue("und bleibt dort: '${focusedLabel()}'", onCardOf(next))
        debug("reset?seerr=1")
    }

    /** Bei Seerr meldet sich ein anderes Konto an: schon das erste Bild danach zeigt auf der Startseite nichts mehr vom vorigen. */
    @Test fun keinBildMitDenAnfragenDesVorigenKontos() {
        debug("reset?seerr=1")
        debug("requests?count=1&open=1")
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { settle(100); "homeRow-myRequests" in homeRows() }
        screen.mainClock.autoAdvance = false
        onMain { model().seerr.connect(mock, "demo2", "demo") }
        screen.waitForIdle()
        screen.mainClock.advanceTimeByFrame()
        assertTrue("${homeRows()}", "homeRow-myRequests" !in homeRows())
        screen.mainClock.autoAdvance = true
        debug("reset?seerr=1")
    }
}
