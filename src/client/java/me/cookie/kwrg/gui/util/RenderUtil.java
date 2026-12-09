package me.cookie.kwrg.gui.util;

import me.cookie.cookieGlib.CookieGui;
import me.cookie.cookieGlib.CookieShapes;
import me.cookie.cookieGlib.GuiColor;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class RenderUtil {

    private RenderUtil() {
    }

    /** 开始绘制淡入的列表行，调用者绘制完内容后需恢复坐标矩阵。 */
    public static GuiGraphicsExtractor beginRowAppearance(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float progress) {
        float scale = AnimationUtil.lerp(progress, 0.90f, 1.0f);
        graphics.pose().pushMatrix();
        graphics.pose().translate(x + width / 2, y + height / 2 + (1 - progress) * 8);
        graphics.pose().scale(scale, scale);
        graphics.pose().translate(-x - width / 2, -y - height / 2);
        return withOpacity(graphics, progress);
    }

    public static void drawPointRowBackground(GuiGraphicsExtractor graphics, int x, int y, int width, int height, boolean valid) {
        GuiColor background = valid ? AnimationUtil.withAlpha(GuiThemeService.pointRowBg(), 0xA0)
                : AnimationUtil.withAlpha(GuiThemeService.errorSurface(), 0xB0);
        GuiColor border = valid ? AnimationUtil.withAlpha(GuiThemeService.pointRowBorder(), 0x35)
                : AnimationUtil.withAlpha(GuiThemeService.errorBorder(), 0xAA);
        drawSubpixelRoundedPanel(graphics, x, y + 2, width, height - 4, 7, background, border);
    }

    /** 根据可见高度和滚动量绘制滚动条滑块。 */
    public static void drawScrollThumb(GuiGraphicsExtractor graphics, int x, int y, int height, int contentHeight, int scroll, GuiColor color) {
        if (contentHeight <= height || height <= 0) return;
        float thumbHeight = me.cookie.kwrg.gui.component.ScrollbarDrag.thumbHeight(height, contentHeight, 14);
        float top = y + (height - thumbHeight) * scroll / Math.max(1, contentHeight - height);
        drawSubpixelRoundedPanel(graphics, x, top, 2, thumbHeight, 1, color, GuiColor.ofArgb(0));
    }

    /** 共享坐标和裁剪状态，使面板及其子节点使用同一淡入透明度。 */
    public static GuiGraphicsExtractor withOpacity(GuiGraphicsExtractor graphics, float opacity) {
        return CookieGui.withOpacity(graphics, opacity);
    }

    /** 将界面主题色转换为渲染库使用的 ARGB。 */
    private static int argb(GuiColor color) {
        return color == null ? 0 : color.argb();
    }

    /** 绘制带面板透明度的亚像素矩形。 */
    public static void fillSubpixel(GuiGraphicsExtractor graphics, float minX, float minY, float maxX, float maxY, int color) {
        CookieGui.fill(graphics, minX, minY, maxX, maxY, color);
    }

    /** 绘制带面板透明度的圆。 */
    public static void drawCircle(GuiGraphicsExtractor graphics, float x, float y, int segments, double radius, GuiColor color) {
        CookieGui.circle(graphics, x, y, 0, 360, segments, radius, argb(color));
    }

    /** 绘制带面板透明度的圆环。 */
    public static void drawRing(GuiGraphicsExtractor graphics, float x, float y, int segments,
                                double inner, double outer, GuiColor innerColor, GuiColor outerColor) {
        CookieGui.ring(graphics, x, y, 0, 360, segments, inner, outer, argb(innerColor), argb(outerColor));
    }

    /** 绘制圆角矩形的柔和投影。 */
    public static void drawSoftDropShadow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                          float radius, float blur, float offsetY, int baseAlpha, float alpha) {
        drawSoftDropShadow(graphics, x, y, width, height, radius, blur, offsetY, baseAlpha, alpha, true);
    }

    /** 绘制圆角矩形的柔和投影，可省去被面板覆盖的中心部分。 */
    public static void drawSoftDropShadow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                          float radius, float blur, float offsetY, int baseAlpha, float alpha, boolean fillCore) {
        CookieShapes.softShadow(graphics, x, y, width, height, radius, blur, offsetY, baseAlpha, alpha, fillCore);
    }

    /** 使用默认透明度绘制投影。 */
    public static void drawSoftDropShadow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                          float radius, float blur, float offsetY, float alpha) {
        drawSoftDropShadow(graphics, x, y, width, height, radius, blur, offsetY, 50, alpha);
    }

    /** 使用默认描边宽度绘制圆角面板。 */
    public static void drawSubpixelRoundedPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                                float radius, GuiColor bgColor, GuiColor borderColor) {
        drawSubpixelRoundedPanel(graphics, x, y, width, height, radius, 1.0f, bgColor, borderColor);
    }

    /** 绘制带可选描边的圆角面板。 */
    public static void drawSubpixelRoundedPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                                float radius, float strokeWidth, GuiColor bgColor, GuiColor borderColor) {
        drawSubpixelRoundedPanel(graphics, x, y, width, height, radius, strokeWidth, 48, bgColor, borderColor);
    }

    /** 绘制圆角面板，并限制圆角的最大分段数。 */
    public static void drawSubpixelRoundedPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                                float radius, float strokeWidth, int arcSegments, GuiColor bgColor, GuiColor borderColor) {
        CookieShapes.roundedPanel(graphics, x, y, width, height, radius, strokeWidth, arcSegments,
                argb(bgColor), argb(borderColor));
    }

    /** 使用整数边界绘制圆角面板。 */
    public static void drawRoundedPanel(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                        float radius, GuiColor bgColor, GuiColor outlineColor) {
        drawSubpixelRoundedPanel(graphics, x, y, width, height, radius, bgColor, outlineColor);
    }

    /** 绘制边缘柔化的实心圆。 */
    public static void drawAACircle(GuiGraphicsExtractor graphics, float cx, float cy, double radius, GuiColor solidColor, GuiColor fadeColor) {
        CookieShapes.antialiasedCircle(graphics, cx, cy, radius, argb(solidColor), argb(fadeColor));
    }

    /** 绘制内外边缘柔化的圆环。 */
    public static void drawAARing(GuiGraphicsExtractor graphics, float cx, float cy, double radius, GuiColor peakColor, GuiColor fadeColor) {
        CookieShapes.antialiasedRing(graphics, cx, cy, radius, argb(peakColor), argb(fadeColor));
    }

    /** 绘制内外边缘柔化的弧线。 */
    public static void drawAAArc(GuiGraphicsExtractor graphics, float cx, float cy, double startDeg, double endDeg,
                                 double radius, GuiColor peakColor, GuiColor fadeColor) {
        CookieShapes.antialiasedArc(graphics, cx, cy, startDeg, endDeg, radius, argb(peakColor), argb(fadeColor));
    }

    /** 绘制指定宽度的连接线。 */
    public static void drawAALine(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2, double thickness, GuiColor color) {
        CookieShapes.line(graphics, x1, y1, x2, y2, thickness, argb(color));
    }

    /** 在浮点位置绘制已有样式的文字。 */
    public static void drawText(GuiGraphicsExtractor graphics, Component text, float x, float y, float scale, int argb) {
        CookieGui.text(graphics, Minecraft.getInstance().font, text, x, y, scale, argb);
    }

    /** 以右上角为锚点绘制已有样式的文字。 */
    public static void drawRightAlignedText(GuiGraphicsExtractor graphics, Component text, float x, float y, float scale, int argb) {
        Font font = Minecraft.getInstance().font;
        CookieGui.text(graphics, font, text, x - font.width(text) * scale, y, scale, argb);
    }

    /** 以原始字号绘制主题文字。 */
    public static void drawFluidSubpixelText(GuiGraphicsExtractor graphics, Component text, float x, float y, int color) {
        drawSmoothText(graphics, text, x, y, 1.0f, color);
    }

    /** 使用当前 GUI 字体在浮点位置绘制组件文字。 */
    public static void drawSmoothText(GuiGraphicsExtractor graphics, Component text, float x, float y, float scale, int textColor) {
        Component styledText = text.copy().setStyle(text.getStyle().applyTo(FontManagerHelper.getGuiStyle()));
        drawText(graphics, styledText, x, y, scale, textColor);
    }

    /** 以默认字号绘制主题文字。 */
    public static void drawSmoothText(GuiGraphicsExtractor graphics, String text, float x, float y, int color) {
        drawSmoothText(graphics, Component.literal(text), x, y, 0.85f, color);
    }

    /** 将文本限制在指定宽度内，超出时追加省略号。 */
    public static String fitText(String text, int width, float scale) {
        var font = Minecraft.getInstance().font;
        Component styledText = FontManagerHelper.apply(text);
        return font.width(styledText) * scale <= width ? text
                : font.substrByWidth(styledText, Math.max(1, (int) (width / scale) - font.width(FontManagerHelper.apply("…")))).getString() + "…";
    }

    /** 将主题文字对齐到矩形中心。 */
    public static void drawCenteredSmoothText(GuiGraphicsExtractor graphics, Component text, float centerX, float centerY, float scale, int textColor) {
        var font = Minecraft.getInstance().font;
        float textWidth = font.width(FontManagerHelper.apply(text)) * scale;
        float textHeight = 9.0f * scale;
        drawSmoothText(graphics, text, centerX - textWidth / 2.0f, centerY - textHeight / 2.0f, scale, textColor);
    }

    /** 将鼠标横坐标换算为 GUI 浮点坐标。 */
    public static float getExactMouseX() {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        return (float) (client.mouseHandler.xpos() * ((double) window.getGuiScaledWidth() / (double) window.getScreenWidth()));
    }

    /** 将鼠标纵坐标换算为 GUI 浮点坐标。 */
    public static float getExactMouseY() {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        return (float) (client.mouseHandler.ypos() * ((double) window.getGuiScaledHeight() / (double) window.getScreenHeight()));
    }

    /** 在亚像素位置绘制原色纹理。 */
    public static void drawTexture(GuiGraphicsExtractor graphics, Identifier texture, float x, float y, float width, float height, int textureWidth, int textureHeight) {
        drawTexture(graphics, texture, x, y, width, height, textureWidth, textureHeight, 0xFFFFFFFF);
    }

    /** 在亚像素位置绘制带颜色调制的纹理。 */
    public static void drawTexture(GuiGraphicsExtractor graphics, Identifier texture, float x, float y, float width, float height, int textureWidth, int textureHeight, int color) {
        CookieGui.texture(graphics, texture, x, y, width, height, textureWidth, textureHeight, color);
    }
}
