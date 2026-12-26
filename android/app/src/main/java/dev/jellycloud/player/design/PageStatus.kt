package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalStandingCapsules
import dev.jellycloud.player.ui.shell.NOTICE_CAPSULE_ROOM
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
import kotlinx.coroutines.async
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
// der Hinweis in der Mitte des freien Inhaltsbereichs (ueber Reiterleiste, stehender Kapsel und Tastatur); der Knopf haengt darunter und zaehlt
// fuer dessen Lage nicht mit (mit und ohne Knopf, beim Laden und beim Fehler steht die Mitte an derselben Stelle), solange er Platz hat
// (`PageStatusRule`). Im Inhalt einer Seite (`inline`) steht der Knopf in der Folge.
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
    if (inline) {
        Column(
            base.fillMaxWidth().padding(vertical = 24.dp).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap, Alignment.Top),
        ) {
            content()
            button?.invoke()
        }
        return
    }
    // Ganze Seite: der Bereich reicht bis an den unteren Rand, frei ist er bis zur Reiterleiste samt stehender Kapsel bzw. bis zur Tastatur
    // (`PageStatusRule`). Der Platz der Kapsel nach einem vergeblichen Versuch zaehlt nur, wo es sie gibt (Handy und Tablet)
    val density = LocalDensity.current
    val covered = with(density) {
        maxOf((LocalChromeInsets.current.bottom + LocalStandingCapsules.current.reserve).roundToPx(), WindowInsets.ime.getBottom(density))
    }
    val hint = if (state is PageState.Failed && state.retry != null && LocalRetryCapsule.current != null) NOTICE_CAPSULE_ROOM else 0.dp
    BoxWithConstraints(base.fillMaxSize()) {
        val area = constraints.maxHeight
        Layout(
            content = { Box(Modifier.padding(horizontal = 24.dp)) { content() }; button?.invoke() },
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val notice = measurables[0].measure(loose)
            val action = measurables.getOrNull(1)?.measure(loose)
            val at = PageStatusRule.place(area, covered, notice.height, action?.height ?: 0, gap.roundToPx(), PAGE_STATUS_MARGIN.roundToPx(), hint.roundToPx())
            layout(constraints.maxWidth, at.height) {
                notice.place((constraints.maxWidth - notice.width) / 2, at.top)
                action?.place((constraints.maxWidth - action.width) / 2, at.top + notice.height + gap.roundToPx())
            }
        }
    }
}

/**
 * Fuss eines Rasters, das weiterblaettert: der Wartezeiger, nach einem Fehler sein Grund mit "Erneut versuchen" (`retry` gibt den Fehler danach zurueck).
 * Bis 1.2.126 endete die Liste nach einem Fehler wortlos, als gaebe es nicht mehr Titel.
 */
fun LazyGridScope.gridFooter(loading: Boolean, title: String, error: String?, retry: suspend () -> String?) {
    if (error == null && !loading) return
    item(key = "gridFooter", span = { GridItemSpan(maxLineSpan) }) {
        if (error != null) PageStatus(PageState.Failed(title, error, retry), inline = true)
        else Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), color = LocalTheme.current.muted, strokeWidth = 2.dp)
        }
    }
}

/** Abstand des Hinweises bzw. seines Knopfs zu dem, was den Bereich unten verdeckt. */
private val PAGE_STATUS_MARGIN = 8.dp

/**
 * Lage des Hinweises einer ganzen Seite (ohne Oberflaeche pruefbar; Apple 147.19/147.25: im kleinsten Fenster lag "Erneut versuchen" unter der
 * Reiterleiste). Der Hinweis steht in der Mitte dessen, was vom Bereich frei ist; der Knopf haengt darunter und zaehlt fuer die Mitte nicht mit.
 * Reicht der Knopf damit unter das Verdeckte, rueckt beides nach oben, bis er darueber endet; passt es, bleibt unter ihm der Platz der Kapsel frei,
 * die nach einem vergeblichen Versuch erscheint. Ist beides zusammen hoeher als das Freie, beginnt der Hinweis oben und die Seite rollt.
 * Bis 1.2.102 stand der Hinweis in der Mitte des ganzen Bereichs (auch des Teils unter der Reiterleiste), ohne Ruecksicht darauf, wo der Knopf
 * landete: im Querformat, im geteilten Bildschirm und bei offener Tastatur lagen Knopf oder Hinweis dahinter.
 */
object PageStatusRule {
    /** `top`: Oberkante des Hinweises im Bereich; `height`: Hoehe des Inhalts (mehr als der Bereich: er rollt). */
    data class Placement(val top: Int, val height: Int)

    /**
     * `area`: Hoehe des Bereichs; `covered`: was davon unten verdeckt ist; `notice`, `action`: Hoehe von Hinweis und Knopf (0: kein Knopf); `gap`:
     * Abstand zwischen beiden; `margin`: Abstand zum Verdeckten; `hint`: Platz der Kapsel unter dem Knopf (0: es gibt keine).
     */
    fun place(area: Int, covered: Int, notice: Int, action: Int, gap: Int, margin: Int, hint: Int): Placement {
        val free = (area - covered).coerceAtLeast(0)
        val group = notice + if (action > 0) gap + action else 0
        val end = if (action > 0 && hint > 0 && group + hint <= free) free - hint else free - margin
        val top = minOf((free - notice) / 2, end - group).coerceAtLeast(0)
        return Placement(top, maxOf(area, top + group + margin + covered))
    }
}

/** Symbol einer Lage ohne Verbindung (Apple `wifi.slash`, `icloud.slash`). */
val ConnectionTrouble.icon: ImageVector get() = when (this) {
    ConnectionTrouble.NO_NETWORK -> JcIcons.WifiOff
    ConnectionTrouble.NO_ANSWER, ConnectionTrouble.OTHER_SERVER -> JcIcons.CloudOff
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
        Text(message, style = JcType.subheadline.balanced(), color = theme.muted, textAlign = TextAlign.Center)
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
    val reconnect = LocalRetryConnection.current
    val focus = remember { FocusRequester() }
    val button = @Composable {
        SecondaryButton(stringResource(R.string.try_again), onClick = {
            if (!retrying) {
                retrying = true
                val attempt = line?.begin(place)
                scope.launch(NonCancellable) {
                    val connection = reconnect?.let { async { it() } }
                    val (failure, reloads) = try {
                        val failure = retry()
                        failure to (failure != null && connection?.await() == true)
                    } finally { retrying = false }
                    when {
                        // Unter der anderen Adresse geht es weiter: der alte Grund gilt nicht mehr
                        failure == null || reloads -> attempt?.let { line.end(it) }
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
