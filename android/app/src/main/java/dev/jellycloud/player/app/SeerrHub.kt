package dev.jellycloud.player.app

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.LateAnswer
import dev.jellycloud.player.core.SeerrAccount
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrOwner
import dev.jellycloud.player.core.SeerrUser
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /**
     * Alles, was von Seerr zu diesem Profil gemerkt ist, geht (Profil-Kennung, bisherige Seerr-Adresse): getrennt, oder dort ist jetzt ein anderes Konto, ob
     * neu angemeldet oder bei der Pruefung gefunden. Bis 1.2.136 blieben beim anderen Konto die Top 10, und fand es die Pruefung, auch die Mitteilungen.
     */
    private val onForget: (String, String) -> Unit = { _, _ -> },
    /** Unter welcher Adresse Seerr eines Profils zuletzt antwortete (zweite Adresse, `ServerAddresses`); null vergisst sie. */
    private val lastAddress: (String) -> String? = { null },
    private val rememberAddress: (String, String?) -> Unit = { _, _ -> },
    /** Die erste Adresse von Seerr ist jetzt eine andere, weil die alte umleitet (Profil-Kennung, alte, neue): was von ihm gemerkt ist, zieht mit. */
    private val onMoved: (String, String, String) -> Unit = { _, _, _ -> },
    /** Verbindungsprotokoll (Apple 115.9): jeder Wechsel zwischen den beiden Adressen, ohne Zugangsdaten. */
    private val log: (String) -> Unit = {},
    /** Eine Pruefung ist zu Ende: von da an zaehlt der Takt, in dem die App bei einem Ausfall nachfragt. */
    private val onChecked: () -> Unit = {},
    /** Sieht jemand zu? Sonst sieht die App nicht gleich nach, wenn eine Anfrage Seerr nicht erreicht: die Rueckkehr prueft ohnehin. */
    private val watched: () -> Boolean = { true },
) {
    enum class Status { NONE, CHECKING, CONNECTED, UNAUTHORIZED, UNREACHABLE }
    /** `movedTo` (zu UNAUTHORIZED): die Adresse fuehrt zu einem Seerr auf einem anderen Rechner; dorthin geht die Sitzung nicht mit, man meldet sich neu an. */
    data class Connection(val status: Status, val message: String? = null, val movedTo: String? = null) {
        /** Seerr prueft noch oder antwortet gerade nicht: was von ihm gemerkt ist (Top 10 und "Meine Anfragen" der Startseite), bleibt stehen. */
        val keepsRemembered: Boolean get() = status == Status.CHECKING || status == Status.UNREACHABLE
        /** Seerr antwortet nicht, oder seine Adresse fuehrt woandershin (vielleicht nur die Anmeldeseite eines Netzes): die App fragt nach. */
        val isOut: Boolean get() = status == Status.UNREACHABLE || movedTo != null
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
    /** Dazu der Titel (Art, TMDB-Nummer), an dessen Anfrage es lag: eine lange Liste liest nur seinen Stand neu ("Entdecken"). */
    private val _titleChanged = MutableSharedFlow<Pair<String, Int>>(extraBufferCapacity = 64)
    val titleChanged: SharedFlow<Pair<String, Int>> = _titleChanged.asSharedFlow()
    /** Seerr antwortete zuletzt nicht, oder seine Adresse fuehrte woandershin: meldet es sich wieder, laden die Seiten neu (`requested`). */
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
    /** Zaehlt jedes andere Konto (`SeerrOwner.account`); die neue Adresse eines umgezogenen zaehlt nicht. */
    private var account = 0
    /**
     * Wem gehoert, was von Seerr dasteht und gemerkt ist, in diesem Augenblick; null wie `rememberedAddress`. Bis Seerr den Benutzer bestaetigt hat, gilt die
     * Nummer, die das Profil sich gemerkt hat.
     */
    val owner: SeerrOwner? get() {
        val p = profile ?: return null
        return rememberedAddress?.let { SeerrOwner(p.id, it, _user.value?.id ?: p.seerr?.seerrUserId, account) }
    }

    /** Von diesem Seerr und seinem Konto bleibt bei diesem Profil nichts, weder gemerkt noch auf den Seiten. */
    private fun forgetAll(id: String, address: String) {
        if (profile?.id == id) account++
        onForget(id, address)
    }

    private fun clientFor(a: SeerrAccount, base: String = a.url) = SeerrClient(base, a.cookie, origin = a.url, onTrouble = ::troubled)

    /** Mit zweiter Adresse: die Verbindung beginnt unter der Adresse, die zuletzt antwortete (wie bei Jellyfin, `ServerAddresses.start`). */
    private fun startClient(p: StoredAccount, a: SeerrAccount) = clientFor(a, ServerAddresses.start(a.url, a.alternateUrl, lastAddress(p.id)))

    /** Das aktive Profil hat gewechselt (oder ist weg): seine Sitzung laden und pruefen. */
    fun activate(next: StoredAccount?) {
        epoch++
        account++
        profile = next
        _user.value = null
        val saved = next?.seerr
        if (next == null || saved == null) {
            _client.value = null
            _connection.value = Connection(Status.NONE)
            return
        }
        // Auch ohne Sitzung unter der zuletzt benutzten Adresse: dort meldet man sich wieder an
        _client.value = startClient(next, saved)
        if (saved.cookie.isEmpty()) { _connection.value = Connection(Status.UNAUTHORIZED); return }
        _connection.value = Connection(Status.CHECKING)
        start(quiet = false)
    }

    /**
     * Ist `account` das bisherige Profil, das nur umgezogen ist (neue Adresse des Servers, `AccountStore.move`)? Dann bleibt alles stehen: Sitzung, Benutzer
     * und eine laufende Pruefung gehoeren ihm weiter. Wahr, wenn es so ist.
     */
    fun follow(account: StoredAccount): Boolean {
        val p = profile ?: return false
        if (p.id == account.id || accounts.currentId(p.id) != account.id) return false
        profile = account.copy(seerr = p.seerr)
        return true
    }

    /** Die laufende Pruefung (die juengste): der Takt und eine gescheiterte Anfrage warten auf ihr Ende, statt daneben noch eine zu beginnen (`recheck`). */
    private var checking: Job? = null
    private val question = LateAnswer(scope)

    /**
     * Prueft die gemerkte Sitzung: erreichbar (status), gueltig (auth/me), dem richtigen Konto. `quiet`: der Stand bleibt waehrend der Pruefung stehen.
     * Antwortet die benutzte Adresse nicht, kommt die andere an die Reihe, wenn es eine gibt. Sie laeuft im Bereich der App: wer wartet, darf gehen (verliess man
     * die Einstellungen waehrend der Pruefung, stand "Anfragen" bis zur naechsten Rueckkehr in die App auf "Laden").
     */
    suspend fun check(quiet: Boolean = false) = start(quiet).join()

    /** Fragt still nach, wenn nicht gerade eine Pruefung laeuft: eine neue entwertete sie (`epoch`), und keine kaeme je zum Ergebnis. */
    fun recheck() { if (checking?.isActive != true) start(quiet = true) }

    private fun start(quiet: Boolean, late: Answer? = null): Job = scope.launch {
        checkNow(quiet, answer = late)
        onChecked()
    }.also { checking = it }

    /** Eine Anfrage ueber `c` erreichte Seerr nicht (wie `AppModel.troubled`). Den Ausfall stellt erst die Pruefung fest; ist er bekannt, fragt schon der Takt nach. */
    private fun troubled(c: SeerrClient) {
        scope.launch {
            val running = checking?.takeIf { it.isActive }
            running?.join()
            if (_client.value === c && isConnected && watched() && (running == null || c.failedLoads.isDue)) recheck()
        }
    }

    /**
     * Was eine Adresse geantwortet hat: Seerr steht unter `base` (leitete `asked` um, dort), und die Sitzung gehoert dort `user`. null: es nimmt sie nicht mehr an
     * (`expired`), oder `base` ist ein anderer Rechner, und der bekam sie nicht zu sehen.
     */
    private class Answer(val asked: String, val base: String, val user: SeerrUser?, val expired: Boolean = false)

    /** Laeuft die Verbindung ueber die Adresse, die da antwortete? */
    private fun runsOver(a: Answer) = _client.value?.let { ServerAddresses.belongs(it.baseUrl, a.asked, a.base) } == true

    /**
     * Fragt eine Adresse nach Seerr und der Sitzung, in einer Frist (`LateAnswer`). Leitet sie um (http auf https, umgezogen), geht es dort weiter: angemeldete
     * Anfragen folgen keiner Umleitung. Zu einem anderen Rechner nicht: welches Seerr dort antwortet, zeigte erst die Sitzung selbst, und wem es gehoert, der
     * haette sie dann.
     */
    private suspend fun ask(p: StoredAccount, saved: SeerrAccount, address: String): Answer {
        val late = { a: Answer, again: Boolean -> cameLate(p, saved, a, again) }.takeIf { ServerAddresses.same(address, saved.url) }
        return question.ask(p.id, late) {
            val base = SeerrClient.probeKnown(address)
            if (!ServerAddresses.sameHost(base, address)) Answer(address, base, null)
            else try { Answer(address, base, clientFor(saved, base).checking.me()) } catch (e: SeerrError) {
                if (e.status == 401) Answer(address, base, null, expired = true) else throw e
            }
        } ?: throw SeerrError(UiLanguage.text("Zeitüberschreitung", "Timed out"), code = SeerrError.TIMEOUT)
    }

    /**
     * Die erste Adresse antwortet, nachdem sie als stumm galt: eine stille Pruefung mit dieser Antwort, nach der laufenden. Neu gefragt, bliebe ein dauernd
     * langsames Seerr fuer immer stumm. Gehoert die Sitzung inzwischen nicht mehr zum aktiven Profil, zaehlt die Antwort nicht. `again` wie bei
     * `AppModel.cameLate`: hier luede jedes Hin und Her alle Seiten neu, die Seerr zeigen.
     */
    private fun cameLate(p: StoredAccount, saved: SeerrAccount, late: Answer, again: Boolean) {
        if (late.user == null) return
        scope.launch {
            while (checking?.isActive == true) checking?.join()
            if (again && isConnected && !runsOver(late)) return@launch
            if (profile?.id == accounts.currentId(p.id) && profile?.seerr?.cookie == saved.cookie) start(quiet = true, late)
        }
    }

    /** `answer`: schon da, von der spaeten Antwort oder vom Wechsel auf die andere Adresse (`adopting` falsch: der zweite Durchgang wechselt nicht noch einmal). */
    private suspend fun checkNow(quiet: Boolean, adopting: Boolean = true, answer: Answer? = null) {
        val c = _client.value ?: return
        val p = profile ?: return
        val saved = p.seerr ?: return
        if (saved.cookie.isEmpty()) { _connection.value = Connection(Status.UNAUTHORIZED); return }
        val mine = ++epoch
        if (!quiet || _connection.value.status == Status.NONE) _connection.value = Connection(Status.CHECKING)
        // Die erste antwortete spaet, und die Verbindung laeuft laengst ueber die zweite: deren Stand bleibt, es geht nur um den Weg zurueck
        val elsewhere = answer != null && !runsOver(answer)
        var movedTo: String? = null
        val result: Connection = if (elsewhere) _connection.value.let { if (it.movedTo != null) Connection(Status.UNREACHABLE) else it } else try {
            val found = answer ?: ask(p, saved, c.baseUrl)
            if (mine != epoch) return // inzwischen neu angemeldet: die Antwort gilt der alten Sitzung, der neue Benutzer bleibt
            when {
                found.expired -> { _user.value = null; Connection(Status.UNAUTHORIZED) }
                found.user == null -> { movedTo = found.base; Connection(Status.UNREACHABLE) }
                !saved.accepts(found.user, p.userId) -> {
                    // Sitzung eines anderen Kontos: abmelden und nicht weiter verwenden, und im selben Schritt geht, was vom bisherigen gemerkt ist;
                    // die Adresse bleibt fuer "Erneut anmelden"
                    scope.launch { clientFor(saved, found.base).logout() }
                    val cleared = (profile?.seerr ?: saved).copy(cookie = "")
                    keep(cleared)
                    _client.value = clientFor(cleared, c.baseUrl)
                    _user.value = null
                    forgetAll(profileId ?: p.id, cleared.url)
                    Connection(Status.UNAUTHORIZED).also { _connection.value = it }
                }
                else -> {
                    _user.value = found.user
                    if (!ServerAddresses.same(found.base, c.baseUrl)) {
                        _client.value = clientFor(replaceAddress(saved, c.baseUrl, found.base), found.base)
                        rememberAddress(p.id, found.base)
                        requested()
                    }
                    // Die Nummer nachtragen, wo sie fehlt, und zwar dem Eintrag, wie er jetzt ist: waehrend der Pruefung kann eine zweite Adresse
                    // dazugekommen sein
                    profile?.seerr?.takeIf { it.seerrUserId == null }?.let { keep(it.copy(seerrUserId = found.user.id)) }
                    Connection(Status.CONNECTED)
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Connection(Status.UNREACHABLE, e.message) }
        if (mine != epoch) return
        // Steht die Verbindung, gilt sie sofort: ob die erste Adresse wieder geht, zeigt sich daneben
        if (result.status == Status.CONNECTED && !elsewhere) report(result, late = adopting && answer != null)
        val there = if (adopting) adoptReachableAddress(result.status, mine, moved = movedTo != null, late = answer.takeIf { elsewhere }) else null
        if (there != null) return checkNow(quiet = quiet || result.status == Status.CONNECTED, adopting = false, answer = there)
        if (mine != epoch || elsewhere || result.status == Status.CONNECTED) return
        if (movedTo != null) { _user.value = null; outage = true }
        report(movedTo?.let { Connection(Status.UNAUTHORIZED, movedTo = it) } ?: result)
    }

    /** `late`: Seerr antwortete erst nach der Frist (`FailedLoads.take`). */
    private fun report(result: Connection, late: Boolean = false) {
        _connection.value = result
        when (result.status) {
            Status.UNREACHABLE -> {
                outage = true
                // Die Seiten zeigen den gemeinsamen Satz (Apple 121.5), der Grund steht im Protokoll
                ConnectionTrouble.noteTrouble(ConnectionTrouble.current, "Seerr: ${result.message.orEmpty()}")
            }
            Status.CONNECTED -> {
                // Auch ohne Ausfall, wenn etwas nicht zu laden war: vielleicht war Seerr nur kurz fort
                if (_client.value?.failedLoads?.take(wasOut = outage, late) == true) requested()
                outage = false
                onConfirmed()
            }
            else -> Unit
        }
    }

    /**
     * Wie `AppModel.adoptReachableAddress` fuer Jellyfin: antwortete die benutzte Adresse nicht, die andere versuchen; antwortete sie und ist die zweite, still
     * nachsehen, ob die erste wieder geht. Die Sitzung geht erst an eine Adresse, nachdem dort ein Seerr geantwortet hat (`/status`); leitet sie um, tritt die
     * neue an ihre Stelle. `moved`: die benutzte antwortete, fuehrt aber zu einem anderen Rechner. `late`: die spaete Antwort der ersten. Laeuft die Verbindung
     * jetzt ueber die andere Adresse, deren Antwort, sonst null; nach einem Ausfall laden Seiten, die Seerr zeigen, neu.
     */
    private suspend fun adoptReachableAddress(status: Status, mine: Int, moved: Boolean, late: Answer?): Answer? {
        val c = _client.value ?: return null
        val p = profile ?: return null
        val saved = p.seerr ?: return null
        val other = ServerAddresses.other(c.baseUrl, saved.url, saved.alternateUrl) ?: return null
        val failed = when (status) {
            Status.UNREACHABLE -> true
            Status.CONNECTED -> false
            else -> return null // abgelehnte Anmeldung haengt nicht an der Adresse
        }
        if (!failed && ServerAddresses.same(c.baseUrl, saved.url)) {
            rememberAddress(p.id, saved.url)
            return null
        }
        val found = late ?: try { ask(p, saved, other) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        if (mine != epoch || _client.value !== c) return null
        // Fuehrt sie zu einem anderen Rechner, gilt sie nach einem Ausfall trotzdem (der zweite Durchgang bittet um die Anmeldung), sonst bleibt es bei der
        // benutzten; fuehrt auch die woandershin, spraenge die App sonst mit jeder Pruefung hin und her. Ebenso, wenn Seerr dort nur die Sitzung nicht mehr
        // annimmt: bis 1.2.127 hiess es "nicht erreichbar"
        if (!(if (found.user != null) saved.accepts(found.user, p.userId) else failed && (found.expired || !moved))) return null
        // Ersetzt wird eine Adresse erst, wenn die Sitzung dort gilt
        val base = if (found.user != null || found.expired) found.base else other
        val now = if (found.user == null || ServerAddresses.same(base, other)) saved else replaceAddress(saved, other, base)
        _client.value = clientFor(now, base)
        rememberAddress(p.id, base)
        log("Seerr: Adresse gewechselt auf ${JellyfinClient.traced(base)} (${if (failed) "die bisherige antwortet nicht" else "Adresse des Profils wieder erreichbar"})")
        if (failed) requested()
        return found
    }

    /** `asked`, eine der beiden Adressen, leitet zu `found` um: die steht jetzt an ihrer Stelle. Mit der ersten Adresse ziehen die Mitteilungen um. */
    private fun replaceAddress(saved: SeerrAccount, asked: String, found: String): SeerrAccount {
        val (url, alternate) = ServerAddresses.replaced(saved.url, saved.alternateUrl, asked, found)
        log("Seerr: ${JellyfinClient.traced(asked)} leitet um auf ${JellyfinClient.traced(found)}")
        return saved.copy(url = url, alternateUrl = alternate).also { next ->
            profile?.let { if (url != saved.url) onMoved(it.id, saved.url, url) }
            keep(next)
        }
    }

    /** Der neue Stand von Seerr fuer das aktive Profil: hier gilt er sofort, gespeichert wird er in der Reihenfolge der Aufrufe. */
    private fun keep(seerr: SeerrAccount?) {
        val p = profile ?: return
        profile = p.copy(seerr = seerr)
        scope.launch { accounts.setSeerr(p.id, seerr) }
    }

    /**
     * Setzt, aendert oder entfernt (leere Eingabe) die zweite Adresse von Seerr fuer das aktive Profil. Gesetzt wird sie nur, wenn die Sitzung des Profils
     * dort gilt und denselben Benutzer meldet (Seerr fuehrt Sitzungen bei sich: sie gilt nur beim selben Seerr). Leitet sie zu einem anderen Rechner um,
     * sieht der die Sitzung nicht: die App nennt ihn, und wer ihn meint, traegt ihn selbst ein. Benutzt die App gerade die entfernte zweite Adresse, geht
     * sie zurueck an die der Verbindung.
     */
    suspend fun setAlternate(input: String) {
        val p = profile ?: return
        val saved = p.seerr ?: return
        val text = input.trim()
        val alternate = if (text.isEmpty()) null else {
            val url = SeerrClient.probe(text)
            if (ServerAddresses.same(url, saved.url)) throw SeerrError(SAME_ADDRESS)
            if (!ServerAddresses.sameHost(url, SeerrClient.candidateUrls(text).first())) throw SeerrError(leadsTo(url))
            val known = _user.value ?: throw SeerrError(NOT_CONNECTED)
            val user = try { clientFor(saved, url).me() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (user == null || user.id != known.id || !saved.accepts(user, p.userId)) throw SeerrError(OTHER_SEERR)
            url
        }
        // Waehrend der Pruefung getrennt oder das Profil gewechselt: nichts mehr eintragen
        val now = profile?.takeIf { it.id == accounts.currentId(p.id) }?.seerr ?: return
        val next = now.copy(alternateUrl = alternate?.takeUnless { ServerAddresses.same(it, now.url) })
        profile = profile?.copy(seerr = next)
        accounts.setSeerr(p.id, next)
        val c = _client.value
        if (next.alternateUrl == null) {
            rememberAddress(accounts.currentId(p.id), null)
            if (c != null && !ServerAddresses.same(c.baseUrl, next.url)) {
                _client.value = clientFor(next)
                start(quiet = true)
            }
        }
    }

    /** Wo Seerr fuer eine Anmeldung geantwortet hat: gefragt unter `asked` (eine der gemerkten Adressen oder die eingegebene), erreicht unter `base`. */
    private data class Place(val asked: String, val base: String)

    /**
     * Sucht Seerr unter der eingegebenen Adresse; ist es das gemerkte und antwortet es dort nicht, unter seiner anderen (unterwegs). Scheitern beide, sagt die
     * Meldung, woran es bei der eingegebenen lag.
     */
    private suspend fun locate(p: StoredAccount, url: String): Place {
        val saved = p.seerr ?: return Place(url, SeerrClient.probe(url))
        val asked = SeerrClient.candidateUrls(url).firstOrNull { ServerAddresses.belongs(it, saved.url, saved.alternateUrl) }
            ?: return Place(url, SeerrClient.probe(url))
        return try { Place(asked, SeerrClient.probe(asked)) } catch (e: SeerrError) {
            val other = ServerAddresses.other(asked, saved.url, saved.alternateUrl) ?: throw e
            try { Place(other, SeerrClient.probe(other)) } catch (_: SeerrError) { throw e }
        }
    }

    /**
     * Anmelden mit einem Jellyfin-Konto (ueblich: das des Profils). Gespeichert wird nur die Sitzung. Falsch, wenn Seerr waehrenddessen getrennt wurde: dann
     * bleibt es getrennt.
     */
    suspend fun connect(url: String, username: String, password: String): Boolean {
        val p = profile ?: throw SeerrError(NO_PROFILE)
        val place = locate(p, url)
        val cookie = SeerrClient.loginWithJellyfin(place.base, username.trim(), password)
        return adopt(cookie, place, username.trim(), p, mustBelongToProfile = false)
    }

    /**
     * Ohne Passwort: Quick Connect ueber Seerr, bestaetigt mit der Sitzung des Profils am Jellyfin. Genau ein Code, sofort bestaetigt, nie wiederholt.
     * Falsch wie bei `connect`.
     */
    suspend fun connectQuick(url: String): Boolean {
        val p = profile ?: throw SeerrError(NO_PROFILE)
        val jf = jellyfin() ?: throw SeerrError(NO_PROFILE)
        val place = locate(p, url)
        val base = place.base
        if (!SeerrClient.quickConnectAllowed(base, onHomeNetwork())) throw SeerrClient.qcProblem("notAllowed")
        val (code, secret) = SeerrClient.quickConnectInitiate(base)
        val ok = try { jf.quickConnectAuthorize(code) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        if (!ok) throw SeerrClient.qcProblem("unavailable")
        val cookie = SeerrClient.quickConnectAuthenticate(base, secret)
        return adopt(cookie, place, p.userName, p, mustBelongToProfile = true)
    }

    /** Uebernimmt die neue Sitzung; `p`: das Profil, wie es zu Beginn der Anmeldung war. Falsch, wenn es sie nicht mehr haben soll. */
    private suspend fun adopt(cookie: String, place: Place, userName: String, p: StoredAccount, mustBelongToProfile: Boolean): Boolean {
        val base = place.base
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
        // Das Profil, wie es jetzt ist: ist es aktiv, gilt der Stand hier (gespeichert wird nebenher)
        val id = accounts.currentId(p.id)
        val active = profile?.id == id
        val now = if (active) profile else accounts.find(id)
        // Waehrend der Anmeldung getrennt oder das Profil entfernt: getrennt bleibt getrennt, die neue Sitzung meldet sich wieder ab
        if (now == null || p.seerr != null && now.seerr == null) {
            c.logout()
            return false
        }
        // Neu angemeldet unter einer seiner beiden Adressen (unterwegs der zweiten): beide bleiben, an der ersten haengen Mitteilungen und Top 10; leitete
        // sie um, steht die neue an ihrer Stelle. Eine andere Adresse ist ein anderes Seerr
        val known = now.seerr?.takeIf { s -> listOf(place.asked, base).any { ServerAddresses.belongs(it, s.url, s.alternateUrl) } }
        val (url, alternate) = known?.let { ServerAddresses.replaced(it.url, it.alternateUrl, place.asked, base) } ?: (base to null)
        val saved = SeerrAccount(url, cookie, userName, user.jellyfinUserId, alternate, user.id)
        // Die vorige Sitzung dieses Profils bei Seerr abmelden
        if (now.seerr?.cookie != cookie) forget(now)
        // Ein anderes Konto oder ein anderes Seerr: vom bisherigen bleibt nichts
        val other = now.seerr?.takeUnless { known != null && it.accepts(user, now.userId) }
        if (other != null) forgetAll(id, other.url)
        else if (known != null && known.url != url) onMoved(id, known.url, url)
        // Zuerst hier, dann in der Ablage: wer waehrend des Speicherns trennt, trennt schon die neue Verbindung. Inzwischen das Profil gewechselt: die
        // Sitzung gehoert dem Profil, fuer das sie angelegt wurde
        if (active) {
            rememberAddress(id, base)
            profile = now.copy(seerr = saved)
            epoch++
            _client.value = clientFor(saved, base)
            _user.value = user
        }
        withContext(NonCancellable) { accounts.setSeerr(id, saved) }
        if (active && _client.value?.cookie == cookie) {
            _connection.value = Connection(Status.CONNECTED)
            requested()
            onConfirmed()
        }
        return !active || profile?.id != accounts.currentId(id) || profile?.seerr != null
    }

    /** Trennt Seerr fuer das aktive Profil (meldet die Sitzung bei Seerr ab). */
    fun disconnect() {
        val p = profile ?: return
        forget(p)
        p.seerr?.let { forgetAll(p.id, it.url) }
        keep(null)
        rememberAddress(p.id, null)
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

    /** Ebenso, wenn es an der Anfrage eines Titels lag (`titleChanged`). */
    fun requested(mediaType: String, tmdbId: Int) {
        requested()
        _titleChanged.tryEmit(mediaType to tmdbId)
    }

    companion object {
        val SAME_ADDRESS get() = UiLanguage.text("Das ist die Adresse der Verbindung. Trage hier eine andere Adresse desselben Seerr ein.",
            "This is the connection’s address. Enter a different address of the same Seerr here.")
        val NOT_CONNECTED get() = UiLanguage.text("Seerr ist gerade nicht verbunden. Die zweite Adresse lässt sich nur eintragen, solange die Verbindung steht.",
            "Seerr isn’t connected right now. The second address can only be entered while the connection is up.")
        val OTHER_SEERR get() = UiLanguage.text("Unter dieser Adresse antwortet ein anderer Seerr, oder die Anmeldung gilt dort nicht.",
            "A different Seerr responds at this address, or the sign-in isn’t valid there.")
        private fun leadsTo(url: String) = UiLanguage.text("Diese Adresse führt zu $url. Ist das dein Seerr, trage diese Adresse ein.",
            "This address leads to $url. If that’s your Seerr, enter that address.")
        private val NO_PROFILE get() = UiLanguage.text("Kein Profil angemeldet", "No profile signed in")
    }

    /**
     * Eine Anfrage ueber `rejected` scheiterte. Nimmt Seerr die Sitzung nicht mehr an (401), ist sie abgelaufen; Jellyfin laeuft unberuehrt weiter. Wurde
     * inzwischen das Profil gewechselt oder neu angemeldet, betrifft es die jetzige Sitzung nicht. Dass eine Anfrage Seerr gar nicht erreichte, meldet schon
     * die Verbindung selbst (`troubled`).
     */
    fun refused(rejected: SeerrClient, e: Exception) {
        val status = _connection.value.status
        if ((e as? SeerrError)?.status != 401 || _client.value !== rejected || status != Status.CONNECTED && status != Status.CHECKING) return
        _user.value = null
        _connection.value = Connection(Status.UNAUTHORIZED)
    }
}
