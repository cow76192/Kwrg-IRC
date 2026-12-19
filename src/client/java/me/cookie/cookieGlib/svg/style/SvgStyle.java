package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import java.awt.Color;
import java.util.function.BiConsumer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SvgStyle {

    public record Rule(String selector, Map<String, String> declarations, int order, int specificity) {
    }

    public static List<Rule> parseCss(String css, Map<String, SvgCssAnimation.Keyframes> definitions) {
        List<Rule> rules = new ArrayList<>();
        String text = css.replaceAll("(?s)/\\*.*?\\*/", " ");
        blocks(text, (group, body) -> {
            if (group.startsWith("@keyframes") && group.length() > 10 && Character.isWhitespace(group.charAt(10))) {
                String name = group.substring(10).trim();
                var frames = new SvgCssAnimation.Keyframes();
                blocks(body, (offsets, values) -> frames.add(offsets, parseDeclarations(values)));
                definitions.put(name, frames);
            } else if (!group.startsWith("@")) {
                Map<String, String> declarations = Map.copyOf(parseDeclarations(body));
                for (String selector : group.split(",")) {
                    String single = selector.trim();
                    if (!single.isEmpty()) rules.add(new Rule(single, declarations, rules.size(), cssSpecificity(single)));
                }
            }
        });
        return rules;
    }

    private static void blocks(String text, BiConsumer<String, String> consumer) {
        int start = 0;
        while (start < text.length()) {
            int open = text.indexOf('{', start);
            if (open < 0) break;
            int end = open + 1;
            int depth = 1;
            while (depth > 0 && end < text.length()) {
                char ch = text.charAt(end++);
                if (ch == '{') depth++;
                else if (ch == '}') depth--;
            }

            if (depth != 0) break;

            consumer.accept(text.substring(start, open).trim(), text.substring(open + 1, end - 1));
            start = end;
        }
    }

    public static Map<String, String> parseDeclarations(String body) {
        Map<String, String> map = new LinkedHashMap<>();
        if (body == null) {
            return map;
        }
        for (String part : body.split(";")) {
            int colon = part.indexOf(':');
            if (colon <= 0) {
                continue;
            }

            String key = part.substring(0, colon).trim();
            if (!key.startsWith("--")) key = key.toLowerCase(Locale.ROOT);

            String value = part.substring(colon + 1).trim();
            int important = value.toLowerCase(Locale.ROOT).indexOf("!important");
            if (important >= 0) {
                value = value.substring(0, important).trim();
            }

            if (key.isEmpty() || value.isEmpty()) {
                continue;
            }
            map.put(key, value);
        }
        return map;
    }

    public static boolean matches(SvgNode node, String selector) {
        if (node == null || selector == null) {
            return false;
        }

        String value = selector.trim();
        if (value.equals(":root")) return node.parent() == null;

        int pseudo = value.indexOf(':');
        if (pseudo >= 0) {
            value = value.substring(0, pseudo).trim();
        }

        if (value.isEmpty()) {
            return false;
        }

        String[] compounds = value.split("\\s+");
        SvgNode current = node;
        if (!matchCompound(current, compounds[compounds.length - 1])) {
            return false;
        }

        int remaining = compounds.length - 2;
        while (remaining >= 0) {
            SvgNode walk = current.parent();
            SvgNode hit = null;
            while (walk != null) {
                if (matchCompound(walk, compounds[remaining])) {
                    hit = walk;
                    break;
                }
                walk = walk.parent();
            }

            if (hit == null) {
                return false;
            }

            current = hit;
            remaining--;
        }
        return true;
    }

    private static boolean matchCompound(SvgNode node, String compound) {
        if (compound.isEmpty() || compound.equals("*")) {
            return true;
        }

        int i = 0;
        while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
            i++;
        }

        String tag = compound.substring(0, i);
        String id = null;
        List<String> classes = new ArrayList<>();
        while (i < compound.length()) {
            char kind = compound.charAt(i);
            i++;
            int start = i;
            while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                i++;
            }

            String piece = compound.substring(start, i);
            if (kind == '#') {
                id = piece;
            } else {
                classes.add(piece);
            }
        }

        if (!tag.isEmpty() && !tag.equals(node.tag())) {
            return false;
        }

        if (id != null && !id.equals(node.id())) {
            return false;
        }

        if (!classes.isEmpty()) {
            String raw = node.attribute("class");
            if (raw == null) {
                return false;
            }
            List<String> owned = List.of(raw.trim().split("\\s+"));
            if (!owned.containsAll(classes)) {
                return false;
            }
        }
        return true;
    }

    private static int cssSpecificity(String selector) {
        int total = 0;
        for (String compound : selector.trim().split("\\s+")) {
            int ids = 0;
            int classes = 0;
            int tags = 0;
            int i = 0;
            while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                i++;
            }

            if (i > 0) {
                tags = 1;
            }

            while (i < compound.length()) {
                char kind = compound.charAt(i);
                i++;
                while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                    i++;
                }

                if (kind == '#') {
                    ids++;
                } else if (kind == '.') {
                    classes++;
                }
            }
            total += ids * 100 + classes * 10 + tags;
        }
        return total;
    }



    private static final Set<String> INHERITED = Set.of(
            "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "color", "visibility"
    );

    private static final Set<String> PRESENTATION = Set.of(
            "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "color", "visibility",
            "opacity", "display", "clip-path", "mask", "mask-type", "filter", "stop-color", "stop-opacity", "letter-spacing"
    );

    private static final Map<String, Color> NAMED = namedColors();

    // 根样式包含 13 个继承属性，初始容量 32 可避免每个节点创建样式时立刻扩容。
    private final Map<String, String> props = new HashMap<>(32);
    private Map<String, String> variables = Map.of();
    private List<Rule> rules = List.of();

    private static Map<String, Color> namedColors() {
        String[] entries = {
                "black", "000000", "white", "FFFFFF", "red", "FF0000", "lime", "00FF00", "green", "008000",
                "blue", "0000FF", "yellow", "FFFF00", "cyan", "00FFFF", "aqua", "00FFFF", "magenta", "FF00FF",
                "fuchsia", "FF00FF", "silver", "C0C0C0", "gray", "808080", "grey", "808080", "maroon", "800000",
                "olive", "808000", "navy", "000080", "teal", "008080", "purple", "800080", "orange", "FFA500",
                "pink", "FFC0CB", "brown", "A52A2A", "gold", "FFD700", "violet", "EE82EE", "indigo", "4B0082",
                "tomato", "FF6347", "coral", "FF7F50", "salmon", "FA8072", "crimson", "DC143C", "khaki", "F0E68C",
                "wheat", "F5DEB3", "tan", "D2B48C", "azure", "F0FFFF", "beige", "F5F5DC", "ivory", "FFFFF0",
                "whitesmoke", "F5F5F5", "lightgray", "D3D3D3", "lightgrey", "D3D3D3", "darkgray", "A9A9A9",
                "darkgrey", "A9A9A9", "skyblue", "87CEEB", "lightblue", "ADD8E6", "royalblue", "4169E1",
                "steelblue", "4682B4", "dodgerblue", "1E90FF", "deepskyblue", "00BFFF", "slateblue", "6A5ACD",
                "midnightblue", "191970", "seagreen", "2E8B57", "forestgreen", "228B22", "springgreen", "00FF7F",
                "yellowgreen", "9ACD32", "olivedrab", "6B8E23", "orangered", "FF4500", "firebrick", "B22222",
                "darkorange", "FF8C00", "darkred", "8B0000", "darkgreen", "006400", "darkblue", "00008B",
                "goldenrod", "DAA520", "turquoise", "40E0D0", "orchid", "DA70D6", "plum", "DDA0DD",
                "chocolate", "D2691E", "peru", "CD853F", "sienna", "A0522D", "mintcream", "F5FFFA"
        };
        Map<String, Color> map = new HashMap<>(entries.length);
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], new Color(Integer.parseInt(entries[i + 1], 16)));
        }
        return Map.copyOf(map);
    }

    private SvgStyle() {
    }

    public SvgStyle copy() {
        SvgStyle copy = new SvgStyle();
        copy.props.putAll(props);
        copy.variables = variables;
        copy.rules = rules;
        return copy;
    }

    public static SvgStyle root() {
        SvgStyle style = new SvgStyle();
        style.props.put("fill", "black");
        style.props.put("fill-opacity", "1");
        style.props.put("fill-rule", "nonzero");
        style.props.put("stroke", "none");
        style.props.put("stroke-width", "1");
        style.props.put("stroke-opacity", "1");
        style.props.put("stroke-linecap", "butt");
        style.props.put("stroke-linejoin", "miter");
        style.props.put("font-size", "12");
        style.props.put("font-family", "SansSerif");
        style.props.put("text-anchor", "start");
        style.props.put("visibility", "visible");
        style.props.put("color", "black");
        return style;
    }

    public static SvgStyle of(SvgStyle parent, SvgNode node, List<Rule> rules, Map<String, String> overrides) {
        SvgStyle style = new SvgStyle();
        if (rules != null) style.rules = rules;
        for (Map.Entry<String, String> entry : parent.props.entrySet()) {
            if (INHERITED.contains(entry.getKey())) {
                style.props.put(entry.getKey(), entry.getValue());
            }
        }

        boolean hasCustom = false;
        boolean hasVar = false;
        for (Map.Entry<String, String> entry : node.attributes().entrySet()) {
            String key = entry.getKey();
            if (PRESENTATION.contains(key)) {
                String value = entry.getValue();
                style.props.put(key, value);
                if (value.contains("var(")) hasVar = true;
            }
        }

        if (rules != null && !rules.isEmpty()) {
            List<Rule> matched = null;
            for (Rule rule : rules) {
                if (matches(node, rule.selector())) {
                    if (matched == null) matched = new ArrayList<>();
                    matched.add(rule);
                }
            }

            if (matched != null) {
                // 使用稳定排序，让优先级相同的规则在多个 style 元素之间保持文档顺序。
                if (matched.size() > 1) matched.sort(java.util.Comparator.comparingInt(Rule::specificity));
                for (Rule rule : matched) {
                    for (Map.Entry<String, String> entry : rule.declarations().entrySet()) {
                        String key = entry.getKey(), value = entry.getValue();
                        style.props.put(key, value);
                        if (key.startsWith("--")) hasCustom = true;
                        else if (value.contains("var(")) hasVar = true;
                    }
                }
            }
        }

        String inline = node.attribute("style");
        if (inline != null) {
            for (Map.Entry<String, String> entry : parseDeclarations(inline).entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                style.props.put(key, value);
                if (key.startsWith("--")) hasCustom = true;
                else if (value.contains("var(")) hasVar = true;
            }
        }

        if (overrides != null && !overrides.isEmpty()) {
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                style.props.put(key, value);
                if (key.startsWith("--")) hasCustom = true;
                else if (value != null && value.contains("var(")) hasVar = true;
            }
        }
        // 继承自父节点的属性已展开变量，当前节点无自定义属性和 var() 时直接跳过变量替换。
        style.variables = hasCustom ? SvgVariables.resolve(style.props, parent.variables) : parent.variables;
        if (hasVar) {
            style.props.replaceAll((key, value) -> {
                String resolved = SvgVariables.substitute(value, style.variables);
                return resolved == null && INHERITED.contains(key) ? parent.get(key) : resolved;
            });
            style.props.values().removeIf(java.util.Objects::isNull);
        }
        return style;
    }

    // 渐变、遮罩等引用资源从定义处继承变量，不能使用引用图形的局部变量。
    public static SvgStyle definition(SvgNode node, List<Rule> rules) {
        SvgStyle parent = node.parent() == null ? root() : definition(node.parent(), rules);
        return of(parent, node, rules, Map.of());
    }

    public List<Rule> rules() {
        return rules;
    }

    public String get(String key) {
        return props.get(key);
    }

    public String get(String key, String fallback) {
        String value = props.get(key);
        return value == null ? fallback : value;
    }

    public float number(String key, float fallback) {
        return parseNumber(props.get(key), fallback);
    }

    public float opacity(String key, float fallback) {
        String value = props.get(key);
        if (value == null) return fallback;
        String trimmed = value.trim();
        float parsed = trimmed.endsWith("%")
                ? parseNumber(trimmed.substring(0, trimmed.length() - 1), fallback * 100.0f) / 100.0f
                : parseNumber(trimmed, fallback);
        return Math.clamp(parsed, 0.0f, 1.0f);
    }

    public boolean visible() {
        if ("none".equals(props.get("display"))) {
            return false;
        }
        String visibility = props.get("visibility");
        return visibility == null || (!"hidden".equals(visibility) && !"collapse".equals(visibility));
    }

    public Color color(String key, Color fallback) {
        String raw = props.get(key);
        if ("currentColor".equals(raw)) {
            raw = props.get("color");
        }
        Color parsed = parseColor(raw);
        return parsed == null ? fallback : parsed;
    }

    public Map<String, String> props() {
        return props;
    }

    public static float parseNumber(String raw, float fallback) {
        return (float) SvgNumbers.length(raw, 100, fallback);
    }

    public static Color parseColor(String raw) {
        if (raw == null) {
            return null;
        }

        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.equals("none") || value.equals("transparent")) {
            return null;
        }

        if (value.startsWith("#")) {
            return parseHex(value.substring(1));
        }

        if (value.startsWith("rgb")) {
            return parseRgb(value);
        }
        return NAMED.get(value);
    }

    private static Color parseHex(String hex) {
        try {
            int len = hex.length();
            if (len == 3 || len == 4) {
                int r = Character.digit(hex.charAt(0), 16) * 17;
                int g = Character.digit(hex.charAt(1), 16) * 17;
                int b = Character.digit(hex.charAt(2), 16) * 17;
                int a = len == 4 ? Character.digit(hex.charAt(3), 16) * 17 : 255;
                return (r | g | b | a) < 0 ? null : new Color(r, g, b, a);
            }

            if (len == 6) return new Color((int) Long.parseUnsignedLong(hex, 16));
            if (len == 8) {
                long p = Long.parseUnsignedLong(hex, 16);
                return new Color((int) ((p >> 24) & 0xFF), (int) ((p >> 16) & 0xFF),
                        (int) ((p >> 8) & 0xFF), (int) (p & 0xFF));
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    private static Color parseRgb(String raw) {
        int open = raw.indexOf('(');
        int close = raw.lastIndexOf(')');
        if (open < 0 || close <= open) {
            return null;
        }

        String[] parts = raw.substring(open + 1, close).replace("/", " ").split("[, ]+");
        float[] channels = {0.0f, 0.0f, 0.0f, 1.0f};
        int count = 0;
        for (String part : parts) {
            String token = part.trim();
            if (token.isEmpty() || count >= 4) {
                continue;
            }

            if (token.endsWith("%")) {
                float ratio = parseNumber(token.substring(0, token.length() - 1), 0.0f) / 100.0f;
                channels[count] = count < 3 ? ratio * 255.0f : ratio;
            } else {
                channels[count] = parseNumber(token, 0.0f);
            }
            count++;
        }

        if (count < 3) {
            return null;
        }
        return new Color(clamp255(channels[0]), clamp255(channels[1]), clamp255(channels[2]), clamp255(channels[3] * 255.0f));
    }

    private static int clamp255(float value) {
        return Math.round(Math.clamp(value, 0.0f, 255.0f));
    }
}
