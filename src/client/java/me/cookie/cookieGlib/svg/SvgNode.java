package me.cookie.cookieGlib.svg;

import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class SvgNode {

    private final String tag;
    private final Map<String, String> attributes;
    private final SvgViewBox viewBox;
    private final AffineTransform transform;
    private final Path2D path;
    private final int pathSegments;
    private final String pathLength;
    private final double pathLengthScale;
    private final List<SvgNode> children = new ArrayList<>();
    private final List<SvgNode> childView = Collections.unmodifiableList(children);
    private SvgNode parent;
    private String text;
    // 混合内容中，子元素结束到下一兄弟元素之间的直接文本仍使用父节点的样式。
    private String tail;
    private Map<String, SvgNode> index = Map.of();
    // 延迟缓存路径边界，避免分层编译和滤镜区域计算重复扫描长路径。
    private volatile Rectangle2D pathBounds;

    public SvgNode(String tag, Map<String, String> attributes) {
        this.tag = tag;
        this.attributes = Map.copyOf(attributes);
        this.viewBox = attributes.containsKey("viewbox")
                ? SvgViewBox.parse(attribute("viewBox"), attribute("preserveAspectRatio")) : null;
        this.transform = SvgTransform.parse(attribute("transform"));
        SvgPath.Parsed parsed = switch (tag) {
            case "path" -> SvgPath.parseDetailed(attribute("d"));
            case "polygon", "polyline" -> SvgPath.pointsDetailed(attribute("points"), "polygon".equals(tag));
            default -> null;
        };
        this.path = parsed == null ? null : parsed.path();
        this.pathSegments = parsed == null ? 0 : parsed.segments();
        pathLength = attribute("pathLength");
        pathLengthScale = SvgPath.lengthScale(path, pathLength);
    }

    /** 路径在解析时已固定，基本图形则需等百分比和几何动画采样后才能量长。 */
    public double pathLengthScale(Shape shape) {
        return path != null ? pathLengthScale : SvgPath.lengthScale(shape, pathLength);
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
        return path == null || path.getCurrentPoint() == null ? null : (Path2D) path.clone();
    }

    /** 仅用于内部只读绘制，避免重复克隆大型路径；调用方不得修改返回路径。 */
    public Path2D readPath() {
        return path == null || path.getCurrentPoint() == null ? null : path;
    }

    /** 返回路径/折线解析出的几何段数，用于单帧光栅化安全预算统计。 */
    public int pathSegments() {
        return pathSegments;
    }

    /** 返回路径边界副本，首次查询后缓存结果。 */
    public Rectangle2D pathBounds() {
        if (path == null || path.getCurrentPoint() == null) return null;
        Rectangle2D cached = pathBounds;
        if (cached == null) {
            cached = path.getBounds2D();
            pathBounds = cached;
        }
        return (Rectangle2D) cached.clone();
    }

    public String tag() {
        return tag;
    }

    public Map<String, String> attributes() {
        return attributes;
    }

    public List<SvgNode> children() {
        return childView;
    }

    public String attribute(String key) {
        String direct = attributes.get(key);
        if (direct != null) {
            return direct;
        }
        return attributes.get(key.toLowerCase(java.util.Locale.ROOT));
    }

    public String id() {
        return attributes.get("id");
    }

    /** 读取元素引用链接，兼容 href 与 xlink:href。 */
    public String href() {
        String value = attribute("href");
        return value != null ? value : attribute("xlink:href");
    }

    public SvgNode parent() {
        return parent;
    }

    public boolean isTextElement() {
        return "text".equals(tag) || "tspan".equals(tag) || "textpath".equals(tag);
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

    void index(Map<String, SvgNode> value) {
        this.index = value;
    }

    void add(SvgNode child) {
        child.parent = this;
        children.add(child);
    }
}
