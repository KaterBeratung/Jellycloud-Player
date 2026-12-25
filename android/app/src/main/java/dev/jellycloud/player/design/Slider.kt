package dev.jellycloud.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Regler von Material 3 in Schritten von `step` (ohne Stufenpunkte): `onChange` waehrend des Ziehens, `onFinished` beim Loslassen; ein leichter Ruck
 * je Schritt. Fuer TalkBack ein Regler mit Namen und Wert; die Pfeiltasten (Fernbedienung, Tastatur) gehen je einen Schritt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JcSlider(
    value: Int, onChange: (Int) -> Unit, onFinished: () -> Unit, label: String, valueText: String,
    modifier: Modifier = Modifier, range: IntRange = 0..100, step: Int = 5, enabled: Boolean = true,
    /** Statt der gefuellten Spur ein Verlauf ueber die ganze Spur (Farbwaehler: Farbton, Saettigung, Helligkeit). */
    trackBrush: Brush? = null,
) {
    val haptic = LocalHapticFeedback.current
    val current = rememberUpdatedState(value)
    val change = rememberUpdatedState(onChange)
    val interaction = remember { MutableInteractionSource() }
    val stops = ((range.last - range.first) / step.coerceAtLeast(1) - 1).coerceAtLeast(0)
    fun snap(v: Float) = (((v - range.first) / step).roundToInt() * step + range.first).coerceIn(range.first, range.last)
    // Ohne Stufenpunkte: die Punkte von 20 Schritten machten die Spur unruhig
    val colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
        disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent)
    Slider(
        value = value.toFloat(),
        onValueChange = { v ->
            val s = snap(v)
            if (s != current.value) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                change.value(s)
            }
        },
        modifier = modifier.fillMaxWidth().then(if (LocalLayout.current.isTV) Modifier.leavesVertically() else Modifier).semantics {
            contentDescription = label
            stateDescription = valueText
        },
        enabled = enabled,
        onValueChangeFinished = onFinished,
        colors = colors,
        interactionSource = interaction,
        steps = stops,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        track = { state ->
            if (trackBrush != null) Box(Modifier.fillMaxWidth().height(12.dp).background(trackBrush, RoundedCornerShape(50)))
            else SliderDefaults.Track(sliderState = state, enabled = enabled, colors = colors)
        },
    )
}

/**
 * Fernbedienung: links und rechts stellen den Regler ein, hoch und runter verlassen ihn. Der Regler von Material nimmt alle vier Richtungen (auch ihr
 * Loslassen); bis 1.2.127 blieb der Fokus darin gefangen, und nur "Zurueck" half.
 */
@Composable
private fun Modifier.leavesVertically(): Modifier {
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        val way = when (e.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            else -> return@onPreviewKeyEvent false
        }
        if (e.type == KeyEventType.KeyDown) focus.moveFocus(way)
        true
    }
}
