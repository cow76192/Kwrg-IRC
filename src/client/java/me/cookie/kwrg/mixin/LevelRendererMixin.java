package me.cookie.kwrg.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.render.WorldOverlayRender;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;
    @Shadow @Final private GameRenderer gameRenderer;

    // The world frame is closed before collecting overlays onto the composited target.
    @Inject(method = "render", at = @At("RETURN"), order = 2000)
    private void kwrg$renderAfterComposite(GraphicsResourceAllocator allocator,
                                               boolean renderOutline, CameraRenderState camera,
                                               GpuBufferSlice terrainFog, Vector4f fogColor, boolean renderSky,
                                               boolean consistentDepthRequired,
                                               CallbackInfo ci) {
        if (!camera.initialized || !WorldOverlayRender.requiresPostComposite()) return;

        var matrices = RenderSystem.getModelViewStack();
        var previousFog = RenderSystem.getShaderFog();
        matrices.pushMatrix().mul(camera.viewRotationMatrix);
        try {
            RenderSystem.setShaderFog(terrainFog);
            var overlays = new SubmitNodeStorage();
            WorldOverlayRender.submit(new WorldOverlayRender.Context(camera, new PoseStack(), overlays));
            try (var frame = featureRenderDispatcher.prepareFrame(overlays)) {
                if (frame.isEmpty()) return;
                var target = gameRenderer.mainRenderTarget();
                try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                        () -> "Kwrg world overlays", target.getColorTextureView(), Optional.empty(),
                        target.getDepthTextureView(), OptionalDouble.empty())) {
                    RenderSystem.bindDefaultUniforms(pass);
                    FeatureRenderDispatcher.renderAllFeatures(pass, frame);
                }
            }
        } finally {
            RenderSystem.setShaderFog(previousFog);
            matrices.popMatrix();
        }
    }
}
