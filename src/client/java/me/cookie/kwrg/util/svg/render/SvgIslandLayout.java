package me.cookie.kwrg.util.svg.render;

/** 预览只改变岛的边界和可见区域，图片尺寸在整个动画期间保持不变。 */
public final class SvgIslandLayout {
    private static final int INSET = 6;
    private boolean opening;
    private float start;
    private float progress;
    private float expansion;

    public void advance(boolean opening, float dt) {
        // 反向时从当前展开比例重新起步，让展开和收起都先快后慢。
        if (this.opening != opening) {
            this.opening = opening;
            start = expansion;
            progress = 0f;
        }
        progress = Math.clamp(progress + dt / (opening ? 0.36f : 0.24f), 0f, 1f);
        float remaining = 1f - progress;
        float eased = 1f - remaining * remaining * remaining;
        expansion = start + ((opening ? 1f : 0f) - start) * eased;
    }

    public float ease() {
        return expansion;
    }

    public float width(float base, int imageWidth, int screenWidth) {
        // 左右各多留一个像素，向内取整时不会切掉最外侧像素。
        float target = Math.min(screenWidth, imageWidth + 2 * INSET + 2);
        return base + ease() * Math.max(0f, target - base);
    }

    public float height(float base, boolean header, int imageHeight, int screenHeight) {
        float target = (header ? base : INSET) + imageHeight + INSET;
        return base + ease() * (Math.min(screenHeight, target) - base);
    }

    public record Clip(int left, int top, int right, int bottom) {
        public boolean empty() {
            return left >= right || top >= bottom;
        }
    }

    public Clip clip(float x, float y, float width, float height, float headerHeight) {
        return new Clip((int) Math.ceil(x + INSET), Math.round(y + Math.max(INSET, headerHeight)),
                (int) Math.floor(x + width - INSET), Math.round(y + height - INSET));
    }
}
