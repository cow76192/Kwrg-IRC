package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.manager.BroadcastProtocol.Listing;
import me.cookie.kwrg.module.modules.play.BroadcastModule;
import me.cookie.kwrg.util.ChatButton;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.EmojiUtil;
import me.cookie.kwrg.util.skyblock.ScoreboardLines;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import me.cookie.kwrg.util.skyblock.TabLines;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BroadcastManager {

    private static final String AREA_MINESHAFT = "mineshaft";
    private static final String AREA_VOLCANO = "volcano";
    private static final String ISLAND_MINESHAFT = "mineshaft";
    private static final String ISLAND_CRIMSON = "crimson_isle";
    private static final String CATACLYSMIC = "CATACLYSMIC";

    private static final String TEST = "test";
    private static final BroadcastParty PARTY = new BroadcastParty(System::currentTimeMillis,
            command -> Minecraft.getInstance().getConnection().sendCommand(command),
            BroadcastManager::whisper, message -> ChatNotifier.send("§e[IRC] " + message, NotificationType.INFO), true);
    private static final long REFRESH_INTERVAL_MS = 1000L;
    private static final long ACTIVE_TTL_MS = 15L * 60L * 1000L;
    private static final int MAX_RETIRED = 256;
    private static final int MINESHAFT_WAIT_TICKS = 100;
    private static final long ANNOUNCE_RETRY_MS = 5000L;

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

    private record Advertisement(Listing listing, long posted) {}
    private static final Map<String, Advertisement> ACTIVE = new LinkedHashMap<>();
    private static final Map<String, Long> RETIRED = new LinkedHashMap<>();
    private static final Map<String, Listing> ANNOUNCED = new LinkedHashMap<>();
    private static final Map<String, String> PUBLISHING = new LinkedHashMap<>();
    private static final Map<String, Long> ANNOUNCE_RETRY_AT = new LinkedHashMap<>();
    private static final Map<String, String> CACHED_PAYLOADS = new HashMap<>();

    private static String lastIsland = "";
    private static String lastServer = "";
    private static long nextRefresh;
    private static long testExpiry;
    private static long stateGeneration;
    private static int mineshaftWaitTicks;

    private BroadcastManager() {
    }

    public static void init() {
        reset();
    }

    public static void onTick(Minecraft mc) {
        // A lobby transfer can briefly unload the world. DISCONNECT performs the full reset.
        if (mc.level == null || mc.player == null) return;

        long now = System.currentTimeMillis();
        String island = SkyblockLocation.island();
        String server = SkyblockLocation.server();
        if (!island.equals(lastIsland) || !server.equals(lastServer)) {
            stateGeneration++;
            PARTY.changeLobby();
            for (String area : List.copyOf(ANNOUNCED.keySet())) close(area);
            clearLobbyState(island, server);
        }
        if (needsSnapshot(island)) {
            if (now >= nextRefresh) {
                nextRefresh = now + REFRESH_INTERVAL_MS;
                ScoreboardLines.refresh();
                TabLines.refresh();
                CACHED_PAYLOADS.clear();
            }
        } else if (nextRefresh != 0L || !CACHED_PAYLOADS.isEmpty()) {
            nextRefresh = 0L;
            CACHED_PAYLOADS.clear();
            ScoreboardLines.clear();
            TabLines.clear();
        }

        for (String area : AREAS) {
            if (areaIsland(area).equals(island)) announceArea(area, server);
        }
        if (ISLAND_MINESHAFT.equals(island) && mineshaftWaitTicks < MINESHAFT_WAIT_TICKS) {
            mineshaftWaitTicks++;
            if (mineshaftWaitTicks >= MINESHAFT_WAIT_TICKS) {
                CACHED_PAYLOADS.remove(AREA_MINESHAFT);
            }
        }
        if (now >= testExpiry) close(TEST);
        PARTY.tick(server);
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

    private static String cachedAreaPayload(String area, String server) {
        if (CACHED_PAYLOADS.containsKey(area)) return CACHED_PAYLOADS.get(area);
        String payload = areaPayload(area, server);
        CACHED_PAYLOADS.put(area, payload);
        return payload;
    }

    static boolean needsSnapshot(String island) {
        if (!BroadcastModule.CONFIG.get().broadcastEnabled) return false;
        for (String area : AREAS) {
            if (areaIsland(area).equals(island) && areaEnabled(area)) return true;
        }
        return false;
    }

    private static boolean isAreaActive(String area, String server) {
        return server.equals(SkyblockLocation.server())
                && areaIsland(area).equals(SkyblockLocation.island())
                && BroadcastModule.CONFIG.get().broadcastEnabled
                && areaEnabled(area);
    }

    private static void announceArea(String area, String server) {
        boolean active = BroadcastModule.CONFIG.get().broadcastEnabled && areaEnabled(area);
        if (!active || cachedAreaPayload(area, server) == null) {
            if (ANNOUNCE_RETRY_AT.remove(area) != null) PARTY.clearOccupiedNotice();
            close(area);
            return;
        }
        long now = System.currentTimeMillis();
        if (server.isBlank() || ANNOUNCED.containsKey(area) || PUBLISHING.containsKey(area) || PARTY.busy()
                || now < ANNOUNCE_RETRY_AT.getOrDefault(area, 0L)) return;

        // Finite backoff also covers a cancelled check, missing response or an existing party.
        ANNOUNCE_RETRY_AT.put(area, now + 30_000);
        PARTY.checkEmpty(() -> {
            if (!isAreaActive(area, server) || ANNOUNCED.containsKey(area) || PUBLISHING.containsKey(area)) return;
            String current = cachedAreaPayload(area, server);
            if (current != null) publish(area, server, current);
        }, true);
    }

    public static void testBroadcast() {
        String server = SkyblockLocation.server();
        if (server.isBlank() || Minecraft.getInstance().player == null || PARTY.busy() || PUBLISHING.containsKey(TEST)) {
            ChatNotifier.send("§e[IRC] 当前大厅未知或正在组队", NotificationType.WARN);
            return;
        }
        PARTY.checkEmpty(() -> {
            if (!server.equals(SkyblockLocation.server()) || PUBLISHING.containsKey(TEST)) return;
            String island = SkyblockLocation.island();
            publish(TEST, server, renderPayload(TEST, island.isBlank() ? "Lobby" : island, "§b", server, ""));
        });
    }

    private static void publish(String area, String server, String body) {
        if (PUBLISHING.containsKey(area)) return;
        String id = BroadcastProtocol.id();
        long generation = stateGeneration;
        PUBLISHING.put(area, id);
        send(BroadcastProtocol.tag(body, id)).thenAccept(written -> Minecraft.getInstance().execute(() -> {
            boolean stillValid = TEST.equals(area)
                    ? server.equals(SkyblockLocation.server())
                    : isAreaActive(area, server) && cachedAreaPayload(area, server) != null;
            finishPublish(area, server, id, generation, written, stillValid, System.currentTimeMillis(), BroadcastManager::send);
        }));
    }

    static void beginPublishForTest(String area, String id) {
        PUBLISHING.put(area, id);
    }

    static long stateGeneration() {
        return stateGeneration;
    }

    static Listing announcedForTest(String area) {
        return ANNOUNCED.get(area);
    }

    static long retryAtForTest(String area) {
        return ANNOUNCE_RETRY_AT.getOrDefault(area, 0L);
    }

    static boolean isPublishingForTest(String area) {
        return PUBLISHING.containsKey(area);
    }

    static void finishPublish(String area, String server, String id, long generation, boolean written,
            boolean stillValid, long now, Consumer<String> closeSender) {
        finishPublish(area, server, id, generation, written, stillValid, now, closeSender, PARTY);
    }

    static void finishPublish(String area, String server, String id, long generation, boolean written,
            boolean stillValid, long now, Consumer<String> closeSender, BroadcastParty party) {
        PUBLISHING.remove(area, id);
        if (!written) {
            if (generation == stateGeneration) {
                ANNOUNCE_RETRY_AT.put(area, now + ANNOUNCE_RETRY_MS);
            }
            return;
        }
        if (generation != stateGeneration || !stillValid) {
            closeSender.accept(BroadcastProtocol.tag(closedLine(area, server), id));
            return;
        }
        Listing previous = ANNOUNCED.put(area, new Listing(area, server, id, false));
        if (previous != null && !previous.id().equals(id)) {
            party.closeListing(previous.id());
            closeSender.accept(BroadcastProtocol.tag(closedLine(area, previous.server()), previous.id()));
        }
        ANNOUNCE_RETRY_AT.remove(area);
        if (TEST.equals(area)) {
            testExpiry = now + ACTIVE_TTL_MS;
        }
    }

    private static void close(String area) {
        Listing listing = ANNOUNCED.remove(area);
        if (listing == null) return;
        PARTY.closeListing(listing.id());
        send(BroadcastProtocol.tag(closedLine(area, listing.server()), listing.id()));
    }

    private static String mineshaftPayload(String server) {
        return mineshaftPayload(server, ScoreboardLines.raw(), ScoreboardLines.plain(), TabLines.all(), mineshaftWaitTicks);
    }

    static String mineshaftPayload(String server, List<String> raw, List<String> plain, List<String> tab, int waitTicks) {
        Shaft shaft = detectShaft(raw, plain, tab);
        if (shaft == null && waitTicks < MINESHAFT_WAIT_TICKS) return null;
        String title = shaft == null ? "UNKNOWN" : shaft.display().toUpperCase(Locale.ROOT);
        String color = shaft == null ? "\u00a78" : shaft.color();
        return renderPayload(AREA_MINESHAFT, title, color, server, corpseSummary(tab));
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

    private static Shaft detectShaft(List<String> raw, List<String> plain, List<String> tab) {
        for (Shaft shaft : SHAFTS) {
            if (containsLine(raw, shaft.id()) || containsLine(tab, shaft.id())) return shaft;
        }
        Shaft best = null;
        for (Shaft shaft : SHAFTS) {
            if ((containsShaftDisplay(plain, shaft.display()) || containsShaftDisplay(tab, shaft.display()))
                    && (best == null || shaft.display().length() > best.display().length())) {
                best = shaft;
            }
        }
        return best;
    }

    private static boolean containsShaftDisplay(List<String> lines, String display) {
        for (String line : lines) {
            if (isShaftDisplayLine(line) && line.contains(display)) return true;
        }
        return false;
    }

    private static boolean isShaftDisplayLine(String line) {
        if (line == null) return false;
        String trimmed = line.strip();
        if (trimmed.isEmpty()) return false;
        if (trimmed.contains("Lapis:") || trimmed.contains("Tungsten:")
                || trimmed.contains("Umber:") || trimmed.contains("Vanguard:")) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return trimmed.startsWith("⏣")
                || lower.startsWith("area:")
                || lower.startsWith("shaft:")
                || lower.startsWith("type:")
                || lower.contains("mineshaft");
    }

    private static String corpseSummary(List<String> tab) {
        int lapis = 0;
        int tungsten = 0;
        int umber = 0;
        for (String line : tab) {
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
        String timer = findTimer(TabLines.all());
        return timer != null ? timer : findTimer(ScoreboardLines.plain());
    }

    private static String findTimer(List<String> lines) {
        for (String line : lines) {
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

    private static CompletableFuture<Boolean> send(String body) {
        return IrcClient.sendBroadcastToPublic(EmojiUtil.replaceShortcodes(body));
    }

    private static String selfName() {
        Minecraft mc = Minecraft.getInstance();
        return mc == null || mc.getUser() == null ? "" : mc.getUser().getName();
    }

    private static void expire(long now) {
        RETIRED.values().removeIf(expiresAt -> now >= expiresAt);
        for (var it = ACTIVE.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (now - entry.getValue().posted() > ACTIVE_TTL_MS) {
                String user = entry.getKey().substring(0, entry.getKey().indexOf('/'));
                retire(user, entry.getValue().listing().id(), now);
                it.remove();
            }
        }
    }

    private static void retire(String username, String id, long now) {
        String key = username.toLowerCase(Locale.ROOT) + "/" + id;
        RETIRED.remove(key);
        RETIRED.put(key, now + ACTIVE_TTL_MS);
        while (RETIRED.size() > MAX_RETIRED) {
            RETIRED.remove(RETIRED.keySet().iterator().next());
        }
    }

    private static void clearLobbyState(String island, String server) {
        PUBLISHING.clear();
        ANNOUNCE_RETRY_AT.clear();
        CACHED_PAYLOADS.clear();
        mineshaftWaitTicks = 0;
        ScoreboardLines.clear();
        TabLines.clear();
        nextRefresh = 0L;
        lastIsland = island;
        lastServer = server;
    }

    public static void reset() {
        stateGeneration++;
        PARTY.reset();
        ACTIVE.clear();
        RETIRED.clear();
        ANNOUNCED.clear();
        testExpiry = 0L;
        clearLobbyState("", "");
    }

    public static boolean recordAdvertisement(Listing listing, String username, long now) {
        return recordAdvertisement(listing, username, now, PARTY);
    }

    static boolean recordAdvertisement(Listing listing, String username, long now, BroadcastParty party) {
        expire(now);
        String userPrefix = username.toLowerCase(Locale.ROOT) + "/";
        String key = userPrefix + listing.area();
        Advertisement previous = ACTIVE.get(key);
        if (listing.closed()) {
            retire(username, listing.id(), now);
            party.cancelRequest(username, listing.id());
            if (previous != null && previous.listing().id().equals(listing.id())) {
                ACTIVE.remove(key);
            }
            return false;
        }
        if (RETIRED.containsKey(userPrefix + listing.id())) {
            return false;
        }
        if (previous != null && previous.listing().id().equals(listing.id())) {
            // Preserve the first-seen timestamp so duplicate broadcasts cannot extend local TTL.
            return true;
        }
        if (previous != null) {
            retire(username, previous.listing().id(), now);
            party.cancelRequest(username, previous.listing().id());
        }
        // Remove before putting so updated listings move to the tail in recency order.
        ACTIVE.remove(key);
        ACTIVE.put(key, new Advertisement(listing, now));
        return true;
    }

    public static Listing resolveActive(String target, String id, long now) {
        expire(now);
        String prefix = target.toLowerCase(Locale.ROOT) + "/";
        if (id != null) {
            return ACTIVE.entrySet().stream()
                    .filter(e -> e.getKey().startsWith(prefix))
                    .map(e -> e.getValue().listing())
                    .filter(l -> l.id().equals(id))
                    .findFirst().orElse(null);
        }
        Advertisement latest = null;
        for (Map.Entry<String, Advertisement> entry : ACTIVE.entrySet()) {
            if (!entry.getKey().startsWith(prefix)) continue;
            Advertisement candidate = entry.getValue();
            if (latest == null || candidate.posted() >= latest.posted()) {
                latest = candidate;
            }
        }
        return latest == null ? null : latest.listing();
    }

    public static void appendButton(List<ChatNotifier.AnimatedSegment> segments, Listing listing, String username) {
        if (listing == null || username == null || username.equalsIgnoreCase(selfName())
                || !SAFE_NAME.matcher(username).matches()) return;
        if (!recordAdvertisement(listing, username, System.currentTimeMillis())) return;
        ChatButton.append(segments, "[join]", "/irc broadcast join " + username + " " + listing.id(),
                "§a点击请求加入 §f" + username + " §a的大厅");
    }

    public static int join(String target, String id) {
        Listing listing = resolveActive(target, id, System.currentTimeMillis());
        if (listing == null || Minecraft.getInstance().player == null || !SAFE_NAME.matcher(target).matches()) {
            ChatNotifier.send("§e[IRC] 广播已失效或当前不在世界中", NotificationType.WARN);
            return 0;
        }
        if (PARTY.busy()) {
            ChatNotifier.send("§e[IRC] 当前正在处理组队请求", NotificationType.WARN);
            return 0;
        }
        PARTY.request(target, listing);
        return 1;
    }

    public static boolean onPrivateMessage(String sender, String body) {
        var control = BroadcastProtocol.parse(body);
        if (control == null || !SAFE_NAME.matcher(sender).matches() || sender.equalsIgnoreCase(selfName())) return false;
        boolean open = ANNOUNCED.values().stream().anyMatch(l -> l.id().equals(control.ticket().listing())
                && l.server().equals(SkyblockLocation.server()));
        PARTY.receive(sender, control, open);
        return true;
    }

    private static void whisper(String target, String body) {
        IrcClient.sendMessageTo(target, body).thenAccept(written ->
                Minecraft.getInstance().execute(() -> onDeliveryResult(target, body, written)));
    }

    static void onDeliveryResult(String target, String body, boolean written) {
        onDeliveryResult(target, body, written, PARTY);
    }

    static void onDeliveryResult(String target, String body, boolean written, BroadcastParty party) {
        var control = BroadcastProtocol.parse(body);
        if (control != null) party.deliveryResult(target, control, written);
    }

    public static void onDeliveryFailed(String target, String body) {
        onDeliveryFailed(target, body, PARTY);
    }

    static void onDeliveryFailed(String target, String body, BroadcastParty party) {
        var control = BroadcastProtocol.parse(body);
        if (control != null) party.serverDeliveryFailed(target, control);
    }

    public static boolean onCommand(String value) {
        if (!PARTY.busy() && SkyblockLocation.server().isBlank()) return false;
        return PARTY.manualCommand(value);
    }

    public static boolean onSystemChat(String text) {
        if (Minecraft.getInstance().getConnection() == null) return false;
        if (!PARTY.isGuest() && !lastServer.equals(SkyblockLocation.server())) return false;
        return PARTY.onChat(text, selfName());
    }
}
