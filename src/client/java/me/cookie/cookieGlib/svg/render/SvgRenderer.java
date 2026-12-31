package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.shape.SvgPathData;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.LinearRgb;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import me.cookie.cookieGlib.svg.style.SvgTransform.Origin;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class SvgRenderer {

    static final Set<String> SKIP = Set.of(
            "defs", "style", "title", "desc", "metadata", "clippath", "mask", "filter",
            "lineargradient", "radialgradient", "pattern", "marker", "symbol", "script", "foreignobject"
    );

    static final Set<String> CONTAINERS = Set.of("g", "a", "switch", "svg", "symbol", "marker");
    private static final float MAX_BOX = 8192.0f;
    static final int MAX_NESTING = 40;
    private static final int MAX_IMAGE_SIDE = 1024;
    private static final int MAX_RASTER_SIDE = 1024;
    private static final long MAX_IMAGE_PIXELS = 1048576L;
    private static final long MAX_DECODED_PIXELS = 4 * MAX_IMAGE_PIXELS;
    // 只计同时存活的嵌套离屏缓冲，同级图层合成后立即归还预算。
    private static final long MAX_LIVE_LAYER_PIXELS = 12 * MAX_IMAGE_PIXELS;
    private static final int MAX_USE_EXPANSIONS = 4096;
    private static final int MAX_MASK_APPLICATIONS = 64;
    private static final int MAX_PATTERNS = 32;
    private static final int MAX_PATTERN_EDGE = 256;
    private static final int MAX_DASH_STEPS_PER_STROKE = 8192;
    private static final int MAX_DASH_STEPS_PER_FRAME = 65536;
    // 单帧路径段绘制预算，防止 <use>/<pattern>/<clipPath> 反复展开大型复杂路径耗尽光栅线程。
    private static final int MAX_PATH_SEGMENTS_PER_FRAME = 32768;

    private record ResourceKey(SvgNode node, double viewportWidth, double viewportHeight) {}
    private record PatternKey(SvgNode node, double viewportWidth, double viewportHeight,
                              double x, double y, double width, double height, PatternAxis u, PatternAxis v) {}
    private record PatternTile(Paint paint, boolean dynamic) {}

    private static final ThreadLocal<int[]> DASH_STEPS = new ThreadLocal<>();
    private static final ThreadLocal<FrameResources> RESOURCES = ThreadLocal.withInitial(FrameResources::new);
    private static final ThreadLocal<int[]> MASK_APPLIES = ThreadLocal.withInitial(() -> new int[1]);
    private static final ThreadLocal<int[]> PATH_SEGMENTS = ThreadLocal.withInitial(() -> new int[1]);

    private static final ThreadLocal<Boolean> SKIP_ANIMATION = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<int[]> DEVICE = ThreadLocal.withInitial(() -> new int[]{1024, 1024});

    private SvgRenderer() {
    }

    public record RasterSize(int width, int height) {
    }

    /**
     * 将界面尺寸换算成物理像素，超过栅格上限时两轴等比缩小。
     */
    public static RasterSize rasterSize(int width, int height, double guiScale, double displayScale) {
        double scale = Math.min(guiScale * displayScale, (double) MAX_RASTER_SIDE / Math.max(width, height));
        return new RasterSize(Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)));
    }

    /** 判断已烘焙的静态纹理是否可供同比例较小视口直接复用（不放大、不拉伸变形）。 */
    public static boolean canReuseStaticRaster(int targetW, int targetH, int logicalW, int logicalH,
                                               int cachedW, int cachedH) {
        if (cachedW < targetW || cachedH < targetH || logicalW < 1 || logicalH < 1 || cachedW < 1 || cachedH < 1) {
            return false;
        }
        double logicalRatio = (double) logicalW / logicalH;
        double cachedRatio = (double) cachedW / cachedH;
        return Math.abs(cachedRatio - logicalRatio) <= 0.02 * logicalRatio;
    }

    /**
     * 在指定视口渲染 SVG 首帧，输出 ARGB 图像。每边最多 1024 像素。
     */
    public static BufferedImage render(SvgParser.Document document, int width, int height) {
        return render(document, width, height, 0L, false, false);
    }

    /**
     * @param timeMs        动画时间，单位为毫秒
     * @param cropWidth     按宽度等比缩放并从顶部裁剪，忽略根元素的 preserveAspectRatio
     * @param skipAnimation 使用静态属性，跳过动画
     */
    public static BufferedImage render(SvgParser.Document document, int width, int height, long timeMs, boolean cropWidth, boolean skipAnimation) {
        return render(document, canvas(width, height), timeMs, cropWidth, skipAnimation, null);
    }

    private static BufferedImage canvas(int width, int height) {
        RasterSize size = rasterSize(Math.max(1, width), Math.max(1, height), 1, 1);
        return new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
    }

    /**
     * 按文档和物理尺寸隔离软件动画缓存。同一播放实例的帧依次生成。
     */
    public static final class Playback {
        private final SvgParser.Document document;
        private final BufferedImage canvas;
        private final Map<SvgNode, Layer> layers = new IdentityHashMap<>();
        private final boolean enabled;
        private final boolean dynamicMasks;
        private int pixels;
        private boolean recorded;

        public Playback(SvgParser.Document document, int width, int height) {
            this.document = document;
            canvas = canvas(width, height);
            // 外部裁剪的几何变化会改变图层的尺寸和位置，不能复用首帧缓冲区。
            enabled = document.animations().isEmpty() && document.root().index().values().stream()
                    .filter(n -> "pattern".equals(n.tag())).count() <= MAX_PATTERNS
                    && document.root().index().values().stream()
                    .noneMatch(n -> "clippath".equals(n.tag()) && !fixed(n));
            dynamicMasks = document.root().index().values().stream()
                    .anyMatch(node -> "mask".equals(node.tag()) && !fixed(node));
        }

        /**
         * 返回独占的临时画布。调用方必须在下一帧开始前完成像素读取或上传。
         */
        public BufferedImage frame(long timeMs) {
            BufferedImage result = render(document, canvas, timeMs, false, false, enabled ? this : null);
            recorded = true;
            return result;
        }

        public int cachedPixels() {
            return pixels + canvas.getWidth() * canvas.getHeight();
        }

        private static boolean fixed(SvgNode node) {
            if ("use".equals(node.tag()) || "textpath".equals(node.tag()) || node.hasAnimation()) return false;
            for (SvgNode child : node.children()) {
                if (!fixed(child)) return false;
            }
            return true;
        }

        private void remember(SvgNode node, BufferedImage image, Budget before) {
            // 蒙版定义在目标子树之外。祖先图层也可能间接使用动画蒙版。
            if (dynamicMasks && before.masks() != MASK_APPLIES.get()[0]) return;
            int size = image.getWidth() * image.getHeight();
            if (layers.size() >= 16 || pixels + size > Math.min(2 * canvas.getWidth() * canvas.getHeight(), MAX_IMAGE_PIXELS)
                    || !fixed(node)) return;
            layers.put(node, new Layer(image, before, Budget.current()));
            pixels += size;
        }

        // 命中缓存后恢复整层消耗的资源，后续元素与直接重绘使用相同的剩余额度。
        private record Budget(int uses, int instanceNodes, long instancePixels, int markerNodes, long markerPixels,
                              int masks, int dashes, int pathSegments,
                              SvgTextLayout.Budget.State text, long clipPixels,
                              int filterPrimitives, long filterPixelOps) {
            static Budget current() {
                SvgFilter.Budget filter = SvgFilter.currentBudget();
                FrameResources frame = RESOURCES.get();
                return new Budget(frame.uses, frame.instanceNodes, frame.instancePixels, frame.markerNodes, frame.markerPixels,
                        MASK_APPLIES.get()[0], DASH_STEPS.get()[0], PATH_SEGMENTS.get()[0], frame.textBudget.state(), frame.clipPixels,
                        filter == null ? 0 : filter.primitives(),
                        filter == null ? 0L : filter.pixelOps());
            }

            void restore() {
                FrameResources frame = RESOURCES.get();
                frame.uses = uses;
                frame.instanceNodes = instanceNodes;
                frame.instancePixels = instancePixels;
                frame.markerNodes = markerNodes;
                frame.markerPixels = markerPixels;
                MASK_APPLIES.get()[0] = masks;
                DASH_STEPS.get()[0] = dashes;
                PATH_SEGMENTS.get()[0] = pathSegments;
                frame.textBudget.restore(text);
                frame.clipPixels = clipPixels;
                SvgFilter.Budget filter = SvgFilter.currentBudget();
                if (filter != null) filter.restore(filterPrimitives, filterPixelOps);
            }
        }

        private record Layer(BufferedImage image, Budget before, Budget after) {
        }
    }

    private static BufferedImage render(SvgParser.Document document, BufferedImage image, long timeMs,
                                        boolean cropWidth, boolean skipAnimation, Playback playback) {
        SKIP_ANIMATION.set(skipAnimation);
        if (!skipAnimation && document.animated()) RESOURCES.get().stops = new SvgPaint.StopSampler(timeMs, document.animations());
        MASK_APPLIES.get()[0] = 0;
        PATH_SEGMENTS.get()[0] = 0;

        int safeWidth = image.getWidth();
        int safeHeight = image.getHeight();

        DEVICE.get()[0] = safeWidth;
        DEVICE.get()[1] = safeHeight;
        Graphics2D g = image.createGraphics();
        DASH_STEPS.set(new int[1]);
        SvgFilter.beginFrame();
        SvgPathData.beginFrame();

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

            Viewport viewport = new Viewport(box.width(), box.height(), (float) Math.min(base.getScaleX(), base.getScaleY()));
            boolean rootAnimated = hasSmilAnimation(root);
            SvgStyle style = SvgStyle.sampled(SvgStyle.root(), root, document.rules(), timeMs,
                    rootAnimated ? viewport::lengthBasis : null);
            if (!style.displayed()) return image;

            g.clipRect(0, 0, safeWidth, safeHeight);
            AffineTransform transform = localTransform(document, root, style, timeMs, viewport);
            if (transform != null) g.transform(transform);

            g.transform(base);
            if ((root.viewBox() == null && clipsViewport(style)) || cropWidth) {
                g.clip(new Rectangle2D.Double(box.x(), box.y(), box.width(), box.height()));
            }

            // 根 <svg> 自身声明的 opacity、clip-path、mask 与 filter 与容器节点统一走合成效果路径。
            drawEffected(g, document, root, style, timeMs, 0, viewport, null, rootAnimated ? null : playback, true, 1);
        } finally {
            SvgFilter.endFrame();
            SvgPathData.endFrame();
            SKIP_ANIMATION.remove();
            DEVICE.remove();
            DASH_STEPS.remove();
            RESOURCES.remove();
            g.dispose();
        }
        return image;
    }

    // 编译和重绘各自共享一次路径采样缓存与资源预算，嵌套绘制不能重置外层的计数。
    static <T> T rasterPass(Supplier<T> paint) {
        if (DASH_STEPS.get() != null) return paint.get();

        MASK_APPLIES.get()[0] = 0;
        PATH_SEGMENTS.get()[0] = 0;
        DASH_STEPS.set(new int[1]);
        SvgFilter.beginFrame();
        SvgPathData.beginFrame();

        try {
            return paint.get();
        } finally {
            SvgFilter.endFrame();
            SvgPathData.endFrame();
            SKIP_ANIMATION.remove();
            DEVICE.remove();
            DASH_STEPS.remove();
            RESOURCES.remove();
        }
    }

    // 在进入引用前一次性扣除节点预算。大实例超限后，小实例和普通兄弟节点仍可绘制。
    static boolean beginUse(SvgNode target, Set<SvgNode> active) {
        FrameResources resources = RESOURCES.get();
        if (resources.uses >= MAX_USE_EXPANSIONS || resources.instancePixels <= 0
                || resources.instanceNodes + target.subtreeNodes() > SvgParser.MAX_INSTANCE_NODES
                || !active.add(target)) return false;
        resources.uses++;
        resources.instanceNodes += target.subtreeNodes();
        return true;
    }

    static boolean allowPathSegments(int segments) {
        if (segments <= 0) return true;
        int[] used = PATH_SEGMENTS.get();
        if (used[0] + segments > MAX_PATH_SEGMENTS_PER_FRAME) return false;
        used[0] += segments;
        return true;
    }

    static void drawBatch(Graphics2D g, SvgParser.Document document, SvgSubtree.Batch batch,
                          Viewport viewport, int width, int height, long time) {
        rasterPass(() -> {
            DEVICE.get()[0] = width;
            DEVICE.get()[1] = height;
            SKIP_ANIMATION.set(!batch.geometryRepaint());

            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            if (batch.bounds() == null) g.transform(batch.transform().world(0));

            for (SvgSubtree.Item item : batch.items()) {
                AffineTransform saved = null;
                if (item.offset() != null) {
                    saved = g.getTransform();
                    g.transform(item.offset());
                }
                for (SvgNode node : item.nodes()) {
                    draw(g, document, node, item.parent(), time, item.depth(), viewport, null);
                }
                if (saved != null) g.setTransform(saved);
            }
            return null;
        });
    }

    public static double[] intrinsicBox(SvgParser.Document document) {
        SvgNode root = document.root();
        SvgViewBox box = root.viewBox();

        var size = SvgViewBox.intrinsicSize(root);
        double w = size.width(), h = size.height();

        if (box != null && box.width() > 0 && box.height() > 0) {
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

    record Viewport(double width, double height, float scale) {
        Viewport definition(SvgNode resource) {
            SvgViewBox box = SvgViewBox.definition(resource, width, height);
            return box.width() == width && box.height() == height ? this : new Viewport(box.width(), box.height(), scale);
        }

        Rectangle2D bounds() {
            return new Rectangle2D.Double(0, 0, width, height);
        }

        double diagonal() {
            return Math.hypot(width, height) / Math.sqrt(2.0);
        }

        double lengthBasis(String key) {
            return switch (key) {
                case "x", "x1", "x2", "cx", "dx", "rx", "width", "textLength" -> width;
                case "y", "y1", "y2", "cy", "dy", "ry", "height" -> height;
                case "r", "stroke-width", "stroke-dashoffset", "letter-spacing" -> diagonal();
                case "opacity", "fill-opacity", "stroke-opacity" -> 1;
                default -> Double.NaN;
            };
        }

        float strokeWidth(SvgStyle style) {
            return (float) style.length(style.get("stroke-width"), diagonal(), 1.0);
        }

        // 将视口百分比换算到作者指定的路径单位，绘制时再统一乘回实际路径比例。
        double strokeDashOffset(SvgStyle style, double pathScale) {
            return style.length(style.get("stroke-dashoffset"), diagonal() / pathScale, 0.0);
        }

        float length(SvgNode node, String key, double fallback) {
            return length(node, null, key, fallback);
        }

        float length(SvgNode node, SvgStyle style, String key, double fallback) {
            if (style == null) return (float) SvgNumbers.length(node.attribute(key), lengthBasis(key), fallback);
            return (float) style.length(style.get(key, node.attribute(key)), lengthBasis(key), fallback);
        }
    }

    public static Rectangle2D measure(SvgParser.Document document) {
        Rectangle2D[] accumulator = new Rectangle2D[]{null};
        AffineTransform identity = new AffineTransform();
        SvgViewBox box = document.root().viewBox();
        Viewport viewport = box == null ? new Viewport(128, 128, 1) : new Viewport(box.width(), box.height(), 1);
        SvgStyle rootStyle = SvgStyle.of(SvgStyle.root(), document.root(), document.rules(), Map.of());
        for (SvgNode child : document.root().children()) {
            measureNode(document, child, rootStyle, identity, accumulator, 0, viewport);
        }
        return accumulator[0];
    }

    private static void measureNode(SvgParser.Document document, SvgNode node, SvgStyle parentStyle, AffineTransform parent,
                                    Rectangle2D[] accumulator, int depth, Viewport viewport) {
        if (node == null || depth > MAX_NESTING) {
            return;
        }

        String tag = node.tag();
        if (SKIP.contains(tag)) {
            return;
        }

        SvgStyle style = SvgStyle.of(parentStyle, node, parentStyle.rules(), Map.of());
        if (!style.displayed() || !passesConditions(node)) return;
        AffineTransform current = parent;
        AffineTransform local = staticTransform(document, node, style, viewport);
        if (local != null) {
            current = new AffineTransform(parent);
            current.concatenate(local);
        }

        Shape shape = shapeOf(node, viewport, style);
        if (shape != null) {
            Rectangle2D bounds = current.createTransformedShape(shape).getBounds2D();
            if (accumulator[0] == null) {
                accumulator[0] = bounds;
            } else {
                accumulator[0].add(bounds);
            }
            return;
        }

        if (!CONTAINERS.contains(tag)) return;
        List<SvgNode> children = "switch".equals(tag) ? switchChildren(node) : node.children();
        for (SvgNode child : children) {
            measureNode(document, child, style, current, accumulator, depth + 1, viewport);
        }
    }

    static boolean hasSmilAnimation(SvgNode node) {
        return SvgAnimation.animated(node) && !SKIP_ANIMATION.get();
    }

    static SvgStyle sample(SvgParser.Document document, SvgStyle parent, SvgNode node,
                                   long timeMs, Viewport viewport) {
        return SvgStyle.sampled(parent, node, document.rules(), timeMs, hasSmilAnimation(node) ? viewport::lengthBasis : null);
    }

    static AffineTransform localTransform(SvgParser.Document document, SvgNode node, SvgStyle style,
                                          long timeMs, Viewport viewport) {
        boolean animated = applyCssProperties(document, style, timeMs, viewport);
        AffineTransform local = !animated && style.get("transform") == null ? null
                : transform(document, node, style, timeMs, referenceBox(document, node, style, viewport, timeMs), animated);
        return positioned(node, style, viewport, timeMs, local);
    }

    private static AffineTransform positioned(SvgNode node, SvgStyle style, Viewport viewport, long timeMs,
                                              AffineTransform local) {
        // use 的平移属于实例坐标系，裁剪、蒙版和滤镜共享它。不能修改节点缓存的变换。
        if ("use".equals(node.tag())) {
            float x = viewport.length(node, style, "x", 0), y = viewport.length(node, style, "y", 0);
            if (x != 0 || y != 0) {
                local = local == null ? new AffineTransform() : new AffineTransform(local);
                local.translate(x, y);
            }
        }
        if (node.motion() == null || SKIP_ANIMATION.get()) return local;
        AffineTransform motion = new AffineTransform();
        node.motion().apply(motion, timeMs, style);
        if (local != null) motion.concatenate(local);
        return motion;
    }

    static AffineTransform staticTransform(SvgParser.Document document, SvgNode node, SvgStyle style, Viewport viewport) {
        if (style.get("transform") == null) return null;
        return transform(document, node, style, 0, referenceBox(document, node, style, viewport, 0), false);
    }

    private static AffineTransform transform(SvgParser.Document document, SvgNode node, SvgStyle style,
                                             long timeMs, Rectangle2D box, boolean animated) {
        AffineTransform local = style.readTransform(node, box.getWidth(), box.getHeight());
        if (animated) {
            for (String shorthand : style.animationList()) {
                var animation = document.animations().get(shorthand);
                if (animation != null) local = animation.transform(style, timeMs, local, box.getWidth(), box.getHeight());
            }
        }
        if (local == null || style.get("transform-origin") == null && box.getX() == 0 && box.getY() == 0) return local;
        return Origin.of(style, box).apply(local);
    }

    static boolean usesObjectBox(SvgStyle style) {
        return switch (style.get("transform-box", "view-box").trim().toLowerCase(Locale.ROOT)) {
            case "fill-box", "content-box", "stroke-box", "border-box" -> true;
            default -> false;
        };
    }

    static Rectangle2D referenceBox(SvgParser.Document document, SvgNode node, SvgStyle style,
                                            Viewport viewport, long timeMs) {
        Rectangle2D bounds = document != null && usesObjectBox(style)
                ? objectBounds(document, node, style, viewport, timeMs, 0, new int[]{SvgParser.MAX_NODES}) : null;
        return referenceBox(style, viewport, bounds);
    }

    private static Rectangle2D referenceBox(SvgStyle style, Viewport viewport, Rectangle2D box) {
        return referenceBox(style, viewport, box, style.get("transform-box", "view-box").trim());
    }

    private static Rectangle2D referenceBox(SvgStyle style, Viewport viewport, Rectangle2D box, String reference) {
        if (box == null) return viewport.bounds();
        if (("stroke-box".equalsIgnoreCase(reference) || "border-box".equalsIgnoreCase(reference))
                && !"none".equalsIgnoreCase(style.get("stroke", "none"))) {
            double pad = Math.max(0, viewport.strokeWidth(style)) / 2;
            box = new Rectangle2D.Double(box.getX() - pad, box.getY() - pad,
                    box.getWidth() + 2 * pad, box.getHeight() + 2 * pad);
        }
        return box;
    }

    static boolean applyCssProperties(SvgParser.Document document, SvgStyle style, long timeMs, Viewport viewport) {
        if (SKIP_ANIMATION.get() || style.animationList().isEmpty()) return false;
        boolean transform = false;
        for (String shorthand : style.animationList()) {
            var animation = document.animations().get(shorthand);
            if (animation == null) continue;
            animation.applyProperties(style, timeMs, viewport.width, viewport.height);
            transform |= animation.changesTransform();
        }
        return transform;
    }

    private static void draw(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle parentStyle,
                             long timeMs, int depth, Viewport viewport, Playback playback) {
        if (node == null || depth > MAX_NESTING) {
            return;
        }

        String tag = node.tag();
        if (SKIP.contains(tag) || SvgAnimation.isAnimation(tag)) {
            return;
        }
        drawElement(g, document, node, parentStyle, timeMs, depth, viewport, playback, null, 1);
    }

    private static void drawElement(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle parentStyle,
                                    long timeMs, int depth, Viewport viewport, Playback playback, SvgNode use,
                                    float groupOpacity) {
        FrameResources resources = RESOURCES.get();
        if (resources.context != null && --resources.markerNodes < 0) return;
        // 即使延迟开始的动画在当前帧没有覆盖值，其整个子树也可能在下一帧改变。
        boolean animated = hasSmilAnimation(node);
        if (animated) playback = null;

        SvgStyle style = SvgStyle.sampled(parentStyle, node, document.rules(), timeMs,
                animated ? viewport::lengthBasis : null);

        if (!style.displayed() || !passesConditions(node)) {
            return;
        }

        AffineTransform savedTransform = g.getTransform();
        Composite savedComposite = g.getComposite();
        AffineTransform local = localTransform(document, node, style, timeMs, viewport);

        if (local != null) {
            g.transform(local);
        }

        if (establishesViewport(node)) {
            InstanceViewport instance = instanceViewport(node, style, use, parentStyle, viewport);
            if (instance != null) {
                Graphics2D nested = (Graphics2D) g.create();
                try {
                    drawEffected(nested, document, node, style, timeMs, depth, instance.viewport,
                            instance, null, false, groupOpacity);
                } finally {
                    nested.dispose();
                }
            }
        } else {
            drawEffected(g, document, node, style, timeMs, depth, viewport, null, playback, false, groupOpacity);
        }

        g.setTransform(savedTransform);
        g.setComposite(savedComposite);
        if (resources.clipEdges != null) resources.clipEdges.painted();
    }

    /** 判断元素是否满足 SVG 条件处理属性（requiredExtensions / requiredFeatures / systemLanguage）。 */
    static boolean passesConditions(SvgNode node) {
        if (node == null) return false;
        // 与 Blink 的条件处理一致，只匹配两种已知命名空间，忽略已废弃的 requiredFeatures。
        String extensions = node.attribute("requiredExtensions");
        if (extensions != null) {
            for (String uri : extensions.trim().split("\\s+")) {
                if (!uri.equals("http://www.w3.org/1999/xhtml") && !uri.equals("http://www.w3.org/1998/Math/MathML")) return false;
            }
        }
        String languages = node.attribute("systemLanguage");
        return languages == null || matchesSystemLanguage(languages);
    }

    private static boolean matchesSystemLanguage(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;
        // 与 Blink 中的语言列表匹配方向一致，以客户端语言作为完整子标签前缀。
        String accepted = Locale.getDefault().toLanguageTag();
        int length = accepted.length();
        for (String part : trimmed.split(",")) {
            String tag = part.trim();
            if (tag.regionMatches(true, 0, accepted, 0, length)
                    && (tag.length() == length || tag.charAt(length) == '-')) return true;
        }
        return false;
    }

    /** 首个符合条件的 SVG 元素决定分支，即使它本身不可见或只含元数据。 */
    static SvgNode selectSwitchChild(SvgNode node) {
        for (SvgNode child : node.children()) {
            if (passesConditions(child)) return child;
        }
        return null;
    }

    static List<SvgNode> switchChildren(SvgNode node) {
        SvgNode selected = selectSwitchChild(node);
        return selected == null ? List.of() : List.of(selected);
    }

    /** visibility 可由后代覆盖，display:none 或条件处理属性不满足才会隐藏整棵子树。 */
    static boolean mayDraw(SvgNode node, SvgStyle style) {
        String tag = node.tag();
        // marker 作为引用资源绘制，定义自身的 display 不影响其内容。
        return (style.displayed() || "marker".equals(tag)) && passesConditions(node)
                && (style.visible() || CONTAINERS.contains(tag)
                || "use".equals(tag) || "text".equals(tag));
    }

    /** 统一处理节点（含根 <svg>）的 clip-path、opacity、mask 与 filter 合成效果。 */
    private static void drawEffected(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                     long timeMs, int depth, Viewport viewport, InstanceViewport instance,
                                     Playback playback, boolean rootNode, float groupOpacity) {
        if (!mayDraw(node, style)) return;
        String tag = node.tag();
        Area clip = clipShape(document, node, style, viewport, timeMs);
        if (instance != null) {
            // 嵌套视口已有有效裁剪路径时，按该路径绘制。失效的引用仍保留默认视口裁剪。
            if (clip == null && clipsViewport(style)) {
                clip = new Area(instance.clip);
                try {
                    clip.transform(instance.mapping.createInverse());
                } catch (NoninvertibleTransformException ignored) {
                    return;
                }
            }
            g.transform(instance.mapping);
        }
        if (clip != null && clip.isEmpty()) return;
        AffineTransform savedTransform = g.getTransform();
        Shape softClip = clip == null ? null : antialiasedClip(clip, savedTransform);
        if (softClip instanceof Rectangle2D rect && rect.isEmpty()) return;
        Shape savedClip = clip == null ? null : g.getClip();
        if (clip != null && softClip == null) g.clip(clip);
        Composite savedComposite = g.getComposite();
        try {
            boolean containerOrUse = CONTAINERS.contains(tag) || "use".equals(tag);
            float ownOpacity = style.opacity("opacity", 1.0f);
            float opacity = groupOpacity * ownOpacity;
            if (opacity == 0) {
                return;
            }

            String filterRef = style.get("filter");
            String maskRef = style.get("mask");
            String blend = style.blendMode();
            boolean isolate = blend != null || containerOrUse && "isolate".equals(style.get("isolation"));
            boolean hasFilter = filterRef != null && !"none".equalsIgnoreCase(filterRef.trim());
            boolean hasMask = maskRef != null && !"none".equalsIgnoreCase(maskRef.trim());
            // 子组需要读取背景颜色时，外层透明度建立的隔离边界不能合并。
            if (opacity < 1 && !isolate && softClip == null && !hasMask && !hasFilter && "g".equals(tag) && depth < MAX_NESTING
                    && node.children().size() == 1 && "g".equals(node.children().getFirst().tag())
                    && !SvgAnimation.animated(node.children().getFirst())
                    && SvgStyle.of(style, node.children().getFirst(), document.rules(), Map.of()).blendMode() == null) {
                drawElement(g, document, node.children().getFirst(), style, timeMs, depth + 1, viewport,
                        playback, null, opacity);
                return;
            }
            // 同时存在填充与描边的半透明图形必须先合成为单层再应用元素 opacity，避免重叠区域透明度翻倍并混色。
            boolean shapeOpacityLayer = !containerOrUse && opacity < 0.999f && hasFillAndStroke(tag, style, viewport);
            // 文字片段可能重叠，先合成所有片段再应用 text 的透明度。单段纯文字仍直接绘制。
            boolean textOpacityLayer = opacity < 0.999f && "text".equals(tag)
                    && node.children().stream().anyMatch(child -> child.isTextElement() || child.tail() != null);
            boolean composited = (containerOrUse && opacity < 0.999f) || shapeOpacityLayer || textOpacityLayer
                    || softClip != null || isolate;
            boolean needsLayer = hasFilter || hasMask || composited;

            if (!needsLayer) {
                paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                return;
            }

            int[] device = DEVICE.get();
            java.awt.Rectangle canvasRect = new java.awt.Rectangle(0, 0, device[0], device[1]);
            Rectangle2D canvas = canvasRect;

            AffineTransform ct = g.getTransform();
            Shape clipNow = g.getClip();
            Shape deviceClip = clipNow == null ? canvas : ct.createTransformedShape(clipNow);
            // 取整对齐到设备像素网格，避免离屏层平移与最终回贴之间出现亚像素偏移。
            Rectangle2D area = deviceClip.getBounds2D().createIntersection(canvas).getBounds().intersection(canvasRect);
            if (softClip != null) area = area.createIntersection(softClip.getBounds());
            SvgNode filter = hasFilter ? resolve(document, filterRef) : null;
            LocalFilterPlan localFilter = null;
            if (filter != null) {
                boolean axisUniform = isUniformPositiveAxisAligned(ct);
                if (axisUniform && clipNow == null && softClip == null) {
                    if (!hasMask && !"userSpaceOnUse".equals(filter.attribute("filterUnits"))) {
                        area = filterArea(document, node, style, filter, viewport, ct, area);
                    }
                } else {
                    // 存在旋转、非等比缩放、翻转、错切或裁剪路径时，在元素局部用户坐标系下执行滤镜，
                    // 既让方向性原语沿局部轴生效，也避免输入像素被最终裁剪区域提前裁掉。
                    localFilter = planLocalFilter(document, node, style, filter, viewport, ct, canvas, timeMs, depth);
                    if (localFilter == LocalFilterPlan.EMPTY) return;
                    if (localFilter == null) {
                        filter = null;
                        if (!hasMask && !composited) {
                            paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                            return;
                        }
                    }
                }
            }
            if (filter == null && !hasMask && (shapeOpacityLayer || blend != null && !containerOrUse)) {
                // 仅用于合并单个图形填充与描边的离屏层收紧到图形自身设备边界，减少大画布下的临时缓冲开销。
                area = shapeArea(node, style, viewport, ct, area);
            }

            if (area.getWidth() < 1.0 || area.getHeight() < 1.0) {
                return;
            }

            SvgFilter.Samples samples = null;
            if (filter != null) {
                // 滤镜可定义在目标子树之外。即使动画尚未开始，也不能缓存目标层或包含它的祖先层。
                if (document.animated() && !SKIP_ANIMATION.get()) {
                    samples = RESOURCES.get().filterSamples(filter, document, timeMs, viewport);
                    if (samples != null) playback = null;
                }
                int fw = localFilter != null ? localFilter.width : (int) Math.ceil(area.getWidth());
                int fh = localFilter != null ? localFilter.height : (int) Math.ceil(area.getHeight());
                float fsx = localFilter != null ? localFilter.scaleX : (float) ct.getScaleX();
                float fsy = localFilter != null ? localFilter.scaleY : (float) ct.getScaleY();
                if (!(fsx > 0) || !Float.isFinite(fsx)) fsx = viewport.scale;
                if (!(fsy > 0) || !Float.isFinite(fsy)) fsy = viewport.scale;
                // 滤镜预算耗尽后直接跳过离屏滤镜缓冲分配，避免大量滤镜节点重复开辟整屏图像。
                if (!SvgFilter.canStart(filter, fw, fh, fsx, fsy, samples)) {
                    filter = null;
                    localFilter = null;
                    if (!hasMask && !composited) {
                        paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                        return;
                    }
                    if (!hasMask && shapeOpacityLayer) {
                        area = shapeArea(node, style, viewport, ct, area);
                        if (area.getWidth() < 1.0 || area.getHeight() < 1.0) return;
                    }
                }
            }

            long areaPixels = (long) Math.ceil(area.getWidth()) * (long) Math.ceil(area.getHeight());
            if (blend != null && !SvgFilter.reserveBlend(areaPixels)) {
                blend = null;
                if (opacity == 1 && filter == null && !hasMask && softClip == null) {
                    paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                    return;
                }
            }
            var cached = playback == null ? null : playback.layers.get(node);
            BufferedImage effected;
            if (cached != null && cached.before().equals(Playback.Budget.current())) {
                cached.after().restore();
                effected = cached.image();
            } else {
                boolean record = playback != null && !playback.recorded;
                var before = record ? Playback.Budget.current() : null;
                FrameResources resources = RESOURCES.get();
                int dynamicUses = resources.dynamicUses();
                long reserved = hasMask ? 2 * areaPixels : areaPixels;
                if (localFilter != null) reserved += (long) localFilter.width * localFilter.height;
                if (resources.liveLayerPixels + reserved > MAX_LIVE_LAYER_PIXELS) return;
                if (("use".equals(tag) || resources.inReference()) && !resources.reserveReferencePixels(reserved)) return;
                resources.liveLayerPixels += reserved;
                SvgClipEdges outer = resources.clipEdges;
                resources.clipEdges = null;
                try {
                    // 透明组和效果先合成后裁剪；普通组及填充描边的重叠边缘按每次绘制计算。
                    Rectangle2D edges = softClip instanceof Rectangle2D rect && ownOpacity == 1
                            && !hasFilter && !hasMask && blend == null
                            && (containerOrUse || hasFillAndStroke(tag, style, viewport)) ? rect : null;
                    effected = renderLayer(g, document, node, style, timeMs, depth, viewport, area,
                            filter, samples, localFilter, hasMask ? maskRef : null, rootNode, edges);
                    if (resources.clipEdges != null) resources.clipEdges.composite();
                    else if (softClip != null) applyClip(effected, softClip, area);
                } finally {
                    resources.clipEdges = outer;
                    resources.liveLayerPixels -= reserved;
                }
                // 只缓存未引用动态渐变、图案或滤镜的图层。
                if (record && resources.dynamicUses() == dynamicUses) {
                    playback.remember(node, effected, before);
                }
            }
            g.setTransform(new AffineTransform());
            // 整组只混合一次，避免为透明度再复制一张同尺寸的中间纹理。
            if (blend != null) g.setComposite(SvgFilter.blendComposite(blend, opacity));
            else g.setComposite(opacity < 0.999f ? AlphaComposite.SrcOver.derive(opacity) : AlphaComposite.SrcOver);
            g.drawImage(effected, (int) Math.floor(area.getX()), (int) Math.floor(area.getY()), null);
        } finally {
            g.setTransform(savedTransform);
            g.setComposite(savedComposite);
            if (clip != null) g.setClip(savedClip);
        }
    }

    // 整像素矩形保留原生裁剪。曲线和亚像素边界用设备空间覆盖率，超出单帧预算时仍执行硬裁剪。
    private static Shape antialiasedClip(Area clip, AffineTransform world) {
        Rectangle2D rect = clip.isRectangular() ? SvgClipEdges.deviceRect(world, clip.getBounds2D(), true) : null;
        if (rect != null) {
            if (rect.isEmpty()) return rect;
            if (rect.equals(rect.getBounds())) return null;
        }
        Shape device = rect != null ? rect : world.createTransformedShape(clip);
        Rectangle2D box = device.getBounds2D();
        if (box.isEmpty()) return null;
        int[] size = DEVICE.get();
        Rectangle2D visible = box.createIntersection(new Rectangle2D.Double(0, 0, size[0], size[1]));
        if (visible.isEmpty()) return null;
        long pixels = (long) visible.getBounds().width * visible.getBounds().height;
        FrameResources resources = RESOURCES.get();
        if (pixels > resources.clipPixels || resources.liveLayerPixels + pixels > MAX_LIVE_LAYER_PIXELS) return null;
        resources.clipPixels -= pixels;
        return device;
    }

    // 裁剪轮廓已做布尔并集。反向填充外部，直接从合成层扣除覆盖率，无需再分配整张蒙版。
    private static void applyClip(BufferedImage layer, Shape clip, Rectangle2D area) {
        Path2D.Double outside = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        outside.append(area, false);
        outside.append(clip, false);
        Graphics2D g = layer.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setComposite(AlphaComposite.DstOut);
            g.translate(-area.getX(), -area.getY());
            g.fill(outside);
        } finally {
            g.dispose();
        }
    }

    private static void paintContent(Graphics2D g, SvgParser.Document document, SvgNode node, String tag,
                                     SvgStyle style, long timeMs, int depth, Viewport viewport,
                                     float elementOpacity, Playback playback, boolean rootNode) {
        if (rootNode) {
            for (SvgNode child : node.children()) {
                draw(g, document, child, style, timeMs, 0, viewport, playback);
            }
        } else {
            paintNode(g, document, node, tag, style, timeMs, depth, viewport, elementOpacity, playback);
        }
    }

    private record LocalFilterPlan(int width, int height, float scaleX, float scaleY,
                                   Rectangle2D objectBounds, Rectangle2D bufferRect) {
        // 空滤镜区没有可见输出，需与无法建立局部坐标系时的降级路径区分。
        private static final LocalFilterPlan EMPTY = new LocalFilterPlan(0, 0, 0, 0, null, null);
    }

    private static boolean isUniformPositiveAxisAligned(AffineTransform ct) {
        if (ct.getShearX() != 0.0 || ct.getShearY() != 0.0) return false;
        double sx = ct.getScaleX(), sy = ct.getScaleY();
        return sx > 0.0 && sy > 0.0 && Double.isFinite(sx) && Double.isFinite(sy)
                && Math.abs(sx - sy) <= 1.0e-5 * Math.max(sx, sy);
    }

    /** 规划元素局部用户坐标系下的滤镜离屏缓冲尺寸与采样倍率，确保不受旋转/非等比变换及最终裁剪影响。 */
    private static LocalFilterPlan planLocalFilter(SvgParser.Document document, SvgNode node, SvgStyle style,
                                                   SvgNode filter, Viewport viewport, AffineTransform ct,
                                                   Rectangle2D canvas, long timeMs, int depth) {
        double det = ct.getDeterminant();
        if (!Double.isFinite(det) || Math.abs(det) < 1.0e-12) return null;

        double sx = Math.hypot(ct.getScaleX(), ct.getShearY());
        double sy = Math.hypot(ct.getShearX(), ct.getScaleY());
        if (!(sx > 0.0 && sy > 0.0) || !Double.isFinite(sx) || !Double.isFinite(sy)) return null;

        Rectangle2D visibleLocal;
        try {
            visibleLocal = ct.createInverse().createTransformedShape(canvas).getBounds2D();
        } catch (java.awt.geom.NoninvertibleTransformException e) {
            return null;
        }
        if (!Double.isFinite(visibleLocal.getX() + visibleLocal.getY()
                + visibleLocal.getWidth() + visibleLocal.getHeight())) {
            return null;
        }

        Rectangle2D obj = objectBounds(document, node, style, viewport, timeMs, depth, new int[]{SvgParser.MAX_NODES});
        Rectangle2D expandedObj = null;
        if (obj != null && !obj.isEmpty()) {
            double pad = SvgScene.strokePad(style, viewport.diagonal());
            expandedObj = pad > 0.0
                    ? new Rectangle2D.Double(obj.getX() - pad, obj.getY() - pad,
                            obj.getWidth() + pad * 2.0, obj.getHeight() + pad * 2.0)
                    : obj;
        }

        Rectangle2D objectBox = obj != null && !obj.isEmpty() ? obj : visibleLocal;
        Rectangle2D region = SvgFilter.region(filter, objectBox, viewport.bounds());
        if (region.isEmpty() || !region.intersects(visibleLocal)) return LocalFilterPlan.EMPTY;
        if (!Double.isFinite(region.getX() + region.getY() + region.getWidth() + region.getHeight())) return null;

        // 画布外的图元结果也可被后续偏移或模糊移回。只在超出像素预算的轴上收紧缓冲区。
        Rectangle2D desired = expandedObj != null ? region.createUnion(expandedObj) : region;
        Rectangle2D scope = expandedObj != null ? visibleLocal.createUnion(expandedObj) : visibleLocal;
        Rectangle2D bounded = (Rectangle2D) desired.clone();
        if (desired.getWidth() * sx > MAX_RASTER_SIDE || desired.getHeight() * sy > MAX_RASTER_SIDE) {
            Rectangle2D visible = desired.createIntersection(scope);
            boolean trimX = desired.getWidth() * sx > MAX_RASTER_SIDE;
            boolean trimY = desired.getHeight() * sy > MAX_RASTER_SIDE;
            bounded.setRect(trimX ? visible.getX() : desired.getX(), trimY ? visible.getY() : desired.getY(),
                    trimX ? visible.getWidth() : desired.getWidth(), trimY ? visible.getHeight() : desired.getHeight());
        }
        if (bounded.getWidth() <= 0.0 || bounded.getHeight() <= 0.0) {
            return null;
        }

        double rawW = bounded.getWidth() * sx;
        double rawH = bounded.getHeight() * sy;
        if (rawW > MAX_RASTER_SIDE) sx *= MAX_RASTER_SIDE / rawW;
        if (rawH > MAX_RASTER_SIDE) sy *= MAX_RASTER_SIDE / rawH;
        if (!(sx > 0.0 && sy > 0.0) || !Double.isFinite(sx) || !Double.isFinite(sy)) return null;

        // 对轴对齐且未降采样的图层，保留变换的亚像素偏移，使滤镜结果回贴时正好对齐设备像素。
        boolean aligned = ct.getShearX() == 0 && ct.getShearY() == 0;
        double tx = aligned && rawW <= MAX_RASTER_SIDE ? Math.signum(ct.getScaleX()) * (ct.getTranslateX() % 1) : 0;
        double ty = aligned && rawH <= MAX_RASTER_SIDE ? Math.signum(ct.getScaleY()) * (ct.getTranslateY() % 1) : 0;
        double px0 = Math.floor(bounded.getMinX() * sx + tx);
        double py0 = Math.floor(bounded.getMinY() * sy + ty);
        double px1 = Math.ceil(bounded.getMaxX() * sx + tx);
        double py1 = Math.ceil(bounded.getMaxY() * sy + ty);
        // 倾斜图层回贴时会读到相邻像素。留一圈透明边，避免插值把最外侧颜色延伸到图层外。
        if (!aligned) {
            if (px1 - px0 <= MAX_RASTER_SIDE - 2) {
                px0--;
                px1++;
            }
            if (py1 - py0 <= MAX_RASTER_SIDE - 2) {
                py0--;
                py1++;
            }
        }
        int width = Math.clamp((int) (px1 - px0), 1, MAX_RASTER_SIDE);
        int height = Math.clamp((int) (py1 - py0), 1, MAX_RASTER_SIDE);
        Rectangle2D snapped = new Rectangle2D.Double((px0 - tx) / sx, (py0 - ty) / sy, width / sx, height / sy);
        return new LocalFilterPlan(width, height, (float) sx, (float) sy, objectBox, snapped);
    }

    private static void paintLayerContent(Graphics2D layer, Graphics2D source, SvgParser.Document document,
                                          SvgNode node, SvgStyle style, long time, int depth, Viewport viewport, boolean root) {
        FrameResources resources = RESOURCES.get();
        MarkerContext context = resources.context;
        try {
            // 离屏缓冲改变设备原点，引用图形的渐变与图案需同步换到该缓冲的设备空间。
            if (context != null) resources.context = context.inLayer(source, layer);
            paintContent(layer, document, node, node.tag(), style, time, depth, viewport, 1, null, root);
        } finally {
            resources.context = context;
        }
    }

    // 平铺后再旋转或斜切时，回贴的双线性插值仍在滤镜指定的工作色域中进行。
    private static final class FilterColors {
        private static final int[] TO_LINEAR = new int[256];
        private static final int[] TO_SRGB = new int[256];

        static {
            for (int i = 0; i < 256; i++) {
                TO_LINEAR[i] = (int) Math.round(255 * LinearRgb.decode(i));
                TO_SRGB[i] = LinearRgb.encode(i / 255.0);
            }
        }

        static void convert(BufferedImage layer, int[] table) {
            int[] pixels = ((DataBufferInt) layer.getRaster().getDataBuffer()).getData();
            for (int i = 0; i < pixels.length; i++) {
                int p = pixels[i];
                pixels[i] = p & 0xff000000 | table[p >>> 16 & 255] << 16
                        | table[p >>> 8 & 255] << 8 | table[p & 255];
            }
        }
    }

    private static BufferedImage renderLayer(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                             long timeMs, int depth, Viewport viewport, Rectangle2D area,
                                             SvgNode filter, SvgFilter.Samples samples, LocalFilterPlan localFilter,
                                             String maskRef, boolean rootNode, Rectangle2D edges) {
        BufferedImage layer;
        if (filter != null && localFilter != null) {
            // 在元素局部用户坐标系下绘制无裁剪源图像并执行滤镜，随后再经当前变换映射回设备像素空间。
            BufferedImage local = new BufferedImage(localFilter.width, localFilter.height, BufferedImage.TYPE_INT_ARGB);
            int[] savedDevice = DEVICE.get().clone();
            DEVICE.get()[0] = localFilter.width;
            DEVICE.get()[1] = localFilter.height;
            Graphics2D fg = local.createGraphics();
            try {
                fg.setRenderingHints(g.getRenderingHints());
                fg.scale(localFilter.scaleX, localFilter.scaleY);
                fg.translate(-localFilter.bufferRect.getX(), -localFilter.bufferRect.getY());
                paintLayerContent(fg, g, document, node, style, timeMs, depth, viewport, rootNode);
            } finally {
                fg.dispose();
                DEVICE.get()[0] = savedDevice[0];
                DEVICE.get()[1] = savedDevice[1];
            }

            AffineTransform world = g.getTransform();
            SvgFilter.Layer completed = SvgFilter.applyLayer(filter, local, localFilter.objectBounds, viewport.bounds(),
                    localFilter.bufferRect, localFilter.scaleX, localFilter.scaleY, document.rules(), samples, world);
            BufferedImage filtered = completed.image();
            boolean shifted = completed.dx() != 0 || completed.dy() != 0;
            AffineTransform placement = AffineTransform.getTranslateInstance(-area.getX(), -area.getY());
            placement.concatenate(world);
            placement.translate(localFilter.bufferRect.getX(), localFilter.bufferRect.getY());
            placement.scale(1.0 / localFilter.scaleX, 1.0 / localFilter.scaleY);
            if (shifted) placement.translate(completed.dx(), completed.dy());
            if (placement.isIdentity() && area.getWidth() == filtered.getWidth() && area.getHeight() == filtered.getHeight()) {
                // 滤镜已返回独立缓冲，逐像素对齐时直接交给后续蒙版和合成阶段。
                layer = filtered;
            } else {
                layer = new BufferedImage((int) Math.ceil(area.getWidth()), (int) Math.ceil(area.getHeight()),
                        BufferedImage.TYPE_INT_ARGB);
                if (completed.linear()) FilterColors.convert(filtered, FilterColors.TO_LINEAR);
                Graphics2D lg = layer.createGraphics();
                try {
                    lg.setRenderingHints(g.getRenderingHints());
                    if (shifted) {
                        lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                    }
                    lg.drawImage(filtered, placement, null);
                } finally {
                    lg.dispose();
                }
                if (completed.linear()) FilterColors.convert(layer, FilterColors.TO_SRGB);
            }
            if (completed.clip() != null) applyClip(layer, world.createTransformedShape(completed.clip()), area);
        } else {
            layer = new BufferedImage((int) Math.ceil(area.getWidth()), (int) Math.ceil(area.getHeight()),
                    BufferedImage.TYPE_INT_ARGB);
            int[] savedDevice = DEVICE.get().clone();
            DEVICE.get()[0] = layer.getWidth();
            DEVICE.get()[1] = layer.getHeight();
            Graphics2D lg = layer.createGraphics();
            try {
                lg.setRenderingHints(g.getRenderingHints());
                lg.translate(-area.getX(), -area.getY());
                lg.transform(g.getTransform());
                if (edges != null) RESOURCES.get().clipEdges = new SvgClipEdges(layer, area, edges);
                paintLayerContent(lg, g, document, node, style, timeMs, depth, viewport, rootNode);
            } finally {
                lg.dispose();
                DEVICE.get()[0] = savedDevice[0];
                DEVICE.get()[1] = savedDevice[1];
            }

            if (filter != null) {
                AffineTransform ct = g.getTransform();
                float scale = (float) Math.sqrt(Math.abs(ct.getDeterminant()));
                if (!(scale > 0) || !Float.isFinite(scale)) scale = viewport.scale;
                // 按 SVG 合成顺序先执行滤镜管线，再对滤镜输出应用蒙版，避免模糊或 flood 越过蒙版边界。
                Rectangle2D bufferRect = userRectOf(ct, area, scale);
                Rectangle2D obj = objectBounds(document, node, style, viewport, timeMs, depth, new int[]{SvgParser.MAX_NODES});
                layer = SvgFilter.apply(filter, layer, obj, viewport.bounds(), bufferRect, scale, scale, document.rules(), samples);
            }
        }

        if (maskRef != null) {
            layer = applyMask(document, node, style, maskRef, layer, area, g.getTransform(), viewport, depth, timeMs);
        }

        return layer;
    }

    /** 填充、描边与标记可能重叠，元素透明度需在合成后统一应用。 */
    static boolean hasFillAndStroke(String tag, SvgStyle style, Viewport viewport) {
        if ("text".equals(tag) || "image".equals(tag) || CONTAINERS.contains(tag) || "use".equals(tag)) {
            return false;
        }
        if (style.hasMarkers()) return true;
        String fill = style.get("fill", "black");
        if ("none".equalsIgnoreCase(fill.trim()) || style.opacity("fill-opacity", 1.0f) <= 0.0f) {
            return false;
        }
        String stroke = style.get("stroke", "none");
        return !"none".equalsIgnoreCase(stroke.trim())
                && viewport.strokeWidth(style) > 0.0f
                && style.opacity("stroke-opacity", 1.0f) > 0.0f;
    }

    /** 将单个几何图形（含描边外扩）的离屏透明度缓冲限制在设备像素边界内。 */
    private static Rectangle2D shapeArea(SvgNode node, SvgStyle style, Viewport viewport,
                                         AffineTransform transform, Rectangle2D canvas) {
        if (style.hasMarkers()) return canvas;
        Shape geometry = shapeOf(node, viewport, style);
        return geometry == null ? canvas : shapeBoundsArea(geometry, style, viewport, transform, canvas);
    }

    private static Rectangle2D shapeBoundsArea(Shape geometry, SvgStyle style, Viewport viewport,
                                               AffineTransform transform, Rectangle2D canvas) {
        Rectangle2D bounds = geometry.getBounds2D();
        boolean fixedWidth = style.nonScalingStroke();
        if (fixedWidth) bounds = transform.createTransformedShape(bounds).getBounds2D();
        double pad = SvgScene.strokePad(style, viewport.diagonal());
        Rectangle2D expanded = pad > 0
                ? new Rectangle2D.Double(bounds.getX() - pad, bounds.getY() - pad,
                        bounds.getWidth() + pad * 2, bounds.getHeight() + pad * 2)
                : bounds;
        Rectangle2D pixels = fixedWidth ? expanded : transform.createTransformedShape(expanded).getBounds2D();
        if (!Double.isFinite(pixels.getX() + pixels.getY() + pixels.getWidth() + pixels.getHeight())) {
            return canvas;
        }
        // 外扩 1 像素保留抗锯齿边缘，并取整对齐到设备像素网格。
        Rectangle2D padded = new Rectangle2D.Double(
                Math.floor(pixels.getMinX()) - 1.0,
                Math.floor(pixels.getMinY()) - 1.0,
                Math.ceil(pixels.getMaxX()) - Math.floor(pixels.getMinX()) + 2.0,
                Math.ceil(pixels.getMaxY()) - Math.floor(pixels.getMinY()) + 2.0);
        return padded.createIntersection(canvas).getBounds();
    }

    private static Rectangle2D userRectOf(AffineTransform ct, Rectangle2D area, float scale) {
        if (ct.getShearX() == 0.0 && ct.getShearY() == 0.0) {
            double sx = ct.getScaleX(), sy = ct.getScaleY();
            if (sx != 0.0 && sy != 0.0 && Double.isFinite(sx) && Double.isFinite(sy)) {
                double ux0 = (area.getMinX() - ct.getTranslateX()) / sx;
                double ux1 = (area.getMaxX() - ct.getTranslateX()) / sx;
                double uy0 = (area.getMinY() - ct.getTranslateY()) / sy;
                double uy1 = (area.getMaxY() - ct.getTranslateY()) / sy;
                double x = Math.min(ux0, ux1), y = Math.min(uy0, uy1);
                double w = Math.abs(ux1 - ux0), h = Math.abs(uy1 - uy0);
                if (w > 0.0 && h > 0.0 && Double.isFinite(x + y + w + h)) {
                    return new Rectangle2D.Double(x, y, w, h);
                }
            }
        }
        return new Rectangle2D.Double(0, 0, area.getWidth() / scale, area.getHeight() / scale);
    }

    // 将单个图形的模糊缓冲区限制在滤镜扩展后的区域内。
    private static Rectangle2D filterArea(SvgParser.Document document, SvgNode node, SvgStyle style, SvgNode filter,
                                          Viewport viewport, AffineTransform transform, Rectangle2D canvas) {
        if ("use".equals(node.tag())) {
            node = resolve(document, node.href());
            if (node == null || SvgAnimation.animated(node)) return canvas;
            style = SvgStyle.of(style, node, document.rules(), Map.of());
            if (style.get("transform") != null) return canvas;
        }

        Shape geometry = shapeOf(node, viewport, style);
        if (geometry == null) return canvas;

        Rectangle2D bounds = geometry.getBounds2D();
        Rectangle2D region = SvgFilter.region(filter, bounds);
        if (bounds.isEmpty() || !region.contains(bounds)) return canvas;

        Rectangle2D pixels = transform.createTransformedShape(region).getBounds2D();
        return pixels.createIntersection(canvas).getBounds();
    }

    static boolean establishesViewport(SvgNode node) {
        return "svg".equals(node.tag()) || "symbol".equals(node.tag());
    }

    /** 视口元素默认 overflow:hidden；仅当显式解析为 visible 或 auto 时不建立初始视口裁剪。 */
    static boolean clipsViewport(SvgStyle style) {
        String raw = style.get("overflow");
        if (raw == null) return true;
        String value = raw.trim();
        return !"visible".equalsIgnoreCase(value) && !"auto".equalsIgnoreCase(value);
    }

    record InstanceViewport(Rectangle2D clip, AffineTransform mapping, Viewport viewport) {}

    // 绘制和包围盒共用实例映射。use 仅覆盖显式指定的尺寸，缺省时沿用被引用元素的宽高。
    static InstanceViewport instanceViewport(SvgNode node, SvgStyle style, SvgNode use, SvgStyle useStyle,
                                             Viewport parent) {
        float width = parent.length(node, style, "width", parent.width);
        float height = parent.length(node, style, "height", parent.height);
        if (use != null) {
            width = parent.length(use, useStyle, "width", width);
            height = parent.length(use, useStyle, "height", height);
        }
        SvgViewBox box = node.viewBox();
        if (width <= 0 || height <= 0 || (box != null && (box.width() == 0 || box.height() == 0))) return null;
        float x = parent.length(node, style, "x", 0);
        float y = parent.length(node, style, "y", 0);
        AffineTransform mapping = AffineTransform.getTranslateInstance(x, y);
        Viewport viewport = new Viewport(width, height, parent.scale);
        if (box != null) {
            AffineTransform base = box.transform(width, height);
            mapping.concatenate(base);
            float scale = (float) (parent.scale * Math.min(base.getScaleX(), base.getScaleY()));
            viewport = new Viewport(box.width(), box.height(), scale);
        }
        return new InstanceViewport(new Rectangle2D.Float(x, y, width, height), mapping, viewport);
    }

    private static void paintNode(Graphics2D g, SvgParser.Document document, SvgNode node, String tag, SvgStyle style,
                                  long timeMs, int depth, Viewport viewport,
                                  float elementOpacity, Playback playback) {
        if ("switch".equals(tag)) {
            SvgNode selected = selectSwitchChild(node);
            if (selected != null) {
                draw(g, document, selected, style, timeMs, depth + 1, viewport, playback);
            }
            return;
        }

        if (CONTAINERS.contains(tag)) {
            for (SvgNode child : node.children()) {
                draw(g, document, child, style, timeMs, depth + 1, viewport, playback);
            }
            return;
        }

        if ("use".equals(tag)) {
            SvgNode target = resolve(document, node.href());
            if (target == null || depth >= MAX_NESTING) {
                return;
            }

            FrameResources resources = RESOURCES.get();
            if (!beginUse(target, resources.active)) return;
            resources.useDepth++;
            try {
                if (establishesViewport(target)) {
                    drawElement(g, document, target, style, timeMs, depth + 1, viewport, null, node, 1);
                } else {
                    draw(g, document, target, style, timeMs, depth + 1, viewport, null);
                }
            } finally {
                resources.useDepth--;
                resources.active.remove(target);
            }
            return;
        }

        if ("text".equals(tag)) {
            layoutText(g, document, node, style, viewport, timeMs, elementOpacity);
            return;
        }

        if ("image".equals(tag)) {
            drawImage(g, node, style, viewport, elementOpacity);
            return;
        }

        Shape shape = shapeOf(node, viewport, style);
        if (shape == null) return;
        if (!allowPathSegments(node.geometry(style).segments())) return;
        FrameResources resources = RESOURCES.get();
        if (!resources.reserveReferenceShape(g, shape, style, viewport)) return;
        paintShape(g, document, style, shape, elementOpacity, node.pathLengthScale(shape, style), viewport, timeMs, node, depth);
    }

    private static Shape fillShape(Shape shape, SvgStyle style) {
        return windingShape(shape, style, "fill-rule");
    }

    /** 按指定的填充或裁剪绕数规则返回几何路径副本，避免修改缓存的原始路径对象。 */
    private static Shape windingShape(Shape shape, SvgStyle style, String property) {
        if (!(shape instanceof Path2D path)) {
            return shape;
        }

        String raw = style == null ? null : style.get(property);
        int rule = raw != null && "evenodd".equalsIgnoreCase(raw.trim()) ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO;
        if (path.getWindingRule() == rule) {
            return path;
        }

        Path2D copy = (Path2D) path.clone();
        copy.setWindingRule(rule);
        return copy;
    }

    private static Paint shapePaint(Graphics2D g, SvgParser.Document document, SvgStyle style, String raw, Rectangle2D bounds,
                                    Viewport viewport, long timeMs) {
        if ("context-fill".equalsIgnoreCase(raw) || "context-stroke".equalsIgnoreCase(raw)) {
            MarkerContext context = RESOURCES.get().context;
            if (context == null) return null;
            Paint paint = "context-fill".equalsIgnoreCase(raw) ? context.fill : context.stroke;
            if (paint == null || paint instanceof Color) return paint;
            try {
                AffineTransform mapping = g.getTransform().createInverse();
                mapping.concatenate(context.world);
                return SvgPaint.mapped(paint, mapping);
            } catch (NoninvertibleTransformException ignored) {
                return null;
            }
        }
        SvgNode root = document == null ? null : document.root();
        String id = SvgPaint.innerId(raw);
        SvgNode pattern = root == null || id == null ? null : root.index().get(id);
        // 图案内可以引用渐变，但不继续展开嵌套图案，避免循环引用和图块数量膨胀。
        if (pattern == null || !"pattern".equals(pattern.tag()) || RESOURCES.get().inPattern) {
            return SvgPaint.of(root, style, raw, bounds, viewport.width, viewport.height,
                    pattern == null ? null : RESOURCES.get().stops);
        }

        FrameResources resources = RESOURCES.get();
        viewport = viewport.definition(pattern);
        List<SvgNode> chain = patternChain(root, pattern);

        SvgViewBox viewBox = patternViewBox(chain);
        boolean tileInBox = !"userSpaceOnUse".equals(patternAttribute(chain, "patternUnits"));
        boolean contentInBox = viewBox == null
                && "objectBoundingBox".equals(patternAttribute(chain, "patternContentUnits"));
        boolean needsBox = tileInBox || contentInBox;
        if (needsBox && (bounds == null || bounds.isEmpty()
                || !Double.isFinite(bounds.getX() + bounds.getY() + bounds.getWidth() + bounds.getHeight()))) return null;

        resources.inPattern = true;
        try {
            return patternTile(document, chain, style.rules(), viewport, timeMs, bounds,
                    viewBox, tileInBox, contentInBox, g.getTransform());
        } finally {
            resources.inPattern = false;
        }
    }

    // 逐级展开 pattern 的 href/xlink:href 引用链，限制最大深度并截断循环引用。
    private static List<SvgNode> patternChain(SvgNode root, SvgNode pattern) {
        List<SvgNode> chain = new ArrayList<>();
        for (SvgNode current = pattern; current != null && chain.size() < 32; ) {
            if (chain.contains(current) || !"pattern".equals(current.tag())) break;
            chain.add(current);
            String href = current.href();
            String trimmed = href == null ? null : href.trim();
            current = root != null && trimmed != null && trimmed.startsWith("#")
                    ? root.index().get(trimmed.substring(1)) : null;
        }
        return chain;
    }

    private static String patternAttribute(List<SvgNode> chain, String key) {
        for (SvgNode node : chain) {
            String value = node.attribute(key);
            if (value != null) return value;
        }
        return null;
    }

    private static SvgViewBox patternViewBox(List<SvgNode> chain) {
        SvgNode owner = null;
        for (SvgNode node : chain) {
            if (node.attribute("viewBox") != null) {
                owner = node;
                break;
            }
        }
        if (owner == null) return null;
        String aspect = patternAttribute(chain, "preserveAspectRatio");
        return Objects.equals(aspect, owner.attribute("preserveAspectRatio"))
                ? owner.viewBox()
                : SvgViewBox.parse(owner.attribute("viewBox"), aspect);
    }

    private static SvgNode patternContentOwner(List<SvgNode> chain) {
        // 任意子元素都会使当前图案成为内容来源，包含动画或描述元素的空图案不再继承图形。
        for (SvgNode node : chain) if (!node.children().isEmpty()) return node;
        return null;
    }

    private static double patternLength(List<SvgNode> chain, List<SvgStyle> styles, Viewport basis, String key) {
        for (int i = 0; i < chain.size(); i++) {
            SvgNode node = chain.get(i);
            SvgStyle style = styles.get(i);
            String raw = style.get(key);
            if (raw == null) raw = node.attribute(key);
            if (raw != null) return style.length(raw, basis.lengthBasis(key), 0);
        }
        return 0;
    }

    // 将简单图案绘制一次，交给 AWT 平铺，避免按整个画布逐个展开网点。
    // 图块坐标按一个周期归一化。超大图块只取当前画布覆盖的区间，给双线性过滤留出边缘。
    private record PatternAxis(double start, double extent, int size) {
        static PatternAxis sample(double pixels, double min, double max) {
            double full = Math.ceil(pixels);
            int size = Math.clamp((int) full, 1, MAX_PATTERN_EDGE);
            if (full > MAX_PATTERN_EDGE && full <= Integer.MAX_VALUE) {
                double first = Math.floor(min * full) - 2;
                double span = Math.ceil(max * full) + 2 - first;
                if (span > 0 && span < full && Math.abs(first) < (1L << 48)) {
                    return new PatternAxis(first / full, span / full, Math.min(size, (int) span));
                }
            }
            return new PatternAxis(0, 1, size);
        }

        double offset() {
            return (Math.floor(start) - start) * size / extent;
        }

        int split() {
            return Math.clamp((int) Math.round(offset() + size / extent), 0, size);
        }
    }

    private static Paint patternTile(SvgParser.Document document, List<SvgNode> chain, List<SvgStyle.Rule> rules,
                                     Viewport outerViewport, long timeMs, Rectangle2D bounds, SvgViewBox box,
                                     boolean tileInBox, boolean contentInBox, AffineTransform toDevice) {
        SvgNode contentOwner = patternContentOwner(chain);
        if (contentOwner == null || contentOwner.children().size() > 64) return null;

        FrameResources resources = RESOURCES.get();
        int before = resources.dynamicUses();
        Viewport basis = tileInBox ? new Viewport(1, 1, outerViewport.scale) : outerViewport;
        List<SvgStyle> styles = new ArrayList<>(chain.size());
        for (SvgNode node : chain) {
            styles.add(document != null
                    ? sample(document, null, node, timeMs, outerViewport)
                    : SvgStyle.definition(node, rules));
        }
        AffineTransform local = null;
        for (int i = 0; i < chain.size(); i++) {
            SvgNode node = chain.get(i);
            SvgStyle nodeStyle = styles.get(i);
            local = document != null
                    ? localTransform(document, node, nodeStyle, timeMs, basis)
                    : staticTransform(null, node, nodeStyle, basis);
            if (local != null || nodeStyle.get("transform") != null) break;
        }
        double w = patternLength(chain, styles, basis, "width");
        double h = patternLength(chain, styles, basis, "height");
        double x = patternLength(chain, styles, basis, "x");
        double y = patternLength(chain, styles, basis, "y");
        // 无 viewBox 时，子坐标从图块的 (x, y) 起算。锚点已定位原点，栅格化时不再减去 x/y。
        // 参见 SVG 2 图块原点示例 https://www.w3.org/TR/SVG2/pservers.html#Patterns
        Rectangle2D anchor = new Rectangle2D.Double(x, y, w, h);
        // 图案变换作用于已经映射到用户空间的图块，不能再次缩放它的平移量。
        AffineTransform mapping = local == null ? new AffineTransform() : new AffineTransform(local);
        if (tileInBox) {
            mapping.translate(bounds.getX(), bounds.getY());
            mapping.scale(bounds.getWidth(), bounds.getHeight());
            w *= bounds.getWidth();
            h *= bounds.getHeight();
        }
        if (!(w >= 0.01 && h >= 0.01 && w <= MAX_BOX && h <= MAX_BOX) || !Double.isFinite(x + y)) return null;
        double determinant = mapping.getDeterminant();
        if (determinant == 0 || !Double.isFinite(determinant)
                || !Double.isFinite(mapping.getTranslateX() + mapping.getTranslateY())) return null;
        if (box != null && (box.width() <= 0 || box.height() <= 0)) return null;

        // 与 SkPictureShader 一致，在图案与设备变换合成后分别取两轴长度，最后才向上取整。
        toDevice.concatenate(mapping);
        float sampleWidth = (float) (anchor.getWidth() * Math.hypot(toDevice.getScaleX(), toDevice.getShearY()));
        float sampleHeight = (float) (anchor.getHeight() * Math.hypot(toDevice.getShearX(), toDevice.getScaleY()));
        if (!(sampleWidth > 0 && sampleHeight > 0) || !Float.isFinite(sampleWidth + sampleHeight)) return null;
        Rectangle2D visible = new Rectangle2D.Double(0, 0, 1, 1);
        if (sampleWidth > MAX_PATTERN_EDGE || sampleHeight > MAX_PATTERN_EDGE) {
            int[] device = DEVICE.get();
            toDevice.translate(anchor.getX(), anchor.getY());
            toDevice.scale(anchor.getWidth(), anchor.getHeight());
            try {
                visible = toDevice.createInverse().createTransformedShape(
                        new Rectangle2D.Double(0, 0, device[0], device[1])).getBounds2D();
            } catch (NoninvertibleTransformException singular) {
                return null;
            }
        }
        PatternAxis u = PatternAxis.sample(sampleWidth, visible.getMinX(), visible.getMaxX());
        PatternAxis v = PatternAxis.sample(sampleHeight, visible.getMinY(), visible.getMaxY());
        // 只区分最终图块的分辨率和裁取区间，细微的缩放变化和旋转不应耗尽一帧的纹理配额。
        boolean needsBox = tileInBox || contentInBox;
        PatternKey key = new PatternKey(chain.getFirst(), outerViewport.width, outerViewport.height,
                tileInBox ? bounds.getX() : 0, tileInBox ? bounds.getY() : 0,
                needsBox ? bounds.getWidth() : 0, needsBox ? bounds.getHeight() : 0, u, v);
        PatternTile cached = resources.patterns.get(key);
        if (cached != null) {
            if (cached.dynamic()) resources.dynamicReferences++;
            return cached.paint();
        }
        if (resources.patterns.size() >= MAX_PATTERNS) return null;
        if (!SKIP_ANIMATION.get() && chain.stream().anyMatch(node -> !Playback.fixed(node))) {
            resources.dynamicReferences++;
        }

        double sx = u.size / (w * u.extent), sy = v.size / (h * v.extent);
        AffineTransform content = AffineTransform.getScaleInstance(sx, sy);
        Viewport contentViewport = outerViewport;
        if (box != null) {
            // 用完整图块的逻辑尺寸对齐 viewBox，裁取纹理时保持原来的宽高比和图案原点。
            AffineTransform viewTransform = box.transform(w, h);
            content.concatenate(viewTransform);
            float scale = (float) Math.min(sx * viewTransform.getScaleX(), sy * viewTransform.getScaleY());
            contentViewport = new Viewport(outerViewport.width, outerViewport.height, scale);
        } else if (contentInBox) {
            content.scale(bounds.getWidth(), bounds.getHeight());
            float scale = (float) Math.min(sx * bounds.getWidth(), sy * bounds.getHeight());
            contentViewport = new Viewport(outerViewport.width, outerViewport.height, scale);
        }

        // 跨周期的窗口至多切为四块，同用一张预乘纹理，防止边缘混色和缓存超限。
        BufferedImage tile = new BufferedImage(u.size, v.size, BufferedImage.TYPE_INT_ARGB_PRE);
        SvgStyle contentParent = styles.get(chain.indexOf(contentOwner));
        int splitX = u.split(), splitY = v.split();
        for (int row = 0; row <= (splitY < v.size ? 1 : 0); row++) {
            for (int col = 0; col <= (splitX < u.size ? 1 : 0); col++) {
                int left = col == 0 ? 0 : splitX, top = row == 0 ? 0 : splitY;
                int width = col == 0 ? splitX : u.size - splitX;
                int height = row == 0 ? splitY : v.size - splitY;
                if (width == 0 || height == 0) continue;
                Graphics2D g = tile.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    g.clipRect(left, top, width, height);
                    g.translate(u.offset() + col * u.size / u.extent, v.offset() + row * v.size / v.extent);
                    g.transform(content);
                    int[] remaining = {64};
                    for (SvgNode child : contentOwner.children()) {
                        drawPatternNode(g, document, child, contentParent, rules, timeMs, contentViewport,
                                u.size, v.size, 0, remaining);
                    }
                } finally {
                    g.dispose();
                }
            }
        }
        Rectangle2D region = new Rectangle2D.Double(x + anchor.getWidth() * u.start, y + anchor.getHeight() * v.start,
                anchor.getWidth() * u.extent, anchor.getHeight() * v.extent);
        Paint paint = SvgPaint.mapped(new TexturePaint(tile, region), mapping);
        resources.patterns.put(key, new PatternTile(paint, before != resources.dynamicUses()));
        return paint;
    }

    private static void drawPatternNode(Graphics2D g, SvgParser.Document document, SvgNode child, SvgStyle parent,
                                        List<SvgStyle.Rule> rules, long timeMs, Viewport viewport,
                                        int width, int height, int depth, int[] remaining) {
        if (depth > 16 || remaining[0] <= 0
                || SKIP.contains(child.tag()) || SvgAnimation.isAnimation(child.tag())
                || !passesConditions(child)) {
            return;
        }
        remaining[0]--;

        SvgStyle style = document != null
                ? sample(document, parent, child, timeMs, viewport)
                : SvgStyle.of(parent, child, rules, Map.of());
        if (!style.displayed()) return;

        boolean isSwitch = "switch".equals(child.tag());
        boolean container = "g".equals(child.tag()) || "a".equals(child.tag()) || isSwitch;
        if (!container && !style.visible()) return;

        AffineTransform transform = document != null
                ? localTransform(document, child, style, timeMs, viewport)
                : staticTransform(null, child, style, viewport);

        float childOpacity = style.opacity("opacity", 1);
        if (childOpacity <= 0.0f) return;

        if (container) {
            List<SvgNode> children = isSwitch ? switchChildren(child) : child.children();
            Graphics2D part = (Graphics2D) g.create();
            try {
                if (transform != null) part.transform(transform);
                if (childOpacity < 0.999f) {
                    BufferedImage isolated = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D ig = isolated.createGraphics();
                    try {
                        ig.setRenderingHints(part.getRenderingHints());
                        ig.setTransform(part.getTransform());
                        for (SvgNode grand : children) {
                            drawPatternNode(ig, document, grand, style, rules, timeMs, viewport, width, height, depth + 1, remaining);
                        }
                    } finally {
                        ig.dispose();
                    }
                    part.setTransform(new AffineTransform());
                    part.setComposite(AlphaComposite.SrcOver.derive(childOpacity));
                    part.drawImage(isolated, 0, 0, null);
                } else {
                    for (SvgNode grand : children) {
                        drawPatternNode(part, document, grand, style, rules, timeMs, viewport, width, height, depth + 1, remaining);
                    }
                }
            } finally {
                part.dispose();
            }
            return;
        }

        Shape shape = shapeOf(child, viewport, style);
        if (shape == null || !allowPathSegments(child.geometry(style).segments())) return;

        Graphics2D part = (Graphics2D) g.create();
        try {
            if (transform != null) part.transform(transform);
            if (childOpacity < 0.999f && hasFillAndStroke(child.tag(), style, viewport)) {
                BufferedImage isolated = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D ig = isolated.createGraphics();
                try {
                    ig.setRenderingHints(part.getRenderingHints());
                    ig.setTransform(part.getTransform());
                    paintShape(ig, document, style, shape, 1.0f, child.pathLengthScale(shape, style), viewport, timeMs, child, depth);
                } finally {
                    ig.dispose();
                }
                part.setTransform(new AffineTransform());
                part.setComposite(AlphaComposite.SrcOver.derive(childOpacity));
                part.drawImage(isolated, 0, 0, null);
            } else {
                paintShape(part, document, style, shape, childOpacity, child.pathLengthScale(shape, style), viewport, timeMs, child, depth);
            }
        } finally {
            part.dispose();
        }
    }

    static void paintShape(Graphics2D g, SvgParser.Document document, SvgStyle style, Shape shape, float elementOpacity,
                           double pathLengthScale, Viewport viewport, long timeMs) {
        paintShape(g, document, style, shape, elementOpacity, pathLengthScale, viewport, timeMs, null, 0);
    }

    private static void paintShape(Graphics2D g, SvgParser.Document document, SvgStyle style, Shape shape, float elementOpacity,
                                   double pathLengthScale, Viewport viewport, long timeMs, SvgNode node, int depth) {
        boolean markers = node != null && document != null && style.hasMarkers() && depth < MAX_NESTING;
        Rectangle2D bounds = shape.getBounds2D();
        String fillRaw = style.get("fill", "black");
        Paint fill = "none".equalsIgnoreCase(fillRaw.trim()) ? null
                : shapePaint(g, document, style, fillRaw, bounds, viewport, timeMs);
        String strokeRaw = style.get("stroke", "none");
        boolean hasWidth = viewport.strokeWidth(style) > 0;
        Paint stroke = !"none".equalsIgnoreCase(strokeRaw.trim()) && (hasWidth || markers)
                ? shapePaint(g, document, style, strokeRaw, bounds, viewport, timeMs) : null;
        if (fill == null && stroke == null && !markers) return;
        float opacity = Math.clamp(elementOpacity, 0.0f, 1.0f);
        float fillAlpha = fill == null ? 0 : style.opacity("fill-opacity", 1.0f) * opacity;
        float strokeAlpha = stroke == null || !hasWidth ? 0 : style.opacity("stroke-opacity", 1.0f) * opacity;
        Stroke pen = strokeAlpha == 0 ? null : drawingStroke(g, style, pathLengthScale, shape, viewport);
        Runnable drawMarkers = markers ? () -> drawMarkers(g, document, node, style, shape, viewport, timeMs, depth, fill, stroke) : null;
        paintOutline(g, fill == null ? shape : fillShape(shape, style), style, fill, fillAlpha, stroke, strokeAlpha, pen, drawMarkers, null);
    }

    private record MarkerContext(Paint fill, Paint stroke, AffineTransform world) {
        MarkerContext inLayer(Graphics2D source, Graphics2D layer) {
            if ((fill == null || fill instanceof Color) && (stroke == null || stroke instanceof Color)) return this;
            try {
                AffineTransform mapped = layer.getTransform();
                mapped.concatenate(source.getTransform().createInverse());
                mapped.concatenate(world);
                return new MarkerContext(fill, stroke, mapped);
            } catch (NoninvertibleTransformException ignored) {
                return this;
            }
        }
    }

    private static void drawMarkers(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                    Shape shape, Viewport viewport, long time, int depth, Paint fill, Paint stroke) {
        FrameResources resources = RESOURCES.get();
        if (resources.markerNodes <= 0) return;
        MarkerContext outer = resources.context;
        resources.context = new MarkerContext(fill, stroke, g.getTransform());
        if (document.animated()) resources.dynamicReferences++;
        try {
            SvgMarkers.visit(document, node, shape, style, viewport, resources.context.world, time,
                    document.animated() && !SKIP_ANIMATION.get(),
                    (marker, frame) -> {
                        if (--resources.markerNodes < 0) return false;
                        if (!resources.active.add(marker.node())) return true;
                        Graphics2D part = (Graphics2D) g.create();
                        try {
                            part.setComposite(AlphaComposite.SrcOver);
                            part.transform(frame);
                            if (marker.clip() != null) part.clip(marker.clip());
                            part.transform(marker.mapping());
                            drawEffected(part, document, marker.node(), marker.style(), time, depth + 1,
                                    marker.viewport(), null, null, false, 1);
                        } finally {
                            part.dispose();
                            resources.active.remove(marker.node());
                        }
                        return resources.markerNodes > 0;
                    });
        } finally {
            resources.context = outer;
        }
    }

    // 贝塞尔曲线长度不会超过控制折线的长度，直接遍历控制点即可估算上界。
    // 每个子路径都可能多消耗一轮不完整的图案，零长度项同样计入展开次数。
    private static boolean allowDashes(Shape shape, double patternLength, int entries) {
        int[] frame = DASH_STEPS.get();
        int limit = MAX_DASH_STEPS_PER_STROKE;
        if (frame != null) limit = Math.min(limit, MAX_DASH_STEPS_PER_FRAME - frame[0]);
        if (entries > limit) return false;

        double length = 0, x = 0, y = 0, startX = 0, startY = 0;
        int subpaths = 0;
        double[] coords = new double[6];
        for (PathIterator it = shape.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(coords);
            if (type == PathIterator.SEG_MOVETO) {
                startX = x = coords[0];
                startY = y = coords[1];
                subpaths++;
                continue;
            }

            if (type == PathIterator.SEG_CLOSE) {
                coords[0] = startX;
                coords[1] = startY;
            }

            int count = switch (type) {
                case PathIterator.SEG_CUBICTO -> 6;
                case PathIterator.SEG_QUADTO -> 4;
                default -> 2;
            };

            for (int i = 0; i < count; i += 2) {
                length += Math.hypot(coords[i] - x, coords[i + 1] - y);
                x = coords[i];
                y = coords[i + 1];
            }
        }

        double steps = (Math.ceil(length / patternLength) + subpaths) * entries;
        if (!(steps <= limit)) return false;
        if (frame != null) frame[0] += (int) steps;
        return true;
    }

    private static Stroke drawingStroke(Graphics2D g, SvgStyle style, double pathLengthScale, Shape shape, Viewport viewport) {
        if (!style.nonScalingStroke()) return strokeOf(style, pathLengthScale, shape, viewport);
        // 在视口空间展开描边，再映回局部空间，让渐变、图案和裁剪仍使用原有坐标系。
        AffineTransform world = g.getTransform();
        try {
            AffineTransform inverse = world.createInverse();
            return source -> {
                Shape path = world.createTransformedShape(source);
                BasicStroke stroke = strokeOf(style, pathLengthScale, path, viewport);
                return inverse.createTransformedShape(stroke.createStrokedShape(path));
            };
        } catch (NoninvertibleTransformException ignored) {
            return path -> new Path2D.Double();
        }
    }

    static BasicStroke strokeOf(SvgStyle style, double pathLengthScale, Shape shape, Viewport viewport) {
        float width = viewport.strokeWidth(style);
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
            float[] values = SvgTransform.lengthList(dashRaw, viewport.diagonal(), pathLengthScale);
            if (values.length > 0) {
                double patternLength = 0;
                for (int i = 0; i < values.length; i++) {
                    if (values[i] < 0)
                        return new BasicStroke(width, cap, join, miterLimit);
                    patternLength += values[i];
                }
                // 奇数项图案要走两轮才回到原相位，预算按每一轮的实际项数计算。
                double period = values.length % 2 == 0 ? patternLength : 2 * patternLength;
                if (period > 0 && period <= Float.MAX_VALUE && allowDashes(shape, patternLength, values.length)) {
                    double phase = viewport.strokeDashOffset(style, pathLengthScale) * pathLengthScale % period;
                    if (phase < 0) phase += period;
                    return new BasicStroke(width, cap, join, miterLimit, values, (float) phase);
                }
            }
        }
        return new BasicStroke(width, cap, join, miterLimit);
    }

    static Shape shapeOf(SvgNode node, Viewport viewport, SvgStyle style) {
        switch (node.tag()) {
            case "rect": {
                float x = viewport.length(node, style, "x", 0.0f);
                float y = viewport.length(node, style, "y", 0.0f);
                float w = viewport.length(node, style, "width", 0.0f);
                float h = viewport.length(node, style, "height", 0.0f);
                if (w <= 0.0f || h <= 0.0f) {
                    return null;
                }

                // 仅缺省的半径继承另一轴，动画采样得到的 0 也应保留。
                float rx = viewport.length(node, style, "rx", Double.NaN);
                float ry = viewport.length(node, style, "ry", rx);
                if (Float.isNaN(rx)) rx = ry;
                if (!(rx > 0.0f && ry > 0.0f)) {
                    return new Rectangle2D.Float(x, y, w, h);
                }

                rx = Math.min(rx, w / 2.0f);
                ry = Math.min(ry, h / 2.0f);
                if (style != null && !"none".equals(style.get("stroke-dasharray", "none"))) {
                    return SvgPath.roundedRect(x, y, w, h, rx, ry);
                }
                return new java.awt.geom.RoundRectangle2D.Float(x, y, w, h, rx * 2.0f, ry * 2.0f);
            }
            case "circle": {
                float cx = viewport.length(node, style, "cx", 0.0f);
                float cy = viewport.length(node, style, "cy", 0.0f);
                float r = viewport.length(node, style, "r", 0.0f);
                if (r <= 0.0f) {
                    return null;
                }

                return new Ellipse2D.Float(cx - r, cy - r, r * 2.0f, r * 2.0f);
            }
            case "ellipse": {
                float cx = viewport.length(node, style, "cx", 0.0f);
                float cy = viewport.length(node, style, "cy", 0.0f);
                // auto 取另一轴换算后的使用值，百分比不能按另一轴的视口尺寸再次换算。
                float rx = viewport.length(node, style, "rx", Double.NaN);
                float ry = viewport.length(node, style, "ry", rx);
                if (Float.isNaN(rx)) rx = ry;
                if (!(rx > 0.0f && ry > 0.0f)) {
                    return null;
                }

                return new Ellipse2D.Float(cx - rx, cy - ry, rx * 2.0f, ry * 2.0f);
            }
            case "line": {
                return new Line2D.Float(
                        viewport.length(node, style, "x1", 0.0f),
                        viewport.length(node, style, "y1", 0.0f),
                        viewport.length(node, style, "x2", 0.0f),
                        viewport.length(node, style, "y2", 0.0f));
            }
            case "polyline":
            case "polygon":
            case "path":
                return node.geometry(style).drawingPath();
            default:
                return null;
        }
    }

    // 初次解析字体时再枚举，纯几何图形和渐变无需加载系统字库。
    private static final class Fonts {
        static final Map<String, String> INSTALLED = installedFonts();
    }

    private static Map<String, String> installedFonts() {
        Map<String, String> map = new HashMap<>();
        // 预先登记 Java 逻辑字体，保证极简无头环境下 Serif / SansSerif / Monospaced 始终可匹配。
        for (String logical : new String[]{Font.SERIF, Font.SANS_SERIF, Font.MONOSPACED, Font.DIALOG, Font.DIALOG_INPUT}) {
            map.put(logical.toLowerCase(Locale.ROOT), logical);
        }
        try {
            GraphicsEnvironment env = GraphicsEnvironment.getLocalGraphicsEnvironment();
            // 只枚举字体族，避免为系统中的每个字重和斜体实例化 Font 并查询名称。
            for (String family : env.getAvailableFontFamilyNames()) {
                map.putIfAbsent(family.toLowerCase(Locale.ROOT), family);
            }
            if (!Locale.getDefault().getLanguage().equals(Locale.ENGLISH.getLanguage())) {
                for (String family : env.getAvailableFontFamilyNames(Locale.ENGLISH)) {
                    map.putIfAbsent(family.toLowerCase(Locale.ROOT), family);
                }
            }
            // 简体中文环境优先匹配系统已有的中文通用字体，其他环境保留 Java 的逻辑字体回退。
            if ("sans-serif".equals(SvgStyle.defaultFontFamily())) {
                map.put("serif", map.getOrDefault("noto serif sc", Font.SERIF));
                map.put("sansserif", map.getOrDefault("noto sans sc", Font.SANS_SERIF));
                map.put("monospaced", map.getOrDefault("simsun", map.getOrDefault("宋体", Font.MONOSPACED)));
                map.put("system-ui", map.getOrDefault("microsoft yahei", map.get("sansserif")));
            }
        } catch (RuntimeException | Error ignored) {
        }
        return Map.copyOf(map);
    }

    /** 按 CSS font-family 规则拆分逗号列表、去除引号并匹配已安装或通用字体族。 */
    private static List<String> fontFamilies(String raw, int limit) {
        String fallback = matchFontFamily(SvgStyle.defaultFontFamily(), false);
        if (raw == null || raw.isBlank()) return List.of(fallback);
        List<String> families = new ArrayList<>();
        int len = raw.length();
        int i = 0;
        while (i < len) {
            while (i < len && (Character.isWhitespace(raw.charAt(i)) || raw.charAt(i) == ',')) i++;
            if (i >= len) break;

            char start = raw.charAt(i);
            boolean quoted = start == '"' || start == '\'';
            String candidate;
            if (quoted) {
                i++;
                StringBuilder name = new StringBuilder();
                boolean closed = false;
                while (i < len) {
                    char ch = raw.charAt(i++);
                    if (ch == '\\' && i < len) {
                        name.append(raw.charAt(i++));
                    } else if (ch == start) {
                        closed = true;
                        break;
                    } else {
                        name.append(ch);
                    }
                }
                boolean validTail = closed;
                while (i < len && raw.charAt(i) != ',') {
                    if (!Character.isWhitespace(raw.charAt(i))) validTail = false;
                    i++;
                }
                if (i < len && raw.charAt(i) == ',') i++;
                if (!validTail) continue;
                candidate = name.toString().trim();
            } else {
                int tokenStart = i;
                while (i < len && raw.charAt(i) != ',') i++;
                String slice = raw.substring(tokenStart, i).trim();
                if (i < len && raw.charAt(i) == ',') i++;
                candidate = collapseSpaces(slice);
            }

            if (candidate.isEmpty()) continue;
            String resolved = matchFontFamily(candidate, quoted);
            if (resolved == null || families.contains(resolved)) continue;
            families.add(resolved);
            if (families.size() == limit) return families;
        }
        if (!families.contains(fallback)) families.add(fallback);
        return families;
    }

    private static String collapseSpaces(String text) {
        StringBuilder out = null;
        boolean inSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (!inSpace) {
                    if (out == null && ch != ' ') {
                        out = new StringBuilder(text.length());
                        out.append(text, 0, i).append(' ');
                    } else if (out != null) {
                        out.append(' ');
                    }
                    inSpace = true;
                } else if (out == null) {
                    out = new StringBuilder(text.length());
                    out.append(text, 0, i);
                }
            } else {
                if (out != null) out.append(ch);
                inSpace = false;
            }
        }
        return out == null ? text : out.toString();
    }

    private static String matchFontFamily(String candidate, boolean quoted) {
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (!quoted) {
            String generic = switch (lower) {
                case "serif", "ui-serif" -> Fonts.INSTALLED.get("serif");
                case "sans-serif", "ui-sans-serif" -> Fonts.INSTALLED.get("sansserif");
                case "system-ui", "-apple-system", "blinkmacsystemfont" -> Fonts.INSTALLED.getOrDefault("system-ui",
                        Fonts.INSTALLED.getOrDefault("segoe ui", Font.SANS_SERIF));
                case "monospace", "ui-monospace" -> Fonts.INSTALLED.get("monospaced");
                case "cursive", "fantasy" -> Font.SERIF;
                default -> null;
            };
            if (generic != null) return generic;
        }
        // Java 逻辑字体是内部回退项，不属于网页可直接指定的物理字体。
        return switch (lower) {
            case "serif", "sansserif", "monospaced", "dialog", "dialoginput" -> null;
            default -> Fonts.INSTALLED.get(lower);
        };
    }

    static Font textFont(SvgStyle style) {
        float size = style.number("font-size", 16.0f);
        if (size <= 0.0f) return null;
        return textFont(style, fontFamilies(style.get("font-family"), 1).getFirst(), size);
    }

    /**
     * 首选字体缺字时先按作者指定的字体列表查找，再按文字系统选择本机已安装的字体。
     * @see <a href="https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/platform/fonts/win/font_fallback_win.cc">Chromium 的 Windows 字体回退</a>
     */
    static final class FallbackFonts {
        private final List<Font> families = new ArrayList<>();
        private final Map<String, Font> cache = new HashMap<>();
        private final Font logical;
        private final SvgStyle style;
        private final boolean monospace;

        FallbackFonts(SvgStyle style, Font first) {
            this.style = style;
            String names = style.get("font-family");
            monospace = SvgNumbers.cssList(names, 16).stream().anyMatch(
                    name -> "monospace".equalsIgnoreCase(name) || "ui-monospace".equalsIgnoreCase(name));
            for (String family : fontFamilies(names, 16)) {
                Font font = textFont(style, family, first.getSize2D());
                if (!first.equals(font)) families.add(font);
            }
            logical = new Font(Font.DIALOG, first.getStyle(), 1).deriveFont(first.getSize2D());
        }

        Font forCharacter(int ch) {
            for (Font candidate : families) if (candidate.canDisplay(ch)) return candidate;
            String key = switch (Character.UnicodeScript.of(ch)) {
                case ARABIC -> monospace ? "courier new" : "tahoma";
                case THAI -> "tahoma";
                case HEBREW -> monospace ? "courier new" : Fonts.INSTALLED.containsKey("david") ? "david" : "segoe ui";
                case DEVANAGARI, BENGALI, GUJARATI, GURMUKHI, KANNADA, MALAYALAM, ORIYA, TAMIL, TELUGU -> "nirmala ui";
                case HANGUL -> "malgun gothic";
                case KATAKANA, HIRAGANA -> Fonts.INSTALLED.containsKey("meiryo") ? "meiryo" : "yu gothic";
                case HAN -> Fonts.INSTALLED.containsKey("noto sans sc") ? "noto sans sc" : "microsoft yahei";
                default -> "";
            };
            String family = Fonts.INSTALLED.get(key);
            if (family != null) {
                Font font = cache.computeIfAbsent(family, f -> textFont(style, f, logical.getSize2D()));
                if (font.canDisplay(ch)) return font;
            }
            return logical;
        }
    }

    static boolean italic(SvgStyle style) {
        String value = style.get("font-style");
        return "italic".equalsIgnoreCase(value) || "oblique".equalsIgnoreCase(value);
    }

    private static Font textFont(SvgStyle style, String family, float size) {
        int fontStyle = Font.PLAIN;
        String weight = style.get("font-weight");
        if ("bold".equalsIgnoreCase(weight) || style.number("font-weight", 400) >= 600) {
            fontStyle |= Font.BOLD;
        }

        if (italic(style)) {
            fontStyle |= Font.ITALIC;
        }

        Font font = new Font(family, fontStyle, Math.max(1, Math.round(size)));
        // 部分系统的可变字体在 AWT 中只暴露最细的字重。普通正文使用合成粗体补偿，显式细体保持原样。
        if (font.getPSName().endsWith("-Thin") && SvgSystemFont.forFont(font) == null) {
            if (font.isBold() && Fonts.INSTALLED.containsKey("system-ui")) {
                font = new Font(Fonts.INSTALLED.get("system-ui"), fontStyle, font.getSize());
            } else if (!font.isBold() && style.number("font-weight", 400) >= 400) {
                font = font.deriveFont(fontStyle | Font.BOLD);
            }
        }
        return font.getSize2D() == size ? font : font.deriveFont(size);
    }

    private static Rectangle2D layoutText(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                          Viewport viewport, long timeMs, float elementOpacity) {
        SvgTextLayout text = new SvgTextLayout(document, viewport, timeMs, RESOURCES.get().textBudget,
                g == null ? null : g.getTransform());
        return text.layout(node, style, elementOpacity, g);
    }

    /** 独立解析并绘制文字的填充与描边轮廓；同时存在填充、描边且半透明时先在局部缓冲合并后再应用元素透明度。 */
    static void paintTextPart(Graphics2D g, SvgParser.Document document, SvgStyle style,
                              GlyphVector glyphs, SvgSystemFont.Glyphs system, boolean fillOutline,
                              Rectangle2D box, Viewport viewport, float elementOpacity, long timeMs) {
        float opacity = Math.clamp(elementOpacity, 0.0f, 1.0f);
        if (opacity <= 0.0f) return;

        String fillRaw = style.get("fill", "black");
        float fillAlpha = Math.clamp(style.opacity("fill-opacity", 1.0f), 0.0f, 1.0f);
        Paint fillPaint = !"none".equalsIgnoreCase(fillRaw.trim()) && fillAlpha > 0.0f
                ? shapePaint(g, document, style, fillRaw, box, viewport, timeMs) : null;

        String strokeRaw = style.get("stroke", "none");
        float strokeAlpha = Math.clamp(style.opacity("stroke-opacity", 1.0f), 0.0f, 1.0f);
        Paint strokePaint = !"none".equalsIgnoreCase(strokeRaw.trim())
                && viewport.strokeWidth(style) > 0.0f && strokeAlpha > 0.0f
                ? shapePaint(g, document, style, strokeRaw, box, viewport, timeMs) : null;

        if (fillPaint == null && strokePaint == null) return;

        if (strokePaint == null) {
            Composite saved = g.getComposite();
            try {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fillAlpha * opacity));
                g.setPaint(fillPaint);
                if (fillOutline) g.fill(glyphs.getOutline());
                else if (system == null) g.drawGlyphVector(glyphs, 0, 0);
                else if (system.color()) system.paintEmoji(g, false);
                else g.fill(system.outline());
            } finally {
                g.setComposite(saved);
            }
            return;
        }

        AffineTransform savedTransform = g.getTransform();
        SvgSystemFont.Glyphs emoji = system != null && system.color() ? system : null;
        Shape outline = system == null || emoji != null ? glyphs.getOutline() : system.outline();
        Stroke stroke = drawingStroke(g, style, 1.0, outline, viewport);

        if (fillPaint != null && opacity < 0.999f) {
            int[] device = DEVICE.get();
            Rectangle2D canvas = new Rectangle2D.Double(0, 0, device[0], device[1]);
            Shape clipNow = g.getClip();
            Rectangle2D limit = clipNow == null ? canvas
                    : savedTransform.createTransformedShape(clipNow).getBounds2D().createIntersection(canvas);
            Rectangle2D area = shapeBoundsArea(outline, style, viewport, savedTransform, limit);
            if (area.getWidth() < 1.0 || area.getHeight() < 1.0) return;

            BufferedImage isolated = new BufferedImage((int) Math.ceil(area.getWidth()),
                    (int) Math.ceil(area.getHeight()), BufferedImage.TYPE_INT_ARGB);
            Graphics2D ig = isolated.createGraphics();
            try {
                ig.setRenderingHints(g.getRenderingHints());
                ig.translate(-area.getX(), -area.getY());
                ig.transform(savedTransform);
                paintOutline(ig, outline, style, fillPaint, fillAlpha, strokePaint, strokeAlpha, stroke, null, emoji);
            } finally {
                ig.dispose();
            }
            Composite savedComposite = g.getComposite();
            try {
                g.setTransform(new AffineTransform());
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
                g.drawImage(isolated, (int) Math.floor(area.getX()), (int) Math.floor(area.getY()), null);
            } finally {
                g.setTransform(savedTransform);
                g.setComposite(savedComposite);
            }
            return;
        }

        paintOutline(g, outline, style, fillPaint, fillAlpha * opacity, strokePaint, strokeAlpha * opacity, stroke, null, emoji);
    }

    private static void paintOutline(Graphics2D g, Shape outline, SvgStyle style, Paint fillPaint, float fillAlpha,
                                     Paint strokePaint, float strokeAlpha, Stroke stroke, Runnable markers,
                                     SvgSystemFont.Glyphs emoji) {
        Composite savedComposite = g.getComposite();
        Stroke savedStroke = g.getStroke();
        try {
            for (String step : style.paintOrder()) {
                if ("markers".equals(step)) {
                    if (markers != null) markers.run();
                    continue;
                }
                boolean drawStroke = "stroke".equals(step);
                Paint paint = drawStroke ? strokePaint : fillPaint;
                float alpha = drawStroke ? strokeAlpha : fillAlpha;
                if (paint == null || alpha <= 0.0f) continue;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g.setPaint(paint);
                if (drawStroke) g.setStroke(stroke);
                if (emoji != null) emoji.paintEmoji(g, drawStroke);
                else if (drawStroke) g.draw(outline);
                else g.fill(outline);
                if (markers != null || fillAlpha > 0 && strokeAlpha > 0) {
                    SvgClipEdges edges = RESOURCES.get().clipEdges;
                    if (edges != null) edges.painted();
                }
            }
        } finally {
            g.setComposite(savedComposite);
            if (stroke != null) g.setStroke(savedStroke);
        }
    }

    private static void drawImage(Graphics2D g, SvgNode node, SvgStyle style, Viewport viewport, float elementOpacity) {
        FrameResources resources = RESOURCES.get();
        BufferedImage source = resources.image(node.href());
        if (source == null) return;

        Rectangle2D bounds = imageBounds(node, style, viewport, source);
        if (bounds.isEmpty() || !resources.reserveReferenceShape(g, bounds, style, viewport)) return;
        SvgViewBox box = SvgViewBox.image(source.getWidth(), source.getHeight(), node.attribute("preserveAspectRatio"));
        Graphics2D image = (Graphics2D) g.create();
        try {
            if (clipsViewport(style)) image.clip(bounds);
            image.translate(bounds.getX(), bounds.getY());
            if (elementOpacity < 0.999f) image.setComposite(AlphaComposite.SrcOver.derive(elementOpacity));
            image.drawImage(source, box.transform(bounds.getWidth(), bounds.getHeight()), null);
        } finally {
            image.dispose();
        }
    }

    private static Rectangle2D imageBounds(SvgNode node, SvgStyle style, Viewport viewport, BufferedImage source) {
        float width = viewport.length(node, style, "width", Float.NaN);
        float height = viewport.length(node, style, "height", Float.NaN);
        if (Float.isNaN(width)) {
            width = Float.isNaN(height) ? source.getWidth() : height * source.getWidth() / source.getHeight();
        }
        if (Float.isNaN(height)) height = width * source.getHeight() / source.getWidth();
        return new Rectangle2D.Float(viewport.length(node, style, "x", 0), viewport.length(node, style, "y", 0),
                width, height);
    }

    // 只阻止当前引用链内的循环，允许同级实例复用。同一帧的绘制和测量共享位图解码结果。
    private static final class FrameResources {
        private int uses, instanceNodes, useDepth;
        private long instancePixels = 64 * MAX_IMAGE_PIXELS;
        private long liveLayerPixels;
        private long clipPixels = 16 * MAX_IMAGE_PIXELS;
        private SvgClipEdges clipEdges;
        private SvgPaint.StopSampler stops;
        private int dynamicReferences;
        private MarkerContext context;
        private int markerNodes = SvgMarkers.MAX_NODES;
        private long markerPixels = 32 * MAX_IMAGE_PIXELS;
        // 同一帧的引用与包围盒测量共享文字预算，防止 use 扩展反复排版超长文字。
        private final SvgTextLayout.Budget textBudget = new SvgTextLayout.Budget(8 * SvgParser.MAX_TEXT_CHARS);
        private boolean inPattern;
        private final Map<PatternKey, PatternTile> patterns = new HashMap<>();
        private final Map<ResourceKey, SvgFilter.Samples> filters = new HashMap<>();
        private final Set<SvgNode> active = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<String, BufferedImage> images = new HashMap<>();
        private long remaining = MAX_DECODED_PIXELS;

        // 循环引用集合还包含蒙版，不能用它判断当前是否在绘制实例或标记。
        boolean inReference() {
            return useDepth > 0 || context != null;
        }

        // 限制大面积实例与标记反复覆盖整幅图的开销，普通图形不消耗引用预算。
        boolean reserveReferenceShape(Graphics2D g, Shape shape, SvgStyle style, Viewport viewport) {
            if (!inReference()) return true;
            int[] device = DEVICE.get();
            Rectangle2D area = shapeBoundsArea(shape, style, viewport, g.getTransform(),
                    new Rectangle2D.Double(0, 0, device[0], device[1]));
            return area.isEmpty() || reserveReferencePixels((long) area.getWidth() * (long) area.getHeight());
        }

        boolean reserveReferencePixels(long count) {
            if (context == null) {
                if (count > instancePixels) return false;
                instancePixels -= count;
                return true;
            }
            if ((markerPixels -= count) >= 0) return true;
            markerNodes = 0;
            return false;
        }

        int dynamicUses() {
            return (stops == null ? 0 : stops.uses()) + dynamicReferences;
        }

        // 同一帧中按视口复用采样值，静态滤镜记为 null，避免每次引用都遍历整条滤镜链。
        SvgFilter.Samples filterSamples(SvgNode filter, SvgParser.Document document, long timeMs, Viewport viewport) {
            var key = new ResourceKey(filter, viewport.width, viewport.height);
            if (!filters.containsKey(key)) {
                filters.put(key, SKIP_ANIMATION.get() || (document.animations().isEmpty() && Playback.fixed(filter)) ? null
                        : new SvgFilter.Samples(filter, document.rules(), document.animations(), timeMs, viewport.width, viewport.height));
            }
            var samples = filters.get(key);
            if (samples != null) dynamicReferences++;
            return samples;
        }

        BufferedImage image(String href) {
            if (href == null || !href.startsWith("data:")) return null;
            if (images.containsKey(href)) return images.get(href);
            if (remaining <= 0) return null;
            BufferedImage source = decode(href);
            images.put(href, source);
            return source;
        }

        private BufferedImage decode(String href) {
            int comma = href.indexOf(',');
            if (comma < 0) return null;
            ImageReader reader = null;
            try {
                String payload = href.substring(comma + 1);
                byte[] bytes = href.substring(5, comma).contains("base64")
                        ? Base64.getDecoder().decode(payload) : payload.getBytes(StandardCharsets.UTF_8);
                if (bytes.length == 0 || bytes.length > 1024 * 1024) return null;
                try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                    var readers = ImageIO.getImageReaders(stream);
                    if (!readers.hasNext()) return null;
                    reader = readers.next();
                    reader.setInput(stream, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    long pixels = (long) width * height;
                    if (width <= 0 || height <= 0 || width > MAX_IMAGE_SIDE || height > MAX_IMAGE_SIDE
                            || pixels > MAX_IMAGE_PIXELS || pixels > remaining) return null;
                    remaining -= pixels;
                    return reader.read(0);
                }
            } catch (Exception ignored) {
                return null;
            } finally {
                if (reader != null) reader.dispose();
            }
        }
    }

    static Area clipShape(SvgParser.Document document, SvgNode target, SvgStyle style, Viewport viewport, long timeMs) {
        String raw = style.get("clip-path");
        if (raw == null || "none".equalsIgnoreCase(raw)) return null;
        if (target == document.root() && target.viewBox() != null) {
            // 最外层 SVG 是图像盒。先在其逻辑尺寸内计算裁剪，再映回 viewBox，避免重复缩放或平移。
            SvgViewBox.Size size = SvgViewBox.intrinsicSize(target);
            Viewport outer = new Viewport(size.width(), size.height(), viewport.scale);
            Area clip = resolveClipShape(document, target, style, outer, timeMs, raw);
            if (clip == null) return null;
            try {
                clip.transform(target.viewBox().transform(size.width(), size.height()).createInverse());
            } catch (NoninvertibleTransformException ignored) {
                return new Area();
            }
            return clip;
        }
        return resolveClipShape(document, target, style, viewport, timeMs, raw);
    }

    private static Area resolveClipShape(SvgParser.Document document, SvgNode target, SvgStyle style,
                                          Viewport viewport, long timeMs, String raw) {
        if (raw.regionMatches(true, 0, "url(", 0, 4)) {
            SvgNode clip = clipReference(document, style);
            return clip == null ? null : new ClipTraversal(document, timeMs)
                    .resolveClip(clip, target, style, viewport, new AffineTransform(), 0);
        }
        SvgBasicClip basic = SvgBasicClip.parse(raw);
        if (basic == null || target == null) return null;
        if (target == document.root()) return basic.resolve(viewport.bounds(), style);
        if ("view-box".equals(basic.box())) {
            Viewport reference = establishesViewport(target) ? viewport.definition(target) : viewport;
            return basic.resolve(reference.bounds(), style);
        }
        Rectangle2D box = objectBounds(document, target, style, viewport, timeMs, 0, new int[]{SvgParser.MAX_NODES});
        return basic.resolve(box == null ? null : referenceBox(style, viewport, box, basic.box()), style);
    }

    static SvgNode clipReference(SvgParser.Document document, SvgStyle style) {
        String raw = style.get("clip-path");
        if (raw == null || !raw.trim().regionMatches(true, 0, "url(", 0, 4)) return null;
        SvgNode clip = resolve(document, raw);
        return clip != null && "clippath".equals(clip.tag()) ? clip : null;
    }

    // 只计入几何本身，不把描边、滤镜和嵌套裁剪的范围算进包围盒。
    private static Rectangle2D objectBounds(SvgParser.Document document, SvgNode node, SvgStyle style,
                                            Viewport viewport, long timeMs, int depth, int[] remaining) {
        if (depth > MAX_NESTING || --remaining[0] < 0) return null;

        if (node.geometry(style).path() != null) return node.geometry(style).bounds();

        if ("text".equals(node.tag())) return layoutText(null, document, node, style, viewport, timeMs, 1.0f);

        Shape shape = shapeOf(node, viewport, style);
        if (shape != null) return shape.getBounds2D();

        if ("image".equals(node.tag())) {
            BufferedImage source = RESOURCES.get().image(node.href());
            return source == null ? null : imageBounds(node, style, viewport, source);
        }

        boolean use = "use".equals(node.tag());
        SvgNode target = use ? resolve(document, node.href()) : node;
        if (target == null) return null;

        // 当前节点的视口变换已由外层应用，只在进入子视口时映射一次。
        List<SvgNode> children = use ? List.of(target)
                : "switch".equals(target.tag()) ? switchChildren(target) : target.children();
        Rectangle2D result = null;
        for (SvgNode child : children) {
            if (remaining[0] <= 0) break;

            if (SKIP.contains(child.tag()) && !(use && "symbol".equals(child.tag()))) continue;
            if (SvgAnimation.isAnimation(child.tag())) continue;

            SvgStyle childStyle = sample(document, style, child, timeMs, viewport);
            if (!mayDraw(child, childStyle)) continue;

            // 先计算子树的几何边界，再复用它解析原点，避免嵌套 fill-box 重复遍历同一子树。
            boolean animated = applyCssProperties(document, childStyle, timeMs, viewport);
            InstanceViewport instance = null;
            if (establishesViewport(child)) {
                instance = instanceViewport(child, childStyle, use ? node : null, style, viewport);
                if (instance == null) continue;
            }
            Rectangle2D box = objectBounds(document, child, childStyle, instance == null ? viewport : instance.viewport,
                    timeMs, depth + 1, remaining);
            if (box == null) continue;

            if (instance != null) box = instance.mapping.createTransformedShape(box).getBounds2D();
            AffineTransform local = null;
            if (animated || childStyle.get("transform") != null) {
                Rectangle2D reference = referenceBox(childStyle, viewport, usesObjectBox(childStyle) ? box : null);
                local = transform(document, child, childStyle, timeMs, reference, animated);
            }
            local = positioned(child, childStyle, viewport, timeMs, local);
            if (local != null) box = local.createTransformedShape(box).getBounds2D();

            if (result == null) result = box;
            else result.add(box);
        }
        return result;
    }

    private static final class ClipTraversal {
        private final SvgParser.Document document;
        private final long timeMs;
        // 同一次裁剪的所有分支共享展开和测量预算，循环检测只跟踪当前引用链。
        private final Set<SvgNode> active = Collections.newSetFromMap(new IdentityHashMap<>());
        private final int[] boundsRemaining = {SvgParser.MAX_NODES};
        private final SvgTextLayout.Budget clipTextBudget = new SvgTextLayout.Budget(SvgParser.MAX_NODES);
        private int remaining = SvgParser.MAX_NODES;

        ClipTraversal(SvgParser.Document document, long timeMs) {
            this.document = document;
            this.timeMs = timeMs;
        }

        Area resolveClip(SvgNode clip, SvgNode target, SvgStyle style, Viewport viewport,
                         AffineTransform parent, int depth) {
            Area area = new Area();
            if (depth > MAX_NESTING || remaining <= 0 || !active.add(clip)) return area;
            try {
                remaining--;
                Viewport definition = viewport.definition(clip);
                SvgStyle clipStyle = sample(document, null, clip, timeMs, definition);
                if (!clipStyle.displayed()) return null;
                AffineTransform transform = new AffineTransform(parent);
                AffineTransform local = localTransform(document, clip, clipStyle, timeMs, definition);
                if (local != null) transform.concatenate(local);
                if ("objectBoundingBox".equals(clip.attribute("clipPathUnits"))) {
                    if (target == null) return null;
                    Rectangle2D box = target == document.root() ? viewport.bounds()
                            : objectBounds(document, target, style, viewport, timeMs, 0, boundsRemaining);
                    if (box == null || box.isEmpty()) return area;
                    // 先把单位框映射到局部几何边界，再应用裁剪资源自身的变换。百分比仍以定义处视口解析。
                    transform.translate(box.getX(), box.getY());
                    transform.scale(box.getWidth(), box.getHeight());
                }
                for (SvgNode child : clip.children()) {
                    if (remaining <= 0) break;
                    collect(child, clipStyle, area, transform, definition, depth + 1, false);
                }
                intersect(area, clipReference(document, clipStyle), clip, clipStyle, definition, transform, depth);
                return area;
            } finally {
                active.remove(clip);
            }
        }

        private void intersect(Area area, SvgNode nested, SvgNode target, SvgStyle style,
                               Viewport viewport, AffineTransform transform, int depth) {
            // 循环只使闭环的那条引用失效，已经得到的轮廓仍然可用。
            if (nested == null || area.isEmpty() || active.contains(nested)) return;
            Area other = resolveClip(nested, target, style, viewport, transform, depth + 1);
            if (other != null) area.intersect(other);
        }

        private void collect(SvgNode node, SvgStyle parentStyle, Area destination, AffineTransform parent,
                             Viewport viewport, int depth, boolean viaUse) {
            if (depth > MAX_NESTING || remaining <= 0) return;
            remaining--;

            SvgStyle style = sample(document, parentStyle, node, timeMs, viewport);
            if (!style.displayed() || !passesConditions(node)) return;

            AffineTransform current = parent;
            AffineTransform local = localTransform(document, node, style, timeMs, viewport);
            if (local != null) {
                current = new AffineTransform(parent);
                current.concatenate(local);
            }

            // 只对当前节点的贡献求交，不能裁掉已经合并的兄弟图形。
            SvgNode nested = clipReference(document, style);
            Area area = nested == null ? destination : new Area();
            if (!viaUse && "use".equals(node.tag())) {
                SvgNode target = resolve(document, node.href());
                if (target == null) return;
                collect(target, style, area, current, viewport, depth + 1, true);
            } else {
                boolean text = "text".equals(node.tag());
                Shape shape;
                if (text) {
                    // 单位包围盒里的字号通常小于 1，须在映射后的尺度上度量字距。
                    double det = current.getDeterminant();
                    if (!Double.isFinite(det) || det == 0) return;
                    SvgTextLayout textLayout = new SvgTextLayout(document, viewport, timeMs, clipTextBudget, current);
                    shape = textLayout.layout(node, style, 1, null) == null ? null : textLayout.outline();
                } else {
                    shape = style.visible() ? shapeOf(node, viewport, style) : null;
                }
                if (shape != null) {
                    if (!text && !allowPathSegments(node.geometry(style).segments())) return;
                    Shape ruled = windingShape(shape, style, "clip-rule");
                    area.add(new Area(current.createTransformedShape(ruled)));
                }
            }

            if (nested != null && !area.isEmpty()) {
                intersect(area, nested, node, style, viewport, current, depth);
                destination.add(area);
            }
        }
    }

    private static BufferedImage applyMask(SvgParser.Document document, SvgNode target, SvgStyle targetStyle,
                                           String reference, BufferedImage content, Rectangle2D clipBounds,
                                           AffineTransform layerTransform, Viewport viewport, int depth, long timeMs) {
        SvgNode maskNode = resolve(document, reference);
        if (maskNode == null || !"mask".equals(maskNode.tag()) || depth >= MAX_NESTING) {
            return content;
        }

        Set<SvgNode> active = RESOURCES.get().active;
        int[] pixels = ((DataBufferInt) content.getRaster().getDataBuffer()).getData();
        if (active.contains(maskNode)) return content;

        int[] applies = MASK_APPLIES.get();
        if (++applies[0] > MAX_MASK_APPLICATIONS) {
            return content;
        }

        // 蒙版区域默认相对于目标包围盒，内容默认使用当前用户坐标系。两者独立解析。
        boolean regionInBox = !"userSpaceOnUse".equals(maskNode.attribute("maskUnits"));
        boolean contentInBox = "objectBoundingBox".equals(maskNode.attribute("maskContentUnits"));
        Rectangle2D box = regionInBox || contentInBox
                ? objectBounds(document, target, targetStyle, viewport, timeMs, depth, new int[]{SvgParser.MAX_NODES}) : null;

        Viewport definition = viewport.definition(maskNode);
        Viewport basis = regionInBox ? new Viewport(1, 1, viewport.scale) : definition;
        SvgStyle style = sample(document, null, maskNode, timeMs, definition);
        if (!style.displayed()) return content;
        double x = basis.length(maskNode, style, "x", -0.1 * basis.width);
        double y = basis.length(maskNode, style, "y", -0.1 * basis.height);
        double width = basis.length(maskNode, style, "width", 1.2 * basis.width);
        double height = basis.length(maskNode, style, "height", 1.2 * basis.height);
        if (width <= 0 || height <= 0 || ((regionInBox || contentInBox) && (box == null || box.isEmpty()))) {
            Arrays.fill(pixels, 0);
            return content;
        }

        if (regionInBox) {
            x = box.getX() + x * box.getWidth();
            y = box.getY() + y * box.getHeight();
            width *= box.getWidth();
            height *= box.getHeight();
        }

        int[] savedDevice = DEVICE.get().clone();
        DEVICE.get()[0] = content.getWidth();
        DEVICE.get()[1] = content.getHeight();

        BufferedImage mask = new BufferedImage(content.getWidth(), content.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = mask.createGraphics();
        boolean alphaOnly;
        active.add(maskNode);
        try {
            mg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            mg.setComposite(AlphaComposite.Clear);
            mg.fillRect(0, 0, content.getWidth(), content.getHeight());
            mg.setComposite(AlphaComposite.SrcOver);

            // 蒙版区域按设备像素取整，内部图形仍使用原始用户坐标和抗锯齿。
            AffineTransform matrix = AffineTransform.getTranslateInstance(-clipBounds.getX(), -clipBounds.getY());
            matrix.concatenate(layerTransform);
            Rectangle2D region = new Rectangle2D.Double(x, y, width, height);
            Rectangle2D pixelsRegion = SvgClipEdges.deviceRect(matrix, region, false);
            if (pixelsRegion != null) mg.clip(pixelsRegion);
            mg.setTransform(matrix);
            if (pixelsRegion == null) mg.clip(region);
            if (contentInBox) {
                mg.translate(box.getX(), box.getY());
                mg.scale(box.getWidth(), box.getHeight());
            }
            String mode = targetStyle.get("mask-mode", "match-source");
            alphaOnly = "alpha".equals(mode) || "match-source".equals(mode) && "alpha".equals(style.get("mask-type"));
            for (SvgNode child : maskNode.children()) {
                draw(mg, document, child, style, timeMs, depth + 1, definition, null);
            }
        } finally {
            active.remove(maskNode);
            mg.dispose();
            DEVICE.get()[0] = savedDevice[0];
            DEVICE.get()[1] = savedDevice[1];
        }
        // 模糊滤镜可能返回预乘颜色，此时三个颜色通道也要乘以相同的蒙版系数。
        boolean premultiplied = content.isAlphaPremultiplied();
        boolean linear = "linearRGB".equalsIgnoreCase(style.get("color-interpolation"));
        int[] maskPixels = ((DataBufferInt) mask.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < pixels.length; i++) {
            int src = pixels[i];
            if ((src >>> 24) == 0) continue;

            int msk = maskPixels[i];
            // 默认蒙版按亮度加权，再乘蒙版和内容的透明度。显式 alpha 蒙版忽略颜色。
            int r = msk >> 16 & 255, g = msk >> 8 & 255, b = msk & 255;
            int luminance = alphaOnly ? 255 : linear
                    ? (int) Math.round(255 * (.2126 * LinearRgb.decode(r) + .7152 * LinearRgb.decode(g) + .0722 * LinearRgb.decode(b)))
                    : (2126 * r + 7152 * g + 722 * b + 5000) / 10000;
            int factor = (msk >>> 24) * luminance;
            if (factor == 65025) continue;
            if (factor == 0) {
                pixels[i] = 0;
                continue;
            }
            int outAlpha = maskedChannel(src >>> 24, factor);
            int rgb = premultiplied
                    ? maskedChannel(src >> 16 & 255, factor) << 16 | maskedChannel(src >> 8 & 255, factor) << 8
                      | maskedChannel(src & 255, factor)
                    : src & 0x00ffffff;
            pixels[i] = outAlpha << 24 | rgb;
        }
        return content;
    }

    private static int maskedChannel(int value, int factor) {
        return (value * factor + 32512) / 65025;
    }

    static SvgNode resolve(SvgParser.Document document, String reference) {
        return document.root().resolve(reference);
    }
}
