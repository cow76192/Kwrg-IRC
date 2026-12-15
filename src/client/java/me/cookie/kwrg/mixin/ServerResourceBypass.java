package me.cookie.kwrg.mixin;

import me.cookie.kwrg.util.ServerPackManager;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ServerResourceBypass {

    @Shadow
    @Final protected Connection connection;

    @Inject(method = "handleResourcePackPush", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/common/ClientboundResourcePackPushPacket;id()Ljava/util/UUID;"), cancellable = true)
    private void onHandleResourcePackPush(ClientboundResourcePackPushPacket packet, CallbackInfo ci) {
        if (!ServerPackManager.intercept(packet)) return;
        ServerPackManager.handlePush(packet, connection);
        ci.cancel();
    }

    @Inject(method = "handleResourcePackPop", at = @At("RETURN"))
    private void onPackPop(ClientboundResourcePackPopPacket packet, CallbackInfo ci) {
        ServerPackManager.pop(packet.id());
    }
}
