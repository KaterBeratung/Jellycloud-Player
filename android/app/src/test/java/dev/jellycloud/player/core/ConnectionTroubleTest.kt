package dev.jellycloud.player.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

/** Ein Fehlertext fuer alle Seiten (Apple 121.5 `ConnectionTroubleTests`, 121.1; Windows test/connection-trouble.test.js). */
class ConnectionTroubleTest {
    @After fun sprache() { UiLanguage.code = "de" }

    /** Gegenprobe: `e.status in 300..399` oder `isGatewayStatus` in `isConnectionError` streichen: die Erwartungen zu 302 bzw. 502/520 scheitern. */
    @Test fun wasAlsFehlendeVerbindungZaehlt() {
        assertTrue(ConnectionTrouble.isConnectionError(JellyfinError("Netz", code = JellyfinError.Code.OFFLINE)))
        assertTrue(ConnectionTrouble.isConnectionError(JellyfinError("Frist", code = JellyfinError.Code.TIMEOUT)))
        assertTrue("Anmeldeseite eines WLANs", ConnectionTrouble.isConnectionError(JellyfinError("Webseite", code = JellyfinError.Code.NOT_JELLYFIN)))
        assertTrue("ein anderer Server", ConnectionTrouble.isConnectionError(JellyfinError("Fremd", code = JellyfinError.Code.OTHER_SERVER)))
        assertTrue("Weiterleitung", ConnectionTrouble.isConnectionError(JellyfinError("Umleitung", 302)))
        for (s in listOf(502, 503, 504, 520, 524, 530)) assertTrue("HTTP $s", ConnectionTrouble.isConnectionError(JellyfinError("HTTP $s", s)))
        for (s in listOf(500, 501, 505, 519, 531, 404, 403)) assertFalse("HTTP $s", ConnectionTrouble.isConnectionError(JellyfinError("HTTP $s", s)))
        assertFalse("abgelaufene Anmeldung", ConnectionTrouble.isConnectionError(JellyfinError("Nicht angemeldet", 401)))
        assertFalse("nicht lesbar", ConnectionTrouble.isConnectionError(JellyfinError("Die Antwort des Servers ist nicht lesbar")))
        assertTrue("Seerr ohne Antwort", ConnectionTrouble.isConnectionError(SeerrError("Netzwerkfehler", code = SeerrError.OFFLINE)))
        assertTrue("Seerr Frist", ConnectionTrouble.isConnectionError(SeerrError("Frist", code = SeerrError.TIMEOUT)))
        assertTrue("Seerr hinter Cloudflare", ConnectionTrouble.isConnectionError(SeerrError("HTTP 522", 522)))
        assertFalse("Seerr 500", ConnectionTrouble.isConnectionError(SeerrError("HTTP 500", 500)))
        assertFalse("Quick Connect", ConnectionTrouble.isConnectionError(SeerrError("abgelehnt", code = "QC_denied")))
        assertTrue("rohes IOException", ConnectionTrouble.isConnectionError(IOException("reset")))
        assertFalse(ConnectionTrouble.isConnectionError(IllegalStateException("kaputt")))
    }

    /** Die Seite gibt nur den Satz weiter; Titel und Lage folgen aus ihm, in beiden Sprachen. */
    @Test fun satzTitelUndLage() {
        for (lang in listOf("de", "en")) {
            UiLanguage.code = lang
            for (t in ConnectionTrouble.entries) assertEquals(t, ConnectionTrouble.fromMessage(t.message))
            assertNull(ConnectionTrouble.fromMessage("HTTP 500"))
            assertNull(ConnectionTrouble.fromMessage(null))
        }
        UiLanguage.code = "de"
        assertEquals("Über den Wolken ist gerade niemand", ConnectionTrouble.of(networkMissing = false).title)
        assertEquals("Keine Verbindung", ConnectionTrouble.of(networkMissing = true).title)
        UiLanguage.code = "en"
        assertEquals("Your server isn’t responding. Check your connection or try again in a moment.", ConnectionTrouble.NO_ANSWER.message)
        assertEquals("Server isn’t responding", ConnectionTrouble.NO_ANSWER.notice)
    }

    /** Antwortet ein anderer Server, sagen das Seite und Hinweis. Gegenprobe: in `of(e)` nur `current` liefern: die ersten beiden Erwartungen scheitern. */
    @Test fun andererServer() {
        val stranger = JellyfinError("Fremd", code = JellyfinError.Code.OTHER_SERVER)
        assertEquals(ConnectionTrouble.OTHER_SERVER.message, ConnectionTrouble.pageError(stranger, "Filme"))
        assertEquals("Nicht gespeichert. Ein anderer Server antwortet.", ConnectionTrouble.notDone("Nicht gespeichert.", stranger))
        assertEquals(ConnectionTrouble.NO_ANSWER.message, ConnectionTrouble.pageError(JellyfinError("Frist", code = JellyfinError.Code.TIMEOUT), "Filme"))
        assertEquals("Dein Jellyfin-Konto hat dafür keine Berechtigung.", ConnectionTrouble.pageError(JellyfinError("Nicht angemeldet", 401), "Filme"))
    }

    /** Gegenprobe: in `brief` die Grenze streichen: die Erwartung zur langen Meldung scheitert. */
    @Test fun kurzerGrundNachDemVersuch() {
        assertEquals(ConnectionTrouble.Notice("Server antwortet nicht", ConnectionTrouble.NO_ANSWER), ConnectionTrouble.retryNotice(ConnectionTrouble.NO_ANSWER.message))
        assertEquals(ConnectionTrouble.Notice("Keine Verbindung", ConnectionTrouble.NO_NETWORK), ConnectionTrouble.retryNotice(ConnectionTrouble.NO_NETWORK.message))
        assertEquals(ConnectionTrouble.Notice("HTTP 500", null), ConnectionTrouble.retryNotice("HTTP 500"))
        assertEquals("Erster Satz", ConnectionTrouble.brief("Erster Satz. Zweiter Satz."))
        assertEquals("Unerwarteter Fehler", ConnectionTrouble.brief("x".repeat(ConnectionTrouble.BRIEF_LIMIT + 1)))
        assertEquals("x".repeat(ConnectionTrouble.BRIEF_LIMIT), ConnectionTrouble.brief("x".repeat(ConnectionTrouble.BRIEF_LIMIT)))
        assertEquals("Unerwarteter Fehler", ConnectionTrouble.brief("<html>\n<body>"))
        assertEquals("Unerwarteter Fehler", ConnectionTrouble.brief("  "))
        assertEquals("Server antwortet nicht.", ConnectionTrouble.sentence("Server antwortet nicht"))
        assertEquals("Fertig!", ConnectionTrouble.sentence("Fertig!"))
    }

    /** Scheiterte die sichere Verbindung, sagt der kurze Grund das (auch tief in der Kette), sonst die Lage. */
    @Test fun sichereVerbindung() {
        val ssl = JellyfinError("Netzwerkfehler", code = JellyfinError.Code.OFFLINE, cause = SSLHandshakeException("cert"))
        assertEquals("Sichere Verbindung gescheitert", ConnectionTrouble.shortReason(ssl, ConnectionTrouble.NO_ANSWER))
        val cert = JellyfinError("Netzwerkfehler", code = JellyfinError.Code.OFFLINE, cause = IOException("x", CertificateException("abgelaufen")))
        assertEquals("Sichere Verbindung gescheitert", ConnectionTrouble.shortReason(cert, ConnectionTrouble.NO_ANSWER))
        assertEquals("Keine Verbindung", ConnectionTrouble.shortReason(JellyfinError("Netz", code = JellyfinError.Code.OFFLINE), ConnectionTrouble.NO_NETWORK))
        assertEquals("Server antwortet nicht", ConnectionTrouble.shortReason(null, ConnectionTrouble.NO_ANSWER))
    }
}
