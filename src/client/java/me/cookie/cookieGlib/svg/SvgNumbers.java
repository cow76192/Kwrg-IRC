package me.cookie.cookieGlib.svg;

import java.util.Arrays;
import java.util.Locale;

/** Cursor shared by SVG grammars. Callers decide where separators and units are legal. */
public final class SvgNumbers {
    private final String text;
    private int position;

    public SvgNumbers(String text) {
        this.text = text;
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

    // A sign or a second decimal point can start the next number without a comma.
    public double number() {
        int start = position;
        if (!take('-')) take('+');
        boolean integer = digits();
        if (take('.')) {
            if (!digits()) return Double.NaN;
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
        if (raw == null || raw.isBlank()) return fallback;
        SvgNumbers cursor = new SvgNumbers(raw.trim());
        double number = cursor.number();
        if (Double.isNaN(number)) return fallback;
        String unit = cursor.text.substring(cursor.position).toLowerCase(Locale.ROOT);
        double factor = switch (unit) {
            case "", "px" -> 1;
            case "%" -> basis / 100;
            case "in" -> 96;
            case "cm" -> 96 / 2.54;
            case "mm" -> 96 / 25.4;
            case "q" -> 96 / 101.6;
            case "pt" -> 96 / 72.0;
            case "pc" -> 16;
            default -> Double.NaN;
        };
        double value = number * factor;
        return Math.abs(value) <= Float.MAX_VALUE ? value : fallback;
    }
}
