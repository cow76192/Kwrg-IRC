package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.*;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;

import java.util.function.Consumer;
import java.util.function.Supplier;

public class ModelScaleModule extends Module {

    private static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public record Spin(boolean enabled, float x, float y, float z) {}

    public static final class Settings {
        public float myScale = 1.0f;
        public boolean upsideDown;
        public boolean spinEnabled;
        public boolean wineEnabled;
        public float spinX;
        public float spinY;
        public float spinZ;

        public Spin spin() {
            return new Spin(spinEnabled, spinX, spinY, spinZ);
        }

        private void sanitize() {
            if (myScale <= 0.0f || !Float.isFinite(myScale)) myScale = 1.0f;
            spinX = clampSpin(spinX);
            spinY = clampSpin(spinY);
            spinZ = clampSpin(spinZ);
        }

        public static float clampSpin(float value) {
            if (!Float.isFinite(value)) return 0.0f;
            return Math.max(-360.0f, Math.min(360.0f, value));
        }
    }

    public static boolean isEnabled() {
        Settings settings = CONFIG.get();
        return Math.abs(settings.myScale - 1.0f) > 0.001f
                || settings.upsideDown
                || settings.spinEnabled
                || settings.wineEnabled;
    }

    public ModelScaleModule() {
        super("modelScale", Category.FUNCTIONS, PanelItemComponent.ItemType.TRIGGER, ModelScaleModule::isEnabled, CONFIG);
    }

    @Override
    public void onExecute() {}

    // The server already broadcast this change to peers.
    public static void applyConsoleSettings(float scale, boolean upsideDown) {
        CONFIG.update(settings -> {
            settings.myScale = scale;
            settings.upsideDown = upsideDown;
        });
    }

    public static void setMyScale(float scale) {
        CONFIG.update(settings -> settings.myScale = scale);
        IrcClient.sendScaleSync();
    }

    @Override
    protected void onConfigLoaded() {
        IrcClient.sendScaleSync();
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderScaleUI(panel);
    }

    private void renderScaleUI(TertiaryPanelComponent panel) {
        panel.clearChildren();
        panel.child(new PanelItemComponent(
                "人物倒立",
                PanelItemComponent.ItemType.TOGGLE,
                () -> {
                    CONFIG.update(settings -> settings.upsideDown = !settings.upsideDown);
                    IrcClient.sendScaleSync();
                },
                null,
                () -> CONFIG.get().upsideDown
        ));

        SlotInputPaneComponent[] scaleInput = new SlotInputPaneComponent[1];
        scaleInput[0] = new SlotInputPaneComponent(
                "自定义大小",
                new String[]{String.valueOf(Math.round(PlayerCustomizationManager.getMyScale() * 100))},
                new String[]{"%"},
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        v = Math.max(10, Math.min(500, v));
                        float scale = v / 100.0f;
                        setMyScale(scale);
                        ChatNotifier.send("§a[Scale] 模型大小已设为: §f" + v + "%", NotificationType.SUCCESS);
                        if (scaleInput[0] != null) {
                            scaleInput[0].setSlotValues(new String[]{String.valueOf(v)});
                        }
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c[Scale] 请输入有效的数字", NotificationType.ERR);
                    } catch (Exception ignored) {}
                },
                null
        ).bounds(new int[][]{{10, 500}}).dragStep(5).precision(0).dragSensitivity(8.0);
        panel.child(scaleInput[0]);

        panel.child(TextInfoPaneComponent.header("挡位预设 (左键应用)"));
        for (float step : PlayerCustomizationManager.SCALE_STEPS) {
            String label = Math.round(step * 100) + "%";
            panel.child(new PanelItemComponent(
                    label,
                    PanelItemComponent.ItemType.TOGGLE,
                    () -> {
                        setMyScale(step);
                        ChatNotifier.send("§a[Scale] 模型大小已设为: §f" + label, NotificationType.SUCCESS);
                        if (scaleInput[0] != null) {
                            scaleInput[0].setSlotValues(new String[]{String.valueOf(Math.round(step * 100))});
                        }
                    },
                    null,
                    () -> Math.abs(PlayerCustomizationManager.getMyScale() - step) < 0.001f
            ));
        }

        addSpinSection(panel);
        addWineToggle(panel);
    }

    private void addSpinSection(TertiaryPanelComponent panel) {
        panel.child(new PanelItemComponent(
                "模型旋转",
                PanelItemComponent.ItemType.TOGGLE,
                (button, click) -> {
                    CONFIG.update(settings -> settings.spinEnabled = !settings.spinEnabled);
                    IrcClient.sendScaleSync();
                    panel.clearAfter(button);
                    addSpinControls(panel);
                    addWineToggle(panel);
                },
                null,
                () -> CONFIG.get().spinEnabled
        ));
        addSpinControls(panel);
    }

    private void addSpinControls(TertiaryPanelComponent panel) {
        if (!CONFIG.get().spinEnabled) return;
        panel.child(spinSlider("X 轴旋转速度", () -> CONFIG.get().spinX, v -> CONFIG.get().spinX = v));
        panel.child(spinSlider("Y 轴旋转速度", () -> CONFIG.get().spinY, v -> CONFIG.get().spinY = v));
        panel.child(spinSlider("Z 轴旋转速度", () -> CONFIG.get().spinZ, v -> CONFIG.get().spinZ = v));
    }

    private void addWineToggle(TertiaryPanelComponent panel) {
        panel.child(new PanelItemComponent(
                "朋友的酒",
                PanelItemComponent.ItemType.TOGGLE,
                () -> {
                    CONFIG.update(settings -> settings.wineEnabled = !settings.wineEnabled);
                    IrcClient.sendScaleSync();
                },
                null,
                () -> CONFIG.get().wineEnabled
        ));
    }

    private static long lastSpinSyncMs = 0L;
    private static boolean spinSyncPending = false;

    private static SliderPaneComponent spinSlider(String label, Supplier<Float> getter, Consumer<Float> setter) {
        return SliderPaneComponent.ofFloat(
                label,
                -360, 360, 0, 5,
                getter,
                value -> {
                    setter.accept(value);
                    spinSyncPending = true;
                },
                v -> String.format("%.0f°/s", v)
        );
    }

    public static void onClientTick() {
        if (!spinSyncPending) return;
        long now = System.currentTimeMillis();
        if (now - lastSpinSyncMs < 400L) return;
        spinSyncPending = false;
        lastSpinSyncMs = now;
        IrcClient.sendScaleSync();
    }
}
