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

    // ---------- Apple Build 115.9: welche Adresse gerade gilt ----------

    /** Adresse ohne Schema und schliessenden Schraegstrich ("192.0.2.10:8096"), wie StoredAccount.address der Apple-App. */
    fun bare(url: String): String = url.trim().replace(SCHEME, "").trimEnd('/')

    private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

    /**
     * Welche Adresse ein Profil zeigt (Profilmenue, Einstellungen, Profiltafel des Fernsehers): mit zweiter Adresse die, ueber die die App gerade
     * verbunden ist; ohne zweite Adresse, ohne Verbindung (`used` null) oder bei einer fremden Adresse die des Profils.
     */
    fun shown(used: String?, primary: String, alternate: String?): String =
        if (used == null || alternate == null || same(primary, alternate) || !same(used, alternate)) primary else alternate

    enum class Kind { INTERNAL, EXTERNAL }

    /** Inhalt des Hinweises "Verbunden über <Adresse> (intern|extern)": die Adresse ohne Schema und welche der beiden es ist. */
    data class Notice(val kind: Kind, val address: String)

    /** Der Hinweis nach Start, Profilwechsel und eigenem Wechsel; nur fuer Profile mit zweiter Adresse, null bei einer fremden Adresse. */
    fun notice(used: String?, primary: String, alternate: String?): Notice? {
        if (used == null || alternate == null || same(primary, alternate)) return null
        return when {
            same(used, primary) -> Notice(Kind.INTERNAL, bare(used))
            same(used, alternate) -> Notice(Kind.EXTERNAL, bare(used))
            else -> null
        }
    }

    /**
     * Umbruchstellen ohne Breite (U+200B) nach Punkt und Schraegstrich und vor dem Doppelpunkt eines Ports (Apple AddressText.breakable): eine lange
     * Domain bricht an ihren Teilen um statt mitten in einem, der Port bleibt ganz. Sichtbar aendert sich nichts; vorgelesen wird der Text ohne sie.
     */
    fun breakable(address: String): String = buildString {
        address.forEachIndexed { i, c ->
            if (c == ':' && address.getOrNull(i + 1)?.isDigit() == true) append(ZERO_WIDTH_SPACE)
            append(c)
            if (c == '.' || c == '/') append(ZERO_WIDTH_SPACE)
        }
    }

    const val ZERO_WIDTH_SPACE = '​'

    enum class Step { WAIT, SHOW, DROP }

    /**
     * Was mit dem bereitgestellten Hinweis "Verbunden über …" geschieht (Apple BottomCapsule.addressNotice): er gilt dem Moment der Verbindung; steht
     * "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er (er wartet nicht darauf, dass beides geht); waehrend der Startanimation und
     * solange ein anderer Hinweis steht, wartet er.
     */
    fun noticeStep(splash: Boolean, otherNotice: Boolean, handoff: Boolean, playing: Boolean): Step = when {
        handoff || playing -> Step.DROP
        splash || otherNotice -> Step.WAIT
        else -> Step.SHOW
    }

    /** Ein schon sichtbarer Hinweis weicht, sobald "Auf diesem Gerät fortsetzen" erscheint oder der Player aufgeht (Apple keepsAddressNotice). */
    fun keepsNotice(handoff: Boolean, playing: Boolean): Boolean = !handoff && !playing
}
