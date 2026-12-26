package dev.jellycloud.player.core

import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Das Ende einer Wiedergabe, das der Server mit 401 ablehnt: es wartet ohne einen weiteren Versuch, bis dasselbe Konto wieder eine Verbindung hat, und geht
 * dann genau einmal hinaus. Den Weg mit Player und Anmeldung prueft MoviePartsFlowTest, dort auch die Aussetzer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StopReportsTest {
    private val server = MockWebServer()
    /** Die Token, mit denen das Ende ankam, in dieser Reihenfolge. */
    private val asked = CopyOnWriteArrayList<String>()
    /** Was der Server auf ein Token antwortet; sonst 401. */
    private val answers = HashMap<String, ArrayDeque<Int>>()
    private val clients = MutableStateFlow<JellyfinClient?>(null)
    private var arrived = 0

    @Before fun serve() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val token = Regex("Token=\"([^\"]*)\"").find(request.getHeader("Authorization").orEmpty())!!.groupValues[1]
                if (request.path == "/Sessions/Playing/Stopped") asked += "$token ${request.body.readUtf8()}"
                val status = synchronized(answers) { answers[token]?.let { if (it.size > 1) it.removeFirst() else it.first() } } ?: 401
                return MockResponse().setResponseCode(status)
            }
        }
        server.start()
    }

    @After fun stop() {
        for (user in listOf("anna", "ben")) StopReports.started(user, FILM)
        server.shutdown()
    }

    private fun client(user: String, token: String) = JellyfinClient(server.url("/").toString(), token, user, deviceId = "d")
    private fun accepts(token: String, vararg status: Int) = synchronized(answers) { answers[token] = ArrayDeque(status.toList()) }

    /** Der Film endet; der erste Versuch des Players bekam diesen Status. */
    private fun ended(client: JellyfinClient, status: Int = 401, body: String = "{\"PositionTicks\":7}") =
        StopReports.ended(FILM, setOf(FILM, "staffel", "serie"), body, client, clients) { arrived++ }(status)

    private fun pass(seconds: Int) = repeat(seconds * 4) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250)); if (it % 20 == 0) Thread.sleep(2) }

    /**
     * Echte Zeit fuer Anfrage und Antwort, die Uhr der App steht dabei. Zu Ende ist es erst, wenn die App die Antwort auch hat: liefe ihre Uhr vorher weiter,
     * begaenne die naechste Pause zu spaet.
     */
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            assertTrue("$what: $asked", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        } while (!ok() || Http.shared.dispatcher.runningCallsCount() > 0)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun connect(client: JellyfinClient?) { clients.value = client; until("Verbindung") { true } }

    @Test fun esWartetAufDieAnmeldungDesselbenKontos() {
        accepts("neu", 204)
        accepts("ben", 204)
        val old = client("anna", "alt")
        clients.value = old
        ended(old)
        pass(200)
        assertEquals("kein Versuch im Takt", emptyList<String>(), asked)
        connect(null) // die Anmeldeseite
        connect(client("ben", "ben"))
        assertEquals("ein anderes Konto", emptyList<String>(), asked)
        connect(null)
        connect(client("anna", "neu"))
        until("angekommen") { arrived == 1 }
        connect(client("anna", "neu"))
        pass(700)
        assertEquals("genau einmal", listOf("neu {\"PositionTicks\":7}"), asked)
        assertEquals(1, arrived)
    }

    /** Hatte das Konto schon eine andere Verbindung, als die Ablehnung kam, geht es gleich; lehnt der Server auch dort ab, wartet es auf die naechste. */
    @Test fun jedeVerbindungBekommtEsEinmal() {
        accepts("dritte", 204)
        val old = client("anna", "alt")
        clients.value = client("anna", "zweite")
        ended(old)
        until("gleich") { asked.size == 1 }
        pass(200)
        assertEquals("abgelehnt: nicht noch einmal", 1, asked.size)
        assertEquals(0, arrived)
        connect(client("anna", "dritte"))
        until("angekommen") { arrived == 1 }
        assertEquals(listOf("zweite", "dritte"), asked.map { it.substringBefore(' ') })
    }

    /** Der Server startet neu, und danach gilt die Anmeldung nicht mehr; nach der neuen ist er noch einmal kurz weg. */
    @Test fun aussetzerUndAblehnungNacheinander() {
        accepts("alt", 503, 401)
        accepts("neu", 502, 204)
        val old = client("anna", "alt")
        clients.value = old
        ended(old, status = 0)
        assertEquals(0, asked.size)
        pass(3)
        until("nach 3 s") { asked.size == 1 }
        pass(10)
        until("nach 10 s") { asked.size == 2 }
        pass(200)
        assertEquals(2, asked.size)
        connect(client("anna", "neu"))
        until("mit der Anmeldung") { asked.size == 3 }
        pass(4)
        until("angekommen") { arrived == 1 }
        assertEquals(listOf("alt", "alt", "neu", "neu"), asked.map { it.substringBefore(' ') })
    }

    /** Beim Server gewinnt die letzte Meldung: nach zehn Minuten ueberschriebe sie vielleicht eine neuere. Das Geraet kann dazwischen schlafen. */
    @Test fun nachZehnMinutenVerfaelltEs() {
        accepts("neu", 204)
        val old = client("anna", "alt")
        fun signInAfter(wait: () -> Unit) {
            asked.clear()
            clients.value = null
            ended(old)
            wait()
            connect(client("anna", "neu"))
            pass(5)
        }
        signInAfter { pass(590) }
        assertEquals(1, asked.size)
        signInAfter { pass(610) }
        assertEquals("zehn Minuten", 0, asked.size)
        signInAfter { ShadowSystemClock.simulateDeepSleep(Duration.ofHours(5)) }
        assertEquals("im Schlaf", 0, asked.size)
        assertEquals(1, arrived)
    }

    /** Derselbe Titel laeuft wieder, oder jemand setzt ihn, seine Staffel oder seine Serie als gesehen: der neue Stand gilt. Ein anderes Konto aendert nichts. */
    @Test fun derNeueStandGilt() {
        accepts("neu", 204)
        val old = client("anna", "alt")
        fun sentAfter(change: () -> Unit): Int {
            asked.clear()
            clients.value = null
            ended(old)
            change()
            connect(client("anna", "neu"))
            pass(5)
            return asked.size
        }
        assertEquals(0, sentAfter { StopReports.started("anna", FILM) })
        for (id in listOf(FILM, "staffel", "serie")) assertEquals(id, 0, sentAfter { StopReports.marked("anna", id) })
        assertEquals("anderes Konto", 1, sentAfter { StopReports.started("ben", FILM); StopReports.marked("ben", "serie") })
        assertEquals("anderer Titel", 1, sentAfter { StopReports.started("anna", "2"); StopReports.marked("anna", "2") })
        // Noch einmal gesehen: nur das juengste Ende zaehlt
        asked.clear()
        clients.value = null
        ended(old, body = "{\"PositionTicks\":1}")
        ended(old, body = "{\"PositionTicks\":2}")
        connect(client("anna", "neu"))
        pass(5)
        assertEquals(listOf("neu {\"PositionTicks\":2}"), asked)
    }

    /** Jede andere Ablehnung ist endgueltig. */
    @Test fun andereAblehnungenSindEndgueltig() {
        accepts("neu", 204)
        for (status in listOf(204, 400, 403, 404)) {
            clients.value = null
            ended(client("anna", "alt"), status)
            connect(client("anna", "neu"))
            pass(200)
            assertEquals("$status", 0, asked.size)
        }
    }

    private companion object {
        const val FILM = "1"
    }
}
