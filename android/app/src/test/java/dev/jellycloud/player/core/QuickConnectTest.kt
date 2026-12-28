package dev.jellycloud.player.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Die 13 Faelle aus test/quick-connect.test.js (dort aus QuickConnectAuthorizeTests.swift der Apple-App). */
class QuickConnectTest {
    private fun http(status: Int, body: String? = null) = JellyfinError("HTTP $status", status, body)
    private fun offline() = JellyfinError("Netzwerkfehler", code = JellyfinError.Code.OFFLINE)
    private fun timeout() = JellyfinError("Zeitueberschreitung", code = JellyfinError.Code.TIMEOUT)

    private class Server {
        val codes = mutableListOf<String>()
        var enabled: () -> Boolean = { true }
        var answer: () -> Unit = {}
        var held: CompletableDeferred<Unit>? = null
        fun hold() { held = CompletableDeferred() }
        fun release() { held?.complete(Unit); held = null }
        var refused: (JellyfinError) -> JellyfinError? = { null }
        fun authorizer() = QuickConnect.Authorizer({ enabled() }, { code -> codes += code; held?.await(); answer() }, { refused(it) })
    }

    private suspend fun reach(phase: QuickConnect.Phase, a: QuickConnect.Authorizer): Boolean {
        repeat(200) { if (a.phase == phase) return true; yield() }
        return a.phase == phase
    }

    @Test fun codeBereinigen() {
        assertEquals("428193", QuickConnect.clean("428 193"))
        assertEquals("428193", QuickConnect.clean("42-81-93"))
        assertEquals("428193", QuickConnect.clean("4281937"))
        assertEquals("12", QuickConnect.clean("ab12"))
        assertEquals("", QuickConnect.clean("４２８"))
        assertTrue(QuickConnect.isComplete("428193"))
        assertFalse(QuickConnect.isComplete("42819"))
        assertFalse(QuickConnect.isComplete("42819a"))
    }

    @Test fun antwortenZuordnen() {
        fun kind(e: Throwable, enabled: Boolean = true) = QuickConnect.classify(e, enabled)
        assertEquals(QuickConnect.Kind.UNKNOWN_CODE, kind(http(404, "Unable to find request")).kind)
        assertEquals(QuickConnect.Kind.ALREADY_AUTHORIZED, kind(http(500, "Request is already authorized")).kind)
        assertEquals(QuickConnect.Reason(QuickConnect.Kind.REJECTED, 500), kind(http(500, "Error processing request.")))
        assertEquals(QuickConnect.Kind.DISABLED, kind(http(401, "Quick connect is disabled")).kind)
        assertEquals(QuickConnect.Kind.DISABLED, kind(http(401), false).kind)
        assertEquals(QuickConnect.Kind.SIGNED_OUT, kind(http(401)).kind)
        assertEquals(QuickConnect.Kind.UNREACHABLE, kind(offline()).kind)
        assertEquals(QuickConnect.Kind.TIMED_OUT, kind(timeout()).kind)
        assertEquals(QuickConnect.Kind.UNREACHABLE, kind(http(503)).kind)
        // Apple 121.1: Zwischenrechner ohne Server dahinter (Cloudflare 520 bis 530) und eine Anmeldeseite des Netzes
        assertEquals(QuickConnect.Kind.UNREACHABLE, kind(http(522)).kind)
        assertEquals(QuickConnect.Kind.UNREACHABLE, kind(JellyfinError("Webseite", code = JellyfinError.Code.NOT_JELLYFIN)).kind)
        assertEquals(QuickConnect.Kind.UNREACHABLE, kind(JellyfinError("Fremd", code = JellyfinError.Code.OTHER_SERVER)).kind)
        assertEquals(QuickConnect.Reason(QuickConnect.Kind.FAILED, 531), kind(http(531)))
        assertFalse(QuickConnect.concernsCode(kind(http(400))))
        assertFalse(QuickConnect.concernsCode(kind(http(403))))
        for (k in listOf(QuickConnect.Kind.UNKNOWN_CODE, QuickConnect.Kind.ALREADY_AUTHORIZED, QuickConnect.Kind.REJECTED)) assertTrue(QuickConnect.concernsCode(QuickConnect.Reason(k)))
        for (k in listOf(QuickConnect.Kind.UNREACHABLE, QuickConnect.Kind.SIGNED_OUT, QuickConnect.Kind.DISABLED)) assertFalse(QuickConnect.concernsCode(QuickConnect.Reason(k)))
        assertEquals(QuickConnect.Hint.ALREADY, QuickConnect.hintOf(http(500, "Request is already authorized")))
        assertEquals(QuickConnect.Hint.DISABLED, QuickConnect.hintOf(http(401, "Quick connect is disabled")))
    }

    /** Die Nummer der Antwort steht dabei, wo sie hilft; ohne Antwort steht keine leere Klammer da, sondern der Grund. */
    @Test fun meldungen() {
        fun text(e: Throwable) = QuickConnect.classify(e).message
        assertTrue(text(http(500)).startsWith("Der Server hat den Code nicht angenommen (HTTP 500). "))
        assertEquals("Der Server hat die Anfrage nicht angenommen (HTTP 531).", text(http(531)))
        assertEquals("Der Server hat die Anfrage nicht angenommen.", text(IllegalStateException()))
        assertEquals("Zertifikat abgelaufen", text(IllegalStateException("Zertifikat abgelaufen")))
    }

    @Test fun bestaetigen() = runBlocking {
        val s = Server()
        val m = s.authorizer()
        m.prepare()
        assertEquals(QuickConnect.Phase.READY, m.phase)
        m.enter("428 193")
        assertEquals("428193", m.code)
        assertTrue(m.canSubmit)
        m.submit()
        assertEquals(QuickConnect.Phase.DONE, m.phase)
        assertEquals("", m.code)
        assertEquals(listOf("428193"), s.codes)
    }

    @Test fun unvollstaendigNichtGeschickt() = runBlocking {
        val s = Server()
        val m = s.authorizer()
        m.prepare()
        m.enter("4281")
        assertFalse(m.canSubmit)
        m.submit()
        assertEquals(QuickConnect.Phase.READY, m.phase)
        assertTrue(s.codes.isEmpty())
    }

    @Test fun unbekannterCode() = runBlocking {
        val s = Server().apply { answer = { throw http(404, "Unable to find request") } }
        val m = s.authorizer()
        m.prepare()
        m.enter("111111")
        m.submit()
        assertEquals(QuickConnect.Phase.READY, m.phase)
        assertEquals(QuickConnect.Kind.UNKNOWN_CODE, m.error?.kind)
        assertEquals("111111", m.code)
        m.enter("11111")
        assertNull(m.error)
    }

    @Test fun schonBestaetigt() = runBlocking {
        val s = Server().apply { answer = { throw http(500, "Request is already authorized") } }
        val m = s.authorizer()
        m.prepare(); m.enter("428193"); m.submit()
        assertEquals(QuickConnect.Kind.ALREADY_AUTHORIZED, m.error?.kind)
        assertEquals(QuickConnect.Phase.READY, m.phase)
    }

    /** Antwortete der Server beim Oeffnen nicht, fragt die Seite nach seiner Rueckkehr noch einmal: still, der eingegebene Code bleibt. */
    @Test fun fragtNachDerRueckkehrNochEinmal() = runBlocking {
        val s = Server().apply { enabled = { throw offline() } }
        val m = s.authorizer()
        m.prepare()
        m.enter("4281")
        assertEquals(QuickConnect.Phase.READY to "4281", m.phase to m.code)
        s.enabled = { true }
        m.catchUp()
        assertEquals(QuickConnect.Phase.READY to "4281", m.phase to m.code)
        s.enabled = { false }
        m.catchUp()
        assertEquals("die Frage ist beantwortet", QuickConnect.Phase.READY, m.phase)

        s.enabled = { throw offline() }
        m.prepare()
        s.enabled = { false }
        m.catchUp()
        assertEquals(QuickConnect.Phase.DISABLED, m.phase)
    }

    @Test fun ausgeschaltet() = runBlocking {
        val s = Server().apply { enabled = { false } }
        val m = s.authorizer()
        m.prepare()
        assertEquals(QuickConnect.Phase.DISABLED, m.phase)
        m.enter("428193")
        assertEquals("", m.code)
        m.submit()
        assertTrue(s.codes.isEmpty())
    }

    @Test fun abgelaufenOderAusgeschaltet() = runBlocking {
        val expired = Server().apply { answer = { throw http(401) } }
        val first = expired.authorizer()
        first.prepare(); first.enter("428193"); first.submit()
        assertEquals(QuickConnect.Kind.SIGNED_OUT, first.error?.kind)
        assertEquals(QuickConnect.Phase.READY, first.phase)
        val off = Server().apply { answer = { throw http(401, "Quick connect is disabled") } }
        val second = off.authorizer()
        second.prepare(); second.enter("428193"); second.submit()
        assertEquals(QuickConnect.Phase.DISABLED, second.phase)
        assertEquals("", second.code)
    }

    /** 401, und die Anmeldung des Profils gilt doch (`AppModel.refused`): die Maske nennt sie nicht abgelaufen. */
    @Test fun abgelehntObwohlDieAnmeldungGilt() = runBlocking {
        suspend fun after(answer: (JellyfinError) -> JellyfinError?): QuickConnect.Kind? {
            val m = Server().apply { this.answer = { throw http(401) }; refused = answer }.authorizer()
            m.prepare(); m.enter("428193"); m.submit()
            assertEquals(QuickConnect.Phase.READY, m.phase)
            return m.error?.kind
        }
        assertEquals(QuickConnect.Kind.FORBIDDEN, after { it })
        assertEquals(QuickConnect.Kind.UNREACHABLE, after { offline() })
    }

    @Test fun nachfrageBei401() = runBlocking {
        val s = Server()
        val m = s.authorizer()
        m.prepare(); m.enter("428193")
        s.enabled = { false }
        s.answer = { throw http(401) }
        m.submit()
        assertEquals(QuickConnect.Phase.DISABLED, m.phase)
        assertNull(m.error)
    }

    @Test fun abbrechenUndSchliessen() = runBlocking {
        val s = Server()
        val m = s.authorizer()
        m.prepare(); m.enter("428193"); m.submit()
        assertEquals(QuickConnect.Phase.DONE, m.phase)
        m.cancel()
        assertEquals(QuickConnect.Phase.DONE, m.phase)
        m.close()
        assertEquals(QuickConnect.Phase.CHECKING, m.phase)
        val slow = Server().apply { hold() }
        val second = slow.authorizer()
        second.prepare(); second.enter("428193")
        val running = async { second.submit() }
        assertTrue(reach(QuickConnect.Phase.WORKING, second))
        second.cancel()
        slow.release()
        running.await()
        assertEquals(QuickConnect.Phase.WORKING, second.phase)
    }

    @Test fun nichtErreichbar() = runBlocking {
        val s = Server().apply { enabled = { throw offline() }; answer = { throw offline() } }
        val m = s.authorizer()
        m.prepare()
        assertEquals(QuickConnect.Phase.READY, m.phase)
        m.enter("428193"); m.submit()
        assertEquals(QuickConnect.Kind.UNREACHABLE, m.error?.kind)
        assertEquals("428193", m.code)
        assertTrue(m.canSubmit)
    }

    @Test fun keinZweitesTippen() = runBlocking {
        val s = Server().apply { hold() }
        val m = s.authorizer()
        m.prepare(); m.enter("428193")
        val running = async { m.submit() }
        assertTrue(reach(QuickConnect.Phase.WORKING, m))
        assertFalse(m.canSubmit)
        m.submit(); m.submit()
        m.enter("000000")
        assertEquals("428193", m.code)
        s.release()
        running.await()
        assertEquals(QuickConnect.Phase.DONE, m.phase)
        assertEquals(listOf("428193"), s.codes)
    }

    @Test fun schliessenWaehrendDerBestaetigung() = runBlocking {
        val s = Server().apply { hold() }
        val m = s.authorizer()
        m.prepare(); m.enter("428193")
        val running = async { m.submit() }
        assertTrue(reach(QuickConnect.Phase.WORKING, m))
        m.close()
        assertEquals("", m.code)
        s.release()
        running.await()
        assertEquals(QuickConnect.Phase.CHECKING, m.phase)
        assertNull(m.error)
        assertEquals("", m.code)
    }
}
