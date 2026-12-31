package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.style.SvgPaint;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * 将纯矢量 SVG 编译为 GPU 解析面积覆盖率光栅化计划（不依赖 OpenGL/Minecraft）。
 * 按四通道互不相交贪心合批并严格保持文档绘制顺序。渐变表在所有批次间共享。
 * 遇到图案、滤镜、蒙版、非矩形裁剪、文字、内嵌图像或透明度分组时返回 null，由调用方回退软件光栅化。
 */
public final class SvgVectorPlan {
    // 单条边实例布局：Edge(ax, ay, bx, by) + Quad(qx0, qy0, qx1, qy1) + Meta(dir, channel) = 10 floats (40 bytes)
    public static final int EDGE_FLOATS = 10;
    // 每个覆盖实例由边界、裁剪、颜色和元数据（通道、奇偶规则、渐变地址、保留位）组成。
    public static final int COVER_FLOATS = 16;
    public static final int GRADIENT_WIDTH = 256;

    static final int MAX_EDGES = 131_072;
    static final int MAX_SHAPES = 4_096;
    static final int MAX_BATCHES = 128;
    // 每条边都要向右绘制到图形边界。仅限制边数无法约束大面积重叠时的片元开销。
    private static final long MAX_FRAGMENT_PIXELS = 32L * 1024 * 1024;
    private static final int MAX_RASTER_SIDE = 1024;
    // 设备像素空间展平容差：0.15 像素以内曲线与真实三次贝塞尔几乎不可分辨。
    private static final double FLATTEN_TOLERANCE = 0.15;
    private static final double MAX_COORD = 1.0e6;

    public record Batch(int edgeStart, int edgeCount, int shapeStart, int shapeCount) {
    }

    private final int width;
    private final int height;
    private final float[] edges;
    private final int edgeCount;
    private final float[] covers;
    private final int shapeCount;
    private final List<Batch> batches;
    private final float[] gradients;

    private SvgVectorPlan(int width, int height) {
        this(width, height, new float[0], 0, new float[0], 0, List.of(), new float[0]);
    }

    private SvgVectorPlan(int width, int height, float[] edges, int edgeCount,
                          float[] covers, int shapeCount, List<Batch> batches, float[] gradients) {
        this.gradients = gradients;
        this.width = width;
        this.height = height;
        this.edges = edges;
        this.edgeCount = edgeCount;
        this.covers = covers;
        this.shapeCount = shapeCount;
        this.batches = batches;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public float[] edges() {
        return edges;
    }

    public int edgeCount() {
        return edgeCount;
    }

    public float[] covers() {
        return covers;
    }

    public float[] gradients() {
        return gradients;
    }

    public int shapeCount() {
        return shapeCount;
    }

    public List<Batch> batches() {
        return batches;
    }

    public static SvgVectorPlan compile(SvgParser.Document document, int width, int height) {
        return compile(document, width, height, 0L);
    }

    public static SvgVectorPlan compile(SvgParser.Document document, int width, int height, long timeMs) {
        if (document == null || width < 1 || height < 1 || width > MAX_RASTER_SIDE || height > MAX_RASTER_SIDE) {
            return null;
        }
        return SvgRenderer.rasterPass(() -> build(document, width, height, timeMs));
    }

    private static SvgVectorPlan build(SvgParser.Document document, int width, int height, long timeMs) {
        SvgNode root = document.root();
        SvgViewBox box = root.viewBox();
        if (box == null) {
            double[] bounds = SvgRenderer.intrinsicBox(document);
            box = SvgViewBox.implicit(bounds[0], bounds[1], bounds[2], bounds[3]);
        }
        if (box.width() <= 0 || box.height() <= 0
                || SvgNumbers.length(root.attribute("width"), width, width) == 0
                || SvgNumbers.length(root.attribute("height"), height, height) == 0) {
            return new SvgVectorPlan(width, height);
        }

        AffineTransform base = box.transform(width, height);
        SvgRenderer.Viewport viewport = new SvgRenderer.Viewport(box.width(), box.height(),
                (float) Math.min(base.getScaleX(), base.getScaleY()));
        boolean rootAnimated = SvgRenderer.hasSmilAnimation(root);
        SvgStyle rootStyle = SvgStyle.sampled(SvgStyle.root(), root, document.rules(), timeMs,
                rootAnimated ? viewport::lengthBasis : null);
        // 先应用 CSS 动画覆盖样式，再检查显示状态、透明度与不支持的效果。
        AffineTransform rootTransform = SvgRenderer.localTransform(document, root, rootStyle, timeMs, viewport);
        if (!rootStyle.displayed()) {
            return new SvgVectorPlan(width, height);
        }
        if (hasUnsupportedEffect(document, rootStyle)) return null;
        float rootOpacity = rootStyle.opacity("opacity", 1.0f);
        if (rootOpacity <= 0.0f) {
            return new SvgVectorPlan(width, height);
        }
        if (rootOpacity < 0.999f) return null;

        AffineTransform world = new AffineTransform();
        if (rootTransform != null) world.concatenate(rootTransform);
        world.concatenate(base);

        ClipRect clip = new ClipRect(0.0f, 0.0f, width, height);
        if (root.viewBox() == null && SvgRenderer.clipsViewport(rootStyle)) {
            clip = intersectAxisAlignedClip(clip, world, new Rectangle2D.Double(box.x(), box.y(), box.width(), box.height()));
            if (clip == null) return null;
            if (clip.empty()) {
                return new SvgVectorPlan(width, height);
            }
        }

        Compiler compiler = new Compiler(document, width, height, timeMs);
        clip = clipped(clip, world, SvgRenderer.clipShape(document, root, rootStyle, viewport, timeMs));
        if (clip == null) return null;
        if (clip.empty()) return new SvgVectorPlan(width, height);
        for (SvgNode child : root.children()) {
            if (!compiler.visit(child, rootStyle, world, viewport, clip, 0, null)) {
                return null;
            }
        }
        return compiler.finish();
    }

    private record ClipRect(float x0, float y0, float x1, float y1) {
        boolean empty() {
            return !(x1 > x0 && y1 > y0);
        }
    }

    private static ClipRect intersectAxisAlignedClip(ClipRect current, AffineTransform toPixels, Rectangle2D rect) {
        Rectangle2D pixels = SvgClipEdges.deviceRect(toPixels, rect, true);
        if (pixels == null) return null;
        return new ClipRect(Math.max(current.x0, (float) pixels.getMinX()),
                Math.max(current.y0, (float) pixels.getMinY()),
                Math.min(current.x1, (float) pixels.getMaxX()),
                Math.min(current.y1, (float) pixels.getMaxY()));
    }

    private static ClipRect clipped(ClipRect current, AffineTransform world, Area shape) {
        if (shape == null) return current;
        if (!shape.isRectangular()) return null;
        // 分数边界由覆盖着色器逐次计算。需要整组合成的透明度、蒙版和滤镜已在遍历时排除。
        return intersectAxisAlignedClip(current, world, shape.getBounds2D());
    }

    private static boolean hasUnsupportedEffect(SvgParser.Document document, SvgStyle style) {
        // 复杂路径和文字直接交给软件端，避免为了判断是否矩形而重复计算轮廓并集。
        SvgNode clip = SvgRenderer.clipReference(document, style);
        if (clip != null && !clip.children().isEmpty()
                && (clip.children().size() != 1 || !"rect".equals(clip.children().getFirst().tag()))) return true;
        return style.blendMode() != null
                || hasActiveReference(document, style.get("mask"))
                || hasActiveReference(document, style.get("filter"));
    }

    private static boolean hasActiveReference(SvgParser.Document document, String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed)) return false;
        return SvgRenderer.resolve(document, trimmed) != null;
    }

    private record Brush(Color color, int gradient) {}

    private static final class PendingShape {
        final int bx0, by0, bx1, by1;
        final ClipRect clip;
        final float r, g, b, a;
        final boolean evenOdd;
        final int gradient;
        // 扁平数组：[ax, ay, bx, by, dir] × count
        final float[] rawEdges;
        final int rawEdgeCount;

        PendingShape(int bx0, int by0, int bx1, int by1, ClipRect clip,
                     float r, float g, float b, float a, boolean evenOdd, int gradient,
                     float[] rawEdges, int rawEdgeCount) {
            this.bx0 = bx0;
            this.by0 = by0;
            this.bx1 = bx1;
            this.by1 = by1;
            this.clip = clip;
            this.r = r;
            this.g = g;
            this.b = b;
            this.a = a;
            this.evenOdd = evenOdd;
            this.gradient = gradient;
            this.rawEdges = rawEdges;
            this.rawEdgeCount = rawEdgeCount;
        }

        boolean overlaps(PendingShape other) {
            return bx0 < other.bx1 && other.bx0 < bx1 && by0 < other.by1 && other.by0 < by1;
        }
    }

    private static final class Compiler {
        private final SvgParser.Document document;
        private final int width;
        private final int height;
        private final long timeMs;
        private final Set<SvgNode> activeUses = Collections.newSetFromMap(new IdentityHashMap<>());
        private int markerNodes = SvgMarkers.MAX_NODES;
        private Brush contextFill, contextStroke;
        private int markerDepth;
        private final SvgGradientTable gradients = new SvgGradientTable();
        private final SvgPaint.StopSampler stops;

        // 四通道（R/G/B/A）当前批次暂存列表，同通道内图形两两不相交，通道间按 0→1→2→3 严格保序。
        @SuppressWarnings("unchecked")
        private final List<PendingShape>[] channels = new List[]{
                new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()
        };
        private final List<Batch> batches = new ArrayList<>();
        private float[] edgeOut = new float[1024 * EDGE_FLOATS];
        private int edgeCount;
        private float[] coverOut = new float[64 * COVER_FLOATS];
        private int shapeCount;
        private int pendingShapeCount;
        private int pendingEdgeCount;
        private long fragmentPixels;

        // 单个图形展平时复用的临时边缓冲区，减少临时数组分配。
        private float[] scratchEdges = new float[256 * 5];
        private final double[] segCoords = new double[6];

        Compiler(SvgParser.Document document, int width, int height, long timeMs) {
            this.document = document;
            this.width = width;
            this.height = height;
            this.timeMs = timeMs;
            stops = document.animated() ? new SvgPaint.StopSampler(timeMs, document.animations()) : null;
        }

        boolean visit(SvgNode node, SvgStyle parentStyle, AffineTransform parentWorld,
                      SvgRenderer.Viewport viewport, ClipRect clip, int depth, SvgNode use) {
            if (node == null || depth > SvgRenderer.MAX_NESTING) return true;
            if (markerDepth > 0 && --markerNodes < 0) return false;
            String tag = node.tag();
            // 未被引用的 <symbol> 定义继续跳过，经 <use> 实例化的 <symbol> 须进入视口映射与子树遍历。
            boolean instantiatedSymbol = use != null && "symbol".equals(tag);
            if ((!instantiatedSymbol && SvgRenderer.SKIP.contains(tag)) || SvgAnimation.isAnimation(tag)) return true;

            boolean animated = SvgRenderer.hasSmilAnimation(node);
            SvgStyle style = SvgStyle.sampled(parentStyle, node, document.rules(), timeMs,
                    animated ? viewport::lengthBasis : null);
            if (!SvgRenderer.passesConditions(node)) return true;
            // 先应用 CSS 动画，确保动画驱动的 display、opacity 与效果属性参与后续分支判断。
            AffineTransform local = SvgRenderer.localTransform(document, node, style, timeMs, viewport);
            if (!style.displayed()) return true;
            if (hasUnsupportedEffect(document, style)) return false;

            float opacity = style.opacity("opacity", 1.0f);
            if (opacity <= 0.0f) return true;

            if ("text".equals(tag) || "image".equals(tag)) return false;

            boolean containerOrUse = SvgRenderer.CONTAINERS.contains(tag) || "use".equals(tag);
            if (containerOrUse && opacity < 0.999f) return false;
            if (!containerOrUse && opacity < 0.999f && SvgRenderer.hasFillAndStroke(tag, style, viewport)) {
                return false;
            }

            AffineTransform world = parentWorld;
            if (local != null) {
                world = new AffineTransform(parentWorld);
                world.concatenate(local);
            }

            if (SvgRenderer.establishesViewport(node)) {
                SvgRenderer.InstanceViewport instance = SvgRenderer.instanceViewport(
                        node, style, use, use == null ? null : parentStyle, viewport);
                if (instance == null) return true;
                Area path = SvgRenderer.clipShape(document, node, style, instance.viewport(), timeMs);
                AffineTransform innerWorld = new AffineTransform(world);
                innerWorld.concatenate(instance.mapping());
                ClipRect nextClip = path == null && SvgRenderer.clipsViewport(style)
                        ? intersectAxisAlignedClip(clip, world, instance.clip()) : clipped(clip, innerWorld, path);
                if (nextClip == null) return false;
                if (nextClip.empty()) return true;
                for (SvgNode child : node.children()) {
                    if (!visit(child, style, innerWorld, instance.viewport(), nextClip, depth + 1, null)) {
                        return false;
                    }
                }
                return true;
            }

            clip = clipped(clip, world, SvgRenderer.clipShape(document, node, style, viewport, timeMs));
            if (clip == null) return false;
            if (clip.empty()) return true;
            if ("switch".equals(tag)) {
                SvgNode selected = SvgRenderer.selectSwitchChild(node);
                return selected == null || visit(selected, style, world, viewport, clip, depth + 1, null);
            }

            if (SvgRenderer.CONTAINERS.contains(tag)) {
                for (SvgNode child : node.children()) {
                    if (!visit(child, style, world, viewport, clip, depth + 1, null)) return false;
                }
                return true;
            }

            if ("use".equals(tag)) {
                SvgNode target = SvgRenderer.resolve(document, node.href());
                if (target == null || depth >= SvgRenderer.MAX_NESTING) return true;
                if (!SvgRenderer.beginUse(target, activeUses)) return true;
                try {
                    return visit(target, style, world, viewport, clip, depth + 1,
                            SvgRenderer.establishesViewport(target) ? node : null);
                } finally {
                    activeUses.remove(target);
                }
            }

            if (!style.visible()) return true;
            Shape shape = SvgRenderer.shapeOf(node, viewport, style);
            if (shape == null) return true;
            if (!SvgRenderer.allowPathSegments(node.geometry(style).segments())) return true;

            Brush fill = brush(style, "fill", shape, viewport, world);
            Brush outline = brush(style, "stroke", shape, viewport, world);
            for (String step : style.paintOrder()) {
                if ("markers".equals(step)) {
                    if (style.hasMarkers() && depth < SvgRenderer.MAX_NESTING
                            && !markers(node, shape, style, viewport, world, clip, depth, fill, outline)) return false;
                    continue;
                }
                boolean stroke = "stroke".equals(step);
                Brush brush = stroke ? outline : fill;
                if (brush == null) continue;
                if (stroke ? viewport.strokeWidth(style) <= 0 : "line".equals(tag)) continue;
                if (brush.gradient < 0) return false;
                float alpha = brush.color.getAlpha() / 255.0f * opacity
                        * style.opacity(stroke ? "stroke-opacity" : "fill-opacity", 1);
                if (alpha <= 0) continue;
                if (stroke) {
                    // 固定宽度描边在视口空间展开，普通描边在局部空间展开。
                    boolean fixed = style.nonScalingStroke();
                    if (fixed && world.getDeterminant() == 0) continue;
                    Shape path = fixed ? world.createTransformedShape(shape) : shape;
                    BasicStroke pen = SvgRenderer.strokeOf(style, node.pathLengthScale(shape, style), path, viewport);
                    if (!emitShape(pen.createStrokedShape(path), fixed ? null : world, clip, brush, alpha, false)) return false;
                } else {
                    boolean evenOdd = "evenodd".equalsIgnoreCase(style.get("fill-rule", "nonzero").trim());
                    if (!emitShape(shape, world, clip, brush, alpha, evenOdd)) return false;
                }
            }
            return true;
        }

        private Brush brush(SvgStyle style, String key, Shape shape, SvgRenderer.Viewport viewport, AffineTransform world) {
            String raw = style.get(key);
            if (raw == null || "none".equalsIgnoreCase(raw.trim())) return null;
            if ("context-fill".equalsIgnoreCase(raw)) return contextFill;
            if ("context-stroke".equalsIgnoreCase(raw)) return contextStroke;
            if (raw.regionMatches(true, 0, "url(", 0, 4)) {
                Paint paint = SvgPaint.gradient(document.root(), document.rules(), raw, shape.getBounds2D(),
                        viewport.width(), viewport.height(), stops);
                if (paint == null) {
                    SvgNode resource = SvgRenderer.resolve(document, raw);
                    if (resource != null && "pattern".equals(resource.tag())) return new Brush(Color.WHITE, -1);
                    Color fallback = SvgPaint.fallback(style, raw);
                    return fallback == null ? null : new Brush(fallback, 0);
                }
                if (paint instanceof Color solid) return new Brush(solid, 0);
                return new Brush(Color.WHITE, gradients.add(paint, world));
            }
            Color color = style.color(key, null);
            return color == null ? null : new Brush(color, 0);
        }

        private boolean markers(SvgNode node, Shape shape, SvgStyle style, SvgRenderer.Viewport viewport,
                                AffineTransform world, ClipRect clip, int depth, Brush fill, Brush stroke) {
            Brush outerFill = contextFill, outerStroke = contextStroke;
            contextFill = fill;
            contextStroke = stroke;
            markerDepth++;
            try {
                return SvgMarkers.visit(document, node, shape, style, viewport, world, timeMs, document.animated(),
                        (marker, frame) -> {
                            if (--markerNodes < 0 || hasUnsupportedEffect(document, marker.style())
                                    || marker.style().opacity("opacity", 1) < .999f) return false;
                            if (!activeUses.add(marker.node())) return true;
                            try {
                                AffineTransform transform = new AffineTransform(world);
                                transform.concatenate(frame);
                                ClipRect inner = marker.clip() == null ? clip : intersectAxisAlignedClip(clip, transform, marker.clip());
                                if (inner == null) return false;
                                if (inner.empty()) return true;
                                transform.concatenate(marker.mapping());
                                inner = clipped(inner, transform, SvgRenderer.clipShape(document, marker.node(),
                                        marker.style(), marker.viewport(), timeMs));
                                if (inner == null) return false;
                                if (inner.empty()) return true;
                                for (SvgNode child : marker.node().children()) {
                                    if (!visit(child, marker.style(), transform, marker.viewport(), inner, depth + 2, null)) return false;
                                }
                                return true;
                            } finally {
                                activeUses.remove(marker.node());
                            }
                        });
            } finally {
                contextFill = outerFill;
                contextStroke = outerStroke;
                markerDepth--;
            }
        }

        private boolean emitShape(Shape shape, AffineTransform toPixels, ClipRect clip,
                                  Brush brush, float alpha, boolean evenOdd) {
            Color color = brush.color;
            PathIterator it = shape.getPathIterator(toPixels, FLATTEN_TOLERANCE);
            int count = 0;
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
            double startX = 0, startY = 0, curX = 0, curY = 0;
            boolean hasSubpath = false;

            while (!it.isDone()) {
                int type = it.currentSegment(segCoords);
                if (type == PathIterator.SEG_MOVETO) {
                    if (hasSubpath && (curX != startX || curY != startY)) {
                        count = appendEdge(count, curX, curY, startX, startY, clip);
                        if (count < 0) return false;
                    }
                    double x = segCoords[0], y = segCoords[1];
                    if (!validCoord(x) || !validCoord(y)) return false;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                    startX = curX = x;
                    startY = curY = y;
                    hasSubpath = true;
                } else if (type == PathIterator.SEG_LINETO) {
                    double x = segCoords[0], y = segCoords[1];
                    if (!validCoord(x) || !validCoord(y)) return false;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                    count = appendEdge(count, curX, curY, x, y, clip);
                    if (count < 0) return false;
                    // Z 后可以直接继续绘制，当前起点仍是上一个子路径的起点。
                    hasSubpath = true;
                    curX = x;
                    curY = y;
                } else if (type == PathIterator.SEG_CLOSE) {
                    if (hasSubpath && (curX != startX || curY != startY)) {
                        count = appendEdge(count, curX, curY, startX, startY, clip);
                        if (count < 0) return false;
                    }
                    curX = startX;
                    curY = startY;
                    hasSubpath = false;
                }
                it.next();
            }
            if (hasSubpath && (curX != startX || curY != startY)) {
                count = appendEdge(count, curX, curY, startX, startY, clip);
                if (count < 0) return false;
            }
            if (count == 0) return true;

            int bx0 = Math.clamp((int) Math.floor(Math.max(clip.x0, minX)), 0, width);
            int by0 = Math.clamp((int) Math.floor(Math.max(clip.y0, minY)), 0, height);
            int bx1 = Math.clamp((int) Math.ceil(Math.min(clip.x1, maxX)), 0, width);
            int by1 = Math.clamp((int) Math.ceil(Math.min(clip.y1, maxY)), 0, height);
            if (bx0 >= bx1 || by0 >= by1) return true;

            if (shapeCount + pendingShapeCount >= MAX_SHAPES || edgeCount + pendingEdgeCount + count > MAX_EDGES) {
                return false;
            }

            PendingShape pending = new PendingShape(bx0, by0, bx1, by1, clip,
                    color.getRed() / 255.0f, color.getGreen() / 255.0f, color.getBlue() / 255.0f, alpha,
                    evenOdd, brush.gradient, Arrays.copyOf(scratchEdges, count * 5), count);

            // 找到当前批次中与新图形重叠的最高通道；放到下一通道即可同时保证通道内互不相交与绘制顺序。
            int lastOverlap = -1;
            for (int c = 3; c >= 0; c--) {
                List<PendingShape> list = channels[c];
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (pending.overlaps(list.get(i))) {
                        lastOverlap = c;
                        break;
                    }
                }
                if (lastOverlap >= 0) break;
            }
            int targetChannel = lastOverlap + 1;
            if (targetChannel >= 4) {
                if (!flushBatch()) return false;
                targetChannel = 0;
            }
            channels[targetChannel].add(pending);
            pendingShapeCount++;
            pendingEdgeCount += count;
            return true;
        }

        private int appendEdge(int count, double x0, double y0, double x1, double y1, ClipRect clip) {
            // 水平边不影响水平射线绕数，直接跳过。
            if (y0 == y1) return count;
            double ax, ay, bx, by;
            float dir;
            if (y1 > y0) {
                ax = x0; ay = y0; bx = x1; by = y1; dir = 1.0f;
            } else {
                ax = x1; ay = y1; bx = x0; by = y0; dir = -1.0f;
            }
            // 完全在裁剪区上方、下方或右侧的边对裁剪区内像素无任何贡献；左侧边须保留以提供水平背景绕数。
            if (by <= clip.y0 || ay >= clip.y1 || Math.min(ax, bx) >= clip.x1) {
                return count;
            }
            if (edgeCount + pendingEdgeCount + count + 1 > MAX_EDGES) return -1;
            int offset = count * 5;
            if (offset + 5 > scratchEdges.length) {
                scratchEdges = Arrays.copyOf(scratchEdges, scratchEdges.length * 2);
            }
            scratchEdges[offset] = (float) ax;
            scratchEdges[offset + 1] = (float) ay;
            scratchEdges[offset + 2] = (float) bx;
            scratchEdges[offset + 3] = (float) by;
            scratchEdges[offset + 4] = dir;
            return count + 1;
        }

        private boolean flushBatch() {
            if (pendingShapeCount == 0) return true;
            if (batches.size() >= MAX_BATCHES) return false;

            int edgeStart = edgeCount;
            int shapeStart = shapeCount;

            // 先按通道顺序输出所有边与覆盖矩形：通道 0 -> 1 -> 2 -> 3 严格维持覆盖混合顺序。
            for (int c = 0; c < 4; c++) {
                List<PendingShape> list = channels[c];
                for (PendingShape shape : list) {
                    int beforeEdges = edgeCount;
                    if (!emitEdges(shape, c)) return false;
                    if (edgeCount > beforeEdges) {
                        fragmentPixels += (long) (shape.bx1 - shape.bx0) * (shape.by1 - shape.by0);
                        if (fragmentPixels > MAX_FRAGMENT_PIXELS) return false;
                        emitCover(shape, c);
                    }
                }
                list.clear();
            }
            pendingShapeCount = 0;
            pendingEdgeCount = 0;
            if (edgeCount > edgeStart && shapeCount > shapeStart) {
                batches.add(new Batch(edgeStart, edgeCount - edgeStart, shapeStart, shapeCount - shapeStart));
            }
            return true;
        }

        private boolean emitEdges(PendingShape shape, int channel) {
            int needed = (edgeCount + shape.rawEdgeCount) * EDGE_FLOATS;
            if (needed > edgeOut.length) {
                edgeOut = Arrays.copyOf(edgeOut, Math.max(needed, edgeOut.length * 2));
            }
            float[] src = shape.rawEdges;
            float ch = channel;
            for (int i = 0; i < shape.rawEdgeCount; i++) {
                int s = i * 5;
                float ax = src[s], ay = src[s + 1], bx = src[s + 2], by = src[s + 3], dir = src[s + 4];
                float qx0 = Math.max(shape.bx0, (float) Math.floor(Math.min(ax, bx)));
                float qy0 = Math.max(shape.by0, (float) Math.floor(ay));
                float qx1 = shape.bx1;
                float qy1 = Math.min(shape.by1, (float) Math.ceil(by));
                if (!(qx1 > qx0 && qy1 > qy0)) continue;
                fragmentPixels += (long) (qx1 - qx0) * (long) (qy1 - qy0);
                if (fragmentPixels > MAX_FRAGMENT_PIXELS) return false;

                int d = edgeCount * EDGE_FLOATS;
                edgeOut[d] = ax;
                edgeOut[d + 1] = ay;
                edgeOut[d + 2] = bx;
                edgeOut[d + 3] = by;
                edgeOut[d + 4] = qx0;
                edgeOut[d + 5] = qy0;
                edgeOut[d + 6] = qx1;
                edgeOut[d + 7] = qy1;
                edgeOut[d + 8] = dir;
                edgeOut[d + 9] = ch;
                edgeCount++;
            }
            return true;
        }

        private void emitCover(PendingShape shape, int channel) {
            int needed = (shapeCount + 1) * COVER_FLOATS;
            if (needed > coverOut.length) {
                coverOut = Arrays.copyOf(coverOut, Math.max(needed, coverOut.length * 2));
            }
            int d = shapeCount * COVER_FLOATS;
            coverOut[d] = shape.bx0;
            coverOut[d + 1] = shape.by0;
            coverOut[d + 2] = shape.bx1;
            coverOut[d + 3] = shape.by1;
            coverOut[d + 4] = shape.clip.x0;
            coverOut[d + 5] = shape.clip.y0;
            coverOut[d + 6] = shape.clip.x1;
            coverOut[d + 7] = shape.clip.y1;
            coverOut[d + 8] = shape.r;
            coverOut[d + 9] = shape.g;
            coverOut[d + 10] = shape.b;
            coverOut[d + 11] = shape.a;
            coverOut[d + 12] = channel;
            coverOut[d + 13] = shape.evenOdd ? 1.0f : 0.0f;
            coverOut[d + 14] = shape.gradient;
            shapeCount++;
        }

        private static boolean validCoord(double value) {
            return Double.isFinite(value) && Math.abs(value) <= MAX_COORD;
        }

        SvgVectorPlan finish() {
            if (!flushBatch()) return null;
            return new SvgVectorPlan(width, height,
                    Arrays.copyOf(edgeOut, edgeCount * EDGE_FLOATS), edgeCount,
                    Arrays.copyOf(coverOut, shapeCount * COVER_FLOATS), shapeCount,
                    List.copyOf(batches), gradients.finish());
        }
    }
}
