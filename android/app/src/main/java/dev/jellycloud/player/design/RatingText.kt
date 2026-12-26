package dev.jellycloud.player.design

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em

private const val STAR = '★'
private val PLACE = Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)

/**
 * Angabenzeile mit Bewertung ("2024 · ★ 8.1", `Format.rating`): der Stern ist das Zeichen der App, nicht das der Systemschrift (wie Apple `Format.swift` und
 * Windows). Der Text selbst bleibt, wie er ist, auch vorgelesen.
 */
@Composable
internal fun RatingText(text: CharSequence, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, softWrap: Boolean = true,
    overflow: TextOverflow = TextOverflow.Clip) {
    val at = text.indexOf(STAR)
    val line = buildAnnotatedString {
        append(if (at < 0) text else text.subSequence(0, at))
        if (at < 0) return@buildAnnotatedString
        appendInlineContent("star", STAR.toString())
        append(text.subSequence(at + 1, text.length))
    }
    Text(line, style = style, color = color, modifier = modifier, maxLines = maxLines, softWrap = softWrap, overflow = overflow,
        inlineContent = mapOf("star" to InlineTextContent(PLACE) { Icon(JcIcons.Star, null, Modifier.fillMaxSize(), tint = color) }))
}

/** Breite der Zeile, wie [RatingText] sie zeichnet. */
internal fun TextMeasurer.ratingWidth(text: CharSequence, style: TextStyle): Int {
    val at = text.indexOf(STAR)
    return measure(buildAnnotatedString { append(text) }, style, softWrap = false, maxLines = 1, placeholders = if (at < 0) emptyList() else listOf(AnnotatedString.Range(PLACE, at, at + 1))).size.width
}
