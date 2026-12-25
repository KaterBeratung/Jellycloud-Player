package dev.jellycloud.player.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.AppNews
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.design.icon
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.ui.notifications.newsLook
import kotlinx.coroutines.delay
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.pressFeedback

// Kapseln ueber der Reiterleiste (Vorlage: NoticeCapsule.swift der Apple-App), Handy und Tablet: die Frage "Filter und Sortierung merken?" (Apple Build
// 115.4), der Hinweis "Verbunden über …" (115.9), "Neu: …" (115.10) und "Filter zurücksetzen" (116.1). In Form, Hoehe und Breite wie "Auf diesem Gerät
// fortsetzen" (`HandoffCapsule`), buendig mit der Reiterleiste und 8 dp darueber; ein Bedienelement ueber dem Inhalt, es schiebt nichts. Nie zwei Kapseln
// zugleich (Apple BottomCapsule): "Auf diesem Gerät fortsetzen" steht nur auf der Startseite, Frage und Zuruecksetzen nur auf einer Mediathek; ein Hinweis
// steht vor der Frage, die Frage vor dem Zuruecksetzen.

/** "Neu: …" fuer diese Neuerungen eines Profils (Kennungen in ihrer Rangfolge); `seq` zaehlt jede gezeigte Kapsel. */
data class NewsNotice(val seq: Long, val profile: String, val ids: List<String>)

/** Rueckmeldung eines vergeblichen "Erneut versuchen" (Apple 121.5): kurzer Grund und Lage (null: ein anderer Fehler, Warnzeichen). */
data class RetryNotice(val seq: Long, val notice: ConnectionTrouble.Notice)

/**
 * Der Hinweis, der gerade ueber der Reiterleiste steht (Apple `AppModel.notice`): "Verbunden über …", "Neu: …" oder der Grund eines vergeblichen
 * "Erneut versuchen", nie zwei; gehalten von `MainShell`, damit die Frage und ein anderer Hinweis hinter ihm warten.
 */
@Stable
class BottomNotice {
    var shown by mutableStateOf<AppModel.AddressNotice?>(null)
    var news by mutableStateOf<NewsNotice?>(null)
    var retry by mutableStateOf<RetryNotice?>(null)
    internal var newsSeq = 0L
    private var retrySeq = 0L
    /** Ein Hinweis steht (die Frage und ein weiterer Hinweis warten). */
    val busy: Boolean get() = shown != null || news != null || retry != null

    /**
     * Ein Versuch scheiterte: sein Grund steht sofort da und nimmt den Platz eines anderen Hinweises (wie Apple: ein Platz fuer Hinweise). Die Rueckmeldung
     * gilt einem Tipp des Nutzers; ohne sie saehe ein Versuch, der in Millisekunden scheitert, aus wie keiner.
     */
    fun showRetry(notice: ConnectionTrouble.Notice) {
        shown = null
        news = null
        retry = RetryNotice(++retrySeq, notice)
    }
}

/**
 * "Filter und Sortierung merken?" (Wunsch des Nutzers an die Apple-App: "in der Kapsel wo Auf dem Gerät fortsetzen ist", X und Haken, "in einer kapsel
 * nicht getrennt"): links die Frage, rechts darin X und Haken als runde Knoepfe ohne eigenes Glas (kein Glas auf Glas), Trefferflaeche je 48 dp.
 * Haken: merken (die Auswahl, die gerade gilt, gleich mit); X: endgueltig nicht merken. Beides beantwortet die Frage fuer dieses Profil. Steht gerade
 * ein Hinweis (`waiting`), wartet sie, bis er geht.
 */
@Composable
fun BoxScope.FilterQuestionCapsule(waiting: Boolean = false) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val insets = LocalChromeInsets.current
    val reduced = LocalMotionReduced.current
    val question by model.libraryFilters.question.collectAsState()
    val account by model.account.collectAsState()
    val visible = question != null && question?.profile == account?.id && !waiting
    val bottom = TransformOrigin(0.5f, 1f)
    val measure = standingMeasure("filterQuestion", visible)
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter),
        enter = if (reduced) fadeIn() else fadeIn(Motion.fade()) + scaleIn(Motion.move(), initialScale = 0.92f, transformOrigin = bottom),
        exit = if (reduced) fadeOut() else fadeOut(Motion.fade()) + scaleOut(Motion.move(), targetScale = 0.92f, transformOrigin = bottom),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Row(
            Modifier.padding(start = insets.side, end = insets.side, bottom = insets.bottom + CAPSULE_GAP).then(measure)
                .widthIn(max = TAB_BAR_MAX_WIDTH.dp).fillMaxWidth().heightIn(min = CAPSULE_HEIGHT)
                // Ohne Weichzeichner hinter dem Glas: dieselbe dichtere Fuellung wie "Auf diesem Gerät fortsetzen", damit der Text auf jedem Inhalt lesbar bleibt
                .background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape)
                .padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                .testTag("filterQuestion"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Die Bedienungshilfen lesen die Frage vor, sobald sie kommt; die beiden Knoepfe sind beschriftet
            Text(stringResource(R.string.remember_filters_question), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold).balanced(), color = theme.text,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            CapsuleButton(JcIcons.Close, stringResource(R.string.remember_filters_no)) { model.libraryFilters.answer(false) }
            CapsuleButton(JcIcons.Check, stringResource(R.string.remember_filters_yes)) { model.libraryFilters.answer(true) }
        }
    }
}

/** Abstand jeder Kapsel zur Reiterleiste. */
private val CAPSULE_GAP = 8.dp

/** Hoehe einer einzeiligen Kapsel. */
private val CAPSULE_HEIGHT = 56.dp

/** Platz, den eine einzeilige Kapsel ueber der Reiterleiste einnimmt: ihre Hoehe und ihr Abstand zur Leiste (Seitenhinweis, `PageStatusRule`). */
val NOTICE_CAPSULE_ROOM = CAPSULE_HEIGHT + CAPSULE_GAP

/**
 * Die Kapsel, die ueber der Reiterleiste stehen bleibt (Apple 145.19, `BottomCapsule.stands`): die Frage "Filter und Sortierung merken?" und "Filter
 * zurücksetzen". Ein Hinweis, der nach vier Sekunden geht, zaehlt nicht. Die Kapsel meldet ihre gemessene Hoehe, solange sie steht; Listen halten danach
 * an ihrem Ende Platz (`standingCapsuleSpace`). Bis 1.2.101 hielt nur die gefilterte Mediathek feste 64 dp frei: die Frage verdeckte die letzte Zeile,
 * wenn nur die Sortierung geaendert war, und eine Kapsel, die mit grosser Schrift zweizeilig wird, ragte in sie hinein.
 */
@Stable
class StandingCapsules {
    private val heights = mutableStateMapOf<String, Dp>()

    /** Platz ueber der Reiterleiste: Hoehe der stehenden Kapsel und ihr Abstand zur Leiste; 0 dp, solange keine steht. */
    val reserve: Dp get() = heights.values.maxOrNull()?.let { it + CAPSULE_GAP } ?: 0.dp

    internal fun report(tag: String, height: Dp?) {
        if (height == null) heights.remove(tag) else heights[tag] = height
    }
}

/** Die stehenden Kapseln der Hauptansicht (`MainShell`); ausserhalb von ihr (Vorschau, Fernseher) steht keine. */
val LocalStandingCapsules = staticCompositionLocalOf { StandingCapsules() }

/** Misst eine stehende Kapsel und meldet ihre Hoehe, solange sie steht (`visible`); der Modifier gehoert an die Kapsel ohne ihren Abstand zur Leiste. */
@Composable
private fun standingMeasure(tag: String, visible: Boolean): Modifier {
    val standing = LocalStandingCapsules.current
    val density = LocalDensity.current
    var height by remember { mutableIntStateOf(0) }
    // Hier gelesen, nicht erst in der Meldung: kommt das Mass (nach dem ersten Aufbau), meldet die Kapsel es
    val standsWith = if (visible && height > 0) with(density) { height.toDp() } else null
    SideEffect { standing.report(tag, standsWith) }
    DisposableEffect(standing, tag) { onDispose { standing.report(tag, null) } }
    return Modifier.onSizeChanged { height = it.height }
}

/**
 * Platz am Ende einer Liste fuer die stehende Kapsel (Apple 145.19, `HeldCapsuleReserve`): so hoch wie sie mit ihrem Abstand zur Leiste. Er waechst mit
 * ihr und schrumpft nicht, solange die Seite steht (`StandingSpaceHold`): geht die Kapsel (die Frage ist beantwortet), spraenge sonst das Ende der
 * Liste. `front`: die Seite steht vorn; die Kapsel einer Seite darueber zaehlt fuer sie nicht.
 */
@Composable
fun standingCapsuleSpace(front: Boolean): Dp {
    val now = if (front) LocalStandingCapsules.current.reserve else 0.dp
    val held = remember { arrayOf(0.dp) }
    if (now > held[0]) held[0] = now
    return held[0]
}

/**
 * "Filter zurücksetzen" (Apple Build 116.1, FilterResetRow; Wunsch des Nutzers an die Apple-App: es soll "in der kapsel über der navigationsbar
 * stehen", solange gefiltert ist; der Eintrag im Menue entfaellt auf Handy und Tablet): steht, solange die vorn stehende Mediathek gefiltert ist
 * (`LibraryFilterHub.resetOffer`). Links das Symbol des Menues "Filter" im Kreis, rechts ein X; ein Tippen nimmt Ansicht, Genre und Buchstabe zurueck,
 * die Sortierung bleibt. Andere Kapseln gehen vor (Apple `BottomCapsule.resolve`): ein Hinweis (`waiting`), die Frage "Filter und Sortierung merken?",
 * "Auf diesem Gerät fortsetzen" und der Player; danach steht sie wieder da. Sie wird nicht vorgelesen, wenn sie erscheint (sie ist kein Hinweis).
 */
@Composable
fun BoxScope.FilterResetCapsule(waiting: Boolean = false) {
    val model = LocalAppModel.current
    val offer by model.libraryFilters.resetOffer.collectAsState()
    val question by model.libraryFilters.question.collectAsState()
    val account by model.account.collectAsState()
    val handoff by model.handoff.capsuleShown.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    val asking = question != null && question?.profile == account?.id
    val visible = offer != null && !waiting && !asking && !handoff && !playing
    val measure = standingMeasure("filterReset", visible)
    NoticeFrame(visible) {
        val label = stringResource(R.string.reset_filters)
        NoticeRow(JcIcons.Sliders, label, label, stringResource(R.string.reset_filters_hint), enabled = visible, tag = "filterResetCapsule",
            announce = false, trailing = JcIcons.Close, measure = measure) { model.libraryFilters.requestReset() }
    }
}

/** Wie lange "Verbunden über …" steht, wenn niemand darauf tippt (Apple 115.9). */
internal const val ADDRESS_NOTICE_MS = 4_000L

/**
 * "Verbunden über <Adresse> (intern|extern)" (Apple 115.9, NoticeCapsule): nach dem Start, nach einem Profilwechsel und wenn die App selbst die
 * Adresse wechselt, nur fuer Profile mit zweiter Adresse (`AppModel.addressNotice`). Links das Symbol im Kreis (Haus intern, Globus extern), daneben
 * der Hinweis; er geht nach vier Sekunden oder mit einem Tippen.
 * - Regeln wie Apple BottomCapsule (`ServerAddresses.noticeStep`/`keepsNotice`): er wartet auf das Ende der Startanimation und auf einen schon
 *   sichtbaren Hinweis; steht "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er; ein schon sichtbarer weicht beiden. Die Frage
 *   "Filter und Sortierung merken?" wartet hinter ihm (`FilterQuestionCapsule`).
 * - Eine Adresse ist kein Wort: der Text bricht nach Punkten und Schraegstrichen um, der Port bleibt ganz (`ServerAddresses.breakable`); die
 *   Bedienungshilfen lesen ihn ohne die Umbruchstellen vor, sobald er erscheint. Nur Handy und Tablet (der Fernseher bekommt keinen).
 */
@Composable
fun BoxScope.AddressNoticeCapsule(state: BottomNotice) {
    val model = LocalAppModel.current
    val splash = LocalStartAnimation.current
    val pending by model.addressNotice.collectAsState()
    val account by model.account.collectAsState()
    val handoff by model.handoff.capsuleShown.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    var shown by state::shown

    // Ein sichtbarer Hinweis weicht "Auf diesem Gerät fortsetzen", dem Player und einem anderen Profil
    LaunchedEffect(shown, handoff, playing, account?.id) {
        val s = shown ?: return@LaunchedEffect
        if (!ServerAddresses.keepsNotice(handoff, playing) || s.profile != account?.id) shown = null
    }
    // Ein bereitgestellter erscheint, wartet oder entfaellt
    LaunchedEffect(pending, splash, handoff, playing, shown, state.news, account?.id) {
        val n = pending ?: return@LaunchedEffect
        if (n.profile != account?.id) return@LaunchedEffect model.takeAddressNotice(n.id)
        when (ServerAddresses.noticeStep(splash, state.busy, handoff, playing)) {
            ServerAddresses.Step.DROP -> model.takeAddressNotice(n.id)
            ServerAddresses.Step.SHOW -> { shown = n; model.takeAddressNotice(n.id) }
            ServerAddresses.Step.WAIT -> Unit
        }
    }
    LaunchedEffect(shown?.id) {
        if (shown == null) return@LaunchedEffect
        delay(ADDRESS_NOTICE_MS)
        shown = null
    }

    // Beim Ausblenden steht noch der Text des gehenden Hinweises da
    var last by remember { mutableStateOf<AppModel.AddressNotice?>(null) }
    shown?.let { last = it }
    NoticeFrame(shown != null) {
        val n = last ?: return@NoticeFrame
        val internal = n.kind == ServerAddresses.Kind.INTERNAL
        val text = stringResource(if (internal) R.string.address_internal else R.string.address_external, n.address)
        NoticeRow(if (internal) JcIcons.HouseFill else JcIcons.Globe, text.replace(n.address, ServerAddresses.breakable(n.address)), text,
            stringResource(R.string.notice_dismiss), enabled = shown != null, tag = "addressNotice") { shown = null }
    }
}

/**
 * "Neu: <Neuerung>" (· +N) (Apple 115.10): einmal je Profil und Update, wenn es Neuerungen der App gibt (`NotificationCenter.State.announce`, aus nur
 * fuer Profile, die vor dem Update schon gespeichert waren); ein Tippen oeffnet die Mitteilungen. Sie entfaellt nie, bevor sie erschien
 * (`AppNews.capsuleStep`): sie wartet auf die Startanimation, einen anderen Hinweis, "Verbunden über …" (der zuerst kommt, auch solange seine Pruefung
 * fuer ein Profil mit zweiter Adresse noch laeuft), "Auf diesem Gerät fortsetzen" und den geschlossenen Player; eine sichtbare weicht den beiden letzten
 * (die Neuerungen bleiben ungelesen mit Punkt). Erscheint sie, merkt die Mitteilungszentrale es: fuer diese Lieferung kommt sie nicht wieder, auch
 * nicht nach einem Neustart. Vier Sekunden oder ein Tippen. Nur Handy und Tablet.
 */
@Composable
fun BoxScope.NewsNoticeCapsule(state: BottomNotice) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val splash = LocalStartAnimation.current
    val notices by model.notifications.state.collectAsState()
    val account by model.account.collectAsState()
    val address by model.addressNotice.collectAsState()
    val addressDue by model.addressNoticeDue.collectAsState()
    val handoff by model.handoff.capsuleShown.collectAsState()
    val playing by PlaybackHost.open.collectAsState()

    // Eine sichtbare weicht "Auf diesem Gerät fortsetzen", dem Player und einem anderen Profil
    LaunchedEffect(state.news, handoff, playing, account?.id) {
        val s = state.news ?: return@LaunchedEffect
        if (!ServerAddresses.keepsNotice(handoff, playing) || s.profile != account?.id) state.news = null
    }
    // Ausstehende Neuerungen erscheinen oder warten; nur fuer das Profil, dem der Stand gehoert und das gerade aktiv ist (ein Wechsel meldet sich, bevor
    // beide zusammenpassen)
    val ids = notices.announce.filter { newsLook(it) != null }
    LaunchedEffect(ids, notices.profile, account?.id, splash, state.busy, address, addressDue, handoff, playing) {
        val profile = notices.profile
        if (ids.isEmpty() || profile == null || profile != account?.id) return@LaunchedEffect
        val step = AppNews.capsuleStep(splash, state.busy, AppNews.addressPending(address != null, addressDue, account?.alternateUrl != null), handoff, playing)
        if (step != AppNews.Step.SHOW) return@LaunchedEffect
        state.news = NewsNotice(++state.newsSeq, profile, ids)
        model.notifications.newsAnnounced()
    }
    LaunchedEffect(state.news?.seq) {
        if (state.news == null) return@LaunchedEffect
        delay(ADDRESS_NOTICE_MS)
        state.news = null
    }

    var last by remember { mutableStateOf<NewsNotice?>(null) }
    state.news?.let { last = it }
    NoticeFrame(state.news != null) {
        val n = last ?: return@NoticeFrame
        val title = stringResource(newsLook(n.ids.first())?.title ?: return@NoticeFrame)
        val text = if (n.ids.size > 1) stringResource(R.string.news_capsule_more, title, n.ids.size - 1) else stringResource(R.string.news_capsule, title)
        NoticeRow(JcIcons.Sparkle, text, text, stringResource(R.string.news_capsule_hint), enabled = state.news != null, tag = "newsNotice") {
            state.news = null
            if (nav.top.page != Page.Notifications) nav.push(Page.Notifications)
        }
    }
}

/**
 * "Server antwortet nicht", "Keine Verbindung" oder ein anderer kurzer Grund nach einem vergeblichen "Erneut versuchen" (Apple 121.5, `retryFailed`):
 * vier Sekunden oder bis zu einem Tipp; der Player nimmt sie weg. Nur Handy und Tablet (der Fernseher zeigt den Grund unter dem Knopf, 121.7).
 */
@Composable
fun BoxScope.RetryNoticeCapsule(state: BottomNotice) {
    val playing by PlaybackHost.open.collectAsState()
    LaunchedEffect(playing) { if (playing) state.retry = null }
    LaunchedEffect(state.retry?.seq) {
        if (state.retry == null) return@LaunchedEffect
        delay(ADDRESS_NOTICE_MS)
        state.retry = null
    }
    var last by remember { mutableStateOf<RetryNotice?>(null) }
    state.retry?.let { last = it }
    NoticeFrame(state.retry != null) {
        val n = last ?: return@NoticeFrame
        NoticeRow(n.notice.trouble?.icon ?: JcIcons.Warning, n.notice.text, n.notice.text, stringResource(R.string.notice_dismiss),
            enabled = state.retry != null, tag = "retryNotice") { state.retry = null }
    }
}

/** Ein- und Ausblenden einer Kapsel ueber der Reiterleiste (aus ihrer Unterkante, bei "Bewegung reduzieren" nur in der Deckkraft). */
@Composable
private fun BoxScope.NoticeFrame(visible: Boolean, content: @Composable () -> Unit) {
    val reduced = LocalMotionReduced.current
    val bottom = TransformOrigin(0.5f, 1f)
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter),
        enter = if (reduced) fadeIn() else fadeIn(Motion.fade()) + scaleIn(Motion.move(), initialScale = 0.92f, transformOrigin = bottom),
        exit = if (reduced) fadeOut() else fadeOut(Motion.fade()) + scaleOut(Motion.move(), targetScale = 0.92f, transformOrigin = bottom),
    ) { content() }
}

/**
 * Ein Hinweis als Kapsel: links das Symbol im Kreis, daneben `label` (im Bild) bzw. `spoken` (vorgelesen, sobald er erscheint; ohne `announce` nur beim
 * Erreichen), rechts auf Wunsch ein kleines Zeichen (`trailing`, nur im Bild). Ein Tippen (`clickLabel`) fuehrt `onClick` aus; ein ausblendender Hinweis
 * (`enabled` falsch) nimmt keines mehr an. `measure`: misst die Kapsel ohne ihren Abstand zur Leiste (`standingMeasure`).
 */
@Composable
private fun NoticeRow(
    icon: ImageVector, label: String, spoken: String, clickLabel: String, enabled: Boolean, tag: String,
    announce: Boolean = true, trailing: ImageVector? = null, measure: Modifier = Modifier, onClick: () -> Unit,
) {
    val theme = LocalTheme.current
    val insets = LocalChromeInsets.current
    val shape = RoundedCornerShape(28.dp)
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.padding(start = insets.side, end = insets.side, bottom = insets.bottom + CAPSULE_GAP).then(measure)
            .widthIn(max = TAB_BAR_MAX_WIDTH.dp).fillMaxWidth()
            // Dieselbe dichtere Fuellung und dasselbe Glas wie "Auf diesem Gerät fortsetzen"; gedrueckt gibt die Kapsel leicht nach
            .background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape)
            .pressFeedback(interaction, 0.98f, focusShape = shape)
            .clickable(interaction, null, enabled = enabled, role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .semantics { contentDescription = spoken; if (announce) liveRegion = LiveRegionMode.Polite }
            // Mit Zeichen rechts innen wie Apple 20 dp bis zum Rand (wie der Text links vom Kreis absteht)
            .heightIn(min = CAPSULE_HEIGHT).padding(start = 8.dp, end = if (trailing != null) 20.dp else 16.dp, top = 8.dp, bottom = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = theme.text, modifier = Modifier.size(20.dp))
        }
        Text(label, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold).balanced(), color = theme.text,
            modifier = Modifier.weight(1f).clearAndSetSemantics { })
        if (trailing != null) Icon(trailing, null, tint = theme.text.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
    }
}

/** Ein Symbol auf einer runden Flaeche (40 dp, wie das Symbol links in "Auf diesem Gerät fortsetzen") in einer Trefferflaeche von 48 dp. */
@Composable
private fun CapsuleButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).pressFeedback(interaction).clip(CircleShape)
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = theme.text, modifier = Modifier.size(20.dp))
        }
    }
}
