package dev.jellycloud.player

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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.MessageDigest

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
}
