package me.cookie.kwrg.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceDescriptor;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.cookie.kwrg.module.modules.cheat.ESPModule.Style;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class ESPModelRenderer {
    private static final ThreadLocal<Capture> CAPTURE = new ThreadLocal<>();
    private static final long SCAN_START = System.nanoTime();
    private static final Vector4fc CLEAR_COLOR = new Vector4f(0, 0, 0, 0);
    private static final ColorTargetState COMPOSITE_BLEND = new ColorTargetState(
            Optional.of(BlendFunction.ENTITY_OUTLINE_BLIT), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_COLOR);
    private static final String GLOW_UNIFORM = "EspGlow";
    private static final BindGroupLayout GLOW_LAYOUT = BindGroupLayout.builder()
            .withUniform(GLOW_UNIFORM, UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout MASK_LAYOUT = BindGroupLayout.builder().withSampler("MaskSampler").build();
    private static final RenderPipeline MASK_CULL = modelPipeline(false, true);
    private static final RenderPipeline MASK_NO_CULL = modelPipeline(false, false);
    private static final RenderPipeline HOLOGRAM_CULL = modelPipeline(true, true);
    private static final RenderPipeline HOLOGRAM_NO_CULL = modelPipeline(true, false);
    private static final RenderPipeline GLOW_HORIZONTAL = screenPipeline("esp_glow_horizontal")
            .withFragmentShader(shader("esp_glow_horizontal"))
            .withBindGroupLayout(GLOW_LAYOUT)
            .build();
    private static final RenderPipeline GLOW_COMPOSITE = screenPipeline("esp_glow_composite")
            .withFragmentShader(shader("esp_glow_composite"))
            .withBindGroupLayout(GLOW_LAYOUT)
            .withBindGroupLayout(MASK_LAYOUT)
            .withColorTargetState(COMPOSITE_BLEND)
            .build();
    private static final RenderPipeline HOLOGRAM_COMPOSITE = screenPipeline("esp_hologram_composite")
            .withFragmentShader("core/blit_screen")
            .withColorTargetState(COMPOSITE_BLEND)
            .build();

    private final Style style;
    private final int color;
    private final int haloRadius;
    private final int scanPhase;
    private final SubmitNodeStorage submits = new SubmitNodeStorage();
    private final Map<Material, RenderType> materials = new HashMap<>();
    private final Set<Integer> modeled = new HashSet<>();
    private @Nullable RenderTarget surface;
    private final OutputTarget outputTarget = new OutputTarget("kwrg_esp_model", () -> Objects.requireNonNull(surface));

    public ESPModelRenderer(Style style, int color, int haloRadius, float scanSpeed) {
        this.style = style;
        this.color = color;
        this.haloRadius = haloRadius;
        double cycles = (System.nanoTime() - SCAN_START) * 0.000000001 * scanSpeed;
        this.scanPhase = (int) ((cycles - Math.floor(cycles)) * 10000);
    }

    public static boolean supportsModelPasses() {
        return "OpenGL".equalsIgnoreCase(RenderSystem.getDevice().getDeviceInfo().backendName());
    }

    public void capture(int entityId, double feetY, float height, Runnable submit) {
        Capture previous = CAPTURE.get();
        CAPTURE.set(new Capture(this, entityId, (float) feetY, Math.max(0.1f, height)));
        try {
            submit.run();
        } finally {
            if (previous == null) CAPTURE.remove();
            else CAPTURE.set(previous);
        }
    }

    public static <S> void captureModel(Model<? super S> model, S state, PoseStack poses, RenderType source,
                                        @Nullable TextureAtlasSprite sprite) {
        Capture capture = CAPTURE.get();
        if (capture != null) capture.renderer.queueModel(capture, model, state, poses, source, sprite);
    }

    private <S> void queueModel(Capture capture, Model<? super S> model, S state, PoseStack poses, RenderType source,
                                @Nullable TextureAtlasSprite sprite) {
        if (source.outline().isEmpty() && !source.isOutline()) return;
        var binding = source.state.textures.get("Sampler0");
        if (binding == null || source.primitiveTopology() != PrimitiveTopology.QUADS) return;

        var material = new Material(binding.location(), source.pipeline().isCull());
        var type = materials.computeIfAbsent(material, this::createRenderType);
        if (style == Style.GLOW) {
            submits.order(0).outline.submit(new ModelFeatureRenderer.Submit<>(type, poses.last().copy(), model, state,
                    WorldTextRenderer.FULL_BRIGHT, 0, -1, sprite, null));
        } else {
            submits.submitCustomGeometry(poses, type, (pose, buffer) -> {
                var modelPose = new PoseStack();
                modelPose.last().set(pose);
                VertexConsumer surfaceVertices = new ScanVertices(buffer, capture.feetY, capture.height, scanPhase);
                if (sprite != null) surfaceVertices = sprite.wrap(surfaceVertices);
                model.setupAnim(state);
                model.renderToBuffer(modelPose, surfaceVertices, WorldTextRenderer.FULL_BRIGHT, 0, color);
            });
        }
        modeled.add(capture.entityId);
    }

    public boolean hasModel(int entityId) {
        return modeled.contains(entityId);
    }

    public void draw(GraphicsResourceAllocator allocator, FeatureRenderDispatcher dispatcher) {
        if (modeled.isEmpty()) return;
        // RenderType's global texture overrides take precedence over its OutputTarget.
        if (RenderSystem.outputColorTextureOverride != null || RenderSystem.outputDepthTextureOverride != null) {
            modeled.clear();
            return;
        }

        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        var descriptor = new EspTarget(main.width, main.height, true);
        surface = allocator.acquire(descriptor);
        try {
            if (style == Style.GLOW) {
                try (var frame = dispatcher.prepareFrame(submits)) {
                    frame.executeOutline();
                }
                drawGlow(allocator, surface, main);
            } else {
                dispatcher.renderAllFeatures(submits);
                drawFullscreen(RenderSystem.getDevice().createCommandEncoder(), HOLOGRAM_COMPOSITE,
                        surface, main, null, null);
            }
        } finally {
            allocator.release(descriptor, surface);
            surface = null;
        }
    }

    private void drawGlow(GraphicsResourceAllocator allocator, RenderTarget mask, RenderTarget main) {
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        GpuBufferSlice uniform;
        try (var stack = MemoryStack.stackPush()) {
            var data = stack.malloc(32)
                    .putFloat(ARGB.redFloat(color)).putFloat(ARGB.greenFloat(color))
                    .putFloat(ARGB.blueFloat(color)).putFloat(ARGB.alphaFloat(color))
                    .putInt(haloRadius).putInt(0).putInt(0).putInt(0).flip();
            uniform = encoder.transientMemory().uploadGpu(data, device.getDeviceInfo().limits().minUniformOffsetAlignment(),
                    GpuBuffer.USAGE_UNIFORM);
        }

        var descriptor = new EspTarget(main.width, main.height, false);
        var horizontal = allocator.acquire(descriptor);
        try {
            drawFullscreen(encoder, GLOW_HORIZONTAL, mask, horizontal, uniform, null);
            drawFullscreen(encoder, GLOW_COMPOSITE, horizontal, main, uniform, mask);
        } finally {
            allocator.release(descriptor, horizontal);
        }
    }

    private static void drawFullscreen(CommandEncoder encoder, RenderPipeline pipeline, RenderTarget input,
                                       RenderTarget destination, @Nullable GpuBufferSlice uniform, @Nullable RenderTarget mask) {
        try (var pass = encoder.createRenderPass(() -> "KWRG entity ESP", destination.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(pipeline);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            pass.bindTexture("InSampler", input.getColorTextureView(), sampler);
            if (uniform != null) pass.setUniform(GLOW_UNIFORM, uniform);
            if (mask != null) pass.bindTexture("MaskSampler", mask.getColorTextureView(), sampler);
            pass.draw(3, 1, 0, 0);
        }
    }

    private RenderType createRenderType(Material material) {
        RenderPipeline pipeline = style == Style.GLOW
                ? (material.cull ? MASK_CULL : MASK_NO_CULL)
                : (material.cull ? HOLOGRAM_CULL : HOLOGRAM_NO_CULL);
        return RenderType.create("kwrg_esp_model", RenderSetup.builder(pipeline)
                .withTexture("Sampler0", material.texture)
                .setOutputTarget(outputTarget)
                .createRenderSetup());
    }

    private static RenderPipeline modelPipeline(boolean hologram, boolean cull) {
        String name = hologram ? "esp_hologram" : "esp_mask";
        Identifier shader = hologram ? shader(name) : Identifier.withDefaultNamespace("core/rendertype_outline");
        return RenderPipeline.builder()
                .withLocation(pipelineId(name + (cull ? "_cull" : "")))
                .withVertexShader(shader)
                .withFragmentShader(shader)
                .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withVertexBinding(0, hologram ? DefaultVertexFormat.ENTITY : DefaultVertexFormat.POSITION_TEX_COLOR)
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
                .withCull(cull)
                .build();
    }

    private static RenderPipeline.Builder screenPipeline(String name) {
        return RenderPipeline.builder()
                .withLocation(pipelineId(name))
                .withVertexShader("core/screenquad")
                .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withDepthStencilState(Optional.empty())
                .withCull(false);
    }

    private static Identifier shader(String name) {
        return Identifier.fromNamespaceAndPath("kwrg", "core/" + name);
    }

    private static Identifier pipelineId(String name) {
        return Identifier.fromNamespaceAndPath("kwrg", "pipeline/" + name);
    }

    private record Material(Identifier texture, boolean cull) {}
    private record Capture(ESPModelRenderer renderer, int entityId, float feetY, float height) {}

    // The allocator can recycle these surfaces across ESP frames without sharing any vanilla target.
    private record EspTarget(int width, int height, boolean depth) implements ResourceDescriptor<RenderTarget> {
        @Override
        public RenderTarget allocate() {
            return new TextureTarget("KWRG ESP", width, height, depth, GpuFormat.RGBA8_UNORM);
        }

        @Override
        public void prepare(RenderTarget target) {
            if (depth) {
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        target.getColorTexture(), CLEAR_COLOR, target.getDepthTexture(), 0.0);
            }
        }

        @Override
        public void free(RenderTarget target) {
            target.destroyBuffers();
        }

        @Override
        public boolean canUsePhysicalResource(ResourceDescriptor<?> other) {
            return equals(other);
        }
    }

    // The material shader reads UV2 as a signed, entity-relative height and a frame phase.
    private static final class ScanVertices implements VertexConsumer {
        private final VertexConsumer buffer;
        private final float feetY;
        private final float height;
        private final int phase;
        private int relativeHeight;

        private ScanVertices(VertexConsumer buffer, float feetY, float height, int phase) {
            this.buffer = buffer;
            this.feetY = feetY;
            this.height = height;
            this.phase = phase;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            relativeHeight = Math.round(Math.clamp((y - feetY) / height, -1.5f, 2.5f) * 10000);
            buffer.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            buffer.setColor(red, green, blue, alpha);
            return this;
        }

        @Override
        public VertexConsumer setColor(int argb) {
            buffer.setColor(argb);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            buffer.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            buffer.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            buffer.setUv2(relativeHeight, phase);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            buffer.setNormal(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            return this;
        }
    }
}
