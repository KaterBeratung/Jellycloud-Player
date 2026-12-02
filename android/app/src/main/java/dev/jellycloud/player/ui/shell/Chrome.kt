package dev.jellycloud.player.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.coerceIn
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
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.13f * pill), RoundedCornerShape(percent = 50))
            .pressFeedback(interaction, fade = false)
            .selectable(selected, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = tab.title + if (badge > 0) ", $badge neu" else "" },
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
                Text(tab.title, style = JcType.caption2.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1)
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

/** Ein Profil als Kreis: Bild des Benutzers vom Server, sonst der Anfangsbuchstabe auf einem Verlauf in der Akzentfarbe. */
@Composable
fun Avatar(account: StoredAccount?, size: Dp = 38.dp) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.linearGradient(listOf(theme.accentTint.copy(alpha = 0.75f), theme.accentTint.copy(alpha = 0.3f)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(account?.displayName?.take(1)?.uppercase().orEmpty(), color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = with(LocalDensity.current) { (size * 0.42f).toSp() })
        if (account != null && artwork != null) {
            val url = remember(account.id) { artwork.userImage(account.userId, null, 160) }
            // Ohne Bild beim Server bleibt der Buchstabe stehen (der Platzhalter von RemoteImage waere hier ein Film-Symbol)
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
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box {
        // Das Profilbild selbst ist der Knopf (wie die Profilbilder oben rechts in den Apps von Android), mit Welle beim Tippen
        Box(
            Modifier.size(if (inTopBar) 40.dp else 48.dp).pressFeedback(interaction, scale = 1f, fade = false).clip(CircleShape)
                .clickable(interaction, ripple(), role = Role.Button, onClickLabel = "Profil") { open = true }
                .semantics {
                    contentDescription = "Profil: ${account?.displayName.orEmpty()}" +
                        if (notices.notice > 0) ", ${notices.notice} ${if (notices.notice == 1) "neue Mitteilung" else "neue Mitteilungen"}" else ""
                },
            contentAlignment = Alignment.Center,
        ) { Avatar(account, if (inTopBar) 32.dp else 38.dp) }
        if (notices.notice > 0) {
            // Mit duennem Rand in der Farbe der Seite, damit der Punkt sich vom Profilbild abhebt
            Box(Modifier.align(Alignment.TopEnd).padding(top = 1.dp, end = 1.dp).size(11.dp).background(theme.bg, CircleShape).padding(1.5.dp)
                .background(JcTheme.Badge, CircleShape))
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.widthIn(min = 260.dp)) {
            saved.forEach { a ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(a.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text(a.serverName, style = MaterialTheme.typography.bodySmall, color = theme.muted, maxLines = 1)
                        }
                    },
                    leadingIcon = { Avatar(a, 32.dp) },
                    trailingIcon = { if (a.id == account?.id) Icon(JcIcons.Check, null, modifier = Modifier.size(20.dp)) },
                    onClick = { open = false; model.switchAccount(a) },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            // Mitteilungen nur mit Seerr; "n neue" (ausgeschaltet: ohne Zahl)
            if (notices.active) {
                MenuRow("Mitteilungen", JcIcons.Bell, detail = if (notices.notice > 0) "${notices.notice} neue" else null) {
                    open = false; nav.push(Page.Notifications)
                }
            }
            MenuRow("Profil hinzufügen", JcIcons.Plus) { open = false; model.beginAddAccount() }
            MenuRow("Quick Connect", JcIcons.QuickConnect) { open = false; nav.push(Page.QuickConnectAuthorize) }
            MenuRow("Einstellungen", JcIcons.Settings) { open = false; nav.push(Page.Settings) }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            MenuRow("Abmelden", JcIcons.Logout, danger = true) { open = false; model.signOut() }
        }
    }
}

/** Eintrag eines Menues von Material: Symbol vorn, Titel, auf Wunsch eine Angabe darunter; `danger` (Abmelden) in Rot. */
@Composable
private fun MenuRow(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, danger: Boolean = false, detail: String? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val error = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        text = {
            Column {
                Text(title, color = if (danger) error else androidx.compose.ui.graphics.Color.Unspecified)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = theme.muted)
            }
        },
        leadingIcon = {
            // Ohne eigene Farbe die des Menues (LocalContentColor); Color.Unspecified hiesse hier "ungefaerbt" (schwarz)
            if (danger) Icon(icon, null, tint = error, modifier = Modifier.size(24.dp)) else Icon(icon, null, modifier = Modifier.size(24.dp))
        },
        onClick = onClick,
    )
}

/** Schleier oben: Inhalt, der unter die Statusleiste laeuft, bleibt hinter ihr lesbar. */
@Composable
fun TopVeil(modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier.fillMaxWidth().height(top + 18.dp).background(Brush.verticalGradient(0f to theme.bg.copy(alpha = 0.92f), 0.6f to theme.bg.copy(alpha = 0.55f), 1f to Color.Transparent)))
}

/** Innenabstand fuer scrollende Seiten: unten Platz fuer die Reiterleiste. */
@Composable
fun pageContentPadding(extraBottom: Dp = 16.dp): PaddingValues {
    val insets = LocalChromeInsets.current
    return PaddingValues(bottom = insets.bottom + extraBottom)
}

@Composable
fun BottomBarSpace() = Spacer(Modifier.height(LocalChromeInsets.current.bottom + 16.dp))
