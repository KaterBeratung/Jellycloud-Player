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
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.style.TextOverflow
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.ui.shell.LocalEntry

// Lade-, Leer- und Fehlerzustand einer Seite (Vorlage: PageStatus.swift der Apple-App): ein Baustein fuer alle Seiten. Als ganze Seite steht
// der Hinweis in der Mitte des Inhaltsbereichs; der Knopf haengt darunter und zaehlt fuer dessen Lage nicht mit (mit und ohne Knopf, beim
// Laden und beim Fehler steht die Mitte an derselben Stelle). Im Inhalt einer Seite (`inline`) steht der Knopf in der Folge.
//
// Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5): die Seite gibt den Satz aus `ConnectionTrouble.pageError` weiter, Titel und Symbol folgen
// aus ihm (`ConnectionTrouble.fromMessage`), sonst gelten Titel der Seite und Warnzeichen.

sealed interface PageState {
    data object Loading : PageState
    data class Empty(val title: String, val icon: ImageVector, val message: String) : PageState
    data class NoResults(val query: String) : PageState
    /**
     * `retry` laedt neu und gibt zurueck, was die Seite danach zeigt: ihren Fehler, null, wenn es geklappt hat (Apple 121.5, Review W4). Gescheitert
     * sagt eine Rueckmeldung kurz, warum sich nichts aendert (Kapsel ueber der Reiterleiste, auf dem Fernseher eine Zeile unter dem Knopf).
     */
    data class Failed(val title: String, val message: String, val retry: (suspend () -> String?)?) : PageState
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
            is PageState.Failed -> {
                val trouble = ConnectionTrouble.fromMessage(state.message)
                Notice(trouble?.icon ?: JcIcons.Warning, trouble?.title ?: state.title, state.message, trouble?.tag)
            }
            is PageState.Action -> Notice(state.icon, state.title, state.message)
        }
    }
    val button: (@Composable () -> Unit)? = when (state) {
        is PageState.Failed -> state.retry?.let { retry -> { RetryButton(retry, state.message, RetryPlace(LocalEntry.current?.key, inline)) } }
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

/** Symbol einer Lage ohne Verbindung (Apple `wifi.slash`, `icloud.slash`). */
val ConnectionTrouble.icon: ImageVector get() = when (this) {
    ConnectionTrouble.NO_NETWORK -> JcIcons.WifiOff
    ConnectionTrouble.NO_ANSWER -> JcIcons.CloudOff
}

@Composable
private fun Notice(icon: ImageVector, title: String, message: String, tag: String? = null) {
    val theme = LocalTheme.current
    Column(
        Modifier.widthIn(max = 420.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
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
 *
 * Scheitert der Versuch, hat das eine sichtbare Folge (Apple 121.5; ohne Verbindung scheitert er in Millisekunden, die Seite setzt denselben Fehler
 * wieder, sichtbar geschah sonst nichts): Handy und Tablet zeigen den kurzen Grund in der Kapsel ueber der Reiterleiste (`LocalRetryCapsule`), der
 * Fernseher in einer Zeile unter dem Knopf (Apple 121.7, `RetryFeedback`). Deren Platz ist von Anfang an da (unsichtbar mit dem Satz, den ein Versuch
 * hier sagen wuerde): kommt sie, blendet sie an ihrem Platz ein, nichts rueckt; der Fokus geht zurueck auf den Knopf.
 */
@Composable
private fun RetryButton(retry: suspend () -> String?, message: String, place: RetryPlace) {
    var retrying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val tv = LocalLayout.current.isTV
    val capsule = LocalRetryCapsule.current
    val line = if (tv) LocalRetryFeedback.current ?: remember { RetryFeedback() } else null
    val stillThere = LocalRetryStillThere.current
    val focus = remember { FocusRequester() }
    val button = @Composable {
        SecondaryButton(stringResource(R.string.try_again), onClick = {
            if (!retrying) {
                retrying = true
                val attempt = line?.begin(place)
                scope.launch(NonCancellable) {
                    val failure = try { retry() } finally { retrying = false }
                    when {
                        failure == null -> attempt?.let { line.end(it) }
                        line != null && attempt != null -> {
                            ConnectionTrouble.logRetryFailure(failure)
                            line.finish(attempt, place, ConnectionTrouble.retryNotice(failure), stillThere(place))
                        }
                        else -> capsule?.invoke(failure)
                    }
                }
            }
        }, modifier = if (line != null) Modifier.focusRequester(focus) else Modifier, busy = retrying)
    }
    if (line == null) return button()
    val shown = line.shown(place)
    // Verschwindet der Hinweis (andere Seite, neues Laden), geht sein Satz mit; ein laufender Versuch bleibt stehen
    DisposableEffect(line, place) { onDispose { line.clear(place) } }
    LaunchedEffect(shown) {
        if (line.grabsFocus(place)) {
            runCatching { focus.requestFocus() }
            line.focusTaken()
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        button()
        RetryLine(shown ?: ConnectionTrouble.retryNotice(message), visible = shown != null)
    }
}

/** Die Zeile unter "Erneut versuchen" (Fernseher): Symbol und kurzer Grund, klein und zurueckhaltend; eine Zeile, nicht fokussierbar. */
@Composable
private fun RetryLine(notice: ConnectionTrouble.Notice, visible: Boolean) {
    val theme = LocalTheme.current
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, Motion.fade(), label = "retryLine")
    Row(
        Modifier.widthIn(max = 520.dp).alpha(alpha).testTag("retryFeedback")
            .semantics(mergeDescendants = true) { if (visible) liveRegion = LiveRegionMode.Polite else hideFromAccessibility() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(notice.trouble?.icon ?: JcIcons.Warning, null, tint = theme.muted, modifier = Modifier.size(18.dp))
        Text(notice.text, style = JcType.footnote, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
