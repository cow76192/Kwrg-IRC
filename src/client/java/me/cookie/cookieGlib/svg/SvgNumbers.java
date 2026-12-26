package me.cookie.cookieGlib.svg;

import java.util.Arrays;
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
        if (raw == null || raw.isBlank()) return new double[0];
        SvgNumbers cursor = new SvgNumbers(raw);
        double[] values = new double[6];
        int count = 0;
        while (true) {
            double value = cursor.number();
            if (Double.isNaN(value)) return new double[0];
            if (count == values.length) values = Arrays.copyOf(values, count * 2);
            values[count++] = value;
            boolean comma = cursor.separator();
            if (cursor.end()) return comma ? new double[0] : Arrays.copyOf(values, count);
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

    /** 虚线偏移可从组继承，直到绘制子图形才知道 pathLength。用 0 和 100 分离长度与百分比两项。 */
    public static String dashOffset(DoubleUnaryOperator sample) {
        double length = sample.applyAsDouble(0);
        double percent = sample.applyAsDouble(100) - length;
        if (!Double.isFinite(length) || !Double.isFinite(percent)) return null;
        if (percent == 0) return Double.toString(length);
        if (length == 0) return percent + "%";
        return "calc(" + length + " + " + percent + "%)";
    }

    private double dimension(double basis) {
        double number = number();
        if (Double.isNaN(number)) return Double.NaN;
        int start = position;
        if (!take('%')) {
            while (Character.isLetter(peek())) position++;
        }
        String unit = text.substring(start, position).toLowerCase(Locale.ROOT);
        double factor = switch (unit) {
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
