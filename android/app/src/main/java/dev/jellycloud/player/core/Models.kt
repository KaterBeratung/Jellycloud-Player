package dev.jellycloud.player.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Antworten von Jellyfin (PascalCase-Schluessel) als Kotlin-Modelle. Vorlage: Core/Models.swift der Apple-App. Unbekannte Felder
// werden uebergangen, fehlende sind null; ein Feld mit unerwartetem Typ faellt auf seinen Standard zurueck (`JellyJson`).

/** Der eine JSON-Leser der App: nachsichtig wie `LenientDecoding.swift` der Apple-App. */
val JellyJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
}

@Serializable
data class ItemsResponse(
    @SerialName("Items") val items: List<BaseItem> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int? = null,
)

@Serializable
data class UserData(
    @SerialName("PlayedPercentage") val playedPercentage: Double? = null,
    @SerialName("PlaybackPositionTicks") val playbackPositionTicks: Long? = null,
    @SerialName("IsFavorite") val isFavorite: Boolean? = null,
    @SerialName("Played") val played: Boolean? = null,
    @SerialName("UnplayedItemCount") val unplayedItemCount: Int? = null,
    @SerialName("LastPlayedDate") val lastPlayedDate: String? = null,
)

@Serializable
data class ImageTags(
    @SerialName("Primary") val primary: String? = null,
    @SerialName("Backdrop") val backdrop: String? = null,
    @SerialName("Logo") val logo: String? = null,
    @SerialName("Thumb") val thumb: String? = null,
)

@Serializable
data class TrickplayInfo(
    @SerialName("Width") val width: Int = 0,
    @SerialName("Height") val height: Int = 0,
    @SerialName("TileWidth") val tileWidth: Int = 0,
    @SerialName("TileHeight") val tileHeight: Int = 0,
    @SerialName("ThumbnailCount") val thumbnailCount: Int = 0,
    @SerialName("Interval") val interval: Int = 0,
)

@Serializable
data class BaseItem(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("CriticRating") val criticRating: Double? = null,
    @SerialName("OfficialRating") val officialRating: String? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    /** Film aus mehreren Dateien: Zahl der Teile, nur am ersten Teil (`MovieParts`). */
    @SerialName("PartCount") val partCount: Int? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("IndexNumberEnd") val indexNumberEnd: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("SeriesName") val seriesName: String? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeriesPrimaryImageTag") val seriesPrimaryImageTag: String? = null,
    @SerialName("SeasonId") val seasonId: String? = null,
    @SerialName("SeasonName") val seasonName: String? = null,
    @SerialName("ParentId") val parentId: String? = null,
    @SerialName("ImageTags") val imageTags: ImageTags? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String>? = null,
    @SerialName("ParentBackdropItemId") val parentBackdropItemId: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdropImageTags: List<String>? = null,
    @SerialName("ParentLogoItemId") val parentLogoItemId: String? = null,
    @SerialName("ParentLogoImageTag") val parentLogoImageTag: String? = null,
    @SerialName("ParentThumbItemId") val parentThumbItemId: String? = null,
    @SerialName("ParentThumbImageTag") val parentThumbImageTag: String? = null,
    /** Miniaturbild der Serie an einer Folge ("Läuft gerade", Apple 116.4). */
    @SerialName("SeriesThumbImageTag") val seriesThumbImageTag: String? = null,
    @SerialName("ImageBlurHashes") val imageBlurHashes: Map<String, Map<String, String>>? = null,
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Double? = null,
    @SerialName("UserData") val userData: UserData? = null,
    @SerialName("Genres") val genres: List<String>? = null,
    @SerialName("Studios") val studios: List<NamedId>? = null,
    @SerialName("Taglines") val taglines: List<String>? = null,
    @SerialName("MediaSources") val mediaSources: List<MediaSource>? = null,
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("ChildCount") val childCount: Int? = null,
    @SerialName("RecursiveItemCount") val recursiveItemCount: Int? = null,
    @SerialName("People") val people: List<Person>? = null,
    @SerialName("RemoteTrailers") val remoteTrailers: List<RemoteTrailer>? = null,
    @SerialName("LocalTrailerCount") val localTrailerCount: Int? = null,
    @SerialName("Chapters") val chapters: List<Chapter>? = null,
    @SerialName("ProviderIds") val providerIds: Map<String, String>? = null,
    @SerialName("Trickplay") val trickplay: Map<String, Map<String, TrickplayInfo>>? = null,
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("EndDate") val endDate: String? = null,
    @SerialName("DateCreated") val dateCreated: String? = null,
    @SerialName("ProductionLocations") val productionLocations: List<String>? = null,
    @SerialName("Status") val status: String? = null,
    @SerialName("AirDays") val airDays: List<String>? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
) {
    val isEpisode: Boolean get() = type == "Episode"
    val isSeries: Boolean get() = type == "Series"
    val isMovie: Boolean get() = type == "Movie"
    val isSeason: Boolean get() = type == "Season"
    val isCollection: Boolean get() = type == "BoxSet"
    val isPerson: Boolean get() = type == "Person"

    /** Serien, Staffeln und Sammlungen zaehlen ungesehene Folgen bzw. Titel (`PlayedMark`). */
    val groupsChildren: Boolean get() = isSeries || isSeason || isCollection

    val runtimeSeconds: Double? get() = runTimeTicks?.let { it.toDouble() / Ticks.PER_SECOND }

    /** Stelle, an der man weiterschauen kann (Sekunden); null, wenn nichts angefangen wurde. */
    val resumeSeconds: Double?
        get() = userData?.playbackPositionTicks?.takeIf { it > 0 }?.let { it.toDouble() / Ticks.PER_SECOND }

    val tmdbId: String? get() = providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value

    /** Titel einer Karte: bei Staffeln und Folgen die Serie. */
    val cardTitle: String get() = (if (isSeason || isEpisode) seriesName else null) ?: name.orEmpty()

    /** Blurhash eines Bildes (Art "Primary", "Backdrop", "Thumb", "Logo") zum Bild-Tag. */
    fun blurHash(type: String, tag: String?): String? {
        val map = imageBlurHashes?.get(type) ?: return null
        return (tag?.let { map[it] }) ?: map.values.firstOrNull()
    }

    /**
     * Was Karten, Banner und Koepfe von einem Eintrag zeigen und was der Server aendern kann, ohne dass Id oder Nutzerstand sich aendern (Apple 118.1,
     * `BaseItem.Face`). Die Bild-Tags stehen in den Adressen der Bilder: ein neues Tag ist ein neues Bild. Schluessel fuer `remember` an Karten und Banner
     * (bis 1.2.85 hingen Bild und Tags einer Karte nur an der Id bzw. am Primaerbild, ein getauschtes Plakat blieb nach dem Nachladen stehen). Neue
     * Felder, die eine Karte zeigt, gehoeren hinein.
     */
    data class Face(
        val name: String?, val productionYear: Int?, val officialRating: String?, val communityRating: Double?, val runTimeTicks: Long?,
        val indexNumber: Int?, val parentIndexNumber: Int?, val seriesName: String?, val childCount: Int?, val imageTags: ImageTags?,
        val backdropImageTags: List<String>?, val seriesPrimaryImageTag: String?, val parentBackdropImageTags: List<String>?,
        val parentLogoImageTag: String?, val parentThumbImageTag: String?, val seriesThumbImageTag: String?,
        /** Tag der Karte ("4K", "HD") */
        val width: Int?, val height: Int?,
    )

    val face: Face
        get() = Face(name, productionYear, officialRating, communityRating, runTimeTicks, indexNumber, parentIndexNumber, seriesName, childCount, imageTags,
            backdropImageTags, seriesPrimaryImageTag, parentBackdropImageTags, parentLogoImageTag, parentThumbImageTag, seriesThumbImageTag,
            width, height)

    /** Derselbe Eintrag mit neuem Nutzerstand (nach dem Player, nach "Gesehen", "Favorit"), ohne neue Anfrage. */
    fun withUserData(data: UserData?): BaseItem = copy(userData = data)

    /**
     * Derselbe Eintrag, als gesehen bzw. nicht gesehen markiert, bevor der Server es bestaetigt. Beides loescht wie bei ihm die gemerkte Stelle: "Abspielen"
     * beginnt vorn. Wie viele Folgen danach offen sind, steht nur bei "gesehen" fest (keine).
     */
    fun markedPlayed(played: Boolean): BaseItem = copy(userData = (userData ?: UserData()).copy(
        played = played, playbackPositionTicks = 0, playedPercentage = null, unplayedItemCount = if (played) 0 else null,
    ))

    /** Derselbe Eintrag mit einer neuen gemerkten Stelle (Sekunden), bevor der Server seinen Stand geliefert hat. */
    fun resuming(atSeconds: Double): BaseItem {
        val data = userData ?: UserData()
        val total = runtimeSeconds
        return copy(userData = data.copy(
            playbackPositionTicks = Ticks.fromSeconds(atSeconds),
            playedPercentage = if (total != null && total > 0) atSeconds / total * 100 else data.playedPercentage,
        ))
    }
}

@Serializable
data class NamedId(
    @SerialName("Name") val name: String? = null,
    @SerialName("Id") val id: String? = null,
)

object Ticks {
    const val PER_SECOND = 10_000_000L
    fun toSeconds(ticks: Long?): Double = (ticks ?: 0L).toDouble() / PER_SECOND
    fun fromSeconds(seconds: Double): Long = Math.round(seconds * PER_SECOND)
}

@Serializable
data class MediaStream(
    @SerialName("Index") val index: Int = 0,
    @SerialName("Type") val type: String? = null,
    @SerialName("Codec") val codec: String? = null,
    @SerialName("Profile") val profile: String? = null,
    @SerialName("DisplayTitle") val displayTitle: String? = null,
    @SerialName("Title") val title: String? = null,
    @SerialName("Language") val language: String? = null,
    @SerialName("IsDefault") val isDefault: Boolean? = null,
    @SerialName("IsForced") val isForced: Boolean? = null,
    @SerialName("IsHearingImpaired") val isHearingImpaired: Boolean? = null,
    @SerialName("IsExternal") val isExternal: Boolean? = null,
    /** Erst ab Jellyfin 12 ueberhaupt genannt (`JellyfinClient.getItem`). */
    @SerialName("IsOriginal") val isOriginal: Boolean? = null,
    @SerialName("IsTextSubtitleStream") val isTextSubtitleStream: Boolean? = null,
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    @SerialName("BitDepth") val bitDepth: Int? = null,
    @SerialName("VideoRange") val videoRange: String? = null,
    @SerialName("VideoRangeType") val videoRangeType: String? = null,
    @SerialName("DvProfile") val dvProfile: Int? = null,
    @SerialName("Channels") val channels: Int? = null,
    @SerialName("ChannelLayout") val channelLayout: String? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
    @SerialName("SampleRate") val sampleRate: Int? = null,
    @SerialName("AudioSpatialFormat") val audioSpatialFormat: String? = null,
    @SerialName("RealFrameRate") val realFrameRate: Double? = null,
    @SerialName("AverageFrameRate") val averageFrameRate: Double? = null,
    @SerialName("DeliveryMethod") val deliveryMethod: String? = null,
    @SerialName("DeliveryUrl") val deliveryUrl: String? = null,
) {
    val isVideo: Boolean get() = type == "Video"
    val isAudio: Boolean get() = type == "Audio"
    val isSubtitle: Boolean get() = type == "Subtitle"
}

@Serializable
data class Person(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("PrimaryImageTag") val primaryImageTag: String? = null,
    @SerialName("ImageBlurHashes") val imageBlurHashes: Map<String, Map<String, String>>? = null,
)

@Serializable
data class Chapter(
    @SerialName("StartPositionTicks") val startPositionTicks: Long? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("ImageTag") val imageTag: String? = null,
)

@Serializable
data class RemoteTrailer(
    @SerialName("Url") val url: String? = null,
    @SerialName("Name") val name: String? = null,
)

@Serializable
data class MediaSegment(
    @SerialName("Id") val id: String? = null,
    @SerialName("ItemId") val itemId: String? = null,
    @SerialName("Type") val type: String = "",
    @SerialName("StartTicks") val startTicks: Long = 0,
    @SerialName("EndTicks") val endTicks: Long = 0,
) {
    val start: Double get() = Ticks.toSeconds(startTicks)
    val end: Double get() = Ticks.toSeconds(endTicks)
}

@Serializable
data class MediaSegmentsResponse(@SerialName("Items") val items: List<MediaSegment> = emptyList())

@Serializable
data class PlaybackInfoResponse(
    @SerialName("MediaSources") val mediaSources: List<MediaSource> = emptyList(),
    @SerialName("PlaySessionId") val playSessionId: String? = null,
    @SerialName("ErrorCode") val errorCode: String? = null,
)

@Serializable
data class MediaSource(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("Path") val path: String? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Bitrate") val bitrate: Int? = null,
    @SerialName("Size") val size: Long? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("MediaStreams") val mediaStreams: List<MediaStream>? = null,
    @SerialName("DefaultAudioStreamIndex") val defaultAudioStreamIndex: Int? = null,
    @SerialName("DefaultSubtitleStreamIndex") val defaultSubtitleStreamIndex: Int? = null,
    @SerialName("SupportsDirectPlay") val supportsDirectPlay: Boolean? = null,
    @SerialName("SupportsDirectStream") val supportsDirectStream: Boolean? = null,
    @SerialName("SupportsTranscoding") val supportsTranscoding: Boolean? = null,
    @SerialName("TranscodingUrl") val transcodingUrl: String? = null,
    @SerialName("TranscodingSubProtocol") val transcodingSubProtocol: String? = null,
    @SerialName("ETag") val eTag: String? = null,
    @SerialName("LiveStreamId") val liveStreamId: String? = null,
) {
    val streams: List<MediaStream> get() = mediaStreams.orEmpty()
    val video: MediaStream? get() = streams.firstOrNull { it.isVideo }
    val audios: List<MediaStream> get() = streams.filter { it.isAudio }
    val subtitles: List<MediaStream> get() = streams.filter { it.isSubtitle }

    /** Die Tonspur, die ohne Wahl gespielt wird: die als Standard genannte, sonst die erste. */
    val defaultAudio: MediaStream?
        get() = audios.firstOrNull { it.index == defaultAudioStreamIndex } ?: audios.firstOrNull { it.isDefault == true } ?: audios.firstOrNull()
}

// MARK: Anmeldung

@Serializable
data class PublicInfo(
    @SerialName("Id") val id: String? = null,
    @SerialName("ServerName") val serverName: String? = null,
    @SerialName("Version") val version: String? = null,
    @SerialName("LocalAddress") val localAddress: String? = null,
    @SerialName("StartupWizardCompleted") val startupWizardCompleted: Boolean? = null,
)

@Serializable
data class UserPolicy(
    @SerialName("IsAdministrator") val isAdministrator: Boolean? = null,
    @SerialName("EnableContentDeletion") val enableContentDeletion: Boolean? = null,
)

@Serializable
data class UserDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String? = null,
    /** Kennung des Servers, dieselbe wie `PublicInfo.id`. */
    @SerialName("ServerId") val serverId: String? = null,
    @SerialName("PrimaryImageTag") val primaryImageTag: String? = null,
    @SerialName("Policy") val policy: UserPolicy? = null,
    @SerialName("Configuration") val configuration: UserConfiguration? = null,
)

@Serializable
data class UserConfiguration(
    @SerialName("AudioLanguagePreference") val audioLanguagePreference: String? = null,
    @SerialName("SubtitleLanguagePreference") val subtitleLanguagePreference: String? = null,
    @SerialName("OrderedViews") val orderedViews: List<String>? = null,
    @SerialName("MyMediaExcludes") val myMediaExcludes: List<String>? = null,
    /** Welcher Empfaenger auf dem Chromecast laeuft (`CastRules.receiverId`). */
    @SerialName("CastReceiverId") val castReceiverId: String? = null,
)

@Serializable
data class AuthResult(
    @SerialName("AccessToken") val accessToken: String,
    @SerialName("User") val user: UserDto,
    @SerialName("ServerId") val serverId: String? = null,
)

@Serializable
data class QuickConnectState(
    @SerialName("Secret") val secret: String = "",
    @SerialName("Code") val code: String = "",
    @SerialName("Authenticated") val authenticated: Boolean? = null,
)
