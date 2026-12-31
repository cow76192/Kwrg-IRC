package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNumbers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 合并 CSS 动画简写和各个长属性。多个动画按名称列表的长度循环匹配参数。 */
public final class SvgAnimationList {
    private static final int LIMIT = 32;
    private static final List<String> PROPERTIES = List.of("animation-name", "animation-duration",
            "animation-timing-function", "animation-delay", "animation-iteration-count",
            "animation-direction", "animation-fill-mode", "animation-play-state");

    private SvgAnimationList() {}

    public static void reset(Map<String, String> properties) {
        for (String key : PROPERTIES) properties.remove(key);
    }

    public static List<String> resolve(Map<String, String> properties) {
        String raw = properties.get("animation");
        if (raw == null && !properties.containsKey("animation-name")) return List.of();
        List<String> base = SvgNumbers.cssList(raw, LIMIT);
        if (PROPERTIES.stream().noneMatch(properties::containsKey)) return base;
        List<String[]> specs = new ArrayList<>();
        for (String item : base) {
            String[] spec = parse(item);
            if (spec != null) specs.add(spec);
        }
        List<List<String>> overrides = new ArrayList<>(PROPERTIES.size());
        for (String key : PROPERTIES) overrides.add(SvgNumbers.cssList(properties.get(key), LIMIT));
        int count = overrides.getFirst().isEmpty() ? specs.size() : overrides.getFirst().size();
        List<String> result = new ArrayList<>(count);
        int total = 0;
        for (int i = 0; i < count; i++) {
            String[] spec = specs.isEmpty() ? defaults() : specs.get(i % specs.size()).clone();
            for (int j = 0; j < spec.length; j++) {
                List<String> values = overrides.get(j);
                if (!values.isEmpty()) spec[j] = values.get(i % values.size());
                total += spec[j].length();
            }
            if (total > 65536) return List.of();
            result.add(String.join(" ", spec));
        }
        return List.copyOf(result);
    }

    private static String[] defaults() {
        return new String[]{"none", "0s", "ease", "0s", "1", "normal", "none", "running"};
    }

    static String[] parse(String shorthand) {
        String[] values = defaults();
        int used = 0;
        SvgNumbers tokens = new SvgNumbers(shorthand);
        while (!tokens.end()) {
            String token = tokens.component();
            if (token.isEmpty()) return null;
            String lower = token.toLowerCase(Locale.ROOT);
            int property = switch (lower) {
                case "linear", "ease", "ease-in", "ease-out", "ease-in-out", "step-start", "step-end" -> 2;
                case "infinite" -> 4;
                case "normal", "reverse", "alternate", "alternate-reverse" -> 5;
                case "none", "forwards", "backwards", "both" -> 6;
                case "running", "paused" -> 7;
                default -> {
                    if (lower.startsWith("steps(") || lower.startsWith("cubic-bezier(")) yield 2;
                    SvgNumbers number = new SvgNumbers(token);
                    if (!Double.isFinite(number.number())) yield 0;
                    if (number.end()) yield 4;
                    if (!lower.endsWith("s")) yield -1;
                    yield (used & 2) == 0 ? 1 : 3;
                }
            };
            if (property < 0) return null;
            if ((used & (1 << property)) != 0) {
                if ((used & 1) != 0 || property == 1 || property == 3 || property == 4) return null;
                property = 0;
            }
            if (property == 0 && token.length() >= 2 && (token.charAt(0) == '"' || token.charAt(0) == '\'')
                    && token.charAt(0) == token.charAt(token.length() - 1)) {
                token = token.substring(1, token.length() - 1);
            }
            values[property] = property == 0 ? token : lower;
            used |= 1 << property;
        }
        return values;
    }
}
