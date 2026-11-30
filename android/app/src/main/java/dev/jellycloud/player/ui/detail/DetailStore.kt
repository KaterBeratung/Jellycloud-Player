package dev.jellycloud.player.ui.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeasonChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

// Was die Detailseite laedt (Vorlage: DetailView+Loading.swift der Apple-App): der Eintrag mit allen Angaben, bei Serien Staffeln, naechste Folge und
// die Folgen der gezeigten Staffel, bei Kollektionen ihre Titel, bei Filmen und Folgen aehnliche Titel. Erst wenn alles da ist (oder das Laden
// scheitert), erscheint der Teil unter Titel und Knoepfen auf einmal (`detailsReady`): nichts schiebt sich spaeter darueber.

class DetailStore(val id: String) {
    var item by mutableStateOf<BaseItem?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var seasons by mutableStateOf(emptyList<BaseItem>())
        private set
    var selectedSeason by mutableStateOf<String?>(null)
    var episodes by mutableStateOf(emptyList<BaseItem>())
        private set
    var episodesLoading by mutableStateOf(false)
        private set
    var nextUp by mutableStateOf<BaseItem?>(null)
        private set
    var collection by mutableStateOf(emptyList<BaseItem>())
        private set
    var similar by mutableStateOf(emptyList<BaseItem>())
        private set
    var detailsReady by mutableStateOf(false)
        private set
    /** Wahl auf der Seite: Fassung, Ton, Untertitel (null: automatisch nach den Einstellungen). */
    var sourceId by mutableStateOf<String?>(null)
    var audioIndex by mutableStateOf<Int?>(null)
    var subtitleIndex by mutableStateOf<Int?>(null)
    var loadedKey: String? = null
    /** Wie der Server die gewaehlte Fassung liefern wuerde (Zeile "Wiedergabe", Wiedergabe-Tag); null: noch keine Antwort. */
    var outlook by mutableStateOf<PlaybackRules.Outlook?>(null)
        private set
    var outlookFailed by mutableStateOf(false)
        private set

    /**
     * Fragt den Server, ob er direkt liefert oder umsetzt: dieselbe Planung wie beim Abspielen (Grenze des Servers, "Automatisch" nach der
     * gemessenen Bandbreite), ohne zu spielen. Bis zur Antwort bleibt die vorige Angabe stehen (Wechsel der Tonspur): kein Flackern.
     */
    suspend fun loadOutlook(model: AppModel, context: Context, request: PlaybackPlanner.Request) {
        val client = model.client.value ?: return
        val result = try {
            val device = PlaybackHost.device(context.applicationContext)
            PlaybackPlanner.plan(client, request, model.prefs.value, device, java.util.Locale.getDefault().language,
                network = { withTimeoutOrNull(8_000) { model.homeNetwork.limits(client) } }, measure = { model.bandwidth.measure(quick = true) }).outlook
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
            item = full
            error = null
            coroutineScope {
                when {
                    full.isSeries -> {
                        val seasonsTask = async { safe { client.getSeasons(full.id) }.orEmpty() }
                        val nextTask = async { safe { client.getNextUp(1, full.id).firstOrNull() } }
                        val s = seasonsTask.await()
                        val n = nextTask.await()
                        seasons = s
                        nextUp = n
                        val wanted = selectedSeason?.takeIf { sel -> s.any { it.id == sel } } ?: SeasonChoice.initial(s, n)?.id
                        selectedSeason = wanted
                        if (wanted != null) episodes = safe { client.getEpisodes(full.id, wanted) }.orEmpty()
                    }
                    full.isCollection -> collection = safe {
                        client.getItems(mapOf("parentId" to full.id, "sortBy" to "ProductionYear,SortName", "sortOrder" to "Ascending")).items
                    }.orEmpty()
                    else -> similar = safe { client.getSimilar(full.id, 12) }.orEmpty()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            error = e.message
        } finally {
            detailsReady = true
        }
    }

    /** Eine andere Staffel: ihre Folgen laden (die alte Liste bleibt bis zur Antwort stehen, kein leerer Zwischenstand). */
    suspend fun selectSeason(client: JellyfinClient, seasonId: String) {
        if (seasonId == selectedSeason) return
        selectedSeason = seasonId
        val series = item ?: return
        episodesLoading = true
        try {
            val list = safe { client.getEpisodes(series.id, seasonId) }
            if (selectedSeason == seasonId && list != null) episodes = list
        } finally {
            if (selectedSeason == seasonId) episodesLoading = false
        }
    }

    /** Ein Eintrag hat seinen Stand geaendert (diese Seite, eine Folge, ein Titel der Kollektion): neu lesen und ersetzen. */
    suspend fun refresh(client: JellyfinClient, changed: String) {
        if (changed == id) { item = safe { client.getItem(id) } ?: item; if (item?.isSeries == true) nextUp = safe { client.getNextUp(1, id).firstOrNull() } ?: nextUp }
        if (episodes.any { it.id == changed }) safe { client.getItem(changed) }?.let { fresh -> episodes = episodes.map { if (it.id == changed) fresh else it } }
        if (collection.any { it.id == changed }) safe { client.getItem(changed) }?.let { fresh -> collection = collection.map { if (it.id == changed) fresh else it } }
    }

    fun applyLocal(item: BaseItem) { if (item.id == id) this.item = item }

    private suspend fun <T> safe(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
        if (e.isUnauthorized) throw e
        null
    }
}
