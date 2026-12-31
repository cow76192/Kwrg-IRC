package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgViewBox;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import java.awt.Color;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.TexturePaint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.ColorModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class SvgPaint {
    private static final AffineTransform PIXEL_CENTER = AffineTransform.getTranslateInstance(-0.5, -0.5);
    // Skia 分别在创建渐变和选择双圆求解器时判断退化与近似重合。
    private static final double DEGENERATE = 0x1.0p-15;
    static final float NEARLY_ZERO = 0x1.0p-12f;

    private SvgPaint() {
    }

    // 图案变换作用在局部坐标，只有 AWT 纹理需要在设备空间修正采样中心。
    private record MappedPaint(Paint source, AffineTransform transform) implements Paint {
        @Override
        public PaintContext createContext(ColorModel cm, Rectangle deviceBounds, Rectangle2D userBounds,
                                          AffineTransform world, RenderingHints hints) {
            AffineTransform mapping = new AffineTransform(world);
            mapping.concatenate(transform);
            if (source instanceof TexturePaint) mapping.preConcatenate(PIXEL_CENTER);
            return source.createContext(cm, deviceBounds, userBounds, mapping, hints);
        }

        @Override public int getTransparency() { return source.getTransparency(); }
    }

    public static Paint mapped(Paint paint, AffineTransform transform) {
        if (paint instanceof TexturePaint texture) {
            // 纹理与目标都以像素中心对齐。先偏移半个纹素，再在设备空间修正半个像素。
            var region = texture.getAnchorRect();
            var tx = new AffineTransform(transform);
            tx.translate(region.getWidth() / (2 * texture.getImage().getWidth()),
                    region.getHeight() / (2 * texture.getImage().getHeight()));
            return new MappedPaint(texture, tx);
        }
        return transform.isIdentity() ? paint : new MappedPaint(paint, transform);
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
            return fallback(style, value);
        }
        if ("currentcolor".equalsIgnoreCase(value)) return style.color("color", Color.BLACK);
        return SvgStyle.parseColor(value);
    }

    /** 后备值只允许颜色或 none，避免递归解析无效的 url 引用。 */
    public static Color fallback(SvgStyle style, String raw) {
        int close = raw.indexOf(')', 4);
        if (close < 0) return null;
        String value = raw.substring(close + 1).trim();
        if ("currentcolor".equalsIgnoreCase(value)) return style.color("color", Color.BLACK);
        return SvgStyle.parseColor(value);
    }

    /** 软件和矢量管线共用渐变继承、单位、动画和双圆参数。 */
    public static Paint gradient(SvgNode root, List<SvgStyle.Rule> rules, String raw, Rectangle2D bounds,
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
        SvgViewBox definition = SvgViewBox.definition(node, viewportWidth, viewportHeight);
        viewportWidth = definition.width();
        viewportHeight = definition.height();
        List<Gradient> chain = new ArrayList<>();
        Gradient stopSource = null;
        for (SvgNode current = node; current != null && chain.size() < 32; ) {
            if (!("lineargradient".equals(current.tag()) || "radialgradient".equals(current.tag()))) break;
            Gradient entry = sampler == null ? new Gradient(current, Map.of())
                    : sampler.gradient(current, rules, viewportWidth, viewportHeight);
            if (chain.contains(entry)) break;
            chain.add(entry);
            if (stopSource == null && current.children().stream().anyMatch(child -> "stop".equals(child.tag()))) {
                stopSource = entry;
            }
            String href = entry.values().getOrDefault("href", entry.values().getOrDefault("xlink:href", current.href()));
            String trimmedHref = href == null ? null : href.trim();
            current = trimmedHref != null && trimmedHref.startsWith("#") ? root.index().get(trimmedHref.substring(1)) : null;
        }
        if (chain.isEmpty()) return null;
        var animations = sampler == null ? Map.<String, SvgCssAnimation>of() : sampler.animations;
        long time = sampler == null ? 0 : sampler.timeMs;
        boolean userSpace = "userSpaceOnUse".equals(attribute(chain, "gradientUnits"));
        if (!userSpace && bounds != null && bounds.isEmpty()) return null;
        // 完成动画采样后，再将当前帧的长度映射到继承或指定的渐变坐标系。
        double width = userSpace ? viewportWidth : 1;
        double height = userSpace ? viewportHeight : 1;
        SvgStyle style = SvgStyle.definition(node, rules, chain.getFirst().values(), animations, time);
        AffineTransform transform = gradientTransform(chain, style, viewportWidth, viewportHeight, animations, time);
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
            // objectBoundingBox 渐变坐标与 gradientTransform 均位于 [0, 1] 归一化空间，复合后再映射到对象包围盒。
            paintTransform = new AffineTransform(box.getWidth(), 0, 0, box.getHeight(),
                    box.getX(), box.getY());
            if (transform != null) {
                paintTransform.concatenate(transform);
            }
        }

        double det = paintTransform.getDeterminant();
        if (!Double.isFinite(det) || det == 0) return null;
        // 有效但没有色标的渐变绘制透明色。只有无效引用和不可逆映射使用后备色。
        if (stopSource == null) return new Color(0, true);
        SvgStyle parent = stopSource.node() == node ? style
                : SvgStyle.definition(stopSource.node(), rules, stopSource.values(), animations, time);
        List<Color> colors = new ArrayList<>();
        List<Float> stops = new ArrayList<>();
        collectStops(stopSource.node(), parent, colors, stops, sampler);
        if (colors.size() == 1) return colors.getFirst();
        String interpolation = style.get("color-interpolation", "sRGB").trim();
        MultipleGradientPaint.ColorSpaceType space = "linearRGB".equalsIgnoreCase(interpolation)
                ? MultipleGradientPaint.ColorSpaceType.LINEAR_RGB : MultipleGradientPaint.ColorSpaceType.SRGB;
        float[] offsets = normalizeStops(stops);
        Color[] palette = colors.toArray(Color[]::new);

        // 包围盒渐变已由 paintTransform 缩放，只有用户空间渐变需要按当前视口解析百分比。
        if ("radialgradient".equalsIgnoreCase(node.tag())) {
            double diagonal = Math.hypot(width, height) / Math.sqrt(2);
            float cx = coord(chain, style, "cx", width, width / 2);
            float cy = coord(chain, style, "cy", height, height / 2);
            float radius = coord(chain, style, "r", diagonal, diagonal / 2);
            float startRadius = Math.max(0, coord(chain, style, "fr", diagonal, 0));
            float fx = coord(chain, style, "fx", width, cx);
            float fy = coord(chain, style, "fy", height, cy);
            if (!Float.isFinite(cx) || !Float.isFinite(cy) || !Float.isFinite(radius) || radius < 0
                    || !Float.isFinite(fx) || !Float.isFinite(fy) || !Float.isFinite(startRadius)) {
                return degenerate(offsets, palette, space, cycle);
            }

            double distance = Math.hypot(cx - fx, cy - fy);
            double difference = Math.abs(radius - startRadius);
            if (distance <= DEGENERATE && difference <= DEGENERATE) {
                if (radius <= DEGENERATE || cycle != MultipleGradientPaint.CycleMethod.NO_CYCLE) {
                    return degenerate(offsets, palette, space, cycle);
                }
                // 夹紧模式下两圆重合形成硬边，内部只显示首色，外部只显示末色。
                startRadius = radius;
                cx = fx;
                cy = fy;
            } else if (distance <= DEGENERATE && startRadius <= DEGENERATE) {
                startRadius = 0;
                cx = fx;
                cy = fy;
            } else if (distance <= NEARLY_ZERO) {
                if (difference <= NEARLY_ZERO) return Color.BLACK;
                fx = cx;
                fy = cy;
            } else if (difference <= NEARLY_ZERO) {
                radius = startRadius;
            }

            Point2D center = new Point2D.Float(cx, cy);
            Point2D focus = new Point2D.Float(fx, fy);
            return new SvgGradient(true, focus, startRadius, center, radius, offsets, palette, cycle, space, paintTransform);
        }

        float x1 = coord(chain, style, "x1", width, 0);
        float y1 = coord(chain, style, "y1", height, 0);
        float x2 = coord(chain, style, "x2", width, width);
        float y2 = coord(chain, style, "y2", height, 0);
        if (!Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(x2) || !Float.isFinite(y2)
                || Math.hypot(x1 - x2, y1 - y2) <= DEGENERATE) {
            return degenerate(offsets, palette, space, cycle);
        }
        Point2D from = new Point2D.Float(x1, y1), to = new Point2D.Float(x2, y2);
        return new SvgGradient(false, from, 0, to, 0, offsets, palette, cycle, space, paintTransform);
    }

    private static Color degenerate(float[] stops, Color[] colors, MultipleGradientPaint.ColorSpaceType space,
                                    MultipleGradientPaint.CycleMethod cycle) {
        return cycle == MultipleGradientPaint.CycleMethod.NO_CYCLE ? colors[colors.length - 1]
                : SvgGradient.average(stops, colors, space);
    }

    private static AffineTransform gradientTransform(List<Gradient> chain, SvgStyle style, double width, double height,
                                                      Map<String, SvgCssAnimation> animations, long time) {
        for (Gradient entry : chain) {
            SvgStyle current = entry == chain.getFirst() ? style
                    : SvgStyle.definition(entry.node(), style.rules(), entry.values(), animations, time);
            String sampled = entry.values().get("gradientTransform");
            AffineTransform transform = sampled != null ? SvgTransform.parse(sampled)
                    : current.readTransform(entry.node(), width, height);
            for (String shorthand : current.animationList()) {
                SvgCssAnimation animation = animations.get(shorthand);
                if (animation == null || !animation.changesTransform() || current.isImportant("transform")) continue;
                transform = animation.transform(current, time, transform, width, height);
            }
            if (transform != null) {
                if (current.get("transform-origin") == null) return transform;
                return SvgTransform.Origin.of(current, new Rectangle2D.Double(0, 0, width, height)).apply(transform);
            }
        }
        return null;
    }

    private static float[] normalizeStops(List<Float> stops) {
        float[] fractions = new float[stops.size()];
        float previous = 0;
        for (int i = 0; i < fractions.length; i++) {
            float value = stops.get(i);
            if (Float.isFinite(value)) previous = Math.clamp(value, previous, 1);
            fractions[i] = previous;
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

    private static float coord(List<Gradient> chain, SvgStyle style, String key, double basis, double fallback) {
        // 线性和径向渐变之间可复用色标与通用属性，坐标只从同类渐变继承。
        for (Gradient entry : chain) {
            if (!entry.node().tag().equals(chain.getFirst().node().tag())) continue;
            String raw = entry.values().get(key);
            if (raw == null) raw = SvgNumbers.simpleLength(entry.node().attribute(key));
            if (raw != null) return (float) style.length(raw, basis, fallback);
        }
        return (float) fallback;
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
        private final Map<String, SvgCssAnimation> animations;
        private final Map<SvgNode, SvgStyle> samples = new IdentityHashMap<>();
        private final Map<GradientKey, Gradient> gradients = new HashMap<>();
        private int uses;

        public StopSampler(long timeMs) {
            this(timeMs, Map.of());
        }

        public StopSampler(long timeMs, Map<String, SvgCssAnimation> animations) {
            this.timeMs = timeMs;
            this.animations = animations;
        }

        public int uses() {
            return uses;
        }

        private Gradient gradient(SvgNode node, List<SvgStyle.Rule> rules, double width, double height) {
            if (!SvgAnimation.animated(node)) return new Gradient(node, Map.of());
            // 延迟动画和命中缓存的引用也必须阻止当前图层缓存首帧。
            uses++;
            return gradients.computeIfAbsent(new GradientKey(node, width, height), key -> {
                SvgStyle base = SvgStyle.definition(node, rules);
                return new Gradient(node, SvgAnimation.overrides(node, timeMs, key::basis, base));
            });
        }

        private SvgStyle sample(SvgNode child, SvgStyle parent, List<SvgStyle.Rule> rules) {
            // 延迟开始的动画和同帧缓存命中也要计入当前图层的动态依赖。
            uses++;
            return samples.computeIfAbsent(child, stop -> SvgStyle.sampled(parent, stop, rules, timeMs,
                    key -> "offset".equals(key) || "stop-opacity".equals(key) ? 1.0 : Double.NaN)
                    .sampleCss(animations, timeMs));
        }
    }

    private static void collectStops(SvgNode gradient, SvgStyle parent,
                                     List<Color> colors, List<Float> stops, StopSampler sampler) {
        List<SvgStyle.Rule> rules = parent.rules();
        for (SvgNode child : gradient.children()) {
            if (!"stop".equals(child.tag())) {
                continue;
            }

            SvgStyle stop = sampler != null && (!sampler.animations.isEmpty() || SvgAnimation.animated(child))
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
