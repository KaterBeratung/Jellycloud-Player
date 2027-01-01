package dev.jellycloud.player.design

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.playback.DolbyMark
import kotlin.math.ceil
import kotlin.math.roundToInt

// Die eine Darstellung aller Tags (Vorlage: MediaTagView.swift der Apple-App, tags.js der Windows-App). Welche Tags ein Titel bekommt, steht in
// core/MediaTags.kt; hier nur, wie sie aussehen. Hervorgehobene Tags: dunkle Flaeche im Verlauf ihrer zwei Farben, leuchtende Kontur, helle
// Schrift, weicher Schein aussen. Der Schein ist ein einmal gerechnetes Bild (keine Unschaerfe beim Zeichnen) und gehoert nicht zum Layout.

enum class TagSize(val font: Float, val padX: Dp, val padY: Dp, val spacing: Dp, val reach: Dp) {
    /** Karten, Banner, Player. */
    COMPACT(9.5f, 7.dp, 3.dp, 4.dp, 3.5.dp),
    /** Unter dem Titel der Detailseite. */
    REGULAR(12f, 9.dp, 4.dp, 8.dp, 5.dp),
    /** Links zu IMDb und TMDB im Block "Informationen": ein Drittel hoeher als die Tags der Datei (Apple 112.9d, ExternalLinkMark.enlarged). */
    LARGE(16f, 12.dp, 5.dp, 10.dp, 6.5.dp),
}

private val CapsuleShape = RoundedCornerShape(percent = 50)

@Composable
fun MediaTagChip(tag: MediaTag, size: TagSize = TagSize.COMPACT, surface: TagSurface = TagSurface.IMAGE, short: Boolean = false) {
    val theme = LocalTheme.current
    val paint = MediaTags.paint(tag.kind)
    val style = TextStyle(fontSize = size.font.sp, fontWeight = FontWeight.Bold, lineHeight = (size.font * 1.2f).sp)
    val text = if (short) tag.short else tag.text
    val base = Modifier.testTag("tag." + tag.kind.name)
    if (paint == null) {
        val fill = when (surface) {
            TagSurface.IMAGE -> ChipFill.onImage
            TagSurface.DARK -> ChipFill.onDark
            TagSurface.PAGE -> ChipFill.onPage(theme.text)
        }
        Box(base.background(fill, CapsuleShape).padding(horizontal = size.padX, vertical = size.padY)) {
            TagText(tag, text, style, if (surface == TagSurface.PAGE) theme.text else Color.White)
        }
        return
    }
    val emphasis = MediaTags.emphasis(tag.kind, surface)
    val fillStart = rgbColor(paint.fillStart)
    val fillEnd = rgbColor(paint.fillEnd)
    val outline = Brush.horizontalGradient(listOf(rgbColor(paint.outlineStart, emphasis.outline.toFloat()), rgbColor(paint.outlineEnd, emphasis.outline.toFloat())))
    Box(
        base.drawBehind {
            val reach = size.reach.toPx()
            val glow = TagGlow.image(paint.glowStart, paint.glowEnd, this.size.width.roundToInt(), this.size.height.roundToInt(), reach, emphasis.glow)
            drawImage(glow, topLeft = Offset(-ceil(reach), -ceil(reach)))
            val o = CapsuleShape.createOutline(this.size, layoutDirection, this)
            drawOutline(o, Brush.horizontalGradient(listOf(fillStart, fillEnd)), alpha = MediaTags.FILL_OPACITY.toFloat())
            drawOutline(o, Brush.verticalGradient(0f to Color.White.copy(alpha = MediaTags.SHEEN_TOP.toFloat()), 0.5f to Color.Transparent,
                1f to Color.Black.copy(alpha = MediaTags.SHEEN_BOTTOM.toFloat())))
            val inset = 0.5.dp.toPx()
            val inner = androidx.compose.ui.geometry.Size(this.size.width - inset * 2, this.size.height - inset * 2)
            translate(inset, inset) { drawOutline(CapsuleShape.createOutline(inner, layoutDirection, this), outline, style = Stroke(1.dp.toPx())) }
        }.padding(horizontal = size.padX, vertical = size.padY),
    ) {
        TagText(tag, text, style, rgbColor(paint.ink))
    }
}

/** Schrift eines Tags. "Dolby …" traegt statt des Worts das Doppel-D (DolbyMark); der Text bleibt der ganze Name, auch fuer die Vorlesehilfen. */
@Composable
private fun TagText(tag: MediaTag, text: String, style: TextStyle, color: Color) {
    if (!tag.text.startsWith("Dolby ")) {
        Text(text, style = style, color = color, maxLines = 1, softWrap = false)
        return
    }
    // Platz: das Zeichen (26 zu 18, 0,72 hoch) und 0,3 Abstand zum Wort, unten auf der Grundlinie
    val mark = InlineTextContent(Placeholder((0.72f * DolbyMark.WIDTH / DolbyMark.HEIGHT + 0.3f).em, 0.72.em, PlaceholderVerticalAlign.AboveBaseline)) {
        Canvas(Modifier.fillMaxSize()) { drawPath(DolbyMark.path(size.height).asComposePath(), color) }
    }
    Text(
        buildAnnotatedString {
            appendInlineContent("dolby", "Dolby ")
            append(text.removePrefix("Dolby "))
        },
        inlineContent = mapOf("dolby" to mark), style = style, color = color, maxLines = 1, softWrap = false,
    )
}

/** Der Schein eines Tags als fertiges Bild, einmal je Farbe, Groesse und Staerke gerechnet (weich auslaufend, ohne Stufen). */
private object TagGlow {
    private data class Key(val start: Int, val end: Int, val w: Int, val h: Int, val reach: Int, val opacity: Int)
    private val cache = LruCache<Key, ImageBitmap>(256)

    fun image(start: Int, end: Int, width: Int, height: Int, reach: Float, opacity: Double): ImageBitmap {
        val r = ceil(reach).toInt()
        val key = Key(start, end, width, height, r, (opacity * 100).roundToInt())
        cache.get(key)?.let { return it }
        val w = maxOf(1, width + 2 * r)
        val h = maxOf(1, height + 2 * r)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val body = RectF(r.toFloat(), r.toFloat(), (r + width).toFloat(), (r + height).toFloat())
        val radius = height / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // 1. Form des Scheins: zwei weiche Schatten der Kapsel, ein enger heller und ein weiter schwacher
        for ((blur, alpha) in listOf(reach * 0.45f to 1f, reach * 0.9f to 0.75f)) {
            if (blur <= 0f) continue
            p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            p.color = android.graphics.Color.WHITE
            p.alpha = (alpha * 255).roundToInt()
            canvas.drawRoundRect(body, radius, radius, p)
        }
        // 2. Unter dem Tag selbst liegt nichts
        p.maskFilter = null
        p.alpha = 255
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        val inner = RectF(body.left + 0.5f, body.top + 0.5f, body.right - 0.5f, body.bottom - 0.5f)
        canvas.drawRoundRect(inner, radius, radius, p)
        // 3. Die zwei Farben darueber, nur wo Schein ist
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val a = (opacity * 255).roundToInt().coerceIn(0, 255) shl 24
        p.shader = LinearGradient(body.left, 0f, body.right, 0f, a or start, a or end, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        return bitmap.asImageBitmap().also { cache.put(key, it) }
    }
}

/**
 * Eine Reihe von Tags in ihrer Rangfolge. Reicht der Platz nicht, fallen die hinteren weg (die hoeher eingestuften bleiben). `leading` steht
 * vor den Tags und bleibt immer (die Marke "Gesehen" der Detailseite). Fuer die Bedienungshilfen eine Angabe mit allen gezeigten Tags.
 * `concealed`: Tags, die ihren Platz schon einnehmen, aber noch nicht zu sehen sind (Wiedergabe-Tag, bis der Server geantwortet hat); sie blenden
 * ein, ohne dass sich etwas verschiebt (Apple `MediaTagItem.hidden`).
 */
@Composable
fun MediaTagRow(
    tags: List<MediaTag>,
    modifier: Modifier = Modifier,
    limit: Int? = null,
    size: TagSize = TagSize.COMPACT,
    surface: TagSurface = TagSurface.IMAGE,
    short: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    concealed: (MediaTag) -> Boolean = { false },
) {
    val shown = if (limit != null) tags.take(limit) else tags
    if (shown.isEmpty() && leading == null) return
    val reduced = LocalMotionReduced.current
    CappedFontScale {
        Layout(
            content = {
                leading?.invoke()
                shown.forEach { tag ->
                    val hidden = concealed(tag)
                    val alpha by animateFloatAsState(if (hidden) 0f else 1f, if (reduced) snap() else Motion.fade(), label = "tag")
                    Box(Modifier.graphicsLayer { this.alpha = alpha }) { MediaTagChip(tag, size, surface, short) }
                }
            },
            modifier = modifier.clearAndSetSemantics { contentDescription = shown.filterNot(concealed).joinToString(", ") { it.text } },
        ) { measurables, constraints ->
            val gap = size.spacing.roundToPx()
            val loose = constraints.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity)
            val placeables = measurables.map { it.measure(loose) }
            val max = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
            var used = 0
            var count = 0
            for ((i, p) in placeables.withIndex()) {
                val next = used + (if (i > 0) gap else 0) + p.width
                val isLeading = leading != null && i == 0
                if (next > max && !isLeading) break
                used = next
                count++
            }
            val height = placeables.take(count).maxOfOrNull { it.height } ?: 0
            layout(minOf(used, max).coerceAtLeast(constraints.minWidth), height) {
                var x = 0
                for (i in 0 until count) {
                    val p = placeables[i]
                    p.place(x, (height - p.height) / 2)
                    x += p.width + gap
                }
            }
        }
    }
}
