package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
abstract class MinecraftSessionLogMixin {
    // The sole constructor call in 26.2 is the "Session ID is {}" debug argument.
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/User;getSessionId()Ljava/lang/String;"), require = 1, allow = 1)
    private String kwrg$redactSessionLog(User user, Operation<String> original) {
        return "[redacted]";
    }
}
