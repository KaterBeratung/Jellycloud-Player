package dev.jellycloud.player.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.ServerAddress
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.contentCard
import kotlinx.coroutines.launch

/**
 * Ein Profil bearbeiten: eigener Name, interne Adresse, externe Adresse (zweite Adresse desselben Servers, optional; `ServerAddresses`), wechseln,
 * entfernen (Vorlage: ProfileEditor.swift der Apple-App, Build 113). "Verbunden über" steht beim aktiven Profil mit zweiter Adresse.
 */
@Composable
fun ProfileEditor(model: AppModel, accountId: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val saved by model.savedAccounts.collectAsState()
    val active by model.account.collectAsState()
    val client by model.client.collectAsState()
    var id by rememberSaveable { mutableStateOf(accountId) }
    val account = saved.firstOrNull { it.id == id } ?: return
    var alias by rememberSaveable(id) { mutableStateOf(account.alias.orEmpty()) }
    var address by rememberSaveable(id) { mutableStateOf(account.url) }
    var alternate by rememberSaveable(id) { mutableStateOf(account.alternateUrl.orEmpty()) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    /** Welches Feld der Fehler betrifft: "address" oder "alternate" (rot umrandet, bis es sich aendert). */
    var errorField by rememberSaveable { mutableStateOf<String?>(null) }
    var done by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isActive = active?.id == account.id
    val changed = alias.trim() != account.alias.orEmpty() || address.trim() != account.url || alternate.trim() != account.alternateUrl.orEmpty()
    val save: () -> Unit = {
        if (changed && !busy) scope.launch {
            busy = true; error = null; errorField = null; done = false
            var second = false // der Fehler gehoert zur externen Adresse
            try {
                model.renameAccount(account, alias)
                val input = address.trim()
                if (input.isNotEmpty() && input != account.url) {
                    val updated = model.changeServerAddress(account, input)
                    id = updated.id
                    address = updated.url
                }
                // Danach die externe Adresse, wenn sie sich geaendert hat (eigene Pruefung: derselbe Server, das Profil ist dort angemeldet)
                val now = model.savedAccounts.value.firstOrNull { it.id == id }
                if (now != null && alternate.trim() != now.alternateUrl.orEmpty()) {
                    second = true
                    alternate = model.setAlternateAddress(now, alternate).alternateUrl.orEmpty()
                }
                done = true
            } catch (e: JellyfinError) {
                error = e.message
                errorField = if (second) "alternate" else "address"
            } finally {
                busy = false
            }
        }
    }
    val uri = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false)
    // Wie ein Formular von Android: Felder auf der Seite, darunter der Knopf; Angaben, die sich nicht aendern lassen, als Gruppe
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Profil")
        CapsuleField(alias, { alias = it; done = false }, "Name (leer: ${account.userName})", label = "Name des Profils",
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next))
        CapsuleField(address, { address = it; done = false; if (errorField == "address") errorField = null }, "Serveradresse", label = "Interne Adresse",
            invalid = errorField == "address", keyboardOptions = uri)
        CapsuleField(alternate, { alternate = it; done = false; if (errorField == "alternate") errorField = null }, "Optional", label = "Externe Adresse",
            invalid = errorField == "alternate", keyboardOptions = uri.copy(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
        error?.let { ErrorText(it) }
        PrimaryButton(if (done && !changed) "Gespeichert" else "Speichern", save, enabled = changed && !busy, busy = busy)
        SectionNote("Der Name gilt nur auf diesem Gerät. Bei einer neuen Adresse prüft die App, ob dort derselbe Server antwortet. Die interne Adresse (zu Hause) hat Vorrang; ist sie nicht erreichbar, wechselt die App selbst zur externen.")
        SettingsGroup {
            // Mit zweiter Adresse: welche das aktive Profil gerade benutzt
            val used = client?.baseUrl
            if (isActive && account.alternateUrl != null && used != null) {
                InfoRow("Verbunden über", ServerAddress.display(used))
                RowDivider()
            }
            InfoRow("Server", account.serverName)
            RowDivider()
            InfoRow("Benutzer", account.userName)
        }
        if (!isActive) SecondaryButton("Zu diesem Profil wechseln", { model.switchAccount(account); onClose() }, fullWidth = true, icon = JcIcons.Swap)
        SecondaryButton("Profil entfernen", { confirmRemove = true }, fullWidth = true, danger = true, icon = JcIcons.Trash)
        SectionNote("Entfernen löscht das Profil von diesem Gerät und meldet es auf dem Server ab. Dein Konto auf dem Server bleibt bestehen.")
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Profil entfernen?") },
            text = {
                Text(if (isActive) "Das ist dein aktuelles Profil: die App meldet es ab und wechselt zum nächsten Profil (sonst erscheint die Anmeldung)."
                else "Das Profil „${account.displayName}“ wird von diesem Gerät entfernt und auf dem Server abgemeldet.")
            },
            confirmButton = { TextButton("Entfernen", { confirmRemove = false; model.removeAccount(account); onClose() }, color = JcTheme.Danger) },
            dismissButton = { TextButton("Abbrechen", { confirmRemove = false }) },
        )
    }
}
