package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.cookie.kwrg.util.ServerPackManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemModels;
import net.minecraft.client.renderer.special.PlayerHeadSpecialRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerHeadSpecialRenderer.class)
public abstract class SkyblockHeadMixin {
    @ModifyExpressionValue(method = "extractArgument", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;"))
    private Object kwrg$headProfile(Object original, @Local(argsOnly = true) ItemStack stack) {
        if (!ServerPackManager.useLocalModels() || original != null) return original;
        return SkyblockItemModels.headProfile(stack);
    }
}
