package dev.wkoller.jellyfintv;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

/**
 * Where the TV's sound is going, and whether it has to be sent as plain stereo.
 *
 * Media3 only applies its "Bluetooth means stereo PCM" rule on TVs older than Android 13. Newer ones (Chromecast with
 * Google TV) may be sent raw Dolby audio that a Bluetooth speaker can't play, which is silent. So the app checks itself.
 */
final class AudioRoute {

    static final String PREFS = "jellyfintv";
    static final String KEY_FORCE_STEREO = "force_stereo";

    private AudioRoute() {}

    static boolean isStereoForced(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FORCE_STEREO, false);
    }

    /** True when sound must be decoded and mixed to stereo by the app. */
    static boolean needsStereo(Context ctx) {
        return isStereoForced(ctx) || isBluetooth(ctx);
    }

    static boolean isBluetooth(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                AudioAttributes movie = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build();
                for (AudioDeviceInfo d : am.getAudioDevicesForAttributes(movie)) {
                    if (isBluetoothType(d.getType())) return true;
                }
            }
            // Also trust a connected speaker the routing call misses: stereo is always audible, raw Dolby isn't.
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                if (isBluetoothType(d.getType())) return true;
            }
        } catch (RuntimeException ignored) {
            // Some TV firmware throws here; carry on as if there's no Bluetooth speaker.
        }
        return false;
    }

    private static boolean isBluetoothType(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST:
                return true;
            default:
                return false; // TYPE_BLUETOOTH_SCO is phone calls only
        }
    }

    static String describe(Context ctx) {
        String where = isBluetooth(ctx) ? "Bluetooth" : "TV / HDMI";
        return where + (needsStereo(ctx) ? ", stereo" : ", automatic");
    }
}
