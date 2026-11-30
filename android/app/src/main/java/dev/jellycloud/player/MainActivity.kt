package dev.jellycloud.player

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.RootView
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.ui.connect.QuickConnectAuthorizeScreen
import dev.jellycloud.player.ui.settings.ProfileEditor
import dev.jellycloud.player.ui.settings.SettingsPage
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.Entry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainShell
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.PageHeader
import dev.jellycloud.player.ui.shell.SubpageHeader
import dev.jellycloud.player.ui.shell.retained

// Farben des Geruests aus K0 (Listen, Details), seit K1 die des Designs Midnight mit Silberweiss; die Seiten folgen ab K5 der Gestaltung.
internal val Night = Color(0xff08080a)
internal val Panel = Color(0xff161618)
internal val Lilac = Color(0xfff5f5f7)
internal val Muted = Color(0xffa1a1a8)

/** Die eine Activity der Oberflaeche (dazu die PlayerActivity aus dem Modul android/player). Kanten bis zum Rand, Systemleisten durchsichtig. */
class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private val refresh = mutableIntStateOf(0)
    private var playerLaunched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        playerLaunched = savedInstanceState?.getBoolean("playerLaunched") ?: false
        setContent {
            RootView(model) {
                MainShell { entry -> AppPage(entry, refresh.intValue) { session, title -> playerLaunched = true; NativePlayback.start(this, session, title) } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (playerLaunched) {
            playerLaunched = false
            NativePlayback.afterReports { if (!isDestroyed && !isFinishing) refresh.intValue++ }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("playerLaunched", playerLaunched)
        super.onSaveInstanceState(outState)
    }
}

/** Die Seiten der App. Bis K5 bis K9 sie ersetzen, zeigen Start, Filme, Serien, Suche und Details die Seiten der Testfassung. */
@Composable
private fun AppPage(entry: Entry, refresh: Int, play: (Session, Title) -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val account by model.account.collectAsState()
    val client by model.client.collectAsState()
    val a = account ?: return
    val session = remember(a.id, a.token) { Session(a.url, a.userId, a.token, a.displayName, a.deviceId) }
    val open: (Title) -> Unit = { t -> nav.push(Page.Detail(t.id, t.name)) }
    val legacyPlay: (Title) -> Unit = { play(session, it) }
    val cache = retained("art") { ArtCache() }
    // Wiedergabe ueber die Huelle der Testfassung, bis K8 sie ersetzt
    val playItem: (dev.jellycloud.player.core.BaseItem) -> Unit = { item ->
        play(session, Title(item.id, item.name.orEmpty(), item.type.orEmpty(), item.imageTags?.primary.orEmpty(), item.overview.orEmpty(),
            (item.userData?.playbackPositionTicks ?: 0L) / 10_000, (item.runTimeTicks ?: 0L) / 10_000))
    }
    CompositionLocalProvider(LocalArtwork provides cache, dev.jellycloud.player.app.LocalPlayItem provides playItem) {
        when (val page = entry.page) {
            is Page.Root -> when (page.tab) {
                MainTab.HOME -> dev.jellycloud.player.ui.home.HomePage()
                MainTab.MOVIES -> Column(Modifier.fillMaxSize()) {
                    PageHeader("Filme")
                    Box(Modifier.weight(1f)) { Browse(session, "Movie", retained("pages") { BrowsePages() }, refresh, {}, open, showBack = false) }
                }
                MainTab.SHOWS -> Column(Modifier.fillMaxSize()) {
                    PageHeader("Serien")
                    Box(Modifier.weight(1f)) { Browse(session, "Series", retained("pages") { BrowsePages() }, refresh, {}, open, showBack = false) }
                }
                MainTab.REQUESTS -> Column(Modifier.fillMaxSize()) {
                    PageHeader("Anfragen")
                    PageStatus(PageState.Action("Seerr nicht verbunden", JcIcons.Tray,
                        "Verbinde Seerr, um Filme und Serien anzufragen und den Stand deiner Anfragen zu sehen.", "Seerr verbinden") { nav.push(Page.Settings) },
                        Modifier.weight(1f))
                }
                MainTab.SEARCH -> Column(Modifier.fillMaxSize()) {
                    PageHeader("Suche")
                    var query by retainedState("query", "")
                    Box(Modifier.weight(1f)) { Search(session, query, { query = it }, refresh, open, showHeading = false) }
                }
            }
            is Page.Detail -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Details(session, page.id, refresh, { nav.pop() }, open, legacyPlay)
            }
            is Page.LegacyBrowse -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Browse(session, page.type, retained("pages") { BrowsePages() }, refresh, { nav.pop() }, open)
            }
            Page.Settings -> SettingsPage()
            is Page.ProfileEdit -> Column(Modifier.fillMaxSize()) {
                SubpageHeader("Profil", { nav.pop() })
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalLayout.current.pad)) {
                    ProfileEditor(model, page.accountId, onClose = { nav.pop() })
                    BottomBarSpace()
                }
            }
            Page.QuickConnectAuthorize -> Column(Modifier.fillMaxSize()) {
                SubpageHeader("Quick Connect", { nav.pop() })
                Box(Modifier.fillMaxWidth().padding(LocalLayout.current.pad), contentAlignment = Alignment.TopCenter) {
                    client?.let { QuickConnectAuthorizeScreen(it, { nav.pop() }) }
                }
            }
            Page.HomeRowsEditor -> dev.jellycloud.player.ui.home.HomeRowsEditor()
            is Page.Library -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Browse(session, if (page.kind == "tvshows") "Series" else "Movie", retained("pages") { BrowsePages() }, refresh, { nav.pop() }, open)
            }
            is Page.Person -> Column(Modifier.fillMaxSize()) {
                SubpageHeader("", { nav.pop() })
                PageStatus(PageState.Loading)
            }
        }
    }
}

/** Zustand, der so lange lebt wie die Seite im Stapel. */
@Composable
private fun retainedState(key: String, initial: String): MutableState<String> = retained(key) { mutableStateOf(initial) }

@Composable
internal fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Glyph("Cloud", Modifier.size(25.dp), Lilac)
        Text("JELLYCLOUD", letterSpacing = 2.1.sp, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
internal fun Heading(value: String) {
    Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().heightIn(min = 128.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = "Wird geladen" }, strokeWidth = 2.5.dp)
    }
}

@Composable
internal fun Notice(message: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = Muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (retry != null) OutlinedButton(retry) { Text("Erneut versuchen") }
    }
}

@Composable
internal fun BackLine(title: String, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton(back, Modifier.semantics { contentDescription = "Zurück" }) { Glyph("Back", Modifier.size(24.dp), LocalContentColor.current) }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
