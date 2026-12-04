package dev.jellycloud.player.ui.seerr

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.font.FontWeight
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
import dev.jellycloud.player.ui.settings.SectionTitle
import dev.jellycloud.player.ui.settings.SettingsGroup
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
    val theme = LocalTheme.current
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
            altError = e.message ?: "Die Adresse ließ sich nicht eintragen"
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
                error = e.message ?: "Verbindung fehlgeschlagen"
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
                quickError = e.message ?: "Verbindung fehlgeschlagen"
            } finally { busy = null }
        }
    }

    @Composable
    fun alternateField(onDone: () -> Unit) {
        CapsuleField(alt, { alt = it; altError = null }, "Optional", label = "Externe Adresse", invalid = altError != null,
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
        CapsuleField(userName, { userName = it }, "Jellyfin-Konto", keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }), contentType = ContentType.Username)
        CapsuleField(password, { password = it }, "Jellyfin-Passwort", Modifier.focusRequester(passwordFocus),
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
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (saved != null) {
                    val expired = connection.status == SeerrHub.Status.UNAUTHORIZED
                    // Aufgeraeumt wie die Apple-App (SeerrSection): oben der Stand mit "Erneut prüfen", darunter die Verbindung, die zweite Adresse,
                    // ganz unten "Trennen" fuer sich
                    SettingsGroup {
                        StatusRow(connection, user?.displayName)
                        if (!expired) {
                            RowDivider()
                            SettingsRow("Erneut prüfen", icon = JcIcons.Refresh, onClick = if (connection.status == SeerrHub.Status.CHECKING) null else ({
                                scope.launch { model.seerr.check() }
                            }))
                        }
                    }
                    SectionTitle("Verbindung")
                    SettingsGroup {
                        SettingsRow("Interne Adresse", subtitle = saved.url, icon = JcIcons.Server, onClick = null)
                        // Mit zweiter Adresse: die gerade benutzte
                        val used = seerrClient?.baseUrl
                        if (saved.alternateUrl != null && used != null) {
                            RowDivider()
                            SettingsRow("Verbunden über", subtitle = used, icon = JcIcons.Server, onClick = null)
                        }
                        RowDivider()
                        SettingsRow("Anmeldung", subtitle = "Jellyfin-Konto (${saved.userName})", icon = JcIcons.User, onClick = null)
                    }
                    if (!expired) {
                        SectionTitle("Zweite Adresse")
                        alternateField { if (altChanged && !altBusy) scope.launch { applyAlternate(alt) } }
                        altError?.let { ErrorText(it) }
                        if (altChanged || altBusy) PrimaryButton("Speichern", { scope.launch { applyAlternate(alt) } }, enabled = !altBusy, busy = altBusy)
                        Text("Die interne Adresse (zu Hause) hat Vorrang; ist sie nicht erreichbar, wechselt die App selbst zur externen.",
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = theme.muted, modifier = Modifier.padding(horizontal = 16.dp))
                    } else {
                        SectionTitle("Anmeldung abgelaufen")
                        quickRows(saved.url, "Ohne Passwort anmelden")
                        SectionTitle("Oder mit Passwort")
                        passwordRows(saved.url, "Mit Passwort anmelden")
                    }
                    SettingsGroup {
                        SettingsRow("Trennen", icon = JcIcons.Logout, danger = true) { confirmDisconnect = true }
                    }
                } else {
                    SectionTitle("Seerr-Server")
                    CapsuleField(url, { url = it }, "z. B. 192.168.1.10:5055", label = "Interne Adresse",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
                    alternateField { }
                    quickRows(url, "Ohne Passwort verbinden")
                    SectionTitle("Oder mit Passwort")
                    passwordRows(url, "Mit Passwort verbinden")
                }
                Text("Gilt nur für dieses Profil. Ohne Passwort geht es über eine https-Adresse oder im Heimnetz, mit dem Konto dieses Profils. " +
                    "Gespeichert wird nur die Sitzung, nie das Passwort.", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = theme.muted, modifier = Modifier.padding(horizontal = 16.dp))
                BottomBarSpace()
            }
        }
    }

    if (confirmDisconnect) AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        title = { Text("Seerr trennen?") },
        text = { Text("Für dieses Profil sind Anfragen, Mitteilungen, Trend-Filme und Top 10 dann nicht mehr verfügbar, bis du Seerr wieder verbindest. " +
            "Die bisherigen Mitteilungen gehen mit.") },
        confirmButton = { TextButton("Trennen", { confirmDisconnect = false; model.seerr.disconnect() }, color = JcTheme.Danger) },
        dismissButton = { TextButton("Abbrechen", { confirmDisconnect = false }) },
    )
    SystemNotificationOffer(offer) { offer = false }
}

/** Stand der Verbindung mit Symbol und, wenn etwas nicht stimmt, was zu tun ist. */
@Composable
private fun StatusRow(c: SeerrHub.Connection, userName: String?) {
    val theme = LocalTheme.current
    val (title, hint) = when (c.status) {
        SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> "Verbindung wird geprüft …" to null
        SeerrHub.Status.CONNECTED -> "Verbunden" to userName?.takeIf { it.isNotEmpty() }?.let { "Angemeldet als $it" }
        SeerrHub.Status.UNREACHABLE -> "Seerr ist nicht erreichbar" to ("Unter der Adresse antwortet kein Seerr-Server. Prüfe, ob Seerr läuft und ob dein Gerät " +
            "im selben Netz ist." + (c.message?.let { "\n$it" } ?: ""))
        SeerrHub.Status.UNAUTHORIZED -> "Anmeldung nicht mehr gültig" to "Die Sitzung bei Seerr ist abgelaufen oder das Konto hat keinen Zugriff mehr. Melde dich neu an."
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            when (c.status) {
                SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> CircularProgressIndicator(Modifier.size(22.dp), color = theme.muted, strokeWidth = 2.dp)
                SeerrHub.Status.CONNECTED -> Icon(JcIcons.CheckCircleFill, null, tint = Color(0xff34c759), modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNAUTHORIZED -> Icon(JcIcons.KeyOff, null, tint = Color(0xffff9f0a), modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNREACHABLE -> Icon(JcIcons.Warning, null, tint = Color(0xffff9f0a), modifier = Modifier.size(24.dp))
            }
            Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = theme.text)
        }
        hint?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = theme.muted) }
    }
}
