package dev.jellycloud.player.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import dev.jellycloud.player.design.LocalFocusMemory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.jellycloud.player.R
import dev.jellycloud.player.design.FAR
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.softEdges
import dev.jellycloud.player.ui.shell.LocalChromeInsets

// Einstellungen auf dem Fernseher wie die von tvOS (Apple TV `SettingsScaffold` mit `TVSettingsAside`, `TVSettingsRowStyle` und `ChoiceList`;
// Plan-Apple-B118 TV3c, bis 1.2.79 eine Liste ueber die Breite wie Google TV): Titel mittig, links ein grosses Symbol in der Farbe der Rubrik mit
// der Erklaerung zur Zeile mit dem Fokus, rechts die Zeilen als durchscheinende Flaechen (400 dp, Apple 800 pt), mit dem Fokus weiss mit dunkler
// Schrift. Eine Auswahl aus festen Werten ist eine eigene Seite (`TvChoicePage`) statt der Tafel am rechten Rand (E7).

/** Was links neben den Zeilen steht: Symbol und Farbe der Rubrik, darunter eine Erklaerung (Apple `SettingsAside`). */
@Immutable
data class SettingsAside(val icon: ImageVector, val tint: Color, val text: String?)

/** Rubriken der Einstellungen: Symbol und Farbe wie auf der ersten Seite (Apple `categoryRow`), die Kurzbeschreibung als Erklaerung. */
enum class SettingsCategory(val icon: ImageVector, val tint: Color, @StringRes val detail: Int?) {
    ACCOUNT(JcIcons.UserFill, Color(0xff8e8e93), null),
    PLAYER(JcIcons.PlayFill, Color(0xff0a84ff), R.string.settings_player_detail),
    APPEARANCE(JcIcons.PaletteFill, Color(0xffbf5af2), R.string.settings_appearance_detail),
    HOME(JcIcons.Home, Color(0xffff9f0a), R.string.settings_home_detail),
    LIBRARIES(JcIcons.LayersFill, Color(0xff30d158), R.string.settings_libraries_detail),
    SEERR(JcIcons.TrayFill, Color(0xff30b0c7), R.string.settings_seerr_detail),
    NOTIFICATIONS(JcIcons.BellFill, Color(0xffff453a), R.string.settings_notifications_detail),
    ADMIN(JcIcons.ShieldFill, Color(0xff5e5ce6), R.string.settings_admin_detail),
    INFO(JcIcons.InfoFill, Color(0xff8e8e93), R.string.settings_info_detail),
}

/** Was eine Seite dieser Rubrik links zeigt; `text` statt der Kurzbeschreibung (Konto: Server und Adresse). */
@Composable
fun SettingsCategory.aside(text: String? = null): SettingsAside = SettingsAside(icon, tint, text ?: detail?.let { stringResource(it) })

/** Erste Seite, solange keine Zeile den Fokus hat (Apple: Zahnrad, grau, ohne Erklaerung). */
private val RootAside = SettingsAside(JcIcons.SettingsFill, Color(0xff8e8e93), null)

/**
 * Was links steht: auf der ersten Seite das der Zeile mit dem Fokus (`focused`), auf den Unterseiten die Rubrik der Seite mit der Erklaerung der
 * Zeile mit dem Fokus (`focusedText`: ihr Hinweis oder der ihres Abschnitts), sonst der Kurzbeschreibung der Rubrik. Die Zeilen melden sich, wenn sie
 * den Fokus bekommen; verlieren sie ihn, bleibt es stehen (der Fokus wandert zur naechsten Zeile, die sich meldet).
 */
@Stable
internal class TvAsideState(private val root: Boolean) {
    /** Die Rubrik der Seite, fuer eine Auswahl darueber (`TvChoicePage`). */
    var category: SettingsAside? = null
    private var focused by mutableStateOf<SettingsAside?>(null)
    private var focusedText by mutableStateOf<String?>(null)
    /** Eine Auswahl liegt als eigene Seite darueber: diese Seite blendet aus. */
    var covered by mutableStateOf(false)

    /** Was links steht; `category` ist die Rubrik der Seite (schon im ersten Bild, nicht erst nach einem Effekt: sonst sprange der Aufbau). */
    fun shown(category: SettingsAside?): SettingsAside? =
        if (root) focused ?: RootAside else category?.let { c -> focusedText?.let { c.copy(text = it) } ?: c }

    fun report(aside: SettingsAside?, text: String?) {
        if (root) aside?.let { focused = it } else focusedText = text
    }
}

internal val LocalTvAside = staticCompositionLocalOf<TvAsideState?> { null }

/** Hinweis des Abschnitts, in dem eine Zeile steht (`SettingsGroup(note)`): auf dem Fernseher die Erklaerung links, wenn sie den Fokus hat. */
internal val LocalSectionNote = staticCompositionLocalOf<String?> { null }

/** Seite der Einstellungen auf dem Fernseher; ohne `aside` und nicht die erste Seite: die Zeilen ueber die Breite (Apple: ausserhalb der Rubriken). */
@Composable
internal fun TvSettingsScaffold(title: String, aside: SettingsAside?, root: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val state = remember(root) { TvAsideState(root) }
    SideEffect { state.category = aside }
    val alpha by animateFloatAsState(if (state.covered) 0f else 1f, Motion.fade(), label = "settingsCovered")
    CompositionLocalProvider(LocalTvAside provides state) {
        TvSettingsFrame(title, if (root || aside != null) state.shown(aside) else null, Modifier.graphicsLayer { this.alpha = alpha }, content)
    }
}

private val TitleStyle = TextStyle(fontSize = JcType.tvPoints(46f), fontWeight = FontWeight.Bold)
private val AsideText = TextStyle(fontSize = JcType.tvPoints(29f), textAlign = TextAlign.Center).balanced()
private val AsideCompactText = TextStyle(fontSize = JcType.tvPoints(26f), textAlign = TextAlign.Center).balanced()

/** Breite der Zeilen rechts (Apple 800 pt von 1920, wie die Einstellungen von tvOS), dazu je 8 Platz fuer die groessere Zeile im Fokus. */
private val RowsWidth = 416.dp

/**
 * Aufbau einer Seite: Titel (46 pt fett; mit Symbol links mittig, sonst links), darunter links das Symbol mit Erklaerung und rechts die Zeilen. Die
 * Zeilen rollen und enden oben weich (Apple `fadesAtTopEdge`). Seitenrand wie die anderen Seiten des Fernsehers, Platz fuer die Leiste oben.
 */
@Composable
internal fun TvSettingsFrame(title: String, aside: SettingsAside?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val layout = LocalLayout.current
    Column(modifier.fillMaxSize().padding(horizontal = layout.pad)) {
        TvSettingsTitle(title, centered = aside != null)
        if (aside == null) {
            TvRows(Modifier.fillMaxWidth(), content)
            return@Column
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            TvAsidePanel(aside, Modifier.weight(1f).fillMaxHeight().padding(top = 35.dp, bottom = 24.dp))
            TvRows(Modifier.width(RowsWidth), content)
        }
    }
}

/** Titel einer Seite im Aufbau der Einstellungen (46 pt fett): mit Symbol links mittig, sonst links. */
@Composable
internal fun TvSettingsTitle(title: String, modifier: Modifier = Modifier, centered: Boolean = false) {
    Text(title, style = TitleStyle, color = LocalTheme.current.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        // Oben Platz fuer die Leiste wie jede Seite (erscheint sie, liegt sie ueber keinem Titel); Abstand zu den Zeilen Apple 45 pt
        modifier = modifier.fillMaxWidth().padding(top = LocalChromeInsets.current.top, bottom = 22.dp).semantics { heading() })
}

/** Seitlich und oben Platz fuer die Zeile mit dem Fokus (groesser, mit Schatten); unten dazu der Auslauf der Seite. */
private val RowsInset = 8.dp
private val RowsTop = 10.dp
private val RowsEnd = 46.dp

/** Rollende Zeilen enden oben weich (Apple `fadesAtTopEdge`), auch in Ruhe: dort steht nur der Schatten der ersten Zeile mit dem Fokus. */
private fun Modifier.topEdgeFade(): Modifier = softEdges(RowsTop) { FAR }

/** Die Zeilen: rollen, oben weich auslaufend; seitlich und unten Platz fuer die Zeile mit dem Fokus (groesser, mit Schatten). */
@Composable
private fun TvRows(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxHeight().topEdgeFade().verticalScroll(rememberScrollState())
            .padding(start = RowsInset, end = RowsInset, top = RowsTop, bottom = RowsEnd),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/**
 * Seite im Aufbau der Einstellungen ohne Symbol links, deren Zeilen eine lange Liste sind (Mitteilungen, bis zu 100 mit Plakat): gebaut wird nur, was
 * im Bild steht. Titel, Raender und der weiche obere Rand wie `TvSettingsFrame`; zwischen den Zeilen 8 wie in einem Abschnitt (`RowDivider`).
 * `modifier` gilt der Liste (ihr Fokus-Gedaechtnis).
 */
@Composable
internal fun TvSettingsList(title: String, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = LocalLayout.current.pad)) {
        TvSettingsTitle(title)
        LazyColumn(modifier.fillMaxSize().topEdgeFade(), contentPadding = PaddingValues(start = RowsInset, end = RowsInset, top = RowsTop, bottom = RowsEnd),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/**
 * Symbol der Rubrik auf einer grossen Flaeche in ihrer Farbe (Verlauf, feine helle Kante, Schatten), darunter die Erklaerung gedaempft und mittig.
 * Reicht der Platz fuer eine lange Erklaerung nicht, wird die Flaeche klein (Apple `ViewThatFits`). Der Wechsel beim Wandern des Fokus blendet ueber.
 */
@Composable
private fun TvAsidePanel(aside: SettingsAside, modifier: Modifier) {
    Crossfade(aside, modifier.testTag("tvAside"), animationSpec = Motion.focus(), label = "aside") { shown ->
        SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
            val loose = Constraints(maxWidth = constraints.maxWidth)
            val large = subcompose("large") { AsideColumn(shown, compact = false) }.map { it.measure(loose) }
            val fits = large.maxOfOrNull { it.height }?.let { it <= constraints.maxHeight } ?: true
            val chosen = if (fits) large else subcompose("compact") { AsideColumn(shown, compact = true) }.map { it.measure(loose) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                chosen.forEach { it.place((constraints.maxWidth - it.width) / 2, 0) }
            }
        }
    }
}

@Composable
private fun AsideColumn(aside: SettingsAside, compact: Boolean) {
    val theme = LocalTheme.current
    // Apple: Flaeche 380 pt (klein 200), Symbol 160 (84), Rundung 84 (46), Abstand 40 (28)
    val tile = if (compact) 100.dp else 190.dp
    val shape = RoundedCornerShape(if (compact) 23.dp else 42.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 20.dp)) {
        Box(
            Modifier.size(tile).shadow(15.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f))
                .background(Brush.verticalGradient(listOf(aside.tint, aside.tint.copy(alpha = 0.62f))), shape)
                .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) { Icon(aside.icon, null, tint = Color.White, modifier = Modifier.size(if (compact) 42.dp else 80.dp)) }
        // Ohne Erklaerung ein Leerzeichen: die Flaeche springt nicht, wenn eine kommt
        Text(aside.text ?: " ", style = if (compact) AsideCompactText else AsideText, color = theme.muted, modifier = Modifier.widthIn(max = 340.dp))
    }
}

/**
 * Auswahl aus festen Werten als eigene Seite (Apple TV `ChoiceList`; bis 1.2.79 die Tafel am rechten Rand): Titel der Auswahl, links die Rubrik
 * der Seite, rechts die Werte mit Haken am gewaehlten; der Fokus beginnt auf ihm. Die Wahl schliesst die Seite, Zurueck ebenso, der Fokus steht dann
 * wieder auf der Zeile, die sie geoeffnet hat. Ein eigenes Fenster ueber der Seite (die ausblendet, der Glow dahinter bleibt): die Zeilen darunter
 * nehmen keinen Fokus an.
 */
@Composable
internal fun <T> TvChoicePage(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    val page = LocalTvAside.current
    // Die Schriftgroesse der Seite gilt auch im eigenen Fenster (wie `TvDimmedWindow`)
    val density = LocalDensity.current
    DisposableCoverEffect(page)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val focus = remember { FocusRequester() }
        val start = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        val inputMode = LocalInputModeManager.current
        // Eigenes Fenster: auch hier bedient die Fernbedienung; die Zeilen haengen erst nach dem ersten Bild an ihrem FocusRequester (wie `TvMenuCard`)
        LaunchedEffect(Unit) {
            inputMode.requestInputMode(InputMode.Keyboard)
            repeat(30) {
                withFrameNanos { }
                if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            }
        }
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, Motion.fade()) }
        // Das Fokusgedaechtnis der Seite gilt im eigenen Fenster nicht; die Zeilen melden nichts an die Seite darunter
        CompositionLocalProvider(LocalTvAside provides null, LocalFocusMemory provides null, LocalDensity provides density) {
            TvSettingsFrame(title, page?.category, Modifier.testTag("tvChoice").graphicsLayer { alpha = shown.value }) {
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    options.forEachIndexed { i, (key, label) ->
                        val on = key == selected
                        // Ohne Welle: die Zeile zeigt den Fokus selbst (weiss); die Welle legte 10 % Grau darueber
                        SettingsLine(Modifier.then(if (i == start) Modifier.focusRequester(focus) else Modifier)
                            .selectable(on, interactionSource = null, indication = null, role = Role.RadioButton) { onPick(key) }) {
                            val ink = LocalRowInk.current ?: LocalTheme.current.text
                            Text(label, style = TvRowTitle, color = ink, modifier = Modifier.weight(1f))
                            if (on) Icon(JcIcons.Check, null, tint = ink, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Waehrend die Auswahl offen ist, blendet die Seite darunter aus. */
@Composable
private fun DisposableCoverEffect(page: TvAsideState?) {
    DisposableEffect(page) {
        page?.covered = true
        onDispose { page?.covered = false }
    }
}

/** Schrift der Zeilen auf dem Fernseher (Apple: Koerper 29 pt, Angabe 23 pt). */
internal val TvRowTitle = TextStyle(fontSize = JcType.tvPoints(29f), fontWeight = FontWeight.Medium)
internal val TvRowTitleStrong = TextStyle(fontSize = JcType.tvPoints(29f), fontWeight = FontWeight.SemiBold)
internal val TvRowDetail = TextStyle(fontSize = JcType.tvPoints(23f))
