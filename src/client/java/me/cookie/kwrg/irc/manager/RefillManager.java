package me.cookie.kwrg.irc.manager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.module.modules.cheat.RefillModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.KeyInputs;
import me.cookie.kwrg.util.SafePaths;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.DisplaySlot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class RefillManager {
    public static final String PROFILE_KEY = "refillEntries";
    private static final Logger LOGGER = LoggerFactory.getLogger("kwrg-refill");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum Item {
        ENDER_PEARL("末影珍珠"),
        TOXIC_ARROW_POISON("剧毒箭毒"),
        TWILIGHT_ARROW_POISON("暮光箭毒");

        private final String label;

        Item(String label) { this.label = label; }

        public String label() { return label; }
    }

    // Client-side pacing. Hypixel does not publish a fixed /gfs cooldown.
    private static final long COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final int INVENTORY_SLOT_COUNT = 36;
    private static final int MAX_TARGET = 2240;

    private static long lastRequestNanos;
    private static int nextAutoIndex;

    private RefillManager() {
    }

    public static List<RefillModule.Entry> entries() {
        return RefillModule.CONFIG.get().refillEntries;
    }

    public static void sanitizeSettings(RefillModule.Settings settings) {
        if (settings.refillEntries == null) settings.refillEntries = new ArrayList<>();
        for (RefillModule.Entry entry : settings.refillEntries) {
            if (entry == null) continue;
            entry.target = clampTarget(entry.target);
            entry.threshold = clampThreshold(entry.threshold, entry.target);
        }
    }

    private static Path configPath(String profileName) throws IOException {
        if (!IrcConfig.isValidProfileName(profileName)) throw new IOException("非法配置文件名: " + profileName);
        return IrcConfig.getKwrgDir().resolve("refill").resolve(profileName + ".json");
    }

    public static JsonArray readProfileEntries(String profileName) throws IOException {
        Path file = configPath(profileName);
        if (Files.notExists(file)) return null;

        JsonObject config = GSON.fromJson(Files.readString(file), JsonObject.class);
        if (config != null && config.get(PROFILE_KEY) instanceof JsonArray entries) return entries;
        throw new IOException("无效的补货配置: " + file);
    }

    public static void writeProfileEntries(String profileName, JsonElement entries) throws IOException {
        Path file = configPath(profileName);
        if (!entries.isJsonArray() && !entries.isJsonNull()) throw new IOException("无效的补货配置: " + file);
        JsonObject config = new JsonObject();
        config.add(PROFILE_KEY, entries.isJsonNull() ? new JsonArray() : entries);
        SafePaths.writeStringAtomically(file, GSON.toJson(config));
    }

    public static void deleteProfileEntries(String profileName) throws IOException {
        Files.deleteIfExists(configPath(profileName));
    }

    public static boolean saveConfig(boolean retryOnFailure) {
        synchronized (IrcConfig.class) {
            String profileName = IrcConfig.getCurrentProfileName();
            try {
                if (IrcConfig.hasCurrentProfileFile()) {
                    writeProfileEntries(profileName, GSON.toJsonTree(entries()));
                    return true;
                }
                if (IrcConfig.save()) return true;
            } catch (IOException | SecurityException e) {
                LOGGER.error("[Kwrg] 保存补货配置失败: {}", profileName, e);
            }
            if (retryOnFailure) IrcConfig.saveDelayed(400);
            return false;
        }
    }

    public static void onTick(Minecraft mc) {
        KeyInputs.beginTick();
        if (mc == null) return;
        List<RefillModule.Entry> entries = entries();
        if (entries.isEmpty()) return;

        boolean canRun = canRun(mc);
        pollHotkeys(mc, entries, canRun);
        if (canRun && cooldownRemaining(System.nanoTime()) == 0) runAuto(mc, entries);
    }

    public static void reset() {
        lastRequestNanos = 0;
        nextAutoIndex = 0;
        KeyInputs.reset();
    }

    private static void pollHotkeys(Minecraft mc, List<RefillModule.Entry> entries, boolean canRun) {
        Set<String> fired = new HashSet<>();
        for (RefillModule.Entry entry : entries) {
            if (entry == null || entry.auto || !KeyInputs.justPressed(entry.key) || !canRun || !fired.add(entry.key)) continue;
            if (refill(mc, entry, false)) {
                ChatNotifier.send("§a[IRC] 已请求补充 §e" + itemFor(entry.item).label(), NotificationType.SUCCESS);
            }
        }
    }

    private static void runAuto(Minecraft mc, List<RefillModule.Entry> entries) {
        int size = entries.size();
        int start = nextAutoIndex % size;
        for (int offset = 0; offset < size; offset++) {
            int index = (start + offset) % size;
            RefillModule.Entry entry = entries.get(index);
            if (entry != null && entry.auto && refill(mc, entry, true)) {
                nextAutoIndex = (index + 1) % size;
                return;
            }
        }
    }

    private static boolean refill(Minecraft mc, RefillModule.Entry entry, boolean auto) {
        Item item = itemFor(entry.item);
        if (item == null) {
            if (!auto) ChatNotifier.send("§e[IRC] 请先选择支持补充的物品", NotificationType.WARN);
            return false;
        }

        long remaining = cooldownRemaining(System.nanoTime());
        if (remaining > 0) {
            if (!auto) {
                long seconds = Math.ceilDiv(remaining, TimeUnit.SECONDS.toNanos(1));
                ChatNotifier.send("§e[IRC] /gfs 冷却中，剩余 " + seconds + " 秒", NotificationType.WARN);
            }
            return false;
        }

        if (!islandAllows(entry)) {
            if (!auto) ChatNotifier.send("§e[IRC] 当前岛屿不在 §f" + item.label() + " §e的生效范围内", NotificationType.WARN);
            return false;
        }

        int current = count(mc, item.name());
        int delta = quantityToRequest(entry, current, auto);
        if (delta == 0) {
            if (!auto) {
                ChatNotifier.send("§a[IRC] " + item.label() + " 已满足 §7(" + current + "/" + clampTarget(entry.target) + ")",
                        NotificationType.INFO);
            }
            return false;
        }

        mc.player.connection.sendCommand("gfs " + item.name() + " " + delta);
        lastRequestNanos = System.nanoTime();
        return true;
    }

    private static long cooldownRemaining(long now) {
        return lastRequestNanos == 0 ? 0 : Math.max(0, COOLDOWN_NANOS - (now - lastRequestNanos));
    }

    private static int quantityToRequest(RefillModule.Entry entry, int current, boolean auto) {
        if (auto && current >= clampThreshold(entry.threshold, entry.target)) return 0;
        return Math.max(0, clampTarget(entry.target) - current);
    }

    private static int count(Minecraft mc, String id) {
        Inventory inventory = mc.player.getInventory();
        int total = 0;
        for (int slot = 0; slot < INVENTORY_SLOT_COUNT; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && matches(stack, id)) total += stack.getCount();
        }
        return total;
    }

    private static boolean matches(ItemStack stack, String id) {
        String stackId = SkyblockItemHelper.skyblockId(stack);
        if (!stackId.isEmpty()) return id.equals(stackId);
        return id.equalsIgnoreCase(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
    }

    private static boolean canRun(Minecraft mc) {
        if (mc.player == null || mc.player.connection == null || mc.level == null || mc.gui.screen() != null) return false;
        if (!SkyblockLocation.island().isEmpty()) return true;

        var objective = mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        return objective != null && objective.getDisplayName().getString().replaceAll("§.", "").toUpperCase(Locale.ROOT).contains("SKYBLOCK");
    }

    private static boolean islandAllows(RefillModule.Entry entry) {
        List<String> islands = entry.islands;
        return islands == null || islands.isEmpty() || islands.contains("all") || islands.contains(SkyblockLocation.island());
    }

    public static int clampTarget(int target) {
        return Math.max(1, Math.min(MAX_TARGET, target));
    }

    public static int clampThreshold(int threshold, int target) {
        return Math.max(1, Math.min(clampTarget(target), threshold));
    }

    public static Item itemFor(String raw) {
        if (raw == null) return null;
        String id = raw.strip().toUpperCase(Locale.ROOT);
        int colon = id.indexOf(':');
        if (colon >= 0) id = id.substring(colon + 1);
        if (id.equals("PEARL") || id.equals("EPEARL")) return Item.ENDER_PEARL;
        for (Item item : Item.values()) {
            if (item.name().equals(id)) return item;
        }
        return null;
    }
}
