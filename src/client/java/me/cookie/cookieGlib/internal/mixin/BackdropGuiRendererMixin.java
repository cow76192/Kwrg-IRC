package me.cookie.cookieGlib.internal.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import me.cookie.cookieGlib.internal.BackdropCapture;
import me.cookie.cookieGlib.internal.BackdropRenderState;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Supplier;

@Mixin(GuiRenderer.class)
public abstract class BackdropGuiRendererMixin {

    @Shadow @Final private List<?> draws;
    @Unique private final BackdropCapture cookieGlib$capture = new BackdropCapture();
    @Unique private @Nullable TextureSetup cookieGlib$backdrop;

    /** 保持原版 GUI 顺序，让连续的同类背景效果共享同一份快照。 */
    @WrapMethod(method = "executeDrawRange")
    private void cookieGlib$drawBackdrops(Supplier<String> label, RenderTarget target, GpuBufferSlice transforms,
                                          int start, int end, Operation<Void> original) {
        int next = start;
        for (int i = start; i < end; i++) {
            RenderPipeline pipeline = cookieGlib$pipeline(i);
            if (!BackdropRenderState.samplesBackdrop(pipeline)) {
                continue;
            }
            if (next < i) {
                original.call(label, target, transforms, next, i);
            }

            int blurEnd = i + 1;
            while (blurEnd < end && cookieGlib$pipeline(blurEnd) == pipeline) {
                blurEnd++;
            }

            // Vulkan 要求在 render pass 结束后才能复制颜色附件。
            cookieGlib$backdrop = cookieGlib$capture.capture(target);
            if (cookieGlib$backdrop != null) {
                try {
                    original.call(label, target, transforms, i, blurEnd);
                } finally {
                    cookieGlib$backdrop = null;
                }
            }
            next = blurEnd;
            i = blurEnd - 1;
        }
        if (next < end) {
            original.call(label, target, transforms, next, end);
        }
    }

    /** 获取指定 GUI 批次的管线。 */
    @Unique
    private RenderPipeline cookieGlib$pipeline(int index) {
        var draw = (GuiDrawAccessor) draws.get(index);
        return draw.cookieGlib$getPipeline();
    }

    /** 为模糊绘制绑定快照，常规绘制继续使用各自的纹理。 */
    @ModifyExpressionValue(method = "executeDraw", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer$Draw;textureSetup:Lnet/minecraft/client/gui/render/TextureSetup;"))
    private TextureSetup cookieGlib$bindBackdrop(TextureSetup textureSetup) {
        return cookieGlib$backdrop == null ? textureSetup : cookieGlib$backdrop;
    }

    /** 随原版 GUI 渲染器释放背景快照。 */
    @Inject(method = "close", at = @At("HEAD"))
    private void cookieGlib$closeBackdrop(CallbackInfo ci) {
        cookieGlib$capture.close();
    }
}
