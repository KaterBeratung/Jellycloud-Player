package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// "Auf diesem Geraet fortsetzen", "Laeuft gerade" und Fernbedienung ohne Oberflaeche: Port von src/shared/handoff.js (Vorlage: Core/Handoff.swift,
// AppModel+Handoff.swift und HandoffRulesTests der Apple-App, Notizen/wiedergabe-uebernahme-architektur.md Regeln 7 bis 21) mit den Faellen aus
// test/handoff.test.js. Laeuft auf einem anderen Geraet desselben Kontos gerade ein Film oder eine Folge, bietet die Startseite an, hier an derselben
// Stelle weiterzuschauen; dort haelt die Wiedergabe an. Die Quell-Seite (Steuerkanal waehrend der Wiedergabe) steckt im Player (RemoteChannel.java).

object Handoff {
    /** So oft fragt die Startseite die Sitzungen ab, solange sie vorne ist. */
    const val POLL_MS = 5_000L
    /** Nach so viel Stille gilt eine Sitzung als vergessen (Jellyfin raeumt abgestuerzte Programme erst nach Minuten ab). */
    const val IDLE_S = 90
    /** Zeitgrenze der Anfragen der Uebernahme (Sitzungen, Eintrag, Stopp). */
    const val TIMEOUT_MS = 8_000L
    /** So lange wartet die Uebernahme nach dem Stopp auf die genaue Stelle des anderen Geraets, in diesem Takt. */
    const val POSITION_WAIT_MS = 1_500L
    const val POSITION_STEP_MS = 150L
    const val TICKS_PER_SECOND = 10_000_000L
    val VIDEO_TYPES = setOf("Movie", "Episode", "Video", "MusicVideo")
    /** "Laeuft gerade": Sitzungen, die sich in den letzten 16 Minuten gemeldet haben. */
    const val STREAMS_S = 960
    /** Fernbedienung: so lange gilt der erwartete Stand nach einem Befehl gegen die Abfrage, bis der Server ihn meldet. */
    const val EXPECT_MS = 12_000L
    /** Laufende Streams zaehlen in der Anzeige hoechstens so weit ueber die gemeldete Stelle hinaus. */
    const val DRIFT_MAX_MS = 12_000L

    data class NowPlaying(
        val id: String, val type: String?, val name: String?, val seriesName: String?, val season: Int?, val episode: Int?, val runTimeTicks: Long,
        /** Nur Kennungen und Bildkennungen fuer das kleine Bild (Artwork.thumb). */
        val art: BaseItem?,
    )

    data class Session(
        val id: String, val userId: String?, val deviceId: String?, val userName: String?, val deviceName: String?, val client: String?,
        val supportsRemoteControl: Boolean, val nowPlaying: NowPlaying?, val positionTicks: Long, val isPaused: Boolean, val lastActivity: Long?,
    )

    /** Eigenes Geraet und Konto, gegen die eine Sitzung geprueft wird. */
    data class Own(val deviceId: String, val userId: String)

    private val ID = Regex("^[0-9a-zA-Z-]{1,64}$")
    private val TAG_KEY = Regex("^[A-Za-z]{1,20}$")
    private val ART_FIELDS = listOf("ParentBackdropItemId", "ParentThumbItemId", "ParentThumbImageTag", "SeriesId", "SeriesPrimaryImageTag", "SeriesThumbImageTag")

    private fun JsonObject.str(k: String, max: Int = 200): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }?.take(max)
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it == Math.floor(it) && !it.isInfinite() }?.toInt()
    private fun JsonObject.ticks(k: String): Long = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }?.roundToLong() ?: 0L

    /** Bildfelder des laufenden Eintrags: nur Kennungen und Bildkennungen (kurze Texte); alles andere faellt weg. */
    private fun artOf(it: JsonObject): BaseItem? {
        fun id(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> ID.matches(s) }
        val clean = buildJsonObject {
            put("Id", id(it["Id"]) ?: return null)
            it.str("Type", 40)?.let { t -> put("Type", t) }
            (it["ImageTags"] as? JsonObject)?.let { tags ->
                putJsonObject("ImageTags") { tags.entries.filter { (k, v) -> TAG_KEY.matches(k) && id(v) != null }.take(12).forEach { (k, v) -> put(k, id(v)) } }
            }
            for (k in listOf("BackdropImageTags", "ParentBackdropImageTags")) {
                (it[k] as? JsonArray)?.let { list -> putJsonArray(k) { list.mapNotNull(::id).take(4).forEach { v -> add(JsonPrimitive(v)) } } }
            }
            for (k in ART_FIELDS) id(it[k])?.let { v -> put(k, v) }
        }
        return runCatching { JellyJson.decodeFromJsonElement(BaseItem.serializer(), clean) }.getOrNull()
    }

    /** Zeitangabe des Servers ("2026-11-14T20:45:04.425658Z", Bruchteil in wechselnder Laenge) in Millisekunden, auf ganze Sekunden; null, wenn unlesbar. */
    fun date(value: String?): Long? {
        val m = Regex("^(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?$").find(value?.trim() ?: return null) ?: return null
        // Der Bruchteil faellt weg: auf ganze Sekunden
        return Dates.parseIso(m.groupValues[1] + m.groupValues[2])
    }

    /** Eine Sitzung aus GET /Sessions, auf die gelesenen Felder reduziert; null, wenn sie keine Kennung hat. nowPlaying nur mit Kennung des Eintrags. */
    fun normalizeSession(raw: JsonElement?): Session? {
        val o = raw as? JsonObject ?: return null
        val id = o.str("Id", 120) ?: return null
        val it = (o["NowPlayingItem"] as? JsonObject)?.takeIf { n -> n.str("Id") != null }
        val ps = o["PlayState"] as? JsonObject ?: JsonObject(emptyMap())
        return Session(
            id = id, userId = o.str("UserId", 64), deviceId = o.str("DeviceId", 200), userName = o.str("UserName", 120), deviceName = o.str("DeviceName", 120),
            client = o.str("Client", 120), supportsRemoteControl = (o["SupportsRemoteControl"] as? JsonPrimitive)?.booleanOrNull == true,
            nowPlaying = it?.let { n ->
                NowPlaying(n.str("Id", 64)!!, n.str("Type", 40), n.str("Name", 300), n.str("SeriesName", 300), n.int("ParentIndexNumber"), n.int("IndexNumber"),
                    n.ticks("RunTimeTicks"), artOf(n))
            },
            positionTicks = ps.ticks("PositionTicks"), isPaused = (ps["IsPaused"] as? JsonPrimitive)?.booleanOrNull == true, lastActivity = date(o.str("LastActivityDate", 60)),
        )
    }

    /** Alle lesbaren Sitzungen einer Antwort (eine einzelne unlesbare kostet nicht die ganze Antwort). */
    fun sessionsOf(list: JsonElement?): List<Session> = (list as? JsonArray)?.mapNotNull(::normalizeSession).orEmpty()

    /** Kennungen von Konten vergleicht Jellyfin ohne Bindestriche und ohne Gross- und Kleinschreibung. */
    fun sameId(a: String?, b: String?): Boolean = !a.isNullOrEmpty() && !b.isNullOrEmpty() && a.replace("-", "").equals(b.replace("-", ""), ignoreCase = true)

    /**
     * Warum eine Sitzung nicht angeboten wird (null: sie wird angeboten). Fehlt eine Bedingung, bietet sich ein Geraet selbst an, erscheint, was jemand
     * anderes schaut (auch einem Administrator nennt der Server alle Sitzungen), oder ein Knopf fuehrt ins Leere.
     */
    fun whyNot(s: Session, own: Own, now: Long = System.currentTimeMillis()): String? = when {
        s.deviceId != null && s.deviceId == own.deviceId -> "thisDevice"
        s.userId == null -> "noAccount"
        !sameId(s.userId, own.userId) -> "otherAccount"
        s.nowPlaying == null -> "nothingPlaying"
        s.nowPlaying.type !in VIDEO_TYPES -> "notVideo"
        // der Stopp muss ankommen, sonst liefe dasselbe auf zwei Geraeten
        !s.supportsRemoteControl -> "notControllable"
        s.lastActivity != null && now - s.lastActivity > IDLE_S * 1000L -> "idle"
        else -> null
    }

    /** Was sich uebernehmen laesst, die juengste Meldung zuerst. */
    fun offers(sessions: List<Session>, own: Own, now: Long = System.currentTimeMillis()): List<Session> =
        sessions.filter { whyNot(it, own, now) == null }.sortedByDescending { it.lastActivity ?: Long.MIN_VALUE }

    /** Nur die Sitzungen des eigenen Kontos. */
    fun ownAccount(sessions: List<Session>, ownUserId: String?): List<Session> = sessions.filter { sameId(it.userId, ownUserId) }

    /**
     * Wo hier weitergespielt wird (Ticks). Die Stelle aus der Sitzung hinkt nach; beim Stopp meldet das andere Geraet seine genaue Stelle, und der Server
     * merkt sie sich am Eintrag. Sie gilt, sobald sie sich geaendert hat und nicht mehr als eine Sekunde hinter der Sitzung liegt (nahe Anfang und Ende setzt
     * Jellyfin sie auf null: dann ist die Stelle der Sitzung die bessere).
     */
    fun startTicks(session: Long, savedBefore: Long?, savedAfter: Long?): Long {
        if (savedAfter == null || savedAfter == savedBefore) return session
        return if (savedAfter >= session - TICKS_PER_SECOND) savedAfter else session
    }

    sealed interface Step {
        data class Stop(val session: Session) : Step
        data object PlayLocally : Step
        data class Refuse(val reason: String, val device: String?) : Step
    }

    /** Was die Uebernahme tut, nachdem die Sitzungen frisch gelesen sind. */
    fun takeoverStep(offered: Session, fresh: List<Session>, own: Own, now: Long = System.currentTimeMillis()): Step {
        val current = fresh.firstOrNull { it.id == offered.id }
        if (current?.nowPlaying == null) return Step.PlayLocally
        val device = current.deviceName ?: offered.deviceName
        if (offered.nowPlaying == null || current.nowPlaying.id != offered.nowPlaying.id) return Step.Refuse("otherItem", device)
        if (whyNot(current, own, now) != null) return Step.Refuse("notStoppable", device)
        return Step.Stop(current)
    }

    sealed interface Result {
        /** startTicks null: an der gemerkten Stelle (die Sitzung war fort). */
        data class Play(val itemId: String, val startTicks: Long?) : Result
        data object Abort : Result
        data class Fail(val reason: String, val device: String? = null) : Result
    }

    /**
     * Ablauf der Uebernahme (Regeln 9 bis 12): Eintrag pruefen -> Sitzungen frisch lesen -> entscheiden -> Stopp -> auf die genaue Stelle warten ->
     * Startstelle. Erst wird geprueft, dass hier etwas anlaufen kann, dann die Quelle angehalten. Bei jedem Fehler vor dem Stopp laeuft die Quelle weiter.
     * Nach jedem Warten auf den Server prueft `stillWanted`, ob die Uebernahme noch gilt (Profil, Vordergrund, kein eigener Player); sonst endet sie ohne
     * Start.
     */
    suspend fun takeOver(
        offered: Session, own: Own,
        item: suspend (id: String, timeoutMs: Long) -> JellyfinClient.HandoffItem,
        sessions: suspend () -> List<Session>,
        stop: suspend (sessionId: String) -> Unit,
        stillWanted: () -> Boolean,
        sleep: suspend (Long) -> Unit = { delay(it) },
        now: () -> Long = System::currentTimeMillis,
    ): Result {
        val itemId = offered.nowPlaying?.id ?: return Result.Fail("notAvailable")
        fun offline(e: Throwable) = e !is JellyfinError || e.isNetworkProblem || e.status == 0
        // 1. Eintrag pruefen: kann er hier ueberhaupt laufen? Die gemerkte Stelle wird festgehalten.
        val before: Long? = try {
            val it = item(itemId, TIMEOUT_MS)
            if (!it.playable) return Result.Fail("notPlayable")
            it.positionTicks
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.Fail(if (offline(e)) "offline" else "notAvailable")
        }
        if (!stillWanted()) return Result.Abort
        // 2. Sitzungen frisch lesen (das Angebot kann fuenf Sekunden alt sein)
        val fresh = try { sessions() } catch (e: CancellationException) { throw e } catch (_: Exception) { return Result.Fail("offline") }
        if (!stillWanted()) return Result.Abort
        // 3. Entscheiden
        val step = when (val s = takeoverStep(offered, fresh, own, now())) {
            is Step.Refuse -> return Result.Fail(s.reason, s.device)
            Step.PlayLocally -> return Result.Play(itemId, null)
            is Step.Stop -> s.session
        }
        // 4. Stopp: scheitert er, startet hier nichts, und dort laeuft alles weiter
        try { stop(step.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return Result.Fail("stopFailed", step.deviceName) }
        // 5. Genaue Stelle: hoechstens 1,5 s, bis sich die gemerkte Stelle gegenueber vorher geaendert hat. Gilt die Uebernahme nicht mehr, startet hier
        // nichts: die Stelle ist am Server gemerkt, der Titel steht unter "Weiterschauen"
        var after: Long? = null
        val end = now() + POSITION_WAIT_MS
        while (now() < end) {
            sleep(POSITION_STEP_MS)
            if (!stillWanted()) return Result.Abort
            try {
                val it = item(itemId, max(1L, min(POSITION_WAIT_MS, end - now())))
                if (!stillWanted()) return Result.Abort
                if (it.positionTicks != before) { after = it.positionTicks; break }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // weiter warten; danach gilt die Stelle der Sitzung
            }
        }
        if (!stillWanted()) return Result.Abort
        // 6. Startstelle
        return Result.Play(itemId, startTicks(step.positionTicks, before, after))
    }

    // ---------- Laeuft gerade und Fernbedienung (Regeln 13 bis 21) ----------

    /**
     * Was gerade laeuft: jede Sitzung mit einem Eintrag, ausser diesem Geraet, deren letzte Meldung hoechstens 16 Minuten alt ist; die juengste zuerst.
     * Welche Konten darin vorkommen, entscheidet der Server (einem Administrator nennt er alle, sonst nur die eigenen).
     */
    fun streams(sessions: List<Session>, ownDeviceId: String?, now: Long = System.currentTimeMillis()): List<Session> =
        sessions.filter { s -> s.nowPlaying != null && !(s.deviceId != null && s.deviceId == ownDeviceId) && (s.lastActivity == null || now - s.lastActivity <= STREAMS_S * 1000L) }
            .sortedByDescending { it.lastActivity ?: Long.MIN_VALUE }

    /** Befehl fuer den Knopf nach dem gezeigten Stand: laeuft -> Pause, pausiert -> Unpause. Nie PlayPause (auf einen veralteten Stand das Gegenteil). */
    fun toggleCommand(paused: Boolean): String = if (paused) "Unpause" else "Pause"

    data class Expected(val sessionId: String, val paused: Boolean, val at: Long)

    /** Welcher Stand gezeigt wird: nach einem angenommenen Befehl der erwartete, bis der Server ihn meldet, hoechstens 12 s; danach allein der Server. */
    fun shownPaused(s: Session?, expected: Expected?, now: Long = System.currentTimeMillis()): Pair<Boolean, Expected?> {
        if (s == null) return false to expected
        if (expected == null || expected.sessionId != s.id) return s.isPaused to expected
        if (now - expected.at >= EXPECT_MS || s.isPaused == expected.paused) return s.isPaused to null
        return expected.paused to expected
    }

    /** Stelle fuer die Anzeige: laufende Streams zaehlen ab der letzten Meldung weiter, hoechstens 12 s ueber die gemeldete Stelle, nie ueber die Laenge. */
    fun livePositionTicks(s: Session?, paused: Boolean = s?.isPaused == true, now: Long = System.currentTimeMillis()): Long {
        if (s == null) return 0
        val runtime = s.nowPlaying?.runTimeTicks ?: 0L
        var p = s.positionTicks
        if (!paused && s.lastActivity != null) p += max(0L, min(DRIFT_MAX_MS, now - s.lastActivity)) * (TICKS_PER_SECOND / 1000)
        return if (runtime > 0) min(p, runtime) else p
    }

    /** "14:51" bzw. "1:02:05" aus Ticks. */
    fun clock(ticks: Long): String {
        val total = max(0L, ticks / TICKS_PER_SECOND)
        val h = total / 3600
        val m = (total % 3600) / 60
        val sec = (total % 60).toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
    }

    /** Stelle und Laenge ("14:51 / 23:42", ohne Laenge nur die Stelle) und der Anteil fuer den Balken. */
    fun position(s: Session, paused: Boolean, now: Long = System.currentTimeMillis()): Pair<String, Float> {
        val pos = livePositionTicks(s, paused, now)
        val run = s.nowPlaying?.runTimeTicks ?: 0L
        return if (run > 0) "${clock(pos)} / ${clock(run)}" to min(1f, pos.toFloat() / run) else clock(pos) to 0f
    }

    private fun english(lang: String?) = UiLanguage.english(lang)

    /**
     * Staffel und Folge in der Form der Karten und des Players ("S1 · E2", wie `Format.episodeNumbers`; was fehlt, entfaellt samt Trennzeichen). Bis 1.2.64
     * stand hier eine eigene Form „S1 · F2“ (Apple Build 115.8).
     */
    private fun episodeNumbers(it: NowPlaying): String = listOfNotNull(it.season?.let { n -> "S$n" }, it.episode?.let { n -> "E$n" }).joinToString(" · ")

    /** Titel und zweite Zeile eines Eintrags: Folge "Serie" und "S1 · E3 · Name", Film nur der Titel. */
    fun itemLines(s: Session?): Pair<String, String?> {
        val it = s?.nowPlaying ?: return "" to null
        if (it.type != "Episode" || it.seriesName == null) return it.name.orEmpty() to null
        return it.seriesName to listOf(episodeNumbers(it), it.name.orEmpty()).filter { p -> p.isNotEmpty() }.joinToString(" · ").ifEmpty { null }
    }

    /**
     * Wohin ein Tipp auf Bild und Titel eines Eintrags von "Läuft gerade" und "Auf diesem Gerät fortsetzen" fuehrt (Apple 116.3, `SessionTitle`): bei einer
     * Folge die Seite der Serie, sonst die des Titels selbst; null ohne laufenden Eintrag.
     */
    fun titleId(s: Session?): String? {
        val it = s?.nowPlaying ?: return null
        val series = it.art?.seriesId
        return if (it.type == "Episode" && !series.isNullOrEmpty()) series else it.id
    }

    /** Ein Bild an einem Eintrag: Kennung und Bild-Tag. */
    data class ImageRef(val itemId: String, val tag: String)

    /**
     * Das Miniaturbild ("Thumb", Querformat) des Titels fuer "Läuft gerade" und "Auf diesem Gerät fortsetzen" (Apple 116.4, `TitleThumb`): beim Film sein
     * eigenes, bei einer Folge das der Serie, nie das Standbild der Folge. null: der Titel hat keines (dann das bisherige Bild, `Artwork.thumb`).
     */
    fun titleThumb(art: BaseItem?): ImageRef? {
        if (art == null) return null
        val parent = if (art.parentThumbItemId != null && art.parentThumbImageTag != null) ImageRef(art.parentThumbItemId, art.parentThumbImageTag) else null
        if (art.isEpisode) return parent ?: if (art.seriesId != null && art.seriesThumbImageTag != null) ImageRef(art.seriesId, art.seriesThumbImageTag) else null
        art.imageTags?.thumb?.let { return ImageRef(art.id, it) }
        return parent
    }

    /** "Harbor Lights · S1 · E2" oder der Filmtitel; ohne Wiedergabe der Name des Geraets. */
    fun titleLine(s: Session?): String {
        val it = s?.nowPlaying ?: return s?.deviceName.orEmpty()
        if (it.type != "Episode" || it.seriesName == null) return it.name.orEmpty()
        return listOf(it.seriesName, episodeNumbers(it)).filter { p -> p.isNotEmpty() }.joinToString(" · ")
    }

    enum class DeviceKind { PHONE, TABLET, COMPUTER, TV, UNKNOWN }

    /** Art des Geraets, aus Namen und Programm geraten (mehr nennt der Server nicht). */
    fun deviceKind(s: Session?): DeviceKind {
        val name = s?.deviceName.orEmpty().lowercase()
        val app = s?.client.orEmpty().lowercase()
        // Jellycloud nennt seit Apple Build 110 bzw. 1.2.45 die Plattform im Namen der App: sicherer als der Name des Geraets ("Wohnzimmer")
        return when {
            "android tv" in app || app.endsWith("tvos") || "apple tv" in name || "appletv" in name -> DeviceKind.TV
            app.endsWith("ipados") -> DeviceKind.TABLET
            app.endsWith("macos") || app.endsWith("jellycloud windows") -> DeviceKind.COMPUTER
            app.endsWith(" ios") -> DeviceKind.PHONE
            "ipad" in name -> DeviceKind.TABLET
            "iphone" in name || "phone" in name || "android" in app -> DeviceKind.PHONE
            "mac" in name || "pc" in name || "windows" in name || "linux" in name || "web" in app -> DeviceKind.COMPUTER
            "tv" in name -> DeviceKind.TV
            else -> DeviceKind.UNKNOWN
        }
    }

    /** Gruende einer gescheiterten Uebernahme in Worten (wie i18n handoff.fail.* der Windows-App). */
    fun failText(reason: String, device: String?, lang: String? = null): String {
        val en = english(lang)
        val d = device ?: if (en) "The other device" else "Das andere Gerät"
        return if (en) when (reason) {
            "notAvailable" -> "This title isn’t available for this profile. Playback on the other device continues."
            "notPlayable" -> "This title can’t be played on this device. Playback on the other device continues."
            "otherItem" -> "Something else is now playing on “$d”."
            "notStoppable" -> "“$d” isn’t accepting the stop command right now. Playback continues there; try again in a moment."
            "stopFailed" -> "“$d” couldn’t be stopped. Playback there continues."
            else -> "The server isn’t responding. Playback on the other device continues."
        } else when (reason) {
            "notAvailable" -> "Dieser Titel ist für dieses Profil nicht verfügbar. Die Wiedergabe auf dem anderen Gerät läuft weiter."
            "notPlayable" -> "Dieser Titel lässt sich auf diesem Gerät nicht abspielen. Die Wiedergabe auf dem anderen Gerät läuft weiter."
            "otherItem" -> "Auf „$d“ läuft inzwischen etwas anderes."
            "notStoppable" -> "„$d“ nimmt den Stopp gerade nicht an. Die Wiedergabe dort läuft weiter; versuche es gleich noch einmal."
            "stopFailed" -> "„$d“ ließ sich nicht anhalten. Die Wiedergabe dort läuft weiter."
            else -> "Der Server antwortet nicht. Die Wiedergabe auf dem anderen Gerät läuft weiter."
        }
    }
}
