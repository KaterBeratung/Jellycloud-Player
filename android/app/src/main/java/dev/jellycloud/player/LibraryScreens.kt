package dev.jellycloud.player

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal class Load<T> {
    var data by mutableStateOf<T?>(null)
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
    fun retry() { attempt++ }
}

@Composable
internal fun <T> load(key: Any, refresh: Int, fetch: suspend () -> T): Load<T> {
    val result = remember(key) { Load<T>() }
    LaunchedEffect(key, refresh, result.attempt) {
        result.failed = false
        try { result.data = withContext(Dispatchers.IO) { fetch() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { result.failed = true }
    }
    return result
}

internal fun mediaKind(type: String) = when (type) {
    "Series" -> "Serie"
    "Season" -> "Staffel"
    "Episode" -> "Folge"
    "Movie" -> "Film"
    "MusicVideo" -> "Musikvideo"
    else -> "Video"
}

internal fun Title.playable() = type in setOf("Movie", "Episode", "Video", "MusicVideo", "Recording", "Trailer")
internal fun Title.progress() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
internal fun durationText(ms: Long): String {
    val minutes = (ms / 60000).coerceAtLeast(1)
    return when {
        minutes < 60 -> minutes.toString() + " Min."
        minutes % 60 == 0L -> (minutes / 60).toString() + " Std."
        else -> (minutes / 60).toString() + " Std. " + (minutes % 60) + " Min."
    }
}

@Composable
internal fun Home(s: Session, refresh: Int, open: (Title) -> Unit, play: (Title) -> Unit, browse: (String) -> Unit) {
    val resume = load("resume", refresh) { Catalog.resume(s) }
    val latest = load("latest", refresh) { Catalog.latest(s) }
    val hero = resume.data?.firstOrNull() ?: latest.data?.firstOrNull()
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item("brand") { Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) { Brand() } }
        if (hero != null) item("feature") {
            Feature(s, hero, resume.data?.firstOrNull()?.id == hero.id, open, play)
        }
        item("libraries") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ browse("Movie") }, Modifier.weight(1f)) { Text("Filme") }
                OutlinedButton({ browse("Series") }, Modifier.weight(1f)) { Text("Serien") }
            }
        }
        item("resume") { Shelf("Weiterschauen", "Hier erscheinen begonnene Filme und Folgen.", s, resume, open) }
        item("latest") { Shelf("Neu hinzugefügt", "Es sind noch keine Titel verfügbar.", s, latest, open) }
    }
}

@Composable
private fun Feature(s: Session, title: Title, continuing: Boolean, open: (Title) -> Unit, play: (Title) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(22.dp))) {
        val height = (maxWidth * .91f).coerceIn(270.dp, 385.dp)
        Box(Modifier.fillMaxWidth().heightIn(min = height).background(Panel), contentAlignment = Alignment.BottomStart) {
            Artwork(s, title, 720, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .38f), Color(0xf71a1021)))))
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (continuing) "Weiterschauen" else "Neu hinzugefügt", color = Color.White,
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(title.name, color = Color.White, style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val metadata = listOfNotNull(mediaKind(title.type), title.durationMs.takeIf { it > 0 }?.let(::durationText))
                Text(metadata.joinToString("  ·  "), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (title.playable()) PlayButton(title, play)
                    FilledTonalButton({ open(title) }) { Text("Details") }
                }
            }
        }
    }
}

@Composable
internal fun PlayButton(title: Title, play: (Title) -> Unit) {
    Button({ play(title) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xfff7f3ff), contentColor = Color(0xff201925))) {
        Glyph("Play", Modifier.size(16.dp), LocalContentColor.current)
        Spacer(Modifier.width(6.dp))
        Text(if (title.positionMs > 0) "Fortsetzen" else "Abspielen")
    }
}

@Composable
private fun Shelf(label: String, empty: String, s: Session, list: Load<List<Title>>, open: (Title) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.padding(horizontal = 18.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold)
        val data = list.data
        when {
            list.failed -> Notice("Titel konnten nicht geladen werden.", list::retry)
            data == null -> Loading()
            data.isEmpty() -> Text(empty, Modifier.padding(horizontal = 18.dp), color = Muted, style = MaterialTheme.typography.bodyMedium)
            else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(data, key = { it.id }) { item -> Poster(s, item, open, Modifier.width(124.dp)) }
            }
        }
    }
}

@Composable
internal fun Poster(s: Session, item: Title, open: (Title) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.clip(shape).clickable(onClickLabel = "Details öffnen") { open(item) }.padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(shape), contentAlignment = Alignment.BottomStart) {
            Artwork(s, item, 320, Modifier.fillMaxSize())
            if (item.progress() > 0) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = .60f)))
                Box(Modifier.fillMaxWidth(item.progress()).height(4.dp).background(Lilac))
            }
        }
        Text(item.name, Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun Search(s: Session, query: String, update: (String) -> Unit, refresh: Int, open: (Title) -> Unit, showHeading: Boolean = true) {
    val focus = LocalFocusManager.current
    val term = query.trim()
    val result = load(term, refresh) {
        if (term.isEmpty()) emptyList() else { delay(300); Catalog.search(s, term) }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showHeading) Heading("Suche")
            OutlinedTextField(query, update, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Titel suchen") },
                leadingIcon = { Glyph("Search", Modifier.size(19.dp), Muted) },
                trailingIcon = if (query.isEmpty()) null else { { TextButton({ update("") }) { Text("Leeren") } } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
        }
        if (term.isNotEmpty()) key(term) { ResultGrid(s, result, "Keine passenden Titel gefunden.", open) }
    }
}

@Composable
internal fun Personal(s: Session, refresh: Int, open: (Title) -> Unit, account: () -> Unit) {
    val result = load("favorites", refresh) { Catalog.favorites(s) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Heading("Mein Jellycloud")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                .clickable(onClickLabel = "Profil öffnen", onClick = account).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph("Profile", Modifier.size(25.dp), Lilac)
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontWeight = FontWeight.SemiBold)
                    Text("Profil und Server", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("Favoriten", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        ResultGrid(s, result, "Du hast noch keine Favoriten.", open)
    }
}

@Composable
private fun ResultGrid(s: Session, result: Load<List<Title>>, empty: String, open: (Title) -> Unit) {
    val data = result.data
    when {
        result.failed -> Notice("Titel konnten nicht geladen werden.", result::retry)
        data == null -> Loading()
        data.isEmpty() -> Notice(empty)
        else -> LazyVerticalGrid(GridCells.Adaptive(114.dp), contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(data, key = { it.id }) { Poster(s, it, open) }
        }
    }
}

internal class BrowsePages {
    var list by mutableStateOf(emptyList<Title>())
    var end by mutableStateOf(false)
    var next = 0
    var lastRefresh = -1
}

@Composable
internal fun Browse(s: Session, type: String, pages: BrowsePages, refresh: Int, back: () -> Unit, open: (Title) -> Unit, showBack: Boolean = true) {
    val pageSize = 48
    val grid = rememberLazyGridState()
    var loading by remember(type) { mutableStateOf(pages.lastRefresh < 0) }
    var failed by remember(type) { mutableStateOf(false) }
    var request by remember(type) { mutableIntStateOf(0) }
    LaunchedEffect(pages, refresh, request) {
        val refreshPage = pages.lastRefresh != refresh
        if (request == 0 && !refreshPage) return@LaunchedEffect
        loading = true
        failed = false
        try {
            val start = if (refreshPage && pages.list.isNotEmpty()) {
                grid.firstVisibleItemIndex.coerceAtMost(pages.list.lastIndex) / pageSize * pageSize
            } else pages.next
            val page = withContext(Dispatchers.IO) { Catalog.browse(s, type, start, pageSize) }
            val tail = if (page.size == pageSize) pages.list.drop(start + pageSize) else emptyList()
            pages.list = (pages.list.take(start) + page + tail).distinctBy { it.id }
            if (tail.isEmpty()) {
                pages.next = start + page.size
                pages.end = page.size < pageSize
            }
            pages.lastRefresh = refresh
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        if (showBack) BackLine(if (type == "Movie") "Filme" else "Serien", back)
        LazyVerticalGrid(GridCells.Adaptive(114.dp), state = grid, contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(pages.list, key = { it.id }) { Poster(s, it, open) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    failed -> Notice("Titel konnten nicht geladen werden.", { request++ })
                    loading -> Loading()
                    pages.list.isEmpty() -> Notice("In dieser Bibliothek sind keine Titel verfügbar.")
                    !pages.end -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        OutlinedButton({ if (!loading) { loading = true; request++ } }) { Text("Weitere laden") }
                    }
                }
            }
        }
    }
}
