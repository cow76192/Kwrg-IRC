package me.cookie.kwrg.render;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import me.cookie.kwrg.render.vertex.OverlayVertexConsumer;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** A frame-local line batch with vanilla clipping and a fog-free fragment shader. */
public class RouteLineRenderer {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/route_lines"))
            .withVertexShader(Identifier.fromNamespaceAndPath("kwrg", "core/world_lines"))
            .withFragmentShader("core/position_color")
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.GLOBALS)
            .withVertexBinding(0, OverlayVertexConsumer.LINE_FORMAT)
            .withPrimitiveTopology(PrimitiveTopology.LINES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
            .withCull(false)
            .build();

    private final DrawableGizmoPrimitives lines = new DrawableGizmoPrimitives();

    public void line(Vec3 start, Vec3 end, int color) {
        if (start.distanceToSqr(end) < 1.0E-12) return;
        lines.addLine(start, end, color, 3.0f);
    }

    public void draw(WorldOverlayRender.Context context) {
        var camera = context.camera();
        if (!camera.initialized) return;
        OverlayGizmos.submit(context, lines, RenderTypeHolder.LINES, 1.0f);
    }

    private static final class RenderTypeHolder {
        private static final RenderType LINES = RenderType.create("kwrg_route_lines",
                RenderSetup.builder(PIPELINE).createRenderSetup());
    }
}
