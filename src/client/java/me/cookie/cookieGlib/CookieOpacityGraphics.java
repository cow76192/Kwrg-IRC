package me.cookie.cookieGlib;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.cursor.CursorType;
import me.cookie.cookieGlib.internal.mixin.GuiExtractorAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/** 在相同的原版 GUI 队列中绘制淡入淡出的子树。 */
final class CookieOpacityGraphics extends GuiGraphicsExtractor {

    private final GuiGraphicsExtractor base;
    final float opacity;

    /** 共享原版的坐标、裁剪与渲染队列，合并嵌套的透明度。 */
    CookieOpacityGraphics(GuiGraphicsExtractor base, float opacity) {
        this(base, opacity, (GuiExtractorAccessor) base);
    }

    /** 使用原版提取器的帧信息初始化透明度视图。 */
    private CookieOpacityGraphics(GuiGraphicsExtractor base, float opacity, GuiExtractorAccessor source) {
        super(Minecraft.getInstance(), source.cookieGlib$getRenderState(), source.cookieGlib$getMouseX(), source.cookieGlib$getMouseY());
        var target = (GuiExtractorAccessor) (Object) this;
        target.cookieGlib$setPose(base.pose());
        target.cookieGlib$setScissorStack(source.cookieGlib$getScissorStack());
        if (base instanceof CookieOpacityGraphics parent) {
            this.base = parent.base;
            this.opacity = opacity * parent.opacity;
        } else {
            this.base = base;
            this.opacity = opacity;
        }
    }

    /** 按子树透明度调整原版填充。 */
    @Override
    public void fill(RenderPipeline pipeline, int x1, int y1, int x2, int y2, int color) {
        base.fill(pipeline, x1, y1, x2, y2, CookieGui.withAlpha(color, opacity));
    }

    /** 按子树透明度调整原版渐变。 */
    @Override
    public void fillGradient(int x1, int y1, int x2, int y2, int top, int bottom) {
        base.fillGradient(x1, y1, x2, y2, CookieGui.withAlpha(top, opacity), CookieGui.withAlpha(bottom, opacity));
    }

    /** 按子树透明度调整原版文字。 */
    @Override
    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow) {
        base.text(font, text, x, y, CookieGui.withAlpha(color, opacity), shadow);
    }

    /** 给原色贴图应用子树透明度。 */
    @Override
    public void blit(RenderPipeline pipeline, Identifier texture, int x, int y, float u, float v,
                     int width, int height, int textureWidth, int textureHeight) {
        blit(pipeline, texture, x, y, u, v, width, height, textureWidth, textureHeight, 0xFFFFFFFF);
    }

    /** 保留贴图色调并叠乘子树透明度。 */
    @Override
    public void blit(RenderPipeline pipeline, Identifier texture, int x, int y, float u, float v,
                     int width, int height, int textureWidth, int textureHeight, int color) {
        int faded = CookieGui.withAlpha(color, opacity);
        if ((faded >>> 24) != 0) {
            base.blit(pipeline, texture, x, y, u, v, width, height, textureWidth, textureHeight, faded);
        }
    }

    /** 将鼠标样式传回实际负责显示的提取器。 */
    @Override
    public void requestCursor(CursorType cursor) {
        base.requestCursor(cursor);
    }

    /** 将输入法预编辑浮层交给原版延迟渲染。 */
    @Override
    public void setPreeditOverlay(Renderable overlay) {
        base.setPreeditOverlay(overlay);
    }
}
