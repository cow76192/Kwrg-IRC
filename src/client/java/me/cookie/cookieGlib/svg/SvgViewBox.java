package me.cookie.cookieGlib.svg;

import java.awt.geom.AffineTransform;

/** SVG 的逻辑坐标系及其到实际视口的映射。 */
public record SvgViewBox(double x, double y, double width, double height, Alignment alignment) {
    public record Alignment(double x, double y, boolean slice, boolean stretch) {
        private static final Alignment DEFAULT = new Alignment(0.5, 0.5, false, false);

        static Alignment parse(String raw) {
            if (raw == null || raw.isBlank()) return DEFAULT;
            String[] parts = raw.trim().split("\\s+");
            if (parts.length > 2 || (parts.length == 2 && !"meet".equals(parts[1]) && !"slice".equals(parts[1]))) {
                return DEFAULT;
            }
            String align = parts[0];
            if ("none".equals(align)) return new Alignment(0, 0, false, true);
            if (!align.matches("x(Min|Mid|Max)Y(Min|Mid|Max)")) return DEFAULT;
            return new Alignment(fraction(align.substring(1, 4)), fraction(align.substring(5)),
                    parts.length == 2 && "slice".equals(parts[1]), false);
        }

        private static double fraction(String value) {
            return switch (value) {
                case "Min" -> 0;
                case "Max" -> 1;
                default -> 0.5;
            };
        }
    }

    public static SvgViewBox parse(String raw, String aspectRatio) {
        double[] v = SvgNumbers.list(raw);
        if (v.length != 4 || v[2] < 0 || v[3] < 0) return null;
        return new SvgViewBox(v[0], v[1], v[2], v[3], Alignment.parse(aspectRatio));
    }

    public static SvgViewBox implicit(double x, double y, double width, double height) {
        return new SvgViewBox(x, y, width, height, Alignment.DEFAULT);
    }

    public record Size(double width, double height) {}

    /** 声明的逻辑尺寸独立于设备像素，缺少一边时由 viewBox 的宽高比推导。 */
    public static Size intrinsicSize(SvgNode root) {
        double w = SvgNumbers.length(root.attribute("width"), Double.NaN, -1);
        double h = SvgNumbers.length(root.attribute("height"), Double.NaN, -1);
        SvgViewBox box = root.viewBox();
        if (box != null && box.width > 0 && box.height > 0) {
            if (w <= 0) w = h > 0 ? h * box.width / box.height : box.width;
            if (h <= 0) h = w * box.height / box.width;
        }
        return new Size(w, h);
    }

    /** 资源定义处的用户坐标系不随引用它的图形移动到另一个嵌套视口。 */
    public static SvgViewBox definition(SvgNode resource, double width, double height) {
        for (SvgNode node = resource.parent(); node != null; node = node.parent()) {
            if (!"svg".equals(node.tag()) && !"symbol".equals(node.tag())) continue;
            if (node.viewBox() != null) return node.viewBox();
            if (node.parent() != null) {
                SvgViewBox outer = definition(node, width, height);
                width = outer.width;
                height = outer.height;
            }
            width = SvgNumbers.length(node.attribute("width"), width, width);
            height = SvgNumbers.length(node.attribute("height"), height, height);
            break;
        }
        return implicit(0, 0, width, height);
    }

    public static SvgViewBox image(int width, int height, String aspectRatio) {
        return new SvgViewBox(0, 0, width, height, Alignment.parse(aspectRatio));
    }

    public AffineTransform transform(double viewportWidth, double viewportHeight) {
        double sx = viewportWidth / width;
        double sy = viewportHeight / height;
        if (!alignment.stretch) {
            sx = sy = alignment.slice ? Math.max(sx, sy) : Math.min(sx, sy);
        }
        double tx = (viewportWidth - width * sx) * alignment.x;
        double ty = (viewportHeight - height * sy) * alignment.y;
        // 防止极小 viewBox 宽高导致缩放上溢或位移出现 NaN。
        if (!(sx > 0.0 && sy > 0.0) || !Double.isFinite(sx) || !Double.isFinite(sy)
                || !Double.isFinite(tx) || !Double.isFinite(ty)) {
            return new AffineTransform();
        }
        AffineTransform result = AffineTransform.getTranslateInstance(tx, ty);
        result.scale(sx, sy);
        result.translate(-x, -y);
        double[] matrix = new double[6];
        result.getMatrix(matrix);
        for (double val : matrix) {
            if (!Double.isFinite(val)) return new AffineTransform();
        }
        return result;
    }
}
