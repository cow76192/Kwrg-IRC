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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 将独立图形或静态子树编译成局部坐标系下的图层。遇到无法独立合成的内容时，
 * 整个文档交给软件渲染器绘制，以保留原有的图层顺序。 */
public final class SvgScene {
    static final Set<String> DEFINITIONS = Set.of("defs", "title", "desc", "metadata", "style",
            "lineargradient", "radialgradient", "clippath", "filter", "mask", "symbol");
    static final int MAX_LAYERS = 64;
    static final int MAX_PIXELS = 4 * 1024 * 1024;
    static final int MAX_TILE_SIZE = 1024;
    static final int TILE_PADDING = 2;
    private static final double SQRT2 = Math.sqrt(2.0);

    private final SvgParser.Document document;
    private final SvgRenderer.Viewport viewport;
    private final List<Layer> layers = new ArrayList<>();
    private final List<Layer> repainting = new ArrayList<>();
    private int pixels;
    private int transformCount;
    private SvgAtlas atlas;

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
        if (root.readTransform() != null) base.preConcatenate(root.readTransform());
        float scale = (float) Math.sqrt(Math.abs(base.getDeterminant()));
        if (!(scale > 0) || !Float.isFinite(scale)) return null;
        var scene = new SvgScene(document, new SvgRenderer.Viewport(box.width(), box.height(), scale));
        SvgStyle style = SvgStyle.of(SvgStyle.root(), root, document.rules(), Map.of());
        if (!style.visible()) return null;
        Motion origin = scene.makeMotion(null, base, null, style, null);
        for (SvgNode child : root.children()) {
            if (!scene.add(child, style, origin, null)) {
                if (width > MAX_TILE_SIZE || height > MAX_TILE_SIZE) return null;
                var plan = SvgSubtree.compile(document, scene.viewport, base, style, width, height);
                if (plan == null) return null;
                scene.transformCount = plan.transformCount();
                if (!scene.buildBatches(plan.batches(), width, height, 1.5)
                        && !scene.buildBatches(plan.batches(), width, height, 1)) return null;
                break;
            }
        }
        for (Layer layer : scene.layers) if (layer.repaint()) scene.repainting.add(layer);
        if (scene.layers.isEmpty()) return null;
        scene.atlas = SvgAtlas.pack(scene.layers, scene.pixels, MAX_PIXELS);
        scene.pixels = scene.pixels - scene.atlas.packedTilePixels() + scene.atlas.atlasPixels();
        return scene;
    }

    /** 按线帽与拐角类型计算描边外扩量，圆角和斜切不再乘以 miterlimit 造成纹理膨胀。 */
    static double strokePad(SvgStyle style) {
        if ("none".equals(style.get("stroke", "none"))) return 0;
        double width = Math.max(1, style.number("stroke-width", 1));
        String join = style.get("stroke-linejoin", "miter");
        String cap = style.get("stroke-linecap", "butt");
        double factor;
        if (!"round".equals(join) && !"bevel".equals(join)) {
            double miter = style.number("stroke-miterlimit", 4);
            factor = miter < 1 ? 4 : miter;
        } else {
            factor = "square".equals(cap) ? SQRT2 : 1;
        }
        return width * factor / 2.0;
    }

    private Motion makeMotion(Motion parent, AffineTransform base, SvgCssAnimation animation, SvgStyle style, SvgNode smil) {
        return new Motion(transformCount++, parent, base, animation, style, smil);
    }

    private boolean buildBatches(List<SvgSubtree.Batch> batches, int width, int height, double sampling) {
        layers.clear();
        pixels = 0;
        // 限制单帧局部重绘总像素，防止大面积几何动画退化为比软件渲染更重的纹理上传。
        int maxRepaintPixels = Math.max(65536, (width * height) / 2);
        int repaintPixels = 0;
        for (var batch : batches) {
            Tile tile = batchTile(batch, width, height, sampling);
            if (tile == null) return false;
            int area = tile.width * tile.height;
            pixels += area;
            if (pixels > MAX_PIXELS) return false;
            if (batch.repaint()) {
                repaintPixels += area;
                if (repaintPixels > maxRepaintPixels) return false;
            }
            layers.add(new Layer(batch, tile));
        }
        return true;
    }

    private Tile batchTile(SvgSubtree.Batch batch, int width, int height, double sampling) {
        Rectangle2D box = batch.bounds();
        if (box == null) return new Tile(0, 0, width, height, 1);
        double side = Math.max(box.getWidth(), box.getHeight());
        // 使用祖先变换链的最大像素缩放倍率，避免嵌套缩放组模糊或超出瓦片上限。
        double targetScale = batch.transform().maxScale;
        if (!(targetScale > 0) || !Double.isFinite(targetScale) || !(side > 0)) return null;
        double scale = targetScale;
        // 小型运动部件只栅格化一次，提高采样率可减轻旋转时的细线模糊。超预算时整组按原倍率重试。
        if (!batch.repaint() && !batch.transform().fixed() && side * scale <= MAX_TILE_SIZE / 2.0) {
            scale *= sampling;
        }
        // 为线性采样和边界向外取整留出透明像素。
        scale = Math.min(scale, (MAX_TILE_SIZE - 2 * TILE_PADDING - 1) / side);
        if (!(scale > 0) || scale < targetScale / 2.0) return null;
        return Tile.of(box, scale, TILE_PADDING);
    }

    public List<Layer> layers() {
        return List.copyOf(layers);
    }

    public int pixels() {
        return pixels;
    }

    /** 返回静态图层纹理图集布局；无可用图集时返回空图集（所有图层独立上传）。 */
    public SvgAtlas atlas() {
        return atlas;
    }

    /** 创建渲染线程独占的单帧矩阵求值器，复用于同一场景的连续帧合成。 */
    public Frame newFrame() {
        return new Frame(transformCount);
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
        Motion motion = makeMotion(ancestor, node.transform(), animation, style, smil ? node : null);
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
            if (target == null || target.readTransform() != null || SvgAnimation.animated(target)
                    || viewport.length(node, style, "x", 0) != 0 || viewport.length(node, style, "y", 0) != 0) return false;
            style = SvgStyle.of(style, target, document.rules(), Map.of());
            if (style.get("filter") != null || style.get("mask") != null || style.get("clip-path") != null
                    || style.get("animation") != null || style.opacity("opacity", 1) != 1 || !style.visible()) return false;
            node = target;
        }
        Shape shape = SvgRenderer.shapeOf(node, viewport, style);
        if (shape == null) return false;
        Rectangle2D bounds = shape.getBounds2D();
        if (clip != null && (!(shape instanceof Rectangle2D) || filter != null
                || !"none".equals(style.get("stroke", "none")) || clip.getBounds2D().isEmpty())) return false;
        if (filter != null) {
            if (!"filter".equals(filter.tag()) || "userSpaceOnUse".equals(filter.attribute("filterUnits"))
                    || bounds.isEmpty()) return false;
            bounds = SvgFilter.region(filter, bounds);
        }
        double padSvg = strokePad(style);
        if (animation != null && !"none".equals(style.get("stroke", "none"))) {
            double maxStroke = animation.maxStrokeWidth();
            if (maxStroke > 0) {
                double miter = style.number("stroke-miterlimit", 4);
                if (miter < 1) miter = 4;
                String join = style.get("stroke-linejoin", "miter");
                double factor = (!"round".equals(join) && !"bevel".equals(join)) ? miter
                        : ("square".equals(style.get("stroke-linecap", "butt")) ? SQRT2 : 1);
                padSvg = Math.max(padSvg, maxStroke * factor / 2.0);
            }
        }
        double pad = Math.ceil(padSvg * viewport.scale()) + 2;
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

    private static final class Tile {
        final double x;
        final double y;
        final int width;
        final int height;
        final double scale;
        // 预计算局部坐标变换，避免每帧每个图层重复 new AffineTransform。
        final AffineTransform local;

        Tile(double x, double y, int width, int height, double scale) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.scale = scale;
            this.local = new AffineTransform(1 / scale, 0, 0, 1 / scale, x / scale, y / scale);
        }

        static Tile of(Rectangle2D bounds, double scale, double pad) {
            double x = Math.floor(bounds.getMinX() * scale) - pad;
            double y = Math.floor(bounds.getMinY() * scale) - pad;
            double w = Math.ceil(bounds.getMaxX() * scale) + pad - x;
            double h = Math.ceil(bounds.getMaxY() * scale) + pad - y;
            if (!Double.isFinite(x + y + w + h) || !(w > 0 && h > 0 && w <= MAX_TILE_SIZE && h <= MAX_TILE_SIZE)) {
                return null;
            }
            return new Tile(x, y, (int) w, (int) h, scale);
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

    private record Motion(int id, Motion parent, AffineTransform base, SvgCssAnimation animation,
                          SvgStyle style, SvgNode smil) {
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

        /** 使用单帧缓存计算祖先世界变换，共享父组的图形只求值一次。 */
        void evalWorld(long time, AffineTransform[] cache, boolean[] valid, AffineTransform out) {
            if (!valid[id]) {
                AffineTransform slot = cache[id];
                if (parent == null) {
                    slot.setToIdentity();
                } else {
                    parent.evalWorld(time, cache, valid, slot);
                }
                if (smil == null && animation != null) {
                    animation.applyTransform(slot, time, base);
                } else {
                    AffineTransform transform = local(time, animation == null ? style : style.copy());
                    if (transform != null) slot.concatenate(transform);
                }
                valid[id] = true;
            }
            out.setTransform(cache[id]);
        }
    }

    /** transform 将图层像素映射到视口，uv 将裁剪蒙版的像素映射到源纹理坐标。 */
    public record Placement(AffineTransform transform, float opacity, AffineTransform uv, float strokeValue) {}

    /** 固定在视口上的矩形裁剪，不跟随内部图层的变换移动。 */
    public record Clip(int left, int top, int right, int bottom) {
        static Clip of(Rectangle2D box) {
            return new Clip((int) Math.round(box.getMinX()), (int) Math.round(box.getMinY()),
                    (int) Math.round(box.getMaxX()), (int) Math.round(box.getMaxY()));
        }

        Clip intersect(Clip other) {
            int l = Math.max(left, other.left), t = Math.max(top, other.top);
            int r = Math.min(right, other.right), b = Math.min(bottom, other.bottom);
            return l < r && t < b ? new Clip(l, t, r, b) : null;
        }
    }

    /** 渲染线程复用的单帧求值上下文：缓存共享父级变换并复用输出矩阵，降低合成热路径 GC。 */
    public final class Frame {
        private final AffineTransform[] cache;
        private final boolean[] valid;
        private final AffineTransform transform = new AffineTransform();
        private long time = Long.MIN_VALUE;
        private boolean hasTransform;
        private float opacity;
        private AffineTransform uv;
        private float strokeValue;

        private Frame(int count) {
            cache = new AffineTransform[count];
            for (int i = 0; i < count; i++) cache[i] = new AffineTransform();
            valid = new boolean[count];
        }

        public void begin(long time) {
            if (this.time != time) {
                this.time = time;
                Arrays.fill(valid, false);
            }
        }

        public void evaluate(Layer layer) {
            uv = null;
            strokeValue = 0;
            if (layer.batch != null) {
                if (layer.batch.bounds() == null) {
                    hasTransform = false;
                } else {
                    layer.batch.transform().eval(time, cache, valid, transform);
                    transform.concatenate(layer.tile.local);
                    hasTransform = true;
                }
                opacity = layer.batch.opacityAt(time);
                return;
            }
            var motion = layer.motion;
            if (layer.mask == null && layer.dash == null && layer.strokeColor == null
                    && motion.smil == null) {
                // 单图形纯变换/透明度快速路径：避免拷贝样式和创建临时 Placement。
                motion.evalWorld(time, cache, valid, transform);
                transform.concatenate(layer.tile.local);
                hasTransform = true;
                opacity = motion.animation == null
                        ? motion.style.opacity("opacity", 1)
                        : motion.animation.opacityAt(time, motion.style.opacity("opacity", 1));
                return;
            }
            Placement placement = layer.at(time);
            transform.setTransform(placement.transform());
            hasTransform = true;
            opacity = placement.opacity();
            uv = placement.uv();
            strokeValue = placement.strokeValue();
        }

        public AffineTransform transform() {
            return hasTransform ? transform : null;
        }

        public float opacity() {
            return opacity;
        }

        public AffineTransform uv() {
            return uv;
        }

        public float strokeValue() {
            return strokeValue;
        }
    }

    public boolean needsUpdate(long previous, long time) {
        for (Layer layer : repainting) if (layer.changed(previous, time)) return true;
        return false;
    }

    public void forEachUpdate(boolean initial, long previous, long time, java.util.function.BiConsumer<Integer, Layer> update) {
        SvgRenderer.rasterPass(() -> {
            for (int i = 0; i < layers.size(); i++) {
                Layer layer = layers.get(i);
                if (initial || layer.changed(previous, time)) update.accept(i, layer);
            }
        });
    }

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
        private final SvgSubtree.Batch batch;

        private Layer(SvgSubtree.Batch batch, Tile tile) {
            this.batch = batch;
            this.tile = tile;
            repaint = batch.repaint();
            geometry = clip = null;
            paint = null;
            motion = null;
            mask = null;
            filter = null;
            dash = null;
            strokeColor = null;
            pathScale = 1;
            sigma = maxWidth = 0;
        }

        private Layer(Shape geometry, SvgStyle paint, double pathScale, Motion motion, Tile tile,
                      Shape clip, Tile mask, SvgNode filter, double sigma) {
            batch = null;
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
                    ? SvgDashPath.compile(geometry, SvgRenderer.strokeOf(paint, pathScale, geometry), pathScale, tile.toPixels()) : null;
            repaint = animatedPaint && strokeColor == null && dash == null;
        }

        public Clip clip() { return batch == null ? null : batch.clip(); }

        /** 是否适合打入静态纹理图集（带透明边距、非重绘且不使用专用着色器）。 */
        boolean atlasEligible() {
            return !repaint && sigma == 0 && mask == null && strokeColor == null && dash == null
                    && (batch == null || batch.bounds() != null);
        }

        private boolean changed(long previous, long time) {
            if (!repaint || previous == time) return false;
            if (batch == null) return true;
            for (SvgAnimation.Track track : batch.geometry()) {
                if (Double.compare(track.value(previous), track.value(time)) != 0) return true;
            }
            return false;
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
            if (batch != null) return tile.draw(g -> SvgRenderer.drawBatch(g, document, batch, viewport,
                    tile.width, tile.height, time));
            boolean animated = motion.animation != null && motion.animation.changesPaint();
            SvgStyle sampled = animated ? paint.copy() : paint;
            if (animated) motion.local(time, sampled);
            BufferedImage image = tile.draw(g -> SvgRenderer.paintShape(g, document.root(), sampled, geometry, 1, pathScale));
            if (filter == null || sigma > 0) return image;
            return SvgFilter.apply(filter, image, new Rectangle2D.Double(0, 0,
                    tile.width / tile.scale, tile.height / tile.scale), viewport.scale());
        }

        public Placement at(long time) {
            if (batch != null) {
                AffineTransform world = new AffineTransform();
                if (batch.bounds() != null) {
                    world = batch.transform().world(time);
                    world.concatenate(tile.local);
                }
                return new Placement(world, batch.opacityAt(time), null, 0);
            }
            SvgStyle sampled = motion.animation == null && motion.smil == null ? motion.style : motion.style.copy();
            AffineTransform transform = motion.parent.world(time);
            AffineTransform local = motion.local(time, sampled);
            AffineTransform uv = null;
            if (mask == null) {
                if (local != null) transform.concatenate(local);
                transform.concatenate(tile.local);
            } else {
                transform.concatenate(mask.local);
                uv = AffineTransform.getScaleInstance(1.0 / tile.width, 1.0 / tile.height);
                uv.translate(-tile.x, -tile.y);
                uv.scale(tile.scale, tile.scale);
                try {
                    if (local != null) uv.concatenate(local.createInverse());
                } catch (NoninvertibleTransformException e) {
                    return new Placement(transform, 0, null, 0);
                }
                uv.concatenate(mask.local);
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
