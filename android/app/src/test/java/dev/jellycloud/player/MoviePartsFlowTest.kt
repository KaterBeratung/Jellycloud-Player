package dev.jellycloud.player

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.Player
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.detail.DetailStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Filme aus mehreren Teilen und Fassungen (Plan-Apple-B114 P4; Apple-App 109.7, 112.32, 112.35, 112.37) gegen den Testserver mit /__debug/variants:
 * "Paper Moons" besteht aus zwei Dateien, "Iron Meridian" hat die Fassungen "4K" und "1080p". Detailseite: Laufzeit aller Teile, Menue "Teil";
 * Player: Knopf "Teile", ein gewaehlter Teil beginnt am Anfang, am Ende folgt der naechste ohne Countdown; Knopf "Version" spielt an derselben Stelle
 * in der anderen Fassung weiter. Bildaufnahmen detail-teile*.png. Dazu das dritte Menue des Players, das um einen neuen Plan bittet: die Qualitaet
 * (Plan-Apple-B132 S5) gegen /__debug/limits, und Netzaussetzer rund um einen Wechsel (/__debug/fault): Teile, Abschnitte und naechste Folge kommen
 * spaeter nach, der naechste Plan setzt neu an, die Detailseite behaelt die Teile. Lehnt der Server einen Wechsel ab, laeuft weiter, was lief.
 * Das Ende, das den Server nicht erreichte, kommt nach (`StopReports`), solange es noch gilt, auch mit der naechsten Anmeldung.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class MoviePartsFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("variants?on=1")
    }

    @After fun serverAsBefore() {
        if (mock.isEmpty()) return
        debug("variants?on=0")
        debug("limits?clear=1")
        debug("fault?clear=1")
        debug("delay?plan=0")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun settle() {
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    private fun serverLog() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use {
        JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
    }["log"]!!.jsonArray.map { it.jsonObject }
    private fun playbackInfos() = serverLog().filter { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }
    /** Anfragen an `path`, die der Testserver mit einem gestellten Fehler beantwortet hat (/__debug/fault). */
    private fun faults(path: String) = serverLog().count { e -> e["at"]?.jsonPrimitive?.content.orEmpty().let { it.startsWith("fault ") && path in it } }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun title(name: String, type: String): BaseItem = runBlocking {
        model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to type, "limit" to "300")).items.first { it.name == name }
    }
    private fun movie(name: String) = title(name, "Movie")

    /** Filme > Titel > Detailseite. */
    private fun openDetail(name: String) {
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        val target = hasText(name) and hasClickAction()
        if (screen.onAllNodes(target).fetchSemanticsNodes().isEmpty()) {
            // Weiter unten im Raster: die Liste scrollt hin (die erste, die den Titel findet; davor kann eine Reihe Filter stehen)
            val scrollers = screen.onAllNodes(hasScrollAction())
            val n = scrollers.fetchSemanticsNodes().size
            for (i in 0 until n) if (runCatching { scrollers[i].performScrollToNode(target) }.isSuccess) break
        }
        screen.onNode(target).performClick()
        waitText("Informationen")
        settle()
    }

    // ---------- Player (Media3 und die Felder liegen im Modul des Players: ueber Reflexion) ----------

    private fun field(a: PlayerActivity, name: String): Any? = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)

    private fun loadedUri(a: PlayerActivity): String? {
        val p = field(a, "player") ?: return null
        val item = p.javaClass.getMethod("getCurrentMediaItem").invoke(p) ?: return null
        val conf = item.javaClass.getField("localConfiguration").get(item) ?: return null
        return conf.javaClass.getField("uri").get(conf)?.toString()
    }

    private fun buttonShown(a: PlayerActivity, name: String): Boolean {
        val controls = field(a, "controls")!!
        val b = controls.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(controls) as View
        return b.visibility == View.VISIBLE
    }

    /** Wie ein Tippen im Menue "Teile" bzw. "Version" (das Glas-Menue selbst ist ein Popup ausserhalb der Ansicht). */
    private fun pick(a: PlayerActivity, kind: String, id: String) =
        PlayerActivity::class.java.getDeclaredMethod("requestItem", String::class.java, String::class.java).apply { isAccessible = true }.invoke(a, kind, id)

    private fun chooseQuality(a: PlayerActivity, mbps: Int) =
        PlayerActivity::class.java.getDeclaredMethod("requestQuality", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, mbps)

    /** Wie die Wahl einer anderen Spur bei HLS. */
    private fun switchTracks(a: PlayerActivity, audio: Int, subtitle: Int) =
        PlayerActivity::class.java.getDeclaredMethod("requestPlan", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(a, "switch", audio, subtitle)

    private fun invoke(a: PlayerActivity, name: String) = PlayerActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(a)

    /** Bildaufnahme des Players (Steuerung bzw. Glas-Menue eingeblendet; beide liegen in der Ansicht). */
    private fun capturePlayer(a: PlayerActivity, name: String) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        a.window.decorView.captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun waitLoaded(a: PlayerActivity, what: String, ok: (String) -> Boolean) {
        try {
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); loadedUri(a)?.let(ok) == true && field(a, "loading") == false }
        } catch (e: Throwable) {
            throw AssertionError("$what nicht geladen (Adresse ${loadedUri(a)}); Protokoll:\n" + playbackLog(), e)
        }
    }

    /** "Abspielen" auf der Detailseite; qualifiers: nur der Player in einer anderen Lage (Querformat), die Seite dahinter bleibt, wie sie ist. */
    private fun openPlayer(qualifiers: String? = null): ActivityController<PlayerActivity> {
        val play = screen.onAllNodes(hasClickAction() and (hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true) or hasContentDescription("S1 E1 Abspielen")))
        play[0].performClick()
        val intent: Intent = shadowOf(screen.activity).nextStartedActivity
        assertEquals(PlayerActivity::class.java.name, intent.component?.className)
        qualifiers?.let { RuntimeEnvironment.setQualifiers(it) }
        return Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
    }

    /** Spielt `item` ohne den Weg ueber die Detailseite; danach ist der Player in jedem Fall zu (`PlaybackHost` ueberlebt den Test). */
    private fun playing(item: BaseItem, test: (PlayerActivity) -> Unit) {
        PlaybackHost.start(screen.activity, model(), PlayRequest(item))
        val player = Robolectric.buildActivity(PlayerActivity::class.java, shadowOf(screen.activity).nextStartedActivity).setup()
        try {
            test(player.get())
        } finally {
            if (!player.get().isFinishing) player.get().closeFromHost()
            player.pause().stop().destroy()
        }
    }

    /** Geladen, dann still: den Strom des Testservers gibt es nicht, laeuft die Uhr, meldete Media3 ihn sonst nach etwa 3 s als Fehler. */
    private fun waitStill(a: PlayerActivity, what: String, ok: (String) -> Boolean) {
        waitLoaded(a, what, ok)
        (field(a, "player") as Player).stop()
    }

    /** Laesst die Uhr laufen (Pausen zwischen zwei Ansaetzen; je Runde `stepMs`), bis `ok` gilt. */
    private fun later(a: PlayerActivity, what: String, stepMs: Long = 50, ok: () -> Boolean) {
        try {
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMs)); ok() }
        } catch (e: Throwable) {
            throw AssertionError("$what: nicht geschehen (schliesst ${a.isFinishing}, Adresse ${loadedUri(a)}); Protokoll:\n" + playbackLog(), e)
        }
    }

    private fun close(player: ActivityController<PlayerActivity>) {
        val before = model().playbackEndedTick.value
        player.get().closeFromHost()
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value == before + 1 }
        assertFalse(PlaybackHost.isActive)
        player.pause().stop().destroy()
        screen.waitForIdle()
    }

    @Test fun filmAusZweiTeilen() {
        signIn()
        val first = movie("Paper Moons")
        val second = runBlocking { model().client.value!!.additionalParts(first.id) }.single()
        openDetail("Paper Moons")
        // Laufzeit beider Teile und die Zeile "Teile" unter Informationen
        assertTrue(screen.onAllNodesWithText("Teile").fetchSemanticsNodes().isNotEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/detail-teile.png")

        // Menue "…": "Teil 1 von 2" vor Ton und Untertitel; das Untermenue nennt die Teile mit Laufzeit
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        waitText("1 von 2")
        // Ton und Untertitel als Eintraege des Menues (die Angaben unter Informationen heissen ebenso, sind aber nicht anzutippen)
        val tracks = (hasText("Ton") or hasText("Untertitel")) and hasClickAction()
        assertEquals(2, screen.onAllNodes(tracks).fetchSemanticsNodes().size)
        screen.onNode(hasText("Teil") and hasClickAction()).performClick()
        waitText("Teil 2")
        settle()
        captureScreenRoboImage("build/outputs/roborazzi/detail-teile-menue.png")
        // Teil 2 gewaehlt: das Menue schliesst; Ton und Untertitel gehoeren zum ersten Teil und fehlen jetzt
        screen.onNode(hasText("Teil 2") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodesWithText("Zurück").fetchSemanticsNodes().isEmpty() }
        settle()
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        waitText("2 von 2")
        assertEquals(0, screen.onAllNodes(tracks).fetchSemanticsNodes().size)
        settle()
        captureScreenRoboImage("build/outputs/roborazzi/detail-teile-menue-teil2.png")
        // Menue wieder zu: dieselbe Wahl noch einmal
        screen.onNode(hasText("Teil") and hasClickAction()).performClick()
        waitText("Teil 1")
        screen.onNode(hasText("Teil 2") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodesWithText("Zurück").fetchSemanticsNodes().isEmpty() }
        settle()

        // "Abspielen" startet Teil 2 am Anfang; der Player kennt beide Teile (Knopf "Teile"), nach Teil 2 kommt keiner mehr
        val player = openPlayer()
        try {
            val a = player.get()
            waitLoaded(a, "Teil 2") { second.id in it }
            assertTrue(buttonShown(a, "partsButton"))
            assertFalse("eine Fassung: kein Knopf Version", buttonShown(a, "versionButton"))
            val parts = field(a, "parts") as JSONArray
            assertEquals(2, parts.length())
            assertEquals(listOf("Teil 1", "Teil 2"), (0 until 2).map { parts.getJSONObject(it).getString("label") })
            assertTrue(parts.getJSONObject(1).getBoolean("current"))
            assertEquals("Läuft", parts.getJSONObject(1).getString("detail"))
            assertNull(field(a, "nextPart"))
            capturePlayer(a, "player-teile-knopf")
            invoke(a, "chooseParts")
            capturePlayer(a, "player-teile-liste")
            invoke(a, "dismissDialog")

            // Teil 1 aus der Liste: beginnt am Anfang, danach folgt Teil 2
            pick(a, "part", first.id)
            waitLoaded(a, "Teil 1") { first.id in it }
            assertEquals(second.id, field(a, "nextPart"))
            val info = playbackInfos().last()
            assertEquals(first.id, info["itemId"]!!.jsonPrimitive.content)
            assertTrue("am Anfang", (field(a, "lastPos") as Long) < 5_000)

            // Ende von Teil 1: Teil 2 startet ohne Countdown, Teil 1 steht gleich als gesehen in der Liste
            PlayerActivity::class.java.getDeclaredMethod("onEnded").apply { isAccessible = true }.invoke(a)
            assertFalse("kein Countdown zwischen Teilen", field(a, "countdownOn") as Boolean)
            waitLoaded(a, "Teil 2 nach dem Ende") { second.id in it }
            val after = field(a, "parts") as JSONArray
            assertEquals("Gesehen", after.getJSONObject(0).getString("detail"))
            assertTrue(after.getJSONObject(1).getBoolean("current"))
            assertNull(field(a, "nextPart"))
            close(player)
        } catch (e: Throwable) {
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
        val log = playbackLog()
        assertTrue(log, "Teil 2 von 2" in log)
        assertTrue(log, " bitte nextPart " in log)
        assertFalse(log, "Paper Moons" in log)
    }

    private fun playbackLog(): String = model().playbackLog.run { flush(); file?.takeIf { it.exists() }?.readText().orEmpty() }

    @Test fun fassungWechseln() {
        signIn()
        val iron = movie("Iron Meridian")
        openDetail("Iron Meridian")
        val player = openPlayer()
        try {
            val a = player.get()
            waitLoaded(a, "Iron Meridian") { iron.id in it }
            assertTrue(buttonShown(a, "versionButton"))
            assertFalse("ein Film aus einer Datei: kein Knopf Teile", buttonShown(a, "partsButton"))
            val versions = field(a, "versions") as JSONObject
            val list = versions.getJSONArray("list")
            assertEquals(listOf("4K", "1080p"), (0 until list.length()).map { list.getJSONObject(it).getString("name") })
            assertEquals(list.getJSONObject(0).getString("id"), versions.getString("current"))
            assertTrue(list.getJSONObject(1).getString("detail"), list.getJSONObject(1).getString("detail").startsWith("1080p"))
            invoke(a, "chooseVersion")
            capturePlayer(a, "player-version-liste")
            invoke(a, "dismissDialog")

            // 1080p: neu geplant mit dieser Fassung, an derselben Stelle (die Spuren: TrackWishFlowTest)
            val fhd = list.getJSONObject(1).getString("id")
            debug("reset") // leert das Protokoll des Testservers: was danach dort steht, ist der neue Plan
            pick(a, "version", fhd)
            assertEquals("wartet auf den Plan", true, field(a, "loading"))
            waitLoaded(a, "1080p") { (field(a, "versions") as JSONObject).getString("current") == fhd }
            assertEquals(fhd, playbackInfos().last()["mediaSourceId"]!!.jsonPrimitive.content)
            close(player)
        } catch (e: Throwable) {
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
        val log = playbackLog()
        assertTrue(log, " bitte version " in log)
    }

    /**
     * Menue "Qualitaet & Bildformat" (Plan-Apple-B132 S5, Apple-App 122.1), ueber das Internet mit einer Grenze des Kontos von 24,5 Mbit/s: "Automatisch"
     * nennt die Grenze und fragt genau sie an, darunter stehen nur die Stufen bis zu ihr. Eine Stufe plant an derselben Stelle neu und gilt bis zum Ende
     * der Wiedergabe; "Automatisch" ist danach wieder die Grenze. Die Datei (12 Mbit/s) laeuft dabei unveraendert. Bildaufnahme player-qualitaet.png.
     */
    @Test fun qualitaetImPlayer() {
        debug("limits?local=0&user=24500000")
        signIn()
        val film = movie("A Quiet Orbit")
        openDetail("A Quiet Orbit")
        val player = openPlayer()
        try {
            val a = player.get()
            waitLoaded(a, "A Quiet Orbit") { film.id in it }
            fun quality() = field(a, "quality") as JSONObject
            fun rows() = quality().getJSONArray("choices").let { c -> (0 until c.length()).map { c.getJSONObject(it) } }
            fun asked() = playbackInfos().last()["maxBitrate"]!!.jsonPrimitive.long
            assertEquals(0, quality().getInt("current"))
            assertEquals(listOf("Automatisch", "1080p hoch", "1080p", "720p", "480p"), rows().map { it.getString("label") })
            assertEquals(listOf("bis 24,5 Mbit/s", "20 Mbit/s", "8 Mbit/s", "4 Mbit/s", "2 Mbit/s"), rows().map { it.getString("detail") })
            assertEquals("Automatisch fragt genau die Grenze an", 24_500_000L, asked())
            invoke(a, "choosePicture")
            capturePlayer(a, "player-qualitaet")
            invoke(a, "dismissDialog")

            // "1080p hoch": neu geplant mit 20 Mbit/s, der Player wartet mit dem letzten Bild
            debug("reset") // leert das Protokoll des Testservers: was danach dort steht, ist der neue Plan
            chooseQuality(a, 20)
            assertEquals("wartet auf den Plan", true, field(a, "loading"))
            waitLoaded(a, "1080p hoch") { quality().getInt("current") == 20 }
            assertEquals(20_000_000L, asked())
            assertEquals("die Liste bleibt dieselbe", 5, rows().size)

            // Zurueck auf "Automatisch": wieder die Grenze
            chooseQuality(a, 0)
            waitLoaded(a, "Automatisch") { quality().getInt("current") == 0 }
            assertEquals(24_500_000L, asked())

            // Direct Play: der Player kennt die Nummern der Spuren der Datei bei Jellyfin. Wer in seinem Menue einen Untertitel waehlt (noteStream), behaelt
            // ihn bei einer anderen Qualitaet, hier mit Umwandlung auf dem Server (8 unter 12 Mbit/s)
            assertNotNull("Direct Play: die Nummern der Spuren der Datei", field(a, "fileMap"))
            val audio = field(a, "audioIndex") as Int
            assertTrue("Untertitel 3 (English) ist nicht schon die Wahl des Plans", field(a, "subtitleIndex") != 3)
            PlayerActivity::class.java.getDeclaredMethod("noteStream", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(a, 3 /* C.TRACK_TYPE_TEXT */, 3)
            chooseQuality(a, 8)
            waitLoaded(a, "1080p") { quality().getInt("current") == 8 }
            assertEquals(8_000_000L, asked())
            assertEquals("der gewaehlte Untertitel gilt fuer den neuen Plan", 3, playbackInfos().last()["subtitleIndex"]!!.jsonPrimitive.int)
            assertEquals("die Tonspur bleibt", audio, playbackInfos().last()["audioIndex"]?.jsonPrimitive?.int)
            assertEquals(3, field(a, "subtitleIndex"))
            assertNull("HLS: die Liste der Spuren kommt vom Server, keine Zuordnung zur Datei", field(a, "fileMap"))
            close(player)
        } catch (e: Throwable) {
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
        val log = playbackLog()
        assertTrue(log, " bitte quality " in log)
        assertTrue(log, "Wahl 20 Mbit/s (im Player)" in log)
    }

    /**
     * Dasselbe Menue im Querformat eines Handys (360 dp hoch, ohne Grenze des Servers: alle Stufen): die Karte endet ueber dem unteren Rand, die Liste
     * scrollt und laeuft unten aus, solange dort noch Eintraege folgen (ohne Scrollbalken der einzige Hinweis auf das Bildformat darunter). Bildaufnahme
     * player-qualitaet-quer.png.
     */
    @Test fun qualitaetImQuerformat() {
        debug("limits?local=0")
        signIn()
        val film = movie("A Quiet Orbit")
        openDetail("A Quiet Orbit")
        val player = openPlayer("+w800dp-h360dp-land")
        try {
            val a = player.get()
            waitLoaded(a, "A Quiet Orbit") { film.id in it }
            invoke(a, "choosePicture")
            capturePlayer(a, "player-qualitaet-quer")
            fun scrollers(v: View): List<ScrollView> = (if (v is ScrollView) listOf(v) else emptyList()) +
                ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { scrollers(g.getChildAt(it)) } } ?: emptyList())
            val list = scrollers(a.window.decorView).single()
            assertTrue("die Karte endet ueber dem unteren Rand", list.height < a.window.decorView.height)
            assertTrue("darunter folgt noch etwas: die Liste scrollt", list.canScrollVertically(1))
            assertTrue("und laeuft am Rand aus", list.isVerticalFadingEdgeEnabled && list.verticalFadingEdgeLength > 0)
            invoke(a, "dismissDialog")
            close(player)
        } catch (e: Throwable) {
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
    }

    // ---------- Netzaussetzer ----------

    /** Ein Aussetzer heisst nicht "nur eine Datei": die Teile kommen in den laufenden Player nach, sonst schloesse er nach dem ersten. */
    @Test fun teileKommenNachEinemAussetzerNach() {
        signIn()
        val first = movie("Paper Moons")
        val second = runBlocking { model().client.value!!.additionalParts(first.id) }.single()
        fun noParts(a: PlayerActivity) {
            assertNull(field(a, "nextPart"))
            assertFalse(buttonShown(a, "partsButton"))
        }
        fun bothParts(a: PlayerActivity) {
            later(a, "die Teile") { field(a, "nextPart") == second.id }
            assertEquals(2, (field(a, "parts") as JSONArray).length())
            assertTrue(buttonShown(a, "partsButton"))
        }

        debug("fault?parts=503&count=1")
        playing(first) { a ->
            waitStill(a, "Teil 1") { first.id in it }
            noParts(a)
            bothParts(a)
        }

        // Von einer Karte ohne die Zahl der Teile: erst der Plan nennt sie. Ein Wechsel der Spur bricht seine Frage ab, der neue Plan stellt sie wieder
        debug("reset")
        debug("fault?parts=503")
        playing(first.copy(partCount = null)) { a ->
            waitStill(a, "Teil 1 ohne Zahl der Teile") { first.id in it }
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); faults("/AdditionalParts") == 1 }
            noParts(a)
            debug("fault?clear=1")
            switchTracks(a, 1, -1)
            waitStill(a, "andere Spur") { first.id in it }
            bothParts(a)
        }
    }

    /** Die Detailseite zeigt den Film auch ohne die Antwort zu den Teilen; beim Neuladen bleiben die bisherigen stehen. */
    @Test fun detailseiteBehaeltDieTeileNachEinemAussetzer() {
        signIn()
        val client = model().client.value!!
        val id = movie("Paper Moons").id
        val store = DetailStore(id)
        runBlocking { store.load(client) }
        assertEquals(2, store.parts?.count)
        debug("fault?parts=503")
        runBlocking { store.load(client) }
        assertEquals("die bisherigen bleiben", 2, store.parts?.count)
        assertNull(store.error)
        val opened = DetailStore(id)
        runBlocking { opened.load(client) }
        assertEquals("Paper Moons", opened.item?.name)
        assertNull("die Seite ist kein Fehler", opened.error)
        assertNull(opened.parts)
        debug("fault?clear=1")
        runBlocking { opened.load(client) }
        assertEquals(2, opened.parts?.count)
    }

    /** Das Ende einer Staffel: ihre letzte Folge und die naechste, schon in der Staffel danach. */
    private fun seasonEnd(): Pair<BaseItem, BaseItem> {
        val series = title("The Winter Archive", "Series")
        val episodes = runBlocking { model().client.value!!.getEpisodes(series.id, null) }
        val i = episodes.indexOfLast { it.parentIndexNumber == 1 }
        return episodes[i] to episodes[i + 1]
    }

    /** Ein Aussetzer heisst auch nicht "keine Abschnitte" und "keine naechste Folge": sonst fehlten Knoepfe und Countdown bis zum Ende. */
    @Test fun abschnitteUndNaechsteFolgeKommenNach() {
        signIn()
        val (last, next) = seasonEnd()
        debug("fault?segments=503&episodes=500&count=1")
        playing(last) { a ->
            waitStill(a, "letzte Folge der Staffel") { last.id in it }
            assertNull(field(a, "next"))
            assertEquals(0, (field(a, "segments") as List<*>).size)
            later(a, "Abschnitte und naechste Folge") { field(a, "next") != null && (field(a, "segments") as List<*>).size == 3 }
            assertEquals(next.id, (field(a, "next") as JSONObject).getString("id"))
            assertTrue(buttonShown(a, "nextChip"))
        }
    }

    /** Scheitert der Plan der naechsten Folge am Netz, laedt der Player weiter statt zu schliessen; bleibt es weg, ist nach drei neuen Ansaetzen Schluss. */
    @Test fun planDerNaechstenFolgeSetztNeuAn() {
        signIn()
        val (last, next) = seasonEnd()
        playing(last) { a ->
            waitStill(a, "letzte Folge der Staffel") { last.id in it }
            later(a, "naechste Folge") { field(a, "next") != null }
            debug("fault?plan=503&count=2")
            invoke(a, "playNext")
            later(a, "naechste Folge nach zwei Fehlern") { next.id in loadedUri(a).orEmpty() && field(a, "loading") == false }
            (field(a, "player") as Player).stop()
            assertEquals(2, Regex(" erneut ").findAll(playbackLog()).count())

            later(a, "die Folge danach") { field(a, "next") != null }
            debug("fault?plan=503")
            val asked = SystemClock.elapsedRealtime()
            invoke(a, "playNext")
            later(a, "Schluss ohne Netz") { a.isFinishing }
            assertTrue("erst nach 1 + 3 + 6 s", SystemClock.elapsedRealtime() - asked >= 10_000)
            assertFalse(PlaybackHost.isActive)
        }
    }

    // ---------- Das Ende kommt nach (StopReports) ----------

    /** Media3 spielt den Strom des Testservers nicht: der Player meldet den Anfang, als liefe er, und steht dann an dieser Stelle. */
    private fun started(a: PlayerActivity, atMs: Long) {
        (field(a, "listener") as Player.Listener).onPlaybackStateChanged(Player.STATE_READY)
        (field(a, "player") as Player).seekTo(atMs)
    }

    /** Die gemerkte Stelle auf dem Testserver (ms). */
    private fun saved(id: String) = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use {
        JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
    }["progress"]!!.jsonObject[id]?.jsonPrimitive?.long?.div(10_000)

    private fun stops(id: String) = serverLog().filter { it["at"]?.jsonPrimitive?.content == "/Sessions/Playing/Stopped" && it["ItemId"]?.jsonPrimitive?.content == id }

    /** Spielt `item` bis `atMs`; das Ende erreicht den Server `count`-mal nicht. Danach haben die Seiten schon einmal nachgelesen. */
    private fun lostEnd(item: BaseItem, atMs: Long, count: Int = 1) {
        debug("reset?all=1")
        debug("fault?reports=503&count=$count")
        val before = model().playbackEndedTick.value
        playing(item) { a ->
            waitStill(a, "${item.name}") { true }
            started(a, atMs)
        }
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value == before + 1 }
        assertEquals("der erste Versuch", 1, stops(item.id).size)
        assertTrue("nicht gemerkt", saved(item.id) != atMs)
    }

    private fun letPass(ms: Long) = repeat((ms / 100).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); Thread.sleep(2) }

    /** Der Server startet gerade neu: nach 3 und 10 s noch einmal, dann stimmt die Stelle, und die Seiten lesen sie nach. Bis 1.2.128 war sie verloren. */
    @Test fun dasEndeKommtNachEinemAussetzerNach() {
        signIn()
        val film = movie("A Quiet Orbit")
        lostEnd(film, 1_234_000, count = 2)
        val tick = model().playbackEndedTick.value
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); saved(film.id) == 1_234_000L }
        assertEquals(3, stops(film.id).size)
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value == tick + 1 }
        assertEquals(setOf(film.id), model().playbacks.last().itemIds)
        letPass(130_000)
        assertEquals("angekommen: kein weiterer", 3, stops(film.id).size)
        debug("reset?all=1")
    }

    /** Laeuft der Titel wieder, gilt seine neue Stelle; die alte kaeme sonst danach an und ueberschriebe sie. */
    @Test fun einNeuerStartNimmtDasAlteEndeZurueck() {
        signIn()
        val film = movie("A Quiet Orbit")
        lostEnd(film, 1_234_000, count = 9)
        playing(film) { a ->
            waitStill(a, "noch einmal") { true }
            debug("fault?clear=1")
            letPass(60_000)
            assertEquals("kein weiterer Versuch", 1, stops(film.id).size)
        }
    }

    /** "Gesehen" an Folge, Staffel oder Serie gilt auch fuer das Ende, das noch aussteht; ein Favorit aendert daran nichts. */
    @Test fun gesehenNimmtDasAlteEndeZurueck() {
        signIn()
        val client = model().client.value!!
        val (last, _) = seasonEnd()
        for (marked in listOf(last.id, last.seasonId!!, last.seriesId!!)) {
            lostEnd(last, 600_000)
            onMain { client.setPlayed(marked, true) }
            letPass(60_000)
            assertEquals("kein weiterer Versuch", 1, stops(last.id).size)
        }
        lostEnd(last, 600_000)
        onMain { client.setFavorite(last.id, true) }
        letPass(60_000)
        assertEquals("nach einem Favoriten schon", 2, stops(last.id).size)
        debug("reset?all=1")
    }

    /**
     * Die Anmeldung endet waehrend des Films (Passwort anderswo geaendert), er laeuft weiter, und der Server lehnt das Ende ab. Die App hebt es auf: nach der
     * Anmeldung kommt es genau einmal an, die Seiten lesen es nach, und "Fortsetzen" beginnt dort. Bis 1.2.128 war die Stelle verloren.
     */
    @Test fun dasEndeKommtMitDerNaechstenAnmeldung() {
        signIn()
        val film = movie("A Quiet Orbit")
        debug("reset?all=1")
        try {
            playing(film) { a ->
                waitStill(a, "A Quiet Orbit") { true }
                started(a, 1_234_000)
                debug("expire")
            }
            waitText("Die Sitzung ist abgelaufen")
            letPass(150_000) // laenger, als ein Ende nach einem Aussetzer noch zaehlt
            val tick = model().playbackEndedTick.value
            signIn()
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); saved(film.id) == 1_234_000L } // gleich, die Uhr steht
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value == tick + 1 }
            assertEquals(setOf(film.id), model().playbacks.last().itemIds)
            letPass(130_000)
            assertEquals("genau einmal", 1, stops(film.id).size)
            playing(film) { a ->
                waitStill(a, "Fortsetzen") { true }
                assertEquals(1_234_000L, field(a, "lastPos"))
            }
        } finally {
            debug("reset?all=1")
        }
    }

    // ---------- Pause vom anderen Geraet beim Laden ----------

    /** Ueber den echten Steuerkanal, waehrend der Server noch plant: "Pause" gilt der naechsten Folge, "Fortsetzen" dem angehaltenen Film, der neu laedt. */
    @Test fun dasAndereGeraetHaeltAuchBeimPlanenAn() {
        signIn()
        val (last, next) = seasonEnd()
        playing(last) { a ->
            waitStill(a, "letzte Folge der Staffel") { last.id in it }
            later(a, "naechste Folge") { field(a, "next") != null }
            screen.waitUntil(20_000) { serverLog().any { it["at"]?.jsonPrimitive?.content == "/Sessions/Capabilities/Full" && it["SupportsMediaControl"]?.jsonPrimitive?.content == "true" } }
            screen.waitUntil(20_000) { serverLog().count { it["at"]?.jsonPrimitive?.content == "socket:upgrade" } >= 2 }
            val player = field(a, "player") as Player
            debug("delay?plan=1")
            invoke(a, "playNext")
            debug("socket?command=Pause")
            later(a, "angehalten") { !player.playWhenReady }
            assertEquals("noch ohne Plan", true, field(a, "loading"))
            waitLoaded(a, "naechste Folge") { next.id in it }
            assertFalse("sie wartet am Anfang", player.playWhenReady)

            player.stop()
            chooseQuality(a, 8)
            debug("socket?command=Unpause")
            waitLoaded(a, "andere Qualitaet") { (field(a, "quality") as JSONObject).getInt("current") == 8 }
            assertTrue("laeuft weiter", player.playWhenReady)
        }
    }

    // ---------- Abgelehntes Umschalten ----------

    /** Der Server lehnt den naechsten Plan ab: der Player spielt weiter, was lief, und nennt den Grund. `switch` waehlt etwas anderes. */
    private fun refused(a: PlayerActivity, what: String, status: Int = 500, reason: String = "Der Server antwortet mit HTTP $status", switch: () -> Unit) {
        val before = loadedUri(a)
        debug("fault?plan=$status&count=1")
        switch()
        assertEquals("$what: wartet auf den Plan", true, field(a, "loading"))
        later(a, "$what abgelehnt") { field(a, "loading") == false }
        val player = field(a, "player") as Player
        assertTrue("$what: der Player bereitet den bisherigen Strom vor", player.playbackState != Player.STATE_IDLE)
        player.stop()
        assertFalse(a.isFinishing)
        assertEquals(what, before, loadedUri(a))
        val notice = field(a, "notice") as android.widget.TextView
        assertEquals(View.VISIBLE, notice.visibility)
        assertEquals("Umschalten nicht möglich: $reason", notice.text.toString())
    }

    /** Eine Fassung, eine Qualitaet und eine Spur, fuer die der Server keinen Plan hat. Danach geht derselbe Wechsel. Bis 1.2.127 schloss der Player. */
    @Test fun abgelehntesUmschaltenSpieltWeiter() {
        signIn()
        playing(movie("Iron Meridian")) { a ->
            waitStill(a, "Iron Meridian") { true }
            fun version() = (field(a, "versions") as JSONObject).getString("current")
            fun quality() = (field(a, "quality") as JSONObject).getInt("current")
            val first = version()
            val other = (field(a, "versions") as JSONObject).getJSONArray("list").getJSONObject(1).getString("id")
            refused(a, "Fassung") { pick(a, "version", other) }
            assertEquals(first, version())
            capturePlayer(a, "player-umschalten-abgelehnt")
            val controls = field(a, "controls")!!
            val bar = controls.javaClass.getDeclaredField("top").apply { isAccessible = true }.get(controls) as View
            val notice = field(a, "notice") as View
            assertTrue("die Meldung steht unter der Leiste oben (${notice.y}, Leiste bis ${bar.bottom})", bar.height > 0 && notice.y >= bar.bottom)
            // 401, und die Anmeldung gilt trotzdem: auch das schliesst den Player nicht
            refused(a, "Fassung ohne Recht", 401, "Dein Jellyfin-Konto hat dafür keine Berechtigung.") { pick(a, "version", other) }
            assertEquals(first, version())
            pick(a, "version", other)
            waitStill(a, "dieselbe Fassung noch einmal") { version() == other }

            refused(a, "Qualitaet") { chooseQuality(a, 4) }
            assertEquals(0, quality())
            chooseQuality(a, 4)
            waitStill(a, "dieselbe Qualitaet noch einmal") { quality() == 4 }
            assertEquals("die Fassung bleibt", other, version())

            // Die Umwandlung laeuft (HLS): eine andere Spur braucht einen neuen Plan. Danach fragt die naechste Wahl mit den Spuren, die wirklich laufen
            val audio = field(a, "audioIndex") as Int
            refused(a, "Spur") { switchTracks(a, audio, 3) }
            assertEquals(audio, field(a, "audioIndex"))
            assertTrue("kein Untertitel 3", field(a, "subtitleIndex") != 3)
            val subtitle = field(a, "subtitleIndex") as Int
            chooseQuality(a, 2)
            waitStill(a, "480p") { quality() == 2 }
            assertEquals("der abgelehnte Untertitel gilt nicht", subtitle, field(a, "subtitleIndex"))
        }
        val log = playbackLog()
        assertEquals(log, 4, Regex(" fehler ").findAll(log).count())
    }

    /** Fehlt die Verbindung, wartet der Player erst auf sie; bleibt sie weg, versucht er es mit dem, was lief, und nennt den kurzen Grund. */
    @Test fun umschaltenOhneVerbindungSpieltWeiter() {
        signIn()
        playing(movie("A Quiet Orbit")) { a ->
            waitStill(a, "A Quiet Orbit") { true }
            debug("fault?plan=503")
            chooseQuality(a, 8)
            later(a, "Schluss ohne Netz") { field(a, "loading") == false }
            (field(a, "player") as Player).stop()
            assertFalse(a.isFinishing)
            assertEquals("Umschalten nicht möglich: Server antwortet nicht", (field(a, "notice") as android.widget.TextView).text.toString())
        }
        assertEquals(playbackLog(), 3, Regex(" erneut ").findAll(playbackLog()).count())
    }

    /** Eine Anfrage darf 20 s dauern: scheitert sie erst dann, folgt keine zweite, sonst stuende der Ladekreis ueber eine Minute ohne ein Wort. */
    @Test fun nachEinerLangenAnfrageKeineZweite() {
        signIn()
        val (last, _) = seasonEnd()
        playing(last) { a ->
            waitStill(a, "letzte Folge der Staffel") { last.id in it }
            later(a, "naechste Folge") { field(a, "next") != null }
            debug("delay?plan=1")
            debug("fault?plan=503")
            invoke(a, "playNext")
            later(a, "Schluss", stepMs = 5_000) { a.isFinishing }
        }
        val log = playbackLog()
        assertTrue(log, " bitte next " in log)
        assertFalse(log, " erneut " in log)
    }

    /** Der allererste Plan meldet den Fehler gleich: hinter dem Player steht die Seite, von der er kam. */
    @Test fun ersterPlanMeldetDenFehlerGleich() {
        signIn()
        val film = movie("A Quiet Orbit")
        debug("reset")
        debug("fault?plan=503")
        playing(film) { a ->
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); a.isFinishing }
            assertEquals(1, faults("/PlaybackInfo"))
        }
        assertFalse(playbackLog(), " erneut " in playbackLog())
    }

    /** Der Testserver merkt sich `seconds` als Stelle von `id`, wie nach einer Wiedergabe. */
    private fun stopAt(id: String, seconds: Long) = http.newCall(Request.Builder().url("$mock/Sessions/Playing/Stopped")
        .header("Authorization", model().client.value!!.authHeader)
        .post("""{"ItemId":"$id","PositionTicks":${seconds * 10_000_000}}""".toRequestBody()).build()).execute().close()
    private fun shown(what: androidx.compose.ui.test.SemanticsMatcher) = screen.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    private fun playedAt(vararg ids: String) = JSONObject(http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { it.body!!.string() })
        .getJSONArray("played").let { a -> (0 until a.length()).map(a::getString) }.let { played -> ids.map { it in played } }

    /** Startet "Abspielen", waehrend der Server "Gesehen" noch nicht angenommen hat: es beginnt mit `id` ganz vorn. */
    private fun startsWhileSaving(id: String) {
        val player = openPlayer()
        try {
            // Erst fragt der Plan nach dem Eintrag (dessen alte Stelle der Server dann noch nennt), danach geht alles weiter
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); serverLog().any { it["at"]?.jsonPrimitive?.content.orEmpty().endsWith("/PlaybackInfo") } }
            debug("delay?writes=0")
            waitStill(player.get(), "von vorn") { id in it }
            val start = field(player.get(), "lastPos") as Long
            assertTrue("beginnt bei $start ms", start < 5_000)
            close(player)
        } catch (e: Throwable) {
            debug("delay?writes=0")
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
    }

    /**
     * "Gesehen" an einem Film aus zwei Dateien gilt fuer beide: "Abspielen" beginnt wieder mit Teil 1, schon waehrend des Speicherns, und der Server bekommt
     * beide Teile. Bis 1.2.128 ging nur Teil 1 an ihn, und "Abspielen" begann mitten in Teil 2.
     */
    @Test fun gesehenGiltFuerAlleTeile() {
        debug("reset?all=1")
        debug("variants?on=1")
        signIn()
        val first = movie("Paper Moons")
        val second = runBlocking { model().client.value!!.additionalParts(first.id) }.single()
        runBlocking { model().client.value!!.setPlayed(first.id, true) }
        stopAt(second.id, 600)
        openDetail("Paper Moons")
        assertTrue("weiter in Teil 2", shown(hasContentDescription("Fortsetzen ab 10:00") and hasClickAction()))
        assertTrue("erst Teil 1 gesehen: der Film nicht", shown(hasContentDescription("Als gesehen markieren")))
        debug("reset")
        debug("variants?on=1")
        debug("delay?writes=hold")
        screen.onNode(hasContentDescription("Als gesehen markieren")).performClick()
        settle()
        assertTrue("von vorn, sofort", shown(hasContentDescription("Abspielen") and hasClickAction()))
        assertTrue(shown(hasContentDescription("Als ungesehen markieren")))
        startsWhileSaving(first.id)
        screen.waitUntil(20_000) { screen.waitForIdle(); playedAt(first.id, second.id) == listOf(true, true) }

        // Zurueckgenommen: ebenso beide
        settle()
        screen.onNode(hasContentDescription("Als ungesehen markieren")).performClick()
        screen.waitUntil(20_000) { screen.waitForIdle(); playedAt(first.id, second.id) == listOf(false, false) }
    }

    /** Dasselbe aus dem Menue der Karte. */
    @Test fun gesehenImKartenmenueGiltFuerAlleTeile() {
        debug("reset?all=1")
        debug("variants?on=1")
        signIn()
        val first = movie("Paper Moons")
        val second = runBlocking { model().client.value!!.additionalParts(first.id) }.single()
        openDetail("Paper Moons")
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        val card = hasText("Paper Moons") and hasClickAction()
        screen.waitUntil(20_000) { screen.waitForIdle(); shown(card) && !shown(hasContentDescription("Mehr") and hasClickAction()) }
        settle()
        screen.onNode(card).performTouchInput { longClick() }
        val entry = hasText("Als gesehen markieren") and hasClickAction()
        screen.waitUntil(20_000) { shown(entry) }
        settle()
        screen.onNode(entry).performClick()
        screen.waitUntil(20_000) { screen.waitForIdle(); playedAt(first.id, second.id) == listOf(true, true) }
    }

    /** "Aus Weiterschauen entfernen" ebenso: bis 1.2.128 behielt der zweite Teil seine Stelle, und "Abspielen" begann danach mitten in ihm. */
    @Test fun ausWeiterschauenGehtDerGanzeFilm() {
        debug("reset?all=1")
        debug("variants?on=1")
        signIn()
        val first = movie("Paper Moons")
        val second = runBlocking { model().client.value!!.additionalParts(first.id) }.single()
        stopAt(second.id, 600)
        stopAt(first.id, 300)
        openDetail("Paper Moons")
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        val card = hasText("Paper Moons") and hasClickAction()
        screen.waitUntil(20_000) { screen.waitForIdle(); shown(card) && !shown(hasContentDescription("Mehr") and hasClickAction()) }
        settle()
        screen.onNode(card).performTouchInput { longClick() }
        val entry = hasText("Aus „Weiterschauen“ entfernen") and hasClickAction()
        screen.waitUntil(20_000) { shown(entry) }
        settle()
        screen.onNode(entry).performClick()
        fun positions() = runBlocking { listOf(first, second).map { model().client.value!!.getItem(it.id).userData?.playbackPositionTicks ?: 0L } }
        screen.waitUntil(20_000) { screen.waitForIdle(); positions() == listOf(0L, 0L) }
    }

    /** Eine Serie, waehrend "Gesehen" noch gespeichert wird: die erste Folge von vorn, nicht die angefangene an ihrer Stelle. */
    @Test fun serieBeginntVornWaehrendGespeichertWird() {
        debug("reset?all=1")
        signIn()
        val series = title("Starfall Station", "Series")
        val first = runBlocking { model().client.value!!.getEpisodes(series.id, null) }.first()
        stopAt(first.id, 300)
        screen.onNode(hasContentDescription("Serien")).performClick()
        waitText("Starfall Station")
        screen.onNode(hasText("Starfall Station") and hasClickAction()).performClick()
        waitText("Episode 1:")
        settle()
        debug("delay?writes=hold")
        screen.onNode(hasContentDescription("Als gesehen markieren")).performClick()
        settle()
        val player = hasContentDescription("S1 E1 Abspielen", substring = true) and hasClickAction()
        assertTrue("S1 E1 von vorn", shown(player))
        startsWhileSaving(first.id)
    }
}
