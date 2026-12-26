package me.cookie.cookieGlib.svg;

import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SvgParser {

    public static final int MAX_SOURCE = 524288;
    public static final int MAX_NODES = 4000;
    public static final int MAX_DEPTH = 48;
    public static final int MAX_ATTRIBUTE = 8192;
    // 矢量化图形的 path/polygon/polyline 几何数据较长且为线性扫描，单独放宽属性长度上限。
    public static final int MAX_PATH_ATTRIBUTE = 65536;
    // 放宽源码上限后仍严格限制样式表与文本总字符数，避免 CSS 解析和字形排版被大文档放大。
    public static final int MAX_STYLE_CHARS = 65536;
    public static final int MAX_TEXT_CHARS = 16384;

    private static final String SVG = "http://www.w3.org/2000/svg";
    private static final String XLINK = "http://www.w3.org/1999/xlink";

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
        if (source == null || source.isBlank()) throw new IllegalArgumentException("empty svg");
        if (source.length() > MAX_SOURCE) throw new IllegalArgumentException("svg too large");
        String xml = source.trim();
        if (xml.startsWith("\uFEFF")) xml = xml.substring(1).trim();
        Builder builder = new Builder();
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
        private final List<SvgStyle.Rule> rules = new ArrayList<>();
        private final Map<String, SvgNode> index = new HashMap<>();
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private SvgNode root;
        private int elements;
        private int depth;
        private int skipped;
        private int styleChars;
        private int textChars;
        private boolean animated;
        private final Map<String, SvgCssAnimation.Keyframes> definitions = new HashMap<>();
        private final java.util.Set<String> shorthands = new java.util.HashSet<>();

        Document finish() {
            for (var rule : rules) {
                String animation = rule.declarations().get("animation");
                if (animation != null) shorthands.add(animation);
                String importantAnim = rule.important().get("animation");
                if (importantAnim != null) shorthands.add(importantAnim);
            }
            Map<String, SvgCssAnimation> animations = new HashMap<>();
            for (String shorthand : shorthands) {
                SvgCssAnimation animation = SvgCssAnimation.parse(shorthand, definitions);
                if (animation != null) animations.put(shorthand, animation);
            }
            return new Document(root, List.copyOf(rules), animated || !animations.isEmpty(), Map.copyOf(animations));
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
            String tag = local.toLowerCase(Locale.ROOT);
            if (skipped > 0 || "script".equals(tag) || "foreignobject".equals(tag)
                    || (!stack.isEmpty() && "style".equals(stack.peek().node.tag()))) {
                skipped++;
                return;
            }
            if (stack.isEmpty() && (root != null || !"svg".equals(local))) return;
            if (!uri.isEmpty() && !SVG.equals(uri)) {
                skipped++;
                return;
            }
            Map<String, String> attributes = new HashMap<>();
            for (int i = 0; i < raw.getLength(); i++) {
                String value = raw.getValue(i);
                String namespace = raw.getURI(i);
                String name = raw.getLocalName(i);
                if (namespace.isEmpty()) {
                    String attrName = name.toLowerCase(Locale.ROOT);
                    int limit = isPathGeometryAttribute(tag, attrName) ? MAX_PATH_ATTRIBUTE : MAX_ATTRIBUTE;
                    if (value.length() > limit) throw new IllegalArgumentException("svg attribute too long");
                    attributes.put(attrName, value);
                } else if (XLINK.equals(namespace) && "href".equals(name)) {
                    if (value.length() > MAX_ATTRIBUTE) throw new IllegalArgumentException("svg attribute too long");
                    attributes.putIfAbsent("href", value);
                } else if (value.length() > MAX_ATTRIBUTE) {
                    throw new IllegalArgumentException("svg attribute too long");
                }
            }
            SvgNode node = new SvgNode(tag, attributes);
            if (root == null) {
                root = node;
            } else if (!"style".equals(tag)) {
                Frame parent = stack.peek();
                if (parent.node.isTextElement()) parent.flushText();
                parent.node.add(node);
            }
            if (SvgAnimation.isAnimation(tag)) animated = true;
            if (attributes.containsKey("style")) {
                String animation = SvgStyle.parseDeclarations(attributes.get("style")).get("animation");
                if (animation != null) shorthands.add(animation);
            }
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
                if ("style".equals(frame.node.tag())) {
                    List<SvgStyle.Rule> parsed = SvgStyle.parseCss(frame.text.toString(), definitions);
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
