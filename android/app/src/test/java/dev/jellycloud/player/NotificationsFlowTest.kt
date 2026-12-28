package dev.jellycloud.player

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.app.SystemNotifications
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.ui.seerr.RequestsStore
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Mitteilungen (K13) gegen den Seerr-Nachbau des Testservers: der erste Abgleich ist still; eine genehmigte Anfrage ergibt genau einen Eintrag mit rotem
 * Punkt am Profilsymbol und "1 neue" im Profilmenue; Antippen oeffnet den Titel und merkt ihn als gelesen; mit eingeschalteten Mitteilungen des Systems
 * zeigt Android eine Mitteilung ohne Namen anderer, deren Antippen zum Titel fuehrt; "Alle entfernen" leert die Liste.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1000dp-port-night-xxhdpi")
class NotificationsFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()

    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
    /** Wie oft Seerr die Liste der Anfragen geliefert hat (Zaehler des Testservers). */
    private fun requestLog(): Int = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { r ->
        Regex("\"listRequests\":(\\d+)").find(r.body?.string().orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
    }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1")
        debug("/__debug/requests?count=1&open=1") // Anfrage 1: ein Film (TMDB 90001), von demo, wartet
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /** Oeffnet die Mitteilungen ueber das Profilmenue (jedes Oeffnen gleicht ausdruecklich ab) und wartet, bis der Abgleich bei Seerr war. */
    private fun openNotifications() {
        val before = requestLog()
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Mitteilungen")
        screen.onNode(hasText("Mitteilungen") and hasClickAction()).performClick()
        screen.waitUntil(20_000) { requestLog() > before }
        screen.mainClock.advanceTimeBy(500)
        screen.waitForIdle()
    }

    private fun back() {
        screen.onNode(hasContentDescription("Zurück") and hasClickAction()).performClick()
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    /** Der rote Punkt sitzt auf dem Rand des Profilbilds (38 dp), oben rechts (Apple `person.crop.circle.badge`). Bis 1.2.127 schwebte er daneben. */
    private fun dotOnTheRim() {
        val image = BitmapFactory.decodeFile("build/outputs/roborazzi/mitteilungen-punkt.png")
        val button = screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].fetchSemanticsNode().boundsInRoot
        val red = (button.left.toInt() until button.right.toInt()).flatMap { x -> (button.top.toInt() until button.bottom.toInt()).map { y -> x to y } }.filter { (x, y) ->
            val p = image.getPixel(x, y)
            (p shr 16 and 0xff) > 200 && (p shr 8 and 0xff) < 100 && (p and 0xff) < 100
        }
        assertTrue("der Punkt ist zu sehen (${red.size})", red.size > 100)
        val dx = (red.minOf { it.first } + red.maxOf { it.first } + 1) / 2f - button.center.x
        val dy = (red.minOf { it.second } + red.maxOf { it.second } + 1) / 2f - button.center.y
        val rim = hypot(dx, dy) / screen.density.density
        assertTrue("oben rechts ($dx, $dy)", dx > 0 && dy < 0 && abs(dx + dy) < 4)
        assertEquals("Abstand von der Mitte des Bildes", 19f, rim, 1f)
    }

    @Test fun mitteilungenVonDerAenderungBisZumTitel() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().notifications.state.value.active }

        // Erster Abgleich: still, nichts aus der Vergangenheit
        openNotifications()
        waitText("Keine Mitteilungen")
        shot("mitteilungen-leer")
        back()

        // Seerr genehmigt die Anfrage: beim naechsten Oeffnen genau ein Eintrag, ungelesen
        debug("/__debug/request?id=1&status=2")
        openNotifications()
        waitText("Anfrage genehmigt")
        waitText("„Anfrage 90001“ wurde genehmigt und wird jetzt beschafft.")
        assertEquals(1, model().notifications.state.value.notice)
        shot("mitteilungen")
        back()
        // Roter Punkt am Profilsymbol (fuer TalkBack: "1 neue Mitteilung") und "1 neue" im Profilmenue
        screen.waitUntil(5_000) { screen.onAllNodes(hasContentDescription("1 neue Mitteilung", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("mitteilungen-punkt")
        dotOnTheRim()
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("1 neue")
        shot("mitteilungen-profilmenue")
        screen.onNode(hasText("Mitteilungen") and hasClickAction()).performClick()
        waitText("Anfrage genehmigt")

        // Antippen oeffnet den Titel (bei Seerr: nicht in der Mediathek) und merkt die Mitteilung als gelesen
        screen.onNode(hasText("Anfrage genehmigt") and hasClickAction()).performClick()
        waitText("Anfrage 90001")
        screen.waitUntil(5_000) { model().notifications.state.value.notice == 0 }
        back()
        back()

        // Mitteilungen des Systems an: die naechste Aenderung zeigt auch Android, ohne Ton und ohne Namen anderer; Antippen fuehrt zum Titel
        shadowOf(screen.activity.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        screen.runOnUiThread { model().notifications.setPreferences(model().notifications.preferences.copy(system = true)) }
        debug("/__debug/request?id=1&status=5")
        debug("/__debug/media?tmdb=90001&status=5")
        openNotifications()
        waitText("Dein angefragter Film ist jetzt verfügbar")
        val nm = screen.activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { screen.waitUntil(5_000) { shadowOf(nm).allNotifications.isNotEmpty() } }
        val shown = shadowOf(nm).allNotifications
        if (shown.isEmpty()) {
            val m = model()
            val err = runCatching { m.systemNotifications.deliver(m.notifications.state.value.items.take(1), m.account.value!!.id, true) }.exceptionOrNull()
            throw AssertionError("nichts gezeigt; items=${m.notifications.state.value.items.map { it.id + ":" + it.read }} visible=${dev.jellycloud.player.app.AppVisibility.visible.value} " +
                "prefs=${m.notifications.preferences} perm=${m.systemNotifications.permission(screen.activity)} " +
                "enabled=${nm.areNotificationsEnabled()} direkt=${err?.stackTraceToString()?.take(1500)} danach=${shadowOf(nm).allNotifications.size}")
        }
        assertEquals(1, shown.size)
        val note = shown.single()
        val title = note.extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = note.extras.getCharSequence("android.text")?.toString().orEmpty()
        assertEquals("Dein angefragter Film ist jetzt verfügbar", title)
        assertEquals("„Anfrage 90001“ wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden.", text)
        assertFalse("ohne Adresse des Servers", (title + text).contains(mock.substringAfter("://")))
        val intent = shadowOf(note.contentIntent).savedIntent
        val target = SystemNotifications.takeTarget(intent)
        assertEquals(90001, target?.tmdbId)
        back()
        screen.runOnUiThread { model().openNotification(target) }
        waitText("Anfrage 90001")
        screen.waitUntil(5_000) { model().notifications.state.value.notice == 0 }
        // Gelesen: Android nimmt die Mitteilung zurueck
        screen.waitUntil(5_000) { shadowOf(nm).allNotifications.isEmpty() }
        back()

        // "Mehr" > "Alle entfernen": die Liste ist leer und bleibt es
        openNotifications()
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        waitText("Alle entfernen")
        screen.onNode(hasText("Alle entfernen") and hasClickAction()).performClick()
        waitText("Keine Mitteilungen")
        assertTrue(model().notifications.state.value.items.isEmpty())
        assertTrue(gone("Anfrage genehmigt"))
    }

    /**
     * Im selben Profil meldet sich an derselben Adresse ein anderes Seerr-Konto an: die Mitteilungen des frueheren gehen, auch die des Systems, und der erste
     * Abgleich des neuen bleibt still. Bis 1.2.128 las der Naechste, was sein Vorgaenger angefragt hatte. Dasselbe Konto neu angemeldet: alles bleibt.
     */
    @Test fun anderesSeerrKontoSiehtDieMitteilungenNicht() {
        val nm = oneNotice()
        connect("demo")
        assertEquals("dasselbe Konto behaelt seine", 1 to 1, items().size to shadowOf(nm).allNotifications.size)

        debug("/__debug/requests?count=2&open=2&by=2") // was das andere Konto schon angefragt hat, ist nicht neu
        connect("demo2")
        assertEquals("nichts vom vorigen Konto", emptyList<String>(), items())
        screen.waitUntil(5_000) { shadowOf(nm).allNotifications.isEmpty() }
        assertTrue("die Einstellung bleibt", model().notifications.preferences.system)
    }

    /**
     * Ebenso, wenn erst die Pruefung es findet: Seerr wurde neu aufgesetzt und fuehrt denselben Jellyfin-Benutzer unter einer anderen Nummer. Bis 1.2.136 blieb
     * alles stehen, und dem neuen Konto standen die Mitteilungen des vorigen offen.
     */
    @Test fun diePruefungFindetEinAnderesKonto() {
        val nm = oneNotice()
        debug("/__debug/identity?user=7")
        checkSeerr(model())
        assertEquals(SeerrHub.Status.UNAUTHORIZED to emptyList<String>(), model().seerr.connection.value.status to items())
        screen.waitUntil(5_000) { shadowOf(nm).allNotifications.isEmpty() }
        debug("/__debug/requests?count=2&open=2&by=7")
        connect("demo")
        assertEquals("der erste Abgleich des neuen bleibt still", emptyList<String>(), items())
        debug("/__debug/request?id=2&status=2")
        onMain { model().syncNotifications(force = true) }
        screen.waitUntil(10_000) { items().size == 1 }
        assertEquals("nur seine eigene", 90002, model().notifications.state.value.items.single().tmdbId)
    }

    /**
     * "Anfragen" ist gerade nicht zu sehen und laedt noch die Titel des vorigen Kontos, als sich ein anderes anmeldet: dessen Mitteilungen gleichen nicht mit
     * den fremden Anfragen ab. Sonst ginge der gemerkte Stand seiner eigenen verloren, und ihre naechste Aenderung bliebe ohne Mitteilung.
     */
    @Test fun anfragenDesVorigenKontosKommenNichtInDieMitteilungen() {
        debug("/__debug/permissions?set=32") // beide sehen nur die eigenen Anfragen
        debug("/__debug/requests?count=1&open=1&by=2") // Anfrage 2, vom anderen Konto
        signIn()
        connect("demo")
        val store = RequestsStore().apply { afterAction = true }
        debug("/__debug/delay?seerr=/movie/")
        val loading = onMain { MainScope().launch { store.reload(model()) } }
        fun until(ok: () -> Boolean) = screen.waitUntil(20_000) { screen.waitForIdle(); ok() }
        until { store.requests.size == 1 }
        connect("demo2")
        debug("/__debug/delay?seerr=0")
        until { loading.isCompleted }
        debug("/__debug/request?id=2&status=2")
        onMain { model().syncNotifications(force = true) }
        assertEquals(listOf("seerr-2-approved"), items())
    }

    private fun items() = model().notifications.state.value.items.map { it.id }
    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }
    private fun connect(user: String) {
        onMain { model().seerr.connect(mock, user, "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().notifications.state.value.active }
        onMain { model().syncNotifications(force = true) }
    }
    /** Angemeldet und mit Seerr verbunden, eine Mitteilung in der App und eine in Android. */
    private fun oneNotice(): NotificationManager {
        signIn()
        connect("demo")
        shadowOf(screen.activity.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        screen.runOnUiThread { model().notifications.setPreferences(model().notifications.preferences.copy(system = true)) }
        debug("/__debug/request?id=1&status=2")
        onMain { model().syncNotifications(force = true) }
        val nm = screen.activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        screen.waitUntil(10_000) { items().size == 1 && shadowOf(nm).allNotifications.size == 1 }
        return nm
    }

    /**
     * Apple 116.7: "verfügbar" fuehrt zum Titel der Mediathek, auch wenn ihn die TMDB-Nummer dort nicht findet (der Film der Mediathek hat keine): dann
     * ueber die Angaben von Seerr (hier Name und Jahr). Nennt Seerr den Titel nicht vorhanden, bleibt es bei seiner Seite bei Seerr.
     */
    @Test fun verfuegbarFuehrtOhneTmdbNummerZurMediathek() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        // "Neon Harbor" (2022) liegt in der Mediathek ohne TMDB-Nummer; Seerr fuehrt denselben Film unter 90001
        fun open(state: SeerrState.State) {
            val profile = Notifications.profileKey(model().account.value!!.id)
            screen.runOnUiThread { model().openNotification(Notifications.Target("seerr-1-available", "movie", 90001, "Neon Harbor", profile, state)) }
            screen.mainClock.advanceTimeBy(800)
            screen.waitForIdle()
        }
        debug("/__debug/media?tmdb=90001&status=5&title=Neon%20Harbor&year=2022")
        open(SeerrState.State.AVAILABLE)
        waitText("A tense, beautifully shot story") // die Beschreibung der Mediathek
        assertTrue("nicht die Seite bei Seerr", gone("Ein Titel aus den gestellten Anfragen."))
        shot("mitteilung-verfuegbar-mediathek")
        back()
        // Seerr nennt ihn nicht (mehr) vorhanden: die Seite bei Seerr, auch wenn die Mitteilung "verfügbar" sagt
        debug("/__debug/media?tmdb=90001&status=2")
        open(SeerrState.State.AVAILABLE)
        waitText("Ein Titel aus den gestellten Anfragen.")
        assertTrue(gone("A tense, beautifully shot story"))
    }
}
