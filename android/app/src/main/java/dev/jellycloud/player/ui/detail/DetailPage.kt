package dev.jellycloud.player.ui.detail

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.DetailFacts
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.core.TrackLabel
import dev.jellycloud.player.design.ImageBackButton
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PlayedMark
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.ProgressBar
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.TabChips
import dev.jellycloud.player.design.TagSize
import dev.jellycloud.player.design.cardChrome
import dev.jellycloud.player.design.cardPress
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.glass
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.launch

// Detailseite eines Films, einer Serie, einer Folge oder Kollektion (Vorlage: DetailView*.swift, DetailBackdrop, EpisodeRow, PlayAction der Apple-App):
// Bild oben bis an den Rand, darueber ragend Titel (Logo), Angaben und Tags, Abspielen bzw. Fortsetzen, Gesehen, Favorit, Mehr; bei Filmen und Folgen
// Fassung, Ton und Untertitel; Handlung; Staffeln und Folgen; Titel einer Kollektion; Besetzung; Aehnliche; Informationen.

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailPage(page: Page.Detail) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val prefs by model.prefs.collectAsState()
    val c = client ?: return
    val store = retained("detail") { DetailStore(page.id) }
    val list = retained("detailList") { LazyListState() }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    suspend fun guarded(work: suspend () -> Unit) { try { work() } catch (e: JellyfinError) { if (e.isUnauthorized) model.sessionExpired(c) } }
    // Nach einer Wiedergabe (vom Server bestaetigt) still nachlesen: Stelle, Gesehen, naechste Folge
    LaunchedEffect(c, refresh, ended) {
        val key = "${c.userId}|$refresh|$ended"
        if (store.loadedKey != key) { store.loadedKey = key; guarded { store.load(c) } }
    }
    LaunchedEffect(c) { model.itemChanged.collect { id -> guarded { store.refresh(c, id) } } }

    val shown = store.item
    Box(Modifier.fillMaxSize()) {
        when {
            shown == null && store.error != null -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Spacer(Modifier.height(56.dp))
                PageStatus(PageState.Failed(page.name ?: "Titel", store.error.orEmpty()) { guarded { store.load(c) } }, Modifier.weight(1f))
            }
            shown == null -> PageStatus(PageState.Loading)
            else -> {
                val sources = shown.mediaSources.orEmpty()
                val source = sources.firstOrNull { it.id == store.sourceId } ?: sources.firstOrNull()
                // Tonspur wie beim Abspielen: an Lautsprecher und Kopfhoerer die Stereo-Spur, an einer Mehrkanal-Ausgabe die Mehrkanalspur
                val channels = remember { dev.jellycloud.player.playback.DeviceInfo.audioChannels(context) }
                val auto = remember(source, prefs, channels) {
                    Media.pickStreams(source, prefs.streamPrefs, java.util.Locale.getDefault().language, Bitrate.trackChannels(prefs.keepSurround, channels))
                }
                val audioIndex = store.audioIndex ?: auto.audioIndex
                val subtitleIndex = store.subtitleIndex ?: auto.subtitleIndex
                val audio = source?.audios?.firstOrNull { it.index == audioIndex }
                // Wie der Server liefern wuerde (dieselbe Planung wie beim Abspielen, ohne zu spielen); bis zur Antwort bleibt die vorige Angabe
                val playable = (shown.isMovie || shown.isEpisode) && source != null
                val outlookKey = if (!playable || !store.detailsReady) "" else listOf(shown.id, source?.id, audioIndex, subtitleIndex, prefs.maxBitrateMbps, prefs.allowTranscode).joinToString("|")
                LaunchedEffect(outlookKey) {
                    if (outlookKey.isEmpty()) return@LaunchedEffect
                    store.loadOutlook(model, context, PlaybackPlanner.Request(shown.id, source?.id, audioIndex, subtitleIndex, resume = false))
                }
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    // Fernseher: Spuren und Handlung stehen im Kopf, die Folgen als Karten nebeneinander
                    item("top") {
                        if (layout.isTV) TvDetailTop(shown, store, sources, source, audio, audioIndex, subtitleIndex)
                        else DetailTop(shown, store, source, audio, audioIndex, subtitleIndex)
                    }
                    if (store.detailsReady) {
                        if (!layout.isTV && (shown.isMovie || shown.isEpisode) && source != null) item("selectors") {
                            Selectors(shown, sources, source, audioIndex, subtitleIndex, store, Modifier.padding(horizontal = layout.pad, vertical = 6.dp))
                        }
                        if (!layout.isTV) item("overview") { Overview(shown, Modifier.padding(horizontal = layout.pad, vertical = 10.dp)) }
                        if (shown.isSeries && store.seasons.isNotEmpty()) {
                            item("seasons") {
                                TabChips(store.seasons.map { it.id to (it.name ?: "Staffel ${it.indexNumber ?: ""}") }, store.selectedSeason,
                                    { id -> scope.launch { guarded { store.selectSeason(c, id) } } },
                                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), PaddingValues(horizontal = layout.pad))
                            }
                            if (layout.isTV) item("episodes") { TvEpisodeRow(store.episodes) }
                            else itemsIndexed(store.episodes, key = { _, e -> "ep-" + e.id }) { _, e -> EpisodeRow(e, Modifier.padding(horizontal = layout.pad, vertical = 6.dp)) }
                        }
                        if (shown.isCollection && store.collection.isNotEmpty()) item("collection") {
                            CardRow("Titel der Kollektion", store.collection)
                        }
                        val cast = PersonRules.libraryCast(shown.people)
                        if (cast.isNotEmpty()) item("cast") { CastRow(cast) }
                        if (store.similar.isNotEmpty()) item("similar") { CardRow("Ähnliche Titel", store.similar) }
                        item("info") {
                            val groups = DetailFacts.informationGroups(shown, source, DetailFacts.Playback(store.outlook?.kind?.method, store.outlookFailed, store.outlook?.label))
                            if (groups.isNotEmpty()) Information(groups, Modifier.padding(horizontal = layout.pad, vertical = 18.dp))
                        }
                    }
                    item("end") { BottomBarSpace() }
                }
            }
        }
        ImageBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
}

/** Hoehe des Bildes oben (Apple `DetailMetrics.headerHeight`) und wie weit der Inhalt darueber ragt. */
@Composable
private fun headerHeight(): Dp {
    val h = LocalConfiguration.current.screenHeightDp.toFloat()
    return if (LocalLayout.current.isTablet) (h * 0.44f).coerceIn(520f, 640f).dp else (h * 0.5f).coerceIn(430f, 560f).dp
}

@Composable
private fun DetailTop(shown: BaseItem, store: DetailStore, source: MediaSource?, audio: MediaStream?, audioIndex: Int?, subtitleIndex: Int) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val nav = LocalNavigator.current
    val height = headerHeight()
    val overlap = if (layout.isTablet) 200.dp else 170.dp
    val backdropItem = backdropSource(shown, store)
    val backdrop = remember(backdropItem.id) { artwork?.backdrop(backdropItem, 1280) }
    val logo = remember(shown.id) { if (shown.isEpisode) null else artwork?.logo(shown, 700) }
    val target = rememberPlayTarget(shown, store)
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(height)) {
            RemoteImage(backdrop?.url, Modifier.fillMaxSize(), blurHash = backdrop?.blurHash)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.5f to theme.bg.copy(alpha = 0.6f), 1f to theme.bg)))
        }
        Column(
            Modifier.padding(top = height - overlap).padding(horizontal = layout.pad).widthIn(max = layout.actionColumn).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shown.isEpisode && shown.seriesId != null) {
                Text(shown.seriesName.orEmpty(), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1,
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Zur Serie") { nav.push(Page.Detail(shown.seriesId, shown.seriesName)) })
                Text(shown.name.orEmpty(), style = JcType.title, color = theme.text, modifier = Modifier.semantics { heading() })
            } else if (logo != null) {
                RemoteImage(logo.url, Modifier.height(100.dp).width(300.dp), contentScale = ContentScale.Fit)
            } else {
                Text(shown.name.orEmpty(), style = JcType.largeTitle, color = theme.text, modifier = Modifier.semantics { heading() })
            }
            val meta = metaLine(shown)
            if (meta.isNotEmpty()) Text(meta, style = JcType.subheadline, color = theme.muted)
            DetailTags(shown, store, source, audio)
            if (shown.isMovie || shown.isEpisode || shown.isSeries || shown.isCollection) PlayButton(shown, target, store, audioIndex, subtitleIndex)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { ActionButtons(shown) }
        }
    }
}

/** Wessen Bild oben steht: eine Kollektion ohne eigenes nimmt das des ersten Titels mit einem. */
internal fun backdropSource(shown: BaseItem, store: DetailStore): BaseItem =
    if (shown.isCollection && shown.backdropImageTags.isNullOrEmpty()) store.collection.firstOrNull { !it.backdropImageTags.isNullOrEmpty() } ?: shown else shown

/** Tags der Fassung (Aufloesung, HDR, Ton, Wiedergabe), vorn "Gesehen". */
@Composable
internal fun DetailTags(shown: BaseItem, store: DetailStore, source: MediaSource?, audio: MediaStream?) {
    // Wiedergabe-Tag (Apple DetailView+Header): sein Platz steht schon, bis der Server geantwortet hat; dann blendet es ein
    val playable = (shown.isMovie || shown.isEpisode) && source != null
    val outlook = store.outlook
    val playback = if (playable && !store.outlookFailed) (outlook?.kind?.method ?: "DirectStream") else null
    val tags = remember(source, audio, playback) { if (source != null) MediaTags.source(source, audio, playback) else MediaTags.cardTags(shown) }
    if (tags.isNotEmpty() || shown.userData?.played == true) {
        MediaTagRow(tags, size = TagSize.REGULAR, surface = TagSurface.PAGE, leading = if (shown.userData?.played == true) ({ WatchedChip() }) else null,
            modifier = Modifier.padding(vertical = 4.dp), concealed = { it.kind.group == MediaTag.Group.PLAYBACK && outlook == null })
    }
}

/** Was "Abspielen" startet: der Titel selbst, bei Serien die naechste bzw. angefangene Folge, bei Kollektionen der erste ungesehene Titel. */
@Composable
internal fun rememberPlayTarget(shown: BaseItem, store: DetailStore): BaseItem? {
    val client by LocalAppModel.current.client.collectAsState()
    var seriesTarget by remember(shown.id) { mutableStateOf<BaseItem?>(null) }
    LaunchedEffect(shown.id, store.nextUp, client) {
        if (shown.isSeries) seriesTarget = store.nextUp ?: client?.let { dev.jellycloud.player.core.SeasonChoice.seriesTarget(it, shown.id).episode }
    }
    return when {
        shown.isSeries -> seriesTarget
        shown.isCollection -> store.collection.firstOrNull { it.userData?.played != true } ?: store.collection.firstOrNull()
        else -> shown
    }
}

/** Abspielen bzw. Fortsetzen; beim Titel selbst mit der gewaehlten Fassung und den gewaehlten Spuren. */
@Composable
internal fun PlayButton(shown: BaseItem, target: BaseItem?, store: DetailStore, audioIndex: Int?, subtitleIndex: Int) {
    val play = LocalPlayItem.current
    PrimaryButton(Format.playLabel(target, shown), {
        target?.let { t -> play(PlayRequest(t, store.sourceId.takeIf { t.id == shown.id }, audioIndex.takeIf { t.id == shown.id }, subtitleIndex.takeIf { t.id == shown.id })) }
    }, enabled = target != null, icon = JcIcons.Play)
}

/** Gesehen, Favorit, Trailer, Problem melden (Seerr), Mehr: die Knoepfe neben bzw. unter "Abspielen" (in einer Reihe des Aufrufers). */
@Composable
internal fun ActionButtons(shown: BaseItem) {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val scope = rememberCoroutineScope()
    val played = shown.userData?.played == true
    val favorite = shown.userData?.isFavorite == true
    TonalIconButton(if (played) JcIcons.CheckCircleFill else JcIcons.Check, if (played) "Als ungesehen markieren" else "Als gesehen markieren", {
        client?.let { c -> scope.launch { runCatching { c.setPlayed(shown.id, !played) }.onSuccess { model.itemStateChanged(shown.id) } } }
    }, selected = played)
    TonalIconButton(if (favorite) JcIcons.HeartFill else JcIcons.Heart, if (favorite) "Favorit entfernen" else "Zu Favoriten", {
        client?.let { c -> scope.launch { runCatching { c.setFavorite(shown.id, !favorite) }.onSuccess { model.itemStateChanged(shown.id) } } }
    }, selected = favorite)
    // Trailer (YouTube): in der YouTube-App oder im Browser des Geraets, nicht eingebettet (YouTube verweigert eingebettete
    // Videos in WebViews ohne Herkunft einer Webseite)
    val trailer = remember(shown.id) { Media.trailerVideoId(shown) }
    if (trailer != null) {
        val context = androidx.compose.ui.platform.LocalContext.current
        TonalIconButton(JcIcons.PlayRect, "Trailer", {
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$trailer")))
            }
        })
    }
    // Problem melden (Seerr): nur verbunden und mit dem Recht dazu
    val seerrConnection by model.seerr.connection.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    var reporting by remember { mutableStateOf(false) }
    if (seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED && (shown.isMovie || shown.isSeries || shown.isEpisode) &&
        dev.jellycloud.player.core.SeerrRequests.Issues.canReport(seerrUser?.permissions)) {
        TonalIconButton(JcIcons.Warning, "Problem melden", { reporting = true })
    }
    var more by remember { mutableStateOf(false) }
    Box {
        TonalIconButton(JcIcons.More, "Mehr", { more = true })
        ItemActionsMenu(shown, more) { more = false }
    }
    if (reporting) ReportSheet(shown) { reporting = false }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ReportSheet(item: BaseItem, onClose: () -> Unit) {
    val theme = LocalTheme.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(onClose, sheetState = sheet) {
        dev.jellycloud.player.ui.seerr.ReportIssueSheet(item) { message ->
            onClose()
            if (message != null) android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

/** Jahr · Freigabe · Laufzeit · Staffeln · Bewertung; bei Folgen vorn "S1 · E3". */
internal fun metaLine(item: BaseItem): String = buildList {
    if (item.isEpisode) Format.episodeNumbers(item).takeIf { it.isNotEmpty() }?.let { add(it) } else item.productionYear?.let { add(it.toString()) }
    item.officialRating?.let { add(it) }
    Format.runtime(item.runtimeSeconds)?.let { add(it) }
    if (item.isSeries) item.childCount?.let { n -> Format.seasonCount(n).takeIf { it.isNotEmpty() }?.let { add(it) } }
    item.communityRating?.let { r -> Format.rating(r).takeIf { it.isNotEmpty() }?.let { add(it) } }
}.joinToString(" · ")

@Composable
internal fun WatchedChip() {
    val theme = LocalTheme.current
    Row(Modifier.background(theme.accent, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(JcIcons.Check, null, tint = theme.ink, modifier = Modifier.size(12.dp))
        Text("Gesehen", style = JcType.caption.copy(fontWeight = FontWeight.Bold), color = theme.ink)
    }
}

/** Fassung, Ton und Untertitel: auf dem Handy Auswahlfelder untereinander (Material 3), auf dem Fernseher Knoepfe nebeneinander mit der Tafel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Selectors(item: BaseItem, sources: List<MediaSource>, source: MediaSource, audioIndex: Int?, subtitleIndex: Int, store: DetailStore, modifier: Modifier) {
    val audios = source.audios
    val subs = source.subtitles
    val content: @Composable () -> Unit = {
        if (sources.size > 1) Choice("Version", source.name ?: "Version", sources.map { (it.id ?: "") to (it.name ?: "Version") }, source.id) {
            store.sourceId = it; store.audioIndex = null; store.subtitleIndex = null
        }
        if (audios.isNotEmpty()) Choice("Ton", audios.firstOrNull { it.index == audioIndex }?.let { TrackLabel.fieldTitle(it, "Ton", audios) } ?: "Automatisch",
            audios.map { "${it.index}" to TrackLabel.menuTitle(it, "Ton", audios) }, audioIndex?.toString()) { store.audioIndex = it.toIntOrNull() }
        Choice("Untertitel", subs.firstOrNull { it.index == subtitleIndex }?.let { TrackLabel.fieldTitle(it, "Untertitel", subs) } ?: "Aus",
            listOf("-1" to "Aus") + subs.map { "${it.index}" to TrackLabel.menuTitle(it, "Untertitel", subs) }, subtitleIndex.toString()) {
            store.subtitleIndex = it.toIntOrNull()
        }
    }
    if (LocalLayout.current.isTV) FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    else Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

@Composable
private fun Choice(label: String, value: String, options: List<Pair<String, String>>, selected: String?, onPick: (String) -> Unit) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Box {
        // Fernseher: Knopf mit Beschriftung und Wert in einer Zeile; Handy: wie ein gefuelltes Auswahlfeld von Material (Beschriftung klein ueber dem
        // Wert, Pfeil rechts, Welle beim Tippen)
        if (LocalLayout.current.isTV) dev.jellycloud.player.design.TvChoiceButton(label, value, { open = true })
        else Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).pressFeedback(interaction, scale = 1f, fade = false, focusShape = shape).clip(shape)
                .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(interaction, androidx.compose.material3.ripple(), role = Role.Button, onClickLabel = "$label wählen") { open = true }
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = theme.muted)
                Text(value, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(JcIcons.ChevronDown, null, tint = theme.muted, modifier = Modifier.size(24.dp))
        }
        // Handy: Menue am Feld; Fernseher: Tafel am rechten Rand mit Haken an der aktuellen Spur
        dev.jellycloud.player.design.AppMenu(open, { open = false }, title = label) {
            options.forEach { (key, title) ->
                dev.jellycloud.player.design.AppMenuItem(title, { open = false; onPick(key) }, checked = key == selected)
            }
        }
    }
}

/** Tagline, Handlung (aufklappbar) und Genres. */
@Composable
private fun Overview(item: BaseItem, modifier: Modifier) {
    val theme = LocalTheme.current
    Column(modifier.widthIn(max = LocalLayout.current.readable), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item.taglines?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.subheadline.copy(fontStyle = FontStyle.Italic), color = theme.muted) }
        item.overview?.takeIf { it.isNotBlank() }?.let { ExpandableText(it) }
        item.genres?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = JcType.footnote, color = theme.muted) }
    }
}

@Composable
fun ExpandableText(text: String, collapsedLines: Int = 4) {
    val theme = LocalTheme.current
    var expanded by remember(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(Modifier.animateContentSize().clickable(enabled = overflows || expanded, onClickLabel = if (expanded) "Weniger" else "Mehr") { expanded = !expanded }) {
        Text(text, style = JcType.body, color = theme.text, maxLines = if (expanded) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow })
        if (overflows || expanded) Text(if (expanded) "Weniger" else "Mehr", style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.accentFg,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Zeile einer Folge: Standbild (Tippen spielt), Titel, Laufzeit, Handlung; Tippen auf den Text oeffnet die Folge, langes Druecken das Menue. */
@Composable
private fun EpisodeRow(e: BaseItem, modifier: Modifier) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val play = LocalPlayItem.current
    val nav = LocalNavigator.current
    val thumb = remember(e.id) { artwork?.thumb(e, 480) }
    val interaction = remember { MutableInteractionSource() }
    WithItemActions(e) { onLong ->
        Row(modifier.fillMaxWidth().contentCard(22.dp).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(150.dp).height(84.dp).cardPress(interaction).cardChrome(14.dp)
                .clickable(interaction, null, role = Role.Button, onClickLabel = "Abspielen") { play(PlayRequest(e)) }) {
                RemoteImage(thumb?.url, Modifier.fillMaxSize(), placeholderTitle = e.name, blurHash = thumb?.blurHash)
                Icon(JcIcons.PlayCircle, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.align(Alignment.Center).size(30.dp))
                val p = e.userData?.playedPercentage
                if (p != null && p > 0 && p < 100) ProgressBar((p / 100).toFloat(), Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp))
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { PlayedMark(e) }
            }
            Column(
                Modifier.weight(1f).combinedClickable(onClickLabel = "Folge öffnen", onLongClickLabel = "Mehr", onClick = { nav.push(Page.Detail(e.id, e.name)) }, onLongClick = onLong),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(listOfNotNull(e.indexNumber?.let { "$it." }, e.name).joinToString(" "), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                    color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Format.runtime(e.runtimeSeconds)?.let { Text(it, style = JcType.caption, color = theme.muted) }
                e.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.caption, color = theme.muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}


/** Reihe von Plakaten mit Titel (Kollektion, Aehnliche). */
@Composable
private fun CardRow(title: String, items: List<BaseItem>) {
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                items(items, key = { it.id }) { item ->
                    WithItemActions(item) { onLong -> PosterCard(item, onLongClick = onLong, onClick = { nav.push(Page.Detail(item.id, item.cardTitle)) }) }
                }
            }
        }
    }
}

/**
 * Besetzung (person.js libraryCast, CastMember der Apple-App): Schauspiel, Regie und Gastrollen, hoechstens 30; runde Bilder mit Name und Rolle
 * (bei Schauspiel die Figur, sonst die Aufgabe auf Deutsch). Fuehrt zur Seite der Person; ohne gueltige Kennung nur angezeigt.
 */
@Composable
private fun CastRow(cast: List<PersonRules.CastEntry>) {
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val nav = LocalNavigator.current
    // Alle Karten gleich hoch (Bild, zwei Zeilen Name, eine Zeile Rolle; mit der Schriftgroesse des Systems): sonst gilt eine hoehere Karte
    // daneben fuer die Fernbedienung als "weiter unten", und nach unten sprang der Fokus seitwaerts in der Reihe
    val cardHeight = with(LocalDensity.current) { 84.dp + 6.dp + (JcType.caption.lineHeight * 2).toDp() + 6.dp + JcType.caption2.lineHeight.toDp() }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle("Besetzung", Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(cast, key = { it.key }) { c ->
                    val interaction = remember { MutableInteractionSource() }
                    val role = PersonRules.roleLabel(c.roles)
                    Column(
                        Modifier.width(96.dp).height(cardHeight).pressFeedback(interaction, 0.95f, fade = false, focusShape = RoundedCornerShape(16.dp))
                            .clickable(interaction, null, enabled = c.libraryId != null, role = Role.Button) { c.libraryId?.let { nav.push(Page.Person(it, c.name)) } }
                            .semantics(mergeDescendants = true) {},
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val image = remember(c.libraryId) { c.person?.let { artwork?.person(it, 240) } }
                        Box(Modifier.size(84.dp).clip(CircleShape).background(theme.surface2), contentAlignment = Alignment.Center) {
                            Text(c.name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = JcType.title2, color = theme.muted)
                            if (image != null) RemoteImage(image.url, Modifier.fillMaxSize(), bare = true)
                        }
                        Text(c.name, style = JcType.caption.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (role.isNotEmpty()) Text(role, style = JcType.caption2, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Informationsblock (immer offen, kurz): Allgemein, Sprachen, Datei. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Information(groups: List<DetailFacts.Group>, modifier: Modifier) {
    val theme = LocalTheme.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Informationen", style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
        Column(Modifier.fillMaxWidth().contentCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            groups.forEach { g ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(g.title, style = JcType.headline, color = theme.text, modifier = Modifier.semantics { heading() })
                    g.rows.forEach { r ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(r.label, style = JcType.subheadline, color = theme.muted, modifier = Modifier.width(110.dp))
                            Text(r.value, style = JcType.subheadline, color = theme.text, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
