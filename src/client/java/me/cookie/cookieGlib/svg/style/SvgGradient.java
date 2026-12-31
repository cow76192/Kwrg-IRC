package me.cookie.cookieGlib.svg.style;

import java.awt.Color;
import java.awt.MultipleGradientPaint.ColorSpaceType;
import java.awt.MultipleGradientPaint.CycleMethod;
import java.awt.Paint;
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.ColorModel;
import java.awt.image.DataBufferInt;
import java.awt.image.DirectColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.util.Arrays;

/**
 * 软件和矢量管线共用渐变坐标、色标和颜色空间。
 * @see <a href="https://skia.org/docs/dev/design/conical/">Skia 双圆渐变的几何模型</a>
 */
public record SvgGradient(boolean radial, Point2D from, double fr, Point2D to, double r, float[] stops, Color[] colors,
                          CycleMethod cycle, ColorSpaceType space, AffineTransform transform) implements Paint {
    private static final ColorModel RGB = new DirectColorModel(24, 0xff0000, 0xff00, 0xff);
    private static final int TABLE_STEPS = 1024;

    public static double channel(int value, boolean linear) {
        return linear ? LinearRgb.decode(value) : value / 255.0;
    }

    // 重复周期退化为零时直接按区间积分，避免为一个常量颜色创建光栅。
    static Color average(float[] stops, Color[] colors, ColorSpaceType space) {
        int argb = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            boolean linear = shift < 24 && space == ColorSpaceType.LINEAR_RGB;
            double sum = 0;
            for (int i = 0; i <= colors.length; i++) {
                double start = i == 0 ? 0 : stops[i - 1], end = i == colors.length ? 1 : stops[i];
                int a = colors[Math.max(0, i - 1)].getRGB() >>> shift & 255;
                int b = colors[Math.min(i, colors.length - 1)].getRGB() >>> shift & 255;
                if (!linear || a == b) {
                    sum += (end - start) * (a + b) / 2;
                } else {
                    double x = channel(a, true), y = channel(b, true);
                    sum += (end - start) * 255 * (integral(y) - integral(x)) / (y - x);
                }
            }
            argb |= Math.clamp(Math.round(sum), 0, 255) << shift;
        }
        return new Color(argb, true);
    }

    private static double integral(double x) {
        double k = .0031308, power = 1 + 1 / 2.4;
        if (x <= k) return 6.46 * x * x;
        return 6.46 * k * k + 1.055 * (Math.pow(x, power) - Math.pow(k, power)) / power - .055 * (x - k);
    }

    @Override
    public int getTransparency() {
        // 偏心双圆即使色标均不透明，圆锥外也可能没有解。
        if (radial && !from.equals(to)) return TRANSLUCENT;
        for (Color color : colors) if (color.getAlpha() != 255) return TRANSLUCENT;
        return OPAQUE;
    }

    // 类型编号同时用于 svg_vector_cover.fsh。先把两圆化为单位轴上的圆锥，
    // 避免在每个像素解二次方程时放大相切附近的误差。
    public enum Kind {
        LINEAR, RADIAL, RING, STRIP, TANGENT, INTERIOR, EXTERIOR
    }

    public record Mapping(AffineTransform inverse, Kind kind, float parameter, float scale, float bias) {
        float position(float x, float y) {
            float t = switch (kind) {
                case LINEAR -> x;
                case RADIAL -> (float) Math.sqrt(Math.fma(x, x, y * y));
                case RING -> x * x + y * y < 1 ? -1 : 1;
                case STRIP -> x + (float) Math.sqrt(parameter - y * y);
                case TANGENT -> x + y * y / x;
                case INTERIOR -> (float) Math.sqrt(Math.fma(x, x, y * y)) - x * parameter;
                case EXTERIOR -> scale * (float) Math.sqrt(Math.fma(x, x, -y * y)) - x * parameter;
            };
            if ((kind == Kind.TANGENT || kind == Kind.EXTERIOR) && t <= 0) return Float.NaN;
            return Math.fma(t, scale, bias);
        }
    }

    /** 把设备像素映射到渐变的单位坐标，软件与显卡按同一组参数求值。 */
    public Mapping mapping(AffineTransform world) throws NoninvertibleTransformException {
        AffineTransform inverse = new AffineTransform(world);
        inverse.concatenate(transform);
        inverse.invert();

        float x = (float) from.getX(), y = (float) from.getY();
        float dx = (float) to.getX() - x, dy = (float) to.getY() - y;
        if (radial) return radialMapping(inverse, x, y, dx, dy);

        // 与 Skia 的单位轴变换保持相同顺序，避免周期接缝的像素因两次舍入跳到色带另一端。
        float square = dx * dx + dy * dy;
        float scale = 1 / (float) (Float.isFinite(square) ? Math.sqrt(square) : Math.hypot(dx, dy));
        float cos = dx * scale, sin = -dy * scale;
        float offset = (sin * y + (1 - cos) * x - x) * scale;
        float a = cos * scale, b = -sin * scale;
        inverse.setTransform(a * (float) inverse.getScaleX() + b * (float) inverse.getShearY(), 0,
                a * (float) inverse.getShearX() + b * (float) inverse.getScaleY(), 0,
                a * (float) inverse.getTranslateX() + b * (float) inverse.getTranslateY() + offset, 0);
        return new Mapping(inverse, Kind.LINEAR, 0, 1, 0);
    }

    private Mapping radialMapping(AffineTransform inverse, float x, float y, float dx, float dy) {
        float start = (float) fr, end = (float) r;
        if (dx == 0 && dy == 0) {
            float radius = Math.max(start, end);
            inverse.preConcatenate(new AffineTransform(1 / radius, 0, 0, 1 / radius, -x / radius, -y / radius));
            if (start == end) return new Mapping(inverse, Kind.RING, 0, 1, 0);
            return new Mapping(inverse, Kind.RADIAL, 0, radius / (end - start), -start / (end - start));
        }

        // 两圆心分别映射到 (0, 0) 和 (1, 0)，等半径时有效范围是一条带。
        double square = (double) dx * dx + (double) dy * dy;
        float distance = (float) Math.sqrt(square);
        float a = (float) (dx / square), b = (float) (dy / square);
        float u = -a * x - b * y, v = b * x - a * y;
        float r0 = start / distance, r1 = end / distance;
        if (r0 == r1) {
            inverse.preConcatenate(new AffineTransform(a, -b, b, a, u, v));
            return new Mapping(inverse, Kind.STRIP, r0 * r0, 1, 0);
        }

        // 平移到半径为零的焦点。焦点与终点重合时调换两圆，最后反向取色。
        float focus = r0 / (r0 - r1);
        boolean swap = Math.abs(1 - focus) <= SvgPaint.NEARLY_ZERO;
        if (swap) {
            focus = 0;
            r1 = r0;
            u = 1 - u;
            a = -a;
            b = -b;
            v = -v;
        }
        float span = Math.abs(1 - focus);
        float radius = r1 / span;
        boolean tangent = Math.abs(1 - radius) <= SvgPaint.NEARLY_ZERO;
        float k = radius * radius - 1;
        float sx = tangent ? .5f : radius / k;
        float sy = tangent ? .5f : 1 / (float) Math.sqrt(Math.abs(k));
        float unit = 1 / (1 - focus);
        float m00 = a * unit * sx * span, m01 = b * unit * sx * span;
        float m10 = -b * unit * sy * span, m11 = a * unit * sy * span;
        float tx = (u * unit - focus * unit) * sx * span, ty = v * unit * sy * span;
        inverse.preConcatenate(new AffineTransform(m00, m10, m01, m11, tx, ty));
        Kind kind = tangent ? Kind.TANGENT : radius > 1 ? Kind.INTERIOR : Kind.EXTERIOR;
        float bias = swap ? 1 : Math.abs(focus) <= SvgPaint.NEARLY_ZERO ? 0 : focus;
        return new Mapping(inverse, kind, tangent ? 0 : 1 / radius, swap || focus > 1 ? -1 : 1, bias);
    }

    @Override
    public PaintContext createContext(ColorModel model, Rectangle device, Rectangle2D user,
                                      AffineTransform world, RenderingHints hints) {
        Mapping mapping;
        try {
            mapping = mapping(world);
        } catch (NoninvertibleTransformException ignored) {
            return new Color(0, true).createContext(model, device, user, world, hints);
        }
        AffineTransform inverse = mapping.inverse();
        float a = (float) inverse.getScaleX(), b = (float) inverse.getShearX(), c = (float) inverse.getTranslateX();
        float d = (float) inverse.getShearY(), e = (float) inverse.getScaleY(), f = (float) inverse.getTranslateY();
        boolean vertical = !radial && a == 0;
        boolean horizontal = !radial && b == 0;
        int[] table = vertical || horizontal ? null : colorTable(device, mapping.kind());
        ColorModel output = getTransparency() == OPAQUE ? RGB : ColorModel.getRGBdefault();
        return new PaintContext() {
            private WritableRaster tile;

            @Override public ColorModel getColorModel() { return output; }
            @Override public void dispose() { tile = null; }

            @Override
            public Raster getRaster(int x, int y, int w, int h) {
                if (tile == null || tile.getWidth() < w || tile.getHeight() < h) {
                    tile = getColorModel().createCompatibleWritableRaster(w, h);
                }
                int[] pixels = ((DataBufferInt) tile.getDataBuffer()).getData();
                int stride = tile.getWidth();
                for (int row = 0; row < h; row++) {
                    int index = row * stride;
                    if (horizontal && row != 0) {
                        System.arraycopy(pixels, 0, pixels, index, w);
                        continue;
                    }
                    float u = Math.fma(b, y + row + .5f, c);
                    if (vertical) {
                        Arrays.fill(pixels, index, index + w, sample(u));
                        continue;
                    }
                    float v = Math.fma(e, y + row + .5f, f);
                    for (int col = 0; col < w; col++) {
                        float px = x + col + .5f;
                        float xx = Math.fma(a, px, u);
                        float t = radial ? mapping.position(xx, Math.fma(d, px, v)) : xx;
                        pixels[index++] = table == null ? sample(t)
                                : table[Math.clamp((int) (t * TABLE_STEPS + .5f), 0, TABLE_STEPS)];
                    }
                }
                return tile;
            }
        };
    }

    // 大面积的平滑渐变用固定大小的表。相邻色标至少跨 128 格，最近邻查表的单通道误差至多为 1。
    // 小图、重合色标、窄色带及非线性映射直接求值，保留硬边和透明区域。
    private int[] colorTable(Rectangle device, Kind kind) {
        if (cycle != CycleMethod.NO_CYCLE || space != ColorSpaceType.SRGB || kind != Kind.LINEAR && kind != Kind.RADIAL
                || device == null || (long) device.width * device.height < 3 * TABLE_STEPS) return null;
        for (int i = 1; i < stops.length; i++) {
            if (stops[i] - stops[i - 1] < 128f / TABLE_STEPS) return null;
        }
        int[] table = new int[TABLE_STEPS + 1];
        for (int i = 0; i <= TABLE_STEPS; i++) table[i] = sample((float) i / TABLE_STEPS);
        return table;
    }

    // 先取模再查色标，时间和空间均与周期数无关。保留重复偏移，边界上取最右侧的颜色。
    private int sample(double t) {
        if (!Double.isFinite(t)) return 0;
        if (cycle == CycleMethod.REPEAT) t -= Math.floor(t);
        else if (cycle == CycleMethod.REFLECT) t = 1 - Math.abs(1 - (t - 2 * Math.floor(t / 2)));
        int lo = 0, hi = stops.length - 1;
        if (t < stops[0]) return colors[0].getRGB();
        if (t >= stops[hi]) return colors[hi].getRGB();
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (stops[mid] <= t) lo = mid;
            else hi = mid;
        }
        double f = (t - stops[lo]) / (stops[hi] - stops[lo]);
        int left = colors[lo].getRGB(), right = colors[hi].getRGB();
        boolean linear = space == ColorSpaceType.LINEAR_RGB;
        return mix(left >>> 24, right >>> 24, f, false) << 24
                | mix(left >> 16 & 255, right >> 16 & 255, f, linear) << 16
                | mix(left >> 8 & 255, right >> 8 & 255, f, linear) << 8
                | mix(left & 255, right & 255, f, linear);
    }

    private static int mix(int a, int b, double f, boolean linear) {
        if (a == b) return a;
        if (!linear) return (int) Math.round(a + f * (b - a));
        return LinearRgb.encode(LinearRgb.decode(a) * (1 - f) + LinearRgb.decode(b) * f);
    }
}
