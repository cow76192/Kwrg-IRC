package me.cookie.cookieGlib.svg.effect;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SvgFilter {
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
        private final double width, height;
        private final Map<SvgNode, SvgStyle> styles = new IdentityHashMap<>();

        public Samples(SvgNode filter, List<SvgStyle.Rule> rules, long timeMs, double width, double height) {
            this.timeMs = timeMs;
            this.rules = rules;
            boolean objectBox = usesObjectBoxForPrimitives(filter);
            this.width = objectBox ? 1 : width;
            this.height = objectBox ? 1 : height;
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
            return styles.computeIfAbsent(node, n -> SvgStyle.sampled(null, n, rules, timeMs, this::basis));
        }
    }

    private record Primitive(SvgNode node, SvgStyle style) {
        static Primitive of(SvgNode node, Samples samples) {
            return new Primitive(node, samples != null && SvgAnimation.animated(node) ? samples.sample(node) : null);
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
            long cost = primitivePixelCost(tag, Primitive.of(child, samples), pixels, scaleX, scaleY);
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
        BufferedImage input = source == null ? new BufferedImage(1, 1, IMAGE_TYPE) : source;

        if (filterNode == null) {
            return copyOf(input);
        }
        try {
            return render(filterNode, input, objectBounds, viewport, bufferRect, scaleX, scaleY, rules, samples);
        } catch (RuntimeException ex) {
            return copyOf(input);
        }
    }

    private static BufferedImage render(SvgNode filterNode, BufferedImage source, Rectangle2D objectBounds,
                                        Rectangle2D viewport, Rectangle2D bufferRect, float rawScaleX, float rawScaleY,
                                        List<SvgStyle.Rule> rules, Samples samples) {
        int width = source.getWidth();
        int height = source.getHeight();
        float scaleX = rawScaleX > 0.0f && Float.isFinite(rawScaleX) ? rawScaleX : 1.0f;
        float scaleY = rawScaleY > 0.0f && Float.isFinite(rawScaleY) ? rawScaleY : 1.0f;
        if (width <= 0 || height <= 0) return copyOf(source);

        Rectangle2D defaultRect = new Rectangle2D.Double(0.0, 0.0, width / (double) scaleX, height / (double) scaleY);
        Rectangle2D buf = bufferRect != null && bufferRect.getWidth() > 0.0 && bufferRect.getHeight() > 0.0
                ? bufferRect : defaultRect;
        Rectangle2D box = objectBounds != null && objectBounds.getWidth() > 0.0 && objectBounds.getHeight() > 0.0
                ? objectBounds : buf;
        List<SvgNode> children = filterNode.children();
        if (children == null || children.isEmpty()) return copyOf(source);
        if (viewport == null || viewport.isEmpty()) viewport = buf;
        Rectangle2D region = region(filterNode, box, viewport);
        if (region.isEmpty() || !region.intersects(buf)) return new BufferedImage(width, height, IMAGE_TYPE);
        boolean primitiveUserSpace = !usesObjectBoxForPrimitives(filterNode);
        Rectangle2D primitiveBounds = primitiveUserSpace ? viewport : box;
        // 图元距离只受各轴长度影响，不加包围盒原点。图元子区域仍在局部坐标系中单独裁剪。
        PrimitiveScale scale = primitiveUserSpace
                ? new PrimitiveScale(scaleX, scaleY, viewport.getWidth(), viewport.getHeight())
                : new PrimitiveScale(box.getWidth() * scaleX, box.getHeight() * scaleY, 1, 1);

        // 渲染帧外直接调用时也使用独立预算，确保任何入口都不会被长滤镜链拖垮。
        Budget budget = FRAME_BUDGET.get();
        if (budget == null) budget = new Budget();
        long pixels = (long) width * height;

        Map<String, BufferedImage> results = new LinkedHashMap<>();
        results.put(SOURCE_GRAPHIC, source);

        BufferedImage previous = null;
        SvgStyle filterStyle = null;
        for (SvgNode child : children) {
            if (child == null) continue;
            String tag = lower(child.tag(), "");

            Primitive primitive = Primitive.of(child, samples);
            if (!budget.tryConsume(primitiveCount(tag, child), primitivePixelCost(tag, primitive, pixels, scaleX, scaleY))) {
                break;
            }

            BufferedImage first = resolveInput(primitive, "in", results, previous, source);

            BufferedImage produced = switch (tag) {
                case "fegaussianblur" -> blur(first, deviations(primitive.get("stdDeviation"), 0.0), scale);
                case "feoffset" -> scale.offset(first, primitive, 0.0);
                case "feflood", "fedropshadow", "fecolormatrix" -> {
                    // 只在需要着色时计算定义处的样式，同一滤镜的图元共享父级变量和颜色。
                    SvgStyle style = primitive.style();
                    if (style == null) {
                        if (filterStyle == null) filterStyle = SvgStyle.definition(filterNode, rules);
                        style = SvgStyle.of(filterStyle, child, rules, Map.of());
                    }
                    if ("fecolormatrix".equals(tag)) {
                        String space = style.get("color-interpolation-filters", "linearRGB").trim();
                        yield colorMatrix(first, primitive, !"sRGB".equalsIgnoreCase(space));
                    }
                    Color color = style.color("flood-color", Color.BLACK);
                    float opacity = style.opacity("flood-opacity", 1);
                    yield "feflood".equals(tag) ? flood(color, opacity, width, height)
                            : dropShadow(first, primitive, scale, color, opacity);
                }
                case "fecomposite" -> composite(first, resolveInput(primitive, "in2", results, previous, source), primitive);
                case "femerge" -> merge(child, first, results, source, samples);
                case "feblend" -> blend(first, resolveInput(primitive, "in2", results, previous, source), primitive);
                default -> null;
            };
            if (produced == null) continue;
            // 先取图元子区域与滤镜区域的交集，再写入命名结果或交给下一图元。
            Rectangle2D output = hasSubregion(primitive)
                    ? region.createIntersection(resolveRegion(primitive, primitiveBounds, primitiveUserSpace, region))
                    : region;
            clip(produced, output, buf);

            String name = primitive.get("result");
            if (name != null && !name.isEmpty()) {
                results.put(name, produced);
                trimResults(results, width, height);
            }
            previous = produced;
        }
        return previous == null ? copyOf(source) : previous;
    }

    private static int primitiveCount(String tag, SvgNode child) {
        if ("femerge".equals(tag)) {
            List<SvgNode> nodes = child.children();
            return nodes == null || nodes.isEmpty() ? 1 : nodes.size();
        }
        return 1;
    }

    private static long primitivePixelCost(String tag, Primitive child, long pixels, float scaleX, float scaleY) {
        return switch (tag) {
            case "fegaussianblur" -> {
                double[] deviation = deviations(child.get("stdDeviation"), 0.0);
                // 3 轮水平/垂直盒式模糊加预乘拷贝共约 7 遍全图像素遍历。
                yield (deviation[0] * scaleX > 0.0 || deviation[1] * scaleY > 0.0) ? 7L * pixels : pixels;
            }
            case "fedropshadow" -> {
                // W3C Filter Effects 规范中 feDropShadow 的 stdDeviation 默认值为 2。
                double[] deviation = deviations(child.get("stdDeviation"), 2.0);
                // 投影含提取透明度、可选模糊、染色、平移和叠加合成。
                yield (deviation[0] > 0.0 || deviation[1] > 0.0) ? 11L * pixels : 4L * pixels;
            }
            case "femerge" -> {
                List<SvgNode> nodes = child.node().children();
                yield (long) (nodes == null || nodes.isEmpty() ? 1 : nodes.size()) * pixels;
            }
            case "fecomposite", "fecolormatrix", "feblend" -> 2L * pixels;
            case "feoffset", "feflood" -> pixels;
            default -> 0L;
        };
    }
    private static void trimResults(Map<String, BufferedImage> results, int width, int height) {
        int reserved = 1 + (results.containsKey(SOURCE_ALPHA) ? 1 : 0);
        while (results.size() > MAX_RESULTS + reserved) {
            String eldest = firstRemovable(results);
            if (eldest == null) {
                return;
            }
            results.remove(eldest);
        }

        long pixels = (long) Math.max(1, width) * Math.max(1, height);
        while (results.size() > reserved && pixels * (results.size() - reserved) > MAX_RESULT_PIXELS) {
            String eldest = firstRemovable(results);
            if (eldest == null) {
                return;
            }
            results.remove(eldest);
        }
    }

    private static String firstRemovable(Map<String, BufferedImage> results) {
        for (String key : results.keySet()) {
            if (!SOURCE_GRAPHIC.equals(key) && !SOURCE_ALPHA.equals(key) && !BACKGROUND_IMAGE.equals(key)) {
                return key;
            }
        }
        return null;
    }

    public static boolean usesObjectBoxForPrimitives(SvgNode filter) {
        return "objectBoundingBox".equalsIgnoreCase(attr(filter, "primitiveUnits"));
    }

    private record PrimitiveScale(double x, double y, double percentBasisX, double percentBasisY) {
        BufferedImage offset(BufferedImage input, Primitive node, double fallback) {
            double dx = SvgNumbers.length(node.get("dx"), percentBasisX, fallback);
            double dy = SvgNumbers.length(node.get("dy"), percentBasisY, fallback);
            return shift(input, dx * x, dy * y);
        }
    }

    private static BufferedImage blur(BufferedImage input, double[] deviation, PrimitiveScale scale) {
        double sigmaX = deviation[0] * scale.x;
        double sigmaY = deviation[1] * scale.y;
        if (sigmaX <= 0.0 && sigmaY <= 0.0) return copyOf(input);

        int width = input.getWidth();
        int height = input.getHeight();
        // 对预乘透明度后的颜色通道求平均，避免透明像素使光晕变暗。
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.drawImage(input, 0, 0, null);
        } finally {
            graphics.dispose();
        }

        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        int[] scratch = new int[pixels.length];
        for (int pass = 0; pass < 3; pass++) {
            boxPass(pixels, scratch, width, height, radiusOf(sigmaX), true);
            boxPass(scratch, pixels, width, height, radiusOf(sigmaY), false);
        }
        return image;
    }
    private static int radiusOf(double sigma) {
        return (int) Math.min(1024, Math.round(sigma));
    }
    private static void boxPass(int[] pixels, int[] out, int width, int height, int radius, boolean horizontal) {
        int limit = horizontal ? width : height;
        int span = Math.min(radius, Math.max(0, limit - 1));
        if (span < 1) {
            System.arraycopy(pixels, 0, out, 0, pixels.length);
            return;
        }

        int taps = span * 2 + 1;
        int lines = horizontal ? height : width, stride = horizontal ? 1 : width, run = horizontal ? width : height;
        for (int line = 0; line < lines; line++) {
            int base = horizontal ? line * width : line;
            int sa = span, sr = span, sg = span, sb = span;
            for (int step = 0; step <= span; step++) {
                int argb = pixels[base + step * stride];
                sa += argb >>> 24;
                sr += (argb >> 16) & 0xFF;
                sg += (argb >> 8) & 0xFF;
                sb += argb & 0xFF;
            }

            for (int step = 0; step < run; step++) {
                out[base + step * stride] = (sa / taps << 24) | (sr / taps << 16) | (sg / taps << 8) | (sb / taps);
                int leaving = step < span ? 0 : pixels[base + (step - span) * stride];
                int entering = step + span + 1 >= run ? 0 : pixels[base + (step + span + 1) * stride];
                sa += (entering >>> 24) - (leaving >>> 24);
                sr += ((entering >> 16) & 0xFF) - ((leaving >> 16) & 0xFF);
                sg += ((entering >> 8) & 0xFF) - ((leaving >> 8) & 0xFF);
                sb += (entering & 0xFF) - (leaving & 0xFF);
            }
        }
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
        int[] source = pixelsOf(input);
        int[] out = ((DataBufferInt) result.getRaster().getDataBuffer()).getData();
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
    private static BufferedImage flood(Color color, float opacity, int width, int height) {
        int a = Math.round(color.getAlpha() * opacity);
        int[] pixels = new int[width * height];
        // 全透明像素 RGB 清零，避免下游 feColorMatrix（如 luminanceToAlpha）读到脏 RGB。
        Arrays.fill(pixels, a == 0 ? 0 : (a << 24) | (color.getRGB() & 0x00FFFFFF));
        return imageOf(pixels, width, height);
    }
    private static BufferedImage composite(BufferedImage first, BufferedImage second, Primitive node) {
        String operator = lower(node.get("operator"), "over");
        boolean arithmetic = "arithmetic".equals(operator);
        double k1 = number(node.get("k1"), 0.0), k2 = number(node.get("k2"), 0.0);
        double k3 = number(node.get("k3"), 0.0), k4 = number(node.get("k4"), 0.0);

        int[] front = pixelsOf(first), back = pixelsOf(second), out = new int[front.length];
        for (int i = 0; i < front.length; i++) {
            int fp = front[i], bp = i < back.length ? back[i] : 0;
            double fa = (fp >>> 24) / 255.0, ba = (bp >>> 24) / 255.0;
            double fr = ((fp >> 16) & 0xFF) / 255.0 * fa, fg = ((fp >> 8) & 0xFF) / 255.0 * fa, fb = (fp & 0xFF) / 255.0 * fa;
            double br = ((bp >> 16) & 0xFF) / 255.0 * ba, bg = ((bp >> 8) & 0xFF) / 255.0 * ba, bb = (bp & 0xFF) / 255.0 * ba;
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
                    default -> 1.0 - fa;
                };
                rr = fr * cf + br * cb;
                rg = fg * cf + bg * cb;
                rb = fb * cf + bb * cb;
                ra = fa * cf + ba * cb;
            }
            double alpha = Math.clamp(ra, 0.0, 1.0);
            out[i] = alpha <= 0.0 ? 0 : pack(rr / alpha, rg / alpha, rb / alpha, alpha);
        }
        return imageOf(out, first.getWidth(), first.getHeight());
    }
    private static BufferedImage merge(SvgNode node, BufferedImage first, Map<String, BufferedImage> results,
                                       BufferedImage source, Samples samples) {
        List<SvgNode> nodes = node.children();
        if (nodes == null || nodes.isEmpty()) return copyOf(first);
        BufferedImage result = new BufferedImage(first.getWidth(), first.getHeight(), IMAGE_TYPE);
        Graphics2D graphics = result.createGraphics();
        try {
            for (SvgNode mergeNode : nodes) {
                if (!"femergenode".equals(mergeNode.tag())) continue;
                graphics.drawImage(resolveInput(Primitive.of(mergeNode, samples), "in", results, first, source), 0, 0, null);
            }
        } finally {
            graphics.dispose();
        }
        return result;
    }
    private static BufferedImage dropShadow(BufferedImage input, Primitive node, PrimitiveScale scale,
                                            Color color, float opacity) {
        // W3C Filter Effects 规范中 feDropShadow 的 dx、dy 与 stdDeviation 默认值均为 2。
        double[] deviation = deviations(node.get("stdDeviation"), 2.0);
        BufferedImage alpha = alphaOf(input);
        BufferedImage shadow = deviation[0] > 0.0 || deviation[1] > 0.0 ? blur(alpha, deviation, scale) : alpha;

        shadow = tint(shadow, color, opacity);
        shadow = scale.offset(shadow, node, 2.0);

        int[] top = pixelsOf(input), bottom = pixelsOf(shadow);
        for (int i = 0; i < top.length; i++) top[i] = over(top[i], i < bottom.length ? bottom[i] : 0);
        return imageOf(top, input.getWidth(), input.getHeight());
    }
    // 画布使用非预乘 sRGB。矩阵只转换颜色通道，透明度始终参与线性运算。
    private static final class LinearRgb {
        static final double[] DECODE = new double[256];
        private static final byte[] ENCODE = new byte[65536];

        static {
            for (int i = 0; i < DECODE.length; i++) {
                double value = i / 255.0;
                DECODE[i] = value <= .04045 ? value / 12.92 : Math.pow((value + .055) / 1.055, 2.4);
            }
            // 用 16 位线性索引保留暗部精度，避免逐像素执行幂运算。
            for (int i = 0; i < ENCODE.length; i++) {
                double value = i / 65535.0;
                double srgb = value <= .0031308 ? value * 12.92 : 1.055 * Math.pow(value, 1.0 / 2.4) - .055;
                ENCODE[i] = (byte) Math.round(srgb * 255.0);
            }
        }

        static int encode(double value) {
            return ENCODE[(int) Math.round(Math.clamp(value, 0.0, 1.0) * 65535)] & 255;
        }
    }

    private static BufferedImage colorMatrix(BufferedImage input, Primitive node, boolean linear) {
        double[] m = matrixFor(lower(node.get("type"), "matrix"), SvgNumbers.list(node.get("values")));
        int[] pixels = pixelsOf(input);
        for (int i = 0; i < pixels.length; i++) {
            int argb = pixels[i];
            int red = (argb >> 16) & 255, green = (argb >> 8) & 255, blue = argb & 255;
            double r = linear ? LinearRgb.DECODE[red] : red / 255.0;
            double g = linear ? LinearRgb.DECODE[green] : green / 255.0;
            double b = linear ? LinearRgb.DECODE[blue] : blue / 255.0;
            double a = (argb >>> 24) / 255.0;
            double rr = m[0] * r + m[1] * g + m[2] * b + m[3] * a + m[4];
            double gg = m[5] * r + m[6] * g + m[7] * b + m[8] * a + m[9];
            double bb = m[10] * r + m[11] * g + m[12] * b + m[13] * a + m[14];
            double aa = m[15] * r + m[16] * g + m[17] * b + m[18] * a + m[19];
            pixels[i] = linear ? (int) Math.round(Math.clamp(aa, 0.0, 1.0) * 255) << 24
                    | LinearRgb.encode(rr) << 16 | LinearRgb.encode(gg) << 8 | LinearRgb.encode(bb)
                    : pack(rr, gg, bb, aa);
        }
        return imageOf(pixels, input.getWidth(), input.getHeight());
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
    private static BufferedImage blend(BufferedImage first, BufferedImage second, Primitive node) {
        String mode = lower(node.get("mode"), "normal");
        int[] top = pixelsOf(first), bottom = pixelsOf(second), out = new int[top.length];
        for (int i = 0; i < top.length; i++) {
            int front = top[i], back = i < bottom.length ? bottom[i] : 0;
            double fa = (front >>> 24) / 255.0, ba = (back >>> 24) / 255.0;
            double backgroundAlpha = ba * (1.0 - fa);
            double alpha = fa + backgroundAlpha;
            if (alpha == 0.0) continue;
            double sr = ((front >> 16) & 0xFF) / 255.0, sg = ((front >> 8) & 0xFF) / 255.0, sb = (front & 0xFF) / 255.0;
            double br = ((back >> 16) & 0xFF) / 255.0, bg = ((back >> 8) & 0xFF) / 255.0, bb = (back & 0xFF) / 255.0;
            double rr = (fa * ((1.0 - ba) * sr + ba * blendChannel(mode, br, sr)) + backgroundAlpha * br) / alpha;
            double rg = (fa * ((1.0 - ba) * sg + ba * blendChannel(mode, bg, sg)) + backgroundAlpha * bg) / alpha;
            double rb = (fa * ((1.0 - ba) * sb + ba * blendChannel(mode, bb, sb)) + backgroundAlpha * bb) / alpha;
            out[i] = pack(rr, rg, rb, alpha);
        }
        return imageOf(out, first.getWidth(), first.getHeight());
    }
    private static double blendChannel(String mode, double backdrop, double source) {
        return switch (mode) {
            case "multiply" -> backdrop * source;
            case "screen" -> backdrop + source - backdrop * source;
            case "darken" -> Math.min(backdrop, source);
            case "lighten" -> Math.max(backdrop, source);
            default -> source;
        };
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
        double value = SvgNumbers.length(raw, percent ? 100.0 : basis, Double.NaN);
        if (!Double.isFinite(value)) return fallback;
        if (percent) return origin + extent * value / 100.0;
        return userSpace ? value : origin + extent * value;
    }

    private static void clip(BufferedImage image, Rectangle2D region, Rectangle2D bufferRect) {
        if (region.contains(bufferRect)) return;
        // 各原语都生成独立的连续整数缓冲，直接清空边缘，避免每一步都复制整张图。
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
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
    private static BufferedImage resolveInput(Primitive node, String key, Map<String, BufferedImage> results, BufferedImage previous, BufferedImage source) {
        String name = node.get(key);
        if (name == null || name.isEmpty()) return previous == null ? source : previous;

        if (SOURCE_GRAPHIC.equalsIgnoreCase(name)) return source;

        if (SOURCE_ALPHA.equals(name)) return results.computeIfAbsent(name, k -> alphaOf(source));

        BufferedImage known = results.get(name);
        return known == null ? new BufferedImage(source.getWidth(), source.getHeight(), IMAGE_TYPE) : known;
    }
    private static String attr(SvgNode node, String key) {
        if (node == null || key == null) return null;

        String style = node.attribute("style");
        if (style != null) {
            String inline = SvgStyle.parseDeclarations(style).get(key.toLowerCase(Locale.ROOT));
            if (inline != null) return inline;
        }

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
    private static BufferedImage tint(BufferedImage input, Color color, double opacity) {
        int[] pixels = pixelsOf(input);
        double factor = Math.clamp(opacity, 0.0, 1.0) * (color.getAlpha() / 255.0);
        int rgb = color.getRGB() & 0x00FFFFFF;

        for (int i = 0; i < pixels.length; i++) {
            int a = (int) Math.round((pixels[i] >>> 24) * factor);
            // 全透明阴影像素 RGB 清零，避免下游 feColorMatrix（如 luminanceToAlpha）读到脏颜色。
            pixels[i] = a == 0 ? 0 : (a << 24) | rgb;
        }
        return imageOf(pixels, input.getWidth(), input.getHeight());
    }
    private static BufferedImage alphaOf(BufferedImage source) {
        int[] pixels = pixelsOf(source);
        for (int i = 0; i < pixels.length; i++) pixels[i] &= 0xFF000000;
        return imageOf(pixels, source.getWidth(), source.getHeight());
    }
    private static BufferedImage copyOf(BufferedImage source) {
        return imageOf(pixelsOf(source), Math.max(1, source.getWidth()), Math.max(1, source.getHeight()));
    }
    private static int[] pixelsOf(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = new int[Math.max(1, width) * Math.max(1, height)];
        if (width > 0 && height > 0) {
            // 直通 ARGB 缓冲直接拷贝，预乘或其他格式交由 getRGB 自动解预乘。
            if (image.getType() == IMAGE_TYPE && image.getRaster().getDataBuffer() instanceof DataBufferInt db
                    && db.getOffset() == 0 && db.getData().length == pixels.length) {
                System.arraycopy(db.getData(), 0, pixels, 0, pixels.length);
            } else {
                image.getRGB(0, 0, width, height, pixels, 0, width);
            }
        }
        return pixels;
    }
    private static BufferedImage imageOf(int[] pixels, int width, int height) {
        BufferedImage image = new BufferedImage(Math.max(1, width), Math.max(1, height), IMAGE_TYPE);
        if (width > 0 && height > 0) {
            int[] dst = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            System.arraycopy(pixels, 0, dst, 0, Math.min(pixels.length, dst.length));
        }
        return image;
    }
    private static int over(int front, int back) {
        int alpha = front >>> 24;
        if (alpha == 0) return back;
        if (alpha == 255) return front;

        double fa = alpha / 255.0, ba = (back >>> 24) / 255.0, inv = 1.0 - fa;
        double outA = fa + ba * inv;
        double fr = ((front >> 16) & 0xFF) / 255.0 * fa, fg = ((front >> 8) & 0xFF) / 255.0 * fa, fb = (front & 0xFF) / 255.0 * fa;
        double br = ((back >> 16) & 0xFF) / 255.0 * ba, bg = ((back >> 8) & 0xFF) / 255.0 * ba, bb = (back & 0xFF) / 255.0 * ba;
        return pack((fr + br * inv) / outA, (fg + bg * inv) / outA, (fb + bb * inv) / outA, outA);
    }
    private static int pack(double red, double green, double blue, double alpha) {
        int a = (int) Math.round(Math.clamp(alpha, 0.0, 1.0) * 255.0);
        int r = (int) Math.round(Math.clamp(red, 0.0, 1.0) * 255.0);
        int g = (int) Math.round(Math.clamp(green, 0.0, 1.0) * 255.0);
        int b = (int) Math.round(Math.clamp(blue, 0.0, 1.0) * 255.0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
