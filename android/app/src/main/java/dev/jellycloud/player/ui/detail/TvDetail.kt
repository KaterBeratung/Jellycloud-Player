package dev.jellycloud.player.ui.detail

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.design.CardImage
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.PlayedMark
import dev.jellycloud.player.design.ProgressBar
import dev.jellycloud.player.design.TvBackdrop
import dev.jellycloud.player.design.TvRowScroll
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.cardClick
import dev.jellycloud.player.design.cardPress
import dev.jellycloud.player.design.resultSwap

// Detailseite auf dem Fernseher (Plan 8 T2, Vorbild Google TV und Swiftly Player): Bild oben rechts, das nach links und unten auslaeuft; links Titel
// (Logo), Angaben, Tags, drei Zeilen Handlung, eine Reihe Knoepfe (Abspielen, Gesehen, Favorit, ..., Mehr) und die Spuren als Knoepfe (Tafel). Der
// erste Bildschirm zeigt alles, was man zum Abspielen braucht; darunter Staffeln, Folgen als Querformat-Karten, Besetzung, Aehnliche, Informationen.

@Composable
internal fun TvDetailTop(
    shown: BaseItem, store: DetailStore, sources: List<MediaSource>, source: MediaSource?, audio: MediaStream?, audioIndex: Int?, subtitleIndex: Int,
    onToggle: (DetailStore.Toggle) -> Unit,
) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val backdropItem = backdropSource(shown, store)
    val backdrop = remember(backdropItem.id) { artwork?.backdrop(backdropItem, 1280) }
    val logo = remember(shown.id) { if (shown.isEpisode) null else artwork?.logo(shown, 700) }
    val target = rememberPlayTarget(shown, store)
    // So hoch wie sein Inhalt (das Bild bestimmt die Hoehe nicht): darunter schauen Staffeln und Folgen (bzw. Besetzung) schon auf dem ersten
    // Bildschirm hervor
    Box(Modifier.fillMaxWidth()) {
        TvBackdrop(backdrop, Modifier.matchParentSize())
        Column(
            Modifier.padding(start = layout.pad, end = layout.pad, top = 112.dp, bottom = 16.dp).widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shown.isEpisode) {
                Text(shown.seriesName.orEmpty(), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.muted, maxLines = 1)
                Text(shown.name.orEmpty(), style = JcType.title, color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() })
            } else {
                LogoTitle(logo?.url, shown.name.orEmpty(), width = 280.dp, height = 72.dp) {
                    Text(shown.name.orEmpty(), style = JcType.largeTitle, color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() })
                }
            }
            val meta = metaLine(shown, store.parts?.totalSeconds)
            if (meta.isNotEmpty()) Text(meta, style = JcType.subheadline, color = theme.muted)
            DetailTags(shown, store, source, audio)
            shown.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = JcType.body, color = theme.text.copy(alpha = 0.85f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (shown.isMovie || shown.isEpisode || shown.isSeries || shown.isCollection) PlayButton(shown, target, store, audioIndex, subtitleIndex)
                ActionButtons(shown, onToggle)
            }
            if (store.detailsReady && (shown.isMovie || shown.isEpisode) && source != null) {
                Selectors(shown, sources, source, audioIndex, subtitleIndex, store, Modifier)
            }
        }
    }
}

/**
 * Folgen einer Staffel als Querformat-Karten nebeneinander; Auswaehlen spielt die Folge, langes Druecken oeffnet ihr Menue. Eine andere Staffel
 * (Apple 115.5): die Reihe blendet aus und nimmt keinen Fokus mehr an, bis die neue da ist; deren Karten treten gestaffelt auf, die Reihe beginnt vorn.
 */
@Composable
internal fun TvEpisodeRow(store: DetailStore, arrival: EpisodeArrival, retry: suspend () -> Unit) {
    val layout = LocalLayout.current
    val shownFor = store.episodesFor
    val swapping = store.seasonSwapping
    if (store.episodes.isEmpty()) return EpisodesNote(store, swapping, retry, Modifier.padding(horizontal = layout.pad, vertical = 8.dp))
    Box(Modifier.fillMaxWidth()) {
        key(shownFor) {
            TvRowScroll {
                LazyRow(Modifier.padding(vertical = 8.dp).resultSwap(swapping), contentPadding = PaddingValues(horizontal = layout.pad),
                    horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                    itemsIndexed(store.episodes, key = { _, e -> "ep-" + e.id }) { i, e ->
                        WithItemActions(e) { long -> EpisodeCard(e, long, Modifier.appearRise(i, enabled = arrival.rises(shownFor, e.id))) }
                    }
                }
            }
        }
        SeasonSwapSpinner(swapping)
    }
}

@Composable
private fun EpisodeCard(e: BaseItem, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val play = LocalPlayItem.current
    val width = LocalLayout.current.landscapeWidth
    val image = remember(e.id, e.imageTags, artwork) { artwork?.thumb(e, 640) }
    val interaction = remember { MutableInteractionSource() }
    val title = listOfNotNull(e.indexNumber?.let { "$it." }, e.name).joinToString(" ")
    Column(modifier.width(width).cardClick(interaction, title.ifEmpty { e.id }, { play(PlayRequest(e)) }, onLongClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CardImage(image, width, width * 9f / 16f, e.name, Modifier.cardPress(interaction)) {
            val p = e.userData?.playedPercentage
            if (p != null && p > 0 && p < 100) ProgressBar((p / 100).toFloat(), Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp))
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { PlayedMark(e) }
        }
        Text(title, style = JcType.cardTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Format.runtime(e.runtimeSeconds)?.let { Text(it, style = JcType.cardDetail, color = theme.muted, maxLines = 1) }
        e.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.caption, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}
