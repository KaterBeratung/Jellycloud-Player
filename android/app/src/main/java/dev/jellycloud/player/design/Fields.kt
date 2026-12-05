package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

// Eingabefelder im Stil von Android (Material 3, Plan 8 M1): Formularfelder umrandet mit schwebender Beschriftung, das Suchfeld als gefuellte
// Kapsel wie die Suchleiste des Systems. Tastatur, Autofill, Zwischenablage und TalkBack sind die des Systemfelds.

/**
 * Formularfeld: umrandet, `label` steht im Feld und wandert beim Schreiben auf den Rand; `placeholder` erscheint im leeren Feld mit dem Fokus, wenn
 * er mehr sagt als die Beschriftung (etwa ein Beispiel). `invalid`: roter Rand, fuer TalkBack als Fehler gemeldet.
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
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                if (contentType != null) this.contentType = contentType
                if (invalid) error(invalidText)
            },
        enabled = enabled,
        label = { Text(label, maxLines = 1) },
        placeholder = if (placeholder != label) {
            { Text(placeholder, maxLines = 1) }
        } else null,
        leadingIcon = leadingIcon?.let { icon -> { Icon(icon, contentDescription = null) } },
        trailingIcon = trailing,
        isError = invalid,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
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
    val scheme = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        placeholder = { Text(placeholder, maxLines = 1) },
        leadingIcon = { Icon(JcIcons.Search, contentDescription = null, modifier = Modifier.size(24.dp)) },
        trailingIcon = trailing,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHigh, unfocusedContainerColor = scheme.surfaceContainerHigh,
            disabledContainerColor = scheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
        ),
    )
}

/** Ueberschrift ueber einem Feld oder einer Gruppe (Anmeldung, Seerr): klein, in der Akzentschrift wie die Abschnittstitel von Android. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = LocalTheme.current.accentFg,
        modifier = modifier.padding(start = 16.dp, bottom = 2.dp))
}

/** Fehlertext unter einem Formular, fuer TalkBack angesagt. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
}
