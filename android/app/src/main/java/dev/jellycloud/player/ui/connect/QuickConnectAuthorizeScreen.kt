package dev.jellycloud.player.ui.connect

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.QuickConnect
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import kotlinx.coroutines.launch

/**
 * Maske "Quick Connect" (Vorlage: QuickConnectAuthorizeView der Apple-App): das aktive Profil meldet ein anderes Geraet an, das einen sechsstelligen
 * Code zeigt. Gestaltet wie die Karte der Anmeldung; der Code lebt nur hier und in der einen Anfrage.
 */
@Composable
fun QuickConnectAuthorizeScreen(client: JellyfinClient, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val scope = rememberCoroutineScope()
    val authorizer = remember(client) {
        QuickConnect.Authorizer({ client.quickConnectEnabled(strict = true) }, { code ->
            if (!client.quickConnectAuthorize(code)) throw dev.jellycloud.player.core.JellyfinError("HTTP 500", 500)
        })
    }
    val view by authorizer.view.collectAsState()
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue()) }
    val input = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(authorizer) { authorizer.prepare() }
    DisposableEffect(authorizer) { onDispose { authorizer.close() } }
    LaunchedEffect(view.phase) { if (view.phase == QuickConnect.Phase.READY) runCatching { input.requestFocus() } }
    Column(
        modifier.widthIn(max = 480.dp).fillMaxWidth().background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        QuickConnectHeader()
        when (view.phase) {
            QuickConnect.Phase.CHECKING -> {
                CircularProgressIndicator(Modifier.size(28.dp), color = theme.muted, strokeWidth = 2.5.dp)
                Text(stringResource(R.string.qc_checking), style = JcType.subheadline, color = theme.muted)
            }
            QuickConnect.Phase.DISABLED -> {
                Text(stringResource(R.string.qc_off),
                    style = JcType.subheadline, color = theme.muted, textAlign = TextAlign.Center)
                SecondaryButton(stringResource(R.string.qc_check_again), { scope.launch { authorizer.prepare() } })
            }
            QuickConnect.Phase.DONE -> {
                Icon(JcIcons.CheckCircleFill, null, tint = JcTheme.SwitchOn, modifier = Modifier.size(48.dp))
                Text(stringResource(R.string.qc_signed_in), style = JcType.headline, color = theme.text,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                PrimaryButton(stringResource(R.string.done), onClose, fullWidth = false)
            }
            QuickConnect.Phase.READY, QuickConnect.Phase.WORKING -> {
                Text(stringResource(R.string.qc_enter_code),
                    style = JcType.subheadline, color = theme.muted, textAlign = TextAlign.Center)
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
                        onValueChange = { field = it; authorizer.enter(it.text) },
                        enabled = ready,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { scope.launch { authorizer.submit() } }),
                        modifier = Modifier.matchParentSizeCompat().alpha(0.01f).focusRequester(input).onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = codeLabel },
                    )
                    // Tipp auf die Kacheln (Apple 116.2): das Feld bekommt den Fokus und die Tastatur kommt wieder, auch wenn das Feld den Fokus noch
                    // hat und nur die Tastatur geschlossen wurde (Zurueck, Geste). Das Feld selbst nimmt keine Tipps an: es setzte die Einfuegemarke
                    // irgendwo in den unsichtbaren Text, die naechste Ziffer landete mitten im Code. TalkBack erreicht das Feld wie bisher.
                    Box(Modifier.matchParentSizeCompat().pointerInput(ready, keyboard) {
                        if (ready) detectTapGestures { runCatching { input.requestFocus() }; keyboard?.show() }
                    })
                }
                view.error?.let {
                    Text(it.message, style = JcType.footnote, color = JcTheme.Danger, textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(stringResource(R.string.cancel), { authorizer.cancel(); onClose() })
                    PrimaryButton(stringResource(R.string.confirm), { scope.launch { authorizer.submit() } }, fullWidth = false, enabled = view.canSubmit,
                        busy = view.phase == QuickConnect.Phase.WORKING)
                }
            }
        }
    }
}

/** So gross wie die sechs Kacheln, damit ein Tipp auf die Kacheln das Feld trifft. */
private fun Modifier.matchParentSizeCompat(): Modifier = this.size(42.dp * 6 + 8.dp * 5, 54.dp)
