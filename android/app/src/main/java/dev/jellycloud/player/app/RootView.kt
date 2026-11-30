package dev.jellycloud.player.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.connect.ConnectScreen

/** Das App-Modell fuer alle Seiten. */
val LocalAppModel = staticCompositionLocalOf<AppModel> { error("AppModel fehlt") }

/** Startet die Wiedergabe eines Eintrags (Film, Folge; bei einer Serie die naechste Folge). */
val LocalPlayItem = staticCompositionLocalOf<(dev.jellycloud.player.core.BaseItem) -> Unit> { {} }

/**
 * Wurzel der Oberflaeche (Vorlage: RootView.swift der Apple-App): Design aus den Einstellungen, dann je nach Phase die Anmeldung (auch beim
 * Hinzufuegen eines Profils) oder die Hauptansicht. Beim Start steht bis zum Lesen der Profile nur die Seitenfarbe da (kein Aufblitzen der Anmeldung).
 */
@Composable
fun RootView(model: AppModel, main: @Composable () -> Unit) {
    val prefs by model.prefs.collectAsState()
    val phase by model.phase.collectAsState()
    val adding by model.isAddingAccount.collectAsState()
    val client by model.client.collectAsState()
    JellycloudTheme(ThemeName.stored(prefs.theme), prefs.accentHex) {
        CompositionLocalProvider(LocalAppModel provides model, LocalArtwork provides client?.artwork) {
            val screen = when {
                phase == AppModel.Phase.LAUNCHING -> 0
                phase == AppModel.Phase.SIGNED_OUT || adding -> 1
                else -> 2
            }
            Box(Modifier.fillMaxSize().background(LocalTheme.current.bg)) {
                AnimatedContent(screen, transitionSpec = { fadeIn(Motion.fade<Float>()) togetherWith fadeOut(Motion.fade<Float>()) }, label = "root") { s ->
                    when (s) {
                        0 -> Box(Modifier.fillMaxSize())
                        1 -> ConnectScreen(model)
                        else -> main()
                    }
                }
            }
        }
    }
}
