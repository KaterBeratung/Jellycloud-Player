package dev.jellycloud.player.playback

import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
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
import androidx.media3.exoplayer.source.SubtitleFiles
import androidx.media3.exoplayer.text.TextRenderer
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
 * und "Weiter" gelten auch, solange der naechste Titel geplant wird oder laedt.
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
        player = ExoPlayer.Builder(RuntimeEnvironment.getApplication(), RenderersFactory { _, _, _, _, _ -> readers })
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 1_000, 500, 500).setPrioritizeTimeOverSizeThresholds(true).build())
            .setHandleAudioBecomingNoisy(true) // wie im Player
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
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int) = true.also { plans += "$kind $positionMs $audioIndex $subtitleIndex" }
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) = Unit
    }

    private val opened = ArrayList<PlayerActivity>()
    private lateinit var shell: ActivityController<PlayerActivity>
    private fun field(name: String) = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }

    /** Der Player der App mit den Lesern statt der Decoder, geladen wie von der Huelle: ein Untertitel (Nummer 3) ist gewaehlt. */
    private fun activity(host: PlayerHost, address: String, startSec: Int, plan: Bundle.() -> Unit): PlayerActivity {
        PlayerActivity.setHost(host)
        val start = Bundle().apply { putString("baseUrl", ""); putString("lang", "de") } // kein Server: der Steuerkanal bleibt zu
        shell = Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(start)).setup()
        val a = shell.get()
        opened += a
        newPlayer()
        val first = field("player").get(a) as Player
        player.playWhenReady = first.playWhenReady
        first.release()
        field("player").set(a, player)
        player.addListener(field("listener").get(a) as Player.Listener)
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
            val a = activity(host, address, 0, plan)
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

    // ---------- Pause und "Weiter", solange der naechste Titel geplant wird oder laedt ----------

    private fun invoke(a: PlayerActivity, name: String, vararg args: Any) =
        PlayerActivity::class.java.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(a, *args)
    private fun nowPlaying(a: PlayerActivity) = field("nowPlaying").get(a) as NowPlaying
    private fun system(a: PlayerActivity) = nowPlaying(a).callback()
    private fun key(a: PlayerActivity, code: Int) = pressMediaKey(nowPlaying(a), code)

    /** Nur die Uhr des Hauptfadens, ohne echte Zeit. */
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun isReady() = player.playbackState == Player.STATE_READY
    private fun Bundle.withNext(countdown: Int = 5) {
        putString("next", """{"label":"S1 · E2","title":"Die Rückkehr"}""")
        putString("skip", """{"countdown":$countdown}""")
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
     * Teils erst, wenn sie schon im Hintergrund ist, spielt der naechste dort nicht los.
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
        val a = activity(host, "film.ts", 0) { putString("nextPart", "2".repeat(32)) }
        until("Teil 1 laeuft") { player.isPlaying }
        shell.pause().stop()
        invoke(a, "onEnded")
        assertEquals(listOf("nextPart " + "2".repeat(32)), host.parts)
        a.load(planOf("film.ts", 0, item = 2))
        until("Teil 2 geladen") { isReady() }
        assertEquals("im Hintergrund", false, player.playWhenReady)
    }

    /** Countdown am Ende der Folge, am Kopfhoerer "Pause" und "Abspielen": er zaehlt weiter, und die naechste kommt. Bis 1.2.128 begann die alte von vorn. */
    @Test fun abspielenImCountdownBeginntDieAlteFolgeNichtVonVorn() {
        val host = Asked()
        val a = activity(host, "film.ts", 57) { withNext(countdown = 4) }
        until("der Countdown") { field("countdownOn").getBoolean(a) }
        val end = player.currentPosition
        system(a).onPause()
        idle(500)
        system(a).onPlay()
        idle(500)
        assertEquals("die Folge bleibt an ihrem Ende", end, player.currentPosition)
        assertTrue("der Countdown laeuft weiter", field("countdownOn").getBoolean(a))
        system(a).onPause()
        until("die naechste Folge") { host.plans.last().startsWith("next ") }
        a.load(planOf("film.ts", 0, item = 2))
        until("beginnt laufend") { player.isPlaying }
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
}
