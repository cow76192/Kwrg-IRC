package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import me.cookie.kwrg.ratprotect.RatProtect;
import me.cookie.kwrg.ratprotect.RatProtectScreen;
import net.minecraft.client.User;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(User.class)
abstract class UserTokenMixin implements ProtectedCredential.ClipboardAction {
    @Unique private volatile ProtectedCredential kwrg$credential;

    @Override
    public boolean kwrg$copyConfirmed(RatProtectScreen screen) {
        return kwrg$credential.copyConfirmed(this, screen);
    }

    // 26.2 reads the field independently in each getter, including the composite session ID.
    @Inject(method = {"getAccessToken()Ljava/lang/String;", "getSessionId()Ljava/lang/String;"},
            at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void kwrg$checkTokenAccess(CallbackInfoReturnable<String> cir) {
        if (!RatProtect.permit(cir.getId())) cir.setReturnValue("");
    }

    @ModifyVariable(method = "<init>", at = @At("LOAD"), index = 3, argsOnly = true, require = 1, allow = 1)
    private String kwrg$seal(String value) {
        kwrg$credential = new ProtectedCredential(this, value);
        return "";
    }

    @ModifyExpressionValue(method = {"getAccessToken", "getSessionId"}, at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/User;accessToken:Ljava/lang/String;",
            opcode = Opcodes.GETFIELD), require = 2, allow = 2)
    private String kwrg$use(String placeholder) {
        return kwrg$credential.forUse(this);
    }
}
