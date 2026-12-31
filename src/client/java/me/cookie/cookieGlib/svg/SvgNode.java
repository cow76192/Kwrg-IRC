package me.cookie.cookieGlib.svg;

import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgMotion;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.shape.SvgPath.Geometry;
import me.cookie.cookieGlib.svg.shape.SvgPathData;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SvgNode {

    private final String tag;
    private final String localName;
    private final Map<String, String> attributes;
    private final Map<String, String> cssAttributes;
    private final SvgStyle.Declarations declarations;
    private final SvgViewBox viewBox;
    private final AffineTransform transform;
    private final Geometry geometry;
    private volatile SvgPathData pathData;
    private final String pathLength;
    private final List<SvgNode> children = new ArrayList<>();
    private final List<SvgNode> childView = Collections.unmodifiableList(children);
    private int subtreeNodes = 1;
    private List<SvgNode> elements;
    private boolean hasText;
    private SvgNode parent;
    private SvgAnimation.Timing animationTiming;
    private SvgMotion motion;
    private List<SvgNode> animationTracks;
    private boolean animatedInstance;
    private String text;
    // 混合内容中，子元素结束到下一兄弟元素之间的直接文本仍使用父节点的样式。
    private String tail;
    private Map<String, SvgNode> index = Map.of();

    public SvgNode(String tag, Map<String, String> attributes) {
        this(tag, attributes, null);
    }

    SvgNode(String name, Map<String, String> attributes, Map<String, String> cssAttributes) {
        this.tag = SvgParser.key(name);
        this.localName = name;
        this.attributes = Map.copyOf(attributes);
        this.cssAttributes = cssAttributes == null ? this.attributes : Map.copyOf(cssAttributes);
        this.declarations = SvgStyle.declarations(tag, attributes);
        this.viewBox = attributes.containsKey("viewbox")
                ? SvgViewBox.parse(attribute("viewBox"), attribute("preserveAspectRatio")) : null;
        this.transform = SvgTransform.parse(attribute("transform"));
        pathLength = attribute("pathLength");
        geometry = switch (tag) {
            case "path" -> new Geometry(SvgPath.parseDetailed(attribute("d")), pathLength);
            case "polygon", "polyline" -> new Geometry(SvgPath.pointsDetailed(attribute("points"), "polygon".equals(tag)), pathLength);
            default -> Geometry.EMPTY;
        };
    }

    public Geometry geometry(SvgStyle style) {
        if (geometry == Geometry.EMPTY || style == null) return geometry;
        return style.geometry(this, geometry);
    }

    /** 仅在动画需要底层值时展开指令，普通静态路径不重复存储。 */
    public SvgPathData pathData() {
        SvgPathData cached = pathData;
        if (cached == null) {
            boolean points = !"path".equals(tag);
            cached = SvgPathData.parse(attribute(points ? "points" : "d"), points);
            if (cached == null) cached = SvgPathData.parse(null, points);
            pathData = cached;
        }
        return cached;
    }

    public double pathLengthScale(Shape shape, SvgStyle style) {
        Geometry current = geometry(style);
        return current.path() != null ? current.lengthScale() : SvgPath.lengthScale(shape, pathLength);
    }

    public double pathLengthScale(Shape shape) {
        return pathLengthScale(shape, null);
    }

    public SvgViewBox viewBox() {
        return viewBox;
    }

    public AffineTransform transform() {
        return transform == null ? null : new AffineTransform(transform);
    }

    /** 仅用于内部只读读取本地变换，避免渲染期频繁拷贝矩阵对象；调用方不得修改返回值。 */
    public AffineTransform readTransform() {
        return transform;
    }

    public Path2D path() {
        return geometry.path() == null ? null : (Path2D) geometry.path().clone();
    }

    /** 只读原始路径，保留标记和离散运动需要的所有顶点。 */
    public Path2D readPath() {
        return geometry.path();
    }

    public int pathSegments() {
        return geometry.segments();
    }

    public Rectangle2D pathBounds() {
        return geometry.bounds();
    }

    public String tag() {
        return tag;
    }

    /** XML 选择器按输入中的名称匹配，绘制分派仍使用小写标签。 */
    public String localName() {
        return localName;
    }

    public Map<String, String> cssAttributes() {
        return cssAttributes;
    }

    public Map<String, String> attributes() {
        return attributes;
    }

    public SvgStyle.Declarations declarations() {
        return declarations;
    }

    public List<SvgNode> children() {
        return childView;
    }

    /** 只统计原始子树，嵌套引用在各自展开时单独计数。 */
    public int subtreeNodes() {
        return subtreeNodes;
    }

    void finishChildren() {
        for (int i = 0; i < children.size(); i++) subtreeNodes += children.get(i).subtreeNodes;
    }

    public List<SvgNode> elements() {
        return elements == null ? childView : Collections.unmodifiableList(elements);
    }

    public boolean emptyElement() {
        return !hasText && (elements == null ? children : elements).isEmpty();
    }

    void markText() {
        hasText = true;
    }

    public String attribute(String key) {
        String direct = attributes.get(key);
        if (direct != null) {
            return direct;
        }
        return attributes.get(key.toLowerCase(Locale.ROOT));
    }

    public String id() {
        return attributes.get("id");
    }

    /** 读取元素引用链接，兼容 href 与 xlink:href。 */
    public String href() {
        String value = attribute("href");
        return value != null ? value : attribute("xlink:href");
    }

    /** 动画只允许指向本文档中的元素。显式指定的引用无效时不能退回父节点。 */
    public SvgNode animationTarget(Map<String, SvgNode> index) {
        String href = href();
        if (href == null || href.isEmpty()) return parent;
        href = href.trim();
        return href.startsWith("#") ? index.get(href.substring(1)) : null;
    }

    public SvgNode parent() {
        return parent;
    }

    public boolean isTextElement() {
        return "text".equals(tag) || "tspan".equals(tag) || "textpath".equals(tag)
                || "a".equals(tag) && parent != null && parent.isTextElement();
    }

    public String tail() {
        return tail;
    }

    void tail(String value) {
        this.tail = value;
    }

    public String text() {
        return text;
    }

    void text(String value) {
        this.text = value;
    }

    public Map<String, SvgNode> index() {
        return index;
    }

    /** 仅从已建立的文档索引解析片段引用。 */
    public SvgNode resolve(String reference) {
        if (reference == null) return null;
        String id = SvgPaint.innerId(reference);
        if (id == null && reference.startsWith("#")) id = reference.substring(1).trim();
        return id == null ? null : index.get(id);
    }

    void index(Map<String, SvgNode> value) {
        this.index = value;
    }

    public boolean isAnimationTrack() {
        return animationTiming != null;
    }

    public SvgAnimation.Timing animationTiming() {
        return animationTiming;
    }

    public boolean hasAnimation() {
        return animationTracks != null || motion != null;
    }

    public boolean animatedInstance() {
        return animatedInstance;
    }

    void markAnimatedInstance() {
        animatedInstance = true;
    }

    public List<SvgNode> animationTracks() {
        return animationTracks == null ? List.of() : animationTracks;
    }

    boolean attachAnimation(SvgNode element) {
        if (SvgAnimation.isAnimation(tag)) return false;
        element.animationTiming = SvgAnimation.parseTiming(element, this);
        if (element.animationTiming == null) return false;
        if (animationTracks == null) animationTracks = new ArrayList<>();
        animationTracks.add(element);
        return true;
    }

    void freezeAnimations() {
        if (animationTracks != null) animationTracks = List.copyOf(animationTracks);
    }

    public SvgMotion motion() {
        return motion;
    }

    void motion(SvgMotion motion) {
        this.motion = motion;
    }

    void add(SvgNode child, boolean include) {
        child.parent = this;
        // 样式等非绘制元素也参与相邻兄弟和位置匹配。普通节点直接复用绘制列表。
        if (!include && elements == null) elements = new ArrayList<>(children);
        if (elements != null) elements.add(child);
        if (include) children.add(child);
    }
}
