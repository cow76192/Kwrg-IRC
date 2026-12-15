package me.cookie.cookieGlib.svg.gpu;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.cookie.cookieGlib.internal.GuiRenderContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;

import java.awt.geom.AffineTransform;

/** Immutable snapshot for the deferred GUI queue. The mask stays fixed as the paint UVs move. */
record SvgQuad(Matrix3x2f pose, ScreenRectangle scissorArea, ScreenRectangle bounds,
               TextureSetup textureSetup, int width, int height, int alpha, AffineTransform uv)
        implements GuiElementRenderState {
    private static final Identifier CLIP_SHADER = Identifier.fromNamespaceAndPath("cookieglib", "core/svg_clip");
    private static final RenderPipeline CLIP = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/svg_clip"))
            .withVertexShader(CLIP_SHADER)
            .withFragmentShader(CLIP_SHADER)
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
            .build();

    static boolean clipSupported() {
        return RenderSystem.getDevice().precompilePipeline(CLIP).isValid();
    }

    static void submit(GuiGraphicsExtractor graphics, TextureSetup texture, int width, int height,
                       AffineTransform transform, int alpha, AffineTransform uv) {
        if (alpha <= 0) return;
        Matrix3x2f pose = new Matrix3x2f(graphics.pose());
        if (transform != null) {
            pose.mul(new Matrix3x2f((float) transform.getScaleX(), (float) transform.getShearY(),
                    (float) transform.getShearX(), (float) transform.getScaleY(),
                    (float) transform.getTranslateX(), (float) transform.getTranslateY()));
        }
        var clip = GuiRenderContext.scissor(graphics);
        var bounds = GuiRenderContext.bounds(pose, 0, 0, width, height, clip);
        if (bounds != null) {
            GuiRenderContext.state(graphics).addGuiElement(new SvgQuad(pose, clip, bounds, texture, width, height, alpha, uv));
        }
    }

    @Override
    public RenderPipeline pipeline() {
        return uv == null ? RenderPipelines.GUI_TEXTURED : CLIP;
    }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        vertex(vertices, 0, 0);
        vertex(vertices, 0, 1);
        vertex(vertices, 1, 1);
        vertex(vertices, 1, 0);
    }

    private void vertex(VertexConsumer vertices, int u, int v) {
        float x = u * width, y = v * height;
        vertices.addVertexWith2DPose(pose, x, y);
        if (uv == null) {
            vertices.setUv(u, v).setColor((alpha << 24) | 0xffffff);
        } else {
            float s = (float) (uv.getScaleX() * x + uv.getShearX() * y + uv.getTranslateX());
            float t = (float) (uv.getShearY() * x + uv.getScaleY() * y + uv.getTranslateY());
            vertices.setUv(s, t).setColor((alpha << 24) | (u * 255 << 16) | (v * 255 << 8));
        }
    }
}
