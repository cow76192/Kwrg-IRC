package me.cookie.cookieGlib.svg;

import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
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
    private final double pathLengthScale;
    private final List<SvgNode> children = new ArrayList<>();
    private final List<SvgNode> childView = Collections.unmodifiableList(children);
    private SvgNode parent;
    private String text;
    private Map<String, SvgNode> index = Map.of();

    public SvgNode(String tag, Map<String, String> attributes) {
        this.tag = tag;
        this.attributes = Map.copyOf(attributes);
        this.viewBox = attributes.containsKey("viewbox")
                ? SvgViewBox.parse(attribute("viewBox"), attribute("preserveAspectRatio")) : null;
        this.transform = SvgTransform.parse(attribute("transform"));
        this.path = switch (tag) {
            case "path" -> SvgPath.parse(attribute("d"));
            case "polygon", "polyline" -> SvgPath.points(attribute("points"), "polygon".equals(tag));
            default -> null;
        };
        pathLengthScale = SvgPath.lengthScale(path, attribute("pathLength"));
    }

    public double pathLengthScale() {
        return pathLengthScale;
    }

    public SvgViewBox viewBox() {
        return viewBox;
    }

    public AffineTransform transform() {
        return transform == null ? null : new AffineTransform(transform);
    }

    public Path2D path() {
        return path == null || path.getCurrentPoint() == null ? null : (Path2D) path.clone();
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

    public SvgNode parent() {
        return parent;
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
