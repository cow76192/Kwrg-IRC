package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;

import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析单个 CSS 动画简写，支持数值属性和函数列表匹配的变换动画。
 */
public final class SvgCssAnimation {
    private static final Pattern TOKEN = Pattern.compile("cubic-bezier\\([^)]*\\)|\\S+");
    private static final Pattern FUNCTION = Pattern.compile("\\G\\s*([a-zA-Z]+)\\(([^()]*)\\)");
    private static final Curve EASE = new Curve(.25, .1, .25, 1);
    private final Keyframes frames;
    private final double duration;
    private final double delay;
    private final double iterations;
    private final Curve easing;

    private SvgCssAnimation(Keyframes frames, double duration, double delay, double iterations, Curve easing) {
        this.frames = frames;
        this.duration = duration;
        this.delay = delay;
        this.iterations = iterations;
        this.easing = easing;
    }

    public static SvgCssAnimation parse(String shorthand, Map<String, Keyframes> definitions) {
        if (shorthand == null) return null;
        double duration = -1, delay = 0, iterations = 1;
        Curve curve = EASE;
        Keyframes frames = null;
        Matcher tokens = TOKEN.matcher(shorthand);
        while (tokens.find()) {
            String token = tokens.group();
            switch (token) {
                case "linear" -> curve = null;
                case "ease" -> curve = EASE;
                case "ease-in" -> curve = new Curve(.42, 0, 1, 1);
                case "ease-out" -> curve = new Curve(0, 0, .58, 1);
                case "ease-in-out" -> curve = new Curve(.42, 0, .58, 1);
                case "infinite" -> iterations = Double.POSITIVE_INFINITY;
                default -> {
                    if (token.startsWith("cubic-bezier(") && token.endsWith(")")) {
                        double[] args = SvgNumbers.list(token.substring(13, token.length() - 1));
                        if (args.length != 4 || args[0] < 0 || args[0] > 1 || args[2] < 0 || args[2] > 1) return null;
                        curve = new Curve(args[0], args[1], args[2], args[3]);
                    } else if (definitions.containsKey(token)) {
                        frames = definitions.get(token);
                    } else if (token.endsWith("s")) {
                        boolean ms = token.endsWith("ms");
                        double time = scalar(token.substring(0, token.length() - (ms ? 2 : 1))) * (ms ? 1 : 1000);
                        if (!Double.isFinite(time)) return null;
                        if (duration < 0) duration = time;
                        else delay = time;
                    } else {
                        iterations = scalar(token);
                        if (!(iterations > 0)) return null;
                    }
                }
            }
        }
        if (frames == null || !(duration > 0)) return null;
        return new SvgCssAnimation(frames, duration, delay, iterations, curve);
    }

    public boolean changesTransform() {
        return frames.tracks.containsKey("transform");
    }

    public boolean changesOpacity() {
        return frames.tracks.containsKey("opacity");
    }

    public boolean changesPaint() {
        return frames.tracks.keySet().stream().anyMatch(key -> !key.equals("transform") && !key.equals("opacity"));
    }

    /**
     * 判断 CSS 变换动画是否包含旋转、错切或矩阵变换，用于决定是否需要提高静态瓦片采样率。
     */
    public boolean rotates() {
        var track = frames.tracks.get("transform");
        if (track == null) return false;
        for (List<Operation> ops : track.values()) {
            for (Operation op : ops) {
                if (!"translate".equals(op.name) && !"scale".equals(op.name)) return true;
            }
        }
        return false;
    }

    /**
     * 估算 CSS 变换动画在所有关键帧中的最大缩放倍率；存在超调缓动时返回 NaN 由调用方保守处理。
     */
    public double maxTransformScale(AffineTransform base) {
        double best = SvgTransform.maxScale(base);
        var track = frames.tracks.get("transform");
        if (track == null) return best;
        if (easing != null && (easing.y1 < 0 || easing.y1 > 1 || easing.y2 < 0 || easing.y2 > 1)) return Double.NaN;
        AffineTransform scratch = new AffineTransform();
        for (List<Operation> ops : track.values()) {
            scratch.setToIdentity();
            for (Operation op : ops) applyOperation(scratch, op.name, op.args);
            double scale = SvgTransform.maxScale(scratch);
            if (!Double.isFinite(scale)) return Double.NaN;
            best = Math.max(best, scale);
        }
        return best;
    }

    /**
     * 直接将当前时刻的 CSS 变换右乘到目标矩阵，避免在每帧构造临时样式和矩阵对象。
     */
    public void applyTransform(AffineTransform target, long timeMs, AffineTransform base) {
        double cycle = (timeMs - delay) / duration;
        if (!(cycle >= 0 && cycle < iterations)) {
            if (base != null) target.concatenate(base);
            return;
        }
        var track = frames.tracks.get("transform");
        if (track == null) {
            if (base != null) target.concatenate(base);
            return;
        }
        double progress = cycle - Math.floor(cycle);
        var from = track.floorEntry(progress);
        var to = track.ceilingEntry(progress);
        if (from == null || to == null) {
            if (base != null) target.concatenate(base);
            return;
        }
        double span = to.getKey() - from.getKey();
        double fraction = span == 0 ? 0 : (progress - from.getKey()) / span;
        if (easing != null) fraction = easing.map(fraction);
        if (!concatenateInterpolated(target, from.getValue(), to.getValue(), fraction) && base != null) {
            target.concatenate(base);
        }
    }

    /**
     * 直接采样当前时刻的单个 CSS 数值属性，未处于活动区间时返回静态基础值。
     */
    public double numberAt(String property, long timeMs, double fallback) {
        double cycle = (timeMs - delay) / duration;
        if (!(cycle >= 0 && cycle < iterations)) return fallback;

        var track = frames.tracks.get(property);
        if (track == null) return fallback;

        double progress = cycle - Math.floor(cycle);
        var from = track.floorEntry(progress);
        var to = track.ceilingEntry(progress);
        if (from == null || to == null) return fallback;

        double span = to.getKey() - from.getKey();
        double fraction = span == 0 ? 0 : (progress - from.getKey()) / span;
        if (easing != null) fraction = easing.map(fraction);

        double a = from.getValue().getFirst().args[0];
        double b = to.getValue().getFirst().args[0];
        return a + (b - a) * fraction;
    }

    /**
     * 直接采样当前时刻的 CSS 透明度，未处于活动区间时返回静态基础值。
     */
    public float opacityAt(long timeMs, float fallback) {
        return (float) Math.clamp(numberAt("opacity", timeMs, fallback), 0.0, 1.0);
    }

    /**
     * 仅当所有插值结果都在采样范围内时才缓存描边。
     */
    public boolean onlyPaintChange(String property) {
        if (easing != null && (easing.y1 < 0 || easing.y1 > 1 || easing.y2 < 0 || easing.y2 > 1)) return false;
        return frames.tracks.containsKey(property) && frames.tracks.keySet().stream()
                .allMatch(key -> key.equals(property) || key.equals("transform") || key.equals("opacity"));
    }

    public double maxStrokeWidth() {
        var widths = frames.tracks.get("stroke-width");
        return widths == null ? 0 : widths.values().stream().mapToDouble(ops -> ops.getFirst().args[0]).max().orElse(0);
    }

    /**
     * 各属性独立采样，避免仅设置透明度的关键帧打断位移动画。
     */
    public AffineTransform apply(SvgStyle style, long timeMs, AffineTransform base) {
        double cycle = (timeMs - delay) / duration;
        if (!(cycle >= 0 && cycle < iterations)) return base;

        double progress = cycle - Math.floor(cycle);
        for (var entry : frames.tracks.entrySet()) {
            var track = entry.getValue();
            var from = track.floorEntry(progress);
            var to = track.ceilingEntry(progress);
            if (from == null || to == null) continue;

            double span = to.getKey() - from.getKey();
            double fraction = span == 0 ? 0 : (progress - from.getKey()) / span;
            if (easing != null) fraction = easing.map(fraction);

            List<Operation> a = from.getValue(), b = to.getValue();
            if ("transform".equals(entry.getKey())) {
                AffineTransform value = interpolate(a, b, fraction);
                if (value != null) base = value;
            } else {
                double x = a.getFirst().args[0], y = b.getFirst().args[0];
                style.props().put(entry.getKey(), Double.toString(x + (y - x) * fraction));
            }
        }
        return base;
    }

    private static AffineTransform interpolate(List<Operation> a, List<Operation> b, double t) {
        AffineTransform result = new AffineTransform();
        return concatenateInterpolated(result, a, b, t) ? result : null;
    }

    private static boolean concatenateInterpolated(AffineTransform target, List<Operation> a, List<Operation> b, double t) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Operation left = a.get(i), right = b.get(i);
            if (!left.name.equals(right.name) || left.args.length != right.args.length) return false;
        }
        for (int i = 0; i < a.size(); i++) {
            Operation left = a.get(i), right = b.get(i);
            applyInterpolated(target, left.name, left.args, right.args, t);
        }
        return true;
    }

    private static void applyOperation(AffineTransform target, String name, double[] v) {
        applyInterpolated(target, name, v, v, 0);
    }

    private static void applyInterpolated(AffineTransform target, String name, double[] a, double[] b, double t) {
        int n = a.length;
        double v0 = a[0] + (b[0] - a[0]) * t;
        double v1 = n > 1 ? a[1] + (b[1] - a[1]) * t : 0;
        double v2 = n > 2 ? a[2] + (b[2] - a[2]) * t : 0;
        switch (name) {
            case "translate" -> target.translate(v0, n == 2 ? v1 : 0);
            case "scale" -> target.scale(v0, n == 2 ? v1 : v0);
            case "rotate" -> target.rotate(Math.toRadians(v0), n == 3 ? v1 : 0, n == 3 ? v2 : 0);
            case "skewX" -> target.shear(Math.tan(Math.toRadians(v0)), 0);
            case "skewY" -> target.shear(0, Math.tan(Math.toRadians(v0)));
            case "matrix" -> {
                double[] m = new double[6];
                for (int k = 0; k < 6; k++) m[k] = a[k] + (b[k] - a[k]) * t;
                target.concatenate(new AffineTransform(m));
            }
        }
    }

    public static final class Keyframes {
        private final Map<String, NavigableMap<Double, List<Operation>>> tracks = new HashMap<>();

        public void add(String selectors, Map<String, String> declarations) {
            Map<String, List<Operation>> values = new HashMap<>();
            declarations.forEach((key, raw) -> {
                switch (key) {
                    case "transform" -> {
                        List<Operation> ops = transforms(raw);
                        if (!ops.isEmpty()) values.put(key, ops);
                    }
                    case "opacity", "fill-opacity", "stroke-opacity", "stroke-width", "stroke-dashoffset" -> {
                        double value = SvgNumbers.length(raw, 1, Double.NaN);
                        if (Double.isFinite(value)) values.put(key, List.of(new Operation(key, new double[]{value})));
                    }
                }
            });

            for (String token : selectors.split(",")) {
                String selector = token.trim();
                double offset = switch (selector) {
                    case "from" -> 0;
                    case "to" -> 1;
                    default ->
                            selector.endsWith("%") ? scalar(selector.substring(0, selector.length() - 1)) / 100 : Double.NaN;
                };
                if (offset >= 0 && offset <= 1) {
                    values.forEach((key, value) -> tracks.computeIfAbsent(key, ignored -> new TreeMap<>()).put(offset, value));
                }
            }
        }
    }

    private static double scalar(String text) {
        SvgNumbers cursor = new SvgNumbers(text);
        double value = cursor.number();
        return cursor.end() ? value : Double.NaN;
    }

    private record Operation(String name, double[] args) {
    }

    private static List<Operation> transforms(String raw) {
        List<Operation> ops = new ArrayList<>();
        Matcher matcher = FUNCTION.matcher(raw);
        int end = 0;
        while (matcher.find()) {
            end = matcher.end();
            String name = matcher.group(1);
            String body = matcher.group(2);

            if (name.startsWith("translate")) body = body.replace("px", "");
            if (name.equals("rotate") || name.startsWith("skew")) body = body.replace("deg", "");

            double[] args = SvgNumbers.list(body);
            if (args.length == 1 && ("translateX".equals(name) || "translateY".equals(name))) {
                args = "translateX".equals(name) ? new double[]{args[0], 0} : new double[]{0, args[0]};
                name = "translate";
            }

            if (SvgTransform.build(name, args) == null) return List.of();
            ops.add(new Operation(name, args));
        }
        return raw.substring(end).isBlank() ? List.copyOf(ops) : List.of();
    }

    private record Curve(double x1, double y1, double x2, double y2) {
        double map(double progress) {
            if (progress <= 0 || progress >= 1) return progress;
            double lo = 0, hi = 1;
            // CSS 缓动曲线的横坐标表示时间进度。
            for (int i = 0; i < 20; i++) {
                double t = (lo + hi) * .5;
                if (coordinate(t, x1, x2) < progress) lo = t;
                else hi = t;
            }
            return coordinate((lo + hi) * .5, y1, y2);
        }

        private static double coordinate(double t, double first, double second) {
            double s = 1 - t;
            return 3 * s * s * t * first + 3 * s * t * t * second + t * t * t;
        }
    }
}
