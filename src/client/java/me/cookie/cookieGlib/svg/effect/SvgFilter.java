package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.style.LinearRgb;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import java.awt.Color;
import java.awt.Composite;
import java.awt.CompositeContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.DataBufferInt;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.ObjIntConsumer;

public final class SvgFilter {
    // Skia 向内取整允许千分之一像素的误差，再补偿转为单精度时的半个舍入间隔。
    private static final double TILE_EPSILON = .001 + Math.ulp(1f) * .5;
    private static final int MAX_RESULTS = 8;
    private static final long MAX_RESULT_PIXELS = 16777216L;
    private static final String SOURCE_GRAPHIC = "SourceGraphic";
    private static final String SOURCE_ALPHA = "SourceAlpha";
    private static final String BACKGROUND_IMAGE = "BackgroundImage";
    private static final int IMAGE_TYPE = BufferedImage.TYPE_INT_ARGB;
    private static final ThreadLocal<Budget> FRAME_BUDGET = new ThreadLocal<>();

    /** 单帧渲染共享的滤镜处理预算，同时限制累计原语执行次数与像素处理遍数，防止恶意滤镜链阻塞渲染线程。 */
    public static final class Budget {
        public static final int MAX_PRIMITIVES = 64;
        public static final long MAX_PIXEL_OPS = 16_777_216L;

        private int primitives;
        private long pixelOps;

        public int primitives() {
            return primitives;
        }

        public long pixelOps() {
            return pixelOps;
        }

        public void restore(int primitives, long pixelOps) {
            this.primitives = primitives;
            this.pixelOps = pixelOps;
        }

        boolean canFit(int primitiveCost, long pixelCost) {
            return primitiveCost >= 0 && pixelCost >= 0
                    && primitives <= MAX_PRIMITIVES - primitiveCost
                    && pixelOps <= MAX_PIXEL_OPS - pixelCost;
        }

        boolean tryConsume(int primitiveCost, long pixelCost) {
            if (!canFit(primitiveCost, pixelCost)) return false;
            primitives += primitiveCost;
            pixelOps += pixelCost;
            return true;
        }
    }

    private SvgFilter() {
    }

    /** 同一帧、同一视口的预算检查和实际绘制共用采样结果，不修改文档中的原始节点。 */
    public static final class Samples {
        private final long timeMs;
        private final List<SvgStyle.Rule> rules;
        private final Map<String, SvgCssAnimation> animations;
        private final double width, height;
        private final Map<SvgNode, SvgStyle> styles = new IdentityHashMap<>();

        public Samples(SvgNode filter, List<SvgStyle.Rule> rules, long timeMs, double width, double height) {
            this(filter, rules, Map.of(), timeMs, width, height);
        }

        public Samples(SvgNode filter, List<SvgStyle.Rule> rules, Map<String, SvgCssAnimation> animations,
                       long timeMs, double width, double height) {
            this.timeMs = timeMs;
            this.rules = rules;
            this.animations = animations;
            SvgViewBox definition = SvgViewBox.definition(filter, width, height);
            this.width = definition.width();
            this.height = definition.height();
        }

        private double basis(String key) {
            return switch (key) {
                case "x", "dx", "width" -> width;
                case "y", "dy", "height" -> height;
                case "flood-opacity" -> 1;
                default -> Double.NaN;
            };
        }

        private SvgStyle sample(SvgNode node) {
            return styles.computeIfAbsent(node, n -> {
                SvgStyle parent = n.parent() == null ? SvgStyle.root()
                        : SvgStyle.definition(n.parent(), rules, Map.of(), animations, timeMs);
                return SvgStyle.sampled(parent, n, rules, timeMs, this::basis).sampleCss(animations, timeMs);
            });
        }
    }

    private record Primitive(SvgNode node, SvgStyle style) {
        static Primitive of(SvgNode node, Samples samples) {
            return new Primitive(node, samples != null && (!samples.animations.isEmpty() || SvgAnimation.animated(node))
                    ? samples.sample(node) : null);
        }

        String get(String key) {
            if (style != null) {
                String value = style.get(key);
                if (value != null) return value.trim();
            }
            return attr(node, key);
        }
    }

    /** 为当前线程开启一次渲染帧的滤镜处理预算。 */
    public static Budget beginFrame() {
        Budget budget = new Budget();
        FRAME_BUDGET.set(budget);
        return budget;
    }

    public static Budget currentBudget() {
        return FRAME_BUDGET.get();
    }

    /** CSS 混合与滤镜图元共用单帧像素预算，避免连续的大面积混合拖住渲染线程。 */
    public static boolean reserveBlend(long pixels) {
        Budget budget = FRAME_BUDGET.get();
        return budget == null || budget.tryConsume(0, pixels);
    }

    /** 清理当前线程的滤镜处理预算，避免线程复用时串帧。 */
    public static void endFrame() {
        FRAME_BUDGET.remove();
    }

    /** 在分配离屏滤镜缓冲前检查当前帧剩余预算是否足够执行首个真实滤镜原语。 */
    public static boolean canStart(SvgNode filterNode, int width, int height, float rawScale) {
        return canStart(filterNode, width, height, rawScale, rawScale);
    }

    /** 在分配离屏滤镜缓冲前按独立 X/Y 轴缩放倍率检查当前帧剩余滤镜预算。 */
    public static boolean canStart(SvgNode filterNode, int width, int height, float rawScaleX, float rawScaleY) {
        return canStart(filterNode, width, height, rawScaleX, rawScaleY, null);
    }

    public static boolean canStart(SvgNode filterNode, int width, int height, float rawScaleX, float rawScaleY,
                                   Samples samples) {
        Budget budget = FRAME_BUDGET.get();
        if (budget == null || filterNode == null || width <= 0 || height <= 0) return true;

        List<SvgNode> children = filterNode.children();
        if (children == null || children.isEmpty()) return false;

        float scaleX = rawScaleX > 0.0f && Float.isFinite(rawScaleX) ? rawScaleX : 1.0f;
        float scaleY = rawScaleY > 0.0f && Float.isFinite(rawScaleY) ? rawScaleY : 1.0f;
        long pixels = (long) width * height;
        if (!budget.canFit(1, pixels)) return false;
        int pendingPrimitives = 0;
        // 跳过前置 <title>/<desc> 等零像素成本子节点，检验首个真实滤镜原语是否满足剩余预算。
        for (SvgNode child : children) {
            if (child == null) continue;
            String tag = lower(child.tag(), "");
            int count = primitiveCount(tag, child);
            long cost = primitivePixelCost(tag, Primitive.of(child, samples), width, height, scaleX, scaleY);
            pendingPrimitives += count;
            if (!budget.canFit(pendingPrimitives, cost)) return false;
            if (cost > 0L) return true;
        }
        return false;
    }

    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D bounds, float scale) {
        return apply(filterNode, source, bounds, bounds, scale, scale);
    }

    /**
     * 执行 SVG 滤镜管线并按真实用户坐标系裁剪滤镜区域。
     *
     * @param objectBounds 对象包围盒（objectBoundingBox 基准）或视口区域（userSpaceOnUse 百分比基准）
     * @param bufferRect   离屏源图像在用户坐标系下对应的矩形范围
     */
    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                      Rectangle2D bufferRect, float scale) {
        return apply(filterNode, source, objectBounds, bufferRect, scale, scale);
    }

    /** 在元素局部用户坐标系下按独立 X/Y 轴采样倍率执行 SVG 滤镜管线。 */
    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                      Rectangle2D bufferRect, float scaleX, float scaleY) {
        return apply(filterNode, source, objectBounds, objectBounds, bufferRect, scaleX, scaleY);
    }

    /** filterUnits 和 primitiveUnits 可独立选择对象包围盒或用户视口，二者都不能用离屏缓冲尺寸代替。 */
    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                      Rectangle2D viewport, Rectangle2D bufferRect, float scaleX, float scaleY) {
        return apply(filterNode, source, objectBounds, viewport, bufferRect, scaleX, scaleY, List.of());
    }

    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                      Rectangle2D viewport, Rectangle2D bufferRect, float scaleX, float scaleY,
                                      List<SvgStyle.Rule> rules) {
        return apply(filterNode, source, objectBounds, viewport, bufferRect, scaleX, scaleY, rules, null);
    }

    public static BufferedImage apply(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                      Rectangle2D viewport, Rectangle2D bufferRect, float scaleX, float scaleY,
                                      List<SvgStyle.Rule> rules, Samples samples) {
        return applyLayer(filterNode, source, objectBounds, viewport, bufferRect, scaleX, scaleY, rules, samples, null).image();
    }

    /** 离屏滤镜的局部位图和回贴时仍需应用的亚像素偏移。 */
    public record Layer(BufferedImage image, double dx, double dy, Rectangle2D clip, boolean linear) {
        private Layer(BufferedImage image) {
            this(image, 0, 0, null, false);
        }
    }

    public static Layer applyLayer(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                   Rectangle2D viewport, Rectangle2D bufferRect, float scaleX, float scaleY,
                                   List<SvgStyle.Rule> rules, Samples samples, AffineTransform toDevice) {
        BufferedImage input = source == null ? new BufferedImage(1, 1, IMAGE_TYPE) : source;

        if (filterNode == null) {
            return new Layer(copyOf(input));
        }
        try {
            return render(filterNode, input, objectBounds, viewport, bufferRect, scaleX, scaleY, rules, samples, toDevice);
        } catch (RuntimeException ex) {
            return new Layer(copyOf(input));
        }
    }

    private static Layer render(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                Rectangle2D viewport, Rectangle2D bufferRect, float rawScaleX, float rawScaleY,
                                List<SvgStyle.Rule> rules, Samples samples, AffineTransform toDevice) {
        int width = source.getWidth();
        int height = source.getHeight();
        float scaleX = rawScaleX > 0.0f && Float.isFinite(rawScaleX) ? rawScaleX : 1.0f;
        float scaleY = rawScaleY > 0.0f && Float.isFinite(rawScaleY) ? rawScaleY : 1.0f;
        if (width <= 0 || height <= 0) return new Layer(copyOf(source));

        Rectangle2D defaultRect = new Rectangle2D.Double(0.0, 0.0, width / (double) scaleX, height / (double) scaleY);
        Rectangle2D buf = bufferRect != null && bufferRect.getWidth() > 0.0 && bufferRect.getHeight() > 0.0
                ? bufferRect : defaultRect;
        Rectangle2D box = objectBounds != null && objectBounds.getWidth() > 0.0 && objectBounds.getHeight() > 0.0
                ? objectBounds : buf;
        List<SvgNode> children = filterNode.children();
        if (children == null || children.isEmpty()) return new Layer(copyOf(source));
        if (viewport == null || viewport.isEmpty()) viewport = buf;
        Rectangle2D region = region(filterNode, box, viewport);
        if (region.isEmpty() || !region.intersects(buf)) return new Layer(blankLike(source));
        boolean primitiveUserSpace = !usesObjectBoxForPrimitives(filterNode);
        Rectangle2D primitiveBounds = primitiveUserSpace ? viewport : box;
        // 图元距离只受各轴长度影响，不加包围盒原点。图元子区域仍在局部坐标系中单独裁剪。
        PrimitiveScale scale = primitiveUserSpace
                ? new PrimitiveScale(scaleX, scaleY, viewport.getWidth(), viewport.getHeight())
                : new PrimitiveScale(box.getWidth() * scaleX, box.getHeight() * scaleY, 1, 1);

        // 渲染帧外直接调用时也使用独立预算，确保任何入口都不会被长滤镜链拖垮。
        Budget budget = FRAME_BUDGET.get();
        if (budget == null) budget = new Budget();
        Map<String, Result> results = new LinkedHashMap<>();
        Grid grid = new Grid(buf, buf.getWidth() / width, buf.getHeight() / height, toDevice, budget);
        Offset residual = null;
        boolean linearTile = false;
        Result previous = new Result(source, null, box, false, null);
        results.put(SOURCE_GRAPHIC, previous);
        SvgStyle filterStyle = null;
        for (SvgNode child : children) {
            if (child == null) continue;
            String tag = lower(child.tag(), "");

            Primitive primitive = Primitive.of(child, samples);
            if (!budget.tryConsume(primitiveCount(tag, child), primitivePixelCost(tag, primitive, width, height, scale.x, scale.y))) {
                break;
            }

            if (!tag.startsWith("fe")) continue;
            // 图元的工作色域取自定义处的计算样式。两个输入都必须先转换到同一色域。
            SvgStyle style = primitive.style();
            if (style == null) {
                if (filterStyle == null) filterStyle = SvgStyle.definition(filterNode, rules);
                style = SvgStyle.of(filterStyle, child, rules, Map.of());
            }
            boolean linear = usesLinearRgb(style);
            Result input = resolveInput(primitive, "in", results, previous);
            Rectangle2D defaults = input.region;
            Rectangle2D content = null;
            boolean empty = false;
            double dx = 0, dy = 0;
            Result prior = null;
            BufferedImage produced = switch (tag) {
                case "fegaussianblur" -> {
                    empty = input.empty;
                    double[] sigma = deviations(primitive.get("stdDeviation"), 0.0);
                    double x = sigma[0] * scale.x, y = sigma[1] * scale.y;
                    content = input.expand(3 * x * grid.unitX, 3 * y * grid.unitY);
                    yield blur(input.pixels(x > 0 || y > 0 ? buf : null), sigma, scale, linear);
                }
                case "feoffset" -> {
                    dx = scale.dx(primitive, 0);
                    dy = scale.dy(primitive, 0);
                    empty = input.empty || !(Math.abs(dx) < width && Math.abs(dy) < height);
                    if (empty) yield source;
                    content = grid.translate(input.content, dx, dy);
                    // 一条待采样的前缀只转交给一个后继，其他分支从已计算的位图继续。
                    if (input.offset == null || input.forwarded || input.cached != null) yield input.pixels();
                    input.forwarded = true;
                    prior = input;
                    yield input.image;
                }
                case "fecolormatrix" -> colorMatrix(input.pixels(), primitive, linear);
                case "fecomponenttransfer" -> transfer(input.pixels(), child, samples, linear);
                case "femorphology" -> {
                    empty = input.empty;
                    double[] radius = SvgNumbers.list(primitive.get("radius"));
                    boolean valid = radius.length == 1 || radius.length == 2;
                    int rx = valid ? (int) Math.clamp(Math.round(radius[0] * scale.x), 0, width) : 0;
                    int ry = valid ? (int) Math.clamp(Math.round(radius[radius.length - 1] * scale.y), 0, height) : 0;
                    boolean dilate = "dilate".equals(primitive.get("operator"));
                    content = input.expand((dilate ? rx : -rx) * grid.unitX, (dilate ? ry : -ry) * grid.unitY);
                    yield morphology(input.pixels(content), rx, ry, dilate, linear);
                }
                case "fetile" -> {
                    // 输入子区域决定重复周期，在确定输出裁剪区域之后再展开图块。
                    defaults = null;
                    empty = input.empty;
                    yield input.image;
                }
                case "feflood", "fedropshadow" -> {
                    Color color = style.color("flood-color", Color.BLACK);
                    float opacity = style.opacity("flood-opacity", 1);
                    if ("feflood".equals(tag)) {
                        defaults = null;
                        if (opacity == 0 || color.getAlpha() == 0) content = new Rectangle2D.Double();
                        yield flood(color, opacity, width, height);
                    }
                    empty = input.empty;
                    yield dropShadow(input.pixels(), primitive, scale, color, opacity, linear);
                }
                case "fecomposite", "feblend", "fedisplacementmap" -> {
                    Result second = resolveInput(primitive, "in2", results, previous);
                    defaults = union(defaults, second.region);
                    if ("fedisplacementmap".equals(tag)) {
                        // Blink 的对象框位移量以框宽为基准，再分别换算为设备像素。
                        double unit = primitiveUserSpace ? 1 : box.getWidth();
                        empty = input.empty;
                        yield displace(input, second, primitive, unit * scaleX, unit * scaleY, linear, grid);
                    }
                    empty = input.empty && second.empty && !("fecomposite".equals(tag)
                            && "arithmetic".equalsIgnoreCase(primitive.get("operator")) && number(primitive.get("k4"), 0) > 0);
                    BufferedImage front = input.pixels(input.region == region ? buf : null);
                    BufferedImage back = second.pixels(second.region == region ? buf : null);
                    yield "fecomposite".equals(tag) ? composite(front, back, primitive, linear)
                            : blend(front, back, primitive, linear);
                }
                case "femerge" -> {
                    Result merged = merge(child, input, results, samples, linear);
                    defaults = merged.region;
                    content = merged.content;
                    empty = merged.empty;
                    yield merged.image;
                }
                default -> null;
            };
            if (produced == null) continue;
            // 缺省分量继承输入子区域的并集。标准输入和无输入图元使用整个滤镜区域。
            if (defaults == null) defaults = region;
            Rectangle2D output = hasSubregion(primitive)
                    ? resolveRegion(primitive, primitiveBounds, primitiveUserSpace, defaults) : defaults;
            Rectangle2D clipped = output == region ? region : region.createIntersection(output);
            empty |= !clipped.intersects(buf);
            Offset offset = null;
            linearTile = false;
            if ("feoffset".equals(tag)) {
                if (empty) produced = blankLike(source);
                else offset = new Offset(grid, dx, dy, input.region == null ? box : null, clipped, prior);
            } else if ("fetile".equals(tag)) {
                // 只有实际写入中间位图的图块才发生量化。倾斜时在回贴阶段完成线性插值。
                boolean quantize = linear && !empty && (input.offset != null && input.offset.fractional()
                        || grid.needsPadding(input.region, clipped, box, region));
                linearTile = quantize && grid.tilted();
                produced = empty ? null : tile(input, buf, quantize && !linearTile);
                if (produced == null) {
                    linearTile = false;
                    empty = true;
                    produced = blankLike(source);
                }
            }
            if (offset == null) clip(produced, clipped, buf);
            residual = grid.tilted() && "fecolormatrix".equals(tag) ? input.offset : null;
            previous = new Result(produced, output, content == null ? clipped : clipped.createIntersection(content), empty, offset);

            String name = primitive.get("result");
            if (name != null && !name.isEmpty() && !SOURCE_GRAPHIC.equals(name) && !SOURCE_ALPHA.equals(name)) {
                previous.named = true;
                Result replaced = results.put(name, previous);
                if (replaced != null) replaced.release();
                trimResults(results, width, height);
            }
        }
        Offset move = previous.offset;
        if (move != null && grid.tilted() && move.fractional() && move.prior == null) {
            // 旋转或斜切时，最后一次偏移与回贴共用一次采样，裁剪仍位于原滤镜坐标系。
            return new Layer(previous.image, move.dx, move.dy, move.clipped, false);
        }
        BufferedImage result = previous.pixels();
        double dx = residual == null ? 0 : residual.dx - Math.floor(residual.dx + .5);
        double dy = residual == null ? 0 : residual.dy - Math.floor(residual.dy + .5);
        return new Layer(result == source ? copyOf(source) : result, dx, dy, null, linearTile);
    }

    private static int primitiveCount(String tag, SvgNode child) {
        if ("fecomponenttransfer".equals(tag)) return 1 + child.children().size();
        if ("femerge".equals(tag)) {
            List<SvgNode> nodes = child.children();
            return nodes == null || nodes.isEmpty() ? 1 : nodes.size();
        }
        return 1;
    }

    private static long primitivePixelCost(String tag, Primitive child, int width, int height, double scaleX, double scaleY) {
        long pixels = (long) width * height;
        return switch (tag) {
            case "fegaussianblur", "fedropshadow" -> {
                boolean shadow = "fedropshadow".equals(tag);
                double[] deviation = deviations(child.get("stdDeviation"), shadow ? 2 : 0);
                int wx = window(deviation[0] * scaleX), wy = window(deviation[1] * scaleY);
                if (wx <= 1 && wy <= 1) yield shadow ? 4 * pixels : pixels;
                // 极窄缓冲上的大半径模糊，行首尾补零可能比画布本身开销更大。
                long padding = 3L * (Math.max(0, wx - width) * height + Math.max(0, wy - height) * width);
                yield (shadow ? 11 : 7) * pixels + 4 * padding;
            }
            case "femerge" -> {
                List<SvgNode> nodes = child.node().children();
                yield (long) (nodes == null || nodes.isEmpty() ? 1 : nodes.size()) * pixels;
            }
            case "fecomposite", "fecolormatrix", "feblend", "fecomponenttransfer", "fedisplacementmap" -> 2L * pixels;
            case "femorphology" -> 10L * pixels;
            case "feoffset", "feflood", "fetile" -> pixels;
            default -> 0L;
        };
    }

    // 标准输入没有图元子区域。content 是用于确定采样外沿的几何范围。
    // 有效区域中的透明像素仍可参与位移计算，与没有采样区域的输入不同。
    private static final class Result {
        final BufferedImage image;
        final Rectangle2D region, content;
        final boolean empty;
        final Offset offset;
        private boolean named, forwarded, bothEdges;
        private BufferedImage cached;
        private Rectangle2D sampled;

        Result(BufferedImage image, Rectangle2D region, Rectangle2D content, boolean empty, Offset offset) {
            this.image = image;
            this.region = region;
            this.content = content;
            this.empty = empty;
            this.offset = offset;
        }

        Rectangle2D expand(double x, double y) {
            if (content.isEmpty()) return content;
            return new Rectangle2D.Double(content.getX() - x, content.getY() - y,
                    content.getWidth() + 2 * x, content.getHeight() + 2 * y);
        }

        BufferedImage pixels() {
            return pixels(null);
        }

        BufferedImage pixels(Rectangle2D area) {
            if (offset == null) return image;
            Grid grid = offset.grid;
            if (offset.prior == null) {
                Rectangle2D bounds = area == null || offset.box == null ? offset.box : offset.box.createUnion(area);
                boolean both = area != null && area != grid.buffer;
                if (reuse(bounds, both, 1)) return cached;
                return remember(offset.draw(image, bounds, both), bounds, both);
            }

            // 源图和最终输出共同决定工作范围。中间步骤需保留各自的半透明外沿和裁剪。
            var chain = new ArrayDeque<Result>();
            for (Result step = this; step != null; step = step.offset.prior) chain.push(step);
            Rectangle2D bounds = chain.peek().offset.box;
            if (area != null) {
                bounds = bounds == null ? area : bounds.createUnion(area);
            } else if (bounds != null) {
                bounds = grid.snapped(bounds);
                Rectangle2D end = bounds;
                for (Result step : chain) {
                    Offset move = step.offset;
                    end = grid.translate(end, move.dx, move.dy).createIntersection(move.clipped);
                    if (end.isEmpty()) break;
                }
                if (!end.isEmpty()) bounds = bounds.createUnion(end);
            }
            if (bounds != null) bounds = grid.snapped(bounds);
            Rectangle2D start = bounds;
            // 命名本身不增加成本。只在同一段偏移链的采样范围改变时才需要重新计费。
            Result checkpoint = this;
            int length = chain.size();
            while (checkpoint != null && checkpoint.cached == null) {
                checkpoint = checkpoint.offset.prior;
                length--;
            }
            if (checkpoint != null && !checkpoint.reuse(start, true, length)) checkpoint = null;
            BufferedImage source = image;
            for (Result step : chain) {
                Offset move = step.offset;
                if (checkpoint == null) {
                    source = step.remember(move.draw(source, bounds, true), start, true);
                } else if (checkpoint == step) {
                    source = step.cached;
                    checkpoint = null;
                }
                if (bounds != null) {
                    bounds = grid.snapped(grid.translate(bounds, move.dx, move.dy))
                            .createIntersection(move.clipped).createIntersection(grid.buffer);
                }
            }
            return source;
        }

        private boolean reuse(Rectangle2D area, boolean both, int length) {
            if (cached == null) return false;
            if (both == bothEdges && Objects.equals(sampled, area)) return true;
            long cost = (long) length * image.getWidth() * image.getHeight();
            return !offset.grid.budget.tryConsume(0, cost);
        }

        private BufferedImage remember(BufferedImage output, Rectangle2D area, boolean both) {
            if (named) {
                cached = output;
                sampled = area;
                bothEdges = both;
            }
            return output;
        }

        private void release() {
            named = false;
            if (!forwarded) cached = null;
        }
    }

    private record Grid(Rectangle2D buffer, double unitX, double unitY, AffineTransform device, Budget budget) {
        boolean tilted() {
            return device != null && (device.getShearX() != 0 || device.getShearY() != 0)
                    && (device.getScaleX() != 0 || device.getScaleY() != 0);
        }

        Rectangle2D snapped(Rectangle2D area) {
            double x = Math.floor((area.getMinX() - buffer.getX()) / unitX);
            double y = Math.floor((area.getMinY() - buffer.getY()) / unitY);
            double right = Math.ceil((area.getMaxX() - buffer.getX()) / unitX);
            double bottom = Math.ceil((area.getMaxY() - buffer.getY()) / unitY);
            return new Rectangle2D.Double(buffer.getX() + x * unitX, buffer.getY() + y * unitY,
                    (right - x) * unitX, (bottom - y) * unitY);
        }

        // 单个图块已覆盖输出时无需重复，否则按源图和输出的外沿判断是否需要透明填充。
        boolean needsPadding(Rectangle2D tile, Rectangle2D output, Rectangle2D box, Rectangle2D region) {
            if (tile == null || tile.contains(output)) return false;
            Rectangle2D visible = snapped(box.createUnion(output).createIntersection(region));
            double x = unitX * (1 - TILE_EPSILON), y = unitY * (1 - TILE_EPSILON);
            return visible.getMinX() - tile.getMinX() >= x || tile.getMaxX() - visible.getMaxX() >= x
                    || visible.getMinY() - tile.getMinY() >= y || tile.getMaxY() - visible.getMaxY() >= y;
        }

        Rectangle2D translate(Rectangle2D rect, double dx, double dy) {
            return new Rectangle2D.Double(rect.getX() + dx * unitX, rect.getY() + dy * unitY,
                    rect.getWidth(), rect.getHeight());
        }
    }

    private record Offset(Grid grid, double dx, double dy, Rectangle2D box, Rectangle2D clipped, Result prior) {
        boolean fractional() {
            return dx != (int) dx || dy != (int) dy;
        }

        // 若图块只取自移动后图像的内部，就不会采到需要计算覆盖率的外沿。
        boolean directTile(Rectangle2D region) {
            if (prior != null || !clipped.contains(region.createIntersection(grid.buffer))) return false;
            if (!fractional() || grid.tilted()) return true;
            if (box == null) return false;
            Rectangle2D moved = grid.translate(grid.buffer, dx, dy);
            return moved.getMinX() + grid.unitX <= region.getMinX() && moved.getMaxX() - grid.unitX >= region.getMaxX()
                    && moved.getMinY() + grid.unitY <= region.getMinY() && moved.getMaxY() - grid.unitY >= region.getMaxY();
        }

        private BufferedImage draw(BufferedImage source, Rectangle2D bounds, boolean bothEdges) {
            BufferedImage moved = grid.tilted() ? shift(source, Math.floor(dx + .5), Math.floor(dy + .5))
                    : offset(source, dx, dy, bounds, grid.buffer, grid.device, bothEdges);
            clip(moved, clipped, grid.buffer);
            return moved;
        }
    }

    private static Rectangle2D union(Rectangle2D a, Rectangle2D b) {
        if (a == null || b == null) return null;
        if (a.isEmpty()) return b;
        if (b.isEmpty() || a == b) return a;
        return a.createUnion(b);
    }

    private static void trimResults(Map<String, Result> results, int width, int height) {
        int reserved = 1 + (results.containsKey(SOURCE_ALPHA) ? 1 : 0);
        while (results.size() > MAX_RESULTS + reserved) {
            String eldest = firstRemovable(results);
            if (eldest == null) {
                return;
            }
            results.remove(eldest).release();
        }

        long pixels = (long) Math.max(1, width) * Math.max(1, height);
        while (results.size() > reserved && pixels * (results.size() - reserved) > MAX_RESULT_PIXELS) {
            String eldest = firstRemovable(results);
            if (eldest == null) {
                return;
            }
            results.remove(eldest).release();
        }
    }

    private static String firstRemovable(Map<String, Result> results) {
        for (String key : results.keySet()) {
            if (!SOURCE_GRAPHIC.equals(key) && !SOURCE_ALPHA.equals(key) && !BACKGROUND_IMAGE.equals(key)) {
                return key;
            }
        }
        return null;
    }

    public static boolean usesLinearRgb(SvgStyle style) {
        return "linearRGB".equalsIgnoreCase(style.get("color-interpolation-filters", "linearRGB").trim());
    }

    public static boolean usesObjectBoxForPrimitives(SvgNode filter) {
        return "objectBoundingBox".equalsIgnoreCase(attr(filter, "primitiveUnits"));
    }

    private record PrimitiveScale(double x, double y, double percentBasisX, double percentBasisY) {
        double dx(Primitive node, double fallback) {
            return SvgNumbers.length(node.get("dx"), percentBasisX, fallback) * x;
        }

        double dy(Primitive node, double fallback) {
            return SvgNumbers.length(node.get("dy"), percentBasisY, fallback) * y;
        }
    }

    private static BufferedImage blur(BufferedImage input, double[] deviation, PrimitiveScale scale, boolean linear) {
        int wx = window(deviation[0] * scale.x), wy = window(deviation[1] * scale.y);
        if (wx <= 1 && wy <= 1 && (!linear || (deviation[0] == 0 && deviation[1] == 0))) return copyOf(input);
        BufferedImage result = premultiply(input, linear);
        blurPixels(result, wx, wy, false);
        unpremultiply(writablePixels(result), linear);
        return result;
    }

    private static void blurPixels(BufferedImage image, int wx, int wy, boolean alphaOnly) {
        int[] pixels = writablePixels(image);
        int w = image.getWidth(), h = image.getHeight();
        if (wx > 1) blurAxis(pixels, w, h, wx, 1, alphaOnly, blurRow(w, wx));
        if (wy > 1) {
            int[] row = blurRow(h, wy);
            vertical(pixels, w, h, (data, stride) -> blurAxis(data, h, stride, wy, stride, alphaOnly, row));
        }
    }

    // 行跨度是 4 KiB 的倍数时，长列反复争用相同的缓存组。每次只复制 16 像素宽的竖带。
    private static void vertical(int[] pixels, int w, int h, ObjIntConsumer<int[]> filter) {
        if (h < 256 || w % 1024 != 0) {
            filter.accept(pixels, w);
            return;
        }
        int columns = 16;
        int[] strip = new int[columns * h];
        for (int x = 0; x < w; x += columns) {
            for (int y = 0; y < h; y++) System.arraycopy(pixels, y * w + x, strip, y * columns, columns);
            filter.accept(strip, columns);
            for (int y = 0; y < h; y++) System.arraycopy(strip, y * columns, pixels, y * w + x, columns);
        }
    }

    private static BufferedImage premultiply(BufferedImage input, boolean linear) {
        int width = input.getWidth(), height = input.getHeight();
        BufferedImage result = new BufferedImage(width, height, IMAGE_TYPE);
        int[] src = readPixels(input), pixels = writablePixels(result);
        // 邻域运算使用工作色域的预乘颜色，防止透明像素向周围泄漏颜色。
        for (int i = 0; i < pixels.length; i++) {
            int p = src[i], a = p >>> 24;
            if (a == 0) continue;
            if (a == 255 && !linear) {
                pixels[i] = p;
                continue;
            }
            pixels[i] = a << 24 | (int) Math.round(channel(p, 16, linear) * a) << 16
                    | (int) Math.round(channel(p, 8, linear) * a) << 8 | (int) Math.round(channel(p, 0, linear) * a);
        }
        return result;
    }

    private static void unpremultiply(int[] pixels, boolean linear) {
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i], a = p >>> 24;
            if (a == 0 || (a == 255 && !linear)) continue;
            pixels[i] = pack((p >>> 16 & 255) / (double) a, (p >>> 8 & 255) / (double) a,
                    (p & 255) / (double) a, a / 255.0, linear);
        }
    }

    private static BufferedImage morphology(BufferedImage input, int rx, int ry, boolean dilate, boolean linear) {
        if (rx == 0 && ry == 0) return copyOf(input);
        int w = input.getWidth(), h = input.getHeight();
        if (!dilate && (2 * rx >= w || 2 * ry >= h)) return new BufferedImage(w, h, IMAGE_TYPE);
        BufferedImage result = premultiply(input, linear);
        int[] pixels = writablePixels(result);
        int[] queue = new int[Math.max(w, h)];
        if (rx > 0) morphologyAxis(pixels, w, h, rx, 1, dilate, queue);
        if (ry > 0) vertical(pixels, w, h,
                (data, stride) -> morphologyAxis(data, h, stride, ry, stride, dilate, queue));
        unpremultiply(pixels, linear);
        return result;
    }

    // 单调队列维护窗口内的最大值或最小值。每个样本最多进出队一次，耗时不随半径增大。
    private static void morphologyAxis(int[] pixels, int length, int lines, int radius, int stride,
                                       boolean dilate, int[] queue) {
        for (int line = 0; line < lines; line++) {
            int base = stride == 1 ? line * length : line;
            for (int shift = 0; shift <= 24; shift += 8) {
                int head = 0, tail = 0, next = 0;
                for (int i = 0; i < length; i++) {
                    while (head < tail && (queue[head] >>> 8) < i - radius) head++;
                    while (next < length && next <= i + radius) {
                        int v = pixels[base + next * stride] >>> shift & 255;
                        while (head < tail && (dilate ? (queue[tail - 1] & 255) <= v : (queue[tail - 1] & 255) >= v)) tail--;
                        queue[tail++] = next++ << 8 | v;
                    }
                    // 位图外是透明黑，只有腐蚀会受其影响。
                    int value = !dilate && (i < radius || i + radius >= length) ? 0 : queue[head] & 255;
                    int index = base + i * stride;
                    pixels[index] = pixels[index] & ~(255 << shift) | value << shift;
                }
            }
        }
    }

    private static int window(double sigma) {
        return (int) Math.clamp(Math.round(sigma * (3 * Math.sqrt(2 * Math.PI) / 4)), 1L, 1000L);
    }

    private static int[] blurRow(int length, int window) {
        return new int[length + 2 * window + (window | 1) - 3];
    }

    // 三次盒式卷积只在整轴结束时舍入。偶数窗口的最后一遍多取一个样本，使中心对齐。
    private static void blurAxis(int[] pixels, int length, int lines, int window, int stride, boolean alphaOnly, int[] row) {
        int last = window | 1;
        int border = (row.length - length) / 2;
        long divisor = (long) window * window * last;
        for (int line = 0; line < lines; line++) {
            int base = stride == 1 ? line * length : line;
            for (int shift = alphaOnly ? 24 : 0; shift <= 24; shift += 8) {
                // 两边只在最初补透明像素，不能在每次卷积后截断伸到画布外的中间结果。
                Arrays.fill(row, 0, border, 0);
                Arrays.fill(row, border + length, row.length, 0);
                for (int i = 0; i < length; i++) row[border + i] = pixels[base + i * stride] >>> shift & 255;
                int count = row.length;
                for (int pass = 0; pass < 2; pass++) {
                    int sum = 0;
                    for (int i = 0; i < window - 1; i++) sum += row[i];
                    count -= window - 1;
                    for (int i = 0; i < count; i++) {
                        sum += row[i + window - 1];
                        int leaving = row[i];
                        row[i] = sum;
                        sum -= leaving;
                    }
                }
                long sum = divisor / 2;
                for (int i = 0; i < last - 1; i++) sum += row[i];
                for (int i = 0; i < length; i++) {
                    int index = base + i * stride;
                    sum += row[i + last - 1];
                    pixels[index] = pixels[index] & ~(255 << shift) | (int) (sum / divisor) << shift;
                    sum -= row[i];
                }
            }
        }
    }

    // 对齐像素时沿用整行复制。亚像素采样只在图像边缘计算覆盖率，保留内部颜色分界。
    private static BufferedImage offset(BufferedImage input, double dx, double dy, Rectangle2D box,
                                        Rectangle2D buffer, AffineTransform toDevice, boolean both) {
        if (dx == (int) dx && dy == (int) dy) return shift(input, dx, dy);
        int width = input.getWidth(), height = input.getHeight();
        BufferedImage result = blankLike(input);
        if (!(Math.abs(dx) < width && Math.abs(dy) < height)) return result;
        int[] source = readPixels(input);
        int[] out = writablePixels(result);
        // 镜像时也按设备坐标决定半像素偏移的取整方向。
        int ix = roundedOffset(dx, toDevice != null && toDevice.getScaleX() < 0);
        int iy = roundedOffset(dy, toDevice != null && toDevice.getScaleY() < 0);
        int x0 = Math.max(0, ix), x1 = Math.min(width, width + ix);
        int y0 = Math.max(0, (int) Math.floor(dy)), y1 = Math.min(height, height + (int) Math.ceil(dy));
        int left = (both || dx > 0) ? inputEdge(source, width, height, Math.abs(dx), true, box, buffer) : -1;
        int right = (both || dx < 0) ? inputEdge(source, width, height, -Math.abs(dx), true, box, buffer) : -1;
        int top = (both || dy > 0) ? inputEdge(source, width, height, Math.abs(dy), false, box, buffer) : -1;
        int bottom = (both || dy < 0) ? inputEdge(source, width, height, -Math.abs(dy), false, box, buffer) : -1;
        int xLeft = left < 0 ? -1 : left + (int) Math.floor(dx);
        int xRight = right < 0 ? -1 : right + (int) Math.ceil(dx);
        int yTop = top < 0 ? -1 : top + (int) Math.floor(dy);
        int yBottom = bottom < 0 ? -1 : bottom + (int) Math.ceil(dy);
        double fx = dx - Math.floor(dx), fy = dy - Math.floor(dy);
        for (int y = y0; y < y1; y++) {
            int row = (y == yTop ? top : y == yBottom ? bottom : y - iy) * width;
            if (row < 0 || row >= source.length) continue;
            int start = y * width;
            double weight = y == yTop ? 1 - fy : y == yBottom ? fy : 1;
            if (weight < 1) {
                for (int x = x0; x < x1; x++) out[start + x] = covered(source[row + x - ix], weight);
            } else {
                System.arraycopy(source, row + x0 - ix, out, start + x0, x1 - x0);
            }
            if (xLeft >= 0 && xLeft < width) out[start + xLeft] = covered(source[row + left], (1 - fx) * weight);
            if (xRight >= 0 && xRight < width) out[start + xRight] = covered(source[row + right], fx * weight);
        }
        return result;
    }

    private static int roundedOffset(double distance, boolean reverse) {
        return (int) (reverse ? Math.ceil(distance - .5) : Math.floor(distance + .5));
    }

    // 输入的几何框可包含透明对象，描边和前序图元也可能在框外有像素。只扫描需要的一侧。
    private static int inputEdge(int[] pixels, int w, int h, double delta, boolean horizontal,
                                 Rectangle2D box, Rectangle2D buffer) {
        if (delta == (int) delta) return -1;
        int size = horizontal ? w : h, step = delta > 0 ? 1 : -1;
        int limit = step > 0 ? size : -1;
        if (box != null) {
            double start = horizontal ? box.getX() - buffer.getX() : box.getY() - buffer.getY();
            double length = horizontal ? box.getWidth() : box.getHeight();
            double scale = size / (horizontal ? buffer.getWidth() : buffer.getHeight());
            double edge = step > 0 ? Math.floor(start * scale) : Math.ceil((start + length) * scale) - 1;
            limit = (int) Math.clamp(edge, -1, size);
            if (limit == (step > 0 ? -1 : size)) return -1;
        }
        for (int i = step > 0 ? 0 : size - 1; i != limit; i += step) {
            int origin = horizontal ? i : i * w;
            int end = horizontal ? pixels.length : origin + w;
            for (int p = origin; p < end; p += horizontal ? w : 1) {
                if ((pixels[p] >>> 24) != 0) return i;
            }
        }
        return limit < 0 || limit >= size ? -1 : limit;
    }

    private static int covered(int pixel, double weight) {
        int alpha = (int) Math.round((pixel >>> 24) * weight);
        return alpha == 0 ? 0 : alpha << 24 | pixel & 0x00ffffff;
    }

    private static BufferedImage shift(BufferedImage input, double dx, double dy) {
        int width = input.getWidth();
        int height = input.getHeight();
        if (dx == 0 && dy == 0) return copyOf(input);
        BufferedImage result = new BufferedImage(width, height, IMAGE_TYPE);
        // 在整数转换前排除非有限和完全越界的偏移，保留边缘不足一个像素的覆盖。
        if (!(Math.abs(dx) < width && Math.abs(dy) < height)) return result;
        int offsetX = (int) Math.floor(dx), offsetY = (int) Math.floor(dy);
        double fx = dx - offsetX, fy = dy - offsetY;
        int[] source = readPixels(input);
        int[] out = writablePixels(result);
        int x0 = Math.max(0, offsetX), y0 = Math.max(0, offsetY);
        int x1 = Math.min(width, width + offsetX + (fx > 0 ? 1 : 0));
        int y1 = Math.min(height, height + offsetY + (fy > 0 ? 1 : 0));
        if (fx == 0 && fy == 0) {
            for (int y = y0; y < y1; y++) {
                System.arraycopy(source, (y - offsetY) * width + x0 - offsetX, out, y * width + x0, x1 - x0);
            }
            return result;
        }
        // 反向采样四个邻点，画布外视为透明。先预乘再插值，避免半透明边缘混入黑色。
        double w00 = (1 - fx) * (1 - fy), w10 = fx * (1 - fy), w01 = (1 - fx) * fy, w11 = fx * fy;
        for (int y = y0; y < y1; y++) {
            int sy = y - offsetY;
            for (int x = x0; x < x1; x++) {
                int sx = x - offsetX, i = sy * width + sx;
                int p = sy < height && sx < width ? source[i] : 0;
                int q = sy < height && sx > 0 ? source[i - 1] : 0;
                int r = sy > 0 && sx < width ? source[i - width] : 0;
                int s = sy > 0 && sx > 0 ? source[i - width - 1] : 0;
                if (p == q && p == r && p == s) {
                    out[y * width + x] = (p >>> 24) == 0 ? 0 : p;
                    continue;
                }
                double a = (p >>> 24) * w00, b = (q >>> 24) * w10, c = (r >>> 24) * w01, d = (s >>> 24) * w11;
                double alpha = a + b + c + d;
                int opacity = (int) Math.round(alpha);
                if (opacity == 0) continue;
                int color = opacity << 24;
                for (int shift = 0; shift <= 16; shift += 8) {
                    double channel = ((p >> shift) & 255) * a + ((q >> shift) & 255) * b
                            + ((r >> shift) & 255) * c + ((s >> shift) & 255) * d;
                    color |= (int) Math.round(channel / alpha) << shift;
                }
                out[y * width + x] = color;
            }
        }
        return result;
    }

    private static BufferedImage displace(Result input, Result map, Primitive primitive,
                                           double scaleX, double scaleY, boolean linear, Grid grid) {
        String raw = primitive.get("scale");
        SvgNumbers cursor = new SvgNumbers(raw == null ? "" : raw);
        double scale = cursor.number();
        if (!cursor.end() || !Double.isFinite(scale)) scale = 0;
        double dx = scale * scaleX, dy = scale * scaleY;
        AffineTransform toDevice = grid.device;
        BufferedImage source = input.pixels(input.expand(Math.abs(dx) * grid.unitX / 2, Math.abs(dy) * grid.unitY / 2));
        boolean mirrorX = toDevice != null && toDevice.getScaleX() < 0;
        boolean mirrorY = toDevice != null && toDevice.getScaleY() < 0;
        // Skia 将没有可采样区域的位移图折叠为平移，透明像素仍按通道值零反向采样。
        if (map.empty) {
            return shift(source, roundedOffset(-dx / 2, mirrorX), roundedOffset(-dy / 2, mirrorY));
        }
        if (scale == 0) {
            BufferedImage copy = copyOf(source);
            if (linear) LinearPixel.convert(copy);
            return copy;
        }
        BufferedImage result = blankLike(source);
        int[] src = readPixels(source), samples = readPixels(map.pixels()), out = writablePixels(result);
        int w = source.getWidth(), h = source.getHeight();
        var horizontal = new Displacement(primitive.get("xChannelSelector"), dx, linear, mirrorX, out.length);
        var vertical = new Displacement(primitive.get("yChannelSelector"), dy, linear, mirrorY, out.length);
        for (int y = 0, i = 0; y < h; y++) {
            for (int x = 0; x < w; x++, i++) {
                int p = samples[i];
                int sx = x + horizontal.offset(p);
                int sy = y + vertical.offset(p);
                if (sx >= 0 && sx < w && sy >= 0 && sy < h) {
                    int color = src[sy * w + sx];
                    out[i] = linear ? LinearPixel.convert(color) : color;
                }
            }
        }
        return result;
    }

    private static final class Displacement {
        private final int shift;
        private final double scale;
        private final boolean linear, mirror;
        private final int[] steps;

        Displacement(String channel, double scale, boolean linear, boolean mirror, int pixels) {
            shift = switch (channel) {
                case "R" -> 16;
                case "G" -> 8;
                case "B" -> 0;
                case null, default -> 24;
            };
            this.scale = scale;
            this.linear = linear;
            this.mirror = mirror;
            // sRGB 分量要按实际透明度还原预乘采样。其余通道只有 256 个值，小图直接计算。
            steps = pixels >= 1024 && (linear || shift == 24) ? new int[256] : null;
            if (steps != null) {
                for (int c = 0; c < steps.length; c++) steps[c] = compute(c, 255);
            }
        }

        int offset(int p) {
            int alpha = p >>> 24;
            int value = alpha == 0 ? 0 : p >>> shift & 255;
            return steps == null ? compute(value, alpha) : steps[value];
        }

        private int compute(int value, int alpha) {
            double component;
            if (shift == 24 || alpha == 0) component = value / 255.0;
            else if (linear) component = LinearRgb.decode(value);
            else component = ((value * alpha + 127) / 255) / (double) alpha;
            // 查找最近的源像素，半像素边界在设备坐标中向左上取整。
            return roundedOffset(scale * (component - .5), !mirror);
        }
    }

    // 工作图以 8 位线性预乘颜色保存。位移只搬运像素，合并写入和读回时的量化。
    private static final class LinearPixel {
        private static final byte[] CHANNEL = new byte[256 * 256];

        static {
            for (int a = 1; a < 256; a++) {
                for (int c = 0; c < 256; c++) {
                    double value = Math.round(LinearRgb.decode(c) * a) / (double) a;
                    CHANNEL[a << 8 | c] = (byte) LinearRgb.encode(value);
                }
            }
        }

        static void convert(BufferedImage image) {
            int[] pixels = writablePixels(image);
            for (int i = 0; i < pixels.length; i++) pixels[i] = convert(pixels[i]);
        }

        static int convert(int pixel) {
            int row = pixel >>> 16 & 0xff00;
            return pixel & 0xff000000 | (CHANNEL[row | pixel >>> 16 & 255] & 255) << 16
                    | (CHANNEL[row | pixel >>> 8 & 255] & 255) << 8 | CHANNEL[row | pixel & 255] & 255;
        }
    }

    private static BufferedImage tile(Result input, Rectangle2D buffer, boolean linear) {
        Rectangle2D region = input.region;
        if (region == null || region.contains(buffer)) {
            BufferedImage copy = copyOf(input.pixels(buffer));
            if (linear) LinearPixel.convert(copy);
            return copy;
        }
        if (!region.intersects(buffer)) return null;
        int w = input.image.getWidth(), h = input.image.getHeight();
        // 能直接取样时把偏移折算到源下标，避免为了一个小图块复制整幅源图。
        Offset move = input.offset;
        boolean direct = move != null && move.directTile(region);
        int dx = 0, dy = 0;
        if (direct) {
            AffineTransform device = move.grid.device;
            dx = roundedOffset(move.dx, device != null && !move.grid.tilted() && device.getScaleX() < 0);
            dy = roundedOffset(move.dy, device != null && !move.grid.tilted() && device.getScaleY() < 0);
        }
        int[] xs = tileAxis(region.getX(), region.getWidth(), buffer.getX(), buffer.getWidth(), w, dx);
        int[] ys = tileAxis(region.getY(), region.getHeight(), buffer.getY(), buffer.getHeight(), h, dy);
        if (xs == null || ys == null) return null;
        BufferedImage result = blankLike(input.image);
        int[] src = readPixels(direct ? input.image : input.pixels(buffer)), out = writablePixels(result);
        // 每个方向只采样一个周期，再按整行或整块复制，透明空隙也随图块重复。
        for (int y = 0; y < ys.length; y++) {
            if (ys[y] < 0) continue;
            int row = ys[y] * w, start = y * w;
            for (int x = 0; x < xs.length; x++) {
                if (xs[x] < 0) continue;
                int pixel = src[row + xs[x]];
                out[start + x] = linear ? LinearPixel.convert(pixel) : pixel;
            }
            repeat(out, start, xs.length, w);
        }
        repeat(out, 0, ys.length * w, out.length);
        return result;
    }

    private static void repeat(int[] pixels, int start, int filled, int size) {
        while (filled < size) {
            int count = Math.min(filled, size - filled);
            System.arraycopy(pixels, start, pixels, start + filled, count);
            filled += count;
        }
    }

    private static int[] tileAxis(double start, double length, double origin, double extent, int size, int shift) {
        // 图块向内取整，越界部分保持透明。超过一幅画面的外延不再影响可见重复，限制后再求差。
        double scale = size / extent;
        float first = (float) ((start - origin) * scale);
        float last = first + (float) (length * scale);
        int left = (int) Math.max(-size, Math.ceil(first - TILE_EPSILON));
        int right = (int) Math.min(2 * size, Math.floor(last + TILE_EPSILON));
        if (right <= left || right <= 0 || left >= size) return null;
        int period = right - left;
        int[] axis = new int[Math.min(size, period)];
        for (int i = 0; i < axis.length; i++) {
            int sample = left + Math.floorMod(i - left, period);
            int source = sample - shift;
            axis[i] = sample < 0 || sample >= size || source < 0 || source >= size ? -1 : source;
        }
        return axis;
    }

    private static BufferedImage flood(Color color, float opacity, int width, int height) {
        int a = Math.round(color.getAlpha() * opacity);
        BufferedImage result = new BufferedImage(width, height, IMAGE_TYPE);
        // 全透明像素 RGB 清零，避免下游 feColorMatrix（如 luminanceToAlpha）读到脏 RGB。
        if (a > 0) Arrays.fill(writablePixels(result), a << 24 | color.getRGB() & 0x00ffffff);
        return result;
    }
    private static BufferedImage composite(BufferedImage first, BufferedImage second, Primitive node, boolean linear) {
        String operator = lower(node.get("operator"), "over");
        boolean arithmetic = "arithmetic".equals(operator);
        double k1 = number(node.get("k1"), 0.0), k2 = number(node.get("k2"), 0.0);
        double k3 = number(node.get("k3"), 0.0), k4 = number(node.get("k4"), 0.0);

        BufferedImage result = blankLike(first);
        int[] front = readPixels(first), back = readPixels(second), out = writablePixels(result);
        for (int i = 0; i < front.length; i++) {
            int fp = front[i], bp = i < back.length ? back[i] : 0;
            double fa = (fp >>> 24) / 255.0, ba = (bp >>> 24) / 255.0;
            double fr = channel(fp, 16, linear) * fa, fg = channel(fp, 8, linear) * fa, fb = channel(fp, 0, linear) * fa;
            double br = channel(bp, 16, linear) * ba, bg = channel(bp, 8, linear) * ba, bb = channel(bp, 0, linear) * ba;
            double rr, rg, rb, ra;
            if (arithmetic) {
                rr = k1 * fr * br + k2 * fr + k3 * br + k4;
                rg = k1 * fg * bg + k2 * fg + k3 * bg + k4;
                rb = k1 * fb * bb + k2 * fb + k3 * bb + k4;
                ra = k1 * fa * ba + k2 * fa + k3 * ba + k4;
            } else {
                double cf = switch (operator) {
                    case "in", "atop" -> ba;
                    case "out", "xor" -> 1.0 - ba;
                    default -> 1.0;
                };
                double cb = switch (operator) {
                    case "in", "out" -> 0.0;
                    case "lighter" -> 1.0;
                    default -> 1.0 - fa;
                };
                rr = fr * cf + br * cb;
                rg = fg * cf + bg * cb;
                rb = fb * cf + bb * cb;
                ra = fa * cf + ba * cb;
            }
            double alpha = Math.clamp(ra, 0.0, 1.0);
            out[i] = alpha <= 0 ? 0 : pack(rr / alpha, rg / alpha, rb / alpha, alpha, linear);
        }
        return result;
    }

    private static Result merge(SvgNode node, Result first, Map<String, Result> results, Samples samples, boolean linear) {
        BufferedImage result = new BufferedImage(first.image.getWidth(), first.image.getHeight(), IMAGE_TYPE);
        int[] out = writablePixels(result);
        Rectangle2D bounds = null;
        Rectangle2D content = new Rectangle2D.Double();
        var layers = new ArrayList<Result>();
        for (SvgNode mergeNode : node.children()) {
            if (!"femergenode".equals(mergeNode.tag())) continue;
            Result input = resolveInput(Primitive.of(mergeNode, samples), "in", results, first);
            bounds = layers.isEmpty() ? input.region : union(bounds, input.region);
            layers.add(input);
            content = union(content, input.content);
        }
        boolean empty = true;
        for (Result input : layers) {
            if (input.empty) continue;
            empty = false;
            int[] layer = readPixels(input.pixels(content));
            for (int i = 0; i < out.length; i++) out[i] = over(layer[i], out[i], linear);
        }
        return new Result(result, bounds, content, empty, null);
    }

    private static BufferedImage dropShadow(BufferedImage input, Primitive node, PrimitiveScale scale,
                                            Color color, float opacity, boolean linear) {
        // W3C Filter Effects 规范中 feDropShadow 的 dx、dy 与 stdDeviation 默认值均为 2。
        double[] deviation = deviations(node.get("stdDeviation"), 2.0);
        // 阴影只模糊透明度。后续着色和原图合成复用私有缓冲，不修改还在被引用的输入。
        BufferedImage shadow = alphaOf(input);
        blurPixels(shadow, window(deviation[0] * scale.x), window(deviation[1] * scale.y), true);
        tint(shadow, color, opacity);
        double dx = scale.dx(node, 2), dy = scale.dy(node, 2);
        if (dx != 0 || dy != 0) shadow = shift(shadow, dx, dy);
        int[] top = readPixels(input), bottom = writablePixels(shadow);
        for (int i = 0; i < top.length; i++) bottom[i] = over(top[i], bottom[i], linear);
        return shadow;
    }

    private static BufferedImage transfer(BufferedImage input, SvgNode node, Samples samples, boolean linear) {
        Primitive[] functions = new Primitive[4];
        for (SvgNode child : node.children()) {
            int index = switch (child.tag()) {
                case "fefuncb" -> 0;
                case "fefuncg" -> 1;
                case "fefuncr" -> 2;
                case "fefunca" -> 3;
                default -> -1;
            };
            if (index >= 0) functions[index] = Primitive.of(child, samples);
        }
        // 在非预乘通道上生成查找表，逐像素阶段不重复计算幂函数和颜色空间转换。
        int[][] tables = new int[4][256];
        for (int i = 0; i < 4; i++) transferTable(tables[i], functions[i], i * 8, linear && i != 3);
        BufferedImage result = blankLike(input);
        int[] src = readPixels(input), pixels = writablePixels(result);
        for (int i = 0; i < pixels.length; i++) {
            int p = src[i];
            int alpha = tables[3][p >>> 24];
            if ((p >>> 24) == 0) p = 0;
            pixels[i] = alpha == 0 ? 0 : alpha | tables[2][p >>> 16 & 255] | tables[1][p >>> 8 & 255] | tables[0][p & 255];
        }
        return result;
    }

    private static void transferTable(int[] table, Primitive fn, int shift, boolean linear) {
        String type = fn == null ? "identity" : lower(fn.get("type"), "identity");
        double[] values = null;
        double slope = 1, offset = 0, exponent = 1;
        switch (type) {
            case "table", "discrete" -> {
                values = SvgNumbers.list(fn.get("tableValues"));
                if (values.length == 0) type = "identity";
            }
            case "linear" -> {
                slope = number(fn.get("slope"), 1);
                offset = number(fn.get("intercept"), 0);
            }
            case "gamma" -> {
                slope = number(fn.get("amplitude"), 1);
                offset = number(fn.get("offset"), 0);
                exponent = number(fn.get("exponent"), 1);
            }
        }
        for (int i = 0; i < 256; i++) {
            int value = linear ? (int) Math.round(LinearRgb.decode(i) * 255) : i;
            double result = switch (type) {
                case "table" -> {
                    double x = value / 255.0 * (values.length - 1);
                    int j = (int) x;
                    double a = values[j], b = values[Math.min(j + 1, values.length - 1)];
                    yield 255 * (a + (x - j) * (b - a));
                }
                case "discrete" -> 255 * values[Math.min(value * values.length / 255, values.length - 1)];
                case "linear" -> slope * value + 255 * offset;
                case "gamma" -> 255 * (slope * Math.pow(value / 255.0, exponent) + offset);
                default -> value;
            };
            int channel = (int) Math.clamp(result, 0, 255);
            table[i] = (linear ? LinearRgb.encode(channel / 255.0) : channel) << shift;
        }
    }

    // 画布使用非预乘 sRGB。矩阵只转换颜色通道，透明度始终参与线性运算。
    private static BufferedImage colorMatrix(BufferedImage input, Primitive node, boolean linear) {
        double[] m = matrixFor(lower(node.get("type"), "matrix"), SvgNumbers.list(node.get("values")));
        BufferedImage result = blankLike(input);
        int[] src = readPixels(input), pixels = writablePixels(result);
        for (int i = 0; i < pixels.length; i++) {
            int argb = src[i];
            double r = channel(argb, 16, linear), g = channel(argb, 8, linear), b = channel(argb, 0, linear);
            double a = (argb >>> 24) / 255.0;
            double rr = m[0] * r + m[1] * g + m[2] * b + m[3] * a + m[4];
            double gg = m[5] * r + m[6] * g + m[7] * b + m[8] * a + m[9];
            double bb = m[10] * r + m[11] * g + m[12] * b + m[13] * a + m[14];
            double aa = m[15] * r + m[16] * g + m[17] * b + m[18] * a + m[19];
            pixels[i] = pack(rr, gg, bb, aa, linear);
        }
        return result;
    }
    private static double[] matrixFor(String type, double[] values) {
        if ("saturate".equals(type)) {
            double s = values.length > 0 ? values[0] : 1.0;
            return new double[] {0.213 + 0.787 * s, 0.715 - 0.715 * s, 0.072 - 0.072 * s, 0.0, 0.0, 0.213 - 0.213 * s, 0.715 + 0.285 * s, 0.072 - 0.072 * s, 0.0, 0.0, 0.213 - 0.213 * s, 0.715 - 0.715 * s, 0.072 + 0.928 * s, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0};
        }

        if ("huerotate".equals(type)) {
            double radians = Math.toRadians(values.length > 0 ? values[0] : 0.0);
            double cos = Math.cos(radians), sin = Math.sin(radians);
            return new double[] {0.213 + cos * 0.787 - sin * 0.213, 0.715 - cos * 0.715 - sin * 0.715, 0.072 - cos * 0.072 + sin * 0.928, 0.0, 0.0, 0.213 - cos * 0.213 + sin * 0.143, 0.715 + cos * 0.285 + sin * 0.140, 0.072 - cos * 0.072 - sin * 0.283, 0.0, 0.0, 0.213 - cos * 0.213 - sin * 0.787, 0.715 - cos * 0.715 + sin * 0.715, 0.072 + cos * 0.928 + sin * 0.072, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0};
        }

        if ("luminancetoalpha".equals(type)) {
            return new double[] {0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.2125, 0.7154, 0.0721, 0.0, 0.0};
        }
        return values.length >= 20 ? values : new double[] {1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0};
    }
    private static BufferedImage blend(BufferedImage first, BufferedImage second, Primitive node, boolean linear) {
        String mode = lower(node.get("mode"), "normal");
        BufferedImage result = blankLike(first);
        int[] top = readPixels(first), bottom = readPixels(second), out = writablePixels(result);
        double[] mixed = new double[3];
        for (int i = 0; i < top.length; i++) out[i] = blendPixel(top[i], bottom[i], mode, linear, mixed);
        return result;
    }

    /** 图层按实际背景混合。滤镜和 CSS 共用同一套预乘透明度计算。 */
    public static Composite blendComposite(String mode, float opacity) {
        return (source, destination, hints) -> new CompositeContext() {
            private final double[] mixed = new double[3];
            private final boolean argb = ColorModel.getRGBdefault().equals(source)
                    && ColorModel.getRGBdefault().equals(destination);
            private int[] foreground, background;

            @Override
            public void compose(Raster src, Raster dst, WritableRaster out) {
                Object a = null, b = null;
                int width = Math.min(out.getWidth(), Math.min(src.getWidth(), dst.getWidth()));
                int height = Math.min(out.getHeight(), Math.min(src.getHeight(), dst.getHeight()));
                if (argb) {
                    composeArgb(src, dst, out, width, height);
                    return;
                }
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        a = src.getDataElements(src.getMinX() + x, src.getMinY() + y, a);
                        b = dst.getDataElements(dst.getMinX() + x, dst.getMinY() + y, b);
                        int front = source.getRGB(a);
                        if ((front >>> 24) != 0) {
                            if (opacity < 1) front = Math.round((front >>> 24) * opacity) << 24 | front & 0xffffff;
                            int pixel = blendPixel(front, destination.getRGB(b), mode, false, mixed);
                            b = destination.getDataElements(pixel, b);
                        }
                        out.setDataElements(out.getMinX() + x, out.getMinY() + y, b);
                    }
                }
            }

            // 常用非预乘画布按行读取，保留子栅格的偏移与步长。相邻纯色像素只计算一次。
            private void composeArgb(Raster src, Raster dst, WritableRaster out, int width, int height) {
                if (foreground == null || foreground.length < width) {
                    foreground = new int[width];
                    background = new int[width];
                }
                int lastFront = 0, lastBack = 0, lastPixel = 0;
                for (int y = 0; y < height; y++) {
                    src.getDataElements(src.getMinX(), src.getMinY() + y, width, 1, foreground);
                    dst.getDataElements(dst.getMinX(), dst.getMinY() + y, width, 1, background);
                    for (int x = 0; x < width; x++) {
                        int front = foreground[x], back = background[x];
                        if ((front >>> 24) == 0) continue;
                        if (front != lastFront || back != lastBack) {
                            lastFront = front;
                            lastBack = back;
                            if (opacity < 1) front = Math.round((front >>> 24) * opacity) << 24 | front & 0xffffff;
                            lastPixel = blendPixel(front, back, mode, false, mixed);
                        }
                        background[x] = lastPixel;
                    }
                    out.setDataElements(out.getMinX(), out.getMinY() + y, width, 1, background);
                }
            }

            @Override public void dispose() {}
        };
    }

    private static int blendPixel(int front, int back, String mode, boolean linear, double[] mixed) {
        if ((front >>> 24) == 0) return back;
        if ((back >>> 24) == 0) return front;
        double fa = (front >>> 24) / 255.0, ba = (back >>> 24) / 255.0;
        double overlap = fa * ba, alpha = fa + ba - overlap;
        double sr = channel(front, 16, linear), sg = channel(front, 8, linear), sb = channel(front, 0, linear);
        double br = channel(back, 16, linear), bg = channel(back, 8, linear), bb = channel(back, 0, linear);
        switch (mode) {
            case "plus-lighter" -> {
                alpha = Math.min(1, fa + ba);
                return pack((sr * fa + br * ba) / alpha, (sg * fa + bg * ba) / alpha,
                        (sb * fa + bb * ba) / alpha, alpha, linear);
            }
            case "hue", "saturation", "color", "luminosity" -> blendColor(mode, br, bg, bb, sr, sg, sb, mixed);
            default -> {
                mixed[0] = blendChannel(mode, br, sr);
                mixed[1] = blendChannel(mode, bg, sg);
                mixed[2] = blendChannel(mode, bb, sb);
            }
        }
        // 混合函数只作用于重合区域，剩余两部分保留各自的颜色。
        double f = fa - overlap, b = ba - overlap;
        return pack((f * sr + b * br + overlap * mixed[0]) / alpha,
                (f * sg + b * bg + overlap * mixed[1]) / alpha,
                (f * sb + b * bb + overlap * mixed[2]) / alpha, alpha, linear);
    }

    private static double blendChannel(String mode, double b, double s) {
        return switch (mode) {
            case "multiply" -> b * s;
            case "screen" -> b + s - b * s;
            case "darken" -> Math.min(b, s);
            case "lighten" -> Math.max(b, s);
            case "overlay" -> b <= .5 ? 2 * b * s : 1 - 2 * (1 - b) * (1 - s);
            case "hard-light" -> s <= .5 ? 2 * b * s : 1 - 2 * (1 - b) * (1 - s);
            case "color-dodge" -> b == 0 ? 0 : s == 1 ? 1 : Math.min(1, b / (1 - s));
            case "color-burn" -> b == 1 ? 1 : s == 0 ? 0 : 1 - Math.min(1, (1 - b) / s);
            case "soft-light" -> {
                if (s <= .5) yield b - (1 - 2 * s) * b * (1 - b);
                double d = b <= .25 ? ((16 * b - 12) * b + 4) * b : Math.sqrt(b);
                yield b + (2 * s - 1) * (d - b);
            }
            case "difference" -> Math.abs(b - s);
            case "exclusion" -> b + s - 2 * b * s;
            default -> s;
        };
    }

    // 非分离混合保留色相，围绕目标亮度等比缩放色差，同时完成饱和度调整与色域裁剪。
    private static void blendColor(String mode, double br, double bg, double bb,
                                   double sr, double sg, double sb, double[] rgb) {
        boolean sourceHue = "hue".equals(mode) || "color".equals(mode);
        double r = sourceHue ? sr : br, g = sourceHue ? sg : bg, b = sourceHue ? sb : bb;
        double lum = .3 * r + .59 * g + .11 * b;
        double target = "luminosity".equals(mode) ? .3 * sr + .59 * sg + .11 * sb : .3 * br + .59 * bg + .11 * bb;
        double min = Math.min(r, Math.min(g, b)), max = Math.max(r, Math.max(g, b));
        double scale = 1;
        if ("hue".equals(mode) || "saturation".equals(mode)) {
            double sat = sourceHue ? Math.max(br, Math.max(bg, bb)) - Math.min(br, Math.min(bg, bb))
                    : Math.max(sr, Math.max(sg, sb)) - Math.min(sr, Math.min(sg, sb));
            scale = max > min ? sat / (max - min) : 0;
        }
        if (lum > min) scale = Math.min(scale, target / (lum - min));
        if (max > lum) scale = Math.min(scale, (1 - target) / (max - lum));
        rgb[0] = target + (r - lum) * scale;
        rgb[1] = target + (g - lum) * scale;
        rgb[2] = target + (b - lum) * scale;
    }

    public static Rectangle2D region(SvgNode filterNode, Rectangle2D bounds) {
        return region(filterNode, bounds, bounds);
    }

    public static Rectangle2D region(SvgNode filterNode, Rectangle2D objectBounds, Rectangle2D viewport) {
        boolean userSpace = "userSpaceOnUse".equalsIgnoreCase(attr(filterNode, "filterUnits"));
        return resolveRegion(new Primitive(filterNode, null), userSpace ? viewport : objectBounds, userSpace, null);
    }

    public static boolean hasSubregion(SvgNode node) {
        return hasSubregion(new Primitive(node, null));
    }

    private static boolean hasSubregion(Primitive node) {
        return node.get("x") != null || node.get("y") != null
                || node.get("width") != null || node.get("height") != null;
    }

    private static Rectangle2D resolveRegion(Primitive node, Rectangle2D bounds, boolean userSpace, Rectangle2D defaults) {
        double bx = userSpace ? 0 : bounds.getX(), by = userSpace ? 0 : bounds.getY();
        double bw = bounds.getWidth(), bh = bounds.getHeight();
        // 滤镜的默认区域四边各扩展 10%，图元只覆盖显式声明的分量。
        double x = length(node.get("x"), defaults == null ? bx - bw * .1 : defaults.getX(), bx, bw, userSpace);
        double y = length(node.get("y"), defaults == null ? by - bh * .1 : defaults.getY(), by, bh, userSpace);
        double width = length(node.get("width"), defaults == null ? bw * 1.2 : defaults.getWidth(), 0, bw, userSpace);
        double height = length(node.get("height"), defaults == null ? bh * 1.2 : defaults.getHeight(), 0, bh, userSpace);
        return new Rectangle2D.Double(x, y, width, height);
    }

    private static double length(String raw, double fallback, double origin, double extent, boolean userSpace) {
        // 先乘后除，避免 60 × (70 × .01) 略大于 42，向外取整时多保留一列像素。
        boolean percent = raw != null && raw.endsWith("%");
        double basis = userSpace ? extent : 1.0;
        double value = SvgNumbers.length(SvgNumbers.simpleLength(raw), percent ? 100.0 : basis, Double.NaN);
        if (!Double.isFinite(value)) return fallback;
        if (percent) return origin + extent * value / 100.0;
        return userSpace ? value : origin + extent * value;
    }

    private static void clip(BufferedImage image, Rectangle2D region, Rectangle2D bufferRect) {
        if (region.contains(bufferRect)) return;
        // 各原语都生成独立的连续整数缓冲，直接清空边缘，避免每一步都复制整张图。
        int[] pixels = writablePixels(image);
        if (!region.intersects(bufferRect)) {
            Arrays.fill(pixels, 0);
            return;
        }

        double left = region.getMinX(), top = region.getMinY(), right = region.getMaxX(), bottom = region.getMaxY();
        int width = image.getWidth(), height = image.getHeight();
        double sx = width / bufferRect.getWidth();
        double sy = height / bufferRect.getHeight();

        int x0 = (int) Math.clamp(Math.floor((left - bufferRect.getX()) * sx), 0.0, width);
        int y0 = (int) Math.clamp(Math.floor((top - bufferRect.getY()) * sy), 0.0, height);
        int x1 = (int) Math.clamp(Math.ceil((right - bufferRect.getX()) * sx), 0.0, width);
        int y1 = (int) Math.clamp(Math.ceil((bottom - bufferRect.getY()) * sy), 0.0, height);

        Arrays.fill(pixels, 0, y0 * width, 0);
        Arrays.fill(pixels, y1 * width, pixels.length, 0);
        for (int y = y0; y < y1; y++) {
            int start = y * width;
            Arrays.fill(pixels, start, start + x0, 0);
            Arrays.fill(pixels, start + x1, start + width, 0);
        }
    }

    private static String lower(String raw, String fallback) {
        return raw == null || raw.isBlank() ? fallback : raw.trim().toLowerCase(Locale.ROOT);
    }
    private static Result resolveInput(Primitive node, String key, Map<String, Result> results, Result previous) {
        String name = node.get(key);
        if (name == null || name.isEmpty()) return previous;
        if (SOURCE_ALPHA.equals(name)) return results.computeIfAbsent(name, k -> {
            Result source = results.get(SOURCE_GRAPHIC);
            return new Result(alphaOf(source.image), null, source.content, false, null);
        });

        // Blink 对未解析的名字和缺省输入采用同一规则，首个图元回退到源图。
        return results.getOrDefault(name, previous);
    }

    private static String attr(SvgNode node, String key) {
        if (node == null || key == null) return null;

        String inline = node.declarations().inline(key.toLowerCase(Locale.ROOT));
        if (inline != null) return inline;

        String direct = node.attribute(key);
        return direct == null ? null : direct.trim();
    }
    private static double number(String raw, double fallback) {
        return SvgNumbers.length(raw, 100, fallback);
    }
    private static double[] deviations(String raw, double fallback) {
        double[] values = SvgNumbers.list(raw);
        if (values.length == 0) return new double[] {fallback, fallback};
        double sigmaX = Math.max(0.0, values[0]);
        double sigmaY = values.length > 1 ? Math.max(0.0, values[1]) : sigmaX;
        return new double[] {sigmaX, sigmaY};
    }
    private static void tint(BufferedImage input, Color color, double opacity) {
        int[] pixels = writablePixels(input);
        double factor = Math.clamp(opacity, 0.0, 1.0) * (color.getAlpha() / 255.0);
        int rgb = color.getRGB() & 0x00FFFFFF;

        for (int i = 0; i < pixels.length; i++) {
            int a = (int) Math.round((pixels[i] >>> 24) * factor);
            // 全透明阴影像素 RGB 清零，避免下游 feColorMatrix（如 luminanceToAlpha）读到脏颜色。
            pixels[i] = a == 0 ? 0 : (a << 24) | rgb;
        }
    }

    private static BufferedImage alphaOf(BufferedImage source) {
        BufferedImage result = blankLike(source);
        int[] input = readPixels(source), output = writablePixels(result);
        for (int i = 0; i < output.length; i++) output[i] = input[i] & 0xff000000;
        return result;
    }

    private static BufferedImage blankLike(BufferedImage source) {
        return new BufferedImage(source.getWidth(), source.getHeight(), IMAGE_TYPE);
    }

    private static BufferedImage copyOf(BufferedImage source) {
        BufferedImage result = blankLike(source);
        int[] output = writablePixels(result);
        System.arraycopy(readPixels(source), 0, output, 0, output.length);
        return result;
    }

    // 仅在只读时共享底层数组。预乘位图及子图像需要先转换到连续的非预乘格式。
    private static int[] readPixels(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        if (image.getType() == IMAGE_TYPE && image.getRaster().getDataBuffer() instanceof DataBufferInt db
                && db.getOffset() == 0 && db.getData().length == width * height) return db.getData();
        return image.getRGB(0, 0, width, height, null, 0, width);
    }

    // 只用于滤镜内部独立分配的连续 ARGB 图像，外部输入和命名结果只读。
    private static int[] writablePixels(BufferedImage image) {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }

    private static int over(int front, int back, boolean linear) {
        int alpha = front >>> 24;
        if (alpha == 0) return back;
        if (alpha == 255 || (back >>> 24) == 0) return front;
        double fa = alpha / 255.0, ba = (back >>> 24) / 255.0 * (1 - fa);
        double out = fa + ba;
        return pack((channel(front, 16, linear) * fa + channel(back, 16, linear) * ba) / out,
                (channel(front, 8, linear) * fa + channel(back, 8, linear) * ba) / out,
                (channel(front, 0, linear) * fa + channel(back, 0, linear) * ba) / out, out, linear);
    }

    private static double channel(int argb, int shift, boolean linear) {
        if ((argb >>> 24) == 0) return 0;
        int value = argb >>> shift & 255;
        return linear ? LinearRgb.decode(value) : value / 255.0;
    }

    private static int pack(double red, double green, double blue, double alpha, boolean linear) {
        int a = (int) Math.round(Math.clamp(alpha, 0.0, 1.0) * 255.0);
        if (a == 0) return 0;
        if (linear) return a << 24 | LinearRgb.encode(red) << 16 | LinearRgb.encode(green) << 8 | LinearRgb.encode(blue);
        int r = (int) Math.round(Math.clamp(red, 0.0, 1.0) * 255.0);
        int g = (int) Math.round(Math.clamp(green, 0.0, 1.0) * 255.0);
        int b = (int) Math.round(Math.clamp(blue, 0.0, 1.0) * 255.0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
