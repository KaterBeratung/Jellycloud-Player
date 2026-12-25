package dev.jellycloud.player

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.playback.PlayerActivity
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Die ganze Kette gegen den Testserver (K8): Detailseite zeigt, wie der Server liefert; "Abspielen" oeffnet den Player, die Huelle plant und gibt ihm
 * den Plan (Adresse ohne Token); nach dem Schliessen kommt das Ende genau einmal als stilles Nachlesen an (`playbackEndedTick`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class PlaybackFlowTest {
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

    private fun debugState() = OkHttpClient().newCall(Request.Builder().url(mock.trimEnd('/') + "/__debug/state").build()).execute().use {
        JellyJson.parseToJsonElement(it.body!!.string()).jsonObject
    }

    /** Die Adresse, die der Player gerade geladen hat (Media3 liegt nur im Modul des Players: ueber Reflexion). */
    private fun loadedUri(activity: PlayerActivity): String? {
        val p = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(activity) ?: return null
        val item = p.javaClass.getMethod("getCurrentMediaItem").invoke(p) ?: return null
        val conf = item.javaClass.getField("localConfiguration").get(item) ?: return null
        return conf.javaClass.getField("uri").get(conf)?.toString()
    }

    private fun playbackLog(): String = model().playbackLog.run { flush(); file?.takeIf { it.exists() }?.readText().orEmpty() }

    @Test fun abspielenUndSchliessen() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitText("Informationen")
        // Wie der Server liefert, ohne zu spielen: im Heimnetz des Testservers unveraendert
        waitText("Direct Play")
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/detail-wiedergabe.png")

        val before = model().playbackEndedTick.value
        // Der Knopf zeigt seit 1.2.47 Laufzeit bzw. Restzeit (Apple Build 112); "Abspielen" bzw. "Fortsetzen ab ..." steht in seiner Beschriftung
        val play = screen.onAllNodes(hasClickAction() and (hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true)))
        play[0].performClick()
        val intent: Intent = shadowOf(screen.activity).nextStartedActivity
        assertEquals(PlayerActivity::class.java.name, intent.component?.className)
        assertTrue(PlaybackHost.isActive)
        // Ein zweites Antippen waehrend des Oeffnens startet nichts Zweites
        play[0].performClick()
        assertEquals(null, shadowOf(screen.activity).nextStartedActivity)

        val player = Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
        try {
            // Die Huelle plant auf dem Hauptfaden: Robolectric arbeitet ihn nur ab, wenn jemand ihn anstoesst
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); loadedUri(player.get()) != null }
        } catch (e: Throwable) {
            throw AssertionError("Kein Plan im Player (offen: ${PlaybackHost.isActive}, schliesst: ${player.get().isFinishing}); Protokoll:\n" +
                playbackLog(), e)
        }
        val uri = loadedUri(player.get())!!
        assertTrue(uri, uri.startsWith(mock.trimEnd('/') + "/"))
        assertFalse(uri, Regex("api_?key|access_token", RegexOption.IGNORE_CASE).containsMatchIn(uri))
        // Beim Server: eine Anfrage mit Geraeteprofil vom Anfang der Quelle (der Player springt selbst an die Stelle)
        val plans = debugState()["log"]!!.jsonArray.map { it.jsonObject }.filter { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }
        assertTrue(plans.isNotEmpty())
        assertEquals("true", plans.last()["hasProfile"]!!.jsonPrimitive.content)
        assertEquals("0", plans.last()["startTicks"]!!.jsonPrimitive.content)

        player.get().closeFromHost()
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value == before + 1 }
        assertFalse(PlaybackHost.isActive)
        val done = model().lastPlayback
        assertNotNull(done)
        assertTrue(done!!.itemIds.isNotEmpty())
        player.pause().stop().destroy()
        screen.waitForIdle()
        // Genau einmal
        assertEquals(before + 1, model().playbackEndedTick.value)
        // Wiedergabe-Protokoll: Plan, Laden und Ende stehen darin, Adressen und Titel nicht
        val log = playbackLog()
        for (line in listOf(" plan Plan: ", " geladen Direct Play", " ende bei ")) assertTrue(log, line in log)
        assertFalse(log, "Brightwater" in log || mock.substringAfter("://") in log)
    }
}
