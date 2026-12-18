package me.cookie.kwrg.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.render.WorldOverlayRender;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;

    // The world frame is closed before collecting overlays onto the composited target.
    @Inject(method = "render", at = @At("RETURN"), order = 2000)
    private void kwrg$renderAfterIrisComposite(GraphicsResourceAllocator allocator, DeltaTracker delta,
                                               boolean renderOutline, CameraRenderState camera, Matrix4fc modelView,
                                               GpuBufferSlice terrainFog, Vector4f fogColor, boolean renderSky,
                                               CallbackInfo ci) {
        if (!camera.initialized || !WorldOverlayRender.isShaderPackInUse()) return;

        var matrices = RenderSystem.getModelViewStack();
        var previousFog = RenderSystem.getShaderFog();
        matrices.pushMatrix().mul(modelView);
        try {
            RenderSystem.setShaderFog(terrainFog);
            var overlays = new SubmitNodeStorage();
            WorldOverlayRender.submit(new WorldOverlayRender.Context(camera, new PoseStack(), overlays));
            featureRenderDispatcher.renderAllFeatures(overlays);
        } finally {
            RenderSystem.setShaderFog(previousFog);
            matrices.popMatrix();
        }
    }
}
