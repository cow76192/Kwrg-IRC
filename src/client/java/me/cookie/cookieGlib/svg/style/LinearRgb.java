package me.cookie.cookieGlib.svg.style;

/** 滤镜和渐变共用的 sRGB 与线性光转换。透明度始终在线性空间计算。 */
public final class LinearRgb {
    private static final double[] DECODE = new double[256];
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

    private LinearRgb() {
    }

    public static double decode(int value) {
        return DECODE[value];
    }

    public static int encode(double value) {
        return ENCODE[(int) Math.round(Math.clamp(value, 0.0, 1.0) * 65535)] & 255;
    }
}
