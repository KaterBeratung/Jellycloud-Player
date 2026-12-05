package dev.jellycloud.player

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.LegacyImport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
import org.robolectric.annotation.Config
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Uebernahme aus der Capacitor-App (K19): Profile mit Token, Seerr-Sitzung, Name, aktives Profil, Reihen der Startseite je Profil und die
 * Einstellungen, die die native App kennt; Unlesbares faellt weg. Danach der Ablauf: erster Start ohne eigene Profile nimmt die alte Konfiguration,
 * ist angemeldet und legt die alte Datei beiseite.
 */
@OptIn(ExperimentalEncodingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class LegacyImportTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    private var source: FakeSource? = null
    private val mock = System.getProperty("jc.mock").orEmpty()

    // Die alte Konfiguration muss da sein, bevor die Regel die Activity startet (das App-Modell liest sie beim ersten Start)
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            useTestAccounts(temp.root)
            if (mock.isNotEmpty()) {
                val (url, token, userId) = runBlocking {
                    val probe = JellyfinClient.probe(mock)
                    val auth = JellyfinClient(probe.url, deviceId = "legacy-device-1").authenticateByName("demo", "demo")
                    Triple(probe.url, auth.accessToken, auth.user.id)
                }
                source = FakeSource(config(url, token, userId))
            }
            AppModel.legacySource = { source }
        }
    }).around(screen)

    class FakeSource(var text: String?) : LegacyImport.Source {
        var doneCalls = 0
        override fun read() = text
        override fun done() { doneCalls++; text = null }
    }

    private fun plain(s: String) = "plain:" + Base64.encode(s.toByteArray())

    private fun config(url: String, token: String, userId: String) = """
        {
          "version": 10, "deviceId": "legacy-device-1", "activeServerId": "b",
          "servers": [
            { "id": "a", "url": "https://other.example/", "name": "Anderer", "userId": "u1", "userName": "anna", "token": "dpapi:xyz", "label": "" },
            { "id": "b", "url": "$url", "name": "Mock", "serverId": "srv", "userId": "$userId", "userName": "demo", "token": "${plain(token)}",
              "label": "Wohnzimmer", "seerr": { "url": "https://seerr.example", "userName": "demo", "jellyfinUserId": "$userId", "secret": "${plain("connect.sid=abc")}" } }
          ],
          "settings": {
            "appearance": { "theme": "daylight", "accent": "#8B5CF6" },
            "general": { "spoilerProtection": true },
            "player": { "subtitleMode": "smart", "subtitleLanguage": "de", "maxBitrateMbps": 20, "skipIntro": "auto", "skipDelay": 8, "skipRecap": "button", "showHandoff": false },
            "home": { "hero": false, "rankingWindow": "month" },
            "glow": { "intensity": 40, "gradient": false, "color": "teal", "customHex": "", "areas": { "movies": { "own": true, "intensity": 0 } } }
          },
          "homeRowsByProfile": { "b": { "order": ["latest-movies", "resume"], "hidden": ["trending"] } }
        }
    """.trimIndent()

    @Test fun regeln() {
        val r = LegacyImport.parse(config("http://127.0.0.1:1", "tok", "user-1"))!!
        // Ohne lesbares Token (DPAPI vom Desktop) faellt das Profil weg
        assertEquals(1, r.accounts.size)
        val a = r.accounts.single()
        assertEquals("http://127.0.0.1:1", a.url)
        assertEquals("tok", a.token)
        assertEquals("Wohnzimmer", a.alias)
        assertEquals("legacy-device-1", a.deviceId)
        assertEquals("srv", a.serverId)
        assertEquals("connect.sid=abc", a.seerr?.cookie)
        assertEquals("https://seerr.example", a.seerr?.url)
        assertEquals(a.id, r.activeId)
        val p = r.prefs(AppPrefs())
        assertEquals("midnightBlue", p.theme)
        assertEquals("#8b5cf6", p.accentHex)
        assertTrue(p.spoilerProtection)
        assertEquals("smart", p.subtitleMode)
        assertEquals("de", p.subtitleLanguage)
        assertEquals(20, p.maxBitrateMbps)
        assertEquals("auto", p.skipIntro)
        assertEquals(8, p.skipDelay)
        assertEquals("Rueckblick kennt nur auto/off", AppPrefs().skipRecap, p.skipRecap)
        assertEquals(false, p.showHandoff)
        assertEquals(false, p.homeHero)
        assertEquals("month", p.rankingWindow)
        assertEquals(40, p.glowIntensity)
        assertEquals(false, p.glowGradient)
        assertEquals("teal", p.glowColor)
        assertTrue(p.glowAreas.containsKey("movies"))
        assertEquals(listOf("latest-movies", "resume"), p.homeRowsByProfile[a.id]?.order)
        // Unsinn
        assertNull(LegacyImport.parse("kein json"))
        assertEquals(0, LegacyImport.parse("""{"servers": [{"id":"x"}]}""")!!.accounts.size)
        assertNull(LegacyImport.decodeSecret("dpapi:abc"))
        assertEquals("ä", LegacyImport.decodeSecret(plain("ä")))
    }

    @Test fun ersterStartUebernimmt() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        val model = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
        // Die Uebernahme speichert ueber DataStore; ihre Fortsetzung auf dem Haupt-Thread laeuft im Test nur, wenn die Wartebedingung ihn anstoesst
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        screen.waitUntil(20_000) { main.idle(); model.phase.value != AppModel.Phase.LAUNCHING }
        assertEquals("ohne Anmeldung angemeldet", AppModel.Phase.SIGNED_IN, model.phase.value)
        assertEquals("Wohnzimmer", model.account.value?.displayName)
        assertEquals("legacy-device-1", model.account.value?.deviceId)
        screen.waitUntil(5_000) { main.idle(); model.prefs.value.theme == "midnightBlue" }
        screen.waitUntil(20_000) { main.idle(); screen.onAllNodesWithText("Weiterschauen", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, source!!.doneCalls)
    }
}
