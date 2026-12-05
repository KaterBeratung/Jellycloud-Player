package dev.jellycloud.player.ui.shell

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.design.GlowVeil
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvInk
import kotlinx.coroutines.delay

// Obere Leiste auf dem Fernseher (Plan 8 T1, wie Google TV und Swiftly Player): ohne Flaeche am oberen Rand, links die Suche als Symbol und die
// Reiter als Text, rechts das Profil. Mit dem Fokus eine weisse Kapsel mit dunkler Schrift, leicht vergroessert; der gewaehlte Reiter ohne Fokus
// in voller Schrift mit einer kurzen Linie in der Akzentfarbe. Ein Reiter wechselt schon mit dem Fokus (kurz verzoegert, damit beim Durchwandern
// nicht jeder Reiter dazwischen aufgebaut wird). Die Leiste steht nur auf der ersten Seite eines Reiters; Unterseiten nutzen das ganze Bild.
// Vor den Reitern steht, was `leading` bringt ("Hier fortsetzen", Apple Build 98/100.5): in derselben Reihe, die Reiter ruecken dafuer nach rechts
// und liegen nie darunter.

/** Abstand der Leiste zum oberen Rand (Sicherheitsrand des Fernsehers, Overscan) und ihre Hoehe. */
const val TV_BAR_TOP = 24
const val TV_BAR_HEIGHT = 40
/** Wie lange der Fokus auf einem Reiter liegen muss, bis er gewechselt wird. */
private const val TV_FOCUS_SWITCH_MS = 220L

/** Platz, den die erste Seite eines Reiters oben fuer die Leiste freilaesst. */
val TV_CONTENT_TOP = (TV_BAR_TOP + TV_BAR_HEIGHT + 16).dp
/** Oberer Rand von Unterseiten (ohne Leiste): der Sicherheitsrand des Bildes. */
val TV_SAFE_TOP = 27.dp

/** Reihenfolge in der Leiste: die Suche vorn als Symbol (Google TV), dann die Reiter. */
private val TvTabs = listOf(MainTab.SEARCH, MainTab.HOME, MainTab.MOVIES, MainTab.SHOWS, MainTab.REQUESTS)

/**
 * Welcher Reiter als gewaehlt erscheint (Apple Build 101.1, `TVTopBar.shownTab`): liegt der Fokus auf einem Reiter, dieser, sofort, wie in der Leiste
 * des Systems; die Seite wechselt erst, wenn er kurz ruht. Sonst (Fokus auf dem Profil, "Hier fortsetzen" oder im Inhalt) der Reiter der Seite. Bis
 * 1.2.51 blieb die Auswahl auf dem Reiter der Seite und sprang erst mit dem Seitenwechsel nach: wanderte man schnell von "Start" nach "Anfragen",
 * zog die Linie hinter dem Fokus her.
 */
internal fun shownTab(focused: MainTab?, page: MainTab): MainTab = focused ?: page

/**
 * `barModifier`: fuer die Leiste allein (sie gleitet beim Erscheinen; ihre Flaeche steht, damit deren Schein deckungsgleich mit dem der Seite bleibt).
 * `leading`: links vor den Reitern in derselben Reihe.
 */
@Composable
fun TvTopBar(
    nav: Navigator, first: FocusRequester, modifier: Modifier = Modifier, badges: Map<MainTab, Int> = emptyMap(), barModifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
) {
    val layout = LocalLayout.current
    // Der Reiter mit dem Fokus (null: der Fokus liegt woanders). Gesetzt im selben Ereignis, das den Fokus wechselt: Kapsel und Auswahl wechseln im
    // selben Bild
    var focusedTab by remember { mutableStateOf<MainTab?>(null) }
    val shown = shownTab(focusedTab, nav.tab)
    Box(modifier.fillMaxWidth()) {
        // Was unter der Leiste durchlaeuft, bleibt hinter ihrer Schrift zurueck; der Ambient Glow der Seite kommt trotzdem von ganz oben
        val top = nav.top
        if (top.veil != Veil.NONE) GlowVeil(top.page.glowScope(), top.veil == Veil.GLOW, Modifier.matchParentSize(), 0f to 0.9f, 0.7f to 0.5f, 1f to 0f)
        Row(
            barModifier.fillMaxWidth()
                .padding(start = layout.pad, end = layout.pad, top = TV_BAR_TOP.dp, bottom = 16.dp)
                .height(TV_BAR_HEIGHT.dp)
                .testTag("tvTopBar")
                // Wer von unten in die Leiste kommt, landet auf dem gewaehlten Reiter, nicht auf dem naechstgelegenen: sonst wechselte der Reiter,
                // nur weil der Fokus aus einer Karte nach oben ging. Erst als Fokusgruppe greift das: sonst sucht der Fokus unter den Reitern
                // einzeln den naechstgelegenen
                .focusRestorer(first)
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            TvTabs.forEach { t ->
                TvTabItem(t, shown = t == shown, current = t == nav.tab, badges[t] ?: 0, iconOnly = t == MainTab.SEARCH,
                    modifier = if (t == nav.tab) Modifier.focusRequester(first) else Modifier,
                    onFocusChange = { has -> if (has) focusedTab = t else if (focusedTab == t) focusedTab = null },
                    onRest = { if (nav.tab != t) nav.select(t) }) { nav.select(t) }
            }
            Spacer(Modifier.weight(1f))
            ProfileButton(inTopBar = true)
        }
    }
}

/**
 * Ein Reiter der Leiste. `shown`: erscheint als gewaehlt (`shownTab`); `current`: der Reiter der gezeigten Seite (fuer die Bedienungshilfen der
 * gewaehlte). `onRest`: der Fokus ruht kurz auf ihm.
 */
@Composable
private fun TvTabItem(
    tab: MainTab, shown: Boolean, current: Boolean, badge: Int, iconOnly: Boolean, modifier: Modifier,
    onFocusChange: (Boolean) -> Unit, onRest: () -> Unit, onClick: () -> Unit,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    // Aus demselben Ereignis wie die Auswahl der Leiste (`onFocusChange`), nicht aus den Interaktionen (die kommen einen Takt spaeter)
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) TvFocus.BUTTON else 1f, Motion.focus(), label = "tvTabScale")
    val fill by animateColorAsState(if (focused) Color.White else Color.Transparent, Motion.focus(), label = "tvTabFill")
    val ink by animateColorAsState(
        when { focused -> TvInk; shown -> theme.text; else -> theme.muted }, Motion.focus(), label = "tvTabInk")
    val line by animateFloatAsState(if (shown && !focused) 1f else 0f, Motion.focus(), label = "tvTabLine")
    val accent = theme.accentFg
    val rest by rememberUpdatedState(onRest)
    val focusChange by rememberUpdatedState(onFocusChange)
    LaunchedEffect(focused) {
        if (focused && !current) { delay(TV_FOCUS_SWITCH_MS); rest() }
    }
    val title = tab.title
    val spoken = if (badge > 0) stringResource(R.string.tab_badge_a11y, title, badge) else title
    Row(
        modifier.height(36.dp)
            .then(if (iconOnly) Modifier.width(36.dp) else Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(fill)
            // Der gewaehlte Reiter: kurze Linie in der Akzentfarbe unter dem Namen
            .drawBehind {
                if (line > 0f) {
                    val w = 18.dp.toPx() * line
                    val h = 2.5.dp.toPx()
                    drawRoundRect(accent, Offset((size.width - w) / 2f, size.height - h - 2.dp.toPx()), Size(w, h), CornerRadius(h / 2f))
                }
            }
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; focusChange(it.isFocused) } }
            .selectable(current, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(horizontal = if (iconOnly) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (iconOnly) Icon(tab.icon, null, tint = ink, modifier = Modifier.size(20.dp))
        else Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1)
        if (badge > 0) Box(Modifier.size(18.dp).background(JcTheme.Badge, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (badge > 9) "9+" else "$badge", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}
