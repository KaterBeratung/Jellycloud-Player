package dev.jellycloud.player.design

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Knoepfe der App im Stil von Android (Material 3, Plan 8 M1): Hauptknopf gefuellt in der Akzentfarbe, zweiter Knopf tonal, Symbolknoepfe rund
// (tonal oder ohne Flaeche in Kopfzeilen), Textknopf. Beim Tippen die Welle von Material; mit dem Fokus (Fernbedienung, Tastatur) wachsen sie leicht
// und bekommen einen hellen Rand (`pressFeedback` ohne Druckskalierung).

/** Hoehe der Knoepfe: breite Hauptknoepfe 52 (Detailseite, Formulare), sonst 48 (Mindestgroesse zum Beruehren). */
private val WideHeight = 52.dp
private val ButtonHeight = 48.dp

/**
 * Hauptknopf: gefuellt in der Akzentfarbe, Schrift in der passenden Farbe (dunkel auf hellem Akzent). `large`: so gross wie "Abspielen" auf der Detailseite
 * (`PrimaryContentButton`), auch wenn er nur so breit ist wie sein Text.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
    enabled: Boolean = true,
    busy: Boolean = false,
    icon: ImageVector? = null,
    large: Boolean = fullWidth,
) {
    if (LocalLayout.current.isTV) {
        // Waehrend `busy` bleibt der Knopf bedienbar, ein Druck geht verloren (seit 1.2.79): gesperrt verloere er den Fokus, und der naechste Druck
        // der Fernbedienung fiele ins Leere (Apple TV, "Problem melden")
        TvButton(text, icon, { if (!busy) onClick() }, modifier.primaryFocus(enabled && !busy), enabled, busy, danger = false, primary = true)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.primaryFocus(enabled && !busy).buttonFrame(interaction, fullWidth, large),
        enabled = enabled && !busy,
        interactionSource = interaction,
        contentPadding = ButtonPadding,
    ) { ButtonContent(text, icon, busy, large) }
}

/**
 * Hauptknopf mit eigenem Inhalt, so breit wie dieser (mindestens `minWidth`): "Abspielen" der Detailseite mit Folge, Balken und Restzeit (Apple
 * `PlayButtonLabel`, Build 112). Fuer die Bedienungshilfen gilt `description` (in Worten, "Fortsetzen ab 12:40") mit `state` ("noch 47 Min."), nicht
 * der gezeichnete Inhalt. Nur Handy und Tablet; der Fernseher nimmt `PrimaryButton`.
 */
@Composable
fun PrimaryContentButton(
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    state: String? = null,
    enabled: Boolean = true,
    minWidth: Dp = 0.dp,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.primaryFocus(enabled).pressFeedback(interaction, scale = 1f, fade = false)
            .heightIn(min = WideHeight).widthIn(min = minWidth)
            .semantics { contentDescription = description; if (state != null) stateDescription = state },
        enabled = enabled,
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
    ) {
        CappedFontScale {
            Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                ProvideTextStyle(MaterialTheme.typography.titleMedium) { content() }
            }
        }
    }
}

/** Zweiter Knopf: tonal (Akzent leicht in die Flaeche gemischt). `danger`: zerstoererische Aktion (Abmelden, Ablehnen) in Rot. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    danger: Boolean = false,
    icon: ImageVector? = null,
) {
    if (LocalLayout.current.isTV) {
        // Waehrend `busy` bedienbar ohne Wirkung, wie der Hauptknopf (der Fokus bleibt)
        TvButton(text, icon, { if (!busy) onClick() }, modifier, enabled, busy, danger)
        return
    }
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick,
        modifier = modifier.buttonFrame(interaction, fullWidth),
        enabled = enabled && !busy,
        interactionSource = interaction,
        contentPadding = ButtonPadding,
        colors = if (danger) ButtonDefaults.filledTonalButtonColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer)
        else ButtonDefaults.filledTonalButtonColors(),
    ) { ButtonContent(text, icon, busy, fullWidth) }
}

private val ButtonPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)

/** Hoehe der Knoepfe auf dem Fernseher (Google TV: 40, Kapsel); nie ueber die ganze Breite. */
private val TvButtonHeight = 40.dp

/**
 * Fernseher: Knopf einer Auswahl (Fassung, Ton, Untertitel, Staffel) mit Beschriftung und Wert in einer Zeile; oeffnet die Glaskarte am Knopf.
 * Ohne Beschriftung (`label` leer) mit `icon` davor: die Staffelwahl neben "Folgen" (Apple TV `selectorMenu`, compact).
 */
@Composable
fun TvChoiceButton(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val theme = LocalTheme.current
    TvSurface(onClick, modifier.heightIn(min = TvButtonHeight).widthIn(max = 320.dp), true, CircleShape, TvFocus.BUTTON, TvFill, theme.text) { ink ->
        Row(Modifier.padding(start = if (icon != null) 16.dp else 20.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
            if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.titleSmall, color = ink.copy(alpha = 0.7f), maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(JcIcons.ChevronDown, null, tint = ink, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * Knopf auf dem Fernseher: Kapsel mit 10 % Weiss, mit dem Fokus weiss; `danger` in Rot (mit dem Fokus rot gefuellt). `primary`: der Hauptknopf ist
 * immer weiss mit dunkler Schrift wie "Abspielen" der TV-App von Apple (Apple TV `PrimaryButtonStyle`, Plan-Apple-B118 TV2); den Fokus zeigt er durch
 * Groesse und Schatten (`PrimaryLift`: 1,08).
 */
@Composable
private fun TvButton(
    text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, busy: Boolean, danger: Boolean, primary: Boolean = false,
) {
    val theme = LocalTheme.current
    val scheme = MaterialTheme.colorScheme
    // Waehrend `busy` steht der Knopf voll da, auch wenn die Seite ihn solange sperrt
    TvSurface(
        onClick, modifier.heightIn(min = TvButtonHeight), enabled || busy, CircleShape, if (primary) TvFocus.PRIMARY else TvFocus.BUTTON,
        container = when { primary -> Color.White; else -> TvFill }, content = when { primary -> TvInk; danger -> scheme.error; else -> theme.text },
        focusContainer = if (danger) scheme.error else Color.White, focusContent = if (danger) scheme.onError else TvInk,
        lift = primary,
    ) { ink ->
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            else if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Runder Symbolknopf auf dem Fernseher (40): `container` ohne Fokus, mit dem Fokus weiss und etwas groesser als die Kapseln. */
@Composable
private fun TvIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, container: Color, content: Color) {
    TvSurface(onClick, modifier.size(TvButtonHeight), enabled, CircleShape, TvFocus.ICON, container, content) { ink ->
        Icon(icon, contentDescription, tint = ink, modifier = Modifier.size(20.dp))
    }
}

/** Gemeinsamer Rahmen: Fokus-Rueckmeldung, volle Breite, Hoehe. */
private fun Modifier.buttonFrame(interaction: MutableInteractionSource, fullWidth: Boolean, large: Boolean = fullWidth): Modifier =
    pressFeedback(interaction, scale = 1f, fade = false)
        .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
        .heightIn(min = if (large) WideHeight else ButtonHeight)

@Composable
private fun ButtonContent(text: String, icon: ImageVector?, busy: Boolean, large: Boolean) {
    val style: TextStyle = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge
    // Waehrend `busy` steht der Kreisel an der Stelle der Beschriftung; sie bleibt unsichtbar stehen: der Knopf behaelt seine Breite und fuer TalkBack
    // seinen Namen (bis 1.2.127 schrumpfte er auf den Kreisel)
    Box(contentAlignment = Alignment.Center) {
        CappedFontScale {
            Row(Modifier.alpha(if (busy) 0f else 1f), horizontalArrangement = Arrangement.spacedBy(ButtonDefaults.IconSpacing), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(if (large) 20.dp else ButtonDefaults.IconSize))
                Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
    }
}

/**
 * Der erste Hauptknopf einer Seite bekommt beim Oeffnen den Fokus der Fernbedienung (`FocusMemory.primary`); ging die Seite auf, als es ihn noch
 * nicht gab oder er noch nicht waehlbar war (sie lud, etwa die naechste Folge einer Serie), nimmt er ihn, sobald er erscheint bzw. waehlbar wird.
 * Auch fuer eine Seite ohne Hauptknopf, auf der der Fokus nicht beim ersten Element beginnen soll (Mitteilungen: die erste Mitteilung, nicht die
 * Zeilen "Alle ..." darueber).
 */
@Composable
internal fun Modifier.primaryFocus(enabled: Boolean = true): Modifier {
    val memory = LocalFocusMemory.current ?: return this
    val focus = remember { FocusRequester() }
    DisposableEffect(memory) {
        if (memory.primary == null) memory.primary = focus
        onDispose { if (memory.primary === focus) memory.primary = null }
    }
    LaunchedEffect(memory.wantsPrimary, enabled) {
        if (memory.wantsPrimary && enabled && memory.primary === focus) {
            withFrameNanos { }
            if (runCatching { focus.requestFocus() }.getOrDefault(false)) memory.wantsPrimary = false
        }
    }
    return focusRequester(focus)
}

/**
 * Fuer Eingabefelder: hat eines den Fokus, wartet der Hauptknopf der Seite nicht mehr auf ihn (`primaryFocus`). Bis 1.2.127 wurde er mit dem ersten
 * Zeichen waehlbar (Adresse von Seerr) und nahm dem Feld am Fernseher mitten im Wort den Fokus.
 */
@Composable
internal fun Modifier.endsPrimaryWait(): Modifier {
    val memory = LocalFocusMemory.current ?: return this
    return onFocusChanged { if (it.hasFocus) memory.wantsPrimary = false }
}

/**
 * Runder Symbolknopf mit tonaler Flaeche (Favorit, Gesehen, Mehr ...). `selected`: eingeschaltet (gefuellt in der Akzentfarbe). `shade`: Flaeche
 * ueber Bildern (dunkler Schleier, Symbol weiss).
 */
@Composable
fun TonalIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    shade: Color? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    if (LocalLayout.current.isTV) {
        TvIconButton(icon, contentDescription, onClick, modifier, enabled,
            container = if (selected) scheme.primary else shade ?: TvFill, content = tint ?: if (selected) scheme.onPrimary else LocalTheme.current.text)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val container = when {
        selected -> scheme.primary
        shade != null -> shade
        else -> scheme.secondaryContainer
    }
    val content = tint ?: when {
        selected -> scheme.onPrimary
        shade != null -> Color.White
        else -> scheme.onSecondaryContainer
    }
    androidx.compose.material3.FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.pressFeedback(interaction, scale = 1f, fade = false, focusShape = CircleShape).size(size),
        enabled = enabled,
        shape = CircleShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = container, contentColor = content),
        interactionSource = interaction,
    ) { Icon(icon, contentDescription, Modifier.size(iconSize)) }
}

/** Symbolknopf ohne Flaeche (Kopfzeilen: Zurueck, Mehr, Werkzeuge), wie in der oberen Leiste von Android. `selected`: tonal hinterlegt. */
@Composable
fun PlainIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    tint: Color? = null,
) {
    val scheme = MaterialTheme.colorScheme
    if (LocalLayout.current.isTV) {
        TvIconButton(icon, contentDescription, onClick, modifier, enabled,
            container = if (selected) TvFill else Color.Transparent, content = tint ?: LocalTheme.current.text)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = modifier.pressFeedback(interaction, scale = 1f, fade = false, focusShape = CircleShape).size(48.dp),
        enabled = enabled,
        colors = if (selected) IconButtonDefaults.iconButtonColors(containerColor = scheme.secondaryContainer, contentColor = scheme.onSecondaryContainer)
        else IconButtonDefaults.iconButtonColors(contentColor = tint ?: scheme.onSurface),
        interactionSource = interaction,
    ) { Icon(icon, contentDescription, Modifier.size(24.dp)) }
}

/** Zurueck-Pfeil von Android in einer Kopfzeile. Auf dem Fernseher keiner: dort ist Zurueck die Taste der Fernbedienung (Google TV). */
@Composable
fun BackArrowButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (LocalLayout.current.isTV) return
    PlainIconButton(JcIcons.ArrowBack, stringResource(R.string.back), onClick, modifier)
}

/** Zurueck-Pfeil oben links ueber Bildern (Detailseite, Person): auf dunklem Schleier, auf jedem Bild lesbar. Auf dem Fernseher keiner. */
@Composable
fun ImageBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (LocalLayout.current.isTV) return
    TonalIconButton(JcIcons.ArrowBack, stringResource(R.string.back), onClick, modifier, size = 44.dp, iconSize = 22.dp, shade = Color.Black.copy(alpha = 0.4f))
}

/** Knopf als reiner Text (Kopfzeilen, "Alle anzeigen", Dialoge): Textknopf von Material in der Akzentschrift. */
@Composable
fun TextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null, enabled: Boolean = true) {
    val theme = LocalTheme.current
    if (LocalLayout.current.isTV) {
        TvSurface(onClick, modifier.heightIn(min = TvButtonHeight), enabled, CircleShape, TvFocus.BUTTON,
            container = Color.Transparent, content = color ?: theme.accentFg) { ink ->
            Text(text, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, modifier = Modifier.padding(horizontal = 16.dp))
        }
        return
    }
    val interaction = remember { MutableInteractionSource() }
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier.pressFeedback(interaction, scale = 1f, fade = false).heightIn(min = ButtonHeight),
        enabled = enabled,
        interactionSource = interaction,
        colors = ButtonDefaults.textButtonColors(contentColor = color ?: theme.accentFg),
    ) { CappedFontScale { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) } }
}
