package dev.jellycloud.player

import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.TrackWish
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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

    private suspend fun unsigned() = JellyfinClient(JellyfinClient.probe(base).url, deviceId = "android-test-device", clientVersion = BuildConfig.VERSION_NAME)

    @Test fun signInAndHomeRows() = runBlocking {
        val c0 = unsigned()
        val auth = c0.authenticateByName("demo", "demo")
        val client = c0.withSession(auth.accessToken, auth.user.id)
        assertEquals(base.trimEnd('/'), client.baseUrl)
        assertTrue(client.authHeader.contains("Client=\"Jellycloud\""))
        assertTrue(client.authHeader.contains("Version=\"${BuildConfig.VERSION_NAME}\""))
        val views = client.getViews()
        assertTrue("Neu hinzugefuegt ist leer", views.any { client.getLatest(it.id).isNotEmpty() })
        client.getResume() // darf leer sein, muss aber ohne Fehler kommen
        assertTrue(client.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "24")).items.isNotEmpty())
    }

    @Test fun wrongPasswordIsRefused() = runBlocking {
        val e = runCatching { unsigned().authenticateByName("demo", "falsch") }.exceptionOrNull()
        assertTrue("$e", e is JellyfinError && e.status == 401)
    }

    @Test fun playbackPlanForAMovie() = runBlocking {
        val probe = JellyfinClient.probe(base)
        val c0 = JellyfinClient(probe.url, deviceId = "android-test-device")
        val auth = c0.authenticateByName("demo", "demo")
        val client = c0.withSession(auth.accessToken, auth.user.id)
        val movie = client.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.first()
        suspend fun plan(request: PlaybackPlanner.Request, force: Boolean) =
            PlaybackPlanner.plan(client, request, AppPrefs(), PlaybackPlanner.Device(), "de", network = { null }, forceTranscode = force)
        val plan = plan(PlaybackPlanner.Request(movie.id), false)
        val url = plan.resolved.url
        assertTrue(url, url.startsWith(base.trimEnd('/') + "/"))
        // Das Token gehoert in den Kopf Authorization, nie in die Adresse
        assertFalse(url, Regex("api_?key|access_token", RegexOption.IGNORE_CASE).containsMatchIn(url))
        assertEquals("DirectPlay", plan.method)
        assertTrue(plan.resolved.mediaSourceId.orEmpty().isNotEmpty())
        // Mit Transcode-Rueckfall: ein HLS-Strom des Servers, ebenfalls ohne Token in der Adresse. Nichts spricht gegen die Datei (H.264 und AAC stehen im
        // Profil), der Server nennt keinen Grund und kopiert das Bild: so heisst es auch in der App (PlaybackRules.outlook)
        val fallback = plan(PlaybackPlanner.Request(movie.id, TrackWish.Choice(plan.resolved.mediaSourceId), startMs = 60_000L), true)
        assertTrue(fallback.hls)
        assertTrue(fallback.resolved.url, "VideoCodec=h264" in fallback.resolved.url && "TranscodeReasons" !in fallback.resolved.url)
        assertEquals("DirectStream", fallback.method)
        assertEquals(60_000L, fallback.startMs)
        assertFalse(Regex("api_?key", RegexOption.IGNORE_CASE).containsMatchIn(fallback.resolved.url))
    }

    /** Apple-App 122.2: "Abspielen" einer Serie bekommt die Folge gleich mit ihren Mediendateien und plant damit, ohne sie einzeln zu holen. */
    @Test fun seriesStartComesWithItsFiles() = runBlocking {
        val c0 = unsigned()
        val auth = c0.authenticateByName("demo", "demo")
        val client = c0.withSession(auth.accessToken, auth.user.id)
        val series = client.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Series", "limit" to "1")).items.first()
        val plain = SeasonChoice.seriesTarget(client, series.id).episode!!
        assertTrue("die Liste nennt keine Mediendateien", plain.mediaSources.isNullOrEmpty())
        val full = SeasonChoice.seriesTarget(client, series.id, full = true).episode!!
        assertEquals(plain.id, full.id)
        assertTrue("mit Mediendateien", !full.mediaSources.isNullOrEmpty())
        val plan = PlaybackPlanner.plan(client, PlaybackPlanner.Request(full.id), AppPrefs(), PlaybackPlanner.Device(), "de", network = { null }, known = full)
        assertEquals(full.id, plan.item.id)
        assertTrue(plan.resolved.url.startsWith(base.trimEnd('/') + "/"))
    }
}
