package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.*;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
import me.cookie.kwrg.render.cape.WaveyCapeStyle;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class CustomCapeModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public String myCape = "";
        public int remoteCapeCanvasSize = 1024;
        public int capeCanvasSize = 2048;
        public int capeAnimFps = 10;
        public int capeRenderMaxFps = 120;
        public boolean waveyCapeEnabled = false;
        public WaveyCapeStyle waveyCapeStyle = WaveyCapeStyle.SMOOTH;
        public boolean waveyWindWaves = false;
        public int waveyGravity = 25;
        public int waveyHeightMultiplier = 6;
        public int waveyStraveMultiplier = 2;

        private void sanitize() {
            if (myCape == null) myCape = "";
            if (capeCanvasSize < 64) capeCanvasSize = 4096;
            if (capeAnimFps <= 0) capeAnimFps = 10;
            if (capeRenderMaxFps <= 0) capeRenderMaxFps = 120;
            capeRenderMaxFps = Math.min(capeRenderMaxFps, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT);
            capeAnimFps = Math.min(capeAnimFps, capeRenderMaxFps);
            if (waveyCapeStyle == null) waveyCapeStyle = WaveyCapeStyle.SMOOTH;
            waveyGravity = Math.max(5, Math.min(32, waveyGravity));
            waveyHeightMultiplier = Math.max(4, Math.min(16, waveyHeightMultiplier));
            waveyStraveMultiplier = Math.max(0, Math.min(8, waveyStraveMultiplier));
        }
    }

    public static boolean isEnabled() {
        return PlayerCustomizationManager.getMyCape() != null || CONFIG.get().waveyCapeEnabled;
    }

    public CustomCapeModule() {
        super("customCape", Category.FUNCTIONS, PanelItemComponent.ItemType.TRIGGER, CustomCapeModule::isEnabled, CONFIG);
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderCapeUI(panel);
    }

    private void renderCapeUI(TertiaryPanelComponent panel) {
        panel.clearChildren();
        panel.child(new TextInfoPaneComponent("当前披风",
                () -> {
                    String current = PlayerCustomizationManager.getMyCape();
                    return current == null ? "无 (原版)" : current;
                }, false, false));

        renderWaveySettings(panel);
        addCapeSettings(panel);
    }

    private void renderWaveySettings(TertiaryPanelComponent panel) {
        panel.child(new PanelItemComponent(
                "Wavey 披风",
                PanelItemComponent.ItemType.TOGGLE,
                (button, click) -> {
                    CONFIG.update(settings -> settings.waveyCapeEnabled = !settings.waveyCapeEnabled);
                    panel.clearAfter(button);
                    addWaveyControls(panel);
                    addCapeSettings(panel);
                },
                null,
                () -> CONFIG.get().waveyCapeEnabled
        ));
        addWaveyControls(panel);
    }

    private void addWaveyControls(TertiaryPanelComponent panel) {
        if (!CONFIG.get().waveyCapeEnabled) {
            return;
        }
        panel.child(TextInfoPaneComponent.header("披风样式"));
        panel.child(new PanelItemComponent(
                "平滑",
                PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.update(settings -> settings.waveyCapeStyle = WaveyCapeStyle.SMOOTH),
                null,
                () -> CONFIG.get().waveyCapeStyle == WaveyCapeStyle.SMOOTH
        ));
        panel.child(new PanelItemComponent(
                "块状",
                PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.update(settings -> settings.waveyCapeStyle = WaveyCapeStyle.BLOCKY),
                null,
                () -> CONFIG.get().waveyCapeStyle == WaveyCapeStyle.BLOCKY
        ));
        panel.child(TextInfoPaneComponent.header("风模式"));
        panel.child(new PanelItemComponent(
                "随风飘扬",
                PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.update(settings -> settings.waveyWindWaves = !settings.waveyWindWaves),
                null,
                () -> CONFIG.get().waveyWindWaves
        ));
        panel.child(SliderPaneComponent.ofInt(
                "重力", 5, 32, 25,
                () -> CONFIG.get().waveyGravity,
                value -> CONFIG.get().waveyGravity = value,
                value -> String.valueOf(value)
        ));
        panel.child(SliderPaneComponent.ofInt(
                "垂直幅度乘数", 4, 16, 6,
                () -> CONFIG.get().waveyHeightMultiplier,
                value -> CONFIG.get().waveyHeightMultiplier = value,
                value -> String.valueOf(value)
        ));
        panel.child(SliderPaneComponent.ofInt(
                "横向摆动乘数", 0, 8, 2,
                () -> CONFIG.get().waveyStraveMultiplier,
                value -> CONFIG.get().waveyStraveMultiplier = value,
                value -> String.valueOf(value)
        ));
    }

    private void addCapeSettings(TertiaryPanelComponent panel) {
        SlotInputPaneComponent[] canvasInput = new SlotInputPaneComponent[1];
        canvasInput[0] = new SlotInputPaneComponent(
                "画布尺寸",
                new String[]{String.valueOf(CONFIG.get().capeCanvasSize)},
                new String[]{"px"},
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        int closest;
                        if (v <= 64) {
                            closest = 64;
                        } else if (v >= 8192) {
                            closest = 8192;
                        } else {
                            int lower = Integer.highestOneBit(v);
                            int upper = lower << 1;
                            closest = (v - lower <= upper - v) ? lower : upper;
                        }
                        closest = Math.max(64, Math.min(8192, closest));

                        CONFIG.get().capeCanvasSize = closest;
                        IrcConfig.save();
                        PlayerCustomizationManager.reloadCurrentCape();
                        PlayerCustomizationManager.setMyCape(PlayerCustomizationManager.getMyCape());
                        ChatNotifier.send("§e[Cape] 画布尺寸已修正并应用: §f" + closest, NotificationType.SUCCESS);
                        if (canvasInput[0] != null) {
                            canvasInput[0].setSlotValues(new String[]{String.valueOf(closest)});
                        }
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c[Cape] 请输入有效的数字", NotificationType.ERR);
                    } catch (Exception ignored) {}
                },
                null
        ).presets(64, 128, 256, 512, 1024, 2048, 4096, 8192);
        panel.child(canvasInput[0]);

        SlotInputPaneComponent[] remoteCanvasInput = new SlotInputPaneComponent[1];
        remoteCanvasInput[0] = new SlotInputPaneComponent(
                "其余玩家画布尺寸",
                new String[]{String.valueOf(CONFIG.get().remoteCapeCanvasSize)},
                new String[]{"px"},
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        int closest;
                        if (v <= 64) {
                            closest = 64;
                        } else if (v >= 4096) {
                            closest = 4096;
                        } else {
                            int lower = Integer.highestOneBit(v);
                            int upper = lower << 1;
                            closest = (v - lower <= upper - v) ? lower : upper;
                        }
                        closest = Math.max(64, Math.min(4096, closest));

                        CONFIG.get().remoteCapeCanvasSize = closest;
                        IrcConfig.save();
                        PlayerCustomizationManager.reloadRemoteCapes();
                        ChatNotifier.send("§a[Cape] 其余玩家画布尺寸已设为: §f" + closest + "px", NotificationType.SUCCESS);
                        if (remoteCanvasInput[0] != null) {
                            remoteCanvasInput[0].setSlotValues(new String[]{String.valueOf(closest)});
                        }
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c[Cape] 请输入有效的数字", NotificationType.ERR);
                    } catch (Exception ignored) {}
                },
                null
        ).presets(64, 128, 256, 512, 1024, 2048, 4096);
        panel.child(remoteCanvasInput[0]);

        SlotInputPaneComponent[] animFpsInput = new SlotInputPaneComponent[1];
        animFpsInput[0] = new SlotInputPaneComponent(
                "披风未指定帧率时动画帧率",
                new String[]{String.valueOf(CONFIG.get().capeAnimFps)},
                new String[]{"FPS"},
                values -> {
                    try {
                        int v = PlayerCustomizationManager.clampFps(Integer.parseInt(values[0].trim()));
                        CONFIG.get().capeAnimFps = v;
                        IrcConfig.save();
                        PlayerCustomizationManager.refreshFrameTiming();
                        ChatNotifier.send("§e[Cape] 动画帧率已设为: §f" + v + " FPS", NotificationType.INFO);
                        if (animFpsInput[0] != null) {
                            animFpsInput[0].setSlotValues(new String[]{String.valueOf(v)});
                        }
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c[Cape] 请输入有效的数字", NotificationType.ERR);
                    } catch (Exception ignored) {}
                },
                null
        ).bounds(new int[][]{{1, CONFIG.get().capeRenderMaxFps}});
        panel.child(animFpsInput[0]);

        SlotInputPaneComponent[] maxFpsInput = new SlotInputPaneComponent[1];
        maxFpsInput[0] = new SlotInputPaneComponent(
                "全局披风渲染最大帧率",
                new String[]{String.valueOf(CONFIG.get().capeRenderMaxFps)},
                new String[]{"FPS"},
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        v = Math.max(1, Math.min(PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT, v));
                        CONFIG.get().capeRenderMaxFps = v;
                        if (CONFIG.get().capeAnimFps > v) CONFIG.get().capeAnimFps = v;
                        IrcConfig.save();
                        PlayerCustomizationManager.refreshFrameTiming();
                        ChatNotifier.send("§e[Cape] 全局披风渲染最大帧率已设为: §f" + v + " FPS", NotificationType.INFO);
                        if (maxFpsInput[0] != null) {
                            maxFpsInput[0].setSlotValues(new String[]{String.valueOf(v)});
                        }
                        if (animFpsInput[0] != null) {
                            animFpsInput[0].setSlotValues(new String[]{String.valueOf(CONFIG.get().capeAnimFps)});
                            animFpsInput[0].bounds(new int[][]{{1, v}});
                        }
                    } catch (NumberFormatException e) {
                        ChatNotifier.send("§c[Cape] 请输入有效的数字", NotificationType.ERR);
                    } catch (Exception ignored) {}
                },
                null
        ).bounds(new int[][]{{1, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT}});
        panel.child(maxFpsInput[0]);

        panel.child(TextInfoPaneComponent.header("披风文件 (建议 PNG/JPG, 比例 5:8)\n@数字 = 图片总帧数\n#数字 = 预设帧率\nShift+左键打开目录", (pane, click) -> {
            boolean isShiftDown = (click.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 || click.hasShiftDown();
            if (isShiftDown) openCapeDir();
        }));

        List<String> available = PlayerCustomizationManager.getAvailableCapes();
        if (available.isEmpty()) {
            panel.child(new PanelItemComponent("capes 目录暂无文件"));
        } else {
            for (String f : available) {
                PlayerCustomizationManager.requestCapePreview(f);

                panel.child(new PanelItemComponent(
                        f,
                        PanelItemComponent.ItemType.TOGGLE,
                        () -> {
                            PlayerCustomizationManager.setMyCape(f);
                            ChatNotifier.send("§a[Cape] 披风已设为: §e" + f, NotificationType.SUCCESS);
                        },
                        null,
                        () -> f.equals(PlayerCustomizationManager.getMyCape())
                ).withPreview(
                        () -> PlayerCustomizationManager.peekCapePreview(f),
                        PlayerCustomizationManager.CAPE_PREVIEW_W,
                        PlayerCustomizationManager.CAPE_PREVIEW_H));
            }
        }

        panel.child(new PanelItemComponent("✖ 移除披风", PanelItemComponent.ItemType.TRIGGER,
                (btn, click) -> {
                    PlayerCustomizationManager.setMyCape(null);
                    ChatNotifier.send("§e[Cape] 已恢复原版", NotificationType.INFO);
                }, null, () -> false));
    }

    private static void openCapeDir() {
        Path dir = PlayerCustomizationManager.getCapeDir();
        try {
            if (!Files.exists(dir)) Files.createDirectories(dir);
            Util.getPlatform().openPath(dir);
            ChatNotifier.send("§a[Cape] 已打开目录: §f" + dir.toAbsolutePath(), NotificationType.SUCCESS);
        } catch (Exception e) {
            ChatNotifier.send("§c[Cape] 打开失败: " + e.getMessage(), NotificationType.ERR);
        }
    }
}