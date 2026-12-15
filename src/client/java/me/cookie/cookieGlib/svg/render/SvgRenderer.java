package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SvgRenderer {

    private static final Set<String> SKIP = Set.of(
            "defs", "style", "title", "desc", "metadata", "clippath", "mask", "filter",
            "lineargradient", "radialgradient", "pattern", "marker", "symbol", "script", "foreignobject"
    );

    private static final Set<String> CONTAINERS = Set.of("g", "a", "switch", "svg");
    private static final float MAX_BOX = 8192.0f;
    private static final int MAX_NESTING = 40;
    private static final int MAX_IMAGE_SIDE = 1024;
    private static final long MAX_IMAGE_PIXELS = 1048576L;
    private static final int MAX_USE_EXPANSIONS = 4096;
    private static final int MAX_MASK_APPLICATIONS = 64;
    private static final ThreadLocal<int[]> USE_EXPANSIONS = ThreadLocal.withInitial(() -> new int[1]);
    private static final ThreadLocal<int[]> MASK_APPLIES = ThreadLocal.withInitial(() -> new int[1]);

    private static final ThreadLocal<Boolean> SKIP_ANIMATION = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<int[]> DEVICE = ThreadLocal.withInitial(() -> new int[]{1024, 1024});

    private SvgRenderer() {
    }

    /** 在指定视口渲染 SVG 首帧，输出 ARGB 图像。每边最多 1024 像素。 */
    public static BufferedImage render(SvgParser.Document document, int width, int height) {
        return render(document, width, height, 0L, false, false);
    }

    /**
     * @param timeMs 动画时间，单位为毫秒
     * @param cropWidth 按宽度等比缩放并从顶部裁剪，忽略根元素的 preserveAspectRatio
     * @param skipAnimation 使用静态属性，跳过动画
     */
    public static BufferedImage render(SvgParser.Document document, int width, int height, long timeMs, boolean cropWidth, boolean skipAnimation) {
        SKIP_ANIMATION.set(skipAnimation);
        USE_EXPANSIONS.get()[0] = 0;
        MASK_APPLIES.get()[0] = 0;
        int safeWidth = Math.max(1, Math.min(width, 1024));
        int safeHeight = Math.max(1, Math.min(height, 1024));
        DEVICE.get()[0] = safeWidth;
        DEVICE.get()[1] = safeHeight;
        BufferedImage image = new BufferedImage(safeWidth, safeHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setColor(new Color(0, 0, 0, 0));
            g.setComposite(AlphaComposite.Src);
            g.fillRect(0, 0, safeWidth, safeHeight);
            g.setComposite(AlphaComposite.SrcOver);

            SvgNode root = document.root();
            SvgViewBox box = root.viewBox();
            if (box == null) {
                double[] bounds = intrinsicBox(document);
                box = SvgViewBox.implicit(bounds[0], bounds[1], bounds[2], bounds[3]);
            }
            if (box.width() <= 0 || box.height() <= 0
                    || SvgNumbers.length(root.attribute("width"), safeWidth, safeWidth) == 0
                    || SvgNumbers.length(root.attribute("height"), safeHeight, safeHeight) == 0) return image;
            AffineTransform base;
            if (cropWidth) {
                double scale = safeWidth / box.width();
                base = AffineTransform.getScaleInstance(scale, scale);
                base.translate(-box.x(), -box.y());
            } else {
                base = box.transform(safeWidth, safeHeight);
            }
            g.clipRect(0, 0, safeWidth, safeHeight);
            AffineTransform transform = root.transform();
            if (transform != null) g.transform(transform);
            g.transform(base);
            if (root.viewBox() == null || cropWidth) {
                g.clip(new Rectangle2D.Double(box.x(), box.y(), box.width(), box.height()));
            }
            SvgStyle style = SvgStyle.of(SvgStyle.root(), root, document.rules(), Map.of());
            if (!style.visible()) return image;
            Viewport viewport = new Viewport(box.width(), box.height(), (float) Math.min(base.getScaleX(), base.getScaleY()));
            for (SvgNode child : root.children()) {
                draw(g, document, child, style, timeMs, 0, viewport);
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    public static double[] intrinsicBox(SvgParser.Document document) {
        SvgNode root = document.root();
        SvgViewBox box = root.viewBox();
        double w = absoluteLength(root.attribute("width"));
        double h = absoluteLength(root.attribute("height"));
        if (box != null && box.width() > 0 && box.height() > 0) {
            if (w <= 0) w = h > 0 ? h * box.width() / box.height() : box.width();
            if (h <= 0) h = w * box.height() / box.width();
            double factor = Math.min(1, MAX_BOX / Math.max(w, h));
            return new double[]{box.x(), box.y(), w * factor, h * factor};
        }
        if (w > 0.0 && h > 0.0) {
            return new double[]{0.0, 0.0, w, h};
        }
        Rectangle2D measured = measure(document);
        if (measured != null && measured.getWidth() > 0.5 && measured.getHeight() > 0.5) {
            return new double[]{measured.getX(), measured.getY(), measured.getWidth(), measured.getHeight()};
        }
        return new double[]{0.0, 0.0, w > 0.0 ? w : 128.0, h > 0.0 ? h : 128.0};
    }

    private static double absoluteLength(String raw) {
        return SvgNumbers.length(raw, Double.NaN, -1);
    }

    record Viewport(double width, double height, float scale) {
        float length(SvgNode node, String key, double fallback) {
            double basis = switch (key) {
                case "y", "y1", "y2", "cy", "dy", "ry", "height" -> height;
                case "r" -> Math.hypot(width, height) / Math.sqrt(2);
                default -> width;
            };
            return (float) SvgNumbers.length(node.attribute(key), basis, fallback);
        }
    }

    public static Rectangle2D measure(SvgParser.Document document) {
        Rectangle2D[] accumulator = new Rectangle2D[]{null};
        AffineTransform identity = new AffineTransform();
        SvgViewBox box = document.root().viewBox();
        Viewport viewport = box == null ? new Viewport(128, 128, 1) : new Viewport(box.width(), box.height(), 1);
        for (SvgNode child : document.root().children()) {
            measureNode(child, identity, accumulator, 0, viewport);
        }
        return accumulator[0];
    }

    private static void measureNode(SvgNode node, AffineTransform parent, Rectangle2D[] accumulator, int depth, Viewport viewport) {
        if (node == null || depth > 40) {
            return;
        }
        String tag = node.tag().toLowerCase(Locale.ROOT);
        if (SKIP.contains(tag)) {
            return;
        }
        AffineTransform current = parent;
        AffineTransform local = node.transform();
        if (local != null) {
            current = new AffineTransform(parent);
            current.concatenate(local);
        }
        Shape shape = shapeOf(node, tag, viewport);
        if (shape != null) {
            Rectangle2D bounds = current.createTransformedShape(shape).getBounds2D();
            if (accumulator[0] == null) {
                accumulator[0] = bounds;
            } else {
                accumulator[0].add(bounds);
            }
            return;
        }
        for (SvgNode child : node.children()) {
            measureNode(child, current, accumulator, depth + 1, viewport);
        }
    }

    private static void draw(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle parentStyle,
                             long timeMs, int depth, Viewport viewport) {
        if (node == null || depth > 40) {
            return;
        }
        String tag = node.tag().toLowerCase(Locale.ROOT);
        if (SKIP.contains(tag)) {
            return;
        }
        Map<String, String> overrides = SKIP_ANIMATION.get() ? java.util.Collections.emptyMap() : SvgAnimation.overrides(node, timeMs);
        SvgStyle style = SvgStyle.of(parentStyle, node, document.rules(), overrides);
        if (!style.visible()) {
            return;
        }

        AffineTransform savedTransform = g.getTransform();
        Composite savedComposite = g.getComposite();
        Shape savedClip = g.getClip();
        AffineTransform local = overrides.containsKey("transform")
                ? SvgTransform.parse(overrides.get("transform")) : node.transform();
        String shorthand = style.get("animation");
        if (!SKIP_ANIMATION.get() && shorthand != null) {
            var animation = document.animations().get(shorthand);
            if (animation != null) local = animation.apply(style, timeMs, local);
        }
        if (local != null) {
            g.transform(local);
        }

        Shape clip = clipShape(document, style, viewport);
        if (clip != null) {
            g.clip(clip);
        }

        float opacity = style.opacity("opacity", 1.0f);
        if (opacity == 0) {
            g.setTransform(savedTransform);
            g.setClip(savedClip);
            return;
        }
        String filterRef = style.get("filter");
        String maskRef = style.get("mask");
        boolean needsLayer = filterRef != null || maskRef != null || ((CONTAINERS.contains(tag) || "use".equals(tag)) && opacity < 0.999f);

        if (needsLayer) {
            int[] device = DEVICE.get();
            Rectangle2D canvas = new Rectangle2D.Double(0, 0, device[0], device[1]);
            Shape clipNow = g.getClip();
            Shape deviceClip = clipNow == null ? canvas : g.getTransform().createTransformedShape(clipNow);
            Rectangle2D area = deviceClip.getBounds2D().createIntersection(canvas);
            SvgNode filter = resolve(document, filterRef);
            if (filter != null && maskRef == null && !"userSpaceOnUse".equals(filter.attribute("filterUnits"))) {
                area = filterArea(document, node, filter, viewport, g.getTransform(), area);
            }
            if (area.getWidth() < 1.0 || area.getHeight() < 1.0) {
                g.setTransform(savedTransform);
                g.setComposite(savedComposite);
                g.setClip(savedClip);
                return;
            }
            int layerWidth = Math.max(1, (int) Math.ceil(area.getWidth()));
            int layerHeight = Math.max(1, (int) Math.ceil(area.getHeight()));
            BufferedImage layer = new BufferedImage(layerWidth, layerHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D lg = layer.createGraphics();
            lg.setRenderingHints(g.getRenderingHints());
            try {
                lg.translate(-area.getX(), -area.getY());
                lg.transform(g.getTransform());
                lg.setComposite(AlphaComposite.SrcOver);
                paintNode(lg, document, node, tag, style, timeMs, depth, viewport, 1.0f);
            } finally {
                lg.dispose();
            }
            BufferedImage effected = layer;
            if (maskRef != null) {
                effected = applyMask(document, maskRef, effected, area, g.getTransform(), viewport, depth + 1);
            }
            if (filter != null) {
                float scale = (float) Math.sqrt(Math.abs(g.getTransform().getDeterminant()));
                if (!(scale > 0) || !Float.isFinite(scale)) scale = viewport.scale;
                effected = SvgFilter.apply(filter, effected,
                        new Rectangle2D.Double(0, 0, area.getWidth() / scale, area.getHeight() / scale), scale);
            }
            if (opacity < 0.999f) {
                effected = applyOpacity(effected, opacity);
            }
            g.setTransform(new AffineTransform());
            g.setComposite(AlphaComposite.SrcOver);
            g.drawImage(effected, (int) Math.floor(area.getX()), (int) Math.floor(area.getY()), null);
            g.setTransform(savedTransform);
        } else {
            paintNode(g, document, node, tag, style, timeMs, depth, viewport, opacity);
        }

        g.setTransform(savedTransform);
        g.setComposite(savedComposite);
        g.setClip(savedClip);
    }

    // Restrict blur buffers for individual shapes to their expanded filter region.
    private static Rectangle2D filterArea(SvgParser.Document document, SvgNode node, SvgNode filter,
                                          Viewport viewport, AffineTransform transform, Rectangle2D canvas) {
        if ("use".equals(node.tag())) {
            transform.translate(viewport.length(node, "x", 0), viewport.length(node, "y", 0));
            node = resolve(document, href(node));
            if (node == null || node.transform() != null || SvgAnimation.animated(node)) return canvas;
        }
        Shape geometry = shapeOf(node, node.tag(), viewport);
        if (geometry == null) return canvas;
        Rectangle2D bounds = geometry.getBounds2D();
        Rectangle2D region = SvgFilter.region(filter, bounds);
        if (bounds.isEmpty() || !region.contains(bounds)) return canvas;
        Rectangle2D pixels = transform.createTransformedShape(region).getBounds2D();
        return pixels.createIntersection(canvas).getBounds();
    }

    // Both nested SVGs and symbol instances establish a new percentage basis and clip.
    private static void drawViewport(Graphics2D g, SvgParser.Document document, SvgNode node, SvgNode size,
                                     SvgStyle style, long timeMs, int depth, Viewport parent) {
        if (!style.visible()) return;
        float width = parent.length(size, "width", parent.width);
        float height = parent.length(size, "height", parent.height);
        SvgViewBox box = node.viewBox();
        if (width <= 0 || height <= 0 || (box != null && (box.width() == 0 || box.height() == 0))) return;
        Graphics2D nested = (Graphics2D) g.create();
        try {
            if (size == node) nested.translate(parent.length(node, "x", 0), parent.length(node, "y", 0));
            nested.clip(new Rectangle2D.Float(0, 0, width, height));
            Viewport viewport = new Viewport(width, height, parent.scale);
            if (box != null) {
                AffineTransform base = box.transform(width, height);
                nested.transform(base);
                float scale = (float) (parent.scale * Math.min(base.getScaleX(), base.getScaleY()));
                viewport = new Viewport(box.width(), box.height(), scale);
            }
            for (SvgNode child : node.children()) {
                draw(nested, document, child, style, timeMs, depth + 1, viewport);
            }
        } finally {
            nested.dispose();
        }
    }

    private static void paintNode(Graphics2D g, SvgParser.Document document, SvgNode node, String tag, SvgStyle style,
                                  long timeMs, int depth, Viewport viewport,
                                  float elementOpacity) {
        if ("svg".equals(tag)) {
            drawViewport(g, document, node, node, style, timeMs, depth, viewport);
            return;
        }
        if (CONTAINERS.contains(tag)) {
            for (SvgNode child : node.children()) {
                draw(g, document, child, style, timeMs, depth + 1, viewport);
            }
            return;
        }
        if ("use".equals(tag)) {
            SvgNode target = resolve(document, href(node));
            if (target == null) {
                return;
            }
            int[] expansions = USE_EXPANSIONS.get();
            if (++expansions[0] > MAX_USE_EXPANSIONS) {
                return;
            }
            AffineTransform saved = g.getTransform();
            float x = viewport.length(node, "x", 0.0f);
            float y = viewport.length(node, "y", 0.0f);
            if (x != 0.0f || y != 0.0f) {
                g.translate(x, y);
            }
            if ("symbol".equals(target.tag().toLowerCase(Locale.ROOT))) {
                SvgStyle symbolStyle = SvgStyle.of(style, target, document.rules(), Map.of());
                drawViewport(g, document, target, node, symbolStyle, timeMs, depth, viewport);
            } else {
                draw(g, document, target, style, timeMs, depth + 1, viewport);
            }
            g.setTransform(saved);
            return;
        }
        if ("text".equals(tag)) {
            drawText(g, document, node, style, viewport);
            return;
        }
        if ("image".equals(tag)) {
            drawImage(g, node, viewport);
            return;
        }
        Shape shape = shapeOf(node, tag, viewport);
        if (shape == null) {
            for (SvgNode child : node.children()) {
                draw(g, document, child, style, timeMs, depth + 1, viewport);
            }
            return;
        }
        paintShape(g, document.root(), style, shape, elementOpacity, node.pathLengthScale());
    }

    private static Shape fillShape(Shape shape, SvgStyle style) {
        if (!(shape instanceof Path2D)) {
            return shape;
        }
        Path2D path = (Path2D) shape;
        String raw = style.get("fill-rule");
        int rule = raw != null && "evenodd".equalsIgnoreCase(raw.trim()) ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO;
        if (path.getWindingRule() == rule) {
            return path;
        }
        Path2D copy = (Path2D) path.clone();
        copy.setWindingRule(rule);
        return copy;
    }

    static void paintShape(Graphics2D g, SvgNode root, SvgStyle style, Shape shape, float elementOpacity, double pathLengthScale) {
        Rectangle2D bounds = shape.getBounds2D();
        String fillRaw = style.get("fill", "black");
        if (!"none".equals(fillRaw)) {
            Paint paint = SvgPaint.of(root, style, fillRaw, bounds);
            if (paint != null) {
                Composite saved = g.getComposite();
                float alpha = Math.max(0.0f, Math.min(1.0f, style.opacity("fill-opacity", 1.0f) * elementOpacity));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g.setPaint(paint);
                g.fill(fillShape(shape, style));
                g.setComposite(saved);
            }
        }
        String strokeRaw = style.get("stroke", "none");
        if (!"none".equals(strokeRaw)) {
            Paint paint = SvgPaint.of(root, style, strokeRaw, bounds);
            if (paint != null) {
                Composite saved = g.getComposite();
                float alpha = Math.max(0.0f, Math.min(1.0f, style.opacity("stroke-opacity", 1.0f) * elementOpacity));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g.setPaint(paint);
                g.setStroke(strokeOf(style, pathLengthScale));
                g.draw(shape);
                g.setComposite(saved);
            }
        }
    }

    private static BasicStroke strokeOf(SvgStyle style, double pathLengthScale) {
        float width = style.number("stroke-width", 1.0f);
        if (width <= 0.0f) {
            width = 1.0f;
        }
        int cap = switch (style.get("stroke-linecap", "butt")) {
            case "round" -> BasicStroke.CAP_ROUND;
            case "square" -> BasicStroke.CAP_SQUARE;
            default -> BasicStroke.CAP_BUTT;
        };
        int join = switch (style.get("stroke-linejoin", "miter")) {
            case "round" -> BasicStroke.JOIN_ROUND;
            case "bevel" -> BasicStroke.JOIN_BEVEL;
            default -> BasicStroke.JOIN_MITER;
        };
        float miterLimit = style.number("stroke-miterlimit", 4.0f);
        if (miterLimit < 1.0f) miterLimit = 4.0f;
        String dashRaw = style.get("stroke-dasharray");
        if (dashRaw != null && !dashRaw.isBlank() && !"none".equals(dashRaw)) {
            float[] values = SvgTransform.lengthList(dashRaw);
            if (values.length > 0) {
                double period = 0;
                for (int i = 0; i < values.length; i++) {
                    values[i] = (float) (values[i] * pathLengthScale);
                    if (values[i] < 0 || !Float.isFinite(values[i])) return new BasicStroke(width, cap, join, miterLimit);
                    period += values[i];
                }
                if (values.length % 2 != 0) period *= 2;
                if (period > 0 && period <= Float.MAX_VALUE) {
                    double phase = style.number("stroke-dashoffset", 0) * pathLengthScale % period;
                    if (phase < 0) phase += period;
                    return new BasicStroke(width, cap, join, miterLimit, values, (float) phase);
                }
            }
        }
        return new BasicStroke(width, cap, join, miterLimit);
    }

    static Shape shapeOf(SvgNode node, String tag, Viewport viewport) {
        switch (tag) {
            case "rect": {
                float x = viewport.length(node, "x", 0.0f);
                float y = viewport.length(node, "y", 0.0f);
                float w = viewport.length(node, "width", 0.0f);
                float h = viewport.length(node, "height", 0.0f);
                if (w <= 0.0f || h <= 0.0f) {
                    return null;
                }
                float rx = viewport.length(node, "rx", 0.0f);
                float ry = viewport.length(node, "ry", rx);
                if (rx <= 0.0f && ry <= 0.0f) {
                    return new Rectangle2D.Float(x, y, w, h);
                }
                rx = Math.min(rx <= 0.0f ? ry : rx, w / 2.0f);
                ry = Math.min(ry <= 0.0f ? rx : ry, h / 2.0f);
                return new java.awt.geom.RoundRectangle2D.Float(x, y, w, h, rx * 2.0f, ry * 2.0f);
            }
            case "circle": {
                float cx = viewport.length(node, "cx", 0.0f);
                float cy = viewport.length(node, "cy", 0.0f);
                float r = viewport.length(node, "r", 0.0f);
                if (r <= 0.0f) {
                    return null;
                }
                return new Ellipse2D.Float(cx - r, cy - r, r * 2.0f, r * 2.0f);
            }
            case "ellipse": {
                float cx = viewport.length(node, "cx", 0.0f);
                float cy = viewport.length(node, "cy", 0.0f);
                float rx = viewport.length(node, "rx", 0.0f);
                float ry = viewport.length(node, "ry", 0.0f);
                if (rx <= 0.0f || ry <= 0.0f) {
                    return null;
                }
                return new Ellipse2D.Float(cx - rx, cy - ry, rx * 2.0f, ry * 2.0f);
            }
            case "line": {
                return new Line2D.Float(
                        viewport.length(node, "x1", 0.0f),
                        viewport.length(node, "y1", 0.0f),
                        viewport.length(node, "x2", 0.0f),
                        viewport.length(node, "y2", 0.0f));
            }
            case "polyline":
            case "polygon":
            case "path":
                return node.path();
            default:
                return null;
        }
    }

    private static void collectTextParts(SvgNode node, List<SvgNode> parts, int depth) {
        if (node == null || depth > 8) {
            return;
        }
        String text = node.text();
        if (text != null && !text.isEmpty()) {
            parts.add(node);
        }
        for (SvgNode child : node.children()) {
            String childTag = child.tag().toLowerCase(Locale.ROOT);
            if ("tspan".equals(childTag) || "textpath".equals(childTag) || "text".equals(childTag)) {
                collectTextParts(child, parts, depth + 1);
            }
        }
    }

    private static Font textFont(SvgStyle style) {
        float size = style.number("font-size", 12.0f);
        if (size <= 0.0f) {
            return null;
        }
        int fontStyle = Font.PLAIN;
        String weight = style.get("font-weight");
        if ("bold".equals(weight) || "700".equals(weight) || "800".equals(weight) || "900".equals(weight)) {
            fontStyle |= Font.BOLD;
        }
        if ("italic".equals(style.get("font-style"))) {
            fontStyle |= Font.ITALIC;
        }
        return new Font(style.get("font-family", "SansSerif"), fontStyle, Math.max(1, Math.round(size)));
    }

    private static void drawText(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style, Viewport viewport) {
        List<SvgNode> parts = new ArrayList<>();
        collectTextParts(node, parts, 0);
        if (parts.isEmpty()) {
            return;
        }
        Font font = textFont(style);
        if (font == null) {
            return;
        }
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics(font);
        float cursorX = viewport.length(node, "x", 0.0f);
        float cursorY = viewport.length(node, "y", 0.0f);
        String anchor = style.get("text-anchor", "start");
        if (!"start".equals(anchor)) {
            float total = 0.0f;
            for (SvgNode part : parts) {
                total += metrics.stringWidth(part.text());
            }
            if ("middle".equals(anchor)) {
                cursorX -= total / 2.0f;
            } else if ("end".equals(anchor)) {
                cursorX -= total;
            }
        }
        for (SvgNode part : parts) {
            SvgStyle partStyle = part == node ? style
                    : SvgStyle.of(style, part, document.rules(), java.util.Collections.emptyMap());
            Font partFont = part == node ? font : textFont(partStyle);
            if (partFont == null) {
                continue;
            }
            g.setFont(partFont);
            FontMetrics partMetrics = g.getFontMetrics(partFont);
            float size = partStyle.number("font-size", 12.0f);
            float x = part == node ? cursorX : viewport.length(part, "x", cursorX);
            float y = part == node ? cursorY : viewport.length(part, "y", cursorY);
            x += viewport.length(part, "dx", 0.0f);
            y += viewport.length(part, "dy", 0.0f);
            String content = part.text();
            float width = partMetrics.stringWidth(content);
            Paint paint = SvgPaint.of(document.root(), partStyle, partStyle.get("fill", "black"),
                    new Rectangle2D.Float(x, y - size, width, size));
            if (paint != null) {
                g.setPaint(paint);
                g.drawString(content, x, y);
            }
            cursorX = x + width;
            cursorY = y;
        }
    }

    private static void drawImage(Graphics2D g, SvgNode node, Viewport viewport) {
        String href = href(node);
        if (href == null || !href.startsWith("data:")) {
            return;
        }
        int comma = href.indexOf(',');
        if (comma < 0) {
            return;
        }
        try {
            String meta = href.substring(5, comma);
            String payload = href.substring(comma + 1);
            byte[] bytes = meta.contains("base64")
                    ? Base64.getDecoder().decode(payload)
                    : payload.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (bytes.length == 0 || bytes.length > 1024 * 1024) {
                return;
            }
            BufferedImage source = decodeBoundedImage(bytes);
            if (source == null) {
                return;
            }
            float x = viewport.length(node, "x", 0.0f);
            float y = viewport.length(node, "y", 0.0f);
            float w = viewport.length(node, "width", source.getWidth());
            float h = viewport.length(node, "height", source.getHeight());
            g.drawImage(source, (int) x, (int) y, (int) w, (int) h, null);
        } catch (Exception ignored) {
        }
    }

    private static BufferedImage decodeBoundedImage(byte[] bytes) {
        ImageInputStream stream = null;
        ImageReader reader = null;
        try {
            stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes));
            if (stream == null) {
                return null;
            }
            java.util.Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return null;
            }
            reader = readers.next();
            reader.setInput(stream, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0 || width > MAX_IMAGE_SIDE || height > MAX_IMAGE_SIDE
                    || (long) width * height > MAX_IMAGE_PIXELS) {
                return null;
            }
            return reader.read(0);
        } catch (Exception e) {
            return null;
        } finally {
            if (reader != null) {
                reader.dispose();
            }
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static Shape clipShape(SvgParser.Document document, SvgStyle style, Viewport viewport) {
        String raw = style.get("clip-path");
        if (raw == null || !raw.startsWith("url(")) {
            return null;
        }
        SvgNode clipNode = resolve(document, raw);
        if (clipNode == null) {
            return null;
        }
        Area area = new Area();
        collectClip(document, clipNode, area, new AffineTransform(), viewport);
        return area;
    }

    private static void collectClip(SvgParser.Document document, SvgNode node, Area area, AffineTransform parent, Viewport viewport) {
        AffineTransform current = parent;
        AffineTransform local = node.transform();
        if (local != null) {
            current = new AffineTransform(parent);
            current.concatenate(local);
        }
        if ("use".equals(node.tag())) {
            SvgNode target = resolve(document, href(node));
            if (target == null) return;
            // Clip references are restricted to geometry; never follow chains of use elements.
            current = new AffineTransform(current);
            current.translate(viewport.length(node, "x", 0), viewport.length(node, "y", 0));
            AffineTransform transform = target.transform();
            if (transform != null) current.concatenate(transform);
            Shape geometry = shapeOf(target, target.tag(), viewport);
            if (geometry != null) area.add(new Area(current.createTransformedShape(geometry)));
            return;
        }
        Shape shape = shapeOf(node, node.tag(), viewport);
        if (shape != null) {
            area.add(new Area(current.createTransformedShape(shape)));
        }
        for (SvgNode child : node.children()) {
            collectClip(document, child, area, current, viewport);
        }
    }

    private static BufferedImage applyMask(SvgParser.Document document, String reference, BufferedImage content,
                                          Rectangle2D clipBounds, AffineTransform layerTransform, Viewport viewport, int depth) {
        SvgNode maskNode = resolve(document, reference);
        if (maskNode == null || depth > MAX_NESTING) {
            return content;
        }
        int[] applies = MASK_APPLIES.get();
        if (++applies[0] > MAX_MASK_APPLICATIONS) {
            return content;
        }
        int[] savedDevice = DEVICE.get().clone();
        DEVICE.get()[0] = content.getWidth();
        DEVICE.get()[1] = content.getHeight();
        BufferedImage mask = new BufferedImage(content.getWidth(), content.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = mask.createGraphics();
        try {
            mg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            mg.setComposite(AlphaComposite.Clear);
            mg.fillRect(0, 0, content.getWidth(), content.getHeight());
            mg.setComposite(AlphaComposite.SrcOver);
            AffineTransform base = new AffineTransform();
            base.translate(-clipBounds.getX(), -clipBounds.getY());
            base.concatenate(layerTransform);
            mg.transform(base);
            SvgStyle style = SvgStyle.root();
            for (SvgNode child : maskNode.children()) {
                draw(mg, document, child, style, 0L, depth, viewport);
            }
        } finally {
            mg.dispose();
            DEVICE.get()[0] = savedDevice[0];
            DEVICE.get()[1] = savedDevice[1];
        }
        BufferedImage result = new BufferedImage(content.getWidth(), content.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < content.getHeight(); y++) {
            for (int x = 0; x < content.getWidth(); x++) {
                int src = content.getRGB(x, y);
                int msk = mask.getRGB(x, y);
                int luminance = Math.max(Math.max((msk >> 16) & 0xFF, (msk >> 8) & 0xFF), msk & 0xFF);
                int alpha = ((msk >>> 24) & 0xFF) * luminance / 255;
                int outAlpha = ((src >>> 24) & 0xFF) * alpha / 255;
                result.setRGB(x, y, (outAlpha << 24) | (src & 0x00FFFFFF));
            }
        }
        return result;
    }

    private static BufferedImage applyOpacity(BufferedImage source, float opacity) {
        BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        try {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        return result;
    }

    static SvgNode resolve(SvgParser.Document document, String reference) {
        if (reference == null) {
            return null;
        }
        String id = SvgPaint.innerId(reference);
        if (id == null && reference.startsWith("#")) {
            id = reference.substring(1).trim();
        }
        if (id == null) {
            return null;
        }
        return document.root().index().get(id);
    }

    private static String href(SvgNode node) {
        String href = node.attribute("href");
        if (href == null) {
            href = node.attribute("xlink:href");
        }
        return href;
    }
}
