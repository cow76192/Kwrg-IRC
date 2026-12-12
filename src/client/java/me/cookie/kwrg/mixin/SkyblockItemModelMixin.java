package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.cookie.kwrg.util.ServerPackManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemModels;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemModelResolver.class)
public abstract class SkyblockItemModelMixin {
    @ModifyExpressionValue(method = {"appendItemLayers", "shouldPlaySwapAnimation", "swapAnimationScale"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;"))
    private Object kwrg$localModel(Object original, @Local(argsOnly = true) ItemStack stack) {
        if (!ServerPackManager.useLocalModels() || !(original instanceof Identifier model)
                || !"hypixel_skyblock".equals(model.getNamespace())) return original;
        return SkyblockItemModels.model(stack, model);
    }
}
