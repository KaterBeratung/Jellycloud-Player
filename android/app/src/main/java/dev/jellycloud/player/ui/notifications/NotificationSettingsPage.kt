package dev.jellycloud.player.ui.notifications

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SystemNotifications.Permission
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.Notifications.Kind
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.ui.settings.RowDivider
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsRow
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader

// Einstellungen der Mitteilungen, je Profil und Seerr-Server (Vorlage: NotificationSettingsSection und SystemNotificationRows der Apple-App): an oder
// aus (aus: kein Abgleich, kein Punkt; die Liste bleibt), Mitteilungen des Systems, die Arten einzeln; "Neue Anfragen" nur fuer Konten, die alle
// Anfragen sehen. Ohne Seerr nur der Hinweis.

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Erlaubnis des Systems fuer Mitteilungen: der Stand (bei jeder Rueckkehr auf die Seite neu gelesen, etwa aus den Einstellungen des Systems) und das
 * Anfragen. Gefragt wird erst, wenn der Nutzer die Mitteilungen des Systems einschaltet, nie beim Start; ab Android 13.
 */
private class SystemPermission(val state: Permission, val ask: (onResult: (Permission) -> Unit) -> Unit)

@Composable
private fun rememberSystemPermission(model: AppModel): SystemPermission {
    val activity = LocalContext.current.findActivity()
    var state by remember { mutableStateOf(model.systemNotifications.permission(activity)) }
    var pending by remember { mutableStateOf<((Permission) -> Unit)?>(null) }
    LifecycleResumeEffect(Unit) {
        state = model.systemNotifications.permission(activity)
        onPauseOrDispose {}
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        state = model.systemNotifications.permission(activity)
        pending?.invoke(state)
        pending = null
    }
    return SystemPermission(state) { onResult ->
        if (state != Permission.PROMPT || Build.VERSION.SDK_INT < 33) { onResult(state); return@SystemPermission }
        model.systemNotifications.markAsked()
        pending = onResult
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
fun NotificationSettingsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val context = LocalContext.current
    val state by model.notifications.state.collectAsState()
    val user by model.seerr.user.collectAsState()
    val permission = rememberSystemPermission(model)
    val prefs = state.preferences

    @Composable
    fun toggle(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
        dev.jellycloud.player.ui.settings.ToggleRow(title, checked, onChange, detail = detail)

    @Composable
    fun note(text: String) = dev.jellycloud.player.ui.settings.SectionNote(text)

    Column(Modifier.fillMaxSize()) {
        SubpageHeader(stringResource(R.string.notifications), { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad)) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!state.active) {
                    // Ohne Seerr gibt es die Neuerungen der App (Apple 115.10); Mitteilungen zu Anfragen kommen mit Seerr dazu
                    SettingsGroup {
                        SettingsRow(stringResource(R.string.seerr_connect), icon = JcIcons.Tray) {
                            nav.push(dev.jellycloud.player.ui.shell.Page.SeerrSettings)
                        }
                    }
                    note(stringResource(R.string.notif_need_seerr))
                    BottomBarSpace()
                    return@Column
                }
                SettingsGroup {
                    toggle(stringResource(R.string.notifications), stringResource(R.string.notif_enabled_detail), prefs.enabled) { on ->
                        model.notifications.setPreferences(prefs.copy(enabled = on))
                    }
                }
                // Was "Aus" bedeutet und wofuer die Einstellung gilt ("Trennen" nimmt Mitteilungen und Einstellungen mit)
                note((if (prefs.enabled) "" else stringResource(R.string.notif_off_note) + " ") + stringResource(R.string.notif_scope_note))

                if (prefs.enabled) {
                    // Der Schalter ist der Wunsch fuer dieses Profil, die Erlaubnis gilt fuer das Geraet: "Ein" nur, wenn beides stimmt. Nimmt der Nutzer
                    // der App die Erlaubnis, bleibt der Wunsch gemerkt; gibt er sie wieder, kommen die Mitteilungen ohne weiteren Schritt zurueck
                    val denied = permission.state == Permission.DENIED
                    dev.jellycloud.player.ui.settings.SectionTitle(stringResource(R.string.notif_system))
                    SettingsGroup {
                        toggle(stringResource(R.string.notif_system), stringResource(R.string.notif_system_detail),
                            prefs.system && permission.state == Permission.GRANTED) { on ->
                            if (on != prefs.system) model.notifications.setPreferences(prefs.copy(system = on))
                            if (on) permission.ask {}
                        }
                        if (denied) {
                            RowDivider()
                            SettingsRow(stringResource(R.string.open_system_settings), icon = JcIcons.External) {
                                runCatching { context.startActivity(model.systemNotifications.settingsIntent()) }
                            }
                        }
                    }
                    note((if (denied) stringResource(R.string.notif_denied_note) + " " else "") + stringResource(R.string.notif_system_note))

                    dev.jellycloud.player.ui.settings.SectionTitle(stringResource(R.string.notif_when))
                    SettingsGroup {
                        toggle(stringResource(R.string.notif_available), stringResource(R.string.notif_available_detail), Kind.AVAILABLE in prefs.kinds) { model.notifications.setKind(Kind.AVAILABLE, it) }
                        RowDivider()
                        toggle(stringResource(R.string.notif_partial), null, Kind.PARTIALLY_AVAILABLE in prefs.kinds) { model.notifications.setKind(Kind.PARTIALLY_AVAILABLE, it) }
                        RowDivider()
                        toggle(stringResource(R.string.notif_approved), null, Kind.APPROVED in prefs.kinds) { model.notifications.setKind(Kind.APPROVED, it) }
                        RowDivider()
                        toggle(stringResource(R.string.notif_declined), null, Kind.DECLINED in prefs.kinds) { model.notifications.setKind(Kind.DECLINED, it) }
                        RowDivider()
                        toggle(stringResource(R.string.notif_failed), null, Kind.FAILED in prefs.kinds) { model.notifications.setKind(Kind.FAILED, it) }
                        // Nur fuer Konten, die bei Seerr alle Anfragen sehen: sonst gibt es diese Nachricht nicht
                        if (SeerrState.canViewAllRequests(user?.permissions)) {
                            RowDivider()
                            toggle(stringResource(R.string.notif_new_requests), stringResource(R.string.notif_new_requests_detail), Kind.NEW_REQUEST in prefs.kinds) { model.notifications.setKind(Kind.NEW_REQUEST, it) }
                        }
                    }
                }
                BottomBarSpace()
            }
        }
    }
}

/**
 * Nach dem Verbinden von Seerr einmal fragen, ob die Mitteilungen des Systems an sein sollen (SystemNotificationOffer der Apple-App, Build 94): nur wenn
 * sie fuer dieses Profil aus sind, noch nie gefragt wurde und Android sie nicht verweigert. "Aktivieren" schaltet denselben Schalter wie Einstellungen ›
 * Mitteilungen; fragt Android dann nach der Erlaubnis und der Nutzer lehnt ab, steht er wieder auf aus. `armed`: eben verbunden; `done` danach.
 */
@Composable
fun SystemNotificationOffer(armed: Boolean, done: () -> Unit) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val state by model.notifications.state.collectAsState()
    val permission = rememberSystemPermission(model)
    var showing by remember { mutableStateOf(false) }

    // Die Mitteilungen gehoeren erst zum neuen Seerr, wenn das Profil es gemerkt hat: so lange wartet die Frage
    LaunchedEffect(armed, state.active) {
        if (!armed || !state.active) return@LaunchedEffect
        done()
        if (Notifications.offers(state.preferences.system, state.offered, permission.state == Permission.DENIED)) {
            model.notifications.markOffered()
            showing = true
        }
    }

    if (showing) AlertDialog(
        onDismissRequest = { showing = false },
        title = { Text(stringResource(R.string.notif_offer_title)) },
        text = { Text(stringResource(R.string.notif_offer_text)) },
        confirmButton = {
            TextButton(stringResource(R.string.notif_turn_on), {
                showing = false
                val p = model.notifications.preferences
                model.notifications.setPreferences(p.copy(enabled = true, system = true))
                permission.ask { after ->
                    if (after != Permission.GRANTED) model.notifications.setPreferences(model.notifications.preferences.copy(system = false))
                }
            })
        },
        dismissButton = { TextButton(stringResource(R.string.not_now), { showing = false }) },
    )
}
