package me.cookie.kwrg.mixin.accessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CustomData.class)
public interface CustomDataAccessor {
    // Read only. Copying an item's entire NBT for every rendered frame is expensive.
    @Accessor("tag")
    CompoundTag kwrg$getTag();
}
