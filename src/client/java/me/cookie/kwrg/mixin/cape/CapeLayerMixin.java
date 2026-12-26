package me.cookie.kwrg.mixin.cape;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.duck.KwrgAvatarState;
import me.cookie.kwrg.render.cape.WaveyCapeManager;
import me.cookie.kwrg.render.cape.WaveyCapeRenderData;
import me.cookie.kwrg.render.cape.WaveyCapeRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CapeLayer.class)
public abstract class CapeLayerMixin {

    @Unique
    private static final ThreadLocal<RenderType> kwrg$pendingCustomType = new ThreadLocal<>();

    @Inject(method = "submit", at = @At("HEAD"), cancellable = true)
    private void kwrg$onSubmitHead(PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, AvatarRenderState state, float yRot, float xRot, CallbackInfo ci) {
        kwrg$pendingCustomType.remove();

        if (!(state instanceof KwrgAvatarState avatarState)) {
            return;
        }
        RenderType customType = avatarState.kwrg$getCustomCape();
        if (customType != null) {
            PlayerSkin skin = state.skin;
            if (skin != null && skin.body() != null) {
                if (skin.cape() == null) {
                    state.skin = new PlayerSkin(skin.body(), skin.body(), skin.elytra(), skin.model(), skin.secure());
                }
                state.showCape = true;
                kwrg$pendingCustomType.set(customType);
            }
        }

        WaveyCapeRenderData wavey = avatarState.kwrg$getWaveyCape();
        if (wavey == null) {
            return;
        }
        PlayerSkin skin = state.skin;
        if (skin == null || skin.cape() == null) {
            return;
        }
        ItemStack chest = state.chestEquipment;
        RenderType renderType = customType != null ? customType : RenderTypes.entitySolid(skin.cape().texturePath());
        kwrg$pendingCustomType.remove();
        poseStack.pushPose();
        try {
            CapeLayer layer = (CapeLayer) (Object) this;
            PlayerModel parentModel = layer.getParentModel();
            parentModel.root().translateAndRotate(poseStack);
            parentModel.body.translateAndRotate(poseStack);
            if (WaveyCapeManager.hasEquipmentLayer(chest, EquipmentClientInfo.LayerType.HUMANOID)) {
                poseStack.translate(0.0F, -0.053125F, 0.06875F);
            }
            float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
            submitNodeCollector.submitCustomGeometry(poseStack, renderType, (pose, vertexConsumer) -> {
                PoseStack sharedPoseStack = new PoseStack();
                sharedPoseStack.last().set(pose);
                WaveyCapeRenderer.render(sharedPoseStack, vertexConsumer, lightCoords, wavey, partialTick);
            });
        } finally {
            poseStack.popPose();
        }
        ci.cancel();
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void kwrg$onSubmitReturn(PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, AvatarRenderState state, float yRot, float xRot, CallbackInfo ci) {
        kwrg$pendingCustomType.remove();
    }

    @WrapOperation(
            method = "submit",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;entitySolid(Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/rendertype/RenderType;")
    )
    private RenderType kwrg$replaceCapeType(Identifier texture, Operation<RenderType> original) {
        RenderType customType = kwrg$pendingCustomType.get();
        if (customType != null) {
            return customType;
        }
        return original.call(texture);
    }
}
