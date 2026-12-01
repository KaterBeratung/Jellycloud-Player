package dev.jellycloud.player.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.BuildConfig
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.shell.Avatar
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SubpageHeader

// Einstellungen (Vorlage: SettingsView.swift der Apple-App). Auf Android eine Seite im Stapel des Reiters statt eines Blatts. K4: Profile,
// Quick Connect, Info; die uebrigen Bereiche (Wiedergabe, Untertitel, Darstellung, Startseite, Seerr, Verwaltung) kommen mit K15.

@Composable
fun SettingsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val saved by model.savedAccounts.collectAsState()
    val active by model.account.collectAsState()
    Column(Modifier.fillMaxSize()) {
        SubpageHeader("Einstellungen", { nav.pop() })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FieldLabel("PROFILE")
                SettingsGroup {
                    saved.forEachIndexed { i, a ->
                        if (i > 0) RowDivider()
                        SettingsRow(a.displayName, subtitle = a.serverName + (if (a.id == active?.id) " · aktiv" else ""), leading = { Avatar(a, 34.dp) }) {
                            nav.push(Page.ProfileEdit(a.id))
                        }
                    }
                    RowDivider()
                    SettingsRow("Profil hinzufügen", icon = JcIcons.Plus) { model.beginAddAccount() }
                }
                Text("Höchstens vier Profile auf diesem Gerät, über alle Server zusammen.", style = JcType.footnote, color = theme.muted,
                    modifier = Modifier.padding(horizontal = 6.dp))
                FieldLabel("DIENSTE")
                SettingsGroup {
                    val connection by model.seerr.connection.collectAsState()
                    val subtitle = when {
                        active?.seerr == null -> "Filme und Serien anfragen"
                        connection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED -> "Verbunden"
                        connection.status == dev.jellycloud.player.app.SeerrHub.Status.UNAUTHORIZED -> "Anmeldung abgelaufen"
                        connection.status == dev.jellycloud.player.app.SeerrHub.Status.UNREACHABLE -> "Nicht erreichbar"
                        else -> "Wird geprüft …"
                    }
                    SettingsRow("Seerr", subtitle = subtitle, icon = JcIcons.Tray) { nav.push(Page.SeerrSettings) }
                    RowDivider()
                    val notices by model.notifications.state.collectAsState()
                    SettingsRow("Mitteilungen", subtitle = when {
                        !notices.active -> "Zu deinen Anfragen bei Seerr"
                        !notices.preferences.enabled -> "Aus"
                        notices.preferences.system -> "In der App und als Mitteilung des Systems"
                        else -> "In der App"
                    }, icon = JcIcons.Bell) { nav.push(Page.NotificationSettings) }
                }
                FieldLabel("STARTSEITE")
                SettingsGroup {
                    SettingsRow("Startseite anpassen", subtitle = "Banner, Reihen ein- und ausblenden, Reihenfolge", icon = JcIcons.Home) {
                        nav.push(Page.HomeRowsEditor)
                    }
                }
                FieldLabel("GERÄTE")
                SettingsGroup {
                    SettingsRow("Quick Connect", subtitle = "Ein anderes Gerät mit diesem Profil anmelden", icon = JcIcons.QuickConnect) {
                        nav.push(Page.QuickConnectAuthorize)
                    }
                }
                FieldLabel("INFO")
                SettingsGroup {
                    SettingsRow("Jellycloud Next", subtitle = "Version ${BuildConfig.VERSION_NAME}", icon = JcIcons.Info, onClick = null)
                }
                SettingsGroup {
                    SettingsRow("Abmelden", icon = JcIcons.Logout, danger = true) { model.signOut() }
                }
                BottomBarSpace()
            }
        }
    }
}

/** Gruppe von Zeilen auf einer Flaeche (wie die Abschnitte einer Liste). */
@Composable
fun SettingsGroup(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().contentCard(), content = { content() })
}

@Composable
fun RowDivider() = HorizontalDivider(color = LocalTheme.current.line, modifier = Modifier.padding(start = 56.dp))

/** Eine Zeile der Einstellungen: Symbol oder Bild, Titel, Untertitel, Pfeil, wenn sie weiterfuehrt. */
@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    danger: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)?,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.pressFeedback(interaction, Motion_WIDE).clickable(interaction, null, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            when {
                leading != null -> leading()
                icon != null -> Icon(icon, null, tint = if (danger) JcTheme.Danger else theme.muted, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = JcType.body.copy(fontWeight = FontWeight.Medium), color = if (danger) JcTheme.Danger else theme.text)
            if (subtitle != null) Text(subtitle, style = JcType.footnote, color = theme.muted)
        }
        when {
            trailing != null -> trailing()
            onClick != null && !danger -> Icon(JcIcons.ChevronRight, null, tint = theme.faint, modifier = Modifier.size(18.dp))
        }
    }
}

private const val Motion_WIDE = 0.98f
