package me.cookie.kwrg.util.skyblock;

import me.cookie.kwrg.irc.manager.ChatWaypointManager;
import me.cookie.kwrg.util.ServerPackManager;
import net.minecraft.ChatFormatting;
import net.hypixel.modapi.HypixelModAPI;
import net.hypixel.modapi.packet.impl.clientbound.event.ClientboundLocationPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.PlayerTeam;

import java.util.Locale;

/** Server-authoritative island detection, using the same location mode as SkyHanni. */
public final class SkyblockLocation {
    private static String island = "";
    private static String server = "";
    private SkyblockLocation() {}

    public static String island() {
        var level = Minecraft.getInstance().level;
        if (level != null && (island.equals("dynamic") || island.equals("garden"))) {
            var objective = level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
            if (objective != null && objective.getDisplayName().getString().replaceAll("§.", "").strip().endsWith("GUEST")) {
                return island + "_guest";
            }
        }
        return island;
    }

    public static String server() {
        return server;
    }

    public static boolean inMineshaft(Minecraft client) {
        if ("mineshaft".equals(island)) return true;

        if (client.level == null) return false;

        var connection = client.getConnection();
        if (connection != null) {
            for (var info : connection.getOnlinePlayers()) {
                var name = info.getTabListDisplayName();
                if (name != null && isMineshaftLocation(name.getString())) return true;
            }
        }

        var scoreboard = client.level.getScoreboard();
        var sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null || !sidebar.getDisplayName().getString().toUpperCase(Locale.ROOT).contains("SKYBLOCK")) return false;
        for (var entry : scoreboard.listPlayerScores(sidebar)) {
            if (entry.isHidden()) continue;
            var line = PlayerTeam.formatNameForTeam(scoreboard.getPlayerTeam(entry.owner()), entry.ownerName());
            if (isMineshaftLocation(line.getString())) return true;
        }
        return false;
    }

    private static boolean isMineshaftLocation(String text) {
        String line = ChatFormatting.stripFormatting(text).strip().toLowerCase(Locale.ROOT);
        if (line.startsWith("area:")) line = line.substring("area:".length()).strip();
        else if (line.startsWith("⏣")) line = line.substring(1).strip();
        else return false;
        return line.equals("mineshaft") || line.equals("glacite mineshaft") || line.equals("glacite mineshafts");
    }

    public static void init() {
        var api = HypixelModAPI.getInstance();
        api.subscribeToEventPacket(ClientboundLocationPacket.class);
        api.createHandler(ClientboundLocationPacket.class, packet -> Minecraft.getInstance().execute(() -> {
            String previousServer = server;
            String previousIsland = island;
            String name = packet.getServerName();
            server = name == null ? "" : name;
            boolean skyblock = packet.getServerType().map(type -> type.name().equals("SKYBLOCK")).orElse(false);
            if (!skyblock && !previousIsland.isEmpty()) ServerPackManager.leave();
            island = skyblock ? packet.getMode().orElse("") : "";
            if (!server.equals(previousServer) || !island.equals(previousIsland)) {
                ChatWaypointManager.clear();
            }
        }));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> reset());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    public static void reset() {
        island = "";
        server = "";
    }
}
