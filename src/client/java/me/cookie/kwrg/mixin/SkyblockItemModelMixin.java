package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.cookie.kwrg.mixin.accessor.CustomDataAccessor;
import me.cookie.kwrg.util.ServerPackManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemModelResolver.class)
public abstract class SkyblockItemModelMixin {
    @ModifyExpressionValue(method = {"appendItemLayers", "shouldPlaySwapAnimation", "swapAnimationScale"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;"))
    private Object kwrg$localModel(Object original, @Local(argsOnly = true) ItemStack stack) {
        if (!ServerPackManager.useLocalModels() || !(original instanceof Identifier model)
                || !"hypixel_skyblock".equals(model.getNamespace())) return original;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return original;
        var tag = ((CustomDataAccessor) (Object) data).kwrg$getTag();
        String id = tag.getStringOr("id", "");
        if (id.isEmpty() && tag.contains("quiver_arrow")) return Identifier.withDefaultNamespace("arrow");
        Identifier local = SkyblockItemHelper.localModel(id);
        // A head without its skin would display as a generic player.
        if (local == null || ("player_head".equals(local.getPath()) && !stack.has(DataComponents.PROFILE))) return original;
        return local;
    }
}
