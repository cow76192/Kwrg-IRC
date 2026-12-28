package probe.mixin;

import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import probe.Probe;

/** Only the probe's own synthetic instance may exercise an injected access. */
@Mixin(User.class)
abstract class InjectedReadFixture {
    @Inject(method = "getName", at = @At("HEAD"))
    private void probe$checkInjectedPath(CallbackInfoReturnable<String> cir) {
        if ((Object) this == Probe.USER) {
            Probe.injectionRejected = Probe.USER.getAccessToken().isEmpty();
        }
    }
}
