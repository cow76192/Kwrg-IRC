package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.shape.SvgPathMeasure;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.Shape;
import java.awt.geom.AffineTransform;

/** 按路径方向和起始偏移，将文字的行内坐标映射到路径弧长。 */
final class SvgTextPath {
    private final boolean reverse;
    private SvgPathMeasure measure;
    private double offset;

    SvgTextPath(SvgParser.Document document, SvgNode node, SvgStyle style, SvgRenderer.Viewport viewport, long time) {
        reverse = "right".equalsIgnoreCase(node.attribute("side"));
        AffineTransform transform = null;
        double authorLength = 0;
        var inline = node.attribute("path");
        Shape shape;
        if (inline != null && !inline.isBlank()) {
            shape = SvgPath.parse(inline);
        } else {
            SvgNode target = SvgRenderer.resolve(document, node.href());
            if (target == null || !"path".equals(target.tag())) return;
            SvgStyle pathStyle = SvgRenderer.sample(document, null, target, time, viewport);
            transform = SvgRenderer.localTransform(document, target, pathStyle, time, viewport);
            shape = SvgRenderer.shapeOf(target, viewport, pathStyle);
            if (shape == null) return;
            authorLength = SvgNumbers.length(pathStyle.get("pathLength", target.attribute("pathLength")), 1, 0);
        }
        double tolerance = Math.max(0.001, 0.04 / Math.max(0.001, viewport.scale()));
        measure = SvgPathMeasure.of(shape, transform, tolerance, SvgRenderer::allowPathSegments);
        if (measure == null) return;
        String start = style.get("startOffset", node.attribute("startOffset"));
        offset = style.length(start, measure.length(), 0);
        if (authorLength > 0 && start != null && !start.trim().endsWith("%")) offset *= measure.length() / authorLength;
    }

    SvgPathMeasure.Sample at(double position) {
        return measure == null || measure.length() == 0 ? null : measure.sample(position + offset, reverse);
    }

    SvgPathMeasure.Sample end() {
        return measure == null || measure.length() == 0 ? null : measure.sample(measure.length(), reverse);
    }
}
