package dev.jellycloud.player.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

// Updates in der App (A12, K19): die Android-Fassungen liegen als Vorabversionen "android-v<Version>" im oeffentlichen Repo (die Windows-App liest nur
// "latest", Vorabversionen sieht sie nicht). Je Release: die APK und `android-latest.json` { version, file, size, sha512 } (tools\publish-android.ps1).
// Die App nimmt die neueste solche Version, laedt die APK, prueft Name, Groesse und SHA-512 und uebergibt sie erst dann dem Installer des Systems.
// Regeln ohne Netz und ohne Oberflaeche, damit sie sich pruefen lassen.

object AppUpdate {
    /** Das oeffentliche Repo der Releases (fest wie die Update-Quelle der Windows-App, nicht einstellbar). */
    const val REPO = "KaterBeratung/Jellycloud-Player"
    const val API = "https://api.github.com/repos/$REPO/releases?per_page=30"
    const val TAG_PREFIX = "android-v"
    const val MANIFEST = "android-latest.json"

    /** Eine angebotene Fassung: Version, Adressen der APK und des Manifests. */
    data class Release(val version: String, val tag: String, val apkName: String, val apkUrl: String, val apkSize: Long, val manifestUrl: String)

    /** Das Manifest zur APK. */
    data class Manifest(val version: String, val file: String, val size: Long, val sha512: String)

    /** "1.2.38" -> [1, 2, 38]; anderes -> null. */
    fun parts(v: String): List<Int>? = Regex("^(\\d{1,4})\\.(\\d{1,4})\\.(\\d{1,5})$").matchEntire(v.trim())?.groupValues?.drop(1)?.map { it.toInt() }

    /** Ist `remote` neuer als `local`? Unlesbares ist nie neuer. */
    fun newer(remote: String, local: String): Boolean {
        val r = parts(remote) ?: return false
        val l = parts(local) ?: return true
        for (i in 0..2) if (r[i] != l[i]) return r[i] > l[i]
        return false
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Adressen nur zu GitHub ueber https (die Antwort der API darf auf nichts anderes zeigen). */
    fun trusted(url: String): Boolean = Regex("^https://(github\\.com|objects\\.githubusercontent\\.com|api\\.github\\.com)/", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /**
     * Die neueste Android-Fassung aus der Liste der Releases (GitHub-API): Tag "android-v<Version>", kein Entwurf, mit APK und Manifest. Andere Releases
     * (Windows) und Unlesbares fallen weg.
     */
    fun latest(json: String, trusted: (String) -> Boolean = ::trusted): Release? {
        val list = runCatching { JellyJson.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return null
        return list.mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            if ((r["draft"] as? JsonPrimitive)?.booleanOrNull == true) return@mapNotNull null
            val tag = r.str("tag_name") ?: return@mapNotNull null
            if (!tag.startsWith(TAG_PREFIX)) return@mapNotNull null
            val version = tag.removePrefix(TAG_PREFIX)
            if (parts(version) == null) return@mapNotNull null
            val assets = (r["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            fun url(a: JsonObject) = a.str("browser_download_url")?.takeIf { trusted(it) }
            val apk = assets.firstOrNull { it.str("name")?.endsWith(".apk", ignoreCase = true) == true && url(it) != null } ?: return@mapNotNull null
            val manifest = assets.firstOrNull { it.str("name") == MANIFEST && url(it) != null } ?: return@mapNotNull null
            Release(version, tag, apk.str("name")!!, url(apk)!!, (apk["size"] as? JsonPrimitive)?.longOrNull ?: -1L, url(manifest)!!)
        }.maxWithOrNull { a, b -> if (newer(a.version, b.version)) 1 else if (newer(b.version, a.version)) -1 else 0 }
    }

    /** Liest das Manifest; es muss zur Release passen (Version, Dateiname). */
    fun manifest(json: String, release: Release): Manifest? {
        val o = runCatching { JellyJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val m = Manifest(o.str("version") ?: return null, o.str("file") ?: return null, (o["size"] as? JsonPrimitive)?.longOrNull ?: return null,
            o.str("sha512")?.lowercase()?.takeIf { Regex("^[0-9a-f]{128}$").matches(it) } ?: return null)
        if (m.version != release.version || m.file != release.apkName || m.size <= 0) return null
        if (release.apkSize > 0 && release.apkSize != m.size) return null
        return m
    }

    /** Stimmt die geladene Datei mit dem Manifest ueberein? */
    fun verifies(manifest: Manifest, size: Long, sha512Hex: String): Boolean = size == manifest.size && sha512Hex.lowercase() == manifest.sha512

    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())
}
