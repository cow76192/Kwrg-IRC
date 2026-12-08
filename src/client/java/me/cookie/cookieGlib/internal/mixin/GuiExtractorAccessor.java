package me.cookie.cookieGlib.internal.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.joml.Matrix3x2fStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiGraphicsExtractor.class)
public interface GuiExtractorAccessor {

    /** 读取原版 GUI 的渲染队列。 */
    @Accessor("guiRenderState")
    GuiRenderState cookieGlib$getRenderState();

    /** 读取原版 GUI 的裁剪栈。 */
    @Accessor("scissorStack")
    GuiGraphicsExtractor.ScissorStack cookieGlib$getScissorStack();

    /** 让透明度视图与原版提取器共享裁剪栈。 */
    @Mutable
    @Accessor("scissorStack")
    void cookieGlib$setScissorStack(GuiGraphicsExtractor.ScissorStack stack);

    /** 让透明度视图与原版提取器共享坐标变换。 */
    @Mutable
    @Accessor("pose")
    void cookieGlib$setPose(Matrix3x2fStack pose);

    /** 读取原版提取器的鼠标横坐标。 */
    @Accessor("mouseX")
    int cookieGlib$getMouseX();

    /** 读取原版提取器的鼠标纵坐标。 */
    @Accessor("mouseY")
    int cookieGlib$getMouseY();
}
