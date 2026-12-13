package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.module.modules.play.AutoLModule;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.EmojiUtil;
import me.cookie.kwrg.util.PlayerFinderChatState;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AutoLManager {

    public static final int DEFAULT_COOLDOWN_MS = 3000;
    private static final int MAX_COMMAND_LENGTH = 256;
    private static final String PARTY_CHAT_PREFIX = "pc ";

    private static final Pattern TEAMMATE_DEATH_PATTERN = Pattern.compile(
            "(?:^|[\\s\\]])([A-Za-z0-9_]{1,16})\\s+was killed by .+? and became a ghost\\.?",
            Pattern.CASE_INSENSITIVE);

    private static final Map<String, Long> LAST_FIRED = new ConcurrentHashMap<>();

    private static volatile String pendingText = null;
    private static volatile long lastSentAt = 0L;

    private AutoLManager() {}

    public static void onSystemChat(String message) {
        if (message == null || message.isEmpty()) return;
        Minecraft.getInstance().execute(() -> handleSystemChat(message));
    }

    public static void onTick(Minecraft client) {
        String text = pendingText;
        if (text == null) return;
        pendingText = null;

        if (client == null || client.player == null || client.player.connection == null) return;

        String command = PARTY_CHAT_PREFIX + text;
        if (command.length() > MAX_COMMAND_LENGTH) return;
        client.player.connection.sendCommand(command);
    }

    public static void sendTest() {
        AutoLModule.Settings settings = settings();
        String text = buildText(settings);
        if (text.isEmpty()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.player.connection == null) return;

        String command = PARTY_CHAT_PREFIX + text;
        if (command.length() > MAX_COMMAND_LENGTH) return;
        client.player.connection.sendCommand(command);
    }

    public static void reset() {
        pendingText = null;
        lastSentAt = 0L;
        LAST_FIRED.clear();
    }

    private static void handleSystemChat(String message) {
        AutoLModule.Settings settings = settings();
        if (settings == null || !settings.autoLEnabled) return;
        if (!PlayerFinderChatState.isInSmallCombatScene()) return;

        String clean = message.replaceAll("\u00a7[0-9a-fk-or]", "").trim();
        if (clean.isEmpty()) return;

        String text = buildText(settings);
        if (text.isEmpty()) return;

        String[] lines = clean.split("\\R");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            Matcher matcher = TEAMMATE_DEATH_PATTERN.matcher(line);
            if (!matcher.find()) continue;

            String name = matcher.group(1);
            if (isSelf(name)) continue;
            if (!isPartyMember(name)) continue;
            if (!accept(name, cooldownMs(settings))) continue;

            pendingText = text;
        }
    }

    private static boolean accept(String name, int cooldownMs) {
        long now = System.currentTimeMillis();
        if (lastSentAt > 0L && now - lastSentAt < cooldownMs) return false;

        String key = name.toLowerCase(Locale.ROOT);
        Long previous = LAST_FIRED.get(key);
        if (previous != null && now - previous < cooldownMs) return false;

        LAST_FIRED.put(key, now);
        lastSentAt = now;
        return true;
    }

    private static boolean isSelf(String name) {
        Minecraft client = Minecraft.getInstance();
        return client.getUser() != null && name.equalsIgnoreCase(client.getUser().getName());
    }

    private static boolean isPartyMember(String name) {
        List<String> players = PlayerFinderManager.getPartyMembers();
        if (players == null || players.isEmpty()) return true;
        for (String player : players) {
            if (player != null && player.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static String buildText(AutoLModule.Settings settings) {
        if (settings == null) return "";
        String raw = settings.autoLText;
        if (raw == null || raw.isBlank()) return "";
        return ColorUtil.convertLegacyCodes(EmojiUtil.replaceShortcodes(raw), false).trim();
    }

    private static int cooldownMs(AutoLModule.Settings settings) {
        if (settings == null) return DEFAULT_COOLDOWN_MS;
        return Math.clamp(settings.autoLCooldownMs, 500, 30000);
    }

    private static AutoLModule.Settings settings() {
        try {
            return AutoLModule.CONFIG.get();
        } catch (Throwable t) {
            return null;
        }
    }
}
