package dev.jellycloud.player

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.RootView
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.ui.connect.QuickConnectAuthorizeScreen
import dev.jellycloud.player.ui.settings.ProfileEditor

// Farben des Geruests aus K0 (Listen, Details), seit K1 die des Designs Midnight mit Silberweiss; die Seiten folgen ab K4 der Gestaltung.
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
                LegacyMain(model, refresh.intValue) { session, title ->
                    playerLaunched = true
                    NativePlayback.start(this, session, title)
                }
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

/** Uebergang bis K4: das Geruest der Testfassung mit dem angemeldeten Profil des App-Modells. */
@Composable
private fun LegacyMain(model: AppModel, refresh: Int, play: (Session, Title) -> Unit) {
    val account by model.account.collectAsState()
    val a = account ?: return
    val session = remember(a.id, a.token) { Session(a.url, a.userId, a.token, a.displayName, a.deviceId) }
    key(a.id) {
        Library(session, refresh, { play(session, it) }) { ProfilePage(model, a.id) }
    }
}

@Composable
private fun ProfilePage(model: AppModel, accountId: String) {
    val client by model.client.collectAsState()
    var authorizing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ProfileEditor(model, accountId, onClose = {})
        if (authorizing) client?.let { QuickConnectAuthorizeScreen(it, { authorizing = false }) }
        else SecondaryButton("Quick Connect", { authorizing = true }, fullWidth = true, icon = JcIcons.QuickConnect)
        SecondaryButton("Profil hinzufügen", model::beginAddAccount, fullWidth = true, icon = JcIcons.Plus)
        SecondaryButton("Abmelden", model::signOut, fullWidth = true, danger = true, icon = JcIcons.Logout)
    }
}

@Composable
internal fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Glyph("Cloud", Modifier.size(25.dp), Lilac)
        Text("JELLYCLOUD", letterSpacing = 2.1.sp, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}

private enum class Tab(val label: String, val icon: String) {
    Home("Start", "Home"), Search("Suche", "Search"), Personal("Mein Jellycloud", "Profile")
}

@Composable
private fun Library(s: Session, refresh: Int, play: (Title) -> Unit, profile: @Composable () -> Unit) {
    val cache = remember(s) { ArtCache() }
    var tab by rememberSaveable { mutableStateOf(Tab.Home.name) }
    var browse by rememberSaveable { mutableStateOf("") }
    val pages = remember(browse) { BrowsePages() }
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    var detailIds by rememberSaveable { mutableStateOf(arrayOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    val states = rememberSaveableStateHolder()
    val detail = detailIds.lastOrNull()
    val back = {
        when {
            detail != null -> {
                states.removeState("detail-" + detail)
                detailIds = detailIds.dropLast(1).toTypedArray()
            }
            browse.isNotEmpty() -> { states.removeState("browse-" + browse); browse = "" }
            profileOpen -> profileOpen = false
            else -> tab = Tab.Home.name
        }
    }
    BackHandler(detail != null || browse.isNotEmpty() || profileOpen || tab != Tab.Home.name) { back() }
    val open = { title: Title -> if (detailIds.lastOrNull() != title.id) detailIds = detailIds + title.id }
    CompositionLocalProvider(LocalArtwork provides cache) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    detail != null -> states.SaveableStateProvider("detail-" + detail) { Details(s, detail, refresh, back, open, play) }
                    browse.isNotEmpty() -> states.SaveableStateProvider("browse-" + browse) { Browse(s, browse, pages, refresh, back, open) }
                    profileOpen -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                        BackLine("Profil", back)
                        profile()
                    }
                    else -> states.SaveableStateProvider(tab) {
                        when (Tab.valueOf(tab)) {
                            Tab.Home -> Home(s, refresh, open, play, { browse = it })
                            Tab.Search -> Search(s, query, { query = it }, refresh, open)
                            Tab.Personal -> Personal(s, refresh, open, { profileOpen = true })
                        }
                    }
                }
            }
            if (detail == null && browse.isEmpty() && !profileOpen) {
                NavigationBar(containerColor = Panel, tonalElevation = 0.dp) {
                    Tab.entries.forEach { target ->
                        NavigationBarItem(selected = tab == target.name, onClick = { tab = target.name },
                            icon = { Glyph(target.icon, Modifier.size(22.dp), LocalContentColor.current) },
                            label = { Text(target.label, maxLines = 1) })
                    }
                }
            }
        }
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
