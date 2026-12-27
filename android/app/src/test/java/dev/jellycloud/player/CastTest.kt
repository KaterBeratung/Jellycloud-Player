package dev.jellycloud.player

import android.os.Looper
import android.view.InputEvent
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.CastEnd
import dev.jellycloud.player.app.CastHub
import dev.jellycloud.player.app.CastLink
import dev.jellycloud.player.app.CastPhase
import dev.jellycloud.player.app.CastState
import dev.jellycloud.player.app.CastState.ErrorCode
import dev.jellycloud.player.app.CastVolume
import dev.jellycloud.player.app.FakeCast
import dev.jellycloud.player.app.FakeCast.Companion.BEDROOM
import dev.jellycloud.player.app.FakeCast.Companion.LIVING
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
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
import org.robolectric.util.ReflectionHelpers
import java.security.MessageDigest
import java.time.Duration

/**
 * Uebertragen auf Chromecast in der Oberflaeche (Plan-Chromecast.md, Abschnitt 8) mit einem nachgebauten Geraet (`FakeCast`) gegen den Testserver: das Symbol
 * in jeder Kopfzeile, das Blatt mit den Geraeten, Kapsel und Karte ueber der Reiterleiste, Meldungen, Lautstaerketasten und die Einfuehrung. Der Zustand
 * einer laufenden Wiedergabe wird gesetzt (`CastHub.change`); ob die Knoepfe beim Fernseher ankommen, zeigt `CastFlowTest`. Bilder uebertragen-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class CastTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    private val fake = FakeCast()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            useTestAccounts(temp.root)
            AppModel.castHere = { true }
            AppModel.castDevices = { fake }
        }
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1&all=1")
        debug("/__debug/session?clear=1")
    }
    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/session?clear=1") }

    private fun model() = ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun cast() = model().cast
    /** Laesst beide Uhren laufen, die des Hauptfadens und die der Oberflaeche. */
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            screen.mainClock.advanceTimeBy(100)
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                shot("uebertragen-warten")
                throw AssertionError("$what: nicht erreicht (Bild uebertragen-warten.png), Stand ${cast().state.value}")
            }
            Thread.sleep(10)
        }
    }
    private fun nodes(m: SemanticsMatcher) = screen.onAllNodes(m).fetchSemanticsNodes(false)
    private fun shown(m: SemanticsMatcher) = nodes(m).isNotEmpty()
    private fun detailShown() = shown(hasContentDescription("Als gesehen markieren")) || shown(hasContentDescription("Als ungesehen markieren"))
    private fun has(text: String) = shown(hasText(text, substring = true))
    private fun button(name: String) = (hasContentDescription(name) or hasText(name)) and hasClickAction()
    private fun press(m: SemanticsMatcher) {
        screen.onAllNodes(m)[0].performClick()
        settle()
    }
    private fun settle(ms: Long = 1000) {
        shadowOf(Looper.getMainLooper()).idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun shot(name: String) {
        settle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun signIn(introduced: Boolean = true) {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().castIntroduced = introduced; model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN && model().seerr.profileId != null }
        waitFor("Startseite") { shown(hasTestTag("heroSlide")) && has("Weiterschauen") }
        settle()
    }
    private fun change(next: CastState.() -> CastState) = screen.runOnUiThread { cast().change(next) }

    private fun calls(what: String) = fake.calls.filter { it.startsWith(what) }
    /** Tippt das Geraet im Blatt an und wartet, bis die App es anspricht. */
    private fun choose(name: String) {
        val n = calls("connect").size
        press(hasText(name) and hasClickAction())
        waitFor("$name angesprochen") { calls("connect").size > n }
    }
    /** Das Geraet nimmt die Verbindung an. */
    private fun accept() {
        fake.volume.value = CastVolume(0.45, muted = false, fixed = false, step = 0.05)
        fake.link.value = CastLink.On(LIVING, "s1")
        waitFor("verbunden") { cast().state.value.connected && cast().state.value.volume != null }
    }

    private val symbol = (hasContentDescription("Auf ein Gerät übertragen") or hasContentDescription("Überträgt auf Wohnzimmer") or
        hasContentDescription("Verbindung mit Wohnzimmer wird aufgebaut")) and hasClickAction()
    private val profile = hasContentDescription("Profil: ", substring = true) and hasClickAction()
    private val capsule = hasTestTag("castCapsule")
    private val strip = hasContentDescription("Läuft auf Wohnzimmer", substring = true) and hasClickAction()

    private fun session(item: String = "movie:Neon Harbor", user: String? = null, paused: Boolean = false) = Handoff.Session("s1", user, null, null, "Wohnzimmer", "Chromecast", true,
        Handoff.NowPlaying(md5(item), "Movie", "Neon Harbor", null, null, null, 6_000 * Handoff.TICKS_PER_SECOND, null), 1_500 * Handoff.TICKS_PER_SECOND, paused, System.currentTimeMillis())
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun playing(next: CastState.() -> CastState = { this }) = change {
        copy(phase = CastPhase.PLAYING, device = LIVING, mine = true, session = session(), canSeek = true, hasNext = true, volume = CastVolume(0.45, muted = false, fixed = false, step = 0.05),
            tracks = CastState.Tracks(listOf(CastState.Track(1, "Deutsch · Dolby Digital 5.1"), CastState.Track(2, "Englisch · AAC Stereo")), listOf(CastState.Track(3, "Deutsch"), CastState.Track(4, "Englisch")), 1, -1)).next()
    }

    // ---------- Das Symbol ----------

    /** Titel und Knoepfe, die mit `m` auf einer Zeile stehen, von links nach rechts (ohne das Banner dahinter). */
    private fun row(m: SemanticsMatcher): List<SemanticsNode> {
        val at = nodes(m).last().boundsInRoot.center
        val y = at.y
        return nodes(hasClickAction() or isHeading()).filter { it.boundsInRoot.height in 1f..100 * screen.density.density && it.boundsInRoot.top < y && it.boundsInRoot.bottom > y && it.layoutInfo.isPlaced }
            .filter { it.children.none { c -> c.boundsInRoot.contains(at) } }
            .sortedBy { it.boundsInRoot.left }
    }
    private fun name(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "?"

    /** In der Kopfzeile: links vom Profil, gleich gross, 48 dp, und nichts liegt aufeinander oder ausserhalb. */
    private fun assertHeader(page: String) {
        val dp = screen.density.density
        val s = nodes(symbol).last().boundsInRoot
        val p = nodes(profile).last().boundsInRoot
        assertTrue("$page: links vom Profil ($s, $p)", s.right <= p.left + 0.5f && kotlin.math.abs(s.center.y - p.center.y) < 1f)
        assertTrue("$page: so gross wie das Profil ($s, $p)", kotlin.math.abs(s.width - p.width) < 1f && s.width >= 48 * dp - 1f && s.height >= 48 * dp - 1f)
        val line = row(symbol).filter { name(it) != "?" }
        val width = screen.activity.window.decorView.width
        line.forEach { assertTrue("$page: ${name(it)} im Bild (${it.boundsInRoot} von $width)", it.boundsInRoot.left >= 0 && it.boundsInRoot.right <= width + 0.5f) }
        line.zipWithNext { a, b -> assertTrue("$page: ${name(a)} ${a.boundsInRoot} liegt auf ${name(b)} ${b.boundsInRoot}", a.boundsInRoot.right <= b.boundsInRoot.left + 0.5f) }
    }

    private fun layoutOf(n: SemanticsNode): TextLayoutResult = mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()

    /** Der Titel einer Kopfzeile ist ganz zu lesen. */
    private fun assertWhole(title: String) {
        val layout = layoutOf(nodes(hasText(title) and isHeading()).last())
        assertFalse("$title: ganz zu lesen", layout.hasVisualOverflow || layout.isLineEllipsized(0))
    }

    private fun openDetail(item: String = "movie:Aurora Protocol") {
        screen.runOnUiThread { ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Detail(md5(item))) }
        waitFor("Detailseite") { detailShown() && shown(hasContentDescription("Mehr") and hasClickAction()) }
        settle()
    }

    private fun everyHeader(prefix: String) {
        signIn()
        var place: Float? = null
        for (page in listOf("Start", "Filme", "Serien", "Suche", "Anfragen")) {
            press(hasContentDescription(page) and hasClickAction())
            waitFor(page) { nodes(symbol).size == 1 && (page != "Filme" || has(" Titel")) }
            shot("$prefix-${page.lowercase()}")
            assertHeader(page)
            if (page != "Suche") assertWhole(page)
            val at = nodes(symbol).last().boundsInRoot.left
            assertEquals("$page: immer an derselben Stelle", place ?: at, at, 0.5f)
            place = at
        }
        press(hasContentDescription("Start") and hasClickAction())
        waitFor("Start") { shown(hasTestTag("heroSlide")) }
        openDetail()
        shot("$prefix-detail")
        val s = nodes(symbol).last().boundsInRoot
        val more = nodes(hasContentDescription("Mehr") and hasClickAction()).last().boundsInRoot
        val back = nodes(hasContentDescription("Zurück") and hasClickAction()).last().boundsInRoot
        assertTrue("Detailseite: Zurück $back, Übertragen $s, Mehr $more", back.right < s.left && s.right <= more.left + 0.5f && kotlin.math.abs(s.center.y - more.center.y) < 1f)
        assertTrue("so gross wie Mehr ($s, $more)", kotlin.math.abs(s.width - more.width) < 1f)
        val touch = nodes(symbol).last().touchBoundsInRoot
        assertTrue("Trefferflaeche 48 dp ($touch)", touch.width >= 48 * screen.density.density - 1f && touch.height >= 48 * screen.density.density - 1f)
    }

    @Test fun symbolInJederKopfzeile() = everyHeader("uebertragen-kopf")

    @Test @Config(qualifiers = "de-rDE-w320dp-h568dp-port-night-xhdpi")
    fun symbolAufKleinemHandy() = everyHeader("uebertragen-klein")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-port-night-xhdpi")
    fun symbolMitDoppelterSchrift() {
        RuntimeEnvironment.setFontScale(2f)
        everyHeader("uebertragen-schrift")
    }

    @Test @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-night-xhdpi")
    fun symbolAufDemTablet() = everyHeader("uebertragen-tablet")

    /** Selbst wenn es dort Google Cast gaebe (`FakeCast`), zeigt der Fernseher nichts davon. */
    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun nieAufDemFernseher() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        waitFor("Startseite") { has("Weiterschauen") }
        assertTrue(cast().state.value.available)
        playing()
        settle(3_000)
        assertFalse(shown(symbol) || shown(capsule) || model().castIntroduced)
    }

    // ---------- Das Blatt ----------

    @Test fun blattVonDerSucheBisZumEnde() {
        signIn()
        assertTrue("von selbst sucht die App nie", fake.calls.isEmpty())
        press(symbol)
        waitFor("Blatt") { shown(hasTestTag("castSheet")) }
        waitFor("sucht") { calls("search") == listOf("search true") }
        assertTrue(has("Übertragen auf") && has("Geräte werden gesucht …"))
        shot("uebertragen-blatt-suche")
        waitFor("nichts gefunden") { has("Kein Gerät gefunden") }
        shot("uebertragen-blatt-nichts")
        press(button("Erneut suchen"))
        waitFor("sucht wieder") { has("Geräte werden gesucht …") }

        fake.devices.value = listOf(LIVING, BEDROOM)
        waitFor("Geraete") { has("Wohnzimmer") && has("Schlafzimmer") && !has("Geräte werden gesucht …") }
        shot("uebertragen-blatt-geraete")
        val row = nodes(hasText("Wohnzimmer") and hasClickAction()).single()
        assertTrue("Zeile ${row.size}", row.size.height >= 48 * screen.density.density)

        // Verbinden: der zweite Tipp eines Doppeltipps bricht es nicht gleich wieder ab, ein spaeterer schon
        repeat(2) { screen.onAllNodes(hasText("Wohnzimmer") and hasClickAction())[0].performClick() }
        waitFor("angesprochen") { calls("connect").isNotEmpty() }
        assertEquals(listOf("connect living"), calls("connect") + calls("disconnect"))
        waitFor("verbindet") { has("Verbindung mit Wohnzimmer …") }
        assertEquals("Abbrechen", nodes(hasText("Wohnzimmer") and hasClickAction()).single().config[SemanticsActions.OnClick].label)
        shot("uebertragen-blatt-verbindet")
        press(hasText("Wohnzimmer") and hasClickAction())
        assertEquals(listOf("connect living", "disconnect false"), fake.calls.takeLast(2))
        waitFor("abgebrochen") { cast().state.value.phase == CastPhase.OFF }

        // Schlug es fehl, steht der Grund im Blatt, die Geraete bleiben
        choose("Wohnzimmer")
        fake.end(CastEnd.FAILED)
        waitFor("Fehler im Blatt") { shown(hasAnyAncestor(hasTestTag("castSheet")) and hasText("Wohnzimmer antwortet nicht", substring = true)) }
        shot("uebertragen-blatt-fehler")

        choose("Wohnzimmer")
        accept()
        waitFor("verbunden") { has("Bereit. Wähle einen Film oder eine Folge.") && has("Übertragung beenden") }
        assertFalse("die Meldung hat sich erledigt", has("Wohnzimmer antwortet nicht"))
        assertTrue("das andere Geraet bleibt waehlbar", shown(hasText("Schlafzimmer") and hasClickAction()))
        shot("uebertragen-blatt-verbunden")
        screen.onNode(hasContentDescription("Lautstärke") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
        assertEquals("volume 70", fake.calls.last())
        press(button("Stummschalten"))
        assertEquals("mute true", fake.calls.last())

        press(button("Übertragung beenden"))
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
        assertEquals(listOf("disconnect true", "search false"), listOf(calls("disconnect").last(), calls("search").last()))
        assertTrue(shown(symbol))
    }

    /** Im Hintergrund kostet die Suche nur Akku und Netz: sie ruht, bis das Blatt wieder zu sehen ist. */
    @Test fun imHintergrundSuchtNiemand() {
        signIn()
        press(symbol)
        waitFor("sucht") { calls("search") == listOf("search true") }
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("search false", calls("search").last())
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("sucht wieder") { calls("search").last() == "search true" }
        assertTrue(shown(hasTestTag("castSheet")))
    }

    /** Was das Blatt selbst sagt, hat sich mit ihm erledigt. Laeuft ein Titel deshalb nicht, bleibt die Wahl, wie es weitergeht, auch wenn sich das Handy dreht. */
    @Test fun drehenBeiOffenemBlatt() {
        signIn()
        press(symbol)
        waitFor("Blatt") { shown(hasTestTag("castSheet")) }
        change { copy(error = CastState.Error(1, ErrorCode.UNREACHABLE, "Wohnzimmer", "Neon Harbor")) }
        val choice = hasText("Hier abspielen") and hasClickAction()
        waitFor("die Wahl") { shown(choice) }
        screen.activityRule.scenario.recreate()
        waitFor("sie steht noch da") { shown(choice) }
        assertEquals("Neon Harbor", cast().state.value.error?.title)
        change { copy(error = CastState.Error(2, ErrorCode.UNREACHABLE, "Wohnzimmer")) }
        waitFor("nur im Blatt") { !shown(choice) && shown(hasAnyAncestor(hasTestTag("castSheet")) and hasText("Wohnzimmer antwortet nicht", substring = true)) }
        androidx.test.espresso.Espresso.pressBack()
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
        assertEquals(null, cast().state.value.error)
    }

    @Test fun blattOhneNetzUndMitFremderWiedergabe() {
        signIn()
        press(symbol)
        change { copy(noNetwork = true) }
        waitFor("ohne Netz") { has("mit keinem Netzwerk verbunden") }
        shot("uebertragen-blatt-ohne-netz")
        change { copy(noNetwork = false) }
        playing { copy(mine = false, volume = CastVolume(1.0, muted = false, fixed = true, step = 0.05)) }
        waitFor("fremde Wiedergabe") { has("Trennen") && !has("Übertragung beenden") }
        assertTrue("nur mit der Fernbedienung regelbar", !shown(hasContentDescription("Lautstärke")))
        assertFalse("kein Rueckweg fuer etwas Fremdes", has("Dieses Handy"))
        shot("uebertragen-blatt-fremd")
        playing()
        waitFor("eigene Wiedergabe") { has("Dieses Handy") && has("Hier fortsetzen") }
        shot("uebertragen-blatt-laeuft")
    }

    @Test @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-night-xhdpi")
    fun blattUndKarteAufDemTablet() {
        signIn()
        fake.devices.value = listOf(LIVING, BEDROOM)
        press(symbol)
        waitFor("Geraete") { has("Schlafzimmer") }
        shot("uebertragen-tablet-blatt")
        playing()
        waitFor("Rueckweg") { has("Dieses Tablet") }
        press(button("Hier fortsetzen"))
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
        waitFor("Kapsel") { shown(capsule) }
        shot("uebertragen-tablet-kapsel")
        press(strip)
        waitFor("Karte") { shown(button("Übertragung beenden")) }
        shot("uebertragen-tablet-karte")
    }

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-port-night-xhdpi")
    fun blattUndKarteMitDoppelterSchrift() {
        RuntimeEnvironment.setFontScale(2f)
        signIn()
        fake.devices.value = listOf(LIVING, BEDROOM)
        press(symbol)
        playing()
        waitFor("Blatt") { has("Dieses Handy") }
        shot("uebertragen-schrift-blatt")
        androidx.test.espresso.Espresso.pressBack()
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
        shot("uebertragen-schrift-kapsel")
        press(strip)
        waitFor("Karte") { shown(hasContentDescription("Zuklappen")) }
        shot("uebertragen-schrift-karte")
    }

    // ---------- Kapsel und Karte ----------

    /** Die Kapsel steht auf jeder Seite, auch auf Unterseiten und in der Suche, vor "Läuft auf …" eines anderen Geraets; das Ende der Seite bleibt frei. */
    @Test fun kapselAufJederSeite() {
        debug("/__debug/session?device=iPad&title=Aurora%20Protocol&at=600")
        signIn()
        val other = hasContentDescription("Läuft auf iPad", substring = true) and hasClickAction()
        waitFor("Läuft auf iPad") { shown(other) }
        playing()
        waitFor("Kapsel") { shown(strip) && !shown(other) }
        shot("uebertragen-kapsel")
        for (page in listOf("Filme", "Suche", "Anfragen", "Start")) {
            press(hasContentDescription(page) and hasClickAction())
            waitFor(page) { shown(strip) }
            assertFalse("$page: nie zwei Kapseln", shown(other))
        }
        openDetail()
        assertTrue("auch auf der Detailseite", shown(strip))
        shot("uebertragen-kapsel-detail")
        change { copy(phase = CastPhase.OFF, session = null, device = null) }
        waitFor("fort") { !shown(capsule) }
    }

    @Test fun karteInJedemStand() {
        signIn()
        playing()
        waitFor("Kapsel") { shown(strip) }
        press(hasContentDescription("Auf „Wohnzimmer“ pausieren") and hasClickAction())
        assertTrue("die Pause in der Kapsel klappt nichts auf", shown(strip))
        press(strip)
        waitFor("Karte") { shown(button("Übertragung beenden")) }
        shot("uebertragen-karte")
        val dp = screen.density.density
        nodes(hasAnyAncestor(capsule) and hasClickAction()).forEach {
            val t = it.touchBoundsInRoot
            assertTrue("${name(it)}: Trefferflaeche $t", name(it) != "?" && t.width >= 44 * dp - 1f && t.height >= 44 * dp - 1f)
        }

        press(hasContentDescription("Ton & Untertitel") and hasClickAction())
        waitFor("Spuren") { shown(hasText("Englisch · AAC Stereo") and hasAnyAncestor(isPopup())) }
        shot("uebertragen-karte-spuren")
        press(hasText("Englisch · AAC Stereo") and hasClickAction() and hasAnyAncestor(isPopup()))
        waitFor("Menue zu") { !shown(isPopup()) }

        change { copy(phase = CastPhase.PAUSED, session = session(paused = true)) }
        waitFor("angehalten") { has("Pausiert auf Wohnzimmer") }
        press(hasContentDescription("Ton & Untertitel") and hasClickAction())
        waitFor("Spuren") { shown(isPopup()) }
        change { copy(phase = CastPhase.LOST) }
        waitFor("verbindet wieder") { has("Keine Verbindung zu Wohnzimmer") && !shown(isPopup()) }
        shot("uebertragen-karte-unterbrochen")
        change { copy(phase = CastPhase.PAUSED) }
        waitFor("wieder da") { has("Pausiert auf Wohnzimmer") }
        settle()
        assertFalse("das Menue geht nicht von selbst wieder auf", shown(isPopup()))
        playing { copy(mine = false, canSeek = false, hasNext = false, tracks = null, volume = CastVolume(1.0, muted = false, fixed = true, step = 0.05)) }
        waitFor("fremde Wiedergabe") { shown(button("Trennen")) }
        assertFalse("nur die eigene laesst sich hier fortsetzen", has("Hier fortsetzen"))
        shot("uebertragen-karte-fremd")
        press(button("Trennen"))
        waitFor("zugeklappt") { !shown(button("Trennen")) }
    }

    /** Mit dem Beginn und nach einem Tipp auf die Mitteilung des Systems klappt die Karte auf, sonst nie von selbst. */
    @Test fun karteKlapptAufWunschAuf() {
        signIn()
        playing()
        waitFor("Kapsel") { shown(strip) }
        assertFalse(shown(button("Übertragung beenden")))
        CastHub.cardWanted.value = true
        waitFor("Karte") { shown(button("Übertragung beenden")) }
        assertFalse("der Wunsch ist erfuellt", CastHub.cardWanted.value)
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("Zurueck klappt sie zu") { shown(strip) && !shown(button("Übertragung beenden")) }
        press(strip)
        waitFor("Karte") { shown(button("Übertragung beenden")) }
        change { copy(phase = CastPhase.READY, session = null) }
        waitFor("mit dem Ende geht sie") { !shown(capsule) }
        playing()
        waitFor("neue Wiedergabe") { shown(strip) }
    }

    /** "Läuft gerade" nennt die eigene Uebertragung nicht noch einmal: der Empfaenger meldet sich beim Server als eigenes Geraet. */
    @Test fun nichtDoppeltInLaeuftGerade() {
        val item = Regex("\"item\":\"([^\"]+)\"").find(debug("/__debug/session?client=Chromecast&control=0&device=Wohnzimmer&title=Neon%20Harbor"))!!.groupValues[1]
        signIn()
        val now = hasContentDescription("Läuft gerade", substring = true) and hasClickAction()
        waitFor("ohne Uebertragung steht es da") { shown(now) }
        playing { copy(session = session().copy(nowPlaying = session().nowPlaying!!.copy(id = item))) }
        waitFor("mit ihr nicht") { shown(strip) && !shown(now) }
    }

    // ---------- Rueckfragen und Meldungen ----------

    @Test fun rueckfragenUndMeldungen() {
        signIn()
        playing()
        waitFor("Kapsel") { shown(strip) }
        change { copy(ask = CastState.Ask(1, CastState.AskKind.REPLACE, "Wohnzimmer", "Neon Harbor", "Aurora Protocol")) }
        waitFor("Frage") { shown(isDialog()) && has("Neon Harbor") }
        shot("uebertragen-frage-ersetzen")
        press(hasText("Abbrechen") and hasClickAction())
        waitFor("beantwortet") { cast().state.value.ask == null && !shown(isDialog()) }
        change { copy(ask = CastState.Ask(2, CastState.AskKind.PLAIN, "Wohnzimmer")) }
        waitFor("Hinweis") { shown(isDialog()) }
        shot("uebertragen-frage-unverschluesselt")
        press(hasText("Abbrechen") and hasClickAction())

        change { copy(error = CastState.Error(1, ErrorCode.MEDIA, "Wohnzimmer", "Neon Harbor")) }
        waitFor("Fehler mit Wahl") { shown(hasText("Erneut versuchen") and hasClickAction()) && shown(hasText("Hier abspielen") and hasClickAction()) }
        shot("uebertragen-fehler-titel")
        change { copy(error = null) }
        waitFor("erledigt") { !shown(isDialog()) }

        // Alles andere sagt kurz die Kapsel, danach steht die Uebertragung wieder da
        change { copy(error = CastState.Error(2, ErrorCode.TAKEN, "Wohnzimmer")) }
        waitFor("kurzer Hinweis") { shown(hasContentDescription("Die Übertragung auf Wohnzimmer wurde dort beendet.")) }
        shot("uebertragen-meldung")
        assertEquals(null, cast().state.value.error)
        waitFor("Kapsel wieder da") { shown(strip) }
        change { copy(error = CastState.Error(3, ErrorCode.LOST, "Wohnzimmer")) }
        waitFor("wie unter Windows") { shown(hasContentDescription("Die Verbindung zu Wohnzimmer ist abgebrochen.")) }
    }

    /** Wozu jemand hier Ja sagt, muss er ganz lesen koennen: im Querformat mit grosser Schrift laesst es sich verschieben. */
    @Test @Config(qualifiers = "de-rDE-w800dp-h360dp-land-night-xhdpi")
    fun frageImQuerformatMitDoppelterSchrift() {
        RuntimeEnvironment.setFontScale(2f)
        signIn()
        change { copy(ask = CastState.Ask(1, CastState.AskKind.PLAIN, "Wohnzimmer Fernseher")) }
        waitFor("Hinweis") { shown(isDialog()) }
        shot("uebertragen-quer-frage")
        val text = nodes(hasText("geht dann unverschlüsselt durch dieses Netz.", substring = true) and hasAnyAncestor(isDialog())).single()
        assertFalse("nichts abgeschnitten", layoutOf(text).hasVisualOverflow)
        assertTrue("und zu lesen, worum es geht", "Wohnzimmer Fernseher erreicht deinen Server nicht" in text.config[SemanticsProperties.Text].joinToString { it.text })
        assertTrue(shown(hasText("Ohne Verschlüsselung übertragen") and hasClickAction()) && shown(hasText("Abbrechen") and hasClickAction()))
    }

    // ---------- Lautstaerketasten ----------

    @Test fun lautstaerketasten() {
        signIn()
        // Wie vom System, durch das Fenster: `Activity.dispatchKeyEvent` allein erreicht die Zuhoerer nicht (`ViewCompat.addOnUnhandledKeyEventListener`)
        val window = ReflectionHelpers.callInstanceMethod<Any>(screen.activity.window.decorView, "getViewRootImpl")
        fun key(code: Int) {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
                ReflectionHelpers.callInstanceMethod<Unit>(window, "dispatchInputEvent", ReflectionHelpers.ClassParameter.from(InputEvent::class.java, KeyEvent(action, code)))
            settle(100)
        }
        key(KeyEvent.KEYCODE_VOLUME_UP)
        assertTrue("ohne Uebertragung gelten sie hier", fake.calls.isEmpty())
        fake.devices.value = listOf(LIVING)
        press(symbol)
        waitFor("Geraet") { has("Wohnzimmer") }
        choose("Wohnzimmer")
        accept()
        androidx.test.espresso.Espresso.pressBack()
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
        key(KeyEvent.KEYCODE_VOLUME_UP)
        waitFor("lauter") { calls("volume") == listOf("volume 50") }
        waitFor("danach") { cast().state.value.volume?.level == 0.45 } // das Geraet hat es nicht bestaetigt: sein Stand gilt
        key(KeyEvent.KEYCODE_VOLUME_DOWN)
        waitFor("leiser") { calls("volume") == listOf("volume 50", "volume 40") }
        fake.end(CastEnd.LOST)
        waitFor("getrennt") { !cast().state.value.connected }
        key(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(2, calls("volume").size)
    }

    // ---------- Einfuehrung ----------

    @Test fun einfuehrungEinmal() {
        signIn(introduced = false)
        val intro = hasTestTag("castIntro")
        waitFor("Einfuehrung") { shown(intro) }
        assertTrue("schon mit dem Erscheinen gemerkt", model().castIntroduced)
        shot("uebertragen-einfuehrung")
        press(hasText("Verstanden") and hasClickAction())
        waitFor("zu") { !shown(intro) }
        press(hasContentDescription("Filme") and hasClickAction())
        press(hasContentDescription("Start") and hasClickAction())
        settle(3_000)
        assertFalse("nie wieder", shown(intro))
    }

    @Test fun keineEinfuehrungNachBenutzung() {
        signIn(introduced = false)
        press(symbol)
        assertTrue(model().castIntroduced)
        assertFalse(shown(hasTestTag("castIntro")))
    }
}

/** Ohne Google-Dienste ist von der Uebertragung nichts zu sehen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class CastAbsentTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)
    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private fun model() = ViewModelProvider(screen.activity)[AppModel::class.java]

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    @Test fun ohneGoogleDienste() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitForText("Weiterschauen")
        for (page in listOf("Filme", "Suche", "Start")) {
            assertTrue("kein Symbol", screen.onAllNodes(hasContentDescription("Auf ein Gerät übertragen")).fetchSemanticsNodes().isEmpty())
            screen.onNode(hasContentDescription(page) and hasClickAction()).performClick()
            screen.mainClock.advanceTimeBy(1500)
            screen.waitForIdle()
        }
        assertFalse("und keine Einfuehrung", model().castIntroduced)
    }
}
