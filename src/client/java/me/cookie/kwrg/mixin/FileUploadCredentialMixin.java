package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.realmsclient.client.FileUpload;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FileUpload.class)
abstract class FileUploadCredentialMixin {
    @Unique private volatile ProtectedCredential kwrg$credential;

    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/User;getSessionId()Ljava/lang/String;"), require = 1, allow = 1)
    private String kwrg$seal(String value) {
        kwrg$credential = new ProtectedCredential(this, value);
        return "";
    }

    @ModifyExpressionValue(method = "uploadCookie", at = @At(value = "FIELD",
            target = "Lcom/mojang/realmsclient/client/FileUpload;sessionId:Ljava/lang/String;",
            opcode = Opcodes.GETFIELD), require = 1, allow = 1)
    private String kwrg$use(String placeholder) {
        return kwrg$credential.forUse(this);
    }
}
