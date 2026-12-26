package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.ToDoubleFunction;

public final class SvgStyle {
    public static final int MAX_RULES = 512;
    private static final int MAX_DECLARATIONS = 256;

    public record Rule(String selector, Map<String, String> declarations, Map<String, String> important,
                       int order, int specificity, List<String> tokens) {
        public Rule {
            tokens = List.copyOf(tokens);
        }

        public Rule(String selector, Map<String, String> declarations, Map<String, String> important,
                    int order, int specificity) {
            this(selector, declarations, important, order, specificity, selectorTokens(selector));
        }
    }

    public static List<Rule> parseCss(String css, Map<String, SvgCssAnimation.Keyframes> definitions) {
        List<Rule> rules = new ArrayList<>();
        String text = stripComments(css);
        blocks(text, (group, body) -> {
            if (group.startsWith("@keyframes") && group.length() > 10 && Character.isWhitespace(group.charAt(10))) {
                if (definitions.size() >= MAX_RULES) return;
                String name = group.substring(10).trim();
                var frames = new SvgCssAnimation.Keyframes();
                blocks(body, (offsets, values) -> frames.add(offsets, parseDeclarations(values)));
                definitions.put(name, frames);
            } else if (!group.startsWith("@") && rules.size() < MAX_RULES) {
                Map<String, String> normal = new LinkedHashMap<>();
                Map<String, String> important = new LinkedHashMap<>();
                parseDeclarations(body, normal, important);
                if (normal.isEmpty() && important.isEmpty()) return;
                Map<String, String> declarations = Map.copyOf(normal);
                Map<String, String> importantDecls = Map.copyOf(important);
                // 去重同块内的重复选择器并限制总规则数，防止重复选择器 × 声明放大单帧样式开销。
                Set<String> seen = new java.util.HashSet<>();
                for (String selector : group.split(",")) {
                    if (rules.size() >= MAX_RULES) break;
                    String single = selector.trim();
                    if (!single.isEmpty() && seen.add(single)) {
                        List<String> tokens = selectorTokens(single);
                        if (!tokens.isEmpty()) {
                            rules.add(new Rule(single, declarations, importantDecls, rules.size(), cssSpecificity(tokens), tokens));
                        }
                    }
                }
            }
        });
        return rules;
    }

    // 线性扫描移除 CSS 注释（未闭合的 /* 按 CSS 规范剥离至文末），避免正则回溯。
    private static String stripComments(String css) {
        int start = css.indexOf("/*");
        if (start < 0) return css;
        StringBuilder out = new StringBuilder(css.length());
        int pos = 0;
        while (start >= 0) {
            out.append(css, pos, start).append(' ');
            int end = css.indexOf("*/", start + 2);
            if (end < 0) return out.toString();
            pos = end + 2;
            start = css.indexOf("/*", pos);
        }
        return out.append(css, pos, css.length()).toString();
    }

    private static void blocks(String text, BiConsumer<String, String> consumer) {
        int start = 0;
        while (start < text.length()) {
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) start++;
            if (start >= text.length()) break;
            int open = text.indexOf('{', start);
            if (open < 0) break;
            // 跳过以分号结尾的语句型 at-rule（如 @charset、@import、@namespace），避免吞掉后一条规则。
            if (text.charAt(start) == '@') {
                int semi = text.indexOf(';', start);
                if (semi >= 0 && semi < open) {
                    start = semi + 1;
                    continue;
                }
            }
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
        Map<String, String> normal = new LinkedHashMap<>();
        Map<String, String> important = new LinkedHashMap<>();
        parseDeclarations(body, normal, important);
        normal.putAll(important);
        return normal;
    }

    private static void parseDeclarations(String body, Map<String, String> normal, Map<String, String> important) {
        if (body == null) {
            return;
        }
        int count = 0;
        for (String part : body.split(";")) {
            if (count >= MAX_DECLARATIONS) break;
            int colon = part.indexOf(':');
            if (colon <= 0) {
                continue;
            }

            String key = part.substring(0, colon).trim();
            if (!key.startsWith("--")) key = key.toLowerCase(Locale.ROOT);

            String value = part.substring(colon + 1).trim();
            boolean isImportant = false;
            int bang = value.lastIndexOf('!');
            if (bang >= 0 && "important".equalsIgnoreCase(value.substring(bang + 1).trim())) {
                value = value.substring(0, bang).trim();
                isImportant = true;
            }

            if (key.isEmpty() || value.isEmpty()) {
                continue;
            }
            count++;
            if (isImportant) {
                important.put(key, value);
            } else {
                normal.put(key, value);
            }
        }
    }

    public static boolean matches(SvgNode node, String selector) {
        return matches(node, selectorTokens(selector));
    }

    // 解析时保留子组合符，避免每帧为每个节点重复切分同一条规则。
    private static List<String> selectorTokens(String selector) {
        if (selector == null || selector.isBlank()) return List.of();
        String[] tokens = selector.replace(">", " > ").trim().split("\\s+");
        for (int i = 0; i < tokens.length; i++) {
            if (">".equals(tokens[i]) && (i == 0 || i == tokens.length - 1 || ">".equals(tokens[i - 1]))) {
                return List.of();
            }
        }
        return List.of(tokens);
    }

    private static boolean matches(SvgNode node, List<String> tokens) {
        if (tokens.isEmpty()) return false;
        int last = tokens.size() - 1;
        while (last >= 0) {
            // 连续的 > 必须逐级匹配。后代组合符左侧的整组匹配失败时，继续尝试更远的祖先。
            int first = last;
            while (first >= 2 && ">".equals(tokens.get(first - 1))) first -= 2;
            while (true) {
                if (node == null) return false;
                SvgNode current = node;
                int i = last;
                while (i >= first && current != null && matchCompound(current, tokens.get(i))) {
                    current = current.parent();
                    i -= 2;
                }
                if (i < first) {
                    node = current;
                    break;
                }
                if (last == tokens.size() - 1) return false;
                node = node.parent();
            }
            last = first - 1;
        }
        return true;
    }

    private static boolean matchCompound(SvgNode node, String compound) {
        if (compound.isEmpty()) {
            return false;
        }
        int colon = compound.indexOf(':');
        if (colon >= 0) {
            // 仅支持 :root 伪类；其他未实现伪类（如 :hover、:not()）按不匹配处理，避免误套样式。
            if (!":root".equalsIgnoreCase(compound.substring(colon)) || node.parent() != null) {
                return false;
            }
            compound = compound.substring(0, colon);
            if (compound.isEmpty()) {
                return true;
            }
        }
        if (compound.equals("*")) {
            return true;
        }

        int i = 0;
        while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
            i++;
        }

        String tag = compound.substring(0, i);
        if (!tag.isEmpty() && !"*".equals(tag) && !tag.equalsIgnoreCase(node.tag())) {
            return false;
        }

        List<String> classes = null;
        while (i < compound.length()) {
            char kind = compound.charAt(i++);
            int start = i;
            while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                i++;
            }

            String piece = compound.substring(start, i);
            if (piece.isEmpty()) return false;
            if (kind == '#') {
                if (!piece.equals(node.id())) return false;
            } else {
                if (classes == null) classes = new ArrayList<>();
                classes.add(piece);
            }
        }

        if (classes != null) {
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

    private static int cssSpecificity(List<String> tokens) {
        int ids = 0;
        int classes = 0;
        int tags = 0;
        for (String compound : tokens) {
            if (">".equals(compound)) continue;
            int colon = compound.indexOf(':');
            if (colon >= 0) {
                classes++;
                compound = compound.substring(0, colon);
            }
            int i = 0;
            while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                i++;
            }
            if (i > 0 && !compound.regionMatches(0, "*", 0, i)) {
                tags++;
            }
            while (i < compound.length()) {
                char kind = compound.charAt(i++);
                while (i < compound.length() && compound.charAt(i) != '.' && compound.charAt(i) != '#') {
                    i++;
                }
                if (kind == '#') {
                    ids++;
                } else if (kind == '.') {
                    classes++;
                }
            }
        }
        return (Math.min(ids, 1023) << 20) | (Math.min(classes, 1023) << 10) | Math.min(tags, 1023);
    }



    private static final Set<String> INHERITED = Set.of(
            "fill", "fill-opacity", "fill-rule", "clip-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "letter-spacing",
            "color", "visibility", "paint-order", "color-interpolation", "color-interpolation-filters"
    );

    private static final Map<String, String> INITIAL = Map.ofEntries(
            Map.entry("fill", "black"),
            Map.entry("fill-opacity", "1"),
            Map.entry("fill-rule", "nonzero"),
            Map.entry("clip-rule", "nonzero"),
            Map.entry("stroke", "none"),
            Map.entry("stroke-width", "1"),
            Map.entry("stroke-opacity", "1"),
            Map.entry("stroke-linecap", "butt"),
            Map.entry("stroke-linejoin", "miter"),
            Map.entry("font-size", "12"),
            Map.entry("font-family", "SansSerif"),
            Map.entry("text-anchor", "start"),
            Map.entry("visibility", "visible"),
            Map.entry("paint-order", "normal"),
            Map.entry("color-interpolation", "sRGB"),
            Map.entry("color-interpolation-filters", "linearRGB"),
            Map.entry("color", "black")
    );

    private static final Set<String> PRESENTATION = Set.of(
            "fill", "fill-opacity", "fill-rule", "clip-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "color", "visibility",
            "opacity", "display", "overflow", "transform", "clip-path", "mask", "mask-type", "filter", "letter-spacing",
            "stop-color", "stop-opacity", "flood-color", "flood-opacity", "color-interpolation-filters", "vector-effect",
            "paint-order", "color-interpolation"
    );

    private static final Map<String, Color> NAMED = namedColors();

    // 初始容量 32 可避免复制根样式继承属性时立刻扩容。
    private final Map<String, String> props = new HashMap<>(32);
    private Set<String> important = Set.of();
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
        copy.important = important;
        copy.variables = variables;
        copy.rules = rules;
        return copy;
    }

    public static SvgStyle root() {
        SvgStyle style = new SvgStyle();
        style.props.putAll(INITIAL);
        return style;
    }

    private static boolean isCssWideKeyword(String value) {
        if (value == null) return false;
        String trimmed = value.trim();
        return "inherit".equalsIgnoreCase(trimmed)
                || "initial".equalsIgnoreCase(trimmed)
                || "unset".equalsIgnoreCase(trimmed);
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
        boolean hasKeyword = false;
        for (Map.Entry<String, String> entry : node.attributes().entrySet()) {
            String key = entry.getKey();
            if ("patterntransform".equals(key) && "pattern".equals(node.tag())) key = "transform";
            if (PRESENTATION.contains(key)) {
                String value = entry.getValue();
                style.props.put(key, value);
                if (SvgVariables.containsVar(value)) hasVar = true;
                else if (isCssWideKeyword(value)) hasKeyword = true;
            }
        }

        List<Rule> matched = null;
        boolean hasRuleImportant = false;
        if (rules != null && !rules.isEmpty()) {
            for (Rule rule : rules) {
                if (matches(node, rule.tokens())) {
                    if (matched == null) matched = new ArrayList<>();
                    matched.add(rule);
                    if (!rule.important().isEmpty()) hasRuleImportant = true;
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
                        else if (SvgVariables.containsVar(value)) hasVar = true;
                        else if (isCssWideKeyword(value)) hasKeyword = true;
                    }
                }
            }
        }

        Map<String, String> inlineImportant = null;
        String inline = node.attribute("style");
        if (inline != null) {
            Map<String, String> inlineNormal = new LinkedHashMap<>();
            inlineImportant = new LinkedHashMap<>();
            parseDeclarations(inline, inlineNormal, inlineImportant);
            for (Map.Entry<String, String> entry : inlineNormal.entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                style.props.put(key, value);
                if (key.startsWith("--")) hasCustom = true;
                else if (SvgVariables.containsVar(value)) hasVar = true;
                else if (isCssWideKeyword(value)) hasKeyword = true;
            }
        }

        // !important 声明按层叠规则覆盖普通样式表与普通内联声明，并记录最终生效集合供 CSS 动画避让。
        Set<String> importantKeys = null;
        if (hasRuleImportant) {
            for (Rule rule : matched) {
                if (rule.important().isEmpty()) continue;
                for (Map.Entry<String, String> entry : rule.important().entrySet()) {
                    String key = entry.getKey(), value = entry.getValue();
                    style.props.put(key, value);
                    if (key.startsWith("--")) {
                        hasCustom = true;
                    } else {
                        if (importantKeys == null) importantKeys = new HashSet<>();
                        importantKeys.add(key);
                        if (SvgVariables.containsVar(value)) hasVar = true;
                        else if (isCssWideKeyword(value)) hasKeyword = true;
                    }
                }
            }
        }
        if (inlineImportant != null && !inlineImportant.isEmpty()) {
            for (Map.Entry<String, String> entry : inlineImportant.entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                style.props.put(key, value);
                if (key.startsWith("--")) {
                    hasCustom = true;
                } else {
                    if (importantKeys == null) importantKeys = new HashSet<>();
                    importantKeys.add(key);
                    if (SvgVariables.containsVar(value)) hasVar = true;
                    else if (isCssWideKeyword(value)) hasKeyword = true;
                }
            }
        }
        if (importantKeys != null) {
            style.important = Set.copyOf(importantKeys);
        }

        if (overrides != null && !overrides.isEmpty()) {
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                style.props.put(key, value);
                if (key.startsWith("--")) hasCustom = true;
                else if (SvgVariables.containsVar(value)) hasVar = true;
                else if (isCssWideKeyword(value)) hasKeyword = true;
            }
        }
        // 继承自父节点的属性已展开变量，当前节点无自定义属性和 var() 时直接跳过变量替换。
        style.variables = hasCustom ? SvgVariables.resolve(style.props, parent.variables) : parent.variables;
        if (hasVar) {
            boolean[] resolvedKeyword = {hasKeyword};
            style.props.replaceAll((key, value) -> {
                String resolved = SvgVariables.substitute(value, style.variables);
                if (resolved == null) return INHERITED.contains(key) ? parent.get(key) : INITIAL.get(key);
                if (isCssWideKeyword(resolved)) resolvedKeyword[0] = true;
                return resolved;
            });
            style.props.values().removeIf(java.util.Objects::isNull);
            hasKeyword = resolvedKeyword[0];
        }
        if (hasKeyword) {
            var it = style.props.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                String trimmed = entry.getValue().trim();
                boolean useInherited;
                if ("inherit".equalsIgnoreCase(trimmed)) {
                    useInherited = true;
                } else if ("initial".equalsIgnoreCase(trimmed)) {
                    useInherited = false;
                } else if ("unset".equalsIgnoreCase(trimmed)) {
                    useInherited = INHERITED.contains(entry.getKey());
                } else {
                    continue;
                }
                String replacement = useInherited ? parent.get(entry.getKey()) : INITIAL.get(entry.getKey());
                if (replacement == null) it.remove();
                else entry.setValue(replacement);
            }
        }
        // color 自身取 currentColor 时按 CSS 规范等价于继承父级计算色，避免 fill/stroke 再引用到字面量。
        String colorVal = style.props.get("color");
        if (colorVal != null && "currentcolor".equalsIgnoreCase(colorVal.trim())) {
            String parentColor = parent.get("color");
            if (parentColor == null) style.props.remove("color");
            else style.props.put("color", parentColor);
        }
        // 字号自身的百分比和 em 都相对于父级，几何属性则使用本节点的计算字号。
        String size = style.get("font-size");
        if (size != null && (size.indexOf('%') >= 0 || usesEm(size))) {
            double parentSize = parent.number("font-size", 12);
            style.props.put("font-size", Double.toString(SvgNumbers.length(size, parentSize, parentSize, parentSize)));
        }
        return style;
    }

    /** 先计算级联和继承，再采样 SMIL。长度基准为 null 时仅计算静态样式。 */
    public static SvgStyle sampled(SvgStyle parent, SvgNode node, List<Rule> rules, long timeMs,
                                   ToDoubleFunction<String> lengthBasis) {
        SvgStyle inherited = parent != null ? parent : node.parent() == null ? root() : definition(node.parent(), rules);
        SvgStyle base = of(inherited, node, rules, Map.of());
        if (lengthBasis == null) return base;

        var overrides = SvgAnimation.overrides(node, timeMs,
                key -> "font-size".equals(key) ? inherited.number("font-size", 12) : lengthBasis.applyAsDouble(key), base);
        // 离散动画和 set 可能直接返回百分比字号、全局关键字或 color:currentColor，需要与静态声明一样换算。
        for (var entry : overrides.entrySet()) {
            String val = entry.getValue();
            if (entry.getKey().startsWith("--") || SvgVariables.containsVar(val)
                    || ("font-size".equals(entry.getKey()) && val != null && (val.indexOf('%') >= 0 || usesEm(val)))
                    || isCssWideKeyword(val)
                    || ("color".equals(entry.getKey()) && val != null && "currentcolor".equalsIgnoreCase(val.trim()))) {
                return of(inherited, node, rules, overrides);
            }
        }
        base.props.putAll(overrides);
        return base;
    }

    // 渐变、遮罩等引用资源从定义处继承变量，不能使用引用图形的局部变量。
    public static SvgStyle definition(SvgNode node, List<Rule> rules) {
        return definition(node, rules, Map.of());
    }

    public static SvgStyle definition(SvgNode node, List<Rule> rules, Map<String, String> overrides) {
        SvgStyle parent = node.parent() == null ? root() : definition(node.parent(), rules);
        return of(parent, node, rules, overrides);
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

    /** 判断属性是否由当前节点层叠中的 !important 声明胜出，用于阻止 CSS 动画覆盖。 */
    public boolean isImportant(String key) {
        return !important.isEmpty() && important.contains(key);
    }

    public Set<String> important() {
        return important;
    }

    /** 返回只读的局部变换。级联结果与原始属性相同时复用解析阶段缓存的矩阵。 */
    public AffineTransform readTransform(SvgNode node) {
        String raw = get("transform");
        if (raw == null || "none".equalsIgnoreCase(raw)) return null;
        AffineTransform transform = raw.equals(node.attribute("transform")) ? node.readTransform() : SvgTransform.parse(raw);
        return transform != null ? transform : SvgCssAnimation.parseTransform(raw);
    }

    public float number(String key, float fallback) {
        return parseNumber(props.get(key), fallback);
    }

    private static boolean usesEm(String value) {
        for (int i = 1; i < value.length(); i++) {
            if ((value.charAt(i) == 'm' || value.charAt(i) == 'M')
                    && (value.charAt(i - 1) == 'e' || value.charAt(i - 1) == 'E')) return true;
        }
        return false;
    }

    public double length(String raw, double basis, double fallback) {
        return SvgNumbers.length(raw, basis, fallback, raw != null && usesEm(raw) ? number("font-size", 12) : Double.NaN);
    }

    public float opacity(String key, float fallback) {
        String value = props.get(key);
        if (value == null) return fallback;
        double parsed = SvgNumbers.length(value.trim(), 1.0, fallback);
        return (float) Math.clamp(parsed, 0.0, 1.0);
    }

    /** 判断节点是否处于渲染树中；display:none 会裁掉整棵子树。 */
    public boolean displayed() {
        String display = props.get("display");
        return display == null || !"none".equalsIgnoreCase(display.trim());
    }

    public boolean nonScalingStroke() {
        return "non-scaling-stroke".equalsIgnoreCase(get("vector-effect", "none").trim());
    }

    // 未列出的步骤按默认顺序补在末尾。标记不影响填充和描边的相对顺序。
    public boolean strokeFirst() {
        String order = get("paint-order", "normal").trim();
        if ("normal".equalsIgnoreCase(order)) return false;
        boolean stroke = false, fill = false, markers = false;
        for (String step : order.toLowerCase(Locale.ROOT).split("\\s+", 4)) {
            switch (step) {
                case "stroke" -> {
                    if (stroke || fill) return false;
                    stroke = true;
                }
                case "fill" -> {
                    if (fill) return false;
                    fill = true;
                }
                case "markers" -> {
                    if (markers) return false;
                    markers = true;
                }
                default -> { return false; }
            }
        }
        return stroke;
    }

    /** 判断当前叶节点自身是否可见；visibility:hidden 仅隐藏自身，不阻止子元素通过 visibility:visible 显示。 */
    public boolean visible() {
        if (!displayed()) {
            return false;
        }
        String visibility = props.get("visibility");
        if (visibility == null) return true;
        String trimmed = visibility.trim();
        return !"hidden".equalsIgnoreCase(trimmed) && !"collapse".equalsIgnoreCase(trimmed);
    }

    public Color color(String key, Color fallback) {
        String raw = props.get(key);
        if (raw != null && "currentcolor".equalsIgnoreCase(raw.trim())) {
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
        if (value.isEmpty() || value.equals("none")) {
            return null;
        }
        if (value.equals("transparent")) {
            return new Color(0, 0, 0, 0);
        }

        if (value.startsWith("#")) {
            return parseHex(value.substring(1));
        }

        if (value.startsWith("rgb(") || value.startsWith("rgba(")) {
            return parseRgb(value);
        }
        if (value.startsWith("hsl(") || value.startsWith("hsla(")) {
            return parseHsl(value);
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
        if (open < 0 || close != raw.length() - 1 || close <= open) {
            return null;
        }

        String[] parts = raw.substring(open + 1, close).replace("/", " ").split("[,\\s]+");
        float[] channels = {0.0f, 0.0f, 0.0f, 1.0f};
        int count = 0;
        for (String part : parts) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (count >= 4) {
                return null;
            }
            float parsed;
            if (token.endsWith("%")) {
                float ratio = parseNumber(token.substring(0, token.length() - 1), Float.NaN) / 100.0f;
                if (!Float.isFinite(ratio)) return null;
                parsed = count < 3 ? ratio * 255.0f : ratio;
            } else {
                parsed = parseNumber(token, Float.NaN);
                if (!Float.isFinite(parsed)) return null;
            }
            channels[count++] = parsed;
        }

        if (count < 3) {
            return null;
        }
        return new Color(clamp255(channels[0]), clamp255(channels[1]), clamp255(channels[2]), clamp255(channels[3] * 255.0f));
    }

    private static Color parseHsl(String raw) {
        if (!raw.endsWith(")")) return null;
        String body = raw.substring(raw.indexOf('(') + 1, raw.length() - 1).trim();
        boolean legacy = body.indexOf(',') >= 0;
        int slash = body.indexOf('/');
        if (legacy && slash >= 0) return null;
        String components = slash < 0 ? body : body.substring(0, slash).trim();
        String[] parts = components.split(legacy ? "," : "\\s+", 5);
        if (parts.length != 3 && !(legacy && parts.length == 4)) return null;
        double hue = hueDegrees(parts[0].trim(), legacy);
        double saturation = hslFraction(parts[1].trim(), legacy, false);
        double lightness = hslFraction(parts[2].trim(), legacy, false);
        double alpha = slash >= 0 ? hslFraction(body.substring(slash + 1).trim(), false, true)
                : parts.length == 4 ? hslFraction(parts[3].trim(), true, true) : 1;
        if (!Double.isFinite(hue + saturation + lightness + alpha)) return null;

        // 色相按 360 度循环，三个通道在同一条色相曲线上相差 120 度。
        double h = ((hue % 360 + 360) % 360) / 30;
        double amplitude = saturation * Math.min(lightness, 1 - lightness);
        return new Color(hslChannel(h, lightness, amplitude), hslChannel(h + 8, lightness, amplitude),
                hslChannel(h + 4, lightness, amplitude), (int) Math.round(alpha * 255));
    }

    private static double hueDegrees(String token, boolean legacy) {
        if (!legacy && "none".equals(token)) return 0;
        int end = token.length();
        while (end > 0 && Character.isLetter(token.charAt(end - 1))) end--;
        SvgNumbers input = new SvgNumbers(token.substring(0, end));
        double hue = input.number();
        if (!input.end()) return Double.NaN;
        return switch (token.substring(end)) {
            case "", "deg" -> hue;
            case "grad" -> hue * 0.9;
            case "rad" -> Math.toDegrees(hue);
            case "turn" -> hue * 360;
            default -> Double.NaN;
        };
    }

    private static double hslFraction(String token, boolean legacy, boolean alpha) {
        if (!legacy && "none".equals(token)) return 0;
        SvgNumbers input = new SvgNumbers(token);
        double value = input.number();
        boolean percent = input.take('%');
        if (!input.end() || (legacy && !alpha && !percent)) return Double.NaN;
        return Math.clamp(alpha && !percent ? value : value / 100, 0, 1);
    }

    private static int hslChannel(double phase, double lightness, double amplitude) {
        double k = phase % 12;
        double wave = Math.clamp(Math.min(k - 3, 9 - k), -1, 1);
        return (int) Math.round(255 * (lightness - amplitude * wave));
    }

    private static int clamp255(float value) {
        return Math.round(Math.clamp(value, 0.0f, 255.0f));
    }
}
