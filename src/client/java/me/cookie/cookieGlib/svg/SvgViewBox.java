package me.cookie.cookieGlib.svg;

import java.awt.geom.AffineTransform;

/** The logical coordinate system and its mapping into a physical viewport. */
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

    public AffineTransform transform(double viewportWidth, double viewportHeight) {
        double sx = viewportWidth / width;
        double sy = viewportHeight / height;
        if (!alignment.stretch) {
            sx = sy = alignment.slice ? Math.max(sx, sy) : Math.min(sx, sy);
        }
        AffineTransform result = AffineTransform.getTranslateInstance(
                (viewportWidth - width * sx) * alignment.x, (viewportHeight - height * sy) * alignment.y);
        result.scale(sx, sy);
        result.translate(-x, -y);
        return result;
    }
}
