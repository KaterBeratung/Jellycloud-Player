package dev.jellycloud.player.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.AppUpdater
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.design.CappedFontScale
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvSurface
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.pressFeedback

/**
 * Gefundenes Update oben rechts (Wunsch des Nutzers vom 25.12.2026, seit 1.2.129; Windows: `update-capsule.js`): eine Glaskapsel mit "Update verfügbar"
 * und der Version darunter. Ein Druck fuehrt zu Einstellungen › Info, wo es geladen wird; sie steht, bis das Update eingespielt ist oder eine Suche keines
 * mehr findet. Bis 1.2.128 stand es nur dort. Handy und Tablet: in der Kopfzeile der Startseite, so hoch wie die Kreise daneben; Fernseher: am rechten
 * Ende der oberen Leiste (`glass`: deren Glas), so hoch wie ihre Kapsel. Reicht die Breite nicht fuer den Text, bleibt ein Kreis mit dem Symbol.
 */
@Composable
internal fun UpdateCapsule(modifier: Modifier = Modifier, glass: Modifier = Modifier) {
    val state by LocalAppModel.current.updater.state.collectAsState()
    val nav = LocalNavigator.current
    val reduced = LocalMotionReduced.current
    // Beim Ausblenden steht der letzte Stand noch da
    var last by remember { mutableStateOf(state) }
    if (state.release != null) last = state
    AnimatedVisibility(
        state.release != null, modifier,
        enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.fade()) + expandHorizontally(Motion.move(), expandFrom = Alignment.End),
        exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.fade()) + shrinkHorizontally(Motion.move(), shrinkTowards = Alignment.End),
    ) {
        val title = stringResource(when (last) {
            is AppUpdater.State.Downloading -> R.string.update_capsule_loading
            is AppUpdater.State.Installing -> R.string.update_capsule_ready
            else -> R.string.update_capsule_available
        })
        val version = "Version ${last.release?.version.orEmpty()}"
        val open = { nav.push(Page.SettingsInfo) }
        val button = Modifier.testTag("updateCapsule").semantics { contentDescription = "$title, $version" }
        if (LocalLayout.current.isTV) {
            TvSurface(open, glass.then(button), enabled = true, shape = CircleShape, focusScale = TvFocus.BUTTON, container = Color.White.copy(alpha = 0f),
                content = LocalTheme.current.text) { ink -> SymbolAndText(TV_BAR_HEIGHT.dp, title, version, ink) }
        } else {
            val press = remember { MutableInteractionSource() }
            // Die Trefferflaeche ist 48 hoch wie die der Kreise daneben, das Glas darin so hoch wie ihr Bild
            Box(button.clickable(press, null, role = Role.Button, onClick = open).padding(5.dp)) {
                SymbolAndText(38.dp, title, version, LocalTheme.current.text, Modifier.pressFeedback(press, 0.96f)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape).floatingGlass(CircleShape, elevation = 8.dp))
            }
        }
    }
}

/** Symbol und zwei Zeilen Text nebeneinander, zusammen `height` hoch; reicht die Breite nicht fuer beides, steht das Symbol allein in einem Kreis. */
@Composable
private fun SymbolAndText(height: Dp, title: String, version: String, ink: Color, modifier: Modifier = Modifier) = CappedFontScale(1.15f) {
    Layout(
        listOf(
            { Icon(JcIcons.Download, null, tint = ink, modifier = Modifier.size(18.dp)) },
            {
                Column {
                    Text(title, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1)
                    Text(version, style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.7f), maxLines = 1)
                }
            },
        ),
        modifier.clearAndSetSemantics { },
    ) { (symbols, texts), constraints ->
        val h = height.roundToPx()
        val symbol = symbols.first().measure(Constraints())
        val text = texts.first().measure(Constraints())
        val start = 12.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val whole = start + symbol.width + gap + text.width + 16.dp.roundToPx()
        val fits = whole <= constraints.maxWidth
        layout(if (fits) whole else h, h) {
            symbol.placeRelative(if (fits) start else (h - symbol.width) / 2, (h - symbol.height) / 2)
            if (fits) text.placeRelative(start + symbol.width + gap, (h - text.height) / 2)
        }
    }
}
