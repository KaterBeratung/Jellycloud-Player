package dev.jellycloud.player.ui.home

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.jellycloud.player.core.Accent
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.design.CardImage
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalCardRadius
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PlayedMark
import dev.jellycloud.player.design.cardClick
import dev.jellycloud.player.design.cardPress

// Top 10 (Vorlage: TopTenRow.swift und TopTenAura.swift der Apple-App): die Rangziffer traegt das Bild. Sie steht gross hinter dem Plakat, das sie
// seitlich ueberdeckt und seinen Schatten auf sie wirft; dunkle, deckende Fuellung, ein leuchtender Rand im Verlauf der Glow-Farbe, ein Schein an der
// Kontur und ein grosser Lichtschein dahinter. Masse aus `Rankings.metrics` (Plakat 1,12 x, Ziffer 1,2 x Plakathoehe, Grundlinie auf der Unterkante).

/** Fuellung der Ziffer: fast schwarz, deckend (eine Spur heller als Schwarz, damit sie vor dem AMOLED-Grund Koerper hat). */
private val NumeralFill = Color(0xff060608)
/** Hoch und schmal geschnitten wie in der Apple-App ("semibold compressed"): die schmale Systemschrift. */
private val NumeralFont = FontFamily(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD))

private fun rgb(c: Int, alpha: Float = 1f) = Color(Accent.r(c) / 255f, Accent.g(c) / 255f, Accent.b(c) / 255f, alpha)

@Composable
fun TopTenCard(rank: Int, item: BaseItem, aura: Rankings.Aura, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val m = remember(layout.posterWidth) { Rankings.metrics(layout.posterWidth.value.toInt()) }
    val image = remember(item.id, item.imageTags, artwork) { artwork?.poster(item, maxWidth = 400) }
    val interaction = remember { MutableInteractionSource() }
    val numeralW = m.numeralWidth(rank).dp
    val posterW = m.posterW.dp
    val posterH = m.posterH.dp
    val overlap = m.overlap.dp
    val detail = Rankings.detailLine(item)
    val label = "Platz $rank: ${item.name.orEmpty()}" + (if (detail.isNotEmpty()) ", $detail" else "")
    Column(modifier.width(m.cardWidth(rank).dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Numeral(rank, m, aura, Modifier.size(numeralW, posterH))
            // Das Plakat schiebt sich ueber die Ziffer; sein Schatten faellt nach links auf sie
            Box(
                Modifier.offset(x = -overlap)
                    .shadow(9.dp, RoundedCornerShape(LocalCardRadius.current), clip = false, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
                    .cardClick(interaction, label, onClick, onLongClick)
                    .clearAndSetSemantics { contentDescription = label },
            ) {
                CardImage(image, posterW, posterH, item.name, Modifier.cardPress(interaction)) {
                    MediaTagRow(MediaTags.cardTags(item), Modifier.align(Alignment.BottomStart).padding(6.dp), limit = 2, short = true)
                    Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { PlayedMark(item) }
                }
            }
        }
        Column(Modifier.padding(start = numeralW - overlap).width(posterW).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name.orEmpty(), style = JcType.cardTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = JcType.cardDetail, color = theme.muted, maxLines = 1)
        }
    }
}

/** Legt einen Text so, dass seine Grundlinie auf der Unterkante des Felds liegt (die Ziffer steht auf der Unterkante des Plakats). */
private fun Modifier.onBaseline() = layout { measurable, constraints ->
    val p = measurable.measure(Constraints())
    val baseline = p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
    layout(constraints.maxWidth, constraints.maxHeight) { p.place(0, constraints.maxHeight - baseline) }
}

/** Die Rangziffer mit Lichtschein, Schein an der Kontur, Rand und deckender Fuellung (die Bedienungshilfen lesen sie mit der Karte). */
@Composable
private fun Numeral(rank: Int, m: Rankings.Metrics, aura: Rankings.Aura, modifier: Modifier) {
    val density = LocalDensity.current
    val fontSize = with(density) { m.size.dp.toSp() }
    val base = TextStyle(fontFamily = NumeralFont, fontWeight = FontWeight.Bold, fontSize = fontSize, lineHeight = fontSize,
        letterSpacing = if (rank >= 10) (-0.02).em else 0.em)
    val rim = Brush.linearGradient(listOf(rgb(aura.tone), rgb(aura.toneEnd)))
    val rimPx = with(density) { (m.rim * 2).dp.toPx() }
    val glowPx = with(density) { m.glowRadius.dp.toPx() }
    val posterHPx = with(density) { m.posterH.dp.toPx() }
    val haloLiftPx = with(density) { m.haloLift.dp.toPx() }
    val text = "$rank"
    Box(
        modifier.clearAndSetSemantics { }.drawBehind {
            // Grosser Lichtschein hinter der ganzen Ziffer
            val radius = size.width * 0.9f + posterHPx * 0.35f
            val center = Offset(size.width * 0.55f, haloLiftPx + (posterHPx - haloLiftPx) * 0.5f)
            if (aura.glow > 0f) drawCircle(Brush.radialGradient(0f to rgb(aura.haloTone, 0.45f * aura.glow), 0.5f to rgb(aura.haloToneEnd, 0.16f * aura.glow),
                1f to Color.Transparent, center = center, radius = radius), radius = radius, center = center)
        },
    ) {
        // Schein an der Kontur: der Rand mehrfach, breiter und leiser (ein Weichzeichner stuende erst ab Android 12 zur Verfuegung)
        if (aura.glow > 0f) for (i in 3 downTo 1) {
            Text(text, Modifier.onBaseline().alpha(0.14f * (4 - i) * aura.glow), style = base.copy(brush = rim, drawStyle = Stroke(width = rimPx + glowPx * i)),
                maxLines = 1, softWrap = false)
        }
        Text(text, Modifier.onBaseline().alpha(aura.rim), style = base.copy(brush = rim, drawStyle = Stroke(width = rimPx)), maxLines = 1, softWrap = false)
        Text(text, Modifier.onBaseline(), style = base.copy(color = NumeralFill), maxLines = 1, softWrap = false)
    }
}
