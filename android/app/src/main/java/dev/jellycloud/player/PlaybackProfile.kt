package dev.jellycloud.player

import android.content.Context
import dev.jellycloud.player.playback.DeviceCodecs
import org.json.JSONArray
import org.json.JSONObject

internal object PlaybackProfile {
    // Jellyfin enforces the server-side remote streaming limit in addition to this client ceiling.
    const val bitrate = 120_000_000

    fun build(context: Context, fallback: Boolean): JSONObject {
        val caps = runCatching { DeviceCodecs.read(context) }.getOrNull()
        val video = caps?.optJSONObject("video") ?: JSONObject()
        val audio = mutableListOf("aac", "mp3", "opus", "flac", "vorbis")
        for (codec in listOf("ac3", "eac3", "dts", "truehd", "mp2")) {
            if (caps?.optJSONObject("audio")?.optBoolean(codec) == true ||
                caps?.optJSONObject("passthrough")?.optBoolean(codec) == true) audio.add(codec)
        }
        val videoCodecs = mutableListOf<String>()
        val codecProfiles = JSONArray()
        for (key in listOf("h264", "hevc", "vp8", "vp9", "av1", "mpeg2", "mpeg4")) {
            val limits = video.optJSONObject(key)
            if (limits == null && key != "h264" || key == "av1" && limits?.optBoolean("hardware") != true) continue
            val codec = if (key == "mpeg2") "mpeg2video" else key
            videoCodecs.add(codec)
            val constraints = JSONArray()
            fun condition(property: String, value: String, kind: String = "LessThanEqual") {
                constraints.put(JSONObject().put("Condition", kind).put("Property", property)
                    .put("Value", value).put("IsRequired", false))
            }
            limits?.optInt("maxWidth")?.takeIf { it > 0 }?.let { condition("Width", it.toString()) }
            limits?.optInt("maxHeight")?.takeIf { it > 0 }?.let { condition("Height", it.toString()) }
            if (key == "h264" || key in listOf("hevc", "vp9", "av1") && limits?.optBoolean("tenBit") != true)
                condition("VideoBitDepth", "8")
            if (key in listOf("hevc", "av1") && caps?.optBoolean("dolbyVision") != true)
                condition("VideoRangeType", "DOVI", "NotEquals")
            if (constraints.length() > 0) codecProfiles.put(JSONObject()
                .put("Type", "Video").put("Codec", codec).put("Conditions", constraints))
        }
        val direct = JSONObject().put("Type", "Video").put("Container", "mp4,m4v,mov,mkv,webm,ts,mpegts,avi")
            .put("VideoCodec", videoCodecs.joinToString(",")).put("AudioCodec", audio.joinToString(","))
        val hls = JSONObject().put("Type", "Video").put("Container", "ts").put("Protocol", "hls")
            .put("Context", "Streaming").put("MaxAudioChannels", "2").put("MinSegments", 1)
            .put("BreakOnNonKeyFrames", true).put("EnableSubtitlesInManifest", false)
            .put("VideoCodec", if ("hevc" in videoCodecs && !fallback) "hevc,h264" else "h264")
            .put("AudioCodec", if (fallback) "aac" else audio.filter { it in listOf("aac", "mp3", "ac3", "eac3") }.joinToString(","))
        val subtitles = JSONArray()
        val text = listOf("srt", "subrip", "vtt", "webvtt", "ass", "ssa")
        for (format in text) subtitles.put(JSONObject().put("Format", format).put("Method", "External"))
        for (format in text + listOf("mov_text", "pgssub", "pgs", "dvdsub", "dvbsub"))
            subtitles.put(JSONObject().put("Format", format).put("Method", "Embed"))
        return JSONObject().put("Name", "Jellycloud Phone (Media3)").put("MaxStreamingBitrate", bitrate)
            .put("MaxStaticBitrate", bitrate).put("DirectPlayProfiles", JSONArray().put(direct))
            .put("TranscodingProfiles", JSONArray().put(hls)).put("CodecProfiles", codecProfiles)
            .put("SubtitleProfiles", subtitles)
    }
}

