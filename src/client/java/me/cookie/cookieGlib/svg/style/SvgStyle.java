package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgAnimationList;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.shape.SvgPathData;
import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
        return parseCss(css, definitions, new SvgMedia(128, 128, true, false));
    }

    public static List<Rule> parseCss(String css, Map<String, SvgCssAnimation.Keyframes> definitions, SvgMedia media) {
        List<Rule> rules = new ArrayList<>();
        parseCss(stripComments(css), definitions, media, rules, 0);
        return rules;
    }

    private static void parseCss(String text, Map<String, SvgCssAnimation.Keyframes> definitions,
                                 SvgMedia media, List<Rule> rules, int depth) {
        blocks(text, (group, body) -> {
            if (group.regionMatches(true, 0, "@media", 0, 6) && group.length() > 6
                    && (Character.isWhitespace(group.charAt(6)) || group.charAt(6) == '(')) {
                if (depth < 8 && media.matches(group.substring(6))) parseCss(body, definitions, media, rules, depth + 1);
            } else if (group.regionMatches(true, 0, "@keyframes", 0, 10)
                    && group.length() > 10 && Character.isWhitespace(group.charAt(10))) {
                if (definitions.size() >= MAX_RULES) return;
                String name = group.substring(10).trim();
                var frames = new SvgCssAnimation.Keyframes();
                blocks(body, (offsets, values) -> {
                    Map<String, String> normal = new LinkedHashMap<>();
                    // 关键帧中的 !important 声明无效。
                    parseDeclarations(values, normal, new HashMap<>());
                    frames.add(offsets, normal);
                });
                definitions.put(name, frames);
            } else if (!group.startsWith("@") && rules.size() < MAX_RULES) {
                Map<String, String> normal = new LinkedHashMap<>();
                Map<String, String> important = new LinkedHashMap<>();
                parseDeclarations(body, normal, important);
                if (normal.isEmpty() && important.isEmpty()) return;
                Map<String, String> declarations = Map.copyOf(normal);
                Map<String, String> importantDecls = Map.copyOf(important);
                // 去重同块内的重复选择器并限制总规则数，防止重复选择器 × 声明放大单帧样式开销。
                Set<String> seen = new HashSet<>();
                for (var selector : SvgSelector.parse(group)) {
                    if (rules.size() >= MAX_RULES) break;
                    if (seen.add(selector.source())) {
                        rules.add(new Rule(selector.source(), declarations, importantDecls, rules.size(),
                                selector.specificity(), selector.tokens()));
                    }
                }
            }
        });
    }

    // 注释不产生额外的后代组合符。引号内的注释标记属于属性值。
    private static String stripComments(String css) {
        if (!css.contains("/*")) return css;
        StringBuilder out = new StringBuilder(css.length());
        char quote = 0;
        int start = 0;
        for (int i = 0; i < css.length(); i++) {
            char ch = css.charAt(i);
            if (ch == '\\') i++;
            else if (quote != 0) {
                if (ch == quote) quote = 0;
            } else if (ch == '"' || ch == '\'') quote = ch;
            else if (css.startsWith("/*", i)) {
                out.append(css, start, i);
                int end = css.indexOf("*/", i + 2);
                if (end < 0) return out.toString();
                start = end + 2;
                i = end + 1;
            }
        }
        return out.append(css, start, css.length()).toString();
    }

    // 选择器、声明及规则块共用同一套引号、转义和成对括号处理。
    static int delimiter(String text, int start, char stop, char alternative) {
        int depth = 0;
        char quote = 0;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\\') i++;
            else if (quote != 0) {
                if (ch == quote) quote = 0;
            } else if (ch == '"' || ch == '\'') quote = ch;
            else if (depth == 0 && (ch == stop || ch == alternative)) return i;
            else if (ch == '(' || ch == '[' || ch == '{') depth++;
            else if ((ch == ')' || ch == ']' || ch == '}') && depth > 0) depth--;
        }
        return text.length();
    }

    private static void blocks(String text, BiConsumer<String, String> consumer) {
        int start = 0;
        while (start < text.length()) {
            int open = delimiter(text, start, '{', ';');
            if (open == text.length()) break;
            // 忽略没有规则块的语句，不加载 @import 或外部样式。
            if (text.charAt(open) == ';') {
                start = open + 1;
                continue;
            }
            int end = delimiter(text, open + 1, '}', '}');
            if (end == text.length()) break;
            consumer.accept(text.substring(start, open).trim(), text.substring(open + 1, end));
            start = end + 1;
        }
    }

    /** 仅缓存节点自身的声明，继承、变量和动画仍按每次实例化的上下文计算。 */
    public record Declarations(Map<String, String> presentation, Map<String, String> normal, Map<String, String> important) {
        public String inline(String key) {
            return important.getOrDefault(key, normal.get(key));
        }
    }

    public static Declarations declarations(String tag, Map<String, String> attributes) {
        Map<String, String> presentation = new HashMap<>();
        // marker 只作为 CSS 简写，XML 展示属性使用三个独立的长属性。
        for (var entry : attributes.entrySet()) {
            String key = entry.getKey();
            if ("lineargradient".equals(tag) || "radialgradient".equals(tag)) {
                if ("transform".equals(key)) continue;
                if ("gradienttransform".equals(key)) key = "transform";
            }
            if ("patterntransform".equals(key) && "pattern".equals(tag)) key = "transform";
            if (!PRESENTATION.contains(key)) continue;
            String value = specified(key, entry.getValue());
            if (value != null) presentation.put(key, value);
        }
        String inline = attributes.get("style");
        if (inline == null) return new Declarations(Map.copyOf(presentation), Map.of(), Map.of());
        Map<String, String> normal = new LinkedHashMap<>();
        Map<String, String> important = new LinkedHashMap<>();
        parseDeclarations(inline, normal, important);
        return new Declarations(Map.copyOf(presentation), Map.copyOf(normal), Map.copyOf(important));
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
        body = stripComments(body);
        int count = 0, start = 0;
        while (start < body.length() && count < MAX_DECLARATIONS) {
            int end = delimiter(body, start, ';', ';');
            String part = body.substring(start, end);
            start = end + 1;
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
            value = specified(key, value);
            if (value == null) continue;
            declare(isImportant ? important : normal, key, value);
        }
    }

    private static void declare(Map<String, String> target, String key, String value) {
        if ("animation".equals(key)) SvgAnimationList.reset(target);
        if ("mask".equals(key)) {
            String mode = "match-source";
            SvgNumbers tokens = new SvgNumbers(value);
            while (!tokens.end()) {
                String part = tokens.component();
                if ("alpha".equalsIgnoreCase(part) || "luminance".equalsIgnoreCase(part)) mode = part.toLowerCase(Locale.ROOT);
                if (part.regionMatches(true, 0, "url(", 0, 4)) value = part;
            }
            target.put("mask-mode", mode);
        }
        if ("marker".equals(key)) {
            target.put("marker-start", value);
            target.put("marker-mid", value);
            target.put("marker-end", value);
        } else {
            target.put(key, value);
        }
    }

    public static boolean matches(SvgNode node, String selector) {
        return SvgSelector.matches(node, selector);
    }

    private static List<String> selectorTokens(String selector) {
        var parsed = SvgSelector.parse(selector);
        return parsed.size() == 1 ? parsed.getFirst().tokens() : List.of();
    }

    public static List<Rule> bindRules(SvgNode root, List<Rule> rules) {
        return rules.isEmpty() ? List.of() : new SvgSelector.Sheet(root, rules);
    }

    private static final Set<String> INHERITED = Set.of(
            "marker-start", "marker-mid", "marker-end",
            "fill", "fill-opacity", "fill-rule", "clip-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "letter-spacing",
            "word-spacing", "dominant-baseline", "direction", "font-kerning", "text-rendering",
            "color", "visibility", "white-space", "paint-order", "color-interpolation", "color-interpolation-filters"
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
            Map.entry("font-size", "16"),
            Map.entry("font-family", defaultFontFamily()),
            Map.entry("text-anchor", "start"),
            Map.entry("text-rendering", "auto"),
            Map.entry("visibility", "visible"),
            Map.entry("paint-order", "normal"),
            Map.entry("color-interpolation", "sRGB"),
            Map.entry("color-interpolation-filters", "linearRGB"),
            Map.entry("color", "black")
    );

    public static String defaultFontFamily() {
        Locale locale = Locale.getDefault();
        return "zh".equals(locale.getLanguage()) && ("CN".equals(locale.getCountry()) || "Hans".equals(locale.getScript()))
                ? "sans-serif" : "serif";
    }

    private static final Set<String> PRESENTATION = Set.of(
            "marker-start", "marker-mid", "marker-end",
            "fill", "fill-opacity", "fill-rule", "clip-rule", "stroke", "stroke-width", "stroke-opacity",
            "stroke-linecap", "stroke-linejoin", "stroke-dasharray", "stroke-miterlimit", "stroke-dashoffset",
            "font-size", "font-family", "font-weight", "font-style", "text-anchor", "color", "visibility",
            "word-spacing", "dominant-baseline", "alignment-baseline", "baseline-shift", "direction", "text-rendering",
            "opacity", "display", "overflow", "transform", "clip-path", "mask", "mask-type", "filter", "letter-spacing",
            "stop-color", "stop-opacity", "flood-color", "flood-opacity", "color-interpolation-filters", "vector-effect",
            "paint-order", "color-interpolation", "white-space", "transform-origin", "transform-box"
    );

    // 初始值由所有节点共享，只复制真正声明或继承的属性。
    private final Map<String, String> props = new HashMap<>(8);
    private Set<String> important = Set.of();
    private Map<String, String> variables = Map.of();
    private SvgStyle animationParent;
    private SvgNode element;
    private SvgNode instanceRoot;
    private SvgPathData pathData;
    private SvgPath.Geometry geometry;
    private boolean cssTransform;
    private List<String> animationList = List.of();
    private List<Rule> rules = List.of();

    private SvgStyle() {
    }

    public SvgStyle copy() {
        SvgStyle copy = new SvgStyle();
        copy.props.putAll(props);
        copy.important = important;
        copy.variables = variables;
        copy.animationParent = animationParent;
        copy.element = element;
        copy.instanceRoot = instanceRoot;
        copy.pathData = pathData;
        copy.geometry = geometry;
        copy.cssTransform = cssTransform;
        copy.animationList = animationList;
        copy.rules = rules;
        return copy;
    }

    public static SvgStyle root() {
        return new SvgStyle();
    }

    private static boolean isCssWideKeyword(String value) {
        if (value == null) return false;
        String trimmed = value.trim();
        return "inherit".equalsIgnoreCase(trimmed)
                || "initial".equalsIgnoreCase(trimmed)
                || "unset".equalsIgnoreCase(trimmed);
    }

    private void cascade(Map<String, String> values) {
        if (values.isEmpty()) return;
        if (values.containsKey("animation")) SvgAnimationList.reset(props);
        if (values.containsKey("transform")) cssTransform = true;
        props.putAll(values);
    }

    private void applyImportant(Map<String, String> values) {
        if (values.isEmpty()) return;
        cascade(values);
        for (String key : values.keySet()) {
            if (key.startsWith("--")) continue;
            if (important.isEmpty()) important = new HashSet<>();
            important.add(key);
        }
    }

    public static SvgStyle of(SvgStyle parent, SvgNode node, List<Rule> rules, Map<String, String> overrides) {
        SvgStyle style = new SvgStyle();
        style.element = node;
        style.instanceRoot = parent.element != null && "use".equals(parent.element.tag()) ? node : parent.instanceRoot;
        if (rules != null) style.rules = rules;
        Declarations own = node.declarations();
        style.props.putAll(own.presentation());
        List<Rule> matched = SvgSelector.matching(node, style.instanceRoot, rules);
        for (int i = 0; i < matched.size(); i++) style.cascade(matched.get(i).declarations());
        style.cascade(own.normal());
        for (int i = 0; i < matched.size(); i++) style.applyImportant(matched.get(i).important());
        style.applyImportant(own.important());
        if (!style.important.isEmpty()) style.important = Set.copyOf(style.important);
        // CSS offset 是运动路径简写，和 SVG stop 的 offset 属性无关。后者仍可由 SMIL 更新。
        if ("stop".equals(node.tag())) style.props.remove("offset");
        if (overrides != null) {
            for (var entry : overrides.entrySet()) {
                String value = specified(entry.getKey(), entry.getValue());
                if (value != null) declare(style.props, entry.getKey(), value);
            }
        }

        // 只检查层叠后胜出的声明，避免重复扫描已被覆盖的值。
        boolean hasCustom = false, hasVar = false, hasKeyword = false;
        for (var entry : style.props.entrySet()) {
            if (entry.getKey().startsWith("--")) hasCustom = true;
            else if (SvgVariables.containsVar(entry.getValue())) hasVar = true;
            else if (isCssWideKeyword(entry.getValue())) hasKeyword = true;
        }
        for (var entry : parent.props.entrySet()) {
            if (INHERITED.contains(entry.getKey())) style.props.putIfAbsent(entry.getKey(), entry.getValue());
        }
        // 继承自父节点的属性已展开变量，当前节点无自定义属性和 var() 时直接跳过变量替换。
        style.variables = hasCustom ? SvgVariables.resolve(style.props, parent.variables) : parent.variables;
        if (hasVar || hasKeyword) {
            var it = style.props.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                String key = entry.getKey(), value = entry.getValue();
                if (SvgVariables.containsVar(value)) {
                    value = SvgVariables.substitute(value, style.variables);
                    if (value != null) value = specified(key, value);
                }
                if (value == null || "unset".equalsIgnoreCase(value.trim())) {
                    value = INHERITED.contains(key) ? parent.get(key) : INITIAL.get(key);
                } else if ("inherit".equalsIgnoreCase(value.trim())) {
                    value = parent.get(key);
                } else if ("initial".equalsIgnoreCase(value.trim())) {
                    value = INITIAL.get(key);
                }
                if (value == null) it.remove();
                else entry.setValue(value);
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
        style.animationList = SvgAnimationList.resolve(style.props);
        if (!style.animationList.isEmpty()) {
            style.animationParent = parent;
        }
        String size = style.get("font-size");
        if (size != null && (size.indexOf('%') >= 0 || usesEm(size))) {
            double parentSize = parent.number("font-size", 16);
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

        var frame = SvgAnimation.frame(node, timeMs,
                key -> "font-size".equals(key) ? inherited.number("font-size", 16) : lengthBasis.applyAsDouble(key), base);
        var overrides = frame.attributes();
        base.pathData = frame.path();
        // 离散动画和 set 可能直接返回百分比字号、全局关键字或 color:currentColor，需要与静态声明一样换算。
        for (var entry : overrides.entrySet()) {
            String val = entry.getValue();
            if (entry.getKey().startsWith("--") || "paint-order".equals(entry.getKey()) || "marker".equals(entry.getKey())
                    || SvgVariables.containsVar(val)
                    || ("font-size".equals(entry.getKey()) && val != null && (val.indexOf('%') >= 0 || usesEm(val)))
                    || isCssWideKeyword(val)
                    || ("color".equals(entry.getKey()) && val != null && "currentcolor".equalsIgnoreCase(val.trim()))) {
                SvgStyle sampled = of(inherited, node, rules, overrides);
                sampled.pathData = frame.path();
                return sampled;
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
        return definition(node, rules, overrides, Map.of(), 0);
    }

    public static SvgStyle definition(SvgNode node, List<Rule> rules, Map<String, String> overrides,
                                      Map<String, SvgCssAnimation> animations, long timeMs) {
        SvgStyle parent = node.parent() == null ? root() : definition(node.parent(), rules, Map.of(), animations, timeMs);
        return of(parent, node, rules, overrides).sampleCss(animations, timeMs);
    }

    public SvgStyle sampleCss(Map<String, SvgCssAnimation> animations, long timeMs) {
        for (String shorthand : animationList) {
            SvgCssAnimation animation = animations.get(shorthand);
            if (animation != null) animation.applyProperties(this, timeMs, 100, 100);
        }
        return this;
    }

    public List<String> animationList() {
        return animationList;
    }

    /** 只用于解析期的实例动画收集，不能据此共享渲染帧或几何结果。 */
    public boolean sameAnimationContext(SvgStyle other) {
        return variables.equals(other.variables) && props.equals(other.props);
    }

    public float parentFontSize() {
        return animationParent == null ? 16 : animationParent.number("font-size", 16);
    }

    public String animationBase(String key) {
        return get(key, element == null ? null : element.attribute(key));
    }

    public SvgPath.Geometry geometry(SvgNode node, SvgPath.Geometry original) {
        if (pathData == null && "path".equals(node.tag())) pathData = SvgPathData.css(get("d"));
        if (pathData == null) return original;
        if (geometry == null) {
            geometry = pathData.geometry("polygon".equals(node.tag()), node.attribute("pathLength"));
        }
        return geometry;
    }

    public SvgPathData animationPath() {
        if (element == null || !"path".equals(element.tag())) return null;
        if (pathData != null) return pathData;
        SvgPathData css = SvgPathData.css(get("d"));
        return css == null ? element.pathData() : css;
    }

    public void applyPath(SvgPathData data) {
        if (data == null) return;
        pathData = data;
        geometry = null;
    }

    public List<Rule> rules() {
        return rules;
    }

    public String get(String key) {
        String value = props.get(key);
        return value != null ? value : INITIAL.get(key);
    }

    /** 相同绘制样式的相邻文字应一起排版，避免 tspan 打断字距调整或重复叠加描边。 */
    public boolean sameTextStyle(SvgStyle other) {
        if (this == other) return true;
        for (String key : INHERITED) {
            if (!Objects.equals(get(key), other.get(key))) return false;
        }
        return Objects.equals(get("alignment-baseline"), other.get("alignment-baseline"))
                && Objects.equals(get("vector-effect"), other.get("vector-effect"));
    }

    public String get(String key, String fallback) {
        String value = get(key);
        return value == null ? fallback : value;
    }

    /** 判断属性是否由当前节点层叠中的 !important 声明胜出，用于阻止 CSS 动画覆盖。 */
    public boolean isImportant(String key) {
        return !important.isEmpty() && important.contains(key);
    }

    /** use 只复制所引用的子树，外部通过 href 指向原件的动画不属于这个实例。 */
    public boolean includesAnimation(SvgNode source) {
        if (instanceRoot == null || source.parent() == element) return true;
        for (SvgNode parent = source.parent(); parent != null; parent = parent.parent()) {
            if (parent == instanceRoot) return true;
        }
        return false;
    }

    /** animateTransform 改变的是展示属性，样式表指定的变换优先。 */
    public boolean blocksSmil(String key) {
        return isImportant(key) || "d".equals(key) && props.containsKey("d")
                || cssTransform && ("transform".equals(key) || "gradientTransform".equals(key));
    }

    public Set<String> important() {
        return important;
    }

    /** 返回只读的局部变换。级联结果与原始属性相同时复用解析阶段缓存的矩阵。 */
    public AffineTransform readTransform(SvgNode node) {
        return readTransform(node, Double.NaN, Double.NaN);
    }

    public AffineTransform readTransform(SvgNode node, double width, double height) {
        String raw = get("transform");
        if (raw == null || "none".equalsIgnoreCase(raw)) return null;
        AffineTransform transform = raw.equals(node.attribute("transform")) ? node.readTransform() : SvgTransform.parse(raw);
        if (transform != null) return transform;
        return SvgCssAnimation.parseTransform(raw, width, height, number("font-size", 16));
    }

    public float number(String key, float fallback) {
        return parseNumber(get(key), fallback);
    }

    private static boolean usesEm(String value) {
        for (int i = 1; i < value.length(); i++) {
            if ((value.charAt(i) == 'm' || value.charAt(i) == 'M')
                    && (value.charAt(i - 1) == 'e' || value.charAt(i - 1) == 'E')) return true;
        }
        return false;
    }

    public double length(String raw, double basis, double fallback) {
        return SvgNumbers.length(raw, basis, fallback, raw != null && usesEm(raw) ? number("font-size", 16) : Double.NaN);
    }

    public float opacity(String key, float fallback) {
        String value = get(key);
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

    public String blendMode() {
        String value = props.get("mix-blend-mode");
        return "normal".equals(value) ? null : value;
    }

    private static final List<String> DEFAULT_ORDER = List.of("fill", "stroke", "markers");
    private static final Map<String, List<String>> PAINT_ORDERS = Map.of(
            "fill stroke markers", DEFAULT_ORDER,
            "stroke fill markers", List.of("stroke", "fill", "markers"),
            "stroke markers fill", List.of("stroke", "markers", "fill"),
            "fill markers stroke", List.of("fill", "markers", "stroke"),
            "markers fill stroke", List.of("markers", "fill", "stroke"),
            "markers stroke fill", List.of("markers", "stroke", "fill"));

    public List<String> paintOrder() {
        return PAINT_ORDERS.getOrDefault(get("paint-order", "normal"), DEFAULT_ORDER);
    }

    public boolean hasMarkers() {
        return hasMarker("marker-start") || hasMarker("marker-mid") || hasMarker("marker-end");
    }

    private boolean hasMarker(String key) {
        String value = get(key);
        return value != null && !"none".equalsIgnoreCase(value);
    }

    private static final Set<String> COLOR_PROPERTIES = Set.of("fill", "stroke", "color", "stop-color", "flood-color");

    public static boolean colorProperty(String key) {
        return COLOR_PROPERTIES.contains(key);
    }

    public String resolveValue(String key, String value) {
        if (SvgVariables.containsVar(value)) {
            value = SvgVariables.substitute(value, variables);
            if (value == null || (value = specified(key, value)) == null) return null;
        }
        if ("inherit".equalsIgnoreCase(value) || ("unset".equalsIgnoreCase(value) && INHERITED.contains(key))
                || ("color".equals(key) && "currentcolor".equalsIgnoreCase(value))) {
            return animationParent == null ? INITIAL.getOrDefault(key, "black") : animationParent.get(key, "black");
        }
        return isCssWideKeyword(value) ? INITIAL.getOrDefault(key, "black") : value;
    }

    public static String rgba(Color color) {
        return "#" + HexFormat.of().toHexDigits(Integer.rotateLeft(color.getRGB(), 8));
    }

    // 无效声明不参与层叠。含变量的值在替换完成后再校验。
    private static String specified(String key, String raw) {
        if ("d".equals(key) && !isCssWideKeyword(raw) && !SvgVariables.containsVar(raw)) {
            return SvgPathData.css(raw) == null ? null : raw;
        }
        if ("mix-blend-mode".equals(key) || "isolation".equals(key)) {
            String value = raw.trim().toLowerCase(Locale.ROOT);
            if (isCssWideKeyword(value) || SvgVariables.containsVar(raw)) return raw;
            if ("isolation".equals(key)) return "isolate".equals(value) || "auto".equals(value) ? value : null;
            return switch (value) {
                case "normal", "multiply", "screen", "overlay", "darken", "lighten", "color-dodge", "color-burn",
                     "hard-light", "soft-light", "difference", "exclusion", "hue", "saturation", "color",
                     "luminosity", "plus-lighter" -> value;
                default -> null;
            };
        }
        if ("marker".equals(key) || key.startsWith("marker-")) {
            String ref = raw.trim();
            return "none".equalsIgnoreCase(ref) || isCssWideKeyword(ref) || SvgVariables.containsVar(ref)
                    || (ref.endsWith(")") && SvgPaint.innerId(ref) != null) ? ref : null;
        }
        boolean interpolation = "color-interpolation".equals(key) || "color-interpolation-filters".equals(key);
        if (!COLOR_PROPERTIES.contains(key) && !"paint-order".equals(key) && !interpolation) return raw;
        String value = raw.trim();
        if (isCssWideKeyword(value) || SvgVariables.containsVar(value)) return value;
        if ("paint-order".equals(key)) {
            if ("normal".equalsIgnoreCase(value)) return "normal";
            List<String> steps = new ArrayList<>(3);
            for (String step : value.toLowerCase(Locale.ROOT).split("\\s+", 4)) {
                if (!DEFAULT_ORDER.contains(step) || steps.contains(step)) return null;
                steps.add(step);
            }
            for (String step : DEFAULT_ORDER) if (!steps.contains(step)) steps.add(step);
            return String.join(" ", steps);
        }
        if (interpolation) {
            return "linearRGB".equalsIgnoreCase(value) || "sRGB".equalsIgnoreCase(value)
                    || "auto".equalsIgnoreCase(value) ? value : null;
        }
        if ("currentcolor".equalsIgnoreCase(value)) return value;
        if (("fill".equals(key) || "stroke".equals(key))
                && (value.regionMatches(true, 0, "url(", 0, 4) || "none".equalsIgnoreCase(value)
                || "context-stroke".equalsIgnoreCase(value) || "context-fill".equalsIgnoreCase(value))) return value;
        Color color = parseColor(value);
        if (color == null) return null;
        // 旧式函数颜色可直接缓存为 RGBA。宽色域端点需保留到关键帧插值之后。
        return value.endsWith(")") && !SvgColors.modern(value) ? rgba(color) : value;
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
        String raw = get(key);
        if (raw != null && "currentcolor".equalsIgnoreCase(raw.trim())) {
            raw = get("color");
        }
        Color parsed = parseColor(raw);
        return parsed == null ? fallback : parsed;
    }

    public void setSample(String key, String value) {
        props.put(key, value);
    }

    /** 显式请求完整属性表时才填入默认项。 */
    public Map<String, String> props() {
        INITIAL.forEach(props::putIfAbsent);
        return props;
    }

    public static float parseNumber(String raw, float fallback) {
        return (float) SvgNumbers.length(raw, 100, fallback);
    }

    public static Color parseColor(String raw) {
        return SvgColors.parse(raw);
    }

    public static Color interpolateColor(String first, String last, double t) {
        return SvgColors.interpolate(first, last, t);
    }
}
