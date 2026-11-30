package dev.jellycloud.player

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/** Startseite mit Seerr (K12): Top 10 aus der eigenen Mediathek in der Reihenfolge der Trends, Filme im Trend; ohne Seerr fehlen sie. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1600dp-port-night-xxhdpi")
class HomeSeerrTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 30_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()

    @Test fun topZehnUndTrend() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        // Ohne Seerr keine Seerr-Reihen, kein Hinweis
        assert(gone("Top 10 Filme") && gone("Filme im Trend"))
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        waitText("Top 10 Filme")
        waitText("Im Trend diese Woche")
        screen.mainClock.advanceTimeBy(1500)
        screen.waitForIdle()
        screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasText("Top 10 Filme"))
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-top10.png")
        screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasText("Filme im Trend"))
        waitText("Filme im Trend")
    }
}
