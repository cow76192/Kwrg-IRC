package me.cookie.kwrg.mixin;

import me.cookie.kwrg.ratprotect.RatProtect;
import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(User.class)
abstract class UserTokenMixin {
    // 26.2 reads the field independently in each getter, including the composite session ID.
    @Inject(method = {"getAccessToken()Ljava/lang/String;", "getSessionId()Ljava/lang/String;"},
            at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void kwrg$checkTokenAccess(CallbackInfoReturnable<String> cir) {
        if (!RatProtect.permit(cir.getId())) cir.setReturnValue("");
    }
}
