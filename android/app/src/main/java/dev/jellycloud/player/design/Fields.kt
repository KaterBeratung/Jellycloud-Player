package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Eingabefelder: die Felder von Android (Material 3) als gefuellte Kapseln, wie die Knoepfe darunter und die Felder unter Windows (bis 1.2.152 waren
// die Formularfelder die eckigen, leeren Rahmen des Systems). Tastatur, Autofill, Zwischenablage und TalkBack sind die des Systemfelds.

/**
 * Formularfeld: gefuellte Kapsel mit feinem Rand, mehrzeilig mit runden Ecken. `label` steht im Feld und rueckt beim Schreiben darin nach oben;
 * `placeholder` erscheint im leeren Feld mit dem Fokus, wenn er mehr sagt als die Beschriftung (etwa ein Beispiel). Mit dem Fokus ein Rand in der
 * Akzentfarbe; `invalid`: roter Rand, fuer TalkBack als Fehler gemeldet.
 */
@Composable
fun CapsuleField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String = placeholder,
    enabled: Boolean = true,
    invalid: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    /** Art des Inhalts fuer das Autofill des Systems (Passwortmanager). */
    contentType: androidx.compose.ui.autofill.ContentType? = null,
) {
    val invalidText = stringResource(R.string.invalid_input)
    val (shown, onShown) = withCaret(value, onValueChange)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (singleLine) CircleShape else RoundedCornerShape(24.dp)
    val edge = when {
        invalid -> MaterialTheme.colorScheme.error
        focused -> LocalTheme.current.accentFg
        else -> LocalTheme.current.line2
    }
    TextField(
        value = shown,
        onValueChange = onShown,
        modifier = modifier
            .fillMaxWidth()
            .endsPrimaryWait()
            .border(if (focused) 2.dp else 1.dp, edge, shape) // nur der Fokus ist dicker, auch unter mehreren fehlerhaften Feldern
            .semantics {
                if (contentType != null) this.contentType = contentType
                if (invalid) error(invalidText)
            },
        enabled = enabled,
        // Zu lang fuer eine Zeile (grosse Schrift): mit "…", sonst fehlte das letzte Wort ohne jedes Zeichen
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = if (placeholder != label) {
            { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        leadingIcon = leadingIcon?.let { icon -> { Icon(icon, contentDescription = null) } },
        trailingIcon = trailing,
        isError = invalid,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        shape = shape,
        colors = fieldColors(),
        interactionSource = interaction,
    )
}

/** Fuellung aller Felder, in jedem Zustand dieselbe und ohne die Linie darunter. */
@Composable
private fun fieldColors(): TextFieldColors {
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    return TextFieldDefaults.colors(
        focusedContainerColor = fill, unfocusedContainerColor = fill, disabledContainerColor = fill, errorContainerColor = fill,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
}

/** Suchfeld wie die Suchleiste von Android: gefuellte Kapsel, Lupe vorn, ohne Linie; `trailing` etwa der Loeschknopf. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String = placeholder,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val (shown, onShown) = withCaret(value, onValueChange)
    TextField(
        value = shown,
        onValueChange = onShown,
        modifier = modifier.fillMaxWidth().endsPrimaryWait().semantics { contentDescription = label },
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(JcIcons.Search, contentDescription = null, modifier = Modifier.size(24.dp)) },
        trailingIcon = trailing,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
        shape = CircleShape,
        colors = fieldColors(),
    )
}

/**
 * Text eines Felds mit der Einfuegemarke am Ende, solange der Nutzer sie nicht selbst versetzt: mit der Fernbedienung, ueber "Weiter" und nach dem Drehen
 * geht Loeschen und Weiterschreiben gleich los. Als blosser Text begann das Feld vor dem ersten Zeichen, bis 1.2.127 tat Loeschen dort nichts. Gemeldet
 * wird nur ein anderer Text.
 */
@Composable
private fun withCaret(text: String, onText: (String) -> Unit): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    var held by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // Zuletzt gemeldet: vor dem naechsten Bild koennen mehrere Eingaben kommen
    val last = remember(text) { arrayOf(text) }
    val shown = when {
        held.text == text -> held
        held.selection.end == held.text.length -> held.copy(text = text, selection = TextRange(text.length))
        else -> held.copy(text = text)
    }
    return shown to { next ->
        held = next
        if (next.text != last[0]) { last[0] = next.text; onText(next.text) }
    }
}

/** Ueberschrift ueber einem Feld oder einer Gruppe (Anmeldung, Seerr): klein, in der Akzentschrift wie die Abschnittstitel von Android. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = LocalTheme.current.accentFg,
        modifier = modifier.padding(start = 16.dp, bottom = 2.dp))
}

/** Fehlertext unter einem Formular, fuer TalkBack angesagt. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, textAlign = textAlign,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
}
