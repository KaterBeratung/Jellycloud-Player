package dev.jellycloud.player.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wie TrackWishTests der Apple-App (Build 149); dieselben Faelle wie test/track-wish.test.js. */
class TrackWishTest {
    private fun audio(
        index: Int, language: String?, title: String? = null, channels: Int = 6, codec: String = "ac3", default: Boolean = false, forced: Boolean = false,
    ) = MediaStream(index = index, type = "Audio", language = language, title = title, channels = channels, codec = codec, isDefault = default, isForced = forced)

    private fun sub(index: Int, language: String?, title: String? = null, forced: Boolean = false, impaired: Boolean = false) =
        MediaStream(index = index, type = "Subtitle", language = language, title = title, isForced = forced, isHearingImpaired = impaired)

    private fun ger(index: Int) = audio(index, "ger")
    private fun eng(index: Int) = audio(index, "eng")
    private fun fre(index: Int) = audio(index, "fre")
    private fun gerSub(index: Int) = sub(index, "ger")
    private fun engSub(index: Int) = sub(index, "eng")
    private fun freSub(index: Int) = sub(index, "fre")

    /** Eine Datei und was der Server als Vorgabe nennt: der Ton, die Untertitel (-1: keine). */
    private fun file(streams: List<MediaStream>, audio: Int, subtitle: Int = -1) =
        MediaSource(mediaStreams = streams, defaultAudioStreamIndex = audio, defaultSubtitleStreamIndex = subtitle)

    private fun how(audio: String? = null, mode: String? = null, subtitles: String? = null, outChannels: Int? = null) =
        TrackWish.How(Media.StreamPrefs(audio, mode, subtitles), "de", outChannels)

    private val server = how()
    private val stereoOut = how(outChannels = 2)
    private val ran = BaseItem(id = "a", type = "Movie", userData = UserData(lastPlayedDate = "2026-12-24T20:00:00Z"))

    private class Step(val source: MediaSource, val audio: Int?, val subtitle: Int?, val isVersion: Boolean)

    /** Der naechste Titel (Folge, Teil) oder eine andere Fassung desselben; `audio`, `subtitle`: was dort gewaehlt wird, nachdem er angelaufen ist. */
    private fun next(source: MediaSource, audio: Int? = null, subtitle: Int? = null) = Step(source, audio, subtitle, false)
    private fun version(source: MediaSource, audio: Int? = null, subtitle: Int? = null) = Step(source, audio, subtitle, true)

    /** Spielt alles der Reihe nach. Ergebnis: je Titel Ton und Untertitel, womit er anlief (vor der Wahl darin). */
    private fun watch(how: TrackWish.How, vararg steps: Step): List<Pair<Int?, Int>> {
        var before: Step? = null
        var made = TrackWish.Choice()
        return steps.map { step ->
            val last = before
            val choice = when {
                last == null -> made
                step.isVersion -> TrackWish.forVersion("v", ran, last.source, made, how)
                else -> TrackWish.Choice(wish = TrackWish.forNextTitle(last.source, made, how))
            }
            before = step
            made = choice.copy(audioIndex = step.audio, subtitleIndex = step.subtitle)
            TrackWish.tracks(step.source, choice, how).let { it.audioIndex to it.subtitleIndex }
        }
    }

    private fun audios(how: TrackWish.How, vararg steps: Step) = watch(how, *steps).map { it.first }
    private fun subs(how: TrackWish.How, vararg steps: Step) = watch(how, *steps).map { it.second }

    private val both = listOf(ger(1), eng(2))
    private val plain = file(listOf(ger(1)), 1)
    private val engOnly = file(listOf(eng(1)), 1)

    @Test fun ohneWunschGeltenDieEinstellungenUndVerlangteNummernGehenVor() {
        val source = file(listOf(ger(1), eng(2), gerSub(3)), 1, 3)
        assertEquals(Media.StreamChoice(1, 3), TrackWish.tracks(source, null, server))
        assertEquals(Media.StreamChoice(2, -1), TrackWish.tracks(source, TrackWish.Choice(audioIndex = 2, subtitleIndex = -1), server))
        assertEquals("ohne Spuren", Media.StreamChoice(null, -1), TrackWish.tracks(MediaSource(), null, server))
    }

    /** Eine Nummer, die es in der Fassung nicht gibt (auf dem Server liegt inzwischen eine andere Datei), hat dort niemand verlangt. */
    @Test fun eineNummerDieEsNichtGibtIstKeineWahl() {
        val source = file(listOf(ger(1), eng(2), gerSub(3)), 1, 3)
        val gone = TrackWish.Choice(audioIndex = 7, subtitleIndex = 8)
        assertEquals(Media.StreamChoice(1, 3), TrackWish.tracks(source, gone, server))
        assertEquals("ein Untertitel ist kein Ton", Media.StreamChoice(1, 3), TrackWish.tracks(source, TrackWish.Choice(audioIndex = 3, subtitleIndex = 2), server))
        val wish = TrackWish.forNextTitle(file(both, 1), TrackWish.Choice(audioIndex = 2), server)
        assertEquals("dann gilt der Wunsch", 2, TrackWish.tracks(source, gone.copy(wish = wish), server).audioIndex)
        val next = TrackWish.forNextTitle(source, gone, server)
        assertEquals("und sie geht nicht als Wahl weiter", listOf(false, false), listOf(next.audio.picked, next.subtitle.picked))
        // Nummern einer Fassung, die es nicht mehr gibt, meinen in einer anderen etwas anderes
        val other = source.copy(id = "neu")
        assertEquals(Media.StreamChoice(1, 3), TrackWish.tracks(other, TrackWish.Choice("alt", audioIndex = 2, subtitleIndex = -1), server))
        assertEquals(Media.StreamChoice(2, -1), TrackWish.tracks(other, TrackWish.Choice("neu", audioIndex = 2, subtitleIndex = -1), server))
    }

    /** Ein Konto, das nicht umwandeln lassen darf: Ton und Bilduntertitel aus Dateien neben dem Film zaehlen nicht, Untertitel als Text schon. */
    @Test fun ohneUmwandelnZaehltNurWasOhneLaeuft() {
        fun beside(track: MediaStream, text: Boolean? = null) = track.copy(isExternal = true, isTextSubtitleStream = text)
        val source = file(listOf(beside(gerSub(0), true), beside(gerSub(1), false), beside(fre(2)), eng(3), audio(4, "ger", default = true), engSub(5)), 2, 1)
        assertEquals("sonst gilt die Vorgabe des Servers", Media.StreamChoice(2, 1), TrackWish.tracks(source, null, server))
        val direct = TrackWish.playable(source)
        assertEquals("hier der Ton, den die Datei vorgibt", Media.StreamChoice(4, -1), TrackWish.tracks(direct, null, server))
        assertEquals(Media.StreamChoice(4, 0), TrackWish.tracks(direct, null, how("fr", "always", "de")))
        assertEquals("auch verlangt nicht", Media.StreamChoice(4, -1), TrackWish.tracks(direct, TrackWish.Choice(audioIndex = 2, subtitleIndex = 1), server))
        assertEquals(Media.StreamChoice(3, 0), TrackWish.tracks(direct, TrackWish.Choice(audioIndex = 3, subtitleIndex = 0), server))
        assertNull("sonst hat er keinen Ton", TrackWish.tracks(TrackWish.playable(file(listOf(beside(fre(0))), 0)), null, server).audioIndex)
        assertSame("nichts wegzulassen", plain, TrackWish.playable(plain))
        // Franzoesisch stand davor nicht zur Wahl: Deutsch lief nur aus Mangel, und die Einstellungen entscheiden wieder
        assertEquals(listOf(4, 1), audios(server, next(direct), next(file(listOf(fre(1), ger(2)), 1))))
    }

    @Test fun eineWahlGiltNachDerSpracheNichtNachDerNummer() {
        val other = file(listOf(eng(1), fre(2), audio(3, "deu")), 3)
        assertEquals(listOf(1, 1), audios(server, next(file(both, 1), audio = 2), next(other)))
        assertEquals("ohne Wahl entscheidet der Server", listOf(1, 3), audios(server, next(file(both, 1)), next(other)))
        assertEquals("auch neben einer neuen Sprache", listOf(1, 2), audios(server, next(file(listOf(eng(1), fre(2)), 1), audio = 2), next(file(listOf(ger(1), fre(2)), 1))))
        assertEquals("eine Spur ohne Angabe ist nicht die englische", listOf(1, 1), audios(server, next(file(both, 1), audio = 2), next(file(listOf(ger(1), audio(2, "und")), 1))))
        assertEquals("\"erzwungen\" gibt es nur bei Untertiteln", listOf(1, 2), audios(server, next(file(both, 1), audio = 2), next(file(listOf(ger(1), audio(2, "eng", forced = true)), 1))))
    }

    @Test fun wasOhnehinLiefIstKeineNeueWahlUndDieAlteBleibtEine() {
        assertEquals(listOf(1, 1), audios(server, next(engOnly, audio = 1), next(file(both, 1))))
        assertEquals(listOf(1, 2, 2), audios(server, next(file(both, 1), audio = 2), next(file(both, 1), audio = 2), next(file(both + fre(3), 3))))
    }

    @Test fun fehltDieSpracheGeltenDortDieEinstellungenDanachWiederDieWahl() {
        val chosen = next(file(both, 1), audio = 2)
        assertEquals(listOf(1, 1, 2), audios(server, chosen, next(plain), next(file(both, 1))))
        assertEquals(listOf(1, 1, 2), audios(server, chosen, next(engOnly), next(file(both, 1))))
        assertEquals("zurueckgestellt", listOf(1, 2, 1), audios(server, chosen, next(file(both, 1), audio = 1), next(file(both, 1))))
    }

    @Test fun wasDerServerSichGemerktHatGehtWeiterWennBeidesZurWahlStand() {
        assertEquals(listOf(2, 2), audios(server, next(file(both, 2)), next(file(both, 1))))
        assertEquals("Englisch lief nur, weil es kein Deutsch gab", listOf(1, 1), audios(server, next(file(listOf(eng(1), fre(2)), 1)), next(file(both, 1))))
        // Es zaehlt immer der Titel direkt davor, sobald er mehr sagt als der vorige
        assertEquals(listOf(1, 2, 2), audios(server, next(engOnly), next(file(both, 2)), next(file(both, 1))))
        assertEquals(listOf(1, 1, 1), audios(server, next(engOnly), next(file(both, 1)), next(file(both, 2))))
    }

    @Test fun kommentarUndAudiodeskriptionSindEineAndereArt() {
        val first = file(both + audio(3, "eng", "Director's Commentary", channels = 2), 1)
        val second = file(listOf(ger(1), audio(2, "eng", "Commentary", channels = 2), eng(3), audio(4, "eng", "Audiodeskription")), 1)
        assertEquals(listOf(1, 3), audios(server, next(first, audio = 2), next(second)))
        assertEquals(listOf(1, 2), audios(server, next(first, audio = 3), next(second)))
        assertEquals(listOf(1, 1), audios(server, next(first, audio = 2), next(file(listOf(ger(1), audio(2, "eng", "Audio Description")), 1))))
    }

    @Test fun unterMehrerenZaehltDerErsteUnterschied() {
        fun pick(wanted: MediaStream, vararg offered: MediaStream): Int? {
            val first = file(listOf(ger(1), audio(2, "eng", "Early Mix", channels = 1, codec = "mp3"), wanted), 1)
            return audios(server, next(first, audio = 3), next(file(listOf(ger(1)) + offered, 1)))[1]
        }
        assertEquals("Name", 2, pick(audio(3, "eng", "Theater Mix"), audio(2, "eng", "Theater Mix", channels = 2), audio(3, "eng", "Home Mix")))
        assertEquals("Kanaele", 2, pick(audio(3, "eng", channels = 2), audio(2, "eng", channels = 2, codec = "aac"), eng(3)))
        assertEquals("Mehrkanal vor Codec", 2, pick(audio(3, "eng", channels = 8, codec = "aac"), eng(2), audio(3, "eng", channels = 2, codec = "aac")))
        assertEquals("Codec", 2, pick(audio(3, "eng", codec = "dts"), audio(2, "eng", codec = "DTS"), eng(3)))
        assertEquals("Kanaele vor Stelle", 2, pick(audio(3, "eng", channels = 8), audio(2, "eng", channels = 8), eng(3)))
        assertEquals("Vorgabe der Datei", 4, pick(eng(3), eng(2), fre(3), audio(4, "eng", default = true)))
        val same = file(listOf(ger(1), eng(2), eng(3)), 1)
        assertEquals("Stelle", listOf(1, 3), audios(server, next(same, audio = 3), next(same)))
    }

    @Test fun warDieSpurDieEinzigeSpieltDieHauptspurNichtDieBegleitspur() {
        val small = file(listOf(eng(1), audio(2, "ger", "Dolby Digital 5.1")), 1)
        fun large(default: Boolean) = file(
            listOf(audio(1, "eng", channels = 8, codec = "truehd"), audio(2, "ger", "DTS-HD MA 5.1", codec = "dts"), audio(3, "ger", "Dolby Digital 5.1", default = default)), 1,
        )
        assertEquals(listOf(1, 2), audios(server, next(small, audio = 2), next(large(false))))
        assertEquals("die Vorgabe der Datei geht vor", listOf(1, 3), audios(server, next(small, audio = 2), next(large(true))))
    }

    @Test fun eineSpurOhneSprachangabeErkenntManAmNamenOhneNamenAnIhrerStelle() {
        val first = file(listOf(ger(1), audio(2, "und", "Original"), audio(3, null, "Isolated Score")), 1)
        val second = file(listOf(ger(1), audio(2, null, "Isolated Score"), audio(3, null, "original ")), 1)
        assertEquals(listOf(1, 3), audios(server, next(first, audio = 2), next(second)))
        assertEquals(listOf(1, 2), audios(server, next(first, audio = 3), next(second)))
        assertEquals("die neue Datei nennt die Sprache", listOf(1, 2), audios(server, next(first, audio = 2), next(file(listOf(ger(1), audio(2, "eng", "Original")), 1))))

        val nameless = file(listOf(audio(1, "und"), audio(2, "und")), 1)
        val renamed = listOf(audio(1, "und", "Track 1"), audio(2, "und", "Track 2"))
        val chosen = next(nameless, audio = 2)
        assertEquals(listOf(1, 2), audios(server, chosen, next(nameless)))
        assertEquals(listOf(1, 2), audios(server, chosen, next(file(renamed, 1))))
        assertEquals("an der Stelle steht jetzt Englisch", listOf(1, 1), audios(server, chosen, next(file(both, 1))))
        assertEquals("an der Stelle steht jetzt ein Kommentar", listOf(1, 1), audios(server, chosen, next(file(listOf(renamed[0], audio(2, "und", "Commentary")), 1))))
        assertEquals("bei einer anderen Zahl von Spuren sagt die Stelle nichts", listOf(1, 1), audios(server, chosen, next(file(renamed + audio(3, "und", "Track 3"), 1))))
    }

    @Test fun gemerkteSpurenUnterMehrerenDerselbenSpracheGehenWeiter() {
        val signs = listOf(ger(1), sub(2, "eng", "Signs & Songs"), sub(3, "eng", "Full"))
        assertEquals(listOf(3, 3), subs(server, next(file(signs, 1, 3)), next(file(signs, 1, 2))))
        val impaired = listOf(ger(1), gerSub(2), sub(3, "ger", impaired = true))
        assertEquals(listOf(3, 3), subs(server, next(file(impaired, 1, 3)), next(file(impaired, 1, 2))))
        val turned = file(listOf(ger(1), sub(2, "ger", impaired = true), gerSub(3)), 1, 3)
        assertEquals("fuer Hoergeschaedigte vor der Stelle", listOf(3, 2), subs(server, next(file(impaired, 1, 3)), next(turned)))
        fun dubs(server: Int, marked: Int? = null) =
            file(listOf(audio(1, "ger", "Kinofassung", default = marked == 1), audio(2, "ger", "Neusynchronisation", default = marked == 2)), server)
        assertEquals(listOf(2, 2), audios(server, next(dubs(2)), next(dubs(1))))
        assertEquals("stand davor nur eine zur Wahl, sagt sie nichts", listOf(1, 2), audios(server, next(plain), next(dubs(2))))
        assertEquals("eine feste Einstellung entscheidet in jeder Folge neu", listOf(2, 1), audios(how("de"), next(dubs(1, marked = 2)), next(dubs(1, marked = 1))))
    }

    @Test fun untertitelAusIstAuchEineWahlUndFehlendeVolleErsetzenDieErzwungenen() {
        val full = file(listOf(ger(1), gerSub(2)), 1, 2)
        assertEquals(listOf(2, -1), subs(server, next(full, subtitle = -1), next(full)))
        val english = next(file(listOf(ger(1), eng(2), gerSub(3), engSub(4)), 1, 3), subtitle = 4)
        assertEquals(listOf(3, 3), subs(server, english, next(file(listOf(ger(1), sub(2, "ger", forced = true), sub(3, "eng", forced = true)), 1, 2))))
        assertEquals("gar keine in dieser Sprache: die Einstellungen", listOf(3, 2), subs(server, english, next(full)))
        val forced = file(listOf(ger(1), gerSub(2), sub(3, "ger", forced = true)), 1, 2)
        assertEquals("ohne erzwungene keine", listOf(2, -1), subs(server, next(forced, subtitle = 3), next(full)))
        fun nameless(third: MediaStream) = file(listOf(ger(1), gerSub(2), third), 1, 2)
        assertEquals("ohne Sprachangabe sind die erzwungenen nicht dieselben", listOf(2, 2),
            subs(server, next(nameless(sub(3, "und", "Full")), subtitle = 3), next(nameless(sub(3, "und", forced = true)))))
    }

    @Test fun untertitelDieEsNurEinmalGabErkenntManAmNamen() {
        val second = file(listOf(ger(1), sub(2, "eng", "Signs & Songs"), sub(3, "eng", "Full")), 1)
        assertEquals(listOf(-1, 3), subs(server, next(file(listOf(ger(1), sub(2, "eng", "Full")), 1), subtitle = 2), next(second)))
    }

    @Test fun untertitelDieNiemandGewaehltHatWartenMitIhremTon() {
        val all = listOf(ger(1), eng(2), engSub(3))
        fun played(gap: MediaSource) = watch(server, next(file(all, 2, 3)), next(gap), next(file(all, 1)))
        assertEquals(listOf(2 to 3, 1 to -1, 2 to 3), played(plain))
        assertEquals("die Untertitel gab es, den Ton nicht", 2 to 3, played(file(listOf(ger(1), engSub(2)), 1)).last())
        assertEquals("den Ton gab es, die Untertitel nicht", 2 to 3, played(engOnly).last())
        // Waehlt man in der Folge ohne diesen Ton einen anderen, gilt, was dazu lief
        val french = listOf(ger(1), fre(2), engSub(3))
        assertEquals(2 to -1, watch(server, next(file(all, 2, 3)), next(file(french, 1), audio = 2), next(file(french, 1, 3))).last())
    }

    @Test fun eineFolgeDieNichtsNeuesSagtAendertNichts() {
        val full = listOf(ger(1), gerSub(2))
        assertEquals(listOf(-1, -1, -1), subs(server, next(file(full, 1)), next(plain), next(file(full, 1, 2))))
        val impaired = listOf(ger(1), gerSub(2), sub(3, "ger", impaired = true))
        assertEquals(listOf(3, 2, 3), subs(server, next(file(impaired, 1, 3)), next(file(full, 1, 2)), next(file(impaired, 1, 2))))
    }

    @Test fun festeEinstellungenEntscheidenInJederFolgeNeuGewaehltesGiltTrotzdem() {
        fun left(audio: String?, mode: String?) = Media.StreamPrefs(audio, mode).let { it.audioByServer to it.subtitleByServer }
        assertEquals(true to true, left(null, null))
        assertEquals(true to true, left("server", "server"))
        assertEquals(false to false, left("de", "smart"))
        assertEquals(true to false, left(null, "off"))

        val always = how("de", "always", "de")
        val all = listOf(eng(1), ger(2), engSub(3), gerSub(4))
        val foreign = file(listOf(eng(1), engSub(2)), 1)
        assertEquals("Englisch lief nur, weil es kein Deutsch gab", listOf(1 to -1, 2 to 4), watch(always, next(foreign), next(file(all, 1))))
        assertEquals(listOf(2 to 4, 1 to 3, 1 to 2), watch(always, next(file(all, 1), audio = 1, subtitle = 3), next(file(all, 1)), next(foreign)))
        assertEquals(listOf(2 to 4, 2 to 3, 2 to 3), watch(always, next(file(all, 1), subtitle = 3), next(file(all + freSub(5), 1)), next(file(all, 1))))
        assertEquals(listOf(2 to 4, 2 to -1), watch(always, next(file(all, 1), subtitle = -1), next(file(all, 1))))
    }

    @Test fun intelligentRichtetSichNachDemTonDerSpielt() {
        val smart = how(mode = "smart", subtitles = "de")
        fun withSubs(server: Int) = file(both + gerSub(3), server)
        fun without(server: Int) = file(both, server)
        assertEquals(2 to 3, watch(smart, next(without(1), audio = 2), next(withSubs(1))).last())
        assertEquals(1 to -1, watch(smart, next(without(2), audio = 1), next(withSubs(2))).last())
        assertEquals(2 to 3, watch(smart, next(withSubs(1), audio = 2), next(withSubs(1))).last())
        assertEquals(1 to -1, watch(smart, next(withSubs(2), audio = 1), next(withSubs(2))).last())
    }

    @Test fun mehrkanalOderStereoHaengtAnDerAusgabeNichtAmTitelDavor() {
        val pair = listOf(ger(1), audio(2, "ger", channels = 2))
        assertEquals(listOf(2, 1), audios(server, next(file(pair, 2)), next(file(pair, 1))))
        assertEquals(listOf(1, 2), audios(server, next(file(pair, 1)), next(file(pair, 2))))
    }

    @Test fun stereoAusgabeNimmtDieStereospurAusserMehrkanalWurdeVorgezogen() {
        val pair = file(listOf(ger(1), eng(2), audio(3, "eng", channels = 2)), 1)
        assertEquals(listOf(1, 3), audios(stereoOut, next(file(both, 1), audio = 2), next(pair)))
        assertEquals(listOf(1, 2), audios(stereoOut, next(pair, audio = 2), next(pair)))
        assertEquals(listOf(1, 3), audios(stereoOut, next(pair, audio = 3), next(pair)))
        // Die Stereospur lief nur wegen der Regel: das macht die Begleitspur der naechsten Datei nicht zur gewuenschten
        val first = file(listOf(audio(1, "ger", default = true), audio(2, "ger", channels = 2, codec = "aac")), 1)
        val second = file(listOf(audio(1, "ger", channels = 8, codec = "truehd", default = true), ger(2)), 1)
        assertEquals(listOf(2, 1), audios(stereoOut, next(first), next(second)))
        assertEquals(listOf(2, 1), audios(stereoOut, next(first), version(second)))
        // Die Regel greift nur bei Mehrkanal, und nie statt eines Kommentars
        val mixes = file(listOf(ger(1), audio(2, "eng", "Early Mix", channels = 2), audio(3, "eng", "Home Mix", channels = 2)), 1)
        assertEquals(listOf(1, 3), audios(stereoOut, next(mixes, audio = 3), next(mixes)))
        val talk = audio(3, "eng", "Commentary")
        assertEquals(listOf(1, 3), audios(stereoOut, next(file(both + talk, 1), audio = 3), next(file(listOf(ger(1), audio(2, "eng", channels = 2), talk), 1))))
    }

    @Test fun eineNummerDieEsNichtGibtSagtNichtsAuchNichtAus() {
        fun following(choice: TrackWish.Choice): Int {
            val wish = TrackWish.forNextTitle(plain, choice, server, playing = Media.StreamChoice(1, 5))
            return TrackWish.tracks(file(listOf(ger(1), sub(2, "ger", forced = true), engSub(3)), 1, 2), TrackWish.Choice(wish = wish), server).subtitleIndex
        }
        assertEquals(2, following(TrackWish.Choice(subtitleIndex = 5)))
        val before = TrackWish.forNextTitle(file(listOf(ger(1), engSub(2)), 1), TrackWish.Choice(subtitleIndex = 2), server)
        assertEquals("was davor gewaehlt war, gilt weiter", 3, following(TrackWish.Choice(subtitleIndex = 5, wish = before)))
        val english = TrackWish.forNextTitle(file(both, 1), TrackWish.Choice(audioIndex = 2), server)
        val wish = TrackWish.forNextTitle(plain, TrackWish.Choice(audioIndex = 9, wish = english), server, playing = Media.StreamChoice(9, -1))
        assertEquals("dasselbe beim Ton", 2, TrackWish.tracks(file(both, 1), TrackWish.Choice(wish = wish), server).audioIndex)
    }

    /** Die Ausgabe wechselte, der Player blieb bei seinen Spuren. */
    @Test fun esZaehltWasWirklichLiefAuchWennEsNiemandVerlangtHat() {
        val subbed = file(listOf(ger(1), gerSub(2)), 1, 2)
        val shown = TrackWish.forNextTitle(subbed, null, server)
        val hidden = TrackWish.forNextTitle(subbed, TrackWish.Choice(wish = shown), server, playing = Media.StreamChoice(1, -1))
        assertEquals(2, TrackWish.tracks(subbed, TrackWish.Choice(wish = shown), server).subtitleIndex)
        assertEquals(-1, TrackWish.tracks(subbed, TrackWish.Choice(wish = hidden), server).subtitleIndex)
        val other = TrackWish.forVersion("v", ran, file(both, 2), null, server)
        val left = TrackWish.forNextTitle(file(both, 1), other, server, playing = Media.StreamChoice(1, -1))
        assertEquals(1, TrackWish.tracks(file(both, 2), TrackWish.Choice(wish = left), server).audioIndex)
    }

    // MARK: Eine andere Fassung desselben Titels

    @Test fun andereFassungBehaeltDieSpracheUndNichtDieNummerDesServers() {
        val hd = file(both + engSub(3), 2, 3)
        fun to(vararg streams: MediaStream) = watch(stereoOut, next(hd), version(file(streams.toList(), 2, 3)))[1]
        assertEquals(5 to 4, to(ger(1), fre(2), freSub(3), engSub(4), eng(5)))
        assertEquals(3 to 4, to(audio(1, "fre", default = true), ger(2), eng(3), engSub(4)))
        val foreign = file(listOf(ger(1), fre(2), freSub(3)), 2, 3)
        assertEquals("fehlt die Sprache: die Vorgabe der Datei; zurueck wie vorher",
            listOf(2 to 3, 1 to -1, 2 to 3), watch(stereoOut, next(hd), version(foreign), version(hd)))
        assertEquals(2, audios(stereoOut, next(hd), version(file(listOf(ger(1), audio(2, "fre", default = true)), 1)))[1])
    }

    @Test fun andereFassungNimmtUnterDerselbenSpracheDieVorgabeDerDatei() {
        val large = file(listOf(audio(1, "ger", channels = 8, codec = "truehd"), ger(2)), 1)
        assertEquals(1, audios(stereoOut, next(plain), version(large))[1])
        val forced = file(listOf(ger(1), sub(2, "eng", forced = true), sub(3, "ger", forced = true), gerSub(4)), 1, 4)
        assertEquals("erzwungene zum Ton gehoeren dazu", 3, subs(stereoOut, next(plain), version(forced))[1])
        assertEquals(-1, subs(stereoOut, next(forced, subtitle = -1), version(forced))[1])
        val nameless = file(listOf(audio(1, "und"), sub(2, "und", forced = true)), 1)
        assertEquals("ohne Sprachangabe gehoeren sie zu keinem Ton", -1, subs(stereoOut, next(plain), version(nameless))[1])
    }

    @Test fun andereFassungDieEinstellungenGeltenUndDerWechselIstKeineWahl() {
        assertEquals(2, audios(how("de", outChannels = 2), next(engOnly), version(file(listOf(eng(1), ger(2)), 1)))[1])
        assertEquals(2, audios(stereoOut, next(engOnly), version(engOnly), next(file(listOf(eng(1), ger(2)), 2)))[2])
    }

    @Test fun hinUndZurueckFuehrtZuDenselbenSpuren() {
        fun there(how: TrackWish.How, first: MediaSource, second: MediaSource) = watch(how, next(first), version(second), version(first)).drop(1)
        val impaired = file(listOf(ger(1), gerSub(2), sub(3, "ger", impaired = true)), 1, 3)
        assertEquals(listOf(2, 3), there(stereoOut, impaired, file(listOf(ger(1), gerSub(2)), 1)).map { it.second })
        val dubs = file(listOf(audio(1, "ger", "Kinofassung"), audio(2, "ger", "Neusynchronisation")), 2)
        assertEquals(listOf(1, 2), there(stereoOut, dubs, plain).map { it.first })
        assertEquals(listOf(1 to -1, 2 to 3), there(stereoOut, file(both + engSub(3), 2, 3), file(listOf(ger(1), engSub(2)), 1)))
        val mixes = file(listOf(audio(1, "eng", channels = 2, default = true), eng(2)), 2)
        assertEquals(listOf(1, 2), there(server, mixes, engOnly).map { it.first })
        val full = file(listOf(ger(1), gerSub(2)), 1, 2)
        assertEquals("dass sie dort keine Untertitel zeigte, war keine Wahl", 2, subs(stereoOut, next(plain), version(full), next(full))[2])
        // Auch wenn die Einstellungen dort einen anderen Ton nehmen: die Untertitel gehoeren weiter zu dem, zu dem sie liefen
        val foreign = file(listOf(eng(1), engSub(2)), 1, 2)
        assertEquals(listOf(2 to -1, 1 to 2), there(how("de", outChannels = 2), foreign, file(listOf(eng(1), ger(2), engSub(3)), 1)))
    }

    @Test fun inDerAnderenFassungGewaehltesGilt() {
        val hd = file(both + gerSub(3), 1, 3)
        val uhd = file(listOf(eng(1), ger(2), gerSub(3)), 1)
        fun back(audio: Int? = null, subtitle: Int? = null) = watch(stereoOut, next(hd), version(uhd, audio, subtitle), version(plain), version(hd))
        assertEquals(2 to 3, back()[1])
        assertEquals(1 to 3, back().last())
        assertEquals("dieselben Nummern noch einmal verlangt", 1 to 3, back(audio = 2, subtitle = 3).last())
        assertEquals(1 to -1, back(subtitle = -1).last())
        assertEquals(2, back(audio = 1).last().first)
        assertEquals("die Untertitel gehoeren jetzt zum neuen Ton", 2 to 3, watch(stereoOut, next(hd), version(uhd, audio = 1), next(file(hd.streams, 1)))[2])
        assertEquals(2 to 3, watch(stereoOut, next(file(both, 1)), version(hd, audio = 2), next(hd))[2])
    }

    /** Die Vorgabe des Servers gehoert dort wirklich zu der Fassung; im Player wechselt die Sprache auch dann nicht von selbst. */
    @Test fun andereFassungEinesTitelsDerNochNieLief() {
        val never = BaseItem(id = "a", type = "Movie")
        fun to(item: BaseItem, playing: Media.StreamChoice? = null) =
            TrackWish.tracks(file(both, 1), TrackWish.forVersion("v", item, engOnly, null, server, playing), server).audioIndex
        assertEquals(listOf(1, 2, 2), listOf(to(never), to(ran), to(never.copy(userData = UserData(playbackPositionTicks = 600)))))
        assertEquals(2, to(never, Media.StreamChoice(1, -1)))
        val picked = TrackWish.forVersion("v", never, file(listOf(eng(1), ger(2)), 2), TrackWish.Choice(audioIndex = 1), server)
        assertEquals("gewaehlt ist gewaehlt", 2, TrackWish.tracks(file(both, 1), picked, server).audioIndex)
    }

    /** Die Seite nennt, was sie zeigt: das allein ist noch keine Wahl. */
    @Test fun nummernDieOhnehinGekommenWaerenSindAuchMitWunschKeineWahl() {
        fun shown(first: MediaSource, second: MediaSource): List<Media.StreamChoice> {
            val choice = TrackWish.forVersion("v", ran, first, null, stereoOut)
            val seen = TrackWish.tracks(second, choice, stereoOut)
            val wish = TrackWish.forNextTitle(second, choice.copy(audioIndex = seen.audioIndex, subtitleIndex = seen.subtitleIndex), stereoOut)
            return listOf(seen, TrackWish.tracks(second, TrackWish.Choice(wish = wish), stereoOut))
        }
        assertEquals(listOf(Media.StreamChoice(2, -1), Media.StreamChoice(1, -1)), shown(engOnly, file(both, 1)))
        assertEquals(listOf(-1, 2), shown(plain, file(listOf(ger(1), gerSub(2)), 1, 2)).map { it.subtitleIndex })
    }

    // MARK: Teile eines Films

    @Test fun spaetererTeilKlingtWieDerErsteAusserErLiefSchon() {
        val first = file(both + engSub(3), 2, 3)
        val streams = listOf(eng(1), ger(2), engSub(3))
        fun part(ran: Boolean) = BaseItem(id = "b", type = "Movie", userData = UserData(playbackPositionTicks = if (ran) 600 else 0))
        fun start(part: BaseItem, choice: TrackWish.Choice?) = TrackWish.tracks(file(streams, 2), TrackWish.forLaterPart(part, first, choice, server), server)
        assertEquals(Media.StreamChoice(1, 3), start(part(false), null))
        assertEquals(Media.StreamChoice(2, -1), start(part(true), null))
        assertEquals(Media.StreamChoice(2, -1), start(ran, null))
        assertEquals("dieselbe Spur ausdruecklich verlangt", Media.StreamChoice(1, -1), start(part(true), TrackWish.Choice(audioIndex = 2)))
        assertEquals(Media.StreamChoice(2, 3), start(part(true), TrackWish.Choice(audioIndex = 1, subtitleIndex = 3)))
        assertEquals("nichts gewaehlt: kein Wunsch", TrackWish.Choice(), TrackWish.forLaterPart(part(true), first, null, server))
        val only = TrackWish.forLaterPart(part(true), engOnly, TrackWish.Choice(audioIndex = 1), server)
        assertEquals("auch, wenn auf der Seite nichts anderes zur Wahl stand", 2, TrackWish.tracks(file(both, 1), only, server).audioIndex)
        val off = TrackWish.forLaterPart(part(true), first, TrackWish.Choice(subtitleIndex = -1), server)
        assertEquals(-1, TrackWish.tracks(file(streams, 2, 3), off, server).subtitleIndex)
    }

    // MARK: Kommt eine Untertiteldatei dazu, zaehlt der Server die Spuren derselben Fassung anders

    /** Was in der Datei steckt: Ton und Untertitel auf Englisch und Deutsch. */
    private val inFile = listOf(eng(0), ger(0), engSub(0), gerSub(0))
    private fun beside(language: String, codec: String = "srt", text: Boolean = true) = sub(0, language).copy(codec = codec, isExternal = true, isTextSubtitleStream = text)

    /** Die Fassung, wie der Server sie zaehlt: zuerst die Dateien neben dem Film, dann das Bild und was in der Datei steckt. Englisch ist die Vorgabe. */
    private fun film(own: List<MediaStream>, vararg beside: MediaStream): MediaSource {
        val streams = (beside.toList() + MediaStream(type = "Video") + own).mapIndexed { i, t -> t.copy(index = i) }
        return file(streams, streams.first { it.isAudio && it.isExternal != true }.index).copy(id = "v")
    }

    private fun picked(source: MediaSource, audio: Int?, subtitle: Int?) = TrackWish.Choice("v", audio, subtitle, streams = source.streams)
    private fun numbers(choice: TrackWish.Choice, source: MediaSource) = TrackWish.tracks(source, choice, server).let { it.audioIndex to it.subtitleIndex }

    @Test fun eineDateiKommtDazuOderGehtTonUndUntertitelBleiben() {
        val before = film(inFile)
        val after = film(inFile, beside("ara"))
        assertEquals("kommt dazu", 3 to 5, numbers(picked(before, 2, 4), after))
        assertEquals("geht", 2 to 4, numbers(picked(after, 3, 5), before))
        assertEquals("bleibt", 3 to 5, numbers(picked(after, 3, 5), after))
        // Was nur laeuft, ohne dass jemand es verlangt haette, ebenso
        val runs = PlaybackPlanner.running(TrackWish.Choice("v", streams = before.streams), Media.StreamChoice(2, 4))
        assertEquals(3 to 5, numbers(runs, after))
        assertEquals("gelesen in der neuen, gilt sie dort weiter", picked(after, 3, 5), picked(before, 2, 4).inside(after))
        assertEquals("eine Datei daneben, vor der eine andere steht", 1 to 1, film(inFile, beside("ara"), beside("fre", "subrip")).let { both ->
            TrackWish.renumbered(0, film(inFile, beside("fre")).streams, both.streams) to TrackWish.renumbered(0, film(inFile, beside("fre", "subrip")).streams, both.streams)
        })
        assertEquals("in einer anderen Fassung hat sie niemand verlangt", 2 to -1, numbers(picked(before, 2, 4), after.copy(id = "neu")))
    }

    @Test fun gleichBenannteEigeneSpurenBehaltenIhreReihenfolge() {
        val twins = listOf(eng(0), ger(0), ger(0), gerSub(0), gerSub(0))
        val before = film(twins)
        val after = film(twins, beside("ger", "subrip"))
        assertEquals(listOf(3 to 5, 4 to 6), listOf(numbers(picked(before, 2, 4), after), numbers(picked(before, 3, 5), after)))
        assertEquals(listOf(2 to 4, 3 to 5), listOf(numbers(picked(after, 3, 5), before), numbers(picked(after, 4, 6), before)))
        assertEquals("die Datei daneben bleibt die Datei daneben", 1, TrackWish.renumbered(0, after.streams, film(twins, beside("ara"), beside("ger")).streams))
        val two = arrayOf(beside("ger"), beside("ger"))
        assertEquals("die zweite von zwei gleichen bleibt die zweite", 2, TrackWish.renumbered(1, film(inFile, *two).streams, film(inFile, beside("ara"), *two).streams))
    }

    @Test fun dieGewaehlteDateiDanebenIstWeg() {
        val chosen = picked(film(inFile, beside("ger")), 3, 0)
        assertEquals("die Filmdatei hat dieselbe Sprache", 2 to 4, numbers(chosen, film(inFile)))
        val without = film(inFile.dropLast(1))
        assertEquals("sie hat keine: keine Nummer, auch nicht die naechste", null, chosen.inside(without).subtitleIndex)
        assertEquals("dann entscheiden die Einstellungen", 2 to -1, numbers(chosen, without))
        assertEquals("erzwungene sind keine vollen", null, chosen.inside(film(inFile.dropLast(1) + sub(0, "ger", forced = true))).subtitleIndex)
    }

    @Test fun derServerBerichtigtDieSpracheEinerEigenenSpur() {
        val before = film(inFile)
        val after = film(listOf(eng(0), fre(0), engSub(0), freSub(0)), beside("ara"))
        assertEquals(3 to 5, numbers(picked(before, 2, 4), after))
        assertEquals("bei einer anderen Zahl von Spuren sagt die Stelle nichts", null, picked(before, 2, 4).inside(film(listOf(eng(0), fre(0), fre(0)))).audioIndex)
        assertEquals("steht die Sprache jetzt an anderer Stelle, gilt sie", 1 to 3, numbers(picked(before, 2, 4), film(listOf(ger(0), eng(0), gerSub(0), engSub(0)))))
        val (cinema, long) = listOf("Kino", "Langfassung").map { ger(0).copy(title = it) }
        assertEquals("die Stelle geht vor dem Namen", 2 to -1, numbers(picked(film(listOf(cinema, long)), 1, null), film(listOf(long, cinema), beside("ara"))))
    }

    @Test fun ausBleibtAusUndOhneListeGiltDieNummerWieSieIst() {
        val before = film(inFile)
        val after = film(inFile, beside("ara"))
        assertEquals(3 to -1, numbers(picked(before, 2, -1), after))
        assertEquals(null to null, picked(before, null, null).inside(after).let { it.audioIndex to it.subtitleIndex })
        assertEquals("eine Nummer, die ihre Liste nicht nennt", null to null, picked(before, 9, 8).inside(after).let { it.audioIndex to it.subtitleIndex })
        assertEquals("ohne Liste wie bisher", 3 to 5, numbers(TrackWish.Choice("v", 3, 5), after))
        assertEquals(2 to -1, numbers(TrackWish.Choice("v", 2, 1), after))
    }

    /** Neuer Plan, anderes Geraet: der Server nennt als Vorgabe inzwischen, was er gemeldet bekam. Dass Deutsch gewaehlt war, erfaehrt der naechste Titel trotzdem. */
    @Test fun dieselbeWiedergabeLaedtNeu() {
        val before = film(inFile)
        val asked = picked(before, 2, 4)
        val after = film(inFile, beside("ara"))
        val source = TrackWish.renewed(before, asked, after.copy(defaultAudioStreamIndex = 3, defaultSubtitleStreamIndex = 5))
        assertEquals("die Spuren von jetzt, die Vorgabe von davor", after, source)
        val wish = TrackWish.forNextTitle(source, asked.inside(source), server, playing = Media.StreamChoice(3, 5))
        assertEquals(listOf("ger", true, "ger", true), listOf(wish.audio.track?.language, wish.audio.chosen, wish.subtitle.track?.language, wish.subtitle.chosen))
        assertEquals(3 to 5, numbers(TrackWish.Choice(wish = wish), after))
        assertEquals("und zurueck", before, TrackWish.renewed(source, asked.inside(source), before))
    }

    /** Ohne Umwandeln fehlt die Tondatei daneben auch in der neuen Liste; umgerechnet wird trotzdem nach der ganzen, und verlangt gilt sie auch dort nicht. */
    @Test fun ohneUmwandelnBleibtVerborgenWasEsWar() {
        val dub = audio(0, "ger").copy(isExternal = true)
        val before = film(inFile, dub)
        val after = film(inFile, beside("ara"), beside("ger", "pgssub", text = false), dub)
        val asked = picked(before, 3, 5).inside(TrackWish.playable(before))
        assertEquals("die Wahl behaelt die ganze Liste", picked(before, 3, 5), asked)
        val source = TrackWish.renewed(TrackWish.playable(before), asked, after)
        assertEquals(TrackWish.playable(after), source)
        assertEquals(5 to 7, numbers(asked.inside(after), source))
        assertEquals("wer alles darf, behaelt alles", after, TrackWish.renewed(before, asked, after))
        assertEquals("die Tondatei ist keine Wahl, und Deutsch aus der Datei auch nicht", 4 to -1, numbers(picked(before, 0, -1).inside(after), source))
    }

    /** Die Seite gibt ihn dem Player als Text mit, und er uebersteht eine neu aufgebaute Seite. */
    @Test fun eineWahlUeberstehtDenWegAlsText() {
        val source = file(both + gerSub(3) + engSub(4), 1, 3)
        val choice = TrackWish.Choice("v", wish = TrackWish.forNextTitle(source, TrackWish.Choice(audioIndex = 2, subtitleIndex = 4), server))
        val again = Json.decodeFromString<TrackWish.Choice>(Json.encodeToString(choice))
        assertEquals(choice, again)
        assertTrue(again.wish!!.audio.chosen)
        assertEquals(Media.StreamChoice(2, 4), TrackWish.tracks(source, again, server))
    }
}
