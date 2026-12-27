package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.DanceRoomManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;

import java.util.Locale;

public class DanceRoomModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public boolean danceRoomClockwise = false;
        public int danceRoomJumpTick = 7;
        public int danceRoomPunchTick = 5;
        public double danceRoomDeadzone = 0.50;

        private void sanitize() {
            if (danceRoomJumpTick <= 0) danceRoomJumpTick = 7;
            danceRoomJumpTick = Math.clamp(danceRoomJumpTick, 1, 18);
            if (danceRoomPunchTick <= 0) danceRoomPunchTick = 5;
            danceRoomPunchTick = Math.clamp(danceRoomPunchTick, 1, 18);
            if (!Double.isFinite(danceRoomDeadzone) || danceRoomDeadzone <= 0.0) {
                danceRoomDeadzone = 0.50;
            } else {
                danceRoomDeadzone = Math.clamp(danceRoomDeadzone, 0.25, 0.90);
            }
        }
    }

    public DanceRoomModule() {
        super("danceroom", Category.CHEAT, PanelItemComponent.ItemType.TOGGLE, DanceRoomManager::isEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        DanceRoomManager.toggle();
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderUI(panel);
    }

    private void renderUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        // 1. 动作时机滑块：起跳 Tick / 挥拳 Tick (步长 1，范围 1~18，右键重置)
        panel.child(TextInfoPaneComponent.header("动作时机 (右键滑块可重置)"));
        panel.child(SliderPaneComponent.ofInt(
                "起跳时机",
                1, 18, 7,
                DanceRoomManager::getJumpCountdownTick,
                v -> CONFIG.get().danceRoomJumpTick = v,
                v -> v + " t"
        ));
        panel.child(SliderPaneComponent.ofInt(
                "挥拳时机",
                1, 18, 5,
                DanceRoomManager::getPunchCountdownTick,
                v -> CONFIG.get().danceRoomPunchTick = v,
                v -> v + " t"
        ));

        // 2. 位置容差滑块：免修正死区 (步长 0.05，范围 0.25~0.90，右键重置)
        panel.child(TextInfoPaneComponent.header("位置容差 (小于死区不修正，大于才修正)"));
        panel.child(SliderPaneComponent.ofFloat(
                "免修正死区",
                0.25f, 0.90f, 0.50f, 0.05f,
                () -> (float) DanceRoomManager.getIgnoreDriftDeadzone(),
                v -> CONFIG.get().danceRoomDeadzone = Math.round(v * 100.0) / 100.0,
                v -> String.format(Locale.ROOT, "%.2f 格", v)
        ));

        panel.child(TextInfoPaneComponent.header("移动方向与状态控制"));
        PanelItemComponent dirToggle = new PanelItemComponent(
                DanceRoomManager.isClockwise() ? "方向: 顺时针 (W->D->S->A)" : "方向: 逆时针 (W->A->S->D)",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    DanceRoomManager.toggleClockwise();
                    renderUI(panel);
                },
                null,
                DanceRoomManager::isClockwise
        );
        panel.child(dirToggle);

        PanelItemComponent resetBtn = new PanelItemComponent(
                "重置进度与起点",
                PanelItemComponent.ItemType.TRIGGER,
                (btn, click) -> {
                    DanceRoomManager.resetStateAndRelease();
                    ChatNotifier.send("§e[DanceRoom] 已重置进度与起点", NotificationType.INFO);
                },
                null
        );
        panel.child(resetBtn);
    }
}