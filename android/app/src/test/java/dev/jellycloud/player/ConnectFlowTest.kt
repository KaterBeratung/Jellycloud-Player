package dev.jellycloud.player

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.StoredAccount
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Anmeldung durch die Oberflaeche gegen den Testserver (K3): Passwort falsch und richtig, Quick Connect mit Bestaetigung durch ein anderes Geraet,
 * abgelaufene Sitzung, der Fernseher mit der Fernbedienung. Bildaufnahmen der Anmeldung mit Fehler und mit Quick-Connect-Code.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class ConnectFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : org.junit.rules.ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun fields() = screen.onAllNodes(hasSetTextAction())
    private fun typed(field: Int) = fields()[field].fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private val signIn = hasText("Anmelden") and hasClickAction()
    private val quickConnect = hasText("Mit Quick Connect anmelden") and hasClickAction()
    private val makeRoom = hasText("Profil entfernen") and hasClickAction()

    private fun waitText(text: String) = screen.waitForText(text)
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()
    private fun modelOf(): dev.jellycloud.player.app.AppModel =
        androidx.lifecycle.ViewModelProvider(screen.activity)[dev.jellycloud.player.app.AppModel::class.java]

    @Test fun anmeldenMitPasswort() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        fields()[0].performTextReplacement(mock)
        fields()[1].performTextInput("demo")
        fields()[2].performTextInput("falsch")
        screen.onNode(signIn).performClick()
        waitText("Benutzername oder Passwort stimmt nicht")
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-fehler.png")
        fields()[2].performTextReplacement("demo")
        screen.onNode(signIn).performClick()
        // Angemeldet: das Profil ist gemerkt, die Hauptansicht steht da
        waitText("Anfragen")
        check(modelOf().account.value?.userName == "demo")
    }

    @Test fun quickConnect() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        fields()[0].performTextReplacement(mock)
        screen.onNode(quickConnect).performClick()
        waitText("Warte auf Bestätigung")
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-quick-connect.png")
        val code = modelOf().quickConnectCode.value!!
        runBlocking {
            val probe = JellyfinClient.probe(mock)
            val other = JellyfinClient(probe.url, deviceId = "anderes-geraet")
            val auth = other.authenticateByName("demo", "demo")
            check(other.withSession(auth.accessToken, auth.user.id).quickConnectAuthorize(code))
        }
        waitText("Anfragen")
    }

    /** Meldet "demo" an und merkt ein zweites Profil an einem anderen Server; aktiv ist danach wieder das erste. */
    private fun signInWithSecondProfile(url: String = "http://192.168.1.20:8096"): StoredAccount {
        screen.runOnUiThread { modelOf().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { modelOf().account.value != null }
        val profile = modelOf().account.value!!
        onMain {
            modelOf().accounts.rename(profile.id, "Wohnzimmer")
            modelOf().accounts.add(StoredAccount(url, "Ferienhaus", "0f1e2d3c4b5a69788796a5b4c3d2e1f0", "Alex", "token-2", deviceId = "geraet-2"))
            modelOf().accounts.activate(profile.id)
        }
        return profile
    }

    /**
     * Nimmt der Server die Anmeldung nicht mehr an, nennt die Maske den Grund und steht mit Adresse und Namen des Profils da; die anderen Profile sind
     * einen Tipp entfernt. Danach ist es dasselbe Profil mit seinem eigenen Namen (bis 1.2.127 wurde es verworfen).
     */
    @Test fun abgelaufeneSitzungBehaeltDasProfil() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        val profile = signInWithSecondProfile()
        waitText("Anfragen")
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().refreshAll() }
        waitText("Die Sitzung ist abgelaufen")
        screen.waitForIdle()
        assertEquals("Adresse, Name und leeres Passwort", listOf(mock, "demo", ""), (0..2).map(::typed))
        // Kein "Mit deinem Jellyfin-Server verbinden": verbunden war er schon
        screen.onNodeWithText("Erneut anmelden").assertExists()
        screen.onNodeWithText("Mit deinem Jellyfin-Server verbinden").assertDoesNotExist()
        screen.onNodeWithText("Gemerkte Profile").assertExists()
        screen.onNode(hasText("Alex · Ferienhaus") and hasClickAction()).assertExists()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-abgelaufen.png")
        fields()[2].performTextInput("demo")
        screen.onNode(signIn).performClick()
        waitText("Anfragen")
        assertEquals(profile.id to "Wohnzimmer", modelOf().account.value!!.let { it.id to it.alias })
        assertEquals("Kein weiteres Profil", 2, modelOf().savedAccounts.value.size)
    }

    /**
     * Laeuft die Sitzung ab, waehrend jemand ein weiteres Profil eintraegt, bleibt dessen Maske samt Eingabe; wer sie schliesst, steht vor der Anmeldung des
     * abgelaufenen Profils. Bis 1.2.127 nannte schon die Maske des neuen Profils den Grund, und nach dem Schliessen fehlte er.
     */
    @Test fun abgelaufenBeimHinzufuegen() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile()
        waitText("Anfragen")
        screen.runOnUiThread { modelOf().beginAddAccount() }
        waitText("Weiteren Server oder weiteres Profil hinzufügen")
        fields()[0].performTextReplacement("https://anderswo.test")
        fields()[1].performTextReplacement("Gast")
        val expired = "Die Sitzung ist abgelaufen"
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().sessionExpired(modelOf().client.value!!) }
        screen.waitUntil(10_000) { modelOf().phase.value == AppModel.Phase.SIGNED_OUT }
        screen.waitForIdle()
        assertEquals("Eingetragenes bleibt", listOf("https://anderswo.test", "Gast"), (0..1).map(::typed))
        screen.onNodeWithText(expired, substring = true).assertDoesNotExist()
        screen.runOnUiThread { modelOf().cancelAddAccount() }
        waitText(expired)
        assertEquals("Adresse, Name und leeres Passwort", listOf(mock, "demo", ""), (0..2).map(::typed))
        screen.onNodeWithText("Erneut anmelden").assertExists()
    }

    /** Dieselbe Seite auf Englisch: Unterzeile und Grund. */
    @Config(qualifiers = "en-rUS-w393dp-h851dp-port-night-xxhdpi")
    @Test fun abgelaufeneSitzungAufEnglisch() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile()
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().refreshAll() }
        waitText("The session has expired. Please sign in again.")
        screen.onNodeWithText("Sign in again").assertExists()
        screen.onNodeWithText("Connect to your Jellyfin server").assertDoesNotExist()
        shot("anmelden-abgelaufen-en")
    }

    /** Quick Connect fuer ein anderes Geraet: Drehen (die Aktivitaet beginnt neu) laesst die getippten Ziffern stehen. */
    @Test fun codeUeberstehtDasDrehen() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        screen.runOnUiThread { modelOf().login(mock, "demo", "demo") }
        waitText("Anfragen")
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performClick()
        waitText("Quick Connect")
        screen.onNode(hasText("Quick Connect") and hasClickAction()).performClick()
        waitText("Gib den Code ein")
        fields()[0].performTextInput("123")
        screen.waitForIdle()
        screen.activityRule.scenario.recreate()
        waitText("Gib den Code ein")
        assertEquals("123", typed(0))
    }

    private fun shot(name: String) {
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /**
     * Quick Connect fuer ein anderes Geraet, der ganze Weg: am Server ausgeschaltet und wieder an; dann steht da, als wer sich das andere Geraet anmeldet
     * (der Benutzername des Servers, nicht der eigene Name des Profils; bis 1.2.127 stand es nirgends); ein falscher Code, der richtige, das Ergebnis.
     * Gilt die Anmeldung des Profils nicht mehr, steht gleich die Anmeldeseite da statt einer Meldung unter dem Code.
     */
    @Test fun anderesGeraetAnmelden() {
        fun open() {
            screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performClick()
            waitText("Quick Connect")
            screen.onNode(hasText("Quick Connect") and hasClickAction()).performClick()
        }
        fun press(name: String) = screen.onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile()
        waitText("Anfragen")
        debug("/__debug/quickconnect?disabled=1")
        try {
            open()
            waitText("Quick Connect ist ausgeschaltet")
            shot("quickconnect-ausgeschaltet")
        } finally {
            debug("/__debug/quickconnect?disabled=0")
        }
        press("Erneut prüfen")
        waitText("Es wird angemeldet als")
        screen.onNodeWithText("Mock Jellyfin · $mock", substring = true).assertExists()
        screen.onNodeWithText("demo", substring = true).assertExists()
        screen.onNodeWithText("Wohnzimmer", substring = true).assertDoesNotExist()

        fields()[0].performTextInput("111111")
        press("Bestätigen")
        waitText("Der Code ist ungültig oder abgelaufen")
        shot("quickconnect-falscher-code")
        val code = runBlocking { JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "anderes-geraet").quickConnectInitiate().code }
        fields()[0].performTextReplacement(code)
        press("Bestätigen")
        waitText("Das andere Gerät meldet sich jetzt als demo an")
        screen.onNodeWithText("Gerät bestätigt", substring = true).assertExists()
        shot("quickconnect-bestaetigt")
        press("Fertig")
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Gerät bestätigt", substring = true)).fetchSemanticsNodes().isEmpty() }
        screen.waitForIdle()

        open()
        waitText("Es wird angemeldet als")
        fields()[0].performTextInput("111111")
        debug("/__debug/expire")
        press("Bestätigen")
        waitText("Die Sitzung ist abgelaufen")
        screen.waitForIdle()
        assertEquals("Adresse, Name und leeres Passwort", listOf(mock, "demo", ""), (0..2).map(::typed))
    }

    /**
     * Auch die Anmeldung des zweiten Profils gilt nicht mehr, und der Server sagt es, noch ehe die Anmeldeseite ausgeblendet ist: sie beginnt mit diesem
     * Profil neu. Bis 1.2.127 blieb das erste stehen, und der Knopf des zweiten tat nichts mehr.
     */
    @Test fun auchDasZweiteProfilIstAbgelaufen() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile(mock)
        waitText("Anfragen")
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().refreshAll() }
        waitText("Die Sitzung ist abgelaufen")
        val second = hasText("Alex · Ferienhaus") and hasClickAction()
        screen.onNode(second).performScrollTo()
        // Bei angehaltener Uhr: nach drei Bildern (48 von 250 ms) blendet die Anmeldeseite noch aus, und erst dann antwortet der Server
        val host = mock.removePrefix("http://")
        debug("/__debug/silent?host=$host&s=hold")
        screen.mainClock.autoAdvance = false
        screen.onNode(second).performClick()
        screen.waitUntil(10_000) { screen.waitForIdle(); modelOf().phase.value == AppModel.Phase.SIGNED_IN }
        repeat(3) { screen.mainClock.advanceTimeByFrame() }
        assertEquals("Die Anmeldeseite ist noch da", "demo", typed(1))
        debug("/__debug/silent?host=$host&s=0")
        screen.waitUntil(10_000) { screen.waitForIdle(); modelOf().expiredAccount?.userName == "Alex" }
        screen.mainClock.autoAdvance = true
        screen.waitForIdle()
        assertEquals("Adresse, Name und leeres Passwort", listOf(mock, "Alex", ""), (0..2).map(::typed))
        screen.onNode(hasText("Wohnzimmer", substring = true) and hasClickAction()).assertExists()
        screen.onNode(second).assertDoesNotExist()
        // Abgemeldet geht es auch mit dem aktiven Profil wieder hinein
        val epoch = modelOf().accountEpoch.value
        screen.runOnUiThread { modelOf().switchAccount(modelOf().account.value!!) }
        screen.waitUntil(10_000) { modelOf().accountEpoch.value > epoch }
    }

    /** Meldet "demo" an und merkt drei weitere Profile; aktiv ist danach wieder das erste. */
    private fun signInWithFourProfiles(): StoredAccount {
        val profile = signInWithSecondProfile()
        waitText("Anfragen")
        onMain {
            for (n in 3..4) modelOf().accounts.add(StoredAccount("http://192.168.1.2$n:8096", "Server $n", "Gast", "Gast $n", "token-$n", deviceId = "geraet-$n"))
            modelOf().accounts.activate(profile.id)
        }
        return profile
    }

    /**
     * Vier Profile, und die Sitzung des aktiven ist abgelaufen: die Maske steht mit seiner Adresse und seinem Namen da. Es ist unter einer Kennung gemerkt, die
     * der Server nicht mehr kennt (neu aufgesetzt). Liefert seine heutige Kennung und die gemerkte.
     */
    private fun expiredWithFourProfiles(): Pair<String, String> {
        val renewed = signInWithFourProfiles()
        val old = renewed.copy(userId = "00112233445566778899aabbccddeeff")
        onMain { modelOf().accounts.replace(renewed.id, old) }
        assertEquals(4, savedIds().size)
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().refreshAll() }
        waitText("Die Sitzung ist abgelaufen")
        return renewed.id to old.id
    }

    private fun savedIds() = modelOf().savedAccounts.value.map { it.id }

    /** Dieselbe Maschine unter einer Adresse, die zu keinem der gemerkten Profile gehoert. */
    private val otherAddress get() = mock.replace("127.0.0.1", "localhost")

    /**
     * Der Server wurde neu aufgesetzt und kennt das Konto unter einer anderen Kennung, und alle vier Profile sind vergeben: die Anmeldung tritt an die Stelle
     * des abgelaufenen. Bis 1.2.127 sollte man erst eines entfernen, und das ging nur angemeldet. Unter einer anderen Adresse bleibt es bei der Grenze.
     */
    @Test fun neuAufgesetzterServerErsetztDasAbgelaufeneProfil() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        val (renewed, old) = expiredWithFourProfiles()
        val before = savedIds()
        fields()[0].performTextReplacement(otherAddress)
        fields()[2].performTextInput("demo")
        screen.onNode(signIn).performClick()
        waitText("höchstens vier Profile")
        assertEquals("Nichts ersetzt", before, savedIds())
        fields()[0].performTextReplacement(mock)
        screen.onNode(signIn).performClick()
        waitText("Anfragen")
        assertEquals("Nur das abgelaufene ist ersetzt", before.map { if (it == old) renewed else it }, savedIds())
        assertEquals(renewed, modelOf().account.value?.id)
    }

    /**
     * Alle vier Plaetze belegt, und das neue Konto gehoert zu keinem davon: unter der Meldung steht "Profil entfernen", danach laeuft dieselbe Anmeldung noch
     * einmal, auch wenn das Geraet dazwischen gedreht wurde. Bis 1.2.127 verwies die Meldung auf die Einstellungen, in die abgemeldet kein Weg fuehrt.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun anmeldeseiteMachtPlatz() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        expiredWithFourProfiles()
        val before = modelOf().savedAccounts.value
        fields()[0].performTextReplacement(otherAddress)
        fields()[2].performTextInput("demo")
        screen.onNode(signIn).performClick()
        waitText("höchstens vier Profile")
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-platz.png")
        screen.activityRule.scenario.recreate()
        waitText("höchstens vier Profile")
        assertEquals("Drehen laesst die Eingaben stehen", listOf(otherAddress, "demo", "••••"), (0..2).map(::typed))
        screen.onNode(makeRoom).performScrollTo().performClick()
        val guest = hasText("Gast 3 · Server 3") and hasClickAction() and hasAnyAncestor(isPopup())
        screen.waitUntil(5_000) { screen.onAllNodes(guest).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/anmelden-platz-wahl.png")
        screen.onNode(guest).performClick()
        waitText("Das Profil „Gast 3“ wird von diesem Gerät entfernt")
        screen.onNode(hasText("Entfernen") and hasClickAction()).performClick()
        waitText("Anfragen")
        val now = modelOf().account.value!!
        assertEquals("Angemeldet unter der neuen Adresse", otherAddress to "demo", now.url to now.userName)
        assertEquals("Nur das gewaehlte ist fort", before.filter { it.userName != "Gast 3" }.map { it.id } + now.id, savedIds())
    }

    /** Wer die Anmeldeseite verlaesst, waehrend das gewaehlte Profil noch weicht, wird danach nicht doch noch angemeldet (bis 1.2.128 schon). */
    @Test fun verlassenBeimPlatzmachen() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        val profile = signInWithSecondProfile()
        val other = modelOf().savedAccounts.value.first { it.id != profile.id }
        var again = false
        screen.runOnUiThread {
            modelOf().makeRoom(other) { again = true }
            modelOf().cancelSignIn()
        }
        screen.waitUntil(10_000) { savedIds() == listOf(profile.id) }
        screen.waitForIdle()
        assertFalse(again)
    }

    /**
     * Angemeldet, und das Fenster entsteht neu, solange die Anmeldeseite noch ausblendet (gedreht, oder die App lag seit dem Tipp im Hintergrund): ihr
     * Passwort bleibt nicht fuer die naechste Maske liegen.
     */
    @Test fun passwortGehtMitDerAnmeldung() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        fields()[0].performTextReplacement(mock)
        fields()[1].performTextInput("demo")
        fields()[2].performTextInput("demo")
        screen.waitForIdle()
        screen.mainClock.autoAdvance = false
        screen.onNode(signIn).performClick()
        screen.waitUntil(10_000) { screen.waitForIdle(); modelOf().phase.value == AppModel.Phase.SIGNED_IN }
        repeat(3) { screen.mainClock.advanceTimeByFrame() }
        assertEquals("Die Anmeldeseite ist noch da", "demo", typed(1))
        screen.activityRule.scenario.recreate()
        screen.mainClock.autoAdvance = true
        waitText("Anfragen")
        assertEquals("", modelOf().keptPassword)
    }

    /** "Profil hinzufügen" mit vier Profilen: ein Hinweis nennt den Grund, "OK" schliesst ihn. Bis 1.2.127 geschah auf den Tipp nichts. */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun hoechstensVierProfile() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithFourProfiles()
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performClick()
        waitText("Profil hinzufügen")
        screen.onNode(hasText("Profil hinzufügen") and hasClickAction()).performClick()
        waitText("Höchstens vier Profile")
        screen.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/profile-grenze.png")
        screen.onNode(hasText("OK") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(hasText("Höchstens vier Profile")).fetchSemanticsNodes().isEmpty() }
        assertFalse(modelOf().isAddingAccount.value)
    }

    /** Rot umrandete Felder gehoeren zu ihrer Anmeldung: wer die Maske schliesst und wieder oeffnet, faengt neu an (bis 1.2.127 blieben sie rot). */
    @Test fun roteFelderGehenMitDerMaske() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile()
        waitText("Anfragen")
        screen.runOnUiThread { modelOf().beginAddAccount(); modelOf().login(mock, "demo", "falsch") }
        screen.waitUntil(20_000) { screen.waitForIdle(); modelOf().loginProblem.value == AppModel.LoginProblem.CREDENTIALS }
        screen.runOnUiThread { modelOf().cancelAddAccount(); modelOf().beginAddAccount() }
        assertNull(modelOf().loginProblem.value)
        assertNull(modelOf().errorMessage.value)
    }

    // ---------- Fernseher ----------

    /** Den Fokus auf den Knopf und Auswaehlen druecken. */
    @OptIn(ExperimentalTestApi::class)
    private fun press(button: SemanticsMatcher) {
        screen.onNode(button).performSemanticsAction(SemanticsActions.RequestFocus)
        screen.waitForIdle()
        screen.onNode(button).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    /** Wie auf einem Fernseher ohne Beruehrung (Robolectric beginnt jedes Fenster im Beruehrmodus, und darin nehmen Knoepfe keinen Fokus an). */
    private fun useRemote() {
        screen.waitUntil(15_000) { screen.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        screen.runOnUiThread { screen.activity.window.decorView.findFocus().requestFocusFromTouch() }
        screen.waitForIdle()
    }

    /** Ganze Lage eines Elements, auch was die Karte beim Rollen verdeckt. */
    private fun place(node: SemanticsMatcher): Rect = screen.onNode(node).fetchSemanticsNode().let { n ->
        Rect(n.positionInRoot.x, n.positionInRoot.y, n.positionInRoot.x + n.size.width, n.positionInRoot.y + n.size.height)
    }

    /** Alles steht im Bild, ohne zu rollen: von der Ueberschrift bis zum letzten Satz, innerhalb des Sicherheitsrands. */
    private fun assertAllOnScreen(state: String) {
        val root = screen.onRoot().fetchSemanticsNode().size
        val margin = 27 * screen.density.density
        val last = place(hasText("Ohne Passwort: Du bestätigst", substring = true))
        val first = place(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasText("Anmelden"))
        assertTrue("$state: von ${first.top} bis ${last.bottom} im Bild von ${root.height}", first.top >= margin && last.bottom <= root.height - margin)
        assertTrue("$state: Karte rechts neben der Marke", place(hasText("JELLYCLOUD")).right < first.left)
    }

    /**
     * Fernseher: die Maske passt ganz ins Bild (bis 1.2.127 stand "Mit Quick Connect anmelden" darunter). Scheitert die Anmeldung, liegt der Fokus noch auf
     * "Anmelden" (vorher nirgends: der naechste Druck begann im Server-Feld und oeffnete die Tastatur); in der Karte mit dem Code liegt er auf "Zurück".
     */
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherZeigtAllesUndBehaeltDenFokus() {
        useRemote()
        fields()[0].assertIsFocused()
        assertAllOnScreen("Leer")
        fields()[0].performTextReplacement(mock)
        fields()[1].performTextInput("demo")
        fields()[2].performTextInput("falsch")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-tv.png")
        press(signIn)
        waitText("Benutzername oder Passwort stimmt nicht")
        screen.waitForIdle()
        screen.onNode(signIn).assertIsFocused()
        assertAllOnScreen("Mit Fehler")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-tv-fehler.png")
        debug("/__debug/quickconnect?hold=1")
        try {
            press(quickConnect)
            waitText("Warte auf Bestätigung")
            screen.waitUntil(5_000) { screen.onAllNodes(hasText("Zurück") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-tv-quick-connect.png")
        } finally {
            debug("/__debug/quickconnect?hold=0")
        }
    }

    private fun awaitFocus(target: SemanticsMatcher) = try {
        screen.waitUntil(5_000) { screen.waitForIdle(); screen.onAllNodes(target and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("Fokus auf ${target.description}: er liegt auf ${screen.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config }}", e)
    }

    /**
     * Fernseher, alle vier Plaetze belegt: der Fokus geht auf "Profil entfernen", die Rueckfrage beginnt auf "Abbrechen", und waehrend dieselbe Anmeldung noch
     * einmal laeuft, liegt er wieder auf "Anmelden".
     */
    @OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherMachtPlatz() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        expiredWithFourProfiles()
        useRemote()
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // auch fuer die Fenster darueber
        fields()[0].performTextReplacement(otherAddress)
        fields()[2].performTextInput("demo")
        press(signIn)
        waitText("höchstens vier Profile")
        awaitFocus(makeRoom)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-tv-platz.png")
        screen.onNode(makeRoom).performKeyInput { pressKey(Key.DirectionCenter) }
        val guest = hasText("Gast 3 · Server 3") and hasClickAction() and hasAnyAncestor(hasTestTag("tvMenu"))
        screen.waitUntil(5_000) { screen.onAllNodes(guest).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/anmelden-tv-platz-wahl.png")
        screen.onNode(guest).performSemanticsAction(SemanticsActions.OnClick)
        awaitFocus(hasText("Abbrechen") and hasAnyAncestor(hasTestTag("tvDialog")))
        debug("/__debug/delay?auth=3")
        try {
            screen.onNode(hasTestTag("tvDialog")).performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionCenter) }
            awaitFocus(hasText("Anmelden"))
        } finally {
            debug("/__debug/delay?auth=0")
        }
        waitText("Anfragen")
        assertEquals("Nur das gewaehlte ist fort", listOf("demo", "Alex", "Gast 4", "demo"), modelOf().savedAccounts.value.map { it.userName })
    }

    /** Fernseher: auch der Hinweis auf die Grenze von vier Profilen ist eine Karte in der Mitte, mit dem Fokus auf "OK". */
    @OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherHoechstensVierProfile() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithFourProfiles()
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        screen.runOnUiThread { modelOf().beginAddAccount() }
        waitText("Höchstens vier Profile")
        awaitFocus(hasText("OK") and hasAnyAncestor(hasTestTag("tvDialog")))
        captureScreenRoboImage("build/outputs/roborazzi/profile-grenze-tv.png")
        screen.onNode(hasTestTag("tvDialog")).performKeyInput { pressKey(Key.DirectionCenter) }
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvDialog")).fetchSemanticsNodes().isEmpty() }
    }

    /** Fernseher, abgelaufene Sitzung: der Fokus wartet im Passwort; die anderen Profile stehen links unter der Marke und sind mit der Fernbedienung erreichbar. */
    @OptIn(ExperimentalTestApi::class)
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherAbgelaufeneSitzung() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        signInWithSecondProfile()
        waitText("Anfragen")
        debug("/__debug/expire")
        screen.runOnUiThread { modelOf().refreshAll() }
        waitText("Die Sitzung ist abgelaufen")
        useRemote()
        fields()[2].assertIsFocused()
        assertAllOnScreen("Abgelaufen")
        screen.onNodeWithText("Erneut anmelden").assertExists()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-tv-abgelaufen.png")
        val other = hasText("Alex · Ferienhaus") and hasClickAction()
        screen.onNode(quickConnect).performSemanticsAction(SemanticsActions.RequestFocus)
        screen.onNode(quickConnect).performKeyInput { pressKey(Key.DirectionLeft) }
        screen.waitForIdle()
        screen.onNode(other).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        screen.waitForIdle()
        assertTrue("Nach rechts zurueck in die Karte", screen.onAllNodes(isFocused()).fetchSemanticsNodes().single().positionInRoot.x > place(other).right)
    }
}
