package me.cookie.kwrg.irc.manager.slayer;

import me.cookie.kwrg.irc.manager.ESPManager.Target;
import me.cookie.kwrg.module.modules.cheat.ESPModule;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.DisplaySlot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SlayerESPManager {
    public record Highlight(Entity mob, Entity flyingBeacon, BlockPos placedBeacon) {}

    private record Session(ClientLevel level, LocalPlayer player, String server) {
        boolean matches(Minecraft client) {
            return level == client.level && player == client.player && server.equals(SkyblockLocation.server());
        }
    }

    private static Session session;
    private static SlayerBossTracker bosses = new SlayerBossTracker();
    private static EnderMan beaconBoss;
    private static VoidgloomBeacon beacon = new VoidgloomBeacon();

    private SlayerESPManager() {}

    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(SlayerESPManager::onTick);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            String text = SlayerNames.plain(message.getString());
            if (!text.startsWith("SLAYER ") && !text.equals("YOU COCOONED YOUR SLAYER BOSS")) return;
            Minecraft client = Minecraft.getInstance();
            if (updateSession(client)) {
                WolfSlayerManager.onGameMessage(client, text);
                bosses.message(client.player, text);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    private static void onTick(Minecraft client) {
        if (!updateSession(client)) return;
        WolfSlayerManager.onTick(client);
        bosses.update(client.level, client.player);
        EnderMan enderman = bosses.active() instanceof EnderMan mob ? mob : null;
        if (enderman != beaconBoss) {
            beacon = new VoidgloomBeacon();
            beaconBoss = enderman;
        }
        if (enderman != null) beacon.update(client.level, enderman, client.player.tickCount);
    }

    public static List<Highlight> highlights(Minecraft client) {
        if (!currentSession(client)) return List.of();
        var minibosses = bosses.minibosses();
        var highlights = new ArrayList<Highlight>(minibosses.size() + 1);
        Highlight boss = bossHighlight(client);
        if (boss != null) highlights.add(boss);
        for (LivingEntity miniboss : minibosses) {
            if (SlayerBossTracker.alive(client.level, miniboss)) highlights.add(new Highlight(miniboss, null, null));
        }
        return highlights;
    }

    private static Highlight bossHighlight(Minecraft client) {
        LivingEntity mob = bosses.active();
        if (mob != null && SlayerBossTracker.alive(client.level, mob)) {
            if (mob == beaconBoss) return new Highlight(mob, beacon.flying(), beacon.placed());
            return new Highlight(mob, null, null);
        }
        var wolf = WolfSlayerManager.target(client);
        return wolf == null ? null : new Highlight(wolf, null, null);
    }

    public static boolean isEncounterEntity(Minecraft client, Entity entity) {
        return entity instanceof LivingEntity && currentSession(client)
                && (bosses.contains(entity) || WolfSlayerManager.isEncounterWolf(entity));
    }

    public static void onServerBlockChange(ClientLevel level, BlockPos pos, BlockState state) {
        if (beaconBoss == null || session == null || session.level() != level) return;
        beacon.blockChanged(pos, state, session.player().tickCount);
    }

    private static boolean currentSession(Minecraft client) {
        return session != null && session.matches(client) && client.player.isAlive();
    }

    private static boolean updateSession(Minecraft client) {
        if (!ESPModule.isEnabled() || !ESPModule.showsTarget(Target.SLAYER) || client.level == null
                || client.player == null || !client.player.isAlive() || !inSkyBlock(client.level)) {
            if (session != null) reset();
            return false;
        }
        if (!currentSession(client)) {
            reset();
            session = new Session(client.level, client.player, SkyblockLocation.server());
        }
        return true;
    }

    private static boolean inSkyBlock(ClientLevel level) {
        if (!SkyblockLocation.island().isEmpty()) return true;
        var sidebar = level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        return sidebar != null && SlayerNames.plain(sidebar.getDisplayName().getString()).toUpperCase(Locale.ROOT).contains("SKYBLOCK");
    }

    private static void reset() {
        session = null;
        WolfSlayerManager.reset();
        bosses = new SlayerBossTracker();
        beaconBoss = null;
        beacon = new VoidgloomBeacon();
    }
}
