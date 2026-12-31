package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.shape.SvgPathData;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;

import java.awt.Color;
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
 * 解析单个 CSS 动画简写，支持颜色、路径、数值和变换动画。
 */
public final class SvgCssAnimation {
    private static final Pattern FUNCTION = Pattern.compile("\\s*([a-zA-Z][a-zA-Z0-9]*)\\(");
    private static final Curve EASE = new Curve(.25, .1, .25, 1);
    private final Keyframes frames;
    private final double duration;
    private final double delay;
    private final double iterations;
    private final Curve easing;
    private final boolean reverse;
    private final boolean alternate;
    private final boolean fillForwards;
    private final boolean fillBackwards;
    private final boolean paused;
    private final List<Operation> baseTransform;

    private SvgCssAnimation(Keyframes frames, double duration, double delay, double iterations, Curve easing,
                            boolean reverse, boolean alternate, boolean fillForwards, boolean fillBackwards,
                            boolean paused, List<Operation> baseTransform) {
        this.frames = frames;
        this.duration = duration;
        this.delay = delay;
        this.iterations = iterations;
        this.easing = easing;
        this.reverse = reverse;
        this.alternate = alternate;
        this.fillForwards = fillForwards;
        this.fillBackwards = fillBackwards;
        this.paused = paused;
        this.baseTransform = baseTransform;
    }

    public static SvgCssAnimation parse(String shorthand, Map<String, Keyframes> definitions) {
        if (shorthand == null) return null;
        String[] parts = SvgAnimationList.parse(shorthand);
        if (parts == null) return null;
        Keyframes frames = definitions.get(parts[0]);
        double duration = time(parts[1]), delay = time(parts[3]);
        Curve curve = Curve.parse(parts[2]);
        double iterations = "infinite".equals(parts[4]) ? Double.POSITIVE_INFINITY : scalar(parts[4]);
        if (frames == null || frames.tracks.isEmpty() || !(duration >= 0) || !Double.isFinite(delay)
                || !(iterations >= 0) || curve == null) return null;
        return new SvgCssAnimation(frames, duration, delay, iterations, curve, parts[5].endsWith("reverse"),
                parts[5].startsWith("alternate"), "forwards".equals(parts[6]) || "both".equals(parts[6]),
                "backwards".equals(parts[6]) || "both".equals(parts[6]), "paused".equals(parts[7]), null);
    }

    private static double time(String token) {
        boolean ms = token.endsWith("ms");
        return scalar(token.substring(0, token.length() - (ms ? 2 : 1))) * (ms ? 1 : 1000);
    }

    private double eased(double start, double fraction) {
        return frames.easings.getOrDefault(start, easing).map(fraction);
    }

    private boolean overshoots() {
        return easing.overshoots() || frames.easings.values().stream().anyMatch(Curve::overshoots);
    }

    /** 过滤掉被元素 !important 声明锁定的动画轨道；若所有轨道均被屏蔽则返回 null。 */
    public SvgCssAnimation withoutImportant(SvgStyle style) {
        if (style == null || style.important().isEmpty()) return this;
        boolean blocked = false;
        for (String key : frames.tracks.keySet()) {
            if (style.isImportant(key)) {
                blocked = true;
                break;
            }
        }
        if (!blocked) return this;
        Keyframes filtered = new Keyframes();
        filtered.needsLayout = frames.needsLayout;
        filtered.easings.putAll(frames.easings);
        for (var entry : frames.tracks.entrySet()) {
            if (!style.isImportant(entry.getKey())) {
                filtered.tracks.put(entry.getKey(), entry.getValue());
            }
        }
        if (filtered.tracks.isEmpty()) return null;
        return new SvgCssAnimation(filtered, duration, delay, iterations, easing,
                reverse, alternate, fillForwards, fillBackwards, paused,
                filtered.tracks.containsKey("transform") ? baseTransform : null);
    }

    /** 仅在缺少变换端点时为当前图层预解析底层变换，避免改写其他元素共用的关键帧。 */
    public SvgCssAnimation withBaseTransform(String raw) {
        return withBaseTransform(raw, Double.NaN, Double.NaN, Double.NaN);
    }

    public SvgCssAnimation withBaseTransform(String raw, double width, double height, double em) {
        var track = frames.tracks.get("transform");
        if (raw == null || track == null || (track.firstKey() == 0 && track.lastKey() == 1)) return this;
        var ops = transforms(raw, width, height, em);
        if (ops.isEmpty()) return this;
        return new SvgCssAnimation(frames, duration, delay, iterations, easing,
                reverse, alternate, fillForwards, fillBackwards, paused, ops);
    }

    public boolean changesTransform() {
        return frames.tracks.containsKey("transform");
    }

    public boolean needsLayout() {
        return frames.needsLayout;
    }

    public boolean changesOpacity() {
        return frames.tracks.containsKey("opacity");
    }

    public boolean changesPaint() {
        return frames.tracks.keySet().stream().anyMatch(key -> !key.equals("transform") && !key.equals("opacity"));
    }

    public boolean changesStrokePaint() {
        return frames.tracks.containsKey("stroke");
    }

    /**
     * 判断 CSS 变换动画是否包含旋转、错切或矩阵变换，用于决定是否需要提高静态瓦片采样率。
     */
    public boolean rotates() {
        var track = frames.tracks.get("transform");
        if (track == null) return false;
        for (List<Operation> ops : track.values()) {
            for (Operation op : ops) {
                if (!"translate".equals(op.name) && !"scale".equals(op.name) && !"none".equals(op.name)) return true;
            }
        }
        return false;
    }

    /**
     * 计算考虑 direction、fill-mode 与 play-state 后的归一化进度；返回负数表示当前不在生效区间。
     */
    private double progressAt(long timeMs) {
        // 初始暂停时固定经过时间，仍按延迟、循环方向和填充模式计算所在帧。
        double elapsed = paused ? 0.0 : timeMs;
        if (elapsed < delay) {
            return fillBackwards ? (reverse ? 1.0 : 0.0) : -1.0;
        }
        if (iterations == 0) return fillForwards ? (reverse ? 1 : 0) : -1;
        double cycle = duration == 0 ? iterations : (elapsed - delay) / duration;
        if (cycle >= iterations) {
            if (!fillForwards) return -1.0;
            if (!Double.isFinite(iterations)) return reverse ? 0 : 1;
            double full = Math.floor(iterations);
            double frac = iterations - full;
            long idx = frac == 0.0 ? Math.max(0L, (long) full - 1L) : (long) full;
            double p = frac == 0.0 ? 1.0 : frac;
            boolean rev = reverse ^ (alternate && (idx & 1L) == 1L);
            return rev ? 1.0 - p : p;
        }
        long idx = (long) Math.floor(cycle);
        double p = cycle - idx;
        boolean rev = reverse ^ (alternate && (idx & 1L) == 1L);
        return rev ? 1.0 - p : p;
    }

    /**
     * 估算 CSS 变换动画在所有关键帧中的最大缩放倍率；存在超调缓动时返回 NaN 由调用方保守处理。
     */
    public double maxTransformScale(AffineTransform base) {
        if (frames.needsLayout) return Double.NaN;
        double best = SvgTransform.maxScale(base);
        var track = frames.tracks.get("transform");
        if (track == null) return best;
        if (overshoots()) return Double.NaN;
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
        if (!sampleTransform(target, progressAt(timeMs), base, null, 0, 0) && base != null) target.concatenate(base);
    }

    public AffineTransform transform(SvgStyle style, long timeMs, AffineTransform base, double width, double height) {
        if (!changesTransform() || style.isImportant("transform")) return base;
        AffineTransform value = new AffineTransform();
        return sampleTransform(value, progressAt(timeMs), base, style, width, height) ? value : base;
    }

    private static List<Operation> resolveTransform(List<Operation> ops, SvgStyle style, double width, double height) {
        if (ops.isEmpty() || ops.getFirst().raw == null) return ops;
        if (style == null) return List.of();
        String raw = style.resolveValue("transform", ops.getFirst().raw);
        return raw == null ? List.of() : transforms(raw, width, height, style.number("font-size", 16));
    }

    private boolean sampleTransform(AffineTransform target, double progress, AffineTransform base,
                                    SvgStyle style, double width, double height) {
        if (progress < 0.0) return false;
        var track = frames.tracks.get("transform");
        if (track == null) return false;
        var from = track.floorEntry(progress);
        var to = progress == 1 ? track.ceilingEntry(progress) : track.higherEntry(progress);
        if (from == null && to == null) return false;
        double t0 = from == null ? 0.0 : from.getKey();
        double t1 = to == null ? 1.0 : to.getKey();
        double span = t1 - t0;
        double fraction = span == 0 ? 0 : (progress - t0) / span;
        fraction = eased(t0, fraction);
        if (from != null && to != null) {
            var a = resolveTransform(from.getValue(), style, width, height);
            var b = resolveTransform(to.getValue(), style, width, height);
            if (a.isEmpty() || b.isEmpty()) return false;
            return concatenateInterpolated(target, a, b, fraction);
        }

        // 只补齐缺失的端点。显式 none 仍然表示单位变换。
        List<Operation> underlying = baseTransform;
        if (underlying == null && style != null && style.get("transform") != null) {
            underlying = transforms(style.get("transform"), width, height, style.number("font-size", 16));
        }
        List<Operation> key = resolveTransform(from == null ? to.getValue() : from.getValue(), style, width, height);
        if (key.isEmpty()) return false;
        double t = from == null ? fraction : 1.0 - fraction;
        if (underlying != null && !underlying.isEmpty()) {
            return concatenateInterpolated(target, underlying, key, t);
        } else if (base == null || base.isIdentity()) {
            return concatenateInterpolated(target, IDENTITY_OPS, key, t);
        }
        return interpolateMatrix(target, base, compose(key), t);
    }

    /**
     * 直接采样当前时刻的单个 CSS 数值属性，未处于活动区间时返回静态基础值。
     */
    public double numberAt(String property, long timeMs, double fallback) {
        return numberAt(property, timeMs, fallback, 100.0);
    }

    /**
     * 按当前视口归一化对角线采样单个 CSS 数值属性，支持百分比描边宽度与虚线偏移。
     */
    public double numberAt(String property, long timeMs, double fallback, double viewportDiagonal) {
        double progress = progressAt(timeMs);
        if (progress < 0.0) return fallback;

        var track = frames.tracks.get(property);
        if (track == null) return fallback;

        return sampleScalar(track, progress, fallback, viewportDiagonal);
    }

    private double sampleScalar(NavigableMap<Double, List<Operation>> track, double progress,
                                double fallback, double viewportDiagonal) {
        return sampleScalar(track, progress, fallback, viewportDiagonal, null);
    }

    private double sampleScalar(NavigableMap<Double, List<Operation>> track, double progress,
                                double fallback, double basis, SvgStyle style) {
        var from = track.floorEntry(progress);
        var to = progress == 1 ? track.ceilingEntry(progress) : track.higherEntry(progress);
        if (from == null && to == null) return fallback;
        double t0 = from == null ? 0.0 : from.getKey();
        double t1 = to == null ? 1.0 : to.getKey();
        double a = from == null ? fallback : scalarValue(from.getValue().getFirst(), basis, style);
        double b = to == null ? fallback : scalarValue(to.getValue().getFirst(), basis, style);
        if (!Double.isFinite(a) || !Double.isFinite(b)) return fallback;
        double span = t1 - t0;
        double fraction = span == 0 ? 0 : (progress - t0) / span;
        fraction = eased(t0, fraction);
        return a + (b - a) * fraction;
    }

    private static double scalarValue(Operation op, double basis, SvgStyle style) {
        if (op.raw == null) return op.args[0];
        if (style == null) return SvgNumbers.length(op.raw, basis, Double.NaN);
        String raw = style.resolveValue(op.name, op.raw);
        return "font-size".equals(op.name) ? SvgNumbers.length(raw, basis, Double.NaN, basis)
                : style.length(raw, basis, Double.NaN);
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
        if (overshoots()) return false;
        return frames.tracks.containsKey(property) && frames.tracks.keySet().stream()
                .allMatch(key -> key.equals(property) || key.equals("transform") || key.equals("opacity"));
    }

    public double maxStrokeWidth() {
        return maxStrokeWidth(100.0);
    }

    public double maxStrokeWidth(double viewportDiagonal) {
        var widths = frames.tracks.get("stroke-width");
        if (widths == null) return 0;
        double max = 0;
        for (List<Operation> ops : widths.values()) {
            double value = scalarValue(ops.getFirst(), viewportDiagonal, null);
            if (Double.isFinite(value) && value > max) max = value;
        }
        return max;
    }

    /**
     * 各属性独立采样，避免仅设置透明度的关键帧打断位移动画。
     */
    public AffineTransform apply(SvgStyle style, long timeMs, AffineTransform base) {
        return apply(style, timeMs, base, 100.0);
    }

    /**
     * 按当前视口归一化对角线采样 CSS 动画，确保百分比描边属性随视口变化。
     */
    public AffineTransform apply(SvgStyle style, long timeMs, AffineTransform base, double viewportDiagonal) {
        applyProperties(style, timeMs, viewportDiagonal, viewportDiagonal);
        return transform(style, timeMs, base, viewportDiagonal, viewportDiagonal);
    }

    /** 先采样几何属性，再用当帧的包围盒解析变换原点和位移百分比。 */
    public void applyProperties(SvgStyle style, long timeMs, double width, double height) {
        double progress = progressAt(timeMs);
        if (progress < 0.0) return;
        double diagonal = Math.hypot(width, height) / Math.sqrt(2);
        if (frames.tracks.containsKey("font-size") && !style.isImportant("font-size")) {
            double size = sampleScalar(frames.tracks.get("font-size"), progress, style.number("font-size", 16),
                    style.parentFontSize(), style);
            style.setSample("font-size", Double.toString(Math.max(0, size)));
        }

        // 先求 color，其他颜色轨道的 currentColor 才能使用同一帧的值。
        if (frames.tracks.containsKey("color") && !style.isImportant("color")) {
            sampleProperty(style, "color", frames.tracks.get("color"), progress);
        }
        for (var entry : frames.tracks.entrySet()) {
            String key = entry.getKey();
            // CSS 层叠规范：作者 !important 声明优先级高于 @keyframes 动画采样。
            if (style.isImportant(key) || "color".equals(key) || "transform".equals(key) || "font-size".equals(key)) continue;
            var track = entry.getValue();
            if ("d".equals(key) || SvgStyle.colorProperty(key)) {
                sampleProperty(style, key, track, progress);
            } else if ("stroke-dashoffset".equals(key)) {
                String raw = style.get(key);
                String offset = SvgNumbers.dashOffset(b -> sampleScalar(track, progress,
                        style.length(raw, b, 0), b, style));
                if (offset != null) style.setSample(key, offset);
            } else {
                double basis = switch (key) {
                    case "x", "cx", "width", "rx" -> width;
                    case "y", "cy", "height", "ry" -> height;
                    case "opacity", "fill-opacity", "stroke-opacity", "stop-opacity", "flood-opacity" -> 1;
                    default -> diagonal;
                };
                double fallback = defaultProperty(style, key, basis);
                style.setSample(key, Double.toString(sampleScalar(track, progress, fallback, basis, style)));
            }
        }
    }

    private void sampleProperty(SvgStyle style, String key, NavigableMap<Double, List<Operation>> track, double progress) {
        var from = track.floorEntry(progress);
        var to = progress == 1 ? track.ceilingEntry(progress) : track.higherEntry(progress);
        double start = from == null ? 0 : from.getKey();
        double end = to == null ? 1 : to.getKey();
        double t = end == start ? 0 : (progress - start) / (end - start);
        t = eased(start, t);
        if ("d".equals(key)) {
            SvgPathData base = style.animationPath();
            if (base == null) return;
            SvgPathData first = from == null ? base : from.getValue().getFirst().path(style);
            SvgPathData last = to == null ? base : to.getValue().getFirst().path(style);
            if (first != null && last != null) style.applyPath(first.interpolate(last, t));
            return;
        }
        String base = style.get(key, "stroke".equals(key) ? "none" : "black");
        String first = from == null ? base : style.resolveValue(key, from.getValue().getFirst().raw);
        String last = to == null ? base : style.resolveValue(key, to.getValue().getFirst().raw);
        if (first == null || last == null) return;
        String current = style.get("color", "black");
        if ("currentcolor".equalsIgnoreCase(first)) first = current;
        if ("currentcolor".equalsIgnoreCase(last)) last = current;
        // none 和画笔引用没有颜色通道，按离散属性切换。
        Color result = t == 0 || t == 1 ? null : SvgStyle.interpolateColor(first, last, t);
        style.setSample(key, result == null ? (t < .5 ? first : last) : SvgStyle.rgba(result));
    }

    private static double defaultProperty(SvgStyle style, String key, double viewportDiagonal) {
        return switch (key) {
            case "opacity", "fill-opacity", "stroke-opacity", "stop-opacity", "flood-opacity" -> style.opacity(key, 1.0f);
            case "stroke-width" -> style.length(style.get(key), viewportDiagonal, 1.0);
            default -> style.length(style.animationBase(key), viewportDiagonal, 0);
        };
    }

    private static final List<Operation> IDENTITY_OPS = List.of(new Operation("none", new double[0], null));

    private static boolean isNone(List<Operation> ops) {
        return ops.size() == 1 && "none".equals(ops.getFirst().name);
    }

    private static double[] identityArgs(Operation op) {
        return switch (op.name) {
            case "scale" -> new double[]{1.0, 1.0};
            case "rotate" -> op.args.length == 3 ? new double[]{0.0, op.args[1], op.args[2]} : new double[]{0.0};
            case "matrix" -> new double[]{1.0, 0.0, 0.0, 1.0, 0.0, 0.0};
            default -> new double[op.args.length];
        };
    }

    // SMIL 只取底层变换列表中同类型的首项，其他类型（包括矩阵）按零值开始。
    static double[] transformStart(String raw, String type, double[] end) {
        if (raw != null && !"none".equalsIgnoreCase(raw)) {
            List<Operation> ops = transforms(raw);
            if (!ops.isEmpty() && ops.getFirst().name.equals(type)) return ops.getFirst().args;
        }
        return new double[end.length];
    }

    /** 将线性部分拆为旋转、错切、缩放，避免直接插值矩阵时半圈旋转在中点塌缩。 */
    private record Components(double rotation, double shear, double sx, double sy) {
        static Components of(AffineTransform matrix) {
            double a = matrix.getScaleX(), b = matrix.getShearY();
            double c = matrix.getShearX(), d = matrix.getScaleY();
            double sx = Math.hypot(a, b);
            double det = matrix.getDeterminant();
            if (det < 0 && a < d) sx = -sx;
            return new Components(Math.atan2(b / sx, a / sx), (a * c + b * d) / det, sx, det / sx);
        }
    }

    private static boolean interpolateMatrix(AffineTransform target, AffineTransform from, AffineTransform to, double t) {
        if (from == null || to == null) return false;
        if (t == 0 || t == 1 || from.getDeterminant() == 0 || to.getDeterminant() == 0) {
            target.concatenate(t < .5 ? from : to);
            return true;
        }
        Components a = Components.of(from), b = Components.of(to);
        target.translate(from.getTranslateX() + (to.getTranslateX() - from.getTranslateX()) * t,
                from.getTranslateY() + (to.getTranslateY() - from.getTranslateY()) * t);
        target.rotate(a.rotation + Math.IEEEremainder(b.rotation - a.rotation, Math.TAU) * t);
        target.shear(a.shear + (b.shear - a.shear) * t, 0);
        target.scale(a.sx + (b.sx - a.sx) * t, a.sy + (b.sy - a.sy) * t);
        return true;
    }

    private static boolean concatenateInterpolated(AffineTransform target, List<Operation> a, List<Operation> b, double t) {
        int n = isNone(a) ? 0 : a.size();
        int m = isNone(b) ? 0 : b.size();
        // 匹配的前缀按原函数插值。仅从第一对不兼容的函数开始合并后缀矩阵。
        for (int i = 0; i < Math.max(n, m); i++) {
            Operation left = i < n ? a.get(i) : b.get(i);
            Operation right = i < m ? b.get(i) : left;
            if (!left.name.equals(right.name) || left.args.length != right.args.length) {
                return interpolateMatrix(target, compose(a.subList(i, n)), compose(b.subList(i, m)), t);
            }
            double[] start = i < n ? left.args : identityArgs(left);
            double[] end = i < m ? right.args : identityArgs(right);
            if ("matrix".equals(left.name)) {
                interpolateMatrix(target, new AffineTransform(start), new AffineTransform(end), t);
            } else {
                applyInterpolated(target, left.name, start, end, t);
            }
        }
        return true;
    }

    private static void applyOperation(AffineTransform target, String name, double[] v) {
        if ("none".equals(name)) return;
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
            case "skew" -> target.shear(Math.tan(Math.toRadians(v0)), Math.tan(Math.toRadians(v1)));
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
        private boolean needsLayout;
        private final Map<String, NavigableMap<Double, List<Operation>>> tracks = new HashMap<>();
        private final Map<Double, Curve> easings = new HashMap<>();

        public void add(String selectors, Map<String, String> declarations) {
            Map<String, List<Operation>> values = new HashMap<>();
            Curve timing = Curve.parse(declarations.get("animation-timing-function"));
            declarations.forEach((key, raw) -> {
                if (SvgStyle.colorProperty(key)) {
                    values.put(key, List.of(new Operation(key, null, raw)));
                    return;
                }
                if (switch (key) {
                    case "d", "x", "y", "width", "height", "cx", "cy", "r", "rx", "ry",
                         "font-size", "letter-spacing", "word-spacing" -> true;
                    case "transform", "stroke-width", "stroke-dashoffset", "opacity", "fill-opacity",
                         "stroke-opacity", "stop-opacity", "flood-opacity" -> raw.contains("var(")
                            || raw.contains("em") || key.equals("transform") && raw.contains("%");
                    default -> false;
                }) {
                    needsLayout = true;
                    values.put(key, List.of(new Operation(key, null, raw)));
                    return;
                }
                switch (key) {
                    case "transform" -> {
                        List<Operation> ops = transforms(raw);
                        if (!ops.isEmpty()) values.put(key, ops);
                    }
                    case "opacity", "fill-opacity", "stroke-opacity", "stop-opacity", "flood-opacity" -> {
                        double value = SvgNumbers.length(raw, 1, Double.NaN);
                        if (Double.isFinite(value)) values.put(key, List.of(new Operation(key, new double[]{value}, null)));
                    }
                    case "stroke-width", "stroke-dashoffset" -> {
                        if (raw.indexOf('%') >= 0) {
                            // 百分比描边长度依赖渲染时视口归一化对角线，先校验语法合法性再延后求值。
                            if (Double.isFinite(SvgNumbers.length(raw, 100.0, Double.NaN))) {
                                values.put(key, List.of(new Operation(key, null, raw)));
                            }
                        } else {
                            double value = SvgNumbers.length(raw, Double.NaN, Double.NaN);
                            if (Double.isFinite(value)) values.put(key, List.of(new Operation(key, new double[]{value}, null)));
                        }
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
                    if (timing != null) easings.put(offset, timing);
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

    private record Operation(String name, double[] args, String raw, SvgPathData data) {
        Operation(String name, double[] args, String raw) {
            this(name, args, raw, "d".equals(name) ? SvgPathData.css(raw) : null);
        }

        SvgPathData path(SvgStyle style) {
            return data != null ? data : SvgPathData.css(style.resolveValue("d", raw));
        }
    }

    /** 静态 CSS 变换和关键帧共用函数名、长度与角度单位的解析规则。 */
    public static AffineTransform parseTransform(String raw) {
        List<Operation> ops = transforms(raw);
        return ops.isEmpty() ? null : compose(ops);
    }

    public static AffineTransform parseTransform(String raw, double width, double height, double em) {
        List<Operation> ops = transforms(raw, width, height, em);
        return ops.isEmpty() ? null : compose(ops);
    }

    private static AffineTransform compose(List<Operation> ops) {
        AffineTransform result = new AffineTransform();
        for (Operation op : ops) applyOperation(result, op.name, op.args);
        double[] matrix = new double[6];
        result.getMatrix(matrix);
        for (double value : matrix) {
            if (!Double.isFinite(value)) return null;
        }
        return result;
    }

    private static List<Operation> transforms(String raw) {
        return transforms(raw, Double.NaN, Double.NaN, Double.NaN);
    }

    private static List<Operation> transforms(String raw, double width, double height, double em) {
        if ("none".equalsIgnoreCase(raw.trim())) return IDENTITY_OPS;
        List<Operation> ops = new ArrayList<>();
        Matcher matcher = FUNCTION.matcher(raw);
        int end = 0;
        while (matcher.region(end, raw.length()).lookingAt()) {
            int open = matcher.end();
            end = open;
            int depth = 1;
            while (end < raw.length() && depth > 0) {
                char c = raw.charAt(end++);
                if (c == '(') depth++;
                else if (c == ')') depth--;
            }
            if (depth != 0) return List.of();
            String name = matcher.group(1);
            String body = raw.substring(open, end - 1).trim();
            if ("rotateZ".equalsIgnoreCase(name)) name = "rotate";

            double[] args;
            if (name.startsWith("translate") && Double.isFinite(width)) {
                args = SvgNumbers.lengths(body, name.equals("translateY") ? height : width, height, em);
            } else if (name.startsWith("scale") && body.contains("%")) {
                args = SvgNumbers.lengths(body, 1, Double.NaN);
            } else {
                if (name.startsWith("translate")) body = body.replace("px", "");
                args = SvgNumbers.list(body, name.equals("rotate") || name.startsWith("skew"));
            }
            if ("translate3d".equals(name) && args.length == 3 && args[2] == 0
                    || "scale3d".equals(name) && args.length == 3 && args[2] == 1) {
                name = name.substring(0, name.length() - 2);
                args = new double[]{args[0], args[1]};
            }
            if (args.length == 1) {
                switch (name) {
                    case "translate", "translateX" -> { args = new double[]{args[0], 0}; name = "translate"; }
                    case "translateY" -> { args = new double[]{0, args[0]}; name = "translate"; }
                    case "scale" -> args = new double[]{args[0], args[0]};
                    case "scaleX" -> { args = new double[]{args[0], 1}; name = "scale"; }
                    case "scaleY" -> { args = new double[]{1, args[0]}; name = "scale"; }
                }
            }

            if (SvgTransform.build(name, args) == null) return List.of();
            ops.add(new Operation(name, args, null));
        }
        return raw.substring(end).isBlank() ? List.copyOf(ops) : List.of();
    }

    record Curve(double x1, double y1, double x2, double y2, int steps, int advance, int jumps) {
        Curve(double x1, double y1, double x2, double y2) {
            this(x1, y1, x2, y2, 0, 0, 0);
        }

        static Curve parse(String token) {
            if (token == null) return null;
            return switch (token) {
                case "linear" -> new Curve(0, 0, 1, 1);
                case "ease" -> EASE;
                case "ease-in" -> new Curve(.42, 0, 1, 1);
                case "ease-out" -> new Curve(0, 0, .58, 1);
                case "ease-in-out" -> new Curve(.42, 0, .58, 1);
                case "step-start" -> new Curve(0, 0, 1, 1, 1, 1, 1);
                case "step-end" -> new Curve(0, 0, 1, 1, 1, 0, 1);
                default -> function(token);
            };
        }

        private static Curve function(String token) {
            if (!token.endsWith(")")) return null;
            if (token.startsWith("cubic-bezier(")) {
                double[] args = SvgNumbers.list(token.substring(13, token.length() - 1));
                if (args.length != 4 || args[0] < 0 || args[0] > 1 || args[2] < 0 || args[2] > 1) return null;
                return new Curve(args[0], args[1], args[2], args[3]);
            }
            if (!token.startsWith("steps(")) return null;
            String[] args = token.substring(6, token.length() - 1).split(",", 3);
            double count = scalar(args[0].trim());
            if (!(count > 0 && count < Integer.MAX_VALUE && count == Math.rint(count)) || args.length > 2) return null;
            int n = (int) count;
            return switch (args.length == 2 ? args[1].trim() : "end") {
                case "start", "jump-start" -> new Curve(0, 0, 1, 1, n, 1, n);
                case "end", "jump-end" -> new Curve(0, 0, 1, 1, n, 0, n);
                case "jump-none" -> n > 1 ? new Curve(0, 0, 1, 1, n, 0, n - 1) : null;
                case "jump-both" -> new Curve(0, 0, 1, 1, n, 1, n + 1);
                default -> null;
            };
        }

        boolean overshoots() {
            return y1 < 0 || y1 > 1 || y2 < 0 || y2 > 1;
        }

        double map(double progress) {
            if (steps > 0) return Math.clamp((Math.floor(progress * steps) + advance) / jumps, 0, 1);
            if (progress <= 0 || progress >= 1 || x1 == y1 && x2 == y2) return progress;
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
