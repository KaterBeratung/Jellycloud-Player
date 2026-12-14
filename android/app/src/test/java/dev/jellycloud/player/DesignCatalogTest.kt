package dev.jellycloud.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.ImageTags
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.core.UserData
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.design.TabChips
import dev.jellycloud.player.design.TagSize
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.design.ThumbCard
import dev.jellycloud.player.design.contentCard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Bausteinkatalog (K1): alle Bausteine der Gestaltung in jedem der vier Designs, dazu eine farbige Akzentfarbe, erhoehter Kontrast und
 * grosse Schrift. Bildaufnahmen nach build/outputs/roborazzi/katalog-*.png; ohne Server (Platzhalter mit Namen statt Bildern).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "de-rDE-w393dp-h1720dp-port-night-xhdpi")
class DesignCatalogTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(name: String, theme: ThemeName, accent: String = "#f5f5f7", contrast: Boolean = false, fontScale: Float? = null) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                JellycloudTheme(theme, accent, increasedContrast = contrast, motionReduced = true) { Catalog() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/katalog-$name.png")
    }

    @Test fun midnight() = shoot("midnight", ThemeName.MIDNIGHT)
    @Test fun graphite() = shoot("graphite", ThemeName.GRAPHITE)
    @Test fun amoled() = shoot("amoled", ThemeName.AMOLED)
    @Test fun midnightBlue() = shoot("midnight-blue", ThemeName.MIDNIGHT_BLUE)
    @Test fun koenigsblau() = shoot("koenigsblau", ThemeName.MIDNIGHT, accent = "#4169e1")
    @Test fun kontrast() = shoot("kontrast", ThemeName.MIDNIGHT, contrast = true)
    @Test @Config(qualifiers = "de-rDE-w393dp-h2300dp-port-night-xhdpi")
    fun grosseSchrift() = shoot("grosse-schrift", ThemeName.MIDNIGHT, fontScale = 1.6f)
}

private fun video(w: Int, h: Int, range: String? = null, rangeType: String? = null, codec: String = "hevc") =
    MediaStream(index = 0, type = "Video", codec = codec, width = w, height = h, videoRange = range, videoRangeType = rangeType)

private fun audio(codec: String, channels: Int = 6, spatial: String? = null, profile: String? = null) =
    MediaStream(index = 1, type = "Audio", codec = codec, channels = channels, audioSpatialFormat = spatial, profile = profile, isDefault = true)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Catalog() {
    val theme = LocalTheme.current
    val film = BaseItem(id = "a1", name = "Der lange Weg nach Hause", type = "Movie", productionYear = 2024, imageTags = ImageTags(primary = null),
        mediaStreams = listOf(video(3840, 2160, "HDR", "DOVIWithHDR10"), audio("truehd", 8, "DolbyAtmos")), userData = UserData(played = true))
    val serie = BaseItem(id = "s1", name = "Nordlicht", type = "Series", productionYear = 2021, userData = UserData(unplayedItemCount = 4),
        mediaStreams = listOf(video(1920, 1080), audio("eac3")))
    val folge = BaseItem(id = "e1", name = "Die Ankunft", type = "Episode", seriesName = "Nordlicht", parentIndexNumber = 2, indexNumber = 5,
        userData = UserData(playedPercentage = 42.0), mediaStreams = listOf(video(1920, 1080), audio("aac", 2)))
    Column(
        Modifier.fillMaxWidth().background(theme.bg).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Bausteine · ${theme.name.title}", style = JcType.largeTitle, color = theme.text)
        RowTitle("Knöpfe", showsChevron = true)
        PrimaryButton("Abspielen", {}, icon = JcIcons.Play)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Fortsetzen", {}, fullWidth = false)
            SecondaryButton("Trailer", {})
            SecondaryButton("Abmelden", {}, danger = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TonalIconButton(JcIcons.Heart, "Favorit", {})
            TonalIconButton(JcIcons.HeartFill, "Favorit", {}, selected = true)
            TonalIconButton(JcIcons.Check, "Gesehen", {})
            TonalIconButton(JcIcons.More, "Mehr", {})
            SecondaryButton("Gesperrt", {}, enabled = false)
        }
        CapsuleField("", {}, "Serveradresse", leadingIcon = JcIcons.Server)
        CapsuleField("demo", {}, "Benutzername", invalid = true)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { JcSwitch(true, {}); JcSwitch(false, {}) }
        Segmented(listOf(1 to "Filme", 2 to "Serien", 3 to "Alle"), 2, {})
        TabChips(listOf(1 to "Staffel 1", 2 to "Staffel 2", 3 to "Staffel 3"), 2, {})
        RowTitle("Tags")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(6.dp)) {
            listOf(
                MediaTag(MediaTag.Kind.UHD, "4K"), MediaTag(MediaTag.Kind.DOLBY_VISION, "Dolby Vision"), MediaTag(MediaTag.Kind.HDR10_PLUS, "HDR10+"),
                MediaTag(MediaTag.Kind.HDR10, "HDR10"), MediaTag(MediaTag.Kind.HLG, "HLG"), MediaTag(MediaTag.Kind.ATMOS, "Dolby Atmos"),
                MediaTag(MediaTag.Kind.DTS_X, "DTS:X"), MediaTag(MediaTag.Kind.TRUE_HD, "Dolby TrueHD"), MediaTag(MediaTag.Kind.DTS_HD_MA, "DTS-HD MA"),
                MediaTag(MediaTag.Kind.FLAC, "FLAC"), MediaTag(MediaTag.Kind.LPCM, "LPCM"), MediaTag(MediaTag.Kind.DIRECT_PLAY, "Direct Play"),
                MediaTag(MediaTag.Kind.DIRECT_STREAM, "Direct Stream"), MediaTag(MediaTag.Kind.TRANSCODE, "Transcoding"),
                MediaTag(MediaTag.Kind.NEUTRAL, "HEVC"), MediaTag(MediaTag.Kind.NEUTRAL, "7.1"),
            ).forEach { MediaTagRow(listOf(it), size = TagSize.REGULAR, surface = TagSurface.PAGE) }
            SeerrState.State.entries.forEach { MediaTagRow(listOf(MediaTags.seerr(it)), size = TagSize.REGULAR, surface = TagSurface.PAGE) }
        }
        Box(Modifier.fillMaxWidth().height(40.dp)) {
            MediaTagRow(MediaTags.source(film.mediaSources?.firstOrNull() ?: dev.jellycloud.player.core.MediaSource(mediaStreams = film.mediaStreams), playback = "DirectPlay"),
                size = TagSize.COMPACT, surface = TagSurface.DARK, modifier = Modifier.padding(6.dp))
        }
        RowTitle("Karten", showsChevron = true)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PosterCard(film, onClick = {})
            PosterCard(serie, onClick = {})
            PosterCard(folge, onClick = {})
        }
        ThumbCard(folge, onClick = {})
        RowTitle("Zustände")
        Box(Modifier.fillMaxWidth().contentCard()) {
            PageStatus(PageState.Failed(ConnectionTrouble.NO_ANSWER.title, ConnectionTrouble.NO_ANSWER.message) { null }, inline = true)
        }
        Box(Modifier.fillMaxWidth().contentCard()) {
            PageStatus(PageState.Empty("Noch nichts hier", JcIcons.Film, "Sobald du etwas schaust, erscheint es hier."), inline = true)
        }
        Box(Modifier.size(1.dp))
    }
}
