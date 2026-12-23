package dev.jellycloud.player.ui.shell

import androidx.activity.compose.BackHandler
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
import dev.jellycloud.player.design.LocalRetryCapsule
import dev.jellycloud.player.design.LocalRetryFeedback
import dev.jellycloud.player.design.LocalRetryStillThere
import dev.jellycloud.player.design.RetryFeedback
import dev.jellycloud.player.design.RetryPlace
import dev.jellycloud.player.core.ConnectionTrouble
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import dev.jellycloud.player.design.LocalLayout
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

/** Richtungstasten der Fernbedienung (und der Tastatur). */
private val DIRECTION_KEYS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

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
    // Fernseher: die Leiste steht oben, alle Seiten beginnen darunter (auf Unterseiten ist sie verborgen, bis der Fokus in sie geht); unten bleibt der
    // Sicherheitsrand des Bildes frei (Overscan, 5 %)
    val pad = LocalLayout.current.pad
    val insets = if (tv) ChromeInsets(bottom = 27.dp, side = pad, top = TV_CONTENT_TOP) else ChromeInsets(bottom = frame.top, side = frame.side)
    val backdrop = rememberBackdrop()
    val bar = remember { TvBarFocus() }
    val pageFocus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    // Fernseher: zu Beginn liegt der Fokus auf dem gewaehlten Reiter (sonst laege er nirgends, bis eine Taste ihn irgendwohin setzt). Bedient wird mit
    // Tasten, nie durch Beruehren: die Eingabeart ist die der Tastatur (im Beruehrmodus nehmen Knoepfe keinen Fokus an)
    if (tv) LaunchedEffect(epoch) {
        withFrameNanos { }
        inputMode.requestInputMode(InputMode.Keyboard)
        bar.focus()
    }
    // Zurueck auf der ersten Seite eines anderen Reiters: nach "Start"
    BackHandler(enabled = nav.tab != MainTab.HOME && nav.stack().size == 1) { nav.select(MainTab.HOME) }
    // Fernseher, Fokus im Inhalt der ersten Seite eines Reiters: zuerst in die Leiste, die Seite rollt an ihren Anfang (Apple `menuFocusesTopBar`);
    // erst aus der Leiste nach "Start" bzw. aus der App. Bis 1.2.68 wechselte Zurueck sofort nach "Start", der Fokus lag danach nirgends
    BackHandler(enabled = tv && nav.stack().size == 1 && !bar.focused) { bar.focus() }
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
    // Rueckmeldung eines vergeblichen "Erneut versuchen" (Apple 121.5/121.7): Handy und Tablet in der Kapsel ueber der Reiterleiste, der Fernseher in
    // einer Zeile unter dem Knopf (ein Platz fuer die ganze Hauptansicht; eine Richtungstaste heisst, der Nutzer fuehrt den Fokus selbst)
    val bottomNotice = remember { BottomNotice() }
    val retryLine = remember(epoch) { if (tv) RetryFeedback() else null }
    // Gemerkt: die drei gehen in statische Werte der Komposition, ein neuer Wert baute alles darunter neu auf
    val retryCapsule: ((String) -> Unit)? = remember(bottomNotice, tv) {
        if (tv) null else { failure: String ->
            ConnectionTrouble.logRetryFailure(failure)
            bottomNotice.showRetry(ConnectionTrouble.retryNotice(failure))
        }
    }
    val stillThere: (RetryPlace) -> Boolean = remember(nav) { { place -> place.page == null || nav.top.key == place.page } }
    // Die stehende Kapsel ueber der Reiterleiste meldet ihre Hoehe, Listen halten danach Platz (Apple 145.19)
    val standing = remember { StandingCapsules() }
    QuickActionIntake(nav)
    CompositionLocalProvider(
        LocalNavigator provides nav, LocalChromeInsets provides insets, LocalTvBar provides if (tv) bar else null,
        LocalRetryFeedback provides retryLine, LocalRetryCapsule provides retryCapsule, LocalRetryStillThere provides stillThere,
        LocalStandingCapsules provides standing,
    ) {
        // Die Seiten fuellen die ganze Flaeche; ihre Hoehe brauchen die Flaechen hinter Leisten fuer die Reichweite des Scheins (`GlowVeil`)
        BoxWithConstraints(Modifier.fillMaxSize().then(if (retryLine != null) Modifier.onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key in DIRECTION_KEYS) retryLine.userMoved()
            false
        } else Modifier)) { CompositionLocalProvider(LocalGlowCanvas provides maxHeight) {
            // Die Seiten werden fuer das Glas der Leiste festgehalten (ab Android 12 weichgezeichnet darin, `Backdrop`)
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                StackHost(nav, pageFocus) { entry -> page(entry) }
            }
            // Zahl am Reiter Anfragen: wartende Anfragen fuer Verwalter (Apple Build 98)
            val pending by model.seerr.pending.collectAsState()
            val badges = if (pending > 0) mapOf(MainTab.REQUESTS to pending) else emptyMap()
            if (tv) {
                // Sitzungen auf anderen Geraeten: abgefragt, solange die Leiste mit "Hier fortsetzen" steht (erste Seite jedes Reiters, wie Apple TV)
                // und die Anzeige eingeschaltet ist
                val prefs by model.prefs.collectAsState()
                HandoffPolling(front = prefs.showHandoff && nav.top.page is Page.Root)
                // Glaskapsel wie Apple TV: auf der ersten Seite eines Reiters immer da, auf Unterseiten verborgen, bis der Fokus in sie geht
                // ("nach oben"); Zurueck ist die Taste der Fernbedienung
                TvTopBar(nav, bar, pageFocus, backdrop, Modifier.align(Alignment.TopCenter), badges = badges,
                    leading = { TvHandoffOffer(scope, bar.first) })
            } else {
                TopVeil(nav.top, Modifier.align(Alignment.TopCenter))
                TabBar(nav, frame, backdrop, Modifier.align(Alignment.BottomCenter), badges)
                // "Filter und Sortierung merken?" ueber der Leiste (Handy und Tablet; der Fernseher hat nur den Schalter); "Verbunden über …" und
                // "Neu: …" an derselben Stelle (Apple 115.9/115.10; der Fernseher bekommt keine), die Frage wartet hinter ihnen; "Filter zurücksetzen"
                // (116.1; der Fernseher behaelt den Eintrag im Menue) wartet hinter allen
                FilterQuestionCapsule(waiting = bottomNotice.busy)
                FilterResetCapsule(waiting = bottomNotice.busy)
                AddressNoticeCapsule(bottomNotice)
                NewsNoticeCapsule(bottomNotice)
                RetryNoticeCapsule(bottomNotice)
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
