package dev.jellycloud.player.ui.shell

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// Reiter und Seitenstapel (Vorlage: MainTab.swift, StackPages.swift, MainTabView.swift der Apple-App; nav.js der Windows-App).
// Jeder Reiter hat seinen eigenen Stapel. Eine Seite behaelt ihren Zustand (geladene Daten, Laufstelle), solange sie im Stapel liegt, auch wenn
// eine andere darueber liegt oder ein anderer Reiter gewaehlt ist (`retained`). Navigation Compose waere hier mehr Umweg als Hilfe: es kennt weder
// den Zustand verdeckter Seiten ohne eigene ViewModels noch die Vorschau der Zurueck-Geste fuer Seiten in der App.

/** Die fuenf Reiter in ihrer Reihenfolge: Start, Filme, Serien, Anfragen, Suche (immer alle fuenf, auch ohne Seerr). */
enum class MainTab(@StringRes val titleRes: Int, val icon: ImageVector) {
    HOME(R.string.tab_home, JcIcons.Home),
    MOVIES(R.string.tab_movies, JcIcons.Film),
    SHOWS(R.string.tab_shows, JcIcons.Tv),
    REQUESTS(R.string.tab_requests, JcIcons.Tray),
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

/**
 * Was die Flaeche unter der Statusleiste ueber einer Seite zeigt (`TopVeil`, Handy und Tablet). Der Fernseher hat keine: dort laeuft der Inhalt unter
 * dem Glas der oberen Leiste bis an den Rand (wie Apple TV).
 */
enum class Veil {
    /** Seitenfarbe mit dem oberen Ambient Glow der Seite, deckungsgleich mit ihm (Standard). */
    GLOW,
    /** Nur die Seitenfarbe: die Startseite, solange ihr Banner darunter liegt (Schein des Banners und Ambient Glow liegen nie uebereinander). */
    PLAIN,
}

/** Eine Seite im Stapel samt ihrem Speicher: was sie laedt, bleibt hier, bis sie den Stapel verlaesst. */
class Entry(val page: Page, val key: Long) {
    internal val store = HashMap<String, Any?>()
    /** Welche Karte der Seite zuletzt den Fokus hatte (Fernbedienung), fuer die Rueckkehr auf die Seite. */
    val focus = dev.jellycloud.player.design.FocusMemory()
    /** Flaeche unter der oberen Leiste, solange die Seite vorne liegt; die Seite setzt sie, wenn sie etwas anderes braucht als den Glow. */
    var veil by mutableStateOf(Veil.GLOW)
    /** Arbeit der Seite (Laden), endet, wenn die Seite den Stapel verlaesst. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val kept = HashMap<String, Pair<Any?, Job>>()
    /** Arbeit, die laeuft, solange die Seite im Stapel liegt (`CollectInStack`): eine je `name`, ein anderer `key` ersetzt sie. */
    internal fun keep(name: String, key: Any?, work: suspend CoroutineScope.() -> Unit) {
        val old = kept[name]
        if (old != null && old.first == key && old.second.isActive) return
        old?.second?.cancel()
        kept[name] = key to scope.launch(block = work)
    }
    internal fun dispose() {
        scope.cancel()
        kept.clear()
        store.values.forEach { (it as? AutoCloseable)?.close() }
        store.clear()
    }
}

/** Die Stapel aller Reiter und der gewaehlte Reiter. */
class Navigator(initial: Map<MainTab, List<Page>> = emptyMap(), tab: MainTab = MainTab.HOME) {
    private var next = 1L
    var tab by mutableStateOf(tab)
        private set
    val stacks: Map<MainTab, SnapshotStateList<Entry>> = MainTab.entries.associateWith { t ->
        mutableStateListOf<Entry>().apply {
            val pages = initial[t].orEmpty().ifEmpty { listOf(Page.Root(t)) }
            pages.forEach { add(Entry(it, next++)) }
        }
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

    /** Eine Seite oeffnen. Liegt dieselbe Seite schon obenauf (doppeltes Tippen), passiert nichts. */
    fun push(page: Page) {
        val s = stack()
        if (s.last().page == page) return
        s.add(Entry(page, next++))
        moves++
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
        leaving?.dispose()
        leaving = s.removeAt(s.lastIndex)
        leavingTab = tab
        leavingByGesture = gestureProgress
        moves++
        return true
    }

    /** Die Bewegung der gehenden Seite ist zu Ende: ihr Speicher wird frei. */
    fun finishLeaving(entry: Entry) {
        if (leaving === entry) {
            entry.dispose()
            leaving = null
        }
    }

    private fun popTo(size: Int) {
        val s = stack()
        while (s.size > size + 1) s.removeAt(s.size - 2).dispose()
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
        while (s.size > 1) s.removeAt(s.lastIndex).dispose()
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

    /** Neues Profil: alle Stapel zurueck auf ihre erste Seite, deren Speicher geleert. */
    fun resetAll() {
        leaving?.dispose()
        leaving = null
        for ((t, s) in stacks) {
            s.forEach { it.dispose() }
            s.clear()
            s.add(Entry(Page.Root(t), next++))
        }
        tab = MainTab.HOME
    }

    fun snapshot(): Map<MainTab, List<Page>> = stacks.mapValues { (_, s) -> s.map { it.page } }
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
    androidx.compose.runtime.LaunchedEffect(entry, key) {
        if (entry == null) flow.collect { action(it) } else entry.keep(name, key) { flow.collect { action(it) } }
    }
}
