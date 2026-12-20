package me.cookie.kwrg.render.particleLyrics;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;

/** Cache access stays on the render thread. Workers read only finished glyph masks. */
final class LyricDistanceFields {
    static final int PAD = 24;
    private static final int CAPACITY = 256;
    private static final LinkedHashMap<String, CompletableFuture<byte[]>> CACHE =
            new LinkedHashMap<>(CAPACITY, 0.75f, true);

    static CompletableFuture<byte[]> get(String text, BufferedImage glyph) {
        var cached = CACHE.get(text);
        if (cached != null) return cached;
        if (CACHE.size() >= CAPACITY) CACHE.pollFirstEntry();
        var field = CompletableFuture.supplyAsync(() -> encode(glyph));
        CACHE.put(text, field);
        return field;
    }

    static void clear() {
        CACHE.clear();
    }

    private static byte[] encode(BufferedImage glyph) {
        int w = glyph.getWidth() + 2 * PAD;
        int h = glyph.getHeight() + 2 * PAD;
        float[] field = new float[w * h];
        distanceField(glyph, field, w, h);
        // RGBA8 in upload order. Only the red channel is sampled.
        byte[] pixels = new byte[field.length * 4];
        for (int i = 0; i < field.length; i++) pixels[i * 4] = (byte) Math.round(field[i] * 255 / PAD);
        return pixels;
    }

    // Two sweeps approximate the distance to the nearest ink, including antialiased edges.
    static void distanceField(BufferedImage glyph, float[] field, int w, int h) {
        Arrays.fill(field, PAD);
        for (int y = 0; y < glyph.getHeight(); y++) {
            for (int x = 0; x < glyph.getWidth(); x++) {
                int alpha = glyph.getRGB(x, y) >>> 24;
                if (alpha != 0) field[(y + PAD) * w + x + PAD] = 1 - alpha / 255f;
            }
        }
        for (int step = 1; step >= -1; step -= 2) {
            for (int y = step > 0 ? 1 : h - 2; y > 0 && y < h - 1; y += step) {
                for (int x = step > 0 ? 1 : w - 2; x > 0 && x < w - 1; x += step) {
                    int i = y * w + x;
                    int prev = i - step * w;
                    float straight = Math.min(field[i - step], field[prev]) + 1;
                    float diagonal = Math.min(field[prev - 1], field[prev + 1]) + 1.414214f;
                    field[i] = Math.min(field[i], Math.min(straight, diagonal));
                }
            }
        }
    }
}
