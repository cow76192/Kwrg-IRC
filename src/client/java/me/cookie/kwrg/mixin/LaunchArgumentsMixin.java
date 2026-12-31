package me.cookie.kwrg.mixin;

import me.cookie.kwrg.ratprotect.LaunchArguments;
import net.minecraft.client.main.Main;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Main.class)
abstract class LaunchArgumentsMixin {
    @Inject(method = "main", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Ljoptsimple/OptionParser;parse([Ljava/lang/String;)Ljoptsimple/OptionSet;"), require = 1, allow = 1)
    private static void kwrg$discardLaunchToken(String[] args, CallbackInfo ci) {
        LaunchArguments.discardToken(args);
    }
}
