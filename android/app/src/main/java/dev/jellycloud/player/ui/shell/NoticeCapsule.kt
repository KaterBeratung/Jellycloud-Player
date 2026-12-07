package dev.jellycloud.player.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalStartAnimation
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.ServerAddresses
import kotlinx.coroutines.delay
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.pressFeedback

// Kapseln ueber der Reiterleiste (Vorlage: NoticeCapsule.swift der Apple-App), Handy und Tablet: die Frage "Filter und Sortierung merken?" (Apple Build
// 115.4) und der Hinweis "Verbunden über …" (115.9). In Form, Hoehe und Breite wie "Auf diesem Gerät fortsetzen" (`HandoffCapsule`), buendig mit der
// Reiterleiste und 8 dp darueber; ein Bedienelement ueber dem Inhalt, es schiebt nichts. Nie zwei Kapseln zugleich (Apple BottomCapsule): "Auf diesem
// Gerät fortsetzen" steht nur auf der Startseite, die Frage nur auf einer Mediathek; ein Hinweis steht vor der Frage, sie wartet hinter ihm.

/** Der Hinweis, der gerade ueber der Reiterleiste steht (Apple `AppModel.notice`); gehalten von `MainShell`, damit die Frage hinter ihm wartet. */
@Stable
class BottomNotice {
    var shown by mutableStateOf<AppModel.AddressNotice?>(null)
}

/**
 * "Filter und Sortierung merken?" (Wunsch des Nutzers an die Apple-App: "in der Kapsel wo Auf dem Gerät fortsetzen ist", X und Haken, "in einer kapsel
 * nicht getrennt"): links die Frage, rechts darin X und Haken als runde Knoepfe ohne eigenes Glas (kein Glas auf Glas), Trefferflaeche je 48 dp.
 * Haken: merken (die Auswahl, die gerade gilt, gleich mit); X: endgueltig nicht merken. Beides beantwortet die Frage fuer dieses Profil. Steht gerade
 * ein Hinweis (`waiting`), wartet sie, bis er geht.
 */
@Composable
fun BoxScope.FilterQuestionCapsule(waiting: Boolean = false) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val insets = LocalChromeInsets.current
    val reduced = LocalMotionReduced.current
    val question by model.libraryFilters.question.collectAsState()
    val account by model.account.collectAsState()
    val visible = question != null && question?.profile == account?.id && !waiting
    val bottom = TransformOrigin(0.5f, 1f)
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter),
        enter = if (reduced) fadeIn() else fadeIn(Motion.fade()) + scaleIn(Motion.move(), initialScale = 0.92f, transformOrigin = bottom),
        exit = if (reduced) fadeOut() else fadeOut(Motion.fade()) + scaleOut(Motion.move(), targetScale = 0.92f, transformOrigin = bottom),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Row(
            Modifier.padding(start = insets.side, end = insets.side, bottom = insets.bottom + 8.dp)
                .widthIn(max = TAB_BAR_MAX_WIDTH.dp).fillMaxWidth().heightIn(min = 56.dp)
                // Ohne Weichzeichner hinter dem Glas: dieselbe dichtere Fuellung wie "Auf diesem Gerät fortsetzen", damit der Text auf jedem Inhalt lesbar bleibt
                .background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape)
                .padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                .testTag("filterQuestion"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Die Bedienungshilfen lesen die Frage vor, sobald sie kommt; die beiden Knoepfe sind beschriftet
            Text(stringResource(R.string.remember_filters_question), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            CapsuleButton(JcIcons.Close, stringResource(R.string.remember_filters_no)) { model.libraryFilters.answer(false) }
            CapsuleButton(JcIcons.Check, stringResource(R.string.remember_filters_yes)) { model.libraryFilters.answer(true) }
        }
    }
}

/** Wie lange "Verbunden über …" steht, wenn niemand darauf tippt (Apple 115.9). */
internal const val ADDRESS_NOTICE_MS = 4_000L

/**
 * "Verbunden über <Adresse> (intern|extern)" (Apple 115.9, NoticeCapsule): nach dem Start, nach einem Profilwechsel und wenn die App selbst die
 * Adresse wechselt, nur fuer Profile mit zweiter Adresse (`AppModel.addressNotice`). Links das Symbol im Kreis (Haus intern, Globus extern), daneben
 * der Hinweis; er geht nach vier Sekunden oder mit einem Tippen.
 * - Regeln wie Apple BottomCapsule (`ServerAddresses.noticeStep`/`keepsNotice`): er wartet auf das Ende der Startanimation und auf einen schon
 *   sichtbaren Hinweis; steht "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er; ein schon sichtbarer weicht beiden. Die Frage
 *   "Filter und Sortierung merken?" wartet hinter ihm (`FilterQuestionCapsule`).
 * - Eine Adresse ist kein Wort: der Text bricht nach Punkten und Schraegstrichen um, der Port bleibt ganz (`ServerAddresses.breakable`); die
 *   Bedienungshilfen lesen ihn ohne die Umbruchstellen vor, sobald er erscheint. Nur Handy und Tablet (der Fernseher bekommt keinen).
 */
@Composable
fun BoxScope.AddressNoticeCapsule(state: BottomNotice) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val insets = LocalChromeInsets.current
    val reduced = LocalMotionReduced.current
    val splash = LocalStartAnimation.current
    val pending by model.addressNotice.collectAsState()
    val account by model.account.collectAsState()
    val handoff by model.handoff.capsuleShown.collectAsState()
    val playing by PlaybackHost.open.collectAsState()
    var shown by state::shown

    // Ein sichtbarer Hinweis weicht "Auf diesem Gerät fortsetzen", dem Player und einem anderen Profil
    LaunchedEffect(shown, handoff, playing, account?.id) {
        val s = shown ?: return@LaunchedEffect
        if (!ServerAddresses.keepsNotice(handoff, playing) || s.profile != account?.id) shown = null
    }
    // Ein bereitgestellter erscheint, wartet oder entfaellt
    LaunchedEffect(pending, splash, handoff, playing, shown, account?.id) {
        val n = pending ?: return@LaunchedEffect
        if (n.profile != account?.id) return@LaunchedEffect model.takeAddressNotice(n.id)
        when (ServerAddresses.noticeStep(splash, shown != null, handoff, playing)) {
            ServerAddresses.Step.DROP -> model.takeAddressNotice(n.id)
            ServerAddresses.Step.SHOW -> { shown = n; model.takeAddressNotice(n.id) }
            ServerAddresses.Step.WAIT -> Unit
        }
    }
    LaunchedEffect(shown?.id) {
        if (shown == null) return@LaunchedEffect
        delay(ADDRESS_NOTICE_MS)
        shown = null
    }

    // Beim Ausblenden steht noch der Text des gehenden Hinweises da
    var last by remember { mutableStateOf<AppModel.AddressNotice?>(null) }
    shown?.let { last = it }
    val bottom = TransformOrigin(0.5f, 1f)
    AnimatedVisibility(
        shown != null, Modifier.align(Alignment.BottomCenter),
        enter = if (reduced) fadeIn() else fadeIn(Motion.fade()) + scaleIn(Motion.move(), initialScale = 0.92f, transformOrigin = bottom),
        exit = if (reduced) fadeOut() else fadeOut(Motion.fade()) + scaleOut(Motion.move(), targetScale = 0.92f, transformOrigin = bottom),
    ) {
        val n = last ?: return@AnimatedVisibility
        val internal = n.kind == ServerAddresses.Kind.INTERNAL
        val text = stringResource(if (internal) R.string.address_internal else R.string.address_external, n.address)
        val label = text.replace(n.address, ServerAddresses.breakable(n.address))
        val dismiss = stringResource(R.string.notice_dismiss)
        val shape = RoundedCornerShape(28.dp)
        val interaction = remember { MutableInteractionSource() }
        Row(
            Modifier.padding(start = insets.side, end = insets.side, bottom = insets.bottom + 8.dp)
                .widthIn(max = TAB_BAR_MAX_WIDTH.dp).fillMaxWidth()
                // Dieselbe dichtere Fuellung und dasselbe Glas wie "Auf diesem Gerät fortsetzen"; gedrueckt gibt die Kapsel leicht nach
                .background(Color.Black.copy(alpha = 0.5f), shape).floatingGlass(shape).clip(shape)
                .pressFeedback(interaction, 0.98f, focusShape = shape)
                // Ein ausblendender Hinweis nimmt kein Tippen mehr an
                .clickable(interaction, null, enabled = shown != null, role = Role.Button, onClickLabel = dismiss) { shown = null }
                .semantics { contentDescription = text; liveRegion = LiveRegionMode.Polite }
                .heightIn(min = 56.dp).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                .testTag("addressNotice"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (internal) JcIcons.HouseFill else JcIcons.Globe, null, tint = theme.text, modifier = Modifier.size(20.dp))
            }
            Text(label, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text,
                modifier = Modifier.weight(1f).clearAndSetSemantics { })
        }
    }
}

/** Ein Symbol auf einer runden Flaeche (40 dp, wie das Symbol links in "Auf diesem Gerät fortsetzen") in einer Trefferflaeche von 48 dp. */
@Composable
private fun CapsuleButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).pressFeedback(interaction).clip(CircleShape)
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = theme.text, modifier = Modifier.size(20.dp))
        }
    }
}
