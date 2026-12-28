package dev.jellycloud.player.core

import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple Build 121, 121.5, `ConnectionTrouble.swift`; Windows `src/shared/connection-trouble.js`).
 * Die eine Stelle fuer Titel, Satz, Symbol und die kurze Rueckmeldung nach einem vergeblichen "Erneut versuchen"; die Seiten bekommen den Satz ueber
 * `pageError`, `PageStatus` setzt Titel und Symbol danach (`fromMessage`). Der technische Grund steht im Verbindungsprotokoll.
 *
 * Drei Lagen: das System meldet kein Netz (`NO_NETWORK`), es gibt Netz und der Server antwortet nicht (`NO_ANSWER`), oder unter seiner Adresse antwortet
 * ein anderer Jellyfin (`OTHER_SERVER`: dieselbe interne Adresse in einem fremden Netz; bis 1.2.128 stand man dann abgemeldet da). Seerr allein nicht
 * erreichbar oder mit einem Fehler bei der Pruefung: der Text ohne Antwort. Android kennt das Netz auf allen Geraeten (auch auf dem Fernseher, anders als
 * Apple TV); die Texte kommen aus dem Kern in der Sprache der App (`UiLanguage`), damit Seite und `PageStatus` denselben Satz vergleichen.
 */
enum class ConnectionTrouble {
    NO_NETWORK,
    NO_ANSWER,
    OTHER_SERVER;

    val title: String get() = when (this) {
        NO_NETWORK -> UiLanguage.text("Keine Verbindung", "No connection")
        NO_ANSWER -> UiLanguage.text("Über den Wolken ist gerade niemand", "Nobody’s up in the clouds right now")
        OTHER_SERVER -> UiLanguage.text("Hier antwortet ein anderer Server", "A different server is responding here")
    }

    val message: String get() = when (this) {
        NO_NETWORK -> UiLanguage.text("Du bist gerade offline. Prüf deine Verbindung und versuch es noch einmal.",
            "You’re offline right now. Check your connection and try again.")
        NO_ANSWER -> UiLanguage.text("Dein Server antwortet nicht. Prüf deine Verbindung oder versuch es gleich noch einmal.",
            "Your server isn’t responding. Check your connection or try again in a moment.")
        OTHER_SERVER -> UiLanguage.text(
            "Vermutlich bist du in einem fremden Netz. Versuch es in deinem eigenen noch einmal. Hast du deinen Server neu eingerichtet, melde dich neu an.",
            "You’re probably on a different network. Try again when you’re back on yours. If you’ve set up your server again, sign in again.")
    }

    /** Kurz und sachlich: die Rueckmeldung nach einem vergeblichen "Erneut versuchen". */
    val notice: String get() = when (this) {
        NO_NETWORK -> UiLanguage.text("Keine Verbindung", "No connection")
        NO_ANSWER -> UiLanguage.text("Server antwortet nicht", "Server isn’t responding")
        OTHER_SERVER -> UiLanguage.text("Ein anderer Server antwortet", "A different server is responding")
    }

    /** Kennung des Zustands fuer die Bedienungshilfen und die Tests (unabhaengig von Sprache und Wortlaut). */
    val tag: String get() = when (this) {
        NO_NETWORK -> "connectionMissing"
        NO_ANSWER -> "serverNoAnswer"
        OTHER_SERVER -> "otherServer"
    }

    /** Rueckmeldung nach "Erneut versuchen": der Text und die Lage dazu (null: ein anderer Fehler, Symbol Warnung). */
    data class Notice(val text: String, val trouble: ConnectionTrouble?)

    /**
     * Was die App ueber die Lage weiss: ob das System gerade kein Netz meldet, und wohin der technische Grund geht (Verbindungsprotokoll). Gesetzt von
     * der App (`AppModel`), wie `UiLanguage.code`: so geben Seiten und ihre Speicher den gemeinsamen Satz, ohne die App zu kennen. Ohne App (Unit-Tests):
     * Netz da, kein Protokoll.
     */
    class Environment(val networkMissing: () -> Boolean = { false }, val note: (String) -> Unit = {})

    companion object {
        @Volatile
        var environment = Environment()

        /** Die Lage jetzt: meldet das System kein Netz, "Keine Verbindung", sonst "Server antwortet nicht". */
        val current: ConnectionTrouble get() = of(environment.networkMissing())

        /** Die Lage zu einem Fehler: antwortete ein anderer Server, das, sonst die jetzt (`current`). */
        fun of(e: Throwable?): ConnectionTrouble = if (e is JellyfinError && e.code == JellyfinError.Code.OTHER_SERVER) OTHER_SERVER else current

        /**
         * Der Satz, den eine Seite zu einem Fehler zeigt (Apple `AppModel.pageError`): fehlt die Verbindung, der gemeinsame (Grund ins Protokoll), sonst
         * die Meldung des Fehlers. `page`: Name der Seite fuer das Protokoll.
         */
        fun pageError(e: Throwable, page: String): String {
            val detail = detail(e)
            return if (isConnectionError(e)) of(e).also { noteTrouble(it, "$page: $detail") }.message else detail
        }

        /** Lehnt der Server nur diese Anfrage mit 401 ab (die Anmeldung gilt, `AppModel.refused`), fehlt die Berechtigung dafuer. */
        private fun detail(e: Throwable): String =
            if (e is JellyfinError && e.isUnauthorized) UiLanguage.text("Dein Jellyfin-Konto hat dafür keine Berechtigung.",
                "Your Jellyfin account doesn’t have permission for this.")
            else e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

        private val noted = HashMap<String, Long>()

        /** Schreibt den Grund ins Protokoll; dieselbe Zeile hoechstens einmal je Minute (sonst eine Zeile je Seite und je Versuch ohne Server). */
        fun noteTrouble(trouble: ConnectionTrouble, detail: String, now: Long = System.currentTimeMillis()) {
            val what = when (trouble) { NO_NETWORK -> "kein Netz"; NO_ANSWER -> "keine Antwort"; OTHER_SERVER -> "anderer Server" }
            val line = "Keine Verbindung ($what): $detail"
            synchronized(noted) {
                val last = noted[line]
                if (last != null && now - last in 0 until 60_000) return
                noted[line] = now
                if (noted.size > 64) noted.entries.removeAll { now - it.value >= 60_000 }
            }
            environment.note(line)
        }

        /** Wurde der Grund fuer die Rueckmeldung gekuerzt, steht der volle Text im Protokoll. */
        fun logRetryFailure(message: String) {
            if (fromMessage(message) != null || retryNotice(message).text == message) return
            environment.note("Erneut versuchen gescheitert: ${message.replace('\n', ' ')}")
        }

        /** Hoechstlaenge eines Grunds in der Rueckmeldung: eine Zeile in der Kapsel ueber der Reiterleiste. */
        const val BRIEF_LIMIT = 60

        fun of(networkMissing: Boolean): ConnectionTrouble = if (networkMissing) NO_NETWORK else NO_ANSWER

        /** Die Lage zu einem Satz, den eine Seite zeigt; null fuer jeden anderen Fehler. */
        fun fromMessage(message: String?): ConnectionTrouble? = entries.firstOrNull { it.message == message }

        /** Zwischenrechner ohne Server dahinter (Proxy, Cloudflare): 502 bis 504 und 520 bis 530 (Apple 121.1). */
        fun isGatewayStatus(status: Int): Boolean = status in 502..504 || status in 520..530

        /**
         * Sagt der Fehler, dass die Verbindung fehlt (kein Netz, keine Antwort, Frist, Zwischenrechner ohne Server dahinter, Anmeldeseite eines Netzes)?
         * Falsch fuer jede andere Antwort des Servers (auch 500, 404) und fuer die abgelaufene Anmeldung. Eine Weiterleitung zaehlt mit: die App folgt
         * angemeldet keiner (das Token geht nur an den eigenen Server). Entweder stellt sich die Anmeldeseite eines WLANs davor (Apple folgt ihr und
         * erkennt die Seite, `ConnectionCheck.NotJellyfin`), oder der Server ist umgezogen, etwa auf https: dann fuehrt die Pruefung der Adresse das
         * Profil dorthin (`AppModel.troubled`, `SeerrHub.troubled`), und die Seiten laden neu.
         */
        fun isConnectionError(e: Throwable): Boolean = when (e) {
            is JellyfinError -> e.isNetworkProblem || isGatewayStatus(e.status) || e.isRedirect
            is SeerrError -> e.isNetworkProblem || e.isRedirect
            is IOException -> true
            else -> false
        }

        /** Kurzer Grund: die Lage; scheiterte die sichere Verbindung (Zertifikat), das (der aussagekraeftigste Grund). */
        fun shortReason(e: Throwable?, trouble: ConnectionTrouble = of(e)): String {
            var c: Throwable? = e
            while (c != null) {
                if (c is SSLException || c is CertificateException) return UiLanguage.text("Sichere Verbindung gescheitert", "Secure connection failed")
                c = c.cause
            }
            return trouble.notice
        }

        /** Ein kurzer Grund als Satz hinter einem ersten Teil ("Der Favorit wurde nicht gespeichert. Server antwortet nicht."): mit Punkt. */
        fun sentence(reason: String): String = if (reason.isEmpty() || reason.last() in ".!?") reason else "$reason."

        /**
         * Eine Aktion erreichte den Server nicht (Favorit, Gesehen, "Weiterschauen", Titel oeffnen; Apple `noteNotDone`, 121.5 W6): `what` sagt, was nicht
         * geschah ("Der Favorit wurde nicht gespeichert."), der Grund kommt kurz dahinter (`notDoneReason`). Der volle Grund steht im Protokoll, wenn der
         * kurze ihn nicht schon sagt. Die abgelaufene Anmeldung zeigt die App selbst (Anmeldung), nicht hier.
         */
        fun notDone(what: String, e: Throwable?): String {
            val reason = notDoneReason(e)
            val detail = e?.let(::detail)
            if (detail != null && detail != reason) environment.note("$what ${detail.replace('\n', ' ')}")
            return "$what ${sentence(reason)}"
        }

        /** Der kurze Grund zu `notDone`: die eigene Meldung eines Fehlers, der keine fehlende Verbindung ist (gekuerzt), sonst die Lage. */
        fun notDoneReason(e: Throwable?): String =
            if (e != null && !isConnectionError(e)) brief(detail(e)) else shortReason(e)

        /** Nach einem vergeblichen Versuch: zum gemeinsamen Satz die Lage, zu jedem anderen Fehler (etwa HTTP 500) dessen eigene kurze Meldung. */
        fun retryNotice(message: String): Notice = fromMessage(message)?.let { Notice(it.notice, it) } ?: Notice(brief(message), null)

        /** Der erste Satz einer Meldung, wenn er in eine Zeile passt (hoechstens `BRIEF_LIMIT` Zeichen), sonst "Unerwarteter Fehler". */
        fun brief(text: String): String {
            val trimmed = text.trim()
            val first = trimmed.indexOf(". ").let { if (it >= 0) trimmed.substring(0, it) else trimmed }
            if (first.isEmpty() || first.length > BRIEF_LIMIT || '\n' in first) return UiLanguage.text("Unerwarteter Fehler", "Unexpected error")
            return first
        }
    }
}
