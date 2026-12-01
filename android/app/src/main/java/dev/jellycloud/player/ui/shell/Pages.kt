package dev.jellycloud.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.jellycloud.player.design.JcIcons
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.Serializable

// Reiter und Seitenstapel (Vorlage: MainTab.swift, StackPages.swift, MainTabView.swift der Apple-App; nav.js der Windows-App).
// Jeder Reiter hat seinen eigenen Stapel. Eine Seite behaelt ihren Zustand (geladene Daten, Laufstelle), solange sie im Stapel liegt, auch wenn
// eine andere darueber liegt oder ein anderer Reiter gewaehlt ist (`retained`). Navigation Compose waere hier mehr Umweg als Hilfe: es kennt weder
// den Zustand verdeckter Seiten ohne eigene ViewModels noch die Vorschau der Zurueck-Geste fuer Seiten in der App.

/** Die fuenf Reiter in ihrer Reihenfolge: Start, Filme, Serien, Anfragen, Suche (immer alle fuenf, auch ohne Seerr). */
enum class MainTab(val title: String, val icon: ImageVector) {
    HOME("Start", JcIcons.Home),
    MOVIES("Filme", JcIcons.Film),
    SHOWS("Serien", JcIcons.Tv),
    REQUESTS("Anfragen", JcIcons.Tray),
    SEARCH("Suche", JcIcons.Search),
}

/** Eine Seite in einem Stapel. Serialisierbar, damit die Stapel ein Beenden der App durch das System ueberstehen. */
@Serializable
sealed interface Page {
    /** Die erste Seite eines Reiters. */
    @Serializable data class Root(val tab: MainTab) : Page
    /** Detailseite eines Titels der Mediathek; `name` steht schon da, bevor die Angaben geladen sind. */
    @Serializable data class Detail(val id: String, val name: String? = null) : Page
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
    @Serializable data object SettingsInfo : Page
    @Serializable data object SettingsAdmin : Page
    /** Ambient Glow eines Bereichs (Kennung von Glow.Scope). */
    @Serializable data class SettingsGlowArea(val scope: String) : Page
}

/** Eine Seite im Stapel samt ihrem Speicher: was sie laedt, bleibt hier, bis sie den Stapel verlaesst. */
class Entry(val page: Page, val key: Long) {
    internal val store = HashMap<String, Any?>()
    /** Welche Karte der Seite zuletzt den Fokus hatte (Fernbedienung), fuer die Rueckkehr auf die Seite. */
    val focus = dev.jellycloud.player.design.FocusMemory()
    /** Arbeit der Seite (Laden), endet, wenn die Seite den Stapel verlaesst. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal fun dispose() {
        scope.cancel()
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
