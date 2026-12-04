package dev.jellycloud.player.core

/**
 * Zwei Adressen eines Dienstes (Jellyfin-Server eines Profils, Seerr eines Profils), etwa zu Hause und unterwegs (Tailscale, VPN). Vorlage:
 * ServerAddresses.swift der Apple-App (Build 113, 113.8 und 113.9), wie src/shared/server-addresses.js der Windows-App. Hier stehen nur die Regeln;
 * die Verbindung selbst wechselt `AppModel.adoptReachableAddress` bzw. `SeerrHub`.
 *
 * - Die erste Adresse (die interne) hat Vorrang: antwortet sie, gilt sie.
 * - Antwortet die benutzte Adresse nicht, gilt die andere, wenn dort derselbe Dienst antwortet (Kennung des Servers bzw. dasselbe Seerr-Konto).
 * - Die naechste Verbindung beginnt mit der Adresse, die zuletzt antwortete (kein Warten auf eine Adresse, die hier nicht geht).
 */
object ServerAddresses {
    /** Frist der Verbindungspruefung mit zweiter Adresse (statt 25/30 s): antwortet die benutzte nicht, kommt gleich die andere an die Reihe. */
    const val CHECK_MS = 8_000L
    /** Frist fuer den Versuch an der anderen Adresse: nach einem Ausfall 8 s, der stille Weg zurueck zur ersten 4 s. */
    const val TRY_FAILED_MS = 8_000L
    const val TRY_RETURN_MS = 4_000L

    /** Mit welcher Adresse eine Verbindung beginnt: der zuletzt erreichbaren, wenn sie noch die zweite ist, sonst der ersten. */
    fun start(primary: String, alternate: String?, last: String?): String =
        if (alternate != null && last != null && same(last, alternate)) alternate else primary

    /** Die jeweils andere Adresse; null ohne zweite Adresse (oder wenn sie dieselbe ist wie die erste). */
    fun other(current: String, primary: String, alternate: String?): String? {
        if (alternate == null || same(primary, alternate)) return null
        return if (same(current, alternate)) primary else alternate
    }

    /** Dieselbe Adresse, ohne Ruecksicht auf Gross- und Kleinschreibung, Leerraum und schliessende Schraegstriche. */
    fun same(a: String, b: String): Boolean = key(a) == key(b)

    /** Dieselbe Kennung (Server oder Benutzer): Jellyfin nennt sie mit und ohne Bindestriche. Leer oder fehlend ist nie dieselbe. */
    fun sameId(a: String?, b: String?): Boolean {
        val x = a?.replace("-", "")?.lowercase().orEmpty()
        return x.isNotEmpty() && x == b?.replace("-", "")?.lowercase()
    }

    private fun key(url: String): String = url.trim().lowercase().trimEnd('/')
}
