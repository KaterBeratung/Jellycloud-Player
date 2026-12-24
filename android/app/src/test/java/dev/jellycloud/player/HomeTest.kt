package dev.jellycloud.player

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
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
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
        runBlocking { model().settings.update { it.copy(homeRowsByProfile = mapOf(profile to HomeRowSetup(hidden = listOf(HomeRows.CONTINUE)))) } }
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
                store.load(c, AppPrefs(), "p")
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

    @Test fun ladenOrdnenUndEinzelnErsetzen() = runBlocking {
        val c = client()
        val store = HomeStore()
        store.load(c, AppPrefs(), "p")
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
}
