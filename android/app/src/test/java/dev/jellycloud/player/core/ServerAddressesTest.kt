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
        assertEquals(Step.SHOW, s.noticeStep(splash = false, otherNotice = false, handoff = false, playing = false))
        assertEquals(Step.WAIT, s.noticeStep(splash = true, otherNotice = false, handoff = false, playing = false))
        assertEquals(Step.WAIT, s.noticeStep(splash = false, otherNotice = true, handoff = false, playing = false))
        // "Auf diesem Gerät fortsetzen" und der Player haben Vorrang, auch vor dem Warten
        assertEquals(Step.DROP, s.noticeStep(splash = true, otherNotice = true, handoff = true, playing = false))
        assertEquals(Step.DROP, s.noticeStep(splash = false, otherNotice = false, handoff = false, playing = true))
        assertTrue(s.keepsNotice(handoff = false, playing = false))
        assertFalse(s.keepsNotice(handoff = true, playing = false))
        assertFalse(s.keepsNotice(handoff = false, playing = true))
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
