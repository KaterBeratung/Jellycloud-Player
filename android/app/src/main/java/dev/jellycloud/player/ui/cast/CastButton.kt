package dev.jellycloud.player.ui.cast

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.CastPhase
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.ui.shell.HeaderCircleButton
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.delay

// Uebertragen auf ein Geraet mit Google Cast (Plan-Chromecast.md, Abschnitt 8), Handy und Tablet: das Symbol in jeder Kopfzeile links vom Profil und auf der
// Detailseite links von "…" (`CastButton`), das Blatt mit den Geraeten (`CastSheet`) und die Kapsel samt Karte ueber der Reiterleiste (`CastCapsule`).

/** Dauer eines Durchlaufs der Wellen beim Verbinden. */
private const val WAVES_MS = 1_600

/**
 * Das Cast-Zeichen: getrennt der Umriss, beim Verbinden laufen die Wellen vom Punkt nach aussen, verbunden ist der Rahmen gefuellt. Ohne Animationen des
 * Systems laufen sie nicht, sie stehen dann blasser da.
 */
@Composable
internal fun CastGlyph(phase: CastPhase, size: Dp, tint: Color = LocalTheme.current.text) {
    val connecting = phase == CastPhase.CONNECTING
    val fill by animateFloatAsState(if (connecting || phase == CastPhase.OFF) 0f else 1f, Motion.fade(), label = "castFill")
    Box(Modifier.size(size)) {
        Icon(JcIcons.CastFrame, null, Modifier.fillMaxSize(), tint)
        Icon(JcIcons.CastFill, null, Modifier.fillMaxSize().graphicsLayer { alpha = fill }, tint)
        if (connecting && !LocalMotionReduced.current) {
            val at by rememberInfiniteTransition(label = "castWaves").animateFloat(0f, 4f, infiniteRepeatable(tween(WAVES_MS, easing = LinearEasing)), label = "castWaves")
            JcIcons.CastWaves.forEachIndexed { i, wave ->
                // Eine nach der anderen erscheint und bleibt, bis alle stehen; der letzte Takt blendet alle zurueck
                Icon(wave, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.25f + 0.75f * minOf((at - i) * 2f, (4f - at) * 2f).coerceIn(0f, 1f) }, tint)
            }
        } else JcIcons.CastWaves.forEach { Icon(it, null, Modifier.fillMaxSize(), if (connecting) tint.copy(alpha = 0.4f) else tint) }
    }
}

/**
 * Das Symbol: immer da und immer an derselben Stelle, solange es Google Cast hier gibt (nicht ohne Google-Dienste, nicht auf dem Fernseher). `overImage`: auf
 * dunklem Schleier wie "…" der Detailseite. `introduces`: an diesem Symbol zeigt sich die Einfuehrung.
 */
@Composable
fun CastButton(overImage: Boolean = false, introduces: Boolean = false) {
    val model = LocalAppModel.current
    val cast by model.cast.state.collectAsState()
    if (!cast.available || LocalLayout.current.isTV) return
    // Gehoert zur Seite wie das Profilmenue: die Kopfzeile wird beim Wechsel vom Laden zum Inhalt neu aufgebaut
    var open by retained("cast") { mutableStateOf(false) }
    val label = cast.label(LocalContext.current)
    val show = { model.castIntroduced = true; open = true }
    Box {
        if (overImage) HeaderCircleButton(label, show, size = 44.dp) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) { CastGlyph(cast.phase, 22.dp, Color.White) }
        } else HeaderCircleButton(label, show) { CastGlyph(cast.phase, 24.dp) }
        if (introduces) CastIntro(ready = !open && cast.phase == CastPhase.OFF)
    }
    if (open) CastSheet { open = false }
}

/**
 * Einmal je Installation, sobald die Startseite steht: was das Symbol tut, als kleine Karte daran, das Symbol mit einem Ring hervorgehoben. Gemerkt mit dem
 * Erscheinen; wer das Symbol schon benutzt hat, sieht sie nicht mehr.
 */
@Composable
private fun CastIntro(ready: Boolean) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val splash = LocalStartAnimation.current
    val started by model.startReady.collectAsState()
    var open by retained("castIntro") { mutableStateOf(false) }
    LaunchedEffect(ready, splash, started) {
        if (!ready) open = false
        if (!ready || splash || !started || model.castIntroduced) return@LaunchedEffect
        delay(INTRO_DELAY_MS)
        model.castIntroduced = true
        open = true
    }
    if (open) Box(Modifier.size(48.dp).border(2.dp, theme.accentTint, CircleShape))
    AppMenu(open, { open = false }, modifier = Modifier.widthIn(max = 300.dp).testTag("castIntro")) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            Text(stringResource(R.string.casting_intro_title), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text,
                modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.casting_intro_text), style = JcType.footnote, color = theme.muted, modifier = Modifier.padding(top = 4.dp))
        }
        TextButton(stringResource(R.string.casting_intro_done), { open = false }, Modifier.align(Alignment.End).padding(end = 8.dp))
    }
}

/** Die Startseite soll erst zu sehen sein, bevor etwas auf ihr erklaert wird. */
private const val INTRO_DELAY_MS = 800L
