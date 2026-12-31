package me.cookie.cookieGlib.svg.render;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_Outline;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import static org.lwjgl.util.freetype.FreeType.*;

/** 用游戏自带的 FreeType 补足 AWT 未暴露的可变字重与彩色字形。 */
final class SvgSystemFont {
    private static final int MAX_EMOJI_SIZE = 128;
    private static final int MAX_POINTS = 32768;

    // 仅使用系统安装的已知字体。SVG 传入的字体族和链接均不能决定文件路径。
    private static final SvgSystemFont SANS = new SvgSystemFont("NotoSansSC-VF.ttf", false);
    private static final SvgSystemFont SERIF = new SvgSystemFont("NotoSerifSC-VF.ttf", false);
    private static final SvgSystemFont EMOJI = new SvgSystemFont("seguiemj.ttf", true);

    private final String file;
    private final boolean color;
    private final LinkedHashMap<Long, Glyph> cache = new LinkedHashMap<>(64, .75f, true);
    private int cachedPoints;
    private int[] namedWeights;
    private SvgKerning pairs;
    private volatile boolean unavailable;

    private SvgSystemFont(String name, boolean color) {
        this.color = color;
        String windows = System.getenv("SystemRoot");
        Path path = windows == null ? null : Path.of(windows, "Fonts", name);
        file = path != null && Files.isRegularFile(path) ? path.toString() : null;
        unavailable = file == null;
    }

    static SvgSystemFont forFont(Font font) {
        SvgSystemFont source = switch (font.getPSName()) {
            case "NotoSansSC-Thin" -> SANS;
            case "NotoSerifSC-ExtraLight" -> SERIF;
            case "SegoeUIEmoji" -> EMOJI;
            default -> null;
        };
        if (source == null || source.unavailable || font.isItalic() && !source.color) return null;
        try {
            return getLibrary() == null ? null : source;
        } catch (LinkageError | RuntimeException missing) {
            source.unavailable = true;
            return null;
        }
    }

    record Glyph(Path2D.Float outline, float advance, int points, BufferedImage bitmap, int left, int top) {}
    private static final Glyph MISSING = new Glyph(null, 0, 0, null, 0, 0);

    // 按设备上的实际字号取样，避免小号表情先放大再经过双线性缩小而丢失边缘覆盖率。
    private static int emojiSize(GlyphVector vector) {
        AffineTransform tx = vector.getFontRenderContext().getTransform();
        double scale = Math.max(Math.hypot(tx.getScaleX(), tx.getShearY()), Math.hypot(tx.getShearX(), tx.getScaleY()));
        return Math.clamp(Math.round(vector.getFont().getSize2D() * scale), 12, MAX_EMOJI_SIZE);
    }

    static final class Glyphs {
        private final Glyph[] data;
        private final GlyphVector vector;
        private final float size;
        private final int pixels;
        private final boolean italic;
        private final float[] adjustments;

        private Glyphs(Glyph[] data, GlyphVector vector, int pixels, boolean italic, float[] adjustments) {
            this.data = data;
            this.vector = vector;
            this.size = vector.getFont().getSize2D();
            this.pixels = pixels;
            this.italic = italic;
            this.adjustments = adjustments;
        }

        boolean color() {
            return pixels != 0;
        }

        double advance(int index, double original) {
            if (color()) return original;
            // 保留排版器的定位，只替换字面宽度并补上当前字重相对默认字重的间距变化。
            float advance = data[index].advance;
            if (adjustments != null) advance += adjustments[index];
            return original + advance * size - vector.getGlyphMetrics(index).getAdvanceX();
        }

        private AffineTransform position(int index) {
            var p = vector.getGlyphPosition(index);
            var tx = AffineTransform.getTranslateInstance(p.getX(), p.getY());
            var glyph = vector.getGlyphTransform(index);
            if (glyph != null) tx.concatenate(glyph);
            return tx;
        }

        Path2D outline() {
            var path = new Path2D.Float();
            for (int i = 0; i < data.length; i++) {
                AffineTransform tx = position(i);
                tx.scale(size, size);
                path.append(data[i].outline.getPathIterator(tx), false);
            }
            return path;
        }

        void paintEmoji(Graphics2D g, boolean stroke) {
            // 表情保留字库颜色，填充或描边的透明度仍作用于整张字形。
            var composite = (AlphaComposite) g.getComposite();
            int alpha = g.getPaint() instanceof Color c ? c.getAlpha() : 255;
            var imageComposite = alpha == 255 ? composite : composite.derive(composite.getAlpha() * (alpha / 255f));
            for (int i = 0; i < data.length; i++) {
                if (data[i] == MISSING) {
                    if (stroke) g.draw(vector.getGlyphOutline(i));
                    else g.fill(vector.getGlyphOutline(i));
                    continue;
                }
                if (alpha == 0) continue;
                AffineTransform tx = position(i);
                if (italic) tx.shear(-0.25, 0);
                tx.scale(size / pixels, size / pixels);
                tx.translate(data[i].left, -data[i].top);
                if (alpha != 255) g.setComposite(imageComposite);
                g.drawImage(data[i].bitmap, tx, null);
                if (alpha != 255) g.setComposite(composite);
            }
        }
    }

    synchronized Glyphs resolve(GlyphVector vector, int weight, boolean italic, boolean kerning, SvgTextLayout.Budget budget) {
        int count = vector.getNumGlyphs();
        int cost = color ? count * 16 : count;
        if (unavailable || count == 0 || count > 512 || budget.fontRuns <= 0 || cost > budget.glyphs) return null;
        budget.fontRuns--;
        budget.glyphs -= cost;
        // 图层预算只依赖排版顺序，缓存命中与淘汰不能改变同一帧的显示效果。
        boolean useLayers = color && count <= budget.colorGlyphs;
        if (useLayers) budget.colorGlyphs -= count;
        int pixels = color ? emojiSize(vector) : 0;
        int[] indices = vector.getGlyphCodes(0, count, null);
        int variant = color ? pixels : SvgKerning.nearest(namedWeights, Math.clamp(weight, 1, 1000));
        long key = ((long) variant << 32) | (useLayers ? 1L << 48 : 0);
        Glyph[] data = new Glyph[count];
        for (int i = 0; i < count; i++) {
            data[i] = cache.get(key | indices[i]);
            if (data[i] != null) continue;
            // 一次打开字体，直接填满当前文字段。缓存淘汰不会影响已读取的字形。
            try {
                Native.read(this, vector.getFont().getPSName(), key, indices, i, data, pixels, useLayers);
            } catch (LinkageError | RuntimeException error) {
                unavailable = true;
                return null;
            }
            break;
        }
        boolean found = false;
        int points = 0;
        for (Glyph glyph : data) {
            if ((!color && glyph == MISSING) || (points += glyph.points) > MAX_POINTS) return null;
            if (glyph != MISSING) found = true;
        }
        if (!found) return null;
        float[] adjustments = kerning && pairs != null && count > 1
                ? pairs.adjustments(indices, SvgKerning.nearest(namedWeights, variant)) : null;
        return new Glyphs(data, vector, pixels, italic, adjustments);
    }

    // 单独封装原生入口，让仅带 JDK 的无头环境可以加载解析器。
    static final class Native {
        static void read(SvgSystemFont source, String psName, long key, int[] indices, int start, Glyph[] data,
                         int pixels, boolean useLayers) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var handle = stack.callocPointer(1);
                check(FT_Init_FreeType(handle));
                long library = handle.get(0);
                try {
                    check(FT_New_Face(library, source.file, 0, handle));
                    FT_Face face = FT_Face.create(handle.get(0));
                    try {
                        if (!psName.equals(FT_Get_Postscript_Name(face))) throw new IllegalStateException("字体版本不匹配");
                        if (source.color) check(FT_Set_Pixel_Sizes(face, 0, pixels));
                        else key = selectWeight(source, face, stack, (int) (key >>> 32));
                        SvgColorGlyph layers = useLayers ? SvgColorGlyph.create(face, stack, pixels) : null;
                        for (int i = start; i < indices.length; i++) {
                            int id = indices[i];
                            data[i] = source.cache.get(key | id);
                            if (data[i] != null) continue;
                            Glyph glyph = id <= 0 || id >= face.num_glyphs() ? null
                                    : source.color ? emoji(face, id, layers) : outline(face, id);
                            if (glyph == null) glyph = MISSING;
                            data[i] = glyph;
                            source.cache.put(key | id, glyph);
                            source.cachedPoints += glyph.points;
                            while (source.cache.size() > (source.color ? 64 : 512) || source.cachedPoints > 4 * MAX_POINTS) {
                                source.cachedPoints -= source.cache.pollFirstEntry().getValue().points;
                            }
                        }
                    } finally {
                        FT_Done_Face(face);
                    }
                } finally {
                    FT_Done_FreeType(library);
                }
            }
        }

        private static long selectWeight(SvgSystemFont source, FT_Face face, MemoryStack stack, int weight) {
            if (source.namedWeights == null) {
                source.namedWeights = SvgKerning.weights(face, stack);
                source.pairs = SvgKerning.read(face, stack);
                weight = SvgKerning.nearest(source.namedWeights, weight);
            }
            var coordinate = stack.mallocCLong(1).put(0, (long) weight << 16);
            check(FT_Set_Var_Design_Coordinates(face, coordinate));
            if (source.pairs != null && FT_Get_Var_Blend_Coordinates(face, coordinate) == 0) {
                source.pairs.setFactor(weight, coordinate.get(0) / 65536f);
            }
            return (long) weight << 32;
        }

        private static void check(int code) {
            if (code != 0) throw new IllegalStateException("字体加载失败 " + code);
        }

        private static Glyph emoji(FT_Face face, int id, SvgColorGlyph layers) {
            if (layers != null) {
                Glyph glyph = layers.render(id);
                if (glyph != null) return glyph;
            }
            if (FT_Load_Glyph(face, id, FT_LOAD_COLOR | FT_LOAD_RENDER | FT_LOAD_NO_HINTING) != 0) return null;
            var slot = face.glyph();
            var bitmap = slot.bitmap();
            int w = bitmap.width(), h = bitmap.rows();
            if (bitmap.pixel_mode() != FT_PIXEL_MODE_BGRA || bitmap.pitch() != 4 * w
                    || w <= 0 || h <= 0 || w > 192 || h > 192) return null;
            var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
            int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            bitmap.buffer(4 * w * h).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels);
            return new Glyph(null, 0, 0, image, slot.bitmap_left(), slot.bitmap_top());
        }

        private static Glyph outline(FT_Face face, int index) {
            if (FT_Load_Glyph(face, index, FT_LOAD_NO_SCALE) != 0) return null;
            FT_Outline shape = face.glyph().outline();
            Path2D.Float path = path(shape);
            if (path == null) return null;
            float scale = 1f / face.units_per_EM();
            float advance = face.glyph().advance().x() * scale;
            path.transform(AffineTransform.getScaleInstance(scale, -scale));
            return new Glyph(path, advance, shape.n_points(), null, 0, 0);
        }

        // 保留字体原生坐标，彩色字形的变换和渐变也在这个坐标系中。连续二次控制点之间隐含一个中点。
        static Path2D.Float path(FT_Outline shape) {
            if (shape.n_points() < 0 || shape.n_points() > 4096) return null;
            Path2D.Float path = new Path2D.Float();
            if (shape.n_points() == 0) return path;
            var points = shape.points();
            var tags = shape.tags();
            var ends = shape.contours();
            int first = 0;
            for (int k = 0; k < shape.n_contours(); k++) {
                int end = ends.get(k);
                int start = first;
                first = end + 1;
                if (end < start || end >= shape.n_points()) return null;
                float sx = points.get(start).x(), sy = points.get(start).y();
                if ((tags.get(start) & 1) != 0) {
                    start++;
                } else {
                    float x = points.get(end).x(), y = points.get(end).y();
                    if ((tags.get(end) & 1) != 0) {
                        sx = x;
                        sy = y;
                        end--;
                    } else {
                        sx = (sx + x) / 2;
                        sy = (sy + y) / 2;
                    }
                }
                path.moveTo(sx, sy);
                boolean curve = false;
                float cx = 0, cy = 0;
                for (int i = start; i <= end; i++) {
                    int tag = tags.get(i) & 3;
                    float x = points.get(i).x(), y = points.get(i).y();
                    if (tag == FT_CURVE_TAG_ON) {
                        if (curve) path.quadTo(cx, cy, x, y);
                        else path.lineTo(x, y);
                        curve = false;
                    } else if (tag == FT_CURVE_TAG_CONIC) {
                        if (curve) path.quadTo(cx, cy, (x + cx) / 2, (y + cy) / 2);
                        cx = x;
                        cy = y;
                        curve = true;
                    } else {
                        return null;
                    }
                }
                if (curve) path.quadTo(cx, cy, sx, sy);
                path.closePath();
            }
            return path;
        }
    }
}
