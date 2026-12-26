package dev.jellycloud.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.AppUpdater
import dev.jellycloud.player.core.AppUpdate
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Updates in der App (K19): neueste Android-Fassung aus den Releases (nur "android-v…", keine Entwuerfe, nur GitHub-Adressen), Versionsvergleich,
 * Manifest muss zur Release passen; Laden gegen einen nachgebauten Server mit Pruefung von Groesse und SHA-512 (beschaedigte Datei abgelehnt).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdateTest {
    private val server = MockWebServer()

    @After fun stop() = server.shutdown()

    private fun releases(base: String, apkSize: Long) = """
        [
          { "tag_name": "v1.2.40", "draft": false, "prerelease": false,
            "assets": [ { "name": "Jellycloud-Player-Setup-1.2.40.exe", "size": 9, "browser_download_url": "$base/win.exe" } ] },
          { "tag_name": "android-v1.2.39", "draft": true, "prerelease": true,
            "assets": [ { "name": "Jellycloud-Android-1.2.39.apk", "size": 9, "browser_download_url": "$base/draft.apk" },
                        { "name": "android-latest.json", "size": 9, "browser_download_url": "$base/draft.json" } ] },
          { "tag_name": "android-v1.2.38", "draft": false, "prerelease": true,
            "assets": [ { "name": "Jellycloud-Android-1.2.38.apk", "size": $apkSize, "browser_download_url": "$base/apk" },
                        { "name": "android-latest.json", "size": 120, "browser_download_url": "$base/manifest" } ] },
          { "tag_name": "android-v1.2.36", "draft": false, "prerelease": true,
            "assets": [ { "name": "Jellycloud-Android-1.2.36.apk", "size": 5, "browser_download_url": "$base/old.apk" },
                        { "name": "android-latest.json", "size": 5, "browser_download_url": "$base/old.json" } ] }
        ]
    """.trimIndent()

    @Test fun regeln() {
        assertTrue(AppUpdate.newer("1.2.38", "1.2.37"))
        assertTrue(AppUpdate.newer("1.10.0", "1.9.9"))
        assertFalse(AppUpdate.newer("1.2.37", "1.2.37"))
        assertFalse(AppUpdate.newer("1.2.3", "1.2.30"))
        assertFalse("Unlesbares ist nie neuer", AppUpdate.newer("2.0", "1.2.37"))
        assertTrue("nach 0.x (Aufbau) ist 1.2.x neuer", AppUpdate.newer("1.2.38", "0.18.0"))
        val gh = "https://github.com/KaterBeratung/Jellycloud-Player/releases/download/x"
        val r = AppUpdate.latest(releases(gh, 1234))!!
        assertEquals("Entwurf und Windows ausgelassen", "1.2.38", r.version)
        assertEquals("Jellycloud-Android-1.2.38.apk", r.apkName)
        assertNull("fremde Adressen nicht", AppUpdate.latest(releases("https://example.com", 1)))
        assertNull(AppUpdate.latest("kein json"))
        val m = AppUpdate.manifest("""{"version":"1.2.38","file":"Jellycloud-Android-1.2.38.apk","size":1234,"sha512":"${"a".repeat(128)}"}""", r)
        assertNotNull(m)
        assertNull("andere Version", AppUpdate.manifest("""{"version":"1.2.37","file":"Jellycloud-Android-1.2.38.apk","size":1234,"sha512":"${"a".repeat(128)}"}""", r))
        assertNull("andere Groesse als in der Release", AppUpdate.manifest("""{"version":"1.2.38","file":"Jellycloud-Android-1.2.38.apk","size":99,"sha512":"${"a".repeat(128)}"}""", r))
        assertNull("keine Pruefsumme", AppUpdate.manifest("""{"version":"1.2.38","file":"Jellycloud-Android-1.2.38.apk","size":1234,"sha512":"xyz"}""", r))
    }

    private fun serve(apk: ByteArray, manifestApk: ByteArray = apk) {
        val sha = MessageDigest.getInstance("SHA-512").digest(manifestApk).joinToString("") { "%02x".format(it) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val base = server.url("/").toString().trimEnd('/')
                return when (request.path) {
                    "/releases" -> MockResponse().setBody(releases(base, apk.size.toLong()))
                    "/manifest" -> MockResponse().setBody("""{"version":"1.2.38","file":"Jellycloud-Android-1.2.38.apk","size":${apk.size},"sha512":"$sha"}""")
                    "/apk" -> MockResponse().setBody(Buffer().write(apk))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    private fun updater(version: String) =
        AppUpdater(RuntimeEnvironment.getApplication(), version, server.url("/releases").toString(), trusted = { it.startsWith(server.url("/").toString()) })

    @Test fun suchenUndLaden() = runBlocking {
        val apk = ByteArray(200_000) { (it % 251).toByte() }
        serve(apk)
        val u = updater("1.2.37")
        val s = u.check()
        assertTrue("$s", s is AppUpdater.State.Available)
        val file = u.download((s as AppUpdater.State.Available).release)
        assertNotNull(file)
        assertEquals(apk.size.toLong(), file!!.length())
        // Schon aktuell
        assertEquals(AppUpdater.State.UpToDate, updater("1.2.38").check())
    }

    @Test fun beschaedigteDateiAbgelehnt() = runBlocking {
        val apk = ByteArray(5_000) { 7 }
        serve(apk, manifestApk = ByteArray(5_000) { 8 })
        val u = updater("1.2.37")
        val s = u.check() as AppUpdater.State.Available
        assertNull(u.download(s.release))
        assertTrue(u.state.value is AppUpdater.State.Failed)
    }

    /** Eine Suche ohne Antwort nimmt ein gefundenes Update nicht zurueck, erst eine, die keines mehr findet (danach richtet sich die Kapsel oben rechts). */
    @Test fun gefundenesBleibtOhneAntwort() = runBlocking {
        serve(ByteArray(5_000) { 7 }, manifestApk = ByteArray(5_000) { 8 })
        val u = updater("1.2.37")
        val release = u.check().release
        assertEquals("1.2.38", release?.version)
        u.download(release!!)
        assertEquals("nach dem gescheiterten Laden", release, u.state.value.release)
        fun answer(response: MockResponse) { server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = response } }
        answer(MockResponse().setResponseCode(503))
        assertTrue("${u.check()}", u.state.value is AppUpdater.State.Failed)
        assertEquals("nach einer Suche ohne Antwort", release, u.state.value.release)
        answer(MockResponse().setBody("[]"))
        assertNull("nicht mehr in der Liste", u.check().release)
    }
}

/**
 * Stellt Version 999.0.0 als Quelle der Updates (nur die Liste, ihre Dateien gibt es nicht). `answer` haelt die Liste fest, bis der Test sie freigibt.
 * Nach `useTestAccounts`, das die Suche ausschaltet.
 */
internal class UpdateSource : ExternalResource() {
    val answer = CountDownLatch(1)
    private val server = MockWebServer()

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/releases") return MockResponse().setResponseCode(404)
                answer.await(30, TimeUnit.SECONDS)
                val base = server.url("/").toString().trimEnd('/')
                return MockResponse().setBody("""
                    [ { "tag_name": "android-v999.0.0", "draft": false, "prerelease": true,
                        "assets": [ { "name": "Jellycloud-Android-999.0.0.apk", "size": 5, "browser_download_url": "$base/apk" },
                                    { "name": "android-latest.json", "size": 5, "browser_download_url": "$base/manifest" } ] } ]
                """.trimIndent())
            }
        }
        server.start()
        AppModel.updateApi = server.url("/releases").toString()
        AppModel.updateTrusted = { it.startsWith(server.url("/").toString()) }
    }

    override fun after() {
        AppModel.updateApi = null
        AppModel.updateTrusted = AppUpdate::trusted
        answer.countDown()
        server.shutdown()
    }
}

/**
 * Die Zeile der Updates auf dem Fernseher (Einstellungen › Info) gegen einen nachgebauten Server: sie bleibt dieselbe und behaelt den Fokus, von "Nach
 * Updates suchen" ueber "Sucht …" bis "Version … installieren" und "Erneut versuchen" (bis 1.2.127 hatte jeder Stand seine eigene, der Fokus fiel mit
 * der alten aus der Seite). Bild tv-update-zeile.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
class AppUpdateRowTest {
    private val temp = TemporaryFolder()
    private val source = UpdateSource()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(source).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun press(title: String) = screen.onNode(hasText(title) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    /** Mitteltaste der Fernbedienung: sie trifft, was den Fokus hat. */
    private fun select() {
        screen.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        settle(300)
    }
    private fun waitFocus(vararg texts: String) {
        fun focused() = screen.onAllNodes(isFocused()).fetchSemanticsNodes().flatMap { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } }
        runCatching { screen.waitUntil(20_000) { settle(100); focused() == texts.toList() } }.onFailure { throw AssertionError("Fokus auf ${texts.toList()}: ${focused()}", it) }
    }

    @Test fun zeileBehaeltDenFokus() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        assumeTrue("Die Fassung fuer Google Play hat die Zeile nicht", BuildConfig.IN_APP_UPDATES)
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        // Gesucht wird nur auf Druck, nicht auch von selbst nach dem Start
        onMain { model().settings.update { it.copy(autoUpdateCheck = false) } }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitForText("Neu in")
        settle(1200)
        // Wie auf einem Fernseher: die Karte des Profils ist ein eigenes Fenster und begaenne im Test sonst im Beruehrungsmodus
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitForText("Einstellungen")
        settle()
        press("Einstellungen")
        screen.waitForText("Erscheinungsbild")
        settle(800)
        press("Info")
        screen.waitForText("Nach Updates suchen")
        settle(800)

        screen.onNode(hasText("Nach Updates suchen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Nach Updates suchen")
        select()
        waitFocus("Nach Updates suchen", "Sucht …")
        // Waehrend sie arbeitet, tut ein Druck nichts
        select()
        assertEquals(AppUpdater.State.Checking(), model().updater.state.value)
        source.answer.countDown()
        waitFocus("Version 999.0.0 installieren", "Lädt die neue Fassung, prüft sie und übergibt sie an Android")
        settle(400)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-update-zeile.png")
        // Der naechste Druck laedt; der Server hat die Datei nicht, der Grund steht auf derselben Zeile
        select()
        waitFocus("Erneut versuchen", "Die Beschreibung der Version passt nicht.")
    }
}
