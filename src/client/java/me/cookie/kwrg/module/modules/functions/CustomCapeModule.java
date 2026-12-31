package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.*;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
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

        private void sanitize() {
            if (myCape == null) myCape = "";
            if (capeCanvasSize < 64) capeCanvasSize = 4096;
            if (capeAnimFps <= 0) capeAnimFps = 10;
            if (capeRenderMaxFps <= 0) capeRenderMaxFps = 120;
            capeRenderMaxFps = Math.min(capeRenderMaxFps, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT);
            capeAnimFps = Math.min(capeAnimFps, capeRenderMaxFps);
        }
    }

    public CustomCapeModule() {
        super("customCape", Category.FUNCTIONS, PanelItemComponent.ItemType.TRIGGER, CONFIG);
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderCapeUI(panel);
    }

    private void renderCapeUI(TertiaryPanelComponent panel) {
        panel.clearChildren();
        String current = PlayerCustomizationManager.getMyCape();
        panel.child(new TextInfoPaneComponent("当前披风",
                () -> current == null ? "无 (原版)" : current, false, false));

        SlotInputPaneComponent[] selfCanvasHolder = new SlotInputPaneComponent[1];
        SlotInputPaneComponent selfCanvasSlot = new SlotInputPaneComponent(
                "画布尺寸",
                new String[]{String.valueOf(CONFIG.get().capeCanvasSize)},
                new String[]{"px"},
                values -> applyCanvasSize(selfCanvasHolder[0], values[0], 8192, true, true),
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        if (isPowerOfTwoInRange(v, 64, 8192) && v != CONFIG.get().capeCanvasSize) {
                            CONFIG.get().capeCanvasSize = v;
                            IrcConfig.saveDelayed(400L);
                            PlayerCustomizationManager.reloadCurrentCape();
                        }
                    } catch (NumberFormatException ignored) {}
                }
        ).presets(64, 128, 256, 512, 1024, 2048, 4096, 8192)
                .onFocusLost(slot -> applyCanvasSize(slot, slot.getSlotValues()[0], 8192, true, false));
        selfCanvasHolder[0] = selfCanvasSlot;
        panel.child(selfCanvasSlot);

        SlotInputPaneComponent[] remoteCanvasHolder = new SlotInputPaneComponent[1];
        SlotInputPaneComponent remoteCanvasSlot = new SlotInputPaneComponent(
                "其余玩家画布尺寸",
                new String[]{String.valueOf(CONFIG.get().remoteCapeCanvasSize)},
                new String[]{"px"},
                values -> applyCanvasSize(remoteCanvasHolder[0], values[0], 4096, false, true),
                values -> {
                    try {
                        int v = Integer.parseInt(values[0].trim());
                        if (isPowerOfTwoInRange(v, 64, 4096) && v != CONFIG.get().remoteCapeCanvasSize) {
                            CONFIG.get().remoteCapeCanvasSize = v;
                            IrcConfig.saveDelayed(400L);
                            PlayerCustomizationManager.reloadRemoteCapes();
                        }
                    } catch (NumberFormatException ignored) {}
                }
        ).presets(64, 128, 256, 512, 1024, 2048, 4096)
                .onFocusLost(slot -> applyCanvasSize(slot, slot.getSlotValues()[0], 4096, false, false));
        remoteCanvasHolder[0] = remoteCanvasSlot;
        panel.child(remoteCanvasSlot);

        int initialMaxFps = Math.clamp(CONFIG.get().capeRenderMaxFps, 1, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT);
        SliderPaneComponent animFpsSlider = SliderPaneComponent.ofInt(
                "默认动画帧率",
                1, initialMaxFps, Math.min(10, initialMaxFps),
                () -> Math.clamp(CONFIG.get().capeAnimFps, 1, CONFIG.get().capeRenderMaxFps),
                v -> {
                    CONFIG.get().capeAnimFps = v;
                    PlayerCustomizationManager.refreshFrameTiming();
                },
                v -> v + " FPS"
        );
        panel.child(animFpsSlider);

        panel.child(SliderPaneComponent.ofInt(
                "渲染最大帧率",
                1, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT,
                () -> Math.clamp(CONFIG.get().capeRenderMaxFps, 1, PlayerCustomizationManager.CAPE_MAX_FPS_LIMIT),
                v -> {
                    CONFIG.get().capeRenderMaxFps = v;
                    animFpsSlider.range(1, v).defaultValue(Math.min(10, v));
                    if (CONFIG.get().capeAnimFps > v) {
                        CONFIG.get().capeAnimFps = v;
                    }
                    PlayerCustomizationManager.refreshFrameTiming();
                },
                v -> v + " FPS"
        ));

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
                            renderCapeUI(panel);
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
                    renderCapeUI(panel);
                }, null, () -> false));
    }

    private static boolean isPowerOfTwoInRange(int value, int min, int max) {
        return value >= min && value <= max && (value & (value - 1)) == 0;
    }

    private static int snapPowerOfTwo(int value, int min, int max) {
        if (value <= min) return min;
        if (value >= max) return max;
        int lower = Integer.highestOneBit(value);
        int upper = lower << 1;
        int closest = (value - lower <= upper - value) ? lower : upper;
        return Math.max(min, Math.min(max, closest));
    }

    private static void applyCanvasSize(SlotInputPaneComponent slot, String raw, int max, boolean selfCape, boolean notify) {
        int current = selfCape ? CONFIG.get().capeCanvasSize : CONFIG.get().remoteCapeCanvasSize;
        int closest;
        try {
            closest = snapPowerOfTwo(Integer.parseInt(raw.trim()), 64, max);
        } catch (NumberFormatException e) {
            if (notify) {
                ChatNotifier.send("§c[Cape] 请输入有效的数字", NotificationType.ERR);
            } else if (slot != null) {
                slot.setSlotValues(new String[]{String.valueOf(current)});
            }
            return;
        }

        if (slot != null && !String.valueOf(closest).equals(raw.trim())) {
            slot.setSlotValues(new String[]{String.valueOf(closest)});
        }

        boolean changed = closest != current;
        if (selfCape) {
            CONFIG.get().capeCanvasSize = closest;
        } else {
            CONFIG.get().remoteCapeCanvasSize = closest;
        }

        if (notify) {
            IrcConfig.save();
            if (selfCape) {
                PlayerCustomizationManager.reloadCurrentCape();
                ChatNotifier.send("§e[Cape] 画布尺寸已修正并应用: §f" + closest, NotificationType.SUCCESS);
            } else {
                PlayerCustomizationManager.reloadRemoteCapes();
                ChatNotifier.send("§a[Cape] 其余玩家画布尺寸已设为: §f" + closest + "px", NotificationType.SUCCESS);
            }
        } else if (changed) {
            IrcConfig.saveDelayed(400L);
            if (selfCape) {
                PlayerCustomizationManager.reloadCurrentCape();
            } else {
                PlayerCustomizationManager.reloadRemoteCapes();
            }
        }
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