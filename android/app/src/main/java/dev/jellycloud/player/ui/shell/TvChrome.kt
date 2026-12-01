package dev.jellycloud.player.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.design.Backdrop
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.floatingGlass
import kotlinx.coroutines.delay

// Obere Leiste auf dem Fernseher (Vorlage: TVTopBar.swift der Apple-App): in einer Glaskapsel mittig die Reiter mit Symbol und Namen und das Profil.
// Mit dem Fokus ein weisser Platz mit dunkler Schrift, leicht vergroessert; der gewaehlte Reiter hat eine helle Glaslinse. Ein Reiter wechselt schon
// mit dem Fokus (kurz verzoegert, damit beim Durchwandern nicht jeder Reiter dazwischen aufgebaut wird); Auswaehlen fuehrt auf seine erste Seite.

/** Abstand der Leiste zum oberen Rand (Sicherheitsrand des Fernsehers) und ihre Hoehe. */
const val TV_BAR_TOP = 24
const val TV_BAR_HEIGHT = 48
/** Wie lange der Fokus auf einem Reiter liegen muss, bis er gewechselt wird (Apple: 220 ms). */
private const val TV_FOCUS_SWITCH_MS = 220L

/** Platz, den Seiten auf dem Fernseher oben fuer die Leiste freilassen. */
val TV_CONTENT_TOP = (TV_BAR_TOP + TV_BAR_HEIGHT + 16).dp

@Composable
fun TvTopBar(nav: Navigator, backdrop: Backdrop, first: FocusRequester, modifier: Modifier = Modifier, badges: Map<MainTab, Int> = emptyMap()) {
    val theme = LocalTheme.current
    val capsule = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .padding(top = TV_BAR_TOP.dp)
            .height(TV_BAR_HEIGHT.dp)
            .testTag("tvTopBar")
            .floatingGlass(capsule, fill = barFill(theme, backdrop), backdrop = backdrop)
            // Wer von unten in die Leiste kommt, landet auf dem Reiter, auf dem er zuletzt war (dem gewaehlten; Apple: defaultFocus), nicht auf dem
            // naechstgelegenen: sonst wechselte der Reiter, nur weil der Fokus aus einer Karte nach oben ging
            .focusRestorer(first)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { t ->
            TvTabItem(t, t == nav.tab, badges[t] ?: 0, if (t == nav.tab) Modifier.focusRequester(first) else Modifier,
                onFocus = { if (nav.tab != t) nav.select(t) }) { nav.select(t) }
        }
        ProfileButton(inTopBar = true)
    }
}

@Composable
private fun TvTabItem(tab: MainTab, selected: Boolean, badge: Int, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) Motion.FOCUS_SCALE else 1f, Motion.focus(), label = "tvTabScale")
    val fill by animateColorAsState(
        when { focused -> Color.White; selected -> theme.text.copy(alpha = 0.18f); else -> Color.Transparent }, Motion.focus(), label = "tvTabFill")
    val ink by animateColorAsState(if (focused) Color.Black else theme.text, Motion.focus(), label = "tvTabInk")
    val focusNow by rememberUpdatedState(onFocus)
    LaunchedEffect(focused) {
        if (focused && !selected) { delay(TV_FOCUS_SWITCH_MS); focusNow() }
    }
    Row(
        modifier.fillMaxHeight()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(percent = 50))
            .background(fill)
            .selectable(selected, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = tab.title + if (badge > 0) ", $badge neu" else "" }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(tab.icon, null, tint = ink, modifier = Modifier.size(20.dp))
        Text(tab.title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1)
        if (badge > 0) Box(Modifier.size(18.dp).background(JcTheme.Badge, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (badge > 9) "9+" else "$badge", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}
