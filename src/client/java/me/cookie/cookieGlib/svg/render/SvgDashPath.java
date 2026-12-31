package me.cookie.cookieGlib.svg.render;

import java.awt.BasicStroke;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** 在开放折线上移动的虚线段。圆角描边由各段带圆头的线条合并而成。 */
public final class SvgDashPath {
    // 跨越虚线周期边界时可能多出一段，另需给 svg_dash.fsh 的参数头留一个位置。
    private static final int MAX_SEGMENTS = 15;
    public static final int BUFFER_SIZE = (MAX_SEGMENTS + 2) * 16;

    private record Segment(double x, double y, double dx, double dy, double start, double length) {
        void write(ByteBuffer out, double from, double to) {
            double a = Math.max(0, (from - start) / length);
            double b = Math.min(1, (to - start) / length);
            if (b <= a) return;
            out.putFloat((float) (x + dx * a)).putFloat((float) (y + dy * a));
            out.putFloat((float) (x + dx * b)).putFloat((float) (y + dy * b));
        }
    }

    private final List<Segment> segments;
    private final double dash, period, offsetScale;
    private final float radius;

    private SvgDashPath(List<Segment> segments, double dash, double period, double offsetScale, float radius) {
        this.segments = segments;
        this.dash = dash;
        this.period = period;
        this.offsetScale = offsetScale;
        this.radius = radius;
    }

    static SvgDashPath compile(Shape shape, BasicStroke stroke, double pathScale, AffineTransform toPixels) {
        float[] pattern = stroke.getDashArray();
        if (pattern == null || pattern.length != 2 || pattern[0] <= 0 || pattern[1] <= 0
                || stroke.getEndCap() != BasicStroke.CAP_ROUND || stroke.getLineJoin() != BasicStroke.JOIN_ROUND) {
            return null;
        }
        double scale = toPixels.getScaleX();
        double period = ((double) pattern[0] + pattern[1]) * scale;
        List<Segment> segments = new ArrayList<>();
        double[] p = new double[6];
        var it = shape.getPathIterator(toPixels);
        if (it.isDone() || it.currentSegment(p) != PathIterator.SEG_MOVETO) return null;
        double x = p[0], y = p[1], distance = 0;
        it.next();
        for (; !it.isDone(); it.next()) {
            if (it.currentSegment(p) != PathIterator.SEG_LINETO || segments.size() == MAX_SEGMENTS) return null;
            double dx = p[0] - x, dy = p[1] - y;
            double length = Math.hypot(dx, dy);
            if (length > 0) segments.add(new Segment(x, y, dx, dy, distance, length));
            distance += length;
            x = p[0];
            y = p[1];
        }
        if (segments.isEmpty() || distance > period || !Double.isFinite(period)) return null;
        return new SvgDashPath(segments, pattern[0] * scale, period, pathScale * scale,
                (float) (stroke.getLineWidth() * scale / 2));
    }

    /** 按 std140 布局写入。第一个 vec4 存放线段数量和半径，其余各项存放裁剪后的两个端点坐标。 */
    public void write(ByteBuffer out, double offset) {
        double phase = offset * offsetScale % period;
        if (phase < 0) phase += period;
        out.position(16);
        for (Segment s : segments) {
            s.write(out, -phase, dash - phase);
            s.write(out, period - phase, period - phase + dash);
        }
        out.putFloat(0, out.position() / 16 - 1);
        out.putFloat(4, radius);
        out.rewind();
    }
}
