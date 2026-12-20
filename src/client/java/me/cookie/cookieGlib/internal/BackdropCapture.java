package me.cookie.cookieGlib.internal;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.gui.render.TextureSetup;
import org.jetbrains.annotations.Nullable;

/** 按 GUI 渲染器持有背景快照，在目标大小、格式或设备变化时重建。 */
public final class BackdropCapture implements AutoCloseable {

    private @Nullable GpuDevice device;
    private @Nullable GpuTexture texture;
    private @Nullable GpuTextureView view;
    private @Nullable TextureSetup setup;

    /** 在两个 render pass 之间复制当前颜色附件，供接下来的模糊批次使用。 */
    public @Nullable TextureSetup capture(RenderTarget target) {
        GpuTexture source = target.getColorTexture();
        if (source == null || source.isClosed() || (source.usage() & GpuTexture.USAGE_COPY_SRC) == 0) {
            return null;
        }
        int width = source.getWidth(0);
        int height = source.getHeight(0);
        GpuDevice currentDevice = RenderSystem.getDevice();
        if (texture == null || setup == null || device != currentDevice || texture.getWidth(0) != width
                || texture.getHeight(0) != height || texture.getFormat() != source.getFormat()) {
            close();
            texture = currentDevice.createTexture(() -> "CookieGLib backdrop",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, source.getFormat(),
                    width, height, 1, 1);
            view = currentDevice.createTextureView(texture);
            setup = TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            device = currentDevice;
        }

        currentDevice.createCommandEncoder().copyTextureToTexture(source, texture, 0, 0, 0, 0, 0, width, height);
        return setup;
    }

    /** 先释放纹理视图，再释放其底层纹理。 */
    @Override
    public void close() {
        setup = null;
        device = null;
        if (view != null) {
            view.close();
            view = null;
        }
        if (texture != null) {
            texture.close();
            texture = null;
        }
    }
}
