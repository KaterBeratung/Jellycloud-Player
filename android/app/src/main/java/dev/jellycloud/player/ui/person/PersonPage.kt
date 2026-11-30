package dev.jellycloud.player.ui.person

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.design.GlassBackButton
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.ThumbCard
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.ui.detail.ExpandableText
import dev.jellycloud.player.ui.detail.WithItemActions
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

// Seite einer Person (Vorlage: PersonView.swift der Apple-App, person.js der Windows-App): Foto, Name, Lebensdaten, wie viel von ihr in der eigenen
// Bibliothek liegt, Biografie, und ihre Titel der Mediathek als Reihen (Filme, Serien, Folgen mit Gastrollen). Fehlen Biografie und Daten, bittet die
// App den Server einmal, sie nachzuladen (Jellyfin holt sie erst bei Bedarf; nur mit Rechten eines Administrators). Mit Seerr kommen in K11 die uebrige
// Filmografie und fehlende Angaben dazu (`PersonRules.rows`, `fillGaps`).

class PersonStore(val id: String) {
    var profile by mutableStateOf<PersonRules.Profile?>(null)
        private set
    var items by mutableStateOf(emptyList<BaseItem>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadedKey: String? = null

    /** Angaben und Titel zugleich; fehlen Biografie und Daten, einmal nachladen lassen und neu lesen. Wirft nur bei 401. */
    suspend fun load(client: JellyfinClient, imageWidth: Int) {
        val (person, list) = coroutineScope {
            val p = async { safe { client.getPerson(id) } }
            val l = async { safe { client.getPersonItems(id) } }
            p.await() to l.await()
        }
        if (person != null) profile = PersonRules.fillGaps(profile(client, person, imageWidth), profile)
        if (list != null) items = list
        error = if (person == null && list == null && profile == null) error ?: "Die Angaben zu dieser Person ließen sich nicht laden." else null
        loaded = true
        if (person != null && person.overview.isNullOrBlank() && person.premiereDate == null && safe { client.refreshPerson(id) } == true) {
            // Der Server fragt dafuer TMDB und braucht einige Sekunden
            repeat(8) {
                delay(1_500)
                val fresh = safe { client.getPerson(id) }
                if (fresh != null && (!fresh.overview.isNullOrBlank() || fresh.premiereDate != null)) {
                    profile = PersonRules.fillGaps(profile(client, fresh, imageWidth), profile)
                    return
                }
            }
        }
    }

    private fun profile(client: JellyfinClient, p: BaseItem, width: Int) =
        PersonRules.fromLibrary(p, p.imageTags?.primary?.let { client.artwork.url(p.id, tag = it, maxWidth = width) })

    private suspend fun <T> safe(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
        if (e.isUnauthorized) throw e
        error = e.message
        null
    }
}

@Composable
fun PersonPage(page: Page.Person) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val c = client ?: return
    val store = retained("person") { PersonStore(page.id) }
    val list = retained("personList") { LazyListState() }
    val photoWidth = if (layout.isTablet) 190.dp else 124.dp
    suspend fun guarded(work: suspend () -> Unit) { try { work() } catch (e: JellyfinError) { if (e.isUnauthorized) model.sessionExpired(c) } }
    // Nicht bei jeder Rueckkehr von einer Detailseite; nach einer Wiedergabe still neu (Stand der Karten)
    LaunchedEffect(c, refresh, ended) {
        val key = "${c.userId}|$refresh|$ended"
        if (store.loadedKey != key) { store.loadedKey = key; guarded { store.load(c, (photoWidth.value * 3).toInt()) } }
    }
    LaunchedEffect(c) { model.itemChanged.collect { id -> if (store.items.any { it.id == id }) guarded { store.load(c, (photoWidth.value * 3).toInt()) } } }

    val name = store.profile?.name?.takeIf { it.isNotEmpty() } ?: page.name.orEmpty()
    val rows = remember(store.items) { PersonRules.rows<Nothing>(store.items, null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 0.dp)) {
            item("top") { Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars).height(64.dp)) }
            item("header") { Header(name, store, photoWidth, Modifier.appearRise(0)) }
            store.profile?.biography?.takeIf { it.isNotEmpty() }?.let { bio ->
                item("bio") {
                    Column(Modifier.appearRise(1).padding(start = layout.pad, end = layout.pad, top = 30.dp).widthIn(max = if (layout.isTablet) layout.readable else androidx.compose.ui.unit.Dp.Infinity),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Biografie", style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
                        ExpandableText(bio)
                    }
                }
            }
            when {
                store.error != null && rows.isEmpty() && store.profile == null -> item("error") {
                    PageStatus(PageState.Failed("Person nicht geladen", store.error.orEmpty()) { guarded { store.load(c, (photoWidth.value * 3).toInt()) } },
                        Modifier.fillMaxWidth().height(320.dp))
                }
                store.loaded && rows.isEmpty() -> item("empty") {
                    Text("Von $name gibt es nichts in deiner Bibliothek.", style = JcType.subheadline, color = theme.muted,
                        modifier = Modifier.padding(horizontal = layout.pad, vertical = 30.dp))
                }
            }
            itemsIndexed(rows, key = { _, r -> "row-" + r.key }) { index, row ->
                if (row is PersonRules.Row.Library) LibraryRow(PersonRules.rowTitle(row.key), row.items, row.thumbs, Modifier.appearRise(index + 2))
            }
            item("end") { BottomBarSpace() }
        }
        GlassBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
}

@Composable
private fun Header(name: String, store: PersonStore, photoWidth: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = layout.pad), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Box(
            Modifier.size(photoWidth, photoWidth * 1.5f).shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                .clip(shape).background(theme.surface2).border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), shape),
            contentAlignment = Alignment.Center,
        ) {
            // Ohne Foto die Initialen wie in der Besetzung, nicht das Film-Symbol
            Text(name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), color = theme.muted,
                fontSize = (photoWidth.value * 0.3f).sp, fontWeight = FontWeight.SemiBold)
            store.profile?.image?.let { RemoteImage(it, Modifier.fillMaxSize(), bare = true) }
        }
        Column(Modifier.weight(1f).padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = JcType.largeTitle.copy(fontSize = if (layout.isTablet) 40.sp else 30.sp, lineHeight = if (layout.isTablet) 44.sp else 34.sp),
                color = theme.text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            // In der Sprache der Oberflaeche (Deutsch), nicht der des Geraets: sonst stuenden englische Zeilen zwischen deutschen
            PersonRules.facts(store.profile).forEach { Text(it, style = JcType.subheadline, color = theme.muted) }
            if (store.loaded) PersonRules.libraryBadge(store.items)?.let { badge ->
                Text(badge, style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.text,
                    modifier = Modifier.padding(top = 4.dp).background(theme.text.copy(alpha = 0.1f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
    }
}

/** Eine Reihe von Titeln der Mediathek (Filme und Serien als Plakate, Folgen breit). */
@Composable
private fun LibraryRow(title: String, items: List<BaseItem>, thumbs: Boolean, modifier: Modifier) {
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    Column(modifier.fillMaxWidth().padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, Modifier.padding(horizontal = layout.pad))
        LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
            items(items, key = { it.id }) { item ->
                WithItemActions(item) { long ->
                    val open = { nav.push(Page.Detail(item.id, item.cardTitle)) }
                    if (thumbs) ThumbCard(item, onLongClick = long, onClick = open) else PosterCard(item, onLongClick = long, onClick = open)
                }
            }
        }
    }
}
