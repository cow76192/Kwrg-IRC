package me.cookie.cookieGlib;

import me.cookie.cookieGlib.internal.BackdropRenderState;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** 读取当前 GUI 后方内容的模糊效果。 */
public final class CookieBlur {

    private CookieBlur() {
    }

    /** 模糊当前区域的背景，模糊半径使用物理像素。 */
    public static void blur(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                            float blurPixels, float quality, float alpha) {
        if (blurPixels <= 0) {
            return;
        }
        BackdropRenderState.submit(graphics, x, y, width, height, false, 0, blurPixels, 16, quality,
                alpha * CookieGui.opacity(graphics));
    }

    /**
     * 绘制带折射、色散、倒角高光和颗粒的圆角毛玻璃。
     * 圆角半径使用 GUI 坐标，模糊半径使用物理像素，传入零时随面板高度调整。
     */
    public static void glass(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                             float cornerRadius, float blurPixels, float directions, float quality, float alpha) {
        BackdropRenderState.submit(graphics, x, y, width, height, true, cornerRadius, blurPixels,
                directions, quality, alpha * CookieGui.opacity(graphics));
    }
}
