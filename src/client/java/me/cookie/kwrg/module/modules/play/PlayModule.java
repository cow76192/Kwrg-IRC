package me.cookie.kwrg.module.modules.play;

import me.cookie.cookieGlib.ui.UiComponent;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.DropdownPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class PlayModule extends Module {

    private String selectedPlayer = null;
    private String searchKeyword = "";

    public PlayModule() {
        super("play", Category.PLAY, PanelItemComponent.ItemType.TRIGGER);
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        ModuleManager.setPendingGuiQuery(true);
        try {
            IrcClient.queryOnline();
        } catch (Throwable ignored) {}

        renderPlayUI(panel);
    }

    private void renderPlayUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        DropdownPaneComponent[] pickerHolder = new DropdownPaneComponent[1];
        DropdownPaneComponent playerPickerPane = new DropdownPaneComponent(
                () -> this.selectedPlayer != null ? "玩家: " + this.selectedPlayer : "点击以选择玩家",
                () -> {
                    List<PanelItemComponent> items = new ArrayList<>();
                    List<String> onlineList = ModuleManager.getCachedOnlinePlayers();
                    if (onlineList == null || onlineList.isEmpty()) {
                        items.add(new PanelItemComponent("暂无在线玩家"));
                    } else {
                        for (String player : onlineList) {
                            items.add(new PanelItemComponent(
                                    player,
                                    PanelItemComponent.ItemType.TRIGGER,
                                    () -> {
                                        this.selectedPlayer = player;
                                        if (pickerHolder[0] != null) {
                                            pickerHolder[0].close();
                                        }
                                    },
                                    null,
                                    () -> player.equalsIgnoreCase(this.selectedPlayer)
                            ));
                        }
                    }
                    return items;
                }
        );
        pickerHolder[0] = playerPickerPane;

        panel.child(playerPickerPane);

        SearchResults searchResults = new SearchResults(panel);
        TextInputPaneComponent searchInput = new TextInputPaneComponent("在此输入以搜索...", searchResults::refresh);
        searchInput.setText(this.searchKeyword);
        searchInput.onTextChanged(query -> searchResults.refreshIfChanged(query.trim()));

        panel.child(searchInput);
        searchResults.refresh(this.searchKeyword);
    }

    private final class SearchResults {
        private final TertiaryPanelComponent panel;
        private final List<UiComponent> rows = new ArrayList<>();
        private List<String> matches = List.of();
        private boolean searching;

        /** 记录一次面板打开时的搜索结果行。 */
        private SearchResults(TertiaryPanelComponent panel) {
            this.panel = panel;
        }

        /** 输入空格等不改变搜索词的字符时沿用当前结果。 */
        private void refreshIfChanged(String keyword) {
            if (!searchKeyword.equals(keyword)) {
                refresh(keyword);
            }
        }

        /** 仅替换查询结果行，让输入框和选中的玩家继续留在原组件树中。 */
        private void refresh(String query) {
            searchKeyword = query.trim();
            boolean hasQuery = !searchKeyword.isEmpty();
            List<String> nextMatches = hasQuery ? searchMatchingItems(searchKeyword) : List.of();
            if (searching == hasQuery && matches.equals(nextMatches)) {
                return;
            }

            searching = hasQuery;
            matches = nextMatches;
            rows.forEach(panel::removeChild);
            rows.clear();
            if (!hasQuery) {
                return;
            }
            if (matches.isEmpty()) {
                rows.add(TextInfoPaneComponent.header("无匹配项"));
            } else {
                for (String itemResult : matches) {
                    rows.add(new PanelItemComponent(itemResult,
                            () -> handlePlayCommandWithGui(selectedPlayer, itemResult)));
                }
            }
            rows.forEach(panel::child);
        }
    }

    private static int handlePlayCommandWithGui(String targetPlayer, String itemId) {
        if (targetPlayer == null || targetPlayer.isBlank()) {
            ChatNotifier.send("§c[IRC] 请先点击上方选择目标玩家！", NotificationType.WARN);
            return 0;
        }

        try {
            IrcClient.sendPlayEffect(targetPlayer, itemId);
            ChatNotifier.send("§a[IRC] 已向玩家 §f" + targetPlayer + " §a发送动画效果 (§e" + itemId + "§a)！", NotificationType.SUCCESS);
            return 1;
        } catch (Throwable t) {
            ChatNotifier.send("§c[IRC] 发送动画效果失败: " + t.getMessage(), NotificationType.ERR);
            t.printStackTrace();
            return 0;
        }
    }

    public static int handlePlayCommand(String targetPlayer, String itemId) {
        IrcClient.sendPlayEffect(targetPlayer, itemId);
        ChatNotifier.sendInChatScreen("§a[IRC] 已向玩家 §f" + targetPlayer + " §a发送动画效果 (§e" + itemId + "§a)！");
        return 1;
    }

    private static List<String> searchMatchingItems(String keyword) {
        if (keyword == null || keyword.isBlank()) return Collections.emptyList();
        String query = keyword.trim().toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        List<String> skyblockItems = SkyblockItemHelper.getSuggestedIds();

        for (String sbItem : skyblockItems) {
            if (sbItem.toLowerCase(Locale.ROOT).startsWith(query)) {
                matches.add(sbItem);
                if (matches.size() >= 6) return matches;
            }
        }

        for (Identifier id : BuiltInRegistries.ITEM.keySet()) {
            String fullId = id.toString();
            String path = id.getPath();

            if (fullId.toLowerCase(Locale.ROOT).startsWith(query) || path.toLowerCase(Locale.ROOT).startsWith(query)) {
                matches.add(fullId);
                if (matches.size() >= 6) return matches;
            }
        }

        if (matches.size() < 6) {
            for (String sbItem : skyblockItems) {
                if (!matches.contains(sbItem) && sbItem.toLowerCase(Locale.ROOT).contains(query)) {
                    matches.add(sbItem);
                    if (matches.size() >= 6) return matches;
                }
            }
        }

        return matches;
    }
}
