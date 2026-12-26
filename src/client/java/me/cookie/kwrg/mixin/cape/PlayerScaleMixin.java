package me.cookie.kwrg.mixin.cape;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.cookie.kwrg.duck.KwrgAvatarState;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
import me.cookie.kwrg.render.PlayerDollHudRenderer;
import me.cookie.kwrg.render.cape.WaveyCapeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
public abstract class PlayerScaleMixin {

    @ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;isEntityUpsideDown(Lnet/minecraft/world/entity/LivingEntity;)Z"))
    private boolean kwrg$applyUpsideDown(boolean vanillaUpsideDown, LivingEntity entity, LivingEntityRenderState state) {
        if (!(entity instanceof Player player)) return vanillaUpsideDown;
        var appearance = PlayerCustomizationManager.resolveAppearance(player);
        if (state instanceof KwrgAvatarState avatar) avatar.kwrg$setAppearance(appearance);
        return vanillaUpsideDown || appearance.upsideDown();
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void kwrg$onExtractStateTail(LivingEntity entity, LivingEntityRenderState state, float partialTick, CallbackInfo ci) {
        if (!(entity instanceof Player player)) return;
        float scale;
        if (state instanceof KwrgAvatarState avatar) {
            var customCape = PlayerCustomizationManager.getPlayerCapeRenderType(player);
            avatar.kwrg$setCustomCape(customCape);
            avatar.kwrg$setCustomElytra(PlayerCustomizationManager.getPlayerElytraTexture(player));
            avatar.kwrg$setWaveyCape(state instanceof AvatarRenderState avatarState
                    ? WaveyCapeManager.snapshot(player, avatarState, customCape != null)
                    : null);
            scale = avatar.kwrg$getAppearance().scale();
        } else {
            scale = PlayerCustomizationManager.resolveAppearance(player).scale();
        }

        if (player == Minecraft.getInstance().player) {
            PlayerCustomizationManager.markLocalRenderState(state);
            if (PlayerCustomizationManager.inInventoryRendering) {
                // 背包和 HUD 预览保持原始大小，隐藏阴影。
                state.shadowRadius = 0.0f;
                state.shadowPieces.clear();
                if (PlayerDollHudRenderer.isExtractingHudDoll()) {
                    PlayerDollHudRenderer.markHudDollRenderState(state);
                }
                return;
            }
        }

        if (Math.abs(scale - 1.0f) > 0.001f) {
            state.scale *= scale;
            state.shadowRadius *= scale;
            if (state.isUpsideDown) state.boundingBoxHeight *= scale;
            if (state.nameTagAttachment != null) {
                state.nameTagAttachment = state.nameTagAttachment.scale(scale);
            }
        }
    }
}
