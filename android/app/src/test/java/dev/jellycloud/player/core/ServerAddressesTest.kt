package dev.jellycloud.player.core

import dev.jellycloud.player.core.ServerAddresses.Step
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wie ServerAddressesTests der Apple-App (Build 113) und test/server-addresses.test.js: womit eine Verbindung beginnt, welche Adresse die andere ist. */
class ServerAddressesTest {
    private val home = "http://192.0.2.10:8096"
    private val away = "https://jellyfin.example.org"

    @Test fun ohneZweiteAdresseImmerDieDesProfils() {
        assertEquals(home, ServerAddresses.start(home, null, null))
        assertEquals(home, ServerAddresses.start(home, null, away))
    }

    @Test fun mitZweiterAdresseDieZuletztErreichbare() {
        assertEquals(home, ServerAddresses.start(home, away, null))
        assertEquals(home, ServerAddresses.start(home, away, home))
        assertEquals(away, ServerAddresses.start(home, away, away))
        assertEquals(away, ServerAddresses.start(home, away, away.uppercase() + "/"))
    }

    @Test fun fremdeGemerkteAdresseZaehltNicht() {
        assertEquals(home, ServerAddresses.start(home, away, "http://198.51.100.5:8096"))
    }

    @Test fun dieAndereAdresse() {
        assertEquals(away, ServerAddresses.other(home, home, away))
        assertEquals(home, ServerAddresses.other(away, home, away))
        assertEquals(home, ServerAddresses.other("$away/", home, away))
        assertNull(ServerAddresses.other(home, home, null))
        assertNull(ServerAddresses.other(home, home, "$home/"))
        assertTrue(ServerAddresses.same(" HTTP://Jf.Test// ", "http://jf.test"))
        assertFalse(ServerAddresses.same("http://jf.test", "https://jf.test"))
    }

    // ---------- Profile wiedererkennen, Umleitungen ----------

    private fun account(url: String, userId: String = "u1", serverId: String? = "s1", alternate: String? = null) =
        StoredAccount(url, "Zuhause", userId, "demo", "t", deviceId = "d", serverId = serverId, alternateUrl = alternate)

    @Test fun einProfilGehoertZuServerUndBenutzer() {
        val mine = account(home)
        val other = account(home, userId = "u2")
        assertEquals(mine, ServerAddresses.profile(listOf(other, mine), away, "S-1", "U-1"))
        assertEquals(other, ServerAddresses.profile(listOf(other, mine), away, "s1", "u2"))
        assertNull("anderer Benutzer", ServerAddresses.profile(listOf(mine), home, "s1", "u3"))
        assertNull("anderer Server", ServerAddresses.profile(listOf(mine), away, "s2", "u1"))
        assertNull("Kennung fehlt", ServerAddresses.profile(listOf(account(home, serverId = null)), away, null, "u1"))
        // An DIESER Adresse gilt es auch ohne Kennung und mit neu aufgesetztem Server
        assertEquals(mine, ServerAddresses.profile(listOf(mine), "$home/", "s2", "u1"))
        val second = account("http://alt.test", serverId = null, alternate = away)
        assertEquals("die Adresse vor der Kennung", second, ServerAddresses.profile(listOf(mine, second), away, "s1", "u1"))
    }

    @Test fun doppeltGemerktZaehltDasAbgelaufene() {
        val first = account(home)
        val second = account("http://alt.test")
        assertEquals(first, ServerAddresses.profile(listOf(first, second), away, "s1", "u1"))
        assertEquals(second, ServerAddresses.profile(listOf(first, second), away, "s1", "u1", preferred = second.id))
        // Ein Profil an DIESER Adresse geht auch dann vor
        assertEquals(first, ServerAddresses.profile(listOf(first, second), home, "s1", "u1", preferred = second.id))
    }

    @Test fun woDieAntwortHerkam() {
        val path = "/System/Info/Public"
        assertEquals(home, ServerAddresses.answered(listOf(home + path), path))
        assertEquals(away, ServerAddresses.answered(listOf("http://jellyfin.example.org$path", away + path), path))
        assertEquals("$away/jellyfin", ServerAddresses.answered(listOf(home + path, "$away/jellyfin/system/info/public/?a=1#b"), path))
        assertNull("Anmeldeseite eines Netzes", ServerAddresses.answered(listOf(home + path, "https://hotspot.example.org/login?to=$path"), path))
        assertNull("nie von https auf http", ServerAddresses.answered(listOf(away + path, home + path), path))
        assertNull("auch nicht unterwegs", ServerAddresses.answered(listOf(away + path, home + path, away + path), path))
    }

    @Test fun umgeleiteteAdresseWirdErsetzt() {
        val secure = "https://192.0.2.10:8920"
        assertEquals(secure to null, ServerAddresses.replaced(home, null, home, secure))
        assertEquals(secure to away, ServerAddresses.replaced(home, away, "$home/", secure))
        assertEquals(home to secure, ServerAddresses.replaced(home, away, away, secure))
        assertEquals("beide fallen zusammen", away to null, ServerAddresses.replaced(home, away, home, away))
        assertEquals(home to null, ServerAddresses.replaced(home, away, away, home))
        assertEquals("eine fremde aendert nichts", home to away, ServerAddresses.replaced(home, away, "http://alt.test", secure))
        assertEquals("dieselbe bleibt, wie sie steht", home to away, ServerAddresses.replaced(home, away, home, "$home/"))
    }

    // ---------- Apple 115.9: welche Adresse gilt, Hinweis "Verbunden über …" ----------

    @Test fun gezeigteAdresseIstDieBenutzte() {
        // Mit zweiter Adresse die, ueber die die App verbunden ist; sonst (ohne zweite, ohne Verbindung, fremde Adresse) die des Profils
        assertEquals(away, ServerAddresses.shown(away, home, away))
        assertEquals(away, ServerAddresses.shown("$away/", home, away))
        assertEquals(home, ServerAddresses.shown(home, home, away))
        assertEquals(home, ServerAddresses.shown(null, home, away))
        assertEquals(home, ServerAddresses.shown(away, home, null))
        assertEquals(home, ServerAddresses.shown("http://198.51.100.5:8096", home, away))
        assertEquals(home, ServerAddresses.shown("$home/", home, "$home/"))
    }

    @Test fun hinweisNurMitZweiterAdresse() {
        assertEquals(ServerAddresses.Notice(ServerAddresses.Kind.INTERNAL, "192.0.2.10:8096"), ServerAddresses.notice(home, home, away))
        assertEquals(ServerAddresses.Notice(ServerAddresses.Kind.EXTERNAL, "jellyfin.example.org"), ServerAddresses.notice("$away/", home, away))
        assertNull(ServerAddresses.notice(home, home, null))
        assertNull(ServerAddresses.notice(null, home, away))
        assertNull(ServerAddresses.notice(home, home, "$home/"))
        assertNull(ServerAddresses.notice("http://198.51.100.5:8096", home, away))
        assertEquals("jf.example.org/jellyfin", ServerAddresses.bare(" HTTPS://jf.example.org/jellyfin/ "))
    }

    @Test fun adresseBrichtAnIhrenTeilen() {
        val z = ServerAddresses.ZERO_WIDTH_SPACE
        assertEquals("192.${z}0.${z}2.${z}10${z}:8096", ServerAddresses.breakable("192.0.2.10:8096"))
        assertEquals("jf.${z}example.${z}org/${z}jellyfin", ServerAddresses.breakable("jf.example.org/jellyfin"))
        // Ein Doppelpunkt ohne Ziffer dahinter ist kein Port: keine Umbruchstelle davor
        assertEquals("nas:/${z}/${z}x", ServerAddresses.breakable("nas://x"))
        assertEquals("192.0.2.10:8096", ServerAddresses.breakable("192.0.2.10:8096").replace(z.toString(), ""))
    }

    @Test fun regelnDerKapsel() {
        val s = ServerAddresses
        assertEquals(Step.SHOW, s.noticeStep(splash = false, otherNotice = false, cardOpen = false, playing = false))
        assertEquals(Step.WAIT, s.noticeStep(splash = true, otherNotice = false, cardOpen = false, playing = false))
        assertEquals(Step.WAIT, s.noticeStep(splash = false, otherNotice = true, cardOpen = false, playing = false))
        // An der offenen Karte "Auf diesem Gerät fortsetzen" wartet er (bis 1.2.128 entfiel er schon neben der zugeklappten Kapsel)
        assertEquals(Step.WAIT, s.noticeStep(splash = false, otherNotice = false, cardOpen = true, playing = false))
        // Der Player hat Vorrang, auch vor dem Warten
        assertEquals(Step.DROP, s.noticeStep(splash = true, otherNotice = true, cardOpen = true, playing = true))
    }

    /** Eine Reihenfolge fuer alle Kapseln ueber der Reiterleiste; ein kurzer Hinweis aendert nicht, welche steht. */
    @Test fun reihenfolgeDerKapseln() {
        val all = BottomCapsule.entries.toSet()
        assertEquals(BottomCapsule.RETRY, BottomCapsule.first(all))
        assertEquals(BottomCapsule.ADDRESS, BottomCapsule.first(all - BottomCapsule.RETRY))
        assertEquals("die eigene Uebertragung vor der Wiedergabe anderswo", BottomCapsule.CAST, BottomCapsule.first(all, standing = true))
        assertEquals(BottomCapsule.HANDOFF, BottomCapsule.first(all - BottomCapsule.CAST, standing = true))
        assertEquals(BottomCapsule.QUESTION, BottomCapsule.first(setOf(BottomCapsule.RESET, BottomCapsule.QUESTION)))
        assertNull(BottomCapsule.first(emptySet()))
        assertNull(BottomCapsule.first(setOf(BottomCapsule.NEWS), standing = true))
    }

    @Test fun aeltereProfileOhneZweiteAdresseBleibenLesbar() {
        val json = """{"url":"http://192.0.2.10:8096","serverName":"Zuhause","userId":"u1","userName":"demo","token":"t","deviceId":"d1"}"""
        val a = JellyJson.decodeFromString<StoredAccount>(json)
        assertNull(a.alternateUrl)
        assertNull(a.serverId)
        assertEquals("http://192.0.2.10:8096|u1", a.id)
        val s = JellyJson.decodeFromString<SeerrAccount>("""{"url":"http://192.0.2.10:5055","cookie":"c","userName":"demo"}""")
        assertNull(s.alternateUrl)
    }
}
