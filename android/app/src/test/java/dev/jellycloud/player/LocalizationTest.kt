package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Englische Oberflaeche (P9, Apple Build 103.1 und 104.1): Android waehlt die Texte nach der Sprache des Geraets (oder der App in den Einstellungen
 * des Systems). Prueft, dass jeder Text in beiden Sprachen mit denselben Platzhaltern da ist, dass der Kern die Sprache der App uebernimmt und dass
 * Anmeldung, Startseite, Mediathek, Detailseite und Einstellungen auf Englisch kein Deutsch der Oberflaeche zeigen. Inhalte des Servers bleiben, wie
 * sie sind (der Testserver nennt seine Bibliotheken "Filme" und "Serien"). Bildaufnahmen en-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w393dp-h851dp-port-night-xxhdpi")
class LocalizationTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    /** Die anderen Tests laufen auf Deutsch; der Kern merkt sich die Sprache prozessweit. */
    @After fun backToGerman() { UiLanguage.code = "de" }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    /** Wartet auf `text`; kommt er nicht, nennt der Fehler, was stattdessen auf dem Bildschirm steht. */
    private fun waitText(text: String, ms: Long = 20_000) {
        try {
            screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("\"$text\" kam nicht; auf dem Bildschirm: ${shownTexts().take(40)}", e)
        }
    }

    private fun settle() {
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    @Test fun texteInBeidenSprachen() {
        val de = entries(File("src/main/res/values/strings.xml"))
        val en = entries(File("src/main/res/values-en/strings.xml"))
        assertTrue("zu wenige Texte: ${de.size}", de.size > 300)
        assertEquals("nur Deutsch", emptySet<String>(), de.keys - en.keys)
        assertEquals("nur Englisch", emptySet<String>(), en.keys - de.keys)
        val mismatched = de.keys.filter { placeholders(de.getValue(it)) != placeholders(en.getValue(it)) }
        assertEquals("Platzhalter verschieden", emptyList<String>(), mismatched)
        val german = Regex("[äöüÄÖÜß„]")
        assertEquals("Deutsch im Englischen", emptyList<String>(), en.filterValues { german.containsMatchIn(it) }.keys.toList())
        assertEquals("de", de["app_language"])
        assertEquals("en", en["app_language"])
    }

    @Test fun anmeldungUndKern() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        assertEquals("en", UiLanguage.code)
        assertEquals("Continue watching", HomeRows.title(HomeRows.CONTINUE))
        assertEquals("Top 10 TV shows", HomeRows.title(HomeRows.TOP_SERIES))
        assertEquals("New in Movies", HomeRows.newIn("Movies"))
        assertEquals("TV show", Format.kindName("Series"))
        assertEquals("1 title", Libraries.countLabel(1))
        assertEquals("1,234 titles", Libraries.countLabel(1234))
        assertEquals("English", dev.jellycloud.player.core.TrackLabel.language(dev.jellycloud.player.core.MediaStream(language = "eng")))
        assertEquals("German", dev.jellycloud.player.core.TrackLabel.language(dev.jellycloud.player.core.MediaStream(language = "deu")))
        // Angaben hinter der Spur (Menue "…" der Detailseite): Standard, Extern, Bild und Kanaele in der Sprache der Oberflaeche
        assertEquals(listOf("DTS", "3 channels", "Default"), dev.jellycloud.player.core.TrackLabel.details(dev.jellycloud.player.core.MediaStream(type = "Audio", codec = "dts", channels = 3, isDefault = true)))
        assertEquals(listOf("PGS", "External", "Image"), dev.jellycloud.player.core.TrackLabel.details(dev.jellycloud.player.core.MediaStream(type = "Subtitle", codec = "pgssub", isExternal = true, isTextSubtitleStream = false)))
        waitText("Sign in")
        settle()
        assertNoGerman("Anmeldung")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-anmeldung.png")
    }

    @Test fun seitenAufEnglisch() {
        signIn()
        for (tab in listOf("Home", "Movies", "TV shows", "Search")) {
            assertTrue("Reiter $tab", screen.onAllNodes(hasContentDescription(tab, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        assertNoGerman("Startseite")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-start.png")

        // Mediathek: Zahl der Titel mit Einzahl/Mehrzahl, dann ein Film
        screen.onNode(hasContentDescription("Movies")).performClick()
        waitText(" titles")
        settle()
        assertNoGerman("Mediathek")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-filme.png")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitText("Cast")
        Thread.sleep(800)
        settle()
        assertNoGerman("Detailseite")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-detail.png")
        screen.onNode(hasContentDescription("More") and hasClickAction()).performClick()
        waitText("Subtitles")
        settle()
        assertNoGerman("Menue der Detailseite")
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/en-detail-menue.png")
    }

    @Test fun einstellungenAufEnglisch() {
        signIn()
        screen.onNode(hasContentDescription("Profile", substring = true) and hasClickAction()).performClick()
        waitText("Settings")
        screen.onNode(hasText("Settings") and hasClickAction()).performClick()
        waitText("Banner, rows, and Top 10")
        settle()
        assertNoGerman("Einstellungen")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-einstellungen.png")
        screen.onNode(hasText("Player") and hasClickAction()).performClick()
        waitText("Default aspect ratio")
        settle()
        assertNoGerman("Einstellungen > Player")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-einstellungen-player.png")
    }

    /** Fernseher: obere Leiste und Startseite auf Englisch. */
    @Config(qualifiers = "en-rUS-w960dp-h540dp-land-television-night-xhdpi")
    @Test fun fernseherAufEnglisch() {
        signIn()
        assertTrue("Leiste", screen.onAllNodes(hasContentDescription("TV shows", substring = true) or hasText("TV shows"), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty())
        assertNoGerman("Fernseher")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/en-tv-start.png")
    }

    private fun signIn() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        // Gesehen und Positionen wie beim Start (andere Tests der Reihe aendern sie)
        OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/reset?all=1").post("".toRequestBody()).build()).execute().close()
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Reihen wie vorgegeben: HomeTest blendet "Weiterschauen" fuer dieses Profil aus, und im vollen Lauf bleibt die Einstellung bis hierher
        runBlocking { model().settings.update { it.copy(homeRowsByProfile = emptyMap()) } }
        waitText("Continue watching")
        Thread.sleep(1500)
        settle()
    }

    /** Alle Texte und Beschriftungen fuer die Bedienungshilfen auf dem Bildschirm. */
    private fun shownTexts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
            n.config.getOrNull(SemanticsProperties.EditableText)?.let { out += it.text }
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
            n.config.getOrNull(SemanticsProperties.StateDescription)?.let { out += it }
            n.children.forEach(::walk)
        }
        // Menues und Dialoge sind eigene Fenster mit eigener Wurzel
        screen.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }

    private fun assertNoGerman(where: String) {
        val hits = shownTexts().filter { t -> '„' in t || GERMAN.any { it.containsMatchIn(t) } }
        assertTrue("$where zeigt Deutsch der Oberflaeche: $hits", hits.isEmpty())
    }

    private fun entries(f: File): Map<String, String> {
        val x = f.readText()
        val out = linkedMapOf<String, String>()
        Regex("<string name=\"([a-z0-9_]+)\"([^>]*)>([\\s\\S]*?)</string>").findAll(x)
            .filter { "translatable=\"false\"" !in it.groupValues[2] }.forEach { out[it.groupValues[1]] = it.groupValues[3] }
        Regex("<plurals name=\"([a-z0-9_]+)\">([\\s\\S]*?)</plurals>").findAll(x).forEach { p ->
            Regex("<item quantity=\"([a-z]+)\">([\\s\\S]*?)</item>").findAll(p.groupValues[2])
                .forEach { out["${p.groupValues[1]}#${it.groupValues[1]}"] = it.groupValues[2] }
        }
        return out
    }

    private fun placeholders(s: String) = Regex("%\\d+\\$[sd]").findAll(s).map { it.value }.sorted().toList()

    companion object {
        /** Woerter der deutschen Oberflaeche, die es im Englischen nicht gibt (ganze Woerter). */
        private val GERMAN = listOf("Weiterschauen", "Startseite", "Einstellungen", "Abspielen", "Fortsetzen", "Mitteilungen", "Zurück", "Profil",
            "Suche", "Anfragen", "Gesehen", "Favorit", "Nächste", "Neu in", "Bibliothek", "Staffel", "Erscheinungsbild", "Abmelden", "Wird geladen",
            "Mehr", "Untertitel", "Automatisch", "Bildspeicher", "Schließen", "Anmelden", "Verbinden", "Informationen", "Besetzung", "Ähnliche",
            "Englisch", "Deutsch")
            .map { Regex("(?U)\\b" + Regex.escape(it) + "\\b") }
    }
}
