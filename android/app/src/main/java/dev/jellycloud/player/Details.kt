package dev.jellycloud.player

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun Details(s: Session, id: String, refresh: Int, back: () -> Unit, open: (Title) -> Unit, play: (Title) -> Unit) {
    val result = load(id, refresh) { Catalog.detail(s, id) }
    val item = result.data
    var selectedSeason by rememberSaveable(id) { mutableStateOf("") }
    val seasons = if (item?.type == "Series") load(id to "seasons", refresh) { Catalog.children(s, id, "Series") } else null
    val season = when (item?.type) {
        "Season" -> item
        "Series" -> seasons?.data?.let { all -> all.firstOrNull { it.id == selectedSeason } ?: all.firstOrNull() }
        else -> null
    }
    val episodes = if (season != null) load(season.id to "episodes", refresh) { Catalog.children(s, season.id, "Season") } else null
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        BackLine("Details", back)
        if (result.failed) Notice("Details konnten nicht geladen werden.", result::retry)
        else if (item == null) Loading()
        else LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("header") {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val height = (maxWidth * .82f).coerceIn(240.dp, 345.dp)
                    Box(Modifier.fillMaxWidth().heightIn(min = height).background(Panel), contentAlignment = Alignment.BottomStart) {
                        Artwork(s, item, 720, Modifier.matchParentSize())
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .28f), Night))))
                        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 36.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            val metadata = listOfNotNull(mediaKind(item.type), item.durationMs.takeIf { it > 0 }?.let(::durationText))
                            Text(metadata.joinToString("  ·  "), color = Color.White, style = MaterialTheme.typography.labelLarge)
                            Text(item.name, Modifier.semantics { heading() }, color = Color.White,
                                style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (item.playable()) item("play") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayButton(item, play)
                    if (item.positionMs > 0 && item.durationMs > item.positionMs) {
                        Text("Noch " + durationText(item.durationMs - item.positionMs), color = Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (!item.overview.isNullOrBlank()) item("overview") {
                Text(item.overview.orEmpty(), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge, color = Muted)
            }
            if (seasons != null) {
                item("seasons") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel("Staffeln")
                        val available = seasons.data
                        when {
                            seasons.failed -> Notice("Staffeln konnten nicht geladen werden.", seasons::retry)
                            available == null -> Loading()
                            available.isEmpty() -> Notice("Keine Staffeln vorhanden.")
                            else -> LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(available, key = { it.id }) { entry ->
                                    FilterChip(selected = entry.id == season?.id, onClick = { selectedSeason = entry.id }, label = { Text(entry.name) })
                                }
                            }
                        }
                    }
                }
            }
            if (episodes != null) {
                item("episodes") { SectionLabel("Folgen") }
                val available = episodes.data
                when {
                    episodes.failed -> item { Notice("Folgen konnten nicht geladen werden.", episodes::retry) }
                    available == null -> item { Loading() }
                    available.isEmpty() -> item { Notice("Keine Folgen vorhanden.") }
                    else -> itemsIndexed(available, key = { _, episode -> "ep-" + episode.id }) { _, episode ->
                        Episode(s, episode, open, play)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold)
}

@Composable
private fun Episode(s: Session, item: Title, open: (Title) -> Unit, play: (Title) -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClickLabel = "Folgendetails öffnen") { open(item) }.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.width(88.dp).aspectRatio(16f / 10).clip(RoundedCornerShape(7.dp)), contentAlignment = Alignment.BottomStart) {
                Artwork(s, item, 256, Modifier.fillMaxSize())
                if (item.progress() > 0) Box(Modifier.fillMaxWidth(item.progress()).height(3.dp).background(Lilac))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.durationMs > 0) Text(durationText(item.durationMs), color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        val action = if (item.positionMs > 0) " fortsetzen" else " abspielen"
        IconButton({ play(item) }, Modifier.semantics { contentDescription = item.name + action }) {
            Glyph("Play", Modifier.size(18.dp), Lilac)
        }
    }
}
