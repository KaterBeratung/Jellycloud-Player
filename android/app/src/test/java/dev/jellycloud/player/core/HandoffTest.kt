package dev.jellycloud.player.core

import dev.jellycloud.player.core.Handoff.Result
import dev.jellycloud.player.core.Handoff.Step
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * "Auf diesem Geraet fortsetzen", "Laeuft gerade" und Fernbedienung: Faelle aus test/handoff.test.js der Windows-App (dort aus HandoffRulesTests der
 * Apple-App und den Regeln 7 bis 21 der Referenz) mit gestellten Antworten.
 */
class HandoffTest {
    private val now = 1_800_000_000_000L
    private fun stamp(secondsAgo: Int) = Instant.ofEpochMilli(now - secondsAgo * 1000L).toString()

    private fun session(id: String, user: String? = "ich", device: String = "tv", name: String = "Wohnzimmer Apple TV", type: String? = "Movie",
                        control: Boolean = true, ago: Int = 4, ticks: Long = 6_000_000_000, itemId: String? = null, paused: Boolean = false) =
        Handoff.normalizeSession(buildJsonObject {
            put("Id", id)
            if (user != null) put("UserId", user)
            put("DeviceId", device); put("DeviceName", name); put("Client", "Jellycloud"); put("SupportsRemoteControl", control)
            if (type != null) putJsonObject("NowPlayingItem") { put("Id", itemId ?: "film-$id"); put("Name", "Film $id"); put("Type", type) } else put("NowPlayingItem", JsonNull)
            putJsonObject("PlayState") { put("PositionTicks", ticks); put("IsPaused", paused) }
            put("LastActivityDate", stamp(ago))
        })!!

    private val own = Handoff.Own("hier", "ich")
    private fun offers(list: List<Handoff.Session>) = Handoff.offers(list, own, now).map { it.id }

    // ---------- Welche Sitzung wird angeboten ----------

    @Test fun angebotenWirdAnderesGeraetDesEigenenKontos() = assertEquals(listOf("a"), offers(listOf(session("a"))))

    @Test fun diesesGeraetNicht() {
        assertEquals(emptyList<String>(), offers(listOf(session("a", device = "hier"))))
        assertEquals("thisDevice", Handoff.whyNot(session("a", device = "hier"), own, now))
    }

    @Test fun fremdeKontenNie() {
        assertEquals(emptyList<String>(), offers(listOf(session("a", user = "jemand"))))
        val nameless = session("b", user = null)
        assertNull(nameless.userId)
        assertEquals(emptyList<String>(), offers(listOf(nameless)))
        assertEquals("fehlt das Konto, gilt die Sitzung als fremd", "noAccount", Handoff.whyNot(nameless, own, now))
        assertEquals("otherAccount", Handoff.whyNot(session("a", user = "jemand"), own, now))
        assertEquals(listOf("b"), Handoff.ownAccount(listOf(session("a", user = "jemand"), session("b")), "ich").map { it.id })
        assertTrue("Kennungen ohne Bindestriche, ohne Gross/Klein", Handoff.sameId("ABC-def", "abcDEF"))
    }

    @Test fun nurVideo() = assertEquals(listOf("folge"), offers(listOf(session("ruht", type = null), session("musik", type = "Audio"), session("folge", type = "Episode"))))

    @Test fun nurSteuerbare() = assertEquals(emptyList<String>(), offers(listOf(session("a", control = false))))

    @Test fun nach90SekundenVergessen() = assertEquals(listOf("frisch"), offers(listOf(session("frisch", ago = 89), session("still", ago = 91))))

    @Test fun juengsteZuerst() =
        assertEquals(listOf("neu", "mittel", "alt"), offers(listOf(session("alt", device = "pad", ago = 30), session("neu", ago = 2), session("mittel", device = "mac", ago = 10))))

    // ---------- Uebernahme: Entscheidung nach dem frischen Lesen ----------

    @Test fun spieltNochUndNimmtStoppAn() {
        assertEquals(Step.Stop(session("a")), Handoff.takeoverStep(session("a"), listOf(session("b", device = "pad"), session("a")), own, now))
    }

    @Test fun sitzungFortOhneStopp() {
        assertEquals(Step.PlayLocally, Handoff.takeoverStep(session("a"), emptyList(), own, now))
        assertEquals(Step.PlayLocally, Handoff.takeoverStep(session("a"), listOf(session("a", type = null)), own, now))
    }

    @Test fun nichtAnhaltbarStartetNichts() {
        for (stuck in listOf(session("a", control = false), session("a", ago = 200), session("a", user = "jemand"))) {
            assertEquals(Step.Refuse("notStoppable", "Wohnzimmer Apple TV"), Handoff.takeoverStep(session("a"), listOf(stuck), own, now))
        }
    }

    @Test fun andererTitelStartetNichts() {
        val r = Handoff.takeoverStep(session("a"), listOf(session("a", type = "Episode", itemId = "naechste-folge")), own, now)
        assertEquals("otherItem", (r as Step.Refuse).reason)
    }

    // ---------- Wo es weitergeht ----------

    @Test fun genaueStelleGilt() = assertEquals(6_071_000_000, Handoff.startTicks(6_000_000_000, 5_900_000_000, 6_071_000_000))

    @Test fun ohneNeueStelleDieDerSitzung() {
        assertEquals(6_000_000_000, Handoff.startTicks(6_000_000_000, 5_900_000_000, null))
        assertEquals(6_000_000_000, Handoff.startTicks(6_000_000_000, 5_900_000_000, 5_900_000_000))
        assertEquals("eine alte gemerkte Stelle gilt nicht", 6_000_000_000, Handoff.startTicks(6_000_000_000, 6_050_000_000, 6_050_000_000))
    }

    @Test fun nullNaheAnfangUndEnde() {
        assertEquals(300_000_000, Handoff.startTicks(300_000_000, null, 0))
        assertEquals(6_000_000_000, Handoff.startTicks(6_000_000_000, 5_900_000_000, 0))
    }

    // ---------- Antworten des Servers ----------

    @Test fun zeitangaben() {
        val whole = Handoff.date("2026-11-14T20:45:04Z")
        assertNotNull(whole)
        assertEquals(whole, Handoff.date("2026-11-14T20:45:04.425658Z"))
        assertEquals(whole, Handoff.date("2026-11-14T20:45:04.3058Z"))
        assertEquals(whole, Handoff.date("2026-11-14T20:45:04.1234567+00:00"))
        assertEquals(whole, Handoff.date("2026-11-14T21:45:04+0100"))
        assertNull(Handoff.date("kein Datum"))
        assertNull(Handoff.date(null))
    }

    @Test fun sitzungDesEchtenServers() {
        val json = JellyJson.parseToJsonElement("""[
            {"PlayState":{"PositionTicks":310000000,"CanSeek":true,"IsPaused":false,"PlayMethod":"DirectPlay"},"Id":"abc123","UserId":"d3344cfd","UserName":"demo",
             "Client":"Jellycloud","LastActivityDate":"2026-11-14T20:45:04.425658Z","DeviceName":"Alex iPhone","DeviceId":"geraet-a",
             "NowPlayingItem":{"Name":"Folge 2","Id":"ep2","Type":"Episode","SeriesName":"Harbor Lights","IndexNumber":2,"ParentIndexNumber":1,"RunTimeTicks":26000000000},
             "SupportsMediaControl":true,"SupportsRemoteControl":true},
            {"Id":"ohne","DeviceId":"x","LastActivityDate":"2026-11-14T18:20:47.542712Z","SupportsRemoteControl":false},
            {"UserId":"ich"}, {"Id":7}
        ]""")
        val sessions = Handoff.sessionsOf(json)
        assertEquals("unlesbare fallen einzeln weg", listOf("abc123", "ohne"), sessions.map { it.id })
        val first = sessions[0]
        assertTrue(first.userId == "d3344cfd" && first.deviceId == "geraet-a" && first.supportsRemoteControl)
        assertEquals(31, first.positionTicks / Handoff.TICKS_PER_SECOND)
        // Staffel und Folge wie auf den Karten und im Player, in jeder Sprache (Apple Build 115.8; bis 1.2.64 deutsch „S1 · F2“)
        assertEquals("Harbor Lights · S1 · E2", Handoff.titleLine(first))
        assertEquals(Handoff.DeviceKind.PHONE, Handoff.deviceKind(first))
        assertNotNull(first.lastActivity)
        assertNull(sessions[1].nowPlaying)
    }

    @Test fun artDesGeraets() {
        assertEquals(Handoff.DeviceKind.TV, Handoff.deviceKind(session("a", name = "Wohnzimmer Apple TV")))
        assertEquals(Handoff.DeviceKind.TABLET, Handoff.deviceKind(session("a", name = "iPad Air")))
        assertEquals(Handoff.DeviceKind.COMPUTER, Handoff.deviceKind(session("a", name = "MacBook Pro")))
        assertEquals(Handoff.DeviceKind.UNKNOWN, Handoff.deviceKind(session("a", name = "Schlafzimmer")))
    }

    /** Seit Apple Build 110 bzw. 1.2.45 nennt Jellycloud die Plattform im Namen der App; sie gilt vor einem frei gewaehlten Geraetenamen. */
    @Test fun artDesGeraetsAusDemNamenDerApp() {
        fun kind(client: String) = Handoff.deviceKind(session("a", name = "Wohnzimmer")!!.copy(client = client))
        assertEquals(Handoff.DeviceKind.TV, kind("Jellycloud tvOS"))
        assertEquals(Handoff.DeviceKind.TABLET, kind("Jellycloud iPadOS"))
        assertEquals(Handoff.DeviceKind.COMPUTER, kind("Jellycloud macOS"))
        assertEquals(Handoff.DeviceKind.PHONE, kind("Jellycloud iOS"))
        assertEquals(Handoff.DeviceKind.COMPUTER, kind("Jellycloud Windows"))
        assertEquals(Handoff.DeviceKind.PHONE, kind("Jellycloud Android"))
        assertEquals(Handoff.DeviceKind.TV, kind("Jellycloud Android TV"))
        assertEquals(Handoff.DeviceKind.COMPUTER, kind("Jellycloud Web"))
        assertEquals(Handoff.DeviceKind.UNKNOWN, kind("Jellyfin Media Player"))
    }

    // ---------- Ablauf der Uebernahme ----------

    /** Gestellter Server: Eintrag (gemerkte Stelle vor/nach dem Stopp), frische Sitzungen, Stopp; schreibt die Reihenfolge mit. */
    private inner class Stage(
        val before: Long? = 5_900_000_000, val after: Long? = 6_071_000_000, val fresh: () -> List<Handoff.Session> = { listOf(session("a")) },
        val item: (suspend (String) -> JellyfinClient.HandoffItem)? = null, val stopFails: Boolean = false, val wanted: (List<String>) -> Boolean = { true },
    ) {
        val calls = mutableListOf<String>()
        private var stopped = 0L
        private var clock = now
        suspend fun run() = Handoff.takeOver(
            session("a"), own,
            item = { id, timeout ->
                calls += "item $timeout"
                item?.invoke(id) ?: JellyfinClient.HandoffItem(if (stopped != 0L) after else before, true)
            },
            sessions = { calls += "sessions"; fresh() },
            stop = { id -> calls += "stop $id"; if (stopFails) throw JellyfinError("HTTP 500", 500); stopped = clock },
            stillWanted = { wanted(calls) },
            sleep = { ms -> clock += ms },
            now = { clock },
        )
    }

    @Test fun ablaufPruefenLesenStoppStelle() = runTest {
        val s = Stage()
        assertEquals(Result.Play("film-a", 6_071_000_000), s.run())
        assertEquals("erst pruefen, dass hier etwas anlaufen kann, dann anhalten", listOf("item ${Handoff.TIMEOUT_MS}", "sessions", "stop a"), s.calls.take(3))
        assertTrue("die naechste Lesung bringt die neue Stelle", s.calls.size == 4 && s.calls[3].startsWith("item "))
    }

    @Test fun ohneNeueStelleNach15SekundenDieDerSitzung() = runTest {
        val s = Stage(after = 5_900_000_000)
        assertEquals(6_000_000_000, (s.run() as Result.Play).startTicks)
        val polls = s.calls.drop(3).filter { it.startsWith("item ") }
        assertEquals(Handoff.POSITION_WAIT_MS / Handoff.POSITION_STEP_MS, polls.size.toLong())
        assertTrue("Zeitgrenze je Anfrage hoechstens 1,5 s", polls.all { it.split(" ")[1].toLong() <= Handoff.POSITION_WAIT_MS })
    }

    @Test fun fehlerVorDemStoppQuelleLaeuftWeiter() = runTest {
        val cases = listOf(
            Stage(item = { throw JellyfinError("HTTP 404", 404) }) to "notAvailable",
            Stage(item = { throw JellyfinError("Netzwerkfehler", 0, code = JellyfinError.Code.OFFLINE) }) to "offline",
            Stage(item = { JellyfinClient.HandoffItem(null, false) }) to "notPlayable",
            Stage(fresh = { throw IllegalStateException("weg") }) to "offline",
            Stage(fresh = { listOf(session("a", itemId = "anderer-film")) }) to "otherItem",
            Stage(fresh = { listOf(session("a", control = false)) }) to "notStoppable",
        )
        for ((stage, reason) in cases) {
            val r = stage.run()
            assertEquals(reason, reason, (r as Result.Fail).reason)
            assertFalse("$reason: kein Stopp", stage.calls.any { it.startsWith("stop") })
        }
    }

    @Test fun stoppScheitertStartetNichts() = runTest {
        assertEquals(Result.Fail("stopFailed", "Wohnzimmer Apple TV"), Stage(stopFails = true).run())
    }

    @Test fun sitzungInzwischenFort() = runTest {
        val s = Stage(fresh = { emptyList() })
        assertEquals(Result.Play("film-a", null), s.run())
        assertFalse(s.calls.any { it.startsWith("stop") })
    }

    @Test fun nachJedemWartenGeprueft() = runTest {
        var s = Stage(wanted = { it.isEmpty() })
        assertEquals(Result.Abort, s.run())
        assertEquals("endet sofort", listOf("item ${Handoff.TIMEOUT_MS}"), s.calls)
        s = Stage(wanted = { "sessions" !in it })
        assertEquals(Result.Abort, s.run())
        assertFalse(s.calls.any { it.startsWith("stop") })
        s = Stage(wanted = { calls -> calls.none { it.startsWith("stop") } })
        assertEquals(Result.Abort, s.run())
        assertEquals("angehalten, danach nichts mehr gelesen", "stop a", s.calls.last())
    }

    // ---------- Laeuft gerade und Fernbedienung ----------

    @Test fun laeuftGerade() {
        val list = listOf(
            session("alt", ago = 900), session("frisch", ago = 2, user = "lena", device = "lena-tv", control = false), session("hier", device = "mein-pc"),
            session("leer", type = null), session("weg", ago = 961), session("musik", type = "Audio", device = "box"),
        )
        assertEquals("fremdes Konto, Musik, 15 Minuten alt: dabei; dieses Geraet, ohne Eintrag, zu alt: nicht", listOf("frisch", "musik", "alt"),
            Handoff.streams(list, "mein-pc", now).map { it.id })
    }

    @Test fun nieplayPause() {
        assertEquals("Pause", Handoff.toggleCommand(false))
        assertEquals("Unpause", Handoff.toggleCommand(true))
    }

    @Test fun erwarteterStandHoechstens12Sekunden() {
        val s = session("a")
        val exp = Handoff.Expected("a", true, now)
        assertEquals("Server meldet noch \"laeuft\"", true to exp, Handoff.shownPaused(s, exp, now + 5000))
        assertEquals("eingetroffen", true to null, Handoff.shownPaused(session("a", paused = true), exp, now + 6000))
        assertEquals("nach 12 s allein der Server", false to null, Handoff.shownPaused(s, exp, now + Handoff.EXPECT_MS))
        val other = exp.copy(sessionId = "b")
        assertEquals(false to other, Handoff.shownPaused(s, other, now))
        assertEquals(false to null, Handoff.shownPaused(s, null, now))
    }

    @Test fun stelleInDerAnzeige() {
        val base = session("a", ticks = 600 * Handoff.TICKS_PER_SECOND, ago = 0)
        val s = base.copy(nowPlaying = base.nowPlaying!!.copy(runTimeTicks = 610 * Handoff.TICKS_PER_SECOND))
        assertEquals(605 * Handoff.TICKS_PER_SECOND, Handoff.livePositionTicks(s, now = now + 5000))
        assertEquals("nie ueber die Laenge", 610 * Handoff.TICKS_PER_SECOND, Handoff.livePositionTicks(s, now = now + 60000))
        val long = s.copy(nowPlaying = s.nowPlaying!!.copy(runTimeTicks = 7200 * Handoff.TICKS_PER_SECOND))
        assertEquals("hoechstens 12 s", 612 * Handoff.TICKS_PER_SECOND, Handoff.livePositionTicks(long, now = now + 60000))
        assertEquals("pausiert", 600 * Handoff.TICKS_PER_SECOND, Handoff.livePositionTicks(long, paused = true, now = now + 60000))
        assertEquals("14:51", Handoff.clock(891 * Handoff.TICKS_PER_SECOND))
        assertEquals("1:02:05", Handoff.clock(3725 * Handoff.TICKS_PER_SECOND))
        assertEquals("10:05 / 10:10", Handoff.position(s, false, now + 5000).first)
    }

    /** "Serie" und "S1 · E3 · Name" wie die Karten, Film nur der Titel; was fehlt, entfaellt samt Trennzeichen. */
    @Test fun titelUndFolge() {
        val ep = Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"x","NowPlayingItem":{"Id":"e","Type":"Episode","Name":"Pilot","SeriesName":"Harbor","ParentIndexNumber":1,"IndexNumber":3}}"""))
        assertEquals("Harbor" to "S1 · E3 · Pilot", Handoff.itemLines(ep))
        assertEquals("Film f" to null, Handoff.itemLines(session("f")))
        val noSeason = Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"y","NowPlayingItem":{"Id":"e","Type":"Episode","Name":"Pilot","SeriesName":"Harbor","IndexNumber":3}}"""))
        assertEquals("Harbor" to "E3 · Pilot", Handoff.itemLines(noSeason))
        assertEquals("Harbor · E3", Handoff.titleLine(noSeason))
        val bare = Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"z","NowPlayingItem":{"Id":"e","Type":"Episode","SeriesName":"Harbor"}}"""))
        assertEquals("Harbor" to null, Handoff.itemLines(bare))
        assertEquals("Harbor", Handoff.titleLine(bare))
    }

    @Test fun bildfelderNurKennungen() {
        val s = Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"x","UserName":"lena","NowPlayingItem":{"Id":"e1","Type":"Episode","RunTimeTicks":123,
            "ImageTags":{"Primary":"abc","bö se":"x"},"ParentBackdropItemId":"ser","ParentBackdropImageTags":["t1","<script>"],"Overview":"lang"}}"""))!!
        assertEquals("lena", s.userName)
        assertEquals(123, s.nowPlaying!!.runTimeTicks)
        val art = s.nowPlaying!!.art!!
        assertEquals("abc", art.imageTags?.primary)
        assertEquals(listOf("t1"), art.parentBackdropImageTags)
        assertEquals("e1", art.id)
        assertNull("kein Text ausser Kennungen", art.overview)
    }

    // ---------- Bild und Titel oeffnen den Titel (Apple 116.3/116.4) ----------

    private fun playing(item: String) = Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"s","NowPlayingItem":$item}"""))!!

    /** Apple `sessionOpensSeriesForEpisodes`: eine Folge oeffnet ihre Serie, ein Film sich selbst; ohne Serie die Folge. */
    @Test fun sitzungOeffnetSerieBeiFolgen() {
        assertEquals("ser1", Handoff.titleId(playing("""{"Id":"ep1","Type":"Episode","SeriesId":"ser1"}""")))
        assertEquals("mov1", Handoff.titleId(playing("""{"Id":"mov1","Type":"Movie","SeriesId":"ser1"}""")))
        // Gegenprobe: eine Folge ohne Serie (Einzelaufnahme) oeffnet sich selbst; ohne laufenden Eintrag nichts
        assertEquals("ep2", Handoff.titleId(playing("""{"Id":"ep2","Type":"Episode"}""")))
        assertNull(Handoff.titleId(Handoff.normalizeSession(JellyJson.parseToJsonElement("""{"Id":"s"}"""))))
        assertNull(Handoff.titleId(null))
    }

    /** Apple `thumbOfTheTitle`: Film = eigene Miniaturansicht, Folge = die der Serie (nie das Standbild der Folge); ohne: null (dann das bisherige Bild). */
    @Test fun miniaturansichtDesTitels() {
        val movie = playing("""{"Id":"mov1","Type":"Movie","ImageTags":{"Primary":"p1","Thumb":"t1"}}""").nowPlaying!!.art
        assertEquals(Handoff.ImageRef("mov1", "t1"), Handoff.titleThumb(movie))
        val episode = playing("""{"Id":"ep1","Type":"Episode","SeriesId":"ser1","ParentThumbItemId":"ser1","ParentThumbImageTag":"pt","SeriesThumbImageTag":"st",
            "ImageTags":{"Primary":"p1","Thumb":"eigen"}}""").nowPlaying!!.art
        assertEquals(Handoff.ImageRef("ser1", "pt"), Handoff.titleThumb(episode))
        // Ohne ParentThumb: die Miniaturansicht der Serie ueber SeriesId und SeriesThumbImageTag
        val seriesOnly = playing("""{"Id":"ep1","Type":"Episode","SeriesId":"ser1","SeriesThumbImageTag":"st","ImageTags":{"Thumb":"eigen"}}""").nowPlaying!!.art
        assertEquals(Handoff.ImageRef("ser1", "st"), Handoff.titleThumb(seriesOnly))
        // Gegenprobe: eine Folge mit eigenem Thumb, aber ohne den der Serie, bekommt keine Miniaturansicht (bleibt beim Standbild)
        assertNull(Handoff.titleThumb(playing("""{"Id":"ep1","Type":"Episode","SeriesId":"ser1","ImageTags":{"Thumb":"eigen"}}""").nowPlaying!!.art))
        // Film ohne eigenes, mit dem der Sammlung (ParentThumb): das
        assertEquals(Handoff.ImageRef("box1", "bt"), Handoff.titleThumb(playing("""{"Id":"mov2","Type":"Movie","ParentThumbItemId":"box1","ParentThumbImageTag":"bt"}""").nowPlaying!!.art))
        assertNull(Handoff.titleThumb(playing("""{"Id":"mov3","Type":"Movie","ImageTags":{"Primary":"p"}}""").nowPlaying!!.art))
        assertNull(Handoff.titleThumb(null))

        // Die Adresse: Thumb der Serie; ohne Miniaturansicht wie bis 1.2.70 das Standbild der Folge bzw. der Hintergrund des Films
        val artwork = Artwork("http://jf.test")
        assertTrue(artwork.titleThumb(episode!!)!!.url.startsWith("http://jf.test/Items/ser1/Images/Thumb?"))
        val plainEpisode = playing("""{"Id":"ep9","Type":"Episode","SeriesId":"ser1","ImageTags":{"Primary":"p9"}}""").nowPlaying!!.art!!
        assertTrue(artwork.titleThumb(plainEpisode)!!.url.startsWith("http://jf.test/Items/ep9/Images/Primary?"))
        val plainMovie = playing("""{"Id":"mov4","Type":"Movie","BackdropImageTags":["b4"]}""").nowPlaying!!.art!!
        assertTrue(artwork.titleThumb(plainMovie)!!.url.startsWith("http://jf.test/Items/mov4/Images/Backdrop?"))
    }
}
