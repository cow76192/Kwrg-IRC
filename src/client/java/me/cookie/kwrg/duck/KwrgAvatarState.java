package me.cookie.kwrg.duck;

import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

public interface KwrgAvatarState {
    // 披风使用的是 RenderType
    RenderType kwrg$getCustomCape();
    void kwrg$setCustomCape(RenderType renderType);

    Identifier kwrg$getCustomElytra();
    void kwrg$setCustomElytra(Identifier texture);

    boolean kwrg$isSpin();
    void kwrg$setSpin(boolean spin);

    float kwrg$getSpinX();
    void kwrg$setSpinX(float spinX);

    float kwrg$getSpinY();
    void kwrg$setSpinY(float spinY);

    float kwrg$getSpinZ();
    void kwrg$setSpinZ(float spinZ);

    boolean kwrg$isWine();
    void kwrg$setWine(boolean wine);
}