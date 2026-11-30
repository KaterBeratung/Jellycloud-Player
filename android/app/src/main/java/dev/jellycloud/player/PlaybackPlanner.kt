package dev.jellycloud.player

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

internal data class PlaybackTitle(val id: String, val name: String, val type: String, val duration: Long)
internal data class Extras(val next: PlaybackTitle?, val card: JSONObject?, val segments: JSONArray)

internal class PlaybackPlanner(val session: Session) {
    val network = PlaybackTransport(session.base, session.authorization)

    fun plan(context: Context, item: PlaybackTitle, position: Long, audio: Int?, sub: Int?,
             fallback: Boolean, keepHls: Boolean, sourceId: String?): Bundle {
        val request = JSONObject().put("UserId", session.userId).put("StartTimeTicks", 0)
            .put("MaxStreamingBitrate", PlaybackProfile.bitrate).put("EnableDirectPlay", !fallback && !keepHls)
            .put("EnableDirectStream", !fallback).put("EnableTranscoding", true)
            .put("AllowVideoStreamCopy", !fallback).put("AllowAudioStreamCopy", !fallback)
            .put("DeviceProfile", PlaybackProfile.build(context, fallback))
        if (sourceId != null) request.put("MediaSourceId", sourceId)
        if (audio != null && audio >= 0) request.put("AudioStreamIndex", audio)
        if (sub != null) request.put("SubtitleStreamIndex", sub)
        val info = network.json(network.path("Items", item.id, "PlaybackInfo"), request)
        val sources = info.optJSONArray("MediaSources").objects()
        val source = sources.firstOrNull { it.optString("Id") == sourceId } ?: sources.firstOrNull()
            ?: throw PlaybackProblem(when (info.optString("ErrorCode")) {
                "NotAllowed" -> "Für diesen Titel fehlt die Wiedergabeberechtigung."
                "RateLimitExceeded" -> "Der Server lässt zurzeit keinen weiteren Stream zu."
                else -> "Der Server hat keinen kompatiblen Stream angeboten."
            })
        val id = source.getString("Id")
        val playId = info.string("PlaySessionId")
        val direct = !keepHls && !fallback && source.optBoolean("SupportsDirectPlay")
        val transcodingUrl = source.string("TranscodingUrl")
        val remuxUrl = source.string("DirectStreamUrl").takeIf { !fallback && source.optBoolean("SupportsDirectStream") }.orEmpty()
        if (!direct && transcodingUrl.isBlank() && remuxUrl.isBlank() && !fallback) {
            return plan(context, item, position, audio, sub, true, false, id)
        }
        val serverUrl = when {
            direct -> null
            transcodingUrl.isNotBlank() -> network.stream(transcodingUrl)
            remuxUrl.isNotBlank() -> network.stream(remuxUrl)
            else -> throw PlaybackProblem("Der Server hat keine abspielbare Stream-Adresse geliefert.")
        }
        val hls = serverUrl != null && (transcodingUrl.isNotBlank() || serverUrl.encodedPath.endsWith(".m3u8", true))
        val method = when {
            direct -> "DirectPlay"
            hls && (!source.optBoolean("SupportsDirectStream") || fallback) -> "Transcode"
            else -> "DirectStream"
        }
        val url = serverUrl ?: network.path("Videos", item.id, "stream").newBuilder()
            .addQueryParameter("static", "true").addQueryParameter("mediaSourceId", id)
            .addQueryParameter("deviceId", session.deviceId).apply {
                if (playId.isNotBlank()) addQueryParameter("playSessionId", playId)
                if (source.string("ETag").isNotBlank()) addQueryParameter("tag", source.string("ETag"))
                if (source.string("LiveStreamId").isNotBlank()) addQueryParameter("liveStreamId", source.string("LiveStreamId"))
            }.build()
        val streams = source.optJSONArray("MediaStreams").objects()
        val audioIndex = audio ?: source.optInt("DefaultAudioStreamIndex", -1)
        val subIndex = sub ?: source.optInt("DefaultSubtitleStreamIndex", -1)
        fun language(index: Int) = streams.find { it.optInt("Index", -1) == index }?.string("Language").orEmpty()
        val external = JSONArray()
        for (s in streams.filter { it.string("Type") == "Subtitle" }) {
            val delivery = s.string("DeliveryUrl")
            if (delivery.isBlank() || (!hls && !s.optBoolean("IsExternal")) ||
                (s.string("DeliveryMethod") != "External" && !(s.string("DeliveryMethod").isEmpty() && s.optBoolean("IsExternal")))) continue
            val address = runCatching { network.stream(delivery) }.getOrNull() ?: continue
            val mime = when (address.pathSegments.lastOrNull()?.substringAfterLast('.')?.lowercase()) {
                "vtt" -> "text/vtt"
                "ssa", "ass" -> "text/x-ssa"
                else -> "application/x-subrip"
            }
            external.put(JSONObject().put("url", address.toString()).put("lang", s.string("Language"))
                .put("title", label(s)).put("mime", mime).put("selected", s.optInt("Index") == subIndex))
        }
        fun options(type: String) = JSONArray(streams.filter { it.string("Type") == type }.map {
            JSONObject().put("index", it.getInt("Index")).put("label", label(it))
        })
        val tags = JSONArray()
        val height = streams.firstOrNull { it.string("Type") == "Video" }?.optInt("Height") ?: 0
        val resolution = when { height >= 2000 -> "4K"; height >= 1000 -> "1080p"; height >= 700 -> "720p"; else -> null }
        if (resolution != null && !hls) tags.put(JSONObject().put("text", resolution))
        return Bundle().apply {
            putString("title", item.name)
            putString("itemId", item.id)
            putString("url", url.toString())
            putString("method", method)
            putBoolean("hls", hls)
            putString("playSessionId", playId)
            putString("mediaSourceId", id)
            putLong("durationMs", item.duration.takeIf { it > 0 } ?: (source.optLong("RunTimeTicks") / 10000))
            putLong("startMs", position.coerceAtLeast(0))
            putInt("audioIndex", audioIndex)
            putInt("subtitleIndex", subIndex)
            putString("audioLang", language(audioIndex))
            putString("subtitleLang", language(subIndex))
            putString("subtitles", external.toString())
            putString("tags", tags.toString())
            if (hls) putString("tracks", JSONObject().put("audio", options("Audio")).put("subtitles", options("Subtitle")).toString())
            putBoolean("canTranscode", !fallback)
        }
    }

    fun extras(item: PlaybackTitle): Extras {
        val segments = JSONArray()
        runCatching {
            val data = network.json(network.path("MediaSegments", item.id))
            for (s in data.optJSONArray("Items").objects()) {
                val start = s.optLong("StartTicks") / 1e7
                val end = s.optLong("EndTicks") / 1e7
                if (end > start) segments.put(JSONObject().put("type", s.string("Type")).put("start", start).put("end", end))
            }
        }
        if (item.type != "Episode") return Extras(null, null, segments)
        val following = runCatching {
            val details = network.path("Items").newBuilder().addQueryParameter("ids", item.id)
                .addQueryParameter("userId", session.userId).build()
            val seriesId = network.json(details).getJSONArray("Items").getJSONObject(0).getString("SeriesId")
            val list = network.path("Shows", seriesId, "Episodes").newBuilder().addQueryParameter("userId", session.userId)
                .addQueryParameter("startItemId", item.id).addQueryParameter("limit", "2")
                .addQueryParameter("fields", "Overview").build()
            val episodes = network.json(list).optJSONArray("Items").objects()
            val index = episodes.indexOfFirst { it.string("Id") == item.id }
            if (index >= 0) episodes.getOrNull(index + 1) else null
        }.getOrNull() ?: return Extras(null, null, segments)
        val next = PlaybackTitle(following.getString("Id"), following.string("Name"), "Episode", following.optLong("RunTimeTicks") / 10000)
        val label = if (!following.isNull("ParentIndexNumber") && !following.isNull("IndexNumber"))
            "S${following.getInt("ParentIndexNumber")} · E${following.getInt("IndexNumber")}" else ""
        val card = JSONObject().put("id", next.id).put("label", label).put("title", next.name)
            .put("overview", following.string("Overview").take(400))
        following.optJSONObject("ImageTags")?.string("Primary")?.takeIf { it.isNotEmpty() }?.let { tag ->
            card.put("imageUrl", network.path("Items", next.id, "Images", "Primary").newBuilder()
                .addQueryParameter("maxWidth", "760").addQueryParameter("tag", tag).build().toString())
        }
        return Extras(next, card, segments)
    }

    private fun JSONObject.string(key: String) = if (isNull(key)) "" else optString(key)
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
        else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun label(stream: JSONObject): String = listOf("DisplayTitle", "Title", "Language", "Codec")
        .map { stream.string(it) }.firstOrNull(String::isNotEmpty) ?: "Spur ${stream.optInt("Index")}"
}

