package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

// Top 10 Filme und Top 10 Serien: welche Titel der EIGENEN Mediathek gerade im Trend liegen. Port von src/shared/rankings.js (Vorlage: Rankings.swift,
// TopTenRow.swift, TopTenAura.swift der Apple-App) mit den Faellen aus test/rankings.test.js. Die Rangfolge kommt von Seerr (/discover/trending mit
// Art und Zeitraum), gezeigt wird nur, was es in der Mediathek gibt und was das Profil sehen darf, in der Reihenfolge der Trends, hoechstens zehn,
// ohne Ersatzinhalte. Ohne Seerr keine Reihen.

object Rankings {
    const val LIMIT = 10
    const val MAX_PAGES = 5
    const val LIFETIME_MS = 30 * 60 * 1000L

    enum class Kind(val itemType: String, val mediaType: String, val row: String) {
        MOVIES("Movie", "movie", HomeRows.TOP_MOVIES), SERIES("Series", "tv", HomeRows.TOP_SERIES)
    }

    data class Entry(val tmdbId: Int, val kind: Kind, val title: String)
    data class Page(val titles: List<Entry>, val honored: Boolean?, val more: Boolean)
    /** complete: false, wenn eine spaetere Seite der Trends ausblieb; die Liste ist dann kuerzer, als sie sein koennte. */
    data class Result(
        val window: String, val movies: List<BaseItem>, val series: List<BaseItem>, val honors: Boolean, val loadedAt: Long = 0, val complete: Boolean = true,
    )

    fun normWindow(w: String?): String = if (w == "day") "day" else "week"
    fun windows(honors: Boolean?): List<String> = if (honors == false) listOf("day") else listOf("day", "week")

    /** Die Eintraege der Mediathek zu einer Trendliste, in deren Reihenfolge: hoechstens `limit`, jeder Titel und jeder Eintrag nur einmal. */
    fun match(ranking: List<Entry?>?, kind: Kind, index: Map<Int, String>, limit: Int = LIMIT): List<String> {
        val seenTitles = mutableSetOf<Int>()
        val seenItems = mutableSetOf<String>()
        val out = mutableListOf<String>()
        for (e in ranking.orEmpty()) {
            if (e == null || e.kind != kind || !seenTitles.add(e.tmdbId)) continue
            val item = index[e.tmdbId] ?: continue
            if (!seenItems.add(item)) continue
            out += item
            if (out.size == limit) break
        }
        return out
    }

    fun cacheKey(server: String, user: String, seerrAddress: String, window: String) = listOf(server, user, "seerr", seerrAddress, normWindow(window)).joinToString("|")

    /**
     * Eine Seite der Trends. honored: der Server hat Art und Zeitraum befolgt (die Seite enthaelt nur die verlangte Art); null bei einer leeren Seite
     * (sie sagt nichts darueber).
     */
    fun parsePage(answer: JsonObject?, kind: Kind, page: Int = 1): Page {
        val raw = (answer?.get("results") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun JsonObject.id() = (this["id"] as? JsonPrimitive)?.takeIf { !it.isString }?.let { p -> p.intOrNull?.takeIf { p.doubleOrNull == it.toDouble() } }
        val typed = raw.filter { it.s("mediaType") != null && it.id() != null }
        val media = typed.filter { it.s("mediaType") == "movie" || it.s("mediaType") == "tv" }
        val honored = if (typed.isEmpty()) null else media.isNotEmpty() && media.all { it.s("mediaType") == kind.mediaType } && typed.size == media.size
        val titles = media.filter { it.s("mediaType") == kind.mediaType }.map { Entry(it.id()!!, kind, (if (it.s("mediaType") == "movie") it.s("title") else it.s("name")).orEmpty()) }
        val total = (answer?.get("totalPages") as? JsonPrimitive)?.doubleOrNull
        return Page(titles, honored, page < (total?.takeIf { it.isFinite() }?.toInt() ?: 1))
    }

    /**
     * Laedt beide Reihen nebeneinander: je Art die erste Seite der Trends und das Verzeichnis der Mediathek zugleich, weitere Seiten nur, solange keine zehn
     * Treffer da sind. Befolgt Seerr Art und Zeitraum nicht (aelteres Seerr), sind es die Trends von heute. Scheitert die erste Seite oder das
     * Verzeichnis, scheitert das Laden (kein Ersatz); nach einer spaeteren bleibt es bei den Treffern davor (`Result.complete`).
     */
    suspend fun load(
        index: suspend (Kind) -> Map<Int, String>, rankingPage: suspend (Kind, String, Int) -> Page, items: suspend (List<String>) -> List<BaseItem>, window: String,
    ): Result = coroutineScope {
        val w = normWindow(window)
        var complete = true
        suspend fun list(kind: Kind): Pair<List<BaseItem>, Boolean?> = coroutineScope {
            val indexRun = async { index(kind) }
            val first = rankingPage(kind, w, 1)
            var ranking = first.titles
            var more = first.more
            val idx = indexRun.await()
            if (idx.isEmpty()) return@coroutineScope emptyList<BaseItem>() to first.honored
            var page = 2
            while (match(ranking, kind, idx).size < LIMIT && page <= MAX_PAGES && more) {
                val next = try { rankingPage(kind, w, page) } catch (e: CancellationException) { throw e } catch (_: Exception) { complete = false; break }
                if (next.titles.isEmpty()) break
                ranking = ranking + next.titles
                more = next.more
                page++
            }
            items(match(ranking, kind, idx)) to first.honored
        }
        val m = async { list(Kind.MOVIES) }
        val s = async { list(Kind.SERIES) }
        val (movies, mh) = m.await()
        val (series, sh) = s.await()
        val honors = mh != false && sh != false
        Result(if (honors) w else "day", movies, series, honors, complete = complete)
    }

    // ---------- Die zuletzt geladene Rangfolge in der Ablage (Apple 145.22; wie createStore mit `io` unter Windows) ----------

    /**
     * Schluessel der Top 10 dieser Verbindung. Server und Seerr heissen darin nach ihrer ersten Adresse (`origin`, wie unter Windows): ein Wechsel auf die
     * zweite Adresse, derselbe Dienst, behaelt die Rangfolge, auch die in der Ablage.
     */
    fun keyFor(client: JellyfinClient, seerrOrigin: String, window: String) = cacheKey(client.origin, client.userId.orEmpty(), seerrOrigin, window)

    /** Die Rangfolge dieses Profils aus dem Zwischenspeicher, sonst aus der Trendliste von Seerr und der Mediathek (Startseite und "Startseite anpassen"). */
    suspend fun of(store: Store, client: JellyfinClient, seerr: SeerrClient, window: String, force: Boolean = false): Result? =
        store.get(keyFor(client, seerr.origin, window), force, full = {
            load(
                index = { kind -> client.tmdbIndex(kind.itemType) },
                rankingPage = { kind, w, page -> parsePage(seerr.trendingPage(kind.mediaType, w, page), kind, page) },
                items = { client.itemsInOrder(it) }, window = window,
            )
        }, items = { client.itemsInOrder(it) })

    /**
     * Ablage der zuletzt geladenen Rangfolge: ein Platz (Datei im Ordner der App; Tests im Speicher). `Store` benutzt sie nie auf dem Hauptthread. Ebenso
     * liegt "Meine Anfragen" (`MyRequests`).
     */
    interface Slot {
        fun read(): String?
        fun write(text: String)
        fun remove()
    }

    class MemorySlot(var text: String? = null) : Slot {
        var writes = 0
            private set
        override fun read() = text
        override fun write(text: String) { this.text = text; writes++ }
        override fun remove() { text = null }
    }

    /**
     * Der Platz als Datei (top10.json im Ordner der App: Eintraege der Mediathek, keine Adresse, keine Zugangsdaten). Geschrieben wird ganz oder gar
     * nicht (erst daneben, dann umbenannt), derselbe Text nicht noch einmal; gelesen wird die Datei nur einmal.
     */
    class FileSlot(private val file: File) : Slot {
        private var loaded = false
        private var known: String? = null
        private val draft get() = File(file.path + ".tmp")

        @Synchronized override fun read(): String? {
            if (!loaded) { known = runCatching { file.readText() }.getOrNull(); loaded = true }
            return known
        }

        @Synchronized override fun write(text: String) {
            if (loaded && text == known) return
            file.parentFile?.mkdirs()
            draft.writeText(text)
            // Ueber eine vorhandene Datei benennt nicht jedes Dateisystem um
            if (!draft.renameTo(file)) { file.delete(); check(draft.renameTo(file)) { "${file.name} laesst sich nicht schreiben" } }
            known = text
            loaded = true
        }

        @Synchronized override fun remove() {
            file.delete()
            draft.delete()
            known = null
            loaded = true
        }
    }

    private const val SAVED_VERSION = 1
    private val ITEM_ID = Regex("^[0-9a-fA-F-]{8,40}$")

    @Serializable
    private data class Saved(
        val v: Int = 0, val key: String = "", val window: String = "week", val honors: Boolean = true, val loadedAt: Long = 0,
        val movies: List<BaseItem> = emptyList(), val series: List<BaseItem> = emptyList(),
    )

    /** In der Ablage steht statt des Schluessels seine Kurzkennung: keine Adresse, keine Kennung des Kontos. */
    private fun savedId(key: String) = Notifications.shortHash(key)

    private fun savedText(key: String, e: Result) =
        JellyJson.encodeToString(Saved.serializer(), Saved(SAVED_VERSION, savedId(key), e.window, e.honors, e.loadedAt, e.movies, e.series))

    /**
     * Die gemerkte Rangfolge aus dem Text der Ablage: nur, wenn sie zu diesem Schluessel gehoert und lesbar ist; je Reihe hoechstens LIMIT Eintraege mit
     * gueltiger Kennung. Sonst null.
     */
    fun parseSaved(text: String, key: String): Result? {
        val s = runCatching { JellyJson.decodeFromString(Saved.serializer(), text) }.getOrNull() ?: return null
        if (s.v != SAVED_VERSION || s.key != savedId(key) || s.loadedAt <= 0) return null
        fun list(l: List<BaseItem>) = l.filter { ITEM_ID.matches(it.id) }.take(LIMIT)
        return Result(normWindow(s.window), list(s.movies), list(s.series), s.honors, s.loadedAt)
    }

    /**
     * Zwischenspeicher der Rangfolge: je Server, Profil, Seerr und Zeitraum (`cacheKey`). Ein anderer Schluessel verwirft das Vorige sofort, eine spaeter
     * eintreffende Antwort fuer den alten zaehlt nicht. Innerhalb von LIFETIME_MS kommt die Rangfolge aus dem Speicher, die Eintraege selbst werden frisch
     * geholt; scheitert ein Laden, bleibt eine schon geladene Liste stehen. Eine unvollstaendige (`Result.complete`) ersetzt keine vollstaendige, gilt nicht
     * als frisch und kommt nicht in die Ablage. Gleichzeitige Wuensche teilen sich ein Laden.
     *
     * Mit `io` ueberdauert die zuletzt geladene Rangfolge das Ende der App (ein Platz): nach dem Start steht sie sofort da (`remembered`) und gilt wie jede
     * gemerkte. Einer fuer die ganze App (`AppModel.rankings`, wie im Backend der Windows-App): so leert Abmelden Speicher und Ablage zugleich, und eine
     * Antwort, die danach noch eintrifft, wird nicht mehr gemerkt.
     */
    class Store(private val io: Slot? = null, private val now: () -> Long = System::currentTimeMillis) {
        private val lock = Mutex()
        private var key: String? = null
        private var epoch = 0
        private var entry: Result? = null
        private var running: Deferred<Result?>? = null
        var failure: String? = null
            private set

        class Stale : Exception("Die Rangliste gehoert zu einem vorigen Profil")

        /** Unter `lock`: ein anderer Schluessel verwirft das Vorige; fuer den neuen gilt, was die Ablage von ihm weiss. */
        private suspend fun switchTo(k: String?) {
            if (k == key) return
            key = k; epoch++; entry = null; failure = null; running = null
            // Schluessel und Liste gehoeren zusammen, auch wenn der Aufrufer waehrend des Lesens geht: bis 1.2.127 blieb dann die Liste des vorigen
            // Profils unter dem neuen Schluessel stehen
            if (k != null && io != null) withContext(NonCancellable) {
                entry = withContext(Dispatchers.IO) { runCatching { io.read() }.getOrNull()?.let { parseSaved(it, k) } }
            }
        }

        /** Unter `lock`. Scheitert das Schreiben, bleibt die Rangfolge im Speicher gueltig; das naechste Laden schreibt wieder. */
        private suspend fun save(k: String, e: Result) {
            val slot = io ?: return
            withContext(Dispatchers.IO) { runCatching { slot.write(savedText(k, e)) } }
        }

        /**
         * Die gemerkte Rangfolge dieses Schluessels, ohne zu laden: nach dem Start der App die aus der Ablage. Die Startseite baut die Reihen damit sofort
         * auf und holt den frischen Stand mit `get` nach.
         */
        suspend fun remembered(k: String?): Result? = lock.withLock {
            if (k == null) return@withLock null
            switchTo(k)
            entry
        }

        /** null-Schluessel: keine Quelle (ohne Seerr), der Stand im Speicher ist vergessen; Ergebnis null. */
        suspend fun get(k: String?, force: Boolean = false, full: suspend () -> Result, items: suspend (List<String>) -> List<BaseItem>): Result? {
            val (run, mine) = lock.withLock {
                switchTo(k)
                if (k == null) return null
                running?.takeIf { it.isActive }?.let { return@withLock it to epoch }
                // Eine Rangfolge aus der Zukunft (Uhr verstellt) gilt nicht als frisch
                val cached = entry?.takeIf { !force && it.complete && now() - it.loadedAt in 0 until LIFETIME_MS }
                val mine = epoch
                // Das Laden gehoert keinem Aufrufer und traegt sein Ergebnis selbst ein. Bis 1.2.128 gehoerte es dem ersten: ging der ("Startseite anpassen"
                // gleich wieder verlassen), brach es fuer alle ab, die mit ihm warteten
                CoroutineScope(currentCoroutineContext().minusKey(Job)).async {
                    try {
                        val loaded = if (cached != null) cached.copy(movies = items(cached.movies.map { it.id }), series = items(cached.series.map { it.id }))
                        else full().copy(loadedAt = now())
                        settle(k, mine, loaded)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lock.withLock { if (mine == epoch) failure = e.message ?: e.javaClass.simpleName }
                        throw e
                    }
                }.also { running = it } to mine
            }
            return try {
                run.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lock.withLock { if (mine != epoch) throw Stale() else entry ?: throw e }
            }
        }

        /** Traegt eine geladene Rangfolge ein; Ergebnis: die, die jetzt gilt. */
        private suspend fun settle(k: String, mine: Int, loaded: Result): Result = lock.withLock {
            if (mine != epoch) throw Stale()
            val result = if (loaded.complete) loaded else entry?.takeIf { it.complete } ?: loaded
            entry = result
            failure = null
            if (loaded.complete) save(k, result)
            result
        }

        val current: Result? get() = entry

        /** Vergisst den Stand im Speicher; die Ablage bleibt. */
        suspend fun reset() = lock.withLock { drop() }

        /** Vergisst auch die Ablage (abgemeldet, Seerr getrennt): eine Antwort, die danach noch eintrifft, zaehlt nicht und wird nicht gemerkt. */
        suspend fun forget() {
            lock.withLock {
                drop()
                if (io != null) withContext(Dispatchers.IO) { runCatching { io.remove() } }
            }
        }

        /**
         * Die Ablage bleibt nur, wenn sie zu einem dieser Schluessel gehoert (ein Profil wurde entfernt: von ihm bleibt nichts liegen). Der Stand im
         * Speicher gehoert dem aktiven Profil und bleibt.
         */
        suspend fun keepOnly(keys: List<String>) {
            val slot = io ?: return
            lock.withLock {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val text = slot.read()
                        if (text != null && keys.none { parseSaved(text, it) != null }) slot.remove()
                    }
                }
            }
        }

        private fun drop() { key = null; epoch++; entry = null; failure = null; running = null }
    }

    // ---------- Masse der Karten (Apple: TopTenMetrics) ----------

    data class Metrics(val posterW: Int, val posterH: Int, val size: Int, val overlap: Int) {
        fun numeralWidth(rank: Int) = (size * (if (rank >= 10) 0.74 else 0.43)).roundToInt()
        fun cardWidth(rank: Int) = numeralWidth(rank) - overlap + posterW
        val rim: Double get() = size * 0.01
        val glowRadius: Double get() = size * 0.022
        val bloomRadius: Double get() = size * 0.06
        val bleed: Int get() = ceil(bloomRadius * 2.5).toInt()
        val haloLift: Double get() = size * 0.35
    }

    /**
     * Plakat so gross wie in den uebrigen Reihen (Wunsch des Nutzers vom 5.12.2026, W3: "normal grosse Poster"; Apple nimmt 1,12 x), Ziffer 1,2 x
     * Plakathoehe; das Plakat schiebt sich um 13 % der Schriftgroesse ueber sie.
     */
    fun metrics(baseWidth: Int): Metrics {
        val posterW = baseWidth
        val posterH = (posterW * 1.5).roundToInt()
        val size = (posterH * 1.2).roundToInt()
        return Metrics(posterW, posterH, size, (size * 0.13).roundToInt())
    }

    // ---------- Texte ----------

    private fun en(lang: String?) = UiLanguage.english(lang)
    private fun phrase(window: String?, lang: String?) = if (normWindow(window) == "day") (if (en(lang)) "today" else "heute") else (if (en(lang)) "this week" else "diese Woche")

    /** "Im Trend diese Woche · aus deiner Mediathek · Quelle Seerr". */
    fun caption(window: String?, lang: String? = null) =
        if (en(lang)) "Trending ${phrase(window, lang)} · from your library · via Seerr" else "Im Trend ${phrase(window, lang)} · aus deiner Mediathek · Quelle Seerr"

    fun windowTitle(window: String?, lang: String? = null) = if (normWindow(window) == "day") (if (en(lang)) "Today" else "Heute") else (if (en(lang)) "This week" else "Diese Woche")

    /** "Seerr · diese Woche · 10 Filme, 4 Serien": was die Reihen gerade zeigen. */
    fun currentLine(connected: Boolean, result: Result?, loading: Boolean, failure: String?, lang: String? = null): String {
        val e = en(lang)
        if (!connected) return if (e) "Seerr isn’t connected" else "Seerr ist nicht verbunden"
        if (result != null) {
            val m = result.movies.size
            val s = result.series.size
            val mw = if (e) (if (m == 1) "movie" else "movies") else (if (m == 1) "Film" else "Filme")
            val sw = if (e) (if (s == 1) "TV show" else "TV shows") else (if (s == 1) "Serie" else "Serien")
            return "Seerr · ${phrase(result.window, lang)} · $m $mw, $s $sw"
        }
        if (loading) return if (e) "Seerr · loading…" else "Seerr · wird geladen …"
        if (failure != null) return if (e) "Seerr · unreachable" else "Seerr · nicht erreichbar"
        return "Seerr"
    }

    fun footer(connected: Boolean, honors: Boolean?, lang: String? = null): String {
        val e = en(lang)
        var text = if (e) "The “Top 10 movies” and “Top 10 TV shows” rows show which titles in your library are trending right now: the ranking comes from Seerr, and only titles you have and your profile is allowed to see are shown."
        else "Die Reihen „Top 10 Filme“ und „Top 10 Serien“ zeigen, welche Titel deiner Mediathek gerade im Trend liegen: die Rangfolge kommt von Seerr, gezeigt wird nur, was es bei dir gibt und was dein Profil sehen darf."
        if (!connected) text += if (e) " Without Seerr, the rows stay off." else " Ohne Seerr bleiben die Reihen aus."
        if (connected && honors == false) text += if (e) " This Seerr server only provides today’s trends." else " Dieser Seerr-Server liefert nur die Trends von heute."
        return text + if (e) " Playback statistics from your own server aren’t an option: Jellyfin doesn’t provide them without an additional plugin and administrator rights."
        else " Wiedergabestatistiken des eigenen Servers stehen nicht zur Wahl: Jellyfin gibt sie ohne Zusatz-Plugin und Administratorrechte nicht heraus."
    }

    /** "2024 · Science-Fiction": Jahr und erstes Genre unter dem Titel einer Karte, soweit vorhanden. */
    fun detailLine(item: BaseItem?): String = listOfNotNull(item?.productionYear?.toString(), item?.genres?.firstOrNull()).joinToString(" · ")

    // ---------- Farbe von Rand und Schein (Apple: NumeralAura) ----------

    /** Eine Glow-Farbe als Linienfarbe: in Schritten auf Weiss zu, bis die Helligkeit fuer 4,5:1 zum hellsten Seitengrund reicht. */
    fun outlineTone(rgb: Int): Int {
        for (step in 0..20) {
            val t = Accent.mix(rgb, 0xffffff, step / 20.0)
            if (Accent.luminance(t) >= 0.21) return t
        }
        return 0xffffff
    }

    /** Die zwei Farben eines harmonischen Verlaufs: Nachbarn im Farbkreis (+28 und -34 Grad); fast farblose Farben von heller zur gewaehlten. */
    fun gradientPair(rgb: Int): Pair<Int, Int> {
        val r = Accent.r(rgb) / 255.0
        val g = Accent.g(rgb) / 255.0
        val b = Accent.b(rgb) / 255.0
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val span = high - low
        val saturation = if (high == 0.0) 0.0 else span / high
        if (saturation < 0.18 || span <= 0) return Accent.rgb(Accent.r(rgb) + (255 - Accent.r(rgb)) * 3 / 10, Accent.g(rgb) + (255 - Accent.g(rgb)) * 3 / 10,
            Accent.b(rgb) + (255 - Accent.b(rgb)) * 3 / 10) to rgb
        var hue = when (high) { r -> ((g - b) / span).mod(6.0); g -> (b - r) / span + 2; else -> (r - g) / span + 4 } * 60
        fun color(degrees: Double): Int {
            val h = ((degrees % 360) + 360) % 360 / 60
            val c = high * saturation
            val x = c * (1 - kotlin.math.abs(h % 2 - 1))
            val m = high - c
            val (r1, g1, b1) = when (h.toInt()) { 0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x); 3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x) }
            return Accent.rgb(((r1 + m) * 255).roundToInt(), ((g1 + m) * 255).roundToInt(), ((b1 + m) * 255).roundToInt())
        }
        if (hue < 0) hue += 360
        return color(hue + 28) to color(hue - 34)
    }

    /** Farben einer Rangziffer: Verlauf des Randes und des Lichtscheins aus der Glow-Farbe (zweite Farbe bei einem gewaehlten Verlauf). */
    /** Rand (zwei Farben), Lichtschein (zwei Farben); `glow`: Staerke von Schein und Lichtschein (0..1), `rim`: Deckkraft des Randes. */
    data class Aura(val tone: Int, val toneEnd: Int, val haloTone: Int, val haloToneEnd: Int, val glow: Float = 1f, val rim: Float = 1f)

    fun aura(first: Int, second: Int? = null): Aura {
        val (a, b) = if (second != null) first to second else gradientPair(first)
        val t = outlineTone(a)
        val te = outlineTone(b)
        return Aura(t, te, Accent.mix(a, t, 0.5), Accent.mix(b, te, 0.5))
    }

    /** Ohne Ambient Glow (0 %): die dunkle Ziffer mit einem ruhigen, farblosen Rand, ohne Schein (NUMERAL_PLAIN in glow.js). */
    val PLAIN = Aura(0x78788a, 0x78788a, 0x78788a, 0x78788a, glow = 0f, rim = 0.7f)

    /** Aus der Glow-Einstellung des Bereichs ("Top 10 Filme": Filme, "Top 10 Serien": Serien); Schein und Lichtschein wachsen mit der Wurzel der Intensitaet. */
    fun auraFor(style: Glow.Style): Aura =
        if (!style.enabled) PLAIN else aura(style.rgb, style.rgb2).copy(glow = Math.sqrt(style.intensity.coerceIn(0, 100) / 100.0).toFloat())
}
