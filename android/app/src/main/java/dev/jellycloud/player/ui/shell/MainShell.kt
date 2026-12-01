package dev.jellycloud.player.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.ui.seerr.SeerrOpening
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer

// Die Hauptansicht nach der Anmeldung (Vorlage: MainTabView.swift): fuenf Reiter mit je eigenem Seitenstapel, Reiterleiste unten (breit: links),
// Zurueck auf der ersten Seite eines Reiters fuehrt zum Start (Android: von dort beendet Zurueck die App).

/** Breite der Seitenleiste samt Rand. */
private const val RAIL_SPACE = 108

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
    val layout = LocalLayout.current
    val rail = layout.usesRail
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Seitenleiste: der Seitenbereich steht rechts daneben (die Seiten selbst brauchen dafuer keinen Abstand)
    val insets = if (rail) ChromeInsets(bottom = navBottom, start = 0.dp) else ChromeInsets(bottom = navBottom + TAB_BAR_HEIGHT.dp + 16.dp, start = 0.dp)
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
    CompositionLocalProvider(LocalNavigator provides nav, LocalChromeInsets provides insets) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().padding(start = if (rail) RAIL_SPACE.dp else 0.dp)) { StackHost(nav, page) }
            TopVeil(Modifier.align(Alignment.TopCenter))
            // Zahl am Reiter Anfragen: wartende Anfragen fuer Verwalter (Apple Build 98)
            val pending by model.seerr.pending.collectAsState()
            val badges = if (pending > 0) mapOf(MainTab.REQUESTS to pending) else emptyMap()
            if (rail) TabRail(nav, Modifier.align(Alignment.CenterStart), badges)
            else TabBar(nav, Modifier.align(Alignment.BottomCenter), badges)
        }
    }
}
