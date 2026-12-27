package dev.jellycloud.player.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// Neuerungen der App unter Mitteilungen (Plan-Apple-B115 N4; Vorlage Apple Build 115.10: Core/AppNews.swift, NotificationCenterModel und
// Notizen/konzept-neuerungen-build-115.md; Windows: src/shared/app-news.js). Wer die App nach einem Update oeffnet, erfaehrt, was neu ist, und findet die
// Stelle: je Neuerung ein Eintrag unter Mitteilungen (auch ohne Seerr), einmal je Profil und Update eine Kapsel "Neu: …" (nicht auf dem Fernseher). Die
// Neuerungen liegen fest in der App (kein Server, kein Abruf); jedes Profil merkt sich, bis zu welcher Version es sie bekommen hat. Hier: Liste, Regeln
// und Speicher je Profil, ohne Oberflaeche; zusammengefuehrt mit den Mitteilungen zu Seerr in `NotificationCenter`. Texte und Symbole: `ui/notifications`.

object AppNews {
    /** Wo eine Neuerung gilt: Handy und Tablet, Android TV. */
    enum class Platform { PHONE, TV }

    /** Wohin ein Tippen auf eine Neuerung fuehrt: an ihre Stelle in der App. Nie startet dabei etwas. */
    enum class Target { PROFILE_EDITOR, MOVIES, LIBRARIES_SETTINGS }

    /** Eine Neuerung: Kennung (immer mit "news-" vorn, wie in der Apple-App), seit welcher Version, wo sie gilt und wohin sie fuehrt. */
    data class Item(val id: String, val since: Long, val platforms: Set<Platform>, val target: Target?)

    /** Version als Zahl zum Vergleichen ("1.2.63" -> 1002063, wie die Windows-App); null, wenn sie sich nicht lesen laesst. */
    fun versionCode(v: String?): Long? {
        val m = Regex("^(\\d{1,4})\\.(\\d{1,3})\\.(\\d{1,3})(?:$|[-+])").find(v?.trim() ?: return null) ?: return null
        val (a, b, c) = m.destructured
        return a.toLong() * 1_000_000 + b.toLong() * 1_000 + c.toLong()
    }

    /** Die erste Version mit Neuerungen. Profile, die schon vorher gespeichert waren, gelten als "bis zur Version davor gesehen". */
    val FIRST: Long = versionCode("1.2.63")!!

    private val ALL = setOf(Platform.PHONE, Platform.TV)

    /** Kurzbefehle am App-Symbol (N5, Apple 115.1): nur Handy und Tablet ab Android 7.1, ohne Ziel (sie stehen am Symbol, nicht in der App). */
    const val SHORTCUTS = "news-115-kurzbefehle"

    /** Uebertragen auf ein Geraet mit Google Cast: nicht auf dem Fernseher, und nur, wo es Google Cast gibt. Ohne Ziel (das Symbol steht auf jeder Seite). */
    const val GOOGLE_CAST = "news-133-chromecast"

    /** Alle Neuerungen, in ihrer Rangfolge (die erste nennt die Kapsel). Nur, was ein Nutzer selbst tun oder sehen kann, keine Fehlerkorrekturen. */
    val catalog: List<Item> = listOf(
        Item(GOOGLE_CAST, versionCode("1.2.134")!!, setOf(Platform.PHONE), null),
        Item("news-115-zwei-adressen", FIRST, ALL, Target.PROFILE_EDITOR),
        Item("news-115-buchstaben", FIRST, ALL, Target.MOVIES),
        Item("news-115-filter-merken", FIRST, ALL, Target.LIBRARIES_SETTINGS),
        Item(SHORTCUTS, versionCode("1.2.64")!!, setOf(Platform.PHONE), null),
    )

    /** Eine Neuerung der App ("news-…"), keine Mitteilung zu Seerr ("seerr-…"). */
    fun isNews(id: String): Boolean = id.startsWith("news-")

    /** Die Neuerungen, die nach dem gesehenen Stand bis zu dieser Version kamen und auf der Plattform gelten, in ihrer Rangfolge. */
    fun due(seenThrough: Long, upTo: Long, platform: Platform, catalog: List<Item> = this.catalog): List<Item> =
        catalog.filter { it.since > seenThrough && it.since <= upTo && platform in it.platforms }

    /** So viele entfernte Kennungen werden gemerkt (sie kommen nicht wieder). */
    const val REMOVED_LIMIT = 100

    /** Ein Eintrag eines Profils: welche Neuerung, wann geliefert (ms), gelesen oder nicht. */
    data class Entry(val id: String, val date: Long, val read: Boolean)

    /**
     * Die Neuerungen eines Profils (AppNewsStore der Apple-App): bis zu welcher Version es sie bekommen hat (null: noch nie, ein neues Profil), seine
     * Eintraege in der Reihenfolge der Lieferung, die Kennungen der letzten Lieferung, fuer die die Kapsel noch aussteht, und entfernte Kennungen. Je Feld
     * tolerant gelesen. Aendernde Aufrufe liefern, ob sich etwas geaendert hat.
     */
    class Store(text: String? = null) {
        var seenThrough: Long? = null
            private set
        var entries: List<Entry> = emptyList()
            private set
        var announce: List<String> = emptyList()
            private set
        private var removed: List<String> = emptyList()

        init {
            val raw = text?.let { runCatching { JellyJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
            if (raw != null) {
                seenThrough = (raw["seenThrough"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }
                val seen = HashSet<String>()
                entries = (raw["entries"] as? JsonArray).orEmpty().mapNotNull(::readEntry).filter { seen.add(it.id) }
                announce = strings(raw["announce"])
                removed = strings(raw["removed"]).takeLast(REMOVED_LIMIT)
            }
        }

        /**
         * Nimmt die faelligen Neuerungen auf (ungelesen, mit der Zeit `now`) und liefert die neuen. Ein Profil ohne gesehenen Stand ist neu: es bekommt
         * keine, nur den Stand der App. Was schon da ist oder entfernt wurde, kommt nicht dazu. Ohne lesbare Version bleibt alles, wie es ist.
         */
        fun deliver(build: Long?, platform: Platform, now: Long, catalog: List<Item> = AppNews.catalog): List<Item> {
            if (build == null) return emptyList()
            val seen = seenThrough ?: run { seenThrough = build; return emptyList() }
            val known = HashSet<String>().apply { entries.forEach { add(it.id) }; addAll(removed) }
            val fresh = due(seen, build, platform, catalog).filter { it.id !in known }
            seenThrough = maxOf(seen, build)
            if (fresh.isNotEmpty()) {
                entries = entries + fresh.map { Entry(it.id, now, false) }
                announce = fresh.map { it.id }
            }
            return fresh
        }

        /** Erster Start einer Version mit Neuerungen: ein schon gespeichertes Profil ohne Stand kommt von einer aelteren Version. */
        fun prepare(seen: Long = FIRST - 1): Boolean {
            if (seenThrough != null) return false
            seenThrough = seen
            return true
        }

        fun markRead(id: String, read: Boolean = true): Boolean {
            val i = entries.indexOfFirst { it.id == id }
            if (i < 0) return false
            val changed = entries[i].read != read
            if (changed) entries = entries.toMutableList().also { it[i] = it[i].copy(read = read) }
            val dropped = read && id in announce
            if (dropped) announce = announce - id
            return changed || dropped
        }

        fun markAllRead(): Boolean {
            val changed = entries.any { !it.read } || announce.isNotEmpty()
            entries = entries.map { it.copy(read = true) }
            announce = emptyList()
            return changed
        }

        fun remove(id: String): Boolean {
            if (entries.none { it.id == id }) return false
            entries = entries.filter { it.id != id }
            announce = announce - id
            removed = (removed + id).takeLast(REMOVED_LIMIT)
            return true
        }

        fun removeAll(): Boolean {
            if (entries.isEmpty() && announce.isEmpty()) return false
            removed = (removed + entries.map { it.id }).takeLast(REMOVED_LIMIT)
            entries = emptyList()
            announce = emptyList()
            return true
        }

        /** Die Kapsel ist erschienen: sie kommt fuer diese Lieferung nicht wieder (auch nicht nach einem Neustart). */
        fun announced(): Boolean {
            if (announce.isEmpty()) return false
            announce = emptyList()
            return true
        }

        fun serialize(): String = buildJsonObject {
            val s = seenThrough
            if (s == null) put("seenThrough", JsonNull) else put("seenThrough", s)
            putJsonArray("entries") { entries.forEach { e -> add(buildJsonObject { put("id", e.id); put("date", e.date); put("read", e.read) }) } }
            putJsonArray("announce") { announce.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("removed") { removed.forEach { add(JsonPrimitive(it)) } }
        }.toString()

        private fun readEntry(x: JsonElement?): Entry? {
            val o = x as? JsonObject ?: return null
            val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(::isNews)?.take(120) ?: return null
            val date = (o["date"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
            return Entry(id, date, (o["read"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true)
        }

        private fun strings(x: JsonElement?): List<String> =
            (x as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> s.isNotEmpty() }?.take(120) }

        private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
    }

    /**
     * Was die Kapsel nennt: aus der letzten Lieferung, was davon noch ungelesen ist und die App noch kennt, in der Rangfolge der Liste (Kennungen). Die
     * Oberflaeche schreibt daraus "Neu: <erste> · +N".
     */
    fun pendingAnnouncement(store: Store?, catalog: List<Item> = this.catalog): List<String> {
        store ?: return emptyList()
        val pending = store.announce.toSet()
        val unread = store.entries.filter { !it.read }.map { it.id }.toSet()
        return catalog.filter { it.id in pending && it.id in unread }.map { it.id }
    }

    fun byId(id: String, catalog: List<Item> = this.catalog): Item? = catalog.firstOrNull { it.id == id }

    /**
     * Steht der Hinweis "Verbunden über …" noch aus (Apple BottomCapsule.addressPending)? Er ist bereitgestellt, oder die Verbindungspruefung von Start
     * oder Profilwechsel laeuft noch fuer ein Profil mit zweiter Adresse (nur fuer ein solches gibt es ihn). Ein Profil ohne zweite Adresse wartet auf nichts.
     */
    fun addressPending(notice: Boolean, checkRunning: Boolean, alternate: Boolean): Boolean = notice || (checkRunning && alternate)

    enum class Step { WAIT, SHOW }

    /**
     * Was mit der Kapsel "Neu: …" geschieht (Apple BottomCapsule.newsNotice). Sie erscheint einmal je Profil und Update und entfaellt nicht, bevor sie
     * erschienen ist (eine Neuerung gilt nicht nur dem Moment): sie wartet auf das Ende der Startanimation, auf einen anderen Hinweis, auf "Verbunden
     * über …" (der zuerst kommt), auf die aufgeklappte Karte "Auf diesem Gerät fortsetzen" (`cardOpen`; der zugeklappten Kapsel geht sie vor) und auf den
     * geschlossenen Player. Geht er auf, waehrend sie steht, weicht sie; die Neuerungen bleiben ungelesen mit Punkt.
     */
    fun capsuleStep(splash: Boolean, otherNotice: Boolean, addressPending: Boolean, cardOpen: Boolean, playing: Boolean): Step =
        if (splash || otherNotice || addressPending || cardOpen || playing) Step.WAIT else Step.SHOW
}
