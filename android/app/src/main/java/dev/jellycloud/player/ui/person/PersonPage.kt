package dev.jellycloud.player.ui.person

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.design.ImageBackButton
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TvGlassPanel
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
import dev.jellycloud.player.ui.shell.TopVeil
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrPerson
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.seerr.SeerrRow
import dev.jellycloud.player.ui.seerr.creditDetail
import dev.jellycloud.player.ui.seerr.seerrHint

// Seite einer Person (Vorlage: PersonView.swift der Apple-App, person.js der Windows-App): Foto, Name, Lebensdaten, wie viel von ihr in der eigenen
// Bibliothek liegt, Biografie, und ihre Titel der Mediathek als Reihen (Filme, Serien, Folgen mit Gastrollen). Fehlen Biografie und Daten, bittet die
// App den Server einmal, sie nachzuladen (Jellyfin holt sie erst bei Bedarf; nur mit Rechten eines Administrators). Mit Seerr kommen in K11 die uebrige
// Filmografie und fehlende Angaben dazu (`PersonRules.rows`, `fillGaps`).

/** Eine Seite fuer beide Wege: `id` (Kennung der Mediathek) oder `seerrId` (TMDB-Nummer einer Person eines Seerr-Titels). */
class PersonStore(val id: String?, val seerrId: Int? = null, private val seerrExpired: (SeerrClient) -> Unit = {}) {
    var profile by mutableStateOf<PersonRules.Profile?>(null)
        private set
    var items by mutableStateOf(emptyList<BaseItem>())
        private set
    /** Filmografie aus Seerr; null ohne Seerr oder wenn Seerr die Person nicht kennt. */
    var filmography by mutableStateOf<PersonRules.Filmography<SeerrResult>?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Ergaenzt aus Seerr: die Filmografie, und Biografie, Daten und Bild nur, wo sie fehlen. Ohne Seerr oder Nummer geschieht nichts. */
    suspend fun extendFromSeerr(seerr: SeerrClient?, tmdbId: Int?) {
        if (seerr == null || tmdbId == null || tmdbId <= 0) return
        coroutineScope {
            val credits = async { quiet(seerr) { filmography(tmdbId) } }
            val person = if (PersonRules.hasGaps(profile)) quiet(seerr) { person(tmdbId) } else null
            credits.await()?.let { filmography = it }
            if (person != null) profile = PersonRules.fillGaps(profile, seerrProfile(person))
        }
    }

    private fun seerrProfile(p: SeerrPerson) = PersonRules.fromSeerr(p.name, p.biography, p.birthday, p.deathday, p.placeOfBirth, SeerrClient.imageUrl("h632", p.profilePath))

    private var asked: SeerrClient? = null

    /** Person eines Seerr-Titels: Angaben und Filmografie von Seerr; dazu ihre Titel der Mediathek, wenn die Mediathek dieselbe Person kennt (TMDB-Nummer). */
    suspend fun loadFromSeerr(seerr: SeerrClient?, client: JellyfinClient) {
        val tmdb = seerrId ?: return
        if (seerr == null) return // das sagt die Seite (`seerrHint`)
        // Neu angemeldet: der Grund der vorigen Anmeldung gilt nicht mehr
        if (asked !== seerr) { asked = seerr; if (profile == null) { error = null; loaded = false } }
        coroutineScope {
            val credits = async { quiet(seerr) { filmography(tmdb) } }
            val person = quiet(seerr, { error = ConnectionTrouble.pageError(it, "Person") }) { person(tmdb) }
            if (person != null) { profile = seerrProfile(person); error = null }
            credits.await()?.let { filmography = it }
            loaded = true
            val libraryPerson = client.personByTmdb(tmdb, person?.name ?: profile?.name.orEmpty())
            if (libraryPerson != null) safe { client.getPersonItems(libraryPerson.id) }?.let { items = it }
        }
    }

    /** Angaben und Titel zugleich; fehlen Biografie und Daten, einmal nachladen lassen und neu lesen. Wirft nur bei 401. */
    suspend fun load(client: JellyfinClient, imageWidth: Int, seerr: SeerrClient? = null) {
        if (id == null) return loadFromSeerr(seerr, client)
        val (person, list) = coroutineScope {
            val p = async { safe { client.getPerson(id) } }
            val l = async { safe { client.getPersonItems(id) } }
            p.await() to l.await()
        }
        if (person != null) profile = PersonRules.fillGaps(profile(client, person, imageWidth), profile)
        if (list != null) items = list
        // Fehlen die Titel, sagt die Seite das (bis 1.2.127 stand "gibt es nichts in deiner Bibliothek" da, obwohl nur die Anfrage scheiterte)
        error = if (list == null && items.isEmpty()) error ?: UiLanguage.text("Die Angaben zu dieser Person ließen sich nicht laden.", "The details for this person couldn’t be loaded.") else null
        loaded = true
        extendFromSeerr(seerr, person?.tmdbId?.toIntOrNull())
        if (person != null && person.overview.isNullOrBlank() && person.premiereDate == null && profile?.biography.isNullOrEmpty() && safe { client.refreshPerson(id) } == true) {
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

    /** Das Laden brach mit 401 ab, und die Anmeldung gilt doch (`AppModel.refused`). */
    fun fail(e: JellyfinError) {
        error = ConnectionTrouble.pageError(e, "Person")
        loaded = true
    }

    /** Eine Frage an Seerr; ohne Antwort null. Nimmt es die Anmeldung nicht mehr an, erfaehrt es die App (bis 1.2.128 blieb es still). */
    private suspend fun <T> quiet(seerr: SeerrClient, failed: (Exception) -> Unit = {}, ask: suspend SeerrClient.() -> T): T? =
        try { seerr.ask() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if ((e as? SeerrError)?.status == 401) seerrExpired(seerr)
            failed(e)
            null
        }

    private fun profile(client: JellyfinClient, p: BaseItem, width: Int) =
        PersonRules.fromLibrary(p, p.imageTags?.primary?.let { client.artwork.url(p.id, tag = it, maxWidth = width) })

    private suspend fun <T> safe(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
        if (e.isUnauthorized) throw e
        error = ConnectionTrouble.pageError(e, "Person")
        null
    }
}

@Composable
fun PersonPage(page: Page.Person) = PersonPage(page.id, null, page.name)

@Composable
fun PersonPage(page: Page.SeerrPerson) = PersonPage(null, page.tmdbId, page.name)

@Composable
private fun PersonPage(libraryId: String?, seerrId: Int?, pageName: String?) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val seerrClient by model.seerr.client.collectAsState()
    val seerrTick by model.seerr.requestsTick.collectAsState()
    val c = client ?: return
    val store = retained("person") { PersonStore(libraryId, seerrId, model.seerr::sessionExpired) }
    val list = retained("personList") { LazyListState() }
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    val photoWidth = if (layout.isTablet) 190.dp else 124.dp
    suspend fun guarded(work: suspend () -> Unit) { try { work() } catch (e: JellyfinError) { model.refused(c, e)?.let(store::fail) } }
    // Nicht bei jeder Rueckkehr von einer Detailseite; nach einer Wiedergabe und einer Anfrage still neu (Stand der Karten)
    val reload = loadInStack("person", listOf(c.userId, refresh, ended, seerrClient?.baseUrl, seerrTick)) { guarded { store.load(c, (photoWidth.value * 3).toInt(), seerrClient) } }
    // Steht noch nichts da, koennte die erste Antwort noch den Stand von davor nennen
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged", c, model.itemChanged) { id ->
        if (!store.loaded || store.items.any { it.id == id || it.seriesId == id }) reload()
    }

    val name = store.profile?.name?.takeIf { it.isNotEmpty() } ?: pageName.orEmpty()
    val rows = remember(store.items, store.filmography) { PersonRules.rows(store.items, store.filmography) }
    // Kopf, Biografie und Reihen treten nur auf, bis die Seite rollt (Apple `RiseGate`): zurueckgerollt stehen sie sofort da
    val gate = dev.jellycloud.player.design.rememberRiseGate(list)
    val hint = seerrHint().takeIf { seerrId != null && store.profile == null }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 0.dp)) {
            // Platz fuer den Zurueck-Knopf; auf dem Fernseher (ohne ihn) nur der Sicherheitsrand
            item("top") {
                Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars)
                    .height(if (layout.isTV) dev.jellycloud.player.ui.shell.LocalChromeInsets.current.top + 16.dp else 64.dp))
            }
            item("header") { Header(name, store, photoWidth, Modifier.appearRise(0, enabled = gate.open)) }
            store.profile?.biography?.takeIf { it.isNotEmpty() }?.let { bio ->
                if (layout.isTV) item("bio") { TvBiography(bio, Modifier.appearRise(1, enabled = gate.open).padding(start = layout.pad, end = layout.pad, top = 26.dp)) }
                else item("bio") {
                    Column(Modifier.appearRise(1, enabled = gate.open).padding(start = layout.pad, end = layout.pad, top = 30.dp).widthIn(max = if (layout.isTablet) layout.readable else androidx.compose.ui.unit.Dp.Infinity),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.biography), style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
                        ExpandableText(bio)
                    }
                }
            }
            when {
                hint != null -> item("seerr") { PageStatus(hint, Modifier.fillMaxWidth().height(320.dp)) }
                store.error != null && rows.isEmpty() -> item("error") {
                    PageStatus(PageState.Failed(stringResource(R.string.person_failed), store.error.orEmpty()) {
                        reload()
                        store.error
                    },
                        Modifier.fillMaxWidth().height(320.dp))
                }
                store.loaded && rows.isEmpty() -> item("empty") {
                    Text(if (store.filmography == null) stringResource(R.string.person_nothing_in_library, name) else stringResource(R.string.person_no_titles, name),
                        style = JcType.subheadline, color = theme.muted, modifier = Modifier.padding(horizontal = layout.pad, vertical = 30.dp))
                }
            }
            itemsIndexed(rows, key = { _, r -> "row-" + r.key }) { index, row ->
                when (row) {
                    is PersonRules.Row.Library -> LibraryRow(PersonRules.rowTitle(row.key), row.items, row.thumbs, Modifier.appearRise(index + 2, enabled = gate.open))
                    is PersonRules.Row.Credits<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val credits = row.credits as List<SeerrResult>
                        // Titel der Filmografie mit ihrem Stand: in der Mediathek die Detailseite, sonst die Seite bei Seerr
                        SeerrRow(PersonRules.rowTitle(row.key), credits, Modifier.appearRise(index + 2, enabled = gate.open).padding(top = 12.dp), detail = ::creditDetail) {
                            opening.open(it, model, nav)
                        }
                    }
                }
            }
            item("end") { BottomBarSpace() }
        }
        TopVeil(list.canScrollBackward)
        ImageBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
}

/** Name oben neben dem Foto: er steht sofort da, Lebensdaten und Zahl der Titel kommen nach (bis 1.2.128, unten buendig, schob jede Zeile ihn hoch). */
@Composable
private fun Header(name: String, store: PersonStore, photoWidth: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        // Der Name steht daneben: Bildschirmleser ueberspringen Foto und Initialen
        Box(
            Modifier.clearAndSetSemantics { }.size(photoWidth, photoWidth * 1.5f).shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                .clip(shape).background(theme.surface2).border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), shape),
            contentAlignment = Alignment.Center,
        ) {
            // Ohne Foto die Initialen wie in der Besetzung, nicht das Film-Symbol
            Text(name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), color = theme.muted,
                fontSize = (photoWidth.value * 0.3f).sp, fontWeight = FontWeight.SemiBold)
            store.profile?.image?.let { RemoteImage(it, Modifier.fillMaxSize(), bare = true) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = JcType.largeTitle.copy(fontSize = if (layout.isTablet) 40.sp else 30.sp, lineHeight = if (layout.isTablet) 44.sp else 34.sp),
                color = theme.text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            // In der Sprache der Oberflaeche (Deutsch), nicht der des Geraets: sonst stuenden englische Zeilen zwischen deutschen
            PersonRules.facts(store.profile).forEach { Text(it, style = JcType.subheadline, color = theme.muted) }
            // Feste Rundung (einzeilig eine Kapsel): bricht der Text um, ragte er mit 50 % ueber die Rundung hinaus
            if (store.loaded) PersonRules.libraryBadge(store.items)?.let { badge ->
                Text(badge, style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.text,
                    modifier = Modifier.padding(top = 4.dp).background(theme.text.copy(alpha = 0.1f), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
    }
}

/**
 * Fernseher (Apple TV `biography`, Plan-Apple-B118 TV2c): Ueberschrift und Biografie in einem Glasfeld ueber die ganze Breite, das den Fokus annimmt
 * (als Erstes auf der Seite, Apple `defaultFocus(.bio)`); vier Zeilen, Auswaehlen klappt sie auf und zu, darunter "Mehr" bzw. "Weniger". Passt sie
 * ganz hinein, steht kein "Mehr" da und Auswaehlen tut nichts. Vorher war der Text auf dem Fernseher nicht aufzuklappen (kein Fokus).
 */
@Composable
private fun TvBiography(bio: String, modifier: Modifier) {
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    var open by rememberSaveable(bio) { mutableStateOf(false) }
    var long by remember(bio) { mutableStateOf(false) }
    val toggles = long || open
    TvGlassPanel(modifier.fillMaxWidth().testTag("tvBiography"), radius = 18.dp, onClick = { if (toggles) open = !open },
        onClickLabel = if (toggles) stringResource(if (open) R.string.less else R.string.more) else null) {
        // Innen 14, Abstand 5 (Apple 28 und 10 Punkte); Text 78 % mit etwas Zeilenabstand (Apple callout, lineSpacing 5,25)
        Column(Modifier.fillMaxWidth().padding(14.dp).animateContentSize(if (reduced) snap() else Motion.move()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(stringResource(R.string.biography), style = TextStyle(fontSize = JcType.tvPoints(30f), fontWeight = FontWeight.Bold), color = theme.text,
                modifier = Modifier.semantics { heading() })
            Text(bio, style = JcType.callout.copy(lineHeight = 24.sp), color = theme.text.copy(alpha = 0.78f), maxLines = if (open) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) long = it.hasVisualOverflow })
            if (toggles) Text(stringResource(if (open) R.string.less else R.string.more), style = TextStyle(fontSize = JcType.tvPoints(24f), fontWeight = FontWeight.SemiBold),
                color = theme.accentFg)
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
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                items(items, key = { it.id }) { item ->
                    WithItemActions(item) { long ->
                        val open = { nav.push(Page.Detail.of(item)) }
                        if (thumbs) ThumbCard(item, onLongClick = long, onClick = open) else PosterCard(item, onLongClick = long, onClick = open)
                    }
                }
            }
        }
    }
}
