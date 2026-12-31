package me.cookie.cookieGlib.svg.render;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;

/** 按文档绘制顺序将静态图层打包进纹理图集，在保留遮挡顺序的同时减少纹理切换与 Draw Call。 */
public final class SvgAtlas {
    static final int GUTTER = 1;
    static final int MAX_SIZE = SvgScene.MAX_TILE_SIZE;

    private final List<Page> pages;
    private final Slot[] byLayer;
    private final int atlasPixels;
    private final int packedPixels;

    /** 单个图层在图集页中的像素区域与归一化 UV 范围。 */
    public record Slot(int pageIndex, int layerIndex, int x, int y, int width, int height,
                       float u0, float v0, float u1, float v1) {}

    /** 单张图集纹理页（最大 1024×1024），按实际占用区域紧凑裁剪。 */
    public record Page(int index, int width, int height, List<Slot> slots) {}

    private SvgAtlas(List<Page> pages, Slot[] byLayer, int atlasPixels, int packedPixels) {
        this.pages = pages;
        this.byLayer = byLayer;
        this.atlasPixels = atlasPixels;
        this.packedPixels = packedPixels;
    }

    static SvgAtlas pack(List<SvgScene.Layer> layers, int scenePixels, int maxPixels) {
        int count = layers.size();
        Slot[] byLayer = new Slot[count];
        List<PageBuilder> builders = new ArrayList<>();
        PageBuilder current = null;

        // 按绘制顺序依次装箱，使连续绘制的静态图层尽量落在同一张图集页内以便合批。
        // 宽高均超过半页的大型背景保持独立纹理，避免打断相邻小图层的连续装箱并产生大片空白。
        for (int i = 0; i < count; i++) {
            SvgScene.Layer layer = layers.get(i);
            if (!layer.atlasEligible()) continue;
            int w = layer.width(), h = layer.height();
            if (w + GUTTER * 2 > MAX_SIZE || h + GUTTER * 2 > MAX_SIZE) continue;
            if (w > MAX_SIZE / 2 && h > MAX_SIZE / 2) continue;
            if (current == null || !current.place(i, w, h)) {
                if (current != null) builders.add(current);
                current = new PageBuilder();
                if (!current.place(i, w, h)) {
                    current = null;
                }
            }
        }
        if (current != null) builders.add(current);

        // 仅含单张图层的图集页没有合批收益，直接保持独立纹理以省去留边和拷贝开销。
        builders.removeIf(b -> b.placements.size() < 2);

        // 若某页存在明显空白浪费且超过预算，按浪费量从大到小拆回独立纹理，确保严格遵守总像素上限。
        int deltaPixels = 0;
        for (PageBuilder b : builders) {
            deltaPixels += b.area() - b.tileArea;
        }
        while (!builders.isEmpty() && scenePixels + deltaPixels > maxPixels) {
            int worst = 0;
            int worstWaste = builders.getFirst().area() - builders.getFirst().tileArea;
            for (int i = 1; i < builders.size(); i++) {
                int waste = builders.get(i).area() - builders.get(i).tileArea;
                if (waste > worstWaste) {
                    worstWaste = waste;
                    worst = i;
                }
            }
            deltaPixels -= worstWaste;
            builders.remove(worst);
        }

        List<Page> pages = new ArrayList<>(builders.size());
        int atlasPixels = 0;
        int packedPixels = 0;
        for (int p = 0; p < builders.size(); p++) {
            PageBuilder b = builders.get(p);
            int pw = b.usedWidth;
            int ph = b.usedHeight;
            List<Slot> slots = new ArrayList<>(b.placements.size());
            for (Placement pl : b.placements) {
                Slot slot = new Slot(p, pl.layerIndex, pl.x, pl.y, pl.w, pl.h,
                        (float) pl.x / pw, (float) pl.y / ph,
                        (float) (pl.x + pl.w) / pw, (float) (pl.y + pl.h) / ph);
                slots.add(slot);
                byLayer[pl.layerIndex] = slot;
            }
            pages.add(new Page(p, pw, ph, List.copyOf(slots)));
            atlasPixels += pw * ph;
            packedPixels += b.tileArea;
        }
        return new SvgAtlas(List.copyOf(pages), byLayer, atlasPixels, packedPixels);
    }

    public List<Page> pages() {
        return pages;
    }

    public Slot slotOf(int layerIndex) {
        return layerIndex >= 0 && layerIndex < byLayer.length ? byLayer[layerIndex] : null;
    }

    public int atlasPixels() {
        return atlasPixels;
    }

    /** 打包进图集的原始图层像素总和，可用于计算图集引入的净像素增减量。 */
    public int packedTilePixels() {
        return packedPixels;
    }

    private static int[] rawArgb(BufferedImage source) {
        int w = source.getWidth(), h = source.getHeight();
        if (source.getType() == BufferedImage.TYPE_INT_ARGB
                && source.getRaster().getDataBuffer() instanceof DataBufferInt buffer
                && buffer.getOffset() == 0 && buffer.getData().length == w * h) {
            return buffer.getData();
        }
        return source.getRGB(0, 0, w, h, null, 0, w);
    }

    private static int abgr(int argb, boolean premultiply) {
        int alpha = argb >>> 24;
        if (!premultiply || alpha == 255) {
            return (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
        }
        if (alpha == 0) return 0;
        int red = ((argb >>> 16 & 255) * alpha + 127) / 255;
        int green = ((argb >>> 8 & 255) * alpha + 127) / 255;
        int blue = ((argb & 255) * alpha + 127) / 255;
        return (alpha << 24) | (blue << 16) | (green << 8) | red;
    }

    public static int[] toAbgr(BufferedImage source) {
        return toAbgr(source, false);
    }

    /** 上传前一次完成通道交换与颜色预乘。描边覆盖率的四个独立通道只需交换顺序。 */
    public static int[] toAbgr(BufferedImage source, boolean premultiply) {
        int[] data = rawArgb(source);
        for (int i = 0; i < data.length; i++) data[i] = abgr(data[i], premultiply);
        return data;
    }

    public static void blitAbgr(BufferedImage source, int[] destAbgr, int destWidth, int destX, int destY) {
        blitAbgr(source, destAbgr, destWidth, destX, destY, false);
    }

    /** 上传图集时直接写入预乘的 ABGR 数据，不分配中间像素数组。 */
    public static void blitAbgr(BufferedImage source, int[] destAbgr, int destWidth, int destX, int destY,
                                boolean premultiply) {
        int w = source.getWidth(), h = source.getHeight();
        int[] src = rawArgb(source);
        for (int row = 0; row < h; row++) {
            int srcOff = row * w;
            int dstOff = (destY + row) * destWidth + destX;
            for (int col = 0; col < w; col++) destAbgr[dstOff + col] = abgr(src[srcOff + col], premultiply);
        }
    }

    private record Placement(int layerIndex, int x, int y, int w, int h) {}

    private static final class Rect {
        int x, y, w, h;

        Rect(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        boolean contains(Rect other) {
            return other.x >= x && other.y >= y
                    && other.x + other.w <= x + w
                    && other.y + other.h <= y + h;
        }
    }

    /** 基于 MaxRects 的单页紧凑装箱器，优先填充当前已占用区域内的空隙，减少裁剪后浪费。 */
    private static final class PageBuilder {
        final List<Placement> placements = new ArrayList<>();
        final List<Rect> free = new ArrayList<>();
        int usedWidth = GUTTER;
        int usedHeight = GUTTER;
        int tileArea;

        PageBuilder() {
            free.add(new Rect(GUTTER, GUTTER, MAX_SIZE - GUTTER, MAX_SIZE - GUTTER));
        }

        int area() {
            return usedWidth * usedHeight;
        }

        boolean place(int layerIndex, int w, int h) {
            int needW = w + GUTTER;
            int needH = h + GUTTER;
            int curArea = usedWidth * usedHeight;
            int bestX = -1, bestY = -1;
            int bestAdded = Integer.MAX_VALUE;
            int bestShort = Integer.MAX_VALUE;
            int bestLong = Integer.MAX_VALUE;

            for (Rect r : free) {
                if (r.w < needW || r.h < needH) continue;
                int newW = Math.max(usedWidth, r.x + needW);
                int newH = Math.max(usedHeight, r.y + needH);
                int added = newW * newH - curArea;
                int leftoverX = r.w - needW;
                int leftoverY = r.h - needH;
                int shortFit = Math.min(leftoverX, leftoverY);
                int longFit = Math.max(leftoverX, leftoverY);
                if (added < bestAdded
                        || (added == bestAdded && (shortFit < bestShort
                        || (shortFit == bestShort && longFit < bestLong)))) {
                    bestAdded = added;
                    bestShort = shortFit;
                    bestLong = longFit;
                    bestX = r.x;
                    bestY = r.y;
                }
            }
            if (bestX < 0) return false;

            placements.add(new Placement(layerIndex, bestX, bestY, w, h));
            usedWidth = Math.max(usedWidth, bestX + needW);
            usedHeight = Math.max(usedHeight, bestY + needH);
            tileArea += w * h;
            splitFreeRects(bestX, bestY, needW, needH);
            return true;
        }

        private void splitFreeRects(int px, int py, int pw, int ph) {
            int px2 = px + pw, py2 = py + ph;
            for (int i = free.size() - 1; i >= 0; i--) {
                Rect r = free.get(i);
                int rx2 = r.x + r.w, ry2 = r.y + r.h;
                if (px >= rx2 || px2 <= r.x || py >= ry2 || py2 <= r.y) continue;
                free.remove(i);
                if (py > r.y) free.add(new Rect(r.x, r.y, r.w, py - r.y));
                if (py2 < ry2) free.add(new Rect(r.x, py2, r.w, ry2 - py2));
                if (px > r.x) free.add(new Rect(r.x, r.y, px - r.x, r.h));
                if (px2 < rx2) free.add(new Rect(px2, r.y, rx2 - px2, r.h));
            }
            for (int i = 0; i < free.size(); i++) {
                Rect a = free.get(i);
                for (int j = i + 1; j < free.size(); j++) {
                    Rect b = free.get(j);
                    if (b.contains(a)) {
                        free.remove(i--);
                        break;
                    }
                    if (a.contains(b)) {
                        free.remove(j--);
                    }
                }
            }
        }
    }
}
