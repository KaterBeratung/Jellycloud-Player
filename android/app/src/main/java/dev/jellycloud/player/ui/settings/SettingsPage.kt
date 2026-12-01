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
import androidx.compose.ui.graphics.Color
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.design.ThemeName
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

// Einstellungen (Vorlage: SettingsView.swift der Apple-App). Auf Android eine Seite im Stapel des Reiters statt eines Blatts; die Rubriken stehen in
// SettingsPages.kt, die Bausteine in SettingsComponents.kt.

/**
 * Erste Seite (wie SettingsView der Apple-App): oben das Konto, darunter Rubriken mit Symbol, Kurzbeschreibung und Wert; jede oeffnet eine eigene,
 * kurze Seite. Admin nur fuer Administratoren des Jellyfin-Servers.
 */
@Composable
fun SettingsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val prefs by model.prefs.collectAsState()
    val active by model.account.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val notices by model.notifications.state.collectAsState()
    val admin by model.serverAdmin.collectAsState()
    SettingsScaffold("Einstellungen") {
        SettingsGroup { AccountHeader { nav.push(Page.SettingsAccount) } }
        SettingsGroup {
            CategoryRow("Player", "Bild, Ton, Sprache und Untertitel", JcIcons.Play, Color(0xff0a84ff)) { nav.push(Page.SettingsPlayer) }
            RowDivider()
            CategoryRow("Erscheinungsbild", "Design, Akzentfarbe und Ambient Glow", JcIcons.Palette, Color(0xffbf5af2), ThemeName.stored(prefs.theme).title) {
                nav.push(Page.SettingsAppearance)
            }
            RowDivider()
            CategoryRow("Startseite", "Banner, Reihen und Top 10", JcIcons.Home, Color(0xffff9f0a), if (prefs.homeHero) "Banner an" else "Banner aus") {
                nav.push(Page.HomeRowsEditor)
            }
        }
        SettingsGroup {
            val seerrValue = when {
                active?.seerr == null -> "Nicht verbunden"
                connection.status == SeerrHub.Status.CONNECTED -> "Verbunden"
                connection.status == SeerrHub.Status.UNAUTHORIZED -> "Abgelaufen"
                connection.status == SeerrHub.Status.UNREACHABLE -> "Nicht erreichbar"
                else -> "Prüft …"
            }
            CategoryRow("Seerr", "Anfragen und Filme im Trend", JcIcons.Tray, Color(0xff30b0c7), seerrValue) { nav.push(Page.SeerrSettings) }
            RowDivider()
            CategoryRow("Mitteilungen", "Zu deinen Anfragen bei Seerr", JcIcons.Bell, Color(0xffff453a),
                if (!notices.active) "Nicht verfügbar" else if (notices.preferences.enabled) "An" else "Aus") { nav.push(Page.NotificationSettings) }
            if (admin) {
                RowDivider()
                CategoryRow("Admin", "Diagnose und Verbindung", JcIcons.Shield, Color(0xff5e5ce6)) { nav.push(Page.SettingsAdmin) }
            }
            RowDivider()
            CategoryRow("Info", "Version, Gerät und Protokoll", JcIcons.Info, Color(0xff8e8e93), BuildConfig.VERSION_NAME) { nav.push(Page.SettingsInfo) }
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
            .then(if (onClick != null) Modifier.pressFeedback(interaction, Motion_WIDE, focusShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(interaction, null, role = Role.Button, onClick = onClick) else Modifier)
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
