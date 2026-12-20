package me.cookie.kwrg.module.modules.functions;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.kwrg.gui.component.*;
import me.cookie.kwrg.gui.component.pane.ColorSettingComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.PlayerFinderManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.ServerPlayerList;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class PlayerFinderModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public String playerFinderColor = "#FF3333";
        public List<String> playerFinderTargets = new ArrayList<>();

        private void sanitize() {
            if (playerFinderTargets == null) playerFinderTargets = new ArrayList<>();
        }
    }

    private String currentInputText = "";
    private List<String> lobbyPlayers = List.of();
    private TertiaryPanelComponent activePanel = null;
    private TextInputPaneComponent targetInput;
    private final List<PanelItemComponent> targetRows = new ArrayList<>();

    public PlayerFinderModule() {
        super("playerFinder", Category.FUNCTIONS, PanelItemComponent.ItemType.TRIGGER, CONFIG);
        PlayerFinderManager.setOnTargetsChangedListener(this::refreshActiveTargets);
    }

    @Override
    protected void onConfigLoaded() {
        PlayerFinderManager.reloadFromConfig();
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        refreshLobbyPlayers();
        buildFinderUI(panel);
    }

    private void refreshLobbyPlayers() {
        Minecraft mc = Minecraft.getInstance();
        String selfName = mc.getUser() != null ? mc.getUser().getName() : "";

        this.lobbyPlayers = ServerPlayerList.getRealListedPlayers(mc).stream()
                .map(ServerPlayerList.Entry::name)
                .filter(name -> !name.equalsIgnoreCase(selfName))
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private List<String> getAvailableLobbyPlayers() {
        if (this.lobbyPlayers.isEmpty()) return List.of();
        Set<String> existing = new HashSet<>();
        for (String target : PlayerFinderManager.getPlayers()) {
            existing.add(target.toLowerCase(Locale.ROOT));
        }
        return this.lobbyPlayers.stream()
                .filter(name -> !existing.contains(name.toLowerCase(Locale.ROOT)))
                .toList();
    }

    private String resolvePlayerCase(String input) {
        for (String name : this.lobbyPlayers) {
            if (name.equalsIgnoreCase(input)) {
                return name;
            }
        }
        return input;
    }

    /** 构建面板的固定控件和初始目标列表。 */
    private void buildFinderUI(TertiaryPanelComponent panel) {
        this.activePanel = panel;
        panel.clearChildren();
        this.targetRows.clear();

        this.targetInput = new TextInputPaneComponent("输入寻找玩家 (回车添加，永久保存)...", player -> {
            String clean = resolvePlayerCase(player.trim());
            if (!clean.isEmpty()) {
                PlayerFinderManager.addPlayer(clean);
                ChatNotifier.send("§a[Finder] 已将 §f" + clean + " §a加入寻找名单！", NotificationType.SUCCESS);
                this.targetInput.setText("");
                refreshTargetRows(panel, clean);
            }
        });

        this.targetInput.setSuggestions(getAvailableLobbyPlayers());
        this.targetInput.setText(this.currentInputText);
        this.targetInput.onTextChanged(text -> this.currentInputText = text);

        panel.child(this.targetInput);

        panel.child(TextInfoPaneComponent.header("队伍管理"));

        panel.child(new PanelItemComponent(
                "自动导入并追踪队伍",
                PanelItemComponent.ItemType.TOGGLE,
                () -> {
                    boolean nextState = !PlayerFinderManager.isPartyTracking();
                    PlayerFinderManager.setPartyTracking(nextState);
                },
                null,
                PlayerFinderManager::isPartyTracking
        ));

        panel.child(new ColorSettingComponent(CONFIG.get().playerFinderColor, PlayerFinderModule::setFinderColor, false));

        panel.child(TextInfoPaneComponent.header("目标列表\n（Shift左键移除 | Ctrl左键星标）"));

        refreshTargetRows(panel, null);
    }

    /** 队伍和目标更新时沿用当前输入框，保留焦点、光标及选区。 */
    private void refreshActiveTargets() {
        if (this.activePanel != null && this.activePanel.parent() != null) {
            this.targetInput.setSuggestions(getAvailableLobbyPlayers());
            refreshTargetRows(this.activePanel, null);
        }
    }

    /** 更新目标列表区域，不卸载面板的固定控件。 */
    private void refreshTargetRows(TertiaryPanelComponent panel, String newlyAddedPlayer) {
        this.targetRows.forEach(panel::removeChild);
        this.targetRows.clear();
        List<String> targetList = PlayerFinderManager.getPlayers();
        if (targetList.isEmpty()) {
            this.targetRows.add(new PanelItemComponent("暂无寻找目标"));
        } else {
            for (String p : targetList) {
                boolean starred = PlayerFinderManager.isStarred(p);
                boolean temp = PlayerFinderManager.isTemporary(p);

                StringBuilder label = new StringBuilder();
                if (starred) label.append("§6★ ");
                if (temp) {
                    label.append("§7[临] §f").append(p);
                } else {
                    label.append("§f").append(p);
                }

                PanelItemComponent item = new PanelItemComponent(
                        label.toString(),
                        PanelItemComponent.ItemType.TOGGLE,
                        (btn, click) -> {
                            boolean isShiftDown = (click.modifiers() & InputConstants.MOD_SHIFT) != 0 || click.hasShiftDown();
                            boolean isCtrlDown = (click.modifiers() & InputConstants.MOD_CONTROL) != 0 || click.hasControlDown();

                            if (isShiftDown) {
                                btn.dismiss(() -> {
                                    PlayerFinderManager.removePlayer(p);
                                    ChatNotifier.send("§e已将 §f" + p + " §e从名单移除。", NotificationType.SUCCESS);
                                });
                            } else if (isCtrlDown) {
                                PlayerFinderManager.toggleStarred(p);
                                String status = PlayerFinderManager.isStarred(p) ? "§6星标" : "§7普通";
                                ChatNotifier.send("§e已将 §f" + p + " §e设为 " + status + " §e队友。", NotificationType.SUCCESS);
                            } else {
                                Minecraft.getInstance().keyboardHandler.setClipboard(p);
                                ChatNotifier.send("§e已复制 §f" + p + " §e到剪贴板", NotificationType.SUCCESS);
                            }
                        },
                        null,
                        () -> true
                );

                if (newlyAddedPlayer != null && p.equalsIgnoreCase(newlyAddedPlayer)) {
                    item.withSpawnAnimation();
                }

                this.targetRows.add(item);
            }
        }
        this.targetRows.forEach(panel::child);
    }

    public static int setFinderColor(String colorStr) {
        java.awt.Color c = ColorUtil.parseSingleColor(colorStr);
        if (c == null) return 0;

        Settings config = CONFIG.get();
        config.playerFinderColor = colorStr;
        IrcConfig.saveDelayed(800L);
        return 1;
    }
}
