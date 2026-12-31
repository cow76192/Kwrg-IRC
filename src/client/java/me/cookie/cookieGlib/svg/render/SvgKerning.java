package me.cookie.cookieGlib.svg.render;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.freetype.FT_Face;

import java.nio.ByteBuffer;

import static org.lwjgl.util.freetype.FreeType.FT_Load_Sfnt_Table;

/**
 * AWT 在可变字体的默认字重上完成排版。对本机 Noto 的单轴字偶表仅补上字重变化引起的水平增量，
 * 保留原有的连字、双向排版与字符定位。其它表布局继续使用 AWT 的结果。
 * @see <a href="https://learn.microsoft.com/typography/opentype/spec/gpos">OpenType 字偶定位</a>
 */
final class SvgKerning {
    private final ByteBuffer pairs;
    private final ByteBuffer definitions;
    private final int[] subtables;
    private final int store;
    private final float units;
    private final float[] factors = new float[1001];

    private SvgKerning(ByteBuffer pairs, ByteBuffer definitions, int[] subtables, int store, float units) {
        this.pairs = pairs;
        this.definitions = definitions;
        this.subtables = subtables;
        this.store = store;
        this.units = units;
    }

    // 按系统字体提供的命名字重匹配。等距时，在 400 以下取较细字重，在 400 以上取较粗字重。
    static int nearest(int[] weights, int requested) {
        if (weights == null) return requested;
        int best = requested;
        int distance = Integer.MAX_VALUE;
        for (int w : weights) {
            int d = Math.abs(requested - w);
            if (d < distance || d == distance && (requested < 400 ? w < best : w > best)) {
                best = w;
                distance = d;
            }
        }
        return best;
    }

    static int[] weights(FT_Face face, MemoryStack stack) {
        try {
            ByteBuffer f = table(face, stack, 0x66766172); // fvar
            if (f == null || f.getInt(0) != 0x10000 || u(f, 8) != 1 || u(f, 12) > 64) return new int[0];
            int axis = u(f, 4), first = axis + u(f, 10);
            if (f.getInt(axis) != 0x77676874 || u(f, 14) < 8) return new int[0]; // wght
            int[] result = new int[u(f, 12)];
            for (int i = 0; i < result.length; i++) {
                int w = f.getInt(first + i * u(f, 14) + 4) >> 16;
                if (w < 1 || w > 1000) return new int[0];
                result[i] = w;
            }
            return result;
        } catch (IndexOutOfBoundsException invalid) {
            return new int[0];
        }
    }

    static SvgKerning read(FT_Face face, MemoryStack stack) {
        try {
            ByteBuffer p = table(face, stack, 0x47504f53); // GPOS
            ByteBuffer d = table(face, stack, 0x47444546); // GDEF
            if (p == null || d == null || d.getInt(0) != 0x10003) return null;
            int store = d.getInt(14);
            if (store == 0 || u(d, store) != 1) return null;
            int region = store + d.getInt(store + 2);
            // 仅接受默认字重到最大字重之间的单一线性区域。
            if (d.getInt(region) != 0x10001 || u(d, region + 4) != 0 || d.getInt(region + 6) != 0x40004000) return null;
            int features = u(p, 6), lookups = u(p, 8), lookup = 0;
            for (int i = 0; i < u(p, features); i++) {
                int entry = features + 2 + 6 * i;
                if (p.getInt(entry) != 0x6b65726e) continue; // kern
                int feature = features + u(p, entry + 4);
                int index = u(p, feature + 4);
                if (u(p, feature + 2) != 1 || index >= u(p, lookups)) return null;
                int start = lookups + u(p, lookups + 2 + index * 2);
                if (lookup != 0 && lookup != start) return null;
                lookup = start;
            }
            if (lookup == 0 || u(p, lookup + 4) > 16) return null;
            int[] tables = new int[u(p, lookup + 4)];
            for (int i = 0; i < tables.length; i++) {
                int base = lookup + u(p, lookup + 6 + 2 * i);
                int type = u(p, lookup);
                if (type == 9 && u(p, base) == 1) {
                    type = u(p, base + 2);
                    base += p.getInt(base + 4);
                }
                // 第一字形只有 xAdvance 和 xAdvDevice，第二字形无额外调整。
                if (type != 2 || u(p, base) < 1 || u(p, base) > 2 || p.getInt(base + 4) != 0x00440000) return null;
                tables[i] = base;
            }
            return new SvgKerning(p, d, tables, store, face.units_per_EM());
        } catch (IndexOutOfBoundsException invalid) {
            return null;
        }
    }

    // 表只从已核对过字体名的本机文件读取，每个字体至多加载一次。
    private static ByteBuffer table(FT_Face face, MemoryStack stack, long tag) {
        var length = stack.callocCLong(1);
        if (FT_Load_Sfnt_Table(face, tag, 0, null, length) != 0 || length.get(0) <= 0 || length.get(0) > 262144) return null;
        var data = ByteBuffer.allocateDirect((int) length.get(0));
        return FT_Load_Sfnt_Table(face, tag, 0, data, length) == 0 ? data : null;
    }

    private static int u(ByteBuffer data, int offset) {
        return Short.toUnsignedInt(data.getShort(offset));
    }

    // 区间表同时用于字形覆盖范围和字形类别。未列出的字形属于第零类。
    private int index(int base, int glyph, boolean coverage) {
        int format = u(pairs, base);
        int count = u(pairs, base + 2);
        if (format == 1 && !coverage) {
            int i = glyph - count;
            return i >= 0 && i < u(pairs, base + 4) ? u(pairs, base + 6 + 2 * i) : 0;
        }
        if (format != 1 && format != 2) return -1;
        int lo = 0, hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            int pos = base + 4 + mid * (format == 1 ? 2 : 6);
            int start = u(pairs, pos);
            if (glyph < start) hi = mid;
            else if (glyph > (format == 1 ? start : u(pairs, pos + 2))) lo = mid + 1;
            else if (format == 1) return mid;
            else return u(pairs, pos + 4) + (coverage ? glyph - start : 0);
        }
        return coverage ? -1 : 0;
    }

    void setFactor(int weight, float factor) {
        factors[weight] = Math.clamp(factor, 0, 1);
    }

    float[] adjustments(int[] glyphs, int weight) {
        float factor = factors[weight];
        if (factor == 0) return null;
        float[] values = null;
        for (int i = 0; i + 1 < glyphs.length; i++) {
            float delta = adjustment(glyphs[i], glyphs[i + 1], factor);
            if (delta == 0) continue;
            if (values == null) values = new float[glyphs.length];
            values[i] = delta;
        }
        return values;
    }

    private float adjustment(int left, int right, float weight) {
        try {
            for (int base : subtables) {
                int i = index(base + u(pairs, base + 2), left, true);
                if (i < 0) continue;
                if (u(pairs, base) == 1) {
                    if (i >= u(pairs, base + 8)) return 0;
                    int set = base + u(pairs, base + 10 + i * 2);
                    int low = 0, high = u(pairs, set);
                    while (low < high) {
                        int mid = (low + high) >>> 1;
                        int pair = set + 2 + 6 * mid;
                        int glyph = u(pairs, pair);
                        if (glyph > right) high = mid;
                        else if (glyph < right) low = mid + 1;
                        else return delta(set, pair + 4, weight);
                    }
                } else {
                    int a = index(base + u(pairs, base + 8), left, false);
                    int b = index(base + u(pairs, base + 10), right, false);
                    if (a < 0 || b < 0 || a >= u(pairs, base + 12) || b >= u(pairs, base + 14)) return 0;
                    return delta(base, base + 18 + (a * u(pairs, base + 14) + b) * 4, weight);
                }
            }
        } catch (IndexOutOfBoundsException invalid) {
            return 0;
        }
        return 0;
    }

    // 变体索引用外层编号选择增量表、内层编号选择行。单轴单区域的每行只有一个有符号增量。
    private float delta(int base, int pos, float weight) {
        int off = u(pairs, pos);
        if (off == 0) return 0;
        int v = base + off;
        int outer = u(pairs, v), inner = u(pairs, v + 2);
        if (u(pairs, v + 4) != 0x8000 || outer >= u(definitions, store + 6)) return 0;
        int data = store + definitions.getInt(store + 8 + outer * 4);
        if (inner >= u(definitions, data) || definitions.getInt(data + 4) != 0x10000) return 0;
        int delta = switch (u(definitions, data + 2)) {
            case 0 -> definitions.get(data + 8 + inner);
            case 1 -> definitions.getShort(data + 8 + inner * 2);
            default -> 0;
        };
        return Math.round(delta * weight) / units;
    }
}
