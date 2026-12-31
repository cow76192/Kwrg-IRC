package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform.Origin;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** CSS 基本形状以参考框左上角为局部原点，路径数据保留命令大小写。 */
record SvgBasicClip(String box, String function, String body) {
    static SvgBasicClip parse(String raw) {
        if (raw == null || raw.isBlank() || "none".equalsIgnoreCase(raw)) return null;
        SvgNumbers input = new SvgNumbers(raw);
        String first = input.component(), second = input.component();
        if (!input.end()) return null;
        boolean shapeFirst = first.contains("(");
        String box = (shapeFirst ? second : first).toLowerCase(Locale.ROOT);
        String shape = shapeFirst ? first : second;
        switch (box) {
            case "" -> box = "stroke-box";
            case "fill-box", "content-box", "stroke-box", "border-box", "view-box" -> {}
            default -> { return null; }
        }
        if (shape.isEmpty()) return new SvgBasicClip(box, "", "");
        int open = shape.indexOf('(');
        if (open < 0 || !shape.endsWith(")")) return null;
        String name = shape.substring(0, open).toLowerCase(Locale.ROOT);
        String body = shape.substring(open + 1, shape.length() - 1).trim();
        return new SvgBasicClip(box, name, name.equals("path") ? body : body.toLowerCase(Locale.ROOT));
    }

    Area resolve(Rectangle2D bounds, SvgStyle style) {
        if (bounds == null || bounds.isEmpty()) return new Area();
        double w = bounds.getWidth(), h = bounds.getHeight();
        Shape shape = switch (function) {
            case "" -> new Rectangle2D.Double(0, 0, w, h);
            case "circle", "ellipse" -> ellipse(w, h, style);
            case "inset", "xywh", "rect" -> rectangle(w, h, style);
            case "polygon", "path" -> path(w, h, style);
            default -> null;
        };
        if (shape == null) return null;
        Area result = new Area(shape);
        result.transform(AffineTransform.getTranslateInstance(bounds.getX(), bounds.getY()));
        return result;
    }

    private Shape ellipse(double w, double h, SvgStyle style) {
        SvgNumbers input = new SvgNumbers(body);
        String rx = input.component(), ry = input.component();
        boolean circle = function.equals("circle");
        String position = "center";
        if (rx.equals("at")) {
            position = ry + " " + input.component();
            rx = ry = "";
        } else if (circle && ry.equals("at")) {
            position = input.component() + " " + input.component();
            ry = "";
        } else if (!circle && !input.end() && input.component().equals("at")) {
            position = input.component() + " " + input.component();
        }
        if (!input.end() || circle && !ry.isEmpty() || !circle && rx.isEmpty() != ry.isEmpty()) return null;
        Origin center = Origin.position(style, new Rectangle2D.Double(0, 0, w, h), position);
        double x = center.x(), y = center.y();
        double dx = edge(x, w, rx);
        double dy = edge(y, h, circle ? rx : ry);
        if (circle) {
            double side = rx.equals("farthest-side") ? Math.max(dx, dy) : Math.min(dx, dy);
            dx = dy = radius(style, rx, Math.hypot(w, h) / Math.sqrt(2), side);
        } else {
            dx = radius(style, rx, w, dx);
            dy = radius(style, ry, h, dy);
        }
        if (!(dx >= 0 && dy >= 0)) return null;
        return new Ellipse2D.Double(x - dx, y - dy, 2 * dx, 2 * dy);
    }

    private static double edge(double center, double size, String value) {
        return "farthest-side".equals(value) ? Math.max(Math.abs(center), Math.abs(size - center))
                : Math.min(Math.abs(center), Math.abs(size - center));
    }

    private static double radius(SvgStyle style, String raw, double size, double edge) {
        return switch (raw) {
            case "", "closest-side", "farthest-side" -> edge;
            default -> style.length(raw, size, Double.NaN);
        };
    }

    private Shape path(double w, double h, SvgStyle style) {
        boolean commands = function.equals("path");
        String raw = body;
        int rule = Path2D.WIND_NON_ZERO;
        if (raw.startsWith("evenodd") || raw.startsWith("nonzero")) {
            rule = raw.startsWith("evenodd") ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO;
            raw = raw.substring(7).trim();
            if (!raw.startsWith(",")) return null;
            raw = raw.substring(1).trim();
        }
        if (commands) {
            if (raw.length() < 2 || (raw.charAt(0) != '\'' && raw.charAt(0) != '"')
                    || raw.charAt(0) != raw.charAt(raw.length() - 1)) return null;
            var parsed = SvgPath.parseDetailed(raw.substring(1, raw.length() - 1));
            if (parsed.path() == null || !SvgRenderer.allowPathSegments(parsed.segments())) return new Area();
            parsed.path().setWindingRule(rule);
            return parsed.path();
        }
        List<String> points = SvgNumbers.cssList(raw, 2048);
        if (points.isEmpty()) return null;
        if (!SvgRenderer.allowPathSegments(points.size())) return new Area();
        Path2D.Double path = new Path2D.Double(rule, points.size());
        for (int i = 0; i < points.size(); i++) {
            SvgNumbers token = new SvgNumbers(points.get(i));
            double x = style.length(token.component(), w, Double.NaN);
            double y = style.length(token.component(), h, Double.NaN);
            if (!token.end() || !Double.isFinite(x) || !Double.isFinite(y)) return null;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.closePath();
        return path;
    }

    private Shape rectangle(double w, double h, SvgStyle style) {
        SvgNumbers input = new SvgNumbers(body);
        List<String> sides = new ArrayList<>(4);
        while (!input.end()) {
            String token = input.component();
            if ("round".equals(token)) break;
            if (sides.size() == 4) return null;
            sides.add(token);
        }
        boolean inset = function.equals("inset");
        if (sides.isEmpty() || !inset && sides.size() != 4) return null;
        double x, y, width, height;
        if (function.equals("xywh")) {
            x = style.length(sides.get(0), w, Double.NaN);
            y = style.length(sides.get(1), h, Double.NaN);
            width = style.length(sides.get(2), w, Double.NaN);
            height = style.length(sides.get(3), h, Double.NaN);
        } else {
            double[] edge = new double[4];
            for (int i = 0; i < 4; i++) {
                String value = side(sides, i);
                double size = i % 2 == 0 ? h : w;
                edge[i] = !inset && "auto".equals(value) ? (i == 1 || i == 2 ? size : 0)
                        : style.length(value, size, Double.NaN);
            }
            x = edge[3];
            y = edge[0];
            width = (inset ? w - edge[1] : edge[1]) - x;
            height = (inset ? h - edge[2] : edge[2]) - y;
        }
        if (!Double.isFinite(x + y + width + height)) return null;
        if (width <= 0 || height <= 0) return new Area();
        if (input.end()) return new Rectangle2D.Double(x, y, width, height);

        List<String> horizontal = new ArrayList<>(4), vertical = new ArrayList<>(4);
        List<String> radii = horizontal;
        while (!input.end()) {
            String token = input.component();
            if ("/".equals(token)) {
                if (radii == vertical || horizontal.isEmpty()) return null;
                radii = vertical;
            } else {
                if (radii.size() == 4) return null;
                radii.add(token);
            }
        }
        if (radii.isEmpty()) return null;
        double[] rx = new double[4], ry = new double[4];
        for (int i = 0; i < 4; i++) {
            rx[i] = style.length(side(horizontal, i), w, Double.NaN);
            ry[i] = style.length(side(radii, i), h, Double.NaN);
            if (!(rx[i] >= 0 && ry[i] >= 0)) return null;
        }
        return rounded(x, y, width, height, rx, ry);
    }

    private static String side(List<String> sides, int i) {
        return sides.get(i < sides.size() ? i : sides.size() == 1 ? 0 : i % 2);
    }

    private static Shape rounded(double x, double y, double w, double h, double[] rx, double[] ry) {
        // 按 CSS 圆角规则等比缩小所有半径，避免同一条边上的两个角相交。
        double scale = Math.min(1, Math.min(w / Math.max(rx[0] + rx[1], rx[2] + rx[3]),
                h / Math.max(ry[0] + ry[3], ry[1] + ry[2])));
        Path2D.Double path = new Path2D.Double();
        double k = 1 - 4 * (Math.sqrt(2) - 1) / 3;
        for (int i = 0; i < 4; i++) {
            boolean left = i == 0 || i == 3, top = i <= 1;
            double cx = left ? x : x + w, cy = top ? y : y + h;
            double dx = (left ? scale : -scale) * rx[i], dy = (top ? scale : -scale) * ry[i];
            if (i == 0) path.moveTo(cx, cy + dy);
            if (i % 2 == 0) {
                if (i != 0) path.lineTo(cx, cy + dy);
                path.curveTo(cx, cy + k * dy, cx + k * dx, cy, cx + dx, cy);
            } else {
                path.lineTo(cx + dx, cy);
                path.curveTo(cx + k * dx, cy, cx, cy + k * dy, cx, cy + dy);
            }
        }
        path.closePath();
        return path;
    }
}
