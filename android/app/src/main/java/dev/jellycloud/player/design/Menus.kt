package dev.jellycloud.player.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

// Menues der App (Plan 8): auf Handy und Tablet das Menue von Material 3 am Knopf, auf dem Fernseher die Tafel am rechten Rand (`TvPanel`). Die Seiten
// beschreiben nur die Eintraege; wie sie erscheinen, entscheidet das Geraet.

/** Ein Menue. `title`: Ueberschrift der Tafel auf dem Fernseher (am Knopf ohne Ueberschrift, wie bei Android). */
@Composable
fun AppMenu(expanded: Boolean, onDismiss: () -> Unit, title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalLayout.current.isTV) {
        if (expanded) TvPanel(title, onDismiss, content)
    } else DropdownMenu(expanded, onDismiss, modifier, content = content)
}

/**
 * Eintrag eines Menues: Symbol (oder `leading`, etwa ein Profilbild) vorn, Titel, auf Wunsch eine Angabe darunter; `checked` mit Haken (die aktuelle
 * Wahl), `danger` (Entfernen, Abmelden) in Rot.
 */
@Composable
fun AppMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    detail: String? = null,
    checked: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    if (LocalLayout.current.isTV) {
        TvPanelItem(text, onClick, icon, detail, checked, danger, enabled, leading)
        return
    }
    val theme = LocalTheme.current
    val error = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        text = {
            Column {
                Text(text)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = theme.muted, maxLines = 1)
            }
        },
        onClick = onClick,
        // Ohne eigene Farbe die des Menues (LocalContentColor); gesperrt blasser, zerstoererisch in Rot
        leadingIcon = when {
            leading != null -> leading
            icon != null -> { { Icon(icon, null, modifier = Modifier.size(24.dp)) } }
            else -> null
        },
        trailingIcon = if (checked) { { Icon(JcIcons.Check, null, modifier = Modifier.size(20.dp)) } } else null,
        enabled = enabled,
        colors = if (danger) MenuDefaults.itemColors(textColor = error, leadingIconColor = error) else MenuDefaults.itemColors(),
    )
}

/** Trennt Gruppen von Eintraegen. */
@Composable
fun AppMenuDivider() {
    if (LocalLayout.current.isTV) Spacer(Modifier.height(12.dp))
    else HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
}

/** Erlaeuternde Zeile ohne Aktion (etwa wer eine Anfrage gestellt hat). */
@Composable
fun AppMenuNote(text: String) {
    val tv = LocalLayout.current.isTV
    Text(text, style = if (tv) MaterialTheme.typography.bodyMedium else JcType.footnote, color = LocalTheme.current.muted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}
