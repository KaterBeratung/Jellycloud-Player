package dev.jellycloud.player.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import dev.jellycloud.player.app.LibraryFilterHub
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.AppNews
import dev.jellycloud.player.core.BottomCapsule
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.design.icon
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.ui.cast.CastCapsule
import dev.jellycloud.player.ui.cast.CastCardRules
import dev.jellycloud.player.ui.cast.CastMessages
import dev.jellycloud.player.ui.home.HandoffCapsule
import dev.jellycloud.player.ui.home.HandoffFailure
import dev.jellycloud.player.ui.notifications.newsLook
import kotlinx.coroutines.delay
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.ignoresTouch
import dev.jellycloud.player.design.pressFeedback

// Kapseln ueber der Reiterleiste (Vorlage: NoticeCapsule.swift der Apple-App), Handy und Tablet: kurze Hinweise ("Verbunden über …", Apple 115.9, "Neu: …",
// 115.10, der Grund eines vergeblichen "Erneut versuchen", 121.5), die Uebertragung (`CastCapsule`), "Läuft auf …" (`HandoffCapsule`), die Frage
// "Filter und Sortierung merken?" (115.4) und "Filter zurücksetzen" (116.1). Alle in derselben Form, Hoehe und Breite, buendig mit der Reiterleiste und 8 dp
// darueber; ein Bedienelement ueber dem Inhalt, es schiebt nichts. Wer an der Reihe ist, entscheidet allein `BottomCapsule.first`; nie zwei zugleich, auch
// nicht beim Wechsel (`BottomCapsules`).

/** "Neu: …" fuer diese Neuerungen eines Profils (Kennungen in ihrer Rangfolge); `seq` zaehlt jede gezeigte Kapsel. */
data class NewsNotice(val seq: Long, val profile: String, val ids: List<String>)

/** Rueckmeldung eines vergeblichen "Erneut versuchen" (Apple 121.5): kurzer Grund und Lage (null: ein anderer Fehler, Warnzeichen). */
data class RetryNotice(val seq: Long, val notice: ConnectionTrouble.Notice)

/** Was die Hauptansicht (`MainShell`) zu den Kapseln weiss: der kurze Hinweis (nie zwei) und ob die Steuerkarte ("Läuft auf …", Uebertragung) offen ist. */
@Stable
class BottomCapsuleState {
    var address by mutableStateOf<AppModel.AddressNotice?>(null)
    var news by mutableStateOf<NewsNotice?>(null)
    var retry by mutableStateOf<RetryNotice?>(null)
    internal var newsSeq = 0L
    private var retrySeq = 0L
    /** Ein kurzer Hinweis steht: ein weiterer wartet. */
    val busy: Boolean get() = address != null || news != null || retry != null
    /** Die Steuerkarte ist aufgeklappt: "Verbunden über …" und "Neu: …" warten, bis sie zu ist. */
    var cardOpen by mutableStateOf(false)
    /** ...und zu sehen: klappt sie auf, solange noch ein kurzer Hinweis steht, kommt sie erst nach ihm. Nur dann gehoeren ihr ein Tipp daneben und Zurueck. */
    val cardShown: Boolean get() = cardOpen && !busy
    /** Die Frage, die schon vorgelesen wurde: kommt sie nach einem kurzen Hinweis zurueck, geschieht es nicht noch einmal. */
    internal var asked: LibraryFilterHub.Question? = null

    /**
     * Ein Versuch scheiterte: sein Grund steht sofort da, nimmt den Platz eines anderen Hinweises (wie Apple: ein Platz fuer Hinweise) und klappt eine offene
     * Steuerkarte zu. Die Rueckmeldung gilt einem Tipp des Nutzers; ohne sie saehe ein Versuch, der in Millisekunden scheitert, aus wie keiner.
     */
    fun showRetry(notice: ConnectionTrouble.Notice) {
        address = null
        news = null
        cardOpen = false
        retry = RetryNotice(++retrySeq, notice)
    }
}

/** Abstand jeder Kapsel zur Reiterleiste. */
private val CAPSULE_GAP = 8.dp

/** Hoehe einer einzeiligen Kapsel. */
internal val CAPSULE_HEIGHT = 56.dp

/** Platz, den eine einzeilige Kapsel ueber der Reiterleiste einnimmt: ihre Hoehe und ihr Abstand zur Leiste (Seitenhinweis, `PageStatusRule`). */
val NOTICE_CAPSULE_ROOM = CAPSULE_HEIGHT + CAPSULE_GAP

/**
 * Die Kapsel, die ueber der Reiterleiste stehen bleibt (Apple 145.19, `BottomCapsule.stands`): die Uebertragung, "Läuft auf …", die Frage
 * "Filter und Sortierung merken?" und "Filter zurücksetzen". Ein kurzer Hinweis zaehlt nicht: loest er sie ab, gilt ihr Platz weiter, und keine Seite springt.
 * Sie meldet ihre gemessene Hoehe (`standsAs`; bei grosser Schrift ist sie zweizeilig), "Läuft auf …" und die Uebertragung die der zugeklappten Kapsel.
 */
@Stable
class StandingCapsules {
    private val heights = mutableStateMapOf<BottomCapsule, Dp>()

    /** Welche steht, auch waehrend ein kurzer Hinweis sie abloest; null: keine. */
    var capsule by mutableStateOf<BottomCapsule?>(null)
        internal set

    /** Platz ueber der Reiterleiste: Hoehe der stehenden Kapsel und ihr Abstand zur Leiste; 0 dp, solange keine steht. */
    val reserve: Dp get() = capsule?.let { (heights[it] ?: CAPSULE_HEIGHT) + CAPSULE_GAP } ?: 0.dp

    internal fun measured(capsule: BottomCapsule, height: Dp) { heights[capsule] = height }
}

/** Die stehenden Kapseln der Hauptansicht (`MainShell`); ausserhalb von ihr (Vorschau, Fernseher) steht keine. */
val LocalStandingCapsules = staticCompositionLocalOf { StandingCapsules() }

/** Meldet die Hoehe einer stehenden Kapsel; gehoert an die Kapsel ohne ihren Abstand zur Leiste. */
@Composable
internal fun Modifier.standsAs(capsule: BottomCapsule): Modifier {
    val standing = LocalStandingCapsules.current
    val density = LocalDensity.current
    return onSizeChanged { standing.measured(capsule, with(density) { it.height.toDp() }) }
}

/**
 * Platz am Ende einer Liste fuer die stehende Kapsel (Apple 145.19, `HeldCapsuleReserve`): so hoch wie sie mit ihrem Abstand zur Leiste. Er waechst mit
 * ihr und schrumpft nicht, solange die Seite steht (`StandingSpaceHold`): geht die Kapsel (die Frage ist beantwortet), spraenge sonst das Ende der
 * Liste. Die Kapsel einer Seite darueber zaehlt fuer diese nicht.
 */
@Composable
fun standingCapsuleSpace(): Dp {
    val entry = LocalEntry.current
    val front = entry != null && LocalNavigator.current.top.key == entry.key
    val now = if (front) LocalStandingCapsules.current.reserve else 0.dp
    val held = remember { arrayOf(0.dp) }
    if (now > held[0]) held[0] = now
    return held[0]
}

/**
 * Der eine Platz ueber der Reiterleiste. Die gehende Kapsel ist ganz fort, bevor die naechste kommt; solange sie geht, zeigt sie ihren letzten Inhalt und
 * nimmt nichts an. `offers`: was "Läuft auf …" anbietet (`rememberHandoffOffers`).
 */
@Composable
fun BoxScope.BottomCapsules(state: BottomCapsuleState, offers: List<Handoff.Session>) {
    NoticeRules(state)
    val model = LocalAppModel.current
    val insets = LocalChromeInsets.current
    val standing = LocalStandingCapsules.current
    val account by model.account.collectAsState()
    val question by model.libraryFilters.question.collectAsState()
    val reset by model.libraryFilters.resetOffer.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    val cast by model.cast.state.collectAsState()
    CastCardRules(state)
    val due = buildSet {
        if (state.retry != null) add(BottomCapsule.RETRY)
        if (state.address != null) add(BottomCapsule.ADDRESS)
        if (state.news != null) add(BottomCapsule.NEWS)
        if (cast.playing) add(BottomCapsule.CAST)
        if (offers.isNotEmpty()) add(BottomCapsule.HANDOFF)
        if (question != null && question?.profile == account?.id) add(BottomCapsule.QUESTION)
        if (reset != null && !playing) add(BottomCapsule.RESET)
    }
    val wanted = BottomCapsule.first(due)
    SideEffect { standing.capsule = BottomCapsule.first(due, standing = true) }

    val visibility = remember { MutableTransitionState(false) }
    val stage = remember { arrayOfNulls<BottomCapsule>(1) }
    if (visibility.isIdle && !visibility.currentState) stage[0] = wanted
    val capsule = stage[0]
    val shown = capsule != null && capsule == wanted
    visibility.targetState = shown

    val reduced = LocalMotionReduced.current
    val slides = capsule == BottomCapsule.HANDOFF || capsule == BottomCapsule.CAST
    val bottom = TransformOrigin(0.5f, 1f)
    AnimatedVisibility(
        visibility, Modifier.align(Alignment.BottomCenter),
        // Aus der Unterkante der Kapsel, "Läuft auf …" von etwas tiefer; bei "Bewegung reduzieren" nur in der Deckkraft
        enter = if (reduced) fadeIn() else fadeIn(Motion.fade()) +
            if (slides) slideInVertically(Motion.move()) { it / 3 } else scaleIn(Motion.move(), initialScale = 0.92f, transformOrigin = bottom),
        exit = if (reduced) fadeOut() else fadeOut(Motion.fade()) +
            if (slides) slideOutVertically(Motion.move()) { it / 3 } else scaleOut(Motion.move(), targetScale = 0.92f, transformOrigin = bottom),
    ) {
        val place = Modifier.padding(start = insets.side, end = insets.side, bottom = insets.bottom + CAPSULE_GAP)
            .then(if (shown) Modifier else Modifier.ignoresTouch()).widthIn(max = TAB_BAR_MAX_WIDTH.dp).fillMaxWidth()
        when (capsule) {
            BottomCapsule.RETRY -> RetryCapsule(state, shown, place)
            BottomCapsule.ADDRESS -> AddressCapsule(state, shown, place)
            BottomCapsule.NEWS -> NewsCapsule(state, shown, place)
            BottomCapsule.CAST -> CastCapsule(state, cast, shown, place)
            BottomCapsule.HANDOFF -> HandoffCapsule(state, offers, shown, place)
            BottomCapsule.QUESTION -> FilterQuestionCapsule(state, question, shown, place)
            BottomCapsule.RESET -> FilterResetCapsule(shown, place)
            null -> Unit
        }
    }
    HandoffFailure()
    CastMessages(state)
}

/** Der letzte Wert, der nicht null war: beim Ausblenden steht noch der Inhalt der gehenden Kapsel da. */
@Composable
private fun <T : Any> lastOf(value: T?): T? {
    val last = remember { mutableListOf<T>() }
    if (value != null) { last.clear(); last += value }
    return last.firstOrNull()
}

/**
 * "Filter und Sortierung merken?" (Wunsch des Nutzers an die Apple-App: "in der Kapsel wo Auf dem Gerät fortsetzen ist", X und Haken, "in einer kapsel
 * nicht getrennt"): links die Frage, rechts darin X und Haken als runde Knoepfe ohne eigenes Glas (kein Glas auf Glas), Trefferflaeche je 48 dp.
 * Haken: merken (die Auswahl, die gerade gilt, gleich mit); X: endgueltig nicht merken. Beides beantwortet die Frage fuer dieses Profil.
 */
@Composable
private fun FilterQuestionCapsule(state: BottomCapsuleState, question: LibraryFilterHub.Question?, shown: Boolean, modifier: Modifier) {
    val model = LocalAppModel.current
    val shape = RoundedCornerShape(28.dp)
    // Die Bedienungshilfen lesen die Frage vor, sobald sie kommt, aber nicht, wenn nur ein kurzer Hinweis dazwischen stand; die beiden Knoepfe sind beschriftet
    val announce = remember { state.asked !== question }
    SideEffect { question?.let { state.asked = it } }
    Row(
        modifier.standsAs(BottomCapsule.QUESTION).heightIn(min = CAPSULE_HEIGHT)
            // Ohne Weichzeichner hinter dem Glas: dieselbe dichtere Fuellung wie "Auf diesem Gerät fortsetzen", damit der Text auf jedem Inhalt lesbar bleibt
            .background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape)
            .padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .testTag("filterQuestion"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.remember_filters_question), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold).balanced(),
            color = LocalTheme.current.text,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { if (announce) liveRegion = LiveRegionMode.Polite })
        CapsuleButton(JcIcons.Close, stringResource(R.string.remember_filters_no), shown) { model.libraryFilters.answer(false) }
        CapsuleButton(JcIcons.Check, stringResource(R.string.remember_filters_yes), shown) { model.libraryFilters.answer(true) }
    }
}

/**
 * "Filter zurücksetzen" (Apple Build 116.1, FilterResetRow; Wunsch des Nutzers an die Apple-App: es soll "in der kapsel über der navigationsbar
 * stehen", solange gefiltert ist): steht, solange die vorn stehende Mediathek gefiltert ist (`LibraryFilterHub.resetOffer`). Links das Symbol des Menues
 * "Filter" im Kreis, rechts ein X; ein Tippen nimmt Ansicht, Genre und Buchstabe zurueck, die Sortierung bleibt. Alle anderen Kapseln gehen vor; hinter
 * "Läuft auf …" steht der Eintrag im Menue "Filter". Sie wird nicht vorgelesen, wenn sie erscheint (sie ist kein Hinweis).
 */
@Composable
private fun FilterResetCapsule(shown: Boolean, modifier: Modifier) {
    val model = LocalAppModel.current
    val label = stringResource(R.string.reset_filters)
    NoticeRow(JcIcons.Filter, label, label, stringResource(R.string.reset_filters_hint), shown, "filterResetCapsule", modifier.standsAs(BottomCapsule.RESET),
        announce = false, trailing = JcIcons.Close) { model.libraryFilters.requestReset() }
}

/** Wie lange ein kurzer Hinweis steht, wenn niemand darauf tippt (Apple 115.9). */
internal const val ADDRESS_NOTICE_MS = 4_000L

/**
 * Wann ein kurzer Hinweis kommt und wann er weicht:
 * - "Verbunden über …" (`ServerAddresses.noticeStep`): nach dem Start, nach einem Profilwechsel und wenn die App selbst die Adresse wechselt, nur fuer Profile
 *   mit zweiter Adresse (`AppModel.addressNotice`). Er wartet auf das Ende der Startanimation, einen anderen Hinweis und die offene Steuerkarte; spielt der
 *   Player, entfaellt er.
 * - "Neu: …" (`AppNews.capsuleStep`): einmal je Profil und Update, wenn es Neuerungen der App gibt (`NotificationCenter.State.announce`, aus nur fuer Profile,
 *   die vor dem Update schon gespeichert waren). Sie entfaellt nie, bevor sie erschien: sie wartet dazu auf "Verbunden über …" (der zuerst kommt, auch
 *   solange seine Pruefung fuer ein Profil mit zweiter Adresse noch laeuft) und auf den geschlossenen Player.
 * Ein sichtbarer weicht dem Player und einem anderen Profil. Nur Handy und Tablet.
 */
@Composable
private fun NoticeRules(state: BottomCapsuleState) {
    val model = LocalAppModel.current
    val splash = LocalStartAnimation.current
    val account by model.account.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    val pending by model.addressNotice.collectAsState()
    val addressDue by model.addressNoticeDue.collectAsState()
    val notices by model.notifications.state.collectAsState()

    LaunchedEffect(playing, account?.id, state.address, state.news, state.retry) {
        if (playing || state.address?.profile != account?.id) state.address = null
        if (playing || state.news?.profile != account?.id) state.news = null
        if (playing) state.retry = null
    }
    LaunchedEffect(pending, splash, state.busy, state.cardOpen, playing, account?.id) {
        val n = pending ?: return@LaunchedEffect
        if (n.profile != account?.id) return@LaunchedEffect model.takeAddressNotice(n.id)
        when (ServerAddresses.noticeStep(splash, state.busy, state.cardOpen, playing)) {
            ServerAddresses.Step.DROP -> model.takeAddressNotice(n.id)
            ServerAddresses.Step.SHOW -> { state.address = n; model.takeAddressNotice(n.id) }
            ServerAddresses.Step.WAIT -> Unit
        }
    }
    // Nur fuer das Profil, dem der Stand gehoert und das gerade aktiv ist (ein Wechsel meldet sich, bevor beide zusammenpassen)
    val ids = notices.announce.filter { newsLook(it) != null }
    LaunchedEffect(ids, notices.profile, account?.id, splash, state.busy, pending, addressDue, state.cardOpen, playing) {
        val profile = notices.profile
        if (ids.isEmpty() || profile == null || profile != account?.id) return@LaunchedEffect
        val address = AppNews.addressPending(pending != null, addressDue, account?.alternateUrl != null)
        if (AppNews.capsuleStep(splash, state.busy, address, state.cardOpen, playing) == AppNews.Step.SHOW) state.news = NewsNotice(++state.newsSeq, profile, ids)
    }
}

/**
 * "Verbunden über <Adresse> (intern|extern)" (Apple 115.9, NoticeCapsule). Links das Symbol im Kreis (Haus intern, Globus extern), daneben der Hinweis; er
 * geht nach vier Sekunden oder mit einem Tippen. Eine Adresse ist kein Wort: der Text bricht nach Punkten und Schraegstrichen um, der Port bleibt ganz
 * (`ServerAddresses.breakable`); die Bedienungshilfen lesen ihn ohne die Umbruchstellen vor, sobald er erscheint.
 */
@Composable
private fun AddressCapsule(state: BottomCapsuleState, shown: Boolean, modifier: Modifier) {
    val n = lastOf(state.address) ?: return
    LaunchedEffect(n.id) {
        delay(ADDRESS_NOTICE_MS)
        state.address = null
    }
    val internal = n.kind == ServerAddresses.Kind.INTERNAL
    val text = stringResource(if (internal) R.string.address_internal else R.string.address_external, n.address)
    NoticeRow(if (internal) JcIcons.Home else JcIcons.Globe, text.replace(n.address, ServerAddresses.breakable(n.address)), text,
        stringResource(R.string.notice_dismiss), shown, "addressNotice", modifier) { state.address = null }
}

/**
 * "Neu: <Neuerung>" (· +N) (Apple 115.10); ein Tippen oeffnet die Mitteilungen. Mit ihrem Erscheinen merkt es die Mitteilungszentrale: fuer diese Lieferung
 * kommt sie nicht wieder, auch nicht nach einem Neustart. Vier Sekunden oder ein Tippen.
 */
@Composable
private fun NewsCapsule(state: BottomCapsuleState, shown: Boolean, modifier: Modifier) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val n = lastOf(state.news) ?: return
    LaunchedEffect(n.seq) {
        model.notifications.newsAnnounced()
        delay(ADDRESS_NOTICE_MS)
        state.news = null
    }
    val title = stringResource(newsLook(n.ids.first())?.title ?: return)
    val text = if (n.ids.size > 1) stringResource(R.string.news_capsule_more, title, n.ids.size - 1) else stringResource(R.string.news_capsule, title)
    NoticeRow(JcIcons.Sparkle, text, text, stringResource(R.string.news_capsule_hint), shown, "newsNotice", modifier) {
        state.news = null
        if (nav.top.page != Page.Notifications) nav.push(Page.Notifications)
    }
}

/**
 * "Server antwortet nicht", "Keine Verbindung" oder ein anderer kurzer Grund nach einem vergeblichen "Erneut versuchen" (Apple 121.5, `retryFailed`):
 * vier Sekunden oder bis zu einem Tipp. Der Fernseher zeigt den Grund unter dem Knopf (121.7).
 */
@Composable
private fun RetryCapsule(state: BottomCapsuleState, shown: Boolean, modifier: Modifier) {
    val n = lastOf(state.retry) ?: return
    LaunchedEffect(n.seq) {
        delay(ADDRESS_NOTICE_MS)
        state.retry = null
    }
    NoticeRow(n.notice.trouble?.icon ?: JcIcons.Warning, n.notice.text, n.notice.text, stringResource(R.string.notice_dismiss), shown, "retryNotice",
        modifier) { state.retry = null }
}

/**
 * Ein Hinweis als Kapsel: links das Symbol im Kreis, daneben `label` (im Bild) bzw. `spoken` (vorgelesen, sobald er erscheint; ohne `announce` nur beim
 * Erreichen), rechts auf Wunsch ein kleines Zeichen (`trailing`, nur im Bild). Ein Tippen (`clickLabel`) fuehrt `onClick` aus; ein ausblendender Hinweis
 * (`enabled` falsch) nimmt keines mehr an.
 */
@Composable
private fun NoticeRow(
    icon: ImageVector, label: String, spoken: String, clickLabel: String, enabled: Boolean, tag: String, modifier: Modifier,
    announce: Boolean = true, trailing: ImageVector? = null, onClick: () -> Unit,
) {
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(28.dp)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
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
private fun CapsuleButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).pressFeedback(interaction).clip(CircleShape)
            .clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = theme.text, modifier = Modifier.size(20.dp))
        }
    }
}
