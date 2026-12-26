package dev.jellycloud.player.ui.detail

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import android.os.SystemClock
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ExternalLinks
import dev.jellycloud.player.core.FreshAnswers
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MovieParts
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.TrackWish
import dev.jellycloud.player.core.UserData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

// Was die Detailseite laedt (Vorlage: DetailView+Loading.swift der Apple-App): der Eintrag mit allen Angaben, bei Serien Staffeln, naechste Folge und
// die Folgen der gezeigten Staffel, bei Kollektionen ihre Titel, bei Filmen und Folgen aehnliche Titel. Erst wenn alles da ist (oder das Laden
// scheitert), erscheint der Teil unter Titel und Knoepfen auf einmal (`detailsReady`): nichts schiebt sich spaeter darueber.

/** season: Staffel, die beim Oeffnen gewaehlt ist (Karte einer neuen Staffel); null oder nicht vorhanden: wie `SeasonChoice`. */
class DetailStore(val id: String, season: String? = null) {
    /** Was der Server zu "Gesehen", Favorit und "Abspielen" zuletzt sagte. */
    private data class Known(
        val item: BaseItem? = null, val parts: MovieParts? = null, val nextUp: BaseItem? = null, val episodes: List<BaseItem> = emptyList(),
        val collection: List<BaseItem> = emptyList(), private val before: BaseItem? = null,
    ) {
        /** Die Folge, die "Abspielen" bei einer Serie startet: die naechste, sonst die erste der gezeigten Staffel, ohne Folgen die bisherige. */
        val target: BaseItem? get() = nextUp ?: episodes.firstOrNull() ?: before

        /** Der naechste Stand. Nennt er keine Folge zum Abspielen, bleibt es bei der bisherigen, von vorn: der Knopf hat sein Ziel, solange es eins gibt. */
        fun then(change: Known.() -> Known): Known =
            change().copy(before = target?.let { it.withUserData(it.userData?.copy(playbackPositionTicks = 0, playedPercentage = null)) })

        /** Derselbe Stand, `which` am Titel der Seite umgeschaltet. "Gesehen" gilt allen Teilen, Folgen und Titeln darunter. */
        fun toggled(which: Toggle, on: Boolean): Known = then {
            when (which) {
                Toggle.PLAYED -> copy(item = item?.markedPlayed(on), parts = parts?.markedPlayed(on), nextUp = null,
                    episodes = episodes.map { it.markedPlayed(on) }, collection = collection.map { it.markedPlayed(on) })
                Toggle.FAVORITE -> copy(item = item?.let { it.withUserData((it.userData ?: UserData()).copy(isFavorite = on)) })
            }
        }
    }

    private var known by mutableStateOf(Known())
    /** Umgeschaltet, vom Server noch nicht bestaetigt: liegt ueber `known`. Nimmt er es nicht an, steht dessen Stand wieder da, auch ein inzwischen neu gelesener. */
    private var saving by mutableStateOf(emptyMap<Toggle, Boolean>())
    private val shown by derivedStateOf { saving.entries.fold(known) { now, (which, on) -> now.toggled(which, on) } }

    val item: BaseItem? get() = shown.item
    /** Der Titel, sobald er zum ersten Mal geladen ist (`loadCollections` laeuft neben `load`). */
    private val firstItem = CompletableDeferred<BaseItem>()
    var error by mutableStateOf<String?>(null)
        private set
    var seasons by mutableStateOf(emptyList<BaseItem>())
        private set
    var selectedSeason by mutableStateOf(season)
    /** Die Folgen der Staffel `episodesFor` (Apple `episodes`). */
    val episodes: List<BaseItem> get() = shown.episodes
    /** Staffel, deren Folgen (oder deren Grund, warum sie fehlen) gerade dastehen (Apple `episodesFor`); null, bis die erste Antwort da ist. */
    var episodesFor by mutableStateOf<String?>(null)
        private set
    /**
     * Die Folgen von `episodesFor` kamen nicht (Netz, Server): der Grund, darunter "Erneut versuchen" (Apple R115-15). Bis dahin stand dann nichts da
     * bzw. blieben die Folgen der vorigen Staffel unter dem Namen der gewaehlten stehen.
     */
    var episodesError by mutableStateOf<String?>(null)
        private set
    /** Eine andere Staffel laedt, die Folgen der gezeigten sind ausgeblendet (`ResultSwapRule`, Apple 115.5). */
    val seasonSwapping: Boolean get() = ResultSwapRule.hidesOld(episodesFor, selectedSeason)
    /** Bei einer Serie die Folge, die "Abspielen" startet; null, solange keine bekannt ist. */
    val seriesTarget: BaseItem? get() = shown.target
    val collection: List<BaseItem> get() = shown.collection
    var similar by mutableStateOf(emptyList<BaseItem>())
        private set

    /** Eine Kollektion, in der der Titel der Seite liegt; `items`: ihre uebrigen Titel. */
    data class TitleCollection(val id: String, val name: String, val items: List<BaseItem>)

    /** Wie der Server sie nennt, noch mit dem Titel der Seite. */
    private var foundCollections by mutableStateOf(emptyList<TitleCollection>())
    /**
     * Die Reihen der Kollektionen (Apple-App ab Build 150), nur bei Filmen und Serien: ohne den Titel der Seite, auch nicht unter der Kennung einer seiner
     * Fassungen; ist er allein, keine Reihe.
     */
    val collections: List<TitleCollection> by derivedStateOf {
        val title = item?.takeIf { it.isMovie || it.isSeries } ?: return@derivedStateOf emptyList()
        val own = title.mediaSources.orEmpty().mapNotNullTo(hashSetOf(id, title.id)) { it.id }
        foundCollections.map { c -> c.copy(items = c.items.filter { it.id !in own }.take(ROW_LIMIT)) }.filter { it.items.isNotEmpty() }
    }
    /** Film aus mehreren Dateien (Apple-App 109.7): seine Teile, null bei einer Datei. Kommt mit dem Eintrag, bevor die Seite steht. */
    val parts: MovieParts? get() = shown.parts
    /** Gesehen: ein Film aus mehreren Dateien erst, wenn es alle Teile sind. */
    val played: Boolean get() = parts?.allPlayed ?: (item?.userData?.played == true)
    /** "Gesehen" wird gerade gespeichert: beim Server steht noch die alte Stelle, wer jetzt startet, beginnt vorn. */
    val savingPlayed: Boolean get() = Toggle.PLAYED in saving
    /** Gewaehlter Teil im Menue "…" (null: der, in dem es weitergeht); nach jedem Laden wieder dieser. */
    var partChoice by mutableStateOf<Int?>(null)
    /** Der Teil, den "Abspielen" startet. */
    val partIndex: Int get() = parts?.indexFor(partChoice) ?: 0
    var detailsReady by mutableStateOf(false)
        private set
    /** Wie viele Staffeln (ohne Extras) bzw. Titel der Kollektion die Angabenzeile nennt: gezaehlt an denen der Seite, sobald sie dastehen. */
    val metaCount: Int? get() = when {
        !detailsReady -> null
        item?.isSeries == true -> seasons.count(SeasonChoice::regular)
        item?.isCollection == true -> collection.size
        else -> null
    }

    /** Auf der Seite gewaehlt: Fassung, Ton, Untertitel (ohne Angabe: automatisch nach den Einstellungen). */
    var choice by mutableStateOf(TrackWish.Choice())
        private set
    private var chosenAt = 0L
    private var versionChosen = false

    /** `version`: im Menue "Version" gewaehlt. Auch die Wahl einer Spur nennt eine Fassung (ihre Nummern gelten nur dort), waehlt sie aber nicht. */
    fun choose(choice: TrackWish.Choice, version: Boolean = false) {
        this.choice = choice
        if (version) versionChosen = true
        chosenAt = SystemClock.elapsedRealtime()
    }

    /** Kennungen, unter denen dieser Titel laufen oder sich aendern kann: seine Teile, und ab Jellyfin 12 hat jede Fassung ihre eigene. */
    private val ownIds: Set<String> get() = setOf(id) + parts?.parts.orEmpty().map { it.id } + item?.mediaSources.orEmpty().mapNotNull { it.id }

    /**
     * Lief der Titel seit der Wahl, gilt sie nicht mehr: im Player kann etwas anderes gewaehlt worden sein, und der Server nennt jetzt, was zuletzt lief. Nur
     * eine gewaehlte Fassung bleibt. Was nach dem Schliessen des Players gewaehlt wurde, bleibt auch, wenn die Seite erst danach nachliest.
     */
    private fun afterPlayback(done: List<AppModel.PlaybackDone>) {
        if (done.any { it.at >= chosenAt && it.itemIds.any(ownIds::contains) }) choice = TrackWish.Choice(choice.mediaSourceId.takeIf { versionChosen })
    }

    /** Wie der Server die gewaehlte Fassung liefern wuerde (Zeile "Wiedergabe", Wiedergabe-Tag); null: noch keine Antwort. */
    var outlook by mutableStateOf<PlaybackRules.Outlook?>(null)
        private set
    var outlookFailed by mutableStateOf(false)
        private set

    /**
     * Fragt den Server, ob er direkt liefert oder umsetzt: dieselbe Planung wie beim Abspielen (ueber das Internet die Grenze des Servers), ohne
     * zu spielen. Bis zur Antwort bleibt die vorige Angabe stehen (Wechsel der Tonspur): kein Flackern.
     */
    suspend fun loadOutlook(model: AppModel, context: Context, request: PlaybackPlanner.Request) {
        val client = model.client.value ?: return
        val result = try {
            val device = PlaybackHost.device(context.applicationContext)
            PlaybackPlanner.plan(client, request, model.prefs.value, device, java.util.Locale.getDefault().language,
                network = { withTimeoutOrNull(8_000) { model.homeNetwork.limits(client) } }).outlook
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) model.sessionExpired(client)
            null
        } catch (_: Exception) {
            null
        }
        outlookFailed = result == null
        outlook = result
    }

    /** `done`: was seit dem Start der App lief. Wirft nur bei 401. */
    suspend fun load(client: JellyfinClient, done: List<AppModel.PlaybackDone> = emptyList()) {
        try {
            val full = loadItem(client)
            afterPlayback(done)
            partChoice = null
            error = null
            coroutineScope {
                when {
                    // Kommt beim Neuladen (nach der Wiedergabe) eine einzelne Antwort nicht, bleibt stehen, was da war: bis 1.2.127 verschwanden dann
                    // Staffeln und Folgen, bis die Seite neu geoeffnet wurde
                    full.isSeries -> {
                        val seasonsTask = async { safe { client.getSeasons(full.id) } }
                        val nextTask = async { loadNextUp(client) }
                        val s = seasonsTask.await() ?: seasons
                        nextTask.await()
                        seasons = s
                        val wanted = selectedSeason?.takeIf { sel -> s.any { it.id == sel } } ?: SeasonChoice.initial(s, shown.nextUp)?.id
                        selectedSeason = wanted
                        if (wanted != null) loadEpisodes(client)
                    }
                    full.isCollection -> loadCollection(client)
                    else -> safe { answers.current { client.getSimilar(full.id, 12) } }?.let { similar = similar.ifEmpty { it }.refreshedBy(it) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            error = ConnectionTrouble.pageError(e, "Detailseite")
        } finally {
            detailsReady = true
        }
    }

    /**
     * Ein Laden brach mit 401 ab, und die Anmeldung gilt doch (`AppModel.refused`): die Seite nennt den Grund, statt weiter zu laden; ebenso an der Stelle
     * der Folgen, wenn die der gewaehlten Staffel fehlen.
     */
    fun fail(e: JellyfinError) {
        error = ConnectionTrouble.pageError(e, "Detailseite")
        if (selectedSeason == null || episodesFor == selectedSeason && episodesError == null) return
        known = known.then { copy(episodes = emptyList()) }
        episodesError = error
        episodesFor = selectedSeason
    }

    /**
     * Der Eintrag und seine Teile, zusammen: Laufzeit, "Teil" und "Abspielen" stimmen vom ersten Bild an (nach dem Player gilt wieder der Teil zum
     * Weiterspielen). Kommen die Teile beim Neuladen nicht, bleiben die bisherigen.
     */
    private suspend fun loadItem(client: JellyfinClient): BaseItem {
        val (full, more) = answers.current {
            val full = client.getItem(id)
            full to if (MovieParts.hasParts(full)) safe { client.additionalParts(full.id) } else emptyList()
        }
        known = known.then { copy(item = full, parts = if (more == null) parts else MovieParts.create(full, more)) }
        firstItem.complete(full)
        return full
    }

    private suspend fun loadNextUp(client: JellyfinClient) {
        safe { answers.current { client.getNextUp(1, id) } }?.let { list -> known = known.then { copy(nextUp = list.firstOrNull()) } }
    }

    private suspend fun loadCollection(client: JellyfinClient) {
        safe { answers.current { client.getCollectionItems(id) } }?.let { list -> known = known.then { copy(collection = list) } }
    }

    /**
     * In welchen Kollektionen der Titel liegt, mit ihren Titeln; laeuft neben `load`, die Seite wartet nicht darauf. Lehnt der Server ab (vor Jellyfin 12
     * kennt er die Abfrage nicht) oder antwortet er nicht, fehlen die Reihen; was steht, bleibt. Wirft nur bei 401.
     */
    suspend fun loadCollections(client: JellyfinClient) {
        val sets = safe { client.getCollections(id, MAX_COLLECTIONS).ifEmpty { collectionsOfOtherVersion(client) } } ?: return
        val loaded = coroutineScope {
            // Einer mehr als gezeigt: der Titel der Seite ist mit dabei
            sets.map { c ->
                async { safe { answers.current { client.getCollectionItems(c.id, ROW_LIMIT + 1) } }?.let { TitleCollection(c.id, c.name.orEmpty(), it) } }
            }.awaitAll()
        }.filterNotNull()
        foundCollections = if (foundCollections.isEmpty()) loaded else foundCollections.map { row ->
            loaded.firstOrNull { it.id == row.id }?.let { row.copy(items = row.items.refreshedBy(it.items)) } ?: row
        }
    }

    /** Ab Jellyfin 12 nennt der Server die Kollektionen nur unter der Hauptfassung, und "Weiterschauen" oeffnet auch eine andere: dann unter den uebrigen. */
    private suspend fun collectionsOfOtherVersion(client: JellyfinClient): List<BaseItem> {
        val versions = firstItem.await().takeIf { it.isMovie }?.mediaSources.orEmpty().mapNotNull { it.id } - id
        return versions.firstNotNullOfOrNull { client.getCollections(it, MAX_COLLECTIONS).ifEmpty { null } }.orEmpty()
    }

    /** Eine stehende Reihe behaelt ihre Titel und deren Folge, nur die Karten zeigen den neuen Stand. */
    private fun List<BaseItem>.refreshedBy(fresh: List<BaseItem>): List<BaseItem> = fresh.associateBy { it.id }.let { byId -> map { byId[it.id] ?: it } }

    /**
     * Eine andere Staffel (Apple 115.5): die Folgen der gezeigten bleiben bis zur Antwort stehen, ausgeblendet und ohne Eingaben (`seasonSwapping`);
     * zurueck zur gezeigten Staffel blendet sie wieder ein. Wirft nur bei 401.
     */
    suspend fun selectSeason(client: JellyfinClient, seasonId: String) {
        if (seasonId == selectedSeason) return
        selectedSeason = seasonId
        loadEpisodes(client)
    }

    /**
     * Die Folgen der gewaehlten Staffel (Apple `loadEpisodes`). true: die Antwort steht jetzt da (Folgen oder der Grund, warum sie fehlen); false:
     * verworfen (inzwischen eine andere Staffel gewaehlt) oder die Folgen derselben Staffel blieben stehen (Neuladen nach der Wiedergabe gescheitert).
     * Wirft nur bei 401.
     */
    suspend fun loadEpisodes(client: JellyfinClient): Boolean {
        val series = item ?: return false
        val asked = selectedSeason ?: return false
        var failure: String? = null
        val loaded = try {
            answers.current { client.getEpisodes(series.id, asked) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            failure = ConnectionTrouble.pageError(e, "Staffel")
            emptyList()
        }
        // Nur die Antwort zur gewaehlten Staffel zaehlt: wer rasch wechselt, bekam sonst die Folgen der Staffel, deren Antwort zuletzt kam
        if (selectedSeason != asked) return false
        // Dieselbe Staffel steht schon da: scheitert das Neuladen, bleiben ihre Folgen, wie sie sind
        if (failure != null && episodesFor == asked && episodesError == null && episodes.isNotEmpty()) return false
        known = known.then { copy(episodes = loaded) }
        episodesError = failure
        episodesFor = asked
        return true
    }

    /**
     * Ein Eintrag hat seinen Stand geaendert (`AppModel.itemStateChanged`): neu lesen, was auf dieser Seite davon abhaengt. "Gesehen" an der Serie oder der
     * Kollektion gilt auch fuer alles darunter; jede Folge und Staffel meldet ihre Serie mit, die Seite einer Folge folgt ihr ebenso. Umgekehrt ist eine
     * Kollektion gesehen, sobald es alle ihre Titel sind: mit jedem von ihnen kommt sie neu. Steht der Eintrag in einer Reihe, tauscht sie nur seine Karte.
     */
    suspend fun refresh(client: JellyfinClient, changed: String) {
        answers.changed()
        if (changed in ownIds || changed == item?.seriesId || collection.any { it.id == changed }) {
            safe { loadItem(client) }
            if (item?.isSeries == true) {
                loadNextUp(client)
                loadEpisodes(client)
            }
            if (item?.isCollection == true) loadCollection(client)
        } else if ((similar + foundCollections.flatMap { it.items }).any { it.id == changed }) {
            safe { answers.current { client.getItem(changed) } }?.let { fresh ->
                similar = similar.refreshedBy(listOf(fresh))
                foundCollections = foundCollections.map { it.copy(items = it.items.refreshedBy(listOf(fresh))) }
            }
        }
    }

    /** "Empfohlen": Empfehlungen von Seerr zu diesem Film bzw. dieser Serie (Apple `loadRecommended`, Build 113). */
    var recommended by mutableStateOf(emptyList<SeerrResult>())
        private set

    /**
     * Nur fuer Filme und Serien mit TMDB-Nummer und nur mit verbundenem, bestaetigtem Seerr-Konto; sonst keine Anfrage und keine Reihe (Jellyfin selbst
     * nennt nur "Aehnliche Titel"). Ein Fehler oder ein bei Seerr unbekannter Titel laesst die Reihe weg; was schon da war, bleibt bei einem kurzen
     * Netzfehler stehen.
     */
    suspend fun loadRecommended(seerr: SeerrClient?, hasUser: Boolean) {
        val shown = item ?: return
        val tmdb = ExternalLinks.providerId(shown, "Tmdb").toIntOrNull()?.takeIf { it > 0 }
        if (seerr == null || !hasUser || tmdb == null || !(shown.isMovie || shown.isSeries)) {
            recommended = emptyList()
            return
        }
        recommended = try {
            seerr.related(if (shown.isMovie) "movie" else "tv", tmdb, "recommendations")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
    }

    /** TMDB-Nummer der Serie, solange sich bei Seerr noch Staffeln anfragen lassen (Menue "…": "Weitere Staffeln anfragen"). */
    var missingSeasonsAt by mutableStateOf<Int?>(null)
        private set

    /** Nur fuer Serien und nur mit einem Seerr-Konto, das anfragen darf; ein Fehler laesst den Eintrag weg. */
    suspend fun loadMissingSeasons(seerr: SeerrClient?, permissions: Long?) {
        val shown = item ?: return
        val tmdb = ExternalLinks.providerId(shown, "Tmdb").toIntOrNull()?.takeIf { it > 0 }
        missingSeasonsAt = if (seerr == null || permissions == null || tmdb == null || !shown.isSeries) null else try {
            val d = seerr.details("tv", tmdb)
            tmdb.takeIf { d.seasonList.isNotEmpty() && SeerrRequests.canRequestMore("tv", d.status, d.seasonList, permissions) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    enum class Toggle { PLAYED, FAVORITE }

    private val answers = FreshAnswers()

    /**
     * Gesehen bzw. Favorit des Titels der Seite (Apple `togglePlayed`, `toggleFavorite`): der neue Stand steht sofort da (die Kapsel faehrt aus, das
     * Herz im Menue fuellt sich, "Abspielen" nennt sein neues Ziel), dann geht er an den Server. Nimmt der Server ihn nicht an, steht der alte wieder da.
     * Ein zweiter Tipp waehrend der Antwort zaehlt nicht. Ergebnis: true gespeichert, false nicht ausgefuehrt; scheitert es, wirft es den Fehler (die
     * Seite sagt es).
     */
    suspend fun toggle(client: JellyfinClient, which: Toggle): Boolean {
        val title = item ?: return false
        if (which in saving) return false
        val on = when (which) { Toggle.PLAYED -> !played; Toggle.FAVORITE -> title.userData?.isFavorite != true }
        val part = partChoice
        // Alle Teile haben jetzt denselben Stand: "Abspielen" beginnt beim ersten
        if (which == Toggle.PLAYED) partChoice = null
        saving = saving + (which to on)
        try {
            when (which) {
                Toggle.PLAYED -> client.setPlayed(title, on)
                Toggle.FAVORITE -> client.setFavorite(title.id, on)
            }
            answers.changed()
            known = known.toggled(which, on)
            return true
        } catch (e: Exception) {
            if (which == Toggle.PLAYED && partChoice == null) partChoice = part
            throw e
        } finally {
            saving = saving - which
        }
    }

    private suspend fun <T> safe(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
        if (e.isUnauthorized) throw e
        null
    }

    private companion object {
        /** So viele Kollektionen zeigt die Seite eines Titels, je mit so vielen Titeln; der Rest steht auf der Seite der Kollektion. */
        const val MAX_COLLECTIONS = 3
        const val ROW_LIMIT = 20
    }
}
