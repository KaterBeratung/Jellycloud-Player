package dev.jellycloud.player.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// Seiten auf dem Fernseher: Scrollen zum Fokus wie tvOS (Plan-Apple-B118 TV1 c, `TvScrollRule`), der grosse Bildkopf der Detailseiten wie Apple TV
// (seit 1.2.76; die Startseite hat ihren eigenen, `TvHome`) und die Kopfzeile der Hauptseiten (seit 1.2.78, `TvPageHeader`).

/** Hoehe der Kopfzeile einer Hauptseite (Apple TV `TVPageHeader.rowHeight`: runder Knopf von 80,5 pt mit dem Rand der Glasleiste, je 10 pt). */
val TvPageHeaderHeight = 50.dp

/** Abstand der Kopfzeile vom oberen Rand ihres Platzes (Apple 6 pt). */
val TvPageHeaderTop = 3.dp

/** Abstand vom unteren Rand der Kopfzeile bis zum Inhalt darunter (Apple `contentGap`, 32 pt). */
val TvPageHeaderGap = 16.dp

private val PageTitle = TextStyle(fontSize = JcType.tvPoints(46f), fontWeight = FontWeight.Bold)
private val PageSubtitle = TextStyle(fontSize = JcType.tvPoints(26f), fontWeight = FontWeight.SemiBold)

/**
 * Kopfzeile einer Hauptseite auf dem Fernseher (Filme, Serien, Anfragen; Apple TV `TVPageHeader`, Plan-Apple-B118 TV3; bis 1.2.77 Titel und Zahl
 * klein untereinander, Knoepfe einzeln): Ueberschrift gross und fett links, daneben auf ihrer Grundlinie eine Angabe (Zahl der Titel, gewaehlte
 * Ansicht), rechts `trailing` (die runden Knoepfe in einer Glasleiste, `TvHeaderButtons`). Immer so hoch wie die Glasleiste, mit und ohne Knoepfe:
 * die Ueberschrift steht beim Laden schon an ihrer Stelle. Ueber die volle Breite eine Fokusgruppe: "nach oben" fuehrt von jeder Karte darunter zuerst
 * zu den Knoepfen (sie stehen ganz rechts), erst von dort in die Leiste.
 */
@Composable
fun TvPageHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val theme = LocalTheme.current
    Row(
        modifier.fillMaxWidth().focusGroup().testTag("tvPageHeader")
            .padding(horizontal = LocalLayout.current.pad).padding(top = TvPageHeaderTop).heightIn(min = TvPageHeaderHeight),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Text(title, style = PageTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline().weight(1f, fill = false).semantics { heading() })
            if (subtitle != null) Text(subtitle, style = PageSubtitle, color = theme.muted, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
        trailing()
    }
}

/** Rand der Glasleiste um ihre Knoepfe (Apple TV `TVBar`: 14 und 10 pt) und Abstand der Knoepfe (22 pt). */
private val HeaderBarInsetX = 7.dp
private val HeaderBarInsetY = 5.dp
private val HeaderBarGap = 11.dp

/**
 * Runde Knoepfe der Kopfzeile in einer gemeinsamen Glasleiste (Apple TV `TVHeaderButtons`, dunkel getoent); die Knoepfe selbst sind kein Glas (kein
 * Glas auf Glas), mit dem Fokus weiss. Der Rand laesst dem vergroesserten Fokus Platz. Ein einzelner Knopf steht in einem Kreis (Apple 147.26: seitlich
 * derselbe Rand wie oben und unten; bis 1.2.104 ein Oval, 4 dp breiter als hoch). Wie viele es sind, zaehlt die Leiste selbst: die Seiten zeigen
 * ihre Knoepfe je nach Recht und Stand (Anfragen ohne Verwaltungsrecht, eine Mediathek aus "Neu in …").
 */
@Composable
fun TvHeaderButtons(content: @Composable () -> Unit) {
    Layout(content, Modifier.glass(CircleShape, shade = Color.Black.copy(alpha = 0.25f)).testTag("tvHeaderButtons")) { measurables, constraints ->
        val buttons = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        // Was keine Breite hat (der Anker eines Menues), ist kein Knopf und bekommt keinen Abstand
        val count = buttons.count { it.width > 0 }
        val gap = HeaderBarGap.roundToPx()
        val insetY = HeaderBarInsetY.roundToPx()
        val insetX = if (count == 1) insetY else HeaderBarInsetX.roundToPx()
        val width = buttons.sumOf { it.width } + gap * (count - 1).coerceAtLeast(0) + 2 * insetX
        val height = (buttons.maxOfOrNull { it.height } ?: 0) + 2 * insetY
        layout(width, height) {
            var x = insetX
            buttons.forEach { b ->
                b.placeRelative(x, (height - b.height) / 2)
                if (b.width > 0) x += b.width + gap
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
object TvScroll {
    /** Rollt so weit wie noetig, damit das Element mit dem Fokus mindestens `margin` (Pixel, aus der Groesse der Liste) vom Rand bleibt. */
    fun edge(margin: (containerSize: Float) -> Float): BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            dev.jellycloud.player.core.TvScrollRule.distance(offset, size, containerSize, margin(containerSize))
    }

    /**
     * Seiten (fuer den ganzen Fernseher gesetzt, `JellycloudTheme`): ein Sechstel der Hoehe Abstand zum Rand wie tvOS. Ersetzt auch den Drehpunkt bei
     * 30 %, den Android auf Fernsehern sonst fuer jede Liste nimmt.
     */
    val Page: BringIntoViewSpec = edge { it / 6f }
}

/**
 * Waagerechte Reihe von Karten: auf dem Fernseher rollt sie nur so weit, dass die Karte mit dem Fokus den Seitenrand (`Layout.pad`) frei laesst
 * (bis 1.2.68 Drehpunkt bei 30 % der Breite wie Google TV), sonst unveraendert.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvRowScroll(content: @Composable () -> Unit) {
    val layout = LocalLayout.current
    if (!layout.isTV) return content()
    val margin = with(LocalDensity.current) { layout.pad.toPx() }
    val spec = remember(margin) { TvScroll.edge { margin } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Seite mit Bildkopf auf dem Fernseher (Detailseite, Seite eines Seerr-Titels; Apple TV `DetailView`): ihr erster Eintrag ist der Bildkopf, so hoch wie
 * die Liste. Rollen zum Fokus nach `TvScrollRule.detail`: im Bildkopf steht die Seite am Anfang, darunter wie jede Seite. Auf Handy und Tablet
 * unveraendert.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvHeaderScroll(list: LazyListState, content: @Composable () -> Unit) {
    if (!LocalLayout.current.isTV) return content()
    val spec = remember(list) {
        object : BringIntoViewSpec {
            // Wie weit die Seite gerollt ist, weiss die Liste nur genau, solange ihr erster Eintrag (der Bildkopf) noch zu sehen ist
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                dev.jellycloud.player.core.TvScrollRule.detail(offset, size, containerSize,
                    list.firstVisibleItemScrollOffset.toFloat().takeIf { list.firstVisibleItemIndex == 0 })
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Bildkopf einer Seite auf dem Fernseher (Apple TV `DetailBackdrop`): das Bild ueber die ganze Flaeche, von links abgedunkelt (dort stehen Titel und
 * Knoepfe, rechts bleibt es frei) und unten in die Farbe der Seite auslaufend (210 dp, Apple 420 pt). Bis 1.2.75 stand auf Detailseiten ein Bild oben
 * rechts, das nach links und unten durchsichtig auslief (Plan 8 T2).
 */
@Composable
fun TvHeaderBackdrop(url: String?, blurHash: String?, modifier: Modifier = Modifier) {
    val bg = LocalTheme.current.bg
    Box(modifier.fillMaxSize().clipToBounds()) {
        RemoteImage(url, Modifier.fillMaxSize(), blurHash = blurHash, bare = true)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg.copy(alpha = 0.78f), 0.31f to bg.copy(alpha = 0.25f), 0.62f to Color.Transparent)))
        Box(Modifier.fillMaxWidth().height(HEADER_FADE).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to bg.copy(alpha = 0.7f), 1f to bg)))
    }
}

/** Hoehe des Verlaufs unten im Bildkopf (Apple `DetailMetrics.headerFade` auf Apple TV: 420 pt). */
private val HEADER_FADE = 210.dp
