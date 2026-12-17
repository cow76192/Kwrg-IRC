package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.module.modules.play.BroadcastModule;
import me.cookie.kwrg.util.ChatButton;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.EmojiUtil;
import me.cookie.kwrg.util.skyblock.HypixelText;
import me.cookie.kwrg.util.skyblock.ScoreboardLines;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import me.cookie.kwrg.util.skyblock.TabLines;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BroadcastManager {

    private static final String AREA_MINESHAFT = "mineshaft";
    private static final String AREA_VOLCANO = "volcano";
    private static final String ISLAND_MINESHAFT = "mineshaft";
    private static final String ISLAND_CRIMSON = "crimson_isle";
    private static final String CATACLYSMIC = "CATACLYSMIC";

    private static final int BUTTON_COLOR = 0xFF9FB6CC;
    private static final long REFRESH_INTERVAL_MS = 1000L;
    private static final long ACTIVE_TTL_MS = 15L * 60L * 1000L;
    private static final long INVITE_COOLDOWN_MS = 3000L;
    private static final long JOIN_COOLDOWN_MS = 5000L;
    private static final int MINESHAFT_WAIT_TICKS = 100;
    private static final long ANNOUNCE_RETRY_MS = 5000L;

    private static final Pattern HEADER = Pattern.compile("\\[(?:MINESHAFT|VOLCANO)\\]\\s+(.+?)\\s+@\\s+(\\S+)");
    private static final Pattern CLOSED = Pattern.compile("\\[(?:MINESHAFT|VOLCANO)\\]\\s+closed\\s+@\\s+(\\S+)");
    private static final Pattern JOIN_REQUEST = Pattern.compile("\\[JOIN\\]\\s+(\\S+)");
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern VOLCANO_STAGE = Pattern.compile("Volcano:\\s*(.+)");
    private static final Pattern COUNTDOWN = Pattern.compile("(?:for\\s+)?\\d+[smh](?:\\s+\\d+[smh])*");

    private static final String[] AREAS = {AREA_MINESHAFT, AREA_VOLCANO};

    private record Shaft(String id, String display, String color) {}

    private static final List<Shaft> SHAFTS = List.of(
            new Shaft("TOPA_1", "Topaz 1", "\u00a7e"),
            new Shaft("TOPA_2", "Topaz 2", "\u00a7e"),
            new Shaft("SAPP_1", "Sapphire 1", "\u00a79"),
            new Shaft("SAPP_2", "Sapphire 2", "\u00a79"),
            new Shaft("AMET_1", "Amethyst 1", "\u00a75"),
            new Shaft("AMET_2", "Amethyst 2", "\u00a75"),
            new Shaft("AMBE_1", "Amber 1", "\u00a76"),
            new Shaft("AMBE_2", "Amber 2", "\u00a76"),
            new Shaft("JADE_1", "Jade 1", "\u00a7a"),
            new Shaft("JADE_2", "Jade 2", "\u00a7a"),
            new Shaft("TITA_1", "Titanium", "\u00a77"),
            new Shaft("UMBE_1", "Umber", "\u00a76"),
            new Shaft("TUNG_1", "Tungsten", "\u00a78"),
            new Shaft("FAIR_1", "Vanguard", "\u00a7f"),
            new Shaft("RUBY_1", "Ruby 1", "\u00a7c"),
            new Shaft("RUBY_2", "Ruby 2", "\u00a7c"),
            new Shaft("RUBY_C", "Ruby Crystal", "\u00a7c"),
            new Shaft("ONYX_1", "Onyx 1", "\u00a78"),
            new Shaft("ONYX_2", "Onyx 2", "\u00a78"),
            new Shaft("ONYX_C", "Onyx Crystal", "\u00a78"),
            new Shaft("AQUA_1", "Aquamarine 1", "\u00a71"),
            new Shaft("AQUA_2", "Aquamarine 2", "\u00a71"),
            new Shaft("AQUA_C", "Aquamarine Crystal", "\u00a71"),
            new Shaft("CITR_1", "Citrine 1", "\u00a7e"),
            new Shaft("CITR_2", "Citrine 2", "\u00a7e"),
            new Shaft("CITR_C", "Citrine Crystal", "\u00a7e"),
            new Shaft("PERI_1", "Peridot 1", "\u00a72"),
            new Shaft("PERI_2", "Peridot 2", "\u00a72"),
            new Shaft("PERI_C", "Peridot Crystal", "\u00a72"),
            new Shaft("JASP_1", "Jasper", "\u00a7d"),
            new Shaft("JASP_C", "Jasper Crystal", "\u00a7d"),
            new Shaft("OPAL_1", "Opal", "\u00a7f"),
            new Shaft("OPAL_C", "Opal Crystal", "\u00a7f"),
            new Shaft("LITT_L", "Littlefoot's Den", "\u00a7b")
    );

    private static final Map<String, Long> ACTIVE = new LinkedHashMap<>();
    private static final Map<String, String> ANNOUNCED = new LinkedHashMap<>();
    private static final Map<String, Long> ANNOUNCE_RETRY_AT = new LinkedHashMap<>();

    private static String lastIsland = "";
    private static String lastServer = "";
    private static long nextRefresh;
    private static long lastInviteAt;
    private static long lastJoinReplyAt;
    private static int mineshaftWaitTicks;

    private BroadcastManager() {
    }

    public static void init() {
        reset();
    }

    public static void onTick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            reset();
            return;
        }

        long now = System.currentTimeMillis();
        if (now >= nextRefresh) {
            nextRefresh = now + REFRESH_INTERVAL_MS;
            ScoreboardLines.refresh();
            TabLines.refresh();
        }

        String island = SkyblockLocation.island();
        String server = SkyblockLocation.server();
        boolean changed = !island.equals(lastIsland) || !server.equals(lastServer);

        if (changed) {
            closeAllAreas();
            mineshaftWaitTicks = 0;
            ScoreboardLines.clear();
            TabLines.clear();
            ScoreboardLines.refresh();
            TabLines.refresh();
            nextRefresh = now + REFRESH_INTERVAL_MS;
            lastIsland = island;
            lastServer = server;
        }

        for (String area : AREAS) {
            if (!areaIsland(area).equals(island)) continue;
            announceArea(area, server);
        }

        expire(now);
    }

    private static String areaIsland(String area) {
        return switch (area) {
            case AREA_MINESHAFT -> ISLAND_MINESHAFT;
            case AREA_VOLCANO -> ISLAND_CRIMSON;
            default -> "";
        };
    }

    private static boolean areaEnabled(String area) {
        BroadcastModule.Settings config = BroadcastModule.CONFIG.get();
        return switch (area) {
            case AREA_MINESHAFT -> config.broadcastMineshaft;
            case AREA_VOLCANO -> config.broadcastVolcano;
            default -> false;
        };
    }

    private static String areaPayload(String area, String server) {
        return switch (area) {
            case AREA_MINESHAFT -> mineshaftPayload(server);
            case AREA_VOLCANO -> volcanoPayload(server);
            default -> null;
        };
    }

    private static void announceArea(String area, String server) {
        boolean active = BroadcastModule.CONFIG.get().broadcastEnabled && areaEnabled(area);
        String body = active ? areaPayload(area, server) : null;

        if (body == null) {
            ANNOUNCE_RETRY_AT.remove(area);
            String previous = ANNOUNCED.remove(area);
            if (previous != null && !previous.isEmpty()) {
                send(closedLine(area, previous));
            }
            return;
        }
        if (server.isEmpty()) return;
        if (server.equals(ANNOUNCED.get(area))) return;

        long now = System.currentTimeMillis();
        Long retryAt = ANNOUNCE_RETRY_AT.get(area);
        if (retryAt != null && now < retryAt) return;

        if (send(body)) {
            ANNOUNCED.put(area, server);
            ANNOUNCE_RETRY_AT.remove(area);
        } else {
            ANNOUNCE_RETRY_AT.put(area, now + ANNOUNCE_RETRY_MS);
        }
    }

    private static void closeAllAreas() {
        for (String area : AREAS) {
            String server = ANNOUNCED.remove(area);
            if (server != null && !server.isEmpty()) {
                send(closedLine(area, server));
            }
        }
    }

    private static String mineshaftPayload(String server) {
        String shaft = shaftName();
        if (shaft == null) {
            if (mineshaftWaitTicks++ < MINESHAFT_WAIT_TICKS) return null;
        }
        String corpses = corpseSummary();
        String title = shaft == null ? "UNKNOWN" : shaft.toUpperCase(Locale.ROOT);
        return renderPayload(AREA_MINESHAFT, title, shaftColor(shaft), server, corpses);
    }

    private static String volcanoPayload(String server) {
        String stage = volcanoStage();
        if (stage == null) return null;
        String normalized = stage.toUpperCase(Locale.ROOT);
        if (!normalized.contains(CATACLYSMIC)) return null;
        return renderPayload(AREA_VOLCANO, normalized.trim(), "\u00a7c", server, volcanoTimerDetail());
    }

    private static String renderPayload(String kind, String title, String color, String server, String detail) {
        StringBuilder sb = new StringBuilder();
        sb.append(color).append("\u00a7l[").append(kind.toUpperCase(Locale.ROOT)).append("]\u00a7r ");
        sb.append(color).append("\u00a7l").append(title);
        sb.append("\u00a7r \u00a78@ \u00a7a").append(server);
        if (detail != null && !detail.isEmpty()) {
            sb.append(" \u00a78| \u00a7f").append(detail);
        }
        return sb.toString();
    }

    private static String closedLine(String kind, String server) {
        return "\u00a77[" + kind.toUpperCase(Locale.ROOT) + "] closed \u00a78@ \u00a77" + server;
    }

    private static String shaftName() {
        List<String> raw = new ArrayList<>(ScoreboardLines.raw());
        raw.addAll(TabLines.all());
        for (Shaft shaft : SHAFTS) {
            if (containsLine(raw, shaft.id())) return shaft.display();
        }
        List<String> plain = new ArrayList<>(ScoreboardLines.plain());
        plain.addAll(TabLines.all());
        for (Shaft shaft : SHAFTS) {
            if (containsLine(plain, shaft.display())) return shaft.display();
        }
        return null;
    }

    private static String shaftColor(String shaft) {
        if (shaft == null) return "\u00a78";
        for (Shaft entry : SHAFTS) {
            if (entry.display().equalsIgnoreCase(shaft)) return entry.color();
        }
        return "\u00a7f";
    }

    private static String corpseSummary() {
        int lapis = 0;
        int tungsten = 0;
        int umber = 0;
        for (String line : TabLines.all()) {
            if (line.contains("Lapis:")) lapis++;
            else if (line.contains("Tungsten:")) tungsten++;
            else if (line.contains("Umber:")) umber++;
        }
        StringBuilder sb = new StringBuilder();
        if (lapis > 0) sb.append("Lapis\u00d7").append(lapis);
        if (tungsten > 0) sb.append(sb.isEmpty() ? "" : " ").append("Tungsten\u00d7").append(tungsten);
        if (umber > 0) sb.append(sb.isEmpty() ? "" : " ").append("Umber\u00d7").append(umber);
        return sb.toString();
    }

    private static String volcanoStage() {
        return matchGroup(VOLCANO_STAGE, TabLines.all());
    }

    private static String volcanoTimer() {
        for (String line : TabLines.all()) {
            if (!isEruptionLine(line)) continue;
            Matcher matcher = COUNTDOWN.matcher(line);
            if (matcher.find()) return matcher.group();
        }
        for (String line : ScoreboardLines.plain()) {
            if (!isEruptionLine(line)) continue;
            Matcher matcher = COUNTDOWN.matcher(line);
            if (matcher.find()) return matcher.group();
        }
        return null;
    }

    private static String volcanoTimerDetail() {
        String timer = volcanoTimer();
        return timer == null ? "" : "\u23f3" + timer.trim();
    }

    private static boolean isEruptionLine(String line) {
        if (line == null) return false;
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("ashfall") || lower.contains("hellstorm")) return false;
        return lower.contains("volcano") || lower.contains("erupt");
    }

    private static String matchGroup(Pattern pattern, List<String> lines) {
        for (String line : lines) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) return matcher.group(1);
        }
        return null;
    }

    private static boolean containsLine(List<String> lines, String needle) {
        for (String line : lines) {
            if (line != null && line.contains(needle)) return true;
        }
        return false;
    }

    private static boolean send(String body) {
        return IrcClient.sendMessageToPublic(EmojiUtil.replaceShortcodes(body));
    }

    private static String plain(String body) {
        return HypixelText.strip(body);
    }

    private static String selfName() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getUser() == null ? "" : mc.getUser().getName();
    }

    private static void expire(long now) {
        ACTIVE.entrySet().removeIf(entry -> now - entry.getValue() > ACTIVE_TTL_MS);
    }

    public static void reset() {
        ACTIVE.clear();
        ANNOUNCED.clear();
        ANNOUNCE_RETRY_AT.clear();
        lastIsland = "";
        lastServer = "";
        nextRefresh = 0L;
        mineshaftWaitTicks = 0;
        ScoreboardLines.clear();
        TabLines.clear();
    }

    public static void onIncomingChat(String body, String sender) {
        if (body == null || sender == null || sender.isEmpty()) return;
        if (sender.equalsIgnoreCase(selfName())) return;
        String text = plain(body);
        if (CLOSED.matcher(text).find()) {
            ACTIVE.remove(sender.toLowerCase(Locale.ROOT));
            return;
        }
        if (HEADER.matcher(text).find()) {
            ACTIVE.put(sender.toLowerCase(Locale.ROOT), System.currentTimeMillis());
        }
    }

    public static void appendButton(List<ChatNotifier.AnimatedSegment> segments, String body, String username) {
        if (body == null || username == null) return;
        if (username.equalsIgnoreCase(selfName())) return;
        if (!SAFE_NAME.matcher(username).matches()) return;
        String text = plain(body);
        if (CLOSED.matcher(text).find()) return;
        if (!HEADER.matcher(text).find()) return;

        String command = "/irc broadcast join " + username;
        Style style = ChatButton.style(BUTTON_COLOR, command, "\u00a7a\u70b9\u51fb\u8bf7\u6c42\u52a0\u5165 \u00a7f" + username + " \u00a7a\u7684\u5927\u5385");
        segments.add(new ChatNotifier.AnimatedSegment(" \u00a78[", "", true));
        segments.add(new ChatNotifier.AnimatedSegment("JOIN", "", true, style));
        segments.add(new ChatNotifier.AnimatedSegment("\u00a78]", "", true));
    }

    public static int join(String target) {
        if (target == null || target.isBlank()) {
            ChatNotifier.send("\u00a7c[IRC] \u7f3a\u5c11\u76ee\u6807\u73a9\u5bb6", NotificationType.ERR);
            return 0;
        }
        if (!SAFE_NAME.matcher(target).matches()) {
            ChatNotifier.send("\u00a7c[IRC] \u76ee\u6807\u73a9\u5bb6\u540d\u975e\u6cd5", NotificationType.ERR);
            return 0;
        }
        long now = System.currentTimeMillis();
        if (now - lastInviteAt < INVITE_COOLDOWN_MS) {
            ChatNotifier.send("\u00a7e[IRC] \u8bf7\u7a0d\u540e\u518d\u8bd5", NotificationType.WARN);
            return 0;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getUser() == null) {
            ChatNotifier.send("\u00a7c[IRC] \u5f53\u524d\u4e0d\u5728\u4e16\u754c\u4e2d", NotificationType.ERR);
            return 0;
        }
        if (!ACTIVE.containsKey(target.toLowerCase(Locale.ROOT))) {
            ChatNotifier.send("\u00a7e[IRC] \u5e7f\u64ad\u8005\u5df2\u79bb\u5f00\u6b64\u5927\u5385", NotificationType.WARN);
            return 0;
        }
        lastInviteAt = now;
        IrcClient.sendMessageToPublic("[JOIN] " + target);
        ChatNotifier.send("\u00a7a[IRC] \u5df2\u5411 \u00a7f" + target + " \u00a7a\u53d1\u9001\u7ec4\u961f\u8bf7\u6c42", NotificationType.SUCCESS);
        return 1;
    }

    public static void handleJoinRequest(String body, String sender) {
        if (body == null || sender == null || sender.isEmpty()) return;
        if (sender.equalsIgnoreCase(selfName())) return;
        String text = plain(body);
        Matcher matcher = JOIN_REQUEST.matcher(text);
        if (!matcher.find()) return;
        String target = matcher.group(1);
        if (!SAFE_NAME.matcher(target).matches()) return;
        if (!target.equalsIgnoreCase(selfName())) return;

        long now = System.currentTimeMillis();
        if (now - lastJoinReplyAt < JOIN_COOLDOWN_MS) return;

        if (ANNOUNCED.isEmpty()) return;
        if (!SAFE_NAME.matcher(sender).matches()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;

        lastJoinReplyAt = now;
        mc.getConnection().sendCommand("party invite " + sender);
        ChatNotifier.send("\u00a7a[IRC] \u00a7f" + sender + " \u00a7a\u60f3\u52a0\u5165\uff0c\u5df2\u53d1\u9001\u7ec4\u961f\u9080\u8bf7", NotificationType.INFO);
    }
}
