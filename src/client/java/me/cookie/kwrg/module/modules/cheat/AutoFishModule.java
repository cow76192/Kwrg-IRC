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
        renderUI(panel);
    }

    private void renderUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(TextInfoPaneComponent.header("延迟配置 (Enter 保存 / 左右拖拽调节)"));

        // 配置项 1：单个 SlotInputPaneComponent 指定抛竿最小~最大延迟范围
        SlotInputPaneComponent castDelaySlot = new SlotInputPaneComponent(
                "抛竿延迟",
                AutoFishManager.getMinCastDelayMs(),
                AutoFishManager.getMaxCastDelayMs(),
                MIN_CAST_DELAY_BOUND,
                MAX_CAST_DELAY_BOUND,
                "ms",
                (minMs, maxMs) -> {
                    AutoFishManager.saveCastDelayRange(minMs, maxMs);
                    ChatNotifier.send("§a[AutoFish] 已更新抛竿延迟 | "
                            + AutoFishManager.getMinCastDelayMs() + " ~ "
                            + AutoFishManager.getMaxCastDelayMs() + "ms", NotificationType.SUCCESS);
                    renderUI(panel);
                },
                AutoFishManager::saveCastDelayRangeDelayed
        ).dragStep(10.0).dragSensitivity(3.0);
        panel.child(castDelaySlot);

        // 配置项 2：单个 SlotInputPaneComponent 指定上钩后最小~最大收杆延迟范围
        SlotInputPaneComponent reelDelaySlot = new SlotInputPaneComponent(
                "收杆延迟",
                AutoFishManager.getMinReelDelayMs(),
                AutoFishManager.getMaxReelDelayMs(),
                MIN_REEL_DELAY_BOUND,
                MAX_REEL_DELAY_BOUND,
                "ms",
                (minMs, maxMs) -> {
                    AutoFishManager.saveReelDelayRange(minMs, maxMs);
                    ChatNotifier.send("§a[AutoFish] 已更新收杆延迟 | "
                            + AutoFishManager.getMinReelDelayMs() + " ~ "
                            + AutoFishManager.getMaxReelDelayMs() + "ms", NotificationType.SUCCESS);
                    renderUI(panel);
                },
                AutoFishManager::saveReelDelayRangeDelayed
        ).dragStep(10.0).dragSensitivity(3.0);
        panel.child(reelDelaySlot);
    }
}
