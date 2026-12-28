package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// Anbindung an Seerr (Jellyseerr/Overseerr): Port von src/shared/seerr.js (Vorlage: Seerr.swift, SeerrPeople.swift, SeerrRequests.swift,
// SeerrIssues.swift, SeerrQuickConnect.swift der Apple-App). Anmeldung nur mit einem Jellyfin-Konto (Sitzung connect.sid); gespeichert wird nur die
// Sitzung, nie das Passwort. Die Sitzung geht nur an den Seerr-Server (keine Weiterleitungen, kein Cookie-Speicher). Alles, was Seerr liefert,
// bekommt einen festen Typ und eine Obergrenze; Unbekanntes faellt weg.

/**
 * `code`: "OFFLINE" (keine Antwort, Netz) oder "TIMEOUT" (Frist), wenn Seerr gar nicht erreicht wurde; "QUOTA": das Kontingent reicht fuer die Anfrage
 * nicht; "NOTHING_REQUESTED": Seerr hat nichts angelegt; "QC_…" fuer Quick Connect.
 */
class SeerrError(message: String, val status: Int = 0, val code: String = "") : Exception(message) {
    /** Seerr wurde nicht erreicht: kein Netz, verweigert, Frist oder ein Zwischenrechner ohne Seerr dahinter (Apple 121.5, `SeerrError.network`). */
    val isNetworkProblem: Boolean get() = code == OFFLINE || code == TIMEOUT || ConnectionTrouble.isGatewayStatus(status)
    /** Die Adresse leitet um: mit einer Sitzung folgt die App dem nicht von selbst (`SeerrHub.troubled`). */
    val isRedirect: Boolean get() = status in 300..399

    companion object {
        const val OFFLINE = "OFFLINE"
        const val TIMEOUT = "TIMEOUT"
        const val QUOTA = "QUOTA"
        const val NOTHING_REQUESTED = "NOTHING_REQUESTED"
    }
}

/**
 * Die Seerr-Sitzung eines Profils: Adresse, Sitzung (leer nach einer verworfenen), mit welchem Konto angemeldet, dazu die zweite (externe) Adresse
 * desselben Seerr (`ServerAddresses`; gesetzt nur, wenn die Sitzung dort gilt und denselben Benutzer meldet) und die Nummer des Benutzers bei Seerr (null:
 * angemeldet vor 1.2.137 und seitdem nicht bestaetigt).
 */
@Serializable
data class SeerrAccount(
    val url: String, val cookie: String, val userName: String, val jellyfinUserId: String? = null, val alternateUrl: String? = null, val seerrUserId: Int? = null,
) {
    override fun toString() = "SeerrAccount(url=$url)"
    /**
     * Gilt die Sitzung fuer dieses Konto? Das Konto der Anmeldung, bei alten Eintraegen ohne Angabe das des Profils, und bei Seerr unter derselben Nummer,
     * sobald sie bekannt ist: ein neu aufgesetztes Seerr kennt dasselbe Jellyfin-Konto unter einer anderen, und seine Anfragen sind andere.
     */
    fun accepts(user: SeerrUser, profileUserId: String): Boolean =
        user.belongsTo(jellyfinUserId ?: profileUserId) && (seerrUserId == null || seerrUserId == user.id)
}

/**
 * Wem gehoert, was die App von Seerr zeigt und merkt: Profil, Adresse (`SeerrClient.origin`) und Nummer des Benutzers dort (null: noch nicht bekannt).
 * `account`: jedes andere Konto bekommt die naechste Zahl; zieht nur der Server oder Seerr um, bleibt sie. Daran erkennt eine Seite, ob ihr Inhalt noch gilt.
 */
data class SeerrOwner(val profile: String, val address: String, val user: Int?, val account: Int)

data class SeerrUser(val id: Int, val displayName: String, val permissions: Long, val jellyfinUserId: String) {
    /** Jellyfin nennt Kennungen mit und ohne Bindestriche. */
    fun belongsTo(jellyfinUser: String) = jellyfinUserId.isNotEmpty() && jellyfinUserId.replace("-", "").equals(jellyfinUser.replace("-", ""), ignoreCase = true)
}

/** Ein Titel, wie Suche, Listen und Filmografie ihn zeigen. roles: in der Filmografie die Rollen bzw. Aufgaben. */
data class SeerrResult(
    override val mediaType: String, val id: Int, val title: String, val year: Int?, val overview: String = "", val posterPath: String? = null,
    val status: Int = 0, val rating: Double? = null, val backdropPath: String? = null, val roles: List<PersonRules.Role> = emptyList(),
) : SearchStatus.SeerrHit, PersonRules.CreditRef {
    override val tmdbId: Int get() = id
    override val mediaStatus: Int get() = status
    val isMovie: Boolean get() = mediaType == "movie"
    val key: String get() = "$mediaType-$id"
}

data class SeerrSeason(val number: Int, val name: String, val episodes: Int, val status: Int, val status4k: Int, val airDate: String?, val posterPath: String?)
data class SeerrCastMember(val id: Int?, val name: String, val character: String, val profilePath: String?)
data class SeerrCrewMember(val id: Int?, val name: String, val roles: List<String>, val profilePath: String?)

data class SeerrDetails(
    val mediaType: String, val id: Int, val title: String, val originalTitle: String, val tagline: String, val overview: String, val year: Int?,
    val releaseDate: String, val runtime: Int?, val rating: Double?, val genres: List<String>, val posterPath: String?, val backdropPath: String?,
    val status: Int, val status4k: Int, val latestRequest: Int?, val directors: List<String>, val crew: List<SeerrCrewMember>,
    val furtherCrew: List<SeerrCrewMember>, val cast: List<SeerrCastMember>, val seasons: Int?, val episodes: Int?, val seasonList: List<SeerrSeason>,
    val seriesStatus: String, val trailerKey: String?, val seerrMediaId: Int?, val studios: List<String> = emptyList(), val networks: List<String> = emptyList(),
    /** Woran sich der Titel in der Mediathek wiederfinden laesst (`LibraryMatch`). */
    val library: LibraryMatch.Ids = LibraryMatch.Ids(),
) {
    val isMovie: Boolean get() = mediaType == "movie"
}

data class SeerrPerson(
    val id: Int, val name: String, val biography: String, val birthday: String?, val deathday: String?, val placeOfBirth: String?, val profilePath: String?,
    val department: String?,
)

data class SeerrRequest(
    val id: Int, val status: Int?, val is4k: Boolean, val created: String?, val mediaType: String, val tmdbId: Int, val mediaStatus: Int,
    val seasons: List<Int>, val readySeasons: Int, val requesterId: Int, val requesterName: String, val modifierId: Int?, val modifierName: String,
    val updated: String?, val seerrMediaId: Int?,
) {
    val facts: SeerrState.RequestFacts get() = SeerrState.RequestFacts(status, mediaStatus, mediaType, seasons, readySeasons)
}

data class SeerrRequestPage(val requests: List<SeerrRequest>, val received: Int, val asked: Int, val total: Int?)

data class SeerrIssueComment(val id: Int, val message: String, val author: String, val authorId: Int, val created: String?)

data class SeerrIssue(
    val id: Int, val type: Int?, val open: Boolean, val season: Int, val episode: Int, val created: String?, val updated: String?, val creatorId: Int,
    val creatorName: String, val mediaType: String, val tmdbId: Int, val comments: List<SeerrIssueComment>,
)

data class SeerrQuota(val limit: Int?, val remaining: Int?, val days: Int?, val restricted: Boolean)

class SeerrClient(
    baseUrl: String, val cookie: String?, private val language: () -> String = { UiLanguage.code }, private val http: OkHttpClient = SHARED, origin: String? = null,
    /** Eine Anfrage erreichte Seerr nicht (wie bei `JellyfinClient`). */
    private val onTrouble: ((SeerrClient) -> Unit)? = null,
    /** So lange darf jede Anfrage mindestens dauern (`checking`). */
    private val patienceMs: Long = 0,
) {
    val baseUrl: String = baseUrl.trimEnd('/')
    /** Die Adresse, unter der dieses Seerr gefuehrt wird (seine erste, `SeerrAccount.url`); `baseUrl` ist die gerade benutzte (wie `JellyfinClient.origin`). */
    val origin: String = (origin ?: baseUrl).trimEnd('/')
    /** Dieselbe Verbindung fuer ihre eigene Pruefung (`Http.checking`): was dabei scheitert, stoesst keine weitere an. */
    val checking: SeerrClient by lazy { SeerrClient(this.baseUrl, cookie, language, Http.checking, this.origin, patienceMs = ServerAddresses.LATE_MS) }
    /** Was ueber diese Verbindung zuletzt nicht zu laden war. */
    val failedLoads = FailedLoads()

    companion object {
        private val SHARED: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
        private val JSON_TYPE = "application/json".toMediaType()

        /** Arten eines Problems (Seerr: 1 Video, 2 Ton, 3 Untertitel, 4 Sonstiges), Namen in der Sprache der App. */
        fun issueTypes(): Map<Int, String> = mapOf(1 to "Video", 2 to t("Ton", "Audio"), 3 to t("Untertitel", "Subtitles"), 4 to t("Sonstiges", "Other"))
        private fun t(de: String, en: String) = UiLanguage.text(de, en)
        private val CONTENT_PATHS = listOf("/search", "/discover/", "/movie/", "/tv/", "/person/", "/collection/", "/genres/")
        private val TMDB_PATH = Regex("^/[A-Za-z0-9_-]{8,64}\\.(?:jpg|jpeg|png|webp)$")
        private val TMDB_SIZES = setOf("w154", "w185", "w342", "w500", "w780", "w1280", "h632")

        private val ADDRESS_REST = Regex("/api(/v1)?/?$", RegexOption.IGNORE_CASE)

        /** Entfernt Pfadreste wie /api/v1 und schliessende Schraegstriche. */
        fun normalizeUrl(input: String?): String = address { ServerAddress.normalize(input.orEmpty(), ADDRESS_REST) }

        /** Ohne Schema: https, dann http, dann http mit dem Standardport 5055. */
        fun candidateUrls(input: String?): List<String> = address { ServerAddress.candidates(input.orEmpty(), ADDRESS_REST, 5055) }

        private fun <T> address(read: () -> T): T = try { read() } catch (e: ServerAddress.AddressException) {
            throw SeerrError(if (e.problem == ServerAddress.Problem.MISSING) t("Seerr-Adresse fehlt", "Seerr address missing")
                else t("Ungültige Seerr-Adresse", "Invalid Seerr address"))
        }

        /** Bild von TMDB, nur bekannte Groessen und harmlose Dateinamen. */
        fun imageUrl(size: String, path: String?): String? =
            if (size in TMDB_SIZES && path != null && TMDB_PATH.matches(path)) "https://image.tmdb.org/t/p/$size$path" else null

        /** Ruft auf und liest die Antwort mit `read` (`Call.read`); was das Netz dabei wirft, auch mitten in der Antwort, wird ein `SeerrError`. */
        private suspend fun <T> call(http: OkHttpClient, request: Request, timeoutMs: Long, read: (Response) -> T): T {
            val c = http.newCall(request)
            c.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            return try {
                c.read(read)
            } catch (e: InterruptedIOException) {
                throw SeerrError(t("Zeitüberschreitung bei der Anfrage an Seerr", "The request to Seerr timed out"), code = SeerrError.TIMEOUT)
            } catch (e: IOException) {
                throw SeerrError(t("Netzwerkfehler", "Network error") + ": ${e.message ?: e.javaClass.simpleName}", code = SeerrError.OFFLINE)
            }
        }

        /** Nur fuer `probe`: die oeffentliche Frage ohne Sitzung folgt Umleitungen (http auf https, umgezogen), alles Angemeldete keiner. */
        private val PROBING: OkHttpClient by lazy { SHARED.newBuilder().followRedirects(true).followSslRedirects(true).build() }
        private val PATIENT: OkHttpClient by lazy { Http.checking.newBuilder().followRedirects(true).followSslRedirects(true).build() }
        private const val STATUS_PATH = "/api/v1/status"

        /** `probe` fuer eine bekannte Adresse: ihre Antwort darf spaet kommen (`LateAnswer`). */
        suspend fun probeKnown(address: String): String = probe(address, PATIENT, ServerAddresses.LATE_MS)

        /**
         * Findet einen erreichbaren Seerr-Server (GET /api/v1/status ist oeffentlich) und liefert die Adresse, unter der er geantwortet hat: leitet die
         * eingegebene um, die, zu der sie fuehrt.
         */
        suspend fun probe(input: String, http: OkHttpClient = PROBING, timeoutMs: Long = 6_000): String {
            var last: Exception? = null
            for (url in candidateUrls(input)) {
                try {
                    return call(http, Request.Builder().url(url + STATUS_PATH).header("Accept", "application/json").build(), timeoutMs) { r ->
                        if (!r.isSuccessful) throw SeerrError(t("Server antwortet mit ${r.code}", "Server responds with ${r.code}"), r.code)
                        val info = runCatching { JellyJson.parseToJsonElement(r.body?.string().orEmpty()) }.getOrNull() as? JsonObject
                        val found = if (r.priorResponse == null) url else ServerAddresses.answered(r.hops(), STATUS_PATH)
                        if (found == null || (info?.get("version") as? JsonPrimitive)?.isString != true) {
                            throw SeerrError(t("Das ist kein Seerr-Server", "This isn’t a Seerr server"))
                        }
                        found
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    last = e
                }
            }
            throw SeerrError(t("Seerr nicht erreichbar", "Can’t reach Seerr") + (last?.message?.let { ": $it" } ?: ""),
                code = if ((last as? SeerrError)?.isNetworkProblem == true) SeerrError.OFFLINE else "")
        }

        /** Der Wert des Session-Cookies connect.sid aus der Antwort. */
        fun sessionCookie(r: Response): String? = r.headers("Set-Cookie").firstNotNullOfOrNull { Regex("(?:^|[\\s,])connect\\.sid=([^;,\\s]+)").find(it)?.groupValues?.get(1) }

        /** Seerr nennt keinen Grund: nur die Zahl der Antwort, als Satz. */
        private fun unexpected(code: Int) = t("Seerr antwortet mit HTTP $code", "Seerr responded with HTTP $code")

        /** Anmeldung mit dem Jellyfin-Konto: die Sitzung. Das Passwort geht nur an Seerr und wird nirgends behalten. */
        suspend fun loginWithJellyfin(baseUrl: String, username: String, password: String, http: OkHttpClient = SHARED): String {
            val body = buildJsonObject { put("username", username); put("password", password) }.toString().toRequestBody(JSON_TYPE)
            return call(http, Request.Builder().url("$baseUrl/api/v1/auth/jellyfin").post(body).header("Accept", "application/json").build(), 20_000) { r ->
                if (!r.isSuccessful) throw SeerrError(if (r.code == 401 || r.code == 403) t("Anmeldung bei Seerr abgelehnt (Benutzername oder Passwort?)",
                    "Seerr rejected the sign-in (username or password?)") else unexpected(r.code), r.code)
                sessionCookie(r) ?: throw SeerrError(t("Seerr hat keine Sitzung geliefert", "Seerr didn’t return a session"))
            }
        }

        // ---------- Quick Connect ueber Seerr (SeerrQuickConnect der Apple-App; Seerr ab 3.4) ----------

        /** Meldungen zu Quick Connect ueber Seerr, in der Sprache der App. */
        fun qcProblems(): Map<String, String> = mapOf(
            "notAllowed" to t("Ohne Passwort geht es nur über eine https-Adresse oder im Heimnetz. Melde dich hier mit Konto und Passwort an.",
                "Signing in without a password only works with an https address or on your home network. Sign in here with your account and password."),
            "unsupported" to t("Dieser Seerr-Server bietet Quick Connect nicht an. Melde dich mit Konto und Passwort an.",
                "This Seerr server doesn’t offer Quick Connect. Sign in with your account and password."),
            "unavailable" to t("Quick Connect ist am Jellyfin-Server gerade nicht möglich. Melde dich mit Konto und Passwort an.",
                "Quick Connect isn’t available on the Jellyfin server right now. Sign in with your account and password."),
            "denied" to t("Seerr lässt dieses Konto nicht zu. Der Verwalter muss es bei Seerr freigeben.",
                "Seerr doesn’t allow this account. An administrator needs to grant it access in Seerr."),
            "invalidAnswer" to t("Seerr hat keine gültige Antwort geliefert. Melde dich mit Konto und Passwort an.",
                "Seerr didn’t return a valid response. Sign in with your account and password."),
            "foreignAccount" to t("Seerr hat ein anderes Konto angemeldet als das dieses Profils. Die Anmeldung wurde verworfen.",
                "Seerr signed in a different account than this profile’s. The sign-in was discarded."),
        )
        fun qcProblem(kind: String) = SeerrError(qcProblems().getValue(kind), code = "QC_$kind")
        fun validQuickCode(c: String?) = c != null && Regex("^[0-9]{4,12}$").matches(c)
        fun validQuickSecret(s: String?) = s != null && Regex("^[0-9a-fA-F]{8,128}$").matches(s)
        /** Automatisch bestaetigt wird nur ueber eine verschluesselte Adresse oder im Heimnetz. */
        fun quickConnectAllowed(seerrUrl: String?, onHomeNetwork: Boolean?) = seerrUrl.orEmpty().startsWith("https:", ignoreCase = true) || onHomeNetwork == true

        private suspend fun <T> quickCall(http: OkHttpClient, baseUrl: String, step: String, secret: String?, read: (Response) -> T): T {
            val body = (secret?.let { buildJsonObject { put("secret", it) }.toString() } ?: "").toRequestBody(if (secret != null) JSON_TYPE else null)
            return call(http, Request.Builder().url("$baseUrl/api/v1/auth/jellyfin/quickconnect/$step").post(body).header("Accept", "application/json").build(), 20_000, read)
        }

        suspend fun quickConnectInitiate(baseUrl: String, http: OkHttpClient = SHARED): Pair<String, String> = quickCall(http, baseUrl, "initiate", null) { r ->
            if (!r.isSuccessful) throw qcProblem(if (r.code in listOf(403, 404, 405)) "unsupported" else "unavailable")
            val o = runCatching { JellyJson.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject }.getOrNull()
            val code = o?.str("code")
            val secret = o?.str("secret")
            if (!validQuickCode(code) || !validQuickSecret(secret)) throw qcProblem("invalidAnswer")
            code!! to secret!!
        }

        suspend fun quickConnectAuthenticate(baseUrl: String, secret: String, http: OkHttpClient = SHARED): String = quickCall(http, baseUrl, "authenticate", secret) { r ->
            if (!r.isSuccessful) throw qcProblem(if (r.code == 403) "denied" else if (r.code == 404 || r.code == 405) "unsupported" else "unavailable")
            sessionCookie(r) ?: throw SeerrError(t("Seerr hat keine Sitzung geliefert", "Seerr didn’t return a session"))
        }

        // ---------- Lesen ----------

        private fun JsonObject.el(k: String): JsonElement? = this[k]?.takeIf { it !is JsonNull }
        fun JsonObject.str(k: String, max: Int = 4000): String? = (el(k) as? JsonPrimitive)?.takeIf { it.isString }?.content?.take(max)
        private fun JsonObject.text(k: String, max: Int = 4000): String = str(k, max).orEmpty()
        private fun JsonObject.num(k: String): Double? = (el(k) as? JsonPrimitive)?.let { p -> p.doubleOrNull ?: p.content.toDoubleOrNull() }?.takeIf { it.isFinite() }
        private fun JsonObject.int(k: String): Int? = num(k)?.takeIf { it == Math.floor(it) && it in -2e9..2e9 }?.toInt()
        private fun JsonObject.obj(k: String): JsonObject? = el(k) as? JsonObject
        private fun JsonObject.arr(k: String): List<JsonObject> = (el(k) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        private fun JsonObject.bool(k: String): Boolean? = (el(k) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        private fun path(v: String?) = v?.takeIf { TMDB_PATH.matches(it) }
        private fun yearOf(d: String?) = d?.takeIf { Regex("^\\d{4}").containsMatchIn(it) }?.take(4)?.toInt()
        private fun nameOf(u: JsonObject?) = u?.let { (it.str("displayName", 120) ?: "").ifEmpty { it.str("jellyfinUsername", 120) ?: "" }.ifEmpty { it.str("username", 120) ?: "" } }.orEmpty()
        private fun day(v: String?) = v?.takeIf { Regex("^\\d{4}-\\d{2}-\\d{2}").containsMatchIn(it) }?.take(10)

        /** Ein Suchergebnis; Personen und Unbekanntes ergeben null. */
        fun parseResult(r: JsonObject?, fallbackType: String? = null): SeerrResult? {
            r ?: return null
            val type = r.str("mediaType") ?: fallbackType
            if (type != "movie" && type != "tv") return null
            val movie = type == "movie"
            val title = (if (movie) r.str("title") ?: r.str("originalTitle") else r.str("name") ?: r.str("originalName")) ?: return null
            val id = r.int("id") ?: return null
            val rating = r.num("voteAverage")?.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 }
            return SeerrResult(type, id, title.take(300), yearOf(if (movie) r.str("releaseDate") else r.str("firstAirDate")), r.text("overview"),
                path(r.str("posterPath")), r.obj("mediaInfo")?.int("status") ?: 0, rating, path(r.str("backdropPath")))
        }

        private fun crew(d: JsonObject, movie: Boolean): Pair<List<SeerrCrewMember>, List<SeerrCrewMember>> {
            val raw = d.obj("credits")?.arr("crew").orEmpty()
            fun entry(c: JsonObject, role: String) = c.str("name", 120)?.takeIf { it.isNotEmpty() }?.let {
                SeerrCrewMember(c.int("id"), it, listOf(role), path(c.str("profilePath") ?: c.str("profile_path")))
            }
            fun identity(c: SeerrCrewMember) = c.id?.let { "id-$it" } ?: "name-${c.name}"
            fun merged(list: List<SeerrCrewMember?>, limit: Int): List<SeerrCrewMember> {
                val byKey = linkedMapOf<String, SeerrCrewMember>()
                for (c in list.filterNotNull()) {
                    val k = identity(c)
                    val e = byKey[k] ?: c.copy(roles = emptyList())
                    byKey[k] = e.copy(roles = (e.roles + c.roles).distinct())
                }
                return byKey.values.take(limit)
            }
            fun jobs(wanted: List<String>, role: String, limit: Int) = merged(raw.filter { it.str("job") in wanted }.map { entry(it, role) }, limit)
            val creators = if (movie) emptyList() else d.arr("createdBy").take(3).map { entry(it, "creator") }
            val lead = merged(creators + jobs(listOf("Director"), "director", 3) + jobs(listOf("Screenplay", "Writer", "Story", "Teleplay"), "writer", 3), 5)
            val known = lead.map(::identity).toSet()
            val further = (jobs(listOf("Producer", "Executive Producer"), "producer", 2) + jobs(listOf("Original Music Composer", "Music"), "music", 1)).filter { identity(it) !in known }
            return lead to further
        }

        /** Staffeln mit Stand (ohne Extras); angefragte Staffeln stehen zunaechst nur in den Anfragen und gelten als angefragt, solange nicht abgelehnt. */
        private fun seasons(d: JsonObject): List<SeerrSeason> {
            val info = d.obj("mediaInfo")
            val known = info?.arr("seasons").orEmpty().mapNotNull { s -> s.int("seasonNumber")?.let { it to ((s.int("status") ?: 0) to (s.int("status4k") ?: 0)) } }.toMap()
            val requested = mutableSetOf<Int>()
            val requested4k = mutableSetOf<Int>()
            for (r in info?.arr("requests").orEmpty()) {
                if (r.int("status") == SeerrState.Request.DECLINED) continue
                for (s in r.arr("seasons")) s.int("seasonNumber")?.let { (if (r.bool("is4k") == true) requested4k else requested) += it }
            }
            val pending = SeerrState.Media.PENDING
            return d.arr("seasons").mapNotNull { s ->
                val n = s.int("seasonNumber")?.takeIf { it > 0 } ?: return@mapNotNull null
                SeerrSeason(n, s.text("name", 120), s.int("episodeCount") ?: 0,
                    maxOf(known[n]?.first ?: 0, if (n in requested) pending else 0), maxOf(known[n]?.second ?: 0, if (n in requested4k) pending else 0),
                    s.str("airDate")?.takeIf { Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it) }, path(s.str("posterPath")))
            }.sortedBy { it.number }
        }

        private fun latestRequest(d: JsonObject): Int? {
            val list = d.obj("mediaInfo")?.arr("requests").orEmpty().filter { it.bool("is4k") != true && it.int("id") != null }
            val s = list.maxByOrNull { it.int("id")!! }?.int("status") ?: return null
            return s.takeIf { it in 1..5 }
        }

        private fun trailerKey(list: List<JsonObject>): String? {
            val vids = list.filter { it.str("site") == "YouTube" && Regex("^[A-Za-z0-9_-]{11}$").matches(it.str("key").orEmpty()) }
            return (vids.firstOrNull { it.str("type") == "Trailer" } ?: vids.firstOrNull { it.str("type") == "Teaser" })?.str("key")
        }

        fun parseDetails(mediaType: String, d: JsonObject?): SeerrDetails? {
            if ((mediaType != "movie" && mediaType != "tv") || d == null) return null
            val id = d.int("id") ?: return null
            val movie = mediaType == "movie"
            val title = (if (movie) d.str("title", 300) ?: d.str("originalTitle", 300) else d.str("name", 300) ?: d.str("originalName", 300)).orEmpty()
            if (title.isEmpty()) return null
            val original = (if (movie) d.str("originalTitle", 300) else d.str("originalName", 300)).orEmpty()
            val date = (if (movie) d.str("releaseDate") else d.str("firstAirDate")).orEmpty().take(10)
            fun names(list: List<JsonObject>, max: Int) = list.mapNotNull { it.str("name", 120)?.takeIf { n -> n.isNotEmpty() } }.take(max)
            val (lead, further) = crew(d, movie)
            val rating = d.num("voteAverage")?.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 }
            val runtime = if (movie) d.int("runtime") else ((d.el("episodeRunTime") as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.doubleOrNull?.roundToInt()
            return SeerrDetails(
                mediaType, id, title, if (original.isNotEmpty() && original != title) original else "", d.text("tagline", 300), d.text("overview"), yearOf(date),
                if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) date else "", runtime?.takeIf { it > 0 }, rating, names(d.arr("genres"), 6),
                path(d.str("posterPath")), path(d.str("backdropPath")), d.obj("mediaInfo")?.int("status") ?: 0, d.obj("mediaInfo")?.int("status4k") ?: 0,
                latestRequest(d), if (movie) names(d.obj("credits")?.arr("crew").orEmpty().filter { it.str("job") == "Director" }, 3) else names(d.arr("createdBy"), 3),
                lead, further,
                d.obj("credits")?.arr("cast").orEmpty().mapNotNull { c ->
                    c.str("name", 120)?.takeIf { it.isNotEmpty() }?.let { SeerrCastMember(c.int("id"), it, c.text("character", 120), path(c.str("profilePath"))) }
                }.take(20),
                if (movie) null else d.int("numberOfSeasons"), if (movie) null else d.int("numberOfEpisodes"), if (movie) emptyList() else seasons(d),
                if (movie) "" else d.text("status", 60), trailerKey(d.arr("relatedVideos")), d.obj("mediaInfo")?.int("id"),
                names(d.arr("productionCompanies"), 3), if (movie) emptyList() else names(d.arr("networks"), 3), libraryIds(d),
            )
        }

        /**
         * Woran sich der Titel in der Mediathek wiederfinden laesst (seerr.js `library`, Apple 109.4): die Kennung des Eintrags beim Jellyfin-Server,
         * die Seerr nach seinem Abgleich fuehrt, die IMDb-Kennung und die TVDB-Nummer. Was nicht die erwartete Form hat, entfaellt.
         */
        private fun libraryIds(d: JsonObject): LibraryMatch.Ids {
            val info = d.obj("mediaInfo")
            val ext = d.obj("externalIds")
            return LibraryMatch.Ids(
                jellyfinId = info?.str("jellyfinMediaId", 64)?.takeIf { Regex("^[\\w-]{1,64}$").matches(it) },
                imdb = (ext?.str("imdbId", 20) ?: d.str("imdbId", 20))?.takeIf { Regex("^tt\\d{1,12}$").matches(it) },
                tvdb = (ext?.int("tvdbId") ?: info?.int("tvdbId"))?.takeIf { it > 0 },
            )
        }

        fun parseUser(d: JsonObject?): SeerrUser? {
            d ?: return null
            val id = d.int("id") ?: return null
            val perms = d.num("permissions")?.takeIf { it >= 0 && it == Math.floor(it) }?.toLong() ?: 0L
            return SeerrUser(id, nameOf(d), perms, d.str("jellyfinUserId", 64).orEmpty())
        }

        fun parsePerson(id: Int, d: JsonObject?): SeerrPerson? {
            val name = d?.str("name", 200)?.trim().orEmpty()
            if (name.isEmpty() || id <= 0) return null
            return SeerrPerson(id, name, d!!.text("biography", 12000).trim(), d.str("birthday", 10)?.takeIf { it.isNotEmpty() },
                d.str("deathday", 10)?.takeIf { it.isNotEmpty() }, d.str("placeOfBirth", 200)?.takeIf { it.isNotEmpty() }, path(d.str("profilePath")),
                d.str("knownForDepartment", 60)?.takeIf { it.isNotEmpty() })
        }

        private val CREW_JOBS = mapOf("Director" to "director", "Co-Director" to "director", "Screenplay" to "writer", "Writer" to "writer", "Story" to "writer",
            "Teleplay" to "writer", "Novel" to "source", "Characters" to "source", "Producer" to "producer", "Executive Producer" to "producer",
            "Co-Producer" to "producer", "Original Music Composer" to "music", "Music" to "music", "Director of Photography" to "camera", "Editor" to "editing",
            "Creator" to "creator")
        private val CREW_DEPARTMENTS = mapOf("Directing" to "director", "Writing" to "writer", "Production" to "producer", "Sound" to "sound", "Camera" to "camera",
            "Editing" to "editing", "Art" to "art", "Costume & Make-Up" to "costume", "Visual Effects" to "effects", "Lighting" to "lighting", "Acting" to "acting",
            "Crew" to "crew")

        /** Aufgabe im Stab: Schluessel der gaengigen Aufgaben (sonst des Gewerks, wenn keine Aufgabe genannt ist), sonst der Text, wie Seerr ihn nennt. */
        fun crewRole(job: String?, department: String?): PersonRules.Role? {
            val j = job.orEmpty().take(120).trim()
            val d = department.orEmpty().take(120).trim()
            CREW_JOBS[j]?.let { return PersonRules.Role(key = it) }
            if (j.isEmpty()) CREW_DEPARTMENTS[d]?.let { return PersonRules.Role(key = it) }
            val raw = j.ifEmpty { d }
            return if (raw.isNotEmpty()) PersonRules.Role(text = raw) else null
        }

        /** Filmografie: vor der Kamera Filme und Serien, dahinter die Mitwirkung; je Titel ein Eintrag, das Bekannteste zuerst. */
        fun parseFilmography(raw: JsonObject?): PersonRules.Filmography<SeerrResult> {
            fun merged(list: List<JsonObject>, roleOf: (JsonObject) -> PersonRules.Role?): List<SeerrResult> {
                data class E(val r: SeerrResult, val votes: Int, val index: Int)
                val byKey = linkedMapOf<String, E>()
                for (o in list) {
                    val n = parseResult(o) ?: continue
                    val role = roleOf(o)
                    val e = byKey[n.key] ?: E(n, o.int("voteCount") ?: 0, byKey.size)
                    byKey[n.key] = if (role != null && e.r.roles.none { (role.key != null && it.key == role.key) || (role.key == null && it.text == role.text) })
                        e.copy(r = e.r.copy(roles = e.r.roles + role)) else e
                }
                return byKey.values.sortedWith(compareByDescending<E> { it.votes }.thenBy { it.index }).map { it.r }
            }
            val acting = merged(raw?.arr("cast").orEmpty()) { o -> o.str("character", 200)?.trim()?.takeIf { it.isNotEmpty() }?.let { PersonRules.Role(text = it) } }
            return PersonRules.Filmography(acting.filter { it.isMovie }, acting.filter { !it.isMovie },
                merged(raw?.arr("crew").orEmpty()) { o -> crewRole(o.str("job"), o.str("department")) })
        }

        fun parseRequest(r: JsonObject?): SeerrRequest? {
            r ?: return null
            val id = r.int("id")?.takeIf { it > 0 } ?: return null
            val m = r.obj("media") ?: return null
            val type = m.str("mediaType") ?: r.str("type")
            val tmdb = m.int("tmdbId") ?: return null
            if (type != "movie" && type != "tv") return null
            val is4k = r.bool("is4k") == true
            val status = r.int("status")?.takeIf { it in 1..5 }
            val asked = r.arr("seasons").filter { it.int("seasonNumber") != null }
            val by = r.obj("requestedBy")
            return SeerrRequest(id, status, is4k, r.str("createdAt"), type, tmdb, (if (is4k) m.int("status4k") else m.int("status")) ?: 0,
                asked.mapNotNull { it.int("seasonNumber") }.distinct().sorted(), asked.count { it.int("status") == SeerrState.Request.COMPLETED },
                by?.int("id") ?: 0, nameOf(by), r.obj("modifiedBy")?.int("id"), nameOf(r.obj("modifiedBy")), r.str("updatedAt"), m.int("id"))
        }

        fun parseIssue(r: JsonObject?): SeerrIssue? {
            r ?: return null
            val id = r.int("id")?.takeIf { it > 0 } ?: return null
            val m = r.obj("media") ?: return null
            val type = m.str("mediaType")
            val tmdb = m.int("tmdbId") ?: return null
            if (type != "movie" && type != "tv") return null
            val comments = r.arr("comments").filter { it.int("id") != null && it.str("message") != null }
                .map { c -> SeerrIssueComment(c.int("id")!!, c.text("message", 4000), nameOf(c.obj("user")), c.obj("user")?.int("id") ?: 0, c.str("createdAt")) }
                .sortedBy { it.id }
            return SeerrIssue(id, r.int("issueType"), r.int("status") != 2, r.int("problemSeason") ?: 0, r.int("problemEpisode") ?: 0, r.str("createdAt"),
                r.str("updatedAt"), r.obj("createdBy")?.int("id") ?: 0, nameOf(r.obj("createdBy")), type, tmdb, comments)
        }

        fun parseQuota(q: JsonObject?): Pair<SeerrQuota, SeerrQuota> {
            fun one(x: JsonObject?) = SeerrQuota(x?.int("limit")?.takeIf { it > 0 }, x?.int("remaining")?.takeIf { it >= 0 }, x?.int("days")?.takeIf { it > 0 },
                x?.bool("restricted") == true)
            return one(q?.obj("movie")) to one(q?.obj("tv"))
        }

        private fun lang(value: String?): String = Regex("^([a-z]{2,3})(?:[-_]|$)", RegexOption.IGNORE_CASE).find(value.orEmpty().trim())?.groupValues?.get(1)?.lowercase().orEmpty()
    }

    // ---------- Anfragen an Seerr ----------

    /** Eine Anfrage an /api/v1; Texte (Titel, Handlung, Personen) in der Sprache der App. Fehler mit dem Grund, den Seerr nennt. */
    suspend fun request(method: String, path: String, query: Map<String, Any?> = emptyMap(), body: JsonElement? = null, timeoutMs: Long = 20_000): JsonElement? {
        val q = query.toMutableMap()
        if (method == "GET" && CONTENT_PATHS.any { path.startsWith(it) } && q["language"] == null) lang(language()).takeIf { it.isNotEmpty() }?.let { q["language"] = it }
        val url = ("$baseUrl/api/v1$path").toHttpUrlOrNull()?.newBuilder()?.apply {
            for ((k, v) in q) if (v != null && v.toString().isNotEmpty()) addQueryParameter(k, v.toString())
            // Seerr nimmt Sonderzeichen nur kodiert an (sonst 400); OkHttp laesst allein den Stern stehen ("M*A*S*H")
            build().encodedQuery?.let { encodedQuery(it.replace("*", "%2A")) }
        }?.build() ?: throw SeerrError(t("Ungültige Seerr-Adresse", "Invalid Seerr address"))
        val rb = Request.Builder().url(url).header("Accept", "application/json")
        cookie?.takeIf { it.isNotEmpty() }?.let { rb.header("Cookie", "connect.sid=$it") }
        when (method) {
            "GET" -> rb.get()
            "DELETE" -> if (body != null) rb.delete(body.toString().toRequestBody(JSON_TYPE)) else rb.delete()
            else -> rb.method(method, (body?.toString() ?: "{}").toRequestBody(JSON_TYPE))
        }
        return try {
            failedLoads.track(method, url.toString()) { call(http, rb.build(), maxOf(timeoutMs, patienceMs)) { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    val message = runCatching { (JellyJson.parseToJsonElement(text) as? JsonObject)?.str("message") }.getOrNull().orEmpty()
                    // "Series Quota exceeded." bzw. "Movie Quota exceeded.": derselbe Stand wie ohne das Recht dazu, nur der Satz nennt den Grund
                    if (r.code == 403 && message.contains("Quota exceeded", ignoreCase = true))
                        throw SeerrError(t("Das Kontingent reicht dafür nicht.", "That’s more than the request limit allows."), 403, SeerrError.QUOTA)
                    throw SeerrError(if (r.code == 409) t("Bereits angefragt", "Already requested")
                        else message.ifEmpty { if (r.code == 404) t("Nicht gefunden", "Not found") else unexpected(r.code) }, r.code)
                }
                if (r.code == 204 || text.isBlank()) return@call null
                // Eine Webseite statt der Antwort: davor steht etwas anderes als Seerr, meist die Anmeldeseite eines WLANs (wie JellyfinError.Code.NOT_JELLYFIN)
                val page = r.header("Content-Type").orEmpty().contains("text/html", ignoreCase = true)
                (if (page) null else runCatching { JellyJson.parseToJsonElement(text) }.getOrNull())
                    ?: throw SeerrError(t("Unerwartete Antwort von Seerr", "Unexpected response from Seerr"), code = if (page) SeerrError.OFFLINE else "")
            } }
        } catch (e: SeerrError) {
            if (ConnectionTrouble.isConnectionError(e)) onTrouble?.invoke(this)
            throw if ((e.status == 401 || e.status == 403) && e.code != SeerrError.QUOTA) refusal(path) else e
        }
    }

    /**
     * Was eine Ablehnung heisst. Ohne gueltige Sitzung antwortet Seerr genauso wie ohne das Recht dazu (403, server/middleware/auth.ts), und manche Aktion ohne
     * Recht lehnt es mit 401 ab (Seerr 3.5.1). Erst /auth/me trennt beides: in der App heisst 401 immer, dass die Anmeldung abgelaufen ist, und 403, dass Seerr
     * es diesem Konto nicht erlaubt. Kommt die Nachfrage nicht an, bleibt es bei der Ablehnung.
     */
    private suspend fun refusal(path: String): SeerrError {
        val expired = path == "/auth/me" || try { request("GET", "/auth/me"); false } catch (e: SeerrError) { e.status == 401 }
        return if (expired) SeerrError(t("Seerr-Anmeldung abgelaufen", "Seerr sign-in expired"), 401)
            else SeerrError(t("Keine Berechtigung oder Kontingent erreicht", "No permission, or quota reached"), 403)
    }

    private suspend fun obj(method: String, path: String, query: Map<String, Any?> = emptyMap(), body: JsonElement? = null, timeoutMs: Long = 20_000) =
        request(method, path, query, body, timeoutMs) as? JsonObject

    /** Angemeldeter Benutzer mit Rechten (prueft zugleich die Sitzung). */
    suspend fun me(timeoutMs: Long = 20_000): SeerrUser = parseUser(obj("GET", "/auth/me", timeoutMs = timeoutMs)) ?: throw SeerrError(t("Seerr hat keinen Benutzer gemeldet", "Seerr didn’t return a user"))

    suspend fun logout() {
        if (cookie.isNullOrEmpty()) return
        try { request("POST", "/auth/logout", timeoutMs = 5_000) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    suspend fun search(query: String, page: Int = 1): List<SeerrResult> =
        obj("GET", "/search", mapOf("query" to query, "page" to page))?.arr("results").orEmpty().mapNotNull { parseResult(it) }

    suspend fun details(mediaType: String, id: Int): SeerrDetails {
        check(mediaType, id)
        return parseDetails(mediaType, obj("GET", "/$mediaType/$id")) ?: throw SeerrError(t("Unerwartete Antwort von Seerr", "Unexpected response from Seerr"))
    }

    /** Titel, Jahr, Bild und Stand eines Titels (Plakate der Anfragen). */
    suspend fun media(mediaType: String, id: Int): SeerrResult? {
        check(mediaType, id)
        return parseResult(obj("GET", "/$mediaType/$id"), mediaType)
    }

    private fun check(mediaType: String, id: Int) {
        if (mediaType != "movie" && mediaType != "tv") throw SeerrError(t("Unbekannter Medientyp", "Unknown media type"))
        if (id <= 0) throw SeerrError(t("Ungültige Titel-ID", "Invalid title ID"))
    }

    /**
     * Eine Anfrage: ein Film oder die gewaehlten Staffeln (ohne: alle). Immer eine allgemeine Anfrage, nie 4K. Bleibt von den Staffeln keine uebrig, antwortet
     * Seerr mit Erfolg (202), legt aber nichts an.
     */
    suspend fun requestMedia(mediaType: String, id: Int, seasons: List<Int>? = null) {
        check(mediaType, id)
        val chosen = if (mediaType == "tv" && seasons != null) seasons.filter { it in 1..999 }.distinct().sorted().also { if (it.isEmpty()) throw SeerrError(t("Keine Staffel gewählt", "No season selected")) } else null
        val body = buildJsonObject {
            put("mediaType", mediaType); put("mediaId", id); put("is4k", false)
            if (mediaType == "tv") { if (chosen == null) put("seasons", "all") else putJsonArray("seasons") { chosen.forEach { add(JsonPrimitive(it)) } } }
        }
        if (obj("POST", "/request", body = body)?.int("id") == null) throw SeerrError(
            t("Seerr nennt dazu keine Staffel, die sich anfragen lässt.", "Seerr doesn’t list a season you can request."), code = SeerrError.NOTHING_REQUESTED)
    }

    suspend fun requestPage(userId: Int? = null, skip: Int = 0, take: Int = 50): SeerrRequestPage {
        val t = take.coerceIn(1, 1000)
        val r = obj("GET", "/request", mapOf("take" to t, "skip" to maxOf(0, skip), "filter" to "all", "sort" to "added", "requestedBy" to userId?.takeIf { it > 0 }))
        val raw = r?.arr("results").orEmpty()
        return SeerrRequestPage(raw.mapNotNull { parseRequest(it) }, (r?.el("results") as? JsonArray)?.size ?: 0, t, r?.obj("pageInfo")?.int("results")?.takeIf { it >= 0 })
    }

    /** Genehmigen, ablehnen, erneut versuchen, zurueckziehen oder entfernen (Seerr prueft die Rechte selbst). */
    suspend fun requestAction(id: Int, action: String) {
        if (id <= 0) throw SeerrError(t("Ungültige Anfrage", "Invalid request"))
        when (action) {
            "approve" -> request("POST", "/request/$id/approve")
            "decline" -> request("POST", "/request/$id/decline")
            "retry" -> request("POST", "/request/$id/retry")
            "withdraw", "remove" -> request("DELETE", "/request/$id")
            else -> throw SeerrError(t("Unbekannte Aktion", "Unknown action"))
        }
    }

    /**
     * Setzt den Stand eines Titels bei Seerr auf "verfuegbar". seasons: die Staffeln einer Serie, die damit da sind (wie Apple und Windows); ohne sie blieben
     * die angefragten Staffeln bei Seerr offen, obwohl die Serie als verfuegbar gilt.
     */
    suspend fun markAvailable(seerrMediaId: Int, is4k: Boolean = false, seasons: List<Int> = emptyList()) {
        if (seerrMediaId <= 0) throw SeerrError(t("Ungültiger Titel", "Invalid title"))
        val numbers = seasons.filter { it in 1..999 }
        request("POST", "/media/$seerrMediaId/available", body = buildJsonObject {
            put("is4k", is4k)
            if (numbers.isNotEmpty()) putJsonArray("seasons") { numbers.forEach { n -> add(buildJsonObject { put("seasonNumber", n) }) } }
        })
    }

    suspend fun quota(userId: Int): Pair<SeerrQuota, SeerrQuota> = parseQuota(obj("GET", "/user/$userId/quota"))

    suspend fun person(id: Int): SeerrPerson {
        if (id <= 0) throw SeerrError(t("Ungültige Person", "Invalid person"))
        val p = parsePerson(id, obj("GET", "/person/$id")) ?: throw SeerrError(t("Unerwartete Antwort von Seerr", "Unexpected response from Seerr"))
        // Ohne Biografie in der Sprache der App die englische (TMDB hat keine Uebersetzung)
        val l = lang(language())
        if (p.biography.isEmpty() && l.isNotEmpty() && l != "en") {
            val en = try { parsePerson(id, obj("GET", "/person/$id", mapOf("language" to "en")))?.biography } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (!en.isNullOrEmpty()) return p.copy(biography = en)
        }
        return p
    }

    suspend fun filmography(id: Int): PersonRules.Filmography<SeerrResult> {
        if (id <= 0) throw SeerrError(t("Ungültige Person", "Invalid person"))
        return parseFilmography(obj("GET", "/person/$id/combined_credits"))
    }

    /** Empfohlene ("recommendations") oder aehnliche ("similar") Titel, ohne den Titel selbst. */
    suspend fun related(mediaType: String, id: Int, kind: String): List<SeerrResult> {
        check(mediaType, id)
        val seen = mutableSetOf<String>()
        return obj("GET", "/$mediaType/$id/$kind", mapOf("page" to 1))?.arr("results").orEmpty().mapNotNull { parseResult(it, mediaType) }
            .filter { !(it.mediaType == mediaType && it.id == id) && seen.add(it.key) }
    }

    /** Filme im Trend (ohne Serien, Personen, Doppelte und gesperrte), hoechstens drei Seiten. */
    suspend fun trending(limit: Int = 20): List<SeerrResult> {
        val seen = mutableSetOf<Int>()
        val out = mutableListOf<SeerrResult>()
        for (page in 1..3) {
            if (out.size >= limit) break
            val r = try { obj("GET", "/discover/trending", mapOf("page" to page)) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (page == 1) throw e else break }
            for (raw in r?.arr("results").orEmpty()) {
                val n = parseResult(raw) ?: continue
                if (!n.isMovie || SeerrState.isBlocklisted(n.status) || !seen.add(n.id)) continue
                out += n
            }
            if (page >= (r?.int("totalPages") ?: 1)) break
        }
        return out.take(limit)
    }

    /**
     * Eine Seite einer Entdecken-Liste (beliebt, demnaechst; `genre` nur bei den beliebten; "/discover/trending" mit `mediaType`, "Im Trend" unter Filme
     * und Serien, Apple 116.13): nur die Art der Liste, ohne gesperrte, jeder Titel einmal. Die Trendliste mischt Filme, Serien und Personen; aktuelles
     * Seerr liefert mit mediaType nur die Art, aelteres uebergeht es (darum hier gesiebt; was Seerr dort nicht selbst als Film oder Serie nennt, zaehlt
     * nicht). Das Paar: Titel und ob Seerr weitere Seiten hat.
     */
    suspend fun discover(path: String, page: Int = 1, genre: Int? = null, mediaType: String? = null): Pair<List<SeerrResult>, Boolean> {
        val trending = path == "/discover/trending"
        val kind = if (trending) mediaType?.takeIf { it == "movie" || it == "tv" }
            else mapOf("/discover/movies" to "movie", "/discover/tv" to "tv", "/discover/movies/upcoming" to "movie", "/discover/tv/upcoming" to "tv")[path]
        kind ?: throw SeerrError(t("Unbekannte Liste", "Unknown list"))
        val p = page.coerceIn(1, 500)
        val g = genre?.takeIf { it > 0 && !trending && !path.endsWith("/upcoming") }
        val query = buildMap<String, Any?> {
            put("page", p)
            if (g != null) put("genre", g)
            if (trending) put("mediaType", kind)
        }
        val r = obj("GET", path, query)
        val seen = mutableSetOf<Int>()
        val titles = r?.arr("results").orEmpty().mapNotNull { parseResult(it, if (trending) null else kind) }
            .filter { it.mediaType == kind && !SeerrState.isBlocklisted(it.status) && seen.add(it.id) }
        val total = r?.int("totalPages")
        return titles to (if (total != null) p < total else titles.isNotEmpty())
    }

    /** Genres einer Art (GET /genres/movie, /genres/tv): Eintraege ohne Nummer oder Namen fallen weg, nach Namen geordnet. */
    suspend fun genres(mediaType: String): List<SeerrGenre> {
        if (mediaType != "movie" && mediaType != "tv") throw SeerrError(t("Unbekannter Medientyp", "Unknown media type"))
        val all = request("GET", "/genres/$mediaType") as? JsonArray ?: return emptyList()
        return all.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.int("id")?.takeIf { it > 0 } ?: return@mapNotNull null
            val name = o.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            SeerrGenre(id, name)
        }.distinctBy { it.id }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** Eine Seite der Trends einer Art und eines Zeitraums (Top 10), roh. */
    suspend fun trendingPage(mediaType: String, timeWindow: String, page: Int = 1): JsonObject? {
        if (mediaType != "movie" && mediaType != "tv") throw SeerrError(t("Unbekannter Medientyp", "Unknown media type"))
        return obj("GET", "/discover/trending", mapOf("page" to page.coerceIn(1, 50), "mediaType" to mediaType, "timeWindow" to if (timeWindow == "day") "day" else "week"))
    }

    // ---------- Gemeldete Probleme ----------

    /** Meldet ein Problem. Seerr will seine eigene Nummer des Titels (mediaInfo.id); ein leerer Kommentar bekommt einen Ersatztext. */
    suspend fun reportIssue(mediaType: String, id: Int, issueType: Int, message: String, fallbackMessage: String, season: Int = 0, episode: Int = 0): Int? {
        check(mediaType, id)
        if (issueType !in issueTypes()) throw SeerrError(t("Unbekannte Art des Problems", "Unknown problem type"))
        val mediaId = obj("GET", "/$mediaType/$id")?.obj("mediaInfo")?.int("id")?.takeIf { it > 0 }
            ?: throw SeerrError(t("Seerr kennt diesen Titel noch nicht. Synchronisiere die Bibliothek in Seerr (Einstellungen\u00A0› Jellyfin\u00A0› Bibliotheken) und versuche es erneut.",
                "Seerr doesn’t know this title yet. Sync the library in Seerr (Settings\u00A0› Jellyfin\u00A0› Libraries) and try again."), 404)
        val body = buildJsonObject {
            put("issueType", issueType)
            put("message", SeerrRequests.Issues.comment(message) ?: SeerrRequests.Issues.comment(fallbackMessage) ?: "-")
            put("mediaId", mediaId)
            if (mediaType == "tv") { put("problemSeason", maxOf(0, season)); put("problemEpisode", maxOf(0, episode)) }
        }
        val r = try { obj("POST", "/issue", body = body) } catch (e: SeerrError) {
            if (e.status == 403) throw SeerrError(t("Dein Seerr-Konto darf keine Probleme melden.", "Your Seerr account isn’t allowed to report problems."), 403) else throw e
        }
        return r?.int("id")
    }

    suspend fun issues(open: Boolean = true, take: Int = 50): Pair<List<SeerrIssue>, Int> {
        val r = obj("GET", "/issue", mapOf("take" to take.coerceIn(1, 200), "skip" to 0, "sort" to "modified", "filter" to if (open) "open" else "resolved"))
        val list = r?.arr("results").orEmpty().mapNotNull { parseIssue(it) }
        return list to (r?.obj("pageInfo")?.int("results") ?: list.size)
    }

    suspend fun issue(id: Int): SeerrIssue? = parseIssue(obj("GET", "/issue/$id"))

    suspend fun commentIssue(id: Int, message: String) {
        val m = SeerrRequests.Issues.comment(message) ?: throw SeerrError(t("Leerer Kommentar", "Empty comment"))
        request("POST", "/issue/$id/comment", body = buildJsonObject { put("message", m) })
    }

    suspend fun setIssueResolved(id: Int, resolved: Boolean) { request("POST", "/issue/$id/${if (resolved) "resolved" else "open"}") }

    suspend fun deleteIssue(id: Int) { request("DELETE", "/issue/$id") }
}
