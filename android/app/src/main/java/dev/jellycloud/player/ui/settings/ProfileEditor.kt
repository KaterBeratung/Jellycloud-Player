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

/** Ein Profil bearbeiten: eigener Name, Serveradresse, wechseln, entfernen (Vorlage: ProfileEditor.swift der Apple-App). */
@Composable
fun ProfileEditor(model: AppModel, accountId: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val saved by model.savedAccounts.collectAsState()
    val active by model.account.collectAsState()
    var id by rememberSaveable { mutableStateOf(accountId) }
    val account = saved.firstOrNull { it.id == id } ?: return
    var alias by rememberSaveable(id) { mutableStateOf(account.alias.orEmpty()) }
    var address by rememberSaveable(id) { mutableStateOf(account.url) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var done by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isActive = active?.id == account.id
    val changed = alias.trim() != account.alias.orEmpty() || address.trim() != account.url
    val save: () -> Unit = {
        if (changed && !busy) scope.launch {
            busy = true; error = null; done = false
            try {
                model.renameAccount(account, alias)
                val input = address.trim()
                if (input.isNotEmpty() && input != account.url) {
                    val updated = model.changeServerAddress(account, input)
                    id = updated.id
                    address = updated.url
                }
                done = true
            } catch (e: JellyfinError) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FieldLabel("PROFIL")
        Column(Modifier.fillMaxWidth().contentCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CapsuleField(alias, { alias = it; done = false }, "Name (leer: ${account.userName})", label = "Name des Profils",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next))
            CapsuleField(address, { address = it; done = false }, "Serveradresse", label = "Serveradresse",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { save() }))
            ReadOnly("Server", account.serverName)
            ReadOnly("Benutzer", account.userName)
            error?.let { ErrorText(it) }
            PrimaryButton(if (done && !changed) "Gespeichert" else "Speichern", save, enabled = changed && !busy, busy = busy, glow = false)
        }
        Text("Der Name gilt nur auf diesem Gerät. Bei einer neuen Serveradresse prüft die App, ob dort derselbe Server antwortet und das Profil angemeldet bleibt.",
            style = JcType.footnote, color = theme.muted, modifier = Modifier.padding(horizontal = 6.dp))
        Column(Modifier.fillMaxWidth().contentCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!isActive) SecondaryButton("Zu diesem Profil wechseln", { model.switchAccount(account); onClose() }, fullWidth = true, icon = JcIcons.Swap)
            SecondaryButton("Profil entfernen", { confirmRemove = true }, fullWidth = true, danger = true, icon = JcIcons.Trash)
        }
        Text("Entfernen löscht das Profil von diesem Gerät und meldet es auf dem Server ab. Dein Konto auf dem Server bleibt bestehen.",
            style = JcType.footnote, color = theme.muted, modifier = Modifier.padding(horizontal = 6.dp))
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
            containerColor = theme.surface2, titleContentColor = theme.text, textContentColor = theme.muted,
        )
    }
}

@Composable
private fun ReadOnly(label: String, value: String) {
    val theme = LocalTheme.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = JcType.body, color = theme.muted, modifier = Modifier.weight(1f))
        Text(value, style = JcType.body.copy(fontWeight = FontWeight.Medium), color = theme.text, maxLines = 1)
    }
}
