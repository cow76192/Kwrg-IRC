package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.HarpManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;

public class HarpModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public boolean harpEnabled = false;
        public int harpBaseDelay = 150;
        public int harpJitterDelay = 10;

        private void sanitize() {
            if (harpBaseDelay < 10) harpBaseDelay = 150;
            harpBaseDelay = Math.clamp(harpBaseDelay, 10, 500);
            if (harpJitterDelay < 0) harpJitterDelay = 10;
            harpJitterDelay = Math.clamp(harpJitterDelay, 0, 100);
        }
    }

    public HarpModule() {
        super("AutoHarp", Category.CHEAT, PanelItemComponent.ItemType.TOGGLE, HarpManager::isEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        HarpManager.toggle();
        saveConfig();
    }

    private void saveConfig() {
        IrcConfig.saveDelayed(500);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderUI(panel);
    }

    private void renderUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(TextInfoPaneComponent.header("点击延迟配置 (右键滑块可重置)"));
        panel.child(SliderPaneComponent.ofInt(
                "基准延迟",
                10, 500, 150,
                HarpManager::getBaseDelay,
                v -> CONFIG.get().harpBaseDelay = v,
                v -> v + " ms"
        ).step(10));

        panel.child(SliderPaneComponent.ofInt(
                "抖动延迟",
                0, 100, 10,
                HarpManager::getJitterDelay,
                v -> CONFIG.get().harpJitterDelay = v,
                v -> "±" + v + " ms"
        ).step(2));

        panel.child(TextInfoPaneComponent.header("状态控制"));
        PanelItemComponent resetBtn = new PanelItemComponent(
                "重置当前缓存队列",
                PanelItemComponent.ItemType.TRIGGER,
                (btn, click) -> {
                    HarpManager.resetState();
                    ChatNotifier.send("§e[Harp] 已重置点击队列与音轨状态", NotificationType.INFO);
                },
                null
        );
        panel.child(resetBtn);
    }
}