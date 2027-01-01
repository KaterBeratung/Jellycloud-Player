package dev.jellycloud.player.ui.home

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import dev.jellycloud.player.design.cornerText
import kotlin.math.ceil
import kotlin.math.roundToInt

// Top 10 (Vorlage: TopTenRow.swift und TopTenAura.swift der Apple-App): die Rangziffer traegt das Bild. Sie steht gross hinter dem Plakat, das sie
// seitlich ueberdeckt und seinen Schatten auf sie wirft; dunkle, deckende Fuellung, ein leuchtender Rand im Verlauf der Glow-Farbe, ein Schein an der
// Kontur und ein grosser Lichtschein dahinter. Masse aus `Rankings.metrics` (Plakat wie in den uebrigen Reihen, Ziffer 1,2 x Plakathoehe, Grundlinie auf
// der Unterkante). Schein und Lichtschein reichen nach links hinter das Plakat der Karte davor: die Reihe legt jede Karte unter die vorige (HomeRowView).

/** Fuellung der Ziffer: fast schwarz, deckend (eine Spur heller als Schwarz, damit sie vor dem AMOLED-Grund Koerper hat). */
private const val NumeralFill = 0xff060608.toInt()
/** Hoch und schmal geschnitten wie in der Apple-App ("semibold compressed"): die schmale Systemschrift. Ziffer und ihr Schein (`NumeralImages`) teilen sie. */
private val NumeralTypeface: android.graphics.Typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)

private fun rgb(c: Int, alpha: Float = 1f) = Color(Accent.r(c) / 255f, Accent.g(c) / 255f, Accent.b(c) / 255f, alpha)
private fun argb(c: Int) = android.graphics.Color.rgb(Accent.r(c), Accent.g(c), Accent.b(c))

@Composable
fun TopTenCard(rank: Int, item: BaseItem, aura: Rankings.Aura, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val m = remember(layout.posterWidth) { Rankings.metrics(layout.posterWidth.value.toInt()) }
    val image = remember(item.id, item.face, artwork) { artwork?.poster(item, maxWidth = 400) }
    val interaction = remember { MutableInteractionSource() }
    val numeralW = m.numeralWidth(rank).dp
    val posterW = m.posterW.dp
    val posterH = m.posterH.dp
    val overlap = m.overlap.dp
    val detail = Rankings.detailLine(item)
    // Was in der Ecke gezeichnet ist (Haken, Zahl, Ring; Apple 119.22), steht am Ende der Beschriftung
    val label = listOfNotNull(stringResource(R.string.top10_rank_a11y, rank, item.name.orEmpty()), detail.ifEmpty { null }, cornerText(item, ring = true)).joinToString(", ")
    Column(modifier.width(m.cardWidth(rank).dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Ziffer und Plakat uebereinander (Apple: ZStack): das Plakat beginnt `overlap` vor dem Ende des Ziffernfelds und hat seine volle Breite. Bis 1.2.57
        // standen beide in einer Zeile und das Plakat war um `overlap` nach links verschoben: die Zeile liess ihm nur die Breite ohne `overlap`, es wurde
        // schmaler als die Plakate der uebrigen Reihen und wirkte zu hoch (W3).
        Box {
            Numeral(rank, m, aura, Modifier.size(numeralW, posterH))
            // Das Plakat schiebt sich ueber die Ziffer; sein Schatten faellt auf sie. Er kommt aus dem Umriss einer Flaeche (Hoehe des Systems, kein
            // Weichzeichnen des Bildes) und liegt in der Ebene, die beim Druecken einfedert: nur das Plakat mit seinem Schatten bewegt sich, Ziffer,
            // Schein und Titel bleiben stehen (Apple 109.6, 112.1)
            Box(
                Modifier.padding(start = numeralW - overlap)
                    .cardClick(interaction, label, onClick, onLongClick)
                    .clearAndSetSemantics { contentDescription = label },
            ) {
                CardImage(image, posterW, posterH, item.name, Modifier.cardPress(interaction)
                    .shadow(9.dp, RoundedCornerShape(LocalCardRadius.current), clip = false, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))) {
                    MediaTagRow(MediaTags.card(item), Modifier.align(Alignment.BottomStart).padding(6.dp), limit = 2, short = true)
                    Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { PlayedMark(item, ring = true) }
                }
            }
        }
        Column(Modifier.padding(start = numeralW - overlap).width(posterW).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name.orEmpty(), style = JcType.cardTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = JcType.cardDetail, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Die Rangziffern als fertige Bilder (Apple: TopTenAuraImages, AuraDrawing): je Rang, Groesse, Dichte und Farben einmal gezeichnet, von beiden Reihen und
 * jedem Neuaufbau geteilt, danach nur noch gezeigt. Zwei Bilder je Ziffer:
 * - der Schein an der Kontur, wie bei Apple: die Form der Ziffer im Farbverlauf, gefuellt und um die Weite ihrer Lage nachgezogen, weichgezeichnet, in zwei
 *   Lagen (weit 0,06 und eng 0,022 der Schriftgroesse). Die Unschaerfe kommt aus `BlurMaskFilter` beim Zeichnen in ein Bild, das geht in Software auf jeder
 *   Android-Version (auf dem Bildschirm erst ab Android 9). Gerechnet mit einem Bildpunkt je dp: der Schein ist weich, vergroessert gezeigt verliert er nichts.
 * - die Ziffer selbst (Rand im Verlauf, deckende Fuellung) in der Aufloesung des Bildschirms. Bis 1.2.150 waren das zwei Textzeichnungen je Bild der
 *   Anzeige; so grosse Zeichen legt Android nicht in seinem Zeichenvorrat ab, sondern zeichnet ihren Umriss jedes Mal neu.
 */
internal object NumeralImages {
    /** Ein Bild und seine Lage in Bildpunkten des Bildschirms, vom Anfang der Grundlinie aus (links und oben negativ). */
    class Picture(val image: ImageBitmap, val left: Int, val top: Int, val width: Int, val height: Int)

    /** Schein (keiner, wenn die Farbwahl ihn ausschaltet) und Ziffer. */
    class Art(val glow: Picture?, val face: Picture)

    private val cache = object : LinkedHashMap<String, Art>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Art>?) = size > 2 * Rankings.LIMIT
    }
    /** So oft wurde gezeichnet (Tests). */
    @Volatile var rendered = 0
        private set
    /** Sigma der Unschaerfe von `BlurMaskFilter` ist rund 0,58 x Radius: so viel groesser, damit die Weite der Lage der Unschaerfe bei Apple entspricht. */
    private const val BLUR = 1.7f

    fun get(rank: Int, m: Rankings.Metrics, aura: Rankings.Aura, density: Float): Art? {
        val key = "$rank|${m.size}|$density|${aura.tone}|${aura.toneEnd}|${aura.glow}|${aura.rim}"
        synchronized(cache) { cache[key]?.let { return it } }
        val face = face(rank, m, aura, density) ?: return null
        val art = Art(if (aura.glow > 0f) glow(rank, m, aura, density) else null, face)
        synchronized(cache) { cache[key] = art; rendered++ }
        return art
    }

    private fun glow(rank: Int, m: Rankings.Metrics, aura: Rankings.Aura, density: Float): Picture? {
        val paint = paint(rank, m.size.toFloat()) // ein Bildpunkt je dp
        // so weit, dass die weite Lage ganz ausgelaufen ist (sonst stuende an flachen Kanten eine gerade Linie)
        return picture(rank, paint, aura, margin = m.bleed, scale = density) { canvas, text ->
            paint.style = android.graphics.Paint.Style.FILL_AND_STROKE
            paint.strokeJoin = android.graphics.Paint.Join.ROUND
            for ((radius, strength) in listOf(m.bloomRadius.toFloat() to 0.85f, m.glowRadius.toFloat() to 1f)) {
                paint.strokeWidth = radius
                paint.maskFilter = android.graphics.BlurMaskFilter(radius * BLUR, android.graphics.BlurMaskFilter.Blur.NORMAL)
                paint.alpha = (255 * aura.glow * strength).roundToInt().coerceIn(0, 255)
                canvas.drawText(text, 0f, 0f, paint)
            }
        }
    }

    private fun face(rank: Int, m: Rankings.Metrics, aura: Rankings.Aura, density: Float): Picture? {
        val paint = paint(rank, m.size * density)
        val rim = (m.rim * 2).toFloat() * density
        // Spitze Ecken des Rands reichen bis zum Doppelten seiner Breite ueber die Ziffer hinaus
        return picture(rank, paint, aura, margin = ceil(rim * 2).toInt(), scale = 1f) { canvas, text ->
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = rim
            paint.alpha = (255 * aura.rim).roundToInt().coerceIn(0, 255)
            canvas.drawText(text, 0f, 0f, paint)
            // Die Fuellung deckt die innere Haelfte des Rands
            paint.shader = null
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = NumeralFill
            canvas.drawText(text, 0f, 0f, paint)
        }
    }

    private fun paint(rank: Int, size: Float) = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NumeralTypeface
        textSize = size
        letterSpacing = if (rank >= 10) -0.02f else 0f
    }

    /** Ein Bild um die Ziffer mit [margin] Rand, der Pinsel mit dem Verlauf von oben links nach unten rechts ueber die Ziffer. */
    private fun picture(rank: Int, paint: android.graphics.Paint, aura: Rankings.Aura, margin: Int, scale: Float,
                        draw: (android.graphics.Canvas, String) -> Unit): Picture? {
        val text = "$rank"
        val ink = android.graphics.Rect()
        paint.getTextBounds(text, 0, text.length, ink)
        if (ink.isEmpty) return null
        val w = ink.width() + 2 * margin
        val h = ink.height() + 2 * margin
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.translate((margin - ink.left).toFloat(), (margin - ink.top).toFloat())
        paint.shader = android.graphics.LinearGradient(ink.left.toFloat(), ink.top.toFloat(), ink.right.toFloat(), ink.bottom.toFloat(),
            argb(aura.tone), argb(aura.toneEnd), android.graphics.Shader.TileMode.CLAMP)
        draw(canvas, text)
        return Picture(bitmap.asImageBitmap(), ((ink.left - margin) * scale).roundToInt(), ((ink.top - margin) * scale).roundToInt(),
            (w * scale).roundToInt(), (h * scale).roundToInt())
    }
}

/**
 * Die Rangziffer mit Lichtschein, Schein an der Kontur, Rand und deckender Fuellung (die Bedienungshilfen lesen sie mit der Karte), in einer Zeichnung. Die
 * Grundlinie liegt auf der Unterkante des Felds (die Ziffer steht auf der Unterkante des Plakats). Bis 1.2.48 waren es fuenf Textelemente, jedes eigens
 * gemessen, die drei Lagen des Scheins mit der Deckkraft ihrer Ebene (`Modifier.alpha`, nach den Regeln von Compose ueber eine Zwischenflaeche gezeichnet;
 * Apple 112.1: das Ruckeln am iPad kam von solchen Flaechen). Schein und Ziffer sind fertige Bilder (`NumeralImages`). Am Geraet nicht gemessen.
 */
@Composable
private fun Numeral(rank: Int, m: Rankings.Metrics, aura: Rankings.Aura, modifier: Modifier) {
    val density = LocalDensity.current
    val art = remember(rank, m, aura, density.density) { NumeralImages.get(rank, m, aura, density.density) }
    val posterHPx = with(density) { m.posterH.dp.toPx() }
    val haloLiftPx = with(density) { m.haloLift.dp.toPx() }
    Box(
        modifier.clearAndSetSemantics { }.drawBehind {
            // Grosser Lichtschein hinter der ganzen Ziffer; hoechstens so weit, wie die Reihe ueber und unter dem Plakat Platz laesst (breite Ziffern
            // wie die 10 reichten darueber hinaus, ihr Schein endete an einer geraden Kante)
            val radius = minOf(size.width * 0.9f + posterHPx * 0.35f, (posterHPx - haloLiftPx) * 0.5f + 66.dp.toPx())
            val center = Offset(size.width * 0.55f, haloLiftPx + (posterHPx - haloLiftPx) * 0.5f)
            if (aura.glow > 0f) drawCircle(Brush.radialGradient(0f to rgb(aura.haloTone, 0.45f * aura.glow), 0.5f to rgb(aura.haloToneEnd, 0.16f * aura.glow),
                1f to Color.Transparent, center = center, radius = radius), radius = radius, center = center)
            val baseline = size.height.roundToInt()
            art?.glow?.let { picture(it, baseline) }
            art?.face?.let { picture(it, baseline) }
        },
    )
}

private fun DrawScope.picture(p: NumeralImages.Picture, baseline: Int) =
    drawImage(p.image, dstOffset = IntOffset(p.left, baseline + p.top), dstSize = IntSize(p.width, p.height), filterQuality = FilterQuality.Medium)
