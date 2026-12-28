package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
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

    @Unique private boolean kwrg$hasSession;

    // An untrusted caller must not replace the vanilla singleton with a blank session.
    @WrapWithCondition(method = "getOrCreate(Lnet/minecraft/client/Minecraft;)Lcom/mojang/realmsclient/client/RealmsClient;",
            at = @At(value = "FIELD", target = "Lcom/mojang/realmsclient/client/RealmsClient;realmsClientInstance:Lcom/mojang/realmsclient/client/RealmsClient;",
                    opcode = Opcodes.PUTSTATIC), require = 1, allow = 1)
    private static boolean kwrg$cacheAuthenticatedClient(RealmsClient client) {
        return ((RealmsCredentialMixin) (Object) client).kwrg$hasSession;
    }

    @ModifyVariable(method = "<init>", at = @At("LOAD"), index = 1, argsOnly = true, require = 1, allow = 1)
    private String kwrg$seal(String value) {
        kwrg$hasSession = !value.isEmpty();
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
