package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;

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
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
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

public final class SvgRenderer {

    static final Set<String> SKIP = Set.of(
            "defs", "style", "title", "desc", "metadata", "clippath", "mask", "filter",
            "lineargradient", "radialgradient", "pattern", "marker", "symbol", "script", "foreignobject"
    );

    static final Set<String> CONTAINERS = Set.of("g", "a", "switch", "svg", "symbol");
    private static final String SVG11_FEATURE_PREFIX = "http://www.w3.org/TR/SVG11/feature#";
    private static final Set<String> SUPPORTED_SVG11_FEATURES = Set.of(
            "SVG", "SVG-static", "CoreAttribute", "Structure", "BasicStructure",
            "ConditionalProcessing", "Image", "Style", "ViewportAttribute", "Shape",
            "Text", "BasicText", "PaintAttribute", "BasicPaintAttribute", "OpacityAttribute",
            "GraphicsAttribute", "BasicGraphicsAttribute", "Clip", "BasicClip", "Mask",
            "Filter", "BasicFilter", "Gradient", "Pattern", "Animation", "XlinkAttribute"
    );
    private static final float MAX_BOX = 8192.0f;
    static final int MAX_NESTING = 40;
    private static final int MAX_IMAGE_SIDE = 1024;
    private static final int MAX_RASTER_SIDE = 1024;
    private static final long MAX_IMAGE_PIXELS = 1048576L;
    private static final long MAX_DECODED_PIXELS = 4 * MAX_IMAGE_PIXELS;
    // 只计同时存活的嵌套离屏缓冲，同级图层合成后立即归还预算。
    private static final long MAX_LIVE_LAYER_PIXELS = 12 * MAX_IMAGE_PIXELS;
    static final int MAX_USE_EXPANSIONS = 4096;
    private static final int MAX_MASK_APPLICATIONS = 64;
    private static final int MAX_PATTERNS = 32;
    private static final int MAX_DASH_STEPS_PER_STROKE = 8192;
    private static final int MAX_DASH_STEPS_PER_FRAME = 65536;
    // 单帧路径段绘制预算，防止 <use>/<pattern>/<clipPath> 反复展开大型复杂路径耗尽光栅线程。
    private static final int MAX_PATH_SEGMENTS_PER_FRAME = 32768;

    private record ResourceKey(SvgNode node, double viewportWidth, double viewportHeight) {}
    private record PatternKey(SvgNode node, double viewportWidth, double viewportHeight,
                              double x, double y, double width, double height) {}
    private record PatternTile(Paint paint, boolean dynamic) {}

    private static final ThreadLocal<int[]> DASH_STEPS = new ThreadLocal<>();
    private static final ThreadLocal<FrameResources> RESOURCES = ThreadLocal.withInitial(FrameResources::new);
    private static final ThreadLocal<int[]> USE_EXPANSIONS = ThreadLocal.withInitial(() -> new int[1]);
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
        return new BufferedImage(Math.clamp(width, 1, MAX_RASTER_SIDE), Math.clamp(height, 1, MAX_RASTER_SIDE),
                BufferedImage.TYPE_INT_ARGB);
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
            if ("use".equals(node.tag()) || SvgAnimation.isAnimation(node.tag())) return false;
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

        // 命中缓存时也要扣除引用、蒙版、虚线、路径段与滤镜预算，不能改变后续节点的渲染预算。
        private record Budget(int uses, int masks, int dashes, int pathSegments, int filterPrimitives, long filterPixelOps) {
            static Budget current() {
                SvgFilter.Budget filter = SvgFilter.currentBudget();
                return new Budget(USE_EXPANSIONS.get()[0], MASK_APPLIES.get()[0], DASH_STEPS.get()[0],
                        PATH_SEGMENTS.get()[0], filter == null ? 0 : filter.primitives(),
                        filter == null ? 0L : filter.pixelOps());
            }

            void restore() {
                USE_EXPANSIONS.get()[0] = uses;
                MASK_APPLIES.get()[0] = masks;
                DASH_STEPS.get()[0] = dashes;
                PATH_SEGMENTS.get()[0] = pathSegments;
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
        if (!skipAnimation && document.animated()) RESOURCES.get().stops = new SvgPaint.StopSampler(timeMs);
        USE_EXPANSIONS.get()[0] = 0;
        MASK_APPLIES.get()[0] = 0;
        PATH_SEGMENTS.get()[0] = 0;

        int safeWidth = image.getWidth();
        int safeHeight = image.getHeight();

        DEVICE.get()[0] = safeWidth;
        DEVICE.get()[1] = safeHeight;
        Graphics2D g = image.createGraphics();
        DASH_STEPS.set(new int[1]);
        SvgFilter.beginFrame();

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
            drawEffected(g, document, root, "svg", style, timeMs, 0, viewport, rootAnimated ? null : playback, true, 1);
        } finally {
            SvgFilter.endFrame();
            SKIP_ANIMATION.remove();
            DEVICE.remove();
            DASH_STEPS.remove();
            RESOURCES.remove();
            g.dispose();
        }
        return image;
    }

    // 同一帧的局部纹理共用引用展开、蒙版、虚线和滤镜预算，分层不能放大单帧工作量。
    static void rasterPass(Runnable paint) {
        if (DASH_STEPS.get() != null) {
            paint.run();
            return;
        }

        USE_EXPANSIONS.get()[0] = 0;
        MASK_APPLIES.get()[0] = 0;
        PATH_SEGMENTS.get()[0] = 0;
        DASH_STEPS.set(new int[1]);
        SvgFilter.beginFrame();

        try {
            paint.run();
        } finally {
            SvgFilter.endFrame();
            SKIP_ANIMATION.remove();
            DEVICE.remove();
            DASH_STEPS.remove();
            RESOURCES.remove();
        }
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
        });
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
        Rectangle2D bounds() {
            return new Rectangle2D.Double(0, 0, width, height);
        }

        double diagonal() {
            return Math.hypot(width, height) / Math.sqrt(2.0);
        }

        double lengthBasis(String key) {
            return switch (key) {
                case "x", "x1", "x2", "cx", "dx", "rx", "width" -> width;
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
            measureNode(child, rootStyle, identity, accumulator, 0, viewport);
        }
        return accumulator[0];
    }

    private static void measureNode(SvgNode node, SvgStyle parentStyle, AffineTransform parent,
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
        AffineTransform local = style.readTransform(node);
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

        List<SvgNode> children = "switch".equals(tag) ? switchChildren(node) : node.children();
        for (SvgNode child : children) {
            measureNode(child, style, current, accumulator, depth + 1, viewport);
        }
    }

    static boolean hasSmilAnimation(SvgNode node) {
        return !node.children().isEmpty() && !SKIP_ANIMATION.get() && SvgAnimation.animated(node);
    }

    private static SvgStyle sample(SvgParser.Document document, SvgStyle parent, SvgNode node,
                                   long timeMs, Viewport viewport) {
        return SvgStyle.sampled(parent, node, document.rules(), timeMs, hasSmilAnimation(node) ? viewport::lengthBasis : null);
    }

    static AffineTransform localTransform(SvgParser.Document document, SvgNode node, SvgStyle style,
                                          long timeMs, Viewport viewport) {
        return applyCssAnimation(document, style, timeMs, style.readTransform(node), viewport);
    }

    private static AffineTransform applyCssAnimation(SvgParser.Document document, SvgStyle style, long timeMs,
                                                     AffineTransform local, Viewport viewport) {
        String shorthand = style.get("animation");
        if (!SKIP_ANIMATION.get() && shorthand != null) {
            var animation = document.animations().get(shorthand);
            if (animation != null) local = animation.apply(style, timeMs, local, viewport.diagonal());
        }
        return local;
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
                    if (clipsViewport(style)) nested.clip(instance.clip);
                    nested.transform(instance.mapping);
                    drawEffected(nested, document, node, node.tag(), style, timeMs, depth, instance.viewport, null, false, groupOpacity);
                } finally {
                    nested.dispose();
                }
            }
        } else {
            drawEffected(g, document, node, node.tag(), style, timeMs, depth, viewport, playback, false, groupOpacity);
        }

        g.setTransform(savedTransform);
        g.setComposite(savedComposite);
    }

    /** 判断元素是否满足 SVG 条件处理属性（requiredExtensions / requiredFeatures / systemLanguage）。 */
    static boolean passesConditions(SvgNode node) {
        if (node == null) return false;
        // 当前独立渲染器不支持外部 XML 扩展，只要声明了 requiredExtensions 均按不满足处理。
        if (node.attribute("requiredExtensions") != null) {
            return false;
        }
        String features = node.attribute("requiredFeatures");
        if (features != null && !supportsFeatures(features)) {
            return false;
        }
        String languages = node.attribute("systemLanguage");
        if (languages != null && !matchesSystemLanguage(languages)) {
            return false;
        }
        return true;
    }

    private static boolean supportsFeatures(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;
        for (String token : trimmed.split("\\s+")) {
            if (token.startsWith(SVG11_FEATURE_PREFIX)) {
                if (!SUPPORTED_SVG11_FEATURES.contains(token.substring(SVG11_FEATURE_PREFIX.length()))) {
                    return false;
                }
            } else if (!"org.w3c.svg".equals(token) && !"org.w3c.svg.static".equals(token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesSystemLanguage(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;
        Locale locale = Locale.getDefault();
        String fullTag = locale.toLanguageTag().toLowerCase(Locale.ROOT);
        String lang = locale.getLanguage().toLowerCase(Locale.ROOT);
        String country = locale.getCountry().toLowerCase(Locale.ROOT);
        String langCountry = !lang.isEmpty() && !country.isEmpty() ? lang + "-" + country : fullTag;
        for (String part : trimmed.split(",")) {
            String tag = part.trim().toLowerCase(Locale.ROOT);
            if (tag.isEmpty()) continue;
            if (languageMatches(fullTag, tag) || languageMatches(langCountry, tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean languageMatches(String current, String requested) {
        return current.equals(requested) || current.startsWith(requested + "-");
    }

    /** 按文档顺序选择 <switch> 中第一个满足条件处理属性的可渲染子元素；display/visibility 不影响选择结果。 */
    static SvgNode selectSwitchChild(SvgNode node) {
        for (SvgNode child : node.children()) {
            if (SKIP.contains(child.tag()) || SvgAnimation.isAnimation(child.tag())) continue;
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
        return style.displayed() && passesConditions(node)
                && (style.visible() || CONTAINERS.contains(tag)
                || "use".equals(tag) || "text".equals(tag));
    }

    /** 统一处理节点（含根 <svg>）的 clip-path、opacity、mask 与 filter 合成效果。 */
    private static void drawEffected(Graphics2D g, SvgParser.Document document, SvgNode node, String tag,
                                     SvgStyle style, long timeMs, int depth, Viewport viewport,
                                     Playback playback, boolean rootNode, float groupOpacity) {
        if (!mayDraw(node, style)) return;
        Shape clip = clipShape(document, node, style, viewport, timeMs);
        Shape savedClip = clip == null ? null : g.getClip();
        if (clip != null) {
            g.clip(clip);
        }

        AffineTransform savedTransform = g.getTransform();
        Composite savedComposite = g.getComposite();
        try {
            boolean containerOrUse = CONTAINERS.contains(tag) || "use".equals(tag);
            float opacity = groupOpacity * style.opacity("opacity", 1.0f);
            if (opacity == 0) {
                return;
            }

            String filterRef = style.get("filter");
            String maskRef = style.get("mask");
            boolean hasFilter = filterRef != null && !"none".equalsIgnoreCase(filterRef.trim());
            boolean hasMask = maskRef != null && !"none".equalsIgnoreCase(maskRef.trim());
            // 只有一个子组时，中间没有兄弟图形参与混合，连续透明度可在最内层一次合成。
            if (opacity < 1 && !hasMask && !hasFilter && "g".equals(tag) && depth < MAX_NESTING
                    && node.children().size() == 1 && "g".equals(node.children().getFirst().tag())) {
                drawElement(g, document, node.children().getFirst(), style, timeMs, depth + 1, viewport,
                        playback, null, opacity);
                return;
            }
            // 同时存在填充与描边的半透明图形必须先合成为单层再应用元素 opacity，避免重叠区域透明度翻倍并混色。
            boolean shapeOpacityLayer = !containerOrUse && opacity < 0.999f && hasFillAndStroke(tag, style, viewport);
            // 文字片段可能重叠，先合成所有片段再应用 text 的透明度。单段纯文字仍直接绘制。
            boolean textOpacityLayer = opacity < 0.999f && "text".equals(tag)
                    && node.children().stream().anyMatch(child -> child.isTextElement() || child.tail() != null);
            boolean needsOpacityLayer = (containerOrUse && opacity < 0.999f) || shapeOpacityLayer || textOpacityLayer;
            boolean needsLayer = hasFilter || hasMask || needsOpacityLayer;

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
            SvgNode filter = hasFilter ? resolve(document, filterRef) : null;
            LocalFilterPlan localFilter = null;
            if (filter != null) {
                boolean axisUniform = isUniformPositiveAxisAligned(ct);
                if (axisUniform && clipNow == null) {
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
                        if (!hasMask && !needsOpacityLayer) {
                            paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                            return;
                        }
                    }
                }
            }
            if (filter == null && !hasMask && shapeOpacityLayer) {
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
                    if (!hasMask && !needsOpacityLayer) {
                        paintContent(g, document, node, tag, style, timeMs, depth, viewport, opacity, playback, rootNode);
                        return;
                    }
                    if (!hasMask && shapeOpacityLayer) {
                        area = shapeArea(node, style, viewport, ct, area);
                        if (area.getWidth() < 1.0 || area.getHeight() < 1.0) return;
                    }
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
                long areaPixels = (long) Math.ceil(area.getWidth()) * (long) Math.ceil(area.getHeight());
                long reserved = hasMask ? 2 * areaPixels : areaPixels;
                if (localFilter != null) reserved += (long) localFilter.width * localFilter.height;
                if (resources.liveLayerPixels + reserved > MAX_LIVE_LAYER_PIXELS) return;
                resources.liveLayerPixels += reserved;
                try {
                    effected = renderLayer(g, document, node, style, timeMs, depth, viewport, area,
                            filter, samples, localFilter, hasMask ? maskRef : null, rootNode);
                } finally {
                    resources.liveLayerPixels -= reserved;
                }
                // 只缓存未引用动态渐变、图案或滤镜的图层。
                if (record && resources.dynamicUses() == dynamicUses) {
                    playback.remember(node, effected, before);
                }
            }
            g.setTransform(new AffineTransform());
            // 整组只混合一次，避免为透明度再复制一张同尺寸的中间纹理。
            g.setComposite(opacity < 0.999f ? AlphaComposite.SrcOver.derive(opacity) : AlphaComposite.SrcOver);
            g.drawImage(effected, (int) Math.floor(area.getX()), (int) Math.floor(area.getY()), null);
        } finally {
            g.setTransform(savedTransform);
            g.setComposite(savedComposite);
            if (clip != null) g.setClip(savedClip);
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

        // 将源几何并入局部缓冲，避免被 feOffset/模糊移入可见区域的像素提前丢失；
        // 再与可见视口和源几何并集求交，防止超大滤镜区导致缓冲失控。
        Rectangle2D scope = expandedObj != null ? visibleLocal.createUnion(expandedObj) : visibleLocal;
        Rectangle2D desired = expandedObj != null ? region.createUnion(expandedObj) : region;
        Rectangle2D bounded = desired.createIntersection(scope);
        if (bounded.getWidth() <= 0.0 || bounded.getHeight() <= 0.0) {
            return null;
        }

        double rawW = bounded.getWidth() * sx;
        double rawH = bounded.getHeight() * sy;
        if (rawW > MAX_RASTER_SIDE) sx *= MAX_RASTER_SIDE / rawW;
        if (rawH > MAX_RASTER_SIDE) sy *= MAX_RASTER_SIDE / rawH;
        if (!(sx > 0.0 && sy > 0.0) || !Double.isFinite(sx) || !Double.isFinite(sy)) return null;

        double px0 = Math.floor(bounded.getMinX() * sx);
        double py0 = Math.floor(bounded.getMinY() * sy);
        double px1 = Math.ceil(bounded.getMaxX() * sx);
        double py1 = Math.ceil(bounded.getMaxY() * sy);
        int width = Math.clamp((int) (px1 - px0), 1, MAX_RASTER_SIDE);
        int height = Math.clamp((int) (py1 - py0), 1, MAX_RASTER_SIDE);
        Rectangle2D snapped = new Rectangle2D.Double(px0 / sx, py0 / sy, width / sx, height / sy);
        return new LocalFilterPlan(width, height, (float) sx, (float) sy, objectBox, snapped);
    }

    private static BufferedImage renderLayer(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                             long timeMs, int depth, Viewport viewport, Rectangle2D area,
                                             SvgNode filter, SvgFilter.Samples samples, LocalFilterPlan localFilter,
                                             String maskRef, boolean rootNode) {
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
                paintContent(fg, document, node, node.tag(), style, timeMs, depth, viewport, 1.0f, null, rootNode);
            } finally {
                fg.dispose();
                DEVICE.get()[0] = savedDevice[0];
                DEVICE.get()[1] = savedDevice[1];
            }

            BufferedImage filtered = SvgFilter.apply(filter, local, localFilter.objectBounds, viewport.bounds(),
                    localFilter.bufferRect, localFilter.scaleX, localFilter.scaleY, document.rules(), samples);

            layer = new BufferedImage((int) Math.ceil(area.getWidth()), (int) Math.ceil(area.getHeight()),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D lg = layer.createGraphics();
            try {
                lg.setRenderingHints(g.getRenderingHints());
                lg.translate(-area.getX(), -area.getY());
                lg.transform(g.getTransform());
                lg.translate(localFilter.bufferRect.getX(), localFilter.bufferRect.getY());
                lg.scale(1.0 / localFilter.scaleX, 1.0 / localFilter.scaleY);
                lg.drawImage(filtered, 0, 0, null);
            } finally {
                lg.dispose();
            }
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
                paintContent(lg, document, node, node.tag(), style, timeMs, depth, viewport, 1.0f, null, rootNode);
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

    /** 判断图形节点是否同时存在可见填充与可见描边。 */
    static boolean hasFillAndStroke(String tag, SvgStyle style, Viewport viewport) {
        if ("text".equals(tag) || "image".equals(tag) || CONTAINERS.contains(tag) || "use".equals(tag)) {
            return false;
        }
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
            transform.translate(viewport.length(node, style, "x", 0), viewport.length(node, style, "y", 0));
            node = resolve(document, node.href());
            if (node == null || SvgAnimation.animated(node)) return canvas;
            style = SvgStyle.of(style, node, document.rules(), Map.of());
            if (style.readTransform(node) != null) return canvas;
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

            Set<SvgNode> active = RESOURCES.get().active;
            int[] expansions = USE_EXPANSIONS.get();
            if (expansions[0] >= MAX_USE_EXPANSIONS || !active.add(target)) return;
            expansions[0]++;
            AffineTransform saved = g.getTransform();
            try {
                g.translate(viewport.length(node, style, "x", 0), viewport.length(node, style, "y", 0));
                if (establishesViewport(target)) {
                    drawElement(g, document, target, style, timeMs, depth + 1, viewport, null, node, 1);
                } else {
                    draw(g, document, target, style, timeMs, depth + 1, viewport, null);
                }
            } finally {
                g.setTransform(saved);
                active.remove(target);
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
        if (shape == null) {
            for (SvgNode child : node.children()) {
                draw(g, document, child, style, timeMs, depth + 1, viewport, playback);
            }
            return;
        }
        if (!allowPathSegments(node.pathSegments())) return;
        paintShape(g, document, style, shape, elementOpacity, node.pathLengthScale(shape), viewport, timeMs);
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

    private static Paint shapePaint(SvgParser.Document document, SvgStyle style, String raw, Rectangle2D bounds,
                                    Viewport viewport, long timeMs) {
        SvgNode root = document == null ? null : document.root();
        String id = SvgPaint.innerId(raw);
        SvgNode pattern = root == null || id == null ? null : root.index().get(id);
        // 图案内可以引用渐变，但不继续展开嵌套图案，避免循环引用和图块数量膨胀。
        if (pattern == null || !"pattern".equals(pattern.tag()) || RESOURCES.get().inPattern) {
            return SvgPaint.of(root, style, raw, bounds, viewport.width, viewport.height,
                    pattern == null ? null : RESOURCES.get().stops);
        }

        FrameResources resources = RESOURCES.get();
        List<SvgNode> chain = patternChain(root, pattern);

        SvgViewBox viewBox = patternViewBox(chain);
        boolean tileInBox = !"userSpaceOnUse".equals(patternAttribute(chain, "patternUnits"));
        boolean contentInBox = viewBox == null
                && "objectBoundingBox".equals(patternAttribute(chain, "patternContentUnits"));
        boolean needsBox = tileInBox || contentInBox;
        if (needsBox && (bounds == null || bounds.isEmpty()
                || !Double.isFinite(bounds.getX() + bounds.getY() + bounds.getWidth() + bounds.getHeight()))) return null;

        // 仅相对图块的锚点依赖目标位置。相对内容只需按目标宽高区分缓存。
        PatternKey key = new PatternKey(pattern, viewport.width, viewport.height,
                tileInBox ? bounds.getX() : 0, tileInBox ? bounds.getY() : 0,
                needsBox ? bounds.getWidth() : 0, needsBox ? bounds.getHeight() : 0);
        PatternTile cached = resources.patterns.get(key);
        if (cached != null) {
            if (cached.dynamic()) resources.dynamicReferences++;
            return cached.paint();
        }
        if (resources.patterns.size() >= MAX_PATTERNS) return null;

        // 继承的动画和图案内引用的动态渐变都要传递给复用该图块的每个图层。
        int before = resources.dynamicUses();
        if (!SKIP_ANIMATION.get() && chain.stream().anyMatch(node -> !Playback.fixed(node))) {
            resources.dynamicReferences++;
        }
        resources.inPattern = true;
        try {
            Paint tile = patternTile(document, chain, style.rules(), viewport, timeMs, bounds, viewBox, tileInBox, contentInBox);
            resources.patterns.put(key, new PatternTile(tile, before != resources.dynamicUses()));
            return tile;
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
        for (SvgNode node : chain) {
            for (SvgNode child : node.children()) {
                if (!SKIP.contains(child.tag()) && !SvgAnimation.isAnimation(child.tag())) {
                    return node;
                }
            }
        }
        return null;
    }

    private static double patternLength(List<SvgNode> chain, List<SvgStyle> styles, Viewport basis, String key) {
        for (int i = 0; i < chain.size(); i++) {
            SvgNode node = chain.get(i);
            SvgStyle style = styles.get(i);
            String raw = style.get(key);
            if (raw == null) raw = node.attribute(key);
            if (raw != null) {
                return basis.length(node, style, key, 0);
            }
        }
        return 0;
    }

    // 在纹理采样时变换整个平铺坐标系，图块原点和间距随内容一起变换。
    private record TransformedPattern(TexturePaint tile, AffineTransform transform) implements Paint {
        @Override
        public PaintContext createContext(ColorModel cm, Rectangle deviceBounds, Rectangle2D userBounds,
                                          AffineTransform xform, RenderingHints hints) {
            AffineTransform mapping = new AffineTransform(xform);
            mapping.concatenate(transform);
            return tile.createContext(cm, deviceBounds, userBounds, mapping, hints);
        }

        @Override
        public int getTransparency() {
            return tile.getTransparency();
        }
    }

    // 将简单图案绘制一次，交给 AWT 平铺，避免按整个画布逐个展开网点。
    private static Paint patternTile(SvgParser.Document document, List<SvgNode> chain, List<SvgStyle.Rule> rules,
                                     Viewport outerViewport, long timeMs, Rectangle2D bounds,
                                     SvgViewBox box, boolean tileInBox, boolean contentInBox) {
        SvgNode contentOwner = patternContentOwner(chain);
        if (contentOwner == null || contentOwner.children().size() > 64) return null;

        Viewport basis = tileInBox ? new Viewport(1, 1, outerViewport.scale) : outerViewport;
        List<SvgStyle> styles = new ArrayList<>(chain.size());
        for (SvgNode node : chain) {
            styles.add(document != null
                    ? sample(document, null, node, timeMs, basis)
                    : SvgStyle.definition(node, rules));
        }
        AffineTransform local = null;
        for (int i = 0; i < chain.size(); i++) {
            SvgNode node = chain.get(i);
            SvgStyle nodeStyle = styles.get(i);
            local = document != null
                    ? localTransform(document, node, nodeStyle, timeMs, basis)
                    : nodeStyle.readTransform(node);
            if (local != null || nodeStyle.get("transform") != null) break;
        }
        double w = patternLength(chain, styles, basis, "width");
        double h = patternLength(chain, styles, basis, "height");
        double x = patternLength(chain, styles, basis, "x");
        double y = patternLength(chain, styles, basis, "y");
        // 无 viewBox 时，子坐标从图块的 (x, y) 起算。锚点已定位原点，栅格化时不再减去 x/y。
        // 参见 SVG 2 图块原点示例 https://www.w3.org/TR/SVG2/pservers.html#Patterns
        Rectangle2D anchor = new Rectangle2D.Double(x, y, w, h);
        AffineTransform mapping = new AffineTransform();
        if (tileInBox) {
            mapping.translate(bounds.getX(), bounds.getY());
            mapping.scale(bounds.getWidth(), bounds.getHeight());
            w *= bounds.getWidth();
            h *= bounds.getHeight();
        }
        if (!(w >= 0.01 && h >= 0.01 && w <= MAX_BOX && h <= MAX_BOX) || !Double.isFinite(x + y)) return null;
        if (local != null) mapping.concatenate(local);
        double determinant = mapping.getDeterminant();
        if (determinant == 0 || !Double.isFinite(determinant)
                || !Double.isFinite(mapping.getTranslateX() + mapping.getTranslateY())) return null;
        if (box != null && (box.width() <= 0 || box.height() <= 0)) return null;

        // 按变换后的两条边取样，保留逻辑图块尺寸用于内容布局。
        double sampleWidth = anchor.getWidth() * Math.hypot(mapping.getScaleX(), mapping.getShearY());
        double sampleHeight = anchor.getHeight() * Math.hypot(mapping.getShearX(), mapping.getScaleY());
        int width = Math.min(256, Math.max(1, (int) Math.ceil(sampleWidth)));
        int height = Math.min(256, Math.max(1, (int) Math.ceil(sampleHeight)));

        BufferedImage tile = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = tile.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            double sx = width / w, sy = height / h;
            g.scale(sx, sy);

            Viewport contentViewport = outerViewport;
            if (box != null) {
                // 按图块的逻辑尺寸对齐 viewBox，避免纹理分辨率上限改变宽高比和裁剪位置。
                AffineTransform viewTransform = box.transform(w, h);
                g.transform(viewTransform);
                float scale = (float) Math.min(sx * viewTransform.getScaleX(), sy * viewTransform.getScaleY());
                contentViewport = new Viewport(box.width(), box.height(), scale);
            } else if (contentInBox) {
                // 图块原点已由 TexturePaint 的锚点确定，归一化子坐标按目标尺寸换算。
                g.scale(bounds.getWidth(), bounds.getHeight());
                float scale = (float) Math.min(sx * bounds.getWidth(), sy * bounds.getHeight());
                contentViewport = new Viewport(1, 1, scale);
            }
            // 图案内容沿用提供子元素的定义节点样式，避免跨 href 引用污染 CSS 继承链。
            int contentIndex = chain.indexOf(contentOwner);
            SvgStyle contentParent = document != null && hasSmilAnimation(contentOwner) && contentViewport != basis
                    ? sample(document, null, contentOwner, timeMs, contentViewport)
                    : styles.get(contentIndex);
            int[] remaining = {64};
            for (SvgNode child : contentOwner.children()) {
                drawPatternNode(g, document, child, contentParent, rules, timeMs, contentViewport, width, height, 0, remaining);
            }
        } finally {
            g.dispose();
        }
        TexturePaint texture = new TexturePaint(tile, anchor);
        return mapping.isIdentity() ? texture : new TransformedPattern(texture, mapping);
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
                : style.readTransform(child);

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
        if (shape == null || !allowPathSegments(child.pathSegments())) return;

        Graphics2D part = (Graphics2D) g.create();
        try {
            if (transform != null) part.transform(transform);
            if (childOpacity < 0.999f && hasFillAndStroke(child.tag(), style, viewport)) {
                BufferedImage isolated = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D ig = isolated.createGraphics();
                try {
                    ig.setRenderingHints(part.getRenderingHints());
                    ig.setTransform(part.getTransform());
                    paintShape(ig, document, style, shape, 1.0f, child.pathLengthScale(shape), viewport, timeMs);
                } finally {
                    ig.dispose();
                }
                part.setTransform(new AffineTransform());
                part.setComposite(AlphaComposite.SrcOver.derive(childOpacity));
                part.drawImage(isolated, 0, 0, null);
            } else {
                paintShape(part, document, style, shape, childOpacity, child.pathLengthScale(shape), viewport, timeMs);
            }
        } finally {
            part.dispose();
        }
    }

    static void paintShape(Graphics2D g, SvgParser.Document document, SvgStyle style, Shape shape, float elementOpacity,
                           double pathLengthScale, Viewport viewport, long timeMs) {
        Rectangle2D bounds = shape.getBounds2D();
        String fillRaw = style.get("fill", "black");
        if (!"none".equalsIgnoreCase(fillRaw.trim())) {
            Paint paint = shapePaint(document, style, fillRaw, bounds, viewport, timeMs);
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
        if (!"none".equalsIgnoreCase(strokeRaw.trim()) && viewport.strokeWidth(style) > 0.0f) {
            Paint paint = shapePaint(document, style, strokeRaw, bounds, viewport, timeMs);
            if (paint != null) {
                Composite saved = g.getComposite();
                float alpha = Math.max(0.0f, Math.min(1.0f, style.opacity("stroke-opacity", 1.0f) * elementOpacity));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g.setPaint(paint);
                g.setStroke(drawingStroke(g, style, pathLengthScale, shape, viewport));
                g.draw(shape);
                g.setComposite(saved);
            }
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
                return node.readPath();
            default:
                return null;
        }
    }

    private record TextPart(SvgStyle style, Font font, GlyphVector glyphs, float opacity,
                            String text, float x, float y, float width) {
        TextPart shifted(float dx) {
            return new TextPart(style, font, glyphs, opacity, text, x + dx, y, width);
        }
    }

    private static final class TextRuns {
        private final Graphics2D g;
        private final SvgParser.Document document;
        private final Viewport viewport;
        private final long timeMs;
        private final List<TextPart> parts = new ArrayList<>();
        private final int[] clipBudget;
        private final FontRenderContext metrics;
        private final Path2D.Double outline;
        private Rectangle2D bounds;
        private int chunkStart;
        private float cursorX, cursorY, left, right;
        private float pendingSpacing;
        private boolean hasText;
        private boolean pendingSpace;

        TextRuns(Graphics2D g, SvgParser.Document document, Viewport viewport, long timeMs,
                 int[] clipBudget, FontRenderContext metrics) {
            this.g = g;
            this.document = document;
            this.viewport = viewport;
            this.timeMs = timeMs;
            this.clipBudget = clipBudget;
            this.metrics = metrics;
            this.outline = clipBudget == null ? null : new Path2D.Double();
        }

        void layout(SvgNode node, SvgStyle style, float opacity) {
            collect(node, style, opacity, 0);
            finishChunk();
            // 全部绝对定位段都对齐后，填充和描边才有完整的 text 包围盒。
            if (g != null) {
                for (TextPart part : parts) {
                    if (!part.style().visible()) continue;
                    paintTextPart(g, document, part.style(), part.font(), part.glyphs(), part.text(),
                            part.x(), part.y(), bounds, viewport, part.opacity(), timeMs);
                }
            }
        }

        private void append(SvgStyle style, Font font, float opacity, String raw) {
            if (raw == null || raw.isEmpty()) return;
            // 裁剪中的 use 可反复引用长文本，构造字形前先扣除本次遍历的共享预算。
            if (clipBudget != null && (clipBudget[0] -= raw.length()) < 0) return;
            // 按整个 text 元素折叠空白，避免逐个 trim 丢失跨 tspan 的词间空格。
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pendingSpace = hasText;
                } else {
                    if (pendingSpace) text.append(' ');
                    pendingSpace = false;
                    text.append(c);
                    hasText = true;
                }
            }
            if (text.isEmpty()) return;

            // 同段内跨 tspan 边界补上上一段末字符的字距，段尾不外溢到锚点与包围盒。
            if (parts.size() > chunkStart && pendingSpacing != 0.0f) {
                cursorX += pendingSpacing;
            }
            String content = text.toString();
            float spacing = letterSpacing(style, viewport);
            GlyphVector glyphs = null;
            float width;
            if (spacing != 0.0f) {
                FontRenderContext frc = resolveFrc(g, metrics);
                glyphs = layoutGlyphs(content, font, frc, spacing);
                width = (float) glyphs.getGlyphPosition(glyphs.getNumGlyphs()).getX();
            } else {
                width = g == null ? (float) font.getStringBounds(content, metrics).getWidth()
                        : g.getFontMetrics(font).stringWidth(content);
            }
            float runMin = Math.min(cursorX, cursorX + width);
            float runMax = Math.max(cursorX, cursorX + width);
            left = parts.size() == chunkStart ? runMin : Math.min(left, runMin);
            right = parts.size() == chunkStart ? runMax : Math.max(right, runMax);
            parts.add(new TextPart(style, font, glyphs, opacity, content, cursorX, cursorY, width));
            cursorX += width;
            pendingSpacing = spacing;
        }

        private void collect(SvgNode node, SvgStyle style, float opacity, int depth) {
            if (depth > 8 || !style.displayed()) return;
            Font font = textFont(style);
            if (font == null) return;

            // 绝对坐标开启新的文字段。相对位移和子元素后的尾文本延续当前段。
            float x = viewport.length(node, style, "x", Double.NaN);
            float y = viewport.length(node, style, "y", Double.NaN);
            if (Float.isFinite(x) || Float.isFinite(y)) {
                finishChunk();
                if (Float.isFinite(x)) cursorX = x;
                if (Float.isFinite(y)) cursorY = y;
            }
            cursorX += viewport.length(node, style, "dx", 0);
            cursorY += viewport.length(node, style, "dy", 0);
            append(style, font, opacity, node.text());
            for (SvgNode child : node.children()) {
                if (child.isTextElement()) {
                    SvgStyle nested = sample(document, style, child, timeMs, viewport);
                    applyCssAnimation(document, nested, timeMs, null, viewport);
                    collect(child, nested, opacity * nested.opacity("opacity", 1.0f), depth + 1);
                }
                append(style, font, opacity, child.tail());
            }
        }

        private void finishChunk() {
            pendingSpacing = 0.0f;
            if (chunkStart == parts.size()) return;
            // 段首字符决定锚点。start 保留原始起点，不受后续负 dx 或负字距拉偏；对齐只影响本段位置。
            TextPart first = parts.get(chunkStart);
            String anchor = first.style().get("text-anchor", "start").trim().toLowerCase(Locale.ROOT);
            float shift = switch (anchor) {
                case "middle" -> first.x() - (left + right) / 2;
                case "end" -> first.x() - right;
                default -> 0.0f;
            };
            for (int i = chunkStart; i < parts.size(); i++) {
                TextPart part = parts.get(i);
                if (shift != 0) {
                    part = part.shifted(shift);
                    parts.set(i, part);
                }
                if (outline != null) {
                    // 裁剪只取可见字形的几何轮廓，与填充、描边和透明度无关。
                    if (part.style().visible()) {
                        Shape shape = part.glyphs() != null
                                ? part.glyphs().getOutline(part.x(), part.y())
                                : textOutline(part.text(), part.font(), metrics, part.x(), part.y());
                        outline.append(shape, false);
                    }
                    continue;
                }
                float size = part.style().number("font-size", 12);
                Rectangle2D box = new Rectangle2D.Float(Math.min(part.x(), part.x() + part.width()),
                        part.y() - size, Math.abs(part.width()), size);
                if (bounds == null) bounds = box;
                else bounds.add(box);
            }
            chunkStart = parts.size();
        }
    }

    private static FontRenderContext resolveFrc(Graphics2D g, FontRenderContext fallback) {
        if (g == null) return fallback;
        double det = g.getTransform().getDeterminant();
        return Double.isFinite(det) && det != 0.0 ? g.getFontRenderContext() : fallback;
    }

    /** 解析 letter-spacing（支持 normal、em 及标准长度单位），供字形测量与绘制共用。 */
    private static float letterSpacing(SvgStyle style, Viewport viewport) {
        String raw = style.get("letter-spacing");
        if (raw == null) return 0.0f;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "normal".equalsIgnoreCase(trimmed)) return 0.0f;
        double value = style.length(trimmed, viewport.diagonal(), 0.0);
        return Double.isFinite(value) ? (float) value : 0.0f;
    }

    /** 构造附加字距偏移后的字形向量，使宽度测量、锚点、填充、描边与裁剪共享同一布局。 */
    private static GlyphVector layoutGlyphs(String content, Font font, FontRenderContext frc, float spacing) {
        GlyphVector gv = font.createGlyphVector(frc, content);
        int count = gv.getNumGlyphs();
        float extra = 0.0f;
        for (int i = 0; i < count; i++) {
            Point2D pos = gv.getGlyphPosition(i);
            if (extra != 0.0f) {
                gv.setGlyphPosition(i, new Point2D.Double(pos.getX() + extra, pos.getY()));
            }
            // 仅在有前进宽度的字形后增加字距，避免把零宽组合附加符与基底字符拆开。
            if (i + 1 < count && gv.getGlyphMetrics(i).getAdvanceX() != 0.0f) {
                extra += spacing;
            }
        }
        Point2D end = gv.getGlyphPosition(count);
        if (extra != 0.0f) {
            gv.setGlyphPosition(count, new Point2D.Double(end.getX() + extra, end.getY()));
        }
        return gv;
    }

    private static final Map<String, String> INSTALLED_FONTS = installedFonts();

    private static Map<String, String> installedFonts() {
        Map<String, String> map = new HashMap<>();
        // 预先登记 Java 逻辑字体，保证极简无头环境下 Serif / SansSerif / Monospaced 始终可匹配。
        for (String logical : new String[]{Font.SERIF, Font.SANS_SERIF, Font.MONOSPACED, Font.DIALOG, Font.DIALOG_INPUT}) {
            map.put(logical.toLowerCase(Locale.ROOT), logical);
        }
        try {
            GraphicsEnvironment env = GraphicsEnvironment.getLocalGraphicsEnvironment();
            for (String name : env.getAvailableFontFamilyNames(Locale.ROOT)) {
                map.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            }
            for (String name : env.getAvailableFontFamilyNames()) {
                map.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            }
        } catch (RuntimeException | Error ignored) {
        }
        return Map.copyOf(map);
    }

    /** 按 CSS font-family 规则拆分逗号列表、去除引号并匹配已安装或通用字体族。 */
    private static String resolveFontFamily(String raw) {
        if (raw == null || raw.isBlank()) return Font.SANS_SERIF;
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
            if (resolved != null) return resolved;
        }
        return Font.SANS_SERIF;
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
                case "serif", "ui-serif" -> Font.SERIF;
                case "sans-serif", "ui-sans-serif", "system-ui", "-apple-system", "blinkmacsystemfont" -> Font.SANS_SERIF;
                case "monospace", "ui-monospace" -> Font.MONOSPACED;
                case "cursive", "fantasy" -> Font.SERIF;
                default -> null;
            };
            if (generic != null) return generic;
        }
        return INSTALLED_FONTS.get(lower);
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

        String family = resolveFontFamily(style.get("font-family", Font.SANS_SERIF));
        Font font = new Font(family, fontStyle, Math.max(1, Math.round(size)));
        return font.getSize2D() == size ? font : font.deriveFont(size);
    }

    private static final FontRenderContext TEXT_MEASURE = new FontRenderContext(null, true, false);

    // 测量裁剪目标时不绘制，复用文字锚点、分段定位和渐变使用的逻辑边界。
    private static Rectangle2D layoutText(Graphics2D g, SvgParser.Document document, SvgNode node, SvgStyle style,
                                          Viewport viewport, long timeMs, float elementOpacity) {
        TextRuns runs = new TextRuns(g, document, viewport, timeMs, null, TEXT_MEASURE);
        runs.layout(node, style, elementOpacity);
        return runs.bounds;
    }

    private static Shape textOutline(String text, Font font, FontRenderContext frc, float x, float y) {
        return new TextLayout(text, font, frc).getOutline(AffineTransform.getTranslateInstance(x, y));
    }

    /** 独立解析并绘制文字的填充与描边轮廓；同时存在填充、描边且半透明时先在局部缓冲合并后再应用元素透明度。 */
    private static void paintTextPart(Graphics2D g, SvgParser.Document document, SvgStyle style, Font font,
                                      GlyphVector glyphs, String content, float x, float y, Rectangle2D box,
                                      Viewport viewport, float elementOpacity, long timeMs) {
        float opacity = Math.clamp(elementOpacity, 0.0f, 1.0f);
        if (opacity <= 0.0f) return;

        String fillRaw = style.get("fill", "black");
        float fillAlpha = Math.clamp(style.opacity("fill-opacity", 1.0f), 0.0f, 1.0f);
        Paint fillPaint = !"none".equalsIgnoreCase(fillRaw.trim()) && fillAlpha > 0.0f
                ? shapePaint(document, style, fillRaw, box, viewport, timeMs) : null;

        String strokeRaw = style.get("stroke", "none");
        float strokeAlpha = Math.clamp(style.opacity("stroke-opacity", 1.0f), 0.0f, 1.0f);
        Paint strokePaint = !"none".equalsIgnoreCase(strokeRaw.trim())
                && viewport.strokeWidth(style) > 0.0f && strokeAlpha > 0.0f
                ? shapePaint(document, style, strokeRaw, box, viewport, timeMs) : null;

        if (fillPaint == null && strokePaint == null) return;

        // 仅填充时直接绘制字形（有字距时复用调整后的 GlyphVector，无字距时沿用 drawString）。
        if (strokePaint == null) {
            Composite saved = g.getComposite();
            try {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fillAlpha * opacity));
                g.setFont(font);
                g.setPaint(fillPaint);
                if (glyphs != null) g.drawGlyphVector(glyphs, x, y);
                else g.drawString(content, x, y);
            } finally {
                g.setComposite(saved);
            }
            return;
        }

        AffineTransform savedTransform = g.getTransform();
        FontRenderContext frc = resolveFrc(g, TEXT_MEASURE);
        Shape outline = glyphs != null ? glyphs.getOutline(x, y) : textOutline(content, font, frc, x, y);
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
                paintTextOutline(ig, outline, fillPaint, fillAlpha, strokePaint, strokeAlpha, stroke);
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

        paintTextOutline(g, outline, fillPaint, fillAlpha * opacity, strokePaint, strokeAlpha * opacity, stroke);
    }

    private static void paintTextOutline(Graphics2D g, Shape outline, Paint fillPaint, float fillAlpha,
                                         Paint strokePaint, float strokeAlpha, Stroke stroke) {
        Composite savedComposite = g.getComposite();
        Stroke savedStroke = g.getStroke();
        try {
            if (fillPaint != null && fillAlpha > 0.0f) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fillAlpha));
                g.setPaint(fillPaint);
                g.fill(outline);
            }
            if (strokePaint != null && strokeAlpha > 0.0f) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, strokeAlpha));
                g.setPaint(strokePaint);
                g.setStroke(stroke);
                g.draw(outline);
            }
        } finally {
            g.setComposite(savedComposite);
            g.setStroke(savedStroke);
        }
    }

    private static void drawImage(Graphics2D g, SvgNode node, SvgStyle style, Viewport viewport, float elementOpacity) {
        BufferedImage source = RESOURCES.get().image(node.href());
        if (source == null) return;

        Rectangle2D bounds = imageBounds(node, style, viewport, source);
        if (bounds.isEmpty()) return;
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
        private long liveLayerPixels;
        private SvgPaint.StopSampler stops;
        private int dynamicReferences;
        private boolean inPattern;
        private final Map<PatternKey, PatternTile> patterns = new HashMap<>();
        private final Map<ResourceKey, SvgFilter.Samples> filters = new HashMap<>();
        private final Set<SvgNode> active = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<String, BufferedImage> images = new HashMap<>();
        private long remaining = MAX_DECODED_PIXELS;

        int dynamicUses() {
            return (stops == null ? 0 : stops.uses()) + dynamicReferences;
        }

        // 同一帧中按视口复用采样值，静态滤镜记为 null，避免每次引用都遍历整条滤镜链。
        SvgFilter.Samples filterSamples(SvgNode filter, SvgParser.Document document, long timeMs, Viewport viewport) {
            var key = new ResourceKey(filter, viewport.width, viewport.height);
            if (!filters.containsKey(key)) {
                filters.put(key, Playback.fixed(filter) ? null
                        : new SvgFilter.Samples(filter, document.rules(), timeMs, viewport.width, viewport.height));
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

    static Shape clipShape(SvgParser.Document document, SvgNode target, SvgStyle style, Viewport viewport, long timeMs) {
        SvgNode clip = clipReference(document, style);
        if (clip == null) return null;
        return new ClipTraversal(document, timeMs).resolveClip(clip, target, style, viewport, new AffineTransform(), 0);
    }

    private static SvgNode clipReference(SvgParser.Document document, SvgStyle style) {
        String raw = style.get("clip-path");
        if (raw == null || !raw.trim().regionMatches(true, 0, "url(", 0, 4)) return null;
        SvgNode clip = resolve(document, raw);
        return clip != null && "clippath".equals(clip.tag()) ? clip : null;
    }

    // 只计入几何本身，不把描边、滤镜和嵌套裁剪的范围算进包围盒。
    private static Rectangle2D objectBounds(SvgParser.Document document, SvgNode node, SvgStyle style,
                                            Viewport viewport, long timeMs, int depth, int[] remaining) {
        if (depth > MAX_NESTING || --remaining[0] < 0) return null;

        if (node.readPath() != null) return node.pathBounds();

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

            AffineTransform local = localTransform(document, child, childStyle, timeMs, viewport);
            InstanceViewport instance = null;
            if (establishesViewport(child)) {
                instance = instanceViewport(child, childStyle, use ? node : null, style, viewport);
                if (instance == null) continue;
            }
            Rectangle2D box = objectBounds(document, child, childStyle, instance == null ? viewport : instance.viewport,
                    timeMs, depth + 1, remaining);
            if (box == null) continue;

            if (instance != null) box = instance.mapping.createTransformedShape(box).getBounds2D();
            if (local != null) box = local.createTransformedShape(box).getBounds2D();

            if (result == null) result = box;
            else result.add(box);
        }
        if (use && result != null) {
            result.setRect(result.getX() + viewport.length(node, style, "x", 0),
                    result.getY() + viewport.length(node, style, "y", 0), result.getWidth(), result.getHeight());
        }
        return result;
    }

    private static final class ClipTraversal {
        private final SvgParser.Document document;
        private final long timeMs;
        // 同一次裁剪的所有分支共享展开和测量预算，循环检测只跟踪当前引用链。
        private final Set<SvgNode> active = Collections.newSetFromMap(new IdentityHashMap<>());
        private final int[] boundsRemaining = {SvgParser.MAX_NODES};
        private final int[] clipTextRemaining = {SvgParser.MAX_NODES};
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
                AffineTransform transform = parent;
                if ("objectBoundingBox".equals(clip.attribute("clipPathUnits"))) {
                    if (target == null) return null;
                    Rectangle2D box = objectBounds(document, target, style, viewport, timeMs, 0, boundsRemaining);
                    if (box == null || box.isEmpty()) return area;
                    // 目标自身的变换已计入父矩阵，只需从单位方框映射到局部几何边界。
                    transform = new AffineTransform(parent);
                    transform.translate(box.getX(), box.getY());
                    transform.scale(box.getWidth(), box.getHeight());
                    viewport = new Viewport(1, 1, viewport.scale);
                }
                collect(clip, null, area, transform, viewport, depth, false);
                return area;
            } finally {
                active.remove(clip);
            }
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
                AffineTransform translated = new AffineTransform(current);
                translated.translate(viewport.length(node, style, "x", 0), viewport.length(node, style, "y", 0));
                collect(target, style, area, translated, viewport, depth + 1, true);
            } else {
                boolean text = "text".equals(node.tag());
                Shape shape;
                if (text) {
                    // 单位包围盒里的字号通常小于 1，须在映射后的尺度上度量字距。
                    double det = current.getDeterminant();
                    if (!Double.isFinite(det) || det == 0) return;
                    TextRuns runs = new TextRuns(null, document, viewport, timeMs, clipTextRemaining,
                            new FontRenderContext(current, true, false));
                    runs.layout(node, style, 1);
                    shape = runs.outline;
                } else {
                    shape = style.visible() ? shapeOf(node, viewport, style) : null;
                }
                if (shape != null) {
                    if (!text && !allowPathSegments(node.pathSegments())) return;
                    Shape ruled = windingShape(shape, style, "clip-rule");
                    area.add(new Area(current.createTransformedShape(ruled)));
                }
                // use 只展开直接引用的几何图形，文字的子段已由排版器处理。
                if (!viaUse && !text) {
                    List<SvgNode> children = "switch".equals(node.tag()) ? switchChildren(node) : node.children();
                    for (SvgNode child : children) {
                        if (remaining <= 0) break;
                        if (SKIP.contains(child.tag()) || SvgAnimation.isAnimation(child.tag())) continue;
                        collect(child, style, area, current, viewport, depth + 1, false);
                    }
                }
            }

            if (nested != null && !area.isEmpty()) {
                area.intersect(resolveClip(nested, node, style, viewport, current, depth + 1));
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
        if (active.contains(maskNode)) {
            Arrays.fill(pixels, 0);
            return content;
        }

        int[] applies = MASK_APPLIES.get();
        if (++applies[0] > MAX_MASK_APPLICATIONS) {
            return content;
        }

        // 蒙版区域默认相对于目标包围盒，内容默认使用当前用户坐标系。两者独立解析。
        boolean regionInBox = !"userSpaceOnUse".equals(maskNode.attribute("maskUnits"));
        boolean contentInBox = "objectBoundingBox".equals(maskNode.attribute("maskContentUnits"));
        Rectangle2D box = regionInBox || contentInBox
                ? objectBounds(document, target, targetStyle, viewport, timeMs, depth, new int[]{SvgParser.MAX_NODES}) : null;

        Viewport basis = regionInBox ? new Viewport(1, 1, viewport.scale) : viewport;
        SvgStyle style = sample(document, null, maskNode, timeMs, basis);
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

            mg.translate(-clipBounds.getX(), -clipBounds.getY());
            mg.transform(layerTransform);
            mg.clip(new Rectangle2D.Double(x, y, width, height));
            if (contentInBox) {
                mg.translate(box.getX(), box.getY());
                mg.scale(box.getWidth(), box.getHeight());
                viewport = new Viewport(1, 1, viewport.scale);
            }
            alphaOnly = "alpha".equals(style.get("mask-type"));
            for (SvgNode child : maskNode.children()) {
                draw(mg, document, child, style, timeMs, depth + 1, viewport, null);
            }
        } finally {
            active.remove(maskNode);
            mg.dispose();
            DEVICE.get()[0] = savedDevice[0];
            DEVICE.get()[1] = savedDevice[1];
        }
        // 模糊滤镜可能返回预乘颜色，此时三个颜色通道也要乘以相同的蒙版系数。
        boolean premultiplied = content.isAlphaPremultiplied();
        int[] maskPixels = ((DataBufferInt) mask.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < pixels.length; i++) {
            int src = pixels[i];
            if ((src >>> 24) == 0) continue;

            int msk = maskPixels[i];
            // 默认蒙版按亮度加权，再乘蒙版和内容的透明度。显式 alpha 蒙版忽略颜色。
            int luminance = alphaOnly ? 255 : (2126 * (msk >> 16 & 255) + 7152 * (msk >> 8 & 255)
                                               + 722 * (msk & 255) + 5000) / 10000;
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
}
