package me.cookie.cookieGlib.svg.shape;

import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 动画关键帧保留原始指令类型和圆弧参数。不能先展开为三次曲线，
 * 否则弧度变化会改变段数，也会错误地产生中间标记。
 * @see <a href="https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/core/svg/svg_path_blender.cc">Chromium 路径插值</a>
 */
public final class SvgPathData {
    private static final SvgPathData EMPTY = new SvgPathData("", new double[0]);
    private static final ThreadLocal<Frame> FRAME = new ThreadLocal<>();

    // 多个 use、裁剪和绘制步骤会在同一帧引用同一条路径。缓存只活到本次绘制结束，
    // 解析、插值和曲线展开各自限额，避免在绘制阶段扣除段数之前反复分配长数组。
    private static final class Frame {
        final Map<String, SvgPathData> css = new HashMap<>();
        final Map<Blend, SvgPathData> samples = new HashMap<>();
        final Map<ShapeKey, SvgPath.Geometry> shapes = new HashMap<>();
        int characters = SvgParser.MAX_SOURCE;
        int parameters = SvgParser.MAX_SOURCE;
        int segments = 4 * SvgPath.MAX_SEGMENTS;
    }

    private record Blend(SvgPathData first, SvgPathData last, double left, double right, boolean add) {}
    private record ShapeKey(SvgPathData data, boolean closed, String pathLength) {}

    public static void beginFrame() {
        FRAME.set(new Frame());
    }

    public static void endFrame() {
        FRAME.remove();
    }

    private final String commands;
    private final double[] values;

    private SvgPathData(String commands, double[] values) {
        this.commands = commands;
        this.values = values;
    }

    private static int count(char command) {
        return switch (command) {
            case 'M', 'L', 'T' -> 2;
            case 'H', 'V' -> 1;
            case 'C' -> 6;
            case 'Q', 'S' -> 4;
            case 'A' -> 7;
            case 'Z' -> 0;
            default -> -1;
        };
    }

    public static SvgPathData css(String raw) {
        if (raw == null) return null;
        Frame frame = FRAME.get();
        if (frame == null) return parseCss(raw);
        SvgPathData cached = frame.css.get(raw);
        if (cached != null) return cached;
        if (raw.length() > frame.characters) return null;
        frame.characters -= raw.length();
        SvgPathData data = parseCss(raw);
        if (data != null) frame.css.put(raw, data);
        return data;
    }

    private static SvgPathData parseCss(String raw) {
        String text = raw.trim();
        if ("none".equalsIgnoreCase(text)) return EMPTY;
        if (!text.regionMatches(true, 0, "path(", 0, 5) || !text.endsWith(")")) return null;
        String path = text.substring(5, text.length() - 1).trim();
        if (path.length() < 2) return null;
        char quote = path.charAt(0);
        if (quote != '\'' && quote != '"' || path.charAt(path.length() - 1) != quote) return null;
        return parse(path.substring(1, path.length() - 1), false);
    }

    public static SvgPathData parse(String raw, boolean points) {
        if (raw == null || raw.isBlank()) return EMPTY;
        SvgNumbers input = new SvgNumbers(raw);
        StringBuilder commands = new StringBuilder();
        double[] values = new double[Math.min(32, raw.length())];
        int size = 0;
        char cmd = 0;
        double x = 0, y = 0, sx = 0, sy = 0;
        while (!input.end()) {
            if (commands.length() == SvgPath.MAX_SEGMENTS) return null;
            char next = input.peek();
            if (points) {
                cmd = commands.isEmpty() ? 'M' : 'L';
            } else if (next < 128 && count(Character.toUpperCase(next)) >= 0) {
                cmd = next;
                input.take(next);
                input.spaces();
            }
            char op = Character.toUpperCase(cmd);
            int n = count(op);
            if (n < 0 || commands.isEmpty() && op != 'M') return null;
            if (size + n > values.length) values = Arrays.copyOf(values, Math.max(size + n, 2 * values.length));
            for (int i = 0; i < n; i++) {
                double value;
                if (op == 'A' && (i == 3 || i == 4)) {
                    if (input.take('0')) value = 0;
                    else if (input.take('1')) value = 1;
                    else return null;
                } else {
                    value = input.number();
                    if (!Double.isFinite(value)) return null;
                }
                boolean comma = input.separator();
                // 点列表只提交成对的坐标。尾端单独的 x 不影响前面的完整点。
                if (points && i == 0 && input.end()) return new SvgPathData(commands.toString(), Arrays.copyOf(values, size));
                if (!points && comma && (input.end() || Character.isLetter(input.peek()))) return null;
                // 相对路径与绝对路径可以互相插值。圆弧只有最后两个数是坐标。
                if (cmd != op && (op != 'A' || i >= 5)) {
                    if (op == 'V') value += y;
                    else value += ((n - i) & 1) == 0 || op == 'H' ? x : y;
                }
                values[size++] = value;
            }
            commands.append(op);
            if (op == 'Z') {
                x = sx;
                y = sy;
                cmd = 0;
            } else if (op == 'H') {
                x = values[size - 1];
            } else if (op == 'V') {
                y = values[size - 1];
            } else {
                x = values[size - 2];
                y = values[size - 1];
                if (op == 'M') {
                    sx = x;
                    sy = y;
                    cmd = cmd == 'M' ? 'L' : 'l';
                }
            }
        }
        return new SvgPathData(commands.toString(), Arrays.copyOf(values, size));
    }

    public SvgPathData interpolate(SvgPathData end, double fraction) {
        if (fraction == 0 || this == end) return this;
        if (fraction == 1) return end;
        if (!commands.equals(end.commands)) return fraction < .5 ? this : end;
        return combine(end, 1 - fraction, fraction, false);
    }

    public SvgPathData add(SvgPathData other, double factor) {
        if (other == null || factor == 0 || other.commands.isEmpty()) return this;
        if (commands.isEmpty()) return other.combine(other, 0, factor, true);
        if (!commands.equals(other.commands)) return null;
        return combine(other, 1, factor, true);
    }

    private SvgPathData combine(SvgPathData end, double left, double right, boolean add) {
        Frame frame = FRAME.get();
        if (frame == null) return blend(end, left, right, add);
        Blend key = new Blend(this, end, left, right, add);
        SvgPathData cached = frame.samples.get(key);
        if (cached != null) return cached;
        int cost = commands.length() + values.length;
        if (cost > frame.parameters) return null;
        frame.parameters -= cost;
        SvgPathData data = blend(end, left, right, add);
        if (data != null) frame.samples.put(key, data);
        return data;
    }

    private SvgPathData blend(SvgPathData end, double left, double right, boolean add) {
        double[] result = new double[values.length];
        int k = 0;
        for (int i = 0; i < commands.length(); i++) {
            char op = commands.charAt(i);
            int n = count(op);
            for (int j = 0; j < n; j++, k++) {
                double value = values[k] * left + end.values[k] * right;
                if (op == 'A' && (j == 3 || j == 4)) {
                    value = add ? (value > 0 ? 1 : 0) : right < .5 ? values[k] : end.values[k];
                }
                if (Math.abs(value) > Float.MAX_VALUE || !Double.isFinite(value)) return null;
                result[k] = value;
            }
        }
        return new SvgPathData(commands, result);
    }

    /** 对外查询动画属性时才需要文本形式。 */
    public String attribute(boolean points) {
        StringBuilder result = new StringBuilder();
        int k = 0;
        for (int i = 0; i < commands.length(); i++) {
            char op = commands.charAt(i);
            if (!points) result.append(op);
            for (int j = 0; j < count(op); j++) {
                if (j > 0 || points && k > 0) result.append(' ');
                double value = values[k++];
                if (value == (long) value) result.append((long) value);
                else result.append(value);
            }
        }
        return result.toString();
    }

    /** 数值直接交给静态路径解析器，不在每帧生成和重新扫描路径字符串。 */
    public SvgPath.Geometry geometry(boolean closed, String pathLength) {
        if (commands.isEmpty()) return SvgPath.Geometry.EMPTY;
        Frame frame = FRAME.get();
        if (frame == null) return build(closed, pathLength);
        ShapeKey key = new ShapeKey(this, closed, pathLength);
        SvgPath.Geometry cached = frame.shapes.get(key);
        if (cached != null) return cached;
        if (commands.length() > frame.segments) return SvgPath.Geometry.EMPTY;
        frame.segments -= commands.length();
        SvgPath.Geometry geometry = build(closed, pathLength);
        frame.shapes.put(key, geometry);
        return geometry;
    }

    private SvgPath.Geometry build(boolean closed, String pathLength) {
        return new SvgPath.Geometry(SvgPath.fromCommands(commands, values, closed), pathLength);
    }
}
