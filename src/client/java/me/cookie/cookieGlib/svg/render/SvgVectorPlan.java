package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 将纯矢量 SVG 编译为 GPU 解析面积覆盖率光栅化计划（不依赖 OpenGL/Minecraft）。
 * 每条边编码为 10 个 float，每个图形覆盖矩形编码为 14 个 float，按四通道互不相交贪心合批并严格保持文档绘制顺序。
 * 遇到渐变、图案、滤镜、蒙版、非矩形裁剪、文字、内嵌图像或透明度分组时返回 null，由调用方回退软件光栅化。
 */
public final class SvgVectorPlan {
    // 单条边实例布局：Edge(ax, ay, bx, by) + Quad(qx0, qy0, qx1, qy1) + Meta(dir, channel) = 10 floats (40 bytes)
    public static final int EDGE_FLOATS = 10;
    // 单个图形覆盖实例布局：Bounds(bx0, by0, bx1, by1) + Clip(cx0, cy0, cx1, cy1) + Color(r, g, b, a) + Meta(channel, evenOdd) = 14 floats (56 bytes)
    public static final int COVER_FLOATS = 14;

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

    private SvgVectorPlan(int width, int height, float[] edges, int edgeCount,
                          float[] covers, int shapeCount, List<Batch> batches) {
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
        SvgVectorPlan[] result = new SvgVectorPlan[1];
        SvgRenderer.rasterPass(() -> result[0] = build(document, width, height, timeMs));
        return result[0];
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
            return new SvgVectorPlan(width, height, new float[0], 0, new float[0], 0, List.of());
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
            return new SvgVectorPlan(width, height, new float[0], 0, new float[0], 0, List.of());
        }
        if (hasUnsupportedEffect(document, rootStyle)) return null;
        float rootOpacity = rootStyle.opacity("opacity", 1.0f);
        if (rootOpacity <= 0.0f) {
            return new SvgVectorPlan(width, height, new float[0], 0, new float[0], 0, List.of());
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
                return new SvgVectorPlan(width, height, new float[0], 0, new float[0], 0, List.of());
            }
        }

        Compiler compiler = new Compiler(document, width, height, timeMs);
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
        // 旋转或错切后的矩形视口裁剪无法用轴对齐矩形表达，交由软件渲染处理。
        double sx = toPixels.getScaleX(), sy = toPixels.getScaleY();
        double shx = toPixels.getShearX(), shy = toPixels.getShearY();
        boolean aligned = (Math.abs(shx) <= 1e-6 && Math.abs(shy) <= 1e-6)
                || (Math.abs(sx) <= 1e-6 && Math.abs(sy) <= 1e-6);
        if (!aligned) return null;

        double[] pts = {
                rect.getMinX(), rect.getMinY(),
                rect.getMaxX(), rect.getMinY(),
                rect.getMaxX(), rect.getMaxY(),
                rect.getMinX(), rect.getMaxY()
        };
        toPixels.transform(pts, 0, pts, 0, 4);
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i += 2) {
            double x = pts[i], y = pts[i + 1];
            if (!Double.isFinite(x) || !Double.isFinite(y)) return null;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        float nx0 = Math.max(current.x0, (float) minX);
        float ny0 = Math.max(current.y0, (float) minY);
        float nx1 = Math.min(current.x1, (float) maxX);
        float ny1 = Math.min(current.y1, (float) maxY);
        return new ClipRect(nx0, ny0, nx1, ny1);
    }

    private static boolean hasUnsupportedEffect(SvgParser.Document document, SvgStyle style) {
        return hasActiveReference(document, style.get("clip-path"))
                || hasActiveReference(document, style.get("mask"))
                || hasActiveReference(document, style.get("filter"));
    }

    private static boolean hasActiveReference(SvgParser.Document document, String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed)) return false;
        return SvgRenderer.resolve(document, trimmed) != null;
    }

    private static boolean isPaintServer(String raw) {
        return raw != null && raw.toLowerCase(Locale.ROOT).contains("url(");
    }

    private static final class PendingShape {
        final int bx0, by0, bx1, by1;
        final ClipRect clip;
        final float r, g, b, a;
        final boolean evenOdd;
        // 扁平数组：[ax, ay, bx, by, dir] × count
        final float[] rawEdges;
        final int rawEdgeCount;

        PendingShape(int bx0, int by0, int bx1, int by1, ClipRect clip,
                     float r, float g, float b, float a, boolean evenOdd,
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
        private int useExpansions;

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
        }

        boolean visit(SvgNode node, SvgStyle parentStyle, AffineTransform parentWorld,
                      SvgRenderer.Viewport viewport, ClipRect clip, int depth, SvgNode use) {
            if (node == null || depth > SvgRenderer.MAX_NESTING) return true;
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
                ClipRect nextClip = clip;
                if (SvgRenderer.clipsViewport(style)) {
                    nextClip = intersectAxisAlignedClip(clip, world, instance.clip());
                    if (nextClip == null) return false;
                    if (nextClip.empty()) return true;
                }
                AffineTransform innerWorld = new AffineTransform(world);
                innerWorld.concatenate(instance.mapping());
                for (SvgNode child : node.children()) {
                    if (!visit(child, style, innerWorld, instance.viewport(), nextClip, depth + 1, null)) {
                        return false;
                    }
                }
                return true;
            }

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
                if (useExpansions >= SvgRenderer.MAX_USE_EXPANSIONS || !activeUses.add(target)) return true;
                useExpansions++;
                try {
                    AffineTransform translated = new AffineTransform(world);
                    translated.translate(viewport.length(node, style, "x", 0), viewport.length(node, style, "y", 0));
                    return visit(target, style, translated, viewport, clip, depth + 1,
                            SvgRenderer.establishesViewport(target) ? node : null);
                } finally {
                    activeUses.remove(target);
                }
            }

            if (!style.visible()) return true;
            Shape shape = SvgRenderer.shapeOf(node, viewport, style);
            if (shape == null) return true;
            if (!SvgRenderer.allowPathSegments(node.pathSegments())) return true;

            if (style.strokeFirst()) {
                return emitStroke(node, style, shape, world, viewport, clip, opacity)
                        && emitFill(tag, style, shape, world, clip, opacity);
            }
            return emitFill(tag, style, shape, world, clip, opacity)
                    && emitStroke(node, style, shape, world, viewport, clip, opacity);
        }

        private boolean emitFill(String tag, SvgStyle style, Shape shape, AffineTransform world,
                                 ClipRect clip, float opacity) {
            String fillRaw = style.get("fill", "black");
            if (!"line".equals(tag) && !"none".equalsIgnoreCase(fillRaw.trim())) {
                if (isPaintServer(fillRaw)) return false;
                Color fillColor = style.color("fill", null);
                if (fillColor != null) {
                    float alpha = Math.clamp((fillColor.getAlpha() / 255.0f)
                            * style.opacity("fill-opacity", 1.0f) * opacity, 0.0f, 1.0f);
                    if (alpha > 0.0f) {
                        boolean evenOdd = "evenodd".equalsIgnoreCase(style.get("fill-rule", "nonzero").trim());
                        if (!emitShape(shape, world, clip, fillColor, alpha, evenOdd)) return false;
                    }
                }
            }
            return true;
        }

        private boolean emitStroke(SvgNode node, SvgStyle style, Shape shape, AffineTransform world,
                                   SvgRenderer.Viewport viewport, ClipRect clip, float opacity) {
            // 普通描边先展开后变换，固定宽度描边先变换到视口再展开。
            String strokeRaw = style.get("stroke", "none");
            if (!"none".equalsIgnoreCase(strokeRaw.trim()) && viewport.strokeWidth(style) > 0.0f) {
                if (isPaintServer(strokeRaw)) return false;
                Color strokeColor = style.color("stroke", null);
                if (strokeColor != null) {
                    float alpha = Math.clamp((strokeColor.getAlpha() / 255.0f)
                            * style.opacity("stroke-opacity", 1.0f) * opacity, 0.0f, 1.0f);
                    if (alpha > 0.0f) {
                        boolean fixedWidth = style.nonScalingStroke();
                        if (fixedWidth && world.getDeterminant() == 0) return true;
                        Shape path = fixedWidth ? world.createTransformedShape(shape) : shape;
                        BasicStroke stroke = SvgRenderer.strokeOf(style, node.pathLengthScale(shape), path, viewport);
                        Shape stroked = stroke.createStrokedShape(path);
                        if (!emitShape(stroked, fixedWidth ? null : world, clip, strokeColor, alpha, false)) return false;
                    }
                }
            }
            return true;
        }

        private boolean emitShape(Shape shape, AffineTransform toPixels, ClipRect clip,
                                  Color color, float alpha, boolean evenOdd) {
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
                    evenOdd, Arrays.copyOf(scratchEdges, count * 5), count);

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
                    List.copyOf(batches));
        }
    }
}
