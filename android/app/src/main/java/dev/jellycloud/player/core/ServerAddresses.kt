package dev.jellycloud.player.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Zwei Adressen eines Dienstes (Jellyfin-Server eines Profils, Seerr eines Profils), etwa zu Hause und unterwegs (Tailscale, VPN). Vorlage:
 * ServerAddresses.swift der Apple-App (Build 113, 113.8 und 113.9), wie src/shared/server-addresses.js der Windows-App. Hier stehen nur die Regeln;
 * die Verbindung selbst wechselt `AppModel.adoptReachableAddress` bzw. `SeerrHub`.
 *
 * - Die erste Adresse (die interne) hat Vorrang: antwortet sie, gilt sie.
 * - Antwortet die benutzte Adresse nicht, gilt die andere, wenn dort derselbe Dienst antwortet (Kennung des Servers bzw. dasselbe Seerr-Konto).
 * - Die naechste Verbindung beginnt mit der Adresse, die zuletzt antwortete (kein Warten auf eine Adresse, die hier nicht geht).
 * - Ein Profil gehoert zu Server (Kennung) und Benutzer, nicht zu einer Adresse: unter einer neuen angemeldet, bekommt es sie als zweite (`profile`).
 * - Leitet eine gemerkte Adresse um (http auf https, umgezogen), tritt die neue an ihre Stelle (`replaced`), nie eine mit http an die mit https.
 */
object ServerAddresses {
    /** Frist jeder Pruefung einer bekannten Adresse, alle Fragen an sie zusammen: danach gilt sie als stumm, und die andere kommt an die Reihe. */
    const val CHECK_MS = 5_000L
    /** Antwortet ein Dienst unter keiner Adresse, fragt die App so lange nach dem Ende der vorigen Pruefung wieder nach (`AppModel`). */
    const val RETRY_MS = 10_000L
    /** So lange nach der Frage zaehlt eine spaete Antwort der ersten Adresse noch (`LateAnswer`). */
    const val LATE_MS = 30_000L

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

    // ---------- Profile wiedererkennen, Umleitungen ----------

    /** Ist das eine der beiden Adressen? */
    fun belongs(url: String, primary: String, alternate: String?): Boolean = same(url, primary) || alternate != null && same(url, alternate)

    /** Derselbe Rechner, gleich mit welchem Schema und Port. */
    fun sameHost(a: String, b: String): Boolean = a.toHttpUrlOrNull()?.host.let { it != null && it == b.toHttpUrlOrNull()?.host }

    /**
     * Das gemerkte Profil einer Anmeldung: eines dieses Benutzers an DIESER Adresse (erste oder zweite), sonst eines am selben Server (seine Kennung). Kommen
     * mehrere in Frage (doppelt gemerkt), zuerst `preferred`.
     */
    fun profile(saved: List<StoredAccount>, url: String, serverId: String?, userId: String, preferred: String? = null): StoredAccount? {
        val mine = saved.filter { sameId(it.userId, userId) }.sortedByDescending { it.id == preferred }
        return mine.firstOrNull { belongs(url, it.url, it.alternateUrl) } ?: mine.firstOrNull { sameId(it.serverId, serverId) }
    }

    /**
     * Unter welcher Adresse eine Abfrage ohne Anmeldung beantwortet wurde, die Umleitungen folgt. `hops`: die gefragte Adresse samt `path` und jede, zu der es
     * weiterging. null, wenn es woandershin ging (Anmeldeseite eines Netzes) oder unterwegs von https auf http: dorthin geht nie eine Anmeldung.
     */
    fun answered(hops: List<String>, path: String): String? {
        if (downgraded(hops)) return null
        val end = hops.last().substringBefore('?').substringBefore('#').trimEnd('/')
        return if (end.endsWith(path, ignoreCase = true)) end.dropLast(path.length).trimEnd('/') else null
    }

    /** Fuehrt der Weg irgendwo von https auf http? */
    fun downgraded(hops: List<String>): Boolean = hops.zipWithNext().any { (from, to) -> secure(from) && !secure(to) }

    private fun secure(url: String) = url.startsWith("https:", ignoreCase = true)

    /** Die beiden Adressen, nachdem `asked` zu `found` umleitet: `found` tritt an ihre Stelle; fallen dadurch beide zusammen, bleibt eine. */
    fun replaced(primary: String, alternate: String?, asked: String, found: String): Pair<String, String?> {
        fun next(url: String) = if (same(url, asked) && !same(url, found)) found else url
        val first = next(primary)
        return first to alternate?.let(::next)?.takeUnless { same(it, first) }
    }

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
     * Was mit dem bereitgestellten Hinweis "Verbunden über …" geschieht (Apple BottomCapsule.addressNotice): er gilt dem Moment der Verbindung; spielt der
     * Player, entfaellt er. Waehrend der Startanimation, solange ein anderer Hinweis steht und an der aufgeklappten Karte "Auf diesem Gerät fortsetzen"
     * (`cardOpen`) wartet er; der zugeklappten Kapsel geht er vor (bis 1.2.128 entfiel er, solange sie stand).
     */
    fun noticeStep(splash: Boolean, otherNotice: Boolean, cardOpen: Boolean, playing: Boolean): Step = when {
        playing -> Step.DROP
        splash || otherNotice || cardOpen -> Step.WAIT
        else -> Step.SHOW
    }
}
