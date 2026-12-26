package dev.jellycloud.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import dev.jellycloud.player.app.SeerrHub
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import dev.jellycloud.player.ui.shell.TvBarConcealed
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.math.abs

/**
 * Fernseher (K17) gegen den Testserver: obere Leiste (Glaskapsel wie Apple TV) statt der Leiste unten, Fokus zu Beginn auf "Start", mit der
 * Fernbedienung nach rechts wechselt der Reiter (nach kurzer Ruhe), nach unten in die Karten, Auswaehlen oeffnet die Detailseite (Leiste verborgen,
 * nach oben erscheint sie), Zurueck schliesst sie. Dazu: die App steht im Startbildschirm des Fernsehers (LEANBACK_LAUNCHER, Banner). Bildaufnahmen
 * tv-*.png.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
class TvTest {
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
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    /** Laesst die Uhr der Oberflaeche `ms` weiterlaufen, ohne so lange zu warten (Wartezeiten in Effekten), dazu die Uebergaenge. */
    private fun idle(ms: Long) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        settle(700)
    }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    /** Taste in der offenen Dialogkarte bzw. Seite der Auswahl ("tvChoice"; eigenes Fenster: `onRoot` faende zwei Wurzeln). */
    private fun dialogKey(k: Key, window: String = "tvDialog") {
        screen.onNode(hasTestTag(window)).performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun focusedLabel(): String = label(screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull())
    /**
     * Fokus in einem Menue (Glaskarte am Knopf, "tvMenu"), einer Dialogkarte ("tvDialog") oder der Seite einer Auswahl in den Einstellungen
     * ("tvChoice"); alle sind ein eigenes Fenster: auch die Seite darunter hat ihren Fokus behalten.
     */
    private fun panelFocus(): String = label(screen.onAllNodes(isFocused() and
        hasAnyAncestor(hasTestTag("tvMenu") or hasTestTag("tvDialog") or hasTestTag("tvChoice"))).fetchSemanticsNodes().firstOrNull())
    /** Was links neben den Zeilen der Einstellungen steht (Symbol und Erklaerung, "tvAside"). */
    private fun asideText(): String = screen.onAllNodes(hasAnyAncestor(hasTestTag("tvAside")), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { t -> t.text } }.joinToString(" ")
    private fun label(n: androidx.compose.ui.semantics.SemanticsNode?): String {
        if (n == null) return ""
        val c = n.config
        return (c.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + c.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text })
            .joinToString(" ")
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Startseite steht: der Bildkopf zeigt die erste Folie ("Neu in ...")
        waitText("Neu in")
        settle(1200)
    }
    /** Die Texte im Bildkopf der Startseite (Titel, Angaben, Beschreibung, Reihe), mit " | " verbunden. */
    private fun hero(): String = texts("tvHero")
    /** Die Texte unter dem Knoten `tag`, mit " | " verbunden. */
    private fun texts(tag: String): String =
        screen.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { t -> t.text } }.joinToString(" | ")
    private fun focusIn(tag: String): Boolean = screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(tag))).fetchSemanticsNodes().isNotEmpty()
    private fun bounds(tag: String) = screen.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot
    private fun focusInHero(): Boolean = focusIn("tvHero")
    private fun heroBounds() = bounds("tvHero")
    /** Obere Kante der ersten Reihe der Startseite (sichtbar; ganz verdeckte Reihen haben keine Groesse). */
    private fun firstRowTop(): Float = screen.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("Reihe") {
        it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("homeRow-")
    }).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.height > 0f }.minOf { it.top }

    /**
     * Plan-Apple-B118 TV2, Startseite wie Apple TV: das Bild fuellt den Bildschirm, unten links Titel, Angaben und die Knoepfe Abspielen, Gesehen,
     * Details, "Naechster Titel"; die erste Reihe schaut unten hervor. Nach unten aus der Leiste auf "Abspielen", nach rechts bis "Naechster Titel"
     * (weiter nach rechts bleibt er dort), der schaltet die Folie weiter. Nach unten in die Reihen: die Seite rollt hinauf, die Reihen beginnen am
     * Fokusrand (90 von 540 dp). Nach oben aus der ersten Reihe und Zurueck aus den Reihen in den Bildkopf, Zurueck aus ihm in die Leiste. Details
     * oeffnet die Detailseite, Zurueck kehrt auf Details zurueck. Danach die Detailseite einer Serie (TV2c): Abspielen mit dem Fokus, darunter
     * "Folgen" mit der Staffelwahl als Feld und die Folgen als Liste, je Folge Bild (spielt) und Text (oeffnet die Folge); zurueck von der Folge liegt
     * der Fokus wieder auf ihrem Text. Bilder tv-start-bildkopf*, tv-start-reihe*, tv-serie*.
     */
    @Test fun startseiteUndSerie() {
        signIn()
        val d = density()
        val height = screen.onRoot().fetchSemanticsNode().boundsInRoot.height
        val idle = hero()
        assertTrue("Bildkopf zeigt die Folie: '$idle'", idle.contains("Neu in"))
        val top = heroBounds()
        assertTrue("Bildkopf vom oberen Rand bis 98 dp ueber dem unteren: $top / $height", abs(top.top) <= d && abs(top.bottom - (height - 98 * d)) <= 2 * d)
        // Die Reihe beginnt 12 dp unter ihrem Platz (Abstand ueber der Ueberschrift)
        assertTrue("Erste Reihe schaut unten hervor: ${firstRowTop()} / $height", abs(firstRowTop() - (top.bottom + 12 * d)) <= 2 * d)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start-bildkopf.png")
        // Mit dem Fokus in der Leiste blaettert der Bildkopf nach 8 s von selbst weiter
        idle(9_000)
        assertTrue("Von selbst weitergeblaettert: '${hero()}' nach '$idle'", hero().let { it.contains("Neu in") && it != idle })

        // Aus der Leiste nach unten: auf "Abspielen" (bzw. "Fortsetzen"), den weissen Hauptknopf
        key(Key.DirectionDown)
        assertTrue("Fokus auf Abspielen im Bildkopf: '${focusedLabel()}'",
            focusInHero() && focusedLabel().let { it.contains("bspielen") || it.contains("ortsetzen") })
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start-bildkopf-fokus.png")
        // Nach rechts durch die Knoepfe; am letzten bleibt der Fokus (er springt nicht schraeg in die Reihe)
        key(Key.DirectionRight)
        assertTrue("Gesehen: '${focusedLabel()}'", focusedLabel().contains("gesehen markieren"))
        key(Key.DirectionRight)
        assertEquals("Details", focusedLabel())
        key(Key.DirectionRight)
        assertEquals("Nächster Titel", focusedLabel())
        key(Key.DirectionRight)
        assertEquals("Am Ende bleibt der Fokus", "Nächster Titel", focusedLabel())
        // Mit dem Fokus im Bildkopf blaettert er nicht von selbst weiter: nur der Knopf wechselt den Titel
        val before = hero()
        idle(9_000)
        assertEquals("Kein Weiterblaettern mit dem Fokus im Bildkopf", before, hero())
        key(Key.DirectionCenter)
        settle(900)
        val next = hero()
        assertTrue("Naechster Titel: '$next' nach '$before'", next.isNotEmpty() && next != before && focusedLabel() == "Nächster Titel")

        // Details oeffnet die Detailseite des gezeigten Titels; Zurueck: wieder auf Details
        key(Key.DirectionLeft)
        assertEquals("Details", focusedLabel())
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(20_000) { !focusInHero() && focusedLabel().isNotEmpty() }
        settle(800)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        assertEquals("Zurueck von der Detailseite auf Details", "Details", focusedLabel())
        assertEquals("Derselbe Titel im Bildkopf", next, hero())

        // Nach unten in die erste Reihe: die Seite rollt hinauf, die Reihen beginnen am Fokusrand; der Bildkopf ist ausgeblendet
        key(Key.DirectionDown)
        settle(700)
        val card = focusedLabel()
        assertTrue("Fokus in der ersten Reihe: '$card'", card.isNotEmpty() && !focusInHero())
        assertTrue("Reihen am Fokusrand: ${firstRowTop() / d} dp", abs(firstRowTop() - (90 + 12) * d) <= 4 * d)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start-reihe.png")
        key(Key.DirectionDown)
        settle(900)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start-reihe2.png")
        // Zwei Reihen hinauf: aus der ersten nach oben in den Bildkopf (nicht in die Leiste, die naeher laege), die Seite steht wieder oben
        key(Key.DirectionUp)
        key(Key.DirectionUp)
        settle(700)
        assertTrue("Nach oben aus der ersten Reihe in den Bildkopf: '${focusedLabel()}'", focusInHero() && !focusInBar())
        assertTrue("Bildkopf wieder oben: ${heroBounds()}", abs(heroBounds().top) <= d)
        // Zurueck aus einer tiefen Reihe: in den Bildkopf; Zurueck aus ihm: in die Leiste
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        settle(700)
        assertTrue("In der zweiten Reihe: '${focusedLabel()}'", !focusInHero() && !focusInBar())
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        assertTrue("Zurueck in den Bildkopf: '${focusedLabel()}'", focusInHero())
        assertTrue("Bildkopf wieder oben: ${heroBounds()}", abs(heroBounds().top) <= d)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(600)
        screen.waitUntil(5_000) { focusedLabel().startsWith("Start") }

        // Zur Serie: Reiter "Serien", in das Raster, Auswaehlen
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        assertTrue("Fokus auf Serien: '${focusedLabel()}'", focusedLabel().startsWith("Serien"))
        settle(600)
        waitText(" Titel")
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        settle(800)
        runCatching { screen.waitUntil(20_000) { focusedLabel().let { it.contains("bspielen") || it.contains("ortsetzen") } } }
            .onFailure { throw AssertionError("Fokus auf der Serie: '${focusedLabel()}'", it) }
        settle(1500)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-serie.png")
        // Nach unten: die Staffelwahl neben "Folgen" (bei mehreren Staffeln), dann das Bild der ersten Folge
        key(Key.DirectionDown)
        settle(600)
        val below = focusedLabel()
        assertTrue("Unter dem Bildkopf die Staffelwahl oder die erste Folge: '$below'", below.startsWith("Staffel") || below.contains("abspielen"))
        if (below.startsWith("Staffel")) {
            waitText("Folgen")
            key(Key.DirectionDown)
            settle(600)
        }
        val thumb = focusedLabel()
        assertTrue("Fokus auf dem Bild der ersten Folge: '$thumb'", thumb.contains("abspielen"))
        // Nach rechts auf ihren Text, nach unten auf den der naechsten Folge
        key(Key.DirectionRight)
        val info = focusedLabel()
        assertTrue("Text der Folge neben dem Bild: '$info'", info.isNotEmpty() && !info.contains("abspielen"))
        key(Key.DirectionDown)
        settle(700)
        val second = focusedLabel()
        assertTrue("Text der naechsten Folge: '$second' nach '$info'", second.isNotEmpty() && second != info && !second.contains("abspielen"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-serie-folgen.png")
        // Auswaehlen oeffnet die Folge; zurueck liegt der Fokus wieder auf ihrem Text
        key(Key.DirectionCenter)
        runCatching { screen.waitUntil(20_000) { focusIn("tvDetailHead") } }.onFailure { throw AssertionError("Seite der Folge: '${focusedLabel()}'", it) }
        settle(900)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        runCatching { screen.waitUntil(5_000) { focusedLabel() == second } }.onFailure { throw AssertionError("Zurueck auf den Text der Folge: '${focusedLabel()}'", it) }
    }

    /**
     * Plan-Apple-B118 TV2c: der Titel einer Reihe "Neu in …" ist eine Kapsel, die den Fokus annimmt (mit ihm weiss). Von den Karten nach oben auf sie,
     * nach unten wieder in die Karten; Auswaehlen oeffnet die Bibliothek, Zurueck kehrt auf die Kapsel zurueck. Bild tv-reihentitel.
     */
    @Test fun reihentitelAlsKapsel() {
        signIn()
        key(Key.DirectionDown)
        val path = mutableListOf(focusedLabel())
        repeat(8) { if (!focusedLabel().startsWith("Neu in")) { key(Key.DirectionDown); settle(400); path += focusedLabel() } }
        val title = focusedLabel()
        assertTrue("Fokus auf dem Titel einer Reihe 'Neu in': $path", title.startsWith("Neu in") && !focusInHero())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-reihentitel.png")
        key(Key.DirectionDown)
        settle(400)
        assertTrue("In den Karten der Reihe: '${focusedLabel()}'", focusedLabel().isNotEmpty() && !focusedLabel().startsWith("Neu in"))
        key(Key.DirectionUp)
        settle(400)
        assertEquals("Nach oben wieder auf den Titel", title, focusedLabel())
        key(Key.DirectionCenter)
        waitText(" Titel")
        settle(1000)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-reihentitel-bibliothek.png")
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        runCatching { screen.waitUntil(5_000) { focusedLabel() == title } }.onFailure { throw AssertionError("Zurueck auf den Titel: '${focusedLabel()}'", it) }
    }

    /**
     * Plan-Apple-B118 TV2b, Detailseite wie Apple TV: das Bild fuellt den Bildschirm, unten links Titel, Art und Genres mit der Freigabe als Marke,
     * Slogan und Handlung, darunter die Knoepfe (Abspielen weiss mit dem Fokus, daneben runde Knoepfe, am Ende "…" mit der Spurwahl, siehe
     * `mehrMenueMitUntermenues`); unten rechts die Hauptrollen. Nach rechts durch die Knoepfe, am letzten bleibt der Fokus. Nach oben auf die Handlung
     * (laenger als drei Zeilen), Auswaehlen klappt sie auf. Nach unten in den ersten Abschnitt unter dem Bild (seit 1.2.105 die Besetzung, vorher die
     * Felder der Spurwahl): die Seite rollt; nach oben zurueck auf Abspielen, die Seite steht wieder oben. Zuerst eine Folge aus "Weiterschauen":
     * ueber ihrem Namen die Serie als Weg zu ihr. Bilder tv-folge-bildkopf, tv-detail-bildkopf, tv-detail-handlung, tv-detail-abschnitt.
     */
    @Test fun detailseiteAlsBildkopf() {
        signIn()
        val d = density()
        val height = screen.onRoot().fetchSemanticsNode().boundsInRoot.height
        val head = "tvDetailHead"
        // Folge: Starfall Station S1 E4 (angefangen) in "Weiterschauen"
        val episode = hasAnyAncestor(hasTestTag("homeRow-continue")) and hasClickAction() and
            androidx.compose.ui.test.SemanticsMatcher("Starfall-Folge") { label(it).contains("Starfall") || label(it).contains("The Return") }
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        repeat(3) { if (screen.onAllNodes(episode).fetchSemanticsNodes().isEmpty()) key(Key.DirectionDown) }
        screen.onNode(episode).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(400)
        key(Key.DirectionCenter)
        runCatching { screen.waitUntil(20_000) { focusIn(head) && focusedLabel().contains("ortsetzen") } }
            .onFailure { throw AssertionError("Fokus auf Fortsetzen der Folge: '${focusedLabel()}'", it) }
        settle(1200)
        assertTrue("Name der Folge im Bildkopf: '${texts(head)}'", texts(head).contains("Episode 4: The Return"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-folge-bildkopf.png")
        // Nach oben ueber die Handlung zur Serie
        repeat(2) { if (!focusedLabel().contains("Starfall Station")) key(Key.DirectionUp) }
        assertTrue("Nach oben auf die Serie: '${focusedLabel()}'", focusIn(head) && focusedLabel().contains("Starfall Station"))

        // Film: zurueck bis in die Leiste (aus der Folge in die Reihe, in den Bildkopf, in die Leiste), Reiter "Filme", Brightwater
        repeat(4) {
            if (!focusedLabel().startsWith("Start")) {
                screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
                settle(900)
            }
        }
        screen.waitUntil(5_000) { focusedLabel().startsWith("Start") }
        key(Key.DirectionRight)
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        screen.waitUntil(20_000) { focusedLabel().contains("Abspielen") }
        settle(1200)
        val top = bounds(head)
        assertTrue("Bildkopf fuellt den Bildschirm: $top / $height", abs(top.top) <= d && abs(top.bottom - height) <= 2 * d)
        assertTrue("Fokus auf Abspielen im Bildkopf", focusIn(head))
        val text = texts(head)
        assertTrue("Art und Genres: '$text'", text.contains("Film · Documentary"))
        assertTrue("Freigabe als Marke: '$text'", text.split(" | ").any { it in listOf("PG-13", "R", "FSK 12", "FSK 16") })
        assertTrue("Slogan: '$text'", text.contains("Some stories never end. Brightwater."))
        assertTrue("Hauptrollen: '$text'", text.contains("In den Hauptrollen Mara Ellison, Jonas Whitfield und Priya Nandakumar"))
        assertTrue("Keine Felder der Spurwahl unter dem Bild", screen.onAllNodes(hasText("Untertitel", substring = true) and hasClickAction()).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-bildkopf.png")
        // Nach rechts durch die Knoepfe; am letzten bleibt der Fokus (er springt nicht schraeg in die Abschnitte darunter)
        val path = mutableListOf(focusedLabel())
        repeat(6) { key(Key.DirectionRight); path += focusedLabel() }
        assertTrue("Favorit und Gesehen als Knoepfe: $path", path.any { it.contains("Zu Favoriten") } && path.any { it.contains("Als gesehen markieren") })
        assertTrue("Am Ende bleibt der Fokus im Bildkopf: $path", focusIn(head) && path.last() == path[path.size - 2])
        repeat(6) { key(Key.DirectionLeft) }
        assertTrue("Nach links bis Abspielen: '${focusedLabel()}'", focusedLabel().contains("Abspielen"))
        // Nach oben: die Handlung (laenger als drei Zeilen) nimmt den Fokus, Auswaehlen klappt sie auf, noch einmal zu
        key(Key.DirectionUp)
        assertTrue("Nach oben auf die Handlung: '${focusedLabel()}'", focusIn(head) && focusedLabel().startsWith("A tense"))
        val closed = screen.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        key(Key.DirectionCenter)
        settle(900)
        val open = screen.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        assertTrue("Aufgeklappt, nach oben gewachsen: $closed -> $open", open.height > closed.height + 10 * d && abs(open.bottom - closed.bottom) <= 2 * d)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-handlung.png")
        key(Key.DirectionCenter)
        settle(900)
        key(Key.DirectionDown)
        assertTrue("Wieder auf Abspielen: '${focusedLabel()}'", focusedLabel().contains("Abspielen"))
        // Nach unten in den Abschnitt unter dem Bild: die Seite rollt hinauf; nach oben zurueck auf Abspielen (nicht auf den Knopf darueber), die
        // Seite steht oben
        key(Key.DirectionDown)
        settle(700)
        assertTrue("Nach unten aus dem Bildkopf: '${focusedLabel()}'", !focusIn(head) && focusedLabel().isNotEmpty())
        // Die Grenzen eines halb hinausgerollten Knotens sind auf den sichtbaren Teil beschnitten: oben bleibt 0, unten ruecken sie hinauf
        assertTrue("Die Seite rollt: ${bounds(head)}", bounds(head).bottom < height - 50 * d)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-abschnitt.png")
        key(Key.DirectionRight)
        key(Key.DirectionUp)
        settle(700)
        assertTrue("Nach oben zurueck auf Abspielen: '${focusedLabel()}'", focusedLabel().contains("Abspielen"))
        assertTrue("Seite wieder oben: ${bounds(head)} / $height", abs(bounds(head).top) <= d && abs(bounds(head).bottom - height) <= 2 * d)
        // TV2c: "Informationen" am Ende als Glasfeld mit dem Fokus, die Seite rollt bis zu ihm; die Gruppen in Spalten nebeneinander
        val info = isFocused() and hasTestTag("tvInformation")
        repeat(12) { if (screen.onAllNodes(info).fetchSemanticsNodes().isEmpty()) key(Key.DirectionDown) }
        settle(700)
        assertTrue("Fokus auf Informationen: '${focusedLabel()}'", screen.onAllNodes(info).fetchSemanticsNodes().isNotEmpty())
        val panel = screen.onNode(info).fetchSemanticsNode().boundsInRoot
        assertTrue("Informationen ganz zu sehen: $panel / $height", panel.top >= 0f && panel.bottom <= height)
        assertTrue("Gruppen als Spalten: '${focusedLabel()}'", focusedLabel().contains("ALLGEMEIN") && focusedLabel().contains("DATEI"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-informationen.png")
    }

    /** Plan 8 T2: aus der Besetzung eines Films mit der Fernbedienung zur Seite der Person; der Fokus geht in die neue Seite. Bild tv-person. */
    @Test fun personAusDerBesetzung() {
        signIn()
        zurErstenPersonDerBesetzung()
        key(Key.DirectionCenter)
        waitText("Geboren am 7. April 1980")
        waitText("in deiner Bibliothek")
        settle(1000)
        // TV2c (Apple `defaultFocus(.bio)`): die Biografie als Glasfeld nimmt als Erstes den Fokus; kurz, also ohne "Mehr"
        runCatching { screen.waitUntil(5_000) { screen.onAllNodes(isFocused() and hasTestTag("tvBiography")).fetchSemanticsNodes().isNotEmpty() } }
            .onFailure { throw AssertionError("Fokus auf der Biografie: '${focusedLabel()}'", it) }
        assertTrue("Biografie mit Ueberschrift, ohne Mehr: '${focusedLabel()}'",
            focusedLabel().contains("Biografie") && focusedLabel().contains("Testperson") && !focusedLabel().contains("Mehr"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-person.png")
        // Nach unten in die Titel der Person
        key(Key.DirectionDown)
        assertTrue("Nach unten aus der Biografie: '${focusedLabel()}'", screen.onAllNodes(isFocused() and hasTestTag("tvBiography")).fetchSemanticsNodes().isEmpty())
        // Bis 1.2.128 lag er danach auf der Karte der Reihe darunter, die ihn vor der Besetzung hatte
        goBack()
        awaitFocus("Zurueck", "Mara Ellison")
    }

    /**
     * Die Seite einer Person laedt lange (der Testserver haelt die Antwort fest): der Fokus wartet auf dem gewaehlten Reiter, wohin er mit der alten
     * Seite gefallen ist, und geht in die Seite, sobald sie etwas zum Waehlen hat; die Leiste ist danach wieder verborgen. Bis 1.2.105 gab die Uebergabe
     * nach 300 Bildern auf (am Geraet rund 5 s; in einem Test, der die Uhr vorspult, nach Bruchteilen einer Sekunde) und der Fokus blieb in der Leiste.
     * So fiel `personAusDerBesetzung` unter Last einmal aus.
     */
    @Test fun fokusWartetAufEineLangsameSeite() {
        signIn()
        zurErstenPersonDerBesetzung()
        try {
            oeffnePersonDieNochLaedt()
            debug("/__debug/delay?lists=0")
            waitText("Geboren am 7. April 1980")
            runCatching { screen.waitUntil(5_000) { screen.onAllNodes(isFocused() and hasTestTag("tvBiography")).fetchSemanticsNodes().isNotEmpty() } }
                .onFailure { throw AssertionError("Fokus auf der Biografie, sobald die Seite da ist: '${focusedLabel()}'", it) }
            settle(600)
            assertTrue("Die Leiste ist wieder verborgen", concealed())
        } finally {
            debug("/__debug/delay?lists=0")
        }
    }

    /**
     * Fuehrt der Nutzer den Fokus in der Leiste selbst, waehrend die Seite laedt (nach rechts und gleich zurueck, ehe der Reiter wechselt), bleibt er
     * dort, auch wenn die Seite danach kommt; "nach unten" fuehrt dann in sie.
     */
    @Test fun gefuehrterFokusBleibtInDerLeiste() {
        signIn()
        zurErstenPersonDerBesetzung()
        try {
            oeffnePersonDieNochLaedt()
            // Zwei Tasten in 100 ms: der Reiter wechselt erst nach 220 ms Ruhe
            screen.mainClock.autoAdvance = false
            screen.onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionLeft) }
            screen.mainClock.autoAdvance = true
            settle(600)
            assertTrue("Wieder auf dem Reiter der Seite: '${focusedLabel()}'", selected("Filme") && focusedLabel().startsWith("Filme"))
            debug("/__debug/delay?lists=0")
            waitText("Geboren am 7. April 1980")
            settle(1000)
            assertTrue("Der Fokus bleibt, wo der Nutzer ihn hingefuehrt hat: '${focusedLabel()}'", focusInBar() && focusedLabel().startsWith("Filme"))
            assertTrue("Die Leiste bleibt zu sehen", !concealed())
            key(Key.DirectionDown)
            assertTrue("Nach unten in die Seite: '${focusedLabel()}'", screen.onAllNodes(isFocused() and hasTestTag("tvBiography")).fetchSemanticsNodes().isNotEmpty())
        } finally {
            debug("/__debug/delay?lists=0")
        }
    }

    /**
     * Oeffnet die Person mit dem Fokus, waehrend der Testserver ihre Angaben festhaelt, und laesst die Uhr 6 s laufen: die ersten 300 Bilder, in denen
     * die Seite je Bild nach dem Fokus fragt, sind sicher vorbei. Der Fokus steht auf dem gewaehlten Reiter. Freigeben: `/__debug/delay?lists=0`.
     */
    private fun oeffnePersonDieNochLaedt() {
        debug("/__debug/delay?lists=hold")
        key(Key.DirectionCenter)
        idle(6_000)
        assertTrue("Die Seite laedt noch", screen.onAllNodesWithText("Geboren am 7. April 1980", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue("Solange sie laedt, steht der Fokus auf dem gewaehlten Reiter: '${focusedLabel()}'", focusInBar() && focusedLabel().startsWith("Filme"))
    }

    /** Vom Reiter "Filme" ueber die Detailseite von "Brightwater" mit der Fernbedienung in die Besetzung; der Fokus steht auf der ersten Person. */
    private fun zurErstenPersonDerBesetzung() {
        key(Key.DirectionRight)
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitText("Mara Ellison")
        screen.waitUntil(20_000) { focusedLabel().contains("Abspielen") }
        // Nach unten bis in die Besetzung, nach links zur ersten. Nach unten bleibt der Fokus nicht in der Reihe haengen (Karten gleich hoch)
        val path = mutableListOf(focusedLabel())
        val cast = listOf("Mara Ellison", "Jonas Whitfield", "Priya Nandakumar", "Tomas Berg", "Elise Fontaine", "Daniel Okafor")
        val inCast = { focusedLabel().let { l -> cast.any { l.contains(it) } } }
        repeat(3) { if (!inCast()) { key(Key.DirectionDown); path += focusedLabel() } }
        assertTrue("Fokus in der Besetzung: $path", inCast())
        key(Key.DirectionDown)
        assertTrue("Nach unten aus der Reihe heraus: ${focusedLabel()}", !inCast() && focusedLabel().isNotEmpty())
        key(Key.DirectionUp)
        assertTrue("Wieder in der Besetzung: ${focusedLabel()}", inCast())
        repeat(5) { if (!focusedLabel().contains("Mara Ellison")) key(Key.DirectionLeft) }
        assertTrue("Fokus auf Mara Ellison: ${focusedLabel()}", focusedLabel().contains("Mara Ellison"))
    }

    /**
     * Seite eines Seerr-Titels auf dem Fernseher wie die Detailseite (Plan-Apple-B118 TV2b): das Bild fuellt den Bildschirm, unten links "Zurueck" vor
     * dem Hauptknopf; der Fokus liegt auf dem Hauptknopf, sobald die Seite geladen ist, nach links auf "Zurueck" und nicht weiter. Bild tv-seerr-titel.
     */
    @Test fun seerrTitel() {
        OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
        signIn()
        onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        settle(800)
        // Nach dem Verbinden fragt die App einmal nach den Mitteilungen
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            settle(800)
        }
        // Nach rechts bis zur Suche (der letzte Reiter, wie Apple TV)
        repeat(4) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Suche: '${focusedLabel()}'", focusedLabel().startsWith("Suche"))
        settle(600)
        screen.onNode(hasSetTextAction()).performTextInput("Wintersignale")
        val card = hasText("Wintersignale") and hasClickAction() and !hasSetTextAction()
        screen.waitUntil(20_000) { screen.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(card).performClick()
        waitText("Weitere Staffeln anfragen")
        runCatching { screen.waitUntil(10_000) { focusedLabel().contains("Weitere Staffeln anfragen") } }
            .onFailure { throw AssertionError("Fokus auf dem Seerr-Titel: '${focusedLabel()}'", it) }
        settle(800)
        val height = screen.onRoot().fetchSemanticsNode().boundsInRoot.height
        val top = bounds("tvSeerrHead")
        assertTrue("Bildkopf fuellt den Bildschirm: $top / $height", abs(top.top) <= density() && abs(top.bottom - height) <= 2 * density())
        assertTrue("Art und Genres im Bildkopf: '${texts("tvSeerrHead")}'", texts("tvSeerrHead").contains("Serie · "))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-seerr-titel.png")
        // Auf dem Fernseher oeffnet sich kein Browser: kein "In Seerr oeffnen" und kein Menue dafuer (Handy und Tablet: SeerrFlowTest)
        assertTrue(screen.onAllNodes(hasText("In Seerr öffnen", substring = true)).fetchSemanticsNodes().isEmpty())
        assertTrue(screen.onAllNodes(hasContentDescription("Mehr")).fetchSemanticsNodes().isEmpty())
        key(Key.DirectionLeft)
        assertEquals("Zurück", focusedLabel())
        key(Key.DirectionLeft)
        assertEquals("Am Anfang bleibt der Fokus", "Zurück", focusedLabel())
        key(Key.DirectionRight)
        assertTrue("Wieder auf der Anfrage: '${focusedLabel()}'", focusedLabel().contains("Weitere Staffeln anfragen"))
        // TV2c: die Staffeln als Raster aus Glasfeldern, die den Fokus annehmen ("nach unten" sprang bis 1.2.76 darueber); nach oben zurueck in den Kopf
        val season = isFocused() and hasTestTag("tvSeason")
        repeat(4) { if (screen.onAllNodes(season).fetchSemanticsNodes().isEmpty()) key(Key.DirectionDown) }
        settle(700)
        assertTrue("Fokus auf einer Staffel: '${focusedLabel()}'", screen.onAllNodes(season).fetchSemanticsNodes().isNotEmpty() && focusedLabel().contains("Staffel"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-seerr-staffeln.png")
        key(Key.DirectionUp)
        settle(700)
        assertTrue("Nach oben zurueck in den Kopf: '${focusedLabel()}'", focusIn("tvSeerrHead"))
        screen.onNode(hasText("Weitere Staffeln anfragen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(400)
        // TV3b: Staffelwahl als Dialogkarte in der Mitte (Apple TV `TVDialogCard`), die Serie darunter; die vorhandene Staffel 1 ist eine Angabe mit dem
        // Stand als Wert (117.2), die offenen 2 und 3 sind vorausgewaehlt, der Fokus beginnt auf der ersten
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        // Wie am Fernseher ohne Beruehrung (Robolectric beginnt im Beruehrungsmodus; das Fenster der Karte nimmt sonst keinen Fokus)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        key(Key.DirectionCenter)
        screen.waitUntil(10_000) { screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isNotEmpty() }
        settle(900)
        val dialog = bounds("tvDialog")
        assertTrue("Karte mittig: $dialog / $width x $height",
            abs(dialog.center.x - width / 2) <= 2 * density() && abs(dialog.center.y - height / 2) <= 2 * density())
        assertTrue("Ueberschrift und Serie: '${texts("tvDialog")}'", texts("tvDialog").let { it.contains("Staffeln anfragen") && it.contains("Wintersignale") })
        screen.onNode(hasTestTag("takenSeason") and hasText("Staffel 1") and hasText("Verfügbar")).assertExists()
        fun toggles() = screen.onAllNodes(hasAnyAncestor(hasTestTag("tvDialog")) and
            androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).fetchSemanticsNodes()
            .associate { label(it).split(" ").take(2).joinToString(" ") to it.config[SemanticsProperties.ToggleableState] }
        val on = androidx.compose.ui.state.ToggleableState.On
        val off = androidx.compose.ui.state.ToggleableState.Off
        assertEquals("Offene Staffeln, beide gewaehlt", mapOf("Staffel 2" to on, "Staffel 3" to on), toggles())
        runCatching { screen.waitUntil(5_000) { panelFocus().isNotEmpty() } }
        assertTrue("Fokus auf der ersten offenen Staffel: '${panelFocus()}'", panelFocus().startsWith("Staffel 2"))
        captureScreenRoboImage("build/outputs/roborazzi/tv-staffelwahl.png")
        // Abwaehlen; ohne Auswahl bleibt "Anfragen" ohne Wirkung und behaelt den Fokus
        dialogKey(Key.DirectionCenter)
        dialogKey(Key.DirectionDown)
        assertTrue("Weiter auf Staffel 3: '${panelFocus()}'", panelFocus().startsWith("Staffel 3"))
        dialogKey(Key.DirectionCenter)
        assertEquals("Beide abgewaehlt", mapOf("Staffel 2" to off, "Staffel 3" to off), toggles())
        screen.onNode(hasText("Anfragen") and hasClickAction() and hasAnyAncestor(hasTestTag("tvDialog"))).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(300)
        dialogKey(Key.DirectionCenter)
        settle(600)
        assertTrue("Ohne Auswahl bleibt die Karte offen", screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Fokus bleibt auf Anfragen", "Anfragen", panelFocus())
        // Zurueck schliesst sie; der Fokus steht wieder auf dem Knopf der Seite
        androidx.test.espresso.Espresso.pressBack()
        settle(800)
        assertTrue("Karte zu", screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isEmpty())
        assertTrue("Wieder auf der Anfrage: '${focusedLabel()}'", focusedLabel().contains("Weitere Staffeln anfragen"))
    }

    /**
     * Reicht das Kontingent nicht fuer alle offenen Staffeln, ist nur die erste vorgewaehlt. Mit mehr sagt ein Satz an Stelle des Hinweises, warum "Anfragen"
     * nichts tut; der Knopf behaelt den Fokus, die Karte ihre Hoehe. Bild tv-staffelwahl-kontingent.
     */
    @Test fun staffelwahlMitKontingent() {
        debug("/__debug/reset?seerr=1")
        try {
            debug("/__debug/quota?type=tv&limit=1&used=0&days=7")
            signIn()
            connectSeerr()
            val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
            screen.runOnUiThread { navigator.push(Page.SeerrTitle("tv", 2001)) }
            awaitFocus("Auf der Seite", "Weitere Staffeln anfragen")
            waitText("Noch 1 von 1 Staffeln in 7 Tagen.")
            key(Key.DirectionCenter)
            screen.waitUntil(10_000) { panelFocus().startsWith("Staffel 2") }
            settle(900)
            val on = { n: Int -> screen.onNode(hasText("Staffel $n") and hasClickAction() and hasAnyAncestor(hasTestTag("tvDialog"))).fetchSemanticsNode()
                .config[SemanticsProperties.ToggleableState] == androidx.compose.ui.state.ToggleableState.On }
            assertEquals("Nur so viele, wie noch gehen", listOf(true, false), listOf(on(2), on(3)))
            val card = bounds("tvDialog")
            val short = "Dein Kontingent reicht nur noch für eine Staffel."
            assertTrue(!texts("tvDialog").contains(short))

            dialogKey(Key.DirectionDown)
            dialogKey(Key.DirectionCenter)
            assertTrue("Der Grund: '${texts("tvDialog")}'", texts("tvDialog").let { it.contains(short) && !it.contains("nicht noch einmal angefragt") })
            assertEquals("Die Karte behaelt ihre Hoehe", card, bounds("tvDialog"))
            val confirm = hasText("Anfragen") and hasClickAction() and hasAnyAncestor(hasTestTag("tvDialog"))
            screen.onNode(confirm).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(300)
            dialogKey(Key.DirectionCenter)
            settle(600)
            assertEquals("Anfragen ohne Wirkung behaelt den Fokus", "Anfragen", panelFocus())
            assertTrue("fuer TalkBack gesperrt", SemanticsProperties.Disabled in screen.onNode(confirm).fetchSemanticsNode().config)
            captureScreenRoboImage("build/outputs/roborazzi/tv-staffelwahl-kontingent.png")
            assertTrue("nichts gesendet", "seerr:request-body" !in log())
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /**
     * "Problem melden" auf dem Fernseher (Plan-Apple-B118 TV3b, Apple TV `ReportIssueSheet.tvBody`): Dialogkarte in der Mitte mit Titel, darunter
     * Video, Ton und Untertitel (ohne "Sonstiges"), der Fokus auf der gewaehlten Art; nach der Wahl auf "Melden", Melden schickt die Meldung mit der
     * gewaehlten Art an Seerr und schliesst die Karte. Bild tv-problem-melden.
     */
    @Test fun problemMeldenAlsDialogkarte() {
        OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
        // Recht "Probleme melden" dazu
        OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/permissions?set=${1072 + 4194304}").post("".toRequestBody()).build()).execute().close()
        signIn()
        onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().seerr.user.value != null }
        settle(800)
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            settle(800)
        }
        // Paper Moons (TMDB 4242, bei Seerr bekannt) ueber die Suche
        repeat(4) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Suche: '${focusedLabel()}'", focusedLabel().startsWith("Suche"))
        settle(600)
        screen.onNode(hasSetTextAction()).performTextInput("Paper Moons")
        val movie = hasText("Paper Moons") and hasClickAction() and !hasSetTextAction()
        screen.waitUntil(20_000) { screen.onAllNodes(movie).fetchSemanticsNodes().isNotEmpty() }
        screen.onAllNodes(movie)[0].performClick()
        runCatching { screen.waitUntil(20_000) { focusIn("tvDetailHead") } }
            .onFailure { throw AssertionError("Fokus auf der Detailseite: '${focusedLabel()}'", it) }
        settle(1200)
        repeat(6) { if (!focusedLabel().contains("Problem melden")) key(Key.DirectionRight) }
        assertTrue("Fokus auf Problem melden: '${focusedLabel()}'", focusedLabel().contains("Problem melden"))
        val root = screen.onRoot().fetchSemanticsNode().boundsInRoot
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        key(Key.DirectionCenter)
        screen.waitUntil(10_000) { screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isNotEmpty() }
        settle(900)
        val card = bounds("tvDialog")
        assertTrue("Karte mittig: $card / $root", abs(card.center.x - root.center.x) <= 2 * density() && abs(card.center.y - root.center.y) <= 2 * density())
        val text = texts("tvDialog")
        assertTrue("Titel, Film und Arten: '$text'", listOf("Problem melden", "Paper Moons", "Video", "Ton", "Untertitel", "Melden", "Abbrechen").all { text.contains(it) })
        assertTrue("Ohne Sonstiges und ohne Kommentarfeld", !text.contains("Sonstiges") &&
            screen.onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("tvDialog"))).fetchSemanticsNodes().isEmpty())
        runCatching { screen.waitUntil(5_000) { panelFocus().isNotEmpty() } }
        assertEquals("Fokus auf der gewaehlten Art", "Video", panelFocus())
        captureScreenRoboImage("build/outputs/roborazzi/tv-problem-melden.png")
        // Ton waehlen: der Fokus geht gleich auf "Melden"
        dialogKey(Key.DirectionDown)
        assertEquals("Ton", panelFocus())
        dialogKey(Key.DirectionCenter)
        settle(500)
        assertEquals("Nach der Wahl auf Melden", "Melden", panelFocus())
        assertTrue("Ton gewaehlt", screen.onNode(hasText("Ton") and hasAnyAncestor(hasTestTag("tvDialog"))).fetchSemanticsNode().config[SemanticsProperties.Selected])
        dialogKey(Key.DirectionCenter)
        screen.waitUntil(15_000) { screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isEmpty() }
        settle(800)
        val (issues, _) = runBlocking { model().seerr.client.value!!.issues(open = true) }
        assertTrue("Meldung mit der Art Ton: $issues", issues.any { it.tmdbId == 4242 && it.type == 2 })
        assertTrue("Fokus wieder auf Problem melden: '${focusedLabel()}'", focusedLabel().contains("Problem melden"))
    }

    /**
     * Obere Leiste wie Apple TV (1.2.68): eine Glaskapsel in der Mitte (Reiter Start bis Suche, dann das Profil), auf der Startseite sichtbar. Auf der
     * Detailseite verborgen; nach oben geht der Fokus in sie (auf den gewaehlten Reiter) und sie erscheint, nach unten ist sie wieder verborgen.
     * Bilder tv-start, tv-filme, tv-fokus-karte, tv-nach-auswahl, tv-detail, tv-detail-leiste.
     */
    @Test fun obereLeisteUndFernbedienung() {
        signIn()
        // Obere Leiste da und sichtbar, keine Leiste unten
        assertTrue(screen.onAllNodes(hasTestTag("tvTopBar")).fetchSemanticsNodes().isNotEmpty())
        assertTrue("Leiste auf der Startseite sichtbar", !concealed())
        assertTrue(screen.onAllNodes(hasTestTag("tabBar")).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start.png")
        assertTrue("Fokus zu Beginn auf dem gewaehlten Reiter: '${focusedLabel()}'", focusedLabel().startsWith("Start"))
        // Reihenfolge der Hauptnavigation, Profil am Ende in der Kapsel; die Kapsel steht mittig (ohne "Hier fortsetzen")
        val order = listOf("Start", "Filme", "Serien", "Anfragen", "Suche").map { tab(it).fetchSemanticsNode().boundsInRoot }
        assertTrue("Reiter von links nach rechts: $order", order.zipWithNext().all { (a, b) -> a.right <= b.left })
        val profile = screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction() and hasAnyAncestor(hasTestTag("tvTopBar")))
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Profil hinter der Suche: $profile", profile.left >= order.last().right)
        val capsule = screen.onNode(hasTestTag("tvBarCapsule")).fetchSemanticsNode().boundsInRoot
        val d = density()
        val start = order.first()
        assertTrue("Fokus auf Start hat links Luft: $start / $capsule", start.left - capsule.left >= 3 * d - 1)
        assertTrue("Rechts bleibt der Profilrand frei", abs(capsule.right - profile.right - 6 * d) <= 1)
        assertTrue("Reiter und Profil sind vertikal zentriert", (order + profile).all { abs(it.center.y - capsule.center.y) <= 1 })
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        val middle = (order.first().left + profile.right) / 2
        assertTrue("Kapsel mittig: $middle / ${width / 2}", abs(middle - width / 2) <= 8 * density())

        // Nach rechts: Fokus auf "Filme", nach kurzer Ruhe wechselt der Reiter
        key(Key.DirectionRight)
        assertTrue("Fokus auf Filme: '${focusedLabel()}'", focusedLabel().startsWith("Filme"))
        settle(500)
        waitText(" Titel")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-filme.png")

        // Nach unten in das Raster: eine Karte hat den Fokus (angehoben, mit hellem Rand)
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        val card = focusedLabel()
        assertTrue("Fokus in den Karten: '$card'", card.isNotEmpty() && !card.startsWith("Filme"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-karte.png")

        // Auswaehlen oeffnet die Detailseite (Leiste verborgen, kein Zurueck-Knopf: Zurueck ist die Taste), Zurueck schliesst sie wieder
        key(Key.DirectionCenter)
        settle(800)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-nach-auswahl.png")
        // Der Fokus geht in die neue Seite, nicht in die obere Leiste (dort wechselte er sonst den Reiter)
        screen.waitUntil(20_000) { focusedLabel().contains("Abspielen") }
        settle(800)
        assertTrue("Leiste auf der Detailseite verborgen", concealed())
        assertTrue("Kein Zurueck-Knopf auf dem Fernseher", screen.onAllNodes(hasContentDescription("Zurück")).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail.png")
        // Nach oben: ueber die Handlung (seit 1.2.76 im Bildkopf, laenger als drei Zeilen: sie nimmt den Fokus) in die verborgene Leiste, auf den
        // gewaehlten Reiter (kein Wechsel), und sie erscheint
        key(Key.DirectionUp)
        val above = focusedLabel()
        key(Key.DirectionUp)
        settle(400)
        assertTrue("Nach oben auf den gewaehlten Reiter: '${focusedLabel()}' (davor '$above')", focusedLabel().startsWith("Filme"))
        assertTrue("Leiste erscheint mit dem Fokus", !concealed())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-leiste.png")
        // Nach unten: zurueck in die Seite, dorthin, wo der Fokus war (die Seite reicht unter die Leiste; die Suche der Fernbedienung allein faende
        // darunter nichts), die Leiste ist wieder verborgen
        key(Key.DirectionDown)
        settle(400)
        assertEquals("Fokus wieder auf der Handlung", above, focusedLabel())
        assertTrue("Nicht in der Leiste", !focusInBar())
        assertTrue("Leiste wieder verborgen", concealed())
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(800)
        assertTrue("Detailseite geschlossen, Leiste wieder sichtbar", !concealed())
        // Zurueck: der Fokus liegt wieder auf der Karte, von der aus die Seite aufging
        assertEquals("Fokus wieder auf der Karte", card, focusedLabel())
        assertTrue(screen.onAllNodes(hasContentDescription("Filme") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    /**
     * Profil als Glaskarte unter dem Knopf wie bei Apple TV (`TVProfileCover`, seit 1.2.78; Plan 8 T1 bis 1.2.77: Tafel am rechten Rand), Fokus auf
     * dem aktiven Profil. Einstellungen zweispaltig wie tvOS (seit 1.2.80, TV3c): ohne Leiste oben, links Symbol und Erklaerung der Zeile mit dem
     * Fokus, auf einer Unterseite der Hinweis ihres Abschnitts; eine Auswahl ist eine eigene Seite (bis 1.2.79 eine Tafel am rechten Rand) mit dem
     * Fokus auf dem gewaehlten Wert, die Wahl schliesst sie und der Fokus steht wieder auf der Zeile. Bildaufnahmen tv-profil-karte,
     * tv-einstellungen, tv-einstellungen-player, tv-auswahl-seite.
     */
    @Test fun tafelUndEinstellungen() {
        signIn()
        // Wie auf einem Fernseher: ohne Beruehrmodus (Robolectric beginnt jedes neue Fenster sonst darin, Android TV nie)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val profile = hasContentDescription("Profil", substring = true) and hasClickAction()
        val button = screen.onNode(profile).fetchSemanticsNode().boundsInRoot
        val width = screen.onRoot().fetchSemanticsNode().size.width.toFloat()
        screen.onNode(profile).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { panelFocus().contains("demo") }
        settle(600)
        // Die Karte steht 11 dp unter dem Knopf, rechts 9 dp ueber seine Kante hinaus (Apple 22 und 18 pt), nie naeher als 30 dp am Bildrand
        val card = screen.onNode(hasTestTag("tvMenu")).fetchSemanticsNode().boundsInRoot
        with(screen.density) {
            assertEquals("Karte unter dem Profil", button.bottom + 11.dp.toPx(), card.top, 3f)
            assertEquals("rechte Kante am Profil", minOf(button.right + 9.dp.toPx(), width - 30.dp.toPx()), card.right, 3f)
        }
        captureScreenRoboImage("build/outputs/roborazzi/tv-profil-karte.png")

        screen.onNode(hasText("Einstellungen") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        waitText("Erscheinungsbild")
        assertTrue("Karte geschlossen", screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty())
        assertTrue("Leiste auf den Einstellungen verborgen", concealed())
        // Der Fokus liegt in der Seite (zuerst auf dem Konto: links Server und Adresse); eine Zeile tiefer ist die erste Rubrik hell hinterlegt,
        // links ihr Symbol mit der Kurzbeschreibung
        screen.waitUntil(5_000) { focusedLabel().isNotEmpty() }
        if (focusedLabel().contains("demo")) screen.waitUntil(5_000) { asideText().contains(" · ") }
        key(Key.DirectionDown)
        assertTrue("Fokus auf der ersten Rubrik: ${focusedLabel()}", focusedLabel().contains("Player"))
        screen.waitUntil(5_000) { asideText().contains("Bild, Ton, Sprache und Untertitel") }
        // Die Zeilen stehen rechts, das Symbol links
        val row = screen.onNode(hasText("Player") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val aside = screen.onNode(hasTestTag("tvAside")).fetchSemanticsNode().boundsInRoot
        assertTrue("Zeilen rechts ($row), Symbol links ($aside)", row.left > width / 2 && aside.right <= row.left)
        settle(400)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-einstellungen.png")

        // Unterseite: links die Rubrik, als Erklaerung der Hinweis des Abschnitts der Zeile mit dem Fokus
        key(Key.DirectionCenter)
        settle(800)
        waitText("Untertitelstil")
        screen.waitUntil(5_000) { focusedLabel().contains("Standardbild") }
        screen.waitUntil(5_000) { asideText().contains("Einpassen zeigt das ganze Bild") }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-einstellungen-player.png")

        // Auswahl aus festen Werten: eine eigene Seite, Fokus auf dem gewaehlten Wert
        screen.onNode(hasText("Untertitelstil") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(400)
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvChoice")).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { panelFocus().contains("Mit Kontur") }
        assertTrue("Titel der Auswahl", screen.onAllNodes(hasText("Untertitelstil") and hasAnyAncestor(hasTestTag("tvChoice"))).fetchSemanticsNodes().isNotEmpty())
        // Erst nach dem Einblenden (Seite 250 ms, Fokus 150 ms) aufnehmen: sonst ist die Zeile mit dem Fokus noch grau statt weiss
        settle(500)
        captureScreenRoboImage("build/outputs/roborazzi/tv-auswahl-seite.png")
        // Die Wahl gilt und schliesst die Seite; der Fokus steht wieder auf der Zeile, die jetzt den neuen Wert zeigt
        dialogKey(Key.DirectionDown, "tvChoice")
        assertTrue("Fokus auf dem zweiten Wert: ${panelFocus()}", panelFocus().contains("Mit Hintergrund"))
        dialogKey(Key.DirectionCenter, "tvChoice")
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvChoice")).fetchSemanticsNodes().isEmpty() }
        assertTrue("Wert gespeichert", model().prefs.value.subtitleBackground)
        screen.waitUntil(5_000) { focusedLabel().contains("Untertitelstil") && focusedLabel().contains("Mit Hintergrund") }
    }

    /** Ein entferntes Profil: seine Seite schliesst, wenn es fort ist, und der Fokus bleibt in "Konto" (bis 1.2.127 fiel er in die obere Leiste). */
    @Test fun entferntesProfilLaesstDenFokusAufDerSeite() {
        signIn()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        onMain {
            val accounts = model().accounts
            val me = accounts.active!!
            accounts.add(me.copy(userId = "ffeeddccbbaa99887766554433221100", userName = "Alex", token = "token-alex"))
            accounts.activate(me.id)
        }
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.onNode(hasText("Einstellungen") and hasClickAction() and inMenu).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        waitText("Erscheinungsbild")
        screen.waitUntil(5_000) { focusedLabel().contains("demo") }
        key(Key.DirectionCenter)
        settle(800)
        val alex = hasText("Alex", substring = true) and hasClickAction()
        screen.waitUntil(5_000) { screen.onAllNodes(alex).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(alex).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(400)
        key(Key.DirectionCenter)
        settle(800)
        waitText("Profil entfernen")
        screen.onNode(hasText("Profil entfernen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        settle(400)
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { panelFocus().contains("Abbrechen") }
        dialogKey(Key.DirectionLeft)
        assertTrue("Fokus auf Entfernen: ${panelFocus()}", panelFocus().contains("Entfernen"))
        dialogKey(Key.DirectionCenter)
        waitPumped { model().savedAccounts.value.size == 1 && screen.onAllNodes(alex).fetchSemanticsNodes().isEmpty() }
        settle(900)
        assertTrue("Fokus in der Seite: '${focusedLabel()}'", focusedLabel().isNotEmpty() && !focusInBar())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-konto-nach-dem-entfernen.png")
    }

    /**
     * Buchstabenfilter auf dem Fernseher (Plan-Apple-B115 N1): das Menue "Filter" ist eine Glaskarte am Knopf (bis 1.2.77 eine Tafel); nach "A–Z"
     * wechseln die Zeilen, der Fokus geht auf die gewaehlte ("Alle"), nicht verloren; "Zurueck" der Fernbedienung fuehrt von dort ins Hauptmenue auf
     * "A–Z" (Plan-Apple-B147 U7). Ein Buchstabe filtert und schliesst die Karte; die Frage "Filter und Sortierung merken?" kommt auf dem Fernseher nie
     * (dort nur der Schalter, wie auf dem Mac). Bildaufnahme tv-mediathek-az.png.
     */
    @Test fun buchstabenInDerTafel() {
        signIn()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val c = model().client.value!!
        val movies = runBlocking { dev.jellycloud.player.core.Libraries.own(c.getViews(), dev.jellycloud.player.core.Libraries.Tab.MOVIES).first() }
        val base = dev.jellycloud.player.core.Libraries.Query(movies.id, dev.jellycloud.player.core.Libraries.includeTypes(movies.collectionType))
        val catalog = runBlocking { dev.jellycloud.player.core.LetterCatalog(c.getSortNames(base.catalogParams())) }
        val letter = catalog.letters.first()
        key(Key.DirectionRight)
        settle(500)
        waitText(" Titel")
        val inPanel = hasAnyAncestor(hasTestTag("tvMenu"))
        screen.onNode(hasContentDescription("Filter") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("A–Z") and inPanel).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { panelFocus().isNotEmpty() }
        screen.onNode(hasText("A–Z") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        settle(600)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText(catalog.letters.last()) and inPanel).fetchSemanticsNodes().isNotEmpty() }
        runCatching { screen.waitUntil(5_000) { panelFocus().startsWith("Alle") } }
            .onFailure { throw AssertionError("Fokus nach dem Wechsel ins Untermenue: '${panelFocus()}'", it) }
        captureScreenRoboImage("build/outputs/roborazzi/tv-mediathek-az.png")
        // "Zurueck" der Fernbedienung schliesst nur das Untermenue (seit 1.2.105; vorher die ganze Karte): der Fokus steht wieder auf "A–Z", obwohl
        // im Hauptmenue die Ansicht "Alle" den Haken traegt. Wieder hinein: der Fokus auf der gewaehlten Zeile
        menuBack()
        assertTrue("Karte bleibt offen", menuOpen())
        runCatching { screen.waitUntil(5_000) { panelFocus().startsWith("A–Z") } }
            .onFailure { throw AssertionError("Zurueck aus dem Untermenue: Fokus '${panelFocus()}' in ${menuRows()}", it) }
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(600)
        runCatching { screen.waitUntil(5_000) { menuRows().firstOrNull() == "Zurück" && panelFocus().startsWith("Alle") } }
            .onFailure { throw AssertionError("Wieder im Untermenue: Fokus '${panelFocus()}' in ${menuRows()}", it) }
        // Mit der Fernbedienung eine Zeile tiefer auf den ersten Buchstaben und auswaehlen
        screen.onNode(hasTestTag("tvMenu")).performKeyInput { pressKey(Key.DirectionDown) }
        settle(300)
        assertEquals("Fokus auf dem ersten Buchstaben", letter, panelFocus())
        screen.onNode(hasTestTag("tvMenu")).performKeyInput { pressKey(Key.DirectionCenter) }
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty() }
        waitText(dev.jellycloud.player.core.Libraries.countLabel(catalog.ids(letter).size))
        settle(600)
        assertTrue("Keine Frage auf dem Fernseher", screen.onAllNodes(hasTestTag("filterQuestion")).fetchSemanticsNodes().isEmpty())
        assertEquals(null, model().libraryFilters.question.value)
        // "Filter zurücksetzen" (Apple 116.1): auf dem Fernseher keine Kapsel, der Eintrag bleibt im Menue und nimmt den Buchstaben zurueck
        assertTrue("Keine Kapsel auf dem Fernseher", screen.onAllNodes(hasTestTag("filterResetCapsule")).fetchSemanticsNodes().isEmpty())
        assertEquals(null, model().libraryFilters.resetOffer.value)
        screen.onNode(hasContentDescription("Filter") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Filter zurücksetzen") and inPanel).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(hasText("Filter zurücksetzen") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        waitText(dev.jellycloud.player.core.Libraries.countLabel(catalog.count))
    }

    /**
     * Kopfzeile der Hauptseiten wie Apple TV (`TVPageHeader`, Plan-Apple-B118 TV3, 1.2.78): unter Filme der Titel gross, daneben auf seiner Grundlinie
     * die Zahl der Titel, rechts die runden Knoepfe in einer Glasleiste. "Nach unten" aus der Leiste fuehrt zu den Knoepfen, weiter in das Raster; die
     * Kopfzeile rollt mit dem Raster und steht wieder an ihrem Platz, wenn der Fokus aus der ersten Reihe zu ihr hinauf geht; von dort in die Leiste.
     * Unter Anfragen steht die Wahl von Ansicht und Anzeige neben dem Titel. Die Glasleiste der Knoepfe ist dasselbe Glas wie die obere Leiste
     * (Apple 132.11). Bilder tv-filme-kopf, tv-filme-kopf-gerollt, tv-anfragen-kopf.
     */
    @Test fun kopfzeilenWieAppleTv() {
        debug("/__debug/reset?seerr=1")
        signIn()
        onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        settle(800)
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            settle(800)
        }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        key(Key.DirectionRight)
        settle(500)
        waitText(" Titel")
        settle(800)
        val header = hasAnyAncestor(hasTestTag("tvPageHeader"))
        val title = screen.onNode(hasText("Filme") and header).fetchSemanticsNode().boundsInRoot
        val count = screen.onNode(hasText(" Titel", substring = true) and header).fetchSemanticsNode().boundsInRoot
        val filter = screen.onNode(hasContentDescription("Filter") and hasClickAction() and header).fetchSemanticsNode().boundsInRoot
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        assertTrue("Zahl rechts neben dem Titel: $title / $count", count.left > title.right)
        assertTrue("Zahl unten buendig mit dem Titel (Grundlinie): $title / $count", abs(count.bottom - title.bottom) <= 6 * density())
        assertTrue("Titel deutlich groesser als die Zahl: $title / $count", title.height >= 1.5f * count.height)
        assertTrue("Knoepfe rechts: $filter", filter.right > width * 0.85f)
        assertTrue("Knoepfe auf der Hoehe des Titels: $filter / $title", abs(filter.center.y - title.center.y) <= 8 * density())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-filme-kopf.png")

        // Aus der Leiste nach unten: zuerst die Knoepfe der Kopfzeile, dann das Raster
        key(Key.DirectionDown)
        assertTrue("Fokus in der Kopfzeile: '${focusedLabel()}'", focusIn("tvPageHeader"))
        key(Key.DirectionDown)
        assertTrue("Fokus im Raster: '${focusedLabel()}'", !focusIn("tvPageHeader") && !focusInBar() && focusIn("libraryGrid"))
        // Weiter nach unten: die Kopfzeile rollt mit dem Raster nach oben
        val headerTop = bounds("tvPageHeader").top
        repeat(3) { key(Key.DirectionDown) }
        settle(800)
        assertTrue("Kopfzeile mitgerollt: ${bounds("tvPageHeader").top} / $headerTop", bounds("tvPageHeader").top < headerTop - 20 * density())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-filme-kopf-gerollt.png")
        // Wieder hinauf bis in die Kopfzeile: sie steht wieder an ihrem Platz; von dort in die Leiste
        repeat(6) { if (!focusIn("tvPageHeader")) key(Key.DirectionUp) }
        settle(800)
        assertTrue("Fokus wieder in der Kopfzeile: '${focusedLabel()}'", focusIn("tvPageHeader"))
        assertEquals("Kopfzeile an ihrem Platz", headerTop, bounds("tvPageHeader").top, 2 * density())
        key(Key.DirectionUp)
        assertTrue("Fokus in der Leiste: '${focusedLabel()}'", focusInBar())

        // Anfragen: Ansicht und Anzeige neben dem Titel, dieselbe Glasleiste (ihre Menues: `anfragenKopfzeileMitMenues`)
        repeat(2) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Anfragen: '${focusedLabel()}'", focusedLabel().startsWith("Anfragen"))
        settle(600)
        waitText("Meine Anfragen · Offen")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-anfragen-kopf.png")
        assertTrue("Keine Segmentleisten auf dem Fernseher", screen.onAllNodes(hasText("Abgeschlossen") and hasClickAction()).fetchSemanticsNodes().isEmpty())
        assertTrue("Knopf der Anzeige in der Kopfzeile", screen.onAllNodes(hasContentDescription("Anzeige") and hasClickAction() and header).fetchSemanticsNodes().size == 1)
    }

    /** Fokus auf den Knopf `name` der Kopfzeile: aus der Leiste nach unten, dann zur Seite, bis er ihn hat. */
    private fun toHeaderButton(name: String) {
        if (!focusIn("tvPageHeader")) key(Key.DirectionDown)
        repeat(3) { if (!focusedLabel().contains(name)) key(Key.DirectionLeft) }
        repeat(3) { if (!focusedLabel().contains(name)) key(Key.DirectionRight) }
        assertTrue("Fokus auf '$name' in der Kopfzeile: '${focusedLabel()}'", focusedLabel().contains(name) && focusIn("tvPageHeader"))
    }
    /** Oeffnet das Menue des Knopfs mit dem Fokus und wartet, bis eine seiner Zeilen den Fokus hat. */
    private fun openHeaderMenu() {
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { panelFocus().isNotEmpty() }
    }
    /** Waehlt im offenen Menue die Zeile, die mit `row` beginnt (hoechstens `rows` Schritte nach unten bzw. oben), und wartet, bis es zu ist. */
    private fun pickInMenu(row: String, rows: Int = 4) {
        repeat(rows) { if (!panelFocus().startsWith(row)) dialogKey(Key.DirectionDown, "tvMenu") }
        repeat(rows) { if (!panelFocus().startsWith(row)) dialogKey(Key.DirectionUp, "tvMenu") }
        assertTrue("Fokus auf '$row': '${panelFocus()}' in ${menuRows()}", panelFocus().startsWith(row))
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(800)
        screen.waitUntil(5_000) { !menuOpen() }
    }

    /**
     * Apple 132.4 (Plan-Apple-B132 S9): unter Anfragen oeffnen die Knoepfe der Kopfzeile Menues wie unter Filme und Serien (bis 1.2.114 schalteten sie
     * mit Auswaehlen um). "Ansicht": "Meine Anfragen" und "Verwalten", darunter "Gemeldete Probleme"; "Anzeige": "Offen" und "Abgeschlossen". Im Menue
     * liegt der Fokus auf der gewaehlten Zeile, nach der Wahl wieder auf dem Knopf, die Wahl steht neben dem Titel. "Nach oben" aus der Kopfzeile
     * fuehrt in die Leiste. "Gemeldete Probleme" oeffnet die Seite, Zurueck kehrt auf den Knopf zurueck. Wird das Recht entzogen, alle Anfragen zu
     * sehen, schliesst "Verwalten". Bilder tv-anfragen-ansicht, tv-anfragen-anzeige.
     */
    @Test fun anfragenKopfzeileMitMenues() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=1049648") // anfragen, verwalten, 4K und Probleme verwalten
        try {
            signIn()
            connectSeerr()
            toRequests()
            val header = hasAnyAncestor(hasTestTag("tvPageHeader"))
            assertEquals("Zwei Knoepfe, die Probleme stehen im Menue der Ansicht", listOf("Ansicht", "Anzeige"),
                screen.onAllNodes(hasClickAction() and header).fetchSemanticsNodes().sortedBy { it.positionInRoot.x }.map { label(it) })

            // Ansicht: die gewaehlte Zeile hat den Fokus; "Verwalten" gilt, der Fokus steht wieder auf dem Knopf
            toHeaderButton("Ansicht")
            openHeaderMenu()
            val scopes = menuRows()
            assertTrue("Zeilen der Ansicht: $scopes", scopes.size == 3 && scopes[0].startsWith("Meine Anfragen") && scopes[1].startsWith("Verwalten") &&
                scopes[2].startsWith("Gemeldete Probleme"))
            assertTrue("Fokus auf der gewaehlten Ansicht: '${panelFocus()}'", panelFocus().startsWith("Meine Anfragen"))
            settle(400)
            captureScreenRoboImage("build/outputs/roborazzi/tv-anfragen-ansicht.png")
            pickInMenu("Verwalten")
            waitText("Verwalten · Offen")
            screen.waitUntil(5_000) { focusedLabel().contains("Ansicht") && focusIn("tvPageHeader") }

            // Anzeige: "Abgeschlossen" gilt und fuellt den Knopf
            toHeaderButton("Anzeige")
            openHeaderMenu()
            val filters = menuRows()
            assertTrue("Zeilen der Anzeige: $filters", filters.size == 2 && filters[0].startsWith("Offen") && filters[1].startsWith("Abgeschlossen"))
            assertTrue("Fokus auf der gewaehlten Anzeige: '${panelFocus()}'", panelFocus().startsWith("Offen"))
            settle(400)
            captureScreenRoboImage("build/outputs/roborazzi/tv-anfragen-anzeige.png")
            pickInMenu("Abgeschlossen")
            waitText("Verwalten · Abgeschlossen")
            screen.waitUntil(5_000) { focusedLabel().contains("Anzeige") && focusIn("tvPageHeader") }
            // Wieder geoeffnet steht der Fokus auf "Abgeschlossen"; Zurueck schliesst ohne Wahl
            openHeaderMenu()
            assertTrue("Fokus auf der gewaehlten Anzeige: '${panelFocus()}'", panelFocus().startsWith("Abgeschlossen"))
            menuBack()
            assertTrue("Menue zu", !menuOpen())
            waitText("Verwalten · Abgeschlossen")

            // Nach oben aus der Kopfzeile: in die Leiste, auf den Reiter der Seite
            screen.waitUntil(5_000) { focusIn("tvPageHeader") }
            key(Key.DirectionUp)
            assertTrue("Fokus in der Leiste auf Anfragen: '${focusedLabel()}'", focusInBar() && focusedLabel().startsWith("Anfragen"))

            // Gemeldete Probleme: die Seite oeffnet, Zurueck kehrt auf den Knopf der Ansicht zurueck
            toHeaderButton("Ansicht")
            openHeaderMenu()
            pickInMenu("Gemeldete Probleme")
            waitPumped { screen.onAllNodes(hasText("Gemeldete Probleme") and header).fetchSemanticsNodes().isNotEmpty() && !focusIn("tvPageHeader") }
            settle(800)
            screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
            settle(900)
            screen.waitUntil(5_000) { focusedLabel().contains("Ansicht") && focusIn("tvPageHeader") }
            waitText("Verwalten · Abgeschlossen")

            // Recht entzogen: "Verwalten" schliesst, das Menue der Ansicht bleibt fuer die Probleme
            debug("/__debug/permissions?set=1048608") // anfragen und Probleme verwalten, nicht mehr alle Anfragen
            checkSeerr(model(), quiet = true)
            waitText("Meine Anfragen · Abgeschlossen")
            toHeaderButton("Ansicht")
            openHeaderMenu()
            val left = menuRows()
            assertTrue("Ohne das Recht nur die Probleme: $left", left.size == 1 && left[0].startsWith("Gemeldete Probleme"))
            menuBack()
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /** Aus der Leiste nach rechts auf "Anfragen", bis die Seite mit den eigenen offenen Anfragen steht. */
    private fun toRequests() {
        repeat(3) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Anfragen: '${focusedLabel()}'", focusedLabel().startsWith("Anfragen"))
        settle(600)
        waitText("Meine Anfragen · Offen")
    }

    /** Verbindet Seerr, meldet `reports` und oeffnet "Gemeldete Probleme" aus der Kopfzeile von Anfragen. */
    private fun openIssues(reports: List<String>) {
        signIn()
        connectSeerr()
        reports.forEach { runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, it, "-") } }
        toRequests()
        toHeaderButton("Ansicht")
        openHeaderMenu()
        pickInMenu("Gemeldete Probleme")
        waitPumped { shownIssues(reports) == reports }
        settle(800)
    }
    private fun shownIssues(reports: List<String>) = reports.filter { screen.onAllNodes(hasText(it) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
    private val resolve = hasText("Als gelöst markieren") and hasClickAction()
    /** Oeffnet die Meldung mit dem Fokus. */
    private fun openIssue() {
        key(Key.DirectionCenter)
        waitPumped { screen.onAllNodes(resolve).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
    }
    private fun resolveIssue() {
        screen.onNode(resolve).performSemanticsAction(SemanticsActions.OnClick)
        waitPumped { screen.onAllNodes(hasText("Wieder öffnen") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
    }
    private fun goBack() {
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
    }
    private fun awaitFocus(whenever: String, on: String) = runCatching { screen.waitUntil(5_000) { settle(100); focusedLabel().contains(on) && !focusInBar() } }
        .onFailure { throw AssertionError("$whenever der Fokus auf '$on': '${focusedLabel()}', in der Leiste: ${focusInBar()}", it) }

    /**
     * "Gemeldete Probleme": zurueck von einer Meldung liegt der Fokus wieder auf ihr (bis 1.2.127 auf der Wahl "Offen | Gelöst" darueber). Dort als
     * geloest markiert faellt sie aus der Liste; den Fokus hat dann die an ihrem Platz.
     */
    @Test fun gemeldeteProblemeMerkenSichDieZeile() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=1049648") // anfragen, verwalten, 4K und Probleme verwalten
        try {
            val reports = listOf("Erste Meldung", "Zweite Meldung", "Dritte Meldung")
            openIssues(reports)
            screen.onNode(hasText(reports[1]) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(400)
            openIssue()
            goBack()
            awaitFocus("Zurueck", reports[1])
            openIssue()
            resolveIssue()
            goBack()
            awaitFocus("Zurueck", reports[2])
            assertEquals("Die geloeste steht nicht mehr unter den offenen", listOf(reports[0], reports[2]), shownIssues(reports))
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    private fun expireSeerr() { debug("/__debug/mode?set=expired"); checkSeerr(model(), quiet = true) }
    private fun shown(text: String) = screen.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size
    private val expiredLine = "Seerr-Anmeldung abgelaufen. Melde dich in den Einstellungen neu bei Seerr an."

    /**
     * Die Anmeldung bei Seerr laeuft ab, waehrend der Fokus auf der Anfrage liegt: an ihrer Stelle steht "Erneut anmelden" und behaelt ihn, auch bei der
     * Rueckkehr aus den Einstellungen; neu angemeldet steht wieder die Anfrage da. Bis 1.2.128 verschwand der Knopf ohne ein Wort. Bild
     * tv-seerr-titel-abgelaufen.
     */
    @Test fun abgelaufeneAnmeldungAufDerTitelseite() {
        debug("/__debug/reset?seerr=1")
        try {
            signIn()
            connectSeerr()
            val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
            screen.runOnUiThread { navigator.push(Page.SeerrTitle("tv", 2001)) }
            awaitFocus("Auf der Seite", "Weitere Staffeln anfragen")
            expireSeerr()
            awaitFocus("Abgelaufen", "Erneut anmelden")
            settle(600)
            assertEquals("ein Satz", 1, shown(expiredLine))
            assertEquals(0, shown("Erneut versuchen"))
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-seerr-titel-abgelaufen.png")
            key(Key.DirectionCenter)
            waitText("Mit Passwort anmelden")
            settle(600)
            goBack()
            awaitFocus("Zurueck aus den Einstellungen", "Erneut anmelden")
            onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
            awaitFocus("Neu angemeldet", "Weitere Staffeln anfragen")
            assertEquals(0, shown("Seerr-Anmeldung abgelaufen"))
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /** Ebenso auf einer Meldung und in ihrer Liste: der Fokus liegt danach im Inhalt, nicht auf dem Reiter der Leiste. */
    @Test fun abgelaufeneAnmeldungInDenMeldungen() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=1049648") // anfragen, verwalten, 4K und Probleme verwalten
        try {
            openIssues(listOf("Einzige Meldung"))
            screen.onNode(hasText("Einzige Meldung") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(400)
            openIssue()
            screen.onNode(resolve).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(400)
            expireSeerr()
            awaitFocus("Auf der Meldung", "Erneut anmelden")
            assertEquals("ein Satz", 1, shown(expiredLine))
            assertEquals("die Meldung bleibt zu lesen", 1, shown("Einzige Meldung"))
            onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
            waitPumped { screen.onAllNodes(resolve).fetchSemanticsNodes().isNotEmpty() }
            settle(600)
            assertTrue("Fokus im Inhalt: '${focusedLabel()}'", focusedLabel().isNotEmpty() && !focusInBar())
            goBack()
            awaitFocus("In der Liste", "Einzige Meldung")
            expireSeerr()
            waitPumped { screen.onAllNodes(hasText("Erneut anmelden") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            settle(600)
            assertTrue("Fokus im Inhalt: '${focusedLabel()}'", focusedLabel().isNotEmpty() && !focusInBar())
            assertEquals(0, shown("Erneut versuchen"))
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /**
     * "Problem melden", und die Anmeldung bei Seerr ist abgelaufen: aus "Melden" wird "Erneut anmelden", der Fokus bleibt auf dem Knopf. Zurueck aus den
     * Einstellungen steht die Karte mit der gewaehlten Art noch da. Bild tv-problem-abgelaufen.
     */
    @Test fun abgelaufeneAnmeldungBeimMelden() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=${1072 + 4194304}") // Recht "Probleme melden" dazu
        try {
            signIn()
            connectSeerr()
            val film = runBlocking { model().client.value!!.itemByTmdb(4242, true)!! }
            val navigator = androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
            screen.runOnUiThread { navigator.push(Page.Detail(film.id, film.name)) }
            val report = hasContentDescription("Problem melden") and hasClickAction()
            waitPumped { screen.onAllNodes(report).fetchSemanticsNodes().isNotEmpty() }
            settle(800)
            fun open() = screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isNotEmpty()
            screen.onNode(report).performSemanticsAction(SemanticsActions.OnClick)
            screen.waitUntil(10_000) { open() }
            settle(900)
            dialogKey(Key.DirectionDown)
            dialogKey(Key.DirectionCenter)
            settle(500)
            assertEquals("Melden", panelFocus())
            debug("/__debug/mode?set=expired")
            dialogKey(Key.DirectionCenter)
            runCatching { waitPumped(10_000) { panelFocus() == "Erneut anmelden" } }
                .onFailure { throw AssertionError("Fokus '${panelFocus()}', Karte '${texts("tvDialog")}'", it) }
            assertTrue("Der Satz: '${texts("tvDialog")}'", texts("tvDialog").contains(expiredLine))
            settle(400)
            captureScreenRoboImage("build/outputs/roborazzi/tv-problem-abgelaufen.png")
            dialogKey(Key.DirectionCenter)
            waitText("Mit Passwort anmelden")
            assertTrue("die Karte liegt nicht ueber den Einstellungen", !open())
            onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
            settle(600)
            goBack()
            screen.waitUntil(10_000) { open() }
            settle(900)
            assertTrue("Neu angemeldet: '${texts("tvDialog")}'", texts("tvDialog").let { it.contains("Melden") && !it.contains("abgelaufen") })
            assertTrue("Ton bleibt gewaehlt", screen.onNode(hasText("Ton") and hasAnyAncestor(hasTestTag("tvDialog"))).fetchSemanticsNode().config[SemanticsProperties.Selected])
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /** War die geloeste die letzte offene, geht die Liste mit ihr: der Fokus liegt auf der Wahl darueber (bis 1.2.127 auf dem Reiter der Leiste). */
    @Test fun letzteMeldungGeloest() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=1049648") // anfragen, verwalten, 4K und Probleme verwalten
        try {
            val report = "Einzige Meldung"
            openIssues(listOf(report))
            screen.onNode(hasText(report) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
            settle(400)
            openIssue()
            resolveIssue()
            goBack()
            waitText("Keine offenen Meldungen")
            awaitFocus("Ohne Meldung", "Offen")
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /**
     * Rueckfrage "Als verfügbar markieren?" als Dialogkarte: ihre beiden Knoepfe teilen sich die Breite, und die Beschriftung zum Bestaetigen ist kurz genug
     * dafuer (bis 1.2.127 "Als verfügbar m…"). Bestaetigt faellt die Anfrage aus "Offen". Bild tv-als-verfuegbar.
     */
    @Test fun alsVerfuegbarMarkieren() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo; das Testkonto darf Anfragen verwalten
        debug("/__debug/request?id=1&status=2")
        try {
            signIn()
            connectSeerr()
            toRequests()
            val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
            waitPumped { screen.onAllNodes(request).fetchSemanticsNodes().isNotEmpty() }
            settle(600)
            screen.onNode(request).performSemanticsAction(SemanticsActions.OnLongClick)
            settle(800)
            screen.waitUntil(5_000) { menuOpen() && panelFocus().isNotEmpty() }
            pickInMenu("Als verfügbar markieren")
            screen.waitUntil(10_000) { screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isNotEmpty() }
            settle(900)
            captureScreenRoboImage("build/outputs/roborazzi/tv-als-verfuegbar.png")
            val cut = screen.onAllNodes(hasAnyAncestor(hasTestTag("tvDialog")) and
                androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
                .map { n -> mutableListOf<androidx.compose.ui.text.TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.single() }
                .filter { it.isLineEllipsized(it.lineCount - 1) }.map { it.layoutInput.text.text }
            assertEquals("Alles auf der Karte ist ganz zu lesen", emptyList<String>(), cut)
            assertTrue("Die Frage nennt die Handlung ganz: '${texts("tvDialog")}'", texts("tvDialog").contains("Als verfügbar markieren?"))
            assertEquals("Fokus auf der Handlung", "Markieren", panelFocus())
            dialogKey(Key.DirectionCenter)
            waitPumped { screen.onAllNodes(request).fetchSemanticsNodes().isEmpty() }
            assertTrue("Bei Seerr verfuegbar: ${log()}", log().contains("/media/90001/available"))
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /** Eine Aktion an einer Anfrage scheitert an der abgelaufenen Anmeldung: die Seite sagt es einmal, nicht dazu noch rot in der Kopfzeile. */
    @Test fun abgelaufeneAnmeldungStehtEinmalDa() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/requests?count=1&open=1") // ein Film (TMDB 90001), von demo; das Testkonto darf Anfragen verwalten
        try {
            signIn()
            connectSeerr()
            toRequests()
            val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
            waitPumped { screen.onAllNodes(request).fetchSemanticsNodes().isNotEmpty() }
            settle(600)
            screen.onNode(request).performSemanticsAction(SemanticsActions.OnLongClick)
            settle(800)
            screen.waitUntil(5_000) { menuOpen() && panelFocus().isNotEmpty() }
            debug("/__debug/mode?set=expired")
            pickInMenu("Genehmigen")
            waitText("Melde dich in den Einstellungen neu bei Seerr an.")
            settle(600)
            assertEquals(1, screen.onAllNodes(hasText("Seerr-Anmeldung abgelaufen")).fetchSemanticsNodes().size)
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /**
     * Apple 132.7 (Plan-Apple-B132 S9): die Anmeldung hat auf dem Fernseher von sich aus einen Fokus, im ersten Feld, das noch fehlt: ohne gemerkte
     * Adresse im Server-Feld, nach dem Abmelden (die Adresse ist gemerkt) im Benutzernamen. Bis 1.2.114 lag er auch dann im Server-Feld, dem obersten.
     */
    @Test fun anmeldungHatDenFokus() {
        fun focusIn(field: String, whenever: String) = runCatching { waitPumped(10_000) { focusedLabel().contains(field) } }
            .onFailure { throw AssertionError("$whenever der Fokus in '$field': '${focusedLabel()}'", it) }
        fun signOut() {
            screen.runOnUiThread { model().signOut() }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_OUT }
        }
        screen.waitUntil(15_000) { model().phase.value == AppModel.Phase.SIGNED_OUT }
        // Beim Start kann eine Adresse aus einem frueheren Test gemerkt sein (das Modell behaelt im Testprozess die `Application` des ersten Tests)
        focusIn(if (model().lastServer.isBlank()) "Server" else "Benutzername", "Am Anfang")
        signIn()
        signOut()
        assertTrue("Die Adresse ist gemerkt", model().lastServer.isNotBlank())
        focusIn("Benutzername", "Nach dem Abmelden")
        signIn()
        model().lastServer = ""
        signOut()
        focusIn("Server", "Ohne gemerkte Adresse")
    }

    /**
     * Apple 122.3 (Plan-Apple-B132 S9): steht auf einer Seite nur ein Hinweis mit seinem Knopf in der Mitte ("Erneut versuchen", ohne Seerr "Seerr
     * verbinden"), erreicht "nach unten" aus der Leiste ihn von jedem Reiter aus, auch wenn er nicht unter dem Reiter liegt; unter Filme und Serien
     * hoechstens ueber die Knoepfe der Kopfzeile. "Nach oben" fuehrt zurueck in die Leiste. Bild tv-erneut-vom-reiter.
     */
    @Test fun knopfInDerMitteVonJedemReiter() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        debug("/__debug/fault?lists=503")
        try {
            screen.runOnUiThread { model().login(mock, "demo", "demo") }
            screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            val steps = mutableListOf<String>()
            listOf("Start" to "Erneut versuchen", "Filme" to "Erneut versuchen", "Serien" to "Erneut versuchen", "Anfragen" to "Seerr verbinden").forEachIndexed { i, (tab, button) ->
                if (i > 0) key(Key.DirectionRight)
                settle(600)
                runCatching { waitPumped(20_000) { focusedLabel().startsWith(tab) && focusInBar() && screen.onAllNodes(hasText(button) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() } }
                    .onFailure { throw AssertionError("$tab: der Hinweis mit '$button' steht, der Fokus auf dem Reiter: '${focusedLabel()}'", it) }
                settle(600)
                var presses = 0
                while (presses < 2 && !focusedLabel().contains(button)) { key(Key.DirectionDown); presses++ }
                assertTrue("$tab: 'nach unten' erreicht '$button' (nach $presses Schritten bei '${focusedLabel()}')", focusedLabel().contains(button))
                steps += "$tab $presses"
                if (tab == "Filme") screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-erneut-vom-reiter.png")
                repeat(3) { if (!focusInBar()) key(Key.DirectionUp) }
                assertTrue("$tab: 'nach oben' fuehrt zurueck auf den Reiter: '${focusedLabel()}'", focusInBar() && focusedLabel().startsWith(tab))
            }
            assertEquals("Von Start und Anfragen direkt: $steps", listOf(1, 1), listOf(steps.first(), steps.last()).map { it.substringAfterLast(' ').toInt() })
        } finally {
            debug("/__debug/fault?clear=1")
        }
    }

    /**
     * "Entdecken" auf dem Fernseher (Apple 116.13, Plan-Apple-B118 R9): in der Kopfzeile von Filme "Bibliothek wechseln" (auch mit nur einer
     * Bibliothek), darin unter den Bibliotheken "Entdecken". Nach dem Wechsel steht der Knopf in der neuen Kopfzeile und hat wieder den Fokus (sonst
     * ginge er mit der alten verloren); nach unten in die Karten. Zurueck zur Bibliothek ebenso. Bild tv-entdecken.
     */
    @Test fun entdeckenAufDemFernseher() {
        debug("/__debug/reset?seerr=1")
        signIn()
        onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        settle(800)
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            settle(800)
        }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        key(Key.DirectionRight)
        settle(500)
        waitText(" Titel")
        settle(800)
        val switcher = "Bibliothek wechseln"
        key(Key.DirectionDown)
        repeat(3) { if (!focusedLabel().contains(switcher)) key(Key.DirectionLeft) }
        assertTrue("Fokus auf dem Umschalter: '${focusedLabel()}'", focusedLabel().contains(switcher) && focusIn("tvPageHeader"))
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { panelFocus().isNotEmpty() }
        repeat(4) { if (!panelFocus().contains("Entdecken")) dialogKey(Key.DirectionDown, "tvMenu") }
        assertTrue("Fokus auf Entdecken: '${panelFocus()}'", panelFocus().contains("Entdecken"))
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty() }
        val header = hasAnyAncestor(hasTestTag("tvPageHeader"))
        waitPumped { screen.onAllNodes(hasTestTag("discoverGrid")).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        assertTrue("Titel Entdecken", screen.onAllNodes(hasText("Entdecken") and header).fetchSemanticsNodes().isNotEmpty())
        assertTrue("Liste neben dem Titel", screen.onAllNodes(hasText("Beliebt") and header).fetchSemanticsNodes().isNotEmpty())
        assertTrue("Fokus wieder auf dem Umschalter: '${focusedLabel()}'", focusedLabel().contains(switcher) && focusIn("tvPageHeader"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-entdecken.png")
        key(Key.DirectionDown)
        assertTrue("Fokus im Raster: '${focusedLabel()}'", focusIn("discoverGrid"))

        // Wieder hinauf und ueber den Umschalter zurueck zur Bibliothek
        repeat(4) { if (!focusIn("tvPageHeader")) key(Key.DirectionUp) }
        repeat(3) { if (!focusedLabel().contains(switcher)) key(Key.DirectionLeft) }
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { panelFocus().isNotEmpty() }
        repeat(4) { if (!panelFocus().contains("Filme")) dialogKey(Key.DirectionUp, "tvMenu") }
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(800)
        waitText(" Titel")
        settle(600)
        assertTrue("Fokus wieder auf dem Umschalter: '${focusedLabel()}'", focusedLabel().contains(switcher) && focusIn("tvPageHeader"))
    }

    /**
     * "Erneut versuchen" unter den Titeln von "Entdecken", und die Anmeldung bei Seerr ist inzwischen abgelaufen: an seiner Stelle steht "Erneut anmelden"
     * und hat den Fokus. Ebenso, wenn der Hinweis die ganze Seite fuellt (kein Titel der gewaehlten Liste). Bild tv-entdecken-abgelaufen.
     */
    @Test fun neuAnmeldenHatDenFokus() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/discover?extra=200")
        signIn()
        connectSeerr()
        try {
            key(Key.DirectionRight)
            waitText(" Titel")
            settle(800)
            toHeaderButton("Bibliothek wechseln")
            openHeaderMenu()
            pickInMenu("Entdecken")
            waitPumped { "\"path\":\"/discover/movies\",\"page\":2" in debug("/__debug/discover") }
            settle(800)
            fun signInInstead(what: String) {
                debug("/__debug/mode?set=expired")
                key(Key.DirectionCenter)
                runCatching { waitPumped(10_000) { focusedLabel().contains("Erneut anmelden") } }
                    .onFailure { throw AssertionError("$what: Fokus auf '${focusedLabel()}' statt auf 'Erneut anmelden'", it) }
                assertEquals("$what: nur ein Hinweis", 0, screen.onAllNodes(hasText("Erneut versuchen")).fetchSemanticsNodes().size)
            }
            debug("/__debug/discover?error=1")
            repeat(20) { if (!focusedLabel().contains("Erneut versuchen")) key(Key.DirectionDown) }
            assertTrue("am Ende der Titel: '${focusedLabel()}'", focusedLabel().contains("Erneut versuchen"))
            debug("/__debug/discover?error=0")
            key(Key.DirectionCenter)
            waitPumped { Regex("\"path\":\"/discover/movies\",\"page\":3").findAll(debug("/__debug/discover")).count() > 1 }
            settle(800)
            assertTrue("nach dem gelungenen Versuch auf einer Karte: '${focusedLabel()}'", focusIn("discoverGrid"))
            debug("/__debug/discover?error=1")
            repeat(30) { if (!focusedLabel().contains("Erneut versuchen")) key(Key.DirectionDown) }
            signInInstead("unter den Titeln")
            settle(800)
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-entdecken-abgelaufen.png")

            connectSeerr()
            repeat(20) { if (!focusIn("tvPageHeader")) key(Key.DirectionUp) }
            toHeaderButton("Liste und Filter")
            openHeaderMenu()
            pickInMenu("Demnächst")
            waitText("Erneut versuchen")
            settle(800)
            key(Key.DirectionDown)
            assertTrue("auf der ganzen Seite: '${focusedLabel()}'", focusedLabel().contains("Erneut versuchen"))
            signInInstead("auf der ganzen Seite")
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /** Seerr verbinden wie ein Nutzer mit dem Testkonto; die Frage nach den Mitteilungen des Systems beantwortet "Nicht jetzt". */
    private fun connectSeerr() {
        onMain { model().seerr.connect(mock.trimEnd('/'), "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().notifications.state.value.active }
        settle(800)
        if (screen.onAllNodes(hasText("Nicht jetzt") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick()
            settle(800)
        }
        // Wie auf einem Fernseher: ohne Beruehrmodus (Robolectric beginnt jedes neue Fenster sonst darin, Android TV nie)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }
    private val inMenu = hasAnyAncestor(hasTestTag("tvMenu"))
    private fun menuOpen(): Boolean = screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isNotEmpty()
    /**
     * Die Zeilen der offenen Menuekarte, von oben nach unten (Titel und Angabe einer Zeile mit Leerzeichen verbunden). Nach der Lage, nicht nach den
     * sichtbaren Grenzen: eine lange Liste rollt in der Karte, und was gerade ausserhalb steht, hat keine sichtbare Flaeche.
     */
    private fun menuRows(): List<String> = screen.onAllNodes(hasClickAction() and inMenu).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { label(it) }
    /** "Zurueck" der Fernbedienung in der offenen Menuekarte (eigenes Fenster mit eigenem Weg fuer Zurueck, nicht der der Aktivitaet). */
    private fun menuBack() {
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog
        screen.runOnUiThread { dialog.onBackPressedDispatcher.onBackPressed() }
        settle(600)
    }

    /**
     * Apple 147.26 (Plan-Apple-B147 U7): die Glasleiste der Kopfzeile mit nur einem Knopf ist ein Kreis (seitlich derselbe Rand wie oben und unten),
     * mit mehreren breiter als hoch. Unter Filme drei Knoepfe; unter Anfragen ohne das Recht, alle zu sehen, nur "Anzeige". Bild
     * tv-anfragen-kopf-ein-knopf.
     */
    @Test fun kopfleisteMitEinemKnopf() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/permissions?set=32") // nur "Anfragen stellen": kein "Verwalten", keine gemeldeten Probleme (also kein Menue "Ansicht")
        try {
            signIn()
            connectSeerr()
            key(Key.DirectionRight)
            settle(500)
            waitText(" Titel")
            settle(800)
            val header = hasAnyAncestor(hasTestTag("tvPageHeader"))
            val many = bounds("tvHeaderButtons")
            val buttons = screen.onAllNodes(hasClickAction() and header).fetchSemanticsNodes().size
            assertTrue("Filme: mehrere Knoepfe ($buttons), die Leiste breiter als hoch: $many", buttons >= 2 && many.width > many.height * 1.8f)
            repeat(2) { key(Key.DirectionRight) }
            assertTrue("Fokus auf Anfragen: '${focusedLabel()}'", focusedLabel().startsWith("Anfragen"))
            settle(600)
            waitText("Meine Anfragen · Offen")
            settle(600)
            val only = screen.onAllNodes(hasClickAction() and header).fetchSemanticsNodes()
            assertEquals("Anfragen ohne Verwaltungsrecht: nur Anzeige", listOf("Anzeige"), only.map { label(it) })
            val bar = bounds("tvHeaderButtons")
            val button = only.single().boundsInRoot
            assertEquals("Ein Knopf: die Leiste ist ein Kreis ($bar)", bar.height, bar.width, 1f)
            assertEquals("Rand seitlich wie oben ($bar / $button)", button.top - bar.top, button.left - bar.left, 1f)
            assertEquals("Rand rechts wie unten ($bar / $button)", bar.bottom - button.bottom, bar.right - button.right, 1f)
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-anfragen-kopf-ein-knopf.png")
        } finally {
            debug("/__debug/reset?seerr=1")
        }
    }

    /**
     * Apple TV 145.23 (Plan-Apple-B147 U7): "…" als letzter runder Knopf der Detailseite oeffnet eine Glaskarte mit "Ton" und "Untertitel" (dazu "Teil"
     * und "Version", wenn es mehrere gibt) als Untermenues, je mit dem gewaehlten Wert; die Felder unter dem Bild gibt es nicht mehr. Im Untermenue
     * liegt der Fokus auf der gewaehlten Zeile. "Zurueck" der Fernbedienung schliesst nur das Untermenue, der Fokus steht wieder auf seinem Eintrag;
     * noch einmal schliesst die Karte. Eine Wahl schliesst die Karte, gilt (Haken beim naechsten Oeffnen) und der Fokus steht wieder auf "…". Bilder
     * tv-detail-mehr-knopf, tv-detail-mehr, tv-detail-mehr-untertitel.
     */
    @Test fun mehrMenueMitUntermenues() {
        signIn()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val head = "tvDetailHead"
        key(Key.DirectionRight)
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        screen.waitUntil(20_000) { focusedLabel().contains("Abspielen") }
        val more = hasContentDescription("Mehr") and hasClickAction() and hasAnyAncestor(hasTestTag(head))
        runCatching { screen.waitUntil(10_000) { screen.onAllNodes(more).fetchSemanticsNodes().isNotEmpty() } }
            .onFailure { throw AssertionError("Knopf … im Bildkopf: '${texts(head)}'", it) }
        settle(1000)
        assertTrue("Keine Felder der Spurwahl unter dem Bild", screen.onAllNodes(hasText("Untertitel", substring = true) and hasClickAction()).fetchSemanticsNodes().isEmpty())
        // "…" ist der letzte Knopf; weiter nach rechts bleibt der Fokus dort
        val path = mutableListOf(focusedLabel())
        repeat(8) { key(Key.DirectionRight); path += focusedLabel() }
        assertTrue("… am Ende der Knoepfe: $path", path.last() == "Mehr" && path[path.size - 2] == "Mehr" && focusIn(head))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail-mehr-knopf.png")

        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { menuOpen() && panelFocus().isNotEmpty() }
        val main = menuRows()
        assertTrue("Ton und Untertitel als Eintraege mit Wert: $main", main.any { it.startsWith("Ton ") } && main.any { it.startsWith("Untertitel ") })
        assertTrue("Nur die Spurwahl, die uebrigen Aktionen bleiben Knoepfe: $main", main.none { it.contains("Favorit") || it.contains("Trailer") || it.contains("Von vorn") })
        assertEquals("Fokus auf dem ersten Eintrag", main.first(), panelFocus())
        settle(400)
        captureScreenRoboImage("build/outputs/roborazzi/tv-detail-mehr.png")

        // Untermenue "Untertitel": Zurueck, Ueberschrift, die Werte; der Fokus auf dem gewaehlten
        repeat(4) { if (!panelFocus().startsWith("Untertitel")) dialogKey(Key.DirectionDown, "tvMenu") }
        assertTrue("Fokus auf Untertitel: '${panelFocus()}'", panelFocus().startsWith("Untertitel"))
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(600)
        runCatching { screen.waitUntil(5_000) { menuRows().contains("Aus") && panelFocus().isNotEmpty() && !panelFocus().startsWith("Untertitel") } }
            .onFailure { throw AssertionError("Untermenue Untertitel: ${menuRows()}, Fokus '${panelFocus()}'", it) }
        val before = panelFocus()
        assertEquals("Oben fuehrt Zurueck ins Hauptmenue: ${menuRows()}", "Zurück", menuRows().first())
        assertTrue("Fokus auf der gewaehlten Zeile, nicht auf Zurueck: '$before'", before != "Zurück")
        settle(400)
        captureScreenRoboImage("build/outputs/roborazzi/tv-detail-mehr-untertitel.png")

        // "Zurueck" der Fernbedienung: eine Ebene; die Karte bleibt offen, der Fokus steht wieder auf "Untertitel"
        menuBack()
        assertTrue("Karte bleibt offen", menuOpen())
        runCatching { screen.waitUntil(5_000) { panelFocus().startsWith("Untertitel") } }
            .onFailure { throw AssertionError("Zurueck aus dem Untermenue: ${menuRows()}, Fokus '${panelFocus()}'", it) }
        assertEquals("Wieder das Hauptmenue", main, menuRows())

        // Wieder hinein und eine andere Zeile waehlen: die Karte schliesst, der Fokus steht wieder auf "…"
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(600)
        screen.waitUntil(5_000) { panelFocus() == before }
        dialogKey(Key.DirectionDown, "tvMenu")
        if (panelFocus() == before) dialogKey(Key.DirectionUp, "tvMenu")
        val picked = panelFocus()
        assertTrue("Eine andere Zeile: '$picked' statt '$before'", picked != before && picked != "Zurück" && picked.isNotEmpty())
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(800)
        screen.waitUntil(5_000) { !menuOpen() }
        assertEquals("Fokus wieder auf …", "Mehr", focusedLabel())

        // Die Wahl gilt: im Untermenue traegt sie den Haken, dort beginnt der Fokus. Zurueck zweimal: erst das Untermenue, dann die Karte
        key(Key.DirectionCenter)
        settle(800)
        screen.waitUntil(5_000) { menuOpen() && panelFocus().isNotEmpty() }
        repeat(4) { if (!panelFocus().startsWith("Untertitel")) dialogKey(Key.DirectionDown, "tvMenu") }
        dialogKey(Key.DirectionCenter, "tvMenu")
        settle(600)
        runCatching { screen.waitUntil(5_000) { panelFocus() == picked } }
            .onFailure { throw AssertionError("Die Wahl '$picked' gilt: Fokus '${panelFocus()}' in ${menuRows()}", it) }
        menuBack()
        assertTrue("Erst das Untermenue", menuOpen())
        screen.waitUntil(5_000) { panelFocus().startsWith("Untertitel") }
        menuBack()
        screen.waitUntil(5_000) { !menuOpen() }
        assertEquals("Fokus wieder auf …", "Mehr", focusedLabel())
    }

    /**
     * Mitteilungen auf dem Fernseher (Apple TV `NotificationsView.page`, B145-I; Plan-Apple-B147 U7): Seite im Aufbau der Einstellungen ohne Knopf im
     * Kopf; oben die Zeilen "Alle als gelesen markieren" und "Alle entfernen", darunter je Mitteilung eine Zeile ueber die Breite. Der Fokus beginnt auf
     * der ersten Mitteilung. Langes Druecken zeigt das Menue an der Zeile; "Entfernen" nimmt sie fort, der Fokus geht auf die nachgerueckte. Auswaehlen
     * oeffnet den Titel, zurueck liegt der Fokus wieder auf der Mitteilung. Nach "Alle als gelesen markieren" geht die Zeile, der Fokus steht auf "Alle
     * entfernen"; das leert die Seite, der Fokus steht dann auf dem gewaehlten Reiter der oberen Leiste (beim zweiten Mal geoeffnet aus "Filme": ein
     * Fokus auf "Start" wechselte den Reiter). Bilder tv-mitteilungen-leer, tv-mitteilungen, tv-mitteilungen-menue.
     */
    @Test fun mitteilungenAufDemFernseher() {
        debug("/__debug/reset?seerr=1")
        debug("/__debug/requests?count=3&open=3") // drei Filme (TMDB 90001 bis 90003), von demo, warten
        signIn()
        connectSeerr()
        val lists = { Regex("\"listRequests\":(\\d+)").find(log())?.groupValues?.get(1)?.toInt() ?: 0 }
        val note = hasText("Anfrage genehmigt", substring = true) and hasClickAction()
        val notes = { screen.onAllNodes(note).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top } }
        // Ueber die Profilkarte; jedes Oeffnen gleicht ausdruecklich mit Seerr ab
        val open = {
            val before = lists()
            screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle(800)
            screen.waitUntil(5_000) { menuOpen() }
            screen.onNode(hasText("Mitteilungen") and hasClickAction() and inMenu).performSemanticsAction(SemanticsActions.OnClick)
            settle(800)
            waitPumped { lists() > before }
            settle(800)
        }
        // Erster Abgleich: still, nichts aus der Vergangenheit
        open()
        waitText("Keine Mitteilungen")
        assertTrue("Titel der Seite", screen.onAllNodes(hasText("Mitteilungen")).fetchSemanticsNodes().isNotEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-mitteilungen-leer.png")
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)

        // Seerr genehmigt die drei Anfragen: drei Mitteilungen, neueste zuerst
        (1..3).forEach { debug("/__debug/request?id=$it&status=2") }
        // Diesmal aus einem anderen Reiter als dem ersten: am Ende muss der Fokus auf ihm stehen, nicht auf "Start"
        // (Zurueck fuehrt aus dem Inhalt in die Leiste, von dort nach rechts)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        runCatching { screen.waitUntil(5_000) { settle(100); focusedLabel().startsWith("Start") } }
            .onFailure { throw AssertionError("Zurueck fuehrt in die Leiste: '${focusedLabel()}'", it) }
        key(Key.DirectionRight)
        runCatching { screen.waitUntil(5_000) { settle(100); selected("Filme") } }
            .onFailure { throw AssertionError("Reiter Filme: Fokus '${focusedLabel()}'", it) }
        settle(800)
        open()
        runCatching { waitPumped { notes().size == 3 } }.onFailure { throw AssertionError("Drei Mitteilungen: ${notes().map { label(it) }}", it) }
        settle(800)
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        val first = notes().first()
        runCatching { screen.waitUntil(5_000) { focusedLabel() == label(first) } }
            .onFailure { throw AssertionError("Fokus beginnt auf der ersten Mitteilung '${label(first)}': '${focusedLabel()}'", it) }
        assertTrue("Ungelesen mit Punkt: '${label(first)}'", label(first).startsWith("Ungelesen"))
        assertTrue("Zeile ueber die Breite: ${first.boundsInRoot} / $width", first.boundsInRoot.width > width * 0.8f)
        assertTrue("Kein Knopf Mehr im Kopf", screen.onAllNodes(hasContentDescription("Mehr") and hasClickAction()).fetchSemanticsNodes().isEmpty())
        val markAll = hasText("Alle als gelesen markieren") and hasClickAction()
        val removeAll = hasText("Alle entfernen") and hasClickAction()
        val bulk = listOf(markAll, removeAll).map { screen.onNode(it).fetchSemanticsNode().boundsInRoot }
        assertTrue("Die Aktionen stehen als Zeilen ueber den Mitteilungen: $bulk / ${first.boundsInRoot}",
            bulk[0].bottom <= bulk[1].top && bulk[1].bottom <= first.boundsInRoot.top)
        settle(400)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-mitteilungen.png")

        // Langes Druecken: Menue an der Zeile; "Entfernen" nimmt die Mitteilung fort, der Fokus geht auf die nachgerueckte
        val second = label(notes()[1])
        screen.onNode(isFocused()).performSemanticsAction(SemanticsActions.OnLongClick)
        settle(800)
        screen.waitUntil(5_000) { menuOpen() && panelFocus().isNotEmpty() }
        assertEquals("Aktionen der Mitteilung", listOf("Als gelesen markieren", "Entfernen"), menuRows())
        settle(400)
        captureScreenRoboImage("build/outputs/roborazzi/tv-mitteilungen-menue.png")
        screen.onNode(hasText("Entfernen") and hasClickAction() and inMenu).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(5_000) { !menuOpen() && notes().size == 2 }
        runCatching { screen.waitUntil(5_000) { settle(100); focusedLabel() == second } }
            .onFailure { throw AssertionError("Fokus auf der nachgerueckten Mitteilung '$second': '${focusedLabel()}'", it) }

        // Auswaehlen oeffnet den Titel (bei Seerr) und merkt die Mitteilung als gelesen; zurueck liegt der Fokus wieder auf ihr
        val tmdb = Regex("Anfrage (9000\\d)").find(second)?.groupValues?.get(1).orEmpty()
        key(Key.DirectionCenter)
        waitText("Anfrage $tmdb")
        waitPumped { screen.onAllNodes(note).fetchSemanticsNodes().isEmpty() }
        settle(1000)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        runCatching { screen.waitUntil(10_000) { settle(100); focusedLabel().contains("Anfrage $tmdb") && focusedLabel().contains("Anfrage genehmigt") } }
            .onFailure { throw AssertionError("Zurueck auf der Mitteilung zu $tmdb: '${focusedLabel()}'", it) }
        assertTrue("Gelesen, ohne Punkt: '${focusedLabel()}'", !focusedLabel().startsWith("Ungelesen"))

        // Nach oben zu den Aktionen. "Alle als gelesen markieren" geht danach, der Fokus steht auf "Alle entfernen"
        key(Key.DirectionUp)
        assertEquals("Alle entfernen", focusedLabel())
        key(Key.DirectionUp)
        assertEquals("Alle als gelesen markieren", focusedLabel())
        key(Key.DirectionCenter)
        screen.waitUntil(5_000) { screen.onAllNodes(markAll).fetchSemanticsNodes().isEmpty() }
        assertEquals(0, model().notifications.state.value.notice)
        runCatching { screen.waitUntil(5_000) { settle(100); focusedLabel() == "Alle entfernen" } }
            .onFailure { throw AssertionError("Fokus auf Alle entfernen: '${focusedLabel()}'", it) }
        key(Key.DirectionCenter)
        waitText("Keine Mitteilungen")
        assertTrue(model().notifications.state.value.items.isEmpty())
        // Die leere Seite hat nichts, was den Fokus nimmt: er steht in der oberen Leiste (nicht nirgends); Zurueck schliesst die Seite
        runCatching { screen.waitUntil(5_000) { settle(100); focusInBar() } }
            .onFailure { throw AssertionError("Fokus in der Leiste, wenn die Seite leer ist: '${focusedLabel()}'", it) }
        // Auf dem gewaehlten Reiter: laege er auf einem anderen, wechselte die Leiste nach kurzer Ruhe dorthin und die Seite waere fort
        settle(1200)
        assertTrue("Fokus auf dem gewaehlten Reiter: '${focusedLabel()}'", focusedLabel().contains("Filme"))
        assertTrue("Der Reiter bleibt", selected("Filme"))
        assertTrue("Die leere Seite bleibt stehen", screen.onAllNodes(hasText("Keine Mitteilungen")).fetchSemanticsNodes().isNotEmpty())
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(900)
        assertTrue("Zurueck schliesst die leere Seite", screen.onAllNodes(hasText("Keine Mitteilungen")).fetchSemanticsNodes().isEmpty())
    }

    private val http = OkHttpClient()
    private fun debug(path: String) =
        http.newCall(Request.Builder().url("${mock.trimEnd('/')}$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
    private fun log() = http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/state").build()).execute().use { it.body?.string().orEmpty() }
    /** Laesst beide Uhren laufen (Abfrage und Uebernahme warten auf dem Hauptfaden bzw. in Effekten der Oberflaeche), dann die Bedingung. */
    private fun waitPumped(ms: Long = 20_000, cond: () -> Boolean) = screen.waitUntil(ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        screen.mainClock.advanceTimeBy(200)
        cond()
    }
    private fun tab(title: String) = screen.onNode(hasContentDescription(title) and hasClickAction() and hasAnyAncestor(hasTestTag("tvTopBar")))
    private fun selected(title: String) = tab(title).fetchSemanticsNode().config.getOrElse(SemanticsProperties.Selected) { false }
    /** Die obere Leiste ist verborgen (Unterseite, Fokus im Inhalt). */
    private fun concealed(): Boolean = screen.onNode(hasTestTag("tvTopBar")).fetchSemanticsNode().config.getOrElse(TvBarConcealed) { false }
    private fun focusInBar(): Boolean = screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("tvTopBar"))).fetchSemanticsNodes().isNotEmpty()
    private fun density(): Float = screen.activity.resources.displayMetrics.density
    private fun shot(name: String): Bitmap {
        val path = "build/outputs/roborazzi/$name.png"
        screen.onRoot().captureRoboImage(path)
        return BitmapFactory.decodeFile(path)
    }
    /**
     * Helligkeit im linken Innenrand eines Reiters (vor dem Symbol: weder Schrift noch Symbol), 0 bis 255. Die helle Linse des gewaehlten Reiters hebt
     * sie deutlich an. Nur vergleichbar mit demselben Reiter oder einem Nachbarn in der Mitte: das Glas ist an den Enden der Kapsel heller.
     */
    private fun lens(img: Bitmap, title: String): Double {
        val b = tab(title).fetchSemanticsNode().boundsInRoot
        val d = density()
        var sum = 0.0
        var n = 0
        for (y in (b.center.y - 6 * d).toInt()..(b.center.y + 6 * d).toInt()) for (x in (b.left + 4 * d).toInt()..(b.left + 10 * d).toInt()) {
            val c = img.getPixel(x, y)
            sum += (((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255)) / 3.0
            n++
        }
        return sum / n
    }

    /**
     * Apple Build 101.1: als gewaehlt erscheint sofort der Reiter mit dem Fokus, nicht erst nach dem Seitenwechsel (vorher zog die Auswahl hinter dem
     * Fokus her). Mitten im Wechsel (Fokus auf "Filme", die Seite ist noch "Start") traegt "Start" keine Linse mehr; liegt der Fokus im Inhalt, traegt
     * der Reiter der Seite sie. Bild tv-reiter-fokus.
     */
    @Test fun reiterFolgtDemFokus() {
        signIn()
        // Fokus im Inhalt: "Start" ist gewaehlt und traegt die Linse (zugleich die Probe, dass die Messung sie findet)
        key(Key.DirectionDown)
        settle(700)
        val resting = shot("tv-reiter-inhalt")
        key(Key.DirectionUp)
        screen.waitUntil(5_000) { focusedLabel().startsWith("Start") }

        // Nach rechts, die Uhr angehalten: der Fokus liegt auf "Filme", die Seite wechselt erst nach kurzer Ruhe (220 ms); nach 200 ms ist der weisse
        // Platz von "Start" verblasst (Motion.focus, 150 ms ab dem naechsten Bild). Taste ohne Haltezeit (`pressKey` hielte sie 50 ms, die Uhr liefe
        // dabei weiter)
        screen.mainClock.autoAdvance = false
        screen.onRoot().performKeyInput { keyDown(Key.DirectionRight); keyUp(Key.DirectionRight) }
        screen.mainClock.advanceTimeBy(200)
        assertTrue("Fokus auf Filme: '${focusedLabel()}'", focusedLabel().startsWith("Filme"))
        assertTrue("Seite noch Start", selected("Start") && !selected("Filme"))
        val moving = shot("tv-reiter-fokus")
        // "Start" mit sich selbst verglichen (dieselbe Stelle, dieselbe Seite dahinter): das Glas ist am Ende der Kapsel heller als in der Mitte
        assertTrue("Start ohne Linse, sobald der Fokus auf Filme liegt: ${lens(resting, "Start")} mit Linse / ${lens(moving, "Start")}",
            lens(resting, "Start") - lens(moving, "Start") >= 12)
        screen.mainClock.advanceTimeBy(400)
        screen.mainClock.autoAdvance = true
        settle(600)
        assertTrue("Seite Filme", selected("Filme") && !selected("Start"))
        waitText(" Titel")
        // In das Raster: jetzt traegt "Filme" die Linse
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        settle(500)
        val grid = shot("tv-reiter-filme")
        assertTrue("Linse an Filme: ${lens(grid, "Filme")} / ${lens(grid, "Serien")}", lens(grid, "Filme") - lens(grid, "Serien") >= 12)
    }

    /**
     * Apple Build 98/100.5 auf dem Fernseher: laeuft auf einem anderen Geraet des Kontos etwas, steht "Hier fortsetzen" mit Pause/Abspielen links in der
     * oberen Leiste, die Reiter ruecken nach rechts (nichts liegt ueber ihnen). Mit der Fernbedienung: Pause auf dem anderen Geraet, dann uebernehmen;
     * danach ist das Angebot fort und der Fokus auf dem gewaehlten Reiter. Bilder tv-fortsetzen-leiste, tv-fortsetzen-pausiert.
     */
    @Test fun hierFortsetzenAnDerLeiste() {
        debug("/__debug/reset")
        debug("/__debug/session?clear=1")
        debug("/__debug/session?device=Lenas%20iPad&user=other")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        try {
            signIn()
            val offer = hasContentDescription("Auf diesem Gerät fortsetzen", substring = true) and hasClickAction()
            waitPumped { screen.onAllNodes(offer).fetchSemanticsNodes().isNotEmpty() }
            settle(900)
            assertTrue("ein fremdes Konto wird nicht angeboten", screen.onAllNodes(hasContentDescription("Lenas iPad", substring = true)).fetchSemanticsNodes().isEmpty())
            // Neben der Kapsel, nicht darunter: das Angebot endet vor "Start", alle Reiter liegen rechts davon, auf derselben Hoehe
            val o = screen.onNode(hasTestTag("tvHandoffOffer")).fetchSemanticsNode().boundsInRoot
            listOf("Start", "Filme", "Serien", "Anfragen", "Suche").forEach { t ->
                val b = tab(t).fetchSemanticsNode().boundsInRoot
                assertTrue("$t rechts neben dem Angebot: $b / $o", b.left >= o.right)
                assertTrue("$t auf der Hoehe des Angebots", b.center.y in o.top..o.bottom)
            }
            shot("tv-fortsetzen-leiste")

            // Von "Start" nach links: Pause/Abspielen, dann "Hier fortsetzen"
            assertTrue(focusedLabel().startsWith("Start"))
            key(Key.DirectionLeft)
            assertEquals("Auf „Wohnzimmer Apple TV“ pausieren", focusedLabel())
            key(Key.DirectionCenter)
            waitPumped { log().contains("\"RemotePlaystate\"") && log().contains("\"Command\":\"Pause\"") }
            waitPumped { focusedLabel() == "Auf „Wohnzimmer Apple TV“ abspielen" }
            settle(400)
            shot("tv-fortsetzen-pausiert")

            key(Key.DirectionLeft)
            assertTrue("Fokus auf Hier fortsetzen: '${focusedLabel()}'", focusedLabel().startsWith("Auf diesem Gerät fortsetzen") &&
                focusedLabel().contains("Wohnzimmer Apple TV"))
            key(Key.DirectionCenter)
            waitPumped { log().contains("\"RemoteStop\"") }
            var started: Intent? = null
            waitPumped {
                started = started ?: shadowOf(screen.activity).nextStartedActivity
                started != null
            }
            val intent = started!!
            assertEquals("dev.jellycloud.player.playback.PlayerActivity", intent.component?.className)
            val startMs = intent.getLongExtra("startMs", -1)
            assertTrue("Start an der Stelle des anderen Geraets: $startMs", startMs in 595_000..700_000)
            // Uebernommen: das Angebot ist fort, der Fokus liegt auf dem gewaehlten Reiter (nicht nirgends)
            waitPumped { screen.onAllNodes(offer).fetchSemanticsNodes().isEmpty() }
            settle(600)
            val focus = focusedLabel()
            assertTrue("Fokus auf einem Reiter: '$focus'", listOf("Suche", "Start", "Filme", "Serien", "Anfragen").any { focus.startsWith(it) })
            // Der Player oeffnet und schliesst wie ueblich (die Huelle gilt danach nicht mehr als belegt)
            val player = Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
            player.get().closeFromHost()
            waitPumped { !PlaybackHost.isActive }
            player.pause().stop().destroy()
        } finally {
            debug("/__debug/session?clear=1")
            debug("/__debug/reset?all=1")
        }
    }

    /** Nach einem Profilwechsel gehoeren "Hier fortsetzen" und Pause/Abspielen zum neuen Profil: beide tun, was sie sagen. */
    @Test fun hierFortsetzenNachProfilwechsel() {
        debug("/__debug/reset")
        debug("/__debug/session?clear=1")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        try {
            signIn()
            val offer = hasContentDescription("Auf diesem Gerät fortsetzen", substring = true) and hasClickAction()
            waitPumped { screen.onAllNodes(offer).fetchSemanticsNodes().isNotEmpty() }
            // Ein zweites Profil: derselbe Testserver unter seinem anderen Namen
            val first = model().account.value!!
            val other = first.copy(url = first.url.replace("127.0.0.1", "localhost"))
            onMain {
                model().accounts.add(other)
                model().accounts.activate(first.id)
            }
            screen.runOnUiThread { model().switchAccount(other) }
            waitPumped { model().account.value?.id == other.id }
            settle(900)
            val pause = hasContentDescription("Auf „Wohnzimmer Apple TV“ pausieren") and hasClickAction()
            waitPumped { screen.onAllNodes(pause).fetchSemanticsNodes().isNotEmpty() }
            screen.onNode(pause).performClick()
            waitPumped { log().contains("\"Command\":\"Pause\"") }
            screen.onNode(offer).performClick()
            waitPumped { log().contains("\"RemoteStop\"") }
        } finally {
            debug("/__debug/session?clear=1")
            debug("/__debug/reset?all=1")
        }
    }

    /**
     * Mehrere Geraete: "Hier fortsetzen" nennt das erste "und 1 weitere", ohne Pause/Abspielen (unklar, welches gemeint waere); ein Druck fragt in einer
     * Glaskarte unter dem Knopf (links buendig, er steht links), von welchem Geraet. Bild tv-fortsetzen-auswahl.
     */
    @Test fun hierFortsetzenMehrereGeraete() {
        debug("/__debug/reset")
        debug("/__debug/session?clear=1")
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        debug("/__debug/session?device=Arbeitszimmer%20Mac&at=300")
        try {
            signIn()
            val offer = hasContentDescription("Auf diesem Gerät fortsetzen", substring = true) and hasClickAction()
            waitPumped { screen.onAllNodes(offer).fetchSemanticsNodes().isNotEmpty() }
            settle(900)
            assertTrue("kein Pause/Abspielen bei mehreren", screen.onAllNodes(hasContentDescription("pausieren", substring = true)).fetchSemanticsNodes().isEmpty())
            // Lage des Knopfs ohne Fokus (mit ihm ist er vergroessert; die Karte richtet sich nach seinem Platz)
            val button = screen.onNode(offer).fetchSemanticsNode().boundsInRoot
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            key(Key.DirectionLeft)
            assertTrue("Fokus auf Hier fortsetzen: '${focusedLabel()}'", focusedLabel().startsWith("Auf diesem Gerät fortsetzen"))
            key(Key.DirectionCenter)
            settle(800)
            screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isNotEmpty() }
            waitText("Von welchem Gerät fortsetzen?")
            assertTrue(screen.onAllNodes(hasText("Wohnzimmer Apple TV") and hasAnyAncestor(hasTestTag("tvMenu"))).fetchSemanticsNodes().isNotEmpty())
            assertTrue(screen.onAllNodes(hasText("Arbeitszimmer Mac") and hasAnyAncestor(hasTestTag("tvMenu"))).fetchSemanticsNodes().isNotEmpty())
            screen.waitUntil(5_000) { panelFocus().isNotEmpty() }
            settle(600)
            val card = screen.onNode(hasTestTag("tvMenu")).fetchSemanticsNode().boundsInRoot
            with(screen.density) {
                assertEquals("Karte unter dem Knopf", button.bottom + 11.dp.toPx(), card.top, 3f)
                assertEquals("linke Kante am Knopf", maxOf(button.left - 9.dp.toPx(), 30.dp.toPx()), card.left, 3f)
            }
            captureScreenRoboImage("build/outputs/roborazzi/tv-fortsetzen-auswahl.png")
            // Zurueck schliesst die Karte, ohne etwas zu uebernehmen
            androidx.test.espresso.Espresso.pressBack()
            settle(600)
            assertTrue("Karte zu", screen.onAllNodes(hasTestTag("tvMenu")).fetchSemanticsNodes().isEmpty())
            assertTrue("nichts angehalten", !log().contains("\"RemoteStop\""))
        } finally {
            debug("/__debug/session?clear=1")
            debug("/__debug/reset?all=1")
        }
    }

    /** Im Startbildschirm des Fernsehers: die Activity nimmt LEANBACK_LAUNCHER an, die App hat ein Banner. */
    @Test fun startbildschirmDesFernsehers() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, 0)
        assertTrue("LEANBACK_LAUNCHER", found.any { it.activityInfo.name.endsWith(".MainActivity") })
        assertTrue("Banner", context.applicationInfo.banner != 0)
    }
}
