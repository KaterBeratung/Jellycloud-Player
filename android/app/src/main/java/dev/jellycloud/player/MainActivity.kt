package dev.jellycloud.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.*

internal val Night = Color(0xff100f15)
internal val Panel = Color(0xff201e28)
internal val Lilac = Color(0xffd5c1ff)
internal val Muted = Color(0xffc7c1d1)
private val Colors = darkColorScheme(
    primary = Lilac, onPrimary = Color(0xff372453), secondary = Color(0xffe5b9cb),
    background = Night, surface = Night, surfaceVariant = Panel, onSurfaceVariant = Muted,
    onBackground = Color(0xfffaf7ff), onSurface = Color(0xfffaf7ff)
)

class MainActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)
    private var playerLaunched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playerLaunched = savedInstanceState?.getBoolean("playerLaunched") ?: false
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            MaterialTheme(colorScheme = Colors) {
                Jellycloud(refresh.intValue) { session, title ->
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

@Composable
private fun Jellycloud(refresh: Int, play: (Session, Title) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val store = remember(context) { SessionStore(context) }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<Session?>(null) }
    var ready by remember { mutableStateOf(false) }
    var startupError by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var logoutError by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        startupError = false
        try {
            session = withContext(Dispatchers.IO) { store.read() }
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { startupError = true }
    }
    Surface(Modifier.fillMaxSize(), color = Night) {
        when {
            startupError -> Notice("Sitzung konnte nicht geladen werden.", { attempt++ })
            !ready -> Loading()
            session == null -> Login(store) { session = it }
            else -> {
                val active = checkNotNull(session)
                key(active.base, active.userId) {
                    Library(active, refresh, { play(active, it) }, signingOut, logoutError) {
                        if (!signingOut) {
                            signingOut = true
                            logoutError = false
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { store.clear() }
                                    session = null
                                    launch(Dispatchers.IO) {
                                        try { Catalog.logout(active) }
                                        catch (e: CancellationException) { throw e }
                                        catch (_: Exception) { }
                                    }
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { logoutError = true }
                                finally { signingOut = false }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Login(store: SessionStore, signedIn: (Session) -> Unit) {
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val canSubmit = server.isNotBlank() && user.isNotBlank() && !busy
    val submit = {
        if (canSubmit && !busy) {
            busy = true
            failure = null
            focus.clearFocus()
            val address = server.trim()
            val username = user.trim()
            val secret = password
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val loggedIn = Catalog.login(address, username, secret, store.deviceId)
                        ensureActive()
                        store.save(loggedIn)
                        loggedIn
                    }
                    password = ""
                    signedIn(result)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure = e.localizedMessage ?: "Anmeldung fehlgeschlagen. Prüfe deine Zugangsdaten und die Serveradresse." }
                finally { busy = false }
            }
        }
        Unit
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xff2c1e32), Night, Night)))
        .safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Brand()
            Spacer(Modifier.height(18.dp))
            Text("Anmelden", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Verbinde dich mit deinem Jellyfin-Server.", color = Muted)
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                label = { Text("Serveradresse") }, placeholder = { Text("https://jellyfin.example.org") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next))
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                label = { Text("Benutzername") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                label = { Text("Passwort") },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Verbergen" else "Zeigen") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }))
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            Button(onClick = submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text("Anmelden")
            }
        }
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
private fun Library(s: Session, refresh: Int, play: (Title) -> Unit, signingOut: Boolean, logoutError: Boolean, logout: () -> Unit) {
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
                    detail != null -> states.SaveableStateProvider("detail-" + detail) {
                        Details(s, detail, refresh, back, open, play)
                    }
                    browse.isNotEmpty() -> states.SaveableStateProvider("browse-" + browse) { Browse(s, browse, pages, refresh, back, open) }
                    profileOpen -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                        BackLine("Profil", back)
                        Profile(s, signingOut, logoutError, logout)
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
                    Tab.values().forEach { target ->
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
private fun Profile(s: Session, busy: Boolean, error: Boolean, logout: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(Lilac.copy(alpha = .15f)), contentAlignment = Alignment.Center) {
            Glyph("Profile", Modifier.size(32.dp), Lilac)
        }
        Text(s.name, style = MaterialTheme.typography.headlineSmall)
        Text("Jellyfin-Server", color = Muted, style = MaterialTheme.typography.labelLarge)
        Text(s.base)
        OutlinedButton({ confirming = true }, enabled = !busy) { Text("Abmelden") }
        if (error) Text("Abmeldung fehlgeschlagen. Versuche es erneut.", color = MaterialTheme.colorScheme.error)
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("Abmelden?") }, text = { Text("Du kannst dich jederzeit wieder mit deinem Server verbinden.") },
        confirmButton = { TextButton({ confirming = false; logout() }) { Text("Abmelden") } },
        dismissButton = { TextButton({ confirming = false }) { Text("Abbrechen") } })
}

@Composable
internal fun Heading(value: String) {
    Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() })
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().heightIn(min = 128.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = "Wird geladen" }, strokeWidth = 2.5.dp)
    }
}

@Composable
internal fun Notice(message: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = Muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (retry != null) OutlinedButton(retry) { Text("Erneut versuchen") }
    }
}

@Composable
internal fun BackLine(title: String, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton(back, Modifier.semantics { contentDescription = "Zurück" }) { Glyph("Back", Modifier.size(24.dp), LocalContentColor.current) }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
