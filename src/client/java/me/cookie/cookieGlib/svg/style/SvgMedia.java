package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;

import java.util.Locale;
import java.util.regex.Pattern;

/** 独立 SVG 图片的逻辑视口与显示偏好。默认面向深色聊天界面，不依赖游戏或窗口线程。 */
public record SvgMedia(double width, double height, boolean dark, boolean reducedMotion) {
    private static final Pattern COMPARISON = Pattern.compile("[<>]=?|=");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final int MAX_DEPTH = 8;

    public SvgMedia {
        if (!(width > 0 && height > 0) || !Double.isFinite(width + height)) {
            throw new IllegalArgumentException("invalid media viewport");
        }
    }

    public static SvgMedia image(SvgNode root) {
        var size = SvgViewBox.intrinsicSize(root);
        return new SvgMedia(size.width() > 0 ? size.width() : 128, size.height() > 0 ? size.height() : 128, true, false);
    }

    public boolean matches(String queries) {
        if (queries == null || queries.isBlank()) return true;
        String normalized = SPACE.matcher(queries.toLowerCase(Locale.ROOT)).replaceAll(" ");
        for (String part : SvgNumbers.cssList(normalized, 64)) {
            if (Boolean.TRUE.equals(query(part, 0))) return true;
        }
        return false;
    }

    // 未识别的条件保留未知状态，避免 not 把无效表达式变成命中。
    private Boolean query(String text, int depth) {
        if (depth >= MAX_DEPTH || text.isEmpty()) return null;
        boolean negate = text.startsWith("not ");
        boolean only = text.startsWith("only ");
        if (negate || only) text = text.substring(negate ? 4 : 5).stripLeading();
        boolean typed = !text.startsWith("(");
        if (text.isEmpty() || only && !typed) return null;
        Boolean result = null;
        String connective = null;
        int pos = 0;
        while (pos < text.length()) {
            Boolean value;
            if (pos == 0 && typed) {
                while (pos < text.length() && !Character.isWhitespace(text.charAt(pos))) pos++;
                String type = text.substring(0, pos);
                value = type.equals("all") || type.equals("screen");
            } else {
                if (text.charAt(pos) != '(') return null;
                int close = SvgStyle.delimiter(text, pos + 1, ')', ')');
                if (close == text.length()) return null;
                String condition = text.substring(pos + 1, close).trim();
                value = condition.startsWith("(") || condition.startsWith("not ")
                        ? query(condition, depth + 1) : feature(condition);
                pos = close + 1;
            }
            if (connective == null) result = value;
            else if (connective.equals("and")) {
                if (Boolean.FALSE.equals(value)) result = false;
                else if (value == null && !Boolean.FALSE.equals(result)) result = null;
            } else {
                if (Boolean.TRUE.equals(value)) result = true;
                else if (value == null && !Boolean.TRUE.equals(result)) result = null;
            }
            if (pos == text.length()) break;
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
            String op = text.startsWith("and ", pos) ? "and" : text.startsWith("or ", pos) ? "or" : null;
            if (op == null || typed && op.equals("or") || connective != null && !connective.equals(op)) return null;
            connective = op;
            pos += op.length();
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
            if (pos == text.length()) return null;
        }
        if (negate && result != null) return !result;
        return result;
    }

    private Boolean feature(String condition) {
        int colon = condition.indexOf(':');
        if (colon < 0 && COMPARISON.matcher(condition).find()) return range(condition);
        String key = colon < 0 ? condition : condition.substring(0, colon).trim();
        String value = colon < 0 ? null : condition.substring(colon + 1).trim();
        boolean min = key.startsWith("min-"), max = key.startsWith("max-");
        if (min || max) key = key.substring(4);
        double actual = numeric(key);
        if (!Double.isNaN(actual)) {
            if (value == null) return !min && !max && actual > 0;
            return compare(actual, min ? ">=" : max ? "<=" : "=", number(key, value));
        }
        if (min || max) return null;
        String current = switch (key) {
            case "orientation" -> width > height ? "landscape" : "portrait";
            case "prefers-color-scheme" -> dark ? "dark" : "light";
            case "prefers-reduced-motion" -> reducedMotion ? "reduce" : "no-preference";
            case "prefers-contrast" -> "no-preference";
            case "pointer", "any-pointer", "hover", "any-hover", "forced-colors" -> "none";
            case "color-gamut" -> "srgb";
            case "display-mode" -> "browser";
            case "update" -> "fast";
            default -> null;
        };
        if (current == null) return null;
        return value == null ? !current.equals("none") && !current.equals("no-preference") : current.equals(value);
    }

    private double numeric(String key) {
        return switch (key) {
            case "width" -> width;
            case "height" -> height;
            case "aspect-ratio" -> width / height;
            case "resolution" -> 1;
            case "color", "monochrome", "color-index" -> 0;
            default -> Double.NaN;
        };
    }

    private Boolean range(String text) {
        var matcher = COMPARISON.matcher(text);
        if (!matcher.find()) return null;
        String left = text.substring(0, matcher.start()).trim(), first = matcher.group();
        int start = matcher.end();
        boolean chain = matcher.find();
        String right = text.substring(start, chain ? matcher.start() : text.length()).trim();
        if (!chain && !Double.isNaN(numeric(left))) return compare(numeric(left), first, number(left, right));
        double actual = numeric(right);
        if (Double.isNaN(actual)) return null;
        Boolean ok = compare(number(right, left), first, actual);
        if (!chain || !Boolean.TRUE.equals(ok)) return ok;
        if (first.charAt(0) != matcher.group().charAt(0) || first.equals("=")) return null;
        return compare(actual, matcher.group(), number(right, text.substring(matcher.end()).trim()));
    }

    private static Boolean compare(double left, String operator, double right) {
        if (!Double.isFinite(left) || !Double.isFinite(right)) return null;
        return switch (operator) {
            case ">" -> left > right;
            case "<" -> left < right;
            case ">=" -> left >= right;
            case "<=" -> left <= right;
            default -> left == right;
        };
    }

    private static double number(String key, String value) {
        if (key.equals("width") || key.equals("height")) {
            if (value.endsWith("rem")) value = value.substring(0, value.length() - 3) + "em";
            double length = SvgNumbers.length(value, Double.NaN, Double.NaN, 16);
            if (length != 0 && !value.isEmpty() && Character.isDigit(value.charAt(value.length() - 1))) return Double.NaN;
            return length;
        }
        if (key.equals("resolution")) {
            if (value.endsWith("dppx")) return scalar(value.substring(0, value.length() - 4));
            if (value.endsWith("dpi")) return scalar(value.substring(0, value.length() - 3)) / 96;
            if (value.endsWith("dpcm")) return scalar(value.substring(0, value.length() - 4)) * 2.54 / 96;
            if (value.endsWith("x")) return scalar(value.substring(0, value.length() - 1));
            return Double.NaN;
        }
        int slash = value.indexOf('/');
        if (key.equals("aspect-ratio") && slash > 0) {
            return scalar(value.substring(0, slash)) / scalar(value.substring(slash + 1));
        }
        return scalar(value);
    }

    private static double scalar(String value) {
        SvgNumbers parser = new SvgNumbers(value);
        double n = parser.number();
        return parser.end() ? n : Double.NaN;
    }
}
