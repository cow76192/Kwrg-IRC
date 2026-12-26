package me.cookie.kwrg.duck;

import me.cookie.kwrg.irc.manager.PlayerCustomizationManager.ModelAppearance;
import me.cookie.kwrg.render.cape.WaveyCapeRenderData;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

public interface KwrgAvatarState {
    // 披风使用的是 RenderType
    RenderType kwrg$getCustomCape();
    void kwrg$setCustomCape(RenderType renderType);

    Identifier kwrg$getCustomElytra();
    void kwrg$setCustomElytra(Identifier texture);

    ModelAppearance kwrg$getAppearance();
    void kwrg$setAppearance(ModelAppearance appearance);

    WaveyCapeRenderData kwrg$getWaveyCape();
    void kwrg$setWaveyCape(WaveyCapeRenderData data);
}
