package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.irc.manager.ESPManager;
import me.cookie.kwrg.render.ESPEntityState;
import me.cookie.kwrg.render.WorldOverlayRender;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;
    @Unique private ESPManager.@Nullable Frame kwrg$espFrame;

    @Inject(method = "render", at = @At("HEAD"))
    private void kwrg$beginEspFrame(GraphicsResourceAllocator allocator, DeltaTracker delta,
                                    boolean renderOutline, CameraRenderState camera, Matrix4fc modelView,
                                    GpuBufferSlice terrainFog, Vector4f fogColor, boolean renderSky, CallbackInfo ci) {
        kwrg$espFrame = ESPManager.beginFrame(camera, WorldOverlayRender.isShaderPackInUse());
    }

    @WrapOperation(method = "submitEntities", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private void kwrg$captureEspEntity(EntityRenderDispatcher dispatcher, EntityRenderState state,
                                       CameraRenderState camera, double x, double y, double z, PoseStack pose,
                                       SubmitNodeCollector collector, Operation<Void> original) {
        var frame = kwrg$espFrame;
        if (frame == null) {
            original.call(dispatcher, state, camera, x, y, z, pose, collector);
            return;
        }
        int id = ((ESPEntityState) state).kwrg$getEspEntityId();
        frame.captureEntity(id, state, y, () -> original.call(dispatcher, state, camera, x, y, z, pose, collector));
    }

    // LevelRenderer has executed the world frame graph and closed its PreparedFrame.
    // GameRenderer still has the world projection bound and draws its hand and vanilla outline blit later.
    @Inject(method = "render", at = @At("RETURN"), order = 2000)
    private void kwrg$renderAfterWorld(GraphicsResourceAllocator allocator, DeltaTracker delta,
                                       boolean renderOutline, CameraRenderState camera, Matrix4fc modelView,
                                       GpuBufferSlice terrainFog, Vector4f fogColor, boolean renderSky, CallbackInfo ci) {
        var esp = kwrg$espFrame;
        kwrg$espFrame = null;
        boolean iris = WorldOverlayRender.isShaderPackInUse();
        if (!camera.initialized || (esp == null && !iris)) return;

        var matrices = RenderSystem.getModelViewStack();
        var previousFog = RenderSystem.getShaderFog();
        matrices.pushMatrix().mul(modelView);
        try {
            RenderSystem.setShaderFog(terrainFog);
            if (iris) {
                var overlays = new SubmitNodeStorage();
                WorldOverlayRender.submit(new WorldOverlayRender.Context(camera, new PoseStack(), overlays));
                featureRenderDispatcher.renderAllFeatures(overlays);
            }
            if (esp != null) esp.render(camera, allocator, featureRenderDispatcher);
        } finally {
            RenderSystem.setShaderFog(previousFog);
            matrices.popMatrix();
        }
    }
}
