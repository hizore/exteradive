package org.telegram.utils.recorder.round;

import android.util.Range;

/** Selection rules for regular Camera2 recording, not slow-motion capture sessions. */
final class RoundVideoFps {
    private RoundVideoFps() {}

    static Range<Integer> chooseRange(Range<Integer>[] ranges, int target, Range<Integer>[] alsoSupported) {
        if (ranges == null) return null;
        Range<Integer> best = null;
        for (Range<Integer> range : ranges) {
            if (range == null || range.getUpper() != target || !contains(alsoSupported, range)) continue;
            // 60 needs the shortest AE exposure budget available. Keep variable AE at 30
            // so the lower-FPS mode can still expose properly in low light.
            if (best == null || (target == 60
                    ? range.getLower() > best.getLower()
                    : range.getLower() < best.getLower())) {
                best = range;
            }
        }
        return best;
    }

    private static boolean contains(Range<Integer>[] ranges, Range<Integer> value) {
        if (ranges == null) return true;
        for (Range<Integer> range : ranges) if (value.equals(range)) return true;
        return false;
    }

    static boolean canRunAt60(long minimumFrameDurationNs) {
        // Zero means no duration guarantee. Allow 59.94 and rounded-up nanosecond metadata,
        // but not sizes the HAL advertises as limited to 50 or 30 fps.
        return minimumFrameDurationNs > 0 && minimumFrameDurationNs <= 16_750_000L;
    }

    static double fromVideoSamples(long sampleCount, long firstPtsUs, long lastPtsUs) {
        return sampleCount > 1 && lastPtsUs > firstPtsUs
                ? (sampleCount - 1) * 1_000_000d / (lastPtsUs - firstPtsUs) : 0d;
    }
}
