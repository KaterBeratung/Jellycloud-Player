package dev.jellycloud.player.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.design.Backdrop
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.TvPageHeaderHeight
import dev.jellycloud.player.design.TvPageHeaderTop
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvInk
import dev.jellycloud.player.design.tvBarGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Obere Leiste auf dem Fernseher wie Apple TV (`TVTopBar`, Apple Build 118; Wunsch des Nutzers vom 8.12.2026: „ist die leiste beim tv so wie bei
// apple also so schwebend“ – „Ja, wie Apple TV“): eine schwebende Glaskapsel in der Mitte mit den Reitern in der Reihenfolge der Hauptnavigation
// (Start, Filme, Serien, Anfragen, Suche; je Symbol und Name) und dem Profil. Mit dem Fokus ein weisser Platz mit dunkler Schrift, leicht vergroessert;
// der gewaehlte Reiter ohne Fokus mit heller Linse. Ein Reiter wechselt schon mit dem Fokus (kurz verzoegert, damit beim Durchwandern nicht jeder
// Reiter dazwischen aufgebaut wird). Hinter der Leiste liegt keine Flaeche: was nach oben scrollt, laeuft unter dem Glas bis an den Bildrand.
// Auf der ersten Seite eines Reiters steht die Leiste immer. Auf Unterseiten (Detailseite, Person, Einstellungen ...) ist sie verborgen, solange der
// Fokus im Inhalt liegt (`TvBarRule`, Apple `TopBarRule`): sie zeichnet nichts, ihre Knoepfe bleiben und nehmen den Fokus an; "nach oben" fuehrt in
// sie, dann erscheint sie. Zurueck bleibt die Taste der Fernbedienung und schliesst die Unterseite.
// Bis 1.2.67 war die Leiste wie Google TV gebaut (Plan 8 T1): ohne Glas, links die Suche als Symbol, das Profil rechts aussen, gewaehlt mit einer
// Linie in der Akzentfarbe, darunter ein Schleier, auf Unterseiten gar keine Leiste.
// Links neben der Kapsel steht, was `leading` bringt ("Hier fortsetzen", Apple Build 98/100.5), rechts ein gefundenes Update (`UpdateCapsule`, Wunsch des
// Nutzers vom 25.12.2026); reicht der Platz neben der mittigen Kapsel nicht, rueckt sie so weit zur Seite wie noetig, und nie liegt etwas darueber.

/** Abstand der Leiste zum oberen Rand (Sicherheitsrand des Fernsehers, Overscan) und Hoehe der Kapsel. */
const val TV_BAR_TOP = 24
// Jellycloud TVTopBar: 2 Apple-Punkte je dp. Der Fokus vergroessert breite Reiter
// seitlich staerker als in der Hoehe, daher 12/9 pt Platz um die Auswahl.
internal const val TV_TAB_HEIGHT = 35
private const val TV_BAR_SIDE = 6
private const val TV_BAR_VERTICAL = 4.5f
const val TV_BAR_HEIGHT = TV_TAB_HEIGHT + 2 * TV_BAR_VERTICAL
/** Abstand zwischen den Knoepfen der Kapsel (der Knopf mit dem Fokus waechst und stiesse sonst an die Nachbarn). */
private const val TV_BAR_GAP = 8
/** Mindestabstand der Kapsel zu "Hier fortsetzen" links und zum Update rechts. */
private const val TV_SIDE_GAP = 16
/** So weit rollt die Kopfzeile einer Hauptseite, bis ihre Schrift die Leiste erreicht: bis dahin ist sie ausgeblendet (`TvGridPage`). */
private val HEADER_FADE = 30.dp
/** Wie lange der Fokus auf einem Reiter liegen muss, bis er gewechselt wird. */
private const val TV_FOCUS_SWITCH_MS = 220L

/**
 * Platz, den die Seiten oben fuer die Leiste freilassen, auch die Unterseiten (wie Apple TV): erscheint die Leiste dort, liegt sie ueber keinem Titel.
 */
val TV_CONTENT_TOP = (TV_BAR_TOP + TV_BAR_HEIGHT + 16).dp

/** Fuer Tests: die Leiste ist verborgen (`TvBarRule.concealed`), ihre Knoepfe nehmen den Fokus trotzdem an. */
val TvBarConcealed = SemanticsPropertyKey<Boolean>("TvBarConcealed")
private var SemanticsPropertyReceiver.tvBarConcealed by TvBarConcealed

/** Regeln der Leiste, ohne Oberflaeche pruefbar. */
internal object TvBarRule {
    /** Verborgen (Apple `TopBarRule.hidden`): auf einer Unterseite, solange der Fokus nicht in der Leiste liegt. */
    fun concealed(atRoot: Boolean, barHasFocus: Boolean): Boolean = !atRoot && !barHasFocus

    /**
     * Eine Taste in der Leiste, mit der der Nutzer den Fokus selbst fuehrt: zur Seite oder Auswaehlen. "Nach unten" will in die Seite, "nach oben"
     * fuehrt nirgends hin: beides laesst eine Seite, die noch laedt, weiter auf den Fokus warten.
     */
    fun leads(key: Key): Boolean = key == Key.DirectionLeft || key == Key.DirectionRight || key == Key.DirectionCenter || key == Key.Enter

    /**
     * Linke Kante der Kapsel in einer Reihe der Breite `width`: mittig; braucht, was neben ihr steht (`left`, `right`, je samt Abstand), mehr Platz, so
     * weit zur Seite wie noetig, nie ueber den Rand hinaus (Apple `TVTopBar.barShift`). Passt nicht beides, geht das Linke vor.
     */
    fun capsuleX(width: Int, capsule: Int, left: Int, right: Int): Int =
        maxOf(minOf((width - capsule) / 2, width - capsule - right), left).coerceAtMost(width - capsule).coerceAtLeast(0)
}

/**
 * Welcher Reiter als gewaehlt erscheint (Apple Build 101.1, `TVTopBar.shownTab`): liegt der Fokus auf einem Reiter, dieser, sofort, wie in der Leiste
 * des Systems; die Seite wechselt erst, wenn er kurz ruht. Sonst (Fokus auf dem Profil, "Hier fortsetzen" oder im Inhalt) der Reiter der Seite. Bis
 * 1.2.51 blieb die Auswahl auf dem Reiter der Seite und sprang erst mit dem Seitenwechsel nach: wanderte man schnell von "Start" nach "Anfragen",
 * zog sie hinter dem Fokus her.
 */
internal fun shownTab(focused: MainTab?, page: MainTab): MainTab = focused ?: page

/**
 * Fernseher: ob der Fokus in der oberen Leiste liegt (Apple `topBarFocused`) und der Weg dorthin, auf den gewaehlten Reiter (Apple `focusTopBar`).
 * Stellt `MainShell` (`LocalTvBar`); die Seiten rollen an ihren Anfang, sobald er in die Leiste geht (`TvTopOnBar`).
 */
@Stable
class TvBarFocus {
    /** Haengt am gewaehlten Reiter. */
    val first = FocusRequester()
    var focused by mutableStateOf(false)
        internal set
    /**
     * Zaehlt die Tasten, mit denen der Nutzer den Fokus in der Leiste selbst fuehrt (`TvBarRule.leads`). Eine Seite, die noch laedt, holt sich den Fokus
     * danach nicht mehr von selbst (`StackHost`).
     */
    var led by mutableIntStateOf(0)
        internal set

    fun focus(): Boolean = runCatching { first.requestFocus() }.getOrDefault(false)
}

val LocalTvBar = staticCompositionLocalOf<TvBarFocus?> { null }

/**
 * Fernseher: geht der Fokus in die obere Leiste (Zurueck, "nach oben"), rollt die Liste der Seite an ihren Anfang (Apple `PageScroll`, 0,3 s): sonst
 * blieb sie gescrollt stehen und die Leiste lag ueber ihren Karten. Steht die Seite gerade erst da (anderer Reiter), ohne Bewegung.
 */
@Composable
fun TvTopOnBar(toTop: suspend (animate: Boolean) -> Unit) {
    val bar = LocalTvBar.current ?: return
    val reduced = LocalMotionReduced.current
    val shown = remember { booleanArrayOf(false) }
    val focused = bar.focused
    LaunchedEffect(focused) {
        val animate = shown[0] && !reduced
        shown[0] = true
        if (focused) toTop(animate)
    }
}

@Composable
fun TvTopOnBar(list: LazyListState) = TvTopOnBar { animate -> if (animate) list.animateScrollToItem(0) else list.scrollToItem(0) }

@Composable
fun TvTopOnBar(grid: LazyGridState) = TvTopOnBar { animate -> if (animate) grid.animateScrollToItem(0) else grid.scrollToItem(0) }

/**
 * Fernseher: Hauptseite mit Raster und Kopfzeile (`TvPageHeader`; Filme, Serien, Anfragen). Die Kopfzeile rollt mit dem Raster wie bei Apple TV
 * (Wunsch des Nutzers vom 22.11.2026: "dass sich die kopfzeile mitbewegt mit der seite") und blendet aus, bevor sie unter das Glas der Leiste laeuft. Sie
 * liegt ueber dem Raster statt in ihm: ein Raster, das fuer ein anderes Ergebnis neu entsteht (Mediathek), naehme ihre Knoepfe samt Fokus mit. `scrolls` false
 * (Laden, Hinweis statt Raster): sie steht fest. Bekommt sie den Fokus ("nach oben" aus der ersten Reihe), rollt das Raster an seinen Anfang.
 * `header` bekommt den Modifier fuer ihre aeussere Flaeche (samt Abstand zur Leiste, `tvPageTop`), `content` den Platz, den sie oben braucht: so tief beginnt das Raster
 * (plus `TvPageHeaderGap`) bzw. steht ein Hinweis. Bis sie gemessen ist, gilt ihre Hoehe bei normaler Schriftgroesse.
 * "Nach unten" aus der Kopfzeile fuehrt in das Raster auf die gemerkte Karte (`cards`, sonst die erste): das Raster reicht hinter der Kopfzeile bis
 * unter die Leiste, fuer die Suche der Fernbedienung laege es darum nicht unter ihren Knoepfen (sie blieb dort stehen oder nahm irgendeine Karte).
 */
@Composable
fun TvGridPage(
    grid: LazyGridState, cards: CardFocusList?, scrolls: Boolean, header: @Composable (Modifier) -> Unit, content: @Composable (top: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduced = LocalMotionReduced.current
    val estimate = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + LocalChromeInsets.current.top + TvPageHeaderTop + TvPageHeaderHeight
    var height by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxSize()) {
        content(if (height < 0) estimate else with(density) { height.toDp() })
        header(Modifier
            .onSizeChanged { height = it.height }
            .offset {
                val h = height.coerceAtLeast(0)
                IntOffset(0, if (!scrolls) 0 else -(if (grid.firstVisibleItemIndex == 0) minOf(grid.firstVisibleItemScrollOffset, h) else h))
            }
            // Auf dem Weg unter das Glas blendet sie aus: mit nur zwei Reihen bleibt die Seite dort stehen, und die Leiste verdeckte sie halb
            .graphicsLayer {
                val gone = if (scrolls && grid.firstVisibleItemIndex == 0) grid.firstVisibleItemScrollOffset.toFloat() else 0f
                alpha = 1f - (gone / HEADER_FADE.toPx()).coerceIn(0f, 1f)
            }
            // Der Abstand zur Leiste liegt ausserhalb der Fokusgruppe: sonst begaenne sie am oberen Bildrand, und "nach unten" aus der Leiste
            // faende sie nicht (die Suche nimmt nur, was ganz unterhalb des Reiters beginnt)
            .tvPageTop()
            .onFocusChanged { if (it.hasFocus) scope.launch { if (reduced) grid.scrollToItem(0) else grid.animateScrollToItem(0) } }
            .onPreviewKeyEvent { e -> scrolls && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && cards?.enter() == true }
            .focusGroup())
    }
}

/** Abstand einer Kopfzeile (`TvPageHeader`) oben auf einer Hauptseite: unter der Leiste. */
@Composable
fun Modifier.tvPageTop(): Modifier = windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)

/**
 * `bar`: Fokus der Leiste (`TvBarFocus`). `page`: die oberste Seite (`StackHost`). `backdrop`: die Seiten darunter, ab Android 12 weichgezeichnet im
 * Glas (wie die Reiterleiste auf dem Handy). `leading`: links neben der Kapsel.
 */
@Composable
fun TvTopBar(
    nav: Navigator, bar: TvBarFocus, page: FocusRequester, backdrop: Backdrop, modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
) {
    val layout = LocalLayout.current
    val focusManager = LocalFocusManager.current
    val first = bar.first
    // Der Reiter mit dem Fokus (null: der Fokus liegt woanders). Gesetzt im selben Ereignis, das den Fokus wechselt: Platz und Auswahl wechseln im
    // selben Bild
    var focusedTab by remember { mutableStateOf<MainTab?>(null) }
    val barHasFocus = bar.focused
    val shown = shownTab(focusedTab, nav.tab)
    val concealed = TvBarRule.concealed(atRoot = nav.top.page is Page.Root, barHasFocus = barHasFocus)
    val visibility by animateFloatAsState(if (concealed) 0f else 1f, Motion.fade(), label = "tvBarVisibility")
    // Ganz verborgen ohne Glas: kein Weichzeichnen fuer eine Flaeche, die niemand sieht
    val glass = if (visibility > 0f) Modifier.tvBarGlass(backdrop) else Modifier
    val update = LocalAppModel.current.updater.state.collectAsState()
    val found by remember(update) { derivedStateOf { update.value.release != null } }
    TvBarRow(
        modifier.fillMaxWidth()
            .padding(start = layout.pad, end = layout.pad, top = TV_BAR_TOP.dp)
            // Verborgen: nichts zu sehen, die Knoepfe bleiben an ihrem Platz und nehmen den Fokus an
            .graphicsLayer { alpha = visibility }
            .testTag("tvTopBar")
            .semantics { tvBarConcealed = concealed }
            .onFocusChanged { bar.focused = it.hasFocus }
            // Nach unten in die Seite. Reicht sie unter die Leiste (das Bild der Detailseite geht bis an den oberen Rand), liegt fuer die Suche der
            // Fernbedienung nichts darunter: sie nimmt nur, was ganz unterhalb des Reiters beginnt, und die Seite beginnt ueber ihm. Dann dorthin, wo
            // der Fokus in der Seite war (Apple: der Inhalt ist ein eigener Fokusbereich unter der Leiste, `focusSection`)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && TvBarRule.leads(e.key)) bar.led++
                if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown) return@onPreviewKeyEvent false
                if (!focusManager.moveFocus(FocusDirection.Down)) runCatching { page.requestFocus() }
                true
            }
            // Wer von unten in die Leiste kommt, landet auf dem gewaehlten Reiter, nicht auf dem naechstgelegenen: sonst wechselte der Reiter, nur
            // weil der Fokus aus einer Karte nach oben ging. Erst als Fokusgruppe greift das: sonst sucht der Fokus unter den Reitern einzeln den
            // naechstgelegenen
            .focusRestorer(first)
            .focusGroup(),
        leading = leading,
        trailing = { UpdateCapsule(glass = glass) },
        trailingLeast = if (found) TV_BAR_HEIGHT.dp else 0.dp,
    ) {
        Row(
            glass.height(TV_BAR_HEIGHT.dp)
                .testTag("tvBarCapsule")
                .padding(horizontal = TV_BAR_SIDE.dp, vertical = TV_BAR_VERTICAL.dp),
            horizontalArrangement = Arrangement.spacedBy(TV_BAR_GAP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainTab.entries.forEach { t ->
                TvTabItem(t, shown = t == shown, current = t == nav.tab,
                    modifier = if (t == nav.tab) Modifier.focusRequester(first) else Modifier,
                    onFocusChange = { has -> if (has) focusedTab = t else if (focusedTab == t) focusedTab = null },
                    onRest = { if (nav.tab != t) nav.select(t) }) { nav.select(t) }
            }
            ProfileButton(inTopBar = true)
        }
    }
}

/**
 * Reihe der Leiste: `leading` am linken Rand, `trailing` am rechten, die Kapsel mittig oder, wenn eines davon den Platz braucht, daneben
 * (`TvBarRule.capsuleX`). Was die Kapsel uebrig laesst, bekommt zuerst `leading`, bis auf die `trailingLeast`, mit denen `trailing` auskommt.
 */
@Composable
private fun TvBarRow(
    modifier: Modifier, leading: @Composable () -> Unit, trailing: @Composable () -> Unit, trailingLeast: Dp, capsule: @Composable () -> Unit,
) {
    Layout(contents = listOf(leading, capsule, trailing), modifier = modifier) { (lead, bar, trail), constraints ->
        val width = constraints.maxWidth
        val gap = TV_SIDE_GAP.dp.roundToPx()
        fun List<Measurable>.within(room: Int) = map { it.measure(Constraints(maxWidth = room.coerceAtLeast(0), maxHeight = constraints.maxHeight)) }
        fun List<Placeable>.width() = maxOfOrNull { it.width } ?: 0
        fun List<Placeable>.beside() = width().let { if (it > 0) it + gap else 0 }
        val glass = bar.within(width)
        val free = width - glass.width()
        val offer = lead.within(free - gap - if (trailingLeast > 0.dp) trailingLeast.roundToPx() + gap else 0)
        val note = trail.within(free - gap - offer.beside())
        val height = (offer + glass + note).maxOfOrNull { it.height } ?: 0
        val x = TvBarRule.capsuleX(width, glass.width(), offer.beside(), note.beside())
        layout(width, height) {
            offer.forEach { it.place(0, (height - it.height) / 2) }
            glass.forEach { it.place(x, (height - it.height) / 2) }
            note.forEach { it.place(width - it.width, (height - it.height) / 2) }
        }
    }
}

/**
 * Ein Reiter der Leiste. `shown`: erscheint als gewaehlt (`shownTab`); `current`: der Reiter der gezeigten Seite (fuer die Bedienungshilfen der
 * gewaehlte). `onRest`: der Fokus ruht kurz auf ihm.
 */
@Composable
private fun TvTabItem(
    tab: MainTab, shown: Boolean, current: Boolean, modifier: Modifier,
    onFocusChange: (Boolean) -> Unit, onRest: () -> Unit, onClick: () -> Unit,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    // Aus demselben Ereignis wie die Auswahl der Leiste (`onFocusChange`), nicht aus den Interaktionen (die kommen einen Takt spaeter)
    var focused by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "tvTabLift")
    // Mit dem Fokus Weiss; gewaehlt die helle Linse (Schrift der Seite zu 18 %, Apple `TVBarItemStyle`); sonst nichts
    val fill by animateColorAsState(
        when { focused -> Color.White; shown -> theme.text.copy(alpha = 0.18f); else -> theme.text.copy(alpha = 0f) }, Motion.focus(), label = "tvTabFill")
    val ink by animateColorAsState(if (focused) TvInk else theme.text, Motion.focus(), label = "tvTabInk")
    val rest by rememberUpdatedState(onRest)
    val focusChange by rememberUpdatedState(onFocusChange)
    LaunchedEffect(focused) {
        if (focused && !current) { delay(TV_FOCUS_SWITCH_MS); rest() }
    }
    val title = tab.title
    Row(
        modifier.height(TV_TAB_HEIGHT.dp)
            .graphicsLayer {
                val s = 1f + (TvFocus.BUTTON - 1f) * lift
                scaleX = s
                scaleY = s
                // Mit dem Fokus ein weicher Schatten unter dem weissen Platz
                shadowElevation = 6.dp.toPx() * lift
                shape = CircleShape
                clip = true
            }
            .background(fill)
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; focusChange(it.isFocused) } }
            .selectable(current, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = title }
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(tab.icon, null, tint = ink, modifier = Modifier.size(18.dp))
        // Groesse der Reiter von Apple TV (29 pt halbfett), nicht verkleinert wie die Rollen (`JcType.TV_TEXT_SCALE`)
        Text(title, style = MaterialTheme.typography.titleSmall.copy(fontSize = JcType.tvPoints(29f), fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1)
    }
}
