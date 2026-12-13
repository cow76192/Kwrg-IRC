package me.cookie.kwrg.mixin.cape;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import me.cookie.kwrg.duck.KwrgAvatarState;
import me.cookie.kwrg.util.JellyAnimation;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
public abstract class PlayerAnimationMixin {

    @Inject(
            method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
            at = @At("HEAD")
    )
    private void kwrg$applySpin(LivingEntityRenderState state, PoseStack pose, float bodyRot, float scale, CallbackInfo ci) {
        if (!(state instanceof KwrgAvatarState avatarState) || !avatarState.kwrg$isSpin()) return;

        float seconds = state.ageInTicks / 20.0f;
        float pivotY = state.boundingBoxHeight * 0.5f;
        if (state.isUpsideDown) pivotY /= state.scale;
        pose.mulPose(Axis.YP.rotationDegrees(avatarState.kwrg$getSpinY() * seconds));
        pose.translate(0.0f, pivotY, 0.0f);
        pose.mulPose(Axis.XP.rotationDegrees(avatarState.kwrg$getSpinX() * seconds));
        pose.mulPose(Axis.ZP.rotationDegrees(avatarState.kwrg$getSpinZ() * seconds));
        pose.translate(0.0f, -pivotY, 0.0f);
    }

    @Inject(
            method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
            at = @At("RETURN")
    )
    private void kwrg$applyWine(LivingEntityRenderState state, PoseStack pose, float bodyRot, float scale, CallbackInfo ci) {
        if (!(state instanceof KwrgAvatarState avatarState) || !avatarState.kwrg$isWine()) return;

        float squash = JellyAnimation.squash(state.ageInTicks / 20.0f);
        float pivotY = state.boundingBoxHeight * 0.5f;
        if (state.isUpsideDown) pivotY /= state.scale;
        pose.translate(0.0f, pivotY, 0.0f);
        pose.scale(JellyAnimation.widthScale(squash), JellyAnimation.heightScale(squash), 1.0f);
        pose.translate(0.0f, -pivotY, 0.0f);
    }
}