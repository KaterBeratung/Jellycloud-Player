package dev.jellycloud.player.ui.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ExternalLinks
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

// Was die Detailseite laedt (Vorlage: DetailView+Loading.swift der Apple-App): der Eintrag mit allen Angaben, bei Serien Staffeln, naechste Folge und
// die Folgen der gezeigten Staffel, bei Kollektionen ihre Titel, bei Filmen und Folgen aehnliche Titel. Erst wenn alles da ist (oder das Laden
// scheitert), erscheint der Teil unter Titel und Knoepfen auf einmal (`detailsReady`): nichts schiebt sich spaeter darueber.

/** season: Staffel, die beim Oeffnen gewaehlt ist (Karte einer neuen Staffel); null oder nicht vorhanden: wie `SeasonChoice`. */
class DetailStore(val id: String, season: String? = null) {
    var item by mutableStateOf<BaseItem?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var seasons by mutableStateOf(emptyList<BaseItem>())
        private set
    var selectedSeason by mutableStateOf(season)
    /** Die Folgen der Staffel `episodesFor` (Apple `episodes`). */
    var episodes by mutableStateOf(emptyList<BaseItem>())
        private set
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
    var nextUp by mutableStateOf<BaseItem?>(null)
        private set
    var collection by mutableStateOf(emptyList<BaseItem>())
        private set
    var similar by mutableStateOf(emptyList<BaseItem>())
        private set
    /** Film aus mehreren Dateien (Apple-App 109.7): seine Teile, null bei einer Datei. Kommt mit dem Eintrag, bevor die Seite steht. */
    var parts by mutableStateOf<MovieParts?>(null)
        private set
    /** Gewaehlter Teil im Menue "…" (null: der, in dem es weitergeht); nach jedem Laden wieder dieser. */
    var partChoice by mutableStateOf<Int?>(null)
    /** Der Teil, den "Abspielen" startet. */
    val partIndex: Int get() = parts?.indexFor(partChoice) ?: 0
    var detailsReady by mutableStateOf(false)
        private set
    /** Wahl auf der Seite: Fassung, Ton, Untertitel (null: automatisch nach den Einstellungen). */
    var sourceId by mutableStateOf<String?>(null)
    var audioIndex by mutableStateOf<Int?>(null)
    var subtitleIndex by mutableStateOf<Int?>(null)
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

    /** Wirft nur bei 401. */
    suspend fun load(client: JellyfinClient) {
        try {
            val full = client.getItem(id)
            // Teile vor dem Eintrag setzen: Laufzeit, "Teil" und "Abspielen" stimmen vom ersten Bild an (nach dem Player gilt wieder der Teil zum Weiterspielen).
            // Kommen sie beim Neuladen nicht, bleiben die bisherigen
            if (!MovieParts.hasParts(full)) parts = null
            else safe { client.additionalParts(full.id) }?.let { parts = MovieParts.create(full, it) }
            partChoice = null
            item = full
            error = null
            coroutineScope {
                when {
                    // Kommt beim Neuladen (nach der Wiedergabe) eine einzelne Antwort nicht, bleibt stehen, was da war: bis 1.2.127 verschwanden dann
                    // Staffeln und Folgen, bis die Seite neu geoeffnet wurde
                    full.isSeries -> {
                        val seasonsTask = async { safe { client.getSeasons(full.id) } }
                        val nextTask = async { safe { client.getNextUp(1, full.id) } }
                        val s = seasonsTask.await() ?: seasons
                        nextTask.await()?.let { nextUp = it.firstOrNull() }
                        seasons = s
                        val wanted = selectedSeason?.takeIf { sel -> s.any { it.id == sel } } ?: SeasonChoice.initial(s, nextUp)?.id
                        selectedSeason = wanted
                        if (wanted != null) loadEpisodes(client)
                    }
                    full.isCollection -> safe {
                        client.getItems(mapOf("parentId" to full.id, "sortBy" to "ProductionYear,SortName", "sortOrder" to "Ascending")).items
                    }?.let { collection = it }
                    else -> safe { client.getSimilar(full.id, 12) }?.let { similar = it }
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
            client.getEpisodes(series.id, asked)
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
        episodes = loaded
        episodesError = failure
        episodesFor = asked
        return true
    }

    /**
     * Ein Eintrag hat seinen Stand geaendert (diese Seite, eine Folge, ein Titel der Kollektion): neu lesen und ersetzen. Bei einer Serie nennt
     * "Abspielen" die naechste Folge: sie aendert sich mit jeder ihrer Folgen, und "Gesehen" an der Serie gilt fuer alle Folgen darunter.
     */
    suspend fun refresh(client: JellyfinClient, changed: String) {
        val ownEpisode = episodes.any { it.id == changed }
        if (changed == id) item = safe { client.getItem(id) } ?: item
        if (item?.isSeries == true && (changed == id || ownEpisode)) safe { client.getNextUp(1, id) }?.let { nextUp = it.firstOrNull() }
        if (item?.isSeries == true && changed == id) loadEpisodes(client)
        else if (ownEpisode) safe { client.getItem(changed) }?.let { fresh -> episodes = episodes.map { if (it.id == changed) fresh else it } }
        if (collection.any { it.id == changed }) safe { client.getItem(changed) }?.let { fresh -> collection = collection.map { if (it.id == changed) fresh else it } }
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

    private val toggling = mutableSetOf<Toggle>()

    /**
     * Gesehen bzw. Favorit des Titels der Seite (Apple `togglePlayed`, `toggleFavorite`): der neue Stand steht sofort da (die Kapsel faehrt aus, das
     * Herz im Menue fuellt sich), dann geht er an den Server. Nimmt der Server ihn nicht an, steht der alte wieder da. Ein zweiter Tipp waehrend der
     * Antwort zaehlt nicht. Ergebnis: true gespeichert, false nicht ausgefuehrt; scheitert es, wirft es den Fehler (die Seite sagt es).
     */
    suspend fun toggle(client: JellyfinClient, which: Toggle): Boolean {
        val before = item ?: return false
        if (!toggling.add(which)) return false
        val on = when (which) { Toggle.PLAYED -> before.userData?.played == true; Toggle.FAVORITE -> before.userData?.isFavorite == true }
        fun with(cur: BaseItem, value: Boolean): BaseItem {
            val data = cur.userData ?: dev.jellycloud.player.core.UserData()
            return cur.withUserData(when (which) {
                // Gesehen setzt die gemerkte Stelle zurueck (so haelt es auch der Server): "Abspielen" beginnt von vorn
                Toggle.PLAYED -> if (value) data.copy(played = true, playbackPositionTicks = 0, playedPercentage = null) else data.copy(played = false)
                Toggle.FAVORITE -> data.copy(isFavorite = value)
            })
        }
        item = with(before, !on)
        try {
            when (which) {
                Toggle.PLAYED -> client.setPlayed(before.id, !on)
                Toggle.FAVORITE -> client.setFavorite(before.id, !on)
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            item?.let { cur -> item = if (which == Toggle.PLAYED && !on) cur.withUserData(before.userData) else with(cur, on) }
            throw e
        } finally {
            toggling.remove(which)
        }
    }

    private suspend fun <T> safe(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
        if (e.isUnauthorized) throw e
        null
    }
}
