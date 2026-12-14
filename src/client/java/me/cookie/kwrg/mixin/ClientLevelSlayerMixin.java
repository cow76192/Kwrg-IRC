package me.cookie.kwrg.mixin;

import me.cookie.kwrg.irc.manager.slayer.SlayerESPManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLevelSlayerMixin {
    @Inject(method = "setServerVerifiedBlockState", at = @At("RETURN"))
    private void kwrg$trackSlayerBeacon(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        SlayerESPManager.onServerBlockChange((ClientLevel) (Object) this, pos, state);
    }
}
