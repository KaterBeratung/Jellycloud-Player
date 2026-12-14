package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.tween
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags

// Karten im Stil der Windows- und der Apple-App (Cards.swift, .card in app.css): grosser Radius, feiner heller Rand, weicher Schatten, Verlauf
// von unten. Eine Umsetzung fuer jedes Plakat (Mediathek, Seerr, Anfragen) und eine fuer Querformat-Karten (Weiterschauen, Als Naechstes).

/** Rundung der Karten: 14 wie die Apple-App auf dem Handy (fest, Preferences.cornerRadius); die Windows-App hat bei groesseren Karten 18. */
val LocalCardRadius = staticCompositionLocalOf { 14.dp }

/** Bildadressen des angemeldeten Servers; null vor der Anmeldung (Bildaufnahmen, Vorschau). */
val LocalArtwork = staticCompositionLocalOf<Artwork?> { null }

/** Rahmen einer Karte: Rundung, feiner heller Rand, Schatten einer einfachen Flaeche dahinter. */
fun Modifier.cardChrome(radius: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .shadow(8.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.55f))
        .clip(shape)
        .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
}

/** Ein Bild vom Server mit Verlauf nach unten (Lesbarkeit der Tags und des Fortschritts). */
@Composable
fun CardImage(image: Artwork.Image?, width: Dp, height: Dp, title: String?, modifier: Modifier = Modifier, overlay: @Composable BoxScope.() -> Unit = {}) {
    val radius = LocalCardRadius.current
    Box(modifier.size(width, height).cardChrome(radius)) {
        RemoteImage(image?.url, Modifier.fillMaxSize(), placeholderTitle = title, blurHash = image?.blurHash)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.58f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.42f))))
        overlay()
    }
}

/**
 * Hochformat-Plakat: Bild mit Verlauf, Tags unten links, Stand oben rechts (gesehen, ungesehene Folgen), darunter Titel und eine Angabe.
 * Die eine Umsetzung fuer jedes Plakat; Titel der Mediathek nehmen `PosterCard(item)`, Seerr und Anfragen geben Inhalt und Tags selbst.
 */
@Composable
fun PosterCard(
    title: String,
    subtitle: String?,
    image: Artwork.Image?,
    modifier: Modifier = Modifier,
    width: Dp = LocalLayout.current.posterWidth,
    tags: List<MediaTag> = emptyList(),
    placeholderTitle: String? = title,
    busy: Boolean = false,
    mark: @Composable () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)?,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .width(width)
            .cardClick(interaction, title, onClick, onLongClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CardImage(image, width, width * 1.5f, placeholderTitle, Modifier.cardPress(interaction)) {
            if (tags.isNotEmpty()) MediaTagRow(tags, Modifier.align(Alignment.BottomStart).padding(6.dp), limit = 2, short = true)
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { mark() }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center).size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
        }
        CardText(title, subtitle)
    }
}

/** Plakat eines Titels der Mediathek. */
@Composable
fun PosterCard(item: BaseItem, modifier: Modifier = Modifier, width: Dp = LocalLayout.current.posterWidth, onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)?) {
    val artwork = LocalArtwork.current
    // Bild und Tags folgen dem, was der Server zeigt (BaseItem.face, Apple 118.1): ein getauschtes Plakat erscheint nach dem Nachladen
    val image = remember(item.id, item.face, artwork) { artwork?.poster(item, maxWidth = 400) }
    PosterCard(
        title = item.cardTitle,
        subtitle = if (item.isEpisode) Format.episodeLabel(item) else item.productionYear?.toString(),
        image = image, modifier = modifier, width = width, tags = remember(item.id, item.face) { MediaTags.cardTags(item) },
        placeholderTitle = if (item.isEpisode) item.seriesName else item.name,
        mark = { PlayedMark(item) }, onLongClick = onLongClick, onClick = onClick,
    )
}

/** Querformat-Karte (Weiterschauen, Als Naechstes) mit Fortschrittsbalken. */
@Composable
fun ThumbCard(item: BaseItem, modifier: Modifier = Modifier, width: Dp = LocalLayout.current.landscapeWidth, onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)?) {
    val artwork = LocalArtwork.current
    val image = remember(item.id, item.face, artwork) { artwork?.thumb(item, maxWidth = 640) }
    val interaction = remember { MutableInteractionSource() }
    Column(modifier.width(width).cardClick(interaction, item.cardTitle, onClick, onLongClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardImage(image, width, width * 9f / 16f, if (item.isEpisode) item.seriesName else item.name, Modifier.cardPress(interaction)) {
            val percent = item.userData?.playedPercentage
            if (percent != null && percent > 0 && percent < 100) {
                ProgressBar((percent / 100).toFloat(), Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp))
            }
            MediaTagRow(remember(item.id, item.face) { MediaTags.cardTags(item) }, Modifier.align(Alignment.TopStart).padding(6.dp), limit = 2, short = true)
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { PlayedMark(item) }
        }
        CardText(item.cardTitle, if (item.isEpisode) Format.episodeLabel(item) else item.productionYear?.toString())
    }
}

@Composable
private fun CardText(title: String, subtitle: String?) {
    val theme = LocalTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title.ifEmpty { " " }, style = JcType.cardTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = JcType.cardDetail, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Tippen und langes Druecken einer Karte (langes Druecken oeffnet das Kontextmenue, mit Haptik). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.cardClick(interaction: MutableInteractionSource, label: String, onClick: (() -> Unit)?, onLongClick: (() -> Unit)?): Modifier {
    if (onClick == null) return this
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Die Karte mit dem Fokus liegt ueber ihren Nachbarn (sie waechst, `cardPress`)
    val focused by interaction.collectIsFocusedAsState()
    // Die Seite merkt sich die Karte mit dem Fokus und gibt ihn ihr bei der Rueckkehr wieder (`FocusMemory`)
    val memory = LocalFocusMemory.current
    val requester = remember { androidx.compose.ui.focus.FocusRequester() }
    if (memory != null) androidx.compose.runtime.DisposableEffect(memory, label) {
        memory.requesters[label] = requester
        onDispose { if (memory.requesters[label] === requester) memory.requesters.remove(label) }
    }
    androidx.compose.runtime.LaunchedEffect(focused) {
        if (focused && memory != null) {
            memory.focused = label
            memory.wantsPrimary = false
            // Eine Karte ausserhalb jeder Reihe mit Gedaechtnis (`cardFocusSlot`): die Liste von vorhin entscheidet nicht mehr ueber die Rueckkehr
            if (memory.list?.hasFocus != true) memory.list = null
        }
    }
    return this.zIndex(if (focused) 1f else 0f)
        .then(if (memory != null) Modifier.focusRequester(requester) else Modifier)
        .combinedClickable(
        interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = label,
        onLongClickLabel = if (onLongClick != null) stringResource(R.string.more) else null,
        onLongClick = onLongClick?.let { { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); it() } },
        onClick = onClick,
    )
}

/**
 * Fortschritt auf einer Karte. Waechst beim Erscheinen von links bis zum Stand: der Balken hat seine endgueltige Breite und schiebt sich aus
 * dem linken Rand der Spur herein (eine Verschiebung, kein neues Layout je Bild).
 */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    val shift = remember { Animatable(if (reduced) 0f else 1f) }
    LaunchedEffect(Unit) { if (shift.value > 0f) shift.animateTo(0f, tween(800, delayMillis = 350, easing = Motion.Ease)) }
    BoxWithConstraints(modifier.height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.3f))) {
        val width = maxWidth * fraction.coerceIn(0f, 1f)
        val px = with(LocalDensity.current) { width.toPx() }
        Box(Modifier.width(width).fillMaxHeight().graphicsLayer { translationX = -px * shift.value }.clip(CircleShape).background(theme.accentOnImage))
    }
}

/** Stand oben rechts auf der Karte: Haken in der Akzentfarbe, wenn gesehen; bei Serien, Staffeln, Sammlungen die Zahl der ungesehenen. */
@Composable
fun PlayedMark(item: BaseItem) {
    val theme = LocalTheme.current
    val played = item.userData?.played == true
    val unplayed = item.userData?.unplayedItemCount ?: 0
    val watched = stringResource(R.string.watched)
    CappedFontScale {
        if (played) {
            Box(
                Modifier.size(24.dp).shadow(4.dp, CircleShape).background(theme.accent, CircleShape).semantics { contentDescription = watched },
                contentAlignment = Alignment.Center,
            ) { Icon(JcIcons.Check, null, tint = theme.ink, modifier = Modifier.size(14.dp)) }
        } else if (item.groupsChildren && unplayed > 0) {
            val spoken = stringResource(R.string.unwatched_n, unplayed)
            Box(
                Modifier.defaultMinSize(24.dp, 24.dp).shadow(4.dp, CircleShape).background(theme.accent, RoundedCornerShape(50))
                    .padding(horizontal = 7.dp).semantics { contentDescription = spoken },
                contentAlignment = Alignment.Center,
            ) { Text("$unplayed", style = JcType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = theme.ink) }
        }
    }
}

/** Reihentitel: 20 fett, enger Zeichenabstand; mit Pfeil, wenn er zur ganzen Bibliothek fuehrt. Fuer TalkBack eine Ueberschrift. */
@Composable
fun RowTitle(title: String, modifier: Modifier = Modifier, showsChevron: Boolean = false, onClick: (() -> Unit)? = null) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .then(if (onClick != null) Modifier.pressFeedback(interaction).clickable(interaction, null, role = Role.Button, onClick = onClick) else Modifier)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = JcType.rowTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (showsChevron) Icon(JcIcons.ChevronRight, null, tint = theme.muted, modifier = Modifier.size(18.dp))
    }
}

/** Abstand am Ende einer Seite, damit der Inhalt nicht unter der Tab-Leiste endet. */
@Composable
fun BottomSpacer(height: Dp = 24.dp) = Spacer(Modifier.height(height))
