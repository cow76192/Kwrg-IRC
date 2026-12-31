package me.cookie.kwrg.irc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.cookie.kwrg.irc.manager.BroadcastManager;
import me.cookie.kwrg.irc.manager.BroadcastProtocol;
import me.cookie.kwrg.irc.manager.ChatWaypointManager;
import me.cookie.kwrg.irc.manager.HideArmorManager;
import me.cookie.kwrg.irc.manager.IrcCapeManager;
import me.cookie.kwrg.irc.manager.IrcGlowManager;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager.ModelAppearance;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.module.modules.config.ShareModule;
import me.cookie.kwrg.module.modules.functions.HideArmorModule;
import me.cookie.kwrg.module.modules.functions.ImportantPlayerModule;
import me.cookie.kwrg.module.modules.functions.ModelScaleModule;
import me.cookie.kwrg.module.modules.functions.SvgInChatModule;
import me.cookie.kwrg.module.modules.style.ChatModule;
import me.cookie.kwrg.render.DynamicIslandRenderer;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.TotemAnimationManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import me.cookie.kwrg.util.svg.SvgMessage;
import me.cookie.kwrg.util.svg.render.SvgChatRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.*;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.*;
import java.util.concurrent.*;

public class IrcMessageHandler {
    private static final ScheduledExecutorService TYPING_TIMEOUT_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "IRC-Typing-Timeout");
        t.setDaemon(true);
        return t;
    });
    private static final Map<String, ScheduledFuture<?>> TYPING_TIMEOUT_TASKS = new ConcurrentHashMap<>();

    public static String extractFirstColor(String text) {
        if (text == null || text.isEmpty()) return "§7";

        for (int i = 0; i < text.length() - 1; i++) {
            char c1 = text.charAt(i);
            char c2 = text.charAt(i + 1);
            if ((c1 == '§' || c1 == '&') && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(c2) >= 0) {
                StringBuilder colorBuilder = new StringBuilder();
                colorBuilder.append('§').append(Character.toLowerCase(c2));

                int j = i + 2;
                while (j < text.length() - 1) {
                    char nextC1 = text.charAt(j);
                    char nextC2 = text.charAt(j + 1);
                    if ((nextC1 == '§' || nextC1 == '&') && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(nextC2) >= 0) {
                        colorBuilder.append('§').append(Character.toLowerCase(nextC2));
                        j += 2;
                    } else {
                        break;
                    }
                }
                return colorBuilder.toString();
            }
        }
        return "§7";
    }

    private static void handleModelAppearance(String user, JsonObject obj, boolean self) {
        float scale = obj.has("scale") ? obj.get("scale").getAsFloat() : 1.0f;
        if (!Float.isFinite(scale) || scale <= 0.0f) return;

        JsonElement upsideDown = obj.get("upsideDown");
        if (upsideDown != null && (!upsideDown.isJsonPrimitive() || !upsideDown.getAsJsonPrimitive().isBoolean())) return;

        if (self) {
            ModelScaleModule.applyConsoleSettings(scale, upsideDown != null && upsideDown.getAsBoolean());
            return;
        }

        JsonElement spin = obj.get("spin");
        // Older clients send a boolean spin flag and top-level spinX/Y/Z.
        boolean nested = spin != null && spin.isJsonObject();
        JsonObject axes = nested ? spin.getAsJsonObject() : obj;
        JsonElement enabled = nested ? axes.get("enabled") : spin;
        if (enabled != null && (!enabled.isJsonPrimitive() || !enabled.getAsJsonPrimitive().isBoolean())) return;

        JsonElement wine = obj.get("wine");
        if (wine != null && (!wine.isJsonPrimitive() || !wine.getAsJsonPrimitive().isBoolean())) return;

        var rotation = new ModelScaleModule.Spin(enabled != null && enabled.getAsBoolean(),
                readFloatField(axes, nested ? "x" : "spinX"),
                readFloatField(axes, nested ? "y" : "spinY"),
                readFloatField(axes, nested ? "z" : "spinZ"));
        PlayerCustomizationManager.setRemoteModelAppearance(user, new ModelAppearance(scale,
                upsideDown != null && upsideDown.getAsBoolean(), rotation, wine != null && wine.getAsBoolean()));
    }

    private static float readFloatField(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return 0.0f;
        return ModelScaleModule.Settings.clampSpin(element.getAsFloat());
    }

    public static String formatRankWithBrackets(String rank) {
        if (rank == null || rank.isBlank()) return "";

        String clean = rank.replace('&', '§').trim();
        String bracketColor = extractFirstColor(clean);

        clean = stripOuterBrackets(clean);
        if (clean.isBlank()) return "";

        return bracketColor + "[" + clean + "§r" + bracketColor + "]§r";
    }

    private static String stripOuterBrackets(String s) {
        if (s == null) return "";
        String str = s.trim();
        boolean changed = true;
        while (changed) {
            changed = false;
            String strippedLeft = str.replaceFirst("^((?:§[0-9a-fk-orA-FK-OR])*)\\[", "$1");
            if (!strippedLeft.equals(str)) {
                str = strippedLeft.trim();
                changed = true;
            }
            String strippedRight = str.replaceFirst("\\]((?:§[0-9a-fk-orA-FK-OR])*)$", "$1");
            if (!strippedRight.equals(str)) {
                str = strippedRight.trim();
                changed = true;
            }
        }
        return str;
    }

    public static void handleIncomingJson(String jsonStr) {
        try {
            JsonObject obj = JsonParser.parseString(jsonStr).getAsJsonObject();
            String senderId = obj.has("senderId") ? obj.get("senderId").getAsString() : "";
            String type = obj.has("type") ? obj.get("type").getAsString() : "chat";
            Minecraft mc = Minecraft.getInstance();

            if ("private_message".equals(type)) {
                if (mc.getUser().getName().equalsIgnoreCase(obj.get("target").getAsString())) {
                    if (BroadcastManager.onPrivateMessage(obj.get("username").getAsString(), obj.get("content").getAsString())) return;
                    ChatNotifier.sendInChatScreen("§d[IRC 私信] §f" + obj.get("username").getAsString()
                            + " §7» §r" + obj.get("content").getAsString());
                }
                return;
            }
            if ("private_message_failed".equals(type)) {
                if (obj.has("content") && obj.get("content").isJsonPrimitive()) {
                    BroadcastManager.onDeliveryFailed(obj.get("target").getAsString(), obj.get("content").getAsString());
                }
                ChatNotifier.sendInChatScreen("§c[IRC] 私信发送失败，无法投递给 " + obj.get("target").getAsString());
                return;
            }

            if ("typing".equalsIgnoreCase(type) || "player_typing".equalsIgnoreCase(type)) {
                String user = obj.has("username") ? obj.get("username").getAsString() : "";
                if (user.isBlank() || user.equalsIgnoreCase(mc.getUser().getName())) {
                    return;
                }

                boolean isTyping = false;
                if (obj.has("typing")) {
                    isTyping = obj.get("typing").getAsBoolean();
                } else if (obj.has("action")) {
                    isTyping = "start".equalsIgnoreCase(obj.get("action").getAsString());
                }

                handlePlayerTyping(user, isTyping);
                return;
            }

            if ("function_sync".equalsIgnoreCase(type)) {
                String function = obj.has("function") ? obj.get("function").getAsString() : "";
                String user = obj.has("username") ? obj.get("username").getAsString() : "";
                boolean self = user.equalsIgnoreCase(mc.getUser().getName());
                if (self) {
                    JsonElement local = obj.get("applyLocal");
                    if (!"server".equals(senderId) || local == null || !local.isJsonPrimitive()
                            || !local.getAsJsonPrimitive().isBoolean() || !local.getAsBoolean()) return;
                }
                if ("hideArmor".equalsIgnoreCase(function)) {
                    Set<EquipmentSlot> parts = EnumSet.noneOf(EquipmentSlot.class);
                    if (!obj.has("parts")) {
                        if (!obj.has("enabled") || obj.get("enabled").getAsBoolean()) {
                            parts.addAll(HideArmorModule.PARTS.values());
                        }
                    } else {
                        if (!obj.get("parts").isJsonArray()) return;
                        for (JsonElement part : obj.getAsJsonArray("parts")) {
                            if (!part.isJsonPrimitive() || !part.getAsJsonPrimitive().isString()) continue;
                            EquipmentSlot slot = HideArmorModule.PARTS.get(part.getAsString().toLowerCase(Locale.ROOT));
                            if (slot != null) parts.add(slot);
                        }
                    }
                    if (self) {
                        mc.execute(() -> HideArmorModule.CONFIG.update(settings -> {
                            settings.hideArmor = !parts.isEmpty();
                            settings.hideArmorHead = parts.contains(EquipmentSlot.HEAD);
                            settings.hideArmorChest = parts.contains(EquipmentSlot.CHEST);
                            settings.hideArmorLegs = parts.contains(EquipmentSlot.LEGS);
                            settings.hideArmorFeet = parts.contains(EquipmentSlot.FEET);
                        }));
                    } else {
                        HideArmorManager.setRemotePlayerHideArmor(user, parts);
                    }
                } else if ("hideArmorHead".equalsIgnoreCase(function)
                        || "hideArmorChest".equalsIgnoreCase(function)
                        || "hideArmorLegs".equalsIgnoreCase(function)
                        || "hideArmorFeet".equalsIgnoreCase(function)) {
                    EquipmentSlot slot = switch (function.toLowerCase(Locale.ROOT)) {
                        case "hidearmorhead" -> EquipmentSlot.HEAD;
                        case "hidearmorchest" -> EquipmentSlot.CHEST;
                        case "hidearmorlegs" -> EquipmentSlot.LEGS;
                        default -> EquipmentSlot.FEET;
                    };
                    boolean enabled = obj.has("enabled") && obj.get("enabled").getAsBoolean();
                    HideArmorManager.setRemotePlayerHideArmor(user, slot, enabled);
                } else if ("modelScale".equalsIgnoreCase(function)) {
                    if (!user.isBlank()) {
                        handleModelAppearance(user, obj, self);
                    }
                }
                return;
            }

            if ("player_join".equalsIgnoreCase(type)) {
                String user = obj.has("username") ? obj.get("username").getAsString() : "Unknown";
                String rank = obj.has("rank") ? obj.get("rank").getAsString() : "";
                String formattedRank = formatRankWithBrackets(rank);
                IrcGlowManager.addPlayer(user);
                ChatNotifier.sendInChatScreen("§e[IRC] " + (formattedRank.isEmpty() ? "" : formattedRank + " ") + "§f" + user + " §a加入了 IRC!");
                return;
            }

            if ("player_leave".equalsIgnoreCase(type)) {
                String user = obj.has("username") ? obj.get("username").getAsString() : "Unknown";
                String senderUuid = obj.has("senderId") ? obj.get("senderId").getAsString() : "";

                HideArmorManager.setRemotePlayerHideArmor(user, false);
                PlayerCustomizationManager.setRemoteModelAppearance(user, ModelAppearance.DEFAULT);
                IrcGlowManager.removePlayer(user);
                IrcCapeManager.handlePlayerLeave(senderUuid, user);

                ChatNotifier.sendInChatScreen("§7[IRC] 玩家 §f" + user + " §7退出了 IRC");
                return;
            }

            if ("online_list".equalsIgnoreCase(type)) {
                int count = obj.has("count") ? obj.get("count").getAsInt() : 0;
                JsonArray array = obj.getAsJsonArray("players");
                List<String> list = new ArrayList<>();
                if (array != null) {
                    for (JsonElement el : array) {
                        list.add(el.getAsString());
                    }
                }

                IrcGlowManager.setOnlinePlayers(list);
                boolean isFromGui = ModuleManager.updateOnlinePlayers(list);
                if (isFromGui) {
                    return;
                }
                ChatNotifier.sendInChatScreen("§6===== [IRC 在线玩家 (" + count + "人)] =====");
                ChatNotifier.sendInChatScreen("§f" + (list.isEmpty() ? "§7暂无其他在线玩家" : String.join("§7, §f", list)));
                return;
            }


            if ("cape_check_result".equalsIgnoreCase(type)) {
                String hash = obj.has("hash") ? obj.get("hash").getAsString() : "";
                boolean exists = obj.has("exists") && obj.get("exists").getAsBoolean();
                IrcCapeManager.handleCheckResult(hash, exists);
                return;
            }

            if ("cape_sync".equalsIgnoreCase(type)) {
                String senderUuid = obj.has("senderId") ? obj.get("senderId").getAsString() : "";
                String username = obj.has("username") ? obj.get("username").getAsString() : "";
                String hash = obj.has("hash") ? obj.get("hash").getAsString() : "";
                String fileName = obj.has("fileName") ? obj.get("fileName").getAsString() : "";

                if (username.isBlank() || username.equalsIgnoreCase(mc.getUser().getName())) {
                    return;
                }

                IrcCapeManager.handleRemoteCapeSync(senderUuid, username, hash, fileName);
                return;
            }
            if ("cape_data".equalsIgnoreCase(type)) {
                String hash = obj.has("hash") ? obj.get("hash").getAsString() : "";
                String fileName = obj.has("fileName") ? obj.get("fileName").getAsString() : "";
                String data = obj.has("data") ? obj.get("data").getAsString() : "";
                IrcCapeManager.handleIncomingCapeData(hash, fileName, data);
                return;
            }

            if ("share".equalsIgnoreCase(type) || "invite".equalsIgnoreCase(type)) {
                String target = obj.has("target") ? obj.get("target").getAsString() : "";
                String currentName = mc.getUser().getName();

                if (target.equalsIgnoreCase(currentName)) {
                    String sender = obj.has("username") ? obj.get("username").getAsString() : "某玩家";
                    String shareType = obj.has("shareType") ? obj.get("shareType").getAsString() : "custom";

                    String rawData = "";
                    if (obj.has("data")) {
                        JsonElement dataElem = obj.get("data");
                        if (dataElem.isJsonObject()) {
                            JsonObject dataObj = dataElem.getAsJsonObject();
                            if ("config".equalsIgnoreCase(shareType)) {
                                rawData = dataObj.toString();
                            } else if (dataObj.has("content")) {
                                rawData = dataObj.get("content").getAsString();
                            } else {
                                rawData = dataObj.toString();
                            }
                        } else {
                            rawData = dataElem.getAsString();
                        }
                    }

                    ShareModule.PendingShare pending = new ShareModule.PendingShare();
                    pending.sender = sender;
                    pending.type = type;
                    pending.shareType = shareType;
                    pending.rawData = rawData;
                    ShareModule.currentPending = pending;

                    String typeDesc = switch (shareType.toLowerCase()) {
                        case "config" -> "config";
                        case "ns" -> "NameStyle";
                        case "ms" -> "MessageStyle";
                        case "channel" -> "channel invite";
                        default -> "分享内容";
                    };

                    MutableComponent chatMsg = Component.literal("§6[IRC] 收到来自 §e" + sender + " §6的 §b[" + typeDesc + "]§6！ ");

                    MutableComponent clickActionComp = Component.literal("§e§l§n[点击查看 / 导入]§r")
                            .setStyle(Style.EMPTY
                                    .withColor(0xFFE082)
                                    .withUnderlined(true)
                                    .withBold(true)
                                    .withClickEvent(new ClickEvent.RunCommand("/irc share open"))
                                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("§a点击打开导入菜单"))));

                    chatMsg.append(clickActionComp);
                    ChatNotifier.sendInChatScreen(chatMsg);
                }
                return;
            }

            if (obj.has("type") && "play".equalsIgnoreCase(obj.get("type").getAsString())) {
                String target = obj.has("target") ? obj.get("target").getAsString() : "";
                String currentName = mc.getUser().getName();

                if (target.equalsIgnoreCase(currentName) || target.equalsIgnoreCase("@all")) {
                    String sender = obj.has("username") ? obj.get("username").getAsString() : "Unknown";
                    String item = obj.has("item") ? obj.get("item").getAsString() : "minecraft:totem_of_undying";
                    triggerTotemEffect(sender, item);
                }
                return;
            }

            if (obj.has("type") && "play_fail".equalsIgnoreCase(obj.get("type").getAsString())) {
                String target = obj.has("target") ? obj.get("target").getAsString() : "";
                String currentName = mc.getUser().getName();
                if (target.equalsIgnoreCase(currentName)) {
                    String receiver = obj.has("username") ? obj.get("username").getAsString() : "对方";
                    String reason = obj.has("reason") ? obj.get("reason").getAsString() : "未知错误";
                    ChatNotifier.sendInChatScreen("§c[IRC] 玩家 §f" + receiver + " §c播放失败: §e" + reason);
                }
                return;
            }

            if (mc.player != null && senderId.equals(mc.player.getStringUUID())) {
                return;
            }

            String username = obj.has("username") ? obj.get("username").getAsString() : "Unknown";
            String rank = obj.has("rank") ? obj.get("rank").getAsString() : "";
            String nameStyle = obj.has("namestyle") ? obj.get("namestyle").getAsString() : "";
            String chatStyle = obj.has("chatstyle") ? obj.get("chatstyle").getAsString() : "";
            String content = obj.has("content") ? obj.get("content").getAsString() : "";
            String channel = obj.has("channel") ? obj.get("channel").getAsString() : "";
            String prefix = obj.has("prefix") ? obj.get("prefix").getAsString() : "";
            String suffix = obj.has("suffix") ? obj.get("suffix").getAsString() : "";

            if (obj.has("svg") && !obj.get("svg").isJsonNull() && SvgInChatModule.enabled()) {
                SvgChatRenderer.MESSAGES.receive(() -> SvgMessage.read(content, obj),
                        message -> displayFormattedMessage(channel, rank, nameStyle, username, chatStyle,
                                content, prefix, suffix, message));
            } else {
                displayFormattedMessage(channel, rank, nameStyle, username, chatStyle, content, prefix, suffix);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void handlePlayerTyping(String username, boolean isTyping) {
        String noticeKey = "typing_" + username.toLowerCase(Locale.ROOT);

        ScheduledFuture<?> oldTask = TYPING_TIMEOUT_TASKS.remove(noticeKey);
        if (oldTask != null && !oldTask.isDone()) {
            oldTask.cancel(false);
        }

        if (isTyping) {
            DynamicIslandRenderer.setCustomNotice(noticeKey, "§b" + username + " §7正在输入...");

            ScheduledFuture<?> timeoutTask = TYPING_TIMEOUT_EXECUTOR.schedule(() -> {
                DynamicIslandRenderer.removeCustomNotice(noticeKey);
                TYPING_TIMEOUT_TASKS.remove(noticeKey);
            }, 25, TimeUnit.SECONDS);

            TYPING_TIMEOUT_TASKS.put(noticeKey, timeoutTask);
        } else {
            DynamicIslandRenderer.removeCustomNotice(noticeKey);
        }
    }

    private record ParsedBroadcast(String body, BroadcastProtocol.Listing listing) {
        static ParsedBroadcast parse(boolean hasChannel, String content) {
            String raw = content != null ? content : "";
            var listing = hasChannel ? null : BroadcastProtocol.listing(me.cookie.kwrg.util.skyblock.HypixelText.strip(raw));
            return new ParsedBroadcast(listing != null ? BroadcastProtocol.display(raw) : raw, listing);
        }
    }

    private record FormattedMessage(List<ChatNotifier.AnimatedSegment> segments, int bodyIndex, String body) {}

    public static List<ChatNotifier.AnimatedSegment> buildFormattedSegments(String channel, String rank, String nameStyle, String username,
                                                                            String chatStyle, String content, String prefix, String suffix) {
        boolean hasChannel = channel != null && !channel.isBlank();
        return buildFormatted(channel, hasChannel, rank, nameStyle, username, chatStyle,
                ParsedBroadcast.parse(hasChannel, content), prefix, suffix).segments();
    }

    private static FormattedMessage buildFormatted(String channel, boolean hasChannel, String rank, String nameStyle, String username,
                                                   String chatStyle, ParsedBroadcast parsed, String prefix, String suffix) {
        List<ChatNotifier.AnimatedSegment> segments = new ArrayList<>();

        if (hasChannel) {
            String cleanChannel = channel.trim();
            if (cleanChannel.startsWith("#")) {
                cleanChannel = cleanChannel.substring(1);
            }
            segments.add(new ChatNotifier.AnimatedSegment("§b#" + cleanChannel + "§r", "", true));
        }

        String formattedRank = formatRankWithBrackets(rank);
        if (!formattedRank.isEmpty()) {
            segments.add(new ChatNotifier.AnimatedSegment(formattedRank + " ", "", true));
        } else if (hasChannel) {
            segments.add(new ChatNotifier.AnimatedSegment(" ", "", true));
        }

        segments.add(new ChatNotifier.AnimatedSegment(username, nameStyle, false));
        segments.add(new ChatNotifier.AnimatedSegment(" §7: §r", "", true));

        String body = parsed.body();
        if (prefix != null && !prefix.isEmpty()) {
            segments.add(new ChatNotifier.AnimatedSegment(prefix, "", true));
        }
        int bodyIndex = segments.size();
        segments.add(new ChatNotifier.AnimatedSegment(body, chatStyle, false));
        if (suffix != null && !suffix.isEmpty()) {
            segments.add(new ChatNotifier.AnimatedSegment(suffix, "", true));
        }

        ChatWaypointManager.appendButton(segments, body, rank, username);
        if (parsed.listing() != null) BroadcastManager.appendButton(segments, parsed.listing(), username);
        return new FormattedMessage(segments, bodyIndex, body);
    }

    public static void displayFormattedMessage(String channel, String rank, String nameStyle, String username,
                                               String chatStyle, String content, String prefix, String suffix) {
        // 仅在前面还有待解码的图片时延后正文，避免后发文字越过图片。
        SvgChatRenderer.MESSAGES.ready(() -> displayFormattedMessage(channel, rank, nameStyle, username, chatStyle,
                content, prefix, suffix, null));
    }

    static void displayLocalMessage(String channel, String rank, String nameStyle, String username,
                                    String chatStyle, String prefix, String suffix, SvgMessage message) {
        SvgChatRenderer.MESSAGES.ready(() -> displayFormattedMessage(channel, rank, nameStyle, username, chatStyle,
                message.content(), prefix, suffix, message));
    }

    private static void displayFormattedMessage(String channel, String rank, String nameStyle, String username,
                                                String chatStyle, String content, String prefix, String suffix, SvgMessage message) {
        boolean hasChannel = channel != null && !channel.isBlank();
        boolean hasImages = message != null && !message.images().isEmpty() && SvgInChatModule.enabled();
        ParsedBroadcast parsed = hasImages
                ? new ParsedBroadcast(content != null ? content : "", null)
                : ParsedBroadcast.parse(hasChannel, content);
        FormattedMessage formatted = buildFormatted(channel, hasChannel, rank, nameStyle, username, chatStyle, parsed, prefix, suffix);

        if (!hasImages) {
            ChatNotifier.sendAnimatedInChatScreen(formatted.segments());
        } else {
            SvgChatRenderer.sendMessage(message, formatted.segments(), formatted.bodyIndex());
        }
        ChatModule.playConfiguredSound();

        for (String target : ImportantPlayerModule.CONFIG.get().importantPlayers) {
            if (target.equalsIgnoreCase(username)) {
                showImportantTitle(rank, nameStyle, username, chatStyle, formatted.body());
                break;
            }
        }
    }

    private static void triggerTotemEffect(String sender, String rawItemId) {
        if (rawItemId.startsWith("http://") || rawItemId.startsWith("https://")) {
            TotemAnimationManager.playUrlEffect(sender, rawItemId);
            return;
        }

        if (SkyblockItemHelper.isSkyblockItem(rawItemId)) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.player == null) return;
                ItemStack itemStack = SkyblockItemHelper.resolve(rawItemId);
                mc.gameRenderer.displayItemActivation(itemStack);
                mc.player.playSound(SoundEvents.TOTEM_USE, 1.0F, 1.0F);

                if (!Objects.equals(sender, "server ") && !Objects.equals(sender, "控制台管理员")) {
                    ChatNotifier.sendInChatScreen("§6[IRC] §e" + sender + " §a向你触发了图腾激活效果！(§f" + itemStack.getHoverName().getString() + "§a)");
                }
            });
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player == null || mc.gameRenderer == null) return;

            String fullId = rawItemId.contains(":") ? rawItemId : "minecraft:" + rawItemId;
            Identifier id = Identifier.tryParse(fullId);

            Optional<Item> optionalItem = (id == null)
                    ? Optional.empty()
                    : BuiltInRegistries.ITEM.getOptional(id);

            if (optionalItem.isEmpty() || (optionalItem.get() == Items.AIR && !fullId.equals("minecraft:air"))) {
                String errorReason = "未知的物品 " + rawItemId;
                ChatNotifier.sendInChatScreen("§c[IRC] 收到来自 §e" + sender + " §c的未知物品: §e" + rawItemId);
                IrcClient.sendPlayFail(sender, rawItemId, errorReason);
                return;
            }

            Item item = optionalItem.get();
            ItemStack itemStack = new ItemStack(item);

            mc.gameRenderer.displayItemActivation(itemStack);
            mc.player.playSound(SoundEvents.TOTEM_USE, 1.0F, 1.0F);
            ChatNotifier.sendInChatScreen("§6[IRC] §e" + sender + " §a向你触发了图腾激活效果！(§f" + item.getName(itemStack).getString() + "§a)");
        });
    }

    private static void showImportantTitle(String rank, String nameStyle, String username, String chatStyle, String content) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            mc.gui.hud.setTimes(8, 35, 8);

            MutableComponent title = Component.empty();
            String formattedRank = formatRankWithBrackets(rank);
            if (!formattedRank.isEmpty()) {
                title.append(Component.literal(formattedRank + " "));
            }
            title.append(ColorUtil.applyStyle(username, nameStyle));
            mc.gui.hud.setTitle(title);

            Component subtitle = ColorUtil.applyStyle(content, chatStyle);
            mc.gui.hud.setSubtitle(subtitle);

            ImportantTitleManager.start(rank, nameStyle, username, chatStyle, content);
        });
    }

    public static class ImportantTitleManager {
        private static String rank = "";
        private static String nameStyle = "";
        private static String username = "";
        private static String chatStyle = "";
        private static String content = "";
        private static boolean isShowing = false;

        public static void start(String r, String ns, String u, String cs, String c) {
            rank = r;
            nameStyle = ns;
            username = u;
            chatStyle = cs;
            content = c;
            isShowing = true;
        }

        public static void stop() {
            isShowing = false;
        }

        public static boolean isShowing() {
            return isShowing;
        }

        public static Component getAnimatedTitle() {
            MutableComponent title = Component.empty();
            String formattedRank = formatRankWithBrackets(rank);
            if (!formattedRank.isEmpty()) {
                title.append(Component.literal(formattedRank + " "));
            }
            title.append(ColorUtil.applyStyle(username, nameStyle));
            return title;
        }

        public static Component getAnimatedSubtitle() {
            return ColorUtil.applyStyle(content, chatStyle);
        }
    }

}
