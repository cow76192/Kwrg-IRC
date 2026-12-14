package me.cookie.kwrg.irc.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import me.cookie.kwrg.gui.hud.HudElement;
import me.cookie.kwrg.gui.hud.HudElementRegistry;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.manager.GemstoneESPManager.GemstoneType;
import me.cookie.kwrg.irc.manager.RefillManager;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class ConfigMigrator {

    private static final Gson BACKUP_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_BACKUPS = 6;

    private ConfigMigrator() {
    }

    public static void migrate(JsonObject jsonObj) {
        if (jsonObj == null) return;
        JsonObject originalConfig = jsonObj.deepCopy();

        // 1. onlyTab -> onlyApplyToTab
        renameField(jsonObj, "onlyTab", "onlyApplyToTab");

        // 2. 远程新增：chatSuffixText -> chatSuffix
        renameField(jsonObj, "chatSuffixText", "chatSuffix");

        // 3. 移除已废弃字段
        removeDeprecatedField(jsonObj, "autoTrackPlayer");
        removeDeprecatedField(jsonObj, "scoreboardExternalInterop");
        removeDeprecatedField(jsonObj, "dynamicIslandShadow");

        // 4. 各模块配置迁移
        migrateIslandPositionFields(jsonObj);
        migrateIslandToggle(jsonObj);
        migrateTabOpacity(jsonObj);
        migrateElementAppearance(jsonObj);
        migrateHideArmorParts(jsonObj);
        migrateWaypointList(jsonObj);
        migrateGemstoneToggles(jsonObj);
        migrateRefill(jsonObj);

        // 5. 校验未知字段
        checkUnknownFields(jsonObj, originalConfig);
    }

    private static void migrateRefill(JsonObject jsonObj) {
        removeDeprecatedField(jsonObj, "commandCooldownTicks");
        if (!(jsonObj.get(RefillManager.PROFILE_KEY) instanceof JsonArray entries)) return;

        for (JsonElement value : entries) {
            if (!(value instanceof JsonObject entry)) continue;
            entry.remove("autoSeconds");
            if (!entry.has("threshold")) {
                int target = entry.get("target") instanceof JsonPrimitive number && number.isNumber() ? number.getAsInt() : 16;
                entry.addProperty("threshold", RefillManager.clampThreshold(8, target));
            }
        }
    }

    private static void renameField(JsonObject jsonObj, String oldKey, String newKey) {
        if (!jsonObj.has(oldKey)) return;

        JsonElement value = jsonObj.get(oldKey);
        if (!jsonObj.has(newKey)) {
            jsonObj.add(newKey, value);
            notifyMigration(oldKey, newKey, value);
        }
        jsonObj.remove(oldKey);
    }

    private static void removeDeprecatedField(JsonObject jsonObj, String key) {
        if (jsonObj.has(key)) {
            jsonObj.remove(key);
            notifyRemoved(key);
        }
    }

    private static void checkUnknownFields(JsonObject jsonObj, JsonObject originalConfig) {
        Set<String> unknownKeys = new LinkedHashSet<>();
        for (String key : jsonObj.keySet()) {
            if (!IrcConfig.isKnownKey(key)) {
                unknownKeys.add(key);
            }
        }
        if (unknownKeys.isEmpty()) return;

        String unknownFields = String.join(", ", unknownKeys);
        try {
            Path backupDir = IrcConfig.getKwrgDir().resolve("backUp");
            Files.createDirectories(backupDir);
            Path backupFile = findOrWriteBackup(backupDir, BACKUP_GSON.toJson(originalConfig));
            notifyBackup("§e未知配置字段: §f" + unknownFields + "\n§e原始配置已备份至: §f" + backupFile.toAbsolutePath(),
                    NotificationType.WARN);
        } catch (IOException | SecurityException e) {
            notifyBackup("§c未知配置字段: §f" + unknownFields + "\n§c原始配置备份失败: §f" + e.getMessage(),
                    NotificationType.ERR);
        }
    }

    private static Path findOrWriteBackup(Path backupDir, String content) throws IOException {
        List<Path> backups = listBackups(backupDir);
        for (int i = 0; i < backups.size(); i++) {
            Path existing = backups.get(i);
            if (content.equals(Files.readString(existing))) {
                backups.remove(i);
                backups.add(0, existing);
                pruneBackups(backups);
                return existing;
            }
        }

        Path backupFile = backupDir.resolve("config-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".json");
        Files.writeString(backupFile, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        backups.add(0, backupFile);
        pruneBackups(backups);
        return backupFile;
    }

    private static List<Path> listBackups(Path backupDir) throws IOException {
        List<Path> backups = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(backupDir, "config-*.json")) {
            for (Path file : stream) {
                backups.add(file);
            }
        }
        backups.sort((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString()));
        return backups;
    }

    private static void pruneBackups(List<Path> backups) {
        for (int i = MAX_BACKUPS; i < backups.size(); i++) {
            try {
                Files.deleteIfExists(backups.get(i));
            } catch (IOException ignored) {
            }
        }
    }

    private static void notifyBackup(String message, NotificationType type) {
        // 启动时弹窗可能在进入世界前过期，聊天队列会保留消息直到玩家可用。
        ChatNotifier.sendInChatScreen(message);
        ChatNotifier.send(message, type);
    }

    private static void migrateIslandToggle(JsonObject jsonObj) {
        boolean hasToggle = jsonObj.has("dynamicIsland");
        boolean hasTabOnly = jsonObj.has("onlyRenderTab");
        if (!hasToggle && !hasTabOnly) return;

        boolean islandOn = hasToggle && isLegacyTrue(jsonObj, "dynamicIsland");
        boolean tabOnly = hasTabOnly && isLegacyTrue(jsonObj, "onlyRenderTab");

        if (hasToggle) jsonObj.remove("dynamicIsland");
        if (hasTabOnly) jsonObj.remove("onlyRenderTab");

        boolean newIslandEnabled = islandOn && !tabOnly;
        writeElementPrimitive(jsonObj, "dynamicIsland", "enabled", newIslandEnabled);
        notifyMigration(hasToggle ? "dynamicIsland" : "onlyRenderTab", "hudElements.dynamicIsland.enabled", newIslandEnabled);

        if (!jsonObj.has("dynamicTab")) {
            boolean newDynamicTab = islandOn || tabOnly;
            jsonObj.addProperty("dynamicTab", newDynamicTab);
            notifyMigration(hasToggle ? "dynamicIsland" : "onlyRenderTab", "dynamicTab", newDynamicTab);
        }
    }

    private static void migrateTabOpacity(JsonObject jsonObj) {
        if (!jsonObj.has("onlyApplyToTab")) return;

        boolean applyToTabOnly = isLegacyTrue(jsonObj, "onlyApplyToTab");
        jsonObj.remove("onlyApplyToTab");

        if (!jsonObj.has("tabOpacity")) {
            float legacyOpacity = jsonObj.has("islandOpacity") && jsonObj.get("islandOpacity").isJsonPrimitive()
                    ? jsonObj.get("islandOpacity").getAsFloat()
                    : 0.2f;

            jsonObj.addProperty("tabOpacity", legacyOpacity);
            notifyMigration("onlyApplyToTab", "tabOpacity", legacyOpacity);
        }

        if (applyToTabOnly) {
            writeElementPrimitive(jsonObj, "dynamicIsland", "opacity", 1.0f);
            notifyMigration("onlyApplyToTab", "hudElements.dynamicIsland.opacity", 1.0f);
        }
    }

    private static void migrateElementAppearance(JsonObject jsonObj) {
        boolean hadLegacyShadow = jsonObj.has("isShadowEnabled");
        boolean legacyShadow = isLegacyTrue(jsonObj, "isShadowEnabled");

        moveIntoElement(jsonObj, "islandOpacity", "dynamicIsland", "opacity");
        moveIntoElement(jsonObj, "isShadowEnabled", "dynamicIsland", "shadow");
        moveIntoElement(jsonObj, "scoreboardOpacity", "scoreboard", "opacity");
        moveIntoElement(jsonObj, "scoreboardPadding", "scoreboard", "padding");

        migrateElementScale(jsonObj, "inventoryHudScale", HudElementRegistry.INVENTORY);
        migrateElementScale(jsonObj, "playerDollScale", HudElementRegistry.PLAYER_DOLL);
        if (hadLegacyShadow) {
            writeElementPrimitive(jsonObj, "scoreboard", "shadow", legacyShadow);
            notifyMigration("isShadowEnabled", "hudElements.scoreboard.shadow", legacyShadow);
        }
    }

    private static void migrateHideArmorParts(JsonObject jsonObj) {
        if (!isLegacyTrue(jsonObj, "hideArmor")) return;

        String[] partKeys = {"hideArmorHead", "hideArmorChest", "hideArmorLegs", "hideArmorFeet"};
        for (String partKey : partKeys) {
            if (jsonObj.has(partKey)) continue;
            jsonObj.addProperty(partKey, true);
            notifyMigration("hideArmor", partKey, true);
        }
    }

    private static void migrateWaypointList(JsonObject jsonObj) {
        JsonElement waypoints = jsonObj.get("waypoints");
        if (waypoints == null || !waypoints.isJsonArray()) return;

        // Older profiles stored an ordered array before waypoints had IDs.
        JsonObject savedWaypoints = new JsonObject();
        int index = 0;
        for (JsonElement entry : waypoints.getAsJsonArray()) {
            savedWaypoints.add("legacy-" + index++, entry);
        }
        jsonObj.add("waypoints", savedWaypoints);
    }

    private static void migrateGemstoneToggles(JsonObject jsonObj) {
        JsonArray disabled = new JsonArray();
        for (GemstoneType type : GemstoneType.values()) {
            String name = type.name();
            String legacyKey = "gemstoneEsp" + name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
            JsonElement legacy = jsonObj.remove(legacyKey);
            if (legacy instanceof JsonPrimitive value && (value.isBoolean() || value.isString()) && !value.getAsBoolean()) {
                disabled.add(name);
            }
        }
        if (!jsonObj.has("gemstoneEspDisabledTypes") && !disabled.isEmpty()) {
            jsonObj.add("gemstoneEspDisabledTypes", disabled);
        }
    }

    private static void moveIntoElement(JsonObject jsonObj, String legacyKey, String elementId, String stateKey) {
        if (!jsonObj.has(legacyKey)) return;

        JsonElement legacy = jsonObj.get(legacyKey);
        jsonObj.remove(legacyKey);

        if (legacy == null || !legacy.isJsonPrimitive()) return;
        writeElementPrimitive(jsonObj, elementId, stateKey, legacy);
        notifyMigration(legacyKey, "hudElements." + elementId + "." + stateKey, legacy);
    }

    private static void migrateElementScale(JsonObject jsonObj, String legacyKey, String elementId) {
        JsonElement legacy = jsonObj.get(legacyKey);
        if (legacy != null && legacy.isJsonPrimitive()) {
            JsonObject hud = hudObject(jsonObj);
            if (!hud.has(elementId) || !hud.get(elementId).isJsonObject()) {
                HudElement element = HudElementRegistry.get(elementId);
                if (element != null) {
                    JsonObject defaults = BACKUP_GSON.toJsonTree(element.defaultState()).getAsJsonObject();
                    defaults.add("scale", legacy);
                    hud.add(elementId, defaults);
                    jsonObj.add("hudElements", hud);
                }
            }
        }
        moveIntoElement(jsonObj, legacyKey, elementId, "scale");
    }

    private static void writeElementPrimitive(JsonObject jsonObj, String elementId, String stateKey, JsonElement value) {
        JsonObject hud = hudObject(jsonObj);
        JsonObject element = elementObject(hud, elementId);

        if (!element.has(stateKey)) {
            element.add(stateKey, value);
        }

        hud.add(elementId, element);
        jsonObj.add("hudElements", hud);
    }

    private static void writeElementPrimitive(JsonObject jsonObj, String elementId, String stateKey, boolean value) {
        writeElementPrimitive(jsonObj, elementId, stateKey, new JsonPrimitive(value));
    }

    private static void writeElementPrimitive(JsonObject jsonObj, String elementId, String stateKey, Number value) {
        writeElementPrimitive(jsonObj, elementId, stateKey, new JsonPrimitive(value));
    }

    private static boolean isLegacyTrue(JsonObject jsonObj, String key) {
        JsonElement element = jsonObj.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsBoolean();
    }

    private static void migrateIslandPositionFields(JsonObject jsonObj) {
        String[][] legacy = {
                {"islandAnchorX", "anchorX"}, {"islandAnchorY", "anchorY"},
                {"islandOffsetX", "offsetX"}, {"islandOffsetY", "offsetY"}
        };

        JsonObject island = new JsonObject();
        boolean hasLegacy = false;
        for (String[] pair : legacy) {
            if (jsonObj.has(pair[0])) {
                JsonElement val = jsonObj.get(pair[0]);
                island.add(pair[1], val);
                hasLegacy = true;
                notifyMigration(pair[0], "hudElements.dynamicIsland." + pair[1], val);
                jsonObj.remove(pair[0]);
            }
        }
        if (!hasLegacy) return;

        JsonObject hud = hudObject(jsonObj);
        if (!hud.has("dynamicIsland")) {
            hud.add("dynamicIsland", island);
        }
        jsonObj.add("hudElements", hud);
    }

    private static JsonObject hudObject(JsonObject jsonObj) {
        return jsonObj.has("hudElements") && jsonObj.get("hudElements").isJsonObject()
                ? jsonObj.getAsJsonObject("hudElements")
                : new JsonObject();
    }

    private static JsonObject elementObject(JsonObject hud, String elementId) {
        return hud.has(elementId) && hud.get(elementId).isJsonObject()
                ? hud.getAsJsonObject(elementId)
                : new JsonObject();
    }


    private static void notifyMigration(String oldKey, String newTarget, Object newValue) {
        Component message = Component.literal("[INFO] ")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal("配置迁移: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(oldKey).withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" -> ").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.literal(newTarget + " = " + newValue).withStyle(ChatFormatting.GREEN));
        ChatNotifier.sendInChatScreen(message);
    }

    private static void notifyRemoved(String oldKey) {
        Component message = Component.literal("[INFO] ")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal("已移除废弃配置字段: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(oldKey).withStyle(ChatFormatting.YELLOW));
        ChatNotifier.sendInChatScreen(message);
    }

}
