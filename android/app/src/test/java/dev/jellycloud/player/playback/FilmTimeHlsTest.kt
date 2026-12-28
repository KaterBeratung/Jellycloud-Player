package dev.jellycloud.player.playback

import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.SubtitleFiles
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.test.platform.app.InstrumentationRegistry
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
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
 * -max_delay 5000000): Schluesselbilder bei KEYS, die Stuecke beginnen bei 0, 14, 25, 36, 43 und 52 s. Statt der Decoder liest Reader die Proben. Dazu die
 * Untertitel als eigene Dateien (SubtitleFiles), hier und im Player selbst: haengt oder scheitert eine, merkt der Film nichts davon. Und im Player: Pause
 * und "Weiter" gelten auch, solange der naechste Titel geplant wird oder laedt, und halten im Countdown die naechste Folge auf; danach steht die Seite, bis
 * deren erstes Bild da ist.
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
        /** So meldet er sein erstes Bild, sobald er eines und dazu eine Flaeche hat. */
        var picture: (Any) -> Unit = {}
        /** Zeigt nie eines, obwohl er liest (kaputte Datei). */
        @Volatile var dark = false
        /** Kann mit der Spur nichts anfangen. */
        @Volatile var unable = false
        private var surface: Any? = null
        private var first = true

        override fun getName() = "Reader$trackType"
        override fun supportsFormat(f: Format) =
            RendererCapabilities.create(if (!unable && MimeTypes.getTrackType(f.sampleMimeType) == trackType) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)

        override fun handleMessage(messageType: Int, message: Any?) {
            if (messageType != Renderer.MSG_SET_VIDEO_OUTPUT) return super.handleMessage(messageType, message)
            surface = message
            first = true
        }

        override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
            pending = C.TIME_UNSET
            ended = false
            first = true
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
                surface?.takeIf { first && !dark }?.let { first = false; picture(it) }
                if (pending > positionUs + 300_000) return
                pending = C.TIME_UNSET
            }
        }

        override fun isReady() = ended || pending != C.TIME_UNSET
        override fun isEnded() = ended
    }

    private val server = MockWebServer()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** Stuecke, deren Antwort wartet. */
    private val held = HashMap<Int, CountDownLatch>()
    /** Reisst die Leitung einmal ab, nachdem so viele Bytes dieses Stuecks da sind. */
    @Volatile private var breaksIn: Pair<Int, Int>? = null
    /** Untertiteldateien: die Antwort auf die wievielte Frage; andere gibt es nicht (404). */
    private val texts = HashMap<String, (Int) -> MockResponse>()
    /** Was der Player dem Server meldet: der Pfad und der Inhalt. */
    private val reports = CopyOnWriteArrayList<String>()
    private val video = Reader(C.TRACK_TYPE_VIDEO)
    /** Was als Untertitel im Bild stand, in dieser Reihenfolge. */
    private val shown = ArrayList<String>()
    private lateinit var player: ExoPlayer
    private lateinit var film: FilmTimeHls
    private lateinit var files: SubtitleFiles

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
    /** Der ganze Film als eine Datei (Direct Play). */
    private val whole by lazy { (0..5).map(::piece).reduce(ByteArray::plus) }

    /** Untertitel mit einer Zeile je Sekunde: "Zeile 47" steht von 47 bis 48 s. */
    private fun lines() = MockResponse().setBody((0..59).joinToString("") { "${it + 1}\n00:00:%02d,000 --> 00:00:%02d,900\nZeile $it\n\n".format(it, it) })

    /** Haelt die Antwort auf die Datei fest; freigeben mit countDown. */
    private fun hold(name: String) = CountDownLatch(1).also { gate ->
        gates += gate
        texts[name] = { gate.await(); lines() }
    }
    private val gates = ArrayList<CountDownLatch>()

    @Before fun serve() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.requestUrl!!.pathSegments.last()
                if (request.method == "POST") {
                    reports += "${request.path} ${request.body.readUtf8()}"
                    return MockResponse().setResponseCode(204)
                }
                if (name == "main.m3u8") {
                    val list = (0..5).joinToString("") { "#EXTINF:10.0,\n$it.ts\n" }
                    return MockResponse().setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-PLAYLIST-TYPE:VOD\n$list#EXT-X-ENDLIST\n")
                }
                val from = request.getHeader("Range")?.let { Regex("bytes=(\\d+)-").find(it)!!.groupValues[1].toInt() } ?: 0
                asked += name.removeSuffix(".ts") + if (from > 0) " ab $from" else ""
                texts[name]?.let { answer -> return answer(asked.count { it == name }) }
                val i = name.removeSuffix(".ts").toIntOrNull()
                if (i == null && name != "film.ts") return MockResponse().setResponseCode(404)
                synchronized(held) { held[i] }?.await()
                val all = if (i == null) whole else piece(i)
                val answer = MockResponse().setBody(Buffer().write(all, from, all.size - from))
                if (from > 0) answer.setResponseCode(206).setHeader("Content-Range", "bytes $from-${all.size - 1}/${all.size}")
                return answer
            }
        }
        server.start()
    }

    @After fun stop() {
        synchronized(held) { held.values.forEach { it.countDown() } }
        gates.forEach { it.countDown() }
        opened.filter { !it.isFinishing }.forEach { it.closeFromHost() }
        PlayerActivity.setHost(null)
        if (::player.isInitialized) player.release()
        server.shutdown()
    }

    /** Kleiner Speicher, damit der Player nicht gleich den ganzen Film laedt. Untertitel zeigt Media3 selbst (`shown`). */
    private fun newPlayer() {
        val text = TextRenderer({ group -> group.cues.forEach { shown += it.text.toString() } }, Looper.getMainLooper())
        val readers = arrayOf(video, Reader(C.TRACK_TYPE_AUDIO), text)
        val factory = RenderersFactory { handler, events, _, _, _ -> readers.also { video.picture = VideoRendererEventListener.EventDispatcher(handler, events)::renderedFirstFrame } }
        player = ExoPlayer.Builder(RuntimeEnvironment.getApplication(), factory)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 1_000, 500, 500).setPrioritizeTimeOverSizeThresholds(true).build())
            .setAudioAttributes(AudioAttributes.DEFAULT, true).setHandleAudioBecomingNoisy(true) // wie im Player
            .build()
    }

    /** Wie PlayerActivity: Quelle bauen, Stelle nennen, vorbereiten. language: diesen Untertitel gleich mit waehlen. */
    private fun open(startSec: Int, subtitles: List<MediaItem.SubtitleConfiguration> = emptyList(), language: String? = null) {
        newPlayer()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredTextLanguage(language).build()
        val http = DefaultHttpDataSource.Factory()
        film = FilmTimeHls { Line(http.createDataSource()) }
        film.seek(startSec * 1000L, startSec * 1000L)
        val item = MediaItem.Builder().setUri(server.url("/main.m3u8").toString()).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        files = SubtitleFiles(http)
        player.setMediaSource(files.with(film.source(item), subtitles), startSec * 1000L)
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

    // ---------- Untertitel als eigene Dateien (SubtitleFiles) ----------

    private fun file(name: String, language: String) = MediaItem.SubtitleConfiguration.Builder(Uri.parse(server.url("/$name").toString()))
        .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(language).setLabel(name).setId(name).build()

    /** Die Untertitel der Dateien, ohne die angenommene Spur fuer CEA-608. */
    private fun textTracks() = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.getTrackFormat(0).label != null }

    private fun choose(index: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(textTracks()[index].mediaTrackGroup, 0)).build()
    }

    @Test fun untertitelStehenZurWahlUndLadenErstDann() {
        open(0, listOf(file("deutsch.srt", "de"), file("fehlt.srt", "en")))
        assertEquals(listOf("de deutsch.srt", "en fehlt.srt"), textTracks().map { it.getTrackFormat(0).run { "$language $label" } })
        assertEquals("nichts auf Vorrat", listOf("0"), asked.toList())
        choose(1)
        until("geladen") { "fehlt.srt" in asked }
        var rounds = 0
        until("eine Weile angehalten") { rounds++ > 200 }
        assertTrue("der Film laedt nicht ohne Ende auf Vorrat: $asked", "2" !in asked)
        player.setPlaybackSpeed(8f)
        player.play()
        until("der Film laeuft trotz fehlender Datei ueber das erste Stueck hinaus") { player.currentPosition > 16_000 }
        assertEquals("$asked", 1, asked.count { it == "fehlt.srt" })
        assertTrue("$asked", "deutsch.srt" !in asked)
    }

    /**
     * Der Server zieht einen Untertitel erst aus dem Video und antwortet so lange nicht. Bis 1.2.128 bekam der Film in dieser Zeit kein weiteres Stueck und
     * stand am Ende des ersten (14 s).
     */
    @Test fun eineHaengendeUntertiteldateiHaeltDenFilmNichtAuf() {
        val gate = hold("deutsch.srt")
        open(0, listOf(file("deutsch.srt", "de")), "de")
        player.setPlaybackSpeed(8f)
        player.play()
        until("ueber das erste Stueck hinaus") { player.currentPosition > 16_000 }
        player.pause()
        assertEquals("noch kein Untertitel", emptyList<String>(), shown)
        gate.countDown()
        player.setPlaybackSpeed(1f)
        player.play()
        until("der Untertitel kommt nach") { shown.isNotEmpty() }
        assertTrue("an seiner Stelle: $shown", shown.first().substringAfter(' ').toInt() >= 16)
        assertTrue(player.currentPosition > 16_000)
        inFilmTime(video.read)
    }

    /** Kommt die Datei erst beim zweiten Versuch, bleibt der Film, wo er ist: bis 1.2.128 sprang er auf 0:00, und die naechste Meldung merkte sich das. */
    @Test fun nachEinemFehlerDerUntertiteldateiBleibtDieStelle() {
        texts["deutsch.srt"] = { n -> if (n == 1) MockResponse().setResponseCode(503) else lines() }
        open(47, listOf(file("deutsch.srt", "de")), "de")
        val seen = ArrayList<Long>()
        until("der Untertitel nach dem zweiten Versuch") { seen += player.currentPosition; shown.isNotEmpty() }
        assertEquals(listOf(47_000L), seen.distinct())
        assertEquals("Zeile 47", shown.first())
        assertEquals(2, asked.count { it == "deutsch.srt" })
    }

    /** Media3 beendet den Film sonst erst, wenn auch die Datei da ist: die naechste Folge kaeme nicht. */
    @Test fun eineHaengendeUntertiteldateiHaeltDasEndeNichtAuf() {
        hold("deutsch.srt")
        open(51, listOf(file("deutsch.srt", "de")), "de")
        player.setPlaybackSpeed(4f)
        player.play()
        until("Ende") { files.releaseEnd(player); player.playbackState == Player.STATE_ENDED }
        jump(52)
        files.releaseEnd(player)
        assertEquals("zurueckgesprungen: er ist wieder gewaehlt", emptySet<Int>(), player.trackSelectionParameters.disabledTrackTypes)
    }

    /** Der Film ist schon ganz geladen: ein jetzt gewaehlter Untertitel kommt trotzdem. */
    @Test fun amEndeGewaehltLaedtDieDateiNoch() {
        texts["deutsch.srt"] = { lines() }
        open(55, listOf(file("deutsch.srt", "de")))
        until("ganz geladen") { !player.isLoading && player.bufferedPosition >= 59_000 }
        choose(0)
        until("der Untertitel") { shown.isNotEmpty() }
        assertEquals("Zeile 55", shown.first())
        assertEquals(55_000L, player.currentPosition)
    }

    // ---------- Dasselbe im Player (PlayerActivity) ----------

    private class Asked : PlayerHost {
        val plans = ArrayList<String>()
        var error: String? = null
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true.also { plans += "$kind $positionMs $audioIndex $subtitleIndex" }
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) { this.error = error }
    }

    private val opened = ArrayList<PlayerActivity>()
    private lateinit var shell: ActivityController<PlayerActivity>
    private val surface = Surface(SurfaceTexture(0))
    private fun field(name: String) = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun listener(a: PlayerActivity) = field("listener").get(a) as Player.Listener

    /**
     * Der Player der App mit den Lesern statt der Decoder, geladen wie von der Huelle: ein Untertitel (Nummer 3) ist gewaehlt. auth: so meldet er sich am Server
     * an; ohne kennt er keinen, und der Steuerkanal bleibt zu.
     */
    private fun activity(host: PlayerHost, address: String, startSec: Int, auth: String = "", plan: Bundle.() -> Unit): PlayerActivity {
        PlayerActivity.setHost(host)
        val start = Bundle().apply { putString("baseUrl", if (auth.isEmpty()) "" else server.url("/").toString()); putString("authorization", auth); putString("lang", "de") }
        shell = Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(start)).setup()
        val a = shell.get()
        opened += a
        newPlayer()
        val first = field("player").get(a) as Player
        player.playWhenReady = first.playWhenReady
        first.release()
        field("player").set(a, player)
        val view = field("playerView").get(a)
        view.javaClass.getMethod("setPlayer", Player::class.java).invoke(view, player)
        player.setVideoSurface(surface)
        player.addListener(listener(a))
        (field("controls").get(a) as PlayerControls).bind(player)
        a.load(planOf(address, startSec) {
            putInt("subtitleIndex", 3)
            putString("subtitleLang", "ger")
            putString("subtitles", """[{"index":3,"url":"${server.url("/deutsch.srt")}","lang":"ger","mime":"application/x-subrip","title":"Deutsch","selected":true}]""")
            plan()
        })
        return a
    }

    private fun planOf(address: String, startSec: Int, item: Int = 1, more: Bundle.() -> Unit = {}) = Bundle().apply {
        putString("itemId", "$item".repeat(32))
        putString("url", server.url("/$address").toString())
        putLong("startMs", startSec * 1000L)
        putInt("audioIndex", 1)
        more()
    }

    private fun Bundle.asStream() {
        putBoolean("hls", true)
        putString("tracks", """{"audio":[{"index":1,"label":"Englisch"}],"subtitles":[{"index":3,"label":"Deutsch"}]}""")
    }

    private fun Bundle.asFile() = putString("fileTracks", """{"audio":[1],"subtitles":[],"names":{"audio":[{"index":1,"label":"Englisch"}],"subtitles":[{"index":3,"label":"Deutsch"}]}}""")

    /** Oeffnet das Menue der Untertitel und tippt diese Zeile an. */
    private fun tap(a: PlayerActivity, label: String) {
        PlayerActivity::class.java.getDeclaredMethod("chooseSubtitles").apply { isAccessible = true }.invoke(a)
        val rows = ArrayList<View>()
        (field("menu").get(a) as View).findViewsWithText(rows, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        val row = rows.single { it.isClickable }
        assertTrue("der Haken steht an $label", row.isSelected)
        row.performClick()
    }

    /** Direct Play mit einer Datei neben dem Film: derselbe Weg. */
    @Test fun direktAbgespieltBleibtDieStelleNachEinemFehler() {
        texts["deutsch.srt"] = { n -> if (n == 1) MockResponse().setResponseCode(503) else lines() }
        activity(Asked(), "film.ts", 47) { asFile() }
        val seen = ArrayList<Long>()
        until("der Untertitel nach dem zweiten Versuch") { player.pause(); if (player.playbackState == Player.STATE_READY) seen += player.currentPosition; shown.isNotEmpty() }
        assertTrue("$seen", seen.all { it in 47_000L..48_000L })
        assertEquals("Zeile 47", shown.first())
    }

    /** Lehnt der Server die Datei ab, bleibt der Haken stehen: ein Tipp darauf plant neu. Solange sie nur aussteht oder laeuft, tut er nichts. */
    @Test fun einTippAufDenGescheitertenUntertitelPlantNeu() {
        for ((address, plan) in listOf<Pair<String, Bundle.() -> Unit>>("main.m3u8" to { asStream() }, "film.ts" to { asFile() })) {
            asked.clear()
            val host = Asked()
            val gate = CountDownLatch(1).also { gates += it }
            texts["deutsch.srt"] = { gate.await(); MockResponse().setResponseCode(404) }
            val a = activity(host, address, 0, plan = plan)
            host.plans.clear()
            until("$address: gefragt") { player.pause(); "deutsch.srt" in asked && player.playbackState == Player.STATE_READY }
            tap(a, "Deutsch")
            assertEquals("$address: die Datei kommt noch", emptyList<String>(), host.plans)
            gate.countDown()
            until("$address: abgelehnt") { !player.isLoading }
            tap(a, "Deutsch")
            assertEquals(address, listOf("switch ${player.currentPosition} 1 3"), host.plans)
            a.closeFromHost()
        }
    }

    /**
     * Die Anmeldung geht nur an den eigenen Server: was seine Liste bei einem anderen Rechner nennt, laedt der Film ohne sie, ebenso die Stuecke einer Liste, die
     * dorthin umleitet. Bis 1.2.134 ging sie mit.
     */
    @Test fun dieAnmeldungGehtNurAnDenEigenenServer() {
        val film = server.dispatcher
        val seen = CopyOnWriteArrayList<String>()
        MockWebServer().use { other ->
            fun noting(who: String, answer: (RecordedRequest) -> MockResponse) = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path!!.endsWith(".ts")) seen += "$who: ${request.getHeader("Authorization")}"
                    return answer(request)
                }
            }
            other.dispatcher = noting("fremd", film::dispatch)
            server.dispatcher = noting("eigen") { r ->
                when (r.path) {
                    "/genannt.m3u8" -> film.dispatch(r).setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:10.0,\n0.ts\n" +
                        (1..5).joinToString("") { "#EXTINF:10.0,\n${other.url("/$it.ts")}\n" } + "#EXT-X-ENDLIST\n").setResponseCode(200)
                    "/weiter.m3u8" -> MockResponse().setResponseCode(302).setHeader("Location", other.url("/main.m3u8"))
                    else -> film.dispatch(r)
                }
            }
            for ((list, wanted) in listOf("main.m3u8" to setOf("eigen: geheim"), "genannt.m3u8" to setOf("eigen: geheim", "fremd: null"), "weiter.m3u8" to setOf("fremd: null"))) {
                for (loose in listOf(false, true)) {
                    seen.clear()
                    val a = activity(Asked(), list, 0, "geheim") { putBoolean("hls", true); putBoolean("loosePieces", loose) }
                    player.setPlaybackSpeed(8f)
                    until("$list: ueber das erste Stueck hinaus") { player.currentPosition > 16_000 }
                    a.closeFromHost()
                    assertEquals("$list, lose Stuecke $loose", wanted, seen.toSet())
                }
            }
        }
    }

    // ---------- Pause und "Weiter", solange der naechste Titel geplant wird oder laedt ----------

    private fun invoke(a: PlayerActivity, name: String, vararg args: Any) =
        PlayerActivity::class.java.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(a, *args)
    private fun nowPlaying(a: PlayerActivity) = field("nowPlaying").get(a) as NowPlaying
    private fun system(a: PlayerActivity) = nowPlaying(a).callback()
    private fun key(a: PlayerActivity, code: Int) = pressMediaKey(nowPlaying(a), code)

    /** Nur die Uhr des Hauptfadens, ohne echte Zeit. */
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    /** Haelt etwas an, das der Player spaeter tun will, bis zum Aufruf. Seine Frist taugt dafuer nicht: eine Animation stellt die Uhr von Robolectric weit vor. */
    private fun postpone(a: PlayerActivity, name: String): () -> Unit {
        val handler = field("handler").get(a) as Handler
        val due = field(name).get(a) as Runnable
        handler.removeCallbacks(due)
        return { handler.post(due) }
    }
    private fun isReady() = player.playbackState == Player.STATE_READY
    /** Bis zum letzten Bild. Das Ende meldet Media3 dann noch nicht, solange es auf eine Untertiteldatei wartet (hold): erst der naechste Takt waehlt sie ab. */
    private fun playOut() {
        player.setPlaybackSpeed(8f)
        until("das letzte Bild") { player.duration > 0 && player.currentPosition > player.duration }
    }
    private fun Bundle.withNext() {
        putString("next", """{"label":"S1 · E2","title":"Die Rückkehr"}""")
        putString("skip", """{"countdown":5,"creditsCountdown":3}""")
    }

    private val pauses = mapOf<String, (PlayerActivity) -> Unit>(
        "Pause am Kopfhoerer oder im Mediafeld" to { system(it).onPause() },
        "Play/Pause der Fernbedienung" to { key(it, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
        "Knopf am Kabel" to { key(it, KeyEvent.KEYCODE_HEADSETHOOK) },
        "Kopfhoerer abgezogen" to { a -> a.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY)); idle(100); Thread.sleep(100); idle(100) },
        "Pause vom anderen Geraet" to { invoke(it, "onRemoteCommand", "Pause") },
        "Umschalten vom anderen Geraet" to { invoke(it, "onRemoteCommand", "PlayPause") },
    )
    private val resumes = mapOf<String, (PlayerActivity) -> Unit>(
        "Abspielen am Kopfhoerer oder im Mediafeld" to { system(it).onPlay() },
        "Play/Pause der Fernbedienung" to { key(it, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
        "Fortsetzen vom anderen Geraet" to { invoke(it, "onRemoteCommand", "Unpause") },
        "Umschalten vom anderen Geraet" to { invoke(it, "onRemoteCommand", "PlayPause") },
    )

    /** Der naechste Titel beginnt laufend; haelt jemand an, solange er noch geplant wird, steht er an seinem Anfang bereit. Bis 1.2.128 lief er los. */
    @Test fun einePauseBeimPlanenGiltDerNaechstenFolge() {
        val ran = ArrayList<String>()
        for ((what, pause) in pauses + ("nichts davon" to { _: PlayerActivity -> })) {
            val host = Asked()
            val a = activity(host, "film.ts", 0) { withNext() }
            until("$what: die Folge laeuft") { player.isPlaying }
            invoke(a, "playNext")
            assertTrue("$what: ${host.plans}", host.plans.last().startsWith("next "))
            pause(a)
            a.load(planOf("film.ts", 20, item = 2))
            assertEquals("$what: kein stehender Ladekreis", View.GONE, (field("spinner").get(a) as View).visibility)
            until("$what: geladen") { isReady() }
            if (player.playWhenReady) ran += what else assertEquals(what, 20_000L, player.currentPosition)
            system(a).onPlay()
            until("$what: laeuft von dort weiter") { player.currentPosition in 20_300..25_000 }
            a.closeFromHost()
        }
        assertEquals(listOf("nichts davon"), ran)
    }

    /** Angehalten, dann der naechste Titel: er beginnt laufend. Und wer es sich beim Laden anders ueberlegt, bekommt das Letzte. */
    @Test fun derNaechsteTitelBeginntLaufend() {
        val a = activity(Asked(), "film.ts", 0) { withNext() }
        until("die Folge laeuft") { player.isPlaying }
        system(a).onPause()
        invoke(a, "playNext")
        a.load(planOf("film.ts", 20, item = 2) { withNext() })
        until("laeuft") { player.isPlaying }
        invoke(a, "playNext")
        system(a).onPause()
        system(a).onPlay()
        a.load(planOf("film.ts", 30, item = 3))
        until("laeuft auch") { player.isPlaying }
    }

    /** Im angehaltenen Film eine andere Spur, Fassung oder Qualitaet: er bleibt stehen, ausser jemand drueckt derweil "Weiter". Bis 1.2.128 ging das verloren. */
    @Test fun weiterBeimUmschaltenGilt() {
        val stood = ArrayList<String>()
        for ((what, resume) in resumes + ("nichts davon" to { _: PlayerActivity -> })) {
            val a = activity(Asked(), "film.ts", 10) {}
            until("$what: der Film laeuft") { player.isPlaying }
            system(a).onPause()
            invoke(a, "requestPlan", "switch", 1, -1)
            resume(a)
            a.load(planOf("film.ts", 10))
            until("$what: geladen") { isReady() }
            if (!player.playWhenReady) stood += what
            // Gibt es keinen Plan, gilt es ebenso
            player.pause()
            invoke(a, "requestPlan", "switch", 1, -1)
            resume(a)
            a.keepPlaying("Server antwortet nicht")
            if (!player.playWhenReady) stood += what
            a.closeFromHost()
        }
        assertEquals(listOf("nichts davon", "nichts davon"), stood)
    }

    /** Laedt der Film nach, haelt die eine Taste fuer beides trotzdem an: Android fragt die Sitzung, und dort heisst Laden nicht "laeuft". */
    @Test fun dieEineTasteHaeltAuchBeimNachladenAn() {
        val gate = CountDownLatch(1).also { gates += it }
        synchronized(held) { held[1] = gate }
        val a = activity(Asked(), "main.m3u8", 0) { putBoolean("hls", true) }
        player.setPlaybackSpeed(8f)
        until("er laedt nach") { player.currentPosition > 5_000 && player.playbackState == Player.STATE_BUFFERING }
        key(a, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals("angehalten", false, player.playWhenReady)
        key(a, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals("und weiter", true, player.playWhenReady)
        key(a, KeyEvent.KEYCODE_MEDIA_PLAY)
        assertEquals("ein ausdrueckliches Abspielen haelt nie an", true, player.playWhenReady)
    }

    /**
     * Wer die App beim Laden verlaesst, findet den Film angehalten vor, auch wenn der Plan erst nach der Rueckkehr kommt. Und meldet Media3 das Ende eines
     * Teils erst, wenn sie schon im Hintergrund ist, folgt der naechste nach der Rueckkehr mit "Weiter".
     */
    @Test fun imHintergrundBeginntNichts() {
        for (back in listOf(false, true)) {
            val a = activity(Asked(), "film.ts", 0) { withNext() }
            until("die Folge laeuft") { player.isPlaying }
            invoke(a, "playNext")
            shell.pause().stop()
            if (back) shell.start().resume()
            a.load(planOf("film.ts", 20, item = 2))
            until("geladen") { isReady() }
            assertEquals("zurueck: $back", false, player.playWhenReady)
            a.closeFromHost()
        }
        val host = object : PlayerHost {
            val parts = ArrayList<String>()
            override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true
            override fun requestItem(kind: String, id: String, positionMs: Long) = true.also { parts += "$kind $id" }
            override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
        }
        hold("deutsch.srt")
        val a = activity(host, "film.ts", 57) { putString("nextPart", "2".repeat(32)) }
        playOut()
        shell.pause().stop()
        until("Teil 1 ist zu Ende") { player.playbackState == Player.STATE_ENDED }
        assertEquals("im Hintergrund", emptyList<String>(), host.parts)
        shell.start().resume()
        system(a).onPlay()
        assertEquals(listOf("nextPart " + "2".repeat(32)), host.parts)
        a.load(planOf("film.ts", 0, item = 2))
        until("Teil 2 laeuft") { player.isPlaying }
    }

    /** Die uebrigen Geraete sehen den wahren Stand: bis 1.2.128 galt ein Film, der angehalten neu laedt oder beim Laden angehalten wird, 10 s lang als laufend. */
    @Test fun dieMeldungenNennenDiePauseSofort() {
        val gate = CountDownLatch(1).also { gates += it }
        synchronized(held) { held[1] = gate }
        val a = activity(Asked(), "main.m3u8", 0) { putBoolean("hls", true) }
        field("baseUrl").set(a, server.url("/").toString())
        fun paused(path: String) = reports.filter { it.startsWith("$path {") }.map { "\"IsPaused\":true" in it }
        for (pause in listOf(false, true)) {
            invoke(a, "requestPlan", "switch", 1, -1)
            if (pause) system(a).onPause()
            reports.clear()
            a.load(planOf("main.m3u8", 0) { putBoolean("hls", true) })
            until("der Anfang ist gemeldet") { paused("/Sessions/Playing").isNotEmpty() }
            assertEquals(listOf(pause), paused("/Sessions/Playing"))
        }
        system(a).onPlay()
        player.setPlaybackSpeed(8f)
        until("er laedt nach") { player.currentPosition > 5_000 && player.playbackState == Player.STATE_BUFFERING }
        idle(100)
        Thread.sleep(200)
        reports.clear()
        val asked = SystemClock.uptimeMillis()
        system(a).onPause()
        until("die Pause ist gemeldet") { paused("/Sessions/Playing/Progress").contains(true) }
        assertTrue("sofort, nicht erst im Takt: ${SystemClock.uptimeMillis() - asked} ms", SystemClock.uptimeMillis() - asked < 2_000)
    }

    // ---------- Pause und "Weiter" im Countdown am Ende der Folge (Apple 150.27) ----------

    private fun page(a: PlayerActivity) = field("upnext").get(a) as UpNextView

    /** Die Seite "Naechste Folge": mit Frist ("Startet in 5 s") zaehlt der Countdown, ohne (leer) steht er; null: sie ist nicht im Bild. */
    private fun deadline(a: PlayerActivity): String? {
        if (page(a).visibility != View.VISIBLE) return null
        return onPage(a, "Startet in")
    }

    private fun onPage(a: PlayerActivity, text: String): String {
        val found = ArrayList<View>()
        page(a).findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT)
        return found.joinToString { (it as TextView).text }
    }

    /** Was das System zeigt: der Stand (laeuft: "Pause", steht: "Abspielen") und das Tempo, mit dem es die Stelle weiterrechnet. */
    private fun panel(a: PlayerActivity) = nowPlaying(a).state()!!.run { state to playbackSpeed }
    private val running = PlaybackState.STATE_PLAYING to 0f
    private val standing = PlaybackState.STATE_PAUSED to 0f

    /** Folge 1 ist zu Ende, der Countdown zur zweiten hat eben begonnen. */
    private fun atEnd(host: Asked): PlayerActivity {
        val a = activity(host, "film.ts", 57) { withNext() }
        player.setPlaybackSpeed(8f)
        until("der Countdown") { deadline(a) != null }
        host.plans.clear()
        return a
    }

    /** Folge 1 ist im Abspann, der Countdown zur zweiten (3 s) hat eben begonnen, der Film laeuft daneben klein weiter. */
    private fun inCredits(host: Asked): PlayerActivity {
        val a = activity(host, "film.ts", 51) { withNext(); putString("segments", """[{"type":"Outro","start":50,"end":60}]""") }
        until("der Countdown im Abspann") { deadline(a) != null }
        host.plans.clear()
        return a
    }

    private fun press(a: PlayerActivity, code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { KeyEvent(it, code) }.filterNot(a::dispatchKeyEvent)
    /** Eine Medientaste geht zuerst an das Fenster des Players, und was das nicht nimmt, an die Mediensitzung. */
    private fun remote(a: PlayerActivity, code: Int) = sendMediaKeys(nowPlaying(a), press(a, code))

    /** Die Seite bleibt stehen, die Frist geht, und die naechste Folge beginnt erst mit "Weiter", dann sofort. Bis 1.2.129 begann sie trotz Pause. */
    @Test fun pauseImCountdownHaeltDieNaechsteFolgeAuf() {
        val on = resumes.entries.toList()
        for ((i, off) in pauses.entries.withIndex()) {
            val (resumed, resume) = on[i % on.size]
            val what = "${off.key}, dann $resumed"
            val host = Asked()
            val a = atEnd(host)
            val end = player.currentPosition
            assertEquals("$what: er zaehlt", listOf("Startet in 5 s", running), listOf(deadline(a), panel(a)))
            off.value(a)
            idle(30_000) // auch im Verborgenen zaehlt nichts
            assertEquals("$what: er steht", listOf("", standing, emptyList<String>()), listOf(deadline(a), panel(a), host.plans))
            resume(a)
            assertEquals("$what: sofort, und einmal", listOf("next $end 1 3"), host.plans)
            host.plans.clear()
            a.load(planOf("film.ts", 20, item = 2) { withNext() })
            until("$what: Folge 2 beginnt laufend") { player.isPlaying && deadline(a) == null }
            system(a).onPause()
            system(a).onPlay()
            assertEquals("$what: dort heisst \"Weiter\" wieder weiterspielen", true to emptyList<String>(), player.playWhenReady to host.plans)
            a.closeFromHost()
        }
    }

    /** Ein Druck auf die eine Taste fuer beides schaltet genau einmal um, im Film wie im Countdown: Fenster und Mediensitzung nehmen ihn nicht beide. */
    @Test fun eineMedientasteSchaltetGenauEinmalUm() {
        for (code in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)) {
            val host = Asked()
            val a = activity(host, "film.ts", 0) { withNext() }
            until("die Folge laeuft") { player.isPlaying }
            val changes = ArrayList<Boolean>()
            player.addListener(object : Player.Listener { override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { changes += on } })
            repeat(2) { remote(a, code) }
            assertEquals("im Film", listOf(false, true), changes)
            system(a).onSeekTo(59_500)
            until("der Countdown") { deadline(a) != null }
            host.plans.clear()
            changes.clear()
            remote(a, code)
            assertEquals("im Countdown", listOf(false) to "", changes to deadline(a))
            remote(a, code)
            assertEquals(1, host.plans.size)
            a.closeFromHost()
        }
    }

    /** Mit Tastatur oder Fernbedienung hat "Abspielen" den Fokus von selbst: die Leertaste haelt trotzdem an, OK drueckt den Knopf. Bis 1.2.129 drueckten ihn beide. */
    @Test fun dieLeertasteHaeltAuchDenCountdownAn() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val host = Asked()
        var a = atEnd(host)
        assertTrue("der Fokus", page(a).play.isFocused)
        press(a, KeyEvent.KEYCODE_SPACE)
        assertEquals("" to emptyList<String>(), deadline(a) to host.plans)
        press(a, KeyEvent.KEYCODE_SPACE)
        assertEquals("Weiter", 1, host.plans.size)
        a.closeFromHost()
        a = atEnd(host)
        press(a, KeyEvent.KEYCODE_SPACE)
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("\"Abspielen\" wirkt auch angehalten", 1, host.plans.size)
        a.closeFromHost()
        a = atEnd(host)
        page(a).hide.requestFocus()
        press(a, KeyEvent.KEYCODE_SPACE)
        assertTrue("auf \"Schliessen\" drueckt sie den Knopf", a.isFinishing)
        assertEquals(emptyList<String>(), host.plans)
    }

    /**
     * Ein Sprung im Mediafeld des Systems um mehr als eine Sekunde zurueck nimmt das Ende zurueck, samt Countdown und Halt: angehalten steht der Film dort,
     * sonst laeuft er. Was naeher am Ende liegt, aendert nichts.
     */
    @Test fun einSprungVorDasEndeNimmtEsZurueck() {
        for (stands in listOf(true, false)) {
            val host = Asked()
            val a = atEnd(host)
            if (stands) system(a).onPause()
            idle(100)
            val before = listOf(deadline(a), player.currentPosition, panel(a))
            system(a).onFastForward()
            system(a).onSeekTo(player.currentPosition - 900)
            idle(100)
            assertEquals("angehalten: $stands", before, listOf(deadline(a), player.currentPosition, panel(a)))
            system(a).onSeekTo(50_000)
            assertNull("die Seite geht", deadline(a))
            until("bereit") { isReady() }
            assertEquals("angehalten: $stands", !stands, player.playWhenReady)
            if (stands) {
                idle(10_000)
                assertEquals(50_000L, player.currentPosition)
                system(a).onPlay()
            }
            until("spielt von dort") { player.currentPosition > 51_000 }
            assertEquals(emptyList<String>(), host.plans)
            until("am erneuten Ende beginnt ein neuer") { deadline(a) == "Startet in 5 s" }
            a.closeFromHost()
        }
    }

    /** Dieselbe Folge laedt am aufgehaltenen Ende neu: der Halt geht mit, und am erneuten Ende zaehlt ein neuer Countdown. */
    @Test fun neuGeladenGiltDerHaltNichtMehr() {
        val host = Asked()
        val a = atEnd(host)
        system(a).onPause()
        invoke(a, "requestPlan", "switch", 1, -1)
        a.load(planOf("film.ts", 58) { withNext() })
        until("geladen") { isReady() }
        assertEquals("angehalten, ohne die Seite", false to null, player.playWhenReady to deadline(a))
        host.plans.clear()
        system(a).onPlay()
        until("am erneuten Ende") { deadline(a) == "Startet in 5 s" }
        assertEquals(emptyList<String>(), host.plans)
    }

    /**
     * Im Hintergrund beginnt nichts. Zurueck zaehlt ein laufender Countdown von vorn, ein aufgehaltener steht weiter da, auch wenn die Pause erst derweil kam,
     * und wer derweil zurueckspringt, hat keinen.
     */
    @Test fun derCountdownWartetImHintergrund() {
        val host = Asked()
        var a = atEnd(host)
        fun away(meanwhile: () -> Unit = {}) { shell.pause().stop(); meanwhile(); idle(10_000); shell.start().resume(); idle(100) }
        idle(2_400)
        assertEquals("Startet in 3 s", deadline(a))
        away()
        assertEquals(listOf("Startet in 5 s", running, emptyList<String>()), listOf(deadline(a), panel(a), host.plans))
        idle(4_500)
        assertEquals("Startet in 1 s", deadline(a))
        system(a).onPause()
        away()
        idle(10_000)
        assertEquals(listOf("", standing, emptyList<String>()), listOf(deadline(a), panel(a), host.plans))
        page(a).play.performClick()
        assertEquals(1, host.plans.size)
        a.closeFromHost()
        for (what in listOf("Pause am Kopfhoerer oder im Mediafeld", "Pause vom anderen Geraet")) {
            a = atEnd(host)
            away { pauses.getValue(what)(a) }
            idle(10_000)
            assertEquals(what, listOf("", standing, emptyList<String>()), listOf(deadline(a), panel(a), host.plans))
            a.closeFromHost()
        }
        a = atEnd(host)
        away { system(a).onSeekTo(50_000) }
        idle(10_000)
        assertEquals("der Film steht dort", listOf(null, false, 50_000L, emptyList<String>()), listOf(deadline(a), player.playWhenReady, player.currentPosition, host.plans))
    }

    /** Eine andere App nimmt sich den Ton nur kurz (Anruf, Assistent, Sprachnachricht) und gibt ihn zurueck. */
    private fun call() = sound(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
    private fun hangUp() = sound(AudioManager.AUDIOFOCUS_GAIN)
    private fun sound(focus: Int) {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)).lastAudioFocusRequest.listener.onAudioFocusChange(focus)
        until("Tonfokus $focus") { (player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) == (focus == AudioManager.AUDIOFOCUS_GAIN) }
    }

    /**
     * Ein Anruf am Ende der Folge: der Countdown wartet und zaehlt danach von vorn, auch wenn man zum Telefonieren die App verlaesst. Wer derweil anhaelt
     * oder "Weiter" drueckt, bekommt das. Bis 1.2.129 begann die naechste Folge mitten im Gespraech.
     */
    @Test fun imAnrufWartetDerCountdown() {
        val host = Asked()
        fun shows(a: PlayerActivity, what: String, deadline: String, system: Pair<Int, Float>) =
            assertEquals(what, listOf(deadline, system, emptyList<String>()), listOf(deadline(a), panel(a), host.plans))
        fun called(then: (PlayerActivity) -> Unit) {
            val a = atEnd(host)
            idle(2_400)
            call()
            idle(30_000)
            shows(a, "im Gespraech", "", standing)
            then(a)
            a.closeFromHost()
        }
        called { a ->
            hangUp()
            shows(a, "danach", "Startet in 5 s", running)
            idle(5_000)
            assertEquals(1, host.plans.size)
        }
        called { a ->
            system(a).onPause()
            hangUp()
            idle(10_000)
            shows(a, "derweil angehalten", "", standing)
        }
        called { a ->
            system(a).onPlay()
            assertEquals("\"Weiter\"", 1, host.plans.size)
        }
        called { a ->
            shell.pause().stop()
            hangUp()
            idle(10_000)
            shows(a, "aufgelegt, aber noch nicht zurueck", "", standing)
            shell.start().resume()
            idle(100)
            shows(a, "zurueck", "Startet in 5 s", running)
        }
    }

    /**
     * Angehalten ist die Folge nicht zu Ende, ob jemand in der Pause ans Ende zieht oder Media3 es erst nach der Pause oder im Anruf meldet: der Countdown
     * kommt, wenn es weitergeht.
     */
    @Test fun inDerPauseIstDieFolgeNichtZuEnde() {
        hold("deutsch.srt")
        for ((late, called) in listOf(false to false, true to false, true to true)) {
            val what = "spaet gemeldet: $late, Anruf: $called"
            val host = Asked()
            val a = activity(host, "film.ts", 57) { withNext() }
            until("bereit") { isReady() }
            host.plans.clear()
            val tick = postpone(a, "rulesTick") // er waehlt die ausstehende Datei am letzten Bild ab: hier erst, wenn der Film schon steht
            if (late) playOut()
            if (called) call() else system(a).onPause()
            tick()
            if (late) until("$what: das Ende") { player.playbackState == Player.STATE_ENDED } else system(a).onSeekTo(60_000)
            idle(10_000)
            assertEquals(what, null to emptyList<String>(), deadline(a) to host.plans)
            if (called) hangUp() else system(a).onPlay()
            until("$what: der Countdown") { deadline(a) == "Startet in 5 s" }
            a.closeFromHost()
        }
    }

    /** Im Abspann laeuft der Film daneben klein weiter: Pause und Anruf halten ihn an, der Countdown verschwindet und kommt erst am Ende wieder. */
    @Test fun imAbspannVerschwindetDerCountdownMitDerPause() {
        for (called in listOf(false, true)) {
            val a = inCredits(Asked())
            player.setPlaybackSpeed(4f)
            if (called) call() else system(a).onPause()
            assertNull("Anruf: $called", deadline(a))
            if (called) hangUp() else system(a).onPlay()
            until("er kommt wieder") { deadline(a) != null }
            assertEquals("erst am Ende", Player.STATE_ENDED, player.playbackState)
            a.closeFromHost()
        }
    }

    /** Eine gehaltene Taste sammelt ihre Spruenge. Ist die Folge vorher zu Ende, nimmt der letzte das nicht zurueck: der Countdown zaehlt ungestoert. */
    @Test fun einGesammelterSprungNachDemEndeAendertNichts() {
        val a = activity(Asked(), "film.ts", 57) { withNext() }
        player.setPlaybackSpeed(8f)
        until("bereit") { isReady() }
        val states = ArrayList<Int>()
        player.addListener(object : Player.Listener { override fun onPlaybackStateChanged(state: Int) { states += state } })
        invoke(a, "seekBy", 10_000L, true)
        val jump = postpone(a, "jumpNow")
        until("der Countdown") { deadline(a) != null }
        jump()
        idle(1_000)
        assertEquals("nach dem Ende springt er nicht mehr", listOf(Player.STATE_ENDED), states)
        assertTrue("er zaehlt", deadline(a)!!.startsWith("Startet in "))
    }

    // ---------- Nach dem Countdown steht die Seite, bis das erste Bild der neuen Folge da ist (Apple 151.120) ----------

    /** Folge, beide Knoepfe und Frist auf der Seite; null: sie ist nicht im Bild. */
    private fun onScreen(a: PlayerActivity) = deadline(a)?.let { listOf(onPage(a, "S1 ·"), page(a).play.text.toString(), page(a).hide.text.toString(), it) }
    private val waiting = listOf("S1 · E2", "Lädt", "Schließen", "")

    /** Folge 2, 14 s lang; danach kaeme die dritte. */
    private fun second(more: Bundle.() -> Unit = {}) = planOf("0.ts", 0, item = 2) {
        putString("next", """{"label":"S1 · E3","title":"Das Licht"}""")
        putString("skip", """{"countdown":5}""")
        more()
    }
    /** Ihr Film antwortet erst nach countDown. */
    private fun holdSecond() = CountDownLatch(1).also { gates += it; synchronized(held) { held[0] = it } }

    /**
     * Wie auch immer der Countdown endet: die Seite nennt weiter die Folge, die laedt, und sonst ist nichts zu sehen, auch nicht das letzte Bild der alten. Erst
     * mit dem ersten Bild geht sie, und die Steuerung kommt. Bis 1.2.139 ging sie sofort, und Ladekreis und Steuerung lagen auf Schwarz.
     */
    @Test fun dieSeiteStehtBisZumErstenBild() {
        val expired = "abgelaufen" to { _: PlayerActivity -> idle(5_000) }
        val pressed = "\"Abspielen\"" to { a: PlayerActivity -> page(a).play.performClick(); Unit }
        val resumed = "Pause, dann \"Weiter\"" to { a: PlayerActivity -> system(a).onPause(); system(a).onPlay() }
        for ((credits, way) in listOf(false to expired, false to pressed, false to resumed, true to expired, true to pressed)) {
            val what = "${way.first}, im Abspann: $credits"
            val host = Asked()
            val a = if (credits) inCredits(host) else atEnd(host)
            val film = holdSecond()
            fun chrome() = (field("controls").get(a) as PlayerControls).isChromeShown
            fun covered() = (field("playerView").get(a) as View).findViewById<View>(a.resources.getIdentifier("exo_shutter", "id", a.packageName)).visibility == View.VISIBLE
            fun stands(moment: String) = assertEquals("$what, $moment", listOf(waiting, false, View.GONE, true, PlaybackState.STATE_BUFFERING, 1),
                listOf(onScreen(a), chrome(), (field("spinner").get(a) as View).visibility, covered(), panel(a).first, host.plans.size))
            way.second(a)
            idle(0) // was der Player meldet, kommt mit dem naechsten Takt
            stands("ohne Plan")
            asked.clear()
            a.load(second())
            until("$what: nach dem Film gefragt") { "0" in asked }
            stands("mit Plan")
            idle(6_000) // auch die Frist von vorhin loest nichts mehr aus
            stands("ohne Bild")
            film.countDown()
            until("$what: sie geht") { deadline(a) == null }
            assertEquals(what, listOf(true, false, true, 1), listOf(chrome(), covered(), player.playWhenReady, host.plans.size))
            a.closeFromHost()
        }
    }

    /** Danach zaehlt am Ende der Folge 2 ein neuer Countdown zur dritten, auch wenn ihre Datei zu Ende geht, ohne je ein Bild zu zeigen: ewig steht die Seite nie. */
    @Test fun danachKommtDieUebernaechsteFolge() {
        for (dark in listOf(false, true)) {
            val host = Asked()
            val a = atEnd(host)
            page(a).play.performClick()
            video.dark = dark
            a.load(second())
            player.setPlaybackSpeed(8f)
            until("ohne Bild: $dark, der naechste Countdown") { onScreen(a) == listOf("S1 · E3", "Abspielen", "Schließen", "Startet in 5 s") }
            assertTrue("und \"Abspielen\" wirkt wieder", page(a).play.isClickable)
            page(a).play.performClick()
            assertEquals(listOf("S1 · E3", "Lädt", "Schließen", "") to 2, onScreen(a) to host.plans.size)
            a.closeFromHost()
        }
    }

    /** "Laedt" nimmt nichts an, so schnell und so oft jemand drueckt, mit und ohne Plan. Der Fokus bleibt dort und liegt mit dem Bild auf Abspielen/Pause. */
    @Test fun aufLaedtWirktKeinDruck() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val ways = mapOf<String, (PlayerActivity) -> Unit>(
            "Klick" to { page(it).play.performClick() },
            "TalkBack" to { page(it).play.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null) },
            "Enter" to { press(it, KeyEvent.KEYCODE_ENTER) },
            "OK der Fernbedienung" to { press(it, KeyEvent.KEYCODE_DPAD_CENTER) },
            "Leertaste" to { press(it, KeyEvent.KEYCODE_SPACE) },
            "Naechster-Taste" to { press(it, KeyEvent.KEYCODE_MEDIA_NEXT) },
        )
        for ((way, again) in ways) {
            val host = Asked()
            val a = atEnd(host)
            val film = holdSecond()
            page(a).play.performClick()
            repeat(24) {
                if (it == 8) a.load(second())
                again(a)
                idle(50)
                assertEquals("$way, Druck ${it + 1}", listOf(waiting, 1, true, true), listOf(onScreen(a), host.plans.size, player.playWhenReady, page(a).play.isFocused))
            }
            film.countDown()
            until("$way: das Bild") { deadline(a) == null }
            assertEquals(way, listOf(1, true, "Pause"), listOf(host.plans.size, player.playWhenReady, a.window.decorView.findFocus()?.contentDescription))
            a.closeFromHost()
        }
    }

    /**
     * Ein Druck, der im Countdown beginnt und nach ihm endet, verfaellt: aus "Ausblenden" ist "Schliessen" geworden, und das wollte niemand. Ebenso ein Tipp,
     * der gerade noch vorher endet: Android stellt seinen Klick in die Schlange (queued), und dort steht der Ablauf davor.
     */
    @Test fun einDruckUeberDenAblaufVerfaellt() {
        for ((finger, queued) in listOf(true to false, true to true, false to false)) for (which in listOf("Abspielen", "Ausblenden")) {
            InstrumentationRegistry.getInstrumentation().setInTouchMode(finger)
            val host = Asked()
            val a = inCredits(host)
            val button = if (which == "Abspielen") page(a).play else page(a).hide
            assertEquals(which, button.text.toString())
            val since = SystemClock.uptimeMillis()
            fun touch(on: Boolean) {
                if (finger) button.dispatchTouchEvent(MotionEvent.obtain(since, SystemClock.uptimeMillis(), if (on) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP, 40f, 40f, 0))
                else a.dispatchKeyEvent(KeyEvent(if (on) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
            }
            button.requestFocus()
            touch(true)
            assertTrue("$which gedrueckt", button.isPressed)
            if (queued) ShadowSystemClock.advanceBy(Duration.ofMillis(3_000)) else idle(3_000)
            touch(false)
            idle(500)
            assertEquals("$which, Finger: $finger, Klick in der Schlange: $queued", listOf(waiting, false, false, 1), listOf(onScreen(a), button.isPressed, a.isFinishing, host.plans.size))
            a.closeFromHost()
        }
    }

    /**
     * Ein Druck gilt dem Wort, auf dem er begann. Endet die Folge, waehrend der Countdown aus dem Abspann noch zaehlt, wird aus "Ausblenden" "Schliessen": er
     * verfaellt. Stand dort schon vorher "Schliessen", schliesst er auch dann, wenn der Countdown gerade ablaeuft.
     */
    @Test fun einDruckGiltDemWortAufDemKnopf() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        for (word in listOf("Ausblenden", "Schließen")) for (queued in listOf(false, true)) {
            val host = Asked()
            val a = if (word == "Ausblenden") inCredits(host) else atEnd(host)
            val hide = page(a).hide
            assertEquals(word, hide.text.toString())
            val since = SystemClock.uptimeMillis()
            fun touch(action: Int) = hide.dispatchTouchEvent(MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, 40f, 40f, 0))
            touch(MotionEvent.ACTION_DOWN)
            if (queued) touch(MotionEvent.ACTION_UP)
            invoke(a, if (word == "Ausblenden") "onEnded" else "onCountdownEnd")
            if (!queued) touch(MotionEvent.ACTION_UP)
            idle(500)
            val what = "$word, Klick in der Schlange: $queued"
            assertEquals(what, word == "Schließen", a.isFinishing)
            if (word == "Ausblenden") assertEquals(what, listOf("S1 · E2", "Abspielen", "Schließen"), onScreen(a)?.dropLast(1))
            a.closeFromHost()
        }
    }
    /** "Schliessen", Zurueck und ein Stop vom Server schliessen den Player auch jetzt, mit und ohne Plan. */
    @Test fun beimLadenLaesstErSichSchliessen() {
        val ways = mapOf<String, (PlayerActivity) -> Unit>(
            "Schliessen" to { page(it).hide.performClick() },
            "Zurueck" to { it.onBackPressedDispatcher.onBackPressed() },
            "Stop vom anderen Geraet" to { invoke(it, "onRemoteCommand", "Stop") },
        )
        for (planned in listOf(false, true)) for ((way, leave) in ways) {
            val host = Asked()
            val a = atEnd(host)
            holdSecond()
            page(a).play.performClick()
            if (planned) a.load(second())
            assertEquals(waiting, onScreen(a))
            leave(a)
            assertTrue("$way, Plan da: $planned", a.isFinishing)
        }
    }

    /** Laesst sich die Folge nicht laden, haelt die Seite nichts zurueck: der Player schliesst mit der Meldung. */
    @Test fun einFehlerBeimLadenSchliesst() {
        texts["kaputt.ts"] = { MockResponse().setResponseCode(500) }
        val host = Asked()
        val a = atEnd(host)
        page(a).play.performClick()
        a.load(planOf("kaputt.ts", 0, item = 2))
        until("der Player schliesst") { a.isFinishing }
        assertEquals("Der Server hat die Wiedergabe abgelehnt", host.error)
    }

    /**
     * Kann das Geraet den Strom nicht, wandelt der Server ihn um: die Seite steht weiter, und ein Bild, das noch vom alten Strom kommt, zaehlt nicht. Wechselt
     * danach nur die Spur, kommt sie nicht wieder.
     */
    @Test fun auchBeimUmwandelnStehtDieSeite() {
        val host = Asked()
        val a = atEnd(host)
        val film = holdSecond()
        page(a).play.performClick()
        a.load(second { putBoolean("canTranscode", true) })
        listener(a).onPlayerError(PlaybackException("", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        listener(a).onRenderedFirstFrame()
        assertEquals(waiting to listOf("next", "transcode"), onScreen(a) to host.plans.map { it.substringBefore(' ') })
        a.load(second())
        assertEquals(waiting, onScreen(a))
        film.countDown()
        until("das Bild") { deadline(a) == null }
        invoke(a, "requestPlan", "switch", 1, -1)
        assertNull("dieselbe Folge neu geladen", deadline(a))
    }

    /** Von einer Datei, deren Bild das Geraet nicht zeigen kann, laeuft nur der Ton: ein erstes Bild kommt nie, die Seite geht mit ihm. */
    @Test fun laeuftNurDerTonGehtDieSeiteMitIhm() {
        val a = atEnd(Asked())
        page(a).play.performClick()
        video.unable = true
        a.load(second())
        until("der Ton laeuft") { player.isPlaying }
        assertNull(deadline(a))
    }

    /** Ohne Bildflaeche (App verlassen, Bildschirm aus) ist die Folge irgendwann bereit, aber ohne Bild: die Seite wartet weiter, und noch gilt keine Regel der neuen. */
    @Test fun imHintergrundWartetDieSeiteAufDieFlaeche() {
        val a = atEnd(Asked())
        val film = holdSecond()
        page(a).play.performClick()
        a.load(second { putString("skip", """{"countdown":5,"intro":"auto","delay":0}"""); putString("segments", """[{"type":"Intro","start":0,"end":9}]""") })
        shell.pause().stop()
        player.clearVideoSurface()
        film.countDown()
        until("bereit") { isReady() }
        shell.start().resume()
        idle(1_000)
        assertEquals(waiting to 0L, onScreen(a) to player.currentPosition)
        player.setVideoSurface(surface)
        until("das Bild") { deadline(a) == null }
        assertEquals("wer die App verlaesst, findet die Folge angehalten vor", false, player.playWhenReady)
    }
}
