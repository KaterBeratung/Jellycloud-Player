package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.security.MessageDigest

/**
 * Niedrige Bildschirme (Handy quer, kleines Handy, geteilter Bildschirm, kleines Tablet quer) und die drei Tasten unten: was zum Bedienen noetig ist, steht
 * im Bild. Die Detailseite oeffnet mit "Abspielen" ueber der Reiterleiste; der aufgeklappte Stapel "Neu verfügbar" rollt bis zu "Alle schließen", und das
 * Banner dahinter weicht ihm. Gegen den Testserver. Bilder quer-*.png, klein-*.png, geteilt-*.png, tasten-*.png und tablet-quer-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-night-xhdpi")
class SmallWindowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()

    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1&all=1")
    }
    @After fun aufraeumen() {
        if (mock.isEmpty()) return
        debug("/__debug/reset?seerr=1&all=1")
        debug("/__debug/session?clear=1")
    }

    private fun model() = ViewModelProvider(screen.activity)[AppModel::class.java]
    private val main get() = shadowOf(Looper.getMainLooper())
    /** Wartet auf `ok` und arbeitet dabei die Schlange des Hauptthreads ab (die Antworten des Netzes setzen dort fort). */
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (true) {
            main.idle()
            screen.mainClock.advanceTimeBy(20)
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                shot("quer-fehler")
                throw AssertionError("$what: nach 20 s nicht erreicht (Bild quer-fehler.png)")
            }
            Thread.sleep(20)
        }
    }
    private fun settle() {
        main.idle()
        screen.mainClock.advanceTimeBy(1200)
        screen.waitForIdle()
        main.idle()
    }
    private fun shot(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    private fun nodes(m: SemanticsMatcher) = screen.onAllNodes(m).fetchSemanticsNodes(false)
    private fun bounds(m: SemanticsMatcher): Rect = nodes(m).first().boundsInRoot
    private fun barTop() = bounds(hasTestTag("tabBar")).top

    /**
     * Die Leisten des Systems wie auf einem Geraet (ohne sie haelt die Testumgebung keinen Platz frei). `bottom`: 24 dp mit Gesten, 48 mit den drei Tasten;
     * `bar`: so weit ueber dem Rand beginnt dann die Reiterleiste; `top`: die Statusleiste, 0 in der unteren Haelfte eines geteilten Bildschirms.
     */
    private fun systemBars(bottom: Int, bar: Int, top: Int = 24) {
        val dp = screen.density.density
        val bars = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (top * dp).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (bottom * dp).toInt())).build()
        screen.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(screen.activity.window.decorView, bars) }
        settle()
        assertEquals("die Reiterleiste steht ueber ihnen", screen.onRoot().fetchSemanticsNode().boundsInRoot.bottom - bar * dp, barTop(), 1f)
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        until("Startseite") { nodes(hasTestTag("heroSlide")).isNotEmpty() }
        settle()
    }

    /** Bis 1.2.127 war das Bild oben hoeher als der Bildschirm: zu sehen war nur sein leerer oberer Teil. */
    @Test fun detailseiteQuer() { opensWithPlay("quer-detailseite") }

    /** Bei einer Folge steht das Logo der Serie noch ueber ihrem Titel. */
    @Test fun folgeQuer() { opensWithPlay("quer-folge", "ep:Starfall Station:1:4", seriesLogo) }

    /** Bis 1.2.127 stand der Hauptknopf unter einem Logo zum Teil hinter der Reiterleiste. */
    @Test @Config(qualifiers = "de-rDE-w320dp-h568dp-port-night-xhdpi")
    fun detailseiteAufKleinemHandy() { opensWithPlay("klein-detailseite") }

    /** Geteilter Bildschirm: der Titel beginnt auf der Hoehe des Zurueck-Knopfs und steht zwischen ihm und "…". */
    @Test @Config(qualifiers = "de-rDE-w360dp-h365dp-port-night-xhdpi")
    fun detailseiteImGeteiltenBildschirm() = standsBetweenButtons(opensWithPlay("geteilt-detailseite"))

    @Test @Config(qualifiers = "de-rDE-w360dp-h365dp-port-night-xhdpi")
    fun folgeImGeteiltenBildschirm() = standsBetweenButtons(opensWithPlay("geteilt-folge", "ep:Starfall Station:1:4", seriesLogo))

    /** Mit den drei Tasten steht die Reiterleiste 32 dp hoeher als mit Gesten. */
    @Test @Config(qualifiers = "de-rDE-w360dp-h390dp-port-night-xhdpi")
    fun detailseiteMitDreiTasten() { opensWithPlay("tasten-detailseite", buttons = true) }

    /** Bis 1.2.127 lag "Gesehen" hier zum groessten Teil hinter der Reiterleiste: ein Tipp darauf oeffnete "Start". */
    @Test @Config(qualifiers = "de-rDE-sw600dp-w960dp-h600dp-land-night-xhdpi")
    fun detailseiteAufKleinemTablet() { opensWithPlay("tablet-quer-detailseite") }

    @Test @Config(qualifiers = "de-rDE-sw600dp-w960dp-h600dp-land-night-xhdpi")
    fun folgeAufKleinemTablet() { opensWithPlay("tablet-quer-folge", "ep:Starfall Station:1:4", seriesLogo) }

    /** Unter dem Banner bleibt die Ueberschrift der ersten Reihe zu sehen; bis 1.2.127 lag sie mit den drei Tasten hinter der Reiterleiste. */
    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-port-night-xhdpi")
    fun ersteReiheUeberDerLeiste() {
        signIn()
        systemBars(24, 88)
        firstRowAboveBar("gesten-startseite")
        systemBars(48, 120)
        firstRowAboveBar("tasten-startseite")
    }

    /** Die untere Haelfte hat keine Statusleiste; bis 1.2.128 lag die Ueberschrift dort halb hinter der Reiterleiste. */
    @Test @Config(qualifiers = "de-rDE-w360dp-h390dp-port-night-xhdpi")
    fun ersteReiheImGeteiltenBildschirm() {
        signIn()
        systemBars(24, 88, top = 0)
        firstRowAboveBar("geteilt-startseite")
    }

    private fun firstRowAboveBar(image: String) {
        shot(image)
        val title = bounds(hasText("Weiterschauen") and isHeading())
        assertTrue("$image: Ueberschrift $title ueber der Reiterleiste (ab ${barTop()})", title.height > 0f && title.bottom <= barTop())
    }

    private fun standsBetweenButtons(title: Rect) {
        fun button(name: String) = nodes(hasContentDescription(name) and hasClickAction()).last().boundsInRoot
        val back = button("Zurück")
        val more = button("Mehr")
        assertTrue("Titel $title auf der Hoehe der Knoepfe $back, sonst prueft der Test nichts", title.top < back.bottom)
        assertTrue("Titel $title zwischen $back und $more", title.left >= back.right && title.right <= more.left)
    }

    private val filmLogo = hasContentDescription("Aurora Protocol") and isHeading()
    private val seriesLogo = hasContentDescription("Zur Serie Starfall Station") and hasClickAction()

    /** Oeffnet eine angefangene Folge oder einen Film mit Logo, `buttons`: mit den drei Tasten unten; liefert, wo das Logo steht. */
    private fun opensWithPlay(image: String, item: String = "movie:Aurora Protocol", logo: SemanticsMatcher = filmLogo, buttons: Boolean = false): Rect {
        debug("/__debug/logo?png=1") // Coil dekodiert die SVG-Logos des Testservers nicht
        signIn()
        if (buttons) systemBars(48, 120)
        val play = hasClickAction() and hasContentDescription("Fortsetzen", substring = true) // angefangen; der Knopf selbst zeigt nur die Restzeit
        val home = (nodes(play) + nodes(logo)).map { it.id }.toSet() // die Startseite bleibt unter der Seite stehen
        fun opened(m: SemanticsMatcher) = nodes(m).lastOrNull { it.id !in home }?.boundsInRoot
        val id = MessageDigest.getInstance("MD5").digest(item.toByteArray()).joinToString("") { "%02x".format(it) }
        screen.runOnUiThread { ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Detail(id)) }
        until("Detailseite mit Logo") { opened(play) != null && opened(logo) != null }
        settle()
        shot(image) // Coil blendet das Logo ab dem ersten Zeichnen ein (320 ms in echter Zeit): die zweite Aufnahme zeigt es
        Thread.sleep(500)
        settle()
        shot(image)
        val button = opened(play)!!
        val title = opened(logo)!!
        // "Gesehen" daneben ist gleich hoch und steht in derselben Reihe
        assertTrue("Abspielen $button ueber der Reiterleiste (ab ${barTop()})", button.height > 0f && button.bottom <= barTop())
        assertTrue("Logo $title ganz im Bild, ueber dem Knopf", title.top > 0f && title.bottom < button.top)
        return title
    }

    /** Bis 1.2.127 lagen "Weniger anzeigen" und "Alle schließen" hinter der Leiste: zu gingen nur einzelne Karten. */
    @Test fun stapelRolltBisZumEnde() {
        debug("/__debug/requests?count=5&open=5") // Anfragen 1-5: Filme 90001-90005 von demo, wartend
        signIn()
        onMain { model().seerr.connect(mock, "demo", "demo") }
        until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().notifications.state.value.active }
        sync() // erster Abgleich: still
        for (id in 1..5) {
            debug("/__debug/request?id=$id&status=5")
            debug("/__debug/media?tmdb=${90000 + id}&status=5")
        }
        sync()
        val card = hasTestTag("availableHintOpen") and hasClickAction()
        until("Stapel") { nodes(card).size == 1 }
        assertTrue("das Banner ist bedienbar", bannerTakesTaps())
        screen.onNode(card).performClick()
        settle()
        shot("quer-stapel-offen")
        assertTrue("aufgeklappt weicht das Banner", !bannerTakesTaps())

        // Mit dem Finger bis ans Ende: nur der Stapel rollt, die Seite darunter bleibt stehen
        val firstCard = bounds(card).top
        val closeAll = hasText("Alle schließen") and hasClickAction()
        swipeUp()
        shot("quer-stapel-ende")
        val button = bounds(closeAll)
        assertTrue("Alle schließen $button ueber der Reiterleiste (ab ${barTop()})", button.height > 0f && button.bottom <= barTop())
        assertEquals("die Seite darunter", 0f, bounds(hasTestTag("heroSlide")).top, 0.5f)

        // Zu- und wieder aufgeklappt beginnt er oben
        screen.onNode(hasText("Weniger anzeigen") and hasClickAction()).performClick()
        settle()
        screen.onNode(card).performClick()
        settle()
        assertEquals("erste Karte", firstCard, bounds(card).top, 1f)
        swipeUp()

        // Steht "Läuft auf …" ueber der Leiste, endet er darueber (1.2.129: ihr Platz kommt aus `standingCapsuleSpace`)
        debug("/__debug/session?device=Wohnzimmer%20Apple%20TV&at=600")
        val capsule = hasContentDescription("Läuft auf Wohnzimmer Apple TV", substring = true) and hasClickAction()
        until("Kapsel") { nodes(capsule).isNotEmpty() }
        settle()
        val hint = bounds(hasTestTag("availableHint"))
        repeat(3) {
            screen.onRoot().performTouchInput { swipe(Offset(centerX, hint.bottom - 20f), Offset(centerX, hint.top + 20f), 300) }
            settle()
        }
        shot("quer-stapel-kapsel")
        val above = bounds(closeAll)
        assertTrue("Alle schließen $above ueber der Kapsel (ab ${bounds(capsule).top})", above.height > 0f && above.bottom <= bounds(capsule).top)
        screen.onNode(closeAll).performClick()
        settle()
        assertTrue("Hinweis zu", nodes(hasTestTag("availableHint")).isEmpty())
        assertTrue("das Banner ist wieder da", bannerTakesTaps())
    }

    private fun swipeUp() = repeat(3) {
        screen.onRoot().performTouchInput { swipe(Offset(centerX, height * 0.7f), Offset(centerX, height * 0.2f), 300) }
        settle()
    }

    private fun bannerTakesTaps() = nodes(hasTestTag("heroSlide")).any { SemanticsProperties.Disabled !in it.config }

    /** Ein ausdruecklicher Abgleich der Mitteilungen, als Aufgabe auf dem Hauptthread wie in der App. */
    private fun sync() {
        var job: Job? = null
        screen.runOnUiThread { job = model().viewModelScope.launch { model().syncNotifications(force = true) } }
        until("Abgleich") { job?.isCompleted == true }
        settle()
    }
}
