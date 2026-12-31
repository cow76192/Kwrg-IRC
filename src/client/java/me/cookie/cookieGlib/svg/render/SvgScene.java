package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** 将 SVG 统一按静态子树与专用着色器叶节点编译成局部坐标系图层；无法独立合成时返回 null 回退软件渲染。 */
public final class SvgScene {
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
        if (document == null || !document.animated() || width <= 0 || height <= 0
                || width > MAX_TILE_SIZE || height > MAX_TILE_SIZE) return null;
        return SvgRenderer.rasterPass(() -> build(document, width, height));
    }

    private static SvgScene build(SvgParser.Document document, int width, int height) {
        SvgNode root = document.root();
        var box = root.viewBox();
        if (SvgNumbers.length(root.attribute("width"), width, width) == 0
                || SvgNumbers.length(root.attribute("height"), height, height) == 0) return null;

        if (box == null) {
            double w = SvgNumbers.length(root.attribute("width"), Double.NaN, 0);
            double h = SvgNumbers.length(root.attribute("height"), Double.NaN, 0);
            if (w <= 0 || h <= 0 || Math.abs(w / h - (double) width / height) > .001) return null;
            box = SvgViewBox.implicit(0, 0, w, h);
        }

        if (box.width() <= 0 || box.height() <= 0) return null;

        SvgStyle style = SvgStyle.of(SvgStyle.root(), root, document.rules(), Map.of());
        if (!style.displayed()) return null;
        AffineTransform base = box.transform(width, height);
        AffineTransform transform = SvgRenderer.staticTransform(document, root, style,
                new SvgRenderer.Viewport(box.width(), box.height(), 1));
        if (transform != null) base.preConcatenate(transform);

        float scale = (float) Math.sqrt(Math.abs(base.getDeterminant()));
        if (!(scale > 0) || !Float.isFinite(scale)) return null;

        var scene = new SvgScene(document, new SvgRenderer.Viewport(box.width(), box.height(), scale));
        var plan = SvgSubtree.compile(document, scene.viewport, base, style, width, height);
        if (plan == null) return null;
        scene.transformCount = plan.transformCount();
        if (!scene.buildBatches(plan.batches(), width, height)) return null;

        for (Layer layer : scene.layers) if (layer.repaint()) scene.repainting.add(layer);
        if (scene.layers.isEmpty()) return null;

        scene.atlas = SvgAtlas.pack(scene.layers, scene.pixels, MAX_PIXELS);
        scene.pixels = scene.pixels - scene.atlas.packedTilePixels() + scene.atlas.atlasPixels();
        return scene;
    }

    /** 按线帽与拐角类型计算描边外扩量，圆角和斜切不再乘以 miterlimit 造成纹理膨胀。 */
    static double strokePad(SvgStyle style, double viewportDiagonal) {
        return strokePad(style, viewportDiagonal, 0);
    }

    static double strokePad(SvgStyle style, double viewportDiagonal, double extraWidth) {
        if ("none".equalsIgnoreCase(style.get("stroke", "none").trim())) return 0;

        double width = Math.max(style.length(style.get("stroke-width"), viewportDiagonal, 1), extraWidth);
        if (!(width > 0)) return 0;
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

    // 只有先模糊再将原图覆盖到模糊结果上的滤镜才适用 GPU 两次模糊绘制。
    static double glowSigma(SvgNode filter) {
        if (filter == null || filter.children().size() != 2) return 0;
        SvgNode blur = filter.children().getFirst(), merge = filter.children().getLast();
        if (!"fegaussianblur".equals(blur.tag()) || blur.attribute("in") != null
                || !"femerge".equals(merge.tag()) || merge.children().size() != 2
                || SvgFilter.hasSubregion(blur) || SvgFilter.hasSubregion(merge)
                || blur.attribute("result") == null
                || !blur.attribute("result").equals(merge.children().getFirst().attribute("in"))
                || !"SourceGraphic".equals(merge.children().getLast().attribute("in"))) return 0;
        double[] sigma = SvgNumbers.list(blur.attribute("stdDeviation"));
        return sigma.length == 1 ? sigma[0] : 0;
    }

    private boolean buildBatches(List<SvgSubtree.Batch> batches, int width, int height) {
        double sampling = 1.5;
        // 限制单帧局部重绘总像素，防止大面积重绘退化为比软件渲染更重的纹理上传。
        int maxRepaintPixels = Math.max(65536, (width * height) / 2);
        int repaintPixels = 0;
        for (var batch : batches) {
            Tile tile = batchTile(batch, width, height, sampling);
            if (tile == null) return false;

            var special = batch.special();
            Tile mask = null;
            double sigma = 0;
            if (special != null) {
                if (special.clipShape() != null) {
                    mask = Tile.of(special.clipShape().getBounds2D(), batch.transform().parent.maxScale, 1);
                    if (mask == null) return false;
                }

                double blur = glowSigma(special.filter());
                if (blur > 0 && SvgFilter.usesObjectBoxForPrimitives(special.filter())) {
                    // 着色器共用一个模糊核。两轴标准差不同时由图层光栅化处理，变换仍在 GPU 合成。
                    Rectangle2D bounds = special.shape().getBounds2D();
                    blur = bounds.getWidth() == bounds.getHeight() ? blur * bounds.getWidth() : 0;
                }
                blur *= tile.scale;
                if (blur >= 0.5 && blur <= 12.0) sigma = blur;
            }

            Layer layer = new Layer(batch, tile, mask, sigma);
            int area = tile.width * tile.height;
            // 辉光中间纹理为半精度浮点，每像素按两份 RGBA8 计入显存预算。
            pixels += area * ((sigma > 0 ? 4 : 1) + (layer.dash == null ? 0 : 1));
            if (mask != null) pixels += mask.width * mask.height;

            if (layer.repaint()) {
                repaintPixels += area;
                if (repaintPixels > maxRepaintPixels) return false;
            }

            layers.add(layer);
            // 超出总预算时只缩小已超采样的旋转层，后续图层沿用同一倍率。
            while (pixels > MAX_PIXELS) {
                if (sampling <= 1) return false;
                sampling -= .25;
                if (!reduceSampling(sampling)) return false;
            }
        }
        return true;
    }

    private boolean reduceSampling(double sampling) {
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            var batch = layer.batch;
            // 只有普通静态瓦片会超过变换链的最大倍率。滤镜、蒙版和动态虚线不重新编译。
            if (batch.bounds() == null || batch.special() != null || layer.tile.scale <= batch.transform().maxScale) continue;
            Tile tile = Tile.of(batch.bounds(), batch.transform().maxScale * sampling, TILE_PADDING);
            if (tile == null) return false;
            pixels += tile.width * tile.height - layer.tile.width * layer.tile.height;
            layers.set(i, new Layer(batch, tile, null, 0));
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

        if (batch.special() != null) {
            return Tile.of(box, targetScale, TILE_PADDING);
        }
        double scale = targetScale;
        // 小型旋转部件只栅格化一次，提高采样率可减轻斜边和细线旋转模糊。
        if (!batch.geometryRepaint() && batch.transform().rotates && side * scale <= MAX_TILE_SIZE / 2.0) {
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
        private final AffineTransform localScratch = new AffineTransform();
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
            var batch = layer.batch;
            opacity = batch.opacityAt(time);
            if (batch.bounds() == null) {
                hasTransform = false;
                return;
            }

            if (layer.mask == null) {
                batch.transform().eval(time, cache, valid, transform);
                transform.concatenate(layer.tile.local);
            } else {
                // 裁剪蒙版固定在父组坐标系，源纹理 UV 通过子图形自身局部变换的逆矩阵映射。
                batch.transform().parent.eval(time, cache, valid, transform);
                transform.concatenate(layer.mask.local);
                uv = layer.computeMaskUv(time, localScratch);
                if (uv == null) {
                    hasTransform = true;
                    opacity = 0;
                    return;
                }
            }
            hasTransform = true;
            strokeValue = layer.strokeValueAt(time);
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

    public void forEachUpdate(boolean initial, long previous, long time, BiConsumer<Integer, Layer> update) {
        SvgRenderer.rasterPass(() -> {
            for (int i = 0; i < layers.size(); i++) {
                Layer layer = layers.get(i);
                if (initial || layer.changed(previous, time)) update.accept(i, layer);
            }
            return null;
        });
    }

    public final class Layer {
        private final SvgSubtree.Batch batch;
        private final Tile tile;
        private final Tile mask;
        private final double sigma;
        private final boolean linearBlur;
        private final boolean linearMerge;
        private final boolean repaint;
        private final SvgDashPath dash;
        private final Color strokeColor;
        private final double maxWidth;
        private final float baseStrokeWidth;
        private final float baseDashOffset;

        private Layer(SvgSubtree.Batch batch, Tile tile, Tile mask, double sigma) {
            this.batch = batch;
            this.tile = tile;
            this.mask = mask;
            this.sigma = sigma;
            var special = batch.special();
            if (sigma > 0 && special != null && !singleColor(special)) {
                var filter = special.filter();
                SvgStyle parent = SvgStyle.definition(filter, document.rules());
                linearBlur = SvgFilter.usesLinearRgb(SvgStyle.of(parent, filter.children().getFirst(), document.rules(), Map.of()));
                linearMerge = SvgFilter.usesLinearRgb(SvgStyle.of(parent, filter.children().getLast(), document.rules(), Map.of()));
            } else {
                linearBlur = linearMerge = false;
            }
            if (special == null) {
                repaint = batch.geometryRepaint();
                dash = null;
                strokeColor = null;
                maxWidth = 0;
                baseStrokeWidth = 1;
                baseDashOffset = 0;
                return;
            }

            var paint = special.style();
            var css = special.css();
            double diagonal = viewport.diagonal();
            baseStrokeWidth = viewport.strokeWidth(paint);
            baseDashOffset = (float) viewport.strokeDashOffset(paint, special.pathScale());
            boolean animatedPaint = css != null && css.changesPaint();
            boolean strokeOnly = animatedPaint && mask == null && "none".equals(paint.get("fill"))
                    && !"none".equals(paint.get("stroke", "none"));
            maxWidth = strokeOnly ? Math.max(baseStrokeWidth, css.maxStrokeWidth(diagonal)) : 0;
            // 细的纯色描边使用四档覆盖率采样。较宽的描边、半透明描边和复杂着色仍由软件绘制。
            strokeColor = strokeOnly && special.filter() == null && css.onlyPaintChange("stroke-width")
                    && maxWidth > 0 && maxWidth * tile.scale <= 4
                    && SvgPaint.of(document.root(), paint, paint.get("stroke"), special.shape().getBounds2D(),
                            viewport.width(), viewport.height()) instanceof Color c
                    && c.getAlpha() == 255
                    ? c : null;
            dash = strokeOnly && sigma > 0 && css.onlyPaintChange("stroke-dashoffset")
                    ? SvgDashPath.compile(special.shape(),
                            SvgRenderer.strokeOf(paint, special.pathScale(), special.shape(), viewport),
                            special.pathScale(), tile.toPixels()) : null;
            repaint = animatedPaint && strokeColor == null && dash == null;
        }

        public Clip clip() { return batch.clip(); }

        /** 是否适合打入静态纹理图集（带透明边距、非重绘且不使用专用着色器）。 */
        boolean atlasEligible() {
            return !repaint && sigma == 0 && mask == null && strokeColor == null && dash == null
                    && batch.bounds() != null;
        }

        private boolean changed(long previous, long time) {
            if (!repaint || previous == time) return false;
            if (batch.special() != null) return true;
            for (SvgAnimation.Track track : batch.geometry()) {
                if (Double.compare(track.value(previous), track.value(time)) != 0) return true;
            }
            return false;
        }

        public boolean repaint() { return repaint; }
        public SvgDashPath dash() { return dash; }
        public Color strokeColor() { return strokeColor; }
        // 纯色图层仅有覆盖率变化，模糊和合成都不需要进行颜色空间转换。
        private static boolean singleColor(SvgSubtree.Special special) {
            String fill = special.style().get("fill", "black");
            String stroke = special.style().get("stroke", "none");
            return ("none".equalsIgnoreCase(fill) || "none".equalsIgnoreCase(stroke))
                    && SvgPaint.innerId(fill) == null && SvgPaint.innerId(stroke) == null
                    && (special.css() == null || !special.css().changesPaint()
                    || special.css().onlyPaintChange("stroke-dashoffset"));
        }

        public double sigma() { return sigma; }
        public boolean linearBlur() { return linearBlur; }
        public boolean linearMerge() { return linearMerge; }
        public int width() { return mask == null ? tile.width : mask.width; }
        public int height() { return mask == null ? tile.height : mask.height; }

        public BufferedImage mask() {
            return mask == null ? null : mask.draw(g -> {
                g.setColor(Color.WHITE);
                g.fill(batch.special().clipShape());
            });
        }

        /** 生成供 GPU 使用的纹理。描边动画只需上传固定的覆盖率或颜色分布。 */
        public BufferedImage texture(long time) {
            if (strokeColor != null) return coverage();
            if (dash == null) return raster(time);

            var special = batch.special();
            return tile.draw(g -> {
                var color = SvgPaint.of(document.root(), special.style(), special.style().get("stroke"),
                        special.shape().getBounds2D(), viewport.width(), viewport.height());
                if (color == null) return;
                g.setPaint(color);
                g.setComposite(AlphaComposite.Src.derive(special.style().opacity("stroke-opacity", 1)));
                g.fill(new Rectangle2D.Double(tile.x / tile.scale, tile.y / tile.scale,
                        tile.width / tile.scale, tile.height / tile.scale));
            });
        }

        // RGBA 四个通道分别存储最大线宽的四分之一、二分之一、四分之三和全宽时的覆盖率。
        private BufferedImage coverage() {
            var special = batch.special();
            var packed = new BufferedImage(tile.width, tile.height, BufferedImage.TYPE_INT_ARGB);
            int[] data = ((DataBufferInt) packed.getRaster().getDataBuffer()).getData();
            SvgStyle sample = special.style().copy();
            for (int i = 0; i < 4; i++) {
                sample.setSample("stroke-width", Double.toString(maxWidth * (i + 1) / 4));
                var image = tile.draw(g -> SvgRenderer.paintShape(g, document, sample,
                        special.shape(), 1, special.pathScale(), viewport, 0L));
                int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
                int shift = ((2 - i) & 3) * 8;
                for (int j = 0; j < pixels.length; j++) data[j] |= (pixels[j] >>> 24) << shift;
            }
            return packed;
        }

        public BufferedImage raster(long time) {
            var special = batch.special();
            if (special == null) {
                return tile.draw(g -> SvgRenderer.drawBatch(g, document, batch, viewport,
                        tile.width, tile.height, time));
            }

            boolean animated = special.css() != null && special.css().changesPaint();
            SvgStyle sampled = animated ? special.style().copy() : special.style();
            if (animated) special.css().apply(sampled, time, null, viewport.diagonal());

            BufferedImage image = tile.draw(g -> SvgRenderer.paintShape(g, document, sampled,
                    special.shape(), 1, special.pathScale(), viewport, time));
            if (special.filter() == null || sigma > 0) return image;
            // 传入原始图形边界与瓦片对应的用户坐标矩形，避免对滤镜区域二次缩放或二次裁剪。
            Rectangle2D bufferRect = new Rectangle2D.Double(tile.x / tile.scale, tile.y / tile.scale,
                    tile.width / tile.scale, tile.height / tile.scale);
            return SvgFilter.apply(special.filter(), image, special.shape().getBounds2D(), viewport.bounds(),
                    bufferRect, (float) tile.scale, (float) tile.scale, document.rules());
        }

        private float strokeValueAt(long time) {
            var special = batch.special();
            if (special == null || special.css() == null) return 0;

            if (dash != null) {
                return (float) special.css().numberAt("stroke-dashoffset", time, baseDashOffset,
                        viewport.diagonal() / special.pathScale());
            }

            if (strokeColor != null) {
                double width = special.css().numberAt("stroke-width", time, baseStrokeWidth, viewport.diagonal());
                return (float) (4.0 * Math.max(0.0, width) / maxWidth);
            }
            return 0;
        }

        private AffineTransform computeMaskUv(long time, AffineTransform scratch) {
            batch.transform().localAt(time, scratch);

            AffineTransform uv = AffineTransform.getScaleInstance(1.0 / tile.width, 1.0 / tile.height);
            uv.translate(-tile.x, -tile.y);
            uv.scale(tile.scale, tile.scale);

            try {
                if (!scratch.isIdentity()) uv.concatenate(scratch.createInverse());
            } catch (NoninvertibleTransformException e) {
                return null;
            }

            uv.concatenate(mask.local);
            return uv;
        }

        public Placement at(long time) {
            if (batch.bounds() == null) {
                return new Placement(new AffineTransform(), batch.opacityAt(time), null, 0);
            }

            AffineTransform world;
            AffineTransform uv = null;
            float opacity = batch.opacityAt(time);
            if (mask == null) {
                world = batch.transform().world(time);
                world.concatenate(tile.local);
            } else {
                world = batch.transform().parent.world(time);
                world.concatenate(mask.local);
                uv = computeMaskUv(time, new AffineTransform());
                if (uv == null) return new Placement(world, 0, null, 0);
            }
            return new Placement(world, opacity, uv, strokeValueAt(time));
        }
    }
}
