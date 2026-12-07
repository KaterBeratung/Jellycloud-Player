package dev.jellycloud.player.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.QuickActionInbox
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.QuickActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import dev.jellycloud.player.design.LocalGlowCanvas
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.backdropSource
import dev.jellycloud.player.design.rememberBackdrop
import dev.jellycloud.player.ui.home.HandoffPolling
import dev.jellycloud.player.ui.home.TvHandoffOffer
import dev.jellycloud.player.ui.seerr.SeerrOpening
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer

// Die Hauptansicht nach der Anmeldung (Vorlage: MainTabView.swift): fuenf Reiter mit je eigenem Seitenstapel, Reiterleiste unten, auf Tablets
// genauso (wie die Apple-App auf dem iPad: das Layout des iPhones mit der schwebenden Leiste unten; die Seiten reichen bis an den Rand). Fernseher:
// die Leiste steht oben (`TvTopBar`, wie Apple TV), bedient mit der Fernbedienung.
// Zurueck auf der ersten Seite eines Reiters fuehrt zum Start (Android: von dort beendet Zurueck die App).

@Serializable
private data class SavedNav(val tab: MainTab, val stacks: Map<MainTab, List<Page>>)

private val NavigatorSaver = Saver<Navigator, String>(
    save = { JellyJson.encodeToString(SavedNav.serializer(), SavedNav(it.tab, it.snapshot())) },
    restore = { text ->
        runCatching { JellyJson.decodeFromString(SavedNav.serializer(), text) }.getOrNull()?.let { Navigator(it.stacks, it.tab) } ?: Navigator()
    },
)

/**
 * `page` zeichnet eine Seite. Beim Wechsel des Profils beginnen alle Stapel neu (eine Seite des alten Profils gehoert nicht zum neuen).
 */
@Composable
fun MainShell(page: @Composable (Entry) -> Unit) {
    val model = LocalAppModel.current
    val epoch by model.accountEpoch.collectAsState()
    val nav = rememberSaveable(epoch, saver = NavigatorSaver) { Navigator() }
    val tv = LocalLayout.current.isTV
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val frame = TabBarFrame.of(navBottom)
    // Fernseher: die Leiste steht oben, nur auf der ersten Seite eines Reiters; Unterseiten beginnen am Sicherheitsrand des Bildes (Overscan, 5 %),
    // unten bleibt er ebenso frei
    val pad = LocalLayout.current.pad
    val insets = if (tv) ChromeInsets(bottom = 27.dp, side = pad, top = TV_CONTENT_TOP) else ChromeInsets(bottom = frame.top, side = frame.side)
    val subInsets = if (tv) ChromeInsets(bottom = 27.dp, side = pad, top = TV_SAFE_TOP) else insets
    val backdrop = rememberBackdrop()
    val firstFocus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    // Fernseher: zu Beginn liegt der Fokus auf dem gewaehlten Reiter (sonst laege er nirgends, bis eine Taste ihn irgendwohin setzt). Bedient wird mit
    // Tasten, nie durch Beruehren: die Eingabeart ist die der Tastatur (im Beruehrmodus nehmen Knoepfe keinen Fokus an)
    if (tv) LaunchedEffect(epoch) {
        withFrameNanos { }
        inputMode.requestInputMode(InputMode.Keyboard)
        runCatching { firstFocus.requestFocus() }
    }
    BackHandler(enabled = nav.tab != MainTab.HOME && nav.stack().size == 1) { nav.select(MainTab.HOME) }
    // Eine angetippte Mitteilung des Systems: ihr Titel (Detailseite der Mediathek, sonst seine Seite bei Seerr; nie eine Wiedergabe), nur im Profil, zu
    // dem sie gehoert
    val pendingNote by model.pendingNotification.collectAsState()
    val account by model.account.collectAsState()
    val scope = rememberCoroutineScope()
    val opening = remember(nav) { SeerrOpening(scope) }
    LaunchedEffect(pendingNote, account?.id) {
        if (pendingNote == null || account == null) return@LaunchedEffect
        model.acceptNotification()?.let { opening.open(Notifications.knownTitle(it), model, nav) }
    }
    QuickActionIntake(nav)
    CompositionLocalProvider(LocalNavigator provides nav, LocalChromeInsets provides insets) {
        // Die Seiten fuellen die ganze Flaeche; ihre Hoehe brauchen die Flaechen hinter Leisten fuer die Reichweite des Scheins (`GlowVeil`)
        BoxWithConstraints(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalGlowCanvas provides maxHeight) {
            // Die Seiten werden fuer das Glas der Leiste festgehalten (ab Android 12 weichgezeichnet darin, `Backdrop`)
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                StackHost(nav) { entry ->
                    CompositionLocalProvider(LocalChromeInsets provides if (entry.page is Page.Root) insets else subInsets) { page(entry) }
                }
            }
            // Zahl am Reiter Anfragen: wartende Anfragen fuer Verwalter (Apple Build 98)
            val pending by model.seerr.pending.collectAsState()
            val badges = if (pending > 0) mapOf(MainTab.REQUESTS to pending) else emptyMap()
            if (tv) {
                // Sitzungen auf anderen Geraeten: abgefragt, solange die Leiste mit "Hier fortsetzen" steht (erste Seite jedes Reiters, wie Apple TV)
                // und die Anzeige eingeschaltet ist
                val prefs by model.prefs.collectAsState()
                HandoffPolling(front = prefs.showHandoff && nav.top.page is Page.Root)
                // Nur auf der ersten Seite eines Reiters (Google TV): Unterseiten haben das ganze Bild, Zurueck ist die Taste der Fernbedienung.
                // Die Leiste gleitet beim Erscheinen; ihre Flaeche blendet nur, damit ihr Schein deckungsgleich mit dem der Seite bleibt
                AnimatedVisibility(nav.top.page is Page.Root, Modifier.align(Alignment.TopCenter),
                    enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
                    TvTopBar(nav, firstFocus, badges = badges, barModifier = Modifier.animateEnterExit(
                        enter = slideInVertically(Motion.fade()) { -it / 3 }, exit = slideOutVertically(Motion.fade()) { -it / 3 }),
                        leading = { TvHandoffOffer(scope, firstFocus) })
                }
            } else {
                TopVeil(nav.top, Modifier.align(Alignment.TopCenter))
                TabBar(nav, frame, backdrop, Modifier.align(Alignment.BottomCenter), badges)
                // "Filter und Sortierung merken?" ueber der Leiste (Handy und Tablet; der Fernseher hat nur den Schalter); "Verbunden über …" und
                // "Neu: …" an derselben Stelle (Apple 115.9/115.10; der Fernseher bekommt keine), die Frage wartet hinter ihnen
                val bottomNotice = remember { BottomNotice() }
                FilterQuestionCapsule(waiting = bottomNotice.busy)
                AddressNoticeCapsule(bottomNotice)
                NewsNoticeCapsule(bottomNotice)
            }
        } }
    }
}

/**
 * Nimmt einen angetippten Kurzbefehl am App-Symbol ab (`QuickActionInbox`; Apple 115.1, Regeln: `QuickActions`), sobald die Startanimation zu Ende ist
 * (beim Start durch den Kurzbefehl wechselt die Oberflaeche nicht unter ihr, und die Tastatur der Suche kommt nicht ueber das Logo) und die Hauptansicht
 * vorn steht. Nichts, solange der Player laeuft; "Weiterschauen" nur im Profil seines Titels.
 * Suche und Anfragen: der Reiter auf seiner ersten Seite (eine offene Unterseite schliesst), wie ein Tipp auf den Reiter; die Suche mit dem Fokus im
 * Feld und der Tastatur. Weiterschauen: die Wiedergabe beginnt, sobald der Server den Titel geliefert hat; tut der Nutzer bis dahin etwas anderes
 * (anderer Reiter, Seite geoeffnet oder geschlossen, anderes Profil, eine andere Wiedergabe), verfaellt sie.
 */
@Composable
private fun QuickActionIntake(nav: Navigator) {
    val model = LocalAppModel.current
    val account by model.account.collectAsState()
    val waiting by QuickActionInbox.pending.collectAsState()
    val splash = LocalStartAnimation.current
    val front = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val play = LocalPlayItem.current
    val scope = rememberCoroutineScope()
    val resuming = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(waiting, splash, front, account?.id) {
        val profile = account?.id
        if (waiting == null || splash || !front || profile == null) return@LaunchedEffect
        val target = QuickActionInbox.take() ?: return@LaunchedEffect
        if (!QuickActions.runs(target, signedIn = true, activeProfile = profile, covered = PlaybackHost.isActive)) return@LaunchedEffect
        when (target.action) {
            QuickActions.Action.SEARCH -> {
                nav.showRoot(MainTab.SEARCH)
                nav.requestSearchField()
            }
            QuickActions.Action.REQUESTS -> nav.showRoot(MainTab.REQUESTS)
            QuickActions.Action.RESUME -> {
                val id = target.itemId ?: return@LaunchedEffect
                val moved = nav.tab to nav.moves
                resuming[0]?.cancel()
                // Nicht in diesem Effekt: er endet, sobald der Kurzbefehl abgenommen ist
                resuming[0] = scope.launch {
                    val item = model.quickResumeItem(id) ?: return@launch
                    if ((nav.tab to nav.moves) == moved && model.account.value?.id == profile && !PlaybackHost.isActive) play(PlayRequest(item))
                }
            }
        }
    }
}
