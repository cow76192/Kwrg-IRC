package me.cookie.kwrg.module.modules.style.dynamic;

import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.hud.HudElementRegistry;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.util.ChatNotifier;

public class DynamicScoreboardModule extends DynamicModule {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public boolean scoreboardHideScores = false;
    }

    public DynamicScoreboardModule() {
        super("dynamicScoreboard", HudElementRegistry.SCOREBOARD, CONFIG);
    }

    @Override
    public void onExecute() {
        boolean enabled = toggleElement();

        ChatNotifier.send(enabled ? "§aDynamicScoreboard 已: §a开启" : "§eDynamicScoreboard 已: §c关闭",
                enabled ? NotificationType.SUCCESS : NotificationType.ERR);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(header("显示"));
        panel.child(toggle("隐藏分数数字", () -> CONFIG.get().scoreboardHideScores, () -> {
            CONFIG.get().scoreboardHideScores = !CONFIG.get().scoreboardHideScores;
            save();
        }));

        panel.child(header("样式设置 (右键滑块可重置)"));
        panel.child(SliderPaneComponent.ofInt(
                "面板透明度",
                0, 100, 100,
                () -> Math.clamp(Math.round(elementState().opacity * 100.0f), 0, 100),
                percent -> elementState().opacity = percent / 100.0f,
                percent -> percent + "%"
        ));

        panel.child(SliderPaneComponent.ofInt(
                "边框间距",
                0, 24, 6,
                () -> Math.clamp(elementState().padding, 0, 24),
                padding -> elementState().padding = padding,
                padding -> padding + " px"
        ));

        panel.child(header("Position"));
        panel.child(row("Link to HudEditor", this::openEditor));
    }
}
