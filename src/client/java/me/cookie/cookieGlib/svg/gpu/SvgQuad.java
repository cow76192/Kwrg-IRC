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

/** 为延迟绘制的 GUI 队列保存不可变快照。支持图集子区域 UV、解析裁剪矩形与裁剪蒙版。 */
record SvgQuad(Matrix3x2f pose, ScreenRectangle scissorArea, ScreenRectangle bounds,
               TextureSetup textureSetup, float x0, float y0, float x1, float y1,
               float u0, float v0, float u1, float v1, int color, AffineTransform uv, float strokeLevel)
        implements GuiElementRenderState {
    private static final RenderPipeline CLIP = pipeline("svg_clip", true);
    private static final RenderPipeline STROKE = pipeline("svg_stroke", false);
    // 仅在渲染线程提交时复用，避免每个图层分配额外的临时矩阵。
    private static final Matrix3x2f SCRATCH = new Matrix3x2f();

    private static RenderPipeline pipeline(String name, boolean mask) {
        var shader = Identifier.fromNamespaceAndPath("cookieglib", "core/" + name);
        return RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/" + name))
            .withVertexShader(shader)
            .withFragmentShader(shader)
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withBindGroupLayout(mask ? BindGroupLayouts.SAMPLER0_SAMPLER1 : BindGroupLayouts.SAMPLER0)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
            .build();
    }

    static boolean strokeSupported() {
        return RenderSystem.getDevice().precompilePipeline(STROKE).isValid();
    }

    static boolean clipSupported() {
        return RenderSystem.getDevice().precompilePipeline(CLIP).isValid();
    }

    static void submit(GuiGraphicsExtractor graphics, TextureSetup texture, int width, int height,
                       AffineTransform transform, int alpha, AffineTransform uv, int rgb, float strokeLevel) {
        submit(graphics, texture, 0, 0, width, height, 0, 0, 1, 1, transform, alpha, uv, rgb, strokeLevel);
    }

    static void submit(GuiGraphicsExtractor graphics, TextureSetup texture,
                       float x0, float y0, float x1, float y1,
                       float u0, float v0, float u1, float v1,
                       AffineTransform transform, int alpha, AffineTransform uv, int rgb, float strokeLevel) {
        if (alpha <= 0 || !(x1 > x0 && y1 > y0)) return;
        Matrix3x2f pose = new Matrix3x2f(graphics.pose());
        if (transform != null) {
            SCRATCH.set((float) transform.getScaleX(), (float) transform.getShearY(),
                    (float) transform.getShearX(), (float) transform.getScaleY(),
                    (float) transform.getTranslateX(), (float) transform.getTranslateY());
            pose.mul(SCRATCH);
        }
        var clip = GuiRenderContext.scissor(graphics);
        var bounds = GuiRenderContext.bounds(pose, x0, y0, x1 - x0, y1 - y0, clip);
        if (bounds != null) {
            int color = (alpha << 24) | (rgb & 0xffffff);
            GuiRenderContext.state(graphics).addGuiElement(new SvgQuad(
                    pose, clip, bounds, texture, x0, y0, x1, y1, u0, v0, u1, v1, color, uv, strokeLevel));
        }
    }

    @Override
    public RenderPipeline pipeline() {
        if (strokeLevel >= 0) return STROKE;
        return uv == null ? RenderPipelines.GUI_TEXTURED : CLIP;
    }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        vertex(vertices, x0, y0, u0, v0, 0, 0);
        vertex(vertices, x0, y1, u0, v1, 0, 1);
        vertex(vertices, x1, y1, u1, v1, 1, 1);
        vertex(vertices, x1, y0, u1, v0, 1, 0);
    }

    private void vertex(VertexConsumer vertices, float x, float y, float u, float v, int mu, int mv) {
        if (strokeLevel >= 0) {
            vertices.addVertex(pose.m00() * x + pose.m10() * y + pose.m20(),
                    pose.m01() * x + pose.m11() * y + pose.m21(), strokeLevel);
        } else {
            vertices.addVertexWith2DPose(pose, x, y);
        }
        if (uv == null) {
            vertices.setUv(u, v).setColor(color);
        } else {
            float s = (float) (uv.getScaleX() * x + uv.getShearX() * y + uv.getTranslateX());
            float t = (float) (uv.getShearY() * x + uv.getScaleY() * y + uv.getTranslateY());
            vertices.setUv(s, t).setColor((color & 0xff000000) | (mu * 255 << 16) | (mv * 255 << 8));
        }
    }
}
