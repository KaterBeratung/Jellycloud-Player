package dev.jellycloud.player.ui.connect

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.core.QuickConnect
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.CappedFontScale
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.glass

// Anmeldung (Vorlage: ConnectView.swift, ConnectView+TV.swift und ConnectParts.swift der Apple-App): Serveradresse, Benutzer und Passwort, oder Quick
// Connect. Solange ein Quick-Connect-Code laeuft, ersetzt die Karte mit dem Code die Maske ganz; die Eingaben bleiben erhalten.

/** Glaskarte der Anmeldung auf dem Fernseher (Apple TV: 820 pt breit, Rand 52 pt, Ecken 48 pt, Abstand 22 pt, Ueberschrift 38 pt fett). */
private val TvCardWidth = 410.dp
private val TvCardShape = RoundedCornerShape(24.dp)
private val TvCardTitle = TextStyle(fontSize = JcType.tvPoints(38f), fontWeight = FontWeight.Bold)

@Composable
fun ConnectScreen(model: AppModel) {
    val theme = LocalTheme.current
    val adding by model.isAddingAccount.collectAsState()
    val busy by model.isBusy.collectAsState()
    val error by model.errorMessage.collectAsState()
    val problem by model.loginProblem.collectAsState()
    val code by model.quickConnectCode.collectAsState()
    val saved by model.savedAccounts.collectAsState()
    // Nach einer abgelaufenen Sitzung steht die Anmeldung mit Adresse und Namen ihres Profils bereit (wie Windows)
    val expired = remember { model.expiredAccount }
    var server by rememberSaveable { mutableStateOf(expired?.let(model::signInAddress) ?: model.lastServer) }
    var username by rememberSaveable { mutableStateOf(expired?.userName.orEmpty()) }
    var password by remember { mutableStateOf(model.keptPassword) }
    // Zuletzt gedrueckt: nur dieser Knopf zeigt den Kreisel
    var quick by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val layout = LocalLayout.current
    val tv = layout.isTV
    // Fernseher: nur die Tastatur geht zu, der Fokus bleibt, wo er ist. Scheiterte die Anmeldung, begann der naechste Druck bis 1.2.127 wieder im obersten
    // Feld, und das oeffnete die Tastatur
    fun closeKeyboard() { if (tv) keyboard?.hide() else focus.clearFocus() }
    val canLogin = server.isNotBlank() && username.isNotBlank() && !busy
    val login = {
        if (canLogin) {
            closeKeyboard()
            quick = false
            model.login(server, username, password)
        }
    }
    BackHandler(enabled = adding || code != null) { if (code != null) model.cancelSignIn() else model.cancelAddAccount() }
    // Die Anmeldung endet mit der Seite (wie onDisappear der Apple-App); wird das Fenster nur neu gebaut (Drehen), laeuft sie weiter, der Code gilt noch
    // und das Passwort bleibt stehen (bis 1.2.127 war es fort, und "Profil entfernen" meldete ohne an)
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        model.keptPassword = ""
        onDispose {
            if (activity?.isChangingConfigurations != true) model.cancelSignIn()
            // Angemeldet oder abgebrochen blendet die Seite nur noch aus: dann merkt sie nichts mehr
            else if (model.phase.value == AppModel.Phase.SIGNED_OUT || model.isAddingAccount.value) model.keptPassword = password
        }
    }
    val subtitle = stringResource(when {
        adding -> R.string.connect_add_subtitle
        expired != null -> R.string.connect_again_subtitle
        else -> R.string.connect_subtitle
    })

    /** Die Maske, oder an ihrer Stelle der laufende Code. */
    @Composable
    fun step() = AnimatedContent(code, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith fadeOut() }, label = "connect") { shown ->
        if (shown != null) QuickConnectPanel(shown, model::cancelSignIn)
        else SignInForm(server, { server = it }, username, { username = it }, password, { password = it }, error, problem, busy, quick, canLogin, login,
            quickConnect = {
                closeKeyboard()
                quick = true
                model.startQuickConnect(server)
            },
            saved = saved, onMakeRoom = { profile -> model.makeRoom(profile) { if (quick) model.startQuickConnect(server) else model.login(server, username, password) } })
    }

    /** Gemerkte Profile (wie Windows): laesst der Server das aktive nicht mehr hinein, geht es mit einem anderen gleich weiter. */
    @Composable
    fun profiles() {
        val others = if (adding || code != null) emptyList() else saved.filter { it.id != expired?.id }
        if (others.isNotEmpty()) Column(Modifier.fillMaxWidth().appearRise(6, stepMs = 80, limit = 100), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.connect_saved), style = JcType.footnote, color = theme.muted, modifier = Modifier.semantics { heading() })
            for (a in others) SecondaryButton("${a.displayName} · ${a.serverName}", { model.switchAccount(a) }, fullWidth = true, enabled = !busy,
                icon = JcIcons.PersonCircle)
        }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        if (tv) Row(
            // Fernseher (Apple TV `tvBody`): links die Marke, rechts eine Glaskarte mit allem, was zu tun ist. Untereinander reichte das Bild nicht: bis
            // 1.2.127 stand "Mit Quick Connect anmelden" unter seinem Rand. Oben und unten bleibt der Sicherheitsrand frei (Overscan)
            Modifier.fillMaxSize().padding(horizontal = 55.dp, vertical = 27.dp),
            horizontalArrangement = Arrangement.spacedBy(55.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(15.dp)) {
                ConnectBrand(subtitle)
                profiles()
            }
            // Glas wie die Felder der Detailseite, etwas dunkler, damit gedaempfte Schrift auf dem Schein lesbar bleibt. Mit offener Tastatur rollt die
            // Karte in sich
            Box(Modifier.width(TvCardWidth).appearRise(3, stepMs = 80, limit = 100).glass(TvCardShape, shade = Color.Black.copy(alpha = 0.5f)).clip(TvCardShape)
                .verticalScroll(rememberScrollState()).padding(26.dp)) { step() }
        } else Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                // Hohe Bildschirme (Tablet): Marke und Maske etwas ueber der Mitte statt unter dem oberen Rand
                ConnectBrand(subtitle, topPadding = maxOf(if (adding) 64.dp else 28.dp, (layout.height - 760.dp) * 0.4f))
                step()
                profiles()
            }
        }
        if (adding) {
            dev.jellycloud.player.design.BackArrowButton(model::cancelAddAccount, Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 8.dp))
        }
    }
}

/** Der Code dieses Geraets, der Weg dorthin und der Wartezustand; auf dem Handy eine eigene Karte, auf dem Fernseher steht sie schon darum. */
@Composable
private fun QuickConnectPanel(code: String, onBack: () -> Unit) {
    val theme = LocalTheme.current
    val tv = LocalLayout.current.isTV
    Column(
        Modifier.fillMaxWidth().then(if (tv) Modifier
            else Modifier.background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp)).padding(20.dp)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        QuickConnectHeader()
        Text(stringResource(R.string.connect_qc_instructions), style = JcType.subheadline.balanced(), color = theme.muted, textAlign = TextAlign.Center)
        QuickConnectDigits(code)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), color = theme.muted, strokeWidth = 2.dp)
            Text(stringResource(R.string.connect_qc_waiting), style = JcType.subheadline, color = theme.muted)
        }
        // Fernseher: der einzige Knopf der Karte hat gleich den Fokus
        val back = remember { FocusRequester() }
        if (tv) LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { back.requestFocus() }
        }
        SecondaryButton(stringResource(R.string.back), onBack, Modifier.focusRequester(back))
    }
}

/** Adresse, Benutzer, Passwort, "Anmelden" und der Weg zu Quick Connect; auf dem Fernseher mit Ueberschrift, "oder" und einem Satz dazu (Apple TV `tvForm`). */
@Composable
private fun SignInForm(
    server: String, onServer: (String) -> Unit, username: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    error: String?, problem: AppModel.LoginProblem?, busy: Boolean, quick: Boolean, canLogin: Boolean, login: () -> Unit, quickConnect: () -> Unit,
    saved: List<StoredAccount>, onMakeRoom: (StoredAccount) -> Unit,
) {
    val serverFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val passFocus = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val quickFocus = remember { FocusRequester() }
    val theme = LocalTheme.current
    val tv = LocalLayout.current.isTV
    // Fernseher: der Fokus steht im ersten Feld, das noch fehlt (Apple 132.7): im Server-Feld, nach dem Abmelden (die Adresse ist gemerkt) im
    // Benutzernamen; von selbst laege er im obersten Feld, auch wenn die Adresse schon dasteht. Erst wenn die Startanimation gegangen ist: ein Feld
    // mit Fokus oeffnet die Tastatur. Auch wieder, wenn die Maske nach Quick Connect zurueckkommt
    val covered = LocalStartAnimation.current
    if (tv) LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (server.isBlank()) serverFocus else if (username.isBlank()) userFocus else passFocus).requestFocus() }
    }
    // Welches Feld rot umrandet wird, entscheidet das Ergebnis der Pruefung, nicht der Wortlaut der Meldung (Apple 103.1, AppModel.serverRejected)
    val serverRejected = problem == AppModel.LoginProblem.SERVER
    val credentialsRejected = problem == AppModel.LoginProblem.CREDENTIALS
    // Fernseher: die Karte erscheint als Ganzes, ihre Teile nicht noch einmal einzeln
    fun rise(index: Int) = if (tv) Modifier else Modifier.appearRise(index, stepMs = 80, limit = 100)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (tv) 11.dp else 24.dp),
        horizontalAlignment = if (tv) Alignment.Start else Alignment.CenterHorizontally) {
        if (tv) Text(stringResource(R.string.sign_in), style = TvCardTitle, color = theme.text, modifier = Modifier.semantics { heading() })
        // Jedes Feld bringt oben schon Platz fuer seine Beschriftung mit (8)
        Column(Modifier.fillMaxWidth().then(rise(3)), verticalArrangement = Arrangement.spacedBy(if (tv) 0.dp else 12.dp)) {
            CapsuleField(server, onServer, stringResource(R.string.connect_server_hint), modifier = Modifier.focusRequester(serverFocus), label = "Server", invalid = serverRejected,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onNext = { userFocus.requestFocus() }))
            CapsuleField(username, onUser, stringResource(R.string.username), modifier = Modifier.focusRequester(userFocus), invalid = credentialsRejected,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onNext = { passFocus.requestFocus() }), contentType = ContentType.Username)
            CapsuleField(password, onPassword, stringResource(R.string.password), modifier = Modifier.focusRequester(passFocus), invalid = credentialsRejected,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { login() }), visualTransformation = PasswordVisualTransformation(), contentType = ContentType.Password)
        }
        if (error != null) {
            Text(error, style = JcType.callout.balanced(), color = JcTheme.Danger, textAlign = if (tv) TextAlign.Start else TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        // Auf dem Fernseher fuellen die Knoepfe ihre Karte (Apple TV, wie in den Dialogkarten)
        val fill = if (tv) Modifier.fillMaxWidth() else Modifier
        if (problem == AppModel.LoginProblem.PROFILE_LIMIT) MakeRoom(saved, fill) { profile ->
            // Fernseher: dieser Knopf geht gleich, der Fokus liegt wieder auf dem, dessen Anmeldung neu beginnt
            if (tv) (if (quick) quickFocus else loginFocus).requestFocus()
            onMakeRoom(profile)
        }
        PrimaryButton(stringResource(R.string.sign_in), login, fill.focusRequester(loginFocus).then(rise(4)), enabled = canLogin, busy = busy && !quick)
        if (tv) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            HorizontalDivider(Modifier.weight(1f), color = theme.line)
            Text(stringResource(R.string.connect_or), style = JcType.footnote, color = theme.muted)
            HorizontalDivider(Modifier.weight(1f), color = theme.line)
        }
        SecondaryButton(stringResource(R.string.connect_sign_in_qc), quickConnect, fill.focusRequester(quickFocus).then(rise(5)), fullWidth = true,
            enabled = server.isNotBlank() && !busy, busy = busy && quick, icon = JcIcons.QuickConnect)
        if (tv) Text(stringResource(R.string.connect_qc_note), style = JcType.footnote, color = theme.muted)
    }
}

/**
 * Alle vier Plaetze belegt: eines der gemerkten Profile entfernen, danach laeuft dieselbe Anmeldung noch einmal (wie Windows, `limitProblem`). Abgemeldet
 * geht es nur hier: bis 1.2.127 verwies die Meldung auf die Einstellungen, in die gerade kein Weg fuehrte.
 */
@Composable
private fun MakeRoom(saved: List<StoredAccount>, modifier: Modifier, onRemove: (StoredAccount) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val tv = LocalLayout.current.isTV
    // Fernseher: der Fokus liegt gleich auf dem Weg weiter (unter Windows ebenso)
    val focus = remember { FocusRequester() }
    if (tv) LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }
    val label = stringResource(R.string.profile_remove)
    Box(modifier) {
        SecondaryButton(label, { open = true }, (if (tv) Modifier.fillMaxWidth() else Modifier).focusRequester(focus))
        AppMenu(open, { open = false }, title = label) {
            for (a in saved) AppMenuItem("${a.displayName} · ${a.serverName}", { open = false; chosen = a.id }, icon = JcIcons.PersonCircle)
        }
    }
    saved.firstOrNull { it.id == chosen }?.let { a ->
        ConfirmDialog(stringResource(R.string.profile_remove_q), stringResource(R.string.profile_remove_other, a.displayName), stringResource(R.string.remove),
            onConfirm = { onRemove(a) }, onDismiss = { chosen = null }, danger = true)
    }
}

/** Marke der Anmeldung: Logo (atmet langsam), Schriftzug wie in der Startanimation, ein Satz darunter. Auf dem Fernseher in den Massen von Apple TV. */
@Composable
private fun ConnectBrand(subtitle: String, topPadding: androidx.compose.ui.unit.Dp = 24.dp) {
    val theme = LocalTheme.current
    val tv = LocalLayout.current.isTV
    val reduced = LocalMotionReduced.current
    val breath = if (reduced) 1f else rememberInfiniteTransition(label = "breath")
        .animateFloat(1f, 1.035f, infiniteRepeatable(tween(3200), RepeatMode.Reverse), label = "logo").value
    // Der Abstand der Spalte (24) liegt schon darunter
    if (!tv) Spacer(Modifier.height(topPadding - 24.dp))
    Icon(JcIcons.CloudLogoTight, null, tint = Color.White,
        modifier = Modifier.size(if (tv) 115.dp else 132.dp, if (tv) 77.dp else 88.dp).graphicsLayer { scaleX = breath; scaleY = breath }.appearRise(0, stepMs = 80, limit = 100))
    Text("JELLYCLOUD", style = TextStyle(fontSize = if (tv) JcType.tvPoints(40f) else 20.sp, fontWeight = FontWeight.Bold, letterSpacing = if (tv) JcType.tvPoints(14f) else 7.sp,
        shadow = Shadow(theme.accentTint.copy(alpha = 0.5f), blurRadius = 16f)), color = Color.White,
        modifier = Modifier.padding(start = 7.dp).appearRise(1, stepMs = 80, limit = 100).semantics { heading() })
    Text(subtitle, style = JcType.body.balanced(), color = theme.muted, textAlign = TextAlign.Center, modifier = Modifier.appearRise(2, stepMs = 80, limit = 100))
}

/** Kopf der Quick-Connect-Karte: Symbol und Name. */
@Composable
private fun QuickConnectHeader() {
    val theme = LocalTheme.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(JcIcons.QuickConnect, null, tint = theme.text, modifier = Modifier.size(22.dp))
        Text("Quick Connect", style = JcType.title2.copy(fontSize = 20.sp), color = theme.text)
    }
}

/**
 * Der Code in grossen Ziffernkacheln. Bei der Anmeldung der Code dieses Geraets; in der Maske "Quick Connect" (`entry`) der, den man eintippt: dann
 * stehen immer sechs Kacheln da, die naechste freie ist bei Fokus umrandet, alle bei einem abgelehnten Code in der Farbe der Fehler.
 */
@Composable
fun QuickConnectDigits(code: String, entry: Boolean = false, focused: Boolean = false, invalid: Boolean = false) {
    val theme = LocalTheme.current
    val digits = code.toList()
    val count = if (entry) QuickConnect.LENGTH else digits.size
    val shape = RoundedCornerShape(12.dp)
    val spoken = stringResource(R.string.connect_code_a11y, code.toList().joinToString(" "))
    // Je Kachel hoechstens 42 dp; reicht der Platz nicht (schmales Handy), werden alle gleich schmaler statt nur die letzte
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.widthIn(max = 42.dp * count + 8.dp * (count - 1).coerceAtLeast(0))
            .semantics(mergeDescendants = !entry) { if (!entry) contentDescription = spoken },
    ) {
        for (i in 0 until count) {
            val border = when {
                invalid -> JcTheme.Danger.copy(alpha = 0.9f)
                entry && focused && i == minOf(digits.size, count - 1) -> theme.text.copy(alpha = 0.7f)
                else -> null
            }
            Box(
                Modifier.weight(1f).heightIn(min = 54.dp).background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHighest, shape)
                    .then(if (border != null) Modifier.androidxBorder(border, shape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                CappedFontScale { Text(digits.getOrNull(i)?.toString() ?: " ", style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold), color = theme.text) }
            }
        }
    }
}

private fun Modifier.androidxBorder(color: Color, shape: RoundedCornerShape) = this.border(1.5.dp, color, shape)
