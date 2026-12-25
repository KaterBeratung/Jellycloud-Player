package dev.jellycloud.player.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Menues der App (Plan 8): auf Handy und Tablet das Menue von Material 3 am Knopf, auf dem Fernseher eine Glaskarte am Knopf wie bei Apple TV
// (`TvMenuCard`, Plan-Apple-B118 TV3; bis 1.2.77 die Tafel am rechten Rand). Die Seiten beschreiben nur die Eintraege; wie sie erscheinen, entscheidet
// das Geraet.

// Form wie die Menues der Windows-App und der Apple-App (W4, 1.2.59): stark gerundet, Eintraege eingerueckt mit konzentrischen Ecken, eine Stufe heller
// als die Seite, feiner heller Rand und weicher Schatten. Bis 1.2.58 Material-Vorgaben: 4 dp Ecken, fast so dunkel wie der Grund, Trennlinien und
// Markierung bis an den Rand
private val MENU_RADIUS = 28.dp
/** Einzug der Eintraege; die Hoehe gibt das Menue selbst vor (8 dp oben und unten). */
private val MENU_INSET = 8.dp
private val MENU_SHAPE = RoundedCornerShape(MENU_RADIUS)
private val ITEM_SHAPE = RoundedCornerShape(MENU_RADIUS - MENU_INSET)
/** Text der Eintraege ohne Symbol: Einzug plus Innenabstand von `DropdownMenuItem` (12 dp). */
private val TEXT_START = MENU_INSET + 12.dp

/**
 * Untermenues eines Menues ("Genre", "A–Z", Version, Ton ...): die Eintraege wechseln in derselben Karte. `sub`: das offene Untermenue, null im
 * Hauptmenue. `from`: aus welchem man zuletzt zurueckkam; sein Eintrag bekommt auf dem Fernseher den Fokus (`AppMenuItem(startFocus)`), wie bei den
 * Menues von tvOS.
 */
@Stable
class SubmenuState<T : Any> {
    var sub by mutableStateOf<T?>(null)
        private set
    var from by mutableStateOf<T?>(null)
        private set

    fun open(target: T) { sub = target }

    /** Zurueck ins Hauptmenue; false, wenn schon das Hauptmenue offen ist. */
    fun back(): Boolean {
        val open = sub ?: return false
        from = open
        sub = null
        return true
    }

    /** Das Menue geht neu auf: Hauptmenue, der Fokus wie beim ersten Oeffnen. */
    fun reset() {
        sub = null
        from = null
    }
}

/**
 * Ein Menue, im selben Behaelter wie sein Knopf (eine Box um beide). `title`: kleine Ueberschrift der Glaskarte auf dem Fernseher (am Knopf auf Handy
 * und Tablet ohne Ueberschrift, wie bei Android). `submenu`: das Menue hat Untermenues; auf dem Fernseher schliesst "Zurueck" der Fernbedienung dann
 * zuerst das Untermenue und erst danach das Menue (je Druck eine Ebene, Apple B145-J). Auf Handy und Tablet schliessen Zurueck und ein Tipp daneben
 * das ganze Menue, wie bei Android; ins Hauptmenue fuehrt dort der Eintrag "Zurueck".
 */
@Composable
fun AppMenu(
    expanded: Boolean, onDismiss: () -> Unit, title: String? = null, modifier: Modifier = Modifier, submenu: SubmenuState<*>? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalLayout.current.isTV) {
        // Ohne eigene Groesse: merkt sich nur, wo der Behaelter (der Knopf) steht
        val anchor = remember { TvMenuAnchor() }
        Spacer(Modifier.onPlaced { anchor.coordinates = it })
        if (expanded) {
            val at = remember { anchor.bounds() }
            TvMenuCard(title, at, onDismiss, onBack = { submenu?.back() == true }, content = content)
        }
    } else DropdownMenu(
        expanded, onDismiss, modifier,
        shape = MENU_SHAPE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, LocalTheme.current.line2),
        content = content,
    )
}

/**
 * Eintrag eines Menues: Symbol (oder `leading`, etwa ein Profilbild) vorn, Titel, auf Wunsch eine Angabe darunter; `checked` mit Haken (die aktuelle
 * Wahl), `next` mit Pfeil (der Eintrag zeigt ein Untermenue), `danger` (Entfernen, Abmelden) in Rot. `detailMiddle`: die Angabe ist eine Adresse und
 * kuerzt in der Mitte (Apple 115.9), sonst am Ende. `startFocus` (Fernseher): der Eintrag bekommt den Fokus, wenn die Eintraege erscheinen, etwa der
 * eines Untermenues, aus dem man zurueckkommt; auf Handy und Tablet ohne Wirkung.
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
    next: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    detailMiddle: Boolean = false,
    startFocus: Boolean = false,
) {
    if (LocalLayout.current.isTV) {
        TvPanelItem(text, onClick, icon, detail, checked, danger, enabled, leading, detailMiddle = detailMiddle, next = next, startFocus = startFocus)
        return
    }
    val theme = LocalTheme.current
    val error = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        // Markierung beim Druecken eingerueckt und gerundet wie in der Windows-App; TalkBack nennt die aktuelle Wahl "ausgewaehlt"
        modifier = Modifier.padding(horizontal = MENU_INSET).clip(ITEM_SHAPE).then(if (checked) Modifier.semantics { selected = true } else Modifier),
        text = {
            // Eigener Rand (bei Schrift 100 % bleibt der Eintrag 48 dp hoch): mit grosser Schrift fuellen Titel und Angabe die Mindesthoehe ganz, die
            // Angabe klebte sonst am naechsten Eintrag
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(text)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = theme.muted, maxLines = 1,
                    overflow = if (detailMiddle) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
            }
        },
        onClick = onClick,
        // Ohne eigene Farbe die des Menues (LocalContentColor); gesperrt blasser, zerstoererisch in Rot
        leadingIcon = when {
            leading != null -> leading
            // Das Feld so breit wie ein Profilbild (32): im Profilmenue steht der Text aller Zeilen untereinander
            icon != null -> { { Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { Icon(icon, null, modifier = Modifier.size(24.dp)) } } }
            else -> null
        },
        trailingIcon = when {
            checked -> { { Icon(JcIcons.Check, null, modifier = Modifier.size(20.dp)) } }
            next -> { { Icon(JcIcons.ChevronRight, null, tint = theme.muted, modifier = Modifier.size(20.dp)) } }
            else -> null
        },
        enabled = enabled,
        colors = if (danger) MenuDefaults.itemColors(textColor = error, leadingIconColor = error) else MenuDefaults.itemColors(),
    )
}

/** Trennt Gruppen von Eintraegen. */
@Composable
fun AppMenuDivider() {
    // Fernseher: feine Linie wie in der Profilkarte von Apple TV (2 pt, 22 pt eingerueckt)
    if (LocalLayout.current.isTV) HorizontalDivider(Modifier.padding(horizontal = 11.dp, vertical = 4.dp), thickness = 1.dp, color = LocalTheme.current.line)
    // Wie `.menu-sep` der Windows-App: nicht bis an den Rand
    else HorizontalDivider(modifier = Modifier.padding(horizontal = TEXT_START, vertical = 6.dp))
}

/** Ueberschrift eines Untermenues (unter "Zurueck"), fuer die Bedienungshilfen eine Ueberschrift. */
@Composable
fun AppMenuHeading(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = LocalTheme.current.muted,
        // Links buendig mit dem Text der Eintraege ohne Symbol (Fernseher: Rand der Zeilen der Glaskarte)
        modifier = Modifier.padding(horizontal = if (LocalLayout.current.isTV) 11.dp else TEXT_START, vertical = 6.dp).semantics { heading() })
}

/** Erlaeuternde Zeile ohne Aktion (etwa wer eine Anfrage gestellt hat). */
@Composable
fun AppMenuNote(text: String) {
    val tv = LocalLayout.current.isTV
    Text(text, style = if (tv) MaterialTheme.typography.bodyMedium else JcType.footnote, color = LocalTheme.current.muted,
        // Handy: buendig mit dem Text der Eintraege (bis 1.2.58 4 dp daneben); Fernseher: Rand der Zeilen der Glaskarte
        modifier = Modifier.padding(horizontal = if (tv) 11.dp else TEXT_START, vertical = 4.dp))
}
