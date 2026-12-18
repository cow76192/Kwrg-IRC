package me.cookie.kwrg.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.render.ESPModelRenderer;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SubmitNodeCollection.class)
public abstract class ESPModelSubmitMixin {
    @Inject(method = "submitModel", at = @At("HEAD"))
    private <S> void kwrg$captureEspModel(Model<? super S> model, S state, PoseStack poses, RenderType source,
                                          int light, int overlay, int tint, @Nullable TextureAtlasSprite sprite,
                                          int outlineColor, ModelFeatureRenderer.@Nullable CrumblingOverlay crumbling,
                                          CallbackInfo ci) {
        ESPModelRenderer.captureModel(model, state, poses, source, sprite);
    }
}
