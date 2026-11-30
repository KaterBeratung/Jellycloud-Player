package dev.jellycloud.player

import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlaybackPlanTest {
    private lateinit var server: MockWebServer
    private lateinit var planner: PlaybackPlanner
    private fun respond(json: String) = server.enqueue(MockResponse().setBody(json))
    private val item = PlaybackTitle("film1", "Polarlicht", "Movie", 90000L)
    @Before fun start() {
        server = MockWebServer()
        server.start()
        planner = PlaybackPlanner(Session(server.url("/jellyfin").toString(), "u", "demo", "Demo", "device1"))
    }
    @After fun stop() = server.shutdown()

    @Test fun directPlayResumesLocalTimelineAndPreservesReportIdentity() {
        respond("""{"PlaySessionId":"report-1","MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
        val plan = planner.plan(RuntimeEnvironment.getApplication(), item, 21000L, null, null, false, false, null)
        assertEquals("DirectPlay", plan.getString("method"))
        assertEquals(21000L, plan.getLong("startMs"))
        assertEquals("report-1", plan.getString("playSessionId"))
        assertTrue(plan.getString("url")!!.contains("/jellyfin/Videos/film1/stream?"))
        assertTrue(JSONObject(server.takeRequest().body.readUtf8()).getBoolean("EnableDirectPlay"))
    }

    @Test fun transcodingFallbackKeepsTheRequestedPositionAndTrack() {
        respond("""{"PlaySessionId":"report-2","MediaSources":[{"Id":"source1","SupportsDirectPlay":false,"TranscodingUrl":"/Videos/film1/master.m3u8?api_key=demo","MediaStreams":[]}]}""")
        val plan = planner.plan(RuntimeEnvironment.getApplication(), item, 37000L, 2, -1, true, true, "source1")
        assertEquals("Transcode", plan.getString("method"))
        assertTrue(plan.getBoolean("hls"))
        assertEquals(37000L, plan.getLong("startMs"))
        assertFalse(plan.getString("url")!!.contains("api_key"))
        val request = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(request.getBoolean("EnableDirectPlay"))
        assertEquals(2, request.getInt("AudioStreamIndex"))
        assertEquals(-1, request.getInt("SubtitleStreamIndex"))
    }
}
