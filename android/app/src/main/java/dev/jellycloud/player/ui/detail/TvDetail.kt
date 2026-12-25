package dev.jellycloud.player.ui.detail

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.Person
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.CardImage
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PlayedMark
import dev.jellycloud.player.design.ProgressBar
import dev.jellycloud.player.design.TvChoiceButton
import dev.jellycloud.player.design.TvHeaderBackdrop
import dev.jellycloud.player.design.TvRatingBadge
import dev.jellycloud.player.design.cardClick
import dev.jellycloud.player.design.cardPress
import dev.jellycloud.player.design.tvPlatter
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page

// Detailseite auf dem Fernseher (Apple TV `DetailView`, Plan-Apple-B118 TV2b): das Bild fuellt den ersten Bildschirm, unten links Titel, Angaben,
// Handlung und Knoepfe, unten rechts die Hauptrollen; darunter Spuren, "Folgen" mit der Staffelwahl und die Folgen als Liste (TV2c), Besetzung,
// Aehnliche, Informationen als Glasfeld. Bis 1.2.75 (Plan 8 T2, Vorbild Google TV) stand das Bild oben rechts und der Kopf war so hoch wie sein Inhalt.

/**
 * Bildkopf (Apple TV `DetailBackdrop` und `tvTopBlock`): das Bild ueber den ganzen ersten Bildschirm (`modifier` gibt die Hoehe, `TvHeaderBackdrop`); unten
 * links eine Spalte mit Logo bzw. Titel (bei einer Folge darueber das Logo der Serie als Weg zu ihr), Art und Genres mit der Freigabe als Marke, Slogan
 * und Handlung, Jahr und Laufzeit mit den Tags der Datei, darunter die Knoepfe; unten rechts die ersten Hauptrollen. Unten ausgerichtet: ein hoher Titel
 * oder die aufgeklappte Handlung wachsen nach oben ins Bild, die Knoepfe bleiben stehen. Eine Fokusgruppe ueber die ganze Breite: wer von oben oder unten
 * hineinkommt, landet auf "Abspielen" (Apple `focusSection`, `defaultFocus(.play)`; vorher fing ihn der Knopf, der zufaellig ueber der Spur stand).
 */
@Composable
internal fun TvDetailTop(
    shown: BaseItem, store: DetailStore, sources: List<MediaSource>, source: MediaSource?, audio: MediaStream?, audioIndex: Int?, subtitleIndex: Int,
    onToggle: (DetailStore.Toggle) -> Unit, modifier: Modifier,
) {
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val backdropItem = backdropSource(shown, store)
    // Folgen dem, was der Server zeigt (Apple 118.1, wie auf Handy und Tablet)
    val backdrop = remember(backdropItem.id, backdropItem.face) { artwork?.backdrop(backdropItem, 1920) }
    // Bei einer Folge das Logo ihrer Serie (`Artwork.logo` nimmt das des Eintrags, der es traegt)
    val logo = remember(shown.id, shown.face) { artwork?.logo(shown, 700) }
    val target = rememberPlayTarget(shown, store)
    val play = remember { FocusRequester() }
    Box(modifier.fillMaxWidth().testTag("tvDetailHead")) {
        TvHeaderBackdrop(backdrop?.url, backdrop?.blurHash, Modifier.matchParentSize())
        // Unten 37 (Apple 64 pt ueber dem sicheren Bereich des Fernsehers und 10 pt unter der Reihe)
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = layout.pad, end = layout.pad, bottom = 37.dp)
                .focusProperties {
                    onEnter = {
                        if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) runCatching { play.requestFocus() }
                    }
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(30.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                // Von der Handlung nach unten auf "Abspielen", nicht auf den runden Knopf, der zufaellig unter ihrer Mitte steht (ein Umschalter);
                // solange "Abspielen" nicht waehlbar ist, wie sonst
                TvTitleBlock(shown, store, source, audio, logo?.url, play.takeIf { !hasTvPlay(shown) || target != null })
                TvActions(shown, target, store, sources, source, audioIndex, subtitleIndex, onToggle, play)
            }
            TvStarring(starringNames(shown.people))
        }
    }
}

/**
 * Titel und Angaben im Bildkopf (Apple TV `titleBlock` und `tvTail`): Logo (300 x 75, Apple 600 x 150 Punkte) bzw. Titel, bei einer Folge ihr Name unter
 * dem Logo der Serie; Art und bis zu drei Genres mit der Freigabe als Marke; Slogan und Handlung (430 breit, Apple 860); Jahr, Laufzeit und Bewertung mit
 * den Tags der Datei.
 */
@Composable
private fun TvTitleBlock(shown: BaseItem, store: DetailStore, source: MediaSource?, audio: MediaStream?, logoUrl: String?, below: FocusRequester?) {
    val theme = LocalTheme.current
    val name = shown.name.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (shown.isEpisode) {
            if (shown.seriesId != null) SeriesLogoLink(shown, logoUrl, Alignment.BottomStart)
            else shown.seriesName?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.headline, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(name, style = JcType.title, color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = OVERVIEW_WIDTH).semantics { heading() })
        } else {
            LogoTitle(logoUrl, name, width = 300.dp, height = 75.dp, alignment = Alignment.BottomStart) {
                Text(name, style = JcType.largeTitle, color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = OVERVIEW_WIDTH).semantics { heading() })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                val ink = theme.text.copy(alpha = 0.9f)
                Text(Format.kindAndGenres(shown.type, shown.genres), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                shown.officialRating?.takeIf { it.isNotBlank() }?.let { TvRatingBadge(it, ink) }
            }
            val tagline = shown.taglines?.firstOrNull()?.takeIf { it.isNotBlank() }
            val overview = shown.overview?.takeIf { it.isNotBlank() }
            if (tagline != null || overview != null) {
                Column(Modifier.widthIn(max = OVERVIEW_WIDTH), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    tagline?.let { Text(it, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text) }
                    overview?.let { TvExpandableText(it, below = below) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                val meta = tvMetaLine(shown, if (store.detailsReady && shown.isCollection) store.collection.size else null, store.parts?.totalSeconds)
                if (meta.isNotEmpty()) Text(meta, style = JcType.subheadline, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                DetailTags(shown, store, source, audio)
            }
        }
    }
}

/** Breite der Handlung im Bildkopf (Apple TV 860 Punkte). */
private val OVERVIEW_WIDTH = 430.dp

/** Die ersten drei Darsteller (Apple TV `tvStarring`); die ganze Besetzung steht weiter unten auf der Seite. */
internal fun starringNames(people: List<Person>?): List<String> =
    people.orEmpty().filter { it.type == "Actor" }.mapNotNull { p -> p.name?.trim()?.takeIf { it.isNotEmpty() } }.take(3)

/**
 * Unten rechts im Bildkopf (Apple TV `tvStarring`): "In den Hauptrollen A, B und C", der Anfang gedaempft, die Namen halbfett; hoechstens drei Zeilen,
 * 220 breit (Apple 440 Punkte). Gemeinsam fuer die Detailseite und die Seite eines Seerr-Titels.
 */
@Composable
internal fun TvStarring(names: List<String>, modifier: Modifier = Modifier) {
    if (names.isEmpty()) return
    val theme = LocalTheme.current
    val lead = stringResource(R.string.starring)
    val list = Format.andList(names)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = theme.muted)) { append(lead) }
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(list) }
        },
        style = JcType.subheadline, color = theme.text, maxLines = 3, overflow = TextOverflow.Ellipsis,
        modifier = modifier.widthIn(max = 220.dp).padding(bottom = 6.dp),
    )
}

/**
 * Handlung im Bildkopf (Apple TV `ExpandableText`): hoechstens `lines` Zeilen. Ist sie laenger, ist der Text selbst das Bedienelement wie die
 * Beschreibungen des Systems: mit dem Fokus ein heller Platz dahinter (Schriftfarbe, 16 %), leicht angehoben; Auswaehlen klappt auf und zu. Der Platz
 * ragt ueber den Text hinaus, der Text bleibt buendig mit seiner Spalte. Passt sie ganz hinein, nimmt sie keinen Fokus an. `below`: dorthin geht der
 * Fokus nach unten (der Hauptknopf; sonst entschiede die Lage, und unter der Mitte der breiten Handlung steht irgendein Knopf).
 */
@Composable
internal fun TvExpandableText(
    text: String, style: TextStyle = JcType.body, color: Color = LocalTheme.current.text, lines: Int = 3, below: FocusRequester? = null,
) {
    val reduced = LocalMotionReduced.current
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var long by remember(text) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Text(
        text, style = style, color = color, maxLines = if (expanded) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) long = it.hasVisualOverflow },
        modifier = Modifier.outset(PLATTER_X, PLATTER_Y)
            .tvPlatter(interaction, 12.dp)
            .focusProperties { if (below != null) down = below }
            .clickable(interaction, null, enabled = long || expanded, role = Role.Button,
                onClickLabel = stringResource(if (expanded) R.string.less else R.string.more)) { expanded = !expanded }
            .padding(horizontal = PLATTER_X, vertical = PLATTER_Y)
            .animateContentSize(if (reduced) snap() else Motion.move()),
    )
}

/** So weit ragt der helle Platz des Fokus ueber den Text hinaus (Apple 18 x 10 Punkte). */
private val PLATTER_X = 9.dp
private val PLATTER_Y = 5.dp

/** Belegt in der Spalte `x`/`y` weniger als gezeichnet: der Inhalt ragt um so viel nach allen Seiten hinaus (negativer Rand). */
private fun Modifier.outset(x: Dp, y: Dp): Modifier = layout { measurable, constraints ->
    val dx = x.roundToPx()
    val dy = y.roundToPx()
    val placeable = measurable.measure(constraints.offset(2 * dx, 2 * dy))
    layout((placeable.width - 2 * dx).coerceAtLeast(0), (placeable.height - 2 * dy).coerceAtLeast(0)) { placeable.place(-dx, -dy) }
}

/**
 * Ueber den Folgen (Apple TV `seasonSection`, Plan-Apple-B118 TV2c): "Folgen", rechts daneben die Staffelwahl als Feld mit dem Namen der gewaehlten;
 * Auswaehlen oeffnet die Staffeln mit einem Haken an der gewaehlten. Mit nur einer Staffel steht die Ueberschrift allein. Eine Fokusgruppe (Apple
 * `focusSection`): von unten, auch von "Erneut versuchen" (Apple 115.8), kommt der Fokus auf das Feld. Bis 1.2.76 die Staffeln als Reiter.
 */
@Composable
internal fun TvEpisodesHeader(store: DetailStore, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val seasons = store.seasons
    var open by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().focusGroup(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.episodes_heading), style = JcType.rowTitle, color = theme.text, maxLines = 1,
            modifier = Modifier.weight(1f).semantics { heading() })
        if (seasons.size > 1) {
            val selected = seasons.firstOrNull { it.id == store.selectedSeason } ?: seasons.first()
            Box {
                TvChoiceButton("", seasonName(selected), { open = true }, icon = JcIcons.Layers)
                AppMenu(open, { open = false }, title = stringResource(R.string.seasons)) {
                    seasons.forEach { s -> AppMenuItem(seasonName(s), { open = false; onPick(s.id) }, checked = s.id == selected.id) }
                }
            }
        }
    }
}

/** Name einer Staffel; ohne Namen "Staffel N". */
@Composable
internal fun seasonName(season: BaseItem): String = season.name ?: stringResource(R.string.season_n, (season.indexNumber ?: "").toString())

/** Standbild einer Folge in der Liste (Apple TV 286 x 160,6 Punkte). */
private val THUMB_WIDTH = 143.dp
private val THUMB_HEIGHT = 80.dp

/**
 * Kamen die Folgen nach "Erneut versuchen" und hatte der Knopf den Fokus, bekommt ihn die erste Folge (Apple 115.8, `episodesRetryFocused`); sonst
 * ginge er mit dem Knopf verloren. `noteFocused`: der Hinweis mit dem Knopf hat den Fokus; `pending`: die erste Folge soll ihn nehmen.
 */
internal class EpisodeRetryFocus {
    val first = FocusRequester()
    var noteFocused = false
    var pending by mutableStateOf(false)
}

/**
 * Eine Folge in der Liste unter "Folgen" (Apple TV `EpisodeRow`): links das Standbild (Auswaehlen spielt sie; Fortschritt, gesehen), rechts Titel,
 * Laufzeit und zwei Zeilen Handlung mit einem Pfeil (Auswaehlen oeffnet ihre Seite). Zwei Ziele fuer den Fokus nebeneinander: das Bild waechst wie
 * eine Karte, der Text bekommt den hellen Platz; langes Druecken oeffnet bei beiden das Menue der Folge. `retryFocus` nur an der ersten Folge.
 */
@Composable
internal fun TvEpisodeRow(e: BaseItem, modifier: Modifier = Modifier, retryFocus: EpisodeRetryFocus? = null) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val play = LocalPlayItem.current
    val nav = LocalNavigator.current
    val image = remember(e.id, e.face, artwork) { artwork?.thumb(e, 400) }
    val thumb = remember { MutableInteractionSource() }
    val info = remember { MutableInteractionSource() }
    val title = listOfNotNull(e.indexNumber?.let { "$it." }, e.name).joinToString(" ").ifEmpty { e.id }
    val playLabel = stringResource(R.string.play_title, title)
    if (retryFocus != null) LaunchedEffect(retryFocus.pending) {
        if (!retryFocus.pending) return@LaunchedEffect
        retryFocus.pending = false
        withFrameNanos { }
        runCatching { retryFocus.first.requestFocus() }
    }
    WithItemActions(e, modifier) { onLong ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(17.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.then(if (retryFocus != null) Modifier.focusRequester(retryFocus.first) else Modifier)
                .cardClick(thumb, playLabel, { play(PlayRequest(e)) }, onLong).semantics { contentDescription = playLabel }) {
                CardImage(image, THUMB_WIDTH, THUMB_HEIGHT, e.name, Modifier.cardPress(thumb), placeholderText = false) {
                    Icon(JcIcons.PlayCircle, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.align(Alignment.Center).size(26.dp))
                    val p = e.userData?.playedPercentage
                    if (p != null && p > 0 && p < 100) ProgressBar((p / 100).toFloat(), Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp))
                    Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { PlayedMark(e) }
                }
            }
            // Oben ausgerichtet im Platz so hoch wie das Bild (Apple `frame(minHeight: thumbHeight, alignment: .top)`)
            Box(
                Modifier.weight(1f).heightIn(min = THUMB_HEIGHT)
                    .cardClick(info, stringResource(R.string.episode_info, title), { nav.push(Page.Detail(e.id, e.name)) }, onLong)
                    .tvPlatter(info, 16.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Format.runtime(e.runtimeSeconds)?.let { Text(it, style = JcType.caption, color = theme.muted, maxLines = 1) }
                        e.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.caption, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    Icon(JcIcons.ChevronRight, null, tint = theme.muted, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}
