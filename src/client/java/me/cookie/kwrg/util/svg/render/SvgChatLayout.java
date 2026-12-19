package me.cookie.kwrg.util.svg.render;

/** 与原版聊天框使用相同的缩放坐标和整行高度。 */
public record SvgChatLayout(int width, int rows, int lineHeight) {
    private static final int PREVIEW_LIMIT = 200;
    static final int PREVIEW_PADDING = 2;

    public static SvgChatLayout of(int width, int focusedHeight, double scale, double spacing) {
        int lineHeight = (int) (9 * (spacing + 1));
        return new SvgChatLayout(Math.max(1, (int) Math.floor(width / scale)),
                Math.max(1, focusedHeight / lineHeight), lineHeight);
    }

    public int height() {
        return rows * lineHeight;
    }

    // 只缩小输入预览，连同背景边距一起限制在 200 × 200 个界面像素内。
    public float previewScale(float chatScale) {
        return Math.min(chatScale, (float) PREVIEW_LIMIT / (Math.max(width, height()) + 2 * PREVIEW_PADDING));
    }

    // 聊天记录从下向上计数，图片内部从上向下计数。
    public int imageTop(int bottom, int visibleLine, int rowInImage) {
        return bottom - (visibleLine + rowInImage + 1) * lineHeight;
    }
}
