package dev.jellycloud.player.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/**
 * Blatt von unten auf Handy und Tablet, gleich ganz offen. `close` im Inhalt laesst es hinausgleiten wie ein Wischen und meldet danach `onClose`; solange es
 * gleitet, nimmt es nichts mehr an (kein zweites "Anfragen"). Bis 1.2.127 verschwand es nach "Abbrechen" oder einer Aktion von einem Bild zum naechsten.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(onClose: () -> Unit, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val closed by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    val close = {
        if (!leaving) {
            leaving = true
            scope.launch { state.hide() }.invokeOnCompletion { closed() }
        }
    }
    ModalBottomSheet({ closed() }, sheetState = state) {
        Column(if (leaving) Modifier.ignoresTouch() else Modifier) { content(close) }
    }
}
