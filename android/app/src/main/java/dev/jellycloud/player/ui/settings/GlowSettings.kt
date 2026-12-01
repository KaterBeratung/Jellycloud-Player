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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    }
    SectionNote(if (fields.gradient) "Zwei gedeckte Farben laufen quer über den Lichtschein. Alle sind so dunkel, dass weiße Schrift darauf lesbar bleibt."
        else "Eine gedeckte Farbe; weiße Schrift bleibt darauf lesbar. Bei 0 % gibt es keinen Lichtschein.")
}

@Composable
private fun Swatch(brush: Brush, name: String, selected: Boolean, onClick: () -> Unit) {
    val theme = LocalTheme.current
    Box(
        Modifier.size(40.dp).background(brush, CircleShape)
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
