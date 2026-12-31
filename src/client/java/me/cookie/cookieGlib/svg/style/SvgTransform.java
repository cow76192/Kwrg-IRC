package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNumbers;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.util.Locale;

public final class SvgTransform {

    private SvgTransform() {
    }

    /** 几何变换和渐变变换共用 CSS 参考框与变换原点。 */
    public record Origin(double x, double y) {
        public static final Origin ZERO = new Origin(0, 0);

        public AffineTransform apply(AffineTransform local) {
            if (this == ZERO || local == null) return local;
            AffineTransform result = AffineTransform.getTranslateInstance(x, y);
            result.concatenate(local);
            result.translate(-x, -y);
            return result;
        }

        public static Origin of(SvgStyle style, Rectangle2D box) {
            return position(style, box, style.get("transform-origin", "0 0"));
        }

        public static Origin position(SvgStyle style, Rectangle2D box, String raw) {
            SvgNumbers values = new SvgNumbers(raw.trim().toLowerCase(Locale.ROOT));
            String x = values.component(), y = values.end() ? "center" : values.component();
            // 第三个分量是深度，二维绘制只校验它的长度语法。
            if (!values.end() && (!Double.isFinite(style.length(values.component(), Double.NaN, Double.NaN))
                    || !values.end())) return ZERO;
            if ("top".equals(x) || "bottom".equals(x) || "left".equals(y) || "right".equals(y)) {
                String swap = x;
                x = y;
                y = swap;
            }
            double ox = box.getX() + offset(x, box.getWidth(), "left", "right", style);
            double oy = box.getY() + offset(y, box.getHeight(), "top", "bottom", style);
            return Double.isFinite(ox) && Double.isFinite(oy) && (ox != 0 || oy != 0) ? new Origin(ox, oy) : ZERO;
        }

        private static double offset(String raw, double size, String start, String end, SvgStyle style) {
            if (start.equals(raw)) return 0;
            if (end.equals(raw)) return size;
            if ("center".equals(raw)) return size / 2;
            return style.length(raw, size, Double.NaN);
        }
    }

    public static AffineTransform parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        AffineTransform result = new AffineTransform();
        int start = 0;
        while (start < raw.length()) {
            int open = raw.indexOf('(', start);
            if (open < 0) return null;

            int close = raw.indexOf(')', open);
            if (close < 0) return null;

            String name = raw.substring(start, open).trim();
            double[] args = SvgNumbers.list(raw.substring(open + 1, close));
            AffineTransform transform = build(name, args);
            if (transform == null) return null;

            result.concatenate(transform);
            start = close + 1;
            while (start < raw.length() && Character.isWhitespace(raw.charAt(start))) start++;
            if (start < raw.length() && raw.charAt(start) == ',') {
                if (++start == raw.length()) return null;
            }
        }

        double[] matrix = new double[6];
        result.getMatrix(matrix);
        for (double value : matrix) {
            if (!Double.isFinite(value)) return null;
        }
        return result;
    }

    public static AffineTransform build(String name, double[] v) {
        int count = v.length;
        return switch (name) {
            case "translate" -> count == 1 || count == 2
                    ? AffineTransform.getTranslateInstance(v[0], count == 2 ? v[1] : 0) : null;
            case "scale" -> count == 1 || count == 2
                    ? AffineTransform.getScaleInstance(v[0], count == 2 ? v[1] : v[0]) : null;
            case "rotate" -> switch (count) {
                case 1 -> AffineTransform.getRotateInstance(Math.toRadians(v[0]));
                case 3 -> AffineTransform.getRotateInstance(Math.toRadians(v[0]), v[1], v[2]);
                default -> null;
            };
            case "matrix" -> count == 6 ? new AffineTransform(v) : null;
            case "skew" -> count == 1 || count == 2 ? AffineTransform.getShearInstance(
                    Math.tan(Math.toRadians(v[0])), count == 2 ? Math.tan(Math.toRadians(v[1])) : 0) : null;
            case "skewX" -> count == 1 ? AffineTransform.getShearInstance(Math.tan(Math.toRadians(v[0])), 0) : null;
            case "skewY" -> count == 1 ? AffineTransform.getShearInstance(0, Math.tan(Math.toRadians(v[0]))) : null;
            default -> null;
        };
    }

    /** 计算仿射变换在任意方向上的最大缩放倍率（2×2 线性部分的最大奇异值）。 */
    public static double maxScale(AffineTransform t) {
        if (t == null) return 1.0;
        double a = t.getScaleX(), b = t.getShearY(), c = t.getShearX(), d = t.getScaleY();
        double m = Math.max(Math.max(Math.abs(a), Math.abs(b)), Math.max(Math.abs(c), Math.abs(d)));
        if (m == 0.0) return 0.0;
        if (!Double.isFinite(m)) return Double.POSITIVE_INFINITY;
        // 先按最大元素归一化再求奇异值，避免大缩放级联平方上溢变成 NaN 后误返 0。
        a /= m;
        b /= m;
        c /= m;
        d /= m;
        double p = a * a + b * b + c * c + d * d;
        double q = a * a + b * b - c * c - d * d;
        double r = 2.0 * (a * c + b * d);
        double maxSq = 0.5 * (p + Math.hypot(q, r));
        return m * Math.sqrt(Math.max(0.0, maxSq));
    }

    public static float[] lengthList(String body) {
        return lengthList(body, 100.0);
    }

    /** 按指定百分比基准解析长度列表（如 stroke-dasharray 相对当前视口归一化对角线）。 */
    public static float[] lengthList(String body, double basis) {
        return lengthList(body, basis, 1);
    }

    /** pathLength 只换算长度值，百分比仍相对于视口。 */
    public static float[] lengthList(String body, double basis, double pathScale) {
        if (body == null || body.isBlank()) return new float[0];

        String[] parts = body.trim().split("[\\s,]+");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = (float) (SvgNumbers.length(parts[i], basis / pathScale, Double.NaN) * pathScale);
            if (!Float.isFinite(result[i])) return new float[0];
        }
        return result;
    }
}
