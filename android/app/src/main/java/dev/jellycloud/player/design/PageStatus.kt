package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

// Lade-, Leer- und Fehlerzustand einer Seite (Vorlage: PageStatus.swift der Apple-App): ein Baustein fuer alle Seiten. Als ganze Seite steht
// der Hinweis in der Mitte des Inhaltsbereichs; der Knopf haengt darunter und zaehlt fuer dessen Lage nicht mit (mit und ohne Knopf, beim
// Laden und beim Fehler steht die Mitte an derselben Stelle). Im Inhalt einer Seite (`inline`) steht der Knopf in der Folge.

sealed interface PageState {
    data object Loading : PageState
    data class Empty(val title: String, val icon: ImageVector, val message: String) : PageState
    data class NoResults(val query: String) : PageState
    data class Failed(val title: String, val message: String, val retry: (suspend () -> Unit)?) : PageState
    data class Action(val title: String, val icon: ImageVector, val message: String, val button: String, val perform: () -> Unit) : PageState
}

@Composable
fun PageStatus(state: PageState, modifier: Modifier = Modifier, inline: Boolean = false) {
    val gap = 18.dp
    val content: @Composable () -> Unit = {
        when (state) {
            PageState.Loading -> {
                val loading = stringResource(R.string.loading)
                CircularProgressIndicator(Modifier.size(30.dp).semantics { contentDescription = loading }, color = LocalTheme.current.muted, strokeWidth = 2.5.dp)
            }
            is PageState.Empty -> Notice(state.icon, state.title, state.message)
            is PageState.NoResults -> Notice(JcIcons.Search, stringResource(R.string.no_results), stringResource(R.string.no_results_message, state.query))
            is PageState.Failed -> Notice(JcIcons.Warning, state.title, state.message)
            is PageState.Action -> Notice(state.icon, state.title, state.message)
        }
    }
    val button: (@Composable () -> Unit)? = when (state) {
        is PageState.Failed -> state.retry?.let { retry -> { RetryButton(retry) } }
        is PageState.Action -> { { PrimaryButton(state.button, state.perform, fullWidth = false) } }
        else -> null
    }
    val base = modifier.testTag("pageStatus")
    if (inline || button == null) {
        Column(
            (if (inline) base.fillMaxWidth().padding(vertical = 24.dp) else base.fillMaxSize()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(gap, if (inline) Alignment.Top else Alignment.CenterVertically),
        ) {
            content()
            button?.invoke()
        }
        return
    }
    // Ganze Seite mit Knopf: der Hinweis in der Mitte, der Knopf darunter ausserhalb seiner Lage
    Layout(content = { Box(Modifier.padding(horizontal = 24.dp)) { content() }; button() }, modifier = base.fillMaxSize()) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val notice = measurables[0].measure(loose)
        val action = measurables[1].measure(loose)
        layout(constraints.maxWidth, constraints.maxHeight) {
            val top = (constraints.maxHeight - notice.height) / 2
            notice.place((constraints.maxWidth - notice.width) / 2, top)
            action.place((constraints.maxWidth - action.width) / 2, top + notice.height + gap.roundToPx())
        }
    }
}

@Composable
private fun Notice(icon: ImageVector, title: String, message: String) {
    val theme = LocalTheme.current
    Column(
        Modifier.widthIn(max = 420.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = theme.muted, modifier = Modifier.size(44.dp).padding(bottom = 4.dp))
        Text(title, style = JcType.title2, color = theme.text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(message, style = JcType.subheadline, color = theme.muted, textAlign = TextAlign.Center)
    }
}

/**
 * "Erneut versuchen": ein zweites Tippen waehrend des Ladens bleibt ohne Wirkung. Die Arbeit gehoert nicht zum Knopf: beginnt sie, nimmt die Seite
 * meist sofort den Fehler zurueck und zeigt "Wird geladen", Hinweis und Knopf verschwinden. Bis 1.2.83 lief sie im Bereich des Knopfs und brach
 * damit gleich wieder ab: die Seite blieb beim Laden stehen (gefunden an "Entdecken", R9; ebenso jede Seite, die den Fehler mit dem Laden
 * zuruecknimmt). Darum ohne Bindung an ihn (`NonCancellable` trennt sie von seinem Bereich); sie endet mit ihrer Anfrage und schreibt nur in die
 * Stores der Seite.
 */
@Composable
private fun RetryButton(retry: suspend () -> Unit) {
    var retrying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SecondaryButton(stringResource(R.string.try_again), onClick = {
        if (!retrying) {
            retrying = true
            scope.launch(NonCancellable) { try { retry() } finally { retrying = false } }
        }
    }, busy = retrying)
}
