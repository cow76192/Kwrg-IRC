package me.cookie.kwrg.module.modules.style;

import me.cookie.kwrg.gui.component.*;
import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.util.Mth;

public class GuiScaleModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public float guiScale = 1.0f;
    }

    public GuiScaleModule() {
        super("GuiScale", Category.STYLE, PanelItemComponent.ItemType.TRIGGER, () -> true, CONFIG);
    }

    @Override
    public void onExecute() {
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderScaleUI(panel);
    }

    private void renderScaleUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new TextInfoPaneComponent("当前缩放", () -> Math.round(CONFIG.get().guiScale * 100) + "%"));

        SlotInputPaneComponent scaleSlot = new SlotInputPaneComponent(
                "自定义缩放",
                new String[]{String.valueOf(Math.round(CONFIG.get().guiScale * 100))},
                new String[]{"%"},
                values -> {
                    try {
                        int val = Integer.parseInt(values[0].trim());
                        setScale(val / 100.0f, true);
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c请输入合法的整数！", NotificationType.ERR);
                    }
                },
                values -> {
                    try {
                        int val = Integer.parseInt(values[0].trim());
                        if (val < 50 || val > 200) return;
                        setScale(val / 100.0f, false);
                    } catch (NumberFormatException ignored) {}
                }
        ).bounds(new int[][]{{50, 200}})
                .dragStep(5)
                .precision(0)
                .dragSensitivity(8.0);
        panel.child(scaleSlot);

        panel.child(TextInfoPaneComponent.header("快速缩放预设"));
        for (int preset : new int[]{75, 100, 125, 150}) {
            panel.child(new PanelItemComponent(
                    preset + "%",
                    PanelItemComponent.ItemType.TOGGLE,
                    () -> applyPreset(scaleSlot, preset),
                    null,
                    () -> Math.round(CONFIG.get().guiScale * 100) == preset
            ));
        }
    }

    private void applyPreset(SlotInputPaneComponent scaleSlot, int percent) {
        scaleSlot.applySlotValuesUndoable(new String[]{String.valueOf(percent)});
        setScale(percent / 100.0f, false);
        ChatNotifier.send("§aGUI 缩放已设为: §f" + percent + "%", NotificationType.SUCCESS);
    }

    private void setScale(float scale, boolean notify) {
        float clamped = Mth.clamp(scale, 0.5f, 2.0f);
        CONFIG.get().guiScale = clamped;
        if (notify) {
            IrcConfig.save();
            ChatNotifier.send("§aGUI 缩放已设为: §f" + Math.round(clamped * 100) + "%", NotificationType.SUCCESS);
        } else {
            IrcConfig.saveDelayed(400L);
        }
    }
}