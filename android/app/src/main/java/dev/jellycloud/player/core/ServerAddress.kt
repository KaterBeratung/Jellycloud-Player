package dev.jellycloud.player.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Adresse eines Servers aus der Eingabe des Nutzers: eine Regel fuer Jellyfin und Seerr (Vorlage: ServerAddress.swift der Apple-App,
// normalizeServerUrl/candidateUrls in jellyfin.js). Die Clients nennen nur, was bei ihnen anders ist: den Pfad-Rest, den Standardport, die Fehlertexte.

object ServerAddress {
    enum class Problem { MISSING, INVALID }
    class AddressException(val problem: Problem) : IllegalArgumentException(problem.name)

    private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

    /** Schema ergaenzen (http), Schema und Host klein, Standardport weg, Pfad-Rest `strip` und schliessende Schraegstriche weg, ebenso Anfrage,
     *  Fragment und Zugangsdaten. */
    fun normalize(input: String, strip: Regex): String {
        var s = input.trim()
        if (s.isEmpty()) throw AddressException(Problem.MISSING)
        if (!SCHEME.containsMatchIn(s)) s = "http://$s"
        // Schema klein schreiben, bevor OkHttp liest ("HTTPS://")
        s = SCHEME.find(s)!!.value.lowercase() + s.substring(SCHEME.find(s)!!.value.length)
        val url = s.toHttpUrlOrNull() ?: throw AddressException(Problem.INVALID)
        if (url.host.isEmpty()) throw AddressException(Problem.INVALID)
        val path = url.encodedPath.replace(strip, "").trimEnd('/')
        val host = if (url.host.contains(':')) "[${url.host}]" else url.host
        val defaultPort = (url.scheme == "http" && url.port == 80) || (url.scheme == "https" && url.port == 443)
        return "${url.scheme}://$host${if (defaultPort) "" else ":${url.port}"}$path"
    }

    /** Mit Schema: genau diese Adresse. Ohne: https, dann http, und ohne eigenen Port noch http mit `defaultPort` (fuer den Host allein). */
    fun candidates(input: String, strip: Regex, defaultPort: Int): List<String> {
        val s = input.trim()
        if (s.isEmpty()) throw AddressException(Problem.MISSING)
        if (SCHEME.containsMatchIn(s)) return listOf(normalize(s, strip))
        val http = normalize("http://$s", strip)
        val out = mutableListOf(normalize("https://$s", strip), http)
        val hasPort = ("http://$s").toHttpUrlOrNull()?.let { it.port != 80 } ?: false
        if (!hasPort) {
            val host = s.substringBefore('/')
            runCatching { normalize("http://$host:$defaultPort", strip) }.getOrNull()?.let { out += it }
        }
        return out
    }

    /** Adresse ohne Schema ("192.168.1.10:8096", "demo.jellyfin.org/stable"): unterscheidet gleichnamige Server in Listen. */
    fun display(url: String): String = url.replace(SCHEME, "")
}
