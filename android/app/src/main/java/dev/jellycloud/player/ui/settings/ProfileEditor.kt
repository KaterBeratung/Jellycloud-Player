package dev.jellycloud.player.ui.settings

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.ServerAddress
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.ui.shell.retained
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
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
    val form = retained("profileForm") { model.accounts.find(accountId)?.let(::ProfileForm) }
    if (form == null) {
        // Das Profil gibt es nicht mehr (die Seite kam nach einem Beenden der App zurueck): nichts zu bearbeiten
        LaunchedEffect(Unit) { onClose() }
        return
    }
    // Eine neue Adresse gibt dem Profil eine neue Kennung, und nach "Entfernen" gleitet die Seite noch hinaus: bis dahin steht der letzte Stand da
    val account = model.accounts.currentId(form.account.id).let { now -> saved.firstOrNull { it.id == now } } ?: form.account
    // Leitete seine Adresse um, waehrend die Seite offen ist, steht im Feld die neue
    LaunchedEffect(account, form.busy) { form.follow(account) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val isActive = active?.id == account.id
    val changed = form.differs(account)
    val save: () -> Unit = { if (changed && !form.busy) model.viewModelScope.launch { form.save(model, account) } }
    val uri = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false)
    // Wie ein Formular von Android: Felder auf der Seite, darunter der Knopf; Angaben, die sich nicht aendern lassen, als Gruppe
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.profile))
        CapsuleField(form.alias, { form.alias = it; form.done = false }, stringResource(R.string.profile_name_hint, account.userName), label = stringResource(R.string.profile_name),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next))
        CapsuleField(form.address, { form.address = it; form.edited(ProfileForm.Field.ADDRESS) }, stringResource(R.string.server_address), label = stringResource(R.string.internal_address),
            invalid = form.wrong == ProfileForm.Field.ADDRESS, keyboardOptions = uri)
        CapsuleField(form.alternate, { form.alternate = it; form.edited(ProfileForm.Field.ALTERNATE) }, stringResource(R.string.optional), label = stringResource(R.string.external_address),
            invalid = form.wrong == ProfileForm.Field.ALTERNATE, keyboardOptions = uri.copy(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
        form.error?.let { ErrorText(it) }
        PrimaryButton(if (form.done && !changed) stringResource(R.string.saved) else stringResource(R.string.save), save, enabled = changed && !form.busy, busy = form.busy)
        SectionNote(stringResource(R.string.profile_note))
        SettingsGroup {
            // Mit zweiter Adresse: welche das aktive Profil gerade benutzt
            val used = client?.baseUrl
            if (isActive && account.alternateUrl != null && used != null) {
                InfoRow(stringResource(R.string.connected_via), ServerAddress.display(used), middle = true) // lang: in der Mitte gekuerzt (115.9)
                RowDivider()
            }
            InfoRow("Server", account.serverName)
            RowDivider()
            InfoRow(stringResource(R.string.user), account.userName)
        }
        if (!isActive) SecondaryButton(stringResource(R.string.profile_switch), { model.switchAccount(account); onClose() }, fullWidth = true, icon = JcIcons.Swap)
        SecondaryButton(stringResource(R.string.profile_remove), { confirmRemove = true }, fullWidth = true, danger = true, icon = JcIcons.Trash)
        SectionNote(stringResource(R.string.profile_remove_note))
    }
    if (confirmRemove) ConfirmDialog(
        stringResource(R.string.profile_remove_q),
        if (isActive) stringResource(R.string.profile_remove_current) else stringResource(R.string.profile_remove_other, account.displayName),
        // Die Seite schliesst erst, wenn das Profil fort ist: sonst laege der Fokus der Fernbedienung in der Liste noch auf seiner Zeile und fiele mit ihr
        stringResource(R.string.remove), onConfirm = { model.removeAccount(account, onClose) }, onDismiss = { confirmRemove = false }, danger = true,
    )
}

/**
 * Die Eingaben des Editors. Sie leben mit der Seite (`retained`) und gespeichert wird im Bereich der App: Drehen und Verlassen der Seite unterbrechen
 * nichts. Bis 1.2.127 brach eine neue interne Adresse die Pruefung der externen ab, weil das Profil mit ihr eine neue Kennung bekommt und der Editor neu
 * begann: die externe stand wieder beim alten Wert, und ein zweiter Tipp entfernte sie.
 */
@Stable
private class ProfileForm(account: StoredAccount) {
    enum class Field { ADDRESS, ALTERNATE }

    /** Zuletzt gespeicherter Stand des Profils. */
    var account by mutableStateOf(account)
        private set
    var alias by mutableStateOf(account.alias.orEmpty())
    var address by mutableStateOf(account.url)
    var alternate by mutableStateOf(account.alternateUrl.orEmpty())
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Welches Feld der Fehler betrifft (rot umrandet, bis es sich aendert). */
    var wrong by mutableStateOf<Field?>(null)
        private set
    var done by mutableStateOf(false)

    fun edited(field: Field) {
        done = false
        if (wrong == field) wrong = null
    }

    fun differs(from: StoredAccount) =
        alias.trim() != from.alias.orEmpty() || address.trim() != from.url || alternate.trim() != from.alternateUrl.orEmpty()

    /** Das Profil hat von selbst andere Adressen bekommen (`AppModel.followRedirect`): Felder, die noch den alten Stand zeigen, gehen mit, Eingaben bleiben. */
    fun follow(now: StoredAccount) {
        if (busy) return
        if (address.trim() == account.url) address = now.url
        if (alternate.trim() == account.alternateUrl.orEmpty()) alternate = now.alternateUrl.orEmpty()
        account = now
    }

    suspend fun save(model: AppModel, from: StoredAccount) {
        busy = true; error = null; wrong = null; done = false
        account = from
        var field = Field.ADDRESS
        try {
            model.renameAccount(from, alias)
            val input = address.trim()
            if (input.isNotEmpty() && input != from.url) {
                account = model.changeServerAddress(from, input)
                address = account.url
            }
            // Danach die externe Adresse, wenn sie sich geaendert hat (eigene Pruefung: derselbe Server, das Profil ist dort angemeldet)
            if (alternate.trim() != account.alternateUrl.orEmpty()) {
                field = Field.ALTERNATE
                account = model.setAlternateAddress(account, alternate)
                alternate = account.alternateUrl.orEmpty()
            }
            done = true
        } catch (e: JellyfinError) {
            error = e.message
            wrong = field
        } finally {
            busy = false
        }
    }
}
