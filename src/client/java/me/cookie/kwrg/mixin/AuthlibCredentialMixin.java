package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.authlib.minecraft.client.MinecraftClient;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = MinecraftClient.class, remap = false)
abstract class AuthlibCredentialMixin {
    @Unique private volatile ProtectedCredential kwrg$credential;

    @ModifyVariable(method = "<init>", at = @At("LOAD"), index = 1, argsOnly = true, require = 1, allow = 1)
    private String kwrg$seal(String value) {
        if (value == null) return null; // Keep unauthenticated clients header-free.
        kwrg$credential = new ProtectedCredential(this, value);
        return "";
    }

    // The first GETFIELD is only a null check. Restore the value at the header construction site.
    @ModifyExpressionValue(method = "prepareRequest", at = @At(value = "FIELD",
            target = "Lcom/mojang/authlib/minecraft/client/MinecraftClient;accessToken:Ljava/lang/String;",
            opcode = Opcodes.GETFIELD, ordinal = 1), require = 1, allow = 1)
    private String kwrg$use(String placeholder) {
        return kwrg$credential.forUse(this);
    }
}
