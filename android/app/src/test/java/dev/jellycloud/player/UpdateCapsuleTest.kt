package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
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
import java.time.Duration
import kotlin.math.abs

private const val TELEVISION = "de-rDE-w960dp-h540dp-land-television-night-xhdpi"

/**
 * Gefundenes Update oben rechts (`UpdateCapsule`, Wunsch des Nutzers vom 25.12.2026): Handy in der Kopfzeile der Startseite links neben dem Profil,
 * Fernseher am rechten Ende der oberen Leiste. "Update verfügbar" und die Version, ohne Platz nur das Symbol; ein Druck fuehrt dorthin, wo es
 * geladen wird. Bilder update-kapsel-*, tv-update-kapsel*.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class UpdateCapsuleTest {
    private val temp = TemporaryFolder()
    private val source = UpdateSource()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            useTestAccounts(temp.root)
            AppModel.castHere = { true } // das Symbol zum Uebertragen steht auf den meisten Handys daneben
        }
    }).around(source).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Die Fassung fuer Google Play sucht nicht selbst nach Updates", BuildConfig.IN_APP_UPDATES)
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?all=1")
        debug("/__debug/session?clear=1")
    }
    @After fun resetServer() { if (mock.isNotEmpty()) debug("/__debug/session?clear=1") }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val density get() = screen.activity.resources.displayMetrics.density
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    /** Laesst beide Uhren laufen (Abfragen warten auf dem Hauptfaden bzw. in Effekten der Oberflaeche), dann die Bedingung. */
    private fun waitFor(cond: () -> Boolean) = screen.waitUntil(20_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        screen.mainClock.advanceTimeBy(200)
        cond()
    }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun shot(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    private fun bounds(m: SemanticsMatcher): Rect = screen.onNode(m).fetchSemanticsNode().boundsInRoot
    private fun focusedLabel(): String = screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.config?.let { c ->
        (c.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + c.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }).joinToString(" ")
    }.orEmpty()

    private val capsule = hasTestTag("updateCapsule")
    private val bar = hasTestTag("tvBarCapsule")
    private val profile = hasContentDescription("Profil: ", substring = true) and hasClickAction()

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        // Gesucht wird nur, wenn der Test es will, nicht auch von selbst nach dem Start
        onMain { model().settings.update { it.copy(autoUpdateCheck = false) } }
        screen.runOnUiThread { model().castIntroduced = true; model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitForText("Weiterschauen")
        settle(1200)
    }

    /** Sucht wie nach dem Start; danach steht die Kapsel. */
    private fun find() {
        assertTrue("Ohne Fund keine Kapsel", screen.onAllNodes(capsule).fetchSemanticsNodes().isEmpty())
        source.answer.countDown()
        screen.runOnUiThread { model().checkForUpdate() }
        waitFor { screen.onAllNodes(capsule).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(capsule and hasClickAction() and hasContentDescription("Update verfügbar, Version 999.0.0")).assertExists()
    }

    private fun assertBesideProfile(cap: Rect) {
        val avatar = bounds(profile)
        val title = bounds(isHeading() and hasText("Start"))
        assertTrue("Links neben dem Profil auf derselben Hoehe: $cap / $avatar", cap.right <= avatar.left && abs(cap.top - avatar.top) < 1 && abs(cap.bottom - avatar.bottom) < 1)
        assertTrue("Neben dem Titel: $title / $cap", title.right <= cap.left)
    }

    @Test fun handy() {
        signIn()
        find()
        val cap = bounds(capsule)
        assertBesideProfile(cap)
        assertTrue("Mit Text: ${cap.width / density} dp", cap.width > 130 * density)
        shot("update-kapsel-handy")
        screen.onNode(capsule).performClick()
        screen.waitForText("Version 999.0.0 installieren")
    }

    @Test @Config(qualifiers = "de-rDE-w320dp-h640dp-port-night-xhdpi") fun schmalesHandyNurDasSymbol() {
        signIn()
        find()
        val cap = bounds(capsule)
        assertBesideProfile(cap)
        assertTrue("Ein Kreis: ${cap.width / density} dp", abs(cap.width - 48 * density) < 1)
        shot("update-kapsel-schmal")
    }

    /** Alle vier Zeichen, Update, Uebertragen, "Läuft gerade", Profil: auch bei 360 dp und doppelter Schrift stehen sie ganz neben dem Titel. */
    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-port-night-xhdpi") fun nebenAllenZeichenBeiDoppelterSchrift() {
        RuntimeEnvironment.setFontScale(2f)
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        val now = hasContentDescription("Läuft gerade", substring = true) and hasClickAction()
        waitFor { screen.onAllNodes(now).fetchSemanticsNodes().isNotEmpty() }
        find()
        val row = listOf(isHeading() and hasText("Start"), capsule, hasContentDescription("Auf ein Gerät übertragen") and hasClickAction(), now, profile).map(::bounds)
        row.zipWithNext { a, b -> assertTrue("nebeneinander: $row", a.right <= b.left + 1) }
        row.drop(1).forEach { assertTrue("48 dp: $row", abs(it.width - 48 * density) < 1 && abs(it.height - 48 * density) < 1) }
        val title = mutableListOf<TextLayoutResult>()
        screen.onNode(isHeading() and hasText("Start")).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(title) }
        assertFalse("\"Start\" ganz zu lesen", title.single().hasVisualOverflow || title.single().isLineEllipsized(0))
        shot("update-kapsel-alle-zeichen")
    }

    @Test @Config(qualifiers = TELEVISION) fun fernseher() {
        signIn()
        val alone = bounds(bar)
        find()
        val cap = bounds(capsule)
        val tabs = bounds(bar)
        assertTrue("So hoch wie die Leiste: $cap / $tabs", abs(cap.top - tabs.top) <= 1 && abs(cap.bottom - tabs.bottom) <= 1)
        assertTrue("Am rechten Rand der Seite: $cap", abs(cap.right - (960 - 48) * density) <= 1)
        assertTrue("Neben der Leiste, die dafuer hoechstens ein Stueck rueckt: $alone / $tabs / $cap",
            cap.left - tabs.right >= 16 * density - 1 && alone.left - tabs.left in 0f..40 * density)
        assertTrue("Mit Text: ${cap.width / density} dp", cap.width > 120 * density)
        shot("tv-update-kapsel")

        // Vom Profil ein Schritt nach rechts, Auswaehlen oeffnet Info mit dem Fokus auf der Zeile, die es laedt
        screen.onNode(profile and hasAnyAncestor(hasTestTag("tvTopBar"))).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(300)
        key(Key.DirectionRight)
        assertEquals("Update verfügbar, Version 999.0.0", focusedLabel())
        shot("tv-update-kapsel-fokus")
        key(Key.DirectionCenter)
        screen.waitForText("Version 999.0.0 installieren")
        runCatching { waitFor { focusedLabel().startsWith("Version 999.0.0 installieren") } }.onFailure { throw AssertionError("Fokus: '${focusedLabel()}'", it) }
    }

    /** Neben "Hier fortsetzen" bleibt rechts nur Platz fuer das Symbol; auch das laengere "· pausiert" schiebt nichts uebereinander. */
    @Test @Config(qualifiers = TELEVISION) fun fernseherNebenHierFortsetzen() {
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        signIn()
        val offer = hasTestTag("tvHandoffOffer")
        waitFor { screen.onAllNodes(offer).fetchSemanticsNodes().isNotEmpty() }
        settle(900)
        find()
        fun assertApart(state: String) {
            val left = bounds(offer)
            val tabs = bounds(bar)
            val cap = bounds(capsule)
            val gap = 16 * density - 1
            assertTrue("$state: nichts uebereinander: $left / $tabs / $cap", tabs.left - left.right >= gap && cap.left - tabs.right >= gap)
            assertTrue("$state: ein Kreis am rechten Rand: $cap", abs(cap.width - cap.height) <= 1 && abs(cap.right - (960 - 48) * density) <= 1)
        }
        assertApart("laeuft")
        shot("tv-update-fortsetzen")
        screen.onNode(hasContentDescription("Auf „Wohnzimmer Apple TV“ pausieren") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        waitFor { screen.onAllNodes(hasContentDescription("Auf „Wohnzimmer Apple TV“ abspielen")).fetchSemanticsNodes().isNotEmpty() }
        settle(900)
        assertApart("pausiert")
        shot("tv-update-fortsetzen-pausiert")
    }
}
