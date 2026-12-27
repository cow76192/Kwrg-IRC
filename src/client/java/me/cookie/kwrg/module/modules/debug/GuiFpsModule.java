package me.cookie.kwrg.module.modules.debug;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationManager;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;

public class GuiFpsModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public int guiFpsLimit = 60;
    }

    public GuiFpsModule() {
        super("FPSLimit", Category.DEBUG, PanelItemComponent.ItemType.TRIGGER, CONFIG);
    }

    @Override
    public void onExecute() {
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new TextInfoPaneComponent("当前 GUI 帧率限制", () -> {
            int limit = CONFIG.get().guiFpsLimit;
            return limit <= 0 ? "无限制 (OFF)" : limit + " FPS";
        }, false, false));

        panel.child(TextInfoPaneComponent.header("预设帧率"));

        panel.child(presetToggle(panel, "30 FPS", 30, "GUI FPS 限制已设为 30"));
        panel.child(presetToggle(panel, "60 FPS", 60, "GUI FPS 限制已设为 60"));
        panel.child(presetToggle(panel, "120 FPS", 120, "GUI FPS 限制已设为 120"));
        panel.child(presetToggle(panel, "infinite", 0, "GUI FPS 限制已关闭"));

        panel.child(TextInfoPaneComponent.header("自定义帧率 (0 为不限制 / 右键重置)"));
        panel.child(SliderPaneComponent.ofInt(
                "自定义 FPS",
                0, 1000, 60,
                () -> Math.clamp(CONFIG.get().guiFpsLimit, 0, 1000),
                v -> CONFIG.get().guiFpsLimit = v,
                v -> v <= 0 ? "无限制" : v + " FPS"
        ).step(5));
    }

    private static PanelItemComponent presetToggle(TertiaryPanelComponent panel, String label, int targetFps, String notice) {
        return new PanelItemComponent(
                label,
                PanelItemComponent.ItemType.TOGGLE,
                () -> {
                    int prev = CONFIG.get().guiFpsLimit;
                    Runnable applyNext = () -> {
                        CONFIG.get().guiFpsLimit = targetFps;
                        IrcConfig.saveDelayed(400L);
                    };
                    Runnable restorePrev = () -> {
                        CONFIG.get().guiFpsLimit = prev;
                        IrcConfig.saveDelayed(400L);
                    };
                    applyNext.run();
                    if (prev != targetFps) {
                        panel.recordCustomAction(restorePrev, applyNext);
                    }
                    NotificationManager.send(notice);
                },
                null,
                () -> targetFps <= 0 ? CONFIG.get().guiFpsLimit <= 0 : CONFIG.get().guiFpsLimit == targetFps
        );
    }
}