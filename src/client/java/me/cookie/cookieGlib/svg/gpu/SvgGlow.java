package me.cookie.cookieGlib.svg.gpu;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import me.cookie.cookieGlib.svg.render.SvgDashPath;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryStack;

import java.util.Optional;

/** 两次离屏绘制完成 feGaussianBlur，再按 feMerge 的顺序合成 SourceGraphic。 */
final class SvgGlow implements AutoCloseable {
    private static final RenderPipeline HORIZONTAL = pipeline(false);
    private static final RenderPipeline VERTICAL = pipeline(true);
    private static final RenderPipeline DASH = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/svg_dash"))
            .withVertexShader(Identifier.fromNamespaceAndPath("minecraft", "core/screenquad"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_dash"))
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SvgDash", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withCull(false)
            .build();
    private final SvgDashPath dash;
    private GpuBuffer endpoints;
    private GpuTexture stroke;
    private GpuTextureView strokeView;
    private float lastOffset = Float.NaN;
    private GpuTexture scratch, output;
    private GpuTextureView scratchView, outputView;
    private GpuBuffer kernel;

    private static RenderPipeline pipeline(boolean vertical) {
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("cookieglib", vertical ? "pipeline/svg_glow_y" : "pipeline/svg_glow_x"))
                .withVertexShader(Identifier.fromNamespaceAndPath("minecraft", "core/screenquad"))
                .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/svg_glow"))
                .withBindGroupLayout(vertical ? BindGroupLayouts.SAMPLER0_SAMPLER1 : BindGroupLayouts.SAMPLER0)
                .withBindGroupLayout(BindGroupLayout.builder().withUniform("SvgBlur", UniformType.UNIFORM_BUFFER).build())
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withCull(false);
        if (vertical) builder.withShaderDefine("VERTICAL");
        return builder.build();
    }

    static boolean supported() {
        return RenderSystem.getCompiledPipelineNullable(HORIZONTAL) != null
                && RenderSystem.getCompiledPipelineNullable(VERTICAL) != null;
    }

    static boolean dashSupported() {
        return RenderSystem.getCompiledPipelineNullable(DASH) != null;
    }

    SvgGlow(int width, int height, double sigma, SvgDashPath dash) {
        this.dash = dash;
        var device = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
        try (var stack = MemoryStack.stackPush()) {
            if (dash != null) {
                stroke = device.createTexture("SVG dash", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
                strokeView = device.createTextureView(stroke);
                endpoints = device.createBuffer(() -> "SVG dash segments", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                        SvgDashPath.BUFFER_SIZE);
            }
            scratch = device.createTexture("SVG blur", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            scratchView = device.createTextureView(scratch);
            output = device.createTexture("SVG glow", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            outputView = device.createTextureView(output);
            var params = stack.calloc(16);
            params.putFloat(0, (float) Math.ceil(3 * sigma));
            params.putFloat(4, (float) (.5 / (sigma * sigma)));
            kernel = device.createBuffer(() -> "SVG blur kernel", GpuBuffer.USAGE_UNIFORM, params);
        } catch (RuntimeException ex) {
            close();
            throw ex;
        }
    }

    GpuTextureView output() {
        return outputView;
    }

    void apply(GpuTextureView source, float offset) {
        if (dash != null && offset == lastOffset) return;
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        if (dash != null) {
            // 每帧仅更新裁剪后的端点，颜色纹理和模糊缓冲区保持不变。
            try (var stack = MemoryStack.stackPush()) {
                var params = stack.calloc(SvgDashPath.BUFFER_SIZE);
                dash.write(params, offset);
                encoder.writeToBuffer(endpoints.slice(), params);
            }
            try (var pass = encoder.createRenderPass(() -> "SVG dash", strokeView, Optional.empty())) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(DASH));
                pass.setUniform("Sampler0", source, sampler);
                pass.setUniform("SvgDash", endpoints);
                pass.draw(3, 1, 0, 0);
            }
            source = strokeView;
        }
        try (var pass = encoder.createRenderPass(() -> "SVG horizontal blur", scratchView, Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(HORIZONTAL));
            pass.setUniform("Sampler0", source, sampler);
            pass.setUniform("SvgBlur", kernel);
            pass.draw(3, 1, 0, 0);
        }
        try (var pass = encoder.createRenderPass(() -> "SVG vertical blur and merge", outputView, Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(VERTICAL));
            pass.setUniform("Sampler0", scratchView, sampler);
            pass.setUniform("Sampler1", source, sampler);
            pass.setUniform("SvgBlur", kernel);
            pass.draw(3, 1, 0, 0);
        }
        lastOffset = offset;
    }

    @Override
    public void close() {
        if (endpoints != null) endpoints.close();
        if (strokeView != null) strokeView.close();
        if (stroke != null) stroke.close();
        if (kernel != null) kernel.close();
        if (outputView != null) outputView.close();
        if (scratchView != null) scratchView.close();
        if (output != null) output.close();
        if (scratch != null) scratch.close();
    }
}
