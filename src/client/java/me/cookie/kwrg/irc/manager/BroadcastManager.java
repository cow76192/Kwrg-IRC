package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.module.modules.play.BroadcastModule;
import me.cookie.kwrg.util.ChatButton;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.EmojiUtil;
import me.cookie.kwrg.util.skyblock.ScoreboardLines;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import me.cookie.kwrg.util.skyblock.TabLines;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Style;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BroadcastManager {

    private static final String MINESHAFT = "mineshaft";
    private static final String CRIMSON = "crimson_isle";
    private static final int BUTTON_COLOR = 0xFF9FB6CC;
    private static final long REFRESH_INTERVAL_MS = 1000L;
    private static final long ACTIVE_TTL_MS = 15L * 60L * 1000L;
    private static final int PROBE_MAX_LINES = 400;
    private static final int SHAFT_WAIT_TICKS = 100;

    private static final Pattern MINESHAFT_HEADER = Pattern.compile("\\[MINESHAFT\\]\\s+(.+?)\\s+@\\s+(\\S+)");
    private static final Pattern MINESHAFT_CLOSED = Pattern.compile("\\[MINESHAFT\\]\\s+closed\\s+@\\s+(\\S+)");
    private static final Pattern VOLCANO_HEADER = Pattern.compile("\\[VOLCANO\\]\\s+(.+?)\\s+@\\s+(\\S+)");
    private static final Pattern VOLCANO_CLOSED = Pattern.compile("\\[VOLCANO\\]\\s+closed\\s+@\\s+(\\S+)");
    private static final Pattern GEMS = Pattern.compile("Gems:\\s*([0-9.,kKmM]+)");
    private static final Pattern ASHFALL = Pattern.compile("Ashfall:\\s*(.+)");
    private static final Pattern VOLCANO_STAGE = Pattern.compile("Volcano:\\s*(.+)");

    private static final String[] SHAFT_DISPLAY = {
            "Topaz 1", "Topaz 2", "Sapphire 1", "Sapphire 2", "Amethyst 1", "Amethyst 2",
            "Amber 1", "Amber 2", "Jade 1", "Jade 2", "Titanium 1", "Umber 1", "Tungsten 1",
            "Vanguard", "Ruby 1", "Ruby 2", "Ruby Crystal", "Onyx 1", "Onyx 2", "Onyx Crystal",
            "Aquamarine 1", "Aquamarine 2", "Aquamarine Crystal", "Citrine 1", "Citrine 2",
            "Citrine Crystal", "Peridot 1", "Peridot 2", "Peridot Crystal", "Jasper 1",
            "Jasper Crystal", "Opal 1", "Opal Crystal", "Littlefoot's Den"
    };

    private static final String[] SHAFT_IDS = {
            "TOPA_1", "TOPA_2", "SAPP_1", "SAPP_2", "AMET_1", "AMET_2",
            "AMBE_1", "AMBE_2", "JADE_1", "JADE_2", "TITA_1", "UMBE_1", "TUNG_1",
            "FAIR_1", "RUBY_1", "RUBY_2", "RUBY_C", "ONYX_1", "ONYX_2", "ONYX_C",
            "AQUA_1", "AQUA_2", "AQUA_C", "CITR_1", "CITR_2", "CITR_C", "PERI_1", "PERI_2",
            "PERI_C", "JASP_1", "JASP_C", "OPAL_1", "OPAL_C", "LITT_L"
    };

    private static final Map<String, Long> ACTIVE = new LinkedHashMap<>();
    private static final List<String> PROBE = new ArrayList<>();

    private static String lastIsland = "";
    private static String lastServer = "";
    private static String lastVolcano = "";
    private static String announcedMineshaft = "";
    private static String announcedVolcano = "";
    private static long nextRefresh;
    private static int mineshaftWaitTicks;
    private static boolean probeDumped;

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
        if (!island.equals(lastIsland) || !server.equals(lastServer)) {
            probeDumped = false;
            mineshaftWaitTicks = 0;
            handleIslandChange(lastIsland, island, server);
            lastIsland = island;
            lastServer = server;
        }

        if (MINESHAFT.equals(island)) {
            if (!TabLines.all().isEmpty() || !ScoreboardLines.plain().isEmpty()) {
                dumpProbe("mineshaft");
            }
            announceMineshaft(server);
        }

        if (CRIMSON.equals(island)) {
            if (!TabLines.all().isEmpty()) {
                dumpProbe("crimson");
                handleVolcano(server);
            }
        } else {
            lastVolcano = "";
        }

        expire(now);
    }

    private static void handleIslandChange(String previous, String island, String server) {
        if (MINESHAFT.equals(previous) && !MINESHAFT.equals(island) && !announcedMineshaft.isEmpty()) {
            send(MINESHAFT_CLOSED_PAYLOAD.formatted(announcedMineshaft));
            announcedMineshaft = "";
        }
        if (CRIMSON.equals(previous) && !CRIMSON.equals(island) && !announcedVolcano.isEmpty()) {
            send(VOLCANO_CLOSED_PAYLOAD.formatted(announcedVolcano));
            announcedVolcano = "";
        }
    }

    private static void announceMineshaft(String server) {
        BroadcastModule.Settings config = BroadcastModule.CONFIG.get();
        if (!config.broadcastEnabled || !config.broadcastMineshaft) return;
        if (server.isEmpty()) return;
        if (server.equals(announcedMineshaft)) return;

        String shaft = shaftName();
        if (shaft == null) {
            if (mineshaftWaitTicks++ < SHAFT_WAIT_TICKS) return;
        }

        String gems = match(GEMS, TabLines.all(), 1);
        String corpses = corpseSummary();

        StringBuilder body = new StringBuilder();
        body.append(MINESHAFT_PREFIX);
        body.append(shaft == null ? "Unknown" : shaft);
        body.append(" \u00a78@ \u00a7a").append(server);
        if (gems != null) {
            body.append(" \u00a77| :gem:\u00a7f").append(gems);
        }
        if (!corpses.isEmpty()) {
            body.append(" :axe:\u00a7f").append(corpses);
        }

        announcedMineshaft = server;
        send(body.toString());
    }

    private static void handleVolcano(String server) {
        String stage = match(VOLCANO_STAGE, TabLines.all(), 1);
        if (stage == null) return;

        String normalized = stage.toUpperCase(Locale.ROOT);
        if (normalized.equals(lastVolcano)) return;
        lastVolcano = normalized;

        BroadcastModule.Settings config = BroadcastModule.CONFIG.get();
        boolean cataclysmic = normalized.contains("CATACLYSMIC");

        if (cataclysmic) {
            if (!config.broadcastEnabled || !config.broadcastVolcano) return;
            if (server.isEmpty() || server.equals(announcedVolcano)) return;

            String ashfall = match(ASHFALL, TabLines.all(), 1);
            StringBuilder body = new StringBuilder();
            body.append(VOLCANO_PREFIX).append(stage.trim());
            body.append(" \u00a78@ \u00a7a").append(server);
            if (ashfall != null) {
                body.append(" \u00a77| :hourglass:\u00a7fAshfall ").append(ashfall.trim());
            }

            announcedVolcano = server;
            send(body.toString());
        } else if (!announcedVolcano.isEmpty() && server.equals(announcedVolcano)) {
            send(VOLCANO_CLOSED_PAYLOAD.formatted(announcedVolcano));
            announcedVolcano = "";
        }
    }

    private static String shaftName() {
        List<String> raw = new ArrayList<>(ScoreboardLines.raw());
        raw.addAll(TabLines.all());
        for (String id : SHAFT_IDS) {
            if (containsLine(raw, id)) return displayFor(id);
        }
        List<String> plain = new ArrayList<>(ScoreboardLines.plain());
        plain.addAll(TabLines.all());
        for (String display : SHAFT_DISPLAY) {
            if (containsLine(plain, display)) return display;
        }
        return null;
    }

    private static String displayFor(String id) {
        for (int i = 0; i < SHAFT_IDS.length && i < SHAFT_DISPLAY.length; i++) {
            if (SHAFT_IDS[i].equals(id)) return SHAFT_DISPLAY[i];
        }
        return id;
    }

    private static boolean containsLine(List<String> lines, String needle) {
        for (String line : lines) {
            if (line != null && line.contains(needle)) return true;
        }
        return false;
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

    private static String match(Pattern pattern, List<String> lines, int group) {
        for (String line : lines) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) return matcher.group(group);
        }
        return null;
    }

    private static void send(String body) {
        IrcClient.sendMessageToPublic(EmojiUtil.replaceShortcodes(body));
    }

    private static String plain(String body) {
        return net.minecraft.ChatFormatting.stripFormatting(body);
    }

    private static String selfName() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getUser() == null ? "" : mc.getUser().getName();
    }

    private static void expire(long now) {
        ACTIVE.entrySet().removeIf(entry -> now - entry.getValue() > ACTIVE_TTL_MS);
    }

    public static void reset() {
        lastIsland = "";
        lastServer = "";
        lastVolcano = "";
        announcedMineshaft = "";
        announcedVolcano = "";
        nextRefresh = 0L;
        mineshaftWaitTicks = 0;
        probeDumped = false;
        ScoreboardLines.clear();
        TabLines.clear();
    }

    public static void onIncomingChat(String body, String sender) {
        if (body == null || sender == null || sender.isEmpty()) return;
        if (sender.equalsIgnoreCase(selfName())) return;
        String text = plain(body);
        if (MINESHAFT_HEADER.matcher(text).find()) {
            ACTIVE.put(sender, System.currentTimeMillis());
            return;
        }
        if (VOLCANO_HEADER.matcher(text).find()) {
            ACTIVE.put(sender, System.currentTimeMillis());
            return;
        }
        if (MINESHAFT_CLOSED.matcher(text).find() || VOLCANO_CLOSED.matcher(text).find()) {
            ACTIVE.remove(sender);
        }
    }

    public static void appendButton(List<ChatNotifier.AnimatedSegment> segments, String body, String username) {
        if (body == null || username == null) return;
        if (username.equalsIgnoreCase(selfName())) return;
        String text = plain(body);
        if (MINESHAFT_CLOSED.matcher(text).find() || VOLCANO_CLOSED.matcher(text).find()) return;
        if (!MINESHAFT_HEADER.matcher(text).find() && !VOLCANO_HEADER.matcher(text).find()) return;

        String command = "/irc broadcast join " + username;
        Style style = ChatButton.style(BUTTON_COLOR, command, "\u00a7a\u70b9\u51fb\u9080\u8bf7 \u00a7f" + username + " \u00a7a\u7ec4\u961f");
        segments.add(new ChatNotifier.AnimatedSegment(" ", "", true));
        segments.add(new ChatNotifier.AnimatedSegment("[join]", "", true, style));
    }

    public static int join(String target) {
        if (target == null || target.isBlank()) {
            ChatNotifier.send("\u00a7c[IRC] \u7f3a\u5c11\u76ee\u6807\u73a9\u5bb6", NotificationType.ERR);
            return 0;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            ChatNotifier.send("\u00a7c[IRC] \u5f53\u524d\u4e0d\u5728\u4e16\u754c\u4e2d", NotificationType.ERR);
            return 0;
        }
        if (!ACTIVE.containsKey(target)) {
            ChatNotifier.send("\u00a7e[IRC] \u5e7f\u64ad\u8005\u5df2\u79bb\u5f00\u6b64\u5927\u5385", NotificationType.WARN);
            return 0;
        }
        mc.getConnection().sendCommand("party invite " + target);
        ChatNotifier.send("\u00a7a[IRC] \u5df2\u9080\u8bf7 \u00a7f" + target + " \u00a7a\u7ec4\u961f", NotificationType.SUCCESS);
        return 1;
    }

    private static void dumpProbe(String tag) {
        if (probeDumped) return;
        probeDumped = true;

        StringBuilder sb = new StringBuilder();
        sb.append("=== ").append(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))
                .append(" ").append(tag)
                .append(" island=").append(SkyblockLocation.island())
                .append(" server=").append(SkyblockLocation.server()).append(" ===\n");

        sb.append("--- sidebar title ---\n");
        sb.append(ScoreboardLines.title()).append("\n");
        sb.append("--- sidebar plain ---\n");
        for (String line : ScoreboardLines.plain()) sb.append(line).append("\n");
        sb.append("--- sidebar raw ---\n");
        for (String line : ScoreboardLines.raw()) sb.append(line).append("\n");
        sb.append("--- tab sections ---\n");
        for (String line : TabLines.sections()) sb.append(line).append("\n");
        sb.append("--- tab entries ---\n");
        for (String line : TabLines.entries()) sb.append(line).append("\n");
        sb.append("\n");

        PROBE.add(sb.toString());
        if (PROBE.size() > PROBE_MAX_LINES) PROBE.remove(0);
        writeProbe();
    }

    private static void writeProbe() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameDirectory == null) return;
        Path path = mc.gameDirectory.toPath().resolve("latest.txt");
        StringBuilder sb = new StringBuilder();
        for (String block : PROBE) sb.append(block);
        try {
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException ignored) {
        }
    }

    private static final String MINESHAFT_PREFIX = "\u00a7b\u00a7l[MINESHAFT]\u00a7r \u00a7f";
    private static final String VOLCANO_PREFIX = "\u00a7c\u00a7l[VOLCANO]\u00a7r \u00a7f";
    private static final String MINESHAFT_CLOSED_PAYLOAD = "\u00a77[MINESHAFT] closed \u00a78@ \u00a77%s";
    private static final String VOLCANO_CLOSED_PAYLOAD = "\u00a77[VOLCANO] closed \u00a78@ \u00a77%s";
}
