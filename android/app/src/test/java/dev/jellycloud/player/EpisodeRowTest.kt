package dev.jellycloud.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.security.MessageDigest

/**
 * Zeile einer Folge auf der Seite einer Serie (Apple 145.1, Plan-Apple-B147 U5): langes Druecken oeffnet das Menue ueberall auf der Zeile, auch am
 * Rand, im Abstand zwischen Bild und Text und auf dem Bild; ein Tipp neben dem Bild oeffnet die Folge, das Bild spielt. Bis 1.2.101 nahm nur der
 * Text Tipp und langes Druecken an. Bilder folge-zeile-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi") // hoch genug, dass die ersten Folgen ohne Rollen dastehen
class EpisodeRowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun settle(ms: Long = 600) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url(mock.trimEnd('/') + path).post("".toRequestBody()).build()).execute().close()
    private fun dp(value: Int) = value * screen.density.density
    private fun row() = screen.onAllNodes(hasTestTag("episodeRow"))[0]
    private fun menu() = screen.onAllNodes(isPopup()).fetchSemanticsNodes().isNotEmpty()

    @Test fun zeileIstEinZiel() {
        signIn()
        screen.onNode(hasContentDescription("Serien")).performClick()
        screen.waitForText("The Winter Archive")
        screen.onNode(hasText("The Winter Archive") and hasClickAction()).performClick()
        screen.waitForText("Episode 1:")
        settle()

        // Fuer die Bedienungshilfen: die Zeile oeffnet die Folge, das Bild spielt; beide sind Knoepfe mit Namen und kennen das Menue
        val line = row().fetchSemanticsNode()
        assertEquals("Folge öffnen", line.config[SemanticsActions.OnClick].label)
        assertEquals("Mehr", line.config[SemanticsActions.OnLongClick].label)
        assertEquals(Role.Button, line.config.getOrNull(SemanticsProperties.Role))
        val title = line.config[SemanticsProperties.Text].first().text
        val image = screen.onAllNodes(hasAnyAncestor(hasTestTag("episodeRow")) and hasClickAction())[0].fetchSemanticsNode()
        assertEquals("Abspielen", image.config[SemanticsActions.OnClick].label)
        assertTrue("das Bild nennt seine Folge: $title", title.startsWith("1. Episode 1:"))
        assertEquals(listOf("$title abspielen"), image.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNotNull("auch auf dem Bild oeffnet langes Druecken das Menue", image.config.getOrNull(SemanticsActions.OnLongClick))
        assertTrue("das Bild liegt in der Zeile", image.size.width < line.size.width && image.size.height < line.size.height)

        // Langes Druecken an vier Stellen der Zeile; "Favorit" schliesst das Menue (viermal: der Stand der Folge ist danach wie zuvor)
        val width = line.size.width.toFloat()
        val places = listOf("am linken Rand" to 3f, "im Abstand zwischen Bild und Text" to dp(10 + 150 + 6), "auf dem Bild" to dp(10 + 75), "am rechten Rand" to width - 3f)
        places.forEachIndexed { i, (where, x) ->
            row().performTouchInput { longClick(Offset(x, centerY)) }
            try {
                screen.waitUntil(5_000) { menu() }
            } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("kein Menue nach langem Druecken $where", e)
            }
            settle()
            if (i == 0) screen.onRoot().captureRoboImage("build/outputs/roborazzi/folge-zeile-menue.png")
            screen.onNode(hasText("Favorit", substring = true) and hasAnyAncestor(isPopup())).performClick()
            screen.waitUntil(5_000) { !menu() }
            settle()
        }

        // Gedrueckt: die Welle fuellt die Zeile in ihrer Rundung (abgebrochen, damit nichts aufgeht)
        row().performTouchInput { down(Offset(width - 40f, centerY)) }
        screen.mainClock.advanceTimeBy(250)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/folge-zeile-druck.png")
        row().performTouchInput { cancel() }
        settle()

        // Ein Tipp am Rand oeffnet die Folge
        row().performTouchInput { click(Offset(3f, centerY)) }
        screen.waitForText("S1 · E1")
    }

    /** Ein Fortschritt nur als Balken war fuer TalkBack bis 1.2.128 nicht da; jetzt nennt ihn der Balken selbst, einmal, wie der Haken "Gesehen". */
    @Test fun fortschrittWirdGenannt() = spokenProgress()

    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fortschrittWirdGenanntFernseher() = spokenProgress()

    private fun spokenProgress() {
        debug("/__debug/reset?all=1")
        signIn()
        val series = MessageDigest.getInstance("MD5").digest("series:Starfall Station".toByteArray()).joinToString("") { "%02x".format(it) }
        screen.runOnUiThread { ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Detail(series)) }
        // Vorbelegt: Folge 1 bis 3 gesehen, Folge 4 zur Haelfte
        assertEquals(listOf("3. Episode 3: Silent Signal abspielen", "Gesehen"), spokenAtImage("3. Episode 3: Silent Signal"))
        assertEquals(listOf("4. Episode 4: The Return abspielen", "50 Prozent gesehen"), spokenAtImage("4. Episode 4: The Return"))
        assertEquals(listOf("5. Episode 5: Undertow abspielen"), spokenAtImage("5. Episode 5: Undertow"))
    }

    /** Alles, was TalkBack am Bild der Folge vorliest; die Liste rollt hin (unter der Seite liegt noch die Startseite mit ihren Listen). */
    private fun spokenAtImage(title: String): List<String> {
        val image = hasContentDescription("$title abspielen") and hasClickAction()
        fun found() = screen.onAllNodes(image).fetchSemanticsNodes().firstOrNull()
        screen.waitUntil(20_000) {
            settle(100)
            val lists = screen.onAllNodes(hasScrollToIndexAction())
            for (i in lists.fetchSemanticsNodes().indices) if (found() == null) runCatching { lists[i].performScrollToNode(image) }
            found() != null
        }
        settle()
        return found()!!.config[SemanticsProperties.ContentDescription]
    }
}