package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.UiLanguage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MyRequests
import dev.jellycloud.player.core.QuickActions
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrOwner
import dev.jellycloud.player.core.SeerrRequest
import dev.jellycloud.player.core.SeerrResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

// Was die Startseite zeigt (Vorlage: HomeStore.swift der Apple-App): Reihen des Servers parallel geladen, geordnet nach den Wuenschen des Profils
// (`HomeRows`), Banner mit Neuem aus der Mediathek. Ein Laden waehrend eines Ladens wird gemerkt und laeuft gleich danach (der juengste Wunsch
// zaehlt). Einzelne gescheiterte Reihen bleiben aus; kommt keine einzige, ist das ein Fehler der Seite. Nur 401 wirft (Sitzung abgelaufen).

/** rankings: Zwischenspeicher der Top 10, remembered: "Meine Anfragen" vom letzten Mal; in der App die des Modells (`AppModel.rankings`, `myRequests`), mit Ablage. */
class HomeStore(private val rankings: Rankings.Store = Rankings.Store(), private val remembered: MyRequests = MyRequests()) {
    enum class Style { POSTER, THUMB, SEERR, TOP_TEN, REQUESTS }

    data class Row(
        val id: String,
        val title: String,
        val style: Style,
        val items: List<BaseItem> = emptyList(),
        val libraryId: String? = null,
        /** Name der Bibliothek (Titel der Seite, die der Titel der Reihe oeffnet). */
        val libraryName: String? = null,
        val libraryKind: String? = null,
        /** Seerr-Titel (Trend, Entdecken). */
        val seerr: List<SeerrResult> = emptyList(),
        /** Eigene Anfragen mit ihrem Titel. */
        val requests: List<Pair<SeerrRequest, SeerrResult?>> = emptyList(),
        /** Zeile unter dem Titel (Top 10: Quelle und Zeitraum). */
        val caption: String? = null,
        /**
         * Stand des Inhalts (Apple Build 115.5, `HomeStore.revised`): zaehlt weiter, sobald die Reihe andere Eintraege zeigt oder dieselben in anderer
         * Reihenfolge. Die Karten gehoeren zu diesem Stand (`HomeRowView`): ein anderer Stand ist ein neuer Inhalt, dessen Karten gemeinsam auftreten
         * und der vorn beginnt; derselbe Stand (neue Stelle, "gesehen", neues Bild) laesst die Karten stehen, wo sie sind.
         */
        val content: Int = 0,
    ) {
        /** Kennungen der Eintraege in ihrer Reihenfolge (Titel, Seerr-Titel, Anfragen; eine Reihe hat nur eine dieser Arten). */
        val entryIds: List<String> get() = items.map { it.id } + seerr.map { it.key } + requests.map { "anfrage-" + it.first.id }
    }

    data class Slide(val item: BaseItem, val label: String) {
        val id: String get() = "item-" + item.id
    }

    data class Library(val id: String, val name: String, val kind: String)

    /** Ein Eintrag der Liste der Startseite im Bild (`heldRow`): Kennung, Ober- und Unterkante ab dem oberen Rand der Liste. */
    data class Placed(val key: Any?, val top: Int, val bottom: Int)

    private data class Loaded(
        val libraries: List<BaseItem>,
        val results: Map<String, List<BaseItem>>,
        /** Die Serien hinter neuen Staffeln und Folgen (Id der Serie), fuer das Banner (`HomeRows.bannerItems`). */
        val series: Map<String, BaseItem>,
        val serverDown: Boolean,
        /** Beide Reihen fuer den Kurzbefehl "Weiterschauen" kamen (`onResume`). */
        val resumeRowsLoaded: Boolean = false,
    )

    private data class Request(val client: JellyfinClient, val prefs: () -> AppPrefs, val profile: String?, val seerr: () -> SeerrOwner?)

    var rows by mutableStateOf(emptyList<Row>())
        private set
    /**
     * Fernseher: die Reihe, in der der Fokus liegt (`TvHome` meldet sie; null, sobald er im Kopfbereich oder in der oberen Leiste ist). Sie behaelt beim
     * Neuladen ihren Stand (`revised`), sonst ersetzte ein neuer Stand die Karte mit dem Fokus und er ginge verloren. Keine Ansicht haengt daran.
     */
    var focusedRow: String? = null
    var slides by mutableStateOf(emptyList<Slide>())
        private set
    /** Je Serie (Id der Serie) die Folge fuer "Abspielen" einer Serien-Folie im Banner, aus den Reihen der Startseite (`seriesTargets`). */
    var seriesTargets by mutableStateOf(emptyMap<String, BaseItem>())
        private set
    var libraries by mutableStateOf(emptyList<Library>())
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    /** Leer, weil der Nutzer alle Reihen mit Inhalt ausgeblendet hat (nicht weil der Server leer ist). */
    var emptyByChoice by mutableStateOf(false)
        private set
    /** Fuer welches Profil zuletzt geladen wurde. */
    var owner: String? = null
        private set

    /** Das zuletzt eingearbeitete Schliessen des Players (`AppModel.playbackStoppedTick`). */
    var seenStop: Int = 0

    private var loaded: Loaded? = null
    /** Zaehlt die Laeufe: nur der juengste traegt sein Ergebnis ein. */
    private var run = 0
    /** Was sich an einzelnen Titeln geaendert hat, seit der juengste Lauf laedt (`change`). */
    private val meanwhile = mutableListOf<(Loaded) -> Loaded>()

    /**
     * Meldet nach jedem Laden den Titel fuer den Kurzbefehl "Weiterschauen" am App-Symbol (`QuickActions.resumeCandidate`, Apple 115.1) mit dem Profil,
     * fuer das geladen wurde (`AppModel.rememberResume`). Nur, wenn "Weiterschauen" und "Als Nächstes" beide geladen sind: scheitert eine der beiden
     * Abfragen, bleibt der bisherige Eintrag stehen.
     */
    var onResume: ((BaseItem?, String?) -> Unit)? = null

    val isEmptyPage: Boolean get() = rows.isEmpty() && slides.isEmpty()

    /**
     * seerr: wem die Seerr-Reihen gehoeren (`SeerrHub.owner`: auch waehrend Seerr noch prueft oder gerade nicht antwortet; null ohne Seerr oder ohne gueltige
     * Sitzung). Mit ihm stehen die zuletzt geladenen Top 10 und "Meine Anfragen" schon beim ersten Aufbau da (aus der Ablage, ohne Anfrage; Apple 145.22 und
     * 151.14). Bis 1.2.100 bzw. 1.2.136 fehlten sie nach jedem Start, bis Seerr geantwortet hatte, und schoben sich dann dazwischen.
     *
     * prefs und seerr: am Ende des Ladens noch einmal gelesen, geordnet wird nach dem, was dann gilt. Bis 1.2.127 galten die Einstellungen vom Beginn: wer
     * waehrend eines langsamen Ladens "Startseite anpassen" benutzte, bekam an dessen Ende die alte Anordnung zurueck.
     */
    suspend fun load(client: JellyfinClient, prefs: () -> AppPrefs, profile: String?, seerr: () -> SeerrOwner? = { null }) {
        // Ein neuer Lauf loest den vorigen ab. Bis 1.2.126 reihte er sich hinter ihm ein; brach der vorige gerade ab (andere Adresse des Servers), ging der
        // eingereihte mit ihm verloren, und die Startseite lud ohne Ende
        val mine = ++run
        meanwhile.clear()
        isLoading = true
        loadError = null
        try {
            performLoad(Request(client, prefs, profile, seerr)) { mine == run }
        } finally {
            if (mine == run) isLoading = false
        }
    }

    private suspend fun performLoad(r: Request, current: () -> Boolean) {
        val client = r.client
        try {
            val views = client.getViews()
            if (!current()) return
            val libs = HomeRows.rowLibraries(views)
            libraries = libs.map { Library(it.id, it.name ?: UiLanguage.text("Bibliothek", "Library"), it.collectionType ?: "movies") }
            val jobs = mutableListOf<Pair<String, suspend () -> List<BaseItem>>>(
                HomeRows.CONTINUE to { client.getResume() },
                HomeRows.NEXT_UP to { client.getNextUp() },
                HomeRows.FAVORITES to { client.getFavorites() },
            )
            val series = ConcurrentHashMap<String, BaseItem>()
            for (lib in libs) jobs += HomeRows.latest(lib.id) to { client.getLatest(lib.id).also { new -> seriesBehind(client, new).associateByTo(series) { it.id } } }
            val results = mutableMapOf<String, List<BaseItem>>()
            val failures = mutableListOf<Exception>()
            val failed = HashSet<String>()
            var anySucceeded = false
            val asked = r.seerr()
            val top = coroutineScope {
                // Die gemerkten Top 10 neben den Reihen des Servers her (eine Datei, keine Anfrage): nur, solange die Seite noch keine Rangfolge kennt
                val kept = async { if (ranking == null && asked != null) quiet { rankings.remembered(Rankings.keyFor(client, asked.address, r.prefs().rankingWindow)) } else null }
                jobs.map { (id, work) ->
                    async {
                        try { Triple(id, work(), null as Exception?) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                            if (e.isUnauthorized) throw e
                            Triple(id, emptyList(), e)
                        } catch (e: Exception) {
                            Triple(id, emptyList(), e)
                        }
                    }
                }.awaitAll().forEach { (id, items, error) ->
                    results[id] = items
                    if (error != null) { failures += error; failed += id } else anySucceeded = true
                }
                kept.await()
            }
            if (!current()) return
            val before = loaded?.takeIf { owner == r.profile && !it.serverDown }
            // Keine Reihe kam an: der Grund der ersten (fehlt die Verbindung, der gemeinsame Satz, Apple 121.5); eine Startseite, die schon steht, bleibt
            if (!anySucceeded && failures.isNotEmpty()) {
                loadError = ConnectionTrouble.pageError(failures.first(), "Start")
                if (before != null) return
            }
            // Eine einzelne gescheiterte Reihe zeigt weiter, was sie zeigte; bis 1.2.127 verschwand sie bis zum naechsten Laden
            for (id in failed) before?.results?.get(id)?.let { results[id] = it }
            // Ebenso die Serie hinter einer neuen Staffel oder Folge, die gerade nicht kam; bis 1.2.128 verlor das Banner sie
            val shownSeries = HomeRows.bannerSeriesIds(libs.flatMap { results[HomeRows.latest(it.id)].orEmpty() }).toSet()
            val answer = Loaded(libs, results, (before?.series.orEmpty() + series).filterKeys { it in shownSeries }, !anySucceeded && failures.isNotEmpty(),
                resumeRowsLoaded = HomeRows.CONTINUE !in failed && HomeRows.NEXT_UP !in failed)
            val now = meanwhile.fold(answer) { l, by -> by(l) }
            loaded = now
            owner = r.profile
            reportResume(now)
            // Bis zum Zeichnen ohne Warten: waehrend des Ladens kann Seerr getrennt oder neu angemeldet worden sein, dann gilt nichts mehr, was vorher gelesen wurde
            ownSeerr(r.seerr(), r.profile)
            if (ranking == null && asked?.account == seerrOwner?.account) ranking = top
            arrange(r.prefs(), r.profile)
            hasLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            if (current()) loadError = ConnectionTrouble.pageError(e, "Start")
        }
    }

    /**
     * Aendert das Geladene. Laedt die Seite gerade, hat sie ihre Reihen vielleicht schon vorher gelesen: die Aenderung gilt an deren Ende noch einmal. Bis
     * 1.2.128 stand ein eben als gesehen markierter Titel danach wieder in "Weiterschauen".
     */
    private fun change(by: (Loaded) -> Loaded): Loaded? {
        if (isLoading) meanwhile += by
        return loaded?.let(by).also { loaded = it }
    }

    private fun reportResume(l: Loaded) {
        if (l.resumeRowsLoaded) onResume?.invoke(QuickActions.resumeCandidate(l.results[HomeRows.CONTINUE].orEmpty(), l.results[HomeRows.NEXT_UP].orEmpty()), owner)
    }

    /** `load` brach mit 401 ab, und die Anmeldung gilt doch (`AppModel.refused`): die Startseite nennt den Grund, statt ohne Ende zu laden. */
    fun fail(e: JellyfinError) { loadError = ConnectionTrouble.pageError(e, "Start") }

    /**
     * Die Serien hinter neuen Staffeln und Folgen: eine Anfrage, und nur, wenn welche dabei sind. Kommt sie nicht, zeigt das Banner die schon bekannten.
     * Wirft nur bei 401.
     */
    private suspend fun seriesBehind(client: JellyfinClient, new: List<BaseItem>): List<BaseItem> = try {
        client.itemsInOrder(HomeRows.bannerSeriesIds(new))
    } catch (e: CancellationException) { throw e } catch (e: JellyfinError) { if (e.isUnauthorized) throw e; emptyList() } catch (_: Exception) { emptyList() }

    // ---------- Seerr-Reihen (Filme im Trend, Top 10, Meine Anfragen, Entdecken): laden neben der Startseite her ----------

    /** Titel der Trend- und Entdecken-Reihen je Kennung. */
    private var seerrRows: Map<String, List<SeerrResult>> = emptyMap()
    private var myRequests: List<Pair<SeerrRequest, SeerrResult?>> = emptyList()
    private var ranking: Rankings.Result? = null
    private var seerrOwner: SeerrOwner? = null
    /** Seerr hat `seerrOwner` "Meine Anfragen" schon genannt: ab da zaehlt, was es sagt (auch: keine), nicht mehr, was gemerkt ist. */
    private var answered = false
    /** Titel der Anfragen, die Seerr diesem Konto in diesem Lauf der App genannt hat, je Sprache: sie kommen nicht noch einmal. Gemerkte sind nicht dabei. */
    private var titles: Map<String, SeerrResult> = emptyMap()

    /**
     * Ab jetzt gehoeren die Seerr-Reihen `next` (null: Seerr ist getrennt oder abgemeldet): was von einem anderen Konto dasteht, geht, und was fuer genau
     * dieses gemerkt ist, steht sofort da, solange Seerr noch nicht geantwortet hat. Die eine Stelle dafuer, ohne Warten: beim Aufbau der Seite, direkt vor
     * dem Ordnen und vor jedem Eintragen. Gehoert `next` schon zu einem anderen Profil als die Seite (gewechselt oder eben umgezogen), laedt sie ohnehin neu.
     */
    private fun ownSeerr(next: SeerrOwner?, profile: String?) {
        if (next != null && next.profile != profile) return
        if (next?.account != seerrOwner?.account) {
            seerrRows = emptyMap(); myRequests = emptyList(); ranking = null; titles = emptyMap(); answered = false
        }
        seerrOwner = next
        if (next != null && !answered) remembered.of(next)?.let { myRequests = it }
    }

    /** Beim Aufbau der Seite: kein Bild mit den Reihen eines anderen Kontos. */
    fun forSeerr(owner: SeerrOwner?, prefs: AppPrefs, profile: String?) {
        ownSeerr(owner, profile)
        arrange(prefs, profile)
    }

    /**
     * Laedt die Seerr-Reihen, jede fuer sich: sie erscheint, sobald ihre Antwort da ist, und scheitert sie, zeigt sie weiter, was sie zeigte. Bis 1.2.128
     * warteten alle auf die langsamste Antwort. Danach ordnen sich nur die Reihen neu (keine Anfrage an den Server fuer die uebrigen). Eine ausgeblendete
     * Reihe laedt nicht. Ohne Seerr fallen sie weg (kein Hinweis, keine Ersatzinhalte). `owner` wie in `load`: nennt er ohne `seerr` jemanden, prueft Seerr
     * noch oder antwortet gerade nicht, dann bleibt von ihm stehen, was da ist (wie unter Windows). prefs wie in `load`; was geladen wird, richtet sich
     * nach dem Beginn.
     */
    suspend fun loadSeerr(seerr: SeerrClient?, client: JellyfinClient, prefs: () -> AppPrefs, profile: String?, force: Boolean = false, owner: () -> SeerrOwner?) {
        val mine = owner()
        ownSeerr(mine, profile)
        arrange(prefs(), profile)
        if (mine == null) runCatching { rankings.get(null, full = { error("") }, items = { emptyList() }) }
        if (seerr == null || mine == null) return
        val start = prefs()
        val hidden = start.homeRows(profile).hidden.toSet()
        // "Entdecken" mischt die beiden beliebten Listen (Apple 116.14): sie laden, solange eine der drei Reihen zu sehen ist
        fun wanted(id: String) = id !in hidden || (id in POPULAR && HomeRows.DISCOVER_MIXED !in hidden)
        // Eine Antwort zaehlt nur, solange sie demselben Konto gehoert; zwischen der Frage danach und Anzeige und Ablage liegt kein Warten
        fun enter(answer: (SeerrOwner) -> Unit) {
            val now = owner()
            ownSeerr(now, profile)
            if (now != null && now.account == mine.account) answer(now)
            arrange(prefs(), profile)
        }
        fun put(id: String, list: List<SeerrResult>) = enter { seerrRows = seerrRows + (id to list) }
        coroutineScope {
            if (wanted(HomeRows.TRENDING)) launch { quiet { seerr.trending(20) }?.let { put(HomeRows.TRENDING, it.filter { r -> r.isMovie }) } }
            val discover = HomeRows.DISCOVER.filterKeys(::wanted).mapValues { (id, d) ->
                launch { quiet { seerr.discover(d.path).first.take(HomeRows.DISCOVER_LIMIT) }?.let { put(id, it) } }
            }
            // "Entdecken" aus denselben beiden Listen, erst mit beiden Antworten: die Reihe sortierte sich sonst unter dem Finger um. Fehlt eine, steht sie mit
            // der anderen, fehlen beide, gibt es keine
            if (wanted(HomeRows.DISCOVER_MIXED)) launch {
                POPULAR.forEach { discover[it]?.join() }
                val (movies, series) = POPULAR.map { seerrRows[it] }
                if (movies != null || series != null) put(HomeRows.DISCOVER_MIXED, HomeRows.interleaved(movies.orEmpty(), series.orEmpty()))
            }
            if (mine.user != null && wanted(HomeRows.MY_REQUESTS)) launch {
                // Die juengsten eigenen Anfragen mit ihrem Stand (wie Apple und Windows); bis 1.2.127 fehlten die erledigten, und die Titel kamen einer nach
                // dem anderen. Ein schon genannter Titel wird nicht noch einmal geholt, ein nur gemerkter schon; kommt er nicht, bleibt der, der dasteht
                val lang = UiLanguage.code
                val shown = myRequests.mapNotNull { it.second }.associateBy { it.key }
                val fresh = HashMap<String, SeerrResult>()
                quiet {
                    seerr.requestPage(mine.user, 0, HomeRows.MY_REQUESTS_LIMIT).requests.map { r ->
                        val key = "${r.mediaType}-${r.tmdbId}"
                        async { r to (titles["$lang|$key"] ?: quiet { seerr.media(r.mediaType, r.tmdbId) }?.also { fresh["$lang|$key"] = it } ?: shown[key]) }
                    }.awaitAll()
                }?.let { list ->
                    enter { now ->
                        titles = titles + fresh
                        myRequests = list
                        answered = true
                        remembered.remember(now, list)
                    }
                }
            }
            if (HomeRows.RANKING_ROWS.any(::wanted)) launch {
                val top = try { Rankings.of(rankings, client, seerr, start.rankingWindow, force) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                    if (e.isUnauthorized) throw e
                    null
                } catch (_: Exception) { null }
                if (top != null) enter { ranking = top }
            }
        }
    }

    private suspend fun <T> quiet(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** Bildet Reihen und Folien aus dem zuletzt Geladenen nach den Einstellungen (ohne Anfrage an den Server). */
    fun arrange(prefs: AppPrefs, profile: String?) {
        val l = loaded ?: return
        val setup = prefs.homeRows(profile)
        arranged = setup
        rows = revised(rowsOf(l, setup), rows, focusedRow)
        slides = makeSlides(l.libraries, l.results, l.series, prefs)
        seriesTargets = seriesTargets(l.results)
        emptyByChoice = isEmptyPage && !l.serverDown && HomeRows.hiddenRowsHaveContent(HomeRows.defaultOrder(l.libraries.map { it.id }), setup) { hasContent(l, it) }
    }

    /** Die Auswahl der Reihen, mit der die Seite zuletzt gebaut wurde. */
    private var arranged: HomeRowSetup? = null

    private fun topItems(id: String): List<BaseItem> =
        when (id) { HomeRows.TOP_MOVIES -> ranking?.movies.orEmpty(); HomeRows.TOP_SERIES -> ranking?.series.orEmpty(); else -> emptyList() }

    private fun hasContent(l: Loaded, id: String) = l.results[id].orEmpty().isNotEmpty() || seerrRows[id].orEmpty().isNotEmpty() ||
        (id == HomeRows.MY_REQUESTS && myRequests.isNotEmpty()) || topItems(id).isNotEmpty()

    /** Die Reihen aus dem Geladenen: gewaehlt, in der gewaehlten Reihenfolge und mit Inhalt. */
    private fun rowsOf(l: Loaded, setup: HomeRowSetup): List<Row> {
        val byRow = l.libraries.associateBy { HomeRows.latest(it.id) }
        val present = if (l.serverDown) emptyList() else HomeRows.arrangeRows(HomeRows.defaultOrder(l.libraries.map { it.id }), setup.order, setup.hidden)
        return present.filter { hasContent(l, it) }.map { id ->
            val lib = byRow[id]
            Row(
                id = id,
                title = HomeRows.title(id, lib?.name),
                style = when {
                    id in HomeRows.TOP_ROWS -> Style.THUMB
                    id in HomeRows.RANKING_ROWS -> Style.TOP_TEN
                    id == HomeRows.MY_REQUESTS -> Style.REQUESTS
                    id in seerrRows -> Style.SEERR
                    else -> Style.POSTER
                },
                items = if (id in HomeRows.RANKING_ROWS) topItems(id) else l.results[id].orEmpty(),
                libraryId = lib?.id,
                libraryName = lib?.let { it.name ?: UiLanguage.text("Bibliothek", "Library") },
                libraryKind = lib?.let { it.collectionType ?: "movies" },
                seerr = seerrRows[id].orEmpty(),
                requests = if (id == HomeRows.MY_REQUESTS) myRequests else emptyList(),
                caption = if (id in HomeRows.RANKING_ROWS) Rankings.caption(ranking?.window) else null,
            )
        }
    }

    /**
     * Der Player wurde geschlossen: Karten dieses Titels zeigen die neue Stelle sofort; Weiterschauen bekommt ihn vorn. Auch das Geladene bekommt sie, die
     * Rueckkehr auf die Seite baut die Reihen daraus neu (`arrange`): bis 1.2.127 stand dann bis zur Antwort des Servers wieder die alte Stelle da.
     */
    fun applyLocalStop(item: BaseItem, seconds: Double) {
        fun stopped(row: String, items: List<BaseItem>) =
            if (row == HomeRows.CONTINUE && items.none { it.id == item.id }) listOf(item.resuming(seconds)) + items
            else items.changed(item.id) { it.resuming(seconds) }
        change { l -> l.copy(results = l.results.mapValues { (row, items) -> stopped(row, items) }) }
        ranking = ranking?.changed(item.id) { it.resuming(seconds) }
        // Neu vorn in "Weiterschauen" ist ein anderer Inhalt der Reihe (`revised`); nur eine neue Stelle laesst die Karten stehen
        rows = revised(rows.map { it.copy(items = stopped(it.id, it.items)) }, rows, focusedRow)
    }

    private fun List<BaseItem>.changed(id: String, change: (BaseItem) -> BaseItem) = map { if (it.id == id) change(it) else it }

    private fun Rankings.Result.changed(id: String, change: (BaseItem) -> BaseItem) = copy(movies = movies.changed(id, change), series = series.changed(id, change))

    /**
     * Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit): er wird einzeln neu gelesen und in Reihen und Banner ersetzt, ohne Neuaufbau
     * der Seite (wie `itemStateChanged` unter Windows 1.2.36). Favoriten: ein neuer Favorit kommt dazu, ein entfernter faellt weg. "Weiterschauen":
     * ohne gemerkte Stelle (gesehen, "Aus „Weiterschauen“ entfernen") faellt er heraus wie in der Antwort des Servers; bis 1.2.64 blieb die Karte
     * ohne Balken stehen, und "Entfernen" tat sichtbar nichts.
     *
     * Eine Serie (jede Folge und Staffel meldet ihre mit, `AppModel.itemStateChanged`): welche Folgen jetzt in "Weiterschauen" und "Als Naechstes"
     * gehoeren, weiss nur der Server; beide kommen neu, ebenso ihre Staffeln und Folgen in den uebrigen Reihen. Bis 1.2.128 blieb eine gesehene Folge bis zum
     * naechsten Laden in "Als Naechstes" stehen. Kommt eine Antwort nicht, bleibt, was da ist.
     */
    suspend fun refreshItem(client: JellyfinClient, id: String) {
        val fresh = try { client.getItem(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val ask = client.takeIf { fresh.isSeries }
        val (resume, next, parts) = coroutineScope {
            val under = loaded?.results.orEmpty().filterKeys { it !in HomeRows.TOP_ROWS }.values.flatten().filter { it.seriesId == id }.map { it.id }.distinct()
            listOf(
                async { ask?.let { quiet { it.getResume() } } },
                async { ask?.let { quiet { it.getNextUp() } } },
                async { ask?.let { quiet { it.itemsInOrder(under) } } },
            ).awaitAll()
        }
        val changed = change { changedBy(it, fresh, resume, next, parts.orEmpty()) } ?: return
        ranking = ranking?.changed(id) { fresh }
        // Der Kurzbefehl "Weiterschauen" zeigt nicht mehr auf einen Titel, der aus der Reihe gefallen ist
        reportResume(changed)
        // Ohne ihren letzten Eintrag geht eine Reihe mit, der erste Favorit bringt seine an ihren Platz
        arranged?.let { rows = revised(rowsOf(changed, it), rows, focusedRow) }
        slides = slides.map { if (it.item.id == id) it.copy(item = fresh) else it }
        seriesTargets = seriesTargets(changed.results)
    }

    /** Die Reihen mit dem neu gelesenen Eintrag `fresh`; bei einer Serie dazu die neuen Reihen `resume` und `next` (null: kam nicht) und ihre Folgen `parts`. */
    private fun changedBy(l: Loaded, fresh: BaseItem, resume: List<BaseItem>?, next: List<BaseItem>?, parts: List<BaseItem>): Loaded {
        val id = fresh.id
        val now = (parts + fresh).associateBy { it.id }
        val results = l.results.mapValues { (_, list) -> list.map { now[it.id] ?: it } }.toMutableMap()
        resume?.let { results[HomeRows.CONTINUE] = it }
        next?.let { results[HomeRows.NEXT_UP] = it }
        val favs = results[HomeRows.FAVORITES].orEmpty()
        val favorite = fresh.userData?.isFavorite == true && (fresh.isMovie || fresh.isSeries)
        results[HomeRows.FAVORITES] = when {
            favorite && favs.none { it.id == id } -> (favs + fresh).sortedBy { it.name.orEmpty().lowercase() }
            !favorite -> favs.filter { it.id != id }
            else -> favs
        }
        if (fresh.resumeSeconds == null) results[HomeRows.CONTINUE] = results[HomeRows.CONTINUE].orEmpty().filter { it.id != id }
        return l.copy(results = results, series = if (id in l.series) l.series + (id to fresh) else l.series,
            resumeRowsLoaded = l.resumeRowsLoaded || (resume != null && next != null))
    }

    companion object {
        /** Die beiden Listen hinter der Reihe "Entdecken": beliebte Filme und Serien. */
        private val POPULAR = listOf("seerrPopularMovies", "seerrPopularSeries")

        /**
         * Fuehrt den Stand des Inhalts jeder Reihe fort (Apple Build 115.5): gleiche Eintraege in gleicher Reihenfolge behalten den Stand der vorigen Reihe
         * mit derselben Kennung, alles andere bekommt den naechsten. Bis dahin trugen die Karten allein die Kennung ihres Titels: kam beim Neuladen eine
         * geaenderte Reihe, sprangen die schon geladenen Karten ohne Uebergang an ihren neuen Platz, und nur die neuen traten dazwischen auf. `held`:
         * Fernseher, die Reihe mit dem Fokus; sie behaelt ihren Stand auch bei anderen Eintraegen (der Fokus bleibt auf seiner Karte).
         */
        fun revised(new: List<Row>, previous: List<Row>, held: String? = null): List<Row> = new.map { row ->
            val before = previous.firstOrNull { it.id == row.id } ?: return@map row
            row.copy(content = if (before.entryIds == row.entryIds || row.id == held) before.content else before.content + 1)
        }

        /** Banner: nur Neues aus der Mediathek mit Hintergrundbild, Filme und Serien abwechselnd; fuer neue Staffeln und Folgen ihre Serie aus `series`. */
        fun makeSlides(libraries: List<BaseItem>, results: Map<String, List<BaseItem>>, series: Map<String, BaseItem>, prefs: AppPrefs): List<Slide> {
            if (!prefs.homeHero) return emptyList()
            fun new(from: List<BaseItem>) = HomeRows.bannerItems(from.flatMap { results[HomeRows.latest(it.id)].orEmpty() }, series).filter { !it.backdropImageTags.isNullOrEmpty() }
            val (tv, other) = libraries.partition { it.collectionType == "tvshows" }
            val shows = new(tv)
            val movies = new(other)
            val own = maxOf(1, prefs.heroSlides)
            val out = mutableListOf<Slide>()
            var i = 0
            while (out.size < own && i < maxOf(movies.size, shows.size)) {
                if (i < movies.size && out.size < own) out += Slide(movies[i], UiLanguage.text("Neu in Filme", "New in Movies"))
                if (i < shows.size && out.size < own) out += Slide(shows[i], UiLanguage.text("Neu in Serien", "New in TV shows"))
                i++
            }
            return out
        }

        /**
         * Je Serie die Folge fuer "Abspielen" im Banner (Apple `HomeStore.seriesTargets`, Build 100), aus dem, was die Startseite ohnehin laedt: zuerst
         * "Als Naechstes" (angefangene Folgen gehoeren bei Jellyfin dazu), sonst die angefangene aus "Weiterschauen". Fehlt eine Serie in beiden, steht
         * dort "Abspielen", und erst der Tipp sucht ihre Folge. Bis 1.2.45 fragte jede Serien-Folie ihre Folge selbst beim Server, sobald sie ins Bild kam,
         * und der Knopf wechselte nach der Antwort von "Abspielen" auf "Fortsetzen", waehrend die Folie zu sehen war.
         */
        fun seriesTargets(results: Map<String, List<BaseItem>>): Map<String, BaseItem> {
            val targets = LinkedHashMap<String, BaseItem>()
            for (episode in results[HomeRows.NEXT_UP].orEmpty() + results[HomeRows.CONTINUE].orEmpty()) {
                val series = episode.seriesId ?: continue
                if (episode.isEpisode && series !in targets) targets[series] = episode
            }
            return targets
        }

        /**
         * Hoehe des Banners (Apple `bannerHeight`, Build 112: "der banner koennte noch etwas weiter nach unten also mehr flaeche"): `screen` ohne
         * Statusleiste und Reiterleiste. Handy 96 % (hoechstens 940 dp), darunter bleiben 30 dp fuer die Ueberschrift der ersten Reihe; Tablet 80 %
         * (hoechstens 1040 dp), darunter 80 dp. Bis 1.2.45 Handy 82 % (800, 75), Tablet 62 % (860, 120).
         *
         * Tablet im niedrigen Fenster (Querformat, geteilter Bildschirm; Apple 147.8/147.24): der kleinste Wert aus 80 % + 104, Hoehe - 80 und 1144.
         * Bis 1.2.101 war das Banner dort mindestens 704 dp hoch: auf einem Tablet im Querformat (800 dp) hoeher als der Platz ueber der
         * Reiterleiste, die erste Reihe war nicht zu sehen.
         */
        fun bannerHeight(screen: Float, tablet: Boolean): Float {
            val reference = if (tablet) 104f else 92f
            if (tablet) return minOf(screen * 0.80f + reference, 1040f + reference, screen - 80f).coerceAtLeast(reference)
            val floor = minOf(600f, screen - reference - 120f)
            val room = maxOf(floor, screen - reference - 30f)
            return minOf(maxOf(screen * 0.96f, floor), 940f, room) + reference
        }

        /**
         * Ab welchem Rollweg die Flaeche der Seite hinter der Kopfzeile liegt (Apple 145.13, `HomeScrollState`): das Banner bleibt hinter der
         * Kopfzeile sichtbar, die Flaeche kommt erst, wenn sein Block mit Logo, Angaben und Knoepfen (`content` hoch, unten im Banner) die Kopfzeile
         * (`head` hoch) erreicht; ohne Banner (`banner` null), sobald die Reihen unter sie laufen (`rest`). Bis 1.2.101 deckte die Flaeche das
         * Banner schon nach 8 dp Rollweg, obwohl es noch fast das ganze Bild fuellte.
         */
        fun barSurfaceAt(banner: Float?, content: Float, head: Float, rest: Float): Float =
            if (banner == null) rest else maxOf(rest, banner - content - head)

        /**
         * Die oberste Reihe unter der Kopfzeile bleibt stehen, wenn sich darueber etwas aendert (Apple 140.8). Die Liste selbst haelt ihren ersten
         * Eintrag im Bild fest, und das ist oft eine Reihe, die schon hinter der Kopfzeile (`head` hoch) liegt: kommt oder geht dann eine Reihe
         * zwischen ihr und der ersten sichtbaren, oder aendert die verdeckte ihren Inhalt, rutscht alles Sichtbare. Ergebnis: die Reihe, die an
         * ihrer Stelle bleiben soll, mit ihrer Oberkante; null, wenn die Liste es schon selbst richtig haelt (dann bleibt auch ein laufendes Rollen
         * ungestoert). `shown`: was vor der Aenderung im Bild lag, von oben; `before`, `after`: Kennung und Stand (`Row.content`) der Reihen.
         */
        fun heldRow(shown: List<Placed>, head: Int, before: List<Pair<String, Int>>, after: List<Pair<String, Int>>): Placed? {
            val listAnchor = shown.firstOrNull() ?: return null
            // Sichtbar ist, was unter der Kopfzeile hervorschaut. Ist das Oberste davon keine Reihe (das Banner) oder geht es selbst, haelt die
            // Liste ihren Eintrag: was darunter steht, rueckt dann nach
            val held = shown.firstOrNull { it.bottom > head } ?: return null
            if (held.key == listAnchor.key || before.none { it.first == held.key } || after.none { it.first == held.key }) return null
            // Der Abschnitt vom Anker der Liste bis vor die gehaltene Reihe; ist der Anker keine Reihe (das Banner) oder gibt es ihn nicht mehr,
            // beginnt er mit der ersten Reihe. Derselbe Abschnitt mit demselben Stand: nichts verschiebt sich
            fun stretch(rows: List<Pair<String, Int>>): List<Pair<String, Int>> {
                val from = rows.indexOfFirst { it.first == listAnchor.key }.coerceAtLeast(0)
                return rows.subList(from, rows.indexOfFirst { it.first == held.key }.coerceAtLeast(from))
            }
            return if (stretch(before) == stretch(after)) null else held
        }
    }
}
