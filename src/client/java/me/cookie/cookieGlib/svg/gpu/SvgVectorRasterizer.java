package me.cookie.cookieGlib.svg.gpu;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.cookie.cookieGlib.svg.render.SvgVectorPlan;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * 基于解析面积覆盖率（Green 定理水平梯形积分）的 GPU 矢量光栅化器。
 * 复用离屏浮点缓冲，在 GPU 上完成四通道覆盖率累积和预乘混合，避免 CPU 像素光栅化和整图上传。
 */
final class SvgVectorRasterizer implements AutoCloseable {
    private static final Vector4f ZERO = new Vector4f(0.0f, 0.0f, 0.0f, 0.0f);
    private static final long EDGE_STRIDE = (long) SvgVectorPlan.EDGE_FLOATS * Float.BYTES;
    private static final long COVER_STRIDE = (long) SvgVectorPlan.COVER_FLOATS * Float.BYTES;
    // 静态图烘焙完成后若连续多帧无新的 GPU 矢量光栅任务，自动释放中间离屏缓冲以回收显存。
    private static final long IDLE_RELEASE_FRAMES = 60L;

    private static final VertexFormat EDGE_FORMAT = VertexFormat.builder(1)
            .addAttribute("Edge", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Quad", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Meta", GpuFormat.RG32_FLOAT)
            .build();
    private static final VertexFormat COVER_FORMAT = VertexFormat.builder(1)
            .addAttribute("Bounds", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Clip", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Color", GpuFormat.RGBA32_FLOAT)
            .addAttribute("Meta", GpuFormat.RGBA32_FLOAT)
            .build();

    private static final RenderPipeline EDGE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/svg_vector_edge"))
            .withVertexShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_vector_edge"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_vector_edge"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SvgRaster", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.ADDITIVE),
                    GpuFormat.RGBA32_FLOAT, ColorTargetState.WRITE_ALL))
            .withVertexBinding(0, EDGE_FORMAT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withCull(false)
            .build();

    private static final RenderPipeline COVER = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/svg_vector_cover"))
            .withVertexShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_vector_cover"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_vector_cover"))
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SvgRaster", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA),
                    GpuFormat.RGBA16_FLOAT, ColorTargetState.WRITE_ALL))
            .withVertexBinding(0, COVER_FORMAT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withCull(false)
            .build();

    private static final RenderPipeline RESOLVE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/svg_vector_resolve"))
            .withVertexShader(Identifier.fromNamespaceAndPath("minecraft", "core/screenquad"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_vector_resolve"))
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withCull(false)
            .build();

    private GpuTexture coverage;
    private GpuTextureView coverageView;
    private GpuTexture gradients;
    private GpuTextureView gradientView;
    private GpuTexture premul;
    private GpuTextureView premulView;
    private GpuBuffer viewportUniform;
    private int scratchWidth;
    private int scratchHeight;
    private long lastUsedFrame = -1L;

    static boolean supported() {
        var device = RenderSystem.getDevice();
        return device.precompilePipeline(EDGE).isValid()
                && device.precompilePipeline(COVER).isValid()
                && device.precompilePipeline(RESOLVE).isValid();
    }

    boolean hasScratch() {
        return coverage != null || premul != null;
    }

    /** 长时间未再触发矢量烘焙时释放中间浮点缓冲，只保留已经烘焙完成的成品纹理。 */
    void trimIdle(long frameNumber) {
        if (hasScratch() && lastUsedFrame >= 0L && frameNumber - lastUsedFrame >= IDLE_RELEASE_FRAMES) {
            closeScratchTextures();
        }
    }

    /** 将矢量计划直接光栅化到目标 RGBA8_UNORM 纹理中（复用已有纹理可避免动画逐帧重建）。 */
    void rasterizeInto(SvgVectorPlan plan, GpuTexture target, GpuTextureView targetView, long frameNumber) {
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        if (plan.batches().isEmpty() || plan.edgeCount() == 0 || plan.shapeCount() == 0) {
            encoder.clearColorTexture(target, ZERO);
            return;
        }

        ensureScratch(plan.width(), plan.height());
        lastUsedFrame = frameNumber;
        GpuTextureView table = uploadGradients(encoder, plan.gradients());
        try (var stack = MemoryStack.stackPush()) {
            var params = stack.calloc(16);
            params.putFloat(0, scratchWidth);
            params.putFloat(4, scratchHeight);
            encoder.writeToBuffer(viewportUniform.slice(), params);
        }

        GpuBuffer edgeBuffer = uploadFloats("SVG vector edges", plan.edges(), plan.edgeCount() * SvgVectorPlan.EDGE_FLOATS);
        GpuBuffer coverBuffer = null;
        try {
            coverBuffer = uploadFloats("SVG vector covers", plan.covers(), plan.shapeCount() * SvgVectorPlan.COVER_FLOATS);
            var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            var batches = plan.batches();
            boolean clearedPremul = false;
            for (int i = 0; i < batches.size(); i++) {
                var batch = batches.get(i);
                if (batch.edgeCount() <= 0 || batch.shapeCount() <= 0) continue;

                try (var pass = encoder.createRenderPass(() -> "SVG vector coverage", coverageView, Optional.of(ZERO))) {
                    pass.setPipeline(EDGE);
                    pass.setUniform("SvgRaster", viewportUniform);
                    pass.setVertexBuffer(0, edgeBuffer.slice(batch.edgeStart() * EDGE_STRIDE,
                            batch.edgeCount() * EDGE_STRIDE));
                    pass.draw(6, batch.edgeCount(), 0, 0);
                }

                try (var pass = encoder.createRenderPass(() -> "SVG vector cover", premulView,
                        clearedPremul ? Optional.empty() : Optional.of(ZERO))) {
                    clearedPremul = true;
                    pass.setPipeline(COVER);
                    pass.bindTexture("Sampler0", coverageView, nearest);
                    pass.bindTexture("Sampler1", table, nearest);
                    pass.setUniform("SvgRaster", viewportUniform);
                    pass.setVertexBuffer(0, coverBuffer.slice(batch.shapeStart() * COVER_STRIDE,
                            batch.shapeCount() * COVER_STRIDE));
                    pass.draw(6, batch.shapeCount(), 0, 0);
                }
            }

            if (!clearedPremul) {
                encoder.clearColorTexture(target, ZERO);
                return;
            }
            try (var pass = encoder.createRenderPass(() -> "SVG vector resolve", targetView, Optional.empty())) {
                pass.setPipeline(RESOLVE);
                pass.bindTexture("Sampler0", premulView, nearest);
                pass.draw(3, 1, 0, 0);
            }
        } finally {
            if (coverBuffer != null) coverBuffer.close();
            edgeBuffer.close();
        }
    }

    private GpuTextureView uploadGradients(CommandEncoder encoder, float[] data) {
        // 纯色图不访问第二个采样器，复用已有绑定，省去分配和上传。
        if (data.length == 0) return coverageView;
        int width = SvgVectorPlan.GRADIENT_WIDTH;
        int height = data.length / (width * 4);
        if (gradients == null || gradients.getHeight(0) < height) {
            closeGradients();
            var device = RenderSystem.getDevice();
            gradients = device.createTexture("SVG gradients", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                    GpuFormat.RGBA32_FLOAT, width, height, 1, 1);
            gradientView = device.createTextureView(gradients);
        }
        ByteBuffer raw = MemoryUtil.memAlloc(data.length * Float.BYTES);
        try {
            raw.asFloatBuffer().put(data);
            encoder.writeToTexture(gradients, raw, 0, 0, 0, 0, width, height);
            return gradientView;
        } finally {
            MemoryUtil.memFree(raw);
        }
    }

    private void ensureScratch(int width, int height) {
        var device = RenderSystem.getDevice();
        if (viewportUniform == null) {
            viewportUniform = device.createBuffer(() -> "SVG vector viewport",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 16L);
        }
        if (coverage != null && scratchWidth >= width && scratchHeight >= height) return;
        int nextW = Math.max(scratchWidth, width);
        int nextH = Math.max(scratchHeight, height);
        closeScratchTextures();
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
        try {
            coverage = device.createTexture("SVG vector coverage", usage, GpuFormat.RGBA32_FLOAT, nextW, nextH, 1, 1);
            coverageView = device.createTextureView(coverage);
            premul = device.createTexture("SVG vector premul", usage, GpuFormat.RGBA16_FLOAT, nextW, nextH, 1, 1);
            premulView = device.createTextureView(premul);
            scratchWidth = nextW;
            scratchHeight = nextH;
        } catch (RuntimeException ex) {
            closeScratchTextures();
            throw ex;
        }
    }

    private static GpuBuffer uploadFloats(String label, float[] data, int floatCount) {
        ByteBuffer raw = MemoryUtil.memAlloc(floatCount * Float.BYTES);
        try {
            raw.asFloatBuffer().put(data, 0, floatCount);
            raw.position(0);
            raw.limit(floatCount * Float.BYTES);
            return RenderSystem.getDevice().createBuffer(() -> label, GpuBuffer.USAGE_VERTEX, raw);
        } finally {
            MemoryUtil.memFree(raw);
        }
    }

    private void closeGradients() {
        if (gradientView != null) { gradientView.close(); gradientView = null; }
        if (gradients != null) { gradients.close(); gradients = null; }
    }

    private void closeScratchTextures() {
        closeGradients();
        if (premulView != null) { premulView.close(); premulView = null; }
        if (premul != null) { premul.close(); premul = null; }
        if (coverageView != null) { coverageView.close(); coverageView = null; }
        if (coverage != null) { coverage.close(); coverage = null; }
        scratchWidth = 0;
        scratchHeight = 0;
        lastUsedFrame = -1L;
    }

    @Override
    public void close() {
        closeScratchTextures();
        if (viewportUniform != null) {
            viewportUniform.close();
            viewportUniform = null;
        }
    }
}
