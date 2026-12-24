package dev.jellycloud.player.playback

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.math.abs

/**
 * Kopiertes Bild, dessen Schluesselbilder der Server nicht kennt: die Liste nennt Stuecke von 10 s, der Umwandler schneidet erst beim naechsten Schluesselbild.
 * Mit dem echten Media3-Player gegen einen kleinen Film von 60 s, geschnitten wie von Jellyfin (resources/filmzeit, ffmpeg -c copy -f hls -hls_time 10
 * -max_delay 5000000): Schluesselbilder bei KEYS, die Stuecke beginnen bei 0, 14, 25, 36, 43 und 52 s. Statt der Decoder liest Reader die Proben.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class FilmTimeHlsTest {
    private companion object {
        val KEYS = listOf(0, 7, 14, 17, 25, 28, 36, 43, 49, 52)
        /** Der Ton beginnt mit einem leeren Block von 64 ms, den ffmpeg allen Zeiten voranstellt. */
        const val SLACK = 0.1
    }

    /** Nimmt die Proben entgegen wie ein Decoder: Zeit im Film (s) und ob es ein Schluesselbild ist, seit dem letzten Sprung. */
    private class Reader(type: Int) : BaseRenderer(type) {
        private val holder = FormatHolder()
        private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
        private var pending = C.TIME_UNSET
        private var ended = false
        val read = CopyOnWriteArrayList<Pair<Double, Boolean>>()

        override fun getName() = "Reader$trackType"
        override fun supportsFormat(f: Format) =
            RendererCapabilities.create(if (MimeTypes.getTrackType(f.sampleMimeType) == trackType) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)

        override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
            pending = C.TIME_UNSET
            ended = false
            read.clear()
        }

        override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
            while (!ended) {
                if (pending == C.TIME_UNSET) {
                    buffer.clear()
                    when (readSource(holder, buffer, 0)) {
                        C.RESULT_FORMAT_READ -> continue
                        C.RESULT_BUFFER_READ -> Unit
                        else -> return
                    }
                    ended = buffer.isEndOfStream
                    if (ended) return
                    pending = buffer.timeUs
                    read += (pending - streamOffsetUs) / 1e6 to buffer.isKeyFrame
                }
                if (pending > positionUs + 300_000) return
                pending = C.TIME_UNSET
            }
        }

        override fun isReady() = ended || pending != C.TIME_UNSET || trackType == C.TRACK_TYPE_TEXT
        override fun isEnded() = ended
    }

    private val server = MockWebServer()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** Stuecke, deren Antwort wartet. */
    private val held = HashMap<Int, CountDownLatch>()
    /** Reisst die Leitung einmal ab, nachdem so viele Bytes dieses Stuecks da sind. */
    @Volatile private var breaksIn: Pair<Int, Int>? = null
    private val video = Reader(C.TRACK_TYPE_VIDEO)
    private lateinit var player: ExoPlayer
    private lateinit var film: FilmTimeHls

    private inner class Line(private val http: DataSource) : DataSource by http {
        private var from = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val (piece, at) = breaksIn ?: return http.read(buffer, offset, length)
            if (http.uri?.lastPathSegment != "$piece.ts") return http.read(buffer, offset, length)
            if (from >= at) { breaksIn = null; throw IOException("abgerissen") }
            return http.read(buffer, offset, minOf(length, at - from)).also { from += it }
        }
    }

    private fun piece(i: Int): ByteArray = javaClass.getResourceAsStream("/filmzeit/$i.ts")!!.readBytes()

    @Before fun serve() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.requestUrl!!.pathSegments.last()
                if (name == "main.m3u8") {
                    val list = (0..5).joinToString("") { "#EXTINF:10.0,\n$it.ts\n" }
                    return MockResponse().setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-PLAYLIST-TYPE:VOD\n$list#EXT-X-ENDLIST\n")
                }
                val from = request.getHeader("Range")?.let { Regex("bytes=(\\d+)-").find(it)!!.groupValues[1].toInt() } ?: 0
                asked += name.removeSuffix(".ts") + if (from > 0) " ab $from" else ""
                val i = name.removeSuffix(".ts").toIntOrNull() ?: return MockResponse().setResponseCode(404)
                synchronized(held) { held[i] }?.await()
                val all = piece(i)
                val answer = MockResponse().setBody(Buffer().write(all, from, all.size - from))
                if (from > 0) answer.setResponseCode(206).setHeader("Content-Range", "bytes $from-${all.size - 1}/${all.size}")

                return answer
            }
        }
        server.start()
    }

    @After fun stop() {
        synchronized(held) { held.values.forEach { it.countDown() } }
        if (::player.isInitialized) player.release()
        server.shutdown()
    }

    /** Wie PlayerActivity: Quelle bauen, Stelle nennen, vorbereiten. Kleiner Speicher, damit der Player nicht gleich den ganzen Film laedt. */
    private fun open(startSec: Int, subtitles: List<MediaItem.SubtitleConfiguration> = emptyList()) {
        val readers = arrayOf(video, Reader(C.TRACK_TYPE_AUDIO), Reader(C.TRACK_TYPE_TEXT))
        player = ExoPlayer.Builder(RuntimeEnvironment.getApplication(), RenderersFactory { _, _, _, _, _ -> readers })
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 1_000, 500, 500).setPrioritizeTimeOverSizeThresholds(true).build())
            .build()
        val http = DefaultHttpDataSource.Factory()
        film = FilmTimeHls { Line(http.createDataSource()) }
        film.seek(startSec * 1000L, startSec * 1000L)
        val item = MediaItem.Builder().setUri(server.url("/main.m3u8").toString()).setMimeType(MimeTypes.APPLICATION_M3U8).setSubtitleConfigurations(subtitles).build()
        player.setMediaSource(film.source(item), startSec * 1000L)
        player.prepare()
        until("bereit bei $startSec s") { player.playbackState == Player.STATE_READY }
    }

    private fun jump(toSec: Int) {
        synchronized(asked) { asked.clear() }
        film.seek(toSec * 1000L, player.currentPosition)
        player.seekTo(toSec * 1000L)
        until("bereit bei $toSec s") { player.playbackState == Player.STATE_READY && video.read.isNotEmpty() }
    }

    /** Laesst die Uhr von Robolectric mit der echten laufen, bis es so weit ist. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            assertTrue("$what: nicht in 20 s, Stuecke $asked, Fehler ${if (::player.isInitialized) player.playerError else null}", System.nanoTime() < end)
            ShadowSystemClock.advanceBy(Duration.ofMillis(5))
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** Angezeigt wird die Stelle, die Proben reichen von einem Schluesselbild davor bis zu ihr, und jedes Schluesselbild steht dort, wo es im Film steht. */
    private fun at(sec: Int) {
        assertEquals("angezeigt", sec * 1000L, player.currentPosition)
        val read = video.read.toList()
        assertTrue("$sec s: ${read.first().first} bis ${read.last().first}", read.first().first <= sec + SLACK && read.last().first >= sec - SLACK)
        inFilmTime(read)
    }

    private fun inFilmTime(read: List<Pair<Double, Boolean>>) {
        for ((time, key) in read) if (key) assertTrue("Schluesselbild bei $time s", KEYS.any { abs(it - time) < SLACK })
        assertTrue("ohne Rueckschritt: $read", read.zipWithNext().all { (a, b) -> b.first > a.first })
    }

    @Test fun derAnfangEinesStuecksNenntSeineStelle() {
        for ((i, start) in listOf(0, 14, 25, 36, 43, 52).withIndex()) {
            val d = piece(i)
            val head = FilmTimeHls.headOf(d, d.size)!!
            assertEquals("Stueck $i", start.toDouble(), head.filmUs / 1e6, SLACK)
            assertEquals("Vorlauf", 10.0, head.leadUs / 1e6, SLACK)
        }
        assertNull("noch kein Bild da", FilmTimeHls.headOf(piece(0), 2 * 188))
        assertNull("kein Transportstrom", FilmTimeHls.headOf(ByteArray(4096), 4096))
    }

    @Test fun beginntDasStueckZuSpaetKommtDasVorigeDavor() {
        open(0)
        assertEquals(listOf("0"), asked.toList())
        jump(30) // laut Liste in Stueck 3, das beginnt aber erst bei 36 s
        at(30)
        assertEquals(listOf("3", "2", "3"), asked.toList())
        jump(12) // zurueck: Stueck 1 beginnt bei 14 s
        at(12)
        assertEquals(listOf("1", "0", "1"), asked.toList())
    }

    @Test fun fortsetzenUndSpruengeInEinPassendesStueck() {
        open(47) // Stueck 4 beginnt bei 43 s
        at(47)
        assertEquals("4", asked.first())
        jump(5)
        at(5)
        assertEquals("0", asked.first())
    }

    @Test fun amEndeDesFilms() {
        open(51) // laut Liste im letzten Stueck, das beginnt bei 52 s
        at(51)
        assertEquals(listOf("5", "4", "5"), asked.toList())
        player.setPlaybackSpeed(4f)
        player.play()
        until("Ende") { player.playbackState == Player.STATE_ENDED }
        assertEquals(59.8, video.read.last().first, 0.2 + SLACK) // das letzte Bild gibt Media3 nicht heraus
        inFilmTime(video.read)
    }

    /** Ein Sprung in den schon geladenen Schluss des Stuecks: das naechste schliesst an, auch wenn die Liste ihm die Stelle zurechnet. */
    @Test fun nachEinemSprungImSpeicherLaedtErEinfachWeiter() {
        open(0)
        jump(12) // Stueck 0 reicht bis 14 s
        at(12)
        player.play()
        until("in Stueck 1") { player.currentPosition > 15_000 }
        assertEquals(listOf("1"), asked.toList())
        inFilmTime(video.read)
    }

    /** Kurz vor der Grenze ein Stueck zurueck: was hinter dem Player liegt, ist nicht mehr im Speicher. */
    @Test fun kurzZurueckAnDerGrenzeLaedtDasVorigeNeu() {
        synchronized(held) { held[1] = CountDownLatch(1) }
        open(0)
        player.setPlaybackSpeed(8f)
        player.play()
        until("kurz vor der Grenze") { player.currentPosition > 13_000 }
        player.pause()
        synchronized(held) { held.remove(1)!!.countDown() }
        jump(11)
        at(11)
        assertEquals(listOf("1", "0", "1"), asked.toList())
    }

    @Test fun nachEinemAbbruchGehtEsAnDerselbenStelleWeiter() {
        open(0)
        breaksIn = 2 to 20_000
        jump(30)
        at(30)
        val parts = asked.toList()
        assertEquals("$parts", listOf("3", "2"), parts.take(2))
        assertEquals("$parts", listOf("2 ab 20000", "3"), parts.subList(2, 4))
        player.setPlaybackSpeed(4f)
        player.play()
        until("hinter der Naht") { player.currentPosition > 37_000 }
        inFilmTime(video.read)
        // Von Schluesselbild zu Schluesselbild fehlt kein Bild: 5 in der Sekunde
        assertTrue(video.read.zipWithNext().all { (a, b) -> b.first - a.first < 0.21 })
    }

    @Test fun untertitelStehenZurWahlUndLadenErstDann() {
        fun file(name: String, language: String) = MediaItem.SubtitleConfiguration.Builder(Uri.parse(server.url("/$name").toString()))
            .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(language).setLabel(name).setId(name).build()
        open(0, listOf(file("deutsch.srt", "de"), file("fehlt.srt", "en")))
        val texts = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.getTrackFormat(0).label != null } // ohne die angenommene Spur fuer CEA-608
        assertEquals(listOf("de deutsch.srt", "en fehlt.srt"), texts.map { it.getTrackFormat(0).run { "$language $label" } })
        assertEquals("nichts auf Vorrat", listOf("0"), asked.toList())
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(texts[1].mediaTrackGroup, 0)).build()
        until("geladen") { "fehlt.srt" in asked }
        player.play()
        until("der Film laeuft trotz fehlender Datei weiter") { player.currentPosition > 2_000 }
        assertTrue("$asked", "deutsch.srt" !in asked)
    }
}