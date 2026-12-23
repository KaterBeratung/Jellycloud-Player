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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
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
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.appearRise

// Anmeldung (Vorlage: ConnectView.swift und ConnectParts.swift der Apple-App): Serveradresse, Benutzer und Passwort, oder Quick Connect. Solange ein
// Quick-Connect-Code laeuft, ersetzt die Karte mit dem Code die Maske ganz; die Eingaben bleiben erhalten.

@Composable
fun ConnectScreen(model: AppModel) {
    val theme = LocalTheme.current
    val adding by model.isAddingAccount.collectAsState()
    val busy by model.isBusy.collectAsState()
    val error by model.errorMessage.collectAsState()
    val problem by model.loginProblem.collectAsState()
    val code by model.quickConnectCode.collectAsState()
    var server by rememberSaveable { mutableStateOf(model.lastServer) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val canLogin = server.isNotBlank() && username.isNotBlank() && !busy
    val login = {
        if (canLogin) {
            focus.clearFocus()
            model.login(server, username, password)
        }
    }
    BackHandler(enabled = adding || code != null) { if (code != null) model.cancelQuickConnect() else model.cancelAddAccount() }
    // Quick Connect endet mit der Seite (wie onDisappear der Apple-App)
    DisposableEffect(Unit) { onDispose { model.cancelQuickConnect() } }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                ConnectBrand(if (adding) stringResource(R.string.connect_add_subtitle) else stringResource(R.string.connect_subtitle), topPadding = if (adding) 64.dp else 28.dp)
                AnimatedContent(code, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith fadeOut() }, label = "connect") { shown ->
                    if (shown != null) {
                        Column(Modifier.fillMaxWidth().background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            QuickConnectHeader()
                            Text(stringResource(R.string.connect_qc_instructions),
                                style = JcType.subheadline, color = theme.muted, textAlign = TextAlign.Center)
                            QuickConnectDigits(shown)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = theme.muted, strokeWidth = 2.dp)
                                Text(stringResource(R.string.connect_qc_waiting), style = JcType.subheadline, color = theme.muted)
                            }
                            SecondaryButton(stringResource(R.string.back), model::cancelQuickConnect)
                        }
                    } else {
                        SignInForm(server, { server = it }, username, { username = it }, password, { password = it }, error, problem, busy, canLogin, login) {
                            focus.clearFocus()
                            model.startQuickConnect(server)
                        }
                    }
                }
            }
        }
        if (adding) {
            dev.jellycloud.player.design.BackArrowButton(model::cancelAddAccount, Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 8.dp))
        }
    }
}

@Composable
private fun SignInForm(
    server: String, onServer: (String) -> Unit, username: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    error: String?, problem: AppModel.LoginProblem?, busy: Boolean, canLogin: Boolean, login: () -> Unit, quickConnect: () -> Unit,
) {
    val serverFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val passFocus = remember { FocusRequester() }
    // Fernseher: der Fokus steht im ersten Feld, das noch fehlt (Apple 132.7): im Server-Feld, nach dem Abmelden (die Adresse ist gemerkt) im
    // Benutzernamen; von selbst laege er im obersten Feld, auch wenn die Adresse schon dasteht. Erst wenn die Startanimation gegangen ist: ein Feld
    // mit Fokus oeffnet die Tastatur. Auch wieder, wenn die Maske nach Quick Connect zurueckkommt
    val covered = LocalStartAnimation.current
    if (LocalLayout.current.isTV) LaunchedEffect(covered) {
        if (covered) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (server.isBlank()) serverFocus else userFocus).requestFocus() }
    }
    // Welches Feld rot umrandet wird, entscheidet das Ergebnis der Pruefung, nicht der Wortlaut der Meldung (Apple 103.1, AppModel.serverRejected)
    val serverRejected = problem == AppModel.LoginProblem.SERVER
    val credentialsRejected = problem == AppModel.LoginProblem.CREDENTIALS
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth().appearRise(3, stepMs = 80, limit = 100), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            Text(error, style = JcType.callout, color = JcTheme.Danger, textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        PrimaryButton(stringResource(R.string.sign_in), login, Modifier.appearRise(4, stepMs = 80, limit = 100), enabled = canLogin, busy = busy)
        SecondaryButton(stringResource(R.string.connect_sign_in_qc), quickConnect, Modifier.appearRise(5, stepMs = 80, limit = 100), fullWidth = true,
            enabled = server.isNotBlank() && !busy, icon = JcIcons.QuickConnect)
    }
}

/** Marke der Anmeldung: Logo (atmet langsam), Schriftzug wie in der Startanimation, ein Satz darunter. */
@Composable
fun ConnectBrand(subtitle: String, topPadding: androidx.compose.ui.unit.Dp = 28.dp) {
    val theme = LocalTheme.current
    val reduced = LocalMotionReduced.current
    val breath = if (reduced) 1f else rememberInfiniteTransition(label = "breath")
        .animateFloat(1f, 1.035f, infiniteRepeatable(tween(3200), RepeatMode.Reverse), label = "logo").value
    Spacer(Modifier.height(topPadding - 24.dp))
    Icon(JcIcons.CloudLogoTight, null, tint = Color.White, modifier = Modifier.size(132.dp, 88.dp).graphicsLayer { scaleX = breath; scaleY = breath }.appearRise(0, stepMs = 80, limit = 100))
    Text("JELLYCLOUD", style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 7.sp,
        shadow = Shadow(theme.accentTint.copy(alpha = 0.5f), blurRadius = 16f)), color = Color.White,
        modifier = Modifier.padding(start = 7.dp).appearRise(1, stepMs = 80, limit = 100).semantics { heading() })
    Text(subtitle, style = JcType.body, color = theme.muted, textAlign = TextAlign.Center, modifier = Modifier.appearRise(2, stepMs = 80, limit = 100))
}

/** Kopf der Quick-Connect-Karte: Symbol und Name. */
@Composable
fun QuickConnectHeader() {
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
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = !entry) { if (!entry) contentDescription = spoken },
    ) {
        for (i in 0 until count) {
            val border = when {
                invalid -> JcTheme.Danger.copy(alpha = 0.9f)
                entry && focused && i == minOf(digits.size, count - 1) -> theme.text.copy(alpha = 0.7f)
                else -> null
            }
            Box(
                Modifier.size(42.dp, 54.dp).background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHighest, shape)
                    .then(if (border != null) Modifier.androidxBorder(border, shape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(digits.getOrNull(i)?.toString() ?: " ", style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold), color = theme.text)
            }
        }
    }
}

private fun Modifier.androidxBorder(color: Color, shape: RoundedCornerShape) = this.border(1.5.dp, color, shape)
