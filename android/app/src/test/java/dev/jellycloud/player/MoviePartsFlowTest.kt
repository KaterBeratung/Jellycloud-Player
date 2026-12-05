package dev.jellycloud.player

import android.content.Intent
import android.os.Looper
import android.view.View
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.playback.PlayerActivity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * Filme aus mehreren Teilen und Fassungen (Plan-Apple-B114 P4; Apple-App 109.7, 112.32, 112.35, 112.37) gegen den Testserver mit /__debug/variants:
 * "Paper Moons" besteht aus zwei Dateien, "Iron Meridian" hat die Fassungen "4K" und "1080p". Detailseite: Laufzeit aller Teile, Menue "Teil";
 * Player: Knopf "Teile", ein gewaehlter Teil beginnt am Anfang, am Ende folgt der naechste ohne Countdown; Knopf "Version" spielt an derselben Stelle
 * in der anderen Fassung weiter. Bildaufnahmen detail-teile*.png.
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

    @After fun variantsOff() {
        if (mock.isNotEmpty()) debug("variants?on=0")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun settle() {
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    private fun playbackInfos() = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use {
        JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
    }["log"]!!.jsonArray.map { it.jsonObject }.filter { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun movie(name: String): BaseItem = runBlocking {
        model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "300")).items.first { it.name == name }
    }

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

    private fun invoke(a: PlayerActivity, name: String) = PlayerActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(a)

    /** Bildaufnahme des Players (Steuerung bzw. Glas-Menue eingeblendet; beide liegen in der Ansicht). */
    private fun capturePlayer(a: PlayerActivity, name: String) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
        a.window.decorView.captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun waitLoaded(a: PlayerActivity, what: String, ok: (String) -> Boolean) {
        try {
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); loadedUri(a)?.let(ok) == true && field(a, "loading") == false }
        } catch (e: Throwable) {
            throw AssertionError("$what nicht geladen (Adresse ${loadedUri(a)}); Protokoll:\n" + model().playbackLog.file?.takeIf { it.exists() }?.readText(), e)
        }
    }

    private fun openPlayer(): ActivityController<PlayerActivity> {
        val play = screen.onAllNodes(hasClickAction() and (hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true)))
        play[0].performClick()
        val intent: Intent = shadowOf(screen.activity).nextStartedActivity
        assertEquals(PlayerActivity::class.java.name, intent.component?.className)
        return Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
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
        val log = model().playbackLog.file!!.readText()
        assertTrue(log, "Teil 2 von 2" in log)
        assertTrue(log, " bitte nextPart " in log)
        assertFalse(log, "Paper Moons" in log)
    }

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

            // 1080p: neu geplant mit dieser Fassung, an derselben Stelle, Ton und Untertitel nach den Einstellungen
            val fhd = list.getJSONObject(1).getString("id")
            val count = playbackInfos().size
            pick(a, "version", fhd)
            assertEquals("wartet auf den Plan", true, field(a, "loading"))
            waitLoaded(a, "1080p") { (field(a, "versions") as JSONObject).getString("current") == fhd }
            val infos = playbackInfos()
            assertTrue(infos.size > count)
            assertEquals(fhd, infos.last()["mediaSourceId"]!!.jsonPrimitive.content)
            close(player)
        } catch (e: Throwable) {
            if (!player.get().isFinishing) player.get().closeFromHost()
            throw e
        }
        val log = model().playbackLog.file!!.readText()
        assertTrue(log, " bitte version " in log)
    }
}
