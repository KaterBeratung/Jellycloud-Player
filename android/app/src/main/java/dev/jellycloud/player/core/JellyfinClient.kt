package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.resumeWithException

// Der Jellyfin-Client der App. Kotlin-Fassung von src/shared/jellyfin.js (Windows) und JellyfinClient.swift (Apple): gleiche Endpunkte, gleiche
// Rueckfaelle fuer aeltere Server, gleiche Fehlertexte. Angemeldete Anfragen folgen keiner Weiterleitung: Token und Passwort gehen nur an den
// eingetragenen Server (eine Weiterleitung wird als Fehler gemeldet).

/** `cause`: der Fehler des Netzes dahinter (fuer den Grund in der Adresspruefung, `JellyfinClient.probeReason`). */
class JellyfinError(message: String, val status: Int = 0, val body: String? = null, val code: Code? = null, cause: Throwable? = null) : IOException(message, cause) {
    /**
     * OFFLINE: kein Netz oder verweigert; TIMEOUT: Frist; NOT_JELLYFIN: statt des Servers antwortet eine Webseite (Anmeldeseite eines Netzes, Apple 121.1);
     * OTHER_SERVER: ein Jellyfin, aber nicht der des Profils (dieselbe interne Adresse in einem fremden Netz).
     */
    enum class Code { OFFLINE, TIMEOUT, NOT_JELLYFIN, OTHER_SERVER }

    val isUnauthorized: Boolean get() = status == 401
    /** Die Adresse leitet um: umgezogen (etwa auf https) oder die Anmeldeseite eines WLANs davor. */
    val isRedirect: Boolean get() = status in 300..399
    /** Der Server wurde gar nicht erreicht (kein Netz, verweigert, Frist, eine Anmeldeseite des Netzes oder ein anderer Server statt seiner). */
    val isNetworkProblem: Boolean get() = code != null
}

object Http {
    /** Angemeldete Anfragen: ohne Weiterleitungen (Token nur an den eigenen Server). */
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    /** Nur fuer das Finden eines Servers ohne Anmeldung (Weiterleitung auf /stable/web/ eines Demo-Servers). */
    val probing: OkHttpClient by lazy { shared.newBuilder().followRedirects(true).followSslRedirects(true).build() }
    /**
     * Fuer die Pruefung einer bekannten Adresse, von Jellyfin wie von Seerr: die Antwort darf spaet kommen (`LateAnswer`), auch der Aufbau der Verbindung. Eigene
     * Plaetze: je Rechner laufen hoechstens fuenf Anfragen zugleich, und an einem stummen Server hielten die der Seiten sie alle besetzt.
     */
    val checking: OkHttpClient by lazy {
        shared.newBuilder().dispatcher(Dispatcher()).connectTimeout(ServerAddresses.LATE_MS, TimeUnit.MILLISECONDS)
            .readTimeout(ServerAddresses.LATE_MS, TimeUnit.MILLISECONDS).build()
    }
}

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * Ruft auf und liest die Antwort mit `read`, beides im Faden der Anfrage: auf dem Hauptthread verweigert Android das Lesen (der Grund, den der Server
 * nannte, ging so verloren). Abbrechbar bis zum letzten Byte: der Abbruch der Coroutine bricht die Anfrage ab.
 */
suspend fun <T> Call.read(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resumeWith(runCatching { response.use(read) }) }
    })
}

/** Der Weg einer Antwort: die gefragte Adresse und jede, zu der es weiterging (`ServerAddresses.answered`). */
fun Response.hops(): List<String> = generateSequence(this) { it.priorResponse }.map { it.request.url.toString() }.toList().asReversed()

class JellyfinClient(
    baseUrl: String,
    override val token: String? = null,
    override val userId: String? = null,
    override val deviceId: String,
    val clientVersion: String = "0.1.0",
    deviceName: String = "Android",
    val clientName: String = "Jellycloud",
    private val http: OkHttpClient = Http.shared,
    origin: String? = null,
    /**
     * Eine Anfrage erreichte den Server nicht (`ConnectionTrouble.isConnectionError`: keine Antwort, ein Zwischenrechner oder eine Webseite statt seiner, eine
     * Umleitung), aus einem beliebigen Faden gerufen. Was die Seite mit dem Fehler tut, ist ihre Sache; viele verschweigen ihn.
     */
    private val onTrouble: ((JellyfinClient) -> Unit)? = null,
    /** So lange darf jede Anfrage mindestens dauern (`checking`). */
    private val patienceMs: Long = 0,
) : CastServer {
    override val baseUrl: String = baseUrl.trimEnd('/')
    /**
     * Die Adresse, unter der der Server gefuehrt wird (seine erste, `StoredAccount.url`); `baseUrl` ist die, ueber die gerade gesprochen wird (mit
     * zweiter Adresse auch die andere). Was dem Server gilt und einen Adresswechsel ueberdauern soll, haengt an ihr (`Rankings.keyFor`).
     */
    val origin: String = (origin ?: baseUrl).trimEnd('/')
    val deviceName: String = asciiOnly(deviceName)

    private fun copy(token: String? = this.token, userId: String? = this.userId, http: OkHttpClient = this.http,
                     onTrouble: ((JellyfinClient) -> Unit)? = this.onTrouble, patienceMs: Long = this.patienceMs) =
        JellyfinClient(baseUrl, token, userId, deviceId, clientVersion, deviceName, clientName, http, origin, onTrouble, patienceMs)

    fun withSession(token: String?, userId: String?) = copy(token, userId)

    /** Dieselbe Verbindung fuer ihre eigene Pruefung (`Http.checking`): was dabei scheitert, stoesst keine weitere an. */
    val checking: JellyfinClient by lazy { copy(http = Http.checking, onTrouble = null, patienceMs = ServerAddresses.LATE_MS) }
    /** Dieselbe Verbindung fuer Fragen, die sich alle paar Sekunden wiederholen: jeder Fehlschlag loeste sonst eine Pruefung aus, viel oefter als ihr Takt. */
    private val polling: JellyfinClient by lazy { copy(onTrouble = null) }
    /** Was ueber diese Verbindung zuletzt nicht zu laden war. */
    val failedLoads = FailedLoads()

    val artwork: Artwork by lazy { Artwork(this.baseUrl) }

    val authHeader: String get() = authHeader(CastRules.Identity(clientName, deviceName, deviceId))

    /** Im Namen dieser App oder eines anderen Geraets (`reportStopped`), immer mit dem eigenen Token. */
    private fun authHeader(who: CastRules.Identity): String = buildString {
        append("MediaBrowser Client=\"${who.client}\", Device=\"${who.device}\", DeviceId=\"${who.deviceId}\", Version=\"$clientVersion\"")
        if (!token.isNullOrEmpty()) append(", Token=\"$token\"")
    }


    fun url(path: String, query: Map<String, String?> = emptyMap()): String {
        val b = (baseUrl + path).toHttpUrlOrNull()?.newBuilder() ?: throw JellyfinError(t("Ungültige Adresse", "Invalid address"))
        for ((k, v) in query.toSortedMap()) if (!v.isNullOrEmpty()) b.addQueryParameter(k, v)
        return b.build().toString()
    }

    /** Eine Anfrage; Text der Antwort oder null (204, kein JSON). Wirft `JellyfinError`. */
    suspend fun request(method: String, path: String, query: Map<String, String?> = emptyMap(), body: JsonElement? = null, timeoutMs: Long = 20_000): String? =
        fetch(method, path, query, body, timeoutMs) { it }

    /** Eine Anfrage, deren Text `parse` gleich zerlegt: auch das neben dem Hauptthread (eine Seite der Mediathek braucht dafuer mehrere Bilder lang). */
    private suspend fun <T> fetch(method: String, path: String, query: Map<String, String?>, body: JsonElement?, timeoutMs: Long, parse: (String?) -> T): T =
        send(method, url(path, query), body, timeoutMs) { parse(textOf(it)) }

    private fun textOf(r: Response): String? {
        if (!r.isSuccessful) {
            val text = runCatching { r.body?.string() }.getOrNull()
            val message = when {
                r.code == 401 -> t("Nicht angemeldet", "Not signed in")
                r.code in 300..399 -> t("Der Server leitet die Anfrage um. Bitte die endgültige Serveradresse eingeben.",
                    "The server redirects the request. Enter the final server address.")
                else -> t("Der Server antwortet mit HTTP ${r.code}", "The server responded with HTTP ${r.code}")
            }
            throw JellyfinError(message, r.code, text)
        }
        if (r.code == 204) return null
        val type = r.header("Content-Type").orEmpty()
        // Eine Webseite statt einer Antwort der Schnittstelle: davor steht etwas anderes als der Server, meist die Anmeldeseite eines WLANs (Apple
        // 121.1, `ConnectionCheck.NotJellyfin`). Bis 1.2.86 galt sie als leere Antwort; Seiten zeigten "nicht lesbar", Aenderungen galten still als gelungen
        if (type.contains("text/html", ignoreCase = true)) {
            throw JellyfinError(t("Statt des Servers antwortet eine Webseite", "A web page answered instead of the server"), code = JellyfinError.Code.NOT_JELLYFIN)
        }
        return if (type.contains("json")) r.body?.string() else null
    }

    /** Sendet und liest. Reisst die Verbindung mitten in der Antwort ab, ist das derselbe Fehler wie eine, die nie zustande kam. */
    private suspend fun <T> send(method: String, url: String, body: JsonElement?, timeoutMs: Long, authorization: String = authHeader, read: (Response) -> T): T {
        val requestBody: RequestBody? = when {
            body != null -> body.toString().toRequestBody(JSON_TYPE)
            method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val req = Request.Builder().url(url).method(method, requestBody)
            .header("Authorization", authorization).header("Accept", "application/json").build()
        val call = http.newCall(req)
        call.timeout().timeout(maxOf(timeoutMs, patienceMs), TimeUnit.MILLISECONDS)
        return try {
            failedLoads.track(method, url) { call.read(read) }
        } catch (e: IOException) {
            val error = when (e) {
                is JellyfinError -> e
                is InterruptedIOException -> JellyfinError(t("Zeitüberschreitung bei der Anfrage", "The request timed out"), code = JellyfinError.Code.TIMEOUT, cause = e)
                else -> JellyfinError(t("Netzwerkfehler", "Network error") + ": ${e.message ?: e.javaClass.simpleName}", code = JellyfinError.Code.OFFLINE, cause = e)
            }
            if (ConnectionTrouble.isConnectionError(error)) onTrouble?.invoke(this)
            throw error
        }
    }

    suspend fun <T> get(path: String, strategy: DeserializationStrategy<T>, query: Map<String, String?> = emptyMap(), timeoutMs: Long = 20_000): T =
        fetch("GET", path, query, null, timeoutMs) { decode(it, strategy) }

    suspend fun json(method: String, path: String, query: Map<String, String?> = emptyMap(), body: JsonElement? = null, timeoutMs: Long = 20_000): JsonElement? =
        fetch(method, path, query, body, timeoutMs) { text -> text?.let { runCatching { JellyJson.parseToJsonElement(it) }.getOrNull() } }

    /** Probiert mehrere Pfade nacheinander (neue / aeltere Jellyfin-Versionen). */
    private suspend fun <T> fetchFirst(method: String, paths: List<String>, query: Map<String, String?>, timeoutMs: Long = 20_000, parse: (String?) -> T): T {
        var last: JellyfinError? = null
        for (p in paths) {
            try { return fetch(method, p, query, null, timeoutMs, parse) } catch (e: JellyfinError) {
                if (e.status != 404 && e.status != 405) throw e
                last = e
            }
        }
        throw last ?: JellyfinError(t("Nicht gefunden", "Not found"))
    }

    // ---------- Anmeldung ----------

    suspend fun authenticateByName(username: String, password: String): AuthResult =
        decode(request("POST", "/Users/AuthenticateByName", body = buildJsonObject { put("Username", username); put("Pw", password) }), AuthResult.serializer())

    /** Bietet der Server Quick Connect an? `strict`: Fehler werfen, damit "ausgeschaltet" nur heisst, was der Server sagt. */
    suspend fun quickConnectEnabled(strict: Boolean = false): Boolean = try {
        request("GET", "/QuickConnect/Enabled", timeoutMs = 10_000)?.trim() == "true"
    } catch (e: JellyfinError) {
        if (strict) throw e
        false
    }

    /** Bestaetigt den Code eines anderen Geraets fuer dieses Konto (der Code wird nicht gemerkt). */
    suspend fun quickConnectAuthorize(code: String): Boolean =
        request("POST", "/QuickConnect/Authorize", mapOf("code" to code, "userId" to userId), timeoutMs = 15_000)?.trim() == "true"

    suspend fun quickConnectInitiate(): QuickConnectState = decode(request("POST", "/QuickConnect/Initiate"), QuickConnectState.serializer())
    suspend fun quickConnectCheck(secret: String): QuickConnectState = get("/QuickConnect/Connect", QuickConnectState.serializer(), mapOf("secret" to secret))
    suspend fun authenticateWithQuickConnect(secret: String): AuthResult =
        decode(request("POST", "/Users/AuthenticateWithQuickConnect", body = buildJsonObject { put("Secret", secret) }), AuthResult.serializer())

    /** Kurze Frist: ist der Server nicht erreichbar, haengt das Abmelden nicht (lokal wird ohnehin abgemeldet). Ergebnis: woran es scheiterte, sonst null. */
    suspend fun logout(): JellyfinError? = runCatching { request("POST", "/Sessions/Logout", timeoutMs = 4_000) }.exceptionOrNull() as? JellyfinError

    override suspend fun getMe(): UserDto = get("/Users/Me", UserDto.serializer())
    override suspend fun getPublicInfo(): PublicInfo = get(INFO_PATH, PublicInfo.serializer(), timeoutMs = 6_000)

    suspend fun postCapabilities(mediaControl: Boolean = false) {
        runCatching {
            request("POST", "/Sessions/Capabilities/Full", body = buildJsonObject {
                put("PlayableMediaTypes", buildJsonArray { add(JsonPrimitive("Audio")); add(JsonPrimitive("Video")) })
                put("SupportedCommands", JsonArray(emptyList()))
                put("SupportsMediaControl", mediaControl)
                put("SupportsPersistentIdentifier", true)
            }, timeoutMs = 8_000)
        }
    }

    // ---------- Bibliothek ----------

    private fun listQuery(extra: Map<String, String?>): Map<String, String?> = mapOf(
        "userId" to userId, "enableImageTypes" to IMAGE_TYPES, "imageTypeLimit" to "1", "enableUserData" to "true", "fields" to LIST_FIELDS,
    ) + extra

    suspend fun getViews(): List<BaseItem> =
        fetchFirst("GET", listOf("/UserViews", "/Users/$userId/Views"), mapOf("userId" to userId)) { decode(it, ItemsResponse.serializer()).items }

    suspend fun getItems(extra: Map<String, String?> = emptyMap(), timeoutMs: Long = 20_000): ItemsResponse =
        get("/Items", ItemsResponse.serializer(), listQuery(extra), timeoutMs)

    /** Sortiernamen aller Titel einer Abfrage ohne Grenze (Katalog des Buchstabenfilters, `LetterCatalog`); grosse Mediatheken brauchen etwas laenger. */
    suspend fun getSortNames(query: Map<String, String?>): List<SortNameItem> =
        get("/Items", SortNamePage.serializer(), mapOf("userId" to userId) + query, timeoutMs = 60_000).items

    override suspend fun getItem(id: String): BaseItem = itemAsItRan(id, mapOf("fields" to DETAIL_FIELDS, "imageTypeLimit" to "3"))

    /**
     * Ein Eintrag mit dem Stand der Fassung, die zuletzt lief. Ab Jellyfin 12 ist jede Fassung ein eigener Eintrag mit eigener Stelle und eigenen Spuren: er
     * stellt die zuletzt gespielte nach vorn, nennt beides aber nur an ihrem eigenen Eintrag. Dann holt die App es dort; gelingt das nicht, bleibt der Eintrag,
     * wie er ist. Aeltere Server (ohne `isOriginal`) fuehren einen Stand fuer alle Fassungen, dort bleibt es bei der einen Anfrage.
     */
    private suspend fun itemAsItRan(id: String, query: Map<String, String?>, timeoutMs: Long = 20_000): BaseItem {
        val item = oneItem(id, query, timeoutMs)
        val front = item.mediaSources?.firstOrNull() ?: return item
        val frontId = front.id?.takeIf { it != item.id && front.streams.any { s -> s.isOriginal != null } } ?: return item
        val ran = try { oneItem(frontId, query, timeoutMs) } catch (e: CancellationException) { throw e } catch (_: Exception) { return item }
        val own = ran.mediaSources?.firstOrNull { it.id == frontId } ?: return item
        return item.copy(
            mediaSources = listOf(front.copy(defaultAudioStreamIndex = own.defaultAudioStreamIndex, defaultSubtitleStreamIndex = own.defaultSubtitleStreamIndex)) +
                item.mediaSources.drop(1),
            userData = (item.userData ?: UserData()).copy(playbackPositionTicks = ran.userData?.playbackPositionTicks, playedPercentage = ran.userData?.playedPercentage),
        )
    }

    /** Die Abfrage nach Kennungen kennt ab Jellyfin 12 keine Nebenfassung (so heisst sie in "Weiterschauen"), die nach einem einzelnen Eintrag schon. */
    private suspend fun oneItem(id: String, query: Map<String, String?>, timeoutMs: Long): BaseItem {
        getItems(mapOf("ids" to checkId(id)) + query, timeoutMs).items.firstOrNull()?.let { return it }
        return try {
            fetchFirst("GET", listOf("/Items/$id", "/Users/$userId/Items/$id"), mapOf("userId" to userId), timeoutMs) { decode(it, BaseItem.serializer()) }
        } catch (e: JellyfinError) {
            throw if (e.status == 404) JellyfinError(t("Eintrag nicht gefunden", "Item not found"), 404) else e
        }
    }

    suspend fun getResume(limit: Int = 16): List<BaseItem> = fetchFirst("GET", listOf("/UserItems/Resume", "/Users/$userId/Items/Resume"),
        mapOf("userId" to userId, "limit" to "$limit", "mediaTypes" to "Video", "fields" to LIST_FIELDS, "enableImageTypes" to IMAGE_TYPES, "imageTypeLimit" to "1")) {
        decode(it, ItemsResponse.serializer()).items
    }

    /** `full`: mit allem, was die Wiedergabe braucht (Mediendateien und Spuren wie `getItem`): die Folge startet ohne zweite Anfrage. */
    suspend fun getNextUp(limit: Int = 16, seriesId: String? = null, full: Boolean = false): List<BaseItem> = get("/Shows/NextUp", ItemsResponse.serializer(), mapOf(
        "userId" to userId, "limit" to "$limit", "seriesId" to seriesId, "fields" to if (full) DETAIL_FIELDS else LIST_FIELDS,
        "enableImageTypes" to IMAGE_TYPES, "imageTypeLimit" to if (full) "3" else "1", "disableFirstEpisode" to "false",
    )).items

    /** Neuzugaenge einer Bibliothek (mit Logo fuer das Banner). /Items/Latest liefert ein nacktes Array, aeltere Server { Items }. */
    suspend fun getLatest(parentId: String?, limit: Int = 20, includeItemTypes: String? = null): List<BaseItem> =
        fetchFirst("GET", listOf("/Items/Latest", "/Users/$userId/Items/Latest"), mapOf(
            "userId" to userId, "parentId" to parentId, "limit" to "$limit", "fields" to LIST_FIELDS, "enableImageTypes" to IMAGE_TYPES,
            "imageTypeLimit" to "1", "groupItems" to "true", "includeItemTypes" to includeItemTypes,
        )) { text -> runCatching { decode(text, ListSerializer(BaseItem.serializer())) }.getOrElse { decode(text, ItemsResponse.serializer()).items } }

    suspend fun getFavorites(limit: Int = 30): List<BaseItem> = getItems(mapOf(
        "filters" to "IsFavorite", "recursive" to "true", "includeItemTypes" to "Movie,Series", "sortBy" to "SortName", "limit" to "$limit",
    )).items

    /**
     * Nur vorhandene Staffeln und Folgen, hier wie bei `getEpisodes`, `search` und `getPersonItems` (`isMissing`): der Server nennt sonst auch fehlende, die
     * keine Datei haben, bei Staffeln und Folgen, wenn das Konto sie sehen will ("Fehlende Episoden anzeigen"), ueber /Items jedem Konto. Ob eine Staffel
     * fehlt, weiss nur er: eine ohne eigenen Ordner nennt er ebenso "Virtual", obwohl ihre Folgen da sind.
     */
    suspend fun getSeasons(seriesId: String): List<BaseItem> =
        get("/Shows/${checkId(seriesId)}/Seasons", ItemsResponse.serializer(), mapOf(
            "userId" to userId, "fields" to LIST_FIELDS, "enableUserData" to "true", "isMissing" to "false",
        )).items

    /** `from`: ab dieser Folge; `limit`: nur so viele; `full`: mit Mediendateien und Spuren wie `getItem` (Start der ersten Folge ohne zweite Anfrage). */
    override suspend fun getEpisodes(seriesId: String, seasonId: String?, limit: Int?, full: Boolean, from: String?): List<BaseItem> =
        get("/Shows/${checkId(seriesId)}/Episodes", ItemsResponse.serializer(), mapOf(
            "userId" to userId, "seasonId" to seasonId, "fields" to if (full) DETAIL_FIELDS else LIST_FIELDS, "enableUserData" to "true",
            "startItemId" to from, "limit" to limit?.toString(), "isMissing" to "false",
        )).items

    suspend fun getGenres(parentId: String?, includeItemTypes: String?): List<String> =
        get("/Genres", ItemsResponse.serializer(), mapOf("userId" to userId, "parentId" to parentId, "includeItemTypes" to includeItemTypes, "sortBy" to "SortName"))
            .items.mapNotNull { it.name }

    /**
     * Die weiteren Teile eines Films aus mehreren Dateien (nur der erste Teil nennt ihre Zahl, `MovieParts`), mit Laufzeit, Stand und Bildern; leer ohne
     * weitere Teile. Ein Fehler wirft: er hiesse sonst "nur eine Datei", und der Player schloesse nach dem ersten Teil.
     */
    override suspend fun additionalParts(id: String): List<BaseItem> =
        get("/Videos/${checkId(id)}/AdditionalParts", ItemsResponse.serializer(), mapOf("userId" to userId)).items

    suspend fun getSimilar(id: String, limit: Int = 12): List<BaseItem> =
        get("/Items/${checkId(id)}/Similar", ItemsResponse.serializer(), mapOf("userId" to userId, "limit" to "$limit", "fields" to LIST_FIELDS)).items

    /**
     * Die Kollektionen, in denen ein Titel liegt, nach Name; hoechstens `limit`. Die Abfrage gibt es erst ab Jellyfin 12: aeltere Server antworten 404, wie bei
     * einem Titel, den das Konto nicht sehen darf.
     */
    suspend fun getCollections(id: String, limit: Int): List<BaseItem> =
        get("/Items/${checkId(id)}/Collections", ItemsResponse.serializer(), mapOf("userId" to userId, "limit" to "$limit")).items

    /** Die Titel einer Kollektion in ihrer Folge (Jahr, Datum, Name): auf ihrer Seite alle, in der Reihe auf der Seite eines Titels die ersten `limit`. */
    suspend fun getCollectionItems(id: String, limit: Int? = null): List<BaseItem> = getItems(mapOf(
        "parentId" to id, "sortBy" to "ProductionYear,PremiereDate,SortName", "sortOrder" to "Ascending", "limit" to limit?.toString(),
    )).items

    /** TMDB-Nummer -> Eintrag fuer alle Filme oder Serien des Profils (schlank, seitenweise); der erste Eintrag je Nummer gilt. */
    suspend fun tmdbIndex(itemType: String, pageSize: Int = 2000, maxItems: Int = 60_000): Map<Int, String> {
        require(itemType == "Movie" || itemType == "Series")
        val index = linkedMapOf<Int, String>()
        var start = 0
        while (start < maxItems) {
            val page = get("/Items", ItemsResponse.serializer(), mapOf(
                "userId" to userId, "includeItemTypes" to itemType, "recursive" to "true", "fields" to "ProviderIds", "enableImages" to "false",
                "enableUserData" to "false", "enableTotalRecordCount" to "false", "startIndex" to "$start", "limit" to "$pageSize",
            )).items
            for (item in page) {
                val id = item.tmdbId?.takeIf { Regex("^\\d{1,9}$").matches(it) }?.toInt() ?: continue
                if (id !in index) index[id] = item.id
            }
            if (page.size < pageSize) break
            start += pageSize
        }
        return index
    }

    /** Der Titel der Mediathek mit dieser TMDB-Nummer (Film oder Serie); zugeordnet allein ueber die Nummer, nie ueber den Titel. */
    suspend fun itemByTmdb(tmdbId: Int, movie: Boolean): BaseItem? = libraryItem(LibraryMatch.quick(tmdbId), movie, tmdbId)?.first

    /**
     * Der Titel der Mediathek zu einem Titel von Seerr (`LibraryMatch`, Apple `libraryItem(for:steps:)`): geht die Wege der Reihe nach und nimmt den
     * ersten Eintrag, den die Regeln am Eintrag bestaetigen (Art, Kennung, Name). Ergebnis mit dem Weg, der ihn fand; null, wenn keiner. Ein Weg, bei dem
     * der Server einen Fehler meldet, gilt als ohne Treffer. Wirft bei 401 und wenn er gar nicht antwortet: dann weiss niemand, ob es den Titel gibt.
     */
    suspend fun libraryItem(steps: List<LibraryMatch.Step>, movie: Boolean, tmdbId: Int?): Pair<BaseItem, LibraryMatch.Step>? {
        val kind = if (movie) "Movie" else "Series"
        val fields = "$LIST_FIELDS,ProviderIds"
        for (step in steps) {
            val items = try {
                when (step) {
                    is LibraryMatch.Step.JellyfinId -> if (ID.matches(step.id)) listOf(getItem(step.id)) else emptyList()
                    is LibraryMatch.Step.Provider -> getItems(mapOf("anyProviderIdEquals" to "${step.name}.${step.value}", "includeItemTypes" to kind,
                        "recursive" to "true", "limit" to "5", "fields" to fields)).items
                    is LibraryMatch.Step.Title -> getItems(mapOf("searchTerm" to step.title, "includeItemTypes" to kind, "recursive" to "true", "limit" to "20",
                        "fields" to fields)).items
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: JellyfinError) {
                if (e.isUnauthorized || ConnectionTrouble.isConnectionError(e)) throw e
                emptyList()
            }
            LibraryMatch.pick(step, items, movie, tmdbId)?.let { return it to step }
        }
        return null
    }

    /**
     * Die Eintraege zu diesen Kennungen in deren Reihenfolge; was fehlt (nicht sichtbar, geloescht), faellt weg. In Bloecken: eine Adresse ueber 8 KB lehnt
     * der Server ab.
     */
    suspend fun itemsInOrder(ids: List<String>): List<BaseItem> {
        val byId = ids.filter { ID.matches(it) }.chunked(IDS_PER_REQUEST)
            .flatMap { getItems(mapOf("ids" to it.joinToString(","), "fields" to "$LIST_FIELDS,ProviderIds")).items }.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    suspend fun search(term: String, limit: Int = 40): List<BaseItem> = getItems(mapOf(
        "searchTerm" to term, "includeItemTypes" to "Movie,Series,Episode,BoxSet", "recursive" to "true", "limit" to "$limit",
        "fields" to "$LIST_FIELDS,ProviderIds", "isMissing" to "false",
    )).items

    /**
     * "Gesehen" bzw. "Nicht gesehen" fuer den ganzen Titel, wie es Detailseite, Kartenmenue und Bildkopf des Fernsehers setzen: bei einem Film aus mehreren
     * Dateien fuer jeden Teil. Jellyfin gibt es an die Folgen einer Serie und die Titel einer Kollektion weiter, an weitere Teile nicht.
     */
    suspend fun setPlayed(item: BaseItem, played: Boolean) {
        val more = if (MovieParts.hasParts(item)) additionalParts(item.id) else emptyList()
        for (id in listOf(item.id) + more.map { it.id }) setPlayed(id, played)
    }

    suspend fun setPlayed(id: String, played: Boolean) {
        fetchFirst(if (played) "POST" else "DELETE", listOf("/UserPlayedItems/${checkId(id)}", "/Users/$userId/PlayedItems/$id"), mapOf("userId" to userId)) { }
        StopReports.marked(userId, id)
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        fetchFirst(if (favorite) "POST" else "DELETE", listOf("/UserFavoriteItems/${checkId(id)}", "/Users/$userId/FavoriteItems/$id"), mapOf("userId" to userId)) { }
    }

    /**
     * Das Ende einer Wiedergabe: noch einmal, so wie der Player es gemeldet hat (StopReports), oder im Namen eines Chromecast, der es selbst nicht konnte
     * (`identity`).
     */
    override suspend fun reportStopped(report: String, identity: CastRules.Identity?) {
        send("POST", url("/Sessions/Playing/Stopped"), JellyJson.parseToJsonElement(report), 20_000, identity?.let(::authHeader) ?: authHeader) { textOf(it) }
    }

    /** Metadaten und Bilder neu holen (nur Administratoren). */
    suspend fun refreshItem(id: String, replaceAll: Boolean = false) {
        request("POST", "/Items/${checkId(id)}/Refresh", mapOf("recursive" to "true", "metadataRefreshMode" to "FullRefresh", "imageRefreshMode" to "FullRefresh",
            "replaceAllMetadata" to "$replaceAll", "replaceAllImages" to "$replaceAll"))
    }

    // ---------- Personen ----------

    suspend fun getPerson(id: String): BaseItem {
        val person = getItems(mapOf("ids" to checkId(id), "fields" to "Overview,PremiereDate,EndDate,ProductionLocations,ProviderIds", "enableImageTypes" to "Primary,Backdrop")).items.firstOrNull()
        if (person == null || (person.type != null && person.type != "Person")) throw JellyfinError(t("Person nicht gefunden", "Person not found"), 404)
        return person
    }

    /**
     * Die Titel einer Person, neueste zuerst: Filme und Serien, danach die Folgen (hoechstens 300). Zwei Abfragen: in einer gemeinsamen verdraengte bis
     * 1.2.128 eine Serie mit Hunderten Folgen aeltere Filme und Serien.
     */
    suspend fun getPersonItems(id: String): List<BaseItem> = coroutineScope {
        val person = checkId(id)
        val (titles, episodes) = listOf("Movie,Series" to null, "Episode" to "300").map { (types, limit) ->
            async {
                getItems(mapOf("personIds" to person, "recursive" to "true", "includeItemTypes" to types, "sortBy" to "ProductionYear,PremiereDate,SortName",
                    "sortOrder" to "Descending", "limit" to limit, "fields" to "$LIST_FIELDS,ProviderIds", "isMissing" to "false")).items
            }
        }.awaitAll()
        titles + episodes
    }

    /** Die Person der Mediathek mit dieser TMDB-Nummer; zugeordnet allein ueber die Nummer. */
    suspend fun personByTmdb(tmdbId: Int, name: String): BaseItem? {
        val term = name.trim().take(200)
        if (tmdbId <= 0 || term.isEmpty()) return null
        val r = runCatching { get("/Persons", ItemsResponse.serializer(), mapOf("searchTerm" to term, "userId" to userId, "fields" to "ProviderIds", "limit" to "20", "enableImages" to "false")) }
            .getOrNull() ?: return null
        return r.items.firstOrNull { it.tmdbId == tmdbId.toString() }
    }

    suspend fun refreshPerson(id: String): Boolean = runCatching {
        request("POST", "/Items/${checkId(id)}/Refresh", mapOf("metadataRefreshMode" to "FullRefresh", "imageRefreshMode" to "Default",
            "replaceAllMetadata" to "false", "replaceAllImages" to "false"))
        true
    }.getOrDefault(false)

    // ---------- Sitzungen (Auf diesem Geraet fortsetzen, Laeuft gerade) ----------

    suspend fun remoteSessions(): JsonArray {
        if (userId == null) return JsonArray(emptyList())
        return (json("GET", "/Sessions", mapOf("ControllableByUserId" to userId, "ActiveWithinSeconds" to "90"), timeoutMs = 8_000) as? JsonArray) ?: JsonArray(emptyList())
    }

    suspend fun sessionsOverview(): JsonArray {
        if (userId == null) return JsonArray(emptyList())
        return (polling.json("GET", "/Sessions", mapOf("ActiveWithinSeconds" to "960"), timeoutMs = 8_000) as? JsonArray) ?: JsonArray(emptyList())
    }

    /** Wann sich ein Geraet zuletzt bei diesem Server gemeldet hat, wie er es nennt; null: nie. */
    override suspend fun lastSeen(deviceId: String): String? =
        (polling.json("GET", "/Sessions", mapOf("deviceId" to deviceId), timeoutMs = 8_000) as? JsonArray).orEmpty()
            .mapNotNull { ((it as? JsonObject)?.get("LastActivityDate") as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.maxOrNull()

    suspend fun sendPlaystate(sessionId: String, command: String) {
        require(command == "Pause" || command == "Unpause") { "Unbekannter Befehl" }
        request("POST", "/Sessions/${encode(sessionId)}/Playing/$command", timeoutMs = 8_000)
    }

    suspend fun stopRemotePlayback(sessionId: String) { request("POST", "/Sessions/${encode(sessionId)}/Playing/Stop", timeoutMs = 8_000) }

    /** Eintrag fuer "Auf diesem Geraet fortsetzen": gemerkte Stelle und ob er hier laufen kann (hat Medienquellen); wie handoffItem in jellyfin.js. */
    data class HandoffItem(val positionTicks: Long?, val playable: Boolean)

    suspend fun handoffItem(id: String, timeoutMs: Long = 8_000): HandoffItem {
        val item = itemAsItRan(id, mapOf("fields" to "MediaSources", "enableImages" to "false"), timeoutMs)
        return HandoffItem(item.userData?.playbackPositionTicks, !item.mediaSources.isNullOrEmpty())
    }

    // ---------- Heimnetz und Grenzen ----------

    /** Wie der Server diese Verbindung einstuft: true/false, null = nicht genannt; die aeussere null: keine Antwort. */
    suspend fun getEndpoint(): Endpoint? = try {
        val r = json("GET", "/System/Endpoint", timeoutMs = 4_000) as? JsonObject
        Endpoint((r?.get("IsInNetwork") as? JsonPrimitive)?.booleanOrNull)
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    data class Endpoint(val inNetwork: Boolean?)

    /** Merkt sich das Ergebnis der Probe der Heimadresse (die App: je Netz, zehn Minuten). */
    fun interface ProbeMemo {
        suspend fun remember(run: suspend () -> Boolean): Boolean
    }

    /** Antwortet unter der Heimadresse des Servers (LocalAddress) derselbe Server? Ohne Token, kurze Frist. */
    suspend fun homeAddressAnswers(): Boolean {
        val info = runCatching { get("/System/Info/Public", PublicInfo.serializer(), timeoutMs = 4_000) }.getOrNull() ?: return false
        val id = info.id ?: return false
        val raw = info.localAddress.orEmpty().trim().trimEnd('/')
        if (raw.isEmpty()) return false
        val home = raw.toHttpUrlOrNull() ?: return false
        val base = baseUrl.toHttpUrlOrNull() ?: return false
        if (home.host.equals(base.host, ignoreCase = true) && home.port == base.port) return false
        return serverAt(raw, http)?.id == id
    }

    /**
     * Heimnetz oder Internet, und welche Grenze der Server dort setzt (Regel in `Bitrate.isHome`). `viaLocalInterface`: false ueber Mobilfunk oder
     * VPN; `resolveHost`: DNS des Geraets (".int", Split-DNS); `probeHome`: die App merkt sich das Ergebnis der Probe je Netz.
     */
    suspend fun getStreamingLimits(
        viaLocalInterface: Boolean? = null,
        resolveHost: (suspend (String) -> List<String>)? = null,
        probeHome: ProbeMemo? = null,
    ): Bitrate.Network = coroutineScope {
        val endpointTask = async { getEndpoint() }
        val resolves = Bitrate.hostResolvesLocal(baseUrl, resolveHost)
        val endpoint = endpointTask.await()
        val looksLocal = Bitrate.addressLooksLocal(baseUrl) || resolves
        val serverView = endpoint?.inNetwork
        val probe = serverView != false && !looksLocal && viaLocalInterface != false
        val homeAnswers = when {
            !probe -> false
            probeHome != null -> try { probeHome.remember { homeAddressAnswers() } } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            else -> homeAddressAnswers()
        }
        val home = Bitrate.isHome(serverView, looksLocal, viaLocalInterface, homeAnswers)
        val settled = endpoint != null || !looksLocal
        if (home) return@coroutineScope Bitrate.summarizeLimits(true, serverView, settled)
        var denied = false
        val me = async { runCatching { json("GET", "/Users/Me", timeoutMs = 6_000) as? JsonObject }.getOrNull() }
        val config = async { runCatching { json("GET", "/System/Configuration", timeoutMs = 6_000) as? JsonObject }.onFailure { denied = (it as? JellyfinError)?.status == 403 }.getOrNull() }
        val m = me.await()
        val c = config.await()
        fun num(o: JsonObject?, vararg path: String): Double? {
            var e: JsonElement? = o
            for (p in path) e = (e as? JsonObject)?.get(p)
            return (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        }
        // Blieb eine Antwort aus, steht die Grenze nicht fest: nicht merken, sonst fehlte sie jedem Start der naechsten zehn Minuten. Eine verweigerte Auskunft
        // (403, Server-Einstellung nur fuer Administratoren) bleibt verweigert, da hilft keine neue Frage (wie Windows)
        val limits = Bitrate.summarizeLimits(false, serverView, settled, num(m, "Policy", "RemoteClientBitrateLimit"), m != null, num(c, "RemoteClientBitrateLimit"), c != null)
        if (limits.limitRead is Bitrate.LimitRead.Value || (m != null && denied)) limits else limits.copy(settled = false)
    }

    // ---------- Wiedergabe ----------

    /** Abschnitte eines Eintrags; aeltere Server kennen sie nicht und antworten mit 404. */
    suspend fun getMediaSegments(id: String): List<MediaSegment> {
        val b = url("/MediaSegments/${checkId(id)}").toHttpUrlOrNull()!!.newBuilder()
        for (t in listOf("Intro", "Outro", "Recap", "Preview")) b.addQueryParameter("includeSegmentTypes", t)
        return send("GET", b.build().toString(), null, 20_000) { decode(textOf(it), MediaSegmentsResponse.serializer()).items }
    }

    suspend fun getPlaybackInfo(
        id: String, deviceProfile: JsonElement, startTicks: Long = 0, maxBitrate: Long? = null, mediaSourceId: String? = null,
        audioIndex: Int? = null, subtitleIndex: Int? = null, forceTranscode: Boolean = false,
    ): PlaybackInfoResponse = decode(request("POST", "/Items/${checkId(id)}/PlaybackInfo", body = buildJsonObject {
        put("UserId", userId)
        put("StartTimeTicks", startTicks)
        maxBitrate?.let { put("MaxStreamingBitrate", it) }
        mediaSourceId?.let { put("MediaSourceId", it) }
        audioIndex?.let { put("AudioStreamIndex", it) }
        subtitleIndex?.let { put("SubtitleStreamIndex", it) }
        put("AutoOpenLiveStream", true)
        put("EnableDirectPlay", !forceTranscode)
        put("EnableDirectStream", !forceTranscode)
        put("EnableTranscoding", true)
        put("AllowVideoStreamCopy", true)
        put("AllowAudioStreamCopy", true)
        put("DeviceProfile", deviceProfile)
    }), PlaybackInfoResponse.serializer())

    companion object {
        /**
         * Angaben einer Karte. Breite und Hoehe fuer das Tag "4K" oder "HD" (`MediaTags.card`), nicht die Datenstroeme: jede Tonspur und jeder Untertitel
         * jedes Titels war bei weitem das Groesste an einer Antwort. Die Spuren einer Datei stehen beim Einzelabruf in MediaSources.
         */
        const val LIST_FIELDS = "PrimaryImageAspectRatio,ProductionYear,CommunityRating,OfficialRating,RunTimeTicks,ImageBlurHashes,ParentIndexNumber," +
            "IndexNumber,SeriesName,Width,Height,Overview,Taglines,Genres,DateCreated"
        const val DETAIL_FIELDS = "$LIST_FIELDS,People,MediaSources,Chapters,Trickplay,Studios,ProviderIds,RemoteTrailers,CriticRating,ParentId,SeasonName," +
            "SeriesId,SeriesPrimaryImageTag,ExternalUrls"
        const val IMAGE_TYPES = "Primary,Backdrop,Thumb,Logo"
        /** Name und Kennung des Servers, ohne Anmeldung: daran erkennt die App ihn unter jeder Adresse. */
        private const val INFO_PATH = "/System/Info/Public"
        private val ID = Regex("^[0-9a-fA-F-]{8,40}$")
        private const val IDS_PER_REQUEST = 60
        /** Der Pfad der Web-Oberflaeche gehoert nicht zur Adresse des Servers. */
        val ADDRESS_REST = Regex("/web(/.*)?$", RegexOption.IGNORE_CASE)

        /** Kennungen (Eintraege, Benutzer, Aufgaben) nur aus Hex-Ziffern und Bindestrichen, bevor sie in einen Pfad gelangen. */
        fun checkId(id: String?): String {
            val s = id.orEmpty()
            if (!ID.matches(s)) throw JellyfinError(t("Ungültige Kennung", "Invalid ID"), 400)
            return s
        }

        private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Meldungen in der Sprache der App. */
        private fun t(de: String, en: String) = UiLanguage.text(de, en)

        /** Der Kopf darf nur ASCII enthalten: alles andere wird zu "?", Anfuehrungszeichen zu "'". */
        fun asciiOnly(s: String): String = s.map { c -> if (c.code !in 0x20..0x7e) '?' else if (c == '"') '\'' else c }.joinToString("")

        fun <T> decode(text: String?, strategy: DeserializationStrategy<T>): T {
            if (text == null) throw JellyfinError(t("Die Antwort des Servers ist nicht lesbar", "The server’s response can’t be read"))
            return try { JellyJson.decodeFromString(strategy, text) } catch (e: Exception) {
                throw JellyfinError(t("Die Antwort des Servers ist nicht lesbar", "The server’s response can’t be read"))
            }
        }

        fun normalizeServerUrl(input: String): String = try { ServerAddress.normalize(input, ADDRESS_REST) } catch (e: ServerAddress.AddressException) {
            throw JellyfinError(if (e.problem == ServerAddress.Problem.MISSING) t("Server-Adresse fehlt", "Server address missing")
                else t("Ungültige Server-Adresse", "Invalid server address"))
        }

        fun candidateUrls(input: String): List<String> = try { ServerAddress.candidates(input, ADDRESS_REST, 8096) } catch (e: ServerAddress.AddressException) {
            throw JellyfinError(if (e.problem == ServerAddress.Problem.MISSING) t("Server-Adresse fehlt", "Server address missing")
                else t("Ungültige Server-Adresse", "Invalid server address"))
        }

        data class ProbedServer(val url: String, val name: String, val version: String?, val id: String)

        /**
         * Welcher Server unter dieser Adresse antwortet, oder dass sein Zertifikat nicht gilt; sonst null. Ohne Token (die Frage braucht keins), ohne
         * Umleitung und mit kurzer Frist: meist geht es um eine Adresse, die vielleicht gar nicht geht.
         */
        suspend fun serverAt(url: String, http: OkHttpClient = Http.shared): CastRules.Found? {
            val at = (url.trimEnd('/') + INFO_PATH).toHttpUrlOrNull() ?: return null
            val call = http.newCall(Request.Builder().url(at).header("Accept", "application/json").build())
            call.timeout().timeout(3, TimeUnit.SECONDS)
            return try {
                call.read { r -> if (r.isSuccessful) decode(r.body?.string(), PublicInfo.serializer()).id?.let { CastRules.Found(it) } else null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val certificate = generateSequence<Throwable>(e) { it.cause }.take(8).any { it is CertificateException || it is SSLPeerUnverifiedException }
                if (certificate) CastRules.Found(null, untrusted = true) else null
            }
        }

        /**
         * Grund eines gescheiterten Versuchs der Adresspruefung und wie viel er ueber den Server sagt (`rank`, Apple JellyfinClient.meaning, Build 115.9):
         * 3 er antwortete, ist aber kein Jellyfin; 2 Name unbekannt, Frist, kein Netz und Uebriges (gilt fuer die ganze Adresse); 1 die sichere Verbindung
         * scheiterte (betrifft nur https); 0 abgelehnt oder abgebrochen (an diesem Port lauscht nichts; unter anderem Schema oder Port kann der Server
         * laufen). `code`: Fehlernummer des Systems (ECONNREFUSED …) oder die Art des Fehlers, fuers Protokoll; der Text allein sagt nicht immer, was geschah.
         */
        data class ProbeReason(val rank: Int, val code: String, val de: String, val en: String) {
            /** Der Grund in der Sprache der App (Meldung); das Protokoll schreibt ihn deutsch wie das Wiedergabe-Protokoll. */
            val text: String get() = t(de, en)
            val timedOut: Boolean get() = code == TIMEOUT_CODE
        }

        private const val TIMEOUT_CODE = "TIMEOUT"
        private val ERRNO = Regex("\\b(E[A-Z]{4,})\\b")

        fun probeReason(e: Throwable): ProbeReason {
            if (e is JellyfinError && !e.isNetworkProblem) {
                val m = e.message.orEmpty()
                return ProbeReason(3, if (e.status > 0) e.status.toString() else "", m, m)
            }
            // Android meldet die Fehlernummer im Text der Ausnahme ("ECONNREFUSED (Connection refused)"), die JVM der Tests nur die Art
            val chain = generateSequence(e) { it.cause }.take(8).toList()
            val errno = chain.firstNotNullOfOrNull { ERRNO.find(it.message.orEmpty())?.value }
            val root = chain.lastOrNull { it !is JellyfinError } ?: e
            val code = errno ?: root.javaClass.simpleName
            fun has(type: Class<out Throwable>) = chain.any { type.isInstance(it) }
            return when {
                errno in UNREACHABLE || has(NoRouteToHostException::class.java) -> ProbeReason(2, code, "Netz nicht erreichbar", "Network unreachable")
                (e as? JellyfinError)?.code == JellyfinError.Code.TIMEOUT || has(InterruptedIOException::class.java) || errno == "ETIMEDOUT" ->
                    ProbeReason(2, TIMEOUT_CODE, "Zeitüberschreitung", "Timed out")
                has(UnknownHostException::class.java) -> ProbeReason(2, code, "Name des Servers unbekannt", "Server name unknown")
                has(SSLException::class.java) || has(CertificateException::class.java) -> ProbeReason(1, code, "Sichere Verbindung gescheitert", "Secure connection failed")
                errno in REFUSED || has(ConnectException::class.java) || has(EOFException::class.java) ||
                    chain.any { it is SocketException && it.message.orEmpty().contains("reset", ignoreCase = true) } ->
                    ProbeReason(0, code, "Verbindung abgelehnt", "Connection refused")
                else -> (root.message ?: root.javaClass.simpleName).let { ProbeReason(2, code, it, it) }
            }
        }

        private val UNREACHABLE = setOf("ENETUNREACH", "EHOSTUNREACH", "ENONET")
        private val REFUSED = setOf("ECONNREFUSED", "ECONNRESET", "ECONNABORTED", "EPIPE")

        /** Die Adresse eines Versuchs fuer das Protokoll: Schema, Name, Port und Pfad; nie Benutzer, Kennwort, Abfrage oder Anker (Apple JellyfinClient.traced). */
        fun traced(url: String): String {
            val u = url.toHttpUrlOrNull() ?: return "?"
            val host = if (u.host.contains(':')) "[${u.host}]" else u.host
            val port = if (u.port == okhttp3.HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"
            return "${u.scheme}://$host$port${u.encodedPath.takeIf { it != "/" }.orEmpty()}"
        }

        /**
         * Findet einen erreichbaren Jellyfin-Server. Leitet eine Adresse um (http auf https, umgezogen) oder auf eine Web-Oberflaeche unter einem Pfad
         * (demo.jellyfin.org/stable, Reverse-Proxy /jellyfin), geht es dort weiter, nie von https auf http. Im Fehlerfall nennt die Meldung den Grund, der
         * am meisten sagt (`probeReason`; gleich viel: der zuerst gefundene, https vor http), nicht den letzten: Apple 115.9, eine Adresse ohne Schema,
         * deren Server nur http spricht, meldete sonst die abgelehnte Verbindung von https. Jeder Versuch steht mit Adresse und Grund im
         * Verbindungsprotokoll (`log`), ohne Zugangsdaten.
         */
        suspend fun probe(input: String, http: OkHttpClient = Http.shared, probing: OkHttpClient = Http.probing, log: ((String) -> Unit)? = null): ProbedServer {
            // Das Protokoll ist Beiwerk: ein Fehler dort aendert an der Pruefung nichts
            fun note(line: String) { try { log?.invoke(line) } catch (_: Exception) { } }
            var best: ProbeReason? = null
            val tried = mutableSetOf<String>()
            val queue = ArrayDeque(candidateUrls(input))
            while (queue.isNotEmpty()) {
                val url = queue.removeFirst()
                if (!tried.add(url)) continue
                val client = JellyfinClient(url, deviceId = "probe", http = http)
                try {
                    val info = client.getPublicInfo()
                    val id = info.id ?: throw JellyfinError(t("Das ist kein Jellyfin-Server", "This isn’t a Jellyfin server"))
                    note("Adressprüfung: Jellyfin unter ${traced(url)}")
                    return ProbedServer(url, info.serverName ?: url.toHttpUrlOrNull()?.host ?: "Jellyfin", info.version, id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: JellyfinError) {
                    val reason = probeReason(e)
                    note("Adressprüfung: ${traced(url)} – ${reason.de}${if (reason.code.isEmpty()) "" else " (Code ${reason.code})"}")
                    if (best == null || reason.rank > best.rank) best = reason
                    // Umgeleitet: wohin genau diese Frage fuehrt; sonst (Seite unter einem Pfad), wohin die Startseite fuehrt
                    val moved = if (e.isRedirect) follow(url + INFO_PATH, "application/json", probing) { ServerAddresses.answered(it.hops(), INFO_PATH) } else null
                    if (!e.isNetworkProblem) (moved ?: webBase(url, probing))?.let { if (it !in tried) queue.addFirst(it) }
                }
            }
            val b = best
            if (b != null && b.rank == 3) {
                throw JellyfinError(t("Unter dieser Adresse antwortet kein Jellyfin-Server (${b.text}). Gehört ein Pfad zur Adresse, zum Beispiel server.de/jellyfin?",
                    "No Jellyfin server responds at this address (${b.text}). Does the address include a path, for example example.com/jellyfin?"))
            }
            throw JellyfinError(t("Server nicht erreichbar", "Can’t reach the server") + (b?.let { ": ${it.text}" } ?: ""),
                code = if (b?.timedOut == true) JellyfinError.Code.TIMEOUT else JellyfinError.Code.OFFLINE)
        }

        /** Folgt der Weiterleitung und liefert die Adresse der Web-Oberflaeche ohne "/web...": https://demo.jellyfin.org -> .../stable. */
        private suspend fun webBase(url: String, probing: OkHttpClient): String? = follow(url, "text/html", probing) { r ->
            val final = r.request.url
            val m = Regex("/web(/|$)", RegexOption.IGNORE_CASE).find(final.encodedPath)?.takeUnless { ServerAddresses.downgraded(r.hops()) }
            m?.let {
                final.newBuilder().encodedPath(final.encodedPath.substring(0, it.range.first).ifEmpty { "/" }).query(null).fragment(null).build()
                    .toString().trimEnd('/')
            }?.takeIf { it != url }
        }

        /** Fragt ohne Anmeldung, folgt Umleitungen und liest eine gelungene Antwort; null, wenn es scheitert. */
        private suspend fun follow(url: String, accept: String, probing: OkHttpClient, read: (Response) -> String?): String? {
            val call = probing.newCall(Request.Builder().url(url).header("Accept", accept).build())
            call.timeout().timeout(6, TimeUnit.SECONDS)
            return try {
                call.read { r -> if (r.isSuccessful) read(r) else null }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
    }
}

/** Hilfen fuer rohe JSON-Antworten (Sitzungen, Verwaltung). */
fun JsonElement?.str(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
fun JsonElement?.bool(key: String): Boolean? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull
fun JsonElement?.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
fun JsonElement?.num(key: String): Double? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.doubleOrNull
