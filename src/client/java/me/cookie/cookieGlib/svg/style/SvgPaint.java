package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import java.awt.Color;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class SvgPaint {

    private SvgPaint() {
    }

    /** 单独解析画笔时默认使用根视口，嵌套绘制由渲染器传入当前视口。 */
    public static Paint of(SvgNode root, SvgStyle style, String raw, Rectangle2D bounds) {
        if (root == null) return of(null, style, raw, bounds, 1, 1);
        var box = root.viewBox();
        double width = box == null ? SvgNumbers.length(root.attribute("width"), Double.NaN, 1) : box.width();
        double height = box == null ? SvgNumbers.length(root.attribute("height"), Double.NaN, 1) : box.height();
        return of(root, style, raw, bounds, width, height);
    }

    public static Paint of(SvgNode root, SvgStyle style, String raw, Rectangle2D bounds,
                           double viewportWidth, double viewportHeight) {
        return of(root, style, raw, bounds, viewportWidth, viewportHeight, null);
    }

    public static Paint of(SvgNode root, SvgStyle style, String raw, Rectangle2D bounds,
                           double viewportWidth, double viewportHeight, StopSampler sampler) {
        if (raw == null) {
            return null;
        }

        String value = raw.trim();
        if (value.isEmpty() || "none".equalsIgnoreCase(value)) {
            return null;
        }

        if (value.regionMatches(true, 0, "url(", 0, 4)) {
            Paint paint = gradient(root, style.rules(), value, bounds, viewportWidth, viewportHeight, sampler);
            if (paint != null) return paint;
            // 后备值只允许颜色或 none，避免递归解析一串无效的 url 引用。
            int close = value.indexOf(')', 4);
            if (close < 0) return null;
            value = value.substring(close + 1).trim();
        }
        if ("currentcolor".equalsIgnoreCase(value)) return style.color("color", Color.BLACK);
        return SvgStyle.parseColor(value);
    }

    private static Paint gradient(SvgNode root, List<SvgStyle.Rule> rules, String raw, Rectangle2D bounds,
                                  double viewportWidth, double viewportHeight, StopSampler sampler) {
        String id = innerId(raw);
        if (id == null || root == null) {
            return null;
        }

        SvgNode node = root.index().get(id);
        if (node == null) {
            return null;
        }

        // 逐级查找缺省属性，色标只采用最近一组。限制引用深度并截断循环。
        boolean initialUnits = "userSpaceOnUse".equals(node.attribute("gradientUnits"));
        List<Gradient> chain = new ArrayList<>();
        Gradient stopSource = null;
        for (SvgNode current = node; current != null && chain.size() < 32; ) {
            if (!("lineargradient".equals(current.tag()) || "radialgradient".equals(current.tag()))) break;
            Gradient entry = sampler == null ? new Gradient(current, Map.of())
                    : sampler.gradient(current, initialUnits ? viewportWidth : 1, initialUnits ? viewportHeight : 1);
            if (chain.contains(entry)) break;
            chain.add(entry);
            if (stopSource == null && current.children().stream().anyMatch(child -> "stop".equals(child.tag()))) {
                stopSource = entry;
            }
            String href = entry.values().getOrDefault("href", entry.values().getOrDefault("xlink:href", current.href()));
            String trimmedHref = href == null ? null : href.trim();
            current = trimmedHref != null && trimmedHref.startsWith("#") ? root.index().get(trimmedHref.substring(1)) : null;
        }
        if (stopSource == null) return null;
        // 引用可复用色标，插值空间仍取自当前渐变的计算样式。
        SvgStyle style = SvgStyle.definition(node, rules, chain.getFirst().values());
        SvgStyle parent = stopSource.node() == node ? style
                : SvgStyle.definition(stopSource.node(), rules, stopSource.values());
        List<Color> colors = new ArrayList<>();
        List<Float> stops = new ArrayList<>();
        collectStops(stopSource.node(), parent, colors, stops, sampler);
        if (colors.size() == 1) {
            return colors.get(0);
        }

        String interpolation = style.get("color-interpolation", "sRGB").trim();
        MultipleGradientPaint.ColorSpaceType space = "linearRGB".equalsIgnoreCase(interpolation)
                ? MultipleGradientPaint.ColorSpaceType.LINEAR_RGB : MultipleGradientPaint.ColorSpaceType.SRGB;
        boolean userSpace = "userSpaceOnUse".equals(attribute(chain, "gradientUnits"));
        // 继承或动画可能改变 gradientUnits，混合单位插值要以最终坐标系为准。
        double width = userSpace ? viewportWidth : 1;
        double height = userSpace ? viewportHeight : 1;
        if (sampler != null && userSpace != initialUnits) {
            chain.replaceAll(entry -> sampler.gradient(entry.node(), width, height));
        }
        AffineTransform transform = SvgTransform.parse(attribute(chain, "gradientTransform"));
        MultipleGradientPaint.CycleMethod cycle = switch (attribute(chain, "spreadMethod")) {
            case "repeat" -> MultipleGradientPaint.CycleMethod.REPEAT;
            case "reflect" -> MultipleGradientPaint.CycleMethod.REFLECT;
            case null, default -> MultipleGradientPaint.CycleMethod.NO_CYCLE;
        };
        AffineTransform paintTransform;
        if (userSpace) {
            paintTransform = transform == null ? new AffineTransform() : new AffineTransform(transform);
        } else {
            Rectangle2D box = bounds == null ? new Rectangle2D.Double(0, 0, 1, 1) : bounds;
            double bw = box.getWidth();
            double bh = box.getHeight();
            if (!(bw > 0.0) && !(bh > 0.0)) {
                return colors.getFirst();
            }
            // objectBoundingBox 渐变坐标与 gradientTransform 均位于 [0, 1] 归一化空间，复合后再映射到对象包围盒。
            paintTransform = new AffineTransform(bw > 0.0 ? bw : 1.0, 0.0, 0.0, bh > 0.0 ? bh : 1.0,
                    box.getX(), box.getY());
            if (transform != null) {
                paintTransform.concatenate(transform);
            }
        }

        double det = paintTransform.getDeterminant();
        if (!Double.isFinite(det) || Math.abs(det) <= 1.0e-12) {
            return colors.getFirst();
        }

        // 包围盒渐变已由 paintTransform 缩放，只有用户空间渐变需要按当前视口解析百分比。
        if ("radialgradient".equalsIgnoreCase(node.tag())) {
            double diagonal = Math.hypot(width, height) / Math.sqrt(2);
            float cx = coord(chain, "cx", width, width / 2);
            float cy = coord(chain, "cy", height, height / 2);
            float radius = coord(chain, "r", diagonal, diagonal / 2);
            float startRadius = Math.max(0, coord(chain, "fr", diagonal, 0));
            float fx = coord(chain, "fx", width, cx);
            float fy = coord(chain, "fy", height, cy);
            if (!Float.isFinite(cx) || !Float.isFinite(cy) || !Float.isFinite(radius) || !(radius > 0.0f)) {
                return colors.getLast();
            }

            Point2D center = new Point2D.Float(cx, cy);
            Point2D focus = new Point2D.Float(fx, fy);
            if (startRadius == radius && center.equals(focus)) return new Color(0, true);
            // 起始圆更大时交换两圆，并反向映射色标。
            boolean reverse = startRadius > radius;
            if (reverse) {
                Point2D outerCenter = focus;
                focus = center;
                center = outerCenter;
                float outer = startRadius;
                startRadius = radius;
                radius = outer;
                Collections.reverse(colors);
            }
            // AWT 从半径为零的焦点出发。沿两圆圆心连线反推焦点，让起始圆恰好对应 fr/r。
            double start = startRadius < radius ? (double) startRadius / radius : 0;
            double dist = focus.distance(center);
            if (dist > 0 && (start > 0 || dist >= radius)) {
                // AWT 要求焦点在圆内，越界时沿圆心到焦点的射线移到内边界。
                double scale = 1 / (1 - start);
                if (dist * scale >= radius) scale = radius * 0.9999 / dist;
                focus = new Point2D.Double(center.getX() + (focus.getX() - center.getX()) * scale,
                        center.getY() + (focus.getY() - center.getY()) * scale);
            }

            return new RadialGradientPaint(center, radius, focus, normalizeStops(stops, start, reverse),
                    colors.toArray(Color[]::new), cycle, space, paintTransform);
        }

        float x1 = coord(chain, "x1", width, 0);
        float y1 = coord(chain, "y1", height, 0);
        float x2 = coord(chain, "x2", width, width);
        float y2 = coord(chain, "y2", height, 0);
        if (!Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(x2) || !Float.isFinite(y2)
                || (Math.abs(x1 - x2) < 1.0e-6f && Math.abs(y1 - y2) < 1.0e-6f)) {
            return colors.getLast();
        }

        return new LinearGradientPaint(new Point2D.Float(x1, y1), new Point2D.Float(x2, y2),
                normalizeStops(stops, 0, false), colors.toArray(Color[]::new), cycle, space, paintTransform);
    }

    private static float[] normalizeStops(List<Float> stops, double start, boolean reverse) {
        int n = stops.size();
        float[] fractions = new float[n];
        float prev = 0.0f;
        for (int i = 0; i < n; i++) {
            Float raw = stops.get(i);
            float value = raw == null || !Float.isFinite(raw) ? prev : Math.clamp(raw, 0.0f, 1.0f);
            if (value < prev) value = prev;
            // 先映射到两圆之间，再处理浮点舍入后重合的色标。
            fractions[reverse ? n - 1 - i : i] = (float) (start + (1 - start) * (reverse ? 1 - value : value));
            prev = value;
        }
        // 保证严格递增且不超过 1.0：前向微调重复值、末位超 1.0 时反向微调，避免整体缩放引发浮点碰撞。
        for (int i = 1; i < n; i++) {
            if (fractions[i] <= fractions[i - 1]) {
                fractions[i] = Math.nextUp(fractions[i - 1]);
            }
        }
        if (n > 0 && fractions[n - 1] > 1.0f) {
            fractions[n - 1] = 1.0f;
            for (int i = n - 2; i >= 0; i--) {
                if (fractions[i] >= fractions[i + 1]) {
                    fractions[i] = Math.nextDown(fractions[i + 1]);
                }
            }
        }
        return fractions;
    }

    private record Gradient(SvgNode node, Map<String, String> values) {
    }

    private static String attribute(List<Gradient> chain, String key) {
        for (Gradient gradient : chain) {
            String value = gradient.values().get(key);
            if (value == null) value = gradient.node().attribute(key);
            if (value != null) return value;
        }
        return null;
    }

    private static float coord(List<Gradient> chain, String key, double basis, double fallback) {
        return (float) SvgNumbers.length(attribute(chain, key), basis, fallback);
    }

    /** 同一帧中直接引用和通过 href 继承的渐变共享动态色标，坐标则按视口区分。 */
    public static final class StopSampler {
        private record GradientKey(SvgNode node, double width, double height) {
            double basis(String name) {
                return switch (name) {
                    case "x1", "x2", "cx", "fx" -> width;
                    case "y1", "y2", "cy", "fy" -> height;
                    case "r", "fr" -> Math.hypot(width, height) / Math.sqrt(2);
                    default -> Double.NaN;
                };
            }
        }

        private final long timeMs;
        private final Map<SvgNode, SvgStyle> samples = new IdentityHashMap<>();
        private final Map<GradientKey, Gradient> gradients = new HashMap<>();
        private int uses;

        public StopSampler(long timeMs) {
            this.timeMs = timeMs;
        }

        public int uses() {
            return uses;
        }

        private Gradient gradient(SvgNode node, double width, double height) {
            if (!SvgAnimation.animated(node)) return new Gradient(node, Map.of());
            // 延迟动画和命中缓存的引用也必须阻止当前图层缓存首帧。
            uses++;
            return gradients.computeIfAbsent(new GradientKey(node, width, height),
                    key -> new Gradient(node, SvgAnimation.overrides(node, timeMs, key::basis)));
        }

        private SvgStyle sample(SvgNode child, SvgStyle parent, List<SvgStyle.Rule> rules) {
            // 延迟开始的动画和同帧缓存命中也要计入当前图层的动态依赖。
            uses++;
            return samples.computeIfAbsent(child, stop -> SvgStyle.sampled(parent, stop, rules, timeMs,
                    key -> "offset".equals(key) || "stop-opacity".equals(key) ? 1.0 : Double.NaN));
        }
    }

    private static void collectStops(SvgNode gradient, SvgStyle parent,
                                     List<Color> colors, List<Float> stops, StopSampler sampler) {
        List<SvgStyle.Rule> rules = parent.rules();
        for (SvgNode child : gradient.children()) {
            if (!"stop".equals(child.tag())) {
                continue;
            }

            SvgStyle stop = sampler != null && SvgAnimation.animated(child)
                    ? sampler.sample(child, parent, rules) : SvgStyle.of(parent, child, rules, Map.of());
            String rawOffset = stop.get("offset", child.attribute("offset"));
            float offset = (float) Math.clamp(SvgNumbers.length(rawOffset, 1.0, 0.0), 0.0, 1.0);
            Color color = stop.color("stop-color", Color.BLACK);
            int a = Math.round(color.getAlpha() * stop.opacity("stop-opacity", 1.0f));
            colors.add(new Color(color.getRed(), color.getGreen(), color.getBlue(), a));
            stops.add(offset);
        }
    }

    public static String innerId(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (!trimmed.regionMatches(true, 0, "url(", 0, 4)) return null;

        int close = trimmed.indexOf(')', 4);
        if (close < 0) return null;

        String ref = trimmed.substring(4, close).trim();
        if (ref.length() >= 2 && (ref.charAt(0) == '\'' || ref.charAt(0) == '"')
                && ref.charAt(0) == ref.charAt(ref.length() - 1)) {
            ref = ref.substring(1, ref.length() - 1);
        }
        return ref.startsWith("#") && ref.length() > 1 ? ref.substring(1) : null;
    }
}
