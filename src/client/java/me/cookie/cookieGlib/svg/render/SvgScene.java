package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 将独立图形编译成局部坐标系下的图层。遇到无法独立合成的内容时，
 * 整个文档交给软件渲染器绘制，以保留原有的图层顺序。 */
public final class SvgScene {
    private static final Set<String> DEFINITIONS = Set.of("defs", "title", "desc", "metadata", "style",
            "lineargradient", "radialgradient", "clippath", "filter", "mask", "symbol");
    private static final int MAX_LAYERS = 64;
    private static final int MAX_PIXELS = 4 * 1024 * 1024;

    private final SvgParser.Document document;
    private final SvgRenderer.Viewport viewport;
    private final List<Layer> layers = new ArrayList<>();
    private int pixels;

    private SvgScene(SvgParser.Document document, SvgRenderer.Viewport viewport) {
        this.document = document;
        this.viewport = viewport;
    }

    /** 编译过程不调用 GPU。返回 null 时，调用方应使用软件渲染整张纹理。 */
    public static SvgScene compile(SvgParser.Document document, int width, int height) {
        SvgNode root = document.root();
        var box = root.viewBox();
        if (!document.animated() || width <= 0 || height <= 0
                || SvgNumbers.length(root.attribute("width"), width, width) == 0
                || SvgNumbers.length(root.attribute("height"), height, height) == 0) return null;
        if (box == null) {
            double w = SvgNumbers.length(root.attribute("width"), Double.NaN, 0);
            double h = SvgNumbers.length(root.attribute("height"), Double.NaN, 0);
            if (w <= 0 || h <= 0 || Math.abs(w / h - (double) width / height) > .001) return null;
            box = SvgViewBox.implicit(0, 0, w, h);
        }
        if (box.width() <= 0 || box.height() <= 0) return null;
        AffineTransform base = box.transform(width, height);
        if (root.transform() != null) base.preConcatenate(root.transform());
        float scale = (float) Math.sqrt(Math.abs(base.getDeterminant()));
        if (!(scale > 0) || !Float.isFinite(scale)) return null;
        var scene = new SvgScene(document, new SvgRenderer.Viewport(box.width(), box.height(), scale));
        SvgStyle style = SvgStyle.of(SvgStyle.root(), root, document.rules(), Map.of());
        if (!style.visible()) return null;
        Motion origin = new Motion(null, base, null, style, null);
        for (SvgNode child : root.children()) {
            if (!scene.add(child, style, origin, null)) return null;
        }
        return scene.layers.isEmpty() ? null : scene;
    }

    public List<Layer> layers() {
        return List.copyOf(layers);
    }

    public int pixels() {
        return pixels;
    }

    private boolean add(SvgNode node, SvgStyle parent, Motion ancestor, Shape clip) {
        String tag = node.tag();
        if (DEFINITIONS.contains(tag) || SvgAnimation.isAnimation(tag)) return true;
        if (layers.size() >= MAX_LAYERS) return false;
        boolean group = "g".equals(tag) || "a".equals(tag);
        boolean smil = false;
        for (SvgNode child : node.children()) {
            if (!SvgAnimation.isAnimation(child.tag())) continue;
            String key = child.attribute("attributeName");
            if (!"animatetransform".equals(child.tag()) && !"transform".equals(key)
                    && (group || !"opacity".equals(key))) return false;
            smil = true;
        }
        SvgStyle style = SvgStyle.of(parent, node, document.rules(), Map.of());
        if (!style.visible()) return true;
        if (style.get("mask") != null) return false;
        String shorthand = style.get("animation");
        SvgCssAnimation animation = shorthand == null ? null : document.animations().get(shorthand);
        Motion motion = new Motion(ancestor, node.transform(), animation, style, smil ? node : null);
        SvgNode filter = SvgRenderer.resolve(document, style.get("filter"));
        if (group) {
            if (clip != null || filter != null || style.opacity("opacity", 1) != 1
                    || animation != null && (animation.changesPaint() || animation.changesOpacity())) return false;
            Shape groupClip = SvgRenderer.clipShape(document, style, viewport);
            for (SvgNode child : node.children()) {
                if (!add(child, style, motion, groupClip)) return false;
            }
            return true;
        }
        if (style.get("clip-path") != null) return false;
        if ("use".equals(tag)) {
            SvgNode target = SvgRenderer.resolve(document, node.attribute("href"));
            if (target == null || target.transform() != null || SvgAnimation.animated(target)
                    || viewport.length(node, "x", 0) != 0 || viewport.length(node, "y", 0) != 0) return false;
            style = SvgStyle.of(style, target, document.rules(), Map.of());
            if (style.get("filter") != null || style.get("mask") != null || style.get("clip-path") != null
                    || style.get("animation") != null || style.opacity("opacity", 1) != 1 || !style.visible()) return false;
            node = target;
        }
        Shape shape = SvgRenderer.shapeOf(node, node.tag(), viewport);
        if (shape == null) return false;
        Rectangle2D bounds = shape.getBounds2D();
        if (clip != null && (!(shape instanceof Rectangle2D) || filter != null
                || !"none".equals(style.get("stroke", "none")) || clip.getBounds2D().isEmpty())) return false;
        if (filter != null) {
            if (!"filter".equals(filter.tag()) || "userSpaceOnUse".equals(filter.attribute("filterUnits"))
                    || bounds.isEmpty()) return false;
            bounds = SvgFilter.region(filter, bounds);
        }
        double stroke = "none".equals(style.get("stroke", "none")) ? 0 : style.number("stroke-width", 1);
        if (animation != null) stroke = Math.max(stroke, animation.maxStrokeWidth());
        double pad = Math.ceil(stroke * viewport.scale() * Math.max(1, style.number("stroke-miterlimit", 4)) / 2) + 2;
        Tile tile = Tile.of(bounds, viewport.scale(), pad);
        Tile mask = clip == null ? null : Tile.of(clip.getBounds2D(), viewport.scale(), 1);
        if (tile == null || clip != null && mask == null) return false;
        double blur = glowSigma(filter) * viewport.scale();
        if (blur < .5 || blur > 12) blur = 0;
        Layer layer = new Layer(shape, style, node.pathLengthScale(), motion, tile, clip, mask, filter, blur);
        pixels += tile.width * tile.height * ((blur > 0 ? 3 : 1) + (layer.dash == null ? 0 : 1));
        if (mask != null) pixels += mask.width * mask.height;
        if (pixels > MAX_PIXELS) return false;
        layers.add(layer);
        return true;
    }

    // 只有先模糊再将原图覆盖到模糊结果上的滤镜才适用这两次 GPU 绘制。
    private static double glowSigma(SvgNode filter) {
        if (filter == null || filter.children().size() != 2) return 0;
        SvgNode blur = filter.children().getFirst(), merge = filter.children().getLast();
        if (!"fegaussianblur".equals(blur.tag()) || blur.attribute("in") != null
                || !"femerge".equals(merge.tag()) || merge.children().size() != 2
                || blur.attribute("result") == null
                || !blur.attribute("result").equals(merge.children().getFirst().attribute("in"))
                || !"SourceGraphic".equals(merge.children().getLast().attribute("in"))) return 0;
        double[] sigma = SvgNumbers.list(blur.attribute("stdDeviation"));
        return sigma.length == 1 ? sigma[0] : 0;
    }

    private record Tile(double x, double y, int width, int height, double scale) {
        static Tile of(Rectangle2D bounds, double scale, double pad) {
            double x = Math.floor(bounds.getMinX() * scale) - pad;
            double y = Math.floor(bounds.getMinY() * scale) - pad;
            double w = Math.ceil(bounds.getMaxX() * scale) + pad - x;
            double h = Math.ceil(bounds.getMaxY() * scale) + pad - y;
            if (!(w > 0 && h > 0 && w <= 1024 && h <= 1024)) return null;
            return new Tile(x, y, (int) w, (int) h, scale);
        }

        AffineTransform toLocal() {
            return new AffineTransform(1 / scale, 0, 0, 1 / scale, x / scale, y / scale);
        }

        AffineTransform toPixels() {
            return new AffineTransform(scale, 0, 0, scale, -x, -y);
        }

        BufferedImage draw(java.util.function.Consumer<Graphics2D> paint) {
            var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.translate(-x, -y);
                g.scale(scale, scale);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                paint.accept(g);
            } finally {
                g.dispose();
            }
            return image;
        }
    }

    private record Motion(Motion parent, AffineTransform base, SvgCssAnimation animation, SvgStyle style, SvgNode smil) {
        AffineTransform local(long time, SvgStyle sampled) {
            AffineTransform transform = base;
            if (smil != null) {
                var values = SvgAnimation.overrides(smil, time);
                if (values.containsKey("transform")) transform = SvgTransform.parse(values.get("transform"));
                if (values.containsKey("opacity")) sampled.props().put("opacity", values.get("opacity"));
            }
            return animation == null ? transform : animation.apply(sampled, time, transform);
        }

        AffineTransform world(long time) {
            AffineTransform result = parent == null ? new AffineTransform() : parent.world(time);
            AffineTransform transform = local(time, animation == null ? style : style.copy());
            if (transform != null) result.concatenate(transform);
            return result;
        }
    }

    /** transform 将图层像素映射到视口，uv 将裁剪蒙版的像素映射到源纹理坐标。 */
    public record Placement(AffineTransform transform, float opacity, AffineTransform uv, float strokeValue) {}

    public final class Layer {
        private final Shape geometry;
        private final SvgStyle paint;
        private final double pathScale;
        private final Motion motion;
        private final Tile tile;
        private final Shape clip;
        private final Tile mask;
        private final SvgNode filter;
        private final double sigma;
        private final boolean repaint;
        private final SvgDashPath dash;
        private final Color strokeColor;
        private final double maxWidth;

        private Layer(Shape geometry, SvgStyle paint, double pathScale, Motion motion, Tile tile,
                      Shape clip, Tile mask, SvgNode filter, double sigma) {
            this.geometry = geometry;
            this.paint = paint;
            this.pathScale = pathScale;
            this.motion = motion;
            this.tile = tile;
            this.clip = clip;
            this.mask = mask;
            this.filter = filter;
            this.sigma = sigma;
            var animation = motion.animation;
            boolean animatedPaint = animation != null && animation.changesPaint();
            boolean strokeOnly = animatedPaint && mask == null && "none".equals(paint.get("fill"))
                    && !"none".equals(paint.get("stroke", "none"));
            maxWidth = strokeOnly ? Math.max(paint.number("stroke-width", 1), animation.maxStrokeWidth()) : 0;
            // 细的纯色描边使用四档覆盖率采样。较宽的描边和复杂着色仍由软件绘制。
            strokeColor = strokeOnly && filter == null && animation.onlyPaintChange("stroke-width")
                    && maxWidth > 0 && maxWidth * tile.scale <= 4
                    && SvgPaint.of(document.root(), paint, paint.get("stroke"), geometry.getBounds2D()) instanceof Color c
                    ? c : null;
            dash = strokeOnly && sigma > 0 && animation.onlyPaintChange("stroke-dashoffset")
                    ? SvgDashPath.compile(geometry, SvgRenderer.strokeOf(paint, pathScale), pathScale, tile.toPixels()) : null;
            repaint = animatedPaint && strokeColor == null && dash == null;
        }

        public boolean repaint() { return repaint; }
        public SvgDashPath dash() { return dash; }
        public Color strokeColor() { return strokeColor; }
        public double sigma() { return sigma; }
        public int width() { return mask == null ? tile.width : mask.width; }
        public int height() { return mask == null ? tile.height : mask.height; }

        public BufferedImage mask() {
            return mask == null ? null : mask.draw(g -> {
                g.setColor(Color.WHITE);
                g.fill(clip);
            });
        }

        /** 生成供 GPU 使用的纹理。描边动画只需上传固定的覆盖率或颜色分布。 */
        public BufferedImage texture(long time) {
            if (strokeColor != null) return coverage();
            if (dash == null) return raster(time);
            return tile.draw(g -> {
                var color = SvgPaint.of(document.root(), paint, paint.get("stroke"), geometry.getBounds2D());
                if (color == null) return;
                g.setPaint(color);
                g.setComposite(AlphaComposite.Src.derive(paint.opacity("stroke-opacity", 1)));
                g.fill(new Rectangle2D.Double(tile.x / tile.scale, tile.y / tile.scale,
                        tile.width / tile.scale, tile.height / tile.scale));
            });
        }

        // RGBA 四个通道分别存储最大线宽的四分之一、二分之一、四分之三和全宽时的覆盖率。
        private BufferedImage coverage() {
            var packed = new BufferedImage(tile.width, tile.height, BufferedImage.TYPE_INT_ARGB);
            int[] data = ((DataBufferInt) packed.getRaster().getDataBuffer()).getData();
            SvgStyle sample = paint.copy();
            for (int i = 0; i < 4; i++) {
                sample.props().put("stroke-width", Double.toString(maxWidth * (i + 1) / 4));
                var image = tile.draw(g -> SvgRenderer.paintShape(g, document.root(), sample, geometry, 1, pathScale));
                int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
                int shift = ((2 - i) & 3) * 8;
                for (int j = 0; j < pixels.length; j++) data[j] |= (pixels[j] >>> 24) << shift;
            }
            return packed;
        }

        public BufferedImage raster(long time) {
            boolean animated = motion.animation != null && motion.animation.changesPaint();
            SvgStyle sampled = animated ? paint.copy() : paint;
            if (animated) motion.local(time, sampled);
            BufferedImage image = tile.draw(g -> SvgRenderer.paintShape(g, document.root(), sampled, geometry, 1, pathScale));
            if (filter == null || sigma > 0) return image;
            return SvgFilter.apply(filter, image, new Rectangle2D.Double(0, 0,
                    tile.width / tile.scale, tile.height / tile.scale), viewport.scale());
        }

        public Placement at(long time) {
            SvgStyle sampled = motion.animation == null && motion.smil == null ? motion.style : motion.style.copy();
            AffineTransform transform = motion.parent.world(time);
            AffineTransform local = motion.local(time, sampled);
            AffineTransform uv = null;
            if (mask == null) {
                if (local != null) transform.concatenate(local);
                transform.concatenate(tile.toLocal());
            } else {
                transform.concatenate(mask.toLocal());
                uv = AffineTransform.getScaleInstance(1.0 / tile.width, 1.0 / tile.height);
                uv.translate(-tile.x, -tile.y);
                uv.scale(tile.scale, tile.scale);
                try {
                    if (local != null) uv.concatenate(local.createInverse());
                } catch (NoninvertibleTransformException e) {
                    return new Placement(transform, 0, null, 0);
                }
                uv.concatenate(mask.toLocal());
            }
            float strokeValue = 0;
            if (dash != null) {
                strokeValue = sampled.number("stroke-dashoffset", paint.number("stroke-dashoffset", 0));
            } else if (strokeColor != null) {
                float width = sampled.number("stroke-width", paint.number("stroke-width", 1));
                strokeValue = (float) (4 * (width <= 0 ? 1 : width) / maxWidth);
            }
            return new Placement(transform, sampled.opacity("opacity", 1), uv, strokeValue);
        }
    }
}
