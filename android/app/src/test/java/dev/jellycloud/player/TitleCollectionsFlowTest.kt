package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.detail.DetailStore
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.security.MessageDigest

private const val PHONE = "de-rDE-w393dp-h851dp-port-night-xxhdpi"
private const val PHONE_EN = "en-rUS-w360dp-h780dp-port-night-xxhdpi"
private const val TABLET = "de-rDE-w1280dp-h1600dp-port-night-xhdpi"
private const val TV = "de-rDE-w960dp-h540dp-land-television-night-xhdpi"

/**
 * Die Seite eines Films oder einer Serie zeigt ihre Kollektionen (Apple-App ab Build 150) gegen den Testserver mit /__debug/collections: je Kollektion eine
 * Reihe mit den uebrigen Titeln ueber "Empfohlen" und "Aehnliche Titel", hoechstens drei Reihen und zwanzig Titel; der Name fuehrt zur Seite der Kollektion.
 * Kommt die Antwort spaet, rueckt nichts, was der Nutzer schon sieht. Bilder titel-kollektion*.png.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class TitleCollectionsFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) =
        http.newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().use { assertTrue("$path: ${it.code}", it.isSuccessful) }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("reset?all=1&seerr=1")
        debug("collections?on=1")
    }

    @After fun serverAsBefore() {
        if (mock.isEmpty()) return
        debug("fault?clear=1")
        debug("delay?seerr=0&lists=0")
        debug("reset?all=1&seerr=1")
    }

    private val main get() = shadowOf(Looper.getMainLooper())
    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun nav(): Navigator = ShellModel::class.java.getDeclaredField("nav").apply { isAccessible = true }
        .get(androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java]) as Navigator
    private fun stack(): List<String?> = nav().stack().map { (it.page as? Page.Detail)?.name }
    private val detail get() = nav().top.store["detail"] as DetailStore

    private fun settle(ms: Long = 900) {
        main.idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        main.idle()
        screen.waitForIdle()
    }
    private fun until(what: String, ok: () -> Boolean) = try {
        screen.waitUntil(20_000) { main.idle(); ok() }
    } catch (e: ComposeTimeoutException) {
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/titel-kollektion-fehler.png")
        throw AssertionError("$what: nicht erreicht; Fokus auf '${focused()}', Stapel ${stack()}", e)
    }
    private fun shoot(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/titel-kollektion-$name.png")

    private fun id(kind: String, name: String) = MessageDigest.getInstance("MD5").digest("$kind:$name".toByteArray()).joinToString("") { "%02x".format(it) }
    private fun log(at: String): List<JsonObject> = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use {
        JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
    }["log"]!!.jsonArray.map { it.jsonObject }.filter { it["at"]?.jsonPrimitive?.content == at }
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content
    /** Die Abfragen nach den Titeln der Kollektion `name`. */
    private fun asked(name: String) = log("/Items list").filter { it.text("parentId") == id("collection", name) }

    private fun signIn(seerr: Boolean = false) {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        if (seerr) {
            onMain { model().seerr.connect(mock, "demo", "demo") }
            until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        }
        settle()
    }

    /** Oeffnet die Seite eines Titels wie das Antippen seiner Karte. */
    private fun push(kind: String, name: String) {
        screen.runOnUiThread { nav().push(Page.Detail(id(kind, name), name)) }
        settle()
    }
    private fun open(kind: String, name: String) {
        push(kind, name)
        until("Seite von $name") { shows(hasContentDescription("Als gesehen markieren") or hasContentDescription("Mark as watched")) }
        settle()
    }
    private fun back() {
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun shows(m: SemanticsMatcher) = screen.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun texts(n: SemanticsNode): List<String> = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun page() = screen.onAllNodes(hasScrollToIndexAction())[0]
    private fun scrollTo(text: String) { page().performScrollToNode(hasText(text)); settle() }
    /** Kommt der Text auf der Seite vor, auch weiter unten? */
    private fun onPage(text: String) = runCatching { page().performScrollToNode(hasText(text)) }.isSuccess.also { settle(300) }
    private fun heading(name: String) = hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private fun top(text: String) = screen.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNode().positionInRoot.y
    /** Die Titel einer Reihe, soweit sie im Bild sind, von links nach rechts. */
    private fun cards(row: String): List<String> = screen.onAllNodes(hasClickAction() and inRow(row) and !heading(row)).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.x }.map(::name)
    private fun inRow(row: String) = hasAnyAncestor(hasTestTag("titleRow-collection-" + id("collection", row)))
    private fun rowList(row: String) = screen.onNode(hasScrollToIndexAction() and inRow(row))
    /** Die Ueberschriften der Seite von oben nach unten (die Seite dabei bis ans Ende gerollt). */
    private fun headings(): List<String> {
        val seen = LinkedHashSet<String>()
        page().performScrollToIndex(0)
        repeat(12) { i ->
            settle(200)
            seen += screen.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.flatMap(::texts)
            if (runCatching { page().performScrollToIndex(i + 1) }.isFailure) return seen.toList()
        }
        return seen.toList()
    }
    /** Der Titel einer Karte (davor stehen ihre Tags), sonst der vorgelesene Name bzw. der Text. */
    private fun name(n: SemanticsNode): String = n.config.getOrNull(SemanticsActions.OnClick)?.label
        ?: (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + texts(n)).firstOrNull().orEmpty()
    private fun focused(): String = screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let(::name).orEmpty()

    @Test fun filmInVierKollektionen() {
        signIn()
        open("movie", "Iron Meridian")
        val rows = listOf("Abenteuer auf See", "Meridian-Reihe", "Nachtfahrten")
        val shown = headings()
        assertEquals("drei Reihen nach der Besetzung, in der Folge des Servers, vor Aehnlichen: $shown",
            listOf("Besetzung") + rows + listOf("Ähnliche Titel", "Informationen"), shown.filter { it in rows || it in listOf("Besetzung", "Ähnliche Titel", "Informationen", "Northlight-Klassiker") })
        scrollTo("Meridian-Reihe")
        assertEquals("Jahr, ohne den Film selbst", listOf("Echoes of Tomorrow", "Solar Winds"), cards("Meridian-Reihe"))
        assertEquals("eine Serie liegt mit darin", listOf("Crimson Tide Rising", "Harbor Lights"), cards("Abenteuer auf See"))
        shoot("handy")
        val asked = asked("Meridian-Reihe").single()
        assertEquals("21 genuegen: zwanzig und der Titel der Seite", "21", asked.text("limit"))
        assertEquals("ProductionYear,PremiereDate,SortName", asked.text("sortBy"))
        assertTrue("die vierte wird nicht geholt", asked("Northlight-Klassiker").isEmpty())
        val n = screen.onNode(heading("Meridian-Reihe")).fetchSemanticsNode()
        assertEquals("fuer TalkBack Ueberschrift und Knopf", Role.Button, n.config.getOrNull(SemanticsProperties.Role))
        assertTrue(n.config.contains(SemanticsActions.OnClick))
    }

    @Test fun serieUndGrosseKollektion() {
        signIn()
        open("series", "Harbor Lights")
        assertTrue(onPage("Northlight-Klassiker"))
        assertEquals("21", asked("Northlight-Klassiker").single().text("limit"))
        rowList("Northlight-Klassiker").performScrollToIndex(19)
        settle()
        assertTrue("zwanzig Titel, nicht mehr", runCatching { rowList("Northlight-Klassiker").performScrollToIndex(20) }.isFailure)
        assertFalse("die Serie selbst nicht", runCatching { rowList("Northlight-Klassiker").performScrollToNode(hasText("Harbor Lights")) }.isSuccess)
        shoot("serie")
        assertTrue(onPage("Abenteuer auf See"))
        assertEquals(listOf("Crimson Tide Rising", "Iron Meridian"), cards("Abenteuer auf See"))
    }

    @Test fun alleinInDerKollektionUndFolge() {
        signIn()
        open("movie", "Brightwater")
        until("gefragt") { asked("Brightwater").isNotEmpty() }
        settle()
        assertFalse("ohne weitere Titel keine Reihe", shows(heading("Brightwater") and hasClickAction()) || headings().count { it == "Brightwater" } > 1)
        val episode = runBlocking { model().client.value!!.getEpisodes(id("series", "Harbor Lights"), null, limit = 1) }.first()
        screen.runOnUiThread { nav().push(Page.Detail(episode.id, episode.name)) }
        until("Folge") { shows(hasContentDescription("Als gesehen markieren")) }
        settle()
        assertFalse("keine Reihe auf der Seite einer Folge", onPage("Abenteuer auf See"))
    }

    /** Ab Jellyfin 12 hat jede Fassung eine eigene Kennung ("Weiterschauen" oeffnet die zuletzt gespielte), und nur die Hauptfassung nennt ihre Kollektionen. */
    @Test fun andereFassungHatDieselbenReihen() {
        debug("variants?on=1&jellyfin=12")
        signIn()
        val film = id("movie", "Iron Meridian")
        val other = id("version2", film)
        screen.runOnUiThread { nav().push(Page.Detail(other, "Iron Meridian")) }
        until("Seite der Fassung") { shows(hasContentDescription("Als gesehen markieren")) }
        until("ihre Reihen") { onPage("Meridian-Reihe") }
        assertEquals("ohne den Film selbst", listOf("Echoes of Tomorrow", "Solar Winds"), cards("Meridian-Reihe"))
        assertEquals("gefragt erst unter ihr, dann unter der Hauptfassung", listOf(other, film), log("/Items collections").map { it.text("id") })
    }

    /** Der Name fuehrt zur Seite der Kollektion (dieselbe Folge der Titel) und, wenn man von ihr kam, zu ihr zurueck, statt Seiten zu stapeln. */
    @Test fun ueberschriftOeffnetUndGehtZurueck() {
        signIn()
        open("movie", "Iron Meridian")
        scrollTo("Meridian-Reihe")
        screen.onNode(heading("Meridian-Reihe")).performClick()
        until("Seite der Kollektion") { stack().last() == "Meridian-Reihe" && shows(hasContentDescription("Als gesehen markieren")) }
        settle()
        assertTrue(onPage("Titel der Kollektion"))
        assertFalse("keine Reihe einer Kollektion auf der Seite einer Kollektion", onPage("Abenteuer auf See"))
        shoot("seite")
        val titles = asked("Meridian-Reihe").last()
        assertEquals("dieselbe Folge wie die Reihe", "ProductionYear,PremiereDate,SortName", titles.text("sortBy"))
        push("movie", "Echoes of Tomorrow")
        until("Film") { shows(hasContentDescription("Als gesehen markieren")) }
        settle()
        assertEquals(listOf(null, "Iron Meridian", "Meridian-Reihe", "Echoes of Tomorrow"), stack())
        scrollTo("Meridian-Reihe")
        screen.onNode(heading("Meridian-Reihe")).performClick()
        settle()
        assertEquals("zurueck statt noch einmal", listOf(null, "Iron Meridian", "Meridian-Reihe"), stack())
    }

    /** Ein Server vor Jellyfin 12 kennt den Weg nicht (404): keine Reihe, kein Hinweis, und beim naechsten Titel fragt die App wieder. */
    @Test fun aeltererServer() {
        signIn()
        debug("fault?collections=404&count=1")
        open("movie", "Iron Meridian")
        until("gefragt") { log("/Items collections").isNotEmpty() }
        settle()
        assertTrue("die Seite steht", onPage("Ähnliche Titel"))
        assertFalse(onPage("Meridian-Reihe"))
        assertEquals("kein Hinweis", null, ShadowToast.getTextOfLatestToast())
        open("movie", "Solar Winds")
        until("Reihe des naechsten Titels") { onPage("Meridian-Reihe") }
    }

    /** Die Antwort kommt spaet: die Seite steht sofort, am Anfang erscheint die Reihe; wer die Stelle schon sieht, dem rueckt nichts weg. */
    @Test fun verspaeteteAntwort() {
        signIn()
        debug("delay?collections=hold")
        open("movie", "Iron Meridian")
        assertTrue("die Seite wartet nicht", shows(hasText("Besetzung")) || onPage("Besetzung"))
        page().performScrollToIndex(0)
        settle()
        debug("delay?collections=0")
        until("Antwort") { detail.collections.isNotEmpty() }
        settle()
        assertTrue(onPage("Nachtfahrten"))

        back()
        debug("delay?collections=hold")
        open("movie", "Solar Winds")
        scrollTo("Informationen")
        val before = top("Informationen")
        debug("delay?collections=0")
        until("Antwort") { detail.collections.isNotEmpty() }
        settle()
        assertEquals("nichts rueckt", before, top("Informationen"), 1f)
        assertFalse("auch nicht nach dem Rollen", onPage("Meridian-Reihe"))
        // Zurueck von einer Seite darueber: der naechste Besuch
        push("movie", "Velocity")
        back()
        until("beim naechsten Besuch") { onPage("Meridian-Reihe") }
    }

    /** Dieselbe Regel fuer "Empfohlen" (Seerr). */
    @Test fun verspaeteteEmpfehlungen() {
        debug("provider?title=Solar%20Winds&tmdb=603")
        signIn(seerr = true)
        debug("delay?seerr=/movie/603/recommendations")
        open("movie", "Solar Winds")
        scrollTo("Ähnliche Titel")
        assertTrue("die Kollektion steht schon", onPage("Meridian-Reihe"))
        scrollTo("Ähnliche Titel")
        val before = top("Ähnliche Titel")
        debug("delay?seerr=0")
        until("Antwort") { detail.recommended.isNotEmpty() }
        settle()
        assertEquals("nichts rueckt", before, top("Ähnliche Titel"), 1f)
        assertFalse(onPage("Empfohlen"))
        push("movie", "Velocity")
        back()
        until("beim naechsten Besuch") { onPage("Empfohlen") }
        val shown = headings().filter { it in listOf("Meridian-Reihe", "Empfohlen", "Ähnliche Titel") }
        assertEquals(listOf("Meridian-Reihe", "Empfohlen", "Ähnliche Titel"), shown)
    }

    /** Auf einem grossen Bildschirm ist die Stelle von Anfang an zu sehen: am Anfang der Seite erscheint die Reihe trotzdem. */
    @Test @Config(qualifiers = TABLET) fun verspaetetAufDemTablet() {
        signIn()
        debug("delay?collections=hold")
        open("movie", "Iron Meridian")
        assertTrue("die Stelle ist von Anfang an im Bild", shows(hasText("Ähnliche Titel")))
        debug("delay?collections=0")
        until("die Reihe erscheint") { shows(hasText("Meridian-Reihe")) }
        settle()
        shoot("tablet")
    }

    @Test fun erneutVersuchen() {
        debug("provider?title=Iron%20Meridian&tmdb=603")
        signIn(seerr = true)
        debug("fault?items=500&collections=500")
        push("movie", "Iron Meridian")
        until("Fehlerseite") { shows(hasText("Erneut versuchen")) }
        until("auch die Kollektionen scheiterten") { log("/Items collections").isNotEmpty() }
        settle()
        debug("fault?clear=1")
        screen.onNode(hasText("Erneut versuchen")).performClick()
        until("Seite") { shows(hasContentDescription("Als gesehen markieren")) }
        settle()
        until("Kollektion nach dem zweiten Versuch") { onPage("Meridian-Reihe") }
        until("Empfohlen nach dem zweiten Versuch") { onPage("Empfohlen") }
    }

    /** Gesehen an einer Karte: sie zeigt es, die Reihe bleibt, wie sie ist. */
    @Test fun gesehenAnEinerKarte() {
        signIn()
        open("movie", "Iron Meridian")
        scrollTo("Meridian-Reihe")
        val mark = hasContentDescription("Gesehen") and hasAnyAncestor(hasText("Solar Winds") and inRow("Meridian-Reihe"))
        fun marked() = screen.onAllNodes(mark, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
            shows(hasText("Solar Winds") and inRow("Meridian-Reihe") and hasContentDescription("Gesehen"))
        assertFalse(marked())
        val lists = asked("Meridian-Reihe").size
        runBlocking { model().client.value!!.setPlayed(id("movie", "Solar Winds"), true) }
        screen.runOnUiThread { model().itemStateChanged(BaseItem(id("movie", "Solar Winds"), type = "Movie")) }
        until("Haken an der Karte") { marked() }
        assertEquals(listOf("Echoes of Tomorrow", "Solar Winds"), cards("Meridian-Reihe"))
        assertEquals("ohne die Reihe neu zu holen", lists, asked("Meridian-Reihe").size)
    }

    /** Gesehen an der Kollektion selbst gilt fuer alle Titel darin: zurueck auf der Seite des Films ist er gesehen, und seine Reihe zeigt es an ihren Karten. */
    @Test fun gesehenAnDerKollektionUndZurueck() {
        signIn()
        open("movie", "Iron Meridian")
        val film = detail
        scrollTo("Meridian-Reihe")
        screen.onNode(heading("Meridian-Reihe")).performClick()
        until("Seite der Kollektion") { stack().last() == "Meridian-Reihe" && shows(hasContentDescription("Als gesehen markieren")) }
        settle()
        assertFalse(film.played)
        screen.onNode(hasContentDescription("Als gesehen markieren")).performClick()
        until("gespeichert") { runBlocking { model().client.value!!.getItem(id("movie", "Iron Meridian")).userData?.played == true } }
        settle()
        back()
        until("der Film ist gesehen") { film.played }
        until("seine Reihe auch") { film.collections.single { it.name == "Meridian-Reihe" }.items.all { it.userData?.played == true } }
    }

    @Test @Config(qualifiers = PHONE_EN) fun englischMitGrosserSchrift() {
        RuntimeEnvironment.setFontScale(1.25f)
        try {
            signIn()
            open("movie", "Iron Meridian")
            until("Reihe") { onPage("Meridian-Reihe") }
            shoot("englisch-125")
        } finally { RuntimeEnvironment.setFontScale(1f) }
    }

    private val play = hasContentDescription("Abspielen: Harbor Lights") and hasClickAction()
    private val searching = play and hasStateDescription("Wird geladen")

    /** Die Seite einer Kollektion, deren erster ungesehener Titel eine Serie ist: "Abspielen" sucht erst ihre Folge. */
    private fun openWithSeries() {
        signIn()
        runBlocking { model().client.value!!.setPlayed(id("movie", "Crimson Tide Rising"), true) }
        open("collection", "Abenteuer auf See")
        until("Abspielen nennt die Serie") { shows(play) }
    }

    /** "Abspielen" einer solchen Kollektion: die naechste Folge der Serie; laesst sie sich nicht finden, ein Hinweis statt eines Players. */
    @Test fun abspielenStartetDieFolgeDerSerie() {
        openWithSeries()
        val c = model().client.value!!
        debug("fault?lists=500&seasons=500")
        screen.onNode(play).performClick()
        until("Hinweis") { ShadowToast.getTextOfLatestToast()?.startsWith("Die Wiedergabe konnte nicht gestartet werden.") == true }
        settle()
        assertFalse("kein Player", PlaybackHost.isActive)
        assertEquals(null, shadowOf(screen.activity).nextStartedActivity)
        debug("fault?clear=1")
        screen.onNode(play).performClick()
        until("Player") { PlaybackHost.isActive }
        val first: BaseItem = runBlocking { c.getNextUp(1, id("series", "Harbor Lights")).first() }
        assertEquals("die naechste Folge", first.id, knownItem())
    }

    /** Getippt und das Handy gleich quer genommen: der Knopf sucht weiter, und der Player geht in dem Fenster auf, das dann da ist. */
    @Test fun drehenWaehrendDerSuche() {
        openWithSeries()
        debug("delay?lists=hold")
        screen.onNode(play).performClick()
        until("der Knopf sucht") { shows(searching) }
        screen.activityRule.scenario.recreate()
        until("und nach dem Drehen weiter") { shows(searching) }
        assertFalse(PlaybackHost.isActive)
        debug("delay?lists=0")
        until("Player") { PlaybackHost.isActive }
        assertEquals("im neuen Fenster", PlayerActivity::class.java.name, shadowOf(screen.activity).nextStartedActivity?.component?.className)
    }

    /** Getippt, dann die App verlassen: aus dem Hintergrund geht kein Player auf; zurueck in der App laesst sich wieder abspielen. */
    @Test fun appVerlassenWaehrendDerSuche() {
        openWithSeries()
        debug("delay?lists=hold")
        screen.onNode(play).performClick()
        settle(300)
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        debug("delay?lists=0")
        repeat(20) { Thread.sleep(150); main.idle() }
        assertFalse("kein Start aus dem Hintergrund", PlaybackHost.isActive)
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        until("wieder bereit") { shows(play) && !shows(searching) }
        assertFalse("auch nicht bei der Rueckkehr", PlaybackHost.isActive)
        screen.onNode(play).performClick()
        until("Player") { PlaybackHost.isActive }
    }

    private fun knownItem(): String {
        val run = PlaybackHost::class.java.getDeclaredField("active").apply { isAccessible = true }.get(PlaybackHost)!!
        val item = run.javaClass.getMethod("getKnown").apply { isAccessible = true }.invoke(run) as BaseItem
        return item.id
    }

    private fun onPlay() = focused().let { it.startsWith("Abspielen") || it.startsWith("Fortsetzen") }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(500)
    }
    private fun keyUntil(k: Key, what: String, ok: () -> Boolean) {
        val path = mutableListOf(focused())
        repeat(8) { if (!ok()) { key(k); path += focused() } }
        if (!ok()) shoot("fehler")
        assertTrue("$what: $path", ok())
    }

    /** Fernseher: Besetzung, Ueberschrift, Karten, naechste Reihe und zurueck; aus Titel und Kollektion zurueck liegt der Fokus, wo er war. */
    @Test @Config(qualifiers = TV) fun fernbedienung() {
        signIn()
        open("movie", "Iron Meridian")
        until("Abspielen hat den Fokus") { onPlay() }
        key(Key.DirectionDown)
        assertEquals("in der Besetzung (Initialen von Mara Ellison)", "ME", focused())
        repeat(5) { key(Key.DirectionRight) } // weit rechts: nach unten trotzdem zuerst auf die Ueberschrift
        key(Key.DirectionDown)
        assertEquals("Ueberschrift der ersten Kollektion", "Abenteuer auf See", focused())
        shoot("tv-ueberschrift")
        key(Key.DirectionDown)
        assertEquals("Crimson Tide Rising", focused())
        key(Key.DirectionRight)
        assertEquals("Harbor Lights", focused())
        shoot("tv-karte")
        key(Key.DirectionUp)
        assertEquals("von jeder Karte auf die Ueberschrift", "Abenteuer auf See", focused())
        key(Key.DirectionDown)
        assertEquals("zurueck auf die Karte von vorhin", "Harbor Lights", focused())
        key(Key.DirectionDown)
        assertEquals("naechste Reihe", "Meridian-Reihe", focused())
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        assertEquals("dritte Reihe", "Nachtfahrten", focused())
        key(Key.DirectionUp)
        assertEquals("Echoes of Tomorrow", focused())

        // Derselbe Titel steht auch in "Aehnliche Titel": zurueck liegt der Fokus trotzdem auf dieser Karte
        key(Key.DirectionCenter)
        until("Seite der Karte") { stack().last() == "Echoes of Tomorrow" && onPlay() }
        back()
        until("wieder auf der Karte") { focused() == "Echoes of Tomorrow" }
        assertTrue("in derselben Reihe", shows(isFocused() and inRow("Meridian-Reihe")))
        key(Key.DirectionUp)
        key(Key.DirectionCenter)
        until("Seite der Kollektion") { stack().last() == "Meridian-Reihe" && onPlay() }
        shoot("tv-seite")
        back()
        until("wieder auf der Ueberschrift") { focused() == "Meridian-Reihe" }
        keyUntil(Key.DirectionUp, "nach oben bis Abspielen") { onPlay() }
    }

    /** Fernseher, breite Reihe: auch von weit rechts fuehrt der Weg in beide Richtungen ueber die Ueberschrift. */
    @Test @Config(qualifiers = TV) fun ueberschriftAuchVonWeitRechts() {
        signIn()
        open("movie", "Velocity")
        until("Abspielen hat den Fokus") { onPlay() }
        key(Key.DirectionDown)
        repeat(5) { key(Key.DirectionRight) }
        assertEquals("letzte Person", "EF", focused())
        key(Key.DirectionDown)
        assertEquals("Northlight-Klassiker", focused())
        key(Key.DirectionDown)
        repeat(8) { key(Key.DirectionRight) }
        val card = focused()
        key(Key.DirectionUp)
        assertEquals("von $card nach oben", "Northlight-Klassiker", focused())
        key(Key.DirectionDown)
        assertEquals(card, focused())
    }

    /** Fernseher: die Antwort kommt, waehrend der Fokus unter der Stelle liegt: er bleibt, wo er ist, auch bei der Rueckkehr mit der neuen Reihe. */
    @Test @Config(qualifiers = TV) fun fernseherSpaeteReihe() {
        signIn()
        debug("delay?collections=hold")
        open("movie", "Solar Winds")
        until("Abspielen hat den Fokus") { onPlay() }
        val inSimilar = isFocused() and hasAnyAncestor(hasTestTag("titleRow-similar"))
        keyUntil(Key.DirectionDown, "bis in die aehnlichen Titel") { shows(inSimilar) }
        val card = focused()
        val at = screen.onNode(isFocused()).fetchSemanticsNode().positionInRoot
        debug("delay?collections=0")
        until("Antwort") { detail.collections.isNotEmpty() }
        settle()
        assertEquals(card, focused())
        assertEquals("nichts rueckt", at, screen.onNode(isFocused()).fetchSemanticsNode().positionInRoot)
        key(Key.DirectionCenter)
        until("Seite der Karte") { stack().last() == card && onPlay() }
        back()
        until("wieder auf der Karte: $card") { shows(inSimilar) && focused() == card }
        assertEquals("an derselben Stelle", at.y, screen.onNode(isFocused()).fetchSemanticsNode().positionInRoot.y, 2f)
        shoot("tv-spaet")
        key(Key.DirectionUp)
        assertTrue("die neue Reihe liegt darueber: '${focused()}'", shows(isFocused() and inRow("Northlight-Klassiker")))
    }
}
