package dev.jellycloud.player.playback;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.view.Display;

/** Was das Geraet fuer die Wiedergabe mitbringt (Fernseher, Tonausgabe, HDR); fuer beide Android-Apps. */
public final class DeviceInfo {
    private DeviceInfo() {}

    /** Fernseher: Betriebsart "Fernsehen" oder Leanback (die Oberflaeche fuer Fernbedienungen). */
    public static boolean isTv(Context c) {
        UiModeManager ui = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        if (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        return c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    /**
     * Kanaele der Tonausgabe (Plan P21, X4): die hoechste Kanalzahl einer angeschlossenen Mehrkanal-Ausgabe (HDMI, HDMI ARC und eARC, digitaler
     * Ausgang, USB-Geraet), sonst 2 (Lautsprecher, Kopfhoerer, Bluetooth). Meldet eine solche Ausgabe keine feste Zahl (beliebig), gilt 6.
     * Daraus waehlt die Huelle die Tonspur und wie viele Kanaele der Server beim Umwandeln liefern darf (src/shared/bitrate.js).
     */
    public static int audioChannels(Context c) {
        int channels = 2;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return channels;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (!isMultichannelOutput(d.getType())) continue;
            int[] counts = d.getChannelCounts();
            int best = counts.length == 0 ? 6 : 0;
            for (int n : counts) best = Math.max(best, n);
            channels = Math.max(channels, best);
        }
        return channels;
    }

    private static boolean isMultichannelOutput(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
                return true;
            default:
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_HDMI_EARC;
        }
    }

    /** Zeigt der Bildschirm HDR? Nur dann bekommt der Player das HDR-Tag (src/shared/media-tags.js player: hdrOutput). */
    public static boolean isHdr(Activity a) {
        try {
            if (a == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
            Display d = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ? a.getDisplay() : a.getWindowManager().getDefaultDisplay();
            return d != null && d.isHdr();
        } catch (Exception ignored) {
            return false; // ohne Angabe: kein HDR-Tag
        }
    }
}
