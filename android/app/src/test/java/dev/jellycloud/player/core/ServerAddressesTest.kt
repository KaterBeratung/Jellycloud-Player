package dev.jellycloud.player.core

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
