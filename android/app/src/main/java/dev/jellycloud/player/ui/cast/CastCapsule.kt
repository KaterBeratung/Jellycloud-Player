package dev.jellycloud.player.ui.cast

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.CastHub
import dev.jellycloud.player.app.CastPhase
import dev.jellycloud.player.app.CastState
import dev.jellycloud.player.app.CastState.AskKind
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.core.BottomCapsule
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuHeading
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.floatingGlass
import dev.jellycloud.player.design.glass
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.home.PositionLine
import dev.jellycloud.player.ui.home.SessionTitleButton
import dev.jellycloud.player.ui.home.StreamThumb
import dev.jellycloud.player.ui.home.rememberSessionTitleOpener
import dev.jellycloud.player.ui.home.rememberTicker
import dev.jellycloud.player.ui.shell.BottomCapsuleState
import dev.jellycloud.player.ui.shell.CAPSULE_HEIGHT
import dev.jellycloud.player.ui.shell.standsAs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val SHAPE = RoundedCornerShape(28.dp)

/** So lange wartet die Karte auf ihren Titel, wenn sie von selbst aufklappen soll. */
private const val CARD_WAIT_MS = 10_000L

/**
 * Was laeuft, ueber der Reiterleiste jeder Seite (`BottomCapsules`), gebaut wie "Läuft auf …" anderer Geraete (`HandoffCapsule`): zu ein Streifen mit Titel,
 * Fortschritt und Pause, offen (`state.cardOpen`) die Fernbedienung. `shown` falsch: sie blendet aus, zeigt ihren letzten Stand und nimmt nichts mehr an.
 */
@Composable
fun CastCapsule(state: BottomCapsuleState, current: CastState, shown: Boolean, modifier: Modifier) {
    val reduced = LocalMotionReduced.current
    val last = remember { object { var cast = current; var open = false } }
    if (shown) { last.cast = current; last.open = state.cardOpen }
    val cast = last.cast
    val session = cast.session ?: return
    val running = cast.phase == CastPhase.PLAYING
    val now = rememberTicker(shown && running)
    val shade by animateColorAsState(Color.Black.copy(alpha = if (last.open) 0.94f else 0.5f), Motion.fade(), label = "castShade")
    Column(
        modifier.background(shade, SHAPE).floatingGlass(SHAPE).clip(SHAPE)
            .then(if (reduced) Modifier else Modifier.animateContentSize(Motion.move())).testTag("castCapsule"),
    ) {
        if (last.open) Card(state, cast, session, shown, now) else Strip(state, cast, session, shown, now)
    }
}

/** "Läuft auf …", "Pausiert auf …" oder was sonst gerade geschieht. */
@Composable
private fun head(cast: CastState): String =
    castStatus(cast) ?: stringResource(if (cast.phase == CastPhase.PAUSED) R.string.paused_on else R.string.playing_on, cast.device?.name.orEmpty())

@Composable
private fun Strip(state: BottomCapsuleState, cast: CastState, session: Handoff.Session, shown: Boolean, now: Long) {
    val theme = LocalTheme.current
    val head = head(cast)
    val title = Handoff.titleLine(session)
    val share = Handoff.position(session, cast.phase != CastPhase.PLAYING, now).second
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.standsAs(BottomCapsule.CAST).fillMaxWidth().heightIn(min = CAPSULE_HEIGHT)
            // Der Fortschritt als feine Linie auf der Unterkante, soweit sie gerade ist
            .drawWithContent {
                drawContent()
                val inset = 28.dp.toPx()
                val line = 2.dp.toPx()
                val width = size.width - 2 * inset
                drawRect(Color.White.copy(alpha = 0.16f), Offset(inset, size.height - line), Size(width, line))
                drawRect(Color.White.copy(alpha = 0.85f), Offset(inset, size.height - line), Size(width * share, line))
            }
            .pressFeedback(interaction, 0.98f, focusShape = SHAPE)
            .clickable(interaction, null, enabled = shown, role = Role.Button, onClickLabel = stringResource(R.string.expand)) { state.cardOpen = true }
            .semantics { contentDescription = "$head: $title" }
            .padding(start = 10.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(38.dp).glass(CircleShape), contentAlignment = Alignment.Center) { CastGlyph(cast.phase, 19.dp) }
        Column(Modifier.weight(1f)) {
            Text(head, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = JcType.footnote, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlayButton(cast, shown, 40.dp)
        Icon(JcIcons.ChevronUp, null, tint = theme.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Card(state: BottomCapsuleState, cast: CastState, session: Handoff.Session, shown: Boolean, now: Long) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val prefs by model.prefs.collectAsState()
    val openTitle = rememberSessionTitleOpener()
    val active = shown && cast.listens
    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(head(cast), style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            TonalIconButton(JcIcons.ChevronDown, stringResource(R.string.collapse), { state.cardOpen = false }, size = 38.dp, iconSize = 18.dp)
        }
        val (title, episode) = Handoff.itemLines(session)
        SessionTitleButton(session, { state.cardOpen = false; openTitle(session) }, Modifier.fillMaxWidth()) {
            StreamThumb(session, 96.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                episode?.let { Text(it, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
        Timeline(cast, session, active, now)
        // Aussen die Spuren und die naechste Folge, in der Mitte das Abspielen: fehlt eines, bleibt sein Platz, und nichts rueckt
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Tracks(cast, active)
            StepButton(JcIcons.Restart, stringResource(R.string.casting_back, prefs.skipSeconds), prefs.skipSeconds, active && cast.canSeek) { model.cast.skip(-prefs.skipSeconds) }
            PlayButton(cast, shown, 56.dp)
            StepButton(JcIcons.Refresh, stringResource(R.string.casting_forward, prefs.skipSeconds), prefs.skipSeconds, active && cast.canSeek) { model.cast.skip(prefs.skipSeconds) }
            if (cast.hasNext) PlainIconButton(JcIcons.SkipNext, stringResource(R.string.casting_next), { model.cast.next() }, enabled = active) else Spacer(Modifier.size(48.dp))
        }
        CastVolumeRow(cast)
        if (cast.mine) PrimaryButton(stringResource(R.string.resume_here), { model.cast.here() }, fullWidth = true, enabled = active, icon = JcIcons.Play)
        EndButton(cast, shown) { state.cardOpen = false }
    }
}

/** Pause/Abspielen; ein Ring, solange der Fernseher laedt oder nicht zu erreichen ist. */
@Composable
private fun PlayButton(cast: CastState, shown: Boolean, size: Dp) {
    val model = LocalAppModel.current
    val paused = cast.phase == CastPhase.PAUSED
    Box(contentAlignment = Alignment.Center) {
        TonalIconButton(if (paused) JcIcons.Play else JcIcons.Pause,
            stringResource(if (paused) R.string.play_on_device else R.string.pause_on_device, cast.device?.name.orEmpty()),
            { model.cast.toggle() }, size = size, iconSize = size * 0.42f, enabled = shown && cast.listens)
        if (!cast.listens || cast.phase == CastPhase.BUFFERING) CircularProgressIndicator(Modifier.size(size), color = Color.White.copy(alpha = 0.6f), strokeWidth = 2.dp)
    }
}

/** Zurueck und vor um die eingestellte Sprungweite, mit der Zahl im Pfeil wie im Player. */
@Composable
private fun StepButton(arrow: ImageVector, label: String, seconds: Int, enabled: Boolean, onClick: () -> Unit) {
    val ink = LocalTheme.current.text.copy(alpha = if (enabled) 1f else 0.38f)
    Box(contentAlignment = Alignment.Center) {
        PlainIconButton(arrow, label, onClick, enabled = enabled)
        // Teil des Zeichens: mit grosser Schrift laege die Zahl auf dem Pfeil
        Text("$seconds", fontSize = with(LocalDensity.current) { 8.dp.toSp() }, fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** Die Zeitleiste zum Ziehen, darunter Stelle und Gesamtdauer; gesprungen wird beim Loslassen. Laesst sich der Titel dort nicht springen, nur die Stelle. */
@Composable
private fun Timeline(cast: CastState, session: Handoff.Session, active: Boolean, now: Long) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val still = cast.phase != CastPhase.PLAYING
    val length = session.nowPlaying?.runTimeTicks ?: 0L
    if (!cast.canSeek || length <= 0) return PositionLine(session, still, now)
    var drag by remember(session.nowPlaying?.id) { mutableStateOf<Long?>(null) }
    val at = drag ?: Handoff.livePositionTicks(session, still, now)
    val label = stringResource(R.string.casting_timeline)
    Column {
        Slider(
            at.toFloat() / length, { drag = (it * length).toLong() }, enabled = active,
            onValueChangeFinished = { drag?.let(model.cast::seekTo); drag = null },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = "${Handoff.clock(at)} / ${Handoff.clock(length)}" },
        )
        Row {
            Text(Handoff.clock(at), style = JcType.caption, color = theme.muted, modifier = Modifier.weight(1f))
            Text(Handoff.clock(length), style = JcType.caption, color = theme.muted)
        }
    }
}

/** "Ton & Untertitel"; waehrend ein Wechsel laeuft (der Empfaenger laedt dabei neu), nimmt das Menue keinen zweiten an. */
@Composable
private fun Tracks(cast: CastState, active: Boolean) {
    val model = LocalAppModel.current
    val tracks = cast.tracks?.takeIf { it.audio.size > 1 || it.subtitles.isNotEmpty() } ?: return Spacer(Modifier.size(48.dp))
    // Nimmt der Fernseher gerade nichts an, ist es zu und geht danach nicht von selbst wieder auf
    var open by remember(active) { mutableStateOf(false) }
    Box {
        PlainIconButton(JcIcons.Subtitles, stringResource(R.string.casting_tracks), { open = true }, enabled = active && !tracks.busy)
        AppMenu(open, { open = false }) {
            if (tracks.audio.size > 1) {
                AppMenuHeading(stringResource(R.string.audio))
                tracks.audio.forEach { t -> AppMenuItem(t.label, { open = false; model.cast.setAudio(t.index) }, checked = t.index == tracks.audioIndex) }
            }
            if (tracks.subtitles.isNotEmpty()) {
                if (tracks.audio.size > 1) AppMenuDivider()
                AppMenuHeading(stringResource(R.string.subtitles))
                AppMenuItem(stringResource(R.string.off), { open = false; model.cast.setSubtitles(-1) }, checked = tracks.subtitleIndex < 0)
                tracks.subtitles.forEach { t -> AppMenuItem(t.label, { open = false; model.cast.setSubtitles(t.index) }, checked = t.index == tracks.subtitleIndex) }
            }
        }
    }
}

/**
 * Wann die Karte von selbst auf- und zugeht: auf mit dem Start einer Wiedergabe und nach einem Tipp auf die Mitteilung des Systems (`CastHub.cardWanted`), zu
 * mit dem Ende (sonst stuende an ihrer Stelle die Karte eines anderen Geraets offen).
 */
@Composable
fun CastCardRules(state: BottomCapsuleState) {
    val model = LocalAppModel.current
    val cast by model.cast.state.collectAsState()
    val wanted by CastHub.cardWanted.collectAsState()
    LaunchedEffect(cast.playing) { if (!cast.playing) state.cardOpen = false }
    LaunchedEffect(wanted) {
        if (!wanted) return@LaunchedEffect
        if (withTimeoutOrNull(CARD_WAIT_MS) { model.cast.state.first { it.playing } } != null) {
            // Erst danach: mit dem Beginn klappt eine offene Karte eines anderen Geraets zu (`rememberHandoffOffers`)
            withFrameNanos { }
            state.cardOpen = true
        }
        CastHub.cardWanted.value = false
    }
}

/**
 * Rueckfragen und Meldungen der Uebertragung, auf jeder Seite. Was der Nutzer entscheiden kann, fragt ein Dialog; alles andere sagt kurz die Kapsel ueber der
 * Reiterleiste (`BottomCapsuleState.showRetry`), bei offener Geraeteliste diese selbst, im Player er (`PlaybackHost.followCast`).
 */
@Composable
fun CastMessages(state: BottomCapsuleState) {
    val model = LocalAppModel.current
    val hub = model.cast
    val cast by hub.state.collectAsState()
    cast.ask?.let { ask ->
        val no = { hub.answer(false) }
        when (ask.kind) {
            AskKind.REPLACE -> CastDialog(stringResource(R.string.casting_replace_title, ask.device, ask.title.orEmpty()), stringResource(R.string.casting_replace_text, ask.next.orEmpty()),
                stringResource(R.string.casting_replace), { hub.answer(true) }, stringResource(R.string.cancel), no, no)
            AskKind.PLAIN -> CastDialog(stringResource(R.string.casting_plain_title), stringResource(R.string.casting_plain_text, ask.device),
                stringResource(R.string.casting_plain), { hub.answer(true) }, stringResource(R.string.cancel), no, no)
        }
    }
    val error = cast.error ?: return
    val text = error.text(LocalContext.current)
    if (error.title != null) {
        CastDialog(text, null, stringResource(R.string.try_again), hub::retry, stringResource(R.string.casting_play_here), hub::failedHere, hub::dismissError)
    } else LaunchedEffect(error.seq, cast.searching) {
        if (cast.searching || PlaybackHost.isActive) return@LaunchedEffect
        state.showRetry(ConnectionTrouble.Notice(text, null))
        hub.dismissError()
    }
}

/** Im Querformat mit grosser Schrift ist fuer den ganzen Text kein Platz: er laesst sich verschieben. */
@Composable
private fun CastDialog(title: String, text: String?, confirm: String, onConfirm: () -> Unit, other: String, onOther: () -> Unit, onDismiss: () -> Unit) =
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = text?.let { { Text(it, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(confirm, onConfirm) }, dismissButton = { TextButton(other, onOther) })
