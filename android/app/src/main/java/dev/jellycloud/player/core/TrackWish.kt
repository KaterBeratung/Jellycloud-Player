package dev.jellycloud.player.core

import kotlinx.serialization.Serializable

/**
 * Ton und Untertitel eines Titels, gemerkt fuer den naechsten: die naechste Folge, der naechste Teil eines Films oder eine andere Fassung desselben Titels
 * (Wunsch des Nutzers vom 25.12.2026). Dieselbe Spur hat in jeder Datei eine eigene Nummer; gesucht wird deshalb nach dem, was sie ist: Sprache und Art
 * muessen stimmen, unter mehreren zaehlt, was sie dort von den anderen unterschied.
 * - Selbst gewaehlt (anders, als die Einstellungen es getan haetten): gilt, wo es die Spur gibt, auch ueber eine Folge ohne sie hinweg.
 * - Nur so gelaufen: bleibt, wenn der Titel davor auch das geboten haette, was die Einstellungen jetzt naehmen. So geht eine Wahl weiter, die der Server sich
 *   gemerkt hat (beim Fortsetzen nennt er sie als seine Vorgabe). Lief die Spur nur, weil es dort die richtige nicht gab, entscheiden die Einstellungen.
 * - In einer anderen Fassung wechselt die Sprache nicht von selbst; unter Spuren derselben Sprache gilt ihre Vorgabe. Sie ist derselbe Titel: solange dort
 *   laeuft, was der Wunsch ergab, bleibt er, wie er war. So fuehrt der Weg zurueck zu denselben Spuren.
 * Vorlage: TrackWish.swift und PlaybackChoice der Apple-App (Build 149); dieselben Regeln unter Windows: src/shared/track-wish.js, mit denselben Testfaellen.
 */
object TrackWish {
    /**
     * Eine Wahl; alles darf fehlen. Die Nummern hat jemand in dieser Fassung verlangt (Detailseite, Player), -1 heisst "Untertitel aus"; den Wunsch gibt der
     * Titel davor mit. Die Nummern gelten nur in der Spurliste, aus der sie stammen (`streams`): kommt am Server eine Untertiteldatei dazu, zaehlt er in
     * derselben Fassung anders. Wer die Wahl liest (`inside`), rechnet um; ohne Liste gelten sie, wie sie sind.
     */
    @Serializable
    data class Choice(
        val mediaSourceId: String? = null, val audioIndex: Int? = null, val subtitleIndex: Int? = null, val wish: Wish? = null, val streams: List<MediaStream>? = null,
    ) {
        /**
         * Dieselbe Wahl fuer genau diese Fassung, mit den Nummern, die ihre Spuren darin jetzt haben, und nur mit solchen, die es gibt. Meinte sie eine andere
         * (auf dem Server liegt inzwischen eine andere Datei), hat hier niemand etwas verlangt.
         */
        fun inside(source: MediaSource?): Choice {
            val here = mediaSourceId == null || source?.id == null || mediaSourceId == source.id
            // `playable` laesst Spuren weg und zaehlt doch wie die ganze Liste. Verglichen werden nur ganze: an welcher Stelle eine steht, sagt nur die
            val whole = source?.streams.orEmpty().let { now -> streams?.takeIf { it.filterNot(Media::onlyConverted) == now } ?: now }
            fun known(n: Int?, tracks: List<MediaStream>?) = counted(n, whole)?.takeIf { here && tracks.orEmpty().any { t -> t.index == it } }
            return copy(
                mediaSourceId = source?.id ?: mediaSourceId, audioIndex = known(audioIndex, source?.audios),
                subtitleIndex = if (here && subtitleIndex == -1) -1 else known(subtitleIndex, source?.subtitles), streams = whole,
            )
        }

        /** Eine Nummer aus der Liste dieser Wahl, wie `to` sie zaehlt. */
        fun counted(index: Int?, to: List<MediaStream>): Int? = if (streams.isNullOrEmpty()) index else renumbered(index, streams, to)
    }

    /** Einstellungen, Sprache der Oberflaeche und Kanaele der Tonausgabe, wie bei Media.pickStreams. */
    data class How(val prefs: Media.StreamPrefs, val uiLang: String?, val outChannels: Int?)

    /**
     * Was ein Titel dem naechsten mitgibt. `otherVersion`: gesucht wird in einer anderen Fassung desselben Titels. Die Nummer, die der Server dort als Vorgabe
     * nennt, sagt nichts: er merkt sich je Titel eine und nennt sie fuer jede Fassung, auch wo sie eine andere Spur ist.
     */
    @Serializable
    data class Wish(val audio: Part, val subtitle: Part, val otherVersion: Boolean = false)

    /** Ton oder Untertitel des Titels davor; ohne Angaben ist dazu nichts bekannt, und die Einstellungen entscheiden. */
    @Serializable
    data class Part(
        /** null: Untertitel aus. */
        val track: MediaStream? = null,
        /** Was es in seinem Titel zur Wahl gab. */
        val among: List<MediaStream> = emptyList(),
        /** Der Ton, der dazu lief. */
        val heard: MediaStream? = null,
        /** Jemand hat sie verlangt. */
        val picked: Boolean = false,
        /** Verlangt, und von selbst waere etwas anderes gelaufen. */
        val chosen: Boolean = false,
        /** Die Einstellungen ueberlassen die Wahl dem Server; er nennt, was er sich fuer den Titel gemerkt hat. */
        val byServer: Boolean = false,
    )

    // MARK: Welche Spur ist dieselbe?

    private val MediaStream.spoken: String? get() = Media.langCode(language).takeIf { it != "und" }
    private val MediaStream.label: String get() = title.orEmpty().trim().lowercase()
    private val MediaStream.format: String get() = codec.orEmpty().lowercase()
    private val MediaStream.isSurround: Boolean get() = (channels ?: 0) > 2

    /** Was eine Spur ausser ihrer Sprache ist: erzwungene Untertitel, Kommentar, Audiodeskription, ohne Gesang. */
    private val MediaStream.kind: List<Boolean> get() = Media.extraKinds(this) + (isSubtitle && isForced == true)

    /** Dieselbe Sprache und dieselbe Art. Eine Spur ohne Sprachangabe erkennt man nur an ihrem Namen. */
    private fun same(a: MediaStream, b: MediaStream): Boolean {
        val one = a.spoken
        val other = b.spoken
        val speaksSame = if (one != null && other != null) one == other else a.label == b.label && (a.label.isNotEmpty() || one == other)
        return speaksSame && a.kind == b.kind
    }

    /**
     * Die Spur, die `wanted` (eine aus `among`) am naechsten kommt: unter denen derselben Sprache und Art entscheidet der erste Unterschied, bei Gleichstand die
     * Reihenfolge der Datei. War `wanted` die einzige ihrer Art, sagen Kanaele, Format und Stelle nichts darueber, was gewuenscht ist: dann gilt die Vorgabe
     * der Datei, sonst die erste (die Hauptspur in TrueHD, nicht die Begleitspur in Dolby Digital, weil die kleinere Fassung nur die hatte).
     */
    private fun closest(wanted: MediaStream, among: List<MediaStream>, offered: List<MediaStream>): MediaStream? {
        val place = among.indexOfFirst { it.index == wanted.index }
        val fitting = offered.filter { same(it, wanted) }
        if (fitting.isEmpty()) {
            // Weder Sprache noch Name: bei gleich vielen Spuren die an derselben Stelle
            val there = if (wanted.spoken == null && offered.size == among.size) offered.getOrNull(place) else null
            return there?.takeIf { it.spoken == null && it.kind == wanted.kind }
        }
        val hadOthers = among.count { same(it, wanted) } > 1
        return fitting.maxWithOrNull(compareBy(
            { Media.forHearingImpaired(it) == Media.forHearingImpaired(wanted) },
            { it.label == wanted.label && (hadOthers || wanted.isSubtitle) }, // der Name einer Tonspur nennt oft ihr Format, der von Untertiteln ihre Art
            { hadOthers && it.channels == wanted.channels },
            { hadOthers && it.isSurround == wanted.isSurround },
            { hadOthers && it.format == wanted.format },
            { hadOthers && offered.indexOf(it) == place },
            { it.isDefault == true },
        ))
    }

    /** Dieselbe Datei neben dem Film. Ihr Format nennt der Server mal nach der Endung, mal nach dem Decoder. */
    private fun sameFile(a: MediaStream, b: MediaStream): Boolean = same(a, b) && a.label == b.label &&
        a.format.replace("subrip", "srt") == b.format.replace("subrip", "srt") && Media.forHearingImpaired(a) == Media.forHearingImpaired(b)

    /**
     * Die Nummer `index` der Spurliste `from` in der Liste `to` derselben Fassung; null: die Spur gibt es dort nicht. Der Server zaehlt Dateien neben dem Film
     * vor dessen eigenen Spuren: kommt eine dazu oder geht eine, verschieben sich alle Nummern. Die eigenen bleiben dabei an ihrer Stelle in der Datei (hat er
     * nur ihre Sprache berichtigt, sind es dieselben), Dateien erkennt man an ihren Angaben. Fehlt die Spur jetzt, gilt eine derselben Sprache und Art, nie
     * bloss die naechste.
     */
    fun renumbered(index: Int?, from: List<MediaStream>, to: List<MediaStream>): Int? {
        if (index == -1) return index
        val wanted = from.firstOrNull { it.index == index } ?: return null
        val isBeside = wanted.isExternal == true
        fun List<MediaStream>.kin(all: Boolean) = filter { it.type == wanted.type && (all || (it.isExternal == true) == isBeside) }
        val among = from.kin(false)
        val offered = to.kin(false)
        val found = if (isBeside) offered.filter { sameFile(it, wanted) }.getOrNull(among.filter { sameFile(it, wanted) }.indexOf(wanted)) else {
            val there = offered.getOrNull(among.indexOf(wanted))
            there?.takeIf { same(it, wanted) } ?: closest(wanted, among, offered) ?: there?.takeIf { offered.size == among.size }
        }
        return (found ?: closest(wanted, from.kin(true), to.kin(true)))?.index
    }

    /**
     * Die Fassung `fresh`, in der eine laufende Wiedergabe weitergeht (neuer Plan, anderes Geraet): mit den Spuren, wie der Server sie jetzt zaehlt, und der
     * Vorgabe von davor, denn er nennt inzwischen, was die App ihm gemeldet hat. `old`, die Fassung davor, zaehlt wie die Wahl.
     */
    fun renewed(old: MediaSource, choice: Choice, fresh: MediaSource): MediaSource {
        val now = fresh.copy(
            defaultAudioStreamIndex = choice.counted(old.defaultAudioStreamIndex, fresh.streams),
            defaultSubtitleStreamIndex = choice.counted(old.defaultSubtitleStreamIndex, fresh.streams),
        )
        // Was bisher nicht zur Wahl stand (`playable`), steht es auch jetzt nicht
        return if (choice.streams.orEmpty().any(Media::onlyConverted) && old.streams.none(Media::onlyConverted)) playable(now) else now
    }

    // MARK: Der Wunsch

    private fun isMissing(part: Part, offered: List<MediaStream>): Boolean = part.track != null && closest(part.track, part.among, offered) == null

    /** Es lief dasselbe wie davor, und nichts stand zur Wahl, was es dort nicht auch gab (eine Folge nur in dieser Sprache, eine ohne Untertitel). */
    private fun saysNothingNew(part: Part, earlier: Part): Boolean {
        fun alike(a: MediaStream?, b: MediaStream?) = if (a != null && b != null) same(a, b) else a == b
        return alike(part.track, earlier.track) && alike(part.heard, earlier.heard) && part.among.all { here -> earlier.among.any { same(it, here) } }
    }

    /** Nichts gewaehlt, und die Einstellungen naehmen `auto`: geht trotzdem weiter, was lief? */
    private fun goesOn(part: Part, auto: MediaStream, offered: List<MediaStream>, otherVersion: Boolean, outChannels: Int?): Boolean {
        val ran = part.track
        val there = closest(auto, offered, part.among)
        // Eine andere Sprache oder Art: ja, wenn der Titel davor `auto` auch geboten haette. In einer anderen Fassung desselben Titels ohnehin
        if (ran == null || !same(auto, ran)) return there != null || (otherVersion && part.byServer && ran != null)
        // Unter Spuren derselben Sprache und Art ("Full" statt "Signs & Songs") nur, was der Server sich gemerkt haben kann; sonst entschied die Reihenfolge der Datei
        if (!part.byServer || there == null || there.index == ran.index) return false
        // Mehrkanal gegen Stereo haengt an der Tonausgabe, und die kann beim naechsten Titel eine andere sein. Bei Stereo waehlt ohnehin die Regel dafuer
        return (otherVersion && outChannels != 2) || there.isSurround == ran.isSurround
    }

    /** Die Tonspur zum Wunsch; null: die Einstellungen entscheiden (sie naehmen `auto`). */
    private fun audioTrack(wish: Wish, offered: List<MediaStream>, auto: MediaStream?, outChannels: Int?): MediaStream? {
        val part = wish.audio
        val wanted = part.track ?: return null
        if (!part.chosen && (auto == null || !goesOn(part, auto, offered, wish.otherVersion, outChannels))) return null
        val found = closest(wanted, part.among, offered) ?: return null
        // Stereo-Ausgabe: die Stereospur derselben Sprache, ausser der Zuschauer hat ihr den Mehrkanalton schon vorgezogen
        val prefersSurround = wanted.isSurround && Media.stereoAlternative(part.among, wanted)?.index != wanted.index
        if (outChannels != 2 || !found.isSurround || prefersSurround) return found
        return Media.stereoAlternative(offered, found)?.takeIf { same(it, found) } ?: found
    }

    /** Die Nummer der Untertitel zum Wunsch, -1: aus; null: die Einstellungen entscheiden (sie naehmen `auto`). `spoken`: der Ton, der spielt. */
    private fun subtitleIndex(wish: Wish, offered: List<MediaStream>, auto: MediaStream?, spoken: MediaStream?): Int? {
        val part = wish.subtitle
        val wanted = part.track
        if (!part.chosen) {
            // Eine feste Einstellung hat zu diesem Ton schon entschieden. Auch was der Server nennt, haengt am Ton: nur bei demselben sagt der Vergleich etwas
            if (!part.byServer || spoken == null || part.heard == null || !same(spoken, part.heard)) return null
            if (auto != null && !goesOn(part, auto, offered, wish.otherVersion, null)) return null
        }
        if (wanted == null) return -1
        closest(wanted, part.among, offered)?.let { return it.index }
        // Ohne erzwungene braucht der Titel keine; ohne volle wenigstens die erzwungenen derselben Sprache
        if (wanted.isForced == true) return -1
        val spokenIn = wanted.spoken ?: return null
        return offered.firstOrNull { it.isForced == true && it.spoken == spokenIn }?.index
    }

    // MARK: Die Wahl

    /**
     * Die Fassung mit den Spuren, die auch ohne Umwandeln laufen (das Konto darf es nicht). Nennt der Server eine der anderen als Vorgabe, gilt der Ton, den die
     * Datei selbst vorgibt, und Untertitel bleiben aus.
     */
    fun playable(source: MediaSource): MediaSource {
        val streams = source.streams.filterNot(Media::onlyConverted)
        if (streams.size == source.streams.size) return source
        fun preset(index: Int?) = index?.takeIf { n -> streams.any { it.index == n } }
        return source.copy(
            mediaStreams = streams, defaultSubtitleStreamIndex = preset(source.defaultSubtitleStreamIndex),
            defaultAudioStreamIndex = preset(source.defaultAudioStreamIndex) ?: streams.firstOrNull { it.isAudio && it.isDefault == true }?.index,
        )
    }

    /** Was die Einstellungen waehlen, von selbst oder zu der Tonspur `audio`. */
    private fun bySettings(source: MediaSource?, wish: Wish?, how: How, audio: Int? = null): Media.StreamChoice =
        Media.pickStreams(source, how.prefs, how.uiLang, how.outChannels, audio, ownDefaults = wish?.otherVersion == true)

    /** Die Spuren, die spielen: die verlangten Nummern, sonst die aus dem Titel davor, sonst nach den Einstellungen. */
    fun tracks(source: MediaSource?, choice: Choice?, how: How): Media.StreamChoice {
        val wish = choice?.wish
        var out = bySettings(source, wish, how)
        if (wish != null) {
            val audios = source?.audios.orEmpty()
            val subtitles = source?.subtitles.orEmpty()
            val found = audioTrack(wish, audios, audios.firstOrNull { it.index == out.audioIndex }, how.outChannels)
            // Welche Untertitel von selbst kommen, haengt am Ton ("Intelligent")
            if (found != null && found.index != out.audioIndex) out = bySettings(source, wish, how, found.index)
            val index = subtitleIndex(wish, subtitles, subtitles.firstOrNull { it.index == out.subtitleIndex }, audios.firstOrNull { it.index == out.audioIndex })
            out = out.copy(subtitleIndex = index ?: out.subtitleIndex)
        }
        val asked = choice?.inside(source)
        return Media.StreamChoice(asked?.audioIndex ?: out.audioIndex, asked?.subtitleIndex ?: out.subtitleIndex)
    }

    /**
     * Der Wunsch, den diese Wahl dem naechsten Titel mitgibt, nachdem sie in `source` galt. `source`: die Fassung am Eintrag, mit der Vorgabe des Servers (die
     * Antwort auf eine Anfrage nennt als Vorgabe, was die App verlangt hat). `playing`: was darin laeuft; ohne Angabe, was die Wahl dort ergibt. `onlyPicked`:
     * nur, was verlangt wurde, geht weiter.
     */
    fun forNextTitle(source: MediaSource?, choice: Choice?, how: How, playing: Media.StreamChoice? = null, onlyPicked: Boolean = false): Wish {
        val before = choice?.wish
        val runs = playing ?: tracks(source, choice, how)
        // In einer anderen Fassung misst sich, was verlangt wurde, an dem, was der Wunsch dort von selbst ergab
        val automatic = if (before?.otherVersion == true) tracks(source, Choice(wish = before), how) else bySettings(source, before, how)
        val newAudio = runs.audioIndex != automatic.audioIndex
        val audios = source?.audios.orEmpty()
        val subtitles = source?.subtitles.orEmpty()
        val heard = audios.firstOrNull { it.index == runs.audioIndex }
        val shown = subtitles.firstOrNull { it.index == runs.subtitleIndex }

        // known: falsch bei einer Nummer, die es hier nicht gibt; sie sagt nichts, auch nicht "aus". waits: die Spur gehoert zu einem Ton, den es hier nicht gibt
        fun part(
            track: MediaStream?, among: List<MediaStream>, known: Boolean, asked: Boolean, isNew: Boolean, byServer: Boolean, earlier: Part?, waits: Boolean = false,
        ): Part {
            val own = asked && known && (isNew || before?.otherVersion != true) // in einer anderen Fassung ist nur verlangt, was dort nicht ohnehin gelaufen waere
            var out = if (known) Part(track, among, heard, picked = own, chosen = own && isNew, byServer = byServer) else Part()
            if (!own && earlier != null) {
                // Eine Wahl gilt weiter, und was es hier nicht gab, auch: dann lief hier etwas anderes nur aus Mangel
                if (earlier.chosen || waits || isMissing(earlier, among) || saysNothingNew(out, earlier)) out = earlier
                // Ist nur der Ton neu, gehoeren die Untertitel jetzt zu ihm
                else if (before?.otherVersion == true && !isNew) out = if (newAudio) earlier.copy(heard = heard) else earlier
            }
            return if (!onlyPicked) out else if (out.picked) out.copy(chosen = true) else Part()
        }

        val asked = choice?.inside(source)
        val askedAudio = asked?.audioIndex != null
        return Wish(
            audio = part(heard, audios, known = heard != null, asked = askedAudio, isNew = newAudio, byServer = how.prefs.audioByServer, earlier = before?.audio),
            subtitle = part(
                shown, subtitles, known = shown != null || runs.subtitleIndex < 0, asked = asked?.subtitleIndex != null,
                isNew = runs.subtitleIndex != automatic.subtitleIndex, byServer = how.prefs.subtitleByServer, earlier = before?.subtitle,
                waits = !askedAudio && before != null && isMissing(before.audio, audios), // Untertitel, die niemand gewaehlt hat, warten mit ihrem Ton
            ),
        )
    }

    /** Lief der Titel schon? Dann kennt der Server seine Spuren. */
    private fun hasRun(item: BaseItem?) = item?.userData?.lastPlayedDate != null || (item?.userData?.playbackPositionTicks ?: 0L) > 0

    /**
     * Dieselbe Wahl fuer die Fassung `id` des Titels `item`, in dem sie bis dahin in `source` galt (Detailseite; Player: `playing`, was dort laeuft). Lief er
     * noch nie, gehoert die Vorgabe des Servers wirklich zu jeder Fassung: dann gilt dasselbe wie im naechsten Titel.
     */
    fun forVersion(id: String?, item: BaseItem?, source: MediaSource?, choice: Choice?, how: How, playing: Media.StreamChoice? = null): Choice =
        Choice(mediaSourceId = id, wish = forNextTitle(source, choice, how, playing).copy(otherVersion = playing != null || hasRun(item)))

    /**
     * Dieselbe Wahl fuer einen spaeteren Teil eines Films aus mehreren Dateien ("Abspielen" auf seiner Seite): ein eigener Eintrag, Fassung und Nummern der
     * Seite gehoeren zum ersten Teil. Lief der Teil schon, zaehlt nur, was auf der Seite verlangt wurde.
     */
    fun forLaterPart(part: BaseItem?, source: MediaSource?, choice: Choice?, how: How): Choice {
        val wish = forNextTitle(source, choice, how, onlyPicked = hasRun(part))
        return if (!hasRun(part) || wish.audio.picked || wish.subtitle.picked) Choice(wish = wish) else Choice()
    }
}
