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
    private val NAME = Regex("^[0-9a-f]{12}-[0-9a-f]{12}$")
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
 */
class NotificationCenter(
    private val io: NotificationIo = MemoryNotificationIo(),
    private val now: () -> Long = System::currentTimeMillis,
    private val onChange: (State) -> Unit = {},
    private val onDeliver: (List<AppNotification>, String) -> Unit = { _, _ -> },
    private val onWithdraw: (List<String>?, String) -> Unit = { _, _ -> },
) {
    /** Was Seerr fuer den Abgleich liefern muss (SeerrClient; Tests stellen es nach). */
    interface Source {
        suspend fun requests(userId: Int?, take: Int): List<SeerrRequest>
        suspend fun media(mediaType: String, tmdbId: Int): SeerrResult?
    }

    /** Stand fuer die Oberflaeche: active (Seerr eingerichtet), Liste, ungelesene, Zahl fuer den Punkt (aus: 0), Einstellungen. */
    data class State(
        val active: Boolean = false, val items: List<AppNotification> = emptyList(), val unread: Int = 0, val notice: Int = 0,
        val preferences: Preferences = Preferences(), val offered: Boolean = false,
    )

    private data class Key(val profile: String, val seerr: String, val name: String)

    private var key: Key? = null
    private var store: Store? = null
    /** Zaehlt jeden Wechsel (Profil, Seerr, an/aus): ein laufender Abgleich eines frueheren Stands traegt nichts ein. */
    private var generation = 0
    private var gate = Mutex()
    /** Beginn des letzten Abgleichs (fuer den Mindestabstand); nur im Speicher. */
    private var lastRun = 0L
    private var quiet = HashSet<Int>()
    /** "movie:603" -> Titel: je Titel nur einmal geholt. */
    private val titles = HashMap<String, SeerrResult>()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun prefixOf(profile: String) = "${Notifications.shortHash(profile)}-"
    private fun nameOf(profile: String, seerr: String) = prefixOf(profile) + Notifications.shortHash(seerr)

    private fun persist() {
        val k = key ?: return
        val s = store ?: return
        runCatching { io.write(k.name, s.serialize()) }
    }

    private fun reset() {
        generation++
        gate = Mutex()
        lastRun = 0
        quiet = HashSet()
    }

    private fun publish() {
        val s = store
        val next = if (s == null) State() else State(true, s.items, s.unread, s.notice, s.preferences, s.offered)
        _state.value = next
        runCatching { onChange(next) }
    }

    private fun changed() { persist(); publish() }

    /** Mitteilungen des Systems zu diesen Eintraegen zuruecknehmen (auch wenn keine gezeigt wurde: das System kennt sie dann nicht). */
    private fun withdraw(ids: List<String>) { key?.let { k -> runCatching { onWithdraw(ids, k.profile) } } }

    val active: Boolean get() = store != null
    /** Das aktive Profil (gehoert eine angetippte Mitteilung dazu?), sonst null. */
    val profile: String? get() = key?.profile
    /** Der Seerr-Server, dem die Mitteilungen gerade gehoeren. */
    val seerrUrl: String? get() = key?.seerr
    val preferences: Preferences get() = store?.preferences ?: Preferences()

    /** Mitteilungen des Profils an diesem Seerr (`seerr` null: ohne Seerr). Derselbe Stand bleibt, wie er ist. */
    fun activate(profile: String?, seerr: String?) {
        val name = if (!profile.isNullOrEmpty() && !seerr.isNullOrEmpty()) nameOf(profile, seerr) else null
        if (name == key?.name) return
        reset()
        titles.clear()
        key = name?.let { Key(profile!!, seerr!!, it) }
        store = key?.let { k -> Store(runCatching { io.read(k.name) }.getOrNull()) }
        publish()
    }

    /** Entfernt, was zu einem Profil gespeichert ist (Profil entfernt oder abgemeldet), mit `seerr` nur das an diesem Seerr-Server (Seerr getrennt). */
    fun forget(profile: String, seerr: String? = null) {
        val prefix = prefixOf(profile)
        val only = seerr?.let { nameOf(profile, it) }
        for (n in runCatching { io.names() }.getOrDefault(emptyList())) {
            if (if (only != null) n == only else n.startsWith(prefix)) runCatching { io.remove(n) }
        }
        runCatching { onWithdraw(null, profile) } // ihre Mitteilungen des Systems gehen mit (ein Profil hat hoechstens ein Seerr)
        val k = key
        if (k != null && k.profile == profile && (only == null || k.name == only)) {
            reset()
            store = Store()
            publish()
        }
    }

    /** Das Profil hat eine neue Kennung bekommen (Adresse des Servers geaendert): sein Bestand zieht mit, fuer jeden Seerr-Server. */
    fun move(oldProfile: String, newProfile: String) {
        val from = prefixOf(oldProfile)
        val to = prefixOf(newProfile)
        if (from == to) return
        for (n in runCatching { io.names() }.getOrDefault(emptyList())) {
            if (!n.startsWith(from)) continue
            val text = runCatching { io.read(n) }.getOrNull()
            val target = to + n.removePrefix(from)
            runCatching { io.remove(target) }
            if (text != null) runCatching { io.write(target, text) }
            runCatching { io.remove(n) }
        }
        key?.takeIf { it.profile == oldProfile }?.let { key = Key(newProfile, it.seerr, nameOf(newProfile, it.seerr)) }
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
        val s = store ?: return
        if (!s.markRead(id, read)) return
        if (read) withdraw(listOf(id))
        changed()
    }

    fun markAllRead() {
        val ids = store?.markAllRead().orEmpty()
        if (ids.isEmpty()) return
        withdraw(ids)
        changed()
    }

    fun remove(id: String) {
        val s = store ?: return
        if (!s.remove(id)) return
        withdraw(listOf(id))
        changed()
    }

    fun removeAll() {
        val ids = store?.removeAll().orEmpty()
        if (ids.isEmpty()) return
        withdraw(ids)
        changed()
    }
}

/** Der Seerr-Client als Quelle des Abgleichs. */
fun SeerrClient.notificationSource(): NotificationCenter.Source = object : NotificationCenter.Source {
    override suspend fun requests(userId: Int?, take: Int) = requestPage(userId, 0, take).requests
    override suspend fun media(mediaType: String, tmdbId: Int) = this@notificationSource.media(mediaType, tmdbId)
}
