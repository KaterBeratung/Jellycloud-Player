package dev.jellycloud.player.app

import android.os.Bundle
import com.google.android.gms.cast.MediaStatus
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.CastRules.Phase
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.onMain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Die Bruecke zu Google (`GoogleCast`), soweit sie ohne Google-Dienste zu pruefen ist: Sitzung, Suche und Mitteilung zeigt nur ein Geraet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GoogleCastTest {
    private fun media(item: String, seconds: Int) = """{"contentId":"http://server/Videos/$item/stream.mp4?ApiKey=geheim","streamType":"BUFFERED","contentType":"video/mp4",
        "duration":$seconds,"metadata":{"metadataType":2,"title":"Zwei","seriesTitle":"Harbor Lights","season":1,"episode":2},
        "tracks":[{"trackId":3,"type":"TEXT","trackContentType":"text/vtt"},{"trackId":4,"type":"TEXT","trackContentType":"text/vtt"},{"trackId":9,"type":"VIDEO","trackContentType":"video/mp4"}],
        "customData":{"itemId":"$item","mediaSourceId":"v1","playSessionId":"p1","audioStreamIndex":2,"subtitleStreamIndex":null,"runtimeTicks":${seconds * 10_000_000L},
        "startPositionTicks":300000000,"canSeek":true,"canClientSeek":true}}"""

    /** Ein Medienstand, wie ihn der Jellyfin-Empfaenger meldet, durch die Klasse der Bibliothek und wieder heraus. */
    private fun read(status: String, positionMs: Long = 12_500) = CastRules.mediaOf(castMediaOf(MediaStatus(JSONObject(status)).toJson()!!, positionMs), null, 42)!!
    private fun status(state: String, more: String = "") =
        """{"mediaSessionId":7,"playbackRate":1,"playerState":"$state","currentTime":3,"supportedMediaCommands":15,"activeTrackIds":[9,4]$more,"media":${media("a1", 100)}}"""

    /** Die Bibliothek laesst nichts weg, was die Regeln brauchen: `CastRules.mediaOf` liest denselben Stand wie unter Windows. */
    @Test fun derMedienstandBleibtGanz() {
        val m = read(status("PLAYING"))
        assertEquals(listOf(7, Phase.PLAYING, null, "a1", "v1", "p1", 2, 4, null), listOf(m.id, m.phase, m.ended, m.itemId, m.mediaSourceId, m.playSessionId, m.audioIndex, m.text, m.burned))
        assertEquals(listOf(listOf(9, 4), listOf(3, 4)), listOf(m.active, m.texts))
        assertEquals("die Stelle jetzt, nicht die der Meldung", listOf<Any>(125_000_000L, 1_000_000_000L, 42L), listOf(m.positionTicks, m.runTimeTicks, m.at))
        assertEquals(listOf(true, true, false), listOf(m.canSeek, CastRules.isOwn(m, "geheim"), CastRules.isOwn(m, "anderes")))
        assertEquals("Harbor Lights · S1 · E2", CastRules.titleOf(CastRules.itemOf(m)))
        assertEquals(Phase.PAUSED, read(status("PAUSED")).phase)
        assertEquals(Phase.BUFFERING, read(status("BUFFERING")).phase)
        for (reason in listOf("FINISHED", "CANCELLED", "INTERRUPTED", "ERROR")) {
            val end = read(status("IDLE", ""","idleReason":"$reason""""))
            assertEquals(listOf(Phase.IDLE, reason, "a1"), listOf(end.phase, end.ended, end.itemId))
        }
    }

    /** Waehrend der naechste Titel laedt, nennt ihn das Geraet nur in extendedStatus: die Bibliothek legt ihn ueber den Stand davor. */
    @Test fun derNaechsteTitelLaedt() {
        val next = ""","idleReason":"INTERRUPTED","extendedStatus":{"playerState":"LOADING","mediaSessionId":8,"media":${media("b2", 60)}}"""
        val m = read(status("IDLE", next))
        assertEquals(listOf(Phase.LOADING, "b2", 60 * Handoff.TICKS_PER_SECOND, 0L), listOf(m.phase, m.itemId, m.runTimeTicks, m.positionTicks))
        assertEquals("seine Nummer, sonst gehoerte er noch zum alten Stand", 8, m.id)
    }

    /** Fuer eine laufende Sitzung steht eine Route nur, wenn sie deren Nummer nennt; die Angabe ohne Wert nimmt kein Geraet aus der Liste. */
    @Test fun sitzungOderGeraet() {
        fun extras(session: String?) = Bundle().apply { putString("com.google.android.gms.cast.EXTRA_SESSION_ID", session) }
        assertEquals(listOf(false, false, false, true), listOf(null, Bundle(), extras(null), extras("s1")).map(::isSessionRoute))
    }

    /** Ohne Google-Dienste (hier fehlen sie wie auf manchem Handy) gibt es kein Google Cast, und nichts stuerzt ab. */
    @Test fun ohneGoogleDienste() {
        val app = RuntimeEnvironment.getApplication()
        assertFalse(GoogleCast.isHere(app))
        assertNull(onMain { GoogleCast.open(app) })
    }

    @Test @Config(qualifiers = "television")
    fun nieAufDemFernseher() = assertFalse(GoogleCast.isHere(RuntimeEnvironment.getApplication()))

    /** Kein Dienst, Empfaenger oder Anbieter des zusammengefuehrten Manifests, der mit der App beginnt, gehoert zu Google Cast. */
    @Test fun nichtsOeffnetSichMitDerApp() {
        val app = RuntimeEnvironment.getApplication()
        val flags = android.content.pm.PackageManager.GET_PROVIDERS or android.content.pm.PackageManager.GET_META_DATA
        val info = app.packageManager.getPackageInfo(app.packageName, flags)
        val names = info.providers.orEmpty().flatMap { p -> listOf(p.name) + p.metaData?.keySet().orEmpty() }
        assertTrue("$names", names.isNotEmpty() && names.none { "cast" in it || "mediarouter" in it })
    }

    /** Was die Bibliothek beim Oeffnen liest: der Empfaenger des Jellyfin-Projekts bzw. der zuletzt vom Server genannte, und wohin ein Tipp fuehrt. */
    @Test fun vorgaben() {
        val app = RuntimeEnvironment.getApplication()
        val options = CastOptionsProvider().getCastOptions(app)
        assertEquals(CastRules.RECEIVER, options.receiverApplicationId)
        assertEquals(CastNotificationActivity::class.java.name, options.castMediaOptions?.notificationOptions?.targetActivityClassName)
        app.getSharedPreferences("jellycloud", 0).edit().putString("castReceiver", "6F511C87").commit()
        assertEquals("6F511C87", CastOptionsProvider().getCastOptions(app).receiverApplicationId)
    }
}
