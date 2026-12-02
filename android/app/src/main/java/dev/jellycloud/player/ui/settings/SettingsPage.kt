package dev.jellycloud.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.BuildConfig
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page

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

/**
 * Gruppe von Zeilen wie in den Einstellungen von Android: Flaeche mit grossen runden Ecken, Zeilen durch schmale Fugen getrennt (`RowDivider`).
 * Fernseher: eine Liste einzelner Zeilen ohne Flaeche (wie die Einstellungen von Google TV); nichts beschneidet die vergroesserte Zeile im Fokus.
 */
@Composable
fun SettingsGroup(content: @Composable () -> Unit) {
    if (LocalLayout.current.isTV) Column(Modifier.fillMaxWidth(), content = { content() })
    else Column(Modifier.fillMaxWidth().clip(GroupShape).background(MaterialTheme.colorScheme.surfaceContainer), content = { content() })
}

private val GroupShape = RoundedCornerShape(24.dp)

/** Fuge zwischen zwei Zeilen einer Gruppe: 2 dp in der Farbe der Seite (Fernseher: nur Abstand). */
@Composable
fun RowDivider() {
    if (LocalLayout.current.isTV) Spacer(Modifier.height(2.dp))
    else Spacer(Modifier.fillMaxWidth().height(2.dp).background(LocalTheme.current.bg))
}

/** Eine Zeile der Einstellungen: Symbol oder Bild vorn, Titel und Untertitel; `danger` (Abmelden) in Rot. */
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
    val color = if (danger) MaterialTheme.colorScheme.error else null
    SettingsLine(if (onClick != null) Modifier.rowClick(onClick = onClick) else Modifier, twoLine = subtitle != null) {
        if (leading != null || icon != null) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            when {
                leading != null -> leading()
                icon != null -> Icon(icon, null, tint = LocalRowInk.current ?: color ?: theme.muted, modifier = Modifier.size(24.dp))
            }
        }
        RowText(title, subtitle, Modifier.weight(1f), titleColor = color)
        trailing?.invoke()
    }
}
