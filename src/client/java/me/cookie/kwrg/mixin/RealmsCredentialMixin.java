package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.realmsclient.client.RealmsClient;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(RealmsClient.class)
abstract class RealmsCredentialMixin {
    @Unique private volatile ProtectedCredential kwrg$credential;

    @ModifyVariable(method = "<init>", at = @At("LOAD"), index = 1, argsOnly = true, require = 1, allow = 1)
    private String kwrg$seal(String value) {
        kwrg$credential = new ProtectedCredential(this, value);
        return "";
    }

    @ModifyExpressionValue(method = "execute", at = @At(value = "FIELD",
            target = "Lcom/mojang/realmsclient/client/RealmsClient;sessionId:Ljava/lang/String;",
            opcode = Opcodes.GETFIELD), require = 1, allow = 1)
    private String kwrg$use(String placeholder) {
        return kwrg$credential.forUse(this);
    }
}
