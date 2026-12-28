package dev.jellycloud.player.app

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.BuildConfig
import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.AppNews
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.AuthResult
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.CastServer
import dev.jellycloud.player.core.ConnectionLog
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.HomeNetwork
import dev.jellycloud.player.core.PlaybackLog
import java.io.File
import java.io.IOException
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.LateAnswer
import dev.jellycloud.player.core.LiveRefresh
import dev.jellycloud.player.core.ServerChange
import dev.jellycloud.player.playback.RemoteChannel
import android.os.SystemClock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import dev.jellycloud.player.core.MyRequests
import dev.jellycloud.player.core.NotificationCenter
import dev.jellycloud.player.core.NotificationFiles
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.SeerrRequest
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SettingsStore
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.core.notificationSource
import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.core.UserDto
import android.widget.Toast
import dev.jellycloud.player.R
import dev.jellycloud.player.core.QuickActions
import dev.jellycloud.player.core.Rankings
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import dev.jellycloud.player.core.ServerAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Der Zustand der App (Vorlage: AppModel.swift der Apple-App): Phase (Start, abgemeldet, angemeldet), gemerkte Profile, aktive Verbindung,
// Anmeldung mit Passwort und Quick Connect, Profile wechseln, hinzufuegen, umbenennen, entfernen, abmelden, abgelaufene Sitzung. Lebt so lange wie
// die Activity samt Drehen (ViewModel); die Profile liegen verschluesselt (`AccountStore`).

class AppModel(application: Application, val accounts: AccountStore) : AndroidViewModel(application) {
    /** Fuer `viewModels()`: die Profile im Keystore des Geraets (Tests setzen `storeFactory`). */
    constructor(application: Application) : this(application, storeFactory(application))

    enum class Phase { LAUNCHING, SIGNED_OUT, SIGNED_IN }

    val settings = SettingsStore(application, viewModelScope)
    val homeNetwork = HomeNetwork(application)
    /** Verbindungsprotokoll (logs/verbindung.log, Apple 115.9): Versuche der Adresspruefung mit Grund, Wechsel zwischen zwei Adressen. */
    val connectionLog = ConnectionLog(logDir(application), days = { settings.prefs.value.logRetentionDays })
    /** Updates in der App (K19): Releases auf GitHub; Tests geben eine eigene Quelle oder keine. */
    val updater = AppUpdater(application, dev.jellycloud.player.BuildConfig.VERSION_NAME, updateApi ?: dev.jellycloud.player.core.AppUpdate.API,
        updateTrusted).also { AppUpdater.current = it }
    private val local = application.getSharedPreferences("jellycloud", Context.MODE_PRIVATE)

    private val _phase = MutableStateFlow(Phase.LAUNCHING)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private val _client = MutableStateFlow<JellyfinClient?>(null)
    val client: StateFlow<JellyfinClient?> = _client.asStateFlow()
    /** Wiedergabe-Protokoll (logs/wiedergabe.log im Ordner der App). */
    val playbackLog = PlaybackLog(logDir(application), days = { settings.prefs.value.logRetentionDays }, server = { client.value?.baseUrl })
    val account: StateFlow<StoredAccount?> = accounts.accounts.map { f -> f.accounts.firstOrNull { it.id == f.activeId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val savedAccounts: StateFlow<List<StoredAccount>> = accounts.accounts.map { it.accounts }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val prefs: StateFlow<AppPrefs> get() = settings.prefs

    private val _isAddingAccount = MutableStateFlow(false)
    val isAddingAccount: StateFlow<Boolean> = _isAddingAccount.asStateFlow()
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _error.asStateFlow()
    private val _quickConnectCode = MutableStateFlow<String?>(null)
    val quickConnectCode: StateFlow<String?> = _quickConnectCode.asStateFlow()
    private val _profileLimitNotice = MutableStateFlow(false)
    val profileLimitNotice: StateFlow<Boolean> = _profileLimitNotice.asStateFlow()
    /** Zaehlt jeden Wechsel des Profils: Seiten bauen sich fuer das neue Profil neu auf. */
    private val _accountEpoch = MutableStateFlow(0)
    val accountEpoch: StateFlow<Int> = _accountEpoch.asStateFlow()
    /**
     * Zaehlt jede abgelaufene Sitzung (`sessionExpired`): die Anmeldeseite beginnt damit neu, mit Adresse und Namen dieses Profils. Bis 1.2.127 blieb sie
     * beim vorigen stehen, wenn der Server das eben gewaehlte gleich auch ablehnte, noch waehrend sie ausblendete.
     */
    private val _expirations = MutableStateFlow(0)
    val expirations: StateFlow<Int> = _expirations.asStateFlow()
    /** Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit, nach dem Player): Seiten aktualisieren ihn ohne Neuaufbau (`itemStateChanged`). */
    private val _itemChanged = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val itemChanged: SharedFlow<String> = _itemChanged.asSharedFlow()
    /** Alles neu laden (Ziehen zum Aktualisieren der Startseite, Rueckkehr nach langer Pause). */
    private val _refresh = MutableStateFlow(0)
    val refresh: StateFlow<Int> = _refresh.asStateFlow()

    /**
     * Was abgespielt werden soll (`play`). Den Player oeffnet das Fenster, das gerade da ist (`MainActivity`): bis der Server geantwortet hat (Folge einer
     * Serie, "Auf diesem Geraet fortsetzen", Kurzbefehl), kann sich das Geraet gedreht haben, und das Fenster des Tipps gibt es nicht mehr.
     */
    private val _plays = Channel<PlayRequest>(Channel.CONFLATED)
    val plays: Flow<PlayRequest> = _plays.receiveAsFlow()

    /**
     * Startet die Wiedergabe, waehrend einer Uebertragung auf dem Fernseher (`CastHub`); nichts, wenn hier schon eine laeuft oder die App nicht mehr zu
     * sehen ist: aus dem Hintergrund geht kein Player auf.
     */
    fun play(request: PlayRequest) {
        if (!AppVisibility.visible.value || PlaybackHost.isActive) return
        when {
            !cast.takes(request) -> _plays.trySend(request)
            // Der Fernseher spielt keine Serie, nur eine Folge; hier sucht sie der Player selbst
            request.item.isSeries -> viewModelScope.launch { PlaybackHost.seriesRequest(getApplication(), this@AppModel, request.item)?.let(::play) }
            else -> cast.play(request)
        }
    }

    /** Der Player wurde eben geschlossen (Apple `playbackStoppedTick`): Karten zeigen die neue Stelle sofort, vor der Antwort des Servers. */
    data class PlaybackStop(val item: BaseItem, val seconds: Double)
    private val _playbackStoppedTick = MutableStateFlow(0)
    val playbackStoppedTick: StateFlow<Int> = _playbackStoppedTick.asStateFlow()
    var lastStop: PlaybackStop? = null
        private set
    /**
     * Die Meldungen des Players sind beim Server (Apple `playbackEndedTick`): Seiten lesen den Stand still nach, ohne Neuaufbau. `at`: wann die Wiedergabe
     * endete (`SystemClock.elapsedRealtime`), etwas vor den Meldungen.
     */
    data class PlaybackDone(val itemIds: Set<String>, val seriesIds: Set<String>, val at: Long = android.os.SystemClock.elapsedRealtime())
    private val _playbackEndedTick = MutableStateFlow(0)
    val playbackEndedTick: StateFlow<Int> = _playbackEndedTick.asStateFlow()
    /** Was seit dem Start der App lief, das Juengste zuletzt: eine Seite, die gerade nicht zu sehen ist, liest spaeter alles nach, nicht nur das Letzte. */
    var playbacks: List<PlaybackDone> = emptyList()
        private set

    fun playbackStopped(stop: PlaybackStop) { lastStop = stop; _playbackStoppedTick.value++ }
    fun playbackConfirmed(done: PlaybackDone) { playbacks += done; _playbackEndedTick.value++ }

    /** Die laufende Anmeldung (Adresse pruefen, anmelden, auf die Bestaetigung eines Codes warten); hoechstens eine, sie endet mit ihrer Seite. */
    private var signInJob: Job? = null

    /** Das Profil, dessen Anmeldung der Server nicht mehr annimmt (`sessionExpired`): die Anmeldeseite steht mit seiner Adresse und seinem Namen da. */
    var expiredAccount: StoredAccount? = null
        private set

    /** Die zuletzt eingegebene Serveradresse (Feld "Server" der Anmeldung). */
    var lastServer: String
        get() = local.getString("lastServer", "").orEmpty()
        set(value) { local.edit().putString("lastServer", value).apply() }

    /**
     * Das eingegebene Passwort, solange das Fenster neu gebaut wird (Drehen): die neue Anmeldeseite nimmt es heraus. Nur im Speicher; in den gesicherten
     * Zustand des Systems, wie Adresse und Name, gehoert es nicht.
     */
    var keptPassword = ""

    /** Die Einfuehrung am Symbol "Auf ein Gerät übertragen" war zu sehen oder hat sich erledigt (einmal je Installation, `CastIntro`). */
    var castIntroduced: Boolean
        get() = local.getBoolean("castIntroduced", false)
        set(value) { local.edit().putBoolean("castIntroduced", value).apply() }

    /** Die zuletzt verbundene Seerr-Adresse (Vorbelegung fuer ein weiteres Profil); keine Zugangsdaten. */
    var lastSeerrUrl: String
        get() = local.getString("lastSeerrUrl", "").orEmpty()
        set(value) { local.edit().putString("lastSeerrUrl", value).apply() }

    /** Gibt es Google Cast auf diesem Geraet? Ohne das zeigt die App nichts davon. */
    private val hasGoogleCast = castHere(application)

    /** Mitteilungen des Systems (Erlaubnis, Zeigen, Zuruecknehmen). */
    val systemNotifications = SystemNotifications(application)
    /**
     * Mitteilungen der App fuer das aktive Profil an seinem Seerr-Server und Neuerungen der App je Profil (Ablage im Ordner der App, ohne Zugangsdaten).
     * Die Neuerungen, die hier gelten: Handy/Tablet oder Fernseher (`television` ist hier noch nicht gesetzt, daher direkt gefragt).
     */
    val notifications = NotificationCenter(
        NotificationFiles(notificationDir(application)),
        onDeliver = { items, profile -> systemNotifications.deliver(items, profile, silent = AppVisibility.visible.value) },
        onWithdraw = { ids, profile -> systemNotifications.withdraw(ids, profile) },
        newsBuild = { AppNews.versionCode(BuildConfig.VERSION_NAME) },
        newsPlatform = if (dev.jellycloud.player.design.isTelevision(application)) AppNews.Platform.TV else AppNews.Platform.PHONE,
        // Kurzbefehle am App-Symbol gibt es erst ab Android 7.1, Uebertragen nur mit Google-Diensten: sonst kein Eintrag dazu
        newsCatalog = AppNews.catalog.filter { (AppShortcuts.supported || it.id != AppNews.SHORTCUTS) && (hasGoogleCast || it.id != AppNews.GOOGLE_CAST) },
    )
    /**
     * Die Top 10 der Startseite: die Rangfolge im Speicher (30 Minuten) und die zuletzt geladene in der Ablage (top10.json: Eintraege der Mediathek,
     * keine Adresse, keine Zugangsdaten). Nach dem Start stehen die Reihen damit sofort da (`HomeStore.load`, Apple 145.22). Abmelden und das Trennen
     * von Seerr leeren beides; von einem entfernten Profil bleibt nichts liegen.
     */
    val rankings = Rankings.Store(Rankings.FileSlot(rankingFile(application)))

    /** Die Reihe "Meine Anfragen" der Startseite, wie sie zuletzt dastand: nach dem Start steht sie damit sofort da, wie die Top 10. */
    val myRequests = MyRequests(Rankings.FileSlot(requestsFile(application)))

    /** Was von Seerr zu diesem Profil gemerkt ist, geht im selben Schritt: getrennt, oder dort ist jetzt ein anderes Konto (`SeerrHub`). */
    private fun forgetSeerr(profile: String, url: String) {
        notifications.forget(profile, url)
        myRequests.forget(profile)
        // Eine Anmeldung kann erst enden, wenn schon ein anderes Profil aktiv ist: dessen Top 10 bleiben
        viewModelScope.launch { if (seerr.profileId == profile) rankings.forget() else keepOwnRankings() }
    }

    /**
     * Gemerkte Top 10 bleiben nur, wenn sie dem aktiven Profil gehoeren (es gibt einen Platz): von einem anderen bleibt nichts liegen. Ist dessen Anmeldung bei
     * Seerr abgelaufen, sind es trotzdem seine.
     */
    private suspend fun keepOwnRankings() = rankings.keepOnly(
        _client.value?.let { c -> seerr.client.value?.let { s -> Rankings.windows(null).map { Rankings.keyFor(c, s.origin, it) } } }.orEmpty())

    /**
     * Unter welcher seiner Adressen ein Profil (bzw. sein Seerr) zuletzt erreichbar war, nur die Adresse: damit beginnt die naechste Verbindung
     * (`ServerAddresses.start`). null entfernt sie.
     */
    private fun lastAddress(key: String): String? = local.getString(key, null)
    private fun rememberAddress(key: String, url: String?) {
        if (url == null) local.edit().remove(key).apply() else local.edit().putString(key, url).apply()
    }
    private fun lastAddressKey(id: String) = "lastAddress.$id"
    private fun lastSeerrAddressKey(id: String) = "lastSeerrAddress.$id"
    /** Die gemerkte Adresse eines Profils, aus denselben Einstellungen, mit denen seine naechste Verbindung beginnt (fuer Tests). */
    internal fun rememberedAddress(id: String): String? = lastAddress(lastAddressKey(id))

    /** Seerr des aktiven Profils (Verbindung, Benutzer und Rechte, Anfragen). */
    val seerr = SeerrHub(accounts, viewModelScope, { _client.value }, {
        _client.value?.let { c -> try { homeNetwork.limits(c).home } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
    }, onConfirmed = { viewModelScope.launch { syncNotifications() } }, onForget = ::forgetSeerr,
        lastAddress = { lastAddress(lastSeerrAddressKey(it)) }, rememberAddress = { id, url -> rememberAddress(lastSeerrAddressKey(id), url) },
        onMoved = { id, from, to -> notifications.moveSeerr(id, from, to); myRequests.moveSeerr(id, from, to) }, log = connectionLog::note,
        onChecked = { checked.value++ }, watched = { AppVisibility.visible.value && !PlaybackHost.isActive })

    /** Sitzungen auf anderen Geraeten: "Auf diesem Geraet fortsetzen", "Laeuft gerade", Fernbedienung. */
    val handoff = HandoffHub(casting = { cast.shows(it) }) { _client.value }

    /** Uebertragen auf ein Geraet mit Google Cast (Plan-Chromecast.md). */
    val cast = CastHub(viewModelScope, castHome(), CastMemory({ local.getString("castMemory", null) }) { local.edit().putString("castMemory", it).apply() },
        online = homeNetwork.changes().map { it != "none" })

    private fun castHome() = object : CastHome {
        override val server get() = _client.value
        override val account get() = this@AppModel.account.value
        override val prefs get() = this@AppModel.prefs.value
        override val isHere get() = hasGoogleCast
        override suspend fun open() = castDevices(getApplication())
        override suspend fun network() = _client.value?.let { withTimeoutOrNull(8_000) { homeNetwork.limits(it) } }
        // Ohne IPv6: daran erkennt die Regel kein Heimnetz
        override suspend fun resolve(host: String) = homeNetwork.resolve(host).filter { ':' !in it }
        override suspend fun probe(url: String) = JellyfinClient.serverAt(url)
        override suspend fun isExpired(server: CastServer, e: Exception) = e is JellyfinError && refused(server as JellyfinClient, e) == null
        override fun playHere(request: PlayRequest) = play(request)
        override fun log(text: String) = connectionLog.note("Google Cast: $text")
    }

    /** "Filter und Sortierung merken" der Mediatheken und die Frage danach (Apple Build 115.4). */
    val libraryFilters = LibraryFilterHub(settings, viewModelScope) { account.value?.id }

    // ---------- Kurzbefehle am App-Symbol (Plan-Apple-B115 N5, Apple 115.1; Regeln: QuickActions) ----------

    /** Der Titel fuer "Weiterschauen" am App-Symbol und das Profil, fuer das die Startseite ihn gelesen hat (`HomeStore.onResume`). */
    private data class ResumeShortcut(val item: BaseItem?, val profile: String)
    private val resumeShortcut = MutableStateFlow<ResumeShortcut?>(null)

    /** Nur fuer das aktive Profil: eine Antwort, die nach einem Wechsel des Profils noch fuer das vorige kommt, zaehlt nicht. */
    fun rememberResume(item: BaseItem?, profile: String?) {
        if (profile == null || profile != account.value?.id) return
        resumeShortcut.value = ResumeShortcut(item, profile)
    }

    /** Die Kurzbefehle, die gerade am App-Symbol stehen sollen (`QuickActions.entries`); `AppShortcuts` meldet sie dem System. */
    val quickActionEntries: StateFlow<List<QuickActions.Entry>> = combine(phase, account, resumeShortcut) { p, a, r ->
        QuickActions.entries(p == Phase.SIGNED_IN, a?.id, r?.item, r?.profile, seerrConnected = a?.seerr != null)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val shortcuts = AppShortcuts(application)
    /** Handy und Tablet ab Android 7.1; der Fernseher kennt keine Kurzbefehle am App-Symbol. */
    private val shortcutsHere = AppShortcuts.supported && !dev.jellycloud.player.design.isTelevision(application)

    /** Meldet die Kurzbefehle noch einmal (neue Activity, etwa nach einem Wechsel der Sprache: dieselben Eintraege mit den Texten der neuen). */
    fun publishShortcuts() {
        if (shortcutsHere && phase.value != Phase.LAUNCHING) shortcuts.publish(quickActionEntries.value)
    }

    /**
     * "Weiterschauen" am App-Symbol: holt den Titel mit seinem aktuellen Stand beim Server (die gemerkte Stelle kann sich auf einem anderen Geraet
     * geaendert haben); null, wenn es nichts abzuspielen gibt. Ist die Sitzung abgelaufen, steht gleich die Anmeldung da; sonst sagt ein Hinweis, dass es
     * nicht ging, und kurz den Grund (`ConnectionTrouble.notDone`).
     */
    suspend fun quickResumeItem(itemId: String): BaseItem? {
        val c = _client.value ?: return null
        return try {
            c.getItem(itemId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            (if (e is JellyfinError) refused(c, e) else e)?.let {
                Toast.makeText(getApplication(), ConnectionTrouble.notDone(getApplication<Application>().getString(R.string.quick_resume_failed), it),
                    Toast.LENGTH_LONG).show()
            }
            null
        }
    }

    /** Die Oberflaeche steht (Startseite geladen oder gescheitert): die Startanimation darf aus ihrem ersten Bild loslaufen. */
    private val _startReady = MutableStateFlow(false)
    val startReady: StateFlow<Boolean> = _startReady.asStateFlow()
    fun markStartReady() { _startReady.value = true }

    /**
     * Was der Server ueber die Verbindung `client` zuletzt sagte: der Benutzer (`me`), warum er nicht antwortete (`failure`, null: er antwortet), und ob unter
     * seiner Adresse ein anderer antwortete (`foreign`, `ask`). Es haengt an der Verbindung: fuer die naechste gilt nichts davon, ohne dass es jemand loescht.
     */
    private data class Standing(val client: JellyfinClient, val me: UserDto? = null, val failure: JellyfinError? = null, val foreign: Boolean = false)
    private val _standing = MutableStateFlow<Standing?>(null)
    private fun standing(c: JellyfinClient?): Standing? = _standing.value?.takeIf { it.client === c }
    /** Zaehlt jede beendete Pruefung, von Jellyfin wie von Seerr: von da an zaehlt der Takt, in dem die App bei einem Ausfall nachfragt (`init`). */
    private val checked = MutableStateFlow(0)
    private val question = LateAnswer(viewModelScope)

    /** Das Konto des aktiven Profils ist Administrator des Jellyfin-Servers (aus /Users/Me): dann gibt es Einstellungen › Admin. */
    val serverAdmin: StateFlow<Boolean> = combine(_client, _standing) { c, _ -> standing(c)?.me?.policy?.isAdministrator == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        // Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5): ohne Netz laut System "Keine Verbindung", sonst "Server antwortet nicht"; der
        // Grund ins Verbindungsprotokoll. Das Netz wird erst beim Fehler gefragt (kein eigener Zuhoerer)
        ConnectionTrouble.environment = ConnectionTrouble.Environment(networkMissing = { homeNetwork.signature() == "none" }, note = connectionLog::note)
        viewModelScope.launch { restore() }
        // Protokolle jenseits der Aufbewahrungsfrist; die Frist aus dem Speicher, nicht der Standard vor dem Laden (der koennte zu frueh loeschen)
        viewModelScope.launch(Dispatchers.IO) {
            val days = settings.current().logRetentionDays
            playbackLog.prune(days)
            connectionLog.prune(days)
        }
        // Beim Start nach einer neuen Version suchen: hoechstens alle 12 Stunden, abschaltbar, still (das Ergebnis steht unter Einstellungen > Info)
        if (updateApi != null) viewModelScope.launch {
            delay(4_000)
            val last = local.getLong("updateCheckedAt", 0L)
            // Gemerkt wird erst eine beantwortete Suche: ohne Netz beim Start faende sie sonst zwoelf Stunden lang nicht statt
            if (settings.current().autoUpdateCheck && System.currentTimeMillis() - last > 12 * 3_600_000L && updater.check() !is AppUpdater.State.Failed) {
                local.edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply()
            }
        }
        // Eine Abfrage oder Uebernahme gehoert zur Anmeldung, fuer die sie lief, nicht zur Adresse: die wechselt auch waehrenddessen (zurueck zur ersten)
        viewModelScope.launch { _client.map { it?.token }.distinctUntilChanged().collect { handoff.reset() } }
        viewModelScope.launch { _client.collect(cast::accountChanged) }
        // Den Benutzer jeder Verbindung liest die Pruefung, die zu ihr gehoert (Start, Profilwechsel); gibt es keine (eben angemeldet, Adresse geaendert), diese
        // Frage. Nannte der Server ihn nicht, fragt das naechste Laden der Seiten noch einmal; antwortete er nicht, der Takt
        viewModelScope.launch {
            _client.collectLatest { c ->
                if (c?.token == null) return@collectLatest
                yield() // wer die Verbindung setzt, beginnt gleich danach ihre Pruefung
                addressJob?.join()
                _refresh.takeWhile { standing(c)?.me == null }.collect {
                    if (standing(c)?.failure == null) try { answered(c, c.getMe()) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                }
            }
        }
        // Live-Aktualisierung (Apple 116.12): solange angemeldet und die App zu sehen ist, eine Verbindung zum Server, die nur zuhoert; bei jedem Wechsel
        // der Verbindung (anderes Profil, andere Adresse) neu, im Hintergrund und nach der Abmeldung zu. Antwortet er nicht, ebenso: nach seiner Rueckkehr
        // steht sie sofort wieder, statt erst nach ihrer eigenen Pause (bis zu einer Minute)
        viewModelScope.launch {
            combine(_client, phase, AppVisibility.visible, _standing) { c, p, visible, _ ->
                c?.takeIf { p == Phase.SIGNED_IN && visible && it.token != null && standing(it)?.failure == null }
            }.distinctUntilChanged { a, b -> a === b }.collectLatest { c -> if (c != null) followServerChanges(c) }
        }
        // Fragt nach, solange Jellyfin oder Seerr nicht antwortet: 10 s nach dem Ende der vorigen Pruefung, still und nur, was fehlt. Nicht im Hintergrund und
        // nicht unter dem Player (dort wechselt keine Adresse); die Rueckkehr und das Ende der Wiedergabe pruefen selbst
        viewModelScope.launch {
            val watching = combine(AppVisibility.visible, phase, PlaybackHost.open) { visible, p, playing -> visible && p == Phase.SIGNED_IN && !playing }
            val jellyfinOut = combine(_client, _standing) { c, _ -> standing(c)?.failure != null }
            combine(watching, jellyfinOut, seerr.connection, checked) { w, j, s, n -> Triple(w && j, w && s.isOut, n) }.distinctUntilChanged()
                .collectLatest { (jellyfin, other, _) ->
                    if (!jellyfin && !other) return@collectLatest
                    delay(ServerAddresses.RETRY_MS)
                    if (jellyfin) checkAddress()
                    if (other) seerr.recheck()
                }
        }
        // Seerr gehoert zum Profil: bei jedem Wechsel die Sitzung des neuen (nichts vom vorigen); ebenso "Weiterschauen" am App-Symbol. Ein Umzug unter
        // eine neue Adresse ist kein Wechsel: dasselbe Profil, nur seine Kennung ist neu
        viewModelScope.launch {
            account.distinctUntilChangedBy { it?.id }.collect {
                if (it != null && seerr.follow(it)) resumeShortcut.value = resumeShortcut.value?.copy(profile = it.id)
                else {
                    resumeShortcut.value = null
                    seerr.activate(it)
                }
            }
        }
        // Kurzbefehle am App-Symbol: bei jeder Aenderung (Weiterschauen geladen, Profil gewechselt, abgemeldet, Seerr verbunden oder getrennt) und noch
        // einmal beim Gang in den Hintergrund (falls das System zuvor abgelehnt hat); nicht waehrend des Starts, solange die Profile nicht gelesen sind
        if (shortcutsHere) viewModelScope.launch {
            combine(phase, quickActionEntries, AppVisibility.visible) { p, e, _ -> p to e }.collect { (p, e) ->
                if (p != Phase.LAUNCHING) shortcuts.publish(e)
            }
        }
        // Ein wartender Kurzbefehl verfaellt ohne Anmeldung (er gehoerte zu einem Profil, das es nicht mehr gibt, und kaeme sonst nach einer spaeteren
        // Anmeldung hinterher) und waehrend "Profil hinzufügen" (Apple: eine Maske ueber der App unterbricht er nicht)
        viewModelScope.launch {
            combine(phase, isAddingAccount, QuickActionInbox.pending) { p, adding, q -> q != null && (p == Phase.SIGNED_OUT || adding) }
                .collect { if (it) QuickActionInbox.clear() }
        }
        // Mitteilungen je Profil und Seerr-Server; ist Seerr schon bestaetigt (eben verbunden), gleich der stille erste Abgleich. Erst nach dem Laden der
        // Profile (restore bereitet dort die Neuerungen der schon gespeicherten vor; vorher galte ein Profil als neu und bekaeme keine)
        viewModelScope.launch {
            phase.first { it != Phase.LAUNCHING }
            account.map { it?.id to it?.seerr?.url }.distinctUntilChanged().collect { (id, url) ->
                notifications.activate(id, url)
                if (seerr.isConnected) launch { syncNotifications() }
            }
        }
        // Rueckkehr in die App: Seerr still pruefen (bestaetigt: Abgleich der Mitteilungen). Solange die App zu sehen ist, gleicht sie jede Minute
        // von selbst ab (Apple 119.9; bis 1.2.96 alle fuenf, bis 1.2.69 alle 15) und jede Viertelstunde still die offenen Seiten (Apple 116.10,
        // `Notifications.contentDue`, unter dem Player erst danach); im Hintergrund nie (Entscheidung A13)
        // Nach laengerer Abwesenheit laden die offenen Seiten neu (wie Windows, AWAY_MS): sonst stuende bis zu einer Viertelstunde der alte Stand da. War beim
        // Gehen ein Nachladen geplant, holt die Rueckkehr es nach, gleich wie lange sie dauerte. Antwortete der Server zuletzt nicht, laedt erst die Pruefung,
        // die ihn wiederfindet (`answered`)
        viewModelScope.launch {
            AppVisibility.returns.drop(1).collect {
                updater.showConfirm()
                checkAddress()
                if (standing(_client.value)?.failure == null) { if (AppVisibility.awayMs >= AWAY_MS) reloadSoon() else catchUpReload() }
                seerr.check(quiet = true)
            }
        }
        // Was unter dem Player faellig wurde, sobald er zu ist und seine Meldungen beim Server sind: vorher laese die Startseite noch einmal die alte Stelle.
        // Kommt keine Bestaetigung (nichts gespielt), nach kurzer Zeit
        viewModelScope.launch {
            PlaybackHost.open.collectLatest { open ->
                if (open || missedReload == null) return@collectLatest
                withTimeoutOrNull(CONFIRM_WAIT_MS) { _playbackEndedTick.drop(1).first() }
                catchUpReload()
            }
        }
        // Bei jedem Wechsel des Netzes pruefen, ob und unter welcher Adresse Jellyfin und Seerr jetzt antworten (Apple networkChanged); im Hintergrund
        // nicht, die Rueckkehr prueft ohnehin. Eine laufende Pruefung gilt noch dem vorigen Netz: nach ihr noch eine, sonst fragte niemand das neue (Seerr
        // beginnt immer neu)
        viewModelScope.launch {
            homeNetwork.changes().drop(1).collect {
                if (!AppVisibility.visible.value) return@collect
                launch { seerr.check(quiet = true) }
                addressJob?.join()
                checkAddress()
            }
        }
        viewModelScope.launch {
            AppVisibility.visible.collectLatest { visible ->
                var pass = 0
                while (visible) {
                    delay(Notifications.INTERVAL_MS)
                    pass++
                    syncNotifications()
                    // Die Seiten laden wie nach "Ziehen zum Aktualisieren", still und an ihrer Stelle (Mediathek: `LibraryStore.reload(keep)`)
                    if (Notifications.contentDue(pass)) reloadSoon()
                }
            }
        }
    }

    /**
     * Gleicht die Mitteilungen ab, wenn Seerr verbunden und der Benutzer bestaetigt ist, und nur fuer das Profil und den Seerr-Server, denen die
     * Mitteilungen gerade gehoeren (nach einem Wechsel nie mit dem Benutzer des vorigen). `own`/`known`: gerade geladene eigene Anfragen und Titel.
     */
    suspend fun syncNotifications(force: Boolean = false, own: List<SeerrRequest>? = null, known: Map<String, SeerrResult> = emptyMap()) {
        val c = seerr.client.value ?: return
        val u = seerr.user.value ?: return
        if (!seerr.isConnected || seerr.profileId == null || seerr.profileId != notifications.profile) return
        // Verglichen wird die Adresse, unter der Seerr gefuehrt wird: ueber die zweite glich bis 1.2.127 nichts ab
        if (c.origin != notifications.seerrUrl?.trimEnd('/')) return
        notifications.sync(c.notificationSource(), u.id, u.permissions, force, own, known)
    }

    /** Das Ziel einer angetippten Mitteilung des Systems wartet, bis die Hauptansicht es oeffnet (auch beim Start durch das Antippen). */
    private val _pendingNotification = MutableStateFlow<Notifications.Target?>(null)
    val pendingNotification: StateFlow<Notifications.Target?> = _pendingNotification.asStateFlow()
    fun openNotification(target: Notifications.Target?) { if (target != null) _pendingNotification.value = target }

    /**
     * Nimmt das wartende Ziel; gilt es fuer das aktive Profil, ist sein Eintrag gelesen und es wird zurueckgegeben. Gehoert es zu einem anderen Profil,
     * bleibt es beim Oeffnen der App: kein Profilwechsel von selbst, nichts aus einem anderen Profil.
     */
    fun acceptNotification(): Notifications.Target? {
        val t = _pendingNotification.value ?: return null
        _pendingNotification.value = null
        if (!Notifications.belongs(t, account.value?.id)) return null
        notifications.markRead(t.id)
        return t
    }

    /**
     * Meldet den Eintrag und, bei Folge und Staffel, danach ihre Serie (`BaseItem.seriesId`): von jeder Folge haengen Stand und "Als Naechstes" der Serie ab,
     * und die Seiten anderer Folgen erfahren von der Staffel nur ueber sie. "Gesehen" an einer Kollektion gilt fuer alle ihre Titel, und die koennen auf
     * jeder Seite stehen: alle lesen still nach.
     */
    fun itemStateChanged(item: BaseItem) {
        if (item.isCollection) return refreshAll()
        _itemChanged.tryEmit(item.id)
        if (item.seriesId != null && item.seriesId != item.id) _itemChanged.tryEmit(item.seriesId)
    }

    fun refreshAll() {
        contentReloadedAt = SystemClock.uptimeMillis()
        missedReload = null
        _refresh.value++
    }

    /**
     * Ein stilles Nachladen, das nicht gleich ging (Player offen, App nicht zu sehen): das Token der Anmeldung, fuer die es gilt. Nach einem Wechsel des
     * Profils oder einer neuen Anmeldung zaehlt es nicht mehr (die Seiten entstehen dann ohnehin neu), nach einem Umzug unter eine andere Adresse schon.
     */
    private var missedReload: String? = null

    /** Laedt die offenen Seiten still neu, unter dem Player und solange die App nicht zu sehen ist, einmal danach (`catchUpReload`). */
    private fun reloadSoon() {
        missedReload = _client.value?.token
        catchUpReload()
    }

    /** Holt nach, was `reloadSoon` nicht gleich durfte: nach dem Schliessen des Players und bei der Rueckkehr. Bis 1.2.128 fiel es weg. */
    private fun catchUpReload() {
        val missed = missedReload ?: return
        if (phase.value != Phase.SIGNED_IN || missed != _client.value?.token) missedReload = null
        else if (LiveRefresh.reloads(PlaybackHost.isActive, AppVisibility.visible.value)) refreshAll()
    }

    // ---------- Live-Aktualisierung (Apple 116.12) ----------

    /** Wann die Inhalte zuletzt nachgeladen wurden (Uhr der Zeitgeber): Mindestabstand der Live-Aktualisierung (`LiveRefresh`). */
    private var contentReloadedAt: Long? = null
    private var liveReload: Job? = null
    private var liveReloadDue: Long? = null
    private var liveReloadAdded = false
    /** Ist ein Nachladen auf eine Meldung des Servers geplant? (fuer Tests) */
    internal val liveReloadPending: Boolean get() = liveReload?.isActive == true
    /** Wann das geplante Nachladen faellig ist (Uhr der Zeitgeber; fuer Tests: ob eine Meldung angekommen ist und es vorgezogen hat). */
    internal val liveReloadDueAt: Long? get() = liveReloadDue

    /**
     * Haelt die Verbindung ohne Steuerung zum Server offen (`RemoteChannel`, wie der Kanal des Players, aber nur zuhoerend) und laedt die offenen Seiten
     * nach, wenn er eine Aenderung meldet. Laeuft, bis die Aufgabe endet (Hintergrund, anderes Profil, andere Adresse, Abmeldung); dann schliesst die
     * Verbindung, und ein geplantes Nachladen kommt bei der Rueckkehr bzw. unter der neuen Adresse gleich (`catchUpReload`).
     */
    private suspend fun followServerChanges(c: JellyfinClient) {
        val channel = RemoteChannel(c.baseUrl, c.authHeader, c.deviceId, false, object : RemoteChannel.Listener {
            override fun onCommand(command: String) = Unit
            override fun onChange(library: Boolean, added: Boolean) = serverChanged(if (library) ServerChange.Library(added) else ServerChange.UserData)
        })
        channel.open()
        try {
            awaitCancellation()
        } finally {
            channel.close()
            if (liveReloadPending) missedReload = c.token
            liveReload?.cancel()
            liveReload = null
            liveReloadDue = null
            liveReloadAdded = false
            catchUpReload()
        }
    }

    /**
     * Eine Meldung des Servers (auf dem Hauptfaden): plant ein Nachladen (`LiveRefresh`). Mehrere Meldungen in der Wartezeit ergeben ein Nachladen; eine
     * Meldung, die frueher nachladen darf als das schon geplante, zieht es vor. Unter dem Player kommt es erst nach dessen Schliessen (`reloadSoon`). Kam
     * etwas dazu, gleichen auch die Mitteilungen ab (eine Anfrage kann erfuellt sein).
     */
    private fun serverChanged(change: ServerChange) {
        val now = SystemClock.uptimeMillis()
        val due = now + LiveRefresh.delayMs(change, contentReloadedAt?.let { now - it })
        if (change is ServerChange.Library && change.added) liveReloadAdded = true
        val planned = liveReloadDue
        if (liveReload?.isActive == true && planned != null && planned <= due) return
        liveReload?.cancel()
        liveReloadDue = due
        liveReload = viewModelScope.launch {
            delay(due - now)
            val added = liveReloadAdded
            liveReload = null
            liveReloadDue = null
            liveReloadAdded = false
            reloadSoon()
            if (added) syncNotifications()
        }
    }
    fun clearError() { _error.value = null; _loginProblem.value = null }
    fun dismissProfileLimitNotice() { _profileLimitNotice.value = false }

    /** Name der App mit Plattform wie die Apple-App seit Build 110: andere Geraete erkennen daran die Art des Geraets (Handoff.deviceKind). */
    private val clientName = if (dev.jellycloud.player.design.isTelevision(application)) "Jellycloud Android TV" else "Jellycloud Android"

    private fun makeClient(baseUrl: String, token: String? = null, userId: String? = null, deviceId: String, origin: String? = null) = JellyfinClient(
        baseUrl, token, userId, deviceId, clientVersion = BuildConfig.VERSION_NAME, deviceName = Build.MODEL ?: "Android", clientName = clientName, origin = origin,
        onTrouble = ::troubled)

    /**
     * Eine Anfrage ueber `c` erreichte den Server nicht, egal welche Seite oder Aktion es traf: einmal still nachsehen (er ist umgezogen, fort oder schon wieder
     * da). Ist der Ausfall bekannt, fragt schon der Takt nach (`init`). Kam der Fehler waehrend einer Pruefung, wartet er auf deren Ende: lud sie ihn schon
     * nach, ist nichts mehr offen.
     */
    private fun troubled(c: JellyfinClient) {
        viewModelScope.launch {
            val running = addressJob?.takeIf { it.isActive }
            running?.join()
            if (_client.value !== c || standing(c)?.failure != null || !AppVisibility.visible.value || PlaybackHost.isActive) return@launch
            if (running == null || c.failedLoads.isDue) checkAddress()
        }
    }

    /** Verbindung eines Profils; ohne Angabe unter der Adresse, die zuletzt antwortete (mit zweiter Adresse, `ServerAddresses.start`). */
    private fun makeClient(a: StoredAccount, baseUrl: String = startUrl(a)) = makeClient(baseUrl, a.token, a.userId, a.deviceId, origin = a.url)

    private fun startUrl(a: StoredAccount) = ServerAddresses.start(a.url, a.alternateUrl, lastAddress(lastAddressKey(a.id)))

    /**
     * Geraetekennung fuer eine neue Anmeldung: die der gemerkten Profile an derselben Adresse, dann am selben Server (nicht anderswo benutzt), sonst eine
     * neue. Mit ihr meldet Jellyfin die vorige Sitzung desselben Benutzers selbst ab.
     */
    private fun deviceIdForLogin(server: JellyfinClient.Companion.ProbedServer): String {
        val (there, elsewhere) = accounts.accounts.value.accounts.partition { answersAt(it, server.url) || ServerAddresses.sameId(it.serverId, server.id) }
        return there.sortedByDescending { answersAt(it, server.url) }.map { it.deviceId }.firstOrNull { id -> elsewhere.none { it.deviceId == id } }
            ?: AccountStore.newDeviceId()
    }

    /** Ist das eine der Adressen dieses Profils (auch seine zweite)? */
    private fun answersAt(a: StoredAccount, url: String) = ServerAddresses.belongs(url, a.url, a.alternateUrl)

    /** Die Adresse, mit der die Anmeldung dieses Profils vorbelegt ist: die, ueber die es zuletzt verbunden war. */
    fun signInAddress(a: StoredAccount): String = startUrl(a)

    private suspend fun restore() {
        var file = accounts.load()
        // Erster Start nach der Abloesung der Capacitor-App (K19): ihre Profile und Einstellungen uebernehmen, einmal
        if (file.accounts.isEmpty()) file = importLegacy() ?: file
        // Erster Start einer Version mit Neuerungen (einmal je Geraet, das Merkmal haelt die Ablage der Mitteilungen): die schon gespeicherten Profile
        // kommen von einer aelteren Version und bekommen sie; jedes spaeter angemeldete ist neu und bekommt keine (Apple AppNewsStore.prepare)
        notifications.prepareNews(file.accounts.map { it.id })
        myRequests.load() // vor der Verbindung: mit ihr beginnt die Startseite
        val active = file.accounts.firstOrNull { it.id == file.activeId }
        if (active != null) {
            _client.value = makeClient(active)
            _phase.value = Phase.SIGNED_IN
            _client.value?.let { c -> viewModelScope.launch { c.postCapabilities() } }
            checkAddress(announce = true)
        } else {
            _phase.value = Phase.SIGNED_OUT
        }
        // Fehlt einem Profil die Kennung seines Servers (aus der Capacitor-App), erkennt die App es unter einer neuen Adresse nicht: still nachtragen, jedes
        // mit seiner eigenen Anmeldung (das aktive: `rememberServer`)
        viewModelScope.launch {
            for (a in file.accounts) if (a.serverId == null && a.id != active?.id) {
                reach(a, startUrl(a))?.takeUnless { it.expired }?.serverId?.let { accounts.setServerId(a.id, it) }
            }
        }
    }

    /**
     * Uebernimmt Profile, Seerr-Sitzungen und Einstellungen der Capacitor-App, die diese App als Update ersetzt hat (`LegacyImport`). Scheitert das
     * Speichern, bleibt die alte Datei liegen und der naechste Start versucht es noch einmal.
     */
    private suspend fun importLegacy(): dev.jellycloud.player.core.AccountsFile? {
        val source = legacySource(getApplication()) ?: return null
        val text = withContext(Dispatchers.IO) { source.read() } ?: return null
        val result = dev.jellycloud.player.core.LegacyImport.parse(text) ?: return null
        return try {
            settings.update(result.prefs)
            result.accounts.forEach { accounts.add(it) }
            result.activeId?.let { accounts.activate(it) }
            withContext(Dispatchers.IO) { source.done() }
            accounts.accounts.value
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Ein Schritt der Anmeldung; scheitert er, steht der Grund als Meldung da. `busy`: solange sind die Knoepfe gesperrt. */
    private suspend fun perform(busy: Boolean = true, work: suspend () -> Unit) {
        if (busy) _isBusy.value = true
        _error.value = null
        _loginProblem.value = null
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            _error.value = e.message
        } catch (e: Exception) {
            _error.value = e.message ?: UNKNOWN_ERROR
        } finally {
            if (busy) _isBusy.value = false
        }
    }

    /** Beginnt eine Anmeldung; eine noch laufende endet vorher ganz (sonst gaebe ihr Ende die Knoepfe frei, waehrend die neue laeuft). */
    private fun signIn(work: suspend () -> Unit) {
        val before = signInJob
        signInJob = viewModelScope.launch {
            before?.cancelAndJoin()
            work()
        }
    }

    /** Bricht eine laufende Anmeldung ab (Zurueck, Seite verlassen, anderes Profil). */
    fun cancelSignIn() {
        signInJob?.cancel()
        _quickConnectCode.value = null
    }

    /**
     * Woran die letzte Anmeldung scheiterte, fuer die Markierung der Felder (Apple `AppModel.serverRejected`, Build 103.1) und den Weg weiter: an der
     * Pruefung der Adresse, an Name und Passwort oder daran, dass alle Plaetze belegt sind. Erkannt am Ergebnis, nicht am Wortlaut der Meldung (der folgt
     * der Sprache).
     */
    enum class LoginProblem { SERVER, CREDENTIALS, PROFILE_LIMIT }
    private val _loginProblem = MutableStateFlow<LoginProblem?>(null)
    val loginProblem: StateFlow<LoginProblem?> = _loginProblem.asStateFlow()

    /** Sucht den Jellyfin-Server unter einer Eingabe; jeder Versuch steht mit Grund im Verbindungsprotokoll (Apple 115.9). */
    private suspend fun probe(input: String) = JellyfinClient.probe(input, log = connectionLog::note)

    /** Prueft die Adresse einer Anmeldung; scheitert sie, liegt es an der Adresse. */
    private suspend fun probeForLogin(server: String): JellyfinClient.Companion.ProbedServer = try {
        probe(server)
    } catch (e: JellyfinError) {
        _loginProblem.value = LoginProblem.SERVER
        throw e
    }

    fun login(server: String, username: String, password: String) {
        if (_isBusy.value) return
        lastServer = server.trim()
        signIn {
            perform {
                val probed = probeForLogin(server)
                val device = deviceIdForLogin(probed)
                val auth = try {
                    makeClient(probed.url, deviceId = device).authenticateByName(username.trim(), password)
                } catch (e: JellyfinError) {
                    if (!e.isUnauthorized) throw e
                    _loginProblem.value = LoginProblem.CREDENTIALS
                    throw JellyfinError(WRONG_CREDENTIALS, 401)
                }
                adopt(probed, auth, device)
            }
        }
    }

    fun startQuickConnect(server: String) {
        lastServer = server.trim()
        signIn {
            var confirmed: (suspend () -> Unit)? = null
            perform {
                val probed = probeForLogin(server)
                val c = makeClient(probed.url, deviceId = deviceIdForLogin(probed))
                if (!c.quickConnectEnabled()) throw JellyfinError(QUICK_CONNECT_OFF)
                val state = c.quickConnectInitiate()
                _quickConnectCode.value = state.code
                confirmed = { waitForQuickConnect(c, probed, state.secret) }
            }
            confirmed?.let { perform(busy = false, it) }
        }
    }

    /** Wartet, bis ein anderes Geraet den Code bestaetigt hat, und meldet dann an. Fehlt unterwegs die Verbindung, fragt der naechste Durchgang wieder. */
    private suspend fun waitForQuickConnect(c: JellyfinClient, probed: JellyfinClient.Companion.ProbedServer, secret: String) {
        val deadline = System.currentTimeMillis() + 5 * 60_000
        try {
            while (System.currentTimeMillis() < deadline) {
                delay(POLL_MS)
                val auth = try {
                    if (c.quickConnectCheck(secret).authenticated == true) c.authenticateWithQuickConnect(secret) else null
                } catch (e: JellyfinError) {
                    if (e.status == 404) throw JellyfinError(QUICK_CONNECT_EXPIRED, 404)
                    if (!ConnectionTrouble.isConnectionError(e)) throw e
                    null
                }
                if (auth != null) return adopt(probed, auth, c.deviceId)
            }
            throw JellyfinError(QUICK_CONNECT_EXPIRED)
        } finally {
            _quickConnectCode.value = null
        }
    }

    /** Uebernimmt eine gelungene Anmeldung. Ab hier bricht nichts mehr ab: halb gespeichert waere das Profil erst nach dem naechsten Start da. */
    private suspend fun adopt(probed: JellyfinClient.Companion.ProbedServer, auth: AuthResult, deviceId: String) = withContext(NonCancellable) {
        val saved = accounts.accounts.value.accounts
        // Dasselbe Konto am selben Server ist dasselbe Profil, kein weiteres, gleich unter welcher Adresse (wie Windows). Hatte es diese noch nicht, wird sie
        // seine zweite; an der ersten haengt seine Kennung
        val known = ServerAddresses.profile(saved, probed.url, probed.id, auth.user.id, preferred = expiredAccount?.id)
        val added = known != null && !answersAt(known, probed.url)
        val account = StoredAccount(known?.url ?: probed.url, probed.name, known?.userId ?: auth.user.id, auth.user.name.orEmpty(), auth.accessToken,
            deviceId = deviceId, serverId = probed.id, alternateUrl = probed.url.takeIf { added })
        if (saved.none { it.id == account.id } && saved.size >= AccountStore.MAX_PROFILES) {
            // Ein neu aufgesetzter Server kennt dasselbe Konto unter einer anderen Kennung: es tritt an die Stelle des Profils, dessen Sitzung dort eben
            // ablief. Sonst weicht erst eines, das man selbst waehlt (`makeRoom`)
            val old = expiredAccount?.takeIf { answersAt(it, probed.url) }
            if (old == null) {
                _loginProblem.value = LoginProblem.PROFILE_LIMIT
                _error.value = PROFILE_LIMIT
                // Das eben ausgestellte Token wieder abmelden: sonst bliebe am Server eine verwaiste Geraetesitzung
                val orphan = makeClient(probed.url, auth.accessToken, auth.user.id, deviceId)
                viewModelScope.launch { orphan.logout() }
                return@withContext
            }
            forgetBelongings(old)
            accounts.replace(old.id, account)
        } else accounts.add(account)
        // Eben unter dieser Adresse angemeldet: damit beginnt es (auch wenn das Profil eine zweite hat)
        val c = makeClient(account, probed.url)
        rememberAddress(lastAddressKey(account.id), probed.url)
        expiredAccount = null
        keptPassword = ""
        _client.value = c
        _error.value = null
        _isAddingAccount.value = false
        _accountEpoch.value++
        _phase.value = Phase.SIGNED_IN
        viewModelScope.launch { c.postCapabilities() }
        // Unter einer anderen Geraetekennung meldet Jellyfin die vorige Sitzung nicht selbst ab; bei der gleichen traefe das Abmelden die neue
        known?.takeIf { it.token.isNotEmpty() && it.deviceId != deviceId }?.let { old -> viewModelScope.launch { makeClient(old, probed.url).logout() } }
        // Leitet die erste Adresse selbst zur neuen um (http auf https), tritt die an ihre Stelle, statt daneben zu stehen
        if (added) {
            addressJob?.cancel()
            addressJob = viewModelScope.launch { followRedirect(c, account.url) }
        }
    }

    fun switchAccount(target: StoredAccount) {
        // Abgemeldet geht es auch mit dem noch aktiven Profil wieder hinein: sonst taete sein Knopf auf der Anmeldeseite nichts
        if (_phase.value == Phase.SIGNED_IN && target.id == accounts.active?.id) return
        cancelSignIn()
        viewModelScope.launch {
            accounts.activate(target.id)
            val c = makeClient(accounts.active ?: target)
            expiredAccount = null
            clearError()
            _client.value = c
            _accountEpoch.value++
            _phase.value = Phase.SIGNED_IN
            checkAddress(announce = true)
            c.postCapabilities()
        }
    }

    val canAddProfile: Boolean get() = accounts.accounts.value.accounts.size < AccountStore.MAX_PROFILES

    /** Anmeldung fuer einen weiteren Server oder ein weiteres Profil, ohne das aktuelle zu verlassen; beim Limit der Hinweis. */
    fun beginAddAccount() {
        clearError() // samt der roten Felder einer frueheren Anmeldung (bis 1.2.127 blieben sie in der naechsten Maske stehen)
        if (!canAddProfile) { _profileLimitNotice.value = true; return }
        _isAddingAccount.value = true
    }

    fun cancelAddAccount() {
        cancelSignIn()
        clearError()
        _isAddingAccount.value = false
        // Lief inzwischen die Sitzung des aktiven Profils ab, steht jetzt dessen Anmeldung da
        if (_phase.value == Phase.SIGNED_OUT && expiredAccount != null) announceExpiry()
    }

    suspend fun renameAccount(target: StoredAccount, alias: String) { accounts.rename(target.id, alias) }

    /** Kennung des Servers unter der Adresse eines Profils: gemerkt, sonst jetzt gefragt (dafuer muss sie gerade antworten); null, wenn nicht. */
    private suspend fun serverIdOf(a: StoredAccount): String? =
        a.serverId ?: try { probe(a.url).id } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /**
     * Merkt die Kennung des Servers bei einem Profil ohne sie (aus der Capacitor-App uebernommen), sobald er dessen Anmeldung annimmt. `named`: wie der
     * Server sie bei der Antwort schon genannt hat. Antwortet die Adresse spaeter nicht mehr, laesst sich eine neue trotzdem pruefen.
     */
    private suspend fun rememberServer(c: JellyfinClient, named: String?) {
        val a = accounts.active?.takeIf { it.serverId == null && it.token == c.token } ?: return
        accounts.setServerId(a.id, named ?: c.getPublicInfo().id ?: return)
    }

    /**
     * Aendert die Serveradresse eines Profils (etwa von der Adresse im Heimnetz auf die im Internet). Die neue Adresse muss ein Jellyfin-Server sein,
     * der das Token des Profils annimmt; sonst bleibt alles, wie es war. Liefert das geaenderte Profil.
     */
    suspend fun changeServerAddress(target: StoredAccount, input: String): StoredAccount {
        val probed = probe(input)
        val current = accounts.find(target.id) ?: target
        // Erst die oeffentliche Kennung, dann die Anmeldung: ein anderer Server bekommt das Token nicht zu sehen (wie bei der zweiten Adresse), auch nicht,
        // wenn die des eigenen gerade nicht zu erfahren ist
        val known = serverIdOf(current) ?: throw JellyfinError(OLD_ADDRESS_DOWN)
        if (!ServerAddresses.sameId(probed.id, known)) throw JellyfinError(PROFILE_UNKNOWN)
        val me = try { makeClient(current, probed.url).getMe() } catch (e: JellyfinError) {
            if (e.isUnauthorized || e.status == 403) throw JellyfinError(PROFILE_UNKNOWN) else throw e
        }
        if (!ServerAddresses.sameId(me.id, current.userId)) throw JellyfinError(PROFILE_UNKNOWN)
        // Die zweite Adresse bleibt; ist die neue Adresse gerade sie, gibt es keine zweite mehr (wie die Apple-App)
        val alternate = current.alternateUrl?.takeUnless { ServerAddresses.same(it, probed.url) }
        val updated = current.copy(url = probed.url, serverName = probed.name, alternateUrl = alternate, serverId = probed.id)
        // Dasselbe Konto ist unter dieser Adresse schon gemerkt: zwei Profile legt die App nicht stillschweigend zusammen (wie Windows)
        if (updated.id != current.id && accounts.accounts.value.accounts.any { it.id == updated.id }) throw JellyfinError(PROFILE_EXISTS)
        moveAccount(current, updated)
        rememberAddress(lastAddressKey(updated.id), updated.url)
        // Dasselbe Konto auf demselben Server: die offenen Seiten bleiben stehen, auch der Editor, der gerade speichert, und laden unter der neuen Adresse
        if (accounts.active?.id == updated.id) {
            val c = makeClient(updated)
            _client.value = c
            viewModelScope.launch { c.postCapabilities() }
        }
        return updated
    }

    /**
     * Dasselbe Profil unter einer neuen ersten Adresse, also mit neuer Kennung: was unter der alten gemerkt ist, zieht mit (wie die Apple-App). Reihen und
     * Filter stehen schon unter der neuen, bevor sie gilt: sonst zeigte die Startseite dazwischen die Vorgabe.
     */
    private suspend fun moveAccount(from: StoredAccount, to: StoredAccount) {
        if (from.id == to.id) return accounts.move(from.id, to)
        notifications.move(from.id, to.id)
        myRequests.move(from.id, to.id)
        for (key in listOf(::lastAddressKey, ::lastSeerrAddressKey)) {
            rememberAddress(key(to.id), lastAddress(key(from.id)))
            rememberAddress(key(from.id), null)
        }
        val prefs = settings.current()
        val rows = prefs.homeRowsByProfile[from.id]
        val filters = prefs.libraryFiltersByProfile[from.id]
        if (rows != null || filters != null) settings.update { p ->
            p.copy(homeRowsByProfile = rows?.let { p.homeRowsByProfile + (to.id to it) } ?: p.homeRowsByProfile,
                libraryFiltersByProfile = filters?.let { p.libraryFiltersByProfile + (to.id to it) } ?: p.libraryFiltersByProfile)
        }
        accounts.move(from.id, to)
        if (rows != null || filters != null) settings.update { p ->
            p.copy(homeRowsByProfile = p.homeRowsByProfile - from.id, libraryFiltersByProfile = p.libraryFiltersByProfile - from.id)
        }
    }

    // Zweite Adresse (`ServerAddresses`, Apple-App Build 113)

    /**
     * Setzt, aendert oder entfernt (leere Eingabe) die zweite Adresse eines Profils. Gesetzt wird sie nur, wenn dort derselbe Server antwortet (seine
     * Kennung) und das Profil angemeldet ist; dafuer muss sie jetzt erreichbar sein. Das Token geht erst nach dem Vergleich der Kennung an die neue
     * Adresse. Benutzt die App gerade die entfernte zweite Adresse, geht sie zurueck an die des Profils.
     */
    suspend fun setAlternateAddress(target: StoredAccount, input: String): StoredAccount {
        val current = accounts.find(target.id) ?: return target
        val text = input.trim()
        if (text.isEmpty()) {
            accounts.setAlternate(current.id, null, null)
            rememberAddress(lastAddressKey(current.id), null)
            val c = _client.value
            if (accounts.active?.id == current.id && c != null && !ServerAddresses.same(c.baseUrl, current.url)) {
                val back = makeClient(current, current.url)
                _client.value = back
                viewModelScope.launch { back.postCapabilities() }
            }
        } else {
            val probed = probe(text)
            if (ServerAddresses.same(probed.url, current.url)) throw JellyfinError(SAME_ADDRESS)
            val known = serverIdOf(current) ?: throw JellyfinError(PRIMARY_DOWN)
            if (!ServerAddresses.sameId(probed.id, known)) throw JellyfinError(ALTERNATE_OTHER_SERVER)
            val me = try { makeClient(current, probed.url).getMe() } catch (e: JellyfinError) {
                if (e.isUnauthorized || e.status == 403) throw JellyfinError(PROFILE_UNKNOWN) else throw e
            }
            if (!ServerAddresses.sameId(me.id, current.userId)) throw JellyfinError(PROFILE_UNKNOWN)
            accounts.setAlternate(current.id, probed.url, probed.id)
        }
        return accounts.find(current.id) ?: current
    }

    private var addressJob: Job? = null

    /**
     * Hinweis "Verbunden über <Adresse> (intern|extern)" fuer das aktive Profil (Apple 115.9), bereitgestellt nach der Pruefung von Start und
     * Profilwechsel und bei jedem eigenen Wechsel der Adresse. Die Kapsel ueber der Reiterleiste (`BottomCapsules`) zeigt ihn, sobald nichts
     * Vorrang hat, oder laesst ihn fallen; in beiden Faellen nimmt sie ihn (`takeAddressNotice`).
     */
    data class AddressNotice(val id: Long, val profile: String, val kind: ServerAddresses.Kind, val address: String)
    private val _addressNotice = MutableStateFlow<AddressNotice?>(null)
    val addressNotice: StateFlow<AddressNotice?> = _addressNotice.asStateFlow()
    private var noticeSeq = 0L
    /** Die Pruefung von Start oder Profilwechsel laeuft noch und nennt danach die Adresse (Apple `addressNoticeDue`). */
    private val _addressNoticeDue = MutableStateFlow(false)
    val addressNoticeDue: StateFlow<Boolean> = _addressNoticeDue.asStateFlow()
    /** Der Fernseher hat keine Kapsel ueber einer Reiterleiste: dort gibt es den Hinweis nicht (wie Apple TV). */
    private val television = dev.jellycloud.player.design.isTelevision(application)

    /** Stellt den Hinweis fuer die Adresse bereit, ueber die die App gerade verbunden ist; nur fuer Profile mit zweiter Adresse. */
    private fun announceAddress() {
        _addressNoticeDue.value = false
        if (television) return
        val a = accounts.active ?: return
        val used = _client.value?.baseUrl ?: return
        val n = ServerAddresses.notice(used, a.url, a.alternateUrl) ?: return
        _addressNotice.value = AddressNotice(++noticeSeq, a.id, n.kind, n.address)
    }

    /** Die Kapsel hat den Hinweis gezeigt oder fallen lassen: er ist verbraucht (ein neuerer bleibt). */
    fun takeAddressNotice(id: Long) {
        if (_addressNotice.value?.id == id) _addressNotice.value = null
    }

    /**
     * Antwortet der Server unter der benutzten Adresse (`ask`)? Leitet sie um, tritt die neue an ihre Stelle (`followRedirect`). Mit zweiter Adresse gilt sonst
     * die andere; laeuft die Verbindung ueber die zweite, geht sie still zurueck zur ersten, sobald die wieder antwortet. Anlaesse: Start, Profilwechsel,
     * Rueckkehr in die App, Wechsel des Netzes, Ende der Wiedergabe, "Erneut versuchen", eine Anfrage, die den Server nicht erreichte (`troubled`), und bei einem
     * Ausfall der Takt (`init`). `announce` (Start, Profilwechsel): danach nennt der Hinweis die Adresse; eine Pruefung, die noch fuer das vorige Profil laeuft,
     * zaehlt dann nicht mehr (bis 1.2.61 blieb das neue Profil dann ungeprueft).
     */
    fun checkAddress(announce: Boolean = false) {
        // Start oder Profilwechsel: ein noch nicht gezeigter Hinweis spricht vom vorigen Stand und geht (Apple: addressNotice wird nil)
        if (announce) {
            _addressNotice.value = null
            addressJob?.cancel()
            _addressNoticeDue.value = _phase.value == Phase.SIGNED_IN && accounts.active?.alternateUrl != null
        }
        if (_phase.value != Phase.SIGNED_IN || !announce && addressJob?.isActive == true) return
        addressJob = viewModelScope.launch { checkAddressNow(announce) }
    }

    /**
     * "Erneut versuchen" einer Seite: `load` laedt sie und nennt, woran es scheiterte, sonst null. Antwortete der Server zuletzt nicht, zuerst nachsehen: ist er
     * wieder da, auch unter der anderen Adresse, laden alle Seiten von selbst, und diese nicht noch einmal. null auch, wenn erst die Pruefung, die der neue
     * Fehler ausloeste (`troubled`), sie zum Laden brachte: der alte Grund gilt dann nicht mehr.
     */
    suspend fun retry(load: suspend () -> String?): String? {
        val epoch = _accountEpoch.value
        val before = _refresh.value
        if (standing(_client.value)?.failure != null) {
            checkAddress()
            // War auch Seerr fort, daneben nach ihm: seine Seiten laedt erst dessen Rueckkehr, nicht die von Jellyfin
            if (seerr.connection.value.isOut) seerr.recheck()
            addressJob?.join()
            if (_accountEpoch.value != epoch || _refresh.value != before) return null
        }
        val failure = load() ?: return null
        val loaded = _refresh.value
        addressJob?.join()
        return failure.takeIf { _accountEpoch.value == epoch && _refresh.value == loaded }
    }

    /** Eine Pruefung wie `checkAddress`; wahr, wenn die Verbindung danach ueber eine andere Adresse laeuft. */
    internal suspend fun checkAddressNow(announce: Boolean = false): Boolean = verify(announce).switched

    /** Ergebnis einer Pruefung. `failure`: warum der Server die Anmeldung unter der geprueften Adresse nicht bestaetigte; null, wenn er sie annahm. */
    private class AddressCheck(val switched: Boolean, val failure: JellyfinError? = null)

    /** `late`: die Antwort der ersten Adresse, nachdem sie als stumm galt (`cameLate`). Neu gefragt, bliebe ein dauernd langsamer Server fuer immer stumm. */
    private suspend fun verify(announce: Boolean, late: Reached? = null): AddressCheck {
        var connected = false
        var switched = false
        try {
            val c = _client.value ?: return AddressCheck(false)
            // Laeuft die Verbindung laengst ueber die zweite Adresse, bleibt deren Stand; es geht nur um den Weg zurueck
            val failure = if (late != null && !ServerAddresses.same(late.url, c.baseUrl)) standing(c)?.failure else try {
                answered(c, late?.me ?: ask(c), late != null)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: JellyfinError) {
                if (e.isRedirect && followRedirect(c)) {
                    switched = true
                    return AddressCheck(true, e)
                }
                if (e.isUnauthorized) {
                    expire(c)
                    return AddressCheck(false, e)
                }
                if (!ConnectionTrouble.isConnectionError(e)) { // jeder andere Fehler ist eine Antwort und haengt nicht an der Adresse
                    answered(c, null)
                    return AddressCheck(false, e)
                }
                e
            } catch (e: Exception) {
                return AddressCheck(false, JellyfinError(e.message.orEmpty(), cause = e))
            }
            switched = adoptReachableAddress(c, failure != null, late)
            if (failure != null && _client.value === c) {
                val before = standing(c)
                val foreign = before?.foreign == true || failure.isRedirect ||
                    failure.code == JellyfinError.Code.NOT_JELLYFIN || failure.code == JellyfinError.Code.OTHER_SERVER
                _standing.value = Standing(c, before?.me, failure, foreign)
            }
            connected = failure == null && _client.value === c
            return AddressCheck(switched, failure)
        } finally {
            checked.value++
            // Start oder Profilwechsel: die Adresse nennen, wenn die Verbindung steht (einen Wechsel hat adoptReachableAddress schon genannt); ohne
            // Verbindung entfaellt der Hinweis. Abgebrochen (ein neues Profil): nichts, dessen Pruefung laeuft schon
            if (announce && currentCoroutineContext().isActive) {
                if (connected && !switched) announceAddress() else _addressNoticeDue.value = false
            }
        }
    }

    /**
     * Der Server antwortet unter der Adresse von `c`; `me`: der Benutzer, wenn er ihn nannte; `late`: erst nach der Frist. War er fort oder scheiterte etwas, weil
     * er nicht antwortete, laden die offenen Seiten einmal still nach (`FailedLoads.take`). Sie bleiben dabei stehen: es ist dieselbe Verbindung.
     */
    private fun answered(c: JellyfinClient, me: UserDto?, late: Boolean = false) {
        if (_client.value !== c) return
        val before = standing(c)
        _standing.value = Standing(c, me ?: before?.me)
        if (me != null) viewModelScope.launch { try { rememberServer(c, me.serverId) } catch (_: IOException) { } }
        if (c.failedLoads.take(wasOut = before?.failure != null, late)) reloadSoon()
    }

    /**
     * Der Benutzer, den der Server unter der Adresse von `c` zu ihrer Anmeldung nennt; alles in einer Frist (`LateAnswer`). Antwortete dort zuletzt ein anderer,
     * geht zuerst nur die Frage nach der Kennung hinaus: sonst bekaeme er das Token im Takt zu sehen. Ebenso, wenn jemand die Anmeldung ablehnt: vom eigenen
     * Server heisst das abgelaufen. Ein anderer (dieselbe interne Adresse im fremden WLAN) oder gar kein Jellyfin (ein Zugang davor) sagt nichts ueber die
     * Anmeldung: sie bleibt, und die Seiten nennen den Grund. Bis 1.2.128 stand man abgemeldet da.
     */
    private suspend fun ask(c: JellyfinClient): UserDto {
        val a = accounts.active
        val late = a?.takeIf { ServerAddresses.same(it.url, c.baseUrl) }?.let {
            { me: UserDto, again: Boolean -> cameLate(it, Reached(c.baseUrl, me.serverId, me), again) }
        }
        return question.ask(a?.id.orEmpty(), late) {
            if (standing(c)?.foreign == true) requireServer(c, a?.serverId)
            try { c.checking.getMe() } catch (e: JellyfinError) {
                if (e.isUnauthorized) requireServer(c, a?.serverId)
                throw e
            }
        } ?: throw JellyfinError("/Users/Me: keine Antwort in ${ServerAddresses.CHECK_MS} ms", code = JellyfinError.Code.TIMEOUT)
    }

    /** Antwortet unter der Adresse von `c` der Server mit der Kennung `own` (null: nicht bekannt)? Ohne Token gefragt; wenn nicht, der Fehler, der es sagt. */
    private suspend fun requireServer(c: JellyfinClient, own: String?) {
        val there = try { c.withSession(null, null).checking.getPublicInfo().id } catch (e: JellyfinError) {
            if (ConnectionTrouble.isConnectionError(e)) throw e
            null
        }
        if (there == null) throw JellyfinError("Unter der Adresse antwortet kein Jellyfin-Server", code = JellyfinError.Code.NOT_JELLYFIN)
        if (own != null && !ServerAddresses.sameId(there, own)) {
            throw JellyfinError("Unter der Adresse antwortet ein anderer Jellyfin-Server", code = JellyfinError.Code.OTHER_SERVER)
        }
    }

    /**
     * Die erste Adresse des Profils `a` antwortet, nachdem sie als stumm galt: noch eine Pruefung mit dieser Antwort, nach der laufenden. Inzwischen abgemeldet,
     * neu angemeldet, ein anderes Profil oder eine andere erste Adresse: die Antwort gilt nicht mehr. Kam schon die vorige zu spaet (`again`), bleibt es bei der
     * zweiten, wenn die antwortet, bis die erste es wieder in der Frist tut: sonst ginge es mit jedem Anlass hin und her, und jedes Mal waeren alle Seiten fort.
     */
    private fun cameLate(a: StoredAccount, late: Reached, again: Boolean) {
        if (late.expired) return
        viewModelScope.launch {
            while (addressJob?.isActive == true) addressJob?.join()
            val c = _client.value ?: return@launch
            if (again && !ServerAddresses.same(late.url, c.baseUrl) && standing(c)?.failure == null) return@launch
            val now = accounts.active
            if (_phase.value == Phase.SIGNED_IN && now?.id == a.id && now.token == a.token) addressJob = viewModelScope.launch { verify(announce = false, late) }
        }
    }

    /**
     * Nach einer Pruefung der Verbindung `c`: antwortete sie nicht (`failed`), die andere Adresse versuchen; antwortete sie und ist die zweite, still nachsehen,
     * ob die Adresse des Profils wieder geht (sie hat Vorrang; `late`: sie hat schon geantwortet). Erst die oeffentliche Kennung des Servers, dann die Anmeldung:
     * eine fremde Adresse im selben Netz bekommt das Token nicht zu sehen. Waehrend einer Wiedergabe wechselt nichts (ihr Strom haengt an seiner Adresse). Nach
     * einem Ausfall bauen die Seiten neu auf wie nach einem Profilwechsel; der Weg zurueck laesst sie stehen.
     */
    private suspend fun adoptReachableAddress(c: JellyfinClient, failed: Boolean, late: Reached?): Boolean {
        val current = accounts.active ?: return false
        if (PlaybackHost.isActive) return false
        val other = ServerAddresses.other(c.baseUrl, current.url, current.alternateUrl) ?: return false
        // Zurueck geht es nur von der zweiten; gehoert die benutzte keinem der beiden, leitet die erste zu ihr um (`replaceAddress`, doppelt gemerkt)
        if (!failed && !ServerAddresses.same(c.baseUrl, current.alternateUrl.orEmpty())) {
            rememberAddress(lastAddressKey(current.id), current.url)
            return false
        }
        if (current.serverId == null) return false
        val found = late ?: reach(current, other,
            { r: Reached, again: Boolean -> cameLate(current, r, again) }.takeIf { ServerAddresses.same(other, current.url) }) ?: return false
        // Nimmt der Server nur die Anmeldung nicht mehr an, gilt die Adresse nach einem Ausfall trotzdem: unter ihr meldet man sich wieder an
        if (found.expired && !failed) return false
        val next = connectVia(c, current, other, found, found.url) ?: return false
        connectionLog.note("Jellyfin: Adresse gewechselt auf ${JellyfinClient.traced(found.url)} (${if (failed) "die bisherige antwortet nicht" else "Adresse des Profils wieder erreichbar"})")
        if (found.expired) { expire(next); return true }
        // Jeder eigene Wechsel nennt die Adresse (Apple 115.9), auch der stille Weg zurueck
        announceAddress()
        if (failed) _accountEpoch.value++
        viewModelScope.launch { next.postCapabilities() }
        return true
    }

    /** Unter welcher Adresse der Server eines Profils geantwortet hat, und der Benutzer; null (`expired`): er nimmt nur dessen Anmeldung nicht mehr an. */
    private class Reached(val url: String, val serverId: String?, val me: UserDto?) {
        val expired get() = me == null
    }

    /**
     * Antwortet unter `address` der Server dieses Profils und nimmt er dessen Anmeldung? Leitet sie um, gilt die, zu der sie fuehrt. Erst die oeffentliche
     * Kennung, dann die Anmeldung: eine fremde Adresse und die Anmeldeseite eines WLANs bekommen das Token nicht zu sehen. Kennt das Profil die Kennung
     * nicht, muss es derselbe Rechner sein. `late` wie bei `LateAnswer.ask`.
     */
    private suspend fun reach(a: StoredAccount, address: String, late: ((Reached, Boolean) -> Unit)? = null): Reached? = try {
        question.ask(a.id, late) {
            val (url, id) = try {
                address to makeClient(address, deviceId = a.deviceId).checking.getPublicInfo().id
            } catch (e: JellyfinError) {
                if (!e.isRedirect) throw e
                JellyfinClient.probe(address).let { it.url to it.id }
            }
            if (id == null || !(if (a.serverId != null) ServerAddresses.sameId(id, a.serverId) else ServerAddresses.sameHost(url, address))) return@ask null
            val me = try { makeClient(a, url).checking.getMe() } catch (e: JellyfinError) { if (e.isUnauthorized) null else throw e }
            if (me == null || ServerAddresses.sameId(me.id, a.userId)) Reached(url, id, me) else null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Leitet `asked` um (der Server spricht nur noch https oder ist umgezogen), tritt die neue Adresse im Profil an ihre Stelle, und die Verbindung geht
     * dorthin: angemeldete Anfragen folgen keiner Umleitung, alle Seiten blieben sonst leer. `asked` ist die benutzte Adresse oder, gleich nach der
     * Anmeldung unter einer neuen, die erste des Profils. Wahr, wenn sie ersetzt ist.
     */
    private suspend fun followRedirect(c: JellyfinClient, asked: String = c.baseUrl): Boolean {
        val current = accounts.active ?: return false
        if (PlaybackHost.isActive) return false
        val found = reach(current, asked)?.takeUnless { ServerAddresses.same(it.url, asked) } ?: return false
        val used = ServerAddresses.same(asked, c.baseUrl)
        if (found.expired && !used) return false
        val next = connectVia(c, current, asked, found, if (used) found.url else c.baseUrl) ?: return false
        connectionLog.note("Jellyfin: ${JellyfinClient.traced(asked)} leitet um auf ${JellyfinClient.traced(found.url)}")
        if (found.expired) { expire(next); return true }
        announceAddress()
        // Die Seiten bleiben stehen und laden unter der neuen Adresse nach
        if (used) refreshAll()
        viewModelScope.launch { next.postCapabilities() }
        return true
    }

    /**
     * Fuehrt die Verbindung `c` unter `url` weiter; leitete `asked` dabei um, steht `found` an ihrer Stelle im Profil. Einmal begonnen, ganz. null, wenn sich
     * inzwischen etwas geaendert hat: anderes Profil, andere Verbindung, oder eine Wiedergabe hat begonnen (ihr Strom haengt an seiner Adresse).
     */
    private suspend fun connectVia(c: JellyfinClient, current: StoredAccount, asked: String, found: Reached, url: String): JellyfinClient? = withContext(NonCancellable) {
        fun still(a: StoredAccount) = accounts.active?.id == a.id && _client.value === c && !PlaybackHost.isActive
        if (!still(current)) return@withContext null
        val account = if (ServerAddresses.same(asked, found.url)) current else replaceAddress(current, asked, found)
        if (!still(account)) return@withContext null
        rememberAddress(lastAddressKey(account.id), url)
        makeClient(account, url).also { next ->
            if (found.me != null) _standing.value = Standing(next, found.me)
            _client.value = next
        }
    }

    /**
     * Ersetzt eine Adresse des Profils durch die, zu der sie umleitet. Ist dasselbe Konto dort schon als eigenes Profil gemerkt, bleiben beide, bis man eines
     * entfernt; dann geht nur die Verbindung dorthin, ebenso, wenn sich das Profil nicht speichern laesst.
     */
    private suspend fun replaceAddress(profile: StoredAccount, asked: String, found: Reached): StoredAccount {
        val a = accounts.find(profile.id) ?: return profile
        val (url, alternate) = ServerAddresses.replaced(a.url, a.alternateUrl, asked, found.url)
        val updated = a.copy(url = url, alternateUrl = alternate, serverId = found.serverId ?: a.serverId)
        if (updated.id != a.id && accounts.accounts.value.accounts.any { it.id == updated.id }) return a
        try { moveAccount(a, updated) } catch (_: IOException) { }
        return accounts.find(a.id) ?: a
    }

    /** Entfernt ein Profil, das aktive mit seiner Abmeldung (`signOut`). `gone`: ein anderes ist fort, die Liste der Profile nennt es nicht mehr. */
    fun removeAccount(target: StoredAccount, gone: () -> Unit) {
        if (accounts.active?.id == target.id) { signOut(); gone() } else viewModelScope.launch { discard(target); gone() }
    }

    /** Anmeldeseite, alle Plaetze belegt: das gewaehlte Profil weicht, danach laeuft dieselbe Anmeldung (`again`) noch einmal (wie Windows, login.js). */
    fun makeRoom(target: StoredAccount, again: () -> Unit) = signIn {
        perform { discard(target) }
        // Das Entfernen laeuft zu Ende, auch wenn die Seite inzwischen verlassen ist (`cancelSignIn`); die Anmeldung faengt dann nicht wieder an
        currentCoroutineContext().ensureActive()
        if (_error.value == null) again()
    }

    /** Ein Profil, das gerade nicht angemeldet ist, mit allem, was ihm gehoert; am Server meldet es sich nebenher ab. Einmal begonnen, bricht nichts ab. */
    private suspend fun discard(target: StoredAccount) = withContext(NonCancellable) {
        leaveSeerr(target)
        cast.forget(target.userId)
        keepOwnRankings()
        accounts.remove(target.id)
        if (expiredAccount?.id == target.id) expiredAccount = null
        viewModelScope.launch { endSession(makeClient(target), target) }
    }

    /**
     * Meldet die Verbindung `c` des Profils `a` am Server ab. Leitet dessen Adresse inzwischen um, kommt die Abmeldung dort nicht an: antwortet am Ziel derselbe
     * Server, noch einmal dort; sonst gaelte das Token weiter, und niemand kennte es mehr.
     */
    private suspend fun endSession(c: JellyfinClient, a: StoredAccount?) {
        if (c.logout()?.isRedirect != true) return
        val there = try { JellyfinClient.probe(c.baseUrl) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        if (a != null && ServerAddresses.sameId(there.id, a.serverId)) makeClient(a, there.url).logout()
    }

    fun signOut() {
        val old = _client.value
        val account = accounts.active
        cancelSignIn()
        // Der Fernseher spielt mit dieser Anmeldung: erst wenn er dem Server die Stelle gemeldet hat, wird sie ungueltig. Hier ist sie sofort weg
        val leaving = old?.let(cast::accountLeaving)
        viewModelScope.launch {
            dropCurrentAccount()
            withContext(NonCancellable) {
                leaving?.join()
                old?.let { endSession(it, account) }
            }
        }
    }

    /** Die laufende Nachfrage zu einem 401: mehrere Ablehnungen zugleich (jede Reihe der Startseite) teilen sie sich. */
    private var rejection: Deferred<AddressCheck>? = null

    private fun confirmRejection(): Deferred<AddressCheck> = rejection?.takeIf { it.isActive } ?: run {
        val before = addressJob
        viewModelScope.async { before?.join(); verify(announce = false) }.also { rejection = it; addressJob = it }
    }

    /** Die Ablehnung einer Anfrage, die noch mit dem Token eines vorigen Profils lief, betrifft das aktuelle nicht. */
    private fun isCurrent(c: JellyfinClient) = _phase.value == Phase.SIGNED_IN && c.token != null && c.token == _client.value?.token

    /**
     * Eine Anfrage wurde mit 401 abgelehnt. Abgelaufen ist die Sitzung erst, wenn `/Users/Me` es bestaetigt (`verify`); dann steht gleich die Anmeldung da.
     * Wer dem Nutzer etwas zu sagen hat, wenn sie noch gilt, fragt `refused`.
     */
    fun sessionExpired(rejected: JellyfinClient) { if (isCurrent(rejected)) confirmRejection() }

    /**
     * Wie `sessionExpired`, und wartet das Ergebnis ab: der Grund, den die Seite oder Aktion nennt; null, wenn es nichts mehr zu sagen gibt (abgelaufen, die
     * Anmeldung steht da, oder ein anderes Profil). Jeder andere Fehler ist sein eigener Grund.
     */
    suspend fun refused(rejected: JellyfinClient, e: JellyfinError): JellyfinError? {
        if (!e.isUnauthorized) return e
        if (!isCurrent(rejected)) return null
        val check = try {
            confirmRejection().await()
        } catch (_: CancellationException) {
            // Abgebrochen ist die Nachfrage (Profilwechsel) oder der, der fragt
            currentCoroutineContext().ensureActive()
            null
        }
        return if (isCurrent(rejected)) check?.failure ?: e else null
    }

    /**
     * Der Server des Profils nimmt die Anmeldung der Verbindung `c` nicht mehr an: die Anmeldung steht da, mit Adresse, Namen und Grund. Das Profil bleibt
     * gemerkt (eigener Name, zweite Adresse, Seerr, Mitteilungen) und gilt nach der Anmeldung weiter; bis 1.2.127 wurde es verworfen, und die App sprang
     * ohne ein Wort in das naechste.
     */
    private fun expire(c: JellyfinClient) {
        if (_phase.value != Phase.SIGNED_IN || _client.value !== c) return
        val account = accounts.active?.takeIf { it.token == c.token } ?: return
        connectionLog.note("Jellyfin: der Server nimmt die Anmeldung dieses Profils nicht mehr an")
        expiredAccount = account
        // Nicht waehrend "Profil hinzufügen": die Maske gehoert dann einem anderen Konto und behaelt, was schon eingetragen ist; wer sie schliesst,
        // erfaehrt es dort (`cancelAddAccount`)
        if (!_isAddingAccount.value) announceExpiry()
        _client.value = null
        _accountEpoch.value++
        _phase.value = Phase.SIGNED_OUT
    }

    /** Die Anmeldeseite beginnt neu: mit Adresse und Namen des Profils, dessen Sitzung ablief, und dem Grund. */
    private fun announceExpiry() {
        _expirations.value++
        clearError()
        _error.value = SESSION_EXPIRED
    }

    /**
     * Ein Profil geht, mit seiner Seerr-Sitzung, seinen Mitteilungen und seinen gemerkten Anfragen. Zuerst verliert die App sein Seerr: was die Startseite noch
     * laedt, gehoert dann niemandem mehr und wird nicht wieder gemerkt.
     */
    private fun leaveSeerr(account: StoredAccount) {
        if (seerr.profileId == account.id) seerr.activate(null)
        seerr.forget(account)
        notifications.forget(account.id)
        myRequests.forget(account.id)
    }

    /**
     * Was von Seerr gemerkt ist, auch die Top 10, gehoert zum aktiven Profil und geht mit ihm: eine Rangfolge, die noch laedt, wird danach nicht mehr gemerkt,
     * und das naechste Profil faengt mit seinem eigenen Schluessel an.
     */
    private suspend fun forgetBelongings(active: StoredAccount) {
        leaveSeerr(active)
        rankings.forget()
    }

    private suspend fun dropCurrentAccount() {
        accounts.active?.let { forgetBelongings(it); accounts.remove(it.id) }
        val next = accounts.accounts.value.accounts.firstOrNull()
        if (next != null) {
            accounts.activate(next.id)
            _client.value = makeClient(next)
            _accountEpoch.value++
            _phase.value = Phase.SIGNED_IN
            // Wie beim Wechsel des Profils: eine Pruefung, die noch fuer das abgemeldete laeuft, zaehlt nicht mehr (sonst bliebe dieses ungeprueft)
            checkAddress(announce = true)
        } else {
            _client.value = null
            _accountEpoch.value++
            _phase.value = Phase.SIGNED_OUT
        }
    }

    // ---------- Updates in der App ----------

    /** Suchen, Laden und Installieren laufen in der App, nicht in der Seite: sie zu verlassen bricht nichts ab. */
    fun checkForUpdate() { viewModelScope.launch { updater.check() } }

    fun installUpdate(release: dev.jellycloud.player.core.AppUpdate.Release) {
        viewModelScope.launch { updater.download(release)?.let { updater.install(release, it) } }
    }

    companion object {
        /** Ab so langer Abwesenheit laden die offenen Seiten bei der Rueckkehr neu (wie Windows). */
        private const val AWAY_MS = 20_000L
        /** So lange wartet ein unter dem Player faelliges Nachladen auf die Bestaetigung der Wiedergabe. */
        private const val CONFIRM_WAIT_MS = 5_000L
        // Meldungen in der Sprache der App (UiLanguage, wie die Regeln im Kern; die Oberflaeche selbst nimmt ihre Ressourcen)
        private fun t(de: String, en: String) = UiLanguage.text(de, en)
        val WRONG_CREDENTIALS get() = t("Benutzername oder Passwort stimmt nicht", "Incorrect username or password")
        val QUICK_CONNECT_EXPIRED get() = t("Der Quick-Connect-Code ist abgelaufen. Bitte noch einmal starten.", "The Quick Connect code has expired. Please start again.")
        val SAME_ADDRESS get() = t("Das ist die Adresse des Profils. Trage hier eine andere Adresse desselben Servers ein.",
            "This is the profile’s address. Enter a different address of the same server here.")
        val PRIMARY_DOWN get() = t("Die Adresse des Profils antwortet gerade nicht. Die zweite Adresse lässt sich nur eintragen, solange beide erreichbar sind.",
            "The profile’s address isn’t responding right now. The second address can only be entered while both are reachable.")
        val ALTERNATE_OTHER_SERVER get() = t("Unter dieser Adresse antwortet ein anderer Server.", "A different server responds at this address.")
        val PROFILE_UNKNOWN get() = t("Dieser Server kennt das Profil nicht (anderer Server oder Sitzung abgelaufen). Lege dafür ein neues Profil an.",
            "This server doesn’t know the profile (different server or expired session). Create a new profile for it.")
        val OLD_ADDRESS_DOWN get() = t("Die bisherige Adresse antwortet gerade nicht. Deshalb lässt sich nicht prüfen, ob die neue zum selben Server gehört. Versuche es später noch einmal oder lege ein neues Profil an.",
            "The current address isn’t responding right now, so the app can’t check whether the new one belongs to the same server. Try again later or add a new profile.")
        val PROFILE_EXISTS get() = t("Dieses Profil ist unter der Adresse schon gemerkt.", "This profile is already saved under that address.")
        val PROFILE_LIMIT get() = t("Auf diesem Gerät sind höchstens vier Profile möglich. Entferne zuerst ein Profil, dann kannst du ein weiteres hinzufügen.",
            "This device can have up to four profiles. Remove a profile first, then you can add another.")
        val SESSION_EXPIRED get() = t("Die Sitzung ist abgelaufen. Bitte neu anmelden.", "The session has expired. Please sign in again.")
        val QUICK_CONNECT_OFF get() = t("Quick Connect ist auf diesem Server nicht aktiviert", "Quick Connect isn’t enabled on this server")
        val UNKNOWN_ERROR get() = t("Unbekannter Fehler", "Unknown error")
        var POLL_MS = 2_000L
        /** Woher die Profile kommen; Tests ersetzen den Keystore (im Test nicht vorhanden) durch einen eigenen Schluessel. */
        var storeFactory: (Application) -> AccountStore = { AccountStore(it) }
        /** Ordner der Mitteilungen; Tests geben jedem Lauf einen eigenen (Robolectric teilt den Ordner der App zwischen Tests). */
        var notificationDir: (Application) -> File = { File(it.filesDir, "notifications") }
        /** Datei der zuletzt geladenen Top 10; Tests geben jedem Lauf eine eigene. */
        var rankingFile: (Application) -> File = { File(it.filesDir, "top10.json") }
        /** Ebenso die gemerkten Anfragen. */
        var requestsFile: (Application) -> File = { File(it.filesDir, "requests.json") }
        /** Startanimation beim Kaltstart; Oberflaechentests schalten sie aus (SplashTest prueft sie eigens). */
        var showStartAnimation = true
        /** Ordner des Wiedergabe-Protokolls (Tests: je Lauf ein eigener). */
        var logDir: (Application) -> File = { File(it.filesDir, "logs") }
        /**
         * Quelle der Updates (null: nicht automatisch suchen, so in den Tests und in der Fassung fuer Google Play, die nur der Play Store
         * aktualisiert) und welche Adressen geladen werden duerfen.
         */
        var updateApi: String? = if (BuildConfig.IN_APP_UPDATES) dev.jellycloud.player.core.AppUpdate.API else null
        var updateTrusted: (String) -> Boolean = dev.jellycloud.player.core.AppUpdate::trusted
        /** Gibt es Google Cast hier, und der Weg dorthin; null: laesst sich nicht oeffnen (Tests: keiner oder ein nachgebautes Geraet, nie die Suche im Netz). */
        var castHere: (Application) -> Boolean = { GoogleCast.isHere(it) }
        var castDevices: suspend (Application) -> CastDevices? = { GoogleCast.open(it) }
        /** Konfiguration der abgeloesten Capacitor-App (Tests: eigener Text oder keine). */
        var legacySource: (Application) -> dev.jellycloud.player.core.LegacyImport.Source? = { dev.jellycloud.player.core.LegacyImport.deviceSource(it) }
    }
}
