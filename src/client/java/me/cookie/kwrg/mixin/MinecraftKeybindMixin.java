package me.cookie.kwrg.mixin;

import me.cookie.kwrg.CookieMain;
import me.cookie.kwrg.gui.IrcScreen;
import me.cookie.kwrg.irc.manager.GlaciteAdventurerManager;
import me.cookie.kwrg.window.render.WorldWindow;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftKeybindMixin {
    @Inject(method = "handleKeybinds", at = @At("TAIL"))
    private void onHandleKeybinds(CallbackInfo ci) {
        while (CookieMain.openIrcKey.consumeClick()) {
            IrcScreen.showGui();
        }
    }

    @Inject(method = "startUseItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/InteractionHand;values()[Lnet/minecraft/world/InteractionHand;"))
    private void kwrg$onUse(CallbackInfo ci) {
        if (!WorldWindow.controlling()) GlaciteAdventurerManager.onUse((Minecraft) (Object) this);
    }
}
