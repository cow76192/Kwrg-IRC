package me.cookie.cookieGlib.internal;

import me.cookie.cookieGlib.internal.mixin.GuiExtractorAccessor;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2fc;

/** Minecraft 26.2 的 GUI 提交接口。 */
public final class GuiRenderContext {

    private GuiRenderContext() {
    }

    /** 获取当前帧的 GUI 渲染状态。 */
    public static GuiRenderState state(GuiGraphicsExtractor graphics) {
        return ((GuiExtractorAccessor) graphics).cookieGlib$getRenderState();
    }

    /** 获取已转换到屏幕坐标的当前裁剪区域。 */
    public static @Nullable ScreenRectangle scissor(GuiGraphicsExtractor graphics) {
        return ((GuiExtractorAccessor) graphics).cookieGlib$getScissorStack().peek();
    }

    /** 转换浮点边界并与裁剪区域求交，供 Minecraft 排序和合批。 */
    public static @Nullable ScreenRectangle bounds(Matrix3x2fc pose, float x, float y, float width, float height,
                                                    @Nullable ScreenRectangle scissor) {
        float halfWidth = width * 0.5f;
        float halfHeight = height * 0.5f;
        float localCenterX = x + halfWidth;
        float localCenterY = y + halfHeight;
        float centerX = pose.m00() * localCenterX + pose.m10() * localCenterY + pose.m20();
        float centerY = pose.m01() * localCenterX + pose.m11() * localCenterY + pose.m21();

        // 直接求变换后的包围盒，无需为四个顶点分配向量。
        float extentX = Math.abs(pose.m00()) * halfWidth + Math.abs(pose.m10()) * halfHeight;
        float extentY = Math.abs(pose.m01()) * halfWidth + Math.abs(pose.m11()) * halfHeight;
        if (!(extentX > 0 && extentY > 0) || !Float.isFinite(centerX + centerY + extentX + extentY)) {
            return null;
        }
        int left = Mth.floor(centerX - extentX);
        int top = Mth.floor(centerY - extentY);
        int right = Mth.ceil(centerX + extentX);
        int bottom = Mth.ceil(centerY + extentY);
        ScreenRectangle bounds = new ScreenRectangle(left, top, right - left, bottom - top);
        return scissor == null ? bounds : scissor.intersection(bounds);
    }
}
