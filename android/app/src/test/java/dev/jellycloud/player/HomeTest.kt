package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.home.HomeStore
import dev.jellycloud.player.ui.home.heroMeta
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import org.robolectric.shadows.ShadowToast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Startseite (K5) gegen den Testserver: Reihen in der Standardfolge, Banner, Anordnung je Profil ohne Neuladen, ein geaenderter Eintrag wird
 * einzeln ersetzt. Der Testserver liefert Bilder als SVG: die Karten zeigen den Platzhalter mit Namen. Bildaufnahmen start-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class HomeTest {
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

    @Test fun startseite() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        Thread.sleep(1500)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start.png")
        // Weiterschauen ausblenden: die Reihe geht ohne Neuladen weg
        val profile = model().account.value!!.id
        onMain { model().settings.update { it.copy(homeRowsByProfile = mapOf(profile to HomeRowSetup(hidden = listOf(HomeRows.CONTINUE)))) } }
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Weiterschauen").fetchSemanticsNodes().isEmpty() }
        // Editor "Startseite anpassen" ueber Profilmenue und Einstellungen
        screen.onNode(androidx.compose.ui.test.hasContentDescription("Profil", substring = true)).performClick()
        waitText("Einstellungen")
        screen.onNode(androidx.compose.ui.test.hasText("Einstellungen")).performClick()
        waitText("Banner, Reihen und Top 10")
        screen.onNode(androidx.compose.ui.test.hasText("Startseite") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Folien im Banner")
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-anpassen.png")
    }


    /** Index des Knotens mit `tag`, der ganz im Bild steht (das Banner legt die Nachbarfolien links und rechts daneben). */
    private fun shownIndex(tag: String): Int {
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        return screen.onAllNodesWithTag(tag).fetchSemanticsNodes().indexOfFirst { val b = it.boundsInRoot; b.width > 0f && b.left >= -1f && b.right <= width + 1f }
    }

    private fun filledHearts() = screen.onAllNodes(hasTestTag("heroFavorite") and hasContentDescription("Favorit entfernen")).fetchSemanticsNodes().size

    /**
     * Banner seit Apple Build 111/112 (P2): kein Knopf "Details", das Herz neben "Abspielen" setzt den Favoriten sofort und beim Server, ein Tipp auf
     * die Folie oeffnet die Seite des Titels. Bildaufnahme start-banner.png.
     */
    @Test fun banner() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitUntil(20_000) { shownIndex("heroFavorite") >= 0 }
        Thread.sleep(1500)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-banner.png")
        assertTrue("kein Details-Knopf", screen.onAllNodes(hasText("Details") and hasClickAction()).fetchSemanticsNodes().isEmpty())

        val c = model().client.value!!
        val before = runBlocking { c.getFavorites(200).map { it.id }.toSet() }
        val filled = filledHearts()
        screen.onAllNodesWithTag("heroFavorite")[shownIndex("heroFavorite")].performClick()
        // Sofort gefuellt, dann beim Server
        screen.waitUntil(5_000) { filledHearts() > filled }
        var added = emptySet<String>()
        screen.waitUntil(10_000) { added = runBlocking { c.getFavorites(200).map { it.id }.toSet() } - before; added.size == 1 }
        // Noch einmal: der Favorit geht wieder heraus, beim Knopf und beim Server
        Thread.sleep(800)
        screen.waitForIdle()
        val heart = screen.onAllNodesWithTag("heroFavorite")[shownIndex("heroFavorite")]
        heart.assert(hasContentDescription("Favorit entfernen"))
        heart.performClick()
        screen.waitUntil(5_000) { filledHearts() == filled }
        screen.waitUntil(10_000) { runBlocking { c.getFavorites(200).map { it.id }.toSet() } == before }

        // Die ganze Folie oeffnet die Seite des Titels
        screen.onAllNodesWithTag("heroSlide")[shownIndex("heroSlide")].performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasContentDescription("Zurück")).fetchSemanticsNodes().isNotEmpty() }
    }

    private val http = OkHttpClient()
    private fun debug(query: String) = http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/$query").post("".toRequestBody()).build()).execute().close()
    /** Wie oft die Startseite seit dem Start des Testservers geladen hat. */
    private fun homeLoads(): Int = http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/state").build()).execute()
        .use { Regex("\"resumeReads\":(\\d+)").find(it.body?.string().orEmpty())!!.groupValues[1].toInt() }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitUntil(20_000) { shownIndex("heroSlide") >= 0 }
    }
    private fun tab(name: String) = screen.onNode(hasContentDescription(name) and hasClickAction()).performClick()
    /** Titel der Folie, die ganz im Bild steht. */
    private fun shownTitle(): String =
        screen.onAllNodesWithTag("heroSlide")[shownIndex("heroSlide")].fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    /**
     * Das Herz im Banner und gleich weiter in einen anderen Reiter, bevor der Server antwortet: die Aenderung laeuft zu Ende, bei der Rueckkehr ist das Herz
     * gefuellt; nimmt der Server sie nicht an, sagt es ein Hinweis. Bis 1.2.127 brach sie mit dem Banner ab, stumm.
     */
    @Test fun herzUndGleichWeiter() {
        debug("reset?all=1")
        signIn()
        val slide = hasTestTag("heroSlide") and hasText(shownTitle())
        fun filled() = screen.onAllNodes(hasTestTag("heroFavorite") and hasContentDescription("Favorit entfernen") and hasAnyAncestor(slide)).fetchSemanticsNodes().isNotEmpty()
        /** Tippt auf das Herz und wechselt den Reiter; erst danach antwortet der Server. */
        fun tapAndLeave() {
            debug("delay?favorites=hold")
            val before = filled()
            screen.onAllNodesWithTag("heroFavorite")[shownIndex("heroFavorite")].performClick()
            screen.waitUntil(5_000) { filled() != before }
            tab("Filme")
            screen.waitUntil(5_000) { screen.onAllNodesWithTag("heroSlide").fetchSemanticsNodes().isEmpty() }
            debug("delay?favorites=0")
        }
        try {
            assertTrue("noch kein Favorit", !filled())
            tapAndLeave()
            tab("Start")
            screen.waitUntil(10_000) { filled() }

            debug("fault?favorites=500&count=1")
            tapAndLeave()
            screen.waitUntil(10_000) {
                shadowOf(Looper.getMainLooper()).idle()
                ShadowToast.getTextOfLatestToast().orEmpty().startsWith("Der Favorit wurde nicht gespeichert.")
            }
            tab("Start")
            screen.waitUntil(10_000) { filled() }
        } finally {
            debug("fault?clear=1")
            debug("reset?all=1")
        }
    }

    /**
     * Heruntergezogen, und der Server antwortet nicht: der Grund steht kurz in der Kapsel ueber der Reiterleiste, die Reihen bleiben (bis 1.2.127 verschwand
     * nur der Kreisel). Stilles Nachladen bleibt still.
     */
    @Test fun herunterziehenOhneAntwort() {
        signIn()
        fun notice() = screen.onAllNodesWithTag("retryNotice").fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsProperties.ContentDescription)?.first()
        try {
            debug("fault?lists=503")
            val loads = homeLoads()
            screen.runOnUiThread { model().refreshAll() }
            screen.waitUntil(10_000) { screen.waitForIdle(); homeLoads() > loads }
            repeat(10) { Thread.sleep(80); screen.mainClock.advanceTimeBy(80); screen.waitForIdle() }
            assertEquals("still nachgeladen", null, notice())

            screen.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipe(Offset(centerX, height * 0.3f), Offset(centerX, height * 0.8f), 400) }
            screen.waitUntil(10_000) { notice() != null }
            assertEquals("Server antwortet nicht", notice())
            assertTrue("das Banner steht noch", shownIndex("heroSlide") >= 0)
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-ziehen-ohne-antwort.png")
        } finally {
            debug("fault?clear=1")
        }
    }

    /** Weniger Folien (Nachladen, "Folien im Banner"): das Banner bleibt bei dem Titel, den es zeigt, und blaettert von dort weiter. */
    @Test fun bannerMitWenigerFolien() {
        signIn()
        fun next(): String {
            screen.onAllNodesWithTag("heroSlide")[shownIndex("heroSlide")].performTouchInput { swipeLeft() }
            screen.mainClock.advanceTimeBy(1_000)
            screen.waitUntil(5_000) { shownIndex("heroSlide") >= 0 }
            return shownTitle()
        }
        val first = shownTitle()
        val second = next()
        assertNotEquals(first, second)
        onMain { model().settings.update { it.copy(heroSlides = 2) } }
        screen.waitUntil(5_000) { screen.waitForIdle(); model().prefs.value.heroSlides == 2 }
        screen.mainClock.advanceTimeBy(500)
        screen.waitForIdle()
        assertEquals("derselbe Titel", second, shownTitle())
        assertEquals("weiter von vorn: nur noch zwei Folien", listOf(first, second), listOf(next(), next()))
    }

    private suspend fun client(): JellyfinClient {
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "home-test")
        val auth = c0.authenticateByName("demo", "demo")
        return c0.withSession(auth.accessToken, auth.user.id)
    }

    /**
     * Nennt Jellyfin statt der Serie ihre neue Staffel oder Folge (`HomeRows.bannerItems`, 1.2.122), steht im Banner trotzdem die Serie mit Angaben,
     * "Fortsetzen" und Herz; ihre Karte nennt Serie und Staffel und oeffnet die Serie mit dieser Staffel. Bildaufnahme start-banner-staffel.png.
     */
    @Test fun neueStaffelUndFolge() {
        val http = OkHttpClient()
        fun parts(on: Int) = http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/latest?parts=$on").post("".toRequestBody()).build()).execute().close()
        parts(1)
        try {
            val season = runBlocking {
                val c = client()
                val store = HomeStore()
                store.load(c, { AppPrefs() }, "p")
                val new = store.rows.first { it.libraryKind == "tvshows" }.items
                assertEquals(listOf("Season", "Episode", "Series"), new.take(3).map { it.type })
                fun shows() = store.slides.map { it.item }.filter { !it.isMovie }
                assertEquals("Reihenfolge der Neuzugaenge", new.take(3).map { it.seriesId ?: it.id }, shows().take(3).map { it.id })
                assertTrue("nur Serien mit Angaben: ${shows().map(::heroMeta)}", shows().all { it.isSeries && it.productionYear != null && it.communityRating != null })
                // Die angefangene Folge kommt aus den Reihen; ein geaenderter Stand der Serie bleibt auch beim Neuordnen
                assertTrue(store.seriesTargets[shows().first().id]?.resumeSeconds != null)
                val id = shows()[1].id
                c.setFavorite(id, true)
                store.refreshItem(c, id)
                store.arrange(AppPrefs(), "p")
                assertEquals(true, shows()[1].userData?.isFavorite)
                c.setFavorite(id, false)
                new.first()
            }
            screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            // Die Folie der Serie, deren neue Staffel der Server nennt (das Banner blaettert von selbst bis zu ihr)
            val slide = hasTestTag("heroSlide") and hasText(season.seriesName!!)
            screen.waitUntil(20_000) { shownIndex("heroSlide") >= 0 }
            fun shows() = shownIndex("heroSlide").let { it >= 0 && slide.matches(screen.onAllNodesWithTag("heroSlide")[it].fetchSemanticsNode()) }
            for (step in 0 until 70) if (shows()) break else screen.mainClock.advanceTimeBy(1_000)
            assertTrue("Folie der Serie ${season.seriesName}", shows())
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-banner-staffel.png")
            screen.onAllNodes(hasText("Fortsetzen") and hasClickAction() and hasAnyAncestor(slide)).onFirst().assertExists()
            screen.onAllNodes(hasTestTag("heroFavorite") and hasAnyAncestor(slide)).onFirst().assertExists()
            // Die Karte der Staffel oeffnet die Serie mit dieser Staffel
            val card = hasText(season.seriesName!!) and hasText(season.name!!) and hasClickAction()
            screen.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(card)
            screen.onNode(card).performClick()
            screen.waitUntil(20_000) { screen.onAllNodes(hasText(season.name!!) and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            parts(0)
        }
    }

    /** Der letzte Favorit nimmt seine Reihe mit, der erste bringt sie an ihren Platz (bis 1.2.127 blieb die Ueberschrift allein stehen bzw. fehlte die Reihe). */
    @Test fun favoritenReiheGehtUndKommt() = runBlocking {
        val c = client()
        val before = c.getFavorites(200).map { it.id }
        val movie = HomeStore().apply { load(c, { AppPrefs() }, "p") }.rows.first { it.id.startsWith("latest:") }.items.first { it.isMovie }.id
        try {
            c.setFavorite(movie, true)
            val store = HomeStore()
            store.load(c, { AppPrefs() }, "p")
            val order = store.rows.map { it.id }
            assertTrue("Reihe da: $order", HomeRows.FAVORITES in order)
            for (id in (before + movie).distinct()) { c.setFavorite(id, false); store.refreshItem(c, id) }
            assertEquals("ohne Favoriten keine Reihe", order - HomeRows.FAVORITES, store.rows.map { it.id })
            c.setFavorite(movie, true)
            store.refreshItem(c, movie)
            assertEquals("an ihrem Platz", order, store.rows.map { it.id })
            assertEquals(listOf(movie), store.rows.first { it.id == HomeRows.FAVORITES }.items.map { it.id })
        } finally {
            c.setFavorite(movie, movie in before)
            for (id in before) c.setFavorite(id, true)
        }
    }

    @Test fun ladenOrdnenUndEinzelnErsetzen() = runBlocking {
        val c = client()
        val store = HomeStore()
        store.load(c, { AppPrefs() }, "p")
        assertTrue(store.hasLoaded)
        val ids = store.rows.map { it.id }
        assertEquals("Weiterschauen und Als Naechstes oben", HomeRows.CONTINUE, ids.first())
        assertTrue(ids.any { it.startsWith("latest:") })
        assertTrue("Banner mit Neuem", store.slides.isNotEmpty())
        assertTrue(store.slides.size <= 6)
        // Anordnung nach dem Profil, ohne Anfrage
        store.arrange(AppPrefs(homeRowsByProfile = mapOf("p" to HomeRowSetup(order = listOf(ids.last(), HomeRows.CONTINUE)))), "p")
        assertEquals(ids.last(), store.rows.first().id)
        store.arrange(AppPrefs(homeHero = false), "p")
        assertTrue(store.slides.isEmpty())
        // Favorit gesetzt: einzeln ersetzt, die Favoriten-Reihe bekommt ihn
        val movie = store.rows.first { it.id.startsWith("latest:") }.items.first { it.isMovie }
        c.setFavorite(movie.id, true)
        store.refreshItem(c, movie.id)
        assertTrue(store.rows.first { it.id == HomeRows.FAVORITES }.items.any { it.id == movie.id })
        c.setFavorite(movie.id, false)
        store.refreshItem(c, movie.id)
        assertTrue(store.rows.firstOrNull { it.id == HomeRows.FAVORITES }?.items.orEmpty().none { it.id == movie.id })
    }

    /**
     * Eine Serie ist als gesehen markiert: sie verlaesst "Als Nächstes" und "Weiterschauen" sofort, und "Abspielen" im Banner startet nicht mehr ihre alte Folge.
     * Bis 1.2.128 blieb beides bis zum naechsten Nachladen stehen. Kommen die beiden Reihen nicht, bleiben die bisherigen.
     */
    @Test fun gesehenAnDerSerieAendertDieReihen() = runBlocking {
        debug("reset?all=1")
        try {
            val c = client()
            val store = HomeStore()
            store.load(c, { AppPrefs() }, "p")
            val series = store.rows.first { it.id == HomeRows.NEXT_UP }.items.first { it.seriesName == "Starfall Station" }.seriesId!!
            fun of(row: String) = store.rows.firstOrNull { it.id == row }?.items.orEmpty().count { it.seriesId == series }
            assertEquals(listOf(1, 1), listOf(of(HomeRows.NEXT_UP), of(HomeRows.CONTINUE)))
            assertTrue(series in store.seriesTargets)
            val rest = store.rows.first { it.id == HomeRows.NEXT_UP }.items.map { it.id }.drop(1)

            c.setPlayed(series, true)
            debug("fault?lists=503")
            store.refreshItem(c, series)
            assertEquals("ohne Antwort bleiben sie", listOf(1, 1), listOf(of(HomeRows.NEXT_UP), of(HomeRows.CONTINUE)))
            debug("fault?clear=1")
            store.refreshItem(c, series)
            assertEquals(listOf(0, 0), listOf(of(HomeRows.NEXT_UP), of(HomeRows.CONTINUE)))
            assertEquals("die uebrigen bleiben", rest, store.rows.first { it.id == HomeRows.NEXT_UP }.items.map { it.id }.take(rest.size))
            assertTrue("kein altes Ziel", series !in store.seriesTargets)

            // Wieder ungesehen: sie kommt zurueck, mit der ersten Folge
            c.setPlayed(series, false)
            store.refreshItem(c, series)
            assertEquals(listOf(1, 1), store.seriesTargets[series].let { listOf(it?.parentIndexNumber, it?.indexNumber) })
        } finally {
            debug("fault?clear=1")
            debug("reset?all=1")
        }
    }

    /**
     * Was sich aendert, waehrend die Startseite neu laedt, gilt auch danach: ein Film als gesehen markiert, ein anderer angehalten. "Weiterschauen" hatte der
     * Server schon vorher genannt; bis 1.2.128 stand am Ende wieder dieser Stand da, und der Kurzbefehl am App-Symbol zeigte auf den gesehenen Film.
     */
    @Test fun aenderungWaehrendDesLadensBleibt() = runBlocking {
        debug("reset?all=1")
        val resumeRead = CountDownLatch(1)
        val go = CountDownLatch(1)
        // Reicht an den Testserver weiter; was er zu den Neuzugaengen sagt, kommt erst, wenn der Test es freigibt
        val slow = MockWebServer()
        slow.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val ask = Request.Builder().url(mock.trimEnd('/') + request.path).header("Authorization", request.getHeader("Authorization").orEmpty()).build()
                val answer = http.newCall(ask).execute().use { MockResponse().setHeader("Content-Type", "application/json").setBody(it.body!!.string()) }
                if ("/Items/Latest" in request.path!!) go.await(20, TimeUnit.SECONDS)
                if ("/UserItems/Resume" in request.path!!) resumeRead.countDown()
                return answer
            }
        }
        try {
            val c = client()
            val store = HomeStore()
            var quickAction: String? = null
            store.onResume = { item, _ -> quickAction = item?.id }
            fun continued() = store.rows.first { it.id == HomeRows.CONTINUE }.items.map { it.id }
            store.load(c, { AppPrefs() }, "p")
            val before = continued()
            assertEquals(before.first(), quickAction)
            val stopped = store.rows.first { it.id.startsWith("latest:") }.items.first { it.isMovie && it.id !in before }

            val loading = launch { store.load(JellyfinClient("http://127.0.0.1:${slow.port}", c.token, c.userId, c.deviceId), { AppPrefs() }, "p") }
            assertTrue(withContext(Dispatchers.IO) { resumeRead.await(20, TimeUnit.SECONDS) })
            c.setPlayed(before.first(), true)
            store.refreshItem(c, before.first())
            store.applyLocalStop(stopped, 120.0)
            val after = listOf(stopped.id) + before.drop(1)
            assertEquals("sofort", after to true, continued() to store.isLoading)
            go.countDown()
            loading.join()
            assertEquals("auch danach", after, continued())
            assertEquals("Kurzbefehl", stopped.id, quickAction)
        } finally {
            go.countDown()
            slow.shutdown()
            debug("reset?all=1")
        }
    }

    /** Neu geladen, und nur die Serien hinter neuen Staffeln und Folgen kommen nicht: sie bleiben im Banner (bis 1.2.128 baute es sich ohne sie neu auf). */
    @Test fun bannerBehaeltSeineSerien() = runBlocking {
        debug("latest?parts=1")
        try {
            val c = client()
            val store = HomeStore()
            store.load(c, { AppPrefs() }, "p")
            val slides = store.slides.map { it.id }
            assertTrue(store.slides.count { it.item.isSeries } >= 2)
            debug("fault?items=503")
            store.load(c, { AppPrefs() }, "p")
            assertEquals(slides, store.slides.map { it.id })
        } finally {
            debug("fault?clear=1")
            debug("latest?parts=0")
        }
    }
}
