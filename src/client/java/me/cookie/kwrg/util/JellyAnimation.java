package me.cookie.kwrg.util;

public final class JellyAnimation {

    private static final double LENGTH = 0.91667;
    private static final float COMPRESSION_PERCENT = 50.0f;
    private static final float WIDTH_PERCENT = 50.0f;

    private static final double[] TIMES = {0.0, 0.25, 0.45833, 0.70833, LENGTH};
    private static final float[] VALUES = {0.0f, 1.0f, 0.0f, 1.0f, 0.0f};

    private JellyAnimation() {
    }

    public static float squash(double seconds) {
        double time = Math.max(0.0, seconds) % LENGTH;
        int i = 0;
        while (i < TIMES.length - 2 && time > TIMES[i + 1]) i++;
        double span = TIMES[i + 1] - TIMES[i];
        double t = span <= 0.0 ? 0.0 : (time - TIMES[i]) / span;
        float p1 = VALUES[i];
        float p2 = VALUES[i + 1];
        return (float) (p1 + (p2 - p1) * t * t * (3.0 - 2.0 * t));
    }

    public static float heightScale(float squash) {
        return 1.0f - COMPRESSION_PERCENT / 100.0f * squash;
    }

    public static float widthScale(float squash) {
        return 1.0f + WIDTH_PERCENT / 100.0f * squash;
    }
}