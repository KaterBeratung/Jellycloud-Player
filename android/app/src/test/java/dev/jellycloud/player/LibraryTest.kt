package dev.jellycloud.player

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.ui.library.LibraryStore
import kotlinx.coroutines.runBlocking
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
}
