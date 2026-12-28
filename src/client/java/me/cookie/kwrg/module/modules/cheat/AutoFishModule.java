package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.AutoFishManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;

public class AutoFishModule extends Module {

    public static final int MIN_CAST_DELAY_BOUND = 50;
    public static final int MAX_CAST_DELAY_BOUND = 5000;
    public static final int MIN_REEL_DELAY_BOUND = 0;
    public static final int MAX_REEL_DELAY_BOUND = 2000;

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public int autoFishMinCastDelay = 300;
        public int autoFishMaxCastDelay = 650;
        public int autoFishMinReelDelay = 100;
        public int autoFishMaxReelDelay = 200;

        private void sanitize() {
            autoFishMinCastDelay = Math.clamp(autoFishMinCastDelay, MIN_CAST_DELAY_BOUND, MAX_CAST_DELAY_BOUND);
            autoFishMaxCastDelay = Math.clamp(autoFishMaxCastDelay, MIN_CAST_DELAY_BOUND, MAX_CAST_DELAY_BOUND);
            if (autoFishMinCastDelay > autoFishMaxCastDelay) {
                int tmp = autoFishMinCastDelay;
                autoFishMinCastDelay = autoFishMaxCastDelay;
                autoFishMaxCastDelay = tmp;
            }
            autoFishMinReelDelay = Math.clamp(autoFishMinReelDelay, MIN_REEL_DELAY_BOUND, MAX_REEL_DELAY_BOUND);
            autoFishMaxReelDelay = Math.clamp(autoFishMaxReelDelay, MIN_REEL_DELAY_BOUND, MAX_REEL_DELAY_BOUND);
            if (autoFishMinReelDelay > autoFishMaxReelDelay) {
                int tmp = autoFishMinReelDelay;
                autoFishMinReelDelay = autoFishMaxReelDelay;
                autoFishMaxReelDelay = tmp;
            }
        }
    }

    public AutoFishModule() {
        super("autoFish", Category.CHEAT, PanelItemComponent.ItemType.TOGGLE, AutoFishManager::isEnabled, CONFIG);
    }

    @Override
    protected void onConfigLoaded() {
        AutoFishManager.resetState();
    }

    @Override
    public void onExecute() {
        AutoFishManager.toggle();
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(TextInfoPaneComponent.header("延迟配置 (自动保存 / 左右拖拽 / Ctrl+Z 撤销)"));
        panel.child(delayRangePane(
                "抛竿延迟",
                AutoFishManager.getMinCastDelayMs(),
                AutoFishManager.getMaxCastDelayMs(),
                MIN_CAST_DELAY_BOUND,
                MAX_CAST_DELAY_BOUND,
                AutoFishManager::setCastDelayRange
        ));
        panel.child(delayRangePane(
                "收杆延迟",
                AutoFishManager.getMinReelDelayMs(),
                AutoFishManager.getMaxReelDelayMs(),
                MIN_REEL_DELAY_BOUND,
                MAX_REEL_DELAY_BOUND,
                AutoFishManager::setReelDelayRange
        ));
    }

    @FunctionalInterface
    private interface DelayRangeSaver {
        void save(int minMs, int maxMs, boolean immediate);
    }

    private static SlotInputPaneComponent delayRangePane(
            String label,
            int minValue,
            int maxValue,
            int minBound,
            int maxBound,
            DelayRangeSaver saver
    ) {
        return new SlotInputPaneComponent(
                label,
                minValue,
                maxValue,
                minBound,
                maxBound,
                "ms",
                (minMs, maxMs) -> {
                    saver.save(minMs, maxMs, true);
                    ChatNotifier.send("§a[AutoFish] 已更新" + label + " | " + minMs + " ~ " + maxMs + "ms",
                            NotificationType.SUCCESS);
                },
                (minMs, maxMs) -> saver.save(minMs, maxMs, false)
        ).dragStep(10.0).dragSensitivity(3.0);
    }
}
