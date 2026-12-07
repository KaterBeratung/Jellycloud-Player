package dev.jellycloud.player.ui.settings

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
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
    SettingsScaffold(stringResource(R.string.settings)) {
        SettingsGroup { AccountHeader { nav.push(Page.SettingsAccount) } }
        SettingsGroup {
            CategoryRow("Player", stringResource(R.string.settings_player_detail), JcIcons.Play, Color(0xff0a84ff)) { nav.push(Page.SettingsPlayer) }
            RowDivider()
            CategoryRow(stringResource(R.string.appearance), stringResource(R.string.settings_appearance_detail), JcIcons.Palette, Color(0xffbf5af2), ThemeName.stored(prefs.theme).title) {
                nav.push(Page.SettingsAppearance)
            }
            RowDivider()
            CategoryRow(stringResource(R.string.home_page), stringResource(R.string.settings_home_detail), JcIcons.Home, Color(0xffff9f0a), if (prefs.homeHero) stringResource(R.string.banner_on) else stringResource(R.string.banner_off)) {
                nav.push(Page.HomeRowsEditor)
            }
            RowDivider()
            // Mediatheken (Apple Build 115.4, Symbol und Farbe wie dort: Stapel, gruen)
            CategoryRow(stringResource(R.string.libraries), stringResource(R.string.settings_libraries_detail), JcIcons.Layers, Color(0xff30d158),
                stringResource(if (prefs.libraryFilters(active?.id).remember == true) R.string.on else R.string.off)) { nav.push(Page.SettingsLibraries) }
        }
        SettingsGroup {
            val seerrValue = when {
                active?.seerr == null -> stringResource(R.string.not_connected)
                connection.status == SeerrHub.Status.CONNECTED -> stringResource(R.string.connected)
                connection.status == SeerrHub.Status.UNAUTHORIZED -> stringResource(R.string.expired)
                connection.status == SeerrHub.Status.UNREACHABLE -> stringResource(R.string.unreachable)
                else -> stringResource(R.string.checking)
            }
            CategoryRow("Seerr", stringResource(R.string.settings_seerr_detail), JcIcons.Tray, Color(0xff30b0c7), seerrValue) { nav.push(Page.SeerrSettings) }
            RowDivider()
            // Ohne Seerr ohne Wert (Apple 115.10: dort stehen dann nur die Neuerungen der App, es gibt nichts ein- oder auszuschalten)
            CategoryRow(stringResource(R.string.notifications), stringResource(R.string.settings_notifications_detail), JcIcons.Bell, Color(0xffff453a),
                if (!notices.active) null else if (notices.preferences.enabled) stringResource(R.string.on) else stringResource(R.string.off)) { nav.push(Page.NotificationSettings) }
            if (admin) {
                RowDivider()
                CategoryRow("Admin", stringResource(R.string.settings_admin_detail), JcIcons.Shield, Color(0xff5e5ce6)) { nav.push(Page.SettingsAdmin) }
            }
            RowDivider()
            CategoryRow("Info", stringResource(R.string.settings_info_detail), JcIcons.Info, Color(0xff8e8e93), BuildConfig.VERSION_NAME) { nav.push(Page.SettingsInfo) }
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
    /** Die Unterzeile nennt eine Adresse: eine Zeile, zu lang in der Mitte gekuerzt (`RowText`). */
    subtitleMiddle: Boolean = false,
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
        RowText(title, subtitle, Modifier.weight(1f), titleColor = color, summaryMiddle = subtitleMiddle)
        trailing?.invoke()
    }
}
