package dev.jellycloud.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Regler im Stil der Schalter (Controls.kt): Spur 6 dp, gefuellt in kraeftigem Gruen, weisser runder Knopf mit Schatten; ohne Stufenpunkte. Ziehen oder
 * Tippen setzt den Wert in Schritten von `step`; `onChange` waehrend des Ziehens, `onFinished` beim Loslassen. Fuer TalkBack ein Regler mit Wert und
 * Stellaktion.
 */
@Composable
fun JcSlider(
    value: Int, onChange: (Int) -> Unit, onFinished: () -> Unit, label: String, valueText: String,
    modifier: Modifier = Modifier, range: IntRange = 0..100, step: Int = 5, enabled: Boolean = true,
    /** Statt der gefuellten Spur ein Verlauf ueber die ganze Spur (Farbwaehler: Farbton, Saettigung, Helligkeit). */
    trackBrush: Brush? = null,
) {
    val theme = LocalTheme.current
    val haptic = LocalHapticFeedback.current
    val current = rememberUpdatedState(value)
    val change = rememberUpdatedState(onChange)
    val finish = rememberUpdatedState(onFinished)
    val thumb = 24.dp
    val span = (range.last - range.first).coerceAtLeast(1)
    fun snap(v: Float) = ((v / step).roundToInt() * step).coerceIn(range.first, range.last)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(36.dp).alpha(if (enabled) 1f else 0.45f)
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), span / step - 1)
                if (enabled) setProgress { target -> change.value(snap(target)); finish.value(); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val track = maxWidth - thumb
        val widthPx = with(density) { track.toPx() }.coerceAtLeast(1f)
        val halfThumb = with(density) { (thumb / 2).toPx() }
        fun at(x: Float) = snap(range.first + (x - halfThumb).coerceIn(0f, widthPx) / widthPx * span)
        fun set(v: Int) { if (v != current.value) { haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); change.value(v) } }
        val share = (value - range.first).toFloat() / span
        Box(
            Modifier.fillMaxWidth().height(36.dp)
                .then(if (!enabled) Modifier else Modifier
                    .pointerInput(widthPx) { detectTapGestures { set(at(it.x)); finish.value() } }
                    .pointerInput(widthPx) {
                        detectHorizontalDragGestures(onDragEnd = { finish.value() }, onDragCancel = { finish.value() }) { change, _ ->
                            change.consume(); set(at(change.position.x))
                        }
                    }),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (trackBrush != null) {
                Box(Modifier.offset(x = thumb / 2).width(track).height(10.dp).background(trackBrush, RoundedCornerShape(50)))
            } else {
                Box(Modifier.offset(x = thumb / 2).width(track).height(6.dp).background(theme.surface3, RoundedCornerShape(50)))
                Box(Modifier.offset(x = thumb / 2).width(track * share).height(6.dp).background(JcTheme.SwitchOn, RoundedCornerShape(50)))
            }
            Box(Modifier.offset(x = track * share).size(thumb).shadow(3.dp, CircleShape).background(Color.White, CircleShape))
        }
    }
}
