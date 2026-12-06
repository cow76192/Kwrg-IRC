package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import me.cookie.kwrg.mixin.accessor.GuiDrawAccessor;
import me.cookie.kwrg.render.RoundedBlurRenderer;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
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
public abstract class RoundedBlurGuiRendererMixin {
    @Shadow @Final private List<?> draws;

    @Unique private TextureSetup kwrg$backdrop;

    @WrapMethod(method = "executeDrawRange")
    private void kwrg$copyBetweenPasses(Supplier<String> label, RenderTarget target, GpuBufferSlice transforms,
                                       int start, int end, Operation<Void> original) {
        int next = start;
        for (int i = start; i < end; i++) {
            var draw = (GuiDrawAccessor) this.draws.get(i);
            if (draw.kwrg$getPipeline() != RoundedBlurRenderer.ROUNDED_BLUR_PIPELINE) continue;

            if (next < i) original.call(label, target, transforms, next, i);

            // The attachment must be outside a render pass when a Vulkan copy runs.
            var backdrop = RoundedBlurRenderer.captureBackdrop(target);
            if (backdrop != null) {
                kwrg$backdrop = TextureSetup.singleTexture(backdrop,
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                try {
                    original.call(label, target, transforms, i, i + 1);
                } finally {
                    kwrg$backdrop = null;
                }
            }
            next = i + 1;
        }
        if (next < end) original.call(label, target, transforms, next, end);
    }

    @ModifyExpressionValue(method = "executeDraw", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer$Draw;textureSetup:Lnet/minecraft/client/gui/render/TextureSetup;"))
    private TextureSetup kwrg$bindBackdrop(TextureSetup textureSetup) {
        return kwrg$backdrop != null ? kwrg$backdrop : textureSetup;
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void kwrg$closeBackdrop(CallbackInfo ci) {
        RoundedBlurRenderer.close();
    }
}
