package me.cookie.kwrg.render;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import me.cookie.kwrg.render.vertex.OverlayVertexConsumer;
import me.cookie.kwrg.util.ServerPlayerList;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.phys.AABB;

import java.util.EnumSet;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/** Draws a frame-local batch of colored, depth-independent entity bounds. */
public final class EntityOutlineRenderer {
    public enum Target {
        PLAYER, MONSTER, ANIMAL, NPC, OTHER;

        static Target forEntity(Entity entity) {
            if (entity instanceof Player player) {
                var profile = player.getGameProfile();
                if (ServerPlayerList.isNpcUuid(profile.id())) return NPC;
                return ServerPlayerList.isRealPlayer(profile.id(), profile.name()) ? PLAYER : MONSTER;
            }
            if (entity instanceof Npc || entity instanceof Mannequin) return NPC;
            return switch (entity.getType().getCategory()) {
                case MONSTER -> MONSTER;
                case MISC -> OTHER;
                default -> ANIMAL;
            };
        }
    }

    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/entity_outline"))
            .withVertexShader(Identifier.fromNamespaceAndPath("kwrg", "core/world_lines"))
            .withFragmentShader("core/position_color")
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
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
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(Optional.empty())
            .withCull(false)
            .build();

    private final DrawableGizmoPrimitives outlines = new DrawableGizmoPrimitives();
    private final DrawableGizmoPrimitives faces = new DrawableGizmoPrimitives();

    public static void init(BooleanSupplier manualEsp, BooleanSupplier automaticEsp, IntSupplier color, IntSupplier opacity,
                            Predicate<Target> showsTarget) {
        WorldOverlayRender.BEFORE_GIZMOS.register(context -> render(context, manualEsp, automaticEsp, color, opacity, showsTarget));
    }

    private static void render(WorldOverlayRender.Context context, BooleanSupplier manualEsp, BooleanSupplier automaticEsp,
                               IntSupplier color, IntSupplier opacity, Predicate<Target> showsTarget) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !context.camera().initialized) return;

        boolean mineshaft = automaticEsp.getAsBoolean();
        if (!mineshaft && !manualEsp.getAsBoolean()) return;

        float outlineOpacity = opacity.getAsInt() / 100.0f;
        if (outlineOpacity <= 0.0f) return;

        var targets = mineshaft ? EnumSet.of(Target.MONSTER, Target.ANIMAL) : EnumSet.allOf(Target.class);
        targets.removeIf(showsTarget.negate());
        if (targets.isEmpty()) return;

        var renderer = new EntityOutlineRenderer();
        int outlineColor = color.getAsInt();
        var tickRate = client.level.tickRateManager();
        var deltaTracker = client.getDeltaTracker();
        for (var entity : client.level.entitiesForRendering()) {
            if (entity == client.player || entity.isRemoved()
                    || !targets.contains(Target.forEntity(entity))) continue;
            float partialTick = deltaTracker.getGameTimeDeltaPartialTick(!tickRate.isEntityFrozen(entity));
            renderer.outline(entity, partialTick, outlineColor);
        }
        if (targets.contains(Target.OTHER)) renderer.outlineChests(client, outlineColor);
        renderer.draw(context, outlineOpacity);
    }

    private void outlineChests(Minecraft client, int argb) {
        var level = client.level;
        var center = client.player.chunkPosition();
        var chunks = level.getChunkSource();
        int radius = client.options.getEffectiveRenderDistance();
        for (int x = center.x() - radius; x <= center.x() + radius; x++) {
            for (int z = center.z() - radius; z <= center.z() + radius; z++) {
                var chunk = chunks.getChunk(x, z, false);
                if (chunk == null) continue;
                for (var blockEntity : chunk.getBlockEntities().values()) {
                    var state = blockEntity.getBlockState();
                    if (blockEntity.isRemoved() || !(state.getBlock() instanceof AbstractChestBlock<?>)) continue;
                    var pos = blockEntity.getBlockPos();
                    var shape = state.getShape(level, pos);
                    if (!shape.isEmpty()) outline(shape.bounds().move(pos), argb);
                }
            }
        }
    }

    public void outline(Entity entity, float partialTick, int argb) {
        var offset = entity.getPosition(partialTick).subtract(entity.position());
        outline(entity.getBoundingBox().move(offset), argb);
    }

    private void outline(AABB bounds, int argb) {
        new CuboidGizmo(bounds, GizmoStyle.stroke(argb, 2.5f), false).emit(outlines, 1.0f);
        new CuboidGizmo(bounds, GizmoStyle.fill(ARGB.multiplyAlpha(argb, 0.25f)), false).emit(faces, 1.0f);
    }

    public void draw(WorldOverlayRender.Context context, float opacity) {
        var camera = context.camera();
        if (!camera.initialized) return;
        OverlayGizmos.submit(context, faces, OutlineRenderType.FILL, opacity);
        OverlayGizmos.submit(context, outlines, OutlineRenderType.TYPE, opacity);
    }

    private static final class OutlineRenderType {
        private static final RenderType TYPE = RenderType.create("kwrg_entity_outline",
                RenderSetup.builder(PIPELINE).createRenderSetup());
        private static final RenderType FILL = RenderType.create("kwrg_entity_outline_fill",
                RenderSetup.builder(FILL_PIPELINE).createRenderSetup());
    }
}
