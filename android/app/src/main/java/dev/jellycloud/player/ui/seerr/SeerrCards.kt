package dev.jellycloud.player.ui.seerr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.LibraryMatch
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Plakat eines Seerr-Titels mit seinem Stand (Bild von TMDB). `detail`: Angabe unter dem Titel (Jahr, Rolle, Staffeln). */
@Composable
fun SeerrPosterCard(result: SeerrResult, modifier: Modifier = Modifier, width: Dp = LocalLayout.current.posterWidth, detail: String? = null,
                    busy: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val image = remember(result.posterPath) { SeerrClient.imageUrl("w342", result.posterPath)?.let { Artwork.Image(it, null) } }
    val tags = remember(result.status) { listOfNotNull(MediaTags.seerrAvailability(result.status)) }
    PosterCard(result.title, detail ?: result.year?.toString(), image, modifier, width, tags, busy = busy, onLongClick = onLongClick, onClick = onClick)
}

/** Eine waagerechte Reihe von Seerr-Titeln mit Ueberschrift. `cards` (Fernseher): ihr Fokusgedaechtnis, wo derselbe Titel in mehreren Reihen stehen kann. */
@Composable
fun SeerrRow(
    title: String, results: List<SeerrResult>, modifier: Modifier = Modifier, detail: (SeerrResult) -> String? = { null }, cards: CardFocusList? = null,
    onOpen: (SeerrResult) -> Unit,
) {
    val layout = LocalLayout.current
    Column(modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(Modifier.cardFocusList(cards, results.map { it.key }), contentPadding = PaddingValues(horizontal = layout.pad),
                horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                itemsIndexed(results, key = { _, r -> r.key }) { i, r -> SeerrPosterCard(r, Modifier.cardFocusSlot(cards, r.key, i), detail = detail(r)) { onOpen(r) } }
            }
        }
    }
}

/** Unter dem Titel einer Karte der Filmografie: Jahr und Rolle bzw. Aufgabe. */
fun creditDetail(r: SeerrResult): String = listOfNotNull(r.year?.toString(), PersonRules.roleLabel(r.roles).ifEmpty { Format.kindName(if (r.isMovie) "Movie" else "Series") })
    .joinToString(" · ")

/**
 * Oeffnet einen Seerr-Titel (Vorlage: SeerrTitleOpening.swift): liegt er (auch teilweise) in der Mediathek, seine Detailseite dort; sonst seine Seite bei
 * Seerr. Gesucht wird zuerst ueber die TMDB-Nummer; fand sie nichts, ueber die uebrigen Wege wie "Zur Serie" der Seerr-Seite (`thorough`). Ein Oeffnen zur
 * Zeit: ein weiteres Antippen ersetzt das laufende; ist man inzwischen anderswo, bleibt es ohne Wirkung.
 */
class SeerrOpening(private val scope: CoroutineScope) {
    private var job: Job? = null

    fun open(r: SeerrResult, model: AppModel, nav: Navigator) {
        job?.cancel()
        val depth = nav.stack().size
        val tab = nav.tab
        job = scope.launch {
            val client = model.client.value
            val item = if (SeerrState.isPresent(r.status) && client != null) {
                try {
                    client.itemByTmdb(r.id, r.isMovie) ?: thorough(r, model)
                } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                    if (e.isUnauthorized) model.sessionExpired(client)
                    null
                }
            } else null
            if (nav.tab != tab || nav.stack().size != depth) return@launch
            if (item != null) nav.push(Page.Detail(item.id, item.cardTitle)) else nav.push(Page.SeerrTitle(r.mediaType, r.id, r.title))
        }
    }

    /**
     * Die uebrigen Wege zum Eintrag der Mediathek (Kennung von Seerr, TVDB, IMDb, Name und Jahr; `LibraryMatch.remaining`), wenn die TMDB-Nummer nichts fand
     * und Seerr den Titel auch in seinen Einzelheiten vorhanden nennt (Apple 116.7, `thoroughLibraryItem`). Jellyfin fuehrt Serien oft nur mit TVDB-Nummer:
     * bis 1.2.69 ging dann die Seite bei Seerr auf, auch ueber die Mitteilung "verfügbar". Ohne Seerr oder bei einem Fehler dort: null (dann die Seerr-Seite).
     */
    private suspend fun thorough(r: SeerrResult, model: AppModel): BaseItem? {
        val client = model.client.value ?: return null
        val seerr = model.seerr.client.value ?: return null
        val details = try { seerr.details(r.mediaType, r.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        if (!SeerrState.isPresent(details.status)) return null
        val steps = LibraryMatch.remaining(r.id, details.title, details.year, details.library)
        if (steps.isEmpty()) return null
        return client.libraryItem(steps, r.isMovie, r.id)?.first
    }
}
