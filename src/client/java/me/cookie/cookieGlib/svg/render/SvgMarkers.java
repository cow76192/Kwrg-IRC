package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import me.cookie.cookieGlib.svg.render.SvgRenderer.Viewport;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 从未展平的路径提取标记位置。软件和矢量管线共用顶点、方向和视口变换。 */
final class SvgMarkers {
    static final int MAX_NODES = 8192;

    private SvgMarkers() {}

    record Definition(SvgNode node, SvgStyle style, Viewport viewport, Rectangle2D clip,
                      AffineTransform mapping, Point2D ref, double scale, double angle, boolean reverse) {}

    interface Visitor {
        boolean draw(Definition marker, AffineTransform frame);
    }

    static boolean visit(SvgParser.Document document, SvgNode node, Shape shape, SvgStyle style, Viewport viewport,
                         AffineTransform world, long time, boolean animate, Visitor visitor) {
        switch (node.tag()) {
            case "path", "polygon", "polyline", "line" -> {}
            default -> { return true; }
        }
        String first = style.get("marker-start"), middle = style.get("marker-mid"), last = style.get("marker-end");
        double width = viewport.strokeWidth(style);
        if (style.nonScalingStroke()) {
            double x = Math.hypot(world.getScaleX(), world.getShearY());
            double y = Math.hypot(world.getShearX(), world.getScaleY());
            width /= Math.hypot(x, y) / Math.sqrt(2);
        }
        Definition start = resolve(document, first, viewport, width, time, animate);
        Definition mid = first != null && first.equals(middle) ? start : resolve(document, middle, viewport, width, time, animate);
        Definition end = first != null && first.equals(last) ? start : resolve(document, last, viewport, width, time, animate);
        if (start == null && mid == null && end == null) return true;
        List<Vertex> vertices = vertices(node.geometry(style), shape);
        if (vertices.isEmpty()) return true;
        if (vertices.size() > 1 && start != null && !place(start, vertices.getFirst(), true, visitor)) return false;
        if (mid != null) {
            for (int i = 1; i < vertices.size() - 1; i++) {
                if (!place(mid, vertices.get(i), false, visitor)) return false;
            }
        }
        return end == null || place(end, vertices.getLast(), false, visitor);
    }

    private static Definition resolve(SvgParser.Document document, String raw, Viewport parent,
                                      double strokeWidth, long time, boolean animate) {
        SvgNode node = SvgRenderer.resolve(document, raw);
        if (node == null || !"marker".equals(node.tag()) || !SvgRenderer.passesConditions(node)) return null;
        Map<String, SvgCssAnimation> animations = animate ? document.animations() : Map.of();
        SvgStyle inherited = node.parent() == null ? SvgStyle.root()
                : SvgStyle.definition(node.parent(), document.rules(), Map.of(), animations, time);
        SvgViewBox base = node.viewBox();
        SvgStyle style = SvgStyle.sampled(inherited, node, document.rules(), time, animate ? key -> switch (key) {
            case "markerWidth", "refX" -> parent.width();
            case "markerHeight", "refY" -> parent.height();
            default -> parent.lengthBasis(key);
        } : null).sampleCss(animations, time);
        double scale = "userSpaceOnUse".equals(value(node, style, "markerUnits")) ? 1 : strokeWidth;
        double w = style.length(value(node, style, "markerWidth"), parent.width(), 3);
        double h = style.length(value(node, style, "markerHeight"), parent.height(), 3);
        if (!(scale > 0 && w > 0 && h > 0) || !Double.isFinite(scale * w * h)) return null;
        SvgViewBox box = base;
        if (style.get("viewBox") != null || style.get("preserveAspectRatio") != null) {
            box = SvgViewBox.parse(value(node, style, "viewBox"), value(node, style, "preserveAspectRatio"));
        }
        if (box != null && (box.width() == 0 || box.height() == 0)) return null;
        AffineTransform mapping = box == null ? new AffineTransform() : box.transform(w, h);
        Viewport viewport = new Viewport(box == null ? w : box.width(), box == null ? h : box.height(),
                (float) (parent.scale() * scale * Math.min(mapping.getScaleX(), mapping.getScaleY())));
        // 参考点按标记定义处的 SVG 视口换算百分比，再经过标记自己的 viewBox 变换。
        double x = style.length(value(node, style, "refX"), parent.width(), 0);
        double y = style.length(value(node, style, "refY"), parent.height(), 0);
        Point2D ref = mapping.transform(new Point2D.Double(x, y), null);
        String orient = value(node, style, "orient");
        boolean reverse = "auto-start-reverse".equals(orient);
        double angle = Double.NaN;
        if (!reverse && !"auto".equals(orient)) {
            SvgNumbers cursor = new SvgNumbers(orient);
            double degrees = cursor.angle();
            angle = cursor.end() && Double.isFinite(degrees) ? Math.toRadians(degrees) : 0;
        }
        Rectangle2D clip = SvgRenderer.clipsViewport(style) ? new Rectangle2D.Double(0, 0, w, h) : null;
        return new Definition(node, style, viewport, clip, mapping, ref, scale, angle, reverse);
    }

    private static String value(SvgNode node, SvgStyle style, String key) {
        String raw = style.get(key, node.attribute(key));
        return raw == null ? "" : raw.trim();
    }

    private static boolean place(Definition marker, Vertex vertex, boolean first, Visitor visitor) {
        double angle = Double.isNaN(marker.angle) ? vertex.angle() : marker.angle;
        AffineTransform frame = AffineTransform.getTranslateInstance(vertex.x, vertex.y);
        frame.rotate(first && marker.reverse ? angle + Math.PI : angle);
        frame.scale(marker.scale, marker.scale);
        frame.translate(-marker.ref.getX(), -marker.ref.getY());
        return visitor.draw(marker, frame);
    }

    private static final class Vertex {
        final double x, y;
        double in = Double.NaN, out = Double.NaN;

        Vertex(double x, double y) {
            this.x = x;
            this.y = y;
        }

        double angle() {
            if (Double.isNaN(in)) return Double.isNaN(out) ? 0 : out;
            if (Double.isNaN(out)) return in;
            double turn = out - in;
            if (turn >= Math.PI) turn -= 2 * Math.PI;
            if (turn < -Math.PI) turn += 2 * Math.PI;
            return in + turn / 2;
        }
    }

    private static List<Vertex> vertices(SvgPath.Geometry geometry, Shape shape) {
        if (geometry.path() != null) shape = geometry.path();
        List<Vertex> result = new ArrayList<>();
        double[] p = new double[6];
        int start = 0, cubic = 0;
        boolean continuingArc = false, closed = false;
        PathIterator it = shape.getPathIterator(null);
        while (true) {
            var omitted = geometry.omittedVertex(result.size());
            int type;
            if (omitted != null) {
                type = omitted.type();
                p[0] = omitted.x();
                p[1] = omitted.y();
            } else {
                if (it.isDone()) break;
                type = it.currentSegment(p);
                it.next();
            }
            if (type == PathIterator.SEG_MOVETO) {
                start = result.size();
                Vertex move = new Vertex(p[0], p[1]);
                // 子路径只有一个移动指令时，末端沿上一个位置到此位置的方向。
                move.in = result.isEmpty() ? Math.atan2(move.y, move.x)
                        : Math.atan2(move.y - result.getLast().y, move.x - result.getLast().x);
                result.add(move);
                closed = false;
                continue;
            }
            Vertex first = result.get(start);
            Vertex previous = result.getLast();
            if (previous == first) first.in = Double.NaN;
            boolean close = type == PathIterator.SEG_CLOSE;
            if (close) {
                p[0] = first.x;
                p[1] = first.y;
            }
            int end = type == PathIterator.SEG_CUBICTO ? 4 : type == PathIterator.SEG_QUADTO ? 2 : 0;
            // 控制点与端点重合时沿曲线继续查找切线。零长直线按零角度处理。
            double fallback = close && previous != first && previous.x == first.x && previous.y == first.y
                    ? first.out : 0;
            if (!continuingArc && !closed) {
                previous.out = fallback;
                for (int i = 0; i <= end; i += 2) {
                    if (previous.x == p[i] && previous.y == p[i + 1]) continue;
                    previous.out = Math.atan2(p[i + 1] - previous.y, p[i] - previous.x);
                    break;
                }
            }
            continuingArc = type == PathIterator.SEG_CUBICTO && geometry.isArcInterior(cubic++);
            if (continuingArc) continue;
            Vertex next = new Vertex(p[end], p[end + 1]);
            next.in = fallback;
            for (int i = end - 2; i >= -2; i -= 2) {
                double x = i < 0 ? previous.x : p[i], y = i < 0 ? previous.y : p[i + 1];
                if (next.x == x && next.y == y) continue;
                next.in = Math.atan2(next.y - y, next.x - x);
                break;
            }
            result.add(next);
            if (close) {
                first.in = next.in;
                next.out = first.out;
            }
            closed = close;
        }
        return result;
    }
}
