package me.cookie.kwrg.render;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class ESPMarkerRenderer {
    private static final int SEGMENTS = 40;
    private static final double[] RING_X = new double[SEGMENTS];
    private static final double[] RING_Z = new double[SEGMENTS];

    static {
        for (int i = 0; i < SEGMENTS; i++) {
            double angle = i * Math.TAU / SEGMENTS;
            RING_X[i] = Math.cos(angle);
            RING_Z[i] = Math.sin(angle);
        }
    }
    private static final double DISTANCE_LABEL_LIMIT = 32;
    private static final RenderType MARKER = RenderType.create("kwrg_esp_marker", RenderSetup.builder(
            RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/esp_marker"))
                    .withVertexShader("core/position_color")
                    .withFragmentShader("core/position_color")
                    .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withDepthStencilState(Optional.empty())
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withCull(false)
                    .build()).createRenderSetup());

    private final List<Ring> rings = new ArrayList<>();
    private final List<Beacon> beacons = new ArrayList<>();
    private final WorldOverlayRender.Context context;
    private final int color;

    public ESPMarkerRenderer(WorldOverlayRender.Context context, int color) {
        this.context = context;
        this.color = color;
    }

    public void ring(Vec3 feet, float radius) {
        rings.add(new Ring(feet.subtract(context.camera().pos).add(0, 0.025, 0), radius));
    }

    public void beacon(Vec3 anchor) {
        Vec3 relative = anchor.subtract(context.camera().pos);
        double distance = relative.length();
        float size = (float) Math.clamp(distance * 0.009, 0.13, 1.15);
        beacons.add(new Beacon(relative, size));
        if (distance > DISTANCE_LABEL_LIMIT) return;

        Component label = Component.literal(Math.round(distance) + " m");
        float scale = size * 0.13f;
        float x = -Minecraft.getInstance().font.width(label) / 2.0f;
        var rotation = context.camera().orientation;
        Vector3f offset = rotation.transform(new Vector3f(0, -size * 1.35f, 0));
        var poses = context.poseStack();
        poses.pushPose();
        try {
            poses.translate(relative.x + offset.x, relative.y + offset.y, relative.z + offset.z);
            poses.mulPose(rotation);
            poses.scale(scale, -scale, scale);
            context.submitNodeCollector().submitText(poses, x, 0, label.getVisualOrderText(), false,
                    Font.DisplayMode.SEE_THROUGH, WorldTextRenderer.FULL_BRIGHT, color, 0, 0);
        } finally {
            poses.popPose();
        }
    }

    public void draw() {
        if (rings.isEmpty() && beacons.isEmpty()) return;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), MARKER, (pose, vertices) -> {
            for (Ring ring : rings) emitRing(vertices, pose, ring);
            for (Beacon beacon : beacons) emitBeacon(vertices, pose, beacon);
        });
    }

    private void emitRing(VertexConsumer vertices, PoseStack.Pose pose, Ring ring) {
        float outer = ring.radius;
        float inner = outer - Math.clamp(outer * 0.17f, 0.045f, 0.13f);
        int innerColor = ARGB.multiplyAlpha(color, 0.55f);
        for (int i = 0; i < SEGMENTS; i++) {
            int next = (i + 1) % SEGMENTS;
            ringVertex(vertices, pose, ring.center, i, inner, innerColor);
            ringVertex(vertices, pose, ring.center, i, outer, color);
            ringVertex(vertices, pose, ring.center, next, outer, color);
            ringVertex(vertices, pose, ring.center, next, inner, innerColor);
        }
    }

    private static void ringVertex(VertexConsumer vertices, PoseStack.Pose pose, Vec3 center,
                                   int index, float radius, int color) {
        vertices.addVertex(pose, (float) (center.x + RING_X[index] * radius), (float) center.y,
                (float) (center.z + RING_Z[index] * radius)).setColor(color);
    }

    private void emitBeacon(VertexConsumer vertices, PoseStack.Pose pose, Beacon beacon) {
        float size = beacon.size;
        var rotation = context.camera().orientation;
        for (Vector3f corner : List.of(new Vector3f(0, size, 0), new Vector3f(size, 0, 0),
                new Vector3f(0, -size, 0), new Vector3f(-size, 0, 0))) {
            rotation.transform(corner);
            vertex(vertices, pose, beacon.center.add(corner.x, corner.y, corner.z), color);
        }
    }

    private static void vertex(VertexConsumer vertices, PoseStack.Pose pose, Vec3 point, int color) {
        vertices.addVertex(pose, (float) point.x(), (float) point.y(), (float) point.z()).setColor(color);
    }

    private record Ring(Vec3 center, float radius) {}
    private record Beacon(Vec3 center, float size) {}
}
