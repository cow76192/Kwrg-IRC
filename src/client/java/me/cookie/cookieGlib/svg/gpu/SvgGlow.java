package me.cookie.cookieGlib.svg.gpu;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryStack;

import java.util.Optional;

/** Two offscreen passes for feGaussianBlur followed by feMerge with SourceGraphic. */
final class SvgGlow implements AutoCloseable {
    private static final RenderPipeline HORIZONTAL = pipeline(false);
    private static final RenderPipeline VERTICAL = pipeline(true);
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
        var device = RenderSystem.getDevice();
        return device.precompilePipeline(HORIZONTAL).isValid() && device.precompilePipeline(VERTICAL).isValid();
    }

    SvgGlow(int width, int height, double sigma) {
        var device = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
        try (var stack = MemoryStack.stackPush()) {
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

    GpuTextureView apply(GpuTextureView source) {
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try (var pass = encoder.createRenderPass(() -> "SVG horizontal blur", scratchView, Optional.empty())) {
            pass.setPipeline(HORIZONTAL);
            pass.bindTexture("Sampler0", source, sampler);
            pass.setUniform("SvgBlur", kernel);
            pass.draw(3, 1, 0, 0);
        }
        try (var pass = encoder.createRenderPass(() -> "SVG vertical blur and merge", outputView, Optional.empty())) {
            pass.setPipeline(VERTICAL);
            pass.bindTexture("Sampler0", scratchView, sampler);
            pass.bindTexture("Sampler1", source, sampler);
            pass.setUniform("SvgBlur", kernel);
            pass.draw(3, 1, 0, 0);
        }
        return outputView;
    }

    @Override
    public void close() {
        if (kernel != null) kernel.close();
        if (outputView != null) outputView.close();
        if (scratchView != null) scratchView.close();
        if (output != null) output.close();
        if (scratch != null) scratch.close();
    }
}
