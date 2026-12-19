package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import java.awt.Color;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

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
        if (raw == null) {
            return null;
        }

        String value = raw.trim();
        if (value.isEmpty() || value.equals("none")) {
            return null;
        }

        if (value.equals("currentColor")) {
            return style.color("color", Color.BLACK);
        }

        if (value.startsWith("url(")) {
            return gradient(root, style.rules(), value, bounds, viewportWidth, viewportHeight);
        }
        return SvgStyle.parseColor(value);
    }

    private static Paint gradient(SvgNode root, List<SvgStyle.Rule> rules, String raw, Rectangle2D bounds,
                                  double viewportWidth, double viewportHeight) {
        String id = innerId(raw);
        if (id == null || root == null) {
            return null;
        }

        SvgNode node = root.index().get(id);
        if (node == null) {
            return null;
        }

        List<Color> colors = new ArrayList<>();
        List<Float> stops = new ArrayList<>();
        // 逐级查找缺省属性，色标只采用最近一组。限制引用深度并截断循环。
        List<SvgNode> chain = new ArrayList<>();
        for (SvgNode current = node; current != null && chain.size() < 32; ) {
            if (chain.contains(current) || !("lineargradient".equals(current.tag())
                    || "radialgradient".equals(current.tag()))) break;
            chain.add(current);
            if (colors.isEmpty()) collectStops(current, rules, colors, stops);
            String href = current.href();
            current = href != null && href.startsWith("#") ? root.index().get(href.substring(1)) : null;
        }
        if (colors.isEmpty()) {
            return null;
        }

        if (colors.size() == 1) {
            return colors.get(0);
        }

        float[] fractions = normalizeStops(stops);
        Color[] array = colors.toArray(new Color[0]);
        boolean userSpace = "userSpaceOnUse".equals(attribute(chain, "gradientUnits"));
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
                return array[0];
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
            return array[0];
        }

        // 包围盒渐变已由 paintTransform 缩放，只有用户空间渐变需要按当前视口解析百分比。
        double width = userSpace ? viewportWidth : 1;
        double height = userSpace ? viewportHeight : 1;
        if ("radialgradient".equalsIgnoreCase(node.tag())) {
            double diagonal = Math.hypot(width, height) / Math.sqrt(2);
            float cx = coord(chain, "cx", width, width / 2);
            float cy = coord(chain, "cy", height, height / 2);
            float radius = coord(chain, "r", diagonal, diagonal / 2);
            float fx = coord(chain, "fx", width, cx);
            float fy = coord(chain, "fy", height, cy);
            if (!Float.isFinite(cx) || !Float.isFinite(cy) || !Float.isFinite(radius) || !(radius > 0.0f)) {
                return array[array.length - 1];
            }

            Point2D center = new Point2D.Float(cx, cy);
            Point2D focus = new Point2D.Float(fx, fy);
            if (focus.distance(center) >= radius) {
                focus = center;
            }

            return new RadialGradientPaint(center, radius, focus, fractions, array,
                    cycle, MultipleGradientPaint.ColorSpaceType.SRGB,
                    paintTransform);
        }

        float x1 = coord(chain, "x1", width, 0);
        float y1 = coord(chain, "y1", height, 0);
        float x2 = coord(chain, "x2", width, width);
        float y2 = coord(chain, "y2", height, 0);
        if (!Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(x2) || !Float.isFinite(y2)
                || (Math.abs(x1 - x2) < 1.0e-6f && Math.abs(y1 - y2) < 1.0e-6f)) {
            return array[array.length - 1];
        }

        return new LinearGradientPaint(new Point2D.Float(x1, y1), new Point2D.Float(x2, y2), fractions, array,
                cycle, MultipleGradientPaint.ColorSpaceType.SRGB,
                paintTransform);
    }

    private static float[] normalizeStops(List<Float> stops) {
        float[] fractions = new float[stops.size()];
        float previous = 0.0f;
        for (int i = 0; i < fractions.length; i++) {
            Float raw = stops.get(i);
            float value = raw == null || Float.isNaN(raw) ? previous : Math.max(0.0f, Math.min(1.0f, raw));
            if (i > 0 && value <= previous) {
                value = previous + 1.0e-5f;
            }
            fractions[i] = value;
            previous = value;
        }

        float last = fractions.length == 0 ? 0.0f : fractions[fractions.length - 1];
        if (last > 1.0f) {
            float factor = 1.0f / last;
            for (int i = 0; i < fractions.length; i++) {
                fractions[i] *= factor;
            }
        }
        return fractions;
    }

    private static String attribute(List<SvgNode> chain, String key) {
        for (SvgNode gradient : chain) {
            String value = gradient.attribute(key);
            if (value != null) return value;
        }
        return null;
    }

    private static float coord(List<SvgNode> chain, String key, double basis, double fallback) {
        return (float) SvgNumbers.length(attribute(chain, key), basis, fallback);
    }

    private static void collectStops(SvgNode gradient, List<SvgStyle.Rule> rules,
                                     List<Color> colors, List<Float> stops) {
        if (gradient.children().stream().noneMatch(child -> "stop".equals(child.tag()))) return;
        SvgStyle parent = SvgStyle.definition(gradient, rules);
        for (SvgNode child : gradient.children()) {
            if (!"stop".equals(child.tag())) {
                continue;
            }

            float offset = 0.0f;
            String rawOffset = child.attribute("offset");
            if (rawOffset != null) {
                String trimmed = rawOffset.trim();
                offset = trimmed.endsWith("%")
                        ? SvgStyle.parseNumber(trimmed.substring(0, trimmed.length() - 1), 0.0f) / 100.0f
                        : SvgStyle.parseNumber(trimmed, 0.0f);
            }

            if (offset < 0.0f) {
                offset = 0.0f;
            }
            if (offset > 1.0f) {
                offset = 1.0f;
            }

            SvgStyle stop = SvgStyle.of(parent, child, rules, java.util.Map.of());
            Color color = stop.color("stop-color", Color.BLACK);
            int a = Math.round(color.getAlpha() * stop.opacity("stop-opacity", 1.0f));
            colors.add(new Color(color.getRed(), color.getGreen(), color.getBlue(), a));
            stops.add(offset);
        }
    }

    public static String innerId(String raw) {
        if (raw == null || !raw.startsWith("url(")) return null;

        int close = raw.indexOf(')', 4);
        if (close < 0) return null;

        String ref = raw.substring(4, close).trim();
        if (ref.length() >= 2 && (ref.charAt(0) == '\'' || ref.charAt(0) == '"')
                && ref.charAt(0) == ref.charAt(ref.length() - 1)) {
            ref = ref.substring(1, ref.length() - 1);
        }
        return ref.startsWith("#") && ref.length() > 1 ? ref.substring(1) : null;
    }
}
