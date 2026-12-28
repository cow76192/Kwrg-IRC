package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.ExperimentsManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;

public class ExperimentsModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public boolean experimentsEnabled = false;
        public int experimentsBaseDelay = 300;
        public int experimentsRandomDelay = 65;

        private void sanitize() {
            if (experimentsBaseDelay < 50) experimentsBaseDelay = 200;
            experimentsBaseDelay = Math.clamp(experimentsBaseDelay, 50, 1000);
            if (experimentsRandomDelay < 0) experimentsRandomDelay = 50;
            experimentsRandomDelay = Math.clamp(experimentsRandomDelay, 0, 500);
        }
    }

    public ExperimentsModule() {
        super("experiments", Category.CHEAT, PanelItemComponent.ItemType.TOGGLE, ExperimentsManager::isEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        ExperimentsManager.toggle();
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
                50, 1000, 300,
                ExperimentsManager::getBaseDelay,
                v -> CONFIG.get().experimentsBaseDelay = v,
                v -> v + " ms"
        ).step(10));
        panel.child(SliderPaneComponent.ofInt(
                "随机波动",
                0, 500, 65,
                ExperimentsManager::getRandomDelay,
                v -> CONFIG.get().experimentsRandomDelay = v,
                v -> "+" + v + " ms"
        ).step(5));

        panel.child(TextInfoPaneComponent.header("状态控制"));
        PanelItemComponent resetBtn = new PanelItemComponent(
                "重置当前缓存序列",
                PanelItemComponent.ItemType.TRIGGER,
                (btn, click) -> {
                    ExperimentsManager.resetState();
                    ChatNotifier.send("§e[Experiments] 已重置记忆序列与状态", NotificationType.INFO);
                },
                null
        );
        panel.child(resetBtn);
    }
}