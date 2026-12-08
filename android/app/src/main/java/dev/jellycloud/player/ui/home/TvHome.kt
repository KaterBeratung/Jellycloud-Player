package dev.jellycloud.player.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.TvBackdrop
import dev.jellycloud.player.design.TvScroll
import dev.jellycloud.player.design.snapRow
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import kotlinx.coroutines.delay

// Startseite auf dem Fernseher (Plan 8 T2, Vorbild Google TV und Swiftly Player): oben ein Kopfbereich zum Titel mit dem Fokus (Bild oben rechts,
// links Reihe, Logo oder Titel, Angaben, Handlung), darunter die Reihen; die Reihe mit dem Fokus rueckt an den oberen Rand ihres Bereichs. Ohne Fokus
// in den Reihen (Fokus in der Leiste oben) zeigt der Kopfbereich die Folien des Banners, alle 8 s die naechste.

/** Was der Kopfbereich zeigt: ein Titel der Mediathek oder von Seerr. */
@Immutable
internal data class Spotlight(
    val key: String,
    val label: String?,
    val title: String,
    val logo: String?,
    val backdrop: Artwork.Image?,
    val meta: String,
    val tags: List<MediaTag>,
    val overview: String?,
    /** Altersfreigabe als Marke neben den Angaben (Apple TV `TVRatingBadge`). */
    val badge: String? = null,
) {
    companion object {
        fun of(item: BaseItem, label: String?, artwork: Artwork?): Spotlight = Spotlight(
            key = "item-" + item.id,
            label = label,
            title = if (item.isEpisode) item.seriesName ?: item.name.orEmpty() else item.name.orEmpty(),
            logo = artwork?.logo(item, 700)?.url,
            backdrop = artwork?.backdrop(item, 1280),
            meta = if (item.isEpisode) listOf(Format.episodeLabel(item), kindLine(item)).filter { it.isNotEmpty() }.joinToString(" · ") else kindLine(item),
            tags = MediaTags.cardTags(item),
            overview = item.overview?.takeIf { it.isNotBlank() },
            badge = item.officialRating?.takeIf { it.isNotBlank() },
        )

        fun of(result: SeerrResult, label: String?): Spotlight = Spotlight(
            key = "seerr-" + result.key,
            label = label,
            title = result.title,
            logo = null,
            backdrop = SeerrClient.imageUrl("w1280", result.backdropPath)?.let { Artwork.Image(it, null) },
            meta = listOfNotNull(result.year?.toString(), Format.kindName(if (result.isMovie) "Movie" else "Series"), Format.rating(result.rating).takeIf { it.isNotEmpty() })
                .joinToString(" · "),
            tags = emptyList(),
            overview = result.overview.takeIf { it.isNotBlank() },
        )
    }
}

/**
 * Angaben im Kopfbereich des Fernsehers (Apple TV `kindLine`, Jahr und Bewertung seit Build 110): "Film · 2024 · Animation · Abenteuer · ★ 8.1"; die
 * Altersfreigabe steht daneben als Marke (`Spotlight.badge`).
 */
internal fun kindLine(item: BaseItem): String = buildList {
    add(Format.kindName(item.type))
    item.productionYear?.let { add(it.toString()) }
    addAll(item.genres.orEmpty().filter { it.isNotBlank() }.take(2))
    item.communityRating?.let { r -> Format.rating(r).takeIf { it.isNotEmpty() }?.let { add(it) } }
}.joinToString(" · ")

/** Altersfreigabe als umrandete Marke (Apple TV `TVRatingBadge`), in der Farbe der Angaben daneben. */
@Composable
private fun RatingBadge(text: String) {
    val ink = LocalTheme.current.text.copy(alpha = 0.85f)
    Text(text, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1,
        modifier = Modifier.border(1.dp, ink.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** Der Titel mit dem Fokus in den Reihen; null, solange der Fokus nicht in ihnen liegt. */
internal class SpotlightState {
    var focused by mutableStateOf<Spotlight?>(null)
}

/** Hoehe des Kopfbereichs: Reihe, Logo, Angaben und zwei Zeilen Handlung; darunter passt eine Reihe Plakate ganz. */
private val SpotlightHeight = 156.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvHome(store: HomeStore, list: LazyListState) {
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val spotlight = remember { SpotlightState() }
    val slides = store.slides
    var slide by remember { mutableIntStateOf(0) }
    val idle = spotlight.focused == null
    LaunchedEffect(slides.size, idle) {
        while (idle && slides.size > 1) {
            delay(8_000)
            slide = (slide + 1) % slides.size
        }
    }
    // Geht der Fokus in die obere Leiste, stehen die Reihen wieder am Anfang (Apple: der Banner kommt zurueck)
    dev.jellycloud.player.ui.shell.TvTopOnBar(list)
    val shown = spotlight.focused
        ?: slides.getOrNull(slide % slides.size.coerceAtLeast(1))?.let { Spotlight.of(it.item, it.label, artwork) }
        ?: store.rows.firstOrNull()?.items?.firstOrNull()?.let { Spotlight.of(it, store.rows.first().title, artwork) }
    Box(Modifier.fillMaxSize()) {
        TvBackdrop(shown?.backdrop)
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(LocalChromeInsets.current.top))
            SpotlightInfo(shown, Modifier.padding(horizontal = layout.pad).height(SpotlightHeight).testTag("tvSpotlight"))
            // Die Reihe mit dem Fokus rueckt selbst nach oben (snapRow); verlaesst der Fokus die Reihen, zeigt der Kopfbereich wieder das Banner
            CompositionLocalProvider(LocalBringIntoViewSpec provides TvScroll.Manual) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().onFocusChanged { if (!it.hasFocus) { spotlight.focused = null; store.focusedRow = null } }, state = list) {
                    itemsIndexed(store.rows, key = { _, r -> r.id }) { index, row ->
                        // Die Reihe mit dem Fokus behaelt beim Neuladen ihre Karten (`HomeStore.revised`), der Fokus bleibt auf seiner Karte
                        HomeRowView(row, Modifier.snapRow(list, index).onFocusChanged { if (it.hasFocus) store.focusedRow = row.id }, spotlight)
                    }
                    item("footer") { Spacer(Modifier.height(27.dp)) }
                }
            }
        }
    }
}

/** Reihe, Logo oder Titel, Angaben mit Tags, zwei Zeilen Handlung; blendet beim Wechsel kurz ueber. */
@Composable
private fun SpotlightInfo(shown: Spotlight?, modifier: Modifier) {
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    // Unten ausgerichtet: die Handlung steht immer direkt ueber den Reihen, ob mit oder ohne Namen der Reihe darueber
    AnimatedContent(shown, modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart, contentKey = { it?.key }, label = "spotlight",
        transitionSpec = { if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0)) else fadeIn(tween(220)) togetherWith fadeOut(tween(150)) }) { s ->
        if (s == null) return@AnimatedContent Box(Modifier.fillMaxSize())
        // wrapContentWidth: AnimatedContent gibt die volle Breite als Mindestbreite weiter, sonst griffe widthIn nicht. Nur die Handlung ist auf 460 dp
        // begrenzt (zwei lesbare Zeilen); die Angaben mit Freigabe und Tags duerfen breiter sein (seit 1.2.46 mit Art, Genres und Bewertung)
        Column(Modifier.wrapContentWidth(Alignment.Start), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.label?.let { Text(it, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = theme.muted, maxLines = 1) }
            LogoTitle(s.logo, s.title, width = 220.dp, height = 52.dp) {
                Text(s.title, style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, lineHeight = 34.sp), color = theme.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 460.dp).semantics { heading() })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s.meta.isNotEmpty()) Text(s.meta, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = theme.text.copy(alpha = 0.85f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                s.badge?.let { RatingBadge(it) }
                MediaTagRow(s.tags, limit = 3)
            }
            s.overview?.let { Text(it, style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp), color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 460.dp)) }
        }
    }
}
