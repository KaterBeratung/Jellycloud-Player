package dev.jellycloud.player.ui.connect

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.QuickConnect
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalContentRefresh
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.endsPrimaryWait
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Maske "Quick Connect" (Vorlage: QuickConnectAuthorizeView der Apple-App): das Profil `account` meldet ein anderes Geraet an, das einen sechsstelligen
 * Code zeigt. Gestaltet wie die Karte der Anmeldung, aber ohne deren Kopf: "Quick Connect" steht schon als Titel darueber. Der Code lebt nur hier und in
 * der einen Anfrage. Er gehoert zur Seite: Drehen laesst ihn und eine laufende Bestaetigung stehen, mit der Seite ist er weg. `refused` wie
 * `AppModel.refused`.
 */
@Composable
fun QuickConnectAuthorizeScreen(account: StoredAccount, client: JellyfinClient, refused: suspend (JellyfinError) -> JellyfinError?, onClose: () -> Unit,
                                modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val tv = LocalLayout.current.isTV
    val scope = rememberPageScope()
    val authorizer = retained("quickConnect ${client.baseUrl}") {
        QuickConnect.Authorizer({ client.quickConnectEnabled(strict = true) }, { code ->
            if (!client.quickConnectAuthorize(code)) throw JellyfinError("HTTP 500", 500)
        }, refused)
    }
    val view by authorizer.view.collectAsState()
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue()) }
    val input = remember { FocusRequester() }
    val action = remember { FocusRequester() } // was die Karte ausser dem Feld gerade bietet: "Bestätigen", "Fertig" oder "Erneut prüfen"
    val keyboard = LocalSoftwareKeyboardController.current
    loadInStack("quickConnect", authorizer) { authorizer.prepare() }
    val refresh = LocalContentRefresh.current
    LaunchedEffect(authorizer, refresh) { refresh.drop(1).collect { authorizer.catchUp() } }
    // Der Fokus der Fernbedienung bleibt in der Karte (bis 1.2.127 lag er nach dem Bestaetigen und bei ausgeschaltetem Quick Connect nirgends). Im Feld
    // steht er, solange Ziffern fehlen: nach einer Meldung ginge dort die Tastatur auf und laege ueber ihr. Er folgt der Maske selbst, nicht ihren Bildern:
    // lehnt ein naher Server den Code ab, bevor eines das Bestaetigen zeigt, bliebe er sonst im Feld
    LaunchedEffect(authorizer) {
        authorizer.view.map { it.phase }.distinctUntilChanged().collectLatest { phase ->
            withFrameNanos { }
            val next = if (phase == QuickConnect.Phase.READY && !QuickConnect.isComplete(authorizer.code)) input else action
            runCatching { next.requestFocus() }
        }
    }
    Column(
        modifier.widthIn(max = 480.dp).fillMaxWidth().background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        when (view.phase) {
            QuickConnect.Phase.CHECKING -> {
                // Fernseher: solange geprueft wird, ruht der Fokus hier; sonst gaebe es in der Karte nichts, und er spraenge in die Leiste
                CircularProgressIndicator(Modifier.size(28.dp).then(if (tv) Modifier.focusRequester(action).focusable() else Modifier), color = theme.muted, strokeWidth = 2.5.dp)
                Text(stringResource(R.string.qc_checking), style = JcType.subheadline, color = theme.muted)
            }
            QuickConnect.Phase.DISABLED -> {
                Outcome(JcIcons.Warning, JcTheme.Warning, stringResource(R.string.qc_off_title), stringResource(R.string.qc_off))
                SecondaryButton(stringResource(R.string.qc_check_again), { scope.launch { authorizer.prepare() } }, Modifier.focusRequester(action))
            }
            QuickConnect.Phase.DONE -> {
                Outcome(JcIcons.CheckCircleFill, JcTheme.SwitchOn, stringResource(R.string.qc_done_title), stringResource(R.string.qc_done_note, account.userName))
                PrimaryButton(stringResource(R.string.done), onClose, Modifier.focusRequester(action), fullWidth = false)
            }
            QuickConnect.Phase.READY, QuickConnect.Phase.WORKING -> {
                Text(stringResource(R.string.qc_enter_code),
                    style = JcType.subheadline.balanced(), color = theme.muted, textAlign = TextAlign.Center)
                val invalid = QuickConnect.concernsCode(view.error)
                // Das Eingabefeld ist das Element fuer Tastatur und TalkBack; die Kacheln sind nur sein Bild
                val codeLabel = stringResource(R.string.qc_other_code)
                val ready = view.phase == QuickConnect.Phase.READY
                Box(Modifier.testTag("quickConnectDigits"), contentAlignment = Alignment.Center) {
                    QuickConnectDigits(view.code, entry = true, focused = focused, invalid = invalid)
                    BasicTextField(
                        // Die Einfuegemarke steht immer am Ende (der Text ist unsichtbar, eine Stelle darin gibt es fuer den Nutzer nicht; Apple Review
                        // Build 93); eine Zusammensetzung der Tastatur bleibt, solange der Text derselbe ist
                        value = (field.takeIf { it.text == view.code } ?: TextFieldValue(view.code)).copy(selection = TextRange(view.code.length)),
                        onValueChange = {
                            field = it
                            authorizer.enter(it.text)
                            // Sechs Ziffern: die Tastatur geht weg und gibt frei, als wer es weitergeht, und "Bestätigen" (Apple). Auf dem Fernseher
                            // bleibt sie: dort bestaetigt ihre Taste "Fertig"
                            if (!tv && QuickConnect.isComplete(authorizer.code)) keyboard?.hide()
                        },
                        enabled = ready,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { scope.launch { authorizer.submit() } }),
                        modifier = Modifier.matchParentSize().alpha(0.01f).focusRequester(input).endsPrimaryWait().onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = codeLabel },
                    )
                    // Tipp auf die Kacheln (Apple 116.2): das Feld bekommt den Fokus und die Tastatur kommt wieder, auch wenn das Feld den Fokus noch
                    // hat und nur die Tastatur geschlossen wurde (Zurueck, Geste). Das Feld selbst nimmt keine Tipps an: es setzte die Einfuegemarke
                    // irgendwo in den unsichtbaren Text, die naechste Ziffer landete mitten im Code. TalkBack erreicht das Feld wie bisher.
                    Box(Modifier.matchParentSize().pointerInput(ready, keyboard) {
                        if (ready) detectTapGestures { runCatching { input.requestFocus() }; keyboard?.show() }
                    })
                }
                SignsInAs(account, client)
                view.error?.let {
                    Text(it.message, style = JcType.footnote.balanced(), color = JcTheme.Danger, textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(stringResource(R.string.cancel), { authorizer.cancel(); onClose() })
                    PrimaryButton(stringResource(R.string.confirm), { scope.launch { authorizer.submit() } }, Modifier.focusRequester(action), fullWidth = false,
                        enabled = view.canSubmit, busy = view.phase == QuickConnect.Phase.WORKING)
                }
            }
        }
    }
}

/**
 * Als wer und wo: das andere Geraet wird mit genau diesem Konto angemeldet (bei bis zu vier Profilen nicht selbstverstaendlich; bis 1.2.127 stand es
 * nirgends). Der Benutzername des Servers, nicht der eigene Name des Profils: so heisst das Konto auch auf dem anderen Geraet.
 */
@Composable
private fun SignsInAs(account: StoredAccount, client: JellyfinClient) {
    val theme = LocalTheme.current
    Column(Modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.qc_signs_in_as), style = JcType.footnote, color = theme.muted)
        Text(account.userName, style = JcType.headline, color = theme.text, textAlign = TextAlign.Center)
        Text(account.place(client.baseUrl), style = JcType.footnote, color = theme.muted, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/** Ergebnis statt der Eingabe: Symbol, ein Satz in Fett, die Erklaerung. TalkBack liest beides, sobald es dasteht. */
@Composable
private fun Outcome(symbol: ImageVector, tint: Color, title: String, text: String) {
    val theme = LocalTheme.current
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(symbol, null, tint = tint, modifier = Modifier.size(48.dp))
        Text(title, style = JcType.headline.balanced(), color = theme.text, textAlign = TextAlign.Center)
        Text(text, style = JcType.subheadline.balanced(), color = theme.muted, textAlign = TextAlign.Center)
    }
}
