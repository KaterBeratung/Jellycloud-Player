package dev.jellycloud.player

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.TrackWish
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * Sprache und Untertitel gehen mit (1.2.129, `TrackWish`): in die naechste Folge, den naechsten Teil und die andere Fassung, von der Detailseite in den Player,
 * und nicht darueber hinaus. Gegen den Testserver mit /__debug/variants (Tabelle FILES in tools/mock-server.js), wo dieselbe Spur in jeder Datei eine andere
 * Nummer hat; geprueft an den Anfragen, die er bekommt, und am Haken im Menue. Gewaehlt wird im Menue des Players: Media3 spielt den Strom des Testservers
 * nicht, die Spuren der Datei nennt darum `FileOnPlayer`. Bildaufnahmen spuren-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class TrackWishFlowTest {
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
        debug("reset?all=1")
        debug("variants?on=1")
    }

    @After fun serverAsBefore() {
        if (mock.isEmpty()) return
        debug("fault?clear=1")
        debug("limits?clear=1")
        debug("reset?all=1")
        debug("variants?on=0")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val client get() = model().client.value!!

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun title(name: String, type: String): BaseItem = runBlocking {
        client.getItems(mapOf("recursive" to "true", "includeItemTypes" to type, "limit" to "300")).items.first { it.name == name }
    }

    /** Staffel 1 von "Harbor Lights": Folge 1 und 2 in zwei Fassungen, Folge 2 ohne Englisch, Folge 3 mit Kommentar und "SDH". */
    private fun episodes(): List<BaseItem> = runBlocking { client.getEpisodes(title("Harbor Lights", "Series").id, null) }.take(3)

    // ---------- Was der Server bekam ----------

    /** Eine Anfrage nach einem Plan: Fassung ("4K", ohne mehrere null), Ton und Untertitel. */
    private data class Asked(val item: String, val version: String?, val audio: Int?, val subtitle: Int?)

    private fun state(): JsonObject = http.newCall(Request.Builder().url("$mock/__debug/state").build()).execute().use { JellyJson.parseToJsonElement(it.body!!.string()).jsonObject }
    private fun asked(): List<Asked> = state()["log"]!!.jsonArray.map { it.jsonObject }.filter { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }.map { p ->
        val id = p["itemId"]!!.jsonPrimitive.content
        val sources = runBlocking { client.getItems(mapOf("ids" to id, "fields" to "MediaSources")) }.items.firstOrNull()?.mediaSources.orEmpty()
        val source = (p["mediaSourceId"] as? JsonPrimitive)?.contentOrNull
        Asked(id, sources.takeIf { it.size > 1 }?.first { it.id == source }?.name, p["audioIndex"]?.jsonPrimitive?.intOrNull, p["subtitleIndex"]?.jsonPrimitive?.intOrNull)
    }

    // ---------- Der Player ----------

    private fun field(a: PlayerActivity, name: String): Any? = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)
    private fun invoke(a: PlayerActivity, name: String) = PlayerActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(a)
    private fun request(a: PlayerActivity, kind: String, id: String) =
        PlayerActivity::class.java.getDeclaredMethod("requestItem", String::class.java, String::class.java).apply { isAccessible = true }.invoke(a, kind, id)
    private fun player(a: PlayerActivity) = field(a, "player") as Player
    private fun url(a: PlayerActivity) = (field(a, "player") as Player?)?.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
    private fun playbackLog(): String = model().playbackLog.run { flush(); file?.takeIf { it.exists() }?.readText().orEmpty() }

    /** Laesst die Uhr laufen, bis `ok` gilt. */
    private fun later(a: PlayerActivity, what: String, ok: () -> Boolean) = try {
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); ok() }
    } catch (e: Throwable) {
        throw AssertionError("$what: nicht geschehen (schliesst ${a.isFinishing}, Adresse ${url(a)}); Protokoll:\n" + playbackLog(), e)
    }

    /** `item` ist geladen und steht still; bei direkter Wiedergabe kennt der Player die Spuren der Datei. */
    private fun waitFor(a: PlayerActivity, item: BaseItem) {
        later(a, "${item.name} geladen") { item.id in url(a) && field(a, "loading") == false }
        player(a).stop()
        if (field(a, "fileMap") != null) (field(a, "listener") as Player.Listener).onTracksChanged(file(a).show(fileOf(a)))
    }

    /** Was in der Datei steckt, die gerade direkt laeuft: die Spuren des Servers ohne die Dateien daneben, bei `hidden` dazu, was er nicht nennt. */
    private fun fileOf(a: PlayerActivity, hidden: List<MediaStream> = emptyList(), unsupported: Set<Int> = emptySet()): List<Pair<Format, Boolean>> {
        val id = field(a, "itemId") as String
        val source = runBlocking { client.getItems(mapOf("ids" to id, "fields" to "MediaSources")) }.items.firstOrNull()
            ?: runBlocking { client.getItem(id) }
        val version = Regex("mediaSourceId=([^&]+)", RegexOption.IGNORE_CASE).find(url(a))!!.groupValues[1]
        val streams = source.mediaSources!!.first { it.id == version }.streams
        return (streams.filter { it.isExternal != true } + hidden).sortedBy { it.index }.filterNot { it.isVideo }.map {
            Format.Builder().setId("${it.index}").setLanguage(it.language).setSampleMimeType(if (it.isAudio) MimeTypes.AUDIO_AC3 else MimeTypes.APPLICATION_SUBRIP).build() to (it.index !in unsupported)
        }
    }

    private fun file(a: PlayerActivity): FileOnPlayer {
        val field = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
        val now = field.get(a) as ExoPlayer
        if (Proxy.isProxyClass(now.javaClass)) return Proxy.getInvocationHandler(now) as FileOnPlayer
        return FileOnPlayer(now).also { field.set(a, Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java), it)) }
    }

    /** Der Player mit den Spuren einer Datei, die Media3 im Test nicht liest: gewaehlt ist, was eine Vorgabe (`TrackSelectionOverride`) nennt, sonst die erste. */
    private class FileOnPlayer(private val real: ExoPlayer) : InvocationHandler {
        private var groups: List<Pair<TrackGroup, Boolean>> = emptyList()

        fun show(file: List<Pair<Format, Boolean>>): Tracks {
            groups = file.map { (format, playable) -> TrackGroup("g${format.id}", format) to playable }
            return tracks()
        }

        private fun tracks(): Tracks {
            val chosen = real.trackSelectionParameters
            return Tracks(groups.map { (group, playable) ->
                val same = groups.filter { it.first.type == group.type }.map { it.first }
                val wanted = same.firstOrNull { it in chosen.overrides } ?: same.first().takeIf { group.type == C.TRACK_TYPE_AUDIO }
                Tracks.Group(group, false, intArrayOf(if (playable) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE),
                    booleanArrayOf(group == wanted && group.type !in chosen.disabledTrackTypes))
            })
        }

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? =
            if (method.name == "getCurrentTracks") tracks() else method.invoke(real, *args.orEmpty())
    }

    private class Row(val name: String, val checked: Boolean, val view: View)

    /** Die Zeilen des offenen Menues. */
    private fun rows(a: PlayerActivity): List<Row> {
        val found = mutableListOf<Row>()
        fun walk(v: View) {
            if (v.isClickable && v.isFocusable && v.contentDescription != null) found += Row(v.contentDescription.toString(), v.isSelected, v)
            (v as? ViewGroup)?.let { g -> for (i in 0 until g.childCount) walk(g.getChildAt(i)) }
        }
        walk(field(a, "menu") as View)
        return found
    }

    /** Oeffnet das Menue "Tonspur" bzw. "Untertitel" und liest es; `shot`: mit Bildaufnahme. */
    private fun menu(a: PlayerActivity, audio: Boolean, shot: String? = null): List<Row> {
        invoke(a, if (audio) "chooseAudio" else "chooseSubtitles")
        if (shot != null) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
            a.window.decorView.captureRoboImage("build/outputs/roborazzi/$shot.png")
        }
        return rows(a)
    }
    private fun checked(a: PlayerActivity, audio: Boolean, shot: String? = null): String {
        val name = menu(a, audio, shot).single { it.checked }.name
        invoke(a, "dismissDialog")
        return name
    }

    /** Ein Tipp auf die Zeile, deren Name so beginnt. */
    private fun pick(a: PlayerActivity, audio: Boolean, name: String) {
        val rows = menu(a, audio)
        val row = rows.firstOrNull { it.name.startsWith(name) } ?: throw AssertionError("\"$name\" fehlt: ${rows.map { it.name }}")
        row.view.performClick()
    }

    private fun next(a: PlayerActivity, item: BaseItem) {
        later(a, "die naechste Folge") { (field(a, "next") as JSONObject?)?.getString("id") == item.id }
        invoke(a, "playNext")
        waitFor(a, item)
    }

    /** Spielt `item` wie von einer Karte; danach ist der Player in jedem Fall zu (`PlaybackHost` ueberlebt den Test). */
    private fun playing(item: BaseItem, test: (PlayerActivity) -> Unit) {
        PlaybackHost.start(screen.activity, model(), PlayRequest(item))
        inPlayer(test)
    }
    private fun inPlayer(test: (PlayerActivity) -> Unit) {
        val player = Robolectric.buildActivity(PlayerActivity::class.java, shadowOf(screen.activity).nextStartedActivity).setup()
        val before = model().playbackEndedTick.value
        try {
            test(player.get())
        } finally {
            if (!player.get().isFinishing) player.get().closeFromHost()
            player.pause().stop().destroy()
        }
        // Die Meldungen sind beim Server, die Seiten haben nachgelesen
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); model().playbackEndedTick.value > before }
    }

    // ---------- Naechste Folge ----------

    /** Folge 1 auf Englisch mit englischen Untertiteln; Folge 2 hat kein Englisch: dort die Einstellungen; Folge 3 wieder Englisch, nicht der Kommentar, nicht "SDH". */
    @Test fun dieWahlGehtUeberEineFolgeOhneSieHinweg() {
        signIn()
        val (one, two, three) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            pick(a, true, "Englisch")
            pick(a, false, "Englisch")
            assertTrue(checked(a, true, "spuren-folge1").startsWith("Englisch"))
            next(a, two)
            assertTrue(checked(a, true, "spuren-folge2").startsWith("Deutsch"))
            next(a, three)
            assertTrue(checked(a, true, "spuren-folge3").startsWith("Englisch, Dolby"))
            assertTrue(checked(a, false, "spuren-folge3-untertitel").startsWith("Englisch"))
        }
        assertEquals("genau eine Anfrage je Folge, schon mit den Spuren", listOf(
            Asked(one.id, "4K", 1, -1), Asked(two.id, "4K", 2, -1), Asked(three.id, null, 3, 6),
        ), asked())

        // Nach dem Schliessen gilt nichts mehr davon
        debug("reset")
        playing(three) { a -> waitFor(a, three) }
        assertEquals(listOf(Asked(three.id, null, 1, -1)), asked())
    }

    /** Dasselbe von selbst am Ende der Folge, dazu die Fassung: "1080p" bleibt, auch ueber eine Folge mit nur einer Datei hinweg. */
    @Test fun amEndeDerFolgeGehenSpracheUndFassungMit() {
        signIn()
        val (one, two, three) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            pick(a, true, "Englisch")
            request(a, "version", version(one, "1080p"))
            waitFor(a, one)
            for (following in listOf(two, three)) {
                later(a, "die naechste Folge") { (field(a, "next") as JSONObject?)?.getString("id") == following.id }
                invoke(a, "onEnded")
                waitFor(a, following)
            }
        }
        assertEquals(listOf(
            Asked(one.id, "4K", 1, -1), Asked(one.id, "1080p", 1, -1), Asked(two.id, "1080p", 1, -1), Asked(three.id, null, 3, -1),
        ), asked())
    }

    private fun version(item: BaseItem, name: String) = runBlocking { client.getItem(item.id) }.mediaSources!!.first { it.name == name }.id!!

    /** "Aus" ist eine Wahl: sie gilt auch gegen "Untertitel: Immer". Gewaehlt ist auch, was schon lief. */
    @Test fun untertitelAusIstEineWahl() {
        signIn()
        onMain { model().settings.update { it.copy(subtitleMode = "always", subtitleLanguage = "de") } }
        val (one, two, three) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            pick(a, false, "Aus")
            next(a, two)
            assertEquals("Aus", checked(a, false))
            next(a, three)
        }
        assertEquals(listOf(5, -1, -1), asked().map { it.subtitle })

        debug("reset")
        playing(one) { a ->
            waitFor(a, one)
            next(a, two)
        }
        assertEquals("ohne Wahl entscheidet die Einstellung in jeder Folge", listOf(5, 4), asked().map { it.subtitle })
    }

    /** Folge 1 lief nur auf Englisch, weil die feste Einstellung dort nichts fand: Folge 3 ist wieder Deutsch, wenn niemand etwas gewaehlt hat. */
    @Test fun ohneWahlGiltDieFesteEinstellung() {
        signIn()
        onMain { model().settings.update { it.copy(audioLanguage = "de") } }
        val (one, two, three) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            chooseQuality(a, 4)
            waitFor(a, one)
            next(a, two)
            next(a, three)
        }
        assertEquals("laufende Spuren eines neuen Plans gelten nicht als gewaehlt", listOf(1, 1, 2, 1), asked().map { it.audio })
    }

    private fun chooseQuality(a: PlayerActivity, mbps: Int) =
        PlayerActivity::class.java.getDeclaredMethod("requestQuality", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, mbps)

    /** Der Server wandelt um (HLS): eine Wahl, fuer die er keinen Plan hat, zaehlt nicht; dieselbe noch einmal schon. */
    @Test fun eineAbgelehnteWahlGehtNichtMit() {
        signIn()
        val (one, two, three) = episodes()
        fun play(refused: Boolean) = playing(one) { a ->
            waitFor(a, one)
            chooseQuality(a, 4)
            waitFor(a, one)
            if (refused) debug("fault?plan=500&count=1")
            pick(a, true, "Englisch")
            assertEquals("wartet auf den Plan", true, field(a, "loading"))
            waitFor(a, one)
            assertTrue(checked(a, true, "spuren-umgewandelt").startsWith(if (refused) "Deutsch" else "Englisch"))
            next(a, two)
            next(a, three)
        }
        play(refused = true)
        assertEquals(listOf(1, 1, 2, 1), asked().map { it.audio })
        debug("reset")
        play(refused = false)
        assertEquals(listOf(1, 1, 2, 2, 3), asked().map { it.audio })
    }

    // ---------- Teile und Fassungen ----------

    /** Ein Film aus zwei Dateien: Englisch lief ohnehin, aber jemand hat es gewaehlt; in Teil 2 ist es eine andere Nummer als die Vorgabe dort. */
    @Test fun derNaechsteTeilSprichtDieselbeSprache() {
        signIn()
        val first = title("Paper Moons", "Movie")
        val second = runBlocking { client.additionalParts(first.id) }.single()
        playing(first) { a ->
            waitFor(a, first)
            pick(a, true, "Englisch")
            pick(a, false, "Englisch")
            later(a, "die Teile") { field(a, "nextPart") == second.id }
            invoke(a, "onEnded")
            waitFor(a, second)
            request(a, "part", first.id)
            waitFor(a, first)
        }
        assertEquals(listOf(first.id to (1 to -1), second.id to (2 to 4), first.id to (1 to 3)), asked().map { it.item to (it.audio to it.subtitle) })
    }

    /** Eine andere Fassung desselben Titels: dieselben Spuren unter ihren Nummern dort, und zurueck wieder dieselben wie zuvor. */
    @Test fun dieAndereFassungBehaeltDieSpuren() {
        signIn()
        val (one) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            pick(a, true, "Englisch")
            pick(a, false, "Englisch")
            for (name in listOf("1080p", "4K")) {
                request(a, "version", version(one, name))
                waitFor(a, one)
                assertTrue(checked(a, true).startsWith("Englisch"))
                assertTrue(checked(a, false).startsWith("Englisch"))
            }
        }
        assertEquals(listOf(Asked(one.id, "4K", 1, -1), Asked(one.id, "1080p", 1, 3), Asked(one.id, "4K", 2, 4)), asked())
    }

    // ---------- Detailseite ----------

    private fun waitText(text: String) = screen.waitForText(text)
    private fun settle() {
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    private fun openDetail(name: String) {
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        val target = hasText(name) and hasClickAction()
        if (screen.onAllNodes(target).fetchSemanticsNodes().isEmpty()) {
            val scrollers = screen.onAllNodes(hasScrollAction())
            for (i in 0 until scrollers.fetchSemanticsNodes().size) if (runCatching { scrollers[i].performScrollToNode(target) }.isSuccess) break
        }
        screen.onNode(target).performClick()
        waitText("Informationen")
        settle()
    }

    private fun openMenu(entry: String) {
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(hasText(entry) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    /** Im Menue "…" die Werte zu `entry`. */
    private fun openChoices(entry: String) {
        openMenu(entry)
        screen.onNode(hasText(entry) and hasClickAction()).performClick()
        waitText("Zurück")
        settle()
    }

    /** Im Menue "…": `entry` oeffnen und `value` antippen. */
    private fun choose(entry: String, value: String) {
        openChoices(entry)
        screen.onNode(hasText(value, substring = true) and hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodesWithText("Zurück").fetchSemanticsNodes().isEmpty() }
        settle()
    }

    /** Steht im Menue "…" dieser Wert neben `entry`? Danach ist es wieder zu. */
    private fun shows(entry: String, value: String, shot: String? = null): Boolean {
        openMenu(entry)
        shot?.let { captureScreenRoboImage("build/outputs/roborazzi/$it.png") }
        val there = screen.onAllNodes(hasText(entry) and hasText(value, substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        androidx.test.espresso.Espresso.pressBack()
        settle()
        return there
    }

    /** Dasselbe, sobald die Seite nach einer Wiedergabe nachgelesen hat: `settle` wartet nicht auf die Antwort des Servers. */
    private fun waitShows(entry: String, value: String) = screen.waitUntil(10_000) { shows(entry, value) }

    /** Bietet das Menue "…" unter `entry` diesen Wert an? Danach ist es wieder zu. */
    private fun offers(entry: String, value: String): Boolean {
        openChoices(entry)
        val there = screen.onAllNodes(hasText(value, substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        screen.onNode(hasText("Zurück") and hasClickAction()).performClick()
        settle()
        androidx.test.espresso.Espresso.pressBack()
        settle()
        return there
    }

    private fun play(test: (PlayerActivity) -> Unit) {
        screen.onAllNodes(hasClickAction() and (hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true)))[0].performClick()
        inPlayer(test)
        settle()
    }

    /**
     * Auf der Seite gilt dieselbe Wahl: sie bleibt beim Wechsel der Fassung (bis 1.2.128 war sie dann weg), geht in den Player mit, und nach der Wiedergabe
     * zeigt die Seite wieder, was der Server nennt, in derselben Fassung.
     */
    @Test fun dieWahlDerSeiteGehtInDieAndereFassungUndInDenPlayer() {
        signIn()
        val film = title("Iron Meridian", "Movie")
        openDetail("Iron Meridian")
        choose("Ton", "Englisch")
        choose("Untertitel", "Englisch")
        choose("Version", "1080p")
        assertTrue(shows("Ton", "Englisch", "spuren-seite"))
        assertTrue(shows("Untertitel", "Englisch"))
        debug("reset")
        play { a -> waitFor(a, film) }
        assertEquals(listOf(Asked(film.id, "1080p", 2, 4)), asked().take(1))

        // Nach der Wiedergabe: Ton und Untertitel nennt wieder der Server, die Fassung bleibt
        waitShows("Ton", "Deutsch")
        assertTrue(shows("Untertitel", "Aus"))
        assertTrue("die Fassung bleibt", shows("Version", "1080p"))
        // Eine Wahl danach gilt, auch wenn die Seite wieder nachliest
        choose("Ton", "Englisch")
        screen.runOnUiThread { model().refreshAll() }
        settle()
        assertTrue(shows("Ton", "Englisch"))
    }

    /** Ein spaeterer Teil von der Filmseite nimmt mit, was vorher auf ihr gewaehlt war. */
    @Test fun dieWahlDerSeiteGiltFuerDenSpaeterenTeil() {
        signIn()
        val second = runBlocking { client.additionalParts(title("Paper Moons", "Movie").id) }.single()
        openDetail("Paper Moons")
        choose("Ton", "Englisch")
        choose("Untertitel", "Englisch")
        choose("Teil", "Teil 2")
        debug("reset")
        play { a -> waitFor(a, second) }
        assertEquals(listOf(second.id to (2 to 4)), asked().map { it.item to (it.audio to it.subtitle) }.take(1))
    }

    private fun ended(item: BaseItem) {
        screen.runOnUiThread { model().playbackConfirmed(AppModel.PlaybackDone(setOf(item.id), emptySet())) }
        settle()
    }

    /** Lief der Titel und danach noch ein anderer, waehrend seine Seite verdeckt war, gilt die Wahl davor ebenso nicht mehr (bis 1.2.128 zaehlte nur der andere). */
    @Test fun auchDieVorletzteWiedergabeZaehlt() {
        fun select(tab: MainTab) {
            screen.runOnUiThread { androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).select(tab) }
            settle()
        }
        signIn()
        openDetail("Iron Meridian")
        assertTrue("ohne Wahl", shows("Ton", "Englisch"))
        choose("Ton", "Deutsch")
        assertTrue(shows("Ton", "Deutsch"))
        select(MainTab.HOME)
        ended(title("Iron Meridian", "Movie"))
        ended(title("Neon Harbor", "Movie"))
        select(MainTab.MOVIES)
        waitText("Informationen")
        waitShows("Ton", "Englisch")
    }

    // ---------- Jellyfin 12: jede Fassung ein eigener Eintrag ----------

    /** Was die App beim Schauen meldet, hier fuer ein anderes Geraet: Fassung, Spuren und Stelle. */
    private fun watched(item: BaseItem, source: String, audio: Int, subtitle: Int, seconds: Long) {
        val body = """{"ItemId":"${item.id}","MediaSourceId":"$source","AudioStreamIndex":$audio,"SubtitleStreamIndex":$subtitle,"PositionTicks":${seconds * 10_000_000}}"""
        for (path in listOf("Playing", "Playing/Progress", "Playing/Stopped")) {
            http.newCall(Request.Builder().url("$mock/Sessions/$path").header("Authorization", client.authHeader).post(body.toRequestBody()).build()).execute().close()
        }
    }

    /** "Weiterschauen" nennt die Nebenfassung, die lief: sie startet an ihrer Stelle, mit ihren Spuren; die naechste Folge kommt in der Fassung gleichen Namens. */
    @Test fun weiterschauenEinerNebenfassung() {
        signIn()
        val (one, two) = episodes()
        val hd = version(one, "1080p")
        debug("variants?on=1&jellyfin=12")
        watched(one, hd, audio = 1, subtitle = 3, seconds = 600)
        val card = runBlocking { client.getResume() }.first { it.name == one.name }
        assertEquals("die Karte traegt die Kennung der Nebenfassung", hd, card.id)
        debug("reset")
        playing(card) { a ->
            waitFor(a, card)
            assertEquals(600_000L, field(a, "lastPos"))
            next(a, two)
        }
        val infos = state()["log"]!!.jsonArray.map { it.jsonObject }.filter { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }
        fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
        assertEquals(listOf(hd, version(two, "1080p")), infos.map { it.s("mediaSourceId") })
        assertEquals(listOf("1/3", "1/-1"), infos.map { it.s("audioIndex") + "/" + it.s("subtitleIndex") })
    }

    /** "Abspielen" der Serie kommt auf dieselbe Folge: auch dort die Fassung, die lief, an ihrer Stelle, obwohl die Liste schon einen Eintrag mit Dateien nennt. */
    @Test fun serienstartInDerFassungDieLief() {
        signIn()
        val (one) = episodes()
        val hd = version(one, "1080p")
        debug("variants?on=1&jellyfin=12")
        watched(one, hd, audio = 2, subtitle = 4, seconds = 600)
        debug("reset")
        playing(title("Harbor Lights", "Series")) { a ->
            waitFor(a, one.copy(id = hd))
            assertEquals(600_000L, field(a, "lastPos"))
        }
        val plan = state()["log"]!!.jsonArray.map { it.jsonObject }.single { it["at"]?.jsonPrimitive?.content == "PlaybackInfo" }
        assertEquals(listOf(hd, "2", "4"), listOf("mediaSourceId", "audioIndex", "subtitleIndex").map { plan[it]!!.jsonPrimitive.content })
    }

    /**
     * Auf der Seite war nur der Ton gewaehlt, gelaufen ist eine andere Fassung: danach zeigt die Seite die, die lief (Jellyfin 12 nennt sie zuerst). Bis 1.2.128
     * hielt die Wahl der Spur auch ihre Fassung fest.
     */
    @Test fun dieSeiteZeigtDieFassungDieLief() {
        signIn()
        val film = title("Iron Meridian", "Movie")
        val hd = version(film, "1080p")
        debug("variants?on=1&jellyfin=12")
        openDetail("Iron Meridian")
        assertTrue(shows("Version", "4K"))
        choose("Ton", "Englisch")
        watched(film, hd, audio = 1, subtitle = -1, seconds = 600)
        ended(film)
        waitShows("Version", "1080p")
    }

    /** "Weiterschauen" nennt die Kennung der Nebenfassung: dort entfernt, bietet auch die offene Seite des Titels kein Fortsetzen mehr an. */
    @Test fun entferntAnDerKarteDerNebenfassung() {
        signIn()
        val film = title("Iron Meridian", "Movie")
        val hd = version(film, "1080p")
        debug("variants?on=1&jellyfin=12")
        watched(film, hd, audio = 1, subtitle = 3, seconds = 600)
        openDetail("Iron Meridian")
        fun resumes() = screen.onAllNodes(hasContentDescription("Fortsetzen", substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        assertTrue(resumes())
        runBlocking { client.setPlayed(hd, false) }
        screen.runOnUiThread { model().itemStateChanged(BaseItem(hd, type = "Movie")) }
        screen.waitUntil(10_000) { !resumes() }
    }

    // ---------- Am Server kommt eine Untertiteldatei dazu ----------

    /** Neben dieser Fassung liegen ab jetzt Untertitel in diesen Sprachen; ohne: keine mehr. Der Server zaehlt sie vor allen eigenen Spuren. */
    private fun beside(version: String, vararg languages: String) = debug("beside?id=$version&lang=${languages.joinToString(",")}")
    private fun spoken(a: PlayerActivity) = listOf(true, false).map { checked(a, it).substringBefore(',') }

    /**
     * Auf der Seite gewaehlt, und erst danach verschieben sich die Nummern: es laeuft dieselbe Spur, ob die Seite noch nichts davon weiss oder schon still
     * nachgelesen hat. Dann steht auch ihr Haken richtig (bis 1.2.137 sprang er auf die Spur, die jetzt so heisst).
     */
    @Test fun dieWahlDerSeiteBleibtBeiIhrerSpur() {
        signIn()
        val film = title("The Last Lighthouse", "Movie")
        openDetail("The Last Lighthouse")
        fun choosesBoth() {
            choose("Ton", "Deutsch")
            choose("Untertitel", "Englisch")
            debug("reset")
        }
        fun played(): Pair<Int?, Int?> {
            play { a ->
                waitFor(a, film)
                assertEquals(listOf("Deutsch", "Englisch"), spoken(a))
            }
            return asked().first().let { it.audio to it.subtitle }
        }
        choosesBoth()
        beside(film.id, "ara")
        assertEquals(3 to 6, played())

        screen.waitUntil(10_000) { offers("Untertitel", "Arabisch") }
        choosesBoth()
        beside(film.id)
        screen.runOnUiThread { model().refreshAll() }
        screen.waitUntil(10_000) { !offers("Untertitel", "Arabisch") }
        assertTrue(shows("Ton", "Deutsch", "spuren-datei-weg"))
        assertTrue(shows("Untertitel", "Englisch"))
        debug("reset")
        assertEquals(2 to 5, played())
    }

    /** Im Player: neue Qualitaet und ein Spurwechsel beim Umwandeln planen neu, und jedes Mal zaehlt der Server anders. Die naechsten Folgen bekommen dieselben Spuren. */
    @Test fun einNeuerPlanBleibtBeiDenSpuren() {
        signIn()
        val (one, two, three) = episodes()
        playing(one) { a ->
            waitFor(a, one)
            pick(a, true, "Englisch")
            pick(a, false, "Englisch")
            beside(one.id, "ara")
            chooseQuality(a, 4)
            waitFor(a, one)
            assertEquals(listOf("Englisch", "Englisch"), spoken(a))
            beside(one.id, "ara", "fre")
            pick(a, true, "Deutsch")
            waitFor(a, one)
            assertEquals(listOf("Deutsch", "Englisch"), spoken(a))
            pick(a, true, "Englisch")
            waitFor(a, one)
            next(a, two)
            next(a, three)
        }
        assertEquals(listOf(1 to -1, 3 to 5, 3 to 6, 4 to 6, 2 to -1, 3 to 6), asked().map { it.audio to it.subtitle })
    }

    /**
     * Zurueck vom Fernseher: dieselben Spuren, und was gewaehlt war, misst sich an der Vorgabe von davor. Der Server nennt inzwischen, was der Empfaenger ihm
     * gemeldet hat; damit gaelte Folge 2 als nicht gewaehlt, und Folge 3 begaenne mit den Untertiteln, die er sich dort gemerkt hat.
     */
    @Test fun vomFernseherZurueckNachEinerNeuenDatei() {
        signIn()
        val (_, two, three) = episodes()
        watched(three, three.id, audio = 1, subtitle = 6, seconds = 0)
        val there = runBlocking { client.getItem(two.id) }
        beside(two.id, "ara")
        watched(two, two.id, audio = 3, subtitle = 5, seconds = 600)
        debug("reset")
        val choice = TrackWish.Choice(two.id, subtitleIndex = 4, streams = there.mediaSources!!.first().streams)
        PlaybackHost.start(screen.activity, model(), PlayRequest(there, choice, startTicks = 600 * 10_000_000L, playing = Media.StreamChoice(2, 4), here = true))
        inPlayer { a ->
            waitFor(a, two)
            next(a, three)
        }
        assertEquals(listOf(Asked(two.id, "4K", 3, 5), Asked(three.id, null, 1, 7)), asked())
    }

    // ---------- Spuren, die nicht in der Datei stecken ----------

    /** Die Bibliothek blendet eingebettete Bilduntertitel aus: die Datei hat mehr Spuren, als der Server nennt, und doch ist jede die richtige. */
    @Test fun ausgeblendeteUntertitelVerschiebenNichts() {
        signIn()
        val film = title("The Last Lighthouse", "Movie")
        playing(film) { a ->
            waitFor(a, film)
            val hidden = listOf(4, 6).map { MediaStream(index = it, type = "Subtitle", language = if (it == 4) "ger" else "eng") }
            (field(a, "listener") as Player.Listener).onTracksChanged(file(a).show(fileOf(a, hidden)))
            assertEquals("Aus und vier Untertitel", 5, menu(a, false, "spuren-ausgeblendet").size)
            val english = rows(a).first { it.name.startsWith("Englisch") }
            english.view.performClick()
            assertEquals("die Nummer beim Server", 5, field(a, "subtitleIndex"))
        }
    }

    /**
     * Spanisch als Tondatei und deutsche Bilduntertitel neben dem Film, dazu eine Tonspur, die das Geraet nicht dekodiert: sie stehen im Menue, und der Server
     * liefert sie umgewandelt. Eine Spur aus der Datei laeuft danach wieder direkt. Bis 1.2.128 fehlten sie.
     */
    @Test fun dateienNebenDemFilmStehenImMenue() {
        signIn()
        val film = title("Neon Harbor", "Movie")
        playing(film) { a ->
            waitFor(a, film)
            (field(a, "listener") as Player.Listener).onTracksChanged(file(a).show(fileOf(a, unsupported = setOf(5))))
            assertEquals(listOf("Spanisch", "Englisch", "Deutsch"), menu(a, true, "spuren-daneben").map { it.name.substringBefore(',') })
            invoke(a, "dismissDialog")
            assertTrue("die Bilduntertitel daneben", menu(a, false).any { it.name.startsWith("Deutsch, PGS") })
            invoke(a, "dismissDialog")
            pick(a, true, "Spanisch")
            waitFor(a, film)
            assertTrue("umgewandelt", url(a).contains(".m3u8"))
            assertTrue(checked(a, true).startsWith("Spanisch"))
            pick(a, true, "Deutsch")
            waitFor(a, film)
            assertFalse("wieder direkt", url(a).contains(".m3u8"))
        }
        assertEquals(listOf(4, 2, 5), asked().map { it.audio })
    }

    /**
     * Das Konto darf nicht umwandeln lassen, und die Sprache der Einstellungen gibt es nur als Tondatei daneben: der Film laeuft mit dem Ton der Datei (bis
     * 1.2.128 startete er nicht). Auch im Menue gewaehlt kommt die Tondatei nicht, und der laufende Ton bleibt.
     */
    @Test fun ohneRechtZumUmwandelnLaeuftDerTonDerDatei() {
        signIn()
        val film = title("Neon Harbor", "Movie")
        debug("limits?convert=0")
        onMain { model().settings.update { it.copy(audioLanguage = "es") } }
        playing(film) { a ->
            waitFor(a, film)
            assertTrue(checked(a, true).startsWith("Englisch"))
            pick(a, true, "Spanisch")
            waitFor(a, film)
            assertTrue("der laufende Ton bleibt", checked(a, true).startsWith("Englisch"))
            assertFalse(url(a).contains(".m3u8"))
        }
        assertEquals(listOf(2, 4, 2), asked().map { it.audio })
    }

    /** Dasselbe Konto, und unterwegs kommt eine Datei dazu: der Ton der Datei laeuft weiter, auch ueber den naechsten Plan. */
    @Test fun ohneRechtZumUmwandelnUndEineNeueDatei() {
        signIn()
        val film = title("Neon Harbor", "Movie")
        debug("limits?convert=0")
        onMain { model().settings.update { it.copy(audioLanguage = "es") } }
        playing(film) { a ->
            waitFor(a, film)
            beside(film.id, "ara")
            pick(a, true, "Spanisch")
            waitFor(a, film)
            assertTrue(checked(a, true).startsWith("Englisch"))
            chooseQuality(a, 120)
            waitFor(a, film)
            assertTrue(checked(a, true).startsWith("Englisch"))
        }
        assertEquals(listOf(2, 4, 3, 5), asked().map { it.audio })
    }
}
