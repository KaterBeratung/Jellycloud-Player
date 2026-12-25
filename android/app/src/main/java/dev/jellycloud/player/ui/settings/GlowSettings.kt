package dev.jellycloud.player.ui.settings

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ripple
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import dev.jellycloud.player.design.AppSheet
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.design.pressFeedback
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Glow
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSlider
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.design.rgbColor
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.coroutines.launch

// Einstellungen des Ambient Glow (Vorlage: GlowSettings.swift der Apple-App): allgemein Intensitaet (0 % = aus), Verlauf oder Einzelfarbe mit den
// vorgegebenen Farben, je Bereich eine eigene Einstellung, Zuruecksetzen. Die Seite selbst traegt den Glow der Einstellungen und zeigt die Wahl sofort.

private fun AppModel.saveGlow(change: (AppPrefs) -> AppPrefs) = viewModelScope.launch { settings.update(change) }

/** Abschnitte fuer ein Ziel: allgemein (`target` null) oder ein Bereich mit eigener Einstellung. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlowControls(target: Glow.Scope?) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val prefs by model.prefs.collectAsState()
    val fields = Glow.fields(prefs, target)
    // Der Regler zeigt waehrend des Ziehens seinen Wert; gespeichert wird beim Loslassen (kein Schreiben je Bild). Er behaelt ihn, bis der gespeicherte
    // da ist: bis 1.2.127 sprang er beim Loslassen kurz auf den alten zurueck
    var dragging by remember(target, fields.intensity) { mutableFloatStateOf(-1f) }
    val shown = if (dragging >= 0f) dragging.toInt() else fields.intensity
    SettingsGroup(if (fields.gradient) stringResource(R.string.glow_gradient_note) else stringResource(R.string.glow_single_note)) {
        Column(Modifier.fillMaxWidth().settingsBlock().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.intensity), style = MaterialTheme.typography.bodyLarge, color = theme.text, modifier = Modifier.weight(1f))
                Text(if (shown == 0) stringResource(R.string.off) else stringResource(R.string.percent, shown), style = MaterialTheme.typography.bodyMedium, color = theme.muted)
            }
            JcSlider(shown, { dragging = it.toFloat() }, {
                val v = dragging.toInt()
                if (v >= 0) model.saveGlow { Glow.setIntensity(it, target, v) }
            }, label = stringResource(R.string.intensity), valueText = if (shown == 0) stringResource(R.string.off) else stringResource(R.string.percent_spoken, shown))
        }
        PlainDivider()
        Box(Modifier.fillMaxWidth().settingsBlock().padding(16.dp)) {
            Segmented(listOf(true to stringResource(R.string.glow_gradient), false to stringResource(R.string.glow_single)), fields.gradient, { on -> model.saveGlow { Glow.setGradient(it, target, on) } })
        }
        PlainDivider()
        FlowRow(Modifier.fillMaxWidth().settingsBlock().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (fields.gradient) {
                val chosen = Glow.presetGradient(prefs, target)?.id
                Glow.GRADIENTS.forEach { p ->
                    Swatch(listOf(rgbColor(p.from), rgbColor(p.to)), p.title, p.id == chosen) {
                        model.saveGlow { Glow.setPreset(it, target, p.id) }
                    }
                }
            } else {
                val chosen = Glow.presetColor(prefs, target)
                Glow.COLORS.forEach { (id, rgb) ->
                    Swatch(listOf(rgbColor(rgb)), Glow.COLOR_TITLES[id] ?: id, id == chosen) {
                        model.saveGlow { Glow.setColor(it, target, id) }
                    }
                }
            }
        }
        // Eigene Farben (Apple: Farbwaehler des Systems; Android hat keinen, daher ein eigener, `ColorPickerSheet`)
        PlainDivider()
        if (fields.gradient) {
            OwnColorRow(stringResource(R.string.glow_first_color), hexRgb(fields.firstHex)) { hex -> model.saveGlow { Glow.setFirstHex(it, target, hex) } }
            PlainDivider()
            OwnColorRow(stringResource(R.string.glow_second_color), hexRgb(fields.secondHex)) { hex -> model.saveGlow { Glow.setSecondHex(it, target, hex) } }
        } else {
            val own = hexRgb(fields.customHex)
            OwnColorRow(stringResource(R.string.glow_own_color), own ?: Glow.COLORS[fields.color], chosen = own != null) { hex -> model.saveGlow { Glow.setCustomHex(it, target, hex) } }
        }
    }
}

private fun hexRgb(hex: String?): Int? = Glow.normHex(hex).takeIf { it.isNotEmpty() }?.drop(1)?.toInt(16)

/** Zeile einer eigenen Farbe: Name, die Farbe als Kreis; antippen oeffnet den Farbwaehler. `chosen`: die eigene Farbe gilt gerade. */
@Composable
private fun OwnColorRow(title: String, rgb: Int?, chosen: Boolean = true, pick: (String) -> Unit) {
    val theme = LocalTheme.current
    var open by rememberSaveable { mutableStateOf(false) }
    val current = rgb ?: Glow.COLORS.getValue("purple")
    val state = if (chosen) stringResource(R.string.color_chosen, Glow.hex(current)) else Glow.hex(current)
    SettingsLine(
        Modifier.rowClick(label = stringResource(R.string.choose_color)) { open = true }
            .semantics(mergeDescendants = true) { stateDescription = state },
    ) {
        val ink = LocalRowInk.current
        Text(title, style = if (LocalLayout.current.isTV) TvRowTitle else MaterialTheme.typography.bodyLarge, color = ink ?: theme.text, modifier = Modifier.weight(1f))
        Box(Modifier.size(32.dp).background(rgbColor(current), CircleShape)
            .then(if (chosen) Modifier.border(2.dp, ink ?: theme.text, CircleShape) else Modifier.border(1.dp, theme.line2, CircleShape)))
    }
    if (open) ColorPickerSheet(title, current, onClose = { open = false }) { hex -> if (hex != Glow.hex(current) || !chosen) pick(hex) }
}

/**
 * Farbwaehler (Android hat keinen des Systems): die zwoelf weiteren Farben der Apple-App, darunter Farbton, Saettigung und Helligkeit als Regler mit
 * Verlauf und das Feld fuer die Hex-Angabe. Uebernommen wird erst mit "Übernehmen"; die Vorschau oben zeigt die Wahl sofort.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPickerSheet(title: String, initial: Int, onClose: () -> Unit, onPick: (String) -> Unit) {
    val theme = LocalTheme.current
    val start = remember(initial) { FloatArray(3).also { android.graphics.Color.colorToHSV(0xff000000.toInt() or initial, it) } }
    var hue by rememberSaveable { mutableFloatStateOf(start[0]) }
    var sat by rememberSaveable { mutableFloatStateOf(start[1]) }
    var value by rememberSaveable { mutableFloatStateOf(start[2]) }
    fun rgbOf(h: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) and 0xffffff
    // Ein Wert aus Feld oder Palette gilt genau (die Umrechnung ueber Farbton, Saettigung, Helligkeit koennte ihn um eins verschieben)
    var exact by rememberSaveable { mutableStateOf<Int?>(initial) }
    val rgb = exact ?: rgbOf(hue, sat, value)
    var hexText by rememberSaveable { mutableStateOf(Glow.hex(initial)) }
    fun take(c: Int, keepText: Boolean = false) {
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(0xff000000.toInt() or c, it) }
        hue = hsv[0]; sat = hsv[1]; value = hsv[2]; exact = c
        if (!keepText) hexText = Glow.hex(c)
    }
    fun moved() { exact = null; hexText = Glow.hex(rgbOf(hue, sat, value)) }
    AppSheet(onClose) { close ->
        // Zu hoch fuer den Bildschirm (Querformat, grosse Schrift) rollt der Inhalt: "Übernehmen" steht unten
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val preview = stringResource(R.string.color_preview, Glow.hex(rgb))
                Box(Modifier.size(48.dp).background(rgbColor(rgb), CircleShape).border(1.dp, theme.line2, CircleShape)
                    .semantics { contentDescription = preview })
                Text(title, style = MaterialTheme.typography.titleLarge, color = theme.text, modifier = Modifier.weight(1f).semantics { heading() })
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Glow.PALETTE.forEachIndexed { i, c ->
                    Swatch(listOf(rgbColor(c)), Glow.PALETTE_NAMES[i], c == rgb) { take(c) }
                }
            }
            val hues = remember { Brush.horizontalGradient((0..6).map { rgbColor(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f % 360f, 1f, 1f)) and 0xffffff) }) }
            PickerSlider(stringResource(R.string.hue), "${hue.toInt()}°", hue.toInt(), 0..359, hues) { hue = it.toFloat(); moved() }
            PickerSlider(stringResource(R.string.saturation), stringResource(R.string.percent, (sat * 100).toInt()), (sat * 100).toInt(), 0..100,
                Brush.horizontalGradient(listOf(rgbColor(rgbOf(hue, 0f, value)), rgbColor(rgbOf(hue, 1f, value))))) { sat = it / 100f; moved() }
            PickerSlider(stringResource(R.string.brightness), stringResource(R.string.percent, (value * 100).toInt()), (value * 100).toInt(), 0..100,
                Brush.horizontalGradient(listOf(Color.Black, rgbColor(rgbOf(hue, sat, 1f))))) { value = it / 100f; moved() }
            dev.jellycloud.player.design.CapsuleField(hexText, { t ->
                hexText = t
                hexRgb(t)?.let { c -> take(c, keepText = true) }
            }, placeholder = "#5e3abe", label = stringResource(R.string.hex_color), invalid = hexRgb(hexText) == null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false,
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                dev.jellycloud.player.design.SecondaryButton(stringResource(R.string.cancel), close, Modifier.weight(1f), fullWidth = true)
                dev.jellycloud.player.design.PrimaryButton(stringResource(R.string.apply), { close(); onPick(Glow.hex(rgb)) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PickerSlider(label: String, valueText: String, value: Int, range: IntRange, brush: Brush, onChange: (Int) -> Unit) {
    val theme = LocalTheme.current
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = theme.text, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = theme.muted)
        }
        JcSlider(value, onChange, {}, label = label, valueText = valueText, range = range, step = 1, trackBrush = brush)
    }
}

/** Farbe (oder Verlauf) zur Wahl: Akzentfarbe, Ambient Glow, Farbwaehler. Gewaehlt mit Rand und Haken, auf hellen Farben dunkel. */
@Composable
internal fun Swatch(colors: List<Color>, name: String, selected: Boolean, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val light = colors.map { it.luminance() }.average() > 0.42
    Box(
        Modifier.size(44.dp).pressFeedback(interaction, fade = false, focusShape = CircleShape).clip(CircleShape)
            .background(Brush.linearGradient(listOf(colors.first(), colors.last())))
            .then(if (selected) Modifier.border(2.dp, theme.text, CircleShape) else Modifier)
            .clickable(interaction, ripple(), role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) { if (selected) Icon(JcIcons.Check, null, tint = if (light) Color(0xff12131a) else Color.White, modifier = Modifier.size(18.dp)) }
}

/** Abschnitt "Ambient Glow" unter Erscheinungsbild: allgemein, die Bereiche, Zuruecksetzen. */
@Composable
fun GlowSection() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val prefs by model.prefs.collectAsState()
    val lastArea = remember { FocusRequester() }
    SectionTitle("Ambient Glow")
    GlowControls(null)
    SectionTitle(stringResource(R.string.glow_areas))
    SettingsGroup(stringResource(R.string.glow_areas_note)) {
        Glow.Scope.entries.forEachIndexed { i, scope ->
            if (i > 0) PlainDivider()
            val own = Glow.area(prefs, scope).own
            InfoRowButton(scope.title, if (own) Glow.area(prefs, scope).intensity.let { if (it == 0) stringResource(R.string.glow_own_off) else stringResource(R.string.glow_own_value, it) } else stringResource(R.string.glow_general),
                Modifier.focusMemorySlot("glow-" + scope.id).then(if (i == Glow.Scope.entries.lastIndex) Modifier.focusRequester(lastArea) else Modifier)) {
                nav.push(Page.SettingsGlowArea(scope.id))
            }
        }
    }
    if (!Glow.isStandard(prefs)) {
        SettingsGroup {
            SettingsRow(stringResource(R.string.glow_reset), icon = JcIcons.Refresh, onClick = {
                // Die Zeile geht mit dem Druck: den Fokus des Fernsehers bekommt die darueber, sonst fiele er aus der Seite
                runCatching { lastArea.requestFocus() }
                model.saveGlow { Glow.reset(it) }
            })
        }
    }
}

/** Eine Zeile mit Wert darunter, die eine Seite oeffnet (Fernseher: der Wert rechts mit dem Pfeil). `modifier` steht vor dem Knopf der Zeile. */
@Composable
private fun InfoRowButton(title: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalLayout.current.isTV
    SettingsLine(modifier.rowClick(onClick = onClick), twoLine = true) {
        if (tv) TvLinkLabel(title, value) else RowText(title, value, Modifier.weight(1f))
    }
}

/** Seite eines Bereichs: eigene Einstellung an oder aus, dann dieselben Regler wie allgemein. */
@Composable
fun GlowAreaPage(page: Page.SettingsGlowArea) {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val scope = Glow.Scope.of(page.scope) ?: return
    val own = Glow.area(prefs, scope).own
    SettingsScaffold(scope.title, SettingsCategory.APPEARANCE.aside()) {
        SettingsGroup(scope.detail) {
            ToggleRow(stringResource(R.string.glow_own_setting), own, { on -> model.saveGlow { Glow.setAreaOwn(it, scope, on) } },
                detail = if (own) stringResource(R.string.glow_own_detail) else stringResource(R.string.glow_follows))
        }
        if (own) GlowControls(scope)
    }
}
