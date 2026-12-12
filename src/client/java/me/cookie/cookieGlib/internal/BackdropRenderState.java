package me.cookie.cookieGlib.internal;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

/** 把模糊区域和参数写入同一个四边形，避免每个区域单独上传 uniform。 */
public record BackdropRenderState(RenderPipeline pipeline, Matrix3x2f pose,
                                  @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                                  float x, float y, float width, float height, int parameters)
        implements GuiElementRenderState {

    private static final Identifier SHADER = Identifier.fromNamespaceAndPath("cookieglib", "core/backdrop");
    private static final RenderPipeline BLUR = createPipeline("blur", false);
    private static final RenderPipeline GLASS = createPipeline("glass", true);
    private static final int MAX_SAMPLES = 32;

    /** 判断渲染批次是否需要采样背景。 */
    public static boolean samplesBackdrop(RenderPipeline pipeline) {
        return pipeline == BLUR || pipeline == GLASS;
    }

    /** 验证参数和裁剪区域，提交可见的模糊矩形。 */
    public static void submit(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                              boolean glass, float cornerRadius, float blurPixels, float directions,
                              float quality, float alpha) {
        if (!(width > 0 && height > 0 && alpha > 0) || !Float.isFinite(x + y + width + height)
                || !(blurPixels >= 0 && directions > 0 && quality > 0)
                || !Float.isFinite(cornerRadius + blurPixels + directions + quality)) {
            return;
        }
        int opacity = Math.round(Mth.clamp(alpha, 0, 1) * 255);
        if (opacity == 0) {
            return;
        }
        var pose = graphics.pose();
        var scissor = GuiRenderContext.scissor(graphics);
        var bounds = GuiRenderContext.bounds(pose, x, y, width, height, scissor);
        if (bounds == null) {
            return;
        }

        // UV 保留局部坐标，顶点颜色的四个通道携带每个矩形的常量。
        int roundness = Math.round(Mth.clamp(cornerRadius / height, 0, 0.5f) * 510);
        // 全屏模糊在默认质量下使用较少采样，最高档保留其余采样预算。
        double qualityFactor = Math.min(1.0, Math.sqrt((double) directions * quality / (16 * 32)));
        int samples = 6 + (int) Math.round((MAX_SAMPLES - 6) * qualityFactor);
        int blur = Math.round(Mth.clamp(blurPixels, 0, 255));
        int parameters = (opacity << 24) | (roundness << 16) | (samples << 8) | blur;
        GuiRenderContext.state(graphics).addGuiElement(new BackdropRenderState(glass ? GLASS : BLUR,
                new Matrix3x2f(pose), scissor, bounds, x, y, width, height, parameters));
    }

    /** 在实际绘制前由 GUI 渲染挂钩绑定背景快照。 */
    @Override
    public TextureSetup textureSetup() {
        return TextureSetup.noTexture();
    }

    /** 写入用于计算局部坐标和圆角边界的四个顶点。 */
    @Override
    public void buildVertices(VertexConsumer vertices) {
        vertices.addVertexWith2DPose(pose, x, y).setUv(0, 0).setColor(parameters);
        vertices.addVertexWith2DPose(pose, x, y + height).setUv(0, 1).setColor(parameters);
        vertices.addVertexWith2DPose(pose, x + width, y + height).setUv(1, 1).setColor(parameters);
        vertices.addVertexWith2DPose(pose, x + width, y).setUv(1, 0).setColor(parameters);
    }

    /** 使用相同的 Blaze3D 管线描述支持 OpenGL 和 Vulkan。 */
    private static RenderPipeline createPipeline(String name, boolean glass) {
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/" + name))
                .withVertexShader(Identifier.fromNamespaceAndPath("cookieglib", "core/gui_quad"))
                .withFragmentShader(SHADER)
                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                .withCull(false)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS);
        if (glass) {
            builder.withShaderDefine("COOKIE_GLASS");
        }
        return builder.build();
    }
}
