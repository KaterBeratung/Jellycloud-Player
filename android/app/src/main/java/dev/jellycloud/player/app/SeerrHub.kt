package dev.jellycloud.player.app

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.SeerrAccount
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrUser
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Seerr des aktiven Profils (Vorlage: AppModel.swift der Apple-App, Abschnitt Seerr): die Sitzung gehoert zum Profil und liegt verschluesselt mit
 * ihm (`StoredAccount.seerr`), nie das Passwort. Beim Wechsel des Profils gilt nichts vom vorigen (Benutzer, Rechte, laufende Pruefungen: `epoch`).
 * Verbinden mit Konto und Passwort oder ohne Passwort (Quick Connect ueber Seerr, nur ueber https oder im Heimnetz, die Sitzung muss dem
 * Jellyfin-Konto des Profils gehoeren). Meldet Seerr unter einer gemerkten Sitzung ein anderes Konto, wird sie verworfen.
 */
class SeerrHub(
    private val accounts: AccountStore,
    private val scope: CoroutineScope,
    private val jellyfin: () -> JellyfinClient?,
    private val onHomeNetwork: suspend () -> Boolean?,
    /** Verbindung und Benutzer sind bestaetigt (Start, Rueckkehr, Profilwechsel, Anmelden): ein Anlass fuer den Abgleich der Mitteilungen. */
    private val onConfirmed: () -> Unit = {},
    /** Seerr wurde fuer das Profil getrennt (Profil-Kennung, Seerr-Adresse): seine Mitteilungen gehen mit. */
    private val onDisconnected: (String, String) -> Unit = { _, _ -> },
    /** Unter welcher Adresse Seerr eines Profils zuletzt antwortete (zweite Adresse, `ServerAddresses`); null vergisst sie. */
    private val lastAddress: (String) -> String? = { null },
    private val rememberAddress: (String, String?) -> Unit = { _, _ -> },
    /** Verbindungsprotokoll (Apple 115.9): jeder Wechsel zwischen den beiden Adressen, ohne Zugangsdaten. */
    private val log: (String) -> Unit = {},
) {
    enum class Status { NONE, CHECKING, CONNECTED, UNAUTHORIZED, UNREACHABLE }
    data class Connection(val status: Status, val message: String? = null) {
        /** Seerr prueft noch oder antwortet gerade nicht: was von ihm gemerkt ist (Top 10 der Startseite), bleibt stehen. */
        val keepsRemembered: Boolean get() = status == Status.CHECKING || status == Status.UNREACHABLE
    }

    /**
     * Nach "Erneut versuchen" auf einer Seite ohne Seerr (`check`): der Satz der Seite, solange Seerr nicht erreichbar ist, sonst null (Apple
     * `seerrRetryFailure`, 121.5). Laeuft noch eine neuere Pruefung, hat der Versuch kein eigenes Ergebnis.
     */
    val retryFailure: String? get() = if (_connection.value.status == Status.UNREACHABLE) ConnectionTrouble.current.message else null

    private val _client = MutableStateFlow<SeerrClient?>(null)
    val client: StateFlow<SeerrClient?> = _client.asStateFlow()
    private val _user = MutableStateFlow<SeerrUser?>(null)
    val user: StateFlow<SeerrUser?> = _user.asStateFlow()
    private val _connection = MutableStateFlow(Connection(Status.NONE))
    val connection: StateFlow<Connection> = _connection.asStateFlow()
    /** Eine Anfrage wurde gestellt oder geaendert: Seiten lesen die Staende von Seerr neu (nicht die Mediathek). */
    private val _requestsTick = MutableStateFlow(0)
    val requestsTick: StateFlow<Int> = _requestsTick.asStateFlow()
    /** Seerr antwortete zuletzt nicht: meldet es sich wieder, laden die Seiten neu (`requested`). */
    private var outage = false

    private var epoch = 0
    private var profile: StoredAccount? = null

    val isConnected: Boolean get() = _connection.value.status == Status.CONNECTED && _client.value != null
    /**
     * Die Adresse, unter der das Seerr gefuehrt wird (`SeerrClient.origin`), solange es verbunden ist, noch prueft oder gerade nicht antwortet; null ohne
     * Seerr oder ohne gueltige Sitzung. Fuer das, was von ihm gemerkt ist und beim Start schon stehen soll (Top 10 der Startseite,
     * `Connection.keepsRemembered`).
     */
    val rememberedAddress: String? get() = _client.value?.origin?.takeIf { isConnected || _connection.value.keepsRemembered }
    /** Das Profil, dem Sitzung und Benutzer gerade gehoeren. */
    val profileId: String? get() = profile?.id

    private fun clientFor(a: SeerrAccount, base: String = a.url) = SeerrClient(base, a.cookie, origin = a.url)

    /** Mit zweiter Adresse: die Verbindung beginnt unter der Adresse, die zuletzt antwortete (wie bei Jellyfin, `ServerAddresses.start`). */
    private fun startClient(p: StoredAccount, a: SeerrAccount) = clientFor(a, ServerAddresses.start(a.url, a.alternateUrl, lastAddress(p.id)))

    /** Das aktive Profil hat gewechselt (oder ist weg): seine Sitzung laden und pruefen. */
    fun activate(account: StoredAccount?) {
        epoch++
        profile = account
        _user.value = null
        val saved = account?.seerr
        if (account == null || saved == null) {
            _client.value = null
            _connection.value = Connection(Status.NONE)
            return
        }
        // Auch ohne Sitzung unter der zuletzt benutzten Adresse: dort meldet man sich wieder an
        _client.value = startClient(account, saved)
        if (saved.cookie.isEmpty()) { _connection.value = Connection(Status.UNAUTHORIZED); return }
        _connection.value = Connection(Status.CHECKING)
        scope.launch { checkNow(quiet = false) }
    }

    /**
     * Prueft die gemerkte Sitzung: erreichbar (status), gueltig (auth/me), dem richtigen Konto. `quiet`: der Stand bleibt waehrend der Pruefung stehen.
     * Mit zweiter Adresse eine kurze Frist; antwortet die benutzte Adresse nicht, kommt die andere an die Reihe, und ein zweiter Durchgang prueft dort
     * Anmeldung und Rechte (`adopting`). Sie laeuft im Bereich der App: wer wartet, darf gehen (verliess man die Einstellungen waehrend der Pruefung,
     * stand "Anfragen" bis zur naechsten Rueckkehr in die App auf "Laden").
     */
    suspend fun check(quiet: Boolean = false) = scope.launch { checkNow(quiet) }.join()

    private suspend fun checkNow(quiet: Boolean, adopting: Boolean = true) {
        val c = _client.value ?: return
        val p = profile ?: return
        val saved = p.seerr ?: return
        if (saved.cookie.isEmpty()) { _connection.value = Connection(Status.UNAUTHORIZED); return }
        val mine = ++epoch
        if (!quiet || _connection.value.status == Status.NONE) _connection.value = Connection(Status.CHECKING)
        val result: Connection = try {
            withTimeout(if (saved.alternateUrl != null) ServerAddresses.CHECK_MS else 25_000) {
                SeerrClient.probe(c.baseUrl)
                try {
                    val user = c.me()
                    if (mine != epoch) return@withTimeout null
                    if (!saved.accepts(user, p.userId)) {
                        // Sitzung eines anderen Kontos: abmelden und nicht weiter verwenden; die Adresse bleibt fuer "Erneut anmelden"
                        scope.launch { c.logout() }
                        val cleared = saved.copy(cookie = "")
                        accounts.setSeerr(p.id, cleared)
                        profile = p.copy(seerr = cleared)
                        _client.value = clientFor(cleared, c.baseUrl)
                        _user.value = null
                        Connection(Status.UNAUTHORIZED)
                    } else {
                        _user.value = user
                        Connection(Status.CONNECTED)
                    }
                } catch (e: SeerrError) {
                    // Inzwischen neu angemeldet: abgelehnt wurde die alte Sitzung, der neue Benutzer bleibt
                    if (mine != epoch) return@withTimeout null
                    if (e.status == 401) { _user.value = null; Connection(Status.UNAUTHORIZED) } else Connection(Status.UNREACHABLE, e.message)
                }
            } ?: return
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) Connection(Status.UNREACHABLE, UiLanguage.text("Zeitüberschreitung", "Timed out")) else throw e
        } catch (e: Exception) {
            Connection(Status.UNREACHABLE, e.message)
        }
        if (mine != epoch) return
        // Steht die Verbindung, gilt sie sofort: ob die erste Adresse wieder geht, zeigt sich daneben (bis zu vier Sekunden)
        if (result.status == Status.CONNECTED) report(result)
        if (adopting && saved.alternateUrl != null && adoptReachableAddress(c, p, saved, result.status, mine)) {
            checkNow(quiet = quiet || result.status == Status.CONNECTED, adopting = false)
            return
        }
        if (mine == epoch && result.status != Status.CONNECTED) report(result)
    }

    private fun report(result: Connection) {
        _connection.value = result
        when (result.status) {
            Status.UNREACHABLE -> {
                outage = true
                // Die Seiten zeigen den gemeinsamen Satz (Apple 121.5), der Grund steht im Protokoll
                ConnectionTrouble.noteTrouble(ConnectionTrouble.current, "Seerr: ${result.message.orEmpty()}")
            }
            Status.CONNECTED -> {
                if (outage) requested()
                onConfirmed()
            }
            else -> Unit
        }
    }

    /**
     * Wie `AppModel.adoptReachableAddress` fuer Jellyfin: antwortete die benutzte Adresse nicht, die andere versuchen (8 s); antwortete sie und ist die
     * zweite, still nachsehen, ob die erste wieder geht (4 s). Die Sitzung geht erst an eine Adresse, nachdem dort ein Seerr geantwortet hat (`/status`).
     * Wahr, wenn die Verbindung jetzt ueber die andere Adresse laeuft; nach einem Ausfall laden Seiten, die Seerr zeigen, neu.
     */
    private suspend fun adoptReachableAddress(c: SeerrClient, p: StoredAccount, saved: SeerrAccount, status: Status, mine: Int): Boolean {
        val other = ServerAddresses.other(c.baseUrl, saved.url, saved.alternateUrl) ?: return false
        val failed = when (status) {
            Status.UNREACHABLE -> true
            Status.CONNECTED -> false
            else -> return false // abgelehnte Anmeldung haengt nicht an der Adresse
        }
        if (!failed && ServerAddresses.same(c.baseUrl, saved.url)) {
            rememberAddress(p.id, saved.url)
            return false
        }
        val trial = clientFor(saved, other)
        val reachable = try {
            withTimeout(if (failed) ServerAddresses.TRY_FAILED_MS else ServerAddresses.TRY_RETURN_MS) {
                SeerrClient.probe(trial.baseUrl)
                // Dort antwortet Seerr und nimmt nur die Sitzung nicht mehr an: die Adresse gilt trotzdem, der zweite Durchgang bittet dort um die
                // Anmeldung. Bis 1.2.127 hiess es "nicht erreichbar"
                try { saved.accepts(trial.me(), p.userId) } catch (e: SeerrError) { if (!failed || e.status != 401) throw e; true }
            }
        } catch (_: TimeoutCancellationException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!reachable || mine != epoch || profile?.id != p.id || _client.value !== c) return false
        _client.value = trial
        rememberAddress(p.id, other)
        log("Seerr: Adresse gewechselt auf ${JellyfinClient.traced(other)} (${if (failed) "die bisherige antwortet nicht" else "Adresse des Profils wieder erreichbar"})")
        if (failed) requested()
        return true
    }

    /**
     * Setzt, aendert oder entfernt (leere Eingabe) die zweite Adresse von Seerr fuer das aktive Profil. Gesetzt wird sie nur, wenn die Sitzung des Profils
     * dort gilt und denselben Benutzer meldet (Seerr fuehrt Sitzungen bei sich: sie gilt nur beim selben Seerr). Benutzt die App gerade die entfernte
     * zweite Adresse, geht sie zurueck an die der Verbindung.
     */
    suspend fun setAlternate(input: String) {
        val p = profile ?: return
        val saved = p.seerr ?: return
        val text = input.trim()
        val next = if (text.isEmpty()) saved.copy(alternateUrl = null) else {
            val url = SeerrClient.probe(text)
            if (ServerAddresses.same(url, saved.url)) throw SeerrError(SAME_ADDRESS)
            val known = _user.value ?: throw SeerrError(NOT_CONNECTED)
            val user = try { clientFor(saved, url).me() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (user == null || user.id != known.id || !saved.accepts(user, p.userId)) throw SeerrError(OTHER_SEERR)
            saved.copy(alternateUrl = url)
        }
        if (profile?.id != p.id) return
        accounts.setSeerr(p.id, next)
        profile = p.copy(seerr = next)
        val c = _client.value
        if (next.alternateUrl == null) {
            rememberAddress(p.id, null)
            if (c != null && !ServerAddresses.same(c.baseUrl, next.url)) {
                _client.value = clientFor(next)
                scope.launch { check(quiet = true) }
            }
        }
    }

    /** Anmelden mit einem Jellyfin-Konto (ueblich: das des Profils). Gespeichert wird nur die Sitzung. */
    suspend fun connect(url: String, username: String, password: String) {
        val p = profile ?: throw SeerrError(NO_PROFILE)
        val base = SeerrClient.probe(url)
        val cookie = SeerrClient.loginWithJellyfin(base, username.trim(), password)
        adopt(cookie, base, username.trim(), p, mustBelongToProfile = false)
    }

    /** Ohne Passwort: Quick Connect ueber Seerr, bestaetigt mit der Sitzung des Profils am Jellyfin. Genau ein Code, sofort bestaetigt, nie wiederholt. */
    suspend fun connectQuick(url: String) {
        val p = profile ?: throw SeerrError(NO_PROFILE)
        val jf = jellyfin() ?: throw SeerrError(NO_PROFILE)
        val base = SeerrClient.probe(url)
        if (!SeerrClient.quickConnectAllowed(base, onHomeNetwork())) throw SeerrClient.qcProblem("notAllowed")
        val (code, secret) = SeerrClient.quickConnectInitiate(base)
        val ok = try { jf.quickConnectAuthorize(code) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        if (!ok) throw SeerrClient.qcProblem("unavailable")
        val cookie = SeerrClient.quickConnectAuthenticate(base, secret)
        adopt(cookie, base, p.userName, p, mustBelongToProfile = true)
    }

    private suspend fun adopt(cookie: String, base: String, userName: String, p: StoredAccount, mustBelongToProfile: Boolean) {
        val c = SeerrClient(base, cookie)
        val user = c.me()
        if (user.jellyfinUserId.isEmpty()) {
            c.logout()
            throw SeerrError(UiLanguage.text("Seerr nennt zu dieser Anmeldung kein Jellyfin-Konto. Melde dich mit einem Jellyfin-Konto an.",
                "Seerr doesn’t report a Jellyfin account for this sign-in. Sign in with a Jellyfin account."))
        }
        if (mustBelongToProfile && !user.belongsTo(p.userId)) {
            c.logout()
            throw SeerrClient.qcProblem("foreignAccount")
        }
        // Neu angemeldet unter einer seiner beiden Adressen (unterwegs der zweiten): beide bleiben, an der ersten haengen Mitteilungen und Top 10. Eine
        // andere Adresse ist ein anderes Seerr
        val known = p.seerr?.takeIf { s -> ServerAddresses.same(s.url, base) || s.alternateUrl?.let { ServerAddresses.same(it, base) } == true }
        val saved = SeerrAccount(known?.url ?: base, cookie, userName, user.jellyfinUserId, known?.alternateUrl)
        // Die vorige Sitzung dieses Profils bei Seerr abmelden
        if (p.seerr?.cookie != cookie) forget(p)
        accounts.setSeerr(p.id, saved)
        // Inzwischen das Profil gewechselt: die Sitzung gehoert dem Profil, fuer das sie angelegt wurde
        if (profile?.id != p.id) return
        rememberAddress(p.id, base)
        profile = p.copy(seerr = saved)
        epoch++
        _client.value = clientFor(saved, base)
        _user.value = user
        _connection.value = Connection(Status.CONNECTED)
        requested()
        onConfirmed()
    }

    /** Trennt Seerr fuer das aktive Profil (meldet die Sitzung bei Seerr ab). */
    fun disconnect() {
        val p = profile ?: return
        forget(p)
        p.seerr?.let { onDisconnected(p.id, it.url) }
        scope.launch { accounts.setSeerr(p.id, null) }
        rememberAddress(p.id, null)
        profile = p.copy(seerr = null)
        epoch++
        _client.value = null
        _user.value = null
        _connection.value = Connection(Status.NONE)
    }

    /** Meldet die Sitzung eines Profils bei Seerr ab (Profil entfernt, abgemeldet), unter der Adresse, die zuletzt antwortete. */
    fun forget(account: StoredAccount) {
        val session = account.seerr?.takeIf { it.cookie.isNotEmpty() } ?: return
        val c = startClient(account, session)
        scope.launch { c.logout() }
    }

    /**
     * Die Seiten, die Seerr zeigen, laden neu: eine Anfrage wurde gestellt oder geaendert, neu angemeldet, oder Seerr antwortet wieder (bis 1.2.127 stand
     * nach den beiden letzten weiter der alte Fehler da, bis man "Erneut versuchen" antippte).
     */
    fun requested() {
        outage = false
        _requestsTick.value++
    }

    companion object {
        val SAME_ADDRESS get() = UiLanguage.text("Das ist die Adresse der Verbindung. Trage hier eine andere Adresse desselben Seerr ein.",
            "This is the connection’s address. Enter a different address of the same Seerr here.")
        val NOT_CONNECTED get() = UiLanguage.text("Seerr ist gerade nicht verbunden. Die zweite Adresse lässt sich nur eintragen, solange die Verbindung steht.",
            "Seerr isn’t connected right now. The second address can only be entered while the connection is up.")
        val OTHER_SEERR get() = UiLanguage.text("Unter dieser Adresse antwortet ein anderer Seerr, oder die Anmeldung gilt dort nicht.",
            "A different Seerr responds at this address, or the sign-in isn’t valid there.")
        private val NO_PROFILE get() = UiLanguage.text("Kein Profil angemeldet", "No profile signed in")
    }

    /**
     * Seerr nimmt die Sitzung von `rejected` nicht mehr an (401); Jellyfin laeuft unberuehrt weiter. Wurde inzwischen das Profil gewechselt oder neu angemeldet,
     * betrifft es die jetzige Sitzung nicht.
     */
    fun sessionExpired(rejected: SeerrClient) {
        if (_client.value !== rejected || _connection.value.status != Status.CONNECTED) return
        _user.value = null
        _connection.value = Connection(Status.UNAUTHORIZED)
    }
}
