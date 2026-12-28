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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.text.TextStyle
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
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.GlowVeil
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvPageHeader
import dev.jellycloud.player.design.barFill
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.design.rememberImageAttempt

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
fun TabBar(nav: Navigator, frame: TabBarFrame, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .padding(start = frame.side, end = frame.side, bottom = frame.bottom)
            .widthIn(max = TAB_BAR_MAX_WIDTH.dp)
            .fillMaxWidth()
            .height(TAB_BAR_HEIGHT.dp)
            .testTag("tabBar")
            .floatingGlass(shape, fill = barFill(theme), backdrop = backdrop)
            .padding(TAB_INSET.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { t -> TabItem(t, t == nav.tab, Modifier.weight(1f).fillMaxHeight()) { nav.select(t) } }
    }
}

@Composable
private fun TabItem(tab: MainTab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val pill by animateFloatAsState(if (selected) 1f else 0f, Motion.move(), label = "tabPill")
    val color by animateColorAsState(if (selected) theme.text else theme.muted, Motion.fade(), label = "tabColor")
    val title = tab.title
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.13f * pill), RoundedCornerShape(percent = 50))
            .pressFeedback(interaction, fade = false)
            .selectable(selected, interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(tab.icon, null, tint = color, modifier = Modifier.size(23.dp))
            CappedFontScale(1.15f) {
                Text(title, style = JcType.caption2.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1)
            }
        }
    }
}

/** Kopf der ersten Seite eines Reiters: grosser Titel links, Profil rechts. Fuer TalkBack eine Ueberschrift. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = { ProfileButton() }) {
    val layout = LocalLayout.current
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .padding(start = layout.pad, end = layout.pad - 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderTitle(title, JcType.largeTitle, Modifier.weight(1f))
        trailing()
    }
}

/**
 * Titel einer Kopfzeile, einzeilig. Neben mehreren Werkzeugen (schmales Handy, grosse Schrift) wird er kleiner, statt nach wenigen Buchstaben
 * abzubrechen ("Koll…"), notfalls auch bei grosser Schrift bis 16 dp; der Platz bleibt so hoch wie die volle Schrift, er steht weiter auf der
 * Mitte der Knoepfe.
 */
@Composable
internal fun HeaderTitle(title: String, style: TextStyle, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = with(LocalDensity.current) { style.lineHeight.toDp() }), contentAlignment = Alignment.CenterStart) {
        Text(title, style = style, color = LocalTheme.current.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = with(LocalDensity.current) { 16.dp.toSp() }, maxFontSize = style.fontSize, stepSize = 1.sp),
            modifier = Modifier.semantics { heading() })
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
        // Fernseher: kein Zurueck-Pfeil (die Taste der Fernbedienung), der Titel gross und fett wie auf jeder Seite dort (bis 1.2.127 duenn wie Google TV)
        TvPageHeader(title, null, modifier.tvPageTop()) { trailing?.invoke() }
        return
    }
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .height(64.dp).padding(horizontal = 4.dp + layout.side),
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
        // Der Verlauf ist durchscheinend: der dunkle Grund haelt Buchstabe und Symbol lesbar, auch auf dem weissen Platz des Fokus (Fernseher)
        Modifier.size(size).clip(CircleShape).background(theme.bg)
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
    if (url == null) return
    val attempt = rememberImageAttempt(url)
    androidx.compose.runtime.key(attempt.number) {
        coil3.compose.AsyncImage(url, null, Modifier.size(64.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop, onState = attempt::report)
    }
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
    var leaving by retained("profileMenuSignOut") { mutableStateOf(false) }
    val spoken = stringResource(R.string.profile_a11y, account?.displayName.orEmpty()) +
        if (notices.notice > 0) ", " + pluralStringResource(R.plurals.new_notifications, notices.notice, notices.notice) else ""
    Box {
        // Das Profilbild selbst ist der Knopf
        // Fernseher: rund in der Glaskapsel, so hoch wie die Reiter
        HeaderCircleButton(spoken, { open = true }, if (inTopBar) TV_TAB_HEIGHT.dp else 48.dp, onClickLabel = stringResource(R.string.profile), tv = inTopBar) {
            Box {
                Avatar(account, if (inTopBar) 24.dp else 38.dp, profileIcon = true)
                // Auf dem Rand des Bildes (Apple `person.crop.circle.badge`; bis 1.2.127 daneben, in der Ecke des Knopfs), mit duennem Rand in der Farbe der
                // Seite, damit er sich vom Bild abhebt. Fernseher: so gross wie bei Apple TV (`UnreadDot`, 13 und 2 pt)
                if (notices.notice > 0) Box(Modifier.align(Alignment.TopEnd).padding(top = 0.5.dp, end = 0.5.dp).size(if (inTopBar) 7.dp else 11.dp)
                    .background(theme.bg, CircleShape).padding(if (inTopBar) 1.dp else 1.5.dp).background(JcTheme.Badge, CircleShape))
            }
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
            AppMenuItem(stringResource(R.string.sign_out), { open = false; leaving = true }, JcIcons.Logout, danger = true)
        }
    }
    if (leaving) SignOutDialog { leaving = false }
}

/** "Abmelden?" vor dem Abmelden, im Profilmenue wie in den Einstellungen: es nimmt auch die Seerr-Verbindung und die Mitteilungen des Profils mit. */
@Composable
internal fun SignOutDialog(onDismiss: () -> Unit) {
    val model = LocalAppModel.current
    val account by model.account.collectAsState()
    ConfirmDialog(stringResource(R.string.sign_out_q), stringResource(R.string.sign_out_message, account?.displayName.orEmpty()), stringResource(R.string.sign_out),
        onConfirm = model::signOut, onDismiss = onDismiss, danger = true)
}

/** Wie weit der Verlauf `TopVeil` unter die Statusleiste reicht: ueber die Hoehe des Zurueck-Knopfs und von "…" (Apple 62 pt). */
internal val TOP_VEIL = 62.dp

/**
 * Verlauf oben auf einer Seite ohne feste Kopfzeile (Detailseiten, Personen; Apple `TopScrollVeil`), Handy und Tablet: in der Farbe der Seite samt ihrem
 * oberen Ambient Glow. `shown`, sobald ihr Inhalt dort durchlaeuft: er tritt hinter Uhr, Akku und den Knoepfen zurueck. In Ruhe reicht das Bild bis an den
 * Rand. Steht zwischen Inhalt und Knoepfen. Bis 1.2.127 lag ein Streifen dieser Art immer ueber jeder Seite, auch ueber ihrem Bild und den Knoepfen.
 */
@Composable
internal fun BoxScope.TopVeil(shown: Boolean) {
    if (LocalLayout.current.isTV) return
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val strength by animateFloatAsState(if (shown) 1f else 0f, Motion.fade(), label = "topVeil")
    GlowVeil(LocalEntry.current?.page?.glowScope(), glow = true, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(status + TOP_VEIL)
        .graphicsLayer { alpha = strength }, 0f to 1f, 0.55f to 0.88f, 1f to 0f)
}

/** Innenabstand fuer scrollende Seiten: unten Platz fuer die Reiterleiste und die Kapsel, die ueber ihr steht (die Uebertragung auf jeder Seite). */
@Composable
fun pageContentPadding(extraBottom: Dp = 16.dp): PaddingValues {
    val insets = LocalChromeInsets.current
    return PaddingValues(bottom = insets.bottom + extraBottom + standingCapsuleSpace())
}

@Composable
fun BottomBarSpace() = Spacer(Modifier.height(LocalChromeInsets.current.bottom + 16.dp + standingCapsuleSpace()))
