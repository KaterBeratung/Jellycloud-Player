package dev.jellycloud.player.ui.cast

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.jellycloud.player.R
import dev.jellycloud.player.app.CastDevice
import dev.jellycloud.player.app.CastPhase
import dev.jellycloud.player.app.CastState
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.design.AppSheet
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSlider
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.TextButton
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** So hoch ist das Blatt mindestens: fuer die ersten Geraete ist Platz, und beim Verbinden bleibt seine Oberkante stehen. */
private val SHEET_MIN = 340.dp
/** So lange (ms) nimmt die Zeile nach dem Waehlen kein "Abbrechen" an: der zweite Tipp eines Doppeltipps galt noch dem Geraet. */
private const val CANCEL_AFTER = 500L

/**
 * "Übertragen auf": die Geraete, gesucht nur, solange das Blatt offen ist (C8). Verbunden stehen oben das Geraet, was es tut, die Lautstaerke und "Übertragung
 * beenden", darunter die anderen Geraete und, solange dort etwas laeuft, dieses als Rueckweg.
 */
@Composable
fun CastSheet(onClose: () -> Unit) {
    val model = LocalAppModel.current
    val cast by model.cast.state.collectAsState()
    // Im Hintergrund ruht die Suche: dort kostet sie nur Akku und Netz
    LifecycleStartEffect(model) {
        model.cast.search(true)
        onStopOrDispose { model.cast.search(false) }
    }
    // Was das Blatt selbst sagt (unten; `CastMessages` wartet solange), hat sich mit ihm erledigt
    DisposableEffect(model) { onDispose { if (model.cast.state.value.error?.title == null) model.cast.dismissError() } }
    AppSheet(onClose) { close ->
        CastVolumeKeys()
        Column(Modifier.heightIn(min = SHEET_MIN).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("castSheet"),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (cast.connected) Connected(cast, close)
            else Text(stringResource(R.string.casting_to), style = JcType.title2, color = LocalTheme.current.text, modifier = Modifier.semantics { heading() })
            // Laeuft ein Titel deshalb nicht, fragt `CastMessages`, wie es weitergeht
            cast.error?.takeIf { it.title == null }?.let { ErrorLine(it.text(LocalContext.current)) }
            Devices(cast, close)
        }
    }
}

@Composable
private fun Connected(cast: CastState, close: () -> Unit) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CastGlyph(cast.phase, 28.dp)
        Column(Modifier.weight(1f)) {
            Text(cast.device?.name.orEmpty(), style = JcType.title2, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
            Text(castStatus(cast) ?: Handoff.titleLine(cast.session), style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    CastVolumeRow(cast)
    EndButton(cast) { close() }
}

/** "Übertragung beenden"; "Trennen", wo sich von hier nichts beenden laesst: der Fernseher spielt dann weiter. */
@Composable
internal fun EndButton(cast: CastState, enabled: Boolean = true, done: () -> Unit) {
    val model = LocalAppModel.current
    SecondaryButton(stringResource(if (cast.endable) R.string.casting_stop else R.string.casting_disconnect),
        { if (cast.endable) model.cast.stop() else model.cast.disconnect(); done() }, fullWidth = true, enabled = enabled)
}

@Composable
private fun ErrorLine(text: String) {
    val theme = LocalTheme.current
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(JcIcons.Warning, null, tint = theme.text, modifier = Modifier.size(20.dp))
        Text(text, style = JcType.subheadline, color = theme.text)
    }
}

@Composable
private fun Devices(cast: CastState, close: () -> Unit) {
    val model = LocalAppModel.current
    val current = cast.device
    // Das Geraet, mit dem gerade verbunden wird, bleibt stehen, auch wenn die Suche es kurz verliert
    val devices = when {
        cast.connected -> cast.devices.filter { it.id != current?.id }
        current != null && cast.devices.none { it.id == current.id } -> cast.devices + current
        else -> cast.devices
    }
    val back = cast.playing && cast.mine
    if (devices.isNotEmpty() || back) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.06f))) {
        devices.forEach { d ->
            val busy = cast.phase == CastPhase.CONNECTING && d.id == current?.id
            key(d.id) { DeviceRow(d, busy, if (busy) castStatus(cast) else d.detail, { model.cast.connect(d.id) }, { model.cast.disconnect() }) }
        }
        if (back) {
            val tablet = LocalLayout.current.isTablet
            Line(if (tablet) JcIcons.Tablet else JcIcons.Phone, stringResource(if (tablet) R.string.casting_this_tablet else R.string.casting_this_phone),
                stringResource(R.string.resume_here), null, enabled = cast.listens) { model.cast.here(); close() }
        }
    } else if (cast.noNetwork) Note(null, stringResource(R.string.casting_no_network))
    else if (!cast.nothingFound) Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), color = LocalTheme.current.text, strokeWidth = 2.dp)
        Text(stringResource(R.string.casting_searching), style = JcType.body, color = LocalTheme.current.muted)
    }
    // Verbunden, und es gibt nur dieses eine Geraet: nichts zu sagen
    else if (!cast.connected) Column(horizontalAlignment = Alignment.Start) {
        Note(stringResource(R.string.casting_none), stringResource(if (LocalLayout.current.isTablet) R.string.casting_none_tablet else R.string.casting_none_phone))
        // Buendig mit dem Text darueber: der Rand des Textknopfs steht davor
        TextButton(stringResource(R.string.casting_search_again), { model.cast.search(true) }, Modifier.padding(top = 8.dp).offset(x = (-12).dp))
    }
}

@Composable
private fun Note(title: String?, text: String) {
    val theme = LocalTheme.current
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        title?.let { Text(it, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text) }
        Text(text, style = JcType.subheadline, color = theme.muted)
    }
}

/** Ein Geraet der Liste; solange mit ihm verbunden wird (busy), bricht ein Tipp das ab. */
@Composable
private fun DeviceRow(d: CastDevice, busy: Boolean, detail: String?, connect: () -> Unit, cancel: () -> Unit) {
    var cancels by remember(busy) { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (!busy) return@LaunchedEffect
        delay(CANCEL_AFTER)
        cancels = true
    }
    Line(JcIcons.Tv, d.name, detail, if (busy) stringResource(R.string.cancel) else null, busy) { if (!busy) connect() else if (cancels) cancel() }
}

@Composable
private fun Line(icon: ImageVector, name: String, detail: String?, clickLabel: String?, busy: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val theme = LocalTheme.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled, onClickLabel = clickLabel, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(theme.text.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = theme.text, strokeWidth = 2.dp)
            else Icon(icon, null, tint = theme.text, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = JcType.body, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Was das Geraet tut, solange kein Titel spielt; null: es spielt einer (oder haelt an), oder es ist keines gewaehlt. */
@Composable
internal fun castStatus(cast: CastState): String? {
    val device = cast.device?.name.orEmpty()
    return when (cast.phase) {
        CastPhase.CONNECTING -> stringResource(R.string.casting_connecting, device)
        CastPhase.LOST -> stringResource(R.string.casting_reconnecting, device)
        CastPhase.LOADING -> stringResource(R.string.casting_loading, device)
        CastPhase.READY -> stringResource(R.string.casting_ready)
        else -> null
    }
}

/** Lautstaerke des Fernsehers, im Blatt und in der Karte; bei manchen regelt sie nur seine Fernbedienung. */
@Composable
internal fun CastVolumeRow(cast: CastState) {
    val model = LocalAppModel.current
    val v = cast.volume ?: return
    if (v.fixed) {
        Text(stringResource(R.string.casting_volume_fixed), style = JcType.footnote, color = LocalTheme.current.muted)
        return
    }
    val percent = (v.level * 100).roundToInt()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PlainIconButton(if (v.muted) JcIcons.VolumeMute else JcIcons.Volume, stringResource(if (v.muted) R.string.casting_unmute else R.string.casting_mute),
            { model.cast.setMuted(!v.muted) }, enabled = cast.louder)
        JcSlider(percent, { model.cast.setVolume(it / 100.0) }, {}, stringResource(R.string.casting_volume), stringResource(R.string.percent_spoken, percent),
            Modifier.weight(1f), enabled = cast.louder)
    }
}

/**
 * Die Lautstaerketasten gelten dem Fernseher, solange er sich von hier regeln laesst. Je Fenster einmal: die Hauptansicht und das Blatt haben je ein eigenes
 * (spielt dort etwas, gaebe das System die Tasten sonst selbst an ihn weiter; ohne laufenden Titel nicht).
 */
@Composable
internal fun CastVolumeKeys() {
    val model = LocalAppModel.current
    val view = LocalView.current
    DisposableEffect(view, model) {
        val keys = ViewCompat.OnUnhandledKeyEventListenerCompat { _, e ->
            val up = when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> true
                KeyEvent.KEYCODE_VOLUME_DOWN -> false
                else -> return@OnUnhandledKeyEventListenerCompat false
            }
            model.cast.volumeKey(up, pressed = e.action == KeyEvent.ACTION_DOWN)
        }
        ViewCompat.addOnUnhandledKeyEventListener(view, keys)
        onDispose { ViewCompat.removeOnUnhandledKeyEventListener(view, keys) }
    }
}
