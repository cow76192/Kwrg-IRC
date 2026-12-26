package me.cookie.kwrg.mixin.cape;

import me.cookie.kwrg.duck.KwrgAvatarState;
import me.cookie.kwrg.render.cape.WaveyCapeManager;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {
    // AvatarRenderer fills skin, equipment and showCape after LivingEntityRenderer returns.
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"))
    private void kwrg$extractWaveyCape(Avatar entity, AvatarRenderState state, float partialTick, CallbackInfo ci) {
        if (state instanceof KwrgAvatarState avatar) {
            avatar.kwrg$setWaveyCape(entity instanceof Player player
                    ? WaveyCapeManager.snapshot(player, state, avatar.kwrg$getCustomCape() != null, partialTick)
                    : null);
        }
    }
}
