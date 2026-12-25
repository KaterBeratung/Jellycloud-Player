package dev.jellycloud.player.design

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.jellycloud.player.R

// Rueckfrage und Hinweis, je eine Umsetzung fuer alle Geraete: Handy und Tablet mit dem Dialog von Material 3, der Fernseher mit der Glaskarte in der
// Mitte (`TvDialogCard`, wie "Problem melden"). Bis 1.2.127 baute jede Seite ihren eigenen, und auf dem Fernseher erschien der des Handys.

/**
 * Rueckfrage vor einer Aktion: `confirm` nennt sie ("Abmelden"), `danger` zeigt sie in Rot (Entfernen, Loeschen). Fernseher: der Fokus beginnt dann auf
 * "Abbrechen" (ein zweiter schneller Druck auf Auswaehlen entfernt nichts), sonst auf der Aktion.
 */
@Composable
fun ConfirmDialog(
    title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
    danger: Boolean = false, dismiss: String = stringResource(R.string.cancel),
) {
    val accept = { onDismiss(); onConfirm() }
    if (LocalLayout.current.isTV) {
        TvDialogCard(title, null, onDismiss, actions = {
            val first = Modifier.weight(1f).panelFocus()
            val other = Modifier.weight(1f)
            SecondaryButton(confirm, accept, if (danger) other else first, fullWidth = true, danger = danger)
            SecondaryButton(dismiss, onDismiss, if (danger) first else other, fullWidth = true)
        }) { Text(text, style = TvDialogNote, color = LocalTheme.current.text) }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(confirm, accept, color = if (danger) JcTheme.Danger else null) },
        dismissButton = { TextButton(dismiss, onDismiss) },
    )
}

/** Hinweis mit "OK": etwas hat nicht geklappt, zu waehlen gibt es nichts. */
@Composable
fun NoticeDialog(title: String, text: String, onDismiss: () -> Unit) {
    if (LocalLayout.current.isTV) {
        TvDialogCard(title, null, onDismiss, actions = {
            SecondaryButton("OK", onDismiss, Modifier.weight(1f).panelFocus(), fullWidth = true)
        }) { Text(text, style = TvDialogNote, color = LocalTheme.current.text) }
        return
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) }, confirmButton = { TextButton("OK", onDismiss) })
}
