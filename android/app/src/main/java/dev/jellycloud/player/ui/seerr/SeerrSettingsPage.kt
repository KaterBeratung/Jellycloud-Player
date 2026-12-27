package dev.jellycloud.player.ui.seerr

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.ui.notifications.SystemNotificationOffer
import dev.jellycloud.player.ui.settings.RowDivider
import dev.jellycloud.player.ui.settings.RowText
import dev.jellycloud.player.ui.settings.SectionNote
import dev.jellycloud.player.ui.settings.SectionTitle
import dev.jellycloud.player.ui.settings.SettingsCategory
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsLine
import dev.jellycloud.player.ui.settings.SettingsRow
import dev.jellycloud.player.ui.settings.SettingsScaffold
import dev.jellycloud.player.ui.settings.aside
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Seerr in den Einstellungen (Vorlage: SeerrSection.swift der Apple-App): verbunden der Stand mit Hinweis, Adresse, Konto, "Erneut prüfen" und
// "Trennen"; sonst die Adresse, "Ohne Passwort verbinden" (Quick Connect ueber Seerr) und darunter Konto und Passwort. Die Seite prueft beim Oeffnen
// und, solange sie offen ist, alle 20 s still. Das Passwort bleibt nach dem Versuch nicht im Feld stehen.

@Composable
fun SeerrSettingsPage() {
    val model = LocalAppModel.current
    val account by model.account.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val user by model.seerr.user.collectAsState()
    val seerrClient by model.seerr.client.collectAsState()
    val saved = account?.seerr
    val expired = saved != null && connection.status == SeerrHub.Status.UNAUTHORIZED
    val form = retained("seerrForm") { SeerrForm() }
    // Verbinden und Speichern im Bereich der App (wie im Editor eines Profils): Drehen und Verlassen der Seite unterbrechen nichts
    val scope = model.viewModelScope
    var url by rememberSaveable { mutableStateOf(model.lastSeerrUrl) }
    var userName by rememberSaveable(account?.id) { mutableStateOf(saved?.userName ?: account?.userName.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var confirmDisconnect by rememberSaveable { mutableStateOf(false) }
    // Zweite (externe) Adresse desselben Seerr (Apple-App 113.9/113.11): schon beim Verbinden (eingetragen wird sie nach der Anmeldung, wenn dort
    // dasselbe Konto antwortet) und verbunden im Abschnitt "Zweite Adresse"
    val alt = form.alternate ?: saved?.alternateUrl.orEmpty()
    val altChanged = saved != null && alt.trim() != saved.alternateUrl.orEmpty()
    val statusFocus = remember { FocusRequester() }
    val quickFocus = remember { FocusRequester() }
    val addressFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    // Fuer die Meldungen aus den Coroutinen unten vorab geholt
    val addressFailed = stringResource(R.string.seerr_alternate_failed)
    val connectFailed = stringResource(R.string.connection_failed)

    // Der Stand der Verbindung bleibt frisch, solange die Seite zu sehen ist; im Hintergrund fragte sie bis 1.2.127 alle 20 s weiter
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, saved?.url, saved?.cookie?.isNotEmpty()) {
        if (saved == null || saved.cookie.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Sichtbar geprueft wird nur, was nicht erreichbar war. Sonst bleibt der Stand stehen: nach dem Drehen verschwaende die Anmeldung samt
            // Eingabe, solange die Pruefung laeuft
            model.seerr.check(quiet = connection.status != SeerrHub.Status.UNREACHABLE)
            while (true) {
                delay(20_000)
                model.seerr.check(quiet = true)
            }
        }
    }

    /** Setzt, aendert oder entfernt (leer) die zweite Adresse; scheitert es, bleibt die Eingabe im Feld und die Meldung darunter. */
    suspend fun applyAlternate(value: String) {
        form.altBusy = true; form.altError = null
        try {
            model.seerr.setAlternate(value)
            form.alternate = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            form.altError = e.message ?: addressFailed
        } finally { form.altBusy = false }
    }

    /**
     * Nach dem Verbinden: beim ersten Mal eine schon eingetragene externe Adresse uebernehmen. Wieder angemeldet, sind beide noch gemerkt, auch wenn es
     * ueber die zweite ging. `profile`: fuer wen verbunden wurde; ist es nicht mehr aktiv, gehoerte die Adresse zum falschen. Nicht aufrufen, wenn
     * waehrend der Anmeldung getrennt wurde: dann ist nichts nachzufragen und nichts zu merken.
     */
    suspend fun afterConnect(address: String, profile: String?) {
        model.lastSeerrUrl = saved?.url ?: address.trim()
        form.offer = true
        val external = form.alternate.orEmpty()
        if (saved == null && external.isNotBlank() && model.seerr.profileId == profile) applyAlternate(external)
    }

    fun connect(address: String) {
        if (form.busy != null) return
        form.busy = "password"; form.error = null
        val profile = model.seerr.profileId
        scope.launch {
            try {
                if (model.seerr.connect(address, userName, password)) afterConnect(address, profile)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                form.error = e.message ?: connectFailed
            } finally {
                form.busy = null
                password = ""
            }
        }
    }

    fun connectQuick(address: String) {
        if (form.busy != null) return
        form.busy = "quick"; form.quickError = null; form.error = null
        val profile = model.seerr.profileId
        scope.launch {
            try {
                if (model.seerr.connectQuick(address)) afterConnect(address, profile)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                form.quickError = e.message ?: connectFailed
            } finally { form.busy = null }
        }
    }

    @Composable
    fun alternateField(onDone: () -> Unit) {
        CapsuleField(alt, { form.alternate = it; form.altError = null }, stringResource(R.string.optional), label = stringResource(R.string.external_address),
            invalid = form.altError != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onDone() }))
    }

    @Composable
    fun quickRows(address: String, title: String) {
        PrimaryButton(title, { connectQuick(address) }, Modifier.focusRequester(quickFocus), enabled = form.busy == null && address.isNotBlank(),
            busy = form.busy == "quick")
        form.quickError?.let { ErrorText(it) }
    }

    @Composable
    fun passwordRows(address: String, title: String) {
        CapsuleField(userName, { userName = it }, stringResource(R.string.jellyfin_account), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }), contentType = ContentType.Username)
        CapsuleField(password, { password = it }, stringResource(R.string.jellyfin_password), Modifier.focusRequester(passwordFocus),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (password.isNotEmpty()) connect(address) }),
            visualTransformation = PasswordVisualTransformation(), contentType = ContentType.Password)
        form.error?.let { ErrorText(it) }
        SecondaryButton(title, { connect(address) }, fullWidth = true,
            enabled = form.busy == null && address.isNotBlank() && userName.isNotBlank() && password.isNotEmpty(), busy = form.busy == "password")
    }

    @Composable
    fun rows() {
        if (saved != null) {
            // Aufgeraeumt wie die Apple-App (SeerrSection): oben der Stand mit "Erneut prüfen", darunter die Verbindung, die zweite Adresse,
            // ganz unten "Trennen" fuer sich
            SettingsGroup {
                StatusRow(connection, user?.displayName, Modifier.focusRequester(statusFocus))
                if (!expired) {
                    RowDivider()
                    // Auch waehrend der Pruefung ein Knopf (sie beginnt dann neu): als blosse Angabe verloere die Zeile auf dem Fernseher den Fokus
                    SettingsRow(stringResource(R.string.qc_check_again), icon = JcIcons.Refresh) { scope.launch { model.seerr.check() } }
                }
            }
            SectionTitle(stringResource(R.string.connection))
            // Wie die Apple-App (SeerrSection): verbunden der kurze Hinweis bei der Verbindung, bei abgelaufener Anmeldung der lange unter der Anmeldung
            SettingsGroup(if (expired) null else stringResource(R.string.seerr_profile_only)) {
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
                alternateField { if (altChanged && !form.altBusy) scope.launch { applyAlternate(alt) } }
                form.altError?.let { ErrorText(it) }
                if (altChanged || form.altBusy) PrimaryButton(stringResource(R.string.save), { scope.launch { applyAlternate(alt) } }, enabled = !form.altBusy, busy = form.altBusy)
                SectionNote(stringResource(R.string.seerr_alternate_note))
            } else {
                // Unter der Adresse, die eben ablehnte: unterwegs antwortet nur die zweite
                val address = seerrClient?.baseUrl ?: saved.url
                SectionTitle(stringResource(R.string.sign_in_expired))
                quickRows(address, stringResource(R.string.seerr_sign_in_quick))
                SectionTitle(stringResource(R.string.seerr_or_password))
                passwordRows(address, stringResource(R.string.seerr_sign_in_password))
                SectionNote(stringResource(R.string.seerr_profile_note))
            }
            // Eigener Abschnitt ohne Titel (wie in der Apple-App): im Abstand eines Abschnitts, nicht dicht am Hinweis darueber
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                SettingsRow(stringResource(R.string.disconnect), icon = JcIcons.Logout, danger = true) { confirmDisconnect = true }
            }
        } else {
            SectionTitle(stringResource(R.string.seerr_server))
            CapsuleField(url, { url = it }, stringResource(R.string.seerr_url_example), Modifier.focusRequester(addressFocus), label = stringResource(R.string.internal_address),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
            alternateField { }
            quickRows(url, stringResource(R.string.seerr_connect_quick))
            SectionTitle(stringResource(R.string.seerr_or_password))
            passwordRows(url, stringResource(R.string.seerr_connect_password))
            SectionNote(stringResource(R.string.seerr_profile_note))
        }
    }

    // Seite der Einstellungen wie jede andere (SettingsScaffold, Abstand der Bloecke 8); auf dem Fernseher zweispaltig wie tvOS. Dort verschwindet mit
    // Verbinden, Speichern und Trennen der Knopf, der eben den Fokus hatte: ihn bekommt der Stand, getrennt der Knopf, bei dem die Seite auch beginnt (ein
    // Feld oeffnete gleich die Tastatur)
    Box(Modifier.fillMaxSize().keepsFocus(listOf(saved != null, expired, altChanged || form.altBusy)) {
        listOf(statusFocus, quickFocus, addressFocus).any { runCatching { it.requestFocus() }.getOrDefault(false) }
    }) {
        SettingsScaffold("Seerr", SettingsCategory.SEERR.aside(), animateSize = true) { rows() }
    }

    if (confirmDisconnect) ConfirmDialog(stringResource(R.string.seerr_disconnect_q), stringResource(R.string.seerr_disconnect_text), stringResource(R.string.disconnect),
        onConfirm = { form.error = null; form.quickError = null; model.seerr.disconnect() }, onDismiss = { confirmDisconnect = false }, danger = true)
    SystemNotificationOffer(form.offer) { form.offer = false }
}

/**
 * Was gerade laeuft und woran es scheiterte, dazu der Entwurf der zweiten Adresse. Lebt mit der Seite (`retained`): bis 1.2.127 leerte Drehen die
 * eingetippte externe Adresse und brach ein laufendes Verbinden ohne ein Wort ab.
 */
@Stable
private class SeerrForm {
    /** Welcher Knopf gerade verbindet ("quick", "password"). */
    var busy by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var quickError by mutableStateOf<String?>(null)
    /** Entwurf der zweiten Adresse; null: die gespeicherte. */
    var alternate by mutableStateOf<String?>(null)
    var altBusy by mutableStateOf(false)
    var altError by mutableStateOf<String?>(null)
    /** Eben durch den Nutzer verbunden: einmal fragen, ob Mitteilungen des Systems an sein sollen. */
    var offer by mutableStateOf(false)
}

/**
 * Fernseher: verschwindet mit einem anderen `content` das Element, das den Fokus hatte, ruft es `next`, sobald die neuen stehen. Von selbst fiele der
 * Fokus auf den gewaehlten Reiter der oberen Leiste. Liegt er auf einem, das bleibt, oder hat ihn der Nutzer schon woanders, geschieht nichts.
 */
@Composable
private fun Modifier.keepsFocus(content: Any, next: () -> Unit): Modifier {
    if (!LocalLayout.current.isTV) return this
    val inside = remember { booleanArrayOf(false) }
    val owed = remember { booleanArrayOf(false) }
    // Gelesen schon im Aufbau: danach ist das Element fort
    val before = remember(content) { inside[0] }
    LaunchedEffect(content) {
        // Folgt die naechste Aenderung, ehe der Fokus wieder steht, bleibt er geschuldet
        if (before) owed[0] = true
        withFrameNanos { }
        if (owed[0] && !inside[0]) next()
        owed[0] = false
    }
    return onFocusChanged { inside[0] = it.hasFocus }
}

/** Stand der Verbindung mit Symbol und, wenn etwas nicht stimmt, was zu tun ist. */
@Composable
private fun StatusRow(c: SeerrHub.Connection, userName: String?, modifier: Modifier) {
    val theme = LocalTheme.current
    val (title, hint) = when (c.status) {
        SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> stringResource(R.string.qc_checking) to null
        SeerrHub.Status.CONNECTED -> stringResource(R.string.connected) to userName?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.signed_in_as, it) }
        SeerrHub.Status.UNREACHABLE -> stringResource(R.string.seerr_unreachable) to (stringResource(R.string.seerr_unreachable_hint) + (c.message?.let { "\n$it" } ?: ""))
        SeerrHub.Status.UNAUTHORIZED -> stringResource(R.string.seerr_session_invalid) to
            (c.movedTo?.let { stringResource(R.string.seerr_session_moved_hint, it) } ?: stringResource(R.string.seerr_session_invalid_hint))
    }
    // Wie jede Zeile mit Symbol: das Zeichen in der Spalte von 40 dp, Titel und Hinweis buendig daneben (nicht der Hinweis unter dem Symbol)
    SettingsLine(modifier.semantics { liveRegion = LiveRegionMode.Polite }, twoLine = hint != null, info = true) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            when (c.status) {
                SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> CircularProgressIndicator(Modifier.size(22.dp), color = theme.muted, strokeWidth = 2.dp)
                SeerrHub.Status.CONNECTED -> Icon(JcIcons.CheckCircleFill, null, tint = JcTheme.SwitchOn, modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNAUTHORIZED -> Icon(JcIcons.KeyOff, null, tint = JcTheme.Warning, modifier = Modifier.size(24.dp))
                SeerrHub.Status.UNREACHABLE -> Icon(JcIcons.Warning, null, tint = JcTheme.Warning, modifier = Modifier.size(24.dp))
            }
        }
        RowText(title, hint, Modifier.weight(1f), emphasis = true)
    }
}
