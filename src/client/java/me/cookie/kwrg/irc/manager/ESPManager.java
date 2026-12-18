package me.cookie.kwrg.irc.manager;

import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.vertex.PoseStack;
import me.cookie.kwrg.irc.manager.slayer.SlayerESPManager;
import me.cookie.kwrg.module.modules.cheat.ESPModule;
import me.cookie.kwrg.module.modules.cheat.ESPModule.Style;
import me.cookie.kwrg.module.modules.cheat.GlaciteAdventurerModule;
import me.cookie.kwrg.render.ESPMarkerRenderer;
import me.cookie.kwrg.render.ESPModelRenderer;
import me.cookie.kwrg.render.WaypointRenderer;
import me.cookie.kwrg.render.WorldOverlayRender;
import me.cookie.kwrg.util.ServerPlayerList;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class ESPManager {
    public enum Target { PLAYER, MONSTER, ANIMAL, NPC, OTHER, SLAYER, TREVOR }

    private static final Pattern TREVOR_RARITY = Pattern.compile(
            "\\b(?:Trackable|Untrackable|Undetected|Endangered|Elusive)\\b");

    private ESPManager() {}

    public static void init() {
        SlayerESPManager.init();
    }

    public static @Nullable Frame beginFrame(CameraRenderState camera, boolean shaderPackInUse) {
        Minecraft client = Minecraft.getInstance();
        var settings = ESPModule.CONFIG.get();
        if (client.level == null || client.player == null || !camera.initialized
                || settings.espEntityOutlineOpacity == 0) return null;

        boolean adventurer = GlaciteAdventurerModule.isEnabled();
        if (!settings.espEnabled && !adventurer) return null;
        boolean mineshaft = SkyblockLocation.inMineshaft(client);
        boolean automatic = mineshaft && adventurer;
        if (!settings.espEnabled && !automatic) return null;

        var targets = automatic ? EnumSet.of(Target.MONSTER, Target.ANIMAL) : EnumSet.allOf(Target.class);
        if (!automatic) targets.removeAll(settings.espHiddenTargets);
        boolean showSlayer = targets.remove(Target.SLAYER);
        boolean showTrevor = targets.remove(Target.TREVOR) && "farming_1".equals(SkyblockLocation.island());
        var slayers = showSlayer ? SlayerESPManager.highlights(client) : List.<SlayerESPManager.Highlight>of();

        var frame = new Frame(settings, shaderPackInUse);
        for (var entity : client.level.entitiesForRendering()) {
            if (entity == client.player || entity.isRemoved()) continue;
            if (showTrevor && entity instanceof LivingEntity && entity.isAlive()
                    && isTrevorLabel(client.level.getEntity(entity.getId() + 1))) {
                var bounds = renderBounds(client, entity);
                frame.put(entity, bounds);
                if (settings.espTracers) frame.tracers.add(bounds.getCenter());
                continue;
            }
            if (!targets.contains(category(entity, mineshaft))) continue;
            if (showSlayer && SlayerESPManager.isEncounterEntity(client, entity)) continue;
            frame.put(entity, renderBounds(client, entity));
        }

        if (targets.contains(Target.OTHER)) collectChests(client, frame);
        for (var slayer : slayers) {
            var bounds = renderBounds(client, slayer.mob());
            frame.put(slayer.mob(), bounds);
            if (settings.espTracers) frame.tracers.add(slayerTracer(client, slayer, bounds.getCenter()));
        }

        return frame.entities.isEmpty() && frame.chests.isEmpty() ? null : frame;
    }

    public static final class Frame {
        private final Map<Integer, Marker> entities = new LinkedHashMap<>();
        private final List<Vec3> chests = new ArrayList<>();
        private final List<Vec3> tracers = new ArrayList<>();
        private final Style style;
        private final int color;
        private final float ringSize;
        private final @Nullable ESPModelRenderer models;

        private Frame(ESPModule.Settings settings, boolean shaderPackInUse) {
            style = settings.espStyle;
            color = settings.argb();
            ringSize = settings.espRingSize;
            models = style.usesModel() && !shaderPackInUse && ESPModelRenderer.supportsModelPasses()
                    ? new ESPModelRenderer(style, color, settings.espHaloRadius, settings.espScanSpeed)
                    : null;
        }

        private void put(Entity entity, AABB bounds) {
            entities.put(entity.getId(), new Marker(bounds.getBottomCenter(),
                    (float) bounds.getYsize(), (float) Math.max(bounds.getXsize(), bounds.getZsize())));
        }

        public void captureEntity(int entityId, EntityRenderState state, double cameraRelativeY, Runnable submit) {
            if (models != null && entities.containsKey(entityId)) {
                models.capture(entityId, cameraRelativeY, state.boundingBoxHeight, submit);
            } else {
                submit.run();
            }
        }

        public void render(CameraRenderState camera, GraphicsResourceAllocator allocator, FeatureRenderDispatcher dispatcher) {
            if (models != null) models.draw(allocator, dispatcher);

            var overlays = new SubmitNodeStorage();
            var context = new WorldOverlayRender.Context(camera, new PoseStack(), overlays);
            var markers = new ESPMarkerRenderer(context, color);
            for (var entry : entities.entrySet()) {
                var marker = entry.getValue();
                if (style == Style.RING) {
                    markers.ring(marker.feet, Math.max(0.43f, marker.width * 0.78f) * ringSize);
                } else if (models == null || !models.hasModel(entry.getKey())) {
                    markers.beacon(marker.feet.add(0, marker.height + 0.32, 0));
                }
            }
            for (Vec3 chest : chests) markers.beacon(chest);
            markers.draw();

            if (!tracers.isEmpty()) {
                var waypoint = new WaypointRenderer(context, 0.0f);
                for (Vec3 destination : tracers) waypoint.tracer(destination, color);
                waypoint.draw();
            }
            if (!overlays.getSubmitsPerOrder().isEmpty()) dispatcher.renderAllFeatures(overlays);
        }

        private record Marker(Vec3 feet, float height, float width) {}
    }

    private static boolean isTrevorLabel(@Nullable Entity label) {
        if (label == null || label.isRemoved()) return false;
        var text = label instanceof Display.TextDisplay display ? display.getText() : label.getCustomName();
        return text != null && TREVOR_RARITY.matcher(ChatFormatting.stripFormatting(text.getString())).find();
    }

    static Target category(Entity entity, boolean mineshaft) {
        if (entity instanceof Player player) {
            var profile = player.getGameProfile();
            if (ServerPlayerList.isNpcUuid(profile.id())) return mineshaft ? Target.MONSTER : Target.NPC;
            return ServerPlayerList.isRealPlayer(profile.id(), profile.name()) ? Target.PLAYER : Target.MONSTER;
        }
        if (entity instanceof Mannequin) return mineshaft ? Target.MONSTER : Target.NPC;
        if (entity instanceof Npc) return Target.NPC;
        return switch (entity.getType().getCategory()) {
            case MONSTER -> Target.MONSTER;
            case MISC -> Target.OTHER;
            default -> Target.ANIMAL;
        };
    }

    private static AABB renderBounds(Minecraft client, Entity entity) {
        return entity.getBoundingBox().move(renderPosition(client, entity).subtract(entity.position()));
    }

    private static Vec3 renderPosition(Minecraft client, Entity entity) {
        boolean frozen = client.level.tickRateManager().isEntityFrozen(entity);
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(!frozen);
        return entity.getPosition(partialTick);
    }

    private static Vec3 slayerTracer(Minecraft client, SlayerESPManager.Highlight slayer, Vec3 mobCenter) {
        if (slayer.placedBeacon() != null) return Vec3.atCenterOf(slayer.placedBeacon());
        Entity flying = slayer.flyingBeacon();
        if (flying instanceof ArmorStand) return renderPosition(client, flying).add(0, 1, 0);
        if (flying instanceof Display.BlockDisplay) return renderPosition(client, flying).add(0.5, 0.5, 0.5);
        return flying == null ? mobCenter : renderBounds(client, flying).getCenter();
    }

    private static void collectChests(Minecraft client, Frame frame) {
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
                    frame.chests.add(Vec3.atCenterOf(blockEntity.getBlockPos()).add(0, 0.75, 0));
                }
            }
        }
    }
}
