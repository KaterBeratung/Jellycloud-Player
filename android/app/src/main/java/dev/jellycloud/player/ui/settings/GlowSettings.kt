package dev.jellycloud.player.ui.settings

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import dev.jellycloud.player.design.JcType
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
    // Der Regler zeigt waehrend des Ziehens seinen Wert; gespeichert wird beim Loslassen (kein Schreiben je Bild)
    var dragging by remember(target) { mutableFloatStateOf(-1f) }
    val shown = if (dragging >= 0f) dragging.toInt() else fields.intensity
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Intensität", style = JcType.body, color = theme.text, modifier = Modifier.weight(1f))
                Text(if (shown == 0) "Aus" else "$shown %", style = JcType.subheadline, color = theme.muted)
            }
            JcSlider(shown, { dragging = it.toFloat() }, {
                val v = dragging.toInt()
                dragging = -1f
                if (v >= 0) model.saveGlow { Glow.setIntensity(it, target, v) }
            }, label = "Intensität", valueText = if (shown == 0) "Aus" else "$shown Prozent")
        }
        PlainDivider()
        Box(Modifier.padding(14.dp)) {
            Segmented(listOf(true to "Verlauf", false to "Einzelfarbe"), fields.gradient, { on -> model.saveGlow { Glow.setGradient(it, target, on) } })
        }
        PlainDivider()
        FlowRow(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (fields.gradient) {
                val chosen = Glow.presetGradient(prefs, target)?.id
                Glow.GRADIENTS.forEach { p ->
                    Swatch(Brush.linearGradient(listOf(rgbColor(p.from), rgbColor(p.to))), p.title, p.id == chosen) {
                        model.saveGlow { Glow.setPreset(it, target, p.id) }
                    }
                }
            } else {
                val chosen = Glow.presetColor(prefs, target)
                Glow.COLORS.forEach { (id, rgb) ->
                    Swatch(Brush.linearGradient(listOf(rgbColor(rgb), rgbColor(rgb))), Glow.COLOR_TITLES[id] ?: id, id == chosen) {
                        model.saveGlow { Glow.setColor(it, target, id) }
                    }
                }
            }
        }
        // Eigene Farben (Apple: Farbwaehler des Systems; Android hat keinen, daher ein eigener, `ColorPickerSheet`)
        PlainDivider()
        if (fields.gradient) {
            OwnColorRow("Erste Farbe", hexRgb(fields.firstHex)) { hex -> model.saveGlow { Glow.setFirstHex(it, target, hex) } }
            PlainDivider()
            OwnColorRow("Zweite Farbe", hexRgb(fields.secondHex)) { hex -> model.saveGlow { Glow.setSecondHex(it, target, hex) } }
        } else {
            val own = hexRgb(fields.customHex)
            OwnColorRow("Eigene Farbe", own ?: Glow.COLORS[fields.color], chosen = own != null) { hex -> model.saveGlow { Glow.setCustomHex(it, target, hex) } }
        }
    }
    SectionNote(if (fields.gradient) "Zwei gedeckte Farben laufen quer über den Lichtschein. Sehr helle Farben werden für den Hintergrund abgedunkelt, damit Schrift darauf lesbar bleibt."
        else "Eine gedeckte Farbe; ist sie sehr hell, wird sie für den Hintergrund abgedunkelt, damit Schrift darauf lesbar bleibt. Bei 0 % gibt es keinen Lichtschein.")
}

private fun hexRgb(hex: String?): Int? = Glow.normHex(hex).takeIf { it.isNotEmpty() }?.drop(1)?.toInt(16)

/** Zeile einer eigenen Farbe: Name, die Farbe als Kreis; antippen oeffnet den Farbwaehler. `chosen`: die eigene Farbe gilt gerade. */
@Composable
private fun OwnColorRow(title: String, rgb: Int?, chosen: Boolean = true, pick: (String) -> Unit) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    val current = rgb ?: Glow.COLORS.getValue("purple")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Farbe wählen") { open = true }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { stateDescription = if (chosen) "${Glow.hex(current)}, gewählt" else Glow.hex(current) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = JcType.body, color = theme.text, modifier = Modifier.weight(1f))
        Box(Modifier.size(28.dp).background(rgbColor(current), CircleShape)
            .then(if (chosen) Modifier.border(2.dp, theme.text, CircleShape) else Modifier.border(1.dp, theme.line2, CircleShape)))
        Icon(JcIcons.ChevronRight, null, tint = theme.faint, modifier = Modifier.size(18.dp))
    }
    if (open) ColorPickerSheet(title, current, onClose = { open = false }) { hex -> open = false; if (hex != Glow.hex(current) || !chosen) pick(hex) }
}

/**
 * Farbwaehler (Android hat keinen des Systems): die zwoelf weiteren Farben der Apple-App, darunter Farbton, Saettigung und Helligkeit als Regler mit
 * Verlauf und das Feld fuer die Hex-Angabe. Uebernommen wird erst mit "Übernehmen"; die Vorschau oben zeigt die Wahl sofort.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ColorPickerSheet(title: String, initial: Int, onClose: () -> Unit, onPick: (String) -> Unit) {
    val theme = LocalTheme.current
    val start = remember(initial) { FloatArray(3).also { android.graphics.Color.colorToHSV(0xff000000.toInt() or initial, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2]) }
    fun rgbOf(h: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) and 0xffffff
    // Ein Wert aus Feld oder Palette gilt genau (die Umrechnung ueber Farbton, Saettigung, Helligkeit koennte ihn um eins verschieben)
    var exact by remember { mutableStateOf<Int?>(initial) }
    val rgb = exact ?: rgbOf(hue, sat, value)
    var hexText by remember { mutableStateOf(Glow.hex(initial)) }
    fun take(c: Int, keepText: Boolean = false) {
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(0xff000000.toInt() or c, it) }
        hue = hsv[0]; sat = hsv[1]; value = hsv[2]; exact = c
        if (!keepText) hexText = Glow.hex(c)
    }
    fun moved() { exact = null; hexText = Glow.hex(rgbOf(hue, sat, value)) }
    androidx.compose.material3.ModalBottomSheet(onClose, containerColor = theme.surface2) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).background(rgbColor(rgb), CircleShape).border(1.dp, theme.line2, CircleShape)
                    .semantics { contentDescription = "Vorschau ${Glow.hex(rgb)}" })
                Text(title, style = JcType.headline, color = theme.text, modifier = Modifier.weight(1f).semantics { heading() })
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Glow.PALETTE.forEachIndexed { i, c ->
                    Swatch(Brush.linearGradient(listOf(rgbColor(c), rgbColor(c))), Glow.PALETTE_NAMES[i], c == rgb) { take(c) }
                }
            }
            val hues = remember { Brush.horizontalGradient((0..6).map { rgbColor(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f % 360f, 1f, 1f)) and 0xffffff) }) }
            PickerSlider("Farbton", "${hue.toInt()}°", hue.toInt(), 0..359, hues) { hue = it.toFloat(); moved() }
            PickerSlider("Sättigung", "${(sat * 100).toInt()} %", (sat * 100).toInt(), 0..100,
                Brush.horizontalGradient(listOf(rgbColor(rgbOf(hue, 0f, value)), rgbColor(rgbOf(hue, 1f, value))))) { sat = it / 100f; moved() }
            PickerSlider("Helligkeit", "${(value * 100).toInt()} %", (value * 100).toInt(), 0..100,
                Brush.horizontalGradient(listOf(Color.Black, rgbColor(rgbOf(hue, sat, 1f))))) { value = it / 100f; moved() }
            dev.jellycloud.player.design.CapsuleField(hexText, { t ->
                hexText = t
                hexRgb(t)?.let { c -> take(c, keepText = true) }
            }, placeholder = "#5e3abe", label = "Hex-Farbwert", invalid = hexRgb(hexText) == null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false,
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                dev.jellycloud.player.design.SecondaryButton("Abbrechen", onClose, Modifier.weight(1f), fullWidth = true)
                dev.jellycloud.player.design.PrimaryButton("Übernehmen", { onPick(Glow.hex(rgb)) }, Modifier.weight(1f), glow = false)
            }
        }
    }
}

@Composable
private fun PickerSlider(label: String, valueText: String, value: Int, range: IntRange, brush: Brush, onChange: (Int) -> Unit) {
    val theme = LocalTheme.current
    Column {
        Row {
            Text(label, style = JcType.subheadline, color = theme.text, modifier = Modifier.weight(1f))
            Text(valueText, style = JcType.subheadline, color = theme.muted)
        }
        JcSlider(value, onChange, {}, label = label, valueText = valueText, range = range, step = 1, trackBrush = brush)
    }
}

@Composable
private fun Swatch(brush: Brush, name: String, selected: Boolean, onClick: () -> Unit) {
    val theme = LocalTheme.current
    Box(
        Modifier.size(44.dp).background(brush, CircleShape)
            .then(if (selected) Modifier.border(2.dp, theme.text, CircleShape) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) { if (selected) Icon(JcIcons.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
}

/** Abschnitt "Ambient Glow" unter Erscheinungsbild: allgemein, die Bereiche, Zuruecksetzen. */
@Composable
fun GlowSection() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val prefs by model.prefs.collectAsState()
    SectionTitle("Ambient Glow")
    GlowControls(null)
    SectionTitle("Bereiche")
    SettingsGroup {
        Glow.Scope.entries.forEachIndexed { i, scope ->
            if (i > 0) PlainDivider()
            val own = Glow.area(prefs, scope).own
            InfoRowButton(scope.title, if (own) Glow.area(prefs, scope).intensity.let { if (it == 0) "Eigene: aus" else "Eigene: $it %" } else "Allgemein") {
                nav.push(Page.SettingsGlowArea(scope.id))
            }
        }
    }
    SectionNote("Jeder Bereich folgt der allgemeinen Einstellung oder hat eine eigene. Kein Lichtschein im Player, auf Detailseiten, in Menüs und Dialogen.")
    if (!Glow.isStandard(prefs)) {
        SettingsGroup {
            SettingsRow("Ambient Glow zurücksetzen", icon = JcIcons.Refresh, onClick = { model.saveGlow { Glow.reset(it) } })
        }
    }
}

/** Eine Zeile mit Wert, die eine Seite oeffnet. */
@Composable
private fun InfoRowButton(title: String, value: String, onClick: () -> Unit) {
    val theme = LocalTheme.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = JcType.body, color = theme.text, modifier = Modifier.weight(1f))
        Text(value, style = JcType.subheadline, color = theme.muted)
        Icon(JcIcons.ChevronRight, null, tint = theme.faint, modifier = Modifier.size(18.dp))
    }
}

/** Seite eines Bereichs: eigene Einstellung an oder aus, dann dieselben Regler wie allgemein. */
@Composable
fun GlowAreaPage(page: Page.SettingsGlowArea) {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val scope = Glow.Scope.of(page.scope) ?: return
    val own = Glow.area(prefs, scope).own
    SettingsScaffold(scope.title) {
        SettingsGroup {
            ToggleRow("Eigene Einstellung", own, { on -> model.saveGlow { Glow.setAreaOwn(it, scope, on) } },
                detail = if (own) "Farbe und Intensität gelten nur hier" else "Folgt der allgemeinen Einstellung")
        }
        SectionNote(scope.detail)
        if (own) GlowControls(scope)
    }
}
