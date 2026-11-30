package dev.jellycloud.player.design

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

// Das Eingabefeld der App (Vorlage: CapsuleField in FieldStyles.swift): eine Kapsel aus Glas wie der zweite Knopf, gleich hoch wie die Knoepfe
// (mindestens 48, 13 oben und unten, 20 seitlich). Tastatur, Autofill, Zwischenablage und TalkBack bleiben die des Systemfelds.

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
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(percent = 50)
    val interaction = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        textStyle = JcType.body.copy(color = theme.text),
        cursorBrush = SolidColor(theme.accentFg),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        interactionSource = interaction,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .glass(shape)
            .border(1.5.dp, JcTheme.Danger.copy(alpha = if (invalid) 0.9f else 0f), shape)
            .alpha(if (enabled) 1f else 0.5f)
            .semantics {
                contentDescription = label
                if (contentType != null) this.contentType = contentType
                if (invalid) error("Eingabe fehlerhaft")
            },
        decorationBox = { inner ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (leadingIcon != null) Icon(leadingIcon, null, tint = theme.muted, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = JcType.body, color = theme.faint, maxLines = 1)
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

/** Ueberschrift ueber einem Feld oder einer Gruppe (Einstellungen, Anmeldung): klein, gedaempft. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = JcType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = LocalTheme.current.muted,
        modifier = modifier.padding(start = 20.dp, bottom = 2.dp))
}

/** Fehlertext unter einem Formular, fuer TalkBack angesagt. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = JcType.footnote, color = JcTheme.Danger, modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
}
