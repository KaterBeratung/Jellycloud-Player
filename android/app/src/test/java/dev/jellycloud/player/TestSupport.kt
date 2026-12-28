package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Sealer
import dev.jellycloud.player.core.SettingsStore
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** Ersatz fuer den Android Keystore (in Robolectric nicht vorhanden): AES-GCM mit festem Schluessel. */
class TestSealer : Sealer {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    override fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return c.iv + c.doFinal(plain)
    }
    override fun open(data: ByteArray): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        c.doFinal(data, 12, data.size - 12)
    }.getOrNull()
}

/** Wartet auf `text` (auch als Teil); kommt er nicht, nennt der Fehler, was stattdessen in allen Fenstern steht (Menues haben eigene Wurzeln). */
fun ComposeTestRule.waitForText(text: String, ms: Long = 20_000) {
    try {
        waitUntil(ms) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        val shown = mutableListOf<String>()
        fun walk(n: SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.Text)?.forEach { shown += it.text }
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.let { shown += it }
            n.children.forEach(::walk)
        }
        runCatching { onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk) }
        throw AssertionError("\"$text\" kam nicht; auf dem Bildschirm: ${shown.take(40)}", e)
    }
}

/**
 * Fuehrt `work` wie die App auf dem Hauptfaden aus und wartet auf das Ergebnis. Der Hauptfaden ist im Test der Testfaden: `runBlocking` hielte ihn an, und
 * was dort erst weitergehen muss (etwa ein laufendes Speichern der Profile, auf das `work` wartet), kaeme nie dran. Hier laeuft seine Schleife weiter.
 */
internal fun <T> onMain(work: suspend () -> T): T {
    val task = CoroutineScope(Dispatchers.Main.immediate).async { work() }
    val until = System.nanoTime() + 30_000_000_000
    while (!task.isCompleted && System.nanoTime() < until) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }
    assertTrue("Die Arbeit auf dem Hauptfaden kommt zum Ende", task.isCompleted)
    return runBlocking { task.await() }
}

/** Reicht eine Anfrage an den Testserver `to` weiter, wie ein Rechner davor (`http` folgt keinen Umleitungen); einen Steuerkanal nimmt er nicht an. */
internal fun RecordedRequest.forward(to: String, http: OkHttpClient): MockResponse {
    if (getHeader("Upgrade") != null) return MockResponse().setResponseCode(404)
    val sent = body.takeUnless { method == "GET" }?.readByteString()?.toRequestBody(getHeader("Content-Type")?.toMediaTypeOrNull())
    return http.newCall(Request.Builder().url(to + path).headers(headers.newBuilder().removeAll("Host").build()).method(method!!, sent).build()).execute().use {
        MockResponse().setResponseCode(it.code).setHeaders(it.headers.newBuilder().removeAll("Transfer-Encoding").build()).setBody(Buffer().write(it.body!!.bytes()))
    }
}

/** Prueft die Verbindung zu Seerr wie die App. */
internal fun checkSeerr(model: AppModel, quiet: Boolean = false) = onMain { model.seerr.check(quiet) }

/** Das App-Modell der Tests: Profile in einer eigenen Datei mit `TestSealer`, Einstellungen wie nach der Installation, kurze Abfragen bei Quick Connect. */
fun useTestAccounts(dir: File) {
    AppModel.POLL_MS = 200
    AppModel.storeFactory = { AccountStore(File(dir, "accounts.bin"), TestSealer()) }
    AppModel.notificationDir = { File(dir, "notifications") }
    AppModel.rankingFile = { File(dir, "top10.json") }
    AppModel.requestsFile = { File(dir, "requests.json") }
    AppModel.logDir = { File(dir, "logs") }
    AppModel.showStartAnimation = false
    // Keine Konfiguration einer alten App (Robolectric hat keinen Keystore; LegacyImportTest gibt eigene)
    AppModel.legacySource = { null }
    // Keine Suche nach Updates im Netz (UpdateTest gibt einen eigenen Server)
    AppModel.updateApi = null
    // Kein Google Cast, also auch keine Suche im Netz (CastTest gibt ein nachgebautes Geraet)
    AppModel.castHere = { false }
    AppModel.castDevices = { null }
    dev.jellycloud.player.app.CastHub.cardWanted.value = false
    // Die Fabrik der Modelle behaelt im Testprozess die `Application` des ersten Tests: nach einem Test am Fernseher hielte sich das Modell auch auf dem
    // Handy fuer einen (kein Hinweis auf die benutzte Adresse) und umgekehrt
    ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
    // Ein Kurzbefehl am App-Symbol gehoert dem Prozess (Robolectric behaelt ihn zwischen Tests): keiner aus einem vorigen Test
    dev.jellycloud.player.app.QuickActionInbox.clear()
    // Ebenso eine Wiedergabe: liess ein voriger Test sie offen, begaenne der naechste keine eigene, und ihr Ende ginge an das alte Modell
    if (PlaybackHost.isActive) PlaybackHost.finished(0L, 0L, false, null, null)
    // Auch die Einstellungen gehoeren dem Prozess (DataStore): ohne das erbte ein Test ausgeblendete Reihen und Farben eines vorigen, und ob er
    // bestand, hing an der Reihenfolge der Klassen
    val scope = CoroutineScope(Job() + Dispatchers.Default)
    runBlocking { SettingsStore(ApplicationProvider.getApplicationContext(), scope).update { AppPrefs() } }
    scope.cancel()
}
