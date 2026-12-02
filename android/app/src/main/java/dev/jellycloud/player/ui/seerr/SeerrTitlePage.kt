package dev.jellycloud.player.ui.seerr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrDetails
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrQuota
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrSeason
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.ImageBackButton
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.TagSize
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.detail.ExpandableText
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Seite eines Seerr-Titels (Vorlage: SeerrDetailSheet.swift der Apple-App; auf Android eine Seite im Stapel wie die Detailseite): Bild, Titel, Angaben,
// Stand, Anfrage (Film; Serie mit Staffelwahl), "In der Mediathek" fuer vorhandene Titel, Trailer, Handlung, Staffeln mit Stand, Besetzung (fuehrt zur
// Person), Empfohlen und Aehnliche. Nach einer Anfrage liest die Seite ihren Stand neu und sagt es den anderen Seiten (`SeerrHub.requested`).

class SeerrTitleStore(val mediaType: String, val tmdbId: Int) {
    var details by mutableStateOf<SeerrDetails?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var libraryItem by mutableStateOf<BaseItem?>(null)
        private set
    var quota by mutableStateOf<SeerrQuota?>(null)
        private set
    var recommendations by mutableStateOf(emptyList<SeerrResult>())
        private set
    var similar by mutableStateOf(emptyList<SeerrResult>())
        private set
    var requesting by mutableStateOf(false)
    var requestError by mutableStateOf<String?>(null)
    var loadedKey: String? = null

    suspend fun load(model: dev.jellycloud.player.app.AppModel) {
        val seerr = model.seerr.client.value ?: run { error = "Seerr ist nicht verbunden."; return }
        try {
            coroutineScope {
                val d = async { seerr.details(mediaType, tmdbId) }
                val rec = async { runCatching { seerr.related(mediaType, tmdbId, "recommendations") }.getOrDefault(emptyList()) }
                val sim = async { runCatching { seerr.related(mediaType, tmdbId, "similar") }.getOrDefault(emptyList()) }
                val userId = model.seerr.user.value?.id
                val q = async { userId?.let { runCatching { seerr.quota(it) }.getOrNull() } }
                val found = d.await()
                details = found
                error = null
                // Liegt der Titel (auch teilweise) in der Mediathek: "In der Mediathek" statt nur des Stands
                val client = model.client.value
                if (SeerrState.isPresent(found.status) && client != null) libraryItem = client.itemByTmdb(tmdbId, found.isMovie)
                recommendations = rec.await()
                similar = sim.await()
                quota = q.await()?.let { if (found.isMovie) it.first else it.second }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SeerrError) {
            if (e.status == 401) model.seerr.sessionExpired()
            if (details == null) error = e.message
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) model.client.value?.let(model::sessionExpired)
        }
    }

    /** Stellt die Anfrage; bleibt die Antwort aus, sieht die Seite nach, ob sie doch angekommen ist (erneut gesendet wird nie). */
    suspend fun request(model: dev.jellycloud.player.app.AppModel, seasons: List<Int>?) {
        val seerr = model.seerr.client.value ?: return
        val before = details ?: return
        if (requesting) return
        requesting = true
        requestError = null
        try {
            seerr.requestMedia(mediaType, tmdbId, seasons)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SeerrError) {
            if (e.status == 401) model.seerr.sessionExpired()
            val fresh = runCatching { seerr.details(mediaType, tmdbId) }.getOrNull()
            if (fresh == null || !SeerrRequests.arrived(seasons, fresh.seasonList, before.status, fresh.status)) requestError = e.message
        } finally {
            requesting = false
        }
        runCatching { details = seerr.details(mediaType, tmdbId) }
        model.seerr.requested()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeerrTitlePage(page: Page.SeerrTitle) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val seerrClient by model.seerr.client.collectAsState()
    val user by model.seerr.user.collectAsState()
    val tick by model.seerr.requestsTick.collectAsState()
    val store = retained("seerrTitle") { SeerrTitleStore(page.mediaType, page.tmdbId) }
    val list = retained("seerrTitleList") { LazyListState() }
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(seerrClient, tick) {
        val key = "${seerrClient?.baseUrl}|$tick"
        if (store.loadedKey != key) { store.loadedKey = key; store.load(model) }
    }
    val d = store.details
    Box(Modifier.fillMaxSize()) {
        when {
            d == null && store.error != null -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Spacer(Modifier.height(56.dp))
                PageStatus(PageState.Failed(page.title ?: "Titel", store.error.orEmpty()) { store.load(model) }, Modifier.weight(1f))
            }
            d == null -> PageStatus(PageState.Loading)
            else -> LazyColumn(Modifier.fillMaxSize(), state = list) {
                item("top") { Top(d, store, user?.permissions, onRequest = {
                    if (d.isMovie) scope.launch { store.request(model, null) } else choosing = true
                }, onLibrary = { store.libraryItem?.let { nav.push(Page.Detail(it.id, it.name)) } }) }
                if (d.overview.isNotEmpty()) item("overview") {
                    Column(Modifier.padding(horizontal = layout.pad, vertical = 10.dp).widthIn(max = layout.readable), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (d.tagline.isNotEmpty()) Text(d.tagline, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text)
                        ExpandableText(d.overview)
                        if (d.genres.isNotEmpty()) Text(d.genres.joinToString(", "), style = JcType.footnote, color = theme.muted)
                    }
                }
                if (!d.isMovie && d.seasonList.isNotEmpty()) item("seasons") { Seasons(d.seasonList) }
                // Wie person.js seerrCast: vorn Regie bzw. Idee und Drehbuch, dann die Darsteller, dahinter Produktion und Musik
                fun crewEntries(list: List<dev.jellycloud.player.core.SeerrCrewMember>) =
                    list.map { PersonRules.CastEntry(it.name, it.roles.map { k -> PersonRules.Role(key = k) }, seerrId = it.id, profilePath = it.profilePath) }
                val cast = crewEntries(d.crew) +
                    d.cast.map { PersonRules.CastEntry(it.name, listOf(if (it.character.isNotEmpty()) PersonRules.Role(text = it.character) else PersonRules.Role(key = "acting")), seerrId = it.id, profilePath = it.profilePath) } +
                    crewEntries(d.furtherCrew)
                if (cast.isNotEmpty()) item("cast") { SeerrCastRow(cast) { c -> c.seerrId?.let { nav.push(Page.SeerrPerson(it, c.name)) } } }
                if (store.recommendations.isNotEmpty()) item("rec") { SeerrRow("Empfohlen", store.recommendations) { opening.open(it, model, nav) } }
                if (store.similar.isNotEmpty()) item("sim") { SeerrRow("Ähnliche Titel", store.similar) { opening.open(it, model, nav) } }
                item("end") { BottomBarSpace() }
            }
        }
        ImageBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
    if (choosing && d != null) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet({ choosing = false }, sheetState = sheet) {
            SeasonChooser(d.seasonList, onCancel = { choosing = false }) { chosen ->
                choosing = false
                scope.launch { store.request(model, chosen) }
            }
        }
    }
}

@Composable
private fun Top(d: SeerrDetails, store: SeerrTitleStore, permissions: Long?, onRequest: () -> Unit, onLibrary: () -> Unit) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val context = LocalContext.current
    val h = LocalConfiguration.current.screenHeightDp.toFloat()
    val height = (if (layout.isTablet) (h * 0.44f).coerceIn(520f, 640f) else (h * 0.5f).coerceIn(430f, 560f)).dp
    val overlap = if (layout.isTablet) 200.dp else 170.dp
    Box(Modifier.fillMaxWidth()) {
        // Fernseher: Bild oben rechts wie auf der Detailseite (Plan 8 T2), Text links darueber; sonst das Bild ueber die ganze Breite
        if (layout.isTV) {
            dev.jellycloud.player.design.TvBackdrop(remember(d.backdropPath) {
                (SeerrClient.imageUrl("w1280", d.backdropPath) ?: SeerrClient.imageUrl("w780", d.posterPath))?.let { dev.jellycloud.player.core.Artwork.Image(it, null) }
            }, Modifier.matchParentSize())
        } else Box(Modifier.fillMaxWidth().height(height)) {
            RemoteImage(SeerrClient.imageUrl("w1280", d.backdropPath) ?: SeerrClient.imageUrl("w780", d.posterPath), Modifier.fillMaxSize(), placeholderTitle = d.title)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.5f to theme.bg.copy(alpha = 0.6f), 1f to theme.bg)))
        }
        Column(Modifier.padding(top = if (layout.isTV) 112.dp else height - overlap).padding(horizontal = layout.pad)
            .widthIn(max = if (layout.isTV) 560.dp else layout.actionColumn).fillMaxWidth().appearRise(0),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(d.title, style = JcType.largeTitle, color = theme.text, modifier = Modifier.semantics { heading() })
            val meta = listOfNotNull(d.year?.toString(), d.runtime?.let { Format.runtime(it * 60.0) }, d.rating?.let { "★ ${"%.1f".format(java.util.Locale.GERMANY, it)}" },
                if (!d.isMovie) d.seasons?.let { if (it == 1) "1 Staffel" else "$it Staffeln" } else null).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = JcType.subheadline, color = theme.muted)
            val tag = MediaTags.seerrAvailability(d.status, d.latestRequest)
            if (tag != null) MediaTagRow(listOf(tag), size = TagSize.REGULAR, surface = TagSurface.PAGE, modifier = Modifier.padding(vertical = 4.dp))
            val canRequest = SeerrRequests.canRequestMore(d.mediaType, d.status, d.seasonList, permissions)
            when {
                store.libraryItem != null -> PrimaryButton("In der Mediathek", onLibrary, icon = JcIcons.Play)
                canRequest -> {
                    val exhausted = SeerrRequests.quotaExhausted(store.quota)
                    PrimaryButton(SeerrRequests.requestLabel(d.mediaType, d.status, d.seasonList), onRequest, enabled = !exhausted && !store.requesting,
                        busy = store.requesting, icon = JcIcons.Plus)
                    if (exhausted) Text("Dein Kontingent für Anfragen ist erreicht.", style = JcType.footnote, color = theme.muted)
                }
                !SeerrState.canRequest(permissions, d.isMovie) && SeerrState.isRequestable(d.status) ->
                    Text("Dein Seerr-Konto darf keine ${if (d.isMovie) "Filme" else "Serien"} anfragen.", style = JcType.footnote, color = theme.muted)
            }
            store.requestError?.let { ErrorText(it) }
            if (d.trailerKey != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TonalIconButton(JcIcons.PlayRect, "Trailer", {
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=${d.trailerKey}"))) }
                })
            }
        }
    }
}

/** Staffeln mit ihrem Stand. */
@Composable
private fun Seasons(seasons: List<SeerrSeason>) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    // Fernseher: in der Spalte des Textes darueber, sonst stuende der Zustand einer Staffel weit rechts, getrennt von ihrem Namen
    Column(Modifier.fillMaxWidth().padding(horizontal = layout.pad, vertical = 12.dp).widthIn(max = if (layout.isTV) layout.readable else Dp.Infinity),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RowTitle("Staffeln")
        seasons.forEach { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(s.name.ifEmpty { "Staffel ${s.number}" }, style = JcType.body, color = theme.text)
                    if (s.episodes > 0) Text(if (s.episodes == 1) "1 Folge" else "${s.episodes} Folgen", style = JcType.footnote, color = theme.muted)
                }
                MediaTags.seerrAvailability(s.status)?.let { MediaTagRow(listOf(it), surface = TagSurface.PAGE) }
            }
        }
    }
}

/** Besetzung eines Seerr-Titels: vorn Regie bzw. Idee und Drehbuch, dann die Darsteller. Fuehrt zur Person (TMDB-Nummer). */
@Composable
fun SeerrCastRow(cast: List<PersonRules.CastEntry>, onOpen: (PersonRules.CastEntry) -> Unit) {
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle("Besetzung", Modifier.padding(horizontal = layout.pad))
        LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(cast, key = { it.key }) { c ->
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier.width(96.dp).pressFeedback(interaction, 0.95f, fade = false, focusShape = RoundedCornerShape(16.dp))
                        .clickable(interaction, null, enabled = c.seerrId != null, role = Role.Button) { onOpen(c) }.semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(84.dp).clip(CircleShape).background(theme.surface2), contentAlignment = Alignment.Center) {
                        Text(c.name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = JcType.title2, color = theme.muted)
                        SeerrClient.imageUrl("w185", c.profilePath)?.let { RemoteImage(it, Modifier.fillMaxSize(), bare = true) }
                    }
                    Text(c.name, style = JcType.caption.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val role = PersonRules.roleLabel(c.roles)
                    if (role.isNotEmpty()) Text(role, style = JcType.caption2, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Staffelwahl einer Anfrage (season-chooser): offene Staffeln waehlbar, "Alle" oben; da oder angefragt mit Stand, nicht waehlbar. */
@Composable
fun SeasonChooser(seasons: List<SeerrSeason>, onCancel: () -> Unit, onRequest: (List<Int>) -> Unit) {
    val theme = LocalTheme.current
    val open = SeerrRequests.openSeasons(seasons).map { it.number }
    var chosen by remember { mutableStateOf(open.toSet()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Staffeln anfragen", style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
        val colors = CheckboxDefaults.colors(checkedColor = theme.accent, checkmarkColor = theme.accentFg, uncheckedColor = theme.muted)
        Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { chosen = if (chosen.size == open.size) emptySet() else open.toSet() },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(chosen.size == open.size && open.isNotEmpty(), null, colors = colors)
            Text("Alle offenen Staffeln", style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text, modifier = Modifier.padding(start = 8.dp))
        }
        seasons.forEach { s ->
            val selectable = s.number in open
            Row(Modifier.fillMaxWidth().clickable(enabled = selectable, role = Role.Checkbox) { chosen = if (s.number in chosen) chosen - s.number else chosen + s.number },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(s.number in chosen || !selectable, null, enabled = selectable, colors = colors)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(s.name.ifEmpty { "Staffel ${s.number}" }, style = JcType.body, color = if (selectable) theme.text else theme.muted)
                    if (s.episodes > 0) Text(if (s.episodes == 1) "1 Folge" else "${s.episodes} Folgen", style = JcType.footnote, color = theme.muted)
                }
                if (!selectable) MediaTags.seerrAvailability(s.status)?.let { MediaTagRow(listOf(it), surface = TagSurface.DARK) }
            }
        }
        Spacer(Modifier.height(8.dp))
        PrimaryButton(if (chosen.size == 1) "1 Staffel anfragen" else "${chosen.size} Staffeln anfragen", { onRequest(chosen.sorted()) }, enabled = chosen.isNotEmpty())
        dev.jellycloud.player.design.TextButton("Abbrechen", onCancel, Modifier.align(Alignment.CenterHorizontally))
    }
}
