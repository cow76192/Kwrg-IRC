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
        double duration = -1, delay = 0, iterations = 1;
        Curve curve = EASE;
        Keyframes frames = null;
        boolean reverse = false, alternate = false, fillForwards = false, fillBackwards = false, paused = false;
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
                case "normal" -> { reverse = false; alternate = false; }
                case "reverse" -> { reverse = true; alternate = false; }
                case "alternate" -> { reverse = false; alternate = true; }
                case "alternate-reverse" -> { reverse = true; alternate = true; }
                case "none" -> { fillForwards = false; fillBackwards = false; }
                case "forwards" -> { fillForwards = true; fillBackwards = false; }
                case "backwards" -> { fillForwards = false; fillBackwards = true; }
                case "both" -> { fillForwards = true; fillBackwards = true; }
                case "running" -> paused = false;
                case "paused" -> paused = true;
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
        return new SvgCssAnimation(frames, duration, delay, iterations, curve,
                reverse, alternate, fillForwards, fillBackwards, paused, null);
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
        var track = frames.tracks.get("transform");
        if (raw == null || track == null || (track.firstKey() == 0 && track.lastKey() == 1)) return this;
        var ops = transforms(raw);
        if (ops.isEmpty()) return this;
        return new SvgCssAnimation(frames, duration, delay, iterations, easing,
                reverse, alternate, fillForwards, fillBackwards, paused, ops);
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
        double cycle = (elapsed - delay) / duration;
        if (cycle < 0.0) {
            return fillBackwards ? (reverse ? 1.0 : 0.0) : -1.0;
        }
        if (cycle >= iterations) {
            if (!fillForwards) return -1.0;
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
        if (!sampleTransform(target, progressAt(timeMs), base, null) && base != null) target.concatenate(base);
    }

    private boolean sampleTransform(AffineTransform target, double progress, AffineTransform base, String raw) {
        if (progress < 0.0) return false;
        var track = frames.tracks.get("transform");
        if (track == null) return false;
        var from = track.floorEntry(progress);
        var to = track.ceilingEntry(progress);
        if (from == null && to == null) return false;
        double t0 = from == null ? 0.0 : from.getKey();
        double t1 = to == null ? 1.0 : to.getKey();
        double span = t1 - t0;
        double fraction = span == 0 ? 0 : (progress - t0) / span;
        if (easing != null) fraction = easing.map(fraction);
        if (from != null && to != null) {
            return concatenateInterpolated(target, from.getValue(), to.getValue(), fraction);
        }

        // 只补齐缺失的端点。显式 none 仍然表示单位变换。
        List<Operation> underlying = baseTransform;
        if (underlying == null && raw != null) underlying = transforms(raw);
        List<Operation> key = from == null ? to.getValue() : from.getValue();
        double t = from == null ? fraction : 1.0 - fraction;
        if (underlying != null && !underlying.isEmpty()) {
            if (concatenateInterpolated(target, underlying, key, t)) return true;
        } else if (base == null || base.isIdentity()) {
            return concatenateInterpolated(target, IDENTITY_OPS, key, t);
        }
        return interpolateBaseMatrix(target, base, key, t);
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
        var from = track.floorEntry(progress);
        var to = track.ceilingEntry(progress);
        if (from == null && to == null) return fallback;
        double t0 = from == null ? 0.0 : from.getKey();
        double t1 = to == null ? 1.0 : to.getKey();
        double a = from == null ? fallback : scalarValue(from.getValue().getFirst(), viewportDiagonal);
        double b = to == null ? fallback : scalarValue(to.getValue().getFirst(), viewportDiagonal);
        if (!Double.isFinite(a) || !Double.isFinite(b)) return fallback;
        double span = t1 - t0;
        double fraction = span == 0 ? 0 : (progress - t0) / span;
        if (easing != null) fraction = easing.map(fraction);
        return a + (b - a) * fraction;
    }

    private static double scalarValue(Operation op, double viewportDiagonal) {
        return op.raw != null ? SvgNumbers.length(op.raw, viewportDiagonal, Double.NaN) : op.args[0];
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
        return maxStrokeWidth(100.0);
    }

    public double maxStrokeWidth(double viewportDiagonal) {
        var widths = frames.tracks.get("stroke-width");
        if (widths == null) return 0;
        double max = 0;
        for (List<Operation> ops : widths.values()) {
            double value = scalarValue(ops.getFirst(), viewportDiagonal);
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
        double progress = progressAt(timeMs);
        if (progress < 0.0) return base;

        for (var entry : frames.tracks.entrySet()) {
            String key = entry.getKey();
            // CSS 层叠规范：作者 !important 声明优先级高于 @keyframes 动画采样。
            if (style.isImportant(key)) continue;
            var track = entry.getValue();
            if ("transform".equals(key)) {
                var value = new AffineTransform();
                if (sampleTransform(value, progress, base, style.get("transform"))) base = value;
            } else if ("stroke-dashoffset".equals(key)) {
                String raw = style.get(key);
                String offset = SvgNumbers.dashOffset(b -> sampleScalar(track, progress,
                        SvgNumbers.length(raw, b, 0), b));
                if (offset != null) style.props().put(key, offset);
            } else {
                double fallback = defaultProperty(style, key, viewportDiagonal);
                style.props().put(key, Double.toString(sampleScalar(track, progress, fallback, viewportDiagonal)));
            }
        }
        return base;
    }

    private static double defaultProperty(SvgStyle style, String key, double viewportDiagonal) {
        return switch (key) {
            case "opacity", "fill-opacity", "stroke-opacity" -> style.opacity(key, 1.0f);
            case "stroke-width" -> SvgNumbers.length(style.get(key), viewportDiagonal, 1.0);
            default -> style.number(key, 0.0f);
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

    // SMIL 的 to 动画优先读取同类型的底层变换，保留角度和旋转中心。
    static double[] transformStart(String raw, String type, double[] end) {
        if (raw == null || "none".equalsIgnoreCase(raw)) return identityArgs(new Operation(type, end, null));
        List<Operation> ops = transforms(raw);
        if (!ops.isEmpty() && ops.getFirst().name.equals(type)) return ops.getFirst().args;
        // 矩阵形式的静态属性也可作为起点。不同类型的函数不能直接混用参数。
        AffineTransform matrix = ops.isEmpty() ? SvgTransform.parse(raw)
                : "matrix".equals(ops.getFirst().name) ? compose(ops) : null;
        if (matrix == null) return identityArgs(new Operation(type, end, null));
        return switch (type) {
            case "translate" -> new double[]{matrix.getTranslateX(), matrix.getTranslateY()};
            case "scale" -> new double[]{matrix.getScaleX(), matrix.getScaleY()};
            case "rotate" -> new double[]{Math.toDegrees(Math.atan2(matrix.getShearY(), matrix.getScaleX()))};
            case "skewX" -> new double[]{Math.toDegrees(Math.atan(matrix.getShearX()))};
            case "skewY" -> new double[]{Math.toDegrees(Math.atan(matrix.getShearY()))};
            default -> identityArgs(new Operation(type, end, null));
        };
    }

    // 变换函数不匹配或调用方只提供矩阵时，仍须从当前元素的局部变换过渡到指定关键帧。
    private static boolean interpolateBaseMatrix(AffineTransform target, AffineTransform base,
                                                 List<Operation> key, double t) {
        if (base == null) return false;
        AffineTransform end = compose(key);
        if (end == null) return false;
        if (t == 0 || t == 1 || base.getDeterminant() == 0 || end.getDeterminant() == 0) {
            target.concatenate(t < .5 ? base : end);
            return true;
        }
        // 先分离相对旋转，再插值剩余线性分量，避免半圈旋转在中点缩成一个点。
        double angle = Math.atan2(end.getShearY(), end.getScaleX()) - Math.atan2(base.getShearY(), base.getScaleX());
        angle = Math.IEEEremainder(angle, Math.TAU);
        target.translate(base.getTranslateX() + (end.getTranslateX() - base.getTranslateX()) * t,
                base.getTranslateY() + (end.getTranslateY() - base.getTranslateY()) * t);
        target.rotate(angle * t);
        AffineTransform aligned = AffineTransform.getRotateInstance(-angle);
        aligned.concatenate(end);
        aligned.setTransform(base.getScaleX() + (aligned.getScaleX() - base.getScaleX()) * t,
                base.getShearY() + (aligned.getShearY() - base.getShearY()) * t,
                base.getShearX() + (aligned.getShearX() - base.getShearX()) * t,
                base.getScaleY() + (aligned.getScaleY() - base.getScaleY()) * t, 0, 0);
        target.concatenate(aligned);
        return true;
    }

    private static boolean concatenateInterpolated(AffineTransform target, List<Operation> a, List<Operation> b, double t) {
        boolean aNone = isNone(a), bNone = isNone(b);
        if (aNone && bNone) return true;
        if (aNone) {
            for (Operation op : b) applyInterpolated(target, op.name, identityArgs(op), op.args, t);
            return true;
        }
        if (bNone) {
            for (Operation op : a) applyInterpolated(target, op.name, op.args, identityArgs(op), t);
            return true;
        }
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
                    case "opacity", "fill-opacity", "stroke-opacity" -> {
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

    private record Operation(String name, double[] args, String raw) {
    }

    /** 静态 CSS 变换和关键帧共用函数名、长度与角度单位的解析规则。 */
    public static AffineTransform parseTransform(String raw) {
        List<Operation> ops = transforms(raw);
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
        if ("none".equalsIgnoreCase(raw.trim())) return IDENTITY_OPS;
        List<Operation> ops = new ArrayList<>();
        Matcher matcher = FUNCTION.matcher(raw);
        int end = 0;
        while (matcher.find()) {
            end = matcher.end();
            String name = matcher.group(1);
            String body = matcher.group(2).trim();

            if (name.startsWith("translate")) {
                body = body.replace("px", "");
            } else if (name.equals("rotate") || name.startsWith("skew")) {
                body = normalizeAngleArgs(body);
            }

            double[] args = SvgNumbers.list(body);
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

    // 将 deg / rad / turn / grad 角度单位统一换算为度数，便于直接复用旋转和错切插值。
    private static String normalizeAngleArgs(String body) {
        String[] parts = body.split("(?=[\\s,])|(?<=[\\s,])");
        StringBuilder out = new StringBuilder(body.length());
        for (String part : parts) {
            String lower = part.toLowerCase(java.util.Locale.ROOT);
            double factor = 0.0;
            int cut = 0;
            if (lower.endsWith("deg")) { factor = 1.0; cut = 3; }
            else if (lower.endsWith("grad")) { factor = 0.9; cut = 4; }
            else if (lower.endsWith("rad")) { factor = 180.0 / Math.PI; cut = 3; }
            else if (lower.endsWith("turn")) { factor = 360.0; cut = 4; }
            if (cut > 0) {
                double val = scalar(part.substring(0, part.length() - cut));
                if (Double.isFinite(val)) {
                    out.append(val * factor);
                    continue;
                }
            }
            out.append(part);
        }
        return out.toString();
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
