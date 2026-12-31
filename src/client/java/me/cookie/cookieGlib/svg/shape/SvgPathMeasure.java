package me.cookie.cookieGlib.svg.shape;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** 路径文字和运动动画共用弧长表。按累计距离二分查找，子路径之间的跳转不计入路程。 */
public final class SvgPathMeasure {
    public record Sample(double x, double y, double angle) {}
    private record Segment(double x, double y, double dx, double dy, double start, double end) {}

    private final List<Segment> segments = new ArrayList<>();
    private double length;
    private Sample origin;

    private SvgPathMeasure() {}

    public static SvgPathMeasure of(Shape shape, AffineTransform transform, double tolerance, IntPredicate budget) {
        SvgPathMeasure result = new SvgPathMeasure();
        double[] point = new double[2];
        double x = 0, y = 0, startX = 0, startY = 0;
        for (PathIterator it = shape.getPathIterator(transform, tolerance); !it.isDone(); it.next()) {
            if (!budget.test(1)) return null;
            int type = it.currentSegment(point);
            if (type == PathIterator.SEG_MOVETO) {
                startX = x = point[0];
                startY = y = point[1];
                if (result.origin == null) result.origin = new Sample(x, y, 0);
                continue;
            }
            double nextX = type == PathIterator.SEG_CLOSE ? startX : point[0];
            double nextY = type == PathIterator.SEG_CLOSE ? startY : point[1];
            double dx = nextX - x, dy = nextY - y;
            double end = result.length + Math.hypot(dx, dy);
            if (end > result.length && Double.isFinite(end)) {
                result.segments.add(new Segment(x, y, dx, dy, result.length, end));
                result.length = end;
            }
            x = nextX;
            y = nextY;
        }
        return result.origin == null ? null : result;
    }

    public double length() {
        return length;
    }

    public Sample sample(double distance, boolean reverse) {
        if (!(distance >= 0 && distance <= length)) return null;
        if (segments.isEmpty()) return origin;
        if (reverse) distance = length - distance;
        int lo = 0, hi = segments.size() - 1;
        // 反向插值到拐点时，浮点往返会略超出终点。仍取到达拐点的那段切线。
        double boundary = distance - Math.ulp(distance) * 2;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (boundary > segments.get(mid).end) lo = mid + 1;
            else hi = mid;
        }
        Segment line = segments.get(lo);
        double t = Math.clamp((distance - line.start) / (line.end - line.start), 0.0, 1.0);
        return new Sample(line.x + t * line.dx, line.y + t * line.dy,
                Math.atan2(line.dy, line.dx) + (reverse ? Math.PI : 0));
    }
}
