package me.cookie.kwrg.mixin.accessor;

import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Hud.class)
public interface HudTabListAccessor {

    @Accessor("tabList")
    PlayerTabOverlay kwrg$getTabList();
}
