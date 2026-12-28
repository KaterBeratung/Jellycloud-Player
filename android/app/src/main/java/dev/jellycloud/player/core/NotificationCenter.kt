package dev.jellycloud.player.core

import dev.jellycloud.player.core.Notifications.AppNotification
import dev.jellycloud.player.core.Notifications.Kind
import dev.jellycloud.player.core.Notifications.Preferences
import dev.jellycloud.player.core.Notifications.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Ablage der Mitteilungen: je Profil und Seerr-Server ein Text (Dateien im Ordner der App; Tests im Speicher). */
interface NotificationIo {
    fun read(name: String): String?
    fun write(name: String, text: String)
    fun remove(name: String)
    fun names(): List<String>
}

class MemoryNotificationIo : NotificationIo {
    private val files = LinkedHashMap<String, String>()
    override fun read(name: String) = files[name]
    override fun write(name: String, text: String) { files[name] = text }
    override fun remove(name: String) { files.remove(name) }
    override fun names() = files.keys.toList()
}

/**
 * Dateien in `dir`. Lesen und der Stand der Namen kommen aus dem Speicher (einmal von der Platte geladen: wenige kleine Dateien); Schreiben und Loeschen
 * gehen in Reihenfolge auf einem eigenen Faden, nie auf dem Hauptthread. Was dort noch aussteht, sieht das naechste Lesen schon.
 */
class NotificationFiles(private val dir: File, private val writer: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "jc-notifications").apply { isDaemon = true } }) : NotificationIo {
    // "<Profil>-<Seerr>" (Mitteilungen zu Seerr), "<Profil>-news" (Neuerungen der App) und "<Profil>-prefs" (Einstellungen der Mitteilungen, seit 1.2.70),
    // je als Kurzkennung ohne Adresse oder Name; dazu das Merkmal des Geraets "news-prepared" (`NotificationCenter.prepareNews`)
    private val NAME = Regex("^(?:[0-9a-f]{12}-(?:[0-9a-f]{12}|news|prefs)|news-prepared)$")
    private var cache: MutableMap<String, String>? = null

    @Synchronized private fun files(): MutableMap<String, String> = cache ?: LinkedHashMap<String, String>().also { map ->
        dir.listFiles()?.filter { it.isFile && NAME.matches(it.name.removeSuffix(".json")) }?.forEach { f ->
            runCatching { f.readText() }.getOrNull()?.let { map[f.name.removeSuffix(".json")] = it }
        }
        cache = map
    }

    override fun read(name: String): String? = files()[name]
    override fun names(): List<String> = files().keys.toList()

    override fun write(name: String, text: String) {
        if (!NAME.matches(name)) return
        files()[name] = text
        writer.execute {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(File(dir, "$name.json"))) { File(dir, "$name.json").delete(); tmp.renameTo(File(dir, "$name.json")) }
            }
        }
    }

    override fun remove(name: String) {
        files().remove(name)
        writer.execute { runCatching { File(dir, "$name.json").delete() } }
    }
}

/**
 * Abgleich der Mitteilungen fuer das aktive Profil (NotificationCenterModel der Apple-App, createCenter der Windows-App). Nur vom Hauptthread benutzen.
 * Regeln:
 * - Anlaesse statt Dauerabfrage; ohne force mindestens zwei Minuten Abstand (nach dem Wechsel des Profils und dem Wiedereinschalten nicht).
 * - Nie zwei Abgleiche zugleich: ein gewuenschter wartet auf den laufenden.
 * - Das Ergebnis wird auf die Ablage angewendet, wie sie am Ende ist (was der Nutzer waehrenddessen liest, entfernt oder einstellt, bleibt).
 * - Laesst sich der Titel einer Aenderung nicht holen, bleibt ihr alter Stand gemerkt und die Zeit des Abgleichs rueckt nicht vor: der naechste bringt sie.
 * - Ein Wechsel des Profils oder das Aus- und Einschalten verwirft einen laufenden Abgleich (er traegt nichts mehr ein).
 * - Aus: kein Abgleich, kein Punkt; die Liste bleibt.
 * Mitteilungen des Systems: `onDeliver(items, profile)` bekommt nur, was ein Abgleich neu eintraegt, und nur, wenn der Nutzer sie fuer das Profil
 * eingeschaltet hat; `onWithdraw(ids, profile)` nimmt sie zurueck, wenn ein Eintrag gelesen oder entfernt ist (wieder ungelesen holt keine zurueck), mit
 * ids = null alle des Profils (Profil entfernt, abgemeldet, Seerr getrennt).
 * Neuerungen der App (Plan-Apple-B115 N4, Apple 115.10, `AppNews`): je Profil ein Speicher "<Profil>-news" in derselben Ablage (zieht mit dem Profil um,
 * geht mit ihm, bleibt beim Trennen von Seerr); `newsBuild` liefert die Version der App als Zahl (null: nicht lesbar, dann bleibt der Speicher unberuehrt),
 * `newsPlatform`, welche Neuerungen hier gelten. Sie zaehlen zu unread und notice, ausser die Mitteilungen zu Seerr sind ausgeschaltet (dann kein Punkt
 * und keine Kapsel, die Eintraege bleiben).
 */
class NotificationCenter(
    private val io: NotificationIo = MemoryNotificationIo(),
    private val now: () -> Long = System::currentTimeMillis,
    private val onChange: (State) -> Unit = {},
    private val onDeliver: (List<AppNotification>, String) -> Unit = { _, _ -> },
    private val onWithdraw: (List<String>?, String) -> Unit = { _, _ -> },
    private val newsBuild: () -> Long? = { null },
    private val newsPlatform: AppNews.Platform = AppNews.Platform.PHONE,
    private val newsCatalog: List<AppNews.Item> = AppNews.catalog,
) {
    /** Was Seerr fuer den Abgleich liefern muss (SeerrClient; Tests stellen es nach). */
    interface Source {
        suspend fun requests(userId: Int?, take: Int): List<SeerrRequest>
        suspend fun media(mediaType: String, tmdbId: Int): SeerrResult?
    }

    /** Ein Eintrag der Uebersicht: eine Mitteilung zu Seerr oder eine Neuerung der App. */
    sealed interface Entry {
        val id: String
        val date: Long
        val read: Boolean

        data class Seerr(val item: AppNotification) : Entry {
            override val id get() = item.id
            override val date get() = item.date
            override val read get() = item.read
        }

        data class News(val note: AppNews.Entry) : Entry {
            override val id get() = note.id
            override val date get() = note.date
            override val read get() = note.read
        }
    }

    /**
     * Stand fuer die Oberflaeche: active (Seerr eingerichtet), items (die Mitteilungen zu Seerr), unread (beide Arten, fuer "Alle gelesen"), notice (Zahl
     * fuer Punkt und Profilmenue; aus: 0), Einstellungen; profile (wem der Stand gehoert), available (ein Profil ist aktiv: es gibt die Uebersicht, mit
     * Neuerungen auch ohne Seerr), entries (beide Arten gemischt, neueste zuerst), announce (Kennungen der Neuerungen, fuer die die Kapsel "Neu: …" aussteht),
     * arrived (die Titel des Hinweises "Neu verfügbar", neueste zuerst; aus: keine).
     */
    data class State(
        val active: Boolean = false, val items: List<AppNotification> = emptyList(), val unread: Int = 0, val notice: Int = 0,
        val preferences: Preferences = Preferences(), val offered: Boolean = false,
        val profile: String? = null, val available: Boolean = false, val entries: List<Entry> = emptyList(), val announce: List<String> = emptyList(),
        val arrived: List<AppNotification> = emptyList(),
    )

    private data class Key(val profile: String, val seerr: String, val name: String)

    private var key: Key? = null
    private var store: Store? = null
    /** Profil, dessen Neuerungen geladen sind (auch ohne Seerr), und sein Speicher. */
    private var newsProfile: String? = null
    private var news: AppNews.Store? = null
    /** Zaehlt jeden Wechsel (Profil, Seerr, an/aus): ein laufender Abgleich eines frueheren Stands traegt nichts ein. */
    private var generation = 0
    private var gate = Mutex()
    /** Beginn des letzten Abgleichs (fuer den Mindestabstand); nur im Speicher. */
    private var lastRun = 0L
    private var quiet = HashSet<Int>()
    /** "movie:603" -> Titel: je Titel nur einmal geholt. */
    private val titles = HashMap<String, SeerrResult>()
    /** Kennungen, fuer die der Hinweis "Neu verfügbar" aussteht (nur im Speicher, gehoert dem aktiven Profil und Seerr; Apple `availablePending`). */
    private var arrived: List<String> = emptyList()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun prefixOf(profile: String) = "${Notifications.shortHash(profile)}-"
    private fun nameOf(profile: String, seerr: String) = prefixOf(profile) + Notifications.shortHash(seerr)

    private fun newsName(profile: String) = prefixOf(profile) + "news"
    private val PREPARED = "news-prepared"

    /**
     * Die Einstellungen der Mitteilungen je Profil, unabhaengig vom Seerr-Server (Apple 116.6, `profilePreferences`): "<Profil>-prefs". Sie gelten fuer jede
     * neue Verbindung (Seerr getrennt und neu verbunden, andere Adresse eingetragen), gehen mit dem Profil und ziehen mit ihm um. Bis 1.2.69 begann ein neuer
     * Bestand mit dem Standard, "Mitteilungen des Systems" also wieder aus.
     */
    private fun prefsName(profile: String) = prefixOf(profile) + "prefs"

    private fun persist() {
        val k = key ?: return
        val s = store ?: return
        runCatching { io.write(k.name, s.serialize()) }
        val text = Notifications.preferencesJson(s.preferences).toString()
        if (runCatching { io.read(prefsName(k.profile)) }.getOrNull() != text) runCatching { io.write(prefsName(k.profile), text) }
    }

    /** Bestand eines Profils an einem Seerr; ist nichts Lesbares gespeichert, mit den Einstellungen des Profils. */
    private fun openStore(profile: String, text: String?): Store {
        val s = Store(text)
        if (!s.fresh) return s
        val kept = runCatching { io.read(prefsName(profile)) }.getOrNull() ?: return s
        s.setPreferences(Notifications.readPreferences(runCatching { JellyJson.parseToJsonElement(kept) }.getOrNull()))
        return s
    }

    private fun persistNews() {
        val p = newsProfile ?: return
        val n = news ?: return
        runCatching { io.write(newsName(p), n.serialize()) }
    }

    private fun reset() {
        generation++
        gate = Mutex()
        lastRun = 0
        quiet = HashSet()
    }

    /** Die Neuerungen des Profils, die diese App noch kennt (eine spaeter gestrichene faellt weg), in der Reihenfolge der Lieferung. */
    private fun newsNotes(): List<AppNews.Entry> {
        val n = news ?: return emptyList()
        val known = newsCatalog.mapTo(HashSet()) { it.id }
        return n.entries.filter { it.id in known }
    }

    private fun publish() {
        val s = store
        val notes = newsNotes()
        val newsUnread = notes.count { !it.read }
        val silenced = s != null && !s.preferences.enabled
        // Gelesene und entfernte Eintraege brauchen keinen Hinweis mehr (auch nicht, wenn sie wieder ungelesen werden)
        if (arrived.isNotEmpty()) {
            val open = s?.items.orEmpty().filter { !it.read }.mapTo(HashSet()) { it.id }
            arrived = arrived.filter { it in open }
        }
        // Neueste zuerst; bei gleicher Zeit Neuerungen vor Mitteilungen, jede Art in ihrer Reihenfolge (sortiert stabil)
        val entries = (notes.map { Entry.News(it) } + s?.items.orEmpty().map { Entry.Seerr(it) }).sortedByDescending { it.date }
        val next = State(
            active = s != null, items = s?.items.orEmpty(), unread = (s?.unread ?: 0) + newsUnread,
            notice = (s?.notice ?: 0) + (if (silenced) 0 else newsUnread), preferences = s?.preferences ?: Preferences(), offered = s?.offered ?: false,
            profile = newsProfile, available = news != null, entries = entries,
            announce = if (silenced) emptyList() else AppNews.pendingAnnouncement(news, newsCatalog),
            arrived = if (silenced || s == null) emptyList() else Notifications.arrivals(arrived, s.items),
        )
        _state.value = next
        runCatching { onChange(next) }
    }

    private fun changed() { persist(); publish() }
    private fun newsChanged() { persistNews(); publish() }

    /**
     * Nimmt die faelligen Neuerungen des aktiven Profils auf (Start, Profilwechsel). Ist die Version der App nicht lesbar, bleibt der Speicher unberuehrt.
     * Liefert, ob sich etwas geaendert hat.
     */
    private fun deliverNews(): Boolean {
        val n = news ?: return false
        val before = n.seenThrough
        val added = n.deliver(runCatching { newsBuild() }.getOrNull(), newsPlatform, now(), newsCatalog)
        if (added.isEmpty() && n.seenThrough == before) return false
        persistNews()
        return true
    }

    /** Mitteilungen des Systems zu diesen Eintraegen zuruecknehmen (auch wenn keine gezeigt wurde: das System kennt sie dann nicht). */
    private fun withdraw(ids: List<String>) { key?.let { k -> runCatching { onWithdraw(ids, k.profile) } } }

    val active: Boolean get() = store != null
    /** Das aktive Profil (gehoert eine angetippte Mitteilung dazu?), sonst null. */
    val profile: String? get() = key?.profile
    /** Der Seerr-Server, dem die Mitteilungen gerade gehoeren. */
    val seerrUrl: String? get() = key?.seerr
    val preferences: Preferences get() = store?.preferences ?: Preferences()

    /**
     * Mitteilungen des Profils an diesem Seerr (`seerr` null: ohne Seerr; `profile` null: kein Profil). Derselbe Stand bleibt, wie er ist. Die Neuerungen
     * gehoeren dem Profil: sie werden nur bei einem anderen Profil neu geladen; faellige kommen dazu.
     */
    fun activate(profile: String?, seerr: String?) {
        val p = profile?.takeIf { it.isNotEmpty() }
        val name = if (p != null && !seerr.isNullOrEmpty()) nameOf(p, seerr) else null
        var changed = false
        if (name != key?.name) {
            reset()
            titles.clear()
            arrived = emptyList() // der Hinweis "Neu verfügbar" gehoert dem vorigen Profil bzw. Seerr
            key = name?.let { Key(p!!, seerr!!, it) }
            store = key?.let { k -> openStore(k.profile, runCatching { io.read(k.name) }.getOrNull()) }
            changed = true
        }
        if (p != newsProfile) {
            newsProfile = p
            news = p?.let { AppNews.Store(runCatching { io.read(newsName(it)) }.getOrNull()) }
            changed = true
        }
        if (deliverNews()) changed = true
        if (changed) publish()
    }

    /**
     * Erster Start einer Version mit Neuerungen, einmal je Geraet (Apple AppNewsStore.prepare): die schon gespeicherten Profile kommen von einer aelteren
     * Version und bekommen die Neuerungen ab `AppNews.FIRST`. Jedes spaeter angemeldete Profil ist neu und bekommt keine. Das Merkmal liegt in derselben
     * Ablage wie die Neuerungen (`PREPARED`): beide gehen und bleiben zusammen.
     */
    fun prepareNews(profiles: List<String>) {
        if (runCatching { io.read(PREPARED) }.getOrNull() != null) return
        for (p in profiles) {
            if (p.isEmpty()) continue
            val name = newsName(p)
            val s = AppNews.Store(runCatching { io.read(name) }.getOrNull())
            if (s.prepare()) runCatching { io.write(name, s.serialize()) }
        }
        runCatching { io.write(PREPARED, "1") }
    }

    /**
     * Entfernt, was zu einem Profil gespeichert ist (Profil entfernt oder abgemeldet; seine Neuerungen und Einstellungen gehen mit), mit `seerr` nur das an
     * diesem Seerr-Server (Seerr getrennt: Neuerungen und Einstellungen des Profils bleiben fuer die naechste Verbindung).
     */
    fun forget(profile: String, seerr: String? = null) {
        val prefix = prefixOf(profile)
        val only = seerr?.let { nameOf(profile, it) }
        for (n in runCatching { io.names() }.getOrDefault(emptyList())) {
            if (if (only != null) n == only else n.startsWith(prefix)) runCatching { io.remove(n) }
        }
        runCatching { onWithdraw(null, profile) } // ihre Mitteilungen des Systems gehen mit (ein Profil hat hoechstens ein Seerr)
        var changed = false
        val k = key
        if (k != null && k.profile == profile && (only == null || k.name == only)) {
            reset()
            titles.clear()
            arrived = emptyList()
            store = if (only != null) openStore(k.profile, null) else Store()
            changed = true
        }
        if (only == null && newsProfile == profile) {
            news = null
            newsProfile = null
            changed = true
        }
        if (changed) publish()
    }

    /** Das Profil hat eine neue Kennung bekommen (Adresse des Servers geaendert): sein Bestand zieht mit, fuer jeden Seerr-Server. */
    fun move(oldProfile: String, newProfile: String) {
        val from = prefixOf(oldProfile)
        val to = prefixOf(newProfile)
        if (from == to) return
        for (n in runCatching { io.names() }.getOrDefault(emptyList())) if (n.startsWith(from)) moveStore(n, to + n.removePrefix(from))
        key?.takeIf { it.profile == oldProfile }?.let { key = Key(newProfile, it.seerr, nameOf(newProfile, it.seerr)) }
        if (newsProfile == oldProfile) {
            newsProfile = newProfile // die Neuerungen zogen mit ("<Profil>-news")
            publish() // die Oberflaeche vergleicht, wem der Stand gehoert
        }
    }

    /** Seerr eines Profils hat eine neue erste Adresse bekommen (die alte leitet um): der Bestand dazu zieht mit. */
    fun moveSeerr(profile: String, from: String, to: String) {
        val target = nameOf(profile, to)
        moveStore(nameOf(profile, from), target)
        key?.takeIf { it.profile == profile && it.seerr == from }?.let { key = Key(profile, to, target) }
    }

    private fun moveStore(from: String, to: String) {
        if (from == to) return
        val text = runCatching { io.read(from) }.getOrNull()
        runCatching { io.remove(to) }
        if (text != null) runCatching { io.write(to, text) }
        runCatching { io.remove(from) }
    }

    /** Die Anfrage aendert der Nutzer gleich selbst in der App (genehmigen, ablehnen, erneut versuchen, zurueckziehen): ihr neuer Stand wird nicht gemeldet. */
    fun willChange(id: Int) { if (id > 0) quiet.add(id) }

    private suspend fun titleOf(source: Source, r: SeerrRequest, known: Map<String, SeerrResult>): SeerrResult {
        val k = "${r.mediaType}:${r.tmdbId}"
        known["${r.mediaType}-${r.tmdbId}"]?.takeIf { it.title.isNotEmpty() }?.let { return it }
        titles[k]?.let { return it }
        val m = source.media(r.mediaType, r.tmdbId)
        if (m == null || m.title.isEmpty()) throw SeerrError(UiLanguage.text("Titel fehlt", "Title missing"))
        titles[k] = m
        return m
    }

    /**
     * Gleicht ab. force: ausdruecklich gewuenscht (Uebersicht geoeffnet, eigene Aktion), sonst mit Mindestabstand; own: die eigenen Anfragen, wenn der
     * Reiter Anfragen sie gerade geladen hat; known: dort schon geholte Titel ("<Art>-<Nummer>"). Liefert die neuen Eintraege; scheitert nie (ein
     * Fehler aendert nichts).
     */
    suspend fun sync(source: Source, userId: Int, permissions: Long?, force: Boolean = false, own: List<SeerrRequest>? = null,
                     known: Map<String, SeerrResult> = emptyMap()): List<AppNotification> {
        val mine = generation
        val lock = gate
        return try {
            lock.withLock { run(source, userId, permissions, force, own, known, mine) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun run(source: Source, userId: Int, permissions: Long?, force: Boolean, own: List<SeerrRequest>?,
                            known: Map<String, SeerrResult>, mine: Int): List<AppNotification> {
        if (mine != generation || store?.preferences?.enabled != true || userId <= 0) return emptyList()
        val started = now()
        if (!force && lastRun != 0L && started - lastRun < Notifications.MIN_GAP_MS) return emptyList()
        lastRun = started
        val manages = SeerrState.canViewAllRequests(permissions)
        // Die eigenen (aus dem Reiter Anfragen mitgegeben, sonst abgerufen) und, mit dem Recht dazu, alle
        val (mineList, allList) = coroutineScope {
            val a = async { own ?: source.requests(userId, Notifications.TAKE) }
            val b = async { if (manages) source.requests(null, Notifications.TAKE) else emptyList() }
            a.await() to b.await()
        }
        if (mine != generation || store == null) return emptyList()
        val byId = LinkedHashMap<Int, SeerrRequest>()
        for (r in mineList + allList) byId[r.id] = r
        val previous = store!!.snapshot
        val silent = HashSet(quiet)
        val detection = Notifications.detect(previous, byId.values.toList(), userId, manages, store!!.lastSync, silent)
        val found = mutableListOf<AppNotification>()
        val failed = mutableListOf<Notifications.Change>()
        for (change in detection.changes) {
            try {
                val t = titleOf(source, change.request, known)
                found += Notifications.notificationOf(change, t.title, t.posterPath, now())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += change
            }
            if (mine != generation || store == null) return emptyList()
        }
        // Auf die Ablage, wie sie jetzt ist: Gelesenes, Entferntes und Einstellungen von waehrenddessen bleiben
        val s = store!!
        val snapshot = detection.snapshot
        for (change in failed) {
            val id = change.request.id
            val before = previous?.get(id)
            if (before != null) snapshot[id] = before else snapshot.remove(id)
        }
        s.snapshot = snapshot
        if (failed.isEmpty()) s.lastSync = started - Notifications.CLOCK_MARGIN_MS
        quiet.removeAll(silent)
        val fresh = s.add(found.filter { Notifications.allows(s.preferences, it.kind) })
        arrived = Notifications.pendingArrivals(arrived, fresh) // Hinweis "Neu verfügbar" (Apple 116.11), unabhaengig von den Mitteilungen des Systems
        changed()
        // An das System nur, was eben neu eingetragen wurde, und nur, wenn der Nutzer es fuer dieses Profil will (die Einstellung, wie sie jetzt ist)
        if (fresh.isNotEmpty() && s.preferences.enabled && s.preferences.system) key?.let { k -> runCatching { onDeliver(fresh, k.profile) } }
        return fresh
    }

    fun setPreferences(next: Preferences) {
        val s = store ?: return
        val switched = next.enabled != s.preferences.enabled
        s.setPreferences(next)
        if (switched) reset() // ein laufender Abgleich traegt nichts mehr ein; der naechste darf gleich laufen
        changed()
    }

    fun setKind(kind: Kind, on: Boolean) {
        val p = preferences
        setPreferences(p.copy(kinds = if (on) p.kinds + kind else p.kinds - kind))
    }

    /** Die Frage nach den Mitteilungen des Systems ist fuer dieses Profil gestellt (kommt nicht wieder). */
    fun markOffered() {
        val s = store ?: return
        if (s.offered) return
        s.offered = true
        changed()
    }

    fun markRead(id: String, read: Boolean = true) {
        if (AppNews.isNews(id)) {
            if (news?.markRead(id, read) == true) newsChanged()
            return
        }
        val s = store ?: return
        if (!s.markRead(id, read)) return
        if (read) withdraw(listOf(id))
        changed()
    }

    /** Alle als gelesen, Mitteilungen zu Seerr und Neuerungen. */
    fun markAllRead() {
        val ids = store?.markAllRead().orEmpty()
        val fromNews = news?.markAllRead() == true
        if (ids.isNotEmpty()) { withdraw(ids); persist() }
        if (fromNews) persistNews()
        if (ids.isNotEmpty() || fromNews) publish()
    }

    fun remove(id: String) {
        if (AppNews.isNews(id)) {
            if (news?.remove(id) == true) newsChanged()
            return
        }
        val s = store ?: return
        if (!s.remove(id)) return
        withdraw(listOf(id))
        changed()
    }

    /** Entfernt alle Eintraege (Menue "Alle entfernen"), auch die Neuerungen; entfernte kommen nicht wieder. */
    fun removeAll() {
        val ids = store?.removeAll().orEmpty()
        val fromNews = news?.removeAll() == true
        if (ids.isNotEmpty()) { withdraw(ids); persist() }
        if (fromNews) persistNews()
        if (ids.isNotEmpty() || fromNews) publish()
    }

    /** Die Kapsel "Neu: …" ist erschienen: fuer diese Lieferung kommt sie nicht wieder (auch nicht nach einem Neustart). */
    fun newsAnnounced() {
        if (news?.announced() == true) newsChanged()
    }

    /**
     * Der Hinweis "Neu verfügbar" ist erledigt (Apple `availableHandled`): ohne Kennung ganz (X der Karte bzw. des Stapels, "Alle schließen"), mit der
     * Kennung eines Eintrags nur fuer dessen Titel (eine Karte des aufgeklappten Stapels). Er kommt fuer sie nicht wieder; die Eintraege bleiben, wie sie sind.
     */
    fun arrivedHandled(id: String? = null) {
        if (arrived.isEmpty()) return
        if (id == null) arrived = emptyList()
        else {
            val s = store
            val title = s?.items?.firstOrNull { it.id == id }
            val done = if (title != null) Notifications.arrivalIds(title, s.items) else setOf(id)
            if (arrived.none { it in done }) return
            arrived = arrived.filter { it !in done }
        }
        publish()
    }
}

/** Der Seerr-Client als Quelle des Abgleichs. */
fun SeerrClient.notificationSource(): NotificationCenter.Source = object : NotificationCenter.Source {
    override suspend fun requests(userId: Int?, take: Int) = requestPage(userId, 0, take).requests
    override suspend fun media(mediaType: String, tmdbId: Int) = this@notificationSource.media(mediaType, tmdbId)
}
