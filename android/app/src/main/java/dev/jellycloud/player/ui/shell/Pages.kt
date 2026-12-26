package dev.jellycloud.player.ui.shell

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import dev.jellycloud.player.R
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Glow
import dev.jellycloud.player.design.JcIcons
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// Reiter und Seitenstapel (Vorlage: MainTab.swift, StackPages.swift, MainTabView.swift der Apple-App; nav.js der Windows-App).
// Jeder Reiter hat seinen eigenen Stapel. Eine Seite behaelt ihren Zustand (geladene Daten, Laufstelle), solange sie im Stapel liegt, auch wenn
// eine andere darueber liegt oder ein anderer Reiter gewaehlt ist (`retained`). Navigation Compose waere hier mehr Umweg als Hilfe: es kennt weder
// den Zustand verdeckter Seiten ohne eigene ViewModels noch die Vorschau der Zurueck-Geste fuer Seiten in der App.

/** Die fuenf Reiter in ihrer Reihenfolge: Start, Filme, Serien, Anfragen, Suche (immer alle fuenf, auch ohne Seerr). */
enum class MainTab(@StringRes val titleRes: Int, val icon: ImageVector) {
    HOME(R.string.tab_home, JcIcons.Home),
    MOVIES(R.string.tab_movies, JcIcons.FilmFill),
    SHOWS(R.string.tab_shows, JcIcons.TvFill),
    REQUESTS(R.string.tab_requests, JcIcons.TrayFill),
    SEARCH(R.string.tab_search, JcIcons.Search),
}

/** Name des Reiters in der Sprache der Oberflaeche (P9). */
val MainTab.title: String
    @Composable @ReadOnlyComposable get() = stringResource(titleRes)

/** Eine Seite in einem Stapel. Serialisierbar, damit die Stapel ein Beenden der App durch das System ueberstehen. */
@Serializable
sealed interface Page {
    /** Die erste Seite eines Reiters. */
    @Serializable data class Root(val tab: MainTab) : Page
    /** Detailseite eines Titels der Mediathek; `name` steht schon da, bevor die Angaben geladen sind. `season`: bei einer Serie die gewaehlte Staffel. */
    @Serializable data class Detail(val id: String, val name: String? = null, val season: String? = null) : Page {
        companion object {
            /** Die Seite zu einer Karte: eine Staffel hat keine eigene, sie oeffnet ihre Serie mit dieser Staffel. */
            fun of(item: BaseItem): Detail =
                if (item.isSeason && item.seriesId != null) Detail(item.seriesId, item.cardTitle, item.id) else Detail(item.id, item.cardTitle)
        }
    }
    /** Eine ganze Bibliothek (Filme, Serien, Kollektion) oder eine Reihe der Startseite. */
    @Serializable data class Library(val viewId: String, val title: String, val kind: String = "") : Page
    @Serializable data class Person(val id: String, val name: String? = null) : Page
    @Serializable data object Settings : Page
    @Serializable data class ProfileEdit(val accountId: String) : Page
    @Serializable data object QuickConnectAuthorize : Page
    @Serializable data object HomeRowsEditor : Page
    @Serializable data object SeerrSettings : Page
    /** Ein Titel bei Seerr (noch nicht oder nicht ganz in der Mediathek): Stand, Anfrage, Besetzung. */
    @Serializable data class SeerrTitle(val mediaType: String, val tmdbId: Int, val title: String? = null) : Page
    /** Eine Person aus der Besetzung eines Seerr-Titels (TMDB-Nummer). */
    @Serializable data class SeerrPerson(val tmdbId: Int, val name: String? = null) : Page
    @Serializable data object SeerrIssues : Page
    @Serializable data class SeerrIssue(val id: Int) : Page
    /** Die Mitteilungen des aktiven Profils (aus dem Profilmenue, kein Reiter). */
    @Serializable data object Notifications : Page
    @Serializable data object NotificationSettings : Page
    /** Rubriken der Einstellungen. */
    @Serializable data object SettingsAccount : Page
    @Serializable data object SettingsPlayer : Page
    @Serializable data object SettingsAppearance : Page
    /** Mediatheken: "Filter und Sortierung merken" (Apple Build 115.4). */
    @Serializable data object SettingsLibraries : Page
    @Serializable data object SettingsInfo : Page
    @Serializable data object SettingsAdmin : Page
    /** Ambient Glow eines Bereichs (Kennung von Glow.Scope). */
    @Serializable data class SettingsGlowArea(val scope: String) : Page
}

/**
 * Bereich des Ambient Glow je Seite (wie GlowScope der Apple-App): Filme und Personen "Filme", Serien, Suche, Anfragen samt gemeldeten Problemen,
 * von der Startseite geoeffnete Mediatheken, alle Seiten der Einstellungen samt Mitteilungen. Kein Glow auf Detailseiten und Seiten eines Titels.
 */
fun Page.glowScope(): Glow.Scope? = when (this) {
    is Page.Root -> when (tab) {
        MainTab.HOME -> Glow.Scope.HOME
        MainTab.MOVIES -> Glow.Scope.MOVIES
        MainTab.SHOWS -> Glow.Scope.SERIES
        MainTab.REQUESTS -> Glow.Scope.REQUESTS
        MainTab.SEARCH -> Glow.Scope.SEARCH
    }
    is Page.Detail, is Page.SeerrTitle -> null
    is Page.Library -> Glow.Scope.LIBRARIES
    is Page.Person, is Page.SeerrPerson -> Glow.Scope.MOVIES
    Page.SeerrIssues, is Page.SeerrIssue -> Glow.Scope.REQUESTS
    Page.Settings, is Page.ProfileEdit, Page.QuickConnectAuthorize, Page.HomeRowsEditor, Page.SeerrSettings, Page.Notifications, Page.NotificationSettings,
    Page.SettingsAccount, Page.SettingsPlayer, Page.SettingsAppearance, Page.SettingsLibraries, Page.SettingsInfo, Page.SettingsAdmin -> Glow.Scope.SETTINGS
    // Die Seite eines Bereichs zeigt dessen Glow (Vorschau der Wahl)
    is Page.SettingsGlowArea -> Glow.Scope.of(scope) ?: Glow.Scope.SETTINGS
}

/** Eine Seite im Stapel samt ihrem Speicher: was sie laedt, bleibt hier, bis sie den Stapel verlaesst. */
class Entry(val page: Page, val key: Long) {
    internal val store = HashMap<String, Any?>()
    /** Welche Karte der Seite zuletzt den Fokus hatte (Fernbedienung), fuer die Rueckkehr auf die Seite. */
    val focus = dev.jellycloud.player.design.FocusMemory()
    /** Arbeit der Seite (Laden), endet, wenn die Seite den Stapel verlaesst. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val works = HashMap<String, Pair<Any?, Job>>()
    /**
     * Arbeit, die zur Seite gehoert statt zu ihrem Bild (`CollectInStack`, `loadInStack`): eine je `name`. Mit demselben `key` bleibt sie stehen, auch die
     * fertige; ein anderer `key` oder `again` bricht sie ab und beginnt neu.
     */
    internal fun work(name: String, key: Any?, again: Boolean = false, block: suspend CoroutineScope.() -> Unit): Job {
        val old = works[name]
        if (!again && old != null && old.first == key && !old.second.isCancelled) return old.second
        old?.second?.cancel()
        return scope.launch(block = block).also { works[name] = key to it }
    }
    internal fun dispose() {
        scope.cancel()
        works.clear()
        store.values.forEach { (it as? AutoCloseable)?.close() }
        store.clear()
    }
}

/** Die Stapel, wie sie ein Beenden der App durch das System ueberstehen. Jede Seite mit ihrer Nummer: unter ihr liegt, was `StackHost` von ihr sichert. */
@Serializable
data class SavedNav(val tab: MainTab, val stacks: Map<MainTab, List<Kept>>) {
    @Serializable data class Kept(val page: Page, val key: Long)
}

/** Die Stapel aller Reiter und der gewaehlte Reiter. `first`: die erste freie Nummer einer Seite (keine kommt in einer Sitzung zweimal vor). */
class Navigator(saved: SavedNav? = null, first: Long = 1L) {
    private var next = maxOf(first, (saved?.stacks?.values?.flatten()?.maxOfOrNull { it.key } ?: 0L) + 1)
    var tab by mutableStateOf(saved?.tab ?: MainTab.HOME)
        private set
    val stacks: Map<MainTab, SnapshotStateList<Entry>> = MainTab.entries.associateWith { t ->
        mutableStateListOf<Entry>().apply {
            saved?.stacks?.get(t)?.forEach { add(Entry(it.page, it.key)) }
            if (isEmpty()) add(Entry(Page.Root(t), next++))
        }
    }
    /** Erfaehrt die Nummer jeder Seite, die den Stapel verlassen hat (`StackHost` wirft weg, was er von ihr gesichert hat). */
    internal var onGone: ((Long) -> Unit)? = null

    private fun drop(entry: Entry) {
        entry.dispose()
        onGone?.invoke(entry.key)
    }
    /** Zaehlt jeden Tipp auf den schon gewaehlten Reiter (Suche: Feld fokussieren, sonst nach oben). */
    var reselect by mutableStateOf(0)
        private set

    fun stack(t: MainTab = tab): SnapshotStateList<Entry> = stacks.getValue(t)
    val top: Entry get() = stack().last()

    fun select(t: MainTab) {
        if (t == tab) {
            // Erneut gewaehlt: auf einer Unterseite zurueck zur ersten Seite, auf der ersten Seite ein Zeichen fuer sie
            val s = stack()
            if (s.size > 1) popTo(1) else reselect++
        } else {
            // Eine Seite, die noch aus dem Bild ging, ist mit dem Wechsel weg
            leaving?.let { finishLeaving(it) }
            tab = t
        }
    }

    /**
     * Zaehlt jedes Oeffnen und Schliessen einer Seite (nicht den Wechsel des Reiters): auf dem Fernseher geht der Fokus dann in die neue oberste Seite
     * (`StackHost`), sonst bliebe er nirgends bzw. landete in der oberen Leiste.
     */
    var moves by mutableStateOf(0)
        private set

    /**
     * Nummer der eben geoeffneten Seite: nur sie faehrt herein. `StackHost` nimmt sie ab, sobald die Bewegung beginnt; jede andere oberste Seite (anderer
     * Reiter, Drehen, Zurueck) steht schon.
     */
    internal var entering: Long? = null

    /** Eine Seite oeffnen. Liegt dieselbe Seite schon obenauf (doppeltes Tippen), passiert nichts. */
    fun push(page: Page) {
        val s = stack()
        if (s.last().page == page) return
        entering = next
        s.add(Entry(page, next++))
        moves++
    }

    /**
     * Der Weg zu einem Titel, von dem man gekommen sein kann (Folge zu ihrer Serie, Titel zu seiner Kollektion): liegt seine Seite direkt darunter, geht es
     * zu ihr zurueck, statt sie noch einmal daraufzulegen (Apple `TitleLink`).
     */
    fun openOrReturn(page: Page.Detail) {
        val s = stack()
        if ((s.getOrNull(s.size - 2)?.page as? Page.Detail)?.id == page.id) pop() else push(page)
    }

    /** Die Seite, die gerade aus dem Bild geht (sie bleibt bis zum Ende ihrer Bewegung bedienbar sichtbar, nimmt aber nichts mehr an). */
    var leaving by mutableStateOf<Entry?>(null)
        private set
    /** Wie die Seite ging: mit der Zurueck-Geste (ihre Bewegung setzt dort an, wo der Finger losliess). */
    var leavingByGesture by mutableStateOf(0f)
        private set
    var leavingTab: MainTab? = null
        private set

    fun pop(gestureProgress: Float = 0f): Boolean {
        val s = stack()
        if (s.size <= 1) return false
        leaving?.let(::drop)
        leaving = s.removeAt(s.lastIndex)
        leavingTab = tab
        leavingByGesture = gestureProgress
        moves++
        return true
    }

    /** Die Bewegung der gehenden Seite ist zu Ende: ihr Speicher wird frei. */
    fun finishLeaving(entry: Entry) {
        if (leaving === entry) {
            drop(entry)
            leaving = null
        }
    }

    private fun popTo(size: Int) {
        val s = stack()
        while (s.size > size + 1) drop(s.removeAt(s.size - 2))
        if (s.size > size) pop()
    }

    /**
     * Ein Reiter auf seiner ersten Seite (Ziel einer Neuerung der App, Apple: Reiter waehlen und seinen Pfad leeren). Der gewaehlte geht wie beim erneuten
     * Tippen zurueck; ein anderer verliert seine Unterseiten ungesehen und wird dann gewaehlt.
     */
    fun showRoot(t: MainTab) {
        if (t == tab) {
            if (stack().size > 1) popTo(1)
            return
        }
        val s = stack(t)
        while (s.size > 1) drop(s.removeAt(s.lastIndex))
        select(t)
    }

    /**
     * Kurzbefehl "Suche" am App-Symbol (Apple `searchFieldRequest`): zaehlt jede Bitte, das Suchfeld zu fokussieren und die Tastatur zu zeigen. Die Suche
     * nimmt sie ab, auch wenn sie erst mit dem Wechsel auf ihren Reiter entsteht (`searchHandled`).
     */
    var searchRequest by mutableIntStateOf(0)
        private set
    var searchHandled = 0

    fun requestSearchField() { searchRequest++ }

    /** Alle Seiten enden (anderes Profil, Ende der App): ihre Arbeit bricht ab, ihr Speicher wird frei. Ergebnis: die naechste freie Nummer. */
    internal fun close(): Long {
        leaving?.let(::drop)
        leaving = null
        stacks.values.forEach { it.forEach(::drop) }
        return next
    }

    fun snapshot() = SavedNav(tab, stacks.mapValues { (_, s) -> s.map { SavedNav.Kept(it.page, it.key) } })
}

/**
 * Haelt die Stapel ueber das Bild hinaus: Drehen, eine andere Fenstergroesse und "Profil hinzufuegen" lassen alle Seiten stehen, samt dem, was sie geladen
 * haben. Bis 1.2.126 begann danach jede Seite neu, und die alten arbeiteten unsichtbar weiter. Ein anderes Profil (`epoch`) beginnt auf den ersten Seiten.
 */
class ShellModel : ViewModel() {
    private var nav: Navigator? = null
    private var epoch = 0

    /** `saved` gilt nur, wenn das System die App beendet hatte (es gibt noch keine Stapel). */
    fun navigator(epoch: Int, saved: SavedNav? = null): Navigator {
        val now = nav
        if (now != null && epoch == this.epoch) return now
        this.epoch = epoch
        return (if (now == null) Navigator(saved) else Navigator(first = now.close())).also { nav = it }
    }

    override fun onCleared() { nav?.close() }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator fehlt") }
val LocalEntry = staticCompositionLocalOf<Entry?> { null }

/**
 * Ein Wert, der so lange lebt wie die Seite im Stapel (nicht nur so lange, wie sie zu sehen ist). Ausserhalb einer Seite (Vorschau, Tests) wie
 * `remember`.
 */
@Composable
@Suppress("UNCHECKED_CAST")
fun <T> retained(key: String, init: () -> T): T {
    val entry = LocalEntry.current ?: return androidx.compose.runtime.remember(key) { init() }
    return entry.store.getOrPut(key) { init() } as T
}

/**
 * Hoert auf `flow`, solange die Seite im Stapel liegt, auch unter einer anderen Seite oder in einem anderen Reiter, wo sie nicht aufgebaut ist: was
 * dort geschieht (gesehen, Favorit, aus "Weiterschauen" entfernt), steht bei der Rueckkehr schon richtig da. Bis 1.2.64 hoerte die Seite nur, solange
 * sie zu sehen war, und verpasste es. `action` darf daher nur Werte nutzen, die die Seite ueberdauern (`retained`, AppModel, `key`); ein anderer `key`
 * (anderer Server oder Benutzer) beginnt neu. Ausserhalb einer Seite (Vorschau, Tests) wie `LaunchedEffect`.
 */
@Composable
fun <T> CollectInStack(name: String, key: Any?, flow: Flow<T>, action: suspend (T) -> Unit) {
    val entry = LocalEntry.current
    LaunchedEffect(entry, key) {
        if (entry == null) flow.collect { action(it) } else entry.work(name, key) { flow.collect { action(it) } }
    }
}

/**
 * Bereich fuer eine Arbeit, die nur fuer die Seite zaehlt (eine andere Staffel laden): sie laeuft weiter, solange die Seite verdeckt ist, ein anderer
 * Reiter gewaehlt ist oder sich das Geraet dreht, und bricht ab, wenn die Seite zugeht. Was auch dann zu Ende laufen muss (etwas senden oder speichern),
 * gehoert in `AppModel.viewModelScope`. Keine Bewegungen (dafuer `rememberCoroutineScope`: sie brauchen das Bild).
 */
@Composable
fun rememberPageScope(): CoroutineScope = LocalEntry.current?.scope ?: rememberCoroutineScope()

/**
 * Der gewaehlte Reiter wurde auf seiner ersten Seite noch einmal angetippt (`Navigator.reselect`): was die Seite dann tut, etwa an ihren Anfang rollen
 * (wie jede App auf dem iPhone). Nur fuer die Seite vorn.
 */
@Composable
fun OnReselect(action: suspend () -> Unit) {
    val nav = LocalNavigator.current
    val entry = LocalEntry.current
    val current by rememberUpdatedState(action)
    LaunchedEffect(nav, entry) { snapshotFlow { nav.reselect }.drop(1).collect { if (entry == null || nav.top === entry) current() } }
}

/**
 * Laedt den Inhalt einer Seite einmal je `key`, im Bereich der Seite: `load` laeuft weiter, wenn eine andere Seite darueber geht oder ein anderer Reiter
 * gewaehlt wird, und endet erst mit der Seite. Ein anderer `key` bricht den vorigen Lauf ab. `null`: noch nichts zu laden.
 * Bis 1.2.126 hing das Laden am Bild der Seite: wer sie waehrenddessen verliess, brach es ab, und weil der Schluessel schon gemerkt war, lud sie bei der
 * Rueckkehr nie mehr (Wartezeiger ohne Ende).
 * Ergebnis: laedt noch einmal und wartet auf das Ende ("Erneut versuchen").
 */
@Composable
fun loadInStack(name: String, key: Any?, load: suspend () -> Unit): suspend () -> Unit {
    val entry = LocalEntry.current
    val current by rememberUpdatedState(load)
    LaunchedEffect(entry, name, key) {
        if (key == null) return@LaunchedEffect
        if (entry == null) current() else entry.work(name, key) { current() }
    }
    return remember(entry, name, key) { suspend { if (entry == null) current() else entry.work(name, key, again = true) { current() }.join() } }
}
