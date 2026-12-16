package dev.jellycloud.player.ui.shell

import androidx.compose.ui.res.pluralStringResource
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import dev.jellycloud.player.design.BackArrowButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.coerceIn
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.Backdrop
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.design.CappedFontScale
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.GlowVeil
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.glass
import dev.jellycloud.player.design.pressFeedback

// Kopfzeile, Reiterleiste und Profilmenue (Vorlage: MainTabView, TabBarPlatter, ProfileButton, ProfileMenu der Apple-App; Tab-Leiste der kompakten
// Ansicht der Windows-App). Die Leiste schwebt als Glaskapsel ueber dem Inhalt, auf Handy und Tablet (wie die Apple-App auf dem iPad).

/**
 * Platz, den Seiten unten fuer die Reiterleiste freilassen. `bottom`: Oberkante der Leiste vom unteren Rand; `side`: ihr Abstand zu den Seiten
 * (Elemente, die ueber ihr schweben, stehen buendig mit ihr). `top`: Platz oben fuer die Leiste des Fernsehers (sonst 0, dort gilt die Statusleiste).
 */
data class ChromeInsets(val bottom: Dp, val side: Dp = TabBarFrame.EDGE, val top: Dp = 0.dp)
val LocalChromeInsets = staticCompositionLocalOf { ChromeInsets(0.dp) }

// Masse im 8er-Raster (Feinabstaende im 4er-Raster): Kapsel 64, Auswahl darin 56 hoch
const val TAB_BAR_HEIGHT = 64
/** Hoechstbreite der Reiterleiste (Tablet). */
const val TAB_BAR_MAX_WIDTH = 520
/** Abstand der Auswahl zum Rand der Kapsel, ringsum gleich (die Auswahl ist eine Kapsel in der Kapsel). */
private const val TAB_INSET = 4

/**
 * Lage der Reiterleiste: die Kapsel steht links, rechts und unten gleich weit vom Rand (wie die schwebende Leiste von iOS 26). Bei
 * Gestensteuerung ist der Abstand unten mindestens der Gestenbereich, damit die Leiste nie auf dem Strich liegt; seitlich gilt derselbe Wert.
 * Mit den drei Tasten unten steht die Leiste knapp ueber ihnen, seitlich bleibt der Grundabstand.
 */
data class TabBarFrame(val side: Dp, val bottom: Dp) {
    /** Oberkante der Leiste vom unteren Rand. */
    val top: Dp get() = bottom + TAB_BAR_HEIGHT.dp

    companion object {
        val EDGE = 16.dp
        private val EDGE_MAX = 24.dp
        /** Gestenbereich: bis etwa 24 dp; die Leiste mit drei Tasten ist 48 dp hoch. */
        private val BUTTONS = 32.dp
        private val ABOVE_BUTTONS = 8.dp

        fun of(navigationBar: Dp): TabBarFrame =
            if (navigationBar > BUTTONS) TabBarFrame(EDGE, navigationBar + ABOVE_BUTTONS)
            else navigationBar.coerceIn(EDGE, EDGE_MAX).let { TabBarFrame(it, maxOf(it, navigationBar)) }
    }
}

/**
 * Die schwebende Reiterleiste unten (Handy und Tablet, hoechstens 520 dp breit). Die Auswahl fuellt ihren Reiter mit gleichem Abstand oben, unten und seitlich;
 * Symbol und Name stehen darin mittig. `backdrop`: die Seite darunter, ab Android 12 weichgezeichnet im Glas.
 */
@Composable
fun TabBar(nav: Navigator, frame: TabBarFrame, backdrop: Backdrop, modifier: Modifier = Modifier, badges: Map<MainTab, Int> = emptyMap()) {
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .padding(start = frame.side, end = frame.side, bottom = frame.bottom)
            .widthIn(max = TAB_BAR_MAX_WIDTH.dp)
            .fillMaxWidth()
            .height(TAB_BAR_HEIGHT.dp)
            .testTag("tabBar")
            .floatingGlass(shape, fill = barFill(theme, backdrop), backdrop = backdrop)
            .padding(TAB_INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { t -> TabItem(t, t == nav.tab, badges[t] ?: 0, Modifier.weight(1f).fillMaxHeight()) { nav.select(t) } }
    }
}

/**
 * Fuellung der Leiste: mit Weichzeichner (ab Android 12) 0,84, so dass die Farben darunter weich durchscheinen und Schrift auch dann nicht lesbar
 * wird, wenn ein Geraet den Weichzeichner nicht ausfuehrt (in den Tests unter Robolectric bleibt er wirkungslos); ohne ihn dichter.
 */
internal fun barFill(theme: JcTheme, backdrop: Backdrop) = theme.glass.copy(alpha = if (backdrop.blurs) 0.84f else 0.94f)

@Composable
private fun TabItem(tab: MainTab, selected: Boolean, badge: Int, modifier: Modifier, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val pill by animateFloatAsState(if (selected) 1f else 0f, Motion.move(), label = "tabPill")
    val color by animateColorAsState(if (selected) theme.text else theme.muted, Motion.fade(), label = "tabColor")
    val title = tab.title
    val spoken = if (badge > 0) stringResource(R.string.tab_badge_a11y, title, badge) else title
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.13f * pill), RoundedCornerShape(percent = 50))
            .pressFeedback(interaction, fade = false)
            .selectable(selected, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box {
                Icon(tab.icon, null, tint = color, modifier = Modifier.size(23.dp))
                if (badge > 0) Box(Modifier.align(Alignment.TopEnd).padding(start = 14.dp).size(16.dp).background(JcTheme.Badge, CircleShape), contentAlignment = Alignment.Center) {
                    Text(if (badge > 9) "9+" else "$badge", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            CappedFontScale(1.15f) {
                Text(title, style = JcType.caption2.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1)
            }
        }
    }
}

/** Kopf der ersten Seite eines Reiters: grosser Titel links, Profil rechts. Fuer TalkBack eine Ueberschrift. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = { ProfileButton() }) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .padding(start = layout.pad, end = layout.pad - 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = JcType.largeTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() })
        trailing()
    }
}

/**
 * Kopf einer Unterseite wie die obere Leiste von Android: Zurueck-Pfeil links, Titel daneben, rechts auf Wunsch ein Knopf (etwa "Mehr"). 64 hoch,
 * der Pfeil steht 4 vom Rand (seine Beruehrflaeche fuellt den Rest bis zum Seitenrand).
 */
@Composable
fun SubpageHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    if (layout.isTV) {
        // Fernseher (Google TV): kein Zurueck-Pfeil (die Taste der Fernbedienung), der Titel gross am Rand der Seite
        Row(
            modifier.fillMaxWidth().padding(top = LocalChromeInsets.current.top).heightIn(min = 56.dp).padding(horizontal = layout.pad),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() })
            trailing?.invoke()
        }
        return
    }
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .height(64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BackArrowButton(onBack)
        Text(title, style = MaterialTheme.typography.titleLarge, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

/** Kreis oben rechts (Profilbild, "Läuft gerade"): Verlauf in der Akzentfarbe, darauf Buchstabe, Bild oder Symbol in Weiss. */
@Composable
internal fun HeaderCircle(size: Dp, content: @Composable BoxScope.() -> Unit) {
    val theme = LocalTheme.current
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.linearGradient(listOf(theme.accentTint.copy(alpha = 0.75f), theme.accentTint.copy(alpha = 0.3f)))),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * Knopf um einen `HeaderCircle`: die ganze Flaeche (`size`) ist die Tippflaeche, mit Welle beim Tippen (wie die Profilbilder in den Apps von Android).
 * `tv`: in der Glaskapsel des Fernsehers (`TvTopBar`): mit dem Fokus ein weisser Platz um das Bild, leicht vergroessert, wie die Reiter daneben.
 */
@Composable
internal fun HeaderCircleButton(label: String, onClick: () -> Unit, size: Dp = 48.dp, onClickLabel: String? = null, tv: Boolean = false, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    if (tv) {
        val focused by interaction.collectIsFocusedAsState()
        val lift by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "tvCircleLift")
        Box(
            Modifier.size(size)
                .graphicsLayer {
                    val s = 1f + (TvFocus.BUTTON - 1f) * lift
                    scaleX = s
                    scaleY = s
                    shadowElevation = 6.dp.toPx() * lift
                    shape = CircleShape
                    clip = true
                }
                .background(Color.White.copy(alpha = lift))
                .clickable(interaction, indication = null, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { content() }
        return
    }
    Box(
        Modifier.size(size).pressFeedback(interaction, scale = 1f, fade = false).clip(CircleShape)
            .clickable(interaction, ripple(), role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Ein Profil als Kreis: Bild des Benutzers vom Server, sonst der Anfangsbuchstabe auf einem Verlauf in der Akzentfarbe. */
@Composable
fun Avatar(account: StoredAccount?, size: Dp = 38.dp, profileIcon: Boolean = false) {
    val artwork = LocalArtwork.current
    HeaderCircle(size) {
        if (profileIcon) {
            Icon(JcIcons.PersonCircle, null, tint = Color.White, modifier = Modifier.size(size))
        } else {
            Text(account?.displayName?.take(1)?.uppercase().orEmpty(), color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = with(LocalDensity.current) { (size * 0.42f).toSp() })
        }
        if (account != null && artwork != null) {
            val url = remember(account.id) { artwork.userImage(account.userId, null, 160) }
            // Ohne Bild beim Server bleibt das Symbol oder der Buchstabe stehen (der Platzhalter von RemoteImage waere hier ein Film-Symbol)
            AvatarImage(url)
        }
    }
}

@Composable
private fun AvatarImage(url: String?) {
    var failed by remember(url) { mutableStateOf(false) }
    if (url == null || failed) return
    coil3.compose.AsyncImage(url, null, Modifier.size(64.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        onState = { if (it is coil3.compose.AsyncImagePainter.State.Error) failed = true })
}

/**
 * Profil oben rechts: oeffnet das Profilmenue (Profile wechseln, Mitteilungen, Quick Connect, hinzufuegen, Einstellungen, Abmelden). Ungelesene
 * Mitteilungen: ein kleiner roter Punkt oben rechts am Symbol (wie die Apple-App: keine Zahl im Symbol; ausgeschaltet: kein Punkt).
 */
@Composable
fun ProfileButton(inTopBar: Boolean = false) {
    // Fernseher: das Profil steht in der oberen Leiste (`TvTopBar`), nicht in den Kopfzeilen der Seiten
    if (LocalLayout.current.isTV && !inTopBar) return
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val account by model.account.collectAsState()
    val saved by model.savedAccounts.collectAsState()
    val notices by model.notifications.state.collectAsState()
    // Offen oder zu gehoert zur Seite, nicht zu dieser Stelle im Aufbau: baut eine Seite ihre Kopfzeile neu auf, bleibt ein eben geoeffnetes Menue
    // offen (bis 1.2.42 schloss es sich, wenn die Startseite fertig lud; ausserhalb einer Seite, obere Leiste des TV: wie remember)
    var open by retained("profileMenu") { mutableStateOf(false) }
    val spoken = stringResource(R.string.profile_a11y, account?.displayName.orEmpty()) +
        if (notices.notice > 0) ", " + pluralStringResource(R.plurals.new_notifications, notices.notice, notices.notice) else ""
    Box {
        // Das Profilbild selbst ist der Knopf
        // Fernseher: rund in der Glaskapsel, so hoch wie die Reiter
        HeaderCircleButton(spoken, { open = true }, if (inTopBar) TV_TAB_HEIGHT.dp else 48.dp, onClickLabel = stringResource(R.string.profile), tv = inTopBar) {
            Avatar(account, if (inTopBar) 24.dp else 38.dp, profileIcon = true)
        }
        if (notices.notice > 0) {
            // Mit duennem Rand in der Farbe der Seite, damit der Punkt sich vom Profilbild abhebt
            Box(Modifier.align(Alignment.TopEnd).padding(top = 1.dp, end = 1.dp).size(11.dp).background(theme.bg, CircleShape).padding(1.5.dp)
                .background(JcTheme.Badge, CircleShape))
        }
        // Handy: Menue am Profilbild; Fernseher: Glaskarte darunter. Hoechstens 360 dp breit: eine lange Adresse kuerzt dann in der Mitte
        val client by model.client.collectAsState()
        AppMenu(open, { open = false }, title = stringResource(R.string.profile), modifier = Modifier.widthIn(min = 260.dp, max = 360.dp)) {
            saved.forEach { a ->
                // Unter dem Namen die Adresse (Apple 115.9), beim aktiven Profil die, ueber die die App gerade verbunden ist
                val on = a.id == account?.id
                val address = if (on) ServerAddresses.shown(client?.baseUrl, a.url, a.alternateUrl) else a.url
                AppMenuItem(a.displayName, { open = false; model.switchAccount(a) },
                    detail = if (on) stringResource(R.string.active_address, address) else address, checked = on,
                    leading = { Avatar(a, 32.dp) }, detailMiddle = true)
            }
            AppMenuDivider()
            // Mitteilungen fuer jedes aktive Profil, auch ohne Seerr (Neuerungen der App, Apple 115.10); "n neue" (ausgeschaltet: ohne Zahl)
            if (notices.available) {
                AppMenuItem(stringResource(R.string.notifications), { open = false; nav.push(Page.Notifications) }, JcIcons.Bell,
                    detail = if (notices.notice > 0) stringResource(R.string.count_new, notices.notice) else null)
            }
            AppMenuItem(stringResource(R.string.profile_add), { open = false; model.beginAddAccount() }, JcIcons.Plus)
            AppMenuItem("Quick Connect", { open = false; nav.push(Page.QuickConnectAuthorize) }, JcIcons.QuickConnect)
            AppMenuItem(stringResource(R.string.settings), { open = false; nav.push(Page.Settings) }, JcIcons.Settings)
            AppMenuDivider()
            AppMenuItem(stringResource(R.string.sign_out), { open = false; model.signOut() }, JcIcons.Logout, danger = true)
        }
    }
}

/** Wie weit die Flaeche oben unter die Statusleiste reicht. */
private val VEIL_BELOW_STATUS = 18.dp

/**
 * Flaeche oben unter der Statusleiste (`GlowVeil`): Inhalt, der darunter durchlaeuft, bleibt hinter Uhr und Akku lesbar; der Ambient Glow der Seite
 * vorne (`entry`) kommt trotzdem vom oberen Rand.
 */
@Composable
fun TopVeil(entry: Entry, modifier: Modifier = Modifier) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    GlowVeil(entry.page.glowScope(), entry.veil == Veil.GLOW, modifier.fillMaxWidth().height(top + VEIL_BELOW_STATUS), 0f to 0.92f, 0.6f to 0.55f, 1f to 0f)
}

/** Innenabstand fuer scrollende Seiten: unten Platz fuer die Reiterleiste. */
@Composable
fun pageContentPadding(extraBottom: Dp = 16.dp): PaddingValues {
    val insets = LocalChromeInsets.current
    return PaddingValues(bottom = insets.bottom + extraBottom)
}

@Composable
fun BottomBarSpace() = Spacer(Modifier.height(LocalChromeInsets.current.bottom + 16.dp))
