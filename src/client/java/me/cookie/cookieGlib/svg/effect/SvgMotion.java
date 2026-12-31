package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.shape.SvgPathMeasure;
import me.cookie.cookieGlib.svg.shape.SvgPathMeasure.Sample;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static me.cookie.cookieGlib.svg.effect.SvgAnimation.attr;

/**
 * 独立于元素自身变换的 SMIL 运动轨道。先在父坐标系追加运动，再应用局部变换。
 * @see <a href="https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/core/svg/svg_animate_motion_element.cc">Chromium 运动动画</a>
 */
public final class SvgMotion {
    private final List<Track> tracks;
    private final boolean rotates;

    private SvgMotion(List<Track> tracks) {
        tracks.sort(Comparator.comparingDouble(t -> t.window.start()));
        this.tracks = List.copyOf(tracks);
        rotates = tracks.stream().anyMatch(t -> t.rotation != 0);
    }

    public boolean rotates() {
        return rotates;
    }

    public void apply(AffineTransform target, long time) {
        apply(target, time, null);
    }

    public void apply(AffineTransform target, long time, SvgStyle style) {
        // 最后一个生效的替换动画覆盖之前的运动，不能清除父元素的变换。
        int first = tracks.size() - 1;
        while (first > 0) {
            Track track = tracks.get(first);
            if (!track.additive && (style == null || style.includesAnimation(track.element))
                    && SvgAnimation.sample(track.window, time) != null) break;
            first--;
        }
        for (int i = first; i < tracks.size(); i++) {
            Track track = tracks.get(i);
            if (style != null && !style.includesAnimation(track.element)) continue;
            var state = SvgAnimation.sample(track.window, time);
            if (state == null) continue;
            Sample p = track.at(state.phase());
            if (p == null) continue;
            double x = p.x(), y = p.y();
            if (track.cumulative && state.iterations() > 0) {
                x += state.iterations() * track.end.x();
                y += state.iterations() * track.end.y();
            }
            if (!Double.isFinite(x + y)) continue;
            target.translate(x, y);
            if (track.rotation != 0) target.rotate(p.angle() + (track.rotation < 0 ? Math.PI : 0));
        }
    }

    public static Map<SvgNode, SvgMotion> compile(List<SvgNode> elements, Map<String, SvgNode> index) {
        Map<SvgNode, List<Track>> targets = new IdentityHashMap<>();
        Paths paths = new Paths();
        for (SvgNode element : elements) {
            SvgNode target = element.animationTarget(index);
            if (target == null || !movable(target.tag())) continue;
            Track track = parse(element, index, paths);
            if (track != null) targets.computeIfAbsent(target, ignored -> new ArrayList<>()).add(track);
        }
        Map<SvgNode, SvgMotion> result = new IdentityHashMap<>();
        targets.forEach((target, list) -> result.put(target, new SvgMotion(list)));
        return result;
    }

    private static boolean movable(String tag) {
        return switch (tag) {
            case "g", "a", "switch", "use", "image", "text", "path", "rect", "circle", "ellipse",
                    "line", "polyline", "polygon", "clippath", "svg" -> true;
            default -> false;
        };
    }

    private static SvgNode resolve(Map<String, SvgNode> index, String raw) {
        if (raw == null) return null;
        String href = raw.trim();
        return href.startsWith("#") ? index.get(href.substring(1)) : null;
    }

    private static Shape path(SvgNode element, Map<String, SvgNode> index) {
        for (SvgNode child : element.children()) {
            if (!"mpath".equals(child.tag())) continue;
            SvgNode target = resolve(index, child.href());
            if (target != null && "path".equals(target.tag())) return target.readPath();
        }
        String d = attr(element, "path");
        return d == null ? null : SvgPath.parse(d);
    }

    // 整份文档共享展开预算，引用同一条路径时复用弧长表和离散顶点。
    private static final class Paths {
        private int remaining = 32768;
        private final Map<Shape, SvgPathMeasure> distances = new IdentityHashMap<>();
        private final Map<Shape, double[][]> points = new IdentityHashMap<>();
        private final Map<Shape, double[]> discreteTimes = new IdentityHashMap<>();

        SvgPathMeasure measure(Shape path) {
            if (!distances.containsKey(path)) {
                distances.put(path, SvgPathMeasure.of(path, null, .001, count -> (remaining -= count) >= 0));
            }
            return distances.get(path);
        }

        double[][] vertices(Shape path) {
            if (points.containsKey(path)) return points.get(path);
            List<double[]> result = new ArrayList<>();
            double[] p = new double[6], start = null;
            for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next()) {
                if (--remaining < 0) return null;
                int type = it.currentSegment(p);
                int offset = type == PathIterator.SEG_CUBICTO ? 4 : type == PathIterator.SEG_QUADTO ? 2 : 0;
                if (type == PathIterator.SEG_MOVETO) start = new double[]{p[0], p[1]};
                result.add(type == PathIterator.SEG_CLOSE ? start : new double[]{p[offset], p[offset + 1]});
            }
            double[][] data = result.toArray(double[][]::new);
            points.put(path, data);
            return data;
        }
    }

    private record Track(SvgNode element, SvgAnimation.Window window, SvgPathMeasure path, double[][] points, double[] times,
                         double[] keys, SvgCssAnimation.Curve[] curves, boolean discrete, boolean endpoints,
                         boolean additive, boolean cumulative, int rotation, Sample end) {
        Sample at(double phase) {
            int i = SvgAnimation.segmentIndex(times, phase);
            if (path != null && keys == null) {
                if (curves != null) phase = curves[Math.min(i, curves.length - 1)].map(phase);
                return path.sample(phase * path.length(), false);
            }
            boolean last = i == times.length - 1;
            double t = 0;
            if (!last && !discrete) {
                t = Math.clamp((phase - times[i]) / (times[i + 1] - times[i]), 0, 1);
                if (curves != null) t = curves[i].map(t);
            }
            if (keys != null) {
                double distance = Math.clamp(last ? keys[i] : keys[i] + (keys[i + 1] - keys[i]) * t, 0, 1);
                if (path != null) return path.sample(distance * path.length(), false);
                // Blink 用全局进度同时选择坐标区间和插值系数，周期终点固定取最后一个坐标。
                if (phase == 1 || points.length == 1) return end;
                i = Math.min((int) (distance * (points.length - 1)), points.length - 2);
                last = false;
                t = distance;
            }
            if (last && endpoints) {
                i = 0;
                t = 1;
            } else if (last || discrete && !endpoints && keys == null) {
                return new Sample(points[i][0], points[i][1], 0);
            }
            double[] a = points[i], b = points[i + 1];
            double dx = b[0] - a[0], dy = b[1] - a[1];
            return new Sample(a[0] + t * dx, a[1] + t * dy, Math.atan2(dy, dx));
        }
    }

    private static Track parse(SvgNode element, Map<String, SvgNode> index, Paths paths) {
        var window = SvgAnimation.windowOf(element);
        if (window == null) return null;
        String mode = attr(element, "calcMode");
        boolean discrete = "discrete".equals(mode);
        boolean paced = mode == null || "paced".equals(mode);
        boolean spline = "spline".equals(mode);
        String rawKeys = element.attribute("keyPoints");
        String rawTimes = element.attribute("keyTimes");
        Shape shape = path(element, index);
        SvgPathMeasure measure = null;
        double[][] points = null;
        double[] keys = null;
        boolean endpoints = false;
        int count;
        Sample end;
        if (shape != null && (!discrete || rawKeys != null)) {
            measure = paths.measure(shape);
            if (measure == null) return null;
            count = 2;
            end = measure.sample(measure.length(), false);
        } else {
            if (shape != null) {
                points = paths.vertices(shape);
            } else {
                endpoints = element.attribute("values") == null;
                points = positions(element, endpoints);
            }
            if (points == null || points.length == 0) return null;
            count = points.length;
            double[] last = points[count - 1];
            end = new Sample(last[0], last[1], 0);
        }

        if (rawKeys != null) {
            keys = SvgAnimation.fractions(rawKeys, false);
            if (keys == null || keys.length < 2 || rawTimes == null) return null;
            if (measure == null && (paced || endpoints)) keys = null;
            else count = keys.length;
        }
        boolean explicit = rawTimes != null && (!paced || keys != null);
        double[] times;
        if (paced && points != null && points.length > 2) {
            times = distances(points);
        } else if (explicit) {
            times = SvgAnimation.fractions(rawTimes, true);
            if (times == null || times.length < 1) return null;
            if ((measure == null || keys != null) && times.length != count) return null;
            if (!discrete && times[times.length - 1] != 1) return null;
        } else if (shape != null && discrete) {
            // 多个 mpath 复用长路径时，顶点和等间隔时间表都只保留一份。
            int size = count;
            times = paths.discreteTimes.computeIfAbsent(shape, ignored -> SvgAnimation.evenTimes(size, true));
        } else {
            times = SvgAnimation.evenTimes(count, discrete);
        }
        SvgCssAnimation.Curve[] curves = null;
        if (spline) {
            curves = SvgAnimation.splines(attr(element, "keySplines"));
            if (curves == null || curves.length != times.length - 1) return null;
            if ((measure != null || endpoints) && !explicit) curves = null;
        }
        // 当前 Chromium 默认只为 auto 和 auto-reverse 应用切线旋转。
        String rotate = attr(element, "rotate");
        int rotation = "auto".equals(rotate) ? 1 : "auto-reverse".equals(rotate) ? -1 : 0;
        boolean by = endpoints && attr(element, "from") == null && attr(element, "to") == null;
        boolean toOnly = endpoints && !by && attr(element, "from") == null;
        return new Track(element, window, measure, points, times, keys, curves, discrete, endpoints,
                by || "sum".equals(attr(element, "additive")),
                !toOnly && "sum".equals(attr(element, "accumulate")), rotation, end);
    }

    private static double[][] positions(SvgNode element, boolean endpoints) {
        if (!endpoints) {
            var parts = SvgAnimation.segments(attr(element, "values"));
            double[][] points = new double[parts.size()][];
            for (int i = 0; i < points.length; i++) {
                points[i] = SvgNumbers.list(parts.get(i));
                if (points[i].length != 2) return null;
            }
            return points;
        }
        String from = attr(element, "from"), to = attr(element, "to");
        double[] start = from == null ? new double[2] : SvgNumbers.list(from);
        double[] end = SvgNumbers.list(to == null ? attr(element, "by") : to);
        if (start.length != 2 || end.length != 2) return null;
        if (to == null) {
            end[0] += start[0];
            end[1] += start[1];
        }
        return new double[][]{start, end};
    }

    private static double[] distances(double[][] points) {
        double[] times = new double[points.length];
        for (int i = 1; i < points.length; i++) {
            double[] a = points[i - 1], b = points[i];
            times[i] = times[i - 1] + Math.hypot(b[0] - a[0], b[1] - a[1]);
        }
        double total = times[times.length - 1];
        if (!(total > 0 && Double.isFinite(total))) return SvgAnimation.evenTimes(points.length, false);
        for (int i = 1; i < times.length; i++) times[i] /= total;
        return times;
    }
}
