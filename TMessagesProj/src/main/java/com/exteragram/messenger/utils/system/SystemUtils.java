package com.exteragram.messenger.utils.system;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;

import app.exteraless.utils.AppUtils;

public final class SystemUtils {

    private SystemUtils() {
    }

    public static int getRoundVideoResolution() {
        return AppUtils.getRoundVideoResolution(legacyRoundVideoSetting("roundVideoSize", 384));
    }

    public static int getRoundVideoBitrate() {
        return legacyRoundVideoSetting("roundVideoBitrate", 1000);
    }

    public static int getRoundAudioBitrate() {
        return legacyRoundVideoSetting("roundAudioBitrate", 64);
    }

    private static int legacyRoundVideoSetting(String key, int defaultValue) {
        // Telegram 13.4 no longer exposes round_video_encoding. Keep the legacy recorder's saved values.
        return MessagesController.getMainSettings(UserConfig.selectedAccount).getInt(key, defaultValue);
    }

    public static long getRoundVideoMaxDurationMs() {
        return Utilities.clamp(83886080000L / ((Math.max(1, getRoundVideoBitrate())
                + Math.max(0, getRoundAudioBitrate())) * 1024L), 60000L, 10000L);
    }
}
