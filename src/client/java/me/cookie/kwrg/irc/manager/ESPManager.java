package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.irc.manager.slayer.SlayerESPManager;
import me.cookie.kwrg.module.modules.cheat.ESPModule;
import me.cookie.kwrg.module.modules.cheat.GlaciteAdventurerModule;
import me.cookie.kwrg.render.EntityOutlineRenderer;
import me.cookie.kwrg.render.WaypointRenderer;
import me.cookie.kwrg.render.WorldOverlayRender;
import me.cookie.kwrg.util.ServerPlayerList;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ARGB;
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

import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

public final class ESPManager {
    public enum Target { PLAYER, MONSTER, ANIMAL, NPC, OTHER, SLAYER, TREVOR }

    private enum TrevorRarity {
        TRACKABLE("Trackable", 0xFFFFFFFF),
        UNTRACKABLE("Untrackable", 0xFF55FF55),
        UNDETECTED("Undetected", 0xFF5555FF),
        ENDANGERED("Endangered", 0xFFAA00AA),
        ELUSIVE("Elusive", 0xFFFFAA00);

        private static final TrevorRarity[] RARITIES = values();
        private final Pattern pattern;
        private final int color;

        TrevorRarity(String name, int color) {
            this.pattern = Pattern.compile("\\b" + name + "\\b");
            this.color = color;
        }

        static TrevorRarity fromLabel(Entity label) {
            if (label == null || label.isRemoved()) return null;
            var text = label instanceof Display.TextDisplay display ? display.getText() : label.getCustomName();
            if (text == null) return null;
            String name = ChatFormatting.stripFormatting(text.getString());
            for (var rarity : RARITIES) {
                if (rarity.pattern.matcher(name).find()) return rarity;
            }
            return null;
        }
    }

    private ESPManager() {}

    public static void init() {
        WorldOverlayRender.BEFORE_GIZMOS.register(ESPManager::render);
        SlayerESPManager.init();
    }

    private static void render(WorldOverlayRender.Context context) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !context.camera().initialized) return;

        boolean manual = ESPModule.isEnabled();
        boolean adventurer = GlaciteAdventurerModule.isEnabled();
        if (!manual && !adventurer) return;
        boolean mineshaft = SkyblockLocation.inMineshaft(client);
        boolean automatic = mineshaft && adventurer;
        if (!manual && !automatic) return;

        float fillOpacity = ESPModule.entityOutlineOpacity() / 100.0f;

        var targets = automatic ? EnumSet.of(Target.MONSTER, Target.ANIMAL) : EnumSet.allOf(Target.class);
        if (!automatic) targets.removeIf(target -> !ESPModule.showsTarget(target));
        boolean showSlayer = targets.remove(Target.SLAYER);
        boolean showTrevor = targets.remove(Target.TREVOR) && "farming_1".equals(SkyblockLocation.island());
        List<SlayerESPManager.Highlight> slayers = showSlayer ? SlayerESPManager.highlights(client) : List.of();
        if (targets.isEmpty() && slayers.isEmpty() && !showTrevor) return;

        var outlines = new EntityOutlineRenderer();
        var trevorOutlines = showTrevor ? new EntityOutlineRenderer() : null;
        var tracer = showTrevor || !slayers.isEmpty() ? new WaypointRenderer(context, 0.0f) : null;
        int color = ESPModule.entityOutlineColor();
        if (!targets.isEmpty() || showTrevor) {
            for (var entity : client.level.entitiesForRendering()) {
                if (entity == client.player || entity.isRemoved()) continue;
                if (showTrevor && entity instanceof LivingEntity && entity.isAlive()) {
                    TrevorRarity rarity = TrevorRarity.fromLabel(client.level.getEntity(entity.getId() + 1));
                    if (rarity != null) {
                        if (fillOpacity > 0) {
                            AABB bounds = renderBounds(client, entity);
                            int tint = ARGB.multiplyAlpha(rarity.color, fillOpacity);
                            trevorOutlines.outline(bounds, tint);
                            tracer.tracer(bounds.getCenter(), tint);
                        }
                        continue;
                    }
                }
                if (!targets.contains(category(entity, mineshaft))) continue;
                if (showSlayer && SlayerESPManager.isEncounterEntity(client, entity)) continue;
                outlines.outline(renderBounds(client, entity), color);
            }
        }

        if (targets.contains(Target.OTHER)) outlineChests(client, outlines, color);
        for (var slayer : slayers) {
            AABB bounds = renderBounds(client, slayer.mob());
            outlines.outline(bounds, color);
            tracer.tracer(slayerTracer(client, slayer, bounds.getCenter()), color);
        }

        if (tracer != null) tracer.draw();
        outlines.draw(context, fillOpacity);

        if (trevorOutlines != null) trevorOutlines.draw(context, 1.0f);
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

    private static void outlineChests(Minecraft client, EntityOutlineRenderer outlines, int color) {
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
                    if (!shape.isEmpty()) outlines.outline(shape.bounds().move(pos), color);
                }
            }
        }
    }
}
