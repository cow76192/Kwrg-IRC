package me.cookie.cookieGlib;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/** 由亚像素基本图元组合而成的 GUI 形状。 */
public final class CookieShapes {

    private CookieShapes() {
    }

    /** 绘制圆角面板，可分别设置底色、描边以及圆角的最大分段数。 */
    public static void roundedPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                    float radius, float strokeWidth, int maxSegments, int fill, int border) {
        if (!(width > 0 && height > 0) || ((fill | border) >>> 24) == 0) {
            return;
        }

        float halfSize = Math.min(width, height) * 0.5f;
        float r = Mth.clamp(radius, 0, halfSize);
        float stroke = Mth.clamp(strokeWidth, Math.min(0.5f, halfSize), halfSize);
        float right = x + width;
        float bottom = y + height;
        int segments = r > 0.5f ? CookieGui.segments(graphics, 90, r, maxSegments) : 1;

        if (r > 0.5f) {
            roundedFill(graphics, x, y, right, bottom, r, segments, fill);
        } else {
            CookieGui.fill(graphics, x, y, right, bottom, fill);
        }
        if ((border >>> 24) == 0) {
            return;
        }
        if (r <= stroke) {
            CookieGui.fill(graphics, x, y, right, y + stroke, border);
            CookieGui.fill(graphics, x, bottom - stroke, right, bottom, border);
            CookieGui.fill(graphics, x, y + stroke, x + stroke, bottom - stroke, border);
            CookieGui.fill(graphics, right - stroke, y + stroke, right, bottom - stroke, border);
            return;
        }

        // 直边的内侧过渡与圆角描边共用同一宽度。
        float feather = Math.min(0.35f, stroke);
        float solidStroke = stroke - feather;
        int transparent = border & 0x00FFFFFF;
        CookieGui.fill(graphics, x + r, y, right - r, y + solidStroke, border);
        CookieGui.gradient(graphics, x + r, y + solidStroke, right - r, y + stroke,
                border, border, transparent, transparent);
        CookieGui.gradient(graphics, x + r, bottom - stroke, right - r, bottom - solidStroke,
                transparent, transparent, border, border);
        CookieGui.fill(graphics, x + r, bottom - solidStroke, right - r, bottom, border);

        CookieGui.fill(graphics, x, y + r, x + solidStroke, bottom - r, border);
        CookieGui.gradient(graphics, x + solidStroke, y + r, x + stroke, bottom - r,
                border, transparent, transparent, border);
        CookieGui.gradient(graphics, right - stroke, y + r, right - solidStroke, bottom - r,
                transparent, border, border, transparent);
        CookieGui.fill(graphics, right - solidStroke, y + r, right, bottom - r, border);

        float inside = r - stroke;
        float insideSolid = r - solidStroke;
        roundedCorners(graphics, x, y, right, bottom, r, inside, insideSolid, segments, transparent, border);
        roundedCorners(graphics, x, y, right, bottom, r, insideSolid, r, segments, border, border);
    }

    /** 绘制带渐变的圆角投影，可选择是否填充投影中心。 */
    public static void softShadow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                  float radius, float blur, float offsetY, int baseAlpha, float alpha, boolean fillCore) {
        if (!(alpha > 0.005f && blur > 0.1f && width > 0 && height > 0)) {
            return;
        }

        int inner = Mth.clamp((int) (baseAlpha * alpha), 0, 255) << 24;
        if (inner == 0) {
            return;
        }
        float r = Mth.clamp(radius, 0, Math.min(width, height) * 0.5f);
        float top = y + offsetY;
        float right = x + width;
        float bottom = top + height;
        int segments = CookieGui.segments(graphics, 90, r + blur, 32);

        if (fillCore) {
            roundedFill(graphics, x, top, right, bottom, r, segments, inner);
        }
        CookieGui.gradient(graphics, x + r, top - blur, right - r, top, 0, 0, inner, inner);
        CookieGui.gradient(graphics, x + r, bottom, right - r, bottom + blur, inner, inner, 0, 0);
        CookieGui.gradient(graphics, x - blur, top + r, x, bottom - r, 0, inner, inner, 0);
        CookieGui.gradient(graphics, right, top + r, right + blur, bottom - r, inner, 0, 0, inner);
        roundedCorners(graphics, x, top, right, bottom, r, r, r + blur, segments, inner, 0);
    }

    /** 绘制带柔化边缘的实心圆。 */
    public static void antialiasedCircle(GuiGraphicsExtractor graphics, float x, float y, double radius,
                                         int fill, int edge) {
        double inside = Math.max(0, radius - 0.6);
        double outside = radius + 0.6;
        int segments = CookieGui.segments(graphics, 360, outside, 64);
        CookieGui.ringWithSegments(graphics, x, y, 0, 360, segments, 0, inside, fill, fill);
        CookieGui.ringWithSegments(graphics, x, y, 0, 360, segments, inside, outside, fill, edge);
    }

    /** 绘制内外边缘柔化的圆环。 */
    public static void antialiasedRing(GuiGraphicsExtractor graphics, float x, float y, double radius,
                                       int peak, int edge) {
        antialiasedArc(graphics, x, y, 0, 360, radius, 1, 64, peak, edge);
    }

    /** 绘制内外边缘柔化的弧线。 */
    public static void antialiasedArc(GuiGraphicsExtractor graphics, float x, float y, double from, double to,
                                       double radius, int peak, int edge) {
        antialiasedArc(graphics, x, y, from, to, radius, 0.75, 48, peak, edge);
    }

    /** 绘制指定宽度的亚像素线段。 */
    public static void line(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2,
                            double thickness, int color) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float length = (float) Math.hypot(dx, dy);
        if (length < 0.5f) {
            return;
        }

        float angle = (float) Math.atan2(dy, dx);
        float halfThickness = Math.max(0.25f, (float) thickness * 0.5f);
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x1, y1);
            pose.rotate(angle);
            CookieGui.fill(graphics, 0, -halfThickness, length, halfThickness, color);
        } finally {
            pose.popMatrix();
        }
    }

    /** 绘制圆角矩形的实心部分。 */
    private static void roundedFill(GuiGraphicsExtractor graphics, float x, float y, float right, float bottom,
                                    float radius, int segments, int color) {
        CookieGui.fill(graphics, x + radius, y, right - radius, bottom, color);
        CookieGui.fill(graphics, x, y + radius, x + radius, bottom - radius, color);
        CookieGui.fill(graphics, right - radius, y + radius, right, bottom - radius, color);
        roundedCorners(graphics, x, y, right, bottom, radius, 0, radius, segments, color, color);
    }

    /** 按左上、右上、右下、左下的顺序绘制四个圆角。 */
    private static void roundedCorners(GuiGraphicsExtractor graphics, float x, float y, float right, float bottom,
                                        float radius, float inner, float outer, int segments, int inside, int outside) {
        CookieGui.ringWithSegments(graphics, x + radius, y + radius, 0, 90,
                segments, inner, outer, inside, outside);
        CookieGui.ringWithSegments(graphics, right - radius, y + radius, 90, 180,
                segments, inner, outer, inside, outside);
        CookieGui.ringWithSegments(graphics, right - radius, bottom - radius, 180, 270,
                segments, inner, outer, inside, outside);
        CookieGui.ringWithSegments(graphics, x + radius, bottom - radius, 270, 360,
                segments, inner, outer, inside, outside);
    }

    /** 使用相同的圆弧分段，让两层羽化在最高不透明度处贴合。 */
    private static void antialiasedArc(GuiGraphicsExtractor graphics, float x, float y, double from, double to,
                                       double radius, double feather, int maximum, int peak, int edge) {
        double outside = radius + feather;
        int segments = CookieGui.segments(graphics, to - from, outside, maximum);
        CookieGui.ringWithSegments(graphics, x, y, from, to, segments, Math.max(0, radius - feather), radius, edge, peak);
        CookieGui.ringWithSegments(graphics, x, y, from, to, segments, radius, outside, peak, edge);
    }
}
