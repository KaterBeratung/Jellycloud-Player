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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** "Gesehen" an einer Kollektion: Jellyfin gibt es an alle Titel darin weiter, die Seite zeigt es sofort und bei einem Fehler nicht mehr. Und umgekehrt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class CollectionPlayedTest {
    private val box = "c".repeat(32)
    private val movies = listOf("a".repeat(32), "b".repeat(32))
    @Volatile private var played = setOf(movies[0])
    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var fails = false
    private lateinit var server: MockWebServer

    private fun movie(id: String, position: Long) =
        """{"Id":"$id","Type":"Movie","Name":"$id","UserData":{"Played":${id in played},"PlaybackPositionTicks":${if (id in played) 0 else position}}}"""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (request.method != "GET") {
                    hold?.await()
                    if (fails) return MockResponse().setResponseCode(503)
                    played = if (request.method == "POST") movies.toSet() else emptySet()
                    return MockResponse().setBody("{}")
                }
                val one = url.queryParameter("ids")
                val items = when {
                    url.queryParameter("parentId") == box -> movies.joinToString(",") { movie(it, 600_000_000) }
                    one != null && one in movies -> movie(one, 600_000_000)
                    else -> """{"Id":"$box","Type":"BoxSet","Name":"Reihe","UserData":{"Played":${played.size == movies.size}}}"""
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[$items]}""")
            }
        }
        server.start()
    }

    @After fun stop() { hold?.countDown(); server.shutdown() }

    @Test fun titelFolgenDerKollektion() = runBlocking {
        val c = JellyfinClient(server.url("/").toString(), "demo", "u1", "device1")
        val store = DetailStore(box)
        store.load(c)
        fun state() = store.collection.map { it.userData?.played to it.resumeSeconds }
        val before = listOf(true to null, false to 60.0)
        val all = listOf(true to null, true to null)
        assertEquals(before, state())

        val gate = CountDownLatch(1)
        hold = gate
        val saving = launch { store.toggle(c, DetailStore.Toggle.PLAYED) }
        withTimeout(10_000) { while (store.item?.userData?.played != true) delay(10) }
        assertEquals("schon waehrend des Speicherns", all, state())
        // Ein stilles Nachladen dazwischen nennt noch den alten Stand: er zaehlt nicht
        store.load(c)
        assertEquals("trotz Nachladen", all, state())
        assertEquals(true, store.item?.userData?.played)
        gate.countDown()
        saving.join()
        store.refresh(c, box)
        assertEquals(all, state())

        fails = true
        assertTrue(runCatching { store.toggle(c, DetailStore.Toggle.PLAYED) }.isFailure)
        assertEquals("nicht angenommen: wie vorher", all, state())
        assertEquals(true, store.item?.userData?.played)
        fails = false
        store.toggle(c, DetailStore.Toggle.PLAYED)
        assertEquals(listOf(false to null, false to null), state())
        // Auch ein Neulesen nennt dann die Titel neu
        store.refresh(c, box)
        assertEquals(listOf<Boolean?>(false, false), store.collection.map { it.userData?.played })
    }

    /** Mit ihrem letzten ungesehenen Titel ist auch die Kollektion gesehen, mit einem ungesehenen nicht mehr: ihr Knopf folgt den Karten. */
    @Test fun kollektionFolgtIhrenTiteln() = runBlocking {
        val c = JellyfinClient(server.url("/").toString(), "demo", "u1", "device1")
        val store = DetailStore(box)
        store.load(c)
        for (seen in listOf(movies.toSet(), setOf(movies[0]))) {
            played = seen
            store.refresh(c, movies[1])
            assertEquals(movies.map { it in seen }, store.collection.map { it.userData?.played })
            assertEquals(seen.size == movies.size, store.played)
        }
    }
}