package me.cookie.cookieGlib.svg;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleUnaryOperator;

/** 各类 SVG 语法共用的数字读取器。调用方决定何处允许分隔符和单位。 */
public final class SvgNumbers {
    private final String text;
    private final double em;
    private int position;

    public SvgNumbers(String text) {
        this(text, Double.NaN);
    }

    private SvgNumbers(String text, double em) {
        this.text = text;
        this.em = em;
        spaces();
    }

    public boolean end() {
        return position == text.length();
    }

    public char peek() {
        return end() ? '\0' : text.charAt(position);
    }

    public boolean take(char ch) {
        if (end() || text.charAt(position) != ch) return false;
        position++;
        return true;
    }

    public void spaces() {
        while (peek() == ' ' || peek() == '\t' || peek() == '\r' || peek() == '\n') position++;
    }

    public boolean separator() {
        spaces();
        boolean comma = take(',');
        if (comma) spaces();
        return comma;
    }

    /** 读取一个以空白分隔的 CSS 值，保留 calc() 内部的空格。 */
    public String component() {
        while (Character.isWhitespace(peek())) position++;
        int start = position, depth = 0;
        while (!end()) {
            char ch = peek();
            if (depth == 0 && Character.isWhitespace(ch)) break;
            if (ch == '(') depth++;
            if (ch == ')') depth--;
            position++;
        }
        String value = text.substring(start, position);
        while (Character.isWhitespace(peek())) position++;
        return value;
    }

    /** 按顶层逗号分隔 CSS 列表，函数参数和引号内的逗号保持原样。 */
    public static List<String> cssList(String raw, int limit) {
        if (raw == null || raw.isBlank()) return List.of();
        if (!raw.contains(",")) return List.of(raw.trim());
        List<String> values = new ArrayList<>();
        int start = 0, depth = 0;
        char quote = 0;
        for (int i = 0; i <= raw.length(); i++) {
            char ch = i == raw.length() ? ',' : raw.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0;
                else if (ch == '\\') i++;
            } else if (ch == '\'' || ch == '"') quote = ch;
            else if (ch == '(') depth++;
            else if (ch == ')') depth--;
            else if (ch == ',' && depth == 0) {
                String value = raw.substring(start, i).trim();
                if (value.isEmpty() || values.size() == limit) return List.of();
                values.add(value);
                start = i + 1;
            }
        }
        return depth == 0 && quote == 0 ? List.copyOf(values) : List.of();
    }

    private boolean digits() {
        int start = position;
        while (peek() >= '0' && peek() <= '9') position++;
        return position != start;
    }

    // 没有逗号时，正负号或第二个小数点也可以作为下一个数字的开头。
    public double number() {
        int start = position;
        if (!take('-')) take('+');
        boolean integer = digits();
        if (take('.')) {
            if (!digits() && !integer) return Double.NaN;
        } else if (!integer) {
            return Double.NaN;
        }
        if (peek() == 'e' || peek() == 'E') {
            char next = position + 1 < text.length() ? text.charAt(position + 1) : '\0';
            if (next != 'm' && next != 'x' && next != 'M' && next != 'X') {
                position++;
                if (!take('-')) take('+');
                if (!digits()) return Double.NaN;
            }
        }
        double value = Double.parseDouble(text.substring(start, position));
        return Math.abs(value) <= Float.MAX_VALUE ? value : Double.NaN;
    }

    public static double[] list(String raw) {
        return list(raw, false);
    }

    public static double[] list(String raw, boolean angles) {
        return list(raw, angles, Double.NaN, Double.NaN, Double.NaN);
    }

    /** 文字的坐标列表允许每个值使用不同的长度单位。 */
    public static double[] lengths(String raw, double basis, double fontSize) {
        return list(raw, false, basis, basis, fontSize);
    }

    /** translate 的两个百分比分量分别以参考框宽、高为基准。 */
    public static double[] lengths(String raw, double width, double height, double fontSize) {
        return list(raw, false, width, height, fontSize);
    }

    private static double[] list(String raw, boolean angles, double width, double height, double fontSize) {
        if (raw == null || raw.isBlank()) return new double[0];
        SvgNumbers cursor = new SvgNumbers(raw, fontSize);
        boolean lengths = Double.isFinite(width);
        double[] values = new double[6];
        int count = 0;
        while (true) {
            double value = lengths ? cursor.operand(count == 1 ? height : width, 0)
                    : angles ? cursor.angle() : cursor.number();
            if (!Double.isFinite(value) || lengths && Math.abs(value) > Float.MAX_VALUE) return new double[0];
            if (count == values.length) values = Arrays.copyOf(values, count * 2);
            values[count++] = value;
            int end = cursor.position;
            boolean comma = cursor.separator();
            if (cursor.end()) return comma ? new double[0] : Arrays.copyOf(values, count);
            if (lengths && end == cursor.position) return new double[0];
        }
    }

    public static double length(String raw, double basis, double fallback) {
        return length(raw, basis, fallback, Double.NaN);
    }

    public static double length(String raw, double basis, double fallback, double fontSize) {
        if (raw == null || raw.isBlank()) return fallback;
        SvgNumbers cursor = new SvgNumbers(raw.trim(), fontSize);
        double value = cursor.text.regionMatches(true, 0, "calc(", 0, 5) ? cursor.operand(basis, 0) : cursor.dimension(basis);
        return cursor.end() && Math.abs(value) <= Float.MAX_VALUE ? value : fallback;
    }

    /**
     * Blink 的简单长度快速路径只读取七位小数。周期渐变接缝对最后一位尤为敏感。
     * 科学计数法、计算表达式和路径坐标仍保留原有精度。
     * @see <a href="https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/core/css/parser/css_parser_fast_paths.cc">Chromium 简单长度解析</a>
     */
    public static String simpleLength(String value) {
        if (value == null || value.length() < 9 || value.startsWith("+")) return value;
        int dot = value.indexOf('.');
        if (dot < 0 || dot + 8 >= value.length()) return value;
        int end = value.length();
        if (value.endsWith("%")) end--;
        else if (value.regionMatches(true, end - 2, "px", 0, 2)) end -= 2;
        if (end <= dot + 8) return value;
        for (int i = value.startsWith("-") ? 1 : 0; i < end; i++) {
            char c = value.charAt(i);
            if (i != dot && (c < '0' || c > '9')) return value;
        }
        return value.substring(0, dot + 8) + value.substring(end);
    }

    /** 虚线偏移可从组继承，直到绘制子图形才知道 pathLength。用 0 和 100 分离长度与百分比两项。 */
    public static String dashOffset(DoubleUnaryOperator sample) {
        double length = sample.applyAsDouble(0);
        double percent = sample.applyAsDouble(100) - length;
        if (!Double.isFinite(length) || !Double.isFinite(percent)) return null;
        if (percent == 0) return Double.toString(length);
        if (length == 0) return percent + "%";
        return "calc(" + length + " + " + percent + "%)";
    }

    private String unit() {
        int start = position;
        if (!take('%')) {
            while (Character.isLetter(peek())) position++;
        }
        return text.substring(start, position).toLowerCase(Locale.ROOT);
    }

    /** 色相、旋转和错切共享角度单位，统一换算为度。 */
    public double angle() {
        double degrees = number();
        return switch (unit()) {
            case "", "deg" -> degrees;
            case "grad" -> degrees * 0.9;
            case "rad" -> Math.toDegrees(degrees);
            case "turn" -> degrees * 360;
            default -> Double.NaN;
        };
    }

    private double dimension(double basis) {
        double number = number();
        if (Double.isNaN(number)) return Double.NaN;
        double factor = switch (unit()) {
            case "", "px" -> 1;
            case "%" -> basis / 100;
            case "em" -> em;
            case "in" -> 96;
            case "cm" -> 96 / 2.54;
            case "mm" -> 96 / 25.4;
            case "q" -> 96 / 101.6;
            case "pt" -> 96 / 72.0;
            case "pc" -> 16;
            default -> Double.NaN;
        };
        return number * factor;
    }

    // 只解析数值、长度和四则运算。乘除优先，限制括号深度，非法表达式使用调用方的默认值。
    private double operand(double basis, int depth) {
        spaces();
        if (text.regionMatches(true, position, "calc(", 0, 5)) position += 4;
        if (!take('(')) return dimension(basis);
        if (depth >= 16) return Double.NaN;
        double value = product(basis, depth + 1);
        while (peek() == '+' || peek() == '-') {
            char operation = text.charAt(position++);
            double next = product(basis, depth + 1);
            value = operation == '+' ? value + next : value - next;
        }
        return take(')') ? value : Double.NaN;
    }

    private double product(double basis, int depth) {
        double value = operand(basis, depth);
        spaces();
        while (peek() == '*' || peek() == '/') {
            char operation = text.charAt(position++);
            double next = operand(basis, depth);
            value = operation == '*' ? value * next : value / next;
            spaces();
        }
        return value;
    }
}
