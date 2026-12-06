package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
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
    data class Result(val window: String, val movies: List<BaseItem>, val series: List<BaseItem>, val honors: Boolean, val loadedAt: Long = 0)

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
     * Verzeichnis, scheitert das Laden (kein Ersatz).
     */
    suspend fun load(
        index: suspend (Kind) -> Map<Int, String>, rankingPage: suspend (Kind, String, Int) -> Page, items: suspend (List<String>) -> List<BaseItem>, window: String,
    ): Result = coroutineScope {
        val w = normWindow(window)
        suspend fun list(kind: Kind): Pair<List<BaseItem>, Boolean?> = coroutineScope {
            val indexRun = async { index(kind) }
            val first = rankingPage(kind, w, 1)
            var ranking = first.titles
            var more = first.more
            val idx = indexRun.await()
            if (idx.isEmpty()) return@coroutineScope emptyList<BaseItem>() to first.honored
            var page = 2
            while (match(ranking, kind, idx).size < LIMIT && page <= MAX_PAGES && more) {
                val next = try { rankingPage(kind, w, page) } catch (e: CancellationException) { throw e } catch (_: Exception) { break }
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
        Result(if (honors) w else "day", movies, series, honors)
    }

    /**
     * Zwischenspeicher der Rangfolge: je Server, Profil, Seerr und Zeitraum (`cacheKey`). Ein anderer Schluessel verwirft das Vorige sofort, eine spaeter
     * eintreffende Antwort fuer den alten zaehlt nicht. Innerhalb von LIFETIME_MS kommt die Rangfolge aus dem Speicher, die Eintraege selbst werden frisch
     * geholt; scheitert ein Laden, bleibt eine schon geladene Liste stehen. Gleichzeitige Wuensche teilen sich ein Laden.
     */
    class Store(private val now: () -> Long = System::currentTimeMillis) {
        private val lock = Mutex()
        private var key: String? = null
        private var epoch = 0
        private var entry: Result? = null
        private var running: Deferred<Result?>? = null
        var failure: String? = null
            private set
        /** Befolgt das Seerr Art und Zeitraum? (letzte Antwort, fuer die Einstellungen) */
        var honorsSeen: Boolean? = null
            private set

        class Stale : Exception("Die Rangliste gehoert zu einem vorigen Profil")

        /** null-Schluessel: keine Quelle (ohne Seerr), alles vergessen; Ergebnis null. */
        // supervisorScope: ein gescheitertes Laden bricht nicht durch, die schon geladene Liste bleibt stehen
        suspend fun get(k: String?, force: Boolean = false, full: suspend () -> Result, items: suspend (List<String>) -> List<BaseItem>): Result? = supervisorScope {
            val (run, mine) = lock.withLock {
                if (k != key) { key = k; epoch++; entry = null; failure = null; running = null }
                if (k == null) return@supervisorScope null
                running?.takeIf { it.isActive }?.let { return@withLock it to epoch }
                val cached = entry?.takeIf { !force && now() - it.loadedAt < LIFETIME_MS }
                val mine = epoch
                async {
                    if (cached != null) cached.copy(movies = items(cached.movies.map { it.id }), series = items(cached.series.map { it.id }))
                    else full().copy(loadedAt = now())
                }.also { running = it } to mine
            }
            val result = try {
                run.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lock.withLock {
                    if (mine != epoch) throw Stale()
                    failure = e.message ?: e.javaClass.simpleName
                    return@supervisorScope entry ?: throw e
                }
            }
            lock.withLock {
                if (mine != epoch) throw Stale()
                entry = result
                failure = null
                result?.let { honorsSeen = it.honors }
                result
            }
        }

        val current: Result? get() = entry

        suspend fun reset() = lock.withLock { key = null; epoch++; entry = null; failure = null; running = null; honorsSeen = null }
    }

    // ---------- Masse der Karten (Apple: TopTenMetrics) ----------

    data class Metrics(val posterW: Int, val posterH: Int, val size: Int, val overlap: Int) {
        fun numeralWidth(rank: Int) = (size * (if (rank >= 10) 0.74 else 0.43)).roundToInt()
        fun cardWidth(rank: Int) = numeralWidth(rank) - overlap + posterW
        fun tracking(rank: Int) = if (rank >= 10) -size * 0.02 else 0.0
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
        if (en(lang)) "Trending ${phrase(window, lang)} · from your library · source Seerr" else "Im Trend ${phrase(window, lang)} · aus deiner Mediathek · Quelle Seerr"

    fun windowTitle(window: String?, lang: String? = null) = if (normWindow(window) == "day") (if (en(lang)) "Today" else "Heute") else (if (en(lang)) "This week" else "Diese Woche")

    /** "Seerr · diese Woche · 10 Filme, 4 Serien": was die Reihen gerade zeigen. */
    fun currentLine(connected: Boolean, result: Result?, loading: Boolean, failure: String?, lang: String? = null): String {
        val e = en(lang)
        if (!connected) return if (e) "Seerr is not connected" else "Seerr ist nicht verbunden"
        if (result != null) {
            val m = result.movies.size
            val s = result.series.size
            val mw = if (e) (if (m == 1) "movie" else "movies") else (if (m == 1) "Film" else "Filme")
            val sw = if (e) (if (s == 1) "show" else "shows") else (if (s == 1) "Serie" else "Serien")
            return "Seerr · ${phrase(result.window, lang)} · $m $mw, $s $sw"
        }
        if (loading) return if (e) "Seerr · loading …" else "Seerr · wird geladen …"
        if (failure != null) return if (e) "Seerr · unreachable" else "Seerr · nicht erreichbar"
        return "Seerr"
    }

    fun footer(connected: Boolean, honors: Boolean?, lang: String? = null): String {
        val e = en(lang)
        var text = if (e) "The rows “Top 10 movies” and “Top 10 TV shows” show which titles of your library are trending right now: the ranking comes from Seerr, and only what you have and what your profile may see is shown."
        else "Die Reihen „Top 10 Filme“ und „Top 10 Serien“ zeigen, welche Titel deiner Mediathek gerade im Trend liegen: die Rangfolge kommt von Seerr, gezeigt wird nur, was es bei dir gibt und was dein Profil sehen darf."
        if (!connected) text += if (e) " Without Seerr, the rows stay off." else " Ohne Seerr bleiben die Reihen aus."
        if (connected && honors == false) text += if (e) " This Seerr server only provides today’s trends." else " Dieser Seerr-Server liefert nur die Trends von heute."
        return text + if (e) " Playback statistics of your own server are not offered: Jellyfin does not provide them without an add-on plugin and administrator rights."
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
