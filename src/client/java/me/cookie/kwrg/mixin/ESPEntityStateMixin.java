package me.cookie.kwrg.mixin;

import me.cookie.kwrg.render.ESPEntityState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
public abstract class ESPEntityStateMixin implements ESPEntityState {
    @Unique private int kwrg$espEntityId;

    @Override
    public int kwrg$getEspEntityId() {
        return kwrg$espEntityId;
    }

    @Override
    public void kwrg$setEspEntityId(int id) {
        kwrg$espEntityId = id;
    }
}
