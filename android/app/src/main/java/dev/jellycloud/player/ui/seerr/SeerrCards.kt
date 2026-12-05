package dev.jellycloud.player.ui.seerr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.RowTitle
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

/** Eine waagerechte Reihe von Seerr-Titeln mit Ueberschrift. */
@Composable
fun SeerrRow(title: String, results: List<SeerrResult>, modifier: Modifier = Modifier, detail: (SeerrResult) -> String? = { null }, onOpen: (SeerrResult) -> Unit) {
    val layout = LocalLayout.current
    Column(modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                items(results, key = { it.key }) { r -> SeerrPosterCard(r, detail = detail(r)) { onOpen(r) } }
            }
        }
    }
}

/** Unter dem Titel einer Karte der Filmografie: Jahr und Rolle bzw. Aufgabe. */
fun creditDetail(r: SeerrResult): String = listOfNotNull(r.year?.toString(), PersonRules.roleLabel(r.roles).ifEmpty { Format.kindName(if (r.isMovie) "Movie" else "Series") })
    .joinToString(" · ")

/**
 * Oeffnet einen Seerr-Titel (Vorlage: SeerrTitleOpening.swift): liegt er (auch teilweise) in der Mediathek, seine Detailseite dort (Abgleich nur ueber
 * die TMDB-Nummer); sonst seine Seite bei Seerr. Ein Oeffnen zur Zeit: ein weiteres Antippen ersetzt das laufende; ist man inzwischen anderswo, bleibt
 * es ohne Wirkung.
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
                try { client.itemByTmdb(r.id, r.isMovie) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                    if (e.isUnauthorized) model.sessionExpired(client)
                    null
                }
            } else null
            if (nav.tab != tab || nav.stack().size != depth) return@launch
            if (item != null) nav.push(Page.Detail(item.id, item.cardTitle)) else nav.push(Page.SeerrTitle(r.mediaType, r.id, r.title))
        }
    }
}
