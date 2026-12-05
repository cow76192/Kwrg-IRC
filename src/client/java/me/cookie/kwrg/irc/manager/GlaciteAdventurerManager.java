package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.module.modules.cheat.GlaciteAdventurerModule;
import me.cookie.kwrg.render.WaypointRenderer;
import me.cookie.kwrg.render.WorldOverlayRender;
import me.cookie.kwrg.util.RayUtil;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class GlaciteAdventurerManager {
    private static final String MINESHAFT_MODE = "mineshaft";
    private static final long ENTRY_DELAY = TimeUnit.SECONDS.toNanos(1);
    private static final long SCAN_INTERVAL = TimeUnit.MILLISECONDS.toNanos(250);
    private static final List<EquipmentSlot> ARMOR_SLOTS =
            List.of(EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.HEAD);
    private record Corpse(ArmorStand stand, int color) {}

    private static final Map<BlockPos, Corpse> WAYPOINTS = new HashMap<>();
    private static final Set<BlockPos> DISMISSED = new HashSet<>();

    private static ClientLevel level;
    private static String server = "";
    private static long nextScan;

    private GlaciteAdventurerManager() {}

    public static void init() {
        WorldOverlayRender.BEFORE_GIZMOS.register(GlaciteAdventurerManager::render);
    }

    public static boolean isActiveInMineshaft() {
        return GlaciteAdventurerModule.isEnabled() && MINESHAFT_MODE.equals(SkyblockLocation.island());
    }

    public static void onTick(Minecraft client) {
        if (client.level == null || client.player == null || !MINESHAFT_MODE.equals(SkyblockLocation.island())) {
            level = null;
            WAYPOINTS.clear();
            DISMISSED.clear();
            return;
        }

        long now = System.nanoTime();
        String currentServer = SkyblockLocation.server();
        if (level != client.level || !server.equals(currentServer)) {
            level = client.level;
            server = currentServer;
            nextScan = now + ENTRY_DELAY;
            WAYPOINTS.clear();
            DISMISSED.clear();
        }

        if (!GlaciteAdventurerModule.isEnabled() || now - nextScan < 0) return;
        nextScan = now + SCAN_INTERVAL;

        WAYPOINTS.clear();
        for (var entity : level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand stand) || stand.isRemoved() || DISMISSED.contains(stand.blockPosition())) continue;
            for (EquipmentSlot slot : ARMOR_SLOTS) {
                var armor = stand.getItemBySlot(slot);
                if (!armor.is(Items.LEATHER_CHESTPLATE) && !armor.is(Items.LEATHER_LEGGINGS)
                        && !armor.is(Items.LEATHER_BOOTS) && !armor.is(Items.LEATHER_HELMET)) continue;
                var dye = armor.get(DataComponents.DYED_COLOR);
                if (dye == null) continue;
                WAYPOINTS.put(stand.blockPosition(), new Corpse(stand, 0xFF000000 | dye.rgb()));
                break;
            }
        }
    }

    public static void onUse(Minecraft client) {
        var player = client.player;
        if (player == null || level != client.level || WAYPOINTS.isEmpty() || !isActiveInMineshaft()
                || !server.equals(SkyblockLocation.server())) return;

        var clicked = client.hitResult instanceof EntityHitResult hit ? hit.getEntity() : null;
        var start = player.getEyePosition();
        var end = start.add(player.getViewVector(1).scale(player.entityInteractionRange()));
        double nearest = RayUtil.blockDistance(level, player, start, end, ClipContext.Block.OUTLINE);
        BlockPos selected = null;
        for (var entry : WAYPOINTS.entrySet()) {
            var stand = entry.getValue().stand();
            if (stand.isRemoved() || (clicked != null && clicked != stand && !(clicked instanceof Interaction))) continue;

            // Marker stands have no hitbox, so use the block highlighted by their waypoint.
            var bounds = stand.isMarker() ? new AABB(entry.getKey()) : stand.getBoundingBox().inflate(stand.getPickRadius());
            double distance = RayUtil.boxDistance(bounds, start, end);
            if (distance < nearest) {
                nearest = distance;
                selected = entry.getKey();
            }
        }
        if (selected != null) {
            DISMISSED.add(selected);
            WAYPOINTS.remove(selected);
        }
    }

    private static void render(WorldOverlayRender.Context context) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null
                || !context.camera().initialized
                || WAYPOINTS.isEmpty() || level != client.level || !isActiveInMineshaft()
                || !server.equals(SkyblockLocation.server())) return;

        var renderer = new WaypointRenderer(context, 0.0f);
        WAYPOINTS.forEach((pos, corpse) -> {
            int color = corpse.color();
            Gizmos.cuboid(pos, GizmoStyle.strokeAndFill(color, 1.0f, 0x40000000 | (color & 0xFFFFFF)))
                    .setAlwaysOnTop();
            Gizmos.billboardTextOverBlock("Adventurer", pos, 0, color, 1.0f);
            renderer.waypoint(pos, color, false, true);
        });
        renderer.draw();
    }
}
