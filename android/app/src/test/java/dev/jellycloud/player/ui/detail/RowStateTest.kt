package dev.jellycloud.player.ui.detail

import dev.jellycloud.player.core.JellyfinClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Karten in "Aehnliche Titel" und in der Reihe einer Kollektion: ihr Stand folgt der letzten Aenderung, nicht der letzten Antwort. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class RowStateTest {
    private val film = "a".repeat(32)
    private val other = "b".repeat(32)
    private val box = "c".repeat(32)
    @Volatile private var played = false
    @Volatile private var hold: CountDownLatch? = null
    private val held = AtomicInteger()
    private lateinit var server: MockWebServer

    private fun movie(id: String) = """{"Id":"$id","Type":"Movie","Name":"$id","UserData":{"Played":${id == other && played}}}"""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val similar = url.encodedPath.endsWith("/Similar")
                val titles = url.queryParameter("parentId") == box
                val items = when {
                    titles -> movie(film) + "," + movie(other)
                    similar -> movie(other)
                    url.encodedPath.endsWith("/Collections") -> """{"Id":"$box","Type":"BoxSet","Name":"Reihe"}"""
                    else -> movie(url.queryParameter("ids")!!)
                }
                if (similar || titles) hold?.let { held.incrementAndGet(); it.await() }
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[$items]}""")
            }
        }
        server.start()
    }

    @After fun stop() { hold?.countDown(); server.shutdown() }

    /** Die Seite laedt still nach, der Server hat schon gelesen, die Antwort ist noch unterwegs: "Gesehen" an der Karte bleibt trotzdem stehen. */
    @Test fun eineAeltereAntwortNimmtDenHakenNichtZurueck() = runBlocking {
        val c = JellyfinClient(server.url("/").toString(), "demo", "u1", "device1")
        val store = DetailStore(film)
        store.load(c)
        store.loadCollections(c)
        fun state() = listOf(store.similar, store.collections.single().items).map { it.single().userData?.played }
        assertEquals(listOf<Boolean?>(false, false), state())
        val gate = CountDownLatch(1)
        hold = gate
        val again = listOf(launch { store.load(c) }, launch { store.loadCollections(c) })
        withTimeout(10_000) { while (held.get() < 2) delay(10) }
        hold = null
        played = true
        store.refresh(c, other)
        assertEquals("gleich nach dem Markieren", listOf<Boolean?>(true, true), state())
        gate.countDown()
        again.forEach { it.join() }
        assertEquals("nach der aelteren Antwort", listOf<Boolean?>(true, true), state())
    }
}
