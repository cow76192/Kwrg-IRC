package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.AutoFishManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;

public class AutoFishModule extends Module {

    public static final int MIN_CAST_DELAY_BOUND = 50;
    public static final int MAX_CAST_DELAY_BOUND = 2000;
    public static final int DEFAULT_MIN_CAST_DELAY = 300;
    public static final int DEFAULT_MAX_CAST_DELAY = 650;

    public static final int MIN_REEL_DELAY_BOUND = 0;
    public static final int MAX_REEL_DELAY_BOUND = 1000;
    public static final int DEFAULT_MIN_REEL_DELAY = 100;
    public static final int DEFAULT_MAX_REEL_DELAY = 200;

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public int autoFishMinCastDelay = DEFAULT_MIN_CAST_DELAY;
        public int autoFishMaxCastDelay = DEFAULT_MAX_CAST_DELAY;
        public int autoFishMinReelDelay = DEFAULT_MIN_REEL_DELAY;
        public int autoFishMaxReelDelay = DEFAULT_MAX_REEL_DELAY;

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

        panel.child(TextInfoPaneComponent.header("延迟配置 (双端点滑块 / 右键重置 / Ctrl+Z 撤销)"));
        panel.child(new SliderPaneComponent(
                "抛竿延迟",
                MIN_CAST_DELAY_BOUND,
                MAX_CAST_DELAY_BOUND,
                DEFAULT_MIN_CAST_DELAY,
                DEFAULT_MAX_CAST_DELAY,
                AutoFishManager::getMinCastDelayMs,
                AutoFishManager::getMaxCastDelayMs,
                AutoFishManager::setCastDelayRange,
                (minMs, maxMs) -> minMs + " ~ " + maxMs + " ms"
        ).step(10));

        panel.child(new SliderPaneComponent(
                "收杆延迟",
                MIN_REEL_DELAY_BOUND,
                MAX_REEL_DELAY_BOUND,
                DEFAULT_MIN_REEL_DELAY,
                DEFAULT_MAX_REEL_DELAY,
                AutoFishManager::getMinReelDelayMs,
                AutoFishManager::getMaxReelDelayMs,
                AutoFishManager::setReelDelayRange,
                (minMs, maxMs) -> minMs + " ~ " + maxMs + " ms"
        ).step(10));
    }
}
