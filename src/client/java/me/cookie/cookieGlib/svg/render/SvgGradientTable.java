package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.style.SvgGradient;

import java.awt.Color;
import java.awt.MultipleGradientPaint.ColorSpaceType;
import java.awt.Paint;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.util.Arrays;

import static me.cookie.cookieGlib.svg.style.SvgGradient.channel;

/** 每个渐变只上传逆变换、几何参数和色标，片元着色器直接求解像素颜色。 */
final class SvgGradientTable {
    private static final int ROW = SvgVectorPlan.GRADIENT_WIDTH * 4;
    private static final int MAX_FLOATS = ROW * 256;
    private static final float[] EMPTY = new float[0];
    private float[] data = EMPTY;
    private int size;

    float[] finish() {
        int used = (size + ROW - 1) / ROW * ROW;
        return used == data.length ? data : Arrays.copyOf(data, used);
    }

    // 返回从 1 开始的纹素地址，0 留给纯色，负数表示需回退软件管线。
    int add(Paint paint, AffineTransform world) {
        if (!(paint instanceof SvgGradient gradient)) return -1;
        Color[] colors = gradient.colors();
        float[] stops = gradient.stops();
        int needed = size + 16 + 8 * colors.length;
        if (needed > MAX_FLOATS) return -1;
        SvgGradient.Mapping mapping;
        try {
            mapping = gradient.mapping(world);
        } catch (NoninvertibleTransformException ignored) {
            return -1;
        }
        if (needed > data.length) {
            data = Arrays.copyOf(data, Math.min(MAX_FLOATS, Math.max(data.length * 2, (needed + ROW - 1) / ROW * ROW)));
        }
        AffineTransform inverse = mapping.inverse();
        int base = size;
        put(inverse.getScaleX(), inverse.getShearX(), inverse.getTranslateX(), 0);
        put(inverse.getShearY(), inverse.getScaleY(), inverse.getTranslateY(), 0);
        put(mapping.parameter(), mapping.scale(), mapping.bias(), 0);
        int spread = switch (gradient.cycle()) {
            case NO_CYCLE -> 0;
            case REPEAT -> 1;
            case REFLECT -> 2;
        };
        boolean linear = gradient.space() == ColorSpaceType.LINEAR_RGB;
        put(colors.length, spread, linear ? 1 : 0, mapping.kind().ordinal());
        for (int i = base; i < size; i++) if (!Float.isFinite(data[i])) return -1;
        for (int i = 0; i < colors.length; i++) {
            Color c = colors[i];
            put(stops[i], 0, 0, 0);
            put(channel(c.getRed(), linear), channel(c.getGreen(), linear), channel(c.getBlue(), linear), c.getAlpha() / 255.0);
        }
        return base / 4 + 1;
    }

    private void put(double x, double y, double z, double w) {
        data[size++] = (float) x;
        data[size++] = (float) y;
        data[size++] = (float) z;
        data[size++] = (float) w;
    }
}
