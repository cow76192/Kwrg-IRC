package me.cookie.kwrg.mixin.cape;

import me.cookie.kwrg.duck.KwrgAvatarState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
public class AvatarRenderStateMixin implements KwrgAvatarState {
    @Unique private RenderType kwrg$customCape = null;
    @Unique private Identifier kwrg$customElytra = null;
    @Unique private boolean kwrg$spin = false;
    @Unique private float kwrg$spinX = 0.0f;
    @Unique private float kwrg$spinY = 0.0f;
    @Unique private float kwrg$spinZ = 0.0f;
    @Unique private boolean kwrg$wine = false;

    @Override
    public RenderType kwrg$getCustomCape() {
        return kwrg$customCape;
    }

    @Override
    public void kwrg$setCustomCape(RenderType renderType) {
        this.kwrg$customCape = renderType;
    }

    @Override
    public Identifier kwrg$getCustomElytra() {
        return kwrg$customElytra;
    }

    @Override
    public void kwrg$setCustomElytra(Identifier texture) {
        this.kwrg$customElytra = texture;
    }

    @Override
    public boolean kwrg$isSpin() {
        return kwrg$spin;
    }

    @Override
    public void kwrg$setSpin(boolean spin) {
        this.kwrg$spin = spin;
    }

    @Override
    public float kwrg$getSpinX() {
        return kwrg$spinX;
    }

    @Override
    public void kwrg$setSpinX(float spinX) {
        this.kwrg$spinX = spinX;
    }

    @Override
    public float kwrg$getSpinY() {
        return kwrg$spinY;
    }

    @Override
    public void kwrg$setSpinY(float spinY) {
        this.kwrg$spinY = spinY;
    }

    @Override
    public float kwrg$getSpinZ() {
        return kwrg$spinZ;
    }

    @Override
    public void kwrg$setSpinZ(float spinZ) {
        this.kwrg$spinZ = spinZ;
    }

    @Override
    public boolean kwrg$isWine() {
        return kwrg$wine;
    }

    @Override
    public void kwrg$setWine(boolean wine) {
        this.kwrg$wine = wine;
    }
}