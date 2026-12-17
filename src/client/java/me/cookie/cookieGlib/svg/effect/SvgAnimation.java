package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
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
    private static final Map<String, int[]> COLORS = namedColors();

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
        Map<String, String> result = new LinkedHashMap<>();
        List<SvgNode> kids;
        try {
            kids = children(node);
        } catch (RuntimeException error) {
            return result;
        }
        for (SvgNode child : kids) {
            try {
                apply(node, child, timeMs, result, lengthBasis);
            } catch (RuntimeException error) {
                continue;
            }
        }
        return result;
    }

    private static void apply(SvgNode node, SvgNode element, long timeMs, Map<String, String> result,
                              ToDoubleFunction<String> lengthBasis) {
        String kind = tag(element);
        if (!isAnimation(kind)) return;
        Window window = windowOf(element);
        if (window == null) return;
        double phase = progress(window, timeMs);
        if (phase < 0.0) return;
        boolean transform = kind.equalsIgnoreCase("animateTransform");
        String name = transform ? "transform" : attr(element, "attributeName");
        if (name == null) return;
        boolean discrete = isDiscrete(element);
        String value;
        if (kind.equals("set")) {
            value = attr(element, "to");
        } else if (transform) {
            value = transformValue(attr(element, "type"), transformAt(element, phase, discrete));
        } else {
            value = animateAt(node, element, name, phase, discrete, lengthBasis.applyAsDouble(name));
        }
        if (value == null) return;
        if (transform) {
            String existing = attr(node, "transform");
            result.put(name, existing == null ? value : existing + " " + value);
        } else {
            result.put(name, value);
        }
    }

    private static String animateAt(SvgNode node, SvgNode element, String target, double phase, boolean discrete,
                                    double basis) {
        List<String> values = segments(attr(element, "values"));
        if (!values.isEmpty()) {
            List<Double> times = keyTimes(attr(element, "keyTimes"), values.size());
            int index = segmentIndex(times, phase);
            if (discrete || index >= values.size() - 1) return values.get(index);
            double span = times.get(index + 1) - times.get(index);
            double fraction = span <= EPSILON ? 1.0 : clamp((phase - times.get(index)) / span);
            return interpolate(values.get(index), values.get(index + 1), fraction, false, basis);
        }
        String from = attr(element, "from");
        String to = attr(element, "to");
        if (to != null) {
            String base = from == null ? attr(node, target) : from;
            if (base == null && Double.isFinite(basis)) base = "0";
            return base == null ? to : interpolate(base, to, phase, discrete, basis);
        }
        String by = attr(element, "by");
        if (by != null && Double.isFinite(basis)) {
            double base = SvgNumbers.length(from == null ? attr(node, target) : from, basis, 0);
            double delta = SvgNumbers.length(by, basis, 0);
            if (discrete) phase = phase < MIDDLE ? 0 : 1;
            return Double.toString(base + delta * phase);
        }
        if (by != null) return additive(attr(node, target), by);
        return from;
    }

    private static double[] transformAt(SvgNode element, double phase, boolean discrete) {
        List<String> values = segments(attr(element, "values"));
        if (!values.isEmpty()) {
            List<Double> times = keyTimes(attr(element, "keyTimes"), values.size());
            int index = segmentIndex(times, phase);
            double[] current = components(values.get(index));
            if (discrete || index >= values.size() - 1) return current;
            double[] next = components(values.get(index + 1));
            if (current == null || next == null || current.length != next.length) return current;
            double span = times.get(index + 1) - times.get(index);
            double fraction = span <= EPSILON ? 1.0 : clamp((phase - times.get(index)) / span);
            return blend(current, next, fraction);
        }
        String from = attr(element, "from");
        String to = attr(element, "to");
        if (from != null && to != null) {
            double[] start = components(from);
            double[] end = components(to);
            if (start == null || end == null || start.length != end.length) return phase < MIDDLE ? start : end;
            return blend(start, end, discrete ? (phase < MIDDLE ? 0.0 : 1.0) : clamp(phase));
        }
        return components(from != null ? from : to);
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

    private static String interpolate(String first, String second, double phase, boolean discrete, double basis) {
        double fraction = clamp(phase);
        if (discrete) return fraction < MIDDLE ? first : second;
        // 先把百分比和绝对单位换算到同一视口，再插值，避免在中点直接跳到终值。
        if (Double.isFinite(basis)) {
            double a = SvgNumbers.length(first, basis, Double.NaN);
            double b = SvgNumbers.length(second, basis, Double.NaN);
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
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("#")) return hexColor(lower);
        if (lower.startsWith("rgb(") || lower.startsWith("rgba(")) return functionColor(lower);
        int[] named = COLORS.get(lower);
        return named == null ? null : named.clone();
    }

    private static int[] hexColor(String text) {
        String digits = text.substring(1);
        for (int i = 0; i < digits.length(); i++) {
            if (Character.digit(digits.charAt(i), 16) < 0) return null;
        }
        return switch (digits.length()) {
            case 3 -> new int[]{nibble(digits.charAt(0)) * 17, nibble(digits.charAt(1)) * 17, nibble(digits.charAt(2)) * 17, 255};
            case 4 -> new int[]{nibble(digits.charAt(0)) * 17, nibble(digits.charAt(1)) * 17, nibble(digits.charAt(2)) * 17, nibble(digits.charAt(3)) * 17};
            case 6 -> new int[]{byteAt(digits, 0), byteAt(digits, 2), byteAt(digits, 4), 255};
            case 8 -> new int[]{byteAt(digits, 0), byteAt(digits, 2), byteAt(digits, 4), byteAt(digits, 6)};
            default -> null;
        };
    }

    private static int nibble(char value) {
        return Character.digit(value, 16);
    }

    private static int byteAt(String digits, int index) {
        return nibble(digits.charAt(index)) * 16 + nibble(digits.charAt(index + 1));
    }

    private static int[] functionColor(String text) {
        int open = text.indexOf('(');
        int close = text.lastIndexOf(')');
        if (open < 0 || close <= open) return null;
        String[] parts = text.substring(open + 1, close).split(",");
        if (parts.length < 3 || parts.length > 4) return null;
        int[] result = new int[]{0, 0, 0, 255};
        for (int i = 0; i < parts.length; i++) {
            Integer channel = channelValue(parts[i].trim(), i == 3);
            if (channel == null) return null;
            result[i] = channel;
        }
        return result;
    }

    private static Integer channelValue(String part, boolean alpha) {
        boolean percent = part.endsWith("%");
        String text = percent ? part.substring(0, part.length() - 1).trim() : part;
        Double value = parseNumber(text);
        if (value == null) return null;
        double scaled = percent ? value * 255.0 / 100.0 : alpha ? value * 255.0 : value;
        return clampByte(scaled);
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
        return (int) Math.round(Math.max(0.0, Math.min(255.0, value)));
    }

    private static String format(double value) {
        if (!Double.isFinite(value)) return "0";
        double rounded = Math.round(value * 1000.0) / 1000.0;
        if (rounded == Math.floor(rounded) && Math.abs(rounded) < 1.0e15) return Long.toString((long) rounded);
        String text = String.format(Locale.ROOT, "%.3f", rounded);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') end--;
        if (end > 0 && text.charAt(end - 1) == '.') end--;
        return text.substring(0, end);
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
        double scale = 1.0;
        if (text.endsWith("ms")) {
            text = text.substring(0, text.length() - 2).trim();
            scale = 0.001;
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
        Double value = seconds(raw);
        return value == null || value < 0.0 ? null : value;
    }

    private record Window(double start, double duration, double repeat, boolean indefinite) {
    }

    /** 合成线程只对预解析好的数值插值，避免每个图层逐帧拆分字符串和分配临时数组。 */
    public static final class Track {
        private final Window window;
        private final String type;
        private final double[][] points;
        private final double[] times;
        private final boolean monotonic;
        private final boolean discrete;
        private final boolean fromToDiscrete;
        private final double min;
        private final double max;
        private final double maxScale;

        private Track(SvgNode element, Window window, String type, double[][] points,
                      boolean forceDiscrete, boolean fromTo) {
            this.window = window;
            this.type = type;
            this.points = points;
            List<Double> parsedTimes = keyTimes(attr(element, "keyTimes"), points.length);
            times = new double[parsedTimes.size()];
            boolean ordered = true;
            for (int i = 0; i < times.length; i++) {
                times[i] = parsedTimes.get(i);
                if (i > 0 && times[i] < times[i - 1]) ordered = false;
            }
            monotonic = ordered;
            discrete = forceDiscrete || isDiscrete(element);
            fromToDiscrete = discrete && fromTo && points.length == 2;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            double scaleBound = 1.0;
            for (double[] point : points) {
                lo = Math.min(lo, point[0]);
                hi = Math.max(hi, point[0]);
                scaleBound = Math.max(scaleBound, pointScale(type, point));
            }
            min = lo;
            max = hi;
            maxScale = scaleBound;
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
            Window window = windowOf(element);
            if (window == null) return null;
            String tag = element.tag();
            if ("animatetransform".equals(tag)) {
                String type = attr(element, "type");
                if (type == null) return null;
                List<String> values = segments(attr(element, "values"));
                boolean fromTo = false;
                if (values.isEmpty()) {
                    String from = attr(element, "from"), to = attr(element, "to");
                    if (from == null || to == null) return null;
                    values = List.of(from, to);
                    fromTo = true;
                }
                double[][] points = new double[values.size()][];
                for (int i = 0; i < points.length; i++) {
                    points[i] = SvgNumbers.list(values.get(i));
                    int n = points[i].length;
                    if (n != points[0].length || !switch (type) {
                        case "translate", "scale" -> n == 1 || n == 2;
                        case "rotate" -> n == 1 || n == 3;
                        case "skewX", "skewY" -> n == 1 && Double.isFinite(Math.tan(Math.toRadians(points[i][0])));
                        default -> false;
                    }) return null;
                }
                Track track = new Track(element, window, type, points, false, fromTo);
                return Double.isFinite(track.maxScale) ? track : null;
            }
            if ("set".equals(tag)) {
                double val = parseScalar(attr(element, "to"), lengthBasis);
                if (!Double.isFinite(val)) return null;
                return new Track(element, window, "number", new double[][]{{val}}, true, false);
            }
            if (!"animate".equals(tag)) return null;
            List<String> values = segments(attr(element, "values"));
            if (!values.isEmpty()) {
                double[][] points = new double[values.size()][1];
                for (int i = 0; i < points.length; i++) {
                    double val = parseScalar(values.get(i), lengthBasis);
                    if (!Double.isFinite(val)) return null;
                    points[i][0] = val;
                }
                return new Track(element, window, "number", points, false, false);
            }
            String key = attr(element, "attributeName");
            String from = attr(element, "from"), to = attr(element, "to"), by = attr(element, "by");
            if (to != null) {
                String baseRaw = from == null ? attr(target, key) : from;
                if (baseRaw == null && Double.isFinite(lengthBasis)) baseRaw = "0";
                double endVal = parseScalar(to, lengthBasis);
                if (!Double.isFinite(endVal)) return null;
                if (baseRaw == null) {
                    return new Track(element, window, "number", new double[][]{{endVal}}, false, false);
                }
                double startVal = parseScalar(baseRaw, lengthBasis);
                if (!Double.isFinite(startVal)) return null;
                return new Track(element, window, "number", new double[][]{{startVal}, {endVal}}, false, true);
            }
            if (by != null && Double.isFinite(lengthBasis)) {
                String baseRaw = from == null ? attr(target, key) : from;
                double startVal = SvgNumbers.length(baseRaw, lengthBasis, 0);
                double delta = SvgNumbers.length(by, lengthBasis, Double.NaN);
                if (!Double.isFinite(startVal) || !Double.isFinite(delta)) return null;
                return new Track(element, window, "number", new double[][]{{startVal}, {startVal + delta}}, false, true);
            }
            return null;
        }

        private static double parseScalar(String raw, double lengthBasis) {
            if (raw == null) return Double.NaN;
            if (Double.isFinite(lengthBasis)) return SvgNumbers.length(raw, lengthBasis, Double.NaN);
            Double val = parseNumber(raw);
            return val == null ? Double.NaN : val;
        }

        private int pickSegment(double phase) {
            if (fromToDiscrete) return phase < MIDDLE ? 0 : 1;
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

        public void apply(AffineTransform transform, long time) {
            double phase = progress(window, time);
            if (phase < 0) return;
            int i = pickSegment(phase);
            double[] a = points[i];
            double v0 = a[0];
            double v1 = a.length > 1 ? a[1] : 0;
            double v2 = a.length > 2 ? a[2] : 0;
            if (!discrete && i < points.length - 1) {
                double span = times[i + 1] - times[i];
                if (span > EPSILON) {
                    double t = clamp((phase - times[i]) / span);
                    double[] b = points[i + 1];
                    v0 += (b[0] - v0) * t;
                    if (a.length > 1) v1 += (b[1] - v1) * t;
                    if (a.length > 2) v2 += (b[2] - v2) * t;
                }
            }
            switch (type) {
                case "translate" -> transform.translate(v0, a.length == 2 ? v1 : 0);
                case "scale" -> transform.scale(v0, a.length == 2 ? v1 : v0);
                case "rotate" -> transform.rotate(Math.toRadians(v0), a.length == 3 ? v1 : 0, a.length == 3 ? v2 : 0);
                case "skewX" -> transform.shear(Math.tan(Math.toRadians(v0)), 0);
                case "skewY" -> transform.shear(0, Math.tan(Math.toRadians(v0)));
            }
        }

        public double value(long time) {
            double phase = progress(window, time);
            if (phase < 0) return Double.NaN;
            int i = pickSegment(phase);
            double v0 = points[i][0];
            if (discrete || i == points.length - 1) return v0;
            double span = times[i + 1] - times[i];
            if (span <= EPSILON) return v0;
            return v0 + (points[i + 1][0] - v0) * clamp((phase - times[i]) / span);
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
    }

    private static Window windowOf(SvgNode element) {
        Double begin = beginSeconds(attr(element, "begin"));
        if (begin == null) return null;
        Double duration = seconds(attr(element, "dur"));
        if (duration == null || duration <= 0.0) return null;
        String repeatText = attr(element, "repeatCount");
        if (repeatText == null) return new Window(begin, duration, 1.0, false);
        if (repeatText.equalsIgnoreCase("indefinite")) return new Window(begin, duration, Double.POSITIVE_INFINITY, true);
        Double repeat = parseNumber(repeatText);
        if (repeat == null || repeat < 0.0) return new Window(begin, duration, 1.0, false);
        return new Window(begin, duration, repeat, false);
    }

    private static double progress(Window window, long timeMs) {
        double local = timeMs / 1000.0 - window.start();
        if (local < -EPSILON) return -1.0;
        if (local < 0.0) local = 0.0;
        if (!window.indefinite() && local >= window.duration() * window.repeat()) return -1.0;
        return clamp((local % window.duration()) / window.duration());
    }

    private static boolean isDiscrete(SvgNode element) {
        return "discrete".equalsIgnoreCase(attr(element, "calcMode"));
    }

    private static List<Double> keyTimes(String raw, int count) {
        List<Double> result = new ArrayList<>(count);
        if (raw != null) {
            for (String part : raw.split(";")) {
                Double value = parseNumber(part);
                if (value == null) return evenKeyTimes(count);
                result.add(clamp(value));
            }
        }
        if (result.size() != count) return evenKeyTimes(count);
        if (count > 1) {
            result.set(0, 0.0);
            result.set(count - 1, 1.0);
        }
        return result;
    }

    private static List<Double> evenKeyTimes(int count) {
        List<Double> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(count <= 1 ? 0.0 : (double) i / (count - 1));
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

    private static double clamp(double value) {
        if (value < 0.0) return 0.0;
        return Math.min(value, 1.0);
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

    private static Map<String, int[]> namedColors() {
        return Map.ofEntries(
                Map.entry("transparent", new int[]{0, 0, 0, 0}),
                Map.entry("black", new int[]{0, 0, 0, 255}),
                Map.entry("silver", new int[]{192, 192, 192, 255}),
                Map.entry("gray", new int[]{128, 128, 128, 255}),
                Map.entry("grey", new int[]{128, 128, 128, 255}),
                Map.entry("white", new int[]{255, 255, 255, 255}),
                Map.entry("maroon", new int[]{128, 0, 0, 255}),
                Map.entry("red", new int[]{255, 0, 0, 255}),
                Map.entry("purple", new int[]{128, 0, 128, 255}),
                Map.entry("magenta", new int[]{255, 0, 255, 255}),
                Map.entry("green", new int[]{0, 128, 0, 255}),
                Map.entry("lime", new int[]{0, 255, 0, 255}),
                Map.entry("olive", new int[]{128, 128, 0, 255}),
                Map.entry("yellow", new int[]{255, 255, 0, 255}),
                Map.entry("navy", new int[]{0, 0, 128, 255}),
                Map.entry("blue", new int[]{0, 0, 255, 255}),
                Map.entry("teal", new int[]{0, 128, 128, 255}),
                Map.entry("aqua", new int[]{0, 255, 255, 255}),
                Map.entry("orange", new int[]{255, 165, 0, 255}),
                Map.entry("gold", new int[]{255, 215, 0, 255}),
                Map.entry("pink", new int[]{255, 192, 203, 255}),
                Map.entry("brown", new int[]{165, 42, 42, 255})
        );
    }
}
