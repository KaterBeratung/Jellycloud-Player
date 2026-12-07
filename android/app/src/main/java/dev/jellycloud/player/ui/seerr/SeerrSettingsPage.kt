package dev.jellycloud.player.ui.seerr

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.ui.notifications.SystemNotificationOffer
import dev.jellycloud.player.ui.settings.RowDivider
import dev.jellycloud.player.ui.settings.RowText
import dev.jellycloud.player.ui.settings.SectionNote
import dev.jellycloud.player.ui.settings.SectionTitle
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsLine
import dev.jellycloud.player.ui.settings.SettingsRow
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Seerr in den Einstellungen (Vorlage: SeerrSection.swift der Apple-App): verbunden der Stand mit Hinweis, Adresse, Konto, "Erneut prüfen" und
// "Trennen"; sonst die Adresse, "Ohne Passwort verbinden" (Quick Connect ueber Seerr) und darunter Konto und Passwort. Die Seite prueft beim Oeffnen
// und, solange sie offen ist, alle 20 s still. Das Passwort bleibt nach dem Versuch nicht im Feld stehen.

@Composable
fun SeerrSettingsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val account by model.account.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val user by model.seerr.user.collectAsState()
    val seerrClient by model.seerr.client.collectAsState()
    val saved = account?.seerr
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(model.lastSeerrUrl) }
    var userName by rememberSaveable(account?.id) { mutableStateOf(saved?.userName ?: account?.userName.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var quickError by remember { mutableStateOf<String?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    // Zweite (externe) Adresse desselben Seerr (Apple-App 113.9/113.11): schon beim Verbinden (eingetragen wird sie nach der Anmeldung, wenn dort
    // dasselbe Konto antwortet) und verbunden im Abschnitt "Zweite Adresse"
    var alt by rememberSaveable(account?.id) { mutableStateOf(saved?.alternateUrl.orEmpty()) }
    LaunchedEffect(saved?.alternateUrl) { alt = saved?.alternateUrl.orEmpty() }
    var altBusy by remember { mutableStateOf(false) }
    var altError by remember { mutableStateOf<String?>(null) }
    val altChanged = saved != null && alt.trim() != saved.alternateUrl.orEmpty()
    /** Eben durch den Nutzer verbunden: einmal fragen, ob Mitteilungen des Systems an sein sollen. */
    var offer by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    // Fuer die Meldungen aus den Coroutinen unten vorab geholt
    val addressFailed = stringResource(R.string.seerr_alternate_failed)
    val connectFailed = stringResource(R.string.connection_failed)

    LaunchedEffect(saved?.url, saved?.cookie?.isNotEmpty()) {
        if (saved == null || saved.cookie.isEmpty()) return@LaunchedEffect
        model.seerr.check(quiet = connection.status == SeerrHub.Status.CONNECTED)
        while (true) {
            delay(20_000)
            model.seerr.check(quiet = true)
        }
    }

    /** Setzt, aendert oder entfernt (leer) die zweite Adresse; scheitert es, bleibt die Eingabe im Feld und die Meldung darunter. */
    suspend fun applyAlternate(value: String) {
        altBusy = true; altError = null
        try {
            model.seerr.setAlternate(value)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            alt = value
            altError = e.message ?: addressFailed
        } finally { altBusy = false }
    }

    /** Nach dem Verbinden: eine schon eingetragene externe Adresse uebernehmen. */
    suspend fun afterConnect(wanted: String) {
        if (wanted.isNotEmpty()) applyAlternate(wanted)
    }

    fun connect(address: String) {
        if (busy != null) return
        busy = "password"; error = null
        val wanted = alt.trim()
        scope.launch {
            try {
                model.seerr.connect(address, userName, password)
                model.lastSeerrUrl = address.trim()
                offer = true
                afterConnect(wanted)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: connectFailed
            } finally {
                busy = null
                password = ""
            }
        }
    }

    fun connectQuick(address: String) {
        if (busy != null) return
        busy = "quick"; quickError = null; error = null
        val wanted = alt.trim()
        scope.launch {
            try {
                model.seerr.connectQuick(address)
                model.lastSeerrUrl = address.trim()
                offer = true
                afterConnect(wanted)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                quickError = e.message ?: connectFailed
            } finally { busy = null }
        }
    }

    @Composable
    fun alternateField(onDone: () -> Unit) {
        CapsuleField(alt, { alt = it; altError = null }, stringResource(R.string.optional), label = stringResource(R.string.external_address), invalid = altError != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onDone() }))
    }

    @Composable
    fun quickRows(address: String, title: String) {
        PrimaryButton(title, { connectQuick(address) }, enabled = busy == null && address.isNotBlank(), busy = busy == "quick")
        quickError?.let { ErrorText(it) }
    }

    @Composable
    fun passwordRows(address: String, title: String) {
        CapsuleField(userName, { userName = it }, stringResource(R.string.jellyfin_account), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }), contentType = ContentType.Username)
        CapsuleField(password, { password = it }, stringResource(R.string.jellyfin_password), Modifier.focusRequester(passwordFocus),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (password.isNotEmpty()) connect(address) }),
            visualTransformation = PasswordVisualTransformation(), contentType = ContentType.Password)
        error?.let { ErrorText(it) }
        SecondaryButton(title, { connect(address) }, fullWidth = true, enabled = busy == null && address.isNotBlank() && userName.isNotBlank() && password.isNotEmpty(),
            busy = busy == "password")
    }

    Column(Modifier.fillMaxSize()) {
        SubpageHeader("Seerr", { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad)) {
            // Abstand der Bloecke wie in jeder Seite der Einstellungen (SettingsScaffold)
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (saved != null) {
                    val expired = connection.status == SeerrHub.Status.UNAUTHORIZED
                    // Aufgeraeumt wie die Apple-App (SeerrSection): oben der Stand mit "Erneut prüfen", darunter die Verbindung, die zweite Adresse,
                    // ganz unten "Trennen" fuer sich
                    SettingsGroup {
                        StatusRow(connection, user?.displayName)
                        if (!expired) {
                            RowDivider()
                            SettingsRow(stringResource(R.string.qc_check_again), icon = JcIcons.Refresh, onClick = if (connection.status == SeerrHub.Status.CHECKING) null else ({
                                scope.launch { model.seerr.check() }
                            }))
                        }
                    }
                    SectionTitle(stringResource(R.string.connection))
                    SettingsGroup {
                        SettingsRow(stringResource(R.string.internal_address), subtitle = saved.url, icon = JcIcons.Server, onClick = null)
                        // Mit zweiter Adresse: die gerade benutzte
                        val used = seerrClient?.baseUrl
                        if (saved.alternateUrl != null && used != null) {
                            RowDivider()
                            SettingsRow(stringResource(R.string.connected_via), subtitle = used, icon = JcIcons.Server, subtitleMiddle = true, onClick = null)
                        }
                        RowDivider()
                        SettingsRow(stringResource(R.string.sign_in_section), subtitle = stringResource(R.string.jellyfin_account_named, saved.userName), icon = JcIcons.User, onClick = null)
                    }
                    if (!expired) {
                        SectionTitle(stringResource(R.string.second_address))
                        alternateField { if (altChanged && !altBusy) scope.launch { applyAlternate(alt) } }
                        altError?.let { ErrorText(it) }
                        if (altChanged || altBusy) PrimaryButton(stringResource(R.string.save), { scope.launch { applyAlternate(alt) } }, enabled = !altBusy, busy = altBusy)
                        SectionNote(stringResource(R.string.seerr_alternate_note))
                    } else {
                        SectionTitle(stringResource(R.string.sign_in_expired))
                        quickRows(saved.url, stringResource(R.string.seerr_sign_in_quick))
                        SectionTitle(stringResource(R.string.seerr_or_password))
                        passwordRows(saved.url, stringResource(R.string.seerr_sign_in_password))
                    }
                    // Eigener Abschnitt ohne Titel (wie in der Apple-App): im Abstand eines Abschnitts, nicht dicht am Hinweis darueber
                    Spacer(Modifier.height(8.dp))
                    SettingsGroup {
                        SettingsRow(stringResource(R.string.disconnect), icon = JcIcons.Logout, danger = true) { confirmDisconnect = true }
                    }
                } else {
                    SectionTitle(stringResource(R.string.seerr_server))
                    CapsuleField(url, { url = it }, stringResource(R.string.seerr_url_example), label = stringResource(R.string.internal_address),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
                    alternateField { }
                    quickRows(url, stringResource(R.string.seerr_connect_quick))
                    SectionTitle(stringResource(R.string.seerr_or_password))
                    passwordRows(url, stringResource(R.string.seerr_connect_password))
                }
                SectionNote(stringResource(R.string.seerr_profile_note))
                BottomBarSpace()
            }
        }
    }

    if (confirmDisconnect) AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        title = { Text(stringResource(R.string.seerr_disconnect_q)) },
        text = { Text(stringResource(R.string.seerr_disconnect_text)) },
        confirmButton = { TextButton(stringResource(R.string.disconnect), { confirmDisconnect = false; model.seerr.disconnect() }, color = JcTheme.Danger) },
        dismissButton = { TextButton(stringResource(R.string.cancel), { confirmDisconnect = false }) },
    )
    SystemNotificationOffer(offer) { offer = false }
}

/** Stand der Verbindung mit Symbol und, wenn etwas nicht stimmt, was zu tun ist. */
@Composable
private fun StatusRow(c: SeerrHub.Connection, userName: String?) {
    val theme = LocalTheme.current
    val (title, hint) = when (c.status) {
        SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> stringResource(R.string.qc_checking) to null
        SeerrHub.Status.CONNECTED -> stringResource(R.string.connected) to userName?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.signed_in_as, it) }
        SeerrHub.Status.UNREACHABLE -> stringResource(R.string.seerr_unreachable) to (stringResource(R.string.seerr_unreachable_hint) + (c.message?.let { "\n$it" } ?: ""))
        SeerrHub.Status.UNAUTHORIZED -> stringResource(R.string.seerr_session_invalid) to stringResource(R.string.seerr_session_invalid_hint)
    }
    // Wie jede Zeile mit Symbol: das Zeichen in der Spalte von 40 dp, Titel und Hinweis buendig daneben (nicht der Hinweis unter dem Symbol)
    SettingsLine(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, twoLine = hint != null) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            when (c.status) {
                SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> CircularProgressIndicator(Modifier.size(22.dp), color = theme.muted, strokeWidth = 2.dp)
                SeerrHub.Status.CONNECTED -> Icon(JcIcons.CheckCircleFill, null, tint = Color(0xff34c759), modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNAUTHORIZED -> Icon(JcIcons.KeyOff, null, tint = Color(0xffff9f0a), modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNREACHABLE -> Icon(JcIcons.Warning, null, tint = Color(0xffff9f0a), modifier = Modifier.size(24.dp))
            }
        }
        RowText(title, hint, Modifier.weight(1f), emphasis = true)
    }
}
