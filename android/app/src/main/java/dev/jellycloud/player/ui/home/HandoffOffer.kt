package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.AppVisibility
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BottomCapsule
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.TvFill
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvSurface
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.NoticeDialog
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.glass
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.cast.CastButton
import dev.jellycloud.player.ui.shell.BottomCapsuleState
import dev.jellycloud.player.ui.shell.CAPSULE_HEIGHT
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.HeaderCircle
import dev.jellycloud.player.ui.shell.HeaderCircleButton
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import dev.jellycloud.player.ui.shell.standsAs
import android.widget.Toast
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.rememberTextMeasurer
import dev.jellycloud.player.ui.shell.UpdateCapsule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// "Auf diesem Geraet fortsetzen" und "Laeuft gerade" (Vorlage: HandoffOffer.swift, NowPlayingSheet.swift der Apple-App, handoff.js und now-playing.js der
// Windows-App, Regeln 13 bis 21). Laeuft auf einem anderen Geraet desselben Kontos ein Film oder eine Folge, steht auf der ersten Seite von Start, Filme,
// Serien und Anfragen (bis 1.2.128 nur auf Start) unten eine Glaskapsel, so breit wie die Reiterleiste und buendig ueber ihr: Geraet,
// "Läuft auf …"/"Pausiert auf …", Titel. Ein Druck laesst sie zur Steuerkarte wachsen: je Geraet (hoechstens drei) Bild, Titel, Folge, Geraet, Stelle;
// Pause/Abspielen steuert das andere Geraet, "Hier fortsetzen" holt die Wiedergabe hierher. Bild und Angaben sind in Karte und Blatt ein Knopf zum Film bzw.
// zur Serie (Apple 116.3), das Bild ist die Miniaturansicht des Titels (Apple 116.4). Es gibt sie einmal je Fenster (`MainShell`, `BottomCapsules`): beim
// Wechsel zwischen den vier Seiten bleibt sie stehen. Ein Bedienelement ueber dem Inhalt: es schiebt nichts, das Ende der Seiten haelt ihr Platz.
// "Laeuft gerade": Knopf auf Start links neben dem Profil, nur solange etwas laeuft; ein Blatt mit allen Streams (einem Administrator nennt der Server alle
// Konten).
// Fernseher: "Hier fortsetzen" und Pause/Abspielen links an der oberen Leiste (`TvHandoffOffer`, Apple TV), auf der ersten Seite jedes Reiters.

private const val MAX_ROWS = 3

private fun kindIcon(kind: Handoff.DeviceKind): ImageVector = when (kind) {
    Handoff.DeviceKind.PHONE -> JcIcons.Phone
    Handoff.DeviceKind.TABLET -> JcIcons.Tablet
    Handoff.DeviceKind.COMPUTER -> JcIcons.Laptop
    Handoff.DeviceKind.TV, Handoff.DeviceKind.UNKNOWN -> JcIcons.Tv
}

/**
 * Fragt die Sitzungen alle 5 s ab, solange eine Seite vorne ist, die sie zeigt (`front`), die App zu sehen ist und hier nichts spielt; sonst ruht die
 * Abfrage, und was angeboten war, verfaellt (es erschiene sonst bei der Rueckkehr noch einmal kurz). Einmal je Fenster (`MainShell`).
 */
@Composable
fun HandoffPolling(front: Boolean) {
    val model = LocalAppModel.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val client by model.client.collectAsState()
    LaunchedEffect(front, client, lifecycle) {
        if (!front || client == null) { model.handoff.clear(); return@LaunchedEffect }
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    while (true) {
                        if (PlaybackHost.isActive) model.handoff.clear() else model.handoff.poll()
                        delay(Handoff.POLL_MS)
                    }
                } finally {
                    model.handoff.clear()
                }
            }
        } finally {
            model.handoff.clear()
        }
    }
}

/**
 * Handy und Tablet: was die Kapsel "Läuft auf …" gerade anbietet (leer: sie steht nicht da), samt der Abfrage. Auf der ersten Seite jedes Reiters ausser der
 * Suche, mit eingeschalteter Einstellung und solange hier nichts spielt. Dazu, wann die offene Karte zuklappt: mit Zurueck, auf jeder Seite, beim Wechsel
 * der Seite, mit dem Beginn einer Uebernahme und wenn es nichts mehr anzubieten gibt.
 */
@Composable
fun rememberHandoffOffers(state: BottomCapsuleState): List<Handoff.Session> {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val feed by model.handoff.feed.collectAsState()
    val prefs by model.prefs.collectAsState()
    val taking by model.handoff.takingOver.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    val cast by model.cast.state.collectAsState()
    val page = nav.top.page is Page.Root && nav.tab != MainTab.SEARCH
    // Auf Start auch ohne die Kapsel: "Läuft gerade" im Kopf lebt von derselben Abfrage
    HandoffPolling(front = page && (prefs.showHandoff || nav.tab == MainTab.HOME))
    // Die eigene Uebertragung geht vor (`BottomCapsule.CAST`): ihre Karte klappt nicht zu, weil anderswo etwas beginnt oder endet
    val offers = if (page && prefs.showHandoff && !playing && !cast.playing) feed.offers else emptyList()
    LaunchedEffect(offers.isEmpty(), taking, nav.tab, nav.moves, nav.reselect) { state.cardOpen = false }
    // Erst mit der Karte angemeldet: so kommt es vor dem Zurueck der Seiten und Reiter dran
    if (state.cardShown) BackHandler { state.cardOpen = false }
    return offers
}

/**
 * Kopf der Startseite rechts: ein gefundenes Update, "Auf ein Gerät übertragen", "Läuft gerade" (nur solange etwas laeuft) und das Profil. `title` steht
 * links daneben und behaelt seine volle Groesse: die Kapsel des Updates zeigt ihren Text nur, wenn danach noch Platz dafuer ist (ihr Symbol immer: dafuer
 * weicht notfalls der Titel).
 */
@Composable
fun HomeHeaderTrailing(title: String) {
    val beside = rememberTextMeasurer().measure(title, JcType.largeTitle, maxLines = 1).size.width
    Row(horizontalArrangement = Arrangement.spacedBy(LocalLayout.current.headerGap), verticalAlignment = Alignment.CenterVertically) {
        UpdateCapsule(Modifier.weight(1f, fill = false).layout { measurable, constraints ->
            val capsule = measurable.measure(constraints.copy(maxWidth = (constraints.maxWidth - beside - 8.dp.roundToPx()).coerceAtLeast(48.dp.roundToPx())))
            layout(capsule.width, capsule.height) { capsule.place(0, 0) }
        })
        CastButton(introduces = true)
        NowPlayingButton()
        ProfileButton()
    }
}

@Composable
private fun NowPlayingButton() {
    val model = LocalAppModel.current
    val feed by model.handoff.feed.collectAsState()
    // Gehoert zur Seite wie das Profilmenue (`ProfileButton`): die Kopfzeile wird beim Wechsel vom Laden zum Inhalt neu aufgebaut
    var open by retained("nowPlaying") { mutableStateOf(false) }
    val n = feed.streams.size
    if (n > 0 && !LocalLayout.current.isTV) {
        // Wie das Profilbild daneben (W5, 1.2.59; Apple: play.circle.fill in der Groesse des Profilsymbols): derselbe Kreis in derselben Groesse, darin
        // das gefuellte Abspielen-Zeichen so hoch wie der Buchstabe des Profils. Bis 1.2.58 ein groesserer (46 dp), fast schwarzer Knopf mit Umriss-Symbol
        HeaderCircleButton(stringResource(R.string.now_playing) + ", " + pluralStringResource(R.plurals.streams, n, n), { open = true }) {
            HeaderCircle(38.dp) { Icon(JcIcons.Play, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
    if (open) NowPlayingSheet { open = false }
}

/** Die Stelle eines Streams, jede Sekunde neu (laufende zaehlen hoechstens 12 s ueber die gemeldete Stelle weiter). */
@Composable
internal fun rememberTicker(active: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return now
}

/**
 * Kleines 16:9-Bild eines laufenden Eintrags: die Miniaturansicht des Films, bei Folgen die der Serie (Apple 116.4, `Artwork.titleThumb`); ohne sie wie
 * bis 1.2.70 (bei Folgen das Standbild); ganz ohne Bild ein ruhiges Feld mit dem Titel.
 */
@Composable
internal fun StreamThumb(s: Handoff.Session, width: androidx.compose.ui.unit.Dp) {
    val artwork = LocalArtwork.current
    val art = s.nowPlaying?.art
    val url = remember(art, artwork) { art?.let { a -> artwork?.titleThumb(a, 320)?.url } }
    Box(Modifier.width(width).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        RemoteImage(url, Modifier.fillMaxSize(), placeholderTitle = Handoff.itemLines(s).first)
    }
}

/**
 * Bild und Angaben eines Eintrags als ein Knopf (Apple 116.3, `SessionTitleButton`): ein Tipp oeffnet den Film bzw. die Serie; Pause, "Hier fortsetzen"
 * und Zuklappen bleiben eigene Knoepfe daneben, Stelle und Zeit stehen darunter. Gedrueckt gibt er nach wie eine Karte (0,98); TalkBack nennt, was er
 * oeffnet.
 */
@Composable
internal fun SessionTitleButton(s: Handoff.Session, onOpen: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val series = s.nowPlaying?.type == "Episode" && !s.nowPlaying.art?.seriesId.isNullOrEmpty()
    val label = stringResource(if (series) R.string.session_open_series else R.string.session_open_title)
    Row(
        modifier.testTag("sessionTitle").pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(12.dp))
            .clickable(interaction, null, role = Role.Button, onClickLabel = label, onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

/**
 * Oeffnet die Seite des Films bzw. der Serie eines laufenden Eintrags (Apple `AppModel.openTitle`): die Sitzung nennt den Titel nur in Kurzform, darum
 * fragt die App den Server; einen Titel, den das Konto nicht sehen darf (fremder Stream fuer einen Administrator), oeffnet sie nicht und sagt das, mit
 * kurzem Grund (`ConnectionTrouble.notDone`). Ein
 * Oeffnen zur Zeit; wer bis zur Antwort anderswo ist, ein anderes Profil hat oder hier etwas abspielt, bleibt, wo er ist.
 */
private class SessionTitleOpening(private val scope: CoroutineScope) {
    private var job: Job? = null

    fun open(s: Handoff.Session, model: AppModel, nav: Navigator, failed: (Exception) -> Unit) {
        val id = Handoff.titleId(s) ?: return
        val client = model.client.value ?: return
        if (PlaybackHost.isActive) return
        job?.cancel()
        val tab = nav.tab
        val depth = nav.stack().size
        val stale = { nav.tab != tab || nav.stack().size != depth || model.client.value !== client || PlaybackHost.isActive }
        job = scope.launch {
            val item = try { client.getItem(id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (stale()) return@launch
                val reason = if (e is JellyfinError) model.refused(client, e) else e
                if (reason != null && !stale()) failed(reason)
                return@launch
            }
            if (!stale()) nav.push(Page.Detail(item.id, item.cardTitle))
        }
    }
}

/** Oeffnen ueber die Seite (`LocalEntry`): es ueberdauert das Schliessen des Blatts bzw. das Zuklappen der Karte. */
@Composable
internal fun rememberSessionTitleOpener(): (Handoff.Session) -> Unit {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = LocalEntry.current?.scope ?: rememberCoroutineScope()
    val opening = remember(scope) { SessionTitleOpening(scope) }
    return remember(opening, model, nav, context) {
        { s -> opening.open(s, model, nav) { e -> Toast.makeText(context, ConnectionTrouble.notDone(context.getString(R.string.title_open_failed), e), Toast.LENGTH_LONG).show() } }
    }
}

/** Fortschritt mit Zeit ("14:51 / 23:42"). */
@Composable
internal fun PositionLine(s: Handoff.Session, paused: Boolean, now: Long, prefix: String? = null) {
    val theme = LocalTheme.current
    val (text, share) = Handoff.position(s, paused, now)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (prefix != null) Text(prefix, style = JcType.caption.copy(fontWeight = FontWeight.SemiBold), color = theme.muted)
        Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.16f))) {
            Box(Modifier.fillMaxWidth(share).height(4.dp).background(Color.White.copy(alpha = 0.85f)))
        }
        Text(text, style = JcType.caption, color = theme.muted, maxLines = 1)
    }
}

/**
 * "Hier fortsetzen", Pause/Abspielen und die Meldungen dazu, gemeinsam fuer die Kapsel (Handy, Tablet) und die obere Leiste (Fernseher). Die Uebernahme
 * laeuft in `scope`: sie ueberdauert das Zuklappen der Karte und den Wechsel der Seite, nicht den des Profils.
 */
@Stable
private class HandoffActions(private val model: AppModel, private val scope: CoroutineScope) {
    /** Titel und Text einer Meldung (gescheiterte Uebernahme, nicht angenommener Befehl). */
    var failure by mutableStateOf<Pair<String, String>?>(null)

    /** Haelt die Wiedergabe dort an und startet sie hier an derselben Stelle; waehrend einer Uebernahme geschieht nichts. */
    fun takeOver(s: Handoff.Session) {
        if (model.handoff.takingOver.value) return
        scope.launch {
            // Die Anmeldung, nicht die Kennung des Profils: die aendert sich mit der Adresse (`AppModel.followRedirect`)
            val token = model.client.value?.token
            val wanted = { AppVisibility.visible.value && !PlaybackHost.isActive && model.client.value?.token == token }
            when (val r = model.handoff.takeOver(s, wanted)) {
                is Handoff.Result.Play -> {
                    // Der normale Weg der Wiedergabe: dieses Geraet plant nach seinen eigenen Regeln (Spuren, Qualitaet) und wird selbst steuerbar
                    val c = model.client.value ?: return@launch
                    val item = try { c.getItem(r.itemId) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                        if (e.isUnauthorized) model.sessionExpired(c)
                        failure = resumeFailed() to Handoff.failText(if (e.isNetworkProblem) "offline" else "notAvailable", s.deviceName)
                        return@launch
                    }
                    if (wanted()) model.play(PlayRequest(item, startTicks = r.startTicks, here = true))
                }
                is Handoff.Result.Fail -> failure = resumeFailed() to Handoff.failText(r.reason, r.device)
                Handoff.Result.Abort -> Unit
            }
        }
    }

    /** Pause oder Abspielen auf dem anderen Geraet; ein Befehl unterwegs nimmt keinen zweiten an (`HandoffHub.togglePause`). */
    fun toggle(s: Handoff.Session) {
        scope.launch { model.handoff.togglePause(s, ::remoteFailed) }
    }

    fun remoteFailed(device: String) {
        failure = UiLanguage.text("Steuerung nicht möglich", "Can’t control playback") to notAccepted(device)
    }

    private fun resumeFailed() = UiLanguage.text("Fortsetzen nicht möglich", "Can’t resume")
}

/** Meldung, wenn das andere Geraet Pause oder Abspielen nicht annimmt (Text in der Sprache der Oberflaeche). */
private fun notAccepted(device: String) = UiLanguage.text("„$device“ hat den Befehl nicht angenommen.", "“$device” didn’t accept the command.")

/** In der ersten Seite von Start gehalten (`LocalEntry`, `MainShell`): sie bleibt bis zum Wechsel des Profils im Stapel, auch beim Drehen. */
@Composable
private fun rememberHandoffActions(): HandoffActions {
    val model = LocalAppModel.current
    val scope = rememberPageScope()
    return retained("handoffActions") { HandoffActions(model, scope) }
}

@Composable
private fun HandoffFailure(actions: HandoffActions) {
    actions.failure?.let { (title, text) -> NoticeDialog(title, text) { actions.failure = null } }
}

/** Die Meldung einer gescheiterten Uebernahme oder eines abgelehnten Befehls: auch wenn die Kapsel oder die Seite, auf der sie stand, inzwischen fort ist. */
@Composable
fun HandoffFailure() = HandoffFailure(rememberHandoffActions())

/** Runder Knopf Pause/Abspielen fuer ein anderes Geraet. */
@Composable
private fun RemoteToggle(s: Handoff.Session, paused: Boolean, busy: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val device = s.deviceName ?: stringResource(R.string.other_device)
    Box(contentAlignment = Alignment.Center) {
        TonalIconButton(if (paused) JcIcons.Play else JcIcons.Pause, stringResource(if (paused) R.string.play_on_device else R.string.pause_on_device, device),
            onToggle, size = 44.dp, iconSize = 18.dp, enabled = enabled && !busy)
        if (busy) CircularProgressIndicator(Modifier.size(44.dp), color = Color.White.copy(alpha = 0.6f), strokeWidth = 2.dp)
    }
}

/**
 * Die Kapsel "Läuft auf …" ueber der Reiterleiste (`BottomCapsules`): zu ein Streifen, der aufklappt, offen (`state.cardOpen`) die Steuerkarte. `shown`
 * falsch: sie blendet aus, zeigt dabei ihre letzten Angebote in ihrer letzten Form und nimmt nichts mehr an.
 */
@Composable
fun HandoffCapsule(state: BottomCapsuleState, offers: List<Handoff.Session>, shown: Boolean, modifier: Modifier) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    val taking by model.handoff.takingOver.collectAsState()
    val sending by model.handoff.sending.collectAsState()
    model.handoff.expected.collectAsState().value // der erwartete Stand gehoert zum gezeigten
    val last = remember { object { var offers = offers; var open = false } }
    if (shown) { last.offers = offers; last.open = state.cardOpen }
    val open = last.open
    val actions = rememberHandoffActions()
    val openTitle = rememberSessionTitleOpener()
    val now = rememberTicker(open)

    val shape = RoundedCornerShape(28.dp)
    // Ohne Weichzeichner hinter dem Glas (gibt es fuer den Hintergrund nicht): eine dichtere Fuellung, damit Text auf jedem Inhalt lesbar bleibt
    val shade by androidx.compose.animation.animateColorAsState(Color.Black.copy(alpha = if (open) 0.94f else 0.5f), Motion.fade(), label = "handoffShade")
    Column(
        modifier.background(shade, shape)
            .floatingGlass(shape).clip(shape)
            .then(if (reduced) Modifier else Modifier.animateContentSize(Motion.move())),
    ) {
        val first = last.offers.firstOrNull() ?: return@Column
        if (open) {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                    Text(stringResource(R.string.continue_on_device), style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.muted,
                        modifier = Modifier.weight(1f))
                    TonalIconButton(JcIcons.ChevronDown, stringResource(R.string.collapse), { state.cardOpen = false }, size = 38.dp, iconSize = 18.dp)
                }
                last.offers.take(MAX_ROWS).forEach { s ->
                    val paused = model.handoff.pausedOf(s, now)
                    val (title, episode) = Handoff.itemLines(s)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(18.dp)).padding(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            // Bild und Angaben oeffnen den Film bzw. die Serie (Apple 116.3); die Karte klappt dabei zu
                            SessionTitleButton(s, { state.cardOpen = false; openTitle(s) }, Modifier.weight(1f)) {
                                StreamThumb(s, 96.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    episode?.let { Text(it, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                    DeviceLine(s)
                                }
                            }
                            RemoteToggle(s, paused, s.id in sending, !taking) { if (shown) actions.toggle(s) }
                        }
                        PositionLine(s, paused, now, if (paused) stringResource(R.string.paused) else null)
                        PrimaryButton(stringResource(R.string.resume_here), { if (shown) actions.takeOver(s) }, enabled = !taking, icon = JcIcons.Play)
                    }
                }
            }
        } else {
            // Zu: Geraet, wo es laeuft (und ob dort angehalten), Titel; der ganze Streifen klappt auf
            val device = first.deviceName ?: stringResource(R.string.another_device)
            val head = if (last.offers.size > 1) stringResource(R.string.playing_on_devices, last.offers.size)
                else stringResource(if (model.handoff.pausedOf(first, now)) R.string.paused_on else R.string.playing_on, device)
            val title = Handoff.titleLine(first)
            val takingOver = stringResource(R.string.taking_over)
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier.standsAs(BottomCapsule.HANDOFF).fillMaxWidth().heightIn(min = CAPSULE_HEIGHT)
                    .pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(16.dp))
                    .clickable(interaction, null, enabled = shown && !taking, role = Role.Button, onClickLabel = stringResource(R.string.expand)) { state.cardOpen = true }
                    .semantics { contentDescription = "$head: $title"; if (taking) stateDescription = takingOver }
                    .padding(start = 10.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(38.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
                    Icon(kindIcon(Handoff.deviceKind(first)), null, tint = theme.text, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(head, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(title, style = JcType.footnote, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (taking) CircularProgressIndicator(Modifier.size(20.dp), color = theme.text, strokeWidth = 2.dp)
                else Icon(JcIcons.ChevronUp, null, tint = theme.muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Fernseher (Apple TV Build 98 und 100.5): links neben der Glaskapsel der oberen Leiste "Hier fortsetzen" (Geraet, Titel), daneben Pause/Abspielen, wenn
 * genau ein Geraet angeboten wird (bei mehreren waere unklar, welches gemeint ist; "Hier fortsetzen" fragt dann in der Tafel nach). Steht am linken Rand
 * der Leiste (`TvTopBar.leading`); reicht der Platz neben der mittigen Kapsel nicht, rueckt sie nach rechts und liegt nie darueber; reicht auch das nicht,
 * kuerzt sich der Titel. Von "Start" ist es ein Schritt nach links; rechts laege es hinter allen Reitern, und der Weg dorthin wechselte sie der Reihe
 * nach.
 * Die Knoepfe werden nie gesperrt (ein gesperrter Knopf verloere den Fokus); ein zweiter Druck waehrend einer Uebernahme oder eines Befehls bewirkt
 * nichts. Geht das Angebot, waehrend der Fokus darauf liegt, wandert er auf den gewaehlten Reiter (`fallback`); beim Ausblenden nimmt es nichts mehr an.
 * Die Uebernahme ueberdauert den Wechsel auf eine Unterseite (die Leiste ist dort verborgen).
 */
@Composable
fun TvHandoffOffer(fallback: FocusRequester) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    val feed by model.handoff.feed.collectAsState()
    val prefs by model.prefs.collectAsState()
    val taking by model.handoff.takingOver.collectAsState()
    val sending by model.handoff.sending.collectAsState()
    model.handoff.expected.collectAsState().value // der erwartete Stand gehoert zum gezeigten
    val offers = if (prefs.showHandoff) feed.offers else emptyList()
    val visible = offers.isNotEmpty()
    val active by rememberUpdatedState(visible)
    // Beim Ausblenden bleibt das letzte Angebot stehen, bis es fort ist: die Reiter ruecken gleichmaessig zurueck
    var last by remember { mutableStateOf(offers) }
    LaunchedEffect(offers) { if (offers.isNotEmpty()) last = offers }
    val actions = rememberHandoffActions()
    var choosing by remember { mutableStateOf(false) }
    var focusInside by remember { mutableStateOf(false) }
    var enterable by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible) { enterable = true; return@LaunchedEffect }
        choosing = false
        // Erst den Fokus auf den Reiter, dann sperren (ein Knopf, der den Fokus verliert, liesse ihn sonst nirgends)
        if (focusInside) runCatching { fallback.requestFocus() }
        enterable = false
    }

    AnimatedVisibility(
        visible,
        enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.fade()) + expandHorizontally(Motion.move(), expandFrom = Alignment.Start),
        exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.fade()) + shrinkHorizontally(Motion.move(), shrinkTowards = Alignment.Start),
    ) {
        val shown = offers.ifEmpty { last }
        val first = shown.firstOrNull() ?: return@AnimatedVisibility
        val device = first.deviceName ?: stringResource(R.string.another_device)
        val title = Handoff.titleLine(first)
        val more = shown.size - 1
        val remote = shown.size == 1
        val paused = model.handoff.pausedOf(first)
        val spoken = stringResource(R.string.continue_on_device_a11y, title, device)
        val takingOver = stringResource(R.string.taking_over)
        val toggleLabel = stringResource(if (paused) R.string.play_on_device else R.string.pause_on_device,
            first.deviceName ?: stringResource(R.string.other_device))
        val focusable = Modifier.focusProperties { canFocus = enterable }
        Row(
            // Den Abstand zur Kapsel haelt die Leiste (`TvTopBar`)
            Modifier.testTag("tvHandoffOffer").onFocusChanged { focusInside = it.hasFocus },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                TvSurface(
                    { if (active) { if (remote) actions.takeOver(first) else choosing = true } },
                    focusable.heightIn(min = 40.dp).semantics {
                        contentDescription = spoken
                        if (taking) stateDescription = takingOver
                    },
                    enabled = true, shape = CircleShape, focusScale = TvFocus.BUTTON, container = TvFill, content = theme.text,
                ) { ink ->
                    // Waechst und schrumpft mit dem Text ("· pausiert"), weich: die Reiter rechts daneben gleiten mit, statt zu springen
                    Row(Modifier.clearAndSetSemantics { }.then(if (reduced) Modifier else Modifier.animateContentSize(Motion.move()))
                        .padding(start = 14.dp, end = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Waehrend der Uebernahme der Kreisel an der Stelle des Geraetesymbols: der Knopf behaelt seine Breite
                        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (taking) CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
                            else Icon(kindIcon(Handoff.deviceKind(first)), null, tint = ink, modifier = Modifier.size(20.dp))
                        }
                        // So breit wie der Text, hoechstens 220 dp (mit dem Knopf fuer Pause/Abspielen daneben 180 dp: "Hier fortsetzen · pausiert"
                        // passt ganz); laengere Titel kuerzen sich
                        Column(Modifier.widthIn(max = if (remote) 180.dp else 220.dp)) {
                            Text(stringResource(if (paused) R.string.resume_here_paused else R.string.resume_here),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(if (more > 0) stringResource(R.string.title_and_more, title, more) else title, style = MaterialTheme.typography.labelSmall,
                                color = ink.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                // Mehrere Geraete: welches gemeint ist, in der Glaskarte unter dem Knopf (Apple TV: Rueckfrage des Systems)
                AppMenu(choosing, { choosing = false }, title = stringResource(R.string.resume_from_which)) {
                    offers.forEach { s ->
                        AppMenuItem(s.deviceName ?: stringResource(R.string.other_device_short), { choosing = false; actions.takeOver(s) }, kindIcon(Handoff.deviceKind(s)),
                            detail = Handoff.titleLine(s))
                    }
                }
            }
            if (remote) {
                val busy = first.id in sending
                TvSurface(
                    { if (active) actions.toggle(first) },
                    focusable.size(40.dp).semantics { contentDescription = toggleLabel },
                    enabled = true, shape = CircleShape, focusScale = TvFocus.ICON, container = TvFill, content = theme.text,
                ) { ink ->
                    Icon(if (paused) JcIcons.Play else JcIcons.Pause, null, tint = ink, modifier = Modifier.size(20.dp).alpha(if (busy) 0.5f else 1f))
                }
            }
        }
    }
    HandoffFailure(actions)
}

/** Geraet eines Streams mit seinem Symbol. */
@Composable
private fun DeviceLine(s: Handoff.Session) {
    val muted = LocalTheme.current.muted
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(kindIcon(Handoff.deviceKind(s)), null, tint = muted, modifier = Modifier.size(13.dp))
        Text(s.deviceName ?: stringResource(R.string.other_device), style = JcType.caption, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Läuft gerade": wer gerade was schaut. Pause/Abspielen nur bei eigenen Streams, die sich steuern lassen; fremde nur ansehen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowPlayingSheet(onClose: () -> Unit) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val feed by model.handoff.feed.collectAsState()
    val sending by model.handoff.sending.collectAsState()
    model.handoff.expected.collectAsState().value
    var failure by remember { mutableStateOf<String?>(null) }
    val now = rememberTicker(true)
    val openTitle = rememberSessionTitleOpener()
    // Ein Tipp auf einen Titel schliesst das Blatt: es gleitet nach unten (wie Wischen), die Seite oeffnet sich unabhaengig davon. Zu ist es mit dem
    // Tipp, nicht erst am Ende der Bewegung: sie kann vorher enden, weil die Seite des Titels schon steht (die Startseite samt Blatt ist dann fort)
    // oder ein Finger sie anhaelt. Bis 1.2.106 blieb das Blatt dann gemerkt offen und ging bei der Rueckkehr auf die Startseite von selbst wieder
    // auf. Solange es gleitet, zeigt es die Streams vom Tipp: mit der neuen Seite ruht die Abfrage, die Liste waere mitten in der Bewegung leer
    val sheetState = rememberModalBottomSheetState()
    val sheetScope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf<List<Handoff.Session>?>(null) }
    val streams = leaving ?: feed.streams
    val dismiss = {
        if (leaving == null) {
            leaving = streams
            sheetScope.launch { sheetState.hide() }.invokeOnCompletion { onClose() }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
        // Viele Streams rollen (bis 1.2.127 lagen die letzten unter dem Rand)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.now_playing), style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
            if (streams.isEmpty()) Text(stringResource(R.string.nothing_playing), style = JcType.body, color = theme.muted)
            streams.forEach { s ->
                val mine = model.handoff.controllable(s)
                val paused = if (mine) model.handoff.pausedOf(s, now) else s.isPaused
                val (title, episode) = Handoff.itemLines(s)
                // Je Stream eine Karte wie in der aufgeklappten Kapsel; wer womit schaut, steht oben, das Geraet unten in einer eigenen Zeile (bis 1.2.127
                // alles in einer, auf dem Handy fehlte vom Geraet das Ende)
                Column(Modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(18.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Bild und Angaben oeffnen den Film bzw. die Serie und schliessen das Blatt (Apple 116.3); Stelle und Zeit darunter
                        SessionTitleButton(s, { openTitle(s); dismiss() }, Modifier.weight(1f)) {
                            StreamThumb(s, 104.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOfNotNull(s.userName, s.client).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                                    Text(it, style = JcType.caption, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                episode?.let { Text(it, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                DeviceLine(s)
                            }
                        }
                        if (mine) RemoteToggle(s, paused, s.id in sending, true) {
                            sheetScope.launch { model.handoff.togglePause(s) { device -> failure = notAccepted(device) } }
                        }
                    }
                    PositionLine(s, paused, now, if (paused) stringResource(R.string.paused) else null)
                }
            }
        }
    }
    failure?.let { text -> NoticeDialog(stringResource(R.string.control_failed), text) { failure = null } }
}
