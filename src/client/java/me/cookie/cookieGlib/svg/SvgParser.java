package me.cookie.cookieGlib.svg;

import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgMotion;
import me.cookie.cookieGlib.svg.style.SvgMedia;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class SvgParser {

    public static final int MAX_SOURCE = 524288;
    public static final int MAX_NODES = 4000;
    public static final int MAX_INSTANCE_NODES = MAX_NODES * 8;
    public static final int MAX_DEPTH = 48;
    public static final int MAX_ATTRIBUTE = 8192;
    // 矢量化图形的 path/polygon/polyline 几何数据较长且为线性扫描，单独放宽属性长度上限。
    public static final int MAX_PATH_ATTRIBUTE = 65536;
    // 放宽源码上限后仍严格限制样式表与文本总字符数，避免 CSS 解析和字形排版被大文档放大。
    public static final int MAX_STYLE_CHARS = 65536;
    public static final int MAX_TEXT_CHARS = 16384;

    private static final String SVG = "http://www.w3.org/2000/svg";
    private static final String XLINK = "http://www.w3.org/1999/xlink";

    // 独立 SVG 使用 XML 大小写规则。只有规范拼写的名称才转换为渲染器内部的小写键。
    private static final Map<String, String> MIXED_CASE = mixedCaseNames();

    private static Map<String, String> mixedCaseNames() {
        Map<String, String> names = new HashMap<>();
        for (String name : List.of(
                "animateColor", "animateMotion", "animateTransform", "clipPath", "foreignObject",
                "linearGradient", "radialGradient", "textPath", "feBlend", "feColorMatrix",
                "feComponentTransfer", "feComposite", "feDisplacementMap", "feDropShadow", "feFlood", "feFuncA", "feFuncB",
                "feFuncG", "feFuncR", "feGaussianBlur", "feMerge", "feMergeNode", "feMorphology", "feOffset",
                "feTile", "xChannelSelector", "yChannelSelector",
                "attributeName", "attributeType", "calcMode", "clipPathUnits", "filterUnits", "gradientTransform",
                "gradientUnits", "keyPoints", "keySplines", "keyTimes", "lengthAdjust", "markerHeight",
                "markerUnits", "markerWidth", "maskContentUnits", "maskUnits", "pathLength", "patternContentUnits",
                "patternTransform", "patternUnits", "preserveAspectRatio", "primitiveUnits", "refX", "refY",
                "repeatCount", "repeatDur", "requiredExtensions", "requiredFeatures", "spreadMethod", "startOffset",
                "stdDeviation", "systemLanguage", "tableValues", "textLength", "viewBox")) {
            names.put(name.toLowerCase(Locale.ROOT), name);
        }
        return Map.copyOf(names);
    }

    static String key(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return name.equals(MIXED_CASE.getOrDefault(lower, lower)) ? lower : "";
    }

    public record Document(SvgNode root, List<SvgStyle.Rule> rules, boolean animated,
                           Map<String, SvgCssAnimation> animations) {
    }

    private SvgParser() {
    }

    /**
     * 解析可重复渲染的 SVG 文档。仅允许文档内部引用和内嵌图像，不加载外部资源。
     * @throws IllegalArgumentException XML 无效、未找到 SVG 根元素或超过解析限制
     */
    public static Document parse(String source) {
        return parse(source, null);
    }

    /** 指定逻辑视口和用户显示偏好，为空时从图片声明的尺寸推导。 */
    public static Document parse(String source, SvgMedia media) {
        if (source == null || source.isBlank()) throw new IllegalArgumentException("empty svg");
        if (source.length() > MAX_SOURCE) throw new IllegalArgumentException("svg too large");
        String xml = source.trim();
        if (xml.startsWith("\uFEFF")) xml = xml.substring(1).trim();
        Builder builder = new Builder(media);
        try {
            SAXParserFactory factory = SAXParserFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            var parser = factory.newSAXParser();
            parser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            parser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            parser.parse(new InputSource(new StringReader(xml)), builder);
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException("svg xml invalid", e);
        }
        if (builder.root == null) throw new IllegalArgumentException("svg root missing");
        builder.root.index(Map.copyOf(builder.index));
        return builder.finish();
    }

    private record Frame(SvgNode node, StringBuilder text) {
        // SAX 可能把一个片段拆成多次 characters 回调，只在元素边界分段。
        void flushText() {
            if (text.isEmpty()) return;
            if (node.children().isEmpty()) node.text(text.toString());
            else node.children().getLast().tail(text.toString());
            text.setLength(0);
        }
    }

    private static final class Builder extends DefaultHandler {
        private SvgMedia media;
        private List<SvgStyle.Rule> rules = new ArrayList<>();
        private final Map<String, SvgNode> index = new HashMap<>();
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private SvgNode root;
        private int elements;
        private int depth;
        private int skipped;
        private int styleChars;
        private int textChars;
        private final List<SvgNode> tracks = new ArrayList<>();
        private final List<SvgNode> motions = new ArrayList<>();
        private final Map<String, SvgCssAnimation.Keyframes> definitions = new HashMap<>();
        private final ArrayDeque<SvgNode> activeUses = new ArrayDeque<>();
        private record Instance(SvgStyle parent, int depth, boolean animated) {}
        private final Map<SvgNode, Instance> instanceCache = new IdentityHashMap<>();
        private int instanceNodes;

        Builder(SvgMedia media) {
            this.media = media;
        }

        Document finish() {
            // 保留文档顺序，等索引完整后再绑定目标。同一时刻开始的动画由后出现者覆盖。
            boolean animated = false;
            for (SvgNode element : tracks) {
                SvgNode target = element.animationTarget(index);
                if (target != null) animated |= target.attachAnimation(element);
            }
            if (animated) freezeAnimations(root);
            if (!motions.isEmpty()) {
                var paths = SvgMotion.compile(motions, index);
                paths.forEach(SvgNode::motion);
                animated |= !paths.isEmpty();
            }
            Map<String, SvgCssAnimation> animations = new HashMap<>();
            rules = SvgStyle.bindRules(root, rules);
            if (!definitions.isEmpty()) collectAnimations(root, SvgStyle.root(), animations, 0);
            animations.values().removeIf(Objects::isNull);
            return new Document(root, rules, animated || !animations.isEmpty(), Map.copyOf(animations));
        }

        private static void freezeAnimations(SvgNode node) {
            node.freezeAnimations();
            for (SvgNode child : node.children()) freezeAnimations(child);
        }

        // 变量替换和跨规则的长属性合并后才知道实际动画。每份相同的配置只编译一次。
        private boolean collectAnimations(SvgNode node, SvgStyle parent, Map<String, SvgCssAnimation> animations, int depth) {
            if (!activeUses.isEmpty() && ++instanceNodes > MAX_INSTANCE_NODES) {
                throw new IllegalArgumentException("svg animation instances too complex");
            }
            boolean animated = false;
            SvgStyle style = SvgStyle.of(parent, node, rules, Map.of());
            for (String shorthand : style.animationList()) {
                if (!animations.containsKey(shorthand)) {
                    if (animations.size() >= MAX_NODES) throw new IllegalArgumentException("too many svg animations");
                    animations.put(shorthand, SvgCssAnimation.parse(shorthand, definitions));
                }
                animated |= animations.get(shorthand) != null;
            }
            for (SvgNode child : node.children()) animated |= collectAnimations(child, style, animations, depth + 1);
            // 选择器和继承变量可能使同一份定义在各实例中得到不同的动画配置。
            if ("use".equals(node.tag()) && depth < MAX_DEPTH) {
                SvgNode target = root.resolve(node.href());
                if (target != null && instanceAnimations(target, style, animations, depth + 1)) {
                    node.markAnimatedInstance();
                    animated = true;
                }
            }
            return animated;
        }

        private boolean instanceAnimations(SvgNode target, SvgStyle style, Map<String, SvgCssAnimation> animations, int depth) {
            if (activeUses.contains(target)) return false;
            // 只缓存从文档直接进入的实例，嵌套时循环引用的截断位置取决于当前引用栈。
            boolean direct = activeUses.isEmpty();
            Instance cached = direct ? instanceCache.get(target) : null;
            if (cached != null && depth == cached.depth && style.sameAnimationContext(cached.parent)) return cached.animated;
            activeUses.push(target);
            boolean animated = collectAnimations(target, style, animations, depth);
            activeUses.pop();
            if (direct && (cached != null || instanceCache.size() < 64)) {
                instanceCache.put(target, new Instance(style, depth, animated));
            }
            return animated;
        }

        @Override
        public void processingInstruction(String target, String data) {
            if ("xml-stylesheet".equalsIgnoreCase(target)) {
                throw new IllegalArgumentException("forbidden svg stylesheet");
            }
        }

        @Override
        public void startElement(String uri, String local, String qName, Attributes raw) {
            elements++;
            depth++;
            if (elements > MAX_NODES || depth > MAX_DEPTH + 1) {
                throw new IllegalArgumentException("svg structure exceeds limits");
            }
            // 支持独立的 SVG 文档，也支持从剪贴板的 XML 包装中读取第一个 SVG 元素。
            String tag = key(local);
            boolean branch = skipped == 0 && !stack.isEmpty() && ("switch".equals(stack.peek().node.tag())
                    || "pattern".equals(stack.peek().node.tag()));
            if (skipped > 0 || "script".equals(tag) || "foreignobject".equals(tag)
                    || (!stack.isEmpty() && "style".equals(stack.peek().node.tag()))) {
                // 这些元素占据分支顺序和图案内容位置。只保留条件属性，不解析内容或登记引用。
                if (branch) {
                    Map<String, String> conditions = new HashMap<>();
                    for (String key : List.of("requiredExtensions", "systemLanguage")) {
                        String value = raw.getValue("", key);
                        if (value != null && value.length() <= MAX_ATTRIBUTE) conditions.put(key.toLowerCase(Locale.ROOT), value);
                    }
                    stack.peek().node.add(new SvgNode(local, conditions), true);
                } else if (skipped == 0 && !stack.isEmpty()) {
                    stack.peek().node.add(new SvgNode(local, Map.of()), false);
                }
                skipped++;
                return;
            }
            if (stack.isEmpty() && (root != null || !"svg".equals(local))) return;
            if (!uri.isEmpty() && !SVG.equals(uri)) {
                if (!stack.isEmpty()) stack.peek().node.add(new SvgNode(local, Map.of()), false);
                skipped++;
                return;
            }
            Map<String, String> attributes = new HashMap<>();
            Map<String, String> cssAttributes = null;
            for (int i = 0; i < raw.getLength(); i++) {
                String value = raw.getValue(i);
                String namespace = raw.getURI(i);
                String name = raw.getLocalName(i);
                String attrName = key(name);
                // CSS 区分 XML 原名、命名空间及大小写，不能把 xlink:href 等兼容映射视为真实属性。
                if (cssAttributes == null && (!namespace.isEmpty() || !name.equals(attrName))) {
                    cssAttributes = new HashMap<>(attributes);
                }
                if (cssAttributes != null) cssAttributes.put(namespace.isEmpty() ? name : raw.getQName(i), value);
                if (namespace.isEmpty()) {
                    int limit = isPathGeometryAttribute(tag, attrName) ? MAX_PATH_ATTRIBUTE : MAX_ATTRIBUTE;
                    if (value.length() > limit) throw new IllegalArgumentException("svg attribute too long");
                    if (!attrName.isEmpty()) attributes.put(attrName, value);
                } else if (XLINK.equals(namespace) && "href".equals(name)) {
                    if (value.length() > MAX_ATTRIBUTE) throw new IllegalArgumentException("svg attribute too long");
                    attributes.putIfAbsent("href", value);
                } else if (value.length() > MAX_ATTRIBUTE) {
                    throw new IllegalArgumentException("svg attribute too long");
                } else if (XMLConstants.XML_NS_URI.equals(namespace) && "space".equals(name)) {
                    if ("preserve".equals(value)) attributes.putIfAbsent("white-space", "pre");
                    if ("default".equals(value)) attributes.putIfAbsent("white-space", "normal");
                }
            }
            SvgNode node = new SvgNode(local, attributes, cssAttributes);
            if (root == null) {
                root = node;
            } else {
                Frame parent = stack.peek();
                boolean include = !"style".equals(tag) || branch;
                if (include && parent.node.isTextElement()) parent.flushText();
                parent.node.add(node, include);
            }
            if ("animatemotion".equals(tag)) motions.add(node);
            else if (SvgAnimation.isAnimation(tag)) tracks.add(node);
            String id = node.id();
            if (id != null && !id.isBlank()) index.putIfAbsent(id, node);
            stack.push(new Frame(node, new StringBuilder()));
        }

        private static boolean isPathGeometryAttribute(String tag, String attrName) {
            return ("path".equals(tag) && "d".equals(attrName))
                    || (("polygon".equals(tag) || "polyline".equals(tag)) && "points".equals(attrName));
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            if (skipped != 0 || stack.isEmpty()) return;
            Frame top = stack.peek();
            if (length > 0) top.node.markText();
            String tag = top.node.tag();
            if ("style".equals(tag)) {
                styleChars += length;
                if (styleChars > MAX_STYLE_CHARS) throw new IllegalArgumentException("svg style too large");
                top.text.append(chars, start, length);
            } else if (top.node.isTextElement()) {
                textChars += length;
                if (textChars > MAX_TEXT_CHARS) throw new IllegalArgumentException("svg text too large");
                top.text.append(chars, start, length);
            }
        }

        @Override
        public void endElement(String uri, String local, String qName) {
            depth--;
            if (skipped > 0) {
                skipped--;
            } else if (!stack.isEmpty()) {
                Frame frame = stack.pop();
                frame.node.finishChildren();
                if ("style".equals(frame.node.tag())) {
                    String type = frame.node.attribute("type");
                    if (type != null && !type.isEmpty() && !"text/css".equalsIgnoreCase(type)) return;
                    if (media == null) media = SvgMedia.image(root);
                    if (!media.matches(frame.node.attribute("media"))) return;
                    List<SvgStyle.Rule> parsed = SvgStyle.parseCss(frame.text.toString(), definitions, media);
                    int room = SvgStyle.MAX_RULES - rules.size();
                    if (room > 0) {
                        rules.addAll(parsed.size() <= room ? parsed : parsed.subList(0, room));
                    }
                } else if (frame.node.isTextElement()) {
                    frame.flushText();
                }
            }
        }
    }
}
