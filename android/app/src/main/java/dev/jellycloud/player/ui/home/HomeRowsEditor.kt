package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.ui.settings.RowDivider
import dev.jellycloud.player.ui.settings.SectionTitle
import dev.jellycloud.player.ui.settings.SettingsCategory
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsScaffold
import dev.jellycloud.player.ui.settings.ToggleRow
import dev.jellycloud.player.ui.settings.aside
import dev.jellycloud.player.ui.settings.settingsBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Startseite anpassen (Vorlage: HomeRowsEditor.swift der Apple-App, Einstellungen > Startseite der Windows-App): Banner an/aus und Zahl der Folien,
 * Reihen ein- und ausblenden und verschieben. Gilt fuer das aktive Profil; Reihen, die es nur mit Seerr gibt, stehen nur mit Seerr in der Liste.
 */
@Composable
fun HomeRowsEditor() {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val prefs by model.prefs.collectAsState()
    val account by model.account.collectAsState()
    val client by model.client.collectAsState()
    val scope = rememberCoroutineScope()
    val profile = account?.id ?: return
    // Beides laedt nach, wenn der Server bzw. Seerr wieder antwortet; bis dahin bleibt stehen, was dasteht. Bis 1.2.138 fehlten nach einem Aussetzer die
    // Reihen der Bibliotheken, bis man die Seite neu oeffnete
    val refresh by model.refresh.collectAsState()
    var libraries by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    LaunchedEffect(client, refresh) {
        val views = try { client?.getViews() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@LaunchedEffect
        libraries = HomeRows.rowLibraries(views).map { it.id to (it.name ?: UiLanguage.text("Bibliothek", "Library")) }
    }
    val setup = prefs.homeRows(profile)
    // Verbunden, auch waehrend eines Aussetzers: der Benutzer bleibt bekannt
    val connected = model.seerr.user.collectAsState().value != null
    // Was die Top 10 gerade zeigen (Apple TopTenSettings): dieselbe Rangfolge wie auf der Startseite, aus dem gemeinsamen Zwischenspeicher
    val seerr = model.seerr.client.collectAsState().value.takeIf { connected }
    val seerrTick by model.seerr.requestsTick.collectAsState()
    var ranking by remember(client, seerr, prefs.rankingWindow) { mutableStateOf<Rankings.Result?>(null) }
    var rankingLoading by remember { mutableStateOf(false) }
    var rankingFailure by remember(client, seerr, prefs.rankingWindow) { mutableStateOf<String?>(null) }
    LaunchedEffect(client, seerr, prefs.rankingWindow, refresh, seerrTick) {
        val c = client
        if (c == null || seerr == null || ranking != null) return@LaunchedEffect
        rankingLoading = true
        try { ranking = Rankings.of(model.rankings, c, seerr, prefs.rankingWindow) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            rankingFailure = e.message ?: e.javaClass.simpleName
        } finally { rankingLoading = false }
    }
    // Seerr-Reihen nur mit Seerr; ohne stehen sie nicht in der Liste (ihr Platz und "ausgeblendet" bleiben gespeichert). Die Merkliste fehlt noch.
    val seerrRows = if (!connected) emptyList() else listOf(HomeRows.MY_REQUESTS, HomeRows.TOP_MOVIES, HomeRows.TOP_SERIES, HomeRows.TRENDING) + HomeRows.DISCOVER_ROWS
    val names = listOf(HomeRows.CONTINUE, HomeRows.NEXT_UP, HomeRows.FAVORITES).associateWith { HomeRows.title(it) } +
        libraries.associate { (id, name) -> HomeRows.latest(id) to HomeRows.newIn(name) } + seerrRows.associateWith { HomeRows.title(it) }
    // Alle Reihen in ihrer Folge, auch was gerade nicht zu sehen ist (Seerr nicht verbunden, Bibliotheken noch nicht geladen); gezeigt werden die mit Namen
    val order = HomeRows.arrangeAll(HomeRows.defaultOrder(libraries.map { it.first }).let { it + (setup.order - it.toSet()) }, setup.order)
    val all = order.filter { it in names }
    fun save(next: HomeRowSetup) = scope.launch { model.settings.update { p -> p.copy(homeRowsByProfile = p.homeRowsByProfile + (profile to next)) } }

    SettingsScaffold(stringResource(R.string.home_page), SettingsCategory.HOME.aside()) {
        SectionTitle("Banner")
        SettingsGroup {
            ToggleRow(stringResource(R.string.home_show_banner), prefs.homeHero, { on -> scope.launch { model.settings.update { it.copy(homeHero = on) } } })
            if (prefs.homeHero) {
                RowDivider()
                Column(Modifier.fillMaxWidth().settingsBlock().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.home_banner_slides), style = MaterialTheme.typography.bodyLarge, color = theme.text)
                    Segmented(listOf(3 to "3", 6 to "6", 10 to "10"), listOf(3, 6, 10).minBy { kotlin.math.abs(it - prefs.heroSlides) },
                        { n -> scope.launch { model.settings.update { it.copy(heroSlides = HomeRows.clampSlides(n)) } } })
                }
            }
        }
        SectionTitle(stringResource(R.string.home_rows))
        SettingsGroup(stringResource(R.string.home_rows_note)) {
            // Je Reihe ihr eigenes Element: nach dem Verschieben bleiben Fokus und Bewegung des Schalters bei ihr, statt beim Platz
            all.forEachIndexed { i, id -> androidx.compose.runtime.key(id) {
                if (i > 0) RowDivider()
                val visible = id !in setup.hidden
                Row(Modifier.fillMaxWidth().settingsBlock().heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlainIconButton(JcIcons.ChevronUp, stringResource(R.string.row_move_up, names[id].orEmpty()), { save(setup.copy(order = HomeRows.moveRow(order, all, id, -1))) }, enabled = i > 0)
                    PlainIconButton(JcIcons.ChevronDown, stringResource(R.string.row_move_down, names[id].orEmpty()), { save(setup.copy(order = HomeRows.moveRow(order, all, id, 1))) }, enabled = i < all.lastIndex)
                    // Zwei Zeilen: neben Pfeilen und Schalter blieb von "Neu in Filme" und "Neu in Serien" sonst dasselbe "Neu in …"
                    Text(names[id] ?: id, style = MaterialTheme.typography.bodyLarge.copy(hyphens = Hyphens.Auto),
                        color = if (visible) theme.text else theme.faint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp))
                    JcSwitch(visible, { on -> save(setup.copy(hidden = if (on) setup.hidden - id else setup.hidden + id)) },
                        label = stringResource(R.string.row_show, names[id].orEmpty()))
                }
            } }
        }
        SecondaryButton(stringResource(R.string.restore_default), { save(HomeRowSetup()) }, fullWidth = true, enabled = setup != HomeRowSetup())
        // Top 10 (Apple TopTenSettings): Zeitraum der Rangfolge, was die Reihen gerade zeigen, woher sie stammen
        SectionTitle("Top 10")
        SettingsGroup(Rankings.footer(connected, ranking?.honors)) {
            Column(Modifier.fillMaxWidth().settingsBlock().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.time_period), style = MaterialTheme.typography.bodyLarge, color = theme.text)
                Segmented(Rankings.windows(ranking?.honors).map { it to Rankings.windowTitle(it) }, if (ranking?.honors == false) "day" else Rankings.normWindow(prefs.rankingWindow),
                    { w -> scope.launch { model.settings.update { it.copy(rankingWindow = w) } } }, Modifier.fillMaxWidth())
                Text(Rankings.currentLine(connected, ranking, rankingLoading, rankingFailure), style = MaterialTheme.typography.bodyMedium, color = theme.muted)
            }
        }
    }
}
