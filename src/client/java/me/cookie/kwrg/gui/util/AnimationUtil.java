package me.cookie.kwrg.gui.util;

import me.cookie.cookieGlib.GuiColor;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

public class AnimationUtil {
    public static float easeSmoothDecel(float progress) {
        float p = Mth.clamp(progress, 0.0f, 1.0f);
        return 1.0f - (float) Math.pow(1.0f - p, 4.0f);
    }

    public static float easeOutCubic(float progress) {
        float p = Mth.clamp(progress, 0.0f, 1.0f);
        return 1.0f - (float) Math.pow(1.0f - p, 3.0f);
    }

    public static float easeOutQuint(float progress) {
        float p = Mth.clamp(progress, 0.0f, 1.0f);
        return 1.0f - (float) Math.pow(1.0f - p, 5.0f);
    }

    public static float easeOutExpo(float progress) {
        float p = Mth.clamp(progress, 0.0f, 1.0f);
        return p >= 1.0f ? 1.0f : 1.0f - (float) Math.pow(2.0, -10.0 * p);
    }

    public static float lerp(float delta, float start, float end) {
        return start + delta * (end - start);
    }

    public static int argb(int rgb, int alpha) {
        return ((alpha & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    public static int opaqueArgb(int rgb) {
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }

    public static GuiColor withAlpha(int rgb, int alpha) {
        return GuiColor.ofArgb(argb(rgb, alpha));
    }

    /** 分别插值 RGB 与 Alpha 通道。 */
    public static GuiColor lerpColor(float delta, GuiColor start, GuiColor end) {
        if (start == null) return end;
        if (end == null) return start;
        float d = Mth.clamp(delta, 0.0f, 1.0f);
        int alpha = Math.round(lerp(d, ARGB.alpha(start.argb()), ARGB.alpha(end.argb())));
        return withAlpha(lerpRgb(start.argb(), end.argb(), d), alpha);
    }

    public static int lerpRgb(int from, int to, float t) {
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (r << 16) | (g << 8) | b;
    }
}
