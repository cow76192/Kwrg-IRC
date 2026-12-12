package me.cookie.cookieGlib.internal.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.render.GuiRenderer$Draw")
public interface GuiDrawAccessor {

    /** 检查已合批的绘制任务所用的管线。 */
    @Accessor("pipeline")
    RenderPipeline cookieGlib$getPipeline();
}
