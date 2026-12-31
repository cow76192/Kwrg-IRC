package me.cookie.kwrg.module.modules.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.DropdownPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.gui.util.FontManagerHelper;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.module.modules.functions.ChannelModule;
import me.cookie.kwrg.module.modules.style.FontModule;
import me.cookie.kwrg.module.modules.style.MessageStyleModule;
import me.cookie.kwrg.module.modules.style.NameStyleModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.SafePaths;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ShareModule extends Module {

    public static class PendingShare {
        public String sender;
        public String type;       // "share" 或 "invite"
        public String shareType;  // "config", "ns", "ms", "channel"
        public String rawData;    // 样式文本、频道名或配置 json
    }

    public static PendingShare currentPending = null;

    public ShareModule() {
        super("share", Category.CONFIG, PanelItemComponent.ItemType.TRIGGER);
    }

    @Override
    public void onExecute() {}

    public static void openShareGui() {
        me.cookie.kwrg.gui.IrcScreen.openDirectToModule("config", "share");
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        ModuleManager.setPendingGuiQuery(true);
        try {
            IrcClient.queryOnline();
        } catch (Throwable ignored) {}

        if (currentPending != null) {
            renderImportConfirmUI(panel, currentPending);
        } else {
            renderSenderPipelineUI(panel);
        }
    }

    private static class SenderState {
        String selectedCategory = "";
        String payload = "";
        String targetPlayer = "";
    }

    private void renderSenderPipelineUI(TertiaryPanelComponent panel) {
        SenderState state = new SenderState();
        panel.clearChildren();
        panel.child(TextInfoPaneComponent.header("分享与邀请"));

        DropdownPaneComponent[] catHolder = new DropdownPaneComponent[1];
        DropdownPaneComponent catPane = new DropdownPaneComponent(
                () -> state.selectedCategory.isEmpty() ? "选择分享类型..." : "类型: " + state.selectedCategory.toUpperCase(),
                () -> List.of(
                        new PanelItemComponent("config", () -> {
                            state.selectedCategory = "config";
                            state.payload = "";
                            state.targetPlayer = "";
                            catHolder[0].close(() -> rebuildAfterCategory(panel, catHolder[0], state, true));
                        }),
                        new PanelItemComponent("NameStyle", () -> {
                            state.selectedCategory = "ns";
                            state.payload = NameStyleModule.CONFIG.get().namestyle;
                            state.targetPlayer = "";
                            catHolder[0].close(() -> rebuildAfterCategory(panel, catHolder[0], state, true));
                        }),
                        new PanelItemComponent("MessageStyle", () -> {
                            state.selectedCategory = "ms";
                            state.payload = MessageStyleModule.CONFIG.get().chatstyle;
                            state.targetPlayer = "";
                            catHolder[0].close(() -> rebuildAfterCategory(panel, catHolder[0], state, true));
                        }),
                        new PanelItemComponent("channel", () -> {
                            state.selectedCategory = "channel";
                            state.payload = "";
                            state.targetPlayer = "";
                            catHolder[0].close(() -> rebuildAfterCategory(panel, catHolder[0], state, true));
                        })
                )
        );
        catHolder[0] = catPane;
        panel.child(catPane);
    }

    private void rebuildAfterCategory(TertiaryPanelComponent panel, DropdownPaneComponent catPane,
                                      SenderState state, boolean autoOpenNext) {
        panel.clearAfter(catPane);
        if (state.selectedCategory.isEmpty()) return;

        if ("config".equals(state.selectedCategory) || "channel".equals(state.selectedCategory)) {
            DropdownPaneComponent[] payloadHolder = new DropdownPaneComponent[1];
            DropdownPaneComponent payloadPane = new DropdownPaneComponent(
                    () -> {
                        String payloadLabel = "config".equals(state.selectedCategory) ? "选择配置文件" : "选择邀请频道";
                        return state.payload.isEmpty() ? payloadLabel + "..." : "目标: " + state.payload;
                    },
                    () -> {
                        List<PanelItemComponent> items = new ArrayList<>();
                        if ("config".equals(state.selectedCategory)) {
                            List<String> configs = IrcConfig.listExistingProfiles();
                            configs.removeIf(cfg -> "default".equalsIgnoreCase(cfg));
                            if (configs.isEmpty()) {
                                items.add(new PanelItemComponent("暂无自定义配置"));
                            } else {
                                for (String cfg : configs) {
                                    items.add(new PanelItemComponent(cfg, () -> {
                                        state.payload = cfg;
                                        state.targetPlayer = "";
                                        payloadHolder[0].close(() -> rebuildPlayerPicker(panel, payloadHolder[0], state, true));
                                    }));
                                }
                            }
                        } else {
                            List<String> channels = ChannelModule.CONFIG.get().savedChannels;
                            if (channels != null && !channels.isEmpty()) {
                                for (String ch : channels) {
                                    items.add(new PanelItemComponent("#" + ch, () -> {
                                        state.payload = ch;
                                        state.targetPlayer = "";
                                        payloadHolder[0].close(() -> rebuildPlayerPicker(panel, payloadHolder[0], state, true));
                                    }));
                                }
                            } else {
                                items.add(new PanelItemComponent("暂无已保存频道"));
                            }
                        }
                        return items;
                    }
            );
            payloadHolder[0] = payloadPane;
            panel.child(payloadPane);
            if (autoOpenNext) {
                payloadPane.open();
            } else if (!state.payload.isEmpty()) {
                rebuildPlayerPicker(panel, payloadPane, state, false);
            }
            return;
        }

        rebuildPlayerPicker(panel, catPane, state, autoOpenNext);
    }

    private void rebuildPlayerPicker(TertiaryPanelComponent panel, DropdownPaneComponent anchor,
                                     SenderState state, boolean autoOpen) {
        panel.clearAfter(anchor);

        DropdownPaneComponent[] playerHolder = new DropdownPaneComponent[1];
        DropdownPaneComponent playerPickerPane = new DropdownPaneComponent(
                () -> !state.targetPlayer.isEmpty() ? "目标玩家: " + state.targetPlayer : "选择目标玩家...",
                () -> {
                    List<PanelItemComponent> items = new ArrayList<>();
                    List<String> onlineList = ModuleManager.getCachedOnlinePlayers();
                    if (onlineList == null || onlineList.isEmpty()) {
                        items.add(new PanelItemComponent("暂无在线玩家"));
                    } else {
                        String self = Minecraft.getInstance().getUser().getName();
                        for (String player : onlineList) {
                            if (player.equalsIgnoreCase(self)) continue;
                            items.add(new PanelItemComponent(
                                    player,
                                    PanelItemComponent.ItemType.TRIGGER,
                                    (btn, click) -> {
                                        state.targetPlayer = player;
                                        playerHolder[0].close(() -> rebuildSendAction(panel, playerHolder[0], state));
                                    },
                                    null,
                                    () -> player.equalsIgnoreCase(state.targetPlayer)
                            ));
                        }
                        if (items.isEmpty()) {
                            items.add(new PanelItemComponent("暂无在线玩家"));
                        }
                    }
                    return items;
                }
        );
        playerHolder[0] = playerPickerPane;
        panel.child(playerPickerPane);

        if (autoOpen) {
            playerPickerPane.open();
        } else if (!state.targetPlayer.isEmpty()) {
            rebuildSendAction(panel, playerPickerPane, state);
        }
    }

    private void rebuildSendAction(TertiaryPanelComponent panel, DropdownPaneComponent playerPickerPane, SenderState state) {
        panel.clearAfter(playerPickerPane);
        if (state.targetPlayer.isEmpty()) return;
        panel.child(new PanelItemComponent(
                "✔ 发送给: " + state.targetPlayer,
                () -> executeSend(state, state.targetPlayer)
        ).withSpawnAnimation());
    }

    private static void executeSend(SenderState state, String targetPlayer) {
        if (targetPlayer == null || targetPlayer.isBlank()) {
            ChatNotifier.send("§c[Share] 请先指定目标接收玩家！", NotificationType.WARN);
            return;
        }

        switch (state.selectedCategory) {
            case "config" -> {
                if ("default".equalsIgnoreCase(state.payload)) {
                    ChatNotifier.send("§c[Share] default 默认配置不可分享！",NotificationType.WARN);
                    return;
                }
                try {
                    JsonObject obj = IrcConfig.readProfileBundle(state.payload);
                    if (obj != null) {
                        obj.addProperty("__profileName", state.payload);

                        if (obj.has("guiFont")) {
                            String fontFile = obj.get("guiFont").getAsString();
                            if (fontFile != null && !fontFile.isBlank() && !FontManagerHelper.DEFAULT_FONT.equalsIgnoreCase(fontFile)) {
                                Path fontPath = SafePaths.resolveUnder(IrcConfig.getFontDir(), fontFile);
                                String fontHash = fontPath == null ? "" : FontManagerHelper.calculateFileHash(fontPath);
                                if (!fontHash.isEmpty()) {
                                    obj.addProperty("__fontHash", fontHash);
                                }
                            }
                        }

                        IrcClient.sendShare(targetPlayer, "share", "config", obj);
                        ChatNotifier.send("§a[Share] 已向 §f" + targetPlayer + " §a发送配置: §e" + state.payload, NotificationType.SUCCESS);
                    }
                } catch (Exception e) {
                    ChatNotifier.send("§c[Share] 读取配置文件失败: " + e.getMessage(), NotificationType.ERR);
                }
            }
            case "ns" -> {
                String ns = NameStyleModule.CONFIG.get().namestyle;
                IrcClient.sendShare(targetPlayer, "share", "ns", ns);
                ChatNotifier.send("§a[Share] 已向 §f" + targetPlayer + " §a发送 NameStyle 样式", NotificationType.SUCCESS);
            }
            case "ms" -> {
                String ms = MessageStyleModule.CONFIG.get().chatstyle;
                IrcClient.sendShare(targetPlayer, "share", "ms", ms);
                ChatNotifier.send("§a[Share] 已向 §f" + targetPlayer + " §a发送 MessageStyle 样式", NotificationType.SUCCESS);
            }
            case "channel" -> {
                IrcClient.sendInvite(targetPlayer, "channel", state.payload);
                ChatNotifier.send("§a[Share] 已向 §f" + targetPlayer + " §a发送频道邀请: §b#" + state.payload, NotificationType.SUCCESS);
            }
        }
    }

    public static void renderImportConfirmUI(TertiaryPanelComponent panel, PendingShare pending) {
        panel.clearChildren();

        String typeDesc = switch (pending.shareType.toLowerCase()) {
            case "config" -> "Config";
            case "ns" -> "NameStyle";
            case "ms" -> "MessageStyle";
            case "channel" -> "Channel invite";
            default -> "分享内容";
        };

        panel.child(TextInfoPaneComponent.header("确认导入请求"));

        panel.child(new TextInfoPaneComponent(
                "来自玩家",
                () -> Component.literal("§e" + pending.sender),
                false
        ));

        panel.child(new TextInfoPaneComponent(
                "分享类型",
                () -> Component.literal("§b" + typeDesc),
                false
        ));

        String cleanData = unwrapDataString(pending.rawData);

        if ("ns".equalsIgnoreCase(pending.shareType) || "ms".equalsIgnoreCase(pending.shareType)) {
            String sample = "ns".equalsIgnoreCase(pending.shareType) ? pending.sender : "Hello Kwrg IRC~";
            panel.child(new TextInfoPaneComponent(
                    "效果 (点击复制)",
                    () -> ColorUtil.applyStyle(sample, cleanData),
                    () -> {
                        Minecraft.getInstance().keyboardHandler.setClipboard(cleanData);
                        ChatNotifier.send("§a[IRC] 已复制该样式: §f" + cleanData, NotificationType.SUCCESS);
                    }
            ));
        } else if ("channel".equalsIgnoreCase(pending.shareType)) {
            panel.child(new TextInfoPaneComponent(
                    "目标频道",
                    () -> Component.literal("§b#" + cleanData),
                    false
            ));
        } else if ("config".equalsIgnoreCase(pending.shareType)) {
            String profileName = "分享配置";
            String fontStatus = "默认字体";
            try {
                JsonObject obj = JsonParser.parseString(pending.rawData).getAsJsonObject();
                if (obj.has("__profileName")) {
                    profileName = obj.get("__profileName").getAsString();
                }
                if (obj.has("__fontHash")) {
                    String hash = obj.get("__fontHash").getAsString();
                    String matched = FontManagerHelper.findFontByHash(hash);
                    fontStatus = (matched != null) ? "§a匹配成功 (" + matched + ")" : "§c本地缺失 (跳过)";
                }
            } catch (Exception ignored) {}

            String finalProfileName = profileName;
            String finalFontStatus = fontStatus;

            panel.child(new TextInfoPaneComponent(
                    "配置名称",
                    () -> Component.literal("§6" + finalProfileName),
                    false
            ));
            panel.child(new TextInfoPaneComponent(
                    "字体检测",
                    () -> Component.literal(finalFontStatus),
                    false
            ));
        }

        panel.child(new PanelItemComponent(
                "✔ 确认导入 / 加入",
                () -> {
                    executeImport(pending);
                    currentPending = null;
                    panel.clearChildren();
                    ((ShareModule) ModuleManager.getModule("share")).renderSenderPipelineUI(panel);
                }
        ).withSpawnAnimation());

        panel.child(new PanelItemComponent(
                "✖ 忽略 / 拒绝",
                () -> {
                    ChatNotifier.send("§e[Share] 已忽略来自 §f" + pending.sender + " §e的分享", NotificationType.INFO);
                    currentPending = null;
                    panel.clearChildren();
                    ((ShareModule) ModuleManager.getModule("share")).renderSenderPipelineUI(panel);
                }
        ).withSpawnAnimation());
    }

    private static String unwrapDataString(String raw) {
        if (raw == null) return "";
        String clean = raw.trim();
        if (clean.startsWith("{") && clean.contains("\"content\"")) {
            try {
                JsonObject obj = JsonParser.parseString(clean).getAsJsonObject();
                if (obj.has("content")) {
                    return obj.get("content").getAsString();
                }
            } catch (Exception ignored) {}
        }
        return clean;
    }

    private static void executeImport(PendingShare pending) {
        String cleanData = unwrapDataString(pending.rawData);

        switch (pending.shareType.toLowerCase()) {
            case "ns" -> {
                NameStyleModule.CONFIG.get().namestyle = cleanData;
                IrcConfig.save();
                ChatNotifier.send("§a[Share] 已成功导入 NameStyle: §f" + cleanData, NotificationType.SUCCESS);
            }
            case "ms" -> {
                MessageStyleModule.CONFIG.get().chatstyle = cleanData;
                IrcConfig.save();
                ChatNotifier.send("§a[Share] 已成功导入 MessageStyle: §f" + cleanData, NotificationType.SUCCESS);
            }
            case "channel" -> {
                String ch = cleanData.replace("#", "").trim();
                ChannelModule.Settings cfg = ChannelModule.CONFIG.get();
                if (!cfg.savedChannels.contains(ch)) {
                    cfg.savedChannels.add(ch);
                }
                cfg.currentChannel = ch;
                cfg.channelEnabled = true;
                IrcConfig.save();
                IrcClient.sendChannelSync(ch, true, cfg.savedChannels);
                ChatNotifier.send("§a[Share] 已成功接受邀请并加入频道: §b#" + ch, NotificationType.SUCCESS);
            }
            case "config" -> {
                try {
                    JsonObject obj = JsonParser.parseString(pending.rawData).getAsJsonObject();
                    String name = obj.has("__profileName") ? obj.get("__profileName").getAsString() : "shared_" + pending.sender;
                    obj.remove("__profileName");

                    String fontHash = obj.has("__fontHash") ? obj.get("__fontHash").getAsString() : null;
                    obj.remove("__fontHash");

                    IrcConfig imported = IrcConfig.parse(obj);
                    FontModule.Settings font = imported.settings(FontModule.CONFIG);

                    boolean fontMatched = true;
                    String originalFont = font.guiFont;

                    if (originalFont != null && !originalFont.isBlank() && !FontManagerHelper.DEFAULT_FONT.equalsIgnoreCase(originalFont)) {
                        if (fontHash != null && !fontHash.isBlank()) {
                            String localMatchedFont = FontManagerHelper.findFontByHash(fontHash);
                            if (localMatchedFont != null) {
                                font.guiFont = localMatchedFont;
                            } else {
                                fontMatched = false;
                                font.guiFont = FontModule.CONFIG.get().guiFont;
                            }
                        } else {
                            Path localPath = SafePaths.resolveUnder(IrcConfig.getFontDir(), originalFont);
                            if (localPath == null || !Files.exists(localPath)) {
                                fontMatched = false;
                                font.guiFont = FontModule.CONFIG.get().guiFont;
                            }
                        }
                    }

                    IrcConfig.importProfile(name, imported);

                    if (fontMatched) {
                        if (font.guiFont != null && !FontManagerHelper.DEFAULT_FONT.equalsIgnoreCase(font.guiFont)) {
                            FontManagerHelper.applyFont(font.guiFont);
                        }
                        ChatNotifier.send("§a[Share] 配置文件 §e" + name + ".json §a导入并加载成功！", NotificationType.SUCCESS);
                    } else {
                        ChatNotifier.send("§e[Share] 配置已导入，但未在本地 font 文件夹找到匹配的字体文件 (哈希不匹配)，已跳过字体加载！", NotificationType.WARN);
                    }
                } catch (Exception e) {
                    ChatNotifier.send("§c[Share] 导入配置文件失败: " + e.getMessage(), NotificationType.ERR);
                }
            }
        }
    }
}
