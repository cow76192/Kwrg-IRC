package me.cookie.kwrg.mixin;

import me.cookie.kwrg.render.ESPEntityState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public abstract class ESPEntityExtractMixin {
    @Inject(method = "extractEntity", at = @At("RETURN"))
    private void kwrg$storeEspEntityId(Entity entity, float partialTick, CallbackInfoReturnable<EntityRenderState> cir) {
        ((ESPEntityState) cir.getReturnValue()).kwrg$setEspEntityId(entity.getId());
    }
}
