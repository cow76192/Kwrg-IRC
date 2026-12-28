package probe.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.server.Services;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import probe.Probe;

/** Supply the two dependencies of the offline test listener, leaving the real getter call intact. */
@Mixin(ClientHandshakePacketListenerImpl.class)
abstract class HandshakeFixture {
    @Inject(method = "setEncryption", at = @At("HEAD"), cancellable = true)
    private void stopBeforeNetwork(CallbackInfo ci) {
        Probe.finishSyntheticJoin();
        ci.cancel();
    }

    @Redirect(method = "authenticateServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;getUser()Lnet/minecraft/client/User;"), require = 2)
    private User testUser(Minecraft unused) {
        return Probe.USER;
    }

    @Redirect(method = "authenticateServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;services()Lnet/minecraft/server/Services;"))
    private Services testServices(Minecraft unused) {
        return Probe.offlineServices();
    }
}
