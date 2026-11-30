package dev.jellycloud.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Gegen den Testserver der Windows-App (tools/mock-server.js, Zugang demo/demo), den tools\test-android.ps1 startet und als -PjcMock uebergibt.
 * So rechnen beide Apps mit denselben Testdaten. Ohne Testserver werden die Tests uebersprungen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class MockServerTest {
    private val base = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt (tools\\test-android.ps1 startet ihn)", base.isNotEmpty())

    private fun login() = Catalog.login(base, "demo", "demo", "android-test-device")

    @Test fun signInAndHomeRows() {
        val session = login()
        assertEquals(base.trimEnd('/'), session.base)
        assertTrue(session.authorization.contains("Client=\"Jellycloud\""))
        assertTrue(session.authorization.contains("Version=\"${BuildConfig.VERSION_NAME}\""))
        assertTrue("Neu hinzugefuegt ist leer", Catalog.latest(session).isNotEmpty())
        Catalog.resume(session) // darf leer sein, muss aber ohne Fehler kommen
        assertTrue(Catalog.browse(session, "Movie", 0, 24).isNotEmpty())
    }

    @Test fun wrongPasswordIsRefused() {
        val e = runCatching { Catalog.login(base, "demo", "falsch", "android-test-device") }.exceptionOrNull()
        assertTrue(e is CatalogError && e.status == 401)
    }

    @Test fun playbackPlanForAMovie() {
        val session = login()
        val movie = Catalog.browse(session, "Movie", 0, 24).first()
        val planner = PlaybackPlanner(session)
        val plan = planner.plan(RuntimeEnvironment.getApplication(), PlaybackTitle(movie.id, movie.name, movie.type, movie.durationMs),
            0L, null, null, false, false, null)
        val url = plan.getString("url").orEmpty()
        assertTrue(url, url.startsWith(base.trimEnd('/') + "/"))
        // Das Token gehoert in den Kopf Authorization, nie in die Adresse
        assertFalse(url, Regex("api_?key|access_token", RegexOption.IGNORE_CASE).containsMatchIn(url))
        assertTrue(plan.getString("method") in setOf("DirectPlay", "DirectStream", "Transcode"))
        assertTrue(plan.getString("mediaSourceId").orEmpty().isNotEmpty())
        // Mit Transcode-Rueckfall: ein HLS-Strom des Servers, ebenfalls ohne Token in der Adresse
        val fallback = planner.plan(RuntimeEnvironment.getApplication(), PlaybackTitle(movie.id, movie.name, movie.type, movie.durationMs),
            60_000L, null, null, true, true, plan.getString("mediaSourceId"))
        assertTrue(fallback.getBoolean("hls"))
        assertEquals(60_000L, fallback.getLong("startMs"))
        assertFalse(Regex("api_?key", RegexOption.IGNORE_CASE).containsMatchIn(fallback.getString("url").orEmpty()))
    }
}
