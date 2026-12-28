package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.HypixelRank;
import me.cookie.kwrg.irc.manager.NickManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.network.chat.Component;

public class NickModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public boolean nickEnabled = false;
        public String customNick = "";
        public String nickRank = "MVP+";
        public String nickPlusColor = "RED";
        public String nickTagColor = "GOLD";
    }

    public NickModule() {
        super(
                "Nick",
                Category.FUNCTIONS,
                PanelItemComponent.ItemType.TOGGLE,
                NickManager::isEnabled,
                CONFIG
        );
    }

    @Override
    public void onExecute() {
        boolean newState = !NickManager.isEnabled();
        NickManager.setEnabled(newState);

        String currentRank = NickManager.getFormattedPrefix();
        boolean hasCustomNick = !NickManager.getCustomNick().isEmpty();

        String statusMsg;
        if (newState) {
            if (hasCustomNick) {
                statusMsg = "§a[Nick] 已开启: " + currentRank + NickManager.getCustomNick();
            } else {
                statusMsg = "§a[Nick] 已开启 (仅伪装 Rank): " + currentRank + NickManager.getRealPlayerName();
            }
            ChatNotifier.send(statusMsg, NotificationType.SUCCESS);
        } else {
            ChatNotifier.send("§c[Nick] 已关闭", NotificationType.INFO);
        }
    }
    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(TextInfoPaneComponent.header("§b§l自定义昵称与 Rank (Hypixel)"));

        panel.child(new TextInfoPaneComponent(
                "原名",
                () -> Component.literal(NickManager.getProtectedRealName()),
                (pane, click) -> {
                    String realName = NickManager.getRealPlayerName();
                    if (!realName.isEmpty()) {
                        net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(realName);
                        ChatNotifier.send("§a已复制 原名: §f" + NickManager.getProtectedRealName(), NotificationType.SUCCESS);
                    }
                }
        ));

        panel.child(new TextInfoPaneComponent(
                "效果预览",
                () -> {
                    String effective = NickManager.getEffectiveNick();
                    String tag = NickManager.getCustomNick().isEmpty() ? " §8(原名)" : "";
                    return Component.literal(NickManager.getFormattedPrefix() + NickManager.getRankNameColorCode() + effective + tag);
                },
                false
        ));
        TextInputPaneComponent inputPane = new TextInputPaneComponent(
                "自定义昵称 (留空则保留原名)...",
                newNick -> {
                    String clean = newNick != null ? newNick.trim() : "";
                    NickManager.setCustomNick(clean);
                    NickManager.setEnabled(true);
                    if (clean.isEmpty()) {
                        ChatNotifier.send("§a[Nick] 已清空昵称，当前仅伪装 Rank", NotificationType.INFO);
                    } else {
                        ChatNotifier.send("§a[Nick] 昵称已更新: §f" + clean, NotificationType.SUCCESS);
                    }
                },
                "自动保存"
        );

        if (!NickManager.getCustomNick().isEmpty()) {
            inputPane.setText(NickManager.getCustomNick());
        }
        inputPane.onTextChanged(NickManager::setCustomNick);
        panel.child(inputPane);

        panel.child(TextInfoPaneComponent.header("§eHypixel Rank 预设"));

        PanelItemComponent[] lastRankHolder = new PanelItemComponent[1];
        for (HypixelRank r : HypixelRank.values()) {
            String title = r.getDisplayName();
            PanelItemComponent rankRow = new PanelItemComponent(
                    title,
                    PanelItemComponent.ItemType.TOGGLE,
                    (item, click) -> {
                        HypixelRank prevRank = NickManager.getRank();
                        Runnable applyNext = () -> {
                            NickManager.setRank(r);
                            rebuildRankColorSections(panel, lastRankHolder[0], inputPane);
                        };
                        Runnable restorePrev = () -> {
                            NickManager.setRank(prevRank);
                            rebuildRankColorSections(panel, lastRankHolder[0], inputPane);
                        };
                        applyNext.run();
                        if (prevRank != r) {
                            panel.recordCustomAction(restorePrev, applyNext);
                        }
                        ChatNotifier.send("§a[Nick] 已应用 Rank: §f" + r.getDisplayName(), NotificationType.SUCCESS);
                    },
                    null,
                    () -> NickManager.getRank() == r
            );
            lastRankHolder[0] = rankRow;
            panel.child(rankRow);
        }

        rebuildRankColorSections(panel, lastRankHolder[0], inputPane);
    }

    private void rebuildRankColorSections(TertiaryPanelComponent panel, PanelItemComponent anchor, TextInputPaneComponent inputPane) {
        if (anchor != null) {
            panel.clearAfter(anchor);
        }

        if (NickManager.getRank() == HypixelRank.MVP_PLUS_PLUS) {
            panel.child(new TextInfoPaneComponent(
                    "§eMVP++ Tag 颜色",
                    () -> Component.literal(NickManager.getTagColor().code + NickManager.getTagColor().name),
                    false
            ));
            for (HypixelRank.TagColor color : HypixelRank.TagColor.values()) {
                panel.child(new PanelItemComponent(
                        color.code + color.name,
                        PanelItemComponent.ItemType.TOGGLE,
                        (item, click) -> {
                            HypixelRank.TagColor prevColor = NickManager.getTagColor();
                            Runnable applyNext = () -> NickManager.setTagColor(color);
                            Runnable restorePrev = () -> NickManager.setTagColor(prevColor);
                            applyNext.run();
                            if (prevColor != color) {
                                panel.recordCustomAction(restorePrev, applyNext);
                            }
                            ChatNotifier.send("§a[Nick] Tag 颜色已更新为: " + color.code + color.name, NotificationType.SUCCESS);
                        },
                        null,
                        () -> NickManager.getTagColor() == color
                ));
            }
        }

        if (NickManager.getRank().supportsPlusColor()) {
            panel.child(new TextInfoPaneComponent(
                    "§d+ 号颜色",
                    () -> Component.literal(NickManager.getPlusColor().code + NickManager.getPlusColor().name),
                    false
            ));

            for (HypixelRank.PlusColor pc : HypixelRank.PlusColor.values()) {
                panel.child(new PanelItemComponent(
                        pc.code + "+ " + pc.name,
                        PanelItemComponent.ItemType.TOGGLE,
                        (item, click) -> {
                            HypixelRank.PlusColor prevPlus = NickManager.getPlusColor();
                            Runnable applyNext = () -> NickManager.setPlusColor(pc);
                            Runnable restorePrev = () -> NickManager.setPlusColor(prevPlus);
                            applyNext.run();
                            if (prevPlus != pc) {
                                panel.recordCustomAction(restorePrev, applyNext);
                            }
                            ChatNotifier.send("§a[Nick] +号颜色已更新为: " + pc.code + pc.name, NotificationType.SUCCESS);
                        },
                        null,
                        () -> NickManager.getPlusColor() == pc
                ));
            }
        }

        panel.child(new PanelItemComponent(
                "§c重置 Nick 与 Rank",
                PanelItemComponent.ItemType.TRIGGER,
                () -> {
                    String prevNick = NickManager.getCustomNick();
                    HypixelRank prevRank = NickManager.getRank();
                    HypixelRank.PlusColor prevPlus = NickManager.getPlusColor();
                    HypixelRank.TagColor prevTag = NickManager.getTagColor();
                    boolean prevEnabled = NickManager.isEnabled();

                    Runnable applyReset = () -> {
                        NickManager.setCustomNick("");
                        NickManager.setRank(HypixelRank.MVP_PLUS);
                        NickManager.setPlusColor(HypixelRank.PlusColor.RED);
                        NickManager.setTagColor(HypixelRank.TagColor.GOLD);
                        NickManager.setEnabled(false);
                        inputPane.replaceTextSilent("");
                        rebuildRankColorSections(panel, anchor, inputPane);
                    };
                    Runnable restorePrev = () -> {
                        NickManager.setCustomNick(prevNick);
                        NickManager.setRank(prevRank);
                        NickManager.setPlusColor(prevPlus);
                        NickManager.setTagColor(prevTag);
                        NickManager.setEnabled(prevEnabled);
                        inputPane.replaceTextSilent(prevNick);
                        rebuildRankColorSections(panel, anchor, inputPane);
                    };

                    applyReset.run();
                    if (!prevNick.isEmpty() || prevRank != HypixelRank.MVP_PLUS
                            || prevPlus != HypixelRank.PlusColor.RED
                            || prevTag != HypixelRank.TagColor.GOLD || prevEnabled) {
                        panel.recordCustomAction(restorePrev, applyReset);
                    }
                    ChatNotifier.send("§e[Nick] 已重置所有配置", NotificationType.INFO);
                },
                null
        ));
    }

}
