package me.cookie.kwrg.module.modules.functions;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.PlayerFinderManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

public class ImportantPlayerModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public boolean importantPlayer = true;
        public List<String> importantPlayers = new ArrayList<>();

        private void sanitize() {
            if (importantPlayers == null) importantPlayers = new ArrayList<>();
        }
    }

    private String currentInputText = "";
    private boolean isOnlinePickerOpen = false;

    public ImportantPlayerModule() {
        super("importantPlayer", Category.FUNCTIONS, PanelItemComponent.ItemType.TOGGLE, () -> CONFIG.get().importantPlayer, CONFIG);
    }

    @Override
    public void onExecute() {
        Settings config = CONFIG.get();
        config.importantPlayer = !config.importantPlayer;
        IrcConfig.save();
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        ModuleManager.setPendingGuiQuery(true);
        try {
            IrcClient.queryOnline();
        } catch (Throwable ignored) {}

        renderImportantPlayersUI(panel, null);
    }

    public void renderImportantPlayersUI(TertiaryPanelComponent panel, String newlyAddedPlayer) {
        panel.clearChildren();

        TextInputPaneComponent inputPane = new TextInputPaneComponent("输入名称 (回车添加 / 右键选在线)...", player -> {
            String clean = player.trim();
            if (!clean.isEmpty()) {
                toggleImportantWithGui(clean);
                this.currentInputText = "";
                this.isOnlinePickerOpen = false;
                renderImportantPlayersUI(panel, clean);
            }
        });

        inputPane.setText(this.currentInputText);
        inputPane.onTextChanged(text -> this.currentInputText = text);

        inputPane.onRightClick(() -> {
            this.isOnlinePickerOpen = !this.isOnlinePickerOpen;
            renderImportantPlayersUI(panel, null);
        });

        panel.child(inputPane);

        if (this.isOnlinePickerOpen) {
            List<String> onlineList = ModuleManager.getCachedOnlinePlayers();
            if (onlineList == null || onlineList.isEmpty()) {
                panel.child(new PanelItemComponent("暂无在线玩家").withSpawnAnimation());
            } else {
                for (String onlinePlayer : onlineList) {
                    panel.child(new PanelItemComponent(
                            onlinePlayer,
                            PanelItemComponent.ItemType.TRIGGER,
                            () -> {
                                this.currentInputText = onlinePlayer;
                                this.isOnlinePickerOpen = false;
                                toggleImportantWithGui(onlinePlayer);
                                renderImportantPlayersUI(panel, onlinePlayer);
                            },
                            null,
                            () -> onlinePlayer.equalsIgnoreCase(this.currentInputText)
                    ).withSpawnAnimation());
                }
            }
        }

        panel.child(TextInfoPaneComponent.header("当前关注玩家 (Shift+左键取关)"));

        List<String> list = CONFIG.get().importantPlayers;
        if (list == null || list.isEmpty()) {
            panel.child(new PanelItemComponent("暂无关注玩家"));
        } else {
            for (String p : new ArrayList<>(list)) {
                PanelItemComponent item = new PanelItemComponent(
                        p,
                        PanelItemComponent.ItemType.TOGGLE,
                        (btn, click) -> {
                            boolean isShiftDown = (click.modifiers() & InputConstants.MOD_SHIFT) != 0 || click.hasShiftDown();
                            if (isShiftDown) {
                                btn.dismiss(() -> {
                                    toggleImportantWithGui(p);
                                    renderImportantPlayersUI(panel, null);
                                });
                            } else {
                                Minecraft.getInstance().keyboardHandler.setClipboard(p);
                                ChatNotifier.send("§e[IRC] 已复制 §f" + p + " §e| 按住 §cShift+左键 §e可取消关注", NotificationType.SUCCESS);
                            }
                        },
                        null,
                        () -> true
                );

                if (newlyAddedPlayer != null && p.equalsIgnoreCase(newlyAddedPlayer)) {
                    item.withSpawnAnimation();
                }

                panel.child(item);
            }
        }
    }

    private static final String SAVE_FAILED_MESSAGE = "§c[IRC] 关注名单未改动，写入配置文件失败。";

    private record ToggleResult(boolean removed, boolean saved) {
    }

    private static String toggleSuccessMessage(boolean removed, String player) {
        return removed
                ? "§e[IRC] 已将玩家 §f" + player + " §e从关注名单中移除。"
                : "§a[IRC] 已将玩家 §f" + player + " §a添加到关注名单!";
    }

    private static void toggleImportantWithGui(String player) {
        ToggleResult result = applyImportantPlayerToggle(player);
        if (!result.saved()) {
            ChatNotifier.send(SAVE_FAILED_MESSAGE, NotificationType.ERR);
            return;
        }
        ChatNotifier.send(toggleSuccessMessage(result.removed(), player), NotificationType.INFO);
    }

    private static ToggleResult applyImportantPlayerToggle(String player) {
        Settings config = CONFIG.get();
        if (config.importantPlayers == null) config.importantPlayers = new ArrayList<>();

        var snapshot = new ArrayList<>(config.importantPlayers);
        boolean removed = config.importantPlayers.removeIf(p -> p.equalsIgnoreCase(player));
        if (!removed) {
            config.importantPlayers.add(player);
        }

        if (!IrcConfig.save()) {
            config.importantPlayers.clear();
            config.importantPlayers.addAll(snapshot);
            return new ToggleResult(removed, false);
        }

        PlayerFinderManager.onImportantPlayerChanged(player, !removed);
        IrcClient.sendImportantPlayersSync();
        return new ToggleResult(removed, true);
    }

    public static int toggleImportant(String player) {
        ToggleResult result = applyImportantPlayerToggle(player);
        if (!result.saved()) {
            ChatNotifier.sendInChatScreen(SAVE_FAILED_MESSAGE);
            return 0;
        }
        ChatNotifier.sendInChatScreen(toggleSuccessMessage(result.removed(), player));
        return 1;
    }

    public static int listImportant() {
        Settings config = CONFIG.get();
        if (config.importantPlayers == null || config.importantPlayers.isEmpty()) {
            ChatNotifier.sendInChatScreen("§c[IRC] 当前关注名单为空。用法: /irc important <玩家名>");
        } else {
            ChatNotifier.sendInChatScreen("§6[IRC] 当前关注名单: §f" + String.join("§7, §f", config.importantPlayers));
        }
        return 0;
    }
}