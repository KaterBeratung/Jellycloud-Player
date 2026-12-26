package dev.jellycloud.player.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.MessageDigest
import java.util.TimeZone

// Mitteilungen der App ohne Oberflaeche: Port von src/shared/notifications.js (Vorlage: Core/AppNotifications.swift, NotificationText.swift,
// SystemNotificationMessage.swift der Apple-App) mit den Faellen aus test/notifications.test.js. Seerr meldet einer App keine Ereignisse: die App
// erkennt eine Aenderung, indem sie die Anfragen liest und mit dem zuletzt gesehenen Stand vergleicht (`detect`). Getrennt gehalten: Erkennung,
// Wortlaut, Ablage je Profil und Seerr-Server (`Store`) und der Abgleich (`NotificationCenter`). Keine Zugangsdaten in der Ablage.

object Notifications {
    /** Arten einer Mitteilung, wichtigste zuerst. NEW_REQUEST: jemand anders hat etwas angefragt (nur fuer Konten, die alle Anfragen sehen). */
    enum class Kind(val key: String) {
        AVAILABLE("available"), PARTIALLY_AVAILABLE("partiallyAvailable"), APPROVED("approved"), DECLINED("declined"), FAILED("failed"),
        NEW_REQUEST("newRequest");

        companion object {
            fun of(key: String?): Kind? = entries.firstOrNull { it.key == key }
        }
    }

    /** So viele Eintraege bleiben (die neuesten), so viele entfernte Kennungen werden gemerkt. */
    const val LIMIT = 100
    const val REMOVED_LIMIT = 300
    /** Ohne ausdruecklichen Wunsch liegen zwischen zwei Abgleichen mindestens 30 Sekunden (kein dauerndes Abfragen; Apple 119.9, bis 1.2.96 zwei Minuten). */
    const val MIN_GAP_MS = 30 * 1000L
    /** Spielraum fuer Uhren, die voneinander abweichen: die Zeit des Abgleichs wird so viel frueher gemerkt. */
    const val CLOCK_MARGIN_MS = 2 * 60 * 1000L
    /**
     * Abgleich, solange die App offen ist (Apple 116.10, `OpenAppRefresh`): die Mitteilungen jede Minute (Apple 119.9; bis 1.2.96 alle
     * fuenf Minuten, bis 1.2.69 alle 15), die Inhalte der offenen Seiten weiter jede Viertelstunde (jeden 15. Takt), nie unter einem laufenden Player und
     * nie im Hintergrund. Bis 1.2.69 kam Neues der Mediathek bei offener App erst nach einem Neustart oder "Ziehen zum Aktualisieren".
     */
    const val INTERVAL_MS = 60 * 1000L
    const val CONTENT_EVERY = 15
    /** Sind die offenen Seiten in diesem Takt (pass: 1, 2, 3 …) mit dem stillen Nachladen an der Reihe? Ob sie es gleich duerfen: `LiveRefresh.reloads`. */
    fun contentDue(pass: Int): Boolean = pass > 0 && pass % CONTENT_EVERY == 0
    /** Der Abgleich liest die neuesten Anfragen jeder Liste. */
    const val TAKE = 50

    // ---------- Erkennung ----------

    /** Zuletzt gesehener Stand einer Anfrage: Stand wie auf dem Plakat, ob sie die eigene ist, Stand des Titels. */
    data class Seen(val state: String, val own: Boolean, val media: Int? = null)
    data class Change(val kind: Kind, val request: SeerrRequest)
    data class Detection(val changes: List<Change>, val snapshot: MutableMap<Int, Seen>)

    /** Schluessel eines Stands in der Ablage (wie die Windows-App). */
    fun stateKey(s: SeerrState.State?): String? = when (s) {
        SeerrState.State.REQUESTED -> "requested"
        SeerrState.State.APPROVED -> "approved"
        SeerrState.State.PROCESSING -> "processing"
        SeerrState.State.PARTIALLY_AVAILABLE -> "partiallyAvailable"
        SeerrState.State.AVAILABLE -> "available"
        SeerrState.State.DECLINED -> "declined"
        SeerrState.State.FAILED -> "failed"
        null -> null
    }

    private fun stateOfKey(key: String?): SeerrState.State? = SeerrState.State.entries.firstOrNull { stateKey(it) == key }

    /**
     * Stand einer Anfrage fuer die Erkennung: wie auf dem Plakat, mit einer Ausnahme. "Teilweise verfuegbar" allein aus dem Stand der Serie zaehlt nur,
     * wenn die Serie beim letzten Abgleich noch nichts hatte (dann ist seither etwas angekommen). War schon vorher etwas von ihr da (Folgestaffel
     * angefragt), sagt der Stand der Serie nichts ueber diese Anfrage: sie gilt als genehmigt, bis eine ihrer Staffeln da ist.
     */
    private fun noticeState(r: SeerrRequest, before: Seen?): String? {
        val shown = stateKey(SeerrState.requestOf(r.facts))
        if (shown != "partiallyAvailable" || r.mediaType == "movie" || r.readySeasons != 0 || r.status != SeerrState.Request.APPROVED) return shown
        if (before != null && before.state == "partiallyAvailable") return shown
        if (before?.media != null && !SeerrState.isPresent(before.media)) return shown
        return "approved"
    }

    /** Welche Mitteilung ein Wechsel des Stands ist. "Verfuegbar" nur, wenn der Titel wirklich da ist; "genehmigt" nur aus dem Warten heraus. */
    private fun transition(old: String?, next: String?): Kind? = when (next) {
        "available" -> Kind.AVAILABLE
        "partiallyAvailable" -> Kind.PARTIALLY_AVAILABLE
        "declined" -> Kind.DECLINED
        "failed" -> Kind.FAILED
        // ein erneuter Versuch nach einem Fehlschlag ist keine Nachricht
        "approved", "processing" -> if (old == "requested") Kind.APPROVED else null
        else -> null
    }

    /** Zeit aus Seerr ("2026-11-01T10:00:00.000Z") in Millisekunden; unlesbar: null. */
    fun parseTime(text: String?): Long? = Dates.parseIso(text)

    /**
     * Vergleicht den Stand der Anfragen mit dem zuletzt gesehenen (SeerrChangeDetector der Apple-App).
     * - previous: zuletzt gesehener Stand je Anfrage; null beim ersten Abgleich eines Profils mit einem Seerr-Server: dann entsteht nur der
     *   Ausgangsstand, nichts aus der Vergangenheit wird gemeldet.
     * - current: die Anfragen, wie Seerr sie jetzt nennt (die eigenen, fuer Konten mit dem Recht dazu alle).
     * - manages: das Konto sieht alle Anfragen; nur dann zaehlen neue Anfragen anderer.
     * - lastSync: Zeit des letzten Abgleichs (ms). Eine Anfrage, die es damals nicht gab, zaehlt nur, wenn sie seitdem gestellt wurde.
     * - quiet: Anfragen, die der Nutzer gerade selbst in der App geaendert hat: ihr neuer Stand wird gemerkt, aber nicht gemeldet.
     * Eigene Entscheidungen sind keine Nachricht: nennt Seerr den Nutzer als Bearbeiter (auch bei der automatischen Genehmigung), entfallen
     * "genehmigt" und "abgelehnt"; "verfuegbar" und "fehlgeschlagen" kommen immer. Verschwundene Anfragen fallen aus dem Stand.
     */
    fun detect(previous: Map<Int, Seen>?, current: List<SeerrRequest>, userId: Int, manages: Boolean = false, lastSync: Long? = null,
               quiet: Set<Int> = emptySet()): Detection {
        val snapshot = LinkedHashMap<Int, Seen>()
        val changes = mutableListOf<Change>()
        for (r in current) {
            val before = previous?.get(r.id)
            val state = noticeState(r, before)
            val own = r.requesterId == userId
            snapshot[r.id] = Seen(state.orEmpty(), own, r.mediaStatus)
            if (previous == null || r.id in quiet) continue
            var kind: Kind? = null
            if (before != null) {
                // Bekannte Anfrage: nur die eigene, und nur ein anderer Stand
                if (own && before.state != state.orEmpty()) kind = transition(before.state.ifEmpty { null }, state)
            } else if (lastSync != null && (parseTime(r.created) ?: Long.MIN_VALUE) > lastSync) {
                // Seit dem letzten Abgleich gestellt und noch nie gesehen: die eigene zaehlt wie eine wartende, deren Stand sich geaendert hat (wartet sie
                // noch, weiss das, wer sie gestellt hat); die eines anderen, wenn das Konto alle Anfragen sieht und sie noch auf die Entscheidung wartet
                kind = if (own) transition("requested", state) else if (manages && r.status == SeerrState.Request.PENDING) Kind.NEW_REQUEST else null
            }
            if ((kind == Kind.APPROVED || kind == Kind.DECLINED) && r.modifierId == userId) continue
            if (kind != null) changes += Change(kind, r)
        }
        return Detection(changes, snapshot)
    }

    // ---------- Mitteilung und Wortlaut ----------

    /**
     * Eine Mitteilung: was geschehen ist und wohin sie fuehrt. Kennung je Anfrage und Art ("seerr-12-available"): dieselbe Aenderung ergibt nie zwei
     * Eintraege, auch nicht nach einem Neustart. Ziel ist der Titel bei Seerr (Art und TMDB-Nummer); requester nur bei NEW_REQUEST.
     */
    data class AppNotification(
        val id: String, val kind: Kind, val date: Long, val read: Boolean, val mediaType: String, val tmdbId: Int, val title: String,
        val posterPath: String?, val seasons: List<Int>, val requester: String?,
    )

    fun notificationOf(change: Change, title: String?, posterPath: String? = null, date: Long = System.currentTimeMillis()): AppNotification {
        val r = change.request
        return AppNotification(
            id = "seerr-${r.id}-${change.kind.key}", kind = change.kind, date = date, read = false,
            mediaType = if (r.mediaType == "tv") "tv" else "movie", tmdbId = r.tmdbId, title = title.orEmpty().take(300),
            posterPath = posterPath?.take(200), seasons = r.seasons.take(200),
            requester = if (change.kind == Kind.NEW_REQUEST) r.requesterName.takeIf { it.isNotEmpty() }?.take(120) else null,
        )
    }

    private class Words(
        val q: (String) -> String,
        val headline: Map<String, String>,
        val available: (String) -> String,
        val availableSeasons: (String, String, Boolean) -> String,
        val partiallyAvailable: (String) -> String,
        val approved: (String) -> String,
        val declined: (String) -> String,
        val failed: (String) -> String,
        val newRequestBy: (String, String) -> String,
        val newRequest: (String) -> String,
        val preview: String,
    )

    private val DE = Words(
        q = { "„$it“" },
        headline = mapOf(
            "availableMovie" to "Dein angefragter Film ist jetzt verfügbar", "availableSeries" to "Deine angefragte Serie ist jetzt verfügbar",
            "availableSeason" to "Deine angefragte Staffel ist jetzt verfügbar", "availableSeasons" to "Deine angefragten Staffeln sind jetzt verfügbar",
            "partiallyAvailable" to "Erste Folgen sind verfügbar", "approved" to "Anfrage genehmigt", "declined" to "Anfrage abgelehnt",
            "failed" to "Anfrage fehlgeschlagen", "newRequest" to "Neue Anfrage",
        ),
        available = { "$it wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden." },
        availableSeasons = { list, n, one -> "$list von $n ${if (one) "wurde" else "wurden"} deiner Mediathek hinzugefügt." },
        partiallyAvailable = { "Von $it sind erste Folgen in deiner Mediathek." },
        approved = { "$it wurde genehmigt und wird jetzt beschafft." },
        declined = { "Deine Anfrage für $it wurde abgelehnt." },
        failed = { "Seerr konnte die Anfrage für $it nicht weitergeben." },
        newRequestBy = { who, n -> "$who hat $n angefragt." },
        newRequest = { "$it wurde angefragt." },
        preview = "Neuigkeit zu einer Anfrage",
    )

    private val EN = Words(
        q = { "“$it”" },
        headline = mapOf(
            "availableMovie" to "Your requested movie is now available", "availableSeries" to "Your requested TV show is now available",
            "availableSeason" to "Your requested season is now available", "availableSeasons" to "Your requested seasons are now available",
            "partiallyAvailable" to "First episodes are available", "approved" to "Request approved", "declined" to "Request declined",
            "failed" to "Request failed", "newRequest" to "New request",
        ),
        available = { "$it was added to your library and can be played now." },
        availableSeasons = { list, n, one -> "$list of $n ${if (one) "was" else "were"} added to your library." },
        partiallyAvailable = { "First episodes of $it are in your library." },
        approved = { "$it was approved and is being acquired now." },
        declined = { "Your request for $it was declined." },
        failed = { "Seerr couldn’t pass on the request for $it." },
        newRequestBy = { who, n -> "$who requested $n." },
        newRequest = { "$it was requested." },
        preview = "News about a request",
    )

    private fun words(lang: String?): Words = if (UiLanguage.english(lang)) EN else DE

    /** Ueberschrift ("Dein angefragter Film ist jetzt verfügbar"); "jetzt verfügbar" steht nur bei Titeln, die wirklich da sind. */
    fun headline(n: AppNotification, lang: String? = null): String {
        val w = words(lang).headline
        if (n.kind != Kind.AVAILABLE) return w[n.kind.key].orEmpty()
        return when {
            n.mediaType == "movie" -> w["availableMovie"]
            n.seasons.isEmpty() -> w["availableSeries"]
            n.seasons.size == 1 -> w["availableSeason"]
            else -> w["availableSeasons"]
        }.orEmpty()
    }

    /** Text der Mitteilung; Staffeln in der Schreibweise wie ueberall ("Staffeln 2, 3", ab drei als Bereich). */
    fun message(n: AppNotification, lang: String? = null): String {
        val w = words(lang)
        val name = w.q(n.title)
        return when (n.kind) {
            Kind.AVAILABLE ->
                if (n.mediaType == "movie" || n.seasons.isEmpty()) w.available(name)
                else w.availableSeasons(Format.seasonList(n.seasons, lang), name, n.seasons.size == 1)
            Kind.NEW_REQUEST -> n.requester?.let { w.newRequestBy(it, name) } ?: w.newRequest(name)
            Kind.PARTIALLY_AVAILABLE -> w.partiallyAvailable(name)
            Kind.APPROVED -> w.approved(name)
            Kind.DECLINED -> w.declined(name)
            Kind.FAILED -> w.failed(name)
        }
    }

    /** Text fuer eine Mitteilung des Systems: wie in der App, aber nie mit dem Namen eines anderen Benutzers (sie steht auch auf dem Sperrbildschirm). */
    fun systemMessage(n: AppNotification, lang: String? = null): String =
        if (n.kind == Kind.NEW_REQUEST) words(lang).let { it.newRequest(it.q(n.title)) } else message(n, lang)

    /** Der Stand, den die Mitteilung meldet, in der gemeinsamen Darstellung der Seerr-Staende (fuer das Tag). */
    fun stateOf(n: AppNotification): SeerrState.State = when (n.kind) {
        Kind.AVAILABLE -> SeerrState.State.AVAILABLE
        Kind.PARTIALLY_AVAILABLE -> SeerrState.State.PARTIALLY_AVAILABLE
        Kind.APPROVED -> SeerrState.State.APPROVED
        Kind.DECLINED -> SeerrState.State.DECLINED
        Kind.FAILED -> SeerrState.State.FAILED
        Kind.NEW_REQUEST -> SeerrState.State.REQUESTED
    }

    /**
     * Was eine Mitteilung ueber ihren Titel weiss, fuer das Oeffnen: mit einem Stand, der zur Nachricht passt (AppNotification.placeholder der
     * Apple-App). "Verfuegbar" fuehrt so gleich zur Detailseite der Mediathek.
     */
    fun knownTitle(n: AppNotification): SeerrResult =
        SeerrResult(n.mediaType, n.tmdbId, n.title, null, "", n.posterPath, SeerrState.placeholderMediaStatus(stateOf(n)))

    fun knownTitle(t: Target): SeerrResult = SeerrResult(t.mediaType, t.tmdbId, t.title, null, "", t.posterPath, SeerrState.placeholderMediaStatus(t.state))

    // ---------- Hinweis "Neu verfügbar" (Apple 116.11, AvailableAnnouncement; Windows: notifications.js) ----------
    // Angefragte Titel, die ein Abgleich eben als verfuegbar erkannt hat, als Karte bzw. Stapel unter der Kopfzeile der Startseite. Was aussteht, haelt nur
    // der Speicher: nach einem Neustart der App kommt der Hinweis nicht wieder (die Eintraege bleiben unter Mitteilungen).

    /** So viele Karten zeigt der aufgeklappte Stapel hoechstens; die uebrigen stehen unter Mitteilungen. */
    const val ARRIVALS_SHOWN = 5

    /** Welche Arten der Hinweis meldet: der Titel ist da, oder erste Folgen sind da. */
    fun announcesArrival(kind: Kind): Boolean = kind == Kind.AVAILABLE || kind == Kind.PARTIALLY_AVAILABLE

    /** Die Kennungen, fuer die der Hinweis nach einem Abgleich aussteht: bisher ausstehende und die eben neu eingetragenen dieser Arten. */
    fun pendingArrivals(current: List<String>, added: List<AppNotification>): List<String> {
        val ids = current.toMutableList()
        for (n in added) if (announcesArrival(n.kind) && n.id !in ids) ids += n.id
        return ids
    }

    /**
     * Die Titel des Hinweises: ausstehend, ungelesen und von einer dieser Arten, je Titel einer (sprechen zwei Eintraege von ihm, zaehlt der neueste), in
     * der Reihenfolge der Liste (neueste zuerst). items: die Mitteilungen des Profils.
     */
    fun arrivals(pending: List<String>, items: List<AppNotification>): List<AppNotification> {
        val wanted = pending.toHashSet()
        val seen = HashSet<String>()
        return items.filter { n -> n.id in wanted && !n.read && announcesArrival(n.kind) && seen.add("${n.mediaType}-${n.tmdbId}") }
    }

    /** Die Kennungen, die mit einem Titel erledigt sind (Karte angetippt oder geschlossen): alle Eintraege zu diesem Titel. */
    fun arrivalIds(title: AppNotification, items: List<AppNotification>): Set<String> =
        items.filter { it.mediaType == title.mediaType && it.tmdbId == title.tmdbId }.mapTo(HashSet()) { it.id }

    /**
     * "jetzt", "vor 3 Minuten", "gestern", "5. November 2026" (wie die Uebersicht der Windows-App). Tage zaehlen nach dem Kalender: was gestern Abend kam, ist
     * heute frueh "gestern". Bis 1.2.127 zaehlten Bloecke von 24 Stunden, und die Angabe blieb auch in der englischen App deutsch.
     */
    fun relativeTime(date: Long, now: Long, zone: TimeZone = TimeZone.getDefault(), lang: String? = null): String {
        val english = Dates.english(lang)
        val minutes = Math.round((date - now) / 60_000.0)
        fun epochDay(ms: Long) = Dates.Day.ofEpochMillis(ms, zone).let { Dates.epochDay(it.year, it.month, it.day) }
        val days = epochDay(date) - epochDay(now)
        fun unit(n: Long, de: Pair<String, String>, en: Pair<String, String>): String {
            val count = kotlin.math.abs(n)
            val name = (if (english) en else de).let { if (count == 1L) it.first else it.second }
            return when {
                english -> if (n < 0) "$count $name ago" else "in $count $name"
                else -> "${if (n < 0) "vor" else "in"} $count $name"
            }
        }
        return when {
            minutes == 0L -> if (english) "now" else "jetzt"
            kotlin.math.abs(minutes) < 60 -> unit(minutes, "Minute" to "Minuten", "minute" to "minutes")
            days == 0L -> unit(Math.round(minutes / 60.0), "Stunde" to "Stunden", "hour" to "hours")
            days == -1L -> if (english) "yesterday" else "gestern"
            days == 1L -> if (english) "tomorrow" else "morgen"
            days == -2L && !english -> "vorgestern"
            days == 2L && !english -> "übermorgen"
            kotlin.math.abs(days) < 7 -> unit(days, "Tag" to "Tagen", "day" to "days")
            else -> Dates.format(Dates.Day.ofEpochMillis(date, zone), english)
        }
    }

    // ---------- Mitteilungen des Systems ----------
    // Lokal erzeugt, wenn ein Abgleich Neues findet und der Nutzer sie fuer das Profil eingeschaltet hat; einen Dienst, der sie von aussen schickt,
    // gibt es nicht. Vorlage: SystemNotificationMessage.swift und SystemNotificationTests der Apple-App.

    private fun sha256Hex(text: String, bytes: Int): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(bytes).joinToString("") { "%02x".format(it) }

    /** Kurze Pruefsumme (12 Zeichen) fuer die Namen der Ablage: Adresse des Servers und Kennung des Profils stehen nicht im Klartext darin. */
    fun shortHash(text: String): String = sha256Hex(text, 6)

    /** Kennwert eines Profils in Mitteilungen des Systems: laesst das Profil wiedererkennen, ohne Server oder Benutzer zu nennen (wie Apple). */
    fun profileKey(profile: String): String = sha256Hex(profile, 12)

    /**
     * Kennung der Mitteilung des Systems zu einem Eintrag: Kennwert des Profils und Kennung des Eintrags. Das System ersetzt eine Mitteilung mit
     * derselben Kennung, statt sie doppelt zu zeigen; mit dem Profil davor ersetzt nie ein Profil die eines anderen.
     */
    fun systemId(noteId: String, profile: String): String = "${profileKey(profile)}.$noteId"

    /** Wohin das Antippen einer Mitteilung des Systems fuehrt: zum Titel, im Profil, zu dem sie gehoert. Keine Adresse, keine Kennung des Benutzers. */
    data class Target(
        val id: String, val mediaType: String, val tmdbId: Int, val title: String, val profile: String, val state: SeerrState.State?,
        val posterPath: String? = null,
    ) {
        fun toJson(): String = buildJsonObject {
            put("id", id); put("mediaType", mediaType); put("tmdbId", tmdbId); put("title", title); put("profile", profile)
            put("state", stateKey(state)); posterPath?.let { put("posterPath", it) }
        }.toString()
    }

    data class SystemMessage(val id: String, val title: String, val body: String, val preview: String, val target: Target)

    /**
     * Inhalt einer Mitteilung des Systems zu einem Eintrag: derselbe Wortlaut wie in der Uebersicht, aber nie der Name eines anderen Benutzers;
     * preview fuer verborgene Inhalte (Sperrbildschirm).
     */
    fun systemNotificationOf(n: AppNotification, profile: String, lang: String? = null): SystemMessage {
        val key = profileKey(profile)
        val target = Target(n.id, n.mediaType, n.tmdbId, n.title, key, stateOf(n), n.posterPath)
        return SystemMessage("$key.${n.id}", headline(n, lang), systemMessage(n, lang), words(lang).preview, target)
    }

    private val TARGET_ID = Regex("^seerr-\\d{1,12}-[A-Za-z]{1,40}$")
    private val PROFILE_KEY = Regex("^[0-9a-f]{6,64}$")

    /** Das Ziel aus dem, was eine angetippte Mitteilung traegt; null, wenn etwas fehlt oder nicht passt (dann fuehrt das Antippen nur in die App). */
    fun targetOf(raw: JsonElement?): Target? {
        val o = raw as? JsonObject ?: return null
        fun str(k: String): String? = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = str("id") ?: return null
        if (!TARGET_ID.matches(id)) return null
        val mediaType = str("mediaType")?.takeIf { it == "movie" || it == "tv" } ?: return null
        val tmdb = (o["tmdbId"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it > 0 } ?: return null
        val title = str("title") ?: return null
        val profile = str("profile")?.takeIf { PROFILE_KEY.matches(it) } ?: return null
        val state = stateOfKey(str("state"))?.takeIf { it != SeerrState.State.PROCESSING }
        return Target(id, mediaType, tmdb, title.take(300), profile, state, str("posterPath")?.takeIf { it.isNotEmpty() }?.take(200))
    }

    fun targetOf(text: String?): Target? = text?.takeIf { it.length <= 2000 }?.let { runCatching { JellyJson.parseToJsonElement(it) }.getOrNull() }?.let(::targetOf)

    /** Gehoert die Mitteilung zum gerade aktiven Profil? Nur dann fuehrt das Antippen zum Titel: die App wechselt das Profil nicht von selbst. */
    fun belongs(target: Target?, activeProfile: String?): Boolean = target != null && activeProfile != null && profileKey(activeProfile) == target.profile

    /** Die Frage "Mitteilungen aktivieren?" nach dem Verbinden von Seerr (SystemNotificationOffer der Apple-App, Build 94): einmal je Profil und
     *  Seerr-Server, nur wenn die Mitteilungen des Systems aus sind und Android sie nicht verweigert hat. */
    fun offers(switchedOn: Boolean, offered: Boolean, denied: Boolean): Boolean = !switchedOn && !offered && !denied

    // ---------- Einstellungen ----------

    /** Womit ein Profil beginnt: in der App an, Mitteilungen des Systems erst auf Wunsch, alle Arten. */
    data class Preferences(val enabled: Boolean = true, val system: Boolean = false, val kinds: Set<Kind> = Kind.entries.toSet())

    /** Je Feld tolerant gelesen: ein unlesbares Feld faellt auf seinen Standard; eine unbekannte Art faellt aus der Auswahl, die uebrigen bleiben. */
    fun readPreferences(raw: JsonElement?): Preferences {
        val d = Preferences()
        val o = raw as? JsonObject ?: return d
        fun bool(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        val kinds = (o["kinds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.let { keys ->
            Kind.entries.filter { it.key in keys }.toSet()
        }
        return Preferences(bool("enabled") ?: d.enabled, bool("system") ?: d.system, kinds ?: d.kinds)
    }

    /** Die Einstellungen als JSON, wie sie im Bestand und in der Ablage je Profil stehen (`readPreferences` liest sie). */
    fun preferencesJson(p: Preferences): JsonObject = buildJsonObject {
        put("enabled", p.enabled); put("system", p.system)
        putJsonArray("kinds") { Kind.entries.filter { it in p.kinds }.forEach { add(JsonPrimitive(it.key)) } }
    }

    /** Darf eine Mitteilung dieser Art entstehen? Aus heisst: keine. */
    fun allows(prefs: Preferences?, kind: Kind): Boolean = prefs != null && prefs.enabled && kind in prefs.kinds

    // ---------- Ablage ----------

    private fun readItem(x: JsonElement?): AppNotification? {
        val o = x as? JsonObject ?: return null
        fun str(k: String): String? = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val kind = Kind.of(str("kind")) ?: return null
        val date = (o["date"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
        val mediaType = str("mediaType")?.takeIf { it == "movie" || it == "tv" } ?: return null
        val tmdb = (o["tmdbId"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: return null
        val seasons = (o["seasons"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull }?.take(200).orEmpty()
        return AppNotification(
            id.take(120), kind, date, (o["read"] as? JsonPrimitive)?.booleanOrNull == true, mediaType, tmdb, str("title").orEmpty().take(300),
            str("posterPath")?.take(200), seasons, str("requester")?.takeIf { it.isNotEmpty() }?.take(120),
        )
    }

    /** Der gemerkte Stand je Anfrage; ein unlesbarer gilt als nie abgeglichen (der naechste Abgleich ist dann still und meldet nichts Falsches). */
    private fun readSnapshot(raw: JsonElement?): MutableMap<Int, Seen>? {
        val o = raw as? JsonObject ?: return null
        val out = LinkedHashMap<Int, Seen>()
        for ((key, value) in o) {
            val id = key.takeIf { Regex("^\\d{1,12}$").matches(it) }?.toLongOrNull()?.takeIf { it <= Int.MAX_VALUE }?.toInt() ?: return null
            val s = value as? JsonObject ?: return null
            val state = (s["state"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val own = (s["own"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return null
            out[id] = Seen(state, own, (s["media"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull)
        }
        return out
    }

    private val newestFirst = compareByDescending<AppNotification> { it.date }

    /**
     * Die Mitteilungen eines Profils an einem Seerr-Server, samt dem zuletzt gesehenen Stand der Anfragen und den Einstellungen (NotificationStore der
     * Apple-App). text: die gespeicherte Fassung (JSON) oder null. Je Feld tolerant: ein Eintrag mit unbekannter Art faellt weg, die uebrigen bleiben;
     * ein Stand ohne lesbare Zeit des Abgleichs gilt als nie abgeglichen.
     */
    class Store(text: String? = null) {
        var items: List<AppNotification> = emptyList()
            private set
        var snapshot: Map<Int, Seen>? = null
        var lastSync: Long? = null
        var preferences: Preferences = Preferences()
            private set
        /** Die Frage nach den Mitteilungen des Systems wurde fuer dieses Profil schon gestellt. */
        var offered: Boolean = false
        private var removed: List<String> = emptyList()
        /** Neu angelegt (nichts Lesbares gespeichert): Seerr eben verbunden, unter anderer Adresse eingetragen oder die Datei unlesbar. */
        val fresh: Boolean

        init {
            val raw = text?.let { runCatching { JellyJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
            fresh = raw == null
            if (raw != null) {
                val seen = HashSet<String>()
                items = (raw["items"] as? JsonArray).orEmpty().mapNotNull(::readItem).filter { seen.add(it.id) }.sortedWith(newestFirst).take(LIMIT)
                lastSync = (raw["lastSync"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                snapshot = if (lastSync == null) null else readSnapshot(raw["snapshot"])
                preferences = readPreferences(raw["preferences"])
                offered = (raw["offered"] as? JsonPrimitive)?.booleanOrNull == true
                removed = (raw["removed"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.takeLast(REMOVED_LIMIT)
            }
        }

        val unread: Int get() = items.count { !it.read }
        /** Zahl fuer den roten Punkt und den Eintrag im Profilmenue: die ungelesenen, 0 bei ausgeschalteten Mitteilungen (die Liste zeigt weiter alles). */
        val notice: Int get() = if (preferences.enabled) unread else 0

        /**
         * Neue Einstellungen. Werden die Mitteilungen wieder eingeschaltet, beginnt der Abgleich still wie beim ersten Verbinden: der gemerkte Stand gilt
         * nicht mehr (sonst kaemen alle Aenderungen aus der ausgeschalteten Zeit auf einmal nach).
         */
        fun setPreferences(next: Preferences) {
            if (!preferences.enabled && next.enabled) {
                snapshot = null
                lastSync = null
            }
            preferences = next
        }

        /** Nimmt neue Eintraege auf; liefert die, die wirklich neu sind (nicht schon da, nicht vom Nutzer entfernt). Die neuesten LIMIT bleiben. */
        fun add(list: List<AppNotification>): List<AppNotification> {
            val known = HashSet<String>().apply { items.forEach { add(it.id) }; addAll(removed) }
            val fresh = list.filter { known.add(it.id) }
            if (fresh.isEmpty()) return emptyList()
            items = (items + fresh).sortedWith(newestFirst).take(LIMIT)
            return fresh
        }

        fun markRead(id: String, read: Boolean = true): Boolean {
            val i = items.indexOfFirst { it.id == id }
            if (i < 0 || items[i].read == read) return false
            items = items.toMutableList().also { it[i] = it[i].copy(read = read) }
            return true
        }

        /** Alle als gelesen; liefert die Kennungen, die sich geaendert haben. */
        fun markAllRead(): List<String> {
            val changed = items.filter { !it.read }.map { it.id }
            if (changed.isNotEmpty()) items = items.map { it.copy(read = true) }
            return changed
        }

        /** Entfernt einen Eintrag; er taucht bei einem spaeteren Abgleich nicht wieder auf. */
        fun remove(id: String): Boolean {
            if (items.none { it.id == id }) return false
            items = items.filter { it.id != id }
            removed = (removed + id).takeLast(REMOVED_LIMIT)
            return true
        }

        /** Entfernt alle Eintraege; wie einzeln entfernte tauchen sie nicht wieder auf. Liefert ihre Kennungen. */
        fun removeAll(): List<String> {
            val ids = items.map { it.id }
            if (ids.isEmpty()) return emptyList()
            removed = (removed + ids).takeLast(REMOVED_LIMIT)
            items = emptyList()
            return ids
        }

        fun serialize(): String = buildJsonObject {
            putJsonArray("items") {
                items.forEach { n ->
                    add(buildJsonObject {
                        put("id", n.id); put("kind", n.kind.key); put("date", n.date); put("read", n.read); put("mediaType", n.mediaType)
                        put("tmdbId", n.tmdbId); put("title", n.title); put("posterPath", n.posterPath)
                        putJsonArray("seasons") { n.seasons.forEach { add(JsonPrimitive(it)) } }
                        put("requester", n.requester)
                    })
                }
            }
            val s = snapshot
            if (s == null) put("snapshot", JsonNull) else putJsonObject("snapshot") {
                s.forEach { (id, seen) -> putJsonObject(id.toString()) { put("state", seen.state); put("own", seen.own); seen.media?.let { put("media", it) } } }
            }
            put("lastSync", lastSync)
            put("preferences", preferencesJson(preferences))
            put("offered", offered)
            putJsonArray("removed") { removed.forEach { add(JsonPrimitive(it)) } }
        }.toString()
    }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
