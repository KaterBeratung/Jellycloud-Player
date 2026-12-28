package dev.jellycloud.player

import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.CastDevice
import dev.jellycloud.player.app.CastHub
import dev.jellycloud.player.app.CastMemory
import dev.jellycloud.player.app.CastPhase
import dev.jellycloud.player.app.CastState.AskKind
import dev.jellycloud.player.app.CastVolume
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.Tv
import dev.jellycloud.player.app.TvLibrary
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.security.MessageDigest
import java.time.Duration

/**
 * Uebertragen in der ganzen App gegen den Testserver, mit einem nachgebauten Fernseher (`FakeTv.kt`): vom Symbol bis zum Ende, aus dem laufenden Player, beim
 * Abmelden, und dass Google Cast zu bleibt, bis es jemand braucht. Bilder uebertragen-ablauf-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class CastFlowTest {
    private val temp = TemporaryFolder()
    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val screen = createAndroidComposeRule<MainActivity>()
    private val living = CastDevice("living", "Wohnzimmer", "Chromecast")
    private val known = mutableMapOf<String, BaseItem>()
    private val scope = MainScope()
    private val tv = Tv(scope, System::currentTimeMillis) { id -> known.getOrPut(id) { runBlocking { model().client.value!!.getItem(id) } } }
    private val library = TvLibrary(scope, mapOf(living to tv))
    private var opened = 0
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            useTestAccounts(temp.root)
            AppModel.castHere = { true }
            AppModel.castDevices = { opened++; library }
            // Der Testserver antwortet nur unter 127.0.0.1: die bietet die App keinem Fernseher an, ausser sie ging dort schon einmal
            val prefs = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("jellycloud", 0)
            if (mock.isNotEmpty()) CastMemory({ null }) { prefs.edit().putString("castMemory", it).apply() }.worked(living.id, runBlocking { JellyfinClient.serverAt(mock) }?.id, mock)
        }
    }).around(screen)

    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1&all=1")
        debug("/__debug/session?clear=1")
    }
    @After fun aufraeumen() {
        if (PlaybackHost.isActive) PlaybackHost.finished(0L, 0L, false, null, null)
        scope.cancel()
        if (mock.isEmpty()) return
        debug("/__debug/variants?on=0")
        debug("/__debug/delay?plan=0")
    }

    private fun model() = ViewModelProvider(screen.activity)[AppModel::class.java]
    private val cast get() = model().cast.state.value
    private val kept get() = screen.activity.getSharedPreferences("jellycloud", 0).getString("castMemory", null)

    /** Laesst beide Uhren laufen, die des Hauptfadens und die der Oberflaeche. */
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what: nicht erreicht, Stand $cast, am Fernseher ${tv.commands}")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            screen.mainClock.advanceTimeBy(50)
            screen.waitForIdle()
            Thread.sleep(5)
        }
    }
    private fun shown(m: SemanticsMatcher) = screen.onAllNodes(m).fetchSemanticsNodes(false).isNotEmpty()
    private fun press(m: SemanticsMatcher) {
        waitFor("${m.description} da") { shown(m) }
        screen.onAllNodes(m)[0].performClick()
        screen.waitForIdle()
    }
    private fun button(name: String) = (hasContentDescription(name) or hasText(name)) and hasClickAction()
    private fun shot(name: String) {
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); screen.mainClock.advanceTimeBy(50) }
        captureScreenRoboImage("build/outputs/roborazzi/uebertragen-ablauf-$name.png")
    }
    private fun id(item: String) = MessageDigest.getInstance("MD5").digest(item.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun item(name: String) = runBlocking { model().client.value!!.getItem(id(name)) }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().castIntroduced = true; model().login(mock, "demo", "demo") }
        waitFor("Startseite") { model().phase.value == AppModel.Phase.SIGNED_IN && shown(hasTestTag("heroSlide")) }
    }
    private fun connect() {
        press(hasContentDescription("Auf ein Gerät übertragen") and hasClickAction())
        press(hasText("Wohnzimmer") and hasClickAction())
        waitFor("verbunden") { cast.phase == CastPhase.READY }
        screen.runOnUiThread { androidx.test.espresso.Espresso.closeSoftKeyboard() }
        androidx.test.espresso.Espresso.pressBack()
        waitFor("Blatt zu") { !shown(hasTestTag("castSheet")) }
    }
    private fun playing(name: String) = waitFor("$name laeuft") { cast.phase == CastPhase.PLAYING && cast.session?.nowPlaying?.name == name }

    @Test fun vonDerSeiteAufDenFernseherUndZurueck() {
        signIn()
        waitFor("eine Weile auf der Startseite") { shown(hasText("Weiterschauen", substring = true)) }
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        assertEquals("beim Start bleibt Google Cast zu", 0, opened)
        connect()
        assertEquals(1, opened)
        assertTrue("noch weiss der Fernseher nichts vom Konto", tv.got.isEmpty())

        screen.runOnUiThread { ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Detail(id("movie:Aurora Protocol"))) }
        press(hasClickAction() and (hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true)))
        playing("Aurora Protocol")
        assertNull("hier geht kein Player auf", shadowOf(screen.activity).nextStartedActivity)
        val client = model().client.value!!
        assertEquals(listOf(client.baseUrl, client.token, client.userId, "Wohnzimmer"), listOf("serverAddress", "accessToken", "userId", "receiverName").map { tv.sent(it).single() })
        assertFalse("kein Token in der Ablage", client.token!! in kept.orEmpty())
        // Die Karte klappt mit dem Beginn auf
        press(hasContentDescription("Auf „Wohnzimmer“ pausieren") and hasClickAction())
        waitFor("angehalten") { tv.state == "PAUSED" && shown(hasText("Pausiert auf Wohnzimmer")) }
        shot("karte")
        press(button("Hier fortsetzen"))
        waitFor("der Player hier") { PlaybackHost.isActive }
        assertEquals(PlayerActivity::class.java.name, shadowOf(screen.activity).nextStartedActivity.component?.className)
        waitFor("dort ist Schluss") { tv.sessionId == null }
        assertEquals(listOf("PlayNow", "Pause", "Stop"), tv.commands)
    }

    /** Jeder Knopf der Karte kommt an; danach steht dort, was das Geraet meldet. */
    @Test fun dieKarteIstDieFernbedienung() {
        signIn()
        connect()
        screen.runOnUiThread { model().play(PlayRequest(item("movie:Aurora Protocol"), startTicks = 600 * 10_000_000L)) }
        playing("Aurora Protocol")
        press(hasContentDescription("Sekunden vor", substring = true) and hasClickAction())
        waitFor("vor") { tv.seeks.size == 1 }
        assertEquals("etwas ueber 610 s", 610.0, tv.seeks[0]!!, 6.0)
        val quarter = cast.session!!.nowPlaying!!.runTimeTicks!! / 10_000_000.0 / 4
        screen.onNode(hasContentDescription("Zeitleiste")).performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        waitFor("Zeitleiste") { tv.seeks.size == 2 }
        assertEquals(quarter, tv.seeks[1]!!, 1.0)
        waitFor("am Ziel") { cast.session!!.positionTicks / 10_000_000.0 in quarter - 1..quarter + 10 }

        val other = cast.tracks!!.audio.first { it.index != cast.tracks!!.audioIndex }
        press(hasContentDescription("Ton & Untertitel") and hasClickAction())
        press(hasText(other.label) and hasClickAction())
        waitFor("andere Tonspur") { tv.plays.size == 2 && cast.tracks?.let { !it.busy && it.audioIndex == other.index } == true }
        assertEquals(other.index, tv.plays[1][3])
        assertEquals("an derselben Stelle", quarter, tv.plays[1][1] as Double, 12.0)

        press(button("Stummschalten"))
        waitFor("stumm") { tv.volume.muted && shown(button("Ton einschalten")) }
        press(button("Übertragung beenden"))
        waitFor("beendet") { tv.sessionId == null && cast.phase == CastPhase.OFF }
        assertEquals("Stop", tv.commands.last())
    }

    /**
     * Klappt die Karte auf, solange an ihrer Stelle noch ein kurzer Hinweis steht, trifft ein Tipp die Seite. Bis 1.2.143 schloss der erste nur die Karte, die
     * noch niemand sah: oben auf das Profil getippt, geschah nichts.
     */
    @Test fun solangeEinHinweisVorDerKarteStehtTrifftEinTippDieSeite() {
        signIn()
        connect()
        screen.runOnUiThread { model().play(PlayRequest(item("movie:Aurora Protocol"), startTicks = 600 * 10_000_000L)) }
        playing("Aurora Protocol")
        press(button("Zuklappen"))
        waitFor("die Karte ist zu") { !shown(button("Übertragung beenden")) }
        val notice = hasTestTag("addressNotice")
        scope.launch {
            model().setAlternateAddress(model().account.value!!, mock.replace("127.0.0.1", "localhost"))
            model().checkAddress(announce = true)
        }
        waitFor("der Hinweis") { shown(notice) }
        screen.runOnUiThread { CastHub.cardWanted.value = true }
        waitFor("die Karte soll auf") { !CastHub.cardWanted.value }
        assertTrue("der Hinweis steht noch davor", shown(notice) && !shown(button("Übertragung beenden")))
        press(hasContentDescription("Profil", substring = true) and hasClickAction())
        waitFor("das Profilmenue", 3_000) { shown(hasText("Profil hinzufügen")) }
    }

    /** Erreicht der Fernseher den Server nicht, bietet die App den Titel hier an, an seiner Stelle. */
    @Test fun derFernseherErreichtDenServerNicht() {
        signIn()
        connect()
        tv.reaches = { false }
        screen.runOnUiThread { model().play(PlayRequest(item("movie:Aurora Protocol"), startTicks = 600 * 10_000_000L)) }
        waitFor("Fehler") { shown(hasText("Wohnzimmer erreicht deinen Jellyfin-Server nicht.")) }
        shot("fehler")
        press(button("Erneut versuchen"))
        waitFor("noch einmal") { tv.plays.size >= 2 }
        waitFor("wieder nicht") { shown(button("Hier abspielen")) }
        press(button("Hier abspielen"))
        waitFor("der Player hier") { PlaybackHost.isActive }
        assertEquals(PlayerActivity::class.java.name, shadowOf(screen.activity).nextStartedActivity.component?.className)
    }

    private fun player(item: BaseItem): ActivityController<PlayerActivity> {
        screen.runOnUiThread { PlaybackHost.start(screen.activity, model(), PlayRequest(item, startTicks = 1_234 * 10_000_000L)) }
        val player = Robolectric.buildActivity(PlayerActivity::class.java, shadowOf(screen.activity).nextStartedActivity).setup()
        waitFor("Film im Player") { field(player.get(), "loading") == false }
        return player
    }
    private fun field(a: PlayerActivity, name: String): Any? = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)

    /** Erst wenn der Fernseher bereit ist, schliesst der Player, und dort geht es an seiner Stelle weiter; "nein" laesst ihn, wie er ist. */
    @Test fun ausDemPlayer() {
        signIn()
        val film = item("movie:Aurora Protocol")
        tv.start()
        tv.load(id("movie:Neon Harbor"), token = "fremd")
        val player = player(film)
        PlaybackHost.castList(true)
        waitFor("Geraete") { cast.devices.isNotEmpty() }
        PlaybackHost.castPick("living")
        waitFor("dort laeuft schon etwas") { cast.ask?.kind == AskKind.REPLACE }
        assertEquals("Aurora Protocol", cast.ask?.next)
        PlaybackHost.castAnswer(false)
        waitFor("bleibt") { cast.ask == null }
        assertTrue("der Film laeuft hier weiter, dort das andere", PlaybackHost.isActive && !player.get().isFinishing && tv.got.isEmpty() && !cast.mine)

        PlaybackHost.castPick("living")
        waitFor("fragt wieder") { cast.ask != null }
        PlaybackHost.castAnswer(true)
        playing("Aurora Protocol")
        assertTrue("hier ist zu", !PlaybackHost.isActive && player.get().isFinishing)
        val at = tv.plays.single()[1] as Double
        assertTrue("an seiner Stelle ($at s)", at in 1_233.0..1_260.0)
        assertEquals(film.id, (tv.plays.single()[0] as String).substringBefore(','))
        player.pause().stop().destroy()
    }

    /** Die Frage bleibt offen, waehrend im Player die naechste Folge beginnt: dann geht es um die. */
    @Test fun dieFrageGiltDerFolgeDieGeradeLaeuft() {
        signIn()
        tv.start()
        tv.load(id("movie:Neon Harbor"), token = "fremd")
        val player = player(item("ep:Starfall Station:1:1"))
        PlaybackHost.castList(true)
        waitFor("Geraete") { cast.devices.isNotEmpty() }
        PlaybackHost.castPick("living")
        waitFor("Frage") { cast.ask != null }
        fun question() = ReflectionHelpers.getField<String>(PlaybackHost.castView()!!, "question")
        val next = item("ep:Starfall Station:1:2")
        assertTrue(question(), "E1" in question())
        waitFor("naechste Folge bekannt") { field(player.get(), "next") != null }
        PlayerActivity::class.java.getDeclaredMethod("playNext").apply { isAccessible = true }.invoke(player.get())
        waitFor("sie laeuft") { field(player.get(), "itemId") == next.id && field(player.get(), "loading") == false }
        assertTrue(question(), "E2" in question())
        PlaybackHost.castAnswer(true)
        playing(next.name!!)
        assertEquals(next.id, (tv.plays.single()[0] as String).substringBefore(','))
        player.pause().stop().destroy()
    }

    /** Folge 1 ist zu Ende, der Countdown um, und die zweite laedt noch: der Fernseher uebernimmt die, nicht schon die, die nach ihr kaeme. */
    @Test fun beimLadenUebernimmtErDieFolgeDieLaedt() {
        signIn()
        val player = player(item("ep:Starfall Station:1:1"))
        PlaybackHost.castList(true)
        waitFor("Geraete") { cast.devices.isNotEmpty() }
        waitFor("naechste Folge bekannt") { field(player.get(), "next") != null }
        debug("/__debug/delay?plan=10")
        for (step in listOf("onEnded", "onCountdownEnd")) PlayerActivity::class.java.getDeclaredMethod(step).apply { isAccessible = true }.invoke(player.get())
        val run = ReflectionHelpers.getField<Any>(PlaybackHost, "active")
        waitFor("was nach ihr kaeme") { ReflectionHelpers.getField<BaseItem?>(run, "next")?.id == id("ep:Starfall Station:1:3") }
        assertEquals("ihr Plan fehlt noch", true, field(player.get(), "loading"))
        PlaybackHost.castPick("living")
        playing(item("ep:Starfall Station:1:2").name!!)
        assertEquals("von Anfang an", 0.0, tv.plays.single()[1] as Double, 0.5)
        player.pause().stop().destroy()
    }

    /**
     * Folge 2 von "Harbor Lights" mit gewaehlten Untertiteln, dann kommt am Server eine Datei dazu und der Player plant neu: auf dem Fernseher laufen dieselben
     * Spuren, und in Folge 3 auch, obwohl der Server die Untertitel von Folge 2 inzwischen als seine Vorgabe nennt und sich dort andere gemerkt hat.
     */
    @Test fun ausDemPlayerNachEinerNeuenDatei() {
        debug("/__debug/variants?on=1")
        signIn()
        val (two, three) = List(2) { item("ep:Harbor Lights:1:${it + 2}") }
        fun watched(item: BaseItem, audio: Int, subtitle: Int) {
            val body = """{"ItemId":"${item.id}","MediaSourceId":"${item.id}","AudioStreamIndex":$audio,"SubtitleStreamIndex":$subtitle,"PositionTicks":0}"""
            http.newCall(Request.Builder().url("$mock/Sessions/Playing/Progress").header("Authorization", model().client.value!!.authHeader).post(body.toRequestBody()).build()).execute().close()
        }
        watched(three, 1, 6)
        val player = player(two)
        PlaybackHost.picked(false, 4)
        debug("/__debug/beside?id=${two.id}&lang=ara")
        watched(two, 3, 5)
        PlaybackHost.requestQuality(120, 1_234_000, 2, 4)
        waitFor("neu geplant") { field(player.get(), "audioIndex") == 3 && field(player.get(), "loading") == false }
        PlaybackHost.castList(true)
        waitFor("Geraete") { cast.devices.isNotEmpty() }
        PlaybackHost.castPick("living")
        playing(two.name!!)
        assertEquals(listOf(listOf(3, 5), listOf("ger", "ger")), listOf(tv.plays.single().drop(3), tv.heard))
        waitFor("was danach kommt") { cast.hasNext }
        tv.finish()
        playing(three.name!!)
        waitFor("die vollen deutschen Untertitel") { cast.tracks?.busy == false && tv.text == 7 }
        assertEquals(listOf(1, 7), listOf(cast.tracks?.audioIndex, cast.tracks?.subtitleIndex))
        player.pause().stop().destroy()
    }

    @Test fun ausDemPlayerUndEsKlapptNicht() {
        signIn()
        tv.isOff = true
        val player = player(item("movie:Aurora Protocol"))
        PlaybackHost.castList(true)
        waitFor("Geraete") { cast.devices.isNotEmpty() }
        PlaybackHost.castPick("living")
        assertEquals(CastPhase.CONNECTING, cast.phase)
        waitFor("gescheitert") { cast.phase == CastPhase.OFF }
        assertTrue("der Film laeuft weiter", PlaybackHost.isActive && !player.get().isFinishing)
        waitFor("gesagt") { cast.error == null }
        player.get().closeFromHost()
        player.pause().stop().destroy()
    }

    /** Der Fernseher haelt an, solange die Anmeldung noch gilt; die Oberflaeche wartet darauf nicht. */
    @Test fun abmeldenBeendetDieUebertragung() {
        signIn()
        connect()
        screen.runOnUiThread { model().play(PlayRequest(item("movie:Aurora Protocol"))) }
        playing("Aurora Protocol")
        val token = model().client.value!!.token!!
        fun loggedOut() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { JellyJson.parseToJsonElement(it.body!!.string()).jsonObject }["log"]!!.jsonArray
            .any { val e = it.jsonObject; (e["at"] as? JsonPrimitive)?.content == "/Sessions/Logout" && (e["token"] as? JsonPrimitive)?.content == token }
        screen.runOnUiThread { model().signOut() }
        assertEquals("die Anzeige ist gleich weg", CastPhase.OFF, cast.phase)
        waitFor("Anmeldeseite") { model().phase.value == AppModel.Phase.SIGNED_OUT }
        waitFor("angehalten") { "Stop" in tv.commands }
        assertFalse("bis dahin gilt die Anmeldung", loggedOut())
        waitFor("beendet") { tv.sessionId == null }
        waitFor("abgemeldet") { loggedOut() }
        assertNotNull(kept)
        assertFalse("nichts mehr gemerkt", "sessionId" in kept!!)
    }

    /** Laesst sich Google Cast nicht oeffnen, findet die Geraeteliste nichts, und sonst geschieht nichts. */
    @Test fun googleCastOeffnetSichNicht() {
        AppModel.castDevices = { _: Application -> opened++; null }
        signIn()
        press(hasContentDescription("Auf ein Gerät übertragen") and hasClickAction())
        waitFor("nichts gefunden") { shown(hasText("Kein Gerät gefunden")) }
        assertEquals(1, opened)
        press(button("Erneut suchen"))
        waitFor("versucht es wieder") { opened == 2 }
        assertNull(cast.error)
    }

    /** Ein Titel, der auf dem Fernseher beginnt, und die Lautstaerke dort. */
    @Test fun naechsteFolge() {
        signIn()
        connect()
        val episode = item("ep:Starfall Station:1:1")
        screen.runOnUiThread { model().play(PlayRequest(episode, fromStart = true)) }
        waitFor("laeuft") { cast.phase == CastPhase.PLAYING && cast.hasNext }
        assertEquals(CastVolume(0.5, muted = false, fixed = false, step = 0.05), cast.volume)
        tv.finish()
        waitFor("die naechste") { cast.phase == CastPhase.PLAYING && cast.session?.nowPlaying?.id.let { it != null && it != episode.id } }
        assertEquals("ohne neuen Start", 1, tv.plays.size)
    }
}
