package dev.jellycloud.player.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.Image
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.transformations
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.HintStack
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.Notifications.AppNotification
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalContentRefresh
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTrim
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.design.softEdges
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.settings.largeText
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException

/**
 * "Neu verfügbar" unter der Kopfzeile der Startseite (Apple 116.11, `AvailableHintBanner`; Windows: available-hint.js), Handy und Tablet: angefragte
 * Titel, die ein Abgleich eben als verfuegbar erkannt hat (`NotificationCenter.State.arrived`), mit dem Funkeln und dem Bild des Titels.
 * - Ein Titel: eine Karte; ein Tipp oeffnet ihn (Detailseite der Mediathek, sonst seine Seite bei Seerr, wie die Mitteilung des Systems), das X schliesst.
 * - Mehrere: ein Stapel wie in der Mitteilungszentrale (oben der neueste mit "· +N", darunter hoechstens zwei Kanten). Ein Tipp klappt ihn mit einer
 *   Feder auf: je Titel eine Karte (hoechstens [Notifications.ARRIVALS_SHOWN]) mit eigenem X, darunter "Weniger anzeigen" und "Alle schließen". Das X
 *   des zugeklappten Stapels schliesst alle. Die Bewegung laesst sich mittendrin umkehren (jede Groesse folgt ihrem Ziel mit derselben Feder).
 * Angetippt oder geschlossen gilt fuer den Titel endgueltig; die Eintraege unter Mitteilungen bleiben, wie sie sind. Nicht waehrend der Startanimation
 * und des Players (Apple `AvailableHint.shows`), nicht auf dem Fernseher (die Startseite zeigt ihn dort nicht). `onOpen`: so hoch ist der aufgeklappte
 * Stapel (Pixel, 0 zugeklappt), und ob er den ganzen Platz fuellt und rollt.
 */
@Composable
internal fun AvailableHint(modifier: Modifier = Modifier, onOpen: (height: Float, fills: Boolean) -> Unit) {
    val model = LocalAppModel.current
    val notices by model.notifications.state.collectAsState()
    val account by model.account.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    val splash = LocalStartAnimation.current
    val reduced = LocalMotionReduced.current
    val all = if (notices.profile != null && notices.profile == account?.id) notices.arrived else emptyList()
    val shows = all.isNotEmpty() && !splash && !playing
    // Beim Ausblenden steht noch der letzte Stand da (kein leerer Rahmen, der wegblendet)
    var last by remember { mutableStateOf<List<AppNotification>>(emptyList()) }
    if (all.isNotEmpty()) last = all
    AnimatedVisibility(shows, modifier, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
        BoxWithConstraints { HintStackView(last, reduced, interactive = shows, room = constraints.maxHeight, onOpen = onOpen) }
    }
}

/** Die Feder des Aufklappens (Apple: response 0,45 s, Daempfung 0,86): zuegig, ohne Nachschwingen. */
private val UNFOLD = spring<Float>(dampingRatio = 0.86f, stiffness = 195f)

/** `room`: Platz bis zur Reiterleiste bzw. zur Kapsel darueber (Pixel). */
@Composable
private fun HintStackView(all: List<AppNotification>, reduced: Boolean, interactive: Boolean, room: Int, onOpen: (Float, Boolean) -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    val several = all.size > 1
    var expanded by remember { mutableStateOf(false) }
    // Nur noch ein Titel: wieder eine Karte
    LaunchedEffect(several) { if (!several) expanded = false }
    val open = expanded && several
    val titles = all.take(Notifications.ARRIVALS_SHOWN)
    val keys = titles.map { keyOf(it) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    var buttonHeight by remember { mutableStateOf(0) }
    val measured = keys.all { (heights[it] ?: 0) > 0 } && (!several || buttonHeight > 0)
    val step = with(density) { HintStack.STEP.dp.toPx() }
    val spacing = with(density) { HintStack.SPACING.dp.toPx() }
    val target = if (!measured) null else HintStack.layout(keys.map { heights[it]!!.toFloat() }, if (several) buttonHeight.toFloat() else null,
        if (open) 1f else 0f, step, spacing)
    // "Bewegung reduzieren": der Zustand wechselt als Ueberblendung, ohne dass Karten fahren (Apple: `.id(motionReduced && open)`)
    val spec: AnimationSpec<Float> = if (reduced) snap() else UNFOLD
    val fade = remember { Animatable(1f) }
    LaunchedEffect(open) {
        if (reduced && fade.value == 1f) { fade.snapTo(0f); fade.animateTo(1f, tween(200)) }
    }
    val height = follow(target?.height ?: 0f, spec, measured)
    // Gleich mit dem Ziel gemeldet: was darunter weicht, tut es, waehrend die Karten auseinanderfahren
    val openHeight = if (open && interactive) target?.height ?: 0f else 0f
    LaunchedEffect(openHeight, room) { onOpen(openHeight, openHeight > room) }
    DisposableEffect(Unit) { onDispose { onOpen(0f, false) } }

    fun openTitle(n: AppNotification) {
        model.notifications.arrivedHandled(n.id)
        model.notifications.markRead(n.id)
        opening.open(Notifications.knownTitle(n), model, nav)
    }

    // Passt der aufgeklappte Stapel nicht (Handy quer, kleines Handy, grosse Schrift), rollt er: "Weniger anzeigen" und "Alle schließen" lagen sonst
    // hinter der Reiterleiste oder unter dem Bildschirm und waren nicht zu erreichen. Oben und unten laeuft er aus, solange dort noch etwas herausgerollt ist
    val scroll = rememberScrollState()
    val tall = height > room
    // Jedes Aufklappen beginnt oben (zugeklappt rollt nichts, die Stelle von vorhin bliebe gemerkt)
    LaunchedEffect(open) { if (open) scroll.scrollTo(0) }
    // Karten und Knoepfe messen in ihrer vollen Hoehe (daraus entsteht das Ziel); nach aussen zaehlt die Hoehe, der der Stapel gerade folgt. Mit
    // `height(...)` maessen sie in der anfangs leeren Hoehe 0 und kaemen nie zu ihrer Groesse
    Box(
        Modifier.fillMaxWidth()
            .then(if (tall) Modifier.softEdges(24.dp, below = { scroll.maxValue - scroll.value }) { scroll.value }.verticalScroll(scroll) else Modifier)
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                layout(p.width, height.roundToInt().coerceAtLeast(0)) { p.place(0, 0) }
            }
            .graphicsLayer { alpha = fade.value }.testTag("availableHint"),
    ) {
        if (several) {
            val y = follow(target?.buttonY ?: 0f, spec, measured)
            val shown = follow(if (open) 1f else 0f, spec, measured)
            // Passen beide nicht nebeneinander (schmales Handy, grosse Schrift), stehen sie untereinander: der zweite wurde sonst zu "Alle schließ…"
            FlowRow(
                Modifier.align(Alignment.TopCenter).zIndex(0f).onSizeChanged { buttonHeight = it.height }
                    .graphicsLayer { translationY = y; alpha = shown.coerceIn(0f, 1f) }
                    .then(if (open) Modifier else Modifier.clearAndSetSemantics { }),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StackButton(JcIcons.ChevronUp, stringResource(R.string.avail_less), open && interactive, "availableHintCollapse") { expanded = false }
                StackButton(JcIcons.Close, stringResource(R.string.avail_close_all), open && interactive, "availableHintCloseAll") {
                    model.notifications.arrivedHandled()
                }
            }
        }
        titles.forEachIndexed { i, note ->
            key(keys[i]) {
                val top = i == 0
                val stacked = top && !open
                val card = target?.cards?.getOrNull(i)
                val y = follow(card?.y ?: 0f, spec, measured)
                val scale = follow(card?.scale ?: 1f, spec, measured)
                val h = (heights[keys[i]] ?: 0).toFloat()
                val clip = follow(if (measured) HintStack.clipTop(i, h, if (open) 1f else 0f, step) else 0f, spec, measured)
                // Inhalt der Kanten nicht zu sehen (nur ihr Glas); tiefer als die zwei Kanten zugeklappt ganz weg
                val content = follow(if (top || open) 1f else 0f, spec, measured)
                val whole = follow(if (top || open || i <= HintStack.EDGES) 1f else 0f, spec, measured)
                val active = interactive && (top || open)
                val margin = with(density) { 60.dp.toPx() }
                // Eine eben hinzugekommene Karte steht erst da, wenn sie gemessen ist (die uebrigen bleiben derweil, wo sie sind)
                val known = h > 0f
                Box(
                    Modifier.fillMaxWidth().zIndex((titles.size - i).toFloat())
                        .onSizeChanged { heights[keys[i]] = it.height }
                        .graphicsLayer {
                            translationY = y; scaleX = scale; scaleY = scale
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            alpha = if (known) whole.coerceIn(0f, 1f) else 0f
                        }
                        // Zugeklappt nur der Streifen unter der Karte davor (kein Glas hinter der obersten); Schatten seitlich und unten bleiben
                        .drawWithContent {
                            clipRect(-margin, if (clip > 0.5f) clip else -margin, size.width + margin, size.height + margin) { this@drawWithContent.drawContent() }
                        }
                        .then(if (active) Modifier else Modifier.clearAndSetSemantics { }),
                ) {
                    HintCard(
                        note = note,
                        title = if (stacked) stringResource(R.string.avail_title) else note.title,
                        message = if (stacked && several) stringResource(R.string.avail_more, note.title, all.size - 1)
                            else if (stacked) note.title
                            else stringResource(if (note.mediaType == "movie") R.string.avail_movie else R.string.avail_series),
                        closeLabel = stringResource(if (stacked && several) R.string.avail_close_all else R.string.avail_close),
                        openHint = stringResource(if (stacked && several) R.string.avail_shows_all else R.string.avail_opens),
                        contentAlpha = content.coerceIn(0f, 1f),
                        enabled = active,
                        onOpen = { if (stacked && several) expanded = true else openTitle(note) },
                        onClose = { if (stacked) model.notifications.arrivedHandled() else model.notifications.arrivedHandled(note.id) },
                    )
                }
            }
        }
    }
}

private fun keyOf(n: AppNotification) = "${n.mediaType}-${n.tmdbId}"

/**
 * Folgt `target` mit `spec`; der erste Wert, sobald alles gemessen ist (`ready`), steht sofort (keine Fahrt aus dem Nichts). Mehrere Groessen mit
 * derselben Feder und demselben Anlass laufen gleich: ein Aufklappen ist eine Bewegung, und ein Umkehren mittendrin nimmt die Geschwindigkeit mit.
 */
@Composable
private fun follow(target: Float, spec: AnimationSpec<Float>, ready: Boolean): Float {
    val anim = remember { Animatable(target) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(target, ready) {
        if (!ready) return@LaunchedEffect
        if (!placed) { anim.snapTo(target); placed = true } else anim.animateTo(target, spec)
    }
    return if (placed) anim.value else target
}

/**
 * Eine Karte (Apple `HeaderHintCard` mit `closeButton`): Glas mit 26 dp Rundung; links das Funkeln, daneben Titel und Zeile darunter, rechts das Bild
 * des Titels und das X als runde Flaeche (32 dp, kein Glas auf Glas) in einer Trefferflaeche von 48 dp. Ein Tipp auf Symbol, Text und Bild fuehrt
 * `onOpen` aus, das X `onClose`. `contentAlpha`: Deckkraft des Inhalts ohne das Glas (Kante unter einem Stapel).
 */
@Composable
private fun HintCard(
    note: AppNotification, title: String, message: String, closeLabel: String, openHint: String, contentAlpha: Float, enabled: Boolean,
    onOpen: () -> Unit, onClose: () -> Unit,
) {
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(26.dp)
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).graphicsLayer { alpha = contentAlpha }.pressFeedback(press, 0.98f, focusShape = shape)
                .clickable(press, null, enabled = enabled, role = Role.Button, onClickLabel = openHint, onClick = onOpen)
                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 8.dp)
                .testTag("availableHintOpen"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(JcIcons.Sparkle, null, tint = theme.text, modifier = Modifier.size(26.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = JcType.headline, color = theme.text)
                Text(message, style = JcType.subheadline, color = theme.text.copy(alpha = 0.8f))
            }
            // Grosse Schrift braucht auf dem Handy die ganze Breite: neben dem Bild brach "verfügbar" mitten im Wort um
            if (!largeText() || LocalLayout.current.width >= 600.dp) AvailableArtwork(note)
        }
        val close = remember { MutableInteractionSource() }
        Box(
            Modifier.padding(end = 8.dp).graphicsLayer { alpha = contentAlpha }.size(48.dp).pressFeedback(close, 0.9f).clip(CircleShape)
                .clickable(close, null, enabled = enabled, role = Role.Button, onClick = onClose)
                .semantics { contentDescription = closeLabel }
                .testTag("availableHintClose"),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(32.dp).background(theme.text.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(JcIcons.Close, null, tint = theme.text, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Eine Kapsel unter dem aufgeklappten Stapel (Apple: Glas des Systems, Schrift 15 halbfett, mindestens 44 hoch; hier 48 zum Beruehren). */
@Composable
private fun StackButton(icon: ImageVector, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val shape = CircleShape
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.heightIn(min = 48.dp).pressFeedback(press, 0.96f).background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape, elevation = 8.dp)
            .clip(shape).clickable(press, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = theme.text, modifier = Modifier.size(16.dp))
        Text(label, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Was das Bild einer Karte zeigt (Apple `AvailableArtwork.kind`): das Logo, sonst das Miniaturbild (Thumb), sonst das Poster. */
internal enum class ArtKind { LOGO, THUMB, POSTER }

internal fun artKind(hasLogo: Boolean, hasThumb: Boolean, hasPoster: Boolean): ArtKind? =
    if (hasLogo) ArtKind.LOGO else if (hasThumb) ArtKind.THUMB else if (hasPoster) ArtKind.POSTER else null

/**
 * Das Bild eines Titels (Apple `AvailableArtwork`): das Logo aus der Mediathek (eingepasst in 120 x 40, auf dem Handy 84 x 36), sonst ihr Miniaturbild
 * (78 x 44), sonst das Poster (30 x 44; aus der Mediathek, zuletzt das von Seerr aus der Mitteilung). Bis der Eintrag der Mediathek gefunden ist, steht
 * nichts da (kein Platzhalter, der danach die Form wechselt). Schmuck fuer die Bedienungshilfen: der Name steht daneben.
 * Was die Suche ergab, merkt sich die Seite (nicht bei jedem Aufbau der Karte neu). Ohne Treffer zeigt sie das Poster und fragt beim naechsten Aufbau und
 * wenn die App nachlaedt noch einmal: auch ein Aussetzer des Servers sieht so aus, und bis 1.2.128 blieb es danach bis zum Beenden der App beim Poster.
 */
@Composable
private fun AvailableArtwork(note: AppNotification) {
    val model = LocalAppModel.current
    val artwork = LocalArtwork.current
    val client by model.client.collectAsState()
    val compact = !LocalLayout.current.isTablet
    val c = client
    // Je Titel; die Seite gehoert einem Profil, ein anderes beginnt mit einer neuen
    val found = retained("availableFound") { HashMap<String, BaseItem?>() }
    val key = keyOf(note)
    var searched by remember(key) { mutableStateOf(found.containsKey(key)) }
    var item by remember(key) { mutableStateOf(found[key]) }
    val refresh by LocalContentRefresh.current.collectAsState()
    LaunchedEffect(key, c?.baseUrl, refresh) {
        if (item == null && c != null) {
            item = try {
                c.itemByTmdb(note.tmdbId, note.mediaType == "movie")
            } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                if (e.isUnauthorized) model.sessionExpired(c)
                null
            } catch (_: Exception) { null }
            found[key] = item
        }
        searched = true
    }
    if (!searched) return
    val i = item
    val logo = i?.let { artwork?.logo(it, 360)?.url }
    val thumb = i?.takeIf { Handoff.titleThumb(it) != null }?.let { artwork?.titleThumb(it, 240)?.url }
    val poster = i?.let { artwork?.poster(it, 160)?.url } ?: SeerrClient.imageUrl("w185", note.posterPath)
    when (artKind(logo != null, thumb != null, poster != null)) {
        ArtKind.LOGO -> LogoArt(logo!!, compact)
        ArtKind.THUMB -> ArtImage(thumb, 78.dp, 44.dp, 8.dp, "availableArtThumb")
        ArtKind.POSTER -> ArtImage(poster, 30.dp, 44.dp, 6.dp, "availableArtPoster")
        null -> Unit
    }
}

/**
 * Das Logo, eingepasst in 120 x 40 (Handy 84 x 36), so breit wie eingepasst (ein hohes Logo naehme dem Text sonst Platz); die Zeile ist 40 hoch,
 * die Karte springt nicht. Selbst geladen (im Rahmen als Groesse der Anfrage): die Breite ergibt sich aus dem zugeschnittenen Bild, vorher nimmt es
 * keinen Platz. Bis es da ist, steht nichts; dann blendet es ein wie die uebrigen Bilder (bei "Bewegung reduzieren" sofort).
 */
@Composable
private fun LogoArt(url: String, compact: Boolean) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val reduced = LocalMotionReduced.current
    val maxW = if (compact) 84.dp else 120.dp
    val maxH = if (compact) 36.dp else 40.dp
    var image by remember(url) { mutableStateOf<Image?>(null) }
    val refresh by LocalContentRefresh.current.collectAsState()
    LaunchedEffect(url, maxW, maxH, refresh) {
        if (image != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(with(density) { maxW.roundToPx() }, with(density) { maxH.roundToPx() })
            .transformations(LogoTrim).build()
        image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image
    }
    val img = image ?: return
    if (img.width <= 0 || img.height <= 0) return
    val ratio = img.width.toFloat() / img.height
    val painter = remember(img) { img.asPainter(context) }
    val alpha = remember(img) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(img) { alpha.animateTo(1f, tween(320)) }
    Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(painter, null, Modifier.size(minOf(maxW, maxH * ratio), minOf(maxH, maxW / ratio))
            .graphicsLayer { this.alpha = alpha.value }.testTag("availableArtLogo"), contentScale = ContentScale.Fit)
    }
}

@Composable
private fun ArtImage(url: String?, width: Dp, height: Dp, radius: Dp, tag: String) {
    RemoteImage(url, Modifier.size(width, height).clip(RoundedCornerShape(radius)).testTag(tag))
}
