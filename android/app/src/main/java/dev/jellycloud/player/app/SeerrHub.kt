package dev.jellycloud.player.app

import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.SeerrAccount
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrUser
import dev.jellycloud.player.core.StoredAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
) {
    enum class Status { NONE, CHECKING, CONNECTED, UNAUTHORIZED, UNREACHABLE }
    data class Connection(val status: Status, val message: String? = null)

    private val _client = MutableStateFlow<SeerrClient?>(null)
    val client: StateFlow<SeerrClient?> = _client.asStateFlow()
    private val _user = MutableStateFlow<SeerrUser?>(null)
    val user: StateFlow<SeerrUser?> = _user.asStateFlow()
    private val _connection = MutableStateFlow(Connection(Status.NONE))
    val connection: StateFlow<Connection> = _connection.asStateFlow()
    /** Eine Anfrage wurde gestellt oder geaendert: Seiten lesen die Staende von Seerr neu (nicht die Mediathek). */
    private val _requestsTick = MutableStateFlow(0)
    val requestsTick: StateFlow<Int> = _requestsTick.asStateFlow()
    /** Anfragen, die auf eine Entscheidung warten (Zahl am Reiter Anfragen; nur fuer Verwalter). */
    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()

    private var epoch = 0
    private var profile: StoredAccount? = null

    val isConnected: Boolean get() = _connection.value.status == Status.CONNECTED && _client.value != null
    /** Das Profil, dem Sitzung und Benutzer gerade gehoeren. */
    val profileId: String? get() = profile?.id

    private fun clientFor(a: SeerrAccount) = SeerrClient(a.url, a.cookie)

    /** Das aktive Profil hat gewechselt (oder ist weg): seine Sitzung laden und pruefen. */
    fun activate(account: StoredAccount?) {
        epoch++
        profile = account
        _user.value = null
        _pending.value = 0
        val saved = account?.seerr
        if (saved == null || saved.cookie.isEmpty()) {
            _client.value = saved?.let(::clientFor)
            _connection.value = if (saved == null) Connection(Status.NONE) else Connection(Status.UNAUTHORIZED)
            return
        }
        _client.value = clientFor(saved)
        _connection.value = Connection(Status.CHECKING)
        scope.launch { check() }
    }

    /** Prueft die gemerkte Sitzung: erreichbar (status), gueltig (auth/me), dem richtigen Konto. `quiet`: der Stand bleibt waehrend der Pruefung stehen. */
    suspend fun check(quiet: Boolean = false) {
        val c = _client.value ?: return
        val p = profile ?: return
        val saved = p.seerr ?: return
        if (saved.cookie.isEmpty()) { _connection.value = Connection(Status.UNAUTHORIZED); return }
        val mine = ++epoch
        if (!quiet || _connection.value.status == Status.NONE) _connection.value = Connection(Status.CHECKING)
        val result: Connection = try {
            withTimeout(25_000) {
                SeerrClient.probe(saved.url)
                try {
                    val user = c.me()
                    if (mine != epoch) return@withTimeout null
                    if (!saved.accepts(user, p.userId)) {
                        // Sitzung eines anderen Kontos: abmelden und nicht weiter verwenden; die Adresse bleibt fuer "Erneut anmelden"
                        scope.launch { c.logout() }
                        val cleared = saved.copy(cookie = "")
                        accounts.setSeerr(p.id, cleared)
                        profile = p.copy(seerr = cleared)
                        _client.value = clientFor(cleared)
                        _user.value = null
                        Connection(Status.UNAUTHORIZED)
                    } else {
                        _user.value = user
                        Connection(Status.CONNECTED)
                    }
                } catch (e: SeerrError) {
                    if (e.status == 401 || e.status == 403) { _user.value = null; Connection(Status.UNAUTHORIZED) } else Connection(Status.UNREACHABLE, e.message)
                }
            } ?: return
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) Connection(Status.UNREACHABLE, "Zeitüberschreitung") else throw e
        } catch (e: Exception) {
            Connection(Status.UNREACHABLE, e.message)
        }
        if (mine != epoch) return
        _connection.value = result
        if (result.status == Status.CONNECTED) {
            onConfirmed()
            refreshPending()
        }
    }

    /** Anmelden mit einem Jellyfin-Konto (ueblich: das des Profils). Gespeichert wird nur die Sitzung. */
    suspend fun connect(url: String, username: String, password: String) {
        val p = profile ?: throw SeerrError("Kein Profil angemeldet")
        val base = SeerrClient.probe(url)
        val cookie = SeerrClient.loginWithJellyfin(base, username.trim(), password)
        adopt(cookie, base, username.trim(), p, mustBelongToProfile = false)
    }

    /** Ohne Passwort: Quick Connect ueber Seerr, bestaetigt mit der Sitzung des Profils am Jellyfin. Genau ein Code, sofort bestaetigt, nie wiederholt. */
    suspend fun connectQuick(url: String) {
        val p = profile ?: throw SeerrError("Kein Profil angemeldet")
        val jf = jellyfin() ?: throw SeerrError("Kein Profil angemeldet")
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
            throw SeerrError("Seerr nennt zu dieser Anmeldung kein Jellyfin-Konto. Melde dich mit einem Jellyfin-Konto an.")
        }
        if (mustBelongToProfile && !user.belongsTo(p.userId)) {
            c.logout()
            throw SeerrClient.qcProblem("foreignAccount")
        }
        val saved = SeerrAccount(base, cookie, userName, user.jellyfinUserId)
        // Die vorige Sitzung dieses Profils bei Seerr abmelden
        p.seerr?.takeIf { it.cookie.isNotEmpty() && it.cookie != cookie }?.let { old -> scope.launch { clientFor(old).logout() } }
        accounts.setSeerr(p.id, saved)
        // Inzwischen das Profil gewechselt: die Sitzung gehoert dem Profil, fuer das sie angelegt wurde
        if (profile?.id != p.id) return
        profile = p.copy(seerr = saved)
        epoch++
        _client.value = c
        _user.value = user
        _connection.value = Connection(Status.CONNECTED)
        onConfirmed()
        scope.launch { refreshPending() }
    }

    /** Trennt Seerr fuer das aktive Profil (meldet die Sitzung bei Seerr ab). */
    fun disconnect() {
        val p = profile ?: return
        p.seerr?.let {
            forget(it)
            onDisconnected(p.id, it.url)
        }
        scope.launch { accounts.setSeerr(p.id, null) }
        profile = p.copy(seerr = null)
        epoch++
        _client.value = null
        _user.value = null
        _pending.value = 0
        _connection.value = Connection(Status.NONE)
    }

    /** Meldet eine Sitzung bei Seerr ab (Profil entfernt, abgemeldet). */
    fun forget(account: SeerrAccount) {
        if (account.cookie.isNotEmpty()) scope.launch { clientFor(account).logout() }
    }

    /** Eine Anfrage wurde gestellt oder geaendert. */
    fun requested() {
        _requestsTick.value++
        scope.launch { refreshPending() }
    }

    suspend fun refreshPending() {
        val c = _client.value ?: return
        val perms = _user.value?.permissions
        if (!dev.jellycloud.player.core.SeerrState.canManageRequests(perms)) { _pending.value = 0; return }
        _pending.value = try { c.pendingRequestCount() } catch (e: CancellationException) { throw e } catch (_: Exception) { _pending.value }
    }

    /** Eine Anfrage an Seerr wurde mit 401 abgelehnt: die Sitzung gilt nicht mehr (Jellyfin laeuft unberuehrt weiter). */
    fun sessionExpired() {
        if (_connection.value.status == Status.CONNECTED) {
            _user.value = null
            _connection.value = Connection(Status.UNAUTHORIZED)
        }
    }
}
