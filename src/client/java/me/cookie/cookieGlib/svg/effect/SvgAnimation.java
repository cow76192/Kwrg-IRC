package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

public final class SvgAnimation {
    private static final double EPSILON = 1.0e-9;
    private static final double MIDDLE = 0.5;

    private SvgAnimation() {
    }

    public static boolean animated(SvgNode node) {
        try {
            for (SvgNode child : children(node)) {
                if (isAnimation(tag(child))) return true;
            }
        } catch (RuntimeException error) {
            return false;
        }
        return false;
    }

    public static Map<String, String> overrides(SvgNode node, long timeMs) {
        return overrides(node, timeMs, key -> Double.NaN);
    }

    public static Map<String, String> overrides(SvgNode node, long timeMs, ToDoubleFunction<String> lengthBasis) {
        return overrides(node, timeMs, lengthBasis, null);
    }

    private record Active(SvgNode element, String kind, Window window, Sample sample) {
    }

    public static Map<String, String> overrides(SvgNode node, long timeMs, ToDoubleFunction<String> lengthBasis,
                                                 SvgStyle baseStyle) {
        Map<String, String> result = new LinkedHashMap<>();
        List<SvgNode> kids;
        try {
            kids = children(node);
        } catch (RuntimeException error) {
            return result;
        }
        Active first = null;
        List<Active> active = null;
        boolean unsorted = false;
        double lastStart = Double.NEGATIVE_INFINITY;
        for (SvgNode child : kids) {
            try {
                String kind = tag(child);
                if (!isAnimation(kind)) continue;
                Window window = windowOf(child);
                if (window == null) continue;
                Sample sample = sample(window, timeMs);
                if (sample == null) continue;
                Active item = new Active(child, kind, window, sample);
                if (first == null) {
                    first = item;
                    lastStart = window.start();
                } else {
                    if (active == null) {
                        active = new ArrayList<>(4);
                        active.add(first);
                    }
                    if (window.start() < lastStart) unsorted = true;
                    lastStart = window.start();
                    active.add(item);
                }
            } catch (RuntimeException error) {
                continue;
            }
        }
        if (first == null) return result;
        if (active == null) {
            try {
                apply(node, first, result, lengthBasis, baseStyle);
            } catch (RuntimeException ignored) {
            }
            return result;
        }
        if (unsorted) {
            // SMIL 动画叠层优先级：较晚开始者优先，开始时间相同时沿用文档顺序（稳定排序）。
            active.sort((a, b) -> Double.compare(a.window().start(), b.window().start()));
        }
        for (Active item : active) {
            try {
                apply(node, item, result, lengthBasis, baseStyle);
            } catch (RuntimeException error) {
                continue;
            }
        }
        return result;
    }

    private static void apply(SvgNode node, Active active, Map<String, String> result,
                              ToDoubleFunction<String> lengthBasis, SvgStyle baseStyle) {
        SvgNode element = active.element();
        String kind = active.kind();
        Sample sample = active.sample();
        boolean transform = kind.equalsIgnoreCase("animateTransform");
        String target = attr(element, "attributeName");
        String name = transform && !"gradientTransform".equals(target) ? "transform" : target;
        if (name == null) return;
        boolean discrete = isDiscrete(element);
        String value;
        if (kind.equals("set")) {
            value = attr(element, "to");
        } else if (transform) {
            String base = result.get(name);
            if (base == null) base = baseStyle == null ? attr(node, name) : baseStyle.get(name);
            value = transformValue(attr(element, "type"), transformAt(element, sample, discrete, base));
            if (value != null && additiveTransform(element) && base != null && !"none".equalsIgnoreCase(base)) {
                value = base + " " + value;
            }
        } else {
            double percent = lengthBasis.applyAsDouble(name);
            String previous = result.get(name);
            String base = previous == null ? defaultBase(node, name, percent, baseStyle) : previous;
            if ("stroke-dashoffset".equals(name)) {
                value = SvgNumbers.dashOffset(b -> {
                    Basis basis = new Basis(b, baseStyle, false);
                    return basis.scalar(animatedValue(element, name, sample, discrete, basis, base));
                });
            } else {
                Basis basis = new Basis(percent, baseStyle, "font-size".equals(name));
                value = animatedValue(element, name, sample, discrete, basis, base);
            }
        }
        if (value != null) result.put(name, value);
    }

    private static String animatedValue(SvgNode element, String name, Sample sample, boolean discrete,
                                        Basis basis, String base) {
        String value = animateAt(element, name, sample.phase(), discrete, basis, base);
        if (sample.iterations() > 0 && isCumulative(element)) {
            value = accumulateValue(element, name, value, sample.iterations(), basis);
        }
        double offset = additiveOffset(element, base, basis);
        if (offset != 0.0 && Double.isFinite(offset)) {
            double sum = offset + basis.scalar(value);
            if (Double.isFinite(sum)) return Double.toString(sum);
        }
        return value;
    }

    // SMIL 规范：accumulate="sum" 在重复周期之间叠加，但对仅指定 to 的动画不生效。
    private static boolean isCumulative(SvgNode element) {
        if (!"sum".equalsIgnoreCase(attr(element, "accumulate"))) return false;
        if (!segments(attr(element, "values")).isEmpty()) return true;
        if (attr(element, "to") != null) return attr(element, "from") != null;
        return attr(element, "by") != null;
    }

    private static String accumulateValue(SvgNode element, String name, String value, long iterations, Basis basis) {
        if (value == null || iterations <= 0) return value;
        String step = cycleStep(element, name, basis);
        return step == null ? value : addValue(name, value, step, basis, iterations);
    }

    private static String cycleStep(SvgNode element, String name, Basis basis) {
        List<String> values = segments(attr(element, "values"));
        if (!values.isEmpty()) return values.getLast();
        String from = attr(element, "from");
        String to = attr(element, "to");
        if (to != null) return from == null ? null : to;
        String by = attr(element, "by");
        if (by == null) return null;
        // 独立 by 动画（无 from）每轮仅累加 by 增量；from+by 等价于 from 到 from+by，每轮累加单周期终值。
        return from == null ? by : addValue(name, from, by, basis, 1L);
    }

    /** 将单次或多次周期增量叠加到当前采样值，覆盖标量/长度、滤镜向量与颜色通道。 */
    private static String addValue(String name, String current, String step, Basis basis, long count) {
        if (current == null || step == null || count <= 0) return current;
        boolean blur = "stdDeviation".equals(name);
        if (blur || "values".equals(name)) {
            double[] a = SvgNumbers.list(current), b = SvgNumbers.list(step);
            if (blur && a.length == 1) a = new double[]{a[0], a[0]};
            if (blur && b.length == 1) b = new double[]{b[0], b[0]};
            if (a.length == b.length && a.length == (blur ? 2 : 20)) {
                double[] sum = new double[a.length];
                for (int i = 0; i < a.length; i++) {
                    double v = a[i] + b[i] * count;
                    if (!Double.isFinite(v)) return current;
                    sum[i] = v;
                }
                return vectorText(sum, sum.length);
            }
        }
        if (Double.isFinite(basis.percent())) {
            double a = basis.scalar(current);
            double b = basis.scalar(step);
            if (Double.isFinite(a) && Double.isFinite(b)) {
                double sum = a + b * count;
                if (Double.isFinite(sum)) return Double.toString(sum);
            }
        }
        Double start = parseNumber(current);
        Double delta = parseNumber(step);
        if (start != null && delta != null) {
            double sum = start + delta * count;
            if (Double.isFinite(sum)) return format(sum);
        }
        int[] baseColor = color(current);
        int[] stepColor = color(step);
        if (baseColor != null && stepColor != null) {
            return formatColor(new int[]{
                    clampByte(baseColor[0] + stepColor[0] * (double) count),
                    clampByte(baseColor[1] + stepColor[1] * (double) count),
                    clampByte(baseColor[2] + stepColor[2] * (double) count),
                    clampByte(baseColor[3] + stepColor[3] * (double) count)
            });
        }
        return current;
    }

    private static boolean additiveTransform(SvgNode element) {
        String from = attr(element, "from");
        String values = attr(element, "values");
        String to = attr(element, "to");
        String by = attr(element, "by");
        // 仅指定 by（无 from/to/values）按 SMIL 规范隐式叠加在底层变换之上。
        if (from == null && values == null && to == null && by != null) {
            return true;
        }
        // 只有 to 时，起点已经包含底层变换，不能再把它叠加一次。
        return "sum".equalsIgnoreCase(attr(element, "additive"))
                && (from != null || values != null || to == null);
    }

    // 仅有 to 或 by 时采样起点已包含底层值，只有显式的 from 或 values 需要额外叠加。
    private static double additiveOffset(SvgNode element, String base, Basis basis) {
        if (base == null || !"sum".equalsIgnoreCase(attr(element, "additive"))
                || (attr(element, "from") == null && attr(element, "values") == null)) return 0.0;
        return basis.scalar(base);
    }

    // 软件采样与编译轨道统一在插值前换算长度。字号动画的百分比和 em 都以父字号为基准。
    private record Basis(double percent, SvgStyle style, boolean fontSize) {
        double length(String raw, double fallback) {
            if (fontSize) return SvgNumbers.length(raw, percent, fallback, percent);
            return style == null ? SvgNumbers.length(raw, percent, fallback) : style.length(raw, percent, fallback);
        }

        double scalar(String raw) {
            if (Double.isFinite(percent)) return length(raw, Double.NaN);
            Double val = parseNumber(raw);
            return val == null ? Double.NaN : val;
        }
    }

    private static String animateAt(SvgNode element, String name, double phase, boolean discrete, Basis basis, String underlying) {
        List<String> values = segments(attr(element, "values"));
        if (!values.isEmpty()) {
            List<Double> times = keyTimes(attr(element, "keyTimes"), values.size(), discrete);
            int index = segmentIndex(times, phase);
            if (discrete || index >= values.size() - 1) return values.get(index);
            double span = times.get(index + 1) - times.get(index);
            double fraction = span <= EPSILON ? 1.0 : Math.clamp((phase - times.get(index)) / span, 0.0, 1.0);
            return interpolate(name, values.get(index), values.get(index + 1), fraction, basis);
        }
        String from = attr(element, "from");
        String to = attr(element, "to");
        if (to != null) {
            String base = from == null ? underlying : from;
            if (base == null) return to;
            if (discrete) {
                double change = keyTimes(attr(element, "keyTimes"), 2, true).get(1);
                return phase + EPSILON < change ? base : to;
            }
            return interpolate(name, base, to, phase, basis);
        }
        String by = attr(element, "by");
        if (by != null) {
            String baseRaw = from == null ? underlying : from;
            double fraction;
            if (discrete) {
                double change = keyTimes(attr(element, "keyTimes"), 2, true).get(1);
                fraction = phase + EPSILON < change ? 0.0 : 1.0;
            } else {
                fraction = Math.clamp(phase, 0.0, 1.0);
            }
            if (Double.isFinite(basis.percent())) {
                double base = basis.length(baseRaw, 0);
                double delta = basis.length(by, 0);
                return Double.toString(base + delta * fraction);
            }
            Double start = parseNumber(baseRaw);
            Double delta = parseNumber(by);
            if (start != null && delta != null) {
                return format(start + delta * fraction);
            }
            return discrete ? (fraction == 0.0 ? baseRaw : additive(baseRaw, by))
                    : interpolate(name, baseRaw, additive(baseRaw, by), fraction, basis);
        }
        return from;
    }

    // 软件采样与编译轨道共用动画起点。几何属性可能仅存在于原始节点上。
    private static String defaultBase(SvgNode node, String target, double basis, SvgStyle baseStyle) {
        if (baseStyle != null) {
            String computed = baseStyle.get(target);
            if ("currentcolor".equalsIgnoreCase(computed)) computed = baseStyle.get("color");
            if (computed != null) return computed;
        }
        String existing = attr(node, target);
        if (existing != null) return existing;
        if (node != null && "lineargradient".equals(node.tag()) && "x2".equals(target)) return "100%";
        if (node != null && "radialgradient".equals(node.tag())) {
            if ("fx".equals(target) || "fy".equals(target)) {
                String center = attr(node, "fx".equals(target) ? "cx" : "cy");
                return center == null ? "50%" : center;
            }
            if ("cx".equals(target) || "cy".equals(target) || "r".equals(target)) return "50%";
        }
        if ("opacity".equals(target) || "fill-opacity".equals(target)
                || "stroke-opacity".equals(target) || "stop-opacity".equals(target) || "flood-opacity".equals(target)) {
            return "1";
        }
        if ("stop-color".equals(target) || "flood-color".equals(target)) return "black";
        if (node != null && "fedropshadow".equals(node.tag())
                && ("dx".equals(target) || "dy".equals(target) || "stdDeviation".equals(target))) return "2";
        if ("stdDeviation".equals(target)) return "0";
        if (Double.isFinite(basis)) return "0";
        return null;
    }

    private static double[] transformAt(SvgNode element, Sample sample, boolean discrete, String base) {
        double phase = sample.phase();
        String type = attr(element, "type");
        if (type == null) type = "translate";
        List<String> values = segments(attr(element, "values"));
        if (!values.isEmpty()) {
            List<Double> times = keyTimes(attr(element, "keyTimes"), values.size(), discrete);
            int index = segmentIndex(times, phase);
            double[] current = normalizeTransformArgs(type, components(values.get(index)));
            if (!discrete && index < values.size() - 1) {
                double[] next = normalizeTransformArgs(type, components(values.get(index + 1)));
                if (current != null && next != null && current.length == next.length) {
                    double span = times.get(index + 1) - times.get(index);
                    double fraction = span <= EPSILON ? 1.0 : Math.clamp((phase - times.get(index)) / span, 0.0, 1.0);
                    current = blend(current, next, fraction);
                }
            }
            if (current != null && sample.iterations() > 0 && isCumulative(element)) {
                double[] end = normalizeTransformArgs(type, components(values.getLast()));
                return accumulateVector(current, end, sample.iterations());
            }
            return current;
        }
        double[][] endpoints = transformEndpoints(element, type, base);
        if (endpoints == null) return normalizeTransformArgs(type, components(attr(element, "from")));
        double[] start = endpoints[0], end = endpoints[1];
        double[] current;
        if (start == null || end == null || start.length != end.length) {
            current = phase < MIDDLE ? start : end;
        } else if (discrete) {
            double change = keyTimes(attr(element, "keyTimes"), 2, true).get(1);
            current = phase + EPSILON < change ? start : end;
        } else {
            current = blend(start, end, phase);
        }
        if (current != null && sample.iterations() > 0 && isCumulative(element)) {
            return accumulateVector(current, transformStep(element, endpoints), sample.iterations());
        }
        return current;
    }

    /** 计算 animateTransform 单周期累积步长；独立 by 动画仅累加自身增量。 */
    private static double[] transformStep(SvgNode element, double[][] points) {
        if (!isCumulative(element) || points == null || points.length == 0) return null;
        double[] end = points[points.length - 1];
        if (end == null) return null;
        boolean byOnly = segments(attr(element, "values")).isEmpty()
                && attr(element, "from") == null
                && attr(element, "to") == null
                && attr(element, "by") != null;
        if (byOnly && points.length >= 2 && points[0] != null && points[0].length == end.length) {
            double[] delta = new double[end.length];
            for (int i = 0; i < end.length; i++) delta[i] = end[i] - points[0][i];
            return delta;
        }
        return end.clone();
    }

    private static double[] accumulateVector(double[] current, double[] step, long iterations) {
        if (current == null || step == null || iterations <= 0 || current.length != step.length) return current;
        double[] result = new double[current.length];
        for (int i = 0; i < current.length; i++) {
            double v = current[i] + step[i] * iterations;
            if (!Double.isFinite(v)) return null;
            result[i] = v;
        }
        return result;
    }

    /** 统一解析 animateTransform 的 from/to/by 起止参数，供软件采样与 GPU 预编译轨道共用。 */
    private static double[][] transformEndpoints(SvgNode element, String type, String base) {
        String from = attr(element, "from");
        String to = attr(element, "to");
        if (to != null) {
            double[] end = normalizeTransformArgs(type, components(to));
            return new double[][]{transformStart(type, from, base, end), end};
        }
        String by = attr(element, "by");
        if (by == null) return null;
        double[] delta = normalizeTransformArgs(type, components(by));
        if (delta == null) return null;
        if (from != null) {
            double[] start = normalizeTransformArgs(type, components(from));
            if (start == null || start.length != delta.length) return null;
            double[] end = new double[start.length];
            for (int i = 0; i < start.length; i++) end[i] = start[i] + delta[i];
            return new double[][]{start, end};
        }
        // 独立 by 动画从对应变换的单位值出发，由 additiveTransform 叠加到底层变换之上。
        return switch (type) {
            case "scale" -> delta.length == 2
                    ? new double[][]{{1.0, 1.0}, {1.0 + delta[0], 1.0 + delta[1]}} : null;
            case "rotate" -> delta.length == 3
                    ? new double[][]{{0.0, delta[1], delta[2]}, delta}
                    : delta.length == 1 ? new double[][]{{0.0}, delta} : null;
            case "translate", "skewX", "skewY" -> new double[][]{new double[delta.length], delta};
            default -> null;
        };
    }

    private static double[] transformStart(String type, String from, String base, double[] end) {
        double[] start = from == null && end != null ? SvgCssAnimation.transformStart(base, type, end) : components(from);
        return normalizeTransformArgs(type, start);
    }

    // 补齐平移、缩放和旋转中心的缺省参数，保证不同写法的端点可以逐项插值。
    private static double[] normalizeTransformArgs(String type, double[] values) {
        if (values == null || values.length != 1) return values;
        return switch (type) {
            case "translate" -> new double[]{values[0], 0.0};
            case "scale" -> new double[]{values[0], values[0]};
            case "rotate" -> new double[]{values[0], 0.0, 0.0};
            default -> values;
        };
    }

    private static String transformValue(String type, double[] vector) {
        if (vector == null || vector.length == 0) return null;
        String kind = type == null ? "translate" : type;
        return switch (kind) {
            case "translate" -> "translate(" + vectorText(vector, 2) + ")";
            case "scale" -> "scale(" + vectorText(vector, 2) + ")";
            case "rotate" -> "rotate(" + (vector.length >= 3 ? vectorText(vector, 3) : format(vector[0])) + ")";
            case "matrix" -> vector.length >= 6 ? "matrix(" + vectorText(vector, 6) + ")" : null;
            case "skewX" -> "skewX(" + format(vector[0]) + ")";
            case "skewY" -> "skewY(" + format(vector[0]) + ")";
            default -> null;
        };
    }

    private static String vectorText(double[] vector, int limit) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < limit && i < vector.length; i++) {
            if (i > 0) text.append(' ');
            text.append(format(vector[i]));
        }
        return text.toString();
    }

    private static String interpolate(String name, String first, String second, double phase, Basis basis) {
        double fraction = Math.clamp(phase, 0.0, 1.0);
        // 双轴模糊和颜色矩阵按分量插值，单个模糊半径同时作用于两轴。
        boolean blur = "stdDeviation".equals(name);
        if (blur || "values".equals(name)) {
            double[] a = SvgNumbers.list(first), b = SvgNumbers.list(second);
            if (blur && a.length == 1) a = new double[]{a[0], a[0]};
            if (blur && b.length == 1) b = new double[]{b[0], b[0]};
            if (a.length == b.length && a.length == (blur ? 2 : 20)) {
                return vectorText(blend(a, b, fraction), a.length);
            }
        }
        // 先把百分比和绝对单位换算到同一视口，再插值，避免在中点直接跳到终值。
        if (Double.isFinite(basis.percent())) {
            double a = basis.scalar(first);
            double b = basis.scalar(second);
            if (Double.isFinite(a) && Double.isFinite(b)) return Double.toString(a + (b - a) * fraction);
        }
        Double start = parseNumber(first);
        Double end = parseNumber(second);
        if (start != null && end != null) return format(start + (end - start) * fraction);
        int[] startColor = color(first);
        int[] endColor = color(second);
        if (startColor != null && endColor != null) return formatColor(mix(startColor, endColor, fraction));
        return fraction < MIDDLE ? first : second;
    }

    private static String additive(String base, String delta) {
        if (base == null) return delta;
        Double start = parseNumber(base);
        Double shift = parseNumber(delta);
        if (start != null && shift != null) return format(start + shift);
        int[] baseColor = color(base);
        int[] deltaColor = color(delta);
        if (baseColor != null && deltaColor != null) {
            return formatColor(new int[]{clampByte(baseColor[0] + deltaColor[0]), clampByte(baseColor[1] + deltaColor[1]),
                    clampByte(baseColor[2] + deltaColor[2]), clampByte(baseColor[3] + deltaColor[3])});
        }
        if (baseColor != null && shift != null) {
            return formatColor(new int[]{clampByte(baseColor[0] + shift), clampByte(baseColor[1] + shift),
                    clampByte(baseColor[2] + shift), baseColor[3]});
        }
        return delta;
    }

    private static int[] color(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        // transparent 需要作为全透明 RGBA 参与插值，而 SvgStyle.parseColor 会返回 null。
        if (text.equalsIgnoreCase("transparent")) return new int[]{0, 0, 0, 0};
        Color parsed = SvgStyle.parseColor(text);
        return parsed == null ? null : new int[]{parsed.getRed(), parsed.getGreen(), parsed.getBlue(), parsed.getAlpha()};
    }

    private static int[] mix(int[] first, int[] second, double fraction) {
        int[] result = new int[4];
        for (int i = 0; i < 4; i++) {
            result[i] = clampByte(first[i] + (second[i] - first[i]) * fraction);
        }
        return result;
    }

    private static String formatColor(int[] rgba) {
        if (rgba[3] >= 255) return String.format(Locale.ROOT, "#%02x%02x%02x", rgba[0], rgba[1], rgba[2]);
        return "rgba(" + rgba[0] + ", " + rgba[1] + ", " + rgba[2] + ", " + format(rgba[3] / 255.0) + ")";
    }

    private static int clampByte(double value) {
        return (int) Math.round(Math.clamp(value, 0.0, 255.0));
    }

    private static String format(double value) {
        if (!Double.isFinite(value)) return "0";
        if (value == Math.floor(value) && Math.abs(value) < 1.0e15) return Long.toString((long) value);
        return Double.toString(value);
    }

    private static Double parseNumber(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static Double seconds(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.startsWith("+")) text = text.substring(1).trim();
        if (text.isEmpty()) return null;
        if (text.indexOf(':') >= 0) {
            boolean negative = text.startsWith("-");
            String[] parts = text.substring(negative ? 1 : 0).split(":", 4);
            if (parts.length != 2 && parts.length != 3) return null;
            Double hours = parts.length == 3 ? parseNumber(parts[0]) : Double.valueOf(0);
            Double minutes = parseNumber(parts[parts.length - 2]);
            Double seconds = parseNumber(parts[parts.length - 1]);
            if (hours == null || hours < 0 || hours != Math.floor(hours)
                    || minutes == null || minutes < 0 || minutes >= 60 || minutes != Math.floor(minutes)
                    || seconds == null || seconds < 0 || seconds >= 60) return null;
            double total = (hours * 3600 + minutes * 60 + seconds) * (negative ? -1 : 1);
            return Double.isFinite(total) ? total : null;
        }
        double scale = 1.0;
        if (text.endsWith("ms")) {
            text = text.substring(0, text.length() - 2).trim();
            scale = 0.001;
        } else if (text.endsWith("min")) {
            text = text.substring(0, text.length() - 3).trim();
            scale = 60;
        } else if (text.endsWith("h")) {
            text = text.substring(0, text.length() - 1).trim();
            scale = 3600;
        } else if (text.endsWith("s")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        Double value = parseNumber(text);
        if (value == null) return null;
        double result = value * scale;
        return Double.isFinite(result) ? result : null;
    }

    private static Double beginSeconds(String raw) {
        if (raw == null) return 0.0;
        if (raw.equalsIgnoreCase("click")) return 0.0;
        // 允许负 begin 偏移，用于启动时直接落入周期中段的 SMIL 循环动画；规范化 -0.0 避免影响同起点排序。
        Double value = seconds(raw);
        return value == null ? null : (value == 0.0 ? 0.0 : value);
    }

    private record Window(double start, double duration, double activeDuration, boolean freeze) {
    }

    /** SMIL 采样时刻在当前周期内的相位 [0, 1] 及已完成的整轮重复次数。 */
    private record Sample(double phase, long iterations) {
    }

    /** 合成线程只对预解析好的数值插值，避免每个图层逐帧拆分字符串和分配临时数组。 */
    public static final class Track {
        private final Window window;
        private final String type;
        private final double[][] points;
        private final double[] step;
        private final double[] times;
        private final boolean monotonic;
        private final boolean discrete;
        private final boolean replace;
        private final double min;
        private final double max;
        private final double maxScale;

        private Track(SvgNode element, Window window, String type, double[][] points,
                      double[] step, boolean forceDiscrete) {
            this.window = window;
            this.type = type;
            this.points = points;
            this.step = hasNonZero(step) ? step : null;
            discrete = forceDiscrete || isDiscrete(element);
            replace = !additiveTransform(element);
            List<Double> parsedTimes = keyTimes(attr(element, "keyTimes"), points.length, discrete);
            times = new double[parsedTimes.size()];
            boolean ordered = true;
            for (int i = 0; i < times.length; i++) {
                times[i] = parsedTimes.get(i);
                if (i > 0 && times[i] < times[i - 1]) ordered = false;
            }
            monotonic = ordered;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            double scaleBound = 1.0;
            for (double[] point : points) {
                lo = Math.min(lo, point[0]);
                hi = Math.max(hi, point[0]);
                scaleBound = Math.max(scaleBound, pointScale(type, point));
            }
            if (this.step != null) {
                long maxIter = maxIterations(window);
                if (maxIter < 0) {
                    // 无限重复的累积动画会持续外扩：几何包络与缩放/错切倍率标记为无界以安全回退软件渲染。
                    if (this.step[0] > 0) hi = Double.POSITIVE_INFINITY;
                    else if (this.step[0] < 0) lo = Double.NEGATIVE_INFINITY;
                    if ("scale".equals(type) || "skewX".equals(type) || "skewY".equals(type)) {
                        scaleBound = Double.POSITIVE_INFINITY;
                    }
                } else if (maxIter > 0) {
                    double delta0 = this.step[0] * maxIter;
                    if (this.step[0] > 0) hi += delta0;
                    else if (this.step[0] < 0) lo += delta0;
                    scaleBound = Math.max(scaleBound, cumulativeMaxScale(type, points, this.step, maxIter, discrete, lo, hi));
                }
            }
            min = lo;
            max = hi;
            maxScale = scaleBound;
        }

        private static boolean hasNonZero(double[] values) {
            if (values == null) return false;
            for (double v : values) {
                if (v != 0.0) return true;
            }
            return false;
        }

        private static double cumulativeMaxScale(String type, double[][] points, double[] step,
                                                 long maxIter, boolean discrete, double angleLo, double angleHi) {
            if ("scale".equals(type)) {
                double bound = 1.0;
                for (double[] p : points) {
                    double sx = p[0] + step[0] * maxIter;
                    double sy = (p.length == 2 ? p[1] : p[0]) + (step.length == 2 ? step[1] : step[0]) * maxIter;
                    if (!Double.isFinite(sx) || !Double.isFinite(sy)) return Double.POSITIVE_INFINITY;
                    bound = Math.max(bound, Math.max(Math.abs(sx), Math.abs(sy)));
                }
                return bound;
            }
            if ("skewX".equals(type) || "skewY".equals(type)) {
                if (discrete) {
                    if (maxIter > 64) return Double.POSITIVE_INFINITY;
                    double bound = 1.0;
                    for (long k = 1; k <= maxIter; k++) {
                        for (double[] p : points) {
                            bound = Math.max(bound, pointScale(type, new double[]{p[0] + step[0] * k}));
                            if (!Double.isFinite(bound)) return Double.POSITIVE_INFINITY;
                        }
                    }
                    return bound;
                }
                // 连续错切区间若跨越 90° 的奇数倍奇点，tan 将趋于无穷，直接回退软件渲染。
                if (!Double.isFinite(angleLo) || !Double.isFinite(angleHi)
                        || Math.floor((angleLo + 90.0) / 180.0) < Math.floor((angleHi + 90.0) / 180.0)) {
                    return Double.POSITIVE_INFINITY;
                }
                return Math.max(pointScale(type, new double[]{angleLo}), pointScale(type, new double[]{angleHi}));
            }
            return 1.0;
        }

        private static double pointScale(String type, double[] p) {
            return switch (type) {
                case "scale" -> Math.max(Math.abs(p[0]), p.length == 2 ? Math.abs(p[1]) : Math.abs(p[0]));
                case "skewX", "skewY" -> {
                    double k = Math.abs(Math.tan(Math.toRadians(p[0])));
                    yield Double.isFinite(k) && k < 1.0e4 ? 0.5 * (k + Math.hypot(k, 2.0)) : Double.POSITIVE_INFINITY;
                }
                default -> 1.0;
            };
        }

        public static Track compile(SvgNode element) {
            return compile(null, element, Double.NaN);
        }

        /** 预编译 SMIL 动画轨道；传入长度基准后支持百分比、单位与 to/by 形式的几何动画。 */
        public static Track compile(SvgNode target, SvgNode element, double lengthBasis) {
            return compile(target, element, lengthBasis, null);
        }

        public static Track compile(SvgNode target, SvgNode element, double lengthBasis, SvgStyle baseStyle) {
            Window window = windowOf(element);
            if (window == null) return null;
            String tag = element.tag();
            if ("animatetransform".equals(tag)) {
                String type = attr(element, "type");
                if (type == null) type = "translate";
                List<String> values = segments(attr(element, "values"));
                double[][] points;
                if (values.isEmpty()) {
                    String base = baseStyle == null ? attr(target, "transform") : baseStyle.get("transform");
                    points = transformEndpoints(element, type, base);
                    if (points == null) return null;
                } else {
                    points = new double[values.size()][];
                    for (int i = 0; i < points.length; i++) {
                        points[i] = normalizeTransformArgs(type, components(values.get(i)));
                    }
                }
                for (double[] point : points) {
                    if (point == null) return null;
                    int n = point.length;
                    if (n != points[0].length || !switch (type) {
                        case "translate", "scale" -> n == 2;
                        case "rotate" -> n == 1 || n == 3;
                        case "skewX", "skewY" -> n == 1 && Double.isFinite(Math.tan(Math.toRadians(point[0])));
                        default -> false;
                    }) return null;
                }
                Track track = new Track(element, window, type, points, transformStep(element, points), false);
                return Double.isFinite(track.maxScale) ? track : null;
            }
            String key = attr(element, "attributeName");
            Basis basis = new Basis(lengthBasis, baseStyle, "font-size".equals(key));
            if ("set".equals(tag)) {
                double val = basis.scalar(attr(element, "to"));
                if (!Double.isFinite(val)) return null;
                return new Track(element, window, "number", new double[][]{{val}}, null, true);
            }
            if (!"animate".equals(tag)) return null;
            String underlying = key == null ? null : defaultBase(target, key, lengthBasis, baseStyle);
            // 在构建关键帧时应用偏移，让局部纹理边界和实际采样使用同一范围。
            double offset = additiveOffset(element, underlying, basis);
            boolean cumulative = isCumulative(element);
            List<String> values = segments(attr(element, "values"));
            if (!values.isEmpty()) {
                double[][] points = new double[values.size()][1];
                double lastRaw = 0.0;
                for (int i = 0; i < points.length; i++) {
                    double raw = basis.scalar(values.get(i));
                    double val = raw + offset;
                    if (!Double.isFinite(val)) return null;
                    points[i][0] = val;
                    lastRaw = raw;
                }
                double[] step = cumulative ? new double[]{lastRaw} : null;
                return new Track(element, window, "number", points, step, false);
            }
            String from = attr(element, "from"), to = attr(element, "to"), by = attr(element, "by");
            String baseRaw = from == null ? underlying : from;
            if (to != null) {
                double rawEnd = basis.scalar(to);
                double endVal = rawEnd + offset;
                if (!Double.isFinite(endVal)) return null;
                if (baseRaw == null) {
                    return new Track(element, window, "number", new double[][]{{endVal}}, null, false);
                }
                double startVal = basis.scalar(baseRaw) + offset;
                if (!Double.isFinite(startVal)) return null;
                double[] step = cumulative ? new double[]{rawEnd} : null;
                return new Track(element, window, "number", new double[][]{{startVal}, {endVal}}, step, false);
            }
            if (by != null) {
                double rawStart = Double.isFinite(lengthBasis) ? basis.length(baseRaw, 0) : basis.scalar(baseRaw);
                double startVal = rawStart + offset;
                double delta = basis.scalar(by);
                if (!Double.isFinite(startVal) || !Double.isFinite(delta)) return null;
                double stepVal = from == null ? delta : rawStart + delta;
                double[] step = cumulative ? new double[]{stepVal} : null;
                return new Track(element, window, "number", new double[][]{{startVal}, {startVal + delta}}, step, false);
            }
            return null;
        }

        private int pickSegment(double phase) {
            int n = times.length;
            if (monotonic && n > 8) {
                // 单调关键帧使用二分查找最后一个不大于 phase + EPSILON 的位置。
                int lo = 0, hi = n - 1, pick = 0;
                double target = phase + EPSILON;
                while (lo <= hi) {
                    int mid = (lo + hi) >>> 1;
                    if (times[mid] <= target) {
                        pick = mid;
                        lo = mid + 1;
                    } else {
                        hi = mid - 1;
                    }
                }
                return pick;
            }
            int pick = 0;
            double target = phase + EPSILON;
            for (int i = 0; i < n; i++) {
                if (target >= times[i]) pick = i;
            }
            return Math.min(pick, n - 1);
        }

        public boolean apply(AffineTransform transform, long time) {
            Sample sample = sample(window, time);
            if (sample == null) return false;
            double phase = sample.phase();
            int i = pickSegment(phase);
            double[] a = points[i];
            double v0 = a[0];
            double v1 = a.length > 1 ? a[1] : 0;
            double v2 = a.length > 2 ? a[2] : 0;
            if (!discrete && i < points.length - 1) {
                double span = times[i + 1] - times[i];
                if (span > EPSILON) {
                    double t = Math.clamp((phase - times[i]) / span, 0.0, 1.0);
                    double[] b = points[i + 1];
                    v0 += (b[0] - v0) * t;
                    if (a.length > 1) v1 += (b[1] - v1) * t;
                    if (a.length > 2) v2 += (b[2] - v2) * t;
                }
            }
            if (step != null && sample.iterations() > 0) {
                long iter = sample.iterations();
                v0 += step[0] * iter;
                if (step.length > 1) v1 += step[1] * iter;
                if (step.length > 2) v2 += step[2] * iter;
            }
            if (!Double.isFinite(v0) || !Double.isFinite(v1) || !Double.isFinite(v2)) return false;
            switch (type) {
                case "translate" -> transform.translate(v0, a.length == 2 ? v1 : 0);
                case "scale" -> transform.scale(v0, a.length == 2 ? v1 : v0);
                case "rotate" -> transform.rotate(Math.toRadians(v0), a.length == 3 ? v1 : 0, a.length == 3 ? v2 : 0);
                case "skewX" -> {
                    double shear = Math.tan(Math.toRadians(v0));
                    if (!Double.isFinite(shear)) return false;
                    transform.shear(shear, 0);
                }
                case "skewY" -> {
                    double shear = Math.tan(Math.toRadians(v0));
                    if (!Double.isFinite(shear)) return false;
                    transform.shear(0, shear);
                }
            }
            return true;
        }

        /** 是否在生效期间替代目标元素的静态 transform 属性（additive="replace"）。 */
        public boolean replace() {
            return replace;
        }

        public double value(long time) {
            Sample sample = sample(window, time);
            if (sample == null) return Double.NaN;
            double phase = sample.phase();
            int i = pickSegment(phase);
            double v0 = points[i][0];
            if (!discrete && i < points.length - 1) {
                double span = times[i + 1] - times[i];
                if (span > EPSILON) {
                    v0 += (points[i + 1][0] - v0) * Math.clamp((phase - times[i]) / span, 0.0, 1.0);
                }
            }
            if (step != null && sample.iterations() > 0) {
                v0 += step[0] * sample.iterations();
            }
            return v0;
        }

        public double minimum() {
            return min;
        }

        public double maximum() {
            return max;
        }

        public double maxScale() {
            return maxScale;
        }

        /** 判断轨道是否引入旋转或错切，供分层阶段决定是否提升静态瓦片采样率。 */
        public boolean rotates() {
            return "rotate".equals(type) || "skewX".equals(type) || "skewY".equals(type);
        }
    }

    private static Window windowOf(SvgNode element) {
        Double begin = beginSeconds(attr(element, "begin"));
        if (begin == null) return null;
        boolean freeze = "freeze".equalsIgnoreCase(attr(element, "fill"));
        String durRaw = attr(element, "dur");
        Double duration;
        if ("set".equals(tag(element)) && (durRaw == null || "indefinite".equalsIgnoreCase(durRaw))) {
            duration = Double.POSITIVE_INFINITY;
        } else {
            duration = seconds(durRaw);
        }
        if (duration == null || duration <= 0.0) return null;
        String repeatText = attr(element, "repeatCount");
        boolean indefinite = "indefinite".equalsIgnoreCase(repeatText);
        Double repeat = indefinite ? null : parseNumber(repeatText);
        String repeatDur = attr(element, "repeatDur");
        boolean unlimited = "indefinite".equalsIgnoreCase(repeatDur);
        Double limit = unlimited ? null : seconds(repeatDur);
        // 只指定 repeatDur 时可以播放多轮；同时指定次数与时长时取较早的终点。
        double active = duration;
        if (indefinite || unlimited || (limit != null && limit > 0)) active = Double.POSITIVE_INFINITY;
        if (repeat != null && repeat > 0) active = duration * repeat;
        if (limit != null && limit > 0) active = Math.min(active, limit);

        // end 是文档时间轴上的绝对时刻，选取开始之后最早的有效终点，不能延长原有周期。
        String endText = attr(element, "end");
        if (endText != null) {
            boolean hasOffset = false, open = false;
            double end = Double.POSITIVE_INFINITY;
            for (String item : segments(endText)) {
                if ("indefinite".equalsIgnoreCase(item)) {
                    open = true;
                    continue;
                }
                Double offset = seconds(item);
                if (offset != null) {
                    hasOffset = true;
                    if (offset > begin) end = Math.min(end, offset);
                }
            }
            if (hasOffset && !open && !Double.isFinite(end)) return null;
            active = Math.min(active, end - begin);
        }
        return new Window(begin, duration, active, freeze);
    }

    private static Sample sample(Window window, long timeMs) {
        double local = timeMs / 1000.0 - window.start();
        if (local < -EPSILON) return null;
        if (local < 0.0) local = 0.0;
        if (local >= window.activeDuration() - EPSILON) {
            return window.freeze() ? endSample(window) : null;
        }
        if (Double.isInfinite(window.duration())) return new Sample(1.0, 0L);
        double cycles = local / window.duration();
        // 抵消十进制时长在浮点除法中的极小下偏（如 0.3 / 0.1 = 2.9999999999999996）。
        double tol = Math.min(EPSILON, Math.max(1.0e-12, Math.ulp(cycles) * 8.0));
        double completed = Math.floor(cycles + tol);
        long iterations = completed >= Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, (long) completed);
        double phase = completed < 1.0e15
                ? Math.clamp(cycles - completed, 0.0, 1.0)
                : Math.clamp((local % window.duration()) / window.duration(), 0.0, 1.0);
        return new Sample(phase, iterations);
    }

    // 整周期终点属于上一轮的末帧，截断的周期则保留实际相位，累计包络与冻结值共用该轮次。
    private static Sample endSample(Window window) {
        if (Double.isInfinite(window.duration())) return new Sample(1, 0);
        double cycles = window.activeDuration() / window.duration();
        double nearest = Math.rint(cycles);
        if (nearest >= 1 && Math.abs(cycles - nearest) <= EPSILON) {
            return new Sample(1, (long) (nearest - 1));
        }
        if (!Double.isFinite(cycles)) return new Sample(1, Long.MAX_VALUE);
        return new Sample(cycles - Math.floor(cycles), (long) cycles);
    }

    private static long maxIterations(Window window) {
        return Double.isFinite(window.activeDuration()) ? endSample(window).iterations() : -1L;
    }

    private static boolean isDiscrete(SvgNode element) {
        return "discrete".equalsIgnoreCase(attr(element, "calcMode"));
    }

    private static List<Double> keyTimes(String raw, int count, boolean discrete) {
        List<Double> result = new ArrayList<>(count);
        if (raw != null) {
            for (String part : raw.split(";")) {
                Double value = parseNumber(part);
                if (value == null) return evenKeyTimes(count, discrete);
                result.add(Math.clamp(value, 0.0, 1.0));
            }
        }
        if (result.size() != count) return evenKeyTimes(count, discrete);
        if (count > 1) {
            result.set(0, 0.0);
            // discrete 模式的最后一项 keyTime 可以小于 1.0，不得强行覆盖为 1.0。
            if (!discrete) result.set(count - 1, 1.0);
        }
        return result;
    }

    private static List<Double> evenKeyTimes(int count, boolean discrete) {
        List<Double> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (count <= 1) {
                result.add(0.0);
            } else {
                // SMIL 规范：discrete 默认按 i/n 等分 [0, 1)，保证末尾关键帧在最后一个时段生效。
                result.add(discrete ? (double) i / count : (double) i / (count - 1));
            }
        }
        return result;
    }

    private static int segmentIndex(List<Double> times, double phase) {
        int pick = 0;
        for (int i = 0; i < times.size(); i++) {
            if (phase + EPSILON >= times.get(i)) pick = i;
        }
        return Math.min(pick, times.size() - 1);
    }

    private static List<String> segments(String raw) {
        if (raw == null) return List.of();
        String text = raw.trim();
        if (text.isEmpty()) return List.of();
        List<String> result = new ArrayList<>();
        for (String part : text.split(";", -1)) {
            result.add(part.trim());
        }
        while (!result.isEmpty() && result.get(result.size() - 1).isEmpty()) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    private static double[] components(String raw) {
        double[] values = SvgNumbers.list(raw);
        return values.length == 0 ? null : values;
    }

    private static double[] blend(double[] first, double[] second, double fraction) {
        double[] result = new double[first.length];
        for (int i = 0; i < first.length; i++) {
            result[i] = first[i] + (second[i] - first[i]) * fraction;
        }
        return result;
    }

    private static String attr(SvgNode node, String key) {
        if (node == null) return null;
        String value = node.attribute(key);
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static List<SvgNode> children(SvgNode node) {
        if (node == null) return List.of();
        List<SvgNode> kids = node.children();
        return kids == null ? List.of() : kids;
    }

    private static String tag(SvgNode node) {
        if (node == null) return "";
        String name = node.tag();
        if (name == null) return "";
        String trimmed = name.trim();
        int colon = trimmed.indexOf(':');
        if (colon >= 0) trimmed = trimmed.substring(colon + 1);
        return trimmed;
    }

    public static boolean isAnimation(String name) {
        return name.equals("animate") || name.equals("set") || name.equalsIgnoreCase("animateTransform");
    }
}
