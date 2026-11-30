package dev.jellycloud.player

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class Session(val base: String, val userId: String, val token: String, val name: String, val deviceId: String) {
    val authorization: String get() = buildString {
        append("MediaBrowser Client=\"Jellycloud\", Device=\"Android\", DeviceId=\"")
        append(headerValue(deviceId))
        append("\", Version=\"${BuildConfig.VERSION_NAME}\"")
        if (token.isNotEmpty()) append(", Token=\"${headerValue(token)}\"")
    }

    private fun headerValue(value: String): String {
        require(value.isNotBlank() && value.all { it.code in 32..126 && it !in "\"\\," }) {
            "Ungültige Jellyfin-Sitzung."
        }
        return value
    }

    override fun toString() = "Session(userId=$userId)"
}

data class Title(
    val id: String,
    val name: String,
    val type: String,
    val imageTag: String,
    val overview: String,
    val positionMs: Long,
    val durationMs: Long
)

class CatalogError(val status: Int, message: String) : IOException(message)

object Catalog {
    // A redirect may change origin. Login bodies and authorization belong to the configured server.
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val logoutHttp = http.newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val videoTypes = "Movie,Series,Episode"

    fun login(base: String, name: String, password: String, deviceId: String): Session {
        val username = name.trim()
        require(username.isNotEmpty()) { "Bitte einen Benutzernamen eingeben." }
        val session = Session(normalizeBase(base), "", "", username, deviceId)
        val credentials = JSONObject().put("Username", username).put("Pw", password)
        val request = request(session, "Users/AuthenticateByName")
            .post(credentials.toString().toRequestBody(jsonType)).build()
        val auth = json(request, login = true) as? JSONObject
        val user = auth?.optJSONObject("User")
        val id = (user?.opt("Id") as? String).orEmpty()
        val token = (auth?.opt("AccessToken") as? String).orEmpty()
        if (id.isBlank() || token.isBlank()) throw IOException("Die Anmeldung lieferte keine gültige Sitzung.")
        return session.copy(userId = pathId(id), token = token, name = user?.optString("Name").orEmpty().ifBlank { username })
            .also { it.authorization }
    }

    fun logout(s: Session) {
        val request = request(s, "Sessions/Logout").post(ByteArray(0).toRequestBody(null)).build()
        try {
            logoutHttp.newCall(request).execute().close()
        } catch (_: IOException) {
            // Local logout is immediate, including when the old server is unreachable.
        }
    }

    fun resume(s: Session): List<Title> = list(
        s, "UserItems/Resume", mapOf("mediaTypes" to "Video", "limit" to "24"),
        fallback = "Users/${pathId(s.userId)}/Items/Resume"
    )

    fun latest(s: Session): List<Title> = list(
        s, "Items/Latest", mapOf("includeItemTypes" to videoTypes, "groupItems" to "true", "limit" to "32"),
        fallback = "Users/${pathId(s.userId)}/Items/Latest"
    )

    fun browse(s: Session, type: String, start: Int, limit: Int): List<Title> {
        require(type == "Movie" || type == "Series") { "Unbekannte Bibliothek." }
        require(start >= 0 && limit > 0)
        return list(s, "Items", mapOf(
            "recursive" to "true", "includeItemTypes" to type, "sortBy" to "SortName",
            "sortOrder" to "Ascending", "startIndex" to start.toString(), "limit" to limit.toString()
        ))
    }

    fun search(s: Session, query: String): List<Title> {
        if (query.isBlank()) return emptyList()
        return list(s, "Items", mapOf(
            "searchTerm" to query.trim(), "recursive" to "true", "includeItemTypes" to videoTypes, "limit" to "100"
        ))
    }

    fun favorites(s: Session): List<Title> = list(s, "Items", mapOf(
        "filters" to "IsFavorite", "recursive" to "true", "sortBy" to "SortName", "includeItemTypes" to videoTypes
    ))

    fun children(s: Session, id: String, type: String): List<Title> = when (type) {
        "Series" -> list(s, "Shows/${pathId(id)}/Seasons")
        "Season" -> list(s, "Items", mapOf(
            "parentId" to pathId(id), "includeItemTypes" to "Episode", "sortBy" to "IndexNumber,SortName"
        ))
        else -> emptyList()
    }

    fun detail(s: Session, id: String): Title = list(s, "Items", mapOf("ids" to pathId(id))).firstOrNull()
        ?: throw CatalogError(404, "Dieser Titel ist nicht mehr verfügbar.")

    fun image(s: Session, item: Title, width: Int): ByteArray? {
        if (item.imageTag.isBlank()) return null
        val maxWidth = width.coerceIn(1, 1920)
        val request = request(s, "Items/${pathId(item.id)}/Images/Primary", mapOf(
            "tag" to item.imageTag, "maxWidth" to maxWidth.toString(), "maxHeight" to (maxWidth * 2).toString(),
            "quality" to "85", "format" to "Jpg"
        )).header("Accept", "image/*").build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            response.body?.boundedBytes(4L * 1024 * 1024)
        }
    }

    private fun list(
        session: Session, path: String, query: Map<String, String> = emptyMap(), fallback: String? = null
    ): List<Title> {
        val params = mapOf(
            "userId" to session.userId, "fields" to "Overview", "enableUserData" to "true",
            "enableImageTypes" to "Primary", "imageTypeLimit" to "1"
        ) + query
        val result = try {
            json(request(session, path, params).build())
        } catch (e: CatalogError) {
            if (fallback == null || (e.status != 404 && e.status != 405)) throw e
            json(request(session, fallback, params).build())
        }
        val items = (result as? JSONArray) ?: (result as? JSONObject)?.optJSONArray("Items")
            ?: throw IOException("Der Server lieferte keine Jellyfin-Titelliste.")
        return buildList {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("Id")
                if (id.isBlank()) continue
                add(Title(
                    id, item.optString("Name"), item.optString("Type"), item.optJSONObject("ImageTags")?.optString("Primary").orEmpty(),
                    if (item.isNull("Overview")) "" else item.optString("Overview"),
                    (item.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0L).coerceAtLeast(0) / 10_000,
                    item.optLong("RunTimeTicks").coerceAtLeast(0) / 10_000
                ))
            }
        }
    }

    private fun request(session: Session, path: String, params: Map<String, String> = emptyMap()): Request.Builder {
        val url = (session.base.trimEnd('/') + "/").toHttpUrl().newBuilder().addPathSegments(path)
        for ((key, value) in params) url.addQueryParameter(key, value)
        return Request.Builder().url(url.build()).header("Authorization", session.authorization).header("Accept", "application/json")
    }

    private fun json(request: Request, login: Boolean = false): Any {
        try {
            return http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val message = when (response.code) {
                        401 -> if (login) "Benutzername oder Passwort ist falsch." else "Die Sitzung ist abgelaufen. Bitte erneut anmelden."
                        403 -> "Dieser Zugriff wurde vom Server verweigert."
                        404 -> "Jellyfin konnte die angeforderte Adresse nicht finden."
                        429 -> "Zu viele Anfragen. Bitte später erneut versuchen."
                        in 300..399 -> "Der Server leitet die Anfrage um. Bitte die endgültige Serveradresse eingeben."
                        else -> "Der Server antwortete mit HTTP ${response.code}."
                    }
                    throw CatalogError(response.code, message)
                }
                val bytes = response.body?.boundedBytes(16L * 1024 * 1024)
                    ?: throw IOException("Leere Serverantwort.")
                try {
                    JSONTokener(bytes.toString(Charsets.UTF_8)).nextValue()
                } catch (e: org.json.JSONException) {
                    throw IOException("Ungültige Jellyfin-Antwort. Bitte die Serveradresse prüfen.", e)
                }
            }
        } catch (e: SocketTimeoutException) {
            throw IOException("Der Server hat nicht rechtzeitig geantwortet.", e)
        } catch (e: UnknownHostException) {
            throw IOException("Servername nicht gefunden. Bitte die Adresse prüfen.", e)
        } catch (e: SSLException) {
            throw IOException("Die sichere Verbindung zum Server konnte nicht hergestellt werden.", e)
        } catch (e: java.net.ConnectException) {
            throw IOException("Verbindung fehlgeschlagen. Bitte Serveradresse und Netzwerk prüfen.", e)
        }
    }

    private fun ResponseBody.boundedBytes(max: Long): ByteArray {
        val input = source()
        if (contentLength() > max || input.request(max + 1)) throw IOException("Die Serverantwort ist zu groß.")
        return input.readByteArray()
    }

    private fun pathId(id: String): String {
        require(id.isNotBlank() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "Ungültige Jellyfin-Kennung." }
        return id
    }

    private fun normalizeBase(raw: String): String {
        val input = raw.trim()
        require(input.isNotEmpty()) { "Bitte eine Serveradresse eingeben." }
        val url = (if ("://" in input) input else "https://$input").toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Ungültige Serveradresse.")
        require(url.username.isEmpty() && url.password.isEmpty()) { "Bitte die Serveradresse ohne Zugangsdaten eingeben." }
        val prefix = url.encodedPath.replace(Regex("/web(?:/.*)?$", RegexOption.IGNORE_CASE), "").trimEnd('/')
        return url.newBuilder().encodedPath(prefix.ifEmpty { "/" }).query(null).fragment(null).build().toString().trimEnd('/')
    }
}
