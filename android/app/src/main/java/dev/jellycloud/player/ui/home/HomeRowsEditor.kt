package dev.jellycloud.player.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.GlassIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.ui.settings.RowDivider
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsRow
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader
import kotlinx.coroutines.launch

/**
 * Startseite anpassen (Vorlage: HomeRowsEditor.swift der Apple-App, Einstellungen > Startseite der Windows-App): Banner an/aus und Zahl der Folien,
 * Reihen ein- und ausblenden und verschieben. Gilt fuer das aktive Profil; Reihen, die es nur mit Seerr gibt, stehen nur mit Seerr in der Liste.
 */
@Composable
fun HomeRowsEditor() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val prefs by model.prefs.collectAsState()
    val account by model.account.collectAsState()
    val client by model.client.collectAsState()
    val scope = rememberCoroutineScope()
    val profile = account?.id ?: return
    var libraries by androidx.compose.runtime.remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    LaunchedEffect(client) {
        client?.let { c ->
            libraries = runCatching { c.getViews() }.getOrDefault(emptyList())
                .filter { it.collectionType in listOf("movies", "tvshows", "mixed", null) }.map { it.id to (it.name ?: "Bibliothek") }
        }
    }
    val setup = prefs.homeRows(profile)
    val seerrConnection by model.seerr.connection.collectAsState()
    val connected = seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED
    // Seerr-Reihen nur mit Seerr; ohne stehen sie nicht in der Liste (ihr Platz und "ausgeblendet" bleiben gespeichert). Die Merkliste fehlt noch.
    val seerrNames = if (!connected) emptyMap() else mapOf(HomeRows.MY_REQUESTS to "Meine Anfragen", HomeRows.TOP_MOVIES to "Top 10 Filme",
        HomeRows.TOP_SERIES to "Top 10 Serien", HomeRows.TRENDING to "Filme im Trend") + HomeRows.DISCOVER.mapValues { it.value.title }
    val names = mapOf(HomeRows.CONTINUE to "Weiterschauen", HomeRows.NEXT_UP to "Als Nächstes", HomeRows.FAVORITES to "Favoriten") +
        libraries.associate { (id, name) -> HomeRows.latest(id) to "Neu in $name" } + seerrNames
    val present = HomeRows.defaultOrder(libraries.map { it.first }).filter { it in names }
    val all = HomeRows.arrangeAll(present, setup.order)
    fun save(next: HomeRowSetup) = scope.launch { model.settings.update { p -> p.copy(homeRowsByProfile = p.homeRowsByProfile + (profile to next)) } }

    Column(Modifier.fillMaxSize()) {
        SubpageHeader("Startseite", { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad)) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FieldLabel("BANNER")
                SettingsGroup {
                    SettingsRow("Banner zeigen", icon = JcIcons.Layers, trailing = {
                        JcSwitch(prefs.homeHero, { on -> scope.launch { model.settings.update { it.copy(homeHero = on) } } })
                    }, onClick = null)
                    if (prefs.homeHero) {
                        RowDivider()
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Folien im Banner", style = JcType.body, color = theme.text)
                            Segmented(listOf(3 to "3", 6 to "6", 10 to "10"), listOf(3, 6, 10).minBy { kotlin.math.abs(it - prefs.heroSlides) },
                                { n -> scope.launch { model.settings.update { it.copy(heroSlides = HomeRows.clampSlides(n)) } } })
                        }
                    }
                }
                FieldLabel("REIHEN")
                SettingsGroup {
                    all.forEachIndexed { i, id ->
                        if (i > 0) RowDivider()
                        val visible = id !in setup.hidden
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            GlassIconButton(JcIcons.ChevronUp, "${names[id]} nach oben", { save(setup.copy(order = HomeRows.moveRow(all, id, -1))) },
                                size = 44.dp, iconSize = 18.dp, enabled = i > 0)
                            GlassIconButton(JcIcons.ChevronDown, "${names[id]} nach unten", { save(setup.copy(order = HomeRows.moveRow(all, id, 1))) },
                                size = 44.dp, iconSize = 18.dp, enabled = i < all.lastIndex)
                            Text(names[id] ?: id, style = JcType.body, color = if (visible) theme.text else theme.faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 6.dp))
                            JcSwitch(visible, { on -> save(setup.copy(order = all, hidden = if (on) setup.hidden - id else setup.hidden + id)) },
                                modifier = Modifier.semantics { contentDescription = "${names[id]} zeigen" })
                        }
                    }
                }
                Text("Gilt für dieses Profil. Neue Bibliotheken erscheinen hinter der Reihe, hinter der sie in der Standardfolge stünden.",
                    style = JcType.footnote, color = theme.muted, modifier = Modifier.padding(horizontal = 6.dp))
                SecondaryButton("Standard wiederherstellen", { save(HomeRowSetup()) }, fullWidth = true, enabled = setup != HomeRowSetup())
                // Top 10 (Apple TopTenSettings): Zeitraum der Rangfolge, was die Reihen gerade zeigen, woher sie stammen
                FieldLabel("TOP 10")
                SettingsGroup {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Zeitraum", style = JcType.body, color = theme.text)
                        Segmented(dev.jellycloud.player.core.Rankings.windows(null).map { it to dev.jellycloud.player.core.Rankings.windowTitle(it) },
                            dev.jellycloud.player.core.Rankings.normWindow(prefs.rankingWindow),
                            { w -> scope.launch { model.settings.update { it.copy(rankingWindow = w) } } }, Modifier.fillMaxWidth())
                        Text(dev.jellycloud.player.core.Rankings.currentLine(connected, null, false, null), style = JcType.footnote, color = theme.muted)
                    }
                }
                Text(dev.jellycloud.player.core.Rankings.footer(connected, null), style = JcType.footnote, color = theme.muted, modifier = Modifier.padding(horizontal = 6.dp))
                BottomBarSpace()
            }
        }
    }
}
