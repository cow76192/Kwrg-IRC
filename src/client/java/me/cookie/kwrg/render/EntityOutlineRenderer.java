package me.cookie.kwrg.render;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import me.cookie.kwrg.render.vertex.OverlayVertexConsumer;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.AABB;

import java.util.Optional;

/** Draws a frame-local batch of colored, depth-independent entity bounds. */
public final class EntityOutlineRenderer {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/entity_outline"))
            .withVertexShader(Identifier.fromNamespaceAndPath("kwrg", "core/world_lines"))
            .withFragmentShader("core/position_color")
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.GLOBALS)
            .withVertexBinding(0, OverlayVertexConsumer.LINE_FORMAT)
            .withPrimitiveTopology(PrimitiveTopology.LINES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(Optional.empty())
            .withCull(false)
            .build();
    private static final RenderPipeline FILL_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/entity_outline_fill"))
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(Optional.empty())
            .withCull(false)
            .build();

    private final DrawableGizmoPrimitives outlines = new DrawableGizmoPrimitives();
    private final DrawableGizmoPrimitives faces = new DrawableGizmoPrimitives();

    public void outline(AABB bounds, int argb) {
        new CuboidGizmo(bounds, GizmoStyle.stroke(argb, 2.5f), false).emit(outlines, 1.0f);
        new CuboidGizmo(bounds, GizmoStyle.fill(ARGB.multiplyAlpha(argb, 0.25f)), false).emit(faces, 1.0f);
    }

    public void draw(WorldOverlayRender.Context context, float fillOpacity) {
        var camera = context.camera();
        if (!camera.initialized) return;
        if (fillOpacity > 0.0f) OverlayGizmos.submit(context, faces, OutlineRenderType.FILL, fillOpacity);
        OverlayGizmos.submit(context, outlines, OutlineRenderType.TYPE, 1.0f);
    }

    private static final class OutlineRenderType {
        private static final RenderType TYPE = RenderType.create("kwrg_entity_outline",
                RenderSetup.builder(PIPELINE).createRenderSetup());
        private static final RenderType FILL = RenderType.create("kwrg_entity_outline_fill",
                RenderSetup.builder(FILL_PIPELINE).createRenderSetup());
    }
}
