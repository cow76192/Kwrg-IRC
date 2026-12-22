package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.module.modules.functions.GlowColorModule;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class IrcGlowManager {

    private static final Set<String> ONLINE_IRC_PLAYERS = ConcurrentHashMap.newKeySet();

    /**
     * 读取持久化在 IrcConfig 中的开关状态
     */
    public static boolean isGlowEnabled() {
        return GlowColorModule.CONFIG.get().glowEnabled;
    }

    public static void setGlowEnabled(boolean enabled) {
        GlowColorModule.CONFIG.update(settings -> settings.glowEnabled = enabled);
    }

    public static void addPlayer(String username) {
        if (username != null && !username.isBlank()) {
            ONLINE_IRC_PLAYERS.add(username.toLowerCase(Locale.ROOT));
        }
    }

    public static void removePlayer(String username) {
        if (username != null && !username.isBlank()) {
            ONLINE_IRC_PLAYERS.remove(username.toLowerCase(Locale.ROOT));
        }
    }

    public static void setOnlinePlayers(Collection<String> players) {
        ONLINE_IRC_PLAYERS.clear();
        if (players != null) {
            players.forEach(IrcGlowManager::addPlayer);
        }
    }

    public static boolean isOnline(String username) {
        return username != null && ONLINE_IRC_PLAYERS.contains(username.toLowerCase(Locale.ROOT));
    }

    public static boolean isIrcPlayerGlowing(Player player) {
        if (!isGlowEnabled() || player == null) return false;

        Minecraft mc = Minecraft.getInstance();
        String name = player.getGameProfile().name();

        // 排除自己
        if (mc.getUser() != null && name.equalsIgnoreCase(mc.getUser().getName())) {
            return false;
        }

        return isOnline(name);
    }

    public static int getGlowColorRgb() {
        String colorStr = GlowColorModule.CONFIG.get().glowColor;
        java.awt.Color c = me.cookie.kwrg.util.ColorUtil.parseSingleColor(colorStr);
        return c != null ? (c.getRGB() & 0xFFFFFF) : 0x00FF88;
    }

    public static void clear() {
        ONLINE_IRC_PLAYERS.clear();
    }
}
