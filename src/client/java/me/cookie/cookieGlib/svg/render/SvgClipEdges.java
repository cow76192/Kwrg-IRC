package me.cookie.cookieGlib.svg.render;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

/** 矩形的整数外框已由离屏图层裁掉，只需在每次绘制后更新有部分覆盖的边缘。 */
final class SvgClipEdges {
    private final int[] pixels;
    private final int[] positions;
    private final int[] coverage;
    private final int[] previous;
    private int count;
    private int remaining;

    // 只在变换保持轴对齐时用两个对角点。旋转、错切的裁剪不能退化成外接矩形。
    static Rectangle2D deviceRect(AffineTransform transform, Rectangle2D rect, boolean antialias) {
        if ((transform.getShearX() != 0 || transform.getShearY() != 0)
                && (transform.getScaleX() != 0 || transform.getScaleY() != 0)) return null;
        double[] corners = {rect.getMinX(), rect.getMinY(), rect.getMaxX(), rect.getMaxY()};
        // 栅格器使用单精度设备坐标，先统一精度再判断恰好落在采样分界的边缘。
        float[] points = new float[4];
        transform.transform(corners, 0, points, 0, 2);
        for (float point : points) if (!Float.isFinite(point)) return null;
        double left = Math.min(points[0], points[2]), right = Math.max(points[0], points[2]);
        double top = Math.min(points[1], points[3]), bottom = Math.max(points[1], points[3]);
        // 与 Skia 的矩形裁剪一致，四边都足够接近整数时关闭抗锯齿。
        // 其余矩形沿扫描线保留 8 位小数，纵向按四分之一像素采样。
        if (!antialias || nearPixel(left) && nearPixel(top) && nearPixel(right) && nearPixel(bottom)) {
            left = Math.floor(left + .5);
            top = Math.floor(top + .5);
            right = Math.floor(right + .5);
            bottom = Math.floor(bottom + .5);
        } else {
            left = Math.floor(left * 256) / 256;
            right = Math.floor(right * 256) / 256;
            top = Math.floor(top * 4 + .5) / 4;
            bottom = Math.floor(bottom * 4 + .5) / 4;
        }
        return new Rectangle2D.Double(left, top, right - left, bottom - top);
    }

    private static boolean nearPixel(double value) {
        double fraction = value - Math.floor(value);
        return fraction < .125 || fraction >= .875;
    }

    SvgClipEdges(BufferedImage layer, Rectangle2D area, Rectangle2D clip) {
        pixels = ((DataBufferInt) layer.getRaster().getDataBuffer()).getData();
        int w = layer.getWidth(), h = layer.getHeight();
        int max = Math.min(w * h, 2 * (w + h));
        positions = new int[max];
        coverage = new int[max];
        previous = new int[max];
        // 额外采样总量受本层面积和整帧裁剪预算约束。超出后把余下内容一次合成。
        remaining = 4 * w * h;
        for (int y = 0; y < h; y++) {
            int step = y == 0 || y == h - 1 ? 1 : Math.max(1, w - 1);
            double dy = overlap(area.getY() + y, clip.getMinY(), clip.getMaxY());
            for (int x = 0; x < w; x += step) {
                double dx = overlap(area.getX() + x, clip.getMinX(), clip.getMaxX());
                int weight = (int) Math.round(255 * dx * dy);
                if (weight == 255) continue;
                positions[count] = y * w + x;
                coverage[count++] = weight;
            }
        }
    }

    private static double overlap(double p, double min, double max) {
        return Math.max(0, Math.min(p + 1, max) - Math.max(p, min));
    }

    void painted() {
        if (remaining < count) return;
        remaining -= count;
        composite();
    }

    void composite() {
        for (int i = 0; i < count; i++) {
            int p = positions[i], before = previous[i], after = pixels[p];
            if (before == after) continue;
            // 在预乘空间插值，保留边界处先前绘制的颜色。
            int a = (before >>> 24) * (255 - coverage[i]);
            int b = (after >>> 24) * coverage[i];
            int sum = a + b;
            int result = 0;
            if (sum >= 128) {
                result = ((sum + 127) / 255) << 24;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int value = (before >> shift & 255) * a + (after >> shift & 255) * b;
                    result |= (value + sum / 2) / sum << shift;
                }
            }
            pixels[p] = previous[i] = result;
        }
    }
}
