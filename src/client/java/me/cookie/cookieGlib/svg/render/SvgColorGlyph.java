package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.style.SvgGradient;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.freetype.FT_COLR_Paint;
import org.lwjgl.util.freetype.FT_ClipBox;
import org.lwjgl.util.freetype.FT_Color;
import org.lwjgl.util.freetype.FT_ColorIndex;
import org.lwjgl.util.freetype.FT_ColorLine;
import org.lwjgl.util.freetype.FT_ColorStop;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_OpaquePaint;
import org.lwjgl.util.freetype.FT_PaintLinearGradient;
import org.lwjgl.util.freetype.FT_Palette_Data;
import org.lwjgl.util.freetype.FT_Vector;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.util.freetype.FreeType.*;

/**
 * 读取本机表情字体中的 COLR v1 图层。原生迭代器只在本次打开字体期间有效，缓存只保留合成后的位图。
 * @see <a href="https://learn.microsoft.com/typography/opentype/spec/colr">OpenType 彩色字形</a>
 */
final class SvgColorGlyph {
    private static final int MAX_DEPTH = 12;
    private static final int MAX_PAINTS = 384;
    private final FT_Face face;
    private final FT_Color.Buffer palette;
    private final FT_COLR_Paint.Buffer paints;
    private final FT_OpaquePaint.Buffer layers;
    private final FT_ClipBox box;
    private final FT_ColorStop stop;
    private final Map<Integer, Path2D.Float> outlines = new HashMap<>();
    private final double scale;
    private int remaining;

    static SvgColorGlyph create(FT_Face face, MemoryStack stack, int size) {
        var data = FT_Palette_Data.calloc(stack);
        var pointer = stack.callocPointer(1);
        if (FT_Palette_Data_Get(face, data) != 0 || data.num_palette_entries() == 0
                || FT_Palette_Select(face, (short) 0, pointer) != 0 || pointer.get(0) == 0) return null;
        var colors = FT_Color.create(pointer.get(0), Short.toUnsignedInt(data.num_palette_entries()));
        return new SvgColorGlyph(face, stack, size, colors);
    }

    private SvgColorGlyph(FT_Face face, MemoryStack stack, int size, FT_Color.Buffer colors) {
        this.face = face;
        palette = colors;
        scale = (double) size / face.units_per_EM();
        paints = FT_COLR_Paint.calloc(MAX_DEPTH, stack);
        layers = FT_OpaquePaint.calloc(MAX_DEPTH + 1, stack);
        box = FT_ClipBox.calloc(stack);
        stop = FT_ColorStop.calloc(stack);
        // LWJGL 通过 libffi 按值传递画笔，为布尔返回值留出完整机器字，避免覆盖相邻的原生结构。
        stack.callocLong(1);
    }

    SvgSystemFont.Glyph render(int id) {
        var root = layers.get(0);
        root.clear();
        if (!FT_Get_Color_Glyph_Paint(face, id, FT_COLOR_NO_ROOT_TRANSFORM, root)
                || !FT_Get_Color_Glyph_ClipBox(face, id, box)) return null;
        // 裁剪框的单位是 1/64 像素，向外取整后仅在最终写入位图时翻转纵轴。
        int left = (int) Math.floor(box.bottom_left().x() / 64.0);
        int top = (int) Math.ceil(box.top_right().y() / 64.0);
        int w = (int) Math.ceil(box.top_right().x() / 64.0) - left;
        int h = top - (int) Math.floor(box.bottom_left().y() / 64.0);
        if (w <= 0 || h <= 0 || w > 192 || h > 192) return null;
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.translate(-left, top);
            g.scale(scale, -scale);
            outlines.clear();
            remaining = MAX_PAINTS;
            if (!draw(g, root, 0, new AffineTransform(), null)) return null;
            return new SvgSystemFont.Glyph(null, 0, 0, image, left, top);
        } finally {
            g.dispose();
        }
    }

    // PaintGlyph 之前的矩阵同时作用于轮廓和颜色，之后的矩阵只能改变颜色坐标。
    private boolean draw(Graphics2D g, FT_OpaquePaint handle, int depth, AffineTransform tx, Shape shape) {
        if (depth >= MAX_DEPTH || --remaining < 0) return false;
        var paint = paints.get(depth);
        if (!FT_Get_Paint(face, handle, paint)) return false;
        switch (paint.format()) {
            case FT_COLR_PAINTFORMAT_COLR_LAYERS -> {
                var it = paint.u_colr_layers().layer_iterator();
                if (it.num_layers() > remaining || shape != null) return false;
                var child = layers.get(depth + 1);
                for (int i = 0; i < it.num_layers(); i++) {
                    if (!FT_Get_Paint_Layers(face, it, child) || !draw(g, child, depth + 1, tx, null)) return false;
                }
                return true;
            }
            case FT_COLR_PAINTFORMAT_GLYPH -> {
                if (shape != null) return false;
                var glyph = paint.u_glyph();
                int id = glyph.glyphID();
                Path2D.Float path = outlines.get(id);
                if (path == null) {
                    if (FT_Load_Glyph(face, id, FT_LOAD_NO_SCALE) != 0) return false;
                    path = SvgSystemFont.Native.path(face.glyph().outline());
                    if (path == null) return false;
                    outlines.put(id, path);
                }
                return draw(g, glyph.paint(), depth + 1, tx, tx.isIdentity() ? path : tx.createTransformedShape(path));
            }
            case FT_COLR_PAINTFORMAT_TRANSFORM -> {
                var node = paint.u_transform();
                var m = node.affine();
                var next = new AffineTransform(tx);
                next.concatenate(new AffineTransform(fixed(m.xx()), fixed(m.yx()), fixed(m.xy()),
                        fixed(m.yy()), fixed(m.dx()), fixed(m.dy())));
                return draw(g, node.paint(), depth + 1, next, shape);
            }
            case FT_COLR_PAINTFORMAT_TRANSLATE -> {
                var node = paint.u_translate();
                var next = new AffineTransform(tx);
                next.translate(fixed(node.dx()), fixed(node.dy()));
                return draw(g, node.paint(), depth + 1, next, shape);
            }
            case FT_COLR_PAINTFORMAT_SCALE -> {
                var node = paint.u_scale();
                var next = new AffineTransform(tx);
                double x = fixed(node.center_x()), y = fixed(node.center_y());
                next.translate(x, y);
                next.scale(fixed(node.scale_x()), fixed(node.scale_y()));
                next.translate(-x, -y);
                return draw(g, node.paint(), depth + 1, next, shape);
            }
        }
        if (shape == null) return false;
        Paint fill = switch (paint.format()) {
            case FT_COLR_PAINTFORMAT_SOLID -> color(paint.u_solid().color());
            case FT_COLR_PAINTFORMAT_LINEAR_GRADIENT -> linear(paint.u_linear_gradient(), tx);
            case FT_COLR_PAINTFORMAT_RADIAL_GRADIENT -> {
                var radial = paint.u_radial_gradient();
                yield gradient(radial.colorline(), tx, true, point(radial.c0()), fixed(radial.r0()),
                        point(radial.c1()), fixed(radial.r1()));
            }
            default -> null;
        };
        if (fill == null) return false;
        g.setPaint(fill);
        g.fill(shape);
        return true;
    }

    private Color color(FT_ColorIndex index) {
        int i = Short.toUnsignedInt(index.palette_index());
        if (i >= palette.capacity()) return null;
        var c = palette.get(i);
        int alpha = Math.clamp(((c.alpha() & 255) * index.alpha() + 8192) >> 14, 0, 255);
        return new Color(c.red() & 255, c.green() & 255, c.blue() & 255, alpha);
    }

    private Paint linear(FT_PaintLinearGradient line, AffineTransform tx) {
        var a = point(line.p0());
        var b = point(line.p1());
        var c = point(line.p2());
        // 第三个点指定等色线的方向，将终点投影到垂直于等色线的渐变轴。
        double dx = c.x - a.x, dy = c.y - a.y;
        double t = ((b.x - a.x) * dy - (b.y - a.y) * dx) / (dx * dx + dy * dy);
        if (!Double.isFinite(t) || t == 0) return null;
        b.setLocation(a.x + t * dy, a.y - t * dx);
        return gradient(line.colorline(), tx, false, a, 0, b, 0);
    }

    private Paint gradient(FT_ColorLine line, AffineTransform tx, boolean radial,
                           Point2D a, double fr, Point2D b, double r) {
        var it = line.color_stop_iterator();
        int n = it.num_color_stops();
        if (n < 1 || n > 32 || line.extend() != FT_COLR_PAINT_EXTEND_PAD) return null;
        float[] stops = new float[n];
        Color[] colors = new Color[n];
        for (int i = 0; i < n; i++) {
            if (!FT_Get_Colorline_Stops(face, stop, it)) return null;
            colors[i] = color(stop.color());
            if (colors[i] == null) return null;
            stops[i] = (float) fixed(stop.stop_offset());
        }
        return n == 1 ? colors[0] : new SvgGradient(radial, a, fr, b, r, stops, colors,
                MultipleGradientPaint.CycleMethod.NO_CYCLE, MultipleGradientPaint.ColorSpaceType.SRGB, tx);
    }

    private static Point2D.Double point(FT_Vector v) {
        return new Point2D.Double(fixed(v.x()), fixed(v.y()));
    }

    private static double fixed(long value) {
        return value / 65536.0;
    }
}
