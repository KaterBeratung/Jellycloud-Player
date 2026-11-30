package dev.jellycloud.player.playback;

import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.util.Range;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Was das Geraet abspielt, fuer das Geraeteprofil der App (src/shared/android-profile.js):
 *   video        { h264|hevc|vp8|vp9|av1|mpeg2|mpeg4: { maxWidth, maxHeight, tenBit, hardware } }  je Bildformat das Beste aller Decoder
 *   dolbyVision  ein Dolby-Vision-Decoder ist da
 *   audio        { ac3|eac3|dts|truehd|mp2: true }   Decoder des Systems (Media3 nutzt sie selbst)
 *   passthrough  { ac3|eac3|dts|truehd: true }       die angeschlossene Ausgabe nimmt den Ton unveraendert (HDMI, Receiver)
 * Die Decoder aendern sich zur Laufzeit nicht und werden einmal gelesen; die Durchleitung haengt an der Ausgabe und wird jedes Mal gefragt.
 */
@OptIn(markerClass = UnstableApi.class)
public final class DeviceCodecs {
    private static JSONObject decoders;

    private DeviceCodecs() {}

    /** JSONObject.put ohne geprueften Fehler: Schluessel und Werte hier sind nie null oder NaN. */
    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static JSONObject read(Context context) {
        JSONObject out = new JSONObject();
        JSONObject d = decoders();
        put(out, "video", d.optJSONObject("video"));
        put(out, "audio", d.optJSONObject("audio"));
        put(out, "dolbyVision", d.optBoolean("dolbyVision", false));
        put(out, "passthrough", passthrough(context));
        return out;
    }

    private static synchronized JSONObject decoders() {
        if (decoders != null) return decoders;
        JSONObject video = new JSONObject();
        JSONObject audio = new JSONObject();
        boolean dolbyVision = false;
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (info.isEncoder()) continue;
            for (String type : info.getSupportedTypes()) {
                String mime = type.toLowerCase(Locale.ROOT);
                String v = videoKey(mime);
                if (v != null) {
                    merge(video, v, info, type);
                    continue;
                }
                if (MimeTypes.VIDEO_DOLBY_VISION.equals(mime)) {
                    dolbyVision = true;
                    continue;
                }
                String a = audioKey(mime);
                if (a != null) put(audio, a, true);
            }
        }
        JSONObject all = new JSONObject();
        put(all, "video", video);
        put(all, "audio", audio);
        put(all, "dolbyVision", dolbyVision);
        decoders = all;
        return all;
    }

    private static String videoKey(String mime) {
        switch (mime) {
            case MimeTypes.VIDEO_H264: return "h264";
            case MimeTypes.VIDEO_H265: return "hevc";
            case MimeTypes.VIDEO_VP8: return "vp8";
            case MimeTypes.VIDEO_VP9: return "vp9";
            case MimeTypes.VIDEO_AV1: return "av1";
            case MimeTypes.VIDEO_MPEG2: return "mpeg2";
            case MimeTypes.VIDEO_MP4V: return "mpeg4";
            default: return null;
        }
    }

    private static String audioKey(String mime) {
        switch (mime) {
            case MimeTypes.AUDIO_AC3: return "ac3";
            case MimeTypes.AUDIO_E_AC3:
            case MimeTypes.AUDIO_E_AC3_JOC: return "eac3";
            case MimeTypes.AUDIO_DTS:
            case MimeTypes.AUDIO_DTS_HD: return "dts";
            case MimeTypes.AUDIO_TRUEHD: return "truehd";
            case MimeTypes.AUDIO_MPEG_L2: return "mp2";
            default: return null;
        }
    }

    /** Traegt einen Decoder ein: groesste Bildgroesse, 10 Bit und Hardware, wenn irgendein Decoder des Formats sie kann. */
    private static void merge(JSONObject video, String key, MediaCodecInfo info, String type) {
        int maxW = 0;
        int maxH = 0;
        boolean tenBit = false;
        try {
            MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
            MediaCodecInfo.VideoCapabilities vc = caps.getVideoCapabilities();
            if (vc != null) {
                Range<Integer> w = vc.getSupportedWidths();
                Range<Integer> h = vc.getSupportedHeights();
                maxW = w.getUpper();
                maxH = h.getUpper();
            }
            for (MediaCodecInfo.CodecProfileLevel pl : caps.profileLevels) {
                if (isTenBit(key, pl.profile)) tenBit = true;
            }
        } catch (RuntimeException ignored) {
            // ohne Faehigkeiten: das Format gilt, ohne Grenzen und ohne 10 Bit
        }
        boolean hardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? info.isHardwareAccelerated() : !isSoftwareName(info.getName());
        JSONObject prev = video.optJSONObject(key);
        JSONObject e = new JSONObject();
        put(e, "maxWidth", Math.max(maxW, prev == null ? 0 : prev.optInt("maxWidth", 0)));
        put(e, "maxHeight", Math.max(maxH, prev == null ? 0 : prev.optInt("maxHeight", 0)));
        put(e, "tenBit", tenBit || (prev != null && prev.optBoolean("tenBit", false)));
        put(e, "hardware", hardware || (prev != null && prev.optBoolean("hardware", false)));
        put(video, key, e);
    }

    private static boolean isTenBit(String key, int profile) {
        switch (key) {
            case "hevc":
                return profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                    || profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus);
            case "vp9":
                return profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2
                    || profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus);
            case "av1":
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && (profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10
                        || profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10
                        || profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus);
            default:
                return false;
        }
    }

    private static boolean isSoftwareName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") || n.endsWith(".sw");
    }

    /** Welche Tonformate die gerade angeschlossene Ausgabe unveraendert nimmt (Media3 leitet sie dann selbst durch). */
    private static JSONObject passthrough(Context context) {
        JSONObject out = new JSONObject();
        try {
            AudioCapabilities caps = AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null);
            String[][] formats = { { "ac3", MimeTypes.AUDIO_AC3 }, { "eac3", MimeTypes.AUDIO_E_AC3 }, { "dts", MimeTypes.AUDIO_DTS }, { "truehd", MimeTypes.AUDIO_TRUEHD } };
            for (String[] f : formats) {
                Format format = new Format.Builder().setSampleMimeType(f[1]).setChannelCount(6).setSampleRate(48_000).build();
                if (caps.isPassthroughPlaybackSupported(format, AudioAttributes.DEFAULT)) put(out, f[0], true);
            }
        } catch (RuntimeException ignored) {
            // ohne Angabe: keine Durchleitung
        }
        return out;
    }
}
