package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import me.cookie.kwrg.util.ServerPackManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemModels;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ItemModelResolver.class)
public abstract class SkyblockItemModelMixin {
    // Catharsis modifies the component read. Wait until the resolved ID is stored so
    // it sees the original stack and its slot, item and fall-through rules run first.
    @ModifyVariable(method = {"appendItemLayers", "shouldPlaySwapAnimation", "swapAnimationScale"},
            at = @At("STORE"), ordinal = 0)
    private Identifier kwrg$localModel(Identifier resolved, @Local(argsOnly = true) ItemStack stack) {
        if (!ServerPackManager.useLocalModels() || resolved == null
                || !"hypixel_skyblock".equals(resolved.getNamespace())
                || !resolved.equals(stack.get(DataComponents.ITEM_MODEL))) return resolved;
        return SkyblockItemModels.model(stack, resolved);
    }
}
